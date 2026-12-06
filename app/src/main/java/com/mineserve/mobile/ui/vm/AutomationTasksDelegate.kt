package com.mineserve.mobile.ui.vm

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.mineserve.mobile.R
import com.mineserve.mobile.data.AutomationHistoryStore
import com.mineserve.mobile.data.AutomationScheduler
import com.mineserve.mobile.data.AutomationTask
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.service.AutomationTaskWorker
import com.mineserve.mobile.service.McForegroundService

internal class AutomationTasksDelegate(
    private val app: Context,
    private val updateAndSaveConfig: ((McConfig) -> McConfig) -> McConfig,
    private val reportMessage: (String) -> Unit,
    private val reportError: (String) -> Unit
) {
    /**
     * 变更任务列表并落盘、重排下一次闹钟。
     */
    private fun updateAutomationTasks(transform: (List<AutomationTask>) -> List<AutomationTask>) {
        val updated = try {
            updateAndSaveConfig { config ->
                config.copy(
                    automationTasks = AutomationScheduler.withNextRunsAssigned(transform(config.automationTasks))
                )
            }
        } catch (e: Exception) {
            reportError(app.getString(R.string.s191, e.message))
            return
        }
        AutomationScheduler.register(app, updated.automationTasks)
    }

    fun addAutomationTask(task: AutomationTask) {
        updateAutomationTasks { it + task.copy(nextRunMs = 0L) }
        reportMessage(app.getString(R.string.auto_msg_task_saved, task.name))
    }

    fun updateAutomationTask(task: AutomationTask) {
        updateAutomationTasks { list ->
            list.map { if (it.id == task.id) task.copy(nextRunMs = 0L) else it }
        }
        reportMessage(app.getString(R.string.auto_msg_task_saved, task.name))
    }

    fun deleteAutomationTask(id: String) {
        updateAutomationTasks { list -> list.filterNot { it.id == id } }
        reportMessage(app.getString(R.string.auto_msg_task_deleted))
    }

    fun setAutomationTaskEnabled(id: String, enabled: Boolean) = updateAutomationTasks { list ->
        list.map {
            if (it.id == id) it.copy(enabled = enabled, nextRunMs = if (enabled) 0L else it.nextRunMs) else it
        }
    }

    fun runAutomationTaskNow(id: String) {
        val started = McForegroundService.enqueueAutomationTask(app, id, runNow = true)
        if (!started) {
            runCatching {
                val req = OneTimeWorkRequestBuilder<AutomationTaskWorker>()
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .setInputData(
                        workDataOf(
                            AutomationTaskWorker.KEY_TASK_ID to id,
                            AutomationTaskWorker.KEY_RUN_NOW to true
                        )
                    )
                    .build()
                WorkManager.getInstance(app).enqueueUniqueWork(
                    "automation_now_$id",
                    ExistingWorkPolicy.REPLACE,
                    req
                )
            }
        }
        reportMessage(app.getString(R.string.auto_msg_running_now))
    }

    fun clearHistory() {
        AutomationHistoryStore.clear(app)
        reportMessage(app.getString(R.string.auto_msg_history_cleared))
    }
}
