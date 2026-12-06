package com.mineserve.mobile.ui.screens

import android.content.res.Configuration
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.R
import com.mineserve.mobile.data.DiagnosticCheck
import com.mineserve.mobile.data.DiagnosticStatus
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.ui.AnimatedCardVisibility
import com.mineserve.mobile.ui.CardHeaderRow
import com.mineserve.mobile.ui.ConfirmDialog
import com.mineserve.mobile.ui.IconBadge
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.MonospaceCodeWell
import com.mineserve.mobile.ui.StatusDotPill
import com.mineserve.mobile.ui.SubPageTopHeader
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.components.skinButtonColors
import com.mineserve.mobile.ui.components.skinTileOverlay
import com.mineserve.mobile.ui.preview.PreviewPane
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
import com.mineserve.mobile.ui.theme.DarkTerminalPalette
import com.mineserve.mobile.ui.theme.FieldBg
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.LocalGlassEnabled
import com.mineserve.mobile.ui.theme.McIcon
import com.mineserve.mobile.ui.theme.McMotion
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.MintSoft
import com.mineserve.mobile.ui.theme.Muted
import com.mineserve.mobile.ui.theme.frostedGlass
import com.mineserve.mobile.ui.theme.pressScale
import com.mineserve.mobile.ui.theme.rememberTickHaptic

