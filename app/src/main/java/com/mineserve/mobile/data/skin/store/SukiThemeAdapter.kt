package com.mineserve.mobile.data.skin.store

import android.graphics.BitmapFactory
import com.mineserve.mobile.data.skin.CARD_ALPHA_MAX
import com.mineserve.mobile.data.skin.CARD_ALPHA_MIN
import com.mineserve.mobile.data.skin.ColorOverlayTokens
import com.mineserve.mobile.data.skin.DynamicMediaGeometry
import com.mineserve.mobile.data.skin.ImageEffectsConfig
import com.mineserve.mobile.data.skin.SkinManifest
import com.mineserve.mobile.data.skin.SkinNavSlots
import com.mineserve.mobile.data.skin.SkinPack
import com.mineserve.mobile.data.skin.SkinThemeConfig
import com.mineserve.mobile.data.skin.StickerTransform
import com.mineserve.mobile.data.skin.ThemeAppearanceOverlay
import com.mineserve.mobile.data.skin.ThemeVariantConfig
import com.mineserve.mobile.data.skin.formatRgbHex
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.TreeMap
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.serialization.Serializable

/**
 * SukiSU-Nova 主题包 `theme.json` 完整视觉映射模型（覆盖 v2~v6：自适应双套、静态覆盖层、
 * 模糊/压罩、配色风格、Hero 卡片图与贴纸、底栏自定义图标、动态壁纸与动态 Hero 卡片）。
 */
@Serializable
data class SukiColorTokensData(
    val accent: String? = null,
    val onAccent: String? = null,
    val textPrimary: String? = null,
    val textSecondary: String? = null,
    val textDisabled: String? = null,
    val surface: String? = null,
    val card: String? = null,
    val outline: String? = null,
    val error: String? = null
)

@Serializable
data class SukiAppearanceColorsData(
    val shared: SukiColorTokensData? = null,
    val light: SukiColorTokensData? = null,
    val dark: SukiColorTokensData? = null
)

@Serializable
data class SukiImageEffectsData(
    val sharpen: Float? = null,
    val saturation: Float? = null,
    val contrast: Float? = null,
    val brightness: Float? = null
)

@Serializable
data class SukiAppearanceImageData(
    val background: SukiImageEffectsData? = null
)

@Serializable
data class SukiAppearanceOverlayData(
    val schema: Int = 1,
    val colors: SukiAppearanceColorsData? = null,
    val image: SukiAppearanceImageData? = null
)

@Serializable
data class SukiStickerTransformData(
    val offsetX: Float = 0.30f,
    val offsetY: Float = -0.28f,
    val rotation: Float = -8f,
    val size: Float = 0.20f,
    val offsetYPct: Float? = null
)

@Serializable
data class SukiDynamicGeometryData(
    val fit: Int = 1,
    val zoom: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f
)

@Serializable
data class SukiDynamicPackageData(
    val hasWallpaper: Boolean? = null,
    val hasHomeCard: Boolean? = null,
    val wallpaperTransform: SukiDynamicGeometryData? = null,
    val homeCardTransform: SukiDynamicGeometryData? = null
)

@Serializable
data class SukiThemeVariantData(
    val themeMode: Int? = null,
    val keyColor: Int? = null,
    val colorStyle: String? = null,
    val cardBackgroundAlphaPercent: Int? = null,
    val customBackgroundBlurPercent: Int? = null,
    val customBackgroundScrimPercent: Int? = null,
    val enableBlur: Boolean? = null,
    val enableFloatingBottomBarBlur: Boolean? = null,
    val hasBackground: Boolean? = null,
    val hasCardBackground: Boolean? = null,
    val homeCardStickerTransforms: List<SukiStickerTransformData>? = null
)

