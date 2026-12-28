package com.mineserve.mobile.ui.screens

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import com.mineserve.mobile.ui.components.rememberSafeLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DataUsage
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.OpenInFull
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Warning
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.R
import com.mineserve.mobile.data.FrpLocalTarget
import com.mineserve.mobile.data.FrpProfile
import com.mineserve.mobile.data.FrpProfileKind
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.TunnelState
import com.mineserve.mobile.data.TunnelStatus
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.server.tunnel.PlayitBackend
import com.mineserve.mobile.server.tunnel.StunDiagnostics
import com.mineserve.mobile.server.tunnel.StunNatType
import com.mineserve.mobile.server.tunnel.easytier.EasyTierEngine
import com.mineserve.mobile.server.tunnel.easytier.EasyTierSettings
import com.mineserve.mobile.ui.AddressCopyRow
import com.mineserve.mobile.ui.AnimatedCardVisibility
import com.mineserve.mobile.ui.DebouncedTextField
import com.mineserve.mobile.ui.HintNote
import com.mineserve.mobile.ui.McSwitch
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.MonospaceCodeWell
import com.mineserve.mobile.ui.StatLine
import com.mineserve.mobile.ui.StatusDotPill
import com.mineserve.mobile.ui.SubPageTopHeader
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.WarnNote
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.components.skinButtonColors
import com.mineserve.mobile.ui.components.skinSurface
import com.mineserve.mobile.ui.components.skinTileOverlay
import com.mineserve.mobile.ui.pageSurface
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 网络页。
 *
 * ## 信息层级
 *
 * 1. **玩家连接地址（顶部聚合卡片）**：把所有正在运行的公网 / 虚拟局域网地址、局域网 IP、本机地址
 *    集中在一张卡里，打开页面一眼可复制；服务端未运行时给出状态横幅与一键启动入口。
 * 2. **穿透方式（4 选 1 分段切换）**：`FRP`（推荐）、`Playit`、`STUN`、`EasyTier` 共用同一面板区，
 *    标签上带实时运行状态圆点，多通道仍可独立并存运行，互不干扰。
 * 3. **底部工具列表（折叠分组卡）**：穿透日志、免费 FRP 平台、使用指南按需展开，减少视觉噪音。
 *
 * @param onOpenFrpEditor 打开 FRP 配置编辑页；参数是配置 id，null 表示新建。
 * @param onOpenEasyTierGuide 打开组网引导页（邀请玩家）。
 * @param onOpenEasyTierEngine 打开依赖页的 EasyTier 引擎下载卡片（引擎未下载时用）。
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun NetworkScreen(
    vm: McViewModel,
    onBack: () -> Unit,
    showBackBar: Boolean = true,
    onOpenFrpEditor: (String?) -> Unit = {},
    onOpenEasyTierGuide: () -> Unit = {},
    onOpenEasyTierEngine: () -> Unit = {}
) {
    val config by vm.config.collectAsState()
    // 端口真源：服务端配置文件里的 server-port（未生成时退回 localPort）。
    val serverPort by vm.serverPort.collectAsState()
    val lanIp by vm.lanIp.collectAsState()
    val serverState by vm.serverState.collectAsState()
    val frpState by vm.frpState.collectAsState()
    val frpProfileStates by vm.frpProfileStates.collectAsState()
    val playitState by vm.playitState.collectAsState()
    val stunState by vm.stunState.collectAsState()
    val easyTierState by vm.easyTierState.collectAsState()
    val stunDiag by vm.stunDiagnostics.collectAsState()
    val consoleLines by vm.consoleLines.collectAsState()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) { vm.refreshLanIp() }
    // 端口真源也在这里补读一次：用户可能在别处（文件管理器、服务端配置页）改过端口，
    // 只靠「服务端配置页」那一次读取的话，本页地址栏会一直显示旧端口。
    LaunchedEffect(Unit) { vm.loadServerProperties() }
    // 组网身份补齐：网络名/密钥为空时自动生成一套。
    LaunchedEffect(Unit) { vm.ensureEasyTierIdentity() }
    // 收集操作结果和错误消息，通过 Snackbar 显示
    LaunchedEffect(Unit) {
        vm.messageFlow.collectLatest { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        vm.errorFlow.collectLatest { snackbarHostState.showSnackbar(it) }
    }

    val runningFrpCount = frpProfileStates.values.count { it.status == TunnelStatus.Running }
        .let { count ->
            if (count > 0) count
            else if (frpState.status == TunnelStatus.Running) 1 else 0
        }
    val startingFrpCount = frpProfileStates.values.count { it.status == TunnelStatus.Starting }
        .let { count ->
            if (count > 0) count
            else if (frpState.status == TunnelStatus.Starting) 1 else 0
        }
    val frpOverallStatus = when {
        runningFrpCount > 0 -> TunnelStatus.Running
        startingFrpCount > 0 -> TunnelStatus.Starting
        else -> frpState.status
    }
    val activeTunnelCount = runningFrpCount + listOf(
        playitState.status,
        stunState.status,
        easyTierState.status
    ).count { it == TunnelStatus.Running }

    var selectedMethod by remember {
        mutableStateOf(
            when {
                runningFrpCount > 0 || startingFrpCount > 0 -> TunnelMethod.Frp
                playitState.status == TunnelStatus.Running || playitState.status == TunnelStatus.Starting -> TunnelMethod.Playit
                stunState.status == TunnelStatus.Running || stunState.status == TunnelStatus.Starting -> TunnelMethod.Stun
                easyTierState.status == TunnelStatus.Running || easyTierState.status == TunnelStatus.Starting -> TunnelMethod.EasyTier
                else -> TunnelMethod.Frp
            }
        )
    }

    // 汇总全部已启动通道的玩家连接地址，统一置顶展示
    val activePublicAddresses = buildActivePublicAddresses(
        config = config,
        serverPort = serverPort,
        frpState = frpState,
        frpProfileStates = frpProfileStates,
        playitState = playitState,
        stunState = stunState,
        stunDiag = stunDiag,
        easyTierState = easyTierState
    )

    Scaffold(
        containerColor = pageSurface(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0.dp)
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
        ) {
            SubPageTopHeader(
                title = stringResource(R.string.s585),
                subtitle = stringResource(R.string.net_header_sub),
                statusBarPadding = true,
                trailing = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (activeTunnelCount > 1) {
                            Surface(
                                onClick = { vm.stopAllTunnels() },
                                shape = McShape.Circle,
                                color = CoralSoft
                            ) {
                                Text(
                                    text = stringResource(R.string.net_stop_all_tunnels),
                                    color = Coral,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                        StatusDotPill(
                            text = if (activeTunnelCount > 0) {
                                stringResource(R.string.net_active_tunnels, activeTunnelCount)
                            } else {
                                stringResource(R.string.net_idle_badge)
                            },
                            color = if (activeTunnelCount > 0) Mint else Muted,
                            pulsing = activeTunnelCount > 0
                        )
                    }
                }
            )

            // ── 1. 顶部聚合卡：玩家连接地址 ───────────────────────────
            PlayerAddressesHeroCard(
                serverRunning = serverState.isRunning,
                serverPort = serverPort,
                lanIp = lanIp,
                publicAddresses = activePublicAddresses,
                onStartServer = { vm.startServer() },
                onRefreshLanIp = { vm.refreshLanIp() },
                onCopyPublic = { url -> vm.copyPublicUrl(context, url) },
                onCopyLan = { vm.copyServerAddress(context) },
                onCopyLocal = {
                    vm.copyPublicUrl(context, "127.0.0.1:$serverPort")
                }
            )

            // ── 2. 穿透方式分段切换器 ─────────────────────────────────
            TunnelMethodSectionHeader()
            TunnelMethodSegmentedBar(
                selected = selectedMethod,
                onSelect = { selectedMethod = it },
                statusOf = { method ->
                    when (method) {
                        TunnelMethod.Frp -> frpOverallStatus
                        TunnelMethod.Playit -> playitState.status
                        TunnelMethod.Stun -> stunState.status
                        TunnelMethod.EasyTier -> easyTierState.status
                    }
                }
            )

            Spacer(Modifier.height(4.dp))

            // ── 3. 当前选中的穿透面板 ─────────────────────────────────
            AnimatedContent(
                targetState = selectedMethod,
                transitionSpec = {
                    fadeIn(tween(durationMillis = 160)) togetherWith fadeOut(tween(durationMillis = 120))
                },
                label = "network-tunnel-panel"
            ) { method ->
                when (method) {
                    TunnelMethod.Frp -> FrpPanel(
                        vm = vm,
                        config = config,
                        frpState = frpState,
                        frpProfileStates = frpProfileStates,
                        serverPort = serverPort,
                        onOpenEditor = onOpenFrpEditor,
                        onCopy = { url -> vm.copyPublicUrl(context, url) }
                    )

                    TunnelMethod.Playit -> PlayitPanel(
                        vm = vm,
                        config = config,
                        playitState = playitState,
                        serverRunning = serverState.isRunning,
                        context = context,
                        onStart = { vm.startPlayit() },
                        onStop = { vm.stopPlayit() },
                        onCopy = { url -> vm.copyPublicUrl(context, url) }
                    )

                    TunnelMethod.Stun -> StunPanel(
                        vm = vm,
                        config = config,
                        diagnostics = stunDiag,
                        stunState = stunState,
                        serverRunning = serverState.isRunning,
                        onStart = { vm.startStun() },
                        onStop = { vm.stopStun() }
                    )

                    TunnelMethod.EasyTier -> EasyTierPanel(
                        vm = vm,
                        config = config,
                        easyTierState = easyTierState,
                        serverRunning = serverState.isRunning,
                        serverPort = serverPort,
                        onStart = { vm.startEasyTier() },
                        onStop = { vm.stopEasyTier() },
                        onOpenGuide = onOpenEasyTierGuide,
                        onOpenEnginePage = onOpenEasyTierEngine
                    )
                }
            }

            // ── 4. 底部工具分组列表（日志 / 免费平台 / 使用指南）────────
            NetworkExtrasCard(
                context = context,
                consoleLines = consoleLines,
                frpState = frpState,
                frpProfileStates = frpProfileStates,
                playitState = playitState,
                stunState = stunState
            )

            Spacer(Modifier.height(16.dp))
        }
    }
}

