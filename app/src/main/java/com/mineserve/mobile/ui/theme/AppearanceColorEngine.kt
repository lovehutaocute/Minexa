package com.mineserve.mobile.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.mineserve.mobile.data.skin.AppearanceConfig
import com.mineserve.mobile.data.skin.CARD_ALPHA_MAX
import com.mineserve.mobile.data.skin.CARD_ALPHA_MIN
import com.mineserve.mobile.data.skin.ColorOverlayTokens
import com.mineserve.mobile.data.skin.SkinResolved
import com.mineserve.mobile.data.skin.WallpaperColorExtractor
import com.mineserve.mobile.data.skin.parseHexColor
import kotlin.math.max
import kotlin.math.min

/**
 * 将用户的个性化外观覆盖（主颜色 / 辅助色 / 点缀色 / 背景色 / 卡片色 / 自定义背景图）
 * 统一合成到 [SkinResolved] 中。
 *
 * 关键设计目标：
 * 1. **全局单点生效**：合并发生在 [MineServeMobileTheme] 安装 [SkinPalette] 之前，
 *    所有页面（无论读 `MaterialTheme.colorScheme`、`LocalSkin` 还是 `Indigo/Mint/Coral`）
 *    在同一帧同步切换，不会出现部分页面不生效的割裂；
 * 2. **深浅模式自动适配与零冲突**：深色模式下对低亮度自定义主色自动提亮、对浅色背景/卡片色
 *    自动压暗并保留色相；Hero 卡与渐变按钮始终保证深底白字高对比度；
 * 3. **零改动时零开销**：无任何自定义项时原样返回 `base`。
 */
object AppearanceColorEngine {

