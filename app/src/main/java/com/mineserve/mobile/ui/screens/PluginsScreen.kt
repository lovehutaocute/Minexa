package com.mineserve.mobile.ui.screens

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import com.mineserve.mobile.ui.components.rememberSafeLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SystemUpdateAlt
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.R
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.server.PluginManager
import com.mineserve.mobile.ui.AnimatedCardVisibility
import com.mineserve.mobile.ui.CardHeaderRow
import com.mineserve.mobile.ui.EmptyHint
import com.mineserve.mobile.ui.IconBadge
import com.mineserve.mobile.ui.McSwitch
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.SegmentedTabs
import com.mineserve.mobile.ui.SmoothProgressBar
import com.mineserve.mobile.ui.StatusDotPill
import com.mineserve.mobile.ui.SubPageTopHeader
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.components.skinButtonColors
import com.mineserve.mobile.ui.components.skinContainerColor
import com.mineserve.mobile.ui.components.skinTileOverlay
import com.mineserve.mobile.ui.pageSurface
import com.mineserve.mobile.ui.preview.PreviewPane
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
import com.mineserve.mobile.ui.theme.FieldGray
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Ink
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.McIcon
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.MintSoft
import com.mineserve.mobile.ui.theme.Muted
import com.mineserve.mobile.ui.theme.pressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class PluginTab(val labelRes: Int) { Installed(R.string.s735), Upload(R.string.s736) }

/**
 * 内容分类：插件 / 模组 / 数据包 / 资源包，按核心能力屏蔽不支持的项。
 *
 * 后两项只对 Java 版存在（世界级数据包 + 单个外部资源包）；基岩版走「附加包」独立页面，
 * 因为它的行为包/资源包是**多包 + 世界级登记**，与 Java 的单资源包根本不是一套模型。
 */
private enum class ResourceType(val labelRes: Int) {
    Plugin(R.string.s737),
    Mod(R.string.s738),
    DataPack(R.string.jv_datapacks_title),
    ResourcePack(R.string.jv_rp_title);

    /** 只有插件/模组才有"已安装 / 本地上传"与热重载这层。 */
    val hasSubTabs: Boolean get() = this == Plugin || this == Mod
}

/** 插件资源站点（点击跳转官网） */
private data class PluginSite(val nameRes: Int, val descRes: Int, val url: String)

private val pluginSites = listOf(
    PluginSite(
        R.string.plx_site_spigot,
        R.string.s739,
        "https://www.spigotmc.org/resources/"
    ),
    PluginSite(
        R.string.plx_site_hangar,
        R.string.s741,
        "https://hangar.papermc.io/"
    ),
    PluginSite(
        R.string.plx_site_modrinth,
        R.string.s742,
        "https://modrinth.com/plugins"
    ),
    PluginSite(
        R.string.plx_site_builtbybit,
        R.string.s744,
        "https://builtbybit.com"
    ),
    PluginSite(
        R.string.plx_site_curseforge,
        R.string.s746,
        "https://www.curseforge.com/minecraft/bukkit-plugins"
    )
)

private enum class InstalledFilter(val labelRes: Int) {
    All(R.string.s747),
    Enabled(R.string.s748),
    Disabled(R.string.s749),
    Local(R.string.s127)
}

