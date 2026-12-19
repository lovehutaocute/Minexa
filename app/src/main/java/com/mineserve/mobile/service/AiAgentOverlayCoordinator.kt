package com.mineserve.mobile.service

import com.mineserve.ai.api.AiExecutionPhase
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.ai.AiAgentManager
import com.mineserve.mobile.ai.AiLiveExecutionSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 纯函数可见性判定策略，便于纯 JVM 单测覆盖所有前后台、权限与终态流转分支。
 */
internal object AiOverlayVisibilityPolicy {

    data class State(
        val wasRunningInBackground: Boolean = false,
        val dismissedInCurrentBackground: Boolean = false
    )

    data class Decision(
        val shouldShow: Boolean,
        val nextState: State
    )

    fun evaluate(
        prev: State,
        enabled: Boolean,
        hasOverlayPermission: Boolean,
        isAppForeground: Boolean,
        snapshot: AiLiveExecutionSnapshot
    ): Decision {
        // 回到前台或功能关闭时复位后台会话标记，确保下次退后台与新任务不受旧关闭态影响
        if (isAppForeground || !enabled) {
            return Decision(
                shouldShow = false,
                nextState = State(
                    wasRunningInBackground = false,
                    dismissedInCurrentBackground = false
                )
            )
        }

        if (!hasOverlayPermission) {
            return Decision(
                shouldShow = false,
                nextState = prev.copy(
                    wasRunningInBackground = prev.wasRunningInBackground || snapshot.isRunningOrWaiting
                )
            )
        }

        val nowRunning = snapshot.isRunningOrWaiting
        // 若后台状态下又发起了新一轮任务，解除此前的手动关闭状态
        val dismissed = if (nowRunning && !prev.wasRunningInBackground) {
            false
        } else {
            prev.dismissedInCurrentBackground
        }
        val trackedRunning = prev.wasRunningInBackground || nowRunning

        val shouldShow = !dismissed && (nowRunning || trackedRunning)
        return Decision(
            shouldShow = shouldShow,
            nextState = State(
                wasRunningInBackground = trackedRunning,
                dismissedInCurrentBackground = dismissed
            )
        )
    }
}

/**
 * 应用级 AI 系统悬浮窗生命周期协调器：
 * 订阅 [AiAgentManager.uiPrefs]、[AiAgentManager.liveExecution] 与 [McApplication.isAppForeground]，
 * 在应用退至后台且 AI 处于执行/等待审批/刚完成状态时自动挂载并实时更新 [AiAgentSystemOverlay]，
 * 回到前台或关闭开关时自动卸载，彻底避免应用内外双悬浮窗重叠。
 */
class AiAgentOverlayCoordinator(
    private val app: McApplication,
    private val aiAgentManager: AiAgentManager,
    private val scope: CoroutineScope
) {
    private val dismissSignal = MutableStateFlow(0)
    private var policyState = AiOverlayVisibilityPolicy.State()
    @Volatile
    private var started = false
    @Volatile
    private var previewJob: Job? = null

    fun start() {
        if (started) return
        synchronized(this) {
            if (started) return
            started = true
        }
        scope.launch {
            combine(
                aiAgentManager.uiPrefs,
                app.isAppForeground,
                aiAgentManager.liveExecution,
                dismissSignal
            ) { prefs, isForeground, snapshot, _ ->
                Triple(prefs.backgroundOverlayEnabled, isForeground, snapshot)
            }.collect { (enabled, isForeground, snapshot) ->
                val canDraw = StatusOverlay.canDraw(app)
                val decision = AiOverlayVisibilityPolicy.evaluate(
                    prev = policyState,
                    enabled = enabled,
                    hasOverlayPermission = canDraw,
                    isAppForeground = isForeground,
                    snapshot = snapshot
                )
                policyState = decision.nextState
                if (decision.shouldShow) {
                    previewJob?.cancel()
                    previewJob = null
                    AiAgentSystemOverlay.showOrUpdate(
                        context = app,
                        snapshot = snapshot,
                        onStop = { aiAgentManager.stopActiveRun() },
                        onDismiss = {
                            policyState = policyState.copy(dismissedInCurrentBackground = true)
                            dismissSignal.value = dismissSignal.value + 1
                        }
                    )
                } else if (previewJob?.isActive != true) {
                    AiAgentSystemOverlay.hide(app)
                }
            }
        }
    }

    /** 供设置页一键测试系统悬浮窗显示效果（验证 ROM 悬浮窗权限是否真实生效，自动消失）。 */
    fun showPreview(durationMs: Long = 8_000L): Boolean {
        if (!StatusOverlay.canDraw(app)) return false
        previewJob?.cancel()
        val sample = AiLiveExecutionSnapshot(
            sessionId = "preview",
            sessionTitle = "悬浮窗预览",
            isBusy = true,
            phase = AiExecutionPhase.RunningTool,
            phaseLabel = "执行操作",
            currentStep = 3,
            maxSteps = 12,
            activeToolName = "inspect_logs",
            activeToolDisplayName = "读取最新服务端日志",
            statusMessage = "正在分析启动报错与端口监听状态…",
            jobProgressText = "已扫描 128 行关键日志（点击可展开/拖动）",
            completedToolCount = 2,
            totalToolCount = 3,
            startedAtMs = System.currentTimeMillis() - 9_000L
        )
        AiAgentSystemOverlay.showOrUpdate(
            context = app,
            snapshot = sample,
            onStop = { hidePreview() },
            onDismiss = { hidePreview() }
        )
        previewJob = scope.launch {
            delay(durationMs)
            hidePreview()
        }
        return true
    }

    private fun hidePreview() {
        previewJob?.cancel()
        previewJob = null
        if (!policyState.wasRunningInBackground || app.isAppForeground.value) {
            AiAgentSystemOverlay.hide(app)
        }
    }

    fun hideNow() {
        previewJob?.cancel()
        previewJob = null
        AiAgentSystemOverlay.hide(app)
    }
}
