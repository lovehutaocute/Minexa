package com.mineserve.mobile.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.mineserve.mobile.McApplication
import kotlinx.coroutines.launch

/**
 * WebDAV 高级定时同步闹钟触发接收器（支持精确到分钟的间隔与每天固定时刻）。
 *
 * 闹钟到点后立即入队一次受 Wi-Fi 约束保护的 [WebDavBackupWorker] 任务，
 * 并由 Worker 执行完后自动续排下一次计划同步。
 */
class WebDavSyncAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val pending = goAsync()
        McApplication.get(appContext).scope().launch {
            try {
                val config = runCatching {
                    McApplication.get(appContext).repository.currentConfig()
                }.getOrNull() ?: return@launch
                if (config.webDavEnabled && config.webDavUrl.isNotBlank()) {
                    WebDavBackupWorker.enqueueOneShot(appContext, config)
                }
            } finally {
                pending.finish()
            }
        }
    }
}
