package com.mineserve.mobile.runtime

import android.os.Build
import android.system.Os
import android.util.Log
import com.mineserve.mobile.data.BdsContainerProfile
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.JvmFlavor
import com.mineserve.mobile.data.ProotContainerProfile
import com.mineserve.mobile.data.ProotDistro
import com.mineserve.mobile.data.isProotGuestRuntime
import com.mineserve.mobile.server.BdsElfDeps
import com.mineserve.mobile.server.BdsRuntime
import com.mineserve.mobile.server.BdsSupport
import com.mineserve.mobile.ui.TerminalContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.OutputStream
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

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
        logger.mcTerminalBuffer.resize(c, r)
        (mcProcess as? PtyProcess)?.resize(c, r)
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
        val homeDir = File(paths.appContext.filesDir, "home").apply { mkdirs() }
        val rcFile = runCatching { paths.ensureShellRcFile() }.getOrNull()
        val nativeSh = paths.nativeShellBinary()
        val bash = File(paths.installer.rootDir, "bin/bash")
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
            put("TMPDIR", File(paths.appContext.cacheDir, "tmp").apply { mkdirs() }.absolutePath)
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
        val proot = paths.nativeProotBinary() ?: return null
        val loader = paths.nativeProotLoader() ?: return null
        val tmpDir = termuxInstaller.tmpDir.apply { mkdirs() }
        val homeDir = termuxInstaller.homeDir.apply { mkdirs() }
        val workspaceDir = File(paths.installer.rootDir, "home").apply { mkdirs() }
        val cmd = ProotCommandBuilder.buildTermuxArgs(
            prootPath = proot.absolutePath,
            usrDir = termuxInstaller.usrDir.absolutePath,
            homeDir = homeDir.absolutePath,
            workspaceDir = workspaceDir.absolutePath,
            timeZoneId = paths.systemTimeZoneId(),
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
        val proot = paths.nativeProotBinary() ?: return null
        val loader = paths.nativeProotLoader() ?: return null
        val template = distro.availableJavaVersions.firstOrNull() ?: return null
        val profile = ProotContainerProfile(distro, template)
        if (!prootManager.repairUbuntuRootfs(profile)) return null

        val rootfs = prootManager.containerRootfs(profile)
        val shm = File(rootfs, "tmp").apply { mkdirs() }
        val resolver = prootManager.prepareUbuntuDns(
            rootfs,
            profile.hostResolvConf(paths.installer.rootDir),
            "${profile.distro.dirName}-resolv.conf"
        )
        val workspaceDir = File(paths.installer.rootDir, "home").apply { mkdirs() }
        val cmd = ProotCommandBuilder.build(
            ProotCommandBuilder.Spec(
                prootPath = proot.absolutePath,
                rootfs = rootfs.absolutePath,
                sharedMemoryPath = shm.absolutePath,
                resolvConfPath = resolver.absolutePath,
                workDir = "/root",
                killOnExit = true,
                sysvipc = true,
                extraBinds = listOf("${workspaceDir.absolutePath}:$GUEST_SERVER_DIR"),
                extraEnv = listOf("TERM=xterm-256color", "COLORTERM=true"),
                includeDebianFrontend = false,
                includeTimeZone = true,
                shellMode = ProotCommandBuilder.ShellMode.COMMAND,
                command = "if [ -x /bin/bash ]; then exec /bin/bash -l -i; else exec /bin/sh -l -i; fi",
                equalsStyle = true
            ),
            timeZoneId = paths.systemTimeZoneId()
        )
        val prootTmp = profile.prootTmpDir(paths.installer.rootDir).apply { mkdirs() }
        val env = LinkedHashMap<String, String>(prootManager.prootEnvironment()).apply {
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
     * 执行 Termux shell 命令，输出逐行回调（Termux 终端面板专用，不与 MC 日志混流）。
     */
    fun execTermux(command: String, onLine: (String) -> Unit): Int {
        val sh = paths.nativeShellBinary()?.absolutePath ?: "/system/bin/sh"
        val rc = runCatching { paths.ensureShellRcFile() }.getOrNull()
        val wrapped = if (rc != null) ". ${paths.shellQuote(rc.absolutePath)}; $command" else command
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
                val proot = paths.nativeProotBinary()?.absolutePath
                val loader = paths.nativeProotLoader()?.absolutePath
                if (proot == null || loader == null) {
                    onLine("[termux] PRoot 原生加载器不可用")
                    126
                } else {
                    val tmpDir = termuxInstaller.tmpDir.apply { mkdirs() }
                    val homeDir = termuxInstaller.homeDir.apply { mkdirs() }
                    val workspaceDir = File(paths.installer.rootDir, "home").apply { mkdirs() }
                    val args = ProotCommandBuilder.buildTermuxArgs(
                        prootPath = proot,
                        usrDir = termuxInstaller.usrDir.absolutePath,
                        homeDir = homeDir.absolutePath,
                        workspaceDir = workspaceDir.absolutePath,
                        timeZoneId = paths.systemTimeZoneId(),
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
            if (profile == null || !prootManager.repairUbuntuRootfs(profile)) {
                onLine("[proot] ${container.distro.displayName} 容器尚未安装或不可用")
                126
            } else {
                val proot = paths.nativeProotBinary()?.absolutePath ?: "proot"
                val rootfs = prootManager.containerRootfs(profile)
                val shm = File(rootfs, "tmp").apply { mkdirs() }
                val resolver = prootManager.prepareUbuntuDns(
                    rootfs,
                    profile.hostResolvConf(paths.installer.rootDir),
                    "${profile.distro.dirName}-resolv.conf"
                )
                val workspaceDir = File(paths.installer.rootDir, "home").apply { mkdirs() }
                val args = ProotCommandBuilder.build(
                    ProotCommandBuilder.Spec(
                        prootPath = proot,
                        rootfs = rootfs.absolutePath,
                        sharedMemoryPath = shm.absolutePath,
                        resolvConfPath = resolver.absolutePath,
                        workDir = "/root",
                        killOnExit = true,
                        sysvipc = true,
                        extraBinds = listOf("${workspaceDir.absolutePath}:$GUEST_SERVER_DIR"),
                        includeDebianFrontend = true,
                        includeTimeZone = true,
                        shellMode = ProotCommandBuilder.ShellMode.LOGIN,
                        command = command,
                        equalsStyle = true
                    ),
                    timeZoneId = paths.systemTimeZoneId()
                )
                executor.execWithOutput(
                    *args.toTypedArray(),
                    env = prootManager.prootEnvironment(),
                    onLine = onLine
                )
            }
        }
    }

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
        val profile = if (javaVendor == JavaVendor.Proot) {
            prootManager.awaitProotProfile(javaVersion)
        } else {
            prootManager.legacyJava8Profile
        }
        if (!prootManager.isContainerJavaReady(profile)) {
            logger.emitLog("[startMc] ${profile.displayName} 运行环境未安装或不完整")
            throw RuntimeException("${profile.displayName} runtime is not ready")
        }
        val guestDir = GUEST_SERVER_DIR
        val guestJar = prootManager.guestJarPath(jarPath, serverDir)
        val guestLaunchArgs = launchArgs?.replace(serverDir.absolutePath, guestDir)
        val isLegacyForgeLaunch = launchArgs?.trim()?.startsWith("-jar") == true &&
            launchArgs.contains("forge-")
        val launchesVerifiedLibraryJar = isLegacyForgeLaunch &&
            launchArgs?.contains("libraries/", ignoreCase = true) == true
        val forgeServerClasspath = if (launchesVerifiedLibraryJar) {
            "forge_jar=\"${'$'}(find libraries/net/minecraftforge/forge -type f -name 'forge-*.jar' -print -quit 2>/dev/null)\"; " +
                "if [ -z \"${'$'}forge_jar\" ]; then echo '[startMc] ${javaVersion.displayName} Forge: launch jar not found in libraries'; exit 1; fi; " +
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
            guestLaunchArgs
        } else if (guestJar.isNotEmpty()) {
            "-jar '$guestJar'"
        } else {
            logger.emitLog(
                "[startMc] 未找到可启动入口：目录里既没有入口 JAR，" +
                    "也没有 unix_args.txt / 启动脚本；请重新下载核心或补充入口文件"
            )
            throw RuntimeException("未找到可启动入口（无入口 JAR，也无 unix_args.txt）")
        }
        val javaBin = profile.guestJavaBinaryCandidates.first()
        val command = "export JAVA_HOME=${profile.javaHomeInGuest}; " +
            "export PATH=\"${profile.javaHomeInGuest}/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin\"; " +
            "export TMPDIR=/tmp; export HOME=/root; export FONTCONFIG_PATH=/etc/fonts; " +
            "cd '$guestDir' && $forgeLibraryRepair$forgeServerClasspath exec $javaBin " +
            "-Djava.io.tmpdir=/tmp " +
            launchCommandBuilder.baseJvmProperties(maxHeapMb) +
            "-Xmx${maxHeapMb}m $javaArguments" + if (appendNogui) " nogui" else ""
        val rootfs = prootManager.containerRootfs(profile)
        val prootTmp = profile.prootTmpDir(paths.installer.rootDir).apply {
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
        val resolver = prootManager.prepareUbuntuDns(
            rootfs,
            profile.hostResolvConf(paths.installer.rootDir),
            "${profile.distro.dirName}-resolv.conf"
        )
        val proot = ProotCommandBuilder.resolveProot(paths.installer.rootDir, paths.bundledLibDir)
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
            timeZoneId = paths.systemTimeZoneId(),
        )
        logger.emitLog("[startMc] ${profile.displayName} PRoot 临时目录: ${prootTmp.absolutePath}")
        Log.i(TAG, "startMc ${profile.displayName} command: $command")
        launchCommandBuilder.assertLaunchCommandComplete(command, "startMcInProot")
        if (isLegacyForgeLaunch) {
            logger.emitLog("[startMc] ${javaVersion.displayName} Forge: validating launch jar from verified library")
        }
        if (launchesVerifiedLibraryJar) {
            logger.emitLog("[startMc] ${javaVersion.displayName} Forge: using ServerLaunchWrapper classpath mode")
        }
        logger.emitLog("[startMc] java 路径: ${profile.displayName} → $javaBin")
        logger.emitLog("[startMc] 正在启动 ${profile.displayName} 服务端...")
        val env = LinkedHashMap(executor.termuxEnv()).apply {
            putAll(prootManager.prootEnvironment())
            put("PROOT_TMP_DIR", prootTmp.absolutePath)
            put("TMPDIR", prootTmp.absolutePath)
        }
        val useDirectProot = paths.nativeProotBinary()?.absolutePath == proot.absolutePath
        return launchManagedServerProcess(
            label = "mc-ubuntu",
            command = if (useDirectProot) shellArgs else listOf(
                "/system/bin/sh",
                "-c",
                ProotCommandBuilder.toShellScript(shellArgs, prootTmp.absolutePath) { paths.shellQuote(it) }
            ),
            env = env,
            serverDir = serverDir,
            logFile = logFile,
            onExit = { code ->
                Log.w(TAG, "${profile.displayName} MC process exited code=$code")
                logger.emitLog("[startMc] ${profile.displayName} 服务端已退出 (exit=$code)")
                onExit(code)
            }
        )
    }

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
        javaVendor: JavaVendor = JavaVendor.Termux
    ): Process = withLaunchLock {
        startMcImpl(jarPath, maxHeapMb, dirName, javaVersion, onExit, launchArgs, appendNogui, jvmFlavor, javaVendor)
    }

    private fun resolveJavaPath(
        version: JavaVersion? = null,
        vendor: JavaVendor = JavaVendor.Termux
    ): String? {
        val resolved = paths.resolveJavaPath(version, vendor)
        if (resolved == null && vendor == JavaVendor.Termux) {
            logger.emitLog("[startMc] 错误: 未找到 ${version?.displayName ?: "OpenJDK"} 安装目录")
        }
        return resolved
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

        reuseLiveMcProcess(dirName)?.let { return it }

        val serverDir = paths.serverDirFor(dirName)
        val logFile = logger.prepareMcLogFile(serverDir)
        diagnostics.killOrphanMcProcess(serverDir)
        logger.lastNativeAbortDiagnostics = null

        if (isProotGuestRuntime(javaVendor, javaVersion)) {
            if (jvmFlavor == JvmFlavor.PatchedJdk) {
                logger.emitLog(
                    "[startMc] 提示: ${javaVersion.displayName} 运行在 proot 容器内，" +
                        "${NativeLibraryBundler.IPV6_FIX_LIB} 无法注入，IPv6 监听仍不可用"
                )
            }
            return startMcInProot(javaVersion, javaVendor, jarPath, maxHeapMb, serverDir, onExit, launchArgs, logFile, appendNogui)
        }

        val javaPath = resolveJavaPath(javaVersion, javaVendor) ?: run {
            logger.emitLog(
                "[startMc] 错误: 找不到 ${javaVendor.logName} 的 ${javaVersion.displayName}，" +
                    "请先在「依赖与环境管理」里安装该运行环境"
            )
            throw RuntimeException("java not found: vendor=$javaVendor version=$javaVersion")
        }
        Log.i(TAG, "startMc: resolved java path = $javaPath")
        logger.emitLog("[startMc] java 路径: $javaPath")
        when (javaVendor) {
            JavaVendor.Fcl -> logger.emitLog(
                "[startMc] JVM 实现: FCL 原生 JRE（自带 IPv6 支持，server-ip 可写 ::）"
            )
            JavaVendor.Termux -> when (jvmFlavor) {
                JvmFlavor.TermuxJdk -> logger.emitLog(
                    "[startMc] JVM 实现: Termux JDK（IPv6 监听不可用，server-ip 请留空或 0.0.0.0）"
                )
                JvmFlavor.PatchedJdk -> logger.emitLog(
                    if (paths.ipv6FixLibPath() != null) {
                        "[startMc] JVM 实现: Termux JDK + IPv6 兼容层（${NativeLibraryBundler.IPV6_FIX_LIB} 已注入）"
                    } else {
                        "[startMc] 警告: 缺少 ${NativeLibraryBundler.IPV6_FIX_LIB}（未随 APK 打包），本次 IPv6 监听不可用"
                    }
                )
            }
            JavaVendor.Proot -> logger.emitLog(
                "[startMc] 警告: PRoot 来源不应走宿主 JVM 分支，请检查启动分派"
            )
        }

        val jvmTmpDir = paths.serverTmpDirFor(serverDir).apply { mkdirs() }
        val nativeAccessArg = if (javaVersion == JavaVersion.Java25) "--enable-native-access=ALL-UNNAMED " else ""
        val trustStoreArgs = if (javaVendor == JavaVendor.Termux) {
            val decision = trustStoreManager.javaTrustStoreDecision(javaVersion)
            if (decision.injected) {
                logger.emitLog("[startMc] 使用并集信任库：${decision.args.joinToString(" ")}")
            } else {
                logger.emitLog("[startMc] 未注入并集信任库：${decision.note}（本次 HTTPS 走 JDK 自带 cacerts）")
            }
            decision.args.joinToString(" ") { "'$it'" }
        } else ""

        val launcherBin = FclLaunchSpecBuilder.findLauncherBinary(paths.bundledLibDir)
            ?: throw RuntimeException("缺少原生 JVM 启动器 (${NativeLibraryBundler.LAUNCHER_LIB})，请重新安装应用")
        val hostJvmHome = if (javaVendor == JavaVendor.Termux) {
            paths.jdkHome(javaVersion) ?: File(javaPath).parentFile?.parentFile
        } else {
            File(javaPath).parentFile?.parentFile
        } ?: throw RuntimeException("无法解析 ${javaVendor.logName} JRE 根目录: $javaPath")
        val rawTokens = buildList {
            if (nativeAccessArg.isNotBlank()) add(nativeAccessArg.trim())
            if (trustStoreArgs.isNotBlank()) {
                addAll(JvmArgfileExpander.splitCommandTokens(trustStoreArgs))
            }
            addAll(JvmArgfileExpander.splitCommandTokens(launchCommandBuilder.baseJvmProperties(maxHeapMb)))
            add("-Xmx${maxHeapMb}m")
            val tail = launchArgs ?: "-jar $jarPath"
            addAll(JvmArgfileExpander.splitCommandTokens(tail))
            if (appendNogui) add("nogui")
        }
        val extraLibDirs = if (javaVendor == JavaVendor.Termux) paths.nativeRuntimeLibDirs() else emptyList()
        val extraEnv = if (javaVendor == JavaVendor.Termux) launchCommandBuilder.buildHostTermuxJvmEnv(jvmFlavor) else emptyMap()
        val spec = FclLaunchSpecBuilder.build(
            launcherBinary = launcherBin,
            jvmHome = hostJvmHome,
            nativeLibDir = paths.bundledLibDir!!,
            serverDir = serverDir,
            tmpDir = jvmTmpDir,
            jvmArgs = rawTokens,
            baseEnv = executor.termuxEnv(),
            timeZoneId = paths.systemTimeZoneId(),
            extraLibraryDirs = extraLibDirs,
            extraEnv = extraEnv
        )
        val envSummary = "[startMc] 启动环境: 来源=${javaVendor.logName} 实现=LibLaunch($jvmFlavor) " +
            "java=${launcherBin.name} jre=${hostJvmHome.name} heaptagfix=内置mallopt " +
            "LD_PRELOAD=${extraEnv["LD_PRELOAD"] ?: "(无)"}"
        logger.lastLaunchEnvSummary = envSummary
        logger.emitLog(envSummary)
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

    /** 用 PocketMine 专用 PHP 运行 PocketMine-MP。 */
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

        val serverDir = paths.serverDirFor(dirName)
        val logFile = logger.prepareMcLogFile(serverDir)
        diagnostics.killOrphanMcProcess(serverDir)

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
        return launchManagedServerProcess(
            label = "php-native",
            command = listOf(phpLoader.absolutePath, phpBinaryPath, File(pharPath).name, "--no-wizard"),
            env = env,
            serverDir = serverDir,
            logFile = logFile,
            onExit = onExit
        )
    }

    /** 启动官方基岩版 BDS。 */
    fun startBds(dirName: String, version: String, onExit: (Int) -> Unit): Process = withLaunchLock {
        startBdsImpl(dirName, version, onExit)
    }

    private fun startBdsImpl(dirName: String, version: String, onExit: (Int) -> Unit): Process {
        Log.i(TAG, "startBds: dirName=$dirName version=$version")
        reuseLiveMcProcess(dirName)?.let { return it }

        val serverDir = paths.serverDirFor(dirName)
        val logFile = logger.prepareMcLogFile(serverDir)
        diagnostics.killOrphanMcProcess(serverDir)

        val entry = File(serverDir, BdsSupport.ENTRY_NAME)
        if (!entry.isFile) throw RuntimeException("BDS 主程序缺失：${entry.absolutePath}")

        val check = BdsSupport.checkLaunch(
            serverDir,
            Build.SUPPORTED_ABIS.toList()
        )
        if (check.needsBox64) {
            return startBdsViaBox64(dirName, version, serverDir, logFile, onExit)
        }

        val cmd = "export PATH='/system/bin:/system/xbin'; " +
            "export LD_LIBRARY_PATH='${serverDir.absolutePath}'; " +
            "export HOME='${paths.installer.rootDir.absolutePath}/home'; " +
            "export TMPDIR='${paths.installer.rootDir.absolutePath}/tmp'; " +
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

    /** BDS 用的容器画像（固定为 Jammy）。 */
    fun bdsContainerProfile(): ProotContainerProfile = BdsContainerProfile

    /** 准备 BDS 用的 glibc 容器（PRoot Ubuntu rootfs + proot 本身）。 */
    suspend fun prepareBdsContainer(
        profile: ProotContainerProfile,
        onProgress: (Int) -> Unit = {}
    ): Boolean = withContext(Dispatchers.IO) {
        prootManager.prepareUbuntuRuntime(profile) { pct -> onProgress(pct) }
    }

    /** 初始化收尾的实测：在容器里真正跑一次 box64。 */
    fun verifyBdsBox64(profile: ProotContainerProfile, bdsRoot: File): String? {
        val guestRoot = BdsRuntime.GUEST_ROOT
        val bind = "${bdsRoot.absolutePath}:$guestRoot"
        val command = "export BOX64_NOBANNER=1; '$guestRoot/box64' -v 2>&1 | grep -qi box64"
        val code = prootManager.runUbuntu(command, 120_000, listOf(bind), profile)
        if (code == 0) return null
        val tail = executor.lastTail.trim().takeLast(300)
        return "容器内执行 box64 失败（exit=$code）" + if (tail.isBlank()) "" else "：$tail"
    }

    /** 在容器里用 box64 启动 BDS。 */
    private fun startBdsViaBox64(
        dirName: String,
        version: String,
        serverDir: File,
        logFile: File,
        onExit: (Int) -> Unit
    ): Process {
        val profile = bdsContainerProfile()
        val prefix = paths.installer.rootDir
        val box64 = BdsRuntime.box64Binary(prefix)
        if (!box64.isFile) {
            throw RuntimeException(
                "BDS 专属运行环境未初始化。请先到「依赖与环境管理 → BDS」点「初始化环境」"
            )
        }
        if (!prootManager.containerRootfsReady(profile)) {
            throw RuntimeException(
                "BDS 运行环境所需的 ${profile.distro.displayName} 容器已不存在。" +
                    "请到「依赖与环境管理 → BDS」重新初始化"
            )
        }
        logger.emitLog("[bds] 正在准备可执行副本（公共存储不可执行，需复制到应用私有目录）")
        var lastPercent = -1
        val payload = BdsRuntime.stageEntry(
            serverDir = serverDir,
            version = version,
            payloadDir = BdsRuntime.payloadDir(prefix, version)
        ) { done, total ->
            if (total > 0) {
                val percent = (done * 100 / total).toInt()
                if (percent / 10 != lastPercent / 10) {
                    lastPercent = percent
                    logger.emitLog("[bds] 复制 bedrock_server $percent%")
                }
            }
        }
        val runDir = BdsRuntime.runDir(prefix, dirName)
        BdsRuntime.prepareRunDir(
            serverDir = serverDir,
            runDir = runDir,
            payloadEntry = payload,
            guestServerDir = GUEST_SERVER_DIR
        )

        val aliases = runCatching {
            val rootfsHost = prootManager.containerRootfs(profile)
            BdsElfDeps.repairAliases(
                entry = File(runDir, BdsRuntime.ENTRY_NAME),
                runDir = runDir,
                guestRunDir = "${BdsRuntime.GUEST_ROOT}/run/$dirName",
                searchDirs = listOf(
                    "/usr/lib/x86_64-linux-gnu",
                    "/lib/x86_64-linux-gnu",
                    "/usr/lib"
                ).map { guest ->
                    BdsElfDeps.LibDir(File(rootfsHost, guest.trimStart('/')), guest)
                } + listOf(
                    BdsElfDeps.LibDir(
                        serverDir,
                        GUEST_SERVER_DIR
                    )
                )
            )
        }.getOrDefault(emptyList())
        aliases.forEach { (alias, real) ->
            logger.emitLog("[bds] 兼容别名：$alias → $real（包内 SONAME 与文件名不一致）")
        }

        val missingDeps = runCatching {
            BdsElfDeps.missingNeeded(
                File(runDir, BdsRuntime.ENTRY_NAME),
                listOf(
                    runDir,
                    serverDir,
                    BdsRuntime.x86LibDir(prefix)
                )
            )
        }.getOrDefault(emptyList())
        if (missingDeps.isNotEmpty()) {
            logger.emitLog(
                "[bds] 注意：该版本还需 x86_64 运行库 ${missingDeps.joinToString()}；" +
                    "回到「BDS 运行环境」点「重新初始化」会自动联网补齐"
            )
        }

        val guestBox64 = "${BdsRuntime.GUEST_ROOT}/box64"
        val guestEntry = "${BdsRuntime.GUEST_ROOT}/run/$dirName/${BdsRuntime.ENTRY_NAME}"
        val guestLibs = "${BdsRuntime.GUEST_ROOT}/x86libs"
        val rcFile = BdsRuntime.box64rcFile(prefix)
        val rcExport = if (rcFile.isFile) {
            "export BOX64_RCFILE='${BdsRuntime.GUEST_ROOT}/${rcFile.name}'; "
        } else ""
        val libExport = "export BOX64_LD_LIBRARY_PATH='$guestLibs:$GUEST_SERVER_DIR:" +
            "${BdsRuntime.GUEST_ROOT}/run/$dirName" +
            ":/usr/lib/x86_64-linux-gnu:/lib/x86_64-linux-gnu'; "
        val command = libExport +
            "export BOX64_NOBANNER=1; " +
            rcExport +
            "cd '$GUEST_SERVER_DIR' && exec '$guestBox64' '$guestEntry'"

        val rootfs = prootManager.containerRootfs(profile)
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
        val resolver = prootManager.prepareUbuntuDns(
            rootfs,
            profile.hostResolvConf(prefix),
            "${profile.distro.dirName}-resolv.conf"
        )
        val caCount = BdsRuntime.ensureGuestCaBundle(rootfs)
        when {
            caCount > 0 -> logger.emitLog("[bds] 已为容器补入 $caCount 个 CA 根证书（在线模式需要）")
            caCount == 0 -> logger.emitLog("[bds] 警告：容器缺 CA 根证书且未能补入，在线模式会连不上微软服务")
        }
        val caEnv = if (BdsRuntime.guestCaBundle(rootfs).isFile) {
            listOf(
                "SSL_CERT_FILE=/etc/ssl/certs/ca-certificates.crt",
                "CURL_CA_BUNDLE=/etc/ssl/certs/ca-certificates.crt",
                "SSL_CERT_DIR=/etc/ssl/certs"
            )
        } else emptyList()
        val proot = ProotCommandBuilder.resolveProot(prefix, paths.bundledLibDir)
        val bdsRoot = BdsRuntime.rootDir(prefix)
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
                    "${bdsRoot.absolutePath}:${BdsRuntime.GUEST_ROOT}",
                    "${serverDir.absolutePath}:$GUEST_SERVER_DIR",
                ),
                extraEnv = caEnv,
                includeDebianFrontend = true,
                includeTimeZone = true,
                shellMode = ProotCommandBuilder.ShellMode.LOGIN,
                command = command,
                equalsStyle = false,
            ),
            timeZoneId = paths.systemTimeZoneId(),
        )
        launchCommandBuilder.assertLaunchCommandComplete(command, "startBdsViaBox64", requireLauncherMarker = false)
        Log.i(TAG, "startBdsViaBox64 command: $command")
        logger.emitLog("[bds] 正在以 box64 转译启动 BDS ${version}（首次启动较慢，转译执行性能低于原生）")
        logger.emitLog("[bds] 若见到 box64 的 Loading needed libs 提示可忽略，以出现 Starting Server 为准")
        val env = LinkedHashMap(executor.termuxEnv()).apply {
            putAll(prootManager.prootEnvironment())
            put("PROOT_TMP_DIR", prootTmp.absolutePath)
            put("TMPDIR", prootTmp.absolutePath)
        }
        val useDirectProot = paths.nativeProotBinary()?.absolutePath == proot.absolutePath
        return launchManagedServerProcess(
            label = "bds-box64",
            command = if (useDirectProot) shellArgs else listOf(
                "/system/bin/sh",
                "-c",
                ProotCommandBuilder.toShellScript(shellArgs, prootTmp.absolutePath) { paths.shellQuote(it) }
            ),
            env = env,
            serverDir = serverDir,
            logFile = logFile,
            watchBdsQuitGuard = true,
            onExit = onExit
        )
    }

    /** 在 BDS 用的同一个 PRoot 容器里做一次出网自检。 */
    suspend fun probeBdsNetwork(dirName: String?): List<String> = withContext(Dispatchers.IO) {
        val profile = bdsContainerProfile()
        val prefix = paths.installer.rootDir
        val rootfs = prootManager.containerRootfs(profile)
        if (!prootManager.containerRootfsReady(profile)) {
            return@withContext listOf("容器未就绪：请先在「依赖与环境管理 → BDS」初始化环境")
        }
        val proot = paths.nativeProotBinary()
            ?: listOf(File(prefix, "bin/proot"), File(prefix, "usr/bin/proot"))
                .firstOrNull { it.isFile && it.canExecute() }
            ?: return@withContext listOf("proot 不可用：请重新初始化 BDS 环境")

        val prootTmp = profile.prootTmpDir(prefix).apply { mkdirs() }
        val sharedMemory = File(rootfs, "tmp").apply { mkdirs() }
        val resolver = prootManager.prepareUbuntuDns(
            rootfs,
            profile.hostResolvConf(prefix),
            "${profile.distro.dirName}-resolv.conf"
        )
        val caPems = BdsRuntime.ensureGuestCaBundle(rootfs)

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

        val conditionalBinds = buildList {
            dirName?.let { name ->
                val serverDir = paths.serverDirFor(name)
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
                includeDebianFrontend = false,
                includeTimeZone = false,
                shellMode = ProotCommandBuilder.ShellMode.LOGIN,
                command = script,
                equalsStyle = false,
            ),
            timeZoneId = null,
        )

        val process = try {
            val useDirect = paths.nativeProotBinary()?.absolutePath == proot.absolutePath
            val cmdList = if (useDirect) args else listOf(
                "/system/bin/sh", "-c",
                ProotCommandBuilder.toShellScript(args, prootTmp.absolutePath) { paths.shellQuote(it) }
            )
            ProcessBuilder(cmdList).apply {
                redirectErrorStream(true)
                environment().putAll(executor.termuxEnv())
                environment().putAll(prootManager.prootEnvironment())
                environment()["PROOT_TMP_DIR"] = prootTmp.absolutePath
                environment()["TMPDIR"] = prootTmp.absolutePath
            }.start()
        } catch (e: Exception) {
            return@withContext listOf("自检启动失败：${e.message}")
        }

        val lines = Collections.synchronizedList(mutableListOf<String>())
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().forEachLine { line ->
                    if (line.isNotBlank()) lines.add(line.trim())
                }
            }
        }.apply { isDaemon = true; start() }

        val finished = runCatching {
            process.waitFor(120, TimeUnit.SECONDS)
        }.getOrDefault(false)
        if (!finished) {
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
        for (host in TLS_PROBE_HOSTS) {
            val result = probeTlsHandshake(host)
            out += if (result == "ok") "TLS ok: $host" else "TLS 失败: $host（$result）"
        }
        out.toList()
    }

    /** 对单个域名做一次真实的 TLS 握手（带 SNI），返回 "ok" 或失败原因 */
    private fun probeTlsHandshake(host: String, timeoutMs: Int = 8000): String {
        val socket = try {
            (SSLSocketFactory.getDefault().createSocket()) as SSLSocket
        } catch (e: Exception) {
            return "无法创建 TLS 套接字：${e.message}"
        }
        return try {
            socket.soTimeout = timeoutMs
            socket.connect(InetSocketAddress(host, 443), timeoutMs)
            socket.sslParameters = socket.sslParameters.apply {
                serverNames = listOf(SNIHostName(host))
            }
            socket.startHandshake()
            "ok"
        } catch (e: Exception) {
            (e.message ?: e.javaClass.simpleName).take(80)
        } finally {
            runCatching { socket.close() }
        }
    }

    /** 使用完全自定义命令启动 MC 服务端。 */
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

        val serverDir = paths.serverDirFor(dirName)
        val logFile = logger.prepareMcLogFile(serverDir)
        diagnostics.killOrphanMcProcess(serverDir)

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
        val proc = mcProcess ?: return@withContext true
        val serverDir = mcServerDir
        if (!proc.isAlive) {
            if (clearMcProcessIfCurrent(proc)) diagnostics.killOrphanMcProcess(serverDir)
            return@withContext true
        }
        try {
            mcStdin?.write("stop\n".toByteArray())
            mcStdin?.flush()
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
        val proc = mcProcess
        val serverDir = mcServerDir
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
        private const val GUEST_SERVER_DIR = TermuxRuntime.GUEST_SERVER_DIR
        internal const val STOP_GRACE_DEFAULT_MS = 180_000L
        private const val STOP_GRACE_FALLBACK_MS = 5_000L
        private const val STOP_FORCE_WAIT_MS = 3_000L
        private const val START_IN_FLIGHT_MAX_MS = 15 * 60_000L
        private const val STARTUP_GRACE_MS = 6_000L

        /** 在线模式启动时 BDS 一定会碰的四个域名 */
        private val TLS_PROBE_HOSTS = listOf(
            "api.minecraftservices.com",
            "user.auth.xboxlive.com",
            "xsts.auth.xboxlive.com",
            "multiplayer.minecraft.net"
        )
    }
}
