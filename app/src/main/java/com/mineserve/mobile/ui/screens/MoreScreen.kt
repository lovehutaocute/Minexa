package com.mineserve.mobile.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.ai.api.AiPermissionMode
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.R
import com.mineserve.mobile.ui.IconBadge
import com.mineserve.mobile.ui.McSurfaceCard
import com.mineserve.mobile.ui.StatusDotPill
import com.mineserve.mobile.ui.theme.Amber
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.LocalSkin
import com.mineserve.mobile.ui.theme.McMotion
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.MintSoft
import com.mineserve.mobile.ui.theme.Muted
import com.mineserve.mobile.ui.theme.SkyAccent
import com.mineserve.mobile.ui.theme.VioletAccent
import com.mineserve.mobile.ui.theme.pressScale
import com.mineserve.mobile.ui.theme.rememberTickHaptic

private data class MoreEntry(
    val id: String,
    val title: String,
    val description: String,
    val icon: ImageVector,
    val iconBg: Color,
    val iconTint: Color,
    val onClick: () -> Unit
)

private data class MoreGroup(
    val id: String,
    val label: String,
    val entries: List<MoreEntry>
)

/**
 * 「更多功能」入口网格。
 *
 * 卡片是 2 列固定网格，入口描述在不同语言下长短差异较大（中文 4–14 字，英文/德语/波斯语可达 2–3 行）。
 * 统一规则：
 *  - 宽度：占满各自网格列，窄屏/宽屏一致；
 *  - 高度：基准 [CARD_HEIGHT_BASE] dp 并按系统字体缩放同比放大，保证同行绝对等高且大字号不裁切；
 *  - 全部 10 项工具按场景归为「联机与运维」「诊断与生态」「个性化」三组，配语义柔色图标底托与轻按压反馈。
 */
private const val CARD_HEIGHT_BASE = 104f
private const val TITLE_MAX_LINES = 2
private const val DESC_MAX_LINES = 3

