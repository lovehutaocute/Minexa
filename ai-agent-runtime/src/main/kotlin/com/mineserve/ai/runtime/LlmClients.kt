package com.mineserve.ai.runtime

import com.mineserve.ai.api.AiAttachment
import com.mineserve.ai.api.AiChatMessage
import com.mineserve.ai.api.AiConnectionTestResult
import com.mineserve.ai.api.AiHostBridge
import com.mineserve.ai.api.AiMessageRole
import com.mineserve.ai.api.AiProtocol
import com.mineserve.ai.api.AiProviderProfile
import com.mineserve.ai.api.AiReasoningEffort
import com.mineserve.ai.api.AiToolCallStatus
import com.mineserve.ai.api.AiToolDefinition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.util.UUID

/**
 * 统一三协议流式大模型客户端（OpenAI 兼容 / Anthropic 原生 / Google Gemini 原生）。
 * 零重型第三方网络库依赖，直接走宿主提供的 [AiHostBridge.openHttpConnection]（自动兼容 Android 8/9 TLS 1.3）。
 */
internal object LlmClients {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    data class ParsedToolCall(
        val id: String,
        val name: String,
        val argumentsJson: String,
        val thoughtSignature: String = "",
        val hasTruncatedArgs: Boolean = false
    )

    data class StreamCompletion(
        val content: String,
        val reasoning: String,
        val toolCalls: List<ParsedToolCall>,
        val inputTokens: Long = 0L,
        val outputTokens: Long = 0L,
        val usageEstimated: Boolean = false,
        val finishReason: String = ""
    ) {
        val hitMaxTokens: Boolean
            get() = finishReason.equals("length", ignoreCase = true) ||
                finishReason.equals("max_tokens", ignoreCase = true)
    }

    interface StreamListener {
        fun onTextDelta(delta: String)
        fun onReasoningDelta(delta: String)
        fun onRetryNotice(attempt: Int, maxRetries: Int, reason: String) {}
    }

    suspend fun streamChat(
        profile: AiProviderProfile,
        apiKey: String,
        systemPrompt: String,
        messages: List<AiChatMessage>,
        tools: List<AiToolDefinition>,
        bridge: AiHostBridge,
        listener: StreamListener,
        visionEnabled: Boolean = false,
        reasoningEffort: AiReasoningEffort = AiReasoningEffort.Auto
    ): StreamCompletion {
        var attempt = 0
        val maxRetries = 2
        var includeStreamOptions = true
        var sendReasoningEffort = reasoningEffort != AiReasoningEffort.Auto
        var expandMaxTokensForReasoning = true
        while (true) {
            var emittedAny = false
            val trackingListener = object : StreamListener {
                override fun onTextDelta(delta: String) {
                    emittedAny = true
                    listener.onTextDelta(delta)
                }
                override fun onReasoningDelta(delta: String) {
                    emittedAny = true
                    listener.onReasoningDelta(delta)
                }
                override fun onRetryNotice(attempt: Int, maxRetries: Int, reason: String) {
                    listener.onRetryNotice(attempt, maxRetries, reason)
                }
            }
            try {
                val raw = when (profile.protocol) {
                    AiProtocol.OpenAiCompatible -> streamOpenAi(
                        profile, apiKey, systemPrompt, messages, tools, bridge, trackingListener,
                        visionEnabled, reasoningEffort, includeStreamOptions, sendReasoningEffort,
                        expandMaxTokensForReasoning
                    )
                    AiProtocol.Anthropic -> streamAnthropic(
                        profile, apiKey, systemPrompt, messages, tools, bridge, trackingListener,
                        visionEnabled, reasoningEffort, sendReasoningEffort
                    )
                    AiProtocol.Gemini -> streamGemini(
                        profile, apiKey, systemPrompt, messages, tools, bridge, trackingListener,
                        visionEnabled, reasoningEffort, sendReasoningEffort,
                        expandMaxTokensForReasoning
                    )
                }
                return ensureUsageTokens(raw, systemPrompt, messages, tools)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val msg = t.message.orEmpty()
                val lower = msg.lowercase()
                if (!emittedAny && msg.contains("HTTP 400")) {
                    if (includeStreamOptions && (lower.contains("stream_options") || lower.contains("include_usage"))) {
                        includeStreamOptions = false
                        bridge.logDebug("LlmClients", "Provider rejected stream_options, retrying without it")
                        continue
                    }
                    if (expandMaxTokensForReasoning &&
                        effectiveMaxOutputTokens(profile, reasoningEffort, true) > profile.maxOutputTokens &&
                        (lower.contains("max_tokens") || lower.contains("max_completion_tokens") || lower.contains("maxoutputtokens") || lower.contains("exceed") || lower.contains("range"))
                    ) {
                        expandMaxTokensForReasoning = false
                        bridge.logDebug("LlmClients", "Provider rejected expanded max_tokens, retrying with profile maxOutputTokens=${profile.maxOutputTokens}")
                        continue
                    }
                    if (sendReasoningEffort && (
                            lower.contains("reasoning_effort") ||
                                lower.contains("reasoning") ||
                                lower.contains("thinking") ||
                                lower.contains("budget_tokens") ||
                                lower.contains("thinkingconfig") ||
                                lower.contains("thinkingbudget")
                            )
                    ) {
                        sendReasoningEffort = false
                        bridge.logDebug("LlmClients", "Provider rejected reasoning/thinking parameter, retrying with model default")
                        continue
                    }
                }
                if (emittedAny || attempt >= maxRetries || !isRetryableError(t)) throw t
                attempt++
                val backoffMs = if (attempt == 1) 800L else 1800L
                val shortReason = msg.take(80).ifBlank { t.javaClass.simpleName }
                bridge.logDebug("LlmClients", "Transient LLM error ($shortReason), retry #$attempt after ${backoffMs}ms")
                listener.onRetryNotice(attempt, maxRetries, shortReason)
                delay(backoffMs)
            }
        }
    }

