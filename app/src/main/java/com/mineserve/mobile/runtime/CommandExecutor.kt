package com.mineserve.mobile.runtime

import android.os.FileObserver
import android.util.Log
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

/**
 * 命令执行器（Termux 原生模式，不依赖 proot）：
 *  - 直接用 rootfs 里的 bash 执行命令
 *  - 设置 LD_LIBRARY_PATH 指向 rootfs/lib
 *  - 日志通过文件监视实现（替代 LocalSocket）
 */
class CommandExecutor(
    private val installer: BootstrapInstaller,
    /**
     * 随 APK 打包的共享库目录（nativeLibraryDir）的惰性提供器，用于兜底链接缺失的 Termux 依赖。
     * 延迟到真正执行命令时才求值，避免冷启动主线程扫描 nativeLibraryDir。
     */
    private val extraLibraryDirProvider: () -> String? = { null }
) {
    constructor(
        installer: BootstrapInstaller,
        extraLibraryDir: String?
    ) : this(installer, extraLibraryDirProvider = { extraLibraryDir })

    private val extraLibraryDir: String?
        get() = extraLibraryDirProvider()

    /** 一次带超时的执行结果：退出码 + 输出尾部。 */
    data class ExecResult(val code: Int, val tail: String)

    @Volatile
    private var interactiveInput: java.io.OutputStream? = null

    private val _consoleFlow = MutableSharedFlow<String>(
        replay = 256,
        extraBufferCapacity = 2048
    )
    val consoleFlow: SharedFlow<String> = _consoleFlow.asSharedFlow()

    private var logWatcher: FileObserver? = null
    private var lastLogPos: Long = 0L

    fun emit(line: String) {
        _consoleFlow.tryEmit(line)
    }

    private fun nativeShellBinary(): File? =
        extraLibraryDir?.takeIf { it.isNotBlank() }
            ?.let { File(it, NativeLibraryBundler.SHELL_LIB) }
            ?.takeIf { it.isFile && it.canExecute() }

    private fun isBundledNativeExecutable(path: String): Boolean {
        val dir = extraLibraryDir?.takeIf { it.isNotBlank() } ?: return false
        return runCatching { File(path).canonicalPath.startsWith(File(dir).canonicalPath + File.separator) }
            .getOrDefault(false)
    }

    private fun buildEnvMap(): LinkedHashMap<String, String> {
        val homeRoot = installer.rootDir
        val prefix = homeRoot.absolutePath
        val filesRoot = homeRoot.parentFile ?: homeRoot
        val nativeRuntime = File(filesRoot, "native-runtime")
        val effectivePrefix = if (nativeRuntime.isDirectory) nativeRuntime.absolutePath else prefix
        val fontConf = File(nativeRuntime, "etc/fonts/fonts.conf").takeIf { it.isFile }
            ?: File(homeRoot, "etc/fonts/fonts.conf")
        val tmpDir = File(filesRoot, "cache/tmp").apply { mkdirs() }.absolutePath
        val libPath = buildList {
            if (nativeRuntime.isDirectory) {
                add("${nativeRuntime.absolutePath}/lib")
                add("${nativeRuntime.absolutePath}/usr/lib")
            }
            add("$prefix/lib")
            add("$prefix/usr/lib")
            extraLibraryDir?.let { add(it) }
            add("/system/lib64")
        }.distinct().joinToString(":")
        val pathDirs = buildList {
            if (nativeRuntime.isDirectory) {
                add("${nativeRuntime.absolutePath}/bin")
                add("${nativeRuntime.absolutePath}/usr/bin")
            }
            add("$prefix/bin")
            add("$prefix/usr/bin")
            add("/system/bin")
            add("/system/xbin")
        }.distinct().joinToString(":")
        val tz = runCatching { java.util.TimeZone.getDefault().id }
            .getOrNull()
            ?.takeIf { it.isNotBlank() && it != "GMT" }
        return linkedMapOf<String, String>(
            "HOME" to "$prefix/home",
            "PATH" to pathDirs,
            "TMPDIR" to tmpDir,
            "TEMP" to tmpDir,
            "TMP" to tmpDir,
            "LD_LIBRARY_PATH" to libPath,
            "FONTCONFIG_PATH" to (fontConf.parentFile?.absolutePath ?: "$effectivePrefix/etc/fonts"),
            "FONTCONFIG_FILE" to fontConf.absolutePath,
            "PREFIX" to effectivePrefix,
            "TERM" to "xterm-256color",
            "LANG" to "en_US.UTF-8",
            "COLORTERM" to "true"
        ).apply {
            if (tz != null) put("TZ", tz)
        }
    }

    /** 构建命令执行参数：优先直连 nativeLibraryDir 二进制或原生 libmksh.so，摆脱 app_data_file 执行限制 */
    private fun buildExecCommand(command: List<String>): List<String> {
        val first = command.firstOrNull()
        if (first != null && isBundledNativeExecutable(first)) {
            return command
        }
        val nativeShell = nativeShellBinary()
        val sh = nativeShell?.absolutePath ?: "/system/bin/sh"
        val envMap = buildEnvMap()
        val nativeRuntime = File(installer.rootDir.parentFile, "native-runtime")
        val rcFile = File(nativeRuntime, "etc/minexa.mkshrc").takeIf { it.isFile }
        val rcPrefix = if (nativeShell != null && rcFile != null) ". ${shellQuote(rcFile.absolutePath)}; " else ""
        val envSetup = buildString {
            listOf("PATH", "LD_LIBRARY_PATH", "FONTCONFIG_PATH", "FONTCONFIG_FILE", "PREFIX", "HOME", "TMPDIR", "TEMP", "TMP", "TZ").forEach { key ->
                envMap[key]?.let { value -> append("export ").append(key).append('=').append(shellQuote(value)).append("; ") }
            }
            append(rcPrefix)
        }
        val cmdStr = command.joinToString(" ") { arg ->
            if (isSafeShellWord(arg)) arg else shellQuote(arg)
        }
        return listOf(sh, "-c", envSetup + cmdStr)
    }

    /** 单引号包裹；内部的 `'` 用 `'\''` 转义（POSIX shell 唯一可靠的写法） */
    private fun shellQuote(arg: String): String = "'" + arg.replace("'", "'\\''") + "'"

    /**
     * 参数在 shell 里是否「不含任何特殊含义、可以裸拼」。
     *
     * 旧实现是 4 字符黑名单（只对含空格 / `'` / `"` / `$` 的参数加引号），
     * 而 `;` `&` `|` 反引号 `\n` `>` `(` `*` `~` `#` 在 sh 里也有语义 ——
     * `execOnce("apt", "install", "pkg;id")` 就等于执行了 `id`。
     * MCP 侧当时就是因为这一点，才在上层自建了包名白名单
     * （见 McpToolRunner 的 APT_PACKAGE_RE 注释）；但那只是把防御放在调用方，
     * 任何新增调用点漏校验一次就是任意命令执行。所以这里改成白名单。
     *
     * 允许裸拼的字符：字母数字（含中文，shell 里无特殊含义）与 `_ - . / : = + @ % ,`
     */
    private fun isSafeShellWord(arg: String): Boolean =
        arg.isNotEmpty() && arg.all { it.isLetterOrDigit() || it in "_-./:=+@%," }

    /** 运行时环境变量 */
    fun termuxEnv(): Map<String, String> = buildEnvMap()

    /** 一次性命令，阻塞等待完成 */
    fun execOnce(vararg command: String, env: Map<String, String> = emptyMap()): Int {
        val full = buildExecCommand(command.toList())
        Log.d(TAG, "execOnce: ${full.joinToString(" ").take(200)}")
        val pb = ProcessBuilder(full).apply {
            redirectErrorStream(true)
            // stdin 重定向到 /dev/null，避免 apt-get/dpkg 等命令阻塞等待用户输入
            redirectInput(File("/dev/null"))
            directory(File(installer.rootDir, "home").apply { mkdirs() })
            environment().putAll(termuxEnv())
            env.forEach { (k, v) -> environment()[k] = v }
        }
        val process = pb.start()
        // 确保关闭进程的 stdin（某些情况下 redirectInput 不生效）
        process.outputStream.close()
        BufferedReader(InputStreamReader(process.inputStream)).useLines { seq ->
            seq.forEach { line ->
                _consoleFlow.tryEmit(line)
                // 同时输出到 logcat 便于调试
                Log.d(TAG, "  | $line")
            }
        }
        return process.waitFor()
    }

    /** Execute a setup command with an app-side deadline; coreutils timeout may be unavailable. */
    fun execOnceWithTimeout(
        timeoutMs: Long,
        vararg command: String,
        env: Map<String, String> = emptyMap()
    ): Int = execOnceWithTimeoutCapture(timeoutMs, *command, env = env).code

    /**
     * 同 [execOnceWithTimeout]，但把输出尾部一并带回。
     *
     * 为什么需要：容器里跑的 proot 崩溃时**不会**改变 shell 脚本自己的退出码 ——
     * 脚本被 SIGSEGV 打断后由 proot 的退出码顶上，脚本里精心写的「第几步失败」
     * 就全丢了，Java 侧只看到一个 exit=1。要判断「是不是 proot 自己崩了」
     * 只能看它吐在 stderr 里的 `proot warning: signal 11 ...`。
     *
     * 输出仍照常流进 [consoleFlow]；这里只是额外留一份尾部文本。
     * 只保留尾部若干行：apt 输出可达数千行，而诊断只需要最后那一截。
     */
    fun execOnceWithTimeoutCapture(
        timeoutMs: Long,
        vararg command: String,
        env: Map<String, String> = emptyMap(),
        tailLines: Int = 80
    ): ExecResult {
        val full = buildExecCommand(command.toList())
        Log.d(TAG, "execOnceWithTimeout[$timeoutMs]: ${full.joinToString(" ").take(200)}")
        val tail = ArrayDeque<String>()
        val pb = ProcessBuilder(full).apply {
            redirectErrorStream(true)
            directory(File(installer.rootDir, "home").apply { mkdirs() })
            environment().putAll(termuxEnv())
            env.forEach { (k, v) -> environment()[k] = v }
        }
        val process = pb.start()
        process.outputStream.close()
        val reader = Thread {
            runCatching {
                BufferedReader(InputStreamReader(process.inputStream)).useLines { lines ->
                    lines.forEach { line ->
                        _consoleFlow.tryEmit(line)
                        Log.d(TAG, "  | $line")
                        synchronized(tail) {
                            tail.addLast(line)
                            while (tail.size > tailLines) tail.removeFirst()
                        }
                    }
                }
            }
        }
        reader.start()
        val completed = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!completed) {
            Log.w(TAG, "execOnceWithTimeout: command timed out after ${timeoutMs}ms")
            process.destroy()
            if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
            reader.join(2_000)
            val timedOutText = synchronized(tail) { tail.joinToString("\n") }
            // 超时路径同样要更新 lastTail：调用方（installProotJava、verifyBdsBox64）失败后
            // 读的是 executor.lastTail 做归因，不写就会拿到**上一条**命令的输出，
            // 于是 15 分钟超时可能被报成「apt-get update 失败」甚至「包状态已损坏，
            // 请删除该容器」—— 引导用户删掉一个完好的容器。
            lastTail = timedOutText
            return ExecResult(124, timedOutText)
        }
        reader.join(2_000)
        val text = synchronized(tail) { tail.joinToString("\n") }
        lastTail = text
        return ExecResult(process.exitValue(), text)
    }

    /** 最近一次 [execOnceWithTimeoutCapture] 的输出尾部，供调用方在失败后判定原因。 */
    @Volatile
    var lastTail: String = ""
        private set

    /**
     * 执行命令并把输出逐行回调给 onLine（不进入 consoleFlow，避免与 MC 服务器日志混流）。
     * 供 Termux 终端面板使用；单次执行，输出实时回调。
     */
    fun execWithOutput(
        vararg command: String,
        env: Map<String, String> = emptyMap(),
        onProcessStarted: ((Process) -> Unit)? = null,
        onLine: (String) -> Unit
    ): Int {
        val full = buildExecCommand(command.toList())
        Log.d(TAG, "execWithOutput: ${full.joinToString(" ").take(200)}")
        val pb = ProcessBuilder(full).apply {
            redirectErrorStream(true)
            // 这里**不能** redirectInput(/dev/null)：
            // 一旦把 stdin 重定向到文件，Process.outputStream 就变成 Java 的 null output stream，
            // 写入既不报错也不生效。而下面马上把这个流赋给 interactiveInput、由
            // sendInteractiveInput 往上写——于是用户在终端面板敲的 y/n、read、python 输入
            // 全被静默丢弃，UI 却照常回显「> 输入」，命令永远卡住。
            // 保持 PIPE（默认）才能让交互真正生效。
            directory(File(installer.rootDir, "home").apply { mkdirs() })
            environment().putAll(termuxEnv())
            env.forEach { (k, v) -> environment()[k] = v }
        }
        val process = pb.start()
        onProcessStarted?.invoke(process)
        interactiveInput = process.outputStream
        try {
            BufferedReader(InputStreamReader(process.inputStream)).useLines { seq ->
                seq.forEach(onLine)
            }
            return process.waitFor()
        } catch (e: InterruptedException) {
            destroyProcessTree(process)
            Thread.currentThread().interrupt()
            return 130
        } finally {
            if (interactiveInput === process.outputStream) interactiveInput = null
            runCatching { process.outputStream.close() }
        }
    }

    /**
     * 强制终止子进程及其后代进程树（例如 sh -c 内部派生出的 curl / tar / proot），
     * 防止用户中止或命令超时后残留僵尸下载进程继续占锁或写坏 mods/ 文件。
     */
    fun destroyProcessTree(process: Process) {
        val rootPid = resolveProcessPid(process)
        if (rootPid != null && rootPid > 1) {
            val descendants = collectDescendantPids(rootPid)
            // 先从叶子向根发送 SIGKILL，避免父进程死亡后子进程被 init 收养继续运行
            descendants.asReversed().forEach { pid ->
                runCatching { android.os.Process.killProcess(pid) }
            }
            runCatching { android.os.Process.killProcess(rootPid) }
        }
        runCatching { process.destroyForcibly() }
        runCatching { process.inputStream.close() }
        runCatching { process.errorStream.close() }
        runCatching { process.outputStream.close() }
    }

    private fun resolveProcessPid(process: Process): Int? {
        runCatching {
            val field = process.javaClass.getDeclaredField("pid")
            field.isAccessible = true
            val v = field.get(process)
            if (v is Number) return v.toInt()
        }
        val match = Regex("""\bpid=(\d+)\b""").find(process.toString())
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    private fun collectDescendantPids(rootPid: Int): List<Int> {
        val childrenByParent = HashMap<Int, MutableList<Int>>()
        val procDir = File("/proc")
        val entries = runCatching { procDir.listFiles() }.getOrNull() ?: return emptyList()
        for (entry in entries) {
            val pid = entry.name.toIntOrNull() ?: continue
            val stat = runCatching { File(entry, "stat").readText() }.getOrNull() ?: continue
            val closeParen = stat.lastIndexOf(')')
            if (closeParen < 0 || closeParen + 2 >= stat.length) continue
            val rest = stat.substring(closeParen + 2).trim().split(Regex("\\s+"))
            // /proc/<pid>/stat 在 ") " 之后依次为: state(0) ppid(1) ...
            val ppid = rest.getOrNull(1)?.toIntOrNull() ?: continue
            childrenByParent.getOrPut(ppid) { ArrayList() }.add(pid)
        }
        val result = ArrayList<Int>()
        val queue = ArrayDeque<Int>()
        queue.add(rootPid)
        val visited = HashSet<Int>().apply { add(rootPid) }
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (child in childrenByParent[cur].orEmpty()) {
                if (visited.add(child)) {
                    result.add(child)
                    queue.add(child)
                }
            }
        }
        return result
    }

    fun sendInteractiveInput(input: String): Boolean = runCatching {
        val stream = interactiveInput ?: return false
        stream.write((input + "\n").toByteArray(Charsets.UTF_8))
        stream.flush()
        true
    }.getOrDefault(false)

    /**
     * 后台长期命令（如 tmux new-session -d）。
     * 输出流入 consoleFlow 供 UI 订阅
     */
    fun execStream(tag: String, vararg command: String, env: Map<String, String> = emptyMap()): Process {
        val full = buildExecCommand(command.toList())
        Log.d(TAG, "execStream[$tag]: ${full.joinToString(" ").take(200)}")
        val pb = ProcessBuilder(full).apply {
            redirectErrorStream(true)
            directory(File(installer.rootDir, "home").apply { mkdirs() })
            environment().putAll(termuxEnv())
            env.forEach { (k, v) -> environment()[k] = v }
        }
        val process = pb.start()
        Thread({
            BufferedReader(InputStreamReader(process.inputStream)).use { r ->
                var line = r.readLine()
                while (line != null) {
                    _consoleFlow.tryEmit("[$tag] $line")
                    line = r.readLine()
                }
            }
        }, "exec-$tag-reader").start()
        return process
    }

    /**
     * 启动长驻进程但不启动 reader 线程。
     * 调用方需自行读取 [Process.getInputStream] 并处理输出。
     * 用于 TunnelManager 等需要解析进程输出（提取公网 URL）的场景。
     */
    fun execRaw(tag: String, vararg command: String, env: Map<String, String> = emptyMap()): Process {
        val full = buildExecCommand(command.toList())
        Log.d(TAG, "execRaw[$tag]: ${full.joinToString(" ").take(200)}")
        val pb = ProcessBuilder(full).apply {
            redirectErrorStream(true)
            // stdin 重定向到 /dev/null，防止 ngrok/cloudflared 读 stdin 阻塞
            redirectInput(File("/dev/null"))
            directory(File(installer.rootDir, "home").apply { mkdirs() })
            environment().putAll(termuxEnv())
            env.forEach { (k, v) -> environment()[k] = v }
        }
        return pb.start()
    }

    /**
     * 启动日志文件监视：当 MC 服务器日志文件更新时，读取新行推送到 consoleFlow。
     * 替代之前的 ConsoleSocketServer 方案，更简单可靠。
     */
    fun startLogWatcher(logFile: File) {
        stopLogWatcher()
        if (!logFile.exists()) {
            logFile.parentFile?.mkdirs()
            logFile.createNewFile()
        }
        lastLogPos = logFile.length()

        logWatcher = createLogWatcher(logFile) {
            try {
                val len = logFile.length()
                if (len < lastLogPos) {
                    lastLogPos = 0
                }
                if (len > lastLogPos) {
                    RandomAccessFile(logFile, "r").use { raf ->
                        raf.seek(lastLogPos)
                        val data = ByteArray((len - lastLogPos).toInt())
                        raf.readFully(data)
                        String(data).split("\n").forEach { line ->
                            if (line.isNotBlank()) {
                                _consoleFlow.tryEmit(line)
                            }
                        }
                    }
                    lastLogPos = len
                }
            } catch (e: Exception) {
                Log.w(TAG, "logWatcher error: ${e.message}")
            }
        }
        logWatcher?.startWatching()
        Log.i(TAG, "logWatcher started on ${logFile.absolutePath}")
    }

    fun stopLogWatcher() {
        logWatcher?.stopWatching()
        logWatcher = null
    }

    private fun createLogWatcher(logFile: File, onChanged: () -> Unit): FileObserver {
        val mask = FileObserver.MODIFY or FileObserver.MOVED_TO
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            object : FileObserver(logFile, mask) {
                override fun onEvent(event: Int, path: String?) = onChanged()
            }
        } else {
            @Suppress("DEPRECATION")
            object : FileObserver(logFile.absolutePath, mask) {
                override fun onEvent(event: Int, path: String?) = onChanged()
            }
        }
    }

    companion object { private const val TAG = "CommandExecutor" }
}
