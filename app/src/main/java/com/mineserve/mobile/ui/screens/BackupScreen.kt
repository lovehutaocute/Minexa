package com.mineserve.mobile.ui.screens

import android.content.res.Configuration
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.R
import com.mineserve.mobile.data.AutoBackupType
import com.mineserve.mobile.data.BackupScopeItem
import com.mineserve.mobile.data.WebDavSyncScheduleMode
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.server.BackupManager
import com.mineserve.mobile.server.ExternalBackupStore
import com.mineserve.mobile.server.WebDavBackupSyncer
import com.mineserve.mobile.server.WebDavBackupTarget
import com.mineserve.mobile.ui.CardHeaderRow
import com.mineserve.mobile.ui.DebouncedTextField
import com.mineserve.mobile.ui.EmptyHint
import com.mineserve.mobile.ui.IconBadge
import com.mineserve.mobile.ui.McSwitch
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.SegPill
import com.mineserve.mobile.ui.SegmentedTabs
import com.mineserve.mobile.ui.StatusDotPill
import com.mineserve.mobile.ui.SubPageTopHeader
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.WarnNote
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.components.rememberSafeLauncherForActivityResult
import com.mineserve.mobile.ui.components.skinButtonColors
import com.mineserve.mobile.ui.components.skinTileOverlay
import com.mineserve.mobile.ui.pageSurface
import com.mineserve.mobile.ui.preview.PreviewPane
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.net.URI
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Suppress("UNUSED_PARAMETER")
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackupScreen(vm: McViewModel, onBack: () -> Unit = {}) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val haptic = rememberTickHaptic()

    val isBootstrapped by vm.isBootstrapped.collectAsState()
    val config by vm.config.collectAsState()
    val snapshots by vm.snapshots.collectAsState()
    val extVersion by vm.externalBackupsVersion.collectAsState()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var scopeExpanded by rememberSaveable { mutableStateOf(false) }
    var snapshotsExpanded by rememberSaveable { mutableStateOf(false) }
    var isBackingUp by remember { mutableStateOf(false) }
    var scopePreview by remember { mutableStateOf<BackupManager.ScopePreview?>(null) }

    var hasStoragePerm by remember {
        mutableStateOf(ExternalBackupStore.hasPermission(context))
    }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        val now = ExternalBackupStore.hasPermission(context)
        if (hasStoragePerm != now) {
            hasStoragePerm = now
        }
        vm.refreshWebDavStatus()
        onPauseOrDispose {}
    }

    var extBackups by remember { mutableStateOf<List<java.io.File>>(emptyList()) }
    fun refreshExtBackups() {
        extBackups = ExternalBackupStore.listBackups()
    }
    LaunchedEffect(extVersion, hasStoragePerm) {
        refreshExtBackups()
    }
    LaunchedEffect(config.activeCoreName, extVersion) {
        scopePreview = vm.inspectBackupScope()
    }

    val importLauncher = rememberSafeLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { vm.importBackupToExternal(it) }
    }

    var pendingDeleteBackup by remember { mutableStateOf<String?>(null) }
    var pendingRestoreCustom by remember { mutableStateOf<Pair<String, Set<BackupScopeItem>>?>(null) }
    var pendingRestoreSnapshot by remember { mutableStateOf<String?>(null) }
    var pendingDeleteSnapshot by remember { mutableStateOf<String?>(null) }
    var showPermDialog by remember { mutableStateOf(false) }
    var permDialogShown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!hasStoragePerm && !permDialogShown) {
            permDialogShown = true
            showPermDialog = true
        }
    }

    val openPermissionSettings = com.mineserve.mobile.ui.components.rememberStoragePermissionRequest { granted ->
        if (granted) {
            hasStoragePerm = true
            refreshExtBackups()
        }
    }

    LaunchedEffect(Unit) {
        vm.loadSnapshots()
        vm.refreshWebDavStatus()
    }
    LaunchedEffect(Unit) { vm.errorFlow.collectLatest { snackbarHostState.showSnackbar(it) } }
    LaunchedEffect(Unit) { vm.messageFlow.collectLatest { snackbarHostState.showSnackbar(it) } }

    var exportTarget by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberSafeLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        uri?.let { target -> exportTarget?.let { vm.exportSnapshotToUri(it, target) } }
        exportTarget = null
    }

    val selectedScopes = config.backupScopeItems
    val activeCore = config.installedCores.find { it.name == config.activeCoreName }?.core
    val saveCmdText = activeCore?.consoleSaveCommandText ?: "save-all"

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
            SubPageTopHeader(
                title = stringResource(R.string.more_backup),
                subtitle = stringResource(R.string.bk_header_sub),
                statusBarPadding = true,
                trailing = {
                    StatusDotPill(
                        text = stringResource(
                            if (hasStoragePerm) R.string.bk_perm_ready_pill
                            else R.string.bk_perm_missing_pill
                        ),
                        color = if (hasStoragePerm) Mint else Coral
                    )
                }
            )

            // ── 顶部三栏切换（避免全部配置与列表堆叠在一页显得拥挤）──
            SegmentedTabs(
                options = listOf("备份与还原", "自动备份", "WebDAV 云端"),
                selectedIndex = selectedTab,
                dots = listOf(
                    null,
                    if (config.autoBackupIntervalMin > 0 || config.stopAutoBackup) Indigo else null,
                    if (config.webDavEnabled) Mint else null
                ),
                modifier = Modifier.padding(horizontal = McSpacing.Page, vertical = 6.dp),
                onSelect = { selectedTab = it }
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                // ── 权限引导横幅（未授权时显示）───────────────────────
                if (!hasStoragePerm) {
                    StoragePermissionBanner(
                        onGrant = { haptic(); openPermissionSettings() }
                    )
                }

                when (selectedTab) {
                    0 -> LocalBackupAndRestoreTab(
                        vm = vm,
                        isBootstrapped = isBootstrapped,
                        hasStoragePerm = hasStoragePerm,
                        isBackingUp = isBackingUp,
                        selectedScopes = selectedScopes,
                        sendSaveBeforeManual = config.backupSendSaveBeforeManual,
                        saveCmdText = saveCmdText,
                        activeCoreName = config.activeCoreName,
                        scopePreview = scopePreview,
                        scopeExpanded = scopeExpanded,
                        onToggleScopeExpanded = { scopeExpanded = !scopeExpanded },
                        extBackups = extBackups,
                        snapshots = snapshots,
                        snapshotsExpanded = snapshotsExpanded,
                        onToggleSnapshotsExpanded = { snapshotsExpanded = !snapshotsExpanded },
                        onStartBackup = {
                            haptic()
                            isBackingUp = true
                            scope.launch {
                                vm.backupWithScope(selectedScopes, config.backupSendSaveBeforeManual)
                                isBackingUp = false
                                refreshExtBackups()
                            }
                        },
                        onImport = { haptic(); importLauncher.launch(arrayOf("application/zip")) },
                        onRefresh = { haptic(); refreshExtBackups() },
                        onRestoreCustom = { name, scopes -> pendingRestoreCustom = name to scopes },
                        onDeleteBackup = { pendingDeleteBackup = it },
                        onExportSnapshot = { name ->
                            exportTarget = name
                            if (!exportLauncher.launch(name)) exportTarget = null
                        },
                        onRestoreSnapshot = { pendingRestoreSnapshot = it },
                        onDeleteSnapshot = { pendingDeleteSnapshot = it }
                    )

                    1 -> AutoBackupPolicyTab(
                        vm = vm,
                        config = config,
                        onEditCustomScope = {
                            scopeExpanded = true
                            selectedTab = 0
                        }
                    )

                    2 -> WebDavCloudTab(vm = vm)
                }

                Spacer(Modifier.height(18.dp))
            }
        }
    }

    // ── 对话框 ────────────────────────────────────────────────
    if (showPermDialog) {
        AppDialog(
            onDismissRequest = { showPermDialog = false },
            shape = McShape.Dialog,
            title = { Text(stringResource(R.string.backup_ext_perm_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.backup_ext_perm_content), color = Muted, fontSize = 12.sp) },
            confirmButton = {
                TextButton(onClick = { showPermDialog = false; openPermissionSettings() }) {
                    Text(stringResource(R.string.backup_ext_perm_action), color = Coral, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPermDialog = false }) {
                    Text(stringResource(R.string.s402), color = Muted)
                }
            }
        )
    }

    pendingRestoreCustom?.let { (zipName, scopes) ->
        val scopeSummary = BackupScopeItem.entries
            .filter { it in scopes }
            .joinToString("、") { it.displayName }
            .ifBlank { "压缩包内包含的条目" }
        AppDialog(
            onDismissRequest = { pendingRestoreCustom = null },
            shape = McShape.Dialog,
            title = { Text("确认局部还原", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "将把 $zipName 还原到当前选中的服务器实例。\n\n" +
                        "包含范围：$scopeSummary\n\n" +
                        "还原前若服务器正在运行将自动停服，仅对压缩包内实际包含的目录/文件备份并覆盖，未包含的内容（例如未勾选的世界或核心）不会被删除。",
                    color = Muted,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = zipName
                    pendingRestoreCustom = null
                    vm.restoreCustomFromExternal(target)
                }) {
                    Text("确认还原", color = Indigo, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestoreCustom = null }) {
                    Text(stringResource(R.string.s402), color = Muted)
                }
            }
        )
    }

    if (pendingDeleteBackup != null) {
        AppDialog(
            onDismissRequest = { pendingDeleteBackup = null },
            shape = McShape.Dialog,
            title = { Text(stringResource(R.string.backup_ext_delete_title), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    stringResource(R.string.backup_ext_delete_content, pendingDeleteBackup!!),
                    color = Muted,
                    fontSize = 12.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.deleteExternalBackup(pendingDeleteBackup!!)
                    pendingDeleteBackup = null
                    scope.launch { delay(500); refreshExtBackups() }
                }) {
                    Text(stringResource(R.string.s401), color = Coral, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteBackup = null }) {
                    Text(stringResource(R.string.s402), color = Muted)
                }
            }
        )
    }

    pendingRestoreSnapshot?.let { name ->
        AppDialog(
            onDismissRequest = { pendingRestoreSnapshot = null },
            shape = McShape.Dialog,
            title = { Text(stringResource(R.string.backup_snapshot_restore_title), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    stringResource(R.string.backup_snapshot_restore_content, name),
                    color = Muted,
                    fontSize = 12.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingRestoreSnapshot = null
                    scope.launch {
                        vm.restoreSnapshot(name)
                        snackbarHostState.showSnackbar(context.getString(R.string.s336))
                    }
                }) {
                    Text(stringResource(R.string.s337), color = Indigo, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestoreSnapshot = null }) {
                    Text(stringResource(R.string.s402), color = Muted)
                }
            }
        )
    }

    pendingDeleteSnapshot?.let { name ->
        AppDialog(
            onDismissRequest = { pendingDeleteSnapshot = null },
            shape = McShape.Dialog,
            title = { Text(stringResource(R.string.backup_snapshot_delete_title), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    stringResource(R.string.backup_snapshot_delete_content, name),
                    color = Muted,
                    fontSize = 12.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDeleteSnapshot = null
                    scope.launch {
                        vm.deleteSnapshot(name)
                        vm.loadSnapshots()
                        snackbarHostState.showSnackbar(context.getString(R.string.s338, name))
                    }
                }) {
                    Text(stringResource(R.string.s339), color = Coral, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteSnapshot = null }) {
                    Text(stringResource(R.string.s402), color = Muted)
                }
            }
        )
    }

    val conflict by vm.restoreConflict.collectAsState()
    if (conflict != null) {
        AppDialog(
            onDismissRequest = { vm.dismissRestoreConflict() },
            shape = McShape.Dialog,
            title = { Text(stringResource(R.string.backup_conflict_title), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    stringResource(R.string.backup_conflict_content, conflict!!.dirName),
                    color = Muted,
                    fontSize = 12.sp
                )
            },
            confirmButton = {
                TextButton(onClick = { vm.confirmRestoreServer(true) }) {
                    Text(stringResource(R.string.backup_conflict_overwrite), color = Coral, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { vm.confirmRestoreServer(false) }) {
                    Text(stringResource(R.string.s402), color = Muted)
                }
            }
        )
    }
}

