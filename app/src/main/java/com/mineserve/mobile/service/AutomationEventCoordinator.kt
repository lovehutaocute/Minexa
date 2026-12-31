package com.mineserve.mobile.service

import android.content.Context
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.data.AutomationTriggerType
import kotlinx.coroutines.launch
import java.util.Collections

/**
 * 自动化事件触发协调器：将服务端生命周期、玩家活动与性能采样转换为事件自动化触发。
 *
 * 与定时调度互补：
 * - [onServerReady]：每次启动周期只触发一次就绪任务；
 * - [onServerStopped] / [onServerCrash]：由进程退出/停止路径调用，并重置就绪/空服计时；
 * - [onPlayerJoined]：玩家进服事件，带玩家名替换 `{player}`，并重置空服计时；
 * - [onWatchdogSample]：由前台服务 watchdog 每 30 秒采样一次，驱动「空服超时」与「低 TPS 告警」。
 */
object AutomationEventCoordinator {

    @Volatile
    private var sessionReadyFired = false

    @Volatile
    private var emptySinceMs: Long = 0L

    private val emptyTriggeredIds = Collections.synchronizedSet(HashSet<String>())

    fun onServerReady(context: Context) {
        if (sessionReadyFired) return
        sessionReadyFired = true
        emptySinceMs = System.currentTimeMillis()
        emptyTriggeredIds.clear()
        dispatch(context) {
            AutomationRunner.runEventTriggeredTasks(context, AutomationTriggerType.OnServerReady)
        }
    }

    fun onServerStopped(context: Context) {
        resetSessionTrackers()
        dispatch(context) {
            AutomationRunner.runEventTriggeredTasks(context, AutomationTriggerType.OnServerStopped)
        }
    }

    fun onServerCrash(context: Context) {
        resetSessionTrackers()
        dispatch(context) {
            AutomationRunner.runEventTriggeredTasks(context, AutomationTriggerType.OnServerCrash)
        }
    }

    fun onPlayerJoined(context: Context, playerName: String) {
        emptySinceMs = 0L
        emptyTriggeredIds.clear()
        dispatch(context) {
            AutomationRunner.runEventTriggeredTasks(
                context = context,
                trigger = AutomationTriggerType.OnPlayerJoin,
                playerName = playerName
            )
        }
    }

    fun onThermalThrottle(context: Context, level: com.mineserve.mobile.runtime.ThermalLevel) {
        if (!level.isThrottling) return
        dispatch(context) {
            AutomationRunner.runEventTriggeredTasks(
                context = context,
                trigger = AutomationTriggerType.OnThermalThrottle,
                extraFilter = { task -> level.severity >= task.thermalMinLevel.coerceIn(2, 4) }
            )
        }
    }

    fun onWatchdogSample(
        context: Context,
        isRunning: Boolean,
        isReady: Boolean,
        onlinePlayers: Int,
        tps: Double
    ) {
        if (!isRunning || !isReady) {
            emptySinceMs = 0L
            emptyTriggeredIds.clear()
            return
        }

        val now = System.currentTimeMillis()
        if (onlinePlayers > 0) {
            emptySinceMs = 0L
            emptyTriggeredIds.clear()
        } else {
            if (emptySinceMs == 0L) {
                emptySinceMs = now
            }
            val emptyElapsedMs = now - emptySinceMs
            dispatch(context) {
                AutomationRunner.runEventTriggeredTasks(
                    context = context,
                    trigger = AutomationTriggerType.OnServerEmpty,
                    extraFilter = { task ->
                        val thresholdMs = task.emptyMinutes.coerceAtLeast(1) * 60_000L
                        emptyElapsedMs >= thresholdMs && emptyTriggeredIds.add(task.id)
                    }
                )
            }
        }

        if (tps > 0.0) {
            dispatch(context) {
                AutomationRunner.runEventTriggeredTasks(
                    context = context,
                    trigger = AutomationTriggerType.OnLowTps,
                    extraFilter = { task -> tps < task.lowTpsThreshold }
                )
            }
        }
    }

    fun resetSessionTrackers() {
        sessionReadyFired = false
        emptySinceMs = 0L
        emptyTriggeredIds.clear()
    }

    private fun dispatch(context: Context, block: suspend () -> Unit) {
        runCatching {
            McApplication.get(context).scope().launch {
                runCatching { block() }
            }
        }
    }
}
