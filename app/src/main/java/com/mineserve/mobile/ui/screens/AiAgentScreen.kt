package com.mineserve.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.mineserve.mobile.ui.components.rememberSafeLauncherForActivityResult
import com.mineserve.mobile.ui.components.startActivitySafely
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PauseCircleOutline
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.mineserve.ai.api.AiApprovalDecision
import com.mineserve.ai.api.AiAttachment
import com.mineserve.ai.api.AiAuditEntry
import com.mineserve.ai.api.AiChatMessage
import com.mineserve.ai.api.AiContextSnapshot
import com.mineserve.ai.api.AiDiagnosticReportInfo
import com.mineserve.ai.api.AiExecutionPhase
import com.mineserve.ai.api.AiExecutionState
import com.mineserve.ai.api.AiMessageRole
import com.mineserve.ai.api.AiOperationMode
import com.mineserve.ai.api.AiPermissionMode
import com.mineserve.ai.api.AiQuickPrompt
import com.mineserve.ai.api.AiReasoningEffort
import com.mineserve.ai.api.AiSession
import com.mineserve.ai.api.AiToolCallRecord
import com.mineserve.ai.api.AiToolCallStatus
import com.mineserve.ai.api.AiToolRiskLevel
import com.mineserve.ai.api.AiWebSearchDepth
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.R
import com.mineserve.mobile.ai.AiAgentManager
import com.mineserve.mobile.ai.AiDiagnosticReporter
import com.mineserve.mobile.ai.AiExecutionSnapshotMapper
import com.mineserve.mobile.ai.SensitiveDataRedactor
import java.io.File
import com.mineserve.mobile.ui.McSurfaceCard
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.MonospaceCodeWell
import com.mineserve.mobile.ui.StatusDotPill
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.components.AiAmbientGlowBackdrop
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.pageSurface
import com.mineserve.mobile.ui.theme.Amber
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
import com.mineserve.mobile.ui.theme.DarkTerminalPalette
import com.mineserve.mobile.ui.theme.FieldBg
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.LocalGlassEnabled
import com.mineserve.mobile.ui.theme.LocalSkin
import com.mineserve.mobile.ui.theme.McIcon
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.MintSoft
import com.mineserve.mobile.ui.theme.Muted
import com.mineserve.mobile.ui.theme.SkyAccent
import com.mineserve.mobile.ui.theme.frostedGlass
import com.mineserve.mobile.ui.theme.pressScale
import com.mineserve.mobile.ui.theme.rememberTickHaptic
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val FALLBACK_QUICK_PROMPTS = listOf(
    AiQuickPrompt(
        id = "health",
        title = "全面体检与排障",
        subtitle = "检查运行环境、端口、磁盘与最新崩溃",
        prompt = "请对当前服务器和运行环境执行全面体检，查看运行状态与最近日志，汇总问题并给出修复建议。"
    ),
    AiQuickPrompt(
        id = "crash",
        title = "分析崩溃并定位修复",
        subtitle = "读取崩溃报告与上次启动堆栈",
        prompt = "帮我分析最近的崩溃报告和上次启动日志，找出根因并列出可执行的修复步骤。"
    ),
    AiQuickPrompt(
        id = "network",
        title = "公网穿透与端口巡检",
        subtitle = "核对监听端口、穿透通道与 FTP",
        prompt = "请检查当前服务器端口、内网穿透（FRP/Playit/STUN/EasyTier）和 FTP 服务状态，确认外部能否正常连接。"
    ),
    AiQuickPrompt(
        id = "perf",
        title = "服务端参数性能调优",
        subtitle = "审查 server.properties 与堆内存",
        prompt = "请读取当前服务器的 server.properties 和应用堆内存配置，提出适合手机端运行的调优方案。"
    )
)