private enum class TunnelMethod {
    Frp,
    Playit,
    Stun,
    EasyTier
}

private enum class PlayitBindMode {
    Claim,
    Secret
}

private data class HeroPublicAddress(
    val address: String,
    val sourceSubtitle: String
)

@Composable
private fun buildActivePublicAddresses(
    config: McConfig,
    serverPort: Int,
    frpState: TunnelState,
    frpProfileStates: Map<String, TunnelState>,
    playitState: TunnelState,
    stunState: TunnelState,
    stunDiag: StunDiagnostics,
    easyTierState: TunnelState
): List<HeroPublicAddress> {
    val result = mutableListOf<HeroPublicAddress>()

    // 1. 运行中的 FRP 配置
    var addedProfileFrp = false
    config.frpProfiles.forEach { profile ->
        val pState = frpProfileStates[profile.id]
        if (pState?.status == TunnelStatus.Running && pState.publicUrl.isNotBlank()) {
            result += HeroPublicAddress(
                address = pState.publicUrl,
                sourceSubtitle = stringResource(R.string.net_hero_via_frp, profile.name)
            )
            addedProfileFrp = true
        }
    }
    if (!addedProfileFrp && frpState.status == TunnelStatus.Running && frpState.publicUrl.isNotBlank()) {
        val fallbackName = frpState.activeType?.displayName ?: "FRP"
        result += HeroPublicAddress(
            address = frpState.publicUrl,
            sourceSubtitle = stringResource(R.string.net_hero_via_frp, fallbackName)
        )
    }

    // 2. 运行中的 Playit（主地址 + 额外同步隧道）
    if (playitState.status == TunnelStatus.Running) {
        val primary = playitState.publicUrl.trim()
        if (primary.isNotBlank()) {
            result += HeroPublicAddress(
                address = primary,
                sourceSubtitle = stringResource(R.string.net_hero_via_playit)
            )
        }
        if (playitState.extraAddresses.size > 1) {
            playitState.extraAddresses.forEach { raw ->
                val pureAddr = raw.substringBefore(" (").trim()
                if (pureAddr.isNotBlank() && pureAddr != primary) {
                    val tag = raw.substringAfter("(", "").removeSuffix(")").ifBlank { "Playit" }
                    result += HeroPublicAddress(
                        address = pureAddr,
                        sourceSubtitle = "Playit.gg · $tag"
                    )
                }
            }
        }
    }

    // 3. 运行中的 STUN
    val stunAddress = stunDiag.publicAddress.ifBlank { stunState.publicUrl }.trim()
    if (stunState.status == TunnelStatus.Running && stunAddress.isNotBlank()) {
        result += HeroPublicAddress(
            address = stunAddress,
            sourceSubtitle = stringResource(R.string.net_hero_via_stun)
        )
    }

    // 4. 运行中的 EasyTier
    if (easyTierState.status == TunnelStatus.Running) {
        val virtualIp = config.easyTierVirtualIp.trim().ifBlank {
            val name = config.easyTierNetworkName.trim()
            if (name.isBlank()) "" else EasyTierSettings.deriveVirtualIp(name)
        }
        val etAddress = EasyTierSettings.playerAddress(virtualIp, serverPort)
        if (etAddress.isNotBlank()) {
            result += HeroPublicAddress(
                address = etAddress,
                sourceSubtitle = stringResource(R.string.net_hero_via_easytier)
            )
        }
    }

    return result
}

// ── 1. 顶部聚合卡片：玩家连接地址 ─────────────────────────────────

@Composable
private fun PlayerAddressesHeroCard(
    serverRunning: Boolean,
    serverPort: Int,
    lanIp: String,
    publicAddresses: List<HeroPublicAddress>,
    onStartServer: () -> Unit,
    onRefreshLanIp: () -> Unit,
    onCopyPublic: (String) -> Unit,
    onCopyLan: () -> Unit,
    onCopyLocal: () -> Unit
) {
    val haptic = rememberTickHaptic()
    val lanAddress = if (lanIp == "--") "--:$serverPort" else "$lanIp:$serverPort"
    val localAddress = "127.0.0.1:$serverPort"

    TonalSurfaceCard(animateSize = true) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.net_hero_title),
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            StatusDotPill(
                text = if (serverRunning) {
                    stringResource(R.string.s587)
                } else {
                    stringResource(R.string.net_hero_server_stopped_badge)
                },
                color = if (serverRunning) Mint else Coral,
                pulsing = serverRunning
            )
        }

        if (!serverRunning) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(McShape.Row)
                    .background(CoralSoft)
                    .border(1.dp, Coral.copy(alpha = 0.25f), McShape.Row)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.net_hero_server_stopped_banner),
                    color = Coral,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 16.sp,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = { haptic(); onStartServer() },
                    colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                    shape = McShape.ControlCompact,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier
                        .height(32.dp)
                        .pressScale(0.96f)
                ) {
                    Text(
                        text = stringResource(R.string.net_hero_start_server),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            publicAddresses.forEach { item ->
                HeroAddressRow(
                    tag = stringResource(R.string.net_hero_public_tag),
                    value = item.address,
                    subtitle = item.sourceSubtitle,
                    isPublic = true,
                    dimmed = false,
                    onCopy = { onCopyPublic(item.address) }
                )
            }

            HeroAddressRow(
                tag = stringResource(R.string.net_hero_lan_tag),
                value = lanAddress,
                subtitle = null,
                isPublic = false,
                dimmed = !serverRunning,
                onRefresh = onRefreshLanIp,
                refreshContentDescription = stringResource(R.string.s591),
                onCopy = onCopyLan
            )

            HeroAddressRow(
                tag = stringResource(R.string.net_hero_local_tag),
                value = localAddress,
                subtitle = null,
                isPublic = false,
                dimmed = !serverRunning,
                onCopy = onCopyLocal
            )
        }

        if (serverRunning) {
            Spacer(Modifier.height(9.dp))
            Text(
                text = stringResource(R.string.s594),
                color = Muted,
                fontSize = 10.5.sp,
                lineHeight = 15.sp
            )
        }
    }
}

