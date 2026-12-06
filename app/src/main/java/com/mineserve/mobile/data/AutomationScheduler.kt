package com.mineserve.mobile.data

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.mineserve.mobile.service.AutomationAlarmReceiver
import com.mineserve.mobile.service.AutomationTaskWorker
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * 自动化定时任务的混合调度器（AlarmManager 主调度 + WorkManager 兜底）。
 *
 * ## 调度策略
 * 1. **主调度（AlarmManager）**：为最近一个待触发定时任务注册 `setExactAndAllowWhileIdle`
 *    （未授精确闹钟权限时退化为 `setAndAllowWhileIdle`），保证设备 Doze 下也能唤醒；
 * 2. **兜底调度（WorkManager）**：同步排一条唯一延时任务（若无精确闹钟权限则对齐目标时间，
 *    有精确闹钟权限则在目标时间 +90 秒后做漏跑兜底）；一旦主闹钟正常触发并重排下一次，
 *    兜底任务会被 `ExistingWorkPolicy.REPLACE` 顺延，不会重复执行。
 * 3. **多任务同刻聚合**：同一时刻（±10 秒窗口）到点的多个任务在单次唤醒中按序执行，
 *    不再漏掉同分钟的第二条任务。
 */
object AutomationScheduler {
    private const val TAG = "AutomationScheduler"
    private const val REQUEST_CODE = 3120
    private const val WORK_NAME_FALLBACK = "automation_fallback_alarm"
    const val EXTRA_TASK_ID = "automation_task_id"

    /** 同刻到点窗口容差（10 秒）：同时刻排期的多条任务一次唤醒一起拉起 */
    const val DUE_TOLERANCE_MS = 10_000L

    /** 重复任务过期补跑宽限窗口（30 分钟）：超出后跳过并重排未来时间，避免开机误触几小时前的停/重启 */
    const val REPEAT_MISSED_GRACE_MS = 30 * 60_000L

    /** 单次任务过期补跑宽限窗口（24 小时） */
    const val ONCE_MISSED_GRACE_MS = 24 * 60 * 60_000L

    /**
     * 为尚未排期（`nextRunMs <= 0`）的启用定时任务补上下一次触发时间；
     * 事件触发任务统一将 `nextRunMs` 归零，不占用定时闹钟。
     */
    fun withNextRunsAssigned(
        tasks: List<AutomationTask>,
        now: Long = System.currentTimeMillis()
    ): List<AutomationTask> = tasks.map { task ->
        when {
            !task.isScheduleTrigger -> if (task.nextRunMs != 0L) task.copy(nextRunMs = 0L) else task
            task.enabled && task.nextRunMs <= 0L -> {
                val computed = computeNextRun(task, now)
                if (task.frequency == AutomationFrequency.Once && computed <= 0L) {
                    task.copy(enabled = false, nextRunMs = 0L)
                } else {
                    task.copy(nextRunMs = computed)
                }
            }
            else -> task
        }
    }

    /** 找出所有在 [now] + [DUE_TOLERANCE_MS] 内已到点的启用定时任务，按计划时间升序排列。 */
    fun collectDueTasks(
        tasks: List<AutomationTask>,
        now: Long = System.currentTimeMillis()
    ): List<AutomationTask> = tasks
        .filter { it.enabled && it.isScheduleTrigger && it.nextRunMs in 1L..(now + DUE_TOLERANCE_MS) }
        .sortedBy { it.nextRunMs }

    /** 判断一条已到点任务是否超出宽限窗口（设备长时间关机/休眠错过）。 */
    fun isOverdueBeyondGrace(task: AutomationTask, now: Long = System.currentTimeMillis()): Boolean {
        if (task.nextRunMs <= 0L || task.nextRunMs >= now) return false
        val overdue = now - task.nextRunMs
        val grace = if (task.frequency == AutomationFrequency.Once) ONCE_MISSED_GRACE_MS else REPEAT_MISSED_GRACE_MS
        return overdue > grace
    }

