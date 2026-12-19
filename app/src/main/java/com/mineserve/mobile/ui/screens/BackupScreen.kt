package com.mineserve.mobile.ui.screens

import android.content.res.Configuration
import android.net.Uri
import com.mineserve.mobile.ui.components.rememberSafeLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.R
import com.mineserve.mobile.data.AutoBackupType
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.server.BackupManager
import com.mineserve.mobile.ui.CardHeaderRow
import com.mineserve.mobile.ui.DebouncedTextField
import com.mineserve.mobile.ui.EmptyHint
import com.mineserve.mobile.ui.IconBadge
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.SegPill
import com.mineserve.mobile.ui.StatusDotPill
import com.mineserve.mobile.ui.SubPageTopHeader
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.WarnNote
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.components.skinButtonColors
import com.mineserve.mobile.ui.components.skinTileOverlay
import com.mineserve.mobile.ui.pageSurface
import com.mineserve.mobile.ui.preview.PreviewPane
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
import com.mineserve.mobile.ui.theme.FieldBg
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.LocalGlassEnabled
import com.mineserve.mobile.ui.theme.McIcon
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Suppress("UNUSED_PARAMETER")
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackupScreen(vm: McViewModel, onBack: () -> Unit = {}) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val haptic = rememberTickHaptic()
    val glass = LocalGlassEnabled.current

    val isBootstrapped by vm.isBootstrapped.collectAsState()
    val config by vm.config.collectAsState()
    val snapshots by vm.snapshots.collectAsState()
    var isSnapshotting by remember { mutableStateOf(false) }
    var showDeleteWorldConfirm by remember { mutableStateOf(false) }

    var hasStoragePerm by remember {
        mutableStateOf(com.mineserve.mobile.server.ExternalBackupStore.hasPermission(context))
    }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        val now = com.mineserve.mobile.server.ExternalBackupStore.hasPermission(context)
        if (hasStoragePerm != now) {
            hasStoragePerm = now
        }
        onPauseOrDispose {}
    }
    var extBackups by remember { mutableStateOf<List<java.io.File>>(emptyList()) }
    fun refreshExtBackups() {
        extBackups = com.mineserve.mobile.server.ExternalBackupStore.listBackups()
    }
    LaunchedEffect(Unit) { refreshExtBackups() }

    val importLauncher = rememberSafeLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { vm.importBackupToExternal(it) }
    }

    var pendingDeleteBackup by remember { mutableStateOf<String?>(null) }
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

    LaunchedEffect(Unit) { vm.loadSnapshots() }
    LaunchedEffect(Unit) { vm.errorFlow.collectLatest { snackbarHostState.showSnackbar(it) } }
    LaunchedEffect(Unit) { vm.messageFlow.collectLatest { snackbarHostState.showSnackbar(it) } }

    var exportTarget by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberSafeLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        uri?.let { target -> exportTarget?.let { vm.exportSnapshotToUri(it, target) } }
        exportTarget = null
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

            // ── 权限引导横幅（未授权时显示）───────────────────────
            if (!hasStoragePerm) {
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
                        onClick = { haptic(); openPermissionSettings() },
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

            // ── 1. 自动备份策略 ──────────────────────────────────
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
                Spacer(Modifier.height(McSpacing.CardHeaderCompact))
                Text(stringResource(R.string.bk_auto_desc), color = Muted, fontSize = 11.sp, lineHeight = 15.sp)
                Spacer(Modifier.height(McSpacing.CardHeader))

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(McSpacing.Row),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        0 to stringResource(R.string.bk_off),
                        30 to stringResource(R.string.bk_30m),
                        60 to stringResource(R.string.bk_1h),
                        180 to stringResource(R.string.bk_3h)
                    ).forEach { (minutes, label) ->
                        SegPill(text = label, selected = config.autoBackupIntervalMin == minutes) {
                            vm.setAutoBackupInterval(minutes)
                        }
                    }
                }
                Spacer(Modifier.height(McSpacing.Row))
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

                Spacer(Modifier.height(McSpacing.Section))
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
                    OutlinedTextField(
                        value = config.maxSnapshots.toString(),
                        onValueChange = { vm.setMaxSnapshots(it.toIntOrNull() ?: config.maxSnapshots) },
                        label = { Text(stringResource(R.string.bk_keep_count), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        singleLine = true,
                        shape = McShape.ControlCompact,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .skinTileOverlay(SkinTileSlots.INPUT_FIELD, McShape.ControlCompact)
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.bk_range_hint), color = Muted, fontSize = 10.5.sp, lineHeight = 14.5.sp)
            }

            // ── 2. 手动世界备份 ──────────────────────────────────
            TonalSurfaceCard {
                CardHeaderRow(
                    icon = Icons.Outlined.Save,
                    iconBg = MintSoft,
                    iconTint = Mint,
                    title = stringResource(R.string.bk_manual_title)
                )
                Spacer(Modifier.height(McSpacing.CardHeader))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(McShape.Row)
                        .background(FieldBg)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Outlined.Folder,
                        contentDescription = null,
                        tint = Muted,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(R.string.bk_save_to),
                        color = Muted,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(McSpacing.Section))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(McSpacing.Row)
                ) {
                    Button(
                        onClick = {
                            haptic()
                            val core = config.installedCores
                                .find { it.name == config.activeCoreName }?.core
                            scope.launch {
                                val cmds = core?.consoleSaveCommands ?: listOf("save-all")
                                for (c in cmds) {
                                    vm.sendCommand(c)
                                    if (cmds.size > 1) delay(600)
                                }
                                val text = core?.consoleSaveCommandText ?: "save-all"
                                snackbarHostState.showSnackbar(context.getString(R.string.s327, text))
                            }
                        },
                        enabled = isBootstrapped,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (glass) Color.Transparent else IndigoSoft,
                            contentColor = Indigo,
                            disabledContainerColor = FieldBg,
                            disabledContentColor = Muted.copy(alpha = 0.55f)
                        ),
                        shape = McShape.ControlCompact,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .pressScale(0.96f, enabled = isBootstrapped)
                            .frostedGlass(McShape.ControlCompact, enabled = glass && isBootstrapped, withRim = false)
                    ) {
                        Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(McIcon.Inline))
                        Spacer(Modifier.width(5.dp))
                        Text(stringResource(R.string.s328), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = {
                            haptic()
                            isSnapshotting = true
                            scope.launch {
                                val path = vm.createSnapshot()
                                isSnapshotting = false
                                val msg = if (path != null) context.getString(R.string.s329, path) else context.getString(R.string.s330)
                                snackbarHostState.showSnackbar(msg)
                                refreshExtBackups()
                            }
                        },
                        enabled = isBootstrapped && !isSnapshotting,
                        colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                        shape = McShape.ControlCompact,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .pressScale(0.96f, enabled = isBootstrapped && !isSnapshotting)
                            .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact)
                    ) {
                        if (isSnapshotting) {
                            CircularProgressIndicator(
                                Modifier.size(15.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(Icons.Outlined.Archive, contentDescription = null, modifier = Modifier.size(McIcon.Inline))
                            Spacer(Modifier.width(5.dp))
                            Text(stringResource(R.string.s331), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // ── 3. 外部备份 ──────────────────────────────────────
            TonalSurfaceCard {
                CardHeaderRow(
                    icon = Icons.Outlined.FolderZip,
                    iconBg = IndigoSoft,
                    iconTint = Indigo,
                    title = stringResource(R.string.backup_ext_title)
                )
                Spacer(Modifier.height(McSpacing.CardHeaderCompact))
                Text(stringResource(R.string.backup_ext_hint), color = Muted, fontSize = 11.sp, lineHeight = 15.sp)
                Spacer(Modifier.height(McSpacing.Section))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(McSpacing.Row)
                ) {
                    Button(
                        onClick = { haptic(); vm.backupWorldToExternal() },
                        enabled = isBootstrapped && hasStoragePerm,
                        colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                        shape = McShape.ControlCompact,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp)
                            .pressScale(0.96f, enabled = isBootstrapped && hasStoragePerm)
                            .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact)
                    ) {
                        Text(stringResource(R.string.backup_ext_world), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { haptic(); vm.backupServerToExternal() },
                        enabled = isBootstrapped && hasStoragePerm,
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
                            .pressScale(0.96f, enabled = isBootstrapped && hasStoragePerm)
                            .frostedGlass(McShape.ControlCompact, enabled = glass && isBootstrapped && hasStoragePerm, withRim = false)
                    ) {
                        Text(stringResource(R.string.backup_ext_server), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.height(McSpacing.Row))
                Text(stringResource(R.string.backup_ext_refresh_hint), color = Muted, fontSize = 10.5.sp)
                Spacer(Modifier.height(McSpacing.Row))
                val renameRuleClean = stringResource(R.string.backup_ext_rename_rule)
                    .trimStart { it == '⚠' || it == '\uFE0F' || it == ' ' }
                WarnNote(renameRuleClean)
            }

            // ── 4. 外部备份文件列表 ──────────────────────────────
            TonalSurfaceCard(contentPadding = PaddingValues(0.dp)) {
                CardHeaderRow(
                    icon = Icons.Outlined.Archive,
                    iconBg = IndigoSoft,
                    iconTint = Indigo,
                    title = stringResource(R.string.backup_ext_list_title, extBackups.size),
                    modifier = Modifier.padding(
                        start = McSpacing.CardInner,
                        end = McSpacing.CardInner,
                        top = McSpacing.CardInner,
                        bottom = McSpacing.CardHeader
                    ),
                    trailing = {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            IconButton(
                                onClick = { haptic(); importLauncher.launch(arrayOf("application/zip")) },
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
                                onClick = { haptic(); refreshExtBackups() },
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
                        val isWorld = info.kind == BackupManager.BackupKind.World
                        val kindLabel = if (isWorld) stringResource(R.string.bk_type_world) else stringResource(R.string.bk_type_server)
                        val corePart = if (!isWorld) stringResource(R.string.bk_core_prefix, info.coreTag ?: "—") else ""
                        val metaText = "${stringResource(R.string.bk_dir_prefix, info.dirName ?: "—")}$corePart · " +
                            "${formatBackupTime(info.createdTime, f.lastModified(), stringResource(R.string.bk_unknown_time))} · ${formatBytesCompat(f.length())}"

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = McSpacing.CardInner, vertical = 11.dp),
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
                                    BackupKindTag(
                                        text = kindLabel,
                                        bg = if (isWorld) MintSoft else IndigoSoft,
                                        fg = if (isWorld) Mint else Indigo
                                    )
                                    BackupKindTag(
                                        text = originLabel(info.origin),
                                        bg = FieldBg,
                                        fg = Muted
                                    )
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    metaText,
                                    color = Muted,
                                    fontSize = 10.sp,
                                    style = TextStyle(fontFeatureSettings = "tnum"),
                                    lineHeight = 14.sp
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .pressScale(0.95f, enabled = isBootstrapped)
                                    .clip(McShape.Small)
                                    .background(if (isBootstrapped) IndigoSoft else FieldBg)
                                    .clickable(enabled = isBootstrapped) {
                                        haptic()
                                        if (isWorld) vm.restoreWorldFromExternal(f.name)
                                        else vm.requestRestoreServer(f.name)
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
                            Spacer(Modifier.width(4.dp))
                            IconButton(
                                onClick = { pendingDeleteBackup = f.name },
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
                }
            }

            // ── 5. 世界目录管理（删除世界文件夹）──────────────────
            TonalSurfaceCard {
                CardHeaderRow(
                    icon = Icons.Outlined.DeleteOutline,
                    iconBg = CoralSoft,
                    iconTint = Coral,
                    title = stringResource(R.string.ui_world_delete)
                )
                Spacer(Modifier.height(McSpacing.CardHeaderCompact))
                Text(
                    stringResource(R.string.ui_world_delete_hint),
                    color = Muted,
                    fontSize = 11.sp,
                    lineHeight = 15.5.sp
                )
                Spacer(Modifier.height(McSpacing.Section))
                Button(
                    onClick = { haptic(); showDeleteWorldConfirm = true },
                    enabled = isBootstrapped,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (glass) Color.Transparent else CoralSoft,
                        contentColor = Coral,
                        disabledContainerColor = FieldBg,
                        disabledContentColor = Muted.copy(alpha = 0.55f)
                    ),
                    shape = McShape.ControlCompact,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .pressScale(0.97f, enabled = isBootstrapped)
                        .frostedGlass(McShape.ControlCompact, enabled = glass && isBootstrapped, withRim = false)
                ) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(McIcon.Inline))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.ui_world_delete), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            // ── 6. 历史私有快照 ──────────────────────────────────
            TonalSurfaceCard(contentPadding = PaddingValues(0.dp)) {
                CardHeaderRow(
                    icon = Icons.Outlined.History,
                    iconBg = FieldBg,
                    iconTint = Muted,
                    title = stringResource(R.string.bk_snapshots_title, snapshots.size),
                    modifier = Modifier.padding(
                        start = McSpacing.CardInner,
                        end = McSpacing.CardInner,
                        top = McSpacing.CardInner,
                        bottom = McSpacing.CardHeader
                    ),
                    trailing = {
                        IconButton(
                            onClick = { haptic(); vm.loadSnapshots() },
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
                )
                HorizontalDivider(color = Line.copy(alpha = 0.7f))

                if (snapshots.isEmpty()) {
                    EmptyHint(icon = Icons.Outlined.History, text = stringResource(R.string.s334))
                } else {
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
                                onClick = {
                                    exportTarget = snap.name
                                    if (!exportLauncher.launch(snap.name)) {
                                        exportTarget = null
                                    }
                                },
                                modifier = Modifier.size(McIcon.TouchCompact)
                            ) {
                                Icon(Icons.Outlined.FileDownload, stringResource(R.string.s335), tint = Indigo, modifier = Modifier.size(McIcon.Action))
                            }
                            IconButton(
                                onClick = { pendingRestoreSnapshot = snap.name },
                                modifier = Modifier.size(McIcon.TouchCompact)
                            ) {
                                Icon(Icons.Outlined.Restore, stringResource(R.string.s337), tint = Indigo, modifier = Modifier.size(McIcon.Action))
                            }
                            IconButton(
                                onClick = { pendingDeleteSnapshot = snap.name },
                                modifier = Modifier.size(McIcon.TouchCompact)
                            ) {
                                Icon(Icons.Outlined.Delete, stringResource(R.string.s339), tint = Coral, modifier = Modifier.size(McIcon.Action))
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }

    // ── 对话框（保留全部既有二次确认逻辑）────────────────────────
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

    if (showDeleteWorldConfirm) {
        AppDialog(
            onDismissRequest = { showDeleteWorldConfirm = false },
            shape = McShape.Dialog,
            title = { Text(stringResource(R.string.ui_world_delete), fontSize = 15.sp, fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.ui_world_delete_hint), fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteWorldConfirm = false
                    vm.deleteWorldDirs()
                }) { Text(stringResource(R.string.s339), color = Coral) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteWorldConfirm = false }) {
                    Text(stringResource(R.string.s620))
                }
            }
        )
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
