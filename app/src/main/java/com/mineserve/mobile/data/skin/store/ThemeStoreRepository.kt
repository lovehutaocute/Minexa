package com.mineserve.mobile.data.skin.store

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.mineserve.mobile.data.skin.SkinPack
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
internal data class ThemeStoreDeviceAccess(
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Long,
    val refreshExpiresAt: Long,
    val refreshAfter: Long = expiresAt - 120L
)

data class ThemeCatalogLoadResult(
    val catalog: ThemeStoreCatalog,
    val fromCache: Boolean
)

data class ThemeDownloadProgress(
    val bytesRead: Long,
    val totalBytes: Long,
    val bytesPerSecond: Long
) {
    val fraction: Float
        get() = if (totalBytes > 0L) (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

/**
 * 主题商店数据仓库：
 * - 拉取 `catalog.json`（带 ETag + 磁盘缓存与离线兜底）；
 * - 下载主题包（实时进度/网速 + SHA-256 校验 + 大小上限保护）；
 * - 内置有界并发的预览图/截图加载器（内存 LRU + 磁盘缓存 + 自动解开 `SKM1` 媒体信封）。
 */
class ThemeStoreRepository(private val context: Context) {

    private val cacheRoot: File
        get() = File(context.cacheDir, "theme_store_cache").apply { mkdirs() }

    private val previewDiskCacheDir: File
        get() = File(cacheRoot, "images").apply { mkdirs() }

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    /** 当前选中的商店源 URL（默认 `https://theme.shirkneko.top/`）。 */
    fun getSelectedSourceUrl(): String {
        val saved = prefs.getString(KEY_SELECTED_SOURCE, null).orEmpty()
        return ThemeStoreDefaults.normalizeBaseUrl(saved) ?: ThemeStoreDefaults.PRIMARY_BASE_URL
    }

    fun setSelectedSourceUrl(baseUrl: String) {
        val normalized = ThemeStoreDefaults.normalizeBaseUrl(baseUrl) ?: return
        prefs.edit().putString(KEY_SELECTED_SOURCE, normalized).apply()
    }

    /** 获取全部可选源（内置主/备源 + 用户自定义源）。 */
    fun getAllSources(): List<ThemeStoreSource> {
        val customRaw = prefs.getStringSet(KEY_CUSTOM_SOURCES, emptySet()).orEmpty()
        val customs = customRaw.mapNotNull { url ->
            val norm = ThemeStoreDefaults.normalizeBaseUrl(url) ?: return@mapNotNull null
            if (ThemeStoreDefaults.BUILTIN_SOURCES.any { it.baseUrl.equals(norm, ignoreCase = true) }) {
                null
            } else {
                ThemeStoreSource(
                    name = norm.removePrefix("https://").removePrefix("http://").removeSuffix("/"),
                    baseUrl = norm,
                    isDefault = false
                )
            }
        }.sortedBy { it.baseUrl }
        return ThemeStoreDefaults.BUILTIN_SOURCES + customs
    }

    fun addCustomSource(rawUrl: String): ThemeStoreSource? {
        val norm = ThemeStoreDefaults.normalizeBaseUrl(rawUrl) ?: return null
        val next = prefs.getStringSet(KEY_CUSTOM_SOURCES, emptySet()).orEmpty().toMutableSet()
        next.add(norm)
        prefs.edit().putStringSet(KEY_CUSTOM_SOURCES, next).apply()
        return ThemeStoreSource(
            name = norm.removePrefix("https://").removePrefix("http://").removeSuffix("/"),
            baseUrl = norm,
            isDefault = false
        )
    }

    fun removeCustomSource(baseUrl: String) {
        val norm = ThemeStoreDefaults.normalizeBaseUrl(baseUrl) ?: return
        val next = prefs.getStringSet(KEY_CUSTOM_SOURCES, emptySet()).orEmpty().toMutableSet()
        next.remove(norm)
        prefs.edit().putStringSet(KEY_CUSTOM_SOURCES, next).apply()
        if (getSelectedSourceUrl().equals(norm, ignoreCase = true)) {
            setSelectedSourceUrl(ThemeStoreDefaults.PRIMARY_BASE_URL)
        }
    }

    /** 读取本地缓存的目录（首屏秒开用）。 */
    suspend fun readCachedCatalog(source: ThemeStoreSource): ThemeStoreCatalog? = withContext(Dispatchers.IO) {
        val cacheFile = catalogCacheFile(source.baseUrl)
        if (!cacheFile.isFile) return@withContext null
        runCatching {
            SkinPack.json.decodeFromString(ThemeStoreCatalog.serializer(), cacheFile.readText())
        }.getOrNull()
    }

    /**
     * 拉取指定商店源的 `catalog.json`：支持 ETag 304 复用，网络失败时自动回退本地缓存。
     */
    suspend fun fetchCatalog(
        source: ThemeStoreSource,
        forceRefresh: Boolean = false
    ): Result<ThemeCatalogLoadResult> = withContext(Dispatchers.IO) {
        val base = ThemeStoreDefaults.normalizeBaseUrl(source.baseUrl)
            ?: return@withContext Result.failure(IllegalArgumentException("无效的商店源地址"))
        val cacheFile = catalogCacheFile(base)
        val etagFile = catalogEtagFile(base)
        val cached = if (cacheFile.isFile) {
            runCatching {
                SkinPack.json.decodeFromString(ThemeStoreCatalog.serializer(), cacheFile.readText())
            }.getOrNull()
        } else null

        runCatching {
            val token = resolveAccessToken(base)
            var result = executeCatalogFetch(base, token, cached, etagFile, cacheFile, forceRefresh)
            if (result == null && token.isNotBlank()) {
                // 缓存令牌失效（HTTP 401）：清理后重新申请一次设备令牌再重试
                clearAccessToken(base)
                val freshToken = resolveAccessToken(base)
                result = executeCatalogFetch(base, freshToken, cached, etagFile, cacheFile, forceRefresh)
            }
            result ?: throw IOException("HTTP 401（商店源拒绝访问，请稍后重试或切换备用源）")
        }.recoverCatching { err ->
            if (cached != null) {
                ThemeCatalogLoadResult(cached, fromCache = true)
            } else {
                throw err
            }
        }
    }

    /** 返回 null 表示收到 HTTP 401，交由调用方刷新令牌后重试。 */
    private fun executeCatalogFetch(
        base: String,
        token: String,
        cached: ThemeStoreCatalog?,
        etagFile: File,
        cacheFile: File,
        forceRefresh: Boolean
    ): ThemeCatalogLoadResult? {
        val conn = openConnection(
            urlStr = base + "catalog.json",
            connectTimeoutMs = 10_000,
            readTimeoutMs = 15_000,
            token = token,
            tokenOriginBase = base
        ) { req ->
            if (!forceRefresh && cached != null && etagFile.isFile) {
                val etag = etagFile.readText().trim()
                if (etag.isNotEmpty()) req.setRequestProperty("If-None-Match", etag)
            }
        }
        try {
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED) return null
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED && cached != null) {
                return ThemeCatalogLoadResult(cached, fromCache = true)
            }
            if (code !in 200..299) {
                throw IOException("HTTP $code")
            }
            val body = conn.inputStream.buffered().use { readLimited(it, MAX_CATALOG_BYTES) }
            val text = body.toString(Charsets.UTF_8)
            val catalog = SkinPack.json.decodeFromString(ThemeStoreCatalog.serializer(), text)
            runCatching {
                cacheFile.writeText(text)
                val newEtag = conn.getHeaderField("ETag")?.trim().orEmpty()
                if (newEtag.isNotEmpty()) etagFile.writeText(newEtag)
            }
            return ThemeCatalogLoadResult(catalog, fromCache = false)
        } finally {
            conn.disconnect()
        }
    }

    /**
     * 按 SukiSU-Nova `ThemeStoreAccessRepository` 协议申请/续期设备访问令牌（`X-Sukisu-Theme-Token`）。
     * 若商店源为无需鉴权的静态镜像（`client/access` 返回 404/405），则安全回退为空字符串。
     */
    internal fun resolveAccessToken(baseUrl: String): String = synchronized(accessLock) {
        val base = ThemeStoreDefaults.normalizeBaseUrl(baseUrl) ?: return@synchronized ""
        val nowSec = System.currentTimeMillis() / 1000L
        val key = "access_${sha256Hex(base)}"
        val saved = prefs.getString(key, null)?.let { raw ->
            runCatching { SkinPack.json.decodeFromString(ThemeStoreDeviceAccess.serializer(), raw) }.getOrNull()
        }
        if (saved != null && saved.refreshAfter > nowSec + 15L && saved.expiresAt > nowSec) {
            latestTokens[base] = saved.accessToken
            return@synchronized saved.accessToken
        }

        val canRefresh = saved != null && saved.refreshExpiresAt > nowSec + 15L
        val fetched = requestDeviceAccess(base, refreshToken = if (canRefresh) saved?.refreshToken else null)
            ?: if (canRefresh) requestDeviceAccess(base, refreshToken = null) else null

        if (fetched != null) {
            prefs.edit().putString(key, SkinPack.json.encodeToString(ThemeStoreDeviceAccess.serializer(), fetched)).apply()
            latestTokens[base] = fetched.accessToken
            return@synchronized fetched.accessToken
        }
        return@synchronized saved?.takeIf { it.expiresAt > nowSec }?.accessToken.orEmpty()
    }

    private fun clearAccessToken(baseUrl: String) = synchronized(accessLock) {
        val base = ThemeStoreDefaults.normalizeBaseUrl(baseUrl) ?: return@synchronized
        prefs.edit().remove("access_${sha256Hex(base)}").apply()
        latestTokens.remove(base)
    }

    private fun requestDeviceAccess(base: String, refreshToken: String?): ThemeStoreDeviceAccess? {
        val endpoint = base + if (refreshToken != null) "client/refresh" else "client/access"
        val payload = if (refreshToken != null) {
            """{"refreshToken":"$refreshToken"}"""
        } else {
            """{"name":"SukiSU Android"}"""
        }
        return runCatching {
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                instanceFollowRedirects = false
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("X-Requested-With", "SukiSUThemeAdmin")
                setRequestProperty("Cache-Control", "no-store")
                setRequestProperty("User-Agent", "Mineoxa-ThemeStore/2.0")
            }
            try {
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                if (code !in 200..299) return@runCatching null
                val body = conn.inputStream.buffered().use { readLimited(it, 64L * 1024L) }
                    .toString(Charsets.UTF_8)
                val parsed = SkinPack.json.decodeFromString(ThemeStoreDeviceAccess.serializer(), body)
                parsed.takeIf { it.accessToken.isNotBlank() && it.expiresAt > System.currentTimeMillis() / 1000L }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    /**
     * 下载指定主题包到临时文件并校验 SHA-256（若目录提供了 sha256）。
     */
    suspend fun downloadThemePackage(
        item: ThemeStoreItem,
        onProgress: (ThemeDownloadProgress) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        val url = assetUrl(item.source.baseUrl, item.entry.path)
            ?: return@withContext Result.failure(IllegalArgumentException("主题包下载地址无效"))
        val target = File(cacheRoot, "dl-${item.localSkinId}-${System.nanoTime()}.pkg")
        runCatching {
            val token = resolveAccessToken(item.source.baseUrl)
            val conn = openConnection(
                urlStr = url,
                connectTimeoutMs = 12_000,
                readTimeoutMs = 30_000,
                token = token,
                tokenOriginBase = item.source.baseUrl
            )
            try {
                val code = conn.responseCode
                if (code !in 200..299) throw IOException("下载失败（HTTP $code）")
                val expectedSize = conn.contentLengthLong.takeIf { it > 0L } ?: item.entry.size
                if (expectedSize > MAX_PACKAGE_BYTES) {
                    throw IllegalStateException("主题包体积超过 ${MAX_PACKAGE_BYTES / 1024 / 1024} MB 上限")
                }
                val md = MessageDigest.getInstance("SHA-256")
                val buf = ByteArray(64 * 1024)
                var readTotal = 0L
                var lastReportNs = System.nanoTime()
                var lastReportBytes = 0L
                var speedBps = 0L

                conn.inputStream.buffered().use { input ->
                    target.outputStream().buffered().use { out ->
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            readTotal += n
                            if (readTotal > MAX_PACKAGE_BYTES) {
                                throw IllegalStateException("主题包下载体积超过上限")
                            }
                            md.update(buf, 0, n)
                            out.write(buf, 0, n)

                            val now = System.nanoTime()
                            val elapsedNs = now - lastReportNs
                            if (elapsedNs >= 180_000_000L) {
                                val deltaBytes = readTotal - lastReportBytes
                                speedBps = ((deltaBytes * 1_000_000_000.0) / elapsedNs).toLong()
                                lastReportNs = now
                                lastReportBytes = readTotal
                                onProgress(ThemeDownloadProgress(readTotal, expectedSize, speedBps))
                            }
                        }
                        out.flush()
                    }
                }
                onProgress(ThemeDownloadProgress(readTotal, max(expectedSize, readTotal), speedBps))

                val expectedSha = item.entry.sha256.trim().lowercase()
                if (expectedSha.isNotEmpty()) {
                    val actualSha = md.digest().joinToString("") { "%02x".format(it) }
                    if (actualSha != expectedSha) {
                        throw IllegalStateException("主题包 SHA-256 校验失败，文件可能已损坏")
                    }
                }
                target
            } finally {
                conn.disconnect()
            }
        }.onFailure {
            runCatching { target.delete() }
        }
    }

    /**
     * 加载主题预览图/截图（内存 LRU → 磁盘缓存 → 网络下载并自动解开 `SKM1` 信封）。
     */
    suspend fun loadPreviewBitmap(
        url: String,
        targetWidthPx: Int = 540
    ): ImageBitmap? = withContext(Dispatchers.IO) {
        val cacheKey = "$url|$targetWidthPx"
        memoryCache.get(cacheKey)?.let { return@withContext it }

        val diskFile = File(previewDiskCacheDir, sha256Hex(url) + ".img")
        val rawBytes = if (diskFile.isFile && diskFile.length() > 0L) {
            runCatching { diskFile.readBytes() }.getOrNull()
        } else {
            imageSemaphore.withPermit {
                // 二次检查，避免并发重复拉取同一 URL
                if (diskFile.isFile && diskFile.length() > 0L) {
                    runCatching { diskFile.readBytes() }.getOrNull()
                } else {
                    fetchImageBytes(url)?.also { bytes ->
                        runCatching {
                            trimPreviewDiskCacheIfNeeded()
                            diskFile.writeBytes(bytes)
                        }
                    }
                }
            }
        } ?: return@withContext null

        val plain = runCatching { SukiThemeMediaCrypto.decryptIfSealed(rawBytes) }.getOrNull()
            ?: return@withContext null
        val decoded = decodeSampledBitmap(plain, targetWidthPx) ?: return@withContext null
        memoryCache.put(cacheKey, decoded)
        decoded
    }

    private fun fetchImageBytes(url: String): ByteArray? = runCatching {
        val originBase = latestTokens.keys.firstOrNull { url.startsWith(it) }
        val token = originBase?.let { latestTokens[it] }.orEmpty()
        val conn = openConnection(
            urlStr = url,
            connectTimeoutMs = 8_000,
            readTimeoutMs = 15_000,
            token = token,
            tokenOriginBase = originBase,
            sendMediaDirect = originBase != null
        )
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            conn.inputStream.buffered().use { readLimited(it, MAX_PREVIEW_BYTES) }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun decodeSampledBitmap(bytes: ByteArray, targetWidthPx: Int): ImageBitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= targetWidthPx && sample < 8) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.asImageBitmap()
    }.getOrNull()

    private fun trimPreviewDiskCacheIfNeeded() {
        val files = previewDiskCacheDir.listFiles()?.filter { it.isFile } ?: return
        var total = files.sumOf { it.length() }
        if (total <= MAX_PREVIEW_DISK_BYTES) return
        files.sortedBy { it.lastModified() }.forEach { file ->
            if (total <= MAX_PREVIEW_DISK_BYTES / 2) return
            total -= file.length()
            file.delete()
        }
    }

    private fun openConnection(
        urlStr: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        token: String = "",
        tokenOriginBase: String? = null,
        sendMediaDirect: Boolean = false,
        configure: (HttpURLConnection) -> Unit = {}
    ): HttpURLConnection {
        val originHost = tokenOriginBase?.let { runCatching { URL(it).host }.getOrNull() }
        var currentUrl = urlStr
        var redirects = 0
        while (true) {
            val parsedUrl = URL(currentUrl)
            val sameOrigin = originHost != null && parsedUrl.host.equals(originHost, ignoreCase = true)
            val conn = (parsedUrl.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                setRequestProperty("User-Agent", "Mineoxa-ThemeStore/2.0")
                setRequestProperty("Accept", "*/*")
                if (sameOrigin && token.isNotBlank()) {
                    setRequestProperty(TOKEN_HEADER, token)
                }
                if (sameOrigin && sendMediaDirect) {
                    setRequestProperty(MEDIA_DIRECT_HEADER, MEDIA_DIRECT_VALUE)
                }
                if (redirects == 0) configure(this)
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank() || redirects >= 5) {
                    throw IOException("重定向次数过多或地址为空")
                }
                currentUrl = URL(parsedUrl, loc).toString()
                redirects++
                continue
            }
            return conn
        }
    }

    private fun readLimited(input: java.io.InputStream, limit: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(32 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > limit) throw IllegalStateException("响应体积超过上限")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun catalogCacheFile(baseUrl: String): File =
        File(cacheRoot, "catalog-${sha256Hex(baseUrl)}.json")

    private fun catalogEtagFile(baseUrl: String): File =
        File(cacheRoot, "catalog-${sha256Hex(baseUrl)}.etag")

    private fun sha256Hex(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(16)

    companion object {
        private const val PREFS_NAME = "theme_store_prefs"
        private const val KEY_SELECTED_SOURCE = "selected_source_url"
        private const val KEY_CUSTOM_SOURCES = "custom_source_urls"
        private const val TOKEN_HEADER = "X-Sukisu-Theme-Token"
        private const val MEDIA_DIRECT_HEADER = "X-Sukisu-Media-Direct"
        private const val MEDIA_DIRECT_VALUE = "skm1"

        const val MAX_PACKAGE_BYTES = 128L * 1024L * 1024L
        private const val MAX_CATALOG_BYTES = 8L * 1024L * 1024L
        private const val MAX_PREVIEW_BYTES = 8L * 1024L * 1024L
        private const val MAX_PREVIEW_DISK_BYTES = 32L * 1024L * 1024L

        private val accessLock = Any()
        private val latestTokens = java.util.concurrent.ConcurrentHashMap<String, String>()
        private val imageSemaphore = Semaphore(4)
        private val memoryCache = LruCache<String, ImageBitmap>(48)

        /** 将目录中的相对路径或完整 URL 解析为可请求的绝对地址。 */
        fun assetUrl(baseUrl: String, path: String): String? {
            val trimmed = path.trim()
            if (trimmed.isEmpty()) return null
            if (trimmed.startsWith("https://", ignoreCase = true) ||
                trimmed.startsWith("http://", ignoreCase = true)
            ) {
                return trimmed
            }
            val base = ThemeStoreDefaults.normalizeBaseUrl(baseUrl) ?: return null
            return base + trimmed.removePrefix("/")
        }
    }
}