@Composable
fun MoreScreen(
    onAiAgent: () -> Unit = {},
    onNetwork: () -> Unit,
    onBackup: () -> Unit,
    onDiagnostics: () -> Unit,
    onKeepAlive: () -> Unit,
    onAppearance: () -> Unit,
    onCrashReports: () -> Unit,
    onWidgetSettings: () -> Unit,
    onMcp: () -> Unit,
    onWebAdmin: () -> Unit = {},
    onFtp: () -> Unit,
    onAutomation: () -> Unit,
    onFiles: () -> Unit = {}
) {
    // 外观入口描述：启用了主题包（含内置主题包）时展示主题名，默认配色则展示功能摘要。
    val skin = LocalSkin.current
    val appearanceDesc = if (skin.id != "default" && skin.id != "builtin" && skin.name.isNotBlank()) {
        skin.name
    } else {
        stringResource(R.string.more_appearance_desc)
    }

    val skySoft = SkyAccent.copy(alpha = 0.14f)
    val violetSoft = VioletAccent.copy(alpha = 0.14f)
    val amberSoft = Amber.copy(alpha = 0.14f)

    val groups = listOf(
        MoreGroup(
            id = "ops",
            label = stringResource(R.string.more_group_ops),
            entries = listOf(
                MoreEntry(
                    id = "network",
                    title = stringResource(R.string.more_network),
                    description = stringResource(R.string.more_network_desc),
                    icon = Icons.Outlined.Cloud,
                    iconBg = skySoft,
                    iconTint = SkyAccent,
                    onClick = onNetwork
                ),
                MoreEntry(
                    id = "automation",
                    title = stringResource(R.string.more_automation),
                    description = stringResource(R.string.more_automation_desc),
                    icon = Icons.Outlined.Schedule,
                    iconBg = violetSoft,
                    iconTint = VioletAccent,
                    onClick = onAutomation
                ),
                MoreEntry(
                    id = "backup",
                    title = stringResource(R.string.more_backup),
                    description = stringResource(R.string.more_backup_desc),
                    icon = Icons.Outlined.Backup,
                    iconBg = MintSoft,
                    iconTint = Mint,
                    onClick = onBackup
                ),
                MoreEntry(
                    id = "files",
                    title = stringResource(R.string.more_files),
                    description = stringResource(R.string.more_files_desc),
                    icon = Icons.Outlined.Folder,
                    iconBg = IndigoSoft,
                    iconTint = Indigo,
                    onClick = onFiles
                ),
                MoreEntry(
                    id = "ftp",
                    title = stringResource(R.string.more_ftp),
                    description = stringResource(R.string.more_ftp_desc),
                    icon = Icons.Outlined.Storage,
                    iconBg = IndigoSoft,
                    iconTint = Indigo,
                    onClick = onFtp
                ),
                MoreEntry(
                    id = "webadmin",
                    title = "Web 管理面板",
                    description = "局域网与隧道 PIN 安全控制台",
                    icon = Icons.Outlined.Public,
                    iconBg = MintSoft,
                    iconTint = Mint,
                    onClick = onWebAdmin
                )
            )
        ),
        MoreGroup(
            id = "diag",
            label = stringResource(R.string.more_group_diag),
            entries = listOf(
                MoreEntry(
                    id = "diagnostics",
                    title = stringResource(R.string.more_diagnostics),
                    description = stringResource(R.string.more_diagnostics_desc),
                    icon = Icons.Outlined.HealthAndSafety,
                    iconBg = MintSoft,
                    iconTint = Mint,
                    onClick = onDiagnostics
                ),
                MoreEntry(
                    id = "crash",
                    title = stringResource(R.string.more_crash),
                    description = stringResource(R.string.more_crash_desc),
                    icon = Icons.Outlined.Warning,
                    iconBg = CoralSoft,
                    iconTint = Coral,
                    onClick = onCrashReports
                ),
                MoreEntry(
                    id = "keepalive",
                    title = stringResource(R.string.more_keepalive),
                    description = stringResource(R.string.more_keepalive_desc),
                    icon = Icons.Outlined.FavoriteBorder,
                    iconBg = amberSoft,
                    iconTint = Amber,
                    onClick = onKeepAlive
                ),
                MoreEntry(
                    id = "mcp",
                    title = stringResource(R.string.more_mcp),
                    description = stringResource(R.string.more_mcp_desc),
                    icon = Icons.Outlined.SmartToy,
                    iconBg = IndigoSoft,
                    iconTint = Indigo,
                    onClick = onMcp
                )
            )
        ),
        MoreGroup(
            id = "personalize",
            label = stringResource(R.string.more_group_personalize),
            entries = listOf(
                MoreEntry(
                    id = "appearance",
                    title = stringResource(R.string.theme_appearance),
                    description = appearanceDesc,
                    icon = Icons.Outlined.Palette,
                    iconBg = violetSoft,
                    iconTint = VioletAccent,
                    onClick = onAppearance
                ),
                MoreEntry(
                    id = "widgets",
                    title = stringResource(R.string.more_widgets),
                    description = stringResource(R.string.more_widgets_desc),
                    icon = Icons.Outlined.Widgets,
                    iconBg = skySoft,
                    iconTint = SkyAccent,
                    onClick = onWidgetSettings
                )
            )
        )
    )

    // 卡片高度跟随系统字号：dp 不随字体缩放变，纯固定值在大字号下会把文字裁掉。
    val fontScale = LocalDensity.current.fontScale.coerceIn(0.85f, 1.6f)
    val cardHeight = (CARD_HEIGHT_BASE * fontScale).dp
    val totalToolCount = 1 + groups.sumOf { it.entries.size }

    Column(modifier = Modifier.fillMaxSize()) {
        // 仅保留状态栏底色遮挡条：页面标题随内容自然滚走，同时避免文字穿透系统时间/图标
        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .background(com.mineserve.mobile.ui.pageSurface())
                .statusBarsPadding()
        )

        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(
                start = McSpacing.Page,
                end = McSpacing.Page,
                top = 2.dp,
                bottom = 20.dp
            ),
            horizontalArrangement = Arrangement.spacedBy(McSpacing.Row),
            verticalArrangement = Arrangement.spacedBy(McSpacing.Row)
        ) {
            item(key = "more-header", span = { GridItemSpan(2) }) {
                MoreHeader(toolCount = totalToolCount)
            }

            item(key = "ai-agent-featured", span = { GridItemSpan(2) }) {
                AiAgentFeaturedCard(onAiAgent = onAiAgent)
            }

            groups.forEach { group ->
                item(
                    key = "group-${group.id}",
                    span = { GridItemSpan(2) },
                    contentType = { "more-group-label" }
                ) {
                    MoreGroupLabel(group.label)
                }
                items(
                    items = group.entries,
                    key = { it.id },
                    contentType = { "more-entry" }
                ) { entry ->
                    MoreToolTile(entry = entry, height = cardHeight)
                }
            }
        }
    }
}

