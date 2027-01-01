package com.mineserve.mobile.server

import com.mineserve.mobile.data.Tls13Compat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.xml.parsers.DocumentBuilderFactory

/**
 * WebDAV HTTP 状态异常（供同步器区分「配置/鉴权错误」与「可重试网络错误」）。
 */
class WebDavHttpException(val statusCode: Int, message: String) : IOException(message) {
    /** 401/403/404/405/409/507 等配置或权限类错误不应盲目重试。 */
    val isNonRetryable: Boolean
        get() = statusCode in setOf(400, 401, 403, 404, 405, 409, 413, 507)
}

/**
 * WebDAV 远程备份目标（零新增第三方依赖，适配 Nextcloud / 坚果云 / Alist / Synology）。
 *
 * 设计细节：
 * - 流式大文件上传（`PUT`）与删除/下载（`DELETE` / `GET`）走 [HttpURLConnection]（支持
 *   `setFixedLengthStreamingMode` 零 OOM 与 `Tls13Compat`）；
 * - Android 原生 `HttpURLConnection` 拒绝 `PROPFIND`/`MKCOL` 扩展动词，因此这两个轻量控制命令
 *   走 [rawWebDavRequest]（带严格 SNI + `HostnameVerifier` 的 `SSLSocket`/`Socket`）；
 * - `207 Multi-Status` XML 用标准命名空间无关 DOM 解析器（禁用 XXE），兼容 `d:`、`D:` 与无前缀命名空间。
 */
