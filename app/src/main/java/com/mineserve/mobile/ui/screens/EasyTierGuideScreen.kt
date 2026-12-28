package com.mineserve.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.R
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.server.tunnel.easytier.EasyTierSettings
import com.mineserve.mobile.ui.BackBar
import com.mineserve.mobile.ui.HeaderBlock
import com.mineserve.mobile.ui.HintNote
import com.mineserve.mobile.ui.McCard
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.components.QrCodeImage
import com.mineserve.mobile.ui.components.skinButtonColors
import com.mineserve.mobile.ui.components.skinTileOverlay
import com.mineserve.mobile.ui.pageSurface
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
import kotlinx.coroutines.flow.collectLatest

private enum class EasyTierQrMode {
    /** 标准 EasyTier TOML 配置（EasyTier-EUI 扫码直连、官方 easytier-gui 粘贴/导入通用）。 */
    Toml,

    /** `easytier://config-import?data=...` 压缩协议链（兼容支持 URL Scheme 扫码的客户端）。 */
    Uri
}

/**
 * 组网引导页：把「玩家该做什么」交给玩家。
 *
 * ## 二维码编码内容
 *
 * 默认使用标准 EasyTier 玩家加入配置（TOML，含 `dhcp = true`、`[network_identity]` 与
 * `[[peer]]`），使 EasyTier GUI（如 EasyTier-EUI）扫码即可一键解析并加入，无需手输
 * 32 位密钥和节点地址；同时支持一键切换为 `easytier://` 协议码、复制 TOML 或直接
 * 分享 `.toml` 文件给官方 `easytier-gui` 的「导入配置」使用。
 */
