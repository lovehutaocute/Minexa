package com.mineserve.mobile.runtime

import com.mineserve.mobile.data.AptMirror
import com.mineserve.mobile.data.MultiThreadDownloader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.Locale

/**
 * 纯 Kotlin 实现的 Termux APT 客户端（`Packages` 索引解析 + 依赖闭包求解 + SHA256 校验 + `.deb` 解包）。
 *
 * 彻底替代 Termux 的 `apt-get` / `dpkg` / `dpkg-deb` / `gpgv` / `perl` 外部进程与 21 个预置 `.so`。
 */
object TermuxAptClient {

    private const val USER_AGENT = "Debian APT-HTTP/1.3 (Minexa)"
    private const val INDEX_CACHE_TTL_MS = 6L * 60 * 60 * 1000
    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 25_000

    /**
     * 服务端无头 JVM 不需要的音频/桌面 X11 传递依赖。
     * Termux 的 `openjdk-*` 硬依赖 `alsa-plugins`，会额外拉入 25 个音频/X11 包；
     * 裁剪它们后只下载安装核心 JVM + Bionic 兼容库 + AWT 图形/字体最小闭包。
     */
    val HEADLESS_JDK_EXCLUDED_DEPS: Set<String> = setOf(
        "alsa-plugins",
        "alsa-lib",
        "pulseaudio",
        "libwebrtc-audio-processing",
        "speexdsp",
        "libsndfile",
        "libsoxr",
        "libltdl",
        "dbus",
        "libx11",
        "libxcb",
        "libxau",
        "libxdmcp",
        "xorgproto",
        "xorg-util-macros"
    )

    /**
     * Termux 上游将其标为 `Essential: yes`，因此像 `libandroid-spawn` 这类明确动态链接
     * `libc++_shared.so` 的包不会在 `Depends:` 中列出它们。无 Bootstrap 模式下必须显式补齐。
     */
    val ESSENTIAL_RUNTIME_LIBS: List<String> = listOf(
        "libc++",
        "libandroid-support"
    )

    data class AptPackage(
        val name: String,
        val version: String,
        val depends: List<List<String>>,
        val provides: List<String>,
        val filename: String,
        val size: Long,
        val sha256: String?,
        val repoBaseUrl: String
    ) {
        fun downloadUrl(): String =
            repoBaseUrl.trimEnd('/') + "/" + filename.trimStart('/')
    }

    data class AptRepo(
        val baseUrl: String,
        val dist: String,
        val component: String
    ) {
        fun indexCandidateUrls(): List<String> {
            val base = baseUrl.trimEnd('/')
            val prefix = "$base/dists/$dist/$component/binary-aarch64"
            return listOf("$prefix/Packages.gz", "$prefix/Packages.xz", "$prefix/Packages")
        }
    }

    class AptIndex(
        val byName: Map<String, AptPackage>,
        val providers: Map<String, List<AptPackage>>
    ) {
        fun find(name: String): AptPackage? =
            byName[name] ?: providers[name]?.firstOrNull()
    }

    data class InstallResult(
        val success: Boolean,
        val installedPackages: List<String>,
        val filesWritten: Int,
        val error: String? = null
    )

    fun turRepos(): List<AptRepo> = listOf(
        AptRepo("https://tur.kcubeterm.com", "tur-packages", "tur"),
        AptRepo("https://tur.kcubeterm.com", "tur-packages", "tur-on-device"),
        AptRepo("https://tur.kcubeterm.com", "tur-packages", "tur-continuous")
    )

    fun mainRepoCandidates(preferred: AptMirror): List<AptRepo> {
        val mirrors = buildList {
            if (!preferred.retired) add(preferred)
            AptMirror.active.forEach { if (it != preferred) add(it) }
        }
        return mirrors.map { AptRepo(it.url, "stable", "main") }
    }