@Suppress("UNUSED_PARAMETER")
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiagnosticsScreen(vm: McViewModel, onBack: () -> Unit) {
    val report by vm.diagnosticReport.collectAsState()
    val isDiagnosing by vm.isDiagnosing.collectAsState()
    val isRepairing by vm.isRepairingRuntime.collectAsState()
    val haptic = rememberTickHaptic()
    val glass = LocalGlassEnabled.current

    LaunchedEffect(Unit) { vm.runDiagnostics() }

    val passCount = report.checks.count { it.status == DiagnosticStatus.Pass }
    val issueCount = report.issueCount
    val repairableCount = report.checks.count {
        it.repairable && (it.status == DiagnosticStatus.Warning || it.status == DiagnosticStatus.Failed)
    }

    val (pillText, pillColor, pillPulsing) = when {
        isRepairing -> Triple(stringResource(R.string.diag_pill_repairing), Indigo, true)
        isDiagnosing -> Triple(stringResource(R.string.diag_pill_running), Indigo, true)
        report.generatedAtMs == 0L -> Triple(stringResource(R.string.diag_not_run), Muted, false)
        issueCount == 0 -> Triple(stringResource(R.string.diag_pill_healthy), Mint, false)
        else -> Triple(stringResource(R.string.diag_pill_issues, issueCount), Coral, false)
    }

    Column(Modifier.fillMaxSize()) {
        SubPageTopHeader(
            title = stringResource(R.string.diag_back_title),
            subtitle = stringResource(R.string.diag_header_sub),
            statusBarPadding = true,
            trailing = {
                StatusDotPill(
                    text = pillText,
                    color = pillColor,
                    pulsing = pillPulsing
                )
            }
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
        ) {
            // ── 1. 诊断结果总览卡 ──────────────────────────────────
            val summary = when {
                isRepairing -> stringResource(R.string.diag_repairing)
                isDiagnosing -> stringResource(R.string.diag_running)
                report.generatedAtMs == 0L -> stringResource(R.string.diag_not_run)
                issueCount == 0 -> stringResource(R.string.diag_pass)
                else -> stringResource(R.string.diag_issues, issueCount)
            }
            val healthy = issueCount == 0 && !isDiagnosing && !isRepairing && report.generatedAtMs != 0L

            TonalSurfaceCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(
                        icon = if (healthy) Icons.Outlined.HealthAndSafety else Icons.Outlined.Warning,
                        containerColor = when {
                            isDiagnosing || isRepairing -> IndigoSoft
                            healthy -> MintSoft
                            else -> CoralSoft
                        },
                        contentColor = when {
                            isDiagnosing || isRepairing -> Indigo
                            healthy -> Mint
                            else -> Coral
                        },
                        size = 36.dp,
                        iconSize = 19.dp,
                        cornerRadius = 11.dp
                    )
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            summary,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            lineHeight = 19.sp
                        )
                        if (report.checks.isNotEmpty() && !isDiagnosing && !isRepairing) {
                            Spacer(Modifier.height(5.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                DiagCountTag(
                                    text = stringResource(R.string.diag_count_pass, passCount),
                                    bg = MintSoft,
                                    fg = Mint
                                )
                                if (issueCount > 0) {
                                    DiagCountTag(
                                        text = stringResource(R.string.diag_count_issue, issueCount),
                                        bg = CoralSoft,
                                        fg = Coral
                                    )
                                }
                                if (repairableCount > 0) {
                                    DiagCountTag(
                                        text = stringResource(R.string.diag_count_repairable, repairableCount),
                                        bg = IndigoSoft,
                                        fg = Indigo
                                    )
                                }
                            }
                        }
                    }
                }

                AnimatedCardVisibility(visible = isDiagnosing || isRepairing) {
                    Column {
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(McShape.Circle),
                            color = Indigo,
                            trackColor = IndigoSoft
                        )
                    }
                }

                Spacer(Modifier.height(McSpacing.Section))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(McSpacing.Row)
                ) {
                    Button(
                        onClick = { haptic(); vm.runDiagnostics() },
                        enabled = !isDiagnosing && !isRepairing,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (glass) Color.Transparent else IndigoSoft,
                            contentColor = Indigo,
                            disabledContainerColor = FieldBg,
                            disabledContentColor = Muted.copy(alpha = 0.55f)
                        ),
                        shape = McShape.ControlCompact,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .pressScale(0.96f, enabled = !isDiagnosing && !isRepairing)
                            .frostedGlass(McShape.ControlCompact, enabled = glass && !isDiagnosing && !isRepairing, withRim = false)
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(McIcon.Inline))
                        Spacer(Modifier.width(5.dp))
                        Text(stringResource(R.string.diag_rerun), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { haptic(); vm.safeRepairRuntime() },
                        enabled = !isDiagnosing && !isRepairing,
                        shape = McShape.ControlCompact,
                        colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .pressScale(0.96f, enabled = !isDiagnosing && !isRepairing)
                            .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact)
                    ) {
                        if (isRepairing) {
                            CircularProgressIndicator(
                                Modifier.size(14.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(Icons.Outlined.Build, contentDescription = null, modifier = Modifier.size(McIcon.Inline))
                        }
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (isRepairing) stringResource(R.string.diag_repairing_btn) else stringResource(R.string.diag_repair_btn),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Spacer(Modifier.height(McSpacing.CardHeaderCompact))
                Text(stringResource(R.string.diag_repair_hint), color = Muted, fontSize = 10.5.sp, lineHeight = 14.5.sp)
            }

            // ── 2. 检查项目聚合分组卡 ─────────────────────────────
            if (report.checks.isNotEmpty()) {
                TonalSurfaceCard(contentPadding = PaddingValues(0.dp)) {
                    CardHeaderRow(
                        icon = Icons.Outlined.Checklist,
                        iconBg = IndigoSoft,
                        iconTint = Indigo,
                        title = stringResource(R.string.diag_checks_title, report.checks.size),
                        modifier = Modifier.padding(
                            start = McSpacing.CardInner,
                            end = McSpacing.CardInner,
                            top = McSpacing.CardInner,
                            bottom = McSpacing.CardHeader
                        ),
                        trailing = {
                            Text(
                                stringResource(R.string.diag_checks_count, report.checks.size),
                                color = Muted,
                                fontSize = 10.5.sp,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                    )
                    HorizontalDivider(color = Line.copy(alpha = 0.7f))

                    report.checks.forEachIndexed { index, check ->
                        if (index > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 49.dp, end = McSpacing.CardInner),
                                color = Line.copy(alpha = 0.65f)
                            )
                        }
                        DiagnosticCheckRow(check)
                    }
                }
            }

            // ── 3. 应用崩溃日志（修复浅色对比度 Bug）────────────────
            var crashLog by remember { mutableStateOf(vm.appCrashLog()) }
            LaunchedEffect(Unit) { crashLog = vm.appCrashLog() }

            TonalSurfaceCard {
                CardHeaderRow(
                    icon = Icons.Outlined.Warning,
                    iconBg = if (crashLog == null) FieldBg else CoralSoft,
                    iconTint = if (crashLog == null) Muted else Coral,
                    title = stringResource(R.string.diag_crash_title),
                    trailing = {
                        StatusDotPill(
                            text = stringResource(
                                if (crashLog == null) R.string.diag_crash_pill_none
                                else R.string.diag_crash_pill_found
                            ),
                            color = if (crashLog == null) Mint else Coral
                        )
                    }
                )
                Spacer(Modifier.height(McSpacing.CardHeader))

                if (crashLog == null) {
                    Text(stringResource(R.string.diag_crash_empty), color = Muted, fontSize = 11.5.sp)
                } else {
                    var expanded by remember { mutableStateOf(false) }
                    var confirmClearLog by remember { mutableStateOf(false) }
                    val preview = if (expanded) crashLog!! else crashLog!!.lines().takeLast(6).joinToString("\n")

                    MonospaceCodeWell(
                        modifier = Modifier.animateContentSize(
                            animationSpec = tween(durationMillis = McMotion.DurationMedium)
                        )
                    ) {
                        Text(
                            preview,
                            color = DarkTerminalPalette.ink,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 14.5.sp
                        )
                    }

                    Spacer(Modifier.height(McSpacing.Row))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .pressScale(0.95f)
                                .clip(McShape.Small)
                                .background(IndigoSoft)
                                .clickable { expanded = !expanded }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                if (expanded) stringResource(R.string.diag_crash_collapse) else stringResource(R.string.diag_crash_expand),
                                color = Indigo,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .pressScale(0.95f)
                                .clip(McShape.Small)
                                .background(CoralSoft)
                                .clickable { confirmClearLog = true }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                stringResource(R.string.diag_crash_clear),
                                color = Coral,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    if (confirmClearLog) {
                        ConfirmDialog(
                            title = stringResource(R.string.diag_crash_clear),
                            message = stringResource(R.string.diag_crash_clear_confirm),
                            onDismiss = { confirmClearLog = false },
                            onConfirm = {
                                vm.clearAppCrashLog()
                                crashLog = null
                                confirmClearLog = false
                            }
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun DiagCountTag(text: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .clip(McShape.Small)
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1
        )
    }
}

@Composable
private fun DiagnosticCheckRow(check: DiagnosticCheck) {
    val isIssue = check.status == DiagnosticStatus.Warning || check.status == DiagnosticStatus.Failed
    val (statusLabel, badgeBg, badgeFg) = when (check.status) {
        DiagnosticStatus.Pass -> Triple(stringResource(R.string.diag_status_pass), MintSoft, Mint)
        DiagnosticStatus.Warning, DiagnosticStatus.Failed -> Triple(stringResource(R.string.diag_status_warn), CoralSoft, Coral)
        DiagnosticStatus.Running -> Triple(stringResource(R.string.diag_status_running), IndigoSoft, Indigo)
        DiagnosticStatus.NotApplicable -> Triple(stringResource(R.string.diag_status_na), FieldBg, Muted)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (isIssue) Modifier.background(CoralSoft.copy(alpha = 0.25f)) else Modifier)
            .padding(horizontal = McSpacing.CardInner, vertical = 11.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .padding(top = 1.dp)
                .size(24.dp)
                .clip(CircleShape)
                .background(badgeBg),
            contentAlignment = Alignment.Center
        ) {
            when (check.status) {
                DiagnosticStatus.Pass -> Icon(
                    Icons.Outlined.Check,
                    contentDescription = null,
                    tint = badgeFg,
                    modifier = Modifier.size(14.dp)
                )
                DiagnosticStatus.Warning, DiagnosticStatus.Failed -> Icon(
                    Icons.Outlined.Warning,
                    contentDescription = null,
                    tint = badgeFg,
                    modifier = Modifier.size(13.dp)
                )
                DiagnosticStatus.Running -> CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 1.8.dp,
                    color = badgeFg
                )
                DiagnosticStatus.NotApplicable -> Box(
                    modifier = Modifier
                        .size(width = 8.dp, height = 2.dp)
                        .clip(McShape.Circle)
                        .background(badgeFg)
                )
            }
        }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    check.title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                DiagCountTag(text = statusLabel, bg = badgeBg, fg = badgeFg)
            }
            Spacer(Modifier.height(2.dp))
            Text(
                check.detail,
                color = Muted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp
            )
            if (check.repairable) {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier
                        .clip(McShape.Small)
                        .background(IndigoSoft)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        Icons.Outlined.Build,
                        contentDescription = null,
                        tint = Indigo,
                        modifier = Modifier.size(11.dp)
                    )
                    Text(
                        stringResource(R.string.diag_repairable_hint),
                        color = Indigo,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Preview(name = "DiagnosticCheckRow · Light", showBackground = true)
@Preview(name = "DiagnosticCheckRow · Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PreviewDiagnosticCheckRow() {
    PreviewPane {
        Column {
            DiagnosticCheckRow(
                DiagnosticCheck(
                    id = "java",
                    title = "Java 21 运行环境",
                    detail = "Java 21 已安装并可执行",
                    status = DiagnosticStatus.Pass
                )
            )
            DiagnosticCheckRow(
                DiagnosticCheck(
                    id = "fonts",
                    title = "字体运行库",
                    detail = "Forge/NeoForge 需要字体运行库，启动前可安全补齐",
                    status = DiagnosticStatus.Warning,
                    repairable = true
                )
            )
        }
    }
}
