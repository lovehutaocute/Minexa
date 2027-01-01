package com.mineserve.mobile.ui.vm

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import com.mineserve.mobile.data.BdsEnvStatus
import com.mineserve.mobile.data.DownloadPrefs
import com.mineserve.mobile.data.JavaRuntime
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.MirrorUrlResolver
import com.mineserve.mobile.data.PhpVersion
import com.mineserve.mobile.data.PropertiesMode
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.runtime.NetherNetNativeManager
import com.mineserve.mobile.server.FabricOptimizationPack
import com.mineserve.mobile.server.GeyserCompatibilityInfo
import com.mineserve.mobile.server.GeyserPlatform
import com.mineserve.mobile.server.GeyserSetupManager
import com.mineserve.mobile.server.McServerController
import com.mineserve.mobile.server.PowerNukkitXConfigManager
import com.mineserve.mobile.server.ServerPropertiesManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * 引导式开服编排委托：
 * - 计算本机 RAM 推荐分档；
 * - 实时预检运行环境（Java / PHP / BDS glibc+box64）与 Geyser 真实兼容版本；
 * - 串行执行完整闭环：
 *   1) 环境补齐（Java / PHP / BDS）
 *   2) 核心下载与校验（含 EMA 平滑速度、已下载/总大小、ETA、下载源）
 *   3) 互通服自动下载 Geyser + Floodgate (+ ViaVersion / Fabric API) 全家桶
 *   4) Fabric 自动下载 8 模组手机服务端优化包（单模组缺失优雅跳过）
 *   5) 写入 server.properties（含端口/种子/白名单/PvP）、生成可选 server-icon.png、自动校准 Geyser config.yml 并保存自动更新开关。
 */