@Composable
private fun StoragePermissionBanner(onGrant: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = McSpacing.Page, vertical = McSpacing.CardGap)
            .clip(McShape.Card)
            .background(CoralSoft)
            .border(1.dp, Coral.copy(alpha = 0.55f), McShape.Card)
            .padding(McSpacing.CardInner)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            IconBadge(
                icon = Icons.Outlined.Warning,
                containerColor = Coral.copy(alpha = 0.16f),
                contentColor = Coral
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.backup_ext_perm_title),
                    color = Coral,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    stringResource(R.string.backup_ext_perm_content),
                    color = Muted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Button(
            onClick = onGrant,
            colors = ButtonDefaults.buttonColors(
                containerColor = Coral,
                contentColor = MaterialTheme.colorScheme.onTertiary
            ),
            shape = McShape.ControlCompact,
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .pressScale(0.97f)
        ) {
            Text(
                stringResource(R.string.backup_ext_perm_action) + " →",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

// ── Tab 0：备份与还原 ──────────────────────────────────────────────────────
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LocalBackupAndRestoreTab(
    vm: McViewModel,
    isBootstrapped: Boolean,
    hasStoragePerm: Boolean,
    isBackingUp: Boolean,
    selectedScopes: Set<BackupScopeItem>,
    sendSaveBeforeManual: Boolean,
    saveCmdText: String,
    activeCoreName: String?,
    scopePreview: BackupManager.ScopePreview?,
    scopeExpanded: Boolean,
    onToggleScopeExpanded: () -> Unit,
    extBackups: List<java.io.File>,
    snapshots: List<BackupManager.SnapshotInfo>,
    snapshotsExpanded: Boolean,
    onToggleSnapshotsExpanded: () -> Unit,
    onStartBackup: () -> Unit,
    onImport: () -> Unit,
    onRefresh: () -> Unit,
    onRestoreCustom: (String, Set<BackupScopeItem>) -> Unit,
    onDeleteBackup: (String) -> Unit,
    onExportSnapshot: (String) -> Unit,
    onRestoreSnapshot: (String) -> Unit,
    onDeleteSnapshot: (String) -> Unit
) {
    val haptic = rememberTickHaptic()
    val worldOnlyPreset = setOf(BackupScopeItem.Worlds)
    val gameDataPreset = BackupScopeItem.DefaultCustom
    val fullServerPreset = BackupScopeItem.entries.toSet()

    val scopeArrowDeg by animateFloatAsState(
        targetValue = if (scopeExpanded) 180f else 0f,
        animationSpec = tween(200, easing = FastOutSlowInEasing),
        label = "scope_expand_arrow"
    )

    // 1. 立即备份（默认精简展示预设 + 可折叠详细勾选项）
    TonalSurfaceCard {
        CardHeaderRow(
            icon = Icons.Outlined.Archive,
            iconBg = MintSoft,
            iconTint = Mint,
            title = "立即备份",
            trailing = {
                StatusDotPill(
                    text = "已选 ${selectedScopes.size}/${BackupScopeItem.entries.size} 项",
                    color = if (selectedScopes.isNotEmpty()) Mint else Coral
                )
            }
        )
        Spacer(Modifier.height(10.dp))

        // 快捷预设
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(McSpacing.Row),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SegPill(text = "仅世界", selected = selectedScopes == worldOnlyPreset) {
                vm.setBackupScopeItems(worldOnlyPreset)
            }
            SegPill(text = "游戏数据", selected = selectedScopes == gameDataPreset) {
                vm.setBackupScopeItems(gameDataPreset)
            }
            SegPill(text = "完整服务器", selected = selectedScopes == fullServerPreset) {
                vm.setBackupScopeItems(fullServerPreset)
            }
        }

        Spacer(Modifier.height(10.dp))
        // 可折叠自定义勾选范围行
        val scopeSummaryText = BackupScopeItem.entries
            .filter { it in selectedScopes }
            .joinToString(" · ") { scopeShortLabel(it) }
            .ifBlank { "未勾选任何内容" }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(McShape.Row)
                .background(FieldBg)
                .clickable { haptic(); onToggleScopeExpanded() }
                .padding(horizontal = 11.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Outlined.Tune,
                contentDescription = null,
                tint = Indigo,
                modifier = Modifier.size(16.dp)
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "自定义勾选范围",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    scopeSummaryText,
                    fontSize = 10.5.sp,
                    color = Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                if (scopeExpanded) "收起" else "展开",
                fontSize = 11.sp,
                color = Indigo,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.width(2.dp))
            Icon(
                Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = Indigo,
                modifier = Modifier
                    .size(18.dp)
                    .graphicsLayer { rotationZ = scopeArrowDeg }
            )
        }

        AnimatedVisibility(
            visible = scopeExpanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(
                modifier = Modifier.padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                BackupScopeItem.entries.forEach { item ->
                    val checked = item in selectedScopes
                    val matched = scopePreview?.items?.get(item)?.matchedEntries.orEmpty()
                    val previewText = when {
                        activeCoreName.isNullOrBlank() -> null
                        matched.isEmpty() -> "当前实例暂无匹配项"
                        matched.size <= 4 -> "将包含：${matched.joinToString("、")}"
                        else -> "将包含：${matched.take(4).joinToString("、")} 等 ${matched.size} 项"
                    }
                    BackupScopeCheckRow(
                        item = item,
                        checked = checked,
                        previewText = previewText,
                        onToggle = {
                            haptic()
                            val next = if (checked) selectedScopes - item else selectedScopes + item
                            vm.setBackupScopeItems(next)
                        }
                    )
                }
                Text(
                    "局部备份还原时仅覆盖所含条目，不会删除未勾选的内容。",
                    color = Muted,
                    fontSize = 10.5.sp,
                    lineHeight = 14.5.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("运行中先执行存盘指令", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "自动发送 $saveCmdText 后再打包，防止区块未落盘",
                    color = Muted,
                    fontSize = 10.5.sp,
                    lineHeight = 14.5.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            McSwitch(
                checked = sendSaveBeforeManual,
                onCheckedChange = { vm.setBackupSendSaveBeforeManual(it) }
            )
        }

        Spacer(Modifier.height(12.dp))
        val canBackup = isBootstrapped && hasStoragePerm && selectedScopes.isNotEmpty() && !isBackingUp
        Button(
            onClick = onStartBackup,
            enabled = canBackup,
            colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
            shape = McShape.ControlCompact,
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .pressScale(0.97f, enabled = canBackup)
                .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact)
        ) {
            if (isBackingUp) {
                CircularProgressIndicator(
                    Modifier.size(16.dp),
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 2.dp
                )
                Spacer(Modifier.width(8.dp))
                Text("正在打包备份…", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            } else {
                Icon(Icons.Outlined.Archive, contentDescription = null, modifier = Modifier.size(McIcon.Inline))
                Spacer(Modifier.width(6.dp))
                val label = when {
                    selectedScopes.isEmpty() -> "请至少勾选一项备份内容"
                    selectedScopes == worldOnlyPreset -> "立即备份（仅世界）"
                    selectedScopes == fullServerPreset -> "立即备份（完整服务器）"
                    else -> "立即备份（已选 ${selectedScopes.size} 项）"
                }
                Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            }
        }
    }

    // 2. 本地外部备份列表（首屏直接可见，按最新修改时间排序）
    TonalSurfaceCard(contentPadding = PaddingValues(0.dp)) {
        Column(
            modifier = Modifier.padding(
                start = McSpacing.CardInner,
                end = McSpacing.CardInner,
                top = McSpacing.CardInner,
                bottom = 10.dp
            )
        ) {
            CardHeaderRow(
                icon = Icons.Outlined.Folder,
                iconBg = IndigoSoft,
                iconTint = Indigo,
                title = stringResource(R.string.backup_ext_list_title, extBackups.size),
                trailing = {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        IconButton(
                            onClick = onImport,
                            modifier = Modifier
                                .size(McIcon.TouchCompact)
                                .clip(McShape.Small)
                                .background(IndigoSoft)
                        ) {
                            Icon(
                                Icons.Outlined.FileUpload,
                                contentDescription = stringResource(R.string.backup_ext_import),
                                tint = Indigo,
                                modifier = Modifier.size(McIcon.Action)
                            )
                        }
                        IconButton(
                            onClick = onRefresh,
                            modifier = Modifier
                                .size(McIcon.TouchCompact)
                                .clip(McShape.Small)
                                .background(IndigoSoft)
                        ) {
                            Icon(
                                Icons.Outlined.Refresh,
                                contentDescription = stringResource(R.string.s333),
                                tint = Indigo,
                                modifier = Modifier.size(McIcon.Action)
                            )
                        }
                    }
                }
            )
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.bk_save_to),
                color = Muted,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        HorizontalDivider(color = Line.copy(alpha = 0.7f))

        if (extBackups.isEmpty()) {
            EmptyHint(icon = Icons.Outlined.Archive, text = stringResource(R.string.backup_ext_list_empty))
        } else {
            extBackups.forEachIndexed { i, f ->
                if (i > 0) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = McSpacing.CardInner),
                        color = Line.copy(alpha = 0.65f)
                    )
                }
                val info = vm.externalBackupInfo(f)
                val kindLabel = when (info.kind) {
                    BackupManager.BackupKind.World -> stringResource(R.string.bk_type_world)
                    BackupManager.BackupKind.Server -> stringResource(R.string.bk_type_server)
                    BackupManager.BackupKind.Custom -> "自定义范围"
                }
                val (kindBg, kindFg) = when (info.kind) {
                    BackupManager.BackupKind.World -> MintSoft to Mint
                    BackupManager.BackupKind.Server -> IndigoSoft to Indigo
                    BackupManager.BackupKind.Custom -> IndigoSoft to Indigo
                }
                val corePart = if (info.kind != BackupManager.BackupKind.World) {
                    " ${stringResource(R.string.bk_core_prefix, info.coreTag ?: "—").trimStart()}"
                } else ""
                val metaText = "${stringResource(R.string.bk_dir_prefix, info.dirName ?: "—")}$corePart · " +
                    "${formatBackupTime(info.createdTime, f.lastModified(), stringResource(R.string.bk_unknown_time))} · ${formatBytesCompat(f.length())}"

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = McSpacing.CardInner, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            f.name,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(4.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            BackupKindTag(text = kindLabel, bg = kindBg, fg = kindFg)
                            if (info.kind == BackupManager.BackupKind.Custom && info.scopeItems.isNotEmpty()) {
                                BackupScopeItem.entries.filter { it in info.scopeItems }.forEach { scopeItem ->
                                    BackupKindTag(
                                        text = scopeShortLabel(scopeItem),
                                        bg = MintSoft,
                                        fg = Mint
                                    )
                                }
                            }
                            BackupKindTag(
                                text = originLabel(info.origin),
                                bg = FieldBg,
                                fg = Muted
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            metaText,
                            color = Muted,
                            fontSize = 10.sp,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            lineHeight = 14.sp
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .pressScale(0.95f, enabled = isBootstrapped)
                            .clip(McShape.Small)
                            .background(if (isBootstrapped) IndigoSoft else FieldBg)
                            .clickable(enabled = isBootstrapped) {
                                haptic()
                                when (info.kind) {
                                    BackupManager.BackupKind.World -> vm.restoreWorldFromExternal(f.name)
                                    BackupManager.BackupKind.Server -> vm.requestRestoreServer(f.name)
                                    BackupManager.BackupKind.Custom -> onRestoreCustom(f.name, info.scopeItems)
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            stringResource(R.string.backup_ext_restore),
                            color = if (isBootstrapped) Indigo else Muted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(
                        onClick = { haptic(); vm.validateExternalBackup(f.name) },
                        modifier = Modifier.size(McIcon.TouchCompact)
                    ) {
                        Icon(
                            Icons.Outlined.VerifiedUser,
                            contentDescription = "校验完整性",
                            tint = Mint,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    IconButton(
                        onClick = { onDeleteBackup(f.name) },
                        modifier = Modifier.size(McIcon.TouchCompact)
                    ) {
                        Icon(
                            Icons.Outlined.Delete,
                            contentDescription = stringResource(R.string.backup_ext_delete),
                            tint = Coral,
                            modifier = Modifier.size(McIcon.Action)
                        )
                    }
                }
            }
            HorizontalDivider(color = Line.copy(alpha = 0.6f))
            Box(modifier = Modifier.padding(McSpacing.CardInner)) {
                val renameRuleClean = stringResource(R.string.backup_ext_rename_rule)
                    .trimStart { it == '⚠' || it == '\uFE0F' || it == ' ' }
                WarnNote(renameRuleClean)
            }
        }
    }

    // 3. 历史私有快照（仅存在旧快照时出现，默认折叠）
    if (snapshots.isNotEmpty()) {
        val snapArrowDeg by animateFloatAsState(
            targetValue = if (snapshotsExpanded) 180f else 0f,
            animationSpec = tween(200, easing = FastOutSlowInEasing),
            label = "snapshots_expand_arrow"
        )
        TonalSurfaceCard(contentPadding = PaddingValues(0.dp), animateSize = false) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleSnapshotsExpanded() }
                    .padding(horizontal = McSpacing.CardInner, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconBadge(
                    icon = Icons.Outlined.History,
                    containerColor = FieldBg,
                    contentColor = Muted,
                    size = 32.dp,
                    iconSize = 16.dp,
                    cornerRadius = 10.dp
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(R.string.bk_snapshots_title, snapshots.size),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = Muted,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { rotationZ = snapArrowDeg }
                )
            }

            AnimatedVisibility(
                visible = snapshotsExpanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column {
                    HorizontalDivider(color = Line.copy(alpha = 0.7f))
                    snapshots.forEachIndexed { i, snap ->
                        if (i > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = McSpacing.CardInner),
                                color = Line.copy(alpha = 0.65f)
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = McSpacing.CardInner, end = 6.dp, top = 10.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    snap.name,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    "${snap.sizeText} · ${snap.createdText}",
                                    color = Muted,
                                    fontSize = 10.5.sp,
                                    style = TextStyle(fontFeatureSettings = "tnum")
                                )
                            }
                            IconButton(
                                onClick = { onExportSnapshot(snap.name) },
                                modifier = Modifier.size(McIcon.TouchCompact)
                            ) {
                                Icon(Icons.Outlined.FileDownload, stringResource(R.string.s335), tint = Indigo, modifier = Modifier.size(McIcon.Action))
                            }
                            IconButton(
                                onClick = { onRestoreSnapshot(snap.name) },
                                modifier = Modifier.size(McIcon.TouchCompact)
                            ) {
                                Icon(Icons.Outlined.Restore, stringResource(R.string.s337), tint = Indigo, modifier = Modifier.size(McIcon.Action))
                            }
                            IconButton(
                                onClick = { onDeleteSnapshot(snap.name) },
                                modifier = Modifier.size(McIcon.TouchCompact)
                            ) {
                                Icon(Icons.Outlined.Delete, stringResource(R.string.s339), tint = Coral, modifier = Modifier.size(McIcon.Action))
                            }
                        }
                    }
                }
            }
        }
    }
}