    fun applyOverrides(
        base: SkinResolved,
        config: AppearanceConfig,
        dark: Boolean,
        customBackdrop: ImageBitmap? = null,
        customBlurredBackdrop: ImageBitmap? = null,
        colorStyle: String? = null,
        overlayTokens: ColorOverlayTokens? = null
    ): SkinResolved {
        val effectiveCardAlpha = config.cardAlpha?.coerceIn(CARD_ALPHA_MIN, CARD_ALPHA_MAX) ?: base.cardAlpha
        val effectiveBlurPercent = config.backgroundBlurPercent?.coerceIn(0, 100) ?: base.backgroundBlurPercent
        val effectiveScrimPercent = config.backgroundScrimPercent?.coerceIn(0, 100) ?: base.backgroundScrimPercent
        val effectiveDynamicEnabled = config.dynamicWallpaperEnabled
        val hasOverlay = overlayTokens != null && !overlayTokens.isEmpty()
        if (!config.hasAnyColorOverride &&
            customBackdrop == null &&
            effectiveCardAlpha == base.cardAlpha &&
            effectiveBlurPercent == base.backgroundBlurPercent &&
            effectiveScrimPercent == base.backgroundScrimPercent &&
            effectiveDynamicEnabled == base.dynamicWallpaperEnabled &&
            !hasOverlay
        ) {
            return base
        }

        var scheme = base.scheme
        var ext = base.ext

        // ── 1. 背景色与卡片色 ──────────────────────────────────────────
        val hasCustomSurfaceOrBg = config.backgroundColor != null || config.surfaceColor != null
        val effectiveBg = when {
            config.backgroundColor != null -> adaptNeutralSurface(
                raw = Color(config.backgroundColor),
                dark = dark,
                darkTargetLightness = 0.08f
            )
            config.primaryColor != null && base.isBuiltin -> {
                // 仅选主色时给中性背景叠加极淡的主色倾向（2.5%），整体更和谐不突兀
                val tint = Color(config.primaryColor)
                lerp(scheme.background, tint, if (dark) 0.05f else 0.025f)
            }
            else -> scheme.background
        }

        val effectiveSurface = when {
            config.surfaceColor != null -> adaptNeutralSurface(
                raw = Color(config.surfaceColor),
                dark = dark,
                darkTargetLightness = 0.13f
            )
            config.backgroundColor != null -> deriveCardFromBackground(effectiveBg)
            else -> scheme.surface
        }

        val isBgDark = effectiveBg.luminance() < 0.42f
        val isSurfaceDark = effectiveSurface.luminance() < 0.42f

        if (hasCustomSurfaceOrBg || (config.primaryColor != null && base.isBuiltin)) {
            val onBg = if (isBgDark) Color(0xFFE8ECF5) else Color(0xFF1F2430)
            val onSurface = if (isSurfaceDark) Color(0xFFE8ECF5) else Color(0xFF1F2430)
            val onSurfaceVariant = if (isSurfaceDark) {
                lerp(effectiveSurface, Color(0xFFE8ECF5), 0.64f)
            } else {
                lerp(effectiveSurface, Color(0xFF1F2430), 0.56f)
            }
            val surfaceVariant = if (isSurfaceDark) {
                lerp(effectiveSurface, Color.White, 0.07f)
            } else {
                lerp(effectiveSurface, Color(0xFF1F2430), 0.055f)
            }
            val outline = if (isSurfaceDark) {
                lerp(effectiveSurface, Color.White, 0.14f)
            } else {
                lerp(effectiveSurface, Color(0xFF1F2430), 0.12f)
            }
            val cLowest = if (isSurfaceDark) lerp(effectiveBg, Color.Black, 0.25f) else lerp(effectiveSurface, Color.White, 0.5f)
            val cLow = if (isSurfaceDark) lerp(effectiveBg, effectiveSurface, 0.55f) else lerp(effectiveSurface, effectiveBg, 0.25f)
            val cHigh = if (isSurfaceDark) lerp(effectiveSurface, Color.White, 0.05f) else lerp(effectiveSurface, effectiveBg, 0.55f)
            val cHighest = if (isSurfaceDark) lerp(effectiveSurface, Color.White, 0.09f) else surfaceVariant
            val surfaceDim = if (isSurfaceDark) effectiveBg else lerp(effectiveBg, Color.Black, 0.05f)
            val surfaceBright = if (isSurfaceDark) lerp(effectiveSurface, Color.White, 0.14f) else lerp(effectiveSurface, Color.White, 0.4f)

            scheme = scheme.copy(
                background = effectiveBg,
                onBackground = onBg,
                surface = effectiveSurface,
                onSurface = onSurface,
                surfaceVariant = surfaceVariant,
                onSurfaceVariant = onSurfaceVariant,
                outline = outline,
                outlineVariant = outline,
                surfaceContainerLowest = cLowest,
                surfaceContainerLow = cLow,
                surfaceContainer = effectiveSurface,
                surfaceContainerHigh = cHigh,
                surfaceContainerHighest = cHighest,
                surfaceDim = surfaceDim,
                surfaceBright = surfaceBright,
                inverseSurface = onSurface,
                inverseOnSurface = effectiveBg
            )
            ext = ext.copy(
                glassTop = effectiveSurface,
                glassMid = effectiveSurface,
                glassBottom = effectiveSurface,
                glassRim = if (isSurfaceDark) Color.White.copy(alpha = 0.22f) else Color.White,
                cardRim = outline,
                inkTitle = onSurface,
                inkBody = onSurfaceVariant,
                inkHint = onSurfaceVariant,
                night = onSurface,
                navSurface = effectiveSurface.copy(alpha = 0.96f)
            )
        }

        // ── 2. 主颜色（Primary）────────────────────────────────────────
        config.primaryColor?.let { rawArgb ->
            val raw = applyColorStyle(Color(rawArgb), colorStyle)
            val primary = adaptAccentForSurface(raw, isSurfaceDark)
            val onPrimary = pickOnColor(primary)
            val container = deriveSoftContainer(raw, effectiveSurface, isSurfaceDark)
            val onContainer = adaptAccentForContainer(raw, container, isSurfaceDark)
            val (pillStart, pillEnd) = deriveHeroGradient(raw)

            scheme = scheme.copy(
                primary = primary,
                onPrimary = onPrimary,
                primaryContainer = container,
                onPrimaryContainer = onContainer,
                surfaceTint = primary,
                inversePrimary = adaptAccentForSurface(raw, !isSurfaceDark)
            )
            ext = ext.copy(
                pillStart = pillStart,
                pillEnd = pillEnd,
                navActiveStart = container,
                navActiveEnd = container,
                deep = deriveDeepBackdropScrim(raw)
            )
        }

        // ── 3. 辅助色（Secondary / Mint）───────────────────────────────
        config.secondaryColor?.let { rawArgb ->
            val raw = Color(rawArgb)
            val secondary = adaptAccentForSurface(raw, isSurfaceDark)
            val onSecondary = pickOnColor(secondary)
            val container = deriveSoftContainer(raw, effectiveSurface, isSurfaceDark)
            val onContainer = adaptAccentForContainer(raw, container, isSurfaceDark)
            val (barStart, barEnd) = deriveHeroBarGradient(raw)

            scheme = scheme.copy(
                secondary = secondary,
                onSecondary = onSecondary,
                secondaryContainer = container,
                onSecondaryContainer = onContainer
            )
            ext = ext.copy(
                hydro = secondary,
                heroBarStart = barStart,
                heroBarEnd = barEnd
            )
        }

        // ── 4. 点缀色（Tertiary / Coral）───────────────────────────────
        config.tertiaryColor?.let { rawArgb ->
            val raw = Color(rawArgb)
            val tertiary = adaptAccentForSurface(raw, isSurfaceDark)
            val onTertiary = pickOnColor(tertiary)
            val container = deriveSoftContainer(raw, effectiveSurface, isSurfaceDark)
            val onContainer = adaptAccentForContainer(raw, container, isSurfaceDark)

            scheme = scheme.copy(
                tertiary = tertiary,
                onTertiary = onTertiary,
                tertiaryContainer = container,
                onTertiaryContainer = onContainer
            )
            if (!ext.hasExplicitGold) {
                ext = ext.copy(
                    gold = tertiary,
                    goldInk = tertiary
                )
            }
        }

        // ── 5. 静态色彩覆盖层（SukiSU-Nova v4 AppearanceOverlayTokens）──
        if (overlayTokens != null && !overlayTokens.isEmpty()) {
            val accent = overlayTokens.accent?.let(::parseHexColor)
            val onAccent = overlayTokens.onAccent?.let(::parseHexColor)
            val textPrimary = overlayTokens.textPrimary?.let(::parseHexColor)
            val textSecondary = overlayTokens.textSecondary?.let(::parseHexColor)
            val surfaceOv = overlayTokens.surface?.let(::parseHexColor)
            val cardOv = overlayTokens.card?.let(::parseHexColor)
            val outlineOv = overlayTokens.outline?.let(::parseHexColor)
            val errorOv = overlayTokens.error?.let(::parseHexColor)

            scheme = scheme.copy(
                primary = accent ?: scheme.primary,
                onPrimary = onAccent ?: scheme.onPrimary,
                error = errorOv ?: scheme.error,
                onBackground = textPrimary ?: scheme.onBackground,
                onSurface = textPrimary ?: scheme.onSurface,
                onSurfaceVariant = textSecondary ?: scheme.onSurfaceVariant,
                surface = surfaceOv ?: scheme.surface,
                background = surfaceOv ?: scheme.background,
                surfaceContainer = cardOv ?: scheme.surfaceContainer,
                surfaceContainerLow = cardOv ?: scheme.surfaceContainerLow,
                surfaceContainerHigh = cardOv ?: scheme.surfaceContainerHigh,
                surfaceContainerHighest = cardOv ?: scheme.surfaceContainerHighest,
                outline = outlineOv ?: scheme.outline,
                outlineVariant = outlineOv ?: scheme.outlineVariant
            )
            ext = ext.copy(
                inkTitle = textPrimary ?: ext.inkTitle,
                inkBody = textSecondary ?: ext.inkBody,
                inkHint = textSecondary ?: ext.inkHint,
                night = textPrimary ?: ext.night,
                cardRim = outlineOv ?: ext.cardRim,
                glassTop = cardOv ?: surfaceOv ?: ext.glassTop,
                glassMid = cardOv ?: surfaceOv ?: ext.glassMid,
                glassBottom = cardOv ?: surfaceOv ?: ext.glassBottom,
                navSurface = (surfaceOv ?: cardOv)?.copy(alpha = ext.navSurface.alpha) ?: ext.navSurface
            )
            if (accent != null) {
                val (pStart, pEnd) = deriveHeroGradient(accent)
                ext = ext.copy(pillStart = pStart, pillEnd = pEnd)
            }
        }

        // ── 6. 自定义背景图 ───────────────────────────────────────────
        val assets = if (customBackdrop != null) {
            // 有自定义背景图时，确保顶部状态栏有柔和暗渐层提升白色/深色图标辨识度
            if (ext.topGlow.alpha == 0f) {
                ext = ext.copy(topGlow = Color(0x33000000))
            }
            base.assets.copy(
                background = customBackdrop,
                blurredBackground = customBlurredBackdrop
            )
        } else {
            base.assets
        }

        val finalDark = scheme.surface.luminance() < 0.42f
        return base.copy(
            scheme = scheme,
            ext = ext,
            assets = assets,
            isDark = finalDark,
            cardAlpha = effectiveCardAlpha,
            backgroundBlurPercent = effectiveBlurPercent,
            backgroundScrimPercent = effectiveScrimPercent,
            dynamicWallpaperEnabled = effectiveDynamicEnabled
        )
    }

