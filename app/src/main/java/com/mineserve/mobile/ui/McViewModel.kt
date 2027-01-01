package com.mineserve.mobile.ui

// 性能修改理由：日志只在有新增内容时发布不可变快照，并降低资源采样频率以减少界面重组。
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.mineserve.mobile.R
import com.mineserve.mobile.McApplication
import android.net.Uri
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.AutomationTask
import com.mineserve.mobile.data.PhpVersion
import com.mineserve.mobile.data.ProotDistro
import com.mineserve.mobile.data.isProotGuestRuntime
import com.mineserve.mobile.data.RuntimeKind
import com.mineserve.mobile.data.JavaRuntime
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.BdsEnvStatus
import com.mineserve.mobile.data.BdsChannel
import com.mineserve.mobile.data.BdsCoreStatus
import com.mineserve.mobile.data.BdsUpdateProgress
import com.mineserve.mobile.data.BdsVersionEntry
import com.mineserve.mobile.data.BdsVersionListState
import com.mineserve.mobile.data.InstalledCore
import com.mineserve.mobile.data.ServerRepository
import com.mineserve.mobile.data.ServerState
import com.mineserve.mobile.data.LegacyPrivateStore
import com.mineserve.mobile.data.TunnelState
import com.mineserve.mobile.data.FrpProfile
import com.mineserve.mobile.data.DiagnosticCheck
import com.mineserve.mobile.data.DiagnosticReport
import com.mineserve.mobile.data.DiagnosticStatus
import com.mineserve.mobile.data.ServerResourceStats
import com.mineserve.mobile.data.AppRelease
import com.mineserve.mobile.server.BackupManager
import com.mineserve.mobile.server.CrashReportManager
import com.mineserve.mobile.server.CrashReportAnalyzer
import com.mineserve.mobile.server.CrashInsight
import com.mineserve.mobile.server.CrashLogView
import com.mineserve.mobile.server.McServerController
import com.mineserve.mobile.server.PlayerManager
import com.mineserve.mobile.server.PlayerNames
import com.mineserve.mobile.server.BdsEnvironmentManager
import com.mineserve.mobile.server.BdsPacks
import com.mineserve.mobile.server.BdsWorldGen
import com.mineserve.mobile.server.JavaResourcePack
import com.mineserve.mobile.server.JavaWorldGen
import com.mineserve.mobile.server.JavaWorlds
import com.mineserve.mobile.server.WorldGenLedger
import com.mineserve.mobile.server.PluginManager
import com.mineserve.mobile.server.ServerPropertiesManager
import com.mineserve.mobile.server.tunnel.StunDiagnostics
import com.mineserve.mobile.server.tunnel.frpc.FrpcEngineConfig
import com.mineserve.mobile.server.PowerNukkitXConfigManager
import com.mineserve.mobile.server.ServerImporter
import com.mineserve.mobile.server.TunnelManager
import com.mineserve.mobile.server.WorldManager
import com.mineserve.mobile.server.Worlds
import com.mineserve.mobile.ui.vm.AppUpdateDelegate
import com.mineserve.mobile.ui.vm.AptMirrorDelegate
import com.mineserve.mobile.ui.vm.AutomationTasksDelegate
import com.mineserve.mobile.ui.vm.BdsCoreUpdateDelegate
import com.mineserve.mobile.ui.vm.BdsEnvironmentDelegate
import com.mineserve.mobile.ui.vm.BdsNetworkProbeDelegate
import com.mineserve.mobile.ui.vm.BaseDependenciesDelegate
import com.mineserve.mobile.ui.vm.BackupSettingsDelegate
import com.mineserve.mobile.ui.vm.BootstrapDelegate
import com.mineserve.mobile.ui.vm.ConsoleLogDelegate
import com.mineserve.mobile.ui.vm.ConsoleEntryDelegate
import com.mineserve.mobile.ui.vm.CrashReportingDelegateGraph
import com.mineserve.mobile.ui.vm.ConsoleLineDelegate
import com.mineserve.mobile.ui.vm.CoreDownloadDelegate
import com.mineserve.mobile.ui.vm.CoreVersionsDelegate
import com.mineserve.mobile.ui.vm.CoreSelectionDelegate
import com.mineserve.mobile.ui.vm.DownloadMirrorDelegate
import com.mineserve.mobile.ui.vm.DownloadPrefsDelegate
import com.mineserve.mobile.ui.vm.EventNotifyDelegate
import com.mineserve.mobile.ui.vm.formatSize
import com.mineserve.mobile.ui.vm.formatSpeed
import com.mineserve.mobile.ui.vm.DiagnosticsDelegate
import com.mineserve.mobile.ui.vm.CuratedPluginUpdatesDelegate
import com.mineserve.mobile.ui.vm.EasyTierEngineDelegate
import com.mineserve.mobile.ui.vm.ExternalBackupsDelegate
import com.mineserve.mobile.ui.vm.FileBrowserDelegate
import com.mineserve.mobile.ui.vm.FrpcEngineDelegate
import com.mineserve.mobile.ui.vm.EnvReadinessInfo
import com.mineserve.mobile.ui.vm.GuidedSetupDelegate
import com.mineserve.mobile.ui.vm.GuidedSetupDraft
import com.mineserve.mobile.ui.vm.RamRecommendation
import com.mineserve.mobile.ui.vm.SetupExecutionState
import com.mineserve.mobile.ui.vm.InstalledCoresDelegate
import com.mineserve.mobile.ui.vm.LanAddressDelegate
import com.mineserve.mobile.ui.vm.KeepAliveDelegate
import com.mineserve.mobile.ui.vm.LegacyMigrationDelegate
import com.mineserve.mobile.ui.vm.ModrinthDiscoveryDelegate
import com.mineserve.mobile.ui.vm.ModsDelegate
import com.mineserve.mobile.ui.vm.McViewModelStartupDelegate
import com.mineserve.mobile.ui.vm.PlayerHistoryDelegate
import com.mineserve.mobile.ui.vm.PlayerListsDelegate
import com.mineserve.mobile.ui.vm.PlayerPresenceDelegate
import com.mineserve.mobile.ui.vm.PluginDownloadsDelegate
import com.mineserve.mobile.ui.vm.PluginManagementDelegate
import com.mineserve.mobile.ui.vm.ScheduleSettingsDelegate
import com.mineserve.mobile.ui.vm.RuntimeDelegateGraph
import com.mineserve.mobile.ui.vm.ServerIconDelegate
import com.mineserve.mobile.ui.vm.ServerExportDelegate
import com.mineserve.mobile.ui.vm.ServerCommandDelegate
import com.mineserve.mobile.ui.vm.ServerLifecycleDelegate
import com.mineserve.mobile.ui.vm.ServerImportDelegate
import com.mineserve.mobile.ui.vm.ServerPropertiesDelegate
import com.mineserve.mobile.ui.vm.ServerResourcesDelegate
import com.mineserve.mobile.ui.vm.SnapshotsDelegate
import com.mineserve.mobile.ui.vm.TerminalSessionsDelegate
import com.mineserve.mobile.ui.vm.TextEditorDelegate
import com.mineserve.mobile.ui.vm.TrustStoreRepairDelegate
import com.mineserve.mobile.ui.vm.TunnelControlsDelegate
import com.mineserve.mobile.ui.vm.WorldDelegateGraph
import com.mineserve.mobile.ui.vm.WorldMapDelegate
import com.mineserve.mobile.ui.vm.WorldMapUiState
import com.mineserve.mobile.server.worldmap.MapLayerMode
import com.mineserve.mobile.server.worldmap.MapWaypoint
import com.mineserve.mobile.server.worldmap.PlayerMarker
import com.mineserve.mobile.server.worldmap.WaypointKind
import com.mineserve.mobile.server.worldmap.WorldDimension
import com.mineserve.mobile.ui.vm.formatDiagnosticBytes
import com.mineserve.mobile.ui.vm.modrinthLoader
import com.mineserve.mobile.ui.vm.previewLayers as parsePreviewLayers
import com.mineserve.mobile.ui.terminal.TerminalSnapshot
import com.mineserve.mobile.runtime.TermuxEnvState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.collections.immutable.ImmutableList
import kotlinx.serialization.Serializable
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.InetSocketAddress
import java.net.Socket
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import android.content.Context
import android.os.SystemClock
import java.io.File

/**
 * 顶层共享 ViewModel：
 *  - 暴露 McConfig / ServerState / Plugins / ConsoleLog
 *  - 转发用户操作到 Controller / Manager
 *  - 所有操作捕获异常，通过 errorFlow 传递给 UI，不崩溃
 */
