package com.mineserve.ai.runtime

import com.mineserve.ai.api.AiApiContract
import com.mineserve.ai.api.AiApprovalDecision
import com.mineserve.ai.api.AiApprovalRequest
import com.mineserve.ai.api.AiAuditEntry
import com.mineserve.ai.api.AiChatMessage
import com.mineserve.ai.api.AiConnectionTestResult
import com.mineserve.ai.api.AiContextCompactionRequest
import com.mineserve.ai.api.AiContextCompactionResult
import com.mineserve.ai.api.AiContextSnapshot
import com.mineserve.ai.api.AiDiagnosticReportInfo
import com.mineserve.ai.api.AiExecutionPhase
import com.mineserve.ai.api.AiExecutionState
import com.mineserve.ai.api.AiHostBridge
import com.mineserve.ai.api.AiMessageRole
import com.mineserve.ai.api.AiOperationMode
import com.mineserve.ai.api.AiPermissionMode
import com.mineserve.ai.api.AiProviderProfile
import com.mineserve.ai.api.AiRuntimeEntryPoint
import com.mineserve.ai.api.AiRuntimeInfo
import com.mineserve.ai.api.AiSearchBackendProbeResult
import com.mineserve.ai.api.AiSession
import com.mineserve.ai.api.AiToolCallRecord
import com.mineserve.ai.api.AiToolCallStatus
import com.mineserve.ai.api.AiToolResult
import com.mineserve.ai.api.AiTurnCallbacks
import com.mineserve.ai.api.AiTurnOutcome
import com.mineserve.ai.api.AiTurnRequest
import com.mineserve.ai.runtime.search.WebSearchCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.util.UUID

/**
 * 可下载 AI Agent 运行时（`ai-agent-runtime.dex`）唯一入口实现。
 *
 * 负责：
 * - 多步 ReAct 自主规划与 Function Calling 循环（默认上限 20 步，支持 5–50 步配置）
 * - 三大协议实时 SSE 流式渲染与思考过程提取
 * - 客户端硬拦截安全权限网关 + 对话流审批挂起/恢复
 * - 后台长任务（`job-N`）实时进度与日志尾部自动追踪
 * - 每步实时检查点落盘与中断/重启恢复
 */
class MinexaAiRuntimeEntryPoint : AiRuntimeEntryPoint {

    override val abiVersion: Int = AiApiContract.ABI_VERSION

    override val info: AiRuntimeInfo = AiRuntimeInfo(
        versionName = RUNTIME_VERSION_NAME,
        versionCode = RUNTIME_VERSION_CODE,
        abiVersion = AiApiContract.ABI_VERSION,
        engineName = "Mineoxa Native Kotlin Agent Engine"
    )

    override suspend fun testConnection(
        profile: AiProviderProfile,
        apiKey: String,
        bridge: AiHostBridge
    ): AiConnectionTestResult = LlmClients.testConnection(profile, apiKey, bridge)

    override suspend fun fetchModels(
        profile: AiProviderProfile,
        apiKey: String,
        bridge: AiHostBridge
    ): Result<List<String>> = LlmClients.fetchModels(profile, apiKey, bridge)

    override fun exportSessionMarkdown(session: AiSession): String =
        ContextCompactor.exportMarkdown(session)

    override fun inspectContext(
        request: AiTurnRequest,
        bridge: AiHostBridge
    ): AiContextSnapshot {
        val allLocalTools = bridge.toolDefinitions()
        val baseEnv = runCatching { bridge.buildEnvironmentSnapshot() }.getOrDefault("环境状态暂不可用")
        val screenSummary = if (request.settings.operationMode != AiOperationMode.ToolsOnly) {
            runCatching { bridge.getCurrentScreenSummary() }.getOrDefault("")
        } else ""
        val envSnapshot = if (screenSummary.isNotBlank()) "$baseEnv\n当前前台页面: $screenSummary" else baseEnv
        val activeTools = ToolRouter.selectActiveTools(
            allLocalTools = allLocalTools,
            remoteTools = emptyList(),
            loadedGroups = request.session.loadedToolGroups.toSet(),
            settings = request.settings,
            pack = request.toolPack
        )
        return ContextCompactor.inspectContext(
            session = request.session,
            settings = request.settings,
            envSnapshot = envSnapshot,
            toolPack = request.toolPack,
            allLocalTools = allLocalTools,
            activeTools = activeTools
        )
    }

    override suspend fun compactContext(
        request: AiContextCompactionRequest,
        bridge: AiHostBridge
    ): AiContextCompactionResult = ContextCompactor.compactContext(request, bridge)

