package com.mineserve.mobile.runtime

import android.content.Context
import com.mineserve.mobile.data.InstallStep
import com.mineserve.mobile.data.JavaRuntime
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.JvmFlavor
import com.mineserve.mobile.data.PhpVersion
import com.mineserve.mobile.data.AptMirror
import com.mineserve.mobile.data.DownloadMirror
import com.mineserve.mobile.data.ProotDistro
import com.mineserve.mobile.data.ProotContainerProfile
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.StepState
import com.mineserve.mobile.server.SessionLogReader
import com.mineserve.mobile.ui.TerminalContainer
import com.mineserve.mobile.ui.terminal.TerminalBuffer
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * 原生运行时与多容器进程管理器（无 tmux，直接通过 ProcessBuilder/PTY 管理进程）：
 *  - bootstrap()：初始化原生运行时目录骨架（`native-runtime/`、`home/`）与旧版数据迁移
 *  - startMc() / startPhp() / startBds()：按宿主原生或 PRoot 容器链路启动服务端并推送日志
 *  - stopMc() / stopMcGraceful() / forceStopMc()：向 stdin 发送 stop，支持优雅等待与强制结束
 *  - sendCommand() / isMcRunning()：写入标准输入并跟踪托管进程状态
 */
class TermuxRuntime(context: Context) {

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
            val profile = prootManager.legacyJava8Profile
            if (!isContainerJavaReady(profile)) {
                TrustStoreRepair(false, "Java 8 容器尚未安装，请先安装 Java 8 运行时。", steps)
            } else {
                note("重装 ${profile.displayName} 容器内的 ca-certificates")
                val code = prootManager.runUbuntu(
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
        mcProcessProvider = { processSupervisor.mcProcess },
        mcPidProvider = { processSupervisor.mcPid },
        setMcPid = { processSupervisor.mcPid = it },
        mcServerPidProvider = { processSupervisor.mcServerPid },
        setMcServerPid = { processSupervisor.mcServerPid = it }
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
    private val processSupervisor: McProcessSupervisor = McProcessSupervisor(
        paths = paths,
        termuxInstaller = termuxInstaller,
        executor = executor,
        logger = logger,
        launchCommandBuilder = launchCommandBuilder,
        trustStoreManager = trustStoreManager,
        diagnostics = diagnostics,
        prootManager = prootManager,
        mcProcessLock = mcProcessLock
    )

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

    private val legacyJava8Profile: ProotContainerProfile
        get() = prootManager.legacyJava8Profile

    var selectedProotDistro: ProotDistro
        get() = prootManager.selectedProotDistro
        set(value) { prootManager.selectedProotDistro = value }

    var selectedProotVendor: JavaVendor
        get() = prootManager.selectedProotVendor
        set(value) { prootManager.selectedProotVendor = value }

    fun resolveProotProfile(vendor: JavaVendor, version: JavaVersion): ProotContainerProfile =
        prootManager.resolveProotProfile(vendor, version)

    fun isContainerJavaReady(profile: ProotContainerProfile): Boolean =
        prootManager.isContainerJavaReady(profile)

    val consoleFlow: SharedFlow<String> get() = executor.consoleFlow

    /** Minecraft 控制台的交互式 VT100 屏幕缓冲（供新版终端页渲染彩色与光标）。 */
    val mcTerminalBuffer: TerminalBuffer get() = logger.mcTerminalBuffer
    val mcTerminalVersion: StateFlow<Long> get() = logger.mcTerminalVersion

    fun sendMcRawBytes(bytes: ByteArray): Boolean = processSupervisor.sendMcRawBytes(bytes)

    fun resizeMcTerminal(cols: Int, rows: Int) = processSupervisor.resizeMcTerminal(cols, rows)

    fun clearMcTerminal() = processSupervisor.clearMcTerminal()

    fun isTermuxEnvReady(): Boolean = termuxInstaller.isReady()

    fun termuxEnvSizeBytes(): Long = termuxInstaller.sizeBytes()

    /** 根据容器类型启动对应的持久交互式 PTY Shell。 */
    fun startContainerInteractiveShell(
        container: TerminalContainer,
        cols: Int,
        rows: Int,
        onRawBytes: (ByteArray, Int) -> Unit,
        onExit: (Int) -> Unit
    ): PtyProcess? = processSupervisor.startContainerInteractiveShell(container, cols, rows, onRawBytes, onExit)

    /** 为终端标签页拉起持久交互式 PTY Shell（优先内置 libmksh.so，退回 bash / /system/bin/sh）。 */
    fun startInteractiveShell(
        cols: Int,
        rows: Int,
        onRawBytes: (ByteArray, Int) -> Unit,
        onExit: (Int) -> Unit
    ): PtyProcess? = processSupervisor.startInteractiveShell(cols, rows, onRawBytes, onExit)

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
     * 读取应用侧日志的尾部若干行，供崩溃报告补充「Mineoxa 视角」的上下文。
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
    ): List<String> = logger.readRecentMcLog(dirName, maxLines, fromOffset)

    fun mcLogFileFor(dirName: String): File? = paths.mcLogFileFor(dirName)

    /** 读取最近一次服务端运行从启动到退出产生的完整日志。 */
    suspend fun readLastMcRunLog(maxBytes: Long = 4L * 1024L * 1024L): String =
        logger.readLastMcRunLog(maxBytes)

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

    /** 执行 Termux shell 命令，输出逐行回调（Termux 终端面板专用，不与 MC 日志混流）。 */
    fun execTermux(command: String, onLine: (String) -> Unit): Int =
        processSupervisor.execTermux(command, onLine)

    /** 按指定容器执行一次性终端命令（主要供无 PTY 场景降级使用）。 */
    fun execContainerCommand(
        container: TerminalContainer,
        command: String,
        onProcessStarted: ((Process) -> Unit)? = null,
        onLine: (String) -> Unit
    ): Int = processSupervisor.execContainerCommand(container, command, onProcessStarted, onLine)

    fun destroyProcessTree(process: Process) = executor.destroyProcessTree(process)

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

    suspend fun repairTrustStore(
        version: JavaVersion,
        vendor: JavaVendor = JavaVendor.Termux
    ): TrustStoreRepair = trustStoreManager.repairTrustStore(version, vendor)

    fun ensureRuntimeTrustStore(version: JavaVersion, forceUnion: Boolean = false): String? =
        trustStoreManager.ensureRuntimeTrustStore(version, forceUnion)

    fun verifyStoreWithJvm(version: JavaVersion, storePath: String): Boolean? =
        trustStoreManager.verifyStoreWithJvm(version, storePath)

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
        javaVendor: JavaVendor = JavaVendor.Termux,
        mobileJvmOptimizationsEnabled: Boolean = true
    ): Process = processSupervisor.startMc(
        jarPath = jarPath,
        maxHeapMb = maxHeapMb,
        dirName = dirName,
        javaVersion = javaVersion,
        onExit = onExit,
        launchArgs = launchArgs,
        appendNogui = appendNogui,
        jvmFlavor = jvmFlavor,
        javaVendor = javaVendor,
        mobileJvmOptimizationsEnabled = mobileJvmOptimizationsEnabled
    )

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
    ): Process = processSupervisor.startPhp(phpBinaryPath, phpIniPath, pharPath, dirName, onExit)

    /** 启动官方基岩版 BDS（aarch64 原生直启，或 x86_64 经 PRoot + box64 转译）。 */
    fun startBds(dirName: String, version: String, onExit: (Int) -> Unit): Process =
        processSupervisor.startBds(dirName, version, onExit)

    /** BDS 用的容器画像（固定为 Jammy）。 */
    fun bdsContainerProfile(): ProotContainerProfile = processSupervisor.bdsContainerProfile()

    /** 准备 BDS 用的 glibc 容器（PRoot Ubuntu rootfs + proot 本身）。 */
    suspend fun prepareBdsContainer(
        profile: ProotContainerProfile,
        onProgress: (Int) -> Unit = {}
    ): Boolean = processSupervisor.prepareBdsContainer(profile, onProgress)

    /** 初始化收尾的实测：在容器里真正跑一次 box64。 */
    fun verifyBdsBox64(profile: ProotContainerProfile, bdsRoot: File): String? =
        processSupervisor.verifyBdsBox64(profile, bdsRoot)

    /** 在 BDS 用的同一个 PRoot 容器里做一次出网自检。 */
    suspend fun probeBdsNetwork(dirName: String?): List<String> =
        processSupervisor.probeBdsNetwork(dirName)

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
    ): Process = processSupervisor.startMcCustom(command, dirName, onExit, jvmFlavor, javaVendor, javaVersion)

    /** 最近一次「用户主动停止」请求的时间戳（0 = 从未请求过）。 */
    val lastUserStopRequestAtMs: Long get() = processSupervisor.lastUserStopRequestAtMs

    /** 标记"用户主动请求停止"，供崩溃判定区分「主动停」与「真崩溃」。 */
    fun markUserStopRequested() = processSupervisor.markUserStopRequested()

    /** 新一次启动时清掉标记，否则本轮真实崩溃会被误判成正常停止而漏报。 */
    fun clearUserStopRequest() = processSupervisor.clearUserStopRequest()

    /** 标记「一次启动正在进行中」；[McServerController.start] 进入准备阶段时调用。 */
    fun markStartInFlight() = processSupervisor.markStartInFlight()

    /** 撤掉在途标记，同时开一小段缓冲期。 */
    fun clearStartInFlight() = processSupervisor.clearStartInFlight()

    /** 是否处在「启动尚未落地」的阶段：在途窗口内，或刚 spawn 完的缓冲期内。 */
    fun isStartupPending(): Boolean = processSupervisor.isStartupPending()

    /** 用户发起的启动请求：递增代际并返回本次启动的代际号。 */
    fun beginStartRequest(): Long = processSupervisor.beginStartRequest()

    /** 本次启动是否已被取消（准备阶段期间用户点了停止，或有更新的一次启动接管）。 */
    fun isStartCancelled(startedAtGeneration: Long): Boolean =
        processSupervisor.isStartCancelled(startedAtGeneration)

    /** 停止 MC（兼容旧调用方）：优雅停止，最多等 5 秒，超时则强制 destroy。 */
    suspend fun stopMc(): Boolean = processSupervisor.stopMc()

    /** 优雅停止：只向 stdin 发 `stop`，轮询等进程自己退出，不做任何强杀。 */
    suspend fun stopMcGraceful(waitMs: Long = McProcessSupervisor.STOP_GRACE_DEFAULT_MS): Boolean =
        processSupervisor.stopMcGraceful(waitMs)

    /** 强制停止：立刻 `destroyForcibly()` 并清掉残留子进程。 */
    suspend fun forceStopMc(): Boolean = processSupervisor.forceStopMc()

    /** 向 MC 控制台发指令（写入 stdin） */
    fun sendCommand(line: String) = processSupervisor.sendCommand(line)

    /** 有 MC 进程在跑（不限是哪个实例）。 */
    fun isMcRunning(): Boolean = processSupervisor.isMcRunning()

    /** 指定服务器目录的服务端是否正在运行。 */
    fun isMcRunningIn(dirName: String): Boolean = processSupervisor.isMcRunningIn(dirName)

    /** 读取 MC 进程当前真实内存占用（RSS，单位 MB）。 */
    fun mcProcessMemoryMb(): Long = diagnostics.mcProcessMemoryMb()

    fun mcProcessCpuPercent(): Int? = diagnostics.mcProcessCpuPercent()

    fun deviceCpuPercent(): Int? = diagnostics.deviceCpuPercent()

    /**
     * 创建 world 目录快照（zip 打包）。
     * 快照保存到 /home/snapshots/world_yyyyMMdd_HHmmss.zip
     * 创建后按 [maxSnapshots] 清理最旧的快照（0 表示不清理）。
     * 返回快照文件路径，失败返回 null。
     */
    fun createSnapshot(maxSnapshots: Int = 0, dirName: String = "default"): String? =
        paths.createSnapshot(maxSnapshots, dirName)

    companion object {
        /** 宿主服务端目录在 PRoot 来宾里的挂载点。 */
        const val GUEST_SERVER_DIR = "/srv/mineserve"
    }
}
