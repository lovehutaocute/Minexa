package com.mineserve.mobile.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.mineserve.ai.api.AiAttachment
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Base64
import java.util.Locale
import java.util.UUID

/**
 * AI 对话附件管理器：
 * - 支持用户通过系统 SAF 选择图片、日志、配置文件、脚本或普通文件；
 * - 统一落盘到应用私有目录 `filesDir/ai-agent/attachments/`，避免外部 URI 权限失效；
 * - 文本/配置/日志文件自动提取 UTF-8 预览（单文件上限 48 KB）；
 * - 图片仅在视觉开关开启时按需解码缩放到安全分辨率并转 Base64，避免 OOM 与 Token 爆炸。
 */
class AiAttachmentManager(private val context: Context) {

    private val attachmentsDir: File
        get() = File(context.filesDir, "ai-agent/attachments").apply { mkdirs() }

    fun importFromUri(uri: Uri): Result<AiAttachment> = runCatching {
        val resolver = context.contentResolver
        var displayName = "attachment"
        var declaredSize = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nameIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0) c.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                val sizeIdx = c.getColumnIndex(OpenableColumns.SIZE)
                if (sizeIdx >= 0 && !c.isNull(sizeIdx)) declaredSize = c.getLong(sizeIdx)
            }
        }
        if (declaredSize > MAX_FILE_BYTES) {
            error("文件超过单文件大小上限（最大 ${MAX_FILE_BYTES / (1024 * 1024)} MB）")
        }

        val rawMime = resolver.getType(uri).orEmpty().ifBlank { guessMimeFromName(displayName) }
        val id = "att-${UUID.randomUUID().toString().take(8)}"
        val safeName = displayName.replace(Regex("[^A-Za-z0-9._\\-\\u4e00-\\u9fa5]"), "_").take(80).ifBlank { "file" }
        val target = File(attachmentsDir, "${id}_$safeName")

        var copiedBytes = 0L
        resolver.openInputStream(uri)?.use { input ->
            target.outputStream().use { out ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    copiedBytes += n
                    if (copiedBytes > MAX_FILE_BYTES) {
                        target.delete()
                        error("文件超过单文件大小上限（最大 ${MAX_FILE_BYTES / (1024 * 1024)} MB）")
                    }
                    out.write(buf, 0, n)
                }
            }
        } ?: error("无法读取所选文件")

        val isImage = rawMime.lowercase(Locale.ROOT).startsWith("image/") ||
            displayName.lowercase(Locale.ROOT).let { n ->
                n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".webp") || n.endsWith(".gif")
            }

        var textPreview = ""
        var truncated = false
        if (!isImage && looksLikeTextFile(displayName, rawMime, target)) {
            val previewBytes = target.inputStream().use { input ->
                val maxRead = MAX_TEXT_PREVIEW_BYTES + 1
                val buf = ByteArray(maxRead)
                var total = 0
                while (total < maxRead) {
                    val n = input.read(buf, total, maxRead - total)
                    if (n <= 0) break
                    total += n
                }
                if (total > MAX_TEXT_PREVIEW_BYTES) {
                    truncated = true
                    buf.copyOf(MAX_TEXT_PREVIEW_BYTES)
                } else {
                    buf.copyOf(total)
                }
            }
            textPreview = String(previewBytes, Charsets.UTF_8)
        }

        AiAttachment(
            id = id,
            displayName = displayName,
            mimeType = rawMime,
            sizeBytes = copiedBytes,
            isImage = isImage,
            localPath = target.absolutePath,
            textPreview = textPreview,
            truncated = truncated
        )
    }

    /**
     * 按需解码缩放用户主动上传的图片并转为 `(mimeType, base64)`。
     * 采用 `inJustDecodeBounds` + `inSampleSize` 两阶段解码防止大图 OOM。
     */
    fun encodeImageBase64(localPath: String, maxDimensionPx: Int = 1536): Pair<String, String>? {
        val file = File(localPath)
        if (!file.isFile || !file.canonicalPath.startsWith(attachmentsDir.canonicalPath)) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW <= 0 || srcH <= 0) return@runCatching null

            var sampleSize = 1
            val targetMax = maxDimensionPx.coerceIn(512, 2048)
            while (srcW / sampleSize > targetMax * 2 || srcH / sampleSize > targetMax * 2) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return@runCatching null
            val scaled = try {
                val maxSide = maxOf(decoded.width, decoded.height)
                if (maxSide > targetMax) {
                    val ratio = targetMax.toFloat() / maxSide.toFloat()
                    val w = (decoded.width * ratio).toInt().coerceAtLeast(1)
                    val h = (decoded.height * ratio).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(decoded, w, h, true).also {
                        if (it !== decoded) decoded.recycle()
                    }
                } else {
                    decoded
                }
            } catch (t: Throwable) {
                decoded.recycle()
                throw t
            }
            val bytes = try {
                val baos = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 85, baos)
                baos.toByteArray()
            } finally {
                scaled.recycle()
            }
            "image/jpeg" to Base64.getEncoder().encodeToString(bytes)
        }.getOrNull()
    }

    fun deleteAttachmentFile(att: AiAttachment) {
        if (att.localPath.isBlank()) return
        runCatching {
            val f = File(att.localPath)
            if (f.isFile && f.canonicalPath.startsWith(attachmentsDir.canonicalPath)) {
                f.delete()
            }
        }
    }

    private fun looksLikeTextFile(name: String, mime: String, file: File): Boolean {
        val lowerMime = mime.lowercase(Locale.ROOT)
        if (lowerMime.startsWith("text/") || lowerMime.contains("json") || lowerMime.contains("xml") ||
            lowerMime.contains("yaml") || lowerMime.contains("javascript") || lowerMime.contains("sh")
        ) {
            return true
        }
        val lowerName = name.lowercase(Locale.ROOT)
        val textExts = listOf(
            ".txt", ".log", ".md", ".properties", ".yml", ".yaml", ".json", ".toml",
            ".cfg", ".conf", ".ini", ".xml", ".csv", ".sh", ".bat", ".kt", ".java",
            ".py", ".js", ".ts", ".mcmeta", ".mcfunction", ".crash"
        )
        if (textExts.any { lowerName.endsWith(it) }) return true

        // 轻量二进制探针：检查前 1 KB 是否包含 NUL 字节
        return runCatching {
            val probe = ByteArray(1024)
            val n = file.inputStream().use { it.read(probe) }
            if (n <= 0) return@runCatching true
            for (i in 0 until n) {
                if (probe[i] == 0.toByte()) return@runCatching false
            }
            true
        }.getOrDefault(false)
    }

    private fun guessMimeFromName(name: String): String {
        val lower = name.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".gif") -> "image/gif"
            lower.endsWith(".json") -> "application/json"
            lower.endsWith(".yml") || lower.endsWith(".yaml") -> "text/yaml"
            lower.endsWith(".log") || lower.endsWith(".txt") || lower.endsWith(".properties") ||
                lower.endsWith(".md") || lower.endsWith(".cfg") || lower.endsWith(".toml") -> "text/plain"
            else -> "application/octet-stream"
        }
    }

    companion object {
        private const val MAX_FILE_BYTES = 15L * 1024L * 1024L
        private const val MAX_TEXT_PREVIEW_BYTES = 48 * 1024
    }
}