/**
 * 模组与插件管理页（统一现代卡片布局，保持所有原有功能不变）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PluginsScreen(vm: McViewModel) {
    val context = LocalContext.current
    val config by vm.config.collectAsState()
    val isBootstrapped by vm.isBootstrapped.collectAsState()
    val installedPlugins by vm.installedPlugins.collectAsState()
    val mods by vm.mods.collectAsState()
    val modrinthResults by vm.modrinthResults.collectAsState()
    val modrinthLoaders by vm.modrinthLoaders.collectAsState()
    val modrinthGameVersions by vm.modrinthGameVersions.collectAsState()
    val selectedModVersion by vm.selectedModVersion.collectAsState()
    val pluginModrinthResults by vm.pluginModrinthResults.collectAsState()
    val pluginModrinthLoaders by vm.pluginModrinthLoaders.collectAsState()
    val selectedPluginVersion by vm.selectedPluginVersion.collectAsState()
    val isLoadingMoreMods by vm.isLoadingMoreMods.collectAsState()
    val isLoadingMorePlugins by vm.isLoadingMorePlugins.collectAsState()
    val downloadProgress by vm.pluginDownloadProgress.collectAsState()
    val optPackProgress by vm.optPackProgress.collectAsState()
    val optPackLastResult by vm.optPackLastResult.collectAsState()
    val modsNeedRestart by vm.modsNeedRestart.collectAsState()
    val isCheckingUpdates by vm.isCheckingUpdates.collectAsState()
    val addonUpdates by vm.addonUpdates.collectAsState()
    val updatingAddons by vm.updatingAddons.collectAsState()
    val batchUpdateProgress by vm.batchUpdateProgress.collectAsState()
    val lastUpdateBatch by vm.lastUpdateBatch.collectAsState()
    val serverState by vm.serverState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showRollbackDialog by remember { mutableStateOf(false) }

    // 全局安装/下载进度对话框（精选插件、Modrinth、自定义 URL 统一反馈）
    val installingEntry = downloadProgress.entries.firstOrNull()
    if (installingEntry != null) {
        val p = installingEntry.value
        val pct = if (p.totalBytes > 0) ((p.downloadedBytes.toFloat() / p.totalBytes).coerceIn(0f, 1f) * 100).toInt() else -1
        AppDialog(
            onDismissRequest = {},
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Outlined.Download, IndigoSoft, Indigo, size = 32.dp, iconSize = 18.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.ui_installing), fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    Text(
                        p.pluginId,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(12.dp))
                    if (p.totalBytes > 0) {
                        SmoothProgressBar(
                            progress = (p.downloadedBytes.toFloat() / p.totalBytes).coerceIn(0f, 1f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp),
                            color = Indigo
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "${formatBytes(p.downloadedBytes)} / ${formatBytes(p.totalBytes)} · ${p.speedBytesPerSec / 1024} KB/s",
                                fontSize = 11.5.sp,
                                color = Muted
                            )
                            Text("$pct%", fontSize = 11.5.sp, color = Indigo, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(22.dp),
                                color = Indigo,
                                strokeWidth = 2.5.dp
                            )
                            Text(
                                "${formatBytes(p.downloadedBytes)} · ${p.speedBytesPerSec / 1024} KB/s",
                                fontSize = 12.sp,
                                color = Muted
                            )
                        }
                    }
                }
            },
            confirmButton = {}
        )
    }

    var activeTab by remember { mutableStateOf(PluginTab.Installed) }
    var pendingDelete by remember { mutableStateOf<PluginManager.InstalledPlugin?>(null) }
    var pendingModDelete by remember { mutableStateOf<PluginManager.ModEntry?>(null) }
    var detailPlugin by remember { mutableStateOf<PluginManager.InstalledPlugin?>(null) }

    // 进入页面或核心切换时自动刷新
    LaunchedEffect(isBootstrapped, config.activeCoreName) {
        vm.clearAddonUpdates()
        vm.clearOptPackResult()
        vm.dismissModsRestartHint()
        if (isBootstrapped && config.activeCoreName != null) {
            vm.refreshInstalledPlugins()
        }
    }
    LaunchedEffect(Unit) {
        vm.errorFlow.collectLatest { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        vm.messageFlow.collectLatest { snackbarHostState.showSnackbar(it) }
    }

    val activeCore = config.installedCores.find { it.name == config.activeCoreName }
    val coreType = activeCore?.core ?: config.selectedCore
    val isPowerNukkitX = coreType == ServerCore.PowerNukkitX
    val availableTypes = buildList {
        if (coreType.supportsPlugins) add(ResourceType.Plugin)
        if (coreType.supportsMods) add(ResourceType.Mod)
        if (!coreType.isBedrock && coreType != ServerCore.Unknown) {
            add(ResourceType.DataPack)
            add(ResourceType.ResourcePack)
        }
    }
    var resourceType by remember { mutableStateOf(ResourceType.Plugin) }
    LaunchedEffect(coreType) {
        resourceType = availableTypes.firstOrNull() ?: ResourceType.Plugin
    }
    LaunchedEffect(isBootstrapped, config.activeCoreName, resourceType) {
        if (isBootstrapped && config.activeCoreName != null && resourceType == ResourceType.Mod) {
            vm.refreshMods()
            vm.loadModrinthLoaders()
            vm.loadModrinthGameVersions()
        }
    }
    LaunchedEffect(isBootstrapped, config.activeCoreName, resourceType) {
        if (isBootstrapped && config.activeCoreName != null &&
            (resourceType == ResourceType.DataPack || resourceType == ResourceType.ResourcePack)
        ) {
            vm.loadJavaAddons()
        }
    }
    LaunchedEffect(isBootstrapped, config.activeCoreName, resourceType) {
        if (isBootstrapped && config.activeCoreName != null && resourceType == ResourceType.Plugin) {
            vm.loadPluginModrinthLoaders()
            vm.loadPluginModrinthVersions()
        }
    }
    val pluginsPath = vm.currentPluginsPath()
    val isServerRunning = serverState.isRunning
    val pluginConflicts = remember(installedPlugins) { vm.detectPluginConflicts(installedPlugins) }

    val refreshCurrentContent: () -> Unit = {
        if (activeCore != null) {
            val feedback = when (resourceType) {
                ResourceType.Plugin -> {
                    vm.refreshInstalledPlugins()
                    context.getString(R.string.s752)
                }
                ResourceType.Mod -> {
                    vm.refreshMods()
                    "${context.getString(R.string.s738)} · ${context.getString(R.string.s333)}"
                }
                ResourceType.DataPack, ResourceType.ResourcePack -> {
                    vm.loadJavaAddons()
                    "${context.getString(resourceType.labelRes)} · ${context.getString(R.string.s333)}"
                }
            }
            scope.launch { snackbarHostState.showSnackbar(feedback) }
        } else {
            scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.s753)) }
        }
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
        ) {
            // ── 统一二级页固定页头（避让悬浮返回键与状态栏，不随列表滚走） ──
            SubPageTopHeader(
                title = stringResource(
                    if (coreType.supportsPlugins || coreType.supportsMods) R.string.sm_entry_plugins
                    else R.string.plx_title
                ),
                subtitle = activeCore?.let { "${it.name} · ${it.core.displayName} ${it.version}" }
                    ?: stringResource(R.string.s754),
                trailing = {
                    Surface(
                        onClick = refreshCurrentContent,
                        shape = CircleShape,
                        color = IndigoSoft,
                        modifier = Modifier
                            .size(36.dp)
                            .pressScale(0.92f)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Outlined.Refresh,
                                contentDescription = stringResource(R.string.s333),
                                tint = Indigo,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            )

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {

            if (isPowerNukkitX) {
                item(key = "pnx_hint", contentType = "hint") {
                    NoticeBanner(
                        text = stringResource(R.string.pl_pnx_mods_hint),
                        color = Coral,
                        background = CoralSoft,
                        modifier = Modifier.padding(horizontal = McSpacing.Page, vertical = 4.dp)
                    )
                }
            }

            // ── 模组/插件变更后重启生效提示条 ──
            if (modsNeedRestart && isServerRunning && activeCore != null) {
                item(key = "restart_required_banner", contentType = "restart_banner") {
                    TonalSurfaceCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconBadge(Icons.Outlined.PowerSettingsNew, MintSoft, Mint, size = 34.dp, iconSize = 18.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "模组 / 插件已变更",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    "重启服务端后所有新装或更新将立即生效",
                                    fontSize = 11.sp,
                                    color = Muted
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            TextButton(
                                onClick = { vm.dismissModsRestartHint() },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                            ) {
                                Text("稍后", color = Muted, fontSize = 11.5.sp)
                            }
                            Spacer(Modifier.width(2.dp))
                            Button(
                                onClick = { vm.restartServer() },
                                colors = ButtonDefaults.buttonColors(containerColor = Mint),
                                shape = McShape.ControlCompact,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text("重启生效", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            // ── 当前核心状态总览卡 ──
            item(key = "core_status", contentType = "core_status") {
                TonalSurfaceCard {
                    if (activeCore == null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconBadge(Icons.Outlined.WarningAmber, CoralSoft, Coral, size = 34.dp, iconSize = 18.dp)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                stringResource(R.string.s754),
                                color = Coral,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    } else {
                        CardHeaderRow(
                            icon = Icons.Outlined.Extension,
                            iconBg = IndigoSoft,
                            iconTint = Indigo,
                            title = activeCore.name,
                            trailing = {
                                StatusDotPill(
                                    text = stringResource(if (isServerRunning) R.string.sm_running else R.string.sm_not_running),
                                    color = if (isServerRunning) Mint else Muted,
                                    pulsing = isServerRunning
                                )
                            }
                        )
                        Spacer(Modifier.height(8.dp))
                        // 核心信息 + 支持能力胶囊
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            BadgeChip(
                                text = "${activeCore.core.displayName} ${activeCore.version}",
                                color = Indigo,
                                bg = IndigoSoft
                            )
                            if (coreType.supportsPlugins) {
                                val disabledCount = installedPlugins.count { !it.isEnabled }
                                val countLabel = stringResource(R.string.s756, installedPlugins.size) +
                                    if (disabledCount > 0) stringResource(R.string.s757, disabledCount) else ""
                                BadgeChip(text = countLabel, color = Mint, bg = MintSoft)
                                BadgeChip(text = stringResource(R.string.s467), color = Mint, bg = MintSoft)
                            }
                            if (coreType.supportsMods) {
                                BadgeChip(text = "${stringResource(R.string.s828)} ${mods.size}", color = Mint, bg = MintSoft)
                                BadgeChip(text = stringResource(R.string.s469), color = Mint, bg = MintSoft)
                            }
                            if (!coreType.isBedrock && coreType != ServerCore.Unknown) {
                                BadgeChip(text = stringResource(R.string.plx_datapack_supported), color = Indigo, bg = IndigoSoft)
                            }
                        }
                        Spacer(Modifier.height(9.dp))
                        // 目录路径信息条
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(McShape.Small)
                                .background(FieldGray.copy(alpha = 0.7f))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.Folder, null, tint = Muted, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                stringResource(R.string.s755, pluginsPath ?: "--"),
                                color = Muted,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        // 检测到已安装 Geyser 时，展示自动更新控制条
                        val geyserInstalled = remember(activeCore.dirName, installedPlugins.size, mods.size) {
                            vm.hasGeyserInstalled(activeCore.dirName)
                        }
                        if (geyserInstalled) {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(McShape.Small)
                                    .background(IndigoSoft.copy(alpha = 0.55f))
                                    .border(1.dp, Indigo.copy(alpha = 0.22f), McShape.Small)
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Outlined.SystemUpdateAlt, null, tint = Indigo, modifier = Modifier.size(16.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        "启动前自动更新 Geyser",
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        "24h 节流检查，更新前自动备份旧版",
                                        color = Muted,
                                        fontSize = 10.5.sp
                                    )
                                }
                                Text(
                                    "检查更新",
                                    color = Indigo,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { vm.checkGeyserUpdateNow(activeCore.name) }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                                McSwitch(
                                    checked = activeCore.autoUpdateGeyser,
                                    onCheckedChange = { vm.setAutoUpdateGeyser(activeCore.name, it) }
                                )
                            }
                        }
                    }
                }
            }

            // ── 资源类型切换（按核心兼容性屏蔽不支持的分类） ──
            item(key = "resource_type_tabs", contentType = "tabs") {
                if (availableTypes.isEmpty()) {
                    NoticeBanner(
                        text = stringResource(R.string.s758, coreType.displayName),
                        color = Coral,
                        background = CoralSoft,
                        modifier = Modifier.padding(horizontal = McSpacing.Page, vertical = 6.dp)
                    )
                } else {
                    SegmentedTabs(
                        options = availableTypes.map { stringResource(it.labelRes) },
                        selectedIndex = availableTypes.indexOf(resourceType),
                        modifier = Modifier.padding(horizontal = McSpacing.Page, vertical = 5.dp),
                        onSelect = { index -> availableTypes.getOrNull(index)?.let { resourceType = it } }
                    )
                }
            }

            // ── 插件子标签切换栏（已安装 / 本地上传） ──
            if (resourceType == ResourceType.Plugin) {
                item(key = "plugin_sub_tabs", contentType = "tabs") {
                    val tabs = PluginTab.entries
                    SegmentedTabs(
                        options = tabs.map { tab ->
                            val count = if (tab == PluginTab.Installed) installedPlugins.size else 0
                            if (count > 0) "${stringResource(tab.labelRes)} ($count)" else stringResource(tab.labelRes)
                        },
                        selectedIndex = tabs.indexOf(activeTab),
                        modifier = Modifier.padding(horizontal = McSpacing.Page, vertical = 4.dp),
                        onSelect = { index -> tabs.getOrNull(index)?.let { activeTab = it } }
                    )
                }
            }

            // ── 内容区（插件 / 模组 / 数据包 / 资源包 四路分流） ──
            when {
                resourceType == ResourceType.DataPack -> {
                    item(key = "datapacks", contentType = "datapacks") { JavaDataPackTab(vm) }
                }
                resourceType == ResourceType.ResourcePack -> {
                    item(key = "resourcepacks", contentType = "resourcepacks") { JavaResourcePackTab(vm) }
                }
                resourceType == ResourceType.Plugin && activeTab == PluginTab.Installed -> {
                    item(key = "plugins_installed", contentType = "plugins_installed") {
                        val pluginMcVer = activeCore?.version ?: config.mcVersion
                        val pluginLoader = when (coreType) {
                            ServerCore.Purpur -> "purpur"
                            ServerCore.Paper, ServerCore.Leaves, ServerCore.Leaf -> "paper"
                            ServerCore.Velocity -> "velocity"
                            ServerCore.BungeeCord -> "bungeecord"
                            else -> "spigot"
                        }
                        InstalledTab(
                            installed = installedPlugins,
                            conflicts = pluginConflicts,
                            activeCoreExists = activeCore != null,
                            serverRunning = isServerRunning,
                            isCheckingUpdates = isCheckingUpdates,
                            addonUpdates = addonUpdates.filterValues { it.kind == PluginManager.AddonTargetKind.Plugin },
                            updatingAddons = updatingAddons,
                            batchUpdateProgress = batchUpdateProgress,
                            lastUpdateBatch = lastUpdateBatch?.takeIf {
                                it.kind == PluginManager.AddonTargetKind.Plugin && it.dirName == activeCore?.dirName
                            },
                            onCheckUpdates = {
                                vm.checkAddonUpdates(
                                    kind = PluginManager.AddonTargetKind.Plugin,
                                    mcVersion = pluginMcVer,
                                    loader = pluginLoader
                                )
                            },
                            onUpdateSingle = { vm.updateSingleAddon(it) },
                            onUpdateAll = { selected -> vm.updateAllAddons(PluginManager.AddonTargetKind.Plugin, selected) },
                            onRequestRollback = { showRollbackDialog = true },
                            onToggle = { vm.togglePluginEnabled(it.fileName) },
                            onDelete = { pendingDelete = it },
                            onShowDetail = { detailPlugin = it }
                        )
                    }
                }
                resourceType == ResourceType.Plugin -> {
                    item(key = "plugins_upload", contentType = "plugins_upload") {
                        UploadTab(
                            activeCoreExists = activeCore != null,
                            customUrlProgress = vm.customUrlDownloadProgress(),
                            onPickFile = { uri -> vm.installPluginFromUri(uri) },
                            onInstallFromUrl = { url, name -> vm.installPluginFromUrl(url, name) },
                            onGotoInstalled = { activeTab = PluginTab.Installed }
                        )
                    }
                }
                else -> {
                    item(key = "mods_tab", contentType = "mods_tab") {
                        val modMcVer = activeCore?.version ?: config.mcVersion
                        val modLoader = when (coreType) {
                            ServerCore.Fabric -> "fabric"
                            ServerCore.Quilt -> "quilt"
                            ServerCore.NeoForge -> "neoforge"
                            else -> "forge"
                        }
                        ModsTab(
                            mods = mods,
                            curatedMods = vm.curatedMods,
                            activeCoreExists = activeCore != null,
                            coreType = coreType,
                            currentServerVersion = modMcVer,
                            serverRunning = isServerRunning,
                            isCheckingUpdates = isCheckingUpdates,
                            addonUpdates = addonUpdates.filterValues { it.kind == PluginManager.AddonTargetKind.Mod },
                            updatingAddons = updatingAddons,
                            batchUpdateProgress = batchUpdateProgress,
                            lastUpdateBatch = lastUpdateBatch?.takeIf {
                                it.kind == PluginManager.AddonTargetKind.Mod && it.dirName == activeCore?.dirName
                            },
                            optPackProgress = optPackProgress,
                            optPackLastResult = optPackLastResult,
                            onCheckUpdates = {
                                vm.checkAddonUpdates(
                                    kind = PluginManager.AddonTargetKind.Mod,
                                    mcVersion = modMcVer,
                                    loader = modLoader
                                )
                            },
                            onUpdateSingle = { vm.updateSingleAddon(it) },
                            onUpdateAll = { selected -> vm.updateAllAddons(PluginManager.AddonTargetKind.Mod, selected) },
                            onRequestRollback = { showRollbackDialog = true },
                            onInstallOptPack = { slugs -> vm.installMobileOptPack(modMcVer, slugs) },
                            onRetryFailedOptPack = { vm.retryFailedOptPackItems(modMcVer) },
                            modrinthResults = modrinthResults,
                            modrinthLoaders = modrinthLoaders,
                            modrinthGameVersions = modrinthGameVersions,
                            selectedModVersion = selectedModVersion,
                            onSetModVersion = { vm.setSelectedModVersion(it) },
                            onToggle = { vm.toggleModEnabled(it) },
                            onDelete = { pendingModDelete = it },
                            onUpload = { uri -> vm.installModFromUri(uri) },
                            onInstallCurated = { vm.installCuratedMod(it) },
                            onSearchModrinth = { query, loaders, sort, version ->
                                vm.searchModrinthMods(query, loaders, sort, version)
                            },
                            onInstallModrinth = { hit, version -> vm.installModrinthMod(hit, version) },
                            onLoadMoreModrinth = { vm.loadMoreModrinthMods() },
                            isLoadingMore = isLoadingMoreMods
                        )
                    }
                }
            }

            // ── 插件页 Modrinth 资源检索（与模组页统一） ──
            if (resourceType == ResourceType.Plugin) {
                item(key = "plugin_modrinth", contentType = "plugin_modrinth") {
                    ModrinthDiscoveryCard(
                        title = stringResource(R.string.s1068),
                        subtitle = stringResource(R.string.s1069),
                        searchPlaceholder = stringResource(R.string.s1070),
                        results = pluginModrinthResults,
                        loaders = pluginModrinthLoaders,
                        gameVersions = modrinthGameVersions,
                        selectedVersion = selectedPluginVersion,
                        currentServerVersion = activeCore?.version ?: config.mcVersion,
                        expectedLoader = "bukkit",
                        loaderMismatchMessage = { stringResource(R.string.s1071, "bukkit") },
                        onSetVersion = { vm.setSelectedPluginVersion(it) },
                        onSearch = { query, loaders, sort, version ->
                            vm.searchModrinthPlugin(query, loaders, sort, version)
                        },
                        onInstall = { hit, version -> vm.installModrinthPlugin(hit, version) },
                        onLoadMore = { vm.loadMoreModrinthPlugin() },
                        isLoadingMore = isLoadingMorePlugins
                    )
                }
            }

            // ── 底部工具区（仅插件 / 模组显示） ──
            if (resourceType.hasSubTabs) {
                item(key = "reload_card", contentType = "reload_card") {
                    TonalSurfaceCard {
                        CardHeaderRow(
                            icon = Icons.Outlined.PowerSettingsNew,
                            iconBg = if (isServerRunning) MintSoft else FieldGray,
                            iconTint = if (isServerRunning) Mint else Muted,
                            title = stringResource(R.string.s759),
                            trailing = {
                                StatusDotPill(
                                    text = stringResource(if (isServerRunning) R.string.sm_running else R.string.s280),
                                    color = if (isServerRunning) Mint else Muted
                                )
                            }
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            if (isServerRunning) stringResource(R.string.s760) else stringResource(R.string.s761),
                            color = if (isServerRunning) Muted else Coral,
                            fontSize = 11.5.sp,
                            lineHeight = 16.5.sp
                        )
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = {
                                vm.sendCommand("reload")
                                scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.s762)) }
                            },
                            enabled = isServerRunning,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = skinContainerColor(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                                disabledContainerColor = IndigoSoft
                            ),
                            shape = McShape.Control,
                            modifier = Modifier
                                .fillMaxWidth()
                                .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.Control)
                        ) {
                            Icon(Icons.Outlined.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (isServerRunning) stringResource(R.string.s763) else stringResource(R.string.s280),
                                color = if (isServerRunning) Color.White else Muted,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                // 底部配置提示
                item(key = "bottom_hint", contentType = "hint") {
                    Text(
                        stringResource(R.string.s764),
                        color = Muted,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                    )
                }

                // ── 插件资源站点 ──
                item(key = "plugin_sites", contentType = "plugin_sites") {
                    TonalSurfaceCard {
                        CardHeaderRow(
                            icon = Icons.Outlined.Public,
                            iconBg = IndigoSoft,
                            iconTint = Indigo,
                            title = stringResource(R.string.s765)
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            stringResource(R.string.s766),
                            color = Muted,
                            fontSize = 11.sp
                        )
                        Spacer(Modifier.height(10.dp))
                        val siteContext = LocalContext.current
                        Column {
                            pluginSites.forEachIndexed { idx, site ->
                                if (idx > 0) {
                                    HorizontalDivider(color = Line.copy(alpha = 0.55f))
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(McShape.Small)
                                        .clickable {
                                            runCatching {
                                                siteContext.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(site.url)))
                                            }
                                        }
                                        .padding(vertical = 10.dp, horizontal = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            stringResource(site.nameRes),
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            stringResource(site.descRes),
                                            color = Muted,
                                            fontSize = 11.sp,
                                            lineHeight = 15.5.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(IndigoSoft),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Outlined.OpenInNew,
                                            contentDescription = stringResource(R.string.s767),
                                            tint = Indigo,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        }
    }

    // 删除确认对话框（含数据目录清理选项）
    pendingDelete?.let { plugin ->
        DeletePluginDialog(
            plugin = plugin,
            onConfirm = { alsoRemoveData ->
                vm.deletePlugin(plugin.fileName, alsoRemoveData)
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null }
        )
    }

    // 模组删除确认对话框
    pendingModDelete?.let { mod ->
        AppDialog(
            onDismissRequest = { pendingModDelete = null },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Outlined.Delete, CoralSoft, Coral, size = 32.dp, iconSize = 18.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(R.string.s768), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            },
            text = {
                Text(
                    stringResource(R.string.s769, mod.baseName),
                    color = Muted,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        vm.deleteMod(mod.fileName)
                        pendingModDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Coral),
                    shape = McShape.ControlCompact
                ) {
                    Text(stringResource(R.string.s339), color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingModDelete = null }) {
                    Text(stringResource(R.string.s402), color = Muted)
                }
            }
        )
    }

    // 插件详情对话框
    detailPlugin?.let { plugin ->
        PluginDetailDialog(
            plugin = plugin,
            onDismiss = { detailPlugin = null }
        )
    }

    // 一键回滚上次模组/插件更新确认对话框
    if (showRollbackDialog && lastUpdateBatch != null) {
        val batch = lastUpdateBatch!!
        AppDialog(
            onDismissRequest = { showRollbackDialog = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconBadge(Icons.Outlined.History, CoralSoft, Coral, size = 32.dp, iconSize = 18.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("回滚上次更新？", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "将把以下 ${batch.entries.size} 项从备份批次 ${batch.batchTag} 还原为更新前文件，并移除刚安装的新版本：",
                        color = Muted,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp
                    )
                    batch.entries.take(6).forEach { e ->
                        Text(
                            "• ${e.oldFileName}",
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (batch.entries.size > 6) {
                        Text("… 以及其余 ${batch.entries.size - 6} 项", fontSize = 11.sp, color = Muted)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRollbackDialog = false
                        vm.rollbackLastAddonUpdate()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Coral),
                    shape = McShape.ControlCompact
                ) {
                    Text("确认回滚", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRollbackDialog = false }) {
                    Text(stringResource(R.string.s402), color = Muted)
                }
            }
        )
    }
}

// ── 已安装插件标签 ───────────────────────────────────────────────────

@Composable
private fun InstalledTab(
    installed: List<PluginManager.InstalledPlugin>,
    conflicts: List<String>,
    activeCoreExists: Boolean,
    serverRunning: Boolean,
    isCheckingUpdates: Boolean,
    addonUpdates: Map<String, PluginManager.AddonUpdateItem>,
    updatingAddons: Set<String>,
    batchUpdateProgress: Pair<Int, Int>?,
    lastUpdateBatch: PluginManager.AddonBackupBatch?,
    onCheckUpdates: () -> Unit,
    onUpdateSingle: (PluginManager.AddonUpdateItem) -> Unit,
    onUpdateAll: (Set<String>) -> Unit,
    onRequestRollback: () -> Unit,
    onToggle: (PluginManager.InstalledPlugin) -> Unit,
    onDelete: (PluginManager.InstalledPlugin) -> Unit,
    onShowDetail: (PluginManager.InstalledPlugin) -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf(InstalledFilter.All) }

    TonalSurfaceCard {
        CardHeaderRow(
            icon = Icons.Outlined.Extension,
            iconBg = IndigoSoft,
            iconTint = Indigo,
            title = stringResource(R.string.s390),
            trailing = if (installed.isNotEmpty()) {
                {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CheckUpdatesButton(
                            isChecking = isCheckingUpdates,
                            enabled = activeCoreExists && !isCheckingUpdates && batchUpdateProgress == null,
                            onClick = onCheckUpdates
                        )
                        StatusDotPill(
                            text = "${installed.count { it.isEnabled }}/${installed.size}",
                            color = Indigo,
                            showDot = false
                        )
                    }
                }
            } else null
        )

        if (installed.isNotEmpty()) {
            AddonUpdatesPanel(
                updates = addonUpdates.values.filter { it.hasUpdate },
                updatingAddons = updatingAddons,
                batchUpdateProgress = batchUpdateProgress,
                lastUpdateBatch = lastUpdateBatch,
                onUpdateSingle = onUpdateSingle,
                onUpdateSelected = onUpdateAll,
                onRequestRollback = onRequestRollback
            )
        }

        if (!activeCoreExists) {
            Spacer(Modifier.height(6.dp))
            EmptyHint(icon = Icons.Outlined.Extension, text = stringResource(R.string.s770))
            return@TonalSurfaceCard
        }
        if (installed.isEmpty()) {
            Spacer(Modifier.height(6.dp))
            EmptyHint(icon = Icons.Outlined.Extension, text = stringResource(R.string.s771))
            return@TonalSurfaceCard
        }

        // 服务端运行中禁止启用/禁用或删除插件
        if (serverRunning) {
            Spacer(Modifier.height(10.dp))
            NoticeBanner(
                text = stringResource(R.string.pl_running_block),
                color = Coral,
                background = CoralSoft
            )
        }

        // 插件冲突警告
        if (conflicts.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(McShape.Row)
                    .background(CoralSoft.copy(alpha = 0.7f))
                    .border(1.dp, Coral.copy(alpha = 0.35f), McShape.Row)
                    .padding(11.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.WarningAmber, null, tint = Coral, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(R.string.pl_conflict_title),
                        color = Coral,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.height(4.dp))
                conflicts.forEach { c ->
                    Text("• $c", color = Coral, fontSize = 11.sp, lineHeight = 15.5.sp)
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        // 紧凑搜索框
        CompactSearchBar(
            query = searchQuery,
            onQueryChange = { searchQuery = it },
            placeholder = stringResource(R.string.s772)
        )

        Spacer(Modifier.height(9.dp))

        val filterCounts = remember(installed) {
            mapOf(
                InstalledFilter.All to installed.size,
                InstalledFilter.Enabled to installed.count { it.isEnabled },
                InstalledFilter.Disabled to installed.count { !it.isEnabled },
                InstalledFilter.Local to installed.count { it.sourceTag == "本地" }
            )
        }

        // 筛选胶囊条（水平可滚，避免窄屏挤折行）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            InstalledFilter.entries.forEach { filter ->
                val count = filterCounts[filter] ?: 0
                val selected = activeFilter == filter
                Surface(
                    onClick = { activeFilter = filter },
                    shape = McShape.Circle,
                    color = if (selected) Indigo else FieldGray,
                    modifier = Modifier.pressScale(0.95f)
                ) {
                    Text(
                        "${stringResource(filter.labelRes)} $count",
                        color = if (selected) Color.White else Muted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        val filtered = remember(installed, activeFilter, searchQuery) {
            installed.filter { p ->
                (activeFilter == InstalledFilter.All ||
                    (activeFilter == InstalledFilter.Enabled && p.isEnabled) ||
                    (activeFilter == InstalledFilter.Disabled && !p.isEnabled) ||
                    (activeFilter == InstalledFilter.Local && p.sourceTag == "本地")) &&
                    (searchQuery.isBlank() || p.baseName.contains(searchQuery, ignoreCase = true) ||
                        (p.meta?.name?.contains(searchQuery, ignoreCase = true) == true))
            }
        }

        if (filtered.isEmpty()) {
            EmptyHint(icon = Icons.Outlined.Extension, text = stringResource(R.string.s773))
            return@TonalSurfaceCard
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            filtered.forEach { p ->
                key(p.fileName) {
                    InstalledPluginRow(
                        plugin = p,
                        enabled = !serverRunning,
                        onToggle = { onToggle(p) },
                        onDelete = { onDelete(p) },
                        onShowDetail = { onShowDetail(p) }
                    )
                }
            }
        }
    }
}

@Composable
private fun InstalledPluginRow(
    plugin: PluginManager.InstalledPlugin,
    enabled: Boolean,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
    onShowDetail: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .pressScale(0.99f)
            .clickable { onShowDetail() },
        shape = McShape.Row,
        color = if (plugin.isEnabled) {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        } else {
            FieldGray.copy(alpha = 0.35f)
        },
        border = BorderStroke(
            1.dp,
            if (plugin.isEnabled) Line.copy(alpha = 0.65f) else Coral.copy(alpha = 0.22f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 11.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (plugin.isEnabled) Indigo else Muted.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    plugin.baseName.take(2).uppercase(),
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        plugin.meta?.name ?: plugin.baseName,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (plugin.isEnabled) MaterialTheme.colorScheme.onSurface else Muted,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (!plugin.meta?.version.isNullOrBlank()) {
                        Surface(color = IndigoSoft, shape = RoundedCornerShape(6.dp)) {
                            Text(
                                "v${plugin.meta!!.version}",
                                color = Indigo,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
                val metaLine = buildString {
                    append(plugin.sizeText)
                    append(" · ")
                    append(plugin.lastModifiedText)
                    append(" · ")
                    append(plugin.sourceTag)
                    if (!plugin.isEnabled) append(stringResource(R.string.pl_disabled_suffix))
                }
                Text(
                    metaLine,
                    color = Muted,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(McShape.Small)
                    .clickable { onShowDetail() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Outlined.Info,
                    contentDescription = stringResource(R.string.s734),
                    tint = Muted,
                    modifier = Modifier.size(16.dp)
                )
            }
            McSwitch(
                checked = plugin.isEnabled,
                onCheckedChange = { onToggle() },
                enabled = enabled,
                modifier = Modifier.scale(0.84f)
            )
            Spacer(Modifier.width(2.dp))
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(McShape.Small)
                    .background(CoralSoft.copy(alpha = if (enabled) 0.85f else 0.4f))
                    .clickable(enabled = enabled) { onDelete() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Outlined.Delete,
                    contentDescription = stringResource(R.string.s339),
                    tint = if (enabled) Coral else Coral.copy(alpha = 0.45f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

// ── 本地上传标签 ────────────────────────────────────────────────────

@Composable
private fun UploadTab(
    activeCoreExists: Boolean,
    customUrlProgress: McViewModel.PluginDownloadProgress?,
    onPickFile: (Uri) -> Unit,
    onInstallFromUrl: (String, String) -> Unit,
    onGotoInstalled: () -> Unit
) {
    val filePickerLauncher = rememberSafeLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) onPickFile(uri)
    }

    var customUrl by remember { mutableStateOf("") }
    var customName by remember { mutableStateOf("") }

    TonalSurfaceCard {
        CardHeaderRow(
            icon = Icons.Outlined.CloudUpload,
            iconBg = IndigoSoft,
            iconTint = Indigo,
            title = stringResource(R.string.s792)
        )
        if (!activeCoreExists) {
            Spacer(Modifier.height(6.dp))
            EmptyHint(icon = Icons.Outlined.Extension, text = stringResource(R.string.s770))
            return@TonalSurfaceCard
        }
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.s793), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        Spacer(Modifier.height(3.dp))
        Text(stringResource(R.string.s794), color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
        Spacer(Modifier.height(14.dp))

        // 本地上传触发区
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(0.985f)
                .clip(McShape.Card)
                .background(IndigoSoft.copy(alpha = 0.55f))
                .border(width = 1.2.dp, color = Indigo.copy(alpha = 0.45f), shape = McShape.Card)
                .clickable {
                    filePickerLauncher.launch(arrayOf("application/java-archive", "application/octet-stream", "*/*"))
                }
                .padding(vertical = 22.dp, horizontal = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                IconBadge(
                    icon = Icons.Outlined.CloudUpload,
                    containerColor = Indigo,
                    contentColor = Color.White,
                    size = 44.dp,
                    iconSize = 22.dp,
                    cornerRadius = 14.dp
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    stringResource(R.string.s795),
                    color = Indigo,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(3.dp))
                Text(stringResource(R.string.s796), color = Muted, fontSize = 11.sp)
            }
        }

        Spacer(Modifier.height(18.dp))

        // 分隔线
        Row(verticalAlignment = Alignment.CenterVertically) {
            HorizontalDivider(Modifier.weight(1f), color = Line.copy(alpha = 0.7f))
            Text(
                stringResource(R.string.s797),
                color = Muted,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 12.dp)
            )
            HorizontalDivider(Modifier.weight(1f), color = Line.copy(alpha = 0.7f))
        }

        Spacer(Modifier.height(16.dp))

        // 自定义 URL 下载区
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(Icons.Outlined.Link, IndigoSoft, Indigo, size = 26.dp, iconSize = 14.dp, cornerRadius = 8.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.s798),
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(stringResource(R.string.s799), color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
        Spacer(Modifier.height(10.dp))

        OutlinedTextField(
            value = customUrl,
            onValueChange = { customUrl = it },
            label = { Text(stringResource(R.string.s800), fontSize = 12.sp) },
            leadingIcon = { Icon(Icons.Outlined.Link, contentDescription = null, modifier = Modifier.size(16.dp)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .skinTileOverlay(SkinTileSlots.INPUT_FIELD, McShape.ControlCompact),
            shape = McShape.ControlCompact,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = customName,
            onValueChange = { customName = it },
            label = { Text(stringResource(R.string.s801), fontSize = 12.sp) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .skinTileOverlay(SkinTileSlots.INPUT_FIELD, McShape.ControlCompact),
            shape = McShape.ControlCompact
        )

        if (customUrlProgress != null) {
            Spacer(Modifier.height(10.dp))
            SmoothProgressBar(
                progress = customUrlProgress.percent / 100f,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = Mint,
                trackColor = IndigoSoft
            )
            Spacer(Modifier.height(5.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("${customUrlProgress.percent}%", color = Indigo, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(customUrlProgress.speedText, color = Muted, fontSize = 11.sp)
            }
        }

        Spacer(Modifier.height(12.dp))
        Button(
            onClick = { onInstallFromUrl(customUrl.trim(), customName.trim()) },
            enabled = customUrl.isNotBlank() && customName.isNotBlank() && customUrlProgress == null,
            colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
            shape = McShape.ControlCompact,
            modifier = Modifier
                .fillMaxWidth()
                .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact)
        ) {
            Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.s486), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
        }

        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = onGotoInstalled,
            shape = McShape.ControlCompact,
            border = BorderStroke(1.dp, Line),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.s802), color = Indigo, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

// ── 对话框组件 ──────────────────────────────────────────────────────

@Composable
private fun DeletePluginDialog(
    plugin: PluginManager.InstalledPlugin,
    onConfirm: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var alsoRemoveData by remember { mutableStateOf(true) }
    AppDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Outlined.Delete, CoralSoft, Coral, size = 32.dp, iconSize = 18.dp)
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.s803), fontWeight = FontWeight.Bold, fontSize = 16.sp)
            }
        },
        text = {
            Column {
                Text(stringResource(R.string.s804), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(McShape.Row)
                        .background(FieldGray.copy(alpha = 0.65f))
                        .padding(10.dp)
                ) {
                    Text(
                        plugin.fileName,
                        color = Indigo,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        stringResource(R.string.s805, plugin.sizeText, plugin.lastModifiedText),
                        color = Muted,
                        fontSize = 11.sp
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.s806), color = Coral, fontSize = 11.sp, lineHeight = 16.sp)
                Spacer(Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(McShape.Row)
                        .background(FieldGray.copy(alpha = 0.45f))
                        .clickable { alsoRemoveData = !alsoRemoveData }
                        .padding(end = 10.dp, top = 4.dp, bottom = 4.dp)
                ) {
                    Checkbox(
                        checked = alsoRemoveData,
                        onCheckedChange = { alsoRemoveData = it }
                    )
                    Column {
                        Text(stringResource(R.string.s807), fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                        Text(
                            if (plugin.meta?.name != null)
                                stringResource(R.string.s808, plugin.meta.name)
                            else
                                stringResource(R.string.s809),
                            color = Muted,
                            fontSize = 10.5.sp
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(alsoRemoveData) },
                colors = ButtonDefaults.buttonColors(containerColor = Coral),
                shape = McShape.ControlCompact
            ) {
                Text(stringResource(R.string.s339), color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.s402), color = Muted) }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginDetailDialog(
    plugin: PluginManager.InstalledPlugin,
    onDismiss: () -> Unit
) {
    val meta = plugin.meta
    AppDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(Icons.Outlined.Extension, IndigoSoft, Indigo, size = 34.dp, iconSize = 18.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        meta?.name ?: plugin.baseName,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        stringResource(R.string.s810),
                        fontSize = 11.sp,
                        color = Muted
                    )
                }
            }
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusDotPill(
                        text = if (plugin.isEnabled) stringResource(R.string.s748) else stringResource(R.string.s237),
                        color = if (plugin.isEnabled) Mint else Coral
                    )
                    if (!meta?.version.isNullOrBlank()) {
                        BadgeChip("v${meta!!.version}", Indigo, IndigoSoft)
                    }
                    BadgeChip(plugin.sizeText, Muted, FieldGray)
                    BadgeChip(plugin.sourceTag, Muted, FieldGray)
                }
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(McShape.Row)
                        .background(FieldGray.copy(alpha = 0.5f))
                        .padding(horizontal = 11.dp, vertical = 6.dp)
                ) {
                    DetailRow(stringResource(R.string.s811), plugin.fileName)
                    DetailRow(stringResource(R.string.s812), plugin.baseName)
                    if (meta != null) {
                        DetailRow(stringResource(R.string.s813), meta.name)
                        DetailRow(stringResource(R.string.s814), meta.version)
                        DetailRow(stringResource(R.string.s815), meta.mainClass.ifEmpty { "—" }, monospace = true)
                        DetailRow(stringResource(R.string.s816), meta.author)
                        DetailRow(stringResource(R.string.s817), meta.apiVersion.ifEmpty { "—" })
                        if (meta.description.isNotBlank()) {
                            DetailRow(stringResource(R.string.s818), meta.description)
                        }
                        if (meta.depends.isNotEmpty()) {
                            DetailRow(stringResource(R.string.s819), meta.depends.joinToString(", "))
                        }
                        if (meta.softDepends.isNotEmpty()) {
                            DetailRow(stringResource(R.string.s820), meta.softDepends.joinToString(", "))
                        }
                    } else {
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(R.string.s821), color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
                    }
                    DetailRow(stringResource(R.string.s823), plugin.lastModifiedText)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.s620), color = Indigo, fontWeight = FontWeight.SemiBold)
            }
        }
    )
}

