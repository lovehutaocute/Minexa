package com.mineserve.mobile.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Minimize
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.mineserve.ai.api.AiExecutionPhase
import com.mineserve.mobile.R
import com.mineserve.mobile.ai.AiExecutionSnapshotMapper
import com.mineserve.mobile.ai.AiLiveExecutionSnapshot
import com.mineserve.mobile.ai.InAppUiController
import com.mineserve.mobile.ui.theme.Amber
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.FieldBg
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.LocalGlassEnabled
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.Muted
import com.mineserve.mobile.ui.theme.SkyAccent
import com.mineserve.mobile.ui.theme.frostedGlass
import com.mineserve.mobile.ui.theme.pressScale
import com.mineserve.mobile.ui.theme.rememberTickHaptic
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private enum class InAppOverlayMode {
    /** 迷你圆形进度徽章：极小面积，最大限度避免遮挡底层界面。 */
    Orb,
    /** 默认紧凑状态胶囊：清晰显示阶段、当前操作与步数进度细条。 */
    Compact,
    /** 展开详情卡片：展示完整耗时、步骤进度、工具详情与快捷操作。 */
    Expanded
}

/**
 * 重新设计的应用内 AI 执行悬浮 UI（零系统权限，仅在非 AI 对话页展示）：
 * - 三态切换（迷你浮球 / 紧凑胶囊 / 展开详情卡），显著减少对正常界面的遮挡；
 * - 支持全屏范围内自由拖动避让，自动约束在可视安全区内；
 * - 清晰呈现 AI 当前阶段、步骤进度条、操作内容、后台任务进度及实时耗时；
 * - 保留 [InAppUiController.AI_UI_OVERLAY_TAG] 语义标签，确保 UI 自动化工具不会误触自身悬浮条。
 */
