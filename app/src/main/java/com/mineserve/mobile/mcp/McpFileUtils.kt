package com.mineserve.mobile.mcp

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

/**
 * MCP 文件工具的纯 JVM 辅助函数（可单测）：
 *  - 沙盒路径解析：任何读写都限制在服务器目录内
 *  - 高效日志尾部读取：从文件末尾按块回扫定位行边界，避免整文件加载
 */
object McpFileUtils {

    /**
     * 把相对路径解析到 [root] 内的绝对路径。
     * 越界（`..`、绝对路径、符号链接逃逸）抛 [IllegalArgumentException]。
     */
    fun sandboxedFile(root: File, relPath: String): File {
        val cleanRoot = root.canonicalFile
        val trimmed = relPath.trim().ifEmpty { "." }
        val target = File(cleanRoot, trimmed).canonicalFile
        if (target != cleanRoot && !target.path.startsWith(cleanRoot.path + File.separator)) {
            throw IllegalArgumentException("Path escapes the server directory: $relPath")
        }
        return target
    }

    /**
     * 读取文件末尾最多 [maxLines] 行（UTF-8）。
     * 从文件末尾按 8KB 块回扫定位行边界，只读需要的部分；
     * 超过 [maxBytes] 时进一步裁剪，此时会丢弃被截断的首行。
     */
    fun tailLines(file: File, maxLines: Int, maxBytes: Long = 2L * 1024 * 1024): List<String> {
        if (maxLines <= 0 || !file.isFile || file.length() == 0L) return emptyList()
        RandomAccessFile(file, "r").use { raf ->
            val size = raf.length()
            var pos = size
            var newlines = 0
            var start = 0L
            var found = false
            val buf = ByteArray(8192)
            while (pos > 0 && !found) {
                val read = minOf(buf.size.toLong(), pos).toInt()
                pos -= read
                raf.seek(pos)
                raf.readFully(buf, 0, read)
                for (i in read - 1 downTo 0) {
                    if (buf[i] == '\n'.code.toByte()) {
                        newlines++
                        if (newlines > maxLines) {
                            start = pos + i + 1
                            found = true
                            break
                        }
                    }
                }
            }
            if (found) {
                // start 定位在某个 '\n' 之后：行边界天然完整；仅当字节上限进一步裁剪时才丢首行
                var dropFirst = false
                if (size - start > maxBytes) {
                    start = size - maxBytes
                    dropFirst = true
                }
                return readFrom(raf, start, size, dropFirst).takeLast(maxLines)
            }
            // 行数不足：整读（必要时按字节裁剪并丢弃被截断的首行）
            val clipped = (size - maxBytes).coerceAtLeast(0L)
            return readFrom(raf, clipped, size, dropFirstLine = clipped > 0L).takeLast(maxLines)
        }
    }

    private fun readFrom(raf: RandomAccessFile, from: Long, to: Long, dropFirstLine: Boolean): List<String> {
        if (to <= from) return emptyList()
        val out = ByteArray((to - from).toInt())
        raf.seek(from)
        raf.readFully(out)
        var lines = String(out, Charsets.UTF_8).split('\n')
        // 尾部换行会 split 出一个空串；截断起点可能落在多字节字符中间，首行一并丢弃
        if (lines.lastOrNull()?.isEmpty() == true) lines = lines.dropLast(1)
        if (dropFirstLine && lines.isNotEmpty()) lines = lines.drop(1)
        return lines.map { it.trimEnd('\r') }
    }

    /**
     * 读取文件从 [fromOffset] 之后新追加的日志行（UTF-8）。
     * 若文件尚未存在、长度为 0 或无新增内容返回空列表；若发生日志轮转（当前长度小于 [fromOffset]）
     * 或 [fromOffset] < 0，则安全回退读取文件末尾最多 [maxLines] 行。
     */
    fun readAppendedLines(
        file: File,
        fromOffset: Long,
        maxLines: Int = 60,
        maxBytes: Long = 32L * 1024
    ): List<String> {
        if (maxLines <= 0 || !file.isFile) return emptyList()
        val size = file.length()
        if (size <= 0L) return emptyList()
        if (fromOffset < 0L || size < fromOffset) {
            return tailLines(file, maxLines, maxBytes)
        }
        if (size == fromOffset) return emptyList()
        RandomAccessFile(file, "r").use { raf ->
            val actualSize = raf.length()
            if (actualSize <= fromOffset) return emptyList()
            val clippedStart = maxOf(fromOffset, actualSize - maxBytes)
            val dropFirst = clippedStart > fromOffset
            return readFrom(raf, clippedStart, actualSize, dropFirstLine = dropFirst).takeLast(maxLines)
        }
    }

