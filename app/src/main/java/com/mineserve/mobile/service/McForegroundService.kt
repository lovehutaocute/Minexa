package com.mineserve.mobile.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.net.wifi.WifiManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.mineserve.mobile.MainActivity
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.R
import com.mineserve.mobile.data.AutomationScheduler
import com.mineserve.mobile.data.EventLogStore
import com.mineserve.mobile.data.InstallStep
import com.mineserve.mobile.data.StartupPhase
import com.mineserve.mobile.data.StepStatus
import com.mineserve.mobile.data.WidgetEventType
import com.mineserve.mobile.runtime.ConsoleLineParser
import com.mineserve.mobile.runtime.TermuxRuntime
import com.mineserve.mobile.server.BackupManager
import com.mineserve.mobile.server.ExternalBackupStore
import com.mineserve.mobile.server.McServerController
import com.mineserve.mobile.server.StandbyPingManager
import com.mineserve.mobile.server.StandbyTarget
import com.mineserve.mobile.server.sendSaveWorld
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 前台服务：MC 进程托管 + 日志 socket 服务端 + 保活
 *
 * 关键点：
 * 1. onStartCommand 返回 START_STICKY → 系统在资源充足时会自动重启 Service
 * 2. foregroundServiceType=specialUse (Android 13+) 已在 manifest 声明
 * 3. WakeLock + WifiLock 防止 CPU/网络休眠
 * 4. onTaskRemoved：用户划掉任务时尝试通过非精确闹钟重启（Android 12+ 不允许精确闹钟）
 * 5. onCreate 中恢复保活状态并校验托管进程是否仍在运行
 */
class McForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var termux: TermuxRuntime
    private lateinit var backupManager: BackupManager

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    /** 锁偏好缓存：由 configFlow 订阅更新，避免每次同步锁都读一次 DataStore。 */
    @Volatile private var keepCpuWakelock = true
    @Volatile private var keepWifiLock = true
    /** 最近一次探测到的 MC 进程存活与启动在途状态，供配置/隧道/玩家变化时重新同步锁。 */
    @Volatile private var mcAlive = false
    @Volatile private var mcStarting = false
    @Volatile private var hasOnlinePlayers = false
    @Volatile private var hasActiveTunnel = false
    @Volatile private var standbyActiveCached = false
    @Volatile private var heartbeatArmed: Boolean? = null
    // ponytail: one active server process, so one service-wide backup lock is enough.
    @Volatile private var autoBackupRunning = false
    @Volatile private var cachedDirName: String? = null
    /** 是否已调用过 startForeground（幂等护栏，见 [ensureForeground]） */
    @Volatile private var foregroundStarted = false
    /**
     * 用户主动点了「停止服务」。
     *
     * onDestroy 里默认会补一次重启闹钟（防止被系统回收后一睡不醒），但用户
     * 手动停止时必须不补 —— 否则「停止」按钮会变成 5 秒后自动复活。
     */
    @Volatile private var stopRequestedByUser = false
    @Volatile private var lastNotifStandbyPort: Int? = null

    /**
     * 常驻通知正文来自 `getString`，Service 的 base Context 不走 Application 那层覆盖，
     * 必须自己套一次，否则应用内切了语言、通知仍是系统语言。
     */
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(com.mineserve.mobile.data.LocaleManager.wrap(base))
    }

    private val watchdogStarted = java.util.concurrent.atomic.AtomicBoolean(false)
    private val thermalTransitionHandler: (
        com.mineserve.mobile.runtime.ThermalTransition,
        com.mineserve.mobile.runtime.ThermalSnapshot
    ) -> Unit = { transition, snap ->
        handleThermalTransition(transition, snap)
    }
    private val chatRegex = Regex("<([A-Za-z0-9_]{1,16})>\\s*(.+)$")
    private val joinRegex = Regex(":\\s*([A-Za-z0-9_]{1,16})(?:\\[[^\\]]*\\])?\\s+(?:has\\s+)?joined the game")
    private val leaveRegex = Regex(":\\s*([A-Za-z0-9_]{1,16})(?:\\[[^\\]]*\\])?\\s+(?:has\\s+)?left the game")
    private val pnxJoinRegex = Regex("(?:^|[: ]\\s*)([A-Za-z0-9_]{1,16})(?:\\[[^]]*])?\\s+logged in with entity id", RegexOption.IGNORE_CASE)
    private val pnxLeaveRegex = Regex("(?:^|[: ]\\s*)([A-Za-z0-9_]{1,16})(?:\\[[^]]*])?\\s+disconnected(?:[: ]|$)", RegexOption.IGNORE_CASE)
    private val bdsJoinRegex = Regex("Player connected:\\s*([^,\\r\\n]+?)\\s*(?:,\\s*xuid:\\s*\\d+)?\\s*$", RegexOption.IGNORE_CASE)

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        termux = McApplication.get(this).termuxRuntime
        backupManager = BackupManager(termux)
        // 抬前台提到 onCreate 最前面（原来只在 onStartCommand 调）：
        // AMS 从 startForegroundService() 起只给 5 秒，而冷启动时
        // Application.onCreate（崩溃规则加载、主题 JSON 解析）已经吃掉大半预算。
        // 低端机（线上是 Android 10 的 EMUI）上任何一点主线程工作都会把这里推过线，
        // 结果就是 RemoteServiceException("did not then call Service.startForeground()")。
        // 下面所有初始化都挪到 startForeground 之后，5 秒计时优先清掉。
        ensureForeground()
        scope.launch {
            McApplication.get(this@McForegroundService).repository.configFlow
                .map { it.keepStatusOverlay }
                .distinctUntilChanged()
                .collect { enabled -> syncOverlay(enabled) }
        }
        scope.launch {
            val app = McApplication.get(this@McForegroundService)
            combine(app.repository.configFlow, app.repository.serverState) { config, state -> config.keepStatusOverlay to state }
                .collect { (enabled, state) -> if (enabled) StatusOverlay.update(state.cpuPercent, state.usedMemoryMb) }
        }
        scope.launch {
            val app = McApplication.get(this@McForegroundService)
            app.repository.configFlow
                .map { it.keepCpuWakelock to it.keepWifiLock }
                .distinctUntilChanged()
                .collect { (cpu, wifi) ->
                    keepCpuWakelock = cpu
                    keepWifiLock = wifi
                    // 配置变更立即生效：按当前 MC 存活状态重新同步锁。
                    syncLocks(mcAlive, mcStarting)
                }
        }
        scope.launch {
            McApplication.get(this@McForegroundService).repository.serverState
                .map { it.onlinePlayers > 0 }
                .distinctUntilChanged()
                .collect { hasPlayers ->
                    hasOnlinePlayers = hasPlayers
                    syncLocks(mcAlive, mcStarting)
                }
        }
        scope.launch {
            val tm = McApplication.get(this@McForegroundService).tunnelManager
            combine(
                tm.frpState,
                tm.playitState,
                tm.stunState,
                tm.easyTierState,
                tm.frpProfileStates
            ) { frp, playit, stun, easyTier, profiles ->
                KeepAliveLockPolicy.hasAnyActiveTunnel(frp, playit, stun, easyTier, profiles.values)
            }
                .distinctUntilChanged()
                .collect { activeTunnel ->
                    hasActiveTunnel = activeTunnel
                    syncLocks(mcAlive, mcStarting)
                }
        }
        scope.launch {
            McApplication.get(this@McForegroundService).repository.configFlow
                .map { Triple(it.standbyAutoWakeEnabled, it.activeCoreName, it.localPort) }
                .distinctUntilChanged()
                .collect { syncStandbyState() }
        }
        // 移到 IO 线程，避免主线程阻塞导致 ANR
        scope.launch { detectSurvivingProcess() }
        // 解析 list/tps 命令回复并写入 serverState：
        // 该解析原先只在 UI 层（McViewModel）进行，App 退后台后桌面组件数据会停更。
        startConsoleParsing()
        McApplication.get(this).thermalMonitor.addTransitionListener(thermalTransitionHandler)
    }

    private fun handleThermalTransition(
        transition: com.mineserve.mobile.runtime.ThermalTransition,
        snap: com.mineserve.mobile.runtime.ThermalSnapshot
    ) {
        val tempStr = snap.batteryTempC?.let { String.format(java.util.Locale.US, " (%.1f°C)", it) }.orEmpty()
        when (transition) {
            is com.mineserve.mobile.runtime.ThermalTransition.ThrottlingEntered -> {
                val lvl = thermalLevelCn(transition.level)
                val msg = "设备进入温控降频：$lvl$tempStr，CPU 性能受限可能导致 TPS 下降，建议加强散热或降低视距"
                termux.emitLog("[thermal] 警告：$msg")
                cachedDirName?.let { dir ->
                    EventLogStore.add(this, dir, WidgetEventType.SYSTEM, "温控告警", "$lvl$tempStr")
                }
                AutomationEventCoordinator.onThermalThrottle(this, transition.level)
            }
            is com.mineserve.mobile.runtime.ThermalTransition.ThrottlingEscalated -> {
                val lvl = thermalLevelCn(transition.current)
                val msg = "设备温控降频升级：$lvl$tempStr，请注意机身散热"
                termux.emitLog("[thermal] 严重警告：$msg")
                cachedDirName?.let { dir ->
                    EventLogStore.add(this, dir, WidgetEventType.SYSTEM, "温控升级", "$lvl$tempStr")
                }
                AutomationEventCoordinator.onThermalThrottle(this, transition.current)
            }
            is com.mineserve.mobile.runtime.ThermalTransition.Recovered -> {
                termux.emitLog("[thermal] 设备温度已回落，退出温控降频状态$tempStr")
            }
            com.mineserve.mobile.runtime.ThermalTransition.None -> Unit
        }
    }

    private fun thermalLevelCn(level: com.mineserve.mobile.runtime.ThermalLevel): String = when (level) {
        com.mineserve.mobile.runtime.ThermalLevel.Normal -> "正常"
        com.mineserve.mobile.runtime.ThermalLevel.Light -> "轻度发热"
        com.mineserve.mobile.runtime.ThermalLevel.Moderate -> "中度降频"
        com.mineserve.mobile.runtime.ThermalLevel.Severe -> "严重降频"
        com.mineserve.mobile.runtime.ThermalLevel.Critical -> "临界过热"
    }

    private fun startConsoleParsing() {
        scope.launch {
            McApplication.get(this@McForegroundService).repository.configFlow.collect { config ->
                cachedDirName = config.installedCores.find { it.name == config.activeCoreName }?.dirName
            }
        }
        scope.launch {
            termux.consoleFlow.collect { line ->
                try {
                    // 状态类解析统一走共享解析器，与 ViewModel 用同一份逻辑、同一份正则。
                    val signals = ConsoleLineParser.parse(line)
                    val repo = McApplication.get(this@McForegroundService).repository
                    signals.players?.let { p ->
                        repo.updateServerState { it.copy(onlinePlayers = p.online, maxPlayers = p.max) }
                    }
                    signals.tps?.let { value ->
                        repo.updateServerState {
                            it.copy(tps = value, healthPercent = ((value / 20.0) * 100).toInt().coerceIn(0, 100))
                        }
                    }
                    // 启动完成检测下沉：App 退后台后无人设置 runningSinceMs，
                    // 桌面组件会一直停留在"启动中"。
                    if (signals.isReady) {
                        repo.updateServerState { st ->
                            if (!st.isRunning || st.startupPhase == StartupPhase.Ready) st
                            else st.copy(
                                startupPhase = StartupPhase.Ready,
                                runningSinceMs = st.runningSinceMs.takeIf { it > 0L }
                                    ?: android.os.SystemClock.elapsedRealtime()
                            )
                        }
                        AutomationEventCoordinator.onServerReady(this@McForegroundService)
                    }
                    recordWidgetEvents(line)
                } catch (_: Exception) {
                }
            }
        }
    }

    /** 玩家进离服与聊天公告写入事件日志组件的数据源。 */
    private fun recordWidgetEvents(line: String) {
        val dir = cachedDirName ?: return
        val context = this@McForegroundService
        val lt = line.indexOf('<')
        if (lt >= 0 && line.indexOf('>', lt + 2) > 0) {
            chatRegex.find(line)?.let {
                EventLogStore.add(context, dir, WidgetEventType.CHAT, it.groupValues[1], it.groupValues[2])
            }
        }
        if (line.contains("joined the game")) {
            joinRegex.find(line)?.let {
                val player = it.groupValues[1]
                EventLogStore.add(context, dir, WidgetEventType.JOIN, player)
                markPlayerOnlineOnJoin(context)
                AutomationEventCoordinator.onPlayerJoined(context, player)
            }
        }
        if (line.contains("left the game")) {
            leaveRegex.find(line)?.let {
                EventLogStore.add(context, dir, WidgetEventType.LEAVE, it.groupValues[1])
            }
        }
        if (line.contains("logged in with entity id", ignoreCase = true)) {
            pnxJoinRegex.find(line)?.let {
                val player = it.groupValues[1]
                EventLogStore.add(context, dir, WidgetEventType.JOIN, player)
                markPlayerOnlineOnJoin(context)
                AutomationEventCoordinator.onPlayerJoined(context, player)
            }
        }
        if (line.contains("disconnected", ignoreCase = true)) {
            pnxLeaveRegex.find(line)?.let {
                EventLogStore.add(context, dir, WidgetEventType.LEAVE, it.groupValues[1])
            }
        }
        if (line.contains("Player connected", ignoreCase = true)) {
            bdsJoinRegex.find(line)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { player ->
                markPlayerOnlineOnJoin(context)
                AutomationEventCoordinator.onPlayerJoined(context, player)
            }
        }
    }

    /** 玩家进服时立即标记至少 1 人在线，使 McWifi 按需锁无需等待下一次 list 轮询即可就位。 */
    private fun markPlayerOnlineOnJoin(context: Context) {
        McApplication.get(context).repository.updateServerState { st ->
            if (st.onlinePlayers > 0) st else st.copy(onlinePlayers = 1)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 无条件先抬前台：**任何**一条经 startForegroundService 进来的 intent（含 ACTION_STOP、
        // 将来新增的 action、以及 null intent）都会在 AMS 里重新挂上 5 秒计时，
        // 漏掉一次就抛 ForegroundServiceDidNotStartInTimeException 杀进程。
        ensureForeground()
        when (intent?.action) {
            ACTION_START -> {
                stopRequestedByUser = false
                StandbyPingManager.stopAll()
                scope.launch {
                    syncLocksFromConfig()
                    refreshServerStatusNow()
                }
            }
            ACTION_SYNC_STANDBY -> {
                stopRequestedByUser = false
                scope.launch { syncStandbyState() }
            }
            ACTION_REFRESH_KEEP_ALIVE -> {
                scope.launch { syncOverlayFromConfig() }
            }
            ACTION_REFRESH_STATUS -> {
                scope.launch { refreshServerStatusNow() }
            }
            ACTION_HEARTBEAT -> {
                // 保活心跳（AlarmManager 每 10 分钟一次）。它的唯一职责是「让进程活着」：
                // 进程已被系统冻结/回收时，这条闹钟会把 App 重新拉起来并恢复前台，
                // 顺带重持唤醒锁、补一次状态刷新。
                if (!KeepAliveWatchdog.isEnabled(this)) {
                    // 用户关闭保活后残留的闹钟（取消与投递之间的竞态）：不续排。
                    // 没有服务端在跑时顺手收摊，别让服务空转耗电；
                    // 服务端还在跑就保持现状 —— 停服务会连带影响服务器。
                    val alive = runCatching { termux.isMcRunning() }.getOrDefault(false)
                    Log.i(TAG, "heartbeat received: keepAlive=false, mcAlive=$alive")
                    if (!alive && !termux.isStartupPending() && stopSelfResult(startId)) {
                        stopForegroundInternal()
                        return START_NOT_STICKY
                    }
                } else {
                    // 必须在这里显式续排：ensureForeground 只做一次副作用（已经在前面统一调用过），
                    // 不补这一句心跳链走完一次就断了。
                    scope.launch {
                        syncLocksFromConfig()
                        refreshServerStatusNow()
                        val standby = standbyActiveCached || StandbyPingManager.activeTarget() != null
                        val rearmed = KeepAliveLockPolicy.shouldScheduleHeartbeat(true, mcAlive || mcStarting, standby)
                        if (rearmed) {
                            heartbeatArmed = true
                            KeepAliveWatchdog.schedule(this@McForegroundService)
                        } else {
                            heartbeatArmed = false
                            KeepAliveWatchdog.cancel(this@McForegroundService)
                        }
                        Log.i(
                            TAG,
                            "heartbeat ok: mcAlive=$mcAlive, mcStarting=$mcStarting, standby=$standby, rearmed=$rearmed, wakeLock=${wakeLock?.isHeld == true}, wifiLock=${wifiLock?.isHeld == true}"
                        )
                    }
                }
            }
            ACTION_WIDGET_ACTION -> {
                // 桌面组件/定时闹钟的长任务统一在这里执行。
                //
                // 为什么不能让 BroadcastReceiver 自己 goAsync() 跑完：启动服务端（含下载、
                // apt 安装）、打包世界备份都是分钟级操作，而 BroadcastReceiver 的
                // PendingResult 有硬性时限（前台 10s / 后台 60s），超时系统会判定 ANR
                // 并杀掉 App 进程——正在运行的 MC 会跟着一起死。
                // 交给前台服务后既没有时限，也顺带拿到了前台保活。
                val action = intent.getStringExtra(EXTRA_WIDGET_ACTION)
                val scheduleAction = intent.getStringExtra(EXTRA_SCHEDULE_ACTION)
                scope.launch {
                    runWidgetOrScheduleAction(action, scheduleAction)
                }
            }
            ACTION_AUTOMATION_TASK -> {
                // 自动化定时任务（备份/重启/广播/自定义命令/开关服）同样不能在广播回调里跑。
                val taskId = intent.getStringExtra(EXTRA_AUTOMATION_TASK_ID)
                val runNow = intent.getBooleanExtra(EXTRA_AUTOMATION_RUN_NOW, false)
                scope.launch { runAutomationTask(taskId, runNow) }
            }
            ACTION_STOP -> {
                stopRequestedByUser = true
                StandbyPingManager.stopAll()
                // 用户主动停止：撤掉保活闹钟，别再把它拉回来。
                KeepAliveWatchdog.cancel(this)
                scope.launch {
                    // 必须 try/finally：stopMc() 内部写 stdin、读 /proc、kill 任一步抛出都会
                    // 跳过下面两行，而此处 stopRequestedByUser 已置 true、闹钟也已取消，
                    // 结果就是「用户点了停止，前台通知和运行中状态却永远挂着」。
                    try {
                        termux.stopMc()
                    } catch (e: Throwable) {
                        Log.w(TAG, "ACTION_STOP: stopMc 抛出，仍继续收尾: ${e.message}")
                    } finally {
                        runCatching { stopForegroundInternal() }
                        stopSelf()
                    }
                }
                return START_NOT_STICKY
            }
            else -> {
                // null intent（系统重启）或其他 action：前台已在方法开头统一抬起
            }
        }
        // START_STICKY：进程被杀后系统会在资源充足时尝试重启 Service
        return START_STICKY
    }

    /**
     * 抬到前台。
     *
     * **不能**用「已在前台就 return」的方式来幂等：每一次 `startForegroundService()` 都会在
     * AMS 侧重新给这个 ServiceRecord 挂上 5 秒计时（fgRequired/fgWaiting），只有再调一次
     * `startForeground()` 才会清掉。若服务本来就在前台、这里因布尔标志直接返回，
     * 计时照样走完，系统抛 `ForegroundServiceDidNotStartInTimeException`
     * 杀掉整个进程 —— 正在跑的 MC 一起没。
     *
     * 所以 startForeground 每次进来都调（重复调用等于更新通知，无副作用）；
     * 排闹钟、同步锁、起 watchdog 这些真正的副作用只在首次执行。
     */
    private fun ensureForeground() {
        val alreadyForeground = foregroundStarted
        // 通知通道在 Application 里异步创建；若服务先一步被系统拉起，这里幂等补建一次
        runCatching { McApplication.get(this).ensureNotificationChannels() }
        val notif = runCatching {
            buildNotification(getString(R.string.notif_title_running), getString(R.string.notif_text_running))
        }.getOrNull()
        if (notif == null || !tryStartForeground(notif)) {
            // 进不了前台（厂商拦截、FGS 类型权限被拒、通知通道被删）时不能把异常抛回
            // onStartCommand：服务会崩，进程里的 MC 也跟着死；而且 AMS 的计时仍在，
            // 5 秒后照样 RemoteServiceException。主动收摊，交给重启闹钟按退避重试。
            Log.e(TAG, "进不了前台，停止服务等待重启闹钟")
            runCatching { stopSelf() }
            return
        }
        if (alreadyForeground) return
        foregroundStarted = true
        // 保活心跳闹钟改为按服务器/待机存活态按需挂载，不再在空闲期无条件定时唤醒 CPU。
        // detectSurvivingProcess() 与 syncLocks() 会在完成探测后按实际状态挂载或撤消闹钟。
        // 配置读取（DataStore）移到 IO 线程，避免主线程磁盘 I/O。
        // 注意：这里只按「MC 是否在跑」决定是否持锁，没有服务器时不再空持唤醒锁。
        scope.launch { syncLocksFromConfig() }
        // 启动 socket 监听 + 健康 watchdog
        startWatchdog()
        // 授权页返回、厂商系统延迟刷新 AppOps 时，前一次挂载可能发生得太早。
        scope.launch {
            kotlinx.coroutines.delay(500L)
            syncOverlayFromConfig()
        }
    }

    /**
     * 真正调 `startForeground`，返回是否进了前台。
     *
     * 带类型的重载在部分机型上会因为 `foregroundServiceType` 与 manifest 声明不是子集、
     * 或厂商额外加了运行时校验而抛异常。这类失败不该直接放弃：两参重载不校验类型，
     * 用它再试一次，只要成功一次 AMS 的 5 秒计时就清掉了。
     */
    private fun tryStartForeground(notif: Notification): Boolean {
        val ok = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // Android 14+ 必须显式传入 FGS 类型（已移除 dataSync，统一 specialUse）
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        }
        if (ok.isSuccess) return true
        Log.e(TAG, "startForeground(带类型) 失败，退回无类型重载: ${ok.exceptionOrNull()?.message}", ok.exceptionOrNull())
        return runCatching { startForeground(NOTIF_ID, notif) }
            .onFailure { e -> Log.e(TAG, "startForeground 兜底也失败: ${e.message}", e) }
            .isSuccess
    }

    private fun stopForegroundInternal() {
        StatusOverlay.hide(this)
        releaseLocks()
        stopForeground(STOP_FOREGROUND_REMOVE)
        // 标志必须跟着复位：服务实例在 stopSelf() 生效前还活着，这期间若有
        // startForegroundService 进来，遗留的 true 会让下一次真的漏掉 startForeground。
        foregroundStarted = false
    }

    /**
     * 在服务的作用域内执行组件动作 / 定时任务。
     *
     * 这些动作都是分钟级的（启动服务端含下载与 apt 安装、打包世界备份、
     * 定时开停服），绝不能留在 BroadcastReceiver 的 goAsync 里跑——见
     * [ACTION_WIDGET_ACTION] 的说明。这里失败一律只记日志 + 发事件通知，
     * 不让异常冒出去杀掉服务进程。
     */
    private suspend fun runWidgetOrScheduleAction(widgetAction: String?, scheduleAction: String?) {
        val app = McApplication.get(this)
        try {
            if (widgetAction != null) {
                com.mineserve.mobile.widget.WidgetActionReceiver.dispatchWidgetAction(this, widgetAction)
            } else if (scheduleAction != null) {
                com.mineserve.mobile.widget.WidgetActionReceiver.dispatchScheduleAction(this, scheduleAction)
                // 触发后按最新配置重注册下一次（配置可能已被修改）。
                // 放在动作之后：与用户操作路径一致，且此时读到的就是最新配置。
                runCatching {
                    com.mineserve.mobile.data.ScheduleManager.register(
                        this, app.repository.configFlow.first()
                    )
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "组件动作执行失败: $widgetAction$scheduleAction", e)
            runCatching {
                com.mineserve.mobile.data.ServerEventNotifier.notify(
                    app,
                    app.getString(R.string.notif_schedule_start_fail_title),
                    app.getString(R.string.notif_schedule_start_fail_text, e.message ?: ""),
                    com.mineserve.mobile.data.ServerEventNotifier.ID_SCHEDULE_FAIL, 1
                )
            }
        }
    }

    /**
     * 执行自动化任务：手动触发单条执行，闹钟触发按同刻到点批量顺序执行。
     */
    private suspend fun runAutomationTask(taskId: String?, runNow: Boolean = false) {
        try {
            if (runNow && !taskId.isNullOrBlank()) {
                AutomationRunner.runTaskNow(this, taskId)
            } else {
                AutomationRunner.runScheduledDueTasks(this, taskId)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "定时任务调度异常: $taskId", e)
        }
    }

    /**
     * 启动后检测：APP 重启后是否有"上次存活"的 MC 进程
     */
    private fun detectSurvivingProcess() {
        val running = try { termux.isMcRunning() } catch (e: Exception) { false }
        val startupPending = termux.isStartupPending()
        // 只有确实有 MC 进程存活或启动在途时才持锁：避免「没跑服务器也长期占用 CPU/Wi-Fi 锁」。
        syncLocks(running, startupPending)
        if (running) {
            Log.i(TAG, "Detected surviving MC process, will reattach to log stream")
            McApplication.get(this).repository.updateServerState {
                // A user-triggered start already owns the startup state. Do not
                // turn it into "running" before the console reports readiness.
                if (termux.isStartupPending() ||
                    (it.isRunning && it.runningSinceMs == 0L) ||
                    (it.startupPhase != StartupPhase.Idle && it.startupPhase != StartupPhase.Ready)
                ) {
                    return@updateServerState it
                }
                // The original launch log is not replayed after an app restart.
                // Restore the timestamp so the dashboard cannot remain in the
                // perpetual "starting" state after reattaching.
                it.copy(
                    isRunning = true,
                    startupPhase = StartupPhase.Ready,
                    runningSinceMs = it.runningSinceMs.takeIf { since -> since > 0L }
                        ?: android.os.SystemClock.elapsedRealtime()
                )
            }
        } else {
            // 服务被系统重启后新进程的 ServerState 是初始“已停止”，状态无变化
            // 不会触发 diff 钩子；而组件上仍是陈旧的“运行中”，这里必须主动补刷。
            com.mineserve.mobile.data.WidgetUpdater.refresh(this)
        }
    }

    /** 立即同步一次服务端状态：更新存活状态，并向运行中的服务端发起 list/tps 查询。 */
    private suspend fun refreshServerStatusNow() {
        val alive = try { termux.isMcRunning() } catch (e: Exception) { false }
        // 启动尚未落地（还在装依赖/修环境/下载核心，或刚 spawn 的几百毫秒里）时，
        // 「进程不在」不能作为「已停止」的依据 —— 否则 UI 会在启动中/已停止之间闪跳。
        val startupPending = termux.isStartupPending()
        syncLocks(alive, startupPending)
        val app = McApplication.get(this@McForegroundService)
        app.repository.updateServerState {
            when {
                alive -> it.copy(isRunning = true)
                // 启动在途：保持现状，既不改成已停止，也不无中生有地设成运行中。
                startupPending -> it
                else -> it.copy(isRunning = false, runningSinceMs = 0L, tps = 0.0, cpuPercent = null, usedMemoryMb = 0L)
            }
        }
        val isReadyNow = app.repository.serverState.value.let {
            it.isRunning && (it.runningSinceMs > 0L || it.startupPhase == StartupPhase.Ready)
        }
        if (alive && isReadyNow) {
            try {
                val config = runCatching { app.repository.configFlow.first() }.getOrNull()
                if (config != null) {
                    termux.sendCommand("list")
                    if (config.installedCores.any {
                            it.name == config.activeCoreName && it.core == com.mineserve.mobile.data.ServerCore.Paper
                        }
                    ) {
                        termux.sendCommand("tps")
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "refreshServerStatusNow query failed: ${e.message}")
            }
        }
        // 状态可能没变化（diff 钩子不触发），仅亮屏且桌面存在组件时补刷组件。
        if (isDeviceInteractive()) {
            com.mineserve.mobile.data.WidgetUpdater.refresh(this@McForegroundService)
        }
    }

    /**
     * 健康 watchdog：检查 MC 进程是否存活并同步唤醒锁/组件。
     *
     * 频率策略（空闲降频）：
     *  - 运行中（`isRunning`）或上轮探测到进程存活时，每 30 秒探一次 `/proc`，
     *    以便尽快发现「服务器刚退出」；
     *  - 明确空闲（未运行且上次也没探到进程）时，改为每 60 秒探一次，
     *    不再每 30 秒空跑一次 `/proc` 扫描。
     * 服务器运行时每 60 秒（2 个 tick）发送 list 命令获取玩家数，Paper 核心附带 tps。
     */
    private fun startWatchdog() {
        // 只跑一条 watchdog：每条重复启动都会多一个「每 30 秒 list/tps」的轮询源。
        if (!watchdogStarted.compareAndSet(false, true)) return
        val job = scope.launch {
            var tick = 0
            while (true) {
                // 一轮巡检的任何异常都不能让循环退出。逃出这条 launch 会走进程级
                // uncaught handler 崩掉整个 App（正在跑的 MC 一起没）；即便被吞，
                // watchdogStarted 已经是 true，ensureForeground 再调 startWatchdog()
                // 会被 compareAndSet 挡回，锁同步 / 玩家数 / 自动备份从此静默停摆。
                try {
                    val app = McApplication.get(this@McForegroundService)
                    // 运行中、或状态可能陈旧（上轮探到存活）时每 tick 都探；否则隔一个 tick 探。
                    val shouldProbe = app.repository.serverState.value.isRunning || mcAlive || tick % 2 == 0
                    if (shouldProbe) {
                        val alive = try { termux.isMcRunning() } catch (e: Exception) { false }
                        // 「启动在途」期间（装依赖 / 修 rootfs / 下载核心 / 刚 spawn 的缓冲期）
                        // 进程本来就不在，不能据此判停止，也不该释放唤醒锁。
                        val startupPending = termux.isStartupPending()
                        // 锁跟随 MC 实际存活状态：CPU 锁按进程/启动持锁，Wi-Fi 低延迟锁按需在有玩家或穿透时升级。
                        syncLocks(alive, startupPending)
                        app.repository.updateServerState {
                            when {
                                alive -> {
                                    // A live Java process is not proof that the server has finished loading.
                                    // The console's ready signal sets runningSinceMs once the core is usable.
                                    it.copy(isRunning = true)
                                }
                                startupPending -> it
                                else -> it.copy(isRunning = false, runningSinceMs = 0L)
                            }
                        }
                        // 仅在服务器已真正启动就绪后，每 60 秒（2 个 tick）发送一次查询命令获取真实数据；
                        // 启动中（如 BDS 转译加载期间）提前发 list 会污染控制台或干扰启动状态判断。
                        val readyNow = app.repository.serverState.value.let {
                            it.isRunning && (it.runningSinceMs > 0L || it.startupPhase == StartupPhase.Ready)
                        }
                        val interactive = isDeviceInteractive()
                        val pollConsole = KeepAliveLockPolicy.shouldPollConsoleStatus(tick, interactive)
                        if (alive && readyNow) {
                            try {
                                val config = runCatching {
                                    app.repository.configFlow.first()
                                }.getOrNull()
                                if (config != null) {
                                    // 每个 watchdog tick（30s）均检查自动备份与 WebDAV 计划窗口，消除 60s 粒度误差
                                    maybeAutoBackup(config)
                                    maybeWebDavScheduledSync(config)
                                    if (pollConsole) {
                                        // list 命令获取在线玩家数（所有核心支持）
                                        termux.sendCommand("list")
                                        // Paper 核心仅在亮屏交互态额外发送 tps 命令
                                        if (KeepAliveLockPolicy.shouldQueryTps(interactive) &&
                                            config.selectedCore == com.mineserve.mobile.data.ServerCore.Paper
                                        ) {
                                            termux.sendCommand("tps")
                                        }
                                    }
                                }
                            } catch (e: Exception) {
                                Log.w(TAG, "watchdog query failed: ${e.message}")
                            }
                        }
                        // 仅在服务器运行中且处于亮屏交互态时触发组件刷新（WidgetUpdater 内部同时校验桌面是否存在组件）。
                        if (alive && interactive) {
                            com.mineserve.mobile.data.WidgetUpdater.refresh(this@McForegroundService)
                        }
                        val st = app.repository.serverState.value
                        if (alive) {
                            runCatching { app.thermalMonitor.sampleNow() }
                        }
                        AutomationEventCoordinator.onWatchdogSample(
                            context = this@McForegroundService,
                            isRunning = alive,
                            isReady = st.startupPhase == StartupPhase.Ready || st.runningSinceMs > 0L,
                            onlinePlayers = st.onlinePlayers,
                            tps = st.tps
                        )
                        syncStandbyState(alive = alive, startupPending = startupPending)
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    Log.e(TAG, "watchdog tick failed: ${e.message}", e)
                }
                tick++
                kotlinx.coroutines.delay(30_000L)
            }
        }
        // 协程真的退出（取消除外）时复位标记，否则这把锁会一直关着、巡检再也起不来
        job.invokeOnCompletion { cause ->
            if (cause != null && cause !is kotlinx.coroutines.CancellationException) {
                watchdogStarted.set(false)
                Log.e(TAG, "watchdog 异常退出，已复位标记以便重建: ${cause.message}")
            }
        }
    }

    /** 按配置周期触发自动备份（服务器运行时由 watchdog 调用，严格按设定分钟数触发，不叠加隐藏偏移）。 */
    private fun maybeAutoBackup(config: com.mineserve.mobile.data.McConfig) {
        val active = config.installedCores.find { it.name == config.activeCoreName } ?: return
        val intervalMinutes = config.autoBackupIntervalMin
        if (intervalMinutes <= 0 || autoBackupRunning) return
        val intervalMs = intervalMinutes.toLong() * 60_000L
        if (!ExternalBackupStore.hasPermission(this)) {
            termux.emitLog("[backup] 自动备份跳过：未授予外部存储访问权限")
            return
        }
        val prefs = getSharedPreferences("auto_backup", MODE_PRIVATE)
        val key = "last_${active.dirName}_${config.autoBackupType.name}"
        val nowMs = System.currentTimeMillis()
        val lastStartMs = prefs.getLong(key, 0L)
        // 允许 15 秒巡检相位宽限（watchdog 每 30s 检查一次），同时用触发开始时间记账，避免打包耗时造成周期漂移
        val elapsed = nowMs - lastStartMs
        if (lastStartMs > 0L && elapsed >= 0L && elapsed < (intervalMs - 15_000L).coerceAtLeast(60_000L)) {
            return
        }
        autoBackupRunning = true
        val triggerStartMs = nowMs
        // 连续失败计数：失败日志降频（仅首次失败打控制台），避免外部目录不可写时刷屏
        val failKey = "fail_${active.dirName}_${config.autoBackupType.name}"
        scope.launch {
            try {
                val typeName = config.autoBackupType.displayName
                termux.emitLog("[backup] 正在自动$typeName: ${active.name}")
                termux.sendSaveWorld(active.core)
                kotlinx.coroutines.delay(1_800L)
                val path = when (config.autoBackupType) {
                    com.mineserve.mobile.data.AutoBackupType.World -> backupManager.backupWorldToExternal(
                        active.dirName,
                        BackupManager.BackupOrigin.Automatic,
                        config.maxSnapshots
                    )
                    com.mineserve.mobile.data.AutoBackupType.Custom -> backupManager.backupCustomToExternal(
                        active.dirName,
                        config.backupScopeItems.ifEmpty { setOf(com.mineserve.mobile.data.BackupScopeItem.Worlds) },
                        active.core.displayName,
                        BackupManager.BackupOrigin.Automatic,
                        config.maxSnapshots
                    )
                    com.mineserve.mobile.data.AutoBackupType.Server -> backupManager.backupServerToExternal(
                        active.dirName,
                        active.core.displayName,
                        BackupManager.BackupOrigin.Automatic,
                        config.maxSnapshots
                    )
                }
                // 使用触发开始时间记账，避免打包耗时（如 150MB 耗时数十秒）把下次备份越推越晚
                prefs.edit().putLong(key, triggerStartMs).apply()
                if (path != null) {
                    prefs.edit().putInt(failKey, 0).apply()
                    termux.emitLog("[backup] 自动备份完成: ${java.io.File(path).name}")
                    if (config.webDavEnabled) {
                        WebDavBackupWorker.enqueueOneShot(this@McForegroundService, config)
                    }
                } else {
                    reportAutoBackupFailure(prefs, failKey, "外部目录不可写或没有可备份的数据")
                }
            } catch (e: Exception) {
                prefs.edit().putLong(key, triggerStartMs).apply()
                reportAutoBackupFailure(prefs, failKey, e.message ?: "未知错误")
            } finally {
                autoBackupRunning = false
            }
        }
    }

    /** 前台守护运行时兜底检查 WebDAV 计划窗口，确保短分钟间隔与每日固定时刻在厂商省电策略下也能准时触发。 */
    private fun maybeWebDavScheduledSync(config: com.mineserve.mobile.data.McConfig) {
        if (!config.webDavEnabled || config.webDavUrl.isBlank()) return
        val lastSuccess = com.mineserve.mobile.server.WebDavBackupSyncer.readLastSuccessTimeMs(this)
        if (com.mineserve.mobile.server.WebDavBackupSyncer.isSyncDue(config, lastSuccess)) {
            WebDavBackupWorker.enqueueOneShot(this, config)
        }
    }

    /** 记录一次自动备份失败；仅首次失败打控制台，后续降频到 logcat，避免日志刷屏。 */
    private fun reportAutoBackupFailure(prefs: android.content.SharedPreferences, failKey: String, reason: String) {
        val fails = prefs.getInt(failKey, 0) + 1
        prefs.edit().putInt(failKey, fails).apply()
        val message = "[backup] 自动备份失败: $reason"
        if (fails == 1) {
            termux.emitLog(message)
        } else {
            Log.w(TAG, "$message（连续第 $fails 次，已降频）")
        }
    }

    /**
     * 按「MC 进程是否存活」同步唤醒锁 + Wi-Fi 锁。
     *
     * 关键修复：**只有真有 MC 进程在跑时才持锁**。
     * 旧实现只要前台服务在前台就无条件 acquire()，于是「App 启动 → 3 秒自动拉起保活服务
     * → 从未开过服务器」也会长期霸占 PARTIAL_WAKE_LOCK 与 FULL_LOW_LATENCY Wi-Fi 锁，
     * 这是待机耗电的最大来源。现在锁随进程存活状态加/放：
     *  - 服务器运行时持锁 → 熄屏后仍能接收玩家连接（原有效果不变）；
     *  - 服务器未运行时释放 → 待机不再空耗电。
     * 前台服务与常驻通知保持不变，用户无感知。
     */
    /**
     * 锁状态的互斥保护。
     *
     * [syncLocks] 至少有 5 个调用点（配置订阅、refreshServerStatusNow、watchdog、
     * syncLocksFromConfig 等），全都在 `Dispatchers.IO` 的协程里并发执行。两个线程
     * 同时通过 `wakeLock?.isHeld != true` 判断会各建一个 WakeLock，后赋值的覆盖字段、
     * 先拿到的失去引用永久持锁；反向时序下则是重复 release 抛 under-locked。
     * [releaseLocks] 与它改同一组字段，必须共用同一把锁。
     */
    private val lockGuard = Any()

    private fun syncLocks(alive: Boolean, starting: Boolean = false): Unit = synchronized(lockGuard) {
        mcAlive = alive
        mcStarting = starting
        val decision = KeepAliveLockPolicy.decideLocks(
            mcAlive = alive,
            startupPending = starting,
            keepCpuWakelock = keepCpuWakelock,
            keepWifiLock = keepWifiLock,
            onlinePlayers = if (hasOnlinePlayers) 1 else 0,
            hasActiveTunnel = hasActiveTunnel
        )

        if (decision.holdWakeLock) {
            if (wakeLock?.isHeld != true) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "MineServeMobile::McWake"
                ).apply { acquire() }
            }
        } else {
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = null
        }

        if (decision.holdWifiLock) {
            if (wifiLock?.isHeld != true) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
                wifiLock = wm.createWifiLock(
                    mode,
                    "MineServeMobile::McWifi"
                ).apply { acquire() }
            }
        } else {
            wifiLock?.let { if (it.isHeld) it.release() }
            wifiLock = null
        }

        syncHeartbeatSchedule(alive || starting, standbyActiveCached)
    }

    private fun syncHeartbeatSchedule(aliveOrStarting: Boolean, standbyActive: Boolean) {
        val wantArmed = KeepAliveLockPolicy.shouldScheduleHeartbeat(
            keepAliveEnabled = KeepAliveWatchdog.isEnabled(this),
            mcAliveOrStarting = aliveOrStarting,
            standbyActive = standbyActive
        )
        if (wantArmed == heartbeatArmed) return
        heartbeatArmed = wantArmed
        if (wantArmed) {
            KeepAliveWatchdog.schedule(this)
        } else {
            KeepAliveWatchdog.cancel(this)
        }
    }

    private fun isDeviceInteractive(): Boolean = runCatching {
        (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
    }.getOrDefault(true)

    /** 首次同步锁状态：读一次配置（缓存偏好）并按当前 MC 存活情况加/放锁。 */
    private suspend fun syncLocksFromConfig() {
        val app = McApplication.get(this)
        runCatching { app.repository.configFlow.first() }.getOrNull()?.let { config ->
            keepCpuWakelock = config.keepCpuWakelock
            keepWifiLock = config.keepWifiLock
        }
        val alive = try { termux.isMcRunning() } catch (e: Exception) { false }
        val starting = termux.isStartupPending()
        syncLocks(alive, starting)
    }

    private fun releaseLocks(): Unit = synchronized(lockGuard) {
        wakeLock?.let { if (it.isHeld) it.release() }
        wifiLock?.let { if (it.isHeld) it.release() }
    }

    private suspend fun syncOverlayFromConfig() {
        val enabled = McApplication.get(this).repository.configFlow.first().keepStatusOverlay
        syncOverlay(enabled)
    }

    private fun syncOverlay(enabled: Boolean) {
        if (enabled) StatusOverlay.show(this) else StatusOverlay.hide(this)
    }

    /**
     * 用户从最近任务划掉 APP 时触发
     * Android 12+ 不允许在后台启动 FGS，使用非精确闹钟延迟重启
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // 划掉任务时进程即将终止：按 MC 实际存活状态落一次组件终态，
        // 避免组件在进程死后长期显示“运行中”。
        val alive = runCatching { termux.isMcRunning() }.getOrDefault(false)
        // 启动在途时进程本来就不在：此刻划掉任务不代表服务端没起来，
        // 保持现状交给下次进程启动时的 detectSurvivingProcess 重新判定。
        val startupPending = termux.isStartupPending()
        McApplication.get(this).repository.updateServerState { st ->
            if (alive || startupPending) st else st.copy(isRunning = false, runningSinceMs = 0L)
        }
        com.mineserve.mobile.data.WidgetUpdater.refresh(this)
        // 划掉卡片后大部分国产 ROM 会立刻杀进程，而且 START_STICKY 在「用户主动划掉」
        // 场景下不一定生效。先把「1.5 秒后重新拉起」的闹钟立好，进程死掉之后由系统
        // 重新拉起 —— 这是划掉卡片后唯一还能自救的路径。
        //
        // 旧实现用 `PendingIntent.getService` 排这个闹钟：targetSdk ≥ 26 时后台
        // `startService()` 会被系统拒绝（异常抛在 system_server 侧，App 完全不知情），
        // 闹钟到点了但服务永远起不来 —— 表现就是「划掉之后再也没保活」。
        // KeepAliveWatchdog 统一改用 getForegroundService，并带重启退避防止死循环。
        if (KeepAliveWatchdog.isEnabled(this)) {
            KeepAliveWatchdog.scheduleRestart(this)
            Log.i(TAG, "onTaskRemoved: mcAlive=$alive, 已排重启闹钟")
        } else {
            Log.i(TAG, "onTaskRemoved: mcAlive=$alive, 保活已关闭，不排重启")
        }
    }

    private fun buildNotification(title: String, content: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pi = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, getString(R.string.notif_channel_id))
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            // 部分 ROM 会把「延迟显示」的前台通知当成后台服务处理并提前清理，
            // IMMEDIATE 让通知立刻上屏，服务同时立刻算作前台。
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private suspend fun syncStandbyState(alive: Boolean? = null, startupPending: Boolean? = null) {
        val isAlive = alive ?: runCatching { termux.isMcRunning() }.getOrDefault(false)
        val pending = startupPending ?: termux.isStartupPending()
        val app = McApplication.get(this)
        val repo = app.repository
        val config = runCatching { repo.configFlow.first() }.getOrNull() ?: return

        if (isAlive || pending || !config.standbyAutoWakeEnabled || stopRequestedByUser) {
            StandbyPingManager.stopAll()
            standbyActiveCached = false
            syncHeartbeatSchedule(isAlive || pending, false)
            repo.updateServerState { st ->
                if (!st.standbyActive && st.standbyPort == null) st
                else st.copy(standbyActive = false, standbyPort = null)
            }
            updateStandbyNotification(null)
            return
        }

        val target = StandbyPingManager.targetFor(config, termux)
        if (target == null) {
            StandbyPingManager.stopAll()
            standbyActiveCached = false
            syncHeartbeatSchedule(isAlive || pending, false)
            repo.updateServerState { st ->
                if (!st.standbyActive && st.standbyPort == null) st
                else st.copy(standbyActive = false, standbyPort = null)
            }
            updateStandbyNotification(null)
            return
        }

        if (StandbyPingManager.isStandbyActive(target.dirName) && StandbyPingManager.activeTarget() == target) {
            standbyActiveCached = true
            syncHeartbeatSchedule(isAlive || pending, true)
            return
        }

        // Low-power standby keeps WakeLock & WifiLock released while listening lightly on port.
        standbyActiveCached = true
        syncLocks(false, false)
        StandbyPingManager.startStandby(
            target = target,
            onLog = { termux.emitLog(it) },
            onBindFailed = { failedTarget, e ->
                Log.w(TAG, "Standby bind failed on ${failedTarget.port}: ${e.message}")
                standbyActiveCached = false
                syncHeartbeatSchedule(mcAlive || mcStarting, false)
                repo.updateServerState { it.copy(standbyActive = false, standbyPort = null) }
                updateStandbyNotification(null)
            },
            onWake = { wokeTarget ->
                handleStandbyWake(wokeTarget)
            }
        )
        repo.updateServerState { st ->
            if (st.standbyActive && st.standbyPort == target.port) st
            else st.copy(standbyActive = true, standbyPort = target.port)
        }
        updateStandbyNotification(target.port)
    }

    private fun handleStandbyWake(target: StandbyTarget) {
        val app = McApplication.get(this)
        val repo = app.repository
        repo.updateServerState { it.copy(standbyActive = false, standbyPort = null) }
        updateStandbyNotification(null)
        scope.launch {
            try {
                val latestConfig = repo.configFlow.first()
                if (!latestConfig.standbyAutoWakeEnabled) return@launch
                if (termux.isMcRunning() || termux.isStartupPending()) return@launch
                Log.i(TAG, "Standby auto-wake triggered for ${target.serverName} (${target.port})")
                val controller = app.serverController
                controller.start(latestConfig, userInitiated = false)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Standby auto-wake start failed: ${e.message}", e)
                termux.emitLog("[standby] 自动唤醒启动失败: ${e.message}")
            }
        }
    }

    private fun updateStandbyNotification(standbyPort: Int?) {
        if (!foregroundStarted || lastNotifStandbyPort == standbyPort) return
        lastNotifStandbyPort = standbyPort
        val notif = if (standbyPort != null) {
            buildNotification(
                getString(R.string.notif_title_standby),
                getString(R.string.notif_text_standby, standbyPort)
            )
        } else {
            buildNotification(
                getString(R.string.notif_title_running),
                getString(R.string.notif_text_running)
            )
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        runCatching { nm?.notify(NOTIF_ID, notif) }
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        runCatching { McApplication.get(this).thermalMonitor.removeTransitionListener(thermalTransitionHandler) }
        StandbyPingManager.stopAll()
        // 非用户主动停止 → 补一次「5 秒后拉起」的闹钟。心跳最长 10 分钟才来一次，
        // 这里补短的能让服务立刻回来；重启过于频繁时 KeepAliveWatchdog 会自行退避。
        if (!stopRequestedByUser && KeepAliveWatchdog.isEnabled(this)) {
            KeepAliveWatchdog.scheduleRestart(this, 5_000L)
        }
        scope.cancel()
        releaseLocks()
        StatusOverlay.hide(this)
        AiAgentSystemOverlay.hide(this)
    }

    override fun onTimeout(startId: Int) {
        Log.w(TAG, "收到系统 FGS onTimeout(startId=$startId)，主动结束前台服务避免 RemoteServiceException")
        stopForegroundInternal()
        stopSelf(startId)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "收到系统 FGS onTimeout(startId=$startId, fgsType=$fgsType)，主动结束前台服务避免 RemoteServiceException")
        stopForegroundInternal()
        stopSelf(startId)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val NOTIF_ID = 1001
        const val ACTION_START = "com.mineserve.mobile.action.START"
        const val ACTION_STOP = "com.mineserve.mobile.action.STOP"
        const val ACTION_SYNC_STANDBY = "com.mineserve.mobile.action.SYNC_STANDBY"
        const val ACTION_REFRESH_KEEP_ALIVE = "com.mineserve.mobile.action.REFRESH_KEEP_ALIVE"
        const val ACTION_REFRESH_STATUS = "com.mineserve.mobile.action.REFRESH_STATUS"
        /** 保活心跳（由 [KeepAliveWatchdog] 的闹钟投递）。 */
        const val ACTION_HEARTBEAT = KeepAliveWatchdog.ACTION_HEARTBEAT
        /** 执行一个桌面组件动作（组件/闹钟 Receiver 把长任务转交到这里）。 */
        const val ACTION_WIDGET_ACTION = "com.mineserve.mobile.action.WIDGET_ACTION"
        /** 要执行的组件动作名（[com.mineserve.mobile.widget.WidgetActionReceiver] 的 ACTION_*）。 */
        const val EXTRA_WIDGET_ACTION = "widget_action"
        /** 定时任务动作名（[com.mineserve.mobile.data.ScheduleManager] 的 ACTION_*）。 */
        const val EXTRA_SCHEDULE_ACTION = "schedule_action"
        /** 执行一条自动化定时任务（按 id 从配置里取任务）。 */
        const val ACTION_AUTOMATION_TASK = "com.mineserve.mobile.action.AUTOMATION_TASK"
        /** 要执行的自动化任务 id（[com.mineserve.mobile.data.AutomationTask.id]）。 */
        const val EXTRA_AUTOMATION_TASK_ID = "automation_task_id"
        /** 是否为手动「立即执行」 */
        const val EXTRA_AUTOMATION_RUN_NOW = "automation_run_now"
        private const val TAG = "McForegroundService"

        /** 服务是否在运行（供保活检查） */
        @Volatile
        var isRunning: Boolean = false

        /**
         * 把一个桌面组件动作交给前台服务执行。
         *
         * 组件 Receiver 的 onReceive 必须立刻返回：这些动作是分钟级的，
         * 留在广播回调（含 goAsync 的 PendingResult）里会被系统判定超时并杀进程。
         */
        fun enqueueWidgetAction(context: Context, action: String): Boolean {
            val intent = Intent(context, McForegroundService::class.java)
                .setAction(ACTION_WIDGET_ACTION)
                .putExtra(EXTRA_WIDGET_ACTION, action)
            return startServiceSafely(context, intent)
        }

        /** 把一个定时任务动作交给前台服务执行（理由同 [enqueueWidgetAction]）；返回是否成功发起启动。 */
        fun enqueueScheduleAction(context: Context, scheduleAction: String): Boolean {
            val intent = Intent(context, McForegroundService::class.java)
                .setAction(ACTION_WIDGET_ACTION)
                .putExtra(EXTRA_SCHEDULE_ACTION, scheduleAction)
            return startServiceSafely(context, intent)
        }

        /** 把一条自动化定时任务交给前台服务执行；返回是否成功发起启动。 */
        fun enqueueAutomationTask(context: Context, taskId: String, runNow: Boolean = false): Boolean {
            val intent = Intent(context, McForegroundService::class.java)
                .setAction(ACTION_AUTOMATION_TASK)
                .putExtra(EXTRA_AUTOMATION_TASK_ID, taskId)
                .putExtra(EXTRA_AUTOMATION_RUN_NOW, runNow)
            return startServiceSafely(context, intent)
        }

        /**
         * 拉起服务：已在前台就 startService，否则 startForegroundService。
         * 厂商限制导致抛异常时只记日志，不让广播/闹钟回调崩溃。
         */
        fun syncStandby(context: Context) {
            val intent = Intent(context, McForegroundService::class.java)
                .setAction(ACTION_SYNC_STANDBY)
            startServiceSafely(context, intent)
        }

        private fun startServiceSafely(context: Context, intent: Intent): Boolean = try {
            if (isRunning) context.startService(intent)
            else context.startForegroundService(intent)
            true
        } catch (e: Exception) {
            Log.w(TAG, "无法启动前台服务执行动作: ${e.message}")
            false
        }
    }
}