@Composable
private fun DetailRow(label: String, value: String, monospace: Boolean = false) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Text(label, color = Muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(1.dp))
        Text(
            value,
            fontSize = 12.sp,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// ── 通用小组件 ──────────────────────────────────────────────────────

@Composable
private fun BadgeChip(text: String, color: Color, bg: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Text(text, color = color, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun NoticeBanner(
    text: String,
    color: Color,
    background: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(McShape.Row)
            .background(background.copy(alpha = 0.7f))
            .border(1.dp, color.copy(alpha = 0.28f), McShape.Row)
            .padding(horizontal = 11.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            Icons.Outlined.WarningAmber,
            contentDescription = null,
            tint = color,
            modifier = Modifier
                .padding(top = 1.dp)
                .size(15.dp)
        )
        Spacer(Modifier.width(7.dp))
        Text(text, color = color, fontSize = 11.5.sp, lineHeight = 16.sp)
    }
}

@Composable
private fun CompactSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onSearch: (() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(McShape.ControlCompact)
            .background(FieldGray)
            .border(1.dp, Line.copy(alpha = 0.75f), McShape.ControlCompact)
            .skinTileOverlay(SkinTileSlots.INPUT_FIELD, McShape.ControlCompact)
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Outlined.Search, contentDescription = null, tint = Muted, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(8.dp))
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(placeholder, fontSize = 12.5.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 13.sp
                ),
                cursorBrush = SolidColor(Indigo),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch?.invoke() }),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (query.isNotEmpty()) {
            Spacer(Modifier.width(4.dp))
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f))
                    .clickable { onQueryChange("") },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.Close, contentDescription = null, tint = Muted, modifier = Modifier.size(13.dp))
            }
        }
    }
}

