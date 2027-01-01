package com.mineserve.mobile.data.skin

import androidx.compose.runtime.Immutable

/** 卡片不透明度允许范围：过低会丢失文字可读性，1.0 表示完全不透明。 */
const val CARD_ALPHA_MIN = 0.35f
const val CARD_ALPHA_MAX = 1.0f

/**
 * 可自定义的外观颜色角色。
 *
 * 除主颜色外，允许用户按需微调辅助色、点缀色、背景色与卡片色；
 * 未指定的角色自动回退到当前主题（或默认品牌配色）。
 */
enum class AppearanceColorRole {
    Primary,
    Secondary,
    Tertiary,
    Background,
    Surface
}

/**
 * 用户在「外观」页配置的个性化外观参数（持久化于 DataStore，重启后完整还原）。
 *
 * 所有颜色以不透明 ARGB Int 存储；`null` 表示跟随当前主题/品牌默认值。
 * `cardAlpha` 为 null 表示跟随当前主题（或默认 1.0f）。
 * `customBackdropVersion` 为 0 表示未设置自定义背景图；大于 0 时对应
 * `filesDir/appearance/custom_backdrop.jpg` 的写入时间戳（同时作为 Compose 缓存键）。
 */
@Immutable
data class AppearanceConfig(
    val primaryColor: Int? = null,
    val secondaryColor: Int? = null,
    val tertiaryColor: Int? = null,
    val backgroundColor: Int? = null,
    val surfaceColor: Int? = null,
    val cardAlpha: Float? = null,
    val customBackdropVersion: Long = 0L,
    /** 背景模糊度覆盖（0..100），null 表示跟随主题包默认。 */
    val backgroundBlurPercent: Int? = null,
    /** 背景暗色压罩覆盖（0..100），null 表示跟随主题包默认。 */
    val backgroundScrimPercent: Int? = null,
    /** 动态壁纸/动态 Hero 卡片总开关，默认开启（可由用户在外观页关闭省电）。 */
    val dynamicWallpaperEnabled: Boolean = true,
    /** 深浅模式覆盖：null = 跟随主题/系统，0 = 跟随系统，1 = 浅色，2 = 深色。 */
    val themeModeOverride: Int? = null
) {
    val hasAnyColorOverride: Boolean
        get() = primaryColor != null ||
            secondaryColor != null ||
            tertiaryColor != null ||
            backgroundColor != null ||
            surfaceColor != null

    val hasCustomBackdrop: Boolean
        get() = customBackdropVersion > 0L

    val hasAnyOverride: Boolean
        get() = hasAnyColorOverride ||
            cardAlpha != null ||
            hasCustomBackdrop ||
            backgroundBlurPercent != null ||
            backgroundScrimPercent != null ||
            !dynamicWallpaperEnabled ||
            themeModeOverride != null

    fun colorFor(role: AppearanceColorRole): Int? = when (role) {
        AppearanceColorRole.Primary -> primaryColor
        AppearanceColorRole.Secondary -> secondaryColor
        AppearanceColorRole.Tertiary -> tertiaryColor
        AppearanceColorRole.Background -> backgroundColor
        AppearanceColorRole.Surface -> surfaceColor
    }

    fun withRole(role: AppearanceColorRole, argb: Int?): AppearanceConfig = when (role) {
        AppearanceColorRole.Primary -> copy(primaryColor = argb)
        AppearanceColorRole.Secondary -> copy(secondaryColor = argb)
        AppearanceColorRole.Tertiary -> copy(tertiaryColor = argb)
        AppearanceColorRole.Background -> copy(backgroundColor = argb)
        AppearanceColorRole.Surface -> copy(surfaceColor = argb)
    }

    fun clearColors(): AppearanceConfig = copy(
        primaryColor = null,
        secondaryColor = null,
        tertiaryColor = null,
        backgroundColor = null,
        surfaceColor = null
    )
}

/**
 * 从当前背景图片提取出的主色调组合与候选色板。
 */
@Immutable
data class ExtractedPalette(
    val primary: Int,
    val secondary: Int,
    val tertiary: Int,
    val swatches: List<Int>
)

/** 精选主色预设：保留 Mineoxa 品牌靛蓝为首项，其余兼顾清新、沉稳与辨识度。 */
@Immutable
data class ColorPreset(
    val argb: Int?,
    val previewArgb: Int,
    val key: String
)

object AppearancePresets {
    val PRIMARY: List<ColorPreset> = listOf(
        ColorPreset(argb = null, previewArgb = 0xFF3B4C9C.toInt(), key = "brand"),
        ColorPreset(argb = 0xFF2563EB.toInt(), previewArgb = 0xFF2563EB.toInt(), key = "azure"),
        ColorPreset(argb = 0xFF0E8A78.toInt(), previewArgb = 0xFF0E8A78.toInt(), key = "teal"),
        ColorPreset(argb = 0xFF2E8B57.toInt(), previewArgb = 0xFF2E8B57.toInt(), key = "emerald"),
        ColorPreset(argb = 0xFF6D4CC2.toInt(), previewArgb = 0xFF6D4CC2.toInt(), key = "violet"),
        ColorPreset(argb = 0xFFC24A7E.toInt(), previewArgb = 0xFFC24A7E.toInt(), key = "rose"),
        ColorPreset(argb = 0xFFC84B31.toInt(), previewArgb = 0xFFC84B31.toInt(), key = "crimson"),
        ColorPreset(argb = 0xFFD07A1F.toInt(), previewArgb = 0xFFD07A1F.toInt(), key = "amber"),
        ColorPreset(argb = 0xFF475569.toInt(), previewArgb = 0xFF475569.toInt(), key = "slate")
    )

    val SECONDARY: List<Int> = listOf(
        0xFF2FBF87.toInt(),
        0xFF1E9E9E.toInt(),
        0xFF3B82F6.toInt(),
        0xFF8B5CF6.toInt(),
        0xFFE58E26.toInt(),
        0xFFEC5E87.toInt()
    )

    val TERTIARY: List<Int> = listOf(
        0xFFF97066.toInt(),
        0xFFE05A47.toInt(),
        0xFFD97706.toInt(),
        0xFFD9468F.toInt(),
        0xFF7C5CE0.toInt(),
        0xFF2A9D8F.toInt()
    )

    val BACKGROUND: List<Int> = listOf(
        0xFFF3F4F8.toInt(),
        0xFFF7F4EF.toInt(),
        0xFFEEF4F8.toInt(),
        0xFFF0F6F3.toInt(),
        0xFFF6F1F5.toInt(),
        0xFF141822.toInt()
    )

    val SURFACE: List<Int> = listOf(
        0xFFFFFFFF.toInt(),
        0xFFFCFBF8.toInt(),
        0xFFF7FAFD.toInt(),
        0xFFF6FBF8.toInt(),
        0xFFFAF6FA.toInt(),
        0xFF1E2433.toInt()
    )
}

/** 格式化为 `#RRGGBB` 大写十六进制字符串。 */
fun formatRgbHex(argb: Int): String = "#%06X".format(argb and 0x00FFFFFF)
