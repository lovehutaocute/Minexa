package com.mineserve.mobile.runtime

import android.system.Os
import android.util.Log
import com.mineserve.mobile.data.AptMirror
import com.mineserve.mobile.data.DownloadMirror
import com.mineserve.mobile.data.DownloadPrefs
import com.mineserve.mobile.data.InstallStep
import com.mineserve.mobile.data.JavaRuntime
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.JvmFlavor
import com.mineserve.mobile.data.MirrorUrlResolver
import com.mineserve.mobile.data.ProotDistro
import com.mineserve.mobile.data.PhpVersion
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.StepState
import com.mineserve.mobile.data.StepStatus
import com.mineserve.mobile.data.isProotGuestRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/**
 * 宿主原生运行环境、多来源 Java（Termux APT / FCL / PRoot）、PHP（PocketMine）
 * 与字体依赖的安装、校验、修复、卸载以及宿主一次性 Java 命令执行器。
 *
 * 从 [TermuxRuntime] 拆出，聚合全部包安装与运行时诊断逻辑。
 */
internal class JavaAndPhpInstaller(
    private val paths: RuntimePaths,
    private val termuxInstaller: TermuxBootstrapInstaller,
    private val executor: CommandExecutor,
    private val logger: RuntimeSessionLogger,
    private val launchCommandBuilder: JvmLaunchCommandBuilder,
    private val trustStoreManager: TrustStoreManager,
    private val prootManager: ProotContainerManager,
    private val isReady: () -> Boolean,
    private val isMcRunning: () -> Boolean
) {
    /** 当前生效的 APT 镜像源（与配置同步，不依赖 Termux sources.list 是否存在）。 */
    @Volatile
    var preferredAptMirror: AptMirror = AptMirror.Tuna

    suspend fun installAptPackagesNative(
        packages: List<String>,
        onLog: (String) -> Unit = {}
    ): TermuxAptClient.InstallResult {
        val res = TermuxAptClient.installPackages(
            rootPackages = packages,
            targetDir = paths.nativeRuntimeDir,
            cacheDir = paths.appContext.cacheDir,
            preferredMirror = preferredAptMirror,
            includeTur = packages.any { it.contains("11") },
            excludedDeps = emptySet(),
            onLog = {
                logger.emitLog(it)
                onLog(it)
            }
        )
        runCatching { paths.ensureShellRcFile() }
        return res
    }

    fun ensureJavaReady(): String? {
        val prefix = paths.installer.rootDir.absolutePath
        val binJava = File(prefix, "bin/java")

        if (binJava.exists() && binJava.canExecute()) {
            val isWrapper = try {
                FileInputStream(binJava).use { fis ->
                    val header = ByteArray(14)
                    val read = fis.read(header)
                    read >= 14 && String(header, Charsets.US_ASCII).startsWith("#!/system/bin/sh")
                }
            } catch (_: Exception) { false }
            if (isWrapper) {
                return binJava.absolutePath
            }
            Log.i(TAG, "ensureJavaReady: $prefix/bin/java is old binary, replacing with wrapper")
            binJava.delete()
        }

        fixJavaSymlinks()

        if (binJava.exists() && binJava.canExecute()) {
            return binJava.absolutePath
        }

        val resolved = paths.resolveJavaPath()
        if (resolved == null) {
            logger.emitLog("[startMc] 错误: 未找到 OpenJDK 安装目录")
        }
        return resolved?.takeIf { it != "java" }
    }

    fun isJavaInstalled(
        version: JavaVersion,
        vendor: JavaVendor = JavaVendor.Termux
    ): Boolean = when (vendor) {
        JavaVendor.Fcl -> paths.fclJre.isInstalled(version)
        JavaVendor.Termux -> if (version == JavaVersion.Java8) {
            prootManager.java8UbuntuReady()
        } else {
            paths.javaCandidates(version).any { dirPath ->
                val jvmDir = File(dirPath)
                FclLaunchSpecBuilder.findLibJli(jvmDir) != null ||
                    (File(jvmDir, "bin/java").isFile && File(jvmDir, "lib/libjava.so").isFile)
            }
        }
        JavaVendor.Proot -> ProotDistro.entries.any { distro ->
            distro.profileFor(version)?.let { prootManager.isContainerJavaReady(it) } == true
        }
    }

    fun installedJavaVersions(): Set<JavaVersion> =
        JavaVersion.values().filter { isJavaInstalled(it, JavaVendor.Termux) }.toSet()

    fun installedJavaRuntimes(): Set<JavaRuntime> =
        JavaRuntime.all.filter { isJavaInstalled(it.version, it.vendor) }.toSet()

    suspend fun deleteJava(version: JavaVersion, vendor: JavaVendor = JavaVendor.Termux): Boolean {
        if (isMcRunning()) return false
        if (vendor == JavaVendor.Fcl) return paths.fclJre.delete(version)

        if (vendor == JavaVendor.Proot) {
            val profile = prootManager.awaitProotProfile(version)
            return prootManager.uninstallProotJava(profile)
        }

        if (version == JavaVersion.Java8) {
            val removed = prootManager.deleteProotContainer(ProotDistro.Focal)
            if (removed && installedJavaVersions().isEmpty()) {
                File(paths.installer.rootDir, "bin/java").delete()
            }
            return removed
        }

        val roots: List<File> = paths.javaCandidates(version).map(::File)
        var deleted = false
        roots.forEach { root ->
            if (root.exists()) deleted = root.deleteRecursively() || deleted
        }
        if (deleted && installedJavaVersions().isEmpty()) {
            File(paths.installer.rootDir, "bin/java").delete()
        }
        return deleted
    }

    fun isPhpInstalled(version: PhpVersion = PhpVersion.Default): Boolean =
        paths.phpBinaryFor(version).let { it.isFile && (paths.nativePhpLoader() != null || it.canExecute()) }

    fun installedPhpVersions(): Set<PhpVersion> =
        PhpVersion.entries.filter { isPhpInstalled(it) }.toSet()

    fun installPhp(version: PhpVersion = PhpVersion.Default, onLog: (String) -> Unit = {}): Boolean {
        if (isPhpInstalled(version)) return true
        val runtimeDir = paths.phpRuntimeDirFor(version).apply { mkdirs() }
        onLog("[php] 正在下载 ${version.displayName} 运行环境（Android 原生构建，约 10MB）...")
        val tarball = File(paths.installer.rootDir, "tmp/php-${version.releaseTag}.tar.gz").apply { parentFile?.mkdirs() }
        val releaseTag = "android-php-${version.releaseTag}"
        val mirrors = MirrorUrlResolver.runtimeAssetUrls(
            tag = releaseTag,
            fileName = version.tarballAsset,
            mirror = DownloadPrefs.downloadMirror(),
            extraFallbacks = listOf(
                "https://ghfast.top/https://github.com/ItzxDwi/AndroidPHP/releases/download/${version.releaseTag}/${version.tarballAsset}",
                "https://github.com/ItzxDwi/AndroidPHP/releases/download/${version.releaseTag}/${version.tarballAsset}"
            )
        )
        val expectedSha = RemoteArtifact.githubAssetSha256(
            "Minexa-Assets", "runtime-assets", releaseTag, version.tarballAsset
        ) ?: KNOWN_PHP_SHA256[version.tarballAsset]
        if (expectedSha == null) {
            onLog("[php] 提示：拿不到官方校验值，本次只接受 GitHub 直连来源")
        }
        var downloaded = false
        for (mirror in mirrors) {
            if (!downloadFile(mirror, tarball)) {
                onLog("[php] 镜像下载失败，尝试下一个源...")
                continue
            }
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
        val phpMode = if (paths.nativePhpLoader() != null) 0b100_100_100 else 0b111_101_101
        File(runtimeDir, "php").let { if (it.isFile) runCatching { Os.chmod(it.absolutePath, phpMode) } }
        val ok = isPhpInstalled(version)
        onLog(
            if (ok) "[php] ${version.displayName} 运行环境就绪"
            else "[php] ${version.displayName} 运行环境不完整，请删除 ${version.runtimeDirName} 目录后重试"
        )
        return ok
    }

    private fun phpTarballProblem(tarball: File): String? {
        return try {
            GZIPInputStream(tarball.inputStream().buffered()).use { gzip ->
                TarArchiveInputStream(gzip).use { tar ->
                    var foundBinary = false
                    var entries = 0
                    while (true) {
                        @Suppress("DEPRECATION")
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

    fun deletePhp(version: PhpVersion = PhpVersion.Default): Boolean {
        if (isMcRunning()) return false
        val dir = paths.phpRuntimeDirFor(version)
        return if (dir.exists()) dir.deleteRecursively() else false
    }

    private fun downloadFile(url: String, target: File): Boolean = runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 20_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "Mineoxa/1.0 (Android)")
            if (conn.responseCode !in 200..299) return false
            conn.inputStream.use { input ->
                target.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            }
        } finally {
            conn.disconnect()
        }
        target.length() > 1024
    }.getOrElse { false }

    private fun extractTarGz(tarball: File, destDir: File) {
        GZIPInputStream(tarball.inputStream().buffered()).use { gzip ->
            TarArchiveInputStream(gzip).use { tar ->
                while (true) {
                    @Suppress("DEPRECATION")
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

    fun deleteDependencies(): Int {
        val prefix = paths.installer.rootDir
        val targets = listOf(
            listOf("etc/fonts/fonts.conf"),
            listOf("share/fonts/TTF/DejaVuSans.ttf", "usr/share/fonts/TTF/DejaVuSans.ttf"),
            listOf("var/lib/minexa-apt-installed.tsv")
        )
        var removed = 0
        targets.forEach { relPaths ->
            var hit = false
            relPaths.forEach { rel ->
                val f = File(prefix, rel)
                if (f.exists() && f.delete()) hit = true
                val nf = File(paths.nativeRuntimeDir, rel)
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
        val prefix = paths.installer.rootDir
        fun hasExecutable(vararg relPaths: String) = relPaths.any { path ->
            File(prefix, path).let { it.isFile && it.canExecute() }
        }
        fun hasFontFile(): Boolean = listOf(paths.nativeRuntimeDir, prefix).any { root ->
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
            InstallStep.Fonts -> paths.nativeFontConfigFile().isFile && (hasFontFile() || File("/system/fonts").isDirectory)
            InstallStep.Proot -> (paths.nativeProotBinary() != null && paths.nativeProotLoader() != null) ||
                hasExecutable("bin/proot", "usr/bin/proot")
        }
    }

    fun isCommandInstalled(command: String): Boolean {
        val nativeMapped = when (command) {
            "sh", "bash", "mksh" -> paths.nativeShellBinary() ?: File("/system/bin/sh").takeIf { it.isFile }
            "proot" -> paths.nativeProotBinary()
            "java" -> FclLaunchSpecBuilder.findLauncherBinary(paths.bundledLibDir)
                ?.takeIf { installedJavaRuntimes().any { rt -> rt.vendor != JavaVendor.Proot } }
            "php" -> paths.nativePhpLoader()?.takeIf { isPhpInstalled() }
            "frpc" -> paths.bundledExec(NativeLibraryBundler.FRPC_LOADER_LIB)
            else -> null
        }
        if (nativeMapped != null && nativeMapped.isFile && nativeMapped.canExecute()) return true
        val prefix = paths.installer.rootDir
        return listOf(
            File(paths.nativeRuntimeDir, "bin/$command"),
            File(prefix, "bin/$command"),
            File(prefix, "usr/bin/$command"),
            File(prefix, "data/data/com.termux/files/usr/bin/$command"),
            File("/system/bin/$command")
        ).any { it.isFile && it.canExecute() }
    }

    fun javaRuntimeDiagnostic(
        version: JavaVersion,
        vendor: JavaVendor = JavaVendor.Termux
    ): Pair<Boolean, String> = when (vendor) {
        JavaVendor.Fcl -> {
            val ready = paths.fclJre.isInstalled(version)
            ready to (
                if (ready) "FCL ${version.displayName} runtime is executable"
                else "FCL ${version.displayName} runtime is not installed"
                )
        }
        JavaVendor.Termux -> when (version) {
            JavaVersion.Java8 -> {
                val profile = prootManager.legacyJava8Profile
                val rootfsReady = prootManager.hasUsableUbuntuShell(profile.rootfsDir(paths.installer.rootDir))
                val ready = prootManager.isContainerJavaReady(profile)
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
        JavaVendor.Proot -> {
            val candidates = ProotDistro.entries.mapNotNull { it.profileFor(version) }
            val readyProfile = candidates.firstOrNull { prootManager.isContainerJavaReady(it) }
            when {
                candidates.isEmpty() -> false to
                    "No PRoot distro provides ${version.displayName}"
                readyProfile != null -> true to
                    "${readyProfile.displayName} container has ${readyProfile.aptPackage} ready"
                candidates.none { prootManager.containerRootfsReady(it) } -> false to
                    "${candidates.first().distro.displayName} container rootfs is unavailable"
                else -> false to
                    "${candidates.first().aptPackage} is incomplete or has not passed verification"
            }
        }
    }

    fun fontRuntimeDiagnostic(vendor: JavaVendor, version: JavaVersion): Boolean {
        if (isProotGuestRuntime(vendor, version)) {
            val profile = prootManager.resolveProotProfile(vendor, version)
            if (!prootManager.hasUsableUbuntuShell(profile.rootfsDir(paths.installer.rootDir))) return false
            return prootManager.runUbuntu(
                "test -f /etc/fonts/fonts.conf && test -x /usr/bin/fc-cache",
                15_000,
                profile = profile
            ) == 0
        }
        if (vendor == JavaVendor.Fcl) return true
        return fontRuntimeReady(version)
    }

    fun needsFontRuntime(core: ServerCore): Boolean = core == ServerCore.Forge || core == ServerCore.NeoForge

    fun fontRuntimeReady(version: JavaVersion): Boolean {
        require(!isProotGuestRuntime(JavaVendor.Termux, version)) {
            "$version 走来宾容器链路，字体在容器内；请改用容器内的检查（见 autoRepairRuntime）"
        }
        return paths.nativeFontConfigFile().isFile
    }

    fun repairFontRuntime(): Boolean {
        val conf = runCatching { TermuxAptClient.writeNativeFontConfig(paths.nativeRuntimeDir) }.getOrNull()
        val ready = conf?.isFile == true
        logger.emitLog(if (ready) "[repair] 原生字体配置已就绪 (${conf?.absolutePath})" else "[repair] 原生字体配置生成失败")
        return ready
    }

    suspend fun installFontsNative(onProgress: ((Int) -> Unit)? = null): Boolean {
        val res = TermuxAptClient.installPackages(
            rootPackages = listOf("fontconfig", "ttf-dejavu"),
            targetDir = paths.nativeRuntimeDir,
            cacheDir = paths.appContext.cacheDir,
            preferredMirror = preferredAptMirror,
            includeTur = false,
            excludedDeps = emptySet(),
            onProgress = { pct -> onProgress?.invoke(pct) },
            onLog = { logger.emitLog(it) }
        )
        TermuxAptClient.writeNativeFontConfig(paths.nativeRuntimeDir)
        return res.success
    }

    suspend fun installJava(
        version: JavaVersion,
        vendor: JavaVendor = JavaVendor.Termux,
        onProgress: ((Int) -> Unit)? = null,
        distro: ProotDistro = ProotDistro.Default
    ): Boolean = withContext(Dispatchers.IO) {
        if (vendor == JavaVendor.Fcl) {
            logger.emitLog("[java] 正在安装 FCL ${version.displayName}（下载 .ecpkg 并校验）")
            return@withContext paths.fclJre.install(
                version = version,
                onProgress = { done, total, _ ->
                    onProgress?.invoke((done * 100 / total.coerceAtLeast(1L)).toInt())
                },
                onLog = { logger.emitLog(it) }
            )
        }
        if (isMcRunning()) {
            logger.emitLog("[java] 服务端正在运行，请先停止服务器再安装 ${version.displayName}")
            return@withContext false
        }
        if (vendor == JavaVendor.Proot) {
            if (!isReady()) throw RuntimeException("原生运行环境未初始化")
            val profile = distro.profileFor(version)
            if (profile == null) {
                logger.emitLog(
                    "[proot] ${distro.displayName} 不提供 ${version.displayName}" +
                        "（可选：${distro.availableJavaVersions.joinToString { it.displayName }}）"
                )
                return@withContext false
            }
            return@withContext prootManager.installProotJava(profile, onProgress)
        }
        if (isProotGuestRuntime(vendor, version)) {
            if (!isReady()) throw RuntimeException("原生运行环境未初始化")
            val profile = prootManager.resolveProotProfile(vendor, version)
            return@withContext prootManager.installProotJava(profile, onProgress)
        }
        logger.emitLog("[java] 正在通过原生 APT 客户端安装 ${version.displayName}...")
        val result = TermuxAptClient.installPackages(
            rootPackages = listOf(version.packageName, "ca-certificates-java"),
            targetDir = paths.nativeRuntimeDir,
            cacheDir = paths.appContext.cacheDir,
            preferredMirror = preferredAptMirror,
            includeTur = (version == JavaVersion.Java11),
            excludedDeps = TermuxAptClient.HEADLESS_JDK_EXCLUDED_DEPS,
            onProgress = { pct -> onProgress?.invoke(pct) },
            onLog = { logger.emitLog(it) }
        )
        if (!result.success) {
            logger.emitLog("[java] ${version.displayName} 安装失败：${result.error ?: "请检查网络或切换软件源后重试"}")
            return@withContext false
        }
        runCatching { TermuxAptClient.writeNativeFontConfig(paths.nativeRuntimeDir) }
        val installed = isJavaInstalled(version, JavaVendor.Termux)
        if (installed) {
            runCatching { fixJavaSymlinks(version) }
            logger.emitLog("[java] ${version.displayName} 安装完成（已脱耦 Termux Shell，走 liblaunch.so 启动）")
        } else {
            logger.emitLog("[java] ${version.displayName} 解包完成但未检测到完整 JDK（libjli.so / libjava.so）")
        }
        installed
    }

    fun fclHasUsableCacerts(version: JavaVersion): Boolean {
        val javaBin = paths.fclJre.javaBinary(version)
        val home = javaBin.parentFile?.parentFile ?: return false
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

    fun runHostJavaCommandCapturing(
        vendor: JavaVendor,
        javaVersion: JavaVersion,
        serverDir: File,
        args: List<String>,
        timeoutMs: Long = 900_000,
        jvmFlavor: JvmFlavor = JvmFlavor.PatchedJdk
    ): CommandExecutor.ExecResult {
        val jvmHome: File? = when (vendor) {
            JavaVendor.Fcl -> paths.fclJre.takeIf { it.isInstalled(javaVersion) }
                ?.javaBinary(javaVersion)?.parentFile?.parentFile
            JavaVendor.Termux -> paths.jdkHome(javaVersion)
            JavaVendor.Proot -> null
        }
        if (jvmHome == null || !jvmHome.isDirectory) {
            val msg = "${vendor.logName} ${javaVersion.displayName} 未安装，无法执行命令"
            logger.emitLog("[install] $msg")
            return CommandExecutor.ExecResult(127, msg)
        }
        val jvmTmp = paths.serverTmpDirFor(serverDir).apply { mkdirs() }
        val launcherBin = FclLaunchSpecBuilder.findLauncherBinary(paths.bundledLibDir)
        val extraLibDirs = if (vendor == JavaVendor.Termux) paths.nativeRuntimeLibDirs() else emptyList()
        val extraEnv = if (vendor == JavaVendor.Termux) {
            launchCommandBuilder.buildHostTermuxJvmEnv(jvmFlavor)
        } else {
            emptyMap()
        }
        val pb = if (launcherBin != null) {
            val spec = FclLaunchSpecBuilder.build(
                launcherBinary = launcherBin,
                jvmHome = jvmHome,
                nativeLibDir = paths.bundledLibDir!!,
                serverDir = serverDir,
                tmpDir = jvmTmp,
                jvmArgs = args,
                baseEnv = System.getenv(),
                timeZoneId = paths.systemTimeZoneId(),
                extraLibraryDirs = extraLibDirs,
                extraEnv = extraEnv
            )
            logger.emitLog("[install] 使用 liblaunch.so 启动 ${vendor.logName} ${javaVersion.displayName}")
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
            logger.emitLog("[install] 启动 ${vendor.logName} JVM 失败：${e.message}")
            return CommandExecutor.ExecResult(127, "启动 ${vendor.logName} JVM 失败：${e.message}")
        }
        process.outputStream.close()
        val tail = ArrayDeque<String>()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        logger.emitLog(line)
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
            logger.emitLog("[install] ${vendor.logName} JVM 超时（${timeoutMs / 1000}s），已终止")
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

    suspend fun clearAndReinstallJava(): Boolean = withContext(Dispatchers.IO) {
        if (!isReady()) throw RuntimeException("Termux 环境未初始化")
        val versionsToRestore = installedJavaVersions()
        if (versionsToRestore.isEmpty()) return@withContext true
        logger.emitLog("[java] 正在清除并重装 ${versionsToRestore.joinToString { it.displayName }}")
        versionsToRestore.forEach { version ->
            if (version != JavaVersion.Java8) {
                executor.execOnce("apt-get", "-o", "DPkg::Lock::Timeout=60", "remove", "-y", version.packageName)
            }
            paths.javaCandidates(version).forEach { File(it).deleteRecursively() }
            if (version == JavaVersion.Java8) {
                prootManager.deleteProotContainer(ProotDistro.Focal)
                File(paths.installer.rootDir, "java-8-android-ready").delete()
                File(paths.installer.rootDir, "lib/jvm/java-8-android").deleteRecursively()
            }
        }
        File(paths.installer.rootDir, "bin/java").delete()
        var allOk = true
        versionsToRestore.sortedBy { it.ordinal }.forEach { version ->
            if (!installJava(version)) {
                allOk = false
                logger.emitLog("[java] ${version.displayName} 重装失败，其余版本继续")
            }
        }
        allOk
    }

    fun fixRootfsPermissions(): Int {
        var fixed = 0
        runCatching {
            paths.nativeRuntimeDir.mkdirs()
            TermuxAptClient.writeNativeFontConfig(paths.nativeRuntimeDir)
            paths.ensureShellRcFile()
            fixed = 1
        }.onFailure {
            Log.w(TAG, "fixRootfsPermissions failed: ${it.message}")
        }
        return fixed
    }

    suspend fun autoRepairRuntime(
        javaVersion: JavaVersion,
        needsFonts: Boolean,
        vendor: JavaVendor = JavaVendor.Termux
    ): Int {
        if (vendor == JavaVendor.Fcl) return 0
        if (isProotGuestRuntime(vendor, javaVersion)) {
            if (!isReady()) return 0
            val profile = prootManager.resolveProotProfile(vendor, javaVersion)
            val ready = prootManager.isContainerJavaReady(profile) || prootManager.installProotJava(profile)
            if (!ready) {
                logger.emitLog("[repair] ${profile.displayName} 运行环境不可用")
                return 0
            }
            val fontsReady = !needsFonts || prootManager.runUbuntu(
                "test -f /etc/fonts/fonts.conf && test -x /usr/bin/fc-cache",
                60_000,
                profile = profile
            ) == 0
            if (!fontsReady) {
                logger.emitLog("[repair] 正在补全 ${profile.displayName} 字体运行库...")
                val code = prootManager.runUbuntu(
                    "export DEBIAN_FRONTEND=noninteractive; " +
                        "apt-get update -o Acquire::Retries=2 -o Acquire::http::Timeout=30 -o Acquire::https::Timeout=30 && " +
                        "apt-get install -y ca-certificates fontconfig fonts-dejavu-core && fc-cache -f",
                    300_000,
                    profile = profile
                )
                if (code != 0) logger.emitLog("[repair] ${profile.displayName} 字体运行库修复失败，将继续尝试无图形模式启动")
            }
            return 0
        }

        var repaired = ensureJvmComplete(javaVersion)
        if (needsFonts) {
            if (!fontRuntimeReady(javaVersion) && repairFontRuntime()) {
                repaired++
            }
            val hasFontFiles = listOf(paths.nativeRuntimeDir, paths.installer.rootDir).any { root ->
                listOf("share/fonts", "usr/share/fonts").any { rel ->
                    File(root, rel).walkTopDown().any { it.isFile && it.extension.equals("ttf", ignoreCase = true) }
                }
            }
            if (!hasFontFiles && installFontsNative()) {
                repaired++
            }
        }

        if (repaired > 0) logger.emitLog("[repair] 自动修复完成，共处理 $repaired 项")
        return repaired
    }

    fun setDownloadMirror(mirror: DownloadMirror) {
        DownloadPrefs.setDownloadMirror(mirror)
        paths.installer.preferredMirror = mirror
        termuxInstaller.preferredMirror = mirror
    }

    fun setAptMirror(mirror: AptMirror) {
        val effective = if (mirror == AptMirror.Official) AptMirror.Tuna else mirror
        preferredAptMirror = effective
        termuxInstaller.preferredAptMirror = effective
        if (termuxInstaller.isReady()) {
            runCatching { termuxInstaller.postSetup() }
        }
        logger.emitLog("[apt] 软件源已切换至 ${effective.displayName}")
    }

    fun refreshTermux(): Int {
        runCatching { paths.ensureShellRcFile() }
        runCatching { TermuxAptClient.writeNativeFontConfig(paths.nativeRuntimeDir) }
        return 1
    }

    private fun isJavaComplete(version: JavaVersion): Boolean {
        if (version == JavaVersion.Java8) return prootManager.java8UbuntuReady()
        val libDirs = paths.nativeRuntimeLibDirs()
        val hasAllRuntimeLibs = REQUIRED_TERMUX_JVM_SHARED_LIBS.all { libName ->
            libDirs.any { dir -> File(dir, libName).let { it.isFile && it.length() > 0L } }
        }
        if (!hasAllRuntimeLibs) return false
        return paths.javaCandidates(version).any { path ->
            val jvmDir = File(path)
            FclLaunchSpecBuilder.findLibJli(jvmDir) != null ||
                (File(jvmDir, "bin/java").isFile && File(jvmDir, "lib/libjava.so").isFile)
        }
    }

    suspend fun ensureJvmComplete(version: JavaVersion): Int {
        var repaired = 0
        if (!isJavaInstalled(version)) return 0

        if (!isJavaComplete(version)) {
            paths.installer.onLog?.invoke("[bootstrap] ${version.displayName} 运行环境不完整，正在通过原生 APT 修复...")
            if (version == JavaVersion.Java8) {
                val repairedJava8 = prootManager.installProotJava(prootManager.legacyJava8Profile)
                if (repairedJava8) repaired++
                else paths.installer.onLog?.invoke("[bootstrap] Java 8 Ubuntu ARM64 运行时自动修复失败")
                return repaired
            }
            val ok = TermuxAptClient.installPackages(
                rootPackages = listOf(version.packageName, "ca-certificates-java"),
                targetDir = paths.nativeRuntimeDir,
                cacheDir = paths.appContext.cacheDir,
                preferredMirror = preferredAptMirror,
                includeTur = (version == JavaVersion.Java11),
                excludedDeps = TermuxAptClient.HEADLESS_JDK_EXCLUDED_DEPS,
                skipInstalledDeps = false,
                onLog = { logger.emitLog(it) }
            ).success
            if (ok && isJavaComplete(version)) {
                repaired++
                paths.installer.onLog?.invoke("[bootstrap] ${version.displayName} 运行环境已修复")
            } else {
                val msg = "[bootstrap] 警告: ${version.displayName} 运行环境修复失败"
                paths.installer.onLog?.invoke(msg)
                logger.emitLog(msg)
            }
        }

        val health = trustStoreManager.cacertsHealth(version)
        if (health == null || !health.usable) {
            paths.installer.onLog?.invoke(
                "[bootstrap] ${version.displayName} 根/证书库异常（${health?.describe() ?: "未安装"}），HTTPS 下载会失败，正在修复..."
            )
            if (trustStoreManager.repairCacertsLocally(version)) {
                repaired++
                paths.installer.onLog?.invoke("[bootstrap] ${version.displayName} 证书库已用本机证书包补齐")
            } else if (TermuxAptClient.installPackages(
                    rootPackages = listOf(version.packageName, "ca-certificates-java"),
                    targetDir = paths.nativeRuntimeDir,
                    cacheDir = paths.appContext.cacheDir,
                    preferredMirror = preferredAptMirror,
                    includeTur = (version == JavaVersion.Java11),
                    excludedDeps = TermuxAptClient.HEADLESS_JDK_EXCLUDED_DEPS,
                    skipInstalledDeps = false,
                    onLog = { logger.emitLog(it) }
                ).success
            ) {
                if (trustStoreManager.cacertsHealth(version)?.usable == true) {
                    repaired++
                    paths.installer.onLog?.invoke("[bootstrap] ${version.displayName} 证书库已修复")
                } else {
                    paths.installer.onLog?.invoke("[bootstrap] 警告: ${version.displayName} 证书库修复失败，请在「运行环境」中卸载后重新安装该 Java")
                }
            }
        }
        return repaired
    }

    suspend fun bootstrap(onProgress: (BootstrapInstaller.InstallPhase, Int) -> Unit): Boolean {
        val ok = paths.installer.ensureInstalled(onProgress)
        if (!ok) return false
        runCatching { paths.ensureShellRcFile() }
        onProgress(BootstrapInstaller.InstallPhase.DONE, 100)
        return true
    }

    fun fixJavaSymlinks(preferredVersion: JavaVersion? = null) {
        runCatching { paths.ensureShellRcFile() }
    }

    companion object {
        private const val TAG = "JavaAndPhpInstaller"
        private val KNOWN_PHP_SHA256 = mapOf(
            "php-android-pm5-latest.tar.gz" to "8108fd9dff93a01a40224e5e1cc554a81604261c29ab0a9b3ea3342fbc736e42"
        )
    }
}
