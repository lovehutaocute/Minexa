package com.mineserve.mobile.runtime

import android.content.Context
import android.util.Log
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.JvmFlavor
import com.mineserve.mobile.data.PhpVersion
import com.mineserve.mobile.data.ServerStorage
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 原生二进制、服务器目录、JDK/PHP 路径解析以及世界快照打包工具。
 */
internal class RuntimePaths(
    context: Context,
    val installer: BootstrapInstaller,
    val fclJre: FclJreInstaller
) {
    val appContext: Context = context.applicationContext

    /** 独立原生运行时根目录（脱离 Termux bootstrap，供纯 Kotlin APT 解包的 JDK/依赖库/字体配置使用）。 */
    val nativeRuntimeDir: File = File(appContext.filesDir, "native-runtime")

    /**
     * 随 APK 打包的原生产物与共享库在设备上的可读路径（nativeLibraryDir）。
     */
    val bundledLibDir: String? by lazy {
        NativeLibraryBundler.nativeLibraryDir(appContext)
    }

    /** 新版统一存储根目录。 */
    val serversDir: File get() = ServerStorage.serversDir(appContext)

    fun bundledExec(name: String): File? =
        bundledLibDir?.takeIf { it.isNotBlank() }
            ?.let { File(it, name) }
            ?.takeIf { it.isFile && it.canExecute() }

    fun nativeProotBinary(): File? = bundledExec(NativeLibraryBundler.PROOT_LIB)

    fun nativeProotLoader(): File? =
        bundledLibDir?.takeIf { it.isNotBlank() }
            ?.let { File(it, NativeLibraryBundler.PROOT_LOADER_LIB) }
            ?.takeIf { it.isFile }

    fun nativePhpLoader(): File? = bundledExec(NativeLibraryBundler.PHP_LOADER_LIB)

    fun nativeShellBinary(): File? = bundledExec(NativeLibraryBundler.SHELL_LIB)

    fun hasNativeShell(): Boolean = nativeShellBinary() != null

    /** 纯解析服务器目录，绝不隐式创建目录。 */
    fun serverDirFor(dirName: String): File =
        ServerStorage.dirFor(appContext, dirName)

    /** 显式创建并返回服务器目录（下载 / 导入 / 还原 / 首次写入专用）。 */
    fun ensureServerDir(dirName: String): File =
        ServerStorage.dirFor(appContext, dirName).apply { if (!isDirectory) mkdirs() }

    fun serverJarFileFor(dirName: String): File =
        File(serverDirFor(dirName), "server.jar").apply { parentFile?.mkdirs() }

    fun serverTmpDirFor(serverDir: File): File {
        val safeName = serverDir.name
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('.')
            .ifBlank { "default" }
        // 必须放在 App 私有内部存储，不能放在 /storage/emulated/0 的 serverDir 内：
        // 共享存储挂载为 noexec 且不在 Android Linker (default) namespace 白名单内，
        // 会导致 SQLite/JNA 等插件解压到 java.io.tmpdir 的 .so 报 dlopen failed。
        val dir = File(appContext.filesDir, "jvm-tmp/$safeName")
        return runCatching { dir.canonicalFile }.getOrElse { dir }
    }

    /**
     * 启动前清理该服务器私有 `jvm-tmp/<safeName>` 中上次强杀残留的临时 `.so`/锁文件，
     * 防止 sqlite-jdbc 等随机 UUID 原生库长期在私有存储累积。
     */
    fun prepareCleanServerTmpDir(serverDir: File): File {
        val dir = serverTmpDirFor(serverDir)
        if (dir.isDirectory) {
            dir.listFiles()?.forEach { child ->
                runCatching { child.deleteRecursively() }
            }
        }
        dir.mkdirs()
        return dir
    }

    fun mcLogFileFor(dirName: String): File? {
        val serverDir = serverDirFor(dirName)
        File(serverDir, "logs/latest.log").takeIf { it.isFile && it.length() > 0L }?.let { return it }
        return File(serverDir, MC_CONSOLE_LOG_NAME).takeIf { it.isFile && it.length() > 0L }
    }

    fun phpRuntimeDirFor(version: PhpVersion): File =
        File(installer.rootDir, "home/${version.runtimeDirName}")

    fun phpBinaryFor(version: PhpVersion): File =
        File(phpRuntimeDirFor(version), "php")

    fun nativeRuntimeLibDirs(): List<File> = listOf(
        File(nativeRuntimeDir, "lib"),
        File(nativeRuntimeDir, "usr/lib"),
        File(installer.rootDir, "lib"),
        File(installer.rootDir, "data/data/com.termux/files/usr/lib"),
        File(installer.rootDir, "usr/lib")
    ).filter { it.isDirectory }

    fun nativeFontConfigFile(): File {
        val nativeConf = File(nativeRuntimeDir, "etc/fonts/fonts.conf")
        val legacyConf = File(installer.rootDir, "etc/fonts/fonts.conf")
        return when {
            nativeConf.isFile -> nativeConf
            legacyConf.isFile -> legacyConf
            else -> nativeConf
        }
    }

    fun ipv6FixLibPath(): String? =
        bundledLibDir?.let { File(it, NativeLibraryBundler.IPV6_FIX_LIB) }
            ?.takeIf { it.isFile }
            ?.absolutePath

    fun javaCandidates(version: JavaVersion): List<String> {
        val prefix = installer.rootDir.absolutePath
        if (version == JavaVersion.Java8) {
            return emptyList()
        }
        return listOf(
            "${nativeRuntimeDir.absolutePath}/lib/jvm/${version.directoryName}",
            "$prefix/lib/jvm/${version.directoryName}",
            "$prefix/data/data/com.termux/files/usr/lib/jvm/${version.directoryName}"
        )
    }

    fun jdkHome(version: JavaVersion): File? =
        javaCandidates(version).map(::File).firstOrNull { it.isDirectory }

    fun jdkLibPath(jvmDir: File): String {
        val resolved = runCatching { jvmDir.canonicalFile }.getOrElse { jvmDir }
        return (listOfNotNull(
            FclLaunchSpecBuilder.findJvmLibDir(resolved)?.absolutePath,
            File(resolved, "lib").absolutePath,
            File(resolved, "lib/jli").takeIf { it.isDirectory }?.absolutePath
        ) + nativeRuntimeLibDirs().map { dir -> runCatching { dir.canonicalFile }.getOrDefault(dir).absolutePath } + "/system/lib64")
            .distinct().joinToString(":")
    }

    fun resolveJavaPath(
        version: JavaVersion? = null,
        vendor: JavaVendor = JavaVendor.Termux,
        onLog: (String) -> Unit = {}
    ): String? {
        if (vendor == JavaVendor.Fcl) {
            val ordered = if (version != null) listOf(version) else JavaVendor.Fcl.versions.reversed()
            return ordered.firstOrNull { fclJre.isInstalled(it) }?.let { fclJre.javaBinary(it).absolutePath }
        }
        if (vendor == JavaVendor.Proot) return null
        val ordered = if (version != null) listOf(version) else JavaVersion.values().sortedByDescending { it.ordinal }
        for (v in ordered) {
            val found = javaCandidates(v).firstOrNull { dir ->
                val root = File(dir)
                FclLaunchSpecBuilder.findLibJli(root) != null || File(root, "bin/java").isFile
            }
            if (found != null) return "$found/bin/java"
        }
        onLog("[startMc] 错误: 未找到 ${version?.displayName ?: "OpenJDK"} 安装目录")
        return null
    }

    fun systemTimeZoneId(): String? =
        runCatching { TimeZone.getDefault().id }
            .getOrNull()
            ?.takeIf { it.isNotBlank() && it != "GMT" }

    fun shellQuote(value: String): String = "'${value.replace("'", "'\\''")}'"

    /** 生成内置 `libmksh.so` (mksh) 启动配置文件，将 `java`/`proot`/`php`/`frpc` 映射到 `nativeLibraryDir`。 */
    fun ensureShellRcFile(
        preferredJavaVersion: JavaVersion? = null,
        preferredJavaVendor: JavaVendor? = null,
        jvmFlavor: JvmFlavor = JvmFlavor.PatchedJdk
    ): File {
        val etcDir = File(nativeRuntimeDir, "etc").apply { mkdirs() }
        val rc = File(etcDir, "minexa.mkshrc")
        val homeDir = File(appContext.filesDir, "home").apply { mkdirs() }
        val tmpDir = File(appContext.cacheDir, "tmp").apply { mkdirs() }
        val fontConf = nativeFontConfigFile()
        val nativeLib = bundledLibDir.orEmpty()

        fun resolveHostJavaHome(ver: JavaVersion, vendor: JavaVendor?): Pair<File, JavaVendor>? = when (vendor) {
            JavaVendor.Fcl -> fclJre.takeIf { it.isInstalled(ver) }
                ?.javaBinary(ver)?.parentFile?.parentFile?.let { it to JavaVendor.Fcl }
            JavaVendor.Termux -> jdkHome(ver)?.takeIf { FclLaunchSpecBuilder.findLibJli(it) != null }
                ?.let { it to JavaVendor.Termux }
            JavaVendor.Proot -> null
            null -> jdkHome(ver)?.takeIf { FclLaunchSpecBuilder.findLibJli(it) != null }?.let { it to JavaVendor.Termux }
                ?: fclJre.takeIf { it.isInstalled(ver) }?.javaBinary(ver)?.parentFile?.parentFile?.let { it to JavaVendor.Fcl }
        }

        val resolvedJava: Pair<File, JavaVendor>? = preferredJavaVersion
            ?.takeIf { it != JavaVersion.Java8 }
            ?.let { v -> resolveHostJavaHome(v, preferredJavaVendor) ?: resolveHostJavaHome(v, null) }
            ?: listOf(JavaVersion.Java25, JavaVersion.Java21, JavaVersion.Java17, JavaVersion.Java11)
                .firstNotNullOfOrNull { v -> resolveHostJavaHome(v, preferredJavaVendor) ?: resolveHostJavaHome(v, null) }

        val javaHomeDir = resolvedJava?.first?.let { dir -> runCatching { dir.canonicalFile }.getOrDefault(dir) }
        val resolvedVendor = resolvedJava?.second
        val bestJdkDir = (preferredJavaVersion
            ?.takeIf { it != JavaVersion.Java8 }
            ?.let { v -> resolveHostJavaHome(v, JavaVendor.Termux)?.first }
            ?: listOf(JavaVersion.Java25, JavaVersion.Java21, JavaVersion.Java17, JavaVersion.Java11)
                .firstNotNullOfOrNull { v -> resolveHostJavaHome(v, JavaVendor.Termux)?.first })
            ?.let { dir -> runCatching { dir.canonicalFile }.getOrDefault(dir) }
        val baseRuntimeLibs = nativeRuntimeLibDirs()
            .map { dir -> runCatching { dir.canonicalFile }.getOrDefault(dir) }
            .joinToString(":") { it.absolutePath }
        val injectIpv6Fix = resolvedVendor != JavaVendor.Fcl && jvmFlavor == JvmFlavor.PatchedJdk
        val phpBin = phpBinaryFor(PhpVersion.Default)
        val phpIni = File(phpBin.parentFile, "php.ini")

        val script = buildString {
            appendLine("# Mineoxa native shell rc (targetSdk 36 / libmksh.so)")
            appendLine("export PREFIX='${nativeRuntimeDir.absolutePath}'")
            appendLine("export HOME='${homeDir.absolutePath}'")
            appendLine("export TMPDIR='${tmpDir.absolutePath}'")
            appendLine("export TEMP='${tmpDir.absolutePath}'")
            appendLine("export TMP='${tmpDir.absolutePath}'")
            appendLine("export MINEXA_NATIVE_LIB='$nativeLib'")
            appendLine("export FONTCONFIG_PATH='${fontConf.parentFile?.absolutePath ?: ""}'")
            appendLine("export FONTCONFIG_FILE='${fontConf.absolutePath}'")
            systemTimeZoneId()?.let { tz -> appendLine("export TZ='$tz'") }
            appendLine("export PATH='${nativeRuntimeDir.absolutePath}/bin:/system/bin:/system/xbin'")
            appendLine("export PS1='\u001b[32mminexa\u001b[0m:\u001b[34m\$PWD\u001b[0m\\$ '")
            if (javaHomeDir != null && nativeLib.isNotEmpty()) {
                appendLine("export JAVA_HOME='${javaHomeDir.absolutePath}'")
                val ipv6Preload = if (injectIpv6Fix) ipv6FixLibPath()?.let { "LD_PRELOAD='$it' " }.orEmpty() else ""
                appendLine(
                    "java() { " +
                        "local _jh=\"\${JAVA_HOME:-${javaHomeDir.absolutePath}}\"; " +
                        "local _jli=''; " +
                        "for _cand in \"\$_jh/lib/jli/libjli.so\" \"\$_jh/lib/aarch64/jli/libjli.so\" \"\$_jh/lib/libjli.so\" \"\$_jh/jre/lib/aarch64/jli/libjli.so\"; do " +
                        "[ -f \"\$_cand\" ] && _jli=\"\$_cand\" && break; done; " +
                        "local _lp=\"\$_jh/lib/server:\$_jh/lib:\$_jh/lib/jli" +
                        (if (baseRuntimeLibs.isNotEmpty()) ":$baseRuntimeLibs" else "") +
                        ":/system/lib64\"; " +
                        "${ipv6Preload}JAVA_HOME=\"\$_jh\" EC_LIBJLI=\"\$_jli\" LD_LIBRARY_PATH=\"\$_lp\" " +
                        "'$nativeLib/${NativeLibraryBundler.LAUNCHER_LIB}' -Djdk.lang.Process.launchMechanism=FORK -Djava.io.tmpdir=\"\${TMPDIR:-${tmpDir.absolutePath}}\" \"\$@\"; }"
                )
            }
            if (bestJdkDir != null && nativeLib.isNotEmpty()) {
                appendLine("export MINEXA_JDK_HOME='${bestJdkDir.absolutePath}'")
                val jdkInvoke = "local _jdk=\"\${JAVA_HOME:-}\"; " +
                    "[ -f \"\$_jdk/bin/javac\" ] || _jdk='${bestJdkDir.absolutePath}'; " +
                    "JAVA_HOME=\"\$_jdk\" java"
                appendLine("javac() { $jdkInvoke -m jdk.compiler/com.sun.tools.javac.Main \"\$@\"; }")
                appendLine("jar() { $jdkInvoke -m jdk.jartool/sun.tools.jar.Main \"\$@\"; }")
                appendLine("javap() { $jdkInvoke -m jdk.jdeps/com.sun.tools.javap.Main \"\$@\"; }")
            }
            if (nativeLib.isNotEmpty()) {
                appendLine(
                    "proot() { PROOT_LOADER='$nativeLib/${NativeLibraryBundler.PROOT_LOADER_LIB}' " +
                        "PROOT_TMP_DIR='${tmpDir.absolutePath}' " +
                        "'$nativeLib/${NativeLibraryBundler.PROOT_LIB}' \"\$@\"; }"
                )
                if (phpBin.isFile) {
                    appendLine(
                        "php() { PHPRC='${phpIni.absolutePath}' " +
                            "'$nativeLib/${NativeLibraryBundler.PHP_LOADER_LIB}' '${phpBin.absolutePath}' \"\$@\"; }"
                    )
                }
            }
            appendLine(
                "apt() { echo \"[Mineoxa] 宿主原生环境已移除 apt/dpkg，请在「依赖与环境管理」界面安装 Java、字体或 PHP；如需 Ubuntu apt 请进入 PRoot 容器执行。\"; return 1; }"
            )
            appendLine("pkg() { apt \"\$@\"; }")
            appendLine("alias apt-get='apt'")
        }
        runCatching { rc.writeText(script) }
        return rc
    }

    /** 创建 world 目录快照（zip 打包），必要时按 [maxSnapshots] 清理最旧的快照。 */
    fun createSnapshot(maxSnapshots: Int = 0, dirName: String = "default"): String? {
        val serverDir = serverDirFor(dirName)
        val worlds = listOf("world", "world_nether", "world_the_end", "worlds")
            .map { File(serverDir, it) }
            .filter { it.isDirectory }
        val snapshotDir = File(installer.rootDir, "home/snapshots").apply { mkdirs() }
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(snapshotDir, "world_$ts.zip")

        if (worlds.isEmpty()) {
            Log.w(TAG, "createSnapshot: world 目录不存在")
            return null
        }
        return try {
            ZipOutputStream(FileOutputStream(outFile)).use { zos ->
                worlds.forEach { root ->
                    root.walkTopDown().forEach { file ->
                        val relPath = file.relativeTo(serverDir).path
                        if (file.isDirectory) {
                            zos.putNextEntry(ZipEntry("$relPath/"))
                            zos.closeEntry()
                        } else {
                            zos.putNextEntry(ZipEntry(relPath))
                            FileInputStream(file).use { it.copyTo(zos) }
                            zos.closeEntry()
                        }
                    }
                }
            }
            Log.i(TAG, "快照已创建: ${outFile.absolutePath} (${outFile.length()} 字节)")
            if (maxSnapshots > 0) {
                cleanupOldSnapshots(snapshotDir, maxSnapshots)
            }
            outFile.absolutePath
        } catch (e: Exception) {
            Log.e(TAG, "createSnapshot failed: ${e.message}", e)
            runCatching { outFile.delete() }
            null
        }
    }

    private fun cleanupOldSnapshots(snapshotDir: File, keepCount: Int) {
        val files = snapshotDir.listFiles { f -> f.isFile && f.name.matches(Regex("world_\\d{8}_\\d{6}\\.zip")) }
            ?: return
        if (files.size <= keepCount) return
        val sorted = files.sortedByDescending { it.name }
        val toDelete = sorted.drop(keepCount)
        var deleted = 0
        for (f in toDelete) {
            try {
                if (f.delete()) deleted++
                else Log.w(TAG, "cleanupOldSnapshots: 删除失败 ${f.name}")
            } catch (e: Exception) {
                Log.w(TAG, "cleanupOldSnapshots: 删除异常 ${f.name}: ${e.message}")
            }
        }
        if (deleted > 0) {
            Log.i(TAG, "cleanupOldSnapshots: 已清理 $deleted 个旧快照（保留 $keepCount 个）")
        }
    }

    companion object {
        private const val TAG = "TermuxRuntime"
        const val MC_CONSOLE_LOG_NAME = "logs/mineserve-console.log"
    }
}
