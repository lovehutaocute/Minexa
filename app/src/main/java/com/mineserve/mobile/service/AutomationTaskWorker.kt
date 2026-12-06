package com.mineserve.mobile.service

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/**
 * 自动化任务的 WorkManager 执行器（兜底通道）。
 *
 * 当系统因未授予精确闹钟权限或省电策略拦截后台 `startForegroundService()` 时，
 * 由 [AutomationAlarmReceiver] / [com.mineserve.mobile.data.AutomationScheduler]
 * 自动回退到这里，在后台工作线程可靠完成任务并续排下一次闹钟。
 */
class AutomationTaskWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID)
        val runNow = inputData.getBoolean(KEY_RUN_NOW, false)
        return try {
            if (runNow && !taskId.isNullOrBlank()) {
                AutomationRunner.runTaskNow(applicationContext, taskId)
            } else {
                AutomationRunner.runScheduledDueTasks(applicationContext, taskId)
            }
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "后台自动化 Worker 执行异常: ${e.message}", e)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "AutomationTaskWorker"
        const val KEY_TASK_ID = "task_id"
        const val KEY_RUN_NOW = "run_now"
    }
}
