package com.mineserve.mobile.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.mineserve.mobile.ui.components.rememberSafeLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.PictureInPictureAlt
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.ai.api.AiOperationMode
import com.mineserve.ai.api.AiPermissionMode
import com.mineserve.ai.api.AiProtocol
import com.mineserve.ai.api.AiProviderPresets
import com.mineserve.ai.api.AiProviderProfile
import com.mineserve.ai.api.AiReasoningEffort
import com.mineserve.ai.api.AiRemoteMcpServer
import com.mineserve.ai.api.AiSearchBackendProbeResult
import com.mineserve.ai.api.AiToolLoadMode
import com.mineserve.ai.api.AiWebSearchDepth
import com.mineserve.ai.api.AiWebSearchProvider
import com.mineserve.mobile.ai.AiAgentManager
import com.mineserve.mobile.ai.AiComponentStatus
import com.mineserve.mobile.ai.AiHostUiPrefs
import com.mineserve.mobile.ai.AiRegistryConfig
import com.mineserve.mobile.service.StatusOverlay
import com.mineserve.mobile.ui.CardHeaderRow
import com.mineserve.mobile.ui.HintNote
import com.mineserve.mobile.ui.McSurfaceCard
import com.mineserve.mobile.ui.McSwitch
import com.mineserve.mobile.ui.SegmentedTabs
import com.mineserve.mobile.ui.StatusDotPill
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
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
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToInt

/**
 * AI Agent 配置中心（三分栏全高面板）：
 * - Tab 0「模型与能力」：快捷就绪引导、多模型供应商与 Keystore 密钥管理、执行操作模式、视觉与联网搜索配置
 * - Tab 1「安全与策略」：安全确认档位、工具加载策略、执行步数与上下文记忆预算、自定义系统提示词
 * - Tab 2「组件与扩展」：AI 运行时与工具包 OTA/离线导入管理、外部联网 MCP 服务器扩展
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiAgentSettingsSheet(
    manager: AiAgentManager,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val screenHeightDp = LocalConfiguration.current.screenHeightDp

    val compStatus by manager.componentStatus.collectAsState()
    val settings by manager.settings.collectAsState()
    val uiPrefs by manager.uiPrefs.collectAsState()
    val profiles by manager.profiles.collectAsState()
    val credRev by manager.credentialRevision.collectAsState()
    val vaultError by manager.vaultError.collectAsState()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var editingProfile by remember { mutableStateOf<AiProviderProfile?>(null) }
    var creatingNewProfile by remember { mutableStateOf(false) }
    var showAddRemoteMcp by remember { mutableStateOf(false) }
    var confirmUninstallComponents by remember { mutableStateOf(false) }
    var deletingProfile by remember { mutableStateOf<AiProviderProfile?>(null) }
    var deletingMcpServer by remember { mutableStateOf<AiRemoteMcpServer?>(null) }
    var showAdvancedComponents by rememberSaveable { mutableStateOf(false) }
    var customManifestDraft by remember(settings.customManifestUrl) { mutableStateOf(settings.customManifestUrl) }
    var customPromptDraft by remember(settings.customSystemPrompt) { mutableStateOf(settings.customSystemPrompt) }

    val activeProfile = remember(profiles, settings.activeProfileId) {
        profiles.firstOrNull { it.id == settings.activeProfileId } ?: profiles.firstOrNull()
    }

    LaunchedEffect(vaultError) {
        val err = vaultError
        if (!err.isNullOrBlank()) {
            Toast.makeText(context, err, Toast.LENGTH_LONG).show()
        }
    }

    val dexPicker = rememberSafeLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
            if (stream != null) {
                manager.importLocalDex(stream) { res ->
                    scope.launch {
                        val msg = if (res.isSuccess) "已导入本地 AI 运行时 DEX" else "导入失败：${res.exceptionOrNull()?.message}"
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    val packPicker = rememberSafeLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
            if (stream != null) {
                manager.importLocalToolPack(stream) { res ->
                    scope.launch {
                        val msg = if (res.isSuccess) "已导入工具包 v${res.getOrNull()?.version}" else "导入失败：${res.exceptionOrNull()?.message}"
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height((screenHeightDp * 0.86f).dp)
                .navigationBarsPadding()
        ) {
            // ── 固定顶栏：标题 + 实时就绪摘要 + 三分栏切换 ────────────────
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = McSpacing.Page)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "AI 智能体配置",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(2.dp))
                        ReadinessSubtitleRow(
                            compStatus = compStatus,
                            activeProfile = activeProfile
                        )
                    }
                    TextButton(onClick = onDismiss) {
                        Text("完成", fontWeight = FontWeight.SemiBold)
                    }
                }

                AnimatedVisibility(
                    visible = !vaultError.isNullOrBlank(),
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .clip(McShape.Row)
                            .background(CoralSoft)
                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "密钥库错误：${vaultError.orEmpty()}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = Coral,
                            lineHeight = 16.sp,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { manager.clearVaultError() },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("忽略", fontSize = 12.sp, color = Coral, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                SegmentedTabs(
                    options = listOf("模型与能力", "安全与策略", "组件与扩展"),
                    selectedIndex = selectedTab,
                    dots = listOf(
                        if (profiles.isEmpty()) Coral else null,
                        null,
                        when {
                            !compStatus.installed -> Coral
                            compStatus.updateAvailableVersion != null -> Indigo
                            else -> null
                        }
                    ),
                    onSelect = { selectedTab = it }
                )

                Spacer(Modifier.height(10.dp))
            }

            HorizontalDivider(color = Line.copy(alpha = 0.35f))

            // ── 分栏滚动内容区 ──────────────────────────────────────────
            val contentScroll = rememberScrollState()
            LaunchedEffect(selectedTab) {
                contentScroll.scrollTo(0)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(contentScroll)
                    .padding(top = 6.dp, bottom = 24.dp)
            ) {
                when (selectedTab) {
                    0 -> ModelAndCapabilitiesTab(
                        compStatus = compStatus,
                        settings = settings,
                        uiPrefs = uiPrefs,
                        profiles = profiles,
                        activeProfileId = activeProfile?.id.orEmpty(),
                        manager = manager,
                        credRev = credRev,
                        onOpenComponentsTab = { selectedTab = 2 },
                        onCreateProfile = { creatingNewProfile = true },
                        onEditProfile = { editingProfile = it },
                        onDeleteProfile = { deletingProfile = it }
                    )

                    1 -> SafetyAndPolicyTab(
                        settings = settings,
                        manager = manager,
                        customPromptDraft = customPromptDraft,
                        onCustomPromptDraftChange = { customPromptDraft = it },
                        onSaveCustomPrompt = {
                            manager.updateSettings { it.copy(customSystemPrompt = customPromptDraft.trim()) }
                            Toast.makeText(context, "已保存长期偏好备注", Toast.LENGTH_SHORT).show()
                        },
                        onResetCustomPrompt = {
                            customPromptDraft = settings.customSystemPrompt
                        }
                    )

                    else -> ComponentsAndExtensionsTab(
                        compStatus = compStatus,
                        settings = settings,
                        manager = manager,
                        showAdvanced = showAdvancedComponents,
                        onToggleAdvanced = { showAdvancedComponents = !showAdvancedComponents },
                        customManifestDraft = customManifestDraft,
                        onCustomManifestDraftChange = { customManifestDraft = it },
                        onSaveCustomManifest = { url ->
                            if (url.isNotEmpty() && !AiRegistryConfig.isSecureHttpsUrl(url)) {
                                Toast.makeText(
                                    context,
                                    "自定义清单 URL 必须使用 https://（已拦截明文 http://）",
                                    Toast.LENGTH_LONG
                                ).show()
                            } else {
                                manager.updateSettings { it.copy(customManifestUrl = url) }
                                Toast.makeText(
                                    context,
                                    if (url.isEmpty()) "已恢复默认分发仓库" else "已保存自定义 HTTPS 清单源",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        onPickDex = { dexPicker.launch(arrayOf("*/*")) },
                        onPickToolPack = { packPicker.launch(arrayOf("application/json", "*/*")) },
                        onRequestUninstall = { confirmUninstallComponents = true },
                        onAddRemoteMcp = { showAddRemoteMcp = true },
                        onRequestDeleteMcp = { deletingMcpServer = it }
                    )
                }
            }
        }
    }

    if (creatingNewProfile || editingProfile != null) {
        AiProfileEditorDialog(
            initial = editingProfile,
            manager = manager,
            onDismiss = {
                creatingNewProfile = false
                editingProfile = null
            },
            onSave = { profile, key ->
                manager.saveProfile(profile, key, setActive = true)
                creatingNewProfile = false
                editingProfile = null
            }
        )
    }

    if (showAddRemoteMcp) {
        RemoteMcpAddDialog(
            onDismiss = { showAddRemoteMcp = false },
            onSave = { srv, tok ->
                manager.saveRemoteMcpServer(srv, tok)
                showAddRemoteMcp = false
            }
        )
    }

    if (confirmUninstallComponents) {
        AppDialog(
            onDismissRequest = { confirmUninstallComponents = false },
            title = { Text("卸载 AI 运行时组件？") },
            text = { Text("将删除本地已下载的 AI 运行时与工具包文件（不会删除你的 API Key 与历史对话），后续可随时重新联网下载。") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmUninstallComponents = false
                        manager.uninstallComponents()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Coral)
                ) { Text("确认卸载") }
            },
            dismissButton = { TextButton(onClick = { confirmUninstallComponents = false }) { Text("取消") } }
        )
    }

    deletingProfile?.let { target ->
        AppDialog(
            onDismissRequest = { deletingProfile = null },
            title = { Text("删除模型配置？") },
            text = { Text("将移除「${target.name}（${target.model}）」及其硬件加密保存的 API Key，无法恢复。") },
            confirmButton = {
                Button(
                    onClick = {
                        manager.deleteProfile(target.id)
                        deletingProfile = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Coral)
                ) { Text("确认删除") }
            },
            dismissButton = { TextButton(onClick = { deletingProfile = null }) { Text("取消") } }
        )
    }

    deletingMcpServer?.let { target ->
        AppDialog(
            onDismissRequest = { deletingMcpServer = null },
            title = { Text("移除 MCP 服务器？") },
            text = { Text("将移除外部 MCP 扩展「${target.name}」（${target.url}）及其加密令牌。") },
            confirmButton = {
                Button(
                    onClick = {
                        manager.deleteRemoteMcpServer(target.id)
                        deletingMcpServer = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Coral)
                ) { Text("确认移除") }
            },
            dismissButton = { TextButton(onClick = { deletingMcpServer = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun ReadinessSubtitleRow(
    compStatus: AiComponentStatus,
    activeProfile: AiProviderProfile?
) {
    val dotColor: Color
    val label: String
    when {
        compStatus.installing -> {
            dotColor = Indigo
            label = "正在安装组件 · ${compStatus.progressPercent}%"
        }
        !compStatus.installed -> {
            dotColor = Coral
            label = "未安装运行时组件 · 需先联网下载"
        }
        activeProfile == null -> {
            dotColor = Indigo
            label = "运行时 v${compStatus.runtimeVersionName} · 请添加模型配置"
        }
        else -> {
            dotColor = Mint
            label = "${activeProfile.name} · ${activeProfile.model} · v${compStatus.runtimeVersionName}"
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            color = Muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// Tab 0：模型与能力（高频日常配置）
// ═════════════════════════════════════════════════════════════════════════════

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelAndCapabilitiesTab(
    compStatus: AiComponentStatus,
    settings: com.mineserve.ai.api.AiAgentSettings,
    uiPrefs: AiHostUiPrefs,
    profiles: List<AiProviderProfile>,
    activeProfileId: String,
    manager: AiAgentManager,
    credRev: Int,
    onOpenComponentsTab: () -> Unit,
    onCreateProfile: () -> Unit,
    onEditProfile: (AiProviderProfile) -> Unit,
    onDeleteProfile: (AiProviderProfile) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 仅在运行时未安装时展示顶部快捷引导条，安装完成后自动消失，保持界面清爽
    if (!compStatus.installed) {
        TonalSurfaceCard(animateSize = true) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(McShape.Row)
                        .background(CoralSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Outlined.CloudDownload, null, tint = Coral, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("需先安装 AI 运行时组件", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "官方仓库按需下载（约 450 KB），也可切换至「组件与扩展」导入本地包。",
                        fontSize = 11.sp,
                        color = Muted,
                        lineHeight = 15.sp
                    )
                }
            }
            if (compStatus.installing) {
                Spacer(Modifier.height(8.dp))
                Text(compStatus.stage, fontSize = 11.sp, color = Indigo)
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { (compStatus.progressPercent / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            compStatus.error?.let { err ->
                Spacer(Modifier.height(6.dp))
                Text(err, fontSize = 11.sp, color = Coral, lineHeight = 15.sp)
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (compStatus.installing) {
                    OutlinedButton(
                        onClick = { manager.cancelComponentInstall() },
                        shape = McShape.ControlCompact,
                        modifier = Modifier.weight(1f)
                    ) { Text("取消下载", color = Coral) }
                } else {
                    Button(
                        onClick = { manager.installOrUpdateComponents() },
                        shape = McShape.ControlCompact,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.CloudDownload, null, modifier = Modifier.size(McIcon.Inline))
                        Spacer(Modifier.width(6.dp))
                        Text("一键联网下载")
                    }
                    OutlinedButton(
                        onClick = onOpenComponentsTab,
                        shape = McShape.ControlCompact
                    ) { Text("组件管理") }
                }
            }
        }
    }

    // ── 1. 模型供应商与密钥管理 ─────────────────────────────────────
    TonalSurfaceCard {
        CardHeaderRow(
            icon = Icons.Outlined.Key,
            iconBg = IndigoSoft,
            iconTint = Indigo,
            title = "模型配置与密钥",
            trailing = {
                TextButton(
                    onClick = onCreateProfile,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Outlined.Add, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("新增", fontWeight = FontWeight.SemiBold)
                }
            }
        )
        Spacer(Modifier.height(6.dp))
        if (profiles.isEmpty()) {
            HintNote("尚未配置模型。支持 OpenAI、DeepSeek、Claude、Gemini、Ollama 及任意兼容中转站，API Key 采用 Android Keystore 硬件级加密隔离。")
            Spacer(Modifier.height(10.dp))
            Button(
                onClick = onCreateProfile,
                shape = McShape.ControlCompact,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Outlined.Add, null, modifier = Modifier.size(McIcon.Inline))
                Spacer(Modifier.width(6.dp))
                Text("添加首个模型配置")
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                profiles.forEach { p ->
                    val isActive = p.id == activeProfileId
                    val masked = remember(p.id, profiles, credRev) { manager.maskedApiKey(p.id) }
                    McSurfaceCard(
                        onClick = { manager.selectProfile(p.id) },
                        border = if (isActive) BorderStroke(1.5.dp, Indigo) else null,
                        shape = McShape.Row
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (isActive) Modifier.background(IndigoSoft.copy(alpha = 0.25f)) else Modifier
                                )
                                .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = p.name,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (isActive) {
                                        Spacer(Modifier.width(6.dp))
                                        StatusDotPill("当前使用", Indigo, showDot = false)
                                    }
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = "${protocolLabel(p.protocol)} · ${p.model}",
                                    fontSize = 12.sp,
                                    color = Muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = if (masked.isNotEmpty()) "Keystore 加密：$masked" else "未填写 API Key（本地模型可留空）",
                                    fontSize = 11.sp,
                                    color = if (masked.isNotEmpty()) Muted else Coral.copy(alpha = 0.85f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(onClick = { onEditProfile(p) }) {
                                Icon(Icons.Outlined.Edit, "编辑", tint = Indigo, modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { onDeleteProfile(p) }) {
                                Icon(Icons.Outlined.DeleteOutline, "删除", tint = Coral, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    // ── 2. 执行操作模式 ─────────────────────────────────────────────
    TonalSurfaceCard {
        CardHeaderRow(
            icon = Icons.Outlined.TouchApp,
            iconBg = IndigoSoft,
            iconTint = Indigo,
            title = "执行操作模式",
            trailing = {
                StatusDotPill("免截屏·免无障碍", Mint, showDot = false)
            }
        )
        Spacer(Modifier.height(10.dp))
        SegmentedTabs(
            options = listOf("工具为主", "使用工具", "界面操作"),
            selectedIndex = when (settings.operationMode) {
                AiOperationMode.ToolsFirstUiFallback -> 0
                AiOperationMode.ToolsOnly -> 1
                AiOperationMode.UiOnly -> 2
            },
            onSelect = { idx ->
                val next = when (idx) {
                    1 -> AiOperationMode.ToolsOnly
                    2 -> AiOperationMode.UiOnly
                    else -> AiOperationMode.ToolsFirstUiFallback
                }
                manager.setOperationMode(next)
            }
        )
        Spacer(Modifier.height(8.dp))
        InsetSummaryBox(
            text = when (settings.operationMode) {
                AiOperationMode.ToolsFirstUiFallback ->
                    "推荐模式：优先调用后端 Agent 工具直达功能；无工具覆盖或需要页面交互时，再通过原生组件接口补充操作。"
                AiOperationMode.ToolsOnly ->
                    "纯工具模式：仅通过后端 Agent 工具执行服务器、文件、模组、隧道与运行诊断，不触发页面跳转。"
                AiOperationMode.UiOnly ->
                    "纯界面模式：直接通过原生 Compose 语义树点击、输入、切换与滚动本 App 界面（严禁截屏，免高权限）。"
            }
        )
    }

    // ── 2.5 思考程度（推理深度） ────────────────────────────────────
    TonalSurfaceCard {
        CardHeaderRow(
            icon = Icons.Outlined.Psychology,
            iconBg = IndigoSoft,
            iconTint = Indigo,
            title = "思考程度（推理深度）",
            trailing = {
                StatusDotPill(
                    text = reasoningEffortLabel(settings.reasoningEffort),
                    color = if (settings.reasoningEffort == AiReasoningEffort.Off) Muted else Indigo,
                    showDot = false
                )
            }
        )
        Spacer(Modifier.height(10.dp))
        SegmentedTabs(
            options = listOf("自动", "关闭", "低", "中", "高"),
            selectedIndex = when (settings.reasoningEffort) {
                AiReasoningEffort.Auto -> 0
                AiReasoningEffort.Off -> 1
                AiReasoningEffort.Low -> 2
                AiReasoningEffort.Medium -> 3
                AiReasoningEffort.High -> 4
            },
            onSelect = { idx ->
                val next = when (idx) {
                    1 -> AiReasoningEffort.Off
                    2 -> AiReasoningEffort.Low
                    3 -> AiReasoningEffort.Medium
                    4 -> AiReasoningEffort.High
                    else -> AiReasoningEffort.Auto
                }
                manager.setReasoningEffort(next)
            }
        )
        Spacer(Modifier.height(8.dp))
        InsetSummaryBox(
            text = when (settings.reasoningEffort) {
                AiReasoningEffort.Auto ->
                    "跟随模型默认设置（不额外传递思考参数，兼容所有普通非思考模型）。"
                AiReasoningEffort.Off ->
                    "尽量关闭思考过程，追求最快响应与最低 Token 消耗（若模型不支持关闭会自动兼容回退）。"
                AiReasoningEffort.Low ->
                    "低思考强度（Claude/Gemini 约 2K 思考预算，OpenAI reasoning_effort=low），适合日常查询与简单操作。"
                AiReasoningEffort.Medium ->
                    "中等思考强度（约 8K 思考预算，OpenAI reasoning_effort=medium），平衡推理深度与速度。"
                AiReasoningEffort.High ->
                    "高思考强度（Claude 16K / Gemini 24K 思考预算，OpenAI reasoning_effort=high），适合复杂崩溃分析与多步排错。"
            }
        )
    }

    // ── 3. 多模态与联网能力 ─────────────────────────────────────────
    TonalSurfaceCard(animateSize = true) {
        CardHeaderRow(
            icon = Icons.Outlined.AutoAwesome,
            iconBg = IndigoSoft,
            iconTint = Indigo,
            title = "多模态与联网能力"
        )
        Spacer(Modifier.height(8.dp))

        CapabilitySwitchRow(
            icon = Icons.Outlined.Visibility,
            iconBg = if (settings.visionEnabled) IndigoSoft else FieldBg,
            iconTint = if (settings.visionEnabled) Indigo else Muted,
            title = "图片理解（视觉能力）",
            subtitle = "仅控制主动上传的图片是否发给多模态模型；纯文本模型建议关闭，绝不用于截屏操控界面。",
            checked = settings.visionEnabled,
            onCheckedChange = { manager.setVisionEnabled(it) }
        )

        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = Line.copy(alpha = 0.35f))
        Spacer(Modifier.height(10.dp))

        CapabilitySwitchRow(
            icon = Icons.Outlined.Public,
            iconBg = if (settings.webSearchEnabled) MintSoft else FieldBg,
            iconTint = if (settings.webSearchEnabled) Mint else Muted,
            title = "AI 联网搜索",
            subtitle = "多引擎 RRF 融合检索、Readability 正文提炼与 BM25 段落抽取；支持并发子查询与深读引文。",
            checked = settings.webSearchEnabled,
            onCheckedChange = { manager.setWebSearchEnabled(it) }
        )

        AnimatedVisibility(
            visible = settings.webSearchEnabled,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            var probingSearch by remember { mutableStateOf(false) }
            var probeResults by remember { mutableStateOf<List<AiSearchBackendProbeResult>>(emptyList()) }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp)
                    .clip(McShape.Row)
                    .background(FieldBg.copy(alpha = 0.55f))
                    .border(1.dp, Line.copy(alpha = 0.35f), McShape.Row)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("默认检索深度", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                val depthOptions = listOf(
                    AiWebSearchDepth.Fast to "快速摘要",
                    AiWebSearchDepth.Balanced to "均衡 RRF（推荐）",
                    AiWebSearchDepth.Deep to "深度研究"
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    depthOptions.forEach { (depth, label) ->
                        val selected = settings.webSearchDepth == depth
                        Surface(
                            onClick = { manager.setWebSearchDepth(depth) },
                            shape = McShape.Small,
                            color = if (selected) MintSoft.copy(alpha = 0.78f) else MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (selected) Mint.copy(alpha = 0.45f) else Line.copy(alpha = 0.45f)
                            )
                        ) {
                            Text(
                                text = label,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) Mint else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }
                    }
                }
                Text(
                    text = when (settings.webSearchDepth) {
                        AiWebSearchDepth.Fast -> "仅返回多源摘要，延迟最低；适合轻量事实核对。"
                        AiWebSearchDepth.Balanced -> "短窗聚合多引擎并用 RRF 交叉印证重排，兼顾速度与准确率。"
                        AiWebSearchDepth.Deep -> "自动并发抓取 Top 3 命中页面正文，并通过 BM25+MMR 提炼带引文证据片段。"
                    },
                    fontSize = 11.sp,
                    color = Muted,
                    lineHeight = 15.sp
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f).padding(end = 10.dp)) {
                        Text("SPA / 403 自动提炼回退", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "web_fetch 遇到前端 SPA 空壳或反爬拦截时，自动通过 r.jina.ai 提炼 Markdown（先经 SSRF 拦截）。",
                            fontSize = 10.5.sp,
                            color = Muted,
                            lineHeight = 14.sp
                        )
                    }
                    McSwitch(
                        checked = settings.webSearchReaderFallback,
                        onCheckedChange = { manager.setWebSearchReaderFallback(it) }
                    )
                }

                HorizontalDivider(color = Line.copy(alpha = 0.28f))
                Text("免密钥国内直连引擎（支持多源 RRF 与熔断回退）", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                val freeBackends = listOf(
                    AiWebSearchProvider.BuiltIn to "智能 RRF 聚合（推荐）",
                    AiWebSearchProvider.UapiPro to "UApiPro 聚合",
                    AiWebSearchProvider.Shenma to "神马 / 夸克",
                    AiWebSearchProvider.So360 to "360 搜索",
                    AiWebSearchProvider.BingCn to "必应中文"
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    freeBackends.forEach { (provider, label) ->
                        val selected = settings.webSearchProvider == provider
                        Surface(
                            onClick = { manager.setWebSearchProvider(provider) },
                            shape = McShape.Small,
                            color = if (selected) IndigoSoft.copy(alpha = 0.72f) else MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (selected) Indigo.copy(alpha = 0.45f) else Line.copy(alpha = 0.45f)
                            )
                        ) {
                            Text(
                                text = label,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) Indigo else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                Text("专业 AI Search API / 自建扩展引擎", fontSize = 11.sp, fontWeight = FontWeight.Medium, color = Muted)
                val customBackends = listOf(
                    AiWebSearchProvider.Bocha to "博查 Bocha",
                    AiWebSearchProvider.Tavily to "Tavily",
                    AiWebSearchProvider.Exa to "Exa",
                    AiWebSearchProvider.Brave to "Brave",
                    AiWebSearchProvider.Jina to "Jina Search",
                    AiWebSearchProvider.Searxng to "SearXNG"
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    customBackends.forEach { (provider, label) ->
                        val selected = settings.webSearchProvider == provider
                        Surface(
                            onClick = { manager.setWebSearchProvider(provider) },
                            shape = McShape.Small,
                            color = if (selected) IndigoSoft.copy(alpha = 0.72f) else MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (selected) Indigo.copy(alpha = 0.45f) else Line.copy(alpha = 0.45f)
                            )
                        ) {
                            Text(
                                text = label,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) Indigo else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                when (settings.webSearchProvider) {
                    AiWebSearchProvider.BuiltIn -> {
                        Text(
                            "无需 Key：短窗并发收集 DeepSeek 原生搜索（若激活）、UApiPro、必应中文、神马/夸克、360，结合 focus 模式按需联动 GitHub / Wikipedia，使用 RRF 融合去重并由自适应熔断器避让故障源。",
                            fontSize = 11.sp,
                            color = Muted,
                            lineHeight = 15.sp
                        )
                    }

                    AiWebSearchProvider.UapiPro,
                    AiWebSearchProvider.Shenma,
                    AiWebSearchProvider.So360,
                    AiWebSearchProvider.BingCn -> {
                        val engineNote = when (settings.webSearchProvider) {
                            AiWebSearchProvider.UapiPro -> "优先调用 UApiPro 免费聚合 JSON 接口（国内直连无验证码），异常或空结果自动切换多源 RRF 聚合。"
                            AiWebSearchProvider.Shenma -> "优先调用神马/夸克移动搜索（400–800ms 低延迟直连），受限或无结果时自动回退至多源 RRF 聚合。"
                            AiWebSearchProvider.So360 -> "优先调用 360 搜索，若高频触发安全验证会自动指数冷却避让并无缝切换至其它健康引擎。"
                            AiWebSearchProvider.BingCn -> "优先调用必应中文 RSS 与网页解析，若遇限流或 0 匹配低质结果自动回退多源 RRF 聚合。"
                            else -> ""
                        }
                        Text(engineNote, fontSize = 11.sp, color = Muted, lineHeight = 15.sp)
                    }

                    AiWebSearchProvider.Bocha,
                    AiWebSearchProvider.Tavily,
                    AiWebSearchProvider.Exa,
                    AiWebSearchProvider.Brave,
                    AiWebSearchProvider.Jina -> {
                        val isJina = settings.webSearchProvider == AiWebSearchProvider.Jina
                        var searchKeyDraft by remember(settings.webSearchProvider) { mutableStateOf("") }
                        val maskedSearchKey = remember(settings.webSearchProvider, credRev) {
                            manager.maskedWebSearchApiKey(settings.webSearchProvider)
                        }
                        if (isJina) {
                            Text(
                                "Jina Search (s.jina.ai) 支持免 Key 基础额度；配置 API Key 后可显著提升并发与配额。",
                                fontSize = 11.sp,
                                color = Muted,
                                lineHeight = 15.sp
                            )
                        }
                        OutlinedTextField(
                            value = searchKeyDraft,
                            onValueChange = { searchKeyDraft = it },
                            label = {
                                Text(
                                    if (maskedSearchKey.isNotEmpty()) "${settings.webSearchProvider.name} Key（已存：$maskedSearchKey）"
                                    else if (isJina) "Jina API Key（可选）"
                                    else "${settings.webSearchProvider.name} API Key",
                                    fontSize = 12.sp
                                )
                            },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                            trailingIcon = {
                                if (searchKeyDraft.isNotBlank()) {
                                    TextButton(onClick = {
                                        manager.saveWebSearchApiKey(searchKeyDraft, settings.webSearchProvider)
                                        searchKeyDraft = ""
                                        Toast.makeText(context, "已加密保存搜索 API Key", Toast.LENGTH_SHORT).show()
                                    }) { Text("保存") }
                                }
                            }
                        )
                    }

                    AiWebSearchProvider.Searxng -> {
                        var searxUrlDraft by remember(settings.webSearchBaseUrl) {
                            mutableStateOf(settings.webSearchBaseUrl)
                        }
                        OutlinedTextField(
                            value = searxUrlDraft,
                            onValueChange = { searxUrlDraft = it },
                            label = { Text("SearXNG 实例地址", fontSize = 12.sp) },
                            placeholder = { Text("https://searx.example.com", fontSize = 12.sp) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier.fillMaxWidth(),
                            trailingIcon = {
                                if (searxUrlDraft.trim() != settings.webSearchBaseUrl) {
                                    TextButton(onClick = {
                                        manager.updateSettings { it.copy(webSearchBaseUrl = searxUrlDraft.trim()) }
                                        Toast.makeText(context, "已保存 SearXNG 地址", Toast.LENGTH_SHORT).show()
                                    }) { Text("保存") }
                                }
                            }
                        )
                    }
                }

                // 一键实测全网搜索引擎连通性、延迟与熔断状态
                HorizontalDivider(color = Line.copy(alpha = 0.28f))
                OutlinedButton(
                    onClick = {
                        if (!compStatus.installed) {
                            Toast.makeText(context, "请先安装 AI 运行时组件", Toast.LENGTH_SHORT).show()
                            onOpenComponentsTab()
                            return@OutlinedButton
                        }
                        probingSearch = true
                        scope.launch {
                            probeResults = runCatching { manager.probeWebSearchBackends() }.getOrDefault(emptyList())
                            probingSearch = false
                        }
                    },
                    enabled = !probingSearch,
                    shape = McShape.ControlCompact,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (probingSearch) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("正在并发检测国内外引擎与熔断健康度…", fontSize = 12.sp)
                    } else {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (probeResults.isEmpty()) "全面检测搜索引擎连通性与延迟" else "重新检测搜索引擎",
                            fontSize = 12.sp
                        )
                    }
                }

                if (probeResults.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        probeResults.forEach { res ->
                            val stateTint = when (res.healthState) {
                                "healthy" -> Mint
                                "needs_key", "cooldown" -> Indigo
                                else -> if (res.ok) Mint else Coral
                            }
                            val stateBadge = when (res.healthState) {
                                "healthy" -> "健康"
                                "cooldown" -> "熔断冷却"
                                "needs_key" -> "待配密钥"
                                else -> if (res.ok) "可用" else "异常"
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(McShape.Small)
                                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.65f))
                                    .border(1.dp, Line.copy(alpha = 0.30f), McShape.Small)
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(stateTint)
                                )
                                Column(Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = res.displayName,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        Text(
                                            text = if (res.domesticDirect) "国内直连" else "海外",
                                            fontSize = 10.sp,
                                            color = if (res.domesticDirect) Indigo else Muted,
                                            modifier = Modifier
                                                .clip(McShape.Small)
                                                .background((if (res.domesticDirect) Indigo else Muted).copy(alpha = 0.12f))
                                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                        Text(
                                            text = stateBadge,
                                            fontSize = 10.sp,
                                            color = stateTint,
                                            modifier = Modifier
                                                .clip(McShape.Small)
                                                .background(stateTint.copy(alpha = 0.12f))
                                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                    Text(
                                        text = res.statusNote,
                                        fontSize = 10.sp,
                                        color = if (res.ok) Muted else stateTint,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = "${res.latencyMs}ms",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (res.ok) Mint else Muted
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // ── 4. 界面光效与后台悬浮窗 ─────────────────────────────────────
    var canDrawOverlay by remember { mutableStateOf(StatusOverlay.canDraw(context)) }
    LifecycleResumeEffect(Unit) {
        canDrawOverlay = StatusOverlay.canDraw(context)
        onPauseOrDispose { }
    }
    fun openOverlayPermissionSettings() {
        val opened = runCatching {
            context.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                )
            )
        }.isSuccess
        if (!opened) {
            runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) }
        }
    }

    TonalSurfaceCard(animateSize = true) {
        CardHeaderRow(
            icon = Icons.Outlined.BlurOn,
            iconBg = IndigoSoft,
            iconTint = Indigo,
            title = "界面光效与悬浮窗"
        )
        Spacer(Modifier.height(8.dp))

        CapabilitySwitchRow(
            icon = Icons.Outlined.BlurOn,
            iconBg = if (uiPrefs.ambientGlowEnabled) IndigoSoft else FieldBg,
            iconTint = if (uiPrefs.ambientGlowEnabled) Indigo else Muted,
            title = "动态背景光晕",
            subtitle = "在 AI 智能体界面背景叠加低饱和呼吸光场，随思考与执行阶段柔和变化，关闭后零动画开销。",
            checked = uiPrefs.ambientGlowEnabled,
            onCheckedChange = { manager.setAmbientGlowEnabled(it) }
        )

        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = Line.copy(alpha = 0.35f))
        Spacer(Modifier.height(10.dp))

        CapabilitySwitchRow(
            icon = Icons.Outlined.PictureInPictureAlt,
            iconBg = if (uiPrefs.backgroundOverlayEnabled) MintSoft else FieldBg,
            iconTint = if (uiPrefs.backgroundOverlayEnabled) Mint else Muted,
            title = "应用外 AI 智能体悬浮窗",
            subtitle = "应用退至后台后，通过系统悬浮窗实时查看 AI 执行状态、步骤进度与当前操作，并支持一键返回或停止。",
            checked = uiPrefs.backgroundOverlayEnabled,
            onCheckedChange = { enabled ->
                if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !StatusOverlay.canDraw(context)) {
                    openOverlayPermissionSettings()
                    Toast.makeText(
                        context,
                        "请授予「显示在其他应用上层」权限后返回，退至后台时悬浮窗将自动生效",
                        Toast.LENGTH_LONG
                    ).show()
                }
                manager.setBackgroundOverlayEnabled(enabled)
            }
        )

        AnimatedVisibility(
            visible = uiPrefs.backgroundOverlayEnabled,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .clip(McShape.Row)
                    .background(if (canDrawOverlay) MintSoft.copy(alpha = 0.45f) else CoralSoft.copy(alpha = 0.45f))
                    .border(
                        1.dp,
                        (if (canDrawOverlay) Mint else Coral).copy(alpha = 0.32f),
                        McShape.Row
                    )
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (canDrawOverlay) {
                        "悬浮窗权限已就绪：AI 执行任务期间退至后台将自动展示可拖动状态悬浮窗。"
                    } else {
                        "尚未授予系统悬浮窗权限，当前已安全降级（不影响 AI 后台运行）。"
                    },
                    fontSize = 11.sp,
                    color = if (canDrawOverlay) Mint else Coral,
                    lineHeight = 15.sp,
                    modifier = Modifier.weight(1f)
                )
                if (!canDrawOverlay) {
                    Spacer(Modifier.width(6.dp))
                    TextButton(
                        onClick = { openOverlayPermissionSettings() },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text("去授权", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Coral)
                    }
                } else {
                    Spacer(Modifier.width(6.dp))
                    TextButton(
                        onClick = {
                            val ok = com.mineserve.mobile.McApplication.get(context)
                                .aiOverlayCoordinator.showPreview()
                            if (!ok) {
                                canDrawOverlay = false
                                openOverlayPermissionSettings()
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                    ) {
                        Text("预览", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Mint)
                    }
                }
            }
        }
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// Tab 1：安全与策略（权限护栏、推理深度、上下文预算、偏好提示词）
// ═════════════════════════════════════════════════════════════════════════════

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SafetyAndPolicyTab(
    settings: com.mineserve.ai.api.AiAgentSettings,
    manager: AiAgentManager,
    customPromptDraft: String,
    onCustomPromptDraftChange: (String) -> Unit,
    onSaveCustomPrompt: () -> Unit,
    onResetCustomPrompt: () -> Unit
) {
    // ── 1. 安全确认档位 ─────────────────────────────────────────────
    TonalSurfaceCard(animateSize = true) {
        val tierPill = when (settings.permissionMode) {
            AiPermissionMode.Strict -> "严格逐审" to Indigo
            AiPermissionMode.Standard -> "标准护栏" to Mint
            AiPermissionMode.FullTrust -> "完全信任 · 免确认" to Coral
        }
        CardHeaderRow(
            icon = Icons.Outlined.Security,
            iconBg = if (settings.permissionMode == AiPermissionMode.FullTrust) CoralSoft else IndigoSoft,
            iconTint = if (settings.permissionMode == AiPermissionMode.FullTrust) Coral else Indigo,
            title = "安全确认档位",
            trailing = {
                StatusDotPill(
                    text = tierPill.first,
                    color = tierPill.second,
                    showDot = settings.permissionMode == AiPermissionMode.FullTrust
                )
            }
        )
        Spacer(Modifier.height(10.dp))
        SegmentedTabs(
            options = listOf("严格模式", "标准安全", "完全信任"),
            selectedIndex = when (settings.permissionMode) {
                AiPermissionMode.Strict -> 0
                AiPermissionMode.Standard -> 1
                AiPermissionMode.FullTrust -> 2
            },
            dots = listOf(null, null, Coral),
            onSelect = { idx ->
                val next = when (idx) {
                    0 -> AiPermissionMode.Strict
                    2 -> AiPermissionMode.FullTrust
                    else -> AiPermissionMode.Standard
                }
                manager.setPermissionMode(next)
            }
        )
        Spacer(Modifier.height(8.dp))
        when (settings.permissionMode) {
            AiPermissionMode.Strict -> {
                InsetSummaryBox(
                    text = "自动执行：仅纯只读信息查询\n人工确认：所有配置写入、状态变更、命令发送与界面修改操作均逐次确认"
                )
            }

            AiPermissionMode.Standard -> {
                InsetSummaryBox(
                    text = "自动执行：只读查询、常规配置与安全操作\n人工确认：删除/覆盖文件、停服重启、快照还原、Shell 命令、破坏性界面点击"
                )
            }

            AiPermissionMode.FullTrust -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(McShape.Row)
                        .background(CoralSoft.copy(alpha = 0.28f))
                        .border(1.dp, Coral.copy(alpha = 0.40f), McShape.Row)
                        .padding(11.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "高危警告：全自动免确认已开启（含永久删除与强杀进程）",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Coral
                    )
                    Text(
                        text = "自动执行：全部只读、读写、永久删除（服务器/世界/文件）、强杀停服、快照还原与任意 Shell 命令均不再弹窗确认。\n安全底线：越界路径沙箱隔离、安全设置页 UI 写入拦截与全量审计日志依然强制生效；仅建议在已备份或受信任环境短期使用。",
                        fontSize = 11.sp,
                        color = Muted,
                        lineHeight = 16.sp
                    )
                }
            }
        }
    }

    // ── 2. 推理与上下文策略 ─────────────────────────────────────────
    TonalSurfaceCard {
        CardHeaderRow(
            icon = Icons.Outlined.Tune,
            iconBg = IndigoSoft,
            iconTint = Indigo,
            title = "推理与上下文策略"
        )
        Spacer(Modifier.height(10.dp))

        Text("工具加载策略", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        SegmentedTabs(
            options = listOf("按需分组（省 Token）", "全量工具直出"),
            selectedIndex = if (settings.toolLoadMode == AiToolLoadMode.DynamicGroups) 0 else 1,
            onSelect = { idx ->
                manager.updateSettings {
                    it.copy(toolLoadMode = if (idx == 0) AiToolLoadMode.DynamicGroups else AiToolLoadMode.AllTools)
                }
            }
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = if (settings.toolLoadMode == AiToolLoadMode.DynamicGroups) {
                "高频核心工具常驻，其余领域由 AI 自动按需展开，可节省约 70% 工具描述 Token。"
            } else {
                "每轮对话直接注入全部工具定义，适合超大上下文旗舰模型减少一次分组调用。"
            },
            fontSize = 11.sp,
            color = Muted,
            lineHeight = 15.sp
        )

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = Line.copy(alpha = 0.35f))
        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("单轮最大自动执行步数", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            StatusDotPill("${settings.maxStepsPerTurn} 步", Indigo, showDot = false)
        }
        Slider(
            value = settings.maxStepsPerTurn.toFloat().coerceIn(5f, 50f),
            onValueChange = { v ->
                manager.updateSettings { it.copy(maxStepsPerTurn = v.roundToInt().coerceIn(5, 50)) }
            },
            valueRange = 5f..50f,
            steps = 8
        )
        SliderScaleRow("5 步（保守）", "20 步（推荐）", "50 步（深度）")

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = Line.copy(alpha = 0.35f))
        Spacer(Modifier.height(10.dp))

        val budgetChars = settings.contextCharBudget.coerceIn(32_000, 512_000)
        val budgetK = budgetChars / 1000
        val approxTokK = (budgetChars / 3000).coerceAtLeast(1)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("上下文记忆预算", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            StatusDotPill("${budgetK}K 字 · ≈${approxTokK}K tok", Indigo, showDot = false)
        }
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf(
                48_000 to "48K",
                128_000 to "128K（推荐）",
                256_000 to "256K",
                512_000 to "512K"
            ).forEach { (preset, label) ->
                FilterChip(
                    selected = budgetChars == preset,
                    onClick = { manager.updateSettings { it.copy(contextCharBudget = preset) } },
                    label = { Text(label, fontSize = 11.sp) }
                )
            }
        }
        Slider(
            value = budgetChars.toFloat(),
            onValueChange = { v ->
                val snappedK = (v / 16_000f).roundToInt().coerceIn(2, 32) * 16_000
                manager.updateSettings { it.copy(contextCharBudget = snappedK) }
            },
            valueRange = 32_000f..512_000f
        )
        SliderScaleRow("32K（省流）", "128K（推荐）", "512K（超大上下文）")

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = Line.copy(alpha = 0.35f))
        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("自动压缩上下文", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    if (settings.autoCompactEnabled) {
                        "任务执行中达到 ${settings.autoCompactThresholdPercent}% 时自动提炼摘要并继续"
                    } else {
                        "关闭后仅支持手动在上下文面板触发压缩"
                    },
                    fontSize = 11.sp,
                    color = Muted
                )
            }
            McSwitch(
                checked = settings.autoCompactEnabled,
                onCheckedChange = { enabled ->
                    manager.updateSettings { it.copy(autoCompactEnabled = enabled) }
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
                        onClick = { manager.updateSettings { it.copy(autoCompactThresholdPercent = pct) } },
                        label = { Text("阈值 $pct%", fontSize = 11.sp) }
                    )
                }
                FilterChip(
                    selected = settings.autoCompactUseLlm,
                    onClick = { manager.updateSettings { it.copy(autoCompactUseLlm = !it.autoCompactUseLlm) } },
                    label = {
                        Text(
                            if (settings.autoCompactUseLlm) "AI 智能摘要" else "本地快速摘要",
                            fontSize = 11.sp
                        )
                    }
                )
            }
        }
    }

    // ── 3. 自定义系统提示词与偏好 ───────────────────────────────────
    TonalSurfaceCard {
        CardHeaderRow(
            icon = Icons.Outlined.EditNote,
            iconBg = IndigoSoft,
            iconTint = Indigo,
            title = "自定义系统提示词与偏好"
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = customPromptDraft,
            onValueChange = onCustomPromptDraftChange,
            label = { Text("长期偏好备注（每轮自动附带）", fontSize = 12.sp) },
            placeholder = { Text("例如：我的主服是 Paper 1.21.4 生存服，回答请简洁，改配置前先备份", fontSize = 12.sp) },
            minLines = 2,
            maxLines = 5,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))
        val isDirty = customPromptDraft.trim() != settings.customSystemPrompt.trim()
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "当前 ${customPromptDraft.trim().length} 字",
                fontSize = 11.sp,
                color = Muted
            )
            if (isDirty) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onResetCustomPrompt) { Text("还原", color = Muted) }
                    Button(
                        onClick = onSaveCustomPrompt,
                        shape = McShape.ControlCompact,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) { Text("保存备注", fontSize = 12.sp) }
                }
            }
        }
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// Tab 2：组件与扩展（运行时 OTA、离线导入、自定义源、外部 MCP）
// ═════════════════════════════════════════════════════════════════════════════

@Composable
private fun ComponentsAndExtensionsTab(
    compStatus: AiComponentStatus,
    settings: com.mineserve.ai.api.AiAgentSettings,
    manager: AiAgentManager,
    showAdvanced: Boolean,
    onToggleAdvanced: () -> Unit,
    customManifestDraft: String,
    onCustomManifestDraftChange: (String) -> Unit,
    onSaveCustomManifest: (String) -> Unit,
    onPickDex: () -> Unit,
    onPickToolPack: () -> Unit,
    onRequestUninstall: () -> Unit,
    onAddRemoteMcp: () -> Unit,
    onRequestDeleteMcp: (AiRemoteMcpServer) -> Unit
) {
    // ── 1. AI 运行时与工具包管理 ────────────────────────────────────
    TonalSurfaceCard(animateSize = true) {
        CardHeaderRow(
            icon = Icons.Outlined.CloudDownload,
            iconBg = IndigoSoft,
            iconTint = Indigo,
            title = "AI 运行时与工具包",
            trailing = {
                StatusDotPill(
                    text = if (compStatus.installed) "已就绪" else "未安装",
                    color = if (compStatus.installed) Mint else Coral,
                    pulsing = compStatus.installing
                )
            }
        )
        Spacer(Modifier.height(10.dp))

        if (compStatus.installed) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricTile(
                    label = "运行时",
                    value = "v${compStatus.runtimeVersionName.ifBlank { "-" }}",
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "工具包",
                    value = "v${compStatus.toolPackVersion.ifBlank { "-" }}",
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "磁盘占用",
                    value = "${(compStatus.diskSizeBytes / 1024).coerceAtLeast(1)} KB",
                    modifier = Modifier.weight(1f)
                )
            }
        } else {
            InsetSummaryBox(
                text = "按需从官方仓库（${AiRegistryConfig.DEFAULT_REGISTRY_REPO}/${AiRegistryConfig.DEFAULT_REGISTRY_DIR}）下载，不占用主安装包体积，并经过 SHA-256 哈希与 0444 只读校验。"
            )
        }

        if (compStatus.updateAvailableVersion != null) {
            Spacer(Modifier.height(8.dp))
            StatusBannerRow(
                text = "发现新版本：v${compStatus.updateAvailableVersion}，建议立即更新",
                accent = Indigo,
                bg = IndigoSoft.copy(alpha = 0.7f)
            )
        } else if (!compStatus.lastUpdateCheckNote.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            StatusBannerRow(
                text = compStatus.lastUpdateCheckNote!!,
                accent = Mint,
                bg = MintSoft.copy(alpha = 0.7f)
            )
        }

        if (compStatus.installing) {
            Spacer(Modifier.height(8.dp))
            Text(compStatus.stage, fontSize = 12.sp, color = Indigo)
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { (compStatus.progressPercent / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth()
            )
        }

        compStatus.error?.let { err ->
            Spacer(Modifier.height(8.dp))
            StatusBannerRow(
                text = err,
                accent = Coral,
                bg = CoralSoft.copy(alpha = 0.7f)
            )
        }

        Spacer(Modifier.height(12.dp))

        // 主操作双按钮（清爽对称，不堆叠）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (compStatus.installing) {
                OutlinedButton(
                    onClick = { manager.cancelComponentInstall() },
                    shape = McShape.ControlCompact,
                    modifier = Modifier.weight(1f)
                ) { Text("取消下载", color = Coral) }
            } else {
                Button(
                    onClick = { manager.installOrUpdateComponents() },
                    shape = McShape.ControlCompact,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.CloudDownload, null, modifier = Modifier.size(McIcon.Inline))
                    Spacer(Modifier.width(6.dp))
                    Text(if (compStatus.installed) "更新 / 重下组件" else "一键联网下载")
                }
            }
            OutlinedButton(
                onClick = { manager.checkComponentUpdate() },
                enabled = !compStatus.installing && !compStatus.checkingUpdate,
                shape = McShape.ControlCompact
            ) {
                Icon(Icons.Outlined.Refresh, null, modifier = Modifier.size(McIcon.Inline))
                Spacer(Modifier.width(4.dp))
                Text(if (compStatus.checkingUpdate) "检查中…" else "检查更新")
            }
        }

        Spacer(Modifier.height(10.dp))
        HorizontalDivider(color = Line.copy(alpha = 0.35f))

        // 折叠式高级管理（离线导入 / 自定义清单 / 卸载）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(McShape.Row)
                .clickable(onClick = onToggleAdvanced)
                .padding(vertical = 10.dp, horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("高级组件管理", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "离线导入 DEX/工具包、自定义分发源与卸载清理",
                    fontSize = 11.sp,
                    color = Muted
                )
            }
            Icon(
                imageVector = if (showAdvanced) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = if (showAdvanced) "收起" else "展开",
                tint = Muted
            )
        }

        AnimatedVisibility(
            visible = showAdvanced,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onPickDex,
                        enabled = !compStatus.installing,
                        shape = McShape.ControlCompact,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.FileOpen, null, modifier = Modifier.size(McIcon.Inline))
                        Spacer(Modifier.width(4.dp))
                        Text("导入 DEX", fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = onPickToolPack,
                        enabled = !compStatus.installing,
                        shape = McShape.ControlCompact,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.FileOpen, null, modifier = Modifier.size(McIcon.Inline))
                        Spacer(Modifier.width(4.dp))
                        Text("导入工具包", fontSize = 12.sp)
                    }
                }

                val manifestDirty = customManifestDraft.trim() != settings.customManifestUrl
                val customManifestInvalidHttp = customManifestDraft.trim().isNotEmpty() &&
                    !AiRegistryConfig.isSecureHttpsUrl(customManifestDraft.trim())
                OutlinedTextField(
                    value = customManifestDraft,
                    onValueChange = onCustomManifestDraftChange,
                    label = { Text("自定义清单 URL（仅限 HTTPS，留空用默认仓库）", fontSize = 12.sp) },
                    placeholder = { Text("https://.../manifest.json", fontSize = 12.sp) },
                    isError = customManifestInvalidHttp,
                    supportingText = {
                        Text(
                            text = if (customManifestInvalidHttp) {
                                "安全限制：仅允许 https:// 链接，禁止明文 http:// 防止运行时代码被中间人篡改。"
                            } else {
                                "高危提示：动态运行时与宿主同进程执行，仅填写你完全信任的 HTTPS 仓库地址。"
                            },
                            fontSize = 11.sp,
                            color = if (customManifestInvalidHttp) Coral else Muted
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = {
                        if (manifestDirty) {
                            TextButton(
                                enabled = !customManifestInvalidHttp,
                                onClick = { onSaveCustomManifest(customManifestDraft.trim()) }
                            ) {
                                Text("保存")
                            }
                        } else if (settings.customManifestUrl.isNotEmpty()) {
                            TextButton(onClick = {
                                onCustomManifestDraftChange("")
                                onSaveCustomManifest("")
                            }) { Text("清空", color = Muted) }
                        }
                    }
                )

                if (compStatus.installed) {
                    OutlinedButton(
                        onClick = onRequestUninstall,
                        shape = McShape.ControlCompact,
                        border = BorderStroke(1.dp, Coral.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.DeleteOutline, null, tint = Coral, modifier = Modifier.size(McIcon.Inline))
                        Spacer(Modifier.width(6.dp))
                        Text("卸载本地 AI 运行时组件", color = Coral, fontSize = 12.sp)
                    }
                }
            }
        }
    }

    // ── 2. 外部联网 MCP 服务器 ──────────────────────────────────────
    TonalSurfaceCard {
        CardHeaderRow(
            icon = Icons.Outlined.Extension,
            iconBg = IndigoSoft,
            iconTint = Indigo,
            title = "外部联网 MCP 服务器",
            trailing = {
                TextButton(
                    onClick = onAddRemoteMcp,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(Icons.Outlined.Add, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(3.dp))
                    Text("添加", fontWeight = FontWeight.SemiBold)
                }
            }
        )
        Spacer(Modifier.height(6.dp))
        if (settings.remoteMcpServers.isEmpty()) {
            HintNote("可按需接入支持 Streamable HTTP 的远端 MCP 服务器，AI 对话时自动联网拉取其扩展工具清单。")
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                settings.remoteMcpServers.forEach { srv ->
                    McSurfaceCard(shape = McShape.Row) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = srv.name,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = srv.url,
                                    fontSize = 11.sp,
                                    color = Muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            McSwitch(
                                checked = srv.enabled,
                                onCheckedChange = { en -> manager.saveRemoteMcpServer(srv.copy(enabled = en), null) }
                            )
                            IconButton(onClick = { onRequestDeleteMcp(srv) }) {
                                Icon(Icons.Outlined.DeleteOutline, "删除", tint = Coral, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// 复用小组件（高对比、克制留白、主题自适应）
// ═════════════════════════════════════════════════════════════════════════════

@Composable
private fun CapabilitySwitchRow(
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(McShape.Row)
                .background(iconBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, fontSize = 11.sp, color = Muted, lineHeight = 15.sp)
        }
        Spacer(Modifier.width(8.dp))
        McSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun InsetSummaryBox(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(McShape.Row)
            .background(FieldBg.copy(alpha = 0.6f))
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            color = Muted,
            lineHeight = 16.sp
        )
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(McShape.Row)
            .background(FieldBg.copy(alpha = 0.65f))
            .border(1.dp, Line.copy(alpha = 0.28f), McShape.Row)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Text(label, fontSize = 10.sp, color = Muted)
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
private fun StatusBannerRow(
    text: String,
    accent: Color,
    bg: Color
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(McShape.Row)
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Text(
            text = text,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = accent,
            lineHeight = 16.sp
        )
    }
}

@Composable
private fun SliderScaleRow(left: String, center: String, right: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(left, fontSize = 10.sp, color = Muted)
        Text(center, fontSize = 10.sp, color = Muted)
        Text(right, fontSize = 10.sp, color = Muted)
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// 弹窗：模型供应商配置编辑（基础必填 + 连接检测 + 折叠高级参数）
// ═════════════════════════════════════════════════════════════════════════════

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiProfileEditorDialog(
    initial: AiProviderProfile?,
    manager: AiAgentManager,
    onDismiss: () -> Unit,
    onSave: (AiProviderProfile, String?) -> Unit
) {
    val scope = rememberCoroutineScope()
    val profileId = remember(initial) { initial?.id ?: "p-${UUID.randomUUID().toString().take(8)}" }
    var name by remember(initial) { mutableStateOf(initial?.name ?: "OpenAI") }
    var protocol by remember(initial) { mutableStateOf(initial?.protocol ?: AiProtocol.OpenAiCompatible) }
    var baseUrl by remember(initial) { mutableStateOf(initial?.baseUrl ?: "https://api.openai.com/v1") }
    var model by remember(initial) { mutableStateOf(initial?.model ?: "gpt-4o") }
    var apiKey by remember(initial) { mutableStateOf("") }
    var keyDirty by remember(initial) { mutableStateOf(initial == null) }
    var revealKey by remember { mutableStateOf(false) }
    var temperature by remember(initial) { mutableStateOf(initial?.temperature?.toFloat() ?: 0.2f) }
    var maxTokensText by remember(initial) { mutableStateOf((initial?.maxOutputTokens ?: 8192).toString()) }
    var presetId by remember(initial) { mutableStateOf(initial?.presetId ?: "openai") }
    var showAdvancedParams by remember { mutableStateOf(false) }

    var testing by remember { mutableStateOf(false) }
    var testResultText by remember { mutableStateOf<String?>(null) }
    var testResultOk by remember { mutableStateOf(true) }
    var fetchingModels by remember { mutableStateOf(false) }
    var fetchedModels by remember { mutableStateOf<List<String>>(emptyList()) }

    val credRev by manager.credentialRevision.collectAsState()
    val existingMasked = remember(profileId, credRev) { if (initial != null) manager.maskedApiKey(profileId) else "" }
    val baseUrlValid = remember(baseUrl) {
        val u = baseUrl.trim()
        u.startsWith("http://") || u.startsWith("https://")
    }
    val dialogScrollState = rememberScrollState()

    LaunchedEffect(testResultText, fetchedModels.size) {
        if (testResultText != null || fetchedModels.isNotEmpty()) {
            dialogScrollState.animateScrollTo(dialogScrollState.maxValue)
        }
    }

    fun currentDraft() = AiProviderProfile(
        id = profileId,
        name = name.trim().ifEmpty { model.trim().ifEmpty { "AI 配置" } },
        protocol = protocol,
        baseUrl = baseUrl.trim(),
        model = model.trim(),
        temperature = temperature.toDouble(),
        maxOutputTokens = (maxTokensText.toIntOrNull() ?: 8192).coerceIn(256, 65536),
        presetId = presetId
    )

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "添加 AI 模型配置" else "编辑模型配置") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(dialogScrollState),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("快捷预设", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Muted)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AiProviderPresets.all.forEach { preset ->
                        FilterChip(
                            selected = presetId == preset.id,
                            onClick = {
                                presetId = preset.id
                                name = preset.displayName
                                protocol = preset.protocol
                                baseUrl = preset.defaultBaseUrl
                                model = preset.defaultModel
                            },
                            label = { Text(preset.displayName, fontSize = 11.sp) }
                        )
                    }
                }

                SegmentedTabs(
                    options = listOf("OpenAI 兼容", "Anthropic", "Gemini"),
                    selectedIndex = when (protocol) {
                        AiProtocol.OpenAiCompatible -> 0
                        AiProtocol.Anthropic -> 1
                        AiProtocol.Gemini -> 2
                    },
                    onSelect = { idx ->
                        protocol = when (idx) {
                            1 -> AiProtocol.Anthropic
                            2 -> AiProtocol.Gemini
                            else -> AiProtocol.OpenAiCompatible
                        }
                    }
                )

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("配置名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("API 地址 (Base URL)") },
                    isError = baseUrl.isNotBlank() && !baseUrlValid,
                    supportingText = if (baseUrl.isNotBlank() && !baseUrlValid) {
                        { Text("请以 http:// 或 https:// 开头", fontSize = 11.sp) }
                    } else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = {
                        apiKey = it
                        keyDirty = true
                    },
                    label = { Text(if (existingMasked.isNotEmpty() && !keyDirty) "API Key（已存：$existingMasked）" else "API Key") },
                    placeholder = { Text(if (existingMasked.isNotEmpty()) "留空则保留原密钥" else "sk-...") },
                    singleLine = true,
                    visualTransformation = if (revealKey) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { revealKey = !revealKey }) {
                            Icon(if (revealKey) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, null)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("模型名称 (Model ID)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            fetchingModels = true
                            scope.launch {
                                val res = manager.fetchModels(currentDraft(), apiKey.takeIf { keyDirty })
                                fetchingModels = false
                                res.onSuccess { list ->
                                    fetchedModels = list
                                    testResultOk = true
                                    testResultText = "已拉取 ${list.size} 个可用模型"
                                }.onFailure { e ->
                                    testResultOk = false
                                    testResultText = "拉取模型失败：${e.message}"
                                }
                            }
                        },
                        enabled = !fetchingModels && !testing,
                        shape = McShape.ControlCompact,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (fetchingModels) "拉取中…" else "拉取模型列表", fontSize = 12.sp, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = {
                            testing = true
                            scope.launch {
                                val res = manager.testConnection(currentDraft(), apiKey.takeIf { keyDirty })
                                testing = false
                                testResultOk = res.ok
                                testResultText = if (res.ok) "${res.message} (${res.latencyMs}ms)" else res.message
                                if (res.detectedModels.isNotEmpty()) fetchedModels = res.detectedModels
                            }
                        },
                        enabled = !testing && !fetchingModels,
                        shape = McShape.ControlCompact,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (testing) {
                            CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(if (testing) "测试中…" else "测试连接", fontSize = 12.sp, maxLines = 1)
                    }
                }

                testResultText?.let { msg ->
                    StatusBannerRow(
                        text = msg,
                        accent = if (testResultOk) Mint else Coral,
                        bg = (if (testResultOk) MintSoft else CoralSoft).copy(alpha = 0.7f)
                    )
                }

                if (fetchedModels.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        fetchedModels.take(18).forEach { m ->
                            FilterChip(
                                selected = model == m,
                                onClick = { model = m },
                                label = { Text(m, fontSize = 11.sp, maxLines = 1) }
                            )
                        }
                    }
                }

                // 折叠高级生成参数，减少表单视觉负担，同时一行展示当前摘要
                HorizontalDivider(color = Line.copy(alpha = 0.35f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(McShape.Row)
                        .clickable { showAdvancedParams = !showAdvancedParams }
                        .padding(vertical = 6.dp, horizontal = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("高级生成参数", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Temp ${"%.2f".format(temperature)} · Max ${maxTokensText.ifBlank { "8192" }}",
                            fontSize = 11.sp,
                            color = Muted
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = if (showAdvancedParams) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            contentDescription = null,
                            tint = Muted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                AnimatedVisibility(
                    visible = showAdvancedParams,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Temperature（采样随机度）", fontSize = 12.sp, color = Muted)
                            Text("%.2f".format(temperature), fontSize = 12.sp, color = Indigo, fontWeight = FontWeight.SemiBold)
                        }
                        Slider(
                            value = temperature,
                            onValueChange = { temperature = it },
                            valueRange = 0f..1.2f
                        )
                        OutlinedTextField(
                            value = maxTokensText,
                            onValueChange = { maxTokensText = it.filter { ch -> ch.isDigit() }.take(5) },
                            label = { Text("单次最大输出 Token") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val draft = currentDraft()
                    onSave(draft, if (keyDirty) apiKey else null)
                },
                enabled = baseUrlValid && model.isNotBlank()
            ) {
                Icon(Icons.Outlined.Check, null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("保存")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun RemoteMcpAddDialog(
    onDismiss: () -> Unit,
    onSave: (AiRemoteMcpServer, String?) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加外部联网 MCP 服务器") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称") },
                    placeholder = { Text("例如：团队运维工具集") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Streamable HTTP 端点 URL") },
                    placeholder = { Text("https://.../mcp") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("Bearer 令牌（可选，加密保存）") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        AiRemoteMcpServer(
                            id = "mcp-${UUID.randomUUID().toString().take(8)}",
                            name = name.trim().ifEmpty { "MCP 扩展" },
                            url = url.trim(),
                            enabled = true
                        ),
                        token.trim().takeIf { it.isNotEmpty() }
                    )
                },
                enabled = url.trim().startsWith("http://") || url.trim().startsWith("https://")
            ) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

private fun protocolLabel(protocol: AiProtocol): String = when (protocol) {
    AiProtocol.OpenAiCompatible -> "OpenAI 兼容"
    AiProtocol.Anthropic -> "Anthropic"
    AiProtocol.Gemini -> "Gemini"
}

internal fun reasoningEffortLabel(effort: AiReasoningEffort): String = when (effort) {
    AiReasoningEffort.Auto -> "自动"
    AiReasoningEffort.Off -> "关闭"
    AiReasoningEffort.Low -> "低"
    AiReasoningEffort.Medium -> "中"
    AiReasoningEffort.High -> "高"
}