@Composable
fun EasyTierGuideScreen(vm: McViewModel, onBack: () -> Unit) {
    val config by vm.config.collectAsState()
    val serverPort by vm.serverPort.collectAsState()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var qrMode by remember { mutableStateOf(EasyTierQrMode.Toml) }

    LaunchedEffect(Unit) {
        vm.messageFlow.collectLatest { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(Unit) { vm.loadServerProperties() }

    val networkName = config.easyTierNetworkName.trim()
    val secret = config.easyTierNetworkSecret.trim()
    val virtualIp = config.easyTierVirtualIp.trim().ifBlank {
        if (networkName.isBlank()) "" else EasyTierSettings.deriveVirtualIp(networkName)
    }
    val address = EasyTierSettings.playerAddress(virtualIp, serverPort)
    val qrContent = remember(networkName, secret, qrMode) {
        when (qrMode) {
            EasyTierQrMode.Toml -> vm.easyTierJoinToml()
            EasyTierQrMode.Uri -> vm.easyTierShareUri()
        }
    }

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
            BackBar(title = stringResource(R.string.easytier_guide_entry), onBack = onBack)
            HeaderBlock(
                eyebrow = stringResource(R.string.easytier_guide_eyebrow),
                title = stringResource(R.string.easytier_guide_title),
                statusBarPadding = false
            )

            Text(
                stringResource(R.string.easytier_guide_lead),
                color = Muted, fontSize = 12.sp, lineHeight = 18.sp,
                modifier = Modifier.padding(horizontal = McSpacing.Page, vertical = 4.dp)
            )

            // ── 二维码（支持 EasyTier GUI 扫码导入 + .toml 文件分享） ──
            McCard(title = stringResource(R.string.easytier_guide_qr_title)) {
                if (qrContent.isBlank()) {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(
                            stringResource(R.string.easytier_address_needs_name),
                            color = Muted, fontSize = 12.sp
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(McShape.ControlCompact)
                            .background(FieldBg)
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        QrModeChip(
                            label = stringResource(R.string.easytier_guide_qr_mode_toml),
                            selected = qrMode == EasyTierQrMode.Toml,
                            onClick = { qrMode = EasyTierQrMode.Toml },
                            modifier = Modifier.weight(1f)
                        )
                        QrModeChip(
                            label = stringResource(R.string.easytier_guide_qr_mode_uri),
                            selected = qrMode == EasyTierQrMode.Uri,
                            onClick = { qrMode = EasyTierQrMode.Uri },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        QrCodeImage(content = qrContent, size = 220.dp)
                    }
                    Spacer(Modifier.height(10.dp))
                    HintNote(
                        when (qrMode) {
                            EasyTierQrMode.Toml -> stringResource(R.string.easytier_guide_qr_hint_toml)
                            EasyTierQrMode.Uri -> stringResource(R.string.easytier_guide_qr_hint_uri)
                        }
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { vm.copyEasyTierToml(context) },
                            shape = McShape.ControlCompact,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Outlined.ContentCopy,
                                contentDescription = null,
                                tint = Indigo,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                stringResource(R.string.easytier_guide_copy_toml),
                                color = Indigo,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Button(
                            onClick = { vm.shareEasyTierTomlFile(context) },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = IndigoSoft,
                                contentColor = Indigo
                            ),
                            shape = McShape.ControlCompact,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Outlined.Share,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                stringResource(R.string.easytier_guide_share_toml),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // ── 玩家要做三步 ──────────────────────────────────
            McCard(title = stringResource(R.string.easytier_guide_steps_title)) {
                InviteStep("1", stringResource(R.string.easytier_guide_step1_t), stringResource(R.string.easytier_guide_step1_d))
                InviteStep("2", stringResource(R.string.easytier_guide_step2_t), stringResource(R.string.easytier_guide_step2_d))
                InviteStep("3", stringResource(R.string.easytier_guide_step3_t), stringResource(R.string.easytier_guide_step3_d))
            }

            // ── 三个值 ────────────────────────────────────────
            McCard(title = stringResource(R.string.easytier_guide_values_title)) {
                GuideValueRow(
                    label = stringResource(R.string.easytier_network_name),
                    value = networkName,
                    accent = Indigo,
                    container = FieldBg
                )
                Spacer(Modifier.height(8.dp))
                GuideValueRow(
                    label = stringResource(R.string.easytier_network_secret),
                    value = secret,
                    accent = Indigo,
                    container = FieldBg
                )
                Spacer(Modifier.height(8.dp))
                GuideValueRow(
                    label = stringResource(R.string.easytier_address),
                    value = address,
                    accent = Mint,
                    container = MintSoft
                )
                Spacer(Modifier.height(10.dp))
                HintNote(stringResource(R.string.easytier_guide_note))
            }

            // ── 复制 ──────────────────────────────────────────
            Column(modifier = Modifier.padding(horizontal = McSpacing.Page)) {
                Button(
                    onClick = { vm.copyEasyTierGuide(context) },
                    colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                    shape = McShape.Control,
                    modifier = Modifier
                        .fillMaxWidth()
                        .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.Control)
                ) {
                    Icon(
                        Icons.Outlined.ContentCopy,
                        contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.easytier_guide_copy_all), color = Color.White)
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun QrModeChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(McShape.Small)
            .background(if (selected) Indigo else Color.Transparent)
            .border(
                width = if (selected) 0.dp else 0.5.dp,
                color = if (selected) Color.Transparent else Line.copy(alpha = 0.4f),
                shape = McShape.Small
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
            fontSize = 11.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun InviteStep(step: String, title: String, description: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(Indigo),
            contentAlignment = Alignment.Center
        ) {
            Text(step, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.size(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(description, color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
private fun GuideValueRow(
    label: String,
    value: String,
    accent: Color,
    container: Color
) {
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(container)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, color = Muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(
                value.ifBlank { "--" },
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                maxLines = 3
            )
        }
        if (value.isNotBlank()) {
            IconButton(
                onClick = {
                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText(label, value))
                },
                modifier = Modifier.size(McIcon.TouchCompact)
            ) {
                Icon(
                    Icons.Outlined.ContentCopy,
                    contentDescription = stringResource(R.string.s388),
                    tint = accent,
                    modifier = Modifier.size(McIcon.Inline)
                )
            }
        }
    }
}
