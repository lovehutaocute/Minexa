package com.mineserve.mobile.runtime

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.system.Os
import android.util.Log
import com.mineserve.mobile.R
import com.mineserve.mobile.data.AptMirror
import com.mineserve.mobile.data.DownloadMirror
import com.mineserve.mobile.data.DownloadPrefs
import com.mineserve.mobile.data.FileOps
import com.mineserve.mobile.data.MultiThreadDownloader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipInputStream

/**
 * 独立的 Termux 终端运行环境状态（与原生运行环境 `isBootstrapped` 完全分离）。
 */
data class TermuxEnvState(
    val installed: Boolean = false,
    val installing: Boolean = false,
    val phase: TermuxBootstrapInstaller.InstallPhase = TermuxBootstrapInstaller.InstallPhase.DONE,
    val progress: Int = 0,
    val speedBps: Long = 0L,
    val mirrorIndex: Int = -1,
    val error: String? = null,
    val sizeBytes: Long = 0L
)

/**
 * 独立的 Termux 终端运行环境安装器（仅用于终端页面，不影响 MC 服务端、Java/PHP/BDS 与原生环境）。
 *
 * 目录完全隔离在 `filesDir/termux/` 下：
 * - `filesDir/termux/files/usr`  —— 解压 Termux bootstrap rootfs（绑定到 `/data/data/com.termux/files/usr`）
 * - `filesDir/termux/files/home` —— Termux 用户主目录（绑定到 `/data/data/com.termux/files/home`）
 * - `filesDir/termux/tmp`        —— PRoot 临时胶水目录与 Termux TMPDIR
 * - `filesDir/.termux_bootstrap_ready` —— 就绪标记
 *
 * 卸载/重装只清理上述目录及下载缓存，绝不触碰 `filesDir/home`、`native-runtime` 或 `var/lib/mineserve`。
 */
class TermuxBootstrapInstaller(private val context: Context) {

    val termuxRootDir: File get() = File(context.filesDir, "termux")
    val filesRootDir: File get() = File(termuxRootDir, "files")
    val usrDir: File get() = File(filesRootDir, "usr")
    val homeDir: File get() = File(filesRootDir, "home")
    val tmpDir: File get() = File(termuxRootDir, "tmp")

    private val cacheZipDir: File get() = File(context.cacheDir, "termux")
    private val readyFile: File get() = File(context.filesDir, ".termux_bootstrap_ready")

    var onLog: ((String) -> Unit)? = null
    var onSpeed: ((Long, Long) -> Unit)? = null

    private val mirrorEntries: List<DownloadMirror> = DownloadMirror.active
    val mirrorSources: List<String> get() = mirrorEntries.map { it.displayName }

    @Volatile
    var preferredMirror: DownloadMirror = DownloadMirror.Auto

    @Volatile
    var preferredAptMirror: AptMirror = AptMirror.Tuna

    private val _currentMirrorIndex = MutableStateFlow(-1)
    val currentMirrorIndex: StateFlow<Int> = _currentMirrorIndex.asStateFlow()

    @Volatile
    private var stopAndSwitchRequested: Boolean = false

    @Volatile
    private var activeConn: HttpURLConnection? = null

    @Volatile
    private var activeDownloadSession: MultiThreadDownloader.DownloadSession? = null

    fun isReady(): Boolean =
        readyFile.isFile &&
            File(usrDir, "bin/bash").let { FileOps.existsNoFollow(it) } &&
            File(usrDir, "lib").isDirectory

    fun sizeBytes(): Long {
        if (!termuxRootDir.exists()) return 0L
        return runCatching {
            termuxRootDir.walkTopDown()
                .filter { !java.nio.file.Files.isSymbolicLink(it.toPath()) && it.isFile }
                .sumOf { it.length() }
        }.getOrDefault(0L)
    }

    fun requestStopAndSwitch() {
        stopAndSwitchRequested = true
        activeConn?.let { conn ->
            runCatching { conn.disconnect() }
        }
        activeDownloadSession?.cancel()
    }

    fun mirrorAt(index: Int): DownloadMirror? = mirrorEntries.getOrNull(index)

