package com.mineserve.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.data.FrpLocalTarget
import com.mineserve.mobile.data.FrpProfile
import com.mineserve.mobile.data.FrpProfileKind
import com.mineserve.mobile.data.TunnelState
import com.mineserve.mobile.data.TunnelStatus
import com.mineserve.mobile.data.WebAdminStunProfile
import com.mineserve.mobile.data.WebAdminStunProfiles
import com.mineserve.mobile.server.tunnel.StunDiagnostics
import com.mineserve.mobile.server.tunnel.StunNatType
import com.mineserve.mobile.ui.CardHeaderRow
import com.mineserve.mobile.ui.HintNote
import com.mineserve.mobile.ui.McSwitch
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.StatusDotPill
import com.mineserve.mobile.ui.SubPageTopHeader
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.WarnNote
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.pageSurface
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
import com.mineserve.mobile.ui.theme.FieldBg
import com.mineserve.mobile.ui.theme.FieldGray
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
import com.mineserve.mobile.webadmin.WebAdminCommandPolicy
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class WebAdminTunnelTab {
    Frp,
    Stun
}

/**
 * Web 管理面板配置页：
 * - 默认关闭，支持端口自定义、allowLan 局域网访问与免 PIN 只读状态查看模式；
 * - PIN 加密存放在 AndroidKeyStore，支持查看/复制/随机重置/自定义并立即踢出旧会话；
 * - 内置完全独立于网络页的多隧道配置、启动与管理卡片（仅支持 FRP 与 STUN 直连）；
 * - 展示访问地址（公网隧道 + 局域网）、扫码访问、活跃会话与白名单指令范围。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WebAdminScreen(
    vm: McViewModel,
    @Suppress("UNUSED_PARAMETER") onBack: () -> Unit,
    onOpenFrpEditor: (String?) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val haptic = rememberTickHaptic()

    val config by vm.config.collectAsState()
    val lanIp by vm.lanIp.collectAsState()
    val app = context.applicationContext as McApplication
    val manager = app.webAdminServerManager
    val isRunning by manager.isRunning.collectAsState()
    val lastError by manager.lastError.collectAsState()
    val activeSessions by manager.activeSessions.collectAsState()
    val webAdminFrpStates by vm.webAdminFrpStates.collectAsState()
    val webAdminStunStates by vm.webAdminStunStates.collectAsState()
    val webAdminStunDiags by vm.webAdminStunDiagnostics.collectAsState()

    LaunchedEffect(Unit) { vm.refreshLanIp() }
    LaunchedEffect(Unit) { vm.errorFlow.collectLatest { snackbarHostState.showSnackbar(it) } }
    LaunchedEffect(Unit) { vm.messageFlow.collectLatest { snackbarHostState.showSnackbar(it) } }

    var pinText by remember(config.webAdminEnabled, config.webAdminPinRevision) {
        mutableStateOf(manager.currentPin(createIfMissing = config.webAdminEnabled))
    }
    var revealPin by remember { mutableStateOf(false) }
    var showCustomPinDialog by remember { mutableStateOf(false) }
    var customPinDraft by remember { mutableStateOf("") }

    var selectedTunnelTab by rememberSaveable { mutableStateOf(WebAdminTunnelTab.Frp) }
    var editingStunProfile by remember { mutableStateOf<WebAdminStunProfile?>(null) }
    var showCreateStunDialog by remember { mutableStateOf(false) }
    var pendingDeleteFrp by remember { mutableStateOf<FrpProfile?>(null) }
    var pendingDeleteStun by remember { mutableStateOf<WebAdminStunProfile?>(null) }
    var qrPreviewUrl by remember { mutableStateOf<String?>(null) }

    var portText by remember(config.webAdminPort) { mutableStateOf(config.webAdminPort.toString()) }
    val portVal = portText.toIntOrNull()
    val portValid = portVal != null && portVal in 1024..65535
    val portDirty = portValid && portVal != config.webAdminPort

    val accessHost = if (config.webAdminAllowLan && lanIp.isNotBlank() && lanIp != "--") lanIp else "127.0.0.1"
    val accessUrl = "http://$accessHost:${config.webAdminPort}"

    val activeTunnelAddresses = remember(config, webAdminFrpStates, webAdminStunStates, webAdminStunDiags) {
        app.webAdminTunnelManager.activePublicAddresses(config)
    }

    val lanQrBitmap = remember(accessUrl, isRunning, config.webAdminAllowLan) {
        if (isRunning && config.webAdminAllowLan) generateQrBitmap(accessUrl, 360) else null
    }

    fun copyText(label: String, value: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, value))
        scope.launch { snackbarHostState.showSnackbar("已复制 $label") }
    }

    val frpTabStatus = remember(config.webAdminFrpProfiles, webAdminFrpStates) {
        aggregateTabStatus(config.webAdminFrpProfiles.mapNotNull { webAdminFrpStates[it.id]?.status })
    }
    val stunTabStatus = remember(config.webAdminStunProfiles, webAdminStunStates) {
        aggregateTabStatus(config.webAdminStunProfiles.mapNotNull { webAdminStunStates[it.id]?.status })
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
                .navigationBarsPadding()
        ) {
            SubPageTopHeader(
                title = "Web 管理面板",
                subtitle = if (isRunning) "监听中 · $accessUrl" else "默认关闭 · PIN + Cookie 安全登录",
                trailing = {
                    StatusDotPill(
                        text = when {
                            lastError != null -> "绑定异常"
                            isRunning -> "运行中"
                            else -> "已关闭"
                        },
                        color = when {
                            lastError != null -> Coral
                            isRunning -> Mint
                            else -> Muted
                        },
                        pulsing = isRunning
                    )
                }
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                // ── 1. 服务状态与访问策略 ──
                TonalSurfaceCard {
                    CardHeaderRow(
                        icon = Icons.Outlined.Public,
                        iconBg = if (isRunning) MintSoft else IndigoSoft,
                        iconTint = if (isRunning) Mint else Indigo,
                        title = "服务状态与访问范围"
                    )
                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("启用 Web 管理面板", fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "支持状态查看、核心与已安装依赖切换、开关服、白名单指令与脱敏日志",
                                fontSize = 11.sp,
                                color = Muted
                            )
                        }
                        McSwitch(
                            checked = config.webAdminEnabled,
                            onCheckedChange = { vm.setWebAdminEnabled(it) }
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = Line.copy(alpha = 0.6f))
                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("免 PIN 状态查看模式（仅只读）", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "开启后，未输入 PIN 仅允许查看运行状态、在线玩家、TPS 与内存，不暴露已安装核心/依赖清单，严禁管理操作与看日志",
                                fontSize = 11.sp,
                                color = Muted,
                                lineHeight = 15.5.sp
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        McSwitch(
                            checked = config.webAdminGuestStatusEnabled,
                            onCheckedChange = { vm.setWebAdminGuestStatusEnabled(it) }
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider(color = Line.copy(alpha = 0.6f))
                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("允许局域网 / Tailscale 访问", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "关闭时仅绑 127.0.0.1（可安全配合下方 FRP / STUN 独立隧道）；开启后仅放行回环、私网、链路本地与 Tailscale 100.64/10",
                                fontSize = 11.sp,
                                color = Muted,
                                lineHeight = 15.5.sp
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        McSwitch(
                            checked = config.webAdminAllowLan,
                            onCheckedChange = { vm.setWebAdminAllowLan(it) }
                        )
                    }

                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = portText,
                            onValueChange = { if (it.length <= 5) portText = it.filter(Char::isDigit) },
                            label = { Text("面板监听端口 (1024-65535)", fontSize = 12.sp) },
                            singleLine = true,
                            isError = portText.isNotEmpty() && !portValid,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = McShape.ControlCompact,
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = { portVal?.let { vm.setWebAdminPort(it) } },
                            enabled = portDirty,
                            colors = ButtonDefaults.buttonColors(containerColor = Indigo),
                            shape = McShape.ControlCompact
                        ) {
                            Text("应用", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    if (lastError != null) {
                        Spacer(Modifier.height(8.dp))
                        WarnNote("启动失败：$lastError")
                    }
                }

                // ── 2. PIN 认证与访问地址聚合 ──
                TonalSurfaceCard {
                    CardHeaderRow(
                        icon = Icons.Outlined.Key,
                        iconBg = IndigoSoft,
                        iconTint = Indigo,
                        title = "PIN 登录与访问地址"
                    )
                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(McShape.Row)
                            .background(FieldGray.copy(alpha = 0.6f))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("管理 PIN（存于 AndroidKeyStore 硬件加密）", fontSize = 10.5.sp, color = Muted)
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = when {
                                    pinText.isEmpty() -> "开启面板后自动生成"
                                    revealPin -> pinText
                                    else -> "•".repeat(pinText.length.coerceAtLeast(6))
                                },
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                color = Indigo
                            )
                        }
                        IconButton(onClick = { revealPin = !revealPin }, enabled = pinText.isNotEmpty()) {
                            Icon(
                                if (revealPin) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = null,
                                tint = Indigo
                            )
                        }
                        IconButton(
                            onClick = { copyText("Web 面板 PIN", pinText) },
                            enabled = pinText.isNotEmpty()
                        ) {
                            Icon(Icons.Outlined.ContentCopy, contentDescription = null, tint = Indigo)
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                manager.updatePin(null).fold(
                                    onSuccess = {
                                        pinText = it
                                        scope.launch { snackbarHostState.showSnackbar("已生成新 PIN，旧会话已全部失效") }
                                    },
                                    onFailure = { e ->
                                        scope.launch { snackbarHostState.showSnackbar("重置失败：${e.message}") }
                                    }
                                )
                            },
                            shape = McShape.ControlCompact,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("随机重置 PIN", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = {
                                customPinDraft = ""
                                showCustomPinDialog = true
                            },
                            shape = McShape.ControlCompact,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("自定义 PIN", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    if (isRunning || activeTunnelAddresses.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        HorizontalDivider(color = Line.copy(alpha = 0.6f))
                        Spacer(Modifier.height(10.dp))
                    }

                    if (activeTunnelAddresses.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            activeTunnelAddresses.forEach { item ->
                                val url = if (item.address.startsWith("http://") || item.address.startsWith("https://")) {
                                    item.address
                                } else {
                                    "http://${item.address}"
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(McShape.Row)
                                        .background(MintSoft)
                                        .border(1.dp, Mint.copy(alpha = 0.38f), McShape.Row)
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            "${item.kind} · ${item.profileName}",
                                            color = Mint,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            url,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = { qrPreviewUrl = url },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(Icons.Outlined.QrCode2, contentDescription = "二维码", tint = Indigo, modifier = Modifier.size(18.dp))
                                    }
                                    IconButton(
                                        onClick = { copyText("${item.profileName} 访问地址", url) },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(Icons.Outlined.ContentCopy, contentDescription = "复制", tint = Indigo, modifier = Modifier.size(17.dp))
                                    }
                                }
                            }
                        }
                        if (isRunning) Spacer(Modifier.height(8.dp))
                    }

                    if (isRunning) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(McShape.Row)
                                .background(FieldBg)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    if (config.webAdminAllowLan) "局域网访问地址" else "本机回环地址",
                                    fontSize = 10.5.sp,
                                    color = Muted
                                )
                                Text(
                                    accessUrl,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            OutlinedButton(
                                onClick = { copyText("面板地址", accessUrl) },
                                shape = McShape.ControlCompact,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("复制", fontSize = 11.5.sp)
                            }
                        }

                        if (lanQrBitmap != null) {
                            Spacer(Modifier.height(10.dp))
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = Color.White,
                                    border = BorderStroke(1.dp, Line)
                                ) {
                                    Image(
                                        bitmap = lanQrBitmap.asImageBitmap(),
                                        contentDescription = "局域网扫码访问 Web 面板",
                                        modifier = Modifier
                                            .padding(10.dp)
                                            .size(148.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // ── 3. 面板独立远程隧道（仅 FRP 与 STUN 直连，视觉对齐网络页启动卡片）──
                WebAdminTunnelSectionHeader(panelPort = config.webAdminPort)
                WebAdminTunnelSegmentedBar(
                    selected = selectedTunnelTab,
                    onSelect = { selectedTunnelTab = it },
                    frpStatus = frpTabStatus,
                    stunStatus = stunTabStatus
                )

                AnimatedContent(
                    targetState = selectedTunnelTab,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "webadmin-tunnel-panel"
                ) { tab ->
                    when (tab) {
                        WebAdminTunnelTab.Frp -> WebAdminFrpLaunchCard(
                            profiles = config.webAdminFrpProfiles,
                            states = webAdminFrpStates,
                            panelPort = config.webAdminPort,
                            panelRunning = isRunning,
                            onAdd = { haptic(); onOpenFrpEditor(null) },
                            onEdit = { id -> haptic(); onOpenFrpEditor(id) },
                            onStart = { id -> haptic(); vm.startWebAdminFrpProfile(id) },
                            onStop = { id -> haptic(); vm.stopWebAdminFrpProfile(id) },
                            onStopAll = { haptic(); vm.stopAllWebAdminFrp() },
                            onDelete = { profile -> pendingDeleteFrp = profile },
                            onCopy = { url -> copyText("面板 FRP 地址", url) },
                            onQr = { url -> qrPreviewUrl = url }
                        )

                        WebAdminTunnelTab.Stun -> WebAdminStunLaunchCard(
                            profiles = config.webAdminStunProfiles,
                            states = webAdminStunStates,
                            diagnostics = webAdminStunDiags,
                            panelPort = config.webAdminPort,
                            panelRunning = isRunning,
                            onAdd = { haptic(); showCreateStunDialog = true },
                            onEdit = { profile -> haptic(); editingStunProfile = profile },
                            onStart = { id -> haptic(); vm.startWebAdminStunProfile(id) },
                            onStop = { id -> haptic(); vm.stopWebAdminStunProfile(id) },
                            onStopAll = { haptic(); vm.stopAllWebAdminStun() },
                            onDelete = { profile -> pendingDeleteStun = profile },
                            onCopy = { url -> copyText("面板 STUN 地址", url) },
                            onQr = { url -> qrPreviewUrl = url }
                        )
                    }
                }

                // ── 4. 活跃会话与安全控制 ──
                TonalSurfaceCard {
                    CardHeaderRow(
                        icon = Icons.Outlined.Security,
                        iconBg = IndigoSoft,
                        iconTint = Indigo,
                        title = "活跃会话与安全控制",
                        trailing = {
                            StatusDotPill(
                                text = "${activeSessions.size} 个在线",
                                color = if (activeSessions.isNotEmpty()) Mint else Muted,
                                showDot = false
                            )
                        }
                    )
                    Spacer(Modifier.height(8.dp))
                    if (activeSessions.isEmpty()) {
                        Text("当前没有已登录的管理员会话。", fontSize = 12.sp, color = Muted)
                    } else {
                        val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()) }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            activeSessions.forEach { s ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(McShape.Row)
                                        .background(FieldGray.copy(alpha = 0.5f))
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        if (s.isRemote) Icons.Outlined.Cloud else Icons.Outlined.Lan,
                                        contentDescription = null,
                                        tint = if (s.isRemote) Coral else Mint,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "${s.clientIp} · ${if (s.isRemote) "远程隧道" else "局域网"}",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            "登录于 ${fmt.format(Date(s.createdAtMs))}",
                                            fontSize = 10.5.sp,
                                            color = Muted
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = {
                                manager.revokeAllSessions()
                                scope.launch { snackbarHostState.showSnackbar("已注销全部 Web 面板会话") }
                            },
                            border = BorderStroke(1.dp, Coral.copy(alpha = 0.5f)),
                            shape = McShape.ControlCompact,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.Logout, contentDescription = null, tint = Coral, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("一键踢出所有会话", color = Coral, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    HintNote("所有管理操作（开关服、切换核心/依赖、发白名单指令、看日志）一律强制 PIN + HttpOnly 会话 Cookie，3 次错 PIN 自动锁定，关服/重启/踢封指令强制二次确认，日志绝不输出 Token 与 API Key。")
                }

                // ── 5. 允许的白名单指令说明 ──
                TonalSurfaceCard {
                    CardHeaderRow(
                        icon = Icons.Outlined.Terminal,
                        iconBg = IndigoSoft,
                        iconTint = Indigo,
                        title = "白名单指令范围"
                    )
                    Spacer(Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        WebAdminCommandPolicy.ALL_ALLOWED_DISPLAY.forEach { cmd ->
                            val highRisk = cmd.contains("*")
                            Surface(
                                shape = McShape.Circle,
                                color = if (highRisk) CoralSoft else FieldGray
                            ) {
                                Text(
                                    cmd,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (highRisk) Coral else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "带 * 项为高风险指令（需网页端二次确认）；op / deop / execute / lp 等未列明指令一律 403 拒绝。",
                        fontSize = 10.5.sp,
                        color = Muted
                    )
                }
            }
        }
    }

    // ── 对话框：自定义 PIN ──
    if (showCustomPinDialog) {
        AppDialog(
            onDismissRequest = { showCustomPinDialog = false },
            title = { Text("自定义 Web 面板 PIN", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("设置 6–16 位数字或字母组合，保存后将立即注销所有现有登录会话。", fontSize = 12.sp, color = Muted)
                    OutlinedTextField(
                        value = customPinDraft,
                        onValueChange = { if (it.length <= 16) customPinDraft = it },
                        label = { Text("新 PIN (6-16位)", fontSize = 12.sp) },
                        singleLine = true,
                        shape = McShape.ControlCompact,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        manager.updatePin(customPinDraft).fold(
                            onSuccess = {
                                pinText = it
                                showCustomPinDialog = false
                                scope.launch { snackbarHostState.showSnackbar("PIN 已更新，所有旧会话已失效") }
                            },
                            onFailure = { e ->
                                scope.launch { snackbarHostState.showSnackbar(e.message ?: "PIN 格式无效") }
                            }
                        )
                    },
                    enabled = customPinDraft.trim().length in 6..16,
                    colors = ButtonDefaults.buttonColors(containerColor = Indigo),
                    shape = McShape.ControlCompact
                ) {
                    Text("保存", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomPinDialog = false }) { Text("取消", color = Muted) }
            }
        )
    }

    // ── 对话框：新增 / 编辑面板 STUN 隧道 ──
    if (showCreateStunDialog || editingStunProfile != null) {
        WebAdminStunEditorDialog(
            initial = editingStunProfile,
            existing = config.webAdminStunProfiles,
            panelPort = config.webAdminPort,
            onDismiss = {
                showCreateStunDialog = false
                editingStunProfile = null
            },
            onSave = { saved ->
                vm.saveWebAdminStunProfile(saved)
                showCreateStunDialog = false
                editingStunProfile = null
            }
        )
    }

    // ── 对话框：删除面板 FRP 配置 ──
    pendingDeleteFrp?.let { target ->
        AppDialog(
            onDismissRequest = { pendingDeleteFrp = null },
            title = { Text("删除面板 FRP 配置", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = { Text("确认删除面板 FRP 隧道「${target.name}」？不会影响网络页的游戏服隧道。", fontSize = 12.5.sp, color = Muted) },
            confirmButton = {
                Button(
                    onClick = {
                        vm.deleteWebAdminFrpProfile(target.id)
                        pendingDeleteFrp = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Coral),
                    shape = McShape.ControlCompact
                ) { Text("删除", color = Color.White) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteFrp = null }) { Text("取消", color = Muted) }
            }
        )
    }

    // ── 对话框：删除面板 STUN 配置 ──
    pendingDeleteStun?.let { target ->
        AppDialog(
            onDismissRequest = { pendingDeleteStun = null },
            title = { Text("删除面板 STUN 隧道", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = { Text("确认删除面板 STUN 直连隧道「${target.name}」？", fontSize = 12.5.sp, color = Muted) },
            confirmButton = {
                Button(
                    onClick = {
                        vm.deleteWebAdminStunProfile(target.id)
                        pendingDeleteStun = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Coral),
                    shape = McShape.ControlCompact
                ) { Text("删除", color = Color.White) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteStun = null }) { Text("取消", color = Muted) }
            }
        )
    }

    // ── 对话框：公网隧道二维码 ──
    qrPreviewUrl?.let { url ->
        val bmp = remember(url) { generateQrBitmap(url, 420) }
        AppDialog(
            onDismissRequest = { qrPreviewUrl = null },
            title = { Text("扫码访问远程面板", fontSize = 15.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (bmp != null) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White,
                            border = BorderStroke(1.dp, Line)
                        ) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = url,
                                modifier = Modifier
                                    .padding(12.dp)
                                    .size(184.dp)
                            )
                        }
                    }
                    Text(
                        url,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Muted
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { copyText("远程面板地址", url) }) {
                    Text("复制链接", color = Indigo, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { qrPreviewUrl = null }) { Text("关闭", color = Muted) }
            }
        )
    }
}

// ── 面板独立隧道分段栏（视觉复刻网络页 TunnelMethodSegmentedBar） ────────

@Composable
private fun WebAdminTunnelSectionHeader(panelPort: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = McSpacing.Page + 4.dp, end = McSpacing.Page + 4.dp, top = 8.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = "面板独立隧道",
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )
        Text(
            text = "仅 FRP / STUN · 目标 :$panelPort",
            fontSize = 11.sp,
            color = Muted
        )
    }
}

@Composable
private fun WebAdminTunnelSegmentedBar(
    selected: WebAdminTunnelTab,
    onSelect: (WebAdminTunnelTab) -> Unit,
    frpStatus: TunnelStatus,
    stunStatus: TunnelStatus
) {
    val haptic = rememberTickHaptic()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = McSpacing.Page)
            .padding(top = 2.dp, bottom = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(FieldBg)
            .border(1.dp, Line.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        listOf(
            Triple(WebAdminTunnelTab.Frp, "FRP 隧道", frpStatus),
            Triple(WebAdminTunnelTab.Stun, "STUN 直连", stunStatus)
        ).forEach { (tab, label, status) ->
            val isSelected = tab == selected
            val dotColor = when (status) {
                TunnelStatus.Running -> Mint
                TunnelStatus.Starting -> Coral
                else -> Muted.copy(alpha = 0.35f)
            }
            Surface(
                onClick = {
                    if (!isSelected) {
                        haptic()
                        onSelect(tab)
                    }
                },
                shape = RoundedCornerShape(10.dp),
                color = if (isSelected) MaterialTheme.colorScheme.surface else Color.Transparent,
                border = if (isSelected) BorderStroke(1.dp, Line.copy(alpha = 0.85f)) else null,
                shadowElevation = if (isSelected) 1.dp else 0.dp,
                modifier = Modifier.weight(1f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = label,
                        color = if (isSelected) MaterialTheme.colorScheme.onSurface else Muted,
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

// ── 面板独立 FRP 多隧道启动卡（复刻网络页 FrpPanel + FrpProfileCompactRow） ──

@Composable
private fun WebAdminFrpLaunchCard(
    profiles: List<FrpProfile>,
    states: Map<String, TunnelState>,
    panelPort: Int,
    panelRunning: Boolean,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onStart: (String) -> Unit,
    onStop: (String) -> Unit,
    onStopAll: () -> Unit,
    onDelete: (FrpProfile) -> Unit,
    onCopy: (String) -> Unit,
    onQr: (String) -> Unit
) {
    val activeCount = profiles.count { p ->
        val s = states[p.id]?.status
        s == TunnelStatus.Running || s == TunnelStatus.Starting
    }

    TonalSurfaceCard(animateSize = true) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "FRP 多隧道（Web 面板专用）",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "与网络页列表彻底分离，支持自建 frp / SakuraFrp / ME Frp 并发运行",
                    fontSize = 11.sp,
                    color = Muted,
                    lineHeight = 15.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            Surface(
                onClick = onAdd,
                shape = McShape.ControlCompact,
                color = IndigoSoft,
                modifier = Modifier.pressScale(0.95f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, tint = Indigo, modifier = Modifier.size(14.dp))
                    Text("新增", color = Indigo, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (!panelRunning) {
            Spacer(Modifier.height(McSpacing.Row))
            WarnNote("Web 管理面板当前未开启，建议先在上方开启后再启动面板隧道。")
        }

        Spacer(Modifier.height(McSpacing.Section))

        if (profiles.isEmpty()) {
            HintNote("暂无面板 FRP 隧道配置。点击右上角「新增」创建指向 127.0.0.1:$panelPort 的独立配置。")
            Spacer(Modifier.height(McSpacing.Row))
            OutlinedButton(
                onClick = onAdd,
                shape = McShape.ControlCompact,
                border = BorderStroke(1.dp, Indigo.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
            ) {
                Icon(Icons.Outlined.Edit, contentDescription = null, tint = Indigo, modifier = Modifier.size(McIcon.Inline))
                Spacer(Modifier.width(6.dp))
                Text("新增面板 FRP 配置", color = Indigo, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        } else {
            Column {
                profiles.forEachIndexed { index, profile ->
                    if (index > 0) HorizontalDivider(color = Line.copy(alpha = 0.7f))
                    val st = states[profile.id] ?: TunnelState()
                    WebAdminFrpProfileRow(
                        profile = profile,
                        state = st,
                        panelPort = panelPort,
                        onStart = { onStart(profile.id) },
                        onStop = { onStop(profile.id) },
                        onEdit = { onEdit(profile.id) },
                        onDelete = { onDelete(profile) },
                        onCopy = onCopy,
                        onQr = onQr
                    )
                }
            }

            if (activeCount >= 2) {
                Spacer(Modifier.height(McSpacing.Section))
                Button(
                    onClick = onStopAll,
                    colors = ButtonDefaults.buttonColors(containerColor = CoralSoft, contentColor = Coral),
                    shape = McShape.ControlCompact,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                ) {
                    Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(McIcon.Action))
                    Spacer(Modifier.width(5.dp))
                    Text("停止全部面板 FRP", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun WebAdminFrpProfileRow(
    profile: FrpProfile,
    state: TunnelState,
    panelPort: Int,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onCopy: (String) -> Unit,
    onQr: (String) -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val isRunning = state.status == TunnelStatus.Running
    val isStarting = state.status == TunnelStatus.Starting
    val isActive = isRunning || isStarting

    val customTarget = remember(profile.kind, profile.configText) {
        if (profile.kind == FrpProfileKind.CustomToml) FrpLocalTarget.target(profile.configText) else null
    }
    val onlyPort = customTarget?.takeIf { !it.foreignHost }?.only
    val hasPortMismatch = !isRunning && onlyPort != null && onlyPort != panelPort

    val avatarChar = remember(profile.name, profile.kind) {
        profile.name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "F"
    }
    val publicHttpUrl = remember(state.publicUrl) {
        val raw = state.publicUrl.trim()
        when {
            raw.isBlank() -> ""
            raw.startsWith("http://") || raw.startsWith("https://") -> raw
            else -> "http://$raw"
        }
    }
    val subtitleText = when {
        isRunning && publicHttpUrl.isNotBlank() -> publicHttpUrl
        hasPortMismatch -> "配置本地端口为 $onlyPort，与面板端口 $panelPort 不一致"
        profile.tunnelLabel.isNotBlank() -> "${profile.kind.displayName} · ${profile.tunnelLabel}"
        else -> "${profile.kind.displayName} · 转发至 :$panelPort"
    }
    val (statusLabel, statusColor) = tunnelStatusBadge(state.status)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(McShape.Small)
                    .clickable(onClick = onEdit),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(if (isRunning) MintSoft else IndigoSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = avatarChar,
                        color = if (isRunning) Mint else Indigo,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = profile.name,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        StatusDotPill(text = statusLabel, color = statusColor, pulsing = isRunning)
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitleText,
                        color = when {
                            isRunning && publicHttpUrl.isNotBlank() -> Mint
                            hasPortMismatch -> Coral
                            else -> Muted
                        },
                        fontSize = 11.sp,
                        fontFamily = if (isRunning && publicHttpUrl.isNotBlank()) FontFamily.Monospace else FontFamily.Default,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Surface(
                onClick = { if (isActive) onStop() else onStart() },
                shape = McShape.ControlCompact,
                color = if (isActive) CoralSoft else IndigoSoft,
                modifier = Modifier.pressScale(0.95f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    if (isStarting) {
                        CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.8.dp, color = Coral)
                    } else {
                        Icon(
                            if (isRunning) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                            contentDescription = null,
                            tint = if (isActive) Coral else Indigo,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Text(
                        text = if (isActive) "停止" else "启动",
                        color = if (isActive) Coral else Indigo,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = "更多", tint = Muted, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text("编辑配置") },
                        leadingIcon = { Icon(Icons.Outlined.Edit, null, modifier = Modifier.size(16.dp)) },
                        onClick = { menuExpanded = false; onEdit() }
                    )
                    if (publicHttpUrl.isNotBlank()) {
                        DropdownMenuItem(
                            text = { Text("复制公网地址") },
                            leadingIcon = { Icon(Icons.Outlined.ContentCopy, null, modifier = Modifier.size(16.dp)) },
                            onClick = { menuExpanded = false; onCopy(publicHttpUrl) }
                        )
                        DropdownMenuItem(
                            text = { Text("显示二维码") },
                            leadingIcon = { Icon(Icons.Outlined.QrCode2, null, modifier = Modifier.size(16.dp)) },
                            onClick = { menuExpanded = false; onQr(publicHttpUrl) }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("删除", color = Coral) },
                        leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = Coral, modifier = Modifier.size(16.dp)) },
                        onClick = { menuExpanded = false; onDelete() }
                    )
                }
            }
        }

        if (state.status == TunnelStatus.Failed && state.errorMessage.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            WarnNote(state.errorMessage)
        }
    }
}

// ── 面板独立 STUN 多隧道启动卡（复刻网络页卡片 + 多实例独立启停） ──

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WebAdminStunLaunchCard(
    profiles: List<WebAdminStunProfile>,
    states: Map<String, TunnelState>,
    diagnostics: Map<String, StunDiagnostics>,
    panelPort: Int,
    panelRunning: Boolean,
    onAdd: () -> Unit,
    onEdit: (WebAdminStunProfile) -> Unit,
    onStart: (String) -> Unit,
    onStop: (String) -> Unit,
    onStopAll: () -> Unit,
    onDelete: (WebAdminStunProfile) -> Unit,
    onCopy: (String) -> Unit,
    onQr: (String) -> Unit
) {
    val activeCount = profiles.count { p ->
        val s = states[p.id]?.status
        s == TunnelStatus.Running || s == TunnelStatus.Starting
    }

    TonalSurfaceCard(animateSize = true) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "STUN 直连多隧道（Web 面板专用）",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "无需中转服务器，直连 127.0.0.1:$panelPort（自动关闭 PROXY protocol 保护 HTTP）",
                    fontSize = 11.sp,
                    color = Muted,
                    lineHeight = 15.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            Surface(
                onClick = onAdd,
                shape = McShape.ControlCompact,
                color = IndigoSoft,
                modifier = Modifier.pressScale(0.95f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, tint = Indigo, modifier = Modifier.size(14.dp))
                    Text("新增", color = Indigo, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        if (!panelRunning) {
            Spacer(Modifier.height(McSpacing.Row))
            WarnNote("Web 管理面板当前未开启，建议先在上方开启后再启动面板 STUN 直连。")
        }

        Spacer(Modifier.height(McSpacing.Section))

        if (profiles.isEmpty()) {
            HintNote("暂无面板 STUN 隧道。点击「新增」可创建多条独立 STUN 直连配置，各自独立启停与保活。")
            Spacer(Modifier.height(McSpacing.Row))
            OutlinedButton(
                onClick = onAdd,
                shape = McShape.ControlCompact,
                border = BorderStroke(1.dp, Indigo.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
            ) {
                Icon(Icons.Outlined.Add, contentDescription = null, tint = Indigo, modifier = Modifier.size(McIcon.Inline))
                Spacer(Modifier.width(6.dp))
                Text("新增面板 STUN 隧道", color = Indigo, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        } else {
            Column {
                profiles.forEachIndexed { index, profile ->
                    if (index > 0) HorizontalDivider(color = Line.copy(alpha = 0.7f))
                    val st = states[profile.id] ?: TunnelState()
                    val diag = diagnostics[profile.id]
                    WebAdminStunProfileRow(
                        profile = profile,
                        state = st,
                        diag = diag,
                        panelPort = panelPort,
                        onStart = { onStart(profile.id) },
                        onStop = { onStop(profile.id) },
                        onEdit = { onEdit(profile) },
                        onDelete = { onDelete(profile) },
                        onCopy = onCopy,
                        onQr = onQr
                    )
                }
            }

            if (activeCount >= 2) {
                Spacer(Modifier.height(McSpacing.Section))
                Button(
                    onClick = onStopAll,
                    colors = ButtonDefaults.buttonColors(containerColor = CoralSoft, contentColor = Coral),
                    shape = McShape.ControlCompact,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                ) {
                    Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(McIcon.Action))
                    Spacer(Modifier.width(5.dp))
                    Text("停止全部面板 STUN", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WebAdminStunProfileRow(
    profile: WebAdminStunProfile,
    state: TunnelState,
    diag: StunDiagnostics?,
    panelPort: Int,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onCopy: (String) -> Unit,
    onQr: (String) -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val isRunning = state.status == TunnelStatus.Running
    val isStarting = state.status == TunnelStatus.Starting
    val isActive = isRunning || isStarting

    val rawAddr = diag?.publicAddress?.ifBlank { state.publicUrl } ?: state.publicUrl
    val publicHttpUrl = remember(rawAddr) {
        val clean = rawAddr.trim()
        when {
            clean.isBlank() -> ""
            clean.startsWith("http://") || clean.startsWith("https://") -> clean
            else -> "http://$clean"
        }
    }
    val subtitleText = when {
        isRunning && publicHttpUrl.isNotBlank() -> publicHttpUrl
        profile.stunServers.isNotBlank() -> "自定义 STUN · 保活 ${profile.keepAliveSeconds}s · 目标 :$panelPort"
        else -> "内置 STUN 节点 · 保活 ${profile.keepAliveSeconds}s · 上限 ${profile.maxConnections} 连接"
    }
    val (statusLabel, statusColor) = tunnelStatusBadge(state.status)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(McShape.Small)
                    .clickable(onClick = onEdit),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(if (isRunning) MintSoft else IndigoSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "S",
                        color = if (isRunning) Mint else Indigo,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = profile.name,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        StatusDotPill(text = statusLabel, color = statusColor, pulsing = isRunning)
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitleText,
                        color = if (isRunning && publicHttpUrl.isNotBlank()) Mint else Muted,
                        fontSize = 11.sp,
                        fontFamily = if (isRunning && publicHttpUrl.isNotBlank()) FontFamily.Monospace else FontFamily.Default,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Surface(
                onClick = { if (isActive) onStop() else onStart() },
                shape = McShape.ControlCompact,
                color = if (isActive) CoralSoft else IndigoSoft,
                modifier = Modifier.pressScale(0.95f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    if (isStarting) {
                        CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.8.dp, color = Coral)
                    } else {
                        Icon(
                            if (isRunning) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                            contentDescription = null,
                            tint = if (isActive) Coral else Indigo,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Text(
                        text = if (isActive) "停止" else "启动",
                        color = if (isActive) Coral else Indigo,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Outlined.MoreVert, contentDescription = "更多", tint = Muted, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text("编辑参数") },
                        leadingIcon = { Icon(Icons.Outlined.Edit, null, modifier = Modifier.size(16.dp)) },
                        onClick = { menuExpanded = false; onEdit() }
                    )
                    if (publicHttpUrl.isNotBlank()) {
                        DropdownMenuItem(
                            text = { Text("复制公网地址") },
                            leadingIcon = { Icon(Icons.Outlined.ContentCopy, null, modifier = Modifier.size(16.dp)) },
                            onClick = { menuExpanded = false; onCopy(publicHttpUrl) }
                        )
                        DropdownMenuItem(
                            text = { Text("显示二维码") },
                            leadingIcon = { Icon(Icons.Outlined.QrCode2, null, modifier = Modifier.size(16.dp)) },
                            onClick = { menuExpanded = false; onQr(publicHttpUrl) }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("删除", color = Coral) },
                        leadingIcon = { Icon(Icons.Outlined.Delete, null, tint = Coral, modifier = Modifier.size(16.dp)) },
                        onClick = { menuExpanded = false; onDelete() }
                    )
                }
            }
        }

        if (isRunning && diag != null) {
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                MiniMetricChip("连接 ${state.activeConnections}/${profile.maxConnections}", IndigoSoft, Indigo)
                when (diag.natType) {
                    StunNatType.Cone -> MiniMetricChip("全锥形 NAT", MintSoft, Mint)
                    StunNatType.Symmetric -> MiniMetricChip("对称型 NAT（可能难直连）", CoralSoft, Coral)
                    StunNatType.Unknown -> Unit
                }
                if (diag.upnpMapped) MiniMetricChip("UPnP 已映射", MintSoft, Mint)
                if (diag.reusePortActive) MiniMetricChip("SO_REUSEPORT", FieldBg, Muted)
            }
        }

        if (state.status == TunnelStatus.Failed && state.errorMessage.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            WarnNote(state.errorMessage)
        }
    }
}

@Composable
private fun MiniMetricChip(text: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier
            .clip(McShape.Small)
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            color = fg,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1
        )
    }
}

@Composable
private fun WebAdminStunEditorDialog(
    initial: WebAdminStunProfile?,
    existing: List<WebAdminStunProfile>,
    panelPort: Int,
    onDismiss: () -> Unit,
    onSave: (WebAdminStunProfile) -> Unit
) {
    val isNew = initial == null
    var name by remember(initial) { mutableStateOf(initial?.name ?: WebAdminStunProfiles.defaultName(existing)) }
    var keepAliveText by remember(initial) { mutableStateOf((initial?.keepAliveSeconds ?: 20).toString()) }
    var maxConnText by remember(initial) { mutableStateOf((initial?.maxConnections ?: 64).toString()) }
    var stunServers by remember(initial) { mutableStateOf(initial?.stunServers.orEmpty()) }
    var showConnLog by remember(initial) { mutableStateOf(initial?.showConnectionLog ?: false) }

    AppDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (isNew) "新增面板 STUN 直连" else "编辑面板 STUN 直连",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "独立映射至本机 Web 管理面板（127.0.0.1:$panelPort），与游戏服 STUN 通道完全隔离。",
                    fontSize = 11.5.sp,
                    color = Muted
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("隧道名称", fontSize = 12.sp) },
                    singleLine = true,
                    shape = McShape.ControlCompact,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = keepAliveText,
                        onValueChange = { keepAliveText = it.filter(Char::isDigit).take(3) },
                        label = { Text("保活间隔 (秒)", fontSize = 12.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = McShape.ControlCompact,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = maxConnText,
                        onValueChange = { maxConnText = it.filter(Char::isDigit).take(3) },
                        label = { Text("最大连接数", fontSize = 12.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = McShape.ControlCompact,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = stunServers,
                    onValueChange = { stunServers = it },
                    label = { Text("自定义 STUN 服务器（选填）", fontSize = 12.sp) },
                    placeholder = { Text("留空使用内置节点，多台用逗号分隔", fontSize = 11.sp) },
                    singleLine = true,
                    shape = McShape.ControlCompact,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("记录入站连接日志", fontSize = 12.5.sp, modifier = Modifier.weight(1f))
                    McSwitch(checked = showConnLog, onCheckedChange = { showConnLog = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val keepAlive = (keepAliveText.toIntOrNull() ?: 20).coerceIn(5, 300)
                    val maxConn = (maxConnText.toIntOrNull() ?: 64).coerceIn(4, 256)
                    val result = if (initial != null) {
                        initial.copy(
                            name = name.trim().ifBlank { initial.name },
                            keepAliveSeconds = keepAlive,
                            maxConnections = maxConn,
                            showConnectionLog = showConnLog,
                            stunServers = stunServers.trim()
                        )
                    } else {
                        WebAdminStunProfiles.create(
                            existing = existing,
                            name = name,
                            keepAliveSeconds = keepAlive,
                            maxConnections = maxConn,
                            showConnectionLog = showConnLog,
                            stunServers = stunServers
                        )
                    }
                    onSave(result)
                },
                colors = ButtonDefaults.buttonColors(containerColor = Indigo),
                shape = McShape.ControlCompact
            ) { Text("保存", color = Color.White, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = Muted) }
        }
    )
}

private fun aggregateTabStatus(statuses: List<TunnelStatus>): TunnelStatus = when {
    statuses.any { it == TunnelStatus.Running } -> TunnelStatus.Running
    statuses.any { it == TunnelStatus.Starting } -> TunnelStatus.Starting
    statuses.any { it == TunnelStatus.Failed } -> TunnelStatus.Failed
    else -> TunnelStatus.Idle
}

@Composable
private fun tunnelStatusBadge(status: TunnelStatus): Pair<String, Color> = when (status) {
    TunnelStatus.Running -> "运行中" to Mint
    TunnelStatus.Starting -> "启动中" to Coral
    TunnelStatus.Failed -> "失败" to Coral
    TunnelStatus.Stopped -> "已停止" to Muted
    TunnelStatus.Idle -> "未启动" to Muted
}

private fun generateQrBitmap(content: String, sizePx: Int): Bitmap? = runCatching {
    val hints = mapOf(
        EncodeHintType.CHARACTER_SET to "UTF-8",
        EncodeHintType.MARGIN to 1
    )
    val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
    val pixels = IntArray(sizePx * sizePx)
    for (y in 0 until sizePx) {
        val offset = y * sizePx
        for (x in 0 until sizePx) {
            pixels[offset + x] = if (matrix[x, y]) AndroidColor.BLACK else AndroidColor.WHITE
        }
    }
    Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
    }
}.getOrNull()