    /** 解析 RFC822 格式的 APT `Packages` 文本。 */
    fun parsePackages(indexText: String, repoBaseUrl: String): List<AptPackage> {
        val out = ArrayList<AptPackage>()
        val normalized = indexText.replace("\r\n", "\n")
        for (block in normalized.split("\n\n")) {
            if (block.isBlank()) continue
            val fields = HashMap<String, String>()
            var lastKey: String? = null
            for (line in block.lines()) {
                if (line.isEmpty()) continue
                if (line[0] == ' ' || line[0] == '\t') {
                    if (lastKey != null) {
                        fields[lastKey] = fields[lastKey].orEmpty() + "\n" + line.trim()
                    }
                    continue
                }
                val colon = line.indexOf(':')
                if (colon <= 0) continue
                val key = line.substring(0, colon).trim()
                val value = line.substring(colon + 1).trim()
                fields[key] = value
                lastKey = key
            }
            val pkg = fields["Package"]?.takeIf { it.isNotEmpty() } ?: continue
            val filename = fields["Filename"]?.takeIf { it.isNotEmpty() } ?: continue
            val version = fields["Version"].orEmpty()
            val dependsRaw = listOfNotNull(fields["Pre-Depends"], fields["Depends"])
                .filter { it.isNotBlank() }
                .joinToString(", ")
            val depends = parseDependencyGroups(dependsRaw)
            val provides = parsePackageNames(fields["Provides"].orEmpty())
            val size = fields["Size"]?.toLongOrNull() ?: 0L
            val sha256 = fields["SHA256"]?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.length == 64 }
            out.add(
                AptPackage(
                    name = pkg,
                    version = version,
                    depends = depends,
                    provides = provides,
                    filename = filename,
                    size = size,
                    sha256 = sha256,
                    repoBaseUrl = repoBaseUrl
                )
            )
        }
        return out
    }

    /** 求解从 [roots] 出发的传递依赖闭包（返回去重后的包列表，基础依赖尽量排在前面）。 */
    fun resolveClosure(
        roots: List<String>,
        index: AptIndex,
        excludedPackages: Set<String> = emptySet()
    ): List<AptPackage> {
        val visited = LinkedHashSet<String>()
        val result = ArrayList<AptPackage>()
        val queue = ArrayDeque<String>()
        roots.forEach { queue.add(it) }
        ESSENTIAL_RUNTIME_LIBS.forEach { dep ->
            if (dep !in excludedPackages && dep !in roots && index.find(dep) != null) {
                queue.add(dep)
            }
        }

        while (queue.isNotEmpty()) {
            val req = queue.removeFirst()
            if (req in excludedPackages) continue
            val pkg = index.find(req) ?: continue
            if (pkg.name in excludedPackages) continue
            if (!visited.add(pkg.name)) continue
            result.add(pkg)
            for (alternatives in pkg.depends) {
                val chosen = alternatives.firstOrNull { alt ->
                    alt !in excludedPackages && index.find(alt) != null
                }
                if (chosen != null) {
                    val resolvedName = index.find(chosen)?.name
                    if (resolvedName != null && resolvedName !in visited) {
                        queue.add(resolvedName)
                    }
                }
            }
        }
        return result.reversed()
    }

    /** 加载并合并主仓库与（可选）TUR 仓库索引。 */
    suspend fun loadIndex(
        cacheDir: File,
        preferredMirror: AptMirror,
        includeTur: Boolean,
        forceRefresh: Boolean = false,
        onLog: (String) -> Unit = {}
    ): AptIndex? = withContext(Dispatchers.IO) {
        val allPackages = ArrayList<AptPackage>()
        var mainLoaded = false
        for (repo in mainRepoCandidates(preferredMirror)) {
            val pkgs = fetchRepoIndex(repo, cacheDir, forceRefresh, onLog)
            if (pkgs != null && pkgs.isNotEmpty()) {
                allPackages.addAll(pkgs)
                mainLoaded = true
                onLog("[apt] 主源索引已就绪：${hostOf(repo.baseUrl)}（${pkgs.size} 个包）")
                break
            }
        }
        if (!mainLoaded) {
            onLog("[apt] 所有主源镜像均不可用，无法获取包索引")
            return@withContext null
        }

        if (includeTur) {
            var turCount = 0
            for (repo in turRepos()) {
                val pkgs = fetchRepoIndex(repo, cacheDir, forceRefresh, onLog)
                if (pkgs != null && pkgs.isNotEmpty()) {
                    allPackages.addAll(pkgs)
                    turCount += pkgs.size
                }
            }
            if (turCount > 0) {
                onLog("[apt] TUR 源索引已就绪（$turCount 个包）")
            } else {
                onLog("[apt] 警告：未能拉取 TUR 源索引，openjdk-11 可能不可用")
            }
        }

        buildIndex(allPackages)
    }

    internal fun buildIndex(packages: List<AptPackage>): AptIndex {
        val byName = LinkedHashMap<String, AptPackage>(packages.size)
        val providers = HashMap<String, MutableList<AptPackage>>()
        for (p in packages) {
            val prev = byName[p.name]
            if (prev == null || compareDebianVersions(p.version, prev.version) > 0) {
                byName[p.name] = p
            }
            for (v in p.provides) {
                providers.getOrPut(v) { ArrayList(2) }.add(p)
            }
        }
        return AptIndex(byName, providers)
    }

    /** 标准 Debian/dpkg 版本号比较（支持 epoch `:`、`~` 优先于末尾、数字段数值比较）。 */
    fun compareDebianVersions(a: String, b: String): Int {
        if (a == b) return 0
        fun splitEpoch(v: String): Pair<Long, String> {
            val colon = v.indexOf(':')
            if (colon <= 0) return 0L to v
            val epoch = v.substring(0, colon).toLongOrNull() ?: return 0L to v
            return epoch to v.substring(colon + 1)
        }
        fun splitRevision(v: String): Pair<String, String> {
            val dash = v.lastIndexOf('-')
            return if (dash >= 0) v.substring(0, dash) to v.substring(dash + 1) else v to ""
        }
        val (epochA, restA) = splitEpoch(a)
        val (epochB, restB) = splitEpoch(b)
        if (epochA != epochB) return epochA.compareTo(epochB)
        val (upA, revA) = splitRevision(restA)
        val (upB, revB) = splitRevision(restB)
        val cmpUp = compareDpkgPart(upA, upB)
        return if (cmpUp != 0) cmpUp else compareDpkgPart(revA, revB)
    }

    private fun compareDpkgPart(a: String, b: String): Int {
        var i = 0
        var j = 0
        fun charOrder(c: Char): Int = when {
            c == '~' -> -1
            c.isLetter() -> c.code
            else -> c.code + 256
        }
        while (i < a.length || j < b.length) {
            while ((i < a.length && !a[i].isDigit()) || (j < b.length && !b[j].isDigit())) {
                val ac = if (i < a.length) charOrder(a[i]) else 0
                val bc = if (j < b.length) charOrder(b[j]) else 0
                if (ac != bc) return ac.compareTo(bc)
                i++; j++
            }
            while (i < a.length && a[i] == '0') i++
            while (j < b.length && b[j] == '0') j++
            val iStart = i
            val jStart = j
            while (i < a.length && a[i].isDigit()) i++
            while (j < b.length && b[j].isDigit()) j++
            val lenA = i - iStart
            val lenB = j - jStart
            if (lenA != lenB) return lenA.compareTo(lenB)
            for (k in 0 until lenA) {
                val c = a[iStart + k].compareTo(b[jStart + k])
                if (c != 0) return c
            }
        }
        return 0
    }

    /**
     * 解析依赖并下载、校验 SHA256 后解包安装到 [targetDir]。
     *
     * 默认会剔除 Termux 硬编码路径前缀 `/data/data/com.termux/files/usr/`，
     * 并将 `.so` 库设为 `0444` 只读。
     */
    suspend fun installPackages(
        rootPackages: List<String>,
        targetDir: File,
        cacheDir: File,
        preferredMirror: AptMirror,
        includeTur: Boolean = false,
        excludedDeps: Set<String> = emptySet(),
        forceRefreshIndex: Boolean = false,
        skipInstalledDeps: Boolean = true,
        onProgress: (Int) -> Unit = {},
        onLog: (String) -> Unit = {}
    ): InstallResult = withContext(Dispatchers.IO) {
        val index = loadIndex(cacheDir, preferredMirror, includeTur, forceRefreshIndex, onLog)
            ?: return@withContext InstallResult(false, emptyList(), 0, "无法拉取 APT 软件源索引")

        val missingRoots = rootPackages.filter { index.find(it) == null }
        if (missingRoots.isNotEmpty()) {
            val msg = "APT 索引中未找到包: ${missingRoots.joinToString(", ")}"
            onLog("[apt] $msg")
            return@withContext InstallResult(false, emptyList(), 0, msg)
        }

        val fullClosure = resolveClosure(rootPackages, index, excludedDeps)
        val rootSet = rootPackages.toSet()
        val manifestFile = File(targetDir, "var/lib/minexa-apt-installed.tsv")
        val recorded = if (!forceRefreshIndex && skipInstalledDeps) readInstalledManifest(manifestFile) else emptyMap()
        val closure = fullClosure.filter { pkg ->
            if (forceRefreshIndex || !skipInstalledDeps || pkg.name in rootSet) return@filter true
            val entry = recorded[pkg.name] ?: return@filter true
            val (ver, sampleRel) = entry
            val sampleExists = sampleRel.isNotEmpty() && File(targetDir, sampleRel).exists()
            !(ver == pkg.version && sampleExists)
        }
        val skippedCount = fullClosure.size - closure.size
        val totalBytes = closure.sumOf { maxOf(it.size, 1L) }.coerceAtLeast(1L)
        onLog(
            "[apt] 依赖求解完成：共 ${fullClosure.size} 个包" +
                (if (skippedCount > 0) "（跳过已装不变依赖 $skippedCount 个）" else "") +
                "，需下载 ${closure.size} 个，预计 ${String.format(Locale.US, "%.1f", totalBytes / (1024.0 * 1024.0))} MB"
        )

        val downloadTempDir = File(cacheDir, "apt-deb-tmp").apply { mkdirs() }
        val installed = ArrayList<String>()
        val updatedManifest = LinkedHashMap(readInstalledManifest(manifestFile))
        var filesWritten = 0
        var downloadedAccumulated = 0L

        try {
            for (pkg in closure) {
                val debFile = File(downloadTempDir, "${pkg.name}_${pkg.version}.deb".replace('/', '_'))
                if (debFile.exists()) debFile.delete()
                val pkgUrl = pkg.downloadUrl()
                onLog("[apt] 下载 ${pkg.name} (${pkg.version})...")
                var downloaded = false
                var lastErr: Throwable? = null

                // 先用首选仓库下载，失败再尝试其它健康镜像同路径
                val candidateUrls = buildList {
                    add(pkgUrl)
                    if (!pkgUrl.startsWith("https://tur.kcubeterm.com")) {
                        AptMirror.active.forEach { mirror ->
                            val alt = mirror.url.trimEnd('/') + "/" + pkg.filename.trimStart('/')
                            if (alt != pkgUrl) add(alt)
                        }
                    }
                }

                for (url in candidateUrls) {
                    try {
                        MultiThreadDownloader.download(
                            url = url,
                            target = debFile,
                            onProgress = { done, _, _ ->
                                val pct = (((downloadedAccumulated + done) * 85L) / totalBytes)
                                    .toInt().coerceIn(0, 85)
                                onProgress(pct)
                            },
                            onLog = null
                        )
                        if (pkg.sha256 != null) {
                            val actual = sha256Hex(debFile)
                            if (actual != pkg.sha256) {
                                debFile.delete()
                                throw IllegalStateException("${pkg.name} SHA256 校验失败")
                            }
                        }
                        downloaded = true
                        break
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        lastErr = e
                        debFile.delete()
                    }
                }

                if (!downloaded) {
                    val msg = "下载失败 ${pkg.name}: ${lastErr?.message ?: "未知错误"}"
                    onLog("[apt] $msg")
                    writeInstalledManifest(manifestFile, updatedManifest)
                    return@withContext InstallResult(false, installed, filesWritten, msg)
                }

                downloadedAccumulated += maxOf(pkg.size, debFile.length())
                val stats = DebArchiveExtractor.extractDebToDirectory(
                    deb = debFile,
                    targetRoot = targetDir,
                    readOnlySharedLibs = true,
                    onLog = onLog
                )
                filesWritten += stats.filesWritten
                installed.add(pkg.name)
                updatedManifest[pkg.name] = pkg.version to stats.firstExtractedPath.orEmpty()
                debFile.delete()
            }
            writeInstalledManifest(manifestFile, updatedManifest)
            onProgress(100)
            InstallResult(true, installed, filesWritten)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            val msg = "APT 安装异常: ${e.message ?: e.javaClass.simpleName}"
            onLog("[apt] $msg")
            InstallResult(false, installed, filesWritten, msg)
        } finally {
            runCatching { downloadTempDir.deleteRecursively() }
        }
    }

    /** 生成零 `fc-cache` 依赖的轻量 `fonts.conf`，复用 Android `/system/fonts` 与解压字体。 */
    fun writeNativeFontConfig(fontsRootDir: File): File {
        val etcFonts = File(fontsRootDir, "etc/fonts").apply { mkdirs() }
        val conf = File(etcFonts, "fonts.conf")
        val cacheDir = File(fontsRootDir, "var/cache/fontconfig").apply { mkdirs() }
        val localFonts = File(fontsRootDir, "share/fonts").apply { mkdirs() }
        val xml = buildString {
            appendLine("""<?xml version="1.0"?>""")
            appendLine("""<!DOCTYPE fontconfig SYSTEM "urn:fontconfig:fonts.dtd">""")
            appendLine("""<fontconfig>""")
            appendLine("""  <dir>${localFonts.absolutePath}</dir>""")
            appendLine("""  <dir>/system/fonts</dir>""")
            appendLine("""  <dir>/product/fonts</dir>""")
            appendLine("""  <cachedir>${cacheDir.absolutePath}</cachedir>""")
            appendLine("""  <config></config>""")
            appendLine("""</fontconfig>""")
        }
        conf.writeText(xml, Charsets.UTF_8)
        return conf
    }

    private fun fetchRepoIndex(
        repo: AptRepo,
        cacheDir: File,
        forceRefresh: Boolean,
        onLog: (String) -> Unit
    ): List<AptPackage>? {
        val repoKey = (hostOf(repo.baseUrl) + "_" + repo.dist + "_" + repo.component)
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val indexCacheDir = File(cacheDir, "apt-index").apply { mkdirs() }
        val cachedFile = File(indexCacheDir, "$repoKey.Packages")
        if (!forceRefresh && cachedFile.isFile &&
            System.currentTimeMillis() - cachedFile.lastModified() < INDEX_CACHE_TTL_MS &&
            cachedFile.length() > 1024
        ) {
            val parsed = runCatching { parsePackages(cachedFile.readText(Charsets.UTF_8), repo.baseUrl) }.getOrNull()
            if (!parsed.isNullOrEmpty()) return parsed
        }

        for (url in repo.indexCandidateUrls()) {
            val bytes = downloadSmallBytes(url) ?: continue
            val text = runCatching {
                val rawStream = if (url.endsWith(".gz") || url.endsWith(".xz")) {
                    ArchiveStreams.detectAndDecompress(bytes.inputStream())
                } else {
                    bytes.inputStream()
                }
                rawStream.use { String(it.readBytes(), Charsets.UTF_8) }
            }.getOrNull() ?: continue
            if (!text.contains("Package: ")) continue
            runCatching {
                FileOutputStream(cachedFile).use { it.write(text.toByteArray(Charsets.UTF_8)) }
            }
            val parsed = parsePackages(text, repo.baseUrl)
            if (parsed.isNotEmpty()) return parsed
        }
        onLog("[apt] 索引拉取失败: ${repo.baseUrl} (${repo.component})")
        return null
    }

    private fun downloadSmallBytes(urlStr: String): ByteArray? = runCatching {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept-Encoding", "identity")
        }
        try {
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun parseDependencyGroups(raw: String): List<List<String>> {
        if (raw.isBlank()) return emptyList()
        return raw.split(',').mapNotNull { group ->
            val alts = group.split('|').mapNotNull { token ->
                val clean = token.trim()
                    .substringBefore('(')
                    .substringBefore(':')
                    .trim()
                clean.takeIf { it.isNotEmpty() }
            }
            alts.takeIf { it.isNotEmpty() }
        }
    }

    private fun parsePackageNames(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return raw.split(',').mapNotNull { token ->
            token.trim().substringBefore('(').substringBefore(':').trim().takeIf { it.isNotEmpty() }
        }
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(64 * 1024).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun readInstalledManifest(manifestFile: File): Map<String, Pair<String, String>> {
        if (!manifestFile.isFile) return emptyMap()
        val out = LinkedHashMap<String, Pair<String, String>>()
        runCatching {
            manifestFile.forEachLine(Charsets.UTF_8) { line ->
                val parts = line.split('\t')
                if (parts.size >= 2 && parts[0].isNotBlank()) {
                    out[parts[0]] = parts[1] to (parts.getOrNull(2) ?: "")
                }
            }
        }
        return out
    }

    private fun writeInstalledManifest(manifestFile: File, entries: Map<String, Pair<String, String>>) {
        runCatching {
            manifestFile.parentFile?.mkdirs()
            val body = entries.entries.joinToString("\n") { (name, pair) ->
                "$name\t${pair.first}\t${pair.second}"
            }
            manifestFile.writeText(if (body.isEmpty()) "" else "$body\n", Charsets.UTF_8)
        }
    }

    private fun hostOf(url: String): String =
        url.substringAfter("://").substringBefore('/')
}
