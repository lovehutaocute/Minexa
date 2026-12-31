package com.mineserve.mobile.ui.screens

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material.icons.outlined.Refresh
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
import com.mineserve.mobile.server.CrashShareFormatter
import com.mineserve.mobile.server.EnvInfo
import com.mineserve.mobile.server.ExtractionInfo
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
    isAnalyzing: Boolean = false,
    onReanalyze: (() -> Unit)? = null,
    onGoToJavaInstall: (() -> Unit)? = null,
    onFixAction: (String) -> Unit = {},
    onFeedback: ((Boolean) -> Unit)? = null,
    repairState: TrustStoreRepairUi = TrustStoreRepairUi(),
    onRepairTrustStore: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // mode 以报告正文哈希为 key：异步分析完成导致 insight 从 null 变为非空时不会把用户踢回「分析」页。
    val contentKey = remember(content) { content.hashCode() }
    val feedbackKey = insight?.crashId ?: contentKey.toString()
    var mode by remember(contentKey) { mutableStateOf(CrashViewMode.Analysis) }
    var scrollTarget by remember { mutableStateOf<Int?>(null) }
    var logSearchQuery by rememberSaveable { mutableStateOf("") }
    var feedbackSent by remember(feedbackKey) { mutableStateOf<Boolean?>(null) }
    var copiedFeedback by remember { mutableStateOf(false) }
    var isSharing by remember { mutableStateOf(false) }

    val cacertsIssue = isCacertsIssue(insight, analysis)
    val javaIssue = !cacertsIssue && isJavaVersionOrVendorIssue(insight, analysis)
    val exitCode = insight?.trigger?.exitCode?.takeIf { it >= 0 } ?: analysis.exitCode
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
                                val pills = remember(env) { CrashShareFormatter.buildEnvTags(env) }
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
                        if (onReanalyze != null) {
                            Spacer(Modifier.width(4.dp))
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .pressScale(0.92f)
                                    .clip(CircleShape)
                                    .background(if (isAnalyzing) IndigoSoft else FieldGray)
                                    .clickable(enabled = !isAnalyzing, onClick = onReanalyze),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isAnalyzing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(15.dp),
                                        strokeWidth = 2.dp,
                                        color = Indigo
                                    )
                                } else {
                                    Icon(
                                        Icons.Outlined.Refresh,
                                        contentDescription = stringResource(R.string.crash_reanalyze),
                                        tint = Indigo,
                                        modifier = Modifier.size(17.dp)
                                    )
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
                            isAnalyzing = isAnalyzing,
                            onReanalyze = onReanalyze,
                            onCopyText = {
                                copy(context, it)
                                copiedFeedback = true
                            },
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

                        // 推荐动作：分享完整日志（在 IO 线程按需构建，避免大日志阻塞打开弹窗）
                        Surface(
                            onClick = {
                                if (isSharing) return@Surface
                                isSharing = true
                                scope.launch {
                                    try {
                                        val (fullPayload, previewText) = withContext(Dispatchers.IO) {
                                            val thermalText = runCatching {
                                                val monitor = com.mineserve.mobile.McApplication.get(context).thermalMonitor
                                                monitor.formatCompactSummary(monitor.sampleNow())
                                            }.getOrNull()
                                            CrashShareFormatter.buildSharePayload(
                                                content = content,
                                                insight = insight,
                                                logView = logView,
                                                fallbackExitCode = exitCode,
                                                thermalSummary = thermalText
                                            ) to CrashShareFormatter.buildSharePreview(
                                                content = content,
                                                insight = insight,
                                                logView = logView,
                                                fallbackExitCode = exitCode
                                            )
                                        }
                                        share(context, fullPayload, shareTitle, previewText)
                                    } finally {
                                        isSharing = false
                                    }
                                }
                            },
                            shape = McShape.ControlCompact,
                            color = IndigoSoft,
                            modifier = Modifier.pressScale(0.95f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (isSharing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = Indigo
                                    )
                                } else {
                                    Icon(
                                        Icons.Outlined.IosShare,
                                        contentDescription = stringResource(R.string.crash_share_full),
                                        tint = Indigo,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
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

                    // 轻量范围说明：明确分享按钮仅发送环境信息与全部日志
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(horizontal = 2.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Info,
                            contentDescription = null,
                            tint = Muted,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            stringResource(R.string.crash_share_hint),
                            fontSize = 10.5.sp,
                            lineHeight = 14.sp,
                            color = Muted,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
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
    isAnalyzing: Boolean,
    onReanalyze: (() -> Unit)?,
    onCopyText: (String) -> Unit,
    onJumpToLine: (Int) -> Unit,
    onFixAction: (String) -> Unit,
    repairState: TrustStoreRepairUi,
    onRepairTrustStore: () -> Unit,
    feedbackSent: Boolean?,
    onFeedback: (Boolean) -> Unit
) {
    // 证书库损坏是唯一定性明确、且能 App 内一键自愈的问题，单独给一张高亮卡。
    val cacertsIssue = isCacertsIssue(insight, analysis)

    val reportKey = insight?.crashId ?: "fallback"
    var altExpanded by remember(reportKey, insight?.primaryCause?.confidence) {
        mutableStateOf(insight?.primaryCause?.confidence != "high")
    }
    var similarExpanded by remember(reportKey) { mutableStateOf(false) }
    var knowledgeExpanded by remember(reportKey) { mutableStateOf(false) }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 8.dp)
    ) {
        if (isAnalyzing) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(McShape.Row)
                        .background(IndigoSoft.copy(alpha = 0.65f))
                        .border(1.dp, Indigo.copy(alpha = 0.2f), McShape.Row)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = Indigo)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.crash_analyzing),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Indigo
                    )
                }
            }
        }

        if (insight == null) {
            item {
                CrashSectionCard(
                    containerColor = FieldGray.copy(alpha = 0.7f),
                    accentBorder = Line
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Outlined.Info, null, tint = Muted, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.crash_analysis_pending),
                            fontSize = 12.sp,
                            color = Muted,
                            modifier = Modifier.weight(1f)
                        )
                        if (onReanalyze != null && !isAnalyzing) {
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                onClick = onReanalyze,
                                shape = McShape.Chip,
                                color = IndigoSoft,
                                modifier = Modifier.pressScale(0.95f)
                            ) {
                                Text(
                                    stringResource(R.string.crash_reanalyze),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Indigo,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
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
                        Spacer(Modifier.height(5.dp))
                        Text(
                            finding.detail,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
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
            val fallbackExtraction = ExtractionInfo(
                firstException = analysis.firstException,
                causedBy = analysis.causedBy,
                components = analysis.components
            )
            if (hasExtractionData(fallbackExtraction)) {
                item { SectionTitle(stringResource(R.string.crash_extraction_title)) }
                item { CrashExtractionCard(fallbackExtraction, onCopyText) }
            }
            return@LazyColumn
        }

        // 1. 结论主卡（标题 + 置信度等级条 + 来源与范围标签 + 根因说明）
        item {
            val cause = insight.primaryCause
            val hasCause = cause != null
            val scopeText = formatSessionScope(insight.session.startedAt, insight.session.totalLines)
            CrashSectionCard(
                containerColor = if (hasCause) CoralSoft.copy(alpha = 0.28f) else FieldGray.copy(alpha = 0.65f),
                accentBorder = if (hasCause) Coral.copy(alpha = 0.30f) else Line
            ) {
                Row(
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            cause?.label ?: stringResource(R.string.crash_unknown_cause),
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.5.sp,
                            lineHeight = 22.sp,
                            color = if (hasCause) MaterialTheme.colorScheme.onSurface else Muted
                        )
                    }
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
                    cause?.let {
                        Surface(
                            color = IndigoSoft.copy(alpha = 0.85f),
                            shape = RoundedCornerShape(7.dp)
                        ) {
                            Text(
                                knowledgeSourceText(it.source),
                                fontSize = 10.sp,
                                color = Indigo,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(7.dp)
                    ) {
                        Text(
                            scopeText,
                            fontSize = 10.sp,
                            color = Muted,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                    if (insight.onlineEnriched) {
                        Surface(color = MintSoft, shape = RoundedCornerShape(7.dp)) {
                            Text(
                                stringResource(R.string.crash_online_enriched),
                                fontSize = 10.sp,
                                color = Mint,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                    if (insight.session.truncated) {
                        Surface(color = FieldGray, shape = RoundedCornerShape(7.dp)) {
                            Text(
                                stringResource(R.string.crash_scope_truncated),
                                fontSize = 10.sp,
                                color = Muted,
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

        // 2. 一键修复：证书库损坏时最显眼的位置（下面修复列表会去重跳过同名卡片）
        if (cacertsIssue) {
            item { TrustStoreRepairCard(repairState, onRepairTrustStore) }
        }

        // 3. 修复建议（去除与 TrustStoreRepairCard 重复的条目）
        val displayedFixes = if (cacertsIssue) {
            insight.fixes.filterNot { it.id == "repair-truststore" }
        } else {
            insight.fixes
        }
        if (displayedFixes.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.crash_fixes_title)) }
            items(displayedFixes, key = { "fix-${it.id}" }) { fix ->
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
                                    stringResource(R.string.crash_fix_risk, riskText(fix.risk)),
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
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(McShape.Small)
                                .background(MintSoft.copy(alpha = 0.45f))
                                .padding(horizontal = 9.dp, vertical = 6.dp)
                        ) {
                            Text(
                                stringResource(R.string.crash_fix_effect, it),
                                fontSize = 11.sp,
                                lineHeight = 15.5.sp,
                                color = Mint,
                                fontWeight = FontWeight.Medium
                            )
                        }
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

        // 4. 结构化异常与线索（首个异常 / Caused by / Java 要求 / 涉及组件）
        if (hasExtractionData(insight.extraction)) {
            item { SectionTitle(stringResource(R.string.crash_extraction_title)) }
            item { CrashExtractionCard(insight.extraction, onCopyText) }
        }

        // 5. 证据（会话内证据可点击精准跳转；诊断附录证据标注来源避免误跳）
        val evidence = insight.primaryCause?.evidence.orEmpty()
        if (evidence.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.crash_evidence_title)) }
            items(evidence, key = { "ev-${it.line}-${it.text.take(12)}" }) { ev ->
                val canLocate = ev.line > 0
                MonospaceCodeWell(
                    modifier = if (canLocate) {
                        Modifier
                            .pressScale(0.985f)
                            .clickable { onJumpToLine((ev.line - 1).coerceAtLeast(0)) }
                    } else {
                        Modifier
                    }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = if (canLocate) DarkTerminalPalette.accent.copy(alpha = 0.18f)
                            else DarkTerminalPalette.logWarning.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                if (canLocate) "L${ev.line}" else stringResource(R.string.crash_evidence_appendix),
                                fontSize = 10.sp,
                                color = if (canLocate) DarkTerminalPalette.accent else DarkTerminalPalette.logWarning,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        if (canLocate) {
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

        // 6. 运行环境快照
        item { SectionTitle(stringResource(R.string.crash_env_title)) }
        item { CrashEnvCard(insight.env) }

        // 7. 其他可能（高置信度主因时默认折叠，保持版面清爽）
        if (insight.cause.alternatives.isNotEmpty()) {
            item {
                CollapsibleCrashSection(
                    title = stringResource(R.string.crash_alternatives_title),
                    count = insight.cause.alternatives.size,
                    expanded = altExpanded,
                    onToggle = { altExpanded = !altExpanded }
                ) {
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
                        alt.explain.takeIf { it.isNotBlank() }?.let {
                            Spacer(Modifier.height(3.dp))
                            Text(
                                it,
                                fontSize = 11.5.sp,
                                lineHeight = 16.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        alt.rejectedReason?.takeIf { it.isNotBlank() }?.let {
                            Spacer(Modifier.height(3.dp))
                            Text(it, fontSize = 11.sp, lineHeight = 15.5.sp, color = Muted)
                        }
                    }
                }
            }
        }

        // 8. 相似历史（默认折叠，带相似度进度条）
        if (insight.similar.isNotEmpty()) {
            item {
                CollapsibleCrashSection(
                    title = stringResource(R.string.crash_similar_title),
                    count = insight.similar.size,
                    expanded = similarExpanded,
                    onToggle = { similarExpanded = !similarExpanded }
                ) {
                    insight.similar.forEachIndexed { idx, sim ->
                        if (idx > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 8.dp),
                                color = Line.copy(alpha = 0.5f)
                            )
                        }
                        val pct = (sim.similarity * 100).toInt().coerceIn(0, 100)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                sim.causeLabel,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "$pct%",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = Indigo
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(McShape.Circle)
                                .background(FieldGray)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(fraction = pct / 100f)
                                    .height(4.dp)
                                    .clip(McShape.Circle)
                                    .background(Indigo)
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${sim.crashId} · ${resolutionText(sim.resolution)}",
                            fontSize = 10.5.sp,
                            color = Muted
                        )
                    }
                }
            }
        }

        // 9. 知识来源与分析统计（默认折叠）
        if (insight.knowledge.isNotEmpty() || insight.stats.rulesEvaluated > 0) {
            item {
                CollapsibleCrashSection(
                    title = stringResource(R.string.crash_knowledge_title),
                    count = insight.knowledge.size.takeIf { it > 0 },
                    expanded = knowledgeExpanded,
                    onToggle = { knowledgeExpanded = !knowledgeExpanded }
                ) {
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
                        if (insight.stats.rulesEvaluated > 0) {
                            if (insight.knowledge.isNotEmpty()) {
                                HorizontalDivider(color = Line.copy(alpha = 0.45f), modifier = Modifier.padding(vertical = 2.dp))
                            }
                            Text(
                                stringResource(
                                    R.string.crash_stats_summary,
                                    insight.stats.rulesEvaluated,
                                    insight.stats.rulesMatched,
                                    insight.stats.casesCompared
                                ),
                                fontSize = 10.5.sp,
                                color = Muted
                            )
                        }
                    }
                }
            }
        }

        // 10. 反馈闭环卡片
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

private fun hasExtractionData(ext: ExtractionInfo): Boolean =
    !ext.firstException.isNullOrBlank() ||
        ext.causedBy.isNotEmpty() ||
        ext.classVersion != null ||
        ext.components.isNotEmpty()

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CrashExtractionCard(
    extraction: ExtractionInfo,
    onCopyText: (String) -> Unit
) {
    CrashSectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            extraction.firstException?.takeIf { it.isNotBlank() }?.let { first ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.crash_extraction_first),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Muted,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            Icons.Outlined.ContentCopy,
                            contentDescription = stringResource(R.string.crash_copy),
                            tint = Muted,
                            modifier = Modifier
                                .size(14.dp)
                                .clickable { onCopyText(first) }
                        )
                    }
                    MonospaceCodeWell(
                        modifier = Modifier.clickable { onCopyText(first) }
                    ) {
                        Text(
                            first,
                            fontSize = 11.sp,
                            lineHeight = 15.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = DarkTerminalPalette.logError,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            if (extraction.causedBy.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(R.string.crash_extraction_caused_by),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Muted
                    )
                    extraction.causedBy.forEachIndexed { idx, causeLine ->
                        Row(
                            verticalAlignment = Alignment.Top,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(FieldGray.copy(alpha = 0.75f))
                                .padding(horizontal = 8.dp, vertical = 5.dp)
                        ) {
                            Text(
                                "${idx + 1}.",
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = Coral,
                                modifier = Modifier.padding(end = 6.dp)
                            )
                            Text(
                                causeLine,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
            extraction.classVersion?.let { javaVer ->
                Surface(
                    color = IndigoSoft,
                    shape = RoundedCornerShape(7.dp)
                ) {
                    Text(
                        stringResource(R.string.crash_extraction_java_req, javaVer),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Indigo,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
            if (extraction.components.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        stringResource(R.string.crash_extraction_components),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Muted
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        extraction.components.forEach { comp ->
                            Surface(
                                color = FieldGray,
                                shape = RoundedCornerShape(6.dp),
                                border = BorderStroke(0.5.dp, Line.copy(alpha = 0.8f))
                            ) {
                                Text(
                                    comp,
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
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
private fun CrashEnvCard(env: EnvInfo) {
    val coreText = CrashShareFormatter.formatCoreSummary(env)
    val mcText = env.mcVersion.trim()
    val coreRowValue = if (mcText.isNotEmpty() && !coreText.contains(mcText, ignoreCase = true)) {
        "$coreText (MC $mcText)"
    } else {
        coreText
    }
    val javaRowValue = buildString {
        if (env.javaVersion.isNotBlank()) append("Java ${env.javaVersion.trim()}")
        if (env.javaVendor.isNotBlank()) {
            if (isNotEmpty()) append(" · ")
            append(env.javaVendor.trim())
        }
    }.ifBlank { "-" }
    val deviceRowValue = listOfNotNull(
        env.device.trim().takeIf { it.isNotEmpty() },
        env.android.trim().takeIf { it.isNotEmpty() }?.let { "Android $it" },
        env.abi.trim().takeIf { it.isNotEmpty() }
    ).joinToString(" · ").ifBlank { "-" }

    CrashSectionCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            EnvInfoRow(stringResource(R.string.crash_env_core), coreRowValue)
            EnvInfoRow(stringResource(R.string.crash_env_java), javaRowValue)
            if (env.heapMb > 0) {
                EnvInfoRow(stringResource(R.string.crash_env_heap), "-Xmx ${env.heapMb} MB")
            }
            EnvInfoRow(stringResource(R.string.crash_env_device), deviceRowValue)
        }
    }
}

@Composable
private fun EnvInfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            label,
            fontSize = 11.sp,
            color = Muted,
            modifier = Modifier.width(74.dp)
        )
        Text(
            value,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun CollapsibleCrashSection(
    title: String,
    count: Int?,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = McShape.Row,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, Line.copy(alpha = 0.65f))
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    title,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                if (count != null && count > 0) {
                    Surface(
                        color = FieldGray,
                        shape = McShape.Circle
                    ) {
                        Text(
                            "$count",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = Muted,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                }
                Icon(
                    if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                    contentDescription = null,
                    tint = Muted,
                    modifier = Modifier.size(18.dp)
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                ) {
                    HorizontalDivider(color = Line.copy(alpha = 0.45f), modifier = Modifier.padding(bottom = 8.dp))
                    content()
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
        val scopeHeader = logView?.let { formatSessionScope(it.startedAt, lines.size) }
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
                        append(scopeHeader)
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
    val (color, bg, filledBars) = when (confidence) {
        "high" -> Triple(Indigo, IndigoSoft, 3)
        "medium" -> Triple(Muted, FieldGray, 2)
        else -> Triple(Coral, CoralSoft, 1)
    }
    Surface(color = bg, shape = McShape.Circle) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                repeat(3) { idx ->
                    Box(
                        modifier = Modifier
                            .size(width = 4.dp, height = (6 + idx * 2).dp)
                            .clip(RoundedCornerShape(1.5.dp))
                            .background(if (idx < filledBars) color else color.copy(alpha = 0.22f))
                    )
                }
            }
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
private fun riskText(risk: String): String = stringResource(
    when (risk) {
        "high" -> R.string.crash_risk_high
        "medium" -> R.string.crash_risk_medium
        else -> R.string.crash_risk_low
    }
)

@Composable
private fun formatSessionScope(startedAt: Long, totalLines: Int): String =
    if (startedAt > 0L) {
        stringResource(R.string.crash_scope_current, formatTime(startedAt), totalLines)
    } else {
        stringResource(R.string.crash_scope_lines, totalLines)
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
private fun isCacertsIssue(insight: CrashInsight?, analysis: CrashReportAnalyzer.Analysis): Boolean =
    insight?.let {
        it.primaryCause?.ruleId == "java-cacerts-broken" || it.fixes.any { fix -> fix.id == "repair-truststore" }
    } ?: analysis.findings.any { it.label.contains("证书") }

private val JAVA_ACTION_RULE_IDS = setOf(
    "java-class-version",
    "java-version-required",
    "java-version-too-high",
    "fcl-libinstrument-crash",
    "heap-tag-truncated"
)

private fun isJavaVersionOrVendorIssue(insight: CrashInsight?, analysis: CrashReportAnalyzer.Analysis): Boolean {
    val primaryRule = insight?.primaryCause?.ruleId
    if (primaryRule != null) {
        return primaryRule in JAVA_ACTION_RULE_IDS
    }
    return analysis.findings.any {
        it.label.startsWith("Java") && !it.label.contains("证书") && !it.label.contains("JNA")
    }
}

private suspend fun share(context: Context, text: String, title: String, previewText: String? = null) {
    val uri = withContext(Dispatchers.IO) {
        runCatching {
            val dir = java.io.File(context.cacheDir, "crash-share").apply { mkdirs() }
            // 只留本次分享的产物，避免 cache 里堆历史日志。
            dir.listFiles()?.forEach { it.delete() }
            val file = java.io.File(dir, "minexa-crash-log.txt")
            file.writeText(text)
            androidx.core.content.FileProvider.getUriForFile(
                context, context.packageName + ".fileprovider", file
            )
        }.getOrNull()
    }

    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        // 有文件附件时 EXTRA_TEXT 只放精简摘要，避免社交软件同时发出超长文本墙与附件。
        putExtra(
            Intent.EXTRA_TEXT,
            if (uri != null && !previewText.isNullOrBlank()) previewText else clampForBinder(text)
        )
        if (uri != null) {
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    runCatching { context.startActivity(Intent.createChooser(send, title)) }
        // 一个能接 text/plain 的应用都没有（极简 ROM）时，退回剪贴板，别让按钮点了没反应。
        .onFailure { copy(context, text) }
}
