package com.mineserve.mobile.server

import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.ServerCore
import java.io.File
import java.util.jar.JarFile
import java.util.zip.ZipFile

/**
 * 把 installer 的退出码 + 输出尾部翻译成用户能照着做的原因。
 *
 * 以前只报 `exit=1`：用户拿不到任何方向，只能反复重试或换核心。而 installer 的
 * 失败原因几乎全部写在最后十几行里，且高度集中 —— 证书库、网络、Java 版本、
 * 依赖库、磁盘、包损坏，六类覆盖了绝大多数真实反馈。
 *
 * 只做「关键词 → 一句话」的映射，不改退出码语义：命不中时仍如实报原始退出码。
 * 放在独立文件是为了让启动产物/失败诊断规则保持内聚、便于单测直接覆盖。
 */
internal fun explainInstallerFailure(
    label: String,
    code: Int,
    tail: String,
    timeoutMinutes: Long = 15
): String {
    val base = "$label installer 执行失败 (exit=$code)"
    // 尾部最后一行常是 `Caused by: ...`，直接带给用户，省得他再翻控制台。
    fun tailLastLine(): String? = tail.lineSequence()
        .map { it.trim() }
        .lastOrNull { it.isNotEmpty() && !it.startsWith("at ") && !it.startsWith("...") }
        ?.take(180)
    if (code == 124) {
        val timeoutHint = "$base：安装超时（$timeoutMinutes 分钟内未完成），" +
            "多为依赖库下载卡住。请换网络后重试，或改用 PRoot / Pojav 运行环境。"
        // 124 现在有两个来源：真的跑到单次超时，和「重试总预算耗尽」被归成超时。
        // 后者的尾部里往往写着真正的失败原因（连接被拒、某个库 404），直接丢掉等于不给方向。
        val line = tailLastLine()
        return if (line.isNullOrBlank()) timeoutHint else "$timeoutHint（原始信息：$line）"
    }
    val text = tail.lowercase()
    fun hit(vararg keys: String) = keys.any { text.contains(it.lowercase()) }
    val reason = when {
        hit("trustanchors", "invalidalgorithmparameterexception", "pkix path building") ->
            "Java 证书库（cacerts）为空或损坏，installer 无法完成 HTTPS 握手。" +
                "去「崩溃报告 → 一键修复 Java 证书库」或重装该 Java 版本后重试。"
        hit("unsupported class file major version", "unsupportedclassversionerror") ->
            "所选 Java 版本与 installer 不匹配（类文件版本过高/过低）。" +
                "请在「依赖与环境管理」里切换到该核心要求的 Java 版本后重试。"
        hit("could not connect", "connection reset", "unknownhost", "sockettimeout",
            "connect timed out", "connection timed out", "no route to host") ->
            "无法连接依赖下载源（多为 maven.neoforged.net / maven.minecraftforge.net 被墙）。" +
                "请换网络或代理后重试；NeoForge 建议先确认预下载的依赖库是否全部就绪。"
        // 只认「带 HTTP 语义」的形态。以前裸 `"404"` / `"not found"` 都算命中，
        // 结果 `ClassNotFoundException: ... could not be found`、路径里带 404 的
        // 下载地址都会把「依赖库缺失」误报成「源返回 4xx」，方向就指错了。
        hit("http 404", "http 403", "http 410", "http 429", "http 500", "http 502", "http 503",
            "404 not found", "403 forbidden", "410 gone", "status code 404", "response code: 404") ->
            "依赖下载源返回 4xx/5xx，该文件在源上不存在或源不可用。" +
                "请换网络重试；若始终失败，说明这个版本在当前源上没有构建。"
        hit("outofmemoryerror", "java heap space") ->
            "JVM 内存不足。installer 需要额外堆，请降低其他后台占用或换用内存更充裕的运行环境。"
        hit("invalid or corrupt jarfile", "zip end header not found", "error while opening jar") ->
            "installer 包本身损坏（多半是下载不完整）。请重新下载核心。"
        hit("no space left", "not enough space", "enospc") ->
            "存储空间不足，installer 无法写入依赖库。请清理空间后重试。"
        hit("permission denied", "eacces", "operation not permitted") ->
            "文件权限不足，installer 无法写入服务器目录。请确认存储权限后重试。"
        hit("classnotfoundexception", "noclassdeffounderror", "no such file or directory") ->
            "依赖库缺失（预下载未完成或 installer 自行下载失败）。请换网络重试。"
        else -> null
    }
    if (reason == null) return base
    val lastLine = tailLastLine()
    return if (lastLine.isNullOrBlank()) "$base：$reason" else "$base：$reason（原始信息：$lastLine）"
}

