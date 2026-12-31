package com.mineserve.mobile.server

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.nio.charset.Charset
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json

/**
 * 服务器目录沙箱内的安全文本读写与预览工具：
 * - 支持常见 MC 配置文件（含 toml/cfg/conf/ini/mcmeta/mcfunction 等）读写（<= 1 MiB 原子保存）；
 * - 支持 `.log.gz` / 文本 `.gz` 历史日志流式尾部只读预览（恒定内存占用，防 OOM 与 zip bomb）；
 * - 支持超过 1 MiB 的大文本/大日志自动降级为 512 KiB 尾部只读预览，避免硬报错打不开。
 */
object SafeTextFile {
    const val MAX_BYTES = 1024 * 1024L
    const val TAIL_PREVIEW_BYTES = 512 * 1024
    const val MAX_GZIP_SCAN_BYTES = 64L * 1024 * 1024

    private val editableExtensions = setOf(
        "properties", "yml", "yaml", "json", "txt", "log",
        "toml", "cfg", "conf", "ini", "mcmeta", "mcfunction",
        "md", "csv", "sh"
    )

    private val prettyJson = Json { prettyPrint = true }

    data class Content(
        val file: File,
        val text: String,
        val readOnly: Boolean = false,
        val truncated: Boolean = false,
        val isCompressed: Boolean = false,
        val originalBytes: Long = file.length()
    )

    data class TailReadResult(
        val text: String,
        val truncated: Boolean,
        val totalScannedBytes: Long,
        val scanLimitHit: Boolean = false
    )

    /** 判断文件是否为受支持的文本 `.gz` 日志/配置文件（排除 `.tar.gz` 归档）。 */
    fun isGzipTextFile(file: File): Boolean {
        val lower = file.name.lowercase()
        if (!lower.endsWith(".gz")) return false
        if (lower.endsWith(".tar.gz")) return false
        return true
    }

    /** 是否可在内置文本编辑器/预览器中打开（可编辑文本或只读 `.gz` 日志）。 */
    fun isSupported(file: File): Boolean =
        file.extension.lowercase() in editableExtensions || isGzipTextFile(file)

    fun read(root: File, candidate: File): Content {
        val file = checkedFile(root, candidate)
        if (isGzipTextFile(file)) {
            val tail = readGzipTailRaw(file, TAIL_PREVIEW_BYTES)
            return Content(
                file = file,
                text = tail.text,
                readOnly = true,
                truncated = tail.truncated,
                isCompressed = true,
                originalBytes = file.length()
            )
        }
        if (file.length() > MAX_BYTES) {
            val tail = readLargePlainTailRaw(file, TAIL_PREVIEW_BYTES)
            return Content(
                file = file,
                text = tail.text,
                readOnly = true,
                truncated = true,
                isCompressed = false,
                originalBytes = file.length()
            )
        }
        val bytes = file.readBytes()
        require(!hasNullByte(bytes, minOf(bytes.size, 4096))) { "二进制文件不能在文本编辑器中打开" }
        return Content(
            file = file,
            text = bytes.toString(Charsets.UTF_8),
            readOnly = false,
            truncated = false,
            isCompressed = false,
            originalBytes = file.length()
        )
    }

