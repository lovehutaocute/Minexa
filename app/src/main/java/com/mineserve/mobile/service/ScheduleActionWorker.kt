package com.mineserve.mobile.service

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.data.ScheduleManager
import com.mineserve.mobile.widget.WidgetActionReceiver
import kotlinx.coroutines.flow.first

/**
 * 每日定时开/停服的 WorkManager 兜底执行器。
 *
 * 当 Android 12–17 后台限制拦截 [McForegroundService.enqueueScheduleAction]（例如用户未授予精确闹钟或
 * 厂商省电策略阻断后台拉起前台服务）时，由 [ScheduleAlarmReceiver] 兜底投递到这里执行，避免定时任务静默丢失。
 */
class ScheduleActionWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val action = inputData.getString(KEY_SCHEDULE_ACTION)?.takeIf { it.isNotBlank() }
            ?: return Result.success()
        return try {
            WidgetActionReceiver.dispatchScheduleAction(applicationContext, action)
            runCatching {
                val cfg = McApplication.get(applicationContext).repository.configFlow.first()
                ScheduleManager.register(applicationContext, cfg)
            }
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "定时任务兜底执行失败 ($action): ${e.message}")
            Result.success()
        }
    }

    companion object {
        const val KEY_SCHEDULE_ACTION = "schedule_action"
        private const val TAG = "ScheduleActionWorker"
    }
}
