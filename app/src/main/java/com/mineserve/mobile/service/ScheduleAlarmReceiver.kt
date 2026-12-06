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
import com.mineserve.mobile.data.ScheduleManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 每日定时开/停服触发点。
 *
 * ## 为什么不能在 goAsync() 里跑完
 *
 * 定时开服的耗时是分钟级的（下载核心、装依赖、autoRepair），而 PendingResult
 * 有硬性时限（后台 60s），超时系统按 ANR 处理并杀掉 App 进程——正在运行的 MC
 * 会跟着一起死。所以这里只做转交：优先交给 [McForegroundService]；若 Android 12–17
 * 后台限制拦截前台服务启动，则自动回退到加急 [ScheduleActionWorker] 执行，同时在冷启动下
 * 通过轻量 `goAsync()` 读配置重排次日闹钟，保证闹钟链永不中断。
 */
class ScheduleAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.getStringExtra(ScheduleManager.EXTRA_ACTION) ?: return
        val appContext = context.applicationContext

        val cached = ScheduleManager.latestConfig(appContext)
        if (cached != null) {
            runCatching { ScheduleManager.register(appContext, cached) }
            if (!McForegroundService.enqueueScheduleAction(appContext, action)) {
                enqueueFallbackWorker(appContext, action)
            }
            return
        }

        // 冷启动路径：内存态尚未加载，使用 goAsync() 轻量读盘重排次日闹钟再转交执行
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                runCatching {
                    val cfg = McApplication.get(appContext).repository.currentConfig()
                    ScheduleManager.register(appContext, cfg)
                }
                if (!McForegroundService.enqueueScheduleAction(appContext, action)) {
                    enqueueFallbackWorker(appContext, action)
                }
            } finally {
                pending.finish()
            }
        }
    }

    private fun enqueueFallbackWorker(context: Context, action: String) {
        runCatching {
            val req = OneTimeWorkRequestBuilder<ScheduleActionWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .setInputData(workDataOf(ScheduleActionWorker.KEY_SCHEDULE_ACTION to action))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "schedule_action_$action",
                ExistingWorkPolicy.REPLACE,
                req
            )
        }
    }
}
