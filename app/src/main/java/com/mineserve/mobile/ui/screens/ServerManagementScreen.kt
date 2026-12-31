package com.mineserve.mobile.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.R
import com.mineserve.mobile.data.InstalledCore
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.ServerState
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.ui.IconBadge
import com.mineserve.mobile.ui.McSurfaceCard
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.StatusDotPill
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.components.skinTileOverlay
import com.mineserve.mobile.ui.theme.Amber
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
import com.mineserve.mobile.ui.theme.FieldBg
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.McIcon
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class BentoEntry(
    val title: String,
    val description: String,
    val icon: ImageVector,
    val iconBg: Color,
    val iconTint: Color,
    val badgeText: String? = null,
    val onClick: () -> Unit
)

private const val BENTO_HEIGHT_BASE = 128f

@Composable
fun ServerManagementScreen(
    vm: McViewModel,
    onPlugins: () -> Unit,
    onAddons: () -> Unit,
    onProperties: () -> Unit,
    onIcon: () -> Unit,
    onWorlds: () -> Unit,
    onPlayers: () -> Unit = {},
    onInstalledCores: () -> Unit = {},
    onFiles: () -> Unit = {}
) {
    val config by vm.config.collectAsState()
    val state by vm.serverState.collectAsState()
    val serverPort by vm.serverPort.collectAsState()
    val iconVersion by vm.serverIconVersion.collectAsState()
    val active = config.installedCores.firstOrNull { it.name == config.activeCoreName }
    var showEditDialog by remember { mutableStateOf(false) }

    // 进入页面时扫描 servers 目录，自动登记 MT 管理器等外部方式直接复制进来的服务器文件夹
    LaunchedEffect(Unit) { vm.scanUnregisteredServers() }

    // 官方 BDS 的版本要问 Mojang：进页面检测一次（10 分钟内有缓存，不会每次都发请求）。
    // 切换服务器时也重新检测，否则换到另一台 BDS 会沿用上一台的版本结论。
    LaunchedEffect(active?.dirName, active?.core) {
        if (active?.core == ServerCore.Bds) vm.checkBdsCoreUpdate()
    }

    // 异步读取当前服务器 server-icon.png 用于实例档案卡展示
    val iconBitmap by produceState<Bitmap?>(null, active?.dirName, iconVersion) {
        value = null
        value = withContext(Dispatchers.IO) {
            runCatching {
                vm.serverIconFile()?.let { file ->
                    BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                        inSampleSize = 1
                    })
                }
            }.getOrNull()
        }
    }

    val isStarting = state.isRunning && state.runningSinceMs == 0L && !config.skipStartupProgress
    val targetStatusColor = when {
        isStarting -> Amber
        state.isRunning -> Mint
        else -> Muted
    }
    val statusColor by animateColorAsState(
        targetValue = targetStatusColor,
        animationSpec = tween(durationMillis = McMotion.DurationMedium),
        label = "sm-status-color"
    )
    val statusText = when {
        isStarting -> stringResource(R.string.widget_status_starting)
        state.isRunning -> stringResource(R.string.sm_running)
        else -> stringResource(R.string.sm_not_running)
    }

    val skySoft = SkyAccent.copy(alpha = 0.14f)
    val violetSoft = VioletAccent.copy(alpha = 0.14f)
    val amberSoft = Amber.copy(alpha = 0.14f)

    // 按核心能力动态组装「核心与游玩」高频入口，100% 保留原有分支逻辑
    val coreEntries = buildList {
        if (active != null) {
            val content = active.core.supportsPlugins || active.core.supportsMods
            if (content || !active.core.isBedrock) {
                add(
                    BentoEntry(
                        title = stringResource(if (content) R.string.sm_entry_plugins else R.string.sm_entry_datapacks),
                        description = stringResource(if (content) R.string.sm_entry_plugins_desc else R.string.sm_entry_datapacks_desc),
                        icon = Icons.Outlined.Extension,
                        iconBg = IndigoSoft,
                        iconTint = Indigo,
                        onClick = onPlugins
                    )
                )
            }
            if (active.core.isBedrock) {
                add(
                    BentoEntry(
                        title = stringResource(R.string.sm_entry_addons),
                        description = stringResource(R.string.sm_entry_addons_desc),
                        icon = Icons.Outlined.Extension,
                        iconBg = amberSoft,
                        iconTint = Amber,
                        onClick = onAddons
                    )
                )
            }
        }
        val playersBadge = if (state.isRunning && state.onlinePlayers > 0) {
            stringResource(R.string.sm_players_online_badge, state.onlinePlayers)
        } else {
            null
        }
        add(
            BentoEntry(
                title = stringResource(R.string.sm_entry_players),
                description = stringResource(R.string.sm_entry_players_desc),
                icon = Icons.Outlined.People,
                iconBg = MintSoft,
                iconTint = Mint,
                badgeText = playersBadge,
                onClick = onPlayers
            )
        )
        add(
            BentoEntry(
                title = stringResource(R.string.sm_entry_worlds),
                description = stringResource(R.string.sm_entry_worlds_desc),
                icon = Icons.Outlined.Public,
                iconBg = skySoft,
                iconTint = SkyAccent,
                onClick = onWorlds
            )
        )
        add(
            BentoEntry(
                title = stringResource(R.string.sm_entry_props),
                description = stringResource(R.string.sm_entry_props_desc),
                icon = Icons.Outlined.Tune,
                iconBg = violetSoft,
                iconTint = VioletAccent,
                onClick = onProperties
            )
        )
    }

    val fontScale = LocalDensity.current.fontScale.coerceIn(0.85f, 1.55f)
    val bentoHeight = (BENTO_HEIGHT_BASE * fontScale).dp

    Column(modifier = Modifier.fillMaxSize()) {
        // 仅保留状态栏底色遮挡条：页面标题随内容自然滚走，同时避免文字穿透系统时间/图标
        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .background(com.mineserve.mobile.ui.pageSurface())
                .statusBarsPadding()
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
        ) {
            ServerManagementHeader(
                statusText = statusText,
                statusColor = statusColor,
                pulsing = state.isRunning
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = McSpacing.Page)
                    .padding(top = 2.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(McSpacing.CardGap)
            ) {
            // 同色系「服务器实例档案卡」：采用统一 McSurfaceCard 表面，与概览启动卡明确区隔
            ServerProfileCard(
                active = active,
                state = state,
                serverPort = serverPort,
                iconBitmap = iconBitmap,
                onEditClick = { showEditDialog = true }
            )

            // 已安装核心列表主入口（从「下载」页迁入）：点击进入独立二级页管理选用 / 校验修复 / 删除
            val installedCount = config.installedCores.count {
                it.location == com.mineserve.mobile.data.StorageLocation.Internal
            }
            InstalledCoresEntryCard(
                installedCount = installedCount,
                active = active,
                onClick = onInstalledCores
            )

            // 官方 BDS 的核心版本与在线更新（Java 版核心没有这条通道，故只对 BDS 显示）
            if (active?.core == ServerCore.Bds) {
                BdsCoreCard(vm)
            }

            // ── 核心与游玩（2 列高频 Bento） ─────────────────────────────
            SectionHeaderRow(
                title = stringResource(R.string.sm_group_core),
                meta = stringResource(R.string.sm_items_count, coreEntries.size)
            )
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                coreEntries.chunked(2).forEach { pair ->
                    if (pair.size == 2) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            BentoCard(
                                entry = pair[0],
                                height = bentoHeight,
                                modifier = Modifier.weight(1f)
                            )
                            BentoCard(
                                entry = pair[1],
                                height = bentoHeight,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    } else {
                        BentoWideRowCard(entry = pair[0])
                    }
                }
            }

            // ── 文件与信息（整合文件管理入口，与服务器图标、信息编辑归为一组） ──────────────
            SectionHeaderRow(title = stringResource(R.string.sm_group_files_info))
            TonalSurfaceCard(
                horizontalPadding = 0.dp,
                verticalPadding = 0.dp,
                contentPadding = PaddingValues(0.dp)
            ) {
                GroupedListRow(
                    title = stringResource(R.string.sm_entry_files),
                    description = stringResource(R.string.sm_entry_files_desc),
                    icon = Icons.Outlined.Folder,
                    iconBg = IndigoSoft,
                    iconTint = Indigo,
                    onClick = onFiles
                )
                HorizontalDivider(
                    modifier = Modifier.padding(start = 60.dp, end = 14.dp),
                    thickness = 1.dp,
                    color = Line.copy(alpha = 0.85f)
                )
                GroupedListRow(
                    title = stringResource(R.string.sm_entry_icon),
                    description = stringResource(R.string.sm_entry_icon_desc),
                    icon = Icons.Outlined.Image,
                    iconBg = amberSoft,
                    iconTint = Amber,
                    onClick = onIcon
                )
                if (active != null) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 60.dp, end = 14.dp),
                        thickness = 1.dp,
                        color = Line.copy(alpha = 0.85f)
                    )
                    GroupedListRow(
                        title = stringResource(R.string.sm_entry_info),
                        description = stringResource(R.string.sm_entry_info_desc),
                        icon = Icons.Outlined.Edit,
                        iconBg = CoralSoft,
                        iconTint = Coral,
                        onClick = { showEditDialog = true }
                    )
                }
            }

            if (active?.core?.isBedrock == true) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(CoralSoft.copy(alpha = 0.65f))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = Coral,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = stringResource(R.string.sm_bedrock_icon_note),
                        color = Coral,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }
            }
        }
    }

    if (showEditDialog && active != null) {
        EditServerInfoDialog(
            vm = vm,
            currentName = active.name,
            currentVersion = active.version,
            currentCore = active.core,
            onDismiss = { showEditDialog = false }
        )
    }
}

