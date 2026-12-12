package com.mineserve.ai.api

import kotlinx.serialization.Serializable
import java.net.HttpURLConnection

/**
 * 宿主 App 与按需联网下载的 AI Agent 运行时（`ai-agent-runtime.dex`）之间的稳定二进制契约（ABI）。
 *
 * 规则：
 * 1. `:app` 静态依赖本模块，`:ai-agent-runtime` 以 `compileOnly` 依赖本模块，因此下载包内不含重复类；
 * 2. 所有持久化数据类全部带默认值，保证旧会话/清单 JSON 向后兼容；
 * 3. `proguard-rules.pro` 全量保留 `com.mineserve.ai.api.**` 及运行时跨类加载边界标准库。
 */
object AiApiContract {
    const val ABI_VERSION = 4
    const val RUNTIME_ENTRY_CLASS = "com.mineserve.ai.runtime.MinexaAiRuntimeEntryPoint"
}

@Serializable
enum class AiProtocol {
    OpenAiCompatible,
    Anthropic,
    Gemini
}

@Serializable
enum class AiPermissionMode {
    /** 标准安全模式：只读与常规操作自动放行；删除、覆盖、重启/停止、还原、Shell 等高危操作必须人工确认。 */
    Standard,
    /** 严格模式：除纯只读工具外，一切变更操作均需逐次人工确认。 */
    Strict,
    /** 完全信任模式：所有本地工具、文件写入/覆盖、启停、Shell 与界面操作全部自动放行，无需人工确认。 */
    FullTrust
}

@Serializable
enum class AiToolLoadMode {
    /** 核心高频工具常驻 + AI 按需调用 load_tool_group 展开对应领域，节省 ~70% Token。 */
    DynamicGroups,
    /** 每次对话直接注入全部工具 Schema（适合超大上下文旗舰模型）。 */
    AllTools
}

@Serializable
enum class AiOperationMode {
    /** 使用工具：仅通过后端 Agent 工具调用完成任务。 */
    ToolsOnly,
    /** 使用界面操作：直接通过原生组件交互操作本 App 内部界面与控件（禁止截屏）。 */
    UiOnly,
    /** 工具为主，界面操作为辅：优先调用后端工具，必要时通过原生界面交互补充。 */
    ToolsFirstUiFallback
}

@Serializable
enum class AiWebSearchProvider {
    /** 多引擎元搜索与 RRF 融合（自动并发聚合国内免 Key 源、权威知识源与模型原生搜索，含自适应熔断与多源印证）。 */
    BuiltIn,
    /** Tavily Search API（AI 原生搜索与正文抽取，需配置 API Key）。 */
    Tavily,
    /** Brave Search API（独立索引高质量检索，需配置 API Key）。 */
    Brave,
    /** 博查 Bocha AI Search（国内高质量语义搜索与摘要，需配置 API Key）。 */
    Bocha,
    /** Exa Neural Search（面向技术文档/代码/论文的语义检索，需配置 API Key）。 */
    Exa,
    /** Jina Search + Reader（s.jina.ai / r.jina.ai，免 Key 可用，配置 Key 可提升并发与配额）。 */
    Jina,
    /** 自建 SearXNG 实例（需配置 Base URL）。 */
    Searxng,
    /** UApiPro 聚合搜索 API（完全免费免 Key，国内直连纯 JSON，失败自动回退）。 */
    UapiPro,
    /** 神马 / 夸克移动搜索（完全免费免 Key，国内直连，失败自动回退）。 */
    Shenma,
    /** 360 搜索（完全免费免 Key，国内直连，触发风控自动回退）。 */
    So360,
    /** 必应中文（cn.bing.com RSS + HTML，免 Key 国内直连，失败自动回退）。 */
    BingCn
}

@Serializable
enum class AiWebSearchDepth {
    /** 快速模式：并发聚合多引擎摘要，最低延迟。 */
    Fast,
    /** 均衡模式：多源 RRF 融合与相关性重排（默认）。 */
    Balanced,
    /** 深度研究：自动并发抓取 Top 页面正文并通过 BM25/MMR 提炼高密度带引文片段。 */
    Deep
}

