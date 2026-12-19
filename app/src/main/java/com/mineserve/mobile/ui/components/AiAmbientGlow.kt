package com.mineserve.mobile.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mineserve.ai.api.AiExecutionPhase
import com.mineserve.mobile.ui.theme.Amber
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.LocalSkin
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.SkyAccent
import com.mineserve.mobile.ui.theme.VioletAccent
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * AI 智能体界面的高级、细腻动态背景光晕层。
 *
 * 设计与性能原则：
 * 1. 克制低饱和：取当前主题色系（Indigo / Sky / Mint / Violet）以极低不透明度做多段软径向衰减，
 *    避免刺眼霓虹与廉价感；等待审批或出错时轻柔过渡到暖色提示；
 * 2. 零重组绘制：所有动画值仅在 `drawBehind` 绘制阶段读取，不触发 Compose 重组或重排，
 *    90/120/144Hz 高刷屏与中低端机均能保持帧时间稳定；
 * 3. 生命周期与开关感知：用户关闭开关或页面离开 RESUMED 态时完全不挂载动画，后台零耗电。
 */
@Composable
fun AiAmbientGlowBackdrop(
    enabled: Boolean,
    phase: AiExecutionPhase,
    isBusy: Boolean,
    hasWallpaper: Boolean,
    modifier: Modifier = Modifier
) {
    if (!enabled) return

    // 仅在宿主界面处于 RESUMED 前台态时推进光场动画，切后台或熄屏时自动停帧省电
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            isResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    if (!isResumed) return

    val isDark = LocalSkin.current.isDark

    // 随执行阶段柔和演变的克制光晕主辅色调
    val targetPrimary = when {
        phase == AiExecutionPhase.WaitingApproval -> Amber
        phase == AiExecutionPhase.Error -> Coral
        phase == AiExecutionPhase.RunningTool -> Mint
        else -> Indigo
    }
    val targetSecondary = when {
        phase == AiExecutionPhase.WaitingApproval -> Coral
        phase == AiExecutionPhase.Error -> Amber
        isBusy -> SkyAccent
        else -> VioletAccent
    }
    val targetDock = when {
        phase == AiExecutionPhase.WaitingApproval -> Amber
        phase == AiExecutionPhase.RunningTool -> SkyAccent
        else -> Indigo
    }

    val colorAnimSpec = tween<Color>(durationMillis = 700, easing = FastOutSlowInEasing)
    val primaryColor by animateColorAsState(targetPrimary, colorAnimSpec, label = "aiGlowPrimary")
    val secondaryColor by animateColorAsState(targetSecondary, colorAnimSpec, label = "aiGlowSecondary")
    val dockColor by animateColorAsState(targetDock, colorAnimSpec, label = "aiGlowDock")

    val activityBoost by animateFloatAsState(
        targetValue = if (isBusy || phase == AiExecutionPhase.WaitingApproval) 1.28f else 1.0f,
        animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
        label = "aiGlowActivityBoost"
    )

    // 互质慢周期漂移，让光场呈现出自然无规律的轻呼吸质感
    val infinite = rememberInfiniteTransition(label = "aiAmbientGlow")
    val primaryOrbit = infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 18_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "primaryOrbit"
    )
    val secondaryOrbit = infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 25_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "secondaryOrbit"
    )
    val breathe = infinite.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 6_800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathe"
    )

    val wallpaperDampen = if (hasWallpaper) 0.56f else 1.0f
    val baseAlpha = (if (isDark) 0.145f else 0.095f) * wallpaperDampen

    Spacer(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@drawBehind

                val maxDim = max(w, h)
                val t1 = primaryOrbit.value
                val t2 = secondaryOrbit.value
                val pulse = breathe.value
                val intensity = baseAlpha * activityBoost * pulse

                // 1. 顶部主光场（轻柔悬浮于标题胶囊与状态区之后）
                val c1 = Offset(
                    x = w * (0.76f + 0.11f * cos(t1)),
                    y = h * (0.11f + 0.045f * sin(t1))
                )
                val r1 = maxDim * 0.62f
                drawCircle(
                    brush = Brush.radialGradient(
                        0.0f to primaryColor.copy(alpha = (intensity * 1.08f).coerceAtMost(0.24f)),
                        0.38f to primaryColor.copy(alpha = (intensity * 0.52f).coerceAtMost(0.14f)),
                        0.72f to primaryColor.copy(alpha = (intensity * 0.14f).coerceAtMost(0.05f)),
                        1.0f to Color.Transparent,
                        center = c1,
                        radius = r1
                    ),
                    radius = r1,
                    center = c1
                )

                // 2. 侧上方辅光场（形成克制的冷暖层次过渡）
                val c2 = Offset(
                    x = w * (0.18f + 0.10f * sin(t2)),
                    y = h * (0.24f + 0.055f * cos(t2 * 0.9f))
                )
                val r2 = maxDim * 0.54f
                drawCircle(
                    brush = Brush.radialGradient(
                        0.0f to secondaryColor.copy(alpha = (intensity * 0.86f).coerceAtMost(0.20f)),
                        0.42f to secondaryColor.copy(alpha = (intensity * 0.36f).coerceAtMost(0.10f)),
                        0.76f to secondaryColor.copy(alpha = (intensity * 0.10f).coerceAtMost(0.04f)),
                        1.0f to Color.Transparent,
                        center = c2,
                        radius = r2
                    ),
                    radius = r2,
                    center = c2
                )

                // 3. 底部输入坞柔和托光（对话活跃时轻微亮起，不干扰消息文字对比度）
                val c3 = Offset(
                    x = w * (0.50f + 0.13f * cos(t2 + 1.1f)),
                    y = h * (0.93f + 0.025f * sin(t1 + 0.6f))
                )
                val r3 = max(w * 0.72f, maxDim * 0.42f)
                drawCircle(
                    brush = Brush.radialGradient(
                        0.0f to dockColor.copy(alpha = (intensity * 0.92f).coerceAtMost(0.22f)),
                        0.45f to dockColor.copy(alpha = (intensity * 0.38f).coerceAtMost(0.10f)),
                        0.78f to dockColor.copy(alpha = (intensity * 0.10f).coerceAtMost(0.04f)),
                        1.0f to Color.Transparent,
                        center = c3,
                        radius = r3
                    ),
                    radius = r3,
                    center = c3
                )
            }
    )
}