@Composable
private fun ServerManagementHeader(
    statusText: String,
    statusColor: Color,
    pulsing: Boolean
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = McSpacing.Page)
            .padding(top = 2.dp, bottom = 6.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "SERVER",
                color = Indigo,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.sm_title),
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(10.dp))
        StatusDotPill(
            text = statusText,
            color = statusColor,
            pulsing = pulsing
        )
    }
}

@Composable
private fun InstalledCoresEntryCard(
    installedCount: Int,
    active: InstalledCore?,
    onClick: () -> Unit
) {
    val haptic = rememberTickHaptic()
    val subtitle = if (installedCount > 0 && active != null) {
        val activeLabel = buildString {
            append(active.core.displayName)
            if (active.version.isNotBlank()) {
                append(' ')
                append(active.version)
            }
        }
        stringResource(R.string.sm_entry_installed_cores_sub_active, installedCount, activeLabel)
    } else if (installedCount > 0) {
        stringResource(R.string.ic_count, installedCount)
    } else {
        stringResource(R.string.sm_entry_installed_cores_sub_empty)
    }
    McSurfaceCard(
        onClick = {
            haptic()
            onClick()
        },
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(pressedScale = 0.985f),
        shape = McShape.Card
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            IconBadge(
                icon = Icons.Outlined.Layers,
                containerColor = IndigoSoft,
                contentColor = Indigo,
                size = 36.dp,
                iconSize = 18.dp,
                cornerRadius = 11.dp
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(R.string.sm_entry_installed_cores),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    color = Muted,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                shape = CircleShape,
                color = Indigo
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = stringResource(R.string.sm_entry_installed_cores_manage),
                        color = Color.White,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Icon(
                        imageVector = Icons.Outlined.ChevronRight,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ServerProfileCard(
    active: InstalledCore?,
    state: ServerState,
    serverPort: Int,
    iconBitmap: Bitmap?,
    onEditClick: () -> Unit
) {
    val haptic = rememberTickHaptic()
    McSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        shape = McShape.Card
    ) {
        if (active == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(McSpacing.CardInner),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                IconBadge(
                    icon = Icons.Outlined.Dns,
                    containerColor = CoralSoft,
                    contentColor = Coral,
                    size = 42.dp,
                    iconSize = 20.dp,
                    cornerRadius = 12.dp
                )
                Text(
                    text = stringResource(R.string.sm_select_core_first),
                    color = Coral,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 18.sp
                )
            }
            return@McSurfaceCard
        }

        val coreLabel = buildString {
            append(active.core.displayName)
            if (active.version.isNotBlank()) {
                append(' ')
                append(active.version)
            }
        }
        val editionLabel = if (active.core.isBedrock) "Bedrock" else "Java Edition"
        val onlineText = if (state.isRunning) {
            "${state.onlinePlayers} / ${state.maxPlayers}"
        } else {
            "-- / ${state.maxPlayers}"
        }
        val capabilityText = when {
            active.core.supportsPlugins && active.core.supportsMods -> stringResource(R.string.sm_cap_plugins_mods)
            active.core.supportsPlugins -> stringResource(R.string.sm_cap_plugins)
            active.core.supportsMods -> stringResource(R.string.sm_cap_mods)
            active.core.isBedrock -> stringResource(R.string.sm_cap_addons)
            else -> stringResource(R.string.sm_cap_datapacks)
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                // 服务器图标预览（有 server-icon.png 时真实呈现，否则用统一风格图标占位）
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(13.dp))
                        .background(FieldBg)
                        .border(1.dp, Line, RoundedCornerShape(13.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (iconBitmap != null) {
                        Image(
                            bitmap = iconBitmap.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Dns,
                            contentDescription = null,
                            tint = Indigo,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = active.name,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(IndigoSoft)
                                .padding(horizontal = 6.dp, vertical = 1.5.dp)
                        ) {
                            Text(
                                text = coreLabel,
                                color = Indigo,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "· $editionLabel",
                            color = Muted,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // 轻量「编辑」胶囊按钮：明确表达编辑档案信息，不与启动按钮混淆
                Surface(
                    onClick = {
                        haptic()
                        onEditClick()
                    },
                    shape = CircleShape,
                    color = FieldBg,
                    border = BorderStroke(1.dp, Line),
                    modifier = Modifier.pressScale(pressedScale = 0.95f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Edit,
                            contentDescription = null,
                            tint = Indigo,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = stringResource(R.string.sm_profile_edit),
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }

            // 三格柔和内凹参数槽：在线玩家 / 监听端口 / 扩展能力
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                ProfileSpecCell(
                    label = stringResource(R.string.sm_spec_online),
                    value = onlineText,
                    leadingDotColor = if (state.isRunning) Mint else Muted.copy(alpha = 0.5f),
                    tabular = true,
                    modifier = Modifier.weight(1f)
                )
                ProfileSpecCell(
                    label = stringResource(R.string.sm_spec_port),
                    value = serverPort.toString(),
                    tabular = true,
                    modifier = Modifier.weight(1f)
                )
                ProfileSpecCell(
                    label = stringResource(R.string.sm_spec_ext),
                    value = capabilityText,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun ProfileSpecCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    leadingDotColor: Color? = null,
    tabular: Boolean = false
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(11.dp))
            .background(FieldBg)
            .padding(horizontal = 9.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            color = Muted,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            if (leadingDotColor != null) {
                Box(
                    modifier = Modifier
                        .size(5.5.dp)
                        .clip(CircleShape)
                        .background(leadingDotColor)
                )
            }
            Text(
                text = value,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                style = if (tabular) TextStyle(fontFeatureSettings = "tnum") else TextStyle.Default,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SectionHeaderRow(
    title: String,
    meta: String? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 2.dp, end = 2.dp, top = 6.dp, bottom = 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            color = Muted,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.3.sp
        )
        if (meta != null) {
            Text(
                text = meta,
                color = Muted.copy(alpha = 0.85f),
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun BentoCard(
    entry: BentoEntry,
    height: Dp,
    modifier: Modifier = Modifier
) {
    val haptic = rememberTickHaptic()
    McSurfaceCard(
        onClick = {
            haptic()
            entry.onClick()
        },
        modifier = modifier
            .height(height)
            .pressScale(pressedScale = 0.975f),
        shape = McShape.Card
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                IconBadge(
                    icon = entry.icon,
                    containerColor = entry.iconBg,
                    contentColor = entry.iconTint,
                    size = 38.dp,
                    iconSize = 20.dp,
                    cornerRadius = 12.dp
                )
                if (entry.badgeText != null) {
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MintSoft)
                            .padding(horizontal = 7.dp, vertical = 2.5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(4.5.dp)
                                .clip(CircleShape)
                                .background(Mint)
                        )
                        Text(
                            text = entry.badgeText,
                            color = Mint,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                } else {
                    Icon(
                        imageVector = Icons.Outlined.ChevronRight,
                        contentDescription = null,
                        tint = Muted.copy(alpha = 0.65f),
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = entry.title,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = entry.description,
                    color = Muted,
                    fontSize = 10.5.sp,
                    lineHeight = 14.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun BentoWideRowCard(entry: BentoEntry) {
    val haptic = rememberTickHaptic()
    McSurfaceCard(
        onClick = {
            haptic()
            entry.onClick()
        },
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(pressedScale = 0.985f),
        shape = McShape.Card
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            IconBadge(
                icon = entry.icon,
                containerColor = entry.iconBg,
                contentColor = entry.iconTint,
                size = 38.dp,
                iconSize = 20.dp,
                cornerRadius = 12.dp
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = entry.title,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = entry.description,
                    color = Muted,
                    fontSize = 10.5.sp,
                    lineHeight = 14.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = Muted.copy(alpha = 0.7f),
                modifier = Modifier.size(McIcon.Action)
            )
        }
    }
}

@Composable
private fun GroupedListRow(
    title: String,
    description: String,
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color,
    onClick: () -> Unit
) {
    val haptic = rememberTickHaptic()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(pressedScale = 0.985f)
            .clickable(role = Role.Button, onClick = {
                haptic()
                onClick()
            })
            .padding(horizontal = 13.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        IconBadge(
            icon = icon,
            containerColor = iconBg,
            contentColor = iconTint,
            size = 36.dp,
            iconSize = 18.dp,
            cornerRadius = 11.dp
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = description,
                color = Muted,
                fontSize = 10.5.sp,
                lineHeight = 14.5.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = Muted.copy(alpha = 0.7f),
            modifier = Modifier.size(McIcon.Action)
        )
    }
}

@Composable
private fun EditServerInfoDialog(
    vm: McViewModel,
    currentName: String,
    currentVersion: String,
    currentCore: ServerCore,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(currentName) }
    var version by remember { mutableStateOf(currentVersion) }
    var selectedCore by remember { mutableStateOf(currentCore) }
    var coreMenuExpanded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sm_dlg_title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.sm_dlg_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().skinTileOverlay(SkinTileSlots.INPUT_FIELD, McShape.Row)
                )
                OutlinedTextField(
                    value = version,
                    onValueChange = { version = it },
                    label = { Text(stringResource(R.string.sm_dlg_version)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().skinTileOverlay(SkinTileSlots.INPUT_FIELD, McShape.Row)
                )
                OutlinedTextField(
                    value = selectedCore.displayName,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(stringResource(R.string.sm_dlg_core)) },
                    trailingIcon = {
                        androidx.compose.material3.IconButton(onClick = { coreMenuExpanded = !coreMenuExpanded }) {
                            Icon(
                                if (coreMenuExpanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                                contentDescription = null
                            )
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().skinTileOverlay(SkinTileSlots.INPUT_FIELD, McShape.Row)
                )
                androidx.compose.material3.DropdownMenu(
                    expanded = coreMenuExpanded,
                    onDismissRequest = { coreMenuExpanded = false }
                ) {
                    ServerCore.values().forEach { core ->
                        androidx.compose.material3.DropdownMenuItem(
                            text = {
                                Text(
                                    core.displayName + if (core == currentCore) stringResource(R.string.sm_core_current) else "",
                                    fontWeight = if (core == selectedCore) FontWeight.SemiBold else FontWeight.Normal
                                )
                            },
                            onClick = {
                                selectedCore = core
                                coreMenuExpanded = false
                            }
                        )
                    }
                }
                Text(
                    stringResource(R.string.sm_dlg_name_note),
                    color = Coral,
                    fontSize = 11.sp
                )
                if (selectedCore != currentCore) {
                    Text(
                        stringResource(R.string.sm_dlg_core_note),
                        color = Coral,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                error?.let {
                    Text(it, color = Coral, fontSize = 11.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val problem = vm.updateServerDisplayInfo(currentName, name, version, selectedCore)
                if (problem == null) onDismiss() else error = problem
            }) { Text(stringResource(R.string.s328), color = Indigo, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.s402)) }
        }
    )
}