// ── Tab 1：本地自动备份策略 ────────────────────────────────────────────────
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AutoBackupPolicyTab(
    vm: McViewModel,
    config: com.mineserve.mobile.data.McConfig,
    onEditCustomScope: () -> Unit
) {
    val autoBadgeText = if (config.autoBackupIntervalMin <= 0) {
        stringResource(R.string.bk_auto_badge_off)
    } else {
        val typeLabel = autoBackupTypeLabel(config.autoBackupType)
        if (config.autoBackupIntervalMin % 60 == 0) {
            stringResource(R.string.bk_auto_badge_hours, config.autoBackupIntervalMin / 60, typeLabel)
        } else {
            stringResource(R.string.bk_auto_badge_mins, config.autoBackupIntervalMin, typeLabel)
        }
    }

    TonalSurfaceCard {
        CardHeaderRow(
            icon = Icons.Outlined.Schedule,
            iconBg = IndigoSoft,
            iconTint = Indigo,
            title = stringResource(R.string.bk_auto_title),
            trailing = {
                StatusDotPill(
                    text = autoBadgeText,
                    color = if (config.autoBackupIntervalMin > 0) Indigo else Muted
                )
            }
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "服务端运行时按设定分钟数准时触发备份，先自动执行存盘指令再打包（不叠加额外延迟）。",
            color = Muted,
            fontSize = 11.sp,
            lineHeight = 15.5.sp
        )

        Spacer(Modifier.height(12.dp))
        Text("备份频率", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(McSpacing.Row),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                0 to stringResource(R.string.bk_off),
                20 to "20分钟",
                30 to stringResource(R.string.bk_30m),
                60 to stringResource(R.string.bk_1h),
                180 to stringResource(R.string.bk_3h)
            ).forEach { (minutes, label) ->
                SegPill(text = label, selected = config.autoBackupIntervalMin == minutes) {
                    vm.setAutoBackupInterval(minutes)
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Text("备份内容", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(McSpacing.Row),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AutoBackupType.entries.forEach { type ->
                SegPill(text = autoBackupTypeLabel(type), selected = config.autoBackupType == type) {
                    vm.setAutoBackupType(type)
                }
            }
        }

        if (config.autoBackupType == AutoBackupType.Custom) {
            Spacer(Modifier.height(8.dp))
            val customSummary = BackupScopeItem.entries
                .filter { it in config.backupScopeItems }
                .joinToString(" + ") { scopeShortLabel(it) }
                .ifBlank { "未勾选（将回退为仅世界）" }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(McShape.Row)
                    .background(IndigoSoft.copy(alpha = 0.55f))
                    .clickable { onEditCustomScope() }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "已选范围：$customSummary",
                    color = Indigo,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "去调整 →",
                    color = Indigo,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(McSpacing.Row),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DebouncedTextField(
                value = if (config.autoBackupIntervalMin > 0) config.autoBackupIntervalMin.toString() else "",
                onValueChange = { raw ->
                    raw.toIntOrNull()?.let { vm.setAutoBackupInterval(it.coerceIn(5, 10080)) }
                },
                sanitize = { it.filter(Char::isDigit) },
                label = { Text(stringResource(R.string.bk_custom_interval), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true,
                shape = McShape.ControlCompact,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
            DebouncedTextField(
                value = config.maxSnapshots.toString(),
                onValueChange = { raw ->
                    raw.toIntOrNull()?.let { vm.setMaxSnapshots(it.coerceIn(1, 100)) }
                },
                sanitize = { it.filter(Char::isDigit) },
                label = { Text(stringResource(R.string.bk_keep_count), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true,
                shape = McShape.ControlCompact,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.bk_range_hint), color = Muted, fontSize = 10.5.sp, lineHeight = 14.5.sp)
    }

    // 独立的停服自动备份卡片，视觉更清晰
    TonalSurfaceCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconBadge(
                icon = Icons.Outlined.PowerSettingsNew,
                containerColor = if (config.stopAutoBackup) MintSoft else FieldBg,
                contentColor = if (config.stopAutoBackup) Mint else Muted,
                size = 34.dp,
                iconSize = 17.dp,
                cornerRadius = 10.dp
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.set_stop_backup),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    stringResource(R.string.set_stop_backup_hint),
                    color = Muted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            McSwitch(
                checked = config.stopAutoBackup,
                onCheckedChange = { vm.setStopAutoBackup(it) }
            )
        }
    }
}

// ── Tab 2：WebDAV 远程备份（含高级同步时间设置）──────────────────────────────
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WebDavCloudTab(vm: McViewModel) {
    val context = LocalContext.current
    val config by vm.config.collectAsState()
    val testing by vm.webDavTesting.collectAsState()
    val syncing by vm.webDavSyncing.collectAsState()
    val progress by vm.webDavUploadProgress.collectAsState()
    val status by vm.webDavStatus.collectAsState()
    val hasSavedPwd by vm.webDavHasPassword.collectAsState()
    val remoteFiles by vm.webDavRemoteFiles.collectAsState()
    val listing by vm.webDavListing.collectAsState()

    var showRemoteDialog by remember { mutableStateOf(false) }
    var serverConfigExpanded by rememberSaveable { mutableStateOf(config.webDavUrl.isBlank()) }

    var enabled by remember(config.webDavEnabled) { mutableStateOf(config.webDavEnabled) }
    var url by remember(config.webDavUrl) { mutableStateOf(config.webDavUrl) }
    var username by remember(config.webDavUsername) { mutableStateOf(config.webDavUsername) }
    var passwordInput by remember { mutableStateOf("") }
    var revealPwd by remember { mutableStateOf(false) }
    var remotePath by remember(config.webDavRemotePath) { mutableStateOf(config.webDavRemotePath) }
    var keepCount by remember(config.webDavKeepCount) { mutableIntStateOf(config.webDavKeepCount) }
    var wifiOnly by remember(config.webDavWifiOnly) { mutableStateOf(config.webDavWifiOnly) }

    // 高级同步时间状态：支持「按间隔（小时 + 分钟）」或「每天固定时刻（时 : 分）」
    var scheduleMode by remember(config.webDavScheduleMode) { mutableStateOf(config.webDavScheduleMode) }
    val initialIntervalMins = config.effectiveWebDavIntervalMinutes
    var intervalHoursText by remember(config.webDavSyncIntervalMinutes, config.webDavSyncIntervalHours) {
        mutableStateOf((initialIntervalMins / 60).toString())
    }
    var intervalMinsText by remember(config.webDavSyncIntervalMinutes, config.webDavSyncIntervalHours) {
        mutableStateOf((initialIntervalMins % 60).toString())
    }
    var dailyHour by remember(config.webDavDailyHour) { mutableIntStateOf(config.webDavDailyHour.coerceIn(0, 23)) }
    var dailyMinute by remember(config.webDavDailyMinute) { mutableIntStateOf(config.webDavDailyMinute.coerceIn(0, 59)) }

    val draftTotalIntervalMinutes = remember(intervalHoursText, intervalMinsText) {
        val h = intervalHoursText.toIntOrNull()?.coerceIn(0, 168) ?: 0
        val m = intervalMinsText.toIntOrNull()?.coerceIn(0, 59) ?: 0
        (h * 60 + m).coerceIn(5, 10_080)
    }

    val previewConfig = remember(
        config, enabled, url, scheduleMode, draftTotalIntervalMinutes, dailyHour, dailyMinute
    ) {
        config.copy(
            webDavEnabled = enabled,
            webDavUrl = url.trim(),
            webDavScheduleMode = scheduleMode,
            webDavSyncIntervalMinutes = draftTotalIntervalMinutes,
            webDavSyncIntervalHours = ((draftTotalIntervalMinutes + 59) / 60).coerceIn(1, 168),
            webDavDailyHour = dailyHour,
            webDavDailyMinute = dailyMinute
        )
    }

    val hasUnsavedChanges = enabled != config.webDavEnabled ||
        url.trim() != config.webDavUrl.trim() ||
        username.trim() != config.webDavUsername.trim() ||
        passwordInput.isNotEmpty() ||
        remotePath.trim().ifEmpty { "/MinexaBackups" } != config.webDavRemotePath.trim().ifEmpty { "/MinexaBackups" } ||
        keepCount != config.webDavKeepCount ||
        wifiOnly != config.webDavWifiOnly ||
        scheduleMode != config.webDavScheduleMode ||
        (scheduleMode == WebDavSyncScheduleMode.Interval && draftTotalIntervalMinutes != config.effectiveWebDavIntervalMinutes) ||
        (scheduleMode == WebDavSyncScheduleMode.Daily && (dailyHour != config.webDavDailyHour || dailyMinute != config.webDavDailyMinute))

    // Card 1：云端同步总览与快捷操作
    TonalSurfaceCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconBadge(
                icon = Icons.Outlined.CloudUpload,
                containerColor = if (enabled) MintSoft else IndigoSoft,
                contentColor = if (enabled) Mint else Indigo,
                size = 36.dp,
                iconSize = 18.dp,
                cornerRadius = 11.dp
            )
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text("WebDAV 远程备份", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                val summary = if (enabled) {
                    "${WebDavBackupSyncer.formatScheduleSummary(previewConfig)} · 保留 $keepCount 份"
                } else {
                    "定时同步最新备份 zip 到坚果云 / Nextcloud"
                }
                Text(summary, fontSize = 11.sp, color = Muted, lineHeight = 15.sp)
            }
            Spacer(Modifier.width(8.dp))
            McSwitch(checked = enabled, onCheckedChange = { enabled = it })
        }

        if (enabled && url.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            val lastSuccess = remember(status.lastSyncTimeMs, status.lastSuccess) {
                WebDavBackupSyncer.readLastSuccessTimeMs(context)
            }
            val nextRunMs = WebDavBackupSyncer.computeNextScheduledRunMs(previewConfig, lastSuccess)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(McShape.Small)
                    .background(IndigoSoft.copy(alpha = 0.45f))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Outlined.Schedule, contentDescription = null, tint = Indigo, modifier = Modifier.size(14.dp))
                Text(
                    "下次计划同步：${formatNextRunText(nextRunMs)}",
                    fontSize = 11.sp,
                    color = Indigo,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        if (progress != null) {
            Spacer(Modifier.height(10.dp))
            val (done, total) = progress!!
            val pct = if (total > 0) ((done * 100L) / total).toInt().coerceIn(0, 100) else -1
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(McShape.Small)
                    .background(IndigoSoft.copy(alpha = 0.6f))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(15.dp), color = Indigo, strokeWidth = 2.dp)
                Text(
                    if (pct >= 0) "正在传输 ${done / 1024} KB / ${total / 1024} KB ($pct%)"
                    else "正在传输 ${done / 1024} KB…",
                    fontSize = 11.5.sp,
                    color = Indigo,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        if (status.lastSyncTimeMs > 0L) {
            Spacer(Modifier.height(10.dp))
            val ts = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                .format(Date(status.lastSyncTimeMs))
            val statusColor = if (status.lastSuccess) Mint else Coral
            val statusBg = if (status.lastSuccess) MintSoft else CoralSoft
            val text = if (status.lastSuccess) {
                "上次同步成功 ($ts)：${status.lastFileName}" +
                    if (status.lastPrunedCount > 0) " · 已清理 ${status.lastPrunedCount} 份旧备份" else ""
            } else {
                "上次同步失败 ($ts)：${status.lastError}"
            }
            Text(
                text,
                color = statusColor,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(McShape.Small)
                    .background(statusBg.copy(alpha = 0.65f))
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            )
        }

        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { vm.syncLatestBackupToWebDavNow() },
                enabled = !syncing && !testing && config.webDavUrl.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = Mint),
                shape = McShape.ControlCompact,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Outlined.CloudUpload, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text("立即上传最新", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = {
                    showRemoteDialog = true
                    vm.loadWebDavRemoteBackups()
                },
                enabled = !syncing && config.webDavUrl.isNotBlank(),
                shape = McShape.ControlCompact
            ) {
                Icon(Icons.Outlined.Folder, contentDescription = null, tint = Indigo, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(4.dp))
                Text("云端列表", color = Indigo, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }

    // Card 2：高级同步时间与保留策略
    TonalSurfaceCard {
        CardHeaderRow(
            icon = Icons.Outlined.Schedule,
            iconBg = IndigoSoft,
            iconTint = Indigo,
            title = "同步时间与保留策略",
            trailing = {
                StatusDotPill(
                    text = if (scheduleMode == WebDavSyncScheduleMode.Interval) "按间隔" else "每天定时",
                    color = Indigo
                )
            }
        )
        Spacer(Modifier.height(10.dp))

        // 模式选择：按间隔（精确到分） / 每天固定时刻（HH:mm）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SegPill(
                text = "按间隔（精确到分）",
                selected = scheduleMode == WebDavSyncScheduleMode.Interval,
                modifier = Modifier.weight(1f)
            ) {
                scheduleMode = WebDavSyncScheduleMode.Interval
            }
            SegPill(
                text = "每天定时（时:分）",
                selected = scheduleMode == WebDavSyncScheduleMode.Daily,
                modifier = Modifier.weight(1f)
            ) {
                scheduleMode = WebDavSyncScheduleMode.Daily
            }
        }

        Spacer(Modifier.height(12.dp))
        if (scheduleMode == WebDavSyncScheduleMode.Interval) {
            Text(
                "当前间隔：每 ${WebDavBackupSyncer.formatIntervalMinutes(draftTotalIntervalMinutes)}（未满间隔不会重复上传）",
                fontSize = 11.5.sp,
                color = Indigo,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    15 to "15分",
                    30 to "30分",
                    60 to "1小时",
                    180 to "3小时",
                    360 to "6小时",
                    720 to "12小时",
                    1440 to "24小时"
                ).forEach { (mins, label) ->
                    SegPill(text = label, selected = draftTotalIntervalMinutes == mins) {
                        intervalHoursText = (mins / 60).toString()
                        intervalMinsText = (mins % 60).toString()
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = intervalHoursText,
                    onValueChange = { raw ->
                        val digits = raw.filter(Char::isDigit).take(3)
                        intervalHoursText = digits
                    },
                    label = { Text("小时 (0–168)", fontSize = 11.5.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = McShape.ControlCompact,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = intervalMinsText,
                    onValueChange = { raw ->
                        val digits = raw.filter(Char::isDigit).take(2)
                        val v = digits.toIntOrNull()
                        intervalMinsText = if (v != null && v > 59) "59" else digits
                    },
                    label = { Text("分钟 (0–59)", fontSize = 11.5.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    shape = McShape.ControlCompact,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "支持精确到分钟（最短 5 分钟，最长 168 小时 / 7 天），如 1 小时 30 分钟或 45 分钟。",
                color = Muted,
                fontSize = 10.5.sp,
                lineHeight = 14.5.sp
            )
        } else {
            Text(
                "每天固定于 ${WebDavBackupSyncer.formatDailyTime(dailyHour, dailyMinute)}（本地时间）自动同步最新备份",
                fontSize = 11.5.sp,
                color = Indigo,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    (3 to 0) to "03:00",
                    (4 to 30) to "04:30",
                    (12 to 0) to "12:00",
                    (23 to 30) to "23:30"
                ).forEach { (hm, label) ->
                    SegPill(text = label, selected = dailyHour == hm.first && dailyMinute == hm.second) {
                        dailyHour = hm.first
                        dailyMinute = hm.second
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TimeNumberStepper(
                    label = "小时 (00–23)",
                    value = dailyHour,
                    range = 0..23,
                    onValueChange = { dailyHour = it },
                    modifier = Modifier.weight(1f)
                )
                Text(":", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Muted)
                TimeNumberStepper(
                    label = "分钟 (00–59)",
                    value = dailyMinute,
                    range = 0..59,
                    onValueChange = { dailyMinute = it },
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                "每天固定时刻模式下，未到设定时刻前本地自动备份不会提前上传云端；手动点击「立即上传」不受限制。",
                color = Muted,
                fontSize = 10.5.sp,
                lineHeight = 14.5.sp
            )
        }

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = Line.copy(alpha = 0.65f))
        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("仅在 Wi-Fi 下自动同步", fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                Text("防止存档压缩包消耗移动流量（手动点击上传不受限）", fontSize = 10.5.sp, color = Muted)
            }
            McSwitch(checked = wifiOnly, onCheckedChange = { wifiOnly = it })
        }

        Spacer(Modifier.height(10.dp))
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("远端保留最近份数", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text("$keepCount 份", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Indigo)
            }
            Slider(
                value = keepCount.toFloat(),
                onValueChange = { keepCount = it.roundToInt().coerceIn(1, 30) },
                valueRange = 1f..30f,
                colors = SliderDefaults.colors(thumbColor = Indigo, activeTrackColor = Indigo)
            )
        }
    }

    // Card 3：服务器连接配置（已填地址时默认折叠，减少视觉压迫）
    val configArrowDeg by animateFloatAsState(
        targetValue = if (serverConfigExpanded) 180f else 0f,
        animationSpec = tween(200, easing = FastOutSlowInEasing),
        label = "webdav_conn_arrow"
    )
    TonalSurfaceCard(contentPadding = PaddingValues(0.dp), animateSize = false) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { serverConfigExpanded = !serverConfigExpanded }
                .padding(horizontal = McSpacing.CardInner, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconBadge(
                icon = Icons.Outlined.Settings,
                containerColor = FieldBg,
                contentColor = Indigo,
                size = 32.dp,
                iconSize = 16.dp,
                cornerRadius = 10.dp
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("服务器与账号配置", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                val hostSummary = runCatching { URI(url.trim()).host }.getOrNull()
                    ?.takeIf { it.isNotBlank() }
                    ?.let { "$it · ${remotePath.trim().ifEmpty { "/MinexaBackups" }}" }
                    ?: "未填写 WebDAV 地址，点此展开配置"
                Text(
                    hostSummary,
                    fontSize = 10.5.sp,
                    color = Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                if (serverConfigExpanded) "收起" else "展开",
                fontSize = 11.sp,
                color = Indigo,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.width(2.dp))
            Icon(
                Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = Indigo,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { rotationZ = configArrowDeg }
            )
        }

        AnimatedVisibility(
            visible = serverConfigExpanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = McSpacing.CardInner)
                    .padding(bottom = McSpacing.CardInner),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HorizontalDivider(color = Line.copy(alpha = 0.65f))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("快捷模板：", fontSize = 11.sp, color = Muted)
                    Surface(
                        onClick = {
                            url = WebDavBackupTarget.PRESET_JIANGUOYUN
                            if (remotePath.isBlank() || remotePath == "/") remotePath = "/MinexaBackups"
                        },
                        shape = McShape.Circle,
                        color = IndigoSoft
                    ) {
                        Text(
                            "坚果云",
                            color = Indigo,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    Surface(
                        onClick = { url = WebDavBackupTarget.PRESET_NEXTCLOUD_TEMPLATE },
                        shape = McShape.Circle,
                        color = MintSoft
                    ) {
                        Text(
                            "Nextcloud",
                            color = Mint,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }

                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("WebDAV 地址 (URL)", fontSize = 12.sp) },
                    placeholder = { Text("https://dav.jianguoyun.com/dav/", fontSize = 11.5.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    shape = McShape.ControlCompact,
                    modifier = Modifier.fillMaxWidth()
                )
                if (url.trim().startsWith("http://", ignoreCase = true)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(McShape.Small)
                            .background(CoralSoft.copy(alpha = 0.72f))
                            .border(1.dp, Coral.copy(alpha = 0.35f), McShape.Small)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Icon(
                            Icons.Outlined.Warning,
                            contentDescription = null,
                            tint = Coral,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            "当前使用明文 HTTP 协议，WebDAV 账号密码将在网络中明文传输；仅建议在受信任的局域网内使用，公网请务必改用 HTTPS。",
                            color = Coral,
                            fontSize = 10.5.sp,
                            lineHeight = 14.5.sp
                        )
                    }
                }
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("用户名 / 账号邮箱", fontSize = 12.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    shape = McShape.ControlCompact,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = passwordInput,
                    onValueChange = { passwordInput = it },
                    label = {
                        Text(
                            if (hasSavedPwd) "应用密码（留空则沿用已加密密码）" else "应用密码（坚果云请填专用应用密码）",
                            fontSize = 12.sp
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = if (revealPwd) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { revealPwd = !revealPwd }) {
                            Icon(
                                if (revealPwd) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    },
                    shape = McShape.ControlCompact,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = remotePath,
                    onValueChange = { remotePath = it },
                    label = { Text("远端保存目录", fontSize = 12.sp) },
                    placeholder = { Text("/MinexaBackups", fontSize = 11.5.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    shape = McShape.ControlCompact,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    "密码经 AndroidKeyStore 硬件加密存储，绝不写入明文配置或日志。",
                    color = Muted,
                    fontSize = 10.5.sp
                )
            }
        }
    }

    // 底部统一「测试连接 + 保存配置」操作栏（修改任意时间或账号项均可直接保存）
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = McSpacing.Page, vertical = McSpacing.CardGap),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OutlinedButton(
            onClick = { vm.testWebDavConnection(url, username, passwordInput, remotePath) },
            enabled = !testing && !syncing && url.isNotBlank(),
            shape = McShape.ControlCompact,
            modifier = Modifier
                .weight(1f)
                .height(42.dp)
        ) {
            if (testing) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Indigo)
                Spacer(Modifier.width(5.dp))
            }
            Text("测试连接", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
        }
        Button(
            onClick = {
                vm.saveWebDavConfig(
                    enabled = enabled,
                    url = url,
                    username = username,
                    newPassword = passwordInput.takeIf { it.isNotEmpty() },
                    remotePath = remotePath,
                    keepCount = keepCount,
                    scheduleMode = scheduleMode,
                    syncIntervalMinutes = draftTotalIntervalMinutes,
                    dailyHour = dailyHour,
                    dailyMinute = dailyMinute,
                    wifiOnly = wifiOnly
                )
                passwordInput = ""
            },
            colors = ButtonDefaults.buttonColors(containerColor = Indigo),
            shape = McShape.ControlCompact,
            modifier = Modifier
                .weight(1.3f)
                .height(42.dp)
        ) {
            Text(
                if (hasUnsavedChanges) "保存配置 *" else "保存配置",
                color = Color.White,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }

    if (showRemoteDialog) {
        AppDialog(
            onDismissRequest = { showRemoteDialog = false },
            title = { Text("云端 WebDAV 备份", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (listing) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Indigo)
                            Text("正在读取云端目录…", fontSize = 12.sp, color = Muted)
                        }
                    } else if (remoteFiles.isEmpty()) {
                        Text("当前实例在云端暂无备份文件。", fontSize = 12.sp, color = Muted)
                    } else {
                        remoteFiles.forEach { entry ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(McShape.Row)
                                    .background(FieldGray.copy(alpha = 0.55f))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        entry.name,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val sizeLabel = when {
                                        entry.sizeBytes <= 0L -> "--"
                                        entry.sizeBytes < 1024L -> "${entry.sizeBytes} B"
                                        entry.sizeBytes < 1024L * 1024L ->
                                            String.format(Locale.US, "%.1f KB", entry.sizeBytes / 1024.0)
                                        else ->
                                            String.format(Locale.US, "%.2f MB", entry.sizeBytes / (1024.0 * 1024.0))
                                    }
                                    val timeLabel = WebDavBackupTarget.formatRemoteLastModified(
                                        lastModifiedMs = entry.lastModifiedMs,
                                        fallbackRaw = entry.lastModifiedText
                                    )
                                    Text(
                                        listOfNotNull(sizeLabel, timeLabel.takeIf { it.isNotBlank() }).joinToString(" · "),
                                        fontSize = 10.sp,
                                        color = Muted
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                                TextButton(
                                    onClick = {
                                        showRemoteDialog = false
                                        vm.downloadWebDavBackupToLocal(entry.name, entry.instanceId)
                                    },
                                    enabled = !syncing
                                ) {
                                    Text("拉回本地", color = Indigo, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showRemoteDialog = false }) {
                    Text(stringResource(R.string.s620), color = Indigo, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }
}

@Composable
private fun TimeNumberStepper(
    label: String,
    value: Int,
    range: IntRange,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(McShape.Row)
            .background(FieldBg)
            .border(1.dp, Line.copy(alpha = 0.7f), McShape.Row)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, fontSize = 10.sp, color = Muted)
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(McShape.Small)
                    .background(IndigoSoft)
                    .clickable {
                        val next = if (value - 1 < range.first) range.last else value - 1
                        onValueChange(next)
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("−", color = Indigo, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
            Text(
                String.format(Locale.US, "%02d", value),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(McShape.Small)
                    .background(IndigoSoft)
                    .clickable {
                        val next = if (value + 1 > range.last) range.first else value + 1
                        onValueChange(next)
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("+", color = Indigo, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun BackupScopeCheckRow(
    item: BackupScopeItem,
    checked: Boolean,
    previewText: String?,
    onToggle: () -> Unit
) {
    val bg = if (checked) IndigoSoft.copy(alpha = 0.55f) else FieldBg
    val border = if (checked) Indigo.copy(alpha = 0.45f) else Line.copy(alpha = 0.7f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(McShape.Row)
            .background(bg)
            .border(1.dp, border, McShape.Row)
            .clickable { onToggle() }
            .padding(horizontal = 11.dp, vertical = 9.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .padding(top = 1.dp)
                .size(18.dp)
                .clip(McShape.Small)
                .background(if (checked) Indigo else Color.Transparent)
                .border(1.5.dp, if (checked) Indigo else Muted.copy(alpha = 0.6f), McShape.Small),
            contentAlignment = Alignment.Center
        ) {
            if (checked) {
                Icon(
                    Icons.Outlined.Check,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.displayName,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(1.dp))
            Text(
                item.summary,
                fontSize = 10.5.sp,
                color = Muted,
                lineHeight = 14.sp
            )
            if (previewText != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    previewText,
                    fontSize = 10.sp,
                    color = if (checked) Indigo else Muted.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun formatNextRunText(nextRunMs: Long): String {
    val zone = ZoneId.systemDefault()
    val target = Instant.ofEpochMilli(nextRunMs).atZone(zone)
    val today = LocalDate.now(zone)
    val hm = target.format(DateTimeFormatter.ofPattern("HH:mm", Locale.US))
    return when (target.toLocalDate()) {
        today -> "今天 $hm"
        today.plusDays(1) -> "明天 $hm"
        else -> target.format(DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.US))
    }
}

@Composable
private fun BackupKindTag(text: String, bg: Color, fg: Color) {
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
            maxLines = 1
        )
    }
}

private fun scopeShortLabel(item: BackupScopeItem): String = when (item) {
    BackupScopeItem.Worlds -> "世界"
    BackupScopeItem.Configs -> "配置"
    BackupScopeItem.Addons -> "模组/插件"
    BackupScopeItem.Core -> "核心"
    BackupScopeItem.OtherFiles -> "其他"
}

/** 友好显示文件大小 */
private fun formatBytesCompat(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    if (bytes < 1024 * 1024) return "%.1f KB".format(bytes / 1024.0)
    return "%.1f MB".format(bytes / 1024.0 / 1024.0)
}

private fun formatBackupTime(parsed: Long, modified: Long, unknownLabel: String): String {
    val time = parsed.takeIf { it > 0 } ?: modified
    return if (time > 0) SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(time)) else unknownLabel
}

@Composable
private fun autoBackupTypeLabel(type: AutoBackupType): String = when (type) {
    AutoBackupType.World -> stringResource(R.string.bk_type_world)
    AutoBackupType.Custom -> "自定义范围"
    AutoBackupType.Server -> stringResource(R.string.bk_type_server)
}

@Composable
private fun originLabel(origin: BackupManager.BackupOrigin?): String = when (origin) {
    BackupManager.BackupOrigin.Manual -> stringResource(R.string.bk_origin_manual)
    BackupManager.BackupOrigin.Automatic -> stringResource(R.string.bk_origin_auto)
    null -> stringResource(R.string.bk_origin_history)
}

@Preview(name = "BackupKindTag · Light", showBackground = true)
@Preview(name = "BackupKindTag · Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PreviewBackupTags() {
    PreviewPane {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BackupKindTag("世界备份", MintSoft, Mint)
            BackupKindTag("完整服务器", IndigoSoft, Indigo)
            BackupKindTag("自动", FieldBg, Muted)
        }
    }
}
