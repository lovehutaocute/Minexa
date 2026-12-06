package com.mineserve.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 验证 Hero 溢出立绘在不同屏幕尺寸与纵横比下的等比缩放与偏移定位：
 * - 既保留旧包默认对称居中行为；
 * - 又确保新主题包在标准手机、窄屏、平板宽屏下不拉伸变形、不裁切屏幕边缘、不遮挡左侧文字。
 */
class HeroOverflowLayoutTest {

    @Test
    fun `legacy overflow keeps symmetric vertical centering and zero right offset`() {
        val p = computeHeroOverflowPlacement(
            cardWidthDp = 360f,
            cardHeightDp = 180f,
            imageWidthPx = 1254,
            imageHeightPx = 648,
            maxRightMarginDp = 15f,
            overflowScale = 0f,
            overflowRightRatio = 0f,
            overflowTopFraction = 0.5f
        )
        assertEquals(180f * 1.12f, p.heightDp, 0.01f)
        assertEquals(p.heightDp * (1254f / 648f), p.widthDp, 0.01f)
        assertEquals(0f, p.offsetXdp, 0.01f)
        assertEquals(-(p.heightDp - 180f) / 2f, p.offsetYdp, 0.01f)
    }

    @Test
    fun `standard phone overflows top, bottom, and right margin preserving aspect ratio`() {
        val imgW = 694
        val imgH = 643
        val aspect = imgW.toFloat() / imgH.toFloat()
        val p = computeHeroOverflowPlacement(
            cardWidthDp = 360f,
            cardHeightDp = 182f,
            imageWidthPx = imgW,
            imageHeightPx = imgH,
            maxRightMarginDp = 15f,
            overflowScale = 1.20f,
            overflowRightRatio = 0.042f,
            overflowTopFraction = 0.84f
        )
        assertEquals(aspect, p.widthDp / p.heightDp, 0.001f)
        assertTrue("top must protrude above card", p.offsetYdp < 0f)
        assertTrue("bottom must protrude slightly below card", p.offsetYdp + p.heightDp > 182f)
        assertTrue("right must protrude outside card", p.offsetXdp > 0f)
        assertTrue("right protrusion must stay inside screen margin", p.offsetXdp <= 15f)
    }

    @Test
    fun `narrow phone clamps width to avoid covering left metrics while keeping aspect ratio`() {
        val imgW = 694
        val imgH = 643
        val aspect = imgW.toFloat() / imgH.toFloat()
        val p = computeHeroOverflowPlacement(
            cardWidthDp = 280f,
            cardHeightDp = 210f,
            imageWidthPx = imgW,
            imageHeightPx = imgH,
            maxRightMarginDp = 15f,
            overflowScale = 1.20f,
            overflowRightRatio = 0.042f,
            overflowTopFraction = 0.84f
        )
        assertTrue("width must not exceed 68% of narrow card", p.widthDp <= 280f * 0.68f + 0.01f)
        assertEquals("aspect ratio must stay locked without stretching", aspect, p.widthDp / p.heightDp, 0.001f)
    }

    @Test
    fun `wide tablet scales proportionally by card height without horizontal stretching`() {
        val imgW = 694
        val imgH = 643
        val aspect = imgW.toFloat() / imgH.toFloat()
        val p = computeHeroOverflowPlacement(
            cardWidthDp = 760f,
            cardHeightDp = 182f,
            imageWidthPx = imgW,
            imageHeightPx = imgH,
            maxRightMarginDp = 15f,
            overflowScale = 1.20f,
            overflowRightRatio = 0.042f,
            overflowTopFraction = 0.84f
        )
        assertEquals(182f * 1.20f, p.heightDp, 0.01f)
        assertEquals(aspect, p.widthDp / p.heightDp, 0.001f)
        assertEquals(15f, p.offsetXdp, 0.01f)
    }
}
