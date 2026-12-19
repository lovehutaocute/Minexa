package com.mineserve.mobile.widget

import android.content.Context
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.R
import com.mineserve.mobile.data.ServerEventNotifier
import com.mineserve.mobile.data.WidgetUpdater
import com.mineserve.mobile.server.BackupManager
import com.mineserve.mobile.server.sendSaveWorld
import com.mineserve.mobile.service.McForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 控制台组件的后台动作实现（由 [McForegroundService] 在服务作用域中调用）。
 * 完成后会通过 [WidgetUpdater.finishAction] 清除忙碌态并向用户反馈结果。
 */
object WidgetConsoleActions {

    @Volatile private var backupRunning = false

    /** 供广播入口提前判断是否已在备份，避免弹出矛盾的提示 Toast。 */
    val isBackupRunning: Boolean get() = backupRunning

    /** 启动服务器（后台执行完整启动流程，失败发事件通知）。 */
    suspend fun startServer(context: Context): Boolean {
        val app = McApplication.get(context)
        val repo = app.repository
        val config = repo.configFlow.first()
        return try {
            app.serverController.start(config)
            ensureForegroundService(context)
            WidgetUpdater.finishAction(context, WidgetActionReceiver.ACTION_WIDGET_START, null, false)
            true
        } catch (e: CancellationException) {
            WidgetUpdater.finishAction(context, WidgetActionReceiver.ACTION_WIDGET_START, null, false)
            throw e
        } catch (e: Exception) {
            ServerEventNotifier.notify(
                app,
                app.getString(R.string.notif_schedule_start_fail_title),
                app.getString(R.string.notif_schedule_start_fail_text, e.message ?: ""),
                ServerEventNotifier.ID_SCHEDULE_FAIL, 1
            )
            WidgetUpdater.finishAction(
                context,
                WidgetActionReceiver.ACTION_WIDGET_START,
                app.getString(R.string.widget_feedback_start_failed)
            )
            false
        }
    }

    /**
     * 拉起前台服务。已在前台就什么都不做；没起则走 startForegroundService（前台服务内部会
     * 补齐 startForeground，不会造成 5 秒 ANR/崩溃）。
     */
    private fun ensureForegroundService(context: Context) {
        runCatching {
            val intent = android.content.Intent(context, McForegroundService::class.java)
                .setAction(McForegroundService.ACTION_START)
            if (McForegroundService.isRunning) context.startService(intent)
            else context.startForegroundService(intent)
        }
    }

    /** 停止服务器。 */
    suspend fun stopServer(context: Context): Boolean {
        val app = McApplication.get(context)
        val ok = try {
            app.serverController.stop()
            true
        } catch (e: CancellationException) {
            WidgetUpdater.finishAction(context, WidgetActionReceiver.ACTION_WIDGET_STOP, null, false)
            throw e
        } catch (_: Exception) {
            false
        }
        WidgetUpdater.finishAction(
            context,
            WidgetActionReceiver.ACTION_WIDGET_STOP,
            app.getString(if (ok) R.string.widget_feedback_stopped else R.string.widget_feedback_stop_failed)
        )
        return ok
    }

    /** 桌面组件“刷新状态”：请求前台服务立即同步状态并重绘组件（只读）。 */
    suspend fun refreshServerStatus(context: Context): Unit = withContext(Dispatchers.IO) {
        try {
            val app = McApplication.get(context)
            if (!app.repository.termuxRuntime.isMcRunning() && !McForegroundService.isRunning) {
                return@withContext
            }
            val intent = android.content.Intent(context, McForegroundService::class.java)
                .setAction(McForegroundService.ACTION_REFRESH_STATUS)
            if (McForegroundService.isRunning) {
                context.startService(intent)
            } else {
                context.startForegroundService(intent)
            }
        } catch (_: Exception) {
            // 厂商限制或服务未就绪时保持现状，避免组件点击崩溃。
        }
    }

    /** 保存世界：按核心类型发 save-all / save hold。 */
    suspend fun saveWorld(context: Context): Boolean {
        val app = McApplication.get(context)
        val repo = app.repository
        val config = repo.configFlow.first()
        val core = config.installedCores.find { it.name == config.activeCoreName }
        if (core == null || !repo.termuxRuntime.isMcRunning()) {
            WidgetUpdater.finishAction(
                context,
                WidgetActionReceiver.ACTION_SAVE,
                app.getString(R.string.widget_feedback_save_offline)
            )
            return false
        }
        val sent = repo.termuxRuntime.sendSaveWorld(core.core)
        WidgetUpdater.finishAction(
            context,
            WidgetActionReceiver.ACTION_SAVE,
            app.getString(if (sent) R.string.widget_feedback_saved else R.string.widget_feedback_save_failed)
        )
        return sent
    }

    /** 存档备份：先按核心类型保存，再打包世界快照，完成后发事件通知。 */
    suspend fun backupWorld(context: Context): Boolean {
        val app = McApplication.get(context)
        if (backupRunning) {
            WidgetUpdater.finishAction(
                context,
                WidgetActionReceiver.ACTION_BACKUP,
                app.getString(R.string.widget_feedback_backup_busy)
            )
            return false
        }
        backupRunning = true
        try {
            val repo = app.repository
            val config = repo.configFlow.first()
            val core = config.installedCores.find { it.name == config.activeCoreName }
            if (core == null) {
                WidgetUpdater.finishAction(
                    context,
                    WidgetActionReceiver.ACTION_BACKUP,
                    app.getString(R.string.widget_feedback_backup_failed)
                )
                return false
            }
            if (repo.termuxRuntime.isMcRunning()) {
                repo.termuxRuntime.sendSaveWorld(core.core)
                delay(1_800L)
            }
            val path = BackupManager(app.termuxRuntime).backupWorldToExternal(
                core.dirName, BackupManager.BackupOrigin.Manual, config.maxSnapshots
            )
            if (path == null) {
                ServerEventNotifier.notify(
                    app,
                    app.getString(R.string.widget_backup_failed_title),
                    app.getString(R.string.widget_backup_failed_text),
                    ServerEventNotifier.ID_SCHEDULE_FAIL, 1
                )
                WidgetUpdater.finishAction(
                    context,
                    WidgetActionReceiver.ACTION_BACKUP,
                    app.getString(R.string.widget_feedback_backup_failed)
                )
                return false
            }
            ServerEventNotifier.notify(
                app,
                app.getString(R.string.widget_backup_done_title),
                app.getString(R.string.widget_backup_done_text, java.io.File(path).name),
                ServerEventNotifier.ID_BACKUP_DONE, 1
            )
            WidgetUpdater.finishAction(
                context,
                WidgetActionReceiver.ACTION_BACKUP,
                app.getString(R.string.widget_feedback_backup_done)
            )
            return true
        } finally {
            backupRunning = false
        }
    }
}