/**
 * Resolve the actual PNX entry point instead of assuming every release is legacy Nukkit.
 *
 * 探测顺序很关键：新版 PNX 把入口放在 `JarStart`，而 `Server` 只是普通业务类
 * （不含 `public static void main`）。若先命中 `Server` 并以它作为主类启动，
 * JVM 会报 "Main method not found in class org.powernukkitx.Server" 并以退出码 1 结束。
 *
 * 因此按「JarStart 优先」排序，并逐个校验候选类确实声明了 main 方法：
 * 1. 有 main → 立即采用；
 * 2. 无 main → 跳过，继续探测下一个候选；
 * 3. 全部无 main → 回退到首个存在的候选类（保持与旧行为兼容，交由 JVM 报错）。
 */
internal fun powerNukkitXMainClass(jarFile: File): String? = runCatching {
    JarFile(jarFile).use { jar ->
        val candidates = listOf(
            "org/powernukkitx/JarStart.class" to "org.powernukkitx.JarStart",
            "org/powernukkitx/Server.class" to "org.powernukkitx.Server",
            "cn/nukkit/JarStart.class" to "cn.nukkit.JarStart",
            "cn/nukkit/Nukkit.class" to "cn.nukkit.Nukkit"
        ).filter { (entry, _) -> jar.getEntry(entry) != null }

        if (candidates.isEmpty()) return@use null

        candidates.firstOrNull { (entry, _) -> jarDeclaresMainMethod(jar, entry) }?.second
            ?: candidates.first().second
    }
}.getOrNull()

/**
 * 判断 jar 内某个 class 条目是否声明了 `public static void main(String[])`。
 *
 * 采用轻量字节码扫描（解析常量池中方法名与方法描述符）而非加载类，
 * 避免在探测阶段触发类初始化或依赖缺失。
 */
private fun jarDeclaresMainMethod(jar: JarFile, classEntry: String): Boolean = runCatching {
    val entry = jar.getEntry(classEntry) ?: return false
    val bytes = jar.getInputStream(entry).use { it.readBytes() }
    // 在常量池中查找"方法名字符串 main"与"方法描述符 ([Ljava/lang/String;)V"同时出现。
    val hasMainName = bytes.containsAscii("main")
    if (!hasMainName) return false
    val hasMainDescriptor = bytes.containsAscii("([Ljava/lang/String;)V")
    // ACC_PUBLIC(0x0001) + ACC_STATIC(0x0009) 的组合在高位字节表现为 0x0009；
    // 精确校验方式访问标志存在，避免把实例方法 main 误判为入口。
    hasMainDescriptor && bytes.containsAscii("\u0000\u0009")
}.getOrDefault(false)

/** 字节序列中是否包含给定 ASCII 串（用于 class 常量池的轻量匹配）。 */
private fun ByteArray.containsAscii(value: String): Boolean {
    val target = value.toByteArray(Charsets.US_ASCII)
    if (target.isEmpty() || target.size > size) return false
    outer@ for (i in 0..(size - target.size)) {
        for (j in target.indices) {
            if (this[i + j] != target[j]) continue@outer
        }
        return true
    }
    return false
}

/** Uses imported Bukkit dependencies when the core JAR is not self-contained. */
internal fun bukkitLaunchArguments(serverDir: File, coreJar: File): String? {
    fun hasClass(jar: File, entry: String): Boolean = runCatching {
        JarFile(jar).use { it.getEntry(entry) != null }
    }.getOrDefault(false)

    if (hasClass(coreJar, "joptsimple/OptionException.class")) return null

    val libraries = listOf("libraries", "lib", "libs")
        .map { File(serverDir, it) }
        .filter(File::isDirectory)
        .flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension.equals("jar", true) }.toList() }
        .distinct()
    if (libraries.none { hasClass(it, "joptsimple/OptionException.class") }) {
        throw RuntimeException("导入的 ${coreJar.name} 缺少 jopt-simple 依赖；请导入包含 libraries 或 lib 目录的完整服务端文件夹")
    }
    val mainClass = runCatching {
        JarFile(coreJar).use { it.manifest?.mainAttributes?.getValue("Main-Class") }
    }.getOrNull()?.takeIf { it.startsWith("org.bukkit.craftbukkit.") }
        ?: "org.bukkit.craftbukkit.Main".takeIf { hasClass(coreJar, "org/bukkit/craftbukkit/Main.class") }
        ?: throw RuntimeException("导入的 ${coreJar.name} 没有可识别的 CraftBukkit 启动入口")
    fun quote(value: String) = "'${value.replace("'", "'\\''")}'"
    return "-cp ${listOf(coreJar).plus(libraries).joinToString(":") { quote(it.absolutePath) }} $mainClass"
}

