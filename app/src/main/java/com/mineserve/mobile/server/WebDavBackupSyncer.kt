package com.mineserve.mobile.server

import android.content.Context
import android.util.Log
import com.mineserve.mobile.ai.AiCredentialVault
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.ServerEventNotifier
import com.mineserve.mobile.data.WebDavSyncScheduleMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/** 最近一次 WebDAV 同步状态快照（持久化于 SharedPreferences，供设置页展示） */
data class WebDavSyncStatus(
    val lastSyncTimeMs: Long = 0L,
    val lastFileName: String = "",
    val lastSuccess: Boolean = false,
    val lastError: String = "",
    val lastPrunedCount: Int = 0
)

/**
 * WebDAV 备份同步编排器：
 * - 不修改现有 [BackupManager] 打包逻辑，仅负责把 [ExternalBackupStore.listBackups] 最新备份 zip 同步至远端；
 * - 密码仅从 [AiCredentialVault]（AndroidKeyStore 硬件加密）读取，绝不写入日志或 `McConfig`；
 * - 内置指数退避重试（5s → 15s → 30s，鉴权/权限错误立即终止）；
 * - 上传完成并核验远端文件后才清理超出 `keepCount`（最近 N 份）的旧备份，防止误删；
 * - 最终失败通过 [ServerEventNotifier] 发出系统通知。
 */
object WebDavBackupSyncer {
    private const val TAG = "WebDavBackupSyncer"
    private const val PREFS_NAME = "webdav_sync_state"
    const val VAULT_PASSWORD_KEY = "webdav_backup_password"

    private const val KEY_LAST_TIME = "last_sync_time"
    private const val KEY_LAST_FILE = "last_sync_file"
    private const val KEY_LAST_OK = "last_sync_ok"
    private const val KEY_LAST_ERR = "last_sync_err"
    private const val KEY_LAST_PRUNED = "last_sync_pruned"
    private const val KEY_LAST_SIG = "last_uploaded_sig"
    private const val KEY_LAST_SUCCESS_TIME = "last_success_sync_time"
    private const val KEY_LAST_SUCCESS_TARGET = "last_success_target"

    /** 允许 WorkManager / Alarm / 前台巡检提前最多 60 秒对齐整点，避免差几秒错过本轮窗口。 */
    internal const val INTERVAL_JITTER_GRACE_MS = 60_000L

    private val syncMutex = Mutex()
    private val RETRY_DELAYS_MS = longArrayOf(5_000L, 15_000L, 30_000L)

    data class SyncOutcome(
        val ok: Boolean,
        val uploadedFileName: String? = null,
        val skippedUnchanged: Boolean = false,
        val skippedByInterval: Boolean = false,
        val prunedCount: Int = 0,
        val error: String? = null
    )

    fun savePassword(context: Context, password: String) {
        AiCredentialVault(context).putSecret(VAULT_PASSWORD_KEY, password)
    }

    fun getPassword(context: Context): String =
        runCatching { AiCredentialVault(context).getSecret(VAULT_PASSWORD_KEY) }.getOrDefault("")

    fun hasPassword(context: Context): Boolean =
        runCatching { AiCredentialVault(context).hasSecret(VAULT_PASSWORD_KEY) }.getOrDefault(false)

    fun readStatus(context: Context): WebDavSyncStatus {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return WebDavSyncStatus(
            lastSyncTimeMs = prefs.getLong(KEY_LAST_TIME, 0L),
            lastFileName = prefs.getString(KEY_LAST_FILE, "").orEmpty(),
            lastSuccess = prefs.getBoolean(KEY_LAST_OK, false),
            lastError = prefs.getString(KEY_LAST_ERR, "").orEmpty(),
            lastPrunedCount = prefs.getInt(KEY_LAST_PRUNED, 0)
        )
    }

    private fun writeStatus(
        context: Context,
        fileName: String,
        ok: Boolean,
        error: String = "",
        prunedCount: Int = 0,
        uploadedSignature: String? = null,
        successTargetKey: String? = null
    ) {
        val now = System.currentTimeMillis()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().apply {
            putLong(KEY_LAST_TIME, now)
            putString(KEY_LAST_FILE, fileName)
            putBoolean(KEY_LAST_OK, ok)
            putString(KEY_LAST_ERR, error)
            putInt(KEY_LAST_PRUNED, prunedCount)
            if (uploadedSignature != null) putString(KEY_LAST_SIG, uploadedSignature)
            if (ok) {
                putLong(KEY_LAST_SUCCESS_TIME, now)
                if (successTargetKey != null) putString(KEY_LAST_SUCCESS_TARGET, successTargetKey)
            }
            apply()
        }
    }

