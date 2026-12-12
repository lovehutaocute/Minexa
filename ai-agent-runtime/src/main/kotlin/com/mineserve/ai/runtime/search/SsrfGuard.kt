package com.mineserve.ai.runtime.search

import com.mineserve.ai.api.AiHostBridge
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.nio.charset.Charset
import java.util.Locale

/**
 * 网络安全与有界 HTTP 传输层：
 * - 严格阻断内网/回环/CGNAT/链路本地/云元数据与 IPv4-mapped IPv6 SSRF；
 * - 禁用底层自动跳转，逐跳解析 Location 并重新做 DNS + IP 安全校验；
 * - 强制字节上限读取与响应头/HTML Meta 字符集识别，防止 OOM 与中文乱码。
 */
internal object SsrfGuard {

    private const val MAX_REDIRECT_HOPS = 5
    private const val USER_AGENT_DESKTOP =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"

    private val BLOCKED_HOSTNAMES = setOf(
        "localhost",
        "localhost.localdomain",
        "ip6-localhost",
        "ip6-loopback",
        "broadcasthost",
        "metadata.google.internal",
        "metadata.goog"
    )

    private val META_CHARSET_RE = Regex(
        """<meta[^>]+charset\s*=\s*["']?\s*([A-Za-z0-9_\-]+)""",
        RegexOption.IGNORE_CASE
    )
    private val HEX_OR_INT_IP_RE = Regex("""^(0x[0-9a-f]+|0[0-7]+|\d+)$""", RegexOption.IGNORE_CASE)

    data class HttpResponsePayload(
        val statusCode: Int,
        val finalUrl: String,
        val contentType: String,
        val body: String
    )

    /**
     * 校验 URL 为合法且非内网的公开 HTTP/HTTPS 地址。
     */
    fun validatePublicUrl(rawUrl: String): URI {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            throw SecurityException("安全拦截：URL 不能为空")
        }
        val uri = runCatching { URI(trimmed) }.getOrElse {
            throw SecurityException("安全拦截：URL 格式非法")
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
        if (scheme != "http" && scheme != "https") {
            throw SecurityException("安全拦截：仅允许访问 http/https 公开网页协议")
        }
        if (!uri.rawUserInfo.isNullOrEmpty()) {
            throw SecurityException("安全拦截：禁止在 URL 中携带认证信息")
        }
        val rawHost = uri.host?.trim().orEmpty()
        if (rawHost.isEmpty()) {
            throw SecurityException("安全拦截：URL 缺少有效主机名")
        }
        val cleanHost = rawHost.removePrefix("[").removeSuffix("]").trimEnd('.').lowercase(Locale.ROOT)
        if (isBlockedHostname(cleanHost) || isObfuscatedNumericIp(cleanHost)) {
            throw SecurityException("安全拦截：禁止访问本地、内网或保留主机地址 ($cleanHost)")
        }

        val addresses = runCatching { InetAddress.getAllByName(cleanHost) }.getOrNull()
        if (addresses != null && addresses.isNotEmpty()) {
            for (addr in addresses) {
                if (isPrivateOrReservedAddress(addr)) {
                    throw SecurityException(
                        "安全拦截：目标主机 $cleanHost 解析到受限或内网地址 (${addr.hostAddress})"
                    )
                }
            }
        } else if (isLiteralIpBlocked(cleanHost)) {
            throw SecurityException("安全拦截：禁止访问内网或保留 IP 地址 ($cleanHost)")
        }
        return uri
    }

    internal fun isBlockedHostname(host: String): Boolean {
        val h = host.lowercase(Locale.ROOT).trimEnd('.')
        if (h in BLOCKED_HOSTNAMES) return true
        return h.endsWith(".localhost") ||
            h.endsWith(".local") ||
            h.endsWith(".internal") ||
            h.endsWith(".localdomain") ||
            h.endsWith(".home.arpa")
    }

    private fun isObfuscatedNumericIp(host: String): Boolean {
        // 拦截 2130706433 / 0x7f000001 / 0177.0.0.1 等单整数或八进制/十六进制变形 IP
        if (HEX_OR_INT_IP_RE.matches(host)) return true
        val parts = host.split('.')
        if (parts.size == 4 && parts.all { p -> p.startsWith("0x", true) || (p.length > 1 && p.startsWith("0")) }) {
            return true
        }
        return false
    }

