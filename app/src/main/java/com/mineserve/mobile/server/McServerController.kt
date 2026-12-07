package com.mineserve.mobile.server

import android.util.Log
import com.mineserve.mobile.R
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.data.DownloadSourceHealth
import com.mineserve.mobile.data.FileOps
import com.mineserve.mobile.data.InstallStep
import com.mineserve.mobile.data.InstalledCore
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.JvmFlavor
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.ProotDistro
import com.mineserve.mobile.data.RuntimeKind
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.ServerEventNotifier
import com.mineserve.mobile.data.ServerRepository
import com.mineserve.mobile.data.ServerStorage
import com.mineserve.mobile.data.StartupPhase
import com.mineserve.mobile.data.StepStatus
import com.mineserve.mobile.data.StorageLocation
import com.mineserve.mobile.data.isProotGuestRuntime
import com.mineserve.mobile.data.provides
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
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * MC 服务端控制器：
 *  - 依赖与字体运行时检查/补齐
 *  - Java / 基岩版多核心下载、安装器执行与校验（Paper/Fabric/Forge/NeoForge/BDS 等）
 *  - 服务端启停控制、优雅关停与崩溃退避自动重启
 */
class McServerController(
    private val termux: TermuxRuntime,
    private val repo: ServerRepository
) {
    data class StartupFailure(val code: Int, val reportPath: String?, val detail: String)
    private val _startupFailures = MutableSharedFlow<StartupFailure>(extraBufferCapacity = 8)
    val startupFailures = _startupFailures.asSharedFlow()

    private val versionCatalog = CoreVersionCatalog(repo.context) { termux.emitLog(it) }
    private val downloads = CoreDownloadCoordinator(termux, repo, versionCatalog)

    init {
        // 源健康度需要落盘才有意义（进程重启后不该又回到「坏源优先」）。
        DownloadSourceHealth.attach(
            File(repo.context.filesDir, "download-source-health.tsv")
        )
    }

    /** 崩溃报告管理器：MC 进程异常退出时捕获日志生成报告 */
    private val crashReportManager = CrashReportManager(termux)

    private val isInstalling = AtomicBoolean(false)

    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val autoRestartLock = Any()
    @Volatile
    private var autoRestartJob: Job? = null

    private fun cancelAutoRestart() {
        synchronized(autoRestartLock) {
            autoRestartJob?.cancel()
            autoRestartJob = null
        }
    }

    /** 崩溃自动重启的最大重试次数，防止无限循环 */
    private val maxRestartAttempts = 3
    @Volatile
    private var restartAttempts = 0

    /**
     * 崩溃重启的退避基准间隔：3s → 6s → 12s → 24s，封顶 60s。
     *
     * 固定 3s 间隔时，配置错误导致的"秒退"会形成启动风暴（每 3 秒拉起一次，
     * 每次都写日志、打包崩溃报告），既拖慢机器又淹没用户判断。
     * 指数退避让连续失败的重启成本迅速上升，同时保持首次重启依然很快。
     */
    private fun restartBackoffMs(attempt: Int): Long {
        val base = 3_000L
        // attempt 从 1 开始计数：1→3s, 2→6s, 3→12s
        val shift = (attempt - 1).coerceIn(0, 5)
        return (base shl shift).coerceAtMost(MAX_RESTART_BACKOFF_MS)
    }

    /** 进程存活超过该时长即视为"启动成功"，清零退避计数，避免下次崩溃从长间隔开始。 */
    private fun resetRestartBackoffIfStable() {
        val uptime = System.currentTimeMillis() - processStartedAtMs
        if (restartAttempts != 0 && uptime >= RESTART_BACKOFF_RESET_MS) {
            Log.i(TAG, "服务端已稳定运行 ${uptime / 1000}s，清零崩溃重启计数")
            restartAttempts = 0
        }
    }

    @Volatile
    private var startupDeadlineMs = 0L
    @Volatile
    private var processStartedAtMs = 0L

    /**
     * 用户主动请求停止的时间戳。
     *
     * ⚠️ 唯一真源在 [TermuxRuntime.lastUserStopRequestAtMs] —— 主动停止的
     * 入口有多个（App 内停止、通知栏按钮、备份前暂停、删除运行环境），
     * 它们最终都汇聚到 `TermuxRuntime.stopMc()`，标记打在那里才不会漏。
     */
    private val userStopRequestedAtMs: Long
        get() = termux.lastUserStopRequestAtMs

    /**
     * 崩溃自动重启的起点时刻（= 本次异常退出时刻），0 表示当前不是自动重启。
     *
     * 用来区分「停止请求发生在本轮崩溃之前」（历史标记，可以清）与
     * 「停止请求发生在自动重启的准备期间」（必须中止本次重启）。
     * 准备期里 `launchMc` 要跑 Java 自动切换、autoRepairRuntime、字体安装、
     * 旧版 Forge 重部署，可达数十秒到数分钟 —— 这段时间用户点停止，
     * 旧实现会把它当成历史标记清掉，然后把服务端照常拉起来。
     */
    @Volatile
    private var autoRestartSinceMs = 0L

    @Volatile
    private var lastStartupFailure: StartupFailure? = null
    @Volatile
    private var lastStartupFailureAtMs = 0L

    /** 最近一次非零退出的失败信息：App 重启/ViewModel 重建后仍可补弹，maxAgeMs 内有效。 */
    fun recentStartupFailure(maxAgeMs: Long = 5 * 60_000L): StartupFailure? {
        val failure = lastStartupFailure ?: return null
        return if (System.currentTimeMillis() - lastStartupFailureAtMs <= maxAgeMs) failure else null
    }

    /**
     * 一键安装依赖
     * @param onSpeed apt 下载速度回调（bytes/s）
     */
    suspend fun installDependencies(onSpeed: ((Long) -> Unit)? = null) = withContext(Dispatchers.IO) {
        // 防止并发调用（ViewModel 和 start() 可能同时调用）
        if (!isInstalling.compareAndSet(false, true)) return@withContext false
        // 监控 apt 缓存目录大小变化，计算下载速度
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

    /** 递归计算目录总大小（bytes） */
    private fun File.getSizeBytes(): Long {
        if (!exists()) return 0L
        if (isFile) return length()
        var total = 0L
        listFiles()?.forEach { total += it.getSizeBytes() }
        return total
    }

    /**
     * 下载服务端核心到指定自定义名称的独立目录。
     * 下载到 home/servers/{dirName}/server.jar，使用 Java HTTP 直下载，不依赖 wget。
     * 下载成功后自动将核心信息添加到 config.installedCores 并设为 activeCore。
     *
     * @param customName 用户自定义名称（显示用），如 "生存服-1.20.4"
     * @return 生成的 dirName（文件夹名）
     */
    suspend fun downloadCore(config: McConfig, customName: String) = withContext(Dispatchers.IO) {
        downloadCore(config, customName) { _, _, _ -> }
    }

    /**
     * 下载服务端核心（带进度回调版本）。
     * @param onProgress 回调参数：(已下载字节, 总字节, 速度 bytes/s)，总字节为 -1 表示未知
     */
    suspend fun downloadCore(config: McConfig, customName: String, onProgress: (Long, Long, Long) -> Unit) =
        downloadCore(config, customName, onProgress, onPhase = {})

    /**
     * 下载服务端核心（带进度回调版本）。
     * @param onProgress 回调参数：(已下载字节, 总字节, 速度 bytes/s)，总字节为 -1 表示未知
     * @param onPhase 非字节阶段的人话描述（installer 拉依赖库等），阶段结束传空串
     */
    suspend fun downloadCore(
        config: McConfig,
        customName: String,
        onProgress: (Long, Long, Long) -> Unit,
        onPhase: (String) -> Unit
    ) = downloads.downloadCore(config, customName, onProgress, onPhase)

    /** 服务器目录里实际记录的 BDS 版本（`bds-version.txt`），用户自查的包可能为 null */
    fun bdsInstalledVersion(dirName: String): String? =
        downloads.bdsInstalledVersion(dirName)

    /**
     * 把指定服务器的 BDS 核心换成 [target]（升级、降级、同版本重装都走这条）。
     *
     * 前置条件（由 [BdsUpdater] 校验并抛 [BdsUpdater.UpdateFailed]）：
     * 服务器已停止、目录是 BDS 布局、备份成功、安装包通过完整性校验。
     */
    suspend fun updateBdsCore(
        dirName: String,
        currentVersion: String?,
        target: com.mineserve.mobile.data.BdsVersionEntry,
        onEvent: (BdsUpdater.Event) -> Unit = {}
    ): BdsUpdater.Result = downloads.updateBdsCore(dirName, currentVersion, target, onEvent)

    suspend fun uniqueDirNameIn(base: String): String =
        downloads.uniqueDirNameIn(base)

    fun duplicateNameOf(customName: String, config: McConfig): String? =
        downloads.duplicateNameOf(customName, config)

    suspend fun fetchVersions(core: ServerCore): List<String> =
        downloads.fetchVersions(core)

    suspend fun fetchBdsVersionOptions(): List<CoreVersionOption> =
        downloads.fetchBdsVersionOptions()

    suspend fun fetchVersionOptions(core: ServerCore): List<CoreVersionOption> =
        downloads.fetchVersionOptions(core)

    /**
     * 启动前以**配置文件**为准重读端口（端口的唯一真源）。
     *
     * 覆盖所有启动入口：界面按钮、MCP `start_server`、定时任务、桌面组件、崩溃自动重启。
     * 配置文件不存在（服务端一次都没启动过）或端口非法时原样返回 —— 此时由核心首次
     * 生成配置时的默认端口兜底，不能把 [McConfig.localPort] 当猜测值写进去。
     */
    private fun adoptConfigPort(config: McConfig, core: InstalledCore): McConfig {
        val fromFile = try {
            val raw = if (core.core == ServerCore.PowerNukkitX) {
                PowerNukkitXConfigManager(termux).read(core.dirName)["server-port"]
            } else {
                ServerPropertiesManager(termux).readProperties(core.dirName)["server-port"]
            }
            raw?.trim()?.toIntOrNull()?.takeIf { it in 1..65535 }
        } catch (_: Exception) {
            null
        } ?: return config
        if (fromFile == config.localPort) return config
        termux.emitLog(
            "[startMc] 配置文件端口 $fromFile 与本地记录 ${config.localPort} 不一致，本次按配置文件启动"
        )
        return config.copy(localPort = fromFile)
    }

    /**
     * 下载服务端核心到指定路径（独立方法，供 DownloadScreen 调用）。
     * 使用 Java HTTP 直接下载，不依赖 Termux 的 wget 命令。
     * @param dirName 核心文件夹名（仅用于日志）
     */
    suspend fun downloadCoreTo(jarPath: String, config: McConfig, dirName: String = "default") = withContext(Dispatchers.IO) {
        downloadCoreTo(jarPath, config, dirName) { _, _, _ -> }
    }

    /**
     * 下载服务端核心到指定路径（带进度回调版本）。
     * 使用 Java HTTP 直接下载，不依赖 Termux 的 wget 命令。
     * @param dirName 核心文件夹名（仅用于日志）
     * @param onProgress 回调参数：(已下载字节, 总字节, 速度 bytes/s)，总字节为 -1 表示未知
     */
    suspend fun downloadCoreTo(jarPath: String, config: McConfig, dirName: String = "default", onProgress: (Long, Long, Long) -> Unit) =
        downloads.downloadCoreTo(jarPath, config, dirName, onProgress)

    data class CoreProvisionResult(
        val installed: Boolean,
        val detection: ServerCoreDetector.Detection? = null,
        val warning: String? = null
    )

    /**
     * 为导入后缺少启动文件的服务器目录（整合包、仅含 installer 的服务端包或仅含 mods/ 的目录）
     * 自动补全核心并生成启动产物，复用统一下载源、镜像、预下载与安装器重试链路。
     */
    internal suspend fun provisionCoreIntoImportedDir(
        serverDir: File,
        core: ServerCore,
        mcVersion: String?,
        loaderVersion: String? = null,
        existingInstallerJar: File? = null,
        onProgress: (downloaded: Long, total: Long, detail: String) -> Unit = { _, _, _ -> },
        onLog: (String) -> Unit = {}
    ): CoreProvisionResult = downloads.provisionCoreIntoImportedDir(
        serverDir = serverDir,
        core = core,
        mcVersion = mcVersion,
        loaderVersion = loaderVersion,
        existingInstallerJar = existingInstallerJar,
        onProgress = onProgress,
        onLog = onLog
    )

    /**
     * 启动 MC 服务
     * - 从 config.activeCoreName 找到对应的已安装核心
     * - 如果核心不存在或 jar 缺失，抛出异常
     * - 支持崩溃自动重启（config.autoRestartOnCrash）
     *
     * @param userInitiated true 表示由用户点击「启动」发起。只有这种启动才生成新的
     *        代际号并在准备阶段响应「用户点了停止」；崩溃自动重启走 false，
     *        避免把「用户此前某次停止」的历史标记当成取消依据。
     */
    suspend fun start(config: McConfig, userInitiated: Boolean = true) = withContext(Dispatchers.IO) {
        if (userInitiated) cancelAutoRestart()
        StandbyPingManager.stopAll()
        repo.updateServerState { it.copy(standbyActive = false, standbyPort = null) }
        // 记录本次启动的代际：准备阶段（可能数分钟）里用户若点了停止，
        // 代际会失效，launchMc 在真正 spawn 之前就会放弃，而不是照旧把服务端拉起来。
        val startGeneration = if (userInitiated) termux.beginStartRequest() else 0L
        // 圈出「启动在途」窗口：这段里进程根本还不存在，看门狗不能据此判定已停止。
        // 无论本次启动成功、抛异常还是被取消，都在 finally 里撤掉（附带 6s 缓冲期）。
        termux.markStartInFlight()
        try {
            startInternal(config, startGeneration)
        } finally {
            termux.clearStartInFlight()
        }
    }

    /** [start] 的实际流程；由外层负责本轮的代际号与「启动在途」标记。 */
    private suspend fun startInternal(config: McConfig, startGeneration: Long) {
        // BDS 抢在依赖安装之前判定：它不跑 JVM/PHP，与 Termux rootfs 无关。
        // 平台不支持时必须**立刻**给出原因（而不是先装十分钟依赖再报错）。
        val bdsCore = config.installedCores.find { it.name == config.activeCoreName }
        // 还留在旧版私有目录的核心**不可启动**：新版只认统一存储目录。
        // 这里给的是动作指引，而不是让用户对着「找不到 jar」自己猜。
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
        // 先确保 Termux 环境已初始化
        if (!termux.isReady()) {
            throw RuntimeException("Termux 环境未初始化，请等待初始化完成")
        }
        // 首次安装依赖
        if (!repo.serverState.value.isInstallComplete) {
            // 手动安装正在进行时，installDependencies() 会因为互斥直接返回 false。
            // 那不是「安装失败」，只是并发被挡了一下 —— 复用失败文案会把用户
            // 引向「再装一次」，而实际只需要等它跑完。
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
        // 依赖安装/修复可能耗时很久：进入下一步前先确认用户没有取消这次启动。
        // 代际号为 0 表示非用户发起（崩溃自动重启等），不做取消检查。
        if (startGeneration != 0L && termux.isStartCancelled(startGeneration)) {
            termux.emitLog("[startMc] 准备阶段已收到停止请求，本次启动已取消")
            return
        }
        // 找到当前选用的核心
        val activeCore = config.installedCores.find { it.name == config.activeCoreName }
            ?: throw RuntimeException("未选择要启动的服务端核心，请先在「下载」Tab 下载或选择")
        // PocketMine 用 PHP 运行（PHP 在启动时按需安装），跳过 Java 检查
        if (activeCore.core != ServerCore.PocketMine &&
            !termux.isJavaInstalled(config.selectedJavaVersion, config.selectedJavaVendor)
        ) {
            throw RuntimeException("${config.selectedJavaVersion.displayName} 未安装，请先在 Java 管理卡片中安装")
        }
        val (baseConfig, launchCore) = migrateToAsciiServerDir(config, activeCore)
        // 端口真源在配置文件里（Java 系 server.properties 的 server-port，
        // PowerNukkitX 是 pnx.yml 的 settings.port）。用户完全可能在 App 之外改过它，
        // 所以**每次启动**都重读一次；否则 PNX / Allay 的启动链会用 McConfig 里的旧值
        // 把配置文件里的新端口覆盖掉（改了等于没改），地址与穿透也会指向没监听的端口。
        val launchConfig = adoptConfigPort(baseConfig, launchCore)
        // 目录按核心实际位置解析：老服务器仍在旧私有目录里，不能按新根目录拼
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
        // 启动时重置崩溃重试计数
        restartAttempts = 0
        launchMc(launchConfig, launchCore.dirName, jarFile?.absolutePath, startGeneration)
    }

    /**
     * 启动官方 BDS。
     *
     * 与 Java / PHP 链路的差异，都是 BDS 自身的事实：
     *  1. **不需要 JVM**。目录里的可执行文件是本机架构时直接 exec；
     *  2. 官方发行版是 Linux x86_64 + glibc，arm64 设备上必须走
     *     「PRoot 容器（glibc）+ box64 转译」，所以这里要先确保运行环境就绪；
     *  3. 真跑不了的组合（arm32 / x86 32 位）**直接拒绝启动**并说明替代方案，
     *     绝不拉起一个必然失败的进程再让用户看退出码。
     */
    private suspend fun startBds(config: McConfig, core: InstalledCore, startGeneration: Long) {
        val serverDir = termux.serverDirFor(core.dirName)
        val check = BdsSupport.checkLaunch(serverDir, android.os.Build.SUPPORTED_ABIS.toList())
        if (!check.ok) {
            termux.emitLog("[bds] 拒绝启动：${check.reason}")
            throw RuntimeException(check.reason)
        }
        if (check.needsBox64) {
            // 转译环境**只能**在「依赖与环境管理 → BDS」里由用户手动初始化：
            // 首次要下容器 + box64（几十兆、几分钟），放在启动路径里会让用户
            // 以为服务端卡死，失败时也没有地方显示原因。
            if (!BdsEnvironmentManager.isReady(termux.installer.rootDir)) {
                termux.emitLog("[bds] BDS 运行环境未初始化，拒绝启动")
                throw RuntimeException(
                    "BDS 专属运行环境尚未初始化。官方 BDS 是 x86_64 构建，" +
                        "需要先在「依赖与环境管理 → BDS」里点「初始化环境」（只需一次），" +
                        "完成后回到概览页启动即可"
                )
            }
        }
        syncBdsProperties(serverDir, config.localPort)
        restartAttempts = 0
        if (abortIfStartCancelled(startGeneration)) return
        termux.emitLog(
            if (check.needsBox64) {
                "[startMc] 启动官方 BDS ${core.version}（box64 转译，无 JVM）"
            } else {
                "[startMc] 启动官方 BDS ${core.version}（原生进程，无 JVM）"
            }
        )
        // 转译启动慢得多：244MB 主程序要经 box64 加载，冷启动常见几十秒到几分钟。
        // 只影响「多久没就绪算启动失败」，不影响已经跑起来的服务端。
        startupDeadlineMs = System.currentTimeMillis() + if (check.needsBox64) 300_000L else 60_000L
        processStartedAtMs = System.currentTimeMillis()
        termux.startBds(
            core.dirName,
            core.version,
            createExitHandler(config, core.dirName, BdsSupport.entryFile(serverDir).absolutePath)
        )
        repo.updateServerState { markRunningIfAlive(it) }
    }

    /**
     * 启动前确保 BDS 的 `server.properties` 存在且可跑。
     *
     * 三件事，缺一不可：
     *
     * 1. **文件必须存在**。BDS 1.21+ 按「可执行文件所在目录」找配置，而运行目录
     *    （`run/<服务器目录>`）里指向它的链接只有在服务器目录里已有该文件时才会建。
     *    所以必须先把它写到用户看得见的服务器目录里，运行目录那一层才链得上；
     *    否则 BDS 会在私有目录里自己生成一份，用户在文件管理里永远找不到。
     * 2. **`server-port` 跟 App 侧的端口同步**。BDS 运行期不重读该文件，写晚了等于没写。
     * 3. **`online-mode` 是用户的选择，不替用户改写**。只在「文件里没有这一项」时按
     *    离线补一个 false（首次生成配置的默认值）；已经是 true 就原样保留，仅打印警告。
     *
     *    警告的理由：正版验证要连微软的 Minecraft 服务，国内网络经常连不上 —— 那时
     *    BDS 会在启动约 75 秒后打印 `Could not connect to Minecraft services. This is
     *    required to accept connections in online mode.` 然后自己 `Server stop requested`，
     *    用户看到的就是「刚开就停」。这个判断交给用户，App 不再静默覆盖他的设置。
     */
    private fun syncBdsProperties(serverDir: File, port: Int) {
        try {
            val file = File(serverDir, BdsSupport.PROPERTIES_NAME)
            val before = if (file.isFile) runCatching { file.readText() }.getOrDefault("") else ""
            var after = before
            if (after.isBlank()) {
                after = DEFAULT_BDS_PROPERTIES.replace("{{port}}", port.toString())
                termux.emitLog("[bds] 已生成 server.properties（离线模式 online-mode=false）")
            } else {
                after = setProperty(after, "server-port", port.toString())
                when (readProperty(after, "online-mode")) {
                    null -> {
                        after = setProperty(after, "online-mode", "false")
                        termux.emitLog("[bds] server.properties 缺少 online-mode，已补为 false（离线模式）")
                    }
                    "true" -> {
                        /*
                         * 不覆盖用户的设置。在线模式连不上微软服务时 BDS 会自停，
                         * 但那是用户在网络可用时的正常选择（正版服），App 无权替他决定。
                         * 这里只把后果写在控制台，让他看到现象时能立刻对应上原因。
                         */
                        termux.emitLog(
                            "[bds] 警告：online-mode=true（正版验证）。若启动约 75 秒后出现 " +
                                "\"Could not connect to Minecraft services\" 并自行停止，" +
                                "说明当前网络到不了微软认证服务（国内常见），" +
                                "请到属性页把「在线模式」关掉改用离线模式"
                        )
                    }
                }
            }
            /*
             * 离线模式 + 白名单是 BDS 明确**禁止**的组合：
             * ```
             * ERROR] Using an allowlist without online authentication can be
             *        dangerous and is not allowed.
             * ```
             * 1.26 的内置默认 `allow-list` 是 true，只要 properties 没被读到就会踩这条
             * （现象：加载完世界立刻 `Quit correctly`，UI 一直停在"启动中"）。
             * 所以离线模式下必须显式写 false —— 用户想要白名单只能开在线模式。
             */
            if (readProperty(after, "online-mode") == "false" &&
                readProperty(after, "allow-list") != "false"
            ) {
                after = setProperty(after, "allow-list", "false")
                termux.emitLog("[bds] 已关闭 allow-list：离线模式不允许启用白名单（BDS 会拒绝启动）")
            }
            if (after != before) file.writeText(after)
            // 这一行是排障用的锚点：能确认文件真的落在公共存储、以及 BDS 拿到的键值
            termux.emitLog(
                "[bds] server.properties ${file.length()} 字节：" +
                    "online-mode=${readProperty(after, "online-mode") ?: "-"}, " +
                    "allow-list=${readProperty(after, "allow-list") ?: "-"}, " +
                    "server-port=${readProperty(after, "server-port") ?: "-"}"
            )
        } catch (e: Exception) {
            termux.emitLog("[bds] 写入 server.properties 失败（沿用配置文件既有值）：${e.message}")
        }
    }

    /** 读 `key=value` 形态的 BDS 属性（缺失返回 null） */
    private fun readProperty(text: String, key: String): String? =
        Regex("(?m)^\\s*${Regex.escape(key)}\\s*=\\s*(.*)$")
            .find(text)
            ?.groupValues
            ?.get(1)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    /** 写入/替换一条 `key=value`，其余行原样保留 */
    private fun setProperty(text: String, key: String, value: String): String {
        val pattern = Regex("(?m)^\\s*${Regex.escape(key)}\\s*=.*$")
        return when {
            pattern.containsMatchIn(text) -> text.replace(pattern, "$key=$value")
            text.isBlank() -> "$key=$value\n"
            else -> text.trimEnd() + "\n$key=$value\n"
        }
    }

    /** BDS 首次启动的默认配置（官方默认值，仅 online-mode 改为离线、端口由调用方填充） */
    private val DEFAULT_BDS_PROPERTIES = """
        server-name=Dedicated Server
        gamemode=survival
        force-gamemode=false
        difficulty=easy
        allow-cheats=false
        max-players=10
        online-mode=false
        allow-list=false
        server-port={{port}}
        server-portv6=19133
        enable-lan-visibility=true
        view-distance=32
        tick-distance=4
        player-idle-timeout=30
        max-threads=8
        level-name=Bedrock level
        level-seed=
        default-player-permission-level=member
        texturepack-required=false
        content-log-file-enabled=false
        compression-threshold=1
        compression-algorithm=zlib
        server-authoritative-movement=server-auth
        player-movement-score-threshold=20
        player-movement-distance-threshold=0.3
        player-movement-duration-threshold-in-ms=500
        correct-player-movement=false
        server-authoritative-block-breaking=false
    """.trimIndent() + "\n"

    /**
     * 真正 spawn 进程之前统一检查「本次启动是否已被用户取消」。
     *
     * @return true 表示已取消，调用方应立即 return，**不得**启动服务端。
     */
    private suspend fun abortIfStartCancelled(startGeneration: Long): Boolean {
        if (startGeneration == 0L) {
            // 非用户发起（崩溃自动重启 / 定时任务）：沿用原先的行为，在本轮启动前
            // 清掉历史上的「用户已请求停止」标记 —— 否则本轮的真实崩溃会被
            // createExitHandler 判成「用户主动停止」而漏报、也不自动重启。
            // 用户发起的启动在 beginStartRequest() 里已经清过一次。
            //
            // 但**准备期间**（本次退出之后）用户点的停止不能当历史标记清掉：
            // 那会让「点了停止 → 服务端照样启动」，而且下一次真实崩溃还会被
            // 判成用户主动停止而漏报。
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
        // 把状态复位回「未运行」，否则 UI 会一直停在启动中。
        repo.updateServerState {
            it.copy(isRunning = false, runningSinceMs = 0L, startupPhase = StartupPhase.Idle)
        }
        return true
    }

    /** Forge's ZipFileSystem cannot parse percent-encoded non-ASCII working paths on Java 25. */
    private suspend fun migrateToAsciiServerDir(
        config: McConfig,
        activeCore: InstalledCore
    ): Pair<McConfig, InstalledCore> {
        // 判据仍是 sanitize 幂等：合规的 ASCII 目录名一个字符都不会变，
        // 因此已经迁移过的服务器不会在每次启动时又被改名。
        if (sanitizeDirName(activeCore.dirName) == activeCore.dirName) return config to activeCore

        val source = termux.serverDirFor(activeCore.dirName)
        if (!source.isDirectory) throw RuntimeException("核心目录不存在：${source.absolutePath}")
        // 老的中文目录名：按统一规则重新生成（server-日期-核心-随机串），
        // 而不是清洗成 server-<sha256前12位> 这种无信息量的名字。
        // 去重必须看**同一父目录**：历史核心可能还在旧的私有目录下，
        // 拿统一存储根去判重会漏掉同目录里的同名目标。
        val migratedDirName = uniqueDirName(autoDirName(activeCore.core), emptySet(), source.parentFile!!)
        // 迁移必须留在**同一个根目录**内：跨根改名等于把老服务器的文件搬进新目录，
        // 违反「旧服务器原地保留」的约定，且外部存储与私有目录之间不是同一文件系统。
        val target = File(source.parentFile, migratedDirName)
        if (target.exists()) throw RuntimeException("无法迁移核心目录，目标目录已存在：${target.name}")
        if (!source.renameTo(target)) throw RuntimeException("无法迁移核心目录，请检查存储空间后重试")

        val migratedCore = activeCore.copy(dirName = migratedDirName)
        // 只改 installedCores 这一个字段，基于权威内存态原子完成；
        // 传整份 config 会把并发期间别的修改一起覆盖掉。
        val migratedConfig = repo.updateAndSaveConfig { current ->
            current.copy(
                installedCores = current.installedCores.map {
                    if (it.name == activeCore.name && it.dirName == activeCore.dirName) migratedCore else it
                }
            )
        }
        termux.emitLog("[startMc] 已迁移核心目录到 ASCII 名称：$migratedDirName")
        return migratedConfig to migratedCore
    }

    /**
     * 实际启动 MC 进程（内部方法，供 start 和崩溃重启调用）
     */
    /**
     * 按 Minecraft 版本推荐最低 Java 版本（服务端启动用，不覆盖基岩版）。
     *  - MC 26.1+ → Java 25（Paper 官方要求）
     *  - MC 1.21+ → Java 21；MC 1.17–1.20.4 → Java 17；MC ≤ 1.16 → Java 8
     * 解析失败返回 null（沿用用户选择）。
     */
    private suspend fun launchMc(config: McConfig, dirName: String, jarPath: String?, startGeneration: Long = 0L) {
        val serverDir = termux.serverDirFor(dirName)
        val activeCore = config.installedCores.find { it.name == config.activeCoreName }
        val coreType = activeCore?.core ?: config.selectedCore

        // ── 完全自定义启动命令模式 ──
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

        // 运行时以**用户选择的运行模式**（config.runtimeKind）为准，核心只决定启动哪些文件。
        // 用户选 PHP 就走 PHP 路径，选 Java 就走 JVM 路径；组合不成立时在这里明确报错，
        // 而不是替用户改掉选择。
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
        // Allay：默认同时绑定 IPv6（::），而 Termux 的 openjdk 判定「本机无 IPv6」
        // ⇒ 绑定 :: 会抛 UnsupportedAddressTypeException，网络接口起不来。
        // 所以：
        // 但现在这条判定已被绕过（Termux 靠兼容层、FCL 那套 JRE 本身就不查），
        // 因此只在**确实绑不上**时才强制关（见 McConfig.ipv6ListenAvailable）：
        //   - 能绑：首次生成配置写 enablev6=true，且**不再改写**已有配置 ——
        //     改不改由用户在 Allay 配置里自己决定；
        //   - 绑不上：沿用老行为，写 false 并每次启动纠正。
        if (coreType == ServerCore.Allay) {
            val settings = File(serverDir, "server-settings.yml")
            val forceDisableIpv6 = !config.ipv6ListenAvailable
            if (!settings.exists()) {
                settings.writeText(
                    "network-settings:\n" +
                        "  ip: 0.0.0.0\n" +
                        "  port: ${config.localPort}\n" +
                        "  enablev6: ${if (forceDisableIpv6) "false" else "true"}\n"
                )
                termux.emitLog(
                    if (forceDisableIpv6) {
                        "[startMc] 已生成 Allay 配置（禁用 IPv6 绑定，端口 ${config.localPort}）"
                    } else {
                        "[startMc] 已生成 Allay 配置（当前 JVM 支持 IPv6，保留 :: 绑定，端口 ${config.localPort}）"
                    }
                )
            } else {
                val current = settings.readText()
                var updated = if (forceDisableIpv6) {
                    current.replace(Regex("enablev6: *true"), "enablev6: false")
                } else {
                    current
                }
                updated = updated.replace(Regex("(\n  port: *)\\d+"), "$1${config.localPort}")
                if (updated != current) {
                    settings.writeText(updated)
                    termux.emitLog("[startMc] 已修正 Allay 配置（端口 ${config.localPort}）")
                }
            }
        }
        // PocketMine：需要官方定制 PHP（含 chunkutils2/encoding/leveldb/pmmpthread 等扩展）。
        // PMMP 官方不发布 Linux ARM64 PHP，使用社区 Android 原生编译版（ItzxDwi/AndroidPHP，aarch64），
        // 首次启动时下载到共享运行时目录，多服务器复用。运行时版本取用户所选 selectedPhpVersion。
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
            // PHP 可能是首次下载安装（耗时较长），spawn 之前再确认一次用户没有取消。
            if (abortIfStartCancelled(startGeneration)) return
            startupDeadlineMs = System.currentTimeMillis() + 20_000L
            processStartedAtMs = System.currentTimeMillis()
            termux.startPhp(phpBin.absolutePath, File(phpBin.parentFile, "php.ini").absolutePath, phar.absolutePath, dirName, createExitHandler(config, dirName, phar.absolutePath))
            repo.updateServerState { markRunningIfAlive(it) }
            return
        }
        // 按 MC 版本自动匹配所需 Java（如 Paper 26.1+ 要求 Java 25）：当前选择不足时自动升级并安装
        val mcVersion = activeCore?.version?.takeIf { it.isNotBlank() } ?: config.mcVersion
        val recommended = recommendedJavaForMinecraft(mcVersion, coreType)
        // 启动用的来源 = 用户在「运行环境」里选的那个，**全程不变**。
        // 自动匹配只调版本，见 requireVersionInVendor 的说明。
        val launchVendor = config.selectedJavaVendor
        /**
         * 自动切换 Java 版本时的来源策略：**来源永远停在用户选的那一个**。
         *
         * 早先这里会在所选来源不提供目标版本时，回退到「第一个提供该版本的来源」。
         * 后果是：用户在「运行环境」里明确选了 PRoot 容器，启动 Paper 26.1 时
         * 被静默改成 **Termux + Java 25** —— 而且这个改动会 `updateAndSaveConfig`
         * 落盘，用户的显式选择被永久覆盖，下次启动直接换了链路。
         *
         * 这不是「自动修复」，是把用户的显式选择当成可以推翻的建议。运行环境是
         * 用户唯一能指定「用哪个 glibc/bionic 世界跑服务端」的入口，换掉它就等于
         * 换掉整个运行前提（PRoot 的存在意义正是脱离 bionic）。
         *
         * 现在只允许在**同一来源内**调整版本；来源确实提供不了时明确报错，
         * 把「换来源还是换版本」的决定权交还给用户。
         */
        fun requireVersionInVendor(version: JavaVersion, reason: String): JavaVersion {
            val distro = config.prootDistro
            if (launchVendor.provides(version, distro)) return version
            val label = if (launchVendor == JavaVendor.Proot) {
                "${launchVendor.logName} 容器的 ${distro.displayName}"
            } else {
                launchVendor.logName
            }
            val available = launchVendor.availableVersions(distro).joinToString(" / ") { it.displayName }
            // 如果换个发行版就能装，直接把话说到底 —— 这才是这条错误最常见的解法，
            // 而「改用其他来源」对只想留在 PRoot 里的用户并不是想要的建议。
            val otherDistro = ProotDistro.entries.firstOrNull { distro2 ->
                distro2 != distro && version in launchVendor.availableVersions(distro2)
            }
            val advice = when {
                launchVendor == JavaVendor.Proot && otherDistro != null ->
                    "把「${distro.shortName}」切换到「${otherDistro.shortName}」即可使用 " +
                        "${version.displayName}（切发行版不会删除已装的其他 Java 版本）"
                else ->
                    "请在「运行环境」里改用其他来源，或换一个该来源支持的版本"
            }
            throw RuntimeException(
                "$reason，但当前来源「$label」不提供 ${version.displayName}" +
                    "（该来源可用：$available）。$advice；" +
                    "为避免换掉你选择的运行链路，这里不会自动切换来源。"
            )
        }
        val launchJava = if (recommended != null && config.selectedJavaVersion.ordinal < recommended.ordinal) {
            val target = requireVersionInVendor(
                recommended,
                "$mcVersion 需要 Java ${recommended.displayName} 及以上"
            )
            termux.emitLog("[startMc] $mcVersion 需要 Java ${target.displayName} 及以上（当前选择 ${config.selectedJavaVersion.displayName}），已自动切换")
            // 只改版本，**不动来源** —— 来源是用户的显式选择。
            runCatching {
                repo.updateAndSaveConfig { it.copy(selectedJavaVersion = target) }
            }
            target
        } else config.selectedJavaVersion
        // Forge ≤1.16 的 FML 只支持 Java 8/11。实测 Termux Bionic 版 openjdk-11（TUR）
        // 在 modlauncher 的 Worker-Bootstrap 线程上 libjvm.so 段错误（SIGSEGV），
        // 因此优先 Ubuntu glibc 的 Java 8；Java 11 仅作最后备选并在日志注明风险。
        val effectiveLaunchJava = if (coreType == ServerCore.Forge && isLegacyForgeMcVersion(mcVersion) &&
            launchJava != JavaVersion.Java8 && launchJava != JavaVersion.Java11
        ) {
            // 候选按「用户所选来源内可装」过滤，而不是只看装没装：
            // 来源不允许的版本即使装在别处也取不到 java。
            val distro = config.prootDistro
            val candidates = listOf(JavaVersion.Java8, JavaVersion.Java11)
                .filter { launchVendor.provides(it, distro) && termux.isJavaInstalled(it, launchVendor) }
            val fallback = candidates.firstOrNull()
                ?: throw RuntimeException(
                    "Forge $mcVersion 需要 Java 8 或 Java 11 运行（不支持 ${launchJava.displayName}），" +
                        "而当前来源「${launchVendor.logName}」" +
                        if (launchVendor.provides(JavaVersion.Java11, distro)) {
                            "尚未安装 Java 8 / Java 11。请在「Java 管理」卡片安装 Java 8（推荐，Ubuntu 环境稳定）后重试"
                        } else {
                            "不提供 Java 8 / Java 11。请在「运行环境」里改用 PRoot 容器或 Termux Java（二者都提供 Java 8/11）后重试"
                        }
                )
            if (fallback == JavaVersion.Java11) {
                termux.emitLog("[startMc] 警告：TUR Java 11 为 Bionic 构建，运行 Forge ≤1.16 可能触发 libjvm 段错误；建议安装 Java 8（Ubuntu）")
            }
            termux.emitLog("[startMc] Forge $mcVersion 不支持 ${launchJava.displayName} 运行，已自动切换 ${fallback.displayName}")
            // 同样是只改版本、不改来源：以前这里无条件写 launchVendor = Termux，
            // 会把用户选的 PRoot 容器换掉，甚至在 Java 8 已归 PRoot 后写出
            // 「Termux + Java 8」这种列表里不存在的组合。
            runCatching {
                repo.updateAndSaveConfig { it.copy(selectedJavaVersion = fallback) }
            }
            fallback
        } else launchJava
        // Allay 官方要求 Java 21+：低于 21 自动切换，未安装则明确报错
        val finalLaunchJava = if (coreType == ServerCore.Allay && effectiveLaunchJava.ordinal < JavaVersion.Java21.ordinal) {
            requireVersionInVendor(JavaVersion.Java21, "Allay 需要 Java 21 运行（当前 ${effectiveLaunchJava.displayName} 未满足）")
            if (!termux.isJavaInstalled(JavaVersion.Java21, launchVendor)) {
                throw RuntimeException("Allay 需要 Java 21 运行（当前 ${effectiveLaunchJava.displayName} 未满足），请先安装 Java 21 后重试")
            }
            termux.emitLog("[startMc] Allay 需要 Java 21 及以上（当前 ${effectiveLaunchJava.displayName}），已自动切换")
            runCatching {
                repo.updateAndSaveConfig { it.copy(selectedJavaVersion = JavaVersion.Java21) }
            }
            JavaVersion.Java21
        } else effectiveLaunchJava
        // 只对 Termux 来源做运行时修复：FCL 的 JRE 是整包解压出来的完整运行时，
        // 不存在「缺件、靠 apt 补装」这种状态，跑 apt 修复只会白折腾。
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
            effectiveLaunchJava != JavaVersion.Java8 && !termux.repairFontRuntime()) {
            // Forge/NeoForge 初始化 Minecraft 字体配置；旧环境可能在安装依赖前已下载核心。
            termux.emitLog("[startMc] 字体运行库仍未通过校验；已保留无图形模式启动参数")
        }
        val launchArgs = when (coreType) {
            ServerCore.Spigot, ServerCore.CraftBukkit -> {
                val coreJar = jarPath?.let(::File)
                    ?: throw RuntimeException("${coreType.displayName} 核心入口缺失，请检查导入目录")
                bukkitLaunchArguments(serverDir, coreJar)
            }
            ServerCore.Forge -> forgeLaunchArguments(
                serverDir, effectiveLaunchJava, launchVendor, downloads.installerMavenMirror, jarPath
            )
            ServerCore.NeoForge -> neoforgeLaunchArguments(
                serverDir, finalLaunchJava, launchVendor, jarPath
            )
            ServerCore.Quilt -> {
                val launchJar = jarPath?.let(::File)?.takeIf { it.isFile }
                    ?: File(serverDir, "quilt-server-launch.jar")
                if (launchJar.exists()) "-jar ${launchJar.absolutePath}"
                else throw RuntimeException("Quilt 启动文件缺失，请重新下载安装核心")
            }
            ServerCore.PowerNukkitX -> {
                val coreJar = jarPath?.let(::File)
                    ?: throw RuntimeException("PowerNukkitX 核心入口缺失，请检查导入目录")
                val mainClass = powerNukkitXMainClass(coreJar)
                    ?: throw RuntimeException("PowerNukkitX 核心缺少可识别的启动入口（org.powernukkitx.Server/cn.nukkit.Nukkit），请重新下载")
                val languageArg = if (mainClass == "cn.nukkit.Nukkit") " --language=chs" else ""
                "--add-opens=java.base/java.lang=ALL-UNNAMED -cp '${coreJar.absolutePath}:${File(serverDir, "libs").absolutePath}/*' $mainClass$languageArg"
            }
            else -> if (jarPath == null) ServerCoreDetector.detect(serverDir).launchArgs else null
        }
        if (launchArgs == null && jarPath == null) {
            throw RuntimeException("未找到可启动的 JAR；导入内容未被修改，请检查服务器目录")
        }
        // 真正 spawn 之前的最后一道取消检查：Java 自动切换、autoRepairRuntime、
        // 字体库安装等都可能耗时很久，用户完全可能在这期间点了「停止」。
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
            onExit = createExitHandler(config, dirName, jarPath)
        )
        repo.updateServerState { markRunningIfAlive(it) }
    }

    /**
     * 启动返回的瞬间进程可能已退出：此时退出回调的停止/失败状态优先，
     * 不能在这里把 ServerState 覆盖回“运行中”。
     */
    private fun markRunningIfAlive(state: com.mineserve.mobile.data.ServerState): com.mineserve.mobile.data.ServerState {
        if (!termux.isMcRunning()) return state
        return if (state.startupPhase.progress <= StartupPhase.PreparingEnvironment.progress) {
            state.copy(isRunning = true, runningSinceMs = 0L, startupPhase = StartupPhase.PreparingEnvironment)
        } else state.copy(isRunning = true, runningSinceMs = 0L)
    }

    /** 提取 onExit 处理器，供 launchMc 和 startMcCustom 共用。 */
    private fun createExitHandler(config: McConfig, dirName: String, jarPath: String?): (Int) -> Unit = { code ->
        // 进程已经确定退出：撤掉「启动在途」保护，让看门狗/UI 能立刻反映真实状态。
        termux.clearStartInFlight()
        val uptimeMs = System.currentTimeMillis() - processStartedAtMs
        val failedDuringStartup = System.currentTimeMillis() <= startupDeadlineMs
        // 稳定运行过就先清零退避计数，让"偶发崩溃"和"持续崩溃"区别对待
        resetRestartBackoffIfStable()
        repo.updateServerState {
            it.copy(
                isRunning = false,
                startupPhase = if (code == 0) StartupPhase.Idle else StartupPhase.Failed
            )
        }
        Log.w(TAG, "MC process exited code=$code, uptime=${uptimeMs}ms, autoRestart=${config.autoRestartOnCrash}")
        /*
         * 判定"是否属于异常退出"。
         *
         * 历史逻辑是 `code == 0 && uptime < 5000` 才算异常。这条规则有个副作用：
         * 服务端**确实正常退出**（exit=0）但运行不足 5 秒时，会被判成崩溃，
         * 于是生成崩溃报告 + 弹通知 + 自动重启。实测日志里出现过
         * `Done (0.251s)!` 后 2 秒被 `Stopping the server`，Minexa 报
         * `[crash] 检测到异常退出(exit=0)` —— 服务端其实是被正常停掉的。
         *
         * 第二版判定：只有「**启动窗口内**就退出」才按异常处理
         *   - failedDuringStartup：20s 启动窗口还没过（进程根本没起来）
         *   - code != 0：非零退出码，本来就是异常
         *   - exit=0 且已过启动窗口 → 视为用户主动停止，走正常停止路径
         *
         * 第二版仍有一个副作用（用户实测反馈）：
         * **在启动后 20 秒内点「停止」**，服务端几秒后以 exit=0 正常关停，
         * 但此时启动窗口还没过 → failedDuringStartup 为 true → 误弹崩溃报告。
         * 报告里那条 `NoClassDefFoundError: com.sun.jna.Native` 是启动过程中
         * 某个 OSHI/JNA 模组留下的历史日志，被 captureCrash 当作"最近日志"
         * 一并打包，与"停止"这个动作毫无关系，却极容易被误读成停止导致的崩溃。
         *
         * 第三版（当前）：显式记录用户的停止请求 —— 只要在退出前有过一次
         * 主动停止请求，就**一律按正常停止处理**，不再生成崩溃报告。
         * 理由：用户已经表达了"我要停"，此时再弹崩溃报告属于纯粹的噪音。
         */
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
            // Cover console `stop` / in-game stop / widget / scheduled exits uniformly.
            controllerScope.launch { syncStandbyAfterStop() }
            com.mineserve.mobile.service.AutomationEventCoordinator.onServerStopped(app)
        }
        if (abnormalExit) {
            // stdout writer 在进程退出哨兵后完成 flush，稍候再读文件避免报告缺失尾部。
            try { Thread.sleep(200) } catch (e: InterruptedException) { Thread.currentThread().interrupt() }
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
                // 启动窗口内 exit=0：测试核心、缺 EULA、配置错误等常见表现
                "服务端启动阶段即退出 (exit=$code)，请检查配置或核心是否匹配"
            } else if (willAutoRestart) {
                "服务端异常退出 (exit=$code)，稍后自动重启"
            } else {
                "服务端异常退出 (exit=$code)"
            }
            val failure = StartupFailure(code, reportPath, detail)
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
                // 指数退避：连续失败的重启间隔逐次翻倍，避免"秒退"形成启动风暴
                val backoffMs = restartBackoffMs(restartAttempts)
                Log.i(
                    TAG,
                    "崩溃自动重启中... (attempt $restartAttempts/$maxRestartAttempts, " +
                        "退避 ${backoffMs / 1000}s)"
                )
                termux.emitLog("[restart] 服务端异常退出，${backoffMs / 1000}s 后自动重启（第 $restartAttempts/$maxRestartAttempts 次）")
                // 记下本次异常退出的时刻：退避窗口内用户点「停止」的话，停止标记会晚于它。
                val exitAtMs = System.currentTimeMillis()
                synchronized(autoRestartLock) {
                    autoRestartJob?.cancel()
                    autoRestartJob = controllerScope.launch {
                        try {
                            delay(backoffMs)
                            // 退避期间收到过停止请求就放弃这次重启。
                            // 旧代码是无条件 launchMc()，而 launchMc 内部还会 clearUserStopRequest()：
                            // 用户明确点了停止、并且已经看到"已停服"，退避到点后服务端却被重新拉起，
                            // 停止标记也被清掉，下一轮崩溃还会再弹一次崩溃通知。
                            val stopAt = userStopRequestedAtMs
                            if (stopAt != 0L && stopAt >= exitAtMs) {
                                Log.i(TAG, "退避期间收到停止请求，取消本次自动重启")
                                termux.emitLog("[restart] 已收到停止请求，取消自动重启")
                            } else {
                                // 标记本轮自动重启的起点：launchMc 内部准备阶段很长，
                                // 期间用户点停止必须能中止（见 abortIfStartCancelled）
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

    /**
     * Forge 1.17+ writes unix_args.txt, while Forge 1.12.2 and older writes a
     * top-level forge-*.jar.  The installer jar itself remains server.jar.
     */
    private suspend fun forgeLaunchArguments(
        serverDir: File,
        javaVersion: JavaVersion,
        javaVendor: JavaVendor = JavaVendor.Termux,
        mirrorUrl: String? = null,
        configuredJarPath: String? = null
    ): String {
        // 来宾判定统一走谓词：以前这里只有 `javaVersion == Java8` 一处判断，
        // 新增 Proot 来源后必须同步，否则会出现「启动走容器、路径按宿主拼」。
        val isGuest = isProotGuestRuntime(termux.selectedProotVendor, javaVersion)
        serverDir.walkTopDown()
            .firstOrNull { it.name == "unix_args.txt" }
            ?.let {
                termux.emitLog("[startMc] Forge 启动方式: unix_args.txt")
                return "@${it.absolutePath}"
            }

        // Forge 1.12-1.16 installers leave the launchable jar at the top level
        // (a ServerLaunchWrapper with a Class-Path manifest) or inside
        // libraries/net/minecraftforge/forge/**, while server.jar stays the
        // installer. Search both so a completed install is recognized.
        findLegacyForgeServerJar(serverDir, javaVersion)?.let { jar ->
            termux.emitLog("[startMc] Forge 旧版启动方式: ${jar.name}")
            // 来宾链路里服务端在 `cd /srv/mineserve` 之后启动。这里必须传**相对路径**，
            // 否则 Android 宿主绝对路径会指向 bind 挂载之外的文件，容器内解析不到。
            return if (isGuest) {
                "-jar '${jar.relativeTo(serverDir).invariantSeparatorsPath}'"
            } else {
                "-jar ${jar.absolutePath}"
            }
        }

        // 混合端（Arclight / Mohist / CatServer / Magma）：自带独立可执行 JAR，无需 unix_args.txt
        configuredJarPath?.let(::File)?.takeIf {
            it.isFile && !isForgeInstallerJar(it, serverDir, javaVersion) &&
                ServerCoreDetector.inspectInstallerJar(it) == null
        }?.let { hybridJar ->
            termux.emitLog("[startMc] Forge/混合端启动方式: ${hybridJar.name}")
            return if (isGuest) {
                "-jar '${hybridJar.relativeTo(serverDir).invariantSeparatorsPath}'"
            } else {
                "-jar ${hybridJar.absolutePath}"
            }
        }

        // 来宾链路的下载可能把 installer 留在原始的 forge-*.jar 名字下。
        // 宿主链路（Java 17/25）保持原有的 server.jar-only 恢复行为。
        val installerCandidates = buildList {
            add(File(serverDir, "server.jar"))
            serverDir.listFiles()
                ?.filter { it.isFile && it.name.startsWith("forge-") && it.name.endsWith(".jar") }
                ?.forEach(::add)
        }.distinctBy { it.absolutePath }
        val installerJar = installerCandidates.firstOrNull {
            isForgeInstallerJar(it, serverDir, javaVersion)
        }
        if (installerJar != null) {
            termux.emitLog("[startMc] Forge 安装产物不完整，正在自动执行安装器补全启动文件...")
            val outcome = downloads.runInstallerWithRetry(
                installerJar.absolutePath,
                serverDir,
                "Forge",
                File(termux.installer.rootDir, "tmp").apply { mkdirs() },
                javaVersion,
                javaVendor,
                mirrorUrl
            )
            if (outcome.code == 0) {
                serverDir.walkTopDown().firstOrNull { it.name == "unix_args.txt" }?.let { unixArgs ->
                    termux.emitLog("[startMc] Forge 启动文件已补全: unix_args.txt")
                    return "@${unixArgs.absolutePath}"
                }
                findLegacyForgeServerJar(serverDir, javaVersion)?.let { jar ->
                    termux.emitLog("[startMc] Forge 旧版服务端文件已修复: ${jar.name}")
                    return if (isGuest) {
                        "-jar '${jar.relativeTo(serverDir).invariantSeparatorsPath}'"
                    } else {
                        "-jar ${jar.absolutePath}"
                    }
                }
            }
            throw RuntimeException("Forge 服务端部署不完整，请检查网络后重新下载安装核心")
        }

        throw RuntimeException("Forge 启动文件缺失：未找到 unix_args.txt 或 forge-*.jar，请重新下载安装核心")
    }

    private suspend fun neoforgeLaunchArguments(
        serverDir: File,
        javaVersion: JavaVersion,
        javaVendor: JavaVendor,
        configuredJarPath: String? = null
    ): String {
        val isGuest = isProotGuestRuntime(termux.selectedProotVendor, javaVersion)
        File(serverDir, "libraries/net/neoforged")
            .takeIf { it.isDirectory }
            ?.walkTopDown()
            ?.firstOrNull { it.name == "unix_args.txt" }
            ?.let { return "@${it.absolutePath}" }
        serverDir.walkTopDown()
            .firstOrNull { it.name == "unix_args.txt" }
            ?.let { return "@${it.absolutePath}" }

        // 混合端（如 Arclight-NeoForge / Mohist-NeoForge）自带独立启动 JAR
        configuredJarPath?.let(::File)?.takeIf {
            it.isFile && ServerCoreDetector.inspectInstallerJar(it) == null
        }?.let { hybridJar ->
            return if (isGuest) {
                "-jar '${hybridJar.relativeTo(serverDir).invariantSeparatorsPath}'"
            } else {
                "-jar ${hybridJar.absolutePath}"
            }
        }

        // 若目录内有未安装的 NeoForge installer JAR，尝试自动执行补全
        val installerJar = serverDir.listFiles { f -> f.isFile && f.name.endsWith(".jar", true) }
            ?.firstOrNull { ServerCoreDetector.inspectInstallerJar(it)?.core == ServerCore.NeoForge }
        if (installerJar != null) {
            termux.emitLog("[startMc] NeoForge 启动文件缺失，正在执行安装器 ${installerJar.name}...")
            downloads.prepareNeoForgeLibraries(installerJar, serverDir)
            val outcome = downloads.runInstallerWithRetry(
                installerJar.absolutePath,
                serverDir,
                "NeoForge",
                File(termux.installer.rootDir, "tmp").apply { mkdirs() },
                javaVersion,
                javaVendor
            )
            if (outcome.code == 0) {
                serverDir.walkTopDown().firstOrNull { it.name == "unix_args.txt" }?.let {
                    return "@${it.absolutePath}"
                }
            }
        }
        throw RuntimeException("NeoForge 启动文件缺失，请重新下载安装核心")
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        cancelAutoRestart()
        // 标记由 TermuxRuntime.stopMc() 内部统一打上（见那里的说明），
        // 这里只需发出停止请求即可。
        termux.stopMc()
        repo.updateServerState {
            it.copy(isRunning = false, runningSinceMs = 0L, startupPhase = StartupPhase.Idle)
        }
        syncStandbyAfterStop()
    }

    /**
     * 优雅停止（用户点「停止」按钮走这条）。
     *
     * 与 [stop] 的区别：**没有强制兜底**。发完 `stop` 一直等到服务端自己退出；
     * 超时也不强杀，而是返回 false 并保持 `isRunning = true` ——
     * 此时界面上仍是运行态，用户可以点「强制停止」显式承担数据风险。
     *
     * 这样做的原因见 [TermuxRuntime.stopMcGraceful]：旧行为 5 秒强杀会在
     * 大世界落盘中途 SIGKILL，直接表现为「停止后存档回档」。
     *
     * @return true 表示服务端已退出；false 表示仍在关停中。
     */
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

    /**
     * 强制停止：立即结束进程，不等待落盘。
     *
     * 调用方（UI）必须已经拿到用户的显式确认 —— 这里不做任何二次询问。
     */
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

        /** 崩溃重启退避的上限（60s），避免长间隔让用户误以为不再重启。 */
        private const val MAX_RESTART_BACKOFF_MS = 60_000L

        /**
         * 「用户已请求停止」标记的有效期。
         *
         * 点了停止之后，服务端要先跑完 `stop` 命令、落盘、再退出，实测可能
         * 花十几秒（大世界尤其慢）。这个宽限窗口必须覆盖这段延迟，否则
         * 服务端退出时标记已过期，又会被判成异常退出。
         *
         * 取 5 分钟：远大于正常关停耗时，同时保证"停完之后过很久才发生的
         * 真实崩溃"仍能被正确判定为异常（那种情况标记早该失效了）。
         */
        private const val USER_STOP_GRACE_MS = 5 * 60_000L

        /** 进程存活超过 5 分钟即视为启动成功，下次崩溃重启从最短间隔重新开始。 */
        private const val RESTART_BACKOFF_RESET_MS = 5 * 60_000L

        /**
         * 在 servers 目录下为 [base] 找一个未被占用的目录名（静态版，需自行传入已占用集合）。
         *
         * 冲突时依次尝试 `base_2`、`base_3`… 判重同时看磁盘目录与 [taken]（已登记的核心）。
         */
        fun uniqueDirName(base: String, taken: Set<String>, serversDir: File): String =
            ServerDirNaming.uniqueDirName(base, taken, serversDir)

        fun autoDirName(core: ServerCore, dateMs: Long = System.currentTimeMillis()): String =
            ServerDirNaming.autoDirName(core, dateMs)

        fun autoDirNameByKind(kind: String, dateMs: Long = System.currentTimeMillis()): String =
            ServerDirNaming.autoDirNameByKind(kind, dateMs)

        fun coreSlug(core: ServerCore): String =
            ServerDirNaming.coreSlug(core)

        fun dirNameForDisplayName(
            displayName: String,
            core: ServerCore = ServerCore.Unknown,
            kind: String? = null
        ): String = ServerDirNaming.dirNameForDisplayName(displayName, core, kind)

        fun sanitizeDirName(name: String): String =
            ServerDirNaming.sanitizeDirName(name)
    }
}
