package com.mineserve.mobile.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.R
import com.mineserve.mobile.data.InstalledCore
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.StorageLocation
import com.mineserve.mobile.ui.BackBar
import com.mineserve.mobile.ui.McSurfaceCard
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.pageSurface
import com.mineserve.mobile.ui.theme.Amber
import com.mineserve.mobile.ui.theme.FieldGray
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.LocalSkin
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Muted
import com.mineserve.mobile.ui.theme.pressScale
import com.mineserve.mobile.ui.theme.rememberTickHaptic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private fun coreAccent(core: ServerCore): Color = when (core) {
    ServerCore.Paper, ServerCore.Purpur, ServerCore.Leaves, ServerCore.Leaf,
    ServerCore.Spigot, ServerCore.CraftBukkit -> Color(0xFF3B4C9C)
    ServerCore.Vanilla -> Color(0xFF5B6474)
    ServerCore.Fabric, ServerCore.Forge, ServerCore.NeoForge, ServerCore.Quilt -> Color(0xFF1F8F66)
    ServerCore.Velocity, ServerCore.BungeeCord -> Color(0xFF6355C0)
    ServerCore.PowerNukkitX, ServerCore.PocketMine, ServerCore.Allay, ServerCore.Bds -> Color(0xFFC4493F)
    ServerCore.Unknown -> Color(0xFF6B7385)
}

@Composable
private fun icOkInk(): Color = if (LocalSkin.current.isDark) Color(0xFF8CF0C4) else Color(0xFF1D7F5C)

@Composable
private fun icWarnInk(): Color = if (LocalSkin.current.isDark) Color(0xFFFFB4A8) else Color(0xFFB23A31)

@Composable
private fun icOkTint(): Color = if (LocalSkin.current.isDark) Color(0xFF17382C) else Color(0xFFE7F8F0)

@Composable
private fun icWarnTint(): Color = if (LocalSkin.current.isDark) Color(0xFF3D2424) else Color(0xFFFDEEEC)

/**
 * 已安装核心独立管理页（从「下载」页迁出，统一承接于「服务器管理 › 已安装核心列表」）。
 *
 * 完整保留原有核心管理能力与业务约束：
 * - 进入页面时与磁盘同步（清理已被外部删除的幽灵条目）；
 * - 选用、校验修复（BDS 官方二进制核心隐藏此按钮）、删除（二次确认）；
 * - 服务器运行中禁用删除并给出明确提醒；
 * - 异步统计各实例目录占用大小并提供总览进度条；
 * - 顶部与底部均提供前往「下载」页安装新核心的快捷入口。
 */