@Composable
private fun HeroAddressRow(
    tag: String,
    value: String,
    subtitle: String?,
    isPublic: Boolean,
    dimmed: Boolean,
    onCopy: () -> Unit,
    onRefresh: (() -> Unit)? = null,
    refreshContentDescription: String? = null
) {
    val haptic = rememberTickHaptic()
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }

    val rowBg = if (isPublic) MintSoft else FieldBg
    val rowBorder = if (isPublic) Mint.copy(alpha = 0.4f) else Color.Transparent

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(McShape.Row)
            .background(rowBg)
            .then(
                if (isPublic) Modifier.border(1.dp, rowBorder, McShape.Row) else Modifier
            )
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = tag,
            color = if (isPublic) Mint else Muted,
            fontSize = 10.5.sp,
            fontWeight = if (isPublic) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier
                .widthIn(min = 38.dp)
                .alpha(if (dimmed) 0.7f else 1f)
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .alpha(if (dimmed) 0.58f else 1f)
        ) {
            Text(
                text = value,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(1.dp))
                Text(
                    text = subtitle,
                    color = Muted,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (onRefresh != null) {
            IconButton(
                onClick = { haptic(); onRefresh() },
                modifier = Modifier.size(28.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = refreshContentDescription,
                    tint = Muted,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Surface(
            onClick = {
                haptic()
                onCopy()
                copied = true
                scope.launch {
                    delay(1400)
                    copied = false
                }
            },
            shape = RoundedCornerShape(9.dp),
            color = if (isPublic) Indigo else MaterialTheme.colorScheme.surface,
            border = if (isPublic) null else BorderStroke(1.dp, Line),
            modifier = Modifier
                .pressScale(0.95f)
                .alpha(if (dimmed) 0.72f else 1f)
        ) {
            Crossfade(
                targetState = copied,
                animationSpec = tween(durationMillis = McMotion.DurationPress),
                label = "hero-copy-state"
            ) { isCopied ->
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    if (isCopied) {
                        Icon(
                            imageVector = Icons.Outlined.Check,
                            contentDescription = null,
                            tint = if (isPublic) MaterialTheme.colorScheme.onPrimary else Mint,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    Text(
                        text = stringResource(if (isCopied) R.string.net_copied_short else R.string.s388),
                        color = when {
                            isPublic -> MaterialTheme.colorScheme.onPrimary
                            isCopied -> Mint
                            else -> Indigo
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

// ── 2. 穿透方式分段切换器 ─────────────────────────────────────────

@Composable
private fun TunnelMethodSectionHeader() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = McSpacing.Page + 4.dp, end = McSpacing.Page + 4.dp, top = 8.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = stringResource(R.string.net_method_section_title),
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )
        Text(
            text = stringResource(R.string.net_method_section_sub),
            fontSize = 11.sp,
            color = Muted
        )
    }
}

@Composable
private fun TunnelMethodSegmentedBar(
    selected: TunnelMethod,
    onSelect: (TunnelMethod) -> Unit,
    statusOf: (TunnelMethod) -> TunnelStatus
) {
    val haptic = rememberTickHaptic()
    val methods = remember { TunnelMethod.entries }

    // 顶部预留 8dp 空间，避免 FRP「推荐」角标在滚动容器内被裁切
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = McSpacing.Page)
            .padding(top = 6.dp, bottom = 2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(FieldBg)
                .border(1.dp, Line.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            methods.forEach { method ->
                val isSelected = method == selected
                val status = statusOf(method)
                val dotColor = when (status) {
                    TunnelStatus.Running -> Mint
                    TunnelStatus.Starting -> Coral
                    else -> Muted.copy(alpha = 0.35f)
                }
                val label = when (method) {
                    TunnelMethod.Frp -> stringResource(R.string.net_method_frp)
                    TunnelMethod.Playit -> stringResource(R.string.net_method_playit)
                    TunnelMethod.Stun -> stringResource(R.string.net_method_stun)
                    TunnelMethod.EasyTier -> stringResource(R.string.net_method_easytier)
                }

                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        onClick = {
                            if (!isSelected) {
                                haptic()
                                onSelect(method)
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) MaterialTheme.colorScheme.surface else Color.Transparent,
                        border = if (isSelected) BorderStroke(1.dp, Line.copy(alpha = 0.85f)) else null,
                        shadowElevation = if (isSelected) 1.dp else 0.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = label,
                                color = if (isSelected) MaterialTheme.colorScheme.onSurface else Muted,
                                fontSize = 11.5.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // 「推荐」角标浮于第 1 段（FRP）右上角，不被内层 clip 裁掉
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(modifier = Modifier.weight(1f)) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = Indigo,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = (-2).dp, y = (-6).dp)
                ) {
                    Text(
                        text = stringResource(R.string.net_method_recommended),
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 10.sp,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                    )
                }
            }
            Spacer(Modifier.weight(3f))
        }
    }
}

// ── 通道卡片公共骨架 ──────────────────────────────────────────────

/** 状态 → 语义色与文案。全局唯一一份映射。 */
@Composable
private fun statusVisual(status: TunnelStatus): Pair<String, Color> = when (status) {
    TunnelStatus.Running -> stringResource(R.string.net_status_running) to Mint
    TunnelStatus.Starting -> stringResource(R.string.net_status_starting) to Coral
    TunnelStatus.Failed -> stringResource(R.string.net_status_failed) to Coral
    TunnelStatus.Stopped -> stringResource(R.string.net_status_stopped) to Muted
    TunnelStatus.Idle -> stringResource(R.string.net_status_idle) to Muted
}

/** 通道状态胶囊：运行/启动中带呼吸指示，可选附加后端类型名。 */
@Composable
private fun TunnelStatusPill(status: TunnelStatus, typeLabel: String?) {
    val (text, color) = statusVisual(status)
    val label = if (!typeLabel.isNullOrBlank()) "$text · $typeLabel" else text
    if (status == TunnelStatus.Starting) {
        Row(
            modifier = Modifier
                .skinSurface(SkinTileSlots.CHIP, color.copy(alpha = 0.12f), McShape.Circle)
                .padding(horizontal = 9.dp, vertical = 3.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(10.dp),
                strokeWidth = 1.6.dp,
                color = color
            )
            Text(
                text = label,
                color = color,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    } else {
        StatusDotPill(
            text = label,
            color = color,
            pulsing = status == TunnelStatus.Running
        )
    }
}

/** 面板顶部统一标题行：左标题+副标题，右自定义操作或状态胶囊。 */
@Composable
private fun TunnelPanelHeader(
    title: String,
    subtitle: String,
    trailing: @Composable () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = Muted,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
        trailing()
    }
}

/** 启动/停止按钮行：主操作实色 Indigo + 停止柔和珊瑚底，统一圆角与触觉反馈。 */
@Composable
private fun TunnelActionRow(
    startText: String,
    stopText: String,
    startEnabled: Boolean,
    stopEnabled: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit
) {
    val glass = LocalGlassEnabled.current
    val haptic = rememberTickHaptic()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(McSpacing.Row)
    ) {
        Button(
            onClick = { haptic(); onStart() },
            enabled = startEnabled,
            colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
            shape = McShape.ControlCompact,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
            modifier = Modifier
                .weight(1f)
                .height(38.dp)
                .pressScale(0.96f, enabled = startEnabled)
                .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact)
        ) {
            Icon(
                Icons.Outlined.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(McIcon.Action)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                startText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Button(
            onClick = { haptic(); onStop() },
            enabled = stopEnabled,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (glass) Color.Transparent else CoralSoft,
                contentColor = Coral,
                disabledContainerColor = FieldBg,
                disabledContentColor = Muted.copy(alpha = 0.55f)
            ),
            shape = McShape.ControlCompact,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
            modifier = Modifier
                .weight(1f)
                .height(38.dp)
                .pressScale(0.96f, enabled = stopEnabled)
                .frostedGlass(McShape.ControlCompact, enabled = glass && stopEnabled, withRim = false)
        ) {
            Icon(
                Icons.Outlined.Stop,
                contentDescription = null,
                modifier = Modifier.size(McIcon.Action)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                stopText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** 运行前/运行中的提示条，各面板共用。 */
@Composable
private fun TunnelPreconditionNotes(
    state: TunnelState,
    serverRunning: Boolean,
    serverStoppedText: String? = null,
    showServerStopped: Boolean = true
) {
    if (showServerStopped && !serverRunning && state.status != TunnelStatus.Running) {
        Spacer(Modifier.height(McSpacing.CardHeader))
        WarnNote(serverStoppedText ?: stringResource(R.string.net_tunnel_server_stopped))
    }
    if (state.status == TunnelStatus.Failed && state.errorMessage.isNotBlank()) {
        Spacer(Modifier.height(McSpacing.CardHeader))
        WarnNote(state.errorMessage)
    }
    if (state.status == TunnelStatus.Running && state.publicUrl.isBlank()) {
        Spacer(Modifier.height(McSpacing.CardHeader))
        WarnNote(stringResource(R.string.net_public_url_unknown))
    }
}

// ── 3A. FRP 面板（多配置紧凑列表）────────────────────────────────

@Composable
private fun FrpPanel(
    vm: McViewModel,
    config: McConfig,
    frpState: TunnelState,
    frpProfileStates: Map<String, TunnelState>,
    serverPort: Int,
    onOpenEditor: (String?) -> Unit,
    onCopy: (String) -> Unit
) {
    var pendingDelete by remember { mutableStateOf<FrpProfile?>(null) }
    val runningCount = config.frpProfiles.count { p ->
        frpProfileStates[p.id]?.status == TunnelStatus.Running
    }
    val startingCount = config.frpProfiles.count { p ->
        frpProfileStates[p.id]?.status == TunnelStatus.Starting
    }

    TonalSurfaceCard(animateSize = true) {
        TunnelPanelHeader(
            title = stringResource(R.string.net_frp_card_title),
            subtitle = stringResource(R.string.net_frp_sub),
            trailing = {
                Surface(
                    onClick = { onOpenEditor(null) },
                    shape = McShape.ControlCompact,
                    color = IndigoSoft,
                    modifier = Modifier.pressScale(0.95f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Add,
                            contentDescription = null,
                            tint = Indigo,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            stringResource(R.string.net_frp_add_short),
                            color = Indigo,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        )

        Spacer(Modifier.height(McSpacing.Section))

        if (config.frpProfiles.isEmpty()) {
            HintNote(stringResource(R.string.net_frp_no_profile))
            Spacer(Modifier.height(McSpacing.Row))
            OutlinedButton(
                onClick = { onOpenEditor(null) },
                shape = McShape.ControlCompact,
                border = BorderStroke(1.dp, Indigo.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
            ) {
                Icon(Icons.Outlined.Edit, contentDescription = null, tint = Indigo, modifier = Modifier.size(McIcon.Inline))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.net_frp_create), color = Indigo, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        } else {
            Column {
                config.frpProfiles.forEachIndexed { index, profile ->
                    if (index > 0) {
                        HorizontalDivider(color = Line.copy(alpha = 0.7f))
                    }
                    val pState = frpProfileStates[profile.id] ?: TunnelState()
                    FrpProfileCompactRow(
                        profile = profile,
                        state = pState,
                        serverPort = serverPort,
                        mcpPort = config.mcpPort,
                        onStart = { vm.startFrpProfile(profile.id) },
                        onStop = { vm.stopFrpProfile(profile.id) },
                        onEdit = { onOpenEditor(profile.id) },
                        onDelete = { pendingDelete = profile },
                        onCopy = onCopy
                    )
                }
            }

            if (runningCount >= 2 || (runningCount + startingCount >= 2)) {
                Spacer(Modifier.height(McSpacing.Section))
                Button(
                    onClick = { vm.stopFrp() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CoralSoft,
                        contentColor = Coral
                    ),
                    shape = McShape.ControlCompact,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                ) {
                    Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(McIcon.Action))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        stringResource(R.string.net_frp_stop_all),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        if (frpState.status == TunnelStatus.Failed && frpState.errorMessage.isNotBlank() &&
            config.frpProfiles.none { frpProfileStates[it.id]?.status == TunnelStatus.Failed }
        ) {
            Spacer(Modifier.height(McSpacing.Row))
            WarnNote(frpState.errorMessage)
        }
    }

    pendingDelete?.let { target ->
        AppDialog(
            onDismissRequest = { pendingDelete = null },
            shape = McShape.Dialog,
            title = { Text(stringResource(R.string.net_frp_delete_title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
            text = { Text(stringResource(R.string.net_frp_delete_message, target.name), fontSize = 13.sp) },
            confirmButton = {
                Button(
                    onClick = {
                        vm.deleteFrpProfile(target.id)
                        pendingDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Coral,
                        contentColor = MaterialTheme.colorScheme.onTertiary
                    ),
                    shape = McShape.Control
                ) { Text(stringResource(R.string.net_frp_dialog_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text(stringResource(R.string.s402)) }
            }
        )
    }
}

@Composable
private fun FrpProfileCompactRow(
    profile: FrpProfile,
    state: TunnelState,
    serverPort: Int,
    mcpPort: Int = 8931,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onCopy: (String) -> Unit
) {
    val haptic = rememberTickHaptic()
    var menuExpanded by remember { mutableStateOf(false) }

    val isRunning = state.status == TunnelStatus.Running
    val isStarting = state.status == TunnelStatus.Starting
    val isActive = isRunning || isStarting

    val customTarget = remember(profile.kind, profile.configText) {
        if (profile.kind == FrpProfileKind.CustomToml) FrpLocalTarget.target(profile.configText)
        else null
    }
    val onlyPort = customTarget?.takeIf { !it.foreignHost }?.only
    val isMcpPort = onlyPort != null && onlyPort == mcpPort && onlyPort != serverPort
    val mismatchedPort = onlyPort?.takeIf { it != serverPort && !isMcpPort }
    val ambiguousPorts = customTarget != null && !customTarget.foreignHost &&
        customTarget.ports.isNotEmpty() && !customTarget.single
    val hasPortMismatch = !isRunning && mismatchedPort != null

    val avatarChar = remember(profile.name, profile.kind) {
        profile.name.trim().firstOrNull()?.uppercaseChar()?.toString()
            ?: profile.kind.displayName.firstOrNull()?.uppercaseChar()?.toString()
            ?: "F"
    }

    val subtitleText = when {
        isRunning && state.publicUrl.isNotBlank() -> state.publicUrl
        hasPortMismatch -> stringResource(R.string.net_frp_port_mismatch_short, mismatchedPort!!, serverPort)
        isMcpPort -> "${profile.kind.displayName} · MCP 服务端口 $onlyPort"
        profile.tunnelLabel.isNotBlank() -> "${profile.kind.displayName} · ${profile.tunnelLabel}"
        else -> profile.kind.displayName
    }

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
            // 左侧可点击区域：点击进入配置编辑页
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
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        FrpCompactStatusTag(
                            status = state.status,
                            hasPortMismatch = hasPortMismatch
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = subtitleText,
                        color = if (isRunning && state.publicUrl.isNotBlank()) Mint else Muted,
                        fontSize = 10.5.sp,
                        fontFamily = if (isRunning && state.publicUrl.isNotBlank() || hasPortMismatch) {
                            FontFamily.Monospace
                        } else {
                            FontFamily.Default
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // 右侧主启停按钮 + 更多操作菜单
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Button(
                    onClick = {
                        haptic()
                        if (isActive) onStop() else onStart()
                    },
                    enabled = !isStarting,
                    colors = if (isActive) {
                        ButtonDefaults.buttonColors(containerColor = CoralSoft, contentColor = Coral)
                    } else {
                        skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo)
                    },
                    shape = McShape.ControlCompact,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier
                        .height(32.dp)
                        .pressScale(0.95f, enabled = !isStarting)
                ) {
                    if (isStarting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.6.dp,
                            color = Coral
                        )
                    } else {
                        Text(
                            text = stringResource(if (isActive) R.string.net_frp_stop else R.string.net_frp_start_short),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                }

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.MoreVert,
                            contentDescription = stringResource(R.string.net_frp_dialog_edit),
                            tint = Muted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.net_frp_dialog_edit), fontSize = 13.sp) },
                            leadingIcon = {
                                Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            onClick = {
                                menuExpanded = false
                                onEdit()
                            }
                        )
                        if (isRunning && state.publicUrl.isNotBlank()) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.s388), fontSize = 13.sp) },
                                leadingIcon = {
                                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                },
                                onClick = {
                                    menuExpanded = false
                                    onCopy(state.publicUrl)
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.net_frp_dialog_delete), fontSize = 13.sp, color = Coral) },
                            leadingIcon = {
                                Icon(Icons.Outlined.Delete, contentDescription = null, tint = Coral, modifier = Modifier.size(16.dp))
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            }
                        )
                    }
                }
            }
        }

        if (ambiguousPorts && !isRunning) {
            Spacer(Modifier.height(6.dp))
            WarnNote(stringResource(R.string.net_frp_port_ambiguous, serverPort))
        }
        if (state.status == TunnelStatus.Failed && state.errorMessage.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            WarnNote(state.errorMessage)
        }
        if (isRunning && state.publicUrl.isBlank()) {
            Spacer(Modifier.height(6.dp))
            WarnNote(stringResource(R.string.net_public_url_unknown))
        }
    }
}

@Composable
private fun FrpCompactStatusTag(
    status: TunnelStatus,
    hasPortMismatch: Boolean
) {
    val (label, bg, fg) = when {
        status == TunnelStatus.Running -> Triple(stringResource(R.string.net_status_running), MintSoft, Mint)
        status == TunnelStatus.Starting -> Triple(stringResource(R.string.net_status_starting), CoralSoft, Coral)
        status == TunnelStatus.Failed -> Triple(stringResource(R.string.net_status_failed), CoralSoft, Coral)
        hasPortMismatch -> Triple(stringResource(R.string.net_frp_port_mismatch_badge), CoralSoft, Coral)
        else -> Triple(stringResource(R.string.net_status_idle), FieldBg, Muted)
    }

    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bg
    ) {
        Text(
            text = label,
            color = fg,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp)
        )
    }
}

// ── 3B. Playit.gg 面板（绑定方式二选一）───────────────────────────

@Composable
private fun PlayitPanel(
    vm: McViewModel,
    config: McConfig,
    playitState: TunnelState,
    serverRunning: Boolean,
    context: Context,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onCopy: (String) -> Unit
) {
    val haptic = rememberTickHaptic()
    val isRunningOrStarting = playitState.status == TunnelStatus.Running ||
        playitState.status == TunnelStatus.Starting
    val hasSavedSecret = remember(playitState.status, config.playitSecret) {
        config.playitSecret.isNotBlank() || vm.hasPlayitSavedSecret()
    }
    var bindMode by remember {
        mutableStateOf(
            if (config.playitSecret.isNotBlank()) PlayitBindMode.Secret else PlayitBindMode.Claim
        )
    }

    TonalSurfaceCard(animateSize = true) {
        TunnelPanelHeader(
            title = stringResource(R.string.net_playit_card_title),
            subtitle = stringResource(R.string.net_playit_sub),
            trailing = { TunnelStatusPill(playitState.status, null) }
        )

        Spacer(Modifier.height(12.dp))

        // 绑定方式 · 二选一
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.net_playit_bind_title),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.net_playit_bind_one_of_two),
                fontSize = 10.5.sp,
                color = Muted
            )
        }

        Spacer(Modifier.height(7.dp))

        // 选项 1：认领设备
        PlayitBindOptionCard(
            selected = bindMode == PlayitBindMode.Claim,
            enabled = !isRunningOrStarting,
            title = stringResource(R.string.net_playit_bind_claim_title),
            description = if (hasSavedSecret && config.playitSecret.isBlank()) {
                stringResource(R.string.net_playit_bind_claim_saved_desc)
            } else {
                stringResource(R.string.net_playit_bind_claim_desc)
            },
            onClick = {
                haptic()
                bindMode = PlayitBindMode.Claim
                if (config.playitSecret.isNotBlank()) {
                    vm.updateConfig { it.copy(playitSecret = "") }
                }
            }
        ) {
            if (hasSavedSecret && config.playitSecret.isBlank() && !isRunningOrStarting) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { vm.clearPlayitSecret() },
                    shape = McShape.ControlCompact,
                    border = BorderStroke(1.dp, Coral.copy(alpha = 0.45f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(32.dp)
                ) {
                    Text(
                        text = stringResource(R.string.net_playit_secret_clear),
                        color = Coral,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        Spacer(Modifier.height(7.dp))

        // 选项 2：填写 Agent Secret Key
        PlayitBindOptionCard(
            selected = bindMode == PlayitBindMode.Secret,
            enabled = !isRunningOrStarting,
            title = stringResource(R.string.net_playit_bind_secret_title),
            description = stringResource(R.string.net_playit_bind_secret_desc),
            onClick = {
                haptic()
                bindMode = PlayitBindMode.Secret
            }
        ) {
            Spacer(Modifier.height(8.dp))
            DebouncedTextField(
                value = config.playitSecret,
                onValueChange = { v -> vm.updateConfig { it.copy(playitSecret = v.trim()) } },
                sanitize = PlayitBackend::sanitizeSecretInput,
                enabled = !isRunningOrStarting,
                placeholder = { Text("Agent Secret Key") },
                singleLine = true,
                shape = McShape.ControlCompact,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            HintNote(stringResource(R.string.net_playit_secret_hint))
            if (hasSavedSecret && !isRunningOrStarting) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { vm.clearPlayitSecret() },
                    shape = McShape.ControlCompact,
                    border = BorderStroke(1.dp, Coral.copy(alpha = 0.45f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(32.dp)
                ) {
                    Text(
                        text = stringResource(R.string.net_playit_secret_clear),
                        color = Coral,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // 启动后待认领链接
        if (playitState.claimUrl.isNotBlank()) {
            Spacer(Modifier.height(McSpacing.Section))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(McShape.Row)
                    .background(IndigoSoft)
                    .border(1.dp, Indigo.copy(alpha = 0.35f), McShape.Row)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    stringResource(R.string.net_playit_claim_title),
                    color = Indigo,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    playitState.claimUrl,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(playitState.claimUrl)))
                            }
                        },
                        colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                        shape = McShape.ControlCompact,
                        modifier = Modifier
                            .weight(1f)
                            .height(34.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.net_playit_claim_open), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = { onCopy(playitState.claimUrl) },
                        shape = McShape.ControlCompact,
                        modifier = Modifier.height(34.dp)
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null, tint = Indigo, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.net_playit_claim_copy), color = Indigo, fontSize = 11.sp)
                    }
                }
            }
        } else if (playitState.status == TunnelStatus.Starting && playitState.statusMessage.isNotBlank()) {
            Spacer(Modifier.height(McSpacing.CardHeader))
            HintNote(playitState.statusMessage)
            if (playitState.statusMessage.contains("playit.gg")) {
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PlayitBackend.AGENTS_DASHBOARD_URL)))
                        }
                    },
                    shape = McShape.ControlCompact,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                ) {
                    Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, tint = Indigo, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(5.dp))
                    Text(stringResource(R.string.net_playit_dashboard_open), color = Indigo, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        TunnelPreconditionNotes(
            state = playitState,
            serverRunning = serverRunning,
            showServerStopped = false
        )

        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.net_playit_hero_hint),
            color = Muted,
            fontSize = 10.5.sp,
            lineHeight = 14.5.sp
        )

        Spacer(Modifier.height(10.dp))
        if (isRunningOrStarting) {
            Button(
                onClick = { haptic(); onStop() },
                colors = ButtonDefaults.buttonColors(containerColor = CoralSoft, contentColor = Coral),
                shape = McShape.ControlCompact,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .pressScale(0.97f)
            ) {
                Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(McIcon.Action))
                Spacer(Modifier.width(5.dp))
                Text(stringResource(R.string.net_playit_stop), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        } else {
            Button(
                onClick = { haptic(); onStart() },
                colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                shape = McShape.ControlCompact,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .pressScale(0.97f)
                    .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact)
            ) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(McIcon.Action))
                Spacer(Modifier.width(5.dp))
                Text(stringResource(R.string.net_playit_start), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        if (!serverRunning && playitState.status != TunnelStatus.Running) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.net_tunnel_server_stopped),
                color = Muted,
                fontSize = 10.5.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun PlayitBindOptionCard(
    selected: Boolean,
    enabled: Boolean,
    title: String,
    description: String,
    onClick: () -> Unit,
    expandedContent: @Composable () -> Unit = {}
) {
    val bg = if (selected) IndigoSoft else MaterialTheme.colorScheme.surface
    val borderColor = if (selected) Indigo else Line

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(McShape.Row)
            .background(bg)
            .border(if (selected) 1.2.dp else 1.dp, borderColor, McShape.Row)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 单选圆点
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(
                        width = if (selected) 5.dp else 1.8.dp,
                        color = if (selected) Indigo else Muted.copy(alpha = 0.45f),
                        shape = CircleShape
                    )
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = description,
                    color = Muted,
                    fontSize = 10.5.sp,
                    lineHeight = 14.5.sp
                )
            }
        }

        AnimatedCardVisibility(visible = selected) {
            Column(modifier = Modifier.fillMaxWidth()) {
                expandedContent()
            }
        }
    }
}