    /** 检查精确闹钟权限（Android 12+）。 */
    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
    }

    /** 只按最近一个待触发定时任务注册/更新主闹钟与兜底 WorkManager（幂等）。 */
    fun register(context: Context, tasks: List<AutomationTask>) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        val now = System.currentTimeMillis()
        val next = tasks
            .filter { it.enabled && it.isScheduleTrigger && it.nextRunMs > 0L }
            .minByOrNull { it.nextRunMs }

        if (next == null) {
            if (am != null) cancelAlarm(am, context)
            cancelFallbackWork(context)
            return
        }

        // 过期任务最快 3 秒后触发补跑/跳过判定，避免紧循环
        val triggerAt = next.nextRunMs.coerceAtLeast(now + 3_000L)
        val pi = pendingIntent(context, next.id)
        var exactArmed = false

        if (am != null) {
            try {
                val canExact = canScheduleExactAlarms(context)
                if (canExact) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                    exactArmed = true
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                }
            } catch (_: SecurityException) {
                runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi) }
            } catch (e: Exception) {
                Log.w(TAG, "AlarmManager 注册失败: ${e.message}")
                runCatching { am.set(AlarmManager.RTC_WAKEUP, triggerAt, pi) }
            }
        }

        // 兜底 WorkManager：有精确闹钟时在 +90s 兜底，无精确闹钟权限时紧贴目标时间执行
        val fallbackDelayMs = if (exactArmed) {
            (triggerAt - now).coerceAtLeast(3_000L) + 90_000L
        } else {
            (triggerAt - now).coerceAtLeast(3_000L)
        }
        scheduleFallbackWork(context, next.id, fallbackDelayMs)
    }

    /** 最佳努力取当前任务列表（仅在内存态已就绪时），供 Receiver 同步重排闹钟使用。 */
    fun latestTasks(context: Context): List<AutomationTask>? = runCatching {
        com.mineserve.mobile.McApplication.get(context).repository.currentConfigOrNull()?.automationTasks
    }.getOrNull()

    /**
     * 计算 [task] 在 [referenceTime] 之后的下一次触发时间（毫秒）。
     *
     * - [AutomationFrequency.Once]：`onceAtMs`（若已过则 0L）
     * - [AutomationFrequency.Interval]：`referenceTime + 周期`
     * - [AutomationFrequency.EveryXDays]：今天该时刻已过则顺延 `dayInterval` 天
     * - [AutomationFrequency.WeeklyDays]：向后找第一个命中且满足周间隔的日子（支持同周多天）
     * - [AutomationFrequency.CustomCron]：交给 [CronExpression.next]
     */
    fun computeNextRun(task: AutomationTask, referenceTime: Long = System.currentTimeMillis()): Long {
        if (!task.isScheduleTrigger) return 0L
        return when (task.frequency) {
            AutomationFrequency.Once -> {
                if (task.onceAtMs > referenceTime) task.onceAtMs else 0L
            }

            AutomationFrequency.Interval -> {
                val mins = task.intervalMinutes.coerceAtLeast(1)
                referenceTime + mins * 60_000L
            }

            AutomationFrequency.EveryXDays -> {
                val step = task.dayInterval.coerceAtLeast(1)
                val cal = Calendar.getInstance().apply {
                    timeInMillis = referenceTime
                    set(Calendar.HOUR_OF_DAY, task.hour.coerceIn(0, 23))
                    set(Calendar.MINUTE, task.minute.coerceIn(0, 59))
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                if (cal.timeInMillis <= referenceTime) cal.add(Calendar.DAY_OF_YEAR, step)
                cal.timeInMillis
            }

            AutomationFrequency.WeeklyDays -> {
                val selectedDays = task.daysOfWeek.ifEmpty { listOf(Calendar.SUNDAY) }
                val weekInterval = task.weekInterval.coerceAtLeast(1)
                val cal = Calendar.getInstance().apply {
                    timeInMillis = referenceTime
                    set(Calendar.HOUR_OF_DAY, task.hour.coerceIn(0, 23))
                    set(Calendar.MINUTE, task.minute.coerceIn(0, 59))
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                if (cal.timeInMillis <= referenceTime) cal.add(Calendar.DAY_OF_YEAR, 1)

                val anchorWeekStart = if (task.lastRunMs > 0L) weekStartMillis(task.lastRunMs) else 0L
                val maxDaysAhead = (7 * weekInterval + 7).coerceAtMost(90)
                for (d in 0 until maxDaysAhead) {
                    val dow = cal.get(Calendar.DAY_OF_WEEK)
                    if (selectedDays.contains(dow)) {
                        if (weekInterval <= 1 || anchorWeekStart == 0L) {
                            return cal.timeInMillis
                        }
                        val targetWeekStart = weekStartMillis(cal.timeInMillis)
                        val weeksDiff = ((targetWeekStart - anchorWeekStart) / WEEK_MS).toInt()
                        // 同一激活周的其余选定日（weeksDiff == 0）或跨越完整的 weekInterval 周均放行
                        if (weeksDiff == 0 || weeksDiff >= weekInterval) {
                            return cal.timeInMillis
                        }
                    }
                    cal.add(Calendar.DAY_OF_YEAR, 1)
                }
                cal.timeInMillis
            }

            AutomationFrequency.CustomCron -> {
                val cron = CronExpression.parse(task.cron)
                val next = cron?.next(referenceTime) ?: 0L
                if (next > 0L) next else referenceTime + 3_600_000L
            }
        }
    }

    /** 计算未来最多 [count] 次计划触发时间戳（用于 UI 预览）。 */
    fun computeUpcomingRuns(
        task: AutomationTask,
        count: Int = 3,
        from: Long = System.currentTimeMillis()
    ): List<Long> {
        if (!task.isScheduleTrigger || count <= 0) return emptyList()
        if (task.frequency == AutomationFrequency.Once) {
            return if (task.onceAtMs > from) listOf(task.onceAtMs) else emptyList()
        }
        val result = ArrayList<Long>(count)
        var cursor = from
        var simulatedTask = task
        repeat(count) {
            val next = computeNextRun(simulatedTask, cursor)
            if (next <= cursor) return result
            result += next
            simulatedTask = simulatedTask.copy(lastRunMs = next)
            cursor = next
        }
        return result
    }

    private const val WEEK_MS = 7L * 24 * 60 * 60 * 1000L

    private fun weekStartMillis(timeMs: Long): Long {
        val cal = Calendar.getInstance().apply {
            timeInMillis = timeMs
            firstDayOfWeek = Calendar.MONDAY
            set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    private fun scheduleFallbackWork(context: Context, taskId: String, delayMs: Long) {
        runCatching {
            val req = OneTimeWorkRequestBuilder<AutomationTaskWorker>()
                .setInitialDelay(delayMs.coerceAtLeast(1_000L), TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(AutomationTaskWorker.KEY_TASK_ID to taskId))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                WORK_NAME_FALLBACK,
                ExistingWorkPolicy.REPLACE,
                req
            )
        }.onFailure { e ->
            Log.w(TAG, "WorkManager 兜底调度失败: ${e.message}")
        }
    }

    private fun cancelFallbackWork(context: Context) {
        runCatching {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME_FALLBACK)
        }
    }

    private fun cancelAlarm(am: AlarmManager, context: Context) {
        am.cancel(pendingIntent(context, ""))
    }

    private fun pendingIntent(context: Context, taskId: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, AutomationAlarmReceiver::class.java).apply {
                putExtra(EXTRA_TASK_ID, taskId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
}
