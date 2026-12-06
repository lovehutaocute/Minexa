package com.mineserve.mobile.data.skin

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.mineserve.mobile.ui.theme.AppearanceColorEngine
import com.mineserve.mobile.ui.theme.SkinDefaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 验证外观配色合成引擎与背景主色调提取器的核心不变量：
 * - 无自定义覆盖时零改动直接返回基准主题；
 * - 主色 / 辅助色 / 点缀色 / 背景色 / 卡片色在浅色与深色模式下均保持高对比度；
 * - Hero 渐变底始终保证白字清晰可读；
 * - 主色调提取器在多色图与单色图上均能稳定给出区分度良好的三色组合。
 */
class AppearanceEngineAndExtractorTest {

    @Test
    fun noOverridesReturnsBaseIdentity() {
        val base = SkinDefaults.baseline(dark = false)
        val resolved = AppearanceColorEngine.applyOverrides(base, AppearanceConfig(), dark = false)
        assertSame(base, resolved)
    }

    @Test
    fun customPrimaryAdaptsAcrossLightAndDarkModesWithReadableHero() {
        val customGreen = 0xFF1F9D68.toInt()
        val cfg = AppearanceConfig(primaryColor = customGreen)

        val light = AppearanceColorEngine.applyOverrides(
            SkinDefaults.baseline(dark = false),
            cfg,
            dark = false
        )
        val dark = AppearanceColorEngine.applyOverrides(
            SkinDefaults.baseline(dark = true),
            cfg,
            dark = true
        )

        assertNotEquals(SkinDefaults.baseline(false).scheme.primary, light.scheme.primary)
        assertNotEquals(SkinDefaults.baseline(true).scheme.primary, dark.scheme.primary)
        // 深色模式下主色自动提亮，避免深绿贴在黑底上看不清
        assertTrue(dark.scheme.primary.luminance() > light.scheme.primary.luminance())

        // 即使选极亮黄色，Hero 卡渐变与白字仍保证 ≥ 4.5:1 对比度
        val brightYellowCfg = AppearanceConfig(primaryColor = 0xFFFFF24D.toInt())
        val yellowLight = AppearanceColorEngine.applyOverrides(
            SkinDefaults.baseline(dark = false),
            brightYellowCfg,
            dark = false
        )
        assertTrue(
            "Hero pillStart 必须保证白字高对比度",
            AppearanceColorEngine.wcagContrast(Color.White, yellowLight.ext.pillStart) >= 4.5
        )
        assertTrue(
            "Hero pillEnd 必须保证白字高对比度",
            AppearanceColorEngine.wcagContrast(Color.White, yellowLight.ext.pillEnd) >= 4.5
        )
    }

    @Test
    fun customLightSurfaceAdaptsCleanlyInDarkMode() {
        val warmCreamBg = 0xFFF7F2E8.toInt()
        val warmCreamCard = 0xFFFFFCF6.toInt()
        val cfg = AppearanceConfig(backgroundColor = warmCreamBg, surfaceColor = warmCreamCard)

        val light = AppearanceColorEngine.applyOverrides(SkinDefaults.baseline(false), cfg, dark = false)
        val dark = AppearanceColorEngine.applyOverrides(SkinDefaults.baseline(true), cfg, dark = true)

        assertEquals(Color(warmCreamBg), light.scheme.background)
        assertEquals(Color(warmCreamCard), light.scheme.surface)
        assertFalse(light.isDark)
        // 切入系统深色模式后自动压暗，防止白底刺眼
        assertTrue(dark.scheme.background.luminance() < 0.15f)
        assertTrue(dark.scheme.surface.luminance() < 0.20f)
        assertTrue(dark.isDark)
        assertTrue(
            AppearanceColorEngine.wcagContrast(dark.scheme.onSurface, dark.scheme.surface) >= 7.0
        )
    }

    @Test
    fun customDarkCardInLightModeSwitchesTextToLightInk() {
        val darkSlateCard = 0xFF182030.toInt()
        val cfg = AppearanceConfig(surfaceColor = darkSlateCard)
        val resolved = AppearanceColorEngine.applyOverrides(SkinDefaults.baseline(false), cfg, dark = false)

        assertTrue(resolved.isDark)
        assertTrue(
            "暗色卡片上的正文对比度必须 ≥ 7:1",
            AppearanceColorEngine.wcagContrast(resolved.scheme.onSurface, resolved.scheme.surface) >= 7.0
        )
    }

    @Test
    fun extractorFindsDominantMultiColorPalette() {
        val width = 60
        val height = 60
        val pixels = IntArray(width * height) { idx ->
            val y = idx / width
            when {
                y < 30 -> 0xFF1E88E5.toInt() // 蓝色为主体
                y < 48 -> 0xFF26A69A.toInt() // 青绿色为次体
                else -> 0xFFE53935.toInt()   // 红色为点缀
            }
        }
        val palette = WallpaperColorExtractor.extractFromPixels(pixels)
        assertNotNull(palette)
        palette!!
        assertTrue(palette.swatches.size >= 3)
        assertNotEquals(palette.primary, palette.secondary)
        assertNotEquals(palette.primary, palette.tertiary)
        assertNotEquals(palette.secondary, palette.tertiary)
        // 主色色相落在蓝色区（180°–250°）
        val primaryHue = WallpaperColorExtractor.argbToHsl(palette.primary)[0]
        assertTrue("主色应偏蓝，实际 hue=$primaryHue", primaryHue in 180f..250f)
    }

    @Test
    fun extractorHandlesMonochromeImageByDerivingHarmoniousAccents() {
        val pixels = IntArray(40 * 40) { 0xFF4A6FA5.toInt() }
        val palette = WallpaperColorExtractor.extractFromPixels(pixels)
        assertNotNull(palette)
        palette!!
        assertNotEquals(palette.primary, palette.secondary)
        assertNotEquals(palette.primary, palette.tertiary)
    }
}