// ── 3C. STUN 直连面板 ────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StunPanel(
    vm: McViewModel,
    config: McConfig,
    diagnostics: StunDiagnostics,
    stunState: TunnelState,
    serverRunning: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit
) {
    var showAdvanced by remember { mutableStateOf(false) }
    val address = diagnostics.publicAddress.ifBlank { stunState.publicUrl }
    val chevronRotation by animateFloatAsState(
        targetValue = if (showAdvanced) 180f else 0f,
        animationSpec = tween(durationMillis = McMotion.DurationMedium, easing = FastOutSlowInEasing),
        label = "stun-adv-chevron"
    )

    TonalSurfaceCard(animateSize = true) {
        TunnelPanelHeader(
            title = stringResource(R.string.stun_card_title),
            subtitle = stringResource(R.string.net_stun_idle_hint),
            trailing = { TunnelStatusPill(stunState.status, null) }
        )

        Spacer(Modifier.height(McSpacing.CardHeader))
        HintNote(stringResource(R.string.net_stun_ip_warning))

        TunnelPreconditionNotes(stunState, serverRunning)

        if (stunState.status == TunnelStatus.Running && address.isNotBlank()) {
            Spacer(Modifier.height(McSpacing.CardHeader))
            Text(
                if (diagnostics.portStable) stringResource(R.string.stun_card_address_hint)
                else stringResource(R.string.stun_card_address_drift, diagnostics.addressChanges),
                color = Muted,
                fontSize = 10.5.sp,
                lineHeight = 15.sp
            )
        }

        if (stunState.status == TunnelStatus.Running) {
            if (diagnostics.natType == StunNatType.Symmetric) {
                Spacer(Modifier.height(McSpacing.CardHeader))
                WarnNote(stringResource(R.string.stun_nat_symmetric_warn))
            }
            Spacer(Modifier.height(McSpacing.CardHeader))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RuntimeStatChip(
                    icon = Icons.Outlined.Link,
                    text = stringResource(R.string.stun_stat_conn, diagnostics.activeConnections)
                )
                when (diagnostics.natType) {
                    StunNatType.Cone -> RuntimeStatChip(
                        icon = Icons.Outlined.Check,
                        text = stringResource(R.string.stun_nat_cone)
                    )
                    StunNatType.Symmetric -> RuntimeStatChip(
                        icon = Icons.Outlined.Warning,
                        text = stringResource(R.string.stun_nat_symmetric)
                    )
                    StunNatType.Unknown -> Unit
                }
                if (diagnostics.upnpMapped) {
                    RuntimeStatChip(
                        icon = Icons.Outlined.Public,
                        text = stringResource(R.string.stun_stat_upnp)
                    )
                }
                if (diagnostics.reusePortActive) {
                    RuntimeStatChip(
                        icon = Icons.Outlined.Refresh,
                        text = stringResource(R.string.stun_stat_reuseport)
                    )
                }
                if (diagnostics.idleTimeouts > 0) {
                    RuntimeStatChip(
                        icon = Icons.Outlined.Info,
                        text = stringResource(R.string.stun_stat_idle, diagnostics.idleTimeouts)
                    )
                }
                if (diagnostics.limitRejects > 0) {
                    RuntimeStatChip(
                        icon = Icons.Outlined.DataUsage,
                        text = stringResource(R.string.stun_stat_limit, diagnostics.limitRejects)
                    )
                }
            }
        }

        Spacer(Modifier.height(McSpacing.Section))
        TunnelActionRow(
            startText = stringResource(R.string.stun_card_start),
            stopText = stringResource(R.string.stun_card_stop),
            startEnabled = stunState.status != TunnelStatus.Starting,
            stopEnabled = stunState.status == TunnelStatus.Running ||
                stunState.status == TunnelStatus.Starting,
            onStart = onStart,
            onStop = onStop
        )

        Spacer(Modifier.height(McSpacing.Section))
        HorizontalDivider(color = Line.copy(alpha = 0.7f))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(McShape.Small)
                .clickable { showAdvanced = !showAdvanced }
                .padding(top = 10.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                Icons.Outlined.Tune,
                contentDescription = null,
                tint = Indigo,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(5.dp))
            Text(
                if (showAdvanced) stringResource(R.string.stun_advanced_hide)
                else stringResource(R.string.stun_advanced),
                color = Indigo,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = Indigo,
                modifier = Modifier
                    .size(McIcon.Inline)
                    .graphicsLayer { rotationZ = chevronRotation }
            )
        }

        AnimatedCardVisibility(visible = showAdvanced) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .clip(McShape.Row)
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .border(1.dp, Line, McShape.Row)
                    .padding(McSpacing.CardInnerCompact)
            ) {
                StunConfigSection(vm = vm, config = config)
            }
        }
    }
}

