package com.mineserve.mobile.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Campaign
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.DeviceThermostat
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.outlined.TimerOff
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.mineserve.mobile.R
import com.mineserve.mobile.data.AutomationFrequency
import com.mineserve.mobile.data.AutomationRunStatus
import com.mineserve.mobile.data.AutomationServerCondition
import com.mineserve.mobile.data.AutomationTask
import com.mineserve.mobile.data.AutomationTaskType
import com.mineserve.mobile.data.AutomationTriggerType
import com.mineserve.mobile.data.AutomationTunnelScope
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.MintSoft
import com.mineserve.mobile.ui.theme.Muted
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

internal val AmberAccent = Color(0xFFD9822B)
internal val AmberSoft = Color(0x26D9822B)

@Composable
internal fun automationTriggerSummary(task: AutomationTask): String = when (task.triggerType) {
    AutomationTriggerType.Schedule -> automationFrequencyLabel(task)
    AutomationTriggerType.OnServerReady -> stringResource(R.string.auto_trigger_ready)
    AutomationTriggerType.OnServerStopped -> stringResource(R.string.auto_trigger_stopped)
    AutomationTriggerType.OnServerCrash -> stringResource(R.string.auto_trigger_crash)
    AutomationTriggerType.OnPlayerJoin -> stringResource(R.string.auto_trigger_player_join)
    AutomationTriggerType.OnServerEmpty -> stringResource(R.string.auto_desc_empty, task.emptyMinutes.coerceAtLeast(1))
    AutomationTriggerType.OnLowTps -> stringResource(
        R.string.auto_desc_low_tps,
        String.format(Locale.US, "%.1f", task.lowTpsThreshold)
    )
    AutomationTriggerType.OnThermalThrottle -> stringResource(
        R.string.auto_desc_thermal,
        thermalLevelLabel(task.thermalMinLevel)
    )
}

@Composable
internal fun thermalLevelLabel(minLevel: Int): String = stringResource(
    when (minLevel.coerceIn(2, 4)) {
        3 -> R.string.thermal_level_severe
        4 -> R.string.thermal_level_critical
        else -> R.string.thermal_level_moderate
    }
)

@Composable
internal fun automationFrequencyLabel(task: AutomationTask): String = when (task.frequency) {
    AutomationFrequency.Interval -> {
        val mins = task.intervalMinutes.coerceAtLeast(1)
        if (mins >= 60 && mins % 60 == 0) {
            stringResource(R.string.auto_desc_interval_hours, mins / 60)
        } else {
            stringResource(R.string.auto_desc_interval_minutes, mins)
        }
    }

    AutomationFrequency.EveryXDays -> {
        val time = formatTime(task.hour, task.minute)
        if (task.dayInterval <= 1) stringResource(R.string.auto_desc_daily, time)
        else stringResource(R.string.auto_desc_every_n_days, task.dayInterval, time)
    }

    AutomationFrequency.WeeklyDays -> {
        val time = formatTime(task.hour, task.minute)
        val days = task.daysOfWeek.ifEmpty { listOf(Calendar.SUNDAY) }
            .sorted()
            .map { dayShortName(it) }
            .joinToString(", ")
        if (task.weekInterval <= 1) stringResource(R.string.auto_desc_weekly, days, time)
        else stringResource(R.string.auto_desc_every_n_weeks, task.weekInterval, days, time)
    }

    AutomationFrequency.CustomCron ->
        if (task.cron.isBlank()) stringResource(R.string.automation_freq_cron)
        else stringResource(R.string.auto_desc_cron, task.cron)

    AutomationFrequency.Once -> {
        val formatted = if (task.onceAtMs > 0L) formatDateTime(task.onceAtMs) else formatTime(task.hour, task.minute)
        stringResource(R.string.auto_desc_once, formatted)
    }
}

@Composable
internal fun dayShortName(day: Int): String = stringResource(
    when (day) {
        Calendar.MONDAY -> R.string.auto_day_mon
        Calendar.TUESDAY -> R.string.auto_day_tue
        Calendar.WEDNESDAY -> R.string.auto_day_wed
        Calendar.THURSDAY -> R.string.auto_day_thu
        Calendar.FRIDAY -> R.string.auto_day_fri
        Calendar.SATURDAY -> R.string.auto_day_sat
        else -> R.string.auto_day_sun
    }
)

internal fun triggerIcon(trigger: AutomationTriggerType): ImageVector = when (trigger) {
    AutomationTriggerType.Schedule -> Icons.Outlined.Schedule
    AutomationTriggerType.OnServerReady -> Icons.Outlined.Bolt
    AutomationTriggerType.OnServerStopped -> Icons.Outlined.PowerSettingsNew
    AutomationTriggerType.OnServerCrash -> Icons.Outlined.WarningAmber
    AutomationTriggerType.OnPlayerJoin -> Icons.Outlined.PersonAdd
    AutomationTriggerType.OnServerEmpty -> Icons.Outlined.TimerOff
    AutomationTriggerType.OnLowTps -> Icons.Outlined.Speed
    AutomationTriggerType.OnThermalThrottle -> Icons.Outlined.DeviceThermostat
}