    private fun ensureUsageTokens(
        completion: StreamCompletion,
        systemPrompt: String,
        messages: List<AiChatMessage>,
        tools: List<AiToolDefinition>
    ): StreamCompletion {
        var inTok = completion.inputTokens
        var outTok = completion.outputTokens
        var estimated = false
        if (inTok <= 0L) {
            val historyApprox = buildString {
                append(systemPrompt)
                tools.forEach { t -> append(t.name).append(t.description).append(t.inputSchemaJson) }
                messages.forEach { m ->
                    append(m.content)
                    m.toolCalls.forEach { tc ->
                        append(tc.toolName).append(tc.argumentsJson).append(tc.resultText.take(4000))
                    }
                }
            }
            inTok = ContextCompactor.estimateTokens(historyApprox)
            estimated = true
        }
        if (outTok <= 0L) {
            val outApprox = buildString {
                append(completion.content)
                append(completion.reasoning)
                completion.toolCalls.forEach { tc -> append(tc.name).append(tc.argumentsJson) }
            }
            if (outApprox.isNotEmpty()) {
                outTok = ContextCompactor.estimateTokens(outApprox)
                estimated = true
            }
        }
        return completion.copy(inputTokens = inTok, outputTokens = outTok, usageEstimated = estimated)
    }

    private fun isRetryableError(t: Throwable): Boolean {
        if (t is java.io.IOException) return true
        val msg = t.message.orEmpty()
        return msg.contains("HTTP 429") || msg.contains("HTTP 500") || msg.contains("HTTP 502") ||
            msg.contains("HTTP 503") || msg.contains("HTTP 504")
    }

