package com.mineserve.mobile.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import com.mineserve.mobile.MainActivity
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.R
import com.mineserve.mobile.data.AutomationFrequency
import com.mineserve.mobile.data.AutomationHistoryStore
import com.mineserve.mobile.data.AutomationLogEntry
import com.mineserve.mobile.data.AutomationRunStatus
import com.mineserve.mobile.data.AutomationScheduler
import com.mineserve.mobile.data.AutomationServerCondition
import com.mineserve.mobile.data.AutomationTask
import com.mineserve.mobile.data.AutomationTaskType
import com.mineserve.mobile.data.AutomationTriggerType
import com.mineserve.mobile.data.AutomationTunnelScope
import com.mineserve.mobile.data.BackupScopeItem
import com.mineserve.mobile.data.FrpLocalTarget
import com.mineserve.mobile.data.FrpProfileKind
import com.mineserve.mobile.data.FrpProfiles
import com.mineserve.mobile.data.InstalledCore
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.ServerEventNotifier
import com.mineserve.mobile.data.ServerPort
import com.mineserve.mobile.data.TunnelStatus
import com.mineserve.mobile.data.TunnelType
import com.mineserve.mobile.runtime.TermuxRuntime
import com.mineserve.mobile.server.BackupManager
import com.mineserve.mobile.server.ChunkOptimizer
import com.mineserve.mobile.server.ExternalBackupStore
import com.mineserve.mobile.server.McServerController
import com.mineserve.mobile.server.PowerNukkitXConfigManager
import com.mineserve.mobile.server.PowerNukkitXLayout
import com.mineserve.mobile.server.ServerPropertiesManager
import com.mineserve.mobile.server.WebDavBackupSyncer
import com.mineserve.mobile.server.WorldManager
import com.mineserve.mobile.server.Worlds
import com.mineserve.mobile.server.sendSaveWorld
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 自动化任务执行器：串行化执行任务、校验前置条件、展开变量并记录详细结果。
 *
 * 所有后台入口（[McForegroundService]、[AutomationTaskWorker]、[AutomationEventCoordinator]）
 * 均汇聚到本类，保证：
 * 1. 同一时刻只执行一条任务（[executionMutex]），避免同时打包备份/开关服竞争；
 * 2. 无论成功、跳过还是失败，都更新 [AutomationTask.lastRunStatus]/[lastRunMessage] 与
 *    [AutomationHistoryStore]，并立即落盘避免后台进程被系统冻结后丢失排期；
 * 3. 兼容旧版定时任务与新版事件触发任务。
 */
object AutomationRunner {

    private val executionMutex = Mutex()

    data class ExecutionOutcome(
        val status: AutomationRunStatus,
        val message: String
    )

    data class ExecutionContext(
        val playerName: String? = null,
        val triggerLabel: String = ""
    )