// ── 模组分类 ──────────────────────────────────────────────────────

@Suppress("UNUSED_PARAMETER")
@Composable
private fun ModsTab(
    mods: List<PluginManager.ModEntry>,
    curatedMods: List<PluginManager.CuratedMod>,
    activeCoreExists: Boolean,
    coreType: ServerCore,
    currentServerVersion: String,
    isCheckingUpdates: Boolean,
    addonUpdates: Map<String, PluginManager.AddonUpdateItem>,
    updatingAddons: Set<String>,
    batchUpdateProgress: Pair<Int, Int>?,
    lastUpdateBatch: PluginManager.AddonBackupBatch?,
    optPackProgress: PluginManager.OptPackInstallProgress?,
    optPackLastResult: List<PluginManager.OptPackItemResult>?,
    onCheckUpdates: () -> Unit,
    onUpdateSingle: (PluginManager.AddonUpdateItem) -> Unit,
    onUpdateAll: (Set<String>) -> Unit,
    onRequestRollback: () -> Unit,
    onInstallOptPack: (List<String>) -> Unit,
    onRetryFailedOptPack: () -> Unit,
    modrinthResults: List<PluginManager.ModrinthHit>,
    modrinthLoaders: List<String>,
    modrinthGameVersions: List<String>,
    selectedModVersion: String,
    onSetModVersion: (String) -> Unit,
    serverRunning: Boolean,
    onToggle: (String) -> Unit,
    onDelete: (PluginManager.ModEntry) -> Unit,
    onUpload: (Uri) -> Unit,
    onInstallCurated: (PluginManager.CuratedMod) -> Unit,
    onSearchModrinth: (String, List<String>, String, String) -> Unit,
    onInstallModrinth: (PluginManager.ModrinthHit, String) -> Unit,
    onLoadMoreModrinth: () -> Unit,
    isLoadingMore: Boolean
) {
    var modSearch by remember { mutableStateOf("") }
    val filePickerLauncher = rememberSafeLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(onUpload) }

    // ── 手机优化包卡片（仅 Fabric 核心展示） ──
    if (coreType == ServerCore.Fabric) {
        MobileOptimizationPackCard(
            mods = mods,
            addonUpdates = addonUpdates,
            activeCoreExists = activeCoreExists,
            currentServerVersion = currentServerVersion,
            optPackProgress = optPackProgress,
            optPackLastResult = optPackLastResult,
            onInstall = onInstallOptPack,
            onRetryFailed = onRetryFailedOptPack
        )
    }

    // 已安装模组卡
    TonalSurfaceCard {
        CardHeaderRow(
            icon = Icons.Outlined.Extension,
            iconBg = IndigoSoft,
            iconTint = Indigo,
            title = stringResource(R.string.s828),
            trailing = if (mods.isNotEmpty()) {
                {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        CheckUpdatesButton(
                            isChecking = isCheckingUpdates,
                            enabled = activeCoreExists && !isCheckingUpdates && batchUpdateProgress == null,
                            onClick = onCheckUpdates
                        )
                        StatusDotPill(
                            text = "${mods.count { it.isEnabled }}/${mods.size}",
                            color = Indigo,
                            showDot = false
                        )
                    }
                }
            } else null
        )

        if (mods.isNotEmpty()) {
            AddonUpdatesPanel(
                updates = addonUpdates.values.filter { it.hasUpdate },
                updatingAddons = updatingAddons,
                batchUpdateProgress = batchUpdateProgress,
                lastUpdateBatch = lastUpdateBatch,
                onUpdateSingle = onUpdateSingle,
                onUpdateSelected = onUpdateAll,
                onRequestRollback = onRequestRollback
            )
        }

        if (serverRunning) {
            Spacer(Modifier.height(10.dp))
            NoticeBanner(
                text = stringResource(R.string.pl_running_block),
                color = Coral,
                background = CoralSoft
            )
        }

        Spacer(Modifier.height(10.dp))

        if (mods.isEmpty()) {
            EmptyHint(icon = Icons.Outlined.Extension, text = stringResource(R.string.s829))
        } else {
            if (mods.size >= 5) {
                CompactSearchBar(
                    query = modSearch,
                    onQueryChange = { modSearch = it },
                    placeholder = stringResource(R.string.s833)
                )
                Spacer(Modifier.height(10.dp))
            }
            val filteredMods = remember(mods, modSearch) {
                if (modSearch.isBlank()) mods
                else mods.filter { it.baseName.contains(modSearch, ignoreCase = true) }
            }
            if (filteredMods.isEmpty()) {
                EmptyHint(icon = Icons.Outlined.Extension, text = stringResource(R.string.s773))
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    filteredMods.forEach { mod ->
                        key(mod.fileName) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = McShape.Row,
                                color = if (mod.isEnabled) {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                } else {
                                    FieldGray.copy(alpha = 0.35f)
                                },
                                border = BorderStroke(
                                    1.dp,
                                    if (mod.isEnabled) Line.copy(alpha = 0.65f) else Coral.copy(alpha = 0.22f)
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 11.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(11.dp))
                                            .background(if (mod.isEnabled) Indigo else Muted.copy(alpha = 0.55f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            mod.baseName.take(2).uppercase(),
                                            color = Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            mod.baseName,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (mod.isEnabled) MaterialTheme.colorScheme.onSurface else Muted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        val statusText = if (mod.isEnabled) stringResource(R.string.s238) else stringResource(R.string.s237)
                                        Text(
                                            "${mod.sizeText} · $statusText",
                                            color = if (mod.isEnabled) Muted else Coral,
                                            fontSize = 10.5.sp
                                        )
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    McSwitch(
                                        checked = mod.isEnabled,
                                        onCheckedChange = { onToggle(mod.fileName) },
                                        enabled = !serverRunning,
                                        modifier = Modifier.scale(0.86f)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(McShape.Small)
                                            .background(CoralSoft.copy(alpha = if (!serverRunning) 0.85f else 0.4f))
                                            .clickable(enabled = !serverRunning) { onDelete(mod) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Outlined.Delete,
                                            contentDescription = stringResource(R.string.s339),
                                            tint = if (!serverRunning) Coral else Coral.copy(alpha = 0.45f),
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        OutlinedButton(
            onClick = { filePickerLauncher.launch(arrayOf("application/java-archive", "*/*")) },
            enabled = activeCoreExists,
            shape = McShape.ControlCompact,
            border = BorderStroke(1.dp, if (activeCoreExists) Indigo.copy(alpha = 0.4f) else Line),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Outlined.Upload, contentDescription = null, tint = if (activeCoreExists) Indigo else Muted, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(R.string.s830),
                color = if (activeCoreExists) Indigo else Muted,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }

    // Modrinth 模组获取（统一高质感检索卡）
    val coreLoader = if (coreType == ServerCore.Fabric || coreType == ServerCore.Quilt) "fabric" else "forge"
    ModrinthDiscoveryCard(
        title = stringResource(R.string.s831),
        subtitle = stringResource(R.string.s832),
        searchPlaceholder = stringResource(R.string.s833),
        results = modrinthResults,
        loaders = modrinthLoaders,
        gameVersions = modrinthGameVersions,
        selectedVersion = selectedModVersion,
        currentServerVersion = currentServerVersion,
        expectedLoader = coreLoader,
        loaderMismatchMessage = { stringResource(R.string.s836, coreType.displayName) },
        onSetVersion = onSetModVersion,
        onSearch = onSearchModrinth,
        onInstall = onInstallModrinth,
        onLoadMore = onLoadMoreModrinth,
        isLoadingMore = isLoadingMore
    )
}

// ── 统一 Modrinth 资源检索卡（模组 & 插件共用） ────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModrinthDiscoveryCard(
    title: String,
    subtitle: String,
    searchPlaceholder: String,
    results: List<PluginManager.ModrinthHit>,
    loaders: List<String>,
    gameVersions: List<String>,
    selectedVersion: String,
    currentServerVersion: String,
    expectedLoader: String,
    loaderMismatchMessage: @Composable () -> String,
    onSetVersion: (String) -> Unit,
    onSearch: (String, List<String>, String, String) -> Unit,
    onInstall: (PluginManager.ModrinthHit, String) -> Unit,
    onLoadMore: () -> Unit,
    isLoadingMore: Boolean
) {
    var query by rememberSaveable(title) { mutableStateOf("") }
    var selectedLoaders by remember(title) { mutableStateOf(setOf<String>()) }
    var detailHit by remember { mutableStateOf<PluginManager.ModrinthHit?>(null) }
    var sortIndex by rememberSaveable(title) { mutableIntStateOf(0) }
    val sortOptions = listOf(
        "downloads" to stringResource(R.string.s825),
        "relevance" to stringResource(R.string.s826),
        "newest" to stringResource(R.string.s827)
    )
    var sortMenuOpen by remember { mutableStateOf(false) }
    var versionMenuOpen by remember { mutableStateOf(false) }
    var loadersExpanded by remember { mutableStateOf(false) }

    val triggerSearch = {
        if (query.isNotBlank()) {
            onSearch(query.trim(), selectedLoaders.toList(), sortOptions[sortIndex].first, selectedVersion)
        }
    }

    TonalSurfaceCard(animateSize = true) {
        CardHeaderRow(
            icon = Icons.Outlined.Search,
            iconBg = IndigoSoft,
            iconTint = Indigo,
            title = title,
            trailing = if (results.isNotEmpty()) {
                { StatusDotPill(text = "${results.size}", color = Indigo, showDot = false) }
            } else null
        )
        Spacer(Modifier.height(5.dp))
        Text(subtitle, color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
        Spacer(Modifier.height(10.dp))

        // 行 1：完整宽度搜索框 + 搜索按钮（不再被排序按钮挤窄）
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            CompactSearchBar(
                query = query,
                onQueryChange = { query = it },
                placeholder = searchPlaceholder,
                onSearch = triggerSearch,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = triggerSearch,
                enabled = query.isNotBlank(),
                colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                shape = McShape.ControlCompact,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                modifier = Modifier.skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact)
            ) {
                Text(stringResource(R.string.s834), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(Modifier.height(9.dp))

        // 行 2：版本 / 排序 / 加载器 三个整齐胶囊控件
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // MC 版本选择胶囊
            Box {
                FilterDropdownPill(
                    label = "${stringResource(R.string.s1061)}: ${selectedVersion.ifBlank { "--" }}",
                    highlighted = selectedVersion.isNotBlank(),
                    expanded = versionMenuOpen,
                    onClick = { versionMenuOpen = true }
                )
                DropdownMenu(expanded = versionMenuOpen, onDismissRequest = { versionMenuOpen = false }) {
                    if (gameVersions.isEmpty()) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.s1062), fontSize = 12.sp, color = Muted) },
                            onClick = { versionMenuOpen = false }
                        )
                    }
                    gameVersions.forEach { v ->
                        val isCurrent = v == currentServerVersion
                        DropdownMenuItem(
                            text = {
                                Text(
                                    v,
                                    fontSize = 12.sp,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isCurrent) Indigo else MaterialTheme.colorScheme.onSurface
                                )
                            },
                            onClick = { onSetVersion(v); versionMenuOpen = false }
                        )
                    }
                }
            }

            // 排序方式胶囊
            Box {
                FilterDropdownPill(
                    label = sortOptions[sortIndex].second,
                    highlighted = sortIndex != 0,
                    expanded = sortMenuOpen,
                    onClick = { sortMenuOpen = true }
                )
                DropdownMenu(expanded = sortMenuOpen, onDismissRequest = { sortMenuOpen = false }) {
                    sortOptions.forEachIndexed { i, (_, label) ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    label,
                                    fontSize = 12.sp,
                                    fontWeight = if (i == sortIndex) FontWeight.Bold else FontWeight.Normal,
                                    color = if (i == sortIndex) Indigo else MaterialTheme.colorScheme.onSurface
                                )
                            },
                            onClick = { sortIndex = i; sortMenuOpen = false }
                        )
                    }
                }
            }

            // 加载器筛选展开胶囊
            if (loaders.isNotEmpty()) {
                Surface(
                    onClick = { loadersExpanded = !loadersExpanded },
                    shape = McShape.Circle,
                    color = if (selectedLoaders.isNotEmpty() || loadersExpanded) IndigoSoft else FieldGray,
                    border = BorderStroke(
                        1.dp,
                        if (selectedLoaders.isNotEmpty() || loadersExpanded) Indigo.copy(alpha = 0.35f) else Line.copy(alpha = 0.7f)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Tune,
                            contentDescription = null,
                            tint = if (selectedLoaders.isNotEmpty() || loadersExpanded) Indigo else Muted,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            if (selectedLoaders.isNotEmpty()) stringResource(R.string.ui_loader_selected, selectedLoaders.size)
                            else stringResource(R.string.s835).substringBefore("（").substringBefore("(").trim(),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (selectedLoaders.isNotEmpty() || loadersExpanded) Indigo else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                        Spacer(Modifier.width(2.dp))
                        Icon(
                            if (loadersExpanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                            contentDescription = null,
                            tint = if (selectedLoaders.isNotEmpty() || loadersExpanded) Indigo else Muted,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }

        // 版本不匹配提醒
        val versionMismatch = selectedVersion.isNotBlank() &&
            currentServerVersion.isNotBlank() &&
            selectedVersion != currentServerVersion
        if (versionMismatch) {
            Spacer(Modifier.height(8.dp))
            NoticeBanner(
                text = stringResource(R.string.s1063, selectedVersion, currentServerVersion),
                color = Coral,
                background = CoralSoft
            )
        }

        // 可展开加载器多选芯片
        if (loaders.isNotEmpty()) {
            AnimatedCardVisibility(visible = loadersExpanded) {
                Column {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.s835), color = Muted, fontSize = 10.5.sp)
                    Spacer(Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        loaders.forEach { loader ->
                            val isSelected = loader in selectedLoaders
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    selectedLoaders = if (isSelected) selectedLoaders - loader else selectedLoaders + loader
                                },
                                label = { Text(loader, fontSize = 11.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = IndigoSoft,
                                    selectedLabelColor = Indigo
                                )
                            )
                        }
                    }
                }
            }
        }

        // 搜索结果列表
        if (results.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                results.forEach { hit ->
                    key(hit.slug) {
                        val loaderIncompatible = hit.categories.isNotEmpty() && expectedLoader !in hit.categories
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .pressScale(0.99f)
                                .clickable { detailHit = hit },
                            shape = McShape.Row,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
                            border = BorderStroke(1.dp, Line.copy(alpha = 0.65f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ModrinthIcon(hit.icon_url, size = 42.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        hit.title,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        "${hit.author} · ${formatModrinthDownloads(hit.downloads)}",
                                        color = Muted,
                                        fontSize = 10.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (loaderIncompatible) {
                                        Spacer(Modifier.height(3.dp))
                                        Text(
                                            loaderMismatchMessage(),
                                            color = Coral,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (hit.description.isNotBlank()) {
                                        Spacer(Modifier.height(3.dp))
                                        Text(
                                            hit.description,
                                            color = Muted,
                                            fontSize = 11.sp,
                                            lineHeight = 15.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                Spacer(Modifier.width(10.dp))
                                Button(
                                    onClick = { onInstall(hit, selectedVersion) },
                                    colors = ButtonDefaults.buttonColors(containerColor = Mint),
                                    shape = McShape.ControlCompact,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        stringResource(R.string.s837),
                                        color = Color.White,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Surface(
                onClick = { if (!isLoadingMore) onLoadMore() },
                shape = McShape.ControlCompact,
                color = IndigoSoft.copy(alpha = 0.7f),
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (isLoadingMore) 0.75f else 1f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    if (isLoadingMore) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = Indigo
                        )
                        Spacer(Modifier.width(7.dp))
                    }
                    Text(
                        if (isLoadingMore) stringResource(R.string.plx_loading) else stringResource(R.string.pl_load_more),
                        color = Indigo,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }

    ModrinthDetailDialog(detailHit) { detailHit = null }
}

@Composable
private fun FilterDropdownPill(
    label: String,
    highlighted: Boolean,
    expanded: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = McShape.Circle,
        color = if (highlighted) IndigoSoft else FieldGray,
        border = BorderStroke(
            1.dp,
            if (highlighted) Indigo.copy(alpha = 0.3f) else Line.copy(alpha = 0.7f)
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                label,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (highlighted) Indigo else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.width(2.dp))
            Icon(
                if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                tint = if (highlighted) Indigo else Muted,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

/** Modrinth 下载量格式化 */
@Composable
private fun formatModrinthDownloads(d: Long): String = when {
    d >= 1_000_000 -> String.format(stringResource(R.string.s838), d / 1_000_000.0)
    d >= 1_000 -> String.format(stringResource(R.string.s839), d / 1_000.0)
    else -> stringResource(R.string.s840, d)
}

/** 保留旧预览与外部复用入口的加载器折叠组件。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LoaderFilterSection(
    loaders: List<String>,
    selected: Set<String>,
    onToggle: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(McShape.Row)
                .background(FieldGray)
                .clickable { expanded = !expanded }
                .padding(horizontal = 11.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.s835),
                color = Muted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            if (selected.isNotEmpty()) {
                Text(
                    stringResource(R.string.ui_loader_selected, selected.size),
                    color = Indigo,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.width(6.dp))
            }
            Icon(
                if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                tint = Muted,
                modifier = Modifier.size(16.dp)
            )
        }
        AnimatedCardVisibility(visible = expanded) {
            Column {
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    loaders.forEach { loader ->
                        val isSelected = loader in selected
                        FilterChip(
                            selected = isSelected,
                            onClick = { onToggle(loader) },
                            label = { Text(loader, fontSize = 11.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = IndigoSoft,
                                selectedLabelColor = Indigo
                            )
                        )
                    }
                }
            }
        }
    }
}

/** Modrinth 搜索结果详情对话框（模组/插件通用）：作者/下载量/分类/描述 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModrinthDetailDialog(hit: PluginManager.ModrinthHit?, onDismiss: () -> Unit) {
    val h = hit ?: return
    AppDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ModrinthIcon(h.icon_url, size = 38.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        h.title,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "${h.author} · ${formatModrinthDownloads(h.downloads)}",
                        color = Muted,
                        fontSize = 11.5.sp
                    )
                }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (h.categories.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        h.categories.forEach { cat ->
                            BadgeChip(text = cat, color = Indigo, bg = IndigoSoft)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(McShape.Row)
                        .background(FieldGray.copy(alpha = 0.55f))
                        .padding(11.dp)
                ) {
                    Text(
                        h.description.ifBlank { "-" },
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                        color = Ink
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.s620), color = Indigo, fontWeight = FontWeight.SemiBold)
            }
        }
    )
}

/** Modrinth 缩略图内存缓存（64 条约 2MB），避免切 Tab/重组重复网络请求与解码。 */
private val modrinthIconCache = LruCache<String, Bitmap>(64)

@Composable
private fun ModrinthIcon(url: String, size: Dp = 36.dp) {
    var bitmap by remember(url) {
        mutableStateOf(if (url.isNotBlank()) modrinthIconCache.get(url) else null)
    }
    LaunchedEffect(url) {
        if (url.isBlank()) {
            bitmap = null
            return@LaunchedEffect
        }
        modrinthIconCache.get(url)?.let { cached ->
            bitmap = cached
            return@LaunchedEffect
        }
        bitmap = withContext(Dispatchers.IO) {
            var conn: java.net.HttpURLConnection? = null
            try {
                val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                conn = connection
                com.mineserve.mobile.data.Tls13Compat.configure(connection)
                connection.connectTimeout = 8000
                connection.readTimeout = 8000
                connection.setRequestProperty("User-Agent", "Mineoxa/1.0 (Android)")
                val bytes = connection.inputStream.use { it.readBytes() }
                decodeModrinthIcon(bytes)?.also { decoded ->
                    modrinthIconCache.put(url, decoded)
                }
            } catch (e: Exception) {
                null
            } finally {
                conn?.disconnect()
            }
        }
    }
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(12.dp))
            .background(IndigoSoft),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.size(size),
                contentScale = ContentScale.Crop
            )
        } else {
            Icon(
                Icons.Outlined.Extension,
                contentDescription = null,
                tint = Indigo,
                modifier = Modifier.size(size * 0.52f)
            )
        }
    }
}

/** Plugin cards render icons at ~42dp, so retaining full-size remote artwork only wastes memory. */
private fun decodeModrinthIcon(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / sample > 96 || bounds.outHeight / sample > 96) sample *= 2
    return BitmapFactory.decodeByteArray(
        bytes,
        0,
        bytes.size,
        BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
    )
}

/** 字节数格式化（进度对话框使用） */
private fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(java.util.Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(java.util.Locale.US, "%.1f MB", mb)
    val gb = mb / 1024.0
    return String.format(java.util.Locale.US, "%.2f GB", gb)
}

// ── Fabric 手机优化包卡片（仅 Fabric 核心显示） ───────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MobileOptimizationPackCard(
    mods: List<PluginManager.ModEntry>,
    addonUpdates: Map<String, PluginManager.AddonUpdateItem>,
    activeCoreExists: Boolean,
    currentServerVersion: String,
    optPackProgress: PluginManager.OptPackInstallProgress?,
    optPackLastResult: List<PluginManager.OptPackItemResult>?,
    onInstall: (List<String>) -> Unit,
    onRetryFailed: () -> Unit
) {
    val specs = PluginManager.MOBILE_OPT_PACK_MODS
    val installedSlugs = remember(mods, addonUpdates) {
        val byModrinthSlug = addonUpdates.values.map { it.slug.lowercase() }.toSet()
        specs.map { it.slug }.filter { slug ->
            slug.lowercase() in byModrinthSlug ||
                mods.any { PluginManager.fileNameMatchesSlug(it.fileName, slug) }
        }.toSet()
    }
    var selectedSlugs by remember(installedSlugs) {
        mutableStateOf(specs.map { it.slug }.filter { it !in installedSlugs }.toSet())
    }
    var expandedDetails by rememberSaveable { mutableStateOf(false) }

    val allInstalled = installedSlugs.size == specs.size
    val isInstalling = optPackProgress != null
    val hasFailed = optPackLastResult?.any { it.status == PluginManager.OptPackItemStatus.Failed } == true

    TonalSurfaceCard(animateSize = true) {
        CardHeaderRow(
            icon = Icons.Outlined.Bolt,
            iconBg = MintSoft,
            iconTint = Mint,
            title = "手机优化包（Fabric）",
            trailing = {
                StatusDotPill(
                    text = if (allInstalled) "已全部安装" else "${installedSlugs.size}/${specs.size}",
                    color = if (allInstalled) Mint else Indigo,
                    showDot = false
                )
            }
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "按当前 Fabric ${currentServerVersion.ifBlank { "--" }} 自动从 Modrinth 严格匹配并批量安装 6 款服务端性能模组，显著降低手机内存占用与卡顿。",
            color = Muted,
            fontSize = 11.5.sp,
            lineHeight = 16.5.sp
        )
        Spacer(Modifier.height(10.dp))

        // 紧凑预览标签（点击可展开按项勾选定制）
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            specs.forEach { spec ->
                val installed = spec.slug in installedSlugs
                val checked = installed || spec.slug in selectedSlugs
                Surface(
                    onClick = {
                        if (!installed && !isInstalling) {
                            selectedSlugs = if (spec.slug in selectedSlugs) {
                                selectedSlugs - spec.slug
                            } else {
                                selectedSlugs + spec.slug
                            }
                        }
                    },
                    shape = McShape.Circle,
                    color = when {
                        installed -> MintSoft
                        checked -> IndigoSoft
                        else -> FieldGray
                    },
                    border = BorderStroke(
                        1.dp,
                        when {
                            installed -> Mint.copy(alpha = 0.45f)
                            checked -> Indigo.copy(alpha = 0.4f)
                            else -> Line.copy(alpha = 0.7f)
                        }
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (installed) {
                            Icon(
                                Icons.Outlined.CheckCircle,
                                contentDescription = null,
                                tint = Mint,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            spec.displayName,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = when {
                                installed -> Mint
                                checked -> Indigo
                                else -> Muted
                            }
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(McShape.Small)
                .clickable { expandedDetails = !expandedDetails }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                if (expandedDetails) "收起模组说明" else "展开各模组作用与勾选详情",
                color = Indigo,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
            Icon(
                if (expandedDetails) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                tint = Indigo,
                modifier = Modifier.size(16.dp)
            )
        }

        AnimatedCardVisibility(visible = expandedDetails) {
            Column(
                modifier = Modifier.padding(top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                specs.forEach { spec ->
                    val installed = spec.slug in installedSlugs
                    val checked = installed || spec.slug in selectedSlugs
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(McShape.Row)
                            .background(FieldGray.copy(alpha = 0.45f))
                            .clickable(enabled = !installed && !isInstalling) {
                                selectedSlugs = if (spec.slug in selectedSlugs) {
                                    selectedSlugs - spec.slug
                                } else {
                                    selectedSlugs + spec.slug
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            enabled = !installed && !isInstalling,
                            onCheckedChange = { on ->
                                selectedSlugs = if (on) selectedSlugs + spec.slug else selectedSlugs - spec.slug
                            },
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                spec.displayName,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(spec.roleSummary, fontSize = 10.5.sp, color = Muted)
                        }
                        if (installed) {
                            BadgeChip("已安装", Mint, MintSoft)
                        }
                    }
                }
            }
        }

        // 最近一次安装结果明细
        if (!optPackLastResult.isNullOrEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(McShape.Row)
                    .background(FieldGray.copy(alpha = 0.5f))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("本次安装结果", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                optPackLastResult.forEach { item ->
                    val (label, color) = when (item.status) {
                        PluginManager.OptPackItemStatus.Installed -> "已安装 ${item.versionNumber.orEmpty()}" to Mint
                        PluginManager.OptPackItemStatus.SkippedExisting -> "已存在跳过" to Muted
                        PluginManager.OptPackItemStatus.Unsupported -> (item.reason ?: "当前版本不支持") to Coral
                        PluginManager.OptPackItemStatus.Failed -> "失败：${item.reason.orEmpty()}" to Coral
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(item.spec.displayName, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        Text(
                            label,
                            fontSize = 10.5.sp,
                            color = color,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { onInstall(selectedSlugs.toList()) },
                enabled = activeCoreExists && !isInstalling && !allInstalled && selectedSlugs.isNotEmpty() && currentServerVersion.isNotBlank(),
                colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Mint),
                shape = McShape.ControlCompact,
                modifier = Modifier
                    .weight(1f)
                    .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact)
            ) {
                if (isInstalling) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(15.dp),
                        color = Color.White,
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        "安装中 (${optPackProgress!!.index}/${optPackProgress.total}) ${optPackProgress.currentName}",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Icon(Icons.Outlined.Download, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        when {
                            allInstalled -> "优化包已全部就绪"
                            selectedSlugs.size == specs.size -> "一键安装优化包 (${selectedSlugs.size})"
                            else -> "安装已选优化模组 (${selectedSlugs.size})"
                        },
                        color = Color.White,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            if (hasFailed && !isInstalling) {
                OutlinedButton(
                    onClick = onRetryFailed,
                    shape = McShape.ControlCompact,
                    border = BorderStroke(1.dp, Coral.copy(alpha = 0.5f))
                ) {
                    Text("重试失败项", color = Coral, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

// ── 通用模组/插件检查更新按钮 & 可更新面板 ─────────────────────────────

@Composable
private fun CheckUpdatesButton(
    isChecking: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = McShape.Circle,
        color = IndigoSoft,
        border = BorderStroke(1.dp, Indigo.copy(alpha = 0.3f)),
        modifier = Modifier.pressScale(0.95f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isChecking) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    color = Indigo,
                    strokeWidth = 1.8.dp
                )
            } else {
                Icon(
                    Icons.Outlined.SystemUpdateAlt,
                    contentDescription = null,
                    tint = Indigo,
                    modifier = Modifier.size(13.dp)
                )
            }
            Spacer(Modifier.width(4.dp))
            Text(
                if (isChecking) "检查中…" else "检查更新",
                color = Indigo,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun AddonUpdatesPanel(
    updates: List<PluginManager.AddonUpdateItem>,
    updatingAddons: Set<String>,
    batchUpdateProgress: Pair<Int, Int>?,
    lastUpdateBatch: PluginManager.AddonBackupBatch?,
    onUpdateSingle: (PluginManager.AddonUpdateItem) -> Unit,
    onUpdateSelected: (Set<String>) -> Unit,
    onRequestRollback: () -> Unit
) {
    if (updates.isEmpty() && lastUpdateBatch == null) return

    // 一键回滚提示条
    if (lastUpdateBatch != null && batchUpdateProgress == null) {
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(McShape.Row)
                .background(IndigoSoft.copy(alpha = 0.55f))
                .border(1.dp, Indigo.copy(alpha = 0.28f), McShape.Row)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Outlined.History, contentDescription = null, tint = Indigo, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(7.dp))
            Text(
                "已备份 ${lastUpdateBatch.entries.size} 份旧版本至 .addon-backups/",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 11.sp,
                modifier = Modifier.weight(1f),
                maxLines = 2
            )
            TextButton(
                onClick = onRequestRollback,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text("回滚上次更新", color = Coral, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
            }
        }
    }

    if (updates.isEmpty()) return

    var selectedFiles by remember(updates) { mutableStateOf(updates.map { it.fileName }.toSet()) }
    var expandedChangelog by remember { mutableStateOf<String?>(null) }

    Spacer(Modifier.height(10.dp))
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(McShape.Row)
            .background(MintSoft.copy(alpha = 0.45f))
            .border(1.dp, Mint.copy(alpha = 0.35f), McShape.Row)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "发现 ${updates.size} 个可用更新",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Mint
                )
                Text(
                    "更新前自动备份旧文件，运行中也可安全替换",
                    fontSize = 10.5.sp,
                    color = Muted
                )
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { onUpdateSelected(selectedFiles) },
                enabled = batchUpdateProgress == null && selectedFiles.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = Mint),
                shape = McShape.ControlCompact,
                contentPadding = PaddingValues(horizontal = 11.dp, vertical = 6.dp)
            ) {
                Text(
                    if (batchUpdateProgress != null) {
                        "更新中 ${batchUpdateProgress.first}/${batchUpdateProgress.second}"
                    } else if (selectedFiles.size == updates.size) {
                        "全部更新 (${updates.size})"
                    } else {
                        "更新已选 (${selectedFiles.size})"
                    },
                    color = Color.White,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        updates.forEach { item ->
            key("upd_${item.fileName}") {
                val isUpdating = item.fileName in updatingAddons
                val checked = item.fileName in selectedFiles
                val showLog = expandedChangelog == item.fileName
                Surface(
                    shape = McShape.Row,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    border = BorderStroke(1.dp, Line.copy(alpha = 0.6f))
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                enabled = batchUpdateProgress == null && !isUpdating,
                                onCheckedChange = { on ->
                                    selectedFiles = if (on) selectedFiles + item.fileName else selectedFiles - item.fileName
                                },
                                modifier = Modifier.size(26.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            ModrinthIcon(item.iconUrl, size = 30.dp)
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    item.title,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "${item.currentVersionNumber} → ${item.latestVersionNumber}",
                                    fontSize = 10.5.sp,
                                    color = Mint,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (item.changelog.isNotBlank()) {
                                TextButton(
                                    onClick = { expandedChangelog = if (showLog) null else item.fileName },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(if (showLog) "收起" else "日志", fontSize = 10.5.sp, color = Indigo)
                                }
                            }
                            Spacer(Modifier.width(2.dp))
                            Button(
                                onClick = { onUpdateSingle(item) },
                                enabled = !isUpdating && batchUpdateProgress == null,
                                colors = ButtonDefaults.buttonColors(containerColor = Indigo),
                                shape = McShape.ControlCompact,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                if (isUpdating) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
                                        color = Color.White,
                                        strokeWidth = 1.8.dp
                                    )
                                } else {
                                    Text("更新", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        if (showLog && item.changelog.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                item.changelog.take(400),
                                fontSize = 10.5.sp,
                                lineHeight = 15.sp,
                                color = Muted,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(McShape.Small)
                                    .background(FieldGray.copy(alpha = 0.55f))
                                    .padding(8.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

// ════════════════════════════════════════════════════════════════════════════
// 预览（Android Studio Design 面板专用）：只被 @Preview 调用，release 由 R8 裁掉
// ════════════════════════════════════════════════════════════════════════════

@Preview(name = "BadgeChip · Light", showBackground = true)
@Preview(name = "BadgeChip · Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PreviewBadgeChips() {
    PreviewPane {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            BadgeChip(
                text = "Paper",
                color = MaterialTheme.colorScheme.primary,
                bg = MaterialTheme.colorScheme.primaryContainer
            )
            BadgeChip(
                text = "已启用",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                bg = MaterialTheme.colorScheme.surfaceVariant
            )
        }
    }
}

@Preview(name = "LoaderFilter · Light", showBackground = true)
@Preview(name = "LoaderFilter · Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PreviewLoaderFilter() {
    PreviewPane {
        LoaderFilterSection(
            loaders = listOf("Paper", "Purpur", "Fabric"),
            selected = setOf("Paper"),
            onToggle = {}
        )
    }
}
