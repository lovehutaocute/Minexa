package com.mineserve.mobile.ui.screens

import android.content.ClipData
import android.content.Context
import android.content.Intent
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mineserve.mobile.R
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.server.CrashInsight
import com.mineserve.mobile.server.CrashLogView
import com.mineserve.mobile.server.CrashReportAnalyzer
import com.mineserve.mobile.server.KeyLogExtractor
import com.mineserve.mobile.ui.EmptyHint
import com.mineserve.mobile.ui.IconBadge
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.MonospaceCodeWell
import com.mineserve.mobile.ui.SegmentedTabs
import com.mineserve.mobile.ui.StatusDotPill
import com.mineserve.mobile.ui.SubPageTopHeader
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.TrustStoreRepairUi
import com.mineserve.mobile.ui.components.skinButtonColors
import com.mineserve.mobile.ui.components.skinTile
import com.mineserve.mobile.ui.components.skinTileOverlay
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
import com.mineserve.mobile.ui.theme.DarkTerminalPalette
import com.mineserve.mobile.ui.theme.FieldGray
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.LocalSkin
import com.mineserve.mobile.ui.theme.McIcon
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.MintSoft
import com.mineserve.mobile.ui.theme.Muted
import com.mineserve.mobile.ui.theme.pressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Suppress("UNUSED_PARAMETER")
@Composable
fun CrashReportsScreen(vm: McViewModel, onBack: () -> Unit, onGoToJavaInstall: () -> Unit) {
    val reports by vm.crashReports.collectAsState()
    LaunchedEffect(Unit) { vm.loadCrashReports() }

    Column(Modifier.fillMaxSize()) {
        SubPageTopHeader(
            title = stringResource(R.string.crash_title),
            subtitle = stringResource(R.string.more_crash_desc),
            trailing = if (reports.isNotEmpty()) {
                {
                    StatusDotPill(
                        text = "${reports.size}",
                        color = Coral,
                        showDot = true
                    )
                }
            } else null
        )

        if (reports.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyHint(icon = Icons.Outlined.BugReport, text = stringResource(R.string.crash_empty))
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(top = 4.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                items(reports, key = { it.path }, contentType = { "crash-report" }) { report ->
                    val reportAnalysis = remember(report.preview) { CrashReportAnalyzer.analyze(report.preview) }
                    val label = report.primaryLabel.ifBlank { reportAnalysis.primaryLabel }
                    val javaIssue = reportAnalysis.findings.any { it.label.startsWith("Java") }
                    TonalSurfaceCard(
                        verticalPadding = McSpacing.CardGapCompact,
                        contentPadding = PaddingValues(12.dp),
                        modifier = Modifier
                            .pressScale(0.985f)
                            .clickable { vm.readCrashReport(report.fileName) }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            IconBadge(
                                icon = Icons.Outlined.Warning,
                                containerColor = CoralSoft,
                                contentColor = Coral,
                                size = 36.dp,
                                iconSize = 18.dp,
                                cornerRadius = 11.dp
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    report.fileName,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    buildString {
                                        append(label)
                                        if (!report.hasInsight) append(" · ").append(stringResource(R.string.crash_unanalyzed))
                                    },
                                    fontSize = 11.5.sp,
                                    color = Coral,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    "${report.createdText} · ${report.sizeText}",
                                    fontSize = 10.5.sp,
                                    color = Muted,
                                    maxLines = 1
                                )
                            }
                            if (javaIssue) {
                                Spacer(Modifier.width(8.dp))
                                Surface(
                                    onClick = onGoToJavaInstall,
                                    shape = McShape.Chip,
                                    color = IndigoSoft
                                ) {
                                    Text(
                                        stringResource(R.string.env_go_install),
                                        color = Indigo,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class CrashViewMode { Analysis, KeyLog, FullLog }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CrashReportDialog(
    content: String,
    analysis: CrashReportAnalyzer.Analysis,
    insight: CrashInsight?,
    logView: CrashLogView?,
    onDismiss: () -> Unit,
    onGoToJavaInstall: (() -> Unit)? = null,
    onFixAction: (String) -> Unit = {},
    onFeedback: ((Boolean) -> Unit)? = null,
    repairState: TrustStoreRepairUi = TrustStoreRepairUi(),
    onRepairTrustStore: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(CrashViewMode.Analysis) }
    var scrollTarget by remember { mutableStateOf<Int?>(null) }
    var logSearchQuery by rememberSaveable { mutableStateOf("") }
    var feedbackSent by remember { mutableStateOf<Boolean?>(null) }
    var copiedFeedback by remember { mutableStateOf(false) }

    val javaIssue = analysis.findings.any { it.label.startsWith("Java") }
    val exitCode = analysis.exitCode ?: insight?.trigger?.exitCode
    val shareTitle = stringResource(R.string.crash_share)

    val summary = buildString {
        appendLine(analysis.title)
        analysis.exitCode?.let { appendLine(stringResource(R.string.startup_report_exitcode, it)) }
        analysis.causedBy.forEach { appendLine("Caused by: $it") }
        analysis.findings.forEach {
            appendLine(stringResource(R.string.crash_finding, it.label, it.detail))
            appendLine(stringResource(R.string.crash_suggestion, it.suggestion))
        }
    }

    /** 分享的永远是完整包：结构化分析 + 本次启动全量日志（不含任何历史启动内容）。 */
    val shareText = buildString {
        appendLine(insight?.toMarkdown() ?: summary)
        appendLine()
        appendLine("--- ${stringResource(R.string.crash_tab_full_log)} ---")
        if (logView != null && logView.lines.isNotEmpty()) {
            logView.lines.forEach { appendLine(it) }
        } else {
            appendLine(content)
        }
    }

    val copyText = when (mode) {
        CrashViewMode.Analysis -> insight?.toMarkdown() ?: summary
        CrashViewMode.KeyLog -> keyLogToText(logView)
        CrashViewMode.FullLog -> logView?.lines?.joinToString("\n").orEmpty().ifBlank { content }
    }

    LaunchedEffect(copiedFeedback) {
        if (copiedFeedback) {
            delay(1_500L)
            copiedFeedback = false
        }
    }

    val screenH = LocalConfiguration.current.screenHeightDp
    val dialogMaxHeight = (screenH * 0.88f).dp.coerceAtMost(720.dp)
    val dialogMinHeight = minOf(380.dp, dialogMaxHeight)
    val skin = LocalSkin.current
    val hasDialogTile = skinTile(SkinTileSlots.DIALOG) != null

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 580.dp)
                .heightIn(min = dialogMinHeight, max = dialogMaxHeight)
                .then(
                    if (hasDialogTile) Modifier.skinTileOverlay(SkinTileSlots.DIALOG, McShape.Dialog)
                    else Modifier
                ),
            shape = McShape.Dialog,
            color = if (hasDialogTile) Color.Transparent else MaterialTheme.colorScheme.surface,
            border = if (hasDialogTile) null else BorderStroke(1.dp, skin.ext.cardRim),
            tonalElevation = if (hasDialogTile) 0.dp else 4.dp,
            shadowElevation = if (hasDialogTile) 0.dp else 12.dp
        ) {
            Column(Modifier.fillMaxSize()) {
                // ── 顶部标题栏 ────────────────────────────────────────────
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 14.dp, top = 16.dp, bottom = 10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        IconBadge(
                            icon = Icons.Outlined.ErrorOutline,
                            containerColor = CoralSoft,
                            contentColor = Coral,
                            size = 38.dp,
                            iconSize = 20.dp,
                            cornerRadius = 12.dp
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    stringResource(R.string.crash_analysis_title),
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (exitCode != null) {
                                    Surface(
                                        color = CoralSoft,
                                        shape = McShape.Circle
                                    ) {
                                        Text(
                                            "Exit $exitCode",
                                            color = Coral,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                            insight?.env?.let { env ->
                                val pills = buildList {
                                    val coreText = listOf(env.core, env.coreVersion)
                                        .filter { it.isNotBlank() && it != "unknown" }
                                        .joinToString(" ")
                                    if (coreText.isNotBlank()) add(coreText)
                                    if (env.mcVersion.isNotBlank() && !coreText.contains(env.mcVersion)) {
                                        add("MC ${env.mcVersion}")
                                    }
                                    if (env.javaVersion.isNotBlank()) add("Java ${env.javaVersion}")
                                    if (env.heapMb > 0) add("${env.heapMb}MB")
                                }
                                if (pills.isNotEmpty()) {
                                    Spacer(Modifier.height(4.dp))
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        pills.forEach { tag ->
                                            Surface(
                                                color = FieldGray,
                                                shape = RoundedCornerShape(7.dp)
                                            ) {
                                                Text(
                                                    tag,
                                                    fontSize = 10.sp,
                                                    color = Muted,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .pressScale(0.92f)
                                .clip(CircleShape)
                                .background(FieldGray)
                                .clickable(onClick = onDismiss),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = stringResource(R.string.s620),
                                tint = Muted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    // 固定提示：柔和语义提示条，替代裸红字
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(McShape.Row)
                            .background(CoralSoft.copy(alpha = 0.65f))
                            .border(1.dp, Coral.copy(alpha = 0.25f), McShape.Row)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            Icons.Outlined.Info,
                            contentDescription = null,
                            tint = Coral,
                            modifier = Modifier
                                .padding(top = 1.dp)
                                .size(14.dp)
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            stringResource(R.string.crash_share_hint),
                            color = Coral,
                            fontSize = 11.sp,
                            lineHeight = 15.5.sp
                        )
                    }

                    Spacer(Modifier.height(10.dp))

                    // 三视图切换（命中关键日志时带红点提示）
                    SegmentedTabs(
                        options = listOf(
                            stringResource(R.string.crash_tab_analysis),
                            stringResource(R.string.crash_tab_key_log),
                            stringResource(R.string.crash_tab_full_log)
                        ),
                        selectedIndex = mode.ordinal,
                        dots = listOf(
                            null,
                            if (logView?.segments?.isNotEmpty() == true) Coral else null,
                            null
                        ),
                        onSelect = { index ->
                            CrashViewMode.entries.getOrNull(index)?.let { mode = it }
                        }
                    )
                }

                HorizontalDivider(color = Line.copy(alpha = 0.6f))

                // ── 中部内容区 ────────────────────────────────────────────
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    when (mode) {
                        CrashViewMode.Analysis -> AnalysisTab(
                            analysis = analysis,
                            insight = insight,
                            onJumpToLine = { line ->
                                scrollTarget = line
                                mode = CrashViewMode.FullLog
                            },
                            onFixAction = onFixAction,
                            repairState = repairState,
                            onRepairTrustStore = onRepairTrustStore,
                            feedbackSent = feedbackSent,
                            onFeedback = { resolved ->
                                feedbackSent = resolved
                                onFeedback?.invoke(resolved)
                            }
                        )
                        CrashViewMode.KeyLog -> KeyLogTab(
                            logView = logView,
                            onJumpToLine = { line ->
                                scrollTarget = line
                                mode = CrashViewMode.FullLog
                            }
                        )
                        CrashViewMode.FullLog -> FullLogTab(
                            logView = logView,
                            scrollTarget = scrollTarget,
                            onScrolled = { scrollTarget = null },
                            query = logSearchQuery,
                            onQueryChange = { logSearchQuery = it },
                            fallbackText = content
                        )
                    }
                }

                HorizontalDivider(color = Line.copy(alpha = 0.6f))

                // ── 底部固定操作栏 ────────────────────────────────────────
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (javaIssue && onGoToJavaInstall != null) {
                        Surface(
                            onClick = onGoToJavaInstall,
                            shape = McShape.ControlCompact,
                            color = IndigoSoft,
                            border = BorderStroke(1.dp, Indigo.copy(alpha = 0.25f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(Icons.Outlined.Build, null, tint = Indigo, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    stringResource(R.string.env_go_install),
                                    color = Indigo,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.width(4.dp))
                                Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, tint = Indigo, modifier = Modifier.size(14.dp))
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // 复制当前视图内容
                        Surface(
                            onClick = {
                                copy(context, copyText)
                                copiedFeedback = true
                            },
                            shape = McShape.ControlCompact,
                            color = if (copiedFeedback) MintSoft else FieldGray,
                            modifier = Modifier.pressScale(0.95f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    if (copiedFeedback) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                                    contentDescription = stringResource(R.string.crash_copy),
                                    tint = if (copiedFeedback) Mint else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    stringResource(R.string.crash_copy),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (copiedFeedback) Mint else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        // 推荐动作：分享完整日志
                        Surface(
                            onClick = { scope.launch { share(context, shareText, shareTitle) } },
                            shape = McShape.ControlCompact,
                            color = IndigoSoft,
                            modifier = Modifier.pressScale(0.95f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Outlined.IosShare,
                                    contentDescription = stringResource(R.string.crash_share_full),
                                    tint = Indigo,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    stringResource(R.string.crash_share_full),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Indigo,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        TextButton(
                            onClick = onDismiss,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                stringResource(R.string.s620),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Muted
                            )
                        }
                    }
                }
            }
        }
    }
}

// ── 分析页 ──────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AnalysisTab(
    analysis: CrashReportAnalyzer.Analysis,
    insight: CrashInsight?,
    onJumpToLine: (Int) -> Unit,
    onFixAction: (String) -> Unit,
    repairState: TrustStoreRepairUi,
    onRepairTrustStore: () -> Unit,
    feedbackSent: Boolean?,
    onFeedback: (Boolean) -> Unit
) {
    // 证书库损坏是唯一定性明确、且能 App 内一键自愈的问题，单独给一张高亮卡。
    val cacertsIssue = insight?.let {
        it.primaryCause?.ruleId == "java-cacerts-broken" || it.fixes.any { fix -> fix.id == "repair-truststore" }
    } ?: analysis.findings.any { it.label.contains("证书") }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 6.dp)
    ) {
        if (insight == null) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(McShape.Row)
                        .background(FieldGray)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Info, null, tint = Muted, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.crash_analysis_pending), fontSize = 11.5.sp, color = Muted)
                }
            }
            if (cacertsIssue) {
                item { TrustStoreRepairCard(repairState, onRepairTrustStore) }
            }
            items(analysis.findings) { finding ->
                CrashSectionCard(accentBorder = Coral.copy(alpha = 0.22f)) {
                    Text(
                        finding.label,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.5.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (finding.detail.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            finding.detail,
                            fontSize = 12.sp,
                            lineHeight = 17.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    if (finding.suggestion.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(McShape.Small)
                                .background(IndigoSoft.copy(alpha = 0.7f))
                                .padding(horizontal = 10.dp, vertical = 7.dp)
                        ) {
                            Text(
                                stringResource(R.string.crash_suggestion, finding.suggestion),
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                color = Indigo,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
            return@LazyColumn
        }

        // 结论主卡
        item {
            val cause = insight.primaryCause
            val hasCause = cause != null
            CrashSectionCard(
                containerColor = if (hasCause) CoralSoft.copy(alpha = 0.30f) else FieldGray.copy(alpha = 0.65f),
                accentBorder = if (hasCause) Coral.copy(alpha = 0.30f) else Line
            ) {
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        cause?.label ?: stringResource(R.string.crash_unknown_cause),
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                        color = if (hasCause) MaterialTheme.colorScheme.onSurface else Muted,
                        modifier = Modifier.weight(1f)
                    )
                    cause?.let {
                        Spacer(Modifier.width(8.dp))
                        ConfidenceBadge(it.confidence)
                    }
                }
                cause?.explain?.takeIf { it.isNotBlank() }?.let {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        it,
                        fontSize = 12.5.sp,
                        lineHeight = 19.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
                    )
                }
                Spacer(Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(7.dp)
                    ) {
                        Text(
                            stringResource(
                                R.string.crash_scope_current,
                                formatTime(insight.session.startedAt),
                                insight.session.totalLines
                            ),
                            fontSize = 10.sp,
                            color = Muted,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                    if (insight.onlineEnriched) {
                        Surface(color = IndigoSoft, shape = RoundedCornerShape(7.dp)) {
                            Text(
                                stringResource(R.string.crash_online_enriched),
                                fontSize = 10.sp,
                                color = Indigo,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                    if (insight.session.fallbackToLatestLog) {
                        Surface(color = CoralSoft, shape = RoundedCornerShape(7.dp)) {
                            Text(
                                stringResource(R.string.crash_scope_fallback),
                                fontSize = 10.sp,
                                color = Coral,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }
        }

        // 一键修复：证书库损坏时最显眼的位置
        if (cacertsIssue) {
            item { TrustStoreRepairCard(repairState, onRepairTrustStore) }
        }

        // 证据（可点击回链到全部日志对应行）
        val evidence = insight.primaryCause?.evidence.orEmpty()
        if (evidence.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.crash_evidence_title)) }
            items(evidence, key = { "ev-${it.line}-${it.text.take(12)}" }) { ev ->
                MonospaceCodeWell(
                    modifier = Modifier
                        .pressScale(0.985f)
                        .clickable { onJumpToLine((ev.line - 1).coerceAtLeast(0)) }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = DarkTerminalPalette.accent.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                "L${ev.line}",
                                fontSize = 10.sp,
                                color = DarkTerminalPalette.accent,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.crash_keylog_locate),
                                fontSize = 10.5.sp,
                                color = DarkTerminalPalette.accent,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.width(2.dp))
                            Icon(
                                Icons.AutoMirrored.Outlined.ArrowForward,
                                contentDescription = null,
                                tint = DarkTerminalPalette.accent,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        ev.text,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = DarkTerminalPalette.ink,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 16.sp
                    )
                }
            }
        }

        // 修复步骤
        if (insight.fixes.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.crash_fixes_title)) }
            items(insight.fixes, key = { "fix-${it.id}" }) { fix ->
                CrashSectionCard {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            fix.title,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.5.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        if (fix.risk != "low") {
                            val isHigh = fix.risk == "high"
                            Surface(
                                color = if (isHigh) CoralSoft else FieldGray,
                                shape = McShape.Circle
                            ) {
                                Text(
                                    stringResource(R.string.crash_fix_risk, fix.risk),
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isHigh) Coral else Muted,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    if (fix.steps.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            fix.steps.forEachIndexed { index, step ->
                                Row(verticalAlignment = Alignment.Top) {
                                    Box(
                                        modifier = Modifier
                                            .padding(top = 1.dp)
                                            .size(18.dp)
                                            .clip(CircleShape)
                                            .background(IndigoSoft),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            "${index + 1}",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Indigo
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        step,
                                        fontSize = 12.sp,
                                        lineHeight = 17.5.sp,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                    fix.expectedEffect?.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.crash_fix_effect, it),
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = Muted
                        )
                    }
                    fix.appAction?.let { action ->
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            onClick = { onFixAction(action) },
                            shape = McShape.ControlCompact,
                            color = IndigoSoft,
                            modifier = Modifier.pressScale(0.97f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    stringResource(R.string.crash_fix_go),
                                    fontSize = 12.sp,
                                    color = Indigo,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    Icons.AutoMirrored.Outlined.ArrowForward,
                                    contentDescription = null,
                                    tint = Indigo,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 其他可能（归组展示）
        if (insight.cause.alternatives.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.crash_alternatives_title)) }
            item {
                CrashSectionCard {
                    insight.cause.alternatives.forEachIndexed { idx, alt ->
                        if (idx > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 8.dp),
                                color = Line.copy(alpha = 0.5f)
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                alt.label,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                confidenceText(alt.confidence),
                                fontSize = 10.5.sp,
                                color = Muted
                            )
                        }
                        alt.rejectedReason?.takeIf { it.isNotBlank() }?.let {
                            Spacer(Modifier.height(3.dp))
                            Text(it, fontSize = 11.sp, lineHeight = 16.sp, color = Muted)
                        }
                    }
                }
            }
        }

        // 相似历史
        if (insight.similar.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.crash_similar_title)) }
            item {
                CrashSectionCard {
                    insight.similar.forEachIndexed { idx, sim ->
                        if (idx > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 6.dp),
                                color = Line.copy(alpha = 0.5f)
                            )
                        }
                        Text(
                            stringResource(
                                R.string.crash_similar_item,
                                sim.causeLabel,
                                (sim.similarity * 100).toInt(),
                                resolutionText(sim.resolution)
                            ),
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // 知识来源
        if (insight.knowledge.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.crash_knowledge_title)) }
            item {
                CrashSectionCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        insight.knowledge.forEach { ref ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    color = IndigoSoft,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        knowledgeSourceText(ref.source),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Indigo,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    ref.title,
                                    fontSize = 11.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 反馈闭环卡片
        item {
            CrashSectionCard(
                containerColor = if (feedbackSent != null) MintSoft.copy(alpha = 0.45f) else FieldGray.copy(alpha = 0.55f),
                accentBorder = if (feedbackSent != null) Mint.copy(alpha = 0.28f) else Line.copy(alpha = 0.7f)
            ) {
                if (feedbackSent == null) {
                    Text(
                        stringResource(R.string.crash_feedback_prompt),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            onClick = { onFeedback(true) },
                            shape = McShape.Chip,
                            color = IndigoSoft,
                            modifier = Modifier.pressScale(0.95f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Outlined.ThumbUp, null, tint = Indigo, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    stringResource(R.string.crash_feedback_yes),
                                    color = Indigo,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        Surface(
                            onClick = { onFeedback(false) },
                            shape = McShape.Chip,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, Line),
                            modifier = Modifier.pressScale(0.95f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Outlined.ThumbDown, null, tint = Muted, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    stringResource(R.string.crash_feedback_no),
                                    color = Muted,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.CheckCircle, null, tint = Mint, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(
                            stringResource(R.string.crash_feedback_thanks),
                            fontSize = 12.sp,
                            color = Mint,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CrashSectionCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
    accentBorder: Color = Line.copy(alpha = 0.7f),
    content: @Composable () -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = McShape.Row,
        color = containerColor,
        border = BorderStroke(1.dp, accentBorder)
    ) {
        Column(Modifier.padding(12.dp)) {
            content()
        }
    }
}

// ── 一键修复卡（Java 证书库） ───────────────────────────────────

@Composable
private fun TrustStoreRepairCard(state: TrustStoreRepairUi, onRepair: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = McShape.Row,
        color = IndigoSoft.copy(alpha = 0.35f),
        border = BorderStroke(1.2.dp, Indigo.copy(alpha = 0.55f))
    ) {
        Column(Modifier.padding(13.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(
                    icon = Icons.Outlined.Build,
                    containerColor = IndigoSoft,
                    contentColor = Indigo,
                    size = 30.dp,
                    iconSize = 16.dp,
                    cornerRadius = 9.dp
                )
                Spacer(Modifier.width(9.dp))
                Text(
                    stringResource(R.string.crash_truststore_title),
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                if (state.ok == true) {
                    StatusDotPill(
                        text = stringResource(R.string.crash_truststore_done),
                        color = Mint,
                        showDot = true
                    )
                }
            }
            Spacer(Modifier.height(7.dp))
            Text(
                stringResource(R.string.crash_truststore_desc),
                fontSize = 11.5.sp,
                lineHeight = 16.5.sp,
                color = Muted
            )
            state.message?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(7.dp))
                Text(
                    it,
                    fontSize = 11.5.sp,
                    lineHeight = 16.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (state.ok == true) Mint else Coral
                )
            }
            Spacer(Modifier.height(10.dp))
            if (state.running) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(McShape.ControlCompact)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f))
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                ) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Indigo)
                    Spacer(Modifier.width(9.dp))
                    Text(stringResource(R.string.crash_truststore_running), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            } else {
                Button(
                    onClick = onRepair,
                    modifier = Modifier
                        .fillMaxWidth()
                        .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact),
                    shape = McShape.ControlCompact,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
                    colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo)
                ) {
                    Text(
                        stringResource(
                            when (state.ok) {
                                null -> R.string.crash_truststore_action
                                true -> R.string.crash_truststore_again
                                false -> R.string.crash_truststore_retry
                            }
                        ),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

// ── 关键日志页 ──────────────────────────────────────────────────

@Composable
private fun KeyLogTab(logView: CrashLogView?, onJumpToLine: (Int) -> Unit) {
    if (logView == null || logView.segments.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyHint(icon = Icons.Outlined.Info, text = stringResource(R.string.crash_keylog_empty))
        }
        return
    }
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 6.dp)
    ) {
        item {
            Surface(
                color = FieldGray,
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    stringResource(R.string.crash_keylog_summary, logView.segments.size, logView.keyLineCount),
                    fontSize = 11.sp,
                    color = Muted,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
        items(logView.segments, key = { "seg-${it.startLine}-${it.reason}" }) { seg ->
            val reasonColor = when (seg.reason) {
                KeyLogExtractor.Reason.EXCEPTION,
                KeyLogExtractor.Reason.SEVERE,
                KeyLogExtractor.Reason.WATCHDOG -> Coral
                KeyLogExtractor.Reason.CRASH_TAIL -> Indigo
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .pressScale(0.985f)
                    .clickable { onJumpToLine((seg.startLine - 1).coerceAtLeast(0)) },
                shape = McShape.Row,
                color = DarkTerminalPalette.bar,
                border = BorderStroke(1.dp, DarkTerminalPalette.line.copy(alpha = 0.7f))
            ) {
                Column(Modifier.padding(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Surface(
                            color = reasonColor.copy(alpha = 0.20f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                reasonText(seg.reason),
                                fontSize = 10.sp,
                                color = if (reasonColor == Coral) DarkTerminalPalette.logError else DarkTerminalPalette.accent,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "L${seg.startLine}-${seg.endLine}",
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = DarkTerminalPalette.muted,
                            modifier = Modifier.weight(1f)
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.crash_keylog_locate),
                                fontSize = 10.5.sp,
                                color = DarkTerminalPalette.accent,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.width(2.dp))
                            Icon(
                                Icons.AutoMirrored.Outlined.ArrowForward,
                                contentDescription = null,
                                tint = DarkTerminalPalette.accent,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                    Spacer(Modifier.height(7.dp))
                    HorizontalDivider(color = DarkTerminalPalette.line.copy(alpha = 0.5f))
                    Spacer(Modifier.height(6.dp))
                    seg.lines.take(24).forEach { line ->
                        Text(
                            line,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            lineHeight = 15.sp,
                            color = crashLogLineColor(line),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (seg.lines.size > 24) {
                        Text(
                            "… (+${seg.lines.size - 24})",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = DarkTerminalPalette.muted,
                            modifier = Modifier.padding(top = 3.dp)
                        )
                    }
                }
            }
        }
    }
}

// ── 全部日志页 ──────────────────────────────────────────────────

@Composable
private fun FullLogTab(
    logView: CrashLogView?,
    scrollTarget: Int?,
    onScrolled: () -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    fallbackText: String
) {
    val lines = logView?.lines ?: fallbackText.lines()
    if (lines.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            EmptyHint(icon = Icons.Outlined.Info, text = stringResource(R.string.crash_full_log_empty))
        }
        return
    }
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val matches = remember(query, lines) {
        if (query.isBlank()) emptyList() else lines.indices.filter { lines[it].contains(query, ignoreCase = true) }
    }
    var matchCursor by remember { mutableIntStateOf(0) }
    val activeMatchLine = matches.getOrNull(matchCursor)

    LaunchedEffect(scrollTarget) {
        scrollTarget?.let {
            state.scrollToItem(it.coerceIn(0, (lines.size - 1).coerceAtLeast(0)))
            onScrolled()
        }
    }
    LaunchedEffect(matches) {
        if (matches.isNotEmpty()) {
            matchCursor = 0
            state.scrollToItem(matches[0])
        } else {
            matchCursor = 0
        }
    }

    Column(Modifier.fillMaxSize()) {
        // 范围状态条
        val scopeIsWarn = logView == null || logView.fallbackToLatestLog
        Surface(
            color = if (scopeIsWarn) CoralSoft.copy(alpha = 0.6f) else FieldGray,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                buildString {
                    if (logView == null) {
                        append(stringResource(R.string.crash_scope_legacy))
                    } else {
                        append(
                            stringResource(
                                R.string.crash_scope_current,
                                formatTime(logView.startedAt),
                                lines.size
                            )
                        )
                        if (logView.truncated) append(" · ").append(stringResource(R.string.crash_scope_truncated))
                        if (logView.fallbackToLatestLog) append(" · ").append(stringResource(R.string.crash_scope_fallback))
                    }
                },
                fontSize = 10.5.sp,
                color = if (scopeIsWarn) Coral else Muted,
                fontWeight = if (scopeIsWarn) FontWeight.Medium else FontWeight.Normal,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }

        Spacer(Modifier.height(8.dp))

        // 紧凑日志搜索栏（带清空 + 上/下一处跳转 + 计数）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(McShape.ControlCompact)
                .background(FieldGray)
                .border(1.dp, Line.copy(alpha = 0.8f), McShape.ControlCompact)
                .skinTileOverlay(SkinTileSlots.INPUT_FIELD, McShape.ControlCompact)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Outlined.Search, null, tint = Muted, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text(
                        stringResource(R.string.crash_log_search_hint),
                        fontSize = 12.sp,
                        color = Muted
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    ),
                    cursorBrush = SolidColor(Indigo),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        if (matches.isNotEmpty()) {
                            matchCursor = (matchCursor + 1) % matches.size
                            scope.launch { state.animateScrollToItem(matches[matchCursor]) }
                        }
                    }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (query.isNotBlank()) {
                Text(
                    if (matches.isEmpty()) stringResource(R.string.crash_log_no_match)
                    else "${matchCursor + 1}/${matches.size}",
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = if (matches.isEmpty()) Coral else Indigo,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                if (matches.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            matchCursor = (matchCursor - 1 + matches.size) % matches.size
                            scope.launch { state.animateScrollToItem(matches[matchCursor]) }
                        },
                        modifier = Modifier.size(26.dp)
                    ) {
                        Icon(Icons.Outlined.KeyboardArrowUp, null, tint = Indigo, modifier = Modifier.size(16.dp))
                    }
                    IconButton(
                        onClick = {
                            matchCursor = (matchCursor + 1) % matches.size
                            scope.launch { state.animateScrollToItem(matches[matchCursor]) }
                        },
                        modifier = Modifier.size(26.dp)
                    ) {
                        Icon(Icons.Outlined.KeyboardArrowDown, null, tint = Indigo, modifier = Modifier.size(16.dp))
                    }
                }
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.size(26.dp)
                ) {
                    Icon(Icons.Outlined.Close, null, tint = Muted, modifier = Modifier.size(14.dp))
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // 暗色等宽日志容器（深浅主题均高对比易读）
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(McShape.Row)
                .background(DarkTerminalPalette.surface)
                .border(1.dp, DarkTerminalPalette.line.copy(alpha = 0.65f), McShape.Row)
        ) {
            LazyColumn(
                state = state,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                itemsIndexed(lines) { index, line ->
                    val isActiveMatch = activeMatchLine == index
                    val isMatch = query.isNotBlank() && line.contains(query, ignoreCase = true)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                when {
                                    isActiveMatch -> DarkTerminalPalette.accent.copy(alpha = 0.28f)
                                    isMatch -> DarkTerminalPalette.accent.copy(alpha = 0.13f)
                                    else -> Color.Transparent
                                }
                            )
                            .padding(horizontal = 4.dp, vertical = 1.5.dp)
                    ) {
                        Text(
                            "${index + 1}",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = if (isActiveMatch) DarkTerminalPalette.accent else DarkTerminalPalette.muted.copy(alpha = 0.72f),
                            textAlign = TextAlign.End,
                            modifier = Modifier
                                .width(44.dp)
                                .padding(end = 8.dp),
                            maxLines = 1
                        )
                        Text(
                            line,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            lineHeight = 15.sp,
                            color = crashLogLineColor(line),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

private fun crashLogLineColor(line: String): Color = when {
    line.contains("Exception") || line.contains("ERROR") || line.contains("FATAL") || line.contains("SEVERE") ->
        DarkTerminalPalette.logError
    line.contains("WARN") -> DarkTerminalPalette.logWarning
    else -> DarkTerminalPalette.ink
}

// ── 小组件 ──────────────────────────────────────────────────────

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.Bold,
        color = Muted,
        modifier = Modifier.padding(start = 2.dp, top = 4.dp)
    )
}

@Composable
private fun ConfidenceBadge(confidence: String) {
    val (color, bg) = when (confidence) {
        "high" -> Indigo to IndigoSoft
        "medium" -> Muted to FieldGray
        else -> Coral to CoralSoft
    }
    Surface(color = bg, shape = McShape.Circle) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Text(
                stringResource(R.string.crash_confidence_label, confidenceText(confidence)),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = color
            )
        }
    }
}

@Composable
private fun confidenceText(confidence: String): String = stringResource(
    when (confidence) {
        "high" -> R.string.crash_confidence_high
        "medium" -> R.string.crash_confidence_medium
        else -> R.string.crash_confidence_low
    }
)

@Composable
private fun reasonText(reason: KeyLogExtractor.Reason): String = stringResource(
    when (reason) {
        KeyLogExtractor.Reason.EXCEPTION -> R.string.crash_keylog_reason_exception
        KeyLogExtractor.Reason.WATCHDOG -> R.string.crash_keylog_reason_watchdog
        KeyLogExtractor.Reason.SEVERE -> R.string.crash_keylog_reason_severe
        KeyLogExtractor.Reason.CRASH_TAIL -> R.string.crash_keylog_reason_tail
    }
)

@Composable
private fun knowledgeSourceText(source: String): String = stringResource(
    when (source) {
        "L2" -> R.string.crash_knowledge_l2
        "L3" -> R.string.crash_knowledge_l3
        else -> R.string.crash_knowledge_l1
    }
)

@Composable
private fun resolutionText(resolution: String): String = stringResource(
    when (resolution) {
        "resolved" -> R.string.crash_feedback_yes
        "failed" -> R.string.crash_feedback_no
        else -> R.string.crash_unknown_cause
    }
)

private fun formatTime(millis: Long): String {
    if (millis <= 0L) return "--:--"
    return java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date(millis))
}

private fun keyLogToText(logView: CrashLogView?): String {
    val view = logView ?: return ""
    return view.segments.joinToString("\n\n") { seg ->
        "[L${seg.startLine}-${seg.endLine}] " + seg.lines.joinToString("\n")
    }
}

/**
 * Binder 事务上限约 1MB（按字节算）。Intent extra 和剪贴板都走 Binder，
 * 超了直接抛 `TransactionTooLargeException`（线上已在 1.9MB 的日志上复现）。
 * 中文 3 字节/字符，所以这里按字符取 200K 是保守值。
 */
private const val BINDER_SAFE_CHARS = 200_000

/** 超长文本按「头 1/4 + 尾 3/4」截断：分析摘要在头、崩溃堆栈在尾，两边都得看得见。 */
private fun clampForBinder(text: String): String {
    if (text.length <= BINDER_SAFE_CHARS) return text
    val head = BINDER_SAFE_CHARS / 4
    val tail = BINDER_SAFE_CHARS - head
    return buildString {
        append(text, 0, head)
        append("\n\n… …（此处省略 ")
        append(text.length - BINDER_SAFE_CHARS)
        append(" 字符）… …\n\n")
        append(text, text.length - tail, text.length)
    }
}

private fun copy(context: Context, text: String) {
    runCatching {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText("Crash report", clampForBinder(text)))
    }
}

/**
 * 分享崩溃报告。
 *
 * 不能把全量日志塞进 `EXTRA_TEXT`：一次启动的日志动辄几 MB，而 `startActivity`
 * 的 Intent 要在 Binder 事务里序列化，超过 1MB 就直接抛
 * `TransactionTooLargeException: Failure from system`（已在 v1.5.3 线上复现）。
 * 所以正文只放截断后的摘要，全量写进 cache 下的 txt，用 FileProvider 以附件形式分享。
 */
private suspend fun share(context: Context, text: String, title: String) {
    val uri = withContext(Dispatchers.IO) {
        runCatching {
            val dir = java.io.File(context.cacheDir, "crash-share").apply { mkdirs() }
            // 只留本次分享的产物，避免 cache 里堆历史日志。
            dir.listFiles()?.forEach { it.delete() }
            val file = java.io.File(dir, "minexa-crash-report.txt")
            file.writeText(text)
            androidx.core.content.FileProvider.getUriForFile(
                context, context.packageName + ".fileprovider", file
            )
        }.getOrNull()
    }

    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, clampForBinder(text))
        if (uri != null) {
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    runCatching { context.startActivity(Intent.createChooser(send, title)) }
        // 一个能接 text/plain 的应用都没有（极简 ROM）时，退回剪贴板，别让按钮点了没反应。
        .onFailure { copy(context, text) }
}
