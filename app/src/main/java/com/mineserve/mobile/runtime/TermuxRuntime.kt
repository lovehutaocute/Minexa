package com.mineserve.mobile.runtime

import android.content.Context
import android.util.Log
import android.system.Os
import com.mineserve.mobile.data.InstallStep
import com.mineserve.mobile.data.JavaRuntime
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.JvmFlavor
import com.mineserve.mobile.data.PhpVersion
import com.mineserve.mobile.data.AptMirror
import com.mineserve.mobile.data.DownloadMirror
import com.mineserve.mobile.data.BdsContainerProfile
import com.mineserve.mobile.data.BdsContainerDistro
import com.mineserve.mobile.data.ProotDistro
import com.mineserve.mobile.data.ProotContainerProfile
import com.mineserve.mobile.data.isProotGuestRuntime
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.StepState
import com.mineserve.mobile.server.SessionLogReader
import com.mineserve.mobile.ui.TerminalContainer
import com.mineserve.mobile.ui.terminal.TerminalBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * 原生运行时与多容器进程管理器（无 tmux，直接通过 ProcessBuilder/PTY 管理进程）：
 *  - bootstrap()：初始化原生运行时目录骨架（`native-runtime/`、`home/`）与旧版数据迁移
 *  - startMc() / startPhp() / startBds()：按宿主原生或 PRoot 容器链路启动服务端并推送日志
 *  - stopMc() / stopMcGraceful() / forceStopMc()：向 stdin 发送 stop，支持优雅等待与强制结束
 *  - sendCommand() / isMcRunning()：写入标准输入并跟踪托管进程状态
 */
class TermuxRuntime(context: Context) {

    private val appContext = context.applicationContext
    internal val installer = BootstrapInstaller(context)
    internal val termuxInstaller = TermuxBootstrapInstaller(context)

    /**
     * FCL 来源的 JDK（FoldCraftLauncher 血统的原生 JRE）安装器。
     *
     * 它与 [installer] 平级：装到 `filesDir/jvm-fcl/`，不在 Termux 前缀里，
     * 因而不受 apt/dpkg 与 `fixUsrBin` 的 jvm 目录替换影响（见 [FclJreInstaller]）。
     */
    internal val fclJre = FclJreInstaller(context)

    private val paths = RuntimePaths(context, installer, fclJre)

    /** 独立原生运行时根目录（脱离 Termux bootstrap，供纯 Kotlin APT 解包的 JDK/依赖库/字体配置使用）。 */
    internal val nativeRuntimeDir: File get() = paths.nativeRuntimeDir

    private val executor = CommandExecutor(installer) { paths.bundledLibDir }
    private val logger = RuntimeSessionLogger(paths, executor)
    private val launchCommandBuilder = JvmLaunchCommandBuilder(paths, logger)
    private val mcProcessLock = Any()
    private val trustStoreManager: TrustStoreManager = TrustStoreManager(
        paths = paths,
        logger = logger,
        preferredAptMirrorProvider = { installerManager.preferredAptMirror },
        isReady = { isReady() },
        installedJavaVersions = { installedJavaVersions() },
        repairLegacyJava8TrustStore = { note, steps ->
            val profile = legacyJava8Profile
            if (!isContainerJavaReady(profile)) {
                TrustStoreRepair(false, "Java 8 容器尚未安装，请先安装 Java 8 运行时。", steps)
            } else {
                note("重装 ${profile.displayName} 容器内的 ca-certificates")
                val code = runUbuntu(
                    "export DEBIAN_FRONTEND=noninteractive; " +
                        "apt-get update -o Acquire::Retries=2 -o Acquire::http::Timeout=30 -o Acquire::https::Timeout=30 && " +
                        "apt-get install -y --reinstall ca-certificates && " +
                        "for f in /usr/lib/jvm/*/lib/security/cacerts /opt/java*/lib/security/cacerts; do " +
                        "test -s \"\$f\" && exit 0; done; exit 1",
                    300_000,
                    profile = profile
                )
                if (code == 0) {
                    TrustStoreRepair(true, "Java 8 容器证书库已恢复。", steps)
                } else {
                    TrustStoreRepair(false, "容器内证书库修复失败（exit=$code），请检查 apt 源与网络后重试。", steps)
                }
            }
        }
    )
    private val diagnostics = RuntimeDiagnosticsSampler(
        paths = paths,
        logger = logger,
        isInstallerReady = { installer.isReady() },
        isCommandInstalled = { isCommandInstalled(it) },
        processLock = mcProcessLock,
        mcProcessProvider = { mcProcess },
        mcPidProvider = { mcPid },
        setMcPid = { mcPid = it },
        mcServerPidProvider = { mcServerPid },
        setMcServerPid = { mcServerPid = it }
    )
    private val prootManager: ProotContainerManager = ProotContainerManager(
        paths = paths,
        executor = executor,
        logger = logger,
        trustStoreManager = trustStoreManager,
        diagnostics = diagnostics,
        preferredAptMirrorProvider = { installerManager.preferredAptMirror },
        isMcRunning = { isMcRunning() }
    )
    private val installerManager: JavaAndPhpInstaller = JavaAndPhpInstaller(
        paths = paths,
        termuxInstaller = termuxInstaller,
        executor = executor,
        logger = logger,
        launchCommandBuilder = launchCommandBuilder,
        trustStoreManager = trustStoreManager,
        prootManager = prootManager,
        isReady = { isReady() },
        isMcRunning = { isMcRunning() }
    )

    private fun bundledExec(name: String): File? = paths.bundledExec(name)
    private fun nativeProotBinary(): File? = paths.nativeProotBinary()
    private fun nativeProotLoader(): File? = paths.nativeProotLoader()
    private fun nativePhpLoader(): File? = paths.nativePhpLoader()
    private fun nativeShellBinary(): File? = paths.nativeShellBinary()

    fun hasNativeShell(): Boolean = paths.hasNativeShell()

    suspend fun installAptPackagesNative(
        packages: List<String>,
        onLog: (String) -> Unit = {}
    ): TermuxAptClient.InstallResult = installerManager.installAptPackagesNative(packages, onLog)

    /** 生成内置 `libmksh.so` (mksh) 启动配置文件，将 `java`/`proot`/`php`/`frpc` 映射到 `nativeLibraryDir`。 */
    fun ensureShellRcFile(
        preferredJavaVersion: JavaVersion? = null,
        preferredJavaVendor: JavaVendor? = null,
        jvmFlavor: JvmFlavor = JvmFlavor.PatchedJdk
    ): File = paths.ensureShellRcFile(preferredJavaVersion, preferredJavaVendor, jvmFlavor)

    private val bundledLibDir: String? get() = paths.bundledLibDir

    /**
     * 「Termux 来源 + Java 8」这条历史组合对应的容器画像。
     *
     * 它不是一个特殊实体，就是普通的 focal + Java 8 —— 保留这个名字只是为了让
     * 调用点读起来能表达「这是那条遗留组合」，而不必到处写
     * `ProotContainerProfile(ProotDistro.Focal, JavaVersion.Java8)`。
     *
     * 发行版取自 [LegacyJava8Distro]（数据层），与配置归一 `normalizeProotRuntime()`
     * 用的是同一个常量：两处若各写一份 focal，将来改了一处就会出现
     * 「归一后配置指向 A，实际启动找 B」这种服务端起不来的错位。
     */
    private val legacyJava8Profile: ProotContainerProfile
        get() = prootManager.legacyJava8Profile

    var selectedProotDistro: ProotDistro
        get() = prootManager.selectedProotDistro
        set(value) { prootManager.selectedProotDistro = value }

    var selectedProotVendor: JavaVendor
        get() = prootManager.selectedProotVendor
        set(value) { prootManager.selectedProotVendor = value }

    private fun awaitProotProfile(version: JavaVersion): ProotContainerProfile =
        prootManager.awaitProotProfile(version)

    fun resolveProotProfile(vendor: JavaVendor, version: JavaVersion): ProotContainerProfile =
        prootManager.resolveProotProfile(vendor, version)

    private fun containerRootfs(profile: ProotContainerProfile): File =
        prootManager.containerRootfs(profile)

    private fun containerRootfsReady(profile: ProotContainerProfile): Boolean =
        prootManager.containerRootfsReady(profile)

    private fun guestJarPath(jarPath: String, serverDir: File): String =
        prootManager.guestJarPath(jarPath, serverDir)

    private fun nativeRuntimeLibDirs(): List<File> = paths.nativeRuntimeLibDirs()

    fun isContainerJavaReady(profile: ProotContainerProfile): Boolean =
        prootManager.isContainerJavaReady(profile)

    /** MC 服务器进程（null 表示未启动） */
    @Volatile
    private var mcProcess: Process? = null
    @Volatile private var mcPid: Int? = null
    /** Java PID identified for this launch; never rescan into an installer or older server. */
    @Volatile private var mcServerPid: Int? = null
    @Volatile private var mcServerDir: File? = null

    /**
     * 串行化「启动服务端」这件事。
     *
     * [startMc] / [startPhp] / [startMcCustom] 都是同样的三步：
     * 「读 mcProcess 判断是否已在跑 → spawn 进程 → [trackMcProcess] 写入」。
     * 这三步之间原先**没有任何互斥**，于是两个线程可以都读到 mcProcess == null：
     * 崩溃自动重启线程（McServerController 里那个 `Thread { Thread.sleep; runBlocking { launchMc } }`）
     * 和用户手动点「启动」撞在一起就会各起一个 JVM，同一个 world 被两个进程打开 ——
     * Paper/Spigot 报 `already locked`，最坏情况写坏 region 文件。
     *
     * 用一把独立的锁而不是 [mcProcessLock]：启动过程包含 spawn 进程，可能耗到秒级，
     * 不该让 [clearMcProcessIfCurrent] 这种短操作陪着等。
     * 可重入，所以 [startMc] 内部再调 [startMcInProot] 不会自锁。
     */
    private val mcLaunchLock = java.util.concurrent.locks.ReentrantLock()

    /** 持 [mcLaunchLock] 执行 [block]；供各 start* 入口做启动串行化。 */
    private inline fun <T> withLaunchLock(block: () -> T): T {
        mcLaunchLock.lock()
        try {
            return block()
        } finally {
            mcLaunchLock.unlock()
        }
    }

    init {
        // 原生组件由 NDK CMake 直接编入 nativeLibraryDir，无需初始化时搬运 Termux .so。
    }

    /** MC 进程的 stdin，用于发送命令 */
    @Volatile
    private var mcStdin: OutputStream? = null

    val consoleFlow: SharedFlow<String> get() = executor.consoleFlow

    /** Minecraft 控制台的交互式 VT100 屏幕缓冲（供新版终端页渲染彩色与光标）。 */
    val mcTerminalBuffer: TerminalBuffer get() = logger.mcTerminalBuffer
    val mcTerminalVersion: StateFlow<Long> get() = logger.mcTerminalVersion
    @Volatile private var mcTerminalCols = 80
    @Volatile private var mcTerminalRows = 24