    override suspend fun probeWebSearchBackends(
        settings: com.mineserve.ai.api.AiAgentSettings,
        webSearchApiKey: String,
        profile: AiProviderProfile?,
        llmApiKey: String,
        bridge: AiHostBridge
    ): List<AiSearchBackendProbeResult> = WebSearchCoordinator.probeBackends(
        settings = settings,
        webSearchApiKey = webSearchApiKey,
        profile = profile,
        llmApiKey = llmApiKey,
        bridge = bridge
    )

    override suspend fun runTurn(
        request: AiTurnRequest,
        bridge: AiHostBridge,
        callbacks: AiTurnCallbacks
    ): AiTurnOutcome {
        var session = request.session
        val maxSteps = request.settings.maxStepsPerTurn.coerceIn(5, 50)
        val allLocalTools = bridge.toolDefinitions()

        // 发现已启用的远端联网 MCP 工具（不阻塞主流程，单个失败静默跳过）
        val remoteRefs = RemoteMcpClient.discoverTools(
            servers = request.settings.remoteMcpServers,
            tokens = request.remoteMcpTokens,
            bridge = bridge
        )
        val remoteMap = remoteRefs.associateBy { it.exposedDefinition.name }
        val remoteDefs = remoteRefs.map { it.exposedDefinition }

        // 如果是中断恢复且上次存在未完成的后台 jobId，先拉取该任务最新状态补入上下文
        if (request.resumeFromCheckpoint) {
            val pendingJobId = session.executionState.activeJobId
            if (!pendingJobId.isNullOrBlank()) {
                val snap = bridge.jobProgress(pendingJobId, tailLines = 30)
                if (snap != null) {
                    val notice = AiChatMessage(
                        id = "resume-${UUID.randomUUID().toString().take(8)}",
                        role = AiMessageRole.User,
                        content = "[恢复检查点] 上次中断前运行中的后台任务 ${snap.id} (${snap.action}) 当前状态=${snap.state}，摘要=${snap.summary}。请基于最新状态继续完成任务。",
                        timestampMs = System.currentTimeMillis()
                    )
                    session = session.copy(
                        messages = session.messages + notice,
                        updatedAtMs = System.currentTimeMillis()
                    )
                    callbacks.onSessionUpdated(session, persist = true)
                }
            }
        }

        val lastUserText = session.messages.lastOrNull { it.role == AiMessageRole.User }?.content.orEmpty()
        var stepsExecuted = 0
        var lastAutoCompactedMsgSize = -1
        var truncationRetries = 0
        var pendingSystemNudge = ""
        val loopGuard = ToolLoopGuard()
        var consecutiveBlockedSteps = 0

        while (stepsExecuted < maxSteps) {
            currentCoroutineContext().ensureActive()
            stepsExecuted++

            val stepStartMs = System.currentTimeMillis()
            val assistantMsgId = "asst-${UUID.randomUUID().toString().take(8)}"

            session = session.copy(
                updatedAtMs = stepStartMs,
                executionState = AiExecutionState(
                    phase = AiExecutionPhase.Thinking,
                    currentStep = stepsExecuted,
                    maxSteps = maxSteps,
                    startedAtMs = stepStartMs,
                    message = "第 $stepsExecuted/$maxSteps 步：正在思考与规划…"
                ),
                messages = session.messages + AiChatMessage(
                    id = assistantMsgId,
                    role = AiMessageRole.Assistant,
                    timestampMs = stepStartMs,
                    isStreaming = true
                )
            )
            callbacks.onSessionUpdated(session, persist = false)

            val baseEnv = runCatching { bridge.buildEnvironmentSnapshot() }.getOrDefault("环境状态暂不可用")
            val screenSummary = if (request.settings.operationMode != AiOperationMode.ToolsOnly) {
                runCatching { bridge.getCurrentScreenSummary() }.getOrDefault("")
            } else ""
            val envSnapshot = if (screenSummary.isNotBlank()) {
                "$baseEnv\n当前前台页面: $screenSummary"
            } else {
                baseEnv
            }
            // 准备发给 LLM 的历史消息（不含当前刚占位的空流式消息，并尊重手动/自动压缩边界与分层裁剪）
            val activeTools = ToolRouter.selectActiveTools(
                allLocalTools = allLocalTools,
                remoteTools = remoteDefs,
                loadedGroups = session.loadedToolGroups.toSet(),
                settings = request.settings,
                pack = request.toolPack
            )
            var preparedHistory = ContextCompactor.prepareHistoryForLlm(
                messages = session.messages.dropLast(1),
                compactedSummary = session.compactedSummary,
                compactedBeforeMessageId = session.compactedBeforeMessageId,
                charBudget = request.settings.contextCharBudget
            )
            var systemPrompt = ContextCompactor.buildSystemPrompt(
                settings = request.settings,
                envSnapshot = envSnapshot,
                toolPack = request.toolPack,
                allLocalTools = allLocalTools,
                lastUserPrompt = lastUserText,
                compactedSummary = if (preparedHistory.appliedManualCompaction) session.compactedSummary else ""
            )

            // 自动压缩上下文：当有效上下文达到阈值且未压缩消息充足时，自动提炼摘要并无缝继续本轮执行
            if (request.settings.autoCompactEnabled) {
                val historyWithoutPlaceholder = session.messages.dropLast(1)
                val budget = request.settings.contextCharBudget.coerceIn(
                    ContextCompactor.MIN_CONTEXT_CHAR_BUDGET,
                    ContextCompactor.MAX_CONTEXT_CHAR_BUDGET
                )
                val effectiveChars = ContextCompactor.estimateEffectiveChars(
                    systemPrompt = systemPrompt,
                    activeTools = activeTools,
                    preparedMessages = preparedHistory.messages
                )
                val usagePct = ((effectiveChars.toLong() * 100L) / budget).toInt()
                val thresholdPct = request.settings.autoCompactThresholdPercent.coerceIn(55, 95)
                if (usagePct >= thresholdPct &&
                    historyWithoutPlaceholder.size != lastAutoCompactedMsgSize &&
                    preparedHistory.activeMessageCount >= 6
                ) {
                    lastAutoCompactedMsgSize = historyWithoutPlaceholder.size
                    session = session.copy(
                        executionState = session.executionState.copy(
                            message = "上下文已达 $usagePct%，正在自动压缩早期记录…"
                        )
                    )
                    callbacks.onSessionUpdated(session, persist = false)

                    val placeholder = session.messages.last()
                    val compactTarget = session.copy(messages = historyWithoutPlaceholder)
                    val compactRes = runCatching {
                        ContextCompactor.compactContext(
                            request = AiContextCompactionRequest(
                                session = compactTarget,
                                profile = request.profile,
                                apiKey = request.apiKey,
                                settings = request.settings,
                                toolPack = request.toolPack,
                                focusHint = "保留用户原始目标、服务器路径/版本/Java环境、已确认报错与已失败方案、以及下一步计划",
                                keepRecentMessages = 6,
                                localOnly = !request.settings.autoCompactUseLlm ||
                                    request.profile.baseUrl.isBlank() ||
                                    request.profile.model.isBlank()
                            ),
                            bridge = bridge,
                            isAuto = true
                        )
                    }.getOrNull()

                    if (compactRes != null && compactRes.ok) {
                        session = compactRes.session.copy(
                            messages = compactRes.session.messages + placeholder,
                            executionState = session.executionState.copy(
                                message = "第 $stepsExecuted/$maxSteps 步：上下文已自动压缩，继续思考…"
                            )
                        )
                        callbacks.onSessionUpdated(session, persist = true)
                        preparedHistory = ContextCompactor.prepareHistoryForLlm(
                            messages = session.messages.dropLast(1),
                            compactedSummary = session.compactedSummary,
                            compactedBeforeMessageId = session.compactedBeforeMessageId,
                            charBudget = request.settings.contextCharBudget
                        )
                        systemPrompt = ContextCompactor.buildSystemPrompt(
                            settings = request.settings,
                            envSnapshot = envSnapshot,
                            toolPack = request.toolPack,
                            allLocalTools = allLocalTools,
                            lastUserPrompt = lastUserText,
                            compactedSummary = if (preparedHistory.appliedManualCompaction) session.compactedSummary else ""
                        )
                    }
                }
            }

            // 若上一步因思考过长撞上 max_tokens 截断，附带收敛提醒让模型立即精简思考并输出动作
            if (pendingSystemNudge.isNotBlank()) {
                systemPrompt += "\n\n$pendingSystemNudge"
                pendingSystemNudge = ""
            }

            // 若接近步数上限，在系统提示词末尾附温和收敛提醒，减少无效探索
            if (maxSteps - stepsExecuted <= 3) {
                systemPrompt += "\n\n【步数提醒】当前已执行第 $stepsExecuted/$maxSteps 步，请优先收尾验证并向用户汇报当前明确结果与后续建议，避免继续发散试探。"
            }

            // 实时流式接收文本与思考过程，按 60ms 节流推送 UI
            val textBuf = StringBuilder()
            val reasonBuf = StringBuilder()
            var lastUiEmitMs = 0L

            val completion = try {
                LlmClients.streamChat(
                    profile = request.profile,
                    apiKey = request.apiKey,
                    systemPrompt = systemPrompt,
                    messages = preparedHistory.messages,
                    tools = activeTools,
                    bridge = bridge,
                    visionEnabled = request.settings.visionEnabled,
                    reasoningEffort = request.settings.reasoningEffort,
                    listener = object : LlmClients.StreamListener {
                        override fun onTextDelta(delta: String) {
                            textBuf.append(delta)
                            maybeEmitStreaming()
                        }

                        override fun onReasoningDelta(delta: String) {
                            reasonBuf.append(delta)
                            maybeEmitStreaming()
                        }

                        override fun onRetryNotice(attempt: Int, maxRetries: Int, reason: String) {
                            session = session.copy(
                                executionState = session.executionState.copy(
                                    message = "网络波动，正在第 $attempt/$maxRetries 次重试…"
                                )
                            )
                            callbacks.onSessionUpdated(session, persist = false)
                        }

                        private fun maybeEmitStreaming() {
                            val now = System.currentTimeMillis()
                            if (now - lastUiEmitMs < 60L) return
                            lastUiEmitMs = now
                            session = replaceMessage(session, assistantMsgId) {
                                it.copy(content = textBuf.toString(), reasoning = reasonBuf.toString(), isStreaming = true)
                            }
                            callbacks.onSessionUpdated(session, persist = false)
                        }
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val errMsg = t.message ?: t.javaClass.simpleName
                session = replaceMessage(session, assistantMsgId) {
                    it.copy(
                        content = textBuf.toString().ifBlank { "请求模型失败：$errMsg" },
                        reasoning = reasonBuf.toString(),
                        isStreaming = false,
                        errorMessage = errMsg
                    )
                }.copy(
                    updatedAtMs = System.currentTimeMillis(),
                    executionState = AiExecutionState(
                        phase = AiExecutionPhase.Error,
                        currentStep = stepsExecuted,
                        maxSteps = maxSteps,
                        message = errMsg
                    )
                )
                callbacks.onSessionUpdated(session, persist = true)
                return AiTurnOutcome(session = session, completedNormally = false, errorMessage = errMsg)
            }

            // 本轮 LLM 返回完成：更新 token 统计与初始 toolCalls 列表并落盘检查点
            val llmFinishedMs = System.currentTimeMillis()
            val initialToolRecords = completion.toolCalls.map { tc ->
                val displayName = ToolRouter.displayNameFor(tc.name, request.toolPack)
                AiToolCallRecord(
                    callId = tc.id,
                    toolName = tc.name,
                    displayName = displayName,
                    argumentsJson = tc.argumentsJson,
                    status = AiToolCallStatus.Running,
                    startedAtMs = llmFinishedMs,
                    thoughtSignature = tc.thoughtSignature
                )
            }
            session = replaceMessage(session, assistantMsgId) {
                it.copy(
                    content = completion.content,
                    reasoning = completion.reasoning,
                    toolCalls = initialToolRecords,
                    isStreaming = false,
                    inputTokens = completion.inputTokens,
                    outputTokens = completion.outputTokens,
                    durationMs = (llmFinishedMs - stepStartMs).coerceAtLeast(1L)
                )
            }.copy(
                updatedAtMs = llmFinishedMs,
                totalInputTokens = session.totalInputTokens + completion.inputTokens,
                totalOutputTokens = session.totalOutputTokens + completion.outputTokens,
                lastPromptTokens = if (completion.inputTokens > 0L) completion.inputTokens else session.lastPromptTokens
            )
            callbacks.onSessionUpdated(session, persist = true)

            // 如果没有工具调用：检查是否因思考过长撞上 max_tokens 导致正文与工具均为空，自动续跑一次避免静默卡停
            if (completion.toolCalls.isEmpty()) {
                val isEmptyTruncated = completion.content.isBlank() &&
                    (completion.hitMaxTokens || completion.reasoning.isNotBlank())
                if (isEmptyTruncated && truncationRetries < 1 && stepsExecuted < maxSteps) {
                    truncationRetries++
                    pendingSystemNudge = "【输出截断自动续跑提醒】上一步因思考过程过长达到单次输出上限而被截断，未产生任何正文或工具调用。请将思考过程严格压缩在 300 字以内，立即直接发出下一步工具调用或给出简洁结论。"
                    // 保留已统计的 Token 消耗但不在气泡流中留下空白助手消息
                    session = session.copy(
                        messages = session.messages.filterNot { it.id == assistantMsgId },
                        updatedAtMs = System.currentTimeMillis(),
                        executionState = AiExecutionState(
                            phase = AiExecutionPhase.Thinking,
                            currentStep = stepsExecuted,
                            maxSteps = maxSteps,
                            startedAtMs = System.currentTimeMillis(),
                            message = "上步思考达输出上限，正在精简思考自动续跑…"
                        )
                    )
                    callbacks.onSessionUpdated(session, persist = true)
                    continue
                }
                if (completion.content.isBlank() && completion.reasoning.isNotBlank()) {
                    session = replaceMessage(session, assistantMsgId) {
                        it.copy(
                            content = "模型思考过程达到单次输出上限而被截断，未能输出正文或工具调用。建议将顶部「思考程度」调低（如低/中），或在模型设置中调大「单次最大输出 Token」后发送「继续」。"
                        )
                    }
                }
                session = session.copy(
                    updatedAtMs = System.currentTimeMillis(),
                    executionState = AiExecutionState(
                        phase = AiExecutionPhase.Idle,
                        currentStep = stepsExecuted,
                        maxSteps = maxSteps,
                        message = "执行完成"
                    )
                )
                callbacks.onSessionUpdated(session, persist = true)
                return AiTurnOutcome(session = session, completedNormally = true)
            }

            // 逐个执行本轮工具调用（经由硬拦截安全权限网关 + 防死循环熔断器）
            var stepBlockedCount = 0
            var stepExecutedCount = 0
            for (tc in completion.toolCalls) {
                currentCoroutineContext().ensureActive()
                val toolStartMs = System.currentTimeMillis()
                val displayName = ToolRouter.displayNameFor(tc.name, request.toolPack)

                // 工具参数 JSON 在流式输出中因 max_tokens 被截断时直接返回明确错误，避免传入空 {} 误导模型
                if (tc.hasTruncatedArgs) {
                    val elapsed = (System.currentTimeMillis() - toolStartMs).coerceAtLeast(1L)
                    session = updateToolCall(session, assistantMsgId, tc.id) {
                        it.copy(
                            status = AiToolCallStatus.Failed,
                            resultText = "工具参数 JSON 不完整（可能因思考过长或文件内容过大达到单次最大输出 Token 上限被截断），未执行 ${tc.name}。请精简思考过程，或把大文件内容拆分为更小步骤 / 改用 Shell heredoc 分段写入。",
                            isError = true,
                            durationMs = elapsed,
                            finishedAtMs = System.currentTimeMillis()
                        )
                    }.copy(updatedAtMs = System.currentTimeMillis())
                    callbacks.onSessionUpdated(session, persist = true)
                    continue
                }

                // 元工具 load_tool_group 在运行时内存内直接处理
                if (tc.name == ToolRouter.META_LOAD_TOOL_GROUP) {
                    stepExecutedCount++
                    val (nextGroups, res) = ToolRouter.handleLoadToolGroup(
                        argumentsJson = tc.argumentsJson,
                        allLocalTools = allLocalTools,
                        pack = request.toolPack,
                        currentLoaded = session.loadedToolGroups.toSet()
                    )
                    val elapsed = (System.currentTimeMillis() - toolStartMs).coerceAtLeast(1L)
                    session = updateToolCall(session, assistantMsgId, tc.id) {
                        it.copy(
                            status = if (res.isError) AiToolCallStatus.Failed else AiToolCallStatus.Succeeded,
                            resultText = res.text,
                            isError = res.isError,
                            durationMs = elapsed,
                            finishedAtMs = System.currentTimeMillis()
                        )
                    }.copy(
                        loadedToolGroups = nextGroups.toList(),
                        updatedAtMs = System.currentTimeMillis()
                    )
                    callbacks.onSessionUpdated(session, persist = true)
                    continue
                }

                // 权限与风险评估（强制剥离 LLM 自传 confirm，并生成脱敏参数摘要）
                val assessment = ToolPermissionGate.assess(
                    toolName = tc.name,
                    rawArgumentsJson = tc.argumentsJson,
                    permissionMode = request.settings.permissionMode,
                    trustedTools = session.trustedTools.toSet(),
                    bridge = bridge,
                    remoteReadOnlyHint = remoteMap[tc.name]?.readOnlyHint
                )

                // 防死循环熔断：在审批与真实执行之前拦截对同一 URL 的反复无效 search 枚举或重复调用
                val loopBlocked = loopGuard.checkBeforeCall(tc.name, assessment.sanitizedArgumentsJson)
                if (loopBlocked != null) {
                    stepBlockedCount++
                    val elapsed = (System.currentTimeMillis() - toolStartMs).coerceAtLeast(1L)
                    session = updateToolCall(session, assistantMsgId, tc.id) {
                        it.copy(
                            argumentsSummary = assessment.argumentsSummary,
                            riskLevel = assessment.riskLevel,
                            status = AiToolCallStatus.Failed,
                            resultText = loopBlocked.text,
                            isError = true,
                            durationMs = elapsed,
                            finishedAtMs = System.currentTimeMillis()
                        )
                    }.copy(updatedAtMs = System.currentTimeMillis())
                    callbacks.onSessionUpdated(session, persist = true)
                    continue
                }
                stepExecutedCount++

                var approvalOutcome = if (request.settings.permissionMode == AiPermissionMode.FullTrust &&
                    assessment.riskLevel != com.mineserve.ai.api.AiToolRiskLevel.ReadOnly
                ) "full_trust" else "auto"
                if (assessment.needsApproval) {
                    session = updateToolCall(session, assistantMsgId, tc.id) {
                        it.copy(
                            argumentsSummary = assessment.argumentsSummary,
                            riskLevel = assessment.riskLevel,
                            riskReason = assessment.riskReason,
                            allowSessionTrust = assessment.allowSessionTrust,
                            status = AiToolCallStatus.PendingApproval
                        )
                    }.copy(
                        updatedAtMs = System.currentTimeMillis(),
                        executionState = AiExecutionState(
                            phase = AiExecutionPhase.WaitingApproval,
                            currentStep = stepsExecuted,
                            maxSteps = maxSteps,
                            activeToolName = tc.name,
                            activeToolDisplayName = displayName,
                            startedAtMs = toolStartMs,
                            message = "等待你确认高危操作：$displayName",
                            pendingApprovalCallId = tc.id
                        )
                    )
                    callbacks.onSessionUpdated(session, persist = true)

                    val decision = callbacks.requestApproval(
                        AiApprovalRequest(
                            sessionId = session.id,
                            callId = tc.id,
                            toolName = tc.name,
                            displayName = displayName,
                            riskLevel = assessment.riskLevel,
                            riskReason = assessment.riskReason,
                            argumentsSummary = assessment.argumentsSummary,
                            rawArgumentsJson = assessment.sanitizedArgumentsJson,
                            allowSessionTrust = assessment.allowSessionTrust
                        )
                    )

                    if (decision == AiApprovalDecision.Deny) {
                        approvalOutcome = "denied"
                        val elapsed = (System.currentTimeMillis() - toolStartMs).coerceAtLeast(1L)
                        session = updateToolCall(session, assistantMsgId, tc.id) {
                            it.copy(
                                status = AiToolCallStatus.Rejected,
                                resultText = "用户已拒绝执行该操作。",
                                isError = true,
                                durationMs = elapsed,
                                finishedAtMs = System.currentTimeMillis()
                            )
                        }.copy(updatedAtMs = System.currentTimeMillis())
                        callbacks.onSessionUpdated(session, persist = true)
                        callbacks.onAuditEntry(
                            AiAuditEntry(
                                id = "aud-${UUID.randomUUID().toString().take(8)}",
                                sessionId = session.id,
                                timestampMs = System.currentTimeMillis(),
                                toolName = tc.name,
                                displayName = displayName,
                                riskLevel = assessment.riskLevel,
                                approvalOutcome = approvalOutcome,
                                argumentsSummary = assessment.argumentsSummary,
                                ok = false,
                                durationMs = elapsed,
                                resultSummary = "用户拒绝"
                            )
                        )
                        continue
                    }

                    approvalOutcome = if (decision == AiApprovalDecision.AllowForSession) "trusted_session" else "approved"
                    if (decision == AiApprovalDecision.AllowForSession && assessment.allowSessionTrust) {
                        session = session.copy(trustedTools = (session.trustedTools + tc.name).distinct())
                    }
                }

                // 标记工具进入真实执行状态
                val execStartMs = System.currentTimeMillis()
                session = updateToolCall(session, assistantMsgId, tc.id) {
                    it.copy(
                        argumentsSummary = assessment.argumentsSummary,
                        riskLevel = assessment.riskLevel,
                        riskReason = assessment.riskReason,
                        status = AiToolCallStatus.Running,
                        startedAtMs = execStartMs
                    )
                }.copy(
                    updatedAtMs = execStartMs,
                    executionState = AiExecutionState(
                        phase = AiExecutionPhase.RunningTool,
                        currentStep = stepsExecuted,
                        maxSteps = maxSteps,
                        activeToolName = tc.name,
                        activeToolDisplayName = displayName,
                        startedAtMs = execStartMs,
                        message = "正在执行：$displayName…"
                    )
                )
                callbacks.onSessionUpdated(session, persist = true)

                val remoteRef = remoteMap[tc.name]
                var generatedReport: AiDiagnosticReportInfo? = null
                var result: AiToolResult = try {
                    when {
                        tc.name == ToolRouter.TOOL_WEB_SEARCH -> WebSearchCoordinator.executeSearch(
                            argumentsJson = assessment.sanitizedArgumentsJson,
                            settings = request.settings,
                            apiKey = request.webSearchApiKey,
                            bridge = bridge,
                            profile = request.profile,
                            llmApiKey = request.apiKey
                        )
                        tc.name == ToolRouter.TOOL_WEB_FETCH -> WebSearchCoordinator.executeFetch(
                            argumentsJson = assessment.sanitizedArgumentsJson,
                            settings = request.settings,
                            bridge = bridge,
                            webSearchApiKey = request.webSearchApiKey
                        )
                        tc.name == ToolRouter.TOOL_DIAGNOSTIC_REPORT -> {
                            val report = bridge.generateDiagnosticReport(assessment.sanitizedArgumentsJson)
                            if (report != null) {
                                generatedReport = report
                                AiToolResult(
                                    "发现应用问题，已生成本地反馈报告：${report.fileName}（大小 ${report.sizeBytes} 字节，已自动隐藏 ${report.redactedCount} 处隐私信息，仅保存在本地未上传）。" +
                                        "界面已向用户展示分享/导出卡片，请提醒用户确认后手动发送给 APP 作者。"
                                )
                            } else {
                                AiToolResult("当前宿主版本不支持生成诊断报告文件。", isError = true)
                            }
                        }
                        tc.name in ToolRouter.UI_TOOL_NAMES -> {
                            if (request.settings.operationMode == AiOperationMode.ToolsOnly) {
                                AiToolResult("当前处于「使用工具」模式，已禁用界面操作工具。", isError = true)
                            } else {
                                bridge.executeUiAction(tc.name, assessment.approvedArgumentsJson)
                            }
                        }
                        remoteRef != null -> RemoteMcpClient.callTool(remoteRef, assessment.sanitizedArgumentsJson, bridge)
                        else -> bridge.executeLocalTool(tc.name, assessment.approvedArgumentsJson)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    AiToolResult("执行异常：${t.message ?: t.javaClass.simpleName}", isError = true)
                }

                // 若返回了后台长任务 job-N（且未失败），自动实时追踪进度并把日志流推送到 UI 工具卡
                val jobId = extractRunningJobId(result)
                if (jobId != null && remoteRef == null) {
                    session = session.copy(
                        executionState = session.executionState.copy(activeJobId = jobId)
                    )
                    result = pollBackgroundJob(
                        jobId = jobId,
                        sessionProvider = { session },
                        updateSession = { next, persist ->
                            session = next
                            callbacks.onSessionUpdated(next, persist = persist)
                        },
                        assistantMsgId = assistantMsgId,
                        callId = tc.id,
                        bridge = bridge
                    )
                }

                loopGuard.recordResult(
                    toolName = tc.name,
                    argumentsJson = assessment.sanitizedArgumentsJson,
                    result = result,
                    isMutating = assessment.riskLevel != com.mineserve.ai.api.AiToolRiskLevel.ReadOnly
                )

                val elapsed = (System.currentTimeMillis() - execStartMs).coerceAtLeast(1L)
                session = updateToolCall(session, assistantMsgId, tc.id) {
                    it.copy(
                        status = if (result.isError) AiToolCallStatus.Failed else AiToolCallStatus.Succeeded,
                        resultText = result.text,
                        isError = result.isError,
                        durationMs = elapsed,
                        activeJobId = jobId,
                        finishedAtMs = System.currentTimeMillis()
                    )
                }.let { s ->
                    val rep = generatedReport
                    if (rep != null) {
                        replaceMessage(s, assistantMsgId) { msg ->
                            msg.copy(diagnosticReports = msg.diagnosticReports + rep)
                        }
                    } else s
                }.copy(
                    updatedAtMs = System.currentTimeMillis(),
                    executionState = session.executionState.copy(activeJobId = null)
                )
                callbacks.onSessionUpdated(session, persist = true)

                callbacks.onAuditEntry(
                    AiAuditEntry(
                        id = "aud-${UUID.randomUUID().toString().take(8)}",
                        sessionId = session.id,
                        timestampMs = System.currentTimeMillis(),
                        toolName = tc.name,
                        displayName = displayName,
                        riskLevel = assessment.riskLevel,
                        approvalOutcome = approvalOutcome,
                        argumentsSummary = assessment.argumentsSummary,
                        ok = !result.isError,
                        durationMs = elapsed,
                        resultSummary = result.text.lineSequence().firstOrNull()?.trim().orEmpty().take(120)
                    )
                )
            }

            if (stepBlockedCount > 0 && stepExecutedCount == 0) {
                consecutiveBlockedSteps++
                pendingSystemNudge = "【防死循环强制收敛提醒】上一步的工具调用已全部被防死循环熔断拦截。严禁再次尝试被拦截的 URL、控制台命令或重复参数！请立刻切换至原生工具/替代方案，或直接总结当前已完成进度并向用户汇报收尾。"
                if (consecutiveBlockedSteps >= ToolLoopGuard.MAX_CONSECUTIVE_BLOCKED_STEPS) {
                    val stopNotice = AiChatMessage(
                        id = "loop-stop-${UUID.randomUUID().toString().take(8)}",
                        role = AiMessageRole.Assistant,
                        content = "检测到连续 $consecutiveBlockedSteps 步陷入重复抓取/无效试探循环，已自动触发防死循环保护并停止继续空转（为您节省 Token）。请基于当前已完成步骤调整指令，或直接让我改用替代插件/方案继续。",
                        timestampMs = System.currentTimeMillis()
                    )
                    session = session.copy(
                        messages = session.messages + stopNotice,
                        updatedAtMs = System.currentTimeMillis(),
                        executionState = AiExecutionState(
                            phase = AiExecutionPhase.Idle,
                            currentStep = stepsExecuted,
                            maxSteps = maxSteps,
                            message = "已触发防死循环保护并自动停止"
                        )
                    )
                    callbacks.onSessionUpdated(session, persist = true)
                    return AiTurnOutcome(session = session, completedNormally = true)
                }
            } else if (stepExecutedCount > 0) {
                consecutiveBlockedSteps = 0
                if (stepBlockedCount > 0) {
                    pendingSystemNudge = "【防重复提示】上一步中有部分调用被防死循环熔断拦截，请勿再对已熔断的 URL 或相同参数重试。"
                }
            }
        }

        // 达到本轮步数上限：优雅暂停并落盘，让用户在 UI 一键点击「继续执行」
        session = session.copy(
            updatedAtMs = System.currentTimeMillis(),
            executionState = AiExecutionState(
                phase = AiExecutionPhase.StepLimitReached,
                currentStep = stepsExecuted,
                maxSteps = maxSteps,
                message = "已连续执行 $stepsExecuted 步（达到单轮上限），点击「继续执行」可接着完成任务"
            )
        )
        callbacks.onSessionUpdated(session, persist = true)
        return AiTurnOutcome(session = session, completedNormally = false, hitStepLimit = true)
    }

    private suspend fun pollBackgroundJob(
        jobId: String,
        sessionProvider: () -> AiSession,
        updateSession: (AiSession, Boolean) -> Unit,
        assistantMsgId: String,
        callId: String,
        bridge: AiHostBridge
    ): AiToolResult {
        val started = System.currentTimeMillis()
        while (System.currentTimeMillis() - started < MAX_JOB_POLL_MS) {
            currentCoroutineContext().ensureActive()
            val snap = bridge.jobProgress(jobId, tailLines = 25)
                ?: return AiToolResult("后台任务 $jobId 状态不可读", isError = true)
            val progressText = "${snap.action} · ${snap.state} · ${snap.elapsedMs / 1000}s"
            val updated = updateToolCall(sessionProvider(), assistantMsgId, callId) {
                it.copy(
                    activeJobId = jobId,
                    jobProgressText = progressText,
                    jobTailLines = snap.tailLines
                )
            }
            updateSession(updated, false)
            if (snap.isFinished) {
                val tail = snap.tailLines.takeLast(30).joinToString("\n")
                val body = buildString {
                    appendLine("后台任务 ${snap.id} (${snap.action}) 已结束：state=${snap.state}, 耗时=${snap.elapsedMs}ms")
                    if (snap.summary.isNotBlank()) appendLine("结果：${snap.summary}")
                    if (tail.isNotBlank()) {
                        appendLine("--- 任务日志尾部 ---")
                        append(tail)
                    }
                }
                return AiToolResult(body.trimEnd(), isError = snap.state != "succeeded")
            }
            delay(1_000L)
        }
        return AiToolResult("后台任务 $jobId 运行超时（仍在后台运行），可用 get_job {\"job_id\":\"$jobId\"} 继续查询。", isError = false)
    }

    private fun extractRunningJobId(result: AiToolResult): String? {
        if (result.isError) return null
        val text = result.text
        if (!text.contains("state=running") && !text.contains("\"state\":\"running\"") && !text.contains("get_job")) {
            return null
        }
        return JOB_ID_RE.find(text)?.value
    }

    private fun replaceMessage(
        session: AiSession,
        messageId: String,
        transform: (AiChatMessage) -> AiChatMessage
    ): AiSession = session.copy(
        messages = session.messages.map { if (it.id == messageId) transform(it) else it }
    )

    private fun updateToolCall(
        session: AiSession,
        messageId: String,
        callId: String,
        transform: (AiToolCallRecord) -> AiToolCallRecord
    ): AiSession = replaceMessage(session, messageId) { msg ->
        msg.copy(toolCalls = msg.toolCalls.map { if (it.callId == callId) transform(it) else it })
    }

    companion object {
        const val RUNTIME_VERSION_NAME = "1.4.10"
        const val RUNTIME_VERSION_CODE = 18
        private const val MAX_JOB_POLL_MS = 10 * 60 * 1000L
        private val JOB_ID_RE = Regex("\\bjob-\\d+\\b")
    }
}
