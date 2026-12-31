package com.mineserve.mobile.data

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.mineserve.mobile.MainActivity
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.R
import com.mineserve.mobile.widget.ConsoleWidget
import com.mineserve.mobile.widget.EventLogWidget
import com.mineserve.mobile.widget.EventLogWidgetService
import com.mineserve.mobile.widget.ModPluginWidget
import com.mineserve.mobile.widget.ModPluginWidgetService
import com.mineserve.mobile.widget.OverviewWidget
import com.mineserve.mobile.widget.WidgetActionReceiver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * 桌面组件刷新分发器：
 *  - 总览/控制台由 serverState + config 构建静态 RemoteViews；
 *  - 事件日志/模组插件仅更新外壳（列表数据由各自 RemoteViewsService 提供）。
 *  - 支持按钮点击后的瞬时状态提示（如“保存中…”、“已发送保存指令”），到期自动恢复。
 */
object WidgetUpdater {
    private const val DEBOUNCE_MS = 300L
    private const val DEFAULT_HINT_DURATION_MS = 3_500L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var pending = false
    @Volatile private var lastPushAtMs = 0L

    /** 各动作的忙碌截止时间（支持并发动作互不覆盖），到期自动失效避免卡死。 */
    private val busyDeadlines = ConcurrentHashMap<String, Long>()

    /** 控制台副标题上的临时反馈文案（如“已发送保存指令”），超过 deadline 自动消失。 */
    @Volatile private var transientHint: String? = null
    @Volatile private var hintDeadlineMs: Long = 0L
    /** 仅在 mainHandler 线程读写，避免多线程竞态漏删回调。 */
    private var clearRunnable: Runnable? = null

    private val ALL_WIDGET_PROVIDERS: List<Class<*>> = listOf(
        OverviewWidget::class.java,
        EventLogWidget::class.java,
        ConsoleWidget::class.java,
        ModPluginWidget::class.java
    )

    /** Returns true when at least one app widget provider has pinned instances on the launcher. */
    fun hasInstalledWidgets(context: Context): Boolean {
        val manager = runCatching { AppWidgetManager.getInstance(context) }.getOrNull() ?: return false
        return ALL_WIDGET_PROVIDERS.any { provider ->
            runCatching { manager.getAppWidgetIds(ComponentName(context, provider))?.isNotEmpty() == true }
                .getOrDefault(false)
        }
    }

    /** 状态变化触发的刷新（防抖合并高频变化）。 */
    fun refresh(context: Context) {
        val appContext = context.applicationContext
        com.mineserve.mobile.widget.ServerTileService.requestTileUpdate(appContext)
        if (!hasInstalledWidgets(appContext)) return
        if (pending) return
        pending = true
        val since = System.currentTimeMillis() - lastPushAtMs
        if (since >= DEBOUNCE_MS) {
            scope.launch { pushNow(appContext) }
        } else {
            scope.launch {
                kotlinx.coroutines.delay(DEBOUNCE_MS - since)
                pushNow(appContext)
            }
        }
    }

    /** 跳过防抖立即重绘全部桌面组件（用于点击后立刻给出视觉反馈）。 */
    fun refreshNow(context: Context) {
        val appContext = context.applicationContext
        com.mineserve.mobile.widget.ServerTileService.requestTileUpdate(appContext)
        if (!hasInstalledWidgets(appContext)) return
        scope.launch { pushNow(appContext) }
    }

    /** 供快捷磁贴等外部入口查询指定动作是否正处于忙碌过渡期。 */
    fun isActionInFlight(action: String): Boolean = isActionBusy(action)

    /** 标记某个动作进入执行中状态，立即刷新控制台按钮文字并弹出 Toast。 */
    fun markActionBusy(context: Context, action: String, hint: String, timeoutMs: Long) {
        val appContext = context.applicationContext
        val deadline = System.currentTimeMillis() + timeoutMs
        busyDeadlines[action] = deadline
        transientHint = hint
        hintDeadlineMs = deadline
        scheduleNextExpiry(appContext)
        showToast(appContext, hint)
        refreshNow(appContext)
    }

