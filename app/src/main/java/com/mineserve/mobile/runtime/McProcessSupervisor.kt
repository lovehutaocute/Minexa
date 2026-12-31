package com.mineserve.mobile.runtime

import android.system.Os
import android.util.Log
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.JvmFlavor
import com.mineserve.mobile.data.ProotContainerProfile
import com.mineserve.mobile.ui.TerminalContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock

/** 启动托管服务端进程的参数包，供 [McProcessSupervisor] 与子启动器复用。 */
internal data class ManagedProcessSpec(
    val label: String,
    val command: List<String>,
    val env: Map<String, String>,
    val serverDir: File,
    val logFile: File,
    val pidProbePrefix: String? = null,
    val watchBdsQuitGuard: Boolean = false,
    val captureNativeAbort: Boolean = false,
    val onExit: (Int) -> Unit
)

/**
 * 托管服务端进程与 PTY 终端监督器：
 *  - startMc / startPhp / startBds / startMcCustom：串行化启动与按实例进程复用
 *  - stopMc / stopMcGraceful / forceStopMc：优雅停止、取消早期启动与强制清理孤儿
 *  - startContainerInteractiveShell / execTermux / execContainerCommand：交互式 PTY 与容器终端执行
 */
internal class McProcessSupervisor(
    private val paths: RuntimePaths,
    private val termuxInstaller: TermuxBootstrapInstaller,
    private val executor: CommandExecutor,
    private val logger: RuntimeSessionLogger,
    private val launchCommandBuilder: JvmLaunchCommandBuilder,
    private val trustStoreManager: TrustStoreManager,
    private val diagnostics: RuntimeDiagnosticsSampler,
    private val prootManager: ProotContainerManager,
    private val mcProcessLock: Any
) {
    /** MC 服务器进程（null 表示未启动） */
    @Volatile
    internal var mcProcess: Process? = null

    @Volatile
    internal var mcPid: Int? = null

    /** Java PID identified for this launch; never rescan into an installer or older server. */
    @Volatile
    internal var mcServerPid: Int? = null

    @Volatile
    private var mcServerDir: File? = null

    /** MC 进程的 stdin，用于发送命令 */
    @Volatile
    private var mcStdin: OutputStream? = null

    @Volatile
    private var mcTerminalCols = 80

    @Volatile
    private var mcTerminalRows = 24

    /**
     * 串行化「启动服务端」这件事。
     *
     * [startMc] / [startPhp] / [startMcCustom] 都是同样的三步：
     * 「读 mcProcess 判断是否已在跑 → spawn 进程 → [trackMcProcess] 写入」。
     * 用独立可重入锁防止崩溃自动重启与手动启动同时拉起双进程。
     */
    private val mcLaunchLock = ReentrantLock()

    /** 持 [mcLaunchLock] 执行 [block]；供各 start* 入口做启动串行化。 */
    private inline fun <T> withLaunchLock(block: () -> T): T {
        mcLaunchLock.lock()
        try {
            return block()
        } finally {
            mcLaunchLock.unlock()
        }
    }

    /** 持锁复用同目录存活进程，准备日志文件并清理该目录遗留孤儿进程。 */
    private inline fun runExclusiveServerLaunch(
        dirName: String,
        clearNativeAbort: Boolean = false,
        crossinline block: (serverDir: File, logFile: File) -> Process
    ): Process = withLaunchLock {
        reuseLiveMcProcess(dirName)?.let { return@withLaunchLock it }
        val serverDir = paths.serverDirFor(dirName)
        val logFile = logger.prepareMcLogFile(serverDir)
        diagnostics.killOrphanMcProcess(serverDir)
        if (clearNativeAbort) {
            logger.lastNativeAbortDiagnostics = null
        }
        block(serverDir, logFile)
    }

    /**
     * 最近一次「用户主动停止」请求的时间戳（0 = 从未请求过）。
     */
    @Volatile
    var lastUserStopRequestAtMs: Long = 0L
        private set

    /** 启动代际计数：每次「用户发起的启动」递增。 */
    private val startGeneration = AtomicLong(0L)

    /** 「启动在途」窗口起点（毫秒时间戳，0 表示没有启动在进行）。 */
    @Volatile
    private var startInFlightAtMs = 0L

    /** 撤掉在途标记后的缓冲期终点。 */
    @Volatile
    private var startupGraceUntilMs = 0L

    private val terminalShellLauncher = TerminalShellLauncher(
        paths = paths,
        termuxInstaller = termuxInstaller,
        executor = executor,
        prootManager = prootManager
    )

    private val bdsLauncher = BdsProcessLauncher(
        paths = paths,
        executor = executor,
        logger = logger,
        launchCommandBuilder = launchCommandBuilder,
        prootManager = prootManager,
        startManagedProcess = ::launchManagedServerProcess
    )

    private val jvmLauncher = JvmProcessLauncher(
        paths = paths,
        executor = executor,
        logger = logger,
        launchCommandBuilder = launchCommandBuilder,
        trustStoreManager = trustStoreManager,
        prootManager = prootManager,
        startManagedProcess = ::launchManagedServerProcess
    )

    fun sendMcRawBytes(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val (proc, stdin) = synchronized(mcProcessLock) { mcProcess to mcStdin }
        if (proc is PtyProcess) {
            return runCatching {
                proc.writeRaw(bytes)
                true
            }.getOrDefault(false)
        }
        return runCatching {
            stdin?.let { out ->
                synchronized(out) {
                    out.write(bytes)
                    out.flush()
                }
                true
            } ?: false
        }.getOrDefault(false)
    }

    fun resizeMcTerminal(cols: Int, rows: Int) {
        val c = cols.coerceAtLeast(20)
        val r = rows.coerceAtLeast(6)
        mcTerminalCols = c
        mcTerminalRows = r
        logger.mcTerminalBuffer.resize(c, r)
        val pty = synchronized(mcProcessLock) { mcProcess as? PtyProcess }
        pty?.resize(c, r)
        logger.notifyTerminalUpdated()
    }

    fun clearMcTerminal() {
        logger.mcTerminalBuffer.clear()
        logger.notifyTerminalUpdated()
    }

    /** 根据容器类型启动对应的持久交互式 PTY Shell。 */
    fun startContainerInteractiveShell(
        container: TerminalContainer,
        cols: Int,
        rows: Int,
        onRawBytes: (ByteArray, Int) -> Unit,
        onExit: (Int) -> Unit
    ): PtyProcess? = terminalShellLauncher.startContainerInteractiveShell(
        container,
        cols,
        rows,
        onRawBytes,
        onExit
    )

    /** 为终端标签页拉起持久交互式 PTY Shell（优先内置 libmksh.so，退回 bash / /system/bin/sh）。 */
    fun startInteractiveShell(
        cols: Int,
        rows: Int,
        onRawBytes: (ByteArray, Int) -> Unit,
        onExit: (Int) -> Unit
    ): PtyProcess? = terminalShellLauncher.startInteractiveShell(cols, rows, onRawBytes, onExit)

    /**
     * 执行 Termux shell 命令，输出逐行回调（Termux 终端面板专用，不与 MC 日志混流）。
     */
    fun execTermux(command: String, onLine: (String) -> Unit): Int =
        terminalShellLauncher.execTermux(command, onLine = onLine)

    /** 按指定容器执行一次性终端命令（主要供无 PTY 场景降级使用）。 */
    fun execContainerCommand(
        container: TerminalContainer,
        command: String,
        onProcessStarted: ((Process) -> Unit)? = null,
        onLine: (String) -> Unit
    ): Int = terminalShellLauncher.execContainerCommand(container, command, onProcessStarted, onLine)

    private fun launchManagedServerProcess(spec: ManagedProcessSpec): Process = launchManagedServerProcess(
        label = spec.label,
        command = spec.command,
        env = spec.env,
        serverDir = spec.serverDir,
        logFile = spec.logFile,
        pidProbePrefix = spec.pidProbePrefix,
        watchBdsQuitGuard = spec.watchBdsQuitGuard,
        captureNativeAbort = spec.captureNativeAbort,
        onExit = spec.onExit
    )

    private fun launchManagedServerProcess(
        label: String,
        command: List<String>,
        env: Map<String, String>,
        serverDir: File,
        logFile: File,
        pidProbePrefix: String? = null,
        watchBdsQuitGuard: Boolean = false,
        captureNativeAbort: Boolean = false,
        onExit: (Int) -> Unit
    ): Process = ServerProcessRunner.startAndMonitor(
        ServerProcessRunner.LaunchRequest(
            label = label,
            command = command,
            env = env,
            workingDir = serverDir,
            logFile = logFile,
            pidProbePrefix = pidProbePrefix,
            cols = mcTerminalCols,
            rows = mcTerminalRows,
            watchBdsQuitGuard = watchBdsQuitGuard,
            sessionLogLock = logger.sessionLogLock,
            onLogRotated = { logger.onConsoleLogRotated(logFile) },
            trackProcess = ::trackMcProcess,
            clearIfCurrent = ::clearMcProcessIfCurrent,
            onRawBytes = { bytes, len ->
                logger.mcTerminalBuffer.feedBytes(bytes, len)
                logger.notifyTerminalUpdated()
            },
            onLine = { line -> executor.emit(line) },
            onAbortCheck = if (captureNativeAbort) diagnostics::captureNativeAbortIfNeeded else null,
            onExit = onExit
        )
    )

    /**
     * 直接用 ProcessBuilder 启动 MC 服务（不再依赖 tmux）。
     */
    fun startMc(
        jarPath: String,
        maxHeapMb: Int,
        dirName: String,
        javaVersion: JavaVersion = JavaVersion.Java17,
        onExit: (Int) -> Unit,
        launchArgs: String? = null,
        appendNogui: Boolean = true,
        jvmFlavor: JvmFlavor = JvmFlavor.PatchedJdk,
        javaVendor: JavaVendor = JavaVendor.Termux,
        mobileJvmOptimizationsEnabled: Boolean = true
    ): Process {
        Log.i(TAG, "startMc: jar=$jarPath heap=${maxHeapMb}m dirName=$dirName vendor=$javaVendor")
        return runExclusiveServerLaunch(dirName, clearNativeAbort = true) { serverDir, logFile ->
            jvmLauncher.launchMc(
                jarPath = jarPath,
                maxHeapMb = maxHeapMb,
                javaVersion = javaVersion,
                serverDir = serverDir,
                logFile = logFile,
                onExit = onExit,
                launchArgs = launchArgs,
                appendNogui = appendNogui,
                jvmFlavor = jvmFlavor,
                javaVendor = javaVendor,
                mobileJvmOptimizationsEnabled = mobileJvmOptimizationsEnabled
            )
        }
    }

    /** 用 PocketMine 专用 PHP 运行 PocketMine-MP。 */
    fun startPhp(
        phpBinaryPath: String,
        phpIniPath: String,
        pharPath: String,
        dirName: String,
        onExit: (Int) -> Unit
    ): Process {
        Log.i(TAG, "startPhp: php=$phpBinaryPath phar=$pharPath dirName=$dirName")
        return runExclusiveServerLaunch(dirName) { serverDir, logFile ->
            val phpLoader = paths.nativePhpLoader()
                ?: throw RuntimeException("缺少原生 PHP 加载器 (${NativeLibraryBundler.PHP_LOADER_LIB})，请重新安装应用")
            File(phpBinaryPath).let { phpFile ->
                if (phpFile.isFile && phpFile.canWrite()) {
                    runCatching { Os.chmod(phpFile.absolutePath, 0b100_100_100) }
                }
            }
            val env = LinkedHashMap(executor.termuxEnv()).apply {
                put("PHPRC", phpIniPath)
                put("HOME", File(paths.appContext.filesDir, "home").apply { mkdirs() }.absolutePath)
                put("TMPDIR", File(paths.appContext.cacheDir, "tmp").apply { mkdirs() }.absolutePath)
            }
            Log.i(TAG, "startPhp via libphploader.so: $phpBinaryPath ${File(pharPath).name}")
            launchManagedServerProcess(
                label = "php-native",
                command = listOf(phpLoader.absolutePath, phpBinaryPath, File(pharPath).name, "--no-wizard"),
                env = env,
                serverDir = serverDir,
                logFile = logFile,
                onExit = onExit
            )
        }
    }

    /** 启动官方基岩版 BDS。 */
    fun startBds(dirName: String, version: String, onExit: (Int) -> Unit): Process {
        Log.i(TAG, "startBds: dirName=$dirName version=$version")
        return runExclusiveServerLaunch(dirName) { serverDir, logFile ->
            bdsLauncher.launchBds(dirName, version, serverDir, logFile, onExit)
        }
    }

    /** BDS 用的容器画像（固定为 Jammy）。 */
    fun bdsContainerProfile(): ProotContainerProfile = bdsLauncher.bdsContainerProfile()

    /** 准备 BDS 用的 glibc 容器（PRoot Ubuntu rootfs + proot 本身）。 */
    suspend fun prepareBdsContainer(
        profile: ProotContainerProfile,
        onProgress: (Int) -> Unit = {}
    ): Boolean = bdsLauncher.prepareBdsContainer(profile, onProgress)

    /** 初始化收尾的实测：在容器里真正跑一次 box64。 */
    fun verifyBdsBox64(profile: ProotContainerProfile, bdsRoot: File): String? =
        bdsLauncher.verifyBdsBox64(profile, bdsRoot)

    /** 在 BDS 用的同一个 PRoot 容器里做一次出网自检。 */
    suspend fun probeBdsNetwork(dirName: String?): List<String> =
        bdsLauncher.probeBdsNetwork(dirName)

    /** 使用完全自定义命令启动 MC 服务端。 */
    fun startMcCustom(
        command: String,
        dirName: String,
        onExit: (Int) -> Unit,
        jvmFlavor: JvmFlavor = JvmFlavor.PatchedJdk,
        javaVendor: JavaVendor = JavaVendor.Termux,
        javaVersion: JavaVersion? = null
    ): Process {
        Log.i(TAG, "startMcCustom: command=$command dirName=$dirName vendor=$javaVendor version=$javaVersion")
        return runExclusiveServerLaunch(dirName) { serverDir, logFile ->
            val rcFile = runCatching { paths.ensureShellRcFile(javaVersion, javaVendor, jvmFlavor) }.getOrNull()
            val nativeShell = paths.nativeShellBinary()
                ?: File("/system/bin/sh")
            val customCmd = if (rcFile != null) {
                listOf(
                    nativeShell.absolutePath,
                    "-c",
                    ". ${paths.shellQuote(rcFile.absolutePath)}; cd '$serverDir' && $command"
                )
            } else {
                listOf(
                    nativeShell.absolutePath,
                    "-c",
                    "cd '$serverDir' && $command"
                )
            }
            logger.emitLog("[startMc] 自定义启动命令: $command")
            launchManagedServerProcess(
                label = "mc-custom",
                command = customCmd,
                env = executor.termuxEnv(),
                serverDir = serverDir,
                logFile = logFile,
                watchBdsQuitGuard = true,
                onExit = onExit
            )
        }
    }

    /** 标记"用户主动请求停止"，供崩溃判定区分「主动停」与「真崩溃」。 */
    fun markUserStopRequested() {
        lastUserStopRequestAtMs = System.currentTimeMillis()
        clearStartInFlight()
    }

    /** 新一次启动时清掉标记，否则本轮真实崩溃会被误判成正常停止而漏报。 */
    fun clearUserStopRequest() {
        lastUserStopRequestAtMs = 0L
    }

    /** 标记「一次启动正在进行中」；[McServerController.start] 进入准备阶段时调用。 */
    fun markStartInFlight() {
        startInFlightAtMs = System.currentTimeMillis()
        startupGraceUntilMs = 0L
    }

    /** 撤掉在途标记，同时开一小段缓冲期。 */
    fun clearStartInFlight() {
        if (startInFlightAtMs == 0L) return
        startInFlightAtMs = 0L
        startupGraceUntilMs = System.currentTimeMillis() + STARTUP_GRACE_MS
    }

    /** 是否处在「启动尚未落地」的阶段：在途窗口内，或刚 spawn 完的缓冲期内。 */
    fun isStartupPending(): Boolean {
        val startedAt = startInFlightAtMs
        if (startedAt != 0L && System.currentTimeMillis() - startedAt < START_IN_FLIGHT_MAX_MS) {
            return true
        }
        return System.currentTimeMillis() < startupGraceUntilMs
    }

    /** 用户发起的启动请求：递增代际并返回本次启动的代际号。 */
    fun beginStartRequest(): Long {
        clearUserStopRequest()
        return startGeneration.incrementAndGet()
    }

    /** 本次启动是否已被取消。 */
    fun isStartCancelled(startedAtGeneration: Long): Boolean =
        startGeneration.get() != startedAtGeneration || lastUserStopRequestAtMs != 0L

    /** 停止 MC（兼容旧调用方）：优雅停止，最多等 5 秒，超时则强制 destroy。 */
    suspend fun stopMc(): Boolean =
        if (stopMcGraceful(STOP_GRACE_FALLBACK_MS)) true else forceStopMc()

    /** 优雅停止：只向 stdin 发 `stop`，轮询等进程自己退出，不做任何强杀。 */
    suspend fun stopMcGraceful(waitMs: Long = STOP_GRACE_DEFAULT_MS): Boolean = withContext(Dispatchers.IO) {
        markUserStopRequested()
        val (proc, serverDir, stdin) = synchronized(mcProcessLock) {
            Triple(mcProcess, mcServerDir, mcStdin)
        }
        if (proc == null) return@withContext true
        if (!proc.isAlive) {
            if (clearMcProcessIfCurrent(proc)) diagnostics.killOrphanMcProcess(serverDir)
            return@withContext true
        }
        try {
            stdin?.write("stop\n".toByteArray())
            stdin?.flush()
        } catch (e: Exception) {
            Log.w(TAG, "stopMcGraceful: stdin write failed: ${e.message}")
        }
        val deadline = System.currentTimeMillis() + waitMs
        while (proc.isAlive && System.currentTimeMillis() < deadline) {
            delay(100)
        }
        if (proc.isAlive) {
            Log.w(TAG, "stopMcGraceful: 进程在 ${waitMs}ms 内未退出，保持登记等待强制停止")
            logger.emitLog("[stopMc] 服务端仍在关停（已等待 ${waitMs / 1000}s），可点「强制停止」立即结束")
            return@withContext false
        }
        if (clearMcProcessIfCurrent(proc)) {
            diagnostics.killOrphanMcProcess(serverDir)
        } else {
            Log.i(TAG, "stopMcGraceful: 停机期间已有新进程接管，跳过孤儿清理")
        }
        true
    }

    /** 强制停止：立刻 `destroyForcibly()` 并清掉残留子进程。 */
    suspend fun forceStopMc(): Boolean = withContext(Dispatchers.IO) {
        markUserStopRequested()
        val (proc, serverDir) = synchronized(mcProcessLock) {
            mcProcess to mcServerDir
        }
        if (proc != null && proc.isAlive) {
            Log.w(TAG, "forceStopMc: destroyForcibly")
            logger.emitLog("[stopMc] 执行强制停止")
            runCatching { proc.destroyForcibly() }
            withTimeoutOrNull(STOP_FORCE_WAIT_MS) { while (proc.isAlive) delay(50) }
        }
        if (proc == null || clearMcProcessIfCurrent(proc)) {
            diagnostics.killOrphanMcProcess(serverDir)
        } else {
            Log.i(TAG, "forceStopMc: 停机期间已有新进程接管，跳过孤儿清理")
        }
        true
    }

    internal fun trackMcProcess(process: Process, serverDir: File) {
        synchronized(mcProcessLock) {
            mcProcess = process
            mcPid = diagnostics.resolveProcessRootPid(process)
            mcServerPid = null
            mcServerDir = serverDir
            mcStdin = process.outputStream
        }
    }

    /** A late watcher from an older start must not clear a newer server process. */
    internal fun clearMcProcessIfCurrent(process: Process): Boolean = synchronized(mcProcessLock) {
        if (mcProcess !== process) return@synchronized false
        mcProcess = null
        mcPid = null
        mcServerPid = null
        mcServerDir = null
        mcStdin = null
        true
    }

    /** 向 MC 控制台发指令（写入 stdin） */
    fun sendCommand(line: String) {
        val cmd = if (line.startsWith("/")) line.substring(1) else line
        val stdin = synchronized(mcProcessLock) { mcStdin }
        try {
            stdin?.write("$cmd\n".toByteArray())
            stdin?.flush()
        } catch (e: Exception) {
            Log.w(TAG, "sendCommand failed: ${e.message}")
        }
    }

    /** 有 MC 进程在跑（不限是哪个实例）。 */
    fun isMcRunning(): Boolean = synchronized(mcProcessLock) {
        mcProcess?.isAlive ?: false
    }

    /** 复用当前存活的进程，但只允许同一个服务器目录。 */
    internal fun reuseLiveMcProcess(dirName: String): Process? = synchronized(mcProcessLock) {
        val proc = mcProcess ?: return@synchronized null
        if (!proc.isAlive) return@synchronized null
        val runningDir = mcServerDir ?: return@synchronized proc
        if (runningDir.name != dirName) {
            throw IllegalStateException(
                "服务端「${runningDir.name}」正在运行，请先停止它再启动「$dirName」"
            )
        }
        proc
    }

    /** 指定服务器目录的服务端是否正在运行。 */
    fun isMcRunningIn(dirName: String): Boolean = synchronized(mcProcessLock) {
        if (mcProcess?.isAlive != true) return@synchronized false
        mcServerDir?.absolutePath?.let { paths.serverDirFor(dirName).absolutePath == it } ?: false
    }

    companion object {
        private const val TAG = "TermuxRuntime"
        internal const val STOP_GRACE_DEFAULT_MS = 180_000L
        private const val STOP_GRACE_FALLBACK_MS = 5_000L
        private const val STOP_FORCE_WAIT_MS = 3_000L
        private const val START_IN_FLIGHT_MAX_MS = 15 * 60_000L
        private const val STARTUP_GRACE_MS = 6_000L
    }
}