@Composable
private fun RuntimeStatChip(icon: ImageVector, text: String) {
    Row(
        modifier = Modifier
            .clip(McShape.Small)
            .background(FieldBg)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(icon, contentDescription = null, tint = Indigo, modifier = Modifier.size(13.dp))
        Text(
            text = text,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            style = TextStyle(fontFeatureSettings = "tnum")
        )
    }
}

@Composable
private fun StunToggleRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            title,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 12.sp,
            modifier = Modifier
                .weight(1f)
                .padding(end = 10.dp)
        )
        McSwitch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun StunConfigSection(vm: McViewModel, config: McConfig) {
    val serverPort by vm.serverPort.collectAsState()
    val followLocalPort = config.stunLocalPort <= 0
    Column {
        Text(stringResource(R.string.stun_target_port), color = Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        StunToggleRow(
            title = stringResource(R.string.stun_follow_local_port, serverPort),
            checked = followLocalPort,
            onChange = { follow ->
                vm.updateConfig { it.copy(stunLocalPort = if (follow) 0 else serverPort) }
            }
        )
        AnimatedCardVisibility(visible = !followLocalPort) {
            Column {
                Spacer(Modifier.height(6.dp))
                DebouncedTextField(
                    value = config.stunLocalPort.toString(),
                    onValueChange = { v ->
                        val port = v.filter(Char::isDigit).take(5).toIntOrNull() ?: 0
                        vm.updateConfig { it.copy(stunLocalPort = port) }
                    },
                    placeholder = { Text(stringResource(R.string.stun_target_port_hint)) },
                    singleLine = true,
                    shape = McShape.ControlCompact,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Spacer(Modifier.height(McSpacing.Section))
        Text(stringResource(R.string.stun_keepalive), color = Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        DebouncedTextField(
            value = config.stunKeepAliveSeconds.toString(),
            onValueChange = { v ->
                val secs = v.filter(Char::isDigit).take(4).toIntOrNull() ?: 20
                vm.updateConfig { it.copy(stunKeepAliveSeconds = secs) }
            },
            placeholder = { Text("20") },
            singleLine = true,
            shape = McShape.ControlCompact,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(4.dp))
        HintNote(stringResource(R.string.stun_keepalive_hint))

        Spacer(Modifier.height(McSpacing.Section))
        Text(stringResource(R.string.stun_max_conn), color = Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        DebouncedTextField(
            value = config.stunMaxConnections.toString(),
            onValueChange = { v ->
                val n = v.filter(Char::isDigit).take(5).toIntOrNull() ?: 128
                vm.updateConfig { it.copy(stunMaxConnections = n) }
            },
            placeholder = { Text("128") },
            singleLine = true,
            shape = McShape.ControlCompact,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(McSpacing.Section))
        StunToggleRow(
            title = stringResource(R.string.stun_show_conn_log),
            checked = config.stunShowConnectionLog,
            onChange = { on -> vm.updateConfig { it.copy(stunShowConnectionLog = on) } }
        )

        Spacer(Modifier.height(6.dp))
        StunToggleRow(
            title = stringResource(R.string.stun_proxy_protocol),
            checked = config.stunProxyProtocol,
            onChange = { on -> vm.updateConfig { it.copy(stunProxyProtocol = on) } }
        )
        if (config.stunProxyProtocol) {
            Spacer(Modifier.height(6.dp))
            WarnNote(stringResource(R.string.stun_proxy_protocol_warn))
        }

        Spacer(Modifier.height(McSpacing.Section))
        Text(stringResource(R.string.stun_servers), color = Muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        DebouncedTextField(
            value = config.stunServers,
            onValueChange = { v -> vm.updateConfig { it.copy(stunServers = v) } },
            placeholder = { Text(stringResource(R.string.stun_servers_hint)) },
            singleLine = false,
            maxLines = 4,
            shape = McShape.ControlCompact,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(4.dp))
        HintNote(stringResource(R.string.stun_servers_note))
    }
}

// ── 3D. EasyTier 组网面板 ────────────────────────────────────────

@Composable
private fun EasyTierPanel(
    vm: McViewModel,
    config: McConfig,
    easyTierState: TunnelState,
    serverRunning: Boolean,
    serverPort: Int,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenEnginePage: () -> Unit
) {
    val context = LocalContext.current
    val available = vm.easyTierAvailable
    val haptic = rememberTickHaptic()

    val vpnLauncher = rememberSafeLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
        unavailableMessageRes = R.string.easytier_vpn_unavailable,
        onUnavailable = { vm.notifyEasyTierVpnUnavailable() }
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) onStart() else vm.notifyEasyTierVpnDenied()
    }

    val virtualIp = config.easyTierVirtualIp.trim().ifBlank {
        val name = config.easyTierNetworkName.trim()
        if (name.isBlank()) "" else EasyTierSettings.deriveVirtualIp(name)
    }
    val address = EasyTierSettings.playerAddress(virtualIp, serverPort)
    val running = easyTierState.status == TunnelStatus.Running

    TonalSurfaceCard(animateSize = true) {
        TunnelPanelHeader(
            title = stringResource(R.string.easytier_card_title),
            subtitle = stringResource(R.string.easytier_intro),
            trailing = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TunnelStatusPill(easyTierState.status, null)
                    if (available) {
                        IconButton(
                            onClick = { haptic(); onOpenGuide() },
                            modifier = Modifier
                                .size(McIcon.TouchCompact)
                                .clip(McShape.Small)
                                .background(IndigoSoft)
                        ) {
                            Icon(
                                Icons.Outlined.Share,
                                contentDescription = stringResource(R.string.easytier_guide_entry),
                                tint = Indigo,
                                modifier = Modifier.size(McIcon.Inline)
                            )
                        }
                    }
                }
            }
        )

        if (!available) {
            Spacer(Modifier.height(McSpacing.CardHeader))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(McShape.Row)
                    .background(CoralSoft)
                    .border(1.dp, Coral.copy(alpha = 0.6f), McShape.Row)
                    .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Outlined.Warning,
                    contentDescription = null,
                    tint = Coral,
                    modifier = Modifier.size(McIcon.Inline)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.easytier_engine_card_missing),
                    color = Coral,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onOpenEnginePage) {
                    Text(
                        stringResource(R.string.easytier_engine_goto),
                        color = Coral,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // 网络名
        Spacer(Modifier.height(McSpacing.Section))
        Text(
            stringResource(R.string.easytier_network_name),
            color = Muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(6.dp))
        DebouncedTextField(
            value = config.easyTierNetworkName,
            onValueChange = { v -> vm.updateConfig { it.copy(easyTierNetworkName = v) } },
            enabled = !running && available,
            singleLine = true,
            placeholder = { Text(stringResource(R.string.easytier_network_name_hint)) },
            shape = McShape.ControlCompact,
            modifier = Modifier.fillMaxWidth()
        )

        // 网络密钥
        Spacer(Modifier.height(McSpacing.CardHeader))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.easytier_network_secret),
                color = Muted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = { haptic(); vm.regenerateEasyTierSecret() },
                enabled = !running && available,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Icon(
                    Icons.Outlined.Refresh,
                    contentDescription = null,
                    tint = Indigo,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.easytier_regenerate), color = Indigo, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        DebouncedTextField(
            value = config.easyTierNetworkSecret,
            onValueChange = { v -> vm.updateConfig { it.copy(easyTierNetworkSecret = v) } },
            enabled = !running && available,
            singleLine = true,
            shape = McShape.ControlCompact,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.easytier_secret_hint), color = Muted, fontSize = 10.5.sp)

        // 玩家虚拟局域网地址预览
        Spacer(Modifier.height(McSpacing.Section))
        if (address.isBlank()) {
            Text(stringResource(R.string.easytier_address_needs_name), color = Muted, fontSize = 11.sp)
        } else {
            AddressCopyRow(
                label = stringResource(R.string.easytier_address),
                value = address,
                onCopy = { vm.copyPublicUrl(context, address) },
                icon = Icons.Outlined.Lan,
                accent = Mint,
                containerColor = if (running) MintSoft else FieldBg,
                borderColor = if (running) Mint.copy(alpha = 0.45f) else null
            )
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.easytier_address_hint), color = Muted, fontSize = 10.5.sp, lineHeight = 14.sp)
        }

        TunnelPreconditionNotes(
            easyTierState,
            serverRunning,
            serverStoppedText = stringResource(R.string.easytier_server_stopped)
        )

        Spacer(Modifier.height(McSpacing.Section))
        TunnelActionRow(
            startText = stringResource(R.string.easytier_start),
            stopText = stringResource(R.string.easytier_stop),
            startEnabled = available &&
                easyTierState.status != TunnelStatus.Starting &&
                config.easyTierNetworkName.isNotBlank() &&
                config.easyTierNetworkSecret.isNotBlank(),
            stopEnabled = easyTierState.status == TunnelStatus.Running ||
                easyTierState.status == TunnelStatus.Starting,
            onStart = {
                val prepare = EasyTierEngine.prepareIntent(context)
                if (prepare == null) onStart() else vpnLauncher.launch(prepare)
            },
            onStop = onStop
        )

        if (available) {
            Spacer(Modifier.height(McSpacing.Row))
            Button(
                onClick = { haptic(); onOpenGuide() },
                colors = ButtonDefaults.buttonColors(
                    containerColor = IndigoSoft,
                    contentColor = Indigo
                ),
                shape = McShape.ControlCompact,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .pressScale(0.97f)
            ) {
                Icon(Icons.Outlined.Share, contentDescription = null, modifier = Modifier.size(McIcon.Inline))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.easytier_guide_entry), fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

// ── 4. 底部工具分组列表（穿透日志 / 免费 FRP 平台 / 使用指南）─────────

@Composable
private fun NetworkExtrasCard(
    context: Context,
    consoleLines: List<String>,
    frpState: TunnelState,
    frpProfileStates: Map<String, TunnelState>,
    playitState: TunnelState,
    stunState: TunnelState
) {
    val tunnelLogs = remember(consoleLines) {
        consoleLines.filter { it.contains("[tunnel]") }
    }
    val isChineseLocale = java.util.Locale.getDefault().language == "zh"
    var localizeTunnelLogs by remember(isChineseLocale) { mutableStateOf(isChineseLocale) }
    LaunchedEffect(context, isChineseLocale) {
        if (isChineseLocale) {
            localizeTunnelLogs = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                context.getSharedPreferences("log_prefs", Context.MODE_PRIVATE).getBoolean("localize", true)
            }
        }
    }
    val lastLogLine = remember(tunnelLogs, localizeTunnelLogs) {
        val raw = tunnelLogs.lastOrNull()?.replace("[tunnel]", "")?.trim().orEmpty()
        if (localizeTunnelLogs && raw.isNotBlank()) {
            com.mineserve.mobile.ui.TerminalLogTranslator.translateSingleLine(raw)
        } else {
            raw
        }
    }
    val runningStates = buildList {
        addAll(frpProfileStates.values.filter { it.status == TunnelStatus.Running })
        if (isEmpty() && frpState.status == TunnelStatus.Running) add(frpState)
        if (playitState.status == TunnelStatus.Running) add(playitState)
        if (stunState.status == TunnelStatus.Running) add(stunState)
    }
    val totalActiveConnections = runningStates.sumOf { it.activeConnections }

    var logExpanded by remember { mutableStateOf(false) }
    var platformsExpanded by remember { mutableStateOf(false) }
    var guideExpanded by remember { mutableStateOf(false) }
    var showFullLog by remember { mutableStateOf(false) }

    TonalSurfaceCard(
        contentPadding = PaddingValues(0.dp),
        animateSize = true
    ) {
        // Row 1：穿透日志
        ExtrasAccordionRow(
            icon = Icons.Outlined.Terminal,
            iconBg = DarkTerminalPalette.surface,
            iconTint = DarkTerminalPalette.logCommand,
            title = stringResource(R.string.net_section_log),
            subtitle = lastLogLine.ifBlank { stringResource(R.string.net_row_log_empty) },
            subtitleMonospace = lastLogLine.isNotBlank(),
            badgeCount = tunnelLogs.size.takeIf { it > 0 },
            expanded = logExpanded,
            onToggle = { logExpanded = !logExpanded }
        ) {
            if (tunnelLogs.isEmpty()) {
                Text(stringResource(R.string.net_log_empty), color = Muted, fontSize = 11.sp)
            } else {
                MonospaceCodeWell {
                    tunnelLogs.takeLast(8).forEach { line ->
                        val display = if (localizeTunnelLogs) {
                            com.mineserve.mobile.ui.TerminalLogTranslator.translateSingleLine(line)
                        } else {
                            line
                        }
                        Text(
                            display,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = DarkTerminalPalette.ink,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            lineHeight = 14.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 1.5.dp)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    Surface(
                        onClick = { showFullLog = true },
                        shape = McShape.Circle,
                        color = IndigoSoft,
                        modifier = Modifier.pressScale(0.95f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Outlined.OpenInFull, contentDescription = null, tint = Indigo, modifier = Modifier.size(12.dp))
                            Text(
                                text = "${stringResource(R.string.net_log_expand)} (${tunnelLogs.size})",
                                color = Indigo,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                    }
                }
            }

            if (runningStates.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                StatLine(
                    Icons.Outlined.Link,
                    stringResource(R.string.net_stats_connections, totalActiveConnections)
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.net_log_connection_hint),
                color = Muted,
                fontSize = 10.5.sp,
                lineHeight = 14.sp
            )
        }

        HorizontalDivider(color = Line.copy(alpha = 0.7f))

        // Row 2：免费 FRP 平台
        ExtrasAccordionRow(
            icon = Icons.Outlined.Public,
            iconBg = MintSoft,
            iconTint = Mint,
            title = stringResource(R.string.s654),
            subtitle = stringResource(R.string.net_row_platforms_sub),
            expanded = platformsExpanded,
            onToggle = { platformsExpanded = !platformsExpanded }
        ) {
            Text(
                stringResource(R.string.s655),
                color = Muted,
                fontSize = 10.5.sp,
                lineHeight = 14.5.sp
            )
            Spacer(Modifier.height(McSpacing.CardHeader))
            Column(verticalArrangement = Arrangement.spacedBy(McSpacing.Row)) {
                freeFrpPlatforms.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(McSpacing.Row)
                    ) {
                        pair.forEach { p ->
                            FrpPlatformTile(
                                platform = p,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(p.url)))
                                    }
                                }
                            )
                        }
                        if (pair.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = Line.copy(alpha = 0.7f))

        // Row 3：使用指南
        ExtrasAccordionRow(
            icon = Icons.AutoMirrored.Outlined.HelpOutline,
            iconBg = IndigoSoft,
            iconTint = Indigo,
            title = stringResource(R.string.s621),
            subtitle = stringResource(R.string.net_row_guide_sub),
            expanded = guideExpanded,
            onToggle = { guideExpanded = !guideExpanded }
        ) {
            Text(
                stringResource(R.string.net_guide_intro),
                color = Muted,
                fontSize = 11.sp,
                lineHeight = 16.sp
            )
            Spacer(Modifier.height(10.dp))
            GuideStep("1", stringResource(R.string.net_guide_frp_t), stringResource(R.string.net_guide_frp_d))
            GuideStep("2", stringResource(R.string.net_guide_switch_t), stringResource(R.string.net_guide_switch_d))
            GuideStep("3", stringResource(R.string.net_guide_frp_run_t), stringResource(R.string.net_guide_frp_run_d))
            GuideStep("4", stringResource(R.string.net_guide_stun_t), stringResource(R.string.net_guide_stun_d))
            GuideStep("5", stringResource(R.string.net_guide_both_t), stringResource(R.string.net_guide_both_d))
            GuideStep("6", stringResource(R.string.net_guide_stop_t), stringResource(R.string.net_guide_stop_d))
        }
    }

    if (showFullLog) {
        AppDialog(
            onDismissRequest = { showFullLog = false },
            shape = McShape.Dialog,
            title = {
                Text(stringResource(R.string.s618, tunnelLogs.size), fontWeight = FontWeight.Bold)
            },
            text = {
                MonospaceCodeWell(
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    if (tunnelLogs.isEmpty()) {
                        Text(stringResource(R.string.s619), color = DarkTerminalPalette.muted, fontSize = 12.sp)
                    } else {
                        tunnelLogs.forEach { line ->
                            val display = if (localizeTunnelLogs) {
                                com.mineserve.mobile.ui.TerminalLogTranslator.translate(line)
                            } else {
                                line
                            }
                            Text(
                                display,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = DarkTerminalPalette.ink,
                                lineHeight = 14.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    modifier = Modifier.skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.Control),
                    colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, MaterialTheme.colorScheme.primary),
                    onClick = { showFullLog = false },
                    shape = McShape.Control
                ) {
                    Text(stringResource(R.string.s620))
                }
            }
        )
    }
}

@Composable
private fun ExtrasAccordionRow(
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color,
    title: String,
    subtitle: String,
    subtitleMonospace: Boolean = false,
    badgeCount: Int? = null,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(durationMillis = McMotion.DurationMedium, easing = FastOutSlowInEasing),
        label = "extras-row-chevron"
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(iconBg),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(16.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = title,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (badgeCount != null) {
                        Surface(
                            shape = McShape.Circle,
                            color = FieldBg
                        ) {
                            Text(
                                text = badgeCount.toString(),
                                color = Muted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(1.dp))
                Text(
                    text = subtitle,
                    color = Muted,
                    fontSize = 10.5.sp,
                    fontFamily = if (subtitleMonospace) FontFamily.Monospace else FontFamily.Default,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Icon(
                imageVector = Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = Muted.copy(alpha = 0.7f),
                modifier = Modifier
                    .size(18.dp)
                    .graphicsLayer { rotationZ = chevronRotation }
            )
        }

        AnimatedCardVisibility(visible = expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
            ) {
                content()
            }
        }
    }
}

// ── 免费 FRP 平台数据与卡片项 ─────────────────────────────────────

private data class FrpPlatform(val nameRes: Int, val url: String)

private val freeFrpPlatforms = listOf(
    FrpPlatform(R.string.nwx_platform_openfrp, "https://www.openfrp.net/"),
    FrpPlatform(R.string.nwx_platform_chmlfrp, "https://www.chmlfrp.cn/"),
    FrpPlatform(R.string.nwx_platform_starry, "https://frp.starryfrp.com/"),
    FrpPlatform(R.string.nwx_platform_sakura, "https://www.natfrp.com/"),
    FrpPlatform(R.string.nwx_platform_mefrp, "https://www.mefrp.com/")
)

@Composable
private fun FrpPlatformTile(
    platform: FrpPlatform,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = modifier.pressScale(0.97f),
        shape = McShape.Row,
        color = IndigoSoft,
        border = BorderStroke(1.dp, Indigo.copy(alpha = 0.14f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    stringResource(platform.nameRes),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    platform.url.removePrefix("https://").removePrefix("www.").trimEnd('/'),
                    color = Indigo,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(6.dp))
            Icon(
                Icons.AutoMirrored.Outlined.OpenInNew,
                contentDescription = stringResource(R.string.s656),
                tint = Indigo,
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

@Composable
private fun GuideStep(step: String, title: String, description: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(Indigo),
            contentAlignment = Alignment.Center
        ) {
            Text(
                step,
                color = MaterialTheme.colorScheme.onPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.size(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(description, color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
        }
    }
}

// ════════════════════════════════════════════════════════════════════════════
// 预览（Android Studio Design 面板专用）
// ════════════════════════════════════════════════════════════════════════════

@Preview(name = "HeroCard · Running · Light", showBackground = true)
@Preview(name = "HeroCard · Running · Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PreviewHeroCardRunning() {
    PreviewPane {
        PlayerAddressesHeroCard(
            serverRunning = true,
            serverPort = 25565,
            lanIp = "192.168.1.23",
            publicAddresses = listOf(
                HeroPublicAddress(
                    address = "frp-cn2.sakura.net:31245",
                    sourceSubtitle = "经 FRP「樱花 · 华东」 · 任何网络可加入"
                )
            ),
            onStartServer = {},
            onRefreshLanIp = {},
            onCopyPublic = {},
            onCopyLan = {},
            onCopyLocal = {}
        )
    }
}

@Preview(name = "SegmentedBar · Light", showBackground = true)
@Preview(name = "SegmentedBar · Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PreviewSegmentedBar() {
    PreviewPane {
        TunnelMethodSegmentedBar(
            selected = TunnelMethod.Frp,
            onSelect = {},
            statusOf = { if (it == TunnelMethod.Frp) TunnelStatus.Running else TunnelStatus.Idle }
        )
    }
}

@Preview(name = "StunToggle · Light", showBackground = true)
@Preview(name = "StunToggle · Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PreviewStunToggle() {
    PreviewPane {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StunToggleRow(title = "STUN 探测", checked = true, onChange = {})
            StunToggleRow(title = "仅使用公网地址", checked = false, onChange = {})
        }
    }
}

@Preview(name = "GuideStep · Light", showBackground = true)
@Preview(name = "GuideStep · Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PreviewGuideStep() {
    PreviewPane {
        GuideStep(
            step = "1",
            title = "准备服务端",
            description = "把 jar 放进服务器目录，或在下载页一键安装。"
        )
    }
}