@Serializable
data class SukiThemePackageData(
    val version: Int = 2,
    val themeMode: Int? = null,
    val keyColor: Int? = null,
    val colorStyle: String? = null,
    val cardBackgroundAlphaPercent: Int? = null,
    val customBackgroundBlurPercent: Int? = null,
    val customBackgroundScrimPercent: Int? = null,
    val enableBlur: Boolean? = null,
    val enableFloatingBottomBarBlur: Boolean? = null,
    val hasBackground: Boolean? = null,
    val hasCardBackground: Boolean? = null,
    val homeCardStickerTransforms: List<SukiStickerTransformData>? = null,
    val bottomBarIcons: List<String>? = null,
    val appearance: SukiAppearanceOverlayData? = null,
    val dynamic: SukiDynamicPackageData? = null,
    val adaptive: Boolean? = null,
    val light: SukiThemeVariantData? = null,
    val dark: SukiThemeVariantData? = null
)

/**
 * 可选的商店元数据覆盖：从主题商店下载安装时带入名称/作者/ID/版本号，
 * 避免本地无元数据导入时全部显示通用名。
 */
data class SukiThemeImportMeta(
    val id: String? = null,
    val name: String? = null,
    val version: String? = null,
    val author: String? = null,
    val description: String? = null
)

/**
 * 将 SukiSU-Nova 加密主题包（`SKTH` + AES-GCM + ZIP）完整转换为 Mineoxa 标准 Schema v2 `.mctheme`。
 */
object SukiThemeAdapter {

    private const val MAX_JSON_BYTES = 128L * 1024
    private const val MAX_IMAGE_BYTES = 24L * 1024 * 1024
    private const val MAX_DYNAMIC_BYTES = 64L * 1024 * 1024

    private const val STICKER_PREFIX = "card_sticker_"
    private const val STICKER_LIGHT_PREFIX = "card_sticker_light_"
    private const val STICKER_DARK_PREFIX = "card_sticker_dark_"
    private const val BOTTOM_BAR_ICON_PREFIX = "bottom_bar_icon_"

    /** 判断文件头是否为 SukiSU-Nova 加密主题包（`SKTH`）。 */
    fun isSukiPackage(file: File): Boolean {
        if (!file.isFile || file.length() < SukiThemePackageCrypto.HEADER_SIZE) return false
        val header = ByteArray(SukiThemePackageCrypto.HEADER_SIZE)
        val n = runCatching { file.inputStream().use { it.read(header) } }.getOrDefault(0)
        return n == header.size && SukiThemePackageCrypto.hasValidHeader(header)
    }