@Serializable
data class AiSearchBackendProbeResult(
    val id: String,
    val displayName: String,
    val domesticDirect: Boolean = true,
    val ok: Boolean = false,
    val latencyMs: Long = 0L,
    val resultCount: Int = 0,
    val statusNote: String = "",
    val healthState: String = ""
)

@Serializable
enum class AiToolRiskLevel {
    ReadOnly,
    SafeWrite,
    Dangerous
}

@Serializable
enum class AiReasoningEffort {
    /** 跟随模型默认思考行为（不主动传思考强度参数，兼容所有普通非思考模型）。 */
    Auto,
    /** 尽量关闭思考/推理过程，追求最低延迟与最少 Token 消耗。 */
    Off,
    /** 低思考强度，适合常规操作与简单排错。 */
    Low,
    /** 中等思考强度，平衡深度与速度。 */
    Medium,
    /** 高思考强度，适合复杂崩溃定位与多步规划。 */
    High
}

@Serializable
data class AiProviderPreset(
    val id: String,
    val displayName: String,
    val protocol: AiProtocol,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val requiresApiKey: Boolean = true
)

@Serializable
data class AiProviderProfile(
    val id: String,
    val name: String,
    val protocol: AiProtocol = AiProtocol.OpenAiCompatible,
    val baseUrl: String = "https://api.openai.com/v1",
    val model: String = "gpt-4o-mini",
    val temperature: Double = 0.2,
    val maxOutputTokens: Int = 8192,
    val presetId: String = "custom"
)

@Serializable
data class AiRemoteMcpServer(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true
)

@Serializable
data class AiAgentSettings(
    val activeProfileId: String = "",
    val maxStepsPerTurn: Int = 20,
    val permissionMode: AiPermissionMode = AiPermissionMode.Standard,
    val toolLoadMode: AiToolLoadMode = AiToolLoadMode.DynamicGroups,
    val customSystemPrompt: String = "",
    val contextCharBudget: Int = 128_000,
    val customManifestUrl: String = "",
    val remoteMcpServers: List<AiRemoteMcpServer> = emptyList(),
    /** 执行操作模式：使用工具 / 使用界面操作 / 工具为主界面为辅。 */
    val operationMode: AiOperationMode = AiOperationMode.ToolsFirstUiFallback,
    /** 视觉能力开关：仅控制用户主动上传的图片是否作为多模态图像发给模型，严禁用于截屏操作 App。 */
    val visionEnabled: Boolean = false,
    /** AI 联网搜索开关：开启后向模型开放 web_search / web_fetch 工具。 */
    val webSearchEnabled: Boolean = true,
    /** 联网搜索引擎提供商（默认内置多引擎 RRF 聚合）。 */
    val webSearchProvider: AiWebSearchProvider = AiWebSearchProvider.BuiltIn,
    /** 自定义 SearXNG 等搜索服务地址。 */
    val webSearchBaseUrl: String = "",
    /** 默认联网检索深度（Fast / Balanced / Deep）。 */
    val webSearchDepth: AiWebSearchDepth = AiWebSearchDepth.Balanced,
    /** web_fetch 遇到前端 SPA 空壳或反爬拦截时，自动回退 Jina Reader（仅公开 URL，经 SSRF 校验）。 */
    val webSearchReaderFallback: Boolean = true,
    /** 强制检索结果输出规范编号引文 [1]/[2] 与多源印证元信息。 */
    val webSearchAutoCite: Boolean = true,
    /** 模型思考/推理强度（Auto / Off / Low / Medium / High）。 */
    val reasoningEffort: AiReasoningEffort = AiReasoningEffort.Auto,
    /** 运行中达到阈值时自动压缩早期上下文（保留原始消息可随时撤销）。 */
    val autoCompactEnabled: Boolean = true,
    /** 自动压缩触发阈值百分比（55–95，默认 80%）。 */
    val autoCompactThresholdPercent: Int = 80,
    /** 自动压缩优先调用当前模型提炼语义摘要（失败自动降级本地快速摘要）。 */
    val autoCompactUseLlm: Boolean = true
)