    /** 按主题包 `colorStyle` 调整主色饱和度风格（对齐 SukiSU-Nova / Material 风格枚举）。 */
    private fun applyColorStyle(raw: Color, style: String?): Color {
        val normalized = style?.trim()?.uppercase() ?: return raw
        val hsl = WallpaperColorExtractor.argbToHsl(raw.toArgb())
        val adjustedS = when (normalized) {
            "MONOCHROME" -> 0f
            "NEUTRAL" -> (hsl[1] * 0.28f).coerceIn(0f, 0.24f)
            "VIBRANT", "EXPRESSIVE", "RAINBOW" -> (hsl[1] * 1.18f).coerceAtMost(0.95f)
            else -> return raw
        }
        return Color(WallpaperColorExtractor.hslToArgb(hsl[0], adjustedS, hsl[2]))
    }

    /**
     * 适配中性背景/卡片色：深色模式下如果用户之前在浅色模式选了浅底色，
     * 保留色相并压到深色亮度，防止切换系统深色模式时出现刺眼白板。
     */
    private fun adaptNeutralSurface(raw: Color, dark: Boolean, darkTargetLightness: Float): Color {
        if (!dark) return raw.copy(alpha = 1f)
        if (raw.luminance() <= 0.25f) return raw.copy(alpha = 1f)
        val hsl = WallpaperColorExtractor.argbToHsl(raw.toArgb())
        val adaptedArgb = WallpaperColorExtractor.hslToArgb(
            h = hsl[0],
            s = min(hsl[1], 0.32f),
            l = darkTargetLightness
        )
        return Color(adaptedArgb)
    }

