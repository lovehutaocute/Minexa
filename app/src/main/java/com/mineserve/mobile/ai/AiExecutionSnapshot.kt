package com.mineserve.mobile.ai

import com.mineserve.ai.api.AiApprovalRequest
import com.mineserve.ai.api.AiExecutionPhase
import com.mineserve.ai.api.AiExecutionState
import com.mineserve.ai.api.AiSession
import com.mineserve.ai.api.AiToolCallStatus

/**
 * 宿主侧统一的 AI 实时执行态视图模型（同时驱动应用内悬浮 UI 与应用外系统悬浮窗，避免双份状态推导）。
 */
data class AiLiveExecutionSnapshot(
    val sessionId: String = "",
    val sessionTitle: String = "",
    val isBusy: Boolean = false,
    val phase: AiExecutionPhase = AiExecutionPhase.Idle,
    val phaseLabel: String = "",
    val currentStep: Int = 0,
    val maxSteps: Int = 20,
    val activeToolName: String = "",
    val activeToolDisplayName: String = "",
    val activeJobId: String? = null,
    val statusMessage: String = "",
    val jobProgressText: String = "",
    val completedToolCount: Int = 0,
    val totalToolCount: Int = 0,
    val startedAtMs: Long = 0L,
    val requiresApproval: Boolean = false,
    val approvalTitle: String = "",
    val approvalDetail: String = "",
    val updatedAtMs: Long = 0L
) {
    /** 正在运行中或等待人工确认。 */
    val isRunningOrWaiting: Boolean
        get() = isBusy || requiresApproval ||
            phase == AiExecutionPhase.Thinking ||
            phase == AiExecutionPhase.RunningTool ||
            phase == AiExecutionPhase.WaitingApproval

    /** 0..1 进度比例；步数未知或尚未进入步骤时返回 null（前端展示平滑不确定态进度条）。 */
    val stepProgressFraction: Float?
        get() = if (currentStep > 0 && maxSteps > 0) {
            (currentStep.toFloat() / maxSteps.toFloat()).coerceIn(0.06f, 1f)
        } else {
            null
        }

    /** 紧凑进度文案，如 `3/20`。 */
    val stepBadgeText: String
        get() = if (currentStep > 0 && maxSteps > 0) "$currentStep/$maxSteps" else ""

    /** 当前正在执行的操作主标题（单行友好）。 */
    val operationHeadline: String
        get() = when {
            requiresApproval -> approvalTitle.ifBlank { "等待高危操作确认" }
            activeToolDisplayName.isNotBlank() -> activeToolDisplayName
            activeToolName.isNotBlank() -> activeToolName
            statusMessage.isNotBlank() -> statusMessage
            else -> phaseLabel.ifBlank { "AI 智能体运行中" }
        }

    /** 次级细节描述（工具进度、审批理由或状态摘要）。 */
    val operationSubtitle: String
        get() = when {
            requiresApproval -> approvalDetail.ifBlank { statusMessage.ifBlank { "请返回 Mineoxa 处理审批确认" } }
            jobProgressText.isNotBlank() -> jobProgressText
            statusMessage.isNotBlank() && statusMessage != operationHeadline -> statusMessage
            totalToolCount > 0 -> "本轮已完成 $completedToolCount/$totalToolCount 项操作"
            else -> ""
        }
}

object AiExecutionSnapshotMapper {