internal fun triggerLabelRes(trigger: AutomationTriggerType): Int = when (trigger) {
    AutomationTriggerType.Schedule -> R.string.auto_trigger_schedule
    AutomationTriggerType.OnServerReady -> R.string.auto_trigger_ready
    AutomationTriggerType.OnServerStopped -> R.string.auto_trigger_stopped
    AutomationTriggerType.OnServerCrash -> R.string.auto_trigger_crash
    AutomationTriggerType.OnPlayerJoin -> R.string.auto_trigger_player_join
    AutomationTriggerType.OnServerEmpty -> R.string.auto_trigger_empty
    AutomationTriggerType.OnLowTps -> R.string.auto_trigger_low_tps
    AutomationTriggerType.OnThermalThrottle -> R.string.auto_trigger_thermal
}

internal fun triggerDescRes(trigger: AutomationTriggerType): Int = when (trigger) {
    AutomationTriggerType.Schedule -> R.string.auto_trigger_schedule
    AutomationTriggerType.OnServerReady -> R.string.auto_trigger_ready_desc
    AutomationTriggerType.OnServerStopped -> R.string.auto_trigger_stopped_desc
    AutomationTriggerType.OnServerCrash -> R.string.auto_trigger_crash_desc
    AutomationTriggerType.OnPlayerJoin -> R.string.auto_trigger_player_join_desc
    AutomationTriggerType.OnServerEmpty -> R.string.auto_trigger_empty_desc
    AutomationTriggerType.OnLowTps -> R.string.auto_trigger_low_tps_desc
    AutomationTriggerType.OnThermalThrottle -> R.string.auto_trigger_thermal_desc
}

internal fun taskTypeLabelRes(type: AutomationTaskType): Int = when (type) {
    AutomationTaskType.StartServer -> R.string.auto_type_start
    AutomationTaskType.StopServer -> R.string.auto_type_stop
    AutomationTaskType.WorldBackup -> R.string.auto_type_world_backup
    AutomationTaskType.CustomBackup -> R.string.auto_type_custom_backup
    AutomationTaskType.FullBackup -> R.string.auto_type_full_backup
    AutomationTaskType.WebDavSync -> R.string.auto_type_webdav_sync
    AutomationTaskType.RestartServer -> R.string.auto_type_restart
    AutomationTaskType.BroadcastMessage -> R.string.auto_type_broadcast
    AutomationTaskType.CustomCommand -> R.string.auto_type_command
    AutomationTaskType.SaveWorld -> R.string.auto_type_save_world
    AutomationTaskType.OptimizeChunks -> R.string.auto_type_optimize_chunks
    AutomationTaskType.CleanLogs -> R.string.auto_type_clean_logs
    AutomationTaskType.StartTunnel -> R.string.auto_type_start_tunnel
    AutomationTaskType.StopTunnel -> R.string.auto_type_stop_tunnel
    AutomationTaskType.SendNotification -> R.string.auto_type_send_notify
}

internal fun taskTypeDescRes(type: AutomationTaskType): Int = when (type) {
    AutomationTaskType.StartServer -> R.string.auto_type_start_desc
    AutomationTaskType.StopServer -> R.string.auto_type_stop_desc
    AutomationTaskType.WorldBackup -> R.string.auto_type_world_backup_desc
    AutomationTaskType.CustomBackup -> R.string.auto_type_custom_backup_desc
    AutomationTaskType.FullBackup -> R.string.auto_type_full_backup_desc
    AutomationTaskType.WebDavSync -> R.string.auto_type_webdav_sync_desc
    AutomationTaskType.RestartServer -> R.string.auto_type_restart_desc
    AutomationTaskType.BroadcastMessage -> R.string.auto_type_broadcast_desc
    AutomationTaskType.CustomCommand -> R.string.auto_type_command_desc
    AutomationTaskType.SaveWorld -> R.string.auto_type_save_world_desc
    AutomationTaskType.OptimizeChunks -> R.string.auto_type_optimize_chunks_desc
    AutomationTaskType.CleanLogs -> R.string.auto_type_clean_logs_desc
    AutomationTaskType.StartTunnel -> R.string.auto_type_start_tunnel_desc
    AutomationTaskType.StopTunnel -> R.string.auto_type_stop_tunnel_desc
    AutomationTaskType.SendNotification -> R.string.auto_type_send_notify_desc
}