    /** 未单独指定卡片色但指定了背景色时，自动推导与之有层次感的卡片底色。 */
    private fun deriveCardFromBackground(bg: Color): Color {
        return if (bg.luminance() < 0.42f) {
            lerp(bg, Color.White, 0.065f)
        } else {
            lerp(bg, Color.White, 0.68f)
        }
    }

    /**
     * 适配强调色（Primary / Secondary / Tertiary）：
     * - 浅色卡片上避免过亮（浅黄/极淡粉会看不清文字与图标）；
     * - 深色卡片上自动提亮（深蓝/深紫在黑底上会糊成一团）。
     */
    internal fun adaptAccentForSurface(raw: Color, isDarkSurface: Boolean): Color {
        val hsl = WallpaperColorExtractor.argbToHsl(raw.toArgb())
        val h = hsl[0]
        val s = if (isDarkSurface && hsl[1] > 0.78f) 0.78f else hsl[1]
        var l = if (isDarkSurface) {
            hsl[2].coerceIn(0.62f, 0.78f)
        } else {
            hsl[2].coerceIn(0.24f, 0.48f)
        }
        var color = Color(WallpaperColorExtractor.hslToArgb(h, s, l))
        // 黄/青绿等高感知亮度色相在相同 HSL 亮度下对白底对比度偏低，按真实相对亮度微调保证可读性
        if (!isDarkSurface) {
            while (wcagContrast(color, Color.White) < 3.5 && l > 0.16f) {
                l = (l - 0.03f).coerceAtLeast(0.16f)
                color = Color(WallpaperColorExtractor.hslToArgb(h, s, l))
            }
        }
        return color
    }

