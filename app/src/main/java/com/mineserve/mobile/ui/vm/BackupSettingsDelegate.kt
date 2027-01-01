package com.mineserve.mobile.ui.vm

import android.content.Context
import com.mineserve.mobile.data.AutoBackupType
import com.mineserve.mobile.data.BackupScopeItem
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.WebDavSyncScheduleMode
import com.mineserve.mobile.server.BackupManager
import com.mineserve.mobile.server.ExternalBackupStore
import com.mineserve.mobile.server.RemoteBackupEntry
import com.mineserve.mobile.server.WebDavBackupSyncer
import com.mineserve.mobile.server.WebDavSyncStatus
import com.mineserve.mobile.service.WebDavBackupWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal class BackupSettingsDelegate(
    private val app: Context,
    private val scope: CoroutineScope,
    private val config: StateFlow<McConfig>,
    private val backupManager: BackupManager,
    private val activeDirName: () -> String?,
    private val updateConfig: ((McConfig) -> McConfig) -> Unit,
    private val logSink: (String) -> Unit = {},
    private val reportMessage: (String) -> Unit = {},
    private val reportError: (String) -> Unit = {},
    private val onLocalBackupsChanged: () -> Unit = {}
) {
    private val _webDavTesting = MutableStateFlow(false)
    val webDavTesting: StateFlow<Boolean> = _webDavTesting.asStateFlow()

    private val _webDavSyncing = MutableStateFlow(false)
    val webDavSyncing: StateFlow<Boolean> = _webDavSyncing.asStateFlow()

    private val _webDavUploadProgress = MutableStateFlow<Pair<Long, Long>?>(null)
    val webDavUploadProgress: StateFlow<Pair<Long, Long>?> = _webDavUploadProgress.asStateFlow()

    private val _webDavStatus = MutableStateFlow(WebDavBackupSyncer.readStatus(app))
    val webDavStatus: StateFlow<WebDavSyncStatus> = _webDavStatus.asStateFlow()

    private val _webDavRemoteFiles = MutableStateFlow<List<RemoteBackupEntry>>(emptyList())
    val webDavRemoteFiles: StateFlow<List<RemoteBackupEntry>> = _webDavRemoteFiles.asStateFlow()

    private val _webDavListing = MutableStateFlow(false)
    val webDavListing: StateFlow<Boolean> = _webDavListing.asStateFlow()

    private val _webDavHasPassword = MutableStateFlow(WebDavBackupSyncer.hasPassword(app))
    val webDavHasPassword: StateFlow<Boolean> = _webDavHasPassword.asStateFlow()

    fun setAutoBackupInterval(min: Int) {
        updateConfig {
            it.copy(autoBackupIntervalMin = if (min <= 0) 0 else min.coerceIn(5, 10080))
        }
    }

    fun setAutoBackupType(type: AutoBackupType) {
        updateConfig { it.copy(autoBackupType = type) }
    }

    fun setMaxSnapshots(max: Int) {
        updateConfig { it.copy(maxSnapshots = max.coerceIn(1, 100)) }
    }

    fun setStopAutoBackup(enabled: Boolean) {
        updateConfig { it.copy(stopAutoBackup = enabled) }
    }

    fun setBackupScopeItems(items: Set<BackupScopeItem>) {
        updateConfig { it.copy(backupScopeItems = items) }
    }

    fun setBackupSendSaveBeforeManual(enabled: Boolean) {
        updateConfig { it.copy(backupSendSaveBeforeManual = enabled) }
    }

    fun refreshWebDavStatus() {
        _webDavStatus.value = WebDavBackupSyncer.readStatus(app)
        _webDavHasPassword.value = WebDavBackupSyncer.hasPassword(app)
    }

    fun saveWebDavConfig(
        enabled: Boolean,
        url: String,
        username: String,
        newPassword: String?,
        remotePath: String,
        keepCount: Int,
        scheduleMode: WebDavSyncScheduleMode,
        syncIntervalMinutes: Int,
        dailyHour: Int,
        dailyMinute: Int,
        wifiOnly: Boolean
    ) {
        val cleanUrl = url.trim()
        val cleanUser = username.trim()
        val cleanPath = remotePath.trim().ifEmpty { "/MinexaBackups" }
        val safeKeep = keepCount.coerceIn(1, 50)
        val safeIntervalMinutes = syncIntervalMinutes.coerceIn(5, 10_080)
        val safeIntervalHours = ((safeIntervalMinutes + 59) / 60).coerceIn(1, 168)
        val safeDailyHour = dailyHour.coerceIn(0, 23)
        val safeDailyMinute = dailyMinute.coerceIn(0, 59)

        if (enabled && cleanUrl.isEmpty()) {
            reportError("开启 WebDAV 定时备份前请先填写服务器地址")
            return
        }

        if (newPassword != null) {
            runCatching {
                WebDavBackupSyncer.savePassword(app, newPassword)
                _webDavHasPassword.value = WebDavBackupSyncer.hasPassword(app)
            }.onFailure { e ->
                reportError("保存 WebDAV 密码失败：${e.message}")
                return
            }
        }
        val updatedSnapshot = config.value.copy(
            webDavEnabled = enabled,
            webDavUrl = cleanUrl,
            webDavUsername = cleanUser,
            webDavRemotePath = cleanPath,
            webDavKeepCount = safeKeep,
            webDavSyncIntervalHours = safeIntervalHours,
            webDavScheduleMode = scheduleMode,
            webDavSyncIntervalMinutes = safeIntervalMinutes,
            webDavDailyHour = safeDailyHour,
            webDavDailyMinute = safeDailyMinute,
            webDavWifiOnly = wifiOnly
        )
        updateConfig {
            it.copy(
                webDavEnabled = enabled,
                webDavUrl = cleanUrl,
                webDavUsername = cleanUser,
                webDavRemotePath = cleanPath,
                webDavKeepCount = safeKeep,
                webDavSyncIntervalHours = safeIntervalHours,
                webDavScheduleMode = scheduleMode,
                webDavSyncIntervalMinutes = safeIntervalMinutes,
                webDavDailyHour = safeDailyHour,
                webDavDailyMinute = safeDailyMinute,
                webDavWifiOnly = wifiOnly
            )
        }
        WebDavBackupWorker.syncSchedule(app, updatedSnapshot)
        val summary = WebDavBackupSyncer.formatScheduleSummary(updatedSnapshot)
        reportMessage(if (enabled) "WebDAV 配置已保存（$summary）" else "已关闭 WebDAV 定时备份")
    }

    fun testWebDavConnection(
        url: String,
        username: String,
        passwordInput: String,
        remotePath: String
    ) {
        if (_webDavTesting.value) return
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty()) {
            reportError("请先填写 WebDAV 地址")
            return
        }
        scope.launch {
            _webDavTesting.value = true
            try {
                val effectivePwd = passwordInput.ifEmpty { WebDavBackupSyncer.getPassword(app) }
                val target = ExternalBackupStore.webDavTarget(
                    config.value.copy(
                        webDavUrl = cleanUrl,
                        webDavUsername = username.trim(),
                        webDavRemotePath = remotePath.trim().ifEmpty { "/MinexaBackups" }
                    ),
                    effectivePwd
                ) ?: throw IllegalArgumentException("无效的 WebDAV 地址")
                val res = target.testConnection()
                res.fold(
                    onSuccess = { reportMessage("WebDAV 连接测试成功") },
                    onFailure = { e -> reportError(e.message ?: "连接测试失败") }
                )
            } catch (e: Exception) {
                reportError("连接测试失败：${e.message}")
            } finally {
                _webDavTesting.value = false
            }
        }
    }

    fun syncLatestBackupToWebDavNow() {
        if (_webDavSyncing.value) return
        scope.launch {
            _webDavSyncing.value = true
            _webDavUploadProgress.value = 0L to 0L
            try {
                val outcome = WebDavBackupSyncer.syncLatestBackup(
                    context = app,
                    config = config.value,
                    backupManager = backupManager,
                    force = true,
                    notifyOnFailure = true,
                    logSink = logSink
                ) { sent, total ->
                    _webDavUploadProgress.value = sent to total
                }
                _webDavStatus.value = WebDavBackupSyncer.readStatus(app)
                if (outcome.ok) {
                    val pruneMsg = if (outcome.prunedCount > 0) "（已清理 ${outcome.prunedCount} 份旧备份）" else ""
                    reportMessage("已上传 ${outcome.uploadedFileName.orEmpty()} 到 WebDAV$pruneMsg")
                } else {
                    reportError("WebDAV 上传失败：${outcome.error}")
                }
            } catch (e: Exception) {
                reportError("WebDAV 上传失败：${e.message}")
            } finally {
                _webDavSyncing.value = false
                _webDavUploadProgress.value = null
            }
        }
    }

    fun loadWebDavRemoteBackups() {
        if (_webDavListing.value) return
        scope.launch {
            _webDavListing.value = true
            try {
                val target = ExternalBackupStore.webDavTarget(config.value, WebDavBackupSyncer.getPassword(app))
                    ?: throw IllegalStateException("请先保存 WebDAV 地址")
                val primaryId = activeDirName()?.takeIf { it.isNotBlank() } ?: "default"
                val primaryFiles = target.listFiles(primaryId).map { it.copy(instanceId = primaryId) }
                val files = if (primaryFiles.isNotEmpty() || primaryId == "default") {
                    primaryFiles
                } else {
                    target.listFiles("default").map { it.copy(instanceId = "default") }
                }
                _webDavRemoteFiles.value = files
            } catch (e: Exception) {
                reportError("获取远端备份列表失败：${e.message}")
            } finally {
                _webDavListing.value = false
            }
        }
    }

    fun downloadWebDavBackupToLocal(fileName: String, instanceIdOverride: String = "") {
        if (_webDavSyncing.value) return
        scope.launch {
            _webDavSyncing.value = true
            _webDavUploadProgress.value = 0L to 0L
            try {
                if (!ExternalBackupStore.ensure()) {
                    throw IllegalStateException("无法写入外部备份目录，请检查存储权限")
                }
                val target = ExternalBackupStore.webDavTarget(config.value, WebDavBackupSyncer.getPassword(app))
                    ?: throw IllegalStateException("请先配置 WebDAV 地址")
                val instanceId = instanceIdOverride.takeIf { it.isNotBlank() }
                    ?: activeDirName()?.takeIf { it.isNotBlank() }
                    ?: "default"
                val safeName = File(fileName).name
                val dest = File(ExternalBackupStore.rootDir, safeName)
                val staged = File(ExternalBackupStore.rootDir, ".${safeName}.pull.tmp")
                if (staged.exists()) staged.delete()
                try {
                    target.download(instanceId, safeName, staged) { got, total ->
                        _webDavUploadProgress.value = got to total
                    }
                    withContext(Dispatchers.IO) {
                        if (!backupManager.validateZipFile(staged)) {
                            staged.delete()
                            throw IllegalStateException("下载的 zip 校验失败，已保留原本地文件")
                        }
                        if (dest.exists()) dest.delete()
                        if (!staged.renameTo(dest)) {
                            staged.copyTo(dest, overwrite = true)
                            staged.delete()
                        }
                    }
                } catch (e: Exception) {
                    staged.delete()
                    throw e
                }
                onLocalBackupsChanged()
                reportMessage("已拉回本地备份列表：$safeName，可直接还原")
            } catch (e: Exception) {
                reportError("拉回远端备份失败：${e.message}")
            } finally {
                _webDavSyncing.value = false
                _webDavUploadProgress.value = null
            }
        }
    }
}
