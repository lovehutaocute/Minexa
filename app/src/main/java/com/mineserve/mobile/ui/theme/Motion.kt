package com.mineserve.mobile.ui.theme

import android.view.HapticFeedbackConstants
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 全局动效令牌（2026-11 UI 动效层）。
 *
 * 取值参照 Material 3 Motion 规范的「快速离开 / 缓慢进入」组合，但整体压短一档：
 * 本应用是工具型界面，动效只需要「交代变化发生」而不需要抢戏；低速设备上更短的
 * 动画意味着更少的双页同屏时间（页面切换动画期间新旧两页同时在组合里）。
 *
 * 用法约定：
 * - 微交互（按压、开关、Tab 高亮）：[DurationPress] 档；
 * - 内容切换（Tab 内容、折叠展开）：[DurationMedium] 档；
 * - 页面级切换（导航入栈出栈）：[DurationPage] 档。
 * 同一语义只用一档，避免相邻交互一个 120ms 一个 400ms 的节奏错乱。
 */
object McMotion {
    /** 按压反馈、小控件状态变化的时长（ms）。 */
    const val DurationPress = 120

    /** Tab 内容切换、折叠展开等中观动效（ms）。 */
    const val DurationMedium = 220

    /** 页面级导航动效（ms）。出屏侧更短（[DurationPageExit]）保证跟手感。 */
    const val DurationPage = 280
    const val DurationPageExit = 200

    /** 缓入缓出：内容切换、页面切换的主缓动。 */
    val StandardEasing = FastOutSlowInEasing

    /** 快出缓入：按压回弹等「先响应后落定」的微交互。 */
    val DecelerateEasing = LinearOutSlowInEasing
}

/**
 * 按压缩放反馈：按下时整体缩到 [pressedScale]，松手弹回。
 *
 * 为什么单独用 pointerInput 探测按压而不是共享 interactionSource：
 * - 调用点都是既有的 `Box + clickable` 结构，改成「自建 interactionSource + 传参」
 *   需要动每个调用点的 clickable 签名，侵入太大；
 * - 这里只**观察**手势不消费事件（requireUnconsumed = false 且不 consume），
 *   与 clickable 的 ripple 互不干扰，滚动手势也照常由父层接管。
 *
 * 缩放画在 graphicsLayer 里：不触发布局、不引起兄弟元素重排，低端机开销可忽略。
 * 配合 [McMotion.DurationPress] 的 spring，按下「即陷」、松手「轻弹」，给纯色块
 * 按钮补上默认 ripple 之外的实体感。
 *
 * 用在「整块即按钮」的高频控件上（分段胶囊、行内动作、悬浮返回键），
 * 不要铺到列表行等大面积内容上——大面积缩放在滚动中容易诱发晕动不适。
 */
fun Modifier.pressScale(
    pressedScale: Float = 0.96f,
    enabled: Boolean = true
): Modifier = if (!enabled) this else this then PressScaleElement(pressedScale)

private data class PressScaleElement(
    val pressedScale: Float
) : ModifierNodeElement<PressScaleNode>() {
    override fun create() = PressScaleNode(pressedScale)
    override fun update(node: PressScaleNode) {
        node.pressedScale = pressedScale
    }
    override fun InspectorInfo.inspectableProperties() {
        name = "pressScale"
        properties["pressedScale"] = pressedScale
    }
}

internal class PressScaleNode(
    var pressedScale: Float
) : DelegatingNode(), LayoutModifierNode, PointerInputModifierNode {
    private val scale = Animatable(1f)
    private var animJob: Job? = null
    private val springSpec = spring<Float>(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = 900f
    )

    private val pointerInputNode = delegate(SuspendingPointerInputModifierNode {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            // 延后一小段再开始缩放：手指落在列表项上直接上下滑动时，越过滑动阈值就会被
            // waitForUpOrCancellation() 取消，避免起手瞬间先缩一下再弹回的微小抖动感。
            animJob?.cancel()
            val pending = if (isAttached) {
                coroutineScope.launch {
                    delay(48)
                    scale.animateTo(pressedScale, springSpec)
                }
            } else {
                null
            }
            animJob = pending
            waitForUpOrCancellation()
            pending?.cancel()
            if (scale.value != 1f || scale.targetValue != 1f) {
                animateTo(1f)
            }
        }
    })

    internal fun animateTo(target: Float) {
        animJob?.cancel()
        animJob = null
        // 节点因点击退场（页面切换、弹窗关闭、列表移除）后，Compose 的 HitPathTracker 会在下一次
        // 触摸事件中执行 removeDetachedPointerInputNodes -> dispatchCancel -> onCancelPointerInput。
        // 此时节点已解绑（isAttached == false，owner 为 null），读取 coroutineScope 会触发
        // IllegalStateException("This node does not have an owner.")。
        if (!isAttached) return
        animJob = coroutineScope.launch {
            scale.animateTo(target, springSpec)
        }
    }

    override fun onAttach() {
        super.onAttach()
        if (scale.value != 1f || scale.targetValue != 1f) {
            animJob?.cancel()
            animJob = coroutineScope.launch {
                scale.snapTo(1f)
            }
        }
    }

    override fun onDetach() {
        animJob?.cancel()
        animJob = null
        super.onDetach()
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                val s = scale.value
                scaleX = s
                scaleY = s
            }
        }
    }

    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize
    ) {
        pointerInputNode.onPointerEvent(pointerEvent, pass, bounds)
    }

    override fun onCancelPointerInput() {
        pointerInputNode.onCancelPointerInput()
        if (!isAttached) {
            animJob?.cancel()
            animJob = null
            return
        }
        if (scale.targetValue != 1f || scale.value != 1f) animateTo(1f)
    }
}

/**
 * 轻触觉反馈：关键操作（导航切换、确认删除、开关切换）给一次系统级轻震。
 *
 * 用 VIRTUAL_KEY（各 ROM 都映射为「轻点」强度），不依赖 Compose 版本的
 * HapticFeedbackType 扩展；无振动器的设备自动静默，无需调用方判断。
 * 面向未来的 API 已由 View 层自动处理（API 30+ 的语义不变），不做版本分支。
 */
@androidx.compose.runtime.Composable
fun rememberTickHaptic(): () -> Unit {
    val view = LocalView.current
    return remember {
        {
            view.performHapticFeedback(
                HapticFeedbackConstants.VIRTUAL_KEY
            )
        }
    }
}
