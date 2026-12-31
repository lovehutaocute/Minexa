package com.mineserve.mobile.runtime

import android.os.Build
import android.util.Log
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.JvmFlavor
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 移动端 JVM 自动优化项。
 */
enum class MobileJvmOptimization(
    val jvmArg: String,
    val logTag: String
) {
    /** JEP 519：Java 25 紧凑对象头，降低堆对象头开销约 10%-20% */
    CompactObjectHeaders("-XX:+UseCompactObjectHeaders", "CompactObjectHeaders(Java25)"),
    /** 规避 Android 13 及以下部分内核/存储栈中 ZIP mmap 引发的 SIGBUS 闪退 */
    DisableZipMmap("-Dsun.zip.disableMemoryMapping=true", "DisableZipMmap(Android<14)")
}

/**
 * 计算在当前 Java 版本、Android API 级别及用户启动参数下实际应注入的移动端 JVM 优化项。
 * 若用户已在启动参数中显式指定同名参数，则尊重用户设置不重复冲突。
 */
fun activeMobileJvmOptimizations(
    javaVersion: JavaVersion?,
    sdkInt: Int = Build.VERSION.SDK_INT,
    enabled: Boolean = true,
    userLaunchArgs: String? = null
): List<MobileJvmOptimization> {
    if (!enabled) return emptyList()
    val custom = userLaunchArgs.orEmpty()
    val result = mutableListOf<MobileJvmOptimization>()
    if (javaVersion == JavaVersion.Java25 &&
        !custom.contains("UseCompactObjectHeaders", ignoreCase = true)
    ) {
        result += MobileJvmOptimization.CompactObjectHeaders
    }
    if (sdkInt in 1 until 34 &&
        !custom.contains("sun.zip.disableMemoryMapping", ignoreCase = true)
    ) {
        result += MobileJvmOptimization.DisableZipMmap
    }
    return result
}

/**
 * JVM 启动参数、`LD_PRELOAD` 环境变量及命令行完整性校验构造器。
 */