    fun write(root: File, candidate: File, text: String) {
        val file = checkedFile(root, candidate)
        require(!isGzipTextFile(file)) { "压缩日志文件仅支持只读预览，不能直接覆盖保存" }
        if (file.extension.equals("json", true)) Json.parseToJsonElement(text)
        val bytes = text.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_BYTES) { "保存内容超过 1 MiB 限制" }
        val temp = File(file.parentFile, ".${file.name}.mineserve.tmp")
        try {
            temp.writeBytes(bytes)
            try {
                Files.move(
                    temp.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: Exception) {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    /** 格式化 JSON 文本；语法无效时抛出异常。 */
    fun prettyPrintJson(raw: String): String {
        val element = Json.parseToJsonElement(raw)
        return prettyJson.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), element)
    }

    /**
     * 流式读取 `.gz` 文本文件尾部至多 [maxBytes] 字节（供编辑器与 MCP `read_file` 共用）。
     * 使用环形字节缓冲保持恒定内存占用，并检测二进制 0 字节与解压上限。
     */
    fun readGzipTailRaw(
        file: File,
        maxBytes: Int = TAIL_PREVIEW_BYTES,
        maxScanBytes: Long = MAX_GZIP_SCAN_BYTES
    ): TailReadResult {
        val cap = maxBytes.coerceAtLeast(1024)
        val ring = ByteArray(cap)
        var ringPos = 0
        var totalRead = 0L
        var sniffChecked = false
        var scanLimitHit = false
        val buf = ByteArray(16 * 1024)

        GZIPInputStream(BufferedInputStream(FileInputStream(file), 16 * 1024)).use { gzip ->
            while (true) {
                val n = gzip.read(buf)
                if (n <= 0) break
                if (!sniffChecked) {
                    sniffChecked = true
                    require(!hasNullByte(buf, minOf(n, 4096))) {
                        "压缩文件内为二进制内容，无法在文本预览器中打开"
                    }
                }
                val remainingBudget = maxScanBytes - totalRead
                val take = if (n > remainingBudget) {
                    scanLimitHit = true
                    remainingBudget.toInt().coerceAtLeast(0)
                } else n
                if (take > 0) {
                    var offset = 0
                    var left = take
                    while (left > 0) {
                        val chunk = minOf(left, cap - ringPos)
                        System.arraycopy(buf, offset, ring, ringPos, chunk)
                        ringPos = (ringPos + chunk) % cap
                        offset += chunk
                        left -= chunk
                    }
                    totalRead += take
                }
                if (scanLimitHit) break
            }
        }

        val truncated = totalRead > cap || scanLimitHit
        val ordered = if (totalRead <= cap) {
            ring.copyOf(totalRead.toInt())
        } else {
            val out = ByteArray(cap)
            val firstLen = cap - ringPos
            System.arraycopy(ring, ringPos, out, 0, firstLen)
            System.arraycopy(ring, 0, out, firstLen, ringPos)
            out
        }
        val text = decodeTailUtf8(ordered, alignToNewline = totalRead > cap)
        return TailReadResult(
            text = text,
            truncated = truncated,
            totalScannedBytes = totalRead,
            scanLimitHit = scanLimitHit
        )
    }

    /** 读取超大普通文本文件尾部至多 [maxBytes] 字节（按首个换行符对齐）。 */
    fun readLargePlainTailRaw(file: File, maxBytes: Int = TAIL_PREVIEW_BYTES): TailReadResult {
        val len = file.length()
        val cap = maxBytes.coerceAtLeast(1024)
        RandomAccessFile(file, "r").use { raf ->
            val headLen = minOf(len, 4096L).toInt()
            val headBuf = ByteArray(headLen)
            if (headLen > 0) {
                raf.readFully(headBuf)
                require(!hasNullByte(headBuf, headLen)) { "二进制文件不能在文本编辑器中打开" }
            }
            val startPos = (len - cap).coerceAtLeast(0L)
            val readLen = (len - startPos).toInt()
            val tailBuf = ByteArray(readLen)
            raf.seek(startPos)
            raf.readFully(tailBuf)
            val text = decodeTailUtf8(tailBuf, alignToNewline = startPos > 0L)
            return TailReadResult(
                text = text,
                truncated = startPos > 0L,
                totalScannedBytes = len,
                scanLimitHit = false
            )
        }
    }

    private fun decodeTailUtf8(bytes: ByteArray, alignToNewline: Boolean): String {
        if (bytes.isEmpty()) return ""
        var start = 0
        if (alignToNewline) {
            val nl = bytes.indexOf('\n'.code.toByte())
            if (nl >= 0 && nl + 1 < bytes.size) {
                start = nl + 1
            } else {
                // 跳过截断产生的 UTF-8 续字节（10xxxxxx）
                while (start < bytes.size && (bytes[start].toInt() and 0xC0) == 0x80) {
                    start++
                }
            }
        }
        return String(bytes, start, bytes.size - start, Charset.forName("UTF-8"))
    }

    private fun hasNullByte(bytes: ByteArray, limit: Int): Boolean {
        for (i in 0 until limit) {
            if (bytes[i] == 0.toByte()) return true
        }
        return false
    }

    private fun checkedFile(root: File, candidate: File): File {
        val safeRoot = root.canonicalFile
        val file = candidate.canonicalFile
        require(file.isFile && file.exists()) { "文件不存在或不是普通文件" }
        require(file.path.startsWith(safeRoot.path + File.separator)) { "文件不在服务器目录内" }
        require(!Files.isSymbolicLink(candidate.toPath())) { "不支持编辑符号链接" }
        return file
    }
}