    /**
     * 递归删除目录/文件，返回实际删掉的条目数（不含失败的）。
     *
     * **绝不能自己写 `File.isDirectory` + `listFiles()` 递归**：`isDirectory` 会跟随
     * 符号链接，`listFiles()` 枚举的是链接目标，于是 `delete_file {"path":"world"}`
     * 会把 `world/xxx -> ../home/snapshots` 指向的沙盒外内容一并删掉。服务器目录里
     * 这类软链很常见（BDS 的 run 目录本身就是一堆回链），不是理论场景。
     *
     * 统一走 [FileOps.deleteRecursivelyCounted]：广度收集、逆序删除、软链只删链接本身。
     */
    fun deleteRecursivelyCounted(file: File): Int =
        com.mineserve.mobile.data.FileOps.deleteRecursivelyCounted(file)

    /** 是否疑似二进制内容（前 8KB 出现 NUL 字节） */
    fun looksBinary(file: File): Boolean =
        file.inputStream().use { input ->
            val head = ByteArray(8192)
            val n = input.read(head)
            (0 until (n.coerceAtLeast(0))).any { head[it] == 0.toByte() }
        }

    data class TextEdit(val oldText: String, val newText: String)

    data class TextEditOutcome(
        val updatedText: String,
        val replacements: Int,
        val firstChangedLine: Int,
        val lineDelta: Int
    )

    /**
     * 对文本内容按顺序原子执行一组精确字符串替换：
     * - 自动兼容 CRLF/LF 换行符（匹配前统一按 LF，写回时恢复原文件是否使用 CRLF）；
     * - 默认要求每条 `oldText` 唯一匹配（`replaceAll=false`），0 匹配或多匹配均报错且不产生半成品。
     */
    fun applyTextEdits(
        original: String,
        edits: List<TextEdit>,
        replaceAll: Boolean = false
    ): Result<TextEditOutcome> {
        if (edits.isEmpty()) {
            return Result.failure(IllegalArgumentException("No edits provided: specify old_text/new_text or edits array."))
        }
        val usesCrlf = original.contains("\r\n")
        var current = if (usesCrlf) original.replace("\r\n", "\n") else original
        val originalLineCount = countLines(current)
        var totalReplacements = 0
        var firstChangedLine = Int.MAX_VALUE

        for ((idx, rawEdit) in edits.withIndex()) {
            val oldNorm = rawEdit.oldText.replace("\r\n", "\n")
            val newNorm = rawEdit.newText.replace("\r\n", "\n")
            if (oldNorm.isEmpty()) {
                return Result.failure(IllegalArgumentException("Edit #${idx + 1}: old_text must not be empty."))
            }
            val matchPositions = findOccurrences(current, oldNorm)
            if (matchPositions.isEmpty()) {
                return Result.failure(
                    IllegalArgumentException(
                        "Edit #${idx + 1}: old_text not found in file (verify exact text, quotes, and indentation)."
                    )
                )
            }
            if (matchPositions.size > 1 && !replaceAll) {
                return Result.failure(
                    IllegalArgumentException(
                        "Edit #${idx + 1}: old_text matched ${matchPositions.size} locations; include more surrounding context or pass replace_all=true."
                    )
                )
            }
            val firstLine = 1 + current.substring(0, matchPositions.first()).count { it == '\n' }
            if (firstLine < firstChangedLine) firstChangedLine = firstLine

            current = if (replaceAll) {
                totalReplacements += matchPositions.size
                current.replace(oldNorm, newNorm)
            } else {
                totalReplacements += 1
                val pos = matchPositions.first()
                current.substring(0, pos) + newNorm + current.substring(pos + oldNorm.length)
            }
        }

        val lineDelta = countLines(current) - originalLineCount
        val restored = if (usesCrlf) current.replace("\n", "\r\n") else current
        return Result.success(
            TextEditOutcome(
                updatedText = restored,
                replacements = totalReplacements,
                firstChangedLine = if (firstChangedLine == Int.MAX_VALUE) 1 else firstChangedLine,
                lineDelta = lineDelta
            )
        )
    }

    private fun findOccurrences(haystack: String, needle: String): List<Int> {
        val positions = mutableListOf<Int>()
        var start = 0
        while (start <= haystack.length - needle.length) {
            val found = haystack.indexOf(needle, startIndex = start)
            if (found < 0) break
            positions += found
            start = found + needle.length
        }
        return positions
    }

