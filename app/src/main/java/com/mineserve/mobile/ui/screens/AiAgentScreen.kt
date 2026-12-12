package com.mineserve.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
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
import com.mineserve.mobile.ai.SensitiveDataRedactor
import java.io.File
import com.mineserve.mobile.ui.McSurfaceCard
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.MonospaceCodeWell
import com.mineserve.mobile.ui.StatusDotPill
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.pageSurface
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
import com.mineserve.mobile.ui.theme.DarkTerminalPalette
import com.mineserve.mobile.ui.theme.FieldBg
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.McIcon
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.MintSoft
import com.mineserve.mobile.ui.theme.Muted
import com.mineserve.mobile.ui.theme.pressScale
import com.mineserve.mobile.ui.theme.rememberTickHaptic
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
    val profiles by manager.profiles.collectAsState()
    val toolPack by manager.toolPack.collectAsState()
    val sessions by manager.sessions.collectAsState()
    val activeSession by manager.activeSession.collectAsState()
    val auditLog by manager.auditLog.collectAsState()
    val isBusy by manager.isBusy.collectAsState()
    val isCompacting by manager.isCompacting.collectAsState()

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

    val exportLauncher = rememberLauncherForActivityResult(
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

    val attachLauncher = rememberLauncherForActivityResult(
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

    val exportDiagLauncher = rememberLauncherForActivityResult(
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
        val surfaceBase = MaterialTheme.colorScheme.surface
        fun pillBg(accent: Color? = null, alpha: Float = 0.88f): Color {
            val base = surfaceBase.copy(alpha = alpha)
            return if (accent != null) accent.copy(alpha = 0.10f).compositeOver(base) else base
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding()
        ) {
            // ── 对话内容区 / 空会话欢迎页（全屏滚动，自然穿梭于透明悬浮顶底栏之后） ──
            if (messages.isEmpty()) {
                val quickPrompts = toolPack.quickPrompts.ifEmpty { FALLBACK_QUICK_PROMPTS }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = McSpacing.Page,
                        end = McSpacing.Page,
                        top = topOverlayHeightDp + 6.dp,
                        bottom = bottomOverlayHeightDp + 10.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (!compStatus.installed || activeProfile == null) {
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
                            onOpenSettings = { showSettings = true }
                        )
                    }
                    item(key = "quick_header") {
                        Text(
                            text = "快捷自主运维任务",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Muted,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    items(quickPrompts, key = { it.id }) { qp ->
                        McSurfaceCard(
                            onClick = {
                                tickHaptic()
                                if (!compStatus.installed || activeProfile == null) {
                                    showSettings = true
                                } else {
                                    manager.sendUserMessage(qp.prompt)
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .pressScale(pressedScale = 0.985f),
                            shape = McShape.Row
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, Line.copy(alpha = 0.30f), McShape.Row)
                                    .padding(horizontal = 12.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val qpAccent = when (qp.id) {
                                    "crash" -> Coral
                                    "network" -> Mint
                                    else -> Indigo
                                }
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(qpAccent.copy(alpha = 0.12f))
                                        .border(1.dp, qpAccent.copy(alpha = 0.22f), RoundedCornerShape(10.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    when (qp.id) {
                                        "health" -> Icon(Icons.Outlined.HealthAndSafety, null, tint = qpAccent, modifier = Modifier.size(18.dp))
                                        "crash" -> Icon(Icons.Outlined.BugReport, null, tint = qpAccent, modifier = Modifier.size(18.dp))
                                        "network" -> Icon(Icons.Outlined.Language, null, tint = qpAccent, modifier = Modifier.size(18.dp))
                                        "perf" -> Icon(Icons.Outlined.Speed, null, tint = qpAccent, modifier = Modifier.size(18.dp))
                                        else -> Icon(painterResource(R.drawable.ic_minexa_ai_glyph), null, tint = qpAccent, modifier = Modifier.size(18.dp))
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(qp.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    if (qp.subtitle.isNotBlank()) {
                                        Text(qp.subtitle, fontSize = 12.sp, color = Muted, maxLines = 2)
                                    }
                                }
                                Spacer(Modifier.width(6.dp))
                                Icon(
                                    Icons.Outlined.ChevronRight,
                                    contentDescription = null,
                                    tint = Muted,
                                    modifier = Modifier.size(16.dp)
                                )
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
                        top = topOverlayHeightDp + 6.dp,
                        bottom = bottomOverlayHeightDp + 10.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (!compStatus.installed || activeProfile == null) {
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
                                    context.startActivity(Intent.createChooser(intent, "发送问题反馈报告给作者"))
                                } else {
                                    Toast.makeText(context, "诊断文件已不存在", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onExportReport = { report ->
                                pendingExportReport = report
                                exportDiagLauncher.launch(report.fileName)
                            }
                        )
                    }
                    item(key = "bottom_anchor") {
                        Spacer(Modifier.height(4.dp))
                    }
                }

                androidx.compose.animation.AnimatedVisibility(
                    visible = listState.canScrollForward && messages.isNotEmpty(),
                    enter = fadeIn() + scaleIn(initialScale = 0.9f),
                    exit = fadeOut() + scaleOut(targetScale = 0.9f),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = bottomOverlayHeightDp + 8.dp)
                        .zIndex(1f)
                ) {
                    Surface(
                        onClick = {
                            tickHaptic()
                            uiScope.launch { listState.animateScrollToItem(messages.size) }
                        },
                        shape = CircleShape,
                        color = pillBg(alpha = 0.94f),
                        shadowElevation = 4.dp,
                        border = BorderStroke(1.dp, Indigo.copy(alpha = 0.28f))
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
                            Text("最新消息", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Indigo)
                        }
                    }
                }
            }

            // ── 全透明悬浮顶栏：标题胶囊 + 操作胶囊 + 遥测胶囊 + 运行状态条 ──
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
                    Surface(
                        shape = CircleShape,
                        color = pillBg(alpha = 0.88f),
                        shadowElevation = 4.dp,
                        border = BorderStroke(1.dp, Line.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .heightIn(min = 40.dp)
                            .widthIn(max = 172.dp)
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 13.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                text = stringResource(R.string.ai_agent_title),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(Modifier.weight(1f))

                    Surface(
                        shape = CircleShape,
                        color = pillBg(alpha = 0.88f),
                        shadowElevation = 4.dp,
                        border = BorderStroke(1.dp, Line.copy(alpha = 0.55f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(
                                onClick = { showSessions = true },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(Icons.Outlined.History, "会话列表", tint = Indigo, modifier = Modifier.size(19.dp))
                            }
                            IconButton(
                                onClick = { manager.createSession() },
                                enabled = !isBusy,
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(Icons.Outlined.Add, "新对话", tint = Indigo, modifier = Modifier.size(19.dp))
                            }
                            IconButton(
                                onClick = { showAudit = true },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.ReceiptLong, "操作日志", tint = Indigo, modifier = Modifier.size(19.dp))
                            }
                            IconButton(
                                onClick = { showSettings = true },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(Icons.Outlined.Tune, "AI 配置", tint = Indigo, modifier = Modifier.size(19.dp))
                            }
                        }
                    }
                }

                // 遥测胶囊行（完全透明背景，独立悬浮胶囊）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = McSpacing.Page, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = CircleShape,
                        color = pillBg(Indigo),
                        shadowElevation = 3.dp,
                        border = BorderStroke(1.dp, Indigo.copy(alpha = 0.28f)),
                        modifier = Modifier.widthIn(max = 180.dp),
                        onClick = {
                            tickHaptic()
                            if (profiles.isEmpty()) showSettings = true else showModelSwitcher = true
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_minexa_ai_glyph),
                                contentDescription = null,
                                tint = Indigo,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = activeProfile?.model?.ifBlank { activeProfile.name } ?: "配置模型",
                                fontSize = 11.sp,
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
                            color = pillBg(safetyAccent),
                            shadowElevation = 3.dp,
                            border = BorderStroke(1.dp, safetyAccent.copy(alpha = 0.34f)),
                            onClick = {
                                tickHaptic()
                                showSafetyMenu = true
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = if (settings.permissionMode == AiPermissionMode.Strict) {
                                        Icons.Outlined.Lock
                                    } else {
                                        Icons.Outlined.Shield
                                    },
                                    contentDescription = "安全挡位",
                                    tint = safetyAccent,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = safetyLabel,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = safetyAccent,
                                    maxLines = 1
                                )
                                Icon(
                                    Icons.Outlined.ArrowDropDown,
                                    contentDescription = null,
                                    tint = safetyAccent,
                                    modifier = Modifier.size(14.dp)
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
                        color = pillBg(ctxAccent),
                        shadowElevation = 3.dp,
                        border = BorderStroke(1.dp, ctxAccent.copy(alpha = 0.28f)),
                        onClick = {
                            tickHaptic()
                            contextSnapshot = manager.inspectActiveContext()
                            showContextSheet = true
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Outlined.DataUsage, contentDescription = null, tint = ctxAccent, modifier = Modifier.size(12.dp))
                            Text(
                                text = buildString {
                                    append("$approxContextPct%")
                                    if (totalTok > 0L) append(" · ${formatTokenCount(totalTok)}")
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = ctxAccent,
                                maxLines = 1
                            )
                            Box(
                                modifier = Modifier
                                    .width(18.dp)
                                    .height(3.dp)
                                    .clip(CircleShape)
                                    .background(ctxAccent.copy(alpha = 0.20f))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth((approxContextPct / 100f).coerceIn(0.06f, 1f))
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
                        color = pillBg(warnColor, alpha = 0.94f),
                        shadowElevation = 3.dp,
                        border = BorderStroke(1.dp, warnColor.copy(alpha = 0.30f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = McSpacing.Page, vertical = 2.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.Compress, null, tint = warnColor, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (settings.autoCompactEnabled) {
                                    "上下文已占 $approxContextPct%（达 ${settings.autoCompactThresholdPercent}% 将自动压缩，也可调大上限）"
                                } else {
                                    "上下文已占 $approxContextPct%，可调大上限或压缩早期历史以节省 Token"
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
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                            ) { Text("管理", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = warnColor) }
                        }
                    }
                }

                if (execState.phase != AiExecutionPhase.Idle) {
                    ExecutionStatusBanner(
                        state = execState,
                        isBusy = isBusy,
                        onStop = { manager.stopActiveRun() },
                        onResume = { manager.resumeActiveSession() }
                    )
                }
            }

            // ── 全透明悬浮底栏：悬浮能力胶囊条 + 附件预览 + 悬浮输入坞 ──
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
                    .padding(bottom = 6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = McSpacing.Page, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                        color = pillBg(Indigo),
                        shadowElevation = 3.dp,
                        border = BorderStroke(1.dp, Indigo.copy(alpha = 0.28f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                if (settings.operationMode == AiOperationMode.UiOnly) Icons.Outlined.TouchApp else Icons.Outlined.Build,
                                contentDescription = null,
                                tint = Indigo,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(modeLabel, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, color = Indigo)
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
                            color = pillBg(if (reasoningActive) Indigo else null),
                            shadowElevation = 3.dp,
                            border = BorderStroke(
                                1.dp,
                                if (reasoningActive) Indigo.copy(alpha = 0.36f) else Line.copy(alpha = 0.50f)
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Psychology,
                                    contentDescription = null,
                                    tint = if (reasoningActive) Indigo else Muted,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    "思考:${reasoningEffortLabel(settings.reasoningEffort)}",
                                    fontSize = 10.5.sp,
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
                        color = pillBg(if (settings.webSearchEnabled) Mint else null),
                        shadowElevation = 3.dp,
                        border = BorderStroke(
                            1.dp,
                            if (settings.webSearchEnabled) Mint.copy(alpha = 0.40f) else Line.copy(alpha = 0.50f)
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.5.dp),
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
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                when {
                                    !settings.webSearchEnabled -> "联网关"
                                    settings.webSearchDepth == AiWebSearchDepth.Deep -> "联网·深读"
                                    else -> "联网"
                                },
                                fontSize = 10.5.sp,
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
                        color = pillBg(if (settings.visionEnabled) Indigo else null),
                        shadowElevation = 3.dp,
                        border = BorderStroke(
                            1.dp,
                            if (settings.visionEnabled) Indigo.copy(alpha = 0.36f) else Line.copy(alpha = 0.50f)
                        )
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                if (settings.visionEnabled) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                                contentDescription = null,
                                tint = if (settings.visionEnabled) Indigo else Muted,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                if (settings.visionEnabled) "视觉" else "视觉关",
                                fontSize = 10.5.sp,
                                fontWeight = if (settings.visionEnabled) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (settings.visionEnabled) Indigo else Muted
                            )
                        }
                    }
                }

                if (pendingAttachments.isNotEmpty()) {
                    val hasImageWithoutVision = pendingAttachments.any { it.isImage } && !settings.visionEnabled
                    if (hasImageWithoutVision) {
                        Surface(
                            shape = McShape.Small,
                            color = pillBg(Indigo, alpha = 0.94f),
                            shadowElevation = 3.dp,
                            border = BorderStroke(1.dp, Indigo.copy(alpha = 0.28f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = McSpacing.Page, vertical = 2.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "已附带图片，但「视觉」开关已关闭（图片不会发给模型）",
                                    fontSize = 11.sp,
                                    color = Indigo,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(
                                    onClick = { manager.setVisionEnabled(true) },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                ) { Text("立即开启", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = McSpacing.Page, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        pendingAttachments.forEach { att ->
                            Surface(
                                shape = CircleShape,
                                color = pillBg(Indigo, alpha = 0.92f),
                                shadowElevation = 2.dp,
                                border = BorderStroke(1.dp, Indigo.copy(alpha = 0.28f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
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
                                                .padding(4.dp)
                                                .size(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                val dockActive = inputText.isNotBlank() || pendingAttachments.isNotEmpty()
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = pillBg(alpha = 0.94f),
                    shadowElevation = 6.dp,
                    border = BorderStroke(
                        1.dp,
                        if (dockActive) Indigo.copy(alpha = 0.42f) else Line.copy(alpha = 0.58f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = McSpacing.Page)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 3.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        IconButton(
                            onClick = { attachLauncher.launch(arrayOf("*/*")) },
                            enabled = !isBusy,
                            modifier = Modifier.size(38.dp)
                        ) {
                            Icon(
                                Icons.Outlined.AttachFile,
                                "上传文件或图片",
                                tint = Indigo,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        BasicTextField(
                            value = inputText,
                            onValueChange = { inputText = it },
                            maxLines = 4,
                            textStyle = TextStyle(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 13.5.sp,
                                lineHeight = 19.sp
                            ),
                            cursorBrush = SolidColor(Indigo),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 36.dp)
                                .padding(vertical = 8.dp),
                            decorationBox = { innerTextField ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (inputText.isEmpty()) {
                                        Text(
                                            text = when {
                                                compStatus.installed && activeProfile != null -> "输入指令或上传日志/配置/图片…"
                                                !compStatus.installed && activeProfile == null -> "请先下载 AI 组件并配置模型密钥…"
                                                !compStatus.installed -> "请先下载 AI 运行时组件…"
                                                else -> "请先在右上角配置模型与 API Key…"
                                            },
                                            fontSize = 13.sp,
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
                                colors = ButtonDefaults.buttonColors(containerColor = Coral),
                                shape = CircleShape,
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier
                                    .size(38.dp)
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
                                shape = CircleShape,
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier
                                    .size(38.dp)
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
                exportLauncher.launch("Minexa_AI_$safeTitle.md")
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
    isBusy: Boolean,
    onStop: () -> Unit,
    onResume: () -> Unit
) {
    val accent = when (state.phase) {
        AiExecutionPhase.WaitingApproval -> Color(0xFFD97706)
        AiExecutionPhase.Error -> Coral
        AiExecutionPhase.Interrupted, AiExecutionPhase.StepLimitReached -> Indigo
        else -> Mint
    }
    val pillSurface = accent.copy(alpha = 0.10f).compositeOver(
        MaterialTheme.colorScheme.surface.copy(alpha = 0.94f)
    )
    Surface(
        shape = McShape.Row,
        color = pillSurface,
        shadowElevation = 3.dp,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.28f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = McSpacing.Page, vertical = 2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 11.dp, vertical = 6.dp),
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
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = state.message.ifBlank { state.phase.name },
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = accent,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (state.currentStep > 0) {
                Text(
                    text = "进度：第 ${state.currentStep}/${state.maxSteps} 步" +
                        (if (state.activeJobId != null) " · 后台任务 ${state.activeJobId}" else ""),
                    fontSize = 11.sp,
                    color = Muted
                )
            }
        }
        if (isBusy) {
            TextButton(onClick = onStop, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                Text("中止", color = Coral, fontSize = 12.sp)
            }
        } else if (state.phase == AiExecutionPhase.Interrupted || state.phase == AiExecutionPhase.StepLimitReached) {
            TextButton(onClick = onResume, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                Text("继续恢复", color = Indigo, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
    }
}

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
    TonalSurfaceCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (!installed) Icons.Outlined.CloudDownload else Icons.Outlined.Key,
                contentDescription = null,
                tint = Indigo,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (!installed) "首次使用需联网下载 AI 运行时组件" else "请先配置你的 AI API Key 与模型",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (!installed) {
                "运行时与工具包按需从官方仓库下载（约 450 KB），不占用应用主安装包体积。"
            } else {
                "密钥由你自行提供，支持 OpenAI / DeepSeek / Claude / Gemini / Ollama 及自定义接口，使用 Android Keystore 硬件加密保存。"
            },
            fontSize = 12.sp,
            color = Muted,
            lineHeight = 17.sp
        )
        if (installing) {
            Spacer(Modifier.height(8.dp))
            Text(stage, fontSize = 12.sp, color = Indigo)
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { (progress / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (!error.isNullOrBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(error, fontSize = 12.sp, color = Coral)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!installed) {
                if (installing) {
                    OutlinedButton(
                        onClick = onCancelInstall,
                        shape = McShape.ControlCompact
                    ) {
                        Text("取消下载", color = Coral)
                    }
                } else {
                    Button(
                        onClick = onInstall,
                        shape = McShape.ControlCompact
                    ) {
                        Text("一键联网下载")
                    }
                }
            }
            OutlinedButton(
                onClick = onOpenSettings,
                shape = McShape.ControlCompact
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
    onOpenSettings: () -> Unit
) {
    McSurfaceCard(shape = McShape.Card) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        listOf(
                            Indigo.copy(alpha = 0.08f),
                            Color.Transparent
                        )
                    )
                )
                .border(1.dp, Indigo.copy(alpha = 0.22f), McShape.Card)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    Indigo.copy(alpha = 0.18f),
                                    Indigo.copy(alpha = 0.07f)
                                )
                            )
                        )
                        .border(1.dp, Indigo.copy(alpha = 0.28f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_minexa_ai_glyph),
                        contentDescription = null,
                        tint = Indigo,
                        modifier = Modifier.size(23.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Minexa 自主运维智能体", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = "$activeServer · " +
                            (if (isRunning) "运行中 ($onlinePlayers/$maxPlayers)" else "已停止"),
                        fontSize = 12.sp,
                        color = Muted
                    )
                }
                StatusDotPill(
                    text = if (runtimeReady) "就绪" else "待下载",
                    color = if (runtimeReady) Mint else Muted,
                    modifier = Modifier.clickable { onOpenSettings() }
                )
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
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.End
            ) {
                Surface(
                    shape = userBubbleShape,
                    color = Indigo,
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                    modifier = Modifier
                        .widthIn(max = 314.dp)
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
                                        color = Color.White.copy(alpha = 0.18f)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                if (att.isImage) Icons.Outlined.Image else Icons.Outlined.Description,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Text(
                                                att.displayName.take(24),
                                                color = Color.White,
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
                                color = Color.White,
                                fontSize = 14.sp,
                                lineHeight = 20.sp
                            )
                        }
                    }
                }
                if (showUserActions) {
                    Row(
                        modifier = Modifier.padding(top = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = {
                                onCopyText(message.content, "已复制消息内容")
                                showUserActions = false
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                        ) { Text("复制", fontSize = 11.sp, color = Muted) }
                        if (!isTurnRunning) {
                            TextButton(
                                onClick = {
                                    showUserActions = false
                                    onEditUserMessage(message)
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                            ) { Text("编辑重发", fontSize = 11.sp, color = Indigo) }
                            TextButton(
                                onClick = {
                                    showUserActions = false
                                    onDeleteMessage(message.id)
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                            ) { Text("删除", fontSize = 11.sp, color = Coral) }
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
                    .padding(horizontal = 10.dp, vertical = 8.dp),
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
                    ) { Text("重试", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Coral) }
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

            McSurfaceCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize(),
                shape = McShape.Card
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            width = 1.dp,
                            color = if (activelyStreaming) Indigo.copy(alpha = 0.34f) else Line.copy(alpha = 0.32f),
                            shape = McShape.Card
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // 0. 仅当无过程抽屉或流式生成纯文本时显示极简头标，节省对话垂直空间
                    if (!hasProcessDetails) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_minexa_ai_glyph),
                                contentDescription = null,
                                tint = Indigo,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Minexa AI",
                                fontSize = 10.5.sp,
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
                    }

                    // 1. 深度思考与命令/工具执行过程：统一紧凑可折叠抽屉（默认收起，避免长任务刷屏）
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
                                        if (hasReasoning) add("思考 ${message.reasoning.length}字")
                                        if (timelineCalls.isNotEmpty()) {
                                            add("${timelineCalls.size} 项操作($okCount/${timelineCalls.size})")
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
                                    .clickable { expandProcess = !expandProcess }
                                    .padding(horizontal = 9.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (runningTool != null || (activelyStreaming && message.content.isBlank())) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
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
                                        modifier = Modifier.size(14.dp)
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
                                    modifier = Modifier.size(15.dp)
                                )
                            }

                            // 折叠态仅在实时思考无正文或后台长任务跑日志时给极精简 1-3 行实时提示
                            if (!expandProcess) {
                                if (activelyStreaming && hasReasoning && message.content.isBlank() && runningTool == null) {
                                    val liveThought = message.reasoning.lineSequence().lastOrNull { it.isNotBlank() }.orEmpty().take(72)
                                    if (liveThought.isNotBlank()) {
                                        Text(
                                            text = liveThought,
                                            fontSize = 10.5.sp,
                                            color = Muted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(start = 9.dp, end = 9.dp, bottom = 6.dp)
                                        )
                                    }
                                } else if (runningTool != null && runningTool.activeJobId != null && runningTool.jobTailLines.isNotEmpty()) {
                                    Column(modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 6.dp)) {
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
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(McShape.Small)
                                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.65f))
                                                .border(1.dp, Indigo.copy(alpha = 0.16f), McShape.Small)
                                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                        ) {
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
                                                    lineHeight = 16.sp
                                                )
                                            }
                                        }
                                    }
                                    if (timelineCalls.isNotEmpty()) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(McShape.Small)
                                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.72f))
                                                .border(1.dp, Line.copy(alpha = 0.32f), McShape.Small)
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

                    // 5. 底部轻量元信息（Token/耗时）与日常操作栏（复制 / 重生成 / 删除）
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
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = metaParts.joinToString(" · "),
                                    fontSize = 10.sp,
                                    color = Muted,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (hasCopyable) {
                                    IconButton(
                                        onClick = { onCopyText(message.content, "已复制回复正文") },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Outlined.ContentCopy, "复制", tint = Muted, modifier = Modifier.size(14.dp))
                                    }
                                }
                                if (isLastAssistant && !isTurnRunning) {
                                    IconButton(
                                        onClick = onRegenerate,
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            Icons.Outlined.Refresh,
                                            if (!message.errorMessage.isNullOrBlank()) "重试" else "重新生成",
                                            tint = if (!message.errorMessage.isNullOrBlank()) Coral else Indigo,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                                if (!isTurnRunning) {
                                    IconButton(
                                        onClick = { onDeleteMessage(message.id) },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(Icons.Outlined.DeleteOutline, "删除", tint = Muted, modifier = Modifier.size(14.dp))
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
        color = CoralSoft.copy(alpha = 0.35f),
        border = BorderStroke(1.2.dp, Coral.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                Text(tc.riskReason, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurface)
            }
            if (tc.argumentsSummary.isNotBlank()) {
                Text(
                    text = "目标与参数：${tc.argumentsSummary}",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = Muted
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(
                    onClick = { onApprove(AiApprovalDecision.AllowOnce) },
                    shape = McShape.ControlCompact,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("允许本次", fontSize = 12.sp)
                }
                if (tc.allowSessionTrust) {
                    OutlinedButton(
                        onClick = { onApprove(AiApprovalDecision.AllowForSession) },
                        shape = McShape.ControlCompact,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("本次会话信任此类", fontSize = 12.sp)
                    }
                }
                TextButton(
                    onClick = { onApprove(AiApprovalDecision.Deny) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text("拒绝", color = Coral, fontSize = 12.sp)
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
            .padding(horizontal = 9.dp, vertical = 6.dp)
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
                    modifier = Modifier.size(13.dp)
                )
            }
            Text(
                text = tc.displayName.ifBlank { tc.toolName },
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val briefArg = when {
                tc.jobProgressText.isNotBlank() && isActivelyRunning -> tc.jobProgressText
                isPausedOrCancelled -> tc.resultText.ifBlank { "已暂停" }.lineSequence().firstOrNull().orEmpty().take(36)
                else -> tc.argumentsSummary
            }
            if (briefArg.isNotBlank()) {
                Text(
                    text = briefArg,
                    fontSize = 10.5.sp,
                    color = if (isActivelyRunning) Indigo else Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (isPausedOrCancelled) {
                Text("已暂停", fontSize = 10.sp, color = Muted)
            } else if (tc.durationMs > 0) {
                Text("${tc.durationMs}ms", fontSize = 10.sp, color = Muted)
            }
            Icon(
                if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                null,
                tint = Muted,
                modifier = Modifier.size(14.dp)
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
            Column(modifier = Modifier.padding(top = 5.dp)) {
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
                    IconButton(onClick = onClearCurrent) {
                        Icon(Icons.Outlined.CleaningServices, "清空当前对话", tint = Coral, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onCopyMarkdown) {
                        Icon(Icons.Outlined.ContentCopy, "复制当前会话 Markdown", tint = Indigo, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onExportMarkdown) {
                        Icon(Icons.Outlined.Download, "导出 Markdown", tint = Indigo, modifier = Modifier.size(18.dp))
                    }
                    TextButton(onClick = onCreate) {
                        Icon(Icons.Outlined.Add, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("新对话")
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
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(s.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                            IconButton(onClick = {
                                renamingTarget = s
                                renameText = s.title
                            }) {
                                Icon(Icons.Outlined.Edit, "重命名", tint = Muted, modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { onDelete(s.id) }) {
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
            if (entries.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("暂无工具调用记录", fontSize = 13.sp, color = Muted)
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(380.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(entries, key = { it.id }) { e ->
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
