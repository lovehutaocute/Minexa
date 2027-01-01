package com.mineserve.mobile.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.R
import com.mineserve.mobile.data.DownloadMirror
import com.mineserve.mobile.data.MirrorUrlResolver
import com.mineserve.mobile.ui.theme.FieldGray
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.McIcon
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Muted

private data class UpstreamScopeEntry(
    @StringRes val nameRes: Int,
    @StringRes val detailRes: Int,
    val upstreamTarget: String
)

private val dualHostedUpstreams = listOf(
    UpstreamScopeEntry(
        nameRes = R.string.mirror_up_fcl_jre_name,
        detailRes = R.string.mirror_up_fcl_jre_desc,
        upstreamTarget = "fcl-jre-2026-08-07"
    ),
    UpstreamScopeEntry(
        nameRes = R.string.mirror_up_php_name,
        detailRes = R.string.mirror_up_php_desc,
        upstreamTarget = "android-php-pm5-latest"
    ),
    UpstreamScopeEntry(
        nameRes = R.string.mirror_up_frpc_name,
        detailRes = R.string.mirror_up_frpc_desc,
        upstreamTarget = "frpc-0.70.1"
    ),
    UpstreamScopeEntry(
        nameRes = R.string.mirror_up_easytier_name,
        detailRes = R.string.mirror_up_easytier_desc,
        upstreamTarget = "easytier-2.7.0"
    ),
    UpstreamScopeEntry(
        nameRes = R.string.mirror_up_bds_name,
        detailRes = R.string.mirror_up_bds_desc,
        upstreamTarget = "bds-box64-v0.4.5-20261024"
    ),
    UpstreamScopeEntry(
        nameRes = R.string.mirror_up_termux_name,
        detailRes = R.string.mirror_up_termux_desc,
        upstreamTarget = "termux-bootstrap-2026.05.24"
    )
)

private val githubAcceleratedUpstreams = listOf(
    UpstreamScopeEntry(
        nameRes = R.string.mirror_up_cores_name,
        detailRes = R.string.mirror_up_cores_desc,
        upstreamTarget = "AllayMC/Allay · PocketMine-MP · PowerNukkitX"
    ),
    UpstreamScopeEntry(
        nameRes = R.string.mirror_up_ai_name,
        detailRes = R.string.mirror_up_ai_desc,
        upstreamTarget = "AiRegistry manifest / runtime / toolPack"
    ),
    UpstreamScopeEntry(
        nameRes = R.string.mirror_up_update_name,
        detailRes = R.string.mirror_up_update_desc,
        upstreamTarget = "lovehutaocute/Mineoxa"
    ),
    UpstreamScopeEntry(
        nameRes = R.string.mirror_up_bds_data_name,
        detailRes = R.string.mirror_up_bds_data_desc,
        upstreamTarget = "EndstoneMC/bedrock-server-data"
    )
)

/** 展示全局下载源选项覆盖的所有上游仓库与当前生效策略的弹窗。 */
@Composable
fun DownloadUpstreamDetailsDialog(
    mirror: DownloadMirror,
    onDismiss: () -> Unit
) {
    val isChinese = MirrorUrlResolver.isChineseLocale()
    val strategySummary = when {
        mirror == DownloadMirror.Auto && isChinese ->
            stringResource(R.string.mirror_details_mode_auto_cn)
        mirror == DownloadMirror.Auto ->
            stringResource(R.string.mirror_details_mode_auto_global)
        mirror == DownloadMirror.Gitee ->
            stringResource(R.string.mirror_details_mode_gitee)
        mirror == DownloadMirror.GitHub ->
            stringResource(R.string.mirror_details_mode_github)
        else ->
            stringResource(R.string.mirror_details_mode_proxy, mirror.displayName)
    }

    AppDialog(
        onDismissRequest = onDismiss,
        shape = McShape.Dialog,
        containerColor = MaterialTheme.colorScheme.surface,
        icon = {
            Icon(
                Icons.Outlined.CloudDownload,
                contentDescription = null,
                tint = Indigo,
                modifier = Modifier.size(McIcon.Display)
            )
        },
        title = {
            Text(
                stringResource(R.string.mirror_details_title),
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = stringResource(R.string.mirror_details_subtitle),
                    color = Muted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
                StrategyBanner(summary = strategySummary)

                Spacer(Modifier.height(4.dp))
                UpstreamSectionHeader(
                    title = stringResource(R.string.mirror_details_group_dual),
                    subtitle = "${MirrorUrlResolver.GITEE_ASSETS_REPO}  ⇄  ${MirrorUrlResolver.GITHUB_ASSETS_REPO}"
                )
                dualHostedUpstreams.forEach { entry ->
                    UpstreamRow(entry = entry)
                }

                Spacer(Modifier.height(4.dp))
                UpstreamSectionHeader(
                    title = stringResource(R.string.mirror_details_group_github),
                    subtitle = null
                )
                githubAcceleratedUpstreams.forEach { entry ->
                    UpstreamRow(entry = entry)
                }

                Spacer(Modifier.height(4.dp))
                UpstreamSectionHeader(
                    title = stringResource(R.string.mirror_details_group_independent),
                    subtitle = null
                )
                UpstreamRow(
                    entry = UpstreamScopeEntry(
                        nameRes = R.string.mirror_up_independent_name,
                        detailRes = R.string.mirror_up_independent_desc,
                        upstreamTarget = "APT / Ubuntu Base Rootfs / Vanilla / Paper"
                    )
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    stringResource(R.string.mirror_speed_close),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    )
}

@Composable
private fun StrategyBanner(summary: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(IndigoSoft)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(
            text = summary,
            color = Indigo,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 16.sp
        )
    }
}

@Composable
private fun UpstreamSectionHeader(title: String, subtitle: String?) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(1.dp))
            Text(
                text = subtitle,
                color = Indigo,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun UpstreamRow(entry: UpstreamScopeEntry) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(FieldGray)
            .border(0.5.dp, Line, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(entry.nameRes),
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Spacer(Modifier.height(1.dp))
        Text(
            text = stringResource(entry.detailRes),
            color = Muted,
            fontSize = 10.5.sp,
            lineHeight = 14.sp
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = entry.upstreamTarget,
            color = Indigo,
            fontSize = 10.sp,
            lineHeight = 13.sp
        )
    }
}
