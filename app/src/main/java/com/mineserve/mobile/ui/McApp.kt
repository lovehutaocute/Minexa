package com.mineserve.mobile.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.res.stringResource
import com.mineserve.mobile.R
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.ui.screens.BackupScreen
import com.mineserve.mobile.ui.screens.DashboardScreen
import com.mineserve.mobile.ui.screens.DiagnosticsScreen
import com.mineserve.mobile.ui.screens.DownloadHelpScreen
import com.mineserve.mobile.ui.screens.DownloadScreen
import com.mineserve.mobile.ui.screens.FileManagerScreen
import com.mineserve.mobile.ui.screens.KeepAliveScreen
import com.mineserve.mobile.ui.screens.MtGuideScreen
import com.mineserve.mobile.ui.screens.OpLevelGuideScreen
import com.mineserve.mobile.ui.screens.LogsScreen
import com.mineserve.mobile.ui.screens.NetworkScreen
import com.mineserve.mobile.ui.screens.PlayersScreen
import com.mineserve.mobile.ui.screens.PluginsScreen
import com.mineserve.mobile.ui.screens.UpdateDialog
import com.mineserve.mobile.ui.screens.PropertiesScreen
import com.mineserve.mobile.ui.screens.SettingsScreen
import com.mineserve.mobile.ui.screens.ServerManagementScreen
import com.mineserve.mobile.ui.screens.ServerIconScreen
import com.mineserve.mobile.ui.screens.TerminalScreen
import com.mineserve.mobile.ui.screens.MoreScreen
import com.mineserve.mobile.ui.screens.CrashReportsScreen
import com.mineserve.mobile.ui.screens.CrashReportDialog
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreVert
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Muted

/** 子页面类型（从设置页进入的二级页面） */
enum class SubPage { Properties, Network, Backup, DownloadHelp, MtGuide, KeepAlive, OpLevelGuide, Diagnostics, Plugins, ServerIcon, CrashReports, More }

/**
 * 应用根布局：底部 6 Tab；概览页可跳转日志页；设置页可跳转子页面
 */