/**
 * 独立 AI Agent 智能体对话界面：
 * - 实时流式输出 + 思考过程折叠
 * - 真实 Function Calling 执行轨迹卡片 + 后台长任务实时进度日志
 * - 内嵌高危操作审批卡片（允许一次 / 会话信任 / 拒绝）
 * - 实时执行状态栏（步数、当前操作、停止与中断恢复）
 * - 多会话抽屉 + Markdown 导出 + 操作审计日志面板 + 组件与密钥设置面板
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiAgentScreen(
    vm: McViewModel,
    @Suppress("UNUSED_PARAMETER") onBack: () -> Unit
) {
    val context = LocalContext.current
    val manager = remember(context) { (context.applicationContext as McApplication).aiAgentManager }
    LaunchedEffect(manager) { manager.ensureInitialized() }

    val compStatus by manager.componentStatus.collectAsState()
    val settings by manager.settings.collectAsState()
    val uiPrefs by manager.uiPrefs.collectAsState()
    val profiles by manager.profiles.collectAsState()
    val toolPack by manager.toolPack.collectAsState()
    val sessions by manager.sessions.collectAsState()
    val activeSession by manager.activeSession.collectAsState()
    val auditLog by manager.auditLog.collectAsState()
    val isBusy by manager.isBusy.collectAsState()
    val isCompacting by manager.isCompacting.collectAsState()
    val liveExec by manager.liveExecution.collectAsState()

    val serverState by vm.serverState.collectAsState()
    val mcConfig by vm.config.collectAsState()

    var inputText by remember { mutableStateOf("") }
    var pendingAttachments by remember { mutableStateOf<List<AiAttachment>>(emptyList()) }
    var pendingExportReport by remember { mutableStateOf<AiDiagnosticReportInfo?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var showSessions by remember { mutableStateOf(false) }
    var showAudit by remember { mutableStateOf(false) }
    var showContextSheet by remember { mutableStateOf(false) }
    var showModelSwitcher by remember { mutableStateOf(false) }
    var showReasoningMenu by remember { mutableStateOf(false) }
    var showSafetyMenu by remember { mutableStateOf(false) }
    val uiScope = rememberCoroutineScope()
    val tickHaptic = rememberTickHaptic()
    var confirmClearChat by remember { mutableStateOf(false) }
    var editingUserMsg by remember { mutableStateOf<AiChatMessage?>(null) }
    var editMsgDraft by remember { mutableStateOf("") }
    var contextSnapshot by remember { mutableStateOf<AiContextSnapshot?>(null) }

    val activeProfile = remember(profiles, settings.activeProfileId) {
        profiles.firstOrNull { it.id == settings.activeProfileId } ?: profiles.firstOrNull()
    }
    val listState = rememberLazyListState()
    val messages = activeSession?.messages.orEmpty()
    val execState = activeSession?.executionState ?: AiExecutionState()
    val lastAssistantId = remember(messages) {
        messages.lastOrNull { it.role == AiMessageRole.Assistant }?.id
    }

    // 与 ContextSheet 共用同一统计来源（仅在会话关键状态变化时后台刷新，确保顶部百分比与详情面板完全一致）
    var liveContextSnap by remember { mutableStateOf<AiContextSnapshot?>(null) }
    LaunchedEffect(
        activeSession?.id,
        activeSession?.updatedAtMs,
        activeSession?.messages?.size,
        activeSession?.compactedBeforeMessageId,
        activeSession?.loadedToolGroups?.size,
        settings.contextCharBudget,
        settings.operationMode,
        settings.toolLoadMode,
        settings.webSearchEnabled,
        compStatus.installed
    ) {
        liveContextSnap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            manager.inspectActiveContext()
        }
    }
    val approxContextPct = remember(liveContextSnap, settings.contextCharBudget) {
        val snap = liveContextSnap ?: return@remember 0
        val budget = snap.charBudget.coerceAtLeast(1)
        ((snap.effectiveTotalChars.toLong() * 100L) / budget).toInt().coerceIn(0, 100)
    }

    fun copyToClipboard(label: String, text: String, toastMsg: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
    }

    LaunchedEffect(
        messages.size,
        messages.lastOrNull()?.content?.length,
        messages.lastOrNull()?.toolCalls?.size,
        execState.pendingApprovalCallId,
        execState.phase
    ) {
        if (messages.isNotEmpty()) {
            // 等待内嵌审批卡完成首帧高度测量，避免在审批弹出瞬间滚动提前触发而漏掉按钮底部
            if (execState.pendingApprovalCallId != null) {
                kotlinx.coroutines.delay(80L)
            }
            // 滚到底部锚点 item（索引 messages.size），确保高危审批卡与长回复底部始终完整可见
            runCatching { listState.animateScrollToItem(messages.size) }
        }
    }

    val exportLauncher = rememberSafeLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri ->
        if (uri != null) {
            val md = manager.exportActiveSessionMarkdown()
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { it.write(md.toByteArray(Charsets.UTF_8)) }
                Toast.makeText(context, "已导出 Markdown 对话报告", Toast.LENGTH_SHORT).show()
            }.onFailure { e ->
                Toast.makeText(context, "导出失败：${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val attachLauncher = rememberSafeLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        uris.take(5).forEach { uri ->
            manager.importAttachment(uri) { res ->
                res.onSuccess { att ->
                    pendingAttachments = (pendingAttachments + att).take(5)
                }.onFailure { e ->
                    Toast.makeText(context, "导入附件失败：${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val exportDiagLauncher = rememberSafeLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val report = pendingExportReport
        pendingExportReport = null
        if (uri != null && report != null) {
            runCatching {
                val src = File(report.filePath)
                require(src.isFile) { "诊断文件不存在" }
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    src.inputStream().use { it.copyTo(out) }
                }
                Toast.makeText(context, "已另存反馈报告：${report.fileName}", Toast.LENGTH_SHORT).show()
            }.onFailure { e ->
                Toast.makeText(context, "另存失败：${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    Scaffold(
        containerColor = pageSurface(),
        contentWindowInsets = WindowInsets(0.dp)
    ) { innerPadding ->
        val density = LocalDensity.current
        var topOverlayHeightDp by remember { mutableStateOf(96.dp) }
        var bottomOverlayHeightDp by remember { mutableStateOf(96.dp) }
        val glassEnabled = LocalGlassEnabled.current
        val skin = LocalSkin.current
        val hasBackdrop = skin.assets.background != null
        val surfaceBase = MaterialTheme.colorScheme.surface
        val pageBg = MaterialTheme.colorScheme.background

        fun pillBg(accent: Color? = null, alpha: Float = if (glassEnabled) 0.72f else 0.96f): Color {
            val base = surfaceBase.copy(alpha = alpha)
            return if (accent != null) accent.copy(alpha = 0.11f).compositeOver(base) else base
        }

        @Composable
        fun Modifier.floatingChrome(
            shape: Shape,
            accent: Color? = null,
            alpha: Float = if (glassEnabled) 0.72f else 0.96f
        ): Modifier {
            return if (glassEnabled) {
                this.frostedGlass(
                    shape = shape,
                    enabled = true,
                    tint = pillBg(accent, alpha = alpha),
                    withRim = false
                )
            } else {
                this
            }
        }

        val needsSetup = !compStatus.installed || activeProfile == null
        val ambientGlowEnabled = uiPrefs.ambientGlowEnabled

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
        ) {
            // ── 细腻动态背景光晕层（可在 AI 设置中自由开关，零重组 GPU 绘制） ──
            AiAmbientGlowBackdrop(
                enabled = ambientGlowEnabled,
                phase = execState.phase,
                isBusy = isBusy,
                hasWallpaper = hasBackdrop,
                modifier = Modifier.fillMaxSize()
            )

            // ── 对话内容区 / 空会话欢迎页（全屏滚动，自然穿梭于透明悬浮顶底栏之后） ──
            if (messages.isEmpty()) {
                val quickPrompts = toolPack.quickPrompts.ifEmpty { FALLBACK_QUICK_PROMPTS }
                val quickPromptRows = remember(quickPrompts) { quickPrompts.chunked(2) }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = McSpacing.Page,
                        end = McSpacing.Page,
                        top = topOverlayHeightDp + McSpacing.CardGap,
                        bottom = bottomOverlayHeightDp + 12.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (needsSetup) {
                        item(key = "setup_guidance") {
                            SetupGuidanceCard(
                                installed = compStatus.installed,
                                installing = compStatus.installing,
                                progress = compStatus.progressPercent,
                                stage = compStatus.stage,
                                error = compStatus.error,
                                hasProfile = activeProfile != null,
                                onInstall = { manager.installOrUpdateComponents() },
                                onCancelInstall = { manager.cancelComponentInstall() },
                                onOpenSettings = { showSettings = true }
                            )
                        }
                    }
                    item(key = "welcome") {
                        WelcomeServerSummaryCard(
                            activeServer = mcConfig.activeCoreName ?: "未选择服务器",
                            isRunning = serverState.isRunning,
                            onlinePlayers = serverState.onlinePlayers,
                            maxPlayers = serverState.maxPlayers,
                            runtimeReady = compStatus.installed,
                            activeModelLabel = activeProfile?.let { it.model.ifBlank { it.name } },
                            onOpenSettings = { showSettings = true }
                        )
                    }
                    item(key = "quick_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "快捷自主运维",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Muted
                            )
                            Text(
                                text = "点击即刻执行",
                                fontSize = 11.sp,
                                color = Muted.copy(alpha = 0.78f)
                            )
                        }
                    }
                    items(
                        items = quickPromptRows,
                        key = { row -> row.joinToString("_") { it.id } }
                    ) { rowPrompts ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Max),
                            horizontalArrangement = Arrangement.spacedBy(McSpacing.Row)
                        ) {
                            rowPrompts.forEach { qp ->
                                QuickPromptTile(
                                    qp = qp,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight(),
                                    onClick = {
                                        tickHaptic()
                                        if (needsSetup) {
                                            showSettings = true
                                        } else {
                                            manager.sendUserMessage(qp.prompt)
                                        }
                                    }
                                )
                            }
                            if (rowPrompts.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = McSpacing.Page,
                        end = McSpacing.Page,
                        top = topOverlayHeightDp + McSpacing.CardGap,
                        bottom = bottomOverlayHeightDp + 12.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (needsSetup) {
                        item(key = "setup_guidance_active") {
                            SetupGuidanceCard(
                                installed = compStatus.installed,
                                installing = compStatus.installing,
                                progress = compStatus.progressPercent,
                                stage = compStatus.stage,
                                error = compStatus.error,
                                hasProfile = activeProfile != null,
                                onInstall = { manager.installOrUpdateComponents() },
                                onCancelInstall = { manager.cancelComponentInstall() },
                                onOpenSettings = { showSettings = true }
                            )
                        }
                    }
                    items(messages, key = { it.id }) { msg ->
                        ChatMessageItem(
                            message = msg,
                            isTurnRunning = isBusy,
                            isLastAssistant = msg.id == lastAssistantId,
                            onApprove = { manager.resolveApproval(it) },
                            onCopyText = { text, label -> copyToClipboard("ai_msg", text, label) },
                            onRegenerate = { manager.regenerateLastResponse() },
                            onEditUserMessage = { m ->
                                editingUserMsg = m
                                editMsgDraft = m.content
                            },
                            onDeleteMessage = { manager.deleteMessage(it) },
                            onShareReport = { report ->
                                val intent = AiDiagnosticReporter.buildShareIntent(context, report)
                                if (intent != null) {
                                    context.startActivitySafely(
                                        Intent.createChooser(intent, "发送问题反馈报告给作者"),
                                        unavailableMessageRes = R.string.err_activity_not_found_generic
                                    )
                                } else {
                                    Toast.makeText(context, "诊断文件已不存在", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onExportReport = { report ->
                                pendingExportReport = report
                                if (!exportDiagLauncher.launch(report.fileName)) {
                                    pendingExportReport = null
                                }
                            }
                        )
                    }
                    item(key = "bottom_anchor") {
                        Spacer(Modifier.height(4.dp))
                    }
                }

                AnimatedVisibility(
                    visible = listState.canScrollForward && messages.isNotEmpty(),
                    enter = fadeIn() + scaleIn(initialScale = 0.9f),
                    exit = fadeOut() + scaleOut(targetScale = 0.9f),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = McSpacing.Page, bottom = bottomOverlayHeightDp + 8.dp)
                        .zIndex(1.5f)
                ) {
                    Surface(
                        onClick = {
                            tickHaptic()
                            uiScope.launch { listState.animateScrollToItem(messages.size) }
                        },
                        shape = CircleShape,
                        color = if (glassEnabled) Color.Transparent else pillBg(alpha = 0.96f),
                        shadowElevation = if (glassEnabled) 0.dp else 4.dp,
                        border = BorderStroke(1.dp, Indigo.copy(alpha = 0.30f)),
                        modifier = Modifier.floatingChrome(CircleShape, alpha = 0.85f)
                    ) {
                        Row(
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                Icons.Outlined.KeyboardArrowDown,
                                contentDescription = "回到底部",
                                tint = Indigo,
                                modifier = Modifier.size(16.dp)
                            )
                            Text("回到底部", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Indigo)
                        }
                    }
                }
            }

            // ── 边缘渐隐过渡层（无壁纸时柔化滚动消息与悬浮栏之间的边界；光晕开启时略微通透以保留光场层次） ──
            if (!hasBackdrop) {
                val topScrimStrong = if (ambientGlowEnabled) 0.78f else 0.92f
                val topScrimMid = if (ambientGlowEnabled) 0.42f else 0.62f
                val botScrimMid = if (ambientGlowEnabled) 0.48f else 0.72f
                val botScrimStrong = if (ambientGlowEnabled) 0.84f else 0.95f
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(topOverlayHeightDp + 12.dp)
                        .zIndex(1f)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    pageBg.copy(alpha = topScrimStrong),
                                    pageBg.copy(alpha = topScrimMid),
                                    Color.Transparent
                                )
                            )
                        )
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(bottomOverlayHeightDp + 18.dp)
                        .zIndex(1f)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Transparent,
                                    pageBg.copy(alpha = botScrimMid),
                                    pageBg.copy(alpha = botScrimStrong)
                                )
                            )
                        )
                )
            }

            // ── 悬浮顶栏：标题胶囊 + 操作胶囊 + 遥测胶囊 + 运行状态条 ──
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .zIndex(2f)
                    .onSizeChanged { sz ->
                        val h = with(density) { sz.height.toDp() }
                        if (h > 0.dp) topOverlayHeightDp = h
                    }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(start = 56.dp, end = McSpacing.Page, top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val titleBorder = if (ambientGlowEnabled && isBusy) {
                        BorderStroke(
                            1.dp,
                            Brush.horizontalGradient(
                                listOf(Indigo.copy(alpha = 0.45f), SkyAccent.copy(alpha = 0.35f))
                            )
                        )
                    } else {
                        BorderStroke(1.dp, Line.copy(alpha = 0.62f))
                    }
                    Surface(
                        shape = CircleShape,
                        color = if (glassEnabled) Color.Transparent else pillBg(if (isBusy) Indigo else null),
                        shadowElevation = if (glassEnabled) 0.dp else 4.dp,
                        border = titleBorder,
                        modifier = Modifier
                            .height(40.dp)
                            .widthIn(max = 188.dp)
                            .floatingChrome(CircleShape, if (isBusy) Indigo else null)
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 8.dp, end = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(IndigoSoft.copy(alpha = 0.80f))
                                    .border(0.8.dp, Indigo.copy(alpha = 0.24f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_minexa_ai_glyph),
                                    contentDescription = null,
                                    tint = Indigo,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                            Text(
                                text = stringResource(R.string.ai_agent_title),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (execState.pendingApprovalCallId != null || isBusy) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(if (execState.pendingApprovalCallId != null) Coral else Mint)
                                )
                            }
                        }
                    }

                    Spacer(Modifier.weight(1f))

                    Surface(
                        shape = CircleShape,
                        color = if (glassEnabled) Color.Transparent else pillBg(),
                        shadowElevation = if (glassEnabled) 0.dp else 4.dp,
                        border = BorderStroke(1.dp, Line.copy(alpha = 0.65f)),
                        modifier = Modifier
                            .height(40.dp)
                            .floatingChrome(CircleShape)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = {
                                    tickHaptic()
                                    showSessions = true
                                },
                                modifier = Modifier.size(McIcon.TouchCompact)
                            ) {
                                Icon(Icons.Outlined.History, "会话列表", tint = Indigo, modifier = Modifier.size(19.dp))
                            }
                            IconButton(
                                onClick = {
                                    tickHaptic()
                                    manager.createSession()
                                },
                                enabled = !isBusy,
                                modifier = Modifier.size(McIcon.TouchCompact)
                            ) {
                                Icon(
                                    Icons.Outlined.Add,
                                    "新对话",
                                    tint = if (isBusy) Muted.copy(alpha = 0.45f) else Indigo,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            IconButton(
                                onClick = {
                                    tickHaptic()
                                    showAudit = true
                                },
                                modifier = Modifier.size(McIcon.TouchCompact)
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.ReceiptLong, "操作日志", tint = Indigo, modifier = Modifier.size(19.dp))
                            }
                            Box(contentAlignment = Alignment.Center) {
                                IconButton(
                                    onClick = {
                                        tickHaptic()
                                        showSettings = true
                                    },
                                    modifier = Modifier.size(McIcon.TouchCompact)
                                ) {
                                    Icon(Icons.Outlined.Tune, "AI 配置", tint = Indigo, modifier = Modifier.size(19.dp))
                                }
                                if (needsSetup) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(top = 6.dp, end = 6.dp)
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(Coral)
                                    )
                                }
                            }
                        }
                    }
                }

                // 遥测胶囊行（模型 / 安全挡位 / 上下文预算）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = McSpacing.Page, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(McSpacing.CardGap),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = if (glassEnabled) Color.Transparent else pillBg(Indigo),
                        shadowElevation = if (glassEnabled) 0.dp else 2.dp,
                        border = BorderStroke(1.dp, Indigo.copy(alpha = 0.28f)),
                        modifier = Modifier
                            .heightIn(min = 32.dp)
                            .widthIn(max = 188.dp)
                            .floatingChrome(CircleShape, Indigo),
                        onClick = {
                            tickHaptic()
                            if (profiles.isEmpty()) showSettings = true else showModelSwitcher = true
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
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
                                text = activeProfile?.model?.ifBlank { activeProfile.name } ?: "配置模型",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Indigo,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Icon(
                                Icons.Outlined.ArrowDropDown,
                                contentDescription = "切换模型",
                                tint = Indigo,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }

                    Box {
                        val safetyAccent = when (settings.permissionMode) {
                            AiPermissionMode.Strict -> Indigo
                            AiPermissionMode.Standard -> Mint
                            AiPermissionMode.FullTrust -> Coral
                        }
                        val safetyLabel = when (settings.permissionMode) {
                            AiPermissionMode.Strict -> "严格"
                            AiPermissionMode.Standard -> "标准"
                            AiPermissionMode.FullTrust -> "完全信任"
                        }
                        Surface(
                            shape = CircleShape,
                            color = if (glassEnabled) Color.Transparent else pillBg(safetyAccent),
                            shadowElevation = if (glassEnabled) 0.dp else 2.dp,
                            border = BorderStroke(1.dp, safetyAccent.copy(alpha = 0.34f)),
                            modifier = Modifier
                                .heightIn(min = 32.dp)
                                .floatingChrome(CircleShape, safetyAccent),
                            onClick = {
                                tickHaptic()
                                showSafetyMenu = true
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = if (settings.permissionMode == AiPermissionMode.Strict) {
                                        Icons.Outlined.Lock
                                    } else {
                                        Icons.Outlined.Shield
                                    },
                                    contentDescription = "安全挡位",
                                    tint = safetyAccent,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = safetyLabel,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = safetyAccent,
                                    maxLines = 1
                                )
                                Icon(
                                    Icons.Outlined.ArrowDropDown,
                                    contentDescription = null,
                                    tint = safetyAccent,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = showSafetyMenu,
                            onDismissRequest = { showSafetyMenu = false }
                        ) {
                            val tierOptions = listOf(
                                Triple(AiPermissionMode.Strict, "严格模式（仅只读自动）", Indigo),
                                Triple(AiPermissionMode.Standard, "标准安全（高危弹窗确认）", Mint),
                                Triple(AiPermissionMode.FullTrust, "完全信任（全自动免确认）", Coral)
                            )
                            tierOptions.forEach { (mode, title, tintColor) ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = title,
                                            fontSize = 13.sp,
                                            fontWeight = if (settings.permissionMode == mode) FontWeight.Bold else FontWeight.Normal,
                                            color = if (settings.permissionMode == mode) tintColor else Color.Unspecified
                                        )
                                    },
                                    onClick = {
                                        manager.setPermissionMode(mode)
                                        showSafetyMenu = false
                                        if (mode == AiPermissionMode.FullTrust) {
                                            Toast.makeText(
                                                context,
                                                "已切换为「完全信任」：所有工具操作将自动执行",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    }
                                )
                            }
                        }
                    }

                    val totalTok = (activeSession?.totalInputTokens ?: 0L) + (activeSession?.totalOutputTokens ?: 0L)
                    val ctxAccent = contextUsageColor(approxContextPct)
                    Surface(
                        shape = CircleShape,
                        color = if (glassEnabled) Color.Transparent else pillBg(ctxAccent),
                        shadowElevation = if (glassEnabled) 0.dp else 2.dp,
                        border = BorderStroke(1.dp, ctxAccent.copy(alpha = 0.28f)),
                        modifier = Modifier
                            .heightIn(min = 32.dp)
                            .floatingChrome(CircleShape, ctxAccent),
                        onClick = {
                            tickHaptic()
                            contextSnapshot = manager.inspectActiveContext()
                            showContextSheet = true
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(Icons.Outlined.DataUsage, contentDescription = null, tint = ctxAccent, modifier = Modifier.size(13.dp))
                            Text(
                                text = buildString {
                                    append("$approxContextPct%")
                                    if (totalTok > 0L) append(" · ${formatTokenCount(totalTok)}")
                                },
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = ctxAccent,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                maxLines = 1
                            )
                            Box(
                                modifier = Modifier
                                    .width(18.dp)
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(ctxAccent.copy(alpha = 0.20f))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth((approxContextPct / 100f).coerceIn(0.08f, 1f))
                                        .clip(CircleShape)
                                        .background(ctxAccent)
                                )
                            }
                        }
                    }
                }

                if (approxContextPct >= 75 && !isBusy && messages.isNotEmpty()) {
                    val warnColor = contextUsageColor(approxContextPct)
                    Surface(
                        shape = McShape.Small,
                        color = if (glassEnabled) Color.Transparent else pillBg(warnColor, alpha = 0.96f),
                        shadowElevation = if (glassEnabled) 0.dp else 2.dp,
                        border = BorderStroke(1.dp, warnColor.copy(alpha = 0.30f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = McSpacing.Page, vertical = 2.dp)
                            .floatingChrome(McShape.Small, warnColor, alpha = 0.82f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.Compress, null, tint = warnColor, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (settings.autoCompactEnabled) {
                                    "上下文已占 $approxContextPct%（达 ${settings.autoCompactThresholdPercent}% 自动压缩）"
                                } else {
                                    "上下文已占 $approxContextPct%，建议压缩早期历史以节省 Token"
                                },
                                fontSize = 11.sp,
                                color = warnColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    contextSnapshot = manager.inspectActiveContext()
                                    showContextSheet = true
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                            ) { Text("管理", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = warnColor) }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = execState.phase != AiExecutionPhase.Idle,
                    enter = fadeIn(tween(180)) + expandVertically(tween(220)),
                    exit = fadeOut(tween(160)) + shrinkVertically(tween(200))
                ) {
                    ExecutionStatusBanner(
                        state = execState,
                        liveSnapshot = liveExec,
                        isBusy = isBusy,
                        onStop = { manager.stopActiveRun() },
                        onResume = { manager.resumeActiveSession() }
                    )
                }
            }

            // ── 悬浮底栏：能力开关条 + 统一输入坞（内嵌附件） ──
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .zIndex(2f)
                    .onSizeChanged { sz ->
                        val h = with(density) { sz.height.toDp() }
                        if (h > 0.dp) bottomOverlayHeightDp = h
                    }
                    .navigationBarsPadding()
                    .padding(bottom = 8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = McSpacing.Page, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(McSpacing.CardGap),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val modeLabel = when (settings.operationMode) {
                        AiOperationMode.ToolsOnly -> "仅工具"
                        AiOperationMode.UiOnly -> "仅界面"
                        AiOperationMode.ToolsFirstUiFallback -> "工具为主"
                    }
                    Surface(
                        onClick = {
                            tickHaptic()
                            val next = when (settings.operationMode) {
                                AiOperationMode.ToolsFirstUiFallback -> AiOperationMode.ToolsOnly
                                AiOperationMode.ToolsOnly -> AiOperationMode.UiOnly
                                AiOperationMode.UiOnly -> AiOperationMode.ToolsFirstUiFallback
                            }
                            manager.setOperationMode(next)
                        },
                        shape = CircleShape,
                        color = if (glassEnabled) Color.Transparent else pillBg(Indigo),
                        shadowElevation = if (glassEnabled) 0.dp else 2.dp,
                        border = BorderStroke(1.dp, Indigo.copy(alpha = 0.28f)),
                        modifier = Modifier
                            .heightIn(min = 32.dp)
                            .floatingChrome(CircleShape, Indigo)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                if (settings.operationMode == AiOperationMode.UiOnly) Icons.Outlined.TouchApp else Icons.Outlined.Build,
                                contentDescription = null,
                                tint = Indigo,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(modeLabel, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Indigo)
                        }
                    }
                    Box {
                        val reasoningActive = settings.reasoningEffort != AiReasoningEffort.Auto && settings.reasoningEffort != AiReasoningEffort.Off
                        Surface(
                            onClick = {
                                tickHaptic()
                                showReasoningMenu = true
                            },
                            shape = CircleShape,
                            color = if (glassEnabled) Color.Transparent else pillBg(if (reasoningActive) Indigo else null),
                            shadowElevation = if (glassEnabled) 0.dp else 2.dp,
                            border = BorderStroke(
                                1.dp,
                                if (reasoningActive) Indigo.copy(alpha = 0.36f) else Line.copy(alpha = 0.58f)
                            ),
                            modifier = Modifier
                                .heightIn(min = 32.dp)
                                .floatingChrome(CircleShape, if (reasoningActive) Indigo else null)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Psychology,
                                    contentDescription = null,
                                    tint = if (reasoningActive) Indigo else Muted,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    "思考·${reasoningEffortLabel(settings.reasoningEffort)}",
                                    fontSize = 11.sp,
                                    fontWeight = if (reasoningActive) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (reasoningActive) Indigo else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = showReasoningMenu,
                            onDismissRequest = { showReasoningMenu = false }
                        ) {
                            val options = listOf(
                                AiReasoningEffort.Auto to "自动（跟随模型默认）",
                                AiReasoningEffort.Off to "关闭（最快 / 省 Token）",
                                AiReasoningEffort.Low to "低（轻量思考）",
                                AiReasoningEffort.Medium to "中（均衡推理）",
                                AiReasoningEffort.High to "高（深度排错）"
                            )
                            options.forEach { (eff, title) ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = title,
                                            fontSize = 13.sp,
                                            fontWeight = if (settings.reasoningEffort == eff) FontWeight.Bold else FontWeight.Normal,
                                            color = if (settings.reasoningEffort == eff) Indigo else Color.Unspecified
                                        )
                                    },
                                    onClick = {
                                        manager.setReasoningEffort(eff)
                                        showReasoningMenu = false
                                    }
                                )
                            }
                        }
                    }
                    Surface(
                        onClick = {
                            tickHaptic()
                            manager.setWebSearchEnabled(!settings.webSearchEnabled)
                        },
                        shape = CircleShape,
                        color = if (glassEnabled) Color.Transparent else pillBg(if (settings.webSearchEnabled) Mint else null),
                        shadowElevation = if (glassEnabled) 0.dp else 2.dp,
                        border = BorderStroke(
                            1.dp,
                            if (settings.webSearchEnabled) Mint.copy(alpha = 0.42f) else Line.copy(alpha = 0.58f)
                        ),
                        modifier = Modifier
                            .heightIn(min = 32.dp)
                            .floatingChrome(CircleShape, if (settings.webSearchEnabled) Mint else null)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(if (settings.webSearchEnabled) Mint else Muted.copy(alpha = 0.45f))
                            )
                            Icon(
                                Icons.Outlined.Language,
                                contentDescription = null,
                                tint = if (settings.webSearchEnabled) Mint else Muted,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                when {
                                    !settings.webSearchEnabled -> "联网关"
                                    settings.webSearchDepth == AiWebSearchDepth.Deep -> "联网·深读"
                                    else -> "联网"
                                },
                                fontSize = 11.sp,
                                fontWeight = if (settings.webSearchEnabled) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (settings.webSearchEnabled) Mint else Muted
                            )
                        }
                    }
                    Surface(
                        onClick = {
                            tickHaptic()
                            manager.setVisionEnabled(!settings.visionEnabled)
                        },
                        shape = CircleShape,
                        color = if (glassEnabled) Color.Transparent else pillBg(if (settings.visionEnabled) Indigo else null),
                        shadowElevation = if (glassEnabled) 0.dp else 2.dp,
                        border = BorderStroke(
                            1.dp,
                            if (settings.visionEnabled) Indigo.copy(alpha = 0.36f) else Line.copy(alpha = 0.58f)
                        ),
                        modifier = Modifier
                            .heightIn(min = 32.dp)
                            .floatingChrome(CircleShape, if (settings.visionEnabled) Indigo else null)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                if (settings.visionEnabled) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                contentDescription = null,
                                tint = if (settings.visionEnabled) Indigo else Muted,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                if (settings.visionEnabled) "视觉" else "视觉关",
                                fontSize = 11.sp,
                                fontWeight = if (settings.visionEnabled) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (settings.visionEnabled) Indigo else Muted
                            )
                        }
                    }
                }

                val dockActive = inputText.isNotBlank() || pendingAttachments.isNotEmpty()
                val dockShape = RoundedCornerShape(24.dp)
                val dockBorder = when {
                    ambientGlowEnabled && (isBusy || dockActive) -> BorderStroke(
                        1.15.dp,
                        Brush.horizontalGradient(
                            listOf(
                                Indigo.copy(alpha = 0.52f),
                                (if (isBusy) Mint else SkyAccent).copy(alpha = 0.42f),
                                Indigo.copy(alpha = 0.46f)
                            )
                        )
                    )
                    dockActive -> BorderStroke(1.dp, Indigo.copy(alpha = 0.45f))
                    else -> BorderStroke(1.dp, Line.copy(alpha = 0.65f))
                }
                Surface(
                    shape = dockShape,
                    color = if (glassEnabled) Color.Transparent else pillBg(alpha = 0.98f),
                    shadowElevation = if (glassEnabled) 0.dp else 6.dp,
                    border = dockBorder,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = McSpacing.Page)
                        .floatingChrome(dockShape, alpha = 0.80f)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize()
                    ) {
                        if (pendingAttachments.isNotEmpty()) {
                            val hasImageWithoutVision = pendingAttachments.any { it.isImage } && !settings.visionEnabled
                            if (hasImageWithoutVision) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(IndigoSoft.copy(alpha = 0.42f))
                                        .padding(horizontal = 12.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "已附带图片，但「视觉」已关闭（图片不会发给模型）",
                                        fontSize = 11.sp,
                                        color = Indigo,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        onClick = { manager.setVisionEnabled(true) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                    ) { Text("开启视觉", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                pendingAttachments.forEach { att ->
                                    Surface(
                                        shape = McShape.Small,
                                        color = IndigoSoft.copy(alpha = 0.55f),
                                        border = BorderStroke(1.dp, Indigo.copy(alpha = 0.24f))
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                if (att.isImage) Icons.Outlined.Image else Icons.Outlined.Description,
                                                contentDescription = null,
                                                tint = Indigo,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                att.displayName.take(20),
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                "${(att.sizeBytes / 1024).coerceAtLeast(1)}KB",
                                                fontSize = 10.sp,
                                                color = Muted
                                            )
                                            Surface(
                                                onClick = {
                                                    pendingAttachments = pendingAttachments.filterNot { it.id == att.id }
                                                    manager.removeAttachmentFile(att)
                                                },
                                                shape = CircleShape,
                                                color = Color.Transparent
                                            ) {
                                                Icon(
                                                    Icons.Outlined.Close,
                                                    contentDescription = "移除附件",
                                                    tint = Muted,
                                                    modifier = Modifier
                                                        .padding(3.dp)
                                                        .size(13.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(color = Line.copy(alpha = 0.35f))
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 4.dp, end = 5.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            IconButton(
                                onClick = { attachLauncher.launch(arrayOf("*/*")) },
                                enabled = !isBusy,
                                modifier = Modifier.size(McIcon.Touch)
                            ) {
                                Icon(
                                    Icons.Outlined.AttachFile,
                                    "上传文件或图片",
                                    tint = if (isBusy) Muted.copy(alpha = 0.45f) else Indigo,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            BasicTextField(
                                value = inputText,
                                onValueChange = { inputText = it },
                                maxLines = 5,
                                textStyle = TextStyle(
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp
                                ),
                                cursorBrush = SolidColor(Indigo),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 40.dp)
                                    .padding(vertical = 9.dp),
                                decorationBox = { innerTextField ->
                                    Box(contentAlignment = Alignment.CenterStart) {
                                        if (inputText.isEmpty()) {
                                            Text(
                                                text = when {
                                                    compStatus.installed && activeProfile != null -> "输入指令或上传日志 / 配置 / 图片…"
                                                    !compStatus.installed && activeProfile == null -> "请先下载 AI 组件并配置模型密钥…"
                                                    !compStatus.installed -> "请先下载 AI 运行时组件…"
                                                    else -> "请先在右上角配置模型与 API Key…"
                                                },
                                                fontSize = 13.5.sp,
                                                color = Muted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        innerTextField()
                                    }
                                }
                            )
                            if (isBusy) {
                                Button(
                                    onClick = {
                                        tickHaptic()
                                        manager.stopActiveRun()
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Coral,
                                        contentColor = MaterialTheme.colorScheme.onTertiary
                                    ),
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(0.dp),
                                    modifier = Modifier
                                        .size(McIcon.Touch)
                                        .pressScale(pressedScale = 0.94f)
                                ) {
                                    Icon(Icons.Outlined.Stop, "停止", modifier = Modifier.size(18.dp))
                                }
                            } else {
                                val canSend = (inputText.isNotBlank() || pendingAttachments.isNotEmpty()) &&
                                    compStatus.installed && activeProfile != null
                                Button(
                                    onClick = {
                                        tickHaptic()
                                        val prompt = inputText.trim()
                                        val atts = pendingAttachments
                                        if (prompt.isNotEmpty() || atts.isNotEmpty()) {
                                            inputText = ""
                                            pendingAttachments = emptyList()
                                            manager.sendUserMessage(prompt, atts)
                                        }
                                    },
                                    enabled = canSend,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = Indigo,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
                                        disabledContainerColor = FieldBg,
                                        disabledContentColor = Muted.copy(alpha = 0.55f)
                                    ),
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(0.dp),
                                    modifier = Modifier
                                        .size(McIcon.Touch)
                                        .pressScale(pressedScale = 0.94f)
                                ) {
                                    Icon(Icons.AutoMirrored.Outlined.Send, "发送", modifier = Modifier.size(17.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSettings) {
        AiAgentSettingsSheet(
            manager = manager,
            onDismiss = { showSettings = false }
        )
    }

    if (showSessions) {
        AiSessionsSheet(
            sessions = sessions,
            activeSessionId = activeSession?.id.orEmpty(),
            onSelect = {
                manager.selectSession(it)
                showSessions = false
            },
            onCreate = {
                manager.createSession()
                showSessions = false
            },
            onRename = { id, title -> manager.renameSession(id, title) },
            onDelete = { manager.deleteSession(it) },
            onExportMarkdown = {
                val safeTitle = (activeSession?.title ?: "ai-session")
                    .replace(Regex("[^\\p{L}\\p{N}_-]"), "_")
                    .take(24)
                    .ifBlank { "ai-session" }
                exportLauncher.launch("Mineoxa_AI_$safeTitle.md")
            },
            onCopyMarkdown = {
                val md = manager.exportActiveSessionMarkdown()
                copyToClipboard("ai_session", md, "已复制 Markdown 对话内容")
            },
            onClearCurrent = {
                showSessions = false
                confirmClearChat = true
            },
            onDismiss = { showSessions = false }
        )
    }

    if (showAudit) {
        AiAuditLogSheet(
            entries = auditLog,
            onClear = { manager.clearAuditLog() },
            onDismiss = { showAudit = false }
        )
    }

    if (showContextSheet) {
        val snap = contextSnapshot ?: manager.inspectActiveContext()
        AiContextSheet(
            snapshot = snap,
            settings = settings,
            isBusy = isBusy,
            isCompacting = isCompacting,
            hasActiveModel = activeProfile != null,
            onRefresh = { contextSnapshot = manager.inspectActiveContext() },
            onUpdateBudget = { newBudget ->
                manager.updateSettings { it.copy(contextCharBudget = newBudget) }
                contextSnapshot = manager.inspectActiveContext()
            },
            onUpdateAutoCompact = { enabled, thresholdPct, useLlm ->
                manager.updateSettings {
                    it.copy(
                        autoCompactEnabled = enabled,
                        autoCompactThresholdPercent = thresholdPct,
                        autoCompactUseLlm = useLlm
                    )
                }
            },
            onCompact = { focusHint, localOnly ->
                manager.compactActiveContext(focusHint = focusHint, localOnly = localOnly) { res ->
                    contextSnapshot = manager.inspectActiveContext()
                    val msg = if (res.ok) {
                        val mode = if (res.usedLlm) "AI 智能压缩完成" else "本地快速压缩完成"
                        "$mode（已浓缩 ${res.compactedMessageCount} 条早期消息）"
                    } else {
                        res.errorMessage ?: "压缩上下文失败"
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            },
            onUndoCompaction = {
                manager.clearCompaction()
                contextSnapshot = manager.inspectActiveContext()
                Toast.makeText(context, "已撤销上下文压缩", Toast.LENGTH_SHORT).show()
            },
            onResetToolGroups = {
                manager.resetLoadedToolGroups()
                contextSnapshot = manager.inspectActiveContext()
                Toast.makeText(context, "已重置动态工具组", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showContextSheet = false }
        )
    }

    if (showModelSwitcher) {
        AiModelSwitcherSheet(
            profiles = profiles,
            activeProfileId = activeProfile?.id.orEmpty(),
            onSelectProfile = { id -> manager.selectProfile(id) },
            onOpenSettings = { showSettings = true },
            onDismiss = { showModelSwitcher = false }
        )
    }

    if (confirmClearChat) {
        AppDialog(
            onDismissRequest = { confirmClearChat = false },
            title = { Text("清空当前对话？") },
            text = { Text("将清除当前会话中的所有消息、已加载工具组与 Token 统计（不会删除模型配置及其他会话）。") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmClearChat = false
                        manager.clearActiveSessionMessages()
                        Toast.makeText(context, "已清空当前对话", Toast.LENGTH_SHORT).show()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Coral)
                ) { Text("确认清空") }
            },
            dismissButton = { TextButton(onClick = { confirmClearChat = false }) { Text("取消") } }
        )
    }

    editingUserMsg?.let { target ->
        AppDialog(
            onDismissRequest = { editingUserMsg = null },
            title = { Text("编辑并重新发送") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "修改后将从此条消息重新开始后续对话（该条之后的旧回复会被替换）。",
                        fontSize = 12.sp,
                        color = Muted
                    )
                    OutlinedTextField(
                        value = editMsgDraft,
                        onValueChange = { editMsgDraft = it },
                        minLines = 2,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val txt = editMsgDraft.trim()
                        editingUserMsg = null
                        if (txt.isNotEmpty()) {
                            manager.editAndResendUserMessage(target.id, txt)
                        }
                    },
                    enabled = editMsgDraft.isNotBlank() && !isBusy
                ) { Text("重新发送") }
            },
            dismissButton = { TextButton(onClick = { editingUserMsg = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun ExecutionStatusBanner(
    state: AiExecutionState,
    liveSnapshot: com.mineserve.mobile.ai.AiLiveExecutionSnapshot,
    isBusy: Boolean,
    onStop: () -> Unit,
    onResume: () -> Unit
) {
    val glassEnabled = LocalGlassEnabled.current
    val accent = when (state.phase) {
        AiExecutionPhase.WaitingApproval -> Amber
        AiExecutionPhase.Error -> Coral
        AiExecutionPhase.Interrupted, AiExecutionPhase.StepLimitReached -> Indigo
        AiExecutionPhase.RunningTool -> Mint
        else -> Indigo
    }
    var nowMs by remember(state.startedAtMs, isBusy) { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(isBusy, state.startedAtMs) {
        if (isBusy && state.startedAtMs > 0L) {
            while (true) {
                nowMs = System.currentTimeMillis()
                delay(1000L)
            }
        }
    }
    val elapsedText = remember(state.startedAtMs, nowMs, isBusy) {
        if (isBusy && state.startedAtMs > 0L) AiExecutionSnapshotMapper.formatElapsed(state.startedAtMs, nowMs) else ""
    }
    val targetProgress = liveSnapshot.stepProgressFraction
    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress ?: 0f,
        animationSpec = tween(durationMillis = 320),
        label = "aiBannerProgress"
    )
    val pillSurface = accent.copy(alpha = 0.10f).compositeOver(
        MaterialTheme.colorScheme.surface.copy(alpha = if (glassEnabled) 0.74f else 0.96f)
    )
    Surface(
        shape = McShape.Row,
        color = if (glassEnabled) Color.Transparent else pillSurface,
        shadowElevation = if (glassEnabled) 0.dp else 3.dp,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.30f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = McSpacing.Page, vertical = 2.dp)
            .then(
                if (glassEnabled) {
                    Modifier.frostedGlass(
                        shape = McShape.Row,
                        enabled = true,
                        tint = pillSurface,
                        withRim = false
                    )
                } else {
                    Modifier
                }
            )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isBusy && state.phase != AiExecutionPhase.WaitingApproval) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = accent
                    )
                } else {
                    Icon(
                        imageVector = when (state.phase) {
                            AiExecutionPhase.WaitingApproval -> Icons.Outlined.Shield
                            AiExecutionPhase.Error -> Icons.Outlined.ErrorOutline
                            else -> Icons.Outlined.PlayArrow
                        },
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(Modifier.width(McSpacing.Row))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = liveSnapshot.phaseLabel.ifBlank { state.phase.name },
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = accent,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(accent.copy(alpha = 0.14f))
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                        if (liveSnapshot.stepBadgeText.isNotEmpty()) {
                            Text(
                                text = "第 ${liveSnapshot.stepBadgeText} 步",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = Muted,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                        if (elapsedText.isNotEmpty()) {
                            Text(
                                text = "· $elapsedText",
                                fontSize = 10.5.sp,
                                color = Muted,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                    }
                    Text(
                        text = liveSnapshot.operationHeadline.ifBlank { state.message.ifBlank { state.phase.name } },
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val sub = liveSnapshot.operationSubtitle
                    if (sub.isNotBlank()) {
                        Text(
                            text = sub,
                            fontSize = 11.sp,
                            color = Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (isBusy) {
                    TextButton(onClick = onStop, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                        Text("中止", color = Coral, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                } else if (state.phase == AiExecutionPhase.Interrupted || state.phase == AiExecutionPhase.StepLimitReached) {
                    TextButton(onClick = onResume, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                        Text("继续恢复", color = Indigo, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (isBusy) {
                if (targetProgress != null) {
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp),
                        color = accent,
                        trackColor = accent.copy(alpha = 0.14f)
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp),
                        color = accent,
                        trackColor = accent.copy(alpha = 0.14f)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SetupGuidanceCard(
    installed: Boolean,
    installing: Boolean,
    progress: Int,
    stage: String,
    error: String?,
    hasProfile: Boolean,
    onInstall: () -> Unit,
    onCancelInstall: () -> Unit,
    onOpenSettings: () -> Unit
) {
    TonalSurfaceCard(horizontalPadding = 0.dp, verticalPadding = 0.dp, animateSize = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(McShape.Small)
                    .background(IndigoSoft),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    if (!installed) Icons.Outlined.CloudDownload else Icons.Outlined.Key,
                    contentDescription = null,
                    tint = Indigo,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (!installed) "首次使用需下载 AI 运行时" else "请配置 AI 模型与 API Key",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (!installed) "按需从官方仓库拉取（约 450 KB）" else "使用 Android Keystore 硬件加密保存",
                    fontSize = 11.sp,
                    color = Muted
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            StatusDotPill(
                text = if (installed) "1. 运行时已就绪" else "1. 待下载运行时",
                color = if (installed) Mint else Coral
            )
            StatusDotPill(
                text = if (hasProfile) "2. 模型已配置" else "2. 待配置 API Key",
                color = if (hasProfile) Mint else Indigo
            )
        }
        if (installing) {
            Spacer(Modifier.height(8.dp))
            Text(stage, fontSize = 12.sp, color = Indigo)
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { (progress / 100f).coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(McShape.Circle)
            )
        }
        if (!error.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(error, fontSize = 12.sp, color = Coral)
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!installed) {
                if (installing) {
                    OutlinedButton(
                        onClick = onCancelInstall,
                        shape = McShape.ControlCompact,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("取消下载", color = Coral)
                    }
                } else {
                    Button(
                        onClick = onInstall,
                        shape = McShape.ControlCompact,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("一键联网下载")
                    }
                }
            }
            OutlinedButton(
                onClick = onOpenSettings,
                shape = McShape.ControlCompact,
                modifier = if (installed) Modifier.fillMaxWidth() else Modifier
            ) {
                Text(if (!hasProfile) "配置 API Key" else "高级 / 离线导入")
            }
        }
    }
}

@Composable
private fun WelcomeServerSummaryCard(
    activeServer: String,
    isRunning: Boolean,
    onlinePlayers: Int,
    maxPlayers: Int,
    runtimeReady: Boolean,
    activeModelLabel: String?,
    onOpenSettings: () -> Unit
) {
    McSurfaceCard(
        shape = McShape.Card,
        border = BorderStroke(
            1.dp,
            Brush.linearGradient(
                listOf(
                    Indigo.copy(alpha = 0.28f),
                    SkyAccent.copy(alpha = 0.16f),
                    Line.copy(alpha = 0.35f)
                )
            )
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        listOf(
                            Indigo.copy(alpha = 0.085f),
                            SkyAccent.copy(alpha = 0.035f),
                            Color.Transparent
                        )
                    )
                )
                .padding(horizontal = 16.dp, vertical = 15.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(McShape.Row)
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    Indigo.copy(alpha = 0.16f),
                                    Indigo.copy(alpha = 0.06f)
                                )
                            )
                        )
                        .border(1.dp, Indigo.copy(alpha = 0.26f), McShape.Row),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_minexa_ai),
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                        contentScale = ContentScale.Fit
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "Mineoxa 自主运维智能体",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "查日志 · 排崩溃 · 调配置 · 巡检穿透",
                        fontSize = 11.5.sp,
                        color = Muted
                    )
                }
                StatusDotPill(
                    text = when {
                        !runtimeReady -> "待下载"
                        activeModelLabel.isNullOrBlank() -> "待配置"
                        else -> "就绪"
                    },
                    color = if (runtimeReady && !activeModelLabel.isNullOrBlank()) Mint else Amber,
                    modifier = Modifier
                        .clip(McShape.Circle)
                        .clickable { onOpenSettings() }
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(McShape.Small)
                    .background(FieldBg.copy(alpha = 0.55f))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (isRunning) Mint else Muted.copy(alpha = 0.5f))
                )
                Text(
                    text = "$activeServer · " +
                        (if (isRunning) "运行中 ($onlinePlayers/$maxPlayers)" else "已停止"),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (!activeModelLabel.isNullOrBlank()) {
                    Text(
                        text = activeModelLabel,
                        fontSize = 10.5.sp,
                        color = Indigo,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 120.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickPromptTile(
    qp: AiQuickPrompt,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val qpAccent = when (qp.id) {
        "crash" -> Coral
        "network" -> Mint
        else -> Indigo
    }
    McSurfaceCard(
        onClick = onClick,
        modifier = modifier.pressScale(pressedScale = 0.975f),
        shape = McShape.Row,
        border = BorderStroke(1.dp, qpAccent.copy(alpha = 0.16f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.linearGradient(
                        listOf(
                            qpAccent.copy(alpha = 0.055f),
                            Color.Transparent
                        )
                    )
                )
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(McShape.Small)
                        .background(qpAccent.copy(alpha = 0.12f))
                        .border(0.8.dp, qpAccent.copy(alpha = 0.22f), McShape.Small),
                    contentAlignment = Alignment.Center
                ) {
                    when (qp.id) {
                        "health" -> Icon(Icons.Outlined.HealthAndSafety, null, tint = qpAccent, modifier = Modifier.size(17.dp))
                        "crash" -> Icon(Icons.Outlined.BugReport, null, tint = qpAccent, modifier = Modifier.size(17.dp))
                        "network" -> Icon(Icons.Outlined.Language, null, tint = qpAccent, modifier = Modifier.size(17.dp))
                        "perf" -> Icon(Icons.Outlined.Speed, null, tint = qpAccent, modifier = Modifier.size(17.dp))
                        else -> Icon(painterResource(R.drawable.ic_minexa_ai_glyph), null, tint = qpAccent, modifier = Modifier.size(17.dp))
                    }
                }
                Icon(
                    Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = Muted.copy(alpha = 0.65f),
                    modifier = Modifier.size(16.dp)
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = qp.title,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (qp.subtitle.isNotBlank()) {
                    Text(
                        text = qp.subtitle,
                        fontSize = 11.5.sp,
                        color = Muted,
                        lineHeight = 15.5.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatMessageItem(
    message: AiChatMessage,
    isTurnRunning: Boolean,
    isLastAssistant: Boolean,
    onApprove: (AiApprovalDecision) -> Unit,
    onCopyText: (text: String, toastLabel: String) -> Unit,
    onRegenerate: () -> Unit,
    onEditUserMessage: (AiChatMessage) -> Unit,
    onDeleteMessage: (String) -> Unit,
    onShareReport: (AiDiagnosticReportInfo) -> Unit,
    onExportReport: (AiDiagnosticReportInfo) -> Unit
) {
    when (message.role) {
        AiMessageRole.User -> {
            var showUserActions by remember(message.id) { mutableStateOf(false) }
            val userBubbleShape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 5.dp,
                bottomStart = 18.dp,
                bottomEnd = 18.dp
            )
            val onPrimary = MaterialTheme.colorScheme.onPrimary
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.End
            ) {
                Surface(
                    shape = userBubbleShape,
                    color = Indigo,
                    border = BorderStroke(1.dp, onPrimary.copy(alpha = 0.14f)),
                    modifier = Modifier
                        .widthIn(max = 316.dp)
                        .clip(userBubbleShape)
                        .clickable { showUserActions = !showUserActions }
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (message.attachments.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                message.attachments.forEach { att ->
                                    Surface(
                                        shape = McShape.Small,
                                        color = onPrimary.copy(alpha = 0.16f)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                if (att.isImage) Icons.Outlined.Image else Icons.Outlined.Description,
                                                contentDescription = null,
                                                tint = onPrimary,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Text(
                                                att.displayName.take(24),
                                                color = onPrimary,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (message.content.isNotBlank()) {
                            Text(
                                text = message.content,
                                color = onPrimary,
                                fontSize = 14.sp,
                                lineHeight = 20.sp
                            )
                        }
                    }
                }
                AnimatedVisibility(
                    visible = showUserActions,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Row(
                        modifier = Modifier.padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        UserActionChip(
                            icon = Icons.Outlined.ContentCopy,
                            label = "复制",
                            tint = Muted,
                            onClick = {
                                onCopyText(message.content, "已复制消息内容")
                                showUserActions = false
                            }
                        )
                        if (!isTurnRunning) {
                            UserActionChip(
                                icon = Icons.Outlined.Edit,
                                label = "编辑重发",
                                tint = Indigo,
                                onClick = {
                                    showUserActions = false
                                    onEditUserMessage(message)
                                }
                            )
                            UserActionChip(
                                icon = Icons.Outlined.DeleteOutline,
                                label = "删除",
                                tint = Coral,
                                onClick = {
                                    showUserActions = false
                                    onDeleteMessage(message.id)
                                }
                            )
                        }
                    }
                }
            }
        }
        AiMessageRole.SystemNotice -> {
            val isErr = !message.errorMessage.isNullOrBlank()
            val accent = if (isErr) Coral else Indigo
            val bg = if (isErr) CoralSoft.copy(alpha = 0.45f) else IndigoSoft.copy(alpha = 0.35f)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(McShape.Row)
                    .background(bg)
                    .border(1.dp, accent.copy(alpha = 0.24f), McShape.Row)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    if (isErr) Icons.Outlined.ErrorOutline else Icons.Outlined.Info,
                    null,
                    tint = accent,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = message.content,
                    fontSize = 12.sp,
                    color = accent,
                    lineHeight = 17.sp,
                    modifier = Modifier.weight(1f)
                )
                if (isErr && !isTurnRunning) {
                    TextButton(
                        onClick = onRegenerate,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) { Text("重试", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Coral) }
                }
            }
        }
        AiMessageRole.Assistant -> {
            val activelyStreaming = message.isStreaming && isTurnRunning
            val pendingApprovalCalls = remember(message.toolCalls, isTurnRunning) {
                if (isTurnRunning) message.toolCalls.filter { it.status == AiToolCallStatus.PendingApproval }
                else emptyList()
            }
            val timelineCalls = remember(message.toolCalls, isTurnRunning) {
                message.toolCalls.filterNot { isTurnRunning && it.status == AiToolCallStatus.PendingApproval }
            }
            val hasReasoning = message.reasoning.isNotBlank()
            val hasProcessDetails = hasReasoning || timelineCalls.isNotEmpty()
            var copiedAssistant by remember(message.id) { mutableStateOf(false) }
            LaunchedEffect(copiedAssistant) {
                if (copiedAssistant) {
                    delay(1500L)
                    copiedAssistant = false
                }
            }

            McSurfaceCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(),
                shape = McShape.Card,
                border = if (activelyStreaming) BorderStroke(1.dp, Indigo.copy(alpha = 0.36f)) else null
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = McSpacing.CardInner, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // 0. 统一紧凑头标：保持所有 AI 回复的视觉锚点一致
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(McShape.Circle)
                                .background(IndigoSoft.copy(alpha = 0.65f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_minexa_ai_glyph),
                                contentDescription = null,
                                tint = Indigo,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                        Text(
                            text = "Mineoxa AI",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Muted,
                            modifier = Modifier.weight(1f)
                        )
                        if (activelyStreaming) {
                            StatusDotPill(
                                text = "生成中",
                                color = Indigo,
                                pulsing = true
                            )
                        }
                    }

                    // 1. 深度思考与命令/工具执行过程：统一紧凑可折叠抽屉
                    if (hasProcessDetails) {
                        var expandProcess by remember(message.id) { mutableStateOf(false) }
                        val runningTool = remember(timelineCalls, isTurnRunning) {
                            if (isTurnRunning) timelineCalls.lastOrNull { it.status == AiToolCallStatus.Running } else null
                        }
                        val okCount = remember(timelineCalls) {
                            timelineCalls.count { it.status == AiToolCallStatus.Succeeded }
                        }
                        val anyFailed = remember(timelineCalls) {
                            timelineCalls.any { it.status == AiToolCallStatus.Failed || it.status == AiToolCallStatus.Rejected }
                        }
                        val totalToolMs = remember(timelineCalls) {
                            timelineCalls.sumOf { it.durationMs.coerceAtLeast(0L) }
                        }
                        val drawerAccent = when {
                            runningTool != null || activelyStreaming -> Indigo
                            anyFailed -> Coral
                            timelineCalls.isNotEmpty() -> Mint
                            else -> Indigo
                        }
                        val summaryLabel = buildString {
                            when {
                                runningTool != null -> {
                                    append("执行中 (${timelineCalls.size}) · ")
                                    append(runningTool.displayName.ifBlank { runningTool.toolName })
                                }
                                activelyStreaming && hasReasoning && message.content.isBlank() -> {
                                    append("深度思考中 · ${message.reasoning.length} 字")
                                }
                                else -> {
                                    val parts = buildList {
                                        if (hasReasoning) add("思考 ${message.reasoning.length} 字")
                                        if (timelineCalls.isNotEmpty()) {
                                            add("${timelineCalls.size} 项操作 ($okCount/${timelineCalls.size})")
                                        }
                                        if (totalToolMs > 0L) {
                                            val sec = totalToolMs / 1000.0
                                            add(if (sec >= 1.0) String.format(Locale.US, "%.1fs", sec) else "${totalToolMs}ms")
                                        }
                                    }
                                    append(parts.joinToString(" · "))
                                }
                            }
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(McShape.Small)
                                .background(drawerAccent.copy(alpha = 0.08f))
                                .border(1.dp, drawerAccent.copy(alpha = 0.22f), McShape.Small)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 36.dp)
                                    .clickable { expandProcess = !expandProcess }
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (runningTool != null || (activelyStreaming && message.content.isBlank())) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(13.dp),
                                        strokeWidth = 1.8.dp,
                                        color = Indigo
                                    )
                                } else {
                                    Icon(
                                        imageVector = when {
                                            anyFailed -> Icons.Outlined.ErrorOutline
                                            timelineCalls.isNotEmpty() -> Icons.Outlined.CheckCircle
                                            else -> Icons.Outlined.Psychology
                                        },
                                        contentDescription = null,
                                        tint = drawerAccent,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                                Text(
                                    text = summaryLabel,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (anyFailed) Coral else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = if (expandProcess) "收起" else "详情",
                                    fontSize = 10.5.sp,
                                    color = Muted
                                )
                                Icon(
                                    if (expandProcess) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                    null,
                                    tint = Muted,
                                    modifier = Modifier.size(16.dp)
                                )
                            }

                            // 折叠态仅在实时思考无正文或后台长任务跑日志时给极精简提示
                            if (!expandProcess) {
                                if (activelyStreaming && hasReasoning && message.content.isBlank() && runningTool == null) {
                                    val liveThought = message.reasoning.lineSequence().lastOrNull { it.isNotBlank() }.orEmpty().take(72)
                                    if (liveThought.isNotBlank()) {
                                        Text(
                                            text = liveThought,
                                            fontSize = 11.sp,
                                            color = Muted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 7.dp)
                                        )
                                    }
                                } else if (runningTool != null && runningTool.activeJobId != null && runningTool.jobTailLines.isNotEmpty()) {
                                    Column(modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp)) {
                                        MonospaceCodeWell {
                                            Text(
                                                text = runningTool.jobTailLines.takeLast(3).joinToString("\n"),
                                                fontSize = 10.5.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = DarkTerminalPalette.ink,
                                                lineHeight = 14.sp
                                            )
                                        }
                                    }
                                }
                            }

                            AnimatedVisibility(visible = expandProcess) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (hasReasoning) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(IntrinsicSize.Min)
                                                .clip(McShape.Small)
                                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.70f))
                                                .border(1.dp, Indigo.copy(alpha = 0.16f), McShape.Small)
                                                .padding(horizontal = 9.dp, vertical = 7.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .width(2.5.dp)
                                                    .fillMaxHeight()
                                                    .clip(McShape.Circle)
                                                    .background(Indigo.copy(alpha = 0.72f))
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    text = "深度思考过程（${message.reasoning.length} 字）",
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = Indigo
                                                )
                                                Spacer(Modifier.height(3.dp))
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .heightIn(max = 180.dp)
                                                        .verticalScroll(rememberScrollState())
                                                ) {
                                                    Text(
                                                        text = message.reasoning,
                                                        fontSize = 11.5.sp,
                                                        color = Muted,
                                                        lineHeight = 16.5.sp
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    if (timelineCalls.isNotEmpty()) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(McShape.Small)
                                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.78f))
                                                .border(1.dp, Line.copy(alpha = 0.34f), McShape.Small)
                                        ) {
                                            timelineCalls.forEachIndexed { idx, tc ->
                                                if (idx > 0) {
                                                    HorizontalDivider(color = Line.copy(alpha = 0.24f))
                                                }
                                                ToolCallTimelineCard(
                                                    tc = tc,
                                                    isTurnRunning = isTurnRunning,
                                                    onCopyOutput = { text -> onCopyText(text, "已复制工具输出") }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 2. 高危审批卡（待确认时始终直出展示，不被过程抽屉折叠）
                    pendingApprovalCalls.forEach { tc ->
                        InlineApprovalCard(tc = tc, onApprove = onApprove)
                    }

                    // 3. 正文 Markdown 回答
                    if (message.content.isNotBlank()) {
                        AiMarkdownText(
                            markdown = if (message.isStreaming && isTurnRunning) message.content + " ▍" else message.content
                        )
                    } else if (message.isStreaming && isTurnRunning) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Indigo)
                            Spacer(Modifier.width(8.dp))
                            Text("正在生成回应…", fontSize = 12.sp, color = Muted)
                        }
                    }

                    // 4. 自动脱敏 TXT 诊断报告卡片（仅本地保存，由用户决定是否分享给作者）
                    message.diagnosticReports.forEach { report ->
                        DiagnosticReportCard(
                            report = report,
                            onShare = { onShareReport(report) },
                            onExport = { onExportReport(report) }
                        )
                    }

                    // 5. 底部元信息与操作栏（满足 ≥36dp 触控热区）
                    if (!message.isStreaming || !isTurnRunning) {
                        val metaParts = buildList {
                            if (message.inputTokens > 0L || message.outputTokens > 0L) {
                                add("↑${formatTokenCount(message.inputTokens)} ↓${formatTokenCount(message.outputTokens)}")
                            }
                            if (message.durationMs > 0L) {
                                val sec = message.durationMs / 1000.0
                                add(if (sec >= 1.0) String.format(Locale.US, "%.1fs", sec) else "${message.durationMs}ms")
                            }
                        }
                        val hasCopyable = message.content.isNotBlank()
                        if (metaParts.isNotEmpty() || hasCopyable || !isTurnRunning) {
                            HorizontalDivider(color = Line.copy(alpha = 0.25f))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = metaParts.joinToString(" · "),
                                    fontSize = 10.5.sp,
                                    color = Muted,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (hasCopyable) {
                                    IconButton(
                                        onClick = {
                                            onCopyText(message.content, "已复制回复正文")
                                            copiedAssistant = true
                                        },
                                        modifier = Modifier.size(McIcon.TouchCompact)
                                    ) {
                                        Icon(
                                            if (copiedAssistant) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                                            "复制",
                                            tint = if (copiedAssistant) Mint else Muted,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                if (isLastAssistant && !isTurnRunning) {
                                    IconButton(
                                        onClick = onRegenerate,
                                        modifier = Modifier.size(McIcon.TouchCompact)
                                    ) {
                                        Icon(
                                            Icons.Outlined.Refresh,
                                            if (!message.errorMessage.isNullOrBlank()) "重试" else "重新生成",
                                            tint = if (!message.errorMessage.isNullOrBlank()) Coral else Indigo,
                                            modifier = Modifier.size(17.dp)
                                        )
                                    }
                                }
                                if (!isTurnRunning) {
                                    IconButton(
                                        onClick = { onDeleteMessage(message.id) },
                                        modifier = Modifier.size(McIcon.TouchCompact)
                                    ) {
                                        Icon(Icons.Outlined.DeleteOutline, "删除", tint = Muted, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UserActionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = McShape.Circle,
        color = tint.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, tint.copy(alpha = 0.22f))
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 32.dp)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(13.dp))
            Text(label, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = tint)
        }
    }
}

@Composable
private fun DiagnosticReportCard(
    report: AiDiagnosticReportInfo,
    onShare: () -> Unit,
    onExport: () -> Unit
) {
    Surface(
        shape = McShape.Row,
        color = IndigoSoft.copy(alpha = 0.28f),
        border = BorderStroke(1.dp, Indigo.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.BugReport, null, tint = Indigo, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "发现应用问题，已生成反馈报告",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Indigo,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (report.title.isNotBlank() && report.title != "发现应用问题，已生成反馈报告") {
                Text(
                    report.title,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                buildString {
                    append("${report.fileName} · ${(report.sizeBytes / 1024).coerceAtLeast(1)} KB")
                    if (report.redactedCount > 0) {
                        append(" · 已自动隐藏 ${report.redactedCount} 处隐私（仅存本地）")
                    } else {
                        append(" · 隐私已保护（仅存本地）")
                    }
                },
                fontSize = 11.sp,
                color = Muted,
                lineHeight = 16.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onShare,
                    shape = McShape.ControlCompact,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Outlined.Share, null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("分享给作者", fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = onExport,
                    shape = McShape.ControlCompact,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Outlined.Download, null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("另存 TXT", fontSize = 12.sp)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InlineApprovalCard(
    tc: AiToolCallRecord,
    onApprove: (AiApprovalDecision) -> Unit
) {
    Surface(
        shape = McShape.Row,
        color = CoralSoft.copy(alpha = 0.34f),
        border = BorderStroke(1.2.dp, Coral.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Shield, null, tint = Coral, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "需要确认：${tc.displayName.ifBlank { tc.toolName }}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Coral,
                    modifier = Modifier.weight(1f)
                )
                StatusDotPill(
                    text = if (tc.riskLevel == AiToolRiskLevel.Dangerous) "高危" else "变更",
                    color = Coral,
                    showDot = false
                )
            }
            if (tc.riskReason.isNotBlank()) {
                Text(
                    tc.riskReason,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    lineHeight = 17.sp
                )
            }
            if (tc.argumentsSummary.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(McShape.Small)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.72f))
                        .border(1.dp, Coral.copy(alpha = 0.20f), McShape.Small)
                        .padding(horizontal = 9.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = tc.argumentsSummary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                        lineHeight = 15.sp
                    )
                }
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(
                    onClick = { onApprove(AiApprovalDecision.AllowOnce) },
                    shape = McShape.ControlCompact,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text("允许本次", fontSize = 12.sp)
                }
                if (tc.allowSessionTrust) {
                    OutlinedButton(
                        onClick = { onApprove(AiApprovalDecision.AllowForSession) },
                        shape = McShape.ControlCompact,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("本次会话信任此类", fontSize = 12.sp)
                    }
                }
                OutlinedButton(
                    onClick = { onApprove(AiApprovalDecision.Deny) },
                    shape = McShape.ControlCompact,
                    border = BorderStroke(1.dp, Coral.copy(alpha = 0.45f)),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("拒绝", color = Coral, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun ToolCallTimelineCard(
    tc: AiToolCallRecord,
    isTurnRunning: Boolean,
    onCopyOutput: (String) -> Unit
) {
    val isActivelyRunning = tc.status == AiToolCallStatus.Running && isTurnRunning
    val isPausedOrCancelled = tc.status == AiToolCallStatus.Cancelled ||
        ((tc.status == AiToolCallStatus.Running || tc.status == AiToolCallStatus.PendingApproval) && !isTurnRunning)
    var expanded by remember(tc.callId) { mutableStateOf(false) }
    val statusColor = when {
        isActivelyRunning -> Indigo
        isPausedOrCancelled -> Muted
        tc.status == AiToolCallStatus.Succeeded -> Mint
        tc.status == AiToolCallStatus.Failed || tc.status == AiToolCallStatus.Rejected -> Coral
        else -> Muted
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded }
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (isActivelyRunning) {
                CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.8.dp, color = Indigo)
            } else {
                Icon(
                    imageVector = when {
                        isPausedOrCancelled -> Icons.Outlined.PauseCircleOutline
                        tc.status == AiToolCallStatus.Succeeded -> Icons.Outlined.CheckCircle
                        tc.status == AiToolCallStatus.Failed || tc.status == AiToolCallStatus.Rejected -> Icons.Outlined.ErrorOutline
                        else -> Icons.Outlined.Build
                    },
                    contentDescription = null,
                    tint = statusColor,
                    modifier = Modifier.size(14.dp)
                )
            }
            val briefArg = when {
                tc.jobProgressText.isNotBlank() && isActivelyRunning -> tc.jobProgressText
                isPausedOrCancelled -> tc.resultText.ifBlank { "已暂停" }.lineSequence().firstOrNull().orEmpty().take(36)
                else -> tc.argumentsSummary
            }
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = tc.displayName.ifBlank { tc.toolName },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (briefArg.isBlank()) Modifier.weight(1f) else Modifier.widthIn(max = 150.dp)
                )
                if (briefArg.isNotBlank()) {
                    Text(
                        text = briefArg,
                        fontSize = 10.5.sp,
                        color = if (isActivelyRunning) Indigo else Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            if (isPausedOrCancelled) {
                Text("已暂停", fontSize = 10.sp, color = Muted)
            } else if (tc.durationMs > 0) {
                Text(
                    "${tc.durationMs}ms",
                    fontSize = 10.sp,
                    color = Muted,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
            }
            Icon(
                if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                null,
                tint = Muted,
                modifier = Modifier.size(15.dp)
            )
        }

        if (isActivelyRunning && tc.jobTailLines.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            MonospaceCodeWell {
                Text(
                    text = tc.jobTailLines.takeLast(4).joinToString("\n"),
                    fontSize = 10.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = DarkTerminalPalette.ink,
                    lineHeight = 14.sp
                )
            }
        }

        AnimatedVisibility(visible = expanded) {
            Column(modifier = Modifier.padding(top = 6.dp)) {
                if (tc.argumentsJson.isNotBlank() && tc.argumentsJson != "{}") {
                    val safeArgs = remember(tc.callId, tc.argumentsJson) {
                        SensitiveDataRedactor.redact(tc.argumentsJson.take(400)).first
                    }
                    Text(
                        text = "参数：$safeArgs",
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Muted
                    )
                    Spacer(Modifier.height(4.dp))
                }
                if (tc.resultText.isNotBlank()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "输出（${tc.resultText.length} 字符）",
                            fontSize = 10.sp,
                            color = Muted
                        )
                        TextButton(
                            onClick = { onCopyOutput(tc.resultText) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                        ) {
                            Icon(Icons.Outlined.ContentCopy, null, tint = Indigo, modifier = Modifier.size(12.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("复制", fontSize = 10.sp, color = Indigo)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        MonospaceCodeWell {
                            Text(
                                text = tc.resultText.take(4000),
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                color = DarkTerminalPalette.ink,
                                lineHeight = 14.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiSessionsSheet(
    sessions: List<AiSession>,
    activeSessionId: String,
    onSelect: (String) -> Unit,
    onCreate: () -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onExportMarkdown: () -> Unit,
    onCopyMarkdown: () -> Unit,
    onClearCurrent: () -> Unit,
    onDismiss: () -> Unit
) {
    var renamingTarget by remember { mutableStateOf<AiSession?>(null) }
    var renameText by remember { mutableStateOf("") }
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }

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
                Text("会话管理 (${sessions.size})", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClearCurrent, modifier = Modifier.size(McIcon.TouchCompact)) {
                        Icon(Icons.Outlined.CleaningServices, "清空当前对话", tint = Coral, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onCopyMarkdown, modifier = Modifier.size(McIcon.TouchCompact)) {
                        Icon(Icons.Outlined.ContentCopy, "复制当前会话 Markdown", tint = Indigo, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onExportMarkdown, modifier = Modifier.size(McIcon.TouchCompact)) {
                        Icon(Icons.Outlined.Download, "导出 Markdown", tint = Indigo, modifier = Modifier.size(18.dp))
                    }
                    TextButton(onClick = onCreate, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
                        Icon(Icons.Outlined.Add, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("新对话", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(sessions, key = { it.id }) { s ->
                    val selected = s.id == activeSessionId
                    McSurfaceCard(
                        onClick = { onSelect(s.id) },
                        border = if (selected) BorderStroke(1.5.dp, Indigo) else null,
                        shape = McShape.Row
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (selected) Modifier.background(IndigoSoft.copy(alpha = 0.25f)) else Modifier
                                )
                                .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        s.title,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (selected) {
                                        StatusDotPill("当前", Indigo, showDot = false)
                                    }
                                }
                                Spacer(Modifier.height(2.dp))
                                val tokTotal = s.totalInputTokens + s.totalOutputTokens
                                Text(
                                    text = buildString {
                                        append("${s.messages.size} 条消息")
                                        if (tokTotal > 0L) append(" · ${formatTokenCount(tokTotal)} tok")
                                        if (s.compactedMessageCount > 0) append(" · 已压缩")
                                        append(" · ${fmt.format(Date(s.updatedAtMs))}")
                                    },
                                    fontSize = 11.sp,
                                    color = Muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = {
                                    renamingTarget = s
                                    renameText = s.title
                                },
                                modifier = Modifier.size(McIcon.TouchCompact)
                            ) {
                                Icon(Icons.Outlined.Edit, "重命名", tint = Muted, modifier = Modifier.size(18.dp))
                            }
                            IconButton(
                                onClick = { onDelete(s.id) },
                                modifier = Modifier.size(McIcon.TouchCompact)
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, "删除", tint = Coral, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    renamingTarget?.let { target ->
        AppDialog(
            onDismissRequest = { renamingTarget = null },
            title = { Text("重命名会话") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onRename(target.id, renameText)
                    renamingTarget = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { renamingTarget = null }) { Text("取消") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiAuditLogSheet(
    entries: List<AiAuditEntry>,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }
    var filterTab by remember { mutableStateOf(0) } // 0: 全部, 1: 成功, 2: 失败/拒绝
    val filteredEntries = remember(entries, filterTab) {
        when (filterTab) {
            1 -> entries.filter { it.ok }
            2 -> entries.filter { !it.ok }
            else -> entries
        }
    }
    val failCount = remember(entries) { entries.count { !it.ok } }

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
                Text("AI 工具操作审计日志 (${entries.size})", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                if (entries.isNotEmpty()) {
                    TextButton(onClick = onClear) { Text("清空", color = Coral) }
                }
            }
            if (entries.isNotEmpty()) {
                com.mineserve.mobile.ui.SegmentedTabs(
                    options = listOf(
                        "全部 (${entries.size})",
                        "成功 (${entries.size - failCount})",
                        "异常/拒绝 ($failCount)"
                    ),
                    selectedIndex = filterTab,
                    dots = listOf(null, null, if (failCount > 0) Coral else null),
                    onSelect = { filterTab = it }
                )
            }
            if (filteredEntries.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (entries.isEmpty()) "暂无工具调用记录" else "当前筛选下无记录",
                        fontSize = 13.sp,
                        color = Muted
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(360.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filteredEntries, key = { it.id }) { e ->
                        McSurfaceCard(shape = McShape.Row) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = e.displayName.ifBlank { e.toolName },
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    StatusDotPill(
                                        text = if (e.ok) "成功" else if (e.approvalOutcome == "denied") "已拒绝" else "失败",
                                        color = if (e.ok) Mint else Coral,
                                        showDot = false
                                    )
                                }
                                val approvalBadge = when (e.approvalOutcome) {
                                    "full_trust" -> "完全信任自动"
                                    "session_trusted" -> "会话信任"
                                    "user_approved" -> "人工确认"
                                    "denied" -> "已拒绝"
                                    "auto" -> "自动"
                                    else -> e.approvalOutcome
                                }
                                Text(
                                    text = "${fmt.format(Date(e.timestampMs))} · ${e.toolName} · ${e.durationMs}ms · $approvalBadge",
                                    fontSize = 11.sp,
                                    color = if (e.approvalOutcome == "full_trust") Coral else Muted
                                )
                                if (e.argumentsSummary.isNotBlank()) {
                                    Text(e.argumentsSummary, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                if (e.resultSummary.isNotBlank()) {
                                    Text(e.resultSummary, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