    internal fun buildTargetKey(config: McConfig): String {
        val urlKey = config.webDavUrl.trim().trimEnd('/')
        val pathKey = config.webDavRemotePath.trim().trimEnd('/')
        return "$urlKey|$pathKey"
    }

    internal fun buildSyncSignature(file: File, config: McConfig): String {
        return "${file.name}|${file.length()}|${file.lastModified()}|${buildTargetKey(config)}"
    }

    /** 读取最近一次成功同步的时间戳（兼容旧版未单写 last_success_sync_time 的状态）。 */
    fun readLastSuccessTimeMs(context: Context): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getLong(
            KEY_LAST_SUCCESS_TIME,
            if (prefs.getBoolean(KEY_LAST_OK, false)) prefs.getLong(KEY_LAST_TIME, 0L) else 0L
        )
    }

    /** 格式化分钟间隔为友好中文（如 `20 分钟`、`1 小时`、`1 小时 30 分钟`）。 */
    fun formatIntervalMinutes(totalMinutes: Int): String {
        val safe = totalMinutes.coerceIn(5, 10_080)
        val hours = safe / 60
        val mins = safe % 60
        return when {
            hours == 0 -> "$mins 分钟"
            mins == 0 -> "$hours 小时"
            else -> "$hours 小时 $mins 分钟"
        }
    }

    /** 格式化每日定时时刻（如 `03:30`）。 */
    fun formatDailyTime(hour: Int, minute: Int): String =
        String.format(Locale.US, "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))

    /** 格式化当前 WebDAV 同步计划摘要。 */
    fun formatScheduleSummary(config: McConfig): String = when (config.webDavScheduleMode) {
        WebDavSyncScheduleMode.Interval -> "每 ${formatIntervalMinutes(config.effectiveWebDavIntervalMinutes)}同步"
        WebDavSyncScheduleMode.Daily -> "每天 ${formatDailyTime(config.webDavDailyHour, config.webDavDailyMinute)} 同步"
    }

    /**
     * 判断距离上次成功同步是否已达到用户设定的同步间隔 [intervalMinutes]（分钟）。
     * - 未曾同步过（`lastSuccessTimeMs <= 0`）或时钟回拨时立即允许；
     * - 弹性宽限不超过 `min(60s, interval / 10)`，短周期（如 5–20 分钟）也不会被明显提前触发。
     */
    internal fun isIntervalMinutesElapsed(
        lastSuccessTimeMs: Long,
        nowMs: Long,
        intervalMinutes: Int
    ): Boolean {
        if (lastSuccessTimeMs <= 0L) return true
        val elapsed = nowMs - lastSuccessTimeMs
        if (elapsed < 0L) return true
        val intervalMs = intervalMinutes.coerceIn(5, 10_080).toLong() * 60_000L
        val graceMs = minOf(INTERVAL_JITTER_GRACE_MS, intervalMs / 10L)
        val minGapMs = (intervalMs - graceMs).coerceAtLeast(60_000L)
        return elapsed >= minGapMs
    }

    /** 兼容旧单测入口（按小时检查）。 */
    internal fun isIntervalElapsed(
        lastSuccessTimeMs: Long,
        nowMs: Long,
        intervalHours: Int
    ): Boolean = isIntervalMinutesElapsed(
        lastSuccessTimeMs = lastSuccessTimeMs,
        nowMs = nowMs,
        intervalMinutes = intervalHours.coerceIn(1, 168) * 60
    )

    /**
     * 统一判断当前时刻 [nowMs] 是否已到达 WebDAV 同步窗口（支持「按分钟间隔」与「每天固定时刻」）。
     */
    fun isSyncDue(
        config: McConfig,
        lastSuccessTimeMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Boolean {
        return when (config.webDavScheduleMode) {
            WebDavSyncScheduleMode.Interval ->
                isIntervalMinutesElapsed(lastSuccessTimeMs, nowMs, config.effectiveWebDavIntervalMinutes)

            WebDavSyncScheduleMode.Daily -> {
                val nowZoned = Instant.ofEpochMilli(nowMs).atZone(zoneId)
                val todaySlot = ZonedDateTime.of(
                    nowZoned.toLocalDate(),
                    java.time.LocalTime.of(
                        config.webDavDailyHour.coerceIn(0, 23),
                        config.webDavDailyMinute.coerceIn(0, 59)
                    ),
                    zoneId
                ).toInstant().toEpochMilli()
                val slotTriggerStart = todaySlot - INTERVAL_JITTER_GRACE_MS
                // 今天还没到设定时刻：未到窗口（本地自动备份不会提前上传）
                if (nowMs < slotTriggerStart) return false
                // 已到或已过今天的设定时刻：若上次成功同步早于今天的设定时刻（或从未同步），则立即执行一次
                lastSuccessTimeMs <= 0L || lastSuccessTimeMs < slotTriggerStart
            }
        }
    }

    /**
     * 计算下一次计划同步的绝对时间戳（毫秒），供 AlarmManager / WorkManager 排期与 UI 预览使用。
     */
    fun computeNextScheduledRunMs(
        config: McConfig,
        lastSuccessTimeMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): Long {
        return when (config.webDavScheduleMode) {
            WebDavSyncScheduleMode.Interval -> {
                val intervalMs = config.effectiveWebDavIntervalMinutes.toLong() * 60_000L
                val candidate = if (lastSuccessTimeMs > 0L && lastSuccessTimeMs <= nowMs) {
                    lastSuccessTimeMs + intervalMs
                } else {
                    nowMs + intervalMs
                }
                if (candidate <= nowMs + 15_000L) nowMs + intervalMs else candidate
            }

            WebDavSyncScheduleMode.Daily -> {
                val hour = config.webDavDailyHour.coerceIn(0, 23)
                val minute = config.webDavDailyMinute.coerceIn(0, 59)
                val nowZoned = Instant.ofEpochMilli(nowMs).atZone(zoneId)
                val todaySlot = ZonedDateTime.of(
                    nowZoned.toLocalDate(),
                    java.time.LocalTime.of(hour, minute),
                    zoneId
                )
                val todayMs = todaySlot.toInstant().toEpochMilli()
                val alreadySyncedToday = lastSuccessTimeMs >= todayMs - INTERVAL_JITTER_GRACE_MS
                if (todayMs > nowMs + 15_000L && !alreadySyncedToday) {
                    todayMs
                } else {
                    todaySlot.plusDays(1).toInstant().toEpochMilli()
                }
            }
        }
    }

    /**
     * 同步本地最新的备份 zip 到 WebDAV。
     *
     * @param force true 时忽略「已上传过同签名文件」去重检查（供用户手动点击「立即上传」）
     * @param notifyOnFailure 最终失败后是否发系统通知
     */
    suspend fun syncLatestBackup(
        context: Context,
        config: McConfig,
        backupManager: BackupManager,
        force: Boolean = false,
        notifyOnFailure: Boolean = true,
        logSink: (String) -> Unit = {},
        onProgress: (uploadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): SyncOutcome = syncMutex.withLock {
        val password = getPassword(context)
        val target = ExternalBackupStore.webDavTarget(config, password)
            ?: return@withLock SyncOutcome(ok = false, error = "请先填写 WebDAV 地址")

        if (!ExternalBackupStore.hasPermission(context)) {
            return@withLock SyncOutcome(ok = false, error = "未授予外部存储权限，无法读取本地备份目录")
        }

        val backups = ExternalBackupStore.listBackups()
        val latest = backups.maxByOrNull { it.lastModified() }
            ?: return@withLock SyncOutcome(ok = false, error = "本地备份目录暂无可上传的 zip 备份")

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val sig = buildSyncSignature(latest, config)
        val targetKey = buildTargetKey(config)
        if (!force) {
            val lastSig = prefs.getString(KEY_LAST_SIG, "")
            if (sig == lastSig) {
                return@withLock SyncOutcome(ok = true, uploadedFileName = latest.name, skippedUnchanged = true)
            }
            // 严格遵守用户设定的同步时间计划（按分钟间隔 / 每天固定时刻），避免本地短周期自动备份提前上传
            val lastSuccessTimeMs = readLastSuccessTimeMs(context)
            val lastSuccessTarget = prefs.getString(KEY_LAST_SUCCESS_TARGET, "").orEmpty()
            val sameTarget = lastSuccessTarget.isEmpty() || lastSuccessTarget == targetKey
            if (sameTarget && !isSyncDue(config, lastSuccessTimeMs, System.currentTimeMillis())) {
                return@withLock SyncOutcome(ok = true, uploadedFileName = latest.name, skippedByInterval = true)
            }
        }

        val info = backupManager.parseExternalBackup(latest.name, latest.lastModified())
        val instanceId = info.dirName?.takeIf { it.isNotBlank() } ?: "default"
        val keepCount = config.webDavKeepCount.coerceIn(1, 50)

        syncFileWithTarget(
            target = target,
            localFile = latest,
            instanceId = instanceId,
            keepCount = keepCount,
            onProgress = onProgress,
            onSuccess = { pruned ->
                writeStatus(
                    context = context,
                    fileName = latest.name,
                    ok = true,
                    prunedCount = pruned,
                    uploadedSignature = sig,
                    successTargetKey = targetKey
                )
                val pruneNote = if (pruned > 0) "，已清理 $pruned 份过期远端备份" else ""
                logSink("[backup] WebDAV 上传完成：${latest.name}$pruneNote")
            },
            onFailure = { reason ->
                writeStatus(context = context, fileName = latest.name, ok = false, error = reason)
                logSink("[backup] WebDAV 上传失败（${latest.name}）：$reason")
                if (notifyOnFailure) {
                    ServerEventNotifier.notify(
                        context = context,
                        title = "WebDAV 备份上传失败",
                        text = "${latest.name} 上传失败：$reason",
                        id = ServerEventNotifier.ID_WEBDAV_FAIL,
                        requiredLevel = 1
                    )
                }
            }
        )
    }

    /**
     * 核心重试与保留策略（与 Android Context 解耦，便于单元测试直接验证）。
     */
    internal suspend fun syncFileWithTarget(
        target: BackupTarget,
        localFile: File,
        instanceId: String,
        keepCount: Int,
        retryDelaysMs: LongArray = RETRY_DELAYS_MS,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
        onSuccess: (prunedCount: Int) -> Unit = {},
        onFailure: (reason: String) -> Unit = {}
    ): SyncOutcome {
        var lastError: Exception? = null
        val maxAttempts = retryDelaysMs.size + 1
        for (attempt in 1..maxAttempts) {
            try {
                target.ensureDir(instanceId)
                target.upload(localFile, instanceId, localFile.name, onProgress)
                val verified = if (target is WebDavBackupTarget) {
                    target.verifyRemoteFile(instanceId, localFile.name, expectedMinBytes = localFile.length())
                } else {
                    true
                }
                if (!verified) {
                    throw IllegalStateException("远端文件核验未通过，保留现有远端备份不清理")
                }
                val pruned = pruneRemoteBackups(target, instanceId, keepCount.coerceIn(1, 50), keepFileName = localFile.name)
                onSuccess(pruned)
                return SyncOutcome(ok = true, uploadedFileName = localFile.name, prunedCount = pruned)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                val nonRetryable = e is WebDavHttpException && e.isNonRetryable
                runCatching { Log.w(TAG, "WebDAV upload attempt $attempt/$maxAttempts failed: ${e.message}") }
                if (nonRetryable || attempt >= maxAttempts) break
                delay(retryDelaysMs[attempt - 1])
            }
        }
        val reason = lastError?.message?.takeIf { it.isNotBlank() } ?: "网络连接失败"
        onFailure(reason)
        return SyncOutcome(ok = false, uploadedFileName = localFile.name, error = reason)
    }

    /** 保留最近 [keepCount] 份远端备份，绝不误删刚刚上传成功的 [keepFileName]。 */
    internal suspend fun pruneRemoteBackups(
        target: BackupTarget,
        instanceId: String,
        keepCount: Int,
        keepFileName: String
    ): Int {
        if (keepCount <= 0) return 0
        val files = runCatching { target.listFiles(instanceId) }.getOrElse { return 0 }
        if (files.size <= keepCount) return 0
        // 按真实修改时间倒序排列（时间不可用时回退按文件名），防止 world_/server_/custom_ 前缀混排时误删新备份
        val ordered = files.sortedWith(
            compareByDescending<RemoteBackupEntry> { it.lastModifiedMs }
                .thenByDescending { it.name }
        )
        val toDelete = ordered.drop(keepCount).filterNot { it.name == keepFileName }
        var deleted = 0
        for (entry in toDelete) {
            runCatching {
                target.delete(instanceId, entry.name)
                deleted++
            }.onFailure { e ->
                runCatching { Log.w(TAG, "WebDAV delete old backup '${entry.name}' failed: ${e.message}") }
            }
        }
        return deleted
    }
}
