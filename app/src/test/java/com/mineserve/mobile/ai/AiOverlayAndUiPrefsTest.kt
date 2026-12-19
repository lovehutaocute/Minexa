package com.mineserve.mobile.ai

import com.mineserve.ai.api.AiApprovalRequest
import com.mineserve.ai.api.AiChatMessage
import com.mineserve.ai.api.AiExecutionPhase
import com.mineserve.ai.api.AiExecutionState
import com.mineserve.ai.api.AiMessageRole
import com.mineserve.ai.api.AiSession
import com.mineserve.ai.api.AiToolCallRecord
import com.mineserve.ai.api.AiToolCallStatus
import com.mineserve.ai.api.AiToolRiskLevel
import com.mineserve.mobile.service.AiOverlayVisibilityPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AiOverlayAndUiPrefsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun configStoreLoadsLegacyJsonWithoutUiPrefsAndPersistsNewToggles() {
        val cfgFile = File(tempFolder.newFolder("ai-agent"), "config.json")
        cfgFile.writeText("""{"settings":{"maxStepsPerTurn":15},"profiles":[]}""", Charsets.UTF_8)

        val store = AiConfigStore(cfgFile)
        val loadedLegacy = store.load()
        assertEquals(15, loadedLegacy.settings.maxStepsPerTurn)
        assertTrue(loadedLegacy.uiPrefs.ambientGlowEnabled)
        assertFalse(loadedLegacy.uiPrefs.backgroundOverlayEnabled)

        val updated = loadedLegacy.copy(
            uiPrefs = AiHostUiPrefs(
                ambientGlowEnabled = false,
                backgroundOverlayEnabled = true
            )
        )
        store.save(updated)

        val reloaded = store.load()
        assertFalse(reloaded.uiPrefs.ambientGlowEnabled)
        assertTrue(reloaded.uiPrefs.backgroundOverlayEnabled)
        assertEquals(15, reloaded.settings.maxStepsPerTurn)
    }

    @Test
    fun executionSnapshotMapperReflectsToolProgressAndApproval() {
        val session = AiSession(
            id = "s-1",
            title = "崩溃排查",
            createdAtMs = 1_000L,
            updatedAtMs = 5_000L,
            messages = listOf(
                AiChatMessage(
                    id = "m-1",
                    role = AiMessageRole.Assistant,
                    toolCalls = listOf(
                        AiToolCallRecord(
                            callId = "c-1",
                            toolName = "read_log",
                            displayName = "读取最新日志",
                            status = AiToolCallStatus.Succeeded
                        ),
                        AiToolCallRecord(
                            callId = "c-2",
                            toolName = "analyze_crash",
                            displayName = "分析崩溃报告",
                            status = AiToolCallStatus.Running,
                            jobProgressText = "已扫描 240 行异常堆栈",
                            startedAtMs = 2_000L
                        )
                    )
                )
            ),
            executionState = AiExecutionState(
                phase = AiExecutionPhase.RunningTool,
                currentStep = 4,
                maxSteps = 20,
                activeToolName = "analyze_crash",
                activeToolDisplayName = "分析崩溃报告",
                startedAtMs = 1_500L,
                message = "正在定位报错原因"
            )
        )

        val running = AiExecutionSnapshotMapper.from(session, isBusy = true, pendingApproval = null)
        assertTrue(running.isRunningOrWaiting)
        assertEquals("执行操作", running.phaseLabel)
        assertEquals("4/20", running.stepBadgeText)
        assertEquals(0.2f, running.stepProgressFraction!!, 0.001f)
        assertEquals("分析崩溃报告", running.operationHeadline)
        assertEquals("已扫描 240 行异常堆栈", running.operationSubtitle)
        assertEquals(1, running.completedToolCount)
        assertEquals(2, running.totalToolCount)

        val approval = AiApprovalRequest(
            sessionId = "s-1",
            callId = "c-3",
            toolName = "delete_file",
            displayName = "删除旧备份",
            riskLevel = AiToolRiskLevel.Dangerous,
            riskReason = "该操作将永久删除目标文件",
            argumentsSummary = "path=old.zip",
            rawArgumentsJson = "{}",
            allowSessionTrust = false
        )
        val waiting = AiExecutionSnapshotMapper.from(session, isBusy = true, pendingApproval = approval)
        assertTrue(waiting.requiresApproval)
        assertEquals(AiExecutionPhase.WaitingApproval, waiting.phase)
        assertEquals("等待审批", waiting.phaseLabel)
        assertEquals("待确认：删除旧备份", waiting.operationHeadline)
        assertEquals("该操作将永久删除目标文件", waiting.operationSubtitle)

        val idle = AiExecutionSnapshotMapper.from(null, isBusy = false, pendingApproval = null)
        assertFalse(idle.isRunningOrWaiting)
        assertNull(idle.stepProgressFraction)
        assertEquals("0s", AiExecutionSnapshotMapper.formatElapsed(10_000L, 10_200L))
        assertEquals("1:05", AiExecutionSnapshotMapper.formatElapsed(10_000L, 75_000L))
    }

    @Test
    fun overlayVisibilityPolicyHandlesLifecyclePermissionAndDismissal() {
        val idle = AiLiveExecutionSnapshot(isBusy = false, phase = AiExecutionPhase.Idle)
        val busy = AiLiveExecutionSnapshot(isBusy = true, phase = AiExecutionPhase.RunningTool)

        // 1. 后台空闲不显示
        val r1 = AiOverlayVisibilityPolicy.evaluate(
            prev = AiOverlayVisibilityPolicy.State(),
            enabled = true,
            hasOverlayPermission = true,
            isAppForeground = false,
            snapshot = idle
        )
        assertFalse(r1.shouldShow)

        // 2. 退后台且 AI 正在执行 -> 显示
        val r2 = AiOverlayVisibilityPolicy.evaluate(
            prev = r1.nextState,
            enabled = true,
            hasOverlayPermission = true,
            isAppForeground = false,
            snapshot = busy
        )
        assertTrue(r2.shouldShow)
        assertTrue(r2.nextState.wasRunningInBackground)

        // 3. 在后台期间任务执行完成 -> 保留显示以便用户及时看到完成状态
        val r3 = AiOverlayVisibilityPolicy.evaluate(
            prev = r2.nextState,
            enabled = true,
            hasOverlayPermission = true,
            isAppForeground = false,
            snapshot = idle
        )
        assertTrue(r3.shouldShow)

        // 4. 用户手动点关闭后隐藏，直到回到前台或新任务开启
        val r4 = AiOverlayVisibilityPolicy.evaluate(
            prev = r3.nextState.copy(dismissedInCurrentBackground = true),
            enabled = true,
            hasOverlayPermission = true,
            isAppForeground = false,
            snapshot = idle
        )
        assertFalse(r4.shouldShow)

        // 5. 回到前台 -> 立即隐藏并重置后台会话状态
        val r5 = AiOverlayVisibilityPolicy.evaluate(
            prev = r4.nextState,
            enabled = true,
            hasOverlayPermission = true,
            isAppForeground = true,
            snapshot = busy
        )
        assertFalse(r5.shouldShow)
        assertFalse(r5.nextState.wasRunningInBackground)
        assertFalse(r5.nextState.dismissedInCurrentBackground)

        // 6. 无悬浮窗权限 -> 安全降级不显示
        val r6 = AiOverlayVisibilityPolicy.evaluate(
            prev = r5.nextState,
            enabled = true,
            hasOverlayPermission = false,
            isAppForeground = false,
            snapshot = busy
        )
        assertFalse(r6.shouldShow)

        // 7. 设置关闭 -> 不显示
        val r7 = AiOverlayVisibilityPolicy.evaluate(
            prev = r2.nextState,
            enabled = false,
            hasOverlayPermission = true,
            isAppForeground = false,
            snapshot = busy
        )
        assertFalse(r7.shouldShow)
    }
}