@Serializable
data class AiAttachment(
    val id: String,
    val displayName: String,
    val mimeType: String = "application/octet-stream",
    val sizeBytes: Long = 0L,
    val isImage: Boolean = false,
    val localPath: String = "",
    val textPreview: String = "",
    val truncated: Boolean = false
)

@Serializable
data class AiDiagnosticReportInfo(
    val id: String,
    val fileName: String,
    val filePath: String,
    val title: String,
    val summary: String = "",
    val createdAtMs: Long = 0L,
    val sizeBytes: Long = 0L,
    val redactedCount: Int = 0
)

@Serializable
data class AiToolDefinition(
    val name: String,
    val description: String,
    val categoryId: String,
    val inputSchemaJson: String
)

@Serializable
data class AiToolResult(
    val text: String,
    val isError: Boolean = false
)

@Serializable
data class AiJobSnapshot(
    val id: String,
    val action: String,
    val state: String,
    val isFinished: Boolean,
    val elapsedMs: Long,
    val summary: String,
    val lineCount: Int,
    val tailLines: List<String> = emptyList()
)

@Serializable
data class AiToolGroupMeta(
    val id: String,
    val title: String,
    val description: String,
    val tools: List<String> = emptyList()
)

@Serializable
data class AiQuickPrompt(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val prompt: String
)

@Serializable
data class AiPlaybook(
    val id: String,
    val title: String,
    val triggers: List<String> = emptyList(),
    val guidance: String
)

@Serializable
data class AiToolPack(
    val version: String = "1.0.0",
    val groups: List<AiToolGroupMeta> = emptyList(),
    val toolLabels: Map<String, String> = emptyMap(),
    val quickPrompts: List<AiQuickPrompt> = emptyList(),
    val playbooks: List<AiPlaybook> = emptyList()
)

@Serializable
enum class AiMessageRole {
    User,
    Assistant,
    SystemNotice
}

@Serializable
enum class AiToolCallStatus {
    PendingApproval,
    Approved,
    Rejected,
    Running,
    Succeeded,
    Failed,
    Cancelled
}

@Serializable
data class AiToolCallRecord(
    val callId: String,
    val toolName: String,
    val displayName: String = "",
    val argumentsJson: String = "{}",
    val argumentsSummary: String = "",
    val riskLevel: AiToolRiskLevel = AiToolRiskLevel.ReadOnly,
    val riskReason: String = "",
    val status: AiToolCallStatus = AiToolCallStatus.Running,
    val resultText: String = "",
    val isError: Boolean = false,
    val durationMs: Long = 0L,
    val activeJobId: String? = null,
    val jobProgressText: String = "",
    val jobTailLines: List<String> = emptyList(),
    val startedAtMs: Long = 0L,
    val finishedAtMs: Long = 0L,
    val allowSessionTrust: Boolean = false,
    /** Gemini 2.5/3 思考模型在多轮工具调用时返回的思维签名，下轮原样透传避免接口报 400。 */
    val thoughtSignature: String = ""
)

@Serializable
data class AiChatMessage(
    val id: String,
    val role: AiMessageRole,
    val content: String = "",
    val reasoning: String = "",
    val toolCalls: List<AiToolCallRecord> = emptyList(),
    val timestampMs: Long = 0L,
    val isStreaming: Boolean = false,
    val errorMessage: String? = null,
    val attachments: List<AiAttachment> = emptyList(),
    val diagnosticReports: List<AiDiagnosticReportInfo> = emptyList(),
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val durationMs: Long = 0L
)

@Serializable
enum class AiExecutionPhase {
    Idle,
    Thinking,
    RunningTool,
    WaitingApproval,
    Interrupted,
    StepLimitReached,
    Error
}

@Serializable
data class AiExecutionState(
    val phase: AiExecutionPhase = AiExecutionPhase.Idle,
    val currentStep: Int = 0,
    val maxSteps: Int = 20,
    val activeToolName: String = "",
    val activeToolDisplayName: String = "",
    val activeJobId: String? = null,
    val startedAtMs: Long = 0L,
    val message: String = "",
    val pendingApprovalCallId: String? = null
)