    /**
     * 批量处理当前所有已到点的定时任务（主闹钟与兜底 Worker 共用）。
     */
    suspend fun runScheduledDueTasks(context: Context, hintedTaskId: String? = null) {
        val app = McApplication.get(context)
        val repo = app.repository
        val initialConfig = runCatching { repo.currentConfig() }.getOrNull() ?: return
        val now = System.currentTimeMillis()

        val dueList = buildList {
            addAll(AutomationScheduler.collectDueTasks(initialConfig.automationTasks, now))
            if (!hintedTaskId.isNullOrBlank() && none { it.id == hintedTaskId }) {
                initialConfig.automationTasks
                    .firstOrNull { it.id == hintedTaskId && it.enabled && it.isScheduleTrigger }
                    ?.takeIf { it.nextRunMs <= now + AutomationScheduler.DUE_TOLERANCE_MS }
                    ?.let(::add)
            }
        }

        if (dueList.isEmpty()) {
            val normalized = AutomationScheduler.withNextRunsAssigned(initialConfig.automationTasks, now)
            if (normalized != initialConfig.automationTasks) {
                val saved = repo.updateAndSaveConfigImmediate { cfg ->
                    cfg.copy(automationTasks = AutomationScheduler.withNextRunsAssigned(cfg.automationTasks, now))
                }
                AutomationScheduler.register(context, saved.automationTasks)
            } else {
                AutomationScheduler.register(context, initialConfig.automationTasks)
            }
            return
        }

        for (taskSnapshot in dueList) {
            // 每条任务重新读一次最新配置，防止执行前任务被用户删除/关闭
            val latestConfig = runCatching { repo.currentConfig() }.getOrNull() ?: break
            val task = latestConfig.automationTasks.find { it.id == taskSnapshot.id } ?: continue
            if (!task.enabled || !task.isScheduleTrigger) continue

            val runTime = System.currentTimeMillis()
            val outcome = if (AutomationScheduler.isOverdueBeyondGrace(task, runTime)) {
                val msg = context.getString(R.string.auto_result_missed_window)
                app.termuxRuntime.emitLog("[auto] 「${task.name}」$msg")
                ExecutionOutcome(AutomationRunStatus.Skipped, msg)
            } else {
                executeSerialized(
                    context = context,
                    task = task,
                    config = latestConfig,
                    execContext = ExecutionContext(triggerLabel = context.getString(R.string.auto_trigger_schedule))
                )
            }

            val finishTime = System.currentTimeMillis()
            val updated = persistTaskOutcome(
                context = context,
                task = task,
                outcome = outcome,
                triggerLabel = context.getString(R.string.auto_trigger_schedule),
                finishTime = finishTime,
                advanceSchedule = true
            )
            AutomationScheduler.register(context, updated.automationTasks)
        }
    }

    /**
     * 用户手动点击「立即执行」：不改变未来排期（若尚未排期则补齐），也不受过期窗口影响。
     */
    suspend fun runTaskNow(context: Context, taskId: String) {
        val app = McApplication.get(context)
        val repo = app.repository
        val config = runCatching { repo.currentConfig() }.getOrNull() ?: return
        val task = config.automationTasks.find { it.id == taskId } ?: return
        val manualLabel = context.getString(R.string.auto_trigger_manual)

        val outcome = executeSerialized(
            context = context,
            task = task,
            config = config,
            execContext = ExecutionContext(triggerLabel = manualLabel)
        )
        val finishTime = System.currentTimeMillis()
        val updated = persistTaskOutcome(
            context = context,
            task = task,
            outcome = outcome,
            triggerLabel = manualLabel,
            finishTime = finishTime,
            advanceSchedule = false
        )
        AutomationScheduler.register(context, updated.automationTasks)
    }

    /**
     * 事件触发入口（由 [AutomationEventCoordinator] 调用）。
     */
    suspend fun runEventTriggeredTasks(
        context: Context,
        trigger: AutomationTriggerType,
        playerName: String? = null,
        extraFilter: (AutomationTask) -> Boolean = { true }
    ) {
        val app = McApplication.get(context)
        val repo = app.repository
        val config = runCatching { repo.currentConfig() }.getOrNull() ?: return
        val now = System.currentTimeMillis()

        val candidates = config.automationTasks.filter { task ->
            task.enabled &&
                task.triggerType == trigger &&
                extraFilter(task) &&
                (task.eventCooldownSeconds <= 0 ||
                    task.lastRunMs <= 0L ||
                    now - task.lastRunMs >= task.eventCooldownSeconds * 1000L)
        }
        if (candidates.isEmpty()) return

        val triggerLabel = triggerDisplayLabel(context, trigger)
        for (candidate in candidates) {
            val latestConfig = runCatching { repo.currentConfig() }.getOrNull() ?: break
            val task = latestConfig.automationTasks.find { it.id == candidate.id } ?: continue
            if (!task.enabled || task.triggerType != trigger) continue

            val outcome = executeSerialized(
                context = context,
                task = task,
                config = latestConfig,
                execContext = ExecutionContext(playerName = playerName, triggerLabel = triggerLabel)
            )
            persistTaskOutcome(
                context = context,
                task = task,
                outcome = outcome,
                triggerLabel = triggerLabel,
                finishTime = System.currentTimeMillis(),
                advanceSchedule = false
            )
        }
    }