    internal fun isLiteralIpBlocked(host: String): Boolean {
        val clean = host.removePrefix("[").removeSuffix("]").substringBefore('%').lowercase(Locale.ROOT)
        if (clean.contains(':')) {
            if (clean == "::" || clean == "::1" || clean.startsWith("fe80:") ||
                clean.startsWith("fc") || clean.startsWith("fd") || clean.startsWith("ff")
            ) {
                return true
            }
            if (clean.startsWith("::ffff:")) {
                return isLiteralIpBlocked(clean.removePrefix("::ffff:"))
            }
            return false
        }
        val octets = clean.split('.')
        if (octets.size == 4 && octets.all { it.toIntOrNull() in 0..255 }) {
            val bytes = octets.map { it.toInt().toByte() }.toByteArray()
            return isBlockedIpv4Bytes(bytes)
        }
        return false
    }

    internal fun isPrivateOrReservedAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return true
        }
        return when (addr) {
            is Inet4Address -> isBlockedIpv4Bytes(addr.address)
            is Inet6Address -> isBlockedIpv6Bytes(addr.address)
            else -> true
        }
    }

    private fun isBlockedIpv4Bytes(b: ByteArray): Boolean {
        if (b.size != 4) return true
        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        val b2 = b[2].toInt() and 0xFF
        return when {
            b0 == 0 -> true // 0.0.0.0/8
            b0 == 10 -> true // 10.0.0.0/8
            b0 == 100 && b1 in 64..127 -> true // 100.64.0.0/10 CGNAT
            b0 == 127 -> true // 127.0.0.0/8
            b0 == 169 && b1 == 254 -> true // 169.254.0.0/16 Link-local & Metadata
            b0 == 172 && b1 in 16..31 -> true // 172.16.0.0/12
            b0 == 192 && b1 == 0 && b2 == 0 -> true // 192.0.0.0/24 IETF protocol
            b0 == 192 && b1 == 0 && b2 == 2 -> true // 192.0.2.0/24 TEST-NET-1
            b0 == 192 && b1 == 168 -> true // 192.168.0.0/16
            b0 == 198 && (b1 == 18 || b1 == 19) -> true // 198.18.0.0/15 Benchmarking
            b0 == 198 && b1 == 51 && b2 == 100 -> true // 198.51.100.0/24 TEST-NET-2
            b0 == 203 && b1 == 0 && b2 == 113 -> true // 203.0.113.0/24 TEST-NET-3
            b0 >= 224 -> true // 224.0.0.0/4 Multicast & 240.0.0.0/4 Reserved
            else -> false
        }
    }

    private fun isBlockedIpv6Bytes(b: ByteArray): Boolean {
        if (b.size != 16) return true
        val allZero = b.all { it.toInt() == 0 }
        if (allZero) return true // ::
        val isLoopback = (0 until 15).all { b[it].toInt() == 0 } && b[15].toInt() == 1
        if (isLoopback) return true // ::1
        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        if ((b0 and 0xFE) == 0xFC) return true // fc00::/7 Unique Local Address
        if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return true // fe80::/10 Link-local
        if (b0 == 0xFF) return true // ff00::/8 Multicast
        // IPv4-mapped ::ffff:a.b.c.d 或 IPv4-compatible ::a.b.c.d
        val prefix10Zero = (0 until 10).all { b[it].toInt() == 0 }
        val isMapped = prefix10Zero && (b[10].toInt() and 0xFF) == 0xFF && (b[11].toInt() and 0xFF) == 0xFF
        val isCompatible = prefix10Zero && b[10].toInt() == 0 && b[11].toInt() == 0
        if (isMapped || isCompatible) {
            return isBlockedIpv4Bytes(byteArrayOf(b[12], b[13], b[14], b[15]))
        }
        return false
    }

    fun getWithRedirects(
        rawUrl: String,
        bridge: AiHostBridge,
        call: CancellableHttpCall? = null,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = 5_000,
        readTimeoutMs: Int = 7_500,
        maxBytes: Int = 512 * 1024,
        enforcePublicAddress: Boolean = true
    ): HttpResponsePayload {
        var currentUri = if (enforcePublicAddress) validatePublicUrl(rawUrl) else URI(rawUrl)
        var hops = 0
        while (true) {
            if (call?.isCancelled == true) {
                throw ProviderException(ProviderFailureKind.TIMEOUT, "请求已取消")
            }
            val conn = bridge.openHttpConnection(currentUri.toString())
            call?.attach(conn)
            try {
                conn.instanceFollowRedirects = false
                conn.requestMethod = "GET"
                conn.connectTimeout = connectTimeoutMs
                conn.readTimeout = readTimeoutMs
                conn.setRequestProperty("User-Agent", headers["User-Agent"] ?: USER_AGENT_DESKTOP)
                conn.setRequestProperty("Accept", headers["Accept"] ?: "text/html,application/xhtml+xml,application/json,text/plain;q=0.9,*/*;q=0.5")
                conn.setRequestProperty("Accept-Language", headers["Accept-Language"] ?: "zh-CN,zh;q=0.9,en;q=0.8")
                headers.forEach { (k, v) ->
                    if (!k.equals("User-Agent", true) && !k.equals("Accept", true) && !k.equals("Accept-Language", true)) {
                        conn.setRequestProperty(k, v)
                    }
                }
                val code = conn.responseCode
                if (code in 300..399) {
                    val location = conn.getHeaderField("Location")?.trim().orEmpty()
                    if (location.isEmpty()) {
                        throw ProviderException(ProviderFailureKind.NETWORK_ERROR, "HTTP $code 重定向缺少 Location")
                    }
                    if (++hops > MAX_REDIRECT_HOPS) {
                        throw ProviderException(ProviderFailureKind.NETWORK_ERROR, "重定向次数超过 $MAX_REDIRECT_HOPS 次")
                    }
                    val resolved = currentUri.resolve(location).toString()
                    currentUri = if (enforcePublicAddress) validatePublicUrl(resolved) else URI(resolved)
                    continue
                }
                val contentType = conn.contentType.orEmpty()
                val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
                val rawBytes = stream?.use { readBoundedBytes(it, maxBytes) } ?: ByteArray(0)
                val charset = resolveCharset(contentType, rawBytes)
                val body = String(rawBytes, charset)
                return HttpResponsePayload(
                    statusCode = code,
                    finalUrl = currentUri.toString(),
                    contentType = contentType,
                    body = body
                )
            } catch (e: SocketTimeoutException) {
                throw ProviderException(ProviderFailureKind.TIMEOUT, "请求超时: ${e.message ?: "timeout"}")
            } finally {
                call?.detach(conn)
                runCatching { conn.disconnect() }
            }
        }
    }

    fun postJson(
        url: String,
        jsonBody: String,
        bridge: AiHostBridge,
        call: CancellableHttpCall? = null,
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = 5_000,
        readTimeoutMs: Int = 8_000,
        maxBytes: Int = 384 * 1024
    ): HttpResponsePayload {
        if (call?.isCancelled == true) {
            throw ProviderException(ProviderFailureKind.TIMEOUT, "请求已取消")
        }
        val conn = bridge.openHttpConnection(url)
        call?.attach(conn)
        try {
            conn.instanceFollowRedirects = false
            conn.requestMethod = "POST"
            conn.connectTimeout = connectTimeoutMs
            conn.readTimeout = readTimeoutMs
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("Accept", "application/json")
            conn.setRequestProperty("User-Agent", headers["User-Agent"] ?: USER_AGENT_DESKTOP)
            headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
            conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val contentType = conn.contentType.orEmpty()
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val rawBytes = stream?.use { readBoundedBytes(it, maxBytes) } ?: ByteArray(0)
            val charset = resolveCharset(contentType, rawBytes)
            return HttpResponsePayload(
                statusCode = code,
                finalUrl = url,
                contentType = contentType,
                body = String(rawBytes, charset)
            )
        } catch (e: SocketTimeoutException) {
            throw ProviderException(ProviderFailureKind.TIMEOUT, "请求超时: ${e.message ?: "timeout"}")
        } finally {
            call?.detach(conn)
            runCatching { conn.disconnect() }
        }
    }

    private fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var remaining = maxBytes
        while (remaining > 0) {
            val n = input.read(buf, 0, minOf(buf.size, remaining))
            if (n <= 0) break
            out.write(buf, 0, n)
            remaining -= n
        }
        return out.toByteArray()
    }

    private fun resolveCharset(contentType: String, sampleBytes: ByteArray): Charset {
        val ctMatch = Regex("""charset\s*=\s*["']?([A-Za-z0-9_\-]+)""", RegexOption.IGNORE_CASE)
            .find(contentType)?.groupValues?.getOrNull(1)
        if (!ctMatch.isNullOrBlank()) {
            runCatching { return Charset.forName(ctMatch.trim()) }
        }
        val headAscii = String(sampleBytes, 0, minOf(sampleBytes.size, 2048), Charsets.ISO_8859_1)
        val metaMatch = META_CHARSET_RE.find(headAscii)?.groupValues?.getOrNull(1)
        if (!metaMatch.isNullOrBlank()) {
            runCatching { return Charset.forName(metaMatch.trim()) }
        }
        return Charsets.UTF_8
    }
}
