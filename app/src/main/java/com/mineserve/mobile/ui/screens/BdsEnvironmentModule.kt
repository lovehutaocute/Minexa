package com.mineserve.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.NetworkCheck
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.R
import com.mineserve.mobile.data.BdsEnvError
import com.mineserve.mobile.data.BdsEnvStage
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.ui.IconBadge
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.SmoothProgressBar
import com.mineserve.mobile.ui.StatusDotPill
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.WarnNote
import com.mineserve.mobile.ui.components.skinButtonColors
import com.mineserve.mobile.ui.components.skinTileOverlay
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
import com.mineserve.mobile.ui.theme.FieldBg
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.LocalGlassEnabled
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.MintSoft
import com.mineserve.mobile.ui.theme.Muted
import com.mineserve.mobile.ui.theme.frostedGlass
import com.mineserve.mobile.ui.theme.pressScale
import com.mineserve.mobile.ui.theme.rememberTickHaptic

/**
 * 官方 BDS 的运行环境（PRoot 容器 + box64）。
 *
 * 这一栏不属于 Java 环境：官方 BDS 是 x86_64 + glibc 构建，arm64 设备必须靠容器 + 转译才能跑，
 * 初始化由用户在这里点一次，之后长期有效。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BdsEnvironmentModule(
    vm: McViewModel,
    requestConfirm: (String, () -> Unit) -> Unit
) {
    val status by vm.bdsEnvStatus.collectAsState()
    val probeRunning by vm.bdsProbeRunning.collectAsState()
    val serverState by vm.serverState.collectAsState()
    val running = serverState.isRunning
    val glass = LocalGlassEnabled.current
    val haptic = rememberTickHaptic()

    LaunchedEffect(Unit) { vm.refreshBdsEnvironment() }

    val statusColor = when {
        status.installing -> Indigo
        status.installed -> Mint
        status.error != null -> Coral
        else -> Muted
    }
    val statusLabel = stringResource(
        when {
            status.installing -> R.string.bds_env_status_installing
            status.installed -> R.string.bds_env_status_ready
            status.error != null -> R.string.bds_env_status_failed
            else -> R.string.bds_env_status_missing
        }
    )

    TonalSurfaceCard {
        // ── 页眉：图标徽章 + 标题 + 状态胶囊 ──
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconBadge(
                    icon = Icons.Outlined.ViewInAr,
                    containerColor = CoralSoft,
                    contentColor = Coral
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.bds_env_title),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            StatusDotPill(
                text = statusLabel,
                color = statusColor,
                pulsing = status.installing
            )
        }

        Spacer(Modifier.height(8.dp))
        // 「仅用于官方基岩版」语义标签
        Box(
            Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(CoralSoft)
                .padding(horizontal = 8.dp, vertical = 3.dp)
        ) {
            Text(
                stringResource(R.string.bds_env_badge),
                color = Coral,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
        }

        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.bds_env_hint),
            color = Muted,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )

        // ── 组件清单：PRoot 容器 / box64 ──
        Spacer(Modifier.height(10.dp))
        Surface(
            color = FieldBg,
            shape = McShape.Row,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
                ComponentRow(
                    label = stringResource(R.string.bds_env_component_container),
                    value = status.distroLabel ?: "—"
                )
                HorizontalDivider(thickness = 1.dp, color = Line)
                ComponentRow(
                    label = stringResource(R.string.bds_env_component_box64),
                    value = status.box64Version ?: "—"
                )
            }
        }

        // ── 初始化进度 ──
        if (status.installing) {
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(McShape.Row)
                    .background(FieldBg)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stageLabel(status.stage), color = Indigo, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "${status.percent}%",
                        color = Indigo,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
                Spacer(Modifier.height(8.dp))
                SmoothProgressBar(
                    progress = status.percent / 100f,
                    modifier = Modifier.fillMaxWidth(),
                    color = Indigo,
                    trackColor = Indigo.copy(alpha = 0.15f)
                )
                status.source?.let { source ->
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.bds_env_source, source),
                        color = Muted,
                        fontSize = 10.sp
                    )
                }
            }
        }

        // ── 失败原因 ──
        status.error?.let { error ->
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(McShape.Row)
                    .background(CoralSoft)
                    .padding(12.dp)
            ) {
                Column {
                    Text(
                        errorLabel(error),
                        color = Coral,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    status.detail?.let { detail ->
                        Spacer(Modifier.height(3.dp))
                        Text(detail, color = Muted, fontSize = 11.sp, lineHeight = 15.sp)
                    }
                    status.rawDetail?.let { raw ->
                        Spacer(Modifier.height(3.dp))
                        Text(raw.take(400), color = Muted, fontSize = 10.sp, lineHeight = 14.sp)
                    }
                    if (status.attempts.isNotEmpty()) {
                        Spacer(Modifier.height(McSpacing.CardGapCompact))
                        Text(
                            stringResource(R.string.bds_env_attempts),
                            color = Muted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        status.attempts.forEach { line ->
                            Text("· $line", color = Muted, fontSize = 10.sp, lineHeight = 14.sp)
                        }
                    }
                }
            }
        }

        // ── 就绪 / 升级 / 未初始化提示块 ──
        Spacer(Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(McShape.Row)
                .background(if (status.installed) MintSoft else FieldBg)
                .padding(horizontal = 11.dp, vertical = 9.dp)
        ) {
            Text(
                stringResource(
                    when {
                        status.installed -> R.string.bds_env_ready_hint
                        status.upgradeRequired -> R.string.bds_env_upgrade_hint
                        else -> R.string.bds_env_missing_hint
                    }
                ),
                color = if (status.installed) Mint else Muted,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                fontWeight = if (status.installed) FontWeight.SemiBold else FontWeight.Normal
            )
        }

        if (running) {
            Spacer(Modifier.height(8.dp))
            WarnNote(stringResource(R.string.env_java_running_block))
        }

        // ── 操作区 ──
        Spacer(Modifier.height(12.dp))
        when {
            status.installing -> {
                OutlinedButton(
                    onClick = { haptic(); vm.cancelBdsEnvironment() },
                    shape = McShape.ControlCompact,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                ) {
                    Text(
                        stringResource(R.string.bds_env_cancel),
                        color = Coral,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            else -> {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp)
                            .pressScale(0.97f, enabled = !running)
                            .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact),
                        onClick = { haptic(); vm.initializeBdsEnvironment() },
                        enabled = !running,
                        colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                        shape = McShape.ControlCompact
                    ) {
                        Text(
                            stringResource(
                                when {
                                    status.installed || status.upgradeRequired || status.error != null ->
                                        R.string.bds_env_reinit
                                    else -> R.string.bds_env_init
                                }
                            ),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (status.installed) {
                        val removeConfirm = stringResource(R.string.bds_env_remove_confirm)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { haptic(); vm.probeBdsNetwork() },
                                enabled = !running && !probeRunning,
                                shape = McShape.ControlCompact,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (glass) Color.Transparent else IndigoSoft,
                                    contentColor = Indigo,
                                    disabledContainerColor = if (glass) Color.Transparent else IndigoSoft.copy(alpha = 0.45f),
                                    disabledContentColor = Indigo.copy(alpha = 0.45f)
                                ),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp)
                                    .pressScale(0.96f, enabled = !running && !probeRunning)
                                    .frostedGlass(McShape.ControlCompact, enabled = glass, withRim = false)
                            ) {
                                if (probeRunning) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(13.dp),
                                        strokeWidth = 2.dp,
                                        color = Indigo
                                    )
                                    Spacer(Modifier.width(6.dp))
                                } else {
                                    Icon(
                                        Icons.Outlined.NetworkCheck,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                }
                                Text(
                                    stringResource(R.string.bds_env_probe),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Button(
                                onClick = {
                                    haptic()
                                    requestConfirm(removeConfirm) { vm.removeBdsBox64() }
                                },
                                enabled = !running,
                                shape = McShape.ControlCompact,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (glass) Color.Transparent else CoralSoft,
                                    contentColor = Coral,
                                    disabledContainerColor = if (glass) Color.Transparent else CoralSoft.copy(alpha = 0.45f),
                                    disabledContentColor = Coral.copy(alpha = 0.45f)
                                ),
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp)
                                    .pressScale(0.96f, enabled = !running)
                                    .frostedGlass(McShape.ControlCompact, enabled = glass, withRim = false)
                            ) {
                                Text(
                                    stringResource(R.string.bds_env_remove),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 组件一行：左侧名称，右侧当前值（版本号或「—」） */
@Composable
private fun ComponentRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = Muted, fontSize = 11.5.sp)
        Spacer(Modifier.weight(1f))
        Text(
            value,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = "tnum")
        )
    }
}

@Composable
private fun stageLabel(stage: BdsEnvStage?): String = stringResource(
    when (stage) {
        BdsEnvStage.Container -> R.string.bds_env_stage_container
        BdsEnvStage.Box64 -> R.string.bds_env_stage_box64
        BdsEnvStage.Compat -> R.string.bds_env_stage_compat
        BdsEnvStage.Verify -> R.string.bds_env_stage_verify
        null -> R.string.bds_env_status_installing
    }
)

@Composable
private fun errorLabel(error: BdsEnvError): String = stringResource(
    when (error) {
        BdsEnvError.Space -> R.string.bds_env_error_space
        BdsEnvError.Container -> R.string.bds_env_error_container
        BdsEnvError.Download -> R.string.bds_env_error_download
        BdsEnvError.Corrupt -> R.string.bds_env_error_corrupt
        BdsEnvError.Unpack -> R.string.bds_env_error_unpack
        BdsEnvError.Verify -> R.string.bds_env_error_verify
        BdsEnvError.Unknown -> R.string.bds_env_error_unknown
    }
)