    private suspend fun persistTaskOutcome(
        context: Context,
        task: AutomationTask,
        outcome: ExecutionOutcome,
        triggerLabel: String,
        finishTime: Long,
        advanceSchedule: Boolean
    ): McConfig {
        val app = McApplication.get(context)
        AutomationHistoryStore.append(
            context,
            AutomationLogEntry(
                taskId = task.id,
                taskName = task.name,
                taskType = task.type,
                triggerLabel = triggerLabel,
                status = outcome.status,
                message = outcome.message,
                timestampMs = finishTime
            )
        )

        val updated = runCatching {
            app.repository.updateAndSaveConfigImmediate { current ->
                current.copy(
                    automationTasks = current.automationTasks.map { t ->
                        if (t.id != task.id) return@map t
                        val nextMs = when {
                            !t.isScheduleTrigger -> 0L
                            advanceSchedule && t.frequency == AutomationFrequency.Once -> 0L
                            advanceSchedule -> AutomationScheduler.computeNextRun(t, finishTime)
                            t.enabled && t.nextRunMs <= 0L -> AutomationScheduler.computeNextRun(t, finishTime)
                            else -> t.nextRunMs
                        }
                        val keepEnabled = if (advanceSchedule && t.isScheduleTrigger && t.frequency == AutomationFrequency.Once) {
                            false
                        } else {
                            t.enabled
                        }
                        t.copy(
                            enabled = keepEnabled,
                            lastRunMs = finishTime,
                            nextRunMs = nextMs,
                            lastRunStatus = outcome.status,
                            lastRunMessage = outcome.message,
                            runCount = if (outcome.status == AutomationRunStatus.Success) t.runCount + 1 else t.runCount
                        )
                    }
                )
            }
        }.getOrElse { app.repository.currentConfig() }

        if (outcome.status == AutomationRunStatus.Failed) {
            runCatching {
                ServerEventNotifier.notify(
                    app,
                    app.getString(R.string.notif_schedule_fail_title),
                    app.getString(R.string.notif_schedule_fail_text, task.name, outcome.message),
                    ServerEventNotifier.ID_SCHEDULE_FAIL,
                    1
                )
            }
        }
        return updated
    }

