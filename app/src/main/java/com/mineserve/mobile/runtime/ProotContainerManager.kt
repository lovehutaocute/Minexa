package com.mineserve.mobile.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.system.Os
import android.util.Log
import com.mineserve.mobile.data.AptMirror
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.LegacyJava8Distro
import com.mineserve.mobile.data.MultiSourceDownload
import com.mineserve.mobile.data.ProotContainerProfile
import com.mineserve.mobile.data.ProotDistro
import com.mineserve.mobile.data.UbuntuImageSources
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit

/**
 * PRoot 多发行版 Ubuntu 容器管理器：负责 rootfs 下载/校验/解压/修复、DNS 注入、
 * PRoot 命令封装与崩溃降级重试、来宾 JDK 安装/卸载、容器安装器执行与状态诊断。
 *
 * 从 [TermuxRuntime] 拆出，与宿主 Java/PHP 安装与服务端进程托管解耦。
 */
internal class ProotContainerManager(
    private val paths: RuntimePaths,
    private val executor: CommandExecutor,
    private val logger: RuntimeSessionLogger,
    private val trustStoreManager: TrustStoreManager,
    private val diagnostics: RuntimeDiagnosticsSampler,
    private val preferredAptMirrorProvider: () -> AptMirror,
    private val isMcRunning: () -> Boolean
) {
    /** 「Termux 来源 + Java 8」这条历史组合对应的容器画像（focal + Java 8）。 */
    val legacyJava8Profile: ProotContainerProfile =
        ProotContainerProfile(LegacyJava8Distro, JavaVersion.Java8)

    @Volatile
    var selectedProotDistro: ProotDistro = ProotDistro.Default

    @Volatile
    var selectedProotVendor: JavaVendor = JavaVendor.Termux

    fun awaitProotProfile(version: JavaVersion): ProotContainerProfile {
        val distro = selectedProotDistro
        return distro.profileFor(version) ?: run {
            val err = "${distro.displayName} 不提供 ${version.displayName}，" +
                "可选：${distro.availableJavaVersions.joinToString { it.displayName }}。" +
                "请在「依赖与环境管理」里改选发行版或 Java 版本。"
            logger.emitLog("[startMc] $err")
            throw RuntimeException(err)
        }
    }

    fun resolveProotProfile(vendor: JavaVendor, version: JavaVersion): ProotContainerProfile =
        if (vendor == JavaVendor.Proot) awaitProotProfile(version) else legacyJava8Profile

    fun containerRootfsReady(profile: ProotContainerProfile): Boolean =
        hasUsableUbuntuShell(profile.rootfsDir(paths.installer.rootDir))

    fun containerRootfs(profile: ProotContainerProfile): File =
        profile.rootfsDir(paths.installer.rootDir)

    fun isContainerJavaReady(profile: ProotContainerProfile): Boolean {
        val prefix = paths.installer.rootDir
        val rootfs = containerRootfs(profile)
        if (!rootfs.isDirectory) return false
        if (!profile.versionMarker(prefix).isFile && !profile.readyMarker(prefix).isFile) return false
        val hasJava = profile.guestJavaBinaryCandidates
            .map { File(rootfs, it.removePrefix("/")) }
            .any { it.isFile }
        val hasJvmLibrary = profile.guestJvmLibraryCandidates
            .map { File(rootfs, it.removePrefix("/")) }
            .any { it.isFile }
        return hasJava && hasJvmLibrary
    }

    fun isJavaReadyForDistro(version: JavaVersion, distro: ProotDistro): Boolean =
        distro.profileFor(version)?.let { isContainerJavaReady(it) } ?: false

    fun java8UbuntuReady(): Boolean = isContainerJavaReady(legacyJava8Profile)

    internal fun containerJavaUninstallCommand(profile: ProotContainerProfile): String {
        val pkg = profile.aptPackage
        val packages = profile.relatedAptPackages.joinToString(" ")
        val binaryChecks = profile.guestJavaBinaryCandidates
            .joinToString(" || ") { "test -x $it" }
        check(binaryChecks.isNotBlank()) {
            "guestJavaBinaryCandidates 为空，卸载校验会退化成恒真；请检查 ProotContainerProfile"
        }
        return """
        echo "[proot] 正在恢复容器内未完成的软件包事务..."
        if ! dpkg --configure -a || ! apt-get -o DPkg::Lock::Timeout=60 -f install -y; then
          echo "[proot] dpkg 恢复失败，未继续卸载；请稍后重试"
          exit 1
        fi
        echo "[proot] 正在卸载 $packages"
        apt-get -o DPkg::Lock::Timeout=60 purge -y $packages || exit 1
        rm -rf '${profile.javaHomeInGuest}'
        if $binaryChecks; then
          echo "[proot] $pkg 卸载后仍检测到 java，卸载未生效"
          exit 1
        fi
        exit 0
        """.trimIndent()
    }

    suspend fun uninstallProotJava(profile: ProotContainerProfile): Boolean = withContext(Dispatchers.IO) {
        if (isMcRunning()) {
            logger.emitLog("[proot] 服务端正在运行，无法卸载 ${profile.displayName}")
            return@withContext false
        }
        if (!isContainerJavaReady(profile)) {
            logger.emitLog("[proot] ${profile.displayName} 未安装，无需卸载")
            return@withContext true
        }
        if (!prepareUbuntuRuntime(profile)) {
            logger.emitLog("[proot] ${profile.displayName} 容器无法启动，请先修复运行环境")
            return@withContext false
        }
        logger.emitLog("[proot] 正在 ${profile.displayName} 内卸载 ${profile.aptPackage}")
        val code = runUbuntu(
            containerJavaUninstallCommand(profile),
            timeoutMs = 300_000,
            profile = profile
        )
        if (code != 0) {
            logger.emitLog("[proot] ${profile.displayName} 卸载失败（exit=$code），容器状态未改动")
            return@withContext false
        }
        logger.emitLog("[proot] ${profile.displayName} 已卸载")
        true
    }

    fun deleteProotContainer(distro: ProotDistro): Boolean {
        if (isMcRunning()) return false
        val template = distro.availableJavaVersions.firstOrNull() ?: return false
        val profile = ProotContainerProfile(distro, template)
        var removed = false
        val prefix = paths.installer.rootDir
        val rootfs = profile.rootfsDir(prefix)
        if (rootfs.exists()) removed = rootfs.deleteRecursively() || removed
        profile.readyMarker(prefix).delete()
        distro.availableJavaVersions.forEach { v ->
            ProotContainerProfile(distro, v).versionMarker(prefix).delete()
        }
        profile.prootTmpDir(prefix).deleteRecursively()
        profile.hostResolvConf(prefix).delete()
        return removed
    }

    fun prootContainerSizeBytes(distro: ProotDistro): Long {
        val template = distro.availableJavaVersions.firstOrNull() ?: return 0L
        val rootfs = ProotContainerProfile(distro, template).rootfsDir(paths.installer.rootDir)
        if (!rootfs.isDirectory) return 0L
        return runCatching {
            rootfs.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        }.getOrDefault(0L)
    }

    fun prootContainerState(distro: ProotDistro): TermuxRuntime.ProotContainerState {
        val template = distro.availableJavaVersions.first()
        val profile = ProotContainerProfile(distro, template)
        val rootfs = profile.rootfsDir(paths.installer.rootDir)
        return TermuxRuntime.ProotContainerState(
            rootfsPresent = rootfs.isDirectory,
            shellUsable = hasUsableUbuntuShell(rootfs),
            readyMarkerPresent = profile.readyMarker(paths.installer.rootDir).isFile,
            installedVersions = distro.availableJavaVersions.filter { isJavaReadyForDistro(it, distro) },
            sizeBytes = prootContainerSizeBytes(distro)
        )
    }

    suspend fun installProotJava(
        profile: ProotContainerProfile,
        onProgress: ((Int) -> Unit)? = null
    ): Boolean {
        val marker = profile.versionMarker(paths.installer.rootDir)
        val legacyMarker = profile.readyMarker(paths.installer.rootDir)
        if (isContainerJavaReady(profile)) {
            logger.emitLog("[proot] ${profile.displayName} 已安装，跳过重复下载")
            onProgress?.invoke(100)
            return true
        }
        logger.emitLog("[proot] 注意：正在 ${profile.distro.displayName} glibc 环境安装 ${profile.version.displayName}，非 Termux 官方源")
        logger.emitLog("[proot] 该 JDK 仅在容器内运行，不会修改 Termux 里的其他 Java 版本")
        marker.delete()
        return try {
            onProgress?.invoke(0)
            if (!prepareUbuntuRuntime(profile) { pct ->
                    onProgress?.invoke(pct * 60 / 100)
                }) {
                throw IllegalStateException("${profile.distro.displayName} 容器无法启动，请先修复运行环境")
            }
            onProgress?.invoke(60)
            val freeMb = paths.installer.rootDir.usableSpace / (1024 * 1024)
            if (freeMb < CONTAINER_INSTALL_MIN_FREE_MB) {
                throw IllegalStateException(
                    "容器所在分区只剩 ${freeMb}MB，安装 ${profile.aptPackage} 需要约 " +
                        "${CONTAINER_INSTALL_MIN_FREE_MB}MB，请清理存储后重试"
                )
            }
            logger.emitLog("[proot] 正在容器内安装 ${profile.aptPackage}，首次安装可能需要数分钟（可用空间 ${freeMb}MB）")
            val code = runUbuntuResilient(
                label = profile.displayName,
                command = containerJavaInstallCommand(profile),
                timeoutMs = 900_000,
                profile = profile
            )
            if (code != 0) {
                logger.emitLog("[proot] 设备环境：内存页 ${diagnostics.pageSize()}（16KB 页设备上旧版 proot 兼容性更差）")
                throw IllegalStateException(
                    prootInstallFailureMessage(profile.displayName, code, executor.lastTail)
                )
            }
            marker.parentFile?.mkdirs()
            marker.writeText("${profile.distro.codename}-arm64-${profile.aptPackage}\n")
            runCatching {
                legacyMarker.parentFile?.mkdirs()
                legacyMarker.writeText("${profile.distro.codename}-arm64-${profile.aptPackage}\n")
            }
            onProgress?.invoke(100)
            logger.emitLog("[proot] ${profile.displayName} 安装并校验完成")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            marker.delete()
            logger.emitLog("[proot] ${profile.displayName} 安装失败：${e.message}")
            false
        }
    }

    internal fun containerJavaInstallCommand(profile: ProotContainerProfile): String {
        val codename = profile.distro.codename
        val pkg = profile.aptPackage
        val versionPattern = when (profile.version) {
            JavaVersion.Java8 -> "1\\.8\\."
            JavaVersion.Java11 -> "11\\."
            JavaVersion.Java17 -> "17\\."
            JavaVersion.Java21 -> "21\\."
            JavaVersion.Java25 -> "25\\."
        }
        val installFn = "install_jdk"
        val mirrorCalls = profile.distro.aptMirrors.joinToString(" || \\\n          ") {
            "$installFn $it"
        }
        val javaCheck = profile.guestJavaBinaryCandidates.joinToString(" || ") {
            "test -x $it"
        }
        val javaVersionCheck = profile.guestJavaBinaryCandidates.first()
        val packages = profile.relatedAptPackages.joinToString(" ")
        return """
        echo "[proot] 容器可用空间: ${'$'}(df -h / 2>/dev/null | tail -1)"
        echo "[proot] 正在恢复容器内未完成的软件包事务..."
        rm -f /var/lib/dpkg/lock-frontend /var/lib/dpkg/lock /var/cache/apt/archives/lock 2>/dev/null
        if ! dpkg --configure -a; then
          echo "[proot] dpkg --configure -a 失败：容器内的软件包事务没能恢复"
          exit 11
        fi
        if ! apt-get -o DPkg::Lock::Timeout=60 -f install -y; then
          echo "[proot] apt-get -f install 失败，未继续切换软件源；请稍后重试运行环境修复"
          exit 12
        fi
        $installFn() {
          mirror="${'$'}1"
          echo "[proot] APT 源: ${'$'}mirror"
          printf '%s\n' \
            "deb ${'$'}mirror $codename main restricted universe multiverse" \
            "deb ${'$'}mirror $codename-updates main restricted universe multiverse" \
            "deb ${'$'}mirror $codename-security main restricted universe multiverse" \
            > /etc/apt/sources.list
          rm -rf /var/lib/apt/lists/*
          if ! apt-get update -o Acquire::Retries=2 -o Acquire::http::Timeout=30 -o Acquire::https::Timeout=30; then
            echo "[proot] apt-get update 失败（源 ${'$'}mirror）"
            return 1
          fi
          if ! ($javaCheck) && dpkg -s $pkg >/dev/null 2>&1; then
            echo "[proot] $pkg 记录为已安装但 java 文件缺失，强制重新解包"
            if ! apt-get install -y --no-install-recommends --reinstall $packages \
                ca-certificates fontconfig fonts-dejavu-core; then
              echo "[proot] 强制重装失败，改为清除后重装"
              apt-get -o DPkg::Lock::Timeout=60 purge -y $packages >/dev/null 2>&1 || true
              if ! apt-get install -y --no-install-recommends $packages \
                  ca-certificates fontconfig fonts-dejavu-core; then
                echo "[proot] 清除后重装仍失败（源 ${'$'}mirror）"
                return 1
              fi
            fi
          elif ! apt-get install -y --no-install-recommends $packages \
              ca-certificates fontconfig fonts-dejavu-core; then
            echo "[proot] apt-get install 失败（源 ${'$'}mirror）"
            return 1
          fi
          if ! ($javaCheck); then
            echo "[proot] 安装结束但找不到 java 可执行文件（$javaVersionCheck），容器内的包状态已损坏"
            return 1
          fi
          if ! $javaVersionCheck -version 2>&1 | grep -q '$versionPattern'; then
            echo "[proot] java -version 与期望版本不符："
            $javaVersionCheck -version 2>&1 | head -2
            return 1
          fi
          return 0
        }
        $mirrorCalls || {
          echo "[proot] 全部软件源均安装失败，容器内可用的 Java 版本未发生变化"
          exit 13
        }
        """.trimIndent()
    }

    suspend fun prepareUbuntuRuntime(
        profile: ProotContainerProfile = legacyJava8Profile,
        onRootfsProgress: ((Int) -> Unit)? = null
    ): Boolean {
        if (paths.nativeProotBinary() == null || paths.nativeProotLoader() == null) {
            logger.emitLog("[proot] APK 原生 libproot.so 不可用，尝试通过 APT 客户端补装 PRoot")
            val result = runCatching {
                TermuxAptClient.installPackages(
                    rootPackages = listOf("proot"),
                    targetDir = paths.nativeRuntimeDir,
                    cacheDir = File(paths.nativeRuntimeDir, "var/cache/apt"),
                    preferredMirror = preferredAptMirrorProvider(),
                    includeTur = false,
                    onLog = { logger.emitLog(it) }
                )
            }.getOrNull()
            if (result == null || !result.success) {
                logger.emitLog("[proot] ${profile.displayName} 前置依赖 PRoot 不可用")
                return false
            }
        }
        if (!verifyProot()) return false
        logger.emitLog("[proot] 原生 PRoot 已就位")

        val existingRootfs = containerRootfs(profile)
        if (hasUsableUbuntuShell(existingRootfs)) {
            logger.emitLog("[proot] 正在自检已有的 ${profile.distro.displayName} 容器")
            val existingProbe = runUbuntu(SHELL_PROBE, ROOTFS_PROBE_TIMEOUT_MS, profile = profile)
            if (existingProbe == 0) {
                logger.emitLog("[proot] ${profile.distro.displayName} 容器可用")
                onRootfsProgress?.invoke(100)
                return true
            }
            logger.emitLog("[proot] 已有容器自检未通过（exit=$existingProbe），准备重建 rootfs")
        } else {
            logger.emitLog("[proot] 尚未安装 ${profile.distro.displayName} 容器")
        }
        if (!installUbuntuBaseRootfs(profile, onRootfsProgress)) {
            logger.emitLog("[proot] ${profile.distro.displayName} rootfs 无法重建；旧的容器和服务器数据未被修改")
            return false
        }
        logger.emitLog("[proot] 正在启动新容器做首次自检（首次进入可能要一两分钟）")
        val probe = runUbuntu(SHELL_PROBE, ROOTFS_PROBE_TIMEOUT_MS, profile = profile)
        if (probe != 0) {
            logger.emitLog(
                "[proot] 容器首次自检失败 exit=$probe" +
                    if (probe == 124) "（超时：容器启动过慢，请重试一次）" else ""
            )
            return false
        }
        logger.emitLog("[proot] ${profile.distro.displayName} 容器已就绪")
        return true
    }

    private suspend fun installUbuntuBaseRootfs(
        profile: ProotContainerProfile = legacyJava8Profile,
        onProgress: ((Int) -> Unit)? = null
    ): Boolean {
        val rootfs = containerRootfs(profile)
        if (hasUsableUbuntuShell(rootfs)) {
            onProgress?.invoke(100)
            return true
        }

        val archive = File(paths.installer.tmpDir, UbuntuImageSources.archiveName(profile.distro))
        val sources = UbuntuImageSources.archiveSources(profile.distro)
        return try {
            logger.emitLog("[proot] 正在下载 ${profile.distro.displayName} ARM64 基础 rootfs（${sources.size} 个镜像可自动切换）")
            archive.delete()
            val expectedSha = fetchRootfsSha256(profile.distro)
            if (expectedSha == null) {
                logger.emitLog("[proot] 各镜像的 SHA256SUMS 都取不到，改用大小与文件头校验")
            } else {
                logger.emitLog("[proot] rootfs 目标 SHA-256: ${expectedSha.take(16)}…")
            }
            onProgress?.invoke(3)
            MultiSourceDownload.download(
                sources = sources,
                target = archive,
                onAttempt = { attempt ->
                    logger.emitLog(
                        "[proot] rootfs 来源 ${attempt.label}: " +
                            if (attempt.ok) "成功" else "失败（${attempt.reason}）"
                    )
                },
                onProgress = { done, total, _ ->
                    if (total > 0) {
                        val pct = (done * 100 / total).toInt() * 85 / 100
                        onProgress?.invoke(pct.coerceIn(3, 85))
                    }
                },
                validate = { file -> validateRootfsArchive(file, expectedSha) }
            )
            onProgress?.invoke(85)
            logger.emitLog("[proot] 正在解压 rootfs 并修复权限，请稍候")
            rootfs.deleteRecursively()
            rootfs.mkdirs()
            extractUbuntuRootfs(archive, rootfs)
            repairUbuntuRootfs(profile)
            if (!hasUsableUbuntuShell(rootfs)) {
                throw IllegalStateException("rootfs 解压后没有可执行 shell，安装包可能已损坏")
            }
            onProgress?.invoke(100)
            logger.emitLog("[proot] ${profile.distro.displayName} ARM64 rootfs 已就绪")
            true
        } catch (e: CancellationException) {
            rootfs.deleteRecursively()
            throw e
        } catch (e: Exception) {
            rootfs.deleteRecursively()
            logger.emitLog("[proot] rootfs 安装失败: ${e.message}")
            false
        } finally {
            archive.delete()
        }
    }

    private fun fetchRootfsSha256(distro: ProotDistro): String? {
        val archiveName = UbuntuImageSources.archiveName(distro)
        for (source in UbuntuImageSources.archiveSources(distro)) {
            val url = UbuntuImageSources.sha256SumsUrl(source)
            val text = try {
                httpGetText(url)
            } catch (e: Exception) {
                logger.emitLog("[proot] SHA256SUMS 不可用（${source.label}）: ${e.message}")
                continue
            }
            UbuntuImageSources.expectedSha256(text, archiveName)?.let { return it }
            logger.emitLog("[proot] ${source.label} 的 SHA256SUMS 里没有 $archiveName")
        }
        return null
    }

    private fun httpGetText(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mineoxa/1.0")
        }
        try {
            connection.connect()
            if (connection.responseCode !in 200..299) {
                throw RuntimeException("HTTP ${connection.responseCode}（$url）")
            }
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun validateRootfsArchive(file: File, expectedSha: String?): String? {
        if (!isPlausibleUbuntuArchive(file)) {
            return "不是有效的 Ubuntu Base 归档（可能是错误页或被截断）"
        }
        if (expectedSha == null) return null
        val actual = runCatching { MultiSourceDownload.sha256(file) }.getOrNull()
            ?: return "无法计算 SHA-256"
        if (!actual.equals(expectedSha, ignoreCase = true)) {
            return "SHA-256 不匹配（下载不完整或镜像文件已损坏）"
        }
        return null
    }

    fun hasUsableUbuntuShell(rootfs: File): Boolean =
        listOf("bin/sh", "bin/bash", "usr/bin/bash")
            .map { File(rootfs, it) }
            .any { it.isFile && it.canExecute() }

    private fun isPlausibleUbuntuArchive(archive: File): Boolean {
        if (!archive.isFile || archive.length() < 20L * 1024 * 1024) return false
        return FileInputStream(archive).use { input ->
            input.read() == 0x1f && input.read() == 0x8b
        }
    }

    private fun extractUbuntuRootfs(archive: File, destination: File) {
        FileInputStream(archive).use { fileInput ->
            GzipCompressorInputStream(BufferedInputStream(fileInput)).use { gzip ->
                TarArchiveInputStream(gzip).use { tar ->
                    @Suppress("DEPRECATION")
                    var entry = tar.nextTarEntry
                    while (entry != null) {
                        val output = File(destination, entry.name)
                        val rootPath = destination.canonicalPath + File.separator
                        if (!output.canonicalPath.startsWith(rootPath)) {
                            throw IllegalStateException("Unsafe Ubuntu rootfs path: ${entry.name}")
                        }
                        when {
                            entry.isDirectory -> output.mkdirs()
                            entry.isSymbolicLink -> {
                                output.parentFile?.mkdirs()
                                output.delete()
                                Os.symlink(entry.linkName, output.absolutePath)
                            }
                            entry.isLink -> {
                                val source = File(destination, entry.linkName)
                                output.parentFile?.mkdirs()
                                output.delete()
                                if (source.isFile) source.copyTo(output, overwrite = true)
                            }
                            else -> {
                                output.parentFile?.mkdirs()
                                FileOutputStream(output).use { tar.copyTo(it) }
                                if ((entry.mode and 0b001_001_001) != 0) output.setExecutable(true, false)
                            }
                        }
                        @Suppress("DEPRECATION")
                        entry = tar.nextTarEntry
                    }
                }
            }
        }
    }

    fun prootEnvironment(
        tuning: TermuxRuntime.ProotLaunchTuning = TermuxRuntime.ProotLaunchTuning()
    ): Map<String, String> {
        val prefix = paths.installer.rootDir.absolutePath
        val tmpRoot = if (paths.nativeProotBinary() != null) paths.nativeRuntimeDir else paths.installer.rootDir
        val tmp = File(tmpRoot, "tmp").apply { mkdirs() }.absolutePath
        val loaderPath = paths.nativeProotLoader()?.absolutePath ?: "$prefix/libexec/proot/loader"
        return buildMap {
            put("PROOT_TMP_DIR", tmp)
            put("TMPDIR", tmp)
            put("PROOT_LOADER", loaderPath)
            put("TERMUX_APP_PACKAGE", "com.mineserve.mobile")
            put("TERMUX_APP__PACKAGE_NAME", "com.mineserve.mobile")
            put("TERMUX_VERSION", "mineServe")
            if (tuning.noSeccomp) put("PROOT_NO_SECCOMP", "1")
        }
    }

    fun runUbuntu(
        command: String,
        timeoutMs: Long = 120_000,
        extraBinds: List<String> = emptyList(),
        profile: ProotContainerProfile = legacyJava8Profile,
        tuning: TermuxRuntime.ProotLaunchTuning = TermuxRuntime.ProotLaunchTuning()
    ): Int =
        if (!repairUbuntuRootfs(profile)) {
            logger.emitLog("[proot] ${profile.distro.displayName} rootfs 缺少可执行 shell，无法启动")
            126
        } else {
            val rootfs = containerRootfs(profile)
            val shm = File(rootfs, "tmp").apply { mkdirs() }
            val resolver = prepareUbuntuDns(
                rootfs,
                profile.hostResolvConf(paths.installer.rootDir),
                "${profile.distro.dirName}-resolv.conf"
            )
            val prootExec = paths.nativeProotBinary()?.absolutePath ?: "proot"
            val args = ProotCommandBuilder.build(
                ProotCommandBuilder.Spec(
                    prootPath = prootExec,
                    rootfs = rootfs.absolutePath,
                    sharedMemoryPath = shm.absolutePath,
                    resolvConfPath = resolver.absolutePath,
                    workDir = "/root",
                    killOnExit = tuning.killOnExit,
                    sysvipc = tuning.sysvipc,
                    extraBinds = extraBinds,
                    includeDebianFrontend = true,
                    includeTimeZone = false,
                    shellMode = ProotCommandBuilder.ShellMode.COMMAND,
                    command = command,
                    equalsStyle = true,
                ),
                timeZoneId = null,
            )
            executor.execOnceWithTimeoutCapture(
                timeoutMs, *args.toTypedArray(), env = prootEnvironment(tuning)
            ).code
        }

    fun runUbuntuResilient(
        label: String,
        command: String,
        timeoutMs: Long,
        profile: ProotContainerProfile,
        extraBinds: List<String> = emptyList()
    ): Int {
        var last = -1
        for ((index, tuning) in TermuxRuntime.ProotLaunchTuning.fallbacks.withIndex()) {
            if (index > 0) {
                logger.emitLog(
                    "[proot] proot 在容器里崩溃（signal 11），改用「${tuning.label}」重试" +
                        "（${index}/${TermuxRuntime.ProotLaunchTuning.fallbacks.size - 1}）"
                )
            }
            last = runUbuntu(command, timeoutMs, extraBinds, profile, tuning)
            if (last == 0) return 0
            if (!isProotCrashSignal(last, executor.lastTail)) return last
        }
        logger.emitLog("[proot] $label 在全部兼容档位下均崩溃，最近一次 exit=$last")
        return last
    }

    fun prepareUbuntuDns(
        rootfs: File,
        hostResolv: File? = null,
        fileName: String = "resolv.conf"
    ): File {
        val addresses = (1..4).mapNotNull { index ->
            readAndroidDns("net.dns$index").takeIf { it.isNotBlank() && it.none(Char::isWhitespace) }
        }.distinct()
        val nameservers = if (addresses.isNotEmpty()) addresses else listOf("223.5.5.5", "119.29.29.29")
        val content = nameservers.joinToString(separator = "\n", postfix = "\n") { "nameserver $it" }
        val resolver = writeResolverFile(resolverCandidates(hostResolv, fileName), content)

        val guestResolver = File(rootfs, "etc/resolv.conf")
        guestResolver.delete()
        writeResolverFile(listOf(guestResolver), content)
        return resolver
    }

    private fun writeResolverFile(candidates: List<File>, content: String): File {
        val failures = mutableListOf<String>()
        candidates.forEach { target ->
            val error = runCatching {
                target.parentFile?.mkdirs()
                FileOutputStream(target).use { it.write(content.toByteArray(Charsets.UTF_8)) }
            }.exceptionOrNull()
            if (target.isFile && target.length() > 0) {
                if (failures.isNotEmpty()) {
                    logger.emitLog("[proot] resolv.conf 改用备用落点：${target.absolutePath}")
                }
                return target
            }
            failures += "${target.absolutePath} -> ${error?.message ?: "写入后文件为空"}"
        }
        throw RuntimeException(
            "无法写入 DNS 配置，已尝试 ${candidates.size} 个落点均失败：" +
                failures.joinToString("；") +
                "。请确认设备存储空间充足后重试"
        )
    }

    private fun resolverCandidates(preferred: File?, fileName: String): List<File> {
        val filesDir = paths.appContext.filesDir
        return listOfNotNull(
            preferred,
            File(filesDir, "mineserve-runtime/$fileName"),
            File(paths.appContext.cacheDir, fileName)
        ).distinctBy { it.absolutePath }
    }

    private fun readAndroidDns(property: String): String {
        if (property == "net.dns1") {
            val activeDns = runCatching {
                val cm = paths.appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val link = cm?.activeNetwork?.let { cm.getLinkProperties(it) }
                link?.dnsServers?.firstOrNull()?.hostAddress
            }.getOrNull()
            if (!activeDns.isNullOrBlank()) return activeDns
        }
        return runCatching {
            val process = ProcessBuilder("/system/bin/getprop", property)
                .redirectErrorStream(true)
                .start()
            val value = process.inputStream.bufferedReader().use { it.readText().trim() }
            if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
            value
        }.getOrDefault("")
    }

    fun repairUbuntuRootfs(profile: ProotContainerProfile = legacyJava8Profile): Boolean {
        val rootfs = containerRootfs(profile)
        if (!rootfs.isDirectory) return false
        if (repairMarker(rootfs).isFile && hasUsableUbuntuShell(rootfs)) return true
        var fixed = 0
        val visited = mutableSetOf<String>()
        val commandDirs = listOf("bin", "sbin", "usr/bin", "usr/sbin")
        commandDirs.forEach { relative ->
            File(rootfs, relative).listFiles()?.forEach { file ->
                if (!file.isFile || !visited.add(file.canonicalPath)) return@forEach
                if (!file.canExecute() && file.setExecutable(true, false)) fixed++
            }
        }
        val chmodTargets = commandDirs.map { File(rootfs, it) }.filter { it.exists() }
        if (chmodTargets.isNotEmpty()) {
            val targetArgs = chmodTargets.joinToString(" ") { "'${it.absolutePath.replace("'", "'\\''")}'" }
            runCatching {
                val chmod = ProcessBuilder("/system/bin/sh", "-c", "chmod -R 755 $targetArgs")
                    .redirectErrorStream(true)
                    .start()
                val output = chmod.inputStream.bufferedReader().use { it.readText() }
                if (chmod.waitFor(30, TimeUnit.SECONDS) && chmod.exitValue() == 0) {
                    if (output.isNotBlank()) Log.d(TAG, "repairUbuntuRootfs chmod: $output")
                } else {
                    chmod.destroyForcibly()
                    Log.w(TAG, "repairUbuntuRootfs: chmod failed")
                }
            }.onFailure { Log.w(TAG, "repairUbuntuRootfs: chmod exception: ${it.message}") }
        }
        listOf(
            "lib/ld-linux-aarch64.so.1",
            "lib/aarch64-linux-gnu/ld-linux-aarch64.so.1"
        ).forEach { relative ->
            val loader = File(rootfs, relative)
            if (loader.isFile && !loader.canExecute() && loader.setExecutable(true, false)) fixed++
        }
        if (fixed > 0) logger.emitLog("[bootstrap] 修复 $fixed 个 Ubuntu rootfs 命令可执行权限")
        val usable = listOf("bin/sh", "bin/bash", "usr/bin/bash")
            .map { File(rootfs, it) }
            .any { it.isFile && it.canExecute() }
        if (usable) runCatching { repairMarker(rootfs).writeText(profile.distro.dirName + "\n") }
        return usable
    }

    private fun repairMarker(rootfs: File): File = File(rootfs, ".mineserve-exec-repaired")

    fun guestJarPath(jarPath: String, serverDir: File): String =
        guestJarPathInContainer(jarPath, serverDir, TermuxRuntime.GUEST_SERVER_DIR)

    fun runProotInstaller(
        jarPath: String,
        serverDir: File,
        timeoutMs: Long = 900_000,
        profile: ProotContainerProfile = legacyJava8Profile,
        mirrorUrl: String? = null
    ): Int {
        val guestDir = TermuxRuntime.GUEST_SERVER_DIR
        val guestJar = guestJarPath(jarPath, serverDir)
        if (guestJar.isEmpty()) {
            logger.emitLog("[installer] 未指定 installer JAR，无法在容器内执行安装")
            throw RuntimeException("未指定 installer JAR，无法在容器内执行安装")
        }
        val guestJava = profile.guestJavaBinaryCandidates.first()
        val trustStoreClause = stageGuestTrustStore(serverDir, profile)
        val command = "export JAVA_HOME=${profile.javaHomeInGuest}; " +
            "export PATH=\"${profile.javaHomeInGuest}/bin:\$PATH\"; " +
            "export TMPDIR=/tmp; export HOME=/root; cd '$guestDir' && " +
            trustStoreClause +
            "exec $guestJava -Djava.io.tmpdir=/tmp \$TSARGS -jar '$guestJar' " +
            "--installServer" + (mirrorUrl?.let { " --mirror '$it'" } ?: "")
        return execProotBound(
            serverDir,
            command,
            timeoutMs,
            profile
        )
    }

    fun stageGuestTrustStore(serverDir: File, profile: ProotContainerProfile): String {
        val version = profile.version
        val repair = containerCacertsRepairClause(profile)
        if (version == JavaVersion.Java8) return repair
        val host = runCatching { trustStoreManager.ensureRuntimeTrustStore(version, forceUnion = true) }.getOrNull()
            ?: return repair
        val relative = ".mineserve/ca/java-truststore.p12"
        val dst = File(serverDir, relative)
        val copied = runCatching {
            dst.parentFile?.mkdirs()
            Files.copy(
                File(host).toPath(),
                dst.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
            true
        }.getOrDefault(false)
        if (!copied) {
            logger.emitLog("[ca] 并集信任库复制到服务器目录失败（$dst），改为在容器内重建 JDK cacerts")
            return repair
        }
        val guestPath = "${TermuxRuntime.GUEST_SERVER_DIR}/$relative"
        logger.emitLog("[ca] 容器 installer 并集信任库：$guestPath")
        val pass = TrustStoreRepairer.DEFAULT_PASSWORD
        val storeType = TrustStoreRepairer.detectStoreType(File(host))
        val keytool = "${profile.javaHomeInGuest}/bin/keytool"
        return "TS='$guestPath'; " +
            "if [ -s \"\$TS\" ] && '$keytool' -list -keystore \"\$TS\" -storetype $storeType " +
            "-storepass $pass 2>/dev/null | grep -q trustedCertEntry; then " +
            "TSARGS=\"-Djavax.net.ssl.trustStore=\$TS -Djavax.net.ssl.trustStoreType=$storeType " +
            "-Djavax.net.ssl.trustStorePassword=$pass\"; " +
            "echo '[ca] 容器 installer 使用并集信任库'; " +
            "else TSARGS=; echo '[ca] 并集信任库不可用，改为在容器内重建 JDK cacerts'; " +
            repair +
            "fi; "
    }

    private fun containerCacertsRepairClause(profile: ProotContainerProfile): String {
        val pass = TrustStoreRepairer.DEFAULT_PASSWORD
        val keytool = "${profile.javaHomeInGuest}/bin/keytool"
        return "CAC=\"\$JAVA_HOME/lib/security/cacerts\"; " +
            "if command -v update-ca-certificates >/dev/null 2>&1; then " +
            "update-ca-certificates -f >/dev/null 2>&1 || true; fi; " +
            "if [ -s /etc/ssl/certs/java/cacerts ]; then " +
            "mkdir -p \"\$(dirname \"\$CAC\")\"; cp -f /etc/ssl/certs/java/cacerts \"\$CAC\" 2>/dev/null; " +
            "echo '[ca] 复用 ca-certificates-java 生成的 cacerts'; " +
            "elif [ -s /etc/ssl/certs/ca-certificates.crt ]; then " +
            "mkdir -p \"\$(dirname \"\$CAC\")\"; rm -f \"\$CAC\"; rm -rf /tmp/mx-ca; mkdir -p /tmp/mx-ca; " +
            "awk '/BEGIN CERTIFICATE/{n++; f=sprintf(\"/tmp/mx-ca/%04d.pem\", n)} {print >> f}' " +
            "/etc/ssl/certs/ca-certificates.crt; " +
            "for f in /tmp/mx-ca/*.pem; do [ -e \"\$f\" ] || continue; " +
            "'$keytool' -importcert -noprompt -alias \"mx-\$(basename \"\$f\" .pem)\" -file \"\$f\" " +
            "-keystore \"\$CAC\" -storepass $pass >/dev/null 2>&1 || true; done; " +
            "rm -rf /tmp/mx-ca; echo '[ca] 已用容器 keytool 从系统 CA 重建 cacerts'; fi; " +
            "if '$keytool' -list -keystore \"\$CAC\" -storepass $pass 2>/dev/null | grep -q trustedCertEntry; then " +
            "echo '[ca] 容器 JDK cacerts 现在可用'; " +
            "else echo '[ca] 容器 JDK cacerts 重建失败，installer 可能无法完成 HTTPS'; fi; "
    }

    fun runProotCommand(
        serverDir: File,
        command: String,
        timeoutMs: Long = 900_000,
        profile: ProotContainerProfile = legacyJava8Profile
    ): Int = execProotBound(serverDir, command, timeoutMs, profile)

    private fun execProotBound(
        serverDir: File,
        command: String,
        timeoutMs: Long,
        profile: ProotContainerProfile = legacyJava8Profile
    ): Int {
        return runUbuntu(
            command,
            timeoutMs,
            extraBinds = listOf("${serverDir.absolutePath}:${TermuxRuntime.GUEST_SERVER_DIR}"),
            profile = profile
        )
    }

    fun verifyProot(): Boolean {
        val prootExec = paths.nativeProotBinary()?.absolutePath ?: "proot"
        val code = executor.execOnce(prootExec, "--version")
        if (code == 0) {
            logger.emitLog("[bootstrap] proot 启动校验通过")
        }
        return code == 0
    }

    companion object {
        private const val TAG = "ProotContainerManager"

        /** 容器可用性探针。只判断「能进容器、shell 可执行」，不碰网络与 apt。 */
        const val SHELL_PROBE = "test -x /bin/sh && exit 0"

        /** 探针的超时（给慢设备预留 3 分钟）。 */
        const val ROOTFS_PROBE_TIMEOUT_MS = 180_000L
    }
}