    private fun orderedMirrorIndices(): List<Int> {
        val all = mirrorEntries.indices.toList()
        val effective = com.mineserve.mobile.data.MirrorUrlResolver.effectiveMirror(preferredMirror)
        val p = mirrorEntries.indexOfFirst { it == effective }
        return if (p <= 0) all else listOf(p) + all.filter { it != p }
    }

    fun probeMirror(index: Int): Boolean {
        val entry = mirrorEntries.getOrNull(index) ?: return false
        val url = bootstrapUrl(entry, termuxArch)
        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = PROBE_TIMEOUT_MS
                readTimeout = PROBE_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("Range", "bytes=0-1")
                setRequestProperty("User-Agent", USER_AGENT)
            }
            try {
                conn.responseCode in 200..299
            } finally {
                runCatching { conn.disconnect() }
            }
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun racingOrder(): List<Int> {
        val base = orderedMirrorIndices()
        if (base.size <= 1) return base
        val preferFirst = preferredMirror != DownloadMirror.Auto ||
            com.mineserve.mobile.data.MirrorUrlResolver.isChineseLocale()
        val head = if (preferFirst) listOf(base.first()) else emptyList()
        val rest = if (preferFirst) base.drop(1) else base
        if (rest.isEmpty()) return base

        val latency = ConcurrentHashMap<Int, Long>()
        withTimeoutOrNull(PROBE_TIMEOUT_MS + 2_000L) {
            coroutineScope {
                rest.map { idx ->
                    async(Dispatchers.IO) {
                        val startedAt = SystemClock.elapsedRealtime()
                        if (probeMirror(idx)) {
                            latency[idx] = SystemClock.elapsedRealtime() - startedAt
                        }
                    }
                }.awaitAll()
            }
        }

        val usableIdx = latency.entries.sortedBy { it.value }.map { it.key }
        val unusableIdx = rest.filter { !latency.containsKey(it) }
        return head + usableIdx + unusableIdx
    }

    private fun log(msg: String) {
        Log.i(TAG, msg)
        onLog?.invoke(msg)
    }

    fun deleteTermux(cleanCache: Boolean = true) {
        readyFile.delete()
        activeDownloadSession?.cancel()
        runCatching { activeConn?.disconnect() }
        deleteWithRetry(termuxRootDir)
        if (cleanCache) {
            deleteWithRetry(cacheZipDir)
        }
        log("Termux 终端运行环境已清理")
    }

    private fun deleteWithRetry(target: File, retries: Int = 4): Boolean {
        if (!FileOps.existsNoFollow(target)) return true
        repeat(retries) {
            if (FileOps.existsNoFollow(target)) {
                FileOps.deleteRecursively(target)
                if (FileOps.existsNoFollow(target)) {
                    runCatching { target.walkBottomUp().forEach { it.delete() } }
                }
            }
            if (!FileOps.existsNoFollow(target)) return true
            runCatching { Thread.sleep(150) }
        }
        return !FileOps.existsNoFollow(target)
    }

    suspend fun ensureInstalled(
        onProgress: (InstallPhase, Int) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        if (isReady()) {
            postSetup()
            onProgress(InstallPhase.DONE, 100)
            return@withContext true
        }
        readyFile.delete()
        try {
            cacheZipDir.mkdirs()
            val arch = termuxArch
            val rootfsZip = File(cacheZipDir, "bootstrap-$arch.zip")
            val expectedSha = bootstrapSha256[arch]
            val needDownload = !rootfsZip.isFile ||
                (expectedSha != null && !expectedSha.equals(sha256Hex(rootfsZip), ignoreCase = true))

            onProgress(InstallPhase.DOWNLOAD_ROOTFS, 5)
            if (needDownload) {
                if (rootfsZip.exists()) {
                    log("缓存的 Termux 安装包损坏，重新下载")
                    rootfsZip.delete()
                }
                downloadBootstrap(rootfsZip, arch) { pct ->
                    onProgress(InstallPhase.DOWNLOAD_ROOTFS, pct)
                }
            } else {
                log("复用本地缓存的 Termux 安装包")
            }

            onProgress(InstallPhase.EXTRACT_ROOTFS, 50)
            log("正在解压 Termux 运行环境...")
            deleteWithRetry(usrDir)
            usrDir.mkdirs()
            homeDir.mkdirs()
            tmpDir.mkdirs()
            extractZipToDir(rootfsZip, usrDir) { pct ->
                onProgress(InstallPhase.EXTRACT_ROOTFS, pct)
            }

            val bashFile = File(usrDir, "bin/bash")
            if (!FileOps.existsNoFollow(bashFile)) {
                throw IllegalStateException("解压后缺少 Termux bash 可执行文件")
            }
            bashFile.setExecutable(true, false)

            onProgress(InstallPhase.POST_SETUP, 90)
            log("正在配置 Termux 运行环境...")
            postSetup()

            readyFile.writeText(System.currentTimeMillis().toString())
            onSpeed?.invoke(0L, 0L)
            onProgress(InstallPhase.DONE, 100)
            log("Termux 终端运行环境安装完成")
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Termux bootstrap failed: ${e.message}", e)
            log("Termux 安装失败: ${e.message}")
            onSpeed?.invoke(0L, 0L)
            throw e
        } finally {
            _currentMirrorIndex.value = -1
        }
    }

