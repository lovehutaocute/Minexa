package com.mineserve.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.ReportDrawn
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.res.stringResource
import com.mineserve.mobile.R
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.data.NetworkState
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.ui.components.SkinBackdrop
import com.mineserve.mobile.ui.screens.BackupScreen
import com.mineserve.mobile.ui.screens.DashboardScreen
import com.mineserve.mobile.ui.screens.DiagnosticsScreen
import com.mineserve.mobile.ui.screens.DonateScreen
import com.mineserve.mobile.ui.screens.DownloadHelpScreen
import com.mineserve.mobile.ui.screens.DownloadScreen
import com.mineserve.mobile.ui.screens.GuidedSetupScreen
import com.mineserve.mobile.ui.screens.WorldMapScreen
import com.mineserve.mobile.ui.screens.FileManagerScreen
import com.mineserve.mobile.ui.screens.KeepAliveScreen
import com.mineserve.mobile.ui.screens.EasyTierGuideScreen
import com.mineserve.mobile.ui.screens.MtGuideScreen
import com.mineserve.mobile.ui.screens.OpLevelGuideScreen
import com.mineserve.mobile.ui.screens.LogsScreen
import com.mineserve.mobile.ui.screens.FrpProfileEditorScreen
import com.mineserve.mobile.ui.screens.NetworkScreen
import com.mineserve.mobile.ui.screens.PlayersScreen
import com.mineserve.mobile.ui.screens.PluginsScreen
import com.mineserve.mobile.ui.screens.UpdateDialog
import com.mineserve.mobile.ui.screens.PropertiesScreen
import com.mineserve.mobile.ui.screens.SettingsScreen
import com.mineserve.mobile.ui.screens.ServerManagementScreen
import com.mineserve.mobile.ui.screens.ServerIconScreen
import com.mineserve.mobile.ui.screens.TerminalScreen
import com.mineserve.mobile.ui.screens.EnvManagerScreen
import com.mineserve.mobile.ui.screens.FtpScreen
import com.mineserve.mobile.ui.screens.InstalledCoresScreen
import com.mineserve.mobile.ui.screens.MoreScreen
import com.mineserve.mobile.ui.screens.AppearanceScreen
import com.mineserve.mobile.ui.screens.AutomationScreen
import com.mineserve.mobile.ui.screens.ThemeScreen
import com.mineserve.mobile.ui.screens.McpScreen
import com.mineserve.mobile.ui.screens.WebAdminScreen
import com.mineserve.mobile.ui.screens.WidgetSettingsScreen
import com.mineserve.mobile.ui.screens.CrashReportsScreen
import com.mineserve.mobile.ui.screens.CrashReportDialog
import com.mineserve.mobile.ui.screens.AddonsScreen
import com.mineserve.mobile.ui.screens.AiAgentScreen
import com.mineserve.mobile.ui.screens.WorldsScreen
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Security
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Muted
import com.mineserve.mobile.ui.theme.frostedGlass
import com.mineserve.mobile.ui.theme.rememberTickHaptic

/**
 * 应用根布局：底部 Tab（一级页面）+ 二级页面返回栈。
 *
 * 导航模型（三者互斥且有先后）：
 * 1. 底部 Tab —— 一级页面，底部导航栏可见；
 * 2. [stack] —— 二级及更深的页面，底部导航栏隐藏、左上角悬浮返回键可见；
 * 3. 日志页 —— 概览页的下钻页面，同样按二级页处理。
 *
 * 所有「进入 / 返回」都必须走 [navigate] / [goBack]：栈只有一处真相，
 * 页面自己不再各自记住「我是从哪进来的」。
 */
