package com.mineserve.mobile.data.skin

import kotlinx.serialization.Serializable

/**
 * 轻量主题包（`.mctheme` Schema v2）的数据模型。
 *
 * 只描述「包长什么样」，不做校验与 IO —— 校验在 [SkinPack] / [SkinInstaller]，
 * 运行时解析在 [SkinRuntime] + `AppearanceColorEngine`。
 *
 * 设计目标：
 * 1. 告别旧版 112 个必填色值与 21 个组件贴图槽位，一个主色（或可选背景图）即可组成完整主题；
 * 2. 天然支持浅/深双套自适应变体（`default` + 可选 `light` / `dark`），并与 SukiSU-Nova v4/v5/v6
 *    主题能力（Hero 卡片图、贴纸、静态色彩/滤镜覆盖层、模糊/压罩、动态壁纸、底栏自定义图标）完整对齐；
 * 3. `ignoreUnknownKeys = true` 且所有扩展字段均带默认值，保证前向与向后兼容。
 */
@Serializable
data class SkinManifest(
    val schemaVersion: Int = SkinPack.SCHEMA_VERSION,
    val id: String = "",
    val name: String = "",
    val version: String = "1.0",
    val author: String = "",
    val description: String = "",
    val minAppVersionCode: Int = 0,
    val supportsDark: Boolean = true,
    val preview: String? = null,
    val theme: String = "theme.json",
    /** 通用整屏背景图（浅/深模式共用；若指定了分模式背景则优先用分模式背景）。 */
    val background: String? = null,
    /** 浅色模式专用背景图（自适应主题可选）。 */
    val backgroundLight: String? = null,
    /** 深色模式专用背景图（自适应主题可选）。 */
    val backgroundDark: String? = null,
    /** 通用首页 Hero 卡片背景图。 */
    val cardBackground: String? = null,
    /** 浅色模式专用首页 Hero 卡片背景图。 */
    val cardBackgroundLight: String? = null,
    /** 深色模式专用首页 Hero 卡片背景图。 */
    val cardBackgroundDark: String? = null,
    /** 通用首页 Hero 卡片贴纸路径列表（按索引与 `cardStickerTransforms` 对应）。 */
    val cardStickers: List<String> = emptyList(),
    /** 浅色模式专用首页 Hero 卡片贴纸路径列表。 */
    val cardStickersLight: List<String> = emptyList(),
    /** 深色模式专用首页 Hero 卡片贴纸路径列表。 */
    val cardStickersDark: List<String> = emptyList(),
    /**
     * 底部导航栏自定义图标映射：key 为 Mineoxa 槽位名（`dashboard` / `download` / `server` /
     * `terminal` / `settings` / `more`），value 为包内图片相对路径。
     */
    val bottomBarIcons: Map<String, String> = emptyMap(),
    /** 动态整屏壁纸相对路径（MP4 / WebM / GIF / 动态 WebP）。 */
    val dynamicWallpaper: String? = null,
    /** 动态首页 Hero 卡片背景相对路径（MP4 / WebM / GIF / 动态 WebP）。 */
    val dynamicHeroCard: String? = null
) {
    /** 收集所有声明的静态图片相对路径（供安装校验与解包检查）。 */
    fun declaredImagePaths(): Map<String, String> = buildMap {
        background?.takeIf { it.isNotBlank() }?.let { put("background", it) }
        backgroundLight?.takeIf { it.isNotBlank() }?.let { put("backgroundLight", it) }
        backgroundDark?.takeIf { it.isNotBlank() }?.let { put("backgroundDark", it) }
        cardBackground?.takeIf { it.isNotBlank() }?.let { put("cardBackground", it) }
        cardBackgroundLight?.takeIf { it.isNotBlank() }?.let { put("cardBackgroundLight", it) }
        cardBackgroundDark?.takeIf { it.isNotBlank() }?.let { put("cardBackgroundDark", it) }
        preview?.takeIf { it.isNotBlank() }?.let { put("preview", it) }
        cardStickers.forEachIndexed { idx, p ->
            if (p.isNotBlank()) put("cardStickers[$idx]", p)
        }
        cardStickersLight.forEachIndexed { idx, p ->
            if (p.isNotBlank()) put("cardStickersLight[$idx]", p)
        }
        cardStickersDark.forEachIndexed { idx, p ->
            if (p.isNotBlank()) put("cardStickersDark[$idx]", p)
        }
        bottomBarIcons.forEach { (slot, p) ->
            if (p.isNotBlank()) put("bottomBarIcons.$slot", p)
        }
    }

    /** 收集所有声明的动态媒体相对路径（MP4 / WebM / GIF / WebP）。 */
    fun declaredDynamicMediaPaths(): Map<String, String> = buildMap {
        dynamicWallpaper?.takeIf { it.isNotBlank() }?.let { put("dynamicWallpaper", it) }
        dynamicHeroCard?.takeIf { it.isNotBlank() }?.let { put("dynamicHeroCard", it) }
    }

    /** 是否声明了任意整屏背景图。 */
    val hasAnyBackground: Boolean
        get() = !background.isNullOrBlank() ||
            !backgroundLight.isNullOrBlank() ||
            !backgroundDark.isNullOrBlank()

    /** 是否声明了任意需要在后台预热解码的静态图像资产。 */
    val hasAnyVisualAsset: Boolean
        get() = hasAnyBackground ||
            !cardBackground.isNullOrBlank() ||
            !cardBackgroundLight.isNullOrBlank() ||
            !cardBackgroundDark.isNullOrBlank() ||
            cardStickers.isNotEmpty() ||
            cardStickersLight.isNotEmpty() ||
            cardStickersDark.isNotEmpty() ||
            bottomBarIcons.isNotEmpty()

    /** 解析指定深浅模式对应的背景图相对路径（优先分模式图，其次共用图）。 */
    fun backgroundPathFor(dark: Boolean): String? = when {
        dark -> backgroundDark?.takeIf { it.isNotBlank() }
            ?: background?.takeIf { it.isNotBlank() }
        else -> backgroundLight?.takeIf { it.isNotBlank() }
            ?: background?.takeIf { it.isNotBlank() }
    }

    /** 解析指定深浅模式对应的首页 Hero 卡片背景图相对路径。 */
    fun cardBackgroundPathFor(dark: Boolean): String? = when {
        dark -> cardBackgroundDark?.takeIf { it.isNotBlank() }
            ?: cardBackground?.takeIf { it.isNotBlank() }
        else -> cardBackgroundLight?.takeIf { it.isNotBlank() }
            ?: cardBackground?.takeIf { it.isNotBlank() }
    }

    /** 解析指定深浅模式对应的首页 Hero 卡片贴纸路径列表。 */
    fun cardStickersFor(dark: Boolean): List<String> = when {
        dark -> cardStickersDark.ifEmpty { cardStickers }
        else -> cardStickersLight.ifEmpty { cardStickers }
    }
}