class WebDavBackupTarget(
    private val url: String,
    private val username: String,
    private val password: String,
    private val remotePath: String = "/MinexaBackups"
) : BackupTarget {

    private val normalizedBaseUri: URI by lazy {
        val raw = url.trim().trimEnd('/')
        require(raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true)) {
            "WebDAV 地址必须以 http:// 或 https:// 开头"
        }
        URI(raw)
    }

    private fun authHeaderValue(): String? {
        if (username.isEmpty() && password.isEmpty()) return null
        val encoded = Base64.getEncoder().encodeToString("$username:$password".toByteArray(Charsets.UTF_8))
        return "Basic $encoded"
    }

    /** 构造拼接了 baseUrl 路径与远端相对路径的完整规范化 URI。 */
    internal fun resolveRemoteUri(vararg extraSegments: String): URI {
        val base = normalizedBaseUri
        val basePath = base.rawPath?.trimEnd('/').orEmpty()
        val relSegments = buildList {
            remotePath.split('/').filter { it.isNotBlank() && it != "." && it != ".." }.forEach { add(it) }
            extraSegments.forEach { seg ->
                seg.split('/').filter { it.isNotBlank() && it != "." && it != ".." }.forEach { add(it) }
            }
        }
        val encodedTail = relSegments.joinToString("/") { encodePathSegment(it) }
        val fullPath = when {
            encodedTail.isEmpty() -> basePath.ifEmpty { "/" }
            basePath.isEmpty() -> "/$encodedTail"
            else -> "$basePath/$encodedTail"
        }
        return URI(base.scheme, base.rawUserInfo, base.host, base.port, null, null, null)
            .let { URI("${it.scheme}://${it.rawAuthority}$fullPath") }
    }

    override suspend fun testConnection(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val base = normalizedBaseUri
            val probeUri = URI("${base.scheme}://${base.rawAuthority}${base.rawPath?.ifEmpty { "/" } ?: "/"}")
            val resp = rawWebDavRequest(
                method = "PROPFIND",
                uri = probeUri,
                extraHeaders = mapOf(
                    "Depth" to "0",
                    "Content-Type" to "application/xml; charset=utf-8"
                ),
                body = PROPFIND_MINIMAL_BODY
            )
            if (resp.statusCode !in setOf(200, 207, 204)) {
                throw WebDavHttpException(resp.statusCode, describeStatus(resp.statusCode, "连接测试失败"))
            }
        }
    }

    override suspend fun ensureDir(instanceId: String) {
        withContext(Dispatchers.IO) {
            val base = normalizedBaseUri
            val basePath = base.rawPath?.trimEnd('/').orEmpty()
            val segments = buildList {
                remotePath.split('/').filter { it.isNotBlank() && it != "." && it != ".." }.forEach { add(it) }
                instanceId.split('/').filter { it.isNotBlank() && it != "." && it != ".." }.forEach { add(it) }
            }
            if (segments.isEmpty()) return@withContext
            var currentPath = basePath
            for (seg in segments) {
                currentPath = "$currentPath/${encodePathSegment(seg)}"
                val dirUri = URI("${base.scheme}://${base.rawAuthority}$currentPath/")
                val resp = rawWebDavRequest(method = "MKCOL", uri = dirUri)
                // 201 Created / 405 Method Not Allowed（目录已存在，Nextcloud & 坚果云标准返回）/ 301 / 302 均放行
                if (resp.statusCode !in setOf(200, 201, 204, 301, 302, 405)) {
                    throw WebDavHttpException(resp.statusCode, describeStatus(resp.statusCode, "创建远端目录失败 ($seg)"))
                }
            }
        }
    }

    override suspend fun upload(
        localFile: File,
        instanceId: String,
        fileName: String,
        onProgress: (uploadedBytes: Long, totalBytes: Long) -> Unit
    ) {
        withContext(Dispatchers.IO) {
            require(localFile.isFile) { "本地备份文件不存在: ${localFile.name}" }
            val targetUri = resolveRemoteUri(instanceId, fileName)
            val total = localFile.length()
            val conn = openHttpConnection(targetUri, "PUT", readTimeoutMs = TRANSFER_TIMEOUT_MS)
            try {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/zip")
                conn.setFixedLengthStreamingMode(total)
                onProgress(0L, total)
                FileInputStream(localFile).use { ins ->
                    conn.outputStream.use { out ->
                        val buf = ByteArray(64 * 1024)
                        var sent = 0L
                        var lastCallback = 0L
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            sent += n
                            val now = System.currentTimeMillis()
                            if (now - lastCallback >= 150L || sent == total) {
                                lastCallback = now
                                onProgress(sent, total)
                            }
                        }
                        out.flush()
                    }
                }
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw WebDavHttpException(code, describeStatus(code, "上传备份失败"))
                }
            } finally {
                conn.disconnect()
            }
        }
    }

    /** 校验远端文件是否存在且非空（用于清理旧备份前的二次安全核验）。 */
    suspend fun verifyRemoteFile(instanceId: String, fileName: String, expectedMinBytes: Long = 1L): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val targetUri = resolveRemoteUri(instanceId, fileName)
                val resp = rawWebDavRequest(
                    method = "PROPFIND",
                    uri = targetUri,
                    extraHeaders = mapOf(
                        "Depth" to "0",
                        "Content-Type" to "application/xml; charset=utf-8"
                    ),
                    body = PROPFIND_MINIMAL_BODY
                )
                if (resp.statusCode !in setOf(200, 207)) return@runCatching false
                val entries = parsePropfindEntries(resp.body, targetUri.rawPath.orEmpty(), includeExactTarget = true)
                val match = entries.firstOrNull() ?: return@runCatching true
                match.sizeBytes == 0L || match.sizeBytes >= expectedMinBytes
            }.getOrDefault(false)
        }

    override suspend fun listFiles(instanceId: String): List<RemoteBackupEntry> = withContext(Dispatchers.IO) {
        val dirUri = URI(resolveRemoteUri(instanceId).toString().trimEnd('/') + "/")
        val resp = rawWebDavRequest(
            method = "PROPFIND",
            uri = dirUri,
            extraHeaders = mapOf(
                "Depth" to "1",
                "Content-Type" to "application/xml; charset=utf-8"
            ),
            body = PROPFIND_MINIMAL_BODY
        )
        if (resp.statusCode == 404) return@withContext emptyList()
        if (resp.statusCode !in setOf(200, 207)) {
            throw WebDavHttpException(resp.statusCode, describeStatus(resp.statusCode, "读取远端目录失败"))
        }
        parsePropfindEntries(resp.body, dirUri.rawPath.orEmpty(), includeExactTarget = false)
            .filter { it.name.endsWith(".zip", ignoreCase = true) }
            .sortedWith(
                compareByDescending<RemoteBackupEntry> { it.lastModifiedMs }
                    .thenByDescending { it.name }
            )
    }

    override suspend fun delete(instanceId: String, fileName: String) {
        withContext(Dispatchers.IO) {
            val targetUri = resolveRemoteUri(instanceId, fileName)
            val conn = openHttpConnection(targetUri, "DELETE", readTimeoutMs = CONTROL_TIMEOUT_MS)
            try {
                val code = conn.responseCode
                if (code !in 200..299 && code != 404) {
                    throw WebDavHttpException(code, describeStatus(code, "删除远端旧备份失败 ($fileName)"))
                }
            } finally {
                conn.disconnect()
            }
        }
    }

    override suspend fun download(
        instanceId: String,
        fileName: String,
        destFile: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ) {
        withContext(Dispatchers.IO) {
            val targetUri = resolveRemoteUri(instanceId, fileName)
            destFile.parentFile?.mkdirs()
            val tmp = File(destFile.parentFile, "${destFile.name}.webdav.tmp")
            if (tmp.exists()) tmp.delete()
            val conn = openHttpConnection(targetUri, "GET", readTimeoutMs = TRANSFER_TIMEOUT_MS)
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw WebDavHttpException(code, describeStatus(code, "下载远端备份失败"))
                }
                val total = conn.contentLengthLong.coerceAtLeast(0L)
                onProgress(0L, total)
                conn.inputStream.use { ins ->
                    FileOutputStream(tmp).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var got = 0L
                        var lastCallback = 0L
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            got += n
                            val now = System.currentTimeMillis()
                            if (now - lastCallback >= 150L || (total > 0 && got == total)) {
                                lastCallback = now
                                onProgress(got, total)
                            }
                        }
                        out.flush()
                    }
                }
                if (destFile.exists()) destFile.delete()
                if (!tmp.renameTo(destFile)) {
                    tmp.copyTo(destFile, overwrite = true)
                    tmp.delete()
                }
            } catch (e: Exception) {
                tmp.delete()
                throw e
            } finally {
                conn.disconnect()
            }
        }
    }

    // ── HTTP / Raw WebDAV 传输 ──────────────────────────────────

    private fun openHttpConnection(uri: URI, method: String, readTimeoutMs: Int): HttpURLConnection {
        val conn = URL(uri.toString()).openConnection() as HttpURLConnection
        Tls13Compat.configure(conn)
        conn.requestMethod = method
        conn.instanceFollowRedirects = true
        conn.connectTimeout = CONNECT_TIMEOUT_MS
        conn.readTimeout = readTimeoutMs
        conn.setRequestProperty("User-Agent", USER_AGENT)
        authHeaderValue()?.let { conn.setRequestProperty("Authorization", it) }
        return conn
    }

    internal data class RawDavResponse(
        val statusCode: Int,
        val headers: Map<String, String>,
        val body: String
    )

    /**
     * 发送 `PROPFIND` / `MKCOL` 等 WebDAV 扩展方法（绕开 Android `HttpURLConnection` 对动词的白名单限制）。
     * HTTPS 连接启用 SNI 并严格通过 `HttpsURLConnection.getDefaultHostnameVerifier()` 校验服务端证书。
     */
    private fun rawWebDavRequest(
        method: String,
        uri: URI,
        extraHeaders: Map<String, String> = emptyMap(),
        body: String? = null,
        redirectDepth: Int = 0
    ): RawDavResponse {
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: "https"
        val rawHost = uri.host ?: throw IllegalArgumentException("无效的 WebDAV 主机名")
        val connectHost = rawHost.removePrefix("[").removeSuffix("]")
        val port = if (uri.port > 0) uri.port else if (scheme == "https") 443 else 80
        val rawPath = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
        val requestTarget = if (uri.rawQuery.isNullOrEmpty()) rawPath else "$rawPath?${uri.rawQuery}"
        val hostHeader = if ((scheme == "https" && port == 443) || (scheme == "http" && port == 80)) rawHost else "$rawHost:$port"
        val bodyBytes = body?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)

        val socket: Socket = if (scheme == "https") {
            val raw = Socket()
            raw.connect(InetSocketAddress(connectHost, port), CONNECT_TIMEOUT_MS)
            val factory = Tls13Compat.socketFactory()
            val ssl = factory.createSocket(raw, connectHost, port, true) as SSLSocket
            ssl.soTimeout = CONTROL_TIMEOUT_MS
            if (isDnsHostName(connectHost)) {
                runCatching {
                    val params = ssl.sslParameters
                    params.serverNames = listOf(SNIHostName(connectHost))
                    ssl.sslParameters = params
                }
            }
            ssl.startHandshake()
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(connectHost, ssl.session)) {
                ssl.close()
                throw IOException("WebDAV TLS 证书主机名校验失败: $connectHost")
            }
            ssl
        } else {
            Socket().apply {
                connect(InetSocketAddress(connectHost, port), CONNECT_TIMEOUT_MS)
                soTimeout = CONTROL_TIMEOUT_MS
            }
        }

        socket.use { sock ->
            val head = buildString {
                append(method).append(' ').append(requestTarget).append(" HTTP/1.1\r\n")
                append("Host: ").append(hostHeader).append("\r\n")
                append("User-Agent: ").append(USER_AGENT).append("\r\n")
                append("Accept: */*\r\n")
                append("Connection: close\r\n")
                authHeaderValue()?.let { append("Authorization: ").append(it).append("\r\n") }
                extraHeaders.forEach { (k, v) -> append(k).append(": ").append(v).append("\r\n") }
                if (bodyBytes.isNotEmpty()) {
                    append("Content-Length: ").append(bodyBytes.size).append("\r\n")
                }
                append("\r\n")
            }
            val out = sock.getOutputStream()
            out.write(head.toByteArray(Charsets.UTF_8))
            if (bodyBytes.isNotEmpty()) out.write(bodyBytes)
            out.flush()

            val resp = readRawHttpResponse(BufferedInputStream(sock.getInputStream()))
            if (resp.statusCode in setOf(301, 302, 307, 308) && redirectDepth < 3) {
                val loc = resp.headers["location"]?.trim()
                if (!loc.isNullOrEmpty()) {
                    val nextUri = uri.resolve(loc)
                    // 同源重定向时跟随（跨主机拒绝携带 Basic Auth）
                    if (nextUri.host.equals(uri.host, ignoreCase = true)) {
                        return rawWebDavRequest(method, nextUri, extraHeaders, body, redirectDepth + 1)
                    }
                }
            }
            return resp
        }
    }

    private fun readRawHttpResponse(input: BufferedInputStream): RawDavResponse {
        val statusLine = readAsciiLine(input) ?: throw IOException("WebDAV 服务端提前关闭连接")
        val statusCode = statusLine.split(' ').getOrNull(1)?.toIntOrNull()
            ?: throw IOException("无法解析 WebDAV 响应状态行: $statusLine")
        val headers = LinkedHashMap<String, String>()
        while (true) {
            val line = readAsciiLine(input) ?: break
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx > 0) {
                headers[line.substring(0, idx).trim().lowercase(Locale.ROOT)] = line.substring(idx + 1).trim()
            }
        }
        val bodyBytes = if (headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true) {
            readChunkedBody(input)
        } else {
            val len = headers["content-length"]?.toIntOrNull()
            if (len != null && len >= 0) {
                readFixedBody(input, len.coerceAtMost(MAX_XML_BODY_BYTES))
            } else {
                readAllBody(input)
            }
        }
        return RawDavResponse(statusCode, headers, bodyBytes.toString(Charsets.UTF_8))
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val out = ByteArrayOutputStream(128)
        while (true) {
            val b = input.read()
            if (b == -1) return if (out.size() == 0) null else out.toString("UTF-8")
            if (b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
            if (out.size() > 16 * 1024) throw IOException("WebDAV 响应头行过长")
        }
        return out.toString("UTF-8")
    }

    private fun readFixedBody(input: BufferedInputStream, len: Int): ByteArray {
        val buf = ByteArray(len)
        var off = 0
        while (off < len) {
            val n = input.read(buf, off, len - off)
            if (n <= 0) break
            off += n
        }
        return if (off == len) buf else buf.copyOf(off)
    }

    private fun readChunkedBody(input: BufferedInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val sizeLine = readAsciiLine(input) ?: break
            if (sizeLine.isBlank()) continue
            val size = sizeLine.substringBefore(';').trim().toIntOrNull(16) ?: break
            if (size <= 0) break
            val toRead = size.coerceAtMost(MAX_XML_BODY_BYTES - out.size())
            if (toRead > 0) out.write(readFixedBody(input, toRead))
            if (out.size() >= MAX_XML_BODY_BYTES) break
            readAsciiLine(input) // trailing CRLF
        }
        return out.toByteArray()
    }

    private fun readAllBody(input: BufferedInputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < MAX_XML_BODY_BYTES) {
            val n = input.read(buf, 0, minOf(buf.size, MAX_XML_BODY_BYTES - out.size()))
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    companion object {
        private const val USER_AGENT = "Mineoxa/1.0 (Android WebDAV)"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val CONTROL_TIMEOUT_MS = 20_000
        private const val TRANSFER_TIMEOUT_MS = 120_000
        private const val MAX_XML_BODY_BYTES = 2 * 1024 * 1024

        private const val PROPFIND_MINIMAL_BODY =
            """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getcontentlength/><d:getlastmodified/></d:prop></d:propfind>"""

        /** 常用 WebDAV 服务预设 */
        const val PRESET_JIANGUOYUN = "https://dav.jianguoyun.com/dav/"
        const val PRESET_NEXTCLOUD_TEMPLATE = "https://your-nextcloud.example.com/remote.php/dav/files/username/"

        /** 判断主机是否为可传入 `SNIHostName` 的合法域名（IPv4/IPv6 字面量按 RFC 6066 不允许作为 SNI）。 */
        internal fun isDnsHostName(host: String): Boolean {
            if (host.isBlank() || host.contains(':')) return false
            if (host.matches(Regex("""^(\d{1,3}\.){3}\d{1,3}$"""))) return false
            return true
        }

        internal fun encodePathSegment(segment: String): String =
            URLEncoder.encode(segment, "UTF-8").replace("+", "%20")

        internal fun describeStatus(code: Int, action: String): String = when (code) {
            401 -> "$action：账号或应用密码错误 (HTTP 401，坚果云请使用应用密码)"
            403 -> "$action：无写入权限或路径受限 (HTTP 403，坚果云请指定子目录而非根目录)"
            404 -> "$action：远端路径不存在 (HTTP 404)"
            405 -> "$action：服务端不支持该 WebDAV 方法 (HTTP 405)"
            409 -> "$action：父目录缺失冲突 (HTTP 409)"
            413 -> "$action：备份文件超出服务端单文件体积限制 (HTTP 413)"
            507 -> "$action：云盘存储空间不足 (HTTP 507)"
            else -> "$action (HTTP $code)"
        }

        /**
         * 解析 WebDAV `207 Multi-Status` XML 响应。
         *
         * 使用命名空间无关的 DOM 解析（禁用 DOCTYPE / 外部实体防 XXE），
         * 同时兼容 Nextcloud（`d:response`）、坚果云（`D:response`）及默认命名空间格式。
         */
        internal fun parsePropfindEntries(
            xml: String,
            requestPath: String,
            includeExactTarget: Boolean = false
        ): List<RemoteBackupEntry> {
            val trimmed = xml.trim()
            if (trimmed.isEmpty()) return emptyList()
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                runCatching { isExpandEntityReferences = false }
            }
            val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(trimmed)))
            val normalizedReqPath = decodePathSafe(requestPath).trimEnd('/')
            val responses = doc.getElementsByTagNameNS("*", "response")
            val result = mutableListOf<RemoteBackupEntry>()
            for (i in 0 until responses.length) {
                val node = responses.item(i) as? Element ?: continue
                val hrefRaw = firstChildTextNS(node, "href")?.trim().orEmpty()
                if (hrefRaw.isEmpty()) continue
                val hrefPath = extractPathFromHref(hrefRaw)
                val decodedPath = decodePathSafe(hrefPath).trimEnd('/')
                if (!includeExactTarget && decodedPath.equals(normalizedReqPath, ignoreCase = true)) {
                    continue
                }
                val isCollection = node.getElementsByTagNameNS("*", "collection").length > 0 ||
                    hrefPath.endsWith("/")
                if (isCollection) continue
                val name = decodedPath.substringAfterLast('/')
                if (name.isBlank()) continue
                val sizeBytes = firstChildTextNS(node, "getcontentlength")?.trim()?.toLongOrNull() ?: 0L
                val lastModRaw = firstChildTextNS(node, "getlastmodified")?.trim().orEmpty()
                val lastModMs = parseHttpDateToMillis(lastModRaw)
                val lastModFormatted = formatRemoteLastModified(lastModMs, lastModRaw)
                result += RemoteBackupEntry(
                    name = name,
                    sizeBytes = sizeBytes,
                    lastModifiedText = lastModFormatted,
                    lastModifiedMs = lastModMs
                )
            }
            return result
        }

        private val LOCAL_TIME_FORMATTER: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)

        /**
         * 解析 WebDAV `<getlastmodified>`（常见为 RFC 1123 GMT，如 `Sun, 27 Dec 2026 05:12:34 GMT`，
         * 或 ISO-8601 / RFC 1036 / asctime）为 UTC 毫秒时间戳；无法解析时返回 `0L`。
         */
        internal fun parseHttpDateToMillis(raw: String): Long {
            val s = raw.trim()
            if (s.isEmpty()) return 0L
            runCatching {
                return ZonedDateTime.parse(s, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
            }
            runCatching {
                return Instant.parse(s).toEpochMilli()
            }
            runCatching {
                return ZonedDateTime.parse(s, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant().toEpochMilli()
            }
            val fallbackPatterns = listOf(
                "EEE, dd MMM yyyy HH:mm:ss zzz",
                "EEE, d MMM yyyy HH:mm:ss zzz",
                "EEEE, dd-MMM-yy HH:mm:ss zzz",
                "EEE MMM d HH:mm:ss yyyy",
                "yyyy-MM-dd HH:mm:ss"
            )
            for (pattern in fallbackPatterns) {
                runCatching {
                    val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                        timeZone = TimeZone.getTimeZone("GMT")
                    }
                    val parsed = sdf.parse(s)
                    if (parsed != null) return parsed.time
                }
            }
            return 0L
        }

        /**
         * 将远端备份时间转换为指定本地时区（默认设备系统时区）的 `yyyy-MM-dd HH:mm:ss` 格式。
         */
        fun formatRemoteLastModified(
            lastModifiedMs: Long,
            fallbackRaw: String = "",
            zoneId: ZoneId = ZoneId.systemDefault()
        ): String {
            val ms = if (lastModifiedMs > 0L) lastModifiedMs else parseHttpDateToMillis(fallbackRaw)
            if (ms > 0L) {
                return LOCAL_TIME_FORMATTER.withZone(zoneId).format(Instant.ofEpochMilli(ms))
            }
            return fallbackRaw.trim()
        }

        private fun firstChildTextNS(parent: Element, localName: String): String? {
            val list = parent.getElementsByTagNameNS("*", localName)
            if (list.length == 0) return null
            return list.item(0)?.textContent
        }

        private fun extractPathFromHref(href: String): String {
            return if (href.startsWith("http://", ignoreCase = true) || href.startsWith("https://", ignoreCase = true)) {
                runCatching { URI(href).rawPath.orEmpty() }.getOrDefault(href)
            } else {
                href
            }
        }

        private fun decodePathSafe(path: String): String =
            runCatching { URLDecoder.decode(path.replace("+", "%2B"), "UTF-8") }.getOrDefault(path)
    }
}