@Composable
private fun MoreHeader(toolCount: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 4.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "MORE",
                color = Indigo,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.more_more),
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(10.dp))
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, Line)
        ) {
            Text(
                text = stringResource(R.string.more_tools_count, toolCount),
                color = Muted,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun AiAgentFeaturedCard(onAiAgent: () -> Unit) {
    val appContext = LocalContext.current.applicationContext as McApplication
    val aiMgr = remember(appContext) { appContext.aiAgentManager }
    val aiBusy by aiMgr.isBusy.collectAsState()
    val aiApproval by aiMgr.pendingApproval.collectAsState()
    val aiSettings by aiMgr.settings.collectAsState()
    val tickHaptic = rememberTickHaptic()

    val targetAccent = when {
        aiApproval != null -> Coral
        aiBusy -> Mint
        else -> Indigo
    }
    val accentColor by animateColorAsState(
        targetValue = targetAccent,
        animationSpec = tween(durationMillis = McMotion.DurationMedium),
        label = "more-ai-accent"
    )
    val secondaryWash = when {
        aiApproval != null -> Coral.copy(alpha = 0.04f)
        aiBusy -> Indigo.copy(alpha = 0.06f)
        else -> VioletAccent.copy(alpha = 0.05f)
    }

    McSurfaceCard(
        onClick = {
            tickHaptic()
            onAiAgent()
        },
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(pressedScale = 0.985f),
        shape = McShape.Card
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        listOf(
                            accentColor.copy(alpha = 0.11f),
                            secondaryWash,
                            Color.Transparent
                        )
                    )
                )
                .border(
                    width = 1.dp,
                    color = accentColor.copy(alpha = 0.26f),
                    shape = McShape.Card
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.88f))
                        .border(
                            width = 1.dp,
                            color = accentColor.copy(alpha = 0.24f),
                            shape = RoundedCornerShape(14.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_minexa_ai),
                        contentDescription = null,
                        modifier = Modifier.size(38.dp),
                        contentScale = ContentScale.Fit
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Text(
                            stringResource(R.string.ai_agent_title),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        when {
                            aiApproval != null -> StatusDotPill(
                                text = "待确认",
                                color = Coral,
                                pulsing = true
                            )
                            aiBusy -> StatusDotPill(
                                text = "运行中",
                                color = Mint,
                                pulsing = true
                            )
                            aiSettings.permissionMode == AiPermissionMode.FullTrust -> StatusDotPill(
                                text = "完全信任",
                                color = Coral
                            )
                            else -> StatusDotPill(
                                text = "Agent",
                                color = Indigo
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.ai_agent_desc),
                        fontSize = 11.5.sp,
                        color = Muted,
                        lineHeight = 16.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.13f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Outlined.ChevronRight,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun MoreGroupLabel(text: String) {
    Text(
        text = text,
        color = Muted,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.3.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 2.dp, top = 6.dp, bottom = 0.dp)
    )
}

@Composable
private fun MoreToolTile(
    entry: MoreEntry,
    height: Dp
) {
    val haptic = rememberTickHaptic()
    McSurfaceCard(
        onClick = {
            haptic()
            entry.onClick()
        },
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .pressScale(pressedScale = 0.975f),
        shape = McShape.Card
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconBadge(
                    icon = entry.icon,
                    containerColor = entry.iconBg,
                    contentColor = entry.iconTint,
                    size = 30.dp,
                    iconSize = 16.dp,
                    cornerRadius = 10.dp
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = entry.title,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = TITLE_MAX_LINES,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(2.dp))
                Icon(
                    imageVector = Icons.Outlined.ChevronRight,
                    contentDescription = null,
                    tint = Muted.copy(alpha = 0.6f),
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                text = entry.description,
                fontSize = 10.5.sp,
                color = Muted,
                lineHeight = 14.5.sp,
                maxLines = DESC_MAX_LINES,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