internal class GuidedSetupDelegate(
    private val app: Context,
    private val scope: CoroutineScope,
    private val config: StateFlow<McConfig>,
    private val controller: McServerController,
    private val serverDirFor: (String) -> File,
    private val propertiesManager: ServerPropertiesManager,
    private val pnxConfigManager: PowerNukkitXConfigManager,
    private val installedJava: StateFlow<Set<JavaRuntime>>,
    private val javaOperation: StateFlow<String?>,
    private val installedPhp: StateFlow<Set<PhpVersion>>,
    private val bdsEnvStatus: StateFlow<BdsEnvStatus>,
    private val installJava: (JavaRuntime) -> Unit,
    private val installPhp: (PhpVersion) -> Unit,
    private val initializeBdsEnv: () -> Unit,
    private val updateConfig: ((McConfig) -> McConfig) -> Unit,
    private val reportMessage: (String) -> Unit,
    private val reportError: (String) -> Unit
) {
    private val _execution = MutableStateFlow(SetupExecutionState())
    val execution: StateFlow<SetupExecutionState> = _execution.asStateFlow()

    private val _geyserCompat = MutableStateFlow<Map<ServerCore, GeyserCompatibilityInfo>>(emptyMap())
    val geyserCompat: StateFlow<Map<ServerCore, GeyserCompatibilityInfo>> = _geyserCompat.asStateFlow()

    private val compatFetching = mutableSetOf<ServerCore>()
    private var activeJob: Job? = null

    fun loadGeyserCompatibility(core: ServerCore, force: Boolean = false) {
        if (GeyserPlatform.forCore(core) == null) return
        if (!force && _geyserCompat.value[core]?.isLiveFetched == true) return
        if (!compatFetching.add(core)) return
        scope.launch(Dispatchers.IO) {
            try {
                val info = GeyserSetupManager.fetchCompatibility(core)
                if (info != null) {
                    _geyserCompat.value = _geyserCompat.value + (core to info)
                }
            } finally {
                compatFetching.remove(core)
            }
        }
    }

    fun computeDeviceRamRecommendation(): RamRecommendation {
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mi = ActivityManager.MemoryInfo()
        val totalMb = if (am != null) {
            am.getMemoryInfo(mi)
            (mi.totalMem / (1024L * 1024L)).toInt().coerceAtLeast(2048)
        } else {
            4096
        }
        return GuidedSetupLogic.computeRamRecommendation(totalMb)
    }

    fun checkEnvReadiness(core: ServerCore, version: String): EnvReadinessInfo {
        val cfg = config.value
        return when (core) {
            ServerCore.Bds -> {
                val status = bdsEnvStatus.value
                val ready = status.installed
                EnvReadinessInfo(
                    runtimeLabel = "BDS 原生运行环境（glibc + box64）",
                    isReady = ready,
                    detail = if (ready) {
                        "运行环境已就绪，创建后可直接启动"
                    } else if (status.upgradeRequired) {
                        "BDS 运行环境需要升级，创建时将自动为你更新"
                    } else {
                        "尚未初始化 BDS 运行环境，创建时将自动为你准备"
                    },
                    needsBdsEnv = !ready
                )
            }
            ServerCore.PocketMine -> {
                val ready = installedPhp.value.isNotEmpty()
                EnvReadinessInfo(
                    runtimeLabel = "PHP 运行环境（PocketMine-MP）",
                    isReady = ready,
                    detail = if (ready) {
                        "PHP 运行环境已就绪"
                    } else {
                        "尚未安装 PHP，创建时将自动为你安装"
                    },
                    needsPhpEnv = !ready
                )
            }
            else -> {
                val needed = GuidedSetupLogic.requiredJavaForMcVersion(core, version)
                    ?: cfg.selectedJavaVersion
                val hasExact = installedJava.value.any { it.version == needed }
                val hasNewer = installedJava.value.any { it.version.ordinal >= needed.ordinal }
                val ready = hasExact || hasNewer
                EnvReadinessInfo(
                    runtimeLabel = "${needed.displayName} 运行环境",
                    isReady = ready,
                    detail = when {
                        hasExact -> "${needed.displayName} 已安装就绪"
                        hasNewer -> "已安装更高版本 Java，可满足该版本需求"
                        else -> "该版本需要 ${needed.displayName}，创建时将自动为你安装"
                    },
                    requiredJava = if (ready) null else needed
                )
            }
        }
    }

    fun resetExecution() {
        if (activeJob?.isActive == true) return
        _execution.value = SetupExecutionState()
    }

    fun cancelExecution() {
        activeJob?.cancel()
        activeJob = null
        _execution.value = SetupExecutionState()
    }

    fun executeGuidedSetup(draft: GuidedSetupDraft) {
        if (activeJob?.isActive == true) return
        val trimmedName = draft.serverName.trim()
        if (trimmedName.isBlank()) {
            _execution.value = SetupExecutionState(
                stage = SetupExecutionStage.Failed,
                statusText = "无法创建服务器",
                detailText = "请先填写服务器名称",
                errorMessage = "请先填写服务器名称"
            )
            return
        }
        if (draft.version.isBlank()) {
            _execution.value = SetupExecutionState(
                stage = SetupExecutionStage.Failed,
                statusText = "无法创建服务器",
                detailText = "请先选择 Minecraft / 核心版本",
                errorMessage = "请先选择 Minecraft / 核心版本"
            )
            return
        }
        controller.duplicateNameOf(trimmedName, config.value)?.let { existing ->
            val msg = "已存在同名服务器「$existing」，请换一个名称"
            _execution.value = SetupExecutionState(
                stage = SetupExecutionStage.Failed,
                statusText = "服务器名称重复",
                detailText = msg,
                errorMessage = msg
            )
            return
        }

        val shouldInstallGeyser = draft.audience == SetupAudience.CrossPlay &&
            draft.installGeyserStack &&
            GeyserPlatform.forCore(draft.core) != null
        val shouldInstallOptPack = draft.core == ServerCore.Fabric &&
            draft.installFabricOptPack &&
            draft.selectedOptPackSlugs.isNotEmpty()
        val env = checkEnvReadiness(draft.core, draft.version)
        val needsEnvStep = !env.isReady && draft.autoPrepareEnv
        val totalSteps = 2 + (if (needsEnvStep) 1 else 0) +
            (if (shouldInstallGeyser) 1 else 0) +
            (if (shouldInstallOptPack) 1 else 0)

        activeJob = scope.launch {
            val completedItems = mutableListOf<String>()
            val warnings = mutableListOf<String>()
            var currentStep = 0
            val defaultSourceLabel = when (MirrorUrlResolver.effectiveMirror(DownloadPrefs.downloadMirror())) {
                com.mineserve.mobile.data.DownloadMirror.GitHub -> "国际直连源"
                com.mineserve.mobile.data.DownloadMirror.Gitee -> "国内镜像优先"
                else -> DownloadPrefs.downloadMirror().displayName
            }

            try {
                val cfg0 = config.value

                // 1) 运行环境预检与自动补齐
                if (needsEnvStep) {
                    currentStep++
                    _execution.value = SetupExecutionState(
                        stage = SetupExecutionStage.PreparingEnvironment,
                        stepIndex = currentStep,
                        totalSteps = totalSteps,
                        progressPercent = 8,
                        statusText = "正在准备 ${env.runtimeLabel}",
                        detailText = "首次开服自动配置运行环境，请保持应用在前台",
                        sourceLabel = defaultSourceLabel
                    )
                    when {
                        env.needsBdsEnv -> {
                            initializeBdsEnv()
                            waitUntil(timeoutMs = 180_000L) { bdsEnvStatus.value.installed }
                        }
                        env.needsPhpEnv -> {
                            installPhp(cfg0.selectedPhpVersion)
                            waitUntil(timeoutMs = 180_000L) { installedPhp.value.isNotEmpty() }
                        }
                        env.requiredJava != null -> {
                            val targetRuntime = JavaRuntime(JavaVendor.Fcl, env.requiredJava)
                            installJava(targetRuntime)
                            val progressJob = scope.launch {
                                javaOperation.collect { op ->
                                    if (!op.isNullOrBlank()) {
                                        val pctMatch = Regex("(\\d{1,3})%").find(op)
                                        val javaPct = pctMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
                                        val mappedPct = if (javaPct != null) {
                                            8 + ((javaPct.coerceIn(0, 100) * 10) / 100)
                                        } else {
                                            _execution.value.progressPercent
                                        }
                                        _execution.value = _execution.value.copy(
                                            stage = SetupExecutionStage.PreparingEnvironment,
                                            progressPercent = mappedPct,
                                            detailText = op
                                        )
                                    }
                                }
                            }
                            try {
                                waitUntil(timeoutMs = 180_000L) {
                                    installedJava.value.any { it.version.ordinal >= env.requiredJava.ordinal }
                                }
                            } finally {
                                progressJob.cancel()
                            }
                        }
                    }
                    completedItems += "${env.runtimeLabel} 已就绪"
                }

                // 2) 下载并注册核心实例
                currentStep++
                var smoothedSpeed = 0L
                val coreFileName = "${draft.core.displayName}-${draft.version}"
                _execution.value = SetupExecutionState(
                    stage = SetupExecutionStage.DownloadingCore,
                    stepIndex = currentStep,
                    totalSteps = totalSteps,
                    progressPercent = 18,
                    statusText = "正在下载核心 ${draft.core.displayName} ${draft.version}",
                    detailText = "正在连接下载源并校验文件完整性",
                    currentFileName = coreFileName,
                    sourceLabel = defaultSourceLabel,
                    completedItems = completedItems.toList()
                )
                val requiredJava = GuidedSetupLogic.requiredJavaForMcVersion(draft.core, draft.version)
                val downloadCfg = config.value.copy(
                    selectedCore = draft.core,
                    mcVersion = draft.version,
                    maxHeapMb = draft.maxHeapMb,
                    selectedJavaVersion = requiredJava ?: config.value.selectedJavaVersion
                )
                val coreSpanStart = 18
                val coreSpanWidth = if (shouldInstallGeyser || shouldInstallOptPack) 38 else 68

                val dirName = controller.downloadCore(
                    config = downloadCfg,
                    customName = trimmedName,
                    onProgress = { downloaded, total, speed ->
                        smoothedSpeed = GuidedSetupLogic.computeEmaSpeed(smoothedSpeed, speed)
                        val frac = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                        val pct = coreSpanStart + (frac * coreSpanWidth).toInt()
                        val eta = GuidedSetupLogic.computeEtaSeconds(downloaded, total, smoothedSpeed)
                        _execution.value = _execution.value.copy(
                            stage = SetupExecutionStage.DownloadingCore,
                            progressPercent = pct,
                            downloadedBytes = downloaded,
                            totalBytes = total,
                            speedBps = smoothedSpeed,
                            etaSeconds = eta,
                            detailText = buildProgressLine(downloaded, total, smoothedSpeed, eta)
                        )
                    },
                    onPhase = { phase ->
                        if (phase.isNotBlank()) {
                            _execution.value = _execution.value.copy(
                                stage = SetupExecutionStage.DownloadingCore,
                                statusText = phase
                            )
                        }
                    }
                )
                completedItems += "服务端核心：${draft.core.displayName} ${draft.version}"

                val resolvedDirName = dirName.ifBlank {
                    config.value.installedCores.firstOrNull {
                        it.name.equals(trimmedName, ignoreCase = true)
                    }?.dirName.orEmpty()
                }
                val serverDir = if (resolvedDirName.isNotBlank()) serverDirFor(resolvedDirName) else null

                // 3) 互通服自动下载 Geyser 全家桶
                if (shouldInstallGeyser && serverDir != null) {
                    currentStep++
                    var geyserSpeed = 0L
                    _execution.value = _execution.value.copy(
                        stage = SetupExecutionStage.InstallingGeyser,
                        stepIndex = currentStep,
                        progressPercent = 60,
                        statusText = "正在安装 Geyser 跨平台互通组件",
                        detailText = "自动匹配 Geyser + Floodgate 依赖栈",
                        currentFileName = "Geyser",
                        downloadedBytes = 0L,
                        totalBytes = -1L,
                        speedBps = 0L,
                        etaSeconds = null,
                        completedItems = completedItems.toList()
                    )
                    val geyserRes = GeyserSetupManager.installCrossPlayStack(
                        serverDir = serverDir,
                        core = draft.core,
                        mcVersion = draft.version,
                        bedrockPort = 19132,
                        onProgress = { p ->
                            geyserSpeed = GuidedSetupLogic.computeEmaSpeed(geyserSpeed, p.speedBps)
                            val itemBase = (p.itemIndex - 1).toFloat() / p.totalItems.coerceAtLeast(1)
                            val itemFrac = if (p.totalBytes > 0L) (p.downloadedBytes.toFloat() / p.totalBytes).coerceIn(0f, 1f) else 0f
                            val pct = 60 + (((itemBase + itemFrac / p.totalItems.coerceAtLeast(1)) * 18f).toInt())
                            val eta = GuidedSetupLogic.computeEtaSeconds(p.downloadedBytes, p.totalBytes, geyserSpeed)
                            _execution.value = _execution.value.copy(
                                stage = SetupExecutionStage.InstallingGeyser,
                                progressPercent = pct.coerceIn(60, 78),
                                statusText = "安装互通组件 (${p.itemIndex}/${p.totalItems})：${p.displayName}",
                                currentFileName = p.fileName,
                                downloadedBytes = p.downloadedBytes,
                                totalBytes = p.totalBytes,
                                speedBps = geyserSpeed,
                                etaSeconds = eta,
                                sourceLabel = p.sourceLabel,
                                detailText = buildProgressLine(p.downloadedBytes, p.totalBytes, geyserSpeed, eta)
                            )
                        }
                    )
                    if (geyserRes.installedFiles.isNotEmpty()) {
                        completedItems += "Geyser 互通栈：${geyserRes.installedFiles.size} 个组件已就绪"
                    }
                    warnings += geyserRes.warnings

                    // 按需拉取 Android 原生 libdatachannel-java.so，免 PRoot 支持基岩 1.26.60+ NetherNet
                    var nnSpeed = 0L
                    _execution.value = _execution.value.copy(
                        stage = SetupExecutionStage.InstallingGeyser,
                        progressPercent = 76,
                        statusText = "按需准备 Android 原生 NetherNet 库",
                        detailText = "免 PRoot 支持基岩版 1.26.60+ 联机（约 3.8 MB）",
                        currentFileName = NetherNetNativeManager.LOCAL_SO_NAME,
                        downloadedBytes = 0L,
                        totalBytes = -1L,
                        speedBps = 0L,
                        etaSeconds = null,
                        completedItems = completedItems.toList()
                    )
                    val nnRes = NetherNetNativeManager.ensureInstalled(
                        filesDir = app.filesDir,
                        forceUpdate = false,
                        perSourceTimeoutMs = 15_000L,
                        overallTimeoutMs = 40_000L,
                        onProgress = { downloaded, total, speed ->
                            nnSpeed = GuidedSetupLogic.computeEmaSpeed(nnSpeed, speed)
                            val eta = GuidedSetupLogic.computeEtaSeconds(downloaded, total, nnSpeed)
                            _execution.value = _execution.value.copy(
                                stage = SetupExecutionStage.InstallingGeyser,
                                progressPercent = 78,
                                downloadedBytes = downloaded,
                                totalBytes = total,
                                speedBps = nnSpeed,
                                etaSeconds = eta,
                                detailText = buildProgressLine(downloaded, total, nnSpeed, eta)
                            )
                        }
                    )
                    if (nnRes.ok && nnRes.libFile != null) {
                        completedItems += "Android 原生 NetherNet 库已就绪（免 PRoot）"
                    } else {
                        warnings += "Android 原生 NetherNet 库暂未下载成功，可稍后在「依赖与环境管理 → 依赖」重试或切 PRoot 启动"
                    }
                }

                // 4) Fabric 手机端优化包自动安装
                if (shouldInstallOptPack && serverDir != null) {
                    currentStep++
                    var optSpeed = 0L
                    _execution.value = _execution.value.copy(
                        stage = SetupExecutionStage.InstallingOptPack,
                        stepIndex = currentStep,
                        progressPercent = 79,
                        statusText = "正在安装 Fabric 手机性能优化包",
                        detailText = "按 ${draft.version} 自动拉取服务端纯优化模组",
                        currentFileName = "Fabric 优化包",
                        downloadedBytes = 0L,
                        totalBytes = -1L,
                        speedBps = 0L,
                        etaSeconds = null,
                        completedItems = completedItems.toList()
                    )
                    val optRes = FabricOptimizationPack.installToServer(
                        serverDir = serverDir,
                        mcVersion = draft.version,
                        selectedSlugs = draft.selectedOptPackSlugs,
                        onProgress = { p ->
                            optSpeed = GuidedSetupLogic.computeEmaSpeed(optSpeed, p.speedBps)
                            val itemBase = (p.itemIndex - 1).toFloat() / p.totalItems.coerceAtLeast(1)
                            val itemFrac = if (p.totalBytes > 0L) (p.downloadedBytes.toFloat() / p.totalBytes).coerceIn(0f, 1f) else 0f
                            val pct = 79 + (((itemBase + itemFrac / p.totalItems.coerceAtLeast(1)) * 13f).toInt())
                            val eta = GuidedSetupLogic.computeEtaSeconds(p.downloadedBytes, p.totalBytes, optSpeed)
                            _execution.value = _execution.value.copy(
                                stage = SetupExecutionStage.InstallingOptPack,
                                progressPercent = pct.coerceIn(79, 92),
                                statusText = "安装优化模组 (${p.itemIndex}/${p.totalItems})：${p.displayName}",
                                currentFileName = p.fileName,
                                downloadedBytes = p.downloadedBytes,
                                totalBytes = p.totalBytes,
                                speedBps = optSpeed,
                                etaSeconds = eta,
                                sourceLabel = p.sourceLabel,
                                detailText = buildProgressLine(p.downloadedBytes, p.totalBytes, optSpeed, eta)
                            )
                        }
                    )
                    if (optRes.installed.isNotEmpty()) {
                        completedItems += "Fabric 手机优化包：已装 ${optRes.installed.size} 款"
                    }
                    if (optRes.skipped.isNotEmpty()) {
                        warnings += "以下优化模组暂未适配 ${draft.version} 已自动跳过：${optRes.skipped.joinToString("、")}"
                    }
                    warnings += optRes.failed
                }

                // 5) 写入初始服务端配置、图标与全局偏好
                currentStep++
                _execution.value = _execution.value.copy(
                    stage = SetupExecutionStage.ApplyingConfig,
                    stepIndex = currentStep,
                    progressPercent = 94,
                    statusText = "正在写入服务器配置与优化参数",
                    detailText = "配置 MOTD、端口、玩法规则与 Geyser 自动更新策略",
                    currentFileName = "server.properties",
                    downloadedBytes = 0L,
                    totalBytes = -1L,
                    speedBps = 0L,
                    etaSeconds = null,
                    completedItems = completedItems.toList()
                )

                withContext(Dispatchers.IO) {
                    applyInitialServerProperties(resolvedDirName, draft)
                    if (serverDir != null && !draft.iconPresetId.isNullOrBlank()) {
                        writePresetServerIcon(serverDir, draft.iconPresetId)
                    }
                    if (serverDir != null && shouldInstallGeyser) {
                        GeyserSetupManager.patchGeyserConfigIfNeeded(serverDir, draft.core, 19132)
                    }
                }
                completedItems += "初始配置与移动端参数已写入"

                updateConfig { cur ->
                    val chosenTunnel = draft.tunnelChoice.toTunnelType()
                    val updatedCores = cur.installedCores.map { c ->
                        if (c.dirName == resolvedDirName || c.name.equals(trimmedName, ignoreCase = true)) {
                            c.copy(autoUpdateGeyser = shouldInstallGeyser && draft.autoUpdateGeyser)
                        } else c
                    }
                    cur.copy(
                        installedCores = updatedCores,
                        localPort = draft.serverPort.coerceIn(1024, 65535),
                        maxHeapMb = if (draft.core.isBedrock && draft.core != ServerCore.PowerNukkitX && draft.core != ServerCore.Allay) {
                            cur.maxHeapMb
                        } else {
                            draft.maxHeapMb
                        },
                        selectedJavaVersion = requiredJava ?: cur.selectedJavaVersion,
                        tunnelType = chosenTunnel ?: cur.tunnelType
                    )
                }

                _execution.value = SetupExecutionState(
                    stage = SetupExecutionStage.Success,
                    stepIndex = totalSteps,
                    totalSteps = totalSteps,
                    progressPercent = 100,
                    statusText = "服务器「$trimmedName」已创建完成！",
                    detailText = buildSuccessHint(draft, shouldInstallGeyser),
                    completedItems = completedItems.toList(),
                    warnings = warnings.toList(),
                    createdServerName = trimmedName,
                    createdDirName = resolvedDirName
                )
            } catch (e: CancellationException) {
                _execution.value = SetupExecutionState()
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "未知错误"
                _execution.value = _execution.value.copy(
                    stage = SetupExecutionStage.Failed,
                    statusText = "创建过程遇到问题",
                    detailText = msg,
                    errorMessage = msg,
                    completedItems = completedItems.toList(),
                    warnings = warnings.toList()
                )
            }
        }
    }

    private fun applyInitialServerProperties(dirName: String, draft: GuidedSetupDraft) {
        if (dirName.isBlank()) return
        val safePort = draft.serverPort.coerceIn(1024, 65535)
        when (draft.core.propertiesMode) {
            PropertiesMode.JavaProperties -> {
                val existing = propertiesManager.readProperties(dirName).toMutableMap()
                if (draft.core == ServerCore.Bds) {
                    existing["server-name"] = GuidedSetupLogic.stripColorCodes(draft.motd).ifBlank { draft.serverName.trim() }
                    existing["gamemode"] = draft.gamemode
                    existing["difficulty"] = draft.difficulty
                    existing["max-players"] = draft.maxPlayers.toString()
                    existing["online-mode"] = draft.onlineMode.toString()
                    existing["server-port"] = safePort.toString()
                    if (draft.worldSeed.isNotBlank()) existing["level-seed"] = draft.worldSeed.trim()
                    existing["allow-list"] = draft.whiteList.toString()
                    if (draft.applyMobilePerfPreset) {
                        existing["view-distance"] = "12"
                        existing["tick-distance"] = "4"
                    }
                } else {
                    existing["motd"] = draft.motd.ifBlank { draft.serverName.trim() }
                    existing["gamemode"] = draft.gamemode
                    existing["difficulty"] = draft.difficulty
                    existing["max-players"] = draft.maxPlayers.toString()
                    existing["online-mode"] = draft.onlineMode.toString()
                    existing["server-port"] = safePort.toString()
                    existing["query.port"] = safePort.toString()
                    if (draft.worldSeed.isNotBlank()) existing["level-seed"] = draft.worldSeed.trim()
                    existing["white-list"] = draft.whiteList.toString()
                    existing["pvp"] = draft.pvp.toString()
                    if (draft.applyMobilePerfPreset) {
                        existing["view-distance"] = "8"
                        existing["simulation-distance"] = "6"
                    }
                }
                propertiesManager.writeProperties(existing, dirName)
            }
            PropertiesMode.PowerNukkitXYaml -> {
                if (pnxConfigManager.exists(dirName)) {
                    val map = pnxConfigManager.read(dirName).toMutableMap()
                    map["motd"] = draft.motd.ifBlank { draft.serverName.trim() }
                    map["max-players"] = draft.maxPlayers.toString()
                    map["online-mode"] = draft.onlineMode.toString()
                    map["server-port"] = safePort.toString()
                    pnxConfigManager.write(dirName, map)
                }
            }
            PropertiesMode.Unsupported -> Unit
        }
    }

    /** 为服务器生成 64x64 风格化 `server-icon.png` */
    private fun writePresetServerIcon(serverDir: File, presetId: String) {
        val preset = GuidedSetupLogic.ICON_PRESETS.firstOrNull { it.id == presetId } ?: return
        runCatching {
            val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, 64f, 64f,
                    preset.primaryColorHex, preset.accentColorHex,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, 64f, 64f, bgPaint)
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x55FFFFFF
                style = Paint.Style.STROKE
                strokeWidth = 3f
            }
            canvas.drawRect(4f, 4f, 60f, 60f, borderPaint)
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xFFFFFFFF.toInt()
                textSize = 30f
                textAlign = Paint.Align.CENTER
                isFakeBoldText = true
            }
            canvas.drawText(preset.symbol, 32f, 43f, textPaint)
            val outFile = File(serverDir, "server-icon.png")
            FileOutputStream(outFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
            }
            bmp.recycle()
        }
    }

    private fun buildSuccessHint(draft: GuidedSetupDraft, geyserInstalled: Boolean): String = buildString {
        append("${draft.core.displayName} ${draft.version}")
        if (geyserInstalled) {
            append(" · 已自动装好 Geyser 互通全家桶，首次启动后自动校准 Floodgate 免正版直连")
        } else if (draft.tunnelChoice != SetupTunnelChoice.LocalOnly && draft.tunnelChoice != SetupTunnelChoice.Later) {
            append(" · 已预选联机通道，启动后可前往「网络」开启公网访问")
        } else {
            append(" · 一切就绪，现在即可启动服务器")
        }
    }

    private fun buildProgressLine(downloaded: Long, total: Long, speedBps: Long, etaSec: Long?): String = buildString {
        if (total > 0L) {
            append("${formatMb(downloaded)} / ${formatMb(total)}")
        } else if (downloaded > 0L) {
            append("已下载 ${formatMb(downloaded)}")
        } else {
            append("正在建立连接…")
        }
        if (speedBps > 0L) {
            append(" · ${formatSpeed(speedBps)}")
        }
        if (etaSec != null) {
            append(" · 剩余 ${GuidedSetupLogic.formatEta(etaSec)}")
        }
    }

    private suspend fun waitUntil(timeoutMs: Long, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            delay(600L)
        }
    }

    private fun formatMb(bytes: Long): String = String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))

    private fun formatSpeed(bps: Long): String = when {
        bps >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB/s", bps / (1024.0 * 1024.0))
        bps >= 1024L -> "${bps / 1024L} KB/s"
        else -> "${bps} B/s"
    }
}