    fun from(
        session: AiSession?,
        isBusy: Boolean,
        pendingApproval: AiApprovalRequest?,
        isCompacting: Boolean = false
    ): AiLiveExecutionSnapshot {
        val exec = session?.executionState ?: AiExecutionState()
        val effectivePhase = when {
            pendingApproval != null -> AiExecutionPhase.WaitingApproval
            isCompacting -> AiExecutionPhase.Thinking
            isBusy && exec.phase == AiExecutionPhase.Idle -> AiExecutionPhase.Thinking
            else -> exec.phase
        }

        // 从最新 Assistant 消息提取正在运行的工具调用及后台任务实时进度
        val latestAssistant = session?.messages?.lastOrNull {
            it.role == com.mineserve.ai.api.AiMessageRole.Assistant
        }
        val toolCalls = latestAssistant?.toolCalls.orEmpty()
        val runningCall = toolCalls.lastOrNull {
            it.status == AiToolCallStatus.Running || it.status == AiToolCallStatus.PendingApproval
        }
        val completedTools = toolCalls.count {
            it.status == AiToolCallStatus.Succeeded ||
                it.status == AiToolCallStatus.Failed ||
                it.status == AiToolCallStatus.Rejected ||
                it.status == AiToolCallStatus.Cancelled
        }

        val toolName = runningCall?.toolName?.ifBlank { exec.activeToolName } ?: exec.activeToolName
        val toolDisplay = runningCall?.displayName?.ifBlank {
            exec.activeToolDisplayName.ifBlank { toolName }
        } ?: exec.activeToolDisplayName.ifBlank { toolName }

        val jobProgress = runningCall?.jobProgressText.orEmpty().trim()
        val baseMessage = when {
            isCompacting -> "正在压缩对话上下文…"
            pendingApproval != null -> "需要确认：${pendingApproval.displayName.ifBlank { pendingApproval.toolName }}"
            exec.message.isNotBlank() -> exec.message
            effectivePhase == AiExecutionPhase.Thinking -> "正在分析上下文与规划步骤…"
            effectivePhase == AiExecutionPhase.RunningTool -> if (toolDisplay.isNotBlank()) "正在执行 $toolDisplay…" else "正在调用工具…"
            effectivePhase == AiExecutionPhase.WaitingApproval -> "等待确认高危操作"
            effectivePhase == AiExecutionPhase.Interrupted -> "已暂停执行，可随时继续恢复"
            effectivePhase == AiExecutionPhase.StepLimitReached -> "已达单轮步数上限，可继续执行"
            effectivePhase == AiExecutionPhase.Error -> "执行遇到异常"
            else -> "执行已完成"
        }

        return AiLiveExecutionSnapshot(
            sessionId = session?.id.orEmpty(),
            sessionTitle = session?.title.orEmpty(),
            isBusy = isBusy || isCompacting,
            phase = effectivePhase,
            phaseLabel = phaseDisplayLabel(effectivePhase, isCompacting),
            currentStep = exec.currentStep,
            maxSteps = exec.maxSteps,
            activeToolName = toolName,
            activeToolDisplayName = toolDisplay,
            activeJobId = exec.activeJobId ?: runningCall?.activeJobId,
            statusMessage = baseMessage,
            jobProgressText = jobProgress,
            completedToolCount = completedTools,
            totalToolCount = toolCalls.size,
            startedAtMs = exec.startedAtMs.takeIf { it > 0L } ?: (runningCall?.startedAtMs ?: 0L),
            requiresApproval = pendingApproval != null || effectivePhase == AiExecutionPhase.WaitingApproval,
            approvalTitle = pendingApproval?.let { "待确认：${it.displayName.ifBlank { it.toolName }}" }.orEmpty(),
            approvalDetail = pendingApproval?.riskReason.orEmpty(),
            updatedAtMs = session?.updatedAtMs ?: System.currentTimeMillis()
        )
    }

    fun phaseDisplayLabel(phase: AiExecutionPhase, isCompacting: Boolean = false): String = when {
        isCompacting -> "上下文压缩"
        phase == AiExecutionPhase.Thinking -> "思考规划"
        phase == AiExecutionPhase.RunningTool -> "执行操作"
        phase == AiExecutionPhase.WaitingApproval -> "等待审批"
        phase == AiExecutionPhase.Interrupted -> "已暂停"
        phase == AiExecutionPhase.StepLimitReached -> "步数上限"
        phase == AiExecutionPhase.Error -> "执行异常"
        else -> "已完成"
    }

    fun formatElapsed(startedAtMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (startedAtMs <= 0L) return ""
        val sec = ((nowMs - startedAtMs).coerceAtLeast(0L) / 1000L).toInt()
        val m = sec / 60
        val s = sec % 60
        return if (m > 0) "%d:%02d".format(m, s) else "${s}s"
    }
}
