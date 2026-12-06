package com.mineserve.mobile.ui.vm

import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.ServerRepository
import com.mineserve.mobile.data.ServerState
import com.mineserve.mobile.data.StartupPhase
import com.mineserve.mobile.server.McServerController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class McViewModelStartupDelegate(
    private val scope: CoroutineScope,
    private val config: StateFlow<McConfig>,
    private val serverState: StateFlow<ServerState>,
    private val repo: ServerRepository,
    private val controller: McServerController,
    private val playerHistory: PlayerHistoryDelegate,
    private val installedCores: InstalledCoresDelegate,
    private val serverProperties: ServerPropertiesDelegate,
    private val serverResources: ServerResourcesDelegate,
    private val playerPresence: PlayerPresenceDelegate,
    private val consoleLog: ConsoleLogDelegate,
    private val terminalSessions: TerminalSessionsDelegate,
    private val parseConsoleLine: (String) -> Unit,
    private val showStartupFailureReport: (McServerController.StartupFailure) -> Unit,
    private val setLastRunLog: (String) -> Unit
) {
    fun start() {
        playerHistory.loadPlayerHistory()
        installedCores.scanUnregisteredServers()
        scope.launch {
            config.map { it.activeCoreName }.distinctUntilChanged().collect { playerHistory.loadPlayerHistory() }
        }
        // Keep the runtime projection in one place for callers that do not have McConfig.
        scope.launch {
            config
                .map { it.selectedJavaVendor to it.prootDistro }
                .distinctUntilChanged()
                .collect { (vendor, distro) ->
                    repo.termuxRuntime.selectedProotVendor = vendor
                    repo.termuxRuntime.selectedProotDistro = distro
                }
        }
        // 监听激活核心变化（含冷启动 DataStore 首次加载、切换核心、导入/扫描登记）：
        // 不能只在 init 里单次调用 refreshServerPropertiesNow()，冷启动时 DataStore 尚未吐出配置，
        // activeDirName() 为 null 会直接跳过，导致概览页「安全与准入」卡片不显示且端口停在默认值。
        scope.launch {
            config
                .map { cfg ->
                    cfg.installedCores
                        .firstOrNull { it.name == cfg.activeCoreName }
                        ?.let { Triple(it.name, it.dirName, it.core) }
                }
                .distinctUntilChanged()
                .collect { active ->
                    if (active != null) {
                        serverProperties.refreshServerPropertiesNow()
                    } else {
                        serverProperties.clearServerProperties()
                    }
                }
        }
        scope.launch {
            var wasRunning = false
            var lastPhase = StartupPhase.Idle
            serverState.collect { state ->
                // 首次启动时 server.properties 是在服务端启动过程中才生成的，启动前读取为空；
                // 在服务端就绪或退出时重读一次，让概览页「安全与准入」卡片和端口及时生效。
                if ((state.startupPhase == StartupPhase.Ready && lastPhase != StartupPhase.Ready) ||
                    (wasRunning && !state.isRunning)
                ) {
                    launch { serverProperties.refreshServerPropertiesNow() }
                }
                if (wasRunning && !state.isRunning) {
                    // Clear the list and count together, then load the completed run log.
                    playerPresence.clearOnlinePlayerNames()
                    repo.updateServerState { if (it.isRunning) it else it.copy(onlinePlayers = 0) }
                    playerHistory.interruptPlayerSessions()
                    setLastRunLog(withContext(Dispatchers.IO) {
                        delay(150)
                        repo.termuxRuntime.readLastMcRunLog()
                    })
                }
                wasRunning = state.isRunning
                lastPhase = state.startupPhase
            }
        }
        serverResources.startServerResourceCollection()
        // Recover a recent failure before subscribing, covering events emitted before this ViewModel existed.
        controller.recentStartupFailure()?.let(showStartupFailureReport)
        scope.launch(Dispatchers.Default) {
            controller.startupFailures.collect { showStartupFailureReport(it) }
        }
        // Keep per-line parsing and log processing off the main thread.
        scope.launch(Dispatchers.Default) {
            repo.termuxRuntime.consoleFlow.collect { line ->
                consoleLog.appendLine(line)
                parseConsoleLine(line)
            }
        }
        consoleLog.startOutputFlush()
        terminalSessions.startLegacyOutputFlush()
        terminalSessions.startOutputFlush()
    }
}
