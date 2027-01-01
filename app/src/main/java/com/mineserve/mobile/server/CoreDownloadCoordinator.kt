package com.mineserve.mobile.server

import android.util.Log
import com.mineserve.mobile.data.BdsDigestStore
import com.mineserve.mobile.data.BdsVersionCatalogLoader
import com.mineserve.mobile.data.DownloadSourceHealth
import com.mineserve.mobile.data.FileOps
import com.mineserve.mobile.data.InstalledCore
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.MinecraftVersionNormalizer
import com.mineserve.mobile.data.MultiThreadDownloader
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.ServerRepository
import com.mineserve.mobile.data.ServerStorage
import com.mineserve.mobile.data.StorageLocation
import com.mineserve.mobile.data.isProotGuestRuntime
import com.mineserve.mobile.runtime.TermuxRuntime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.jar.JarFile

/**
 * 服务端核心下载、依赖库预下载、安装器执行重试与版本目录协调器。
 */
internal class CoreDownloadCoordinator(
    private val termux: TermuxRuntime,
    private val repo: ServerRepository,
    private val versionCatalog: CoreVersionCatalog
) {
    /** 一次 installer 执行的结果：退出码 + 输出尾部（尾部用于失败归因）。 */
    data class InstallerOutcome(
        val code: Int,
        val tail: String,
        /** 最后一次尝试实际允许的时长（分钟），超时文案里要报真实值而不是固定 15。 */
        val timeoutMinutes: Long = 15
    )

    /**
     * 预下载结果。[manifestError] 非空 = installer 包本身读不动（损坏/半下载）。
     */
    private data class PreDownloadReport(
        val failed: Int = 0,
        val total: Int = 0,
        val manifestError: String? = null
    )

    /** 校验失败时用这个类型，调用方据此判断「该删文件重下」而不是「该续传」。 */
    private class CoreVerifyException(message: String) : RuntimeException(message)

    /**
     * Forge installer 的 maven 镜像（BMCLAPI，与官方仓同步）。
     * NeoForge LegacyInstaller 不认 `--mirror` 改写下载 URL，请走 [preDownloadInstallerLibraries]。
     */
    val installerMavenMirror = "https://bmclapi2.bangbang93.com/maven/"

    private val bdsUpdater by lazy { BdsUpdater(termux, repo) }

    private fun neoforgeLibraryMirrors(url: String): List<String> = buildList {
        if (url.startsWith("https://maven.neoforged.net/releases/")) {
            val path = url.removePrefix("https://maven.neoforged.net/releases/")
            add("https://bmclapi2.bangbang93.com/maven/$path")
            add("https://maven.aliyun.com/repository/public/$path")
        }
        if (url.startsWith("https://libraries.minecraft.net/")) {
            val path = url.removePrefix("https://libraries.minecraft.net/")
            add("https://bmclapi2.bangbang93.com/maven/$path")
        }
        add(url)
    }

    suspend fun runInstallerWithRetry(
        jarPath: String,
        serverDir: File,
        label: String,
        tempDir: File,
        javaVersion: JavaVersion,
        javaVendor: JavaVendor = JavaVendor.Termux,
        mirrorUrl: String? = null
    ): InstallerOutcome {
        val prootGuest = isProotGuestRuntime(javaVendor, javaVersion)
        if (!prootGuest) {
            termux.autoRepairRuntime(javaVersion, needsFonts = false, vendor = javaVendor)
        }
        val probe = mirrorUrl?.let { InstallerCapabilities.probe(File(jarPath)) }
        val canMirror = probe?.supported == true
        probe?.readFailure?.let {
            termux.emitLog("[install] installer 包无法解析（$it），先按支持 --mirror 处理；若安装失败请重新下载核心")
        }
        if (mirrorUrl != null && probe != null && !probe.supported) {
            termux.emitLog("[install] ${File(jarPath).name} 未声明 --mirror 参数，直接使用官方源")
        }
        var useMirror = canMirror
        var probedWithoutMirror = false
        val maxAttempts = if (canMirror) 4 else 3
        var termuxProps: Array<String>? = null
        fun props(): Array<String> = termuxProps ?: termux.installerTrustStoreProps(javaVersion).also {
            termuxProps = it
        }
        var lastCode = 1
        var lastTail = ""
        val budgetStartMs = System.currentTimeMillis()
        var lastAttemptTimeoutMs = INSTALLER_TIMEOUT_MS
        for (attempt in 1..maxAttempts) {
            val remainingMs = INSTALLER_TOTAL_BUDGET_MS - (System.currentTimeMillis() - budgetStartMs)
            if (remainingMs <= 0L) {
                termux.emitLog(
                    "[install] $label 安装总时长已用满预算（最多 $INSTALLER_MAX_TOTAL_MINUTES 分钟），" +
                        "停止重试（最后一次 exit=$lastCode）"
                )
                return InstallerOutcome(
                    code = 124,
                    tail = lastTail,
                    timeoutMinutes = INSTALLER_MAX_TOTAL_MINUTES
                )
            }
            val attemptTimeoutMs = remainingMs
                .coerceAtMost(INSTALLER_TIMEOUT_MS)
                .coerceAtLeast(INSTALLER_MIN_ATTEMPT_MS)
            lastAttemptTimeoutMs = attemptTimeoutMs
            val effectiveMirror = if (useMirror) mirrorUrl else null
            val mirrorArgs = effectiveMirror?.let { arrayOf("--mirror", it) } ?: emptyArray<String>()
            lastCode = when {
                prootGuest -> {
                    val tailBefore = termux.lastExecTail()
                    val code = termux.runProotInstaller(
                        jarPath,
                        serverDir,
                        timeoutMs = attemptTimeoutMs,
                        profile = termux.resolveProotProfile(javaVendor, javaVersion),
                        mirrorUrl = effectiveMirror
                    )
                    val tailAfter = termux.lastExecTail()
                    lastTail = if (tailAfter != tailBefore) tailAfter else ""
                    code
                }
                else -> {
                    val injected = if (javaVendor == JavaVendor.Fcl && termux.fclHasUsableCacerts(javaVersion)) {
                        emptyArray()
                    } else {
                        props().also {
                            if (attempt == 1 && it.isNotEmpty() && javaVendor == JavaVendor.Fcl) {
                                termux.emitLog("[install] Pojav JRE 自带证书库不可用，已注入并集信任库")
                            }
                        }
                    }
                    val result = termux.runHostJavaCommandCapturing(
                        vendor = javaVendor,
                        javaVersion = javaVersion,
                        serverDir = serverDir,
                        args = listOf(*injected, "-jar", jarPath, "--installServer", serverDir.absolutePath, *mirrorArgs),
                        timeoutMs = attemptTimeoutMs
                    )
                    lastTail = result.tail
                    result.code
                }
            }
            if (lastCode == 0) return InstallerOutcome(0, lastTail)
            if (attempt == 1 && canMirror) {
                useMirror = false
                probedWithoutMirror = true
                termux.emitLog("[install] $label 带镜像安装失败（exit=$lastCode），去掉镜像验证是否是参数问题...")
            } else if (probedWithoutMirror) {
                probedWithoutMirror = false
                useMirror = canMirror
            }
            if (attempt < maxAttempts) {
                termux.emitLog("[install] $label 安装失败，准备第 ${attempt + 1}/$maxAttempts 次尝试...")
                delay(attempt * 2_000L)
            }
        }
        return InstallerOutcome(lastCode, lastTail, lastAttemptTimeoutMs / 60_000)
    }

    suspend fun prepareNeoForgeLibraries(
        installerJar: File,
        serverDir: File
    ) {
        preDownloadInstallerLibraries(installerJar, serverDir, ::neoforgeLibraryMirrors)
    }

    private fun installerLibraries(
        installerJar: File
    ): Pair<List<InstallerLibraryManifest.Entry>, String?> = try {
        InstallerLibraryManifest.libraries(installerJar) to null
    } catch (e: Exception) {
        val detail = "${e.javaClass.simpleName}: ${e.message}"
        termux.emitLog("[install] 读取 installer 依赖清单失败（$detail），跳过依赖库预下载")
        emptyList<InstallerLibraryManifest.Entry>() to detail
    }

    private suspend fun preDownloadInstallerLibraries(
        installerJar: File,
        serverDir: File,
        mirrorsFor: (String) -> List<String>,
        onPhase: (String) -> Unit = {}
    ): PreDownloadReport = coroutineScope {
        val (libraries, manifestError) = installerLibraries(installerJar)
        if (libraries.isEmpty()) {
            return@coroutineScope PreDownloadReport(total = 0, manifestError = manifestError)
        }
        termux.emitLog("[install] 依赖库清单 ${libraries.size} 个（install_profile + version json 合并）")
        val libsRoot = File(serverDir, "libraries").canonicalFile

        val parallelism = minOf(LIB_DOWNLOAD_PARALLELISM, libraries.size).coerceAtLeast(1)
        val permits = Semaphore(parallelism)
        val ok = AtomicInteger(0)
        val already = AtomicInteger(0)
        val failed = AtomicInteger(0)
        val finished = AtomicInteger(0)
        termux.emitLog("[install] 依赖库预下载：$parallelism 路并发")
        onPhase("依赖库 0/${libraries.size}")

        libraries.mapIndexed { _, lib ->
            async(Dispatchers.IO) {
                permits.withPermit {
                    currentCoroutineContext().ensureActive()
                    val target = InstallerLibraryManifest.resolveTarget(libsRoot, lib.path)
                    if (target == null) {
                        termux.emitLog("[install] 跳过越界的库路径：${lib.path}")
                    } else if (target.exists() && lib.sha1 != null && sha1Of(target) == lib.sha1) {
                        already.incrementAndGet()
                    } else {
                        var done = false
                        for (round in 0 until 2) {
                            for (candidate in mirrorsFor(lib.url)) {
                                currentCoroutineContext().ensureActive()
                                if (downloadSmallFile(candidate, target, expectedSha1 = lib.sha1)) {
                                    done = true
                                    break
                                }
                            }
                            if (done) break
                            if (round == 0) delay(3_000)
                        }
                        if (done) ok.incrementAndGet() else {
                            failed.incrementAndGet()
                            termux.emitLog("[install] 依赖库下载失败：${lib.path}")
                        }
                    }
                    val n = finished.incrementAndGet()
                    if (n % 10 == 0 || n == libraries.size) {
                        termux.emitLog("[install] 依赖库预下载进度：$n/${libraries.size}")
                        onPhase("依赖库 $n/${libraries.size}")
                    }
                }
            }
        }.awaitAll()

        termux.emitLog(
            "[install] 依赖库预下载：新下 ${ok.get()}、已存在 ${already.get()}" +
                (if (failed.get() > 0) "、失败 ${failed.get()}（installer 会用官方源重试）" else "，全部就绪")
        )
        PreDownloadReport(failed.get(), libraries.size, manifestError)
    }

    private fun sha1Of(file: File): String? = runCatching {
        val digest = MessageDigest.getInstance("SHA-1")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun downloadSmallFile(urlStr: String, target: File, expectedSha1: String? = null): Boolean {
        ModpackDownloader.ensureKeepAlivePoolConfigured()
        val tmp = File(target.parentFile, "${target.name}.${Thread.currentThread().id}.part")
        var conn: HttpURLConnection? = null
        var keepAlive = false
        return try {
            target.parentFile?.let { if (!it.isDirectory) it.mkdirs() }
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                setRequestProperty("User-Agent", "Mineoxa/1.0")
                setRequestProperty("Connection", "keep-alive")
                setRequestProperty("Accept-Encoding", "identity")
            }
            if (conn.responseCode != 200) {
                runCatching { conn.errorStream?.close() }
                throw RuntimeException("HTTP ${conn.responseCode}")
            }
            val digest = expectedSha1?.let { MessageDigest.getInstance("SHA-1") }
            val buf = ByteArray(128 * 1024)
            conn.inputStream.use { input ->
                java.io.BufferedOutputStream(tmp.outputStream(), buf.size).use { output ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (n == 0) continue
                        output.write(buf, 0, n)
                        digest?.update(buf, 0, n)
                    }
                    output.flush()
                }
            }
            keepAlive = true
            if (expectedSha1 != null && digest != null) {
                val actual = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(expectedSha1, ignoreCase = true)) {
                    throw RuntimeException("SHA-1 mismatch")
                }
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            true
        } catch (e: Exception) {
            runCatching { tmp.delete() }
            false
        } finally {
            if (!keepAlive) runCatching { conn?.disconnect() }
        }
    }

    suspend fun downloadCore(
        config: McConfig,
        customName: String,
        onProgress: (Long, Long, Long) -> Unit,
        onPhase: (String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        termux.beginInstallCapture()
        try {
            downloadCoreLocked(config, customName, onProgress, onPhase)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            persistInstallFailure(config, t, termux.endInstallCapture())
            throw t
        } finally {
            termux.endInstallCapture()
        }
    }

    private fun persistInstallFailure(config: McConfig, cause: Throwable, lines: List<String>) {
        if (lines.isEmpty()) return
        runCatching {
            val dir = File(termux.installer.rootDir, "home/crash-logs").apply { mkdirs() }
            val now = Date()
            val file = File(dir, "install_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(now)}.txt")
            val header = buildString {
                append("=== Mineoxa 安装失败现场 ===\n")
                append("时间: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(now)}\n")
                append("核心: ${config.selectedCore.displayName} (${config.selectedCore})\n")
                append("MC 版本: ${config.mcVersion}\n")
                append("Java: ${config.selectedJavaVersion.displayName} / ${config.selectedJavaVendor}\n")
                append("失败原因: ${cause.message ?: cause::class.java.simpleName}\n")
                append("=== 日志（本次安装全程，共 ${lines.size} 行）===\n")
            }
            file.writeText(header + lines.joinToString("\n"))
            termux.emitLog("[install] 安装失败现场已保存：${file.absolutePath}（崩溃报告页可导出）")
        }
    }

    private suspend fun downloadCoreLocked(
        config: McConfig,
        customName: String,
        onProgress: (Long, Long, Long) -> Unit,
        onPhase: (String) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val normalizedConfig = config.copy(
            mcVersion = MinecraftVersionNormalizer.forCore(config.selectedCore, config.mcVersion)
        )
        if (normalizedConfig.mcVersion != config.mcVersion) {
            termux.emitLog("[version] Minecraft target normalized from ${config.mcVersion} to ${normalizedConfig.mcVersion}")
        }
        if (normalizedConfig.mcVersion.isBlank()) {
            throw RuntimeException("未选择版本号，请先在下载页选择要下载的版本")
        }
        if (normalizedConfig.selectedCore == ServerCore.Bds) {
            return@withContext downloadBds(customName, normalizedConfig.mcVersion, onProgress)
        }
        ServerStorage.requireInternalWritable(repo.context)
        if (normalizedConfig.selectedCore.needsInstaller &&
            !termux.isJavaInstalled(normalizedConfig.selectedJavaVersion, normalizedConfig.selectedJavaVendor)
        ) {
            throw RuntimeException("${normalizedConfig.selectedJavaVersion.displayName} is not installed. Install and verify it before running ${normalizedConfig.selectedCore.displayName} installer.")
        }
        val dirName = uniqueDirNameIn(ServerDirNaming.autoDirName(normalizedConfig.selectedCore))
        termux.emitLog("[install] 目录名：$dirName（显示名：$customName）")
        val jarPath = termux.serverJarFileFor(dirName).absolutePath
        try {
            downloadCoreTo(jarPath, normalizedConfig, dirName, onProgress)
        } catch (t: Throwable) {
            FileOps.deleteRecursively(termux.serverDirFor(dirName))
            throw t
        }
        val serverDir = termux.ensureServerDir(dirName)
        if (normalizedConfig.selectedCore == ServerCore.PowerNukkitX) {
            val properties = File(serverDir, "server.properties")
            val current = if (properties.exists()) properties.readText() else ""
            properties.writeText(updatePowerNukkitXProperties(current, normalizedConfig.localPort))
            PowerNukkitXConfigManager(termux).updatePort(dirName, normalizedConfig.localPort)
        }
        if (normalizedConfig.selectedCore.needsInstaller) {
            termux.emitLog("[install] 正在执行 ${config.selectedCore.displayName} installer，首次安装需下载依赖，请耐心等待...")
            onPhase("${normalizedConfig.selectedCore.displayName} 安装中")
            val installerTempDir = File(termux.installer.rootDir, "tmp").apply { mkdirs() }
            when (normalizedConfig.selectedCore) {
                ServerCore.Forge -> {
                    val outcome = runInstallerWithRetry(
                        jarPath, serverDir, normalizedConfig.selectedCore.displayName, installerTempDir,
                        normalizedConfig.selectedJavaVersion, normalizedConfig.selectedJavaVendor,
                        installerMavenMirror
                    )
                    if (outcome.code != 0) {
                        FileOps.deleteRecursively(serverDir)
                        throw RuntimeException(explainInstallerFailure(
                            normalizedConfig.selectedCore.displayName, outcome.code, outcome.tail,
                            outcome.timeoutMinutes
                        ))
                    }
                }
                ServerCore.NeoForge -> {
                    val report = preDownloadInstallerLibraries(
                        File(jarPath), serverDir, ::neoforgeLibraryMirrors, onPhase
                    )
                    if (report.failed > 0) {
                        termux.emitLog("[install] 有 ${report.failed} 个依赖库未预下载成功，installer 将尝试官方源")
                    }
                    onPhase("${normalizedConfig.selectedCore.displayName} installer 运行中")
                    val outcome = runInstallerWithRetry(
                        jarPath, serverDir, normalizedConfig.selectedCore.displayName, installerTempDir,
                        normalizedConfig.selectedJavaVersion, normalizedConfig.selectedJavaVendor
                    )
                    if (outcome.code != 0) {
                        FileOps.deleteRecursively(serverDir)
                        val hint = buildString {
                            append(explainInstallerFailure(
                                normalizedConfig.selectedCore.displayName, outcome.code, outcome.tail,
                                outcome.timeoutMinutes
                            ))
                            if (report.manifestError != null) {
                                append("；installer 包无法解析（${report.manifestError}），请重新下载核心")
                            } else if (report.failed > 0) {
                                append("；${report.failed}/${report.total} 个依赖库未能预下载，多为镜像不可达")
                            }
                        }
                        throw RuntimeException(hint)
                    }
                }
                ServerCore.Quilt -> {
                    val quiltOutcome = runQuiltInstaller(
                        jarPath = jarPath,
                        serverDir = serverDir,
                        mcVersion = normalizedConfig.mcVersion,
                        loaderVersion = null,
                        vendor = normalizedConfig.selectedJavaVendor,
                        javaVersion = normalizedConfig.selectedJavaVersion
                    )
                    if (quiltOutcome.code != 0) {
                        FileOps.deleteRecursively(serverDir)
                        throw RuntimeException(explainInstallerFailure(
                            normalizedConfig.selectedCore.displayName, quiltOutcome.code,
                            quiltOutcome.tail, quiltOutcome.timeoutMinutes
                        ))
                    }
                }
                else -> {}
            }
            runCatching { requireInstallerLaunchArtifacts(normalizedConfig.selectedCore, serverDir) }
                .onFailure { e ->
                    FileOps.deleteRecursively(serverDir)
                    throw e
                }
            termux.emitLog("[install] ${normalizedConfig.selectedCore.displayName} 安装完成")
        }
        val eula = File(serverDir, "eula.txt")
        if (!eula.exists()) eula.writeText("eula=true\n")
        File(serverDir, "plugins").mkdirs()
        val serverFileName = if (normalizedConfig.selectedCore == ServerCore.PocketMine) {
            val phar = File(serverDir, "PocketMine-MP.phar")
            File(jarPath).renameTo(phar)
            phar.name
        } else "server.jar"
        val serverJarIsLaunchArtifact = !normalizedConfig.selectedCore.needsInstaller &&
            normalizedConfig.selectedCore != ServerCore.Bds
        if (serverJarIsLaunchArtifact) {
            runCatching { requireDownloadedCoreLaunchable(normalizedConfig.selectedCore, serverDir, serverFileName) }
                .onFailure { e ->
                    FileOps.deleteRecursively(serverDir)
                    throw e
                }
            termux.emitLog("[install] 启动产物检查通过：$serverFileName")
        }
        val registeredEntry = if (normalizedConfig.selectedCore.needsInstaller) {
            ServerCoreDetector.detect(serverDir).serverFile ?: serverFileName
        } else {
            serverFileName
        }
        registerDownloadedCore(
            customName = customName,
            core = normalizedConfig.selectedCore,
            version = normalizedConfig.mcVersion,
            dirName = dirName,
            serverFile = registeredEntry
        )
        dirName
    }

    private fun registerDownloadedCore(
        customName: String,
        core: ServerCore,
        version: String,
        dirName: String,
        serverFile: String?
    ) {
        val newCore = InstalledCore(
            name = customName,
            core = core,
            version = version,
            dirName = dirName,
            serverFile = serverFile,
            location = StorageLocation.Internal
        )
        repo.updateAndSaveConfig { current ->
            current.copy(
                installedCores = current.installedCores.filter { it.dirName != dirName } + newCore,
                activeCoreName = customName
            )
        }
    }

    private suspend fun downloadBds(
        customName: String,
        version: String,
        onProgress: (Long, Long, Long) -> Unit
    ): String {
        ServerStorage.requireInternalWritable(repo.context)
        val requested = version.trim().ifBlank {
            throw RuntimeException("未选择 BDS 版本，请先在版本列表里选一个历史版本")
        }
        termux.emitLog("[bds] 正在解析 $requested 的下载信息…")
        val entry = BdsVersionCatalogLoader.resolve(repo.context, requested)
            .getOrElse { e ->
                throw RuntimeException("无法解析 BDS $requested：${e.message ?: "版本清单不可用"}", e)
            }
        termux.emitLog(
            "[bds] 目标版本 ${entry.version}" +
                "（${entry.channel.downloadType}，" +
                (if (entry.hasDigest) "清单提供 SHA-256" else "无清单摘要，将做结构校验") + "）"
        )
        val dirName = uniqueDirNameIn(ServerDirNaming.autoDirName(ServerCore.Bds))
        termux.emitLog("[bds] 目录名：$dirName（显示名：$customName）")
        val serverDir = termux.serverDirFor(dirName)
        val safeVersion = BdsPackageDownload.safeName(entry.version)
        val zip = File(termux.installer.tmpDir, "bds-$safeVersion.zip")
        zip.delete()
        try {
            val prepared = BdsPackageDownload.download(
                entry = entry,
                dest = zip,
                digests = BdsDigestStore(repo.context),
                onProgress = { downloaded, total, speed -> onProgress(downloaded, total, speed) },
                onAttempt = { attempt ->
                    termux.emitLog("[bds] 下载源 ${attempt.label}：" + if (attempt.ok) "成功" else (attempt.reason ?: "失败"))
                }
            )
            termux.emitLog(
                "[bds] 下载完成 ${prepared.report.bytes / (1024 * 1024)}MB，" +
                    "校验 ${prepared.levelLabel} 通过（sha256=${prepared.report.sha256.take(16)}…）"
            )

            val plan = BdsCompatibility.plan(zip, entry.version)
            plan.notes.forEach { termux.emitLog("[bds] $it") }
            val entries = BdsSupport.extractZip(zip, serverDir, plan)
            if (!plan.hasProperties) {
                File(serverDir, BdsSupport.PROPERTIES_NAME)
                    .writeText(BdsCompatibility.propertiesTemplate(port = 19132))
                termux.emitLog("[bds] 安装包未自带 ${BdsSupport.PROPERTIES_NAME}，已生成官方默认配置")
            }
            File(serverDir, "bds-version.txt").writeText(entry.version + "\n")
            termux.emitLog("[bds] 已解压 $entries 个文件到 ${serverDir.absolutePath}")
            BdsCompatibility.verifyInstalled(serverDir, plan, android.os.Build.SUPPORTED_ABIS.toList())
                ?.let { throw RuntimeException("安装包解压后不可用：$it") }
            val check = BdsSupport.checkLaunch(serverDir, android.os.Build.SUPPORTED_ABIS.toList())
            termux.emitLog(
                when {
                    !check.ok -> "[bds] 平台限制：${check.reason}"
                    check.needsBox64 -> "[bds] 官方发行版为 x86_64，首次启动时会自动安装 box64 转译环境"
                    else -> "[bds] 平台检查通过（原生执行）"
                }
            )
        } catch (e: Throwable) {
            runCatching { FileOps.deleteRecursively(serverDir) }
            throw e
        } finally {
            zip.delete()
        }
        registerDownloadedCore(
            customName = customName,
            core = ServerCore.Bds,
            version = entry.version,
            dirName = dirName,
            serverFile = BdsSupport.ENTRY_NAME
        )
        return dirName
    }

    fun bdsInstalledVersion(dirName: String): String? =
        bdsUpdater.installedVersion(termux.serverDirFor(dirName))

    suspend fun updateBdsCore(
        dirName: String,
        currentVersion: String?,
        target: com.mineserve.mobile.data.BdsVersionEntry,
        onEvent: (BdsUpdater.Event) -> Unit = {}
    ): BdsUpdater.Result = bdsUpdater.update(
        dirName = dirName,
        currentVersion = currentVersion,
        target = target,
        digests = BdsDigestStore(repo.context),
        onEvent = onEvent
    )

    suspend fun uniqueDirNameIn(base: String): String {
        val taken = runCatching { repo.configFlow.first() }.getOrNull()
            ?.installedCores?.map { it.dirName }?.toHashSet() ?: hashSetOf()
        taken += ServerStorage.takenDirNames(repo.context, taken)
        return ServerDirNaming.uniqueDirName(base, taken, termux.serversDir)
    }

    fun duplicateNameOf(customName: String, config: McConfig): String? {
        val name = customName.trim()
        if (name.isEmpty()) return null
        return config.installedCores.firstOrNull { it.name.trim() == name }?.name
    }

    private fun resolveDownloadUrls(core: ServerCore, version: String, loaderVersion: String? = null): List<CoreDownload> =
        versionCatalog.resolveDownloadUrls(core, version, loaderVersion)

    private fun resolvePowerNukkitXDigest(version: String): String? =
        versionCatalog.resolvePowerNukkitXDigest(version)

    suspend fun fetchVersions(core: ServerCore): List<String> = withContext(Dispatchers.IO) {
        versionCatalog.fetchVersions(core)
    }

    suspend fun fetchBdsVersionOptions(): List<CoreVersionOption> = withContext(Dispatchers.IO) {
        versionCatalog.fetchBdsVersionOptions()
    }

    suspend fun fetchVersionOptions(core: ServerCore): List<CoreVersionOption> = withContext(Dispatchers.IO) {
        versionCatalog.fetchVersionOptions(core)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    suspend fun downloadCoreTo(
        jarPath: String,
        config: McConfig,
        dirName: String = "default",
        onProgress: (Long, Long, Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        termux.beginInstallCapture()
        try {
            downloadCoreToLocked(jarPath, config, dirName, onProgress)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            persistInstallFailure(config, t, termux.endInstallCapture())
            throw t
        } finally {
            termux.endInstallCapture()
        }
    }

    private suspend fun runQuiltInstaller(
        jarPath: String,
        serverDir: File,
        mcVersion: String,
        loaderVersion: String?,
        vendor: JavaVendor,
        javaVersion: JavaVersion
    ): InstallerOutcome {
        val quiltTimeoutMs = INSTALLER_TOTAL_BUDGET_MS
        val timeoutMinutes = quiltTimeoutMs / 60_000
        val loaderArg = loaderVersion?.trim()?.takeIf { it.isNotBlank() }?.let { " '$it'" }.orEmpty()
        return if (isProotGuestRuntime(vendor, javaVersion)) {
            val profile = termux.resolveProotProfile(vendor, javaVersion)
            val jarFile = File(jarPath)
            val guestJar = if (jarFile.absolutePath.startsWith(serverDir.absolutePath)) {
                "${TermuxRuntime.GUEST_SERVER_DIR}/${jarFile.relativeTo(serverDir).invariantSeparatorsPath}"
            } else {
                val staged = File(serverDir, ".quilt-installer-tmp.jar")
                jarFile.copyTo(staged, overwrite = true)
                "${TermuxRuntime.GUEST_SERVER_DIR}/${staged.name}"
            }
            val tailBefore = termux.lastExecTail()
            val code = termux.runProotCommand(
                serverDir,
                "export JAVA_HOME=${profile.javaHomeInGuest}; " +
                    "export PATH=\"${profile.javaHomeInGuest}/bin:\$PATH\"; " +
                    "cd ${TermuxRuntime.GUEST_SERVER_DIR} && " +
                    termux.stageGuestTrustStore(serverDir, profile) +
                    "exec ${profile.guestJavaBinaryCandidates.first()} " +
                    "-Djava.io.tmpdir=/tmp \$TSARGS -jar '$guestJar' " +
                    "install server '$mcVersion'$loaderArg --install-dir=${TermuxRuntime.GUEST_SERVER_DIR} --download-server",
                timeoutMs = quiltTimeoutMs,
                profile = profile
            )
            File(serverDir, ".quilt-installer-tmp.jar").delete()
            val tailAfter = termux.lastExecTail()
            InstallerOutcome(
                code,
                if (tailAfter != tailBefore) tailAfter else "",
                timeoutMinutes
            )
        } else {
            val injected = if (vendor == JavaVendor.Fcl && termux.fclHasUsableCacerts(javaVersion)) {
                emptyList()
            } else {
                termux.installerTrustStoreProps(javaVersion).toList()
            }
            val cliArgs = buildList {
                addAll(injected)
                add("-jar")
                add(jarPath)
                add("install")
                add("server")
                add(mcVersion)
                loaderVersion?.trim()?.takeIf { it.isNotBlank() }?.let(::add)
                add("--install-dir=${serverDir.absolutePath}")
                add("--download-server")
            }
            val result = termux.runHostJavaCommandCapturing(
                vendor = vendor,
                javaVersion = javaVersion,
                serverDir = serverDir,
                args = cliArgs,
                timeoutMs = quiltTimeoutMs
            )
            InstallerOutcome(result.code, result.tail, timeoutMinutes)
        }
    }

    suspend fun provisionCoreIntoImportedDir(
        serverDir: File,
        core: ServerCore,
        mcVersion: String?,
        loaderVersion: String? = null,
        existingInstallerJar: File? = null,
        onProgress: (downloaded: Long, total: Long, detail: String) -> Unit = { _, _, _ -> },
        onLog: (String) -> Unit = {}
    ): McServerController.CoreProvisionResult = withContext(Dispatchers.IO) {
        if (core == ServerCore.Unknown || core == ServerCore.Bds || core == ServerCore.PocketMine) {
            return@withContext McServerController.CoreProvisionResult(false)
        }
        val normalizedMc = mcVersion?.trim()?.takeIf { it.isNotBlank() }
            ?.let { MinecraftVersionNormalizer.forCore(core, it) }
        if (normalizedMc == null && existingInstallerJar == null) {
            return@withContext McServerController.CoreProvisionResult(
                installed = false,
                warning = "已识别核心为 ${core.displayName}，但缺少 MC 版本信息，无法自动下载核心；请在「下载」页手动补充或下载核心"
            )
        }

        val currentCfg = runCatching { repo.configFlow.first() }.getOrNull() ?: McConfig()

        if (!core.needsInstaller) {
            val targetName = if (core == ServerCore.Fabric) "fabric-server-launch.jar" else "server.jar"
            val outFile = File(serverDir, targetName)
            val version = normalizedMc ?: return@withContext McServerController.CoreProvisionResult(false)
            return@withContext runCatching {
                onLog("正在下载 ${core.displayName} $version 核心（${loaderVersion ?: "推荐版本"}）...")
                val dlConfig = currentCfg.copy(selectedCore = core, mcVersion = version)
                downloadCoreToLocked(
                    jarPath = outFile.absolutePath,
                    config = dlConfig,
                    dirName = serverDir.name,
                    onProgress = { d, t, _ -> onProgress(d, t, "下载 ${core.displayName} $version") },
                    loaderVersion = loaderVersion
                )
                val detected = ServerCoreDetector.detect(serverDir)
                if (detected.serverFile == null) {
                    McServerController.CoreProvisionResult(false, detected, "核心已下载，但未检测到可启动入口")
                } else {
                    onLog("已自动配置 ${core.displayName} 启动文件：${detected.serverFile}")
                    McServerController.CoreProvisionResult(true, detected)
                }
            }.getOrElse { e ->
                onLog("自动下载 ${core.displayName} 核心失败：${e.message}")
                McServerController.CoreProvisionResult(
                    installed = false,
                    warning = "整合包内容已导入，但自动下载 ${core.displayName} $version 核心失败（${e.message}）；可检查网络后在「下载」页补充核心"
                )
            }
        }

        val versionForJava = normalizedMc ?: "1.20.1"
        val runtime = pickInstalledJavaForProvision(core, versionForJava, currentCfg)
        if (runtime == null) {
            val needed = if (core == ServerCore.Forge && isLegacyForgeMcVersion(versionForJava)) {
                "Java 8 或 Java 11"
            } else {
                recommendedJavaForMinecraft(versionForJava, core)?.displayName ?: "Java 17/21"
            }
            return@withContext McServerController.CoreProvisionResult(
                installed = false,
                warning = "已导入内容并识别为 ${core.displayName} ${normalizedMc.orEmpty()}，但本机尚未安装所需的 $needed（或环境未初始化），暂无法自动生成启动文件；请在「依赖与环境管理」安装后修复或重装核心"
            )
        }

        val (vendor, javaVer) = runtime
        val tempDir = File(termux.installer.rootDir, "tmp").apply { mkdirs() }
        var downloadedTempInstaller: File? = null
        val installerFile: File = if (existingInstallerJar != null && existingInstallerJar.isFile) {
            onLog("检测到已有安装器 ${existingInstallerJar.name}，正在使用 ${vendor.logName} ${javaVer.displayName} 安装...")
            existingInstallerJar
        } else {
            val version = normalizedMc ?: return@withContext McServerController.CoreProvisionResult(false)
            val tmpInstaller = File(tempDir, "import-installer-${core.name.lowercase(Locale.US)}-${System.currentTimeMillis()}.jar")
            try {
                onLog("正在下载 ${core.displayName} $version 安装器（${loaderVersion ?: "推荐版本"}）...")
                val dlConfig = currentCfg.copy(selectedCore = core, mcVersion = version)
                downloadCoreToLocked(
                    jarPath = tmpInstaller.absolutePath,
                    config = dlConfig,
                    dirName = serverDir.name,
                    onProgress = { d, t, _ -> onProgress(d, t, "下载 ${core.displayName} 安装器") },
                    loaderVersion = loaderVersion
                )
                downloadedTempInstaller = tmpInstaller
                tmpInstaller
            } catch (e: Exception) {
                tmpInstaller.delete()
                return@withContext McServerController.CoreProvisionResult(
                    installed = false,
                    warning = "整合包内容已导入，但下载 ${core.displayName} 安装器失败（${e.message}）"
                )
            }
        }

        return@withContext try {
            val outcome = when (core) {
                ServerCore.Forge -> {
                    onProgress(0, 0, "正在运行 Forge 安装器...")
                    runInstallerWithRetry(
                        installerFile.absolutePath, serverDir, core.displayName, tempDir,
                        javaVer, vendor, installerMavenMirror
                    )
                }
                ServerCore.NeoForge -> {
                    onLog("正在预下载 NeoForge 依赖库...")
                    val report = preDownloadInstallerLibraries(
                        installerFile, serverDir, ::neoforgeLibraryMirrors
                    ) { phase -> onProgress(0, 0, phase) }
                    if (report.failed > 0) {
                        onLog("有 ${report.failed} 个依赖库将交由安装器直连下载")
                    }
                    onProgress(0, 0, "正在运行 NeoForge 安装器...")
                    runInstallerWithRetry(
                        installerFile.absolutePath, serverDir, core.displayName, tempDir,
                        javaVer, vendor
                    )
                }
                ServerCore.Quilt -> {
                    onProgress(0, 0, "正在运行 Quilt 安装器...")
                    runQuiltInstaller(
                        jarPath = installerFile.absolutePath,
                        serverDir = serverDir,
                        mcVersion = normalizedMc ?: "1.20.1",
                        loaderVersion = loaderVersion,
                        vendor = vendor,
                        javaVersion = javaVer
                    )
                }
                else -> InstallerOutcome(1, "")
            }

            if (outcome.code != 0) {
                val reason = explainInstallerFailure(core.displayName, outcome.code, outcome.tail, outcome.timeoutMinutes)
                McServerController.CoreProvisionResult(
                    installed = false,
                    warning = "整合包内容已导入，但 ${core.displayName} 启动文件生成失败：$reason"
                )
            } else {
                val detected = ServerCoreDetector.detect(serverDir)
                if (detected.serverFile != null) {
                    onLog("${core.displayName} 启动文件已生成：${detected.serverFile}")
                    McServerController.CoreProvisionResult(true, detected)
                } else {
                    McServerController.CoreProvisionResult(
                        installed = false,
                        detection = detected,
                        warning = "${core.displayName} 安装器已退出，但仍未发现启动文件（unix_args.txt / 启动 JAR）"
                    )
                }
            }
        } finally {
            downloadedTempInstaller?.delete()
        }
    }

    private fun pickInstalledJavaForProvision(
        core: ServerCore,
        mcVersion: String,
        cfg: McConfig
    ): Pair<JavaVendor, JavaVersion>? {
        val termuxReady = termux.isReady()
        fun isUsable(vendor: JavaVendor, ver: JavaVersion): Boolean {
            if (!termuxReady && vendor != JavaVendor.Fcl) return false
            if (!termux.isJavaInstalled(ver, vendor)) return false
            if (vendor == JavaVendor.Proot) {
                return termux.isJavaReadyForDistro(ver, cfg.prootDistro)
            }
            return true
        }

        if (core == ServerCore.Forge && isLegacyForgeMcVersion(mcVersion)) {
            val legacyCandidates = listOf(
                cfg.selectedJavaVendor to JavaVersion.Java8,
                JavaVendor.Proot to JavaVersion.Java8,
                JavaVendor.Termux to JavaVersion.Java8,
                cfg.selectedJavaVendor to JavaVersion.Java11,
                JavaVendor.Proot to JavaVersion.Java11,
                JavaVendor.Termux to JavaVersion.Java11
            ).distinct()
            return legacyCandidates.firstOrNull { (v, j) -> isUsable(v, j) }
        }

        val minJava = recommendedJavaForMinecraft(mcVersion, core) ?: JavaVersion.Java17
        val maxJava = maxSupportedJavaForMinecraft(mcVersion, core)
        val suitableVersions = JavaVersion.entries.filter {
            it.ordinal >= minJava.ordinal && (maxJava == null || it.ordinal <= maxJava.ordinal)
        }
        for (ver in suitableVersions) {
            if (isUsable(cfg.selectedJavaVendor, ver)) return cfg.selectedJavaVendor to ver
        }
        val otherVendors = listOf(JavaVendor.Fcl, JavaVendor.Termux, JavaVendor.Proot)
            .filter { it != cfg.selectedJavaVendor }
        for (ver in suitableVersions) {
            for (vendor in otherVendors) {
                if (isUsable(vendor, ver)) return vendor to ver
            }
        }
        return null
    }

    private suspend fun downloadCoreToLocked(
        jarPath: String,
        config: McConfig,
        dirName: String = "default",
        onProgress: (Long, Long, Long) -> Unit,
        loaderVersion: String? = null
    ) = withContext(Dispatchers.IO) {
        val sources = resolveDownloadUrls(config.selectedCore, config.mcVersion, loaderVersion)
        val pnxDigest = if (config.selectedCore == ServerCore.PowerNukkitX) {
            runCatching { resolvePowerNukkitXDigest(config.mcVersion) }.getOrNull()
        } else null
        Log.i(TAG, "downloadCoreTo: core=${config.selectedCore}, version=${config.mcVersion}, urls=$sources")
        termux.emitLog("[download] 开始下载 ${config.selectedCore.displayName} ${config.mcVersion}")
        termux.emitLog("[download] 保存路径: $jarPath")
        sources.firstOrNull()?.digestLabel?.let {
            termux.emitLog("[download] 官方随接口提供了 $it，下载完成后会校验")
        }

        val usable = if (config.selectedCore == ServerCore.Spigot ||
            config.selectedCore == ServerCore.CraftBukkit
        ) {
            val probed = probeBukkitSources(sources)
            if (probed.isEmpty()) {
                throw RuntimeException(
                    "MC ${config.mcVersion} 没有官方 ${config.selectedCore.displayName} 构建" +
                        "（getbukkit 未收录该版本）。请换一个 MC 版本，或改用 Paper / Purpur。"
                )
            }
            probed
        } else sources

        val outFile = File(jarPath)
        outFile.parentFile?.mkdirs()

        var lastError: Exception? = null
        val maxAttempts = maxOf(3, usable.size)
        repeat(maxAttempts) { attempt ->
            val source = usable[attempt % usable.size]
            try {
                termux.emitLog("[download] 通道 ${attempt + 1}/$maxAttempts: ${source.url}")
                MultiThreadDownloader.download(
                    url = source.url,
                    target = outFile,
                    onProgress = { downloaded, totalBytes, speedBytesPerSec ->
                        onProgress(downloaded, totalBytes, speedBytesPerSec)
                    },
                    onLog = { msg -> termux.emitLog("[download] $msg") }
                )

                verifyDownloadedCore(outFile, source, config.selectedCore, pnxDigest)
                DownloadSourceHealth.recordSuccess(source.url)
                termux.emitLog("[download] 下载完成: ${outFile.length() / 1024 / 1024}MB")
                Log.i(TAG, "downloadCoreTo: success, saved to $jarPath (${outFile.length()} bytes)")
                return@withContext
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "downloadCoreTo attempt ${attempt + 1} failed: ${e.message}")
                termux.emitLog("[download] 第 ${attempt + 1} 次失败: ${e.message}")
                lastError = e
                DownloadSourceHealth.recordFailure(source.url)
                if (e is CoreVerifyException) {
                    outFile.delete()
                    MultiThreadDownloader.clearResumeState(outFile)
                }
                if (attempt < maxAttempts - 1) {
                    termux.emitLog("[download] 等待 ${1500L * (attempt + 1)}ms 后重试...")
                    delay(1500L * (attempt + 1))
                }
            }
        }
        throw RuntimeException("下载失败（已尝试 $maxAttempts 次）: ${lastError?.message}")
    }

    private fun verifyDownloadedCore(
        file: File,
        source: CoreDownload,
        core: ServerCore,
        pnxDigest: String?
    ) {
        val size = file.length()
        if (size < 1024) throw CoreVerifyException("下载文件过小（$size 字节），可能下载失败")

        val expectedSha256 = source.sha256 ?: pnxDigest
        if (expectedSha256 != null) {
            val actual = sha256(file)
            if (!actual.equals(expectedSha256, ignoreCase = true)) {
                throw CoreVerifyException(
                    "SHA-256 校验失败（期望 ${expectedSha256.take(12)}…，实际 ${actual.take(12)}…），" +
                        "下载内容不完整或源返回了错误页面"
                )
            }
            termux.emitLog("[download] SHA-256 校验通过")
        } else if (source.sha1 != null) {
            val actual = sha1Of(file)
            if (actual == null || !actual.equals(source.sha1, ignoreCase = true)) {
                throw CoreVerifyException("SHA-1 校验失败，下载内容不完整或源返回了错误页面")
            }
            termux.emitLog("[download] SHA-1 校验通过")
        }

        if (core == ServerCore.PowerNukkitX) {
            val ok = runCatching {
                JarFile(file).use { jar ->
                    jar.getEntry("org/powernukkitx/Server.class") != null ||
                        jar.getEntry("org/powernukkitx/JarStart.class") != null ||
                        jar.getEntry("cn/nukkit/Server.class") != null
                }
            }.getOrDefault(false)
            if (!ok) throw CoreVerifyException("PowerNukkitX 下载内容不是有效核心 JAR")
        }

        if (core != ServerCore.PocketMine && core != ServerCore.Bds) {
            val jarOk = runCatching { JarFile(file).use { it.manifest } }.isSuccess
            if (!jarOk) {
                throw CoreVerifyException("下载内容不是有效的 JAR（很可能是错误页或被截断），请重试或换源")
            }
        }
    }

    private fun probeBukkitSources(sources: List<CoreDownload>): List<CoreDownload> {
        val alive = sources.filter { source ->
            val code = headStatus(source.url)
            val keep = when {
                code == null -> true
                code in 200..299 -> true
                code == 404 || code == 410 -> false
                else -> true
            }
            if (!keep) termux.emitLog("[download] 预检 ${source.url} → HTTP $code，该源无此版本")
            keep
        }
        termux.emitLog("[download] 预检结果：${alive.size}/${sources.size} 个源可用")
        return alive
    }

    private fun headStatus(url: String): Int? = runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "HEAD"
        conn.connectTimeout = BUKKIT_PROBE_TIMEOUT_MS
        conn.readTimeout = BUKKIT_PROBE_TIMEOUT_MS
        conn.setRequestProperty("User-Agent", "Mineoxa/1.0")
        conn.setRequestProperty("Accept-Encoding", "identity")
        try {
            conn.responseCode
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    companion object {
        private const val TAG = "McServerController"
        private const val INSTALLER_TIMEOUT_MS = 900_000L
        private const val INSTALLER_TOTAL_BUDGET_MS = 20 * 60_000L
        private const val INSTALLER_MIN_ATTEMPT_MS = 120_000L
        private const val INSTALLER_MAX_TOTAL_MINUTES =
            (INSTALLER_TOTAL_BUDGET_MS + INSTALLER_MIN_ATTEMPT_MS) / 60_000L
        private const val LIB_DOWNLOAD_PARALLELISM = 6
        private const val BUKKIT_PROBE_TIMEOUT_MS = 12_000
    }
}