    suspend fun fetchModels(
        profile: AiProviderProfile,
        apiKey: String,
        bridge: AiHostBridge
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = profile.baseUrl.trim().trimEnd('/')
            require(base.startsWith("http://") || base.startsWith("https://")) { "API 地址必须以 http:// 或 https:// 开头" }
            when (profile.protocol) {
                AiProtocol.OpenAiCompatible -> {
                    val url = if (base.endsWith("/models")) base else "$base/models"
                    val resp = httpGetJson(url, buildMap {
                        if (apiKey.isNotBlank()) put("Authorization", "Bearer $apiKey")
                    }, bridge)
                    val arr = resp["data"]?.jsonArray ?: resp["models"]?.jsonArray ?: JsonArray(emptyList())
                    arr.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.content }.distinct().sorted()
                }
                AiProtocol.Anthropic -> {
                    val url = if (base.endsWith("/v1")) "$base/models" else "$base/v1/models"
                    val resp = httpGetJson(url, mapOf(
                        "x-api-key" to apiKey,
                        "anthropic-version" to "2023-06-01"
                    ), bridge)
                    val arr = resp["data"]?.jsonArray ?: JsonArray(emptyList())
                    arr.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.content }.distinct().sorted()
                }
                AiProtocol.Gemini -> {
                    val root = if (base.endsWith("/v1beta")) base else "$base/v1beta"
                    val encKey = URLEncoder.encode(apiKey, "UTF-8")
                    val url = "$root/models?key=$encKey"
                    val resp = httpGetJson(url, emptyMap(), bridge)
                    val arr = resp["models"]?.jsonArray ?: JsonArray(emptyList())
                    arr.mapNotNull { obj ->
                        val name = obj.jsonObject["name"]?.jsonPrimitive?.content?.removePrefix("models/") ?: return@mapNotNull null
                        val methods = obj.jsonObject["supportedGenerationMethods"]?.jsonArray
                            ?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
                        if (methods.isEmpty() || "generateContent" in methods) name else null
                    }.distinct().sorted()
                }
            }
        }
    }

    suspend fun testConnection(
        profile: AiProviderProfile,
        apiKey: String,
        bridge: AiHostBridge
    ): AiConnectionTestResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        // 先尝试拉取模型列表；部分中转站禁用了 /models，则回退发起一次极短对话探测
        val modelsRes = fetchModels(profile, apiKey, bridge)
        if (modelsRes.isSuccess) {
            val models = modelsRes.getOrDefault(emptyList())
            val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            return@withContext AiConnectionTestResult(
                ok = true,
                latencyMs = elapsed,
                message = if (models.isNotEmpty()) "连接成功（发现 ${models.size} 个可用模型）" else "连接成功",
                detectedModels = models
            )
        }
        runCatching {
            val probeMsg = listOf(
                AiChatMessage(id = "probe", role = AiMessageRole.User, content = "Reply with OK.")
            )
            val probeProfile = profile.copy(maxOutputTokens = 32, temperature = 0.0)
            streamChat(
                profile = probeProfile,
                apiKey = apiKey,
                systemPrompt = "Reply with OK only.",
                messages = probeMsg,
                tools = emptyList(),
                bridge = bridge,
                listener = object : StreamListener {
                    override fun onTextDelta(delta: String) {}
                    override fun onReasoningDelta(delta: String) {}
                }
            )
            val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            AiConnectionTestResult(ok = true, latencyMs = elapsed, message = "对话接口连接成功")
        }.getOrElse { e ->
            AiConnectionTestResult(
                ok = false,
                latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
                message = e.message ?: e.javaClass.simpleName
            )
        }
    }

    // ══════════════════════════════════════════════════════════
    // 1. OpenAI Compatible (/chat/completions)
    // ══════════════════════════════════════════════════════════

    /**
     * 思考/推理模型（如 deepseek-reasoner / deepseek-flash / Gemini 思考版）会把 reasoning_content 计入 max_tokens。
     * 若旧配置沿用了 4096 上限且未关闭思考，单步长思考极易把工具调用 JSON 或正文直接截断，
     * 这里在非探测请求下自动扩容至至少 8192（高思考 16384），若供应商报 400 则自动回退原值。
     */
    internal fun effectiveMaxOutputTokens(
        profile: AiProviderProfile,
        reasoningEffort: AiReasoningEffort,
        expandForReasoning: Boolean
    ): Int {
        val base = profile.maxOutputTokens
        if (base <= 0) return 0
        if (!expandForReasoning || base <= 256 || reasoningEffort == AiReasoningEffort.Off) {
            return base
        }
        val floor = when (reasoningEffort) {
            AiReasoningEffort.High -> 16_384
            AiReasoningEffort.Medium, AiReasoningEffort.Auto -> 8_192
            AiReasoningEffort.Low -> 6_144
            AiReasoningEffort.Off -> base
        }
        return maxOf(base, floor)
    }

    internal fun recentImageMessageIndices(messages: List<AiChatMessage>, maxRecentImageTurns: Int = 2): Set<Int> {
        val imageUserIndices = messages.mapIndexedNotNull { idx, m ->
            if (m.role == AiMessageRole.User && m.attachments.any { it.isImage }) idx else null
        }
        return imageUserIndices.takeLast(maxRecentImageTurns).toSet()
    }

    private suspend fun streamOpenAi(
        profile: AiProviderProfile,
        apiKey: String,
        systemPrompt: String,
        messages: List<AiChatMessage>,
        tools: List<AiToolDefinition>,
        bridge: AiHostBridge,
        listener: StreamListener,
        visionEnabled: Boolean,
        reasoningEffort: AiReasoningEffort,
        includeStreamOptions: Boolean,
        sendReasoningEffort: Boolean,
        expandMaxTokensForReasoning: Boolean
    ): StreamCompletion = withContext(Dispatchers.IO) {
        val base = profile.baseUrl.trim().trimEnd('/')
        val endpoint = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"

        val assistantToolIndices = messages.mapIndexedNotNull { idx, m ->
            if (m.role == AiMessageRole.Assistant && m.toolCalls.isNotEmpty()) idx else null
        }
        val activeImageMsgIndices = recentImageMessageIndices(messages)
        val effectiveMax = effectiveMaxOutputTokens(profile, reasoningEffort, expandMaxTokensForReasoning)

        val bodyJson = buildJsonObject {
            put("model", profile.model.trim())
            put("stream", true)
            if (includeStreamOptions) {
                put("stream_options", buildJsonObject { put("include_usage", true) })
            }
            put("temperature", profile.temperature)
            if (effectiveMax > 0) put("max_tokens", effectiveMax)
            if (sendReasoningEffort && reasoningEffort != AiReasoningEffort.Auto) {
                val effortStr = when (reasoningEffort) {
                    AiReasoningEffort.Off -> "none"
                    AiReasoningEffort.Low -> "low"
                    AiReasoningEffort.Medium -> "medium"
                    AiReasoningEffort.High -> "high"
                    AiReasoningEffort.Auto -> null
                }
                if (effortStr != null) put("reasoning_effort", effortStr)
            }
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                })
                messages.forEachIndexed { msgIdx, msg ->
                    when (msg.role) {
                        AiMessageRole.User -> add(
                            buildOpenAiUserMessage(
                                msg = msg,
                                visionEnabled = visionEnabled,
                                includeImagePixels = msgIdx in activeImageMsgIndices,
                                bridge = bridge
                            )
                        )
                        AiMessageRole.Assistant -> {
                            if (msg.content.isNotBlank() || msg.toolCalls.isNotEmpty()) {
                                val pos = assistantToolIndices.indexOf(msgIdx)
                                val stepsFromEnd = if (pos < 0) 0 else (assistantToolIndices.lastIndex - pos).coerceAtLeast(0)
                                add(buildJsonObject {
                                    put("role", "assistant")
                                    if (msg.content.isNotEmpty() || msg.toolCalls.isEmpty()) {
                                        put("content", msg.content)
                                    }
                                    if (msg.toolCalls.isNotEmpty()) {
                                        put("tool_calls", buildJsonArray {
                                            msg.toolCalls.forEach { tc ->
                                                add(buildJsonObject {
                                                    put("id", tc.callId)
                                                    put("type", "function")
                                                    put("function", buildJsonObject {
                                                        put("name", tc.toolName)
                                                        put("arguments", tc.argumentsJson.ifBlank { "{}" })
                                                    })
                                                })
                                            }
                                        })
                                    }
                                })
                                // 每个已结束的工具调用按 tool role 回传结果（结合分层历史裁剪）
                                msg.toolCalls.forEach { tc ->
                                    if (tc.status != AiToolCallStatus.PendingApproval && tc.status != AiToolCallStatus.Running) {
                                        add(buildJsonObject {
                                            put("role", "tool")
                                            put("tool_call_id", tc.callId)
                                            put("content", ContextCompactor.compactToolResultForHistory(tc, toolResultForLlm(tc), stepsFromEnd))
                                        })
                                    }
                                }
                            }
                        }
                        AiMessageRole.SystemNotice -> Unit
                    }
                }
            })
            if (tools.isNotEmpty()) {
                put("tools", buildJsonArray {
                    tools.forEach { t ->
                        add(buildJsonObject {
                            put("type", "function")
                            put("function", buildJsonObject {
                                put("name", t.name)
                                put("description", t.description)
                                put("parameters", parseSchemaObject(t.inputSchemaJson))
                            })
                        })
                    }
                })
                put("tool_choice", "auto")
            }
        }

        val headers = buildMap {
            put("Content-Type", "application/json; charset=utf-8")
            put("Accept", "text/event-stream, application/json")
            if (apiKey.isNotBlank()) put("Authorization", "Bearer $apiKey")
        }

        val conn = openPostConnection(endpoint, headers, bodyJson.toString(), bridge)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) runCatching { conn.disconnect() }
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("OpenAI API HTTP $code: ${readErrorBody(conn)}")
            }
            val contentType = conn.contentType.orEmpty().lowercase()
            val contentBuf = StringBuilder()
            val reasoningBuf = StringBuilder()
            val toolAccum = LinkedHashMap<Int, ToolAccumulator>()
            var inputTokens = 0L
            var outputTokens = 0L
            var finishReason = ""

            if (contentType.contains("application/json") && !contentType.contains("event-stream")) {
                // 兼容部分中转站忽略 stream=true 直接返回完整 JSON
                val raw = readStreamAll(conn.inputStream)
                val root = json.parseToJsonElement(raw).asObjOrNull()
                    ?: throw IllegalStateException("OpenAI API 返回非 JSON 对象")
                val firstChoice = root["choices"].asArrOrNull()?.firstOrNull().asObjOrNull()
                firstChoice?.get("finish_reason")?.asStringOrEmpty()?.takeIf { it.isNotBlank() }?.let { finishReason = it }
                val msg = firstChoice?.get("message").asObjOrNull()
                val text = msg?.get("content")?.asStringOrEmpty().orEmpty()
                val reason = (msg?.get("reasoning_content") ?: msg?.get("reasoning"))?.asStringOrEmpty().orEmpty()
                if (reason.isNotEmpty()) {
                    reasoningBuf.append(reason)
                    listener.onReasoningDelta(reason)
                }
                if (text.isNotEmpty()) {
                    contentBuf.append(text)
                    listener.onTextDelta(text)
                }
                msg?.get("tool_calls").asArrOrNull()?.forEachIndexed { idx, el ->
                    val o = el.asObjOrNull() ?: return@forEachIndexed
                    val fn = o["function"].asObjOrNull()
                    toolAccum[idx] = ToolAccumulator(
                        id = o["id"]?.asStringOrEmpty().orEmpty().ifBlank { "call_${UUID.randomUUID().toString().take(8)}" },
                        name = fn?.get("name")?.asStringOrEmpty().orEmpty(),
                        args = StringBuilder(fn?.get("arguments")?.asStringOrEmpty().orEmpty())
                    )
                }
                root["usage"].asObjOrNull()?.let { u ->
                    inputTokens = u["prompt_tokens"].asLongOrNull() ?: 0L
                    outputTokens = u["completion_tokens"].asLongOrNull() ?: 0L
                }
            } else {
                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val line = reader.readLine() ?: break
                        val trimmed = line.trim()
                        if (!trimmed.startsWith("data:")) continue
                        val data = trimmed.removePrefix("data:").trim()
                        if (data.isEmpty() || data == "[DONE]") continue
                        val obj = runCatching { json.parseToJsonElement(data).asObjOrNull() }.getOrNull() ?: continue
                        obj["usage"].asObjOrNull()?.let { u ->
                            u["prompt_tokens"].asLongOrNull()?.let { inputTokens = it }
                            u["completion_tokens"].asLongOrNull()?.let { outputTokens = it }
                        }
                        val choice = obj["choices"].asArrOrNull()?.firstOrNull().asObjOrNull() ?: continue
                        choice["finish_reason"]?.asStringOrEmpty()?.takeIf { it.isNotBlank() }?.let { finishReason = it }
                        val delta = choice["delta"].asObjOrNull() ?: continue
                        val rDelta = (delta["reasoning_content"] ?: delta["reasoning"])?.asStringOrEmpty().orEmpty()
                        if (rDelta.isNotEmpty()) {
                            reasoningBuf.append(rDelta)
                            listener.onReasoningDelta(rDelta)
                        }
                        val tDelta = delta["content"]?.asStringOrEmpty().orEmpty()
                        if (tDelta.isNotEmpty()) {
                            contentBuf.append(tDelta)
                            listener.onTextDelta(tDelta)
                        }
                        delta["tool_calls"].asArrOrNull()?.forEach { tcEl ->
                            val tcObj = tcEl.asObjOrNull() ?: return@forEach
                            val idx = tcObj["index"].asIntOrNull() ?: 0
                            val acc = toolAccum.getOrPut(idx) { ToolAccumulator() }
                            tcObj["id"]?.asStringOrEmpty()?.takeIf { it.isNotEmpty() }?.let { acc.id = it }
                            val fn = tcObj["function"].asObjOrNull()
                            fn?.get("name")?.asStringOrEmpty()?.takeIf { it.isNotEmpty() }?.let { acc.name += it }
                            fn?.get("arguments")?.asStringOrEmpty()?.let { acc.args.append(it) }
                        }
                    }
                }
            }

            val parsedCalls = toolAccum.values
                .filter { it.name.isNotBlank() }
                .map { acc ->
                    val rawArgs = acc.args.toString()
                    val normalized = normalizeToolArgumentsJson(rawArgs)
                    val invalid = rawArgs.isNotBlank() && !isValidJsonObject(normalized)
                    ParsedToolCall(
                        id = acc.id.ifBlank { "call_${UUID.randomUUID().toString().take(8)}" },
                        name = acc.name.trim(),
                        argumentsJson = if (invalid) "{}" else normalized,
                        hasTruncatedArgs = invalid
                    )
                }

            StreamCompletion(
                content = contentBuf.toString(),
                reasoning = reasoningBuf.toString(),
                toolCalls = parsedCalls,
                inputTokens = inputTokens,
                outputTokens = outputTokens,
                finishReason = finishReason
            )
        } finally {
            cancelHandle?.dispose()
            conn.disconnect()
        }
    }

    // ══════════════════════════════════════════════════════════
    // 2. Anthropic Messages API (/v1/messages)
    // ══════════════════════════════════════════════════════════

    private suspend fun streamAnthropic(
        profile: AiProviderProfile,
        apiKey: String,
        systemPrompt: String,
        messages: List<AiChatMessage>,
        tools: List<AiToolDefinition>,
        bridge: AiHostBridge,
        listener: StreamListener,
        visionEnabled: Boolean,
        reasoningEffort: AiReasoningEffort,
        sendReasoningEffort: Boolean
    ): StreamCompletion = withContext(Dispatchers.IO) {
        val base = profile.baseUrl.trim().trimEnd('/')
        val endpoint = when {
            base.endsWith("/messages") -> base
            base.endsWith("/v1") -> "$base/messages"
            else -> "$base/v1/messages"
        }

        val thinkingBudget = if (sendReasoningEffort) {
            when (reasoningEffort) {
                AiReasoningEffort.Low -> 2048
                AiReasoningEffort.Medium -> 8192
                AiReasoningEffort.High -> 16384
                else -> 0
            }
        } else 0
        val effectiveMaxTokens = if (thinkingBudget > 0) {
            maxOf(profile.maxOutputTokens.coerceAtLeast(256), thinkingBudget + 2048)
        } else {
            profile.maxOutputTokens.coerceAtLeast(256)
        }
        val assistantToolIndices = messages.mapIndexedNotNull { idx, m ->
            if (m.role == AiMessageRole.Assistant && m.toolCalls.isNotEmpty()) idx else null
        }
        val activeImageMsgIndices = recentImageMessageIndices(messages)

        val bodyJson = buildJsonObject {
            put("model", profile.model.trim())
            put("stream", true)
            put("max_tokens", effectiveMaxTokens)
            // Anthropic 开启 extended thinking 时禁止传入非 1.0 的 temperature
            if (thinkingBudget <= 0) {
                put("temperature", profile.temperature)
            }
            if (sendReasoningEffort) {
                when (reasoningEffort) {
                    AiReasoningEffort.Off -> put("thinking", buildJsonObject { put("type", "disabled") })
                    AiReasoningEffort.Low, AiReasoningEffort.Medium, AiReasoningEffort.High -> {
                        put("thinking", buildJsonObject {
                            put("type", "enabled")
                            put("budget_tokens", thinkingBudget)
                        })
                    }
                    AiReasoningEffort.Auto -> Unit
                }
            }
            put("system", systemPrompt)
            put("messages", buildJsonArray {
                messages.forEachIndexed { msgIdx, msg ->
                    when (msg.role) {
                        AiMessageRole.User -> add(
                            buildAnthropicUserMessage(
                                msg = msg,
                                visionEnabled = visionEnabled,
                                includeImagePixels = msgIdx in activeImageMsgIndices,
                                bridge = bridge
                            )
                        )
                        AiMessageRole.Assistant -> {
                            if (msg.content.isNotBlank() || msg.toolCalls.isNotEmpty()) {
                                val pos = assistantToolIndices.indexOf(msgIdx)
                                val stepsFromEnd = if (pos < 0) 0 else (assistantToolIndices.lastIndex - pos).coerceAtLeast(0)
                                add(buildJsonObject {
                                    put("role", "assistant")
                                    put("content", buildJsonArray {
                                        if (msg.content.isNotBlank()) {
                                            add(buildJsonObject {
                                                put("type", "text")
                                                put("text", msg.content)
                                            })
                                        }
                                        msg.toolCalls.forEach { tc ->
                                            add(buildJsonObject {
                                                put("type", "tool_use")
                                                put("id", tc.callId)
                                                put("name", tc.toolName)
                                                put("input", parseSchemaObject(tc.argumentsJson))
                                            })
                                        }
                                    })
                                })
                                val finished = msg.toolCalls.filter {
                                    it.status != AiToolCallStatus.PendingApproval && it.status != AiToolCallStatus.Running
                                }
                                if (finished.isNotEmpty()) {
                                    add(buildJsonObject {
                                        put("role", "user")
                                        put("content", buildJsonArray {
                                            finished.forEach { tc ->
                                                add(buildJsonObject {
                                                    put("type", "tool_result")
                                                    put("tool_use_id", tc.callId)
                                                    put("content", ContextCompactor.compactToolResultForHistory(tc, toolResultForLlm(tc), stepsFromEnd))
                                                    if (tc.isError || tc.status == AiToolCallStatus.Rejected) {
                                                        put("is_error", true)
                                                    }
                                                })
                                            }
                                        })
                                    })
                                }
                            }
                        }
                        AiMessageRole.SystemNotice -> Unit
                    }
                }
            })
            if (tools.isNotEmpty()) {
                put("tools", buildJsonArray {
                    tools.forEach { t ->
                        add(buildJsonObject {
                            put("name", t.name)
                            put("description", t.description)
                            put("input_schema", parseSchemaObject(t.inputSchemaJson))
                        })
                    }
                })
            }
        }

        val headers = mapOf(
            "Content-Type" to "application/json; charset=utf-8",
            "Accept" to "text/event-stream",
            "x-api-key" to apiKey,
            "anthropic-version" to "2023-06-01"
        )
        val conn = openPostConnection(endpoint, headers, bodyJson.toString(), bridge)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) runCatching { conn.disconnect() }
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("Anthropic API HTTP $code: ${readErrorBody(conn)}")
            }
            val contentBuf = StringBuilder()
            val reasoningBuf = StringBuilder()
            val toolAccum = LinkedHashMap<Int, ToolAccumulator>()
            var inputTokens = 0L
            var outputTokens = 0L
            var stopReason = ""

            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("data:")) continue
                    val data = trimmed.removePrefix("data:").trim()
                    if (data.isEmpty()) continue
                    val obj = runCatching { json.parseToJsonElement(data).asObjOrNull() }.getOrNull() ?: continue
                    when (obj["type"]?.asStringOrEmpty()) {
                        "message_start" -> {
                            obj["message"].asObjOrNull()?.get("usage").asObjOrNull()?.get("input_tokens")
                                .asLongOrNull()?.let { inputTokens = it }
                        }
                        "message_delta" -> {
                            obj["delta"].asObjOrNull()?.get("stop_reason")?.asStringOrEmpty()
                                ?.takeIf { it.isNotBlank() }?.let { stopReason = it }
                            obj["usage"].asObjOrNull()?.get("output_tokens")
                                .asLongOrNull()?.let { outputTokens = it }
                        }
                        "content_block_start" -> {
                            val idx = obj["index"].asIntOrNull() ?: 0
                            val block = obj["content_block"].asObjOrNull()
                            if (block?.get("type")?.asStringOrEmpty() == "tool_use") {
                                toolAccum[idx] = ToolAccumulator(
                                    id = block["id"]?.asStringOrEmpty().orEmpty(),
                                    name = block["name"]?.asStringOrEmpty().orEmpty()
                                )
                            }
                        }
                        "content_block_delta" -> {
                            val idx = obj["index"].asIntOrNull() ?: 0
                            val delta = obj["delta"].asObjOrNull() ?: continue
                            when (delta["type"]?.asStringOrEmpty()) {
                                "text_delta" -> {
                                    val t = delta["text"]?.asStringOrEmpty().orEmpty()
                                    if (t.isNotEmpty()) {
                                        contentBuf.append(t)
                                        listener.onTextDelta(t)
                                    }
                                }
                                "thinking_delta" -> {
                                    val t = delta["thinking"]?.asStringOrEmpty().orEmpty()
                                    if (t.isNotEmpty()) {
                                        reasoningBuf.append(t)
                                        listener.onReasoningDelta(t)
                                    }
                                }
                                "input_json_delta" -> {
                                    val part = delta["partial_json"]?.asStringOrEmpty().orEmpty()
                                    toolAccum[idx]?.args?.append(part)
                                }
                            }
                        }
                    }
                }
            }

            val parsedCalls = toolAccum.values
                .filter { it.name.isNotBlank() }
                .map { acc ->
                    val rawArgs = acc.args.toString()
                    val normalized = normalizeToolArgumentsJson(rawArgs)
                    val invalid = rawArgs.isNotBlank() && !isValidJsonObject(normalized)
                    ParsedToolCall(
                        id = acc.id.ifBlank { "toolu_${UUID.randomUUID().toString().take(8)}" },
                        name = acc.name.trim(),
                        argumentsJson = if (invalid) "{}" else normalized,
                        hasTruncatedArgs = invalid
                    )
                }

            StreamCompletion(
                content = contentBuf.toString(),
                reasoning = reasoningBuf.toString(),
                toolCalls = parsedCalls,
                inputTokens = inputTokens,
                outputTokens = outputTokens,
                finishReason = stopReason
            )
        } finally {
            cancelHandle?.dispose()
            conn.disconnect()
        }
    }

    // ══════════════════════════════════════════════════════════
    // 3. Google Gemini Native API (:streamGenerateContent?alt=sse)
    // ══════════════════════════════════════════════════════════

    private suspend fun streamGemini(
        profile: AiProviderProfile,
        apiKey: String,
        systemPrompt: String,
        messages: List<AiChatMessage>,
        tools: List<AiToolDefinition>,
        bridge: AiHostBridge,
        listener: StreamListener,
        visionEnabled: Boolean,
        reasoningEffort: AiReasoningEffort,
        sendReasoningEffort: Boolean,
        expandMaxTokensForReasoning: Boolean
    ): StreamCompletion = withContext(Dispatchers.IO) {
        val base = profile.baseUrl.trim().trimEnd('/')
        val root = if (base.endsWith("/v1beta")) base else "$base/v1beta"
        val model = profile.model.trim().removePrefix("models/")
        val encKey = URLEncoder.encode(apiKey, "UTF-8")
        val endpoint = "$root/models/$model:streamGenerateContent?alt=sse&key=$encKey"

        val assistantToolIndices = messages.mapIndexedNotNull { idx, m ->
            if (m.role == AiMessageRole.Assistant && m.toolCalls.isNotEmpty()) idx else null
        }
        val activeImageMsgIndices = recentImageMessageIndices(messages)
        val effectiveMax = effectiveMaxOutputTokens(profile, reasoningEffort, expandMaxTokensForReasoning)

        val bodyJson = buildJsonObject {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray {
                    add(buildJsonObject { put("text", systemPrompt) })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", profile.temperature)
                if (effectiveMax > 0) put("maxOutputTokens", effectiveMax)
                if (sendReasoningEffort && reasoningEffort != AiReasoningEffort.Auto) {
                    put("thinkingConfig", buildJsonObject {
                        when (reasoningEffort) {
                            AiReasoningEffort.Off -> put("thinkingBudget", 0)
                            AiReasoningEffort.Low -> {
                                put("includeThoughts", true)
                                put("thinkingBudget", 2048)
                            }
                            AiReasoningEffort.Medium -> {
                                put("includeThoughts", true)
                                put("thinkingBudget", 8192)
                            }
                            AiReasoningEffort.High -> {
                                put("includeThoughts", true)
                                put("thinkingBudget", 24576)
                            }
                            AiReasoningEffort.Auto -> Unit
                        }
                    })
                }
            })
            put("contents", buildJsonArray {
                messages.forEachIndexed { msgIdx, msg ->
                    when (msg.role) {
                        AiMessageRole.User -> add(
                            buildGeminiUserMessage(
                                msg = msg,
                                visionEnabled = visionEnabled,
                                includeImagePixels = msgIdx in activeImageMsgIndices,
                                bridge = bridge
                            )
                        )
                        AiMessageRole.Assistant -> {
                            if (msg.content.isNotBlank() || msg.toolCalls.isNotEmpty()) {
                                val pos = assistantToolIndices.indexOf(msgIdx)
                                val stepsFromEnd = if (pos < 0) 0 else (assistantToolIndices.lastIndex - pos).coerceAtLeast(0)
                                add(buildJsonObject {
                                    put("role", "model")
                                    put("parts", buildJsonArray {
                                        if (msg.content.isNotBlank()) {
                                            add(buildJsonObject { put("text", msg.content) })
                                        }
                                        msg.toolCalls.forEach { tc ->
                                            add(buildJsonObject {
                                                if (tc.thoughtSignature.isNotBlank()) {
                                                    put("thoughtSignature", tc.thoughtSignature)
                                                }
                                                put("functionCall", buildJsonObject {
                                                    put("name", tc.toolName)
                                                    put("args", parseSchemaObject(tc.argumentsJson))
                                                })
                                            })
                                        }
                                    })
                                })
                                val finished = msg.toolCalls.filter {
                                    it.status != AiToolCallStatus.PendingApproval && it.status != AiToolCallStatus.Running
                                }
                                if (finished.isNotEmpty()) {
                                    add(buildJsonObject {
                                        put("role", "user")
                                        put("parts", buildJsonArray {
                                            finished.forEach { tc ->
                                                add(buildJsonObject {
                                                    put("functionResponse", buildJsonObject {
                                                        put("name", tc.toolName)
                                                        put("response", buildJsonObject {
                                                            put("result", ContextCompactor.compactToolResultForHistory(tc, toolResultForLlm(tc), stepsFromEnd))
                                                        })
                                                    })
                                                })
                                            }
                                        })
                                    })
                                }
                            }
                        }
                        AiMessageRole.SystemNotice -> Unit
                    }
                }
            })
            if (tools.isNotEmpty()) {
                put("tools", buildJsonArray {
                    add(buildJsonObject {
                        put("functionDeclarations", buildJsonArray {
                            tools.forEach { t ->
                                add(buildJsonObject {
                                    put("name", t.name)
                                    put("description", t.description)
                                    put("parameters", sanitizeGeminiSchema(parseSchemaObject(t.inputSchemaJson)))
                                })
                            }
                        })
                    })
                })
            }
        }

        val headers = mapOf(
            "Content-Type" to "application/json; charset=utf-8",
            "Accept" to "text/event-stream"
        )
        val conn = openPostConnection(endpoint, headers, bodyJson.toString(), bridge)
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) runCatching { conn.disconnect() }
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("Gemini API HTTP $code: ${readErrorBody(conn)}")
            }
            val contentBuf = StringBuilder()
            val reasoningBuf = StringBuilder()
            val parsedCalls = mutableListOf<ParsedToolCall>()
            var inputTokens = 0L
            var outputTokens = 0L
            var finishReason = ""

            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = reader.readLine() ?: break
                    val trimmed = line.trim()
                    if (!trimmed.startsWith("data:")) continue
                    val data = trimmed.removePrefix("data:").trim()
                    if (data.isEmpty()) continue
                    val obj = runCatching { json.parseToJsonElement(data).asObjOrNull() }.getOrNull() ?: continue
                    obj["usageMetadata"].asObjOrNull()?.let { u ->
                        u["promptTokenCount"].asLongOrNull()?.let { inputTokens = it }
                        u["candidatesTokenCount"].asLongOrNull()?.let { outputTokens = it }
                    }
                    val firstCandidate = obj["candidates"].asArrOrNull()?.firstOrNull().asObjOrNull()
                    firstCandidate?.get("finishReason")?.asStringOrEmpty()?.takeIf { it.isNotBlank() }?.let { finishReason = it }
                    val parts = firstCandidate?.get("content").asObjOrNull()?.get("parts").asArrOrNull() ?: continue
                    for (pEl in parts) {
                        val p = pEl.asObjOrNull() ?: continue
                        val isThought = (p["thought"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() == true
                        val text = p["text"]?.asStringOrEmpty().orEmpty()
                        if (text.isNotEmpty()) {
                            if (isThought) {
                                reasoningBuf.append(text)
                                listener.onReasoningDelta(text)
                            } else {
                                contentBuf.append(text)
                                listener.onTextDelta(text)
                            }
                        }
                        p["functionCall"].asObjOrNull()?.let { fc ->
                            val name = fc["name"]?.asStringOrEmpty().orEmpty()
                            if (name.isNotBlank()) {
                                val args = normalizeToolArgumentsJson(fc["args"]?.toString().orEmpty())
                                val sig = p["thoughtSignature"]?.asStringOrEmpty().orEmpty()
                                parsedCalls += ParsedToolCall(
                                    id = "gcall_${UUID.randomUUID().toString().take(8)}",
                                    name = name,
                                    argumentsJson = args,
                                    thoughtSignature = sig
                                )
                            }
                        }
                    }
                }
            }

            StreamCompletion(
                content = contentBuf.toString(),
                reasoning = reasoningBuf.toString(),
                toolCalls = parsedCalls,
                inputTokens = inputTokens,
                outputTokens = outputTokens,
                finishReason = finishReason
            )
        } finally {
            cancelHandle?.dispose()
            conn.disconnect()
        }
    }

    // ── 三协议多模态用户消息与附件构造（严控视觉开关） ─────────────

    internal fun composeUserTextWithAttachments(
        msg: AiChatMessage,
        visionEnabled: Boolean,
        includeImagePixels: Boolean = true
    ): Pair<String, List<AiAttachment>> {
        if (msg.attachments.isEmpty()) return msg.content to emptyList()
        val imagesToSend = mutableListOf<AiAttachment>()
        val sb = StringBuilder(msg.content)
        for (att in msg.attachments) {
            val pathNote = att.localPath.takeIf { it.isNotBlank() }?.let { ", localPath=$it" }.orEmpty()
            if (att.isImage) {
                if (visionEnabled && includeImagePixels) {
                    imagesToSend += att
                    sb.append("\n\n[用户附加图片「${att.displayName}」（mime=${att.mimeType}, ${(att.sizeBytes / 1024).coerceAtLeast(1)} KB$pathNote）；图像已随本消息发送，如需用脚本/命令处理原图可直接使用上述 localPath，无需全盘搜索。]")
                } else if (visionEnabled) {
                    sb.append("\n\n[此前上传的图片「${att.displayName}」（mime=${att.mimeType}, ${(att.sizeBytes / 1024).coerceAtLeast(1)} KB$pathNote）；像素已在前文查看，为节省 Token 本轮未重复发送图像数据，原文件仍位于 localPath。]")
                } else {
                    sb.append("\n\n[用户附加了图片「${att.displayName}」（${(att.sizeBytes / 1024).coerceAtLeast(1)} KB$pathNote），但当前「视觉能力开关」处于关闭状态，图像像素未发送。请勿编造画面内容；如需处理原文件可直接读取 localPath，或提示用户开启视觉开关。]")
                }
            } else if (att.textPreview.isNotBlank()) {
                sb.append("\n\n<attachment name=\"${att.displayName}\" mime=\"${att.mimeType}\" bytes=\"${att.sizeBytes}\"")
                if (att.localPath.isNotBlank()) sb.append(" localPath=\"${att.localPath}\"")
                if (att.truncated) sb.append(" truncated=\"true\"")
                sb.append(">\n")
                sb.append(att.textPreview)
                sb.append("\n</attachment>")
            } else {
                sb.append("\n\n[用户附加了二进制文件「${att.displayName}」（mime=${att.mimeType}, ${att.sizeBytes} bytes$pathNote）]")
            }
        }
        return sb.toString() to imagesToSend
    }

    private fun buildOpenAiUserMessage(
        msg: AiChatMessage,
        visionEnabled: Boolean,
        includeImagePixels: Boolean,
        bridge: AiHostBridge
    ): JsonObject {
        val (fullText, images) = composeUserTextWithAttachments(msg, visionEnabled, includeImagePixels)
        val encodedImages = if (visionEnabled && includeImagePixels && images.isNotEmpty()) {
            images.mapNotNull { att -> bridge.readAttachmentImageBase64(att.localPath) }
        } else {
            emptyList()
        }
        if (encodedImages.isEmpty()) {
            return buildJsonObject {
                put("role", "user")
                put("content", fullText)
            }
        }
        return buildJsonObject {
            put("role", "user")
            put("content", buildJsonArray {
                add(buildJsonObject {
                    put("type", "text")
                    put("text", fullText)
                })
                encodedImages.forEach { (mime, b64) ->
                    add(buildJsonObject {
                        put("type", "image_url")
                        put("image_url", buildJsonObject {
                            put("url", "data:$mime;base64,$b64")
                        })
                    })
                }
            })
        }
    }

    private fun buildAnthropicUserMessage(
        msg: AiChatMessage,
        visionEnabled: Boolean,
        includeImagePixels: Boolean,
        bridge: AiHostBridge
    ): JsonObject {
        val (fullText, images) = composeUserTextWithAttachments(msg, visionEnabled, includeImagePixels)
        val encodedImages = if (visionEnabled && includeImagePixels && images.isNotEmpty()) {
            images.mapNotNull { att -> bridge.readAttachmentImageBase64(att.localPath) }
        } else {
            emptyList()
        }
        if (encodedImages.isEmpty()) {
            return buildJsonObject {
                put("role", "user")
                put("content", fullText)
            }
        }
        return buildJsonObject {
            put("role", "user")
            put("content", buildJsonArray {
                encodedImages.forEach { (mime, b64) ->
                    add(buildJsonObject {
                        put("type", "image")
                        put("source", buildJsonObject {
                            put("type", "base64")
                            put("media_type", mime)
                            put("data", b64)
                        })
                    })
                }
                add(buildJsonObject {
                    put("type", "text")
                    put("text", fullText)
                })
            })
        }
    }

    private fun buildGeminiUserMessage(
        msg: AiChatMessage,
        visionEnabled: Boolean,
        includeImagePixels: Boolean,
        bridge: AiHostBridge
    ): JsonObject {
        val (fullText, images) = composeUserTextWithAttachments(msg, visionEnabled, includeImagePixels)
        val encodedImages = if (visionEnabled && includeImagePixels && images.isNotEmpty()) {
            images.mapNotNull { att -> bridge.readAttachmentImageBase64(att.localPath) }
        } else {
            emptyList()
        }
        return buildJsonObject {
            put("role", "user")
            put("parts", buildJsonArray {
                add(buildJsonObject { put("text", fullText) })
                encodedImages.forEach { (mime, b64) ->
                    add(buildJsonObject {
                        put("inlineData", buildJsonObject {
                            put("mimeType", mime)
                            put("data", b64)
                        })
                    })
                }
            })
        }
    }

    // ── 辅助工具 ──────────────────────────────────────────────

    private class ToolAccumulator(
        var id: String = "",
        var name: String = "",
        val args: StringBuilder = StringBuilder()
    )

    private fun openPostConnection(
        url: String,
        headers: Map<String, String>,
        body: String,
        bridge: AiHostBridge
    ): HttpURLConnection {
        val conn = bridge.openHttpConnection(url)
        conn.requestMethod = "POST"
        conn.connectTimeout = 20_000
        conn.readTimeout = 120_000
        conn.doOutput = true
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        return conn
    }

    private fun httpGetJson(
        url: String,
        headers: Map<String, String>,
        bridge: AiHostBridge
    ): JsonObject {
        val conn = bridge.openHttpConnection(url)
        conn.requestMethod = "GET"
        conn.connectTimeout = 15_000
        conn.readTimeout = 20_000
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code: ${readErrorBody(conn)}")
            }
            val raw = readStreamAll(conn.inputStream)
            return json.parseToJsonElement(raw).jsonObject
        } finally {
            conn.disconnect()
        }
    }

    private fun readErrorBody(conn: HttpURLConnection): String {
        val stream = conn.errorStream ?: return sanitizeErrorText(conn.responseMessage ?: "unknown error")
        return runCatching { sanitizeErrorText(readStreamAll(stream).take(500)) }
            .getOrDefault(sanitizeErrorText(conn.responseMessage ?: "error"))
    }

    private fun sanitizeErrorText(raw: String): String =
        raw.replace(Regex("""([?&]key=)[^&\s]+""", RegexOption.IGNORE_CASE), "$1[REDACTED]")

    private fun readStreamAll(input: java.io.InputStream): String = input.use { s ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = s.read(buf)
            if (n <= 0) break
            out.write(buf, 0, n)
        }
        out.toString("UTF-8")
    }

    /**
     * 对模型偶发输出的轻度畸形工具参数 JSON 做容错清洗（去 Markdown 围栏、去对象/数组尾随逗号）。
     */
    internal fun normalizeToolArgumentsJson(raw: String): String {
        var text = raw.trim()
        if (text.isEmpty()) return "{}"
        if (text.startsWith("```")) {
            text = text.removePrefix("```json").removePrefix("```JSON").removePrefix("```")
            if (text.endsWith("```")) text = text.removeSuffix("```")
            text = text.trim()
        }
        val cleaned = text.replace(Regex(",\\s*([}\\]])"), "$1")
        val parsed = runCatching { json.parseToJsonElement(cleaned) as? JsonObject }.getOrNull()
        return parsed?.toString() ?: if (text.startsWith("{")) cleaned else "{}"
    }

    private fun parseSchemaObject(raw: String): JsonObject = runCatching {
        if (raw.isBlank()) buildJsonObject { put("type", "object"); put("properties", buildJsonObject {}) }
        else (json.parseToJsonElement(normalizeToolArgumentsJson(raw)) as? JsonObject)
            ?: buildJsonObject { put("type", "object"); put("properties", buildJsonObject {}) }
    }.getOrElse {
        buildJsonObject { put("type", "object"); put("properties", buildJsonObject {}) }
    }

    /** Gemini 不接受某些 JSON Schema 扩展字段（如 additionalProperties），递归剥离。 */
    private fun sanitizeGeminiSchema(obj: JsonObject): JsonObject = buildJsonObject {
        obj.forEach { (k, v) ->
            if (k == "additionalProperties" || k == "\$schema") return@forEach
            when (v) {
                is JsonObject -> put(k, sanitizeGeminiSchema(v))
                is JsonArray -> put(k, buildJsonArray {
                    v.forEach { el -> add(if (el is JsonObject) sanitizeGeminiSchema(el) else el) }
                })
                else -> put(k, v)
            }
        }
    }

    private fun JsonElement?.asObjOrNull(): JsonObject? = this as? JsonObject
    private fun JsonElement?.asArrOrNull(): JsonArray? = this as? JsonArray
    private fun JsonElement?.asLongOrNull(): Long? = (this as? JsonPrimitive)?.longOrNull
    private fun JsonElement?.asIntOrNull(): Int? = (this as? JsonPrimitive)?.intOrNull

    private fun JsonElement.asStringOrEmpty(): String? =
        (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    internal fun isValidJsonObject(raw: String): Boolean =
        runCatching { json.parseToJsonElement(raw) is JsonObject }.getOrDefault(false)

    private fun toolResultForLlm(tc: com.mineserve.ai.api.AiToolCallRecord): String = when (tc.status) {
        AiToolCallStatus.Rejected -> "用户拒绝执行此高危操作（${tc.toolName}）。请尊重用户决定，说明原因或提供替代方案。"
        AiToolCallStatus.Cancelled -> tc.resultText.ifBlank { "任务已被用户手动中止（切勿原样重试同一慢速命令，请改用更快方案或先向用户说明调整）。" }
        else -> tc.resultText.ifBlank { if (tc.isError) "工具执行失败（无详细输出）" else "执行完成" }
    }
}