    fun sendMcRawBytes(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val proc = mcProcess
        if (proc is PtyProcess) {
            return runCatching {
                proc.writeRaw(bytes)
                true
            }.getOrDefault(false)
        }
        return runCatching {
            mcStdin?.let { out ->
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
        mcTerminalBuffer.resize(c, r)
        (mcProcess as? PtyProcess)?.resize(c, r)
        logger.notifyTerminalUpdated()
    }

    fun clearMcTerminal() {
        mcTerminalBuffer.clear()
        logger.notifyTerminalUpdated()
    }

    fun isTermuxEnvReady(): Boolean = termuxInstaller.isReady()

    fun termuxEnvSizeBytes(): Long = termuxInstaller.sizeBytes()

    /** 根据容器类型启动对应的持久交互式 PTY Shell。 */
    fun startContainerInteractiveShell(
        container: TerminalContainer,
        cols: Int,
        rows: Int,
        onRawBytes: (ByteArray, Int) -> Unit,
        onExit: (Int) -> Unit
    ): PtyProcess? = when (container) {
        is TerminalContainer.Native -> startInteractiveShell(cols, rows, onRawBytes, onExit)
        is TerminalContainer.Termux -> startTermuxInteractiveShell(cols, rows, onRawBytes, onExit)
        is TerminalContainer.Proot -> startProotInteractiveShell(container.distro, cols, rows, onRawBytes, onExit)
    }

    /** 为终端标签页拉起持久交互式 PTY Shell（优先内置 libmksh.so，退回 bash / /system/bin/sh）。 */
    fun startInteractiveShell(
        cols: Int,
        rows: Int,
        onRawBytes: (ByteArray, Int) -> Unit,
        onExit: (Int) -> Unit
    ): PtyProcess? {
        if (!PtyNative.isAvailable()) return null
        val homeDir = File(appContext.filesDir, "home").apply { mkdirs() }
        val rcFile = runCatching { ensureShellRcFile() }.getOrNull()
        val nativeSh = nativeShellBinary()
        val bash = File(installer.rootDir, "bin/bash")
        val bashRc = File(homeDir, ".bashrc")
        val shellCmd = when {
            nativeSh != null -> listOf(nativeSh.absolutePath, "-i")
            bash.isFile && bash.canExecute() -> listOf(
                bash.absolutePath,
                "--noprofile",
                "--rcfile",
                if (bashRc.isFile) bashRc.absolutePath else "/dev/null",
                "-i"
            )
            else -> listOf("/system/bin/sh", "-i")
        }
        val env = LinkedHashMap(ServerProcessRunner.buildUnifiedEnv(executor.termuxEnv())).apply {
            if (nativeSh != null && rcFile != null) {
                put("ENV", rcFile.absolutePath)
            }
            put("HOME", homeDir.absolutePath)
            put("TMPDIR", File(appContext.cacheDir, "tmp").apply { mkdirs() }.absolutePath)
            put("PS1", "\\[\\e[32m\\]minexa\\[\\e[0m\\]:\\[\\e[34m\\]\\w\\[\\e[0m\\]\\$ ")
        }
        return launchPtyShell("native", shellCmd, env, homeDir, cols, rows, onRawBytes, onExit)
    }

    /** 拉起独立 Termux 容器的交互式 bash PTY Shell（经 libproot.so 绕过 targetSdk 36 W^X 限制）。 */
    private fun startTermuxInteractiveShell(
        cols: Int,
        rows: Int,
        onRawBytes: (ByteArray, Int) -> Unit,
        onExit: (Int) -> Unit
    ): PtyProcess? {
        if (!PtyNative.isAvailable() || !termuxInstaller.isReady()) return null
        val proot = nativeProotBinary() ?: return null
        val loader = nativeProotLoader() ?: return null
        val tmpDir = termuxInstaller.tmpDir.apply { mkdirs() }
        val homeDir = termuxInstaller.homeDir.apply { mkdirs() }
        val workspaceDir = File(installer.rootDir, "home").apply { mkdirs() }
        val cmd = ProotCommandBuilder.buildTermuxArgs(
            prootPath = proot.absolutePath,
            usrDir = termuxInstaller.usrDir.absolutePath,
            homeDir = homeDir.absolutePath,
            workspaceDir = workspaceDir.absolutePath,
            timeZoneId = systemTimeZoneId(),
            command = null
        )
        val env = LinkedHashMap<String, String>(System.getenv()).apply {
            put("PROOT_LOADER", loader.absolutePath)
            put("PROOT_TMP_DIR", tmpDir.absolutePath)
            put("TMPDIR", tmpDir.absolutePath)
            put("TERM", "xterm-256color")
            put("COLORTERM", "true")
        }
        return launchPtyShell("termux", cmd, env, homeDir, cols, rows, onRawBytes, onExit)
    }

    /** 拉起 PRoot Ubuntu 容器的交互式 PTY Shell。 */
    private fun startProotInteractiveShell(
        distro: ProotDistro,
        cols: Int,
        rows: Int,
        onRawBytes: (ByteArray, Int) -> Unit,
        onExit: (Int) -> Unit
    ): PtyProcess? {
        if (!PtyNative.isAvailable()) return null
        val proot = nativeProotBinary() ?: return null
        val loader = nativeProotLoader() ?: return null
        val template = distro.availableJavaVersions.firstOrNull() ?: return null
        val profile = ProotContainerProfile(distro, template)
        if (!repairUbuntuRootfs(profile)) return null

        val rootfs = containerRootfs(profile)
        val shm = File(rootfs, "tmp").apply { mkdirs() }
        val resolver = prepareUbuntuDns(
            rootfs,
            profile.hostResolvConf(installer.rootDir),
            "${profile.distro.dirName}-resolv.conf"
        )
        val workspaceDir = File(installer.rootDir, "home").apply { mkdirs() }
        val cmd = ProotCommandBuilder.build(
            ProotCommandBuilder.Spec(
                prootPath = proot.absolutePath,
                rootfs = rootfs.absolutePath,
                sharedMemoryPath = shm.absolutePath,
                resolvConfPath = resolver.absolutePath,
                workDir = "/root",
                killOnExit = true,
                sysvipc = true,
                extraBinds = listOf("${workspaceDir.absolutePath}:/srv/mineserve"),
                extraEnv = listOf("TERM=xterm-256color", "COLORTERM=true"),
                includeDebianFrontend = false,
                includeTimeZone = true,
                shellMode = ProotCommandBuilder.ShellMode.COMMAND,
                command = "if [ -x /bin/bash ]; then exec /bin/bash -l -i; else exec /bin/sh -l -i; fi",
                equalsStyle = true
            ),
            timeZoneId = systemTimeZoneId()
        )
        val prootTmp = profile.prootTmpDir(installer.rootDir).apply { mkdirs() }
        val env = LinkedHashMap<String, String>(prootEnvironment()).apply {
            put("PROOT_LOADER", loader.absolutePath)
            put("PROOT_TMP_DIR", prootTmp.absolutePath)
            put("TMPDIR", prootTmp.absolutePath)
            put("TERM", "xterm-256color")
            put("COLORTERM", "true")
        }
        return launchPtyShell("proot-${distro.dirName}", cmd, env, workspaceDir, cols, rows, onRawBytes, onExit)
    }

    private fun launchPtyShell(
        label: String,
        shellCmd: List<String>,
        env: Map<String, String>,
        cwd: File,
        cols: Int,
        rows: Int,
        onRawBytes: (ByteArray, Int) -> Unit,
        onExit: (Int) -> Unit
    ): PtyProcess? {
        val proc = runCatching {
            PtyProcess.start(shellCmd, env, cwd, cols.coerceAtLeast(20), rows.coerceAtLeast(6))
        }.getOrNull() ?: return null

        val readerThread = Thread({
            val buf = ByteArray(4096)
            val input = proc.inputStream
            runCatching {
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    onRawBytes(buf, read)
                }
            }
        }, "$label-pty-reader").apply { start() }

        Thread({
            val code = runCatching { proc.waitFor() }.getOrElse { 1 }
            runCatching { readerThread.join(1_000L) }
            proc.closeMaster()
            onExit(code)
        }, "$label-pty-watch").start()
        return proc
    }

    /**
     * 应用侧日志文件（`home/logs/mineserve.log`）。
     *
     * ## 为什么需要它
     * [emitLog] 原先只把日志推给 [consoleFlow]（纯内存），**从不落盘**。
     * 于是启动前那一大段关键诊断——Java 路径解析、依赖安装、库体检、
     * 以及拼好的完整启动命令——只存在于内存里。一旦服务端启动失败，
     * `logs/latest.log` 里只有「MC 服务端自己输出的内容」，必然是空的，
     * 崩溃报告因此拿不出任何证据（实测出现过「最近日志 共 0 行」）。
     *
     * 现在所有 [emitLog] 同时追加到这里，即便服务端零输出，
     * 也能看到 Minexa 自己走到了哪一步、启动命令长什么样。
     */
    private var lastLaunchEnvSummary: String?
        get() = logger.lastLaunchEnvSummary
        set(value) { logger.lastLaunchEnvSummary = value }

    private var lastNativeAbortDiagnostics: String?
        get() = logger.lastNativeAbortDiagnostics
        set(value) { logger.lastNativeAbortDiagnostics = value }

    /** 最近一次启动的环境摘要；未启动过时为 null。 */
    fun lastLaunchEnvironment(): String? = logger.lastLaunchEnvironment()

    /** 最近一次异常退出的 native abort 诊断；没有采集到时为 null。 */
    fun lastNativeAbort(): String? = logger.lastNativeAbort()

    /** 开启一段安装日志捕获；可嵌套，只有最外层负责清空与导出。 */
    fun beginInstallCapture() = logger.beginInstallCapture()

    /**
     * 结束捕获并取出本段全部日志。
     *
     * 只有最外层调用会拿到内容（内层返回空列表），避免嵌套调用把同一段日志导出两次。
     */
    fun endInstallCapture(): List<String> = logger.endInstallCapture()

    /**
     * 读取应用侧日志的尾部若干行，供崩溃报告补充「Minexa 视角」的上下文。
     * 文件不存在或为空时返回空列表（调用方据此区分「没有」和「空」）。
     */
    fun readAppLogTail(maxLines: Int = 400): List<String> = logger.readAppLogTail(maxLines)

    /** 清空应用侧日志（避免无限增长）。 */
    fun clearAppLog() = logger.clearAppLog()

    /** 设置日志回调，bootstrap 过程的日志会通过此回调输出 */
    fun setBootstrapLogCallback(cb: (String) -> Unit) {
        installer.onLog = cb
    }

    /** 向 consoleFlow 推送一条日志，并异步落盘到 mineserve.log */
    fun emitLog(line: String) = logger.emitLog(line)

    fun isReady(): Boolean = installer.isReady()

    /** 删除整个 Termux 运行环境；force=true 为强制彻底删除（不自动重新初始化） */
    suspend fun deleteBootstrap(force: Boolean = false) {
        stopMc()
        installer.deleteBootstrap(force)
    }

    /**
     * 多核心支持：按文件夹名获取对应核心的 jar 路径。
     *
     * 路径不再固定为 `<home>/servers/{dirName}/`：服务器可能位于新版统一存储目录
     * 或旧版私有目录，定位统一交给 [ServerStorage]（见其文档）。
     */
    fun serverJarFileFor(dirName: String): File = paths.serverJarFileFor(dirName)

    fun serverDirFor(dirName: String): File = paths.serverDirFor(dirName)

    /** 显式创建并返回服务器目录（下载 / 导入 / 还原等「要往里写文件」的路径专用）。 */
    fun ensureServerDir(dirName: String): File = paths.ensureServerDir(dirName)

    /**
     * 读取当前服务端日志文件的最近内容，供终端页快速恢复历史输出。
     *
     * @param fromOffset 只返回该字节位置**之后**的内容。终端页「清除」之后用它，
     *   否则清空的行会在下次进页面时被磁盘日志原样补回来 —— 用户会认为清除没生效。
     *   `0` 表示从头读（默认，保持既有语义）。
     */
    suspend fun readRecentMcLog(
        dirName: String,
        maxLines: Int = 300,
        fromOffset: Long = 0L
    ): List<String> = withContext(Dispatchers.IO) {
        // 优先读服务端自己维护的 latest.log（Paper/Spigot/Forge 由 log4j 写，内容是权威的）；
        // 只有它不存在或为空时才回退到应用侧捕获的控制台输出——
        // 例如 PocketMine、或核心在写出第一行日志前就崩了的情况。
        val source = mcLogFileFor(dirName) ?: return@withContext emptyList()
        if (fromOffset <= 0L) {
            return@withContext source.useLines(Charsets.UTF_8) { lines ->
                lines.toList().takeLast(maxLines)
            }
        }
        val length = source.length()
        // 文件比 offset 短：说明 latest.log 已被新一轮运行覆盖（或用户清过目录）。
        // 此时 offset 毫无意义，按「从头读」处理，否则会得到一整页空白。
        if (length <= fromOffset) return@withContext emptyList()
        // 只回读尾部窗口：增量可能积累到几十 MB，而界面只要最后 maxLines 行。
        val start = maxOf(fromOffset, length - LOG_TAIL_WINDOW_BYTES)
        val bytes = java.io.RandomAccessFile(source, "r").use { raf ->
            raf.seek(start)
            val size = (length - start).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            ByteArray(size).also { raf.readFully(it) }
        }
        val lines = String(bytes, Charsets.UTF_8).split('\n')
        // start > fromOffset 说明起点被尾部窗口截断，落在某一行中间 ——
        // 首行是残行，必须丢掉，否则终端会冒出一行半截日志。
        val body = if (start > fromOffset) lines.drop(1) else lines
        body.takeLast(maxLines).filter { it.isNotEmpty() }
    }

    fun mcLogFileFor(dirName: String): File? = paths.mcLogFileFor(dirName)

    /**
     * 读取最近一次服务端运行从启动到退出产生的完整日志。
     *
     * 一律走 [LaunchSession] 的偏移切片：这是「本次启动」的唯一真相。
     * 没有会话（例如 App 重启后、旧版本残留）时回退旧的 lastMcLog 偏移逻辑，
     * 但同样只从记录的起点读，不会从头扫文件。
     */
    suspend fun readLastMcRunLog(maxBytes: Long = 4L * 1024L * 1024L): String = withContext(Dispatchers.IO) {
        logger.currentLaunchSession()?.let { session ->
            val frozen = session.frozenEndOffset
            val end = frozen ?: session.logFile.length()
            return@withContext SessionLogReader.read(session.logFile, session.startOffset, end, maxBytes)
                ?.text.orEmpty()
        }
        val file = logger.lastMcLogFile ?: return@withContext ""
        if (!file.isFile) return@withContext ""
        SessionLogReader.read(file, logger.lastMcLogStartOffset, file.length(), maxBytes)?.text.orEmpty()
    }

    private fun prepareMcLogFile(serverDir: File): File = logger.prepareMcLogFile(serverDir)
    private val sessionLogLock: Any get() = logger.sessionLogLock

    fun currentLaunchSession(): LaunchSession? = logger.currentLaunchSession()

    /** 冻结当前会话终点（进程退出时调用；幂等）。返回被冻结的会话。 */
    fun freezeLaunchSession(): LaunchSession? = logger.freezeLaunchSession()

    fun readSessionLog(session: LaunchSession, maxBytes: Long = SessionLogReader.DEFAULT_MAX_BYTES): String =
        logger.readSessionLog(session, maxBytes)

    /** 多核心基础目录 —— 新版统一存储目录（`/storage/emulated/0/Minexa/Minecraftserver/`）。 */
    val serversDir: File get() = paths.serversDir

    /**
     * 确保 java 命令可用（wrapper 脚本方案）。
     * 在 startMc 之前主动调用，避免每次启动都找不到 java。
     * 返回 java 命令路径，找不到返回 null。
     *
     * 关键：如果 $PREFIX/bin/java 是旧的 cp 复制的二进制（非 wrapper 脚本），
     * 需要删除并用 wrapper 脚本替换，否则会因 libjli.so 缺失而启动失败。
     */
    fun ensureJavaReady(): String? = installerManager.ensureJavaReady()

    fun isJavaInstalled(
        version: JavaVersion,
        vendor: JavaVendor = JavaVendor.Termux
    ): Boolean = installerManager.isJavaInstalled(version, vendor)

    fun isJavaReadyForDistro(version: JavaVersion, distro: ProotDistro): Boolean =
        prootManager.isJavaReadyForDistro(version, distro)

    fun installedJavaVersions(): Set<JavaVersion> = installerManager.installedJavaVersions()

    /** 已安装的运行环境（来源 + 版本），供「依赖与环境管理」两处分组列表共用。 */
    fun installedJavaRuntimes(): Set<JavaRuntime> = installerManager.installedJavaRuntimes()

    suspend fun deleteJava(version: JavaVersion, vendor: JavaVendor = JavaVendor.Termux): Boolean =
        installerManager.deleteJava(version, vendor)

    suspend fun uninstallProotJava(profile: ProotContainerProfile): Boolean =
        prootManager.uninstallProotJava(profile)

    fun deleteProotContainer(distro: ProotDistro): Boolean =
        prootManager.deleteProotContainer(distro)

    fun prootContainerSizeBytes(distro: ProotDistro): Long =
        prootManager.prootContainerSizeBytes(distro)

    data class ProotContainerState(
        /** rootfs 目录存在 */
        val rootfsPresent: Boolean,
        /** rootfs 里有可用的 shell（解压完整） */
        val shellUsable: Boolean,
        /** 该发行版的就绪标记存在 */
        val readyMarkerPresent: Boolean,
        /** 该发行版下所有已装 Java 版本 */
        val installedVersions: List<JavaVersion>,
        /** rootfs 占用字节数 */
        val sizeBytes: Long
    )

    fun prootContainerState(distro: ProotDistro): ProotContainerState =
        prootManager.prootContainerState(distro)

    // ── PocketMine-MP 专用 PHP 运行时 ─────────────────────────────
    //
    // PMMP 官方不发布 Linux ARM64 的 PHP 构建，首次启动时会下载社区 Android
    // 原生构建（ItzxDwi/AndroidPHP，aarch64，含 chunkutils2 / encoding /
    // leveldb / pmmpthread 等必需扩展）到共享目录，多个 PocketMine 服务器复用。
    //
    // 目录按版本区分（home/<PhpVersion.runtimeDirName>）。当前上游只发布一个
    // 版本，故只有一个目录；结构上预留多版本，无需改动调用方。

    /** 指定 PHP 版本的运行时目录：home/{runtimeDirName} */
    fun phpRuntimeDirFor(version: PhpVersion): File = paths.phpRuntimeDirFor(version)

    /** 指定 PHP 版本的可执行文件 */
    fun phpBinaryFor(version: PhpVersion): File = paths.phpBinaryFor(version)

    /** 指定 PHP 版本是否已就绪 */
    fun isPhpInstalled(version: PhpVersion = PhpVersion.Default): Boolean =
        installerManager.isPhpInstalled(version)

    fun installedPhpVersions(): Set<PhpVersion> = installerManager.installedPhpVersions()

    fun installPhp(version: PhpVersion = PhpVersion.Default, onLog: (String) -> Unit = {}): Boolean =
        installerManager.installPhp(version, onLog)

    fun deletePhp(version: PhpVersion = PhpVersion.Default): Boolean =
        installerManager.deletePhp(version)

    fun deleteDependencies(): Int = installerManager.deleteDependencies()

    fun installedDependencySteps(): List<StepState> = installerManager.installedDependencySteps()

    fun isDependencyInstalled(step: InstallStep): Boolean = installerManager.isDependencyInstalled(step)

    fun isCommandInstalled(command: String): Boolean = installerManager.isCommandInstalled(command)

    fun javaRuntimeDiagnostic(
        version: JavaVersion,
        vendor: JavaVendor = JavaVendor.Termux
    ): Pair<Boolean, String> = installerManager.javaRuntimeDiagnostic(version, vendor)

    fun fontRuntimeDiagnostic(vendor: JavaVendor, version: JavaVersion): Boolean =
        installerManager.fontRuntimeDiagnostic(vendor, version)

    fun needsFontRuntime(core: ServerCore): Boolean = installerManager.needsFontRuntime(core)

    fun fontRuntimeReady(version: JavaVersion): Boolean = installerManager.fontRuntimeReady(version)

    fun repairFontRuntime(): Boolean = installerManager.repairFontRuntime()

    suspend fun installFontsNative(onProgress: ((Int) -> Unit)? = null): Boolean =
        installerManager.installFontsNative(onProgress)

    suspend fun installJava(
        version: JavaVersion,
        vendor: JavaVendor = JavaVendor.Termux,
        onProgress: ((Int) -> Unit)? = null,
        distro: ProotDistro = ProotDistro.Default
    ): Boolean = installerManager.installJava(version, vendor, onProgress, distro)

    /**
     * 在 PRoot 容器里用 apt 安装指定 Java 版本。
     *
     * 这是从 `installJava8Ubuntu()` 泛化来的：结构完全一致（恢复未完成事务 →
     * 逐个镜像试 apt 源 → 安装 → 校验），只是发行版代号、包名、JAVA_HOME
     * 与版本验证正则改由 [ProotContainerProfile] 推导。
     *
     * @return 是否安装并校验成功
     */
    /**
     * 安装容器内的一个 Java 版本。
     *
     * @param onProgress 0–100 的阶段进度。分两段：rootfs 下载解压（0–60）、
     *   容器内 apt 安装（60–100）。apt 本身不给细粒度进度，
     *   所以第二段只在开始与结束时各报一次 —— 但这两段合起来是数分钟的长任务，
     *   一个不动的进度圈会让用户以为卡死了。
     */
    internal data class ProotLaunchTuning(
        val noSeccomp: Boolean = false,
        val sysvipc: Boolean = true,
        val killOnExit: Boolean = true,
        val label: String = "默认参数"
    ) {
        companion object {
            /** 依次尝试的档位：越往后越保守（更慢），但能过更多设备。 */
            val fallbacks: List<ProotLaunchTuning> = listOf(
                ProotLaunchTuning(),
                ProotLaunchTuning(noSeccomp = true, label = "关闭 seccomp 加速"),
                ProotLaunchTuning(
                    noSeccomp = true,
                    sysvipc = false,
                    label = "关闭 seccomp 加速 + 不映射 SYSV IPC"
                ),
                ProotLaunchTuning(
                    noSeccomp = true,
                    sysvipc = false,
                    killOnExit = false,
                    label = "关闭 seccomp 加速 + 不映射 SYSV IPC + 不强杀子进程"
                )
            )
        }
    }

    private suspend fun prepareUbuntuRuntime(
        profile: ProotContainerProfile = legacyJava8Profile,
        onRootfsProgress: ((Int) -> Unit)? = null
    ): Boolean = prootManager.prepareUbuntuRuntime(profile, onRootfsProgress)

    private fun prootEnvironment(tuning: ProotLaunchTuning = ProotLaunchTuning()): Map<String, String> =
        prootManager.prootEnvironment(tuning)

    private fun runUbuntu(
        command: String,
        timeoutMs: Long = 120_000,
        extraBinds: List<String> = emptyList(),
        profile: ProotContainerProfile = legacyJava8Profile,
        tuning: ProotLaunchTuning = ProotLaunchTuning()
    ): Int = prootManager.runUbuntu(command, timeoutMs, extraBinds, profile, tuning)

    private fun prepareUbuntuDns(
        rootfs: File,
        hostResolv: File? = null,
        fileName: String = "resolv.conf"
    ): File = prootManager.prepareUbuntuDns(rootfs, hostResolv, fileName)

    private fun repairUbuntuRootfs(profile: ProotContainerProfile = legacyJava8Profile): Boolean =
        prootManager.repairUbuntuRootfs(profile)

    /** 容器内 jar 路径；逻辑见顶层 [guestJarPathInContainer]（纯函数，有单测）。 */
    fun runProotInstaller(
        jarPath: String,
        serverDir: File,
        timeoutMs: Long = 900_000,
        profile: ProotContainerProfile = legacyJava8Profile,
        mirrorUrl: String? = null
    ): Int = prootManager.runProotInstaller(jarPath, serverDir, timeoutMs, profile, mirrorUrl)

    fun stageGuestTrustStore(serverDir: File, profile: ProotContainerProfile): String =
        prootManager.stageGuestTrustStore(serverDir, profile)

    /**
     * 用 FCL（Pojav JRE）的宿主 java 跑一次性安装命令（Forge/NeoForge/Quilt installer）。
     *
     * 为什么不能复用 [execOnce]：那套的 PATH / LD_LIBRARY_PATH 全指向 Termux 前缀 ——
     * 1. FCL 的 java 在 `filesDir/jvm-fcl/java-XX/bin/java`，不在 Termux PATH 里，
     *    `execOnce("java", ...)` 只会得到 `/system/bin/sh: java: inaccessible or not found`
     *    （2026-11-20 的用户日志正是这条：选了 Pojav JRE、没装 Termux，下载 NeoForge 后
     *    installer 三次重试全部 127）。
     * 2. 这套 JRE 是 bionic 构建、只依赖系统库；Termux 前缀里同名的 libz 等如果进了
     *    LD_LIBRARY_PATH，会被 glibc 版顶掉直接崩。必须按 [startMc] 宿主分支对 Fcl 的
     *    库路径规则单独拼环境（自己的 lib 在前，绝不含 Termux 目录）。
     *
     * FCL 自带完整 cacerts，一般不注入并集信任库属性（见 [fclHasUsableCacerts]）。
     * 输出逐行 [emitLog]，保证控制台可见。
     */
    /**
     * FCL（Pojav JRE）自带的 `lib/security/cacerts` 是否可读且非空。
     *
     * 用途：决定 installer 要不要注入「并集信任库」属性。FCL 包自带的 cacerts 是完整的，
     * 而并集库可能缺新根证书（ISRG / USERTrust 之类），拿它顶替自带库反而会造出新的
     * PKIX 失败 —— 所以只有自带库缺件时才回落到并集库。
     */
    fun fclHasUsableCacerts(version: JavaVersion): Boolean =
        installerManager.fclHasUsableCacerts(version)

    fun runFclJavaCommand(
        javaVersion: JavaVersion,
        serverDir: File,
        vararg args: String,
        timeoutMs: Long = 900_000
    ): Int = installerManager.runFclJavaCommand(javaVersion, serverDir, *args, timeoutMs = timeoutMs)

    fun runFclJavaCommandCapturing(
        javaVersion: JavaVersion,
        serverDir: File,
        args: List<String>,
        timeoutMs: Long = 900_000
    ): CommandExecutor.ExecResult =
        installerManager.runFclJavaCommandCapturing(javaVersion, serverDir, args, timeoutMs)

    fun runHostJavaCommandCapturing(
        vendor: JavaVendor,
        javaVersion: JavaVersion,
        serverDir: File,
        args: List<String>,
        timeoutMs: Long = 900_000,
        jvmFlavor: JvmFlavor = JvmFlavor.PatchedJdk
    ): CommandExecutor.ExecResult = installerManager.runHostJavaCommandCapturing(
        vendor,
        javaVersion,
        serverDir,
        args,
        timeoutMs,
        jvmFlavor
    )

    private fun buildHostTermuxJvmEnv(jvmFlavor: JvmFlavor): Map<String, String> =
        launchCommandBuilder.buildHostTermuxJvmEnv(jvmFlavor)

    /** 在容器里执行调用方给定的命令（用于 installer 后续步骤与探测）。 */
    fun runProotCommand(
        serverDir: File,
        command: String,
        timeoutMs: Long = 900_000,
        profile: ProotContainerProfile = legacyJava8Profile
    ): Int = prootManager.runProotCommand(serverDir, command, timeoutMs, profile)

    suspend fun clearAndReinstallJava(): Boolean = installerManager.clearAndReinstallJava()

    /** 设备内存页大小（16KB 页设备无法执行 4KB 页对齐的旧 ELF） */
    fun pageSize(): String = diagnostics.pageSize()

    /**
     * 绕过脚本自身 exec 位/标签限制，直接用其 shebang 解释器执行（如 perl apt-get）。
     * 适用于脚本 exec 被拒（Permission denied）但解释器可正常执行的环境。
     */
    fun execOnce(vararg command: String, env: Map<String, String> = emptyMap()): Int =
        executor.execOnce(*command, env = env)

    fun execOnceWithTimeout(
        timeoutMs: Long,
        vararg command: String,
        env: Map<String, String> = emptyMap()
    ): Int = executor.execOnceWithTimeout(timeoutMs, *command, env = env)

    /**
     * 同 [execOnceWithTimeout]，但把输出尾部一并带回。
     *
     * installer 的失败原因几乎全在最后十几行（`trustAnchors` / `Could not connect` /
     * `Unsupported class file major version`），只拿一个 exit code 等于什么都没说。
     */
    fun execOnceWithTimeoutCapture(
        timeoutMs: Long,
        vararg command: String,
        env: Map<String, String> = emptyMap()
    ): CommandExecutor.ExecResult =
        executor.execOnceWithTimeoutCapture(timeoutMs, *command, env = env)

    /**
     * 最近一次命令（宿主或 PRoot 容器）的输出尾部。
     *
     * 为什么需要它：容器里的 installer 走的是 `runProotInstaller(): Int`，只回一个退出码；
     * 但底层 [runUbuntu] 其实一直是用带捕获的 exec 跑的，尾巴就在 executor 里。
     * 之前没人取，于是 PRoot 分支的失败归因整段是空的（只报 exit=1）。
     */
    fun lastExecTail(): String = executor.lastTail


    /** 兼容空桩：宿主包管理已切换为纯 Kotlin [TermuxAptClient]，始终返回 true。 */
    fun ensureAptWorking(): Boolean = true

    /**
     * 执行 Termux shell 命令，输出逐行回调（Termux 终端面板专用，不与 MC 日志混流）。
     * 命令通过 sh -c 执行（含 Termux 环境 PATH/LD_LIBRARY_PATH），阻塞至命令结束。
     *
     * 注意：内层解释器必须显式用 /system/bin/sh，不能依赖 PATH 解析 "sh"——
     * PATH 中的 sh 会命中 $PREFIX/bin/sh（Termux bash ELF），bash 依赖的共享库
     * （readline/ncurses 等）不在 LD_LIBRARY_PATH 内会导致启动失败（退出码 126）。
     * MC 服务器启动链（startMc）从不经过 Termux bash，因此能正常运行。
     */
    fun execTermux(command: String, onLine: (String) -> Unit): Int {
        val sh = nativeShellBinary()?.absolutePath ?: "/system/bin/sh"
        val rc = runCatching { ensureShellRcFile() }.getOrNull()
        val wrapped = if (rc != null) ". ${shellQuote(rc.absolutePath)}; $command" else command
        return executor.execWithOutput(sh, "-c", wrapped, onLine = onLine)
    }

    /** 按指定容器执行一次性终端命令（主要供无 PTY 场景降级使用）。 */
    fun execContainerCommand(
        container: TerminalContainer,
        command: String,
        onLine: (String) -> Unit
    ): Int = when (container) {
        is TerminalContainer.Native -> execTermux(command, onLine)
        is TerminalContainer.Termux -> {
            if (!termuxInstaller.isReady()) {
                onLine("[termux] Termux 环境尚未安装")
                127
            } else {
                val proot = nativeProotBinary()?.absolutePath
                val loader = nativeProotLoader()?.absolutePath
                if (proot == null || loader == null) {
                    onLine("[termux] PRoot 原生加载器不可用")
                    126
                } else {
                    val tmpDir = termuxInstaller.tmpDir.apply { mkdirs() }
                    val homeDir = termuxInstaller.homeDir.apply { mkdirs() }
                    val workspaceDir = File(installer.rootDir, "home").apply { mkdirs() }
                    val args = ProotCommandBuilder.buildTermuxArgs(
                        prootPath = proot,
                        usrDir = termuxInstaller.usrDir.absolutePath,
                        homeDir = homeDir.absolutePath,
                        workspaceDir = workspaceDir.absolutePath,
                        timeZoneId = systemTimeZoneId(),
                        command = command
                    )
                    executor.execWithOutput(
                        *args.toTypedArray(),
                        env = mapOf(
                            "PROOT_LOADER" to loader,
                            "PROOT_TMP_DIR" to tmpDir.absolutePath,
                            "TMPDIR" to tmpDir.absolutePath
                        ),
                        onLine = onLine
                    )
                }
            }
        }
        is TerminalContainer.Proot -> {
            val template = container.distro.availableJavaVersions.firstOrNull()
            val profile = template?.let { ProotContainerProfile(container.distro, it) }
            if (profile == null || !repairUbuntuRootfs(profile)) {
                onLine("[proot] ${container.distro.displayName} 容器尚未安装或不可用")
                126
            } else {
                val proot = nativeProotBinary()?.absolutePath ?: "proot"
                val rootfs = containerRootfs(profile)
                val shm = File(rootfs, "tmp").apply { mkdirs() }
                val resolver = prepareUbuntuDns(
                    rootfs,
                    profile.hostResolvConf(installer.rootDir),
                    "${profile.distro.dirName}-resolv.conf"
                )
                val workspaceDir = File(installer.rootDir, "home").apply { mkdirs() }
                val args = ProotCommandBuilder.build(
                    ProotCommandBuilder.Spec(
                        prootPath = proot,
                        rootfs = rootfs.absolutePath,
                        sharedMemoryPath = shm.absolutePath,
                        resolvConfPath = resolver.absolutePath,
                        workDir = "/root",
                        killOnExit = true,
                        sysvipc = true,
                        extraBinds = listOf("${workspaceDir.absolutePath}:/srv/mineserve"),
                        includeDebianFrontend = true,
                        includeTimeZone = true,
                        shellMode = ProotCommandBuilder.ShellMode.LOGIN,
                        command = command,
                        equalsStyle = true
                    ),
                    timeZoneId = systemTimeZoneId()
                )
                executor.execWithOutput(*args.toTypedArray(), env = prootEnvironment(), onLine = onLine)
            }
        }
    }

    fun sendTermuxInput(input: String): Boolean = executor.sendInteractiveInput(input)

    /** 兼容空桩：原生组件位于 nativeLibraryDir，不再需要给 rootfs 批量补 exec 权限。 */
    fun ensureRootfsExecutable(): Int = 0

    /** 原生运行环境就地校验与刷新：确保目录、原生字体配置及 Shell 环境脚本就位。 */
    fun fixRootfsPermissions(): Int = installerManager.fixRootfsPermissions()

    /** 兼容空桩：原生组件位于 nativeLibraryDir，无需修补命令包装。 */
    fun repairInstalledCommands(): Int = 0

    suspend fun autoRepairRuntime(
        javaVersion: JavaVersion,
        needsFonts: Boolean,
        vendor: JavaVendor = JavaVendor.Termux
    ): Int = installerManager.autoRepairRuntime(javaVersion, needsFonts, vendor)

    fun fixDpkgWrapper(): Int = 0

    fun fixScriptsOnce(): Int = 0

    fun fixAptSources(): Int = 0

    fun setDownloadMirror(mirror: DownloadMirror) = installerManager.setDownloadMirror(mirror)

    fun setAptMirror(mirror: AptMirror) = installerManager.setAptMirror(mirror)

    fun fixUsrBin(): Int = 0

    fun ensureAptConfigs(): Int = 0

    fun refreshTermux(): Int = installerManager.refreshTermux()

    suspend fun ensureJvmComplete(version: JavaVersion): Int =
        installerManager.ensureJvmComplete(version)

    private fun cacertsHealth(version: JavaVersion): TrustStoreHealth? =
        trustStoreManager.cacertsHealth(version)

    private fun repairCacertsLocally(version: JavaVersion): Boolean =
        trustStoreManager.repairCacertsLocally(version)

    suspend fun repairTrustStore(
        version: JavaVersion,
        vendor: JavaVendor = JavaVendor.Termux
    ): TrustStoreRepair = trustStoreManager.repairTrustStore(version, vendor)

    fun ensureRuntimeTrustStore(version: JavaVersion, forceUnion: Boolean = false): String? =
        trustStoreManager.ensureRuntimeTrustStore(version, forceUnion)

    fun verifyStoreWithJvm(version: JavaVersion, storePath: String): Boolean? =
        trustStoreManager.verifyStoreWithJvm(version, storePath)

    private fun jdkHome(version: JavaVersion): File? = paths.jdkHome(version)

    fun javaTrustStoreProps(version: JavaVersion): Array<String> =
        trustStoreManager.javaTrustStoreProps(version)

    data class TrustStoreDecision(val args: Array<String>, val note: String) {
        val injected: Boolean get() = args.isNotEmpty()
    }

    fun javaTrustStoreDecision(version: JavaVersion): TrustStoreDecision =
        trustStoreManager.javaTrustStoreDecision(version)

    fun installerTrustStoreProps(version: JavaVersion): Array<String> =
        trustStoreManager.installerTrustStoreProps(version)

    fun diagnoseCommand(cmd: String): String = diagnostics.diagnoseCommand(cmd)

    fun execStream(tag: String, vararg command: String, env: Map<String, String> = emptyMap()): Process =
        executor.execStream(tag, *command, env = env)

    /**
     * 启动长驻进程但不启动 reader 线程（调用方自行读取 stdout）。
     * 用于 TunnelManager 等需要解析进程输出（如提取公网 URL）的场景，
     * 避免 execStream 的 reader 线程与调用方同时读取同一 InputStream 导致数据竞争。
     */
    fun execRaw(tag: String, vararg command: String, env: Map<String, String> = emptyMap()): Process =
        executor.execRaw(tag, *command, env = env)

    /**
     * 初始化原生运行环境骨架并刷新原生 Shell 环境脚本（含旧版 Termux JDK 无损迁移）。
     *
     * 优化：环境已就绪时跳过，避免后台重进应用时重复初始化。
     */
    suspend fun bootstrap(onProgress: (BootstrapInstaller.InstallPhase, Int) -> Unit): Boolean =
        installerManager.bootstrap(onProgress)

    fun fixJavaSymlinks(preferredVersion: JavaVersion? = null) =
        installerManager.fixJavaSymlinks(preferredVersion)

    /**
     * 清理占用指定服务器目录的孤儿 java/MC 进程（app 重启后旧 MC 进程成为孤儿，
     * 仍占着 world/session.lock → 新实例启动报 "already locked"）。
     * 只处理同 uid 的 java 进程且 cmdline 匹配该服务器目录或 MC 启动参数。
     *
     * ## 绝不杀「我们自己正在跟踪的那个进程」
     *
     * 这个函数是给**孤儿**用的，但 [serverDir] 为 null 时的判据退化成
     * 「cmdline 含 java && 含 .jar && 含 nogui」——正在运行的服务端恰好完全命中，
     * 而 fixUsrBin()/ensureAptWorking() 等修复路径会在服务端运行期间被触发
     * （用户点修复、apt 自愈、MCP repair_runtime），于是「修复」把好好的服务端 SIGKILL 了。
     * 所以这里必须显式排除 [mcProcess]：它不可能是孤儿，它由本进程托管。
     */
    /**
     * 清理占用某个服务端目录的孤儿 java 进程。
     *
     * ## 为什么必须排除「当前托管的进程」整棵子树
     *
     * 被登记的 `mcProcess` 是外层 wrapper（PRoot 场景下就是 proot 追踪进程本身，
     * 因为 `/system/bin/sh -c "... exec proot ..."` 与 `bin/proot` 启动脚本
     * 都用 exec 替换了自己）。**真正跑服务端的 java 是它的子进程，pid 不同** ——
     * 只按 pid 排除 wrapper 的话，java 仍会落进下面的匹配，
     * 于是「修复运行环境」这类在服务端运行期间也会被触发的调用
     * （`fixUsrBin()` 走 `killOrphanMcProcess(null)`）会把好好的服务端 SIGKILL 掉，
     * 表现为「启动中突然秒退、没有任何报错」。
     *
     * 因此这里按「wrapper 及其全部后代」排除，而不是只比 pid。
     *
     * @param serverDir 目标服务端目录；为 null 时退化为「任意 MC java」匹配，
     *   调用方应尽量传真实目录，见下方的保守匹配说明。
     */
    private fun killOrphanMcProcess(serverDir: File?) = diagnostics.killOrphanMcProcess(serverDir)

    /**
     * 在 PRoot 容器里启动服务端（通用实现）。
     *
     * 由 `startMcInUbuntu` 泛化而来：PRoot 参数与启动流程**完全保留**，只是把
     * rootfs、JAVA_HOME、就绪判定改由 [ProotContainerProfile] 推导，
     * 从而支持多个发行版与多个 Java 版本。
     *
     * ## 绑定的意义
     *
     * `--bind=<宿主 serverDir>:/srv/mineserve` 让服务端目录**原地**进入容器，
     * 因此世界、插件、配置、日志仍躺在原来的宿主路径上，
     * `Worlds` / `BackupManager` / `PluginManager` / 文件管理 / FTP / MCP
     * 全部无需改动即可继续工作。这是整个 PRoot 方案能低风险落地的根本原因。
     *
     * @param javaVersion 来宾里要使用的 Java 版本
     * @param javaVendor 来源；Termux+Java8 与 Proot 都走来宾链路
     */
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
            sessionLogLock = sessionLogLock,
            trackProcess = ::trackMcProcess,
            clearIfCurrent = ::clearMcProcessIfCurrent,
            onRawBytes = { bytes, len ->
                mcTerminalBuffer.feedBytes(bytes, len)
                logger.notifyTerminalUpdated()
            },
            onLine = { line -> executor.emit(line) },
            onAbortCheck = if (captureNativeAbort) ::captureNativeAbortIfNeeded else null,
            onExit = onExit
        )
    )

    private fun startMcInProot(
        javaVersion: JavaVersion,
        javaVendor: JavaVendor,
        jarPath: String,
        maxHeapMb: Int,
        serverDir: File,
        onExit: (Int) -> Unit,
        launchArgs: String?,
        logFile: File,
        appendNogui: Boolean
    ): Process {
        // 解析画像：历史遗留的「Termux + Java 8」固定用 focal；
        // Proot 来源则取决于用户当前选的发行版。
        val profile = if (javaVendor == JavaVendor.Proot) {
            awaitProotProfile(javaVersion)
        } else {
            legacyJava8Profile
        }
        if (!isContainerJavaReady(profile)) {
            emitLog("[startMc] ${profile.displayName} 运行环境未安装或不完整")
            throw RuntimeException("${profile.displayName} runtime is not ready")
        }
        val guestDir = GUEST_SERVER_DIR
        // 导入型 Forge 服务端没有「入口 jar」（启动入口是 unix_args.txt），
        // jarPath 为空串是正常情况，不能在这里抛异常（issue #4）。
        val guestJar = guestJarPath(jarPath, serverDir)
        val guestLaunchArgs = launchArgs?.replace(serverDir.absolutePath, guestDir)
        val isLegacyForgeLaunch = launchArgs?.trim()?.startsWith("-jar") == true &&
            launchArgs.contains("forge-")
        val launchesVerifiedLibraryJar = isLegacyForgeLaunch &&
            launchArgs?.contains("libraries/", ignoreCase = true) == true
        // 注意：不要用 libraries 里 find 到的第一个 jar 覆盖顶层启动 jar——
        // 1.16.5 的 libraries 第一个 jar 是无 Main-Class 的 -server.jar，
        // 而顶层 launcher（ServerMain）才是官方启动入口；launchArgs 指向的
        // jar 已在 App 侧验证过 Main-Class，这里直接使用即可。
        val forgeServerClasspath = if (launchesVerifiedLibraryJar) {
            "forge_jar=\"${'$'}(find libraries/net/minecraftforge/forge -type f -name 'forge-*.jar' -print -quit 2>/dev/null)\"; " +
                "if [ -z \"${'$'}forge_jar\" ]; then echo '[startMc] ${javaVersion.displayName} Forge: launch jar not found in libraries'; exit 1; fi; " +
                // 1.12- 的 universal 无 Main-Class，需要 classpath + relauncher 模式；
                // 1.13-1.16 的 server jar 自带 Main-Class（FMLServerTweaker）与 Class-Path 清单，直接 -jar。
                "if jar tf \"${'$'}forge_jar\" 2>/dev/null | grep -q 'net/minecraftforge/fml/relauncher/ServerLaunchWrapper.class'; then " +
                "forge_classpath=\"${'$'}(find libraries -type f -name '*.jar' -printf '%p:' 2>/dev/null)${'$'}(find . -maxdepth 1 -type f -name 'minecraft_server.*.jar' -printf '%p:' 2>/dev/null)\"; " +
                "LAUNCH_LEGACY_CP=1; else LAUNCH_LEGACY_CP=0; fi; "
        } else ""
        val forgeLibraryRepair = ""
        val javaArguments = if (launchesVerifiedLibraryJar) {
            "if [ \"${'$'}LAUNCH_LEGACY_CP\" = 1 ]; then " +
                "-cp \"${'$'}forge_classpath\" net.minecraftforge.fml.relauncher.ServerLaunchWrapper; " +
                "else -jar \"${'$'}forge_jar\"; fi"
        } else if (!guestLaunchArgs.isNullOrBlank()) {
            // Forge 1.17+/NeoForge 走这里：启动参数是 `@…/unix_args.txt`，与入口 jar 无关。
            guestLaunchArgs
        } else if (guestJar.isNotEmpty()) {
            "-jar '$guestJar'"
        } else {
            // 既没有 launchArgs 又没有 jar ⇒ 绝不能拼出 `-jar ''`：
            // java 只会吐一句 `Error: Unable to access jarfile`，日志里看不出根因。
            emitLog(
                "[startMc] 未找到可启动入口：目录里既没有入口 JAR，" +
                    "也没有 unix_args.txt / 启动脚本；请重新下载核心或补充入口文件"
            )
            throw RuntimeException("未找到可启动入口（无入口 JAR，也无 unix_args.txt）")
        }
        // 注意：此处**有意不使用** preloadEnv()。
        // proot 会把 rootfs 之外的路径映射掉，libheaptagfix.so 位于 App 的
        // nativeLibraryDir，在 guest 内没有对应的可访问路径。若强行设置
        // LD_PRELOAD，linker 找不到该库会直接导致 java 无法启动。
        // 该分支是 PRoot 来宾场景，本就不依赖这项优化，故留空。
        //
        // JAVA_HOME 与 java 路径都从画像推导：以前这里硬编码 ubuntuJava8Home
        // 和 `/usr/bin/java`，泛化后不能再用裸 `/usr/bin/java` —— 那是 apt 的
        // alternatives 符号链接，多版本共存时可能指向别的 JDK。
        val javaBin = profile.guestJavaBinaryCandidates.first()
        val command = "export JAVA_HOME=${profile.javaHomeInGuest}; " +
            "export PATH=\"${profile.javaHomeInGuest}/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin\"; " +
            "export TMPDIR=/tmp; export HOME=/root; export FONTCONFIG_PATH=/etc/fonts; " +
            "cd '$guestDir' && $forgeLibraryRepair$forgeServerClasspath exec $javaBin " +
            "-Djava.io.tmpdir=/tmp " +
            baseJvmProperties(maxHeapMb) +
            "-Xmx${maxHeapMb}m $javaArguments" + if (appendNogui) " nogui" else ""
        val rootfs = containerRootfs(profile)
        // PRoot creates glue files outside the guest rootfs. Keep this path in
        // the app-owned prefix; Termux's compatibility /usr/tmp may be absent
        // or inaccessible on newer Android storage namespaces.
        val prootTmp = profile.prootTmpDir(installer.rootDir).apply {
            mkdirs()
            setReadable(true, false)
            setWritable(true, false)
            setExecutable(true, false)
        }
        val sharedMemory = File(rootfs, "tmp").apply {
            mkdirs()
            setReadable(true, false)
            setWritable(true, false)
            setExecutable(true, false)
        }
        val resolver = prepareUbuntuDns(
            rootfs,
            profile.hostResolvConf(installer.rootDir),
            "${profile.distro.dirName}-resolv.conf"
        )
        val proot = ProotCommandBuilder.resolveProot(installer.rootDir, bundledLibDir)
        val shellArgs = ProotCommandBuilder.build(
            ProotCommandBuilder.Spec(
                prootPath = proot.absolutePath,
                rootfs = rootfs.absolutePath,
                sharedMemoryPath = sharedMemory.absolutePath,
                resolvConfPath = resolver.absolutePath,
                workDir = "/root",
                killOnExit = true,
                sysvipc = true,
                extraBinds = listOf("${serverDir.absolutePath}:$guestDir"),
                includeDebianFrontend = true,
                includeTimeZone = true,
                shellMode = ProotCommandBuilder.ShellMode.LOGIN,
                command = command,
                equalsStyle = false,
            ),
            timeZoneId = systemTimeZoneId(),
        )
        emitLog("[startMc] ${profile.displayName} PRoot 临时目录: ${prootTmp.absolutePath}")
        Log.i(TAG, "startMc ${profile.displayName} command: $command")
        assertLaunchCommandComplete(command, "startMcInProot")
        if (isLegacyForgeLaunch) {
            emitLog("[startMc] ${javaVersion.displayName} Forge: validating launch jar from verified library")
        }
        if (launchesVerifiedLibraryJar) {
            emitLog("[startMc] ${javaVersion.displayName} Forge: using ServerLaunchWrapper classpath mode")
        }
        emitLog("[startMc] java 路径: ${profile.displayName} → $javaBin")
        emitLog("[startMc] 正在启动 ${profile.displayName} 服务端...")
        val env = LinkedHashMap(executor.termuxEnv()).apply {
            putAll(prootEnvironment())
            put("PROOT_TMP_DIR", prootTmp.absolutePath)
            put("TMPDIR", prootTmp.absolutePath)
        }
        val useDirectProot = nativeProotBinary()?.absolutePath == proot.absolutePath
        return launchManagedServerProcess(
            label = "mc-ubuntu",
            command = if (useDirectProot) shellArgs else listOf(
                "/system/bin/sh",
                "-c",
                ProotCommandBuilder.toShellScript(shellArgs, prootTmp.absolutePath) { shellQuote(it) }
            ),
            env = env,
            serverDir = serverDir,
            logFile = logFile,
            onExit = { code ->
                Log.w(TAG, "${profile.displayName} MC process exited code=$code")
                emitLog("[startMc] ${profile.displayName} 服务端已退出 (exit=$code)")
                onExit(code)
            }
        )
    }

    private fun shellQuote(value: String): String = paths.shellQuote(value)

    private fun preloadEnv(jvmFlavor: JvmFlavor, vendor: JavaVendor): String =
        launchCommandBuilder.preloadEnv(jvmFlavor, vendor)

    private fun preloadLibs(jvmFlavor: JvmFlavor, vendor: JavaVendor): List<String> =
        launchCommandBuilder.preloadLibs(jvmFlavor, vendor)

    private fun heapTagLibPath(): String? = launchCommandBuilder.heapTagLibPath()

    private fun ipv6FixLibPath(): String? = paths.ipv6FixLibPath()

    private fun assertLaunchCommandComplete(
        command: String,
        tag: String,
        requireExecPrefix: Boolean = true,
        requireLauncherMarker: Boolean = true
    ) = launchCommandBuilder.assertLaunchCommandComplete(
        command,
        tag,
        requireExecPrefix,
        requireLauncherMarker
    )

    private fun baseJvmProperties(maxHeapMb: Int): String =
        launchCommandBuilder.baseJvmProperties(maxHeapMb)

    private fun serverTmpDirFor(serverDir: File): File = paths.serverTmpDirFor(serverDir)

    private fun systemTimeZoneId(): String? = paths.systemTimeZoneId()

    /**
     * 直接用 ProcessBuilder 启动 MC 服务（不再依赖 tmux）。
     * stdout/stderr 实时推送到 consoleFlow，同时写入日志文件。
     * onExit 回调在 MC 进程退出时触发。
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
        javaVendor: JavaVendor = JavaVendor.Termux
    ): Process = withLaunchLock {
        startMcImpl(jarPath, maxHeapMb, dirName, javaVersion, onExit, launchArgs, appendNogui, jvmFlavor, javaVendor)
    }

    /** [startMc] 的实际实现；由 [withLaunchLock] 持锁调用。 */
    private fun startMcImpl(
        jarPath: String,
        maxHeapMb: Int,
        dirName: String,
        javaVersion: JavaVersion,
        onExit: (Int) -> Unit,
        launchArgs: String?,
        appendNogui: Boolean,
        jvmFlavor: JvmFlavor,
        javaVendor: JavaVendor
    ): Process {
        Log.i(TAG, "startMc: jar=$jarPath heap=${maxHeapMb}m dirName=$dirName vendor=$javaVendor")

        // 已有存活进程就直接复用。「判断是否在跑」与 startMcImpl 末尾的 trackMcProcess
        // 现在被 withLaunchLock 串在同一把锁里，不再有"两边都读到 null 于是双开"的窗口。
        reuseLiveMcProcess(dirName)?.let { return it }

        val prefix = installer.rootDir.absolutePath
        val serverDir = serverDirFor(dirName)
        val logFile = prepareMcLogFile(serverDir)

        // 清理占用该服务器目录的孤儿 java 进程（app 重启后旧 MC 进程成孤儿，
        // 占着 world/session.lock → 新实例启动报 already locked）
        killOrphanMcProcess(serverDir)

        // 上一次崩溃的 abort 诊断不能跨启动复用：否则报告里会出现「上次的 Abort message
        // 解释这次的崩溃」这种最难拆的错配。
        lastNativeAbortDiagnostics = null

        // 来宾链路（PRoot 容器）：PRoot 来源的全部版本，以及历史遗留的
        // 「Termux + Java 8」组合 —— 后者在 PRoot 通用化之前就走容器，
        // 老配置里存的就是这个组合，必须保持同样的行为。
        //
        // 判定统一走 isProotGuestRuntime()，与 McServerController 的 Forge 安装路径
        // 共用同一个谓词，避免「启动走容器、安装走宿主」这类错位。
        if (isProotGuestRuntime(javaVendor, javaVersion)) {
            // guest 里的 loader 是 glibc 的 ld.so，加载不了我们这套 bionic 构建的
            // 预加载库 ⇒ 兼容层对它无效，如实提示而不是让用户以为 IPv6 可用。
            if (jvmFlavor == JvmFlavor.PatchedJdk) {
                emitLog(
                    "[startMc] 提示: ${javaVersion.displayName} 运行在 proot 容器内，" +
                        "${NativeLibraryBundler.IPV6_FIX_LIB} 无法注入，IPv6 监听仍不可用"
                )
            }
            return startMcInProot(javaVersion, javaVendor, jarPath, maxHeapMb, serverDir, onExit, launchArgs, logFile, appendNogui)
        }

        // 其余组合（Termux 的 11/17/21/25 与 FCL 的 17/21/25）共用同一条 Termux 宿主启动路径。
        val javaPath = resolveJavaPath(prefix, javaVersion, javaVendor) ?: run {
            emitLog(
                "[startMc] 错误: 找不到 ${javaVendor.logName} 的 ${javaVersion.displayName}，" +
                    "请先在「依赖与环境管理」里安装该运行环境"
            )
            throw RuntimeException("java not found: vendor=$javaVendor version=$javaVersion")
        }
        Log.i(TAG, "startMc: resolved java path = $javaPath")
        emitLog("[startMc] java 路径: $javaPath")
        // 明确写出这次跑的是哪一套 JVM：IPv6 到底能不能用，只能靠这一行
        // 加上 libipv6fix 自己往 stderr 打的那行确认（崩起来的时候看不出来）。
        when (javaVendor) {
            JavaVendor.Fcl -> emitLog(
                "[startMc] JVM 实现: FCL 原生 JRE（自带 IPv6 支持，server-ip 可写 ::）"
            )
            JavaVendor.Termux -> when (jvmFlavor) {
                JvmFlavor.TermuxJdk -> emitLog(
                    "[startMc] JVM 实现: Termux JDK（IPv6 监听不可用，server-ip 请留空或 0.0.0.0）"
                )
                JvmFlavor.PatchedJdk -> emitLog(
                    if (ipv6FixLibPath() != null) {
                        "[startMc] JVM 实现: Termux JDK + IPv6 兼容层（${NativeLibraryBundler.IPV6_FIX_LIB} 已注入）"
                    } else {
                        "[startMc] 警告: 缺少 ${NativeLibraryBundler.IPV6_FIX_LIB}（未随 APK 打包），本次 IPv6 监听不可用"
                    }
                )
            }
            // 走到这里说明分派逻辑出了问题：PRoot 来源在上面就已经转入
            // startMcInProot 了，不该落到宿主 JVM 分支。显式列出而不是用 else，
            // 这样将来新增来源时编译器会强制在这里做决定。
            JavaVendor.Proot -> emitLog(
                "[startMc] 警告: PRoot 来源不应走宿主 JVM 分支，请检查启动分派"
            )
        }

        val jvmTmpDir = serverTmpDirFor(serverDir).apply { mkdirs() }
        val nativeAccessArg = if (javaVersion == JavaVersion.Java25) "--enable-native-access=ALL-UNNAMED " else ""
        val trustStoreArgs = if (javaVendor == JavaVendor.Termux) {
            val decision = javaTrustStoreDecision(javaVersion)
            if (decision.injected) {
                emitLog("[startMc] 使用并集信任库：${decision.args.joinToString(" ")}")
            } else {
                emitLog("[startMc] 未注入并集信任库：${decision.note}（本次 HTTPS 走 JDK 自带 cacerts）")
            }
            decision.args.joinToString(" ") { "'$it'" }
        } else ""

        val launcherBin = FclLaunchSpecBuilder.findLauncherBinary(bundledLibDir)
            ?: throw RuntimeException("缺少原生 JVM 启动器 (${NativeLibraryBundler.LAUNCHER_LIB})，请重新安装应用")
        val hostJvmHome = if (javaVendor == JavaVendor.Termux) {
            jdkHome(javaVersion) ?: File(javaPath).parentFile?.parentFile
        } else {
            File(javaPath).parentFile?.parentFile
        } ?: throw RuntimeException("无法解析 ${javaVendor.logName} JRE 根目录: $javaPath")
        val rawTokens = buildList {
            if (nativeAccessArg.isNotBlank()) add(nativeAccessArg.trim())
            if (trustStoreArgs.isNotBlank()) {
                addAll(JvmArgfileExpander.splitCommandTokens(trustStoreArgs))
            }
            addAll(JvmArgfileExpander.splitCommandTokens(baseJvmProperties(maxHeapMb)))
            add("-Xmx${maxHeapMb}m")
            val tail = launchArgs ?: "-jar $jarPath"
            addAll(JvmArgfileExpander.splitCommandTokens(tail))
            if (appendNogui) add("nogui")
        }
        val extraLibDirs = if (javaVendor == JavaVendor.Termux) nativeRuntimeLibDirs() else emptyList()
        val extraEnv = if (javaVendor == JavaVendor.Termux) buildHostTermuxJvmEnv(jvmFlavor) else emptyMap()
        val spec = FclLaunchSpecBuilder.build(
            launcherBinary = launcherBin,
            jvmHome = hostJvmHome,
            nativeLibDir = bundledLibDir!!,
            serverDir = serverDir,
            tmpDir = jvmTmpDir,
            jvmArgs = rawTokens,
            baseEnv = executor.termuxEnv(),
            timeZoneId = systemTimeZoneId(),
            extraLibraryDirs = extraLibDirs,
            extraEnv = extraEnv
        )
        val envSummary = "[startMc] 启动环境: 来源=${javaVendor.logName} 实现=LibLaunch($jvmFlavor) " +
            "java=${launcherBin.name} jre=${hostJvmHome.name} heaptagfix=内置mallopt " +
            "LD_PRELOAD=${extraEnv["LD_PRELOAD"] ?: "(无)"}"
        lastLaunchEnvSummary = envSummary
        emitLog(envSummary)
        Log.i(TAG, envSummary)
        return launchManagedServerProcess(
            label = if (javaVendor == JavaVendor.Fcl) "mc-fcl" else "mc-termux-native",
            command = spec.argv,
            env = spec.env,
            serverDir = serverDir,
            logFile = logFile,
            captureNativeAbort = true,
            onExit = onExit
        )
    }

    // ── native 异常退出的证据采集 ─────────────────────────────────

    /**
     * 进程以 native 信号退出时，从 logcat 里把 abort message / backtrace 抢下来。
     *
     * ## 为什么必须做这一步
     *
     * `exit=134`（SIGABRT）/`139`（SIGSEGV）这类退出的特征就是「**没有任何 Java 栈**」：
     * java 进程在 native 层就 abort 了，会话日志往往只剩两三行（例如 Paperclip 的
     * `Downloading mojang_1.20.1.jar`）。凭这两三行做归因只能是低置信度，
     * 而这正是用户反馈里最常见、开发者最容易「复现不了」的一类。
     *
     * 真正的根因只写在 logcat 里：
     *   - `Abort message: '...'`（libc 在 abort 前打印，JVM 的 `Check failed`/`assert` 都在里面）
     *   - `Fatal signal 6 (SIGABRT) ...` + backtrace（tombstone 摘要）
     * 而且 logd 是环形缓冲，几分钟就会被冲掉，所以只能在这里立刻抓。
     *
     * ## 权限
     * java 是**同 uid 子进程**，logd 允许读取本 uid 的日志条目，不需要 READ_LOGS。
     * 读不到时（厂商裁剪 logd / 被策略禁止）不报错，只留一行「未采集到」，
     * 这样报告里能区分「没崩出信息」和「我们没抓到」。
     */
    private fun captureNativeAbortIfNeeded(pid: Int, exitCode: Int) =
        diagnostics.captureNativeAbortIfNeeded(pid, exitCode)

    /**
     * 用 PocketMine 专用 PHP 运行 PocketMine-MP（PHP 为 Android 原生构建，
     * 含 PM5 全部必需扩展；php.ini 通过 PHPRC 环境变量显式指定）。
     * 进程管理与日志处理与 [startMc] 一致。
     */
    fun startPhp(
        phpBinaryPath: String,
        phpIniPath: String,
        pharPath: String,
        dirName: String,
        onExit: (Int) -> Unit
    ): Process = withLaunchLock {
        startPhpImpl(phpBinaryPath, phpIniPath, pharPath, dirName, onExit)
    }

    /** [startPhp] 的实际实现；由 [withLaunchLock] 持锁调用。 */
    private fun startPhpImpl(
        phpBinaryPath: String,
        phpIniPath: String,
        pharPath: String,
        dirName: String,
        onExit: (Int) -> Unit
    ): Process {
        Log.i(TAG, "startPhp: php=$phpBinaryPath phar=$pharPath dirName=$dirName")
        reuseLiveMcProcess(dirName)?.let { return it }

        val prefix = installer.rootDir.absolutePath
        val serverDir = serverDirFor(dirName)
        val logFile = prepareMcLogFile(serverDir)
        killOrphanMcProcess(serverDir)

        val phpLoader = nativePhpLoader()
            ?: throw RuntimeException("缺少原生 PHP 加载器 (${NativeLibraryBundler.PHP_LOADER_LIB})，请重新安装应用")
        File(phpBinaryPath).let { phpFile ->
            if (phpFile.isFile && phpFile.canWrite()) {
                runCatching { Os.chmod(phpFile.absolutePath, 0b100_100_100) }
            }
        }
        val env = LinkedHashMap(executor.termuxEnv()).apply {
            put("PHPRC", phpIniPath)
            put("HOME", File(appContext.filesDir, "home").apply { mkdirs() }.absolutePath)
            put("TMPDIR", File(appContext.cacheDir, "tmp").apply { mkdirs() }.absolutePath)
        }
        Log.i(TAG, "startPhp via libphploader.so: $phpBinaryPath ${File(pharPath).name}")
        return launchManagedServerProcess(
            label = "php-native",
            command = listOf(phpLoader.absolutePath, phpBinaryPath, File(pharPath).name, "--no-wizard"),
            env = env,
            serverDir = serverDir,
            logFile = logFile,
            onExit = onExit
        )
    }

    /**
     * 启动官方基岩版 BDS。
     *
     * 有两条完全不同的执行路径，由可执行文件的架构决定：
     *
     *  1. **原生**（目录里的 `bedrock_server` 就是 aarch64）：直接 `exec ./bedrock_server`，
     *     只需 `LD_LIBRARY_PATH=<serverDir>`。
     *  2. **box64 转译**（官方发行版，x86_64）：在 PRoot Ubuntu 容器里用 box64 执行
     *     私有目录里的运行副本（公共存储是 FUSE、noexec，不能就地执行）。
     *     见 [startBdsViaBox64]。
     *
     * 两条路径共用同一套进程托管（[trackMcProcess] / [prepareMcLogFile] / 退出回调），
     * 因为对上层来说它就是「一个子进程 + 日志落文件 + stdin 发控制台命令」。
     *
     * @param version 核心版本，用来定位按版本共享的可执行副本
     */
    fun startBds(dirName: String, version: String, onExit: (Int) -> Unit): Process = withLaunchLock {
        startBdsImpl(dirName, version, onExit)
    }

    private fun startBdsImpl(dirName: String, version: String, onExit: (Int) -> Unit): Process {
        Log.i(TAG, "startBds: dirName=$dirName version=$version")
        reuseLiveMcProcess(dirName)?.let { return it }

        val serverDir = serverDirFor(dirName)
        val logFile = prepareMcLogFile(serverDir)
        killOrphanMcProcess(serverDir)

        val entry = File(serverDir, com.mineserve.mobile.server.BdsSupport.ENTRY_NAME)
        if (!entry.isFile) throw RuntimeException("BDS 主程序缺失：${entry.absolutePath}")

        // 架构决定路径：x86_64 官方发行版必须走容器 + box64
        val check = com.mineserve.mobile.server.BdsSupport.checkLaunch(
            serverDir,
            android.os.Build.SUPPORTED_ABIS.toList()
        )
        if (check.needsBox64) {
            return startBdsViaBox64(dirName, version, serverDir, logFile, onExit)
        }

        val cmd = "export PATH='/system/bin:/system/xbin'; " +
            "export LD_LIBRARY_PATH='${serverDir.absolutePath}'; " +
            "export HOME='${installer.rootDir.absolutePath}/home'; " +
            "export TMPDIR='${installer.rootDir.absolutePath}/tmp'; " +
            "cd '${serverDir.absolutePath}' && exec './${entry.name}'"

        Log.i(TAG, "startBds command: $cmd")
        return launchManagedServerProcess(
            label = "bds",
            command = listOf("/system/bin/sh", "-c", cmd),
            env = mapOf("LD_LIBRARY_PATH" to serverDir.absolutePath),
            serverDir = serverDir,
            logFile = logFile,
            onExit = onExit
        )
    }

    // ── BDS：box64 转译路径（官方 x86_64 发行版） ────────────────

    /**
     * BDS 用的容器画像。
     *
     * **固定为 Jammy**，不跟随 [selectedProotDistro]。
     *
     * 以前这里跟随用户「给 Java 选的发行版」以共用同一个 rootfs（省掉一份 150MB 容器），
     * 但内置 box64 是预编译 ELF，写死了 `GLIBC_2.32`–`GLIBC_2.35` 符号版本；
     * 用户选 focal（glibc 2.31）时它连 main 都进不去，只会打印
     * `version GLIBC_2.3x not found (required by .../box64)`。
     *
     * 共用省下的 150MB 换不来「能启动」，且失败点在对用户完全不可见的 proot 输出里，
     * 所以这里改为硬约束：BDS 容器永远是 [BdsContainerDistro]。
     *
     * @see BdsBox64MinGlibc
     */
    fun bdsContainerProfile(): ProotContainerProfile = BdsContainerProfile

    /**
     * 准备 BDS 用的 glibc 容器（PRoot Ubuntu rootfs + proot 本身）。
     *
     * 只负责「容器能跑起来」，box64 的获取由
     * [com.mineserve.mobile.server.BdsEnvironmentManager] 负责 —— 那里的下载是
     * 多源 + 校验的，放进运行时类会把状态机和网络重试混在一起。
     *
     * @param onProgress 0..100，包含 rootfs 下载与解压
     * @return 容器是否可用
     */
    suspend fun prepareBdsContainer(
        profile: ProotContainerProfile,
        onProgress: (Int) -> Unit = {}
    ): Boolean = withContext(Dispatchers.IO) {
        prepareUbuntuRuntime(profile) { pct -> onProgress(pct) }
    }

    /**
     * 初始化收尾的实测：在容器里真正跑一次 box64。
     *
     * 只看「文件存在、架构是 aarch64」是不够的 —— 用户装的可能是缺库的包、
     * 或者容器里 glibc 版本不满足要求，这些都会在第一次启动服务端时才炸，
     * 而那时候用户已经离开环境页面，只会看到「服务器启动失败」。
     *
     * @return null 表示可用；否则是给用户看的原因
     */
    fun verifyBdsBox64(profile: ProotContainerProfile, bdsRoot: File): String? {
        val guestRoot = com.mineserve.mobile.server.BdsRuntime.GUEST_ROOT
        val bind = "${bdsRoot.absolutePath}:$guestRoot"
        val command = "export BOX64_NOBANNER=1; '$guestRoot/box64' -v 2>&1 | grep -qi box64"
        // 120 秒：首次在容器里跑 box64 要先加载 glibc、建 DynaRec 缓存，
        // 慢设备上 60 秒会让「装好了但自检超时」误判成失败。
        val code = runUbuntu(command, 120_000, listOf(bind), profile)
        if (code == 0) return null
        val tail = executor.lastTail?.trim()?.takeLast(300)
        return "容器内执行 box64 失败（exit=$code）" + if (tail.isNullOrBlank()) "" else "：$tail"
    }

    /**
     * 在容器里用 box64 启动 BDS。
     *
     * 为什么不能 `cd 服务器目录 && ./bedrock_server`：公共存储是 FUSE 且带 `noexec`，
     * 244MB 的主程序既没有执行位、也无法被 mmap 成可执行段。因此：
     *
     *  - 主程序先复制到 `<私有目录>/var/lib/mineserve/bds/payload/<版本>/`（真实文件系统），
     *    同一个 BDS 版本只复制一次；
     *  - 每个服务器一个 run 目录，里面用**符号链接**指向那份共享副本，再额外铺
     *    `definitions` / `resource_packs` 等内容的回链（见 [BdsRuntime.prepareRunDir]）；
     *  - 工作目录仍是服务器目录，所以 `server.properties`、`worlds/`、`logs/`
     *    全部落在用户看得到的地方，备份/文件管理/端口同步一行都不用改。
     */
    private fun startBdsViaBox64(
        dirName: String,
        version: String,
        serverDir: File,
        logFile: File,
        onExit: (Int) -> Unit
    ): Process {
        val profile = bdsContainerProfile()
        val prefix = installer.rootDir
        val box64 = com.mineserve.mobile.server.BdsRuntime.box64Binary(prefix)
        if (!box64.isFile) {
            throw RuntimeException(
                "BDS 专属运行环境未初始化。请先到「依赖与环境管理 → BDS」点「初始化环境」"
            )
        }
        // 容器可能在初始化之后被单独删掉（例如用户清理存储，或换了发行版）。
        // 这时环境标记还在，但 proot 一定起不来 —— 提前说清楚，别让用户对着
        // 一句晦涩的 proot 报错自己猜。
        if (!containerRootfsReady(profile)) {
            throw RuntimeException(
                "BDS 运行环境所需的 ${profile.distro.displayName} 容器已不存在。" +
                    "请到「依赖与环境管理 → BDS」重新初始化"
            )
        }
        emitLog("[bds] 正在准备可执行副本（公共存储不可执行，需复制到应用私有目录）")
        var lastPercent = -1
        val payload = com.mineserve.mobile.server.BdsRuntime.stageEntry(
            serverDir = serverDir,
            version = version,
            payloadDir = com.mineserve.mobile.server.BdsRuntime.payloadDir(prefix, version)
        ) { done, total ->
            if (total > 0) {
                val percent = (done * 100 / total).toInt()
                if (percent / 10 != lastPercent / 10) {
                    lastPercent = percent
                    emitLog("[bds] 复制 bedrock_server $percent%")
                }
            }
        }
        val runDir = com.mineserve.mobile.server.BdsRuntime.runDir(prefix, dirName)
        com.mineserve.mobile.server.BdsRuntime.prepareRunDir(
            serverDir = serverDir,
            runDir = runDir,
            payloadEntry = payload,
            guestServerDir = GUEST_SERVER_DIR
        )

        /*
         * SONAME 别名：老版本（1.21 之前）的包自带一批 .so，其中 `libcurl.so.4`
         * 的 SONAME 是 `libcurl-gnutls.so.4`（Mojang 在 Debian 系上构建），而包里
         * 只有前者这一个文件名。正常发行版靠 `libcurl4` 包里的软链补齐，
         * 直接拷文件的安装包没有 —— box64 按 SONAME 找库时就会报
         * `Error initializing native libcurl.so.4 (last dlerror is libcurl-gnutls.so.4)`
         * 然后 `Error: Loading needed libs in elf .../bedrock_server`。
         * 这里按 ELF 里写的 SONAME 补软链，不写死任何库名。
         */
        val aliases = runCatching {
            val rootfsHost = containerRootfs(profile)
            com.mineserve.mobile.server.BdsElfDeps.repairAliases(
                entry = File(runDir, com.mineserve.mobile.server.BdsRuntime.ENTRY_NAME),
                runDir = runDir,
                guestRunDir = "${com.mineserve.mobile.server.BdsRuntime.GUEST_ROOT}/run/$dirName",
                // 容器里那几份系统库也要算进来：老版本声明依赖 libcurl.so.4，
                // 而它可能只有容器里有（PRoot 默认搜索路径里本来就有 /usr/lib/x86_64-linux-gnu）
                searchDirs = listOf(
                    "/usr/lib/x86_64-linux-gnu",
                    "/lib/x86_64-linux-gnu",
                    "/usr/lib"
                ).map { guest ->
                    com.mineserve.mobile.server.BdsElfDeps.LibDir(File(rootfsHost, guest.trimStart('/')), guest)
                } + listOf(
                    com.mineserve.mobile.server.BdsElfDeps.LibDir(
                        serverDir,
                        GUEST_SERVER_DIR
                    )
                )
            )
        }.getOrDefault(emptyList())
        aliases.forEach { (alias, real) ->
            emitLog("[bds] 兼容别名：$alias → $real（包内 SONAME 与文件名不一致）")
        }

        // 启动前把「还缺哪些系统库」说清楚：缺库的最终现象是 box64 一句
        // `Error loading needed libs`，用户完全看不出缺的是哪一个。
        val missingDeps = runCatching {
            com.mineserve.mobile.server.BdsElfDeps.missingNeeded(
                File(runDir, com.mineserve.mobile.server.BdsRuntime.ENTRY_NAME),
                listOf(
                    runDir,
                    serverDir,
                    com.mineserve.mobile.server.BdsRuntime.x86LibDir(prefix)
                )
            )
        }.getOrDefault(emptyList())
        if (missingDeps.isNotEmpty()) {
            // 这些库由「BDS 运行环境」初始化时联网补齐（x86libs/），不再让用户进容器
            // 手动 apt —— arm64 容器里 apt 装出来的同名库 box64 用不了（wrong ELF class）。
            emitLog(
                "[bds] 注意：该版本还需 x86_64 运行库 ${missingDeps.joinToString()}；" +
                    "回到「BDS 运行环境」点「重新初始化」会自动联网补齐"
            )
        }

        val guestBox64 = "${com.mineserve.mobile.server.BdsRuntime.GUEST_ROOT}/box64"
        val guestEntry = "${com.mineserve.mobile.server.BdsRuntime.GUEST_ROOT}/run/$dirName/" +
            com.mineserve.mobile.server.BdsRuntime.ENTRY_NAME
        // BOX64_NOBANNER：BDS 的日志里不需要 box64 自己的横幅
        //
        // **BOX64_LD_LIBRARY_PATH 是关键**（不能写成 LD_LIBRARY_PATH）：
        //  - 官方 bedrock_server 是**动态链接**的 x86_64 程序，DT_NEEDED 里是
        //    libc.so.6 / libm.so.6 / libpthread.so.0 / libdl.so.2 / librt.so.1 /
        //    libgcc_s.so.1 / ld-linux-x86-64.so.2，全部是 x86_64 架构的 glibc 运行库；
        //    box64 只翻译指令，库要自己给，缺了就是
        //    `Error loading needed libs in elf .../bedrock_server` + exit=255。
        //  - 这些库**绝对不能**塞进给 box64 进程自己的 LD_LIBRARY_PATH：box64 是
        //    aarch64 glibc 程序，它的 libc.so.6 会被我们这份 x86_64 的顶掉，
        //    直接 `wrong ELF class` 起不来。BOX64_LD_LIBRARY_PATH 只影响它给
        //    被翻译程序找库的顺序，正是这里要的语义。
        //  - 顺序：内置 x86 库 → 服务器目录（老版本 BDS 把 libCrypto/libssl 放在
        //    服务端目录里）→ 运行目录（符号链接那一层）。
        // 顺序：内置 x86 库 → 服务器目录（老版本 BDS 把 libCrypto/libssl 放在
        // 服务端目录里）→ 运行目录（符号链接那一层）→ 容器系统库。
        // 最后两段是给老版本兜底的：1.21 之前的包不保证把所有依赖都带全
        // （例如需要系统 libssl3 / libstdc++6），容器里有就用，没有就由上面
        // 那条「还缺哪些系统库」的日志点名。放在最后才不会顶掉我们自己的 glibc。
        val guestLibs = "${com.mineserve.mobile.server.BdsRuntime.GUEST_ROOT}/x86libs"
        // BOX64_RCFILE：box64 默认只读 /etc/box64.box64rc 与 ~/.box64rc，
        // 我们解包出来的那份在 bind 目录里，必须显式指路，否则分支调优全部不生效。
        val rcFile = com.mineserve.mobile.server.BdsRuntime.box64rcFile(prefix)
        val rcExport = if (rcFile.isFile) {
            "export BOX64_RCFILE='${com.mineserve.mobile.server.BdsRuntime.GUEST_ROOT}/${rcFile.name}'; "
        } else ""
        val libExport = "export BOX64_LD_LIBRARY_PATH='$guestLibs:$GUEST_SERVER_DIR:" +
            "${com.mineserve.mobile.server.BdsRuntime.GUEST_ROOT}/run/$dirName" +
            ":/usr/lib/x86_64-linux-gnu:/lib/x86_64-linux-gnu'; "
        val command = libExport +
            "export BOX64_NOBANNER=1; " +
            rcExport +
            "cd '$GUEST_SERVER_DIR' && exec '$guestBox64' '$guestEntry'"

        val rootfs = containerRootfs(profile)
        val prootTmp = profile.prootTmpDir(prefix).apply {
            mkdirs()
            setReadable(true, false)
            setWritable(true, false)
            setExecutable(true, false)
        }
        val sharedMemory = File(rootfs, "tmp").apply {
            mkdirs()
            setReadable(true, false)
            setWritable(true, false)
            setExecutable(true, false)
        }
        val resolver = prepareUbuntuDns(
            rootfs,
            profile.hostResolvConf(prefix),
            "${profile.distro.dirName}-resolv.conf"
        )
        /*
         * CA 根证书：Ubuntu Base 的最小 rootfs 常常没有 ca-certificates，
         * 在线模式（online-mode=true）要靠 libcurl 走 HTTPS 连微软认证服务，
         * 没根证书就校验不了 → 挂 60 秒后报 `Could not connect to Minecraft services`，
         * 与「被墙」的现象一模一样（2026-10-31 真机踩过）。
         */
        val caCount = com.mineserve.mobile.server.BdsRuntime.ensureGuestCaBundle(rootfs)
        when {
            caCount > 0 -> emitLog("[bds] 已为容器补入 $caCount 个 CA 根证书（在线模式需要）")
            caCount == 0 -> emitLog("[bds] 警告：容器缺 CA 根证书且未能补入，在线模式会连不上微软服务")
        }
        val caEnv = if (com.mineserve.mobile.server.BdsRuntime.guestCaBundle(rootfs).isFile) {
            listOf(
                // 显式指路：不同发行版 OpenSSL 编译期默认路径不一致，靠环境变量最稳
                "SSL_CERT_FILE=/etc/ssl/certs/ca-certificates.crt",
                "CURL_CA_BUNDLE=/etc/ssl/certs/ca-certificates.crt",
                "SSL_CERT_DIR=/etc/ssl/certs"
            )
        } else emptyList()
        val proot = ProotCommandBuilder.resolveProot(prefix, bundledLibDir)
        val bdsRoot = com.mineserve.mobile.server.BdsRuntime.rootDir(prefix)
        val shellArgs = ProotCommandBuilder.build(
            ProotCommandBuilder.Spec(
                prootPath = proot.absolutePath,
                rootfs = rootfs.absolutePath,
                sharedMemoryPath = sharedMemory.absolutePath,
                resolvConfPath = resolver.absolutePath,
                workDir = "/root",
                killOnExit = true,
                sysvipc = true,
                extraBinds = listOf(
                    "${bdsRoot.absolutePath}:${com.mineserve.mobile.server.BdsRuntime.GUEST_ROOT}",
                    "${serverDir.absolutePath}:$GUEST_SERVER_DIR",
                ),
                // caEnv 是 BDS 特有的证书环境变量，必须插在标准环境变量之后、TZ 之前
                extraEnv = caEnv,
                includeDebianFrontend = true,
                includeTimeZone = true,
                shellMode = ProotCommandBuilder.ShellMode.LOGIN,
                command = command,
                equalsStyle = false,
            ),
            timeZoneId = systemTimeZoneId(),
        )
        assertLaunchCommandComplete(command, "startBdsViaBox64", requireLauncherMarker = false)
        Log.i(TAG, "startBdsViaBox64 command: $command")
        emitLog("[bds] 正在以 box64 转译启动 BDS ${version}（首次启动较慢，转译执行性能低于原生）")
        emitLog("[bds] 若见到 box64 的 Loading needed libs 提示可忽略，以出现 Starting Server 为准")
        val env = LinkedHashMap(executor.termuxEnv()).apply {
            putAll(prootEnvironment())
            put("PROOT_TMP_DIR", prootTmp.absolutePath)
            put("TMPDIR", prootTmp.absolutePath)
        }
        val useDirectProot = nativeProotBinary()?.absolutePath == proot.absolutePath
        return launchManagedServerProcess(
            label = "bds-box64",
            command = if (useDirectProot) shellArgs else listOf(
                "/system/bin/sh",
                "-c",
                ProotCommandBuilder.toShellScript(shellArgs, prootTmp.absolutePath) { shellQuote(it) }
            ),
            env = env,
            serverDir = serverDir,
            logFile = logFile,
            watchBdsQuitGuard = true,
            onExit = onExit
        )
    }

    // ── BDS 网络自检（在线模式排障） ──────────────────────────────

    /**
     * 在 BDS 用的**同一个** PRoot 容器里做一次出网自检。
     *
     * 存在意义：`online-mode=true` 时 BDS 只给一句 `Could not connect to Minecraft
     * services`，看不出是 DNS 污染、TCP 被拦、还是容器缺 CA。这三段的判据完全不同，
     * 猜错方向会白折腾（用户开着代理却依然失败，就是分不清是哪一段断的）。
     *
     * 只依赖 Ubuntu Base 自带的工具（getent / coreutils timeout / bash 的 `/dev/tcp`），
     * 不假设容器里装过 curl 或 openssl。
     *
     * @return 逐行输出（调用方原样打进控制台）
     */
    suspend fun probeBdsNetwork(dirName: String?): List<String> = withContext(Dispatchers.IO) {
        val profile = bdsContainerProfile()
        val prefix = installer.rootDir
        val rootfs = containerRootfs(profile)
        if (!containerRootfsReady(profile)) {
            return@withContext listOf("容器未就绪：请先在「依赖与环境管理 → BDS」初始化环境")
        }
        val proot = nativeProotBinary()
            ?: listOf(File(prefix, "bin/proot"), File(prefix, "usr/bin/proot"))
                .firstOrNull { it.isFile && it.canExecute() }
            ?: return@withContext listOf("proot 不可用：请重新初始化 BDS 环境")

        val prootTmp = profile.prootTmpDir(prefix).apply { mkdirs() }
        val sharedMemory = File(rootfs, "tmp").apply { mkdirs() }
        val resolver = prepareUbuntuDns(
            rootfs,
            profile.hostResolvConf(prefix),
            "${profile.distro.dirName}-resolv.conf"
        )
        // 自检顺便把 CA 补上：真机实测容器里 ca-certificates.crt 不存在，
        // 而在线模式的 TLS 校验必须靠它（详见 ensureGuestCaBundle 的注释）。
        val caPems = com.mineserve.mobile.server.BdsRuntime.ensureGuestCaBundle(rootfs)

        // 用 IP 直连而不是域名：否则 `/dev/tcp` 会自己再解析一次，DNS 失败会
        // 被伪装成 TCP 失败，正好把要区分的东西混在一起。
        val script = """
            echo "容器时间: ${'$'}(date -u '+%Y-%m-%d %H:%M:%S UTC')"
            echo "DNS 配置:"
            sed 's/^/  /' /etc/resolv.conf 2>/dev/null || echo "  (读不到 /etc/resolv.conf)"
            if [ -s /etc/ssl/certs/ca-certificates.crt ]; then
              echo "CA 证书: ${'$'}(wc -c < /etc/ssl/certs/ca-certificates.crt) 字节"
            else
              echo "CA 证书: 缺失"
            fi
            for h in api.minecraftservices.com user.auth.xboxlive.com xsts.auth.xboxlive.com multiplayer.minecraft.net; do
              ip=${'$'}(getent ahostsv4 "${'$'}h" 2>/dev/null | awk 'NR==1{print ${'$'}1}')
              if [ -z "${'$'}ip" ]; then
                ip=${'$'}(getent hosts "${'$'}h" 2>/dev/null | awk 'NR==1{print ${'$'}1}')
              fi
              if [ -z "${'$'}ip" ]; then
                echo "DNS 失败: ${'$'}h"
                continue
              fi
              echo "DNS ok: ${'$'}h -> ${'$'}ip"
              if timeout 8 bash -c "exec 3<>/dev/tcp/${'$'}ip/443" 2>/dev/null; then
                echo "TCP ok: ${'$'}h:443"
              else
                echo "TCP 失败: ${'$'}h:443"
              fi
            done
        """.trimIndent()

        // 服务器目录的绑定只在目录存在时才加——历史上是这样，不能改成无条件绑
        val conditionalBinds = buildList {
            dirName?.let { name ->
                val serverDir = serverDirFor(name)
                if (serverDir.isDirectory) add("${serverDir.absolutePath}:$GUEST_SERVER_DIR")
            }
        }
        val args = ProotCommandBuilder.build(
            ProotCommandBuilder.Spec(
                prootPath = proot.absolutePath,
                rootfs = rootfs.absolutePath,
                sharedMemoryPath = sharedMemory.absolutePath,
                resolvConfPath = resolver.absolutePath,
                workDir = "/root",
                killOnExit = true,
                sysvipc = true,
                extraBinds = conditionalBinds,
                // 这里历史上没有 DEBIAN_FRONTEND，也没有 TZ，保持原样
                includeDebianFrontend = false,
                includeTimeZone = false,
                shellMode = ProotCommandBuilder.ShellMode.LOGIN,
                command = script,
                equalsStyle = false,
            ),
            timeZoneId = null,
        )

        val process = try {
            val useDirect = nativeProotBinary()?.absolutePath == proot.absolutePath
            val cmdList = if (useDirect) args else listOf(
                "/system/bin/sh", "-c",
                ProotCommandBuilder.toShellScript(args, prootTmp.absolutePath) { shellQuote(it) }
            )
            ProcessBuilder(cmdList).apply {
                redirectErrorStream(true)
                environment().putAll(executor.termuxEnv())
                environment().putAll(prootEnvironment())
                environment()["PROOT_TMP_DIR"] = prootTmp.absolutePath
                environment()["TMPDIR"] = prootTmp.absolutePath
            }.start()
        } catch (e: Exception) {
            return@withContext listOf("自检启动失败：${e.message}")
        }

        val lines = java.util.Collections.synchronizedList(mutableListOf<String>())
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().forEachLine { line ->
                    if (line.isNotBlank()) lines.add(line.trim())
                }
            }
        }.apply { isDaemon = true; start() }

        val finished = runCatching {
            process.waitFor(120, java.util.concurrent.TimeUnit.SECONDS)
        }.getOrDefault(false)
        if (!finished) {
            // destroy() 对 proot（ptrace 宿主）常常无效：超时后容器里的 proot 与 tracee
            // 会继续活着，占着 PROOT_TMP_DIR 胶水文件与 rootfs。用户反复点「网络自检」
            // 就会累积进程，所以这里必须强杀。
            runCatching { process.destroy() }
            runCatching { process.destroyForcibly() }
            lines.add("自检超时（120s），已中止")
        }
        reader.join(3000)
        val out = lines.toList().toMutableList()
        out += if (caPems > 0) {
            "CA 修复: 已从系统根证书补入 $caPems 个（容器原先缺失）"
        } else if (caPems == 0) {
            "CA 修复: 系统里也没找到根证书，无法补入"
        } else {
            "CA 修复: 已有可用 bundle，未改动"
        }
        /*
         * TLS 握手单独测一次（在 App 进程里用 JSSE）。
         *
         * 为什么 TCP 通了还要测：GFW 对部分域名是**放行 SYN、掐 TLS 的 SNI**，
         * `/dev/tcp` 只能看到 443 通，看不到后面被重置。这一条能把它区分出来。
         */
        for (host in TLS_PROBE_HOSTS) {
            val result = probeTlsHandshake(host)
            out += if (result == "ok") "TLS ok: $host" else "TLS 失败: $host（$result）"
        }
        out.toList()
    }

    /** 对单个域名做一次真实的 TLS 握手（带 SNI），返回 "ok" 或失败原因 */
    private fun probeTlsHandshake(host: String, timeoutMs: Int = 8000): String {
        val socket = try {
            (javax.net.ssl.SSLSocketFactory.getDefault().createSocket()) as javax.net.ssl.SSLSocket
        } catch (e: Exception) {
            return "无法创建 TLS 套接字：${e.message}"
        }
        return try {
            socket.soTimeout = timeoutMs
            socket.connect(java.net.InetSocketAddress(host, 443), timeoutMs)
            socket.sslParameters = socket.sslParameters.apply {
                serverNames = listOf(javax.net.ssl.SNIHostName(host))
            }
            socket.startHandshake()
            "ok"
        } catch (e: Exception) {
            (e.message ?: e.javaClass.simpleName).take(80)
        } finally {
            runCatching { socket.close() }
        }
    }

    /** 在线模式启动时 BDS 一定会碰的四个域名 */
    private val TLS_PROBE_HOSTS = listOf(
        "api.minecraftservices.com",
        "user.auth.xboxlive.com",
        "xsts.auth.xboxlive.com",
        "multiplayer.minecraft.net"
    )

    /**
     * 使用完全自定义命令启动 MC 服务端（高级选项：完全自定义启动命令模式）。
     * 直接执行用户提供的完整 shell 命令，不进行任何自动拼接。
     */
    fun startMcCustom(
        command: String,
        dirName: String,
        onExit: (Int) -> Unit,
        jvmFlavor: JvmFlavor = JvmFlavor.PatchedJdk,
        javaVendor: JavaVendor = JavaVendor.Termux,
        javaVersion: JavaVersion? = null
    ): Process = withLaunchLock {
        startMcCustomImpl(command, dirName, onExit, jvmFlavor, javaVendor, javaVersion)
    }

    /** [startMcCustom] 的实际实现；由 [withLaunchLock] 持锁调用。 */
    private fun startMcCustomImpl(
        command: String,
        dirName: String,
        onExit: (Int) -> Unit,
        jvmFlavor: JvmFlavor,
        javaVendor: JavaVendor,
        javaVersion: JavaVersion?
    ): Process {
        Log.i(TAG, "startMcCustom: command=$command dirName=$dirName vendor=$javaVendor version=$javaVersion")

        reuseLiveMcProcess(dirName)?.let { return it }

        val serverDir = serverDirFor(dirName)
        val logFile = prepareMcLogFile(serverDir)

        killOrphanMcProcess(serverDir)

        val rcFile = runCatching { ensureShellRcFile(javaVersion, javaVendor, jvmFlavor) }.getOrNull()
        val nativeShell = nativeShellBinary()
            ?: File("/system/bin/sh")
        val customCmd = if (rcFile != null) {
            listOf(
                nativeShell.absolutePath,
                "-c",
                ". ${shellQuote(rcFile.absolutePath)}; cd '$serverDir' && $command"
            )
        } else {
            listOf(
                nativeShell.absolutePath,
                "-c",
                "cd '$serverDir' && $command"
            )
        }
        emitLog("[startMc] 自定义启动命令: $command")
        return launchManagedServerProcess(
            label = "mc-custom",
            command = customCmd,
            env = executor.termuxEnv(),
            serverDir = serverDir,
            logFile = logFile,
            watchBdsQuitGuard = true,
            onExit = onExit
        )
    }

    /**
     * 最近一次「用户主动停止」请求的时间戳（0 = 从未请求过）。
     *
     * ## 为什么放在这里而不是 McServerController
     * 主动停止的入口不止一个：通知栏停止按钮、删除运行环境、备份前暂停……
     * 它们最终都汇聚到 [stopMc]。把标记打在**汇聚点**，就不会漏掉任何入口。
     *
     * 消费方是 `McServerController.createExitHandler`：它原本只凭
     * "退出发生在 20s 启动窗口内"就判异常退出，导致**用户在启动后 20 秒内
     * 点停止**时会误弹崩溃报告（报告里还会带上启动期间遗留的 JNA 报错日志，
     * 让人误以为是停止操作把服务端搞崩了）。
     */
    @Volatile
    var lastUserStopRequestAtMs: Long = 0L
        private set

    /** 标记"用户主动请求停止"，供崩溃判定区分「主动停」与「真崩溃」。 */
    fun markUserStopRequested() {
        lastUserStopRequestAtMs = System.currentTimeMillis()
        // 用户明确要停：立刻收起「启动在途」的保护，
        // 否则看门狗会因为保护期而迟迟不敢把状态切成已停止。
        clearStartInFlight()
    }

    /** 新一次启动时清掉标记，否则本轮真实崩溃会被误判成正常停止而漏报。 */
    fun clearUserStopRequest() {
        lastUserStopRequestAtMs = 0L
    }

    /**
     * 启动代际计数：每次「用户发起的启动」递增。
     *
     * ## 解决什么问题
     * `McServerController.start()` 的准备阶段可能长达数分钟（依赖安装、自动修复、
     * 下载核心）。这期间用户点「停止」时进程根本还不存在，`stopMcGraceful()` 只能
     * 打上停止标记就返回 true（UI 显示「已停止」）。但准备阶段并不会因此中断，
     * 它最终仍会走到 [launchMc] 并把服务端拉起来——于是「点了停止，服务器却启动了」，
     * 而且 [clearUserStopRequest] 还会顺手抹掉停止标记，连崩溃判定都失去依据。
     *
     * 现在的规则：
     *  - [beginStartRequest] 在**用户发起点**调用，返回本次启动的代际号；
     *  - [isStartCancelled] 在真正 spawn 进程之前调用，若期间用户请求过停止
     *    （或又发起了新的一次启动），本次启动即被放弃，不做任何启动动作。
     */
    private val startGeneration = AtomicLong(0L)

    /**
     * 「启动在途」窗口起点（毫秒时间戳，0 表示没有启动在进行）。
     *
     * 为什么需要它：`McServerController.start()` 的准备阶段可能长达数分钟
     * （装依赖、修 rootfs、下载核心、切 Java），这期间**进程还没 spawn**，
     * [isMcRunning] 必然返回 false。前台服务的看门狗只会看 `/proc`，
     * 于是它按「进程不在 ⇒ 已停止」把 isRunning 改回 false ——
     * UI 上就出现「点启动后闪一下已停止，过一会儿又变回启动中」。
     *
     * 现在由 [markStartInFlight] / [clearStartInFlight] 圈出这段窗口，
     * 期间所有「进程不在就判停止」的逻辑都必须让位（见 McForegroundService 的看门狗）。
     */
    @Volatile
    private var startInFlightAtMs = 0L

    /**
     * 撤掉在途标记后的缓冲期终点。
     *
     * 进程刚 spawn 的几百毫秒里，[mcProcess] 可能还没登记完（另一条线程正在锁内 track），
     * 此刻探一次就是「不在」；给一小段缓冲期，避免这次误判把状态又打回已停止。
     */
    @Volatile
    private var startupGraceUntilMs = 0L

    /** 在途窗口的兜底上限：超过这么久还没 spawn，就不再拦着看门狗（多半是真卡死了）。 */
    private val START_IN_FLIGHT_MAX_MS = 15 * 60_000L

    /** 撤标记后的缓冲期。 */
    private val STARTUP_GRACE_MS = 6_000L

    /** 标记「一次启动正在进行中」；[McServerController.start] 进入准备阶段时调用。 */
    fun markStartInFlight() {
        startInFlightAtMs = System.currentTimeMillis()
        startupGraceUntilMs = 0L
    }

    /** 撤掉在途标记，同时开一小段缓冲期（见 [startupGraceUntilMs]）。 */
    fun clearStartInFlight() {
        if (startInFlightAtMs == 0L) return
        startInFlightAtMs = 0L
        startupGraceUntilMs = System.currentTimeMillis() + STARTUP_GRACE_MS
    }

    /**
     * 是否处在「启动尚未落地」的阶段：在途窗口内，或刚 spawn 完的缓冲期内。
     *
     * 处于该阶段时，**不能**因为「进程不在」就把服务器状态改成已停止。
     */
    fun isStartupPending(): Boolean {
        val startedAt = startInFlightAtMs
        if (startedAt != 0L && System.currentTimeMillis() - startedAt < START_IN_FLIGHT_MAX_MS) {
            return true
        }
        return System.currentTimeMillis() < startupGraceUntilMs
    }

    /** 用户发起的启动请求：递增代际并返回本次启动的代际号。 */
    fun beginStartRequest(): Long {
        // 新一次启动同时清掉停止标记：本轮之后真实崩溃必须能被判成异常退出。
        clearUserStopRequest()
        return startGeneration.incrementAndGet()
    }

    /**
     * 本次启动是否已被取消（准备阶段期间用户点了停止，或有更新的一次启动接管）。
     *
     * @param startedAtGeneration [beginStartRequest] 返回的代际号
     */
    fun isStartCancelled(startedAtGeneration: Long): Boolean =
        startGeneration.get() != startedAtGeneration || lastUserStopRequestAtMs != 0L

    /**
     * 停止 MC（兼容旧调用方）：优雅停止，最多等 5 秒，超时则强制 destroy。
     *
     * 备份 / 前台服务 / 计划任务等**无人值守**的路径继续用它 —— 那些场景里没人能
     * 再点一次按钮，必须自己兜底。用户手动点「停止」走的是 [stopMcGraceful]，
     * 强杀改由显式的「强制停止」按钮触发（见 [forceStopMc]）。
     */
    suspend fun stopMc(): Boolean =
        if (stopMcGraceful(STOP_GRACE_FALLBACK_MS)) true else forceStopMc()

    /**
     * 优雅停止：只向 stdin 发 `stop`，轮询等进程自己退出，**不做任何强杀**。
     *
     * 之所以把它和 [stopMc] 拆开：服务端收到 `stop` 后要先把世界落盘再退出，
     * 大世界实测可能要十几秒以上。旧行为是等 5 秒就 `destroyForcibly()`，
     * 世界没落完就被 SIGKILL —— 这正是「停止后丢存档」投诉的来源。
     * 现在改成：等多久由 [waitMs] 决定，超时也只是**如实返回失败**，
     * 由调用方（UI）告诉用户「还停不下来，可以点强制停止」，把是否承受数据风险
     * 的选择权交回给用户。
     *
     * @return true 表示进程确实已退出；false 表示超时仍未退出（进程仍在登记中，
     *         [forceStopMc] 仍能停掉它）。
     */
    suspend fun stopMcGraceful(waitMs: Long = STOP_GRACE_DEFAULT_MS): Boolean = withContext(Dispatchers.IO) {
        // 只要走到这里就一定是"主动停止"，先把标记打上，
        // 再发停止命令 —— 否则进程可能在标记写入前就退出了。
        markUserStopRequested()
        val proc = mcProcess ?: return@withContext true
        val serverDir = mcServerDir
        if (!proc.isAlive) {
            // The shell/PRoot wrapper may have exited while its Java child survived.
            // 只在"我们仍是当前登记进程"时才清孤儿——否则说明期间已有新进程接管。
            if (clearMcProcessIfCurrent(proc)) killOrphanMcProcess(serverDir)
            return@withContext true
        }
        try {
            mcStdin?.write("stop\n".toByteArray())
            mcStdin?.flush()
        } catch (e: Exception) {
            Log.w(TAG, "stopMcGraceful: stdin write failed: ${e.message}")
        }
        // 轮询等待进程退出。这里刻意不设强杀兜底 —— 见方法注释。
        val deadline = System.currentTimeMillis() + waitMs
        while (proc.isAlive && System.currentTimeMillis() < deadline) {
            delay(100)
        }
        if (proc.isAlive) {
            Log.w(TAG, "stopMcGraceful: 进程在 ${waitMs}ms 内未退出，保持登记等待强制停止")
            emitLog("[stopMc] 服务端仍在关停（已等待 ${waitMs / 1000}s），可点「强制停止」立即结束")
            return@withContext false
        }
        // PRoot can leave its Java child alive after its outer process exits.
        // Clear it before returning so a subsequent start never doubles servers.
        //
        // 但必须先确认「当前登记的仍然是我们要停的那个进程」再清孤儿：
        // 用户在这段等待里点了「启动」的话，新进程的 cmdline 同样包含 serverDir，
        // 无条件 killOrphanMcProcess(serverDir) 会把刚起来的服务端直接杀掉——
        // 表现为「启动秒退、没有任何日志」，还会被上层误判成一次崩溃。
        if (clearMcProcessIfCurrent(proc)) {
            killOrphanMcProcess(serverDir)
        } else {
            Log.i(TAG, "stopMcGraceful: 停机期间已有新进程接管，跳过孤儿清理")
        }
        true
    }

    /**
     * 强制停止：立刻 `destroyForcibly()` 并清掉残留子进程，无任何等待门槛。
     *
     * 由用户显式确认后触发（UI 上必须先过一遍警告弹窗）。世界数据可能停在
     * 未落盘的状态 —— 这是用户已知并接受的风险，因此这里不做任何"温和"处理，
     * 也不加 5 秒等待，避免「点了强制停止还要再等」的二次困惑。
     */
    suspend fun forceStopMc(): Boolean = withContext(Dispatchers.IO) {
        markUserStopRequested()
        val proc = mcProcess
        val serverDir = mcServerDir
        if (proc != null && proc.isAlive) {
            Log.w(TAG, "forceStopMc: destroyForcibly")
            emitLog("[stopMc] 执行强制停止")
            runCatching { proc.destroyForcibly() }
            withTimeoutOrNull(STOP_FORCE_WAIT_MS) { while (proc.isAlive) delay(50) }
        }
        // 无论登记的是不是这个进程，都按目录清一遍孤儿：
        // 强制停止的语义就是「我现在就要它消失」，PRoot 残留的 Java 子进程同样要清。
        if (proc == null || clearMcProcessIfCurrent(proc)) {
            killOrphanMcProcess(serverDir)
        } else {
            Log.i(TAG, "forceStopMc: 停机期间已有新进程接管，跳过孤儿清理")
        }
        true
    }

    private fun trackMcProcess(process: Process, serverDir: File) {
        synchronized(mcProcessLock) {
            mcProcess = process
            mcPid = diagnostics.resolveProcessRootPid(process)
            mcServerPid = null
            mcServerDir = serverDir
            mcStdin = process.outputStream
        }
    }

    /** A late watcher from an older start must not clear a newer server process. */
    private fun clearMcProcessIfCurrent(process: Process): Boolean = synchronized(mcProcessLock) {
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

    /** 检查 MC 进程是否存活 */
    /** 有 MC 进程在跑（不限是哪个实例）。 */
    fun isMcRunning(): Boolean = synchronized(mcProcessLock) {
        mcProcess?.isAlive ?: false
    }

    /**
     * 复用当前存活的进程，但只允许**同一个服务器目录**。
     *
     * 旧实现是 `mcProcess?.let { if (it.isAlive) return it }`：切到 B 再点启动时，
     * 直接把 A 的 Process 返回给调用方 —— B 从未 spawn（日志文件没准备、onExit
     * 没注册），调用方却已经把状态标成「B 运行中」，用户点停止停掉的是 A。
     * [isMcRunningIn] 的存在说明这套语义本就要区分实例。
     *
     * @return 可复用的进程；null 表示需要新起一个
     * @throws IllegalStateException 另一个实例正在运行
     */
    private fun reuseLiveMcProcess(dirName: String): Process? = synchronized(mcProcessLock) {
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

    /**
     * 指定服务器目录的服务端是否正在运行。
     *
     * [isMcRunning] 是**全局**判断：跑的是 A 实例时，对 B 实例的配置文件做「运行中禁止写入」
     * 会把无辜的 B 一起拦掉（PNX 切换世界就是这样必然失败的），而且报错文案还会把用户
     * 引导去查存储权限。这里给出按实例判定的版本。
     */
    fun isMcRunningIn(dirName: String): Boolean = synchronized(mcProcessLock) {
        if (mcProcess?.isAlive != true) return@synchronized false
        mcServerDir?.absolutePath?.let { serverDirFor(dirName).absolutePath == it } ?: false
    }

    /**
     * 读取 MC 进程当前真实内存占用（RSS，单位 MB）。
     * Android 的 java.lang.Process 无公开 pid()，改为遍历 /proc 查找
     * Java 子进程，读取其 stat 中 rss 字段（剥离 comm 后 0-based 索引 21）。
     * 常规权限即可读取（app 自有子进程），兼容性好。
     * @return MB 值；服务进程未创建或读取失败时返回 0
     */
    fun mcProcessMemoryMb(): Long = diagnostics.mcProcessMemoryMb()

    fun mcProcessCpuPercent(): Int? = diagnostics.mcProcessCpuPercent()

    fun deviceCpuPercent(): Int? = diagnostics.deviceCpuPercent()

    /**
     * 探测 java 可执行文件路径。
     * 优先级：java-25 > java-21 > java-17，覆盖各 MC 版本需求。
     * 1. $PREFIX/bin/java（dpkg post-install 正常情况下存在）
     * 2. $PREFIX/lib/jvm/java-{25,21,17}-openjdk/bin/java
     * 3. $PREFIX/data/data/com.termux/files/usr/lib/jvm/java-{25,21,17}-openjdk/bin/java
     *    （dpkg-deb -x 解压 deb 包时，由于 compat 符号链接被覆盖，文件落在了此路径）
     * 4. 通过 find 命令查找
     * 找不到时返回 "java"，让 shell 报错（便于诊断）
     */
    /**
     * 解析某个运行环境的 `java` 可执行文件路径。
     *
     * [JavaVendor.Fcl] 与 Termux 来源的落点完全不同，必须分开解析（见 [JavaVendor]）：
     * FCL 那套是外部 JRE，只有 `filesDir/jvm-fcl/java-XX/bin/java` 一个位置，
     * 不存在 compat / 多候选路径这种事。`java.home` 由 JLI 从自身路径反推，
     * 所以「找对了 bin/java」就等于「JAVA_HOME 也对」，不需要额外传参。
     */
    private fun resolveJavaPath(
        prefix: String,
        version: JavaVersion? = null,
        vendor: JavaVendor = JavaVendor.Termux
    ): String? {
        val resolved = paths.resolveJavaPath(version, vendor)
        if (resolved == null && vendor == JavaVendor.Termux) {
            emitLog("[startMc] 错误: 未找到 ${version?.displayName ?: "OpenJDK"} 安装目录")
        }
        return resolved
    }

    /**
     * 创建 world 目录快照（zip 打包）。
     * 快照保存到 /home/snapshots/world_yyyyMMdd_HHmmss.zip
     * 创建后按 [maxSnapshots] 清理最旧的快照（0 表示不清理）。
     * 返回快照文件路径，失败返回 null。
     */
    fun createSnapshot(maxSnapshots: Int = 0, dirName: String = "default"): String? =
        paths.createSnapshot(maxSnapshots, dirName)

    companion object {
        private const val TAG = "TermuxRuntime"

        /**
         * 启动命令开头的 pid 探针前缀：`echo MINEXA_PID=$$`。
         *
         * `exec` 会原地替换 shell，所以 shell 的 `$$` 就是最终 java 进程的 pid。
         * stdout 读到这一行时只回填 pid、不上屏（见 startMcImpl 的读循环）。
         */
        private const val MC_PID_PROBE_PREFIX = "MINEXA_PID="

        /**
         * 宿主服务端目录在 PRoot 来宾里的挂载点。
         *
         * 整个方案的关键约定：`--bind=<宿主 serverDir>:/srv/mineserve`
         * 让服务端目录**原地**进入容器，因此世界、插件、配置、备份、日志
         * 都还在原本的宿主路径上，Worlds / BackupManager / PluginManager /
         * 文件管理 / FTP / MCP 全部无需改动。
         *
         * 提为常量是因为它被启动、installer、孤儿清理三处共用；
         * 任何一处写成别的字面量都会造成「孤儿进程匹配不到」这类静默问题。
         */
        const val GUEST_SERVER_DIR = "/srv/mineserve"

        /**
         * 按偏移增量读日志时最多回看的字节数。
         *
         * 「清除」之后可能隔很久才回到终端页，这段时间的增量可能有几十 MB，
         * 而界面只要最后几百行。窗口之外的内容读进来也会被 takeLast 丢掉，
         * 白白占一次 IO 与内存。
         */
        private const val LOG_TAIL_WINDOW_BYTES = 256L * 1024L

        /**
         * 用户手动点「停止」后等待服务端自行退出的时长。
         *
         * 取 3 分钟：远大于大世界落盘所需的十几秒，又不会让「停止中」无限转下去。
         * 超时不会强杀，而是把「要不要强制停止」交给用户（见 [stopMcGraceful]）。
         */
        private const val STOP_GRACE_DEFAULT_MS = 180_000L

        /** 无人值守路径（备份 / 前台服务）的兜底等待时长：超时就强杀，见 [stopMc]。 */
        private const val STOP_GRACE_FALLBACK_MS = 5_000L

        /** 强制停止后等待进程真的消失的时间；等不到也照常返回。 */
        private const val STOP_FORCE_WAIT_MS = 3_000L
    }
}
