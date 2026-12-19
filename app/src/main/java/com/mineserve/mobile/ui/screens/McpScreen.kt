package com.mineserve.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import com.mineserve.mobile.ui.components.rememberSafeLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.R
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.mcp.McpCallLog
import com.mineserve.mobile.mcp.McpJobRegistry
import com.mineserve.mobile.mcp.McpJobSnapshot
import com.mineserve.mobile.mcp.McpServerManager
import com.mineserve.mobile.mcp.McpSkillDoc
import com.mineserve.mobile.mcp.McpToolCatalog
import com.mineserve.mobile.mcp.McpToolCategory
import com.mineserve.mobile.mcp.McpToolDef
import com.mineserve.mobile.ui.AnimatedCardVisibility
import com.mineserve.mobile.ui.CardHeaderRow
import com.mineserve.mobile.ui.HintNote
import com.mineserve.mobile.ui.IconBadge
import com.mineserve.mobile.ui.McSwitch
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.MonospaceCodeWell
import com.mineserve.mobile.ui.SegmentedTabs
import com.mineserve.mobile.ui.StatusDotPill
import com.mineserve.mobile.ui.SubPageTopHeader
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.WarnNote
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.components.skinButtonColors
import com.mineserve.mobile.ui.components.skinTileOverlay
import com.mineserve.mobile.ui.pageSurface
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
import com.mineserve.mobile.ui.theme.DarkTerminalPalette
import com.mineserve.mobile.ui.theme.FieldGray
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.MintSoft
import com.mineserve.mobile.ui.theme.Muted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * MCP（Model Context Protocol）服务控制台：
 * 运行遥测、安全访问控制、多格式连接示例、实时调用与任务流、可检索的工具目录。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun McpScreen(
    vm: McViewModel,
    @Suppress("UNUSED_PARAMETER") onBack: () -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val config by vm.config.collectAsState()
    val lanIp by vm.lanIp.collectAsState()
    val mcpManager = (context.applicationContext as McApplication).mcpServerManager
    val mcpRunning by mcpManager.isRunning.collectAsState()
    val mcpError by mcpManager.lastError.collectAsState()
    val requestCount by mcpManager.requestCount.collectAsState()
    val recentCalls by mcpManager.recentCalls.collectAsState()

    var jobsSnapshot by remember { mutableStateOf(mcpManager.jobsSnapshot()) }
    LaunchedEffect(mcpRunning, requestCount) {
        jobsSnapshot = mcpManager.jobsSnapshot()
        while (mcpRunning) {
            delay(1_500)
            jobsSnapshot = mcpManager.jobsSnapshot()
        }
    }

    LaunchedEffect(Unit) { vm.refreshLanIp() }

    val allTools = remember { McpToolCatalog.definitions() }
    val categoryCounts = remember(allTools) {
        allTools.groupingBy { it.category }.eachCount()
    }
    val configuration = LocalConfiguration.current
    val useChineseLabels = remember(configuration) {
        val lang = configuration.locales[0]?.language ?: Locale.getDefault().language
        lang.startsWith("zh", ignoreCase = true)
    }

    var portText by remember(config.mcpPort) { mutableStateOf(config.mcpPort.toString()) }
    val portValue = portText.toIntOrNull()
    val portValid = portValue != null && portValue in 1024..65535
    val portDirty = portValid && portValue != config.mcpPort

    var revealToken by remember { mutableStateOf(false) }
    var showRegenDialog by remember { mutableStateOf(false) }
    var snippetTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<McpToolCategory?>(null) }
    var expandedToolName by remember { mutableStateOf<String?>(null) }

    val statusColor: Color
    val statusText: String
    when {
        mcpError != null -> {
            statusColor = Coral
            statusText = stringResource(R.string.mcp_status_error, mcpError ?: "")
        }
        mcpRunning -> {
            statusColor = Mint
            statusText = stringResource(R.string.mcp_status_running)
        }
        else -> {
            statusColor = Muted
            statusText = stringResource(R.string.mcp_status_stopped)
        }
    }

    val host = if (config.mcpAllowLan) lanIp else "127.0.0.1"
    val endpoint = "http://$host:${config.mcpPort}/mcp"

    val clientConfigSnippet = remember(endpoint, config.mcpToken) {
        val tok = config.mcpToken.ifEmpty { "<your-token>" }
        """
        {
          "mcpServers": {
            "minexa": {
              "type": "http",
              "url": "$endpoint",
              "headers": {
                "Authorization": "Bearer $tok"
              }
            }
          }
        }
        """.trimIndent()
    }

    val curlSnippet = remember(endpoint, config.mcpToken) {
        val tok = config.mcpToken.ifEmpty { "<your-token>" }
        """
        curl -X POST "$endpoint" \
          -H "Authorization: Bearer $tok" \
          -H "Content-Type: application/json" \
          -H "Accept: application/json, text/event-stream" \
          -d '{"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}'
        """.trimIndent()
    }

    val skillDoc = remember(endpoint, config.mcpToken) {
        McpSkillDoc.build(endpoint, config.mcpToken)
    }

    fun copyText(label: String, value: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(context, R.string.mcp_copied, Toast.LENGTH_SHORT).show()
    }

    fun applyPortChange() {
        val next = portValue ?: return
        if (!portValid || next == config.mcpPort) return
        vm.updateConfig { it.copy(mcpPort = next) }
        focusManager.clearFocus()
        scope.launch {
            snackbarHostState.showSnackbar(context.getString(R.string.mcp_port_updated))
        }
    }

    val skillExportLauncher = rememberSafeLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { uri: Uri? ->
        if (uri == null) return@rememberSafeLauncherForActivityResult
        scope.launch {
            val failure = withContext(Dispatchers.IO) {
                runCatching {
                    val out = context.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException(context.getString(R.string.mcp_skill_open_failed))
                    out.use { it.write(skillDoc.toByteArray(Charsets.UTF_8)) }
                }.exceptionOrNull()
            }
            val msg = if (failure == null) {
                context.getString(R.string.mcp_skill_exported)
            } else {
                context.getString(R.string.mcp_skill_export_failed, failure.message ?: "")
            }
            snackbarHostState.showSnackbar(msg)
        }
    }

    val filteredTools = remember(allTools, searchQuery, selectedCategory) {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        allTools.filter { tool ->
            val catOk = selectedCategory == null || tool.category == selectedCategory
            val qOk = q.isEmpty() ||
                tool.name.lowercase(Locale.ROOT).contains(q) ||
                tool.description.lowercase(Locale.ROOT).contains(q) ||
                tool.parameterSpecs().any { (param, _) -> param.lowercase(Locale.ROOT).contains(q) }
            catOk && qOk
        }
    }

    val activeJobsCount = remember(jobsSnapshot) {
        jobsSnapshot.count { it.state == McpJobRegistry.State.Running.label }
    }

    if (showRegenDialog) {
        AppDialog(
            onDismissRequest = { showRegenDialog = false },
            title = { Text(stringResource(R.string.mcp_regen_confirm_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.mcp_regen_confirm_body), fontSize = 13.sp, color = Muted) },
            confirmButton = {
                Button(
                    onClick = {
                        showRegenDialog = false
                        vm.updateConfig { it.copy(mcpToken = McpServerManager.generateToken()) }
                        scope.launch {
                            snackbarHostState.showSnackbar(context.getString(R.string.mcp_token_regenerated))
                        }
                    },
                    colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Coral)
                ) { Text(stringResource(R.string.mcp_token_regenerate)) }
            },
            dismissButton = {
                TextButton(onClick = { showRegenDialog = false }) {
                    Text(stringResource(R.string.mcp_cancel))
                }
            }
        )
    }

    Scaffold(
        containerColor = pageSurface(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0.dp)
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            SubPageTopHeader(
                title = stringResource(R.string.mcp_title),
                subtitle = stringResource(R.string.mcp_subtitle, allTools.size),
                trailing = {
                    StatusDotPill(
                        text = statusText,
                        color = statusColor,
                        pulsing = mcpRunning
                    )
                }
            )

            Spacer(Modifier.height(4.dp))

            // ── 1. 总览与服务开关卡片 ────────────────────────────────────
            TonalSurfaceCard(animateSize = true) {
                CardHeaderRow(
                    icon = Icons.Outlined.Dns,
                    iconBg = if (mcpRunning) MintSoft else IndigoSoft,
                    iconTint = if (mcpRunning) Mint else Indigo,
                    title = stringResource(R.string.mcp_enable),
                    trailing = {
                        McSwitch(
                            checked = config.mcpEnabled,
                            onCheckedChange = { enabled ->
                                if (enabled && config.mcpToken.isEmpty()) {
                                    vm.updateConfig {
                                        it.copy(mcpEnabled = true, mcpToken = McpServerManager.generateToken())
                                    }
                                } else {
                                    vm.updateConfig { it.copy(mcpEnabled = enabled) }
                                }
                            }
                        )
                    }
                )

                Text(
                    text = stringResource(R.string.mcp_intro),
                    fontSize = 11.5.sp,
                    color = Muted,
                    lineHeight = 16.sp
                )

                Spacer(Modifier.height(10.dp))

                // 指标胶囊条
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    McpMetricTile(
                        label = stringResource(R.string.mcp_metric_tools),
                        value = allTools.size.toString(),
                        accent = Indigo,
                        modifier = Modifier.weight(1f)
                    )
                    McpMetricTile(
                        label = stringResource(R.string.mcp_metric_requests),
                        value = requestCount.toString(),
                        accent = if (mcpRunning) Mint else Muted,
                        modifier = Modifier.weight(1f)
                    )
                    McpMetricTile(
                        label = stringResource(R.string.mcp_metric_jobs),
                        value = if (activeJobsCount > 0) "$activeJobsCount/${jobsSnapshot.size}" else jobsSnapshot.size.toString(),
                        accent = if (activeJobsCount > 0) Indigo else Muted,
                        modifier = Modifier.weight(1f)
                    )
                }

                Spacer(Modifier.height(10.dp))

                // 端点快速复制条
                Surface(
                    shape = McShape.Row,
                    color = FieldGray,
                    border = BorderStroke(1.dp, Line.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.mcp_endpoint),
                                fontSize = 10.sp,
                                color = Muted
                            )
                            SelectionContainer {
                                Text(
                                    text = endpoint,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        IconButton(
                            onClick = { copyText("MCP Endpoint", endpoint) },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                Icons.Outlined.ContentCopy,
                                contentDescription = stringResource(R.string.mcp_copy),
                                tint = Indigo,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // SKILL.md 快捷操作
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { skillExportLauncher.launch(McpSkillDoc.FILE_NAME) },
                        shape = McShape.Control,
                        modifier = Modifier
                            .weight(1f)
                            .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.Control),
                        colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo)
                    ) {
                        Icon(Icons.Outlined.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.mcp_skill_export),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = { copyText("SKILL.md", skillDoc) },
                        shape = McShape.Control
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = stringResource(R.string.mcp_skill_copy),
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // ── 2. 访问与安全控制卡片 ────────────────────────────────────
            TonalSurfaceCard(animateSize = true) {
                CardHeaderRow(
                    icon = Icons.Outlined.Security,
                    iconBg = IndigoSoft,
                    iconTint = Indigo,
                    title = stringResource(R.string.mcp_access_title)
                )

                // 局域网访问开关
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconBadge(
                        icon = Icons.Outlined.Lan,
                        containerColor = if (config.mcpAllowLan) CoralSoft else FieldGray,
                        contentColor = if (config.mcpAllowLan) Coral else Muted,
                        size = 28.dp,
                        iconSize = 15.dp,
                        cornerRadius = 8.dp
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.mcpx_lan_allow),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (config.mcpAllowLan) {
                                stringResource(R.string.mcpx_lan_on_hint)
                            } else {
                                stringResource(R.string.mcpx_lan_off_hint)
                            },
                            fontSize = 11.sp,
                            color = Muted
                        )
                    }
                    McSwitch(
                        checked = config.mcpAllowLan,
                        onCheckedChange = { allow -> vm.updateConfig { it.copy(mcpAllowLan = allow) } }
                    )
                }

                AnimatedCardVisibility(visible = config.mcpAllowLan) {
                    Column {
                        Spacer(Modifier.height(8.dp))
                        WarnNote(stringResource(R.string.mcpx_lan_on_hint))
                    }
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = Line.copy(alpha = 0.45f)
                )

                // 监听端口
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = portText,
                        onValueChange = { raw -> portText = raw.filter { it.isDigit() }.take(5) },
                        label = { Text(stringResource(R.string.mcp_port)) },
                        singleLine = true,
                        isError = !portValid,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { applyPortChange() }),
                        supportingText = if (!portValid) {
                            { Text(stringResource(R.string.mcp_port_invalid), color = Coral) }
                        } else null,
                        modifier = Modifier.weight(1f)
                    )
                    if (portDirty) {
                        Button(
                            onClick = { applyPortChange() },
                            shape = McShape.Control,
                            colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo)
                        ) {
                            Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.mcp_apply), fontSize = 12.sp)
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.mcp_port_hint),
                    fontSize = 11.sp,
                    color = Muted,
                    modifier = Modifier.padding(top = 4.dp)
                )

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = Line.copy(alpha = 0.45f)
                )

                // Bearer 令牌
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Outlined.Key,
                        contentDescription = null,
                        tint = Indigo,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.mcp_token),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { revealToken = !revealToken },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = if (revealToken) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            contentDescription = null,
                            tint = Muted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                val displayedToken = remember(config.mcpToken, revealToken) {
                    val t = config.mcpToken
                    when {
                        t.isEmpty() -> "—"
                        revealToken -> t
                        t.length > 8 -> "••••••••••••${t.takeLast(6)}"
                        else -> "••••••••"
                    }
                }
                MonospaceCodeWell {
                    SelectionContainer {
                        Text(
                            text = displayedToken,
                            color = DarkTerminalPalette.ink,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { copyText("MCP Token", config.mcpToken) },
                        enabled = config.mcpToken.isNotEmpty(),
                        shape = McShape.Control,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(stringResource(R.string.mcp_copy), fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { showRegenDialog = true },
                        shape = McShape.Control,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(stringResource(R.string.mcp_token_regenerate), fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.mcp_token_desc), fontSize = 11.sp, color = Muted)
            }

            // ── 3. 客户端接入片段卡片 ────────────────────────────────────
            TonalSurfaceCard(animateSize = true) {
                CardHeaderRow(
                    icon = Icons.Outlined.Code,
                    iconBg = IndigoSoft,
                    iconTint = Indigo,
                    title = stringResource(R.string.mcp_client_config)
                )
                Text(
                    text = if (config.mcpAllowLan) {
                        stringResource(R.string.mcp_client_config_desc)
                    } else {
                        stringResource(R.string.mcpx_snippet_hint)
                    },
                    fontSize = 11.sp,
                    color = Muted
                )
                Spacer(Modifier.height(10.dp))

                SegmentedTabs(
                    options = listOf(
                        stringResource(R.string.mcp_tab_json),
                        stringResource(R.string.mcp_tab_curl),
                        stringResource(R.string.mcp_tab_skill)
                    ),
                    selectedIndex = snippetTab,
                    onSelect = { snippetTab = it }
                )

                Spacer(Modifier.height(10.dp))

                val shownSnippet = when (snippetTab) {
                    0 -> clientConfigSnippet
                    1 -> curlSnippet
                    else -> skillDoc.lines().take(48).joinToString("\n") +
                        if (skillDoc.lineSequence().count() > 48) "\n... (use Export / Copy for full ${skillDoc.length} chars)" else ""
                }
                MonospaceCodeWell {
                    SelectionContainer {
                        Text(
                            text = shownSnippet,
                            color = DarkTerminalPalette.ink,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            lineHeight = 14.5.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .verticalScroll(rememberScrollState())
                                .horizontalScroll(rememberScrollState())
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val payload = when (snippetTab) {
                                0 -> clientConfigSnippet
                                1 -> curlSnippet
                                else -> skillDoc
                            }
                            copyText("MCP Snippet", payload)
                        },
                        shape = McShape.Control,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(stringResource(R.string.mcp_copy), fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { skillExportLauncher.launch(McpSkillDoc.FILE_NAME) },
                        shape = McShape.Control,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.FileDownload, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(stringResource(R.string.mcp_skill_export), fontSize = 12.sp)
                    }
                }
            }

            // ── 4. 实时活动与后台任务流 ───────────────────────────────────
            TonalSurfaceCard(animateSize = true) {
                CardHeaderRow(
                    icon = Icons.Outlined.History,
                    iconBg = if (activeJobsCount > 0) MintSoft else IndigoSoft,
                    iconTint = if (activeJobsCount > 0) Mint else Indigo,
                    title = stringResource(R.string.mcp_activity_title),
                    trailing = {
                        if (recentCalls.isNotEmpty()) {
                            TextButton(
                                onClick = { mcpManager.clearCallLogs() },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.DeleteOutline,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(3.dp))
                                Text(stringResource(R.string.mcp_activity_clear), fontSize = 11.5.sp)
                            }
                        }
                    }
                )

                if (jobsSnapshot.isEmpty() && recentCalls.isEmpty()) {
                    HintNote(text = stringResource(R.string.mcp_activity_empty))
                } else {
                    if (jobsSnapshot.isNotEmpty()) {
                        jobsSnapshot.take(5).forEach { job ->
                            JobActivityRow(job)
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                    if (recentCalls.isNotEmpty()) {
                        if (jobsSnapshot.isNotEmpty()) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 6.dp),
                                color = Line.copy(alpha = 0.4f)
                            )
                        }
                        recentCalls.take(8).forEach { entry ->
                            CallActivityRow(entry)
                            Spacer(Modifier.height(6.dp))
                        }
                    }
                }
            }

            // ── 5. 可检索与按类筛选的工具目录 ──────────────────────────────
            TonalSurfaceCard {
                CardHeaderRow(
                    icon = Icons.Outlined.Build,
                    iconBg = IndigoSoft,
                    iconTint = Indigo,
                    title = stringResource(R.string.mcp_tools),
                    trailing = {
                        StatusDotPill(
                            text = "${filteredTools.size}/${allTools.size}",
                            color = Indigo,
                            showDot = false
                        )
                    }
                )

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text(stringResource(R.string.mcp_tools_search_hint), fontSize = 12.5.sp) },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                        }
                    },
                    singleLine = true,
                    shape = McShape.Row,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(Modifier.height(8.dp))

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    item {
                        FilterChip(
                            selected = selectedCategory == null,
                            onClick = { selectedCategory = null },
                            label = {
                                Text(
                                    "${stringResource(R.string.mcp_tools_all)} (${allTools.size})",
                                    fontSize = 11.5.sp
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = IndigoSoft,
                                selectedLabelColor = Indigo
                            )
                        )
                    }
                    items(McpToolCategory.entries) { category ->
                        val count = categoryCounts[category] ?: 0
                        if (count > 0) {
                            val label = if (useChineseLabels) category.labelZh else category.labelEn
                            FilterChip(
                                selected = selectedCategory == category,
                                onClick = {
                                    selectedCategory = if (selectedCategory == category) null else category
                                },
                                label = { Text("$label ($count)", fontSize = 11.5.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = IndigoSoft,
                                    selectedLabelColor = Indigo
                                )
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                if (filteredTools.isEmpty()) {
                    HintNote(text = stringResource(R.string.mcp_tools_empty))
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        filteredTools.forEach { tool ->
                            key(tool.name) {
                                ToolCatalogItemRow(
                                    tool = tool,
                                    expanded = expandedToolName == tool.name,
                                    categoryLabel = if (useChineseLabels) tool.category.labelZh else tool.category.labelEn,
                                    requiredBadge = stringResource(R.string.mcp_param_required),
                                    onToggle = {
                                        expandedToolName = if (expandedToolName == tool.name) null else tool.name
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // ── 安全底栏 ─────────────────────────────────────────────────
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = McSpacing.Page, vertical = McSpacing.CardGap)
                    .navigationBarsPadding()
            ) {
                HintNote(text = stringResource(R.string.mcp_security_note))
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun McpMetricTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = McShape.Row,
        color = FieldGray,
        border = BorderStroke(1.dp, Line.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                text = value,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = accent,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = label,
                fontSize = 10.5.sp,
                color = Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun JobActivityRow(job: McpJobSnapshot) {
    val color = when (job.state) {
        McpJobRegistry.State.Running.label -> Indigo
        McpJobRegistry.State.Succeeded.label -> Mint
        else -> Coral
    }
    Surface(
        shape = McShape.Row,
        color = FieldGray,
        border = BorderStroke(1.dp, color.copy(alpha = 0.25f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "${job.id} · ${job.action}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (job.summary.isNotEmpty()) {
                    Text(
                        text = job.summary,
                        fontSize = 10.5.sp,
                        color = Muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = "${job.elapsedMs / 1000}s",
                fontFamily = FontFamily.Monospace,
                fontSize = 10.5.sp,
                color = color
            )
        }
    }
}

@Composable
private fun CallActivityRow(entry: McpCallLog) {
    val timeText = remember(entry.timestampMs) {
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(entry.timestampMs))
    }
    val statusColor = if (entry.ok) Mint else Coral
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(McShape.Row)
            .background(FieldGray.copy(alpha = 0.7f))
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(statusColor)
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = entry.toolName,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "${entry.durationMs}ms",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    color = Muted
                )
            }
            if (entry.summary.isNotEmpty()) {
                Text(
                    text = entry.summary,
                    fontSize = 10.5.sp,
                    color = if (entry.ok) Muted else Coral,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        Text(
            text = timeText,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            color = Muted
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ToolCatalogItemRow(
    tool: McpToolDef,
    expanded: Boolean,
    categoryLabel: String,
    requiredBadge: String,
    onToggle: () -> Unit
) {
    val params = remember(tool) { tool.parameterSpecs() }
    Surface(
        shape = McShape.Row,
        color = FieldGray.copy(alpha = if (expanded) 0.95f else 0.55f),
        border = BorderStroke(
            width = 1.dp,
            color = if (expanded) Indigo.copy(alpha = 0.38f) else Line.copy(alpha = 0.35f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize()
            .clickable(onClick = onToggle)
    ) {
        Column(modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = tool.name,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Indigo,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(6.dp))
                Surface(
                    shape = McShape.Chip,
                    color = IndigoSoft.copy(alpha = 0.65f)
                ) {
                    Text(
                        text = categoryLabel,
                        fontSize = 10.sp,
                        color = Indigo,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = Muted,
                    modifier = Modifier.size(16.dp)
                )
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = tool.description,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 15.sp
            )
            if (expanded && params.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    params.forEach { (paramName, required) ->
                        Surface(
                            shape = McShape.Chip,
                            color = if (required) IndigoSoft else MaterialTheme.colorScheme.surface,
                            border = BorderStroke(
                                1.dp,
                                if (required) Indigo.copy(alpha = 0.4f) else Line.copy(alpha = 0.6f)
                            )
                        ) {
                            Text(
                                text = if (required) "$paramName · $requiredBadge" else paramName,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = if (required) Indigo else Muted,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