    private suspend fun downloadBootstrap(
        targetZip: File,
        arch: String,
        onProgress: (Int) -> Unit
    ) {
        stopAndSwitchRequested = false
        log("开始下载 Termux 运行环境 (~30MB)...")
        var lastError: Exception? = null
        val failures = mutableListOf<String>()

        for (idx in racingOrder()) {
            _currentMirrorIndex.value = idx
            val mirror = mirrorEntries[idx]
            val url = bootstrapUrl(mirror, arch)
            val label = mirrorSources[idx]
            log("尝试 $label...")
            try {
                var attemptError: Exception? = null
                for (attempt in 0 until DOWNLOAD_RETRIES) {
                    try {
                        targetZip.delete()
                        val session = MultiThreadDownloader.DownloadSession()
                        activeDownloadSession = session
                        if (attempt > 0) log("$label 第 ${attempt + 1}/$DOWNLOAD_RETRIES 次重试")
                        if (DownloadPrefs.isEnabled()) {
                            MultiThreadDownloader.download(
                                url = url,
                                target = targetZip,
                                onProgress = { downloaded, total, speedBps ->
                                    if (total > 0) {
                                        val pct = 10 + (38 * downloaded / total).toInt()
                                        onProgress(pct.coerceIn(10, 48))
                                    }
                                    onSpeed?.invoke(downloaded, speedBps)
                                },
                                onLog = ::log,
                                session = session
                            )
                        } else {
                            httpDownload(url, targetZip, 10..48, onProgress)
                        }
                        if (targetZip.length() <= 0L) {
                            throw IllegalStateException("下载内容为空")
                        }
                        attemptError = null
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        attemptError = e
                    } finally {
                        activeDownloadSession = null
                    }
                }
                attemptError?.let { throw it }

                if (stopAndSwitchRequested) {
                    stopAndSwitchRequested = false
                    targetZip.delete()
                    log("已切换镜像源，跳过 $label")
                    lastError = RuntimeException("用户切换镜像源")
                    continue
                }

                val expected = bootstrapSha256[arch]
                if (expected != null && !expected.equals(sha256Hex(targetZip), ignoreCase = true)) {
                    targetZip.delete()
                    throw IllegalStateException("SHA-256 校验失败")
                }
                _currentMirrorIndex.value = -1
                return
            } catch (e: CancellationException) {
                _currentMirrorIndex.value = -1
                targetZip.delete()
                throw e
            } catch (e: Exception) {
                val detail = e.message ?: e.javaClass.simpleName
                log("$label 下载失败: $detail")
                failures += "$label: $detail"
                lastError = e
                targetZip.delete()
                if (stopAndSwitchRequested) {
                    stopAndSwitchRequested = false
                }
            }
        }
        _currentMirrorIndex.value = -1
        val summary = failures.joinToString("；").take(900)
        throw RuntimeException(summary.ifBlank { lastError?.message ?: "所有镜像源均下载失败" })
    }