@Composable
fun McApp() {
    val vm: McViewModel = viewModel(factory = McViewModel.Factory)
    val currentCrashContent by vm.currentCrashContent.collectAsState()
    val currentCrashAnalysis by vm.currentCrashAnalysis.collectAsState()
    var tab by remember { mutableStateOf(McTab.Dashboard) }
    var showLogs by remember { mutableStateOf(false) }
    var subPage by remember { mutableStateOf<SubPage?>(null) }

    // 启动自动检查更新（后台执行，发现新版发通知）
    LaunchedEffect(Unit) {
        // Let the first screen settle before starting a best-effort network request.
        delay(1_000)
        vm.checkForUpdate(manual = false)
    }
    // 更新通知点击 → 打开更新对话框
    LaunchedEffect(McApplication.get().openUpdateRequest.value) {
        if (McApplication.get().openUpdateRequest.value) {
            vm.showUpdateDialog()
            McApplication.get().consumeOpenUpdateRequest()
        }
    }

    // 系统返回键：逐级返回上一页面，禁止直接退出应用。
    // 优先级：日志页 → 子页面 → 其他 Tab → 概览（Dashboard）；已在概览时消费返回键不退出。
    BackHandler {
        when {
            showLogs -> showLogs = false
            subPage != null -> subPage = null
            tab != McTab.Dashboard -> {
                tab = McTab.Dashboard
                showLogs = false
                subPage = null
            }
        }
    }

    Scaffold(
        // 全屏展示：内容延伸到状态栏，顶部状态栏区域由各页面首个组件（HeaderBlock/返回栏）
        // 以白色背景覆盖，不再显示系统状态栏灰色条
        contentWindowInsets = WindowInsets(0.dp),
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                McTab.values().forEach { t ->
                    NavigationBarItem(
                        selected = tab == t && subPage == null,
                        onClick = { tab = t; showLogs = false; subPage = null },
                        icon = { Icon(t.icon, contentDescription = stringResource(t.labelRes)) },
                        label = { Text(stringResource(t.labelRes), fontSize = 10.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Indigo,
                            selectedTextColor = Indigo,
                            indicatorColor = IndigoSoft,
                            unselectedIconColor = Muted,
                            unselectedTextColor = Muted
                        )
                    )
                }
                NavigationBarItem(
                    selected = subPage in setOf(SubPage.More, SubPage.Network, SubPage.Backup, SubPage.Diagnostics, SubPage.KeepAlive, SubPage.DownloadHelp, SubPage.MtGuide, SubPage.OpLevelGuide),
                    onClick = { subPage = SubPage.More; showLogs = false },
                    icon = { Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.mcapp_more)) },
                    label = { Text(stringResource(R.string.mcapp_more), fontSize = 10.sp) },
                    colors = NavigationBarItemDefaults.colors(selectedIconColor = Indigo, selectedTextColor = Indigo, indicatorColor = IndigoSoft, unselectedIconColor = Muted, unselectedTextColor = Muted)
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(padding)
        ) {
            when {
                showLogs -> LogsScreen(vm = vm, onBack = { showLogs = false })
                subPage != null -> {
                    when (subPage) {
                        SubPage.Properties -> PropertiesScreen(vm = vm, onBack = { subPage = null })
                        SubPage.Network -> NetworkScreen(vm = vm, onBack = { subPage = null })
                        SubPage.Backup -> BackupScreen(vm = vm, onBack = { subPage = null })
                        SubPage.DownloadHelp -> DownloadHelpScreen(vm = vm, onBack = { subPage = null })
                        SubPage.MtGuide -> MtGuideScreen(onBack = { subPage = null })
                        SubPage.KeepAlive -> KeepAliveScreen(vm = vm, onBack = { subPage = null })
                        SubPage.OpLevelGuide -> OpLevelGuideScreen(
                            onBack = { subPage = null },
                            onNavigateProperties = { subPage = SubPage.Properties },
                            onNavigatePlugins = { subPage = SubPage.Plugins }
                        )
                        SubPage.Diagnostics -> DiagnosticsScreen(vm = vm, onBack = { subPage = null })
                        SubPage.Plugins -> PluginsScreen(vm = vm)
                        SubPage.ServerIcon -> ServerIconScreen(vm = vm, onBack = { subPage = null })
                        SubPage.CrashReports -> CrashReportsScreen(vm = vm, onBack = { subPage = null })
                        SubPage.More -> MoreScreen(
                            onNetwork = { subPage = SubPage.Network },
                            onDiagnostics = { subPage = SubPage.Diagnostics },
                            onKeepAlive = { subPage = SubPage.KeepAlive },
                            onHelp = { subPage = SubPage.DownloadHelp },
                            onCrashReports = { subPage = SubPage.CrashReports }
                        )
                        null -> {}
                    }
                }
                else -> when (tab) {
                    McTab.Dashboard -> DashboardScreen(
                        vm = vm,
                        onShowDownloadHelp = { subPage = SubPage.DownloadHelp },
                        onShowDiagnostics = { subPage = SubPage.Diagnostics },
                        onImportServer = { subPage = SubPage.Backup }
                    )
                    McTab.Download -> DownloadScreen(
                        vm = vm,
                        onShowDownloadHelp = { subPage = SubPage.DownloadHelp }
                    )
                    McTab.ServerManagement -> ServerManagementScreen(
                        vm = vm,
                        onPlugins = { subPage = SubPage.Plugins },
                        onProperties = { subPage = SubPage.Properties },
                        onIcon = { subPage = SubPage.ServerIcon },
                        onBackup = { subPage = SubPage.Backup }
                    )
                    McTab.Players -> PlayersScreen(
                        vm = vm,
                        onNavigateProperties = { subPage = SubPage.Properties },
                        onNavigateOpGuide = { subPage = SubPage.OpLevelGuide }
                    )
                    McTab.Files -> FileManagerScreen(vm = vm, onOpenMtGuide = { subPage = SubPage.MtGuide })
                    McTab.Terminal -> TerminalScreen(vm = vm)
                    McTab.Settings -> SettingsScreen(
                        vm = vm,
                        onNavigate = { subPage = it }
                    )
                }
            }
        }

        // 软件更新对话框（全局，覆盖所有页面）
        UpdateDialog(vm = vm)
        val crashContent = currentCrashContent
        val crashAnalysis = currentCrashAnalysis
        if (crashContent != null && crashAnalysis != null) CrashReportDialog(crashContent, crashAnalysis, vm::clearCrashContent)
    }
}