/**
 * 首页 Hero 卡片贴纸的位置/旋转/缩放变换（与 SukiSU-Nova `HomeCardStickerTransform` 1:1 对齐）。
 */
@Serializable
data class StickerTransform(
    val offsetX: Float = 0.30f,
    val offsetY: Float = -0.28f,
    val rotation: Float = -8f,
    val size: Float = 0.20f,
    val offsetYPct: Float? = null
) {
    fun coerced(): StickerTransform = copy(
        offsetX = offsetX.coerceIn(-0.5f, 0.5f),
        offsetY = offsetY.coerceIn(-0.5f, 0.5f),
        rotation = rotation.coerceIn(-180f, 180f),
        size = size.coerceIn(0.12f, 0.35f),
        offsetYPct = offsetYPct?.coerceIn(-0.5f, 0.5f)
    )

    /** 归一化到卡片高度的垂直偏移比例（兼容旧版基于 360:196 舞台宽度的 offsetY）。 */
    fun resolvedOffsetYPct(): Float =
        (offsetYPct ?: (offsetY / (196f / 360f))).coerceIn(-0.5f, 0.5f)
}

/**
 * 动态壁纸 / 动态 Hero 卡片的裁切与偏移几何变换（与 SukiSU-Nova `DynamicWallpaperGeometry` 对齐）。
 *
 * `fit`: `0` = 等比完整显示（Fit），`1` = 等比裁切铺满（Crop，默认），`2` = 拉伸铺满（FillBounds）。
 */