/**
 * 启动产物的结构冒烟检查：返回失败原因，通过返回 null。
 *
 * 判据刻意宽松 —— 只判断「JVM 有没有可能加载它」：
 *  - 文件存在且有实际内容（>1KB）：挡住 0 字节与半截包；
 *  - jar/zip 能被 `JarFile` 打开：挡住运营商劫持页、CDN 错误响应、截断的 zip；
 *  - 至少有一个 `.class` 或声明了 `Main-Class`：挡住「合法 zip 但内容不对」的空包。
 *
 * 不判断具体主类名：各核心的入口五花八门（paperclip / bundler / craftbukkit / 各种
 * launcher），按名字白名单判会把正常核心误杀，代价远大于收益。
 *
 * `.phar` 是 zip 容器但带 PHP stub，JarFile 未必能解析，只做大小检查。
 */
internal fun coreArchiveSmokeCheck(file: File, isPhar: Boolean): String? {
    if (!file.isFile) return "启动文件缺失（${file.name}），请重新下载"
    val size = file.length()
    if (size <= 1024) return "启动文件不完整（$size 字节），请重新下载"
    if (isPhar) return null
    val ok = runCatching {
        JarFile(file).use { jar ->
            val hasMainClass = jar.manifest?.mainAttributes?.getValue("Main-Class") != null
            hasMainClass || jar.entries().asSequence().any { it.name.endsWith(".class") }
        }
    }.getOrDefault(false)
    return if (ok) null else "启动文件不是有效的 JAR（很可能是错误页或被截断），请重新下载"
}

/** 根据 MC 版本和核心类型推算推荐 Java 主版本。 */
internal fun recommendedJavaForMinecraft(mcVersion: String, core: ServerCore): JavaVersion? {
    if (core == ServerCore.PowerNukkitX || core == ServerCore.Unknown) return null
    val parts = mcVersion.trim().removePrefix("v").split('.').mapNotNull { it.toIntOrNull() }
    if (parts.isEmpty()) return null
    val major = parts[0]
    val minor = parts.getOrNull(1)
    return when {
        major >= 26 -> JavaVersion.Java25
        major == 1 && minor != null && minor >= 21 -> JavaVersion.Java21
        major == 1 && minor != null && minor >= 17 -> JavaVersion.Java17
        major == 1 && minor != null -> JavaVersion.Java8
        else -> null
    }
}

/** Forge 1.16 及更早版本：FML 只支持 Java 8/11，Termux 无 Java 11，只能用 Java 8。 */
internal fun isLegacyForgeMcVersion(mcVersion: String): Boolean {
    val parts = mcVersion.trim().removePrefix("v").split('.').mapNotNull { it.toIntOrNull() }
    val major = parts.getOrNull(0) ?: return false
    val minor = parts.getOrNull(1) ?: return false
    return major == 1 && minor <= 16
}

/**
 * 旧版核心支持的最高 Java 主版本（仅针对明确拒绝高版本 Java 的旧版核心）。
 *
 * - Forge ≤ 1.16：FML 只支持 Java 8 / 11；
 * - Paper / Purpur / Spigot / CraftBukkit ≤ 1.15：Paper 1.12–1.14 最高支持到 Java 13，
 *   1.15 最高支持到 Java 14，使用 Java 17+ 会直接报 `Unsupported Java detected` 退出；
 *   内置枚举中满足上限的版本为 Java 8 / 11；
 * - MC 1.16.5 的 Paper/Spigot 较新构建允许 Java 17，因此不在此收紧。
 */
internal fun maxSupportedJavaForMinecraft(mcVersion: String, core: ServerCore): JavaVersion? {
    val parts = mcVersion.trim().removePrefix("v").split('.').mapNotNull { it.toIntOrNull() }
    val major = parts.getOrNull(0) ?: return null
    val minor = parts.getOrNull(1) ?: return null
    if (major != 1) return null
    return when (core) {
        ServerCore.Forge -> if (minor <= 16) JavaVersion.Java11 else null
        ServerCore.Paper,
        ServerCore.Purpur,
        ServerCore.Spigot,
        ServerCore.CraftBukkit -> if (minor <= 15) JavaVersion.Java11 else null
        else -> null
    }
}

internal fun isLegacyPowerNukkitXVersion(version: String): Boolean =
    version.trim().removePrefix("v").removePrefix("V").contains("-r", ignoreCase = true) ||
        version.trim().endsWith("-PNX", ignoreCase = true)

