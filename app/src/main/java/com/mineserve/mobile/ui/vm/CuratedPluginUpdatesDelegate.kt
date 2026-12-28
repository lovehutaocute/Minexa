package com.mineserve.mobile.ui.vm

import android.content.Context
import com.mineserve.mobile.R
import com.mineserve.mobile.server.PluginManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal class CuratedPluginUpdatesDelegate(
    private val app: Context,
    private val scope: CoroutineScope,
    private val pluginManager: PluginManager,
    private val activeDirName: () -> String?,
    private val refreshMods: () -> Unit = {},
    private val refreshInstalledPlugins: () -> Unit = {},
    private val markNeedsRestart: () -> Unit = {},
    private val reportMessage: (String) -> Unit,
    private val reportError: (String) -> Unit
) {
    private val _curatedUpdates = MutableStateFlow<Map<String, PluginManager.CuratedUpdateInfo>>(emptyMap())
    val curatedUpdates: StateFlow<Map<String, PluginManager.CuratedUpdateInfo>> = _curatedUpdates.asStateFlow()

    private val _isCheckingUpdates = MutableStateFlow(false)
    val isCheckingUpdates: StateFlow<Boolean> = _isCheckingUpdates.asStateFlow()

    /** 通用 SHA-1 模组/插件更新检测结果（key = 当前文件名） */
    private val _addonUpdates = MutableStateFlow<Map<String, PluginManager.AddonUpdateItem>>(emptyMap())
    val addonUpdates: StateFlow<Map<String, PluginManager.AddonUpdateItem>> = _addonUpdates.asStateFlow()

    /** 正在更新中的文件名集合 */
    private val _updatingAddons = MutableStateFlow<Set<String>>(emptySet())
    val updatingAddons: StateFlow<Set<String>> = _updatingAddons.asStateFlow()

    /** 批量更新进度 (当前序号, 总数) */
    private val _batchUpdateProgress = MutableStateFlow<Pair<Int, Int>?>(null)
    val batchUpdateProgress: StateFlow<Pair<Int, Int>?> = _batchUpdateProgress.asStateFlow()

    /** 最近一次更新批次（支持一键回滚） */
    private val _lastUpdateBatch = MutableStateFlow<PluginManager.AddonBackupBatch?>(null)
    val lastUpdateBatch: StateFlow<PluginManager.AddonBackupBatch?> = _lastUpdateBatch.asStateFlow()

    fun checkCuratedUpdates() {
        if (_isCheckingUpdates.value) return
        val dirName = activeDirName() ?: run {
            reportError(str(R.string.s212))
            return
        }
        scope.launch {
            _isCheckingUpdates.value = true
            try {
                val installed = pluginManager.scan(dirName)
                val updates = pluginManager.checkCuratedUpdates(installed)
                _curatedUpdates.value = updates.associateBy { it.curated.id }
                val updateCount = updates.count { it.hasUpdate }
                reportMessage(
                    if (updateCount > 0) str(R.string.msg_updates_found, updateCount)
                    else str(R.string.msg_updates_all_latest)
                )
            } catch (e: Exception) {
                reportError(str(R.string.s243, e.message))
            } finally {
                _isCheckingUpdates.value = false
            }
        }
    }

    /**
     * 通过已装 .jar / .pmod 文件的 SHA-1 向 Modrinth 检查新版本。
     */
    fun checkAddonUpdates(
        kind: PluginManager.AddonTargetKind,
        mcVersion: String,
        loader: String,
        forceRefresh: Boolean = true
    ) {
        if (_isCheckingUpdates.value) return
        val dirName = activeDirName() ?: run {
            reportError(str(R.string.s212))
            return
        }
        scope.launch {
            _isCheckingUpdates.value = true
            try {
                val items = pluginManager.checkInstalledUpdates(
                    dirName = dirName,
                    kind = kind,
                    mcVersion = mcVersion,
                    loader = loader,
                    forceRefresh = forceRefresh
                )
                _addonUpdates.value = items.associateBy { it.fileName }
                val updatable = items.count { it.hasUpdate }
                val label = if (kind == PluginManager.AddonTargetKind.Mod) "模组" else "插件"
                when {
                    items.isEmpty() -> reportMessage("未在 Modrinth 匹配到已安装的${label}（可能是自制或非 Modrinth 来源）")
                    updatable > 0 -> reportMessage("发现 $updatable 个可更新${label}（共识别 ${items.size} 个）")
                    else -> reportMessage("已识别的 ${items.size} 个${label}均为最新兼容版本")
                }
            } catch (e: Exception) {
                reportError(str(R.string.s243, e.message))
            } finally {
                _isCheckingUpdates.value = false
            }
        }
    }

    /** 更新单个模组/插件（允许运行中执行，更新前自动备份旧文件） */
    fun updateSingleAddon(item: PluginManager.AddonUpdateItem) {
        if (!item.hasUpdate) return
        if (item.fileName in _updatingAddons.value || _batchUpdateProgress.value != null) return
        val dirName = activeDirName() ?: run {
            reportError(str(R.string.s212))
            return
        }
        scope.launch {
            val batchTag = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            _updatingAddons.update { it + item.fileName }
            try {
                val outcome = pluginManager.updateInstalledAddon(dirName, item, batchTag)
                if (outcome.ok) {
                    _addonUpdates.update { it - item.fileName }
                    _lastUpdateBatch.value = PluginManager.AddonBackupBatch(
                        dirName = dirName,
                        kind = item.kind,
                        batchTag = batchTag,
                        entries = listOf(
                            PluginManager.AddonBackupEntry(
                                oldFileName = outcome.oldFileName,
                                newFileName = outcome.newFileName,
                                backupFilePath = outcome.backupFilePath
                            )
                        )
                    )
                    markNeedsRestart()
                    refreshAfterUpdate(item.kind)
                    reportMessage("已更新 ${item.title} 至 ${item.latestVersionNumber}（旧版本已备份，重启生效）")
                } else {
                    reportError("更新 ${item.title} 失败：${outcome.error}")
                }
            } catch (e: Exception) {
                reportError("更新 ${item.title} 失败：${e.message}")
            } finally {
                _updatingAddons.update { it - item.fileName }
            }
        }
    }

    /** 批量更新全部或已选中的可更新模组/插件（共用同一备份批次，支持一键回滚） */
    fun updateAllAddons(
        kind: PluginManager.AddonTargetKind,
        selectedFileNames: Set<String>? = null
    ) {
        if (_batchUpdateProgress.value != null) return
        val dirName = activeDirName() ?: run {
            reportError(str(R.string.s212))
            return
        }
        val targets = _addonUpdates.value.values.filter { item ->
            item.kind == kind && item.hasUpdate &&
                (selectedFileNames == null || item.fileName in selectedFileNames)
        }
        if (targets.isEmpty()) {
            reportMessage("当前没有待更新的项目")
            return
        }
        scope.launch {
            val batchTag = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val backupEntries = mutableListOf<PluginManager.AddonBackupEntry>()
            var okCount = 0
            var failCount = 0
            try {
                targets.forEachIndexed { idx, item ->
                    _batchUpdateProgress.value = (idx + 1) to targets.size
                    _updatingAddons.update { it + item.fileName }
                    try {
                        val outcome = pluginManager.updateInstalledAddon(dirName, item, batchTag)
                        if (outcome.ok) {
                            okCount++
                            _addonUpdates.update { it - item.fileName }
                            backupEntries += PluginManager.AddonBackupEntry(
                                oldFileName = outcome.oldFileName,
                                newFileName = outcome.newFileName,
                                backupFilePath = outcome.backupFilePath
                            )
                        } else {
                            failCount++
                        }
                    } finally {
                        _updatingAddons.update { it - item.fileName }
                    }
                }
                if (backupEntries.isNotEmpty()) {
                    _lastUpdateBatch.value = PluginManager.AddonBackupBatch(
                        dirName = dirName,
                        kind = kind,
                        batchTag = batchTag,
                        entries = backupEntries
                    )
                    markNeedsRestart()
                    refreshAfterUpdate(kind)
                }
                val summary = if (failCount == 0) {
                    "已更新 $okCount 项（旧版本已备份至 .addon-backups/，重启生效）"
                } else {
                    "批量更新完成：成功 $okCount 项，失败 $failCount 项"
                }
                if (okCount == 0 && failCount > 0) reportError(summary) else reportMessage(summary)
            } finally {
                _batchUpdateProgress.value = null
            }
        }
    }

    /** 一键回滚最近一次更新批次 */
    fun rollbackLastAddonUpdate() {
        val batch = _lastUpdateBatch.value ?: return
        scope.launch {
            try {
                val restored = pluginManager.rollbackAddonUpdateBatch(batch)
                _lastUpdateBatch.value = null
                _addonUpdates.value = emptyMap()
                refreshAfterUpdate(batch.kind)
                if (restored > 0) {
                    markNeedsRestart()
                    reportMessage("已回滚 $restored 项至更新前版本（重启服务端生效）")
                } else {
                    reportError("未能回滚：备份文件可能已被清理")
                }
            } catch (e: Exception) {
                reportError("回滚失败：${e.message}")
            }
        }
    }

    fun clearAddonUpdates() {
        _addonUpdates.value = emptyMap()
    }

    private fun refreshAfterUpdate(kind: PluginManager.AddonTargetKind) {
        when (kind) {
            PluginManager.AddonTargetKind.Mod -> refreshMods()
            PluginManager.AddonTargetKind.Plugin -> refreshInstalledPlugins()
        }
    }

    fun forceRecheckUpdates() {
        pluginManager.invalidateUpdateCache()
        checkCuratedUpdates()
    }

    private fun str(id: Int, vararg args: Any?): String =
        app.getString(id, *args)
}