@Serializable
data class DynamicMediaGeometry(
    val fit: Int = 1,
    val zoom: Float = 1f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f
) {
    fun sanitized(): DynamicMediaGeometry = copy(
        fit = fit.coerceIn(0, 2),
        zoom = zoom.coerceIn(1f, 4f),
        offsetX = offsetX.coerceIn(-1f, 1f),
        offsetY = offsetY.coerceIn(-1f, 1f)
    )
}

/**
 * 静态语义色彩覆盖令牌（与 SukiSU-Nova v4 `ColorTokensData` 对齐）。
 * 仅覆盖显式提供的令牌，省略项沿用 `AppearanceColorEngine` 推导结果。
 */
@Serializable
data class ColorOverlayTokens(
    val accent: String? = null,
    val onAccent: String? = null,
    val textPrimary: String? = null,
    val textSecondary: String? = null,
    val textDisabled: String? = null,
    val surface: String? = null,
    val card: String? = null,
    val outline: String? = null,
    val error: String? = null
) {
    fun isEmpty(): Boolean =
        accent == null &&
            onAccent == null &&
            textPrimary == null &&
            textSecondary == null &&
            textDisabled == null &&
            surface == null &&
            card == null &&
            outline == null &&
            error == null

    fun mergeWith(override: ColorOverlayTokens?): ColorOverlayTokens {
        if (override == null) return this
        return ColorOverlayTokens(
            accent = override.accent ?: accent,
            onAccent = override.onAccent ?: onAccent,
            textPrimary = override.textPrimary ?: textPrimary,
            textSecondary = override.textSecondary ?: textSecondary,
            textDisabled = override.textDisabled ?: textDisabled,
            surface = override.surface ?: surface,
            card = override.card ?: card,
            outline = override.outline ?: outline,
            error = override.error ?: error
        )
    }

    fun colorEntries(): List<Pair<String, String?>> = listOf(
        "accent" to accent,
        "onAccent" to onAccent,
        "textPrimary" to textPrimary,
        "textSecondary" to textSecondary,
        "textDisabled" to textDisabled,
        "surface" to surface,
        "card" to card,
        "outline" to outline,
        "error" to error
    )
}

/**
 * 背景图片滤镜参数（与 SukiSU-Nova v4 `ImageEffectsData` 对齐）。
 */
@Serializable
data class ImageEffectsConfig(
    /** 锐化强度 0..100（保留字段，渲染阶段按需应用）。 */
    val sharpen: Float? = null,
    /** 饱和度百分比 20..200，默认 100。 */
    val saturation: Float? = null,
    /** 对比度百分比 20..200，默认 100。 */
    val contrast: Float? = null,
    /** 亮度偏移百分比 -100..100，默认 0。 */
    val brightness: Float? = null
) {
    val effectiveSaturation: Float get() = (saturation ?: 100f).coerceIn(20f, 200f)
    val effectiveContrast: Float get() = (contrast ?: 100f).coerceIn(20f, 200f)
    val effectiveBrightness: Float get() = (brightness ?: 0f).coerceIn(-100f, 100f)

    val affectsColor: Boolean
        get() = effectiveSaturation != 100f ||
            effectiveContrast != 100f ||
            effectiveBrightness != 0f
}

/**
 * 静态外观覆盖层（与 SukiSU-Nova v4 `AppearanceOverlayData` 对齐）。
 */
