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

    /** 把字符串命令行拆成独立参数（支持单/双引号包裹路径），用于从 launchArgs 转为 argv。 */
    fun splitCommandTokens(commandLine: String): List<String> {
        val tokens = ArrayList<String>()
        val current = StringBuilder()
        var quote: Char? = null
        var hasToken = false
        for (ch in commandLine) {
            when {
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
        for (rawLine in lines) {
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

    fun build(
        launcherBinary: File,
        jvmHome: File,
        nativeLibDir: String,
        serverDir: File,
        tmpDir: File,
        jvmArgs: List<String>,
        baseEnv: Map<String, String>,
        timeZoneId: String?
    ): FclLaunchSpec {
        val jvmLib = File(jvmHome, "lib")
        val libJli = findLibJli(jvmHome)
        val expandedArgs = JvmArgfileExpander.expand(jvmArgs, serverDir)

        val argv = buildList {
            add(launcherBinary.absolutePath)
            add("-XX:ErrorFile=/proc/self/fd/2")
            add("-Djava.io.tmpdir=${tmpDir.absolutePath}")
            add("-Djna.tmpdir=${tmpDir.absolutePath}")
            if (!timeZoneId.isNullOrBlank()) {
                add("-Duser.timezone=$timeZoneId")
            }
            addAll(expandedArgs)
        }

        val ldLibraryPath = listOfNotNull(
            jvmLib.absolutePath,
            File(jvmLib, "server").absolutePath,
            File(jvmLib, "jli").takeIf { it.isDirectory }?.absolutePath,
            "/system/lib64"
        ).joinToString(":")

        val env = LinkedHashMap(baseEnv)
        env["JAVA_HOME"] = jvmHome.absolutePath
        env["LD_LIBRARY_PATH"] = ldLibraryPath
        if (libJli != null) {
            env["EC_LIBJLI"] = libJli.absolutePath
        }
        env["FCL_NATIVEDIR"] = nativeLibDir
        env["POJAV_NATIVEDIR"] = nativeLibDir
        env["HOME"] = serverDir.absolutePath
        env["TMPDIR"] = tmpDir.absolutePath
        env["TERM"] = "xterm-256color"
        env["LANG"] = "en_US.UTF-8"
        if (!timeZoneId.isNullOrBlank()) {
            env["TZ"] = timeZoneId
        }
        return FclLaunchSpec(launcherBinary.absolutePath, argv, env)
    }
}
