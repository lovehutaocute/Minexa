package com.mineserve.mobile.ui.vm

import android.content.Context
import com.mineserve.mobile.R
import com.mineserve.mobile.server.PluginManager
import com.mineserve.mobile.ui.McViewModel.PluginDownloadProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class PluginDownloadsDelegate(
    private val app: Context,
    private val scope: CoroutineScope,
    private val pluginManager: PluginManager,
    private val activeDirName: () -> String?,
    private val currentModrinthLoader: () -> String,
    private val refreshMods: () -> Unit,
    private val refreshInstalledPlugins: () -> Unit,
    private val reportMessage: (String) -> Unit,
    private val reportError: (String) -> Unit
) {
    /** 当前正在下载的插件 id → 进度 */
    private val _pluginDownloadProgress = MutableStateFlow<Map<String, PluginDownloadProgress>>(emptyMap())
    val pluginDownloadProgress: StateFlow<Map<String, PluginDownloadProgress>> = _pluginDownloadProgress.asStateFlow()

    /** 手机优化包安装状态（非空表示正在安装） */
    private val _optPackProgress = MutableStateFlow<PluginManager.OptPackInstallProgress?>(null)
    val optPackProgress: StateFlow<PluginManager.OptPackInstallProgress?> = _optPackProgress.asStateFlow()

    /** 最近一次手机优化包安装明细 */
    private val _optPackLastResult = MutableStateFlow<List<PluginManager.OptPackItemResult>?>(null)
    val optPackLastResult: StateFlow<List<PluginManager.OptPackItemResult>?> = _optPackLastResult.asStateFlow()

    /** 是否因安装优化包或更新模组需要重启服务端生效 */
    private val _modsNeedRestart = MutableStateFlow(false)
    val modsNeedRestart: StateFlow<Boolean> = _modsNeedRestart.asStateFlow()

    fun markModsNeedRestart() {
        _modsNeedRestart.value = true
    }

    fun dismissModsRestartHint() {
        _modsNeedRestart.value = false
    }

    /** 一键安装 Fabric 手机优化包（支持自定义勾选子集及失败项重试） */
    fun installMobileOptPack(
        mcVersion: String,
        selectedSlugs: List<String> = PluginManager.MOBILE_OPT_PACK_MODS.map { it.slug }
    ) {
        if (_optPackProgress.value != null) return
        val dirName = activeDirName() ?: run {
            reportError(str(R.string.s212))
            return
        }
        val cleanMc = mcVersion.trim()
        if (cleanMc.isEmpty()) {
            reportError("请先确认当前服务端 MC 版本")
            return
        }
        val targets = selectedSlugs.ifEmpty { PluginManager.MOBILE_OPT_PACK_MODS.map { it.slug } }
        scope.launch {
            _optPackProgress.value = PluginManager.OptPackInstallProgress(1, targets.size, targets.first())
            try {
                val results = pluginManager.installMobileOptPack(
                    dirName = dirName,
                    mcVersion = cleanMc,
                    loader = "fabric",
                    selectedSlugs = targets
                ) { idx, total, spec, d, t, s ->
                    _optPackProgress.value = PluginManager.OptPackInstallProgress(idx, total, spec.displayName)
                    _pluginDownloadProgress.update {
                        it + (OPT_PACK_DOWNLOAD_ID to PluginDownloadProgress(
                            pluginId = "${spec.displayName} ($idx/$total)",
                            downloadedBytes = d,
                            totalBytes = t,
                            speedBytesPerSec = s
                        ))
                    }
                }
                _pluginDownloadProgress.update { it - OPT_PACK_DOWNLOAD_ID }
                _optPackLastResult.value = results
                val installedCount = results.count { it.status == PluginManager.OptPackItemStatus.Installed }
                val skippedCount = results.count { it.status == PluginManager.OptPackItemStatus.SkippedExisting }
                val unsupportedCount = results.count { it.status == PluginManager.OptPackItemStatus.Unsupported }
                val failedCount = results.count { it.status == PluginManager.OptPackItemStatus.Failed }
                if (installedCount > 0) {
                    _modsNeedRestart.value = true
                    refreshMods()
                }
                val summary = buildString {
                    append("手机优化包完成：新装 $installedCount 项")
                    if (skippedCount > 0) append("，已装跳过 $skippedCount 项")
                    if (unsupportedCount > 0) append("，当前版本暂无 $unsupportedCount 项")
                    if (failedCount > 0) append("，失败 $failedCount 项")
                    if (installedCount > 0) append("（重启服务端后生效）")
                }
                if (failedCount > 0 && installedCount == 0) {
                    reportError(summary)
                } else {
                    reportMessage(summary)
                }
            } catch (e: Exception) {
                _pluginDownloadProgress.update { it - OPT_PACK_DOWNLOAD_ID }
                reportError("手机优化包安装失败：${e.message}")
            } finally {
                _optPackProgress.value = null
            }
        }
    }

    fun retryFailedOptPackItems(mcVersion: String) {
        val failedSlugs = _optPackLastResult.value
            ?.filter { it.status == PluginManager.OptPackItemStatus.Failed }
            ?.map { it.spec.slug }
            .orEmpty()
        if (failedSlugs.isEmpty()) return
        installMobileOptPack(mcVersion, failedSlugs)
    }

    fun clearOptPackResult() {
        _optPackLastResult.value = null
    }

    private val OPT_PACK_DOWNLOAD_ID = "__mobile_opt_pack__"

    /** 是否有任意插件正在下载 */
    val isPluginDownloading: StateFlow<Boolean> = _pluginDownloadProgress
        .map { it.isNotEmpty() }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), false)

    fun installModrinthMod(hit: PluginManager.ModrinthHit, mcVersion: String) {
        val dirName = activeDirName() ?: run {
            reportError(str(R.string.s212))
            return
        }
        val loader = currentModrinthLoader()
        scope.launch {
            try {
                val resolved = withContext(Dispatchers.IO) {
                    pluginManager.resolveModrinthVersion(hit.slug, mcVersion, loader, strictMcVersion = false)
                } ?: throw RuntimeException(str(R.string.err_mod_incompatible))
                val fileName = "${hit.slug}.jar"
                withContext(Dispatchers.IO) {
                    // 下载开始前先放占位进度，保证进度弹窗一定显示（下载瞬间完成也不会漏）
                    _pluginDownloadProgress.update { it + (hit.slug to PluginDownloadProgress(
                        pluginId = hit.slug, downloadedBytes = 0, totalBytes = 0, speedBytesPerSec = 0
                    )) }
                    pluginManager.installModFromUrl(
                        url = resolved.downloadUrl,
                        targetFileName = fileName,
                        dirName = dirName,
                        expectedSha1 = resolved.sha1
                    ) { d, t, s ->
                        _pluginDownloadProgress.update { it + (hit.slug to PluginDownloadProgress(
                            pluginId = hit.slug, downloadedBytes = d, totalBytes = t, speedBytesPerSec = s
                        )) }
                    }
                }
                _pluginDownloadProgress.update { it - hit.slug }
                reportMessage(str(R.string.s225, hit.title))
                refreshMods()
            } catch (e: Exception) {
                _pluginDownloadProgress.update { it - hit.slug }
                reportError(str(R.string.s226, hit.title, e.message))
            }
        }
    }

    fun installModrinthPlugin(hit: PluginManager.ModrinthHit, mcVersion: String) {
        val dirName = activeDirName() ?: run {
            reportError(str(R.string.s212))
            return
        }
        val loader = "bukkit"
        scope.launch {
            try {
                val resolved = withContext(Dispatchers.IO) {
                    pluginManager.resolveModrinthVersion(hit.slug, mcVersion, loader, strictMcVersion = false)
                } ?: throw RuntimeException(str(R.string.err_plugin_incompatible))
                val fileName = "${hit.slug}.jar"
                withContext(Dispatchers.IO) {
                    // 下载开始前先放占位进度，保证进度弹窗一定显示
                    _pluginDownloadProgress.update { it + (hit.slug to PluginDownloadProgress(
                        pluginId = hit.slug, downloadedBytes = 0, totalBytes = 0, speedBytesPerSec = 0
                    )) }
                    pluginManager.installFromUrl(
                        url = resolved.downloadUrl,
                        targetFileName = fileName,
                        dirName = dirName,
                        expectedSha1 = resolved.sha1
                    ) { d, t, s ->
                        _pluginDownloadProgress.update { it + (hit.slug to PluginDownloadProgress(
                            pluginId = hit.slug, downloadedBytes = d, totalBytes = t, speedBytesPerSec = s
                        )) }
                    }
                }
                _pluginDownloadProgress.update { it - hit.slug }
                reportMessage(str(R.string.s229, hit.title))
                refreshInstalledPlugins()
            } catch (e: Exception) {
                _pluginDownloadProgress.update { it - hit.slug }
                reportError(str(R.string.s230, hit.title, e.message))
            }
        }
    }

    fun installCuratedPlugin(curated: PluginManager.CuratedPlugin) {
        val dirName = activeDirName() ?: run {
            reportError(str(R.string.s212))
            return
        }
        if (_pluginDownloadProgress.value.containsKey(curated.id)) {
            reportError(str(R.string.s227, curated.name))
            return
        }
        scope.launch {
            try {
                // asset 文件名带版本号的精选资源（如 ViaVersion），先经 GitHub API 解析最新直链；
                // 解析失败直接报错，不静默回退到 HTML 页面
                val resolvedUrl = if (curated.githubAssetPattern != null) {
                    withContext(Dispatchers.IO) {
                        pluginManager.resolveLatestAsset(curated.repo, curated.githubAssetPattern)
                    } ?: throw RuntimeException(str(R.string.err_parse_curated_url, curated.name))
                } else {
                    curated.downloadUrl
                }
                // 下载开始前先放占位进度，保证进度弹窗一定显示（下载瞬间完成也不会漏）
                _pluginDownloadProgress.update { it + (curated.id to PluginDownloadProgress(
                    pluginId = curated.id, downloadedBytes = 0, totalBytes = 0, speedBytesPerSec = 0
                )) }
                pluginManager.installFromUrl(
                    resolvedUrl,
                    curated.targetFileName,
                    dirName
                ) { downloaded, total, speed ->
                    _pluginDownloadProgress.update { it + (curated.id to PluginDownloadProgress(
                        pluginId = curated.id,
                        downloadedBytes = downloaded,
                        totalBytes = total,
                        speedBytesPerSec = speed
                    )) }
                }
                reportMessage(str(R.string.s229, curated.name))
                _pluginDownloadProgress.update { it - curated.id }
                refreshInstalledPlugins()
            } catch (e: Exception) {
                _pluginDownloadProgress.update { it - curated.id }
                reportError(str(R.string.s230, curated.name, e.message))
            }
        }
    }

    private val URL_DOWNLOAD_ID = "__custom_url__"

    /** 从自定义 URL 下载插件 */
    fun installPluginFromUrl(url: String, customFileName: String) {
        val dirName = activeDirName() ?: run {
            reportError(str(R.string.s212))
            return
        }
        if (url.isBlank() || customFileName.isBlank()) {
            reportError(str(R.string.s244))
            return
        }
        if (_pluginDownloadProgress.value.containsKey(URL_DOWNLOAD_ID)) {
            reportError(str(R.string.s245))
            return
        }
        scope.launch {
            try {
                // 下载开始前先放占位进度，保证进度弹窗一定显示（下载瞬间完成也不会漏）
                _pluginDownloadProgress.update { it + (URL_DOWNLOAD_ID to PluginDownloadProgress(
                    pluginId = URL_DOWNLOAD_ID, downloadedBytes = 0, totalBytes = 0, speedBytesPerSec = 0
                )) }
                pluginManager.installFromUrl(url, customFileName, dirName) { downloaded, total, speed ->
                    _pluginDownloadProgress.update { it + (URL_DOWNLOAD_ID to PluginDownloadProgress(
                        pluginId = URL_DOWNLOAD_ID,
                        downloadedBytes = downloaded,
                        totalBytes = total,
                        speedBytesPerSec = speed
                    )) }
                }
                reportMessage(str(R.string.s246, customFileName))
                _pluginDownloadProgress.update { it - URL_DOWNLOAD_ID }
                refreshInstalledPlugins()
            } catch (e: Exception) {
                _pluginDownloadProgress.update { it - URL_DOWNLOAD_ID }
                reportError(str(R.string.s247, e.message))
            }
        }
    }

    /** 判断自定义 URL 是否正在下载 */
    fun isCustomUrlDownloading(): Boolean = _pluginDownloadProgress.value.containsKey(URL_DOWNLOAD_ID)

    /** 获取自定义 URL 下载进度（无则 null） */
    fun customUrlDownloadProgress(): PluginDownloadProgress? =
        _pluginDownloadProgress.value[URL_DOWNLOAD_ID]

    private fun str(id: Int, vararg args: Any?): String =
        app.getString(id, *args)
}