@Serializable
data class ThemeAppearanceOverlay(
    val shared: ColorOverlayTokens? = null,
    val light: ColorOverlayTokens? = null,
    val dark: ColorOverlayTokens? = null,
    val backgroundEffects: ImageEffectsConfig? = null
) {
    fun tokensFor(darkMode: Boolean): ColorOverlayTokens =
        (shared ?: ColorOverlayTokens()).mergeWith(if (darkMode) dark else light)
}

/**
 * 单个模式（或通用默认）的轻量视觉配置。
 *
 * 任何字段均可省略：未指定的颜色由 `AppearanceColorEngine` 从主色或默认品牌色自动推导，
 * 并保证 WCAG 对比度安全。
 */
@Serializable
data class ThemeVariantConfig(
    val primaryColor: String? = null,
    val secondaryColor: String? = null,
    val tertiaryColor: String? = null,
    val backgroundColor: String? = null,
    val surfaceColor: String? = null,
    /** 卡片不透明度（0.35..1.0），null 表示默认（不透明或由毛玻璃控制）。 */
    val cardAlpha: Float? = null,
    /** 是否默认启用毛玻璃，null 表示跟随「是否有背景图」。 */
    val glassEnabled: Boolean? = null,
    /**
     * 主题偏好深浅模式：`null` 或 `0` = 跟随系统，`1` = 浅色，`2` = 深色。
     */
    val themeMode: Int? = null,
    /**
     * 配色风格（对齐 SukiSU-Nova / Material 风格名：`TONAL_SPOT` / `VIBRANT` / `EXPRESSIVE` /
     * `MONOCHROME` / `NEUTRAL` / `FIDELITY` / `CONTENT`）。
     */
    val colorStyle: String? = null,
    /** 背景模糊度百分比（0..100），null 表示使用默认。 */
    val backgroundBlurPercent: Int? = null,
    /** 背景暗色压罩百分比（0..100），null 表示使用默认。 */
    val backgroundScrimPercent: Int? = null,
    /** 底部导航栏是否启用悬浮模糊背景。 */
    val floatingBottomBarBlur: Boolean? = null,
    /** 首页 Hero 卡片贴纸变换列表（与 `manifest.cardStickers*` 按索引一一对应）。 */
    val cardStickerTransforms: List<StickerTransform> = emptyList()
) {
    fun mergeWith(override: ThemeVariantConfig?): ThemeVariantConfig {
        if (override == null) return this
        return ThemeVariantConfig(
            primaryColor = override.primaryColor ?: primaryColor,
            secondaryColor = override.secondaryColor ?: secondaryColor,
            tertiaryColor = override.tertiaryColor ?: tertiaryColor,
            backgroundColor = override.backgroundColor ?: backgroundColor,
            surfaceColor = override.surfaceColor ?: surfaceColor,
            cardAlpha = override.cardAlpha ?: cardAlpha,
            glassEnabled = override.glassEnabled ?: glassEnabled,
            themeMode = override.themeMode ?: themeMode,
            colorStyle = override.colorStyle ?: colorStyle,
            backgroundBlurPercent = override.backgroundBlurPercent ?: backgroundBlurPercent,
            backgroundScrimPercent = override.backgroundScrimPercent ?: backgroundScrimPercent,
            floatingBottomBarBlur = override.floatingBottomBarBlur ?: floatingBottomBarBlur,
            cardStickerTransforms = override.cardStickerTransforms.ifEmpty { cardStickerTransforms }
        )
    }

    fun toAppearanceConfig(): AppearanceConfig = AppearanceConfig(
        primaryColor = parseHexArgb(primaryColor),
        secondaryColor = parseHexArgb(secondaryColor),
        tertiaryColor = parseHexArgb(tertiaryColor),
        backgroundColor = parseHexArgb(backgroundColor),
        surfaceColor = parseHexArgb(surfaceColor),
        cardAlpha = cardAlpha?.coerceIn(CARD_ALPHA_MIN, CARD_ALPHA_MAX),
        backgroundBlurPercent = backgroundBlurPercent?.coerceIn(0, 100),
        backgroundScrimPercent = backgroundScrimPercent?.coerceIn(0, 100)
    )

    fun colorEntries(): List<Pair<String, String?>> = listOf(
        "primaryColor" to primaryColor,
        "secondaryColor" to secondaryColor,
        "tertiaryColor" to tertiaryColor,
        "backgroundColor" to backgroundColor,
        "surfaceColor" to surfaceColor
    )
}