@Composable
fun McApp() {
    // 通知系统与 ART 首帧已布局并进入绘制，辅助 Profile-Guided 启动优化并精确统计冷启动耗时。
    ReportDrawn()
    val vm: McViewModel = viewModel(factory = McViewModel.Factory)
    val currentCrashContent by vm.currentCrashContent.collectAsState()
    val currentCrashAnalysis by vm.currentCrashAnalysis.collectAsState()
    val currentCrashInsight by vm.currentCrashInsight.collectAsState()
    val currentCrashLog by vm.currentCrashLog.collectAsState()
    val isAnalyzingCrash by vm.isAnalyzingCrash.collectAsState()
    val trustStoreRepair by vm.trustStoreRepair.collectAsState()

    // ── 导航状态 ────────────────────────────────────────────────
    var tab by rememberSaveable { mutableStateOf(McTab.Dashboard) }
    // 日志页没有做进 SubPage 枚举（它只能从概览页进、且不属于设置类子页），单独一个开关
    var showLogs by rememberSaveable { mutableStateOf(false) }
    // 二级页面返回栈：栈底是「当前 Tab」，每进一层压一条，返回就弹一条
    var stack by rememberSaveable(stateSaver = NavStackSaver) { mutableStateOf(emptyList<NavEntry>()) }

    // 底部导航切换的轻触觉反馈（2026-11-18：页面切换转场动画已按用户要求移除，
    // 页面间恢复瞬时切换，触觉反馈保留）
    val tabHaptic = rememberTickHaptic()

    val current = stack.lastOrNull()
    /**
     * 是否处于二级及更深的层级：底部导航栏的显隐、内容区底部留白、悬浮返回键都由它决定。
     *
     * 栈里的「一级页面」（目前只有「更多」）不算深：它和 Tab 页同级，底栏照常显示。
     * 从「更多」再往下钻（如 更多 → 网络）才算二级，那时栈顶是普通子页。
     */
    val deepLevel = showLogs || (current != null && !current.isRootLevel)

    /**
     * 进入下一级页面。
     *
     * 同页同参连点不重复压栈（避免返回要点两次才有效）；参数不同则视为不同页面，
     * 例如从崩溃报告进「Java 安装」与从概览进「依赖管理」，各自保留自己的选中模块。
     */
    fun navigate(page: SubPage, arg: String = "") {
        val top = stack.lastOrNull()
        if (top != null && top.page == page && top.arg == arg) return
        stack = stack + NavEntry(page, arg)
        showLogs = false
    }

    /**
     * 返回上一级：先收二级页，再回到概览 Tab。
     *
     * 栈为空且已在概览时什么都不做 —— 返回键不会退出应用（沿用原有约定，
     * 避免在概览页误触返回直接关掉正在跑服务器的界面）。
     */
    fun goBack() {
        when {
            showLogs -> showLogs = false
            stack.isNotEmpty() -> stack = stack.dropLast(1)
            tab != McTab.Dashboard -> tab = McTab.Dashboard
        }
    }

    /** 切 Tab 等于「回到一级页面」：栈必须清空，否则返回键会把人送回刚才那个 Tab 的子页。 */
    fun selectTab(target: McTab) {
        tabHaptic()
        tab = target
        stack = emptyList()
        showLogs = false
    }

    // 悬浮返回键不复刻一遍返回逻辑，而是直接派发系统返回事件：
    // 这样各页面自己注册的 BackHandler（如属性页「未保存改动」拦截）对按钮同样生效，
    // 按钮和物理返回键才是真正的同一条通路。
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val invokeBack: () -> Unit = {
        // onBackPressed() 在部分 activity 版本返回 Boolean，这里只当语句用，不接返回值
        backDispatcher?.onBackPressed()
        if (backDispatcher == null) goBack()
    }

    // 把 Activity 的前台/后台状态显式推给 VM。
    // 各页面用 collectAsState（非生命周期感知）订阅日志流：Activity 停止后 Compose 组合不销毁、
    // subscriptionCount 恒 > 0，VM 仅凭订阅数无法判断界面是否可见，后台降频会失效。
    LifecycleResumeEffect(Unit) {
        vm.setUiVisible(true)
        // 回到前台先与磁盘对齐：核心目录可能已被文件管理器删掉，
        // 列表里那条登记此刻是幽灵条目（点进去空、启动报找不到 jar）。
        vm.syncInstalledCoresWithDisk()
        // 若冷启动时离线或探测瞬时失败，回前台恢复网络后自动补检一次（内置冷却防抖）。
        vm.retryAutoCheckForUpdateIfNeeded()
        onPauseOrDispose { vm.setUiVisible(false) }
    }

    // 启动自动检查更新（后台执行，发现新版立即弹窗并同步发系统通知）
    LaunchedEffect(Unit) {
        // 首帧稳定后立即探测，消除原先固定 1 秒空等。
        delay(250)
        // 无网络时跳过：回前台联网后由 retryAutoCheckForUpdateIfNeeded 自动补检。
        if (NetworkState.isOnline(McApplication.get())) {
            vm.checkForUpdate(manual = false)
        }
    }
    // 文件管理权限：每次冷启动主动提示一次（用户拒绝后下次启动仍会提示），
    // 但同一次运行内不再重复弹 —— 反复弹会把用户挡在「设置页 ↔ 应用」的循环里。
    // 判定与去重状态都在 StorageAccess 里，这里只管把结果呈现出来。
    val appContext = androidx.compose.ui.platform.LocalContext.current
    var showStoragePermissionDialog by remember { mutableStateOf(false) }
    val requestStoragePermission = com.mineserve.mobile.ui.components.rememberStoragePermissionRequest { granted ->
        if (granted) vm.onStoragePermissionGranted()
    }
    LaunchedEffect(Unit) {
        // 判定里含一次真实落盘探测（目录 + 探针文件），放 IO 线程避免首帧主线程写盘
        val needPrompt = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.mineserve.mobile.data.StorageAccess.consumeAutoPrompt(appContext)
        }
        if (needPrompt) {
            showStoragePermissionDialog = true
        }
    }
    if (showStoragePermissionDialog) {
        com.mineserve.mobile.ui.components.StoragePermissionDialog(
            onDismiss = { showStoragePermissionDialog = false },
            onConfirm = {
                showStoragePermissionDialog = false
                requestStoragePermission()
            }
        )
    }

    // 旧版私有目录迁移：每次冷启动都扫一次（用户要求「二次启动后依旧提示」）。
    // 只读扫描，不搬任何文件；搬不搬由下面这个对话框决定。
    val legacyMigration by vm.legacyMigration.collectAsState()
    val storageReadyForMigration by vm.storageGranted.collectAsState()
    LaunchedEffect(Unit) {
        vm.checkLegacyMigration()
    }
    // 没有文件权限时不弹迁移框：迁移必然写不进统一目录，而且会和授权对话框叠在一起。
    com.mineserve.mobile.ui.components.LegacyMigrationDialog(
        candidates = if (storageReadyForMigration) legacyMigration.candidates else emptyList(),
        running = legacyMigration.running,
        progressDone = legacyMigration.progressDone,
        progressTotal = legacyMigration.progressTotal,
        progressName = legacyMigration.progressName,
        onMigrate = { vm.runLegacyMigration() },
        onLater = { vm.dismissLegacyMigration() },
        canSkipFailed = legacyMigration.canSkipFailed,
        lastError = legacyMigration.lastError,
        onMigrateSkippingUnreadable = { vm.runLegacyMigration(skipUnreadable = true) }
    )
    // 更新通知点击 → 打开更新对话框（collectAsState 保证 onNewIntent 触发后也能即时响应）
    val openUpdateRequested by McApplication.get().openUpdateRequest.collectAsState()
    LaunchedEffect(openUpdateRequested) {
        if (openUpdateRequested) {
            vm.showUpdateDialog()
            McApplication.get().consumeOpenUpdateRequest()
        }
    }

    // 应用外 AI 悬浮窗点击「进入对话」→ 直达 AI 智能体页
    val openAiAgentRequested by McApplication.get().openAiAgentRequest.collectAsState()
    LaunchedEffect(openAiAgentRequested) {
        if (openAiAgentRequested) {
            navigate(SubPage.AiAgent, "")
            McApplication.get().consumeOpenAiAgentRequest()
        }
    }

    // 系统返回键 / 侧滑返回：与悬浮返回键共用 [goBack] 的层级规则。
    // 逐级返回，只有在一级页面（概览）时这才交给系统退出应用。
    BackHandler { goBack() }

    // ── AI Agent 原生应用内 UI 导航桥接（零额外权限、零截图） ────────
    val aiManager = remember { McApplication.get().aiAgentManager }
    val aiPendingApproval by aiManager.pendingApproval.collectAsState()
    val aiLiveExecution by aiManager.liveExecution.collectAsState()
    val latestRouteSummary by androidx.compose.runtime.rememberUpdatedState(
        when {
            showLogs -> "二级页: 实时日志 (logs)"
            current != null -> "二级页: ${current.page.name}${if (current.arg.isNotBlank()) "#${current.arg}" else ""}"
            else -> "一级 Tab: ${tab.name}"
        }
    )
    val latestSelectTab by androidx.compose.runtime.rememberUpdatedState<(McTab) -> Unit>({ selectTab(it) })
    val latestNavigate by androidx.compose.runtime.rememberUpdatedState<(SubPage, String) -> Unit>({ p, a -> navigate(p, a) })
    val latestOpenLogs by androidx.compose.runtime.rememberUpdatedState<() -> Unit>({ showLogs = true })
    val latestGoBack by androidx.compose.runtime.rememberUpdatedState<() -> Unit>({ goBack() })
    androidx.compose.runtime.DisposableEffect(aiManager) {
        val bridge = object : com.mineserve.mobile.ai.InAppUiController.NavBridge {
            override fun currentRouteSummary(): String = latestRouteSummary
            override fun selectTab(tab: McTab) = latestSelectTab(tab)
            override fun navigateSubPage(page: SubPage, arg: String) = latestNavigate(page, arg)
            override fun openLogs() = latestOpenLogs()
            override fun goBack() = latestGoBack()
        }
        aiManager.uiController.attachNavBridge(bridge)
        onDispose { aiManager.uiController.detachNavBridge(bridge) }
    }

    // 页面状态容器：每个页面一个 key，离开组合时 Compose 会把它的
    // rememberSaveable（滚动位置、列表位置、选中项）存起来，回来时原样恢复。
    val pageStates = rememberSaveableStateHolder()
    // 背景几何：SkinBackdrop 写入，毛玻璃面板在绘制阶段读取（见 Glass.kt）
    val backdropState = remember { com.mineserve.mobile.ui.theme.BackdropState() }

    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
    androidx.compose.runtime.CompositionLocalProvider(
        com.mineserve.mobile.ui.theme.LocalBackdropState provides backdropState
    ) {
    // 背景铺在 Scaffold 之外：底栏也要能「透过自身看到背景」，否则导航栏的毛玻璃
    // 背后是 Scaffold 的容器色，什么也模糊不到。
    com.mineserve.mobile.ui.components.SkinBackdrop()

    Scaffold(
        // 全屏展示：内容延伸到状态栏，顶部状态栏区域由各页面首个组件（HeaderBlock/返回栏）
        // 以白色背景覆盖，不再显示系统状态栏灰色条
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        contentWindowInsets = WindowInsets(0.dp),
        bottomBar = {
            // 二级及更深页面不显示底部导航栏：Scaffold 因此不再下发底部 padding，
            // 内容区自然铺满到屏幕底部（原先预留的那一条高度直接还给内容）。
            if (!deepLevel) {
                val skin = com.mineserve.mobile.ui.theme.LocalSkin.current
                val glass = com.mineserve.mobile.ui.theme.LocalGlassEnabled.current
                val navBg = if (glass) {
                    androidx.compose.ui.graphics.Color.Transparent
                } else {
                    skin.scheme.surface.copy(alpha = skin.cardAlpha.coerceIn(0.35f, 1f))
                }
                // 紧凑底栏（56dp 内容区，较 Material3 默认 80dp 节省 24dp 高度）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(navBg)
                        .frostedGlass(
                            shape = androidx.compose.ui.graphics.RectangleShape,
                            enabled = glass
                        )
                        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                        .navigationBarsPadding()
                ) {
                    if (!glass) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(0.8.dp)
                                .background(com.mineserve.mobile.ui.theme.Line.copy(alpha = 0.7f))
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        McTab.values().forEach { t ->
                            val selected = tab == t && current == null
                            val label = stringResource(t.labelRes)
                            CompactNavItem(
                                slot = navTileSlot(t),
                                fallbackIcon = t.icon,
                                label = label,
                                selected = selected,
                                featured = t == McTab.Download,
                                indicatorColor = skin.ext.navActiveStart,
                                onClick = { selectTab(t) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        val moreSelected = current?.page == SubPage.More
                        val moreLabel = stringResource(R.string.mcapp_more)
                        CompactNavItem(
                            slot = SkinTileSlots.NAV_MORE,
                            fallbackIcon = Icons.Outlined.MoreVert,
                            label = moreLabel,
                            selected = moreSelected,
                            indicatorColor = skin.ext.navActiveStart,
                            onClick = { navigate(SubPage.More) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                // 横屏/刘海屏（Android 15+ 强制 LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS）避让侧边挖孔；
                // 竖屏下水平方向 cutout 为 0dp，不产生额外留白。
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                // 底部导航栏已经让位，但系统导航条（手势横条）仍在，这里只避让它，
                // 不再额外留出任何「给底栏预留」的空白。
                .then(if (deepLevel) Modifier.navigationBarsPadding() else Modifier)
        ) {
            // 整屏背景由主题包决定（有图铺图、无图纯色），所有页面都压在它上面画。
            // 背景层已移到 Scaffold 之外（底栏也要能模糊它），这里不再重复绘制。
            val pageKey = when {
                showLogs -> "page:logs"
                current != null -> "page:${current.key}"
                else -> "page:tab:${tab.name}"
            }
            // 页面切换（2026-11-18 按用户要求移除渐隐渐现转场）：瞬时切换，无动画。
            // 分发仍按 key 解析（[PageForKey]）：key 的生成规则与上面的 pageKey 一致，
            // 与「读导航状态分发」行为等价，且这套解析逻辑已在任务里验证过。
            pageStates.SaveableStateProvider(pageKey) {
                PageForKey(
                    key = pageKey,
                    vm = vm,
                    onNavigate = { page, arg -> navigate(page, arg) },
                    onSelectTab = { target -> selectTab(target) },
                    onBack = { goBack() }
                )
            }

            // 全局悬浮返回键：只在二级及更深层级出现，固定在左上角、压在所有滚动内容之上。
            // 位置与 BackBar / HeaderBlock 预留的占位完全重合（见 FloatingBackButton）。
            if (deepLevel && current?.page != SubPage.WorldMap) {
                FloatingBackButton(
                    onClick = invokeBack,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .zIndex(10f)
                )
            }
        }

        // 软件更新对话框（全局，覆盖所有页面）
        UpdateDialog(vm = vm)
        val crashContent = currentCrashContent
        val crashAnalysis = currentCrashAnalysis
        if (crashContent != null && crashAnalysis != null) {
            CrashReportDialog(
                content = crashContent!!,
                analysis = crashAnalysis!!,
                insight = currentCrashInsight,
                logView = currentCrashLog,
                isAnalyzing = isAnalyzingCrash,
                onReanalyze = { vm.reanalyzeCurrentCrash() },
                onDismiss = { vm.clearCrashContent() },
                onGoToJavaInstall = {
                    vm.clearCrashContent()
                    navigate(SubPage.EnvManager, "0")
                },
                onFixAction = { action ->
                    if (action.startsWith("action:")) {
                        // App 内可执行动作：**不关弹窗**，就地执行并展示进度/结果
                        // （用户点「一键修复」后需要立刻看到修没修好）。
                        if (action == "action:repair-truststore") vm.repairJavaTrustStore()
                    } else {
                        // 页面跳转类动作：关弹窗并跳到对应页面。
                        vm.clearCrashContent()
                        when {
                            action.startsWith("goto:env") -> navigate(SubPage.EnvManager, "0")
                            action.startsWith("goto:diagnostics") -> navigate(SubPage.Diagnostics, "")
                            action.startsWith("goto:backup") -> navigate(SubPage.Backup, "")
                            action.startsWith("goto:settings/keepalive") -> navigate(SubPage.KeepAlive, "")
                            action.startsWith("goto:settings") -> tab = McTab.Settings
                            action.startsWith("goto:server") -> navigate(SubPage.Properties, "")
                            action.startsWith("goto:plugins") -> navigate(SubPage.Plugins, "")
                            action.startsWith("goto:addons") -> navigate(SubPage.Addons, "")
                            action.startsWith("goto:core") -> tab = McTab.Download
                            else -> Unit
                        }
                    }
                },
                onFeedback = { vm.recordCrashFeedback(it) },
                repairState = trustStoreRepair,
                onRepairTrustStore = { vm.repairJavaTrustStore() }
            )
        }

        // ── AI 跨页执行时的应用内悬浮 UI（三态可拖动避让，零 SYSTEM_ALERT_WINDOW 权限） ──
        com.mineserve.mobile.ui.components.InAppAiExecutionOverlay(
            snapshot = aiLiveExecution,
            isOnAiScreen = current?.page == SubPage.AiAgent,
            onOpenAiScreen = { navigate(SubPage.AiAgent, "") },
            onStopRun = { aiManager.stopActiveRun() }
        )

        val crossPageApproval = aiPendingApproval
        if (crossPageApproval != null && current?.page != SubPage.AiAgent) {
            com.mineserve.mobile.ui.components.AppDialog(
                onDismissRequest = { aiManager.resolveApproval(com.mineserve.ai.api.AiApprovalDecision.Deny) },
                title = { Text("需要确认高危操作：${crossPageApproval.displayName}") },
                text = {
                    androidx.compose.foundation.layout.Column(
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)
                    ) {
                        Text(crossPageApproval.riskReason, fontSize = 13.sp, color = com.mineserve.mobile.ui.theme.Coral)
                        if (crossPageApproval.argumentsSummary.isNotBlank()) {
                            Text("参数：${crossPageApproval.argumentsSummary}", fontSize = 12.sp, color = Muted)
                        }
                    }
                },
                confirmButton = {
                    androidx.compose.material3.Button(
                        onClick = { aiManager.resolveApproval(com.mineserve.ai.api.AiApprovalDecision.AllowOnce) }
                    ) { Text("允许一次") }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(
                        onClick = { aiManager.resolveApproval(com.mineserve.ai.api.AiApprovalDecision.Deny) }
                    ) { Text("拒绝", color = com.mineserve.mobile.ui.theme.Coral) }
                }
            )
        }
    }
    }
    }
}

/**
 * 二级页面的分发：一个页面一个分支，全部从 [entry] 取参数、返回一律走 [onBack]。
 *
 * 和改造前的区别只有两点：跳转改成 [onNavigate]（压栈，不再覆盖当前页），
 * 返回改成出栈（原来 FrpProfileEditor/EasyTierGuide 是硬编码「返回网络页」，
 * 从别处进来会被甩到错误的一级页面）。
 */
@Composable
private fun SubPageContent(
    entry: NavEntry,
    vm: McViewModel,
    onNavigate: (SubPage, String) -> Unit,
    onSelectTab: (McTab) -> Unit,
    onBack: () -> Unit
) {
    when (entry.page) {
        SubPage.Properties -> PropertiesScreen(vm = vm, onBack = onBack)
        SubPage.Network -> NetworkScreen(
            vm = vm,
            onBack = onBack,
            onOpenFrpEditor = { id -> onNavigate(SubPage.FrpProfileEditor, id.orEmpty()) },
            onOpenEasyTierGuide = { onNavigate(SubPage.EasyTierGuide, "") },
            onOpenEasyTierEngine = { onNavigate(SubPage.EnvManager, "1") }
        )
        SubPage.EasyTierGuide -> EasyTierGuideScreen(vm = vm, onBack = onBack)
        SubPage.FrpProfileEditor -> FrpProfileEditorScreen(
            vm = vm,
            profileId = entry.arg.ifBlank { null },
            onBack = onBack
        )
        SubPage.Backup -> BackupScreen(vm = vm, onBack = onBack)
        SubPage.WorldManage -> WorldsScreen(
            vm = vm,
            onBack = onBack,
            onOpenWorldMap = { worldName -> onNavigate(SubPage.WorldMap, worldName) }
        )
        SubPage.WorldMap -> WorldMapScreen(
            vm = vm,
            worldName = entry.arg.ifBlank { "world" },
            onBack = onBack
        )
        SubPage.Addons -> AddonsScreen(vm = vm, onBack = onBack)
        SubPage.DownloadHelp -> DownloadHelpScreen(vm = vm, onBack = onBack)
        SubPage.MtGuide -> MtGuideScreen(onBack = onBack)
        SubPage.KeepAlive -> KeepAliveScreen(vm = vm, onBack = onBack)
        SubPage.OpLevelGuide -> OpLevelGuideScreen(
            onBack = onBack,
            onNavigateProperties = { onNavigate(SubPage.Properties, "") },
            onNavigatePlugins = { onNavigate(SubPage.Plugins, "") }
        )
        SubPage.Diagnostics -> DiagnosticsScreen(vm = vm, onBack = onBack)
        SubPage.Plugins -> PluginsScreen(vm = vm)
        SubPage.ServerIcon -> ServerIconScreen(vm = vm, onBack = onBack)
        SubPage.CrashReports -> CrashReportsScreen(
            vm = vm,
            onBack = onBack,
            onGoToJavaInstall = { onNavigate(SubPage.EnvManager, "0") }
        )
        SubPage.WidgetSettings -> WidgetSettingsScreen(onBack = onBack)
        SubPage.EnvManager -> EnvManagerScreen(
            vm = vm,
            initialTab = entry.arg.toIntOrNull() ?: 0,
            onBack = onBack
        )
        SubPage.Mcp -> McpScreen(vm = vm, onBack = onBack)
        SubPage.WebAdmin -> WebAdminScreen(
            vm = vm,
            onBack = onBack,
            onOpenFrpEditor = { id -> onNavigate(SubPage.WebAdminFrpEditor, id.orEmpty()) }
        )
        SubPage.WebAdminFrpEditor -> FrpProfileEditorScreen(
            vm = vm,
            profileId = entry.arg.ifBlank { null },
            isWebAdmin = true,
            onBack = onBack
        )
        SubPage.Ftp -> FtpScreen(vm = vm, onBack = onBack)
        SubPage.Automation -> AutomationScreen(
            vm = vm,
            onBack = onBack,
            onOpenKeepAlive = { onNavigate(SubPage.KeepAlive, "") }
        )
        SubPage.Theme -> ThemeScreen(onBack = onBack)
        SubPage.Appearance -> AppearanceScreen(
            onBack = onBack,
            onOpenThemePacks = { onNavigate(SubPage.Theme, "") }
        )
        SubPage.Players -> PlayersScreen(
            vm = vm,
            onNavigateProperties = { onNavigate(SubPage.Properties, "") },
            onNavigateOpGuide = { onNavigate(SubPage.OpLevelGuide, "") }
        )
        SubPage.Donate -> DonateScreen(onBack = onBack)
        SubPage.AiAgent -> AiAgentScreen(vm = vm, onBack = onBack)
        SubPage.Files -> FileManagerScreen(vm = vm, reserveBackSlot = true)
        SubPage.InstalledCores -> InstalledCoresScreen(
            vm = vm,
            onBack = onBack,
            onGoDownload = { onSelectTab(McTab.Download) }
        )
        SubPage.More -> MoreScreen(
            onAiAgent = { onNavigate(SubPage.AiAgent, "") },
            onNetwork = { onNavigate(SubPage.Network, "") },
            onBackup = { onNavigate(SubPage.Backup, "") },
            onDiagnostics = { onNavigate(SubPage.Diagnostics, "") },
            onKeepAlive = { onNavigate(SubPage.KeepAlive, "") },
            onCrashReports = { onNavigate(SubPage.CrashReports, "") },
            onWidgetSettings = { onNavigate(SubPage.WidgetSettings, "") },
            onMcp = { onNavigate(SubPage.Mcp, "") },
            onWebAdmin = { onNavigate(SubPage.WebAdmin, "") },
            onFtp = { onNavigate(SubPage.Ftp, "") },
            onAppearance = { onNavigate(SubPage.Appearance, "") },
            onAutomation = { onNavigate(SubPage.Automation, "") },
            onFiles = { onNavigate(SubPage.Files, "") }
        )
    }
}

/**
 * 按 [SaveableStateProvider][androidx.compose.runtime.saveable.SaveableStateHolder.SaveableStateProvider]
 * 的 key 反查页面并渲染。
 *
 * [AnimatedContent] 的转场期间，退出中的旧页面仍处于组合中，但导航状态
 * （tab / stack / showLogs）已经指向新页面——所以旧页必须**解析自己的 key** 来决定
 * 显示什么，不能读当前导航状态。key 的三种形态与 McApp 里的生成逻辑一一对应：
 * `page:logs`、`page:tab:<枚举名>`、`page:<NavEntry.encode()>`。
 *
 * 解析失败（枚举被删、编码损坏）渲染空容器而不是崩溃：这只发生在转场的
 * 短暂窗口里，下一帧目标页就会替换掉它。
 */
@Composable
private fun PageForKey(
    key: String,
    vm: McViewModel,
    onNavigate: (SubPage, String) -> Unit,
    onSelectTab: (McTab) -> Unit,
    onBack: () -> Unit
) {
    when {
        key == "page:logs" -> LogsScreen(vm = vm, onBack = onBack)
        key.startsWith("page:tab:") -> {
            val tabName = key.removePrefix("page:tab:")
            when (McTab.entries.firstOrNull { it.name == tabName }) {
                McTab.Dashboard -> DashboardScreen(
                    vm = vm,
                    onShowDownloadHelp = { onNavigate(SubPage.DownloadHelp, "") },
                    onShowDiagnostics = { onNavigate(SubPage.Diagnostics, "") },
                    onEnvManager = { module -> onNavigate(SubPage.EnvManager, module.toString()) },
                    onOpenPlayers = { onNavigate(SubPage.Players, "") },
                    onOpenAiAgent = { onNavigate(SubPage.AiAgent, "") }
                )
                McTab.Download -> {
                    val cfg by vm.config.collectAsState()
                    if (cfg.preferLegacyDownloadPage) {
                        DownloadScreen(
                            vm = vm,
                            onShowDownloadHelp = { onNavigate(SubPage.DownloadHelp, "") },
                            onOpenInstalledCores = { onNavigate(SubPage.InstalledCores, "") },
                            onSwitchToGuided = { vm.setPreferLegacyDownloadPage(false) }
                        )
                    } else {
                        GuidedSetupScreen(
                            vm = vm,
                            onSwitchToLegacy = { vm.setPreferLegacyDownloadPage(true) },
                            onGoDashboard = { onSelectTab(McTab.Dashboard) },
                            onOpenInstalledCores = { onNavigate(SubPage.InstalledCores, "") }
                        )
                    }
                }
                McTab.ServerManagement -> ServerManagementScreen(
                    vm = vm,
                    onPlugins = { onNavigate(SubPage.Plugins, "") },
                    onAddons = { onNavigate(SubPage.Addons, "") },
                    onProperties = { onNavigate(SubPage.Properties, "") },
                    onIcon = { onNavigate(SubPage.ServerIcon, "") },
                    onWorlds = { onNavigate(SubPage.WorldManage, "") },
                    onPlayers = { onNavigate(SubPage.Players, "") },
                    onInstalledCores = { onNavigate(SubPage.InstalledCores, "") },
                    onFiles = { onNavigate(SubPage.Files, "") }
                )
                McTab.Terminal -> TerminalScreen(
                    vm = vm,
                    onOpenEnvManager = { tab -> onNavigate(SubPage.EnvManager, tab.toString()) }
                )
                McTab.Settings -> SettingsScreen(
                    vm = vm,
                    onNavigate = { page -> onNavigate(page, "") }
                )
                null -> {}
            }
        }
        else -> {
            val entry = NavEntry.decode(key.removePrefix("page:"))
            if (entry != null) {
                SubPageContent(
                    entry = entry,
                    vm = vm,
                    onNavigate = onNavigate,
                    onSelectTab = onSelectTab,
                    onBack = onBack
                )
            }
        }
    }
}

private fun navTileSlot(tab: McTab): String = when (tab) {
    McTab.Dashboard -> SkinTileSlots.NAV_DASHBOARD
    McTab.Download -> SkinTileSlots.NAV_DOWNLOAD
    McTab.ServerManagement -> SkinTileSlots.NAV_SERVER
    McTab.Terminal -> SkinTileSlots.NAV_TERMINAL
    McTab.Settings -> SkinTileSlots.NAV_SETTINGS
}

@Composable
private fun CompactNavItem(
    slot: String,
    fallbackIcon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    selected: Boolean,
    indicatorColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    featured: Boolean = false
) {
    val interactionSource = remember { MutableInteractionSource() }
    if (featured) {
        val skin = com.mineserve.mobile.ui.theme.LocalSkin.current
        // 未选中时严格保持中性文字与图标色（不沾染 Indigo 选中态），仅用轻描边胶囊 + 角落薄荷星点体现「特色入口」；
        // 选中时切换为实心主题色渐变胶囊 + 纯白图标 + 主题色粗体文字，选中与未选中一眼区分。
        val pillBg = if (selected) {
            androidx.compose.ui.graphics.Brush.linearGradient(
                listOf(Indigo, Indigo.copy(alpha = 0.84f))
            )
        } else {
            val neutralSurface = if (skin.isDark) {
                androidx.compose.ui.graphics.Color.White.copy(alpha = 0.08f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
            }
            androidx.compose.ui.graphics.Brush.linearGradient(
                listOf(neutralSurface, neutralSurface)
            )
        }
        val iconColor = if (selected) {
            androidx.compose.ui.graphics.Color.White
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
        val textColor = if (selected) Indigo else Muted
        val borderColor = if (selected) {
            androidx.compose.ui.graphics.Color.Transparent
        } else {
            com.mineserve.mobile.ui.theme.Line.copy(alpha = if (skin.isDark) 0.9f else 0.85f)
        }
        Column(
            modifier = modifier
                .fillMaxHeight()
                .semantics {
                    this.selected = selected
                    role = Role.Tab
                }
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(bounded = false, radius = 30.dp),
                    onClick = onClick
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(width = 46.dp, height = 27.dp)
                    .clip(CircleShape)
                    .background(pillBg)
                    .border(
                        width = if (selected) 0.dp else 1.dp,
                        color = borderColor,
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                CompositionLocalProvider(LocalContentColor provides iconColor) {
                    NavTabIcon(
                        slot = slot,
                        fallbackIcon = fallbackIcon,
                        contentDescription = label,
                        selected = selected
                    )
                }
                // 未选中时的极小特色星点：提示这是主推建服入口，但绝不误导为“当前所在页”
                if (!selected) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 4.dp, end = 6.dp)
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(com.mineserve.mobile.ui.theme.Mint)
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = label,
                color = textColor,
                fontSize = 10.sp,
                fontWeight = if (selected) {
                    androidx.compose.ui.text.font.FontWeight.Bold
                } else {
                    androidx.compose.ui.text.font.FontWeight.Medium
                },
                lineHeight = 12.sp,
                maxLines = 1,
                softWrap = false
            )
        }
        return
    }

    val contentColor = if (selected) Indigo else Muted
    Column(
        modifier = modifier
            .fillMaxHeight()
            .semantics {
                this.selected = selected
                role = Role.Tab
            }
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = false, radius = 28.dp),
                onClick = onClick
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(width = 44.dp, height = 26.dp)
                .clip(CircleShape)
                .background(if (selected) indicatorColor else androidx.compose.ui.graphics.Color.Transparent),
            contentAlignment = Alignment.Center
        ) {
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                NavTabIcon(
                    slot = slot,
                    fallbackIcon = fallbackIcon,
                    contentDescription = label,
                    selected = selected
                )
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            color = contentColor,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun NavTabIcon(
    slot: String,
    fallbackIcon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    selected: Boolean
) {
    val customIcon = com.mineserve.mobile.ui.theme.LocalSkin.current.assets.bottomBarIcons[slot]
    if (customIcon != null) {
        Image(
            bitmap = customIcon,
            contentDescription = contentDescription,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .size(22.dp)
                .alpha(if (selected) 1f else 0.76f)
        )
    } else {
        Icon(fallbackIcon, contentDescription = contentDescription, modifier = Modifier.size(21.dp))
    }
}