    /**
     * 解密 SukiSU-Nova 主题包并打包为标准 Mineoxa v2 `.mctheme` 临时文件，
     * 后续可原样交给 `SkinInstaller` 做统一安全校验与原子落盘。
     */
    fun convertToMcThemeV2(
        sukiFile: File,
        outMcTheme: File,
        meta: SukiThemeImportMeta? = null
    ) {
        var parsedData: SukiThemePackageData? = null
        var bgBytes: ByteArray? = null
        var bgLightBytes: ByteArray? = null
        var bgDarkBytes: ByteArray? = null
        var cardBgBytes: ByteArray? = null
        var cardBgLightBytes: ByteArray? = null
        var cardBgDarkBytes: ByteArray? = null
        val stickers = TreeMap<Int, ByteArray>()
        val stickersLight = TreeMap<Int, ByteArray>()
        val stickersDark = TreeMap<Int, ByteArray>()
        val rawBottomIcons = LinkedHashMap<String, ByteArray>()
        var dynamicWallpaperBytes: ByteArray? = null
        var dynamicHeroBytes: ByteArray? = null

        sukiFile.inputStream().buffered().use { raw ->
            SukiThemePackageCrypto.decryptingStream(raw).use { plain ->
                ZipInputStream(plain.buffered()).use { zis ->
                    while (true) {
                        val entry = zis.nextEntry ?: break
                        if (entry.isDirectory) {
                            zis.closeEntry()
                            continue
                        }
                        val name = entry.name
                        when {
                            name == "theme.json" -> {
                                val text = readBounded(zis, MAX_JSON_BYTES).toString(Charsets.UTF_8)
                                parsedData = SkinPack.json.decodeFromString(
                                    SukiThemePackageData.serializer(),
                                    text
                                )
                            }
                            name == "background" -> bgBytes = readBounded(zis, MAX_IMAGE_BYTES)
                            name == "background_light" -> bgLightBytes = readBounded(zis, MAX_IMAGE_BYTES)
                            name == "background_dark" -> bgDarkBytes = readBounded(zis, MAX_IMAGE_BYTES)
                            name == "card_background" -> cardBgBytes = readBounded(zis, MAX_IMAGE_BYTES)
                            name == "card_background_light" -> cardBgLightBytes = readBounded(zis, MAX_IMAGE_BYTES)
                            name == "card_background_dark" -> cardBgDarkBytes = readBounded(zis, MAX_IMAGE_BYTES)
                            name == "dynamic_wallpaper" -> dynamicWallpaperBytes = readBounded(zis, MAX_DYNAMIC_BYTES)
                            name == "dynamic_home_card" -> dynamicHeroBytes = readBounded(zis, MAX_DYNAMIC_BYTES)
                            name.startsWith(STICKER_LIGHT_PREFIX) -> {
                                name.removePrefix(STICKER_LIGHT_PREFIX).toIntOrNull()?.let { idx ->
                                    stickersLight[idx] = readBounded(zis, MAX_IMAGE_BYTES)
                                }
                            }
                            name.startsWith(STICKER_DARK_PREFIX) -> {
                                name.removePrefix(STICKER_DARK_PREFIX).toIntOrNull()?.let { idx ->
                                    stickersDark[idx] = readBounded(zis, MAX_IMAGE_BYTES)
                                }
                            }
                            name.startsWith(STICKER_PREFIX) -> {
                                name.removePrefix(STICKER_PREFIX).toIntOrNull()?.let { idx ->
                                    stickers[idx] = readBounded(zis, MAX_IMAGE_BYTES)
                                }
                            }
                            name.startsWith(BOTTOM_BAR_ICON_PREFIX) -> {
                                val slot = name.removePrefix(BOTTOM_BAR_ICON_PREFIX).trim().lowercase()
                                if (slot.isNotEmpty()) {
                                    rawBottomIcons[slot] = readBounded(zis, MAX_IMAGE_BYTES)
                                }
                            }
                        }
                        zis.closeEntry()
                    }
                }
            }
        }

        val data = parsedData ?: throw IllegalStateException("SukiSU 主题包缺少 theme.json")
        val themeConfig = buildThemeConfig(data)

        val entriesToWrite = LinkedHashMap<String, ByteArray>()

        fun registerImage(baseName: String, bytes: ByteArray?): String? {
            if (bytes == null || bytes.isEmpty()) return null
            val fileName = "$baseName.${detectImageExt(bytes)}"
            entriesToWrite[fileName] = bytes
            return fileName
        }

        fun registerDynamic(baseName: String, bytes: ByteArray?): String? {
            if (bytes == null || bytes.isEmpty()) return null
            val fileName = "$baseName.${detectDynamicMediaExt(bytes)}"
            entriesToWrite[fileName] = bytes
            return fileName
        }

        val bgName = registerImage("background", bgBytes)
        val bgLightName = registerImage("background_light", bgLightBytes)
        val bgDarkName = registerImage("background_dark", bgDarkBytes)
        val cardBgName = registerImage("card_background", cardBgBytes)
        val cardBgLightName = registerImage("card_background_light", cardBgLightBytes)
        val cardBgDarkName = registerImage("card_background_dark", cardBgDarkBytes)

        val stickerPaths = stickers.entries.mapIndexedNotNull { i, (_, bytes) ->
            registerImage("stickers/card_sticker_$i", bytes)
        }
        val stickerLightPaths = stickersLight.entries.mapIndexedNotNull { i, (_, bytes) ->
            registerImage("stickers/card_sticker_light_$i", bytes)
        }
        val stickerDarkPaths = stickersDark.entries.mapIndexedNotNull { i, (_, bytes) ->
            registerImage("stickers/card_sticker_dark_$i", bytes)
        }

        // 将 SukiSU 的底栏图标（常见 4 个槽位：home / superuser / module / settings）
        // 按语义优先 + 循环复用填满 Mineoxa 6 个底部 Tab，避免部分自定义、部分默认造成的割裂感。
        val mappedBottomBarIcons = mapBottomBarIconsToMinexa(rawBottomIcons) { key, bytes ->
            registerImage("nav/icon_$key", bytes)
        }

        val dynamicWallpaperName = registerDynamic("dynamic_wallpaper", dynamicWallpaperBytes)
        val dynamicHeroName = registerDynamic("dynamic_hero", dynamicHeroBytes)

        val previewName = bgLightName ?: bgName ?: bgDarkName ?: cardBgLightName ?: cardBgName ?: cardBgDarkName

        val rawName = meta?.name?.trim()?.takeIf { it.isNotBlank() } ?: "SukiSU 主题"
        val safeName = rawName.take(32)
        val safeId = sanitizeId(meta?.id ?: rawName)
        val manifest = SkinManifest(
            schemaVersion = SkinPack.SCHEMA_VERSION,
            id = safeId,
            name = safeName,
            version = (meta?.version?.trim()?.ifBlank { null } ?: "v${data.version}").take(24),
            author = (meta?.author?.trim()?.ifBlank { null } ?: "SukiSU Community").take(64),
            description = (meta?.description?.trim()?.ifBlank { null } ?: "导入自 SukiSU-Nova 主题").take(200),
            supportsDark = true,
            preview = previewName,
            theme = "theme.json",
            background = bgName,
            backgroundLight = bgLightName,
            backgroundDark = bgDarkName,
            cardBackground = cardBgName,
            cardBackgroundLight = cardBgLightName,
            cardBackgroundDark = cardBgDarkName,
            cardStickers = stickerPaths,
            cardStickersLight = stickerLightPaths,
            cardStickersDark = stickerDarkPaths,
            bottomBarIcons = mappedBottomBarIcons,
            dynamicWallpaper = dynamicWallpaperName,
            dynamicHeroCard = dynamicHeroName
        )

        ZipOutputStream(outMcTheme.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(SkinPack.encodeManifest(manifest).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            zip.putNextEntry(ZipEntry("theme.json"))
            zip.write(SkinPack.encodeThemeConfig(themeConfig).toByteArray(Charsets.UTF_8))
            zip.closeEntry()

            entriesToWrite.forEach { (entryName, bytes) ->
                zip.putNextEntry(ZipEntry(entryName))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
    }

    /**
     * 将 SukiSU 底栏图标映射到 Mineoxa 6 个标准 Tab：
     * 1. 先按语义对齐（home→dashboard、module→download、superuser→server、settings→settings、template→more）；
     * 2. 对未命中的剩余 Tab，从已提取图标池中按顺序循环复用，确保 6 个 Tab 视觉风格统一；
     * 3. 同一份原始图标字节只写一次文件，manifest 中多个槽位复用同一相对路径，不重复占空间。
     */
    internal fun mapBottomBarIconsToMinexa(
        rawIcons: Map<String, ByteArray>,
        register: (key: String, bytes: ByteArray) -> String?
    ): Map<String, String> {
        if (rawIcons.isEmpty()) return emptyMap()
        val registeredBySourceSlot = LinkedHashMap<String, String>()
        rawIcons.forEach { (sourceSlot, bytes) ->
            val safeKey = sourceSlot.replace(Regex("[^a-z0-9_-]"), "_").ifBlank { "slot" }
            register(safeKey, bytes)?.let { path ->
                registeredBySourceSlot[sourceSlot] = path
            }
        }
        if (registeredBySourceSlot.isEmpty()) return emptyMap()

        val semanticMap = mapOf(
            SkinNavSlots.DASHBOARD to listOf("home", "dashboard"),
            SkinNavSlots.DOWNLOAD to listOf("module", "modules", "download"),
            SkinNavSlots.SERVER to listOf("superuser", "root", "server"),
            SkinNavSlots.TERMINAL to listOf("terminal", "log", "logs", "template"),
            SkinNavSlots.SETTINGS to listOf("settings", "setting"),
            SkinNavSlots.MORE to listOf("template", "more", "about")
        )

        val pool = registeredBySourceSlot.values.toList()
        var cycleIdx = 0
        val result = LinkedHashMap<String, String>()
        for (minexaSlot in SkinNavSlots.ORDERED_ALL) {
            val direct = semanticMap[minexaSlot]
                ?.firstNotNullOfOrNull { candidate -> registeredBySourceSlot[candidate] }
            result[minexaSlot] = direct ?: pool[cycleIdx++ % pool.size]
        }
        return result
    }

    internal fun buildThemeConfig(data: SukiThemePackageData): SkinThemeConfig {
        val baseVariant = ThemeVariantConfig(
            primaryColor = data.keyColor?.takeIf { it != 0 }?.let(::formatRgbHex),
            cardAlpha = data.cardBackgroundAlphaPercent?.toCardAlpha(),
            glassEnabled = data.enableBlur,
            themeMode = data.themeMode?.toMineoxaThemeMode(),
            colorStyle = data.colorStyle?.trim()?.takeIf { it.isNotBlank() },
            backgroundBlurPercent = data.customBackgroundBlurPercent?.coerceIn(0, 100),
            backgroundScrimPercent = data.customBackgroundScrimPercent?.coerceIn(0, 100),
            floatingBottomBarBlur = data.enableFloatingBottomBarBlur,
            cardStickerTransforms = data.homeCardStickerTransforms.orEmpty().map { it.toStickerTransform() }
        )
        val lightVariant = if (data.adaptive == true) data.light?.toVariantConfig() else null
        val darkVariant = if (data.adaptive == true) data.dark?.toVariantConfig() else null
        return SkinThemeConfig(
            schemaVersion = SkinPack.SCHEMA_VERSION,
            default = baseVariant,
            light = lightVariant,
            dark = darkVariant,
            appearanceOverlay = data.appearance?.toThemeAppearanceOverlay(),
            dynamicWallpaperGeometry = data.dynamic?.wallpaperTransform?.toDynamicGeometry(),
            dynamicHeroCardGeometry = data.dynamic?.homeCardTransform?.toDynamicGeometry()
        )
    }

    private fun SukiThemeVariantData.toVariantConfig(): ThemeVariantConfig = ThemeVariantConfig(
        primaryColor = keyColor?.takeIf { it != 0 }?.let(::formatRgbHex),
        cardAlpha = cardBackgroundAlphaPercent?.toCardAlpha(),
        glassEnabled = enableBlur,
        themeMode = themeMode?.toMineoxaThemeMode(),
        colorStyle = colorStyle?.trim()?.takeIf { it.isNotBlank() },
        backgroundBlurPercent = customBackgroundBlurPercent?.coerceIn(0, 100),
        backgroundScrimPercent = customBackgroundScrimPercent?.coerceIn(0, 100),
        floatingBottomBarBlur = enableFloatingBottomBarBlur,
        cardStickerTransforms = homeCardStickerTransforms.orEmpty().map { it.toStickerTransform() }
    )

    private fun SukiStickerTransformData.toStickerTransform(): StickerTransform = StickerTransform(
        offsetX = offsetX,
        offsetY = offsetY,
        rotation = rotation,
        size = size,
        offsetYPct = offsetYPct
    ).coerced()

    private fun SukiDynamicGeometryData.toDynamicGeometry(): DynamicMediaGeometry = DynamicMediaGeometry(
        fit = fit,
        zoom = zoom,
        offsetX = offsetX,
        offsetY = offsetY
    ).sanitized()

    private fun SukiAppearanceOverlayData.toThemeAppearanceOverlay(): ThemeAppearanceOverlay? {
        val shared = colors?.shared?.toOverlayTokens()?.takeUnless { it.isEmpty() }
        val light = colors?.light?.toOverlayTokens()?.takeUnless { it.isEmpty() }
        val dark = colors?.dark?.toOverlayTokens()?.takeUnless { it.isEmpty() }
        val effects = image?.background?.let {
            ImageEffectsConfig(
                sharpen = it.sharpen?.coerceIn(0f, 100f),
                saturation = it.saturation?.coerceIn(20f, 200f),
                contrast = it.contrast?.coerceIn(20f, 200f),
                brightness = it.brightness?.coerceIn(-100f, 100f)
            )
        }
        if (shared == null && light == null && dark == null && effects == null) return null
        return ThemeAppearanceOverlay(
            shared = shared,
            light = light,
            dark = dark,
            backgroundEffects = effects
        )
    }

    private fun SukiColorTokensData.toOverlayTokens(): ColorOverlayTokens = ColorOverlayTokens(
        accent = accent?.trim()?.takeIf { it.isNotBlank() },
        onAccent = onAccent?.trim()?.takeIf { it.isNotBlank() },
        textPrimary = textPrimary?.trim()?.takeIf { it.isNotBlank() },
        textSecondary = textSecondary?.trim()?.takeIf { it.isNotBlank() },
        textDisabled = textDisabled?.trim()?.takeIf { it.isNotBlank() },
        surface = surface?.trim()?.takeIf { it.isNotBlank() },
        card = card?.trim()?.takeIf { it.isNotBlank() },
        outline = outline?.trim()?.takeIf { it.isNotBlank() },
        error = error?.trim()?.takeIf { it.isNotBlank() }
    )

    /**
     * SukiSU-Nova `themeMode`：0=跟随系统，1=浅色，2=深色，3=跟随系统(Monet)，4=浅色(Monet)，5=深色(Monet)。
     */
    private fun Int.toMineoxaThemeMode(): Int = when (this) {
        1, 4 -> 1
        2, 5 -> 2
        else -> 0
    }

    private fun Int.toCardAlpha(): Float =
        (this / 100f).coerceIn(CARD_ALPHA_MIN, CARD_ALPHA_MAX)

    private fun detectImageExt(bytes: ByteArray): String {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        return when (opts.outMimeType?.lowercase()) {
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> "jpg"
        }
    }

    internal fun detectDynamicMediaExt(bytes: ByteArray): String {
        if (bytes.size >= 6) {
            // GIF87a / GIF89a
            if (bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte()) {
                return "gif"
            }
            // RIFF....WEBP
            if (bytes.size >= 12 &&
                bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
                bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
                bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
            ) {
                return "webp"
            }
            // WebM / EBML: 1A 45 DF A3
            if (bytes[0] == 0x1A.toByte() && bytes[1] == 0x45.toByte() &&
                bytes[2] == 0xDF.toByte() && bytes[3] == 0xA3.toByte()
            ) {
                return "webm"
            }
            // ISO BMFF / MP4: ....ftyp
            if (bytes.size >= 8 &&
                bytes[4] == 'f'.code.toByte() && bytes[5] == 't'.code.toByte() &&
                bytes[6] == 'y'.code.toByte() && bytes[7] == 'p'.code.toByte()
            ) {
                return "mp4"
            }
        }
        return "mp4"
    }

    internal fun sanitizeId(raw: String): String {
        val normalized = raw.lowercase()
            .replace(Regex("[^a-z0-9._-]+"), "-")
            .trim('-', '.', '_')
        val candidate = if (normalized.length >= 2 && normalized.first().isLetterOrDigit()) {
            "suki-$normalized"
        } else {
            "suki-${raw.hashCode().toUInt().toString(16)}"
        }
        return candidate.take(SkinPack.MAX_ID_LEN)
    }

    private fun readBounded(input: InputStream, maxBytes: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(32 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) throw IllegalStateException("SukiSU 主题包内单文件超出体积限制")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