@Serializable
data class ShapeTokens(
    val cardRadius: Float = 18f,
    val controlRadius: Float = 16f,
    val dialogRadius: Float = 28f,
    val heroRadius: Float = 18f,
    val navRadius: Float = 18f
)

@Serializable
data class MetricTokens(
    val backdropScrimDark: Float = 0.56f,
    val backdropTopGlowAlpha: Float = 0.18f,
    val navSurfaceAlpha: Float = 0.96f
)

@Serializable
data class TypographyTokens(
    val titleLetterSpacing: Float = 0.4f,
    val heroTitleSize: Float = 21f,
    val useSerifTitle: Boolean = false
)

/** 主题包内 `theme.json` 的根结构（Schema v2）。 */
@Serializable
data class SkinThemeConfig(
    val schemaVersion: Int = SkinPack.SCHEMA_VERSION,
    val default: ThemeVariantConfig = ThemeVariantConfig(),
    val light: ThemeVariantConfig? = null,
    val dark: ThemeVariantConfig? = null,
    val shape: ShapeTokens = ShapeTokens(),
    val metrics: MetricTokens = MetricTokens(),
    val typography: TypographyTokens = TypographyTokens(),
    val appearanceOverlay: ThemeAppearanceOverlay? = null,
    val dynamicWallpaperGeometry: DynamicMediaGeometry? = null,
    val dynamicHeroCardGeometry: DynamicMediaGeometry? = null
) {
    fun variantFor(darkMode: Boolean): ThemeVariantConfig =
        default.mergeWith(if (darkMode) dark else light)
}

/**
 * Mineoxa 底部导航栏 6 个标准槽位常量（供主题包 `bottomBarIcons` 与 `McApp` 共享）。
 */
object SkinNavSlots {
    const val DASHBOARD = "dashboard"
    const val DOWNLOAD = "download"
    const val SERVER = "server"
    const val TERMINAL = "terminal"
    const val SETTINGS = "settings"
    const val MORE = "more"

    val ORDERED_ALL: List<String> = listOf(DASHBOARD, DOWNLOAD, SERVER, TERMINAL, SETTINGS, MORE)
}

/**
 * 兼容占位：旧版 21 槽位贴图系统已随主题引擎 v2 重构移除，
 * 保留常量定义避免 20+ 业务页面产生大面积无意义 diff；运行时零开销。
 */
object SkinTileSlots {
    const val CARD = "card"
    const val CARD_COMPACT = "cardCompact"
    const val START_BUTTON = "startButton"
    const val STOP_BUTTON = "stopButton"
    const val PILL_BUTTON = "pillButton"
    const val ROW_BUTTON = "rowButton"
    const val PRIMARY_BUTTON = "primaryButton"
    const val HERO_CARD = "heroCard"
    const val INPUT_FIELD = "inputField"
    const val HEADER = "header"
    const val NAVBAR = "navbar"
    const val DIALOG = "dialog"
    const val BANNER = "banner"
    const val CHIP = "chip"
    const val NAV_DASHBOARD = SkinNavSlots.DASHBOARD
    const val NAV_DOWNLOAD = SkinNavSlots.DOWNLOAD
    const val NAV_SERVER = SkinNavSlots.SERVER
    const val NAV_FILES = "navFiles"
    const val NAV_TERMINAL = SkinNavSlots.TERMINAL
    const val NAV_SETTINGS = SkinNavSlots.SETTINGS
    const val NAV_MORE = SkinNavSlots.MORE
}
