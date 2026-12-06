package com.mineserve.mobile.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

@Serializable
data class AutomationLogEntry(
    val id: String = java.util.UUID.randomUUID().toString().take(8),
    val taskId: String,
    val taskName: String,
    val taskType: AutomationTaskType,
    val triggerLabel: String,
    val status: AutomationRunStatus,
    val message: String,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * 自动化任务执行记录与实时运行中状态存储。
 *
 * 使用轻量 SharedPreferences 独立持久化最近 30 条记录，
 * 避免频繁执行时反复重写整个 [McConfig] DataStore。
 */
object AutomationHistoryStore {
    private const val PREFS_NAME = "automation_history_prefs"
    private const val KEY_LOGS = "logs_json"
    private const val MAX_ENTRIES = 30

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    private val _logs = MutableStateFlow<List<AutomationLogEntry>>(emptyList())
    val logs: StateFlow<List<AutomationLogEntry>> = _logs.asStateFlow()

    private val _runningTaskIds = MutableStateFlow<Set<String>>(emptySet())
    val runningTaskIds: StateFlow<Set<String>> = _runningTaskIds.asStateFlow()

    @Volatile
    private var loaded = false
    private val lock = Any()

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            val raw = runCatching {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_LOGS, null)
            }.getOrNull()
            val parsed = if (!raw.isNullOrBlank()) {
                runCatching {
                    json.decodeFromString(ListSerializer(AutomationLogEntry.serializer()), raw)
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            _logs.value = parsed
            loaded = true
        }
    }

    fun markRunning(taskId: String, running: Boolean) {
        _runningTaskIds.update { current ->
            if (running) current + taskId else current - taskId
        }
    }

    fun append(context: Context, entry: AutomationLogEntry) {
        ensureLoaded(context)
        synchronized(lock) {
            val updated = (listOf(entry) + _logs.value).take(MAX_ENTRIES)
            _logs.value = updated
            runCatching {
                val encoded = json.encodeToString(ListSerializer(AutomationLogEntry.serializer()), updated)
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_LOGS, encoded)
                    .apply()
            }
        }
    }

    fun clear(context: Context) {
        ensureLoaded(context)
        synchronized(lock) {
            _logs.value = emptyList()
            runCatching {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .remove(KEY_LOGS)
                    .apply()
            }
        }
    }
}
