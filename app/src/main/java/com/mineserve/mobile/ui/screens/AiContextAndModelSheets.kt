package com.mineserve.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.R
import com.mineserve.ai.api.AiAgentSettings
import com.mineserve.ai.api.AiContextSnapshot
import com.mineserve.ai.api.AiMessageRole
import com.mineserve.ai.api.AiProtocol
import com.mineserve.ai.api.AiProviderProfile
import com.mineserve.mobile.ui.CardHeaderRow
import com.mineserve.mobile.ui.McSurfaceCard
import com.mineserve.mobile.ui.McSwitch
import com.mineserve.mobile.ui.MonospaceCodeWell
import com.mineserve.mobile.ui.StatusDotPill
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.theme.Amber
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.DarkTerminalPalette
import com.mineserve.mobile.ui.theme.FieldBg
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.McIcon
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.Muted
import com.mineserve.mobile.ui.theme.SkyAccent
import com.mineserve.mobile.ui.theme.VioletAccent
import java.util.Locale
import kotlin.math.roundToInt

internal fun formatTokenCount(tokens: Long): String = when {
    tokens >= 1_000_000L -> String.format(Locale.US, "%.2fM", tokens / 1_000_000.0)
    tokens >= 10_000L -> String.format(Locale.US, "%.1fK", tokens / 1_000.0)
    tokens >= 1_000L -> String.format(Locale.US, "%.2fK", tokens / 1_000.0)
    else -> tokens.toString()
}

internal fun formatCharCount(chars: Int): String = when {
    chars >= 10_000 -> String.format(Locale.US, "%.1fK 字", chars / 1000.0)
    chars >= 1_000 -> String.format(Locale.US, "%.2fK 字", chars / 1000.0)
    else -> "$chars 字"
}

@Composable
internal fun contextUsageColor(percent: Int): Color = when {
    percent >= 85 -> Coral
    percent >= 65 -> Amber
    else -> Indigo
}

