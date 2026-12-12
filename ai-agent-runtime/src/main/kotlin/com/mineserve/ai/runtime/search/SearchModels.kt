package com.mineserve.ai.runtime.search

import com.mineserve.ai.api.AiWebSearchDepth
import java.net.HttpURLConnection
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal enum class SearchFocus(val id: String, val label: String) {
    GENERAL("general", "综合检索"),
    DOCS("docs", "技术文档"),
    CODE("code", "代码与仓库"),
    WIKI("wiki", "百科知识"),
    NEWS("news", "最新动态");

    companion object {
        fun fromRaw(raw: String?): SearchFocus {
            val norm = raw?.trim()?.lowercase().orEmpty()
            return when (norm) {
                "docs", "doc", "documentation", "tech" -> DOCS
                "code", "github", "repo", "issues" -> CODE
                "wiki", "wikipedia", "encyclopedia" -> WIKI
                "news", "latest", "recent" -> NEWS
                else -> GENERAL
            }
        }
    }
}

internal enum class SearchDepth(val id: String, val label: String) {
    FAST("fast", "快速"),
    BALANCED("balanced", "均衡"),
    DEEP("deep", "深度研究");

    companion object {
        fun fromRaw(raw: String?, fallback: AiWebSearchDepth): SearchDepth {
            val norm = raw?.trim()?.lowercase().orEmpty()
            return when (norm) {
                "fast", "quick", "lite" -> FAST
                "balanced", "normal", "standard" -> BALANCED
                "deep", "research", "thorough" -> DEEP
                else -> when (fallback) {
                    AiWebSearchDepth.Fast -> FAST
                    AiWebSearchDepth.Balanced -> BALANCED
                    AiWebSearchDepth.Deep -> DEEP
                }
            }
        }
    }
}

internal enum class ProviderFailureKind(val code: String) {
    NONE("ok"),
    CAPTCHA("captcha"),
    RATE_LIMITED("rate_limited"),
    AUTH_ERROR("auth_error"),
    TIMEOUT("timeout"),
    NETWORK_ERROR("network_error"),
    BAD_REQUEST("bad_request"),
    EMPTY_RESULT("empty")
}

internal data class SearchRequestSpec(
    val primaryQuery: String,
    val queries: List<String>,
    val focus: SearchFocus,
    val depth: SearchDepth,
    val maxResults: Int,
    val includeDomains: List<String>,
    val excludeDomains: List<String>
)

internal data class RawSearchHit(
    val title: String,
    val url: String,
    val snippet: String,
    val engineId: String,
    val engineLabel: String,
    val rankInEngine: Int,
    val publishedAt: String = "",
    val siteName: String = "",
    val rawContent: String = "",
    val engineWeight: Double = 1.0
)

internal data class FusedSearchHit(
    val citationIndex: Int,
    val title: String,
    val url: String,
    val canonicalUrl: String,
    val domain: String,
    val snippet: String,
    val sources: List<String>,
    val corroborationCount: Int,
    val rrfScore: Double,
    val relevanceScore: Double,
    val finalScore: Double,
    val publishedAt: String = "",
    val extractedExcerpts: List<String> = emptyList()
)

internal data class ProviderDispatchResult(
    val providerId: String,
    val providerName: String,
    val domesticDirect: Boolean,
    val hits: List<RawSearchHit>,
    val latencyMs: Long,
    val failureKind: ProviderFailureKind = ProviderFailureKind.NONE,
    val note: String = ""
)

internal data class ExtractedDocument(
    val requestedUrl: String,
    val finalUrl: String,
    val title: String,
    val byline: String = "",
    val publishedAt: String = "",
    val contentType: String,
    val markdown: String,
    val usedReaderFallback: Boolean = false,
    val isSpaShellSuspected: Boolean = false,
    val fromCache: Boolean = false
)

internal data class DocumentChunk(
    val index: Int,
    val headingPath: String,
    val text: String,
    val score: Double = 0.0
)

internal class ProviderException(
    val kind: ProviderFailureKind,
    message: String
) : RuntimeException(message)

/**
 * 绑定协程生命周期的活动 HTTP 连接控制器。
 * 支持单次检索并发下的多个在途连接，在协程取消时异步断连避免阻塞调用线程。
 */
internal class CancellableHttpCall {
    private val cancelled = AtomicBoolean(false)
    private val activeConnections = java.util.Collections.newSetFromMap(
        java.util.concurrent.ConcurrentHashMap<HttpURLConnection, Boolean>()
    )
    private val latestConn = AtomicReference<HttpURLConnection?>(null)

    val isCancelled: Boolean get() = cancelled.get()

    fun attach(conn: HttpURLConnection) {
        activeConnections.add(conn)
        latestConn.set(conn)
        if (cancelled.get()) {
            disconnectAsync(conn)
        }
    }

    fun detach(conn: HttpURLConnection) {
        activeConnections.remove(conn)
        latestConn.compareAndSet(conn, null)
    }

    fun cancel() {
        if (cancelled.compareAndSet(false, true)) {
            val snapshot = activeConnections.toList()
            activeConnections.clear()
            latestConn.set(null)
            snapshot.forEach { disconnectAsync(it) }
        }
    }

    private fun disconnectAsync(conn: HttpURLConnection) {
        disconnectExecutor.execute { runCatching { conn.disconnect() } }
    }

    companion object {
        private val disconnectExecutor = Executors.newCachedThreadPool { r ->
            Thread(r, "minexa-search-disconnect").apply { isDaemon = true }
        }
    }
}