    private suspend fun executeSerialized(
        context: Context,
        task: AutomationTask,
        config: McConfig,
        execContext: ExecutionContext
    ): ExecutionOutcome = executionMutex.withLock {
        AutomationHistoryStore.markRunning(task.id, true)
        return try {
            val skipReason = checkPreconditions(context, task)
            if (skipReason != null) {
                McApplication.get(context).termuxRuntime.emitLog("[auto] 跳过「${task.name}」：$skipReason")
                ExecutionOutcome(AutomationRunStatus.Skipped, skipReason)
            } else {
                run(context, task, config, execContext)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            McApplication.get(context).termuxRuntime.emitLog("[auto] 「${task.name}」执行失败：$msg")
            ExecutionOutcome(AutomationRunStatus.Failed, msg)
        } finally {
            AutomationHistoryStore.markRunning(task.id, false)
        }
    }

    private fun checkPreconditions(context: Context, task: AutomationTask): String? {
        val app = McApplication.get(context)
        val running = runCatching { app.termuxRuntime.isMcRunning() }.getOrDefault(false)
        val players = app.repository.serverState.value.onlinePlayers

        when (task.serverCondition) {
            AutomationServerCondition.Any -> Unit
            AutomationServerCondition.OnlyWhenRunning ->
                if (!running) return context.getString(R.string.auto_skip_not_running)
            AutomationServerCondition.OnlyWhenStopped ->
                if (running) return context.getString(R.string.auto_skip_running)
            AutomationServerCondition.OnlyWhenPlayersOnline ->
                if (!running || players <= 0) return context.getString(R.string.auto_skip_no_players)
            AutomationServerCondition.OnlyWhenNoPlayers ->
                if (running && players > 0) return context.getString(R.string.auto_skip_players_online)
        }

        if (task.requireWifi && !isOnWifi(context)) {
            return context.getString(R.string.auto_skip_no_wifi)
        }

        if (task.onlyWhenCharging || task.minBatteryPercent > 0) {
            val (charging, levelPct) = readBatteryState(context)
            if (task.onlyWhenCharging && !charging) {
                return context.getString(R.string.auto_skip_not_charging)
            }
            if (task.minBatteryPercent > 0 && !charging && levelPct in 0 until task.minBatteryPercent) {
                return context.getString(R.string.auto_skip_low_battery, levelPct, task.minBatteryPercent)
            }
        }

        return null
    }

    /**
     * 核心执行分发：保留原有 7 个动作语义并拓展保存、区块优化、日志清理、穿透控制与系统通知。
     */
    suspend fun run(
        context: Context,
        task: AutomationTask,
        config: McConfig,
        execContext: ExecutionContext = ExecutionContext()
    ): ExecutionOutcome {
        val app = McApplication.get(context)
        val repo = app.repository
        val termux = app.termuxRuntime
        val controller = app.serverController
        val core = config.installedCores.find { it.name == config.activeCoreName }

        fun requireCore(): InstalledCore =
            core ?: throw IllegalStateException(context.getString(R.string.auto_no_core))

        termux.emitLog("[auto] 执行任务「${task.name}」(${execContext.triggerLabel.ifBlank { "auto" }})")

        return when (task.type) {
            AutomationTaskType.StartServer -> {
                if (termux.isMcRunning() || termux.isStartupPending()) {
                    ExecutionOutcome(AutomationRunStatus.Skipped, context.getString(R.string.auto_skip_already_running))
                } else {
                    val c = requireCore()
                    controller.start(config, userInitiated = false)
                    ExecutionOutcome(AutomationRunStatus.Success, context.getString(R.string.auto_ok_started, c.name))
                }
            }

            AutomationTaskType.StopServer -> {
                if (!termux.isMcRunning()) {
                    ExecutionOutcome(AutomationRunStatus.Skipped, context.getString(R.string.auto_skip_not_running))
                } else {
                    val graceful = runCatching { controller.stopGracefully() }.getOrDefault(false)
                    if (!graceful && termux.isMcRunning()) {
                        runCatching { controller.stop() }
                    }
                    ExecutionOutcome(AutomationRunStatus.Success, context.getString(R.string.auto_ok_stopped))
                }
            }

            AutomationTaskType.RestartServer -> {
                val c = requireCore()
                if (termux.isMcRunning()) {
                    val warnSec = task.countdownSeconds.coerceIn(0, 300)
                    if (warnSec > 0) {
                        termux.emitLog("[auto] 计划重启：${warnSec} 秒后关闭服务器")
                        runCatching {
                            termux.sendCommand("say ${context.getString(R.string.auto_restart_warning_sec, warnSec)}")
                        }
                        delay(warnSec * 1_000L)
                    }
                    val graceful = runCatching { controller.stopGracefully() }.getOrDefault(false)
                    if (!graceful && termux.isMcRunning()) {
                        controller.stop()
                    }
                    var waited = 0
                    while (termux.isMcRunning() && waited < 30_000) {
                        delay(1_000L)
                        waited += 1_000
                    }
                }
                controller.start(config, userInitiated = false)
                ExecutionOutcome(AutomationRunStatus.Success, context.getString(R.string.auto_ok_restarted, c.name))
            }

            AutomationTaskType.WorldBackup -> {
                if (!ExternalBackupStore.hasPermission(context)) {
                    val msg = context.getString(R.string.auto_backup_no_permission)
                    ExecutionOutcome(AutomationRunStatus.Failed, msg)
                } else {
                    val c = requireCore()
                    saveWorldIfRunning(termux, c)
                    val path = BackupManager(termux).backupWorldToExternal(
                        c.dirName,
                        BackupManager.BackupOrigin.Automatic,
                        task.retentionCount
                    )
                    if (path != null && config.webDavEnabled) {
                        WebDavBackupWorker.enqueueOneShot(context, config)
                    }
                    reportBackupOutcome(context, task, path)
                }
            }

            AutomationTaskType.FullBackup -> {
                if (!ExternalBackupStore.hasPermission(context)) {
                    val msg = context.getString(R.string.auto_backup_no_permission)
                    ExecutionOutcome(AutomationRunStatus.Failed, msg)
                } else {
                    val c = requireCore()
                    saveWorldIfRunning(termux, c)
                    val path = BackupManager(termux).backupServerToExternal(
                        c.dirName,
                        c.core.displayName,
                        BackupManager.BackupOrigin.Automatic,
                        task.retentionCount
                    )
                    if (path != null && config.webDavEnabled) {
                        WebDavBackupWorker.enqueueOneShot(context, config)
                    }
                    reportBackupOutcome(context, task, path)
                }
            }

            AutomationTaskType.CustomBackup -> {
                if (!ExternalBackupStore.hasPermission(context)) {
                    val msg = context.getString(R.string.auto_backup_no_permission)
                    ExecutionOutcome(AutomationRunStatus.Failed, msg)
                } else {
                    val c = requireCore()
                    val scopes = config.backupScopeItems.ifEmpty { BackupScopeItem.DefaultCustom }
                    saveWorldIfRunning(termux, c)
                    val path = BackupManager(termux).backupCustomToExternal(
                        c.dirName,
                        scopes,
                        c.core.displayName,
                        BackupManager.BackupOrigin.Automatic,
                        task.retentionCount
                    )
                    if (path != null && config.webDavEnabled) {
                        WebDavBackupWorker.enqueueOneShot(context, config)
                    }
                    reportBackupOutcome(context, task, path)
                }
            }

            AutomationTaskType.WebDavSync -> {
                if (config.webDavUrl.isBlank()) {
                    ExecutionOutcome(AutomationRunStatus.Failed, "请先在备份页配置 WebDAV 服务器地址")
                } else if (config.webDavWifiOnly && !isOnWifi(context)) {
                    ExecutionOutcome(AutomationRunStatus.Skipped, context.getString(R.string.auto_skip_no_wifi))
                } else {
                    val outcome = WebDavBackupSyncer.syncLatestBackup(
                        context = context,
                        config = config,
                        backupManager = BackupManager(termux),
                        force = true,
                        notifyOnFailure = false,
                        logSink = { termux.emitLog(it) }
                    )
                    if (outcome.ok) {
                        val suffix = if (outcome.prunedCount > 0) "（已清理 ${outcome.prunedCount} 份旧云端备份）" else ""
                        ExecutionOutcome(
                            AutomationRunStatus.Success,
                            "已同步 ${outcome.uploadedFileName ?: "最新备份"}$suffix"
                        )
                    } else {
                        ExecutionOutcome(AutomationRunStatus.Failed, outcome.error ?: "WebDAV 上传失败")
                    }
                }
            }

            AutomationTaskType.BroadcastMessage -> {
                if (!termux.isMcRunning()) {
                    ExecutionOutcome(AutomationRunStatus.Skipped, context.getString(R.string.auto_skip_not_running))
                } else {
                    val expanded = expandVariables(task.command, config, app, execContext).trim()
                    if (expanded.isBlank()) {
                        ExecutionOutcome(AutomationRunStatus.Skipped, context.getString(R.string.auto_skip_empty_command))
                    } else {
                        termux.sendCommand(normalizeBroadcast(expanded))
                        ExecutionOutcome(AutomationRunStatus.Success, context.getString(R.string.auto_ok_broadcast, expanded.take(40)))
                    }
                }
            }

            AutomationTaskType.CustomCommand -> {
                if (!termux.isMcRunning()) {
                    ExecutionOutcome(AutomationRunStatus.Skipped, context.getString(R.string.auto_skip_not_running))
                } else {
                    val commands = task.command.lines()
                        .map { expandVariables(it, config, app, execContext).trim() }
                        .filter { it.isNotBlank() }
                    if (commands.isEmpty()) {
                        ExecutionOutcome(AutomationRunStatus.Skipped, context.getString(R.string.auto_skip_empty_command))
                    } else {
                        commands.forEachIndexed { idx, cmd ->
                            termux.sendCommand(cmd.removePrefix("/"))
                            if (idx < commands.lastIndex) delay(180L)
                        }
                        ExecutionOutcome(AutomationRunStatus.Success, context.getString(R.string.auto_ok_commands, commands.size))
                    }
                }
            }

            AutomationTaskType.SaveWorld -> {
                if (!termux.isMcRunning()) {
                    ExecutionOutcome(AutomationRunStatus.Skipped, context.getString(R.string.auto_skip_not_running))
                } else {
                    val c = requireCore()
                    termux.sendSaveWorld(c.core)
                    delay(1_200L)
                    ExecutionOutcome(AutomationRunStatus.Success, context.getString(R.string.auto_ok_save_world))
                }
            }

            AutomationTaskType.OptimizeChunks -> {
                val c = requireCore()
                if (termux.isMcRunning() || termux.isStartupPending()) {
                    ExecutionOutcome(AutomationRunStatus.Skipped, context.getString(R.string.auto_skip_running_for_chunks))
                } else {
                    val worldManager = WorldManager(termux)
                    if (!worldManager.isJavaLayout(c.dirName)) {
                        ExecutionOutcome(AutomationRunStatus.Skipped, context.getString(R.string.auto_skip_chunks_java_only))
                    } else {
                        val roots = worldManager.listWorlds(c.dirName).map { it.dir }
                        val res = ChunkOptimizer.optimizeWorld(
                            worldRoots = roots,
                            thresholdTicks = task.chunkPruneTicks.coerceAtLeast(0L),
                            dryRun = false
                        )
                        val savedText = Worlds.formatSize(res.savedBytes)
                        val msg = context.getString(
                            R.string.auto_ok_optimize_chunks,
                            res.scannedRegions,
                            res.prunedChunks,
                            savedText
                        )
                        termux.emitLog("[auto] $msg")
                        ExecutionOutcome(AutomationRunStatus.Success, msg)
                    }
                }
            }

            AutomationTaskType.CleanLogs -> {
                val retentionDays = task.logRetentionDays.coerceAtLeast(1)
                val cutoffMs = System.currentTimeMillis() - retentionDays * 24L * 60L * 60L * 1000L
                val dirsToClean = buildList {
                    core?.let { add(File(termux.serverDirFor(it.dirName), "logs")) }
                    add(File(termux.installer.rootDir, "home/crash-logs"))
                }
                var deleted = 0
                var freed = 0L
                dirsToClean.forEach { dir ->
                    if (!dir.isDirectory) return@forEach
                    dir.listFiles()?.forEach { file ->
                        if (file.isFile &&
                            !file.name.equals("latest.log", ignoreCase = true) &&
                            file.lastModified() in 1L until cutoffMs
                        ) {
                            val len = file.length()
                            if (file.delete()) {
                                deleted++
                                freed += len
                            }
                        }
                    }
                }
                val msg = context.getString(R.string.auto_ok_clean_logs, deleted, Worlds.formatSize(freed))
                termux.emitLog("[auto] $msg")
                ExecutionOutcome(AutomationRunStatus.Success, msg)
            }

            AutomationTaskType.StartTunnel -> {
                val tm = app.tunnelManager
                val realPort = resolveRealServerPort(termux, config, core)
                val errors = mutableListOf<String>()
                val startedUrls = mutableListOf<String>()

                if (task.tunnelScope == AutomationTunnelScope.Frp || task.tunnelScope == AutomationTunnelScope.All) {
                    val profile = FrpProfiles.active(config)
                    if (profile == null) {
                        if (task.tunnelScope == AutomationTunnelScope.Frp) {
                            errors += context.getString(R.string.msg_frp_profile_required)
                        }
                    } else {
                        var runtime = FrpProfiles.applyTo(profile, config)
                        if (profile.kind == FrpProfileKind.CustomToml) {
                            val aligned = FrpLocalTarget.align(
                                runtime.frpConfigText,
                                realPort,
                                preservePorts = setOf(config.webAdminPort, config.mcpPort)
                            )
                            if (aligned.changed > 0) {
                                runtime = runtime.copy(frpConfigText = aligned.text)
                            }
                        }
                        val res = tm.startFrpProfile(profile, runtime)
                        if (res.isFailure) {
                            errors += res.exceptionOrNull()?.message ?: "FRP 启动失败"
                        } else {
                            tm.frpProfileStates.value[profile.id]?.publicUrl?.takeIf { it.isNotBlank() }?.let { startedUrls += it }
                        }
                    }
                }

                if (task.tunnelScope == AutomationTunnelScope.Playit) {
                    val res = tm.startPlayit(config.copy(localPort = realPort, tunnelType = TunnelType.Playit))
                    if (res.isFailure) {
                        errors += res.exceptionOrNull()?.message ?: "Playit.gg 启动失败"
                    } else {
                        tm.playitState.value.publicUrl.takeIf { it.isNotBlank() }?.let { startedUrls += it }
                    }
                }

                if (task.tunnelScope == AutomationTunnelScope.Stun || task.tunnelScope == AutomationTunnelScope.All) {
                    val res = tm.startStun(config.copy(localPort = realPort, tunnelType = TunnelType.Stun))
                    if (res.isFailure) {
                        errors += res.exceptionOrNull()?.message ?: "STUN 启动失败"
                    } else {
                        tm.stunState.value.publicUrl.takeIf { it.isNotBlank() }?.let { startedUrls += it }
                    }
                }

                if (errors.isNotEmpty() && startedUrls.isEmpty()) {
                    ExecutionOutcome(AutomationRunStatus.Failed, errors.joinToString("; "))
                } else {
                    val activeStatus = when (task.tunnelScope) {
                        AutomationTunnelScope.Playit -> tm.playitState.value.status
                        else -> tm.frpState.value.status
                    }
                    val detail = startedUrls.joinToString(", ").ifBlank {
                        when (activeStatus) {
                            TunnelStatus.Starting -> "正在连接"
                            else -> context.getString(R.string.auto_ok_tunnel_started)
                        }
                    }
                    ExecutionOutcome(AutomationRunStatus.Success, detail)
                }
            }

            AutomationTaskType.StopTunnel -> {
                val tm = app.tunnelManager
                when (task.tunnelScope) {
                    AutomationTunnelScope.Frp -> tm.stopFrp()
                    AutomationTunnelScope.Playit -> tm.stopPlayit()
                    AutomationTunnelScope.Stun -> tm.stopStun()
                    AutomationTunnelScope.All -> tm.stop()
                }
                ExecutionOutcome(AutomationRunStatus.Success, context.getString(R.string.auto_ok_tunnel_stopped))
            }

            AutomationTaskType.SendNotification -> {
                val title = expandVariables(
                    task.notifyTitle.ifBlank { task.name },
                    config,
                    app,
                    execContext
                ).ifBlank { task.name }
                val bodyTemplate = task.command.ifBlank {
                    context.getString(R.string.auto_default_notify_body)
                }
                val body = expandVariables(bodyTemplate, config, app, execContext)
                val openIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                }
                val pi = PendingIntent.getActivity(
                    context,
                    ServerEventNotifier.ID_AUTOMATION_NOTIFY,
                    openIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                ServerEventNotifier.notify(
                    context = app,
                    title = title,
                    text = body,
                    id = ServerEventNotifier.ID_AUTOMATION_NOTIFY + (task.id.hashCode() and 0xFF),
                    requiredLevel = 1,
                    contentIntent = pi
                )
                ExecutionOutcome(AutomationRunStatus.Success, body.take(60))
            }
        }
    }

    private fun resolveRealServerPort(
        termux: TermuxRuntime,
        config: McConfig,
        core: InstalledCore?
    ): Int {
        if (core == null) return config.localPort
        val dir = termux.serverDirFor(core.dirName)
        val rawPort = if (PowerNukkitXLayout.isPowerNukkitX(dir)) {
            PowerNukkitXConfigManager(termux).read(core.dirName)["port"]
        } else {
            ServerPropertiesManager(termux).readProperties(core.dirName)["server-port"]
        }
        return ServerPort.resolve(rawPort, core.core, config.localPort)
    }

    private fun expandVariables(
        raw: String,
        config: McConfig,
        app: McApplication,
        execContext: ExecutionContext
    ): String {
        if (!raw.contains('{')) return raw
        val state = app.repository.serverState.value
        val timeText = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
        val coreName = config.activeCoreName ?: "-"
        return raw
            .replace("{online}", state.onlinePlayers.toString())
            .replace("{max}", state.maxPlayers.toString())
            .replace("{tps}", String.format(Locale.US, "%.1f", state.tps))
            .replace("{memory}", "${state.usedMemoryMb}MB")
            .replace("{core}", coreName)
            .replace("{player}", execContext.playerName.orEmpty())
            .replace("{time}", timeText)
    }

    /** 服务器运行中时先让核心把世界写盘，再打包，避免备份到未落盘的数据。 */
    private suspend fun saveWorldIfRunning(termux: TermuxRuntime, core: InstalledCore) {
        if (termux.isMcRunning()) {
            termux.sendSaveWorld(core.core)
            delay(1_800L)
        }
    }

    /**
     * 广播内容归一化：`/say hi` 与 `say hi` 都视为 say 命令；裸文本补上 `say ` 前缀。
     */
    private fun normalizeBroadcast(raw: String): String {
        val text = raw.trim()
        return when {
            text.startsWith("/say ", ignoreCase = true) -> text.removePrefix("/")
            text.startsWith("say ", ignoreCase = true) -> text
            text.startsWith("/") -> text.removePrefix("/")
            else -> "say $text"
        }
    }

    private fun reportBackupOutcome(
        context: Context,
        task: AutomationTask,
        path: String?
    ): ExecutionOutcome {
        val app = McApplication.get(context)
        return if (path == null) {
            app.termuxRuntime.emitLog("[auto] 「${task.name}」备份失败：外部目录不可写或没有可备份的数据")
            ExecutionOutcome(
                AutomationRunStatus.Failed,
                context.getString(R.string.auto_backup_fail_text, task.name)
            )
        } else {
            val file = File(path)
            val sizeText = Worlds.formatSize(file.length())
            app.termuxRuntime.emitLog("[auto] 「${task.name}」备份完成: ${file.name} ($sizeText)")
            ExecutionOutcome(
                AutomationRunStatus.Success,
                context.getString(R.string.auto_ok_backup, file.name, sizeText)
            )
        }
    }

    private fun isOnWifi(context: Context): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }.getOrDefault(false)

    private fun readBatteryState(context: Context): Pair<Boolean, Int> = runCatching {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return false to 100
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val charging = plugged != 0 ||
            status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val pct = if (level >= 0) (level * 100) / scale else 100
        charging to pct
    }.getOrDefault(false to 100)

    private fun triggerDisplayLabel(context: Context, trigger: AutomationTriggerType): String =
        context.getString(
            when (trigger) {
                AutomationTriggerType.Schedule -> R.string.auto_trigger_schedule
                AutomationTriggerType.OnServerReady -> R.string.auto_trigger_ready
                AutomationTriggerType.OnServerStopped -> R.string.auto_trigger_stopped
                AutomationTriggerType.OnServerCrash -> R.string.auto_trigger_crash
                AutomationTriggerType.OnPlayerJoin -> R.string.auto_trigger_player_join
                AutomationTriggerType.OnServerEmpty -> R.string.auto_trigger_empty
                AutomationTriggerType.OnLowTps -> R.string.auto_trigger_low_tps
                AutomationTriggerType.OnThermalThrottle -> R.string.auto_trigger_thermal
            }
        )
}