@Composable
fun InstalledCoresScreen(
    vm: McViewModel,
    onBack: () -> Unit,
    onGoDownload: () -> Unit
) {
    val context = LocalContext.current
    val config by vm.config.collectAsState()
    val serverState by vm.serverState.collectAsState()
    val versionHints by vm.versionHints.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val haptic = rememberTickHaptic()
    var pendingDeleteCore by remember { mutableStateOf<InstalledCore?>(null) }

    val installed = remember(config.installedCores) {
        config.installedCores.filter { it.location == StorageLocation.Internal }
    }

    LaunchedEffect(Unit) {
        vm.syncInstalledCoresWithDisk()
        vm.scanUnregisteredServers()
    }
    LaunchedEffect(Unit) {
        vm.messageFlow.collectLatest { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        vm.errorFlow.collectLatest { snackbarHostState.showSnackbar(it) }
    }

    // 异步统计各核心目录磁盘占用（不在主线程遍历文件）
    // 实际统一存储目录是 vm.fileManagerRoot（例如 /storage/emulated/0/Minexa/Minecraftserver），
    // 回退 ftpRootDir 以兼容自定义/旧目录布局。
    val dirSizes by produceState<Map<String, Long>>(emptyMap(), installed) {
        value = withContext(Dispatchers.IO) {
            val primaryRoot = vm.fileManagerRoot
            val fallbackRoot = vm.ftpRootDir()
            installed.associate { core ->
                val dir = File(primaryRoot, core.dirName).takeIf { it.exists() }
                    ?: File(fallbackRoot, "servers/${core.dirName}").takeIf { it.exists() }
                    ?: File(fallbackRoot, core.dirName)
                core.dirName to computeDirectorySizeSafe(dir)
            }
        }
    }

    val totalBytes = remember(dirSizes) { dirSizes.values.sum() }
    val running = serverState.isRunning

    Scaffold(
        containerColor = pageSurface(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0.dp)
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            BackBar(
                title = stringResource(R.string.ic_title),
                onBack = onBack,
                trailing = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = IndigoSoft
                        ) {
                            Text(
                                text = stringResource(R.string.ic_count, installed.size),
                                color = Indigo,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                        Surface(
                            onClick = {
                                haptic()
                                onGoDownload()
                            },
                            shape = CircleShape,
                            color = IndigoSoft,
                            border = BorderStroke(1.dp, Indigo.copy(alpha = 0.25f)),
                            modifier = Modifier.pressScale(pressedScale = 0.95f)
                        ) {
                            Text(
                                text = stringResource(R.string.ic_add_core),
                                color = Indigo,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = McSpacing.Page,
                    end = McSpacing.Page,
                    top = 2.dp,
                    bottom = 24.dp
                ),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "header-title") {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.ic_eyebrow),
                            color = Indigo,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        )
                        Text(
                            text = stringResource(R.string.ic_title),
                            color = MaterialTheme.colorScheme.onBackground,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (running) {
                    item(key = "running-banner") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Amber.copy(alpha = 0.14f))
                                .border(1.dp, Amber.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 11.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Outlined.Warning,
                                contentDescription = null,
                                tint = Amber,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.ic_running_banner),
                                color = if (LocalSkin.current.isDark) Color(0xFFFFD089) else Color(0xFF8C5806),
                                fontSize = 11.sp,
                                lineHeight = 15.sp
                            )
                        }
                    }
                }

                if (installed.isEmpty()) {
                    item(key = "empty") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(McShape.Card)
                                .background(FieldGray.copy(alpha = 0.65f))
                                .padding(vertical = 28.dp, horizontal = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                stringResource(R.string.s452),
                                color = Muted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                } else {
                    items(items = installed, key = { "${it.name}:${it.dirName}" }) { core ->
                        InstalledCoreCard(
                            core = core,
                            active = core.name == config.activeCoreName,
                            running = running,
                            sizeBytes = dirSizes[core.dirName],
                            hint = if (core.core == ServerCore.PowerNukkitX) versionHints[core.version] else null,
                            onActivate = {
                                vm.setActiveCore(core.name)
                                scope.launch {
                                    snackbarHostState.showSnackbar(context.getString(R.string.s376, core.name))
                                }
                            },
                            onVerify = { vm.verifyOrRepairCore(core.dirName) },
                            onDelete = { pendingDeleteCore = core }
                        )
                    }

                    if (totalBytes > 0L) {
                        item(key = "storage-summary") {
                            CoreStorageSummaryCard(
                                installed = installed,
                                dirSizes = dirSizes,
                                totalBytes = totalBytes
                            )
                        }
                    }
                }

                item(key = "go-download-footer") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, Line, RoundedCornerShape(14.dp))
                            .clickable {
                                haptic()
                                onGoDownload()
                            }
                            .padding(horizontal = 13.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(R.string.ic_footer_prompt),
                            color = Muted,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResource(R.string.ic_footer_go),
                                color = Indigo,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Icon(
                                Icons.Outlined.ChevronRight,
                                contentDescription = null,
                                tint = Indigo,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    pendingDeleteCore?.let { core ->
        AppDialog(
            onDismissRequest = { pendingDeleteCore = null },
            title = { Text(stringResource(R.string.dl_core_delete_title), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    stringResource(R.string.dl_core_delete_content, core.name),
                    color = Muted,
                    fontSize = 12.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteCore = null
                    vm.deleteCore(core.name)
                }) {
                    Text(stringResource(R.string.s339), color = icWarnInk(), fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteCore = null }) {
                    Text(stringResource(R.string.s402), color = Muted)
                }
            }
        )
    }
}

@Composable
private fun InstalledCoreCard(
    core: InstalledCore,
    active: Boolean,
    running: Boolean,
    sizeBytes: Long?,
    hint: String?,
    onActivate: () -> Unit,
    onVerify: () -> Unit,
    onDelete: () -> Unit
) {
    val accent = coreAccent(core.core)
    val supportedGame = if (core.core == ServerCore.PowerNukkitX) {
        stringResource(R.string.dl_supported_game, hint ?: stringResource(R.string.dl_official_unknown))
    } else {
        ""
    }
    val folderText = stringResource(R.string.dl_folder, core.dirName).let { raw ->
        if (raw.startsWith("·")) " $raw" else raw
    }
    val meta = core.core.displayName + " " + core.version + supportedGame + folderText
    val isDark = isSystemInDarkTheme()
    val borderColor = if (active) icOkInk().copy(alpha = 0.45f) else Line

    McSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        shape = McShape.Card
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (active) Modifier.background(icOkTint().copy(alpha = if (isDark) 0.25f else 0.42f))
                    else Modifier
                )
                .border(1.dp, borderColor, McShape.Card)
                .padding(horizontal = 12.dp, vertical = 11.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(accent.copy(alpha = if (isDark) 0.28f else 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        core.core.displayName.take(1).uppercase(),
                        color = accent,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            core.name,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (active) icOkTint() else FieldGray)
                                .padding(horizontal = 7.dp, vertical = 1.5.dp)
                        ) {
                            Text(
                                text = stringResource(if (active) R.string.s453 else R.string.ic_status_inactive),
                                color = if (active) icOkInk() else Muted,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        meta,
                        color = Muted,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (sizeBytes != null && sizeBytes > 0L) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(FieldGray)
                            .padding(horizontal = 6.dp, vertical = 2.5.dp)
                    ) {
                        Text(
                            text = formatSizeCompact(sizeBytes),
                            color = Muted,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }
                }
            }

            Spacer(Modifier.height(9.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Line.copy(alpha = 0.75f))
            )
            Spacer(Modifier.height(6.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CoreActionChip(
                    icon = if (active) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                    label = when {
                        active && running -> stringResource(R.string.ic_status_running)
                        else -> stringResource(R.string.s455)
                    },
                    tint = if (active) icOkInk() else Indigo,
                    enabled = !active,
                    onClick = onActivate
                )
                // BDS 核心不是单个 JAR，保留原有规则：隐藏校验修复按钮
                if (core.core != ServerCore.Bds) {
                    CoreActionChip(
                        icon = Icons.Outlined.Build,
                        label = stringResource(R.string.dl_core_verify),
                        tint = Indigo,
                        enabled = true,
                        onClick = onVerify
                    )
                } else {
                    Text(
                        text = stringResource(R.string.ic_bds_no_verify),
                        color = Muted,
                        fontSize = 9.5.sp
                    )
                }
                Spacer(Modifier.weight(1f))
                CoreActionChip(
                    icon = Icons.Outlined.DeleteOutline,
                    label = stringResource(R.string.s339),
                    tint = icWarnInk(),
                    enabled = !running,
                    onClick = onDelete
                )
            }

            if (active && running) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.dl_core_delete_running),
                    color = icWarnInk(),
                    fontSize = 9.5.sp
                )
            }
        }
    }
}