@Serializable
data class AiApprovalRequest(
    val sessionId: String,
    val callId: String,
    val toolName: String,
    val displayName: String,
    val riskLevel: AiToolRiskLevel,
    val riskReason: String,
    val argumentsSummary: String,
    val rawArgumentsJson: String,
    val allowSessionTrust: Boolean
)

@Serializable
enum class AiApprovalDecision {
    AllowOnce,
    AllowForSession,
    Deny
}

@Serializable
data class AiAuditEntry(
    val id: String,
    val sessionId: String,
    val timestampMs: Long,
    val toolName: String,
    val displayName: String,
    val riskLevel: AiToolRiskLevel,
    val approvalOutcome: String,
    val argumentsSummary: String,
    val ok: Boolean,
    val durationMs: Long,
    val resultSummary: String
)

@Serializable
data class AiSession(
    val id: String,
    val title: String,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val messages: List<AiChatMessage> = emptyList(),
    val loadedToolGroups: List<String> = emptyList(),
    val executionState: AiExecutionState = AiExecutionState(),
    val trustedTools: List<String> = emptyList(),
    val totalInputTokens: Long = 0L,
    val totalOutputTokens: Long = 0L,
    /** 最近一次发往模型的输入 Token 数（直观反映当前上下文窗口实际占用）。 */
    val lastPromptTokens: Long = 0L,
    /** 手动压缩上下文生成的结构化历史摘要（非空且配合 compactedBeforeMessageId 生效）。 */
    val compactedSummary: String = "",
    /** 摘要覆盖边界：此消息 ID 之前的早期对话发给模型时用摘要替代（原消息保留在界面可翻看）。 */
    val compactedBeforeMessageId: String = "",
    /** 本次手动压缩所覆盖的早期消息条数。 */
    val compactedMessageCount: Int = 0
)

@Serializable
data class AiContextMessagePreview(
    val id: String,
    val role: AiMessageRole,
    val charCount: Int = 0,
    val toolCallCount: Int = 0,
    val isCompacted: Boolean = false,
    val preview: String = ""
)

@Serializable
data class AiContextSnapshot(
    val charBudget: Int = 48_000,
    val effectiveTotalChars: Int = 0,
    val estimatedTokens: Long = 0L,
    val lastPromptTokens: Long = 0L,
    val totalInputTokens: Long = 0L,
    val totalOutputTokens: Long = 0L,
    val systemPromptChars: Int = 0,
    val toolsSchemaChars: Int = 0,
    val activeToolCount: Int = 0,
    val historyTextChars: Int = 0,
    val toolOutputChars: Int = 0,
    val compactedSummaryChars: Int = 0,
    val totalMessageCount: Int = 0,
    val activeMessageCount: Int = 0,
    val compactedMessageCount: Int = 0,
    val loadedToolGroups: List<String> = emptyList(),
    val systemPromptPreview: String = "",
    val compactedSummary: String = "",
    val messages: List<AiContextMessagePreview> = emptyList(),
    val autoTruncated: Boolean = false
)

data class AiContextCompactionRequest(
    val session: AiSession,
    val profile: AiProviderProfile,
    val apiKey: String,
    val settings: AiAgentSettings,
    val toolPack: AiToolPack,
    val focusHint: String = "",
    val keepRecentMessages: Int = 4,
    val localOnly: Boolean = false
)

@Serializable
data class AiContextCompactionResult(
    val ok: Boolean,
    val usedLlm: Boolean = false,
    val session: AiSession,
    val compactedMessageCount: Int = 0,
    val beforeChars: Int = 0,
    val afterChars: Int = 0,
    val summary: String = "",
    val errorMessage: String? = null
)

@Serializable
data class AiConnectionTestResult(
    val ok: Boolean,
    val latencyMs: Long = 0L,
    val message: String = "",
    val detectedModels: List<String> = emptyList()
)

@Serializable
data class AiRuntimeInfo(
    val versionName: String,
    val versionCode: Int,
    val abiVersion: Int,
    val engineName: String
)

data class AiTurnRequest(
    val session: AiSession,
    val profile: AiProviderProfile,
    val apiKey: String,
    val settings: AiAgentSettings,
    val toolPack: AiToolPack,
    val remoteMcpTokens: Map<String, String> = emptyMap(),
    val resumeFromCheckpoint: Boolean = false,
    val webSearchApiKey: String = ""
)

