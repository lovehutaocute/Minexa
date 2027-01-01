package com.mineserve.mobile.data

import java.io.EOFException
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipFile
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

data class AppRelease(val tag: String, val notes: String, val apkUrls: List<String>, val releaseUrl: String)

/**
 * GitHub Release 响应体。
 *
 * `body` 必须可空：发布说明为空时 GitHub 返回的是 `"body": null` 而不是 `""`。
 * kotlinx.serialization 的默认值只在**键缺失**时生效，键存在但值为 null 会直接抛
 * SerializationException（`Expected string literal but 'null' literal was found at path: $.body`），
 * 导致整个「检测更新」失败——v1.2.6 的发布说明留空后线上就踩到了这个坑。
 */
@Serializable internal data class ReleaseDto(
    val tag_name: String = "",
    val html_url: String = "",
    val body: String? = null,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<AssetDto> = emptyList()
)
@Serializable internal data class AssetDto(val name: String = "", val browser_download_url: String = "")

/**
 * 可取消的阻塞 HTTP 请求句柄。
 *
 * 解决原先 `coroutineScope` + `HttpURLConnection` 的关键缺陷：
 * 取消协程并不会打断阻塞中的 `connect()` / `readText()`，导致即便最快端点 200ms 返回，
 * `coroutineScope` 仍会死等被墙/挂起的慢端点直到 6~14 秒超时才真正返回。
 */
internal class ActiveHttpCall {
    private val cancelled = AtomicBoolean(false)
    private val currentConnection = AtomicReference<HttpURLConnection?>(null)

    val isCancelled: Boolean get() = cancelled.get()

    fun attach(connection: HttpURLConnection) {
        currentConnection.set(connection)
        if (cancelled.get()) {
            disconnectAsync(connection)
        }
    }

    fun detach(connection: HttpURLConnection) {
        currentConnection.compareAndSet(connection, null)
    }

    fun cancel() {
        if (cancelled.compareAndSet(false, true)) {
            val conn = currentConnection.getAndSet(null)
            if (conn != null) {
                disconnectAsync(conn)
            }
        }
    }

    private companion object {
        private val disconnectExecutor = Executors.newCachedThreadPool { r ->
            Thread(r, "app-update-disconnect").apply { isDaemon = true }
        }

        private fun disconnectAsync(connection: HttpURLConnection) {
            disconnectExecutor.execute { runCatching { connection.disconnect() } }
        }
    }
}

internal class ReleaseMissingAssetException(val tag: String) :
    IllegalStateException("release $tag has no ARM64 APK")

internal data class ReleaseSource(
    val name: String,
    /** 是否为权威直连源（不受第三方代理缓存延迟影响）。 */
    val authoritative: Boolean,
    /** 是否携带完整 Release 元信息（精确资产列表 + 原始 Markdown 更新日志）。 */
    val richMetadata: Boolean,
    val fetch: (ActiveHttpCall) -> AppRelease?
)

object AppUpdateService {
    private const val REPO = "lovehutaocute/Mineoxa"
    private const val API = "https://api.github.com/repos/$REPO/releases/latest"
    private const val ATOM_FEED = "https://github.com/$REPO/releases.atom"
    const val PROJECT_URL = "https://github.com/$REPO"
    private const val PRIMARY_APK_NAME = "Mineoxa-arm64-v8a-release.apk"
    private val LEGACY_APK_NAMES = listOf(
        "Minexa-arm64-v8a-release.apk",
        "MineServeMobile-arm64-v8a-release.apk"
    )
    private const val USER_AGENT = "Mineoxa-Android"

    private const val CONNECT_TIMEOUT_MS = 4_500
    private const val READ_TIMEOUT_MS = 6_000
    internal const val DEFAULT_OVERALL_TIMEOUT_MS = 10_000L
    internal const val DEFAULT_FRESHNESS_GRACE_MS = 2_000L
    internal const val DEFAULT_RICH_UPGRADE_GRACE_MS = 700L

