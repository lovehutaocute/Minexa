package com.mineserve.mobile.server

import com.mineserve.mobile.data.BdsVersionEntry
import com.mineserve.mobile.data.DownloadSourceHealth
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.ServerRepository
import com.mineserve.mobile.runtime.TermuxRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * MC 服务端控制器外观（Facade）：对外保留原有方法签名，内部委托给
 * [CoreDownloadCoordinator]、[LaunchPlanResolver]、[ServerLifecycleOrchestrator] 与 [ServerDirNaming]。
 */
class McServerController(
    private val termux: TermuxRuntime,
    private val repo: ServerRepository
) {
    data class StartupFailure(val code: Int, val reportPath: String?, val detail: String)

    data class CoreProvisionResult(
        val installed: Boolean,
        val detection: ServerCoreDetector.Detection? = null,
        val warning: String? = null
    )

    private val versionCatalog = CoreVersionCatalog(repo.context) { termux.emitLog(it) }
    private val downloads = CoreDownloadCoordinator(termux, repo, versionCatalog)
    private val launchPlan = LaunchPlanResolver(termux, repo, downloads)
    private val lifecycle = ServerLifecycleOrchestrator(termux, repo, launchPlan)

    val startupFailures = lifecycle.startupFailures

    init {
        // 源健康度需要落盘才有意义（进程重启后不该又回到「坏源优先」）。
        DownloadSourceHealth.attach(
            File(repo.context.filesDir, "download-source-health.tsv")
        )
    }

    /** 最近一次非零退出的失败信息：App 重启/ViewModel 重建后仍可补弹，maxAgeMs 内有效。 */
    fun recentStartupFailure(maxAgeMs: Long = 5 * 60_000L): StartupFailure? =
        lifecycle.recentStartupFailure(maxAgeMs)

    /** 一键安装依赖。 */
    suspend fun installDependencies(onSpeed: ((Long) -> Unit)? = null) =
        lifecycle.installDependencies(onSpeed)

    /** 下载服务端核心到指定自定义名称的独立目录。 */
    suspend fun downloadCore(config: McConfig, customName: String) = withContext(Dispatchers.IO) {
        downloadCore(config, customName) { _, _, _ -> }
    }

    /** 下载服务端核心（带进度回调版本）。 */
    suspend fun downloadCore(config: McConfig, customName: String, onProgress: (Long, Long, Long) -> Unit) =
        downloadCore(config, customName, onProgress, onPhase = {})

    /** 下载服务端核心（带进度与阶段文本回调版本）。 */
    suspend fun downloadCore(
        config: McConfig,
        customName: String,
        onProgress: (Long, Long, Long) -> Unit,
        onPhase: (String) -> Unit
    ) = downloads.downloadCore(config, customName, onProgress, onPhase)

    /** 服务器目录里实际记录的 BDS 版本（`bds-version.txt`），用户自查的包可能为 null */
    fun bdsInstalledVersion(dirName: String): String? =
        downloads.bdsInstalledVersion(dirName)

    /** 把指定服务器的 BDS 核心换成 [target]（升级、降级、同版本重装都走这条）。 */
    suspend fun updateBdsCore(
        dirName: String,
        currentVersion: String?,
        target: BdsVersionEntry,
        onEvent: (BdsUpdater.Event) -> Unit = {}
    ): BdsUpdater.Result = downloads.updateBdsCore(dirName, currentVersion, target, onEvent)

    suspend fun uniqueDirNameIn(base: String): String =
        downloads.uniqueDirNameIn(base)

    fun duplicateNameOf(customName: String, config: McConfig): String? =
        downloads.duplicateNameOf(customName, config)

    suspend fun fetchVersions(core: ServerCore): List<String> =
        downloads.fetchVersions(core)

    suspend fun fetchBdsVersionOptions(): List<CoreVersionOption> =
        downloads.fetchBdsVersionOptions()

    suspend fun fetchVersionOptions(core: ServerCore): List<CoreVersionOption> =
        downloads.fetchVersionOptions(core)

    /** 下载服务端核心到指定路径。 */
    suspend fun downloadCoreTo(jarPath: String, config: McConfig, dirName: String = "default") = withContext(Dispatchers.IO) {
        downloadCoreTo(jarPath, config, dirName) { _, _, _ -> }
    }

    /** 下载服务端核心到指定路径（带进度回调版本）。 */
    suspend fun downloadCoreTo(
        jarPath: String,
        config: McConfig,
        dirName: String = "default",
        onProgress: (Long, Long, Long) -> Unit
    ) = downloads.downloadCoreTo(jarPath, config, dirName, onProgress)

    /** 为导入后缺少启动文件的服务器目录自动补全核心并生成启动产物。 */
    internal suspend fun provisionCoreIntoImportedDir(
        serverDir: File,
        core: ServerCore,
        mcVersion: String?,
        loaderVersion: String? = null,
        existingInstallerJar: File? = null,
        onProgress: (downloaded: Long, total: Long, detail: String) -> Unit = { _, _, _ -> },
        onLog: (String) -> Unit = {}
    ): CoreProvisionResult = downloads.provisionCoreIntoImportedDir(
        serverDir = serverDir,
        core = core,
        mcVersion = mcVersion,
        loaderVersion = loaderVersion,
        existingInstallerJar = existingInstallerJar,
        onProgress = onProgress,
        onLog = onLog
    )

    /** 启动 MC 服务。 */
    suspend fun start(config: McConfig, userInitiated: Boolean = true) =
        lifecycle.start(config, userInitiated)

    /** 停止 MC 服务。 */
    suspend fun stop() = lifecycle.stop()

    /** 优雅停止（用户点「停止」按钮走这条）。 */
    suspend fun stopGracefully(): Boolean = lifecycle.stopGracefully()

    /** 强制停止：立即结束进程，不等待落盘。 */
    suspend fun forceStop() = lifecycle.forceStop()

    fun sendCommand(line: String) = lifecycle.sendCommand(line)

    companion object {
        fun uniqueDirName(base: String, taken: Set<String>, serversDir: File): String =
            ServerDirNaming.uniqueDirName(base, taken, serversDir)

        fun autoDirName(core: ServerCore, dateMs: Long = System.currentTimeMillis()): String =
            ServerDirNaming.autoDirName(core, dateMs)

        fun autoDirNameByKind(kind: String, dateMs: Long = System.currentTimeMillis()): String =
            ServerDirNaming.autoDirNameByKind(kind, dateMs)

        fun coreSlug(core: ServerCore): String =
            ServerDirNaming.coreSlug(core)

        fun dirNameForDisplayName(
            displayName: String,
            core: ServerCore = ServerCore.Unknown,
            kind: String? = null
        ): String = ServerDirNaming.dirNameForDisplayName(displayName, core, kind)

        fun sanitizeDirName(name: String): String =
            ServerDirNaming.sanitizeDirName(name)
    }
}
