package com.mineserve.mobile.runtime

import java.io.File

/**
 * 递归展开 JVM `@argfile` 参数引用。
 *
 * `liblaunch.so` 直接 `dlopen(libjli.so)` 并调用 `JLI_Launch`，绕过了标准 `bin/java`
 * 对 `@libraries/.../unix_args.txt` 的展开步骤。若不提前展开，JVM 会把 `@路径` 当成
 * 主类名而报 `ClassNotFoundException`。
 */
object JvmArgfileExpander {

    fun expand(args: List<String>, workDir: File): List<String> {
        val result = ArrayList<String>(args.size)
        val visited = HashSet<String>()
        for (arg in args) {
            if (arg.startsWith("@") && arg.length > 1) {
                val target = resolvePath(arg.substring(1), workDir)
                if (target.isFile) {
                    expandFile(target, workDir, result, visited)
                } else {
                    result += arg
                }
            } else {
                result += arg
            }
        }
        return result
    }

    /** 把字符串命令行拆成独立参数（支持引号、行尾/行内反斜杠转义与续行），贴近 JVM `@argfile` 词法规范。 */
    fun splitCommandTokens(commandLine: String): List<String> {
        val tokens = ArrayList<String>()
        val current = StringBuilder()
        var quote: Char? = null
        var hasToken = false
        var escaped = false
        for (ch in commandLine) {
            when {
                escaped -> {
                    val mapped = when (ch) {
                        'n' -> '\n'
                        'r' -> '\r'
                        't' -> '\t'
                        else -> ch
                    }
                    current.append(mapped)
                    hasToken = true
                    escaped = false
                }
                ch == '\\' && quote != '\'' -> {
                    escaped = true
                    hasToken = true
                }
                quote != null -> {
                    if (ch == quote) {
                        quote = null
                    } else {
                        current.append(ch)
                    }
                }
                ch == '\'' || ch == '"' -> {
                    quote = ch
                    hasToken = true
                }
                ch.isWhitespace() -> {
                    if (hasToken || current.isNotEmpty()) {
                        tokens += current.toString()
                        current.setLength(0)
                        hasToken = false
                    }
                }
                else -> {
                    current.append(ch)
                    hasToken = true
                }
            }
        }
        if (escaped) {
            current.append('\\')
        }
        if (hasToken || current.isNotEmpty()) {
            tokens += current.toString()
        }
        return tokens
    }

    private fun expandFile(
        file: File,
        workDir: File,
        out: MutableList<String>,
        visited: MutableSet<String>
    ) {
        val canonical = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
        if (!visited.add(canonical)) return
        val lines = runCatching { file.readLines() }.getOrNull() ?: return
        val logicalLines = joinContinuedLines(lines)
        for (rawLine in logicalLines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            for (token in splitCommandTokens(trimmed)) {
                if (token.startsWith("@") && token.length > 1) {
                    val nested = resolvePath(token.substring(1), workDir)
                    if (nested.isFile) {
                        expandFile(nested, workDir, out, visited)
                    } else {
                        out += token
                    }
                } else {
                    out += token
                }
            }
        }
    }

    private fun joinContinuedLines(lines: List<String>): List<String> {
        val out = ArrayList<String>(lines.size)
        val pending = StringBuilder()
        var continuing = false
        for (line in lines) {
            val part = if (continuing) line.trimStart() else line
            val hasContinuation = hasTrailingUnescapedBackslash(part)
            if (hasContinuation) {
                pending.append(part.substring(0, part.length - 1))
                continuing = true
            } else {
                if (continuing) {
                    pending.append(part)
                    out += pending.toString()
                    pending.setLength(0)
                    continuing = false
                } else {
                    out += part
                }
            }
        }
        if (pending.isNotEmpty()) {
            out += pending.toString()
        }
        return out
    }

    private fun hasTrailingUnescapedBackslash(s: String): Boolean {
        if (!s.endsWith("\\")) return false
        var count = 0
        var i = s.length - 1
        while (i >= 0 && s[i] == '\\') {
            count++
            i--
        }
        return count % 2 == 1
    }

    private fun resolvePath(raw: String, workDir: File): File {
        val f = File(raw)
        return if (f.isAbsolute) f else File(workDir, raw)
    }
}

/**
 * 组装 `liblaunch.so` 直接启动 FCL/Pojav JRE 所需的命令行与环境变量。
 */
data class FclLaunchSpec(
    val executablePath: String,
    val argv: List<String>,
    val env: Map<String, String>
)

internal object FclLaunchSpecBuilder {
    const val LAUNCHER_LIB_NAME = "liblaunch.so"

    fun findLauncherBinary(nativeLibDir: String?): File? {
        if (nativeLibDir.isNullOrBlank()) return null
        val file = File(nativeLibDir, LAUNCHER_LIB_NAME)
        return file.takeIf { it.isFile && it.canExecute() }
    }

    fun findLibJli(jvmHome: File): File? {
        val candidates = listOf(
            File(jvmHome, "lib/jli/libjli.so"),
            File(jvmHome, "lib/aarch64/jli/libjli.so"),
            File(jvmHome, "lib/libjli.so"),
            File(jvmHome, "jre/lib/aarch64/jli/libjli.so")
        )
        return candidates.firstOrNull { it.isFile }
    }