/**
 * 上下文查看、Token 用量统计与一键压缩上下文面板。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun AiContextSheet(
    snapshot: AiContextSnapshot,
    settings: AiAgentSettings,
    isBusy: Boolean,
    isCompacting: Boolean,
    hasActiveModel: Boolean,
    onRefresh: () -> Unit,
    onUpdateBudget: (Int) -> Unit,
    onUpdateAutoCompact: (enabled: Boolean, thresholdPercent: Int, useLlm: Boolean) -> Unit,
    onCompact: (focusHint: String, localOnly: Boolean) -> Unit,
    onUndoCompaction: () -> Unit,
    onResetToolGroups: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val screenHeightDp = LocalConfiguration.current.screenHeightDp
    var focusHint by remember { mutableStateOf("") }
    var expandSummary by remember { mutableStateOf(false) }
    var expandSysPrompt by remember { mutableStateOf(false) }
    var expandMessages by remember { mutableStateOf(false) }

    val usagePct = if (snapshot.charBudget > 0) {
        ((snapshot.effectiveTotalChars.toLong() * 100L) / snapshot.charBudget).toInt().coerceIn(0, 100)
    } else 0
    val accent = contextUsageColor(usagePct)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height((screenHeightDp * 0.84f).dp)
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = McSpacing.Page),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("上下文与 Token 用量", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = "实时统计当前发送给模型的上下文结构与 Token 消耗",
                        fontSize = 11.sp,
                        color = Muted
                    )
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Outlined.Refresh, "刷新统计", tint = Indigo, modifier = Modifier.size(18.dp))
                }
                TextButton(onClick = onDismiss) {
                    Text("完成", fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(Modifier.height(6.dp))
            HorizontalDivider(color = Line.copy(alpha = 0.35f))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // ── 1. Token 与预算占用总览 ──────────────────────────
                TonalSurfaceCard {
                    CardHeaderRow(
                        icon = Icons.Outlined.DataUsage,
                        iconBg = accent.copy(alpha = 0.14f),
                        iconTint = accent,
                        title = "Token 与上下文预算",
                        trailing = {
                            StatusDotPill(
                                text = "占用 $usagePct%",
                                color = accent,
                                showDot = false
                            )
                        }
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val currentCtxLabel = if (snapshot.lastPromptTokens > 0L) {
                            formatTokenCount(snapshot.lastPromptTokens)
                        } else {
                            "≈${formatTokenCount(snapshot.estimatedTokens)}"
                        }
                        ContextMetricTile(
                            label = if (snapshot.lastPromptTokens > 0L) "当前上下文(实测)" else "当前上下文(估算)",
                            value = "$currentCtxLabel tok",
                            modifier = Modifier.weight(1f)
                        )
                        ContextMetricTile(
                            label = "累计输入",
                            value = formatTokenCount(snapshot.totalInputTokens),
                            modifier = Modifier.weight(1f)
                        )
                        ContextMetricTile(
                            label = "累计输出",
                            value = formatTokenCount(snapshot.totalOutputTokens),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "有效上下文：${formatCharCount(snapshot.effectiveTotalChars)} / ${formatCharCount(snapshot.charBudget)}",
                            fontSize = 11.sp,
                            color = Muted
                        )
                        Text(
                            text = "活跃 ${snapshot.activeMessageCount}/${snapshot.totalMessageCount} 条",
                            fontSize = 11.sp,
                            color = accent,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Spacer(Modifier.height(5.dp))
                    LinearProgressIndicator(
                        progress = { (usagePct / 100f).coerceIn(0f, 1f) },
                        color = accent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(McShape.Small)
                    )
                    if (snapshot.autoTruncated) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "提示：历史内容已超过字符预算，发送时已自动触发早期裁剪；可调大上下文上限或压缩上下文以保留完整语义。",
                            fontSize = 11.sp,
                            color = Coral,
                            lineHeight = 15.sp
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = Line.copy(alpha = 0.35f))
                    Spacer(Modifier.height(8.dp))

                    val budgetChars = settings.contextCharBudget.coerceIn(32_000, 512_000)
                    val budgetK = budgetChars / 1000
                    val approxTokK = (budgetChars / 3000).coerceAtLeast(1)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("上下文容量上限", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${budgetK}K 字符（≈${approxTokK}K tok）",
                            fontSize = 11.sp,
                            color = Indigo,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf(
                            48_000 to "48K",
                            128_000 to "128K 推荐",
                            256_000 to "256K",
                            512_000 to "512K"
                        ).forEach { (presetVal, label) ->
                            FilterChip(
                                selected = budgetChars == presetVal,
                                onClick = { onUpdateBudget(presetVal) },
                                label = { Text(label, fontSize = 11.sp) }
                            )
                        }
                    }
                    Slider(
                        value = budgetChars.toFloat(),
                        onValueChange = { v ->
                            val snapped = (v / 16_000f).roundToInt().coerceIn(2, 32) * 16_000
                            onUpdateBudget(snapped)
                        },
                        valueRange = 32_000f..512_000f
                    )
                }

                // ── 2. 上下文构成拆解 ────────────────────────────────
                TonalSurfaceCard {
                    Text("上下文构成明细", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    val total = snapshot.effectiveTotalChars.coerceAtLeast(1)
                    ContextBreakdownRow("系统提示词与环境快照", snapshot.systemPromptChars, total, Indigo)
                    ContextBreakdownRow("工具定义（${snapshot.activeToolCount} 个）", snapshot.toolsSchemaChars, total, SkyAccent)
                    ContextBreakdownRow("活跃对话正文", snapshot.historyTextChars, total, Mint)
                    ContextBreakdownRow("工具执行输出", snapshot.toolOutputChars, total, Amber)
                    if (snapshot.compactedSummaryChars > 0) {
                        ContextBreakdownRow("已压缩历史摘要", snapshot.compactedSummaryChars, total, VioletAccent)
                    }

                    if (snapshot.loadedToolGroups.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(color = Line.copy(alpha = 0.35f))
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "已展开的动态工具组 (${snapshot.loadedToolGroups.size})",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            TextButton(
                                onClick = onResetToolGroups,
                                enabled = !isBusy,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text("卸载重置", fontSize = 11.sp, color = Coral)
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            snapshot.loadedToolGroups.forEach { gid ->
                                Surface(
                                    shape = McShape.Small,
                                    color = IndigoSoft.copy(alpha = 0.55f)
                                ) {
                                    Text(
                                        text = gid,
                                        fontSize = 11.sp,
                                        color = Indigo,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // ── 3. 压缩上下文操作区 ──────────────────────────────
                TonalSurfaceCard(animateSize = true) {
                    CardHeaderRow(
                        icon = Icons.Outlined.Compress,
                        iconBg = IndigoSoft,
                        iconTint = Indigo,
                        title = "压缩上下文",
                        trailing = if (snapshot.compactedMessageCount > 0) {
                            {
                                StatusDotPill(
                                    text = "已压缩 ${snapshot.compactedMessageCount} 条",
                                    color = Mint,
                                    showDot = false
                                )
                            }
                        } else null
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "将较早对话与工具结果提炼为紧凑摘要，保留最近完整记录；界面原对话不会删除，可随时撤销恢复。",
                        fontSize = 11.sp,
                        color = Muted,
                        lineHeight = 16.sp
                    )

                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("运行中自动压缩上下文", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (settings.autoCompactEnabled) {
                                    "占用达 ${settings.autoCompactThresholdPercent}% 时自动提炼摘要并无缝续跑"
                                } else {
                                    "已关闭，仅在手动点击压缩时生效"
                                },
                                fontSize = 11.sp,
                                color = Muted
                            )
                        }
                        McSwitch(
                            checked = settings.autoCompactEnabled,
                            onCheckedChange = { enabled ->
                                onUpdateAutoCompact(enabled, settings.autoCompactThresholdPercent, settings.autoCompactUseLlm)
                            }
                        )
                    }
                    if (settings.autoCompactEnabled) {
                        Spacer(Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(70, 80, 90).forEach { pct ->
                                FilterChip(
                                    selected = settings.autoCompactThresholdPercent == pct,
                                    onClick = {
                                        onUpdateAutoCompact(true, pct, settings.autoCompactUseLlm)
                                    },
                                    label = { Text("阈值 $pct%", fontSize = 11.sp) }
                                )
                            }
                            FilterChip(
                                selected = settings.autoCompactUseLlm,
                                onClick = {
                                    onUpdateAutoCompact(true, settings.autoCompactThresholdPercent, !settings.autoCompactUseLlm)
                                },
                                label = {
                                    Text(
                                        if (settings.autoCompactUseLlm) "方式：AI 摘要" else "方式：本地快速",
                                        fontSize = 11.sp
                                    )
                                }
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = Line.copy(alpha = 0.35f))
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = focusHint,
                        onValueChange = { focusHint = it },
                        label = { Text("压缩保留侧重点（可选）", fontSize = 12.sp) },
                        placeholder = { Text("例如：保留端口配置、崩溃堆栈结论和待办项", fontSize = 12.sp) },
                        singleLine = true,
                        enabled = !isBusy && !isCompacting,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onCompact(focusHint, false) },
                            enabled = !isBusy && !isCompacting && hasActiveModel && snapshot.activeMessageCount >= 4,
                            shape = McShape.ControlCompact,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (isCompacting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(Modifier.width(6.dp))
                                Text("压缩中…", fontSize = 12.sp)
                            } else {
                                Icon(
                                    painter = painterResource(R.drawable.ic_minexa_ai_glyph),
                                    contentDescription = null,
                                    modifier = Modifier.size(McIcon.Inline)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text("AI 智能压缩", fontSize = 12.sp)
                            }
                        }
                        OutlinedButton(
                            onClick = { onCompact(focusHint, true) },
                            enabled = !isBusy && !isCompacting && snapshot.activeMessageCount >= 4,
                            shape = McShape.ControlCompact
                        ) {
                            Text("本地快速压缩", fontSize = 12.sp)
                        }
                    }

                    if (snapshot.compactedSummary.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(color = Line.copy(alpha = 0.35f))
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(McShape.Row)
                                .clickable { expandSummary = !expandSummary }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "查看当前压缩摘要（${snapshot.compactedSummaryChars} 字）",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Indigo,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = onUndoCompaction,
                                enabled = !isBusy && !isCompacting,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.Undo, null, tint = Coral, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(3.dp))
                                Text("撤销压缩", fontSize = 11.sp, color = Coral)
                            }
                            Icon(
                                if (expandSummary) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                null,
                                tint = Muted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        if (expandSummary) {
                            MonospaceCodeWell {
                                Text(
                                    text = snapshot.compactedSummary,
                                    fontSize = 11.sp,
                                    color = DarkTerminalPalette.ink,
                                    lineHeight = 16.sp
                                )
                            }
                        }
                    }
                }

                // ── 4. 上下文消息结构预览 ────────────────────────────
                TonalSurfaceCard(animateSize = true) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(McShape.Row)
                            .clickable { expandMessages = !expandMessages }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("上下文消息列表 (${snapshot.messages.size})", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text("标明哪些早期消息已被压缩替代、哪些仍在活跃上下文中", fontSize = 11.sp, color = Muted)
                        }
                        Icon(
                            if (expandMessages) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            null,
                            tint = Muted
                        )
                    }
                    if (expandMessages) {
                        Spacer(Modifier.height(8.dp))
                        if (snapshot.messages.isEmpty()) {
                            Text("暂无对话消息", fontSize = 12.sp, color = Muted)
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                snapshot.messages.forEachIndexed { idx, item ->
                                    val roleText = if (item.role == AiMessageRole.User) "用户" else "助手"
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(McShape.Small)
                                            .background(
                                                if (item.isCompacted) FieldBg.copy(alpha = 0.45f)
                                                else IndigoSoft.copy(alpha = 0.22f)
                                            )
                                            .padding(horizontal = 9.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    "#${idx + 1} $roleText",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (item.isCompacted) Muted else Indigo
                                                )
                                                Text(
                                                    formatCharCount(item.charCount) +
                                                        if (item.toolCallCount > 0) " · 工具×${item.toolCallCount}" else "",
                                                    fontSize = 10.sp,
                                                    color = Muted
                                                )
                                                if (item.isCompacted) {
                                                    Text("已压缩", fontSize = 10.sp, color = Mint)
                                                }
                                            }
                                            Text(
                                                text = item.preview,
                                                fontSize = 11.sp,
                                                color = if (item.isCompacted) Muted else Color.Unspecified,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // ── 5. 系统提示词原文预览 ────────────────────────────
                if (snapshot.systemPromptPreview.isNotBlank()) {
                    TonalSurfaceCard(animateSize = true) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(McShape.Row)
                                .clickable { expandSysPrompt = !expandSysPrompt }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("系统提示词预览", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text("含实时环境快照、操作模式约束与当前摘要（${formatCharCount(snapshot.systemPromptPreview.length)}）", fontSize = 11.sp, color = Muted)
                            }
                            IconButton(onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("system_prompt", snapshot.systemPromptPreview))
                                Toast.makeText(context, "已复制系统提示词", Toast.LENGTH_SHORT).show()
                            }) {
                                Icon(Icons.Outlined.ContentCopy, "复制系统提示词", tint = Indigo, modifier = Modifier.size(16.dp))
                            }
                            Icon(
                                if (expandSysPrompt) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                null,
                                tint = Muted
                            )
                        }
                        if (expandSysPrompt) {
                            Spacer(Modifier.height(6.dp))
                            MonospaceCodeWell {
                                Text(
                                    text = snapshot.systemPromptPreview.take(6000),
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = DarkTerminalPalette.ink,
                                    lineHeight = 15.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContextMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(McShape.Row)
            .background(FieldBg.copy(alpha = 0.65f))
            .border(1.dp, Line.copy(alpha = 0.28f), McShape.Row)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(label, fontSize = 10.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ContextBreakdownRow(
    label: String,
    chars: Int,
    totalChars: Int,
    barColor: Color
) {
    val ratio = (chars.toFloat() / totalChars.coerceAtLeast(1)).coerceIn(0f, 1f)
    val pct = (ratio * 100f).toInt()
    Column(modifier = Modifier.padding(vertical = 3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, fontSize = 11.sp)
            Text("${formatCharCount(chars)} ($pct%)", fontSize = 11.sp, color = Muted)
        }
        Spacer(Modifier.height(3.dp))
        LinearProgressIndicator(
            progress = { ratio },
            color = barColor,
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(McShape.Small)
        )
    }
}

/**
 * 顶栏一键切换模型弹窗（无需层层进入配置页）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AiModelSwitcherSheet(
    profiles: List<AiProviderProfile>,
    activeProfileId: String,
    onSelectProfile: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = McSpacing.Page, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("快捷切换模型", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = {
                    onDismiss()
                    onOpenSettings()
                }) {
                    Icon(Icons.Outlined.Settings, null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("管理配置")
                }
            }
            if (profiles.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(100.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("尚未添加任何模型配置，请点击右上角「管理配置」添加。", fontSize = 12.sp, color = Muted)
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    profiles.forEach { p ->
                        val isActive = p.id == activeProfileId
                        val protoName = when (p.protocol) {
                            AiProtocol.OpenAiCompatible -> "OpenAI 兼容"
                            AiProtocol.Anthropic -> "Anthropic"
                            AiProtocol.Gemini -> "Gemini"
                        }
                        McSurfaceCard(
                            onClick = {
                                onSelectProfile(p.id)
                                onDismiss()
                            },
                            border = if (isActive) BorderStroke(1.5.dp, Indigo) else null,
                            shape = McShape.Row
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (isActive) Modifier.background(IndigoSoft.copy(alpha = 0.25f)) else Modifier
                                    )
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(p.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("$protoName · ${p.model}", fontSize = 11.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (isActive) {
                                    StatusDotPill("当前", Indigo, showDot = false)
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
