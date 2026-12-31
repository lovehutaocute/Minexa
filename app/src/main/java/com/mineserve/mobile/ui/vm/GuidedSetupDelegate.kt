package com.mineserve.mobile.ui.vm

import android.app.ActivityManager
import android.content.Context
import com.mineserve.mobile.data.BdsEnvStatus
import com.mineserve.mobile.data.JavaRuntime
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.PhpVersion
import com.mineserve.mobile.data.PropertiesMode
import com.mineserve.mobile.data.ServerCore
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
import java.util.Locale

/**
 * 引导式开服编排委托：
 * - 计算本机 RAM 推荐分档；
 * - 实时预检运行环境（Java / PHP / BDS glibc+box64）；
 * - 串行执行「环境补齐 → 核心下载/安装 → 写入配置与移动端优化预设 → 切换活动服务器」完整闭环；
 * - 防止并发重入，支持安全取消与失败重试。
 */
internal class GuidedSetupDelegate(
    private val app: Context,
    private val scope: CoroutineScope,
    private val config: StateFlow<McConfig>,
    private val controller: McServerController,
    private val propertiesManager: ServerPropertiesManager,
    private val pnxConfigManager: PowerNukkitXConfigManager,
    private val installedJava: StateFlow<Set<JavaRuntime>>,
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

    private var activeJob: Job? = null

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
            reportError("请先填写服务器名称")
            return
        }
        if (draft.version.isBlank()) {
            reportError("请先选择 Minecraft / 核心版本")
            return
        }
        controller.duplicateNameOf(trimmedName, config.value)?.let { existing ->
            reportError("已存在同名服务器「$existing」，请换一个名称")
            return
        }

        activeJob = scope.launch {
            try {
                val cfg0 = config.value

                // 1) 运行环境预检与自动补齐
                val env = checkEnvReadiness(draft.core, draft.version)
                if (!env.isReady && draft.autoPrepareEnv) {
                    _execution.value = SetupExecutionState(
                        stage = SetupExecutionStage.PreparingEnvironment,
                        progressPercent = 10,
                        statusText = "正在准备 ${env.runtimeLabel}…",
                        detailText = "首次开服自动配置运行环境，请保持应用在前台"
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
                            waitUntil(timeoutMs = 180_000L) {
                                installedJava.value.any { it.version.ordinal >= env.requiredJava.ordinal }
                            }
                        }
                    }
                }

                // 2) 下载并注册核心实例
                _execution.value = SetupExecutionState(
                    stage = SetupExecutionStage.DownloadingCore,
                    progressPercent = 30,
                    statusText = "正在下载 ${draft.core.displayName} ${draft.version}…",
                    detailText = "自动创建目录并校验核心文件"
                )
                val requiredJava = GuidedSetupLogic.requiredJavaForMcVersion(draft.core, draft.version)
                val downloadCfg = config.value.copy(
                    selectedCore = draft.core,
                    mcVersion = draft.version,
                    maxHeapMb = draft.maxHeapMb,
                    selectedJavaVersion = requiredJava ?: config.value.selectedJavaVersion
                )
                controller.downloadCore(
                    config = downloadCfg,
                    customName = trimmedName,
                    onProgress = { downloaded, total, speed ->
                        val frac = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                        val pct = 30 + (frac * 50).toInt()
                        val detail = if (total > 0L) {
                            "${formatMb(downloaded)} / ${formatMb(total)} · ${formatSpeed(speed)}"
                        } else {
                            "已下载 ${formatMb(downloaded)}"
                        }
                        _execution.value = _execution.value.copy(
                            stage = SetupExecutionStage.DownloadingCore,
                            progressPercent = pct,
                            detailText = detail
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

                // 3) 写入初始服务端配置与全局偏好
                _execution.value = SetupExecutionState(
                    stage = SetupExecutionStage.ApplyingConfig,
                    progressPercent = 88,
                    statusText = "正在写入服务器配置与优化参数…",
                    detailText = "配置 MOTD、游戏模式、难度与联机偏好"
                )
                val createdCore = config.value.installedCores.firstOrNull {
                    it.name.equals(trimmedName, ignoreCase = true)
                }
                val dirName = createdCore?.dirName ?: ""

                withContext(Dispatchers.IO) {
                    applyInitialServerProperties(dirName, draft)
                }

                updateConfig { cur ->
                    val chosenTunnel = draft.tunnelChoice.toTunnelType()
                    cur.copy(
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
                    progressPercent = 100,
                    statusText = "服务器「$trimmedName」已创建完成！",
                    detailText = buildSuccessHint(draft),
                    createdServerName = trimmedName,
                    createdDirName = dirName
                )
                reportMessage("服务器「$trimmedName」创建完成")
            } catch (e: CancellationException) {
                _execution.value = SetupExecutionState()
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "未知错误"
                _execution.value = SetupExecutionState(
                    stage = SetupExecutionStage.Failed,
                    progressPercent = _execution.value.progressPercent,
                    statusText = "创建过程遇到问题",
                    detailText = msg,
                    errorMessage = msg
                )
                reportError("创建失败：$msg")
            }
        }
    }

    private fun applyInitialServerProperties(dirName: String, draft: GuidedSetupDraft) {
        if (dirName.isBlank()) return
        when (draft.core.propertiesMode) {
            PropertiesMode.JavaProperties -> {
                val existing = propertiesManager.readProperties(dirName).toMutableMap()
                if (draft.core == ServerCore.Bds) {
                    existing["server-name"] = GuidedSetupLogic.stripColorCodes(draft.motd).ifBlank { draft.serverName.trim() }
                    existing["gamemode"] = draft.gamemode
                    existing["difficulty"] = draft.difficulty
                    existing["max-players"] = draft.maxPlayers.toString()
                    existing["online-mode"] = draft.onlineMode.toString()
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
                    pnxConfigManager.write(dirName, map)
                }
            }
            PropertiesMode.Unsupported -> Unit
        }
    }

    private fun buildSuccessHint(draft: GuidedSetupDraft): String = buildString {
        append("${draft.core.displayName} ${draft.version}")
        if (draft.audience == SetupAudience.CrossPlay && draft.enableGeyserHint && !draft.core.isBedrock) {
            append(" · 首次启动后可在「服务器 → 插件/模组」一键安装 Geyser 启用基岩互通")
        } else if (draft.tunnelChoice != SetupTunnelChoice.LocalOnly && draft.tunnelChoice != SetupTunnelChoice.Later) {
            append(" · 已预选联机通道，启动后可前往「网络」开启公网访问")
        } else {
            append(" · 一切就绪，现在即可启动服务器")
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