    /** 结束某个动作的忙碌状态，可选展示简短结果提示并弹出 Toast。 */
    fun finishAction(
        context: Context,
        action: String,
        resultHint: String?,
        showToastMessage: Boolean = true
    ) {
        val appContext = context.applicationContext
        busyDeadlines.remove(action)
        if (!resultHint.isNullOrBlank()) {
            transientHint = resultHint
            hintDeadlineMs = System.currentTimeMillis() + DEFAULT_HINT_DURATION_MS
            if (showToastMessage) showToast(appContext, resultHint)
        }
        scheduleNextExpiry(appContext)
        refreshNow(appContext)
    }

    /** 安全地在主线程弹出短 Toast（供广播和后台服务统一调用）。 */
    fun showToast(context: Context, message: String) {
        val appContext = context.applicationContext
        mainHandler.post {
            runCatching { Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show() }
        }
    }

    private fun isActionBusy(action: String): Boolean {
        val deadline = busyDeadlines[action] ?: return false
        if (System.currentTimeMillis() >= deadline) {
            busyDeadlines.remove(action, deadline)
            return false
        }
        return true
    }

    private fun activeHint(): String? {
        val hint = transientHint ?: return null
        if (System.currentTimeMillis() >= hintDeadlineMs) {
            transientHint = null
            hintDeadlineMs = 0L
            return null
        }
        return hint
    }

    /** 统一在主线程计算所有忙碌态与提示文案中最早的过期时间并重新调度。 */
    private fun scheduleNextExpiry(appContext: Context) {
        mainHandler.post {
            clearRunnable?.let { mainHandler.removeCallbacks(it) }
            clearRunnable = null
            val now = System.currentTimeMillis()
            var nextDeadline = Long.MAX_VALUE
            busyDeadlines.entries.removeIf { it.value <= now }
            busyDeadlines.values.forEach { if (it < nextDeadline) nextDeadline = it }
            if (transientHint != null) {
                if (hintDeadlineMs <= now) {
                    transientHint = null
                    hintDeadlineMs = 0L
                } else if (hintDeadlineMs < nextDeadline) {
                    nextDeadline = hintDeadlineMs
                }
            }
            if (nextDeadline == Long.MAX_VALUE) return@post
            val delayMs = (nextDeadline - now).coerceAtLeast(0L) + 80L
            val r = Runnable {
                clearRunnable = null
                val ts = System.currentTimeMillis()
                busyDeadlines.entries.removeIf { it.value <= ts }
                if (transientHint != null && hintDeadlineMs <= ts) {
                    transientHint = null
                    hintDeadlineMs = 0L
                }
                refreshNow(appContext)
                scheduleNextExpiry(appContext)
            }
            clearRunnable = r
            mainHandler.postDelayed(r, delayMs)
        }
    }

    private suspend fun pushNow(context: Context) {
        pending = false
        lastPushAtMs = System.currentTimeMillis()
        try {
            val repo = McApplication.get(context).repository
            val state = repo.serverState.value
            val config = runCatching { repo.configFlow.first() }.getOrNull() ?: McConfig()
            val manager = AppWidgetManager.getInstance(context)
            updateProvider(context, manager, OverviewWidget::class.java) { buildOverview(context, state) }
            updateProvider(context, manager, EventLogWidget::class.java) { buildEventLogShell(context) }
            updateProvider(context, manager, ConsoleWidget::class.java) { buildConsole(context, state, config) }
            updateProvider(context, manager, ModPluginWidget::class.java) { buildModPluginShell(context) }
            // 外壳重建会覆盖 RemoteViews 的 adapter 连接；立即通知列表组件重新拉取数据，
            // 否则要等下一次事件写入或 15 分钟兜底才更新。
            notifyListChanged(context, manager, EventLogWidget::class.java, R.id.widget_event_list)
            notifyListChanged(context, manager, ModPluginWidget::class.java, R.id.widget_mod_list)
        } catch (_: Exception) {
            // Widget 刷新失败不影响服务器运行
        }
    }