    /**
     * 定位包含 `libjvm.so` 的目录（`lib/server` 等）。
     *
     * OpenJDK `libjli.so` 的 `RequiresSetenv()` 会检查 `LD_LIBRARY_PATH` 是否以
     * `dirname(libjvm.so)` 开头；若不是且路径中又出现了 `lib/server`，它会尝试
     * `execve("$JAVA_HOME/bin/java")` 重设环境变量 —— 在 Android `targetSdk >= 29`
     * 下因 `app_data_file` 禁止 `execve` 而报 `Permission denied`。
     */
    fun findJvmLibDir(jvmHome: File): File? {
        val libSoCandidates = listOf(
            File(jvmHome, "lib/server/libjvm.so"),
            File(jvmHome, "lib/client/libjvm.so"),
            File(jvmHome, "lib/aarch64/server/libjvm.so"),
            File(jvmHome, "lib/aarch64/client/libjvm.so"),
            File(jvmHome, "jre/lib/aarch64/server/libjvm.so"),
            File(jvmHome, "jre/lib/aarch64/client/libjvm.so")
        )
        libSoCandidates.firstOrNull { it.isFile }?.parentFile?.let { return it }
        return listOf(
            File(jvmHome, "lib/server"),
            File(jvmHome, "lib/client"),
            File(jvmHome, "lib/aarch64/server"),
            File(jvmHome, "jre/lib/aarch64/server")
        ).firstOrNull { it.isDirectory }
    }

    fun build(
        launcherBinary: File,
        jvmHome: File,
        nativeLibDir: String,
        serverDir: File,
        tmpDir: File,
        jvmArgs: List<String>,
        baseEnv: Map<String, String>,
        timeZoneId: String?,
        extraLibraryDirs: List<File> = emptyList(),
        extraEnv: Map<String, String> = emptyMap(),
        forceForkLaunchMechanism: Boolean = true
    ): FclLaunchSpec {
        // 统一规范化路径（如 /data/user/0 -> /data/data），与 libjli.so 内
        // GetApplicationHomeFromDll() 的 realpath() 结果保持逐字一致。
        val resolvedHome = runCatching { jvmHome.canonicalFile }.getOrElse { jvmHome }
        val resolvedTmpDir = runCatching { tmpDir.canonicalFile }.getOrElse { tmpDir }
        if (!resolvedTmpDir.isDirectory) {
            resolvedTmpDir.mkdirs()
        }
        val jvmLib = File(resolvedHome, "lib")
        val jvmLibDir = findJvmLibDir(resolvedHome)
        val libJli = findLibJli(resolvedHome)
        val expandedArgs = JvmArgfileExpander.expand(jvmArgs, serverDir)

        val argv = buildList {
            add(launcherBinary.absolutePath)
            add("-XX:ErrorFile=/proc/self/fd/2")
            add("-Djava.io.tmpdir=${resolvedTmpDir.absolutePath}")
            add("-Djna.tmpdir=${resolvedTmpDir.absolutePath}")
            if (expandedArgs.none { it.startsWith("-Dorg.sqlite.tmpdir=") }) {
                add("-Dorg.sqlite.tmpdir=${resolvedTmpDir.absolutePath}")
            }
            if (forceForkLaunchMechanism && expandedArgs.none { it.startsWith("-Djdk.lang.Process.launchMechanism=") }) {
                // targetSdk >= 29 禁止直接 execve app_data_file 里的 lib/jspawnhelper，
                // 改用 FORK 避免模组/插件通过 ProcessBuilder 起子进程时触发 EACCES。
                add("-Djdk.lang.Process.launchMechanism=FORK")
            }
            if (!timeZoneId.isNullOrBlank() && expandedArgs.none { it.startsWith("-Duser.timezone=") }) {
                add("-Duser.timezone=$timeZoneId")
            }
            addAll(expandedArgs)
        }

        val ldLibraryPath = buildList {
            jvmLibDir?.let { add(it.absolutePath) }
            if (jvmLib.isDirectory) add(jvmLib.absolutePath)
            File(jvmLib, "jli").takeIf { it.isDirectory }?.let { add(it.absolutePath) }
            File(jvmLib, "aarch64").takeIf { it.isDirectory }?.let { add(it.absolutePath) }
            File(resolvedHome, "jre/lib/aarch64").takeIf { it.isDirectory }?.let { add(it.absolutePath) }
            extraLibraryDirs
                .map { dir -> runCatching { dir.canonicalFile }.getOrDefault(dir) }
                .filter { it.isDirectory }
                .forEach { add(it.absolutePath) }
            // 允许 libjvm.so dlopen 插件解压到私有 tmpDir 的 .so（如 sqlite-jdbc / JNA）
            if (resolvedTmpDir.isDirectory) add(resolvedTmpDir.absolutePath)
            add("/system/lib64")
        }.distinct().joinToString(":")

        val env = LinkedHashMap(baseEnv)
        env["JAVA_HOME"] = resolvedHome.absolutePath
        env["LD_LIBRARY_PATH"] = ldLibraryPath
        if (libJli != null) {
            env["EC_LIBJLI"] = libJli.absolutePath
        }
        env["FCL_NATIVEDIR"] = nativeLibDir
        env["POJAV_NATIVEDIR"] = nativeLibDir
        env["HOME"] = serverDir.absolutePath
        env["TMPDIR"] = resolvedTmpDir.absolutePath
        env["TERM"] = "xterm-256color"
        env["LANG"] = "en_US.UTF-8"
        if (!timeZoneId.isNullOrBlank()) {
            env["TZ"] = timeZoneId
        }
        env.putAll(extraEnv)
        return FclLaunchSpec(launcherBinary.absolutePath, argv, env)
    }
}
