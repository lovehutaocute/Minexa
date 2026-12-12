package com.mineserve.mobile.runtime

import com.mineserve.mobile.data.ProotContainerProfile
import com.mineserve.mobile.data.ProotDistro
import com.mineserve.mobile.ui.TerminalContainer
import java.io.File

/**
 * 终端 Shell 与一次性容器命令执行器：
 *  - startContainerInteractiveShell / startInteractiveShell：为终端页拉起 Native / Termux / PRoot 交互式 PTY
 *  - execTermux / execContainerCommand：在指定容器内执行一次性 Shell 命令（无 PTY 降级与面板命令）
 */
internal class TerminalShellLauncher(
    private val paths: RuntimePaths,
    private val termuxInstaller: TermuxBootstrapInstaller,
    private val executor: CommandExecutor,
    private val prootManager: ProotContainerManager
) {
    private data class ProotShellPaths(
        val rootfs: File,
        val shm: File,
        val resolver: File,
        val workspaceDir: File
    )

    private fun prepareProotShellPaths(profile: ProotContainerProfile): ProotShellPaths {
        val rootfs = prootManager.containerRootfs(profile)
        val shm = File(rootfs, "tmp").apply { mkdirs() }
        val resolver = prootManager.prepareUbuntuDns(
            rootfs,
            profile.hostResolvConf(paths.installer.rootDir),
            "${profile.distro.dirName}-resolv.conf"
        )
        val workspaceDir = File(paths.installer.rootDir, "home").apply { mkdirs() }
        return ProotShellPaths(rootfs, shm, resolver, workspaceDir)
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

        val shellPaths = prepareProotShellPaths(profile)
        val extraBinds = buildList {
            add("${shellPaths.workspaceDir.absolutePath}:${TermuxRuntime.GUEST_SERVER_DIR}")
            if (paths.serversDir.isDirectory) add("${paths.serversDir.absolutePath}:/mnt/servers")
        }
        val cmd = ProotCommandBuilder.build(
            ProotCommandBuilder.Spec(
                prootPath = proot.absolutePath,
                rootfs = shellPaths.rootfs.absolutePath,
                sharedMemoryPath = shellPaths.shm.absolutePath,
                resolvConfPath = shellPaths.resolver.absolutePath,
                workDir = "/root",
                killOnExit = true,
                sysvipc = true,
                extraBinds = extraBinds,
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
        return launchPtyShell(
            "proot-${distro.dirName}",
            cmd,
            env,
            shellPaths.workspaceDir,
            cols,
            rows,
            onRawBytes,
            onExit
        )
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
    fun execTermux(
        command: String,
        onProcessStarted: ((Process) -> Unit)? = null,
        onLine: (String) -> Unit
    ): Int {
        val sh = paths.nativeShellBinary()?.absolutePath ?: "/system/bin/sh"
        val rc = runCatching { paths.ensureShellRcFile() }.getOrNull()
        val wrapped = if (rc != null) ". ${paths.shellQuote(rc.absolutePath)}; $command" else command
        return executor.execWithOutput(sh, "-c", wrapped, onProcessStarted = onProcessStarted, onLine = onLine)
    }

    /** 按指定容器执行一次性终端命令（主要供无 PTY 场景降级使用）。 */
    fun execContainerCommand(
        container: TerminalContainer,
        command: String,
        onProcessStarted: ((Process) -> Unit)? = null,
        onLine: (String) -> Unit
    ): Int = when (container) {
        is TerminalContainer.Native -> execTermux(command, onProcessStarted, onLine)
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
                        onProcessStarted = onProcessStarted,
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
                val shellPaths = prepareProotShellPaths(profile)
                val extraBinds = buildList {
                    add("${shellPaths.workspaceDir.absolutePath}:${TermuxRuntime.GUEST_SERVER_DIR}")
                    if (paths.serversDir.isDirectory) add("${paths.serversDir.absolutePath}:/mnt/servers")
                }
                val args = ProotCommandBuilder.build(
                    ProotCommandBuilder.Spec(
                        prootPath = proot,
                        rootfs = shellPaths.rootfs.absolutePath,
                        sharedMemoryPath = shellPaths.shm.absolutePath,
                        resolvConfPath = shellPaths.resolver.absolutePath,
                        workDir = "/root",
                        killOnExit = true,
                        sysvipc = true,
                        extraBinds = extraBinds,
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
                    onProcessStarted = onProcessStarted,
                    onLine = onLine
                )
            }
        }
    }
}
