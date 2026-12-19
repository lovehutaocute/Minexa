package com.mineserve.mobile.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.mineserve.mobile.ui.components.rememberSafeLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.mineserve.mobile.R
import com.mineserve.mobile.data.AutomationFrequency
import com.mineserve.mobile.data.AutomationLogEntry
import com.mineserve.mobile.data.AutomationRunStatus
import com.mineserve.mobile.data.AutomationScheduler
import com.mineserve.mobile.data.AutomationServerCondition
import com.mineserve.mobile.data.AutomationTask
import com.mineserve.mobile.data.AutomationTaskType
import com.mineserve.mobile.data.AutomationTriggerType
import com.mineserve.mobile.data.AutomationTunnelScope
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.service.KeepAliveWatchdog
import com.mineserve.mobile.service.McForegroundService
import com.mineserve.mobile.ui.CardHeaderRow
import com.mineserve.mobile.ui.ConfirmDialog
import com.mineserve.mobile.ui.EmptyHint
import com.mineserve.mobile.ui.IconBadge
import com.mineserve.mobile.ui.McSwitch
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.StatusDotPill
import com.mineserve.mobile.ui.SubPageTopHeader
import com.mineserve.mobile.ui.TonalSurfaceCard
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
import java.util.UUID

/**
 * 自动化页：管理定时/事件自动化任务、后台调度与权限状态、执行历史、停服备份与待机唤醒。
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun AutomationScreen(
    vm: McViewModel,
    onBack: () -> Unit,
    onOpenKeepAlive: () -> Unit = {}
) {
    val context = LocalContext.current
    val config by vm.config.collectAsState()
    val serverState by vm.serverState.collectAsState()
    val history by vm.automationHistory.collectAsState()
    val runningTaskIds by vm.runningAutomationTaskIds.collectAsState()

    val tasks = config.automationTasks
    val enabledCount = tasks.count { it.enabled }
    val haptic = rememberTickHaptic()
    val snackbarHostState = remember { SnackbarHostState() }

    var showEditor by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<AutomationTask?>(null) }
    var isNewFromTemplate by remember { mutableStateOf(false) }
    var pendingDeleteTask by remember { mutableStateOf<AutomationTask?>(null) }

    // 权限与后台服务实时探测
    var exactAlarmOk by remember { mutableStateOf(AutomationScheduler.canScheduleExactAlarms(context)) }
    var batteryExempt by remember { mutableStateOf(isAutomationBatteryExempt(context)) }
    var notifGranted by remember { mutableStateOf(isNotificationGranted(context)) }
    var serviceRunning by remember { mutableStateOf(McForegroundService.isRunning) }

    fun refreshBgPermissions() {
        exactAlarmOk = AutomationScheduler.canScheduleExactAlarms(context)
        batteryExempt = isAutomationBatteryExempt(context)
        notifGranted = isNotificationGranted(context)
        serviceRunning = McForegroundService.isRunning
    }

    val notifPermissionLauncher = rememberSafeLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        unavailableMessageRes = R.string.err_activity_not_found_generic
    ) { granted ->
        notifGranted = granted || isNotificationGranted(context)
    }

    LifecycleResumeEffect(Unit) {
        refreshBgPermissions()
        onPauseOrDispose {}
    }

    LaunchedEffect(Unit) {
        while (true) {
            refreshBgPermissions()
            delay(5_000L)
        }
    }

    LaunchedEffect(Unit) {
        vm.messageFlow.collectLatest { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        vm.errorFlow.collectLatest { snackbarHostState.showSnackbar(it) }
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
        ) {
            SubPageTopHeader(
                title = stringResource(R.string.automation_title),
                subtitle = stringResource(R.string.auto_header_sub),
                statusBarPadding = true,
                trailing = {
                    StatusDotPill(
                        text = if (enabledCount > 0) {
                            stringResource(R.string.auto_active_pill, enabledCount)
                        } else {
                            stringResource(R.string.auto_none_active_pill)
                        },
                        color = if (enabledCount > 0) Mint else Muted,
                        pulsing = enabledCount > 0
                    )
                }
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                // ── 1. 后台调度与权限诊断卡 ───────────────────────────
                BackgroundPermissionCard(
                    exactAlarmOk = exactAlarmOk,
                    batteryExempt = batteryExempt,
                    notifGranted = notifGranted,
                    serviceRunning = serviceRunning,
                    onRequestExactAlarm = { openExactAlarmSettings(context) },
                    onRequestBattery = { openBatteryExemptionSettings(context) },
                    onRequestNotification = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onFixKeepAlive = {
                        vm.startKeepAliveService()
                        refreshBgPermissions()
                        onOpenKeepAlive()
                    }
                )

                // ── 2. 推荐场景快捷模板 ───────────────────────────────
                QuickTemplatesCard(
                    onPickTemplate = { template ->
                        haptic()
                        editing = template
                        isNewFromTemplate = true
                        showEditor = true
                    }
                )

                // ── 3. 自动化任务列表卡 ───────────────────────────────
                TonalSurfaceCard {
                    CardHeaderRow(
                        icon = Icons.Outlined.Schedule,
                        iconBg = IndigoSoft,
                        iconTint = Indigo,
                        title = stringResource(R.string.automation_tasks_title),
                        trailing = {
                            IconButton(
                                onClick = {
                                    haptic()
                                    editing = null
                                    isNewFromTemplate = false
                                    showEditor = true
                                },
                                modifier = Modifier
                                    .size(McIcon.TouchCompact)
                                    .clip(McShape.Small)
                                    .background(IndigoSoft)
                            ) {
                                Icon(
                                    Icons.Outlined.Add,
                                    contentDescription = stringResource(R.string.automation_add_task),
                                    tint = Indigo,
                                    modifier = Modifier.size(McIcon.Action)
                                )
                            }
                        }
                    )
                    Spacer(Modifier.height(McSpacing.CardHeaderCompact))
                    Text(
                        stringResource(R.string.automation_tasks_hint),
                        color = Muted,
                        fontSize = 11.sp,
                        lineHeight = 15.5.sp
                    )
                    Spacer(Modifier.height(McSpacing.Section))

                    if (tasks.isEmpty()) {
                        EmptyHint(Icons.Outlined.Schedule, stringResource(R.string.automation_task_empty))
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(McSpacing.Row)) {
                            tasks.forEach { task ->
                                AutomationTaskCard(
                                    task = task,
                                    isRunning = runningTaskIds.contains(task.id),
                                    onToggle = { vm.setAutomationTaskEnabled(task.id, it) },
                                    onRunNow = { vm.runAutomationTaskNow(task.id) },
                                    onEdit = {
                                        editing = task
                                        isNewFromTemplate = false
                                        showEditor = true
                                    },
                                    onDelete = { pendingDeleteTask = task }
                                )
                            }
                        }
                        Spacer(Modifier.height(McSpacing.Section))
                    }

                    Button(
                        onClick = {
                            haptic()
                            editing = null
                            isNewFromTemplate = false
                            showEditor = true
                        },
                        colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                        shape = McShape.ControlCompact,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp)
                            .pressScale(0.97f)
                            .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact)
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(McIcon.Action))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.automation_add_task), fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // ── 4. 自动策略合并卡（停止时自动备份 + 低功耗待机唤醒）──
                TonalSurfaceCard(contentPadding = PaddingValues(0.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = McSpacing.CardInner, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconBadge(
                            icon = Icons.Outlined.Archive,
                            containerColor = MintSoft,
                            contentColor = Mint
                        )
                        Spacer(Modifier.width(11.dp))
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                stringResource(R.string.set_stop_backup),
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                stringResource(R.string.set_stop_backup_hint),
                                color = Muted,
                                fontSize = 11.sp,
                                lineHeight = 15.sp
                            )
                        }
                        McSwitch(
                            checked = config.stopAutoBackup,
                            onCheckedChange = { vm.setStopAutoBackup(it) }
                        )
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(start = 55.dp, end = McSpacing.CardInner),
                        color = Line.copy(alpha = 0.65f)
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = McSpacing.CardInner, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconBadge(
                            icon = Icons.Outlined.Bolt,
                            containerColor = IndigoSoft,
                            contentColor = Indigo
                        )
                        Spacer(Modifier.width(11.dp))
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                stringResource(R.string.auto_standby_title),
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                stringResource(R.string.auto_standby_hint),
                                color = Muted,
                                fontSize = 11.sp,
                                lineHeight = 15.sp
                            )
                            val activePort = serverState.standbyPort
                            if (serverState.standbyActive && activePort != null) {
                                Spacer(Modifier.height(6.dp))
                                StatusDotPill(
                                    text = stringResource(R.string.auto_standby_listening, activePort),
                                    color = Mint,
                                    pulsing = true
                                )
                            }
                        }
                        McSwitch(
                            checked = config.standbyAutoWakeEnabled,
                            onCheckedChange = { vm.setStandbyAutoWake(it) }
                        )
                    }
                }

                // ── 5. 最近执行记录卡 ─────────────────────────────────
                ExecutionHistoryCard(
                    entries = history,
                    onClear = { vm.clearAutomationHistory() }
                )

                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showEditor) {
        AutomationTaskEditorDialog(
            initial = editing,
            onDismiss = { showEditor = false },
            onSave = { task ->
                if (editing == null || isNewFromTemplate) {
                    vm.addAutomationTask(task)
                } else {
                    vm.updateAutomationTask(task)
                }
                showEditor = false
            }
        )
    }

    pendingDeleteTask?.let { task ->
        ConfirmDialog(
            title = stringResource(R.string.automation_delete_confirm_title),
            message = stringResource(R.string.automation_delete_confirm_content, task.name),
            onDismiss = { pendingDeleteTask = null },
            onConfirm = {
                vm.deleteAutomationTask(task.id)
                pendingDeleteTask = null
            }
        )
    }
}

// ── 后台权限与状态卡 ────────────────────────────────────────────────

@Composable
private fun BackgroundPermissionCard(
    exactAlarmOk: Boolean,
    batteryExempt: Boolean,
    notifGranted: Boolean,
    serviceRunning: Boolean,
    onRequestExactAlarm: () -> Unit,
    onRequestBattery: () -> Unit,
    onRequestNotification: () -> Unit,
    onFixKeepAlive: () -> Unit
) {
    val allReady = exactAlarmOk && batteryExempt && notifGranted && serviceRunning
    var expanded by remember(allReady) { mutableStateOf(!allReady) }
    val haptic = rememberTickHaptic()

    TonalSurfaceCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { haptic(); expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconBadge(
                icon = Icons.Outlined.Shield,
                containerColor = if (allReady) MintSoft else AmberSoft,
                contentColor = if (allReady) Mint else AmberAccent
            )
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.auto_bg_card_title),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            StatusDotPill(
                text = stringResource(if (allReady) R.string.auto_bg_ready_pill else R.string.auto_bg_need_perm_pill),
                color = if (allReady) Mint else AmberAccent,
                pulsing = !allReady
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = Muted,
                modifier = Modifier.size(McIcon.Action)
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Column(modifier = Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                PermissionStatusRow(
                    label = stringResource(R.string.auto_perm_exact_alarm),
                    ok = exactAlarmOk,
                    okLabel = stringResource(R.string.auto_perm_ok),
                    fixLabel = stringResource(R.string.auto_perm_fix),
                    onFix = onRequestExactAlarm
                )
                PermissionStatusRow(
                    label = stringResource(R.string.auto_perm_battery),
                    ok = batteryExempt,
                    okLabel = stringResource(R.string.auto_perm_ok),
                    fixLabel = stringResource(R.string.auto_perm_fix),
                    onFix = onRequestBattery
                )
                PermissionStatusRow(
                    label = stringResource(R.string.auto_perm_notification),
                    ok = notifGranted,
                    okLabel = stringResource(R.string.auto_perm_ok),
                    fixLabel = stringResource(R.string.auto_perm_fix),
                    onFix = onRequestNotification
                )
                PermissionStatusRow(
                    label = stringResource(R.string.auto_perm_keepalive),
                    ok = serviceRunning,
                    okLabel = stringResource(R.string.auto_perm_keepalive_running),
                    fixLabel = stringResource(R.string.auto_perm_keepalive_stopped),
                    onFix = onFixKeepAlive
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(McShape.Row)
                        .background(FieldBg)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.auto_perm_oem_hint),
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        color = Muted,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    )
                    Box(
                        modifier = Modifier
                            .pressScale(0.94f)
                            .clip(McShape.Small)
                            .background(IndigoSoft)
                            .clickable(onClick = onFixKeepAlive)
                            .padding(horizontal = 9.dp, vertical = 5.dp)
                    ) {
                        Text(
                            stringResource(R.string.auto_perm_oem_btn),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Indigo
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionStatusRow(
    label: String,
    ok: Boolean,
    okLabel: String,
    fixLabel: String,
    onFix: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(McShape.Row)
            .background(FieldBg)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Outlined.CheckCircle,
            contentDescription = null,
            tint = if (ok) Mint else Muted,
            modifier = Modifier.size(15.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            label,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        if (ok) {
            Text(okLabel, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Mint)
        } else {
            Box(
                modifier = Modifier
                    .pressScale(0.94f)
                    .clip(McShape.Small)
                    .background(IndigoSoft)
                    .clickable(onClick = onFix)
                    .padding(horizontal = 9.dp, vertical = 4.dp)
            ) {
                Text(fixLabel, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Indigo)
            }
        }
    }
}

// ── 快捷模板条 ──────────────────────────────────────────────────────

@Composable
private fun QuickTemplatesCard(
    onPickTemplate: (AutomationTask) -> Unit
) {
    val tplDailyBackupName = stringResource(R.string.auto_tpl_daily_backup)
    val tplEmptyStopName = stringResource(R.string.auto_tpl_empty_stop)
    val tplReadyTunnelName = stringResource(R.string.auto_tpl_ready_tunnel)
    val tplStopChunksName = stringResource(R.string.auto_tpl_stop_chunks)

    val templates = remember(tplDailyBackupName, tplEmptyStopName, tplReadyTunnelName, tplStopChunksName) {
        listOf(
            AutomationTask(
                id = UUID.randomUUID().toString().take(8),
                name = tplDailyBackupName,
                type = AutomationTaskType.WorldBackup,
                triggerType = AutomationTriggerType.Schedule,
                frequency = AutomationFrequency.EveryXDays,
                dayInterval = 1,
                hour = 4,
                minute = 0,
                retentionCount = 7
            ),
            AutomationTask(
                id = UUID.randomUUID().toString().take(8),
                name = tplEmptyStopName,
                type = AutomationTaskType.StopServer,
                triggerType = AutomationTriggerType.OnServerEmpty,
                emptyMinutes = 15,
                serverCondition = AutomationServerCondition.OnlyWhenRunning
            ),
            AutomationTask(
                id = UUID.randomUUID().toString().take(8),
                name = tplReadyTunnelName,
                type = AutomationTaskType.StartTunnel,
                triggerType = AutomationTriggerType.OnServerReady,
                tunnelScope = AutomationTunnelScope.Frp
            ),
            AutomationTask(
                id = UUID.randomUUID().toString().take(8),
                name = tplStopChunksName,
                type = AutomationTaskType.OptimizeChunks,
                triggerType = AutomationTriggerType.OnServerStopped,
                chunkPruneTicks = 0L,
                serverCondition = AutomationServerCondition.OnlyWhenStopped
            )
        )
    }

    TonalSurfaceCard {
        CardHeaderRow(
            icon = Icons.Outlined.AutoAwesome,
            iconBg = IndigoSoft,
            iconTint = Indigo,
            title = stringResource(R.string.auto_templates_title)
        )
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            templates.forEach { tpl ->
                val accent = taskTypeAccent(tpl.type)
                val accentSoft = taskTypeAccentSoft(tpl.type)
                Row(
                    modifier = Modifier
                        .pressScale(0.95f)
                        .clip(McShape.Row)
                        .background(FieldBg)
                        .border(1.dp, Line, McShape.Row)
                        .clickable { onPickTemplate(tpl.copy(id = UUID.randomUUID().toString().take(8))) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconBadge(
                        icon = taskTypeIcon(tpl.type),
                        containerColor = accentSoft,
                        contentColor = accent,
                        size = 24.dp,
                        iconSize = 13.dp,
                        cornerRadius = 7.dp
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        tpl.name,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

// ── 任务卡片 ──────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AutomationTaskCard(
    task: AutomationTask,
    isRunning: Boolean,
    onToggle: (Boolean) -> Unit,
    onRunNow: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val accent = taskTypeAccent(task.type)
    val accentSoft = taskTypeAccentSoft(task.type)
    val haptic = rememberTickHaptic()
    val hasExtraCond = task.serverCondition != AutomationServerCondition.Any ||
        task.requireWifi || task.onlyWhenCharging || task.minBatteryPercent > 0

    Surface(
        color = if (task.enabled) FieldBg else MaterialTheme.colorScheme.surfaceContainerLow,
        shape = McShape.Row,
        border = if (task.enabled) BorderStroke(1.dp, Line.copy(alpha = 0.45f)) else BorderStroke(1.dp, Line),
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (task.enabled) 1f else 0.72f)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(
                    icon = taskTypeIcon(task.type),
                    containerColor = accentSoft,
                    contentColor = accent,
                    size = 36.dp,
                    iconSize = 18.dp,
                    cornerRadius = 11.dp
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            task.name,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (isRunning) {
                            Spacer(Modifier.width(6.dp))
                            Row(
                                modifier = Modifier
                                    .clip(McShape.Small)
                                    .background(IndigoSoft)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(9.dp),
                                    strokeWidth = 1.5.dp,
                                    color = Indigo
                                )
                                Text(
                                    stringResource(R.string.auto_running_badge),
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Indigo
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(McShape.Small)
                                .background(accentSoft)
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text(
                                stringResource(taskTypeLabelRes(task.type)),
                                color = accent,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(McShape.Small)
                                .background(MaterialTheme.colorScheme.surface)
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        ) {
                            Text(
                                automationTriggerSummary(task),
                                color = Muted,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                        if (hasExtraCond) {
                            Box(
                                modifier = Modifier
                                    .clip(McShape.Small)
                                    .background(MaterialTheme.colorScheme.surface)
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    conditionSummaryText(task),
                                    color = Indigo,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                    if (task.enabled && task.isScheduleTrigger && task.nextRunMs > 0L) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(R.string.auto_next_run_at, formatTimestamp(task.nextRunMs)),
                            color = Indigo,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }
                    if (task.lastRunMs > 0L) {
                        Spacer(Modifier.height(3.dp))
                        val statusColor = runStatusColor(task.lastRunStatus)
                        val statusPrefix = if (task.lastRunStatus != AutomationRunStatus.None) {
                            "${runStatusLabel(task.lastRunStatus)} · "
                        } else ""
                        val detail = task.lastRunMessage.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
                        Text(
                            statusPrefix + stringResource(R.string.automation_last_run, formatTimestamp(task.lastRunMs)) + detail,
                            color = if (task.lastRunStatus == AutomationRunStatus.Failed) statusColor else Muted,
                            fontSize = 10.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }
                }
                McSwitch(checked = task.enabled, onCheckedChange = onToggle)
            }

            Spacer(Modifier.height(9.dp))
            HorizontalDivider(color = Line.copy(alpha = 0.65f))
            Spacer(Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TaskActionChip(
                        icon = Icons.Outlined.PlayArrow,
                        label = stringResource(R.string.automation_run_now),
                        bg = IndigoSoft,
                        fg = Indigo,
                        onClick = { haptic(); onRunNow() }
                    )
                    TaskActionChip(
                        icon = Icons.Outlined.Edit,
                        label = stringResource(R.string.automation_edit),
                        bg = MaterialTheme.colorScheme.surface,
                        fg = MaterialTheme.colorScheme.onSurface,
                        border = BorderStroke(1.dp, Line),
                        onClick = { haptic(); onEdit() }
                    )
                }
                TaskActionChip(
                    icon = Icons.Outlined.Delete,
                    label = stringResource(R.string.automation_delete),
                    bg = CoralSoft,
                    fg = Coral,
                    onClick = { haptic(); onDelete() }
                )
            }
        }
    }
}

@Composable
private fun TaskActionChip(
    icon: ImageVector,
    label: String,
    bg: Color,
    fg: Color,
    border: BorderStroke? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .pressScale(0.95f)
            .clip(McShape.Small)
            .background(bg)
            .then(if (border != null) Modifier.border(border, McShape.Small) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(13.dp))
        Text(label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Bold)
    }
}

// ── 执行历史卡 ──────────────────────────────────────────────────────

@Composable
private fun ExecutionHistoryCard(
    entries: List<AutomationLogEntry>,
    onClear: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val haptic = rememberTickHaptic()

    TonalSurfaceCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { haptic(); expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconBadge(
                icon = Icons.Outlined.History,
                containerColor = FieldBg,
                contentColor = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.auto_history_title),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (entries.isNotEmpty() && expanded) {
                TextButton(
                    onClick = { haptic(); onClear() },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(stringResource(R.string.auto_history_clear), fontSize = 11.sp, color = Coral)
                }
            }
            Icon(
                if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = Muted,
                modifier = Modifier.size(McIcon.Action)
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            Column(modifier = Modifier.padding(top = 10.dp)) {
                if (entries.isEmpty()) {
                    Text(
                        stringResource(R.string.auto_history_empty),
                        fontSize = 11.5.sp,
                        color = Muted
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        entries.take(15).forEach { entry ->
                            val statusColor = runStatusColor(entry.status)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(McShape.Row)
                                    .background(FieldBg)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Box(
                                    modifier = Modifier
                                        .padding(top = 5.dp)
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(statusColor)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            entry.taskName,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            formatTimestamp(entry.timestampMs),
                                            fontSize = 10.sp,
                                            color = Muted,
                                            style = TextStyle(fontFeatureSettings = "tnum")
                                        )
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        "${runStatusLabel(entry.status)} · ${entry.triggerLabel} · ${entry.message}",
                                        fontSize = 10.5.sp,
                                        color = if (entry.status == AutomationRunStatus.Failed) statusColor else Muted,
                                        maxLines = 2,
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
}

// ── 系统权限工具 ────────────────────────────────────────────────────

private fun isAutomationBatteryExempt(context: Context): Boolean = runCatching {
    (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
        .isIgnoringBatteryOptimizations(context.packageName)
}.getOrDefault(false)

private fun isNotificationGranted(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS
    ) == PackageManager.PERMISSION_GRANTED
}

private fun openExactAlarmSettings(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val intent = Intent(
        Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
        Uri.parse("package:${context.packageName}")
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

private fun openBatteryExemptionSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        Uri.parse("package:${context.packageName}")
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }.onFailure {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

@Preview(name = "AutomationTaskCard · Light", showBackground = true)
@Preview(name = "AutomationTaskCard · Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PreviewAutomationTaskCard() {
    PreviewPane {
        AutomationTaskCard(
            task = AutomationTask(
                id = "t1",
                name = "生存世界定时备份",
                enabled = true,
                type = AutomationTaskType.WorldBackup,
                frequency = AutomationFrequency.Interval,
                intervalMinutes = 360,
                lastRunMs = 1733349600000L,
                nextRunMs = 1733371200000L,
                lastRunStatus = AutomationRunStatus.Success,
                lastRunMessage = "已备份 world_xxx.zip (12.4 MB)"
            ),
            isRunning = false,
            onToggle = {},
            onRunNow = {},
            onEdit = {},
            onDelete = {}
        )
    }
}
