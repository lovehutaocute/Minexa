package com.mineserve.mobile.server

import android.util.Log
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.R
import com.mineserve.mobile.data.InstallStep
import com.mineserve.mobile.data.InstalledCore
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.RuntimeKind
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.ServerEventNotifier
import com.mineserve.mobile.data.ServerRepository
import com.mineserve.mobile.data.ServerState
import com.mineserve.mobile.data.StartupPhase
import com.mineserve.mobile.data.StepStatus
import com.mineserve.mobile.data.StorageLocation
import com.mineserve.mobile.runtime.NetherNetNativeManager
import com.mineserve.mobile.runtime.TermuxRuntime
import com.mineserve.mobile.service.McForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 服务端生命周期编排器：依赖安装、启停控制、进程退出归因与崩溃退避自动重启。
 */
internal class ServerLifecycleOrchestrator(
    private val termux: TermuxRuntime,
    private val repo: ServerRepository,
    private val launchPlan: LaunchPlanResolver
) {
    private val _startupFailures = MutableSharedFlow<McServerController.StartupFailure>(extraBufferCapacity = 8)
    val startupFailures = _startupFailures.asSharedFlow()

    /** 崩溃报告管理器：MC 进程异常退出时捕获日志生成报告 */
    private val crashReportManager = CrashReportManager(termux)

    private val isInstalling = AtomicBoolean(false)

    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val autoRestartLock = Any()
    @Volatile
    private var autoRestartJob: Job? = null

    /** 崩溃自动重启的最大重试次数，防止无限循环 */
    private val maxRestartAttempts = 3
    @Volatile
    private var restartAttempts = 0

    @Volatile
    private var startupDeadlineMs = 0L
    @Volatile
    private var processStartedAtMs = 0L

    private val userStopRequestedAtMs: Long
        get() = termux.lastUserStopRequestAtMs

    @Volatile
    private var autoRestartSinceMs = 0L

    @Volatile
    private var lastStartupFailure: McServerController.StartupFailure? = null
    @Volatile
    private var lastStartupFailureAtMs = 0L

    private fun cancelAutoRestart() {
        synchronized(autoRestartLock) {
            autoRestartJob?.cancel()
            autoRestartJob = null
        }
    }

    private fun restartBackoffMs(attempt: Int): Long {
        val base = 3_000L
        val shift = (attempt - 1).coerceIn(0, 5)
        return (base shl shift).coerceAtMost(MAX_RESTART_BACKOFF_MS)
    }

    private fun resetRestartBackoffIfStable() {
        val uptime = System.currentTimeMillis() - processStartedAtMs
        if (restartAttempts != 0 && uptime >= RESTART_BACKOFF_RESET_MS) {
            Log.i(TAG, "服务端已稳定运行 ${uptime / 1000}s，清零崩溃重启计数")
            restartAttempts = 0
        }
    }

    fun recentStartupFailure(maxAgeMs: Long = 5 * 60_000L): McServerController.StartupFailure? {
        val failure = lastStartupFailure ?: return null
        return if (System.currentTimeMillis() - lastStartupFailureAtMs <= maxAgeMs) failure else null
    }

    suspend fun installDependencies(onSpeed: ((Long) -> Unit)? = null) = withContext(Dispatchers.IO) {
        if (!isInstalling.compareAndSet(false, true)) return@withContext false
        val aptCacheDir = File(termux.installer.rootDir, "var/cache/apt/archives")
        var monitoring = true
        val monitorJob = launch {
            var lastSize = aptCacheDir.getSizeBytes()
            var lastTime = System.currentTimeMillis()
            while (monitoring) {
                delay(500)
                val nowSize = aptCacheDir.getSizeBytes()
                val now = System.currentTimeMillis()
                val elapsedSec = (now - lastTime) / 1000.0
                val speed = if (elapsedSec > 0) ((nowSize - lastSize) / elapsedSec).toLong() else 0L
                onSpeed?.invoke(speed.coerceAtLeast(0))
                lastSize = nowSize
                lastTime = now
            }
        }
        try {
            val steps = InstallStep.values().filter { it != InstallStep.Jdk }
            steps.forEachIndexed { idx, step ->
                repo.markStep(step, StepStatus.Active, idx * (100 / steps.size))
                val code = when (step) {
                    InstallStep.Jdk -> 0
                    InstallStep.Fonts -> if (termux.installFontsNative()) 0 else 1
                    InstallStep.Proot -> if (termux.isDependencyInstalled(InstallStep.Proot)) 0 else 1
                }
                if (code == 0) {
                    if (step == InstallStep.Fonts) {
                        termux.repairFontRuntime()
                    } else {
                        termux.repairInstalledCommands()
                    }
                }
                if (code == 0 && termux.isDependencyInstalled(step)) {
                    repo.markStep(step, StepStatus.Done, (idx + 1) * (100 / steps.size))
                } else {
                    if (code == 0) termux.emitLog("[install] ${step.label} verification failed; the dependency card will remain visible")
                    repo.markStep(step, StepStatus.Wait, idx * (100 / steps.size))
                    return@withContext false
                }
            }
            true
        } finally {
            monitoring = false
            monitorJob.cancel()
            onSpeed?.invoke(0L)
            isInstalling.set(false)
        }
    }

    private fun File.getSizeBytes(): Long {
        if (!exists()) return 0L
        if (isFile) return length()
        var total = 0L
        listFiles()?.forEach { total += it.getSizeBytes() }
        return total
    }

    suspend fun start(config: McConfig, userInitiated: Boolean = true) = withContext(Dispatchers.IO) {
        if (userInitiated) cancelAutoRestart()
        StandbyPingManager.stopAll()
        repo.updateServerState { it.copy(standbyActive = false, standbyPort = null) }
        val startGeneration = if (userInitiated) termux.beginStartRequest() else 0L
        termux.markStartInFlight()
        try {
            startInternal(config, startGeneration)
        } finally {
            termux.clearStartInFlight()
        }
    }

    private suspend fun startInternal(config: McConfig, startGeneration: Long) {
        val bdsCore = config.installedCores.find { it.name == config.activeCoreName }
        if (bdsCore?.location == StorageLocation.Legacy) {
            throw RuntimeException(
                "「${bdsCore.name}」仍在旧版私有目录里，新版不会从那里启动。" +
                    "请在下一次启动时弹出的「迁移旧版服务器」提示中把它搬到统一存储目录后再启动"
            )
        }
        if (bdsCore?.core == ServerCore.Bds) {
            startBds(config, bdsCore, startGeneration)
            return
        }
        if (!termux.isReady()) {
            throw RuntimeException("Termux 环境未初始化，请等待初始化完成")
        }
        if (!repo.serverState.value.isInstallComplete) {
            if (isInstalling.get()) {
                throw RuntimeException("依赖正在安装中，请等待安装完成后再启动服务器")
            }
            val ok = installDependencies()
            if (!ok) {
                if (isInstalling.get()) {
                    throw RuntimeException("依赖正在安装中，请等待安装完成后再启动服务器")
                }
                throw RuntimeException("依赖安装失败，请先安装依赖后再启动服务器")
            }
        } else {
            termux.fixRootfsPermissions()
        }
        if (startGeneration != 0L && termux.isStartCancelled(startGeneration)) {
            termux.emitLog("[startMc] 准备阶段已收到停止请求，本次启动已取消")
            return
        }
        val activeCore = config.installedCores.find { it.name == config.activeCoreName }
            ?: throw RuntimeException("未选择要启动的服务端核心，请先在「下载」Tab 下载或选择")
        if (activeCore.core != ServerCore.PocketMine &&
            !termux.isJavaInstalled(config.selectedJavaVersion, config.selectedJavaVendor)
        ) {
            throw RuntimeException("${config.selectedJavaVersion.displayName} 未安装，请先在 Java 管理卡片中安装")
        }
        val (baseConfig, launchCore) = launchPlan.migrateToAsciiServerDir(config, activeCore)
        val launchConfig = launchPlan.adoptConfigPort(baseConfig, launchCore)
        val serverDir = termux.serverDirFor(launchCore.dirName)
        val configuredEntry = ServerCoreDetector.resolveEntryFile(serverDir, launchCore.serverFile)
            ?.takeIf(File::isFile)
        val fallbackDetection = if (configuredEntry == null) ServerCoreDetector.detect(serverDir) else null
        val entryFile = configuredEntry
            ?: fallbackDetection?.serverFile?.let { ServerCoreDetector.resolveEntryFile(serverDir, it) }?.takeIf(File::isFile)
        val jarFile = entryFile?.takeIf { it.name.endsWith(".jar", ignoreCase = true) }
        val hasLaunchEntry = entryFile != null ||
            launchCore.core in setOf(ServerCore.Forge, ServerCore.NeoForge) ||
            fallbackDetection?.launchArgs != null
        if (!hasLaunchEntry) {
            throw RuntimeException("核心 ${launchCore.name} 未找到可启动的入口文件（JAR / unix_args.txt / 启动脚本）；请在服务器目录中补充核心文件或重新导入")
        }
        if (launchCore.core == ServerCore.PowerNukkitX && isLegacyPowerNukkitXVersion(launchCore.version)) {
            validateLegacyPowerNukkitXJar(jarFile ?: error("PowerNukkitX 核心入口缺失"))
        }
        restartAttempts = 0
        launchMc(launchConfig, launchCore.dirName, jarFile?.absolutePath, startGeneration)
    }

    private suspend fun startBds(config: McConfig, core: InstalledCore, startGeneration: Long) {
        val serverDir = termux.serverDirFor(core.dirName)
        val check = BdsSupport.checkLaunch(serverDir, android.os.Build.SUPPORTED_ABIS.toList())
        if (!check.ok) {
            termux.emitLog("[bds] 拒绝启动：${check.reason}")
            throw RuntimeException(check.reason)
        }
        if (check.needsBox64 && !BdsEnvironmentManager.isReady(termux.installer.rootDir)) {
            termux.emitLog("[bds] BDS 运行环境未初始化，拒绝启动")
            throw RuntimeException(
                "BDS 专属运行环境尚未初始化。官方 BDS 是 x86_64 构建，" +
                    "需要先在「依赖与环境管理 → BDS」里点「初始化环境」（只需一次），" +
                    "完成后回到概览页启动即可"
            )
        }
        launchPlan.syncBdsProperties(serverDir, config.localPort)
        restartAttempts = 0
        if (abortIfStartCancelled(startGeneration)) return
        termux.emitLog(
            if (check.needsBox64) {
                "[startMc] 启动官方 BDS ${core.version}（box64 转译，无 JVM）"
            } else {
                "[startMc] 启动官方 BDS ${core.version}（原生进程，无 JVM）"
            }
        )
        startupDeadlineMs = System.currentTimeMillis() + if (check.needsBox64) 300_000L else 60_000L
        processStartedAtMs = System.currentTimeMillis()
        termux.startBds(
            core.dirName,
            core.version,
            createExitHandler(config, core.dirName, BdsSupport.entryFile(serverDir).absolutePath)
        )
        repo.updateServerState { markRunningIfAlive(it) }
    }

    private suspend fun abortIfStartCancelled(startGeneration: Long): Boolean {
        if (startGeneration == 0L) {
            val restartSince = autoRestartSinceMs
            val stopAt = userStopRequestedAtMs
            if (restartSince != 0L && stopAt != 0L && stopAt >= restartSince) {
                termux.emitLog("[startMc] 准备期间已收到停止请求，取消本次自动重启")
                repo.updateServerState {
                    it.copy(isRunning = false, runningSinceMs = 0L, startupPhase = StartupPhase.Idle)
                }
                return true
            }
            termux.clearUserStopRequest()
            return false
        }
        if (!termux.isStartCancelled(startGeneration)) return false
        termux.emitLog("[startMc] 已收到停止请求，本次启动已在拉起进程前取消")
        repo.updateServerState {
            it.copy(isRunning = false, runningSinceMs = 0L, startupPhase = StartupPhase.Idle)
        }
        return true
    }

    private suspend fun launchMc(
        config: McConfig,
        dirName: String,
        jarPath: String?,
        startGeneration: Long = 0L
    ) {
        val serverDir = termux.serverDirFor(dirName)
        val activeCore = config.installedCores.find { it.name == config.activeCoreName }
        val coreType = activeCore?.core ?: config.selectedCore

        if (config.advancedCustomCommandEnabled && config.advancedCustomCommand.isNotBlank()) {
            if (abortIfStartCancelled(startGeneration)) return
            termux.emitLog("[startMc] 使用完全自定义启动命令")
            startupDeadlineMs = System.currentTimeMillis() + 20_000L
            processStartedAtMs = System.currentTimeMillis()
            termux.startMcCustom(
                command = config.advancedCustomCommand,
                dirName = dirName,
                jvmFlavor = config.jvmFlavor,
                javaVendor = config.selectedJavaVendor,
                javaVersion = config.selectedJavaVersion,
                onExit = createExitHandler(config, dirName, jarPath)
            )
            repo.updateServerState { markRunningIfAlive(it) }
            return
        }

        val usePhp = config.runtimeKind == RuntimeKind.Php
        if (usePhp && coreType != ServerCore.PocketMine) {
            throw RuntimeException(
                "${coreType.displayName} 核心无法用 PHP 运行，请在「运行环境」中切换为 Java，或改用 PocketMine-MP 核心"
            )
        }
        if (!usePhp && coreType == ServerCore.PocketMine) {
            throw RuntimeException(
                "PocketMine-MP 核心需要 PHP 运行环境，请在「运行环境」中切换为 PHP 后重试"
            )
        }

        if (coreType == ServerCore.PowerNukkitX) {
            val properties = File(serverDir, "server.properties")
            val current = if (properties.exists()) properties.readText() else ""
            properties.writeText(updatePowerNukkitXProperties(current, config.localPort))
        }
        if (coreType == ServerCore.Allay) {
            launchPlan.syncAllaySettings(serverDir, config)
        }
        if (coreType == ServerCore.PocketMine) {
            val phpVersion = config.selectedPhpVersion
            if (!termux.isPhpInstalled(phpVersion) &&
                !termux.installPhp(phpVersion) { line -> termux.emitLog(line) }
            ) {
                throw RuntimeException("${phpVersion.displayName} 运行环境下载失败，请检查网络后重试")
            }
            val phpBin = termux.phpBinaryFor(phpVersion)
            if (!termux.isPhpInstalled(phpVersion)) {
                throw RuntimeException("${phpVersion.displayName} 运行环境不完整，请删除 ${phpVersion.runtimeDirName} 目录后重试")
            }
            val phar = serverDir.listFiles { f -> f.isFile && f.name.endsWith(".phar", ignoreCase = true) }
                ?.maxByOrNull { it.lastModified() }
                ?: throw RuntimeException("未找到 PocketMine-MP.phar，请重新下载核心")
            if (abortIfStartCancelled(startGeneration)) return
            startupDeadlineMs = System.currentTimeMillis() + 20_000L
            processStartedAtMs = System.currentTimeMillis()
            termux.startPhp(phpBin.absolutePath, File(phpBin.parentFile, "php.ini").absolutePath, phar.absolutePath, dirName, createExitHandler(config, dirName, phar.absolutePath))
            repo.updateServerState { markRunningIfAlive(it) }
            return
        }

        val mcVersion = activeCore?.version?.takeIf { it.isNotBlank() } ?: config.mcVersion
        val launchVendor = config.selectedJavaVendor
        val (effectiveLaunchJava, finalLaunchJava) = launchPlan.resolveLaunchJava(config, coreType, mcVersion)

        // Geyser 启动前自动更新（仅启用开关且已装 Geyser 时执行；24h 节流 + 8s 超时不阻塞启动）
        if (activeCore?.autoUpdateGeyser == true && GeyserSetupManager.findInstalledGeyserJar(serverDir) != null) {
            runCatching {
                val updateRes = GeyserAutoUpdater.checkAndUpdateIfNeeded(
                    serverDir = serverDir,
                    core = coreType,
                    mcVersion = mcVersion,
                    force = false,
                    onLog = { termux.emitLog(it) }
                )
                if (updateRes.checked && !updateRes.updated) {
                    Log.d(TAG, "Geyser pre-launch check: ${updateRes.message}")
                }
            }
        }
        // 启动前幂等校准 Geyser config.yml（确保 auth-type: floodgate 与端口设置生效）
        val hadGeyserConfigBeforeLaunch = GeyserPlatform.forCore(coreType)
            ?.let { File(serverDir, it.configRelPath).isFile } == true
        if (GeyserSetupManager.patchGeyserConfigIfNeeded(serverDir, coreType)) {
            termux.emitLog("[Minexa] 已自动校准 Geyser config.yml（Floodgate 免正版直连）")
        }
        if (launchVendor != JavaVendor.Proot && GeyserSetupManager.findInstalledGeyserJar(serverDir) != null) {
            val filesDir = repo.context.filesDir
            val preReady = NetherNetNativeManager.readyLibFile(filesDir)
            val shouldAttemptSync = preReady == null || activeCore?.autoUpdateGeyser == true
            val nnResult = if (shouldAttemptSync) {
                runCatching {
                    NetherNetNativeManager.ensureInstalled(
                        filesDir = filesDir,
                        forceUpdate = false,
                        perSourceTimeoutMs = 12_000L,
                        overallTimeoutMs = 35_000L,
                        onLog = { termux.emitLog(it) }
                    )
                }.getOrNull()
            } else {
                null
            }
            val finalReady = NetherNetNativeManager.inspectStatus(filesDir)
            if (finalReady.installed) {
                val ver = finalReady.version ?: nnResult?.version ?: "ready"
                termux.emitLog("[Minexa] 已启用 Android 原生 NetherNet 库 (libdatachannel-java $ver)，免 PRoot 支持基岩版 1.26.60+ 直连")
            } else {
                termux.emitLog("[Minexa] 提示：未下载到 Android 原生 NetherNet 库，Pojav/Termux 原生 Java 仅支持旧版 RakNet；若基岩版 1.26.60+ 报 Terracotta / 149，可在「依赖与环境管理 → 依赖」手动下载或切至 PRoot · Java")
            }
        }

        termux.autoRepairRuntime(
            javaVersion = finalLaunchJava,
            needsFonts = coreType == ServerCore.Forge || coreType == ServerCore.NeoForge,
            vendor = launchVendor
        )
        if (coreType == ServerCore.NeoForge && config.selectedJavaVersion != JavaVersion.Java8) {
            termux.emitLog("[startMc] NeoForge 提示：Android 无 glibc 的 libc.so.6，依赖 OSHI/JNA 的模组可能崩服；已自动注入 Android 友好的 OSHI/JNA 属性")
            termux.emitLog("[startMc] ReferenceOpenHashSet 或 DistanceManager 异常属于 NeoForge/Minecraft 运行期崩溃，请以 crash-reports 的首个异常为准")
        }
        if ((coreType == ServerCore.Forge || coreType == ServerCore.NeoForge) &&
            launchVendor == JavaVendor.Termux &&
            effectiveLaunchJava != JavaVersion.Java8 && !termux.repairFontRuntime()
        ) {
            termux.emitLog("[startMc] 字体运行库仍未通过校验；已保留无图形模式启动参数")
        }

        val launchArgs = launchPlan.resolveLaunchArguments(
            coreType = coreType,
            serverDir = serverDir,
            effectiveLaunchJava = effectiveLaunchJava,
            finalLaunchJava = finalLaunchJava,
            launchVendor = launchVendor,
            jarPath = jarPath
        )
        if (launchArgs == null && jarPath == null) {
            throw RuntimeException("未找到可启动的 JAR；导入内容未被修改，请检查服务器目录")
        }
        if (abortIfStartCancelled(startGeneration)) return
        startupDeadlineMs = System.currentTimeMillis() + 20_000L
        processStartedAtMs = System.currentTimeMillis()
        termux.startMc(
            jarPath = jarPath.orEmpty(),
            maxHeapMb = config.maxHeapMb,
            dirName = dirName,
            javaVersion = finalLaunchJava,
            launchArgs = launchArgs,
            appendNogui = coreType !in setOf(ServerCore.PowerNukkitX, ServerCore.Allay),
            jvmFlavor = config.jvmFlavor,
            javaVendor = launchVendor,
            mobileJvmOptimizationsEnabled = config.mobileJvmOptimizationsEnabled,
            onExit = createExitHandler(config, dirName, jarPath)
        )
        repo.updateServerState { markRunningIfAlive(it) }

        // 首次启动且已安装 Geyser 但尚未生成 config.yml 时，异步等待生成后自动补丁
        if (!hadGeyserConfigBeforeLaunch && GeyserSetupManager.findInstalledGeyserJar(serverDir) != null) {
            controllerScope.launch(Dispatchers.IO) {
                repeat(20) {
                    delay(3_000L)
                    if (!termux.isMcRunning()) return@launch
                    if (GeyserSetupManager.patchGeyserConfigIfNeeded(serverDir, coreType)) {
                        termux.emitLog("[Mineoxa] 已自动校准首次生成的 Geyser config.yml（Floodgate + RakNet 监听）；若基岩端首次无法直连，重启一次服务端即可生效")
                        return@launch
                    }
                }
            }
        }
    }

    private fun markRunningIfAlive(state: ServerState): ServerState {
        if (!termux.isMcRunning()) return state
        return if (state.startupPhase.progress <= StartupPhase.PreparingEnvironment.progress) {
            state.copy(isRunning = true, runningSinceMs = 0L, startupPhase = StartupPhase.PreparingEnvironment)
        } else state.copy(isRunning = true, runningSinceMs = 0L)
    }

    private fun createExitHandler(config: McConfig, dirName: String, jarPath: String?): (Int) -> Unit = { code ->
        termux.clearStartInFlight()
        val uptimeMs = System.currentTimeMillis() - processStartedAtMs
        val failedDuringStartup = System.currentTimeMillis() <= startupDeadlineMs
        resetRestartBackoffIfStable()
        repo.updateServerState {
            it.copy(
                isRunning = false,
                startupPhase = if (code == 0) StartupPhase.Idle else StartupPhase.Failed
            )
        }
        Log.w(TAG, "MC process exited code=$code, uptime=${uptimeMs}ms, autoRestart=${config.autoRestartOnCrash}")
        val userStoppedRecently = userStopRequestedAtMs != 0L &&
            System.currentTimeMillis() - userStopRequestedAtMs <= USER_STOP_GRACE_MS
        val abnormalExit = !userStoppedRecently && (code != 0 || failedDuringStartup)
        if (userStoppedRecently) {
            Log.i(
                TAG,
                "exit=$code 发生在用户主动停止请求后 " +
                    "${System.currentTimeMillis() - userStopRequestedAtMs}ms，按正常停止处理，跳过崩溃判定"
            )
        }
        if (!abnormalExit) {
            val app = McApplication.get()
            ServerEventNotifier.notify(
                app,
                app.getString(R.string.notif_server_stopped_title),
                app.getString(R.string.notif_server_stopped_text),
                ServerEventNotifier.ID_STOPPED, 1
            )
            controllerScope.launch { syncStandbyAfterStop() }
            com.mineserve.mobile.service.AutomationEventCoordinator.onServerStopped(app)
        }
        if (abnormalExit) {
            try { Thread.sleep(200) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
            var reportPath: String? = null
            try {
                reportPath = crashReportManager.captureCrash(
                    code, wasRunningBefore = true, dirName = dirName, allowCleanExit = code == 0
                )
                if (reportPath != null) {
                    Log.i(TAG, "崩溃报告已保存: $reportPath")
                    termux.emitLog("[crash] 检测到异常退出(exit=$code)，崩溃报告已保存: ${File(reportPath).name}")
                }
            } catch (e: Exception) {
                Log.e(TAG, "捕获崩溃报告失败: ${e.message}", e)
            }
            val willAutoRestart = config.autoRestartOnCrash && restartAttempts < maxRestartAttempts
            val detail = if (code != 0 && failedDuringStartup) {
                "服务端启动后立即退出 (exit=$code)"
            } else if (code == 0) {
                "服务端启动阶段即退出 (exit=$code)，请检查配置或核心是否匹配"
            } else if (willAutoRestart) {
                "服务端异常退出 (exit=$code)，稍后自动重启"
            } else {
                "服务端异常退出 (exit=$code)"
            }
            val failure = McServerController.StartupFailure(code, reportPath, detail)
            lastStartupFailure = failure
            lastStartupFailureAtMs = System.currentTimeMillis()
            _startupFailures.tryEmit(failure)
            val app = McApplication.get()
            ServerEventNotifier.notify(
                app,
                app.getString(R.string.notif_server_crashed_title),
                app.getString(R.string.notif_server_crashed_text, code),
                ServerEventNotifier.ID_CRASH, 1
            )
            com.mineserve.mobile.service.AutomationEventCoordinator.onServerCrash(app)
        }
        if (config.autoRestartOnCrash && abnormalExit) {
            if (restartAttempts < maxRestartAttempts) {
                restartAttempts++
                val backoffMs = restartBackoffMs(restartAttempts)
                Log.i(
                    TAG,
                    "崩溃自动重启中... (attempt $restartAttempts/$maxRestartAttempts, " +
                        "退避 ${backoffMs / 1000}s)"
                )
                termux.emitLog("[restart] 服务端异常退出，${backoffMs / 1000}s 后自动重启（第 $restartAttempts/$maxRestartAttempts 次）")
                val exitAtMs = System.currentTimeMillis()
                synchronized(autoRestartLock) {
                    autoRestartJob?.cancel()
                    autoRestartJob = controllerScope.launch {
                        try {
                            delay(backoffMs)
                            val stopAt = userStopRequestedAtMs
                            if (stopAt != 0L && stopAt >= exitAtMs) {
                                Log.i(TAG, "退避期间收到停止请求，取消本次自动重启")
                                termux.emitLog("[restart] 已收到停止请求，取消自动重启")
                            } else {
                                autoRestartSinceMs = exitAtMs
                                try {
                                    launchMc(config, dirName, jarPath)
                                } finally {
                                    autoRestartSinceMs = 0L
                                }
                                repo.updateServerState { markRunningIfAlive(it) }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.e(TAG, "崩溃重启失败: ${e.message}", e)
                        }
                    }
                }
            } else {
                Log.e(TAG, "已达到最大重试次数($maxRestartAttempts)，停止重启")
                termux.emitLog("[restart] 已连续失败 $maxRestartAttempts 次，停止自动重启，请检查服务端配置")
            }
        }
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        cancelAutoRestart()
        termux.stopMc()
        repo.updateServerState {
            it.copy(isRunning = false, runningSinceMs = 0L, startupPhase = StartupPhase.Idle)
        }
        syncStandbyAfterStop()
    }

    suspend fun stopGracefully(): Boolean = withContext(Dispatchers.IO) {
        cancelAutoRestart()
        val stopped = termux.stopMcGraceful()
        if (stopped) {
            repo.updateServerState {
                it.copy(isRunning = false, runningSinceMs = 0L, startupPhase = StartupPhase.Idle)
            }
            syncStandbyAfterStop()
        }
        stopped
    }

    suspend fun forceStop() = withContext(Dispatchers.IO) {
        cancelAutoRestart()
        termux.forceStopMc()
        repo.updateServerState {
            it.copy(isRunning = false, runningSinceMs = 0L, startupPhase = StartupPhase.Idle)
        }
        syncStandbyAfterStop()
    }

    private suspend fun syncStandbyAfterStop() {
        val enabled = runCatching { repo.configFlow.first().standbyAutoWakeEnabled }.getOrDefault(false)
        if (enabled) {
            runCatching { McForegroundService.syncStandby(repo.context) }
        }
    }

    fun sendCommand(line: String) {
        termux.sendCommand(if (line.startsWith("/")) line.substring(1) else line)
    }

    companion object {
        private const val TAG = "McServerController"
        private const val MAX_RESTART_BACKOFF_MS = 60_000L
        private const val USER_STOP_GRACE_MS = 5 * 60_000L
        private const val RESTART_BACKOFF_RESET_MS = 5 * 60_000L
    }
}