    private fun httpDownload(
        urlStr: String,
        target: File,
        range: IntRange,
        onProgress: (Int) -> Unit
    ) {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
        }
        activeConn = conn
        conn.connect()
        val code = conn.responseCode
        if (code !in 200..299) {
            conn.disconnect()
            activeConn = null
            throw RuntimeException("HTTP $code")
        }
        val total = conn.contentLengthLong
        val input = conn.inputStream
        val output = FileOutputStream(target, false)
        val buf = ByteArray(64 * 1024)
        var read: Int
        var downloaded = 0L
        var lastProgressAt = 0L
        var lastSpeedAt = System.currentTimeMillis()
        var lastSpeedBytes = 0L
        try {
            while (input.read(buf).also { read = it } != -1) {
                if (stopAndSwitchRequested) {
                    throw RuntimeException("用户请求切换镜像源")
                }
                output.write(buf, 0, read)
                downloaded += read
                val now = System.currentTimeMillis()
                if (now - lastSpeedAt >= 500) {
                    val elapsedSec = (now - lastSpeedAt) / 1000.0
                    val bps = if (elapsedSec > 0) ((downloaded - lastSpeedBytes) / elapsedSec).toLong() else 0L
                    onSpeed?.invoke(downloaded, bps)
                    lastSpeedAt = now
                    lastSpeedBytes = downloaded
                }
                if (now - lastProgressAt >= 100) {
                    lastProgressAt = now
                    val pct = if (total > 0) {
                        range.first + ((range.last - range.first) * downloaded / total).toInt()
                    } else {
                        val mb = (downloaded / 1024 / 1024).toInt()
                        range.first + (mb.coerceAtMost(30) * (range.last - range.first) / 30)
                    }
                    onProgress(pct.coerceIn(range.first, range.last))
                }
            }
        } finally {
            runCatching { output.close() }
            runCatching { input.close() }
            runCatching { conn.disconnect() }
            activeConn = null
        }
        onSpeed?.invoke(downloaded, 0L)
    }

    private fun extractZipToDir(
        zipFile: File,
        destDir: File,
        onProgress: (Int) -> Unit
    ) {
        destDir.mkdirs()
        val canonicalDest = destDir.canonicalPath + File.separator
        val pool = Executors.newFixedThreadPool(EXTRACT_THREADS)
        val inflight = Semaphore(EXTRACT_THREADS * 4)
        val writeError = AtomicReference<Throwable?>(null)
        var fileCount = 0
        try {
            FileInputStream(zipFile).buffered(BUFFER_SIZE).use { fis ->
                ZipInputStream(fis).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        val entryName = entry.name.removePrefix("./")
                        val outFile = File(destDir, entryName)
                        if (!outFile.canonicalPath.startsWith(canonicalDest)) {
                            entry = zis.nextEntry
                            continue
                        }
                        if (entry.isDirectory) {
                            if (outFile.exists() && !outFile.isDirectory) outFile.delete()
                            outFile.mkdirs()
                        } else {
                            var parent = outFile.parentFile
                            while (parent != null && parent.exists() && !parent.isDirectory) {
                                parent.delete()
                                parent = parent.parentFile
                            }
                            outFile.parentFile?.mkdirs()
                            val payload = zis.readBytes()
                            val needExec = entryName.startsWith("bin/") ||
                                entryName.startsWith("libexec/") ||
                                entryName.startsWith("lib/apt/methods/")
                            fileCount++
                            if (fileCount % 250 == 0) {
                                val pct = 52 + (fileCount / 100).coerceAtMost(28)
                                onProgress(pct)
                            }
                            inflight.acquire()
                            pool.execute {
                                try {
                                    FileOutputStream(outFile).use { out -> out.write(payload) }
                                    if (needExec) outFile.setExecutable(true, false)
                                } catch (t: Throwable) {
                                    writeError.compareAndSet(null, t)
                                } finally {
                                    inflight.release()
                                }
                            }
                        }
                        entry = zis.nextEntry
                    }
                }
            }
            pool.shutdown()
            pool.awaitTermination(10, TimeUnit.MINUTES)
        } finally {
            pool.shutdownNow()
        }
        writeError.get()?.let { throw RuntimeException("解压写入失败: ${it.message}", it) }

        onProgress(82)
        val symlinksFile = File(destDir, "SYMLINKS.txt")
        if (symlinksFile.isFile) {
            symlinksFile.readLines().forEach { line ->
                val trimmed = line.trim()
                val arrowIdx = trimmed.indexOf("←")
                if (arrowIdx > 0) {
                    val target = trimmed.substring(0, arrowIdx).trim()
                    val linkPath = trimmed.substring(arrowIdx + 1).trim().removePrefix("./")
                    val linkFile = File(destDir, linkPath)
                    if (!linkFile.canonicalPath.startsWith(canonicalDest) &&
                        !linkFile.parentFile?.canonicalPath.orEmpty().startsWith(canonicalDest.trimEnd(File.separatorChar))
                    ) {
                        return@forEach
                    }
                    if (FileOps.existsNoFollow(linkFile)) {
                        if (linkFile.isDirectory) FileOps.deleteRecursively(linkFile) else linkFile.delete()
                    }
                    linkFile.parentFile?.mkdirs()
                    runCatching { Os.symlink(target, linkFile.absolutePath) }
                }
            }
        }

        listOf("bin", "lib/apt/methods", "libexec").forEach { rel ->
            File(destDir, rel).listFiles()?.forEach { f ->
                if (f.isFile) f.setExecutable(true, false)
            }
        }
    }

    internal fun postSetup() {
        usrDir.mkdirs()
        homeDir.mkdirs()
        tmpDir.mkdirs()
        File(usrDir, "tmp").mkdirs()

        // 在 PRoot 挂载下，Termux 看到的前缀即为标准 /data/data/com.termux/files/usr
        listOf(
            "etc/apt/apt.conf.d",
            "etc/apt/sources.list.d",
            "var/lib/apt/lists/partial",
            "var/cache/apt/archives/partial",
            "var/lib/dpkg/updates",
            "var/lib/dpkg/info",
            "var/lib/dpkg/triggers",
            "var/log/apt"
        ).forEach { File(usrDir, it).mkdirs() }

        val effectiveMirror = if (preferredAptMirror == AptMirror.Official) AptMirror.Tuna else preferredAptMirror
        val sourcesFile = File(usrDir, "etc/apt/sources.list")
        sourcesFile.writeText("deb ${effectiveMirror.url} stable main\n")

        val aptConfDropIn = File(usrDir, "etc/apt/apt.conf.d/99-minexa.conf")
        aptConfDropIn.writeText(
            """
            Acquire::http::Timeout "30";
            Acquire::https::Timeout "30";
            Acquire::Retries "2";
            """.trimIndent() + "\n"
        )

        val sslCertsDir = File(usrDir, "etc/ssl/certs").apply { mkdirs() }
        val tlsDir = File(usrDir, "etc/tls").apply { mkdirs() }
        val caBundle = File(sslCertsDir, "ca-certificates.crt")
        val existingCa = runCatching {
            if (caBundle.isFile && caBundle.length() > 0L) caBundle.readText() else ""
        }.getOrDefault("")
        val systemCerts = collectSystemCaCerts()
        if (systemCerts.isNotEmpty()) {
            val merged = mergeCaBundles(existingCa, systemCerts)
            if (merged.isNotEmpty()) caBundle.writeText(merged)
        }
        val tlsCertPem = File(tlsDir, "cert.pem")
        if (caBundle.isFile && caBundle.length() > 0L &&
            (!FileOps.existsNoFollow(tlsCertPem) || tlsCertPem.length() == 0L)
        ) {
            runCatching { caBundle.copyTo(tlsCertPem, overwrite = true) }
        }

        val bashrc = File(homeDir, ".bashrc")
        if (!bashrc.isFile) {
            bashrc.writeText(
                """
                export PREFIX="$TERMUX_GUEST_USR"
                export HOME="$TERMUX_GUEST_HOME"
                export TMPDIR="$TERMUX_GUEST_USR/tmp"
                export SSL_CERT_FILE="$TERMUX_GUEST_USR/etc/tls/cert.pem"
                export CURL_CA_BUNDLE="$TERMUX_GUEST_USR/etc/tls/cert.pem"
                PS1='\[\e[36m\]termux\[\e[0m\]:\[\e[34m\]\w\[\e[0m\]\$ '
                """.trimIndent() + "\n"
            )
        }
    }

    private fun collectSystemCaCerts(): List<String> {
        val dirs = listOf(
            "/system/etc/security/cacerts",
            "/apex/com.android.conscrypt/cacerts",
            "/system/etc/security/cacerts_google",
            "/product/etc/security/cacerts"
        )
        val out = mutableListOf<String>()
        for (dirPath in dirs) {
            val dir = File(dirPath)
            if (!dir.isDirectory) continue
            val files = runCatching { dir.listFiles() }.getOrNull() ?: continue
            for (f in files) {
                if (!f.isFile) continue
                val text = runCatching { f.readText() }.getOrNull() ?: continue
                if (text.contains("BEGIN CERTIFICATE")) out += text
            }
        }
        return out
    }

    private fun mergeCaBundles(existing: String, incoming: List<String>): String {
        val seen = HashSet<String>()
        val sb = StringBuilder()
        fun append(text: String) {
            var from = 0
            val endMark = "-----END CERTIFICATE-----"
            while (true) {
                val begin = text.indexOf("-----BEGIN CERTIFICATE-----", from)
                if (begin < 0) return
                val end = text.indexOf(endMark, begin)
                if (end < 0) return
                val block = text.substring(begin, end + endMark.length)
                if (seen.add(block)) {
                    sb.append(block).append('\n')
                }
                from = end + endMark.length
            }
        }
        append(existing)
        incoming.forEach(::append)
        return sb.toString()
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).buffered().use { input ->
            val buf = ByteArray(8192)
            var n: Int
            while (input.read(buf).also { n = it } != -1) {
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private val termuxArch: String
        get() = when {
            Build.SUPPORTED_ABIS.any { it.startsWith("arm64") } -> "aarch64"
            Build.SUPPORTED_ABIS.any { it.startsWith("x86_64") } -> "x86_64"
            Build.SUPPORTED_ABIS.any { it.startsWith("arm") } -> "arm"
            else -> "aarch64"
        }

    enum class InstallPhase(val labelRes: Int) {
        DOWNLOAD_ROOTFS(R.string.s70),
        EXTRACT_ROOTFS(R.string.s71),
        POST_SETUP(R.string.s72),
        DONE(R.string.s73)
    }

    companion object {
        private const val TAG = "TermuxBootstrap"
        private const val DOWNLOAD_RETRIES = 2
        private const val PROBE_TIMEOUT_MS = 8_000
        private const val EXTRACT_THREADS = 4
        private const val BUFFER_SIZE = 128 * 1024
        private const val USER_AGENT = "Mineoxa/1.0 (Android)"

        const val BOOTSTRAP_VERSION = "bootstrap-2026.05.24-r1%2Bapt.android-7"
        const val BOOTSTRAP_RELEASE_TAG = "termux-bootstrap-2026.05.24"
        const val TERMUX_GUEST_USR = "/data/data/com.termux/files/usr"
        const val TERMUX_GUEST_HOME = "/data/data/com.termux/files/home"

        internal val bootstrapSha256 = mapOf(
            "aarch64" to "1f48f4d05da9fab3ce74fb1d9b137fdbc745ba1f7a6f9e8f743fd89b7047d17b",
            "arm" to "99b52156285beffbd79b565b7598ffca2e56fe2ee5e82531c4cdfcfc74d11eb2",
            "i686" to "849417137d11c5665ed4d0ec3385edd4b7acf531d236f478aa78c22e4068891e",
            "x86_64" to "2addf378b964f4258504eb0ac439248b7d261b57efedfbdd6a9a26f82c294875"
        )

        fun bootstrapUrl(mirror: DownloadMirror, arch: String = "aarch64"): String = when {
            mirror == DownloadMirror.Gitee && arch == "aarch64" ->
                "https://gitee.com/minexa-assets/runtime-assets/releases/download/$BOOTSTRAP_RELEASE_TAG/bootstrap-$arch.zip"
            mirror == DownloadMirror.Gitee ->
                "https://ghfast.top/https://github.com/Minexa-Assets/runtime-assets/releases/download/$BOOTSTRAP_RELEASE_TAG/bootstrap-$arch.zip"
            else ->
                "${mirror.proxyPrefix}https://github.com/Minexa-Assets/runtime-assets/releases/download/$BOOTSTRAP_RELEASE_TAG/bootstrap-$arch.zip"
        }
    }
}