    private fun countLines(text: String): Int =
        if (text.isEmpty()) 0 else text.count { it == '\n' } + 1

    /**
     * 从远端下载 URL 推导安全的落盘文件名。
     *
     * 为什么必须净化：url 来自 Modrinth / 用户传入等外部数据源，不可信。
     * 若直接取 `url.substringAfterLast('/')` 再 URLDecoder 解码，`%2F` 会解成 `/`、
     * `%2e%2e` 会解成 `..`；下游只补 `.jar` 后缀就 `File(dir, name)`，
     * 可越界写到目标目录之外。
     * 做法：解码后只保留最后一个路径段（同时处理 `/` 与 `\`），再拒绝空串、`.`、`..`；
     * 仍不合法则回退到一个同样经过路径成分剥离的安全默认名（保留 `.jar` 后缀）。
     *
     * @param fallbackStem 回退名用的主干（同样是不可信输入，会再剥一次路径成分）
     */
    fun safeRemoteFileName(url: String, fallbackStem: String): String {
        val decoded = runCatching { java.net.URLDecoder.decode(url.substringAfterLast('/'), "UTF-8") }
            .getOrNull().orEmpty()
        // 解码后仍可能由 %2F / %5C 还原出分隔符，取最后一段彻底消除目录成分
        val candidate = decoded.substringAfterLast('/').substringAfterLast('\\').trim()
        if (candidate.isNotEmpty() && candidate != "." && candidate != "..") return candidate
        val fallback = fallbackStem.substringAfterLast('/').substringAfterLast('\\').trim()
        return if (fallback.isNotEmpty() && fallback != "." && fallback != "..") "$fallback.jar" else "download.jar"
    }

    /** 支持的摘要算法白名单（避免把任意字符串交给 MessageDigest 抛异常） */
    private val DIGEST_ALGORITHMS = mapOf(
        "md5" to "MD5",
        "sha1" to "SHA-1",
        "sha256" to "SHA-256"
    )

