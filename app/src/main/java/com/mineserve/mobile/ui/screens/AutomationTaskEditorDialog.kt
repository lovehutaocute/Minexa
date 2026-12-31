package com.mineserve.mobile.ui.screens

import android.app.TimePickerDialog
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mineserve.mobile.R
import com.mineserve.mobile.data.AutomationFrequency
import com.mineserve.mobile.data.AutomationScheduler
import com.mineserve.mobile.data.AutomationServerCondition
import com.mineserve.mobile.data.AutomationTask
import com.mineserve.mobile.data.AutomationTaskType
import com.mineserve.mobile.data.AutomationTriggerType
import com.mineserve.mobile.data.AutomationTunnelScope
import com.mineserve.mobile.data.CronExpression
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.server.ExternalBackupStore
import com.mineserve.mobile.ui.CardHeaderRow
import com.mineserve.mobile.ui.IconBadge
import com.mineserve.mobile.ui.McSwitch
import com.mineserve.mobile.ui.SegPill
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.components.rememberStoragePermissionRequest
import com.mineserve.mobile.ui.components.skinButtonColors
import com.mineserve.mobile.ui.components.skinTileOverlay
import com.mineserve.mobile.ui.pageSurface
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
import com.mineserve.mobile.ui.theme.pressScale
import com.mineserve.mobile.ui.theme.rememberTickHaptic
import java.util.Calendar
import java.util.Locale
import java.util.UUID

private data class ActionCategory(
    val titleRes: Int,
    val types: List<AutomationTaskType>
)