class McViewModel(
    private val app: McApplication,
    private val repo: ServerRepository,
    private val controller: McServerController,
    private val pluginManager: PluginManager,
    private val tunnelManager: TunnelManager,
    private val bdsEnvironment: BdsEnvironmentManager
) : ViewModel() {
    val config: StateFlow<McConfig> = repo.configFlow.stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), McConfig()
    )

    val serverState: StateFlow<ServerState> = repo.serverState

    // ── BDS 专属运行环境 ─────────────────────────────────────────
    //
    // 与 Java / Pojav 那套运行环境**没有任何交集**：它没有 JDK，不进
    // `installedJava` 列表，也不参与 `selectedJavaRuntime` 的选择。
    // 界面上单独一栏「BDS 专属」，正是为了不让用户把它误认成某个 Java 版本。

    private val bdsEnvironmentDelegate by lazy {
        BdsEnvironmentDelegate(
            app = app,
            environment = bdsEnvironment,
            isBootstrapped = { isBootstrapped.value },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    /** BDS 运行环境（容器 + box64）的状态；跨页共享，切页不丢进度 */
    val bdsEnvStatus: StateFlow<BdsEnvStatus> get() = bdsEnvironmentDelegate.status

    /** 重新读一遍磁盘（进环境页、授权变化、安装结束后调用） */
    fun refreshBdsEnvironment() = bdsEnvironmentDelegate.refresh()

    /**
     * 用户手动触发初始化。
     *
     * 刻意**不**在启动服务器时自动调用：首次要下几十兆、耗时几分钟，
     * 塞进启动路径只会让用户以为卡死。启动时若未就绪会直接报错并指到这里。
     */
    fun initializeBdsEnvironment() = bdsEnvironmentDelegate.initialize()

    fun cancelBdsEnvironment() = bdsEnvironmentDelegate.cancel()

    /** 只删 box64 与就绪标记，容器留给 Java 版继续用 */
    fun removeBdsBox64() = bdsEnvironmentDelegate.removeBox64()

    // ── 在线模式（正版验证）出网自检 ───────────────────────────────

    private val bdsNetworkProbeDelegate by lazy {
        BdsNetworkProbeDelegate(
            context = app,
            scope = viewModelScope,
            activeDirName = ::activeDirName,
            runProbe = repo.termuxRuntime::probeBdsNetwork,
            emitLog = repo.termuxRuntime::emitLog,
            reportError = { _errorFlow.tryEmit(it) },
            reportMessage = { _messageFlow.tryEmit(it) }
        )
    }

    val bdsProbeRunning: StateFlow<Boolean> get() = bdsNetworkProbeDelegate.bdsProbeRunning

    /**
     * 在容器里探一次 DNS / TCP / CA，把结论写进控制台。
     *
     * 用户开正版服时只会看到 BDS 那句 `Could not connect to Minecraft services`，
     * 完全分不清是 DNS 污染、TCP 被墙、还是容器缺证书。这里替他把三段拆开测，
     * 并给出下一步该改哪里。
     */
    fun probeBdsNetwork() = bdsNetworkProbeDelegate.probeBdsNetwork()

    // ── BDS 核心版本与在线更新 ───────────────────────────────────
    //
    // 与上面「BDS 专属运行环境」是两件独立的事：运行环境是容器 + box64
    // （决定**能不能跑**），这里是官方核心本体（决定**跑的是哪个版本**）。
    // 版本来自 Mojang 官方 links 接口，更新流程见 `BdsUpdater`。

    private val bdsCoreUpdateDelegate by lazy {
        BdsCoreUpdateDelegate(
            app = app,
            scope = viewModelScope,
            controller = controller,
            serverState = serverState,
            activeBdsCore = ::activeBdsCore,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    val bdsCoreStatus: StateFlow<BdsCoreStatus> get() = bdsCoreUpdateDelegate.bdsCoreStatus

    val bdsUpdateState: StateFlow<BdsUpdateProgress> get() = bdsCoreUpdateDelegate.bdsUpdateState

    /** 历史版本清单（「BDS 核心版本 → 历史版本」弹窗的数据源） */
    val bdsVersions: StateFlow<List<BdsVersionEntry>> get() = bdsCoreUpdateDelegate.bdsVersions

    val bdsVersionsState: StateFlow<BdsVersionListState> get() = bdsCoreUpdateDelegate.bdsVersionsState

    /** 当前激活核心的单一配置快照；多个读取点共用，避免重复且不一致地解析选择项。 */
    private fun activeInstalledCore(config: McConfig): InstalledCore? =
        config.installedCores.firstOrNull { it.name == config.activeCoreName }

    /** 当前选中的服务器若为官方 BDS，返回它的登记信息 */
    private fun activeBdsCore(): InstalledCore? =
        activeInstalledCore(config.value)?.takeIf { it.core == ServerCore.Bds }

    /**
     * 检测官方 BDS 版本（当前 / 稳定 / Preview）。
     *
     * @param force true 时绕过 10 分钟缓存（用户点「检查更新」）
     */
    fun checkBdsCoreUpdate(force: Boolean = false) = bdsCoreUpdateDelegate.checkBdsCoreUpdate(force)

    /**
     * 加载 BDS 历史版本清单（进「历史版本」弹窗时调）。
     *
     * 失败不清空已有列表：用户可能只是想刷新一下，弱网下拉空一张白名单
     * 比保留上一次结果 + 一行错误更糟。
     */
    fun loadBdsVersions(force: Boolean = false) = bdsCoreUpdateDelegate.loadBdsVersions(force)

    /**
     * 把当前 BDS 服务器更新到 [channel] 上的官方最新构建。
     *
     * 服务器在运行时先优雅停服（`stop` → 等待退出）；停不下来就放弃更新，
     * 绝不在运行中替换核心 —— 那样进程会继续用旧 inode，界面却显示已更新。
     */
    fun updateBdsCore(channel: BdsChannel) = bdsCoreUpdateDelegate.updateBdsCore(channel)

    /**
     * 把当前 BDS 服务器换成 [version]（任意历史版本，可升可降）。
     *
     * 版本清单里 1.21.62+ 的条目只有版本号，直链与 SHA-256 要按需取一次
     * metadata；这一步在弹窗里点「安装」后立刻发生，失败就只报错、不动磁盘。
     */
    fun installBdsVersion(version: String) = bdsCoreUpdateDelegate.installBdsVersion(version)

    /**
     * 重新下载上次失败的版本。
     *
     * 只对「校验失败 / 下载中断」有意义：这两种情况的服务器目录一个字节都没动，
     * 重来一次是安全的；如果失败原因是「服务器停不下来」或「备份失败」，
     * 重试同样会立刻失败，所以不额外拦截 —— 用户看到的还是同一条原因。
     */
    fun retryBdsInstall() = bdsCoreUpdateDelegate.retryBdsInstall()

    /** 关闭更新结果卡片（成功/失败提示） */
    fun dismissBdsUpdateState() = bdsCoreUpdateDelegate.dismissBdsUpdateState()

    private val bootstrapDelegate by lazy { BootstrapDelegate(app) }

    /** Termux 环境是否初始化完成 */
    val isBootstrapped: StateFlow<Boolean> get() = bootstrapDelegate.isBootstrapped

    /** Termux 环境初始化错误信息 */
    val bootstrapError: StateFlow<String?> get() = bootstrapDelegate.bootstrapError

    /** bootstrap 下载速度（bytes/s） */
    val bootstrapSpeed: StateFlow<Long> get() = bootstrapDelegate.bootstrapSpeed

    /** bootstrap 当前镜像源索引 */
    val currentMirrorIndex: StateFlow<Int> get() = bootstrapDelegate.currentMirrorIndex

    /** 镜像源名称列表 */
    val mirrorSources: List<String> get() = bootstrapDelegate.mirrorSources

    /** 请求切换到下一个镜像源 */
    fun switchBootstrapMirror() = bootstrapDelegate.switchBootstrapMirror()

    /** apt 安装下载速度（bytes/s） */
    val installSpeed: StateFlow<Long> get() = baseDependenciesDelegate.installSpeed

    /** 重试 Termux 环境初始化 */
    fun retryBootstrap() = bootstrapDelegate.retryBootstrap()

    /** 删除 Termux 运行环境（会自动重新初始化） */
    fun deleteBootstrap() = bootstrapDelegate.deleteBootstrap()

    /** 强制删除原生运行环境：彻底卸载，删除后不自动重新初始化（需手动安装） */
    fun forceDeleteBootstrap() = bootstrapDelegate.forceDeleteBootstrap()

    /** 独立的 Termux 终端运行环境状态（仅终端页使用，与原生运行环境 isBootstrapped 分离） */
    val termuxEnvState: StateFlow<TermuxEnvState> get() = bootstrapDelegate.termuxEnvState

    val termuxMirrorSources: List<String> get() = bootstrapDelegate.termuxMirrorSources

    fun refreshTermuxEnv() = bootstrapDelegate.refreshTermuxEnv()

    fun installTermuxEnv() = bootstrapDelegate.installTermuxEnv()

    fun reinstallTermuxEnv() {
        terminalSessionsDelegate.closeSessionsFor(TerminalContainer.Termux)
        bootstrapDelegate.reinstallTermuxEnv()
    }

    fun uninstallTermuxEnv() {
        terminalSessionsDelegate.closeSessionsFor(TerminalContainer.Termux)
        bootstrapDelegate.uninstallTermuxEnv()
    }

    fun switchTermuxMirror() = bootstrapDelegate.switchTermuxMirror()

    private val consoleLogDelegate by lazy {
        ConsoleLogDelegate(
            app = app,
            scope = viewModelScope,
            termuxRuntime = repo.termuxRuntime,
            activeDirName = ::activeDirName,
            isUiVisible = { uiVisible },
            maxLogLines = MAX_LOG_LINES,
            idleLogFlushMs = IDLE_LOG_FLUSH_MS
        )
    }

    val consoleLines: StateFlow<ImmutableList<String>> get() = consoleLogDelegate.consoleLines

    /** 终端专用的后台预处理日志，避免 Compose 主线程翻译和关键词扫描。 */
    val terminalConsoleLines: StateFlow<ImmutableList<TerminalDisplayLine>> get() = consoleLogDelegate.terminalConsoleLines
    val logTranslationEnabled: StateFlow<Boolean> get() = consoleLogDelegate.logTranslationEnabled

    /** 服务端最近一次运行从启动到退出写入 latest.log 的完整内容。 */
    private val _lastRunLog = MutableStateFlow("")
    val lastRunLog: StateFlow<String> = _lastRunLog.asStateFlow()

    /**
     * 界面是否处于前台可见。
     *
     * 原先用 `StateFlow.subscriptionCount <= 0` 当作「UI 不可见」来降频，但订阅方用的是
     * `collectAsState`（非生命周期感知）：Activity 停止后 Compose 组合不销毁、订阅数恒 > 0，
     * 于是注释里宣称的「后台降为 2s」永不生效，待机耗电偏高。
     * 这里改为显式标志位，由 McApp 通过生命周期事件推送真实前台/后台状态。
     */
    @Volatile private var uiVisible = true

    /** 由 McApp 在 Activity 前台/后台切换时调用，供日志刷新循环据此降频。 */
    fun setUiVisible(visible: Boolean) {
        uiVisible = visible
    }

    private val eventNotifyDelegate by lazy { EventNotifyDelegate(app) }

    /** 事件通知等级：0=关闭 1=仅重要 2=全部（含玩家上下线）。 */
    val eventNotifyLevel: StateFlow<Int> get() = eventNotifyDelegate.eventNotifyLevel

    /** Small, stable preview for cards that only show the latest few server messages. */
    val consolePreviewLines: StateFlow<ImmutableList<String>> get() = consoleLogDelegate.consolePreviewLines

    // ── Termux 终端（会话面板） ─────────────────────────────

    val termuxLines: StateFlow<ImmutableList<String>> get() = terminalSessionsDelegate.termuxLines

    val termuxBusy: StateFlow<Boolean> get() = terminalSessionsDelegate.termuxBusy

    private val terminalSessionsDelegate by lazy {
        TerminalSessionsDelegate(
            app = app,
            scope = viewModelScope,
            termuxRuntime = repo.termuxRuntime,
            isBootstrapped = isBootstrapped,
            termuxEnvState = termuxEnvState,
            isUiVisible = { uiVisible },
            maxLogLines = MAX_LOG_LINES,
            logFlushMs = LOG_FLUSH_MS,
            idleLogFlushMs = IDLE_LOG_FLUSH_MS
        )
    }

    val terminalSessions: StateFlow<List<TerminalSession>> get() = terminalSessionsDelegate.terminalSessions
    val activeTerminalSessionId: StateFlow<String> get() = terminalSessionsDelegate.activeTerminalSessionId
    val mcTerminalSnapshot: StateFlow<TerminalSnapshot> get() = terminalSessionsDelegate.mcTerminalSnapshot
    val sessionSnapshots: StateFlow<Map<String, TerminalSnapshot>> get() = terminalSessionsDelegate.sessionSnapshots
    val terminalContainers: StateFlow<List<TerminalContainerStatus>> get() = terminalSessionsDelegate.terminalContainers

    fun refreshTerminalContainers() = terminalSessionsDelegate.refreshTerminalContainers()

    fun createTerminalSession(container: TerminalContainer = TerminalContainer.Native) =
        terminalSessionsDelegate.createTerminalSession(container)

    fun selectTerminalSession(id: String) = terminalSessionsDelegate.selectTerminalSession(id)

    fun setLogTranslationEnabled(enabled: Boolean) = consoleLogDelegate.setLogTranslationEnabled(enabled)

    fun closeTerminalSession(id: String) = terminalSessionsDelegate.closeTerminalSession(id)

    fun executeTerminalCommand(id: String, command: String) = terminalSessionsDelegate.executeTerminalCommand(id, command)

    /** 向当前容器会话中的命令发送一行 stdin。 */
    fun sendTerminalInput(id: String, input: String) = terminalSessionsDelegate.sendTerminalInput(id, input)

    fun ensureContainerInteractiveShell(id: String) = terminalSessionsDelegate.ensureContainerInteractiveShell(id)

    fun sendTerminalRawBytes(id: String, bytes: ByteArray): Boolean = terminalSessionsDelegate.sendTerminalRawBytes(id, bytes)

    fun resizeTerminalSession(id: String, cols: Int, rows: Int) = terminalSessionsDelegate.resizeTerminalSession(id, cols, rows)

    /** 清空指定终端会话的显示行（保留会话本身） */
    fun clearTerminalSession(id: String) = terminalSessionsDelegate.clearTerminalSession(id)

    /** 清空 MC 控制台缓冲 */
    fun clearConsole() {
        consoleLogDelegate.clearConsole()
        repo.termuxRuntime.clearMcTerminal()
    }

    /** 进入 MC 终端时异步补读磁盘日志，实时输出仍由 consoleFlow 持续追加。 */
    fun loadRecentTerminalLog() = consoleLogDelegate.loadRecentTerminalLog()

    /** 执行 Termux shell 命令（IO 线程，输出实时追加到 termuxLines，命令回显 $ cmd） */
    fun execTermuxCommand(command: String) = terminalSessionsDelegate.execTermuxCommand(command)

    // ── 服务器图标（server-icon.png） ────────────────────────

    private val serverIconDelegate by lazy {
        ServerIconDelegate(
            context = app,
            scope = viewModelScope,
            activeDirName = ::activeDirName,
            serverDirFor = { dirName -> repo.termuxRuntime.serverDirFor(dirName) },
            reportError = { _errorFlow.tryEmit(it) },
            reportMessage = { _messageFlow.tryEmit(it) }
        )
    }

    /** 图标变更信号（UI 用于重载预览） */
    val serverIconVersion: StateFlow<Int> get() = serverIconDelegate.serverIconVersion

    /** 当前核心的 server-icon.png 文件（不存在返回 null） */
    fun serverIconFile(): File? = serverIconDelegate.serverIconFile()

    /** 更换服务器图标：读取 Uri → 居中裁剪缩放 64×64 → PNG 写入 server-icon.png */
    fun setServerIcon(uri: Uri) = serverIconDelegate.setServerIcon(uri)

    /** 恢复默认：删除 server-icon.png */
    fun removeServerIcon() = serverIconDelegate.removeServerIcon()

    /** 错误消息流，UI 层收集后用 Snackbar 显示 */
    private val _errorFlow = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val errorFlow = _errorFlow.asSharedFlow()

    /** 操作结果消息流，UI 层收集后用 Snackbar 显示 */
    private val _messageFlow = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messageFlow = _messageFlow.asSharedFlow()

    /** 依赖安装中状态，UI 层据此控制按钮和加载动画 */
    private val _isInstalling = MutableStateFlow(false)
    val isInstalling: StateFlow<Boolean> = _isInstalling.asStateFlow()

    private val runtimeDelegates by lazy {
        RuntimeDelegateGraph(
            app = app,
            scope = viewModelScope,
            termuxRuntime = repo.termuxRuntime,
            config = config,
            isBootstrapped = isBootstrapped,
            isInstalling = isInstalling,
            setInstalling = { _isInstalling.value = it },
            updateConfig = ::updateConfig,
            updateAndSaveConfig = { transform -> repo.updateAndSaveConfig(transform) },
            formatMessage = { id, args -> str(id, *args.toTypedArray()) },
            onBeforeDeleteProotContainer = { distro ->
                terminalSessionsDelegate.closeSessionsFor(TerminalContainer.Proot(distro))
            },
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    val javaOperation: StateFlow<String?> get() = runtimeDelegates.java.javaOperation
    val javaInFlight: StateFlow<JavaRuntime?> get() = runtimeDelegates.java.javaInFlight
    val installedJava: StateFlow<Set<JavaRuntime>> get() = runtimeDelegates.java.installedJava

    private val lanAddressDelegate by lazy {
        LanAddressDelegate(
            app = app,
            scope = viewModelScope,
            realServerPort = ::realServerPort,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    /** 局域网 IP（IPv4，非 loopback），用于 Network Tab 展示和一键复制 */
    val lanIp: StateFlow<String> get() = lanAddressDelegate.lanIp
    /**
     * 聚合隧道状态（两条通道取其一），保留给不区分通道的地方。
     * 网络页**不要**用它 —— 两张卡片各自订阅 [frpState] / [stunState]，
     * 聚合值无法表达「两条同时在跑」。
     */
    val tunnelState: StateFlow<TunnelState> = tunnelManager.state

    /** FRP 通道状态（聚合适配旧调用方）。 */
    val frpState: StateFlow<TunnelState> = tunnelManager.frpState

    /** 多 FRP 隧道各自实时状态（key = FrpProfile.id）。 */
    val frpProfileStates: StateFlow<Map<String, TunnelState>> = tunnelManager.frpProfileStates

    /** Playit.gg 通道状态。 */
    val playitState: StateFlow<TunnelState> = tunnelManager.playitState

    /** STUN 通道状态。与 FRP 相互独立，可同时运行。 */
    val stunState: StateFlow<TunnelState> = tunnelManager.stunState

    /**
     * STUN 直连专属诊断：公网地址、探测耗时、空连接回收计数。
     * 通用状态要与多种后端共用，这些只对 STUN 有意义，故分开放。
     */
    val stunDiagnostics: StateFlow<StunDiagnostics> = tunnelManager.stunDiagnostics

    // ── EasyTier 组网引擎（联网下载） ─────────────────────────────

    /** EasyTier 引擎信息快照，供依赖页展示。结构复用 frpc 的那套。 */
    data class EasyTierEngineInfo(
        val installed: Boolean = false,
        val version: String? = null,
        val sizeBytes: Long = 0,
        val sha256: String? = null
    )

    private val easyTierEngineDelegate by lazy {
        EasyTierEngineDelegate(
            context = app,
            scope = viewModelScope,
            stopEasyTier = tunnelManager::stopEasyTier
        )
    }

    val easyTierEngine: StateFlow<EasyTierEngineInfo> get() = easyTierEngineDelegate.easyTierEngine

    val easyTierEngineMessage: StateFlow<String?> get() = easyTierEngineDelegate.easyTierEngineMessage

    fun clearEasyTierEngineMessage() = easyTierEngineDelegate.clearEasyTierEngineMessage()

    /** 在线下载状态（与 frpc 引擎共用 [DownloadState]）。 */
    val easyTierDownload: StateFlow<DownloadState> get() = easyTierEngineDelegate.easyTierDownload

    /** 刷新 EasyTier 引擎状态（含 SHA-256 计算，走 IO 线程）。 */
    fun refreshEasyTierEngine() = easyTierEngineDelegate.refreshEasyTierEngine()

    fun downloadEasyTierEngine() = easyTierEngineDelegate.downloadEasyTierEngine()

    /** 从用户选中的文件导入 EasyTier 引擎（.so）。 */
    fun importEasyTierEngine(uri: Uri) = easyTierEngineDelegate.importEasyTierEngine(uri)

    fun uninstallEasyTierEngine() = easyTierEngineDelegate.uninstallEasyTierEngine()

    // ── Android 原生 NetherNet 库（libdatachannel-java.so，按需在线下载） ──

    private val _netherNetStatus = MutableStateFlow(
        com.mineserve.mobile.runtime.NetherNetNativeManager.inspectStatus(app.filesDir)
    )
    val netherNetStatus: StateFlow<com.mineserve.mobile.runtime.NetherNetNativeStatus> =
        _netherNetStatus.asStateFlow()

    private val _netherNetDownload = MutableStateFlow<DownloadState>(DownloadState.Idle)
    val netherNetDownload: StateFlow<DownloadState> = _netherNetDownload.asStateFlow()

    private val _netherNetMessage = MutableStateFlow<String?>(null)
    val netherNetMessage: StateFlow<String?> = _netherNetMessage.asStateFlow()

    fun clearNetherNetMessage() {
        _netherNetMessage.value = null
    }

    fun refreshNetherNetNative() {
        viewModelScope.launch(Dispatchers.IO) {
            _netherNetStatus.value =
                com.mineserve.mobile.runtime.NetherNetNativeManager.inspectStatus(app.filesDir)
        }
    }

    fun downloadOrUpdateNetherNetNative() {
        if (_netherNetDownload.value is DownloadState.Downloading) return
        _netherNetDownload.value = DownloadState.Downloading(-1f)
        _netherNetMessage.value = null
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val res = com.mineserve.mobile.runtime.NetherNetNativeManager.ensureInstalled(
                    filesDir = app.filesDir,
                    forceUpdate = true,
                    onProgress = { downloaded, total, _ ->
                        val frac = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else -1f
                        _netherNetDownload.value = DownloadState.Downloading(frac)
                    }
                )
                _netherNetStatus.value =
                    com.mineserve.mobile.runtime.NetherNetNativeManager.inspectStatus(app.filesDir)
                _netherNetMessage.value = res.message
            } catch (e: Exception) {
                _netherNetMessage.value = e.message ?: "下载失败"
            } finally {
                _netherNetDownload.value = DownloadState.Idle
            }
        }
    }

    fun deleteNetherNetNative() {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = com.mineserve.mobile.runtime.NetherNetNativeManager.deleteInstalled(app.filesDir)
            _netherNetStatus.value =
                com.mineserve.mobile.runtime.NetherNetNativeManager.inspectStatus(app.filesDir)
            _netherNetMessage.value = if (ok) "已删除 Android 原生 NetherNet 库" else "删除失败"
        }
    }

    // ── frpc 引擎（内置引擎，不依赖 Termux） ────────────────────────

    /** frpc 引擎信息快照，供隧道页展示「已安装 / 未安装」。 */
    data class FrpcEngineInfo(
        val installed: Boolean = false,
        val version: String? = null,
        val sizeBytes: Long = 0,
        val sha256: String? = null
    )

    private val frpcEngineDelegate by lazy {
        FrpcEngineDelegate(
            context = app,
            scope = viewModelScope,
            frpcRuntime = tunnelManager.frpcRuntime
        )
    }

    val frpcEngine: StateFlow<FrpcEngineInfo> get() = frpcEngineDelegate.frpcEngine

    /** 引擎导入结果提示，一次性消费后清空。 */
    val frpcEngineMessage: StateFlow<String?> get() = frpcEngineDelegate.frpcEngineMessage

    fun clearFrpcEngineMessage() = frpcEngineDelegate.clearFrpcEngineMessage()

    /** 刷新 frpc 引擎状态（含 SHA-256 计算，走 IO 线程）。 */
    fun refreshFrpcEngine() = frpcEngineDelegate.refreshFrpcEngine()

    /** 在线下载状态。未配置下载源时 UI 不显示下载入口，这个状态也就一直是 Idle。 */
    sealed interface DownloadState {
        data object Idle : DownloadState
        data class Downloading(val fraction: Float) : DownloadState
    }

    val frpcDownload: StateFlow<DownloadState> get() = frpcEngineDelegate.frpcDownload

    /** 是否配置了在线下载源；没配置时 UI 只保留本地导入。 */
    val frpcOnlineAvailable: Boolean get() = FrpcEngineConfig.isConfigured

    /** 在线下载并安装引擎。 */
    fun downloadFrpcEngine() = frpcEngineDelegate.downloadFrpcEngine()

    /** 从用户选中的文件导入 frpc 引擎（libfrpc.so）。 */
    fun importFrpcEngine(uri: Uri) = frpcEngineDelegate.importFrpcEngine(uri)

    /** 卸载 frpc 引擎。 */
    fun uninstallFrpcEngine() = frpcEngineDelegate.uninstallFrpcEngine()

    // ── 软件更新（GitHub Releases） ──────────────────────────────────

    /** 更新界面状态 */
    sealed interface UpdateUiState {
        data object Idle : UpdateUiState
        data object Checking : UpdateUiState
        data class Available(val release: AppRelease) : UpdateUiState
        data class Downloading(val progress: Float, val release: AppRelease) : UpdateUiState
        data class Downloaded(val release: AppRelease, val apkPath: String) : UpdateUiState
        data class Failed(val message: String, val release: AppRelease? = null) : UpdateUiState
    }

    private val appUpdateDelegate by lazy {
        AppUpdateDelegate(
            app = app,
            scope = viewModelScope,
            reportMessage = { _messageFlow.tryEmit(it) }
        )
    }

    val updateState: StateFlow<UpdateUiState> get() = appUpdateDelegate.updateState

    /** 更新对话框是否显示 */
    val updateDialogVisible: StateFlow<Boolean> get() = appUpdateDelegate.updateDialogVisible

    /** 最近一次更新检查结果描述（设置页显示），如「已是最新版本 · 08:30」 */
    val lastUpdateCheckResult: StateFlow<String?> get() = appUpdateDelegate.lastUpdateCheckResult

    fun dismissUpdateDialog() = appUpdateDelegate.dismissUpdateDialog()

    /** 检查更新：manual=true 来自设置页（显示检查进度 + 失败提示）；auto=true 启动检查（失败静默 + 有新版发通知） */
    fun checkForUpdate(manual: Boolean = false) = appUpdateDelegate.checkForUpdate(manual)

    /** 若本次会话尚未完成过有效更新检测，在回到前台且联网时轻量补检一次 */
    fun retryAutoCheckForUpdateIfNeeded() = appUpdateDelegate.retryAutoCheckIfNeeded()

    fun showUpdateDialog() = appUpdateDelegate.showUpdateDialog()

    fun skipCurrentUpdate() = appUpdateDelegate.skipCurrentUpdate()

    /** 打开浏览器跳到 GitHub Release 页面（供用户手动下载更新） */
    fun openGithubUpdate() = appUpdateDelegate.openGithubUpdate()

    /** 开始下载新版 APK（完成后自动调系统安装器） */
    fun downloadUpdate() = appUpdateDelegate.downloadUpdate()

    /** 调系统安装器安装 APK */
    fun installApk(context: Context, file: File) = appUpdateDelegate.installApk(context, file)

    fun installDownloadedUpdate(path: String) = appUpdateDelegate.installDownloadedUpdate(path)

    // ── 服务端资源状态 ───────────────────────────────────────────────

    private val serverResourcesDelegate by lazy {
        ServerResourcesDelegate(
            scope = viewModelScope,
            uiVisible = { uiVisible },
            termuxRuntime = repo.termuxRuntime,
            config = config,
            updateServerState = repo::updateServerState,
            isActiveCorePaper = ::isActiveCorePaper,
            sampleThermal = { McApplication.get(app).thermalMonitor.sampleNow() }
        )
    }

    val serverResources: StateFlow<ServerResourceStats> get() = serverResourcesDelegate.serverResources
    val isRefreshingStatus: StateFlow<Boolean> get() = serverResourcesDelegate.isRefreshingStatus
    val lastStatusRefreshAtMs: StateFlow<Long> get() = serverResourcesDelegate.lastStatusRefreshAtMs

    private fun startServerResourceCollection() = serverResourcesDelegate.startServerResourceCollection()

    fun refreshServerStatus() = serverResourcesDelegate.refreshServerStatus()

    private val diagnosticsDelegate by lazy {
        DiagnosticsDelegate(
            app = app,
            scope = viewModelScope,
            config = config,
            termuxRuntime = repo.termuxRuntime,
            serverState = serverState,
            serverProperties = serverProperties,
            crashReportManager = crashReportManager,
            refreshJava = ::refreshJava,
            refreshDependencies = ::refreshDependencies,
            refreshPhp = ::refreshPhp,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    val diagnosticReport: StateFlow<DiagnosticReport> get() = diagnosticsDelegate.diagnosticReport
    val isDiagnosing: StateFlow<Boolean> get() = diagnosticsDelegate.isDiagnosing
    val isRepairingRuntime: StateFlow<Boolean> get() = diagnosticsDelegate.isRepairingRuntime

    fun runDiagnostics() = diagnosticsDelegate.runDiagnostics()

    fun safeRepairRuntime() = diagnosticsDelegate.safeRepairRuntime()

    /** 刷新局域网 IP：在 IO 线程遍历网络接口，取第一个非 loopback 的 IPv4 地址 */
    fun refreshLanIp() = lanAddressDelegate.refreshLanIp()

    /** 一键复制服务器连接地址到剪贴板，格式：IP:端口 */
    fun copyServerAddress(context: android.content.Context) =
        lanAddressDelegate.copyServerAddress(context)

    companion object {
        private const val MAX_LOG_LINES = 1500
        private const val LOG_FLUSH_MS = 200L

        /**
         * 无订阅者时日志刷新循环的空闲周期。
         *
         * 200ms 周期只在界面真正可见时才有意义；后台时降为 2s，
         * 让待机期间的 CPU 唤醒次数从每秒 10 次降到 0.5 次（与原主循环的降频策略一致）。
         */
        private const val IDLE_LOG_FLUSH_MS = 2000L
        // 阶段推进采用了"只增不减"策略，因此不再需要连续命中计数（PHASE_CONFIRM_HITS）
        // 与单步回退容差（DOUBLE_STEP_TOLERANCE）：前者会因为
        // "启动 Java / 启动网络"这类只出现一行的阶段被整段吞掉，
        // 后者只是把震荡的幅度调小而不是消除震荡。
        // 噪声（异常堆栈）改由 McConfig.isStackFrameLine 在判定源头拦掉。
        // 玩家数/TPS 等状态正则已收敛到 ConsoleLineParser，此处不再重复持有。
        // 配置写入的合并窗口已移除：改由 ServerRepository 的原子读改写根治竞态。

        val Factory: ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return McApplication.get().container.viewModelFactory.create(modelClass)
            }
        }
    }

    /**
     * 解析 MC 控制台输出，提取 TPS / 玩家数 / 启动状态等运行时信息。
     * 使用快速前缀检查避免不必要的正则匹配。
     */
    private val consoleLineDelegate by lazy {
        ConsoleLineDelegate(
            app = app,
            config = config,
            repo = repo,
            playerManager = playerManager,
            replaceOnlinePlayerNames = { playerPresenceDelegate.replaceOnlinePlayerNames(it) },
            setPlayerOnline = ::setPlayerOnline,
            recordPlayerEvent = ::recordPlayerEvent,
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    private fun parseConsoleLine(line: String) = consoleLineDelegate.parseConsoleLine(line)

    /**
     * 修改配置。
     *
     * 竞态的根治：读改写与落盘排队合并为 [ServerRepository.updateAndSaveConfig]，
     * 基准是仓库内的权威内存态，而不是 DataStore 流的最新发射值。
     * 因此连续快速修改会正确叠加，不再依赖"上次修改是否还在 debounce 窗口内"这一时间假设
     * （旧实现用 800ms pendingConfig 窗口绕过该问题，窗口边界仍是脆弱假设）。
     *
     * 注意这里**不能**拆成「先 updateConfig 拿到快照，再异步 saveConfig(快照)」：
     * 落盘入队发生在另一个调度器上，中间插进来的另一次修改会先入队，
     * CONFLATED 通道最终保留的可能反而是更旧的那份。
     */
    fun updateConfig(transform: (McConfig) -> McConfig) {
        try {
            repo.updateAndSaveConfig(transform)
        } catch (e: Exception) {
            _errorFlow.tryEmit(str(R.string.s191, e.message))
        }
    }

    /** 修改服务器信息。名称/版本号仅影响显示；核心类型会改变应用对该服务器的处理方式。返回 null 表示成功。 */
    fun updateServerDisplayInfo(oldName: String, newName: String, newVersion: String, newCore: com.mineserve.mobile.data.ServerCore? = null): String? =
        installedCoresDelegate.updateServerDisplayInfo(oldName, newName, newVersion, newCore)

    /** 扫描 servers 目录，自动登记未注册的服务器文件夹。 */
    fun scanUnregisteredServers() = installedCoresDelegate.scanUnregisteredServers()

    /** 已安装核心与磁盘对齐：同步外部删除。 */
    fun syncInstalledCoresWithDisk() = installedCoresDelegate.syncInstalledCoresWithDisk()

    // ── 旧版私有目录迁移 ────────────────────────────────────────────

    /**
     * 旧版目录迁移的界面状态。
     *
     * 不做「不再提示」的持久化标记：只要旧目录里还有服务器文件，每次冷启动都要问
     * （用户明确要求「二次启动后依旧显示是否迁移」）。用户在对话框里点「以后再说」
     * 只关闭本次，进程重启后重新扫描。
     */
    data class LegacyMigrationState(
        val candidates: List<com.mineserve.mobile.server.LegacyServerMigration.Candidate> = emptyList(),
        val running: Boolean = false,
        val scanned: Boolean = false,
        val progressDone: Int = 0,
        val progressTotal: Int = 0,
        val progressName: String = "",
        /**
         * 上次失败仅因为个别源文件读不出来（权限/悬空链接）。
         * 此时对话框多给一个「忽略这些文件继续」的出口，否则用户永远卡在同一个文件上。
         */
        val canSkipFailed: Boolean = false,
        /** 上次失败的详细原因（对话框里直接显示，不必去翻控制台） */
        val lastError: String? = null
    ) {
        val visible: Boolean get() = candidates.isNotEmpty() && !running
    }

    private val legacyMigrationDelegate by lazy {
        LegacyMigrationDelegate(
            context = app,
            scope = viewModelScope,
            currentConfigOrNull = repo::currentConfigOrNull,
            updateAndSaveConfig = { transform -> repo.updateAndSaveConfig(transform) },
            termux3Log = ::termux3Log,
            reportError = { _errorFlow.tryEmit(it) },
            reportMessage = { _messageFlow.tryEmit(it) },
            refreshStoragePermission = ::refreshStoragePermission
        )
    }

    val legacyMigration: StateFlow<LegacyMigrationState> get() = legacyMigrationDelegate.legacyMigration

    /**
     * 扫描旧版私有目录，发现可迁移的服务器就置为可见（由 McApp 在启动时调用）。
     *
     * 扫描本身只读不写：**绝不**因为「发现了旧文件」就自动搬，搬不搬由用户决定。
     */
    fun checkLegacyMigration() = legacyMigrationDelegate.checkLegacyMigration()

    /** 用户选择「以后再说」：只关闭本次提示，下次启动仍会扫描 */
    fun dismissLegacyMigration() = legacyMigrationDelegate.dismissLegacyMigration()

    /**
     * 执行迁移：复制 → 校验 → 改名 → 删源，然后把结果写回配置。
     *
     * 失败的目录会保留在旧位置，并在提示里列出原因；下次启动仍会再问。
     * 复制的临时目录会保留，重试（含「忽略并继续」）只补缺的文件，不用重搬整棵树。
     *
     * @param skipUnreadable 用户已确认「忽略无法读取的文件」后继续
     */
    fun runLegacyMigration(skipUnreadable: Boolean = false) =
        legacyMigrationDelegate.runLegacyMigration(skipUnreadable)

    fun refreshJava() = runtimeDelegates.java.refreshJava()

    private val baseDependenciesDelegate by lazy {
        BaseDependenciesDelegate(
            app = app,
            scope = viewModelScope,
            controller = controller,
            termuxRuntime = repo.termuxRuntime,
            isBootstrapped = isBootstrapped,
            isInstalling = isInstalling,
            setInstalling = { _isInstalling.value = it },
            updateInstallSteps = { steps ->
                repo.updateServerState { state -> state.copy(installSteps = steps) }
            },
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    fun refreshDependencies() = baseDependenciesDelegate.refreshDependencies()

    // 运行环境的选中统一走 setJavaRuntime（来源 + 版本一起写），
    // 不再提供「只改版本、来源沿用」的入口 —— 那会写出「FCL 来源 + Java 8」
    // 这种上游根本不存在的组合。

    // ── PocketMine-MP 专用 PHP 运行时 ─────────────────────────────
    //
    // PMMP 用 PHP 运行（不是 Java），首次启动时按需下载。
    // 依赖管理页的「PHP 版本选择」与启动控制卡片的运行环境列表共用这一份状态。

    val installedPhp: StateFlow<Set<PhpVersion>> = runtimeDelegates.php.installedPhp

    /** 当前所选 PHP 版本（来自 config，配置未加载时回退默认） */
    val selectedPhpVersion: StateFlow<PhpVersion> = runtimeDelegates.php.selectedPhpVersion

    /** 当前 PHP 版本是否已安装 */
    val phpInstalled: StateFlow<Boolean> = runtimeDelegates.php.phpInstalled

    fun refreshPhp() = runtimeDelegates.php.refreshPhp()

    /** 选择 PHP 版本（依赖管理页与启动控制卡片共用） */
    fun setPhpVersion(version: PhpVersion) = runtimeDelegates.selection.setPhpVersion(version)

    /** 安装指定 PHP 运行环境（~10MB，含 PMMP 必需扩展） */
    fun installPhp(version: PhpVersion = config.value.selectedPhpVersion) = runtimeDelegates.php.installPhp(version)

    /** 卸载指定 PHP 运行环境（直接删除对应目录，PocketMine 下次启动会重新下载） */
    fun deletePhp(version: PhpVersion = config.value.selectedPhpVersion) = runtimeDelegates.php.deletePhp(version)

    // ── 运行模式（Java / PHP）─────────────────────────────────────
    //
    // 运行模式完全由用户决定，不再被核心类型反向纠正。
    // 用户选了 PHP，就用 PHP；选了 Java，就用 Java —— 即便当前核心是 PocketMine
    // （反之亦然）。启动时若所选运行时与该核心不匹配，由启动流程给出明确报错，
    // 而不是悄悄替用户改掉选择。

    /**
     * 切换运行模式。
     *
     * 立即写入 config（UI 会自动重组刷新运行环境按钮与版本列表，无需刷新页面），
     * 并确保当前所选版本属于该模式 —— 不属于时回退到该模式的默认版本。
     */
    fun setRuntimeKind(kind: RuntimeKind) = runtimeDelegates.selection.setRuntimeKind(kind)

    /**
     * 切换运行环境（来源 + 版本），见 [JavaRuntime]。
     *
     * 只影响下一次启动时用哪套 JDK、挂不挂兼容层；不改动任何已装 JDK，对**正在运行**
     * 的服务端也没有影响（config 只在启动那一刻读一次），UI 侧只是在运行中禁用入口，
     * 避免用户误以为切换会立刻生效。
     *
     * 来源与版本必须一次写入：分两次 set 会因为 config 落盘的 300ms debounce 撞在一起，
     * 第二次读到的还是旧快照（与 [applyRuntimeSelection] 注释里那个竞态同源）。
     */
    fun setJavaRuntime(runtime: JavaRuntime) = runtimeDelegates.selection.setJavaRuntime(runtime)

    /**
     * 兼容层依赖的 `libipv6fix.so` 是否真的随 APK 打包。
     *
     * 预加载库不落盘到 Termux 目录，只能看 nativeLibraryDir 下有没有这个文件。
     * Termux 来源的 IPv6 能力完全取决于它 —— 启动日志里那行「兼容层已注入」
     * 与这里的判断是同一件事，缺库时不会静默变成「什么都没发生」。
     */
    val ipv6CompatReady: Boolean
        get() = runtimeDelegates.environment.ipv6CompatReady

    /**
     * 一次性写入运行模式与对应版本。
     *
     * **必须用这个方法来设置运行环境**：`setRuntimeKind` 与 `setJavaRuntime`/`setPhpVersion`
     * 是两次独立的 read-modify-write，而 config 的落盘带 300ms debounce，
     * 第二次调用读到的 config.value 仍是旧快照，会把第一次写入的 runtimeKind 覆盖掉
     * （表现为「切到 PHP 后按钮又变回 Java」）。这里合并为单次 copy，杜绝竞态。
     *
     * @param prootDistro 仅在选择 Proot 来源时有意义；为 null 表示沿用当前发行版。
     *   发行版与版本必须一起校验：focal 不提供 Java 21、jammy 不提供 Java 8，
     *   分开写会出现「先切成 focal，版本还停在 21」这种中间态。
     */
    fun applyRuntimeSelection(
        kind: RuntimeKind,
        javaRuntime: JavaRuntime,
        phpVersion: PhpVersion,
        prootDistro: ProotDistro? = null
    ) = runtimeDelegates.selection.applyRuntimeSelection(kind, javaRuntime, phpVersion, prootDistro)

    /**
     * 校验运行模式与当前核心是否匹配，返回不匹配时的提示文案，匹配则返回 null。
     *
     * 只用于启动前提醒，**不修改**用户的任何选择 —— 用户选择优先。
     */
    fun runtimeKindMismatchMessage(): String? = runtimeDelegates.selection.runtimeKindMismatchMessage()

    fun setJavaCardAtBottom(atBottom: Boolean) =
        updateConfig { it.copy(javaCardAtBottom = atBottom) }

    fun installJava(runtime: JavaRuntime) = runtimeDelegates.java.installJava(runtime)

    fun reinstallJava(runtime: JavaRuntime) = runtimeDelegates.java.reinstallJava(runtime)

    /** FTP 文件管理根目录（含全部服务器与快照） */
    fun ftpRootDir(): java.io.File = repo.termuxRuntime.serversDir.parentFile
        ?: java.io.File(app.filesDir, "home")

    fun deleteJava(runtime: JavaRuntime) = runtimeDelegates.java.deleteJava(runtime)

    fun prootContainerSizeBytes(distro: ProotDistro): Long =
        runtimeDelegates.prootContainer.prootContainerSizeBytes(distro)

    val prootContainerSizes: StateFlow<Map<ProotDistro, Long>>
        get() = runtimeDelegates.prootContainer.prootContainerSizes

    fun refreshProotContainerSizes() = runtimeDelegates.prootContainer.refreshProotContainerSizes()

    fun deleteProotContainer(distro: ProotDistro) = runtimeDelegates.prootContainer.deleteProotContainer(distro)

    /** 卸载依赖（直接删除 wget/frpc/rclone/proot 文件，不动 Termux 环境） */
    fun deleteDependencies() = baseDependenciesDelegate.deleteDependencies()

    /** 重装依赖 = 先删除再安装 */
    fun reinstallDependencies() = baseDependenciesDelegate.reinstallDependencies()

    private val coreSelectionDelegate by lazy {
        CoreSelectionDelegate(
            config = config,
            updateConfig = ::updateConfig,
            showVersionReselectMessage = { core ->
                _messageFlow.tryEmit(str(R.string.msg_version_reselect, core.displayName))
            },
            showVersionCorrectedMessage = { core, trimmed, normalized ->
                _messageFlow.tryEmit(
                    str(R.string.msg_version_corrected, core.displayName, trimmed, normalized)
                )
            }
        )
    }

    /**
     * 选择服务端核心。
     *
     * **即使点的是当前已选中的同一个核心，也要把版本号清空**：
     * 用户点磁贴的动作语义是「我要按这个核心重新配一遍」，此时沿用上一次的版本号
     * 属于替他做决定；尤其在一个核心常有十几个版本的情况下，误带旧版本下载出来的
     * 服务端与预期不符，排查成本很高。清空后界面上版本位显示「请选择版本」，
     * 下载按钮随之禁用，直到用户在下拉里重新挑一个。
     */
    fun selectCore(core: ServerCore) = coreSelectionDelegate.selectCore(core)

    fun setMcVersion(version: String) = coreSelectionDelegate.setMcVersion(version)

    fun setLocalPort(port: Int) = updateConfig { it.copy(localPort = port) }
    fun setDomain(d: String) = updateConfig { it.copy(customDomain = d) }
    fun setMaxHeap(mb: Int) = updateConfig { it.copy(maxHeapMb = mb) }
    fun setMobileJvmOptimizationsEnabled(v: Boolean) = updateConfig { it.copy(mobileJvmOptimizationsEnabled = v) }
    fun setAutoRestart(v: Boolean) = updateConfig { it.copy(autoRestartOnCrash = v) }

    /** 跳过「启动中」阶段进度展示（见 [McConfig.skipStartupProgress]）。 */
    fun setSkipStartupProgress(v: Boolean) = updateConfig { it.copy(skipStartupProgress = v) }

    /** 切换底栏「建服」Tab 在引导式开服向导与旧版下载页之间的偏好。 */
    fun setPreferLegacyDownloadPage(legacy: Boolean) = updateConfig { it.copy(preferLegacyDownloadPage = legacy) }

    // ── 引导式开服向导 ───────────────────────────────────────────

    private val guidedSetupDelegate by lazy {
        GuidedSetupDelegate(
            app = app,
            scope = viewModelScope,
            config = config,
            controller = controller,
            serverDirFor = { dir -> repo.termuxRuntime.serverDirFor(dir) },
            propertiesManager = propertiesManager,
            pnxConfigManager = PowerNukkitXConfigManager(repo.termuxRuntime),
            installedJava = installedJava,
            javaOperation = javaOperation,
            installedPhp = installedPhp,
            bdsEnvStatus = bdsEnvStatus,
            installJava = ::installJava,
            installPhp = ::installPhp,
            initializeBdsEnv = ::initializeBdsEnvironment,
            updateConfig = ::updateConfig,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    val guidedSetupExecution: StateFlow<SetupExecutionState> get() = guidedSetupDelegate.execution

    val geyserCompatibility: StateFlow<Map<ServerCore, com.mineserve.mobile.server.GeyserCompatibilityInfo>>
        get() = guidedSetupDelegate.geyserCompat

    /** 引导式建服专用：静默拉取版本列表与 Geyser 兼容表，绝不触发全局 Snackbar 提示 */
    fun loadVersionsForGuided(core: ServerCore, force: Boolean = false) {
        coreVersionsDelegate.loadVersions(core, force)
        guidedSetupDelegate.loadGeyserCompatibility(core, force)
    }

    fun computeDeviceRamRecommendation(): RamRecommendation =
        guidedSetupDelegate.computeDeviceRamRecommendation()

    fun checkGuidedEnvReadiness(core: ServerCore, version: String): EnvReadinessInfo =
        guidedSetupDelegate.checkEnvReadiness(core, version)

    fun executeGuidedSetup(draft: GuidedSetupDraft) =
        guidedSetupDelegate.executeGuidedSetup(draft)

    fun resetGuidedSetup() = guidedSetupDelegate.resetExecution()

    fun cancelGuidedSetup() = guidedSetupDelegate.cancelExecution()

    /** 检测指定服务器目录是否已安装 Geyser（供插件/模组页展示自动更新卡片） */
    fun hasGeyserInstalled(dirName: String): Boolean {
        if (dirName.isBlank()) return false
        return com.mineserve.mobile.server.GeyserSetupManager.findInstalledGeyserJar(
            repo.termuxRuntime.serverDirFor(dirName)
        ) != null
    }

    /** 切换指定服务器的「启动前自动更新 Geyser」开关 */
    fun setAutoUpdateGeyser(coreName: String, enabled: Boolean) {
        updateConfig { cur ->
            cur.copy(
                installedCores = cur.installedCores.map { c ->
                    if (c.name == coreName) c.copy(autoUpdateGeyser = enabled) else c
                }
            )
        }
    }

    /** 手动立即检查并更新 Geyser */
    fun checkGeyserUpdateNow(coreName: String) {
        val core = config.value.installedCores.firstOrNull { it.name == coreName } ?: return
        val dir = repo.termuxRuntime.serverDirFor(core.dirName)
        viewModelScope.launch {
            _messageFlow.tryEmit("正在检查 Geyser 更新…")
            val res = com.mineserve.mobile.server.GeyserAutoUpdater.checkAndUpdateIfNeeded(
                serverDir = dir,
                core = core.core,
                mcVersion = core.version,
                force = true,
                onLog = { repo.termuxRuntime.emitLog(it) }
            )
            _messageFlow.tryEmit(res.message)
        }
    }

    // ── 原生世界地图浏览器 ───────────────────────────────────────

    private val worldMapDelegate by lazy {
        WorldMapDelegate(
            app = app,
            scope = viewModelScope,
            config = config,
            serverState = serverState,
            serverDirFor = { dir -> repo.termuxRuntime.serverDirFor(dir) },
            activeDirName = ::activeDirName,
            sendCommand = ::sendCommand,
            updateConfig = ::updateConfig,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    val worldMapState: StateFlow<WorldMapUiState> get() = worldMapDelegate.uiState

    fun openWorldMap(worldName: String, forceRedraw: Boolean = false) =
        worldMapDelegate.openWorld(worldName, forceRedraw)

    fun switchWorldMapDimension(dimension: WorldDimension) =
        worldMapDelegate.switchDimension(dimension)

    fun switchWorldMapLayer(layer: MapLayerMode) =
        worldMapDelegate.switchLayer(layer)

    fun refreshWorldMap(forceRedraw: Boolean = false) =
        worldMapDelegate.refreshMap(forceRedraw)

    fun clearWorldMapCacheAndRedraw() =
        worldMapDelegate.clearCacheAndRedraw()

    fun cancelWorldMapRendering() =
        worldMapDelegate.cancelRendering()

    fun lookupWorldMapSafeY(blockX: Int, blockZ: Int): Int =
        worldMapDelegate.lookupSafeTeleportY(blockX, blockZ)

    fun saveWorldMapWaypoint(
        name: String,
        x: Int,
        y: Int?,
        z: Int,
        kind: WaypointKind,
        isHome: Boolean = false,
        editId: String? = null
    ) = worldMapDelegate.saveWaypoint(name, x, y, z, kind, isHome, editId)

    fun deleteWorldMapWaypoint(waypointId: String) =
        worldMapDelegate.deleteWaypoint(waypointId)

    fun teleportPlayerOnWorldMap(playerName: String, x: Int, z: Int) =
        worldMapDelegate.teleportPlayerTo(playerName, x, z)

    fun broadcastWorldMapWaypointCard(wp: MapWaypoint, targetSelector: String = "@a") =
        worldMapDelegate.broadcastWaypointCard(wp, targetSelector)

    fun guidePlayerToWorldMapWaypoint(player: PlayerMarker, wp: MapWaypoint) =
        worldMapDelegate.guidePlayerToWaypoint(player, wp)

    fun giveWorldMapLodestoneCompass(playerName: String, wp: MapWaypoint) =
        worldMapDelegate.giveLodestoneCompass(playerName, wp)

    fun syncWorldMapLocatorBar(wp: MapWaypoint) =
        worldMapDelegate.syncLocatorBarWaypoint(wp)

    fun setWorldMapTime(ticks: Long) =
        worldMapDelegate.setGameTime(ticks)

    fun setWorldMapWeather(mode: String) =
        worldMapDelegate.setWeather(mode)

    fun sendWorldMapChat(message: String) =
        worldMapDelegate.sendMapChat(message)

    // ── 定时开/停服与停止备份 ───────────────────────────────────

    private val scheduleSettingsDelegate by lazy {
        ScheduleSettingsDelegate(
            app = app,
            updateAndSaveConfig = repo::updateAndSaveConfig,
            reportError = { _errorFlow.tryEmit(it) },
            onStandbyChanged = { enabled ->
                if (!enabled) {
                    com.mineserve.mobile.server.StandbyPingManager.stopAll()
                    repo.updateServerState { it.copy(standbyActive = false, standbyPort = null) }
                }
                com.mineserve.mobile.service.McForegroundService.syncStandby(app)
            }
        )
    }

    fun setDailyStartEnabled(v: Boolean) = scheduleSettingsDelegate.setDailyStartEnabled(v)

    fun setDailyStartTime(hour: Int, minute: Int) = scheduleSettingsDelegate.setDailyStartTime(hour, minute)

    fun setDailyStopEnabled(v: Boolean) = scheduleSettingsDelegate.setDailyStopEnabled(v)

    fun setDailyStopTime(hour: Int, minute: Int) = scheduleSettingsDelegate.setDailyStopTime(hour, minute)

    fun setStopAutoBackup(v: Boolean) = backupSettingsDelegate.setStopAutoBackup(v)

    fun setStandbyAutoWake(v: Boolean) = scheduleSettingsDelegate.setStandbyAutoWake(v)

    // ── 自动化定时任务（更多 → 自动化） ──────────────────────────

    private val automationTasksDelegate by lazy {
        AutomationTasksDelegate(
            app = app,
            updateAndSaveConfig = repo::updateAndSaveConfig,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    val automationHistory: StateFlow<List<com.mineserve.mobile.data.AutomationLogEntry>>
        get() {
            com.mineserve.mobile.data.AutomationHistoryStore.ensureLoaded(app)
            return com.mineserve.mobile.data.AutomationHistoryStore.logs
        }

    val runningAutomationTaskIds: StateFlow<Set<String>>
        get() = com.mineserve.mobile.data.AutomationHistoryStore.runningTaskIds

    /** 新增任务（重置排期，由更新逻辑重算）。 */
    fun addAutomationTask(task: AutomationTask) = automationTasksDelegate.addAutomationTask(task)

    /** 覆盖编辑一条任务（重置排期）。 */
    fun updateAutomationTask(task: AutomationTask) = automationTasksDelegate.updateAutomationTask(task)

    fun deleteAutomationTask(id: String) = automationTasksDelegate.deleteAutomationTask(id)

    /** 启用/停用任务；重新启用时重置排期。 */
    fun setAutomationTaskEnabled(id: String, enabled: Boolean) = automationTasksDelegate.setAutomationTaskEnabled(id, enabled)

    /** 手动立即执行一次任务（交由前台服务在自身作用域内完成）。 */
    fun runAutomationTaskNow(id: String) = automationTasksDelegate.runAutomationTaskNow(id)

    fun clearAutomationHistory() = automationTasksDelegate.clearHistory()

    fun setKeepWifiLock(v: Boolean) = updateConfig { it.copy(keepWifiLock = v) }
    fun setKeepCpuWakelock(v: Boolean) = updateConfig { it.copy(keepCpuWakelock = v) }
    fun setKeepScreenOnWhileRunning(v: Boolean) = updateConfig { it.copy(keepScreenOnWhileRunning = v) }
    fun setKeepStatusOverlay(v: Boolean) = updateConfig { it.copy(keepStatusOverlay = v) }
    private val aptMirrorDelegate by lazy {
        AptMirrorDelegate(
            scope = viewModelScope,
            updateAndSaveConfig = repo::updateAndSaveConfig,
            applyMirror = repo.termuxRuntime::setAptMirror
        )
    }

    fun setAptMirror(mirror: com.mineserve.mobile.data.AptMirror) =
        aptMirrorDelegate.setAptMirror(mirror)
    private val downloadMirrorDelegate by lazy {
        DownloadMirrorDelegate(
            app = app,
            scope = viewModelScope,
            installer = repo.termuxRuntime.installer,
            updateConfig = ::updateConfig,
            applyMirror = repo.termuxRuntime::setDownloadMirror
        )
    }

    val mirrorTestRunning: StateFlow<Boolean> get() = downloadMirrorDelegate.mirrorTestRunning
    val mirrorTestResult: StateFlow<String?> get() = downloadMirrorDelegate.mirrorTestResult

    fun setDownloadMirror(mirror: com.mineserve.mobile.data.DownloadMirror) =
        downloadMirrorDelegate.setDownloadMirror(mirror)

    fun testDownloadSources() = downloadMirrorDelegate.testDownloadSources()

    private val downloadPrefsDelegate by lazy {
        DownloadPrefsDelegate(
            app = app,
            reportMessage = { _messageFlow.tryEmit(it) }
        )
    }

    /** 多线程下载是否启用（内置下载模块开关，默认启用） */
    fun isMultiThreadDownloadEnabled(): Boolean = downloadPrefsDelegate.isMultiThreadDownloadEnabled()

    /** 下载线程数 */
    fun downloadThreadCount(): Int = downloadPrefsDelegate.downloadThreadCount()

    /** 切换多线程下载开关 */
    fun setMultiThreadDownloadEnabled(enabled: Boolean) =
        downloadPrefsDelegate.setMultiThreadDownloadEnabled(enabled)

    /** 设置下载线程数 */
    fun setDownloadThreadCount(count: Int) = downloadPrefsDelegate.setDownloadThreadCount(count)

    fun installDependencies() = baseDependenciesDelegate.installDependencies()

    private val serverLifecycleDelegate by lazy {
        ServerLifecycleDelegate(
            app = app,
            scope = viewModelScope,
            config = config,
            isBootstrapped = isBootstrapped,
            repo = repo,
            controller = controller,
            backupManager = backupManager,
            activeDirName = ::activeDirName,
            runtimeKindMismatchMessage = ::runtimeKindMismatchMessage,
            refreshServerPropertiesNow = ::refreshServerPropertiesNow,
            realServerPort = ::realServerPort,
            clearLastRunLog = { _lastRunLog.value = "" },
            resetJavaCompatibilityWarning = { consoleLineDelegate.resetJavaCompatibilityWarning() },
            showStartupFailureReport = ::showStartupFailureReport,
            startKeepAliveService = ::startKeepAliveService,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) },
            onLocalBackupsChanged = { externalBackupsDelegate.notifyExternalBackupsChanged() }
        )
    }

    val stopInFlight: StateFlow<Boolean> get() = serverLifecycleDelegate.stopInFlight
    val forceStopInFlight: StateFlow<Boolean> get() = serverLifecycleDelegate.forceStopInFlight

    fun startServer() = serverLifecycleDelegate.startServer()

    fun stopServer() = serverLifecycleDelegate.stopServer()

    fun forceStopServer() = serverLifecycleDelegate.forceStopServer()

    /** 优雅重启服务端（停服等待退出后再启动，供优化包安装或模组更新后一键生效） */
    fun restartServer() {
        viewModelScope.launch {
            if (serverState.value.isRunning) {
                stopServer()
                var waited = 0
                while (serverState.value.isRunning && waited < 30_000) {
                    kotlinx.coroutines.delay(500L)
                    waited += 500
                }
            }
            if (!serverState.value.isRunning) {
                pluginDownloadsDelegate.dismissModsRestartHint()
                startServer()
            } else {
                _errorFlow.tryEmit("等待服务端停止超时，请手动重启")
            }
        }
    }

    // ── 内网穿透 ──────────────────────────────────────────────
    //
    // FRP 与 STUN 是两条相互独立的通道（见 TunnelLane）：各自启停、可同时运行。
    // 因此这里没有「统一的一键启动」，而是四条分开的入口。

    // ── FRP 配置（可保存多份，同一平台也可存多个令牌） ────────

    private val tunnelControlsDelegate by lazy {
        TunnelControlsDelegate(
            app = app,
            scope = viewModelScope,
            config = config,
            isBootstrapped = isBootstrapped,
            tunnelManager = tunnelManager,
            updateConfig = ::updateConfig,
            refreshServerPropertiesNow = ::refreshServerPropertiesNow,
            realServerPort = ::realServerPort,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    /** 新增或就地更新一份 FRP 配置（按 id 判定是新增还是编辑）。 */
    fun saveFrpProfile(profile: FrpProfile) = tunnelControlsDelegate.saveFrpProfile(profile)

    /** 删除一份 FRP 配置；删的正好是当前配置时自动切到剩下的第一份。 */
    fun deleteFrpProfile(id: String) = tunnelControlsDelegate.deleteFrpProfile(id)

    /** 切换当前 FRP 配置。 */
    fun setActiveFrpProfile(id: String) = tunnelControlsDelegate.setActiveFrpProfile(id)

    /** 当前生效的 FRP 配置；列表为空时返回 null。 */
    fun activeFrpProfile(): FrpProfile? = tunnelControlsDelegate.activeFrpProfile()

    // ── 启停 ─────────────────────────────────────────────────

    fun startFrp() = tunnelControlsDelegate.startFrp()

    fun startFrpProfile(profileId: String) = tunnelControlsDelegate.startFrpProfile(profileId)

    fun stopFrpProfile(profileId: String) = tunnelControlsDelegate.stopFrpProfile(profileId)

    fun stopFrp() = tunnelControlsDelegate.stopFrp()

    fun startPlayit() = tunnelControlsDelegate.startPlayit()

    fun stopPlayit() = tunnelControlsDelegate.stopPlayit()

    fun hasPlayitSavedSecret(): Boolean = tunnelControlsDelegate.hasPlayitSavedSecret()

    fun isPlayitBinaryAvailable(): Boolean = tunnelControlsDelegate.isPlayitBinaryAvailable()

    fun clearPlayitSecret() = tunnelControlsDelegate.clearPlayitSecret()

    fun stopAllTunnels() = tunnelControlsDelegate.stopAllTunnels()

    fun startStun() = tunnelControlsDelegate.startStun()

    fun stopStun() = tunnelControlsDelegate.stopStun()

    // ── EasyTier 组网 ────────────────────────────────────────
    //
    // 与 FRP / STUN 的区别全在「谁掌握角色」上：那两条是「把本机端口暴露到公网」，
    // 玩家用公网地址进；EasyTier 是把服务器和玩家拉进同一个虚拟局域网，
    // 玩家用**局域网地址**进。所以这里没有「公网地址」的概念，
    // 取而代之的是「本机虚拟 IP」——永远同一台网络下同一个地址。

    /** EasyTier 通道的实时状态（网络页组网卡片订阅）。 */
    val easyTierState: StateFlow<TunnelState> = tunnelManager.easyTierState

    /**
     * 引擎是否可用。未下载时为 false —— UI 据此禁用并给出下载指引。
     * 下载完成后再次调用即返回 true（引擎是延迟加载的）。
     */
    val easyTierAvailable: Boolean get() = tunnelControlsDelegate.easyTierAvailable

    /** 引擎文件是否已下载到本地（与"能否加载"是两回事：加载还依赖首次使用）。 */
    val easyTierEngineInstalled: Boolean get() = easyTierEngineDelegate.easyTierEngineInstalled

    /** 补齐组网身份：已有网络名和密钥不覆盖。 */
    fun ensureEasyTierIdentity() = tunnelControlsDelegate.ensureEasyTierIdentity()

    /** 换一套网络密钥。 */
    fun regenerateEasyTierSecret() = tunnelControlsDelegate.regenerateEasyTierSecret()

    /** 本机在虚拟网里的地址（`虚拟IP:转发端口`）。网络名为空时返回空串。 */
    fun easyTierAddress(): String = tunnelControlsDelegate.easyTierAddress()

    /** 给玩家的整段说明（人工阅读 / 复制发群）。 */
    fun easyTierShareText(): String = tunnelControlsDelegate.easyTierShareText()

    /** 给玩家用 EasyTier GUI 扫码或导入的标准 TOML 配置。 */
    fun easyTierJoinToml(): String = tunnelControlsDelegate.easyTierJoinToml()

    /** 给支持 `easytier://` 协议客户端扫码导入的压缩链接。 */
    fun easyTierShareUri(): String = tunnelControlsDelegate.easyTierShareUri()

    /** 复制 EasyTier 玩家加入配置（TOML）。 */
    fun copyEasyTierToml(context: android.content.Context) = tunnelControlsDelegate.copyEasyTierToml(context)

    /** 导出并分享 `.toml` 配置文件，供官方 easytier-gui 一键导入。 */
    fun shareEasyTierTomlFile(context: android.content.Context) = tunnelControlsDelegate.shareEasyTierTomlFile(context)

    fun startEasyTier() = tunnelControlsDelegate.startEasyTier()

    fun stopEasyTier() = tunnelControlsDelegate.stopEasyTier()

    /** 用户在系统 VPN 授权框上点了「拒绝」/直接返回。 */
    fun notifyEasyTierVpnDenied() = tunnelControlsDelegate.notifyEasyTierVpnDenied()
    fun notifyEasyTierVpnUnavailable() = tunnelControlsDelegate.notifyEasyTierVpnUnavailable()

    /** 复制给玩家的整段说明（组网卡片与引导页共用）。 */
    fun copyEasyTierGuide(context: android.content.Context) = tunnelControlsDelegate.copyEasyTierGuide(context)

    /** 复制任意公网地址（FRP 与 STUN 卡片各自传入自己那条通道的地址）。 */
    fun copyPublicUrl(context: android.content.Context, url: String) = tunnelControlsDelegate.copyPublicUrl(context, url)

    private val serverCommandDelegate by lazy {
        ServerCommandDelegate(
            app = app,
            scope = viewModelScope,
            config = config,
            controller = controller,
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    fun sendCommand(line: String) = serverCommandDelegate.sendCommand(line)

    /** 保存世界；基岩版按核心定义发送完整的保存命令序列。 */
    fun saveWorld() = serverCommandDelegate.saveWorld()

    // ── 插件管理（新版） ──────────────────────────────────────────

    /** 插件下载进度（结构复用 DownloadProgress） */
    data class PluginDownloadProgress(
        val pluginId: String,
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = -1L,
        val speedBytesPerSec: Long = 0L
    ) {
        val percent: Int
            get() = if (totalBytes > 0) ((downloadedBytes * 100) / totalBytes).toInt().coerceIn(0, 100) else 0
        val speedText: String
            get() = when {
                speedBytesPerSec <= 0 -> "—"
                speedBytesPerSec >= 1024 * 1024 ->
                    String.format(java.util.Locale.US, "%.2f MB/s", speedBytesPerSec / (1024.0 * 1024.0))
                speedBytesPerSec >= 1024 ->
                    String.format(java.util.Locale.US, "%.1f KB/s", speedBytesPerSec / 1024.0)
                else -> "$speedBytesPerSec B/s"
            }
    }

    /** 精选插件库（直接暴露给 UI） */
    val curatedPlugins: List<PluginManager.CuratedPlugin>
        get() = pluginManager.curatedPlugins

    private val pluginManagementDelegate by lazy {
        PluginManagementDelegate(
            app = app,
            scope = viewModelScope,
            pluginManager = pluginManager,
            activeDirName = ::activeDirName,
            serverDirFor = repo.termuxRuntime::serverDirFor,
            requireServerStopped = ::requireServerStopped,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    /** 真实已安装插件列表 */
    val installedPlugins: StateFlow<List<PluginManager.InstalledPlugin>> get() = pluginManagementDelegate.installedPlugins

    private val modsDelegate by lazy {
        ModsDelegate(
            app = app,
            scope = viewModelScope,
            pluginManager = pluginManager,
            activeDirName = ::activeDirName,
            requireServerStopped = ::requireServerStopped,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    /** 真实已安装模组列表 */
    val mods: StateFlow<List<PluginManager.ModEntry>> get() = modsDelegate.mods

    val curatedMods: List<PluginManager.CuratedMod> get() = modsDelegate.curatedMods

    private val pluginDownloadsDelegate by lazy {
        PluginDownloadsDelegate(
            app = app,
            scope = viewModelScope,
            pluginManager = pluginManager,
            activeDirName = ::activeDirName,
            currentModrinthLoader = {
                modrinthLoader(activeInstalledCore(config.value)?.core ?: config.value.selectedCore)
            },
            refreshMods = ::refreshMods,
            refreshInstalledPlugins = ::refreshInstalledPlugins,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    /** 当前正在下载的插件 id → 进度 */
    val pluginDownloadProgress: StateFlow<Map<String, PluginDownloadProgress>> get() = pluginDownloadsDelegate.pluginDownloadProgress

    /** 手机优化包当前安装进度 */
    val optPackProgress: StateFlow<PluginManager.OptPackInstallProgress?> get() = pluginDownloadsDelegate.optPackProgress

    /** 手机优化包最近一次安装明细 */
    val optPackLastResult: StateFlow<List<PluginManager.OptPackItemResult>?> get() = pluginDownloadsDelegate.optPackLastResult

    /** 模组/插件变更后需要重启服务端生效 */
    val modsNeedRestart: StateFlow<Boolean> get() = pluginDownloadsDelegate.modsNeedRestart

    fun installMobileOptPack(
        mcVersion: String,
        selectedSlugs: List<String> = PluginManager.MOBILE_OPT_PACK_MODS.map { it.slug }
    ) = pluginDownloadsDelegate.installMobileOptPack(mcVersion, selectedSlugs)

    fun retryFailedOptPackItems(mcVersion: String) = pluginDownloadsDelegate.retryFailedOptPackItems(mcVersion)

    fun clearOptPackResult() = pluginDownloadsDelegate.clearOptPackResult()

    fun dismissModsRestartHint() = pluginDownloadsDelegate.dismissModsRestartHint()

    /** 是否有任意插件正在下载 */
    val isPluginDownloading: StateFlow<Boolean> get() = pluginDownloadsDelegate.isPluginDownloading

    /** 扫描当前核心的 plugins 目录 */
    fun refreshInstalledPlugins() = pluginManagementDelegate.refreshInstalledPlugins()

    // ── 模组管理 ──────────────────────────────────────────────────

    /** 扫描当前核心的 mods 目录 */
    fun refreshMods() = modsDelegate.refreshMods()

    /** 切换模组启用状态 */
    fun toggleModEnabled(fileName: String) = modsDelegate.toggleModEnabled(fileName)

    /** 删除模组 */
    fun deleteMod(fileName: String) = modsDelegate.deleteMod(fileName)

    /** 从本地 Uri 上传模组 */
    fun installModFromUri(uri: Uri) = modsDelegate.installModFromUri(uri)

    /** 从精选库下载安装模组（GitHub 动态解析最新版本） */
    fun installCuratedMod(mod: PluginManager.CuratedMod) = modsDelegate.installCuratedMod(mod)

    /** 当前核心的 mods 目录路径 */
    fun currentModsPath(): String? = modsDelegate.currentModsPath()

    // ── Modrinth 模组获取 ────────────────────────────────────────

    private val modrinthDiscoveryDelegate by lazy {
        ModrinthDiscoveryDelegate(
            scope = viewModelScope,
            pluginManager = pluginManager,
            currentServerVersion = ::currentServerVersion,
            reportMessage = { _messageFlow.tryEmit(str(it)) }
        )
    }

    val modrinthResults: StateFlow<List<PluginManager.ModrinthHit>> get() = modrinthDiscoveryDelegate.modrinthResults

    /** Modrinth 全部可用加载器 */
    val modrinthLoaders: StateFlow<List<String>> get() = modrinthDiscoveryDelegate.modrinthLoaders

    /** Modrinth 支持的 MC 游戏版本（供版本筛选下拉） */
    val modrinthGameVersions: StateFlow<List<String>> get() = modrinthDiscoveryDelegate.modrinthGameVersions

    /** 模组筛选选中的游戏版本（默认当前服务器版本） */
    val selectedModVersion: StateFlow<String> get() = modrinthDiscoveryDelegate.selectedModVersion

    /** 加载 Modrinth 可用加载器列表（仅保留模组专用加载器，与插件池完全隔离） */
    fun loadModrinthLoaders() = modrinthDiscoveryDelegate.loadModrinthLoaders()

    /** 加载 Modrinth 游戏版本列表；默认选中当前服务器版本 */
    fun loadModrinthGameVersions() = modrinthDiscoveryDelegate.loadModrinthGameVersions()

    /** 切换模组筛选的 MC 版本 */
    fun setSelectedModVersion(v: String) = modrinthDiscoveryDelegate.setSelectedModVersion(v)

    val isLoadingMoreMods: StateFlow<Boolean> get() = modrinthDiscoveryDelegate.isLoadingMoreMods

    /** 搜索 Modrinth 模组（多加载器 + 版本筛选 + 排序） */
    fun searchModrinthMods(query: String, loaders: List<String>, sort: String, mcVersion: String) =
        modrinthDiscoveryDelegate.searchModrinthMods(query, loaders, sort, mcVersion)

    /** 分页加载更多 Modrinth 模组（追加到现有结果） */
    fun loadMoreModrinthMods() = modrinthDiscoveryDelegate.loadMoreModrinthMods()

    /** 当前激活核心的 MC 版本（用于版本匹配判断） */
    private fun currentServerVersion(): String {
        val cfg = config.value
        return activeInstalledCore(cfg)?.version ?: cfg.mcVersion
    }

    /** 检测已安装插件冲突（同名 / 同主类） */
    fun detectPluginConflicts(plugins: List<PluginManager.InstalledPlugin>): List<String> =
        pluginManager.detectPluginConflicts(plugins)

    /** 一键安装 Modrinth 模组（解析指定版本 release 直链并下载到 mods/） */
    fun installModrinthMod(hit: PluginManager.ModrinthHit, mcVersion: String) =
        pluginDownloadsDelegate.installModrinthMod(hit, mcVersion)

    // ── Modrinth 插件获取（插件页复用同一下载模块） ───────────────

    val pluginModrinthResults: StateFlow<List<PluginManager.ModrinthHit>> get() = modrinthDiscoveryDelegate.pluginModrinthResults

    val pluginModrinthLoaders: StateFlow<List<String>> get() = modrinthDiscoveryDelegate.pluginModrinthLoaders

    val selectedPluginVersion: StateFlow<String> get() = modrinthDiscoveryDelegate.selectedPluginVersion

    fun loadPluginModrinthLoaders() = modrinthDiscoveryDelegate.loadPluginModrinthLoaders()

    fun loadPluginModrinthVersions() = modrinthDiscoveryDelegate.loadPluginModrinthVersions()

    fun setSelectedPluginVersion(v: String) = modrinthDiscoveryDelegate.setSelectedPluginVersion(v)

    val isLoadingMorePlugins: StateFlow<Boolean> get() = modrinthDiscoveryDelegate.isLoadingMorePlugins

    /** 插件页搜索 Modrinth 插件（project_type=plugin，布局与模组页统一） */
    fun searchModrinthPlugin(query: String, loaders: List<String>, sort: String, mcVersion: String) =
        modrinthDiscoveryDelegate.searchModrinthPlugin(query, loaders, sort, mcVersion)

    /** 分页加载更多 Modrinth 插件（追加到现有结果） */
    fun loadMoreModrinthPlugin() = modrinthDiscoveryDelegate.loadMoreModrinthPlugin()

    /** 安装 Modrinth 插件到 plugins/ 目录 */
    fun installModrinthPlugin(hit: PluginManager.ModrinthHit, mcVersion: String) =
        pluginDownloadsDelegate.installModrinthPlugin(hit, mcVersion)

    /** 从精选库下载安装插件 */
    fun installCuratedPlugin(curated: PluginManager.CuratedPlugin) = pluginDownloadsDelegate.installCuratedPlugin(curated)

    /** 从本地 Uri 上传插件 */
    fun installPluginFromUri(uri: Uri) = pluginManagementDelegate.installPluginFromUri(uri)

    /** 删除插件 */
    fun deletePlugin(fileName: String, alsoRemoveDataDir: Boolean = false) =
        pluginManagementDelegate.deletePlugin(fileName, alsoRemoveDataDir)

    /** 切换插件启用/禁用 */
    fun togglePluginEnabled(fileName: String) = pluginManagementDelegate.togglePluginEnabled(fileName)

    /** 判断精选插件是否已安装（用于 UI 显示徽章） */
    fun isCuratedPluginInstalled(curated: PluginManager.CuratedPlugin): Boolean =
        pluginManagementDelegate.isCuratedPluginInstalled(curated)

    // ── 精选插件更新检测 ──

    private val curatedPluginUpdatesDelegate by lazy {
        CuratedPluginUpdatesDelegate(
            app = app,
            scope = viewModelScope,
            pluginManager = pluginManager,
            activeDirName = ::activeDirName,
            refreshMods = ::refreshMods,
            refreshInstalledPlugins = ::refreshInstalledPlugins,
            markNeedsRestart = { pluginDownloadsDelegate.markModsNeedRestart() },
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    /** 更新检测结果（key = curated.id） */
    val curatedUpdates: StateFlow<Map<String, PluginManager.CuratedUpdateInfo>> get() = curatedPluginUpdatesDelegate.curatedUpdates

    /** 是否正在检测更新 */
    val isCheckingUpdates: StateFlow<Boolean> get() = curatedPluginUpdatesDelegate.isCheckingUpdates

    /** 通用 Modrinth SHA-1 模组/插件更新检测结果（key = fileName） */
    val addonUpdates: StateFlow<Map<String, PluginManager.AddonUpdateItem>> get() = curatedPluginUpdatesDelegate.addonUpdates

    /** 正在更新中的模组/插件文件名集合 */
    val updatingAddons: StateFlow<Set<String>> get() = curatedPluginUpdatesDelegate.updatingAddons

    /** 批量更新进度 (当前序号, 总数) */
    val batchUpdateProgress: StateFlow<Pair<Int, Int>?> get() = curatedPluginUpdatesDelegate.batchUpdateProgress

    /** 最近一次更新批次（支持一键回滚） */
    val lastUpdateBatch: StateFlow<PluginManager.AddonBackupBatch?> get() = curatedPluginUpdatesDelegate.lastUpdateBatch

    /** 检测精选插件更新（5 分钟内有缓存不重复请求） */
    fun checkCuratedUpdates() = curatedPluginUpdatesDelegate.checkCuratedUpdates()

    /** 通过 SHA-1 检查已安装模组或插件的 Modrinth 更新 */
    fun checkAddonUpdates(
        kind: PluginManager.AddonTargetKind,
        mcVersion: String,
        loader: String,
        forceRefresh: Boolean = true
    ) = curatedPluginUpdatesDelegate.checkAddonUpdates(kind, mcVersion, loader, forceRefresh)

    /** 更新单个模组或插件（更新前备份旧文件） */
    fun updateSingleAddon(item: PluginManager.AddonUpdateItem) = curatedPluginUpdatesDelegate.updateSingleAddon(item)

    /** 批量更新全部或指定模组/插件 */
    fun updateAllAddons(kind: PluginManager.AddonTargetKind, selectedFileNames: Set<String>? = null) =
        curatedPluginUpdatesDelegate.updateAllAddons(kind, selectedFileNames)

    /** 一键回滚最近一次更新 */
    fun rollbackLastAddonUpdate() = curatedPluginUpdatesDelegate.rollbackLastAddonUpdate()

    /** 清空当前更新结果（核心切换时调用） */
    fun clearAddonUpdates() = curatedPluginUpdatesDelegate.clearAddonUpdates()

    /** 强制重新检测（清空缓存） */
    fun forceRecheckUpdates() = curatedPluginUpdatesDelegate.forceRecheckUpdates()

    // ── 自定义 URL 下载 ──

    /** 从自定义 URL 下载插件 */
    fun installPluginFromUrl(url: String, customFileName: String) =
        pluginDownloadsDelegate.installPluginFromUrl(url, customFileName)

    /** 判断自定义 URL 是否正在下载 */
    fun isCustomUrlDownloading(): Boolean = pluginDownloadsDelegate.isCustomUrlDownloading()

    /** 获取自定义 URL 下载进度（无则 null） */
    fun customUrlDownloadProgress(): PluginDownloadProgress? = pluginDownloadsDelegate.customUrlDownloadProgress()

    /** 获取当前核心的 plugins 目录路径（用于 UI 显示） */
    fun currentPluginsPath(): String? = pluginManagementDelegate.currentPluginsPath()


    /** 获取当前选用核心的 dirName，未选择时返回 null */
    private fun activeDirName(): String? = activeInstalledCore(config.value)?.dirName

    /** 当前核心是否 Paper（含分叉核心均支持 tps 指令）。 */
    private fun isActiveCorePaper(): Boolean =
        activeInstalledCore(config.value)?.core == ServerCore.Paper

    private val externalBackupsDelegate by lazy {
        ExternalBackupsDelegate(
            app = app,
            scope = viewModelScope,
            backupManager = backupManager,
            config = config,
            activeDirName = ::activeDirName,
            serversDir = { repo.termuxRuntime.serversDir },
            updateConfig = ::updateConfig,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    /** 外部备份列表变化版本号（新增/导入/删除/WebDAV拉回时递增，供备份页自动刷新） */
    val externalBackupsVersion: StateFlow<Long> get() = externalBackupsDelegate.externalBackupsVersion

    /** 预览当前核心下各自定义备份范围匹配的顶层文件/目录 */
    suspend fun inspectBackupScope(): BackupManager.ScopePreview? = externalBackupsDelegate.inspectBackupScope()

    /** 按自定义范围执行手动备份（运行中且开启自动存盘时先发送存盘指令） */
    suspend fun backupWithScope(
        scopes: Set<com.mineserve.mobile.data.BackupScopeItem>,
        sendSaveFirst: Boolean
    ): String? = externalBackupsDelegate.backupWithScope(
        scopes = scopes,
        beforeBackup = if (sendSaveFirst && serverState.value.isRunning) {
            {
                val core = activeInstalledCore(config.value)?.core
                val cmds = core?.consoleSaveCommands ?: listOf("save-all")
                for (c in cmds) {
                    sendCommand(c)
                    if (cmds.size > 1) kotlinx.coroutines.delay(600L)
                }
                kotlinx.coroutines.delay(1200L)
            }
        } else null
    )

    /** 局部安全合并还原自定义范围备份 */
    fun restoreCustomFromExternal(zipName: String) = externalBackupsDelegate.restoreCustomFromExternal(zipName)

    /** 创建 world 目录快照（zip 打包），返回快照文件路径或 null */
    suspend fun createSnapshot(): String? = externalBackupsDelegate.createSnapshot()

    /** 更新前备份存档（更新对话框「先备份存档」入口） */
    fun backupBeforeUpdate() = externalBackupsDelegate.backupBeforeUpdate()

    /** 外部备份整个世界（world+nether+end → 外部目录） */
    fun backupWorldToExternal() = externalBackupsDelegate.backupWorldToExternal()

    /** 外部备份整个服务器（world+核心+配置+插件 → 外部目录，文件名带核心类型） */
    fun backupServerToExternal() = externalBackupsDelegate.backupServerToExternal()

    // ── 外部备份导入/还原（含重名检测） ─────────────────────────────

    /** 服务器还原重名冲突（UI 弹框询问） */
    data class RestoreConflict(val zipName: String, val dirName: String)

    val restoreConflict: kotlinx.coroutines.flow.StateFlow<RestoreConflict?> get() = externalBackupsDelegate.restoreConflict

    /** 列出外部备份 zip（供备份页展示） */
    fun externalBackups(): List<java.io.File> = externalBackupsDelegate.externalBackups()

    fun externalBackupInfo(file: java.io.File): BackupManager.ExternalBackupInfo =
        externalBackupsDelegate.externalBackupInfo(file)

    /** 删除外部备份文件 */
    fun deleteExternalBackup(name: String) = externalBackupsDelegate.deleteExternalBackup(name)

    /** 从手机其他位置导入备份 zip 到外部备份目录（SAF 选择） */
    fun importBackupToExternal(uri: android.net.Uri) = externalBackupsDelegate.importBackupToExternal(uri)

    /** 重命名外部备份文件 */
    fun renameExternalBackup(oldName: String, newName: String) = externalBackupsDelegate.renameExternalBackup(oldName, newName)

    /** 校验外部备份 zip 完整性 */
    fun validateExternalBackup(name: String) = externalBackupsDelegate.validateExternalBackup(name)

    /** 从外部 zip 还原世界（zip 内 world/ 前缀） */
    fun restoreWorldFromExternal(zipName: String) = externalBackupsDelegate.restoreWorldFromExternal(zipName)

    /** 请求还原服务器：解析目标目录名与核心类型，存在同名则发冲突事件（UI 弹框） */
    fun requestRestoreServer(zipName: String) = externalBackupsDelegate.requestRestoreServer(zipName)

    /** 确认还原服务器（overwrite=true 覆盖同名） */
    fun confirmRestoreServer(overwrite: Boolean) = externalBackupsDelegate.confirmRestoreServer(overwrite)

    fun dismissRestoreConflict() = externalBackupsDelegate.dismissRestoreConflict()

    // ── 导入服务器（文件夹 / 压缩包 / JAR） ────────────────────────

    private val serverImportDelegate by lazy {
        ServerImportDelegate(
            app = app,
            scope = viewModelScope,
            serverImporter = ServerImporter(app, repo.termuxRuntime, controller),
            updateConfig = ::updateConfig,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    val isImportingServer: StateFlow<Boolean> get() = serverImportDelegate.isImportingServer

    val importProgress: StateFlow<Float?> get() = serverImportDelegate.importProgress

    val importProgressState: StateFlow<ServerImporter.ImportProgressState?>
        get() = serverImportDelegate.importProgressState

    /** 从外部存储文件夹（SAF tree）导入为新的服务器；displayName 为空时自动解析文件夹名 */
    fun importServerFromFolder(uri: android.net.Uri, displayName: String? = null) =
        serverImportDelegate.importServerFromFolder(uri, displayName)

    /** 从外部存储压缩包（zip/tar/tar.gz/tar.xz/tar.bz2/7z）导入为新的服务器；displayName 为空时自动解析 */
    fun importServerFromArchive(uri: android.net.Uri, displayName: String? = null) =
        serverImportDelegate.importServerFromArchive(uri, displayName)

    /** 从单个服务端 JAR 创建标准服务器目录后导入。 */
    fun importServerFromJar(uri: android.net.Uri, displayName: String? = null) =
        serverImportDelegate.importServerFromJar(uri, displayName)

    /** 为导入确认对话框预填名称：kind 为 folder / archive / jar */
    suspend fun proposeImportName(kind: String, uri: android.net.Uri): String? =
        serverImportDelegate.proposeImportName(kind, uri)


    // ── 备份恢复管理 ────────────────────────────────────────────────

    private val backupManager by lazy { BackupManager(repo.termuxRuntime) }

    private val snapshotsDelegate by lazy {
        SnapshotsDelegate(
            app = app,
            scope = viewModelScope,
            backupManager = backupManager,
            activeDirName = ::activeDirName,
            runtimeRoot = { repo.termuxRuntime.installer.rootDir },
            requireServerStopped = ::requireServerStopped,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    val snapshots: StateFlow<List<BackupManager.SnapshotInfo>> get() = snapshotsDelegate.snapshots

    /** 加载快照列表 */
    fun loadSnapshots() = snapshotsDelegate.loadSnapshots()

    /** 删除当前激活核心的世界文件夹（world / world_nether / world_the_end），不可恢复 */
    fun deleteWorldDirs() = worldDelegates.maintenance.deleteWorldDirs()

    /** 恢复快照（会先停止服务器） */
    fun restoreSnapshot(name: String) = snapshotsDelegate.restoreSnapshot(name)

    /** 导出快照 zip 到用户选择的 Uri（自定义导出路径） */
    fun exportSnapshotToUri(snapshotName: String, uri: android.net.Uri) = snapshotsDelegate.exportSnapshotToUri(snapshotName, uri)

    /** 删除快照 */
    fun deleteSnapshot(name: String) = snapshotsDelegate.deleteSnapshot(name)

    // ── server.properties 编辑 ─────────────────────────────────────

    private val propertiesManager = ServerPropertiesManager(repo.termuxRuntime)
    private val powerNukkitXConfigManager = PowerNukkitXConfigManager(repo.termuxRuntime)

    private val serverPropertiesDelegate by lazy {
        ServerPropertiesDelegate(
            app = app,
            scope = viewModelScope,
            config = config,
            propertiesManager = propertiesManager,
            powerNukkitXConfigManager = powerNukkitXConfigManager,
            activeDirName = ::activeDirName,
            requireServerStopped = ::requireServerStopped,
            updateLocalPort = { port -> updateConfig { it.copy(localPort = port) } },
            refreshLanIp = ::refreshLanIp,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    fun isPowerNukkitXActive(): Boolean = serverPropertiesDelegate.isPowerNukkitXActive()

    fun supportedServerPropertyKeys(): Set<String> = serverPropertiesDelegate.supportedServerPropertyKeys()

    val serverProperties: StateFlow<Map<String, String>> get() = serverPropertiesDelegate.serverProperties

    /**
     * 服务端真正监听的端口（端口真源）。
     *
     * 以服务端配置文件为准：Java 系取 `server.properties` 的 `server-port`，
     * PowerNukkitX 取 `pnx.yml` 的 `settings.port`（见 [loadServerProperties]）。
     * 配置文件尚未生成时退回 [McConfig.localPort]。
     *
     * 地址栏、复制地址、诊断检查都读这里，不再直接读 [McConfig.localPort] ——
     * 后者可能停在旧值（历史上「配置 25562、显示 19132」就是这么来的）。
     */
    val serverPort: StateFlow<Int> = serverPropertiesDelegate.serverPort

    private fun realServerPort(): Int = serverPropertiesDelegate.realServerPort()

    /**
     * 配置文件当前是否已生成（服务端首次启动后才会由服务端写出）。
     *
     * null 表示尚未检测完成，UI 应展示加载态而非误判为"未生成"。
     */
    val serverPropertiesExist: StateFlow<Boolean?> get() = serverPropertiesDelegate.serverPropertiesExist

    /**
     * 加载 server.properties，并同步更新配置文件是否已生成的状态。
     *
     * 「发出去就不管」；需要**读完再取端口**的调用方用 [refreshServerPropertiesNow]。
     */
    fun loadServerProperties() = serverPropertiesDelegate.loadServerProperties()

    private suspend fun refreshServerPropertiesNow() = serverPropertiesDelegate.refreshServerPropertiesNow()

    /** 保存 server.properties */
    fun saveServerProperties(props: Map<String, String>) = serverPropertiesDelegate.saveServerProperties(props)

    // ── 玩家管理 ────────────────────────────────────────────────────

    // 注意：playerManager 等属性被 init 中启动的协程（IO 线程）访问，
    // 声明位置在 init 之后，必须用 lazy 延迟初始化，避免构造函数未完成时读到 null
    private val playerManager: PlayerManager by lazy { PlayerManager(repo.termuxRuntime) }

    private val playerListsDelegate by lazy {
        PlayerListsDelegate(
            app = app,
            scope = viewModelScope,
            playerManager = playerManager,
            propertiesManager = propertiesManager,
            powerNukkitXConfigManager = powerNukkitXConfigManager,
            activeDirName = ::activeDirName,
            isBdsActive = { activeBdsCore() != null },
            isPowerNukkitXActive = ::isPowerNukkitXActive,
            onlinePlayerNames = { playerPresenceDelegate.onlinePlayerNames.value },
            serverProperties = { serverProperties.value },
            setWhitelistProperty = { key, enabled -> serverPropertiesDelegate.setWhitelistProperty(key, enabled) },
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    val ops: StateFlow<List<PlayerManager.OpEntry>> get() = playerListsDelegate.ops

    val whitelist: StateFlow<List<PlayerManager.WhitelistEntry>> get() = playerListsDelegate.whitelist

    val bannedPlayers: StateFlow<List<PlayerManager.BannedEntry>> get() = playerListsDelegate.bannedPlayers

    /** 白名单开关状态（由 server.properties 的 white-list 控制） */
    val whitelistEnabled: StateFlow<Boolean> get() = playerListsDelegate.whitelistEnabled

    /** 当前 server.properties 配置的默认 OP 等级（null 表示未配置，使用 MC 默认 4） */
    val defaultOpLevel: StateFlow<Int?> get() = playerListsDelegate.defaultOpLevel

    /** 在线玩家名单与进出服计数 */
    private val playerPresenceDelegate by lazy {
        PlayerPresenceDelegate(
            updateOnlinePlayerCount = { joined ->
                repo.updateServerState {
                    it.copy(onlinePlayers = (it.onlinePlayers + if (joined) 1 else -1).coerceAtLeast(0))
                }
            },
            isServerRunning = repo.termuxRuntime::isMcRunning,
            requestOnlineList = { playerManager.requestOnlineList() }
        )
    }
    val onlinePlayerNames: StateFlow<List<String>> get() = playerPresenceDelegate.onlinePlayerNames

    /** 玩家进服/离服历史记录（最新在前，上限 500 条），持久化到 app 私有目录 */
    @Serializable
    data class PlayerHistoryEntry(
        val player: String,
        val event: String,
        val time: String,
        val sessionStart: Long? = null,
        val sessionEnd: Long? = null,
        val interrupted: Boolean = false
    )
    data class PlayerActivitySummary(
        val player: String,
        val sessions: Int,
        val totalSeconds: Long,
        val active: Boolean,
        val lastJoinTime: String? = null,
        val lastLeaveTime: String? = null,
        val lastExitReason: String? = null
    )

    private val playerHistoryDelegate by lazy {
        PlayerHistoryDelegate(
            app = app,
            scope = viewModelScope,
            activeDirName = ::activeDirName,
            timeNow = ::timeNow,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    val playerHistory: StateFlow<List<PlayerHistoryEntry>> get() = playerHistoryDelegate.playerHistory

    private fun loadPlayerHistory() = playerHistoryDelegate.loadPlayerHistory()

    private fun recordPlayerEvent(player: String, event: String) = playerHistoryDelegate.recordPlayerEvent(player, event)

    fun playerActivitySummaries(): List<PlayerActivitySummary> = playerHistoryDelegate.playerActivitySummaries()

    fun interruptPlayerSessions() = playerHistoryDelegate.interruptPlayerSessions()

    fun clearPlayerHistory() = playerHistoryDelegate.clearPlayerHistory()

    fun exportPlayerHistory(uri: android.net.Uri) = playerHistoryDelegate.exportPlayerHistory(uri)

    private fun timeNow(): String =
        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
            .format(java.util.Date())

    /**
     * 玩家上线/下线的**唯一**入口：改名单 + 同步 `onlinePlayers` 计数。
     *
     * 计数只在名单真的变化时才增减，两条链路永远同源 —— 分开写会让横幅人数
     * （`serverState.onlinePlayers`）与「在线 N」（名单 size）分叉，出现
     * 「2 人在线」但列表只有一行的矛盾显示。判定也靠 [PlayerNames] 的等价关系
     * （前缀 + 忽略大小写），别在这里另写一套 `equals`。
     *
     * @return 名单是否真的变化（重复进服行、玩家本不在名单、同名跨平台无法判断删谁 → false）
     */
    private fun setPlayerOnline(name: String, joined: Boolean): Boolean =
        playerPresenceDelegate.setPlayerOnline(name, joined)

    data class TextEditorFile(
        val path: String,
        val name: String,
        val content: String,
        val readOnly: Boolean = false,
        val truncated: Boolean = false,
        val isCompressed: Boolean = false,
        val originalBytes: Long = 0L
    )
    private val textEditorDelegate by lazy {
        TextEditorDelegate(
            app = app,
            scope = viewModelScope,
            fileManagerRoot = { fileManagerRoot },
            refreshFiles = ::refreshFiles,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }
    val textEditorFile: StateFlow<TextEditorFile?> get() = textEditorDelegate.textEditorFile

    fun openTextFile(file: java.io.File) = textEditorDelegate.openTextFile(file)
    fun closeTextFile() = textEditorDelegate.closeTextFile()
    fun saveTextFile(path: String, text: String) = textEditorDelegate.saveTextFile(path, text)
    fun canEditTextFile(file: java.io.File) = textEditorDelegate.canEditTextFile(file)

    /** 请求在线玩家列表（发送 list 命令，结果通过日志解析全量校正名单） */
    fun refreshOnlinePlayers() = playerPresenceDelegate.refreshOnlinePlayers()

    /** 刷新玩家数据（OP/白名单/封禁列表） */
    fun refreshPlayers() = playerListsDelegate.refreshPlayers()

    fun opPlayer(name: String) = playerListsDelegate.opPlayer(name)

    /** 设置 OP 并指定等级（1-4）。手动指定等级需重启服务器才生效到权限系统。 */
    fun opPlayerWithLevel(name: String, level: Int) = playerListsDelegate.opPlayerWithLevel(name, level)

    fun deopPlayer(name: String) = playerListsDelegate.deopPlayer(name)

    fun whitelistAdd(name: String) = playerListsDelegate.whitelistAdd(name)

    fun whitelistRemove(name: String) = playerListsDelegate.whitelistRemove(name)

    /** 切换白名单开关 */
    fun toggleWhitelist(enabled: Boolean) = playerListsDelegate.toggleWhitelist(enabled)

    fun kickPlayer(name: String, reason: String = "") = playerListsDelegate.kickPlayer(name, reason)

    fun banPlayer(name: String, reason: String = "Banned by admin") = playerListsDelegate.banPlayer(name, reason)

    /** 限时封禁 */
    fun tempBanPlayer(name: String, duration: String, reason: String = "") = playerListsDelegate.tempBanPlayer(name, duration, reason)

    fun pardonPlayer(name: String) = playerListsDelegate.pardonPlayer(name)

    /** 请求在线玩家列表（发送 list 命令） */
    fun requestOnlinePlayers() = playerListsDelegate.requestOnlinePlayers()

    /** 设置玩家游戏模式 */
    fun setGameMode(name: String, mode: Int) = playerListsDelegate.setGameMode(name, mode)

    /** 给玩家经验 */
    fun giveXp(name: String, amount: Int) = playerListsDelegate.giveXp(name, amount)

    // ── 世界（存档）管理 ────────────────────────────────────────────

    private val worldDelegates by lazy {
        WorldDelegateGraph(
            app = app,
            scope = viewModelScope,
            config = config,
            serverState = serverState,
            termuxRuntime = repo.termuxRuntime,
            activeDirName = ::activeDirName,
            requireServerStopped = ::requireServerStopped,
            exportPathToUri = ::exportPathToUri,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    /**
     * 世界目录相关操作的前置校验：服务端运行中时不允许碰存档目录。
     *
     * 运行中删改世界目录会得到部分删除的存档或损坏的 level.dat，而且不可逆；
     * 读取（导出）也会打出撕裂的快照，正好让「出事后用来恢复的备份」失去价值。
     *
     * @return true 表示可以继续执行
     */
    private fun requireServerStopped(action: String): Boolean {
        if (!repo.serverState.value.isRunning) return true
        _errorFlow.tryEmit("请先停止服务端，再$action")
        return false
    }

    val worlds: StateFlow<List<Worlds.WorldInfo>> get() = worldDelegates.list.worlds

    val worldsLoading: StateFlow<Boolean> get() = worldDelegates.list.worldsLoading

    /** 当前 level-name 指向的世界名（可能尚未生成对应目录）。 */
    val activeWorldName: StateFlow<String> get() = worldDelegates.list.activeWorldName

    /** 当前世界的基岩版元信息（种子 / 生成类型）；Java 系或还没生成时为 null。 */
    val activeWorldMeta: StateFlow<WorldManager.BedrockMeta?> get() = worldDelegates.list.activeWorldMeta

    /** 当前世界的 Java 版元信息（种子 / 生成类型 / 难度 / 数据包数）；基岩系为 null。 */
    val activeJavaWorldMeta: StateFlow<JavaWorlds.Meta?> get() = worldDelegates.list.activeJavaWorldMeta

    /**
     * 当前世界的「建世界时的要求」（种子原文 + 生成方式）。
     *
     * 与 [activeWorldMeta] / [activeJavaWorldMeta] 的分工：那两个是**世界真实状态**，
     * 这个是**用户当时的选择**。世界还没生成时只有后者有值，UI 必须分开展示，
     * 否则就会出现「种子：尚未生成 / 生成类型：未知」这种什么都没说的组合。
     */
    val activeWorldPlan: StateFlow<WorldGenLedger.Record?> get() = worldDelegates.list.activeWorldPlan

    /** 当前核心类型（UI 靠它决定显示基岩版还是 Java 版的世界/附加包界面）。 */
    val activeCore: StateFlow<ServerCore?> get() = worldDelegates.list.activeCore

    /** 当前核心是否 Java 版（非 BDS / PNX / PocketMine / Allay）。 */
    fun isJavaCore(): Boolean = worldDelegates.list.isJavaCore()

    /** 加载世界列表（含各世界占用大小）。大小统计较慢，放在 IO 线程。 */
    fun loadWorlds() = worldDelegates.list.loadWorlds()

    /** 切换当前使用的世界（写入 level-name）。 */
    fun setActiveWorld(name: String) = worldDelegates.list.setActiveWorld(name)

    /** 清空 level-seed，让服务端下次生成地图时使用随机种子。 */
    fun clearWorldSeed() = worldDelegates.creation.clearWorldSeed()

    /** 新建一个世界（基岩版）。 */
    fun createWorld(
        name: String,
        seed: String,
        generator: BdsWorldGen.Generator = BdsWorldGen.Generator.NORMAL,
        layers: List<BdsWorldGen.Layer> = BdsWorldGen.DEFAULT_FLAT
    ) = worldDelegates.creation.createWorld(name, seed, generator, layers)

    /** 文本种子会被 BDS 存成这个整数；空输入返回 null（随机）。 */
    fun previewSeed(raw: String): Long? = worldDelegates.worldManager.resolveSeed(raw)

    /** 把用户输入的层配置解析成层列表；格式错误返回 null。 */
    fun previewLayers(text: String): List<BdsWorldGen.Layer>? = parsePreviewLayers(text)

    // ── Java 版：世界 / 数据包 / 资源包 ─────────────────────────

    val javaDataPacks: StateFlow<List<JavaWorlds.DataPack>> get() = worldDelegates.javaAddons.javaDataPacks

    val javaAddonsLoading: StateFlow<Boolean> get() = worldDelegates.javaAddons.javaAddonsLoading

    /** 资源包配置（Java 侧单包模型）；基岩系或读不到时为 null。 */
    val resourcePack: StateFlow<JavaResourcePack.Config?> get() = worldDelegates.javaAddons.resourcePack

    /** 资源包配置的静态校验问题（空 = 没有明显问题）。 */
    val resourcePackIssues: StateFlow<List<String>> get() = worldDelegates.javaAddons.resourcePackIssues

    /** 当前世界可单独重置的维度。 */
    val javaDimensions: StateFlow<List<JavaWorlds.DimensionDir>> get() = worldDelegates.list.javaDimensions

    /** 只刷新「维度」这一块（数据包 / 资源包不动）。 */
    fun refreshJavaDimensions() = worldDelegates.javaAddons.refreshJavaDimensions()

    /** 读 Java 侧的世界附加内容（数据包 + 资源包 + 维度）。 */
    fun loadJavaAddons() = worldDelegates.javaAddons.loadJavaAddons()

    /**
     * 新建 Java 版世界：只写 `server.properties` 的四个键，服务端下次启动生成。
     *
     * 生成参数只对新世界生效，已有世界改它们无效（实测 1.20.4 / 26.3 一致）。
     */
    fun createJavaWorld(
        name: String,
        seed: String,
        type: JavaWorldGen.LevelType,
        layers: List<BdsWorldGen.Layer>,
        biome: String
    ) = worldDelegates.creation.createJavaWorld(name, seed, type, layers, biome)

    /** 启用 / 停用一个世界级数据包（改 `level.dat:DataPacks`）。 */
    fun setJavaDataPackEnabled(pack: JavaWorlds.DataPack, enabled: Boolean) =
        worldDelegates.javaAddons.setJavaDataPackEnabled(pack, enabled)

    /** 从系统选择器导入数据包 zip（拷进 `world/datapacks/`）。 */
    fun importJavaDataPackFromUri(uri: Uri, displayName: String) =
        worldDelegates.javaAddons.importJavaDataPackFromUri(uri, displayName)

    /** 保存资源包配置（URL / SHA-1 / ID / 提示语 / 是否强制）。 */
    fun saveResourcePack(config: JavaResourcePack.Config) = worldDelegates.javaAddons.saveResourcePack(config)

    /** 从用户选的文件算 SHA-1 并填进资源包配置。 */
    fun fillResourcePackSha1(uri: Uri) = worldDelegates.javaAddons.fillResourcePackSha1(uri)

    /** 重命名世界（目录 + level.dat 的 LevelName 一起改）。 */
    fun renameWorld(worldName: String, newName: String) = worldDelegates.maintenance.renameWorld(worldName, newName)

    /** 只重置一个维度（下界 / 末地），先备份。 */
    fun resetDimension(worldName: String, key: String) = worldDelegates.maintenance.resetDimension(worldName, key)

    // ── 附加包（行为包 / 资源包） ────────────────────────────────

    val addons: StateFlow<BdsPacks.Scan?> get() = worldDelegates.bdsAddons.addons

    val addonsLoading: StateFlow<Boolean> get() = worldDelegates.bdsAddons.addonsLoading

    /**
     * `texturepack-required` 的当前值；null = 当前核心不支持（PNX 走 pnx.yml）。
     *
     * 它是 `server.properties` 里唯一与资源包有关的键，语义是"进服前必须下载本服登记的
     * 全部资源包"。UI 上必须与资源包清单一起看：开着它却一个资源包都没登记，等于什么都没做。
     */
    val texturePackRequired: StateFlow<Boolean?> get() = worldDelegates.bdsAddons.texturePackRequired

    /** 重新扫描附加包。 */
    fun loadAddons() = worldDelegates.bdsAddons.loadAddons()

    /** 启用 / 停用某个包：只改当前世界的 `world_*_packs.json`。 */
    fun setAddonEnabled(pack: BdsPacks.Pack, enabled: Boolean) = worldDelegates.bdsAddons.setAddonEnabled(pack, enabled)

    /** 切换「强制客户端下载资源包」（`texturepack-required`）。 */
    fun setTexturePackRequired(required: Boolean) = worldDelegates.bdsAddons.setTexturePackRequired(required)

    /** 安装包目录中的压缩包（`.mcpack` / `.mcaddon`）。 */
    fun installAddonArchive(archive: BdsPacks.Archive) = worldDelegates.bdsAddons.installAddonArchive(archive)

    /** 从系统文件选择器导入 `.mcpack` / `.mcaddon`。 */
    fun importAddonFromUri(uri: Uri, displayName: String) = worldDelegates.bdsAddons.importAddonFromUri(uri, displayName)

    /**
     * 世界导出的前置检查，**必须在拉起系统保存框之前调用**。
     *
     * 旧流程是先 `CreateDocument` 让用户挑位置（系统立刻建出一个空文件），
     * 到 ViewModel 里才检查运行状态 → 被拒绝时那个 0 字节的 zip 已经留在
     * 用户选的目录里了（实测 `/sdcard/Download/世界_t1.zip` 0 B）。
     */
    fun canExportWorldNow(): Boolean = requireServerStopped("导出世界")

    /** 导出世界到用户选择的位置（先打包到导出目录，再复制到 SAF 目标）。 */
    fun exportWorldToUri(worldName: String, uri: Uri) = worldDelegates.transfer.exportWorldToUri(worldName, uri)

    /** 从用户选择的压缩包导入世界。 */
    fun importWorldFromUri(uri: Uri, preferredName: String) = worldDelegates.transfer.importWorldFromUri(uri, preferredName)

    /** 重置世界：先自动导出一份安全备份，再删除目录，让服务端下次启动重新生成。 */
    fun resetWorld(worldName: String) = worldDelegates.maintenance.resetWorld(worldName)

    val chunkOptimizeState: StateFlow<com.mineserve.mobile.ui.vm.ChunkOptimizeUiState>
        get() = worldDelegates.maintenance.chunkOptimizeState

    fun previewChunkOptimize(worldName: String, thresholdTicks: Long) =
        worldDelegates.maintenance.previewChunkOptimize(worldName, thresholdTicks)

    fun executeChunkOptimize(worldName: String, thresholdTicks: Long, backupFirst: Boolean) =
        worldDelegates.maintenance.executeChunkOptimize(worldName, thresholdTicks, backupFirst)

    fun clearChunkOptimizeState() = worldDelegates.maintenance.clearChunkOptimizeState()

    // ── 崩溃报告 ────────────────────────────────────────────────────

    private val crashReportManager by lazy { CrashReportManager(repo.termuxRuntime) }

    private val crashReportingDelegates by lazy {
        CrashReportingDelegateGraph(
            app = app,
            scope = viewModelScope,
            config = config,
            crashReportManager = crashReportManager,
            termuxRuntime = repo.termuxRuntime,
            timeNow = ::timeNow,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    val crashReports: StateFlow<List<CrashReportManager.CrashReport>> get() = crashReportingDelegates.files.crashReports

    /** 加载崩溃报告列表 */
    fun loadCrashReports() = crashReportingDelegates.files.loadCrashReports()

    /** 当前查看的崩溃报告全文（供 UI 展示） */
    val currentCrashContent: StateFlow<String?> get() = crashReportingDelegates.details.currentCrashContent
    val currentCrashAnalysis: StateFlow<CrashReportAnalyzer.Analysis?> get() = crashReportingDelegates.details.currentCrashAnalysis

    /** 结构化报告（分析页主数据源）；生成失败时为 null，UI 退回纯规则归因 */
    val currentCrashInsight: StateFlow<CrashInsight?> get() = crashReportingDelegates.details.currentCrashInsight

    private val trustStoreRepairDelegate by lazy {
        TrustStoreRepairDelegate(
            scope = viewModelScope,
            config = config,
            termuxRuntime = repo.termuxRuntime,
            refreshJava = ::refreshJava
        )
    }

    /** 崩溃弹窗「一键修复证书库」的进度与结果（弹窗内就地展示）。 */
    val trustStoreRepair: StateFlow<TrustStoreRepairUi> get() = trustStoreRepairDelegate.trustStoreRepair

    /** 本次启动的日志视图（关键日志 / 全部日志）；与报告 sidecar 一一对应 */
    val currentCrashLog: StateFlow<CrashLogView?> get() = crashReportingDelegates.details.currentCrashLog

    /** 是否正在重新分析当前崩溃报告 */
    val isAnalyzingCrash: StateFlow<Boolean> get() = crashReportingDelegates.details.isAnalyzingCrash

    /** 使用最新规则表与在线知识库重新分析当前崩溃报告 */
    fun reanalyzeCurrentCrash() = crashReportingDelegates.details.reanalyzeCurrentCrash()

    /** Shows a structured report when validation fails before a process can create its own crash file. */
    private fun showStartupFailureReport(error: Throwable) = crashReportingDelegates.details.showStartupFailureReport(error)

    private fun showStartupFailureReport(failure: McServerController.StartupFailure) =
        crashReportingDelegates.details.showStartupFailureReport(failure)

    /** 读取崩溃报告全文。 */
    fun readCrashReport(fileName: String) = crashReportingDelegates.details.readCrashReport(fileName)

    /** 用户反馈：回写 L2 案例库，让后续相似崩溃的建议更准。 */
    fun recordCrashFeedback(resolved: Boolean) = crashReportingDelegates.details.recordCrashFeedback(resolved)

    /**
     * 崩溃弹窗里的「一键修复」：重装当前 Java + ca-certificates，必要时用本机证书包
     * 原地重建 cacerts。修复期间弹窗保持打开，结果就地展示。
     */
    fun repairJavaTrustStore() = trustStoreRepairDelegate.repairJavaTrustStore()

    /** 手动刷新在线知识库规则包（分析页可选入口，失败静默）。 */
    fun refreshCrashKnowledge() = crashReportingDelegates.knowledge.refreshCrashKnowledge()

    /** 关闭崩溃报告详情视图 */
    fun clearCrashContent() {
        crashReportingDelegates.details.clearCrashContent()
        trustStoreRepairDelegate.clearResult()
    }

    /** 删除崩溃报告 */
    fun deleteCrashReport(fileName: String) = crashReportingDelegates.files.deleteCrashReport(fileName)

    /** 读取应用自身崩溃日志（全局 uncaught handler 写入），无则返回 null */
    fun appCrashLog(): String? = crashReportingDelegates.files.appCrashLog()

    /** 清空应用崩溃日志文件 */
    fun clearAppCrashLog() = crashReportingDelegates.files.clearAppCrashLog()

    /** 清空所有崩溃报告 */
    fun clearCrashReports() = crashReportingDelegates.files.clearCrashReports()

    // ── 定时备份配置 ────────────────────────────────────────────────

    private val backupSettingsDelegate by lazy {
        BackupSettingsDelegate(
            app = app,
            scope = viewModelScope,
            config = config,
            backupManager = backupManager,
            activeDirName = ::activeDirName,
            updateConfig = ::updateConfig,
            logSink = { repo.termuxRuntime.emitLog(it) },
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) },
            onLocalBackupsChanged = { externalBackupsDelegate.notifyExternalBackupsChanged() }
        )
    }

    fun setAutoBackupInterval(min: Int) = backupSettingsDelegate.setAutoBackupInterval(min)
    fun setAutoBackupType(type: com.mineserve.mobile.data.AutoBackupType) =
        backupSettingsDelegate.setAutoBackupType(type)
    fun setMaxSnapshots(max: Int) = backupSettingsDelegate.setMaxSnapshots(max)
    fun setBackupScopeItems(items: Set<com.mineserve.mobile.data.BackupScopeItem>) =
        backupSettingsDelegate.setBackupScopeItems(items)
    fun setBackupSendSaveBeforeManual(enabled: Boolean) =
        backupSettingsDelegate.setBackupSendSaveBeforeManual(enabled)

    // ── WebDAV 远程备份 ────────────────────────────────────────
    val webDavTesting: StateFlow<Boolean> get() = backupSettingsDelegate.webDavTesting
    val webDavSyncing: StateFlow<Boolean> get() = backupSettingsDelegate.webDavSyncing
    val webDavUploadProgress: StateFlow<Pair<Long, Long>?> get() = backupSettingsDelegate.webDavUploadProgress
    val webDavStatus: StateFlow<com.mineserve.mobile.server.WebDavSyncStatus> get() = backupSettingsDelegate.webDavStatus
    val webDavRemoteFiles: StateFlow<List<com.mineserve.mobile.server.RemoteBackupEntry>> get() = backupSettingsDelegate.webDavRemoteFiles
    val webDavListing: StateFlow<Boolean> get() = backupSettingsDelegate.webDavListing
    val webDavHasPassword: StateFlow<Boolean> get() = backupSettingsDelegate.webDavHasPassword

    fun refreshWebDavStatus() = backupSettingsDelegate.refreshWebDavStatus()

    fun saveWebDavConfig(
        enabled: Boolean,
        url: String,
        username: String,
        newPassword: String?,
        remotePath: String,
        keepCount: Int,
        scheduleMode: com.mineserve.mobile.data.WebDavSyncScheduleMode,
        syncIntervalMinutes: Int,
        dailyHour: Int,
        dailyMinute: Int,
        wifiOnly: Boolean
    ) = backupSettingsDelegate.saveWebDavConfig(
        enabled = enabled,
        url = url,
        username = username,
        newPassword = newPassword,
        remotePath = remotePath,
        keepCount = keepCount,
        scheduleMode = scheduleMode,
        syncIntervalMinutes = syncIntervalMinutes,
        dailyHour = dailyHour,
        dailyMinute = dailyMinute,
        wifiOnly = wifiOnly
    )

    fun testWebDavConnection(url: String, username: String, passwordInput: String, remotePath: String) =
        backupSettingsDelegate.testWebDavConnection(url, username, passwordInput, remotePath)

    fun syncLatestBackupToWebDavNow() = backupSettingsDelegate.syncLatestBackupToWebDavNow()

    fun loadWebDavRemoteBackups() = backupSettingsDelegate.loadWebDavRemoteBackups()

    fun downloadWebDavBackupToLocal(fileName: String, instanceId: String = "") =
        backupSettingsDelegate.downloadWebDavBackupToLocal(fileName, instanceId)

    // ── Web 管理面板设置与独立隧道（仅 FRP / STUN，与网络页隔离） ──
    fun setWebAdminEnabled(enabled: Boolean) {
        updateConfig { it.copy(webAdminEnabled = enabled) }
        if (!enabled) {
            val hasActiveTunnels = webAdminFrpStates.value.values.any {
                it.status == com.mineserve.mobile.data.TunnelStatus.Running ||
                    it.status == com.mineserve.mobile.data.TunnelStatus.Starting
            } || webAdminStunStates.value.values.any {
                it.status == com.mineserve.mobile.data.TunnelStatus.Running ||
                    it.status == com.mineserve.mobile.data.TunnelStatus.Starting
            }
            if (hasActiveTunnels) {
                viewModelScope.launch {
                    webAdminTunnelManager.stopAll()
                    _messageFlow.tryEmit("已关闭 Web 管理面板并停止运行中的面板隧道")
                }
            }
        }
    }

    fun setWebAdminPort(port: Int) {
        val safePort = port.coerceIn(1024, 65535)
        val changed = config.value.webAdminPort != safePort
        updateConfig { it.copy(webAdminPort = safePort) }
        if (changed) {
            val hasActiveTunnels = webAdminFrpStates.value.values.any {
                it.status == com.mineserve.mobile.data.TunnelStatus.Running ||
                    it.status == com.mineserve.mobile.data.TunnelStatus.Starting
            } || webAdminStunStates.value.values.any {
                it.status == com.mineserve.mobile.data.TunnelStatus.Running ||
                    it.status == com.mineserve.mobile.data.TunnelStatus.Starting
            }
            if (hasActiveTunnels) {
                viewModelScope.launch {
                    webAdminTunnelManager.stopAll()
                    _messageFlow.tryEmit("面板端口已改为 $safePort，已停止旧端口隧道，请按需重新启动")
                }
            }
        }
    }
    fun setWebAdminAllowLan(allow: Boolean) = updateConfig { it.copy(webAdminAllowLan = allow) }
    fun setWebAdminGuestStatusEnabled(enabled: Boolean) =
        updateConfig { it.copy(webAdminGuestStatusEnabled = enabled) }

    private val webAdminTunnelManager get() = app.webAdminTunnelManager

    val webAdminFrpStates: StateFlow<Map<String, com.mineserve.mobile.data.TunnelState>>
        get() = webAdminTunnelManager.frpStates
    val webAdminStunStates: StateFlow<Map<String, com.mineserve.mobile.data.TunnelState>>
        get() = webAdminTunnelManager.stunStates
    val webAdminStunDiagnostics: StateFlow<Map<String, com.mineserve.mobile.server.tunnel.StunDiagnostics>>
        get() = webAdminTunnelManager.stunDiagnostics

    fun saveWebAdminFrpProfile(profile: com.mineserve.mobile.data.FrpProfile) {
        updateConfig { cfg ->
            val exists = cfg.webAdminFrpProfiles.any { it.id == profile.id }
            val next = if (exists) {
                cfg.webAdminFrpProfiles.map { if (it.id == profile.id) profile else it }
            } else {
                cfg.webAdminFrpProfiles + profile
            }
            cfg.copy(webAdminFrpProfiles = next)
        }
    }

    fun deleteWebAdminFrpProfile(profileId: String) {
        webAdminTunnelManager.removeFrpState(profileId)
        updateConfig { cfg ->
            cfg.copy(webAdminFrpProfiles = cfg.webAdminFrpProfiles.filterNot { it.id == profileId })
        }
    }

    fun startWebAdminFrpProfile(profileId: String) {
        val cfg = config.value
        val profile = cfg.webAdminFrpProfiles.firstOrNull { it.id == profileId } ?: return
        viewModelScope.launch {
            webAdminTunnelManager.startFrp(profile, cfg).onFailure { e ->
                _errorFlow.tryEmit("面板 FRP「${profile.name}」启动失败：${e.message}")
            }
        }
    }

    fun stopWebAdminFrpProfile(profileId: String) {
        viewModelScope.launch { webAdminTunnelManager.stopFrp(profileId) }
    }

    fun stopAllWebAdminFrp() {
        viewModelScope.launch { webAdminTunnelManager.stopAllFrp() }
    }

    fun saveWebAdminStunProfile(profile: com.mineserve.mobile.data.WebAdminStunProfile) {
        updateConfig { cfg ->
            val exists = cfg.webAdminStunProfiles.any { it.id == profile.id }
            val next = if (exists) {
                cfg.webAdminStunProfiles.map { if (it.id == profile.id) profile else it }
            } else {
                cfg.webAdminStunProfiles + profile
            }
            cfg.copy(webAdminStunProfiles = next)
        }
    }

    fun deleteWebAdminStunProfile(profileId: String) {
        webAdminTunnelManager.removeStunState(profileId)
        updateConfig { cfg ->
            cfg.copy(webAdminStunProfiles = cfg.webAdminStunProfiles.filterNot { it.id == profileId })
        }
    }

    fun startWebAdminStunProfile(profileId: String) {
        val cfg = config.value
        val profile = cfg.webAdminStunProfiles.firstOrNull { it.id == profileId } ?: return
        viewModelScope.launch {
            webAdminTunnelManager.startStun(profile, cfg).onFailure { e ->
                _errorFlow.tryEmit("面板 STUN「${profile.name}」启动失败：${e.message}")
            }
        }
    }

    fun stopWebAdminStunProfile(profileId: String) {
        viewModelScope.launch { webAdminTunnelManager.stopStun(profileId) }
    }

    fun stopAllWebAdminStun() {
        viewModelScope.launch { webAdminTunnelManager.stopAllStun() }
    }

    // ── 服务端核心下载相关 ──────────────────────────────────────────

    private val coreVersionsDelegate by lazy {
        CoreVersionsDelegate(
            app = app,
            scope = viewModelScope,
            config = config,
            fetchVersionOptions = controller::fetchVersionOptions,
            updateConfig = ::updateConfig,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    /** 可用版本列表（从 API 获取，供 DownloadScreen 选择） */
    val availableVersions: StateFlow<List<String>> get() = coreVersionsDelegate.availableVersions

    /** 当前版本列表是否为接口失败后的内置兜底（UI 需要明确告知用户） */
    val versionsAreFallback: StateFlow<Boolean> get() = coreVersionsDelegate.versionsAreFallback

    val versionHints: StateFlow<Map<String, String?>> get() = coreVersionsDelegate.versionHints

    fun supportedGameVersion(coreVersion: String): String? = coreVersionsDelegate.supportedGameVersion(coreVersion)

    /** 版本列表加载中 */
    val isLoadingVersions: StateFlow<Boolean> get() = coreVersionsDelegate.isLoadingVersions

    private val coreDownloadDelegate by lazy {
        CoreDownloadDelegate(
            app = app,
            scope = viewModelScope,
            config = config,
            controller = controller,
            serverDirFor = { repo.termuxRuntime.serverDirFor(it) },
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    /** 服务端核心下载中 */
    val isDownloadingCore: StateFlow<Boolean> get() = coreDownloadDelegate.isDownloadingCore

    /** 核心下载进度信息（已下载字节、总字节、速度 bytes/s），仅在下载中有效 */
    data class DownloadProgress(
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = -1L,
        val speedBytesPerSec: Long = 0L,
        /**
         * 当前阶段的人话描述，如「依赖库 12/70」。
         *
         * installer 阶段没有字节进度：主包已经下完，进度条会停在 100% 不动，
         * 用户看到的是「卡住了」。给一句阶段文本，比一个静止的百分比有用得多。
         */
        val phase: String = ""
    ) {
        /** 速度的格式化文本，如 "2.35 MB/s" 或 "128 KB/s" */
        val speedText: String
            get() = formatSpeed(speedBytesPerSec)
        /** 进度百分比（0-100），总字节未知时为 0 */
        val percent: Int
            get() = if (totalBytes > 0) ((downloadedBytes * 100) / totalBytes).toInt().coerceIn(0, 100) else 0
        /** 已下载大小文本，如 "12.5 MB" */
        val downloadedText: String
            get() = formatSize(downloadedBytes)
        /** 总大小文本，如 "58.0 MB"，未知时为 "?" */
        val totalText: String
            get() = if (totalBytes > 0) formatSize(totalBytes) else "?"
    }

    val downloadProgress: StateFlow<DownloadProgress> get() = coreDownloadDelegate.downloadProgress

    /** 加载指定核心的可用版本列表，并校正当前版本。force 为 true 时忽略缓存。 */
    fun loadVersions(core: ServerCore, force: Boolean = false) = coreVersionsDelegate.loadVersions(core, force)

    /** 下载服务端核心（使用自定义名称，保存到独立目录），成功返回 true */
    fun downloadCore(customName: String) = coreDownloadDelegate.downloadCore(customName)

    /** 选择要启动的核心（按名称） */
    fun setActiveCore(name: String) = installedCoresDelegate.setActiveCore(name)

    /** 删除一个已安装的核心（按名称） */
    /** 校验已安装核心；未知核心只检查原文件，绝不自动下载或覆盖。 */
    fun verifyOrRepairCore(dirName: String) = coreDownloadDelegate.verifyOrRepairCore(dirName)

    private val installedCoresDelegate by lazy {
        InstalledCoresDelegate(
            app = app,
            scope = viewModelScope,
            repo = repo,
            config = config,
            updateConfig = ::updateConfig,
            requireServerStopped = ::requireServerStopped,
            termux3Log = ::termux3Log,
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    /** 删除一个已安装核心（磁盘目录 + 配置登记）。 */
    fun deleteCore(name: String) = installedCoresDelegate.deleteCore(name)

    /** 轻量日志：删除等关键操作留痕，便于用户排查状态残留问题。 */
    private fun termux3Log(message: String) {
        runCatching { repo.termuxRuntime.emitLog("[core] $message") }
    }

    // ── 文件管理 ────────────────────────────────────────────────────

    data class FileEntry(
        val name: String,
        val path: String,
        val isDirectory: Boolean,
        val isEditable: Boolean,
        val sizeBytes: Long,
        val sizeText: String,
        val lastModified: Long,
        val modifiedText: String
    )

    private val fileBrowserDelegate: FileBrowserDelegate by lazy {
        FileBrowserDelegate(
            app = app,
            scope = viewModelScope,
            openTextFile = { openTextFile(it) },
            reportMessage = { _messageFlow.tryEmit(it) },
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    val fileList: StateFlow<List<FileEntry>> get() = fileBrowserDelegate.fileList

    val currentPath: StateFlow<String> get() = fileBrowserDelegate.currentPath

    /**
     * 文件列表为什么是空的。
     *
     * 「列表空」有三种完全不同的原因，混成一个空列表会让用户以为文件被删了：
     *  - [NoPermission] 没拿到存储权限 → `listFiles()` 返回 null，界面要引导去授权；
     *  - [RootMissing] 目录还没创建（全新安装）→ 应该是「还没有服务器」，不是「加载中」；
     *  - [Empty] 目录确实空。
     */
    enum class FileListState { Loading, NoPermission, RootMissing, Empty, Ready }

    val fileListState: StateFlow<FileListState> get() = fileBrowserDelegate.fileListState

    /** 文件管理根目录：只有统一存储目录一个根。 */
    val fileManagerRoot: java.io.File get() = fileBrowserDelegate.fileManagerRoot

    /** 文件管理权限状态，直接转发全局存储授权流。 */
    val storageGranted: StateFlow<Boolean> get() = fileBrowserDelegate.storageGranted

    fun refreshStoragePermission() = fileBrowserDelegate.refreshStoragePermission()

    /** 进入文件管理页（或授权状态变化）时刷新。 */
    fun onFileManagerVisible() = fileBrowserDelegate.onFileManagerVisible()

    /** 授权成功后（之前因无权限列表是空的），补一次加载 */
    fun onStoragePermissionGranted() = fileBrowserDelegate.onStoragePermissionGranted()

    /** 加载指定目录的文件列表 */
    fun loadFiles(path: java.io.File) = fileBrowserDelegate.loadFiles(path)

    /** 加载文件管理根目录（不依赖 Termux 环境） */
    fun loadFilesRoot() = fileBrowserDelegate.loadFilesRoot()

    /** 向上返回上级目录 */
    fun navigateUp() = fileBrowserDelegate.navigateUp()

    /** 刷新当前目录文件列表；还没定位到目录时重新回到根目录 */
    fun refreshFiles() = fileBrowserDelegate.refreshFiles()

    private val consoleEntryDelegate by lazy {
        ConsoleEntryDelegate(
            app = app,
            reportMessage = { _messageFlow.tryEmit(it) }
        )
    }

    /** 打开 MC 终端前初始化日志 */
    fun launchMcConsole() = consoleEntryDelegate.launchMcConsole()

    /** 删除文件或目录 */
    fun deleteFile(file: java.io.File) = fileBrowserDelegate.deleteFile(file)

    /** 上传文件：从 Uri 复制到目标目录 */
    fun uploadFile(uri: android.net.Uri, targetDir: java.io.File) = fileBrowserDelegate.uploadFile(uri, targetDir)

    /** 导出文件/文件夹到用户选择的 Uri（文件夹打包为 zip） */
    fun exportPathToUri(source: java.io.File, uri: android.net.Uri) = fileBrowserDelegate.exportPathToUri(source, uri)

    private val serverExportDelegate by lazy {
        ServerExportDelegate(
            app = app,
            activeDirName = ::activeDirName,
            serverDirFor = repo.termuxRuntime::serverDirFor,
            exportPathToUri = ::exportPathToUri,
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    /** 导出整个服务器核心目录（打包 zip）；目录按当前活动核心的实际位置解析 */
    fun exportServerToUri(uri: android.net.Uri) = serverExportDelegate.exportServerToUri(uri)

    /** 创建新目录 */
    fun createDirectory(parent: java.io.File, name: String) = fileBrowserDelegate.createDirectory(parent, name)

    /** 新建空文本文件。 */
    fun createTextFile(parent: java.io.File, name: String) = fileBrowserDelegate.createTextFile(parent, name)

    /** 重命名文件/目录。 */
    fun renameEntry(file: java.io.File, newName: String) = fileBrowserDelegate.renameEntry(file, newName)

    /** 复制文件/目录到目标目录；重名自动加序号，不覆盖已有内容 */
    fun copyEntryTo(src: java.io.File, destDir: java.io.File) = fileBrowserDelegate.copyEntryTo(src, destDir)

    /** 批量删除（多选模式）；部分失败时报出失败数量，不谎报全部成功 */
    fun deleteEntries(entries: List<java.io.File>) = fileBrowserDelegate.deleteEntries(entries)

    private val viewModelStartupDelegate by lazy {
        McViewModelStartupDelegate(
            scope = viewModelScope,
            config = config,
            serverState = serverState,
            repo = repo,
            controller = controller,
            playerHistory = playerHistoryDelegate,
            installedCores = installedCoresDelegate,
            serverProperties = serverPropertiesDelegate,
            serverResources = serverResourcesDelegate,
            playerPresence = playerPresenceDelegate,
            consoleLog = consoleLogDelegate,
            terminalSessions = terminalSessionsDelegate,
            parseConsoleLine = ::parseConsoleLine,
            showStartupFailureReport = { showStartupFailureReport(it) },
            setLastRunLog = { _lastRunLog.value = it }
        )
    }

    /** Keep last: startup coroutines can execute immediately and access lazy members above. */
    init {
        viewModelStartupDelegate.start()
    }

    // ── 后台保活（开机自启 / 周期保活） ─────────────────────────────

    /** 本地化字符串（ViewModel 中获取资源） */
    private fun str(id: Int, vararg args: Any?): String =
        app.getString(id, *args)

    private val keepAliveDelegate by lazy {
        KeepAliveDelegate(
            app = app,
            reportError = { _errorFlow.tryEmit(it) }
        )
    }

    /** 开机自启动开关状态 */
    fun isBootAutoStart(): Boolean = keepAliveDelegate.isBootAutoStart()

    /** 设置开机自启动：开启时立即拉起前台服务，关闭时停止 */
    fun setBootAutoStart(v: Boolean) = keepAliveDelegate.setBootAutoStart(v)

    /** 设置服务器事件通知等级（0 关闭 / 1 仅重要 / 2 全部）。 */
    fun setEventNotifyLevel(value: Int) = eventNotifyDelegate.setEventNotifyLevel(value)

    /** 后台周期保活开关状态（默认开启） */
    fun isKeepAliveEnabled(): Boolean = keepAliveDelegate.isKeepAliveEnabled()

    /** 设置后台周期保活：开启时调度 WorkManager 周期任务，关闭时取消 */
    fun setKeepAliveEnabled(v: Boolean) = keepAliveDelegate.setKeepAliveEnabled(v)

    /** 拉起前台保活服务 */
    fun startKeepAliveService() = keepAliveDelegate.startKeepAliveService()

    /** 停止前台保活服务 */
    fun stopKeepAliveService() = keepAliveDelegate.stopKeepAliveService()
}

/**
 * 崩溃弹窗里「一键修复证书库」的界面状态。
 *
 * [ok] 为 null 且 [running] 为 false 表示还没点过；`ok=true/false` 是上次修复结果。
 */
data class TrustStoreRepairUi(
    val running: Boolean = false,
    val ok: Boolean? = null,
    val message: String? = null
)
