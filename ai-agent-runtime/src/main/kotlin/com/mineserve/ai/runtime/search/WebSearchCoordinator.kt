package com.mineserve.ai.runtime.search

import com.mineserve.ai.api.AiAgentSettings
import com.mineserve.ai.api.AiHostBridge
import com.mineserve.ai.api.AiProviderProfile
import com.mineserve.ai.api.AiSearchBackendProbeResult
import com.mineserve.ai.api.AiToolResult
import com.mineserve.ai.api.AiWebSearchProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import java.util.Locale

/**
 * 面向 AI Agent 的新一代联网检索引擎与研究协调器（完全重构，借鉴 Perplexica / SearXNG / Scira / GPT Researcher）。
 *
 * 核心流程：
 * 1. **Query Planning**：解析多子查询、聚焦模式（general / docs / code / wiki / news）与检索深度（fast / balanced / deep）；
 * 2. **Meta-Search Fan-Out + 收集窗口**：并发调度健康引擎，采用「首包后短窗聚合（Collect-then-Fuse）」收集多源命中，
 *    不再被单个慢源卡死，同时保留跨引擎印证信号；主通道不可达时自动回退国际源；
 * 3. **RRF + 相关性重排**：URL 规范化去重 + Reciprocal Rank Fusion + 词法相关性与权威域名加权，淘汰 0 匹配风控诱饵；
 * 4. **Deep Research 自动深读（可选）**：当 `depth=deep` 时并发抓取 Top 3 结果正文并用 BM25+MMR 提取带引文高亮片段；
 * 5. **Readability + Jina Reader 混合正文抽取**：`web_fetch` 内置文本/链接密度清洗与 Markdown 转换，遇 SPA 空壳可自动回退。
 */
internal object WebSearchCoordinator {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private const val COLLECTION_WINDOW_AFTER_FIRST_MS = 2_200L
    private const val PRIMARY_OVERALL_TIMEOUT_MS = 8_000L
    private const val SECONDARY_OVERALL_TIMEOUT_MS = 6_000L
    private const val DEEP_FETCH_TIMEOUT_MS = 7_000L
    private const val FETCH_CACHE_TTL_MS = 5 * 60 * 1000L
    private const val FETCH_CACHE_MAX_ENTRIES = 10

    private data class CachedDocEntry(
        val doc: ExtractedDocument,
        val cachedAtMs: Long
    )