internal fun taskTypeIcon(type: AutomationTaskType): ImageVector = when (type) {
    AutomationTaskType.StartServer -> Icons.Outlined.PlayArrow
    AutomationTaskType.StopServer -> Icons.Outlined.PowerSettingsNew
    AutomationTaskType.WorldBackup,
    AutomationTaskType.CustomBackup,
    AutomationTaskType.FullBackup -> Icons.Outlined.Archive
    AutomationTaskType.WebDavSync -> Icons.Outlined.CloudUpload
    AutomationTaskType.RestartServer -> Icons.Outlined.RestartAlt
    AutomationTaskType.BroadcastMessage -> Icons.Outlined.Campaign
    AutomationTaskType.CustomCommand -> Icons.Outlined.Terminal
    AutomationTaskType.SaveWorld -> Icons.Outlined.Save
    AutomationTaskType.OptimizeChunks -> Icons.Outlined.AutoFixHigh
    AutomationTaskType.CleanLogs -> Icons.Outlined.CleaningServices
    AutomationTaskType.StartTunnel -> Icons.Outlined.Hub
    AutomationTaskType.StopTunnel -> Icons.Outlined.CloudOff
    AutomationTaskType.SendNotification -> Icons.Outlined.NotificationsActive
}

@Composable
internal fun taskTypeAccent(type: AutomationTaskType): Color = when (type) {
    AutomationTaskType.StartServer,
    AutomationTaskType.WorldBackup,
    AutomationTaskType.CustomBackup,
    AutomationTaskType.FullBackup,
    AutomationTaskType.WebDavSync,
    AutomationTaskType.SaveWorld,
    AutomationTaskType.StartTunnel -> Mint

    AutomationTaskType.StopServer,
    AutomationTaskType.RestartServer,
    AutomationTaskType.StopTunnel -> Coral

    AutomationTaskType.OptimizeChunks,
    AutomationTaskType.CleanLogs -> AmberAccent

    AutomationTaskType.BroadcastMessage,
    AutomationTaskType.CustomCommand,
    AutomationTaskType.SendNotification -> Indigo
}

@Composable
internal fun taskTypeAccentSoft(type: AutomationTaskType): Color = when (type) {
    AutomationTaskType.StartServer,
    AutomationTaskType.WorldBackup,
    AutomationTaskType.CustomBackup,
    AutomationTaskType.FullBackup,
    AutomationTaskType.WebDavSync,
    AutomationTaskType.SaveWorld,
    AutomationTaskType.StartTunnel -> MintSoft

    AutomationTaskType.StopServer,
    AutomationTaskType.RestartServer,
    AutomationTaskType.StopTunnel -> CoralSoft

    AutomationTaskType.OptimizeChunks,
    AutomationTaskType.CleanLogs -> AmberSoft

    AutomationTaskType.BroadcastMessage,
    AutomationTaskType.CustomCommand,
    AutomationTaskType.SendNotification -> IndigoSoft
}

@Composable
internal fun defaultTaskName(type: AutomationTaskType): String = stringResource(taskTypeLabelRes(type))

@Composable
internal fun serverConditionLabel(condition: AutomationServerCondition): String = stringResource(
    when (condition) {
        AutomationServerCondition.Any -> R.string.auto_cond_any
        AutomationServerCondition.OnlyWhenRunning -> R.string.auto_cond_running
        AutomationServerCondition.OnlyWhenStopped -> R.string.auto_cond_stopped
        AutomationServerCondition.OnlyWhenPlayersOnline -> R.string.auto_cond_players_online
        AutomationServerCondition.OnlyWhenNoPlayers -> R.string.auto_cond_no_players
    }
)

@Composable
internal fun tunnelScopeLabel(scope: AutomationTunnelScope): String = stringResource(
    when (scope) {
        AutomationTunnelScope.Frp -> R.string.auto_scope_frp
        AutomationTunnelScope.Playit -> R.string.auto_scope_playit
        AutomationTunnelScope.Stun -> R.string.auto_scope_stun
        AutomationTunnelScope.All -> R.string.auto_scope_all
    }
)

@Composable
internal fun conditionSummaryText(task: AutomationTask): String {
    val parts = buildList {
        if (task.serverCondition != AutomationServerCondition.Any) {
            add(serverConditionLabel(task.serverCondition))
        }
        if (task.requireWifi) add("Wi-Fi")
        if (task.onlyWhenCharging) add(stringResource(R.string.auto_cond_charging))
        if (task.minBatteryPercent > 0) add(stringResource(R.string.auto_cond_battery_pct, task.minBatteryPercent))
    }
    return if (parts.isEmpty()) stringResource(R.string.auto_cond_summary_none) else parts.joinToString(" · ")
}

@Composable
internal fun runStatusColor(status: AutomationRunStatus): Color = when (status) {
    AutomationRunStatus.Success -> Mint
    AutomationRunStatus.Skipped -> AmberAccent
    AutomationRunStatus.Failed -> Coral
    AutomationRunStatus.None -> Muted
}

@Composable
internal fun runStatusLabel(status: AutomationRunStatus): String = when (status) {
    AutomationRunStatus.Success -> stringResource(R.string.auto_status_success)
    AutomationRunStatus.Skipped -> stringResource(R.string.auto_status_skipped)
    AutomationRunStatus.Failed -> stringResource(R.string.auto_status_failed)
    AutomationRunStatus.None -> ""
}

internal fun formatTime(hour: Int, minute: Int): String =
    String.format(Locale.US, "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))

internal fun formatTimestamp(ms: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))

internal fun formatDateTime(ms: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