    private val raceExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "app-update-probe").apply { isDaemon = true }
    }

    // coerceInputValues：把上游写成 null 的字段归一到默认值，避免个别字段为 null 就整包解析失败。
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    private val entryRegex = Regex("<entry\\b[^>]*>(.*?)</entry>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val tagLinkRegex = Regex("""releases/tag/([^"'/?#<>\s]+)""")
    private val idTagRegex = Regex("""<id>[^<]*/Repository/\d+/([^<]+)</id>""", RegexOption.IGNORE_CASE)
    private val contentRegex = Regex("<content\\b[^>]*>(.*?)</content>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val prereleaseTokenRegex = Regex("""(?i)(?:^|[-_.])(alpha|beta|rc|pre|preview|dev|snapshot)(?:[-_.\d]|$)""")

    suspend fun latest(currentVersion: String): AppRelease? =
        latestFromSources(currentVersion = currentVersion, sources = defaultReleaseSources())

    /**
     * 多源并发竞速 + 新鲜度感知的版本检测核心。
     *
     * 解决三类线上问题：
     * 1. **提示显示延迟**：采用独立守护线程池 + [ActiveHttpCall] 主动断连，最快有效源返回后
     *    立即交付结果，不再因 `coroutineScope` 等待慢/被墙端点超时而白等 6~14 秒。
     * 2. **检测不稳定**：同时覆盖 GitHub API（直连 + 代理）与 Releases Atom 订阅源（直连 + 多个
     *    GitHub 代理，不受 `api.github.com` 每小时 60 次限流影响），且直连遇到偶发 SSL EOF 时
     *    自动做一次 150ms 快速重试。
     * 3. **偶尔无法检测到更新**：
     *    - 端点内严格校验 `tag_name` 与 APK 资产，代理返回 200 错误页/残缺 JSON 不会误判为成功；
     *    - 若代理缓存返回旧版本（`<= currentVersion`），不会立刻放弃，而是给权威直连源与其他代理
     *      留出短新鲜度窗口（[freshnessGraceMs]），避免陈旧 CDN 缓存掩盖刚发布的新版本；
     *    - 若 Atom 源先发现新版本，给 API 源留出极短窗口（[richUpgradeGraceMs]）补全原始更新日志与
     *      精确资产地址，超时则直接交付 Atom 结果。
     */
    internal suspend fun latestFromSources(
        currentVersion: String,
        sources: List<ReleaseSource>,
        overallTimeoutMs: Long = DEFAULT_OVERALL_TIMEOUT_MS,
        freshnessGraceMs: Long = DEFAULT_FRESHNESS_GRACE_MS,
        richUpgradeGraceMs: Long = DEFAULT_RICH_UPGRADE_GRACE_MS
    ): AppRelease? = withContext(Dispatchers.IO) {
        if (sources.isEmpty()) throw IllegalStateException("no update sources configured")

        data class SourceOutcome(val source: ReleaseSource, val result: Result<AppRelease>)

        val outcomes = Channel<SourceOutcome>(Channel.UNLIMITED)
        val calls = sources.map { ActiveHttpCall() }

        sources.forEachIndexed { index, source ->
            val call = calls[index]
            raceExecutor.execute {
                val outcome = if (call.isCancelled) {
                    SourceOutcome(source, Result.failure(CancellationException("cancelled")))
                } else {
                    val result = runCatching {
                        val release = source.fetch(call)
                            ?: throw IllegalStateException("${source.name}: invalid or empty release")
                        if (!isValidVersionTag(release.tag) || release.apkUrls.isEmpty()) {
                            throw IllegalStateException("${source.name}: incomplete release metadata")
                        }
                        release
                    }
                    SourceOutcome(source, result)
                }
                outcomes.trySend(outcome)
            }
        }

        val startedAtNs = System.nanoTime()
        val overallDeadlineNs = startedAtNs + overallTimeoutMs.coerceAtLeast(100L) * 1_000_000L
        var remaining = sources.size
        var remainingRich = sources.count { it.richMetadata }
        var remainingAuthoritative = sources.count { it.authoritative }
        var bestNewer: Pair<AppRelease, ReleaseSource>? = null
        var richUpgradeDeadlineNs: Long? = null
        var anyUpToDate = false
        var freshnessDeadlineNs: Long? = null
        var lastError: Throwable? = null
        val missingAssetTags = mutableSetOf<String>()
        val nonAuthMissingAssetTags = mutableSetOf<String>()

        try {
            while (remaining > 0) {
                val nowNs = System.nanoTime()
                val currentBest = bestNewer
                val deadlineNs = when {
                    currentBest != null && currentBest.second.richMetadata -> break
                    currentBest != null -> {
                        if (remainingRich <= 0) break
                        minOf(overallDeadlineNs, richUpgradeDeadlineNs ?: nowNs)
                    }
                    anyUpToDate -> {
                        val fDeadline = freshnessDeadlineNs ?: overallDeadlineNs
                        if (remainingAuthoritative <= 0 && nowNs >= fDeadline) break
                        minOf(overallDeadlineNs, fDeadline)
                    }
                    else -> overallDeadlineNs
                }
                val waitMs = (deadlineNs - nowNs) / 1_000_000L
                if (waitMs <= 0L) break

                val received = withTimeoutOrNull(waitMs) { outcomes.receive() } ?: break
                remaining--
                if (received.source.richMetadata) remainingRich--
                if (received.source.authoritative) remainingAuthoritative--

                received.result.fold(
                    onSuccess = { release ->
                        if (!received.source.richMetadata &&
                            (release.tag in missingAssetTags ||
                                (remainingAuthoritative <= 0 && release.tag in nonAuthMissingAssetTags))
                        ) {
                            return@fold
                        }
                        if (compare(release.tag, currentVersion) > 0) {
                            val existing = bestNewer
                            val shouldReplace = existing == null ||
                                compare(release.tag, existing.first.tag) > 0 ||
                                (compare(release.tag, existing.first.tag) == 0 &&
                                    received.source.richMetadata && !existing.second.richMetadata)
                            if (shouldReplace) {
                                bestNewer = release to received.source
                            }
                            if (bestNewer!!.second.richMetadata) {
                                return@withContext bestNewer!!.first
                            }
                            if (richUpgradeDeadlineNs == null && remainingRich > 0) {
                                richUpgradeDeadlineNs = System.nanoTime() + richUpgradeGraceMs.coerceAtLeast(0L) * 1_000_000L
                            }
                        } else {
                            anyUpToDate = true
                            if (received.source.authoritative && bestNewer == null) {
                                return@withContext null
                            }
                            if (freshnessDeadlineNs == null) {
                                freshnessDeadlineNs = System.nanoTime() + freshnessGraceMs.coerceAtLeast(0L) * 1_000_000L
                            }
                        }
                    },
                    onFailure = { error ->
                        if (error is ReleaseMissingAssetException) {
                            if (received.source.authoritative) {
                                missingAssetTags += error.tag
                            } else {
                                nonAuthMissingAssetTags += error.tag
                            }
                            val current = bestNewer
                            if (current != null && !current.second.richMetadata &&
                                (current.first.tag in missingAssetTags ||
                                    (remainingAuthoritative <= 0 && current.first.tag in nonAuthMissingAssetTags))
                            ) {
                                bestNewer = null
                                richUpgradeDeadlineNs = null
                            }
                        }
                        if (error !is CancellationException) {
                            lastError = error
                        }
                    }
                )
            }

            bestNewer?.let { return@withContext it.first }
            if (anyUpToDate) return@withContext null
            if (missingAssetTags.isNotEmpty() || nonAuthMissingAssetTags.isNotEmpty()) {
                return@withContext null
            }
            throw lastError ?: IllegalStateException("update check failed")
        } finally {
            calls.forEach { it.cancel() }
            outcomes.close()
        }
    }

    private fun defaultReleaseSources(): List<ReleaseSource> {
        val apiUrls = MirrorUrlResolver.githubApiUrls(API, includeStaticProxiesAsLastResort = false)
        val apiSources = apiUrls.map { url ->
            val isDirect = url == API
            ReleaseSource(
                name = if (isDirect) "github-api-direct" else "cdn-gh-proxy-api",
                authoritative = isDirect,
                richMetadata = true,
                fetch = { call -> requestApiRelease(url, call, retryTransientEof = isDirect) }
            )
        }
        val atomSources = MirrorUrlResolver.githubUrls(ATOM_FEED).take(4).map { url ->
            val host = runCatching { java.net.URI(url).host ?: "atom" }.getOrDefault("atom")
            ReleaseSource(
                name = if (url == ATOM_FEED) "github-atom-direct" else "$host-atom",
                authoritative = false,
                richMetadata = false,
                fetch = { call -> requestAtomRelease(url, call) }
            )
        }
        return apiSources + atomSources
    }

    private fun requestApiRelease(url: String, call: ActiveHttpCall, retryTransientEof: Boolean): AppRelease {
        var attempt = 0
        while (true) {
            try {
                val body = httpGetText(url, accept = "application/vnd.github+json", call = call)
                val dto = decodeRelease(body)
                val release = toAppRelease(dto)
                if (release != null) return release
                val tag = normalizeVersion(dto.tag_name)
                if (!dto.draft && !dto.prerelease && isValidVersionTag(tag)) {
                    throw ReleaseMissingAssetException(tag)
                }
                throw IllegalStateException("release metadata invalid or missing ARM64 APK")
            } catch (e: Exception) {
                val transient = retryTransientEof && attempt == 0 && !call.isCancelled &&
                    (e is SSLException || e is EOFException)
                if (!transient) throw e
                attempt++
                runCatching { Thread.sleep(150L) }
                if (call.isCancelled) throw CancellationException("cancelled")
            }
        }
    }

    private fun requestAtomRelease(url: String, call: ActiveHttpCall): AppRelease {
        val xml = httpGetText(url, accept = "application/atom+xml, application/xml, text/xml", call = call)
        return decodeAtomRelease(xml)
            ?: throw IllegalStateException("atom feed has no valid stable release")
    }

    private fun httpGetText(url: String, accept: String, call: ActiveHttpCall): String {
        if (call.isCancelled) throw CancellationException("cancelled")
        val connection = URL(url).openConnection() as HttpURLConnection
        Tls13Compat.configure(connection)
        call.attach(connection)
        try {
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = true
            connection.useCaches = false
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.setRequestProperty("Accept", accept)
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Cache-Control", "no-cache")
            connection.setRequestProperty("Pragma", "no-cache")
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("update check failed: HTTP $code")
            }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            call.detach(connection)
            runCatching { connection.disconnect() }
        }
    }

    private const val UPDATE_MIN_THREADS = 4
    private const val PROBE_SAMPLE_BYTES = 64 * 1024
    private const val PROBE_BATCH_SIZE = 4
    private const val PROBE_CONNECT_TIMEOUT_MS = 5_000
    private const val PROBE_READ_TIMEOUT_MS = 6_000
    private const val PROBE_GRACE_MS = 450L
    private const val PROBE_OVERALL_TIMEOUT_MS = 8_000L
    private const val PROGRESS_EMIT_INTERVAL_MS = 100L
    private const val PROGRESS_EMIT_STEP = 0.01f

    internal data class MirrorProbeResult(
        val url: String,
        val bytesRead: Int,
        val elapsedMs: Long
    )

    suspend fun download(urls: List<String>, target: File, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val unique = urls.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (unique.isEmpty()) {
            throw IllegalStateException("update download failed: no download urls")
        }
        target.parentFile?.mkdirs()
        val temp = File(target.parentFile, "${target.name}.part")
        val ranked = rankUpdateUrls(unique)
        var lastError: Exception? = null
        val threads = if (DownloadPrefs.isEnabled()) {
            maxOf(DownloadPrefs.threadCount(), UPDATE_MIN_THREADS).coerceAtMost(DownloadPrefs.MAX_THREADS)
        } else {
            1
        }
        val multiEnabled = threads > 1

        var lastEmitMs = 0L
        var lastEmitProgress = -1f
        fun emitProgress(raw: Float, force: Boolean = false) {
            val clamped = raw.coerceIn(0f, 1f)
            val now = System.currentTimeMillis()
            if (force ||
                lastEmitProgress < 0f ||
                clamped >= 1f ||
                clamped - lastEmitProgress >= PROGRESS_EMIT_STEP ||
                now - lastEmitMs >= PROGRESS_EMIT_INTERVAL_MS
            ) {
                lastEmitMs = now
                lastEmitProgress = clamped
                onProgress(clamped)
            }
        }

        for (url in ranked) {
            MultiThreadDownloader.clearResumeState(temp)
            temp.delete()
            val session = MultiThreadDownloader.DownloadSession()
            try {
                lastEmitProgress = -1f
                lastEmitMs = 0L
                emitProgress(0f, force = true)
                kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]?.invokeOnCompletion { cause ->
                    if (cause != null) session.cancel()
                }
                MultiThreadDownloader.download(
                    url = url,
                    target = temp,
                    threads = threads,
                    enabled = multiEnabled,
                    onProgress = { done, total, _ ->
                        if (total > 0L) {
                            // 预留最后 2% 给 APK 校验与落盘
                            emitProgress((done.toFloat() / total.toFloat()).coerceIn(0f, 0.98f))
                        }
                    },
                    session = session
                )
                if (!isApk(temp)) {
                    throw IllegalStateException("downloaded content is not a valid APK")
                }
                target.delete()
                if (!temp.renameTo(target)) {
                    throw IllegalStateException("cannot save update APK")
                }
                DownloadSourceHealth.recordSuccess(url)
                emitProgress(1f, force = true)
                return@withContext
            } catch (e: CancellationException) {
                session.cancel()
                MultiThreadDownloader.clearResumeState(temp)
                temp.delete()
                throw e
            } catch (e: Exception) {
                session.cancel()
                DownloadSourceHealth.recordFailure(url)
                MultiThreadDownloader.clearResumeState(temp)
                temp.delete()
                lastError = e
            }
        }
        MultiThreadDownloader.clearResumeState(temp)
        temp.delete()
        throw IllegalStateException("update download failed: ${lastError?.message ?: "all sources unavailable"}")
    }

    /**
     * 先按 [DownloadSourceHealth] 排序，再对前一批候选源并发做 64KB Range 测速竞速：
     * 谁最快完成首包 + 64KB 样本读取就排最前面，同时立即取消落后的阻塞连接，
     * 避免第一个镜像挂死或被限速时傻等满超时。
     */
    internal suspend fun rankUpdateUrls(urls: List<String>): List<String> {
        val healthRanked = DownloadSourceHealth.rank(urls.distinct())
        if (healthRanked.size <= 1) return healthRanked
        val firstWave = healthRanked.take(PROBE_BATCH_SIZE)
        val rest = healthRanked.drop(PROBE_BATCH_SIZE)
        val winners = raceMirrorProbes(firstWave) { url, call -> probeMirrorSample(url, call) }
        val orderedWinners = winners.map { it.url }
        return (orderedWinners + firstWave.filterNot { it in orderedWinners } + rest).distinct()
    }

    internal suspend fun raceMirrorProbes(
        urls: List<String>,
        probeFn: (String, ActiveHttpCall) -> MirrorProbeResult?
    ): List<MirrorProbeResult> = withContext(Dispatchers.IO) {
        if (urls.isEmpty()) return@withContext emptyList()
        val calls = urls.map { ActiveHttpCall() }
        val results = Channel<Pair<Int, MirrorProbeResult?>>(capacity = Channel.UNLIMITED)
        val workers = urls.mapIndexed { idx, url ->
            val thread = Thread {
                val res = try {
                    probeFn(url, calls[idx])
                } catch (_: Exception) {
                    null
                }
                results.trySend(idx to res)
            }
            thread.isDaemon = true
            thread.name = "update-mirror-probe-$idx"
            thread.start()
            thread
        }
        val succeeded = mutableListOf<MirrorProbeResult>()
        val failed = mutableSetOf<Int>()
        var remaining = urls.size
        var graceDeadlineNs: Long? = null
        val overallDeadlineNs = System.nanoTime() + PROBE_OVERALL_TIMEOUT_MS * 1_000_000L
        try {
            while (remaining > 0) {
                val now = System.nanoTime()
                val deadline = graceDeadlineNs?.let { minOf(it, overallDeadlineNs) } ?: overallDeadlineNs
                val waitMs = ((deadline - now) / 1_000_000L).coerceAtLeast(0L)
                if (waitMs == 0L) break
                val item = withTimeoutOrNull(waitMs) { results.receive() } ?: break
                remaining--
                val (idx, res) = item
                if (res != null) {
                    succeeded += res
                    if (graceDeadlineNs == null) {
                        // 收到首个可用源后再等极短窗口收集同批最快源，按吞吐排序
                        graceDeadlineNs = System.nanoTime() + PROBE_GRACE_MS * 1_000_000L
                    }
                } else {
                    failed += idx
                }
            }
        } finally {
            calls.forEach { it.cancel() }
            workers.forEach { it.interrupt() }
        }
        failed.forEach { idx -> DownloadSourceHealth.recordFailure(urls[idx]) }
        succeeded.sortedWith(
            compareByDescending<MirrorProbeResult> { it.bytesRead.toDouble() / it.elapsedMs.coerceAtLeast(1L) }
                .thenBy { it.elapsedMs }
        )
    }

    private fun probeMirrorSample(url: String, call: ActiveHttpCall): MirrorProbeResult? {
        if (call.isCancelled) return null
        val connection = URL(url).openConnection() as HttpURLConnection
        Tls13Compat.configure(connection)
        call.attach(connection)
        val startNs = System.nanoTime()
        return try {
            connection.instanceFollowRedirects = true
            connection.useCaches = false
            connection.connectTimeout = PROBE_CONNECT_TIMEOUT_MS
            connection.readTimeout = PROBE_READ_TIMEOUT_MS
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.setRequestProperty("Range", "bytes=0-${PROBE_SAMPLE_BYTES - 1}")
            val code = connection.responseCode
            if (code !in 200..299 && code != 206) return null
            if (connection.contentType?.contains("text/html", ignoreCase = true) == true) return null
            val buf = ByteArray(16 * 1024)
            var total = 0
            connection.inputStream.use { input ->
                while (total < PROBE_SAMPLE_BYTES && !call.isCancelled) {
                    val n = input.read(buf, 0, minOf(buf.size, PROBE_SAMPLE_BYTES - total))
                    if (n < 0) break
                    // 拒绝反代返回的伪 200 错误页（APK/ZIP 首两字节固定为 PK）
                    if (total == 0 && n >= 1 && buf[0] != 0x50.toByte()) return null
                    if (total == 0 && n >= 2 && buf[1] != 0x4B.toByte()) return null
                    if (total == 1 && n >= 1 && buf[0] != 0x4B.toByte()) return null
                    total += n
                }
            }
            if (total <= 0) return null
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            MirrorProbeResult(url = url, bytesRead = total, elapsedMs = elapsedMs)
        } finally {
            call.detach(connection)
            runCatching { connection.disconnect() }
        }
    }

    /** 解析 GitHub Release 响应。独立出来便于单测覆盖 `null` 字段等边界。 */
    internal fun decodeRelease(raw: String): ReleaseDto = json.decodeFromString(raw)

    /** 将 [ReleaseDto] 校验并转换为 [AppRelease]；草稿、预发布、无合法版本号或无 APK 资产返回 null。 */
    internal fun toAppRelease(dto: ReleaseDto): AppRelease? {
        if (dto.draft || dto.prerelease) return null
        val rawTag = dto.tag_name.trim()
        val tag = normalizeVersion(rawTag)
        if (!isValidVersionTag(tag)) return null
        val apk = dto.assets.firstOrNull { it.name.equals(PRIMARY_APK_NAME, ignoreCase = true) }
            ?: LEGACY_APK_NAMES.firstNotNullOfOrNull { legacy ->
                dto.assets.firstOrNull { it.name.equals(legacy, ignoreCase = true) }
            }
            ?: dto.assets.firstOrNull {
                it.name.contains("arm64", ignoreCase = true) && it.name.endsWith(".apk", ignoreCase = true)
            }
            ?: dto.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) }
            ?: return null
        val downloadUrl = apk.browser_download_url.trim()
        if (downloadUrl.isBlank()) return null
        val releaseUrl = dto.html_url.trim().takeIf { it.startsWith("http://") || it.startsWith("https://") }
            ?: "$PROJECT_URL/releases/tag/$rawTag"
        return AppRelease(
            tag = tag,
            notes = dto.body?.trim().orEmpty(),
            apkUrls = downloadUrls(downloadUrl),
            releaseUrl = releaseUrl
        )
    }

    /**
     * 解析 GitHub `releases.atom` 订阅源，选出版本号最高的稳定版。
     *
     * Atom 源走 `github.com` 静态路由而非 `api.github.com`，不受匿名 API 60次/小时限流限制，
     * 且可通过普通 GitHub 加速代理访问，在 `api.github.com` 限流或直连不可达时提供高可用兜底。
     */
    internal fun decodeAtomRelease(xml: String): AppRelease? {
        if (xml.isBlank() || !xml.contains("<entry", ignoreCase = true)) return null
        var best: AppRelease? = null
        for (match in entryRegex.findAll(xml)) {
            val block = match.groupValues[1]
            val rawEncodedTag = tagLinkRegex.find(block)?.groupValues?.getOrNull(1)
                ?: idTagRegex.find(block)?.groupValues?.getOrNull(1)
                ?: continue
            val rawTag = runCatching { URLDecoder.decode(rawEncodedTag, "UTF-8") }.getOrDefault(rawEncodedTag).trim()
            if (rawTag.isBlank() || prereleaseTokenRegex.containsMatchIn(rawTag)) continue
            val tag = normalizeVersion(rawTag)
            if (!isValidVersionTag(tag)) continue
            val notes = contentRegex.find(block)?.groupValues?.getOrNull(1)?.let(::htmlToPlainText).orEmpty()
            val primaryUrl = "$PROJECT_URL/releases/download/$rawTag/$PRIMARY_APK_NAME"
            val legacyUrls = LEGACY_APK_NAMES.flatMap { downloadUrls("$PROJECT_URL/releases/download/$rawTag/$it") }
            val candidate = AppRelease(
                tag = tag,
                notes = notes,
                apkUrls = (downloadUrls(primaryUrl) + legacyUrls).distinct(),
                releaseUrl = "$PROJECT_URL/releases/tag/$rawTag"
            )
            if (best == null || compare(candidate.tag, best.tag) > 0) {
                best = candidate
            }
        }
        return best
    }

    private fun htmlToPlainText(raw: String): String {
        val unescaped = raw
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
        return unescaped
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</(p|div|li|h[1-6]|tr)>"), "\n")
            .replace(Regex("(?i)<li\\b[^>]*>"), "• ")
            .replace(Regex("<[^>]+>"), "")
            .lines()
            .map { it.trimEnd() }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    private fun downloadUrls(url: String): List<String> =
        MirrorUrlResolver.githubUrls(url)

    /**
     * 校验下载到的 APK 与当前已安装应用的**签名**一致。
     *
     * 为什么必须做：升级通道本身就是代码执行通道，而 [downloadUrls] 里全是第三方 GitHub 反代
     * （ghfast.top / gh-proxy.com / …），它们对内容不作任何承诺。[isApk] 只看「是 zip 且
     * 内含 AndroidManifest.xml」，投毒者只要构造一个合法 APK 就能通过。
     *
     * `installApk` 那侧已经比对了包名（挡住"换个包名装成第二个应用"），签名比对补上剩下的：
     * 同包名但不同签名时，系统 PackageInstaller 其实也会拒绝安装，但那是"装到最后一步才失败"，
     * 用户只会看到一句含糊的失败；在这里提前判掉，能给出明确的错误并避免把 APK 交给安装器。
     *
     * 任一环节拿不到信息（解析失败、旧 API、无签名）都返回 false ——
     * 装更新这种事宁可失败，也不能在无法确认来源时放行。
     */
    internal data class SignatureSet(
        val digests: Set<String>,
        val hasMultipleSigners: Boolean = false
    )

    internal fun signaturesMatch(installed: SignatureSet, candidate: SignatureSet): Boolean {
        if (installed.digests.isEmpty() || candidate.digests.isEmpty()) return false
        // 多签名 APK 要求证书集合完全一致，防止多签名包仅命中单张证书就被放行
        if (installed.hasMultipleSigners || candidate.hasMultipleSigners) {
            return candidate.digests == installed.digests
        }
        // 单签名或 v3 签名轮转：候选包证书历史必须完整包含已安装包的签名集合
        return candidate.digests == installed.digests ||
            (candidate.digests.size >= installed.digests.size && installed.digests.all { it in candidate.digests })
    }

    internal fun verifySignature(context: android.content.Context, apk: File): Boolean {
        val pm = context.packageManager
        val installed = signatureDigests(pm, context.packageName) ?: return false
        val archive = runCatching {
            when {
                android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU ->
                    pm.getPackageArchiveInfo(
                        apk.absolutePath,
                        android.content.pm.PackageManager.PackageInfoFlags.of(
                            android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES.toLong()
                        )
                    )
                android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P ->
                    pm.getPackageArchiveInfo(apk.absolutePath, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
                else -> {
                    @Suppress("DEPRECATION")
                    pm.getPackageArchiveInfo(apk.absolutePath, android.content.pm.PackageManager.GET_SIGNATURES)
                }
            }
        }.getOrNull()
        var candidate = archive?.let { extractSignatureDigests(it) } ?: SignatureSet(emptySet())
        // Android 9 (API 28) 已知系统缺陷：getPackageArchiveInfo 仅传 GET_SIGNING_CERTIFICATES 时
        // 部分设备会返回 signingInfo == null，补查 GET_SIGNATURES 避免 Android 9 应用内更新恒报签名不匹配。
        if (candidate.digests.isEmpty() && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            val legacyArchive = runCatching {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apk.absolutePath, android.content.pm.PackageManager.GET_SIGNATURES)
            }.getOrNull()
            if (legacyArchive != null) {
                candidate = extractSignatureDigests(legacyArchive)
            }
        }
        return signaturesMatch(installed, candidate)
    }

    private fun signatureDigests(pm: android.content.pm.PackageManager, packageName: String): SignatureSet? {
        val info = runCatching {
            when {
                android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU ->
                    pm.getPackageInfo(
                        packageName,
                        android.content.pm.PackageManager.PackageInfoFlags.of(
                            android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES.toLong()
                        )
                    )
                android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P ->
                    pm.getPackageInfo(packageName, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
                else -> {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(packageName, android.content.pm.PackageManager.GET_SIGNATURES)
                }
            }
        }.getOrNull() ?: return null
        return extractSignatureDigests(info).takeIf { it.digests.isNotEmpty() }
    }

    private fun extractSignatureDigests(info: android.content.pm.PackageInfo): SignatureSet {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo
            val hasMultiple = signingInfo?.hasMultipleSigners() == true
            val signers = if (signingInfo != null) {
                if (hasMultiple) signingInfo.apkContentsSigners else signingInfo.signingCertificateHistory
            } else {
                null
            }
            val modern = signers
                ?.mapNotNull { sig -> sig?.toByteArray()?.let { sha256Of(it) } }
                ?.toSet()
                .orEmpty()
            if (modern.isNotEmpty()) return SignatureSet(modern, hasMultiple)
        }
        @Suppress("DEPRECATION")
        val legacy = info.signatures
            ?.mapNotNull { sig -> sig?.toByteArray()?.let { sha256Of(it) } }
            ?.toSet()
            .orEmpty()
        return SignatureSet(legacy, hasMultipleSigners = legacy.size > 1)
    }

    private fun sha256Of(bytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun isApk(file: File): Boolean = file.length() > 256 * 1024 && runCatching {
        ZipFile(file).use { it.getEntry("AndroidManifest.xml") != null }
    }.getOrDefault(false)

    internal fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V").trim()

    private fun isValidVersionTag(tag: String): Boolean =
        tag.isNotBlank() && tag.first().isDigit()

    /**
     * 按数字段比较版本号（同时兼容 `v`/`V` 前缀与预发布后缀）。
     *
     * 两侧都剥掉 `v`/`V` 前缀并分离 `-prerelease` / `+build`：
     * - 核心数字段按整数逐段比较（如 `1.2.16 > 1.2.6`）；
     * - 核心段相同时，正式版高于预发布版（`1.6.0 > 1.6.0-rc1`）。
     */
    internal fun compare(a: String, b: String): Int {
        val left = parseVersion(a)
        val right = parseVersion(b)
        repeat(maxOf(left.numbers.size, right.numbers.size)) { index ->
            val delta = left.numbers.getOrElse(index) { 0 } - right.numbers.getOrElse(index) { 0 }
            if (delta != 0) return delta
        }
        return when {
            left.prerelease == null && right.prerelease == null -> 0
            left.prerelease == null -> 1
            right.prerelease == null -> -1
            else -> left.prerelease.compareTo(right.prerelease, ignoreCase = true)
        }
    }

    private data class ParsedVersion(val numbers: List<Int>, val prerelease: String?)

    private fun parseVersion(raw: String): ParsedVersion {
        val cleaned = normalizeVersion(raw).substringBefore('+')
        val dashIdx = cleaned.indexOf('-')
        val core = if (dashIdx >= 0) cleaned.substring(0, dashIdx) else cleaned
        val pre = if (dashIdx >= 0) cleaned.substring(dashIdx + 1).ifBlank { null } else null
        val nums = core.split('.').map { seg ->
            seg.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        }
        return ParsedVersion(nums, pre)
    }
}