/** Legacy Maven also publishes an unbundled ~7 MB JAR; it cannot run alone. */
internal fun validateLegacyPowerNukkitXJar(jarFile: File) {
    try {
        JarFile(jarFile).use { jar ->
            val hasEntryPoint = jar.getEntry("cn/nukkit/JarStart.class") != null
            val hasBundledDependency = jar.getEntry("io/netty/channel/Channel.class") != null ||
                jar.getEntry("com/google/gson/Gson.class") != null
            check(hasEntryPoint && hasBundledDependency) {
                "PowerNukkitX Legacy 当前是未打包依赖的普通 JAR（约 7MB），请删除后重新下载；应用将下载 shaded 核心（约 83MB）"
            }
        }
    } catch (e: RuntimeException) {
        throw e
    } catch (e: Exception) {
        throw RuntimeException("无法校验 PowerNukkitX Legacy 核心：${e.message}", e)
    }
}

internal fun updatePowerNukkitXProperties(current: String, port: Int): String {
    fun setProperty(text: String, key: String, value: String): String {
        val line = "$key=$value"
        val pattern = Regex("(?m)^${Regex.escape(key)}=.*$")
        return if (pattern.containsMatchIn(text)) pattern.replace(text, line)
        else "$text${if (text.isNotEmpty() && !text.endsWith("\n")) "\n" else ""}$line\n"
    }
    return setProperty(setProperty(current, "server-port", port.toString()), "allow-shaded", "true")
}

internal fun requireInstallerLaunchArtifacts(core: ServerCore, serverDir: File) {
    val ready = when (core) {
        ServerCore.Forge -> serverDir.walkTopDown().any { it.name == "unix_args.txt" } ||
            serverDir.walkTopDown().any { it.isFile && it.name.startsWith("forge-") && it.name.endsWith(".jar") && !hasForgeInstallerMainClass(it) }
        ServerCore.NeoForge -> File(serverDir, "libraries/net/neoforged/neoforge")
            .walkTopDown().any { it.name == "unix_args.txt" }
        ServerCore.Quilt -> File(serverDir, "quilt-server-launch.jar").isFile
        else -> true
    }
    check(ready) { "${core.displayName} installer 未生成启动文件，请检查安装日志和网络后重试" }
}

/**
 * 旧版 Forge（≤1.16）的可启动 jar：顶层 wrapper（Main-Class=ServerLaunchWrapper，
 * 通过 Class-Path 清单加载 libraries）或 libraries 下的 forge-*-server.jar。
 */
internal fun findLegacyForgeServerJar(serverDir: File, javaVersion: JavaVersion): File? {
    val topLevel = serverDir.listFiles()?.filter { it.isFile } ?: emptyList()
    val libraries = File(serverDir, "libraries/net/minecraftforge/forge")
        .takeIf { it.isDirectory }
        ?.walkTopDown()
        ?.filter { it.isFile }
        ?: emptySequence()
    return (topLevel.asSequence() + libraries)
        .filter { file ->
            file.name.startsWith("forge-") && file.name.endsWith(".jar") &&
                isLegacyForgeServerJar(file, serverDir, javaVersion)
        }
        .maxByOrNull { it.lastModified() }
}

internal fun isLegacyForgeServerJar(file: File, serverDir: File, javaVersion: JavaVersion): Boolean {
    val mainClass = runCatching {
        JarFile(file).use { jar ->
            jar.manifest?.mainAttributes?.getValue("Main-Class")
        }
    }.getOrNull() ?: return false
    if (mainClass.contains("SimpleInstaller", ignoreCase = true)) return false
    return mainClass.contains("ServerLaunchWrapper", ignoreCase = true) ||
        mainClass.contains("FMLServerTweaker", ignoreCase = true) ||
        mainClass.contains("net.minecraftforge.server.ServerMain", ignoreCase = true)
}

internal fun isForgeInstallerJar(file: File, serverDir: File, javaVersion: JavaVersion): Boolean {
    if (hasForgeInstallerMainClass(file)) return true
    return runCatching {
        ZipFile(file).use { zip ->
            zip.getEntry("net/minecraftforge/installer/SimpleInstaller.class") != null
        }
    }.getOrDefault(false)
}

/**
 * 启动产物的结构性冒烟检查，失败时抛异常（调用方负责清理半成品目录）。
 */
internal fun requireDownloadedCoreLaunchable(core: ServerCore, serverDir: File, fileName: String) {
    val file = File(serverDir, fileName)
    val reason = coreArchiveSmokeCheck(file, isPhar = core == ServerCore.PocketMine)
    check(reason == null) { "${core.displayName}：$reason" }
}

internal fun hasForgeInstallerMainClass(file: File): Boolean = runCatching {
    JarFile(file).use { jar ->
        jar.manifest?.mainAttributes?.getValue("Main-Class")
            ?.contains("SimpleInstaller", ignoreCase = true) == true
    }
}.getOrDefault(false)