    /**
     * 计算文件摘要，返回小写十六进制；算法不支持时返回 null。
     * 流式读取（64KB 缓冲），不会把整个文件载入内存。
     */
    fun digestHex(file: File, algorithm: String): String? {
        val jca = DIGEST_ALGORITHMS[algorithm.lowercase()] ?: return null
        if (!file.isFile) return null
        val digest = java.security.MessageDigest.getInstance(jca)
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** 是否受支持的摘要算法名 */
    fun supportsDigest(algorithm: String): Boolean = DIGEST_ALGORITHMS.containsKey(algorithm.lowercase())

    /** 摘要算法名列表（用于错误提示） */
    fun digestAlgorithms(): List<String> = DIGEST_ALGORITHMS.keys.toList()

    private val BLOCKED_DOWNLOAD_HOSTS = setOf(
        "localhost",
        "localhost.localdomain",
        "ip6-localhost",
        "ip6-loopback",
        "broadcasthost",
        "metadata.google.internal",
        "metadata.goog"
    )
    private val OBFUSCATED_NUMERIC_IP_RE = Regex("""^(0x[0-9a-f]+|0[0-7]+|\d+)$""", RegexOption.IGNORE_CASE)

    /**
     * 校验来自 AI / MCP 的插件下载直链：
     * 1. 强制使用 `https://`，拒绝明文 `http://` 与其他协议；
     * 2. 禁止 URL 中携带 `userinfo`（如 `user:pass@host`）；
     * 3. 阻断回环、RFC1918 私网、链路本地、CGNAT、云元数据、IPv6 ULA/mapped 与变形数字 IP，防止 SSRF。
     */
    fun validatePublicHttpsDownloadUrl(
        rawUrl: String,
        resolveHost: (String) -> Array<java.net.InetAddress>? = { host ->
            runCatching { java.net.InetAddress.getAllByName(host) }.getOrNull()
        }
    ): Result<String> {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("URL must not be empty."))
        }
        val uri = runCatching { java.net.URI(trimmed) }.getOrElse {
            return Result.failure(IllegalArgumentException("Invalid URL: $trimmed"))
        }
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            return Result.failure(
                IllegalArgumentException("Only public https:// URLs are allowed for plugin downloads (plain http:// is blocked).")
            )
        }
        if (!uri.rawUserInfo.isNullOrEmpty()) {
            return Result.failure(IllegalArgumentException("Credentials in plugin download URL are not allowed."))
        }
        val rawHost = uri.host?.trim().orEmpty()
        if (rawHost.isEmpty()) {
            return Result.failure(IllegalArgumentException("Plugin download URL is missing a valid hostname."))
        }
        val cleanHost = rawHost.removePrefix("[").removeSuffix("]").trimEnd('.').lowercase(java.util.Locale.ROOT)
        if (isBlockedDownloadHost(cleanHost) || isObfuscatedNumericIp(cleanHost) || isBlockedLiteralIp(cleanHost)) {
            return Result.failure(
                IllegalArgumentException("Blocked plugin download host '$cleanHost': local, private, or reserved addresses are not allowed.")
            )
        }
        val resolved = resolveHost(cleanHost)
        if (resolved != null && resolved.isNotEmpty()) {
            for (addr in resolved) {
                if (isPrivateOrReservedInetAddress(addr)) {
                    return Result.failure(
                        IllegalArgumentException(
                            "Blocked plugin download host '$cleanHost': resolves to private or reserved address (${addr.hostAddress})."
                        )
                    )
                }
            }
        }
        return Result.success(trimmed)
    }

    private fun isBlockedDownloadHost(host: String): Boolean {
        if (host in BLOCKED_DOWNLOAD_HOSTS) return true
        return host.endsWith(".localhost") ||
            host.endsWith(".local") ||
            host.endsWith(".internal") ||
            host.endsWith(".localdomain") ||
            host.endsWith(".home.arpa")
    }

    private fun isObfuscatedNumericIp(host: String): Boolean {
        if (OBFUSCATED_NUMERIC_IP_RE.matches(host)) return true
        val parts = host.split('.')
        if (parts.size == 4 && parts.all { p -> p.startsWith("0x", true) || (p.length > 1 && p.startsWith("0")) }) {
            return true
        }
        return false
    }

    private fun isBlockedLiteralIp(host: String): Boolean {
        val clean = host.substringBefore('%')
        if (clean.contains(':')) {
            if (clean == "::" || clean == "::1" || clean.startsWith("fe80:") ||
                clean.startsWith("fc") || clean.startsWith("fd") || clean.startsWith("ff")
            ) {
                return true
            }
            if (clean.startsWith("::ffff:")) {
                return isBlockedLiteralIp(clean.removePrefix("::ffff:"))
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

    internal fun isPrivateOrReservedInetAddress(addr: java.net.InetAddress): Boolean {
        if (addr.isAnyLocalAddress ||
            addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress ||
            addr.isMulticastAddress
        ) {
            return true
        }
        val b = addr.address
        return when (b.size) {
            4 -> isBlockedIpv4Bytes(b)
            16 -> isBlockedIpv6Bytes(b)
            else -> true
        }
    }

    private fun isBlockedIpv4Bytes(b: ByteArray): Boolean {
        if (b.size != 4) return true
        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        val b2 = b[2].toInt() and 0xFF
        return when {
            b0 == 0 -> true
            b0 == 10 -> true
            b0 == 100 && b1 in 64..127 -> true
            b0 == 127 -> true
            b0 == 169 && b1 == 254 -> true
            b0 == 172 && b1 in 16..31 -> true
            b0 == 192 && b1 == 0 && b2 == 0 -> true
            b0 == 192 && b1 == 0 && b2 == 2 -> true
            b0 == 192 && b1 == 168 -> true
            b0 == 198 && (b1 == 18 || b1 == 19) -> true
            b0 == 198 && b1 == 51 && b2 == 100 -> true
            b0 == 203 && b1 == 0 && b2 == 113 -> true
            b0 >= 224 -> true
            else -> false
        }
    }

    private fun isBlockedIpv6Bytes(b: ByteArray): Boolean {
        if (b.size != 16) return true
        if (b.all { it.toInt() == 0 }) return true
        if ((0 until 15).all { b[it].toInt() == 0 } && b[15].toInt() == 1) return true
        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        if ((b0 and 0xFE) == 0xFC) return true
        if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return true
        if (b0 == 0xFF) return true
        val prefix10Zero = (0 until 10).all { b[it].toInt() == 0 }
        val isMapped = prefix10Zero && (b[10].toInt() and 0xFF) == 0xFF && (b[11].toInt() and 0xFF) == 0xFF
        val isCompatible = prefix10Zero && b[10].toInt() == 0 && b[11].toInt() == 0
        if (isMapped || isCompatible) {
            return isBlockedIpv4Bytes(byteArrayOf(b[12], b[13], b[14], b[15]))
        }
        return false
    }
}