internal class JvmLaunchCommandBuilder(
    private val paths: RuntimePaths,
    private val logger: RuntimeSessionLogger
) {
    private val heapTagFixWarned = AtomicBoolean(false)

    fun preloadEnv(jvmFlavor: JvmFlavor, vendor: JavaVendor): String =
        preloadExportFragment(preloadLibs(jvmFlavor, vendor))

    fun preloadLibs(jvmFlavor: JvmFlavor, vendor: JavaVendor): List<String> {
        val libs = mutableListOf<String>()
        heapTagLibPath()?.let { libs += it }
        if (vendor == JavaVendor.Termux && jvmFlavor == JvmFlavor.PatchedJdk) {
            paths.ipv6FixLibPath()?.let { libs += it }
        }
        return libs
    }

    fun heapTagLibPath(): String? {
        val lib = paths.bundledLibDir?.let { File(it, NativeLibraryBundler.HEAP_TAG_FIX_LIB) }
        if (lib == null || !lib.isFile) {
            if (heapTagFixWarned.compareAndSet(false, true)) {
                logger.emitLog("[startMc] 提示: ${NativeLibraryBundler.HEAP_TAG_FIX_LIB} 不可用，将不关闭堆指针标签（可能多占内存）")
            }
            return null
        }
        return lib.absolutePath
    }

    fun buildHostTermuxJvmEnv(jvmFlavor: JvmFlavor): Map<String, String> = buildMap {
        val fontConf = paths.nativeFontConfigFile()
        put("FONTCONFIG_PATH", fontConf.parentFile?.absolutePath ?: File(paths.nativeRuntimeDir, "etc/fonts").absolutePath)
        put("FONTCONFIG_FILE", fontConf.absolutePath)
        val preloads = preloadLibs(jvmFlavor, JavaVendor.Termux)
        if (preloads.isNotEmpty()) {
            put("LD_PRELOAD", preloads.joinToString(":"))
        }
    }

    fun buildHostFclJvmEnv(jvmFlavor: JvmFlavor): Map<String, String> = buildMap {
        val preloads = preloadLibs(jvmFlavor, JavaVendor.Fcl)
        if (preloads.isNotEmpty()) {
            put("LD_PRELOAD", preloads.joinToString(":"))
        }
    }

    fun assertLaunchCommandComplete(
        command: String,
        tag: String,
        requireExecPrefix: Boolean = true,
        requireLauncherMarker: Boolean = true
    ) {
        val problems = launchCommandProblems(command, requireExecPrefix, requireLauncherMarker)
        if (problems.isEmpty()) return

        val detail = problems.joinToString("；")
        logger.emitLog("[startMc] 启动命令不完整（$tag）：$detail")
        logger.emitLog("[startMc] 实际命令: $command")
        Log.e(TAG, "launch command incomplete ($tag): $detail\ncommand=$command")
        throw RuntimeException("启动命令不完整（$tag）：$detail。请反馈此问题，日志中已记录完整命令。")
    }

    fun baseJvmProperties(
        maxHeapMb: Int,
        javaVersion: JavaVersion? = null,
        sdkInt: Int = Build.VERSION.SDK_INT,
        mobileOptimizationsEnabled: Boolean = true,
        userLaunchArgs: String? = null
    ): String = buildString {
        append("-Djava.awt.headless=true ")
        paths.systemTimeZoneId()?.let { append("-Duser.timezone=$it ") }
        append("-Dio.netty.transport.noNative=true ")
        append("-Dio.netty.transport.epoll.enabled=false ")
        append("-Dio.netty.transport.kqueue.enabled=false ")
        append("-Dorg.jline.terminal.providers=exec,jni,ffi ")
        append(memoryFootprintArgs(maxHeapMb))
        activeMobileJvmOptimizations(
            javaVersion = javaVersion,
            sdkInt = sdkInt,
            enabled = mobileOptimizationsEnabled,
            userLaunchArgs = userLaunchArgs
        ).forEach { opt ->
            append(opt.jvmArg).append(' ')
        }
        append("-Doshi.os.linux.allowudev=false ")
        append("-Doshi.os.linux.allowsystemd=false ")
        append("-Doshi.os.linux.filesystem.checknfs=false ")
        append("-Doshi.os.linux.procfs.logwarning=false ")
        append("-Doshi.util.memoizer.expiration=0 ")
    }

    private fun memoryFootprintArgs(maxHeapMb: Int): String = buildString {
        append("-XX:+UseSerialGC ")
        val metaspaceMb = maxOf(METASPACE_FLOOR_MB, maxHeapMb)
        append("-XX:MaxMetaspaceSize=${metaspaceMb}m ")
        append("-XX:ReservedCodeCacheSize=128m ")
        append("-Xss768k ")
    }

    companion object {
        private const val TAG = "TermuxRuntime"
        private const val METASPACE_FLOOR_MB = 768
    }
}

private val ARG_FILE_REFERENCE = Regex("""(^|\s)@[^\s'"]+""")

/**
 * 把若干预加载库拼成**一条** `export LD_PRELOAD='a:b'; ` 片段（空列表返回空串）。
 */
internal fun preloadExportFragment(libs: List<String>): String {
    val cleaned = libs.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (cleaned.isEmpty()) return ""
    return "export LD_PRELOAD='${cleaned.joinToString(":")}'; "
}

/**
 * 把宿主 jar 路径换算成容器内路径（`$guestDir/<相对路径>`）。
 */
internal fun guestJarPathInContainer(jarPath: String, serverDir: File, guestDir: String): String {
    if (jarPath.isBlank()) return ""
    val jar = jarPath.replace('\\', '/')
    val base = serverDir.absolutePath.replace('\\', '/').trimEnd('/')
    val relative = (if (jar.startsWith("$base/")) jar.substring(base.length + 1) else null)
        ?.takeIf { rel -> rel.isNotEmpty() && rel.split('/').none { it == ".." } }
    return "$guestDir/${relative ?: jar.substringAfterLast('/')}"
}

/**
 * 判断拼好的启动命令是否**完整**（纯函数，便于单元测试）；返回问题列表，空表示通过。
 */
