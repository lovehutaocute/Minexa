package com.mineserve.mobile.ui.screens

import androidx.compose.ui.platform.LocalContext

import androidx.compose.ui.res.stringResource
import com.mineserve.mobile.R

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.automirrored.outlined.FactCheck
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.ui.HeaderBlock
import com.mineserve.mobile.ui.EmptyHint
import com.mineserve.mobile.ui.McCard
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.SegPill
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.Muted
import com.mineserve.mobile.data.AutoBackupType
import com.mineserve.mobile.server.BackupManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 待确认导入的来源（kind: folder / archive） */
private data class PendingImport(val kind: String, val uri: Uri)

@Composable
fun BackupScreen(vm: McViewModel, onBack: () -> Unit = {}) {
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val isBootstrapped by vm.isBootstrapped.collectAsState()
    val config by vm.config.collectAsState()
    val snapshots by vm.snapshots.collectAsState()
    var isSnapshotting by remember { mutableStateOf(false) }
    var showDeleteWorldConfirm by remember { mutableStateOf(false) }
    // 外部备份权限（每次进入页面检查）
    val hasStoragePerm = com.mineserve.mobile.server.ExternalBackupStore.hasPermission(context)
    // 外部备份文件列表
    var extBackups by remember { mutableStateOf<List<java.io.File>>(emptyList()) }
    fun refreshExtBackups() {
        extBackups = com.mineserve.mobile.server.ExternalBackupStore.listBackups()
    }
    LaunchedEffect(Unit) { refreshExtBackups() }
    // 导入备份（SAF 选择手机上的 zip 复制到外部目录）
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { vm.importBackupToExternal(it) }
    }
    // 待删除的外部备份文件（二次确认）
    var pendingDeleteBackup by remember { mutableStateOf<String?>(null) }
    // 待重命名的外部备份
    var pendingRenameBackup by remember { mutableStateOf<String?>(null) }
    var renameValue by remember { mutableStateOf("") }
    LaunchedEffect(pendingRenameBackup) { renameValue = pendingRenameBackup ?: "" }
    // 权限引导对话框（首次进入未授权弹一次）
    var showPermDialog by remember { mutableStateOf(false) }
    var permDialogShown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!hasStoragePerm && !permDialogShown) {
            permDialogShown = true
            showPermDialog = true
        }
    }
    // 跳转系统「所有文件访问」设置页
    val openPermissionSettings: () -> Unit = {
        try {
            val intent = android.content.Intent(
                android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                android.net.Uri.parse("package:" + context.packageName)
            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } catch (e: Exception) {
            // 部分 ROM 无此 Activity，回退到应用详情设置
            val intent = android.content.Intent(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:" + context.packageName)
            ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    LaunchedEffect(Unit) { vm.loadSnapshots() }
    // 收集错误/操作消息，修复"点击无响应"（此前未收集，还原/错误无任何反馈）
    LaunchedEffect(Unit) { vm.errorFlow.collectLatest { snackbarHostState.showSnackbar(it) } }
    LaunchedEffect(Unit) { vm.messageFlow.collectLatest { snackbarHostState.showSnackbar(it) } }

    // 快照导出到本地（SAF 自定义路径）
    var exportTarget by remember { mutableStateOf<String?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        uri?.let { target -> exportTarget?.let { vm.exportSnapshotToUri(it, target) } }
        exportTarget = null
    }

    // 导入服务器（SAF 文件夹 / 压缩包选择 → 确认对话框）
    val importingServer by vm.isImportingServer.collectAsState()
    var pendingImport by remember { mutableStateOf<PendingImport?>(null) }
    var importName by remember { mutableStateOf("") }
    val folderImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        uri?.let { pendingImport = PendingImport("folder", it) }
    }
    val archiveImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { pendingImport = PendingImport("archive", it) }
    }
    LaunchedEffect(pendingImport) {
        pendingImport?.let { p -> importName = vm.proposeImportName(p.kind, p.uri) ?: "" }
    }

    // 导入确认对话框（可修改服务器名称）
    if (pendingImport != null) {
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text(stringResource(R.string.import_server_title), fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text(stringResource(R.string.import_server_confirm_hint), color = Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = importName,
                        onValueChange = { importName = it },
                        label = { Text(stringResource(R.string.import_server_name_label)) },
                        singleLine = true
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(R.string.import_server_detect_hint), color = Muted, fontSize = 10.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val p = pendingImport!!
                    pendingImport = null
                    val name = importName.trim().ifBlank { null }
                    if (p.kind == "folder") vm.importServerFromFolder(p.uri, name)
                    else vm.importServerFromArchive(p.uri, name)
                }) {
                    Text(stringResource(R.string.import_server_confirm), color = Indigo, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) {
                    Text(stringResource(R.string.import_server_cancel), color = Muted)
                }
            }
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        // 嵌套在外层 McApp Scaffold 内：insets 已由外层消费，这里不再重复应用，避免顶部空白/白色遮挡
        contentWindowInsets = WindowInsets(0.dp)
    ) { paddingValues ->
        Column(
            modifier = Modifier.fillMaxSize().padding(paddingValues).verticalScroll(rememberScrollState())
        ) {
            HeaderBlock(eyebrow = stringResource(R.string.eyebrow_backup), title = stringResource(R.string.s324))

            McCard(title = stringResource(R.string.bk_auto_title)) {
                Text(stringResource(R.string.bk_auto_hint), color = Muted, fontSize = 11.sp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to stringResource(R.string.bk_off), 30 to stringResource(R.string.bk_30min), 60 to stringResource(R.string.bk_1hour), 180 to stringResource(R.string.bk_3hours)).forEach { (minutes, label) ->
                        SegPill(text = label, selected = config.autoBackupIntervalMin == minutes) {
                            vm.setAutoBackupInterval(minutes)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AutoBackupType.entries.forEach { type ->
                        SegPill(text = type.displayName, selected = config.autoBackupType == type) {
                            vm.setAutoBackupType(type)
                        }
                    }
                }
            }

            // 外部备份权限引导（未授权时显示，醒目样式）
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = if (config.autoBackupIntervalMin > 0) config.autoBackupIntervalMin.toString() else "",
                    onValueChange = { vm.setAutoBackupInterval(it.toIntOrNull() ?: 0) },
                    label = { Text(stringResource(R.string.bk_interval_custom)) },
                    singleLine = true,
                    modifier = Modifier.width(180.dp)
                )
                OutlinedTextField(
                    value = config.maxSnapshots.toString(),
                    onValueChange = { vm.setMaxSnapshots(it.toIntOrNull() ?: config.maxSnapshots) },
                    label = { Text(stringResource(R.string.bk_max_keep)) },
                    singleLine = true,
                    modifier = Modifier.width(150.dp)
                )
            }
            Text(stringResource(R.string.bk_auto_hint2), color = Muted, fontSize = 11.sp)

            if (!hasStoragePerm) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Coral.copy(alpha = 0.12f))
                        .border(1.dp, Coral, RoundedCornerShape(12.dp))
                        .padding(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("⚠️", fontSize = 20.sp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.backup_ext_perm_title),
                                color = Coral, fontSize = 14.sp, fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                stringResource(R.string.backup_ext_perm_content),
                                color = Muted, fontSize = 11.sp, lineHeight = 15.sp
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = { openPermissionSettings() },
                        colors = ButtonDefaults.buttonColors(containerColor = Coral),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            stringResource(R.string.backup_ext_perm_action) + " →",
                            color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // 首次进入未授权：弹框强制引导
            if (showPermDialog) {
                AlertDialog(
                    onDismissRequest = { showPermDialog = false },
                    title = { Text(stringResource(R.string.backup_ext_perm_title), fontWeight = FontWeight.Bold) },
                    text = {
                        Text(
                            stringResource(R.string.backup_ext_perm_content),
                            color = Muted, fontSize = 12.sp
                        )
                    },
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

            McCard(title = stringResource(R.string.bk_manual_world)) {
                Text(stringResource(R.string.bk_save_to), color = Muted, fontSize = 11.sp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            vm.sendCommand("save-all")
                            scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.s327)) }
                        },
                        enabled = isBootstrapped,
                        colors = ButtonDefaults.buttonColors(containerColor = Indigo),
                        shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f)
                    ) { Text(stringResource(R.string.s328), color = Color.White, fontSize = 12.sp) }
                    Button(
                        onClick = {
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
                        colors = ButtonDefaults.buttonColors(containerColor = Indigo),
                        shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f)
                    ) {
                        if (isSnapshotting) CircularProgressIndicator(Modifier.size(16.dp), Color.White, strokeWidth = 2.dp)
                        else Text(stringResource(R.string.s331), color = Color.White, fontSize = 12.sp)
                    }
                }
            }

            // 外部备份（保存到 /storage/emulated/0/世界与服务器的备份/，卸载保留）
            McCard(title = stringResource(R.string.backup_ext_title)) {
                Text(stringResource(R.string.backup_ext_hint), color = Muted, fontSize = 11.sp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { vm.backupWorldToExternal() },
                        enabled = isBootstrapped && hasStoragePerm,
                        colors = ButtonDefaults.buttonColors(containerColor = Indigo),
                        shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f)
                    ) { Text(stringResource(R.string.backup_ext_world), color = Color.White, fontSize = 12.sp) }
                    Button(
                        onClick = { vm.backupServerToExternal() },
                        enabled = isBootstrapped && hasStoragePerm,
                        colors = ButtonDefaults.buttonColors(containerColor = Coral),
                        shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f)
                    ) { Text(stringResource(R.string.backup_ext_server), color = Color.White, fontSize = 12.sp) }
                }
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.backup_ext_refresh_hint), color = Muted, fontSize = 10.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.backup_ext_rename_rule),
                    color = Coral, fontSize = 10.sp, lineHeight = 14.sp
                )
            }

            // 导入服务器（文件夹 / 压缩包）
            McCard(title = stringResource(R.string.import_server_title)) {
                Text(stringResource(R.string.import_server_hint), color = Muted, fontSize = 11.sp)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { folderImportLauncher.launch(null) },
                        enabled = isBootstrapped && !importingServer,
                        colors = ButtonDefaults.buttonColors(containerColor = Indigo),
                        shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.Folder, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.import_server_folder), color = Color.White, fontSize = 12.sp)
                    }
                    Button(
                        onClick = { archiveImportLauncher.launch(arrayOf("*/*")) },
                        enabled = isBootstrapped && !importingServer,
                        colors = ButtonDefaults.buttonColors(containerColor = Coral),
                        shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.Archive, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.import_server_archive), color = Color.White, fontSize = 12.sp)
                    }
                }
                if (importingServer) {
                    val importProgress by vm.importProgress.collectAsState()
                    Spacer(Modifier.height(8.dp))
                    val frac = importProgress
                    if (frac != null) {
                        LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(R.string.import_server_progress, (frac * 100).toInt()), color = Muted, fontSize = 11.sp)
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(4.dp))
                    }
                    Text(stringResource(R.string.import_server_busy), color = Muted, fontSize = 11.sp)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(R.string.import_server_strip_hint),
                    color = Coral, fontSize = 10.sp, lineHeight = 14.sp
                )
            }

            // 外部备份文件列表（导入/还原/删除）
            McCard(
                title = stringResource(R.string.backup_ext_list_title, extBackups.size),
                trailing = {
                    Row {
                        IconButton(onClick = { importLauncher.launch(arrayOf("application/zip")) }) {
                            Icon(Icons.Outlined.FileUpload, stringResource(R.string.backup_ext_import), tint = Indigo, modifier = Modifier.size(18.dp))
                        }
                        IconButton(onClick = { refreshExtBackups() }) {
                            Icon(Icons.Outlined.Refresh, stringResource(R.string.s333), tint = Indigo, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            ) {
                if (extBackups.isEmpty()) {
                    EmptyHint(icon = Icons.Outlined.Archive, text = stringResource(R.string.backup_ext_list_empty))
                } else {
                    extBackups.forEachIndexed { i, f ->
                        if (i > 0) Spacer(Modifier.height(6.dp))
                        val info = vm.externalBackupInfo(f)
                        val kindLabel = if (info.kind == BackupManager.BackupKind.World) stringResource(R.string.bk_kind_world) else stringResource(R.string.bk_kind_server)
                        val coreLabel = if (info.kind == BackupManager.BackupKind.Server) stringResource(R.string.bk_core_prefix, info.coreTag ?: "—") else ""
                        val detail = "$kindLabel · ${info.origin?.label ?: stringResource(R.string.bk_hist)} · ${stringResource(R.string.bk_dir_prefix, info.dirName ?: "—")}" +
                            "$coreLabel · ${formatBackupTime(info.createdTime, f.lastModified())} · ${formatBytesCompat(f.length())}"
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(f.name, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                                Text(detail, color = Muted, fontSize = 10.sp)
                            }
                            // 世界备份 → 还原世界；服务器备份 → 还原服务器（含重名检测）
                            TextButton(
                                onClick = {
                                    if (info.kind == BackupManager.BackupKind.World) {
                                        vm.restoreWorldFromExternal(f.name)
                                    } else {
                                        vm.requestRestoreServer(f.name)
                                    }
                                },
                                enabled = isBootstrapped
                            ) {
                                Text(stringResource(R.string.backup_ext_restore), color = Indigo, fontSize = 11.sp)
                            }
                            // 校验备份完整性
                            IconButton(
                                onClick = { vm.validateExternalBackup(f.name) },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.FactCheck, stringResource(R.string.bk_validate_btn), tint = Indigo, modifier = Modifier.size(16.dp))
                            }
                            // 重命名备份
                            IconButton(
                                onClick = { pendingRenameBackup = f.name },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Outlined.Edit, stringResource(R.string.bk_rename_btn), tint = Indigo, modifier = Modifier.size(16.dp))
                            }
                            // 删除备份（二次确认）
                            IconButton(
                                onClick = { pendingDeleteBackup = f.name },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Outlined.Delete, stringResource(R.string.backup_ext_delete), tint = Coral, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }

            // 删除外部备份二次确认
            if (pendingDeleteBackup != null) {
                AlertDialog(
                    onDismissRequest = { pendingDeleteBackup = null },
                    title = { Text(stringResource(R.string.backup_ext_delete_title), fontWeight = FontWeight.Bold) },
                    text = {
                        Text(
                            stringResource(R.string.backup_ext_delete_content, pendingDeleteBackup!!),
                            color = Muted, fontSize = 12.sp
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

            // 重命名外部备份对话框
            if (pendingRenameBackup != null) {
                AlertDialog(
                    onDismissRequest = { pendingRenameBackup = null },
                    title = { Text(stringResource(R.string.bk_rename_title), fontWeight = FontWeight.Bold) },
                    text = {
                        OutlinedTextField(
                            value = renameValue,
                            onValueChange = { renameValue = it },
                            label = { Text(stringResource(R.string.bk_rename_label)) },
                            singleLine = true
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            val old = pendingRenameBackup!!
                            pendingRenameBackup = null
                            vm.renameExternalBackup(old, renameValue.trim())
                            scope.launch { delay(500); refreshExtBackups() }
                        }) {
                            Text(stringResource(R.string.bk_ok), color = Coral, fontWeight = FontWeight.SemiBold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingRenameBackup = null }) {
                            Text(stringResource(R.string.bk_cancel), color = Muted)
                        }
                    }
                )
            }

            // 服务器还原重名冲突对话框
            val conflict by vm.restoreConflict.collectAsState()
            if (conflict != null) {
                AlertDialog(
                    onDismissRequest = { vm.dismissRestoreConflict() },
                    title = { Text(stringResource(R.string.backup_conflict_title), fontWeight = FontWeight.Bold) },
                    text = {
                        Text(
                            stringResource(R.string.backup_conflict_content, conflict!!.dirName),
                            color = Muted, fontSize = 12.sp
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

            // 世界管理（删除世界文件夹）
            McCard(title = stringResource(R.string.ui_world_delete)) {                Text(stringResource(R.string.ui_world_delete_hint), color = Muted, fontSize = 11.sp)
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { showDeleteWorldConfirm = true },
                    enabled = isBootstrapped,
                    colors = ButtonDefaults.buttonColors(containerColor = Coral),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(stringResource(R.string.ui_world_delete), color = Color.White, fontSize = 12.sp)
                }
            }

            // 旧应用私有快照仅保留读取、恢复和删除能力，不再创建新文件。
            McCard(
                title = stringResource(R.string.bk_snapshots_title, snapshots.size),
                trailing = {
                    IconButton(onClick = { vm.loadSnapshots() }) {
                        Icon(Icons.Outlined.Refresh, stringResource(R.string.s333), tint = Indigo, modifier = Modifier.size(18.dp))
                    }
                }
            ) {
                if (snapshots.isEmpty()) {
                    EmptyHint(icon = Icons.Outlined.Archive, text = stringResource(R.string.s334))
                } else {
                    snapshots.forEachIndexed { i, snap ->
                        if (i > 0) Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(snap.name, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                Text("${snap.sizeText} · ${snap.createdText}", color = Muted, fontSize = 10.sp)
                            }
                            IconButton(
                                onClick = {
                                    exportTarget = snap.name
                                    exportLauncher.launch(snap.name)
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Outlined.FileDownload, stringResource(R.string.s335), tint = Indigo, modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    vm.restoreSnapshot(snap.name)
                                    snackbarHostState.showSnackbar(context.getString(R.string.s336))
                                }
                            }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Outlined.Restore, stringResource(R.string.s337), tint = Indigo, modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    vm.deleteSnapshot(snap.name)
                                    vm.loadSnapshots()
                                    snackbarHostState.showSnackbar(context.getString(R.string.s338, snap.name))
                                }
                            }, modifier = Modifier.size(32.dp)) {
                                Icon(Icons.Outlined.Delete, stringResource(R.string.s339), tint = Coral, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    // 删除世界文件夹二次确认
    if (showDeleteWorldConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteWorldConfirm = false },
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

/** 友好显示文件大小 */
private fun formatBytesCompat(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    if (bytes < 1024 * 1024) return "%.1f KB".format(bytes / 1024.0)
    return "%.1f MB".format(bytes / 1024.0 / 1024.0)
}

private fun formatBackupTime(parsed: Long, modified: Long): String {
    val time = parsed.takeIf { it > 0 } ?: modified
    return if (time > 0) SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(time)) else "未知时间"
}