data class AiTurnOutcome(
    val session: AiSession,
    val completedNormally: Boolean,
    val hitStepLimit: Boolean = false,
    val interrupted: Boolean = false,
    val errorMessage: String? = null
)

/**
 * 宿主向可下载运行时提供的受控桥接接口。
 */
interface AiHostBridge {
    fun toolDefinitions(): List<AiToolDefinition>
    suspend fun executeLocalTool(name: String, argumentsJson: String): AiToolResult
    fun jobProgress(jobId: String, tailLines: Int = 30): AiJobSnapshot?
    fun serverFileExists(relPath: String, serverName: String? = null): Boolean
    fun buildEnvironmentSnapshot(): String
    fun openHttpConnection(url: String): HttpURLConnection
    fun logDebug(tag: String, message: String)

    /** 读取用户主动上传的图片附件并按需缩放编码为 (mimeType, base64)，仅在视觉开关开启时由运行时调用。 */
    fun readAttachmentImageBase64(localPath: String, maxDimensionPx: Int = 1536): Pair<String, String>? = null

    /** 执行本 App 原生界面组件操作（无截图、无无障碍/悬浮窗高权限）。 */
    suspend fun executeUiAction(action: String, argumentsJson: String): AiToolResult =
        AiToolResult("当前宿主版本不支持原生界面交互", isError = true)

    /** 查询当前 App 所在页面与可见路由摘要。 */
    fun getCurrentScreenSummary(): String = ""

    /** 采集真实设备/权限/日志并生成自动脱敏 TXT 诊断报告（仅保存本地，由用户决定是否分享给作者）。 */
    suspend fun generateDiagnosticReport(argumentsJson: String): AiDiagnosticReportInfo? = null
}

/**
 * 运行时在执行多步任务时实时回调宿主 UI 与持久化层。
 */
interface AiTurnCallbacks {
    fun onSessionUpdated(session: AiSession, persist: Boolean)
    suspend fun requestApproval(request: AiApprovalRequest): AiApprovalDecision
    fun onAuditEntry(entry: AiAuditEntry)
}

/**
 * 可下载运行时包（`ai-agent-runtime.dex`）必须实现的唯一入口接口（无参构造）。
 */
interface AiRuntimeEntryPoint {
    val abiVersion: Int
    val info: AiRuntimeInfo

    suspend fun testConnection(
        profile: AiProviderProfile,
        apiKey: String,
        bridge: AiHostBridge
    ): AiConnectionTestResult

    suspend fun fetchModels(
        profile: AiProviderProfile,
        apiKey: String,
        bridge: AiHostBridge
    ): Result<List<String>>

    suspend fun runTurn(
        request: AiTurnRequest,
        bridge: AiHostBridge,
        callbacks: AiTurnCallbacks
    ): AiTurnOutcome

    fun exportSessionMarkdown(session: AiSession): String

    fun inspectContext(
        request: AiTurnRequest,
        bridge: AiHostBridge
    ): AiContextSnapshot = AiContextSnapshot(
        charBudget = request.settings.contextCharBudget,
        lastPromptTokens = request.session.lastPromptTokens,
        totalInputTokens = request.session.totalInputTokens,
        totalOutputTokens = request.session.totalOutputTokens,
        totalMessageCount = request.session.messages.size,
        loadedToolGroups = request.session.loadedToolGroups,
        compactedSummary = request.session.compactedSummary,
        compactedMessageCount = request.session.compactedMessageCount
    )

    suspend fun compactContext(
        request: AiContextCompactionRequest,
        bridge: AiHostBridge
    ): AiContextCompactionResult = AiContextCompactionResult(
        ok = false,
        session = request.session,
        errorMessage = "当前运行时版本不支持上下文压缩"
    )

    suspend fun probeWebSearchBackends(
        settings: AiAgentSettings,
        webSearchApiKey: String,
        profile: AiProviderProfile?,
        llmApiKey: String,
        bridge: AiHostBridge
    ): List<AiSearchBackendProbeResult> = emptyList()
}
