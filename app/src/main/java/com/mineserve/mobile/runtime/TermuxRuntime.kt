package com.mineserve.mobile.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import android.system.Os
import android.system.OsConstants
import com.mineserve.mobile.data.InstallStep
import com.mineserve.mobile.data.MultiSourceDownload
import com.mineserve.mobile.data.UbuntuImageSources
import com.mineserve.mobile.data.JavaRuntime
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.JvmFlavor
import com.mineserve.mobile.data.PhpVersion
import com.mineserve.mobile.data.AptMirror
import com.mineserve.mobile.data.DownloadMirror
import com.mineserve.mobile.data.LegacyJava8Distro
import com.mineserve.mobile.data.BdsContainerProfile
import com.mineserve.mobile.data.BdsContainerDistro
import com.mineserve.mobile.data.ProotDistro
import com.mineserve.mobile.data.ProotContainerProfile
import com.mineserve.mobile.data.isProotGuestRuntime
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.ServerStorage
import com.mineserve.mobile.data.StepState
import com.mineserve.mobile.data.StepStatus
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
import java.io.BufferedInputStream
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream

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

    /** 当前生效的 APT 镜像源（与配置同步，不依赖 Termux sources.list 是否存在）。 */
    @Volatile
    private var preferredAptMirror: AptMirror = AptMirror.Tuna

    private val executor = CommandExecutor(installer) { paths.bundledLibDir }
    private val logger = RuntimeSessionLogger(paths, executor)
    private val launchCommandBuilder = JvmLaunchCommandBuilder(paths, logger)
    private val mcProcessLock = Any()
    private val trustStoreManager = TrustStoreManager(
        paths = paths,
        logger = logger,
        preferredAptMirrorProvider = { preferredAptMirror },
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

    private fun bundledExec(name: String): File? = paths.bundledExec(name)
    private fun nativeProotBinary(): File? = paths.nativeProotBinary()
    private fun nativeProotLoader(): File? = paths.nativeProotLoader()
    private fun nativePhpLoader(): File? = paths.nativePhpLoader()
    private fun nativeShellBinary(): File? = paths.nativeShellBinary()

    fun hasNativeShell(): Boolean = paths.hasNativeShell()

    suspend fun installAptPackagesNative(
        packages: List<String>,
        onLog: (String) -> Unit = {}
    ): TermuxAptClient.InstallResult {
        val res = TermuxAptClient.installPackages(
            rootPackages = packages,
            targetDir = nativeRuntimeDir,
            cacheDir = appContext.cacheDir,
            preferredMirror = preferredAptMirror,
            includeTur = packages.any { it.contains("11") },
            excludedDeps = emptySet(),
            onLog = {
                emitLog(it)
                onLog(it)
            }
        )
        runCatching { ensureShellRcFile() }
        return res
    }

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
    private val legacyJava8Profile: ProotContainerProfile =
        ProotContainerProfile(LegacyJava8Distro, JavaVersion.Java8)

    /**
     * 启动时用的当前发行版选择。
     *
     * 由 [McApplication] / ViewModel 在启动服务端前写入，与 `McConfig.prootDistro`
     * 保持同步。之所以做成运行时的可变状态而不是每处都传参：
     * [startMc] 的签名已被多处调用（MCP、桌面组件、定时任务、自动重启），
     * 再加一个参数会让这些调用点全部改一遍，而它们本来就该跟随当前配置。
     */
    @Volatile
    var selectedProotDistro: ProotDistro = ProotDistro.Default

    /**
     * 当前选用的 Java 来源。
     *
     * 与 [selectedProotDistro] 一样，是「当前配置」在运行时的投影，
     * 供那些拿不到 `McConfig` 的路径（Forge 启动参数拼接、installer 分派）
     * 判断该走来宾还是宿主链路。
     */
    @Volatile
    var selectedProotVendor: JavaVendor = JavaVendor.Termux

    /**
     * 解析「本次启动要用的容器画像」。
     *
     * 用户选的发行版**不提供**所选 Java 版本时（例如发行版 focal、版本 Java 21），
     * 直接抛出带解释的错误，而不是静默回退到另一个发行版 ——
     * 静默回退会让「用户选的」和「实际跑的」变成两个东西，
     * 而用户完全无从察觉，正是最难排查的那类问题。
     */
    private fun awaitProotProfile(version: JavaVersion): ProotContainerProfile {
        val distro = selectedProotDistro
        return distro.profileFor(version) ?: run {
            val err = "${distro.displayName} 不提供 ${version.displayName}，" +
                "可选：${distro.availableJavaVersions.joinToString { it.displayName }}。" +
                "请在「依赖与环境管理」里改选发行版或 Java 版本。"
            emitLog("[startMc] $err")
            throw RuntimeException(err)
        }
    }

    /**
     * 从 (来源, 版本) 解析出容器画像，供 installer / 命令执行等**不经过 startMc** 的路径使用。
     *
     * 与 [awaitProotProfile] 的区别：本方法显式接收来源，因此
     * 「Termux + Java 8」这条历史组合会稳定解析到 focal，
     * 而不会受当前 [selectedProotDistro] 影响（用户切发行版不该改变 Java 8 的行为）。
     */
    fun resolveProotProfile(vendor: JavaVendor, version: JavaVersion): ProotContainerProfile =
        if (vendor == JavaVendor.Proot) awaitProotProfile(version) else legacyJava8Profile

    /** 某个容器画像的 rootfs 是否已经解压出可用的 shell。 */
    private fun containerRootfsReady(profile: ProotContainerProfile): Boolean =
        hasUsableUbuntuShell(profile.rootfsDir(installer.rootDir))

    /** 该画像的 rootfs 根目录。 */
    private fun containerRootfs(profile: ProotContainerProfile): File =
        profile.rootfsDir(installer.rootDir)

    /**
     * 指定容器画像里的 Java 是否**装好且可用**。
     *
     * 判定三件事同时成立：就绪标记存在、来宾 `java` 可执行、`libjvm.so` 存在。
     * 只看标记是不够的——rootfs 可能被清理、apt 事务可能中断在半途，
     * 而标记还在，于是界面显示「已安装」，点启动才发现根本找不到 java。
     *
     * 两个候选路径是必要的：Java 8 的 Ubuntu 包用的是老 layout（JRE 在 `jre/` 下），
     * 11 及以上是新 layout。少写一条就会让其中一半版本被误判成未安装。
     */
    fun isContainerJavaReady(profile: ProotContainerProfile): Boolean {
        val prefix = installer.rootDir
        val rootfs = containerRootfs(profile)
        if (!rootfs.isDirectory) return false
        // 版本级标记优先；发行版级标记是兼容老安装的兜底（老版本 APK 只写它）。
        // 两者都要求容器内实测 java / libjvm 存在，所以兜底不会把「装了别的版本」
        // 误判成「这个版本已就绪」—— 同一 rootfs 装多个 JDK 是靠文件判定区分的。
        if (!profile.versionMarker(prefix).isFile && !profile.readyMarker(prefix).isFile) return false
        val hasJava = profile.guestJavaBinaryCandidates
            .map { File(rootfs, it.removePrefix("/")) }
            .any { it.isFile }
        val hasJvmLibrary = profile.guestJvmLibraryCandidates
            .map { File(rootfs, it.removePrefix("/")) }
            .any { it.isFile }
        return hasJava && hasJvmLibrary
    }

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
    fun ensureJavaReady(): String? {
        val prefix = installer.rootDir.absolutePath
        val binJava = File(prefix, "bin/java")

        // 1. 检查是否已存在 wrapper 脚本
        if (binJava.exists() && binJava.canExecute()) {
            val isWrapper = try {
                FileInputStream(binJava).use { fis ->
                    val header = ByteArray(14)
                    val read = fis.read(header)
                    read >= 14 && String(header, Charsets.US_ASCII).startsWith("#!/system/bin/sh")
                }
            } catch (e: Exception) { false }
            if (isWrapper) {
                return binJava.absolutePath
            }
            // 旧版本 cp 复制的二进制，需替换为 wrapper 脚本
            Log.i(TAG, "ensureJavaReady: $prefix/bin/java is old binary, replacing with wrapper")
            binJava.delete()
        }

        // 2. 创建 wrapper 脚本
        fixJavaSymlinks()

        // 3. 修复后再次检查
        if (binJava.exists() && binJava.canExecute()) {
            return binJava.absolutePath
        }

        // 4. 探测实际路径
        val resolved = resolveJavaPath(prefix)
        return if (resolved != "java") resolved else null
    }

    /**
     * 指定来源下某版本是否已装好。
     *
     * 两套 JDK 的落点完全不同：Termux 侧在 `$PREFIX/lib/jvm/`（Java 8 还额外分到
     * proot 来宾根文件系统），FCL 侧在 `filesDir/jvm-fcl/`。判定「装没装」也必须
     * 按来源分开查，否则会出现「Termux 装了 Java 17 于是 FCL 的 Java 17 也显示已安装」
     * 这种一眼看不出问题、点下去才报错的错位。
     */
    fun isJavaInstalled(
        version: JavaVersion,
        vendor: JavaVendor = JavaVendor.Termux
    ): Boolean = when (vendor) {
        JavaVendor.Fcl -> fclJre.isInstalled(version)
        JavaVendor.Termux -> if (version == JavaVersion.Java8) {
            // 历史遗留：Termux 来源的 Java 8 一直跑在 focal 容器里。
            java8UbuntuReady()
        } else {
            javaCandidates(version).any { dirPath ->
                val jvmDir = File(dirPath)
                FclLaunchSpecBuilder.findLibJli(jvmDir) != null ||
                    (File(jvmDir, "bin/java").isFile && File(jvmDir, "lib/libjava.so").isFile)
            }
        }
        // Proot 来源：**只要某个发行版里装好了这个版本**就算已安装。
        //
        // 这里刻意不接收 distro 参数：本方法回答的是「这个 (来源, 版本) 装没装」，
        // 而界面上的分组列表也按 (来源, 版本) 展示 —— 同一个 Java 17 装在
        // focal 还是 jammy 里，对用户而言都是「PRoot 的 Java 17 已装」。
        // 「当前选中的发行版里是否装了这个版本」是另一个问题，
        // 由 [isJavaReadyForDistro] 回答，启动校验走那条。
        JavaVendor.Proot -> ProotDistro.entries.any { distro ->
            distro.profileFor(version)?.let { isContainerJavaReady(it) } == true
        }
    }

    /**
     * 所选发行版里这个 Java 版本是否真的可用。
     *
     * 与 [isJavaInstalled] 的区别很关键：用户可能把 Java 17 装在 focal 里，
     * 却把当前发行版选成了 jammy —— 此时「已安装」为真，但**这次启动会失败**。
     * 启动前的校验必须用本方法，否则会出现「界面显示已安装，点启动报找不到 java」。
     *
     * @return 组合非法（该发行版不提供此版本）或未安装时为 false
     */
    fun isJavaReadyForDistro(version: JavaVersion, distro: ProotDistro): Boolean =
        distro.profileFor(version)?.let { isContainerJavaReady(it) } ?: false

    fun installedJavaVersions(): Set<JavaVersion> =
        JavaVersion.values().filter { isJavaInstalled(it, JavaVendor.Termux) }.toSet()

    /** 已安装的运行环境（来源 + 版本），供「依赖与环境管理」两处分组列表共用。 */
    fun installedJavaRuntimes(): Set<JavaRuntime> =
        JavaRuntime.all.filter { isJavaInstalled(it.version, it.vendor) }.toSet()

    /**
     * 删除指定运行环境的文件。
     *
     * 各来源的落点完全不同，且**只删自己那一份**，不碰其他来源：
     * - FCL：`filesDir/jvm-fcl/` 下的一棵子树
     * - Proot：进容器 `apt purge` 掉**该版本**的 JDK，保留 rootfs 与其他版本
     * - Termux Java 8：历史遗留的 focal 容器（与 Proot.Focal 是同一份文件）
     * - Termux 其他版本：`$PREFIX/lib/jvm/<dir>`
     *
     * 返回是否有文件被删除。
     *
     * ## 为什么是 suspend
     *
     * PRoot 来源的删除要进容器跑 apt（秒级到十秒级），必须挂起执行。
     * 其余来源都是本地文件操作，走同一条挂起签名即可 ——
     * 为它们在调用侧分叉出两条路径，只会让「忘了加 running 守卫」这类漏洞更容易出现。
     */
    suspend fun deleteJava(version: JavaVersion, vendor: JavaVendor = JavaVendor.Termux): Boolean {
        if (isMcRunning()) return false
        if (vendor == JavaVendor.Fcl) return fclJre.delete(version)

        // Proot 来源：**按版本**卸载，而不是删掉整个 rootfs。
        //
        // 一个 rootfs 里可以装多个 JDK（focal 有 8/11/17）。早先这里直接删 rootfs，
        // 用户在界面上只点了「卸载 Java 17」，实际却把 Java 8 和 11 一起清掉了 ——
        // 那是「删容器」的语义，不是「卸载这个运行环境」。现在改为 apt purge
        // 单个包，容器与其余版本都保留。
        if (vendor == JavaVendor.Proot) {
            val profile = awaitProotProfile(version)
            val ok = uninstallProotJava(profile)
            // 只有容器内确认卸载干净了，才重新评估「这个发行版还剩哪些版本」。
            // 若这是最后一个版本，rootfs 已无 JDK，标记留给用户主动删容器时清。
            return ok
        }

        // Termux 来源的 Java 8 与 Proot 来源的 focal 是**同一个** focal 容器，
        // 因此删除逻辑也复用同一个 helper，只是入口来源不同。
        // 单独写一份「删 rootfs + 删标记」很容易漏掉其中一项，
        // 留下「标记还在但 rootfs 没了」这种自相矛盾的状态。
        if (version == JavaVersion.Java8) {
            val removed = deleteProotContainer(ProotDistro.Focal)
            if (removed && installedJavaVersions().isEmpty()) {
                File(installer.rootDir, "bin/java").delete()
            }
            return removed
        }

        val roots: List<File> = javaCandidates(version).map(::File)
        var deleted = false
        roots.forEach { root ->
            if (root.exists()) deleted = root.deleteRecursively() || deleted
        }
        // 被删版本的 bin/java 包装器可能悬空：若无任何已安装版本则移除包装器
        if (deleted && installedJavaVersions().isEmpty()) {
            File(installer.rootDir, "bin/java").delete()
        }
        return deleted
    }

    /**
     * 在 **PRoot 来宾容器内** 用 apt 卸载**单个** JDK，保留 rootfs 与其他 Java 版本。
     *
     * （注：此路径经 `proot` 在 Ubuntu 容器内执行，不受宿主 W^X 与无 apt 改造影响，
     * 仅用于容器链路；宿主侧 Termux JDK 安装/卸载走纯 Kotlin `TermuxAptClient`。）
     *
     * ## 为什么需要它
     *
     * 一个发行版 rootfs 可以装多个 JDK（focal 支持 8/11/17）。早先「删除 Java 17」
     * 的实现是直接把整个 rootfs 删掉 —— 用户的 Java 8、11 会**一起消失**，
     * 而界面上他只点了 Java 17 那一个。现在改为进容器 apt remove，
     * 只清掉目标版本。
     *
     * ## 用 `apt-get purge` 而不是 `autoremove`
     *
     * `purge` 会连配置文件一起删；`autoremove` 则会连带清掉「不再被依赖」的包，
     * 在多版本共存时可能把别的 JDK 依赖的 `ca-certificates`、`fontconfig` 之类
     * 一并拔掉，导致剩余版本在下次启动时才出问题。因此只 purge 目标包本身，
     * 不做 autoremove。
     *
     * ## 为什么要 `-f install` 与 `dpkg --configure -a`
     *
     * 容器内的 apt 事务可能因为网络中断而停在半途（装机时常见）。
     * 直接 purge 会在 dpkg 锁或未配置包上失败，先跑一遍恢复能让卸载更稳。
     */
    private fun containerJavaUninstallCommand(profile: ProotContainerProfile): String {
        val pkg = profile.aptPackage
        val packages = profile.relatedAptPackages.joinToString(" ")
        // 校验用的候选路径必须非空。空列表会展开成 `if ; then`（空命令恒真），
        // 于是「卸载后仍检测到 java」的判定会永远成立、每次卸载都报失败。
        // 候选来自 ProotContainerProfile 的常量列表，正常不会为空；这里拦一道，
        // 让将来改动该列表的人立刻看到原因，而不是面对一个诡异的必失败。
        val binaryChecks = profile.guestJavaBinaryCandidates
            .joinToString(" || ") { "test -x $it" }
        check(binaryChecks.isNotBlank()) {
            "guestJavaBinaryCandidates 为空，卸载校验会退化成恒真；请检查 ProotContainerProfile"
        }
        return """
        echo "[proot] 正在恢复容器内未完成的软件包事务..."
        if ! dpkg --configure -a || ! apt-get -o DPkg::Lock::Timeout=60 -f install -y; then
          echo "[proot] dpkg 恢复失败，未继续卸载；请稍后重试"
          exit 1
        fi
        echo "[proot] 正在卸载 $packages"
        # 必须连 headless / jre-headless 一起 purge：只清 meta 包时它们仍是
        # installed，且与 JDK 共享同一个 /usr/lib/jvm 目录 —— 接着 rm 这个目录
        # 就会留下「dpkg 说装了、磁盘上没文件」的残状态，之后再装永远报「已是最新」。
        # 刻意不做 autoremove：多版本共存时它可能拔掉其他 JDK 仍需要的公共依赖。
        apt-get -o DPkg::Lock::Timeout=60 purge -y $packages || exit 1
        # purge 之后才清目录：apt 不跟踪的残留（手动塞进去的东西）顺手带走。
        rm -rf '${profile.javaHomeInGuest}'
        # 校验：所有已知 layout 下都不能再有可执行的 java，否则这次卸载算失败
        # （Java 8 的包把 JRE 放在 jre/bin/java，只查新 layout 会漏判）
        if $binaryChecks; then
          echo "[proot] $pkg 卸载后仍检测到 java，卸载未生效"
          exit 1
        fi
        exit 0
        """.trimIndent()
    }

    /**
     * 卸载容器内的单个 JDK（保留 rootfs 与其他 Java 版本）。
     *
     * @return 卸载是否成功（`true` 也包含「本来就没装」的情况）
     */
    suspend fun uninstallProotJava(profile: ProotContainerProfile): Boolean = withContext(Dispatchers.IO) {
        if (isMcRunning()) {
            emitLog("[proot] 服务端正在运行，无法卸载 ${profile.displayName}")
            return@withContext false
        }
        if (!isContainerJavaReady(profile)) {
            // 本来就没装：视为已达成目标，不必进容器跑一次 apt。
            emitLog("[proot] ${profile.displayName} 未安装，无需卸载")
            return@withContext true
        }
        if (!prepareUbuntuRuntime(profile)) {
            emitLog("[proot] ${profile.displayName} 容器无法启动，请先修复运行环境")
            return@withContext false
        }
        emitLog("[proot] 正在 ${profile.displayName} 内卸载 ${profile.aptPackage}")
        val code = runUbuntu(
            containerJavaUninstallCommand(profile),
            timeoutMs = 300_000,
            profile = profile
        )
        if (code != 0) {
            // 卸载失败时**不删除任何宿主文件**：容器内状态未知，
            // 贸然删标记会让用户看到「未安装」但磁盘上还留着一份完整 JDK。
            emitLog("[proot] ${profile.displayName} 卸载失败（exit=$code），容器状态未改动")
            return@withContext false
        }
        emitLog("[proot] ${profile.displayName} 已卸载")
        true
    }

    /**
     * 删除整个 PRoot 容器（不论里面装了哪些 Java 版本）。
     *
     * 与 [deleteJava] 的 Proot 分支是同一件事，但入口不同：容器页给出的是
     * 「删除这个容器」，而依赖页给的是「卸载这个运行环境」。两者都必须
     * 确认服务端没在跑 —— 正在用的 rootfs 被删掉，服务端会以奇怪的方式崩。
     *
     * @return 是否有文件被删除
     */
    fun deleteProotContainer(distro: ProotDistro): Boolean {
        if (isMcRunning()) return false
        val template = distro.availableJavaVersions.firstOrNull() ?: return false
        val profile = ProotContainerProfile(distro, template)
        var removed = false
        val rootfs = profile.rootfsDir(installer.rootDir)
        if (rootfs.exists()) removed = rootfs.deleteRecursively() || removed
        // 标记文件的存在与否不影响「删掉了没有」的语义，单独清掉即可。
        // 版本级标记也要清：容器没了，留着它们会让诊断页显示「标记存在但 rootfs 缺失」。
        profile.readyMarker(installer.rootDir).delete()
        distro.availableJavaVersions.forEach { v ->
            ProotContainerProfile(distro, v).versionMarker(installer.rootDir).delete()
        }
        // PRoot glue 文件（PROOT_TMP_DIR）也一并回收
        profile.prootTmpDir(installer.rootDir).deleteRecursively()
        // 该发行版的宿主 resolv.conf 与 rootfs 同生共死，否则会留下残骸
        profile.hostResolvConf(installer.rootDir).delete()
        return removed
    }

    /**
     * 容器 rootfs 占用的磁盘字节数（供「删除以回收空间」的提示使用）。
     *
     * ⚠️ 这是**重量级 IO**：`walkTopDown()` 要递归遍历整个 Ubuntu rootfs
     * （数万个文件），真机上足以造成明显掉帧。因此：
     * - 绝不能在 Composable 里直接调用（旧代码在 EnvManagerScreen 里这么做了，
     *   且 remember 的 key 含每次刷新都换新实例的 `installed`，
     *   结果进页面/切发行版都会重扫 rootfs → 卡顿）；
     * - 应通过 McViewModel 的异步入口在 IO 线程算完再回传。
     *
     * 保留本方法供后台线程与 MCP 工具同步调用。
     */
    fun prootContainerSizeBytes(distro: ProotDistro): Long {
        val template = distro.availableJavaVersions.firstOrNull() ?: return 0L
        val rootfs = ProotContainerProfile(distro, template).rootfsDir(installer.rootDir)
        if (!rootfs.isDirectory) return 0L
        return runCatching {
            rootfs.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }

    /**
     * 某个容器的分层状态，用于诊断页展示「到底卡在哪一层」。
     *
     * 容器链路有四层，每层都可能单独出问题，而用户看到的只有一句
     * 「已安装 / 未安装」。分层报告让「rootfs 没解压完」与
     * 「rootfs 好了但这个 Java 没装上」区分开 —— 前者要重新下载，
     * 后者只需重装一次 apt 包，代价差很多。
     */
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

    fun prootContainerState(distro: ProotDistro): ProotContainerState {
        val template = distro.availableJavaVersions.first()
        val profile = ProotContainerProfile(distro, template)
        val rootfs = profile.rootfsDir(installer.rootDir)
        return ProotContainerState(
            rootfsPresent = rootfs.isDirectory,
            shellUsable = hasUsableUbuntuShell(rootfs),
            readyMarkerPresent = profile.readyMarker(installer.rootDir).isFile,
            installedVersions = distro.availableJavaVersions.filter { isJavaReadyForDistro(it, distro) },
            sizeBytes = prootContainerSizeBytes(distro)
        )
    }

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
        phpBinaryFor(version).let { it.isFile && (nativePhpLoader() != null || it.canExecute()) }

    /** 已安装的 PHP 版本集合（两处 UI 共用同一探测来源） */
    fun installedPhpVersions(): Set<PhpVersion> =
        PhpVersion.entries.filter { isPhpInstalled(it) }.toSet()

    /**
     * 下载并解压指定版本的 PHP 运行环境。
     *
     * 依次尝试多个 GitHub 镜像；成功后 chmod 755 并校验可执行位。
     * 返回是否安装成功，失败原因通过 [onLog] 输出。
     */
    fun installPhp(version: PhpVersion = PhpVersion.Default, onLog: (String) -> Unit = {}): Boolean {
        val target = phpBinaryFor(version)
        if (isPhpInstalled(version)) return true
        val runtimeDir = phpRuntimeDirFor(version).apply { mkdirs() }
        onLog("[php] 正在下载 ${version.displayName} 运行环境（Android 原生构建，约 10MB）...")
        val tarball = File(installer.rootDir, "tmp/php-${version.releaseTag}.tar.gz").apply { parentFile?.mkdirs() }
        val url = "https://github.com/ItzxDwi/AndroidPHP/releases/download/${version.releaseTag}/${version.tarballAsset}"
        // 只保留实测可用的反代（旧 mirror.ghproxy.com / github.moeyy.xyz 已失效，移除）；
        // 最后一项空串即 GitHub 直连兜底。
        val mirrors = listOf(
            "https://ghfast.top/",
            "https://gh-proxy.com/",
            "https://cdn.gh-proxy.com/",
            "https://ghproxy.net/",
            ""
        ).map { it + url }
        // 期望摘要：上游用的是**滚动 tag**（`pm5-latest`），写死哈希会在上游发新版时直接失效、
        // 把正常更新误判成篡改。所以从 GitHub API 现取该 asset 的官方 digest——
        // api.github.com 与下面的镜像站是**不同主机**，镜像伪造不了它。
        val expectedSha = RemoteArtifact.githubAssetSha256(
            "ItzxDwi", "AndroidPHP", version.releaseTag, version.tarballAsset
        )
        if (expectedSha == null) {
            onLog("[php] 提示：拿不到官方校验值，本次只接受 GitHub 直连来源")
        }
        var downloaded = false
        for (mirror in mirrors) {
            if (!downloadFile(mirror, tarball)) {
                onLog("[php] 镜像下载失败，尝试下一个源...")
                continue
            }
            // 这几个来源全是第三方反代，对内容不作任何承诺。
            // 下载到的 tarball 会被直接解压、chmod 755、随后当作 PHP 解释器执行，
            // 所以"够大就放行"是绝对不能接受的判据。
            if (tarball.length() < 1_000_000L) {
                onLog("[php] 来源内容过小，已丢弃")
                tarball.delete()
                continue
            }
            if (expectedSha != null) {
                if (!RemoteArtifact.matches(tarball, expectedSha)) {
                    onLog("[php] 校验失败（内容与官方不符），已丢弃该来源")
                    tarball.delete()
                    continue
                }
            } else {
                // 拿不到官方摘要时，第三方反代的内容确实对不上账。但同网络下 github.com 直连
                // 本来就可能不通（之前全部拒绝会让 PHP 在国内彻底装不上，报错还是误导性的
                // 「请检查网络后重试」）。折中：反代来源必须额外通过**结构校验**——
                // 它是 gzip、且包内确实含一个 php 可执行文件；只看大小是不够的。
                // 伪造 byte-for-byte 相同结构的成本远高于改包的收益。
                if (RemoteArtifact.isDirectGitHubSource(mirror)) {
                    downloaded = true
                    break
                }
                val problem = phpTarballProblem(tarball)
                if (problem != null) {
                    onLog("[php] 第三方来源内容不符合预期（$problem），已丢弃")
                    tarball.delete()
                    continue
                }
                onLog("[php] 无官方校验值可用，已按包结构校验放行第三方来源")
                downloaded = true
                break
            }
            downloaded = true
            break
        }
        if (!downloaded) {
            tarball.delete()
            onLog("[php] ${version.displayName} 运行环境下载失败，请检查网络后重试")
            return false
        }
        try {
            extractTarGz(tarball, runtimeDir)
        } catch (e: Exception) {
            tarball.delete()
            onLog("[php] 解压失败: ${e.message}")
            return false
        }
        tarball.delete()
        // targetSdk >= 29 下 libphploader.so 通过 mmap 映射运行，设 0444 只读以满足 W^X 安全策略；
        // 无 loader 的旧环境保留 0755。
        val phpMode = if (nativePhpLoader() != null) 0b100_100_100 else 0b111_101_101
        File(runtimeDir, "php").let { if (it.isFile) runCatching { Os.chmod(it.absolutePath, phpMode) } }
        val ok = isPhpInstalled(version)
        onLog(
            if (ok) "[php] ${version.displayName} 运行环境就绪"
            else "[php] ${version.displayName} 运行环境不完整，请删除 ${version.runtimeDirName} 目录后重试"
        )
        return ok
    }

    /**
     * 第三方来源的 tarball 结构校验：返回 null 表示通过，否则返回问题描述。
     *
     * 只检查「它是我们期望形态的 PHP 运行环境」——是 gzip、里面有 php 可执行条目。
     * 这挡不住字节级伪造，但能挡住最常见的失败形态：反代返回 HTML 错误页、
     * 登录中转页、被截断的包（tar 提前结束）。
     */
    private fun phpTarballProblem(tarball: File): String? {
        return try {
            java.util.zip.GZIPInputStream(tarball.inputStream().buffered()).use { gzip ->
                org.apache.commons.compress.archivers.tar.TarArchiveInputStream(gzip).use { tar ->
                    var foundBinary = false
                    var entries = 0
                    while (true) {
                        val entry = tar.nextTarEntry ?: break
                        entries++
                        if (entries > 4 && !foundBinary) return@use "包内前 $entries 个条目里没有 php 可执行文件"
                        if (!entry.isDirectory && (entry.name == "php" || entry.name.endsWith("/php"))) {
                            foundBinary = true
                            break
                        }
                    }
                    if (!foundBinary) "包内没有 php 可执行文件" else null
                }
            }
        } catch (e: Exception) {
            "无法作为 PHP 运行环境包解析（${e.message}）"
        }
    }

    /** 直接删除指定版本的 PHP 运行环境。返回是否有文件被删除。 */
    fun deletePhp(version: PhpVersion = PhpVersion.Default): Boolean {
        if (isMcRunning()) return false
        val dir = phpRuntimeDirFor(version)
        return if (dir.exists()) dir.deleteRecursively() else false
    }

    /** 下载文件到指定路径（跟随重定向），返回是否成功且文件大于 1KB */
    private fun downloadFile(url: String, target: File): Boolean = runCatching {
        val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        try {
            conn.connectTimeout = 20_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "Minexa/1.0 (Android)")
            if (conn.responseCode !in 200..299) return false
            conn.inputStream.use { input ->
                target.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            }
        } finally {
            conn.disconnect()
        }
        target.length() > 1024
    }.getOrElse { false }

    /** 解压 tar.gz 到目标目录（防目录逃逸） */
    private fun extractTarGz(tarball: File, destDir: File) {
        java.util.zip.GZIPInputStream(tarball.inputStream().buffered()).use { gzip ->
            org.apache.commons.compress.archivers.tar.TarArchiveInputStream(gzip).use { tar ->
                while (true) {
                    val entry = tar.nextTarEntry ?: break
                    val out = File(destDir, entry.name)
                    if (!out.canonicalPath.startsWith(destDir.canonicalFile.path + File.separator) &&
                        out.canonicalPath != destDir.canonicalFile.path
                    ) continue
                    if (entry.isDirectory) {
                        out.mkdirs()
                        continue
                    }
                    out.parentFile?.mkdirs()
                    out.outputStream().use { output -> tar.copyTo(output, 64 * 1024) }
                }
            }
        }
    }

    /**
     * 直接删除依赖文件（字体运行库 / frpc / proot）。返回删除的组件数。
     *
     * 字体这一项删的是 `fontconfig` 的配置文件与 `ttf-dejavu` 的字体本体 ——
     * Forge/NeoForge 启动时要靠它渲染控制台与地图图标，缺了会崩在 AWT 初始化。
     */
    fun deleteDependencies(): Int {
        val prefix = installer.rootDir
        val targets = listOf(
            listOf("etc/fonts/fonts.conf"),
            listOf("share/fonts/TTF/DejaVuSans.ttf", "usr/share/fonts/TTF/DejaVuSans.ttf"),
            listOf("var/lib/minexa-apt-installed.tsv")
        )
        var removed = 0
        targets.forEach { paths ->
            var hit = false
            paths.forEach { rel ->
                val f = File(prefix, rel)
                if (f.exists() && f.delete()) hit = true
                val nf = File(nativeRuntimeDir, rel)
                if (nf.exists() && nf.delete()) hit = true
            }
            if (hit) removed++
        }
        return removed
    }

    fun installedDependencySteps(): List<StepState> = InstallStep.values().map { step ->
        StepState(step, if (isDependencyInstalled(step)) StepStatus.Done else StepStatus.Wait)
    }

    fun isDependencyInstalled(step: InstallStep): Boolean {
        val prefix = installer.rootDir
        fun hasExecutable(vararg paths: String) = paths.any { path ->
            File(prefix, path).let { it.isFile && it.canExecute() }
        }
        fun hasFontFile(): Boolean = listOf(nativeRuntimeDir, prefix).any { root ->
            listOf(
                "share/fonts",
                "usr/share/fonts",
                "data/data/com.termux/files/usr/share/fonts"
            ).any { rel ->
                runCatching {
                    File(root, rel).walkTopDown()
                        .any { it.isFile && it.extension.equals("ttf", ignoreCase = true) }
                }.getOrDefault(false)
            }
        }
        return when (step) {
            InstallStep.Jdk -> isJavaInstalled(JavaVersion.Java17)
            InstallStep.Fonts -> nativeFontConfigFile().isFile && (hasFontFile() || File("/system/fonts").isDirectory)
            InstallStep.Proot -> (nativeProotBinary() != null && nativeProotLoader() != null) ||
                hasExecutable("bin/proot", "usr/bin/proot")
        }
    }

    fun isCommandInstalled(command: String): Boolean {
        val nativeMapped = when (command) {
            "sh", "bash", "mksh" -> nativeShellBinary() ?: File("/system/bin/sh").takeIf { it.isFile }
            "proot" -> nativeProotBinary()
            "java" -> FclLaunchSpecBuilder.findLauncherBinary(bundledLibDir)
                ?.takeIf { installedJavaRuntimes().any { rt -> rt.vendor != JavaVendor.Proot } }
            "php" -> nativePhpLoader()?.takeIf { isPhpInstalled() }
            "frpc" -> bundledExec(NativeLibraryBundler.FRPC_LOADER_LIB)
            else -> null
        }
        if (nativeMapped != null && nativeMapped.isFile && nativeMapped.canExecute()) return true
        val prefix = installer.rootDir
        return listOf(
            File(nativeRuntimeDir, "bin/$command"),
            File(prefix, "bin/$command"),
            File(prefix, "usr/bin/$command"),
            File(prefix, "data/data/com.termux/files/usr/bin/$command"),
            File("/system/bin/$command")
        ).any { it.isFile && it.canExecute() }
    }

    /**
     * Read-only checks used by the dashboard diagnostic screen.
     *
     * FCL 来源只看它自己的落点：那套 JRE 是整包解压出来的完整运行时，不存在
     * 「装了但是缺件」这种半成品状态（安装是「校验通过 → 原子改名」，要么整棵都在，
     * 要么什么都没有），所以判定条件比 Termux 的 `isJavaComplete` 简单。
     */
    fun javaRuntimeDiagnostic(
        version: JavaVersion,
        vendor: JavaVendor = JavaVendor.Termux
    ): Pair<Boolean, String> = when (vendor) {
        JavaVendor.Fcl -> {
            val ready = fclJre.isInstalled(version)
            // 括号不能省：Kotlin 的 infix `to` 右操作数只吃 rangeExpression，
            // 直接写 `ready to if (...)` 是语法错误（if 是更高一层的 expression）。
            ready to (
                if (ready) "FCL ${version.displayName} runtime is executable"
                else "FCL ${version.displayName} runtime is not installed"
                )
        }
        JavaVendor.Termux -> when (version) {
            JavaVersion.Java8 -> {
                // 「Termux + Java 8」实质就是 focal 容器，与 Proot 来源走同一套判定。
                val profile = legacyJava8Profile
                val rootfsReady = hasUsableUbuntuShell(profile.rootfsDir(installer.rootDir))
                val ready = isContainerJavaReady(profile)
                when {
                    ready -> true to "Ubuntu ARM64 container and openjdk-8-jdk are ready"
                    !rootfsReady -> false to "Ubuntu ARM64 container shell is unavailable"
                    else -> false to "openjdk-8-jdk is incomplete or has not passed verification"
                }
            }
            else -> {
                val ready = isJavaInstalled(version) && isJavaComplete(version)
                ready to (if (ready) "${version.displayName} runtime is executable"
                else "${version.displayName} runtime is missing or incomplete")
            }
        }
        // PRoot 来源：这里刻意**不接收** distro 参数，因为诊断问的是
        // 「PRoot 的某个 Java 版本有没有可用的实现」——只要任意一个发行版
        // 提供且装好了，这条路就是通的。用户当前选中的发行版里到底装没装，
        // 是启动校验关心的事，由 [isJavaReadyForDistro] 回答。
        // 两者的区别很实际：Java 17 装在 focal、当前选 jammy 时，
        // 诊断说「可用」没错（换个发行版就能跑），但启动必须拦下来。
        JavaVendor.Proot -> {
            val candidates = ProotDistro.entries.mapNotNull { it.profileFor(version) }
            val readyProfile = candidates.firstOrNull { isContainerJavaReady(it) }
            when {
                candidates.isEmpty() -> false to
                    "No PRoot distro provides ${version.displayName}"
                readyProfile != null -> true to
                    "${readyProfile.displayName} container has ${readyProfile.aptPackage} ready"
                candidates.none { containerRootfsReady(it) } -> false to
                    "${candidates.first().distro.displayName} container rootfs is unavailable"
                else -> false to
                    "${candidates.first().aptPackage} is incomplete or has not passed verification"
            }
        }
    }

    /**
     * 某来源（含 Proot / Termux Java 8）的字体运行库是否就绪。
     *
     * 与 [fontRuntimeReady] 的区别是**接收 vendor 并自行分流**：
     * 来宾链路进容器检查，宿主链路查宿主文件。
     * 诊断页与任何「不知道当前是哪种链路」的调用方都应该用这个方法。
     */
    fun fontRuntimeDiagnostic(vendor: JavaVendor, version: JavaVersion): Boolean {
        if (isProotGuestRuntime(vendor, version)) {
            val profile = resolveProotProfile(vendor, version)
            if (!hasUsableUbuntuShell(profile.rootfsDir(installer.rootDir))) return false
            return runUbuntu(
                "test -f /etc/fonts/fonts.conf && test -x /usr/bin/fc-cache",
                15_000,
                profile = profile
            ) == 0
        }
        // FCL 的 JRE 是整包解压的完整运行时，字体随包附带，无 apt 补齐一说
        if (vendor == JavaVendor.Fcl) return true
        return fontRuntimeReady(version)
    }

    fun needsFontRuntime(core: ServerCore): Boolean = core == ServerCore.Forge || core == ServerCore.NeoForge

    /**
     * 宿主侧字体运行库是否就绪。
     *
     * ⚠️ **只对宿主链路（Termux 非 Java 8）有意义。**
     * 来宾容器链路的字体在容器内，必须用 `runUbuntu(...)` 进容器检查，
     * 否则会拿宿主的 `etc/fonts/fonts.conf` 去回答来宾的问题 ——
     * 容器缺字体时会误报「已就绪」，启动后 Fontconfig 才失败。
     *
     * 调用方若要判断「某来源（含 Proot）的字体是否就绪」，请用
     * [autoRepairRuntime]（它已按 [isProotGuestRuntime] 分流），
     * 或自行按 vendor 分支。这里保留 `require` 是为了挡住误用，
     * 因为这种误用不会崩，只会静默给出错误答案。
     */
    private fun nativeRuntimeLibDirs(): List<File> = paths.nativeRuntimeLibDirs()

    private fun nativeFontConfigFile(): File = paths.nativeFontConfigFile()

    fun fontRuntimeReady(version: JavaVersion): Boolean {
        require(!isProotGuestRuntime(JavaVendor.Termux, version)) {
            "$version 走来宾容器链路，字体在容器内；请改用容器内的检查（见 autoRepairRuntime）"
        }
        return nativeFontConfigFile().isFile
    }

    fun repairFontRuntime(): Boolean {
        val conf = runCatching { TermuxAptClient.writeNativeFontConfig(nativeRuntimeDir) }.getOrNull()
        val ready = conf?.isFile == true
        emitLog(if (ready) "[repair] 原生字体配置已就绪 (${conf?.absolutePath})" else "[repair] 原生字体配置生成失败")
        return ready
    }

    suspend fun installFontsNative(onProgress: ((Int) -> Unit)? = null): Boolean {
        val res = TermuxAptClient.installPackages(
            rootPackages = listOf("fontconfig", "ttf-dejavu"),
            targetDir = nativeRuntimeDir,
            cacheDir = appContext.cacheDir,
            preferredMirror = preferredAptMirror,
            includeTur = false,
            excludedDeps = emptySet(),
            onProgress = { pct -> onProgress?.invoke(pct) },
            onLog = { emitLog(it) }
        )
        TermuxAptClient.writeNativeFontConfig(nativeRuntimeDir)
        return res.success
    }

    /**
     * 安装指定来源的指定 Java 版本。
     *
     * [JavaVendor.Fcl] 走的是「下载 .ecpkg → 校验 → 解压到 filesDir/jvm-fcl/」，
     * 与 apt 无关；[JavaVendor.Termux] 走原有的 apt / Ubuntu 容器路径。
     * [onProgress] 取值 0–100，三种来源都有意义：
     * - FCL：按下载字节数算。
     * - PRoot：按阶段报（rootfs 下载解压 0–60、容器内 apt 安装 60–100）。
     *   apt 本身不给细粒度进度，但整段是数分钟的长任务，进度圈不动会被当成卡死。
     * - Termux 宿主：apt 同样无细粒度进度，只在开始/结束时回调。
     */
    suspend fun installJava(
        version: JavaVersion,
        vendor: JavaVendor = JavaVendor.Termux,
        onProgress: ((Int) -> Unit)? = null,
        distro: ProotDistro = ProotDistro.Default
    ): Boolean = withContext(Dispatchers.IO) {
        if (vendor == JavaVendor.Fcl) {
            // 刻意不检查 isReady()：这套 JRE 是 Android 原生二进制，落盘即可用，
            // 与 Termux 环境是否初始化无关（启动服务端时才需要 Termux 环境）。
            emitLog("[java] 正在安装 FCL ${version.displayName}（下载 .ecpkg 并校验）")
            return@withContext fclJre.install(
                version = version,
                onProgress = { done, total, _ ->
                    onProgress?.invoke((done * 100 / total.coerceAtLeast(1L)).toInt())
                },
                onLog = { emitLog(it) }
            )
        }
        // 服务端运行中不接受安装（与 deleteJava / uninstallProotJava 的守卫对齐）。
        //
        // 两个理由：① apt 会在**同一个** rootfs 上跑，本文件另一处注释已承认
        // 「apt 在服务端运行时可能把 JVM 弄崩」；② 探针失败会走 installUbuntuBaseRootfs，
        // 那里是 rootfs.deleteRecursively() —— 正在被 JVM mmap 的运行时被整个删掉，
        // 服务端当场崩，还可能停在写 region 中途。
        if (isMcRunning()) {
            emitLog("[java] 服务端正在运行，请先停止服务器再安装 ${version.displayName}")
            return@withContext false
        }
        // PRoot 来源：先确认「这个发行版确实提供这个版本」，再进容器装。
        //
        // 这一步不能省。用户完全可能把发行版设成 focal 而版本选成 Java 21 ——
        // 若不校验就直接进容器，apt 只会报一句 `Unable to locate package openjdk-21-jdk`，
        // 用户看到的是「安装失败」，而不是「这个组合不成立」。
        if (vendor == JavaVendor.Proot) {
            if (!isReady()) throw RuntimeException("原生运行环境未初始化")
            val profile = distro.profileFor(version)
            if (profile == null) {
                emitLog(
                    "[proot] ${distro.displayName} 不提供 ${version.displayName}" +
                        "（可选：${distro.availableJavaVersions.joinToString { it.displayName }}）"
                )
                return@withContext false
            }
            return@withContext installProotJava(profile, onProgress)
        }
        if (isProotGuestRuntime(vendor, version)) {
            if (!isReady()) throw RuntimeException("原生运行环境未初始化")
            val profile = resolveProotProfile(vendor, version)
            return@withContext installProotJava(profile, onProgress)
        }
        emitLog("[java] 正在通过原生 APT 客户端安装 ${version.displayName}...")
        val result = TermuxAptClient.installPackages(
            rootPackages = listOf(version.packageName, "ca-certificates-java"),
            targetDir = nativeRuntimeDir,
            cacheDir = appContext.cacheDir,
            preferredMirror = preferredAptMirror,
            includeTur = (version == JavaVersion.Java11),
            excludedDeps = TermuxAptClient.HEADLESS_JDK_EXCLUDED_DEPS,
            onProgress = { pct -> onProgress?.invoke(pct) },
            onLog = { emitLog(it) }
        )
        if (!result.success) {
            emitLog("[java] ${version.displayName} 安装失败：${result.error ?: "请检查网络或切换软件源后重试"}")
            return@withContext false
        }
        runCatching { TermuxAptClient.writeNativeFontConfig(nativeRuntimeDir) }
        val installed = isJavaInstalled(version, JavaVendor.Termux)
        if (installed) {
            runCatching { fixJavaSymlinks(version) }
            emitLog("[java] ${version.displayName} 安装完成（已脱耦 Termux Shell，走 liblaunch.so 启动）")
        } else {
            emitLog("[java] ${version.displayName} 解包完成但未检测到完整 JDK（libjli.so / libjava.so）")
        }
        installed
    }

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
    private suspend fun installProotJava(
        profile: ProotContainerProfile,
        onProgress: ((Int) -> Unit)? = null
    ): Boolean {
        // 只清**本版本**的标记：发行版级标记是共用的，删它会把同容器里已装好的
        // 其它 Java 版本一起判成未安装（例如 focal 装了 8，再装 17 失败 → 8 消失）
        val marker = profile.versionMarker(installer.rootDir)
        val legacyMarker = profile.readyMarker(installer.rootDir)
        if (isContainerJavaReady(profile)) {
            emitLog("[proot] ${profile.displayName} 已安装，跳过重复下载")
            onProgress?.invoke(100)
            return true
        }
        emitLog("[proot] 注意：正在 ${profile.distro.displayName} glibc 环境安装 ${profile.version.displayName}，非 Termux 官方源")
        emitLog("[proot] 该 JDK 仅在容器内运行，不会修改 Termux 里的其他 Java 版本")
        marker.delete()
        return try {
            onProgress?.invoke(0)
            if (!prepareUbuntuRuntime(profile) { pct ->
                    // rootfs 阶段映射到 0–60
                    onProgress?.invoke(pct * 60 / 100)
                }) {
                throw IllegalStateException("${profile.distro.displayName} 容器无法启动，请先修复运行环境")
            }
            onProgress?.invoke(60)
            // 空间预检：openjdk-21-jdk 解包后约 500MB，加 apt 缓存与依赖要 ~1.5GB。
            // 空间不够时 apt 会在解包中途失败，而 proot 往往先被拖崩，日志里只剩
            // 一句「signal 11」—— 让用户误以为是不兼容，实际是存储满了。
            val freeMb = installer.rootDir.usableSpace / (1024 * 1024)
            if (freeMb < CONTAINER_INSTALL_MIN_FREE_MB) {
                throw IllegalStateException(
                    "容器所在分区只剩 ${freeMb}MB，安装 ${profile.aptPackage} 需要约 " +
                        "${CONTAINER_INSTALL_MIN_FREE_MB}MB，请清理存储后重试"
                )
            }
            emitLog("[proot] 正在容器内安装 ${profile.aptPackage}，首次安装可能需要数分钟（可用空间 ${freeMb}MB）")
            val code = runUbuntuResilient(
                label = profile.displayName,
                command = containerJavaInstallCommand(profile),
                timeoutMs = 900_000,
                profile = profile
            )
            if (code != 0) {
                emitLog("[proot] 设备环境：内存页 ${pageSize()}（16KB 页设备上旧版 proot 兼容性更差）")
                throw IllegalStateException(
                    prootInstallFailureMessage(profile.displayName, code, executor.lastTail)
                )
            }
            marker.parentFile?.mkdirs()
            marker.writeText("${profile.distro.codename}-arm64-${profile.aptPackage}\n")
            // 发行版级标记继续写：老版本 APK（以及容器页的旧判定）仍然读它
            runCatching {
                legacyMarker.parentFile?.mkdirs()
                legacyMarker.writeText("${profile.distro.codename}-arm64-${profile.aptPackage}\n")
            }
            onProgress?.invoke(100)
            emitLog("[proot] ${profile.displayName} 安装并校验完成")
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            // 协程取消不是安装失败：吞掉它会让上层按失败弹错并进入重试，
            // 而实际的安装流程（runUbuntu 里的挂起调用）并没有被真正中止。
            throw e
        } catch (e: Exception) {
            marker.delete()
            emitLog("[proot] ${profile.displayName} 安装失败：${e.message}")
            false
        }
    }

    /**
     * 生成「在容器里安装 Java」的 shell 脚本。
     *
     * 脚本按镜像逐个尝试（清华 → 中科大）：容器 rootfs 里还没有 CA 证书，
     * 因此这一轮引导事务**只用国内 HTTP 源**，把 ca-certificates 和 JDK
     * 一起装上，后续才能用 HTTPS。
     *
     * 校验用 `java -version` 的版本号前缀而非仅看文件是否存在 ——
     * apt 事务中断时会留下一个半装的 JDK，只看文件会把这种情况判成成功。
     */
    private fun containerJavaInstallCommand(profile: ProotContainerProfile): String {
        val codename = profile.distro.codename
        val pkg = profile.aptPackage
        // 版本号前缀：Java 8 的 `java -version` 输出 `1.8.0_xxx`，9 以后是 `11.0.x`。
        // 用 grep 锚定就能区分「装上了」和「装错了版本」。
        val versionPattern = when (profile.version) {
            JavaVersion.Java8 -> "1\\.8\\."
            JavaVersion.Java11 -> "11\\."
            JavaVersion.Java17 -> "17\\."
            JavaVersion.Java21 -> "21\\."
            JavaVersion.Java25 -> "25\\."
        }
        val installFn = "install_jdk"
        val mirrorCalls = profile.distro.aptMirrors.joinToString(" || \\\n          ") {
            "$installFn $it"
        }
        // 校验用的 java 路径必须与「就绪判定」（[ProotContainerProfile.guestJavaBinaryCandidates]）
        // 用同一组候选，否则会出现「装好了但判定说没装」的不一致：
        // Java 8 的 Ubuntu 包把 JRE 放在 `jre/bin/java` 下，只查新 layout 会漏掉它。
        val javaCheck = profile.guestJavaBinaryCandidates.joinToString(" || ") {
            "test -x $it"
        }
        val javaVersionCheck = profile.guestJavaBinaryCandidates.first()
        // 一起装/一起清的包：meta 包只依赖 headless，真正装文件的是 headless。
        val packages = profile.relatedAptPackages.joinToString(" ")
        return """
        echo "[proot] 容器可用空间: ${'$'}(df -h / 2>/dev/null | tail -1)"
        echo "[proot] 正在恢复容器内未完成的软件包事务..."
        # 上一次安装被强杀（proot 崩溃 / 用户退出）会留下 dpkg 锁与半完成事务，
        # 不清掉就会一直卡在「另一个进程持有锁」，而日志里只会看到一条 apt 报错。
        rm -f /var/lib/dpkg/lock-frontend /var/lib/dpkg/lock /var/cache/apt/archives/lock 2>/dev/null
        if ! dpkg --configure -a; then
          echo "[proot] dpkg --configure -a 失败：容器内的软件包事务没能恢复"
          exit 11
        fi
        if ! apt-get -o DPkg::Lock::Timeout=60 -f install -y; then
          echo "[proot] apt-get -f install 失败，未继续切换软件源；请稍后重试运行环境修复"
          exit 12
        fi
        $installFn() {
          mirror="${'$'}1"
          echo "[proot] APT 源: ${'$'}mirror"
          printf '%s\n' \
            "deb ${'$'}mirror $codename main restricted universe multiverse" \
            "deb ${'$'}mirror $codename-updates main restricted universe multiverse" \
            "deb ${'$'}mirror $codename-security main restricted universe multiverse" \
            > /etc/apt/sources.list
          rm -rf /var/lib/apt/lists/*
          if ! apt-get update -o Acquire::Retries=2 -o Acquire::http::Timeout=30 -o Acquire::https::Timeout=30; then
            echo "[proot] apt-get update 失败（源 ${'$'}mirror）"
            return 1
          fi
          # 关键分支：dpkg 说「已安装」但 java 不存在 ⇒ 文件层面残缺。
          # 这种状态 apt 只会跑 postinst，**永远不会**把文件补回来，
          # 于是每次重装都得到「0 newly installed / 0 upgraded」，然后校验失败。
          if ! ($javaCheck) && dpkg -s $pkg >/dev/null 2>&1; then
            echo "[proot] $pkg 记录为已安装但 java 文件缺失，强制重新解包"
            if ! apt-get install -y --no-install-recommends --reinstall $packages \
                ca-certificates fontconfig fonts-dejavu-core; then
              echo "[proot] 强制重装失败，改为清除后重装"
              apt-get -o DPkg::Lock::Timeout=60 purge -y $packages >/dev/null 2>&1 || true
              if ! apt-get install -y --no-install-recommends $packages \
                  ca-certificates fontconfig fonts-dejavu-core; then
                echo "[proot] 清除后重装仍失败（源 ${'$'}mirror）"
                return 1
              fi
            fi
          elif ! apt-get install -y --no-install-recommends $packages \
              ca-certificates fontconfig fonts-dejavu-core; then
            echo "[proot] apt-get install 失败（源 ${'$'}mirror）"
            return 1
          fi
          if ! ($javaCheck); then
            echo "[proot] 安装结束但找不到 java 可执行文件（$javaVersionCheck），容器内的包状态已损坏"
            return 1
          fi
          if ! $javaVersionCheck -version 2>&1 | grep -q '$versionPattern'; then
            echo "[proot] java -version 与期望版本不符："
            $javaVersionCheck -version 2>&1 | head -2
            return 1
          fi
          return 0
        }
        # 容器 rootfs 里可能还没有 CA 证书，因此这一轮引导只用国内 HTTP 源，
        # 把 ca-certificates 与 JDK 一起装上，后续才能走 HTTPS。
        $mirrorCalls || {
          echo "[proot] 全部软件源均安装失败，容器内可用的 Java 版本未发生变化"
          exit 13
        }
        """.trimIndent()
    }

    /**
     * 「Termux 来源 + Java 8」这条历史组合是否就绪。
     *
     * 它就是 focal + Java 8 的就绪判定，没有额外分支 ——
     * 与 Proot 来源共用同一套逻辑，避免两条链路对「什么叫装好了」出现分歧。
     */
    private fun java8UbuntuReady(): Boolean = isContainerJavaReady(legacyJava8Profile)

    /**
     * 准备 PRoot 容器运行时（与具体发行版无关的那部分）。
     *
     * 只做「容器能跑起来」的前置：proot 包、库修复、launcher、rootfs 可用性。
     * 具体在容器里装哪个发行版的 Java 由调用方另行处理。
     *
     * @param profile 目标画像；仅用于日志措辞与 rootfs 落点。
     */
    private suspend fun prepareUbuntuRuntime(
        profile: ProotContainerProfile = legacyJava8Profile,
        onRootfsProgress: ((Int) -> Unit)? = null
    ): Boolean {
        if (nativeProotBinary() == null || nativeProotLoader() == null) {
            emitLog("[proot] APK 原生 libproot.so 不可用，尝试通过 APT 客户端补装 PRoot")
            val result = runCatching {
                TermuxAptClient.installPackages(
                    rootPackages = listOf("proot"),
                    targetDir = nativeRuntimeDir,
                    cacheDir = File(nativeRuntimeDir, "var/cache/apt"),
                    preferredMirror = preferredAptMirror,
                    includeTur = false,
                    onLog = ::emitLog
                )
            }.getOrNull()
            if (result == null || !result.success) {
                emitLog("[proot] ${profile.displayName} 前置依赖 PRoot 不可用")
                return false
            }
        }
        if (!verifyProot()) return false
        emitLog("[proot] 原生 PRoot 已就位")

        // 已有可用 rootfs 时才值得花钱自检：rootfs 根本不存在时这一步必然失败，
        // 白白等一个超时、还会在控制台刷一堆 proot 报错，让人以为出了大问题。
        val existingRootfs = containerRootfs(profile)
        if (hasUsableUbuntuShell(existingRootfs)) {
            emitLog("[proot] 正在自检已有的 ${profile.distro.displayName} 容器")
            val existingProbe = runUbuntu(SHELL_PROBE, ROOTFS_PROBE_TIMEOUT_MS, profile = profile)
            if (existingProbe == 0) {
                emitLog("[proot] ${profile.distro.displayName} 容器可用")
                onRootfsProgress?.invoke(100)
                return true
            }
            emitLog("[proot] 已有容器自检未通过（exit=$existingProbe），准备重建 rootfs")
        } else {
            emitLog("[proot] 尚未安装 ${profile.distro.displayName} 容器")
        }
        if (!installUbuntuBaseRootfs(profile, onRootfsProgress)) {
            emitLog("[proot] ${profile.distro.displayName} rootfs 无法重建；旧的容器和服务器数据未被修改")
            return false
        }
        emitLog("[proot] 正在启动新容器做首次自检（首次进入可能要一两分钟）")
        val probe = runUbuntu(SHELL_PROBE, ROOTFS_PROBE_TIMEOUT_MS, profile = profile)
        if (probe != 0) {
            emitLog(
                "[proot] 容器首次自检失败 exit=$probe" +
                    if (probe == 124) "（超时：容器启动过慢，请重试一次）" else ""
            )
            return false
        }
        emitLog("[proot] ${profile.distro.displayName} 容器已就绪")
        return true
    }

    /**
     * 下载并安装容器 rootfs。
     *
     * 不用 proot-distro 的 Docker Hub 镜像：移动网络下 Docker Hub 经常 429，
     * 而 Ubuntu 归档站是普通 HTTPS 端点，不需要账号、不限速。
     *
     * 三条约束：
     *  1. **多源**：镜像列表来自 [UbuntuImageSources]（6 个国内镜像），
     *     首选连不上/超时/返回错误页就自动换下一个，而不是直接判失败；
     *  2. **校验**：优先按同目录的 `SHA256SUMS` 核对整个文件 —— 错误页、
     *     被截断的下载都能在这一步挡住；取不到校验文件时退回「大小 + gzip 魔数」，
     *     不让一个次要请求把整个安装判死；
     *  3. **不污染**：只有校验通过才解压，解压前先清空本画像自己的 rootfs；
     *     任一环节失败都会把半成品清掉，避免留下「有目录没内容」的残状态。
     */
    private suspend fun installUbuntuBaseRootfs(
        profile: ProotContainerProfile = legacyJava8Profile,
        onProgress: ((Int) -> Unit)? = null
    ): Boolean {
        val rootfs = containerRootfs(profile)
        if (hasUsableUbuntuShell(rootfs)) {
            onProgress?.invoke(100)
            return true
        }

        val archive = File(installer.tmpDir, UbuntuImageSources.archiveName(profile.distro))
        val sources = UbuntuImageSources.archiveSources(profile.distro)
        return try {
            emitLog("[proot] 正在下载 ${profile.distro.displayName} ARM64 基础 rootfs（${sources.size} 个镜像可自动切换）")
            archive.delete()
            val expectedSha = fetchRootfsSha256(profile.distro)
            if (expectedSha == null) {
                emitLog("[proot] 各镜像的 SHA256SUMS 都取不到，改用大小与文件头校验")
            } else {
                emitLog("[proot] rootfs 目标 SHA-256: ${expectedSha.take(16)}…")
            }
            onProgress?.invoke(3)
            // 下载占 rootfs 阶段的 85%，解压/修复占剩余 15%：
            // 下载是几十兆的网络传输，解压是本地操作，这个比例贴近真实耗时。
            MultiSourceDownload.download(
                sources = sources,
                target = archive,
                onAttempt = { attempt ->
                    emitLog(
                        "[proot] rootfs 来源 ${attempt.label}: " +
                            if (attempt.ok) "成功" else "失败（${attempt.reason}）"
                    )
                },
                onProgress = { done, total, _ ->
                    if (total > 0) {
                        val pct = (done * 100 / total).toInt() * 85 / 100
                        onProgress?.invoke(pct.coerceIn(3, 85))
                    }
                },
                validate = { file -> validateRootfsArchive(file, expectedSha) }
            )
            onProgress?.invoke(85)
            emitLog("[proot] 正在解压 rootfs 并修复权限，请稍候")
            // 只动本画像自己的 rootfs。绝不去碰旧版 proot-distro 容器、
            // 服务端文件、世界、插件或配置。
            rootfs.deleteRecursively()
            rootfs.mkdirs()
            extractUbuntuRootfs(archive, rootfs)
            repairUbuntuRootfs(profile)
            if (!hasUsableUbuntuShell(rootfs)) {
                throw IllegalStateException("rootfs 解压后没有可执行 shell，安装包可能已损坏")
            }
            onProgress?.invoke(100)
            emitLog("[proot] ${profile.distro.displayName} ARM64 rootfs 已就绪")
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            rootfs.deleteRecursively()
            throw e
        } catch (e: Exception) {
            rootfs.deleteRecursively()
            emitLog("[proot] rootfs 安装失败: ${e.message}")
            false
        } finally {
            archive.delete()
        }
    }

    /**
     * 取 rootfs 的目标 SHA-256。
     *
     * 逐个镜像尝试 `SHA256SUMS`：Ubuntu Base 各个镜像的文件是同一份，
     * 因此任一镜像给出的值都可用于校验任意源下载下来的文件。
     * 全部取不到时返回 null（调用方退回结构性校验）。
     */
    private fun fetchRootfsSha256(distro: ProotDistro): String? {
        val archiveName = UbuntuImageSources.archiveName(distro)
        for (source in UbuntuImageSources.archiveSources(distro)) {
            val url = UbuntuImageSources.sha256SumsUrl(source)
            val text = try {
                httpGetText(url)
            } catch (e: Exception) {
                emitLog("[proot] SHA256SUMS 不可用（${source.label}）: ${e.message}")
                continue
            }
            UbuntuImageSources.expectedSha256(text, archiveName)?.let { return it }
            emitLog("[proot] ${source.label} 的 SHA256SUMS 里没有 $archiveName")
        }
        return null
    }

    /** rootfs 归档的内容校验：先看结构，再比哈希 */
    private fun validateRootfsArchive(file: File, expectedSha: String?): String? {
        if (!isPlausibleUbuntuArchive(file)) {
            return "不是有效的 Ubuntu Base 归档（可能是错误页或被截断）"
        }
        if (expectedSha == null) return null
        val actual = runCatching { MultiSourceDownload.sha256(file) }.getOrNull()
            ?: return "无法计算 SHA-256"
        if (!actual.equals(expectedSha, ignoreCase = true)) {
            return "SHA-256 不匹配（下载不完整或镜像文件已损坏）"
        }
        return null
    }

    private fun hasUsableUbuntuShell(rootfs: File): Boolean =
        listOf("bin/sh", "bin/bash", "usr/bin/bash")
            .map { File(rootfs, it) }
            .any { it.isFile && it.canExecute() }

    private fun isPlausibleUbuntuArchive(archive: File): Boolean {
        if (!archive.isFile || archive.length() < 20L * 1024 * 1024) return false
        return FileInputStream(archive).use { input ->
            input.read() == 0x1f && input.read() == 0x8b
        }
    }

    private fun extractUbuntuRootfs(archive: File, destination: File) {
        FileInputStream(archive).use { fileInput ->
            GzipCompressorInputStream(BufferedInputStream(fileInput)).use { gzip ->
                TarArchiveInputStream(gzip).use { tar ->
                    var entry = tar.nextTarEntry
                    while (entry != null) {
                        val output = File(destination, entry.name)
                        val rootPath = destination.canonicalPath + File.separator
                        if (!output.canonicalPath.startsWith(rootPath)) {
                            throw IllegalStateException("Unsafe Ubuntu rootfs path: ${entry.name}")
                        }
                        when {
                            entry.isDirectory -> output.mkdirs()
                            entry.isSymbolicLink -> {
                                output.parentFile?.mkdirs()
                                output.delete()
                                Os.symlink(entry.linkName, output.absolutePath)
                            }
                            entry.isLink -> {
                                val source = File(destination, entry.linkName)
                                output.parentFile?.mkdirs()
                                output.delete()
                                if (source.isFile) source.copyTo(output, overwrite = true)
                            }
                            else -> {
                                output.parentFile?.mkdirs()
                                FileOutputStream(output).use { tar.copyTo(it) }
                                if ((entry.mode and 0b001_001_001) != 0) output.setExecutable(true, false)
                            }
                        }
                        entry = tar.nextTarEntry
                    }
                }
            }
        }
    }

    private fun prootEnvironment(tuning: ProotLaunchTuning = ProotLaunchTuning()): Map<String, String> {
        val prefix = installer.rootDir.absolutePath
        val tmpRoot = if (nativeProotBinary() != null) nativeRuntimeDir else installer.rootDir
        val tmp = File(tmpRoot, "tmp").apply { mkdirs() }.absolutePath
        val loaderPath = nativeProotLoader()?.absolutePath ?: "$prefix/libexec/proot/loader"
        return buildMap {
            put("PROOT_TMP_DIR", tmp)
            put("TMPDIR", tmp)
            put("PROOT_LOADER", loaderPath)
            put("TERMUX_APP_PACKAGE", "com.mineserve.mobile")
            put("TERMUX_APP__PACKAGE_NAME", "com.mineserve.mobile")
            put("TERMUX_VERSION", "mineServe")
            if (tuning.noSeccomp) put("PROOT_NO_SECCOMP", "1")
        }
    }

    /**
     * proot 启动参数的可降级档位。
     *
     * 为什么需要一组档位而不是一个开关：`proot warning: signal 11` 是**设备相关**的
     * 段错误 —— 同一条命令在维护者机器上跑得好好的，换台厂商内核更激进（seccomp
     * 过滤更严、SYSV IPC 被裁掉）的设备就崩。能导致它的机制不止一种，所以按
     * 「先关加速、再关 SYSV IPC、最后放弃强杀 tracee」逐级退让，把兼容性换回来。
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

    private fun runUbuntu(
        command: String,
        timeoutMs: Long = 120_000,
        extraBinds: List<String> = emptyList(),
        profile: ProotContainerProfile = legacyJava8Profile,
        tuning: ProotLaunchTuning = ProotLaunchTuning()
    ): Int =
        if (!repairUbuntuRootfs(profile)) {
            emitLog("[proot] ${profile.distro.displayName} rootfs 缺少可执行 shell，无法启动")
            126
        } else {
            val rootfs = containerRootfs(profile)
            val shm = File(rootfs, "tmp").apply { mkdirs() }
            val resolver = prepareUbuntuDns(
                rootfs,
                profile.hostResolvConf(installer.rootDir),
                "${profile.distro.dirName}-resolv.conf"
            )
            val prootExec = nativeProotBinary()?.absolutePath ?: "proot"
            val args = ProotCommandBuilder.build(
                ProotCommandBuilder.Spec(
                    prootPath = prootExec,
                    rootfs = rootfs.absolutePath,
                    sharedMemoryPath = shm.absolutePath,
                    resolvConfPath = resolver.absolutePath,
                    workDir = "/root",
                    killOnExit = tuning.killOnExit,
                    sysvipc = tuning.sysvipc,
                    extraBinds = extraBinds,
                    includeDebianFrontend = true,
                    // 历史上 runUbuntu 不注入 TZ（一次性命令不需要），保持不变
                    includeTimeZone = false,
                    shellMode = ProotCommandBuilder.ShellMode.COMMAND,
                    command = command,
                    equalsStyle = true,
                ),
                timeZoneId = null,
            )
            executor.execOnceWithTimeoutCapture(
                timeoutMs, *args.toTypedArray(), env = prootEnvironment(tuning)
            ).code
        }

    /**
     * 带降级的 [runUbuntu]：只在**判定为 proot 自己崩溃**时换参数重试。
     *
     * 为什么不做「任何失败都重试」：apt 源 404、磁盘写满、校验不通过这类失败换
     * 参数也救不了，盲目重跑只会把 900 秒的超时乘以档位数，用户看到的是长时间
     * 无进展。只有崩溃（信号类退出码 / `signal 11` 字样）才值得换一档。
     */
    private fun runUbuntuResilient(
        label: String,
        command: String,
        timeoutMs: Long,
        profile: ProotContainerProfile,
        extraBinds: List<String> = emptyList()
    ): Int {
        var last = -1
        for ((index, tuning) in ProotLaunchTuning.fallbacks.withIndex()) {
            if (index > 0) {
                emitLog(
                    "[proot] proot 在容器里崩溃（signal 11），改用「${tuning.label}」重试" +
                        "（${index}/${ProotLaunchTuning.fallbacks.size - 1}）"
                )
            }
            last = runUbuntu(command, timeoutMs, extraBinds, profile, tuning)
            if (last == 0) return 0
            if (!isProotCrashSignal(last, executor.lastTail)) return last
        }
        emitLog("[proot] $label 在全部兼容档位下均崩溃，最近一次 exit=$last")
        return last
    }


    /** Give the isolated rootfs Android's active DNS servers. */
    private fun prepareUbuntuDns(
        rootfs: File,
        hostResolv: File? = null,
        fileName: String = "resolv.conf"
    ): File {
        val addresses = (1..4).mapNotNull { index ->
            readAndroidDns("net.dns$index").takeIf { it.isNotBlank() && it.none(Char::isWhitespace) }
        }.distinct()
        val nameservers = if (addresses.isNotEmpty()) addresses else listOf("223.5.5.5", "119.29.29.29")
        val content = nameservers.joinToString(separator = "\n", postfix = "\n") { "nameserver $it" }
        val resolver = writeResolverFile(resolverCandidates(hostResolv, fileName), content)

        // Ubuntu Base ships /etc/resolv.conf as a systemd-resolved symlink.
        // The target does not exist in this PRoot container, so replace it with
        // a regular file before binding the same resolver for every invocation.
        val guestResolver = File(rootfs, "etc/resolv.conf")
        guestResolver.delete()
        writeResolverFile(listOf(guestResolver), content)
        return resolver
    }

    /**
     * 写 resolv.conf，返回**真正写成功**的文件。
     *
     * 为什么不能只写一个固定路径就完事（2026-10-02 真机复现）：
     * 这一步在「用户点启动」的路径上，而在应用私有目录里创建文件并不能保证
     * 后续 open 一定成功 —— `mkdirs()` 刚返回 true，紧接着 `FileOutputStream`
     * 就在 open 阶段抛 `ENOENT`（目录在这两步之间被系统回收 / 存储受限）。
     * 单一落点一旦写不进去，用户看到的就是「点启动就崩」，且无路可走。
     *
     * 因此：**依次尝试多个候选落点，谁先写成就用谁**。候选按可靠性排序
     * （容器目录 > files 根 > cache），任何一个可用即可启动，不必因
     * 某个目录被回收而失败。全部失败时才报错，并把每个落点的失败原因
     * 一并列出 —— 这样真出了问题时，日志本身就能定位是哪种存储故障。
     */
    private fun writeResolverFile(candidates: List<File>, content: String): File {
        val failures = mutableListOf<String>()
        candidates.forEach { target ->
            val error = runCatching {
                target.parentFile?.mkdirs()
                FileOutputStream(target).use { it.write(content.toByteArray(Charsets.UTF_8)) }
            }.exceptionOrNull()
            if (target.isFile && target.length() > 0) {
                if (failures.isNotEmpty()) {
                    emitLog("[proot] resolv.conf 改用备用落点：${target.absolutePath}")
                }
                return target
            }
            failures += "${target.absolutePath} -> ${error?.message ?: "写入后文件为空"}"
        }
        throw RuntimeException(
            "无法写入 DNS 配置，已尝试 ${candidates.size} 个落点均失败：" +
                failures.joinToString("；") +
                "。请确认设备存储空间充足后重试"
        )
    }

    /**
     * 宿主 resolv.conf 的候选落点，按可靠性从高到低。
     *
     * [preferred] 是容器目录（`var/lib/mineserve/`，与 rootfs 同级，
     * 生命周期一致）；后两个是私有目录下的兜底，用于容器目录意外不可写时
     * 仍能启动（PRoot 只要求这个文件**存在且可读**，位置不重要）。
     */
    private fun resolverCandidates(preferred: File?, fileName: String): List<File> {
        val filesDir = appContext.filesDir
        return listOfNotNull(
            preferred,
            File(filesDir, "mineserve-runtime/$fileName"),
            File(appContext.cacheDir, fileName)
        ).distinctBy { it.absolutePath }
    }

    private fun readAndroidDns(property: String): String {
        if (property == "net.dns1") {
            val activeDns = runCatching {
                val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val link = cm?.activeNetwork?.let { cm.getLinkProperties(it) }
                link?.dnsServers?.firstOrNull()?.hostAddress
            }.getOrNull()
            if (!activeDns.isNullOrBlank()) return activeDns
        }
        return runCatching {
            val process = ProcessBuilder("/system/bin/getprop", property)
                .redirectErrorStream(true)
                .start()
            val value = process.inputStream.bufferedReader().use { it.readText().trim() }
            if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
            value
        }.getOrDefault("")
    }

    /** Restore executable bits lost while a rootfs layer is applied. */
    private fun repairUbuntuRootfs(profile: ProotContainerProfile = legacyJava8Profile): Boolean {
        val rootfs = containerRootfs(profile)
        if (!rootfs.isDirectory) return false
        // 修过且 shell 仍可执行 → 直接放行。
        // 这段的成本是「遍历 + chmod -R 上万个小文件」，而 runUbuntu 在
        // 「容器自检 / 实测 box64 / 启动服务端」三条路径上都会调它 ——
        // 不记标记的话，每次启动服务端都要凭空多花十几秒到几十秒。
        if (repairMarker(rootfs).isFile && hasUsableUbuntuShell(rootfs)) return true
        var fixed = 0
        val visited = mutableSetOf<String>()
        val commandDirs = listOf("bin", "sbin", "usr/bin", "usr/sbin")
        commandDirs.forEach { relative ->
            File(rootfs, relative).listFiles()?.forEach { file ->
                if (!file.isFile || !visited.add(file.canonicalPath)) return@forEach
                if (!file.canExecute() && file.setExecutable(true, false)) fixed++
            }
        }
        val chmodTargets = commandDirs.map { File(rootfs, it) }.filter { it.exists() }
        if (chmodTargets.isNotEmpty()) {
            val targetArgs = chmodTargets.joinToString(" ") { "'${it.absolutePath.replace("'", "'\\''")}'" }
            runCatching {
                val chmod = ProcessBuilder("/system/bin/sh", "-c", "chmod -R 755 $targetArgs")
                    .redirectErrorStream(true)
                    .start()
                val output = chmod.inputStream.bufferedReader().use { it.readText() }
                if (chmod.waitFor(30, TimeUnit.SECONDS) && chmod.exitValue() == 0) {
                    if (output.isNotBlank()) Log.d(TAG, "repairUbuntuRootfs chmod: $output")
                } else {
                    chmod.destroyForcibly()
                    Log.w(TAG, "repairUbuntuRootfs: chmod failed")
                }
            }.onFailure { Log.w(TAG, "repairUbuntuRootfs: chmod exception: ${it.message}") }
        }
        listOf(
            "lib/ld-linux-aarch64.so.1",
            "lib/aarch64-linux-gnu/ld-linux-aarch64.so.1"
        ).forEach { relative ->
            val loader = File(rootfs, relative)
            if (loader.isFile && !loader.canExecute() && loader.setExecutable(true, false)) fixed++
        }
        if (fixed > 0) emitLog("[bootstrap] 修复 $fixed 个 Ubuntu rootfs 命令可执行权限")
        val usable = listOf("bin/sh", "bin/bash", "usr/bin/bash")
            .map { File(rootfs, it) }
            .any { it.isFile && it.canExecute() }
        if (usable) runCatching { repairMarker(rootfs).writeText(profile.distro.dirName + "\n") }
        return usable
    }

    /** 「这个 rootfs 的可执行位已修过」的标记（放 rootfs 内，随 rootfs 一起重建） */
    private fun repairMarker(rootfs: File): File = File(rootfs, ".mineserve-exec-repaired")

    /** 容器内 jar 路径；逻辑见顶层 [guestJarPathInContainer]（纯函数，有单测）。 */
    private fun guestJarPath(jarPath: String, serverDir: File): String =
        guestJarPathInContainer(jarPath, serverDir, GUEST_SERVER_DIR)

    /**
     * 在容器里跑服务端自带的 installer，只把该服务端目录绑进去。
     *
     * @param profile 目标容器画像；默认历史遗留的 focal + Java 8。
     *   泛化后 JAVA_HOME 与 java 都可执行路径从画像推导，不再硬编码，
     *   否则在 jammy 里会去执行不存在的 `/usr/bin/java`（jammy 只有
     *   `/usr/lib/jvm/java-XX-openjdk-arm64/bin/java` 且不一定有 alternatives 链接）。
     */
    fun runProotInstaller(
        jarPath: String,
        serverDir: File,
        timeoutMs: Long = 900_000,
        profile: ProotContainerProfile = legacyJava8Profile,
        /** 传给 installer 的 --mirror（NeoForge/新版 Forge 原生支持；镜像失败自动回落官方） */
        mirrorUrl: String? = null
    ): Int {
        val guestDir = GUEST_SERVER_DIR
        val guestJar = guestJarPath(jarPath, serverDir)
        if (guestJar.isEmpty()) {
            emitLog("[installer] 未指定 installer JAR，无法在容器内执行安装")
            throw RuntimeException("未指定 installer JAR，无法在容器内执行安装")
        }
        val guestJava = profile.guestJavaBinaryCandidates.first()
        // 容器内没有宿主那套「一键修证书库」。openjdk 的 cacerts 依赖
        // ca-certificates-java 的 postinst 生成，PRoot 下这一步失败很常见 ⇒
        // lib/security/cacerts 成了空链，installer 第一次 HTTPS 握手就抛
        // `trustAnchors parameter must be non-empty`（2026-11 NeoForge 1.21.1 反馈）。
        // 这里把宿主生成的并集库铺进 serverDir（已 bind 成 /srv/mineserve），
        // 再由**容器自己的 keytool** 复检：读得动才注入，读不动保持默认。
        val trustStoreClause = stageGuestTrustStore(serverDir, profile)
        val command = "export JAVA_HOME=${profile.javaHomeInGuest}; " +
            "export PATH=\"${profile.javaHomeInGuest}/bin:\$PATH\"; " +
            "export TMPDIR=/tmp; export HOME=/root; cd '$guestDir' && " +
            trustStoreClause +
            "exec $guestJava -Djava.io.tmpdir=/tmp \$TSARGS -jar '$guestJar' " +
            "--installServer" + (mirrorUrl?.let { " --mirror '$it'" } ?: "")
        return execProotBound(
            serverDir,
            command,
            timeoutMs,
            profile
        )
    }

    /**
     * 把宿主并集信任库铺到容器可见位置，返回一段 shell 前置语句（定义 `$TSARGS`）。
     *
     * 即使宿主侧拿不到并集库，返回的也**不是空串**：容器 cacerts 为空的原因通常是
     * `ca-certificates-java` 的 postinst 在 PRoot 下没跑成功，而它失败后不会自愈。
     * 这种情况下会返回一段「在容器内重建 JDK cacerts」的语句，见
     * [containerCacertsRepairClause]。
     *
     * 并集库必须由容器内 keytool 复检：App 进程（Conscrypt）写的 PKCS12 与 glibc
     * OpenJDK 的读法不是同一套实现，读不动时注入只会把错误从「库为空」变成「路径非法」。
     */
    fun stageGuestTrustStore(serverDir: File, profile: ProotContainerProfile): String {
        val version = profile.version
        val repair = containerCacertsRepairClause(profile)
        if (version == JavaVersion.Java8) return repair
        val host = runCatching { ensureRuntimeTrustStore(version, forceUnion = true) }.getOrNull()
            ?: return repair
        val relative = ".mineserve/ca/java-truststore.p12"
        val dst = File(serverDir, relative)
        val copied = runCatching {
            dst.parentFile?.mkdirs()
            java.nio.file.Files.copy(
                File(host).toPath(),
                dst.toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING
            )
            true
        }.getOrDefault(false)
        if (!copied) {
            emitLog("[ca] 并集信任库复制到服务器目录失败（$dst），改为在容器内重建 JDK cacerts")
            return repair
        }
        val guestPath = "$GUEST_SERVER_DIR/$relative"
        emitLog("[ca] 容器 installer 并集信任库：$guestPath")
        val pass = TrustStoreRepairer.DEFAULT_PASSWORD
        // 类型必须跟文件头一致：宿主现在生成的是 JKS（JDK 默认读数只认 JKS），
        // 写死 PKCS12 会让容器里的 JDK 用错解析器 → 0 张锚点。
        val storeType = TrustStoreRepairer.detectStoreType(File(host))
        val keytool = "${profile.javaHomeInGuest}/bin/keytool"
        return "TS='$guestPath'; " +
            "if [ -s \"\$TS\" ] && '$keytool' -list -keystore \"\$TS\" -storetype $storeType " +
            "-storepass $pass 2>/dev/null | grep -q trustedCertEntry; then " +
            "TSARGS=\"-Djavax.net.ssl.trustStore=\$TS -Djavax.net.ssl.trustStoreType=$storeType " +
            "-Djavax.net.ssl.trustStorePassword=$pass\"; " +
            "echo '[ca] 容器 installer 使用并集信任库'; " +
            "else TSARGS=; echo '[ca] 并集信任库不可用，改为在容器内重建 JDK cacerts'; " +
            repair +
            "fi; "
    }

    /**
     * 在容器内重建 `$JAVA_HOME/lib/security/cacerts` 的 shell 语句。
     *
     * 三层兜底，按代价从低到高：Debian 已经生成好的库（`ca-certificates-java` 的产物）
     * → 触发一次 `update-ca-certificates` 再查 → 用容器自己的 keytool 逐张导入系统 CA。
     * 顺序不能换：第三层要启动一百多次 JVM，在 PRoot 下是几十秒的量级，只在真没别的
     * 办法时才做。任何一步失败都不中断后续步骤（`|| true`），最终以 keytool 复检为准。
     */
    private fun containerCacertsRepairClause(profile: ProotContainerProfile): String {
        val pass = TrustStoreRepairer.DEFAULT_PASSWORD
        val keytool = "${profile.javaHomeInGuest}/bin/keytool"
        return "CAC=\"\$JAVA_HOME/lib/security/cacerts\"; " +
            "if command -v update-ca-certificates >/dev/null 2>&1; then " +
            "update-ca-certificates -f >/dev/null 2>&1 || true; fi; " +
            "if [ -s /etc/ssl/certs/java/cacerts ]; then " +
            "mkdir -p \"\$(dirname \"\$CAC\")\"; cp -f /etc/ssl/certs/java/cacerts \"\$CAC\" 2>/dev/null; " +
            "echo '[ca] 复用 ca-certificates-java 生成的 cacerts'; " +
            "elif [ -s /etc/ssl/certs/ca-certificates.crt ]; then " +
            "mkdir -p \"\$(dirname \"\$CAC\")\"; rm -f \"\$CAC\"; rm -rf /tmp/mx-ca; mkdir -p /tmp/mx-ca; " +
            "awk '/BEGIN CERTIFICATE/{n++; f=sprintf(\"/tmp/mx-ca/%04d.pem\", n)} {print >> f}' " +
            "/etc/ssl/certs/ca-certificates.crt; " +
            "for f in /tmp/mx-ca/*.pem; do [ -e \"\$f\" ] || continue; " +
            "'$keytool' -importcert -noprompt -alias \"mx-\$(basename \"\$f\" .pem)\" -file \"\$f\" " +
            "-keystore \"\$CAC\" -storepass $pass >/dev/null 2>&1 || true; done; " +
            "rm -rf /tmp/mx-ca; echo '[ca] 已用容器 keytool 从系统 CA 重建 cacerts'; fi; " +
            "if '$keytool' -list -keystore \"\$CAC\" -storepass $pass 2>/dev/null | grep -q trustedCertEntry; then " +
            "echo '[ca] 容器 JDK cacerts 现在可用'; " +
            "else echo '[ca] 容器 JDK cacerts 重建失败，installer 可能无法完成 HTTPS'; fi; "
    }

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
    fun fclHasUsableCacerts(version: JavaVersion): Boolean {
        val javaBin = fclJre.javaBinary(version)
        val home = javaBin.parentFile?.parentFile ?: return false
        // 标准 OpenJDK 是 lib/security/cacerts（Pojav 实测 ~120KB PKCS12）；
        // 少数定制包把它放到 etc/security/cacerts，两条都看一眼再决定要不要回落。
        return listOf("lib/security/cacerts", "etc/security/cacerts").any { relative ->
            val cacerts = File(home, relative)
            cacerts.isFile && cacerts.length() > 64L * 1024
        }
    }

    fun runFclJavaCommand(
        javaVersion: JavaVersion,
        serverDir: File,
        vararg args: String,
        timeoutMs: Long = 900_000
    ): Int = runFclJavaCommandCapturing(javaVersion, serverDir, args.toList(), timeoutMs).code

    /**
     * 同 [runFclJavaCommand]，但把输出尾部一并带回，供调用方做失败归因。
     *
     * 为什么不是给原函数加一个可选回调：Kotlin 的 `vararg` 必须是最后一个参数，
     * 追加任何参数都会破坏现有调用点；改用显式 List 更稳。
     */
    fun runFclJavaCommandCapturing(
        javaVersion: JavaVersion,
        serverDir: File,
        args: List<String>,
        timeoutMs: Long = 900_000
    ): CommandExecutor.ExecResult = runHostJavaCommandCapturing(
        vendor = JavaVendor.Fcl,
        javaVersion = javaVersion,
        serverDir = serverDir,
        args = args,
        timeoutMs = timeoutMs
    )

    /**
     * 统一通过 `liblaunch.so` 启动宿主侧 JVM（支持 [JavaVendor.Fcl] 与 [JavaVendor.Termux]），
     * 彻底摆脱 `targetSdk >= 29` 禁止对 `filesDir` 二进制 `execve` 的限制。
     */
    fun runHostJavaCommandCapturing(
        vendor: JavaVendor,
        javaVersion: JavaVersion,
        serverDir: File,
        args: List<String>,
        timeoutMs: Long = 900_000,
        jvmFlavor: JvmFlavor = JvmFlavor.PatchedJdk
    ): CommandExecutor.ExecResult {
        val jvmHome: File? = when (vendor) {
            JavaVendor.Fcl -> fclJre.takeIf { it.isInstalled(javaVersion) }
                ?.javaBinary(javaVersion)?.parentFile?.parentFile
            JavaVendor.Termux -> jdkHome(javaVersion)
            JavaVendor.Proot -> null
        }
        if (jvmHome == null || !jvmHome.isDirectory) {
            val msg = "${vendor.logName} ${javaVersion.displayName} 未安装，无法执行命令"
            emitLog("[install] $msg")
            return CommandExecutor.ExecResult(127, msg)
        }
        val jvmTmp = serverTmpDirFor(serverDir).apply { mkdirs() }
        val launcherBin = FclLaunchSpecBuilder.findLauncherBinary(bundledLibDir)
        val extraLibDirs = if (vendor == JavaVendor.Termux) nativeRuntimeLibDirs() else emptyList()
        val extraEnv = if (vendor == JavaVendor.Termux) {
            buildHostTermuxJvmEnv(jvmFlavor)
        } else {
            emptyMap()
        }
        val pb = if (launcherBin != null) {
            val spec = FclLaunchSpecBuilder.build(
                launcherBinary = launcherBin,
                jvmHome = jvmHome,
                nativeLibDir = bundledLibDir!!,
                serverDir = serverDir,
                tmpDir = jvmTmp,
                jvmArgs = args,
                baseEnv = System.getenv(),
                timeZoneId = systemTimeZoneId(),
                extraLibraryDirs = extraLibDirs,
                extraEnv = extraEnv
            )
            emitLog("[install] 使用 liblaunch.so 启动 ${vendor.logName} ${javaVersion.displayName}")
            ProcessBuilder(spec.argv).apply {
                redirectErrorStream(true)
                redirectInput(File("/dev/null"))
                directory(serverDir)
                environment().clear()
                environment().putAll(spec.env)
            }
        } else {
            val resolvedHome = runCatching { jvmHome.canonicalFile }.getOrElse { jvmHome }
            val javaBin = File(resolvedHome, "bin/java")
            val jvmLib = File(resolvedHome, "lib")
            val libPaths = (listOfNotNull(
                FclLaunchSpecBuilder.findJvmLibDir(resolvedHome)?.absolutePath,
                jvmLib.absolutePath,
                File(jvmLib, "jli").takeIf { it.isDirectory }?.absolutePath
            ) + extraLibDirs.map { dir -> runCatching { dir.canonicalFile }.getOrDefault(dir).absolutePath } + "/system/lib64")
                .distinct().joinToString(":")
            ProcessBuilder(listOf(javaBin.absolutePath, "-Djava.io.tmpdir=${jvmTmp.absolutePath}") + args).apply {
                redirectErrorStream(true)
                redirectInput(File("/dev/null"))
                directory(serverDir)
                environment().apply {
                    put("PATH", "${javaBin.parent}:/system/bin:/system/xbin")
                    put("LD_LIBRARY_PATH", libPaths)
                    put("JAVA_HOME", jvmHome.absolutePath)
                    put("TMPDIR", jvmTmp.absolutePath)
                    put("HOME", serverDir.absolutePath)
                    putAll(extraEnv)
                }
            }
        }
        val process = try {
            pb.start()
        } catch (e: Exception) {
            emitLog("[install] 启动 ${vendor.logName} JVM 失败：${e.message}")
            return CommandExecutor.ExecResult(127, "启动 ${vendor.logName} JVM 失败：${e.message}")
        }
        process.outputStream.close()
        val tail = ArrayDeque<String>()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        emitLog(line)
                        synchronized(tail) {
                            tail.addLast(line)
                            while (tail.size > 80) tail.removeFirst()
                        }
                    }
                }
            }
        }.also { it.start() }
        val completed = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!completed) {
            emitLog("[install] ${vendor.logName} JVM 超时（${timeoutMs / 1000}s），已终止")
            process.destroy()
            if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
            reader.join(2_000)
            return CommandExecutor.ExecResult(124, synchronized(tail) { tail.joinToString("\n") })
        }
        reader.join(2_000)
        return CommandExecutor.ExecResult(
            process.exitValue(),
            synchronized(tail) { tail.joinToString("\n") }
        )
    }

    private fun buildHostTermuxJvmEnv(jvmFlavor: JvmFlavor): Map<String, String> =
        launchCommandBuilder.buildHostTermuxJvmEnv(jvmFlavor)

    /** 在容器里执行调用方给定的命令（用于 installer 后续步骤与探测）。 */
    fun runProotCommand(
        serverDir: File,
        command: String,
        timeoutMs: Long = 900_000,
        profile: ProotContainerProfile = legacyJava8Profile
    ): Int = execProotBound(serverDir, command, timeoutMs, profile)

    private fun execProotBound(
        serverDir: File,
        command: String,
        timeoutMs: Long,
        profile: ProotContainerProfile = legacyJava8Profile
    ): Int {
        return runUbuntu(
            command,
            timeoutMs,
            extraBinds = listOf("${serverDir.absolutePath}:$GUEST_SERVER_DIR"),
            profile = profile
        )
    }

    suspend fun clearAndReinstallJava(): Boolean = withContext(Dispatchers.IO) {
        if (!isReady()) throw RuntimeException("Termux 环境未初始化")
        val versionsToRestore = installedJavaVersions()
        if (versionsToRestore.isEmpty()) return@withContext true
        emitLog("[java] 正在清除并重装 ${versionsToRestore.joinToString { it.displayName }}")
        versionsToRestore.forEach { version ->
            if (version != JavaVersion.Java8) {
                execOnce("apt-get", "-o", "DPkg::Lock::Timeout=60", "remove", "-y", version.packageName)
            }
            javaCandidates(version).forEach { File(it).deleteRecursively() }
            if (version == JavaVersion.Java8) {
                // Java 8 只存在于容器里，且「删除该 Java」的语义就是删掉整个 focal
                // rootfs（首期不做容器内单个 JDK 的 apt 卸载）。
                deleteProotContainer(ProotDistro.Focal)
                File(installer.rootDir, "java-8-android-ready").delete()
                File(installer.rootDir, "lib/jvm/java-8-android").deleteRecursively()
            }
        }
        File(installer.rootDir, "bin/java").delete()
        // 不能用 `all { installJava(it) }`：它在第一个 false 处短路。Java 8 排在最前
        // （ordinal 最小），而它的容器重建要下 20MB+ rootfs 再跑 apt，是最容易失败的一步 ——
        // 一旦失败，后面 11/17/21 的目录已经被上面删掉了却永远不会重装，
        // 用户点「一键修复」反而把三个版本全丢了。这里逐个装、失败继续、最后汇总。
        var allOk = true
        versionsToRestore.sortedBy { it.ordinal }.forEach { version ->
            if (!installJava(version)) {
                allOk = false
                emitLog("[java] ${version.displayName} 重装失败，其余版本继续")
            }
        }
        allOk
    }

    private fun javaCandidates(version: JavaVersion): List<String> = paths.javaCandidates(version)

    private fun verifyProot(): Boolean {
        val prootExec = nativeProotBinary()?.absolutePath ?: "proot"
        val code = execOnce(prootExec, "--version")
        if (code == 0) {
            emitLog("[bootstrap] proot 启动校验通过")
        }
        return code == 0
    }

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
    fun fixRootfsPermissions(): Int {
        var fixed = 0
        runCatching {
            nativeRuntimeDir.mkdirs()
            TermuxAptClient.writeNativeFontConfig(nativeRuntimeDir)
            ensureShellRcFile()
            fixed = 1
        }.onFailure {
            Log.w(TAG, "fixRootfsPermissions failed: ${it.message}")
        }
        return fixed
    }

    /** 兼容空桩：原生组件位于 nativeLibraryDir，无需修补命令包装。 */
    fun repairInstalledCommands(): Int = 0

    /**
     * 启动服务端前的幂等环境修复，只处理缺失或损坏的运行时文件。
     */
    suspend fun autoRepairRuntime(
        javaVersion: JavaVersion,
        needsFonts: Boolean,
        vendor: JavaVendor = JavaVendor.Termux
    ): Int {
        // FCL 来源不需要也不能走这套修复：它的 JRE 是一整包解压出来的完整运行时，
        // 不存在「缺 libjli、缺字体缓存、靠 apt 补装」这些状态，跑一遍只会白折腾，
        // 更糟的是 apt 在服务端运行时还可能把 JVM 弄崩（apt 与 MC 共用 rootfs）。
        if (vendor == JavaVendor.Fcl) return 0
        // 所有「来宾容器」链路（Termux+Java8、Proot 全部版本）走容器内修复
        if (isProotGuestRuntime(vendor, javaVersion)) {
            if (!isReady()) return 0
            val profile = resolveProotProfile(vendor, javaVersion)
            // 直接 await，不要 runBlocking：容器安装最长 900s，runBlocking 会新建独立
            // Job（不继承调用方取消）并占死一个 IO 线程，用户点「停止」要等它整段跑完
            val ready = isContainerJavaReady(profile) || installProotJava(profile)
            if (!ready) {
                emitLog("[repair] ${profile.displayName} 运行环境不可用")
                return 0
            }
            val fontsReady = !needsFonts || runUbuntu(
                "test -f /etc/fonts/fonts.conf && test -x /usr/bin/fc-cache",
                60_000,
                profile = profile
            ) == 0
            if (!fontsReady) {
                emitLog("[repair] 正在补全 ${profile.displayName} 字体运行库...")
                val code = runUbuntu(
                    "export DEBIAN_FRONTEND=noninteractive; " +
                        "apt-get update -o Acquire::Retries=2 -o Acquire::http::Timeout=30 -o Acquire::https::Timeout=30 && " +
                        "apt-get install -y ca-certificates fontconfig fonts-dejavu-core && fc-cache -f",
                    300_000,
                    profile = profile
                )
                if (code != 0) emitLog("[repair] ${profile.displayName} 字体运行库修复失败，将继续尝试无图形模式启动")
            }
            return 0
        }

        var repaired = ensureJvmComplete(javaVersion)
        if (needsFonts) {
            if (!fontRuntimeReady(javaVersion) && repairFontRuntime()) {
                repaired++
            }
            val hasFontFiles = listOf(nativeRuntimeDir, installer.rootDir).any { root ->
                listOf("share/fonts", "usr/share/fonts").any { rel ->
                    File(root, rel).walkTopDown().any { it.isFile && it.extension.equals("ttf", ignoreCase = true) }
                }
            }
            if (!hasFontFiles && installFontsNative()) {
                repaired++
            }
        }

        if (repaired > 0) emitLog("[repair] 自动修复完成，共处理 $repaired 项")
        return repaired
    }

    fun fixDpkgWrapper(): Int = 0

    fun fixScriptsOnce(): Int = 0

    fun fixAptSources(): Int = 0

    /**
     * 应用下载源偏好（bootstrap rootfs 下载用）。
     *
     * 非 Auto 时该源会被优先尝试，其余按枚举顺序回退；下次 bootstrap 下载生效。
     * 真身存在 [BootstrapInstaller.preferredMirror]，这里只是给它一个带类型的方法入口。
     */
    fun setDownloadMirror(mirror: DownloadMirror) {
        installer.preferredMirror = mirror
        termuxInstaller.preferredMirror = mirror
    }

    /** Applies the selected domestic APT mirror immediately for later Java/dependency installs. */
    fun setAptMirror(mirror: AptMirror) {
        val effective = if (mirror == AptMirror.Official) AptMirror.Tuna else mirror
        preferredAptMirror = effective
        termuxInstaller.preferredAptMirror = effective
        if (termuxInstaller.isReady()) {
            runCatching { termuxInstaller.postSetup() }
        }
        emitLog("[apt] 软件源已切换至 ${effective.displayName}")
    }

    fun fixUsrBin(): Int = 0

    fun ensureAptConfigs(): Int = 0

    /**
     * 原生运行环境刷新（幂等，毫秒级）：同步原生 Shell rc 与原生字体配置。
     */
    fun refreshTermux(): Int {
        runCatching { ensureShellRcFile() }
        runCatching { TermuxAptClient.writeNativeFontConfig(nativeRuntimeDir) }
        return 1
    }

    /**
     * 判断指定 Java 版本目录及关键共享运行时（`libc++_shared.so` / `libz.so.1` 等）是否完整。
     *
     * 缺其中任一共享库（例如仅保留旧迁移的 JDK 目录或 `zlib` 软链损坏）时 `liblaunch.so`
     * `dlopen(libjli.so)` 会直接失败；这里按真实 `DT_NEEDED` 闭环判完整，驱动 [ensureJvmComplete] 补齐。
     */
    private fun isJavaComplete(version: JavaVersion): Boolean {
        if (version == JavaVersion.Java8) return java8UbuntuReady()
        val libDirs = nativeRuntimeLibDirs()
        val hasAllRuntimeLibs = REQUIRED_TERMUX_JVM_SHARED_LIBS.all { libName ->
            libDirs.any { dir -> File(dir, libName).let { it.isFile && it.length() > 0L } }
        }
        if (!hasAllRuntimeLibs) return false
        return javaCandidates(version).any { path ->
            val jvmDir = File(path)
            FclLaunchSpecBuilder.findLibJli(jvmDir) != null ||
                (File(jvmDir, "bin/java").isFile && File(jvmDir, "lib/libjava.so").isFile)
        }
    }

    /**
     * 启动时校验已安装的 JDK：不完整（如杀后台/覆盖安装后 libjli.so 缺失）时，
     * 仅重装对应版本。未安装的 JDK 不会被隐式安装。
     */
    suspend fun ensureJvmComplete(version: JavaVersion): Int {
        var repaired = 0
        if (!isJavaInstalled(version)) return 0

        if (!isJavaComplete(version)) {
            installer.onLog?.invoke("[bootstrap] ${version.displayName} 运行环境不完整，正在通过原生 APT 修复...")
            if (version == JavaVersion.Java8) {
                val repairedJava8 = installProotJava(legacyJava8Profile)
                if (repairedJava8) repaired++
                else installer.onLog?.invoke("[bootstrap] Java 8 Ubuntu ARM64 运行时自动修复失败")
                return repaired
            }
            val ok = TermuxAptClient.installPackages(
                rootPackages = listOf(version.packageName, "ca-certificates-java"),
                targetDir = nativeRuntimeDir,
                cacheDir = appContext.cacheDir,
                preferredMirror = preferredAptMirror,
                includeTur = (version == JavaVersion.Java11),
                excludedDeps = TermuxAptClient.HEADLESS_JDK_EXCLUDED_DEPS,
                skipInstalledDeps = false,
                onLog = { emitLog(it) }
            ).success
            if (ok && isJavaComplete(version)) {
                repaired++
                installer.onLog?.invoke("[bootstrap] ${version.displayName} 运行环境已修复")
            } else {
                val msg = "[bootstrap] 警告: ${version.displayName} 运行环境修复失败"
                installer.onLog?.invoke(msg)
                emitLog(msg)
            }
        }

        // JVM 主体完整 ≠ 运行时可用：cacerts（根证书库）缺失/为空/残缺时，
        // JVM 能启动但 HTTPS 全部握手失败（`trustAnchors parameter must be
        // non-empty` / `PKIX path building failed`），用户看到的是 Forge/Fabric 安装器、
        // 字体库补齐等统统「下载失败」且修复无效。
        //
        // 这里用**深度体检**而不是「文件存在就算好」：缺锚点的库能读、非空，
        // 只判存在会把问题放到用户下一次崩溃里。修的时候先离线补齐（秒级，不动系统包），
        // 补不好再重装 —— 反了的话弱网下一次白等一分钟还修不回来。
        val health = cacertsHealth(version)
        if (health == null || !health.usable) {
            installer.onLog?.invoke(
                "[bootstrap] ${version.displayName} 根/证书库异常（${health?.describe() ?: "未安装"}），HTTPS 下载会失败，正在修复..."
            )
            if (repairCacertsLocally(version)) {
                repaired++
                installer.onLog?.invoke("[bootstrap] ${version.displayName} 证书库已用本机证书包补齐")
            } else if (TermuxAptClient.installPackages(
                    rootPackages = listOf(version.packageName, "ca-certificates-java"),
                    targetDir = nativeRuntimeDir,
                    cacheDir = appContext.cacheDir,
                    preferredMirror = preferredAptMirror,
                    includeTur = (version == JavaVersion.Java11),
                    excludedDeps = TermuxAptClient.HEADLESS_JDK_EXCLUDED_DEPS,
                    skipInstalledDeps = false,
                    onLog = { emitLog(it) }
                ).success
            ) {
                if (cacertsHealth(version)?.usable == true) {
                    repaired++
                    installer.onLog?.invoke("[bootstrap] ${version.displayName} 证书库已修复")
                } else {
                    installer.onLog?.invoke("[bootstrap] 警告: ${version.displayName} 证书库修复失败，请在「运行环境」中卸载后重新安装该 Java")
                }
            }
        }
        return repaired
    }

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
    suspend fun bootstrap(onProgress: (BootstrapInstaller.InstallPhase, Int) -> Unit): Boolean {
        val ok = installer.ensureInstalled(onProgress)
        if (!ok) return false
        runCatching { ensureShellRcFile() }
        onProgress(BootstrapInstaller.InstallPhase.DONE, 100)
        return true
    }

    /** 刷新原生 shell 环境脚本，确保 java()/proot()/php() 指向最新已装版本。 */
    fun fixJavaSymlinks(preferredVersion: JavaVersion? = null) {
        runCatching { ensureShellRcFile() }
    }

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

    /** 极简 GET，只用于取 box64 的 Packages 文本（10KB 级） */
    private fun httpGetText(url: String): String {
        val connection = (java.net.URL(url).openConnection() as java.net.HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Minexa/1.0")
        }
        try {
            connection.connect()
            if (connection.responseCode !in 200..299) {
                throw RuntimeException("HTTP ${connection.responseCode}（$url）")
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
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

        /** 容器可用性探针。只判断「能进容器、shell 可执行」，不碰网络与 apt。 */
        private const val SHELL_PROBE = "test -x /bin/sh && exit 0"

        /** 探针的超时（给慢设备预留 3 分钟）。 */
        private const val ROOTFS_PROBE_TIMEOUT_MS = 180_000L

        /** 强制停止后等待进程真的消失的时间；等不到也照常返回。 */
        private const val STOP_FORCE_WAIT_MS = 3_000L
    }
}
