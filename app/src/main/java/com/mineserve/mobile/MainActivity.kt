package com.mineserve.mobile

import android.util.Log
import android.view.WindowManager
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import com.mineserve.mobile.ui.McApp
import com.mineserve.mobile.ui.theme.MineServeMobileTheme
import com.mineserve.mobile.service.McForegroundService

class MainActivity : ComponentActivity() {

    companion object {
        /** 见 onCreate 里的授权入口。 */
        const val EXTRA_REQUEST_VPN = "request_vpn"
        /** 应用外 AI 悬浮窗点击直达 AI 智能体对话页。 */
        const val EXTRA_OPEN_AI_AGENT = "open_ai_agent"

        private const val TAG = "MainActivity"
    }

    // Android 13+ 通知权限运行时申请
    private val notifPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* 用户拒绝仅影响通知可见性，前台服务仍可保活 */ }

    /**
     * 语言覆盖：Activity 的 Context 必须自己套一层，否则 `stringResource` 拿到的是
     * 系统语言而不是应用内选择的语言。切换语言时调用 `recreate()`，
     * 会重新走这里，从而让整棵树按新语言重建。
     */
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.mineserve.mobile.data.LocaleManager.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // 立刻从冷启动预览主题切回正式应用主题，避免 DecorView 保留启动图标背景。
        setTheme(R.style.Theme_MineServeMobile)
        super.onCreate(savedInstanceState)
        // 提高 UI 线程调度优先级：后台大游戏（如原神）会把 CPU 吃满，
        // 默认优先级下主线程时间片被挤占导致页面卡顿；与前台游戏体验保持一致的提权。
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY)
        } catch (_: Exception) {}
        // EasyTier 的 VPN 授权入口：带 --ez request_vpn true 启动时弹一次系统授权框。
        // 这条路径不只给调试用 —— 将来从桌面组件/通知跳回来补授权也走它，因为
        // establish() 拿不到授权时只会返回 null，不给任何可诊断的错误。
        if (intent?.getBooleanExtra(EXTRA_REQUEST_VPN, false) == true) {
            com.mineserve.mobile.server.tunnel.easytier.EasyTierEngine
                .prepareIntent(this)
                ?.let { runCatching { startActivity(it) } }
        }
        lifecycleScope.launch {
            val repo = McApplication.get(this@MainActivity).repository
            combine(repo.configFlow, repo.serverState) { config, server ->
                config.keepScreenOnWhileRunning && server.isRunning
            }.collect { keepOn ->
                if (keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = androidx.activity.SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT
            )
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // 三键导航默认强制半透明对比度遮罩，关闭后才是全透明
            window.isNavigationBarContrastEnforced = false
        }
        // Android 9–14 统一异形屏/挖孔延伸模式，与 Android 15+ 默认行为保持一致，避免横屏黑边
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            window.attributes = lp
        }
        ensureNotificationPermission()
        // 高刷新率：见 applyHighestRefreshRate() 的说明
        applyHighestRefreshRate()
        // 更新通知点击进入：通知带 open_update extra，通知 MainActivity 打开更新对话框
        if (intent?.getBooleanExtra("open_update", false) == true) {
            McApplication.get().requestOpenUpdate()
        }
        // 应用外 AI 悬浮窗点击进入：直达 AI 智能体页
        if (intent?.getBooleanExtra(EXTRA_OPEN_AI_AGENT, false) == true) {
            McApplication.get().requestOpenAiAgent()
        }
        setContent {
            // 主题包与外观自定义均是全局状态：切换后这里重组，整棵树同步换肤（不重建 Activity）。
            val skinState by com.mineserve.mobile.McApplication.get(this@MainActivity)
                .skinRepository.state.collectAsState()
            MineServeMobileTheme(
                skin = skinState.active,
                assetsPrewarmed = skinState.activeAssetsReady,
                glassEnabled = skinState.glassEnabled,
                appearance = skinState.appearance,
                customBackdrop = skinState.customBackdrop,
                customBlurredBackdrop = skinState.customBlurredBackdrop
            ) {
                // 显式给出书写方向：虽然 Compose 会从 Configuration 推断，但这里再钉一次，
                // 保证「切到波斯语 → 整棵树（含弹窗、抽屉这类子组合）立即 RTL」不依赖平台推断。
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalLayoutDirection provides
                        if (com.mineserve.mobile.data.LocaleManager.isRtl(this@MainActivity)) {
                            androidx.compose.ui.unit.LayoutDirection.Rtl
                        } else {
                            androidx.compose.ui.unit.LayoutDirection.Ltr
                        }
                ) {
                    McApp()
                }
            }
        }
    }

    /**
     * 让窗口使用设备当前分辨率下的最高刷新率（90/120/144Hz）。
     *
     * 优先筛选与当前显示模式相同物理分辨率（physicalWidth × physicalHeight）的模式，
     * 避免在支持多分辨率切换的设备上误切分辨率；再从中选刷新率最高的模式。
     * 失败只记日志，不影响启动。
     */
    private fun applyHighestRefreshRate() {
        try {
            val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            } ?: return
            val modes = display.supportedModes
            if (modes.isEmpty()) return
            val currentMode = display.mode
            val sameResolutionModes = if (currentMode != null) {
                modes.filter {
                    it.physicalWidth == currentMode.physicalWidth &&
                        it.physicalHeight == currentMode.physicalHeight
                }
            } else {
                emptyList()
            }
            val candidates = sameResolutionModes.ifEmpty { modes.toList() }
            val best = candidates.maxByOrNull { it.refreshRate } ?: return
            val attrs = window.attributes
            // 已经是最高刷新率就不动，避免多余的模式切换闪烁
            if (best.refreshRate <= display.refreshRate + 0.5f) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                attrs.preferredDisplayModeId = best.modeId
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                attrs.preferredRefreshRate = best.refreshRate
            }
            window.attributes = attrs
            Log.i(TAG, "applyHighestRefreshRate: 申请 ${best.refreshRate}Hz (modeId=${best.modeId})")
        } catch (e: Exception) {
            Log.w(TAG, "applyHighestRefreshRate failed: ${e.message}")
        }
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            runCatching {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_REQUEST_VPN, false)) {
            com.mineserve.mobile.server.tunnel.easytier.EasyTierEngine
                .prepareIntent(this)
                ?.let { runCatching { startActivity(it) } }
        }
        if (intent.getBooleanExtra("open_update", false)) {
            McApplication.get().requestOpenUpdate()
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_AI_AGENT, false)) {
            McApplication.get().requestOpenAiAgent()
        }
    }

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch {
            runCatching { McApplication.get(this@MainActivity).skinRepository.restoreTrimmedAssetsIfNeeded() }
        }
    }

    override fun onResume() {
        super.onResume()
        // 文件管理权限只能在设置页里给（Android 11+ 没有运行时对话框），
        // 用户返回时这里重新判定一次：可用则全局状态流立即翻转，界面随之刷新。
        // 判定含落盘探测，故放在 IO 线程；ProviderHealth 也属于只读的 PackageManager 查询。
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            com.mineserve.mobile.data.StorageAccess.refresh(this@MainActivity)
            com.mineserve.mobile.data.ProviderHealth.check(this@MainActivity)
        }
        lifecycleScope.launch {
            val config = McApplication.get(this@MainActivity).repository.configFlow.first()
            try {
                if (config.keepStatusOverlay) {
                    // 授权页返回时服务可能还没完成启动，确保服务存在并让它重新挂载悬浮窗。
                    if (McForegroundService.isRunning) {
                        startService(Intent(this@MainActivity, McForegroundService::class.java).apply {
                            action = McForegroundService.ACTION_REFRESH_KEEP_ALIVE
                        })
                    } else {
                        McApplication.get(this@MainActivity).startForegroundService(
                            Intent(this@MainActivity, McForegroundService::class.java).apply {
                                action = McForegroundService.ACTION_START
                            }
                        )
                    }
                } else if (McForegroundService.isRunning) {
                    startService(Intent(this@MainActivity, McForegroundService::class.java).apply {
                        action = McForegroundService.ACTION_REFRESH_KEEP_ALIVE
                    })
                }
            } catch (e: Exception) {
                // Android 12–17：若 configFlow.first() 挂起期间页面已切到后台，
                // startForegroundService / startService 可能抛 ForegroundServiceStartNotAllowedException。
                Log.w(TAG, "onResume 同步前台服务跳过: ${e.message}")
            }
        }
    }
}
