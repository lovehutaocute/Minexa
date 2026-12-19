package com.mineserve.mobile.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.R
import com.mineserve.mobile.data.WidgetPreferences
import com.mineserve.mobile.data.WidgetUpdater
import com.mineserve.mobile.service.McForegroundService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 桌面组件按钮的统一广播入口：控制台启停、存档保存/备份，
 * 以及组件的“立即刷新”（只读，不受操作按钮开关限制）。
 *
 * ## 为什么 onReceive 里不能直接跑动作
 *
 * 这些动作大多是**分钟级**的：启动服务端要下载核心、装依赖、跑 autoRepair；
 * 备份要打包整个世界。因此这里只做即时反馈（Toast + 按钮忙碌态），
 * 实际长任务转交给 [McForegroundService] 执行。
 */
class WidgetActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        // 状态刷新只读且是组件核心功能，不纳入“允许操作按钮”开关。
        if (action == ACTION_REFRESH_STATUS) {
            val pending = goAsync()
            McApplication.get(context).scope().launch {
                try {
                    WidgetConsoleActions.refreshServerStatus(context)
                    WidgetUpdater.refreshNow(context)
                    WidgetUpdater.showToast(context, context.getString(R.string.widget_feedback_refreshed))
                } finally {
                    pending.finish()
                }
            }
            return
        }
        if (!WidgetPreferences.areActionsEnabled(context)) return
        when (action) {
            ACTION_WIDGET_START -> dispatchWithFeedback(
                context, action, R.string.widget_feedback_starting, timeoutMs = 20_000L
            )
            ACTION_WIDGET_STOP -> dispatchWithFeedback(
                context, action, R.string.widget_feedback_stopping, timeoutMs = 20_000L
            )
            ACTION_SAVE -> dispatchWithFeedback(
                context, action, R.string.widget_feedback_saving, timeoutMs = 10_000L
            )
            ACTION_BACKUP -> {
                if (WidgetConsoleActions.isBackupRunning) {
                    WidgetUpdater.showToast(context, context.getString(R.string.widget_feedback_backup_busy))
                    return
                }
                dispatchWithFeedback(
                    context, action, R.string.widget_feedback_backing_up, timeoutMs = 60_000L
                )
            }
        }
    }

    private fun dispatchWithFeedback(
        context: Context,
        action: String,
        busyHintRes: Int,
        timeoutMs: Long
    ) {
        if (!McForegroundService.enqueueWidgetAction(context, action)) {
            WidgetUpdater.showToast(context, context.getString(R.string.widget_feedback_service_failed))
            return
        }
        WidgetUpdater.markActionBusy(context, action, context.getString(busyHintRes), timeoutMs)
    }

    companion object {
        const val ACTION_WIDGET_START = "com.mineserve.mobile.widget.START_SERVER"
        const val ACTION_WIDGET_STOP = "com.mineserve.mobile.widget.STOP_SERVER"
        const val ACTION_SAVE = "com.mineserve.mobile.widget.SAVE_WORLD"
        const val ACTION_BACKUP = "com.mineserve.mobile.widget.BACKUP_WORLD"
        const val ACTION_REFRESH_STATUS = "com.mineserve.mobile.widget.REFRESH_STATUS"

        /**
         * 执行一个组件动作。由 [McForegroundService] 在服务作用域内调用，
         * 不在广播回调里执行。
         */
        suspend fun dispatchWidgetAction(context: Context, action: String) {
            when (action) {
                ACTION_WIDGET_START -> WidgetConsoleActions.startServer(context)
                ACTION_WIDGET_STOP -> WidgetConsoleActions.stopServer(context)
                ACTION_SAVE -> WidgetConsoleActions.saveWorld(context)
                ACTION_BACKUP -> WidgetConsoleActions.backupWorld(context)
            }
        }

        /**
         * 执行一个定时任务动作（开/停服）。由 [McForegroundService] 在服务作用域内调用。
         */
        suspend fun dispatchScheduleAction(context: Context, action: String) {
            val app = com.mineserve.mobile.McApplication.get(context)
            val repository = app.repository
            val config = repository.configFlow.first()
            val controller = app.serverController
            if (action == com.mineserve.mobile.data.ScheduleManager.ACTION_START_SERVER) {
                try {
                    // start 本身是 suspend：直接挂起调用即可，不要再套 runBlocking
                    //（会无谓占用一个 IO 线程并屏蔽结构化取消）。
                    controller.start(config, userInitiated = false)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    com.mineserve.mobile.data.ServerEventNotifier.notify(
                        app,
                        app.getString(com.mineserve.mobile.R.string.notif_schedule_start_fail_title),
                        app.getString(
                            com.mineserve.mobile.R.string.notif_schedule_start_fail_text,
                            e.message ?: ""
                        ),
                        com.mineserve.mobile.data.ServerEventNotifier.ID_SCHEDULE_FAIL, 1
                    )
                }
            } else if (action == com.mineserve.mobile.data.ScheduleManager.ACTION_STOP_SERVER) {
                runCatching { controller.stop() }
            }
        }
    }
}