    private fun deriveSoftContainer(raw: Color, surface: Color, isDarkSurface: Boolean): Color {
        val weight = if (isDarkSurface) 0.26f else 0.13f
        return lerp(surface, raw.copy(alpha = 1f), weight)
    }

    private fun adaptAccentForContainer(raw: Color, container: Color, isDarkSurface: Boolean): Color {
        val candidate = adaptAccentForSurface(raw, isDarkSurface)
        if (wcagContrast(candidate, container) >= 4.2) return candidate
        val hsl = WallpaperColorExtractor.argbToHsl(raw.toArgb())
        val adjustedL = if (isDarkSurface) 0.82f else 0.30f
        return Color(WallpaperColorExtractor.hslToArgb(hsl[0], hsl[1], adjustedL))
    }

    /**
     * Hero 状态卡与顶部渐变胶囊始终为「深色渐变底 + 白字」，
     * 通过真实 WCAG 对比度约束起止色，确保包括亮黄/青绿在内的任意色相下白字均 ≥ 4.5:1。
     */
    internal fun deriveHeroGradient(raw: Color): Pair<Color, Color> {
        val hsl = WallpaperColorExtractor.argbToHsl(raw.toArgb())
        val startS = hsl[1].coerceIn(0.18f, 0.82f)
        val endS = (startS + 0.06f).coerceAtMost(0.88f)
        val endHue = (hsl[0] + 10f) % 360f
        var startL = hsl[2].coerceIn(0.26f, 0.40f)
        var start = Color(WallpaperColorExtractor.hslToArgb(hsl[0], startS, startL))
        while (wcagContrast(Color.White, start) < 4.6 && startL > 0.14f) {
            startL = (startL - 0.025f).coerceAtLeast(0.14f)
            start = Color(WallpaperColorExtractor.hslToArgb(hsl[0], startS, startL))
        }
        var endL = (startL - 0.07f).coerceAtLeast(0.12f)
        var end = Color(WallpaperColorExtractor.hslToArgb(endHue, endS, endL))
        while (wcagContrast(Color.White, end) < 4.6 && endL > 0.10f) {
            endL = (endL - 0.025f).coerceAtLeast(0.10f)
            end = Color(WallpaperColorExtractor.hslToArgb(endHue, endS, endL))
        }
        return start to end
    }

    /** Hero 卡片内的进度条渐变（在深底上需要偏亮、鲜明）。 */
    private fun deriveHeroBarGradient(raw: Color): Pair<Color, Color> {
        val hsl = WallpaperColorExtractor.argbToHsl(raw.toArgb())
        val bright = Color(WallpaperColorExtractor.hslToArgb(hsl[0], hsl[1].coerceIn(0.35f, 0.88f), 0.72f))
        val solid = Color(WallpaperColorExtractor.hslToArgb(hsl[0], hsl[1].coerceIn(0.35f, 0.88f), 0.50f))
        return bright to solid
    }

    /** 深色背景压罩色：带极轻微主色色相的深夜色，比纯黑更协调。 */
    private fun deriveDeepBackdropScrim(raw: Color): Color {
        val hsl = WallpaperColorExtractor.argbToHsl(raw.toArgb())
        return Color(WallpaperColorExtractor.hslToArgb(hsl[0], min(hsl[1], 0.45f), 0.06f))
    }

    internal fun pickOnColor(bg: Color): Color {
        val whiteContrast = wcagContrast(Color.White, bg)
        val darkInk = Color(0xFF141926)
        val darkContrast = wcagContrast(darkInk, bg)
        return if (whiteContrast >= darkContrast) Color.White else darkInk
    }

    internal fun wcagContrast(fg: Color, bg: Color): Double {
        val l1 = fg.luminance().toDouble()
        val l2 = bg.luminance().toDouble()
        val hi = max(l1, l2)
        val lo = min(l1, l2)
        return (hi + 0.05) / (lo + 0.05)
    }
}