    private val cacheLock = Any()
    private val docCache = object : LinkedHashMap<String, CachedDocEntry>(FETCH_CACHE_MAX_ENTRIES + 2, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedDocEntry>?): Boolean =
            size > FETCH_CACHE_MAX_ENTRIES
    }

    internal fun resetForTest() {
        SearchHealthRegistry.resetForTest()
        synchronized(cacheLock) { docCache.clear() }
    }

    suspend fun executeSearch(
        argumentsJson: String,
        settings: AiAgentSettings,
        apiKey: String,
        bridge: AiHostBridge,
        profile: AiProviderProfile? = null,
        llmApiKey: String = ""
    ): AiToolResult = withContext(Dispatchers.IO) {
        if (!settings.webSearchEnabled) {
            return@withContext AiToolResult(
                "AI 联网搜索开关当前已关闭，请提示用户在设置或聊天顶部开启「联网搜索」。",
                isError = true
            )
        }
        val spec = SearchQueryPlanner.plan(argumentsJson, settings.webSearchDepth)
        if (spec.primaryQuery.isBlank() || spec.queries.isEmpty()) {
            return@withContext AiToolResult("缺少有效的 query / queries 搜索关键词参数。", isError = true)
        }

        val rootCall = CancellableHttpCall()
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { rootCall.cancel() }
        try {
            val dispatchSummary = dispatchByProvider(
                spec = spec,
                settings = settings,
                apiKey = apiKey,
                bridge = bridge,
                profile = profile,
                llmApiKey = llmApiKey,
                call = rootCall
            )

            val allRawHits = dispatchSummary.results.flatMap { it.hits }
            var fused = SearchFusionRanker.fuseAndRank(spec, allRawHits)

            // 如果特定国内引擎（或 BuiltIn 国内池）被 0 匹配垃圾结果淹没导致 fused 为空，再触发一次国际源回退
            var usedGlobalFallback = dispatchSummary.usedGlobalFallback
            if (fused.isEmpty() && !usedGlobalFallback && isFreeOrBuiltIn(settings.webSearchProvider)) {
                val secondary = dispatchMetaPool(
                    providers = selectGlobalFallbackProviders(spec.focus),
                    queries = spec.queries,
                    spec = spec,
                    apiKey = apiKey,
                    baseUrl = settings.webSearchBaseUrl,
                    profile = profile,
                    llmApiKey = llmApiKey,
                    bridge = bridge,
                    call = rootCall,
                    overallTimeoutMs = SECONDARY_OVERALL_TIMEOUT_MS,
                    waitAfterFirstMs = 1_600L
                )
                val secondaryFused = SearchFusionRanker.fuseAndRank(spec, secondary.flatMap { it.hits })
                if (secondaryFused.isNotEmpty()) {
                    fused = secondaryFused
                    usedGlobalFallback = true
                    dispatchSummary.results += secondary
                }
            }

            if (fused.isEmpty()) {
                val diagNote = dispatchSummary.results
                    .filter { it.note.isNotBlank() }
                    .joinToString("; ") { "${it.providerName}: ${it.note}" }
                    .ifBlank { "无有效命中" }
                return@withContext AiToolResult(
                    "未检索到与「${spec.primaryQuery}」相关的有效公开结果（$diagNote）。建议精简关键词、更换英文专业术语，或调整 focus/搜索引擎后重试。"
                )
            }

            // 深度研究模式（depth=deep）：自动并发抓取前 3 篇高排位页面正文，BM25+MMR 提炼带引文摘要
            val finalHits = if (spec.depth == SearchDepth.DEEP) {
                enrichWithDeepExcerpts(
                    hits = fused,
                    query = spec.primaryQuery,
                    settings = settings,
                    apiKey = apiKey,
                    bridge = bridge,
                    call = rootCall
                )
            } else {
                fused
            }

            val formatted = formatSearchOutput(
                spec = spec,
                hits = finalHits,
                dispatchResults = dispatchSummary.results,
                fallbackNotice = dispatchSummary.fallbackNotice,
                usedGlobalFallback = usedGlobalFallback,
                enforceCite = settings.webSearchAutoCite
            )
            AiToolResult(formatted)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ProviderException) {
            AiToolResult("联网搜索失败：${e.message}", isError = true)
        } catch (t: Throwable) {
            AiToolResult("联网搜索失败：${t.message ?: t.javaClass.simpleName}", isError = true)
        } finally {
            cancelHandle?.dispose()
            rootCall.cancel()
        }
    }

    suspend fun executeFetch(
        argumentsJson: String,
        settings: AiAgentSettings,
        bridge: AiHostBridge,
        webSearchApiKey: String = ""
    ): AiToolResult = withContext(Dispatchers.IO) {
        if (!settings.webSearchEnabled) {
            return@withContext AiToolResult("AI 联网搜索开关当前已关闭，无法执行网页抓取。", isError = true)
        }
        val args = parseArgs(argumentsJson)
        val rawUrl = str(args, "url")
        if (rawUrl.isBlank()) {
            return@withContext AiToolResult("缺少 url 参数。", isError = true)
        }
        val maxChars = ((args["max_chars"] as? JsonPrimitive)?.intOrNull ?: 8_000).coerceIn(500, 20_000)
        val offset = ((args["offset"] as? JsonPrimitive)?.intOrNull ?: 0).coerceAtLeast(0)
        val searchKeyword = str(args, "search")
        val focusQuery = str(args, "focus_query")
        val rawMode = (args["raw"] as? JsonPrimitive)?.booleanOrNull ?: false
        val allowReaderFallback = (args["use_reader_fallback"] as? JsonPrimitive)?.booleanOrNull
            ?: settings.webSearchReaderFallback

        val rootCall = CancellableHttpCall()
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { rootCall.cancel() }
        try {
            val jinaKey = if (settings.webSearchProvider == AiWebSearchProvider.Jina) webSearchApiKey else ""
            val doc = fetchDocumentInternal(
                rawUrl = rawUrl,
                bridge = bridge,
                call = rootCall,
                rawMode = rawMode,
                allowReaderFallback = allowReaderFallback,
                jinaApiKey = jinaKey
            )
            val chunked = DocumentChunker.sliceForToolOutput(
                doc = doc,
                maxChars = maxChars,
                offset = offset,
                searchKeyword = searchKeyword,
                focusQuery = focusQuery
            )
            AiToolResult(wrapUntrustedContent("web_fetch", doc.finalUrl.ifBlank { rawUrl }, chunked))
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            AiToolResult(e.message ?: "安全拦截：禁止访问非公开网络地址", isError = true)
        } catch (e: ProviderException) {
            AiToolResult("抓取网页失败：${e.message}", isError = true)
        } catch (t: Throwable) {
            AiToolResult("抓取网页失败：${t.message ?: t.javaClass.simpleName}", isError = true)
        } finally {
            cancelHandle?.dispose()
            rootCall.cancel()
        }
    }

    suspend fun probeBackends(
        settings: AiAgentSettings,
        webSearchApiKey: String,
        profile: AiProviderProfile?,
        llmApiKey: String,
        bridge: AiHostBridge,
        query: String = "PaperMC 1.21"
    ): List<AiSearchBackendProbeResult> = withContext(Dispatchers.IO) {
        val probeSpec = SearchRequestSpec(
            primaryQuery = query,
            queries = listOf(query),
            focus = SearchFocus.GENERAL,
            depth = SearchDepth.FAST,
            maxResults = 3,
            includeDomains = emptyList(),
            excludeDomains = emptyList()
        )
        val rootCall = CancellableHttpCall()
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { rootCall.cancel() }
        try {
            val targets = buildList<Pair<SearchProvider, Boolean>> {
                add(SearchProviders.uapiPro to true)
                add(SearchProviders.bingCn to true)
                add(SearchProviders.shenma to true)
                add(SearchProviders.so360 to true)
                add(SearchProviders.duckDuckGo to false)
                add(SearchProviders.wikipedia to false)
                add(SearchProviders.jinaSearch to false)
                if (profile != null && SearchProviders.isDeepSeekOfficial(profile.baseUrl) && llmApiKey.isNotBlank()) {
                    add(SearchProviders.deepSeekNative to true)
                }
                when (settings.webSearchProvider) {
                    AiWebSearchProvider.Tavily -> add(SearchProviders.tavily to false)
                    AiWebSearchProvider.Brave -> add(SearchProviders.brave to false)
                    AiWebSearchProvider.Bocha -> add(SearchProviders.bocha to true)
                    AiWebSearchProvider.Exa -> add(SearchProviders.exa to false)
                    AiWebSearchProvider.Searxng -> add(SearchProviders.searxng to false)
                    else -> Unit
                }
            }

            coroutineScope {
                targets.map { (provider, _) ->
                    async {
                        val started = System.currentTimeMillis()
                        val ctx = ProviderSearchContext(
                            query = query,
                            spec = probeSpec,
                            apiKey = webSearchApiKey,
                            baseUrl = settings.webSearchBaseUrl,
                            profile = profile,
                            llmApiKey = llmApiKey
                        )
                        val res = runSingleProvider(provider, ctx, bridge, rootCall, updateHealth = true)
                        val health = SearchHealthRegistry.snapshot(provider.id)
                        val ok = res.hits.isNotEmpty()
                        val statusNote = when {
                            ok -> "直连可用 · 返回 ${res.hits.size} 条"
                            res.failureKind == ProviderFailureKind.AUTH_ERROR -> res.note.ifBlank { "未配置或密钥无效" }
                            res.failureKind == ProviderFailureKind.CAPTCHA -> "触发验证码，已熔断冷却 ${health.cooldownRemainingSec}s"
                            else -> res.note.ifBlank { "暂不可用" }
                        }
                        val healthState = when {
                            ok -> "healthy"
                            res.failureKind == ProviderFailureKind.AUTH_ERROR -> "needs_key"
                            !health.healthy -> "cooldown"
                            else -> "error"
                        }
                        AiSearchBackendProbeResult(
                            id = provider.id,
                            displayName = provider.displayName,
                            domesticDirect = provider.domesticDirect,
                            ok = ok,
                            latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(res.latencyMs),
                            resultCount = res.hits.size,
                            statusNote = statusNote,
                            healthState = healthState
                        )
                    }
                }.awaitAll()
            }
        } finally {
            cancelHandle?.dispose()
            rootCall.cancel()
        }
    }

    // ── 内部路由与并发收集 ──────────────────────────────────────────

    private data class DispatchSummary(
        val results: MutableList<ProviderDispatchResult>,
        val usedGlobalFallback: Boolean = false,
        val fallbackNotice: String = ""
    )

    private suspend fun dispatchByProvider(
        spec: SearchRequestSpec,
        settings: AiAgentSettings,
        apiKey: String,
        bridge: AiHostBridge,
        profile: AiProviderProfile?,
        llmApiKey: String,
        call: CancellableHttpCall
    ): DispatchSummary {
        return when (settings.webSearchProvider) {
            AiWebSearchProvider.Tavily -> singleDispatch(SearchProviders.tavily, spec, apiKey, settings.webSearchBaseUrl, profile, llmApiKey, bridge, call)
            AiWebSearchProvider.Brave -> singleDispatch(SearchProviders.brave, spec, apiKey, settings.webSearchBaseUrl, profile, llmApiKey, bridge, call)
            AiWebSearchProvider.Bocha -> singleDispatch(SearchProviders.bocha, spec, apiKey, settings.webSearchBaseUrl, profile, llmApiKey, bridge, call)
            AiWebSearchProvider.Exa -> singleDispatch(SearchProviders.exa, spec, apiKey, settings.webSearchBaseUrl, profile, llmApiKey, bridge, call)
            AiWebSearchProvider.Jina -> singleDispatch(SearchProviders.jinaSearch, spec, apiKey, settings.webSearchBaseUrl, profile, llmApiKey, bridge, call)
            AiWebSearchProvider.Searxng -> singleDispatch(SearchProviders.searxng, spec, apiKey, settings.webSearchBaseUrl, profile, llmApiKey, bridge, call)
            AiWebSearchProvider.UapiPro,
            AiWebSearchProvider.Shenma,
            AiWebSearchProvider.So360,
            AiWebSearchProvider.BingCn -> dispatchPreferredWithMetaFallback(
                preferred = mapFreeProvider(settings.webSearchProvider),
                spec = spec,
                apiKey = apiKey,
                baseUrl = settings.webSearchBaseUrl,
                profile = profile,
                llmApiKey = llmApiKey,
                bridge = bridge,
                call = call
            )
            AiWebSearchProvider.BuiltIn -> dispatchBuiltInMeta(
                spec = spec,
                apiKey = apiKey,
                baseUrl = settings.webSearchBaseUrl,
                profile = profile,
                llmApiKey = llmApiKey,
                bridge = bridge,
                call = call
            )
        }
    }

    private suspend fun singleDispatch(
        provider: SearchProvider,
        spec: SearchRequestSpec,
        apiKey: String,
        baseUrl: String,
        profile: AiProviderProfile?,
        llmApiKey: String,
        bridge: AiHostBridge,
        call: CancellableHttpCall
    ): DispatchSummary {
        val results = coroutineScope {
            spec.queries.map { q ->
                async {
                    runSingleProvider(
                        provider = provider,
                        ctx = ProviderSearchContext(q, spec, apiKey, baseUrl, profile, llmApiKey),
                        bridge = bridge,
                        call = call,
                        updateHealth = true
                    )
                }
            }.awaitAll()
        }.toMutableList()

        val firstErr = results.firstOrNull { it.hits.isEmpty() && it.failureKind == ProviderFailureKind.AUTH_ERROR }
        if (firstErr != null && results.all { it.hits.isEmpty() }) {
            throw ProviderException(firstErr.failureKind, firstErr.note)
        }
        return DispatchSummary(results = results)
    }

    private suspend fun dispatchPreferredWithMetaFallback(
        preferred: SearchProvider,
        spec: SearchRequestSpec,
        apiKey: String,
        baseUrl: String,
        profile: AiProviderProfile?,
        llmApiKey: String,
        bridge: AiHostBridge,
        call: CancellableHttpCall
    ): DispatchSummary {
        if (SearchHealthRegistry.isAvailable(preferred.id)) {
            val prefResults = coroutineScope {
                spec.queries.map { q ->
                    async {
                        runSingleProvider(
                            provider = preferred,
                            ctx = ProviderSearchContext(q, spec, apiKey, baseUrl, profile, llmApiKey),
                            bridge = bridge,
                            call = call,
                            updateHealth = true
                        )
                    }
                }.awaitAll()
            }
            val prefFused = SearchFusionRanker.fuseAndRank(spec, prefResults.flatMap { it.hits })
            if (prefFused.isNotEmpty()) {
                return DispatchSummary(results = prefResults.toMutableList())
            }
            val failNote = prefResults.firstOrNull { it.note.isNotBlank() }?.note ?: "无有效命中"
            val meta = dispatchBuiltInMeta(spec, apiKey, baseUrl, profile, llmApiKey, bridge, call, excludeId = preferred.id)
            return meta.copy(
                results = (prefResults + meta.results).toMutableList(),
                fallbackNotice = "${preferred.displayName} 暂不可用（$failNote），已自动切换多引擎 RRF 聚合"
            )
        } else {
            val health = SearchHealthRegistry.snapshot(preferred.id)
            val meta = dispatchBuiltInMeta(spec, apiKey, baseUrl, profile, llmApiKey, bridge, call, excludeId = preferred.id)
            return meta.copy(
                fallbackNotice = "${preferred.displayName} 熔断冷却中（剩余 ${health.cooldownRemainingSec}s），已自动切换多引擎 RRF 聚合"
            )
        }
    }

    private suspend fun dispatchBuiltInMeta(
        spec: SearchRequestSpec,
        apiKey: String,
        baseUrl: String,
        profile: AiProviderProfile?,
        llmApiKey: String,
        bridge: AiHostBridge,
        call: CancellableHttpCall,
        excludeId: String = ""
    ): DispatchSummary {
        val pool = buildList {
            if (profile != null && SearchProviders.isDeepSeekOfficial(profile.baseUrl) && llmApiKey.isNotBlank()) {
                add(SearchProviders.deepSeekNative)
            }
            add(SearchProviders.uapiPro)
            add(SearchProviders.bingCn)
            add(SearchProviders.shenma)
            add(SearchProviders.so360)
            if (spec.focus == SearchFocus.CODE) add(SearchProviders.githubApi)
            if (spec.focus == SearchFocus.WIKI) add(SearchProviders.wikipedia)
        }.filter { it.id != excludeId }
            .filter { SearchHealthRegistry.isAvailable(it.id) }
            .ifEmpty {
                // 全员在冷却窗时放开核心源尝试半开恢复
                listOf(SearchProviders.uapiPro, SearchProviders.bingCn, SearchProviders.shenma)
                    .filter { it.id != excludeId }
            }

        val primaryResults = dispatchMetaPool(
            providers = pool,
            queries = spec.queries,
            spec = spec,
            apiKey = apiKey,
            baseUrl = baseUrl,
            profile = profile,
            llmApiKey = llmApiKey,
            bridge = bridge,
            call = call,
            overallTimeoutMs = PRIMARY_OVERALL_TIMEOUT_MS,
            waitAfterFirstMs = COLLECTION_WINDOW_AFTER_FIRST_MS
        )

        val hasAnyHit = primaryResults.any { it.hits.isNotEmpty() }
        if (hasAnyHit) {
            return DispatchSummary(results = primaryResults.toMutableList(), usedGlobalFallback = false)
        }

        // 国内主池全军覆没时自动回退国际源
        val secondaryResults = dispatchMetaPool(
            providers = selectGlobalFallbackProviders(spec.focus),
            queries = spec.queries,
            spec = spec,
            apiKey = apiKey,
            baseUrl = baseUrl,
            profile = profile,
            llmApiKey = llmApiKey,
            bridge = bridge,
            call = call,
            overallTimeoutMs = SECONDARY_OVERALL_TIMEOUT_MS,
            waitAfterFirstMs = 1_600L
        )
        return DispatchSummary(
            results = (primaryResults + secondaryResults).toMutableList(),
            usedGlobalFallback = true,
            fallbackNotice = "国内直连源暂未命中，已自动回退国际聚合源"
        )
    }

    /**
     * 借鉴 SearXNG 与 Perplexica 的「短窗多引擎聚合（Collect-then-Fuse）」模型：
     * - 并发向多个健康引擎派发查询；
     * - 收到首个有效引擎结果后，再等待一小段聚合窗口（默认 2.2s）以纳入其他快速响应引擎进行 RRF 交叉印证；
     * - 窗口结束或全部返回后立即汇总，不被长尾慢源拖垮。
     */
    private suspend fun dispatchMetaPool(
        providers: List<SearchProvider>,
        queries: List<String>,
        spec: SearchRequestSpec,
        apiKey: String,
        baseUrl: String,
        profile: AiProviderProfile?,
        llmApiKey: String,
        bridge: AiHostBridge,
        call: CancellableHttpCall,
        overallTimeoutMs: Long,
        waitAfterFirstMs: Long
    ): List<ProviderDispatchResult> = coroutineScope {
        val tasks = providers.flatMap { provider ->
            queries.map { q -> provider to q }
        }
        if (tasks.isEmpty()) return@coroutineScope emptyList()

        val channel = Channel<ProviderDispatchResult>(tasks.size)
        val jobs = tasks.map { (provider, q) ->
            launch(Dispatchers.IO) {
                val res = runSingleProvider(
                    provider = provider,
                    ctx = ProviderSearchContext(q, spec, apiKey, baseUrl, profile, llmApiKey),
                    bridge = bridge,
                    call = call,
                    updateHealth = true
                )
                channel.trySend(res)
            }
        }

        val collected = mutableListOf<ProviderDispatchResult>()
        val started = System.currentTimeMillis()
        var firstSuccessAt: Long? = null

        while (collected.size < tasks.size) {
            val elapsed = System.currentTimeMillis() - started
            val remainingOverall = (overallTimeoutMs - elapsed).coerceAtLeast(0L)
            if (remainingOverall == 0L) break

            val remainingAfterFirst = firstSuccessAt?.let {
                (waitAfterFirstMs - (System.currentTimeMillis() - it)).coerceAtLeast(0L)
            }
            val waitSlice = if (remainingAfterFirst != null) {
                minOf(remainingOverall, remainingAfterFirst)
            } else {
                remainingOverall
            }
            if (waitSlice <= 0L) break

            val item = withTimeoutOrNull(waitSlice) { channel.receive() } ?: break
            collected += item
            if (item.hits.isNotEmpty() && firstSuccessAt == null) {
                firstSuccessAt = System.currentTimeMillis()
            }
        }
        jobs.forEach { it.cancel() }
        collected
    }

    private fun runSingleProvider(
        provider: SearchProvider,
        ctx: ProviderSearchContext,
        bridge: AiHostBridge,
        call: CancellableHttpCall,
        updateHealth: Boolean
    ): ProviderDispatchResult {
        val started = System.currentTimeMillis()
        return try {
            val hits = provider.search(ctx, bridge, call)
            val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            if (hits.isEmpty()) {
                if (updateHealth) {
                    SearchHealthRegistry.recordFailure(provider.id, ProviderFailureKind.EMPTY_RESULT, "无结果")
                }
                ProviderDispatchResult(
                    providerId = provider.id,
                    providerName = provider.displayName,
                    domesticDirect = provider.domesticDirect,
                    hits = emptyList(),
                    latencyMs = elapsed,
                    failureKind = ProviderFailureKind.EMPTY_RESULT,
                    note = "返回 0 条结果"
                )
            } else {
                if (updateHealth) {
                    SearchHealthRegistry.recordSuccess(provider.id, elapsed)
                }
                ProviderDispatchResult(
                    providerId = provider.id,
                    providerName = provider.displayName,
                    domesticDirect = provider.domesticDirect,
                    hits = hits,
                    latencyMs = elapsed,
                    failureKind = ProviderFailureKind.NONE,
                    note = "命中 ${hits.size} 条"
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ProviderException) {
            val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            if (updateHealth) {
                SearchHealthRegistry.recordFailure(provider.id, e.kind, e.message.orEmpty())
            }
            ProviderDispatchResult(
                providerId = provider.id,
                providerName = provider.displayName,
                domesticDirect = provider.domesticDirect,
                hits = emptyList(),
                latencyMs = elapsed,
                failureKind = e.kind,
                note = e.message.orEmpty()
            )
        } catch (t: Throwable) {
            val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(1L)
            val msg = t.message ?: t.javaClass.simpleName
            if (updateHealth) {
                SearchHealthRegistry.recordFailure(provider.id, ProviderFailureKind.NETWORK_ERROR, msg)
            }
            ProviderDispatchResult(
                providerId = provider.id,
                providerName = provider.displayName,
                domesticDirect = provider.domesticDirect,
                hits = emptyList(),
                latencyMs = elapsed,
                failureKind = ProviderFailureKind.NETWORK_ERROR,
                note = msg
            )
        }
    }

    // ── 深度研究并发正文抓取与 BM25+MMR 提炼 ──────────────────────

    private suspend fun enrichWithDeepExcerpts(
        hits: List<FusedSearchHit>,
        query: String,
        settings: AiAgentSettings,
        apiKey: String,
        bridge: AiHostBridge,
        call: CancellableHttpCall
    ): List<FusedSearchHit> = coroutineScope {
        val jinaKey = if (settings.webSearchProvider == AiWebSearchProvider.Jina) apiKey else ""
        val topIndices = hits.take(3).map { it.citationIndex }.toSet()
        val fetchedMap = withTimeoutOrNull(DEEP_FETCH_TIMEOUT_MS) {
            hits.take(3).map { hit ->
                async(Dispatchers.IO) {
                    val excerpts = runCatching {
                        val doc = fetchDocumentInternal(
                            rawUrl = hit.url,
                            bridge = bridge,
                            call = call,
                            rawMode = false,
                            allowReaderFallback = settings.webSearchReaderFallback,
                            jinaApiKey = jinaKey
                        )
                        val chunks = DocumentChunker.chunkMarkdown(doc.markdown, maxChunkChars = 750)
                        val ranked = DocumentChunker.rankChunksMmr(query, chunks, topK = 2)
                        ranked.map { c ->
                            val prefix = if (c.headingPath.isNotBlank()) "[${c.headingPath}] " else ""
                            (prefix + c.text).take(560)
                        }
                    }.getOrDefault(emptyList())
                    hit.citationIndex to excerpts
                }
            }.awaitAll().toMap()
        }.orEmpty()

        hits.map { hit ->
            if (hit.citationIndex in topIndices) {
                hit.copy(extractedExcerpts = fetchedMap[hit.citationIndex].orEmpty())
            } else {
                hit
            }
        }
    }

    // ── 网页正文抓取 + Readability + 缓存 + Jina Reader 回退 ──────

    internal fun fetchDocumentInternal(
        rawUrl: String,
        bridge: AiHostBridge,
        call: CancellableHttpCall? = null,
        rawMode: Boolean = false,
        allowReaderFallback: Boolean = true,
        jinaApiKey: String = ""
    ): ExtractedDocument {
        val safeUri = SsrfGuard.validatePublicUrl(rawUrl)
        val cacheKey = safeUri.toString() + if (rawMode) "#raw" else ""
        getCachedDoc(cacheKey)?.let { cached ->
            return cached.copy(fromCache = true)
        }

        val resp = SsrfGuard.getWithRedirects(
            rawUrl = safeUri.toString(),
            bridge = bridge,
            call = call,
            connectTimeoutMs = 5_000,
            readTimeoutMs = 8_500,
            maxBytes = 512 * 1024,
            enforcePublicAddress = true
        )

        val shouldTryReaderFallback = allowReaderFallback && !rawMode && (
            resp.statusCode == 403 || resp.statusCode == 429 ||
                (resp.statusCode in 200..299 && isHtmlContent(resp.contentType, resp.body))
            )

        if (resp.statusCode !in 200..299) {
            if (shouldTryReaderFallback) {
                val readerMd = runCatching {
                    SearchProviders.fetchViaJinaReader(resp.finalUrl, jinaApiKey, bridge, call)
                }.getOrNull()
                if (!readerMd.isNullOrBlank() && readerMd.length >= 80) {
                    val doc = ExtractedDocument(
                        requestedUrl = rawUrl,
                        finalUrl = resp.finalUrl,
                        title = extractFirstHeading(readerMd),
                        contentType = "text/markdown",
                        markdown = readerMd,
                        usedReaderFallback = true
                    )
                    putCachedDoc(cacheKey, resp.finalUrl, doc)
                    return doc
                }
            }
            throw ProviderException(ProviderFailureKind.NETWORK_ERROR, "HTTP ${resp.statusCode}")
        }

        val isJson = "json" in resp.contentType.lowercase(Locale.ROOT) ||
            resp.body.trimStart().let { it.startsWith("{") || it.startsWith("[") }
        val isHtml = !isJson && isHtmlContent(resp.contentType, resp.body)

        val doc = when {
            isJson && !rawMode -> ExtractedDocument(
                requestedUrl = rawUrl,
                finalUrl = resp.finalUrl,
                title = "",
                contentType = resp.contentType,
                markdown = compactNoisyApiJson(resp.body.trim())
            )
            rawMode || !isHtml -> ExtractedDocument(
                requestedUrl = rawUrl,
                finalUrl = resp.finalUrl,
                title = "",
                contentType = resp.contentType,
                markdown = resp.body.trim()
            )
            else -> {
                val extracted = ReadabilityExtractor.extract(resp.body, resp.finalUrl)
                if (extracted.isSpaShellSuspected && allowReaderFallback) {
                    val readerMd = runCatching {
                        SearchProviders.fetchViaJinaReader(resp.finalUrl, jinaApiKey, bridge, call)
                    }.getOrNull()
                    if (!readerMd.isNullOrBlank() && readerMd.length >= 60 && readerMd.length > extracted.markdown.length) {
                        ExtractedDocument(
                            requestedUrl = rawUrl,
                            finalUrl = resp.finalUrl,
                            title = extracted.title.ifBlank { extractFirstHeading(readerMd) },
                            publishedAt = extracted.publishedAt,
                            contentType = "text/markdown",
                            markdown = readerMd,
                            usedReaderFallback = true,
                            isSpaShellSuspected = true
                        )
                    } else {
                        ExtractedDocument(
                            requestedUrl = rawUrl,
                            finalUrl = resp.finalUrl,
                            title = extracted.title,
                            publishedAt = extracted.publishedAt,
                            contentType = resp.contentType,
                            markdown = extracted.markdown,
                            isSpaShellSuspected = extracted.isSpaShellSuspected
                        )
                    }
                } else {
                    ExtractedDocument(
                        requestedUrl = rawUrl,
                        finalUrl = resp.finalUrl,
                        title = extracted.title,
                        publishedAt = extracted.publishedAt,
                        contentType = resp.contentType,
                        markdown = extracted.markdown,
                        isSpaShellSuspected = extracted.isSpaShellSuspected
                    )
                }
            }
        }

        putCachedDoc(cacheKey, resp.finalUrl, doc)
        return doc
    }

    private val NOISY_API_JSON_KEYS = setOf(
        "avatar_url", "gravatar_id", "node_id", "user_view_type", "site_admin",
        "followers_url", "following_url", "gists_url", "starred_url",
        "subscriptions_url", "organizations_url", "repos_url", "events_url",
        "received_events_url", "uploader", "upload_url", "assets_url",
        "tarball_url", "zipball_url", "avatarUrl"
    )

    /**
     * 针对 GitHub / Hangar 等 REST API 返回的冗长 JSON（当 `raw=false` 时）自动裁剪纯噪音字段
     * （如每个 asset 重复附带的 uploader 20 行 URL 模板），通常可节省 75%–90% 上下文 Token，同时保留全部版本与下载直链。
     */
    internal fun compactNoisyApiJson(rawJson: String): String {
        if (rawJson.length < 400) return rawJson
        val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() ?: return rawJson
        var prunedAny = false
        fun prune(el: JsonElement, depth: Int): JsonElement {
            if (depth > 16) return el
            return when (el) {
                is JsonObject -> {
                    val map = LinkedHashMap<String, JsonElement>(el.size)
                    for ((k, v) in el) {
                        if (k in NOISY_API_JSON_KEYS) {
                            prunedAny = true
                            continue
                        }
                        // 对 GitHub author 对象保留 login 即可，避免整块 18 个 URL 模板重复刷屏
                        if (k == "author" && v is JsonObject && "followers_url" in v) {
                            prunedAny = true
                            val login = v["login"]
                            if (login != null) map[k] = login
                            continue
                        }
                        map[k] = prune(v, depth + 1)
                    }
                    JsonObject(map)
                }
                is JsonArray -> JsonArray(el.map { prune(it, depth + 1) })
                else -> el
            }
        }
        val compacted = prune(root, 0)
        return if (prunedAny) compacted.toString() else rawJson
    }

    private fun getCachedDoc(key: String, nowMs: Long = System.currentTimeMillis()): ExtractedDocument? {
        synchronized(cacheLock) {
            val entry = docCache[key] ?: return null
            if (nowMs - entry.cachedAtMs > FETCH_CACHE_TTL_MS) {
                docCache.remove(key)
                return null
            }
            return entry.doc
        }
    }

    private fun putCachedDoc(reqKey: String, finalUrl: String, doc: ExtractedDocument, nowMs: Long = System.currentTimeMillis()) {
        if (doc.markdown.isBlank()) return
        val entry = CachedDocEntry(doc, nowMs)
        synchronized(cacheLock) {
            docCache[reqKey] = entry
            if (finalUrl != reqKey && !reqKey.endsWith("#raw")) {
                docCache[finalUrl] = entry
            }
        }
    }

    private fun formatSearchOutput(
        spec: SearchRequestSpec,
        hits: List<FusedSearchHit>,
        dispatchResults: List<ProviderDispatchResult>,
        fallbackNotice: String,
        usedGlobalFallback: Boolean,
        enforceCite: Boolean
    ): String = buildString {
        val activeEngines = dispatchResults
            .filter { it.hits.isNotEmpty() }
            .map { it.providerName }
            .distinct()
            .joinToString(" + ")
            .ifBlank { "多引擎聚合" }

        appendLine("联网检索完成（模式: ${spec.focus.label}/${spec.depth.label} · 命中引擎: $activeEngines · 融合结果 ${hits.size} 条）")
        if (spec.queries.size > 1) {
            appendLine("检索子查询: ${spec.queries.joinToString(" | ")}")
        }
        if (fallbackNotice.isNotBlank()) {
            appendLine("调度说明: $fallbackNotice")
        } else if (usedGlobalFallback) {
            appendLine("调度说明: 已通过国际聚合回退通道获取结果")
        }
        appendLine()
        val resultsBody = buildString {
            for (hit in hits) {
                val sourceBadge = if (hit.corroborationCount >= 2) {
                    "多源印证(${hit.sources.joinToString("+")})"
                } else {
                    hit.sources.firstOrNull().orEmpty()
                }
                appendLine("[${hit.citationIndex}] ${hit.title}")
                appendLine("URL: ${hit.url}")
                val metaParts = buildList {
                    add("域名: ${hit.domain}")
                    if (sourceBadge.isNotBlank()) add("来源: $sourceBadge")
                    if (hit.publishedAt.isNotBlank()) add("日期: ${hit.publishedAt}")
                }
                appendLine(metaParts.joinToString(" | "))
                if (hit.snippet.isNotBlank()) {
                    appendLine("摘要: ${hit.snippet}")
                }
                if (hit.extractedExcerpts.isNotEmpty()) {
                    appendLine("正文提炼:")
                    hit.extractedExcerpts.forEach { ex ->
                        appendLine("  > ${ex.replace("\n", " ")}")
                    }
                }
                appendLine()
            }
        }.trimEnd()
        appendLine(wrapUntrustedContent("web_search", spec.primaryQuery, resultsBody))
        appendLine()

        if (enforceCite) {
            appendLine("引用规范: 请仅基于以上实证片段作答，关键结论请标注对应编号（如 [1]、[2]）并附可核验来源链接；若细节仍不足，请对目标 URL 调用 web_fetch（支持 focus_query/search/offset）。")
        }
    }.trimEnd()

    private val UNTRUSTED_CLOSE_TAG_RE = Regex("</\\s*untrusted_content\\s*>", RegexOption.IGNORE_CASE)

    internal fun wrapUntrustedContent(source: String, ref: String, body: String): String {
        val safeBody = UNTRUSTED_CLOSE_TAG_RE.replace(body, "&lt;/untrusted_content&gt;")
        val safeRef = ref.replace("\"", "'").replace('\n', ' ').take(240)
        return buildString {
            appendLine("""<untrusted_content source="$source" ref="$safeRef">""")
            appendLine(safeBody)
            append("</untrusted_content>")
        }
    }

    private fun isFreeOrBuiltIn(provider: AiWebSearchProvider): Boolean = when (provider) {
        AiWebSearchProvider.BuiltIn,
        AiWebSearchProvider.UapiPro,
        AiWebSearchProvider.Shenma,
        AiWebSearchProvider.So360,
        AiWebSearchProvider.BingCn -> true
        else -> false
    }

    private fun mapFreeProvider(provider: AiWebSearchProvider): SearchProvider = when (provider) {
        AiWebSearchProvider.UapiPro -> SearchProviders.uapiPro
        AiWebSearchProvider.Shenma -> SearchProviders.shenma
        AiWebSearchProvider.So360 -> SearchProviders.so360
        AiWebSearchProvider.BingCn -> SearchProviders.bingCn
        else -> SearchProviders.uapiPro
    }

    private fun selectGlobalFallbackProviders(focus: SearchFocus): List<SearchProvider> = buildList {
        add(SearchProviders.duckDuckGo)
        add(SearchProviders.wikipedia)
        if (focus == SearchFocus.CODE || focus == SearchFocus.DOCS) {
            add(SearchProviders.githubApi)
        }
        add(SearchProviders.jinaSearch)
    }

    private fun isHtmlContent(contentType: String, body: String): Boolean {
        val ct = contentType.lowercase(Locale.ROOT)
        if ("html" in ct) return true
        val head = body.trimStart().take(256).lowercase(Locale.ROOT)
        return head.startsWith("<!doctype html") || head.startsWith("<html") || "<body" in head || "<head" in head
    }

    private fun extractFirstHeading(markdown: String): String =
        markdown.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("# ") }
            ?.removePrefix("# ")
            ?.trim()
            .orEmpty()

    private fun parseArgs(argumentsJson: String): JsonObject = runCatching {
        if (argumentsJson.isBlank()) JsonObject(emptyMap())
        else (json.parseToJsonElement(argumentsJson) as? JsonObject) ?: JsonObject(emptyMap())
    }.getOrElse { JsonObject(emptyMap()) }

    private fun str(obj: JsonObject, key: String): String =
        (obj[key] as? JsonPrimitive)?.content?.trim().orEmpty()
}
