package com.mineserve.mobile.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.data.AutomationScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 自动化定时任务闹钟触发点。
 *
 * ## 后台可靠性加固
 * 1. **冷启动安全重排**：若进程刚被系统唤醒、内存态尚未就绪，通过 `goAsync()` 在 IO 线程读取配置，
 *    乐观推进本次触发任务的下一次时间并立即重排闹钟，保证「服务未起 / 闹钟链永不中断」；
 * 2. **双通道执行**：优先通过 [McForegroundService.enqueueAutomationTask] 启动前台服务执行；
 *    若系统因未授权精确闹钟或后台限制拦截 FGS 启动，立即回退到加急 [AutomationTaskWorker]
 *    在后台完成执行，不再静默丢弃。
 */
class AutomationAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getStringExtra(AutomationScheduler.EXTRA_TASK_ID) ?: return
        val appContext = context.applicationContext

        // 快速路径：内存态已就绪时同步乐观重排
        val cachedTasks = AutomationScheduler.latestTasks(appContext)
        if (cachedTasks != null) {
            rearmOptimistically(appContext, cachedTasks, taskId)
            val fgsStarted = McForegroundService.enqueueAutomationTask(appContext, taskId, runNow = false)
            if (!fgsStarted) {
                enqueueFallbackWorker(appContext, taskId)
            }
            return
        }

        // 冷启动路径：进程刚被唤醒，内存态尚未加载，使用 goAsync() 安全读盘并接力
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val tasks = runCatching {
                    McApplication.get(appContext).repository.currentConfig().automationTasks
                }.getOrNull()
                if (tasks != null) {
                    rearmOptimistically(appContext, tasks, taskId)
                }
                val fgsStarted = McForegroundService.enqueueAutomationTask(appContext, taskId, runNow = false)
                if (!fgsStarted) {
                    enqueueFallbackWorker(appContext, taskId)
                }
            } finally {
                pending.finish()
            }
        }
    }

    private fun rearmOptimistically(
        context: Context,
        tasks: List<com.mineserve.mobile.data.AutomationTask>,
        taskId: String
    ) {
        val now = System.currentTimeMillis()
        val rearmed = tasks.map { task ->
            if (task.id == taskId && task.enabled && task.isScheduleTrigger) {
                val next = AutomationScheduler.computeNextRun(task, now)
                task.copy(lastRunMs = now, nextRunMs = next)
            } else {
                task
            }
        }
        runCatching { AutomationScheduler.register(context, rearmed) }
    }

    private fun enqueueFallbackWorker(context: Context, taskId: String) {
        runCatching {
            val req = OneTimeWorkRequestBuilder<AutomationTaskWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setInputData(workDataOf(AutomationTaskWorker.KEY_TASK_ID to taskId))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "automation_due_${taskId}",
                ExistingWorkPolicy.REPLACE,
                req
            )
        }
    }
}
