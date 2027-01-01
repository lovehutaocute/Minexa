package com.mineserve.mobile.data.skin

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 轻量主题包（`.mctheme` v2）的常量与纯字符串校验。
 */
object SkinPack {
    /** 单个条目上限（解压后，兼容动态 MP4/WebM 壁纸）。 */
    const val MAX_FILE_BYTES = 64L * 1024 * 1024

    /** 解压总量上限（兼容完整双套静态图 + 贴纸 + 底栏图标 + 动态壁纸）。 */
    const val MAX_TOTAL_BYTES = 96L * 1024 * 1024

    /** 条目数上限（配置 + 预览图 + 浅深背景/Hero 图 + 贴纸 + 底栏图标 + 动态媒体）。 */
    const val MAX_ENTRIES = 48

    /** 图片单边像素上限。 */
    const val MAX_IMAGE_EDGE = 4096

    const val MAX_ID_LEN = 64

    /** 当前唯一支持的轻量主题包格式版本（不兼容旧版 v1 贴图/112键格式）。 */
    const val SCHEMA_VERSION = 2

    /** 允许出现在包里的扩展名。任何 `.so` / `.dex` / `.jar` 都会被拒。 */
    private val ALLOWED_EXT = setOf("json", "txt", "webp", "png", "jpg", "jpeg", "gif", "mp4", "webm")

    /** 属于视频流（不可用 BitmapFactory 解码）的扩展名。 */
    val VIDEO_EXT = setOf("mp4", "webm")

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = false
        explicitNulls = false
        prettyPrint = true
    }

    private val idRe = Regex("^[a-z0-9][a-z0-9._-]{1,63}$")

    fun validId(id: String) = id.length in 2..MAX_ID_LEN && idRe.matches(id)

    /** 返回 null 表示安全；否则返回拒绝原因。 */
    fun unsafeName(name: String): String? = when {
        name.isEmpty() || name.length > 128 -> "条目名长度非法"
        name.contains('\\') -> "条目名包含反斜杠"
        name.startsWith("/") || name.startsWith("~") -> "条目名是绝对路径"
        name.split('/').any { it == ".." || it == "." } -> "条目名包含 .."
        name.any { it < ' ' } -> "条目名包含控制字符"
        else -> null
    }

    /** 扩展名白名单。目录条目（以 `/` 结尾）不需要检查。 */
    fun unsupportedExt(name: String): String? {
        if (name.endsWith("/")) return null
        val ext = name.substringAfterLast('.', "").lowercase()
        return if (ext in ALLOWED_EXT) null else "不允许的文件类型 .$ext"
    }

    fun isVideoFileName(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in VIDEO_EXT

    fun parseManifest(text: String): SkinManifest = json.decodeFromString(text)

    fun parseThemeConfig(text: String): SkinThemeConfig = json.decodeFromString(text)

    fun encodeManifest(manifest: SkinManifest): String = json.encodeToString(manifest)

    fun encodeThemeConfig(config: SkinThemeConfig): String = json.encodeToString(config)

    val textLimits = listOf(
        "name" to 32,
        "author" to 64,
        "description" to 200,
        "version" to 24
    )
}
