package com.mineserve.mobile.widget

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.mineserve.mobile.MainActivity
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.R
import com.mineserve.mobile.data.LocaleManager
import com.mineserve.mobile.data.StartupPhase
import com.mineserve.mobile.data.WidgetPreferences
import com.mineserve.mobile.data.WidgetUpdater
import com.mineserve.mobile.service.McForegroundService

/**
 * Android 下拉控制中心快捷设置磁贴（Quick Settings Tile）：
 * - 实时展示当前激活服务器名称与运行副标题（运行中 · 人数 / 启动中 / 待机 / 停止中 / 已停止）
 * - 严格尊重「允许快捷操作」开关：关闭时点击打开 App，开启时支持锁屏 `unlockAndRun` 安全启停
 * - 防连点重入：启动/停止过渡期点击给出提示而非重复派发启动任务
 */
class ServerTileService : TileService() {

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(LocaleManager.wrap(base))
    }

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val app = McApplication.get(this)
        val config = app.repository.currentConfig()
        val activeCore = config.installedCores.find { it.name == config.activeCoreName }
        if (activeCore == null || !WidgetPreferences.areActionsEnabled(this)) {
            openMainActivity()
            return
        }
        val toggleAction = { performServerToggle() }
        if (isLocked) {
            unlockAndRun(toggleAction)
        } else {
            toggleAction()
        }
    }

    private fun performServerToggle() {
        val app = McApplication.get(this)
        val state = app.repository.serverState.value
        val isStarting = (state.isRunning && state.runningSinceMs == 0L) ||
            app.termuxRuntime.isStartupPending() ||
            WidgetUpdater.isActionInFlight(WidgetActionReceiver.ACTION_WIDGET_START)
        val isStopping = WidgetUpdater.isActionInFlight(WidgetActionReceiver.ACTION_WIDGET_STOP)

        if (isStarting || isStopping) {
            WidgetUpdater.showToast(this, getString(R.string.qs_tile_busy_hint))
            refreshTile()
            return
        }

        val action = if (state.isRunning) {
            WidgetActionReceiver.ACTION_WIDGET_STOP
        } else {
            WidgetActionReceiver.ACTION_WIDGET_START
        }
        val busyHintRes = if (state.isRunning) {
            R.string.widget_feedback_stopping
        } else {
            R.string.widget_feedback_starting
        }
        if (!McForegroundService.enqueueWidgetAction(this, action)) {
            WidgetUpdater.showToast(this, getString(R.string.widget_feedback_service_failed))
            return
        }
        WidgetUpdater.markActionBusy(this, action, getString(busyHintRes), timeoutMs = 20_000L)
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val app = McApplication.get(this)
        val config = app.repository.currentConfig()
        val state = app.repository.serverState.value
        val activeCore = config.installedCores.find { it.name == config.activeCoreName }
        val isStarting = (state.isRunning && state.runningSinceMs == 0L) ||
            app.termuxRuntime.isStartupPending() ||
            WidgetUpdater.isActionInFlight(WidgetActionReceiver.ACTION_WIDGET_START)
        val isStopping = WidgetUpdater.isActionInFlight(WidgetActionReceiver.ACTION_WIDGET_STOP)

        val label = activeCore?.name ?: getString(R.string.qs_tile_default_label)
        val subtitle = when {
            activeCore == null -> getString(R.string.qs_tile_no_server)
            isStopping -> getString(R.string.widget_btn_stopping)
            isStarting -> getString(R.string.widget_status_short_starting)
            state.isRunning -> getString(R.string.qs_tile_running_players, state.onlinePlayers, state.maxPlayers)
            state.standbyActive -> getString(R.string.qs_tile_standby)
            state.startupPhase == StartupPhase.Failed -> getString(R.string.widget_status_short_failed)
            else -> getString(R.string.widget_status_short_stopped)
        }

        tile.icon = Icon.createWithResource(this, R.drawable.ic_qs_server_tile)
        tile.label = label
        tile.state = when {
            activeCore == null -> Tile.STATE_UNAVAILABLE
            state.isRunning || isStarting -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            tile.stateDescription = subtitle
        }
        tile.contentDescription = "$label · $subtitle"
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openMainActivity() {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                4099,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        /** 主动通知系统重绘快捷磁贴（即使桌面未放 AppWidget 也会生效）。 */
        fun requestTileUpdate(context: Context) {
            val appContext = context.applicationContext
            runCatching {
                requestListeningState(
                    appContext,
                    ComponentName(appContext, ServerTileService::class.java)
                )
            }
        }
    }
}