@Composable
private fun CoreActionChip(
    icon: ImageVector,
    label: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val ink = if (enabled) tint else tint.copy(alpha = 0.38f)
    Row(
        modifier = Modifier
            .height(32.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (enabled) tint.copy(alpha = 0.09f) else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, color = ink, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun CoreStorageSummaryCard(
    installed: List<InstalledCore>,
    dirSizes: Map<String, Long>,
    totalBytes: Long
) {
    val sortedItems = remember(installed, dirSizes) {
        installed.map { core -> core to (dirSizes[core.dirName] ?: 0L) }
            .filter { it.second > 0L }
            .sortedByDescending { it.second }
    }
    var expandAll by remember { mutableStateOf(false) }

    McSurfaceCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.ic_storage_summary),
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.ic_storage_total, formatSizeCompact(totalBytes), installed.size),
                    color = Muted,
                    fontSize = 10.5.sp,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(CircleShape)
                    .background(FieldGray),
                horizontalArrangement = Arrangement.spacedBy(1.5.dp)
            ) {
                sortedItems.forEach { (core, sz) ->
                    Box(
                        modifier = Modifier
                            .weight((sz.toFloat() / totalBytes.coerceAtLeast(1L).toFloat()).coerceAtLeast(0.02f))
                            .height(8.dp)
                            .background(coreAccent(core.core))
                    )
                }
            }
            if (sortedItems.isNotEmpty()) {
                val visibleItems = if (expandAll || sortedItems.size <= 4) sortedItems else sortedItems.take(4)
                val hiddenItems = if (expandAll || sortedItems.size <= 4) emptyList() else sortedItems.drop(4)
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    visibleItems.forEach { (core, sz) ->
                        val pct = ((sz * 100.0) / totalBytes.coerceAtLeast(1L)).toInt().coerceIn(0, 100)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(coreAccent(core.core))
                                )
                                Text(
                                    text = core.name,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = "${formatSizeCompact(sz)} · $pct%",
                                color = Muted,
                                fontSize = 10.5.sp,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                    }
                    if (hiddenItems.isNotEmpty()) {
                        val otherBytes = hiddenItems.sumOf { it.second }
                        val otherPct = ((otherBytes * 100.0) / totalBytes.coerceAtLeast(1L)).toInt().coerceIn(0, 100)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { expandAll = true }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(Muted.copy(alpha = 0.55f))
                                )
                                Text(
                                    text = "其他 ${hiddenItems.size} 个核心（点击展开）",
                                    color = Indigo,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Text(
                                text = "${formatSizeCompact(otherBytes)} · $otherPct%",
                                color = Muted,
                                fontSize = 10.5.sp,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                    } else if (expandAll && sortedItems.size > 4) {
                        Text(
                            text = "收起明细",
                            color = Indigo,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clickable { expandAll = false }
                                .padding(top = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun computeDirectorySizeSafe(dir: File): Long {
    if (!dir.exists()) return 0L
    if (dir.isFile) return dir.length()
    var sum = 0L
    val stack = ArrayDeque<File>()
    stack.add(dir)
    var visited = 0
    while (stack.isNotEmpty() && visited < 20_000) {
        val current = stack.removeLast()
        visited++
        val children = current.listFiles() ?: continue
        for (c in children) {
            if (java.nio.file.Files.isSymbolicLink(c.toPath())) continue
            if (c.isFile) sum += c.length() else if (c.isDirectory) stack.add(c)
        }
    }
    return sum
}

private fun formatSizeCompact(bytes: Long): String {
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format(Locale.US, "%.2f GB", gb)
        mb >= 1.0 -> String.format(Locale.US, "%.0f MB", mb)
        kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
        else -> "$bytes B"
    }
}