private val ACTION_CATEGORIES = listOf(
    ActionCategory(
        R.string.auto_cat_server,
        listOf(
            AutomationTaskType.StartServer,
            AutomationTaskType.StopServer,
            AutomationTaskType.RestartServer,
            AutomationTaskType.SaveWorld
        )
    ),
    ActionCategory(
        R.string.auto_cat_maintenance,
        listOf(
            AutomationTaskType.WorldBackup,
            AutomationTaskType.CustomBackup,
            AutomationTaskType.FullBackup,
            AutomationTaskType.WebDavSync,
            AutomationTaskType.OptimizeChunks,
            AutomationTaskType.CleanLogs
        )
    ),
    ActionCategory(
        R.string.auto_cat_console,
        listOf(
            AutomationTaskType.BroadcastMessage,
            AutomationTaskType.CustomCommand
        )
    ),
    ActionCategory(
        R.string.auto_cat_network_notify,
        listOf(
            AutomationTaskType.StartTunnel,
            AutomationTaskType.StopTunnel,
            AutomationTaskType.SendNotification
        )
    )
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AutomationTaskEditorDialog(
    initial: AutomationTask?,
    onDismiss: () -> Unit,
    onSave: (AutomationTask) -> Unit
) {
    val context = LocalContext.current
    val haptic = rememberTickHaptic()

    var triggerType by remember { mutableStateOf(initial?.triggerType ?: AutomationTriggerType.Schedule) }
    var type by remember { mutableStateOf(initial?.type ?: AutomationTaskType.WorldBackup) }
    val startDefaultName = defaultTaskName(initial?.type ?: AutomationTaskType.WorldBackup)
    var name by remember { mutableStateOf(initial?.name?.takeIf { it.isNotBlank() } ?: startDefaultName) }
    var nameEdited by remember { mutableStateOf(initial != null) }
    var enabled by remember { mutableStateOf(initial?.enabled ?: true) }
    var enabledTouched by remember { mutableStateOf(false) }

    // 定时参数
    var frequency by remember { mutableStateOf(initial?.frequency ?: AutomationFrequency.Interval) }
    val initInterval = initial?.intervalMinutes ?: 360
    var intervalIsHours by remember { mutableStateOf(initInterval >= 60 && initInterval % 60 == 0) }
    var intervalText by remember {
        mutableStateOf((if (initInterval >= 60 && initInterval % 60 == 0) initInterval / 60 else initInterval).toString())
    }
    var dayIntervalText by remember { mutableStateOf((initial?.dayInterval ?: 1).toString()) }
    var weekIntervalText by remember { mutableStateOf((initial?.weekInterval ?: 1).toString()) }
    var selectedDays by remember {
        mutableStateOf((initial?.daysOfWeek ?: emptyList()).ifEmpty { listOf(Calendar.SUNDAY) }.toSet())
    }
    var hour by remember { mutableIntStateOf(initial?.hour ?: 4) }
    var minute by remember { mutableIntStateOf(initial?.minute ?: 0) }
    var cronText by remember { mutableStateOf(initial?.cron?.ifBlank { "0 4 * * *" } ?: "0 4 * * *") }

    // 单次定时偏移天数（0=今天, 1=明天, 2=后天）及初始化
    val initialOnceCal = remember(initial) {
        val targetMs = initial?.onceAtMs?.takeIf { it > 0L } ?: (System.currentTimeMillis() + 30 * 60_000L)
        Calendar.getInstance().apply { timeInMillis = targetMs }
    }
    var onceDayOffset by remember {
        val today = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val target = (initialOnceCal.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val diff = ((target.timeInMillis - today.timeInMillis) / 86_400_000L).toInt().coerceIn(0, 2)
        mutableIntStateOf(diff)
    }
    var onceHour by remember { mutableIntStateOf(initialOnceCal.get(Calendar.HOUR_OF_DAY)) }
    var onceMinute by remember { mutableIntStateOf(initialOnceCal.get(Calendar.MINUTE)) }
    var onceQuickOverrideMs by remember { mutableLongStateOf(0L) }

    // 事件触发参数
    var emptyMinutes by remember { mutableIntStateOf(initial?.emptyMinutes ?: 15) }
    var lowTpsThreshold by remember { mutableDoubleStateOf(initial?.lowTpsThreshold ?: 14.0) }
    var thermalMinLevel by remember { mutableIntStateOf((initial?.thermalMinLevel ?: 2).coerceIn(2, 4)) }
    var eventCooldownSeconds by remember { mutableIntStateOf(initial?.eventCooldownSeconds ?: 60) }

    // 动作参数
    var command by remember { mutableStateOf(initial?.command ?: "") }
    var notifyTitle by remember { mutableStateOf(initial?.notifyTitle ?: "") }
    var retention by remember { mutableIntStateOf(initial?.retentionCount ?: 5) }
    var countdownSeconds by remember { mutableIntStateOf(initial?.countdownSeconds ?: 10) }
    var chunkPruneTicks by remember { mutableLongStateOf(initial?.chunkPruneTicks ?: 0L) }
    var logRetentionDays by remember { mutableIntStateOf(initial?.logRetentionDays ?: 7) }
    var tunnelScope by remember { mutableStateOf(initial?.tunnelScope ?: AutomationTunnelScope.Frp) }

    // 前置条件
    var serverCondition by remember { mutableStateOf(initial?.serverCondition ?: AutomationServerCondition.Any) }
    var requireWifi by remember { mutableStateOf(initial?.requireWifi ?: false) }
    var onlyWhenCharging by remember { mutableStateOf(initial?.onlyWhenCharging ?: false) }
    var minBatteryPercent by remember { mutableIntStateOf(initial?.minBatteryPercent ?: 0) }
    var conditionsExpanded by remember {
        mutableStateOf(
            initial != null && (
                initial.serverCondition != AutomationServerCondition.Any ||
                    initial.requireWifi ||
                    initial.onlyWhenCharging ||
                    initial.minBatteryPercent > 0
                )
        )
    }

    var storageGranted by remember { mutableStateOf(ExternalBackupStore.hasPermission(context)) }
    val requestStoragePermission = rememberStoragePermissionRequest { granted ->
        storageGranted = granted
    }

    val defaultNames = AutomationTaskType.entries.associateWith { defaultTaskName(it) }

    val computedOnceAtMs = remember(onceDayOffset, onceHour, onceMinute, onceQuickOverrideMs) {
        if (onceQuickOverrideMs > 0L) {
            onceQuickOverrideMs
        } else {
            Calendar.getInstance().apply {
                add(Calendar.DAY_OF_YEAR, onceDayOffset)
                set(Calendar.HOUR_OF_DAY, onceHour.coerceIn(0, 23))
                set(Calendar.MINUTE, onceMinute.coerceIn(0, 59))
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }
    }

    val isBackup = type == AutomationTaskType.WorldBackup ||
        type == AutomationTaskType.CustomBackup ||
        type == AutomationTaskType.FullBackup
    val needsCommand = type == AutomationTaskType.BroadcastMessage ||
        type == AutomationTaskType.CustomCommand ||
        type == AutomationTaskType.SendNotification
    val cronValid = CronExpression.isValid(cronText)
    val onceValid = triggerType != AutomationTriggerType.Schedule ||
        frequency != AutomationFrequency.Once ||
        computedOnceAtMs > System.currentTimeMillis()
    val canSave = name.isNotBlank() &&
        (triggerType != AutomationTriggerType.Schedule || frequency != AutomationFrequency.CustomCron || cronValid) &&
        onceValid

    val effectiveEnabled = if (
        !enabledTouched &&
        initial != null &&
        !initial.enabled &&
        initial.frequency == AutomationFrequency.Once &&
        triggerType == AutomationTriggerType.Schedule &&
        frequency == AutomationFrequency.Once &&
        computedOnceAtMs != initial.onceAtMs &&
        computedOnceAtMs > System.currentTimeMillis()
    ) true else enabled

    val previewTask = AutomationTask(
        id = initial?.id ?: "preview",
        name = name.trim().ifBlank { defaultTaskName(type) },
        enabled = effectiveEnabled,
        type = type,
        frequency = frequency,
        intervalMinutes = computedIntervalMinutes(intervalText, intervalIsHours),
        hour = if (frequency == AutomationFrequency.Once) onceHour else hour,
        minute = if (frequency == AutomationFrequency.Once) onceMinute else minute,
        dayInterval = (dayIntervalText.toIntOrNull() ?: 1).coerceAtLeast(1),
        daysOfWeek = selectedDays.sorted(),
        weekInterval = (weekIntervalText.toIntOrNull() ?: 1).coerceAtLeast(1),
        cron = cronText.trim(),
        command = command.trim(),
        retentionCount = if (isBackup) retention else 0,
        triggerType = triggerType,
        onceAtMs = computedOnceAtMs,
        emptyMinutes = emptyMinutes.coerceAtLeast(1),
        lowTpsThreshold = lowTpsThreshold,
        thermalMinLevel = thermalMinLevel.coerceIn(2, 4),
        eventCooldownSeconds = eventCooldownSeconds.coerceAtLeast(0),
        serverCondition = serverCondition,
        requireWifi = requireWifi,
        onlyWhenCharging = onlyWhenCharging,
        minBatteryPercent = minBatteryPercent,
        countdownSeconds = countdownSeconds,
        chunkPruneTicks = chunkPruneTicks,
        logRetentionDays = logRetentionDays,
        tunnelScope = tunnelScope,
        notifyTitle = notifyTitle.trim(),
        lastRunMs = initial?.lastRunMs ?: 0L,
        lastRunStatus = initial?.lastRunStatus ?: com.mineserve.mobile.data.AutomationRunStatus.None,
        lastRunMessage = initial?.lastRunMessage.orEmpty(),
        runCount = initial?.runCount ?: 0
    )

    val upcomingRuns = remember(
        previewTask.triggerType,
        previewTask.frequency,
        previewTask.intervalMinutes,
        previewTask.hour,
        previewTask.minute,
        previewTask.dayInterval,
        previewTask.daysOfWeek,
        previewTask.weekInterval,
        previewTask.cron,
        previewTask.onceAtMs
    ) {
        if (previewTask.isScheduleTrigger && (previewTask.frequency != AutomationFrequency.CustomCron || cronValid)) {
            AutomationScheduler.computeUpcomingRuns(previewTask, count = 3)
        } else {
            emptyList()
        }
    }

    val save = {
        if (canSave) {
            onSave(
                previewTask.copy(
                    id = initial?.id ?: UUID.randomUUID().toString().take(8),
                    name = name.trim()
                )
            )
        }
    }

    val hostView = LocalView.current
    val density = LocalDensity.current
    val hostHeightPx = hostView.height
    val hostNavBottomDp = remember(hostView, density) {
        val px = ViewCompat.getRootWindowInsets(hostView)
            ?.getInsets(WindowInsetsCompat.Type.navigationBars())
            ?.bottom ?: 0
        with(density) { px.toDp() }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        // Compose Dialog(usePlatformDefaultWidth = false) 即使设了 decorFitsSystemWindows = false，
        // 在悬浮 Dialog 主题下仍会从状态栏下沿开始布局却按整屏 displayHeight 测量，导致底部按钮掉出屏幕。
        // 用宿主窗口总高减去 Dialog 在屏幕上的实际 Y 偏移，得到精确可用高度。
        val dialogView = LocalView.current
        var containerHeightPx by remember(hostHeightPx) { mutableIntStateOf(hostHeightPx) }
        DisposableEffect(dialogView, hostHeightPx) {
            val loc = IntArray(2)
            val syncHeight = {
                dialogView.getLocationOnScreen(loc)
                val topY = loc[1].coerceAtLeast(0)
                val imeBottom = ViewCompat.getRootWindowInsets(dialogView)
                    ?.getInsets(WindowInsetsCompat.Type.ime())
                    ?.bottom ?: 0
                val avail = if (hostHeightPx > topY) hostHeightPx - topY - imeBottom else 0
                if (avail > 0 && avail != containerHeightPx) containerHeightPx = avail
            }
            syncHeight()
            val listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncHeight() }
            dialogView.addOnLayoutChangeListener(listener)
            onDispose { dialogView.removeOnLayoutChangeListener(listener) }
        }
        val surfaceModifier = if (containerHeightPx > 0) {
            Modifier
                .fillMaxWidth()
                .height(with(density) { containerHeightPx.toDp() })
        } else {
            Modifier.fillMaxSize()
        }
        Surface(modifier = surfaceModifier, color = pageSurface()) {
            Column(
                modifier = Modifier.fillMaxSize()
            ) {
                // ── 顶部标题栏 ───────────────────────────────────────
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .statusBarsPadding()
                        .padding(horizontal = McSpacing.Page, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .pressScale(0.92f)
                            .clip(CircleShape)
                            .background(FieldBg)
                            .clickable { haptic(); onDismiss() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.automation_cancel),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            stringResource(if (initial == null) R.string.automation_new_task else R.string.automation_edit_task),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            automationTriggerSummary(previewTask) + " · " + stringResource(taskTypeLabelRes(type)),
                            fontSize = 11.sp,
                            color = Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                HorizontalDivider(color = Line.copy(alpha = 0.65f))

                // ── 主体表单滚动区 ────────────────────────────────────
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 4.dp)
                ) {
                    // 0. 实时规则摘要卡
                    RulePreviewHeroCard(
                        task = previewTask,
                        upcomingRuns = upcomingRuns
                    )

                    // 1. 触发方式（定时 / 事件）
                    TonalSurfaceCard {
                        CardHeaderRow(
                            icon = if (triggerType == AutomationTriggerType.Schedule) Icons.Outlined.Schedule else Icons.Outlined.Bolt,
                            iconBg = IndigoSoft,
                            iconTint = Indigo,
                            title = stringResource(R.string.automation_section_timing)
                        )
                        Spacer(Modifier.height(McSpacing.CardHeader))

                        // 2 段式顶层模式切换
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(McShape.Control)
                                .background(FieldBg)
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            TriggerModeTab(
                                label = stringResource(R.string.auto_trigger_mode_schedule),
                                icon = Icons.Outlined.Schedule,
                                selected = triggerType == AutomationTriggerType.Schedule,
                                modifier = Modifier.weight(1f)
                            ) {
                                haptic()
                                triggerType = AutomationTriggerType.Schedule
                            }
                            TriggerModeTab(
                                label = stringResource(R.string.auto_trigger_mode_event),
                                icon = Icons.Outlined.Bolt,
                                selected = triggerType != AutomationTriggerType.Schedule,
                                modifier = Modifier.weight(1f)
                            ) {
                                haptic()
                                if (triggerType == AutomationTriggerType.Schedule) {
                                    triggerType = AutomationTriggerType.OnServerReady
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))

                        if (triggerType == AutomationTriggerType.Schedule) {
                            ScheduleTriggerSection(
                                frequency = frequency,
                                onFrequencyChange = { frequency = it },
                                intervalText = intervalText,
                                onIntervalTextChange = { intervalText = it },
                                intervalIsHours = intervalIsHours,
                                onIntervalIsHoursChange = { intervalIsHours = it },
                                dayIntervalText = dayIntervalText,
                                onDayIntervalTextChange = { dayIntervalText = it },
                                weekIntervalText = weekIntervalText,
                                onWeekIntervalTextChange = { weekIntervalText = it },
                                selectedDays = selectedDays,
                                onSelectedDaysChange = { selectedDays = it },
                                hour = hour,
                                minute = minute,
                                onTimeChange = { h, m -> hour = h; minute = m },
                                onceDayOffset = onceDayOffset,
                                onceHour = onceHour,
                                onceMinute = onceMinute,
                                onceAtMs = computedOnceAtMs,
                                onceValid = onceValid,
                                onOnceDayOffsetChange = { onceQuickOverrideMs = 0L; onceDayOffset = it },
                                onOnceTimeChange = { h, m -> onceQuickOverrideMs = 0L; onceHour = h; onceMinute = m },
                                onOnceQuickPreset = { targetMs ->
                                    val c = Calendar.getInstance().apply { timeInMillis = targetMs }
                                    val today = Calendar.getInstance().apply {
                                        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                                    }
                                    val targetDay = (c.clone() as Calendar).apply {
                                        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
                                    }
                                    onceDayOffset = ((targetDay.timeInMillis - today.timeInMillis) / 86_400_000L).toInt().coerceIn(0, 2)
                                    onceHour = c.get(Calendar.HOUR_OF_DAY)
                                    onceMinute = c.get(Calendar.MINUTE)
                                    onceQuickOverrideMs = targetMs
                                },
                                cronText = cronText,
                                onCronTextChange = { cronText = it },
                                cronValid = cronValid,
                                upcomingRuns = upcomingRuns
                            )
                        } else {
                            EventTriggerSection(
                                triggerType = triggerType,
                                onTriggerChange = { triggerType = it },
                                emptyMinutes = emptyMinutes,
                                onEmptyMinutesChange = { emptyMinutes = it },
                                lowTpsThreshold = lowTpsThreshold,
                                onLowTpsChange = { lowTpsThreshold = it },
                                thermalMinLevel = thermalMinLevel,
                                onThermalMinLevelChange = { thermalMinLevel = it },
                                cooldownSeconds = eventCooldownSeconds,
                                onCooldownChange = { eventCooldownSeconds = it }
                            )
                        }
                    }

                    // 2. 执行动作
                    TonalSurfaceCard {
                        CardHeaderRow(
                            icon = taskTypeIcon(type),
                            iconBg = taskTypeAccentSoft(type),
                            iconTint = taskTypeAccent(type),
                            title = stringResource(R.string.automation_section_action)
                        )
                        Spacer(Modifier.height(McSpacing.CardHeader))

                        ACTION_CATEGORIES.forEachIndexed { idx, cat ->
                            if (idx > 0) Spacer(Modifier.height(10.dp))
                            Text(
                                stringResource(cat.titleRes),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = Muted
                            )
                            Spacer(Modifier.height(6.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                cat.types.chunked(2).forEach { rowItems ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        rowItems.forEach { itemType ->
                                            ActionTile(
                                                type = itemType,
                                                selected = type == itemType,
                                                modifier = Modifier.weight(1f),
                                                onClick = {
                                                    haptic()
                                                    type = itemType
                                                    if (!nameEdited || name.isBlank()) {
                                                        name = defaultNames[itemType].orEmpty()
                                                    }
                                                }
                                            )
                                        }
                                        if (rowItems.size == 1) {
                                            Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(14.dp))
                        HorizontalDivider(color = Line.copy(alpha = 0.6f))
                        Spacer(Modifier.height(12.dp))

                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it; nameEdited = true },
                            label = { Text(stringResource(R.string.automation_field_name)) },
                            singleLine = true,
                            shape = McShape.ControlCompact,
                            modifier = Modifier
                                .fillMaxWidth()
                                .skinTileOverlay(SkinTileSlots.INPUT_FIELD, McShape.ControlCompact)
                        )

                        // 动作专属参数面板
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .animateContentSize(animationSpec = tween(McMotion.DurationMedium))
                        ) {
                            if (needsCommand) {
                                Spacer(Modifier.height(10.dp))
                                if (type == AutomationTaskType.SendNotification) {
                                    OutlinedTextField(
                                        value = notifyTitle,
                                        onValueChange = { notifyTitle = it },
                                        label = { Text(stringResource(R.string.auto_param_notify_title)) },
                                        singleLine = true,
                                        shape = McShape.ControlCompact,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .skinTileOverlay(SkinTileSlots.INPUT_FIELD, McShape.ControlCompact)
                                    )
                                    Spacer(Modifier.height(8.dp))
                                }
                                OutlinedTextField(
                                    value = command,
                                    onValueChange = { command = it },
                                    label = {
                                        Text(
                                            stringResource(
                                                when (type) {
                                                    AutomationTaskType.BroadcastMessage -> R.string.automation_field_command_broadcast
                                                    AutomationTaskType.SendNotification -> R.string.auto_param_notify_body
                                                    else -> R.string.automation_field_command
                                                }
                                            )
                                        )
                                    },
                                    singleLine = type == AutomationTaskType.BroadcastMessage,
                                    minLines = if (type == AutomationTaskType.CustomCommand) 2 else 1,
                                    maxLines = if (type == AutomationTaskType.CustomCommand) 5 else 3,
                                    shape = McShape.ControlCompact,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .skinTileOverlay(SkinTileSlots.INPUT_FIELD, McShape.ControlCompact)
                                )
                                if (type == AutomationTaskType.CustomCommand) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        stringResource(R.string.auto_param_command_multi_hint),
                                        fontSize = 10.5.sp,
                                        color = Muted
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    stringResource(R.string.auto_param_vars_label),
                                    fontSize = 11.sp,
                                    color = Muted,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(5.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(
                                        "{online}" to stringResource(R.string.auto_var_online),
                                        "{tps}" to stringResource(R.string.auto_var_tps),
                                        "{player}" to stringResource(R.string.auto_var_player),
                                        "{core}" to stringResource(R.string.auto_var_core),
                                        "{time}" to stringResource(R.string.auto_var_time),
                                        "{memory}" to stringResource(R.string.auto_var_memory)
                                    ).forEach { (token, desc) ->
                                        VariableChip(token = token, label = desc) {
                                            haptic()
                                            command = if (command.isEmpty() || command.endsWith(" ") || command.endsWith("\n")) {
                                                command + token
                                            } else {
                                                "$command $token"
                                            }
                                        }
                                    }
                                }
                            }

                            if (isBackup) {
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    stringResource(R.string.automation_retention),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(6.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(3, 5, 10, 20, 0).forEach { count ->
                                        SegPill(
                                            text = if (count == 0) stringResource(R.string.automation_keep_all)
                                            else stringResource(R.string.automation_keep_n, count),
                                            compact = true,
                                            selected = retention == count
                                        ) { retention = count }
                                    }
                                }
                            }
                            if ((isBackup || type == AutomationTaskType.WebDavSync) && !storageGranted) {
                                Spacer(Modifier.height(8.dp))
                                Surface(
                                    color = CoralSoft,
                                    shape = McShape.Row,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            Icons.Outlined.WarningAmber,
                                            contentDescription = null,
                                            tint = Coral,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            stringResource(R.string.auto_param_backup_perm_warn),
                                            color = Coral,
                                            fontSize = 11.sp,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(
                                            onClick = { requestStoragePermission() },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                stringResource(R.string.auto_param_grant_now),
                                                color = Coral,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }
                            }

                            if (type == AutomationTaskType.RestartServer) {
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    stringResource(R.string.auto_param_countdown),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(6.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(0, 5, 10, 30, 60).forEach { sec ->
                                        SegPill(
                                            text = if (sec == 0) stringResource(R.string.auto_param_countdown_now)
                                            else stringResource(R.string.auto_param_countdown_sec, sec),
                                            compact = true,
                                            selected = countdownSeconds == sec
                                        ) { countdownSeconds = sec }
                                    }
                                }
                            }

                            if (type == AutomationTaskType.OptimizeChunks) {
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    stringResource(R.string.auto_param_chunk_threshold),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(6.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(
                                        0L to R.string.auto_param_chunk_0,
                                        200L to R.string.auto_param_chunk_10s,
                                        1200L to R.string.auto_param_chunk_1m,
                                        6000L to R.string.auto_param_chunk_5m
                                    ).forEach { (ticks, labelRes) ->
                                        SegPill(
                                            text = stringResource(labelRes),
                                            compact = true,
                                            selected = chunkPruneTicks == ticks
                                        ) { chunkPruneTicks = ticks }
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    stringResource(R.string.auto_param_chunk_safety),
                                    fontSize = 10.5.sp,
                                    color = Muted
                                )
                            }

                            if (type == AutomationTaskType.CleanLogs) {
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    stringResource(R.string.auto_param_log_days),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(6.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(3, 7, 14, 30).forEach { days ->
                                        SegPill(
                                            text = stringResource(R.string.auto_param_log_days_val, days),
                                            compact = true,
                                            selected = logRetentionDays == days
                                        ) { logRetentionDays = days }
                                    }
                                }
                            }

                            if (type == AutomationTaskType.StartTunnel || type == AutomationTaskType.StopTunnel) {
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    stringResource(R.string.auto_param_tunnel_scope),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(6.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    AutomationTunnelScope.entries.forEach { scope ->
                                        SegPill(
                                            text = tunnelScopeLabel(scope),
                                            compact = true,
                                            selected = tunnelScope == scope
                                        ) { tunnelScope = scope }
                                    }
                                }
                            }
                        }
                    }

                    // 3. 执行前置条件（可折叠）
                    TonalSurfaceCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { haptic(); conditionsExpanded = !conditionsExpanded },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconBadge(
                                icon = Icons.Outlined.FilterAlt,
                                containerColor = MintSoft,
                                contentColor = Mint
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    stringResource(R.string.auto_section_conditions),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    conditionSummaryText(previewTask),
                                    fontSize = 11.sp,
                                    color = Muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                if (conditionsExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                contentDescription = null,
                                tint = Muted,
                                modifier = Modifier.size(McIcon.Item)
                            )
                        }

                        AnimatedVisibility(
                            visible = conditionsExpanded,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Column {
                                Spacer(Modifier.height(12.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    AutomationServerCondition.entries.forEach { cond ->
                                        SegPill(
                                            text = serverConditionLabel(cond),
                                            compact = true,
                                            selected = serverCondition == cond
                                        ) { serverCondition = cond }
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        stringResource(R.string.auto_cond_wifi),
                                        fontSize = 12.5.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    McSwitch(checked = requireWifi, onCheckedChange = { requireWifi = it })
                                }
                                Spacer(Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        stringResource(R.string.auto_cond_charging),
                                        fontSize = 12.5.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    McSwitch(checked = onlyWhenCharging, onCheckedChange = { onlyWhenCharging = it })
                                }
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    stringResource(R.string.auto_cond_min_battery),
                                    fontSize = 12.sp,
                                    color = Muted
                                )
                                Spacer(Modifier.height(6.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(0, 20, 30, 50).forEach { pct ->
                                        SegPill(
                                            text = if (pct == 0) stringResource(R.string.auto_cond_battery_any)
                                            else stringResource(R.string.auto_cond_battery_pct, pct),
                                            compact = true,
                                            selected = minBatteryPercent == pct
                                        ) { minBatteryPercent = pct }
                                    }
                                }
                                Spacer(Modifier.height(10.dp))
                                HorizontalDivider(color = Line.copy(alpha = 0.55f))
                                Spacer(Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        stringResource(R.string.auto_param_enable_now),
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    McSwitch(
                                        checked = effectiveEnabled,
                                        onCheckedChange = {
                                            enabledTouched = true
                                            enabled = it
                                        }
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                }

                // ── 底部操作栏 ───────────────────────────────────────
                HorizontalDivider(color = Line.copy(alpha = 0.65f))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .navigationBarsPadding()
                        .padding(
                            start = McSpacing.Page,
                            end = McSpacing.Page,
                            top = 10.dp,
                            bottom = 10.dp + hostNavBottomDp
                        ),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { haptic(); onDismiss() },
                        shape = McShape.ControlCompact,
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                    ) {
                        Text(stringResource(R.string.automation_cancel), fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = { haptic(); save() },
                        enabled = canSave,
                        colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                        shape = McShape.ControlCompact,
                        modifier = Modifier
                            .weight(1.4f)
                            .height(42.dp)
                            .pressScale(0.97f, enabled = canSave)
                            .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact)
                    ) {
                        Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.automation_save), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
private fun RulePreviewHeroCard(
    task: AutomationTask,
    upcomingRuns: List<Long>
) {
    val accent = taskTypeAccent(task.type)
    val accentSoft = taskTypeAccentSoft(task.type)
    TonalSurfaceCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(
                icon = taskTypeIcon(task.type),
                containerColor = accentSoft,
                contentColor = accent,
                size = 38.dp,
                iconSize = 20.dp,
                cornerRadius = 12.dp
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .clip(McShape.Small)
                            .background(accentSoft)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            stringResource(R.string.auto_preview_rule),
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = accent
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        task.name,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "${automationTriggerSummary(task)} → ${stringResource(taskTypeLabelRes(task.type))}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
            }
        }
        if (upcomingRuns.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Surface(
                color = FieldBg,
                shape = McShape.Row,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Outlined.AccessTime,
                        contentDescription = null,
                        tint = Indigo,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "${stringResource(R.string.auto_preview_next_runs)}: " +
                            upcomingRuns.joinToString(" · ") { formatDateTime(it) },
                        fontSize = 10.5.sp,
                        color = Indigo,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun TriggerModeTab(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bg by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
        animationSpec = tween(McMotion.DurationPress),
        label = "trigger-mode-bg"
    )
    Row(
        modifier = modifier
            .clip(McShape.ControlCompact)
            .background(bg)
            .then(if (selected) Modifier.border(1.dp, Line.copy(alpha = 0.7f), McShape.ControlCompact) else Modifier)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (selected) Indigo else Muted,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            color = if (selected) Indigo else Muted
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleTriggerSection(
    frequency: AutomationFrequency,
    onFrequencyChange: (AutomationFrequency) -> Unit,
    intervalText: String,
    onIntervalTextChange: (String) -> Unit,
    intervalIsHours: Boolean,
    onIntervalIsHoursChange: (Boolean) -> Unit,
    dayIntervalText: String,
    onDayIntervalTextChange: (String) -> Unit,
    weekIntervalText: String,
    onWeekIntervalTextChange: (String) -> Unit,
    selectedDays: Set<Int>,
    onSelectedDaysChange: (Set<Int>) -> Unit,
    hour: Int,
    minute: Int,
    onTimeChange: (Int, Int) -> Unit,
    onceDayOffset: Int,
    onceHour: Int,
    onceMinute: Int,
    onceAtMs: Long,
    onceValid: Boolean,
    onOnceDayOffsetChange: (Int) -> Unit,
    onOnceTimeChange: (Int, Int) -> Unit,
    onOnceQuickPreset: (Long) -> Unit,
    cronText: String,
    onCronTextChange: (String) -> Unit,
    cronValid: Boolean,
    upcomingRuns: List<Long>
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        SegPill(text = stringResource(R.string.automation_freq_interval), compact = true, selected = frequency == AutomationFrequency.Interval) {
            onFrequencyChange(AutomationFrequency.Interval)
        }
        SegPill(text = stringResource(R.string.automation_freq_days), compact = true, selected = frequency == AutomationFrequency.EveryXDays) {
            onFrequencyChange(AutomationFrequency.EveryXDays)
        }
        SegPill(text = stringResource(R.string.automation_freq_weekly), compact = true, selected = frequency == AutomationFrequency.WeeklyDays) {
            onFrequencyChange(AutomationFrequency.WeeklyDays)
        }
        SegPill(text = stringResource(R.string.automation_freq_once), compact = true, selected = frequency == AutomationFrequency.Once) {
            onFrequencyChange(AutomationFrequency.Once)
        }
        SegPill(text = stringResource(R.string.automation_freq_cron), compact = true, selected = frequency == AutomationFrequency.CustomCron) {
            onFrequencyChange(AutomationFrequency.CustomCron)
        }
    }
    Spacer(Modifier.height(12.dp))

    when (frequency) {
        AutomationFrequency.Interval -> {
            Text(stringResource(R.string.automation_repeat_every), color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StepperButton(icon = Icons.Outlined.Remove) {
                    val cur = (intervalText.toIntOrNull() ?: 1).coerceAtLeast(1)
                    if (cur > 1) onIntervalTextChange((cur - 1).toString())
                }
                OutlinedTextField(
                    value = intervalText,
                    onValueChange = { onIntervalTextChange(it.filter(Char::isDigit).take(4)) },
                    label = { Text(stringResource(R.string.automation_value)) },
                    singleLine = true,
                    shape = McShape.ControlCompact,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(96.dp)
                )
                StepperButton(icon = Icons.Outlined.Add) {
                    val cur = (intervalText.toIntOrNull() ?: 0).coerceAtLeast(0)
                    onIntervalTextChange((cur + 1).toString())
                }
                SegPill(text = stringResource(R.string.automation_unit_minutes), compact = true, selected = !intervalIsHours) {
                    onIntervalIsHoursChange(false)
                }
                SegPill(text = stringResource(R.string.automation_unit_hours), compact = true, selected = intervalIsHours) {
                    onIntervalIsHoursChange(true)
                }
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("15m" to 15, "30m" to 30, "1h" to 60, "2h" to 120, "4h" to 240, "6h" to 360, "12h" to 720, "24h" to 1440)
                    .forEach { (label, mins) ->
                        SegPill(
                            text = label,
                            compact = true,
                            selected = computedIntervalMinutes(intervalText, intervalIsHours) == mins
                        ) {
                            val isH = mins % 60 == 0
                            onIntervalIsHoursChange(isH)
                            onIntervalTextChange((if (isH) mins / 60 else mins).toString())
                        }
                    }
            }
        }

        AutomationFrequency.EveryXDays -> {
            Text(stringResource(R.string.automation_day_interval), color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = dayIntervalText,
                    onValueChange = { onDayIntervalTextChange(it.filter(Char::isDigit).take(3)) },
                    label = { Text(stringResource(R.string.automation_every_n_days)) },
                    singleLine = true,
                    shape = McShape.ControlCompact,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(124.dp)
                )
                SegPill(text = stringResource(R.string.automation_daily), compact = true, selected = dayIntervalText == "1") {
                    onDayIntervalTextChange("1")
                }
                SegPill(text = "2", compact = true, selected = dayIntervalText == "2") {
                    onDayIntervalTextChange("2")
                }
                SegPill(text = "3", compact = true, selected = dayIntervalText == "3") {
                    onDayIntervalTextChange("3")
                }
            }
            InteractiveTimePicker(hour = hour, minute = minute, onChange = onTimeChange)
        }

        AutomationFrequency.WeeklyDays -> {
            Text(stringResource(R.string.automation_days_of_week), color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            // 7 天圆角方格排布，单行直观点击
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(
                    Calendar.MONDAY,
                    Calendar.TUESDAY,
                    Calendar.WEDNESDAY,
                    Calendar.THURSDAY,
                    Calendar.FRIDAY,
                    Calendar.SATURDAY,
                    Calendar.SUNDAY
                ).forEach { day ->
                    val picked = selectedDays.contains(day)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .pressScale(0.93f)
                            .clip(McShape.Small)
                            .background(if (picked) Indigo else FieldBg)
                            .clickable {
                                onSelectedDaysChange(
                                    if (picked) {
                                        if (selectedDays.size > 1) selectedDays - day else selectedDays
                                    } else {
                                        selectedDays + day
                                    }
                                )
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            dayShortName(day),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (picked) Color.White else Muted,
                            maxLines = 1
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SegPill(
                    text = stringResource(R.string.automation_weekdays),
                    compact = true,
                    selected = selectedDays == setOf(
                        Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY
                    )
                ) {
                    onSelectedDaysChange(
                        setOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY)
                    )
                }
                SegPill(
                    text = stringResource(R.string.automation_weekends),
                    compact = true,
                    selected = selectedDays == setOf(Calendar.SATURDAY, Calendar.SUNDAY)
                ) {
                    onSelectedDaysChange(setOf(Calendar.SATURDAY, Calendar.SUNDAY))
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(stringResource(R.string.automation_week_cadence), color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = weekIntervalText,
                    onValueChange = { onWeekIntervalTextChange(it.filter(Char::isDigit).take(2)) },
                    label = { Text(stringResource(R.string.automation_every_n_weeks)) },
                    singleLine = true,
                    shape = McShape.ControlCompact,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(124.dp)
                )
                SegPill(text = stringResource(R.string.automation_weekly), compact = true, selected = weekIntervalText == "1") {
                    onWeekIntervalTextChange("1")
                }
                SegPill(text = stringResource(R.string.automation_biweekly), compact = true, selected = weekIntervalText == "2") {
                    onWeekIntervalTextChange("2")
                }
            }
            InteractiveTimePicker(hour = hour, minute = minute, onChange = onTimeChange)
        }

        AutomationFrequency.Once -> {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SegPill(text = stringResource(R.string.auto_once_quick_10m), compact = true, selected = false) {
                    onOnceQuickPreset(System.currentTimeMillis() + 10 * 60_000L)
                }
                SegPill(text = stringResource(R.string.auto_once_quick_30m), compact = true, selected = false) {
                    onOnceQuickPreset(System.currentTimeMillis() + 30 * 60_000L)
                }
                SegPill(text = stringResource(R.string.auto_once_quick_1h), compact = true, selected = false) {
                    onOnceQuickPreset(System.currentTimeMillis() + 60 * 60_000L)
                }
                SegPill(text = stringResource(R.string.auto_once_quick_tonight), compact = true, selected = false) {
                    onOnceDayOffsetChange(0); onOnceTimeChange(23, 0)
                }
                SegPill(text = stringResource(R.string.auto_once_quick_tomorrow), compact = true, selected = false) {
                    onOnceDayOffsetChange(1); onOnceTimeChange(8, 0)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SegPill(text = stringResource(R.string.auto_once_date_today), compact = true, selected = onceDayOffset == 0) {
                    onOnceDayOffsetChange(0)
                }
                SegPill(text = stringResource(R.string.auto_once_date_tomorrow), compact = true, selected = onceDayOffset == 1) {
                    onOnceDayOffsetChange(1)
                }
                SegPill(text = stringResource(R.string.auto_once_date_plus_2d), compact = true, selected = onceDayOffset == 2) {
                    onOnceDayOffsetChange(2)
                }
            }
            InteractiveTimePicker(hour = onceHour, minute = onceMinute, onChange = onOnceTimeChange)
            Spacer(Modifier.height(6.dp))
            Text(
                if (onceValid) stringResource(R.string.auto_once_selected_time, formatDateTime(onceAtMs))
                else stringResource(R.string.auto_once_expired_warn),
                color = if (onceValid) Mint else Coral,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
        }

        AutomationFrequency.CustomCron -> {
            Text(stringResource(R.string.automation_cron_expr), color = Muted, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = cronText,
                onValueChange = onCronTextChange,
                singleLine = true,
                shape = McShape.ControlCompact,
                placeholder = { Text("0 4 * * *") },
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(if (cronValid) R.string.automation_cron_valid else R.string.automation_cron_invalid),
                color = if (cronValid) Mint else Coral,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
            if (cronValid && upcomingRuns.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    upcomingRuns.joinToString(" · ") { formatDateTime(it) },
                    color = Indigo,
                    fontSize = 10.5.sp,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.auto_cron_presets_label), color = Muted, fontSize = 11.sp)
            Spacer(Modifier.height(5.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "*/30" to "*/30 * * * *",
                    "04:00" to "0 4 * * *",
                    "Sun 04:00" to "0 4 * * 0",
                    "04:00 & 16:00" to "0 4,16 * * *",
                    "Mon-Fri 02:00" to "0 2 * * 1-5"
                ).forEach { (label, expr) ->
                    SegPill(text = label, compact = true, selected = cronText.trim() == expr) {
                        onCronTextChange(expr)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EventTriggerSection(
    triggerType: AutomationTriggerType,
    onTriggerChange: (AutomationTriggerType) -> Unit,
    emptyMinutes: Int,
    onEmptyMinutesChange: (Int) -> Unit,
    lowTpsThreshold: Double,
    onLowTpsChange: (Double) -> Unit,
    thermalMinLevel: Int,
    onThermalMinLevelChange: (Int) -> Unit,
    cooldownSeconds: Int,
    onCooldownChange: (Int) -> Unit
) {
    val eventTypes = listOf(
        AutomationTriggerType.OnServerReady,
        AutomationTriggerType.OnServerStopped,
        AutomationTriggerType.OnServerCrash,
        AutomationTriggerType.OnPlayerJoin,
        AutomationTriggerType.OnServerEmpty,
        AutomationTriggerType.OnLowTps,
        AutomationTriggerType.OnThermalThrottle
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        eventTypes.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                pair.forEach { ev ->
                    val selected = triggerType == ev
                    val borderColor = if (selected) Indigo else Line
                    val bgColor = if (selected) IndigoSoft.copy(alpha = 0.55f) else FieldBg
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .pressScale(0.96f)
                            .clip(McShape.Row)
                            .background(bgColor)
                            .border(if (selected) 1.5.dp else 1.dp, borderColor, McShape.Row)
                            .clickable { onTriggerChange(ev) }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            triggerIcon(ev),
                            contentDescription = null,
                            tint = if (selected) Indigo else Muted,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(triggerLabelRes(ev)),
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                            color = if (selected) Indigo else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (pair.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }

    Spacer(Modifier.height(8.dp))
    Text(
        stringResource(triggerDescRes(triggerType)),
        fontSize = 11.sp,
        color = Muted,
        lineHeight = 15.sp
    )

    if (triggerType == AutomationTriggerType.OnServerEmpty) {
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.auto_empty_minutes_label), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(5, 10, 15, 30, 60).forEach { mins ->
                SegPill(
                    text = stringResource(R.string.auto_empty_minutes_val, mins),
                    compact = true,
                    selected = emptyMinutes == mins
                ) { onEmptyMinutesChange(mins) }
            }
        }
    }

    if (triggerType == AutomationTriggerType.OnLowTps) {
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.auto_low_tps_label), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(10.0, 12.0, 14.0, 16.0).forEach { tps ->
                SegPill(
                    text = "< ${tps.toInt()}",
                    compact = true,
                    selected = lowTpsThreshold == tps
                ) { onLowTpsChange(tps) }
            }
        }
    }

    if (triggerType == AutomationTriggerType.OnThermalThrottle) {
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.auto_thermal_level_label), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                2 to stringResource(R.string.thermal_level_moderate),
                3 to stringResource(R.string.thermal_level_severe),
                4 to stringResource(R.string.thermal_level_critical)
            ).forEach { (lvl, label) ->
                SegPill(
                    text = label,
                    compact = true,
                    selected = thermalMinLevel == lvl
                ) { onThermalMinLevelChange(lvl) }
            }
        }
    }

    if (triggerType == AutomationTriggerType.OnPlayerJoin ||
        triggerType == AutomationTriggerType.OnLowTps ||
        triggerType == AutomationTriggerType.OnThermalThrottle
    ) {
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.auto_cooldown_label), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                0 to stringResource(R.string.auto_cooldown_none),
                30 to stringResource(R.string.auto_cooldown_sec, 30),
                60 to stringResource(R.string.auto_cooldown_min, 1),
                300 to stringResource(R.string.auto_cooldown_min, 5),
                600 to stringResource(R.string.auto_cooldown_min, 10)
            ).forEach { (sec, label) ->
                SegPill(text = label, compact = true, selected = cooldownSeconds == sec) {
                    onCooldownChange(sec)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InteractiveTimePicker(
    hour: Int,
    minute: Int,
    onChange: (Int, Int) -> Unit
) {
    val context = LocalContext.current
    val haptic = rememberTickHaptic()
    Spacer(Modifier.height(12.dp))
    Text(stringResource(R.string.automation_time), color = Muted, fontSize = 12.sp)
    Spacer(Modifier.height(6.dp))

    Surface(
        color = FieldBg,
        shape = McShape.Row,
        border = BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // 点击打开系统时间滚轮/时钟对话框
            Row(
                modifier = Modifier
                    .clip(McShape.Small)
                    .background(IndigoSoft)
                    .clickable {
                        haptic()
                        TimePickerDialog(
                            context,
                            { _, pickedH, pickedM -> onChange(pickedH, pickedM) },
                            hour,
                            minute,
                            true
                        ).show()
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Outlined.AccessTime, contentDescription = null, tint = Indigo, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    formatTime(hour, minute),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Indigo,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.auto_tap_pick_time),
                    fontSize = 10.sp,
                    color = Indigo.copy(alpha = 0.8f)
                )
            }

            // 快捷 +/- 微调按钮
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SmallStepPill("-1h") { haptic(); onChange((hour + 23) % 24, minute) }
                SmallStepPill("+1h") { haptic(); onChange((hour + 1) % 24, minute) }
                SmallStepPill("+15m") {
                    haptic()
                    val total = (hour * 60 + minute + 15) % (24 * 60)
                    onChange(total / 60, total % 60)
                }
            }
        }
    }

    Spacer(Modifier.height(8.dp))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        listOf(2 to 0, 4 to 0, 8 to 0, 12 to 0, 20 to 0, 23 to 0).forEach { (h, m) ->
            SegPill(text = formatTime(h, m), compact = true, selected = hour == h && minute == m) {
                onChange(h, m)
            }
        }
    }
}

@Composable
private fun SmallStepPill(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .pressScale(0.92f)
            .clip(McShape.Small)
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, Line, McShape.Small)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun StepperButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .pressScale(0.92f)
            .clip(McShape.Small)
            .background(FieldBg)
            .border(1.dp, Line, McShape.Small)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun ActionTile(
    type: AutomationTaskType,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val accent = taskTypeAccent(type)
    val accentSoft = taskTypeAccentSoft(type)
    val bg by animateColorAsState(
        targetValue = if (selected) accentSoft.copy(alpha = 0.65f) else FieldBg,
        animationSpec = tween(McMotion.DurationPress),
        label = "action-tile-bg"
    )
    Row(
        modifier = modifier
            .pressScale(0.96f)
            .clip(McShape.Row)
            .background(bg)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) accent else Line.copy(alpha = 0.65f),
                shape = McShape.Row
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconBadge(
            icon = taskTypeIcon(type),
            containerColor = accentSoft,
            contentColor = accent,
            size = 30.dp,
            iconSize = 16.dp,
            cornerRadius = 9.dp
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                stringResource(taskTypeLabelRes(type)),
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                stringResource(taskTypeDescRes(type)),
                fontSize = 9.5.sp,
                color = Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun VariableChip(token: String, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .pressScale(0.94f)
            .clip(McShape.Small)
            .background(IndigoSoft)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            token,
            fontSize = 10.5.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            color = Indigo
        )
        Text(
            label,
            fontSize = 10.sp,
            color = Indigo.copy(alpha = 0.8f)
        )
    }
}

private fun computedIntervalMinutes(text: String, isHours: Boolean): Int {
    val value = (text.toIntOrNull() ?: 1).coerceAtLeast(1)
    return if (isHours) value * 60 else value
}
