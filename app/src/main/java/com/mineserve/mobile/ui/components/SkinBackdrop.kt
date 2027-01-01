package com.mineserve.mobile.ui.components

import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp
import com.mineserve.mobile.ui.theme.BackdropFrame
import com.mineserve.mobile.ui.theme.LocalBackdropState
import com.mineserve.mobile.ui.theme.LocalSkin

/**
 * 整屏背景：支持静态背景图、动态壁纸（MP4/WebM/GIF/WebP）、静态色彩滤镜（饱和度/对比度/亮度）、
 * 背景模糊度（API 31+ 原生实时模糊，API 26–30 预模糊图平滑过渡）与暗色压罩。
 *
 * 压罩的判定优先使用主题/用户显式指定的 `backgroundScrimPercent`；未指定时在深色模式下按
 * `metrics.backdropScrimDark` 压深，浅色模式不额外压灰。
 */
@Composable
fun SkinBackdrop(modifier: Modifier = Modifier) {
    val skin = LocalSkin.current
    val background = skin.assets.background
    val blurred = skin.assets.blurredBackground
    val dynamicFile = if (skin.dynamicWallpaperEnabled) skin.assets.dynamicWallpaperFile else null
    val hasVisualBackdrop = dynamicFile != null || background != null
    val backdrop = LocalBackdropState.current
    val dark = skin.scheme.surface.luminance() < 0.5f

    val blurPercent = skin.backgroundBlurPercent.coerceIn(0, 100)
    val imageColorFilter = remember(skin.backgroundEffects) {
        buildImageEffectsColorFilter(skin.backgroundEffects)
    }

    // 把「背景画在哪、用的什么变换」交给毛玻璃面板：它们按这个框在自己位置采样模糊图。
    val publishGeometry = remember(backdrop, background, blurred) {
        { coords: androidx.compose.ui.layout.LayoutCoordinates ->
            if (backdrop != null) {
                val next = if (background != null && blurred != null) {
                    BackdropFrame(
                        blur = blurred,
                        imageWidth = background.width,
                        imageHeight = background.height,
                        size = coords.size,
                        origin = coords.positionInWindow()
                    )
                } else {
                    null
                }
                if (backdrop.frame != next) backdrop.frame = next
            }
        }
    }

    Box(
        modifier
            .fillMaxSize()
            .onPlaced(publishGeometry)
    ) {
        if (hasVisualBackdrop) {
            val blurMod = if (blurPercent > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Modifier.blur((blurPercent / 100f * 24f).dp)
            } else {
                Modifier
            }

            if (dynamicFile != null) {
                DynamicThemeMedia(
                    file = dynamicFile,
                    geometry = skin.assets.dynamicWallpaperGeometry,
                    modifier = Modifier.fillMaxSize().then(blurMod)
                )
            } else if (background != null) {
                Image(
                    bitmap = background,
                    contentDescription = null,
                    colorFilter = imageColorFilter,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(blurMod)
                        // 独立 RenderNode 缓存整屏静态插画位图，避免前景卡片滚动重绘时反复上传/重录背景
                        .graphicsLayer(),
                    contentScale = ContentScale.Crop
                )
                // API 26–30 无法使用 Modifier.blur：叠加预模糊小图实现平滑模糊效果
                if (blurPercent > 0 && Build.VERSION.SDK_INT < Build.VERSION_CODES.S && blurred != null) {
                    Image(
                        bitmap = blurred,
                        contentDescription = null,
                        colorFilter = imageColorFilter,
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha((blurPercent / 100f).coerceIn(0f, 1f)),
                        contentScale = ContentScale.Crop
                    )
                }
            }

            // 背景压罩：显式指定了 backgroundScrimPercent 时按指定值渲染，否则深色模式按 metrics.backdropScrimDark 压深
            val scrimAlpha = when {
                skin.backgroundScrimPercent != null ->
                    (skin.backgroundScrimPercent / 100f).coerceIn(0f, 0.9f)
                dark -> skin.metrics.backdropScrimDark.coerceIn(0f, 0.9f)
                else -> 0f
            }
            if (scrimAlpha > 0f) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(skin.ext.deep.copy(alpha = scrimAlpha))
                )
            }

            // 顶部渐光：`ext.topGlow` × `metrics.backdropTopGlowAlpha`
            val glow = skin.ext.topGlow
            if (glow.alpha > 0f) {
                val alpha = skin.metrics.backdropTopGlowAlpha.coerceIn(0f, 0.6f)
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0f to glow.copy(alpha = alpha),
                                0.28f to glow.copy(alpha = alpha * 0.35f),
                                1f to Color.Transparent
                            )
                        )
                )
            }
        } else {
            Box(Modifier.fillMaxSize().background(skin.scheme.background))
        }
    }
}
