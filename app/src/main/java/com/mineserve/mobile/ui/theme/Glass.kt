package com.mineserve.mobile.ui.theme

import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 毛玻璃开关（运行时全局状态）。
 *
 * 取值由 [MineServeMobileTheme] 在树顶下发，规则见 `SkinRepository`：
 * 用户手动设置优先，没设过则跟随「是否启用主题包」——主题包有整屏插图，
 * 玻璃后面才有东西可模糊；默认配色是纯色底，开了也只是把白色稀释。
 */
val LocalGlassEnabled = compositionLocalOf { false }

/**
 * 背景（[com.mineserve.mobile.ui.components.SkinBackdrop]）的几何信息。
 *
 * 毛玻璃要「模糊真正在面板背后的那部分画面」，就必须知道两件事：背景被画到了哪里、
 * 用的什么变换（`ContentScale.Crop`），以及面板自己落在屏幕的哪个位置。
 */
@Immutable
data class BackdropFrame(
    /** 预模糊的小图（见 `SkinRuntime.blurDownscale`）。 */
    val blur: ImageBitmap,
    /** 原图尺寸，用来复刻 Crop 的缩放/裁切量。 */
    val imageWidth: Int,
    val imageHeight: Int,
    /** 背景在窗口里的绘制区域。 */
    val size: IntSize,
    /** 背景左上角在窗口坐标系里的位置（状态栏/导航栏偏移都算在内）。 */
    val origin: Offset
)

/**
 * 背景几何的持有者：由 `McApp` 创建并下发，`SkinBackdrop` 在排版后写入。
 *
 * 写成可变状态而不是参数，是为了让面板只在**绘制阶段**读它 —— 滚动时位置变化只触发
 * 重绘（一次纹理采样），不会引起重组。
 */
class BackdropState {
    var frame by mutableStateOf<BackdropFrame?>(null)
}

/** 没有背景图（纯色底）时为 null：此时毛玻璃退化成半透明着色，与「无内容可模糊」一致。 */
val LocalBackdropState = compositionLocalOf<BackdropState?> { null }

/**
 * 毛玻璃面板：**真实模糊背景** + 半透明着色 + 1px 高光边。
 *
 * 实现要点（为什么不用 `Modifier.blur` / RenderEffect / Haze）：
 * - `Modifier.blur` 模糊的是控件**自己画的内容**，不是它背后的画面，做不出磨砂玻璃；
 *   RenderEffect 需 API 31+，本工程 minSdk 26，且逐面板实时模糊在滚动时会持续占用 GPU；
 * - Haze 等库在 API ≤30 上只能退化成半透明色块（正是「没效果」的那种），
 *   开启其 RenderScript 兜底又要后台线程逐帧卷积，老机器反而更卡；
 * - 本工程的背景是**一张静态插画**，所以模糊只需在切主题时算一次（缩到 1/18 再由绘制放大），
 *   面板按位置采样 → 效果与实时模糊一致，开销等于画一个色块，任何 API 都能跑。
 *
 * [enabled] 为 false 时原样返回 [this]，不增加任何绘制与布局节点。
 */
@Composable
fun Modifier.frostedGlass(
    shape: Shape,
    enabled: Boolean = LocalGlassEnabled.current,
    /** 玻璃着色（叠在模糊背景上的那层薄雾），默认取主题玻璃令牌。 */
    tint: Color? = null,
    /** 是否画 1px 高光边。控件自己已有描边（如 OutlinedButton）时传 false，避免两条线。 */
    withRim: Boolean = true
): Modifier {
    if (!enabled) return this

    val backdrop = LocalBackdropState.current
    val skin = LocalSkin.current
    val skinExt = skin.ext
    val hasBackdrop = skin.assets.background != null
    val isDark = skin.isDark
    val cardAlpha = skin.cardAlpha.coerceIn(0.35f, 1f)
    // 有背景图时在预模糊底图上叠加平衡雾面：既能清晰透出背后色彩光晕，又能保证任意用户照片下的文字高可读性；
    // 若用户/主题指定了 cardAlpha < 1f，按比例柔和调节雾面浓度。
    val baseGlassAlpha = if (hasBackdrop) {
        if (isDark) 0.56f else 0.58f
    } else {
        if (isDark) 0.68f else 0.76f
    }
    val effectiveGlassAlpha = (baseGlassAlpha * cardAlpha).coerceIn(0.24f, 0.92f)
    val glassTint = tint ?: skinExt.glassTop.copy(alpha = effectiveGlassAlpha)
    val rimColor = if (hasBackdrop) {
        if (isDark) skinExt.glassRim.copy(alpha = 0.24f) else skinExt.glassRim.copy(alpha = 0.68f)
    } else {
        if (isDark) skinExt.glassRim.copy(alpha = 0.16f) else skinExt.cardRim.copy(alpha = 0.80f)
    }

    val clipped = if (shape == RectangleShape) clipToBounds() else clip(shape)
    var result = clipped
        .then(FrostedGlassElement(backdrop = backdrop, glassTint = glassTint))
    if (withRim) result = result.border(1.dp, rimColor, shape)
    return result
}

private data class FrostedGlassElement(
    val backdrop: BackdropState?,
    val glassTint: Color
) : ModifierNodeElement<FrostedGlassNode>() {
    override fun create() = FrostedGlassNode(backdrop, glassTint)
    override fun update(node: FrostedGlassNode) {
        val changed = node.backdrop !== backdrop || node.glassTint != glassTint
        node.backdrop = backdrop
        node.glassTint = glassTint
        if (changed) node.invalidateDraw()
    }
    override fun InspectorInfo.inspectableProperties() {
        name = "frostedGlass"
        properties["glassTint"] = glassTint
    }
}

private class FrostedGlassNode(
    var backdrop: BackdropState?,
    var glassTint: Color
) : Modifier.Node(), DrawModifierNode, LayoutAwareModifierNode {
    private var originInWindow: Offset = Offset.Zero
    private var cachedFrame: BackdropFrame? = null
    private var cachedDstSize: IntSize = IntSize.Zero
    private var cachedCropOffset: IntOffset = IntOffset.Zero

    override fun onPlaced(coordinates: LayoutCoordinates) {
        val next = coordinates.positionInWindow()
        if (next != originInWindow) {
            originInWindow = next
            // 纯色主题或无背景图时无需在滚动期间每帧重绘模糊层
            if (backdrop?.frame != null) {
                invalidateDraw()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        val frame = backdrop?.frame
        if (frame != null) {
            if (frame !== cachedFrame) {
                val scale = max(
                    frame.size.width / frame.imageWidth.toFloat(),
                    frame.size.height / frame.imageHeight.toFloat()
                )
                val dstWidth = (frame.imageWidth * scale).roundToInt()
                val dstHeight = (frame.imageHeight * scale).roundToInt()
                val cropX = ((frame.size.width - dstWidth) / 2f).roundToInt()
                val cropY = ((frame.size.height - dstHeight) / 2f).roundToInt()
                cachedDstSize = IntSize(dstWidth, dstHeight)
                cachedCropOffset = IntOffset(cropX, cropY)
                cachedFrame = frame
            }
            val local = originInWindow - frame.origin
            translate(-local.x, -local.y) {
                drawImage(
                    image = frame.blur,
                    dstOffset = cachedCropOffset,
                    dstSize = cachedDstSize,
                    filterQuality = FilterQuality.Low
                )
            }
        }
        drawRect(glassTint)
        drawContent()
    }
}