@Composable
fun InAppAiExecutionOverlay(
    snapshot: AiLiveExecutionSnapshot,
    isOnAiScreen: Boolean,
    onOpenAiScreen: () -> Unit,
    onStopRun: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tickHaptic = rememberTickHaptic()
    val glassEnabled = LocalGlassEnabled.current
    val density = LocalDensity.current

    // 记录「本页外可见期间刚完成/结束」的短时结果提示，让用户无需切回对话页即可获知任务结果
    var seenRunningOutsideAi by remember { mutableStateOf(false) }
    var showTerminalToast by remember { mutableStateOf(false) }

    LaunchedEffect(snapshot.isRunningOrWaiting, isOnAiScreen, snapshot.phase) {
        if (isOnAiScreen) {
            seenRunningOutsideAi = false
            showTerminalToast = false
        } else if (snapshot.isRunningOrWaiting) {
            seenRunningOutsideAi = true
            showTerminalToast = false
        } else if (seenRunningOutsideAi) {
            seenRunningOutsideAi = false
            showTerminalToast = true
            delay(4_000L)
            showTerminalToast = false
        }
    }

    val visible = !isOnAiScreen && (snapshot.isRunningOrWaiting || showTerminalToast)

    var mode by remember { mutableStateOf(InAppOverlayMode.Compact) }
    // 等待高危审批时自动确保从迷你浮球回到胶囊，避免漏看审批提示
    LaunchedEffect(snapshot.requiresApproval) {
        if (snapshot.requiresApproval && mode == InAppOverlayMode.Orb) {
            mode = InAppOverlayMode.Compact
        }
    }
    LaunchedEffect(visible) {
        if (!visible) {
            mode = InAppOverlayMode.Compact
        }
    }

    // 实时耗时（仅在可见且执行中每秒递增，隐藏后自动停止协程）
    var nowMs by remember(snapshot.startedAtMs) { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(visible, snapshot.isBusy, snapshot.startedAtMs) {
        if (visible && snapshot.isBusy && snapshot.startedAtMs > 0L) {
            while (true) {
                nowMs = System.currentTimeMillis()
                delay(1000L)
            }
        }
    }
    val elapsedLabel = remember(snapshot.startedAtMs, nowMs, snapshot.isBusy) {
        if (snapshot.isBusy && snapshot.startedAtMs > 0L) {
            AiExecutionSnapshotMapper.formatElapsed(snapshot.startedAtMs, nowMs)
        } else ""
    }

    val accent = when {
        snapshot.requiresApproval -> Amber
        snapshot.phase == AiExecutionPhase.Error -> Coral
        snapshot.phase == AiExecutionPhase.RunningTool -> Mint
        !snapshot.isRunningOrWaiting && snapshot.phase == AiExecutionPhase.Idle -> Mint
        else -> Indigo
    }

    // 自由拖动偏移量（以默认锚点 TopEnd 为原点）
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var overlaySize by remember { mutableStateOf(IntSize.Zero) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .zIndex(22f)
            .semantics { testTag = InAppUiController.AI_UI_OVERLAY_TAG }
    ) {
        val maxW = with(density) { maxWidth.toPx() }
        val maxH = with(density) { maxHeight.toPx() }
        val edgePadPx = with(density) { 12.dp.toPx() }
        val topAnchorPx = with(density) { 8.dp.toPx() }

        // 容器尺寸或形态变更后自动把偏移量夹回屏幕安全区
        val minOffsetX = -(maxW - overlaySize.width - edgePadPx * 2f).coerceAtLeast(0f)
        val maxOffsetX = 0f
        val minOffsetY = 0f
        val maxOffsetY = (maxH - overlaySize.height - topAnchorPx - edgePadPx).coerceAtLeast(0f)

        val clampedX = offsetX.coerceIn(minOffsetX, maxOffsetX)
        val clampedY = offsetY.coerceIn(minOffsetY, maxOffsetY)
        if (clampedX != offsetX) offsetX = clampedX
        if (clampedY != offsetY) offsetY = clampedY

        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(180)) +
                slideInVertically(tween(220, easing = FastOutSlowInEasing)) { -it / 2 } +
                scaleIn(tween(220), initialScale = 0.92f),
            exit = fadeOut(tween(150)) +
                slideOutVertically(tween(180)) { -it / 2 } +
                scaleOut(tween(160), targetScale = 0.92f),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 8.dp, end = 12.dp, start = 56.dp)
                .offset { IntOffset(clampedX.roundToInt(), clampedY.roundToInt()) }
                .onSizeChanged { overlaySize = it }
                .pointerInput(maxW, maxH) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        val minX = -(maxW - overlaySize.width - edgePadPx * 2f).coerceAtLeast(0f)
                        val maxY = (maxH - overlaySize.height - topAnchorPx - edgePadPx).coerceAtLeast(0f)
                        offsetX = (offsetX + dragAmount.x).coerceIn(minX, 0f)
                        offsetY = (offsetY + dragAmount.y).coerceIn(0f, maxY)
                    }
                }
        ) {
            val surfaceBase = MaterialTheme.colorScheme.surface.copy(alpha = if (glassEnabled) 0.78f else 0.97f)
            val cardTint = accent.copy(alpha = 0.08f).compositeOver(surfaceBase)
            val targetProgress = snapshot.stepProgressFraction
            val animProgress by animateFloatAsState(
                targetValue = targetProgress ?: 0f,
                animationSpec = tween(320),
                label = "inAppOverlayProgress"
            )

            AnimatedContent(
                targetState = mode,
                transitionSpec = {
                    (fadeIn(tween(160)) + scaleIn(tween(180), initialScale = 0.94f))
                        .togetherWith(fadeOut(tween(120)) + scaleOut(tween(140), targetScale = 0.94f))
                },
                label = "inAppAiOverlayMode"
            ) { currentMode ->
                when (currentMode) {
                    InAppOverlayMode.Orb -> {
                        FloatingAiOrb(
                            snapshot = snapshot,
                            accent = accent,
                            progress = targetProgress?.let { animProgress },
                            glassEnabled = glassEnabled,
                            tint = cardTint,
                            onClick = {
                                tickHaptic()
                                mode = InAppOverlayMode.Compact
                            }
                        )
                    }

                    InAppOverlayMode.Compact -> {
                        FloatingAiCompactPill(
                            snapshot = snapshot,
                            accent = accent,
                            progress = targetProgress?.let { animProgress },
                            glassEnabled = glassEnabled,
                            tint = cardTint,
                            onExpand = {
                                tickHaptic()
                                mode = InAppOverlayMode.Expanded
                            },
                            onMinimize = {
                                tickHaptic()
                                mode = InAppOverlayMode.Orb
                            },
                            onOpenChat = {
                                tickHaptic()
                                showTerminalToast = false
                                onOpenAiScreen()
                            }
                        )
                    }

                    InAppOverlayMode.Expanded -> {
                        FloatingAiExpandedCard(
                            snapshot = snapshot,
                            accent = accent,
                            elapsedLabel = elapsedLabel,
                            progress = targetProgress?.let { animProgress },
                            glassEnabled = glassEnabled,
                            tint = cardTint,
                            onCollapse = {
                                tickHaptic()
                                mode = InAppOverlayMode.Compact
                            },
                            onMinimize = {
                                tickHaptic()
                                mode = InAppOverlayMode.Orb
                            },
                            onOpenChat = {
                                tickHaptic()
                                showTerminalToast = false
                                onOpenAiScreen()
                            },
                            onStop = {
                                tickHaptic()
                                onStopRun()
                            },
                            onDismissToast = {
                                tickHaptic()
                                showTerminalToast = false
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingAiOrb(
    snapshot: AiLiveExecutionSnapshot,
    accent: Color,
    progress: Float?,
    glassEnabled: Boolean,
    tint: Color,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (glassEnabled) Color.Transparent else tint,
        shadowElevation = if (glassEnabled) 0.dp else 8.dp,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = Modifier
            .size(44.dp)
            .pressScale(0.93f)
            .overlayChrome(CircleShape, glassEnabled, tint)
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (snapshot.isBusy && !snapshot.requiresApproval) {
                if (progress != null) {
                    CircularProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.size(34.dp),
                        strokeWidth = 2.4.dp,
                        color = accent,
                        trackColor = accent.copy(alpha = 0.16f)
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(34.dp),
                        strokeWidth = 2.4.dp,
                        color = accent,
                        trackColor = accent.copy(alpha = 0.16f)
                    )
                }
            }
            Icon(
                painter = painterResource(R.drawable.ic_minexa_ai_glyph),
                contentDescription = "展开 AI 状态",
                tint = accent,
                modifier = Modifier.size(16.dp)
            )
            if (snapshot.stepBadgeText.isNotEmpty() && snapshot.isBusy) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 2.dp)
                        .clip(CircleShape)
                        .background(accent)
                        .padding(horizontal = 4.dp)
                ) {
                    Text(
                        text = snapshot.currentStep.toString(),
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        lineHeight = 9.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun FloatingAiCompactPill(
    snapshot: AiLiveExecutionSnapshot,
    accent: Color,
    progress: Float?,
    glassEnabled: Boolean,
    tint: Color,
    onExpand: () -> Unit,
    onMinimize: () -> Unit,
    onOpenChat: () -> Unit
) {
    val pillShape = RoundedCornerShape(20.dp)
    val borderBrush = Brush.horizontalGradient(
        listOf(accent.copy(alpha = 0.46f), SkyAccent.copy(alpha = 0.30f), accent.copy(alpha = 0.40f))
    )
    Surface(
        shape = pillShape,
        color = if (glassEnabled) Color.Transparent else tint,
        shadowElevation = if (glassEnabled) 0.dp else 8.dp,
        border = BorderStroke(1.dp, borderBrush),
        modifier = Modifier
            .widthIn(min = 186.dp, max = 286.dp)
            .overlayChrome(pillShape, glassEnabled, tint)
            .clip(pillShape)
            .clickable(onClick = onExpand)
    ) {
        Column(modifier = Modifier.animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))) {
            Row(
                modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                // 左侧状态徽标
                StatusLeadingBadge(snapshot = snapshot, accent = accent)

                // 中间单行信息：阶段 + 操作内容
                Column(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = snapshot.phaseLabel.ifBlank { "AI 运行中" },
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = accent,
                            maxLines = 1
                        )
                        if (snapshot.stepBadgeText.isNotEmpty() && snapshot.isRunningOrWaiting) {
                            Text(
                                text = snapshot.stepBadgeText,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Muted,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                maxLines = 1
                            )
                        }
                    }
                    Text(
                        text = snapshot.operationHeadline,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // 右侧紧凑操作：进入对话 / 最小化浮球 / 展开详情
                if (!snapshot.isRunningOrWaiting) {
                    IconButton(
                        onClick = onOpenChat,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Outlined.OpenInNew,
                            contentDescription = "查看结果",
                            tint = accent,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                } else {
                    IconButton(
                        onClick = onMinimize,
                        modifier = Modifier.size(26.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Minimize,
                            contentDescription = "缩成迷你浮球",
                            tint = Muted,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    Icon(
                        Icons.Outlined.ExpandMore,
                        contentDescription = "展开详情",
                        tint = Muted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            // 底部 2dp 精致进度细条
            if (snapshot.isBusy && !snapshot.requiresApproval) {
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = accent,
                        trackColor = accent.copy(alpha = 0.14f)
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = accent,
                        trackColor = accent.copy(alpha = 0.14f)
                    )
                }
            }
        }
    }
}

@Composable
private fun FloatingAiExpandedCard(
    snapshot: AiLiveExecutionSnapshot,
    accent: Color,
    elapsedLabel: String,
    progress: Float?,
    glassEnabled: Boolean,
    tint: Color,
    onCollapse: () -> Unit,
    onMinimize: () -> Unit,
    onOpenChat: () -> Unit,
    onStop: () -> Unit,
    onDismissToast: () -> Unit
) {
    val cardShape = RoundedCornerShape(18.dp)
    Surface(
        shape = cardShape,
        color = if (glassEnabled) Color.Transparent else tint,
        shadowElevation = if (glassEnabled) 0.dp else 10.dp,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.42f)),
        modifier = Modifier
            .widthIn(min = 256.dp, max = 324.dp)
            .overlayChrome(cardShape, glassEnabled, tint)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // 1. 头部：状态徽章 + 步数/耗时 + 收起/最小化
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StatusLeadingBadge(snapshot = snapshot, accent = accent)
                Text(
                    text = snapshot.phaseLabel.ifBlank { "AI 智能体" },
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.14f))
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                )
                if (snapshot.stepBadgeText.isNotEmpty()) {
                    Text(
                        text = "第 ${snapshot.stepBadgeText} 步",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = Muted,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
                if (elapsedLabel.isNotEmpty()) {
                    Text(
                        text = "· $elapsedLabel",
                        fontSize = 11.sp,
                        color = Muted,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
                Spacer(Modifier.weight(1f))
                if (snapshot.isRunningOrWaiting) {
                    IconButton(onClick = onMinimize, modifier = Modifier.size(26.dp)) {
                        Icon(Icons.Outlined.Minimize, "缩成浮球", tint = Muted, modifier = Modifier.size(15.dp))
                    }
                    IconButton(onClick = onCollapse, modifier = Modifier.size(26.dp)) {
                        Icon(Icons.Outlined.ExpandLess, "收起为胶囊", tint = Muted, modifier = Modifier.size(17.dp))
                    }
                } else {
                    IconButton(onClick = onDismissToast, modifier = Modifier.size(26.dp)) {
                        Icon(Icons.Outlined.Close, "关闭提示", tint = Muted, modifier = Modifier.size(16.dp))
                    }
                }
            }

            // 2. 当前操作内容与实时进度详情
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(McShape.Small)
                    .background(FieldBg.copy(alpha = 0.52f))
                    .border(0.8.dp, Line.copy(alpha = 0.36f), McShape.Small)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = snapshot.operationHeadline,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = snapshot.operationSubtitle
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        fontSize = 11.5.sp,
                        color = if (snapshot.requiresApproval) Coral else Muted,
                        lineHeight = 16.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // 3. 进度条（活跃执行期间）
            if (snapshot.isBusy && !snapshot.requiresApproval) {
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(CircleShape),
                        color = accent,
                        trackColor = accent.copy(alpha = 0.16f)
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(CircleShape),
                        color = accent,
                        trackColor = accent.copy(alpha = 0.16f)
                    )
                }
            }

            // 4. 底部操作按钮行
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = onOpenChat,
                    shape = CircleShape,
                    color = IndigoSoft.copy(alpha = 0.78f),
                    border = BorderStroke(1.dp, Indigo.copy(alpha = 0.30f)),
                    modifier = Modifier
                        .weight(1f)
                        .pressScale(0.96f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_minexa_ai_glyph),
                            contentDescription = null,
                            tint = Indigo,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (snapshot.requiresApproval) "前往处理" else "进入对话",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Indigo
                        )
                    }
                }
                if (snapshot.isRunningOrWaiting) {
                    Surface(
                        onClick = onStop,
                        shape = CircleShape,
                        color = Coral.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, Coral.copy(alpha = 0.32f)),
                        modifier = Modifier.pressScale(0.95f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Outlined.Stop, null, tint = Coral, modifier = Modifier.size(14.dp))
                            Text("停止", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Coral)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusLeadingBadge(
    snapshot: AiLiveExecutionSnapshot,
    accent: Color
) {
    when {
        snapshot.requiresApproval -> {
            Icon(
                imageVector = Icons.Outlined.Security,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(16.dp)
            )
        }
        snapshot.isBusy -> {
            val pulse = rememberInfiniteTransition(label = "aiStatusPulse").animateFloat(
                initialValue = 0.45f,
                targetValue = 1.0f,
                animationSpec = infiniteRepeatable(
                    animation = tween(900, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "pulseAlpha"
            )
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(18.dp)) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = accent,
                    trackColor = accent.copy(alpha = 0.18f)
                )
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .alpha(pulse.value)
                        .clip(CircleShape)
                        .background(accent)
                )
            }
        }
        snapshot.phase == AiExecutionPhase.Error -> {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = Coral,
                modifier = Modifier.size(16.dp)
            )
        }
        else -> {
            Icon(
                imageVector = Icons.Outlined.CheckCircle,
                contentDescription = null,
                tint = Mint,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun Modifier.overlayChrome(
    shape: Shape,
    glassEnabled: Boolean,
    tint: Color
): Modifier = if (glassEnabled) {
    this.frostedGlass(
        shape = shape,
        enabled = true,
        tint = tint,
        withRim = false
    )
} else {
    this
}