    private fun notifyListChanged(context: Context, manager: AppWidgetManager, provider: Class<*>, listId: Int) {
        val ids = manager.getAppWidgetIds(ComponentName(context, provider))
        if (ids == null || ids.isEmpty()) return
        manager.notifyAppWidgetViewDataChanged(ids, listId)
    }

    private fun updateProvider(
        context: Context,
        manager: AppWidgetManager,
        provider: Class<*>,
        views: () -> RemoteViews
    ) {
        val ids = manager.getAppWidgetIds(ComponentName(context, provider))
        if (ids == null || ids.isEmpty()) return
        manager.updateAppWidget(ids, views())
    }

    /** ① 状态总览（4×1）：状态与在线人数 + TPS/内存/时长/CPU 胶囊指标 + 刷新按钮。 */
    private fun buildOverview(context: Context, state: ServerState): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_overview).apply {
            bindOverviewStatus(context, this, state)
            setTextViewText(R.id.widget_metric_tps, tpsValue(state))
            setTextViewText(R.id.widget_metric_memory, memoryValue(state))
            setTextViewText(R.id.widget_metric_uptime, uptimeValue(state))
            setTextViewText(R.id.widget_metric_cpu, cpuValue(state))
            setOnClickPendingIntent(R.id.widget_root, openAppIntent(context))
            setOnClickPendingIntent(
                R.id.widget_refresh_btn,
                widgetActionIntent(context, WidgetActionReceiver.ACTION_REFRESH_STATUS, 4002)
            )
        }

    /** ② 事件日志（4×2）：标题栏（含刷新按钮）+ 列表适配器。 */
    private fun buildEventLogShell(context: Context): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_event_log).apply {
            setRemoteAdapter(
                R.id.widget_event_list,
                Intent(context, EventLogWidgetService::class.java)
            )
            setEmptyView(R.id.widget_event_list, R.id.widget_event_empty)
            setOnClickPendingIntent(R.id.widget_event_root, openAppIntent(context))
            setOnClickPendingIntent(
                R.id.widget_event_refresh_btn,
                widgetActionIntent(context, WidgetActionReceiver.ACTION_REFRESH_STATUS, 4003)
            )
        }

    /** ③ 控制台管理（4×2）：当前服务器只读信息 + 状态徽章 + 启停 / 保存 / 备份按钮。 */
    private fun buildConsole(context: Context, state: ServerState, config: McConfig): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_console).apply {
            val core = config.installedCores.find { it.name == config.activeCoreName }
            val starting = state.isRunning && state.runningSinceMs == 0L
            val actionsEnabled = WidgetPreferences.areActionsEnabled(context)
            val hint = activeHint()

            setTextViewText(
                R.id.widget_console_title,
                core?.name ?: context.getString(R.string.widget_console_no_core)
            )

            // 副标题优先展示瞬时操作反馈，否则显示当前运行状态与人数
            val subtitle = hint ?: when {
                starting -> context.getString(R.string.widget_status_starting)
                state.isRunning -> context.getString(
                    R.string.widget_players_online,
                    state.onlinePlayers,
                    state.maxPlayers
                )
                state.startupPhase == StartupPhase.Failed -> context.getString(R.string.widget_status_failed)
                else -> context.getString(R.string.widget_status_stopped)
            }
            setTextViewText(R.id.widget_console_subtitle, subtitle)

            // 右上角状态徽章
            val (pillBg, dotColor, labelColor, labelText) = when {
                starting -> Quadruple(
                    R.drawable.widget_pill_starting,
                    R.color.widget_status_starting,
                    R.color.widget_status_starting,
                    context.getString(R.string.widget_status_short_starting)
                )
                state.isRunning -> Quadruple(
                    R.drawable.widget_pill_running,
                    R.color.widget_status_running,
                    R.color.widget_status_running,
                    context.getString(R.string.widget_status_short_running)
                )
                state.startupPhase == StartupPhase.Failed -> Quadruple(
                    R.drawable.widget_pill_stopped,
                    R.color.widget_status_stopped,
                    R.color.widget_status_stopped,
                    context.getString(R.string.widget_status_short_failed)
                )
                else -> Quadruple(
                    R.drawable.widget_pill_stopped,
                    R.color.widget_status_stopped,
                    R.color.widget_status_stopped,
                    context.getString(R.string.widget_status_short_stopped)
                )
            }
            setInt(R.id.widget_console_status_pill, "setBackgroundResource", pillBg)
            setInt(R.id.widget_console_status_dot, "setColorFilter", ContextCompat.getColor(context, dotColor))
            setTextColor(R.id.widget_console_status_label, ContextCompat.getColor(context, labelColor))
            setTextViewText(R.id.widget_console_status_label, labelText)

            setOnClickPendingIntent(R.id.widget_root, openAppIntent(context))
            bindActionButton(context, this, state, actionsEnabled)
            bindSecondaryButtons(context, this, actionsEnabled)
        }

    /** ④ 模组与插件（4×3）：标题栏（含刷新按钮）+ 列表适配器。 */
    private fun buildModPluginShell(context: Context): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_mod_plugin).apply {
            setRemoteAdapter(
                R.id.widget_mod_list,
                Intent(context, ModPluginWidgetService::class.java)
            )
            setEmptyView(R.id.widget_mod_list, R.id.widget_mod_empty)
            setOnClickPendingIntent(R.id.widget_mod_root, openAppIntent(context))
            setOnClickPendingIntent(
                R.id.widget_mod_refresh_btn,
                widgetActionIntent(context, WidgetActionReceiver.ACTION_REFRESH_STATUS, 4004)
            )
        }

    private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    private fun bindOverviewStatus(context: Context, views: RemoteViews, state: ServerState) {
        val starting = state.isRunning && state.runningSinceMs == 0L
        val statusText = when {
            starting -> context.getString(R.string.widget_status_short_starting)
            state.isRunning -> context.getString(R.string.widget_status_short_running)
            state.startupPhase == StartupPhase.Failed -> context.getString(R.string.widget_status_short_failed)
            else -> context.getString(R.string.widget_status_short_stopped)
        }
        views.setTextViewText(R.id.widget_status_text, statusText)
        val playersLabel = if (state.isRunning) {
            context.getString(R.string.widget_players_online, state.onlinePlayers, state.maxPlayers)
        } else {
            "--"
        }
        views.setTextViewText(R.id.widget_players_text, playersLabel)
        val dotColorRes = when {
            starting -> R.color.widget_status_starting
            state.isRunning -> R.color.widget_status_running
            else -> R.color.widget_status_stopped
        }
        views.setInt(R.id.widget_status_dot, "setColorFilter", ContextCompat.getColor(context, dotColorRes))
    }

    private fun bindActionButton(
        context: Context,
        views: RemoteViews,
        state: ServerState,
        enabled: Boolean
    ) {
        val running = state.isRunning
        if (running && state.runningSinceMs > 0L) {
            busyDeadlines.remove(WidgetActionReceiver.ACTION_WIDGET_START)
        }
        if (!running) {
            busyDeadlines.remove(WidgetActionReceiver.ACTION_WIDGET_STOP)
        }
        val isStarting = isActionBusy(WidgetActionReceiver.ACTION_WIDGET_START)
        val isStopping = isActionBusy(WidgetActionReceiver.ACTION_WIDGET_STOP)
        val showStopStyle = running || isStopping

        val label = when {
            isStarting -> context.getString(R.string.widget_btn_starting)
            isStopping -> context.getString(R.string.widget_btn_stopping)
            running -> context.getString(R.string.widget_btn_stop)
            else -> context.getString(R.string.widget_btn_start)
        }
        val bgRes = when {
            !enabled -> R.drawable.widget_btn_disabled
            showStopStyle -> R.drawable.widget_btn_danger
            else -> R.drawable.widget_btn
        }
        val fgColor = ContextCompat.getColor(
            context,
            if (enabled) R.color.widget_btn_primary_text else R.color.widget_btn_disabled_text
        )
        val iconRes = if (showStopStyle) R.drawable.widget_ic_stop else R.drawable.widget_ic_play

        views.setInt(R.id.widget_action_btn, "setBackgroundResource", bgRes)
        views.setImageViewResource(R.id.widget_action_icon, iconRes)
        views.setInt(R.id.widget_action_icon, "setColorFilter", fgColor)
        views.setTextViewText(R.id.widget_action_text, label)
        views.setTextColor(R.id.widget_action_text, fgColor)

        if (enabled) {
            val action = if (running) {
                WidgetActionReceiver.ACTION_WIDGET_STOP
            } else {
                WidgetActionReceiver.ACTION_WIDGET_START
            }
            views.setOnClickPendingIntent(
                R.id.widget_action_btn,
                widgetActionIntent(context, action, 4001)
            )
        } else {
            views.setOnClickPendingIntent(R.id.widget_action_btn, openAppIntent(context))
        }
    }

    private fun bindSecondaryButtons(
        context: Context,
        views: RemoteViews,
        enabled: Boolean
    ) {
        val bgRes = if (enabled) R.drawable.widget_btn_gray else R.drawable.widget_btn_disabled
        val fgColor = ContextCompat.getColor(
            context,
            if (enabled) R.color.widget_btn_secondary_text else R.color.widget_btn_disabled_text
        )

        val saveLabel = if (isActionBusy(WidgetActionReceiver.ACTION_SAVE)) {
            context.getString(R.string.widget_btn_saving)
        } else {
            context.getString(R.string.widget_btn_save_short)
        }
        views.setInt(R.id.widget_save_btn, "setBackgroundResource", bgRes)
        views.setInt(R.id.widget_save_icon, "setColorFilter", fgColor)
        views.setTextViewText(R.id.widget_save_text, saveLabel)
        views.setTextColor(R.id.widget_save_text, fgColor)
        views.setOnClickPendingIntent(
            R.id.widget_save_btn,
            if (enabled) widgetActionIntent(context, WidgetActionReceiver.ACTION_SAVE, 4014) else openAppIntent(context)
        )

        val backupLabel = if (isActionBusy(WidgetActionReceiver.ACTION_BACKUP)) {
            context.getString(R.string.widget_btn_backing_up)
        } else {
            context.getString(R.string.widget_btn_backup_short)
        }
        views.setInt(R.id.widget_backup_btn, "setBackgroundResource", bgRes)
        views.setInt(R.id.widget_backup_icon, "setColorFilter", fgColor)
        views.setTextViewText(R.id.widget_backup_text, backupLabel)
        views.setTextColor(R.id.widget_backup_text, fgColor)
        views.setOnClickPendingIntent(
            R.id.widget_backup_btn,
            if (enabled) widgetActionIntent(context, WidgetActionReceiver.ACTION_BACKUP, 4015) else openAppIntent(context)
        )
    }

    private fun tpsValue(state: ServerState): String =
        if (state.isRunning && state.tps > 0.0) String.format("%.1f", state.tps) else "--"

    private fun memoryValue(state: ServerState): String =
        if (state.isRunning && state.usedMemoryMb > 0) {
            val mb = state.usedMemoryMb
            if (mb >= 1024) String.format("%.1fG", mb / 1024.0) else "${mb}M"
        } else "--"

    private fun uptimeValue(state: ServerState): String {
        if (!state.isRunning || state.runningSinceMs <= 0L) return "--"
        val totalSec = (android.os.SystemClock.elapsedRealtime() - state.runningSinceMs) / 1000
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        return if (h > 0) "${h}h${m}m" else "${m}m"
    }

    private fun cpuValue(state: ServerState): String = (state.cpuPercent?.let { "$it%" }) ?: "--"

    private fun openAppIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun widgetActionIntent(context: Context, action: String, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, WidgetActionReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
}