internal fun launchCommandProblems(
    command: String,
    requireExecPrefix: Boolean = true,
    requireLauncherMarker: Boolean = true
): List<String> {
    val problems = mutableListOf<String>()
    val tail = command.substringAfterLast("&&").trim()
    if (!command.contains("&&") || tail.isEmpty()) {
        problems += "缺少 'cd … && …' 执行段（拼接时被截断，只剩下环境变量赋值）"
    } else if (requireExecPrefix && !tail.contains("exec ")) {
        problems += "缺少 'exec '（执行段没有要启动的程序，shell 会执行完赋值后直接退出）"
    }
    if (requireLauncherMarker) {
        val hasJar = command.contains("-jar ")
        val hasClasspath = command.contains(" -cp ") || command.contains(" -classpath ")
        val hasArgFile = ARG_FILE_REFERENCE.containsMatchIn(command)
        if (!hasJar && !hasClasspath && !hasArgFile) {
            problems += "缺少 '-jar' / '-cp' / '@参数文件'（看不出要启动哪个服务端）"
        }
    }
    return problems
}

/**
 * 判断一次容器命令的失败是否由 **proot 自己崩溃** 引起。
 */
internal fun isProotCrashSignal(exitCode: Int, output: String?): Boolean {
    if (exitCode == 124) return false
    if (exitCode in PROOT_SIGNAL_EXIT_CODES) return true
    val text = output ?: return false
    return PROOT_CRASH_MARKERS.any { text.contains(it) }
}

private val PROOT_SIGNAL_EXIT_CODES = setOf(139, 135, 134, 133, 132)

private val PROOT_CRASH_MARKERS = listOf(
    "signal 11 received from process",
    "signal 7 received from process",
    "signal 6 received from process",
    "Segmentation fault"
)

internal const val CONTAINER_INSTALL_MIN_FREE_MB = 1536

internal const val BDS_RUNTIME_MIN_FREE_MB = 600

internal val REQUIRED_TERMUX_JVM_SHARED_LIBS: List<String> = listOf(
    "libc++_shared.so",
    "libz.so.1",
    "libandroid-shmem.so",
    "libandroid-spawn.so",
    "libiconv.so",
    "libjpeg.so.8",
    "liblcms2.so"
)

internal fun prootInstallFailureMessage(displayName: String, exitCode: Int, tail: String?): String {
    if (isProotCrashSignal(exitCode, tail)) {
        return "$displayName 安装失败：proot 在容器里崩溃（signal 11，exit=$exitCode），" +
            "已自动尝试全部兼容模式仍失败。可改用 Pojav JRE 的同一版本，或更换发行版后重试"
    }
    val text = tail.orEmpty()
    val detail = when {
        text.contains("容器内的包状态已损坏") || text.contains("记录为已安装但 java 文件缺失") ->
            "$displayName 安装失败：容器里这个 JDK 的记录是「已安装」但文件缺失，" +
                "apt 反复重装都补不回来。请删除该容器后重新安装（服务器数据不受影响）"
        text.contains("apt-get update 失败") ->
            "$displayName 安装失败：软件源索引下载失败，请检查网络或稍后重试"
        text.contains("与期望版本不符") ->
            "$displayName 安装失败：装上的 java 版本与所选不符，请换一个 Java 版本或修复容器"
        else -> null
    }
    if (detail != null) return detail

    return when (exitCode) {
        11 -> "$displayName 安装失败：容器内的软件包事务停在半完成状态，无法自动恢复（exit=11）。" +
            "请到运行环境里执行一次修复/重置后重试"
        12 -> "$displayName 安装失败：容器内的依赖关系已损坏（exit=12），需要修复运行环境"
        13 -> "$displayName 安装失败：全部软件源均未能完成安装（exit=13），请检查网络后重试"
        124 -> "$displayName 安装失败：安装超时（超过 15 分钟），网络较慢时可稍后重试"
        137 -> "$displayName 安装失败：安装过程被系统终止（exit=137），多是内存/存储不足，清理后重试"
        126 -> "$displayName 无法启动：容器 rootfs 缺少可执行 shell，请修复运行环境"
        else -> "$displayName 校验失败（exit=$exitCode）"
    }
}
