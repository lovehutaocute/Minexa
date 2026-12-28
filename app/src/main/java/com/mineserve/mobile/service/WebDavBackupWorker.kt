package com.mineserve.mobile.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.server.BackupManager
import com.mineserve.mobile.server.WebDavBackupSyncer
import java.util.concurrent.TimeUnit

/**
 * WebDAV 远程备份后台同步任务（支持精确到分钟的周期同步、每天固定时刻同步 + 本地自动备份联动触发）。
 *
 * 采用「AlarmManager 主唤醒 + WorkManager 延时单次任务链」混合调度：
 * - 突破 Android `PeriodicWorkRequest` 最短 15 分钟且无法对齐每日固定时刻的限制；
 * - 每次同步完成（或跳过）后自动计算并排期下一次同步，形成自愈调度链；
 * - [WebDavBackupSyncer] 内部持有互斥锁与同步窗口判定，多路触发绝不重复上传。
 */
class WebDavBackupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? McApplication ?: return Result.success()
        val config = runCatching { app.repository.currentConfig() }.getOrNull() ?: return Result.success()
        if (!config.webDavEnabled || config.webDavUrl.isBlank()) {
            cancelSchedule(app)
            return Result.success()
        }

        val backupManager = BackupManager(app.termuxRuntime)
        WebDavBackupSyncer.syncLatestBackup(
            context = app,
            config = config,
            backupManager = backupManager,
            force = false,
            notifyOnFailure = true,
            logSink = { app.termuxRuntime.emitLog(it) }
        )
        // 无论本次成功、因未满间隔跳过还是失败，都重排下一次计划任务以保持调度链不断
        syncSchedule(app, config)
        return Result.success()
    }

    companion object {
        private const val TAG = "WebDavBackupWorker"
        private const val LEGACY_PERIODIC_WORK_NAME = "webdav_backup_periodic_sync"
        private const val SCHEDULED_WORK_NAME = "webdav_backup_scheduled_sync"
        private const val ONESHOT_WORK_NAME = "webdav_backup_oneshot_sync"
        private const val ALARM_REQUEST_CODE = 3190

        private fun buildConstraints(wifiOnly: Boolean): Constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()

        private fun alarmPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, WebDavSyncAlarmReceiver::class.java)
            return PendingIntent.getBroadcast(
                context,
                ALARM_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun cancelAlarm(context: Context) {
            runCatching {
                val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
                am.cancel(alarmPendingIntent(context))
            }
        }

        /** 取消所有 WebDAV 定时调度（闹钟 + WorkManager）。 */
        fun cancelSchedule(context: Context) {
            cancelAlarm(context)
            runCatching {
                val wm = WorkManager.getInstance(context)
                wm.cancelUniqueWork(LEGACY_PERIODIC_WORK_NAME)
                wm.cancelUniqueWork(SCHEDULED_WORK_NAME)
            }
        }

        /** 根据最新配置注册或取消 WebDAV 定时同步任务（支持精确到分钟的间隔与每日固定时刻）。 */
        fun syncSchedule(context: Context, config: McConfig) {
            runCatching {
                val wm = WorkManager.getInstance(context)
                // 清理旧版 PeriodicWorkRequest，统一改由精准计划链驱动
                wm.cancelUniqueWork(LEGACY_PERIODIC_WORK_NAME)

                if (!config.webDavEnabled || config.webDavUrl.isBlank()) {
                    cancelAlarm(context)
                    wm.cancelUniqueWork(SCHEDULED_WORK_NAME)
                    return
                }

                val now = System.currentTimeMillis()
                val lastSuccess = WebDavBackupSyncer.readLastSuccessTimeMs(context)
                val nextRunMs = WebDavBackupSyncer.computeNextScheduledRunMs(config, lastSuccess, now)
                val delayMs = (nextRunMs - now).coerceAtLeast(15_000L)

                // 1. 注册 AlarmManager 主唤醒（支持精确闹钟时走 setExactAndAllowWhileIdle）
                val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
                var exactArmed = false
                if (am != null) {
                    val pi = alarmPendingIntent(context)
                    try {
                        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
                        } else {
                            true
                        }
                        if (canExact) {
                            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextRunMs, pi)
                            exactArmed = true
                        } else {
                            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextRunMs, pi)
                        }
                    } catch (_: SecurityException) {
                        runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextRunMs, pi) }
                    } catch (e: Exception) {
                        Log.w(TAG, "WebDAV 闹钟注册失败，交由 WorkManager 兜底: ${e.message}")
                    }
                }

                // 2. 注册 WorkManager 兜底延时任务（主闹钟精准触发时延后 45 秒做漏跑兜底）
                val workerDelayMs = if (exactArmed) delayMs + 45_000L else delayMs
                val req = OneTimeWorkRequestBuilder<WebDavBackupWorker>()
                    .setInitialDelay(workerDelayMs, TimeUnit.MILLISECONDS)
                    .setConstraints(buildConstraints(config.webDavWifiOnly))
                    .build()
                wm.enqueueUniqueWork(
                    SCHEDULED_WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    req
                )
            }.onFailure { e ->
                Log.w(TAG, "WebDAV 定时任务注册失败: ${e.message}")
            }
        }

        /** 本地自动备份完成或闹钟触发时立即入队一次 WebDAV 同步（遵守仅 Wi-Fi 约束与时间计划）。 */
        fun enqueueOneShot(context: Context, config: McConfig) {
            if (!config.webDavEnabled || config.webDavUrl.isBlank()) return
            runCatching {
                val req = OneTimeWorkRequestBuilder<WebDavBackupWorker>()
                    .setConstraints(buildConstraints(config.webDavWifiOnly))
                    .build()
                WorkManager.getInstance(context).enqueueUniqueWork(
                    ONESHOT_WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    req
                )
            }.onFailure { e ->
                Log.w(TAG, "WebDAV 单次同步入队失败: ${e.message}")
            }
        }
    }
}
