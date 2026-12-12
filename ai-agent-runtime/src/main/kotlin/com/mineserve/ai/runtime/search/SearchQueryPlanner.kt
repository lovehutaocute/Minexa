package com.mineserve.ai.runtime.search

import com.mineserve.ai.api.AiWebSearchDepth
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.util.Locale

/**
 * 借鉴 Perplexica Copilot / MindSearch Planner 的查询规划器与多语言分词器：
 * - 解析单查询/批量子查询（最多 3 条并发子查询）；
 * - 识别领域聚焦（general / docs / code / wiki / news）与检索深度（fast / balanced / deep）；
 * - 针对自然语言冗长问句自动提炼高信噪比补充检索词，避免关键词被助词淹没；
 * - 面向中英混排与技术标识符（版本号、类名、配置键）做双模分词。
 */
internal object SearchQueryPlanner {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val EN_STOPWORDS = setOf(
        "the", "a", "an", "is", "are", "was", "were", "be", "been", "to", "of", "in",
        "on", "at", "for", "with", "by", "from", "as", "or", "and", "how", "what",
        "why", "when", "where", "which", "who", "can", "could", "should", "do", "does",
        "did", "please", "help", "me", "about", "into", "that", "this", "it"
    )

    private val ZH_FILLER_RE = Regex(
        """^(请问|帮我|请帮我|麻烦|查一下|查询一下|搜索一下|我想知道|如何|怎么|为什么|为啥|什么原因导致)\s*"""
    )
    private val ZH_TRAILING_RE = Regex("""(怎么办|怎么解决|是什么|好不好|可以吗|吗|呢|\?|？)+$""")
    private val ASCII_TOKEN_RE = Regex("""[a-z0-9][a-z0-9._\-]{1,}""")
    private val CJK_RUN_RE = Regex("""[\u4e00-\u9fa5]{2,}""")
    private val CAMEL_SPLIT_RE = Regex("""(?<=[a-z0-9])(?=[A-Z])""")

    fun plan(argumentsJson: String, defaultDepth: AiWebSearchDepth): SearchRequestSpec {
        val obj = runCatching {
            if (argumentsJson.isBlank()) null else json.parseToJsonElement(argumentsJson) as? JsonObject
        }.getOrNull() ?: JsonObject(emptyMap())

        val single = (obj["query"] as? JsonPrimitive)?.content?.trim().orEmpty()
        val batch = (obj["queries"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.content?.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

        val rawQueries = buildList {
            if (single.isNotEmpty()) add(normalizeQuery(single))
            batch.forEach { q ->
                val norm = normalizeQuery(q)
                if (norm.isNotEmpty() && none { it.equals(norm, ignoreCase = true) }) {
                    add(norm)
                }
            }
        }.take(3)

        val focus = SearchFocus.fromRaw((obj["focus"] as? JsonPrimitive)?.content)
        val depth = SearchDepth.fromRaw((obj["depth"] as? JsonPrimitive)?.content, defaultDepth)
        val maxResults = ((obj["max_results"] as? JsonPrimitive)?.intOrNull ?: 6).coerceIn(1, 10)
        val includeDomains = parseStringList(obj["include_domains"])
        val excludeDomains = parseStringList(obj["exclude_domains"])

        val expandedQueries = if (rawQueries.size == 1) {
            maybeExpandSingleQuery(rawQueries.first(), focus, depth)
        } else {
            rawQueries
        }

        return SearchRequestSpec(
            primaryQuery = expandedQueries.firstOrNull().orEmpty(),
            queries = expandedQueries,
            focus = focus,
            depth = depth,
            maxResults = maxResults,
            includeDomains = includeDomains,
            excludeDomains = excludeDomains
        )
    }

    internal fun maybeExpandSingleQuery(
        query: String,
        focus: SearchFocus,
        depth: SearchDepth
    ): List<String> {
        val out = mutableListOf(query)
        val distilled = distillQuery(query)
        if (distilled.isNotBlank() &&
            !distilled.equals(query, ignoreCase = true) &&
            distilled.length >= 4 &&
            (query.length - distilled.length >= 4 || depth == SearchDepth.DEEP)
        ) {
            out += distilled
        }
        // 深度检索模式下，若原查询过长且包含报错或配置场景，追加聚焦短查询提高多引擎召回
        if (out.size == 1 && depth == SearchDepth.DEEP && query.length >= 28) {
            val topKeywords = tokenize(query).distinct().take(5).joinToString(" ")
            if (topKeywords.isNotBlank() && !topKeywords.equals(query, ignoreCase = true)) {
                out += topKeywords
            }
        }
        if (focus == SearchFocus.DOCS && out.size == 1 && !query.contains("doc", ignoreCase = true) && !query.contains("文档")) {
            val concise = distillQuery(query).ifBlank { query }
            if (concise.length <= 48) {
                out += "$concise official docs"
            }
        }
        return out.distinctBy { it.lowercase(Locale.ROOT) }.take(2)
    }

    internal fun distillQuery(raw: String): String {
        var s = normalizeQuery(raw)
        s = ZH_FILLER_RE.replace(s, "")
        s = ZH_TRAILING_RE.replace(s, "")
        return s.replace(Regex("""\s+"""), " ").trim()
    }

    fun normalizeQuery(raw: String): String =
        raw.replace(Regex("""[\r\n\t]+"""), " ")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()

    /**
     * 抽取跨语种检索词元（供相关性打分、BM25 与 MMR 去重使用）。
     * - 保留完整技术词/版本号（如 `1.21.4`, `schemaversion`），并拆分 camelCase；
     * - 对连续中文提取词段及滑动 2-gram，避免单字噪声误匹配。
     */
    fun tokenize(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val result = LinkedHashSet<String>()
        val camelExpanded = CAMEL_SPLIT_RE.replace(text, " ").lowercase(Locale.ROOT)
        val rawLower = text.lowercase(Locale.ROOT)

        ASCII_TOKEN_RE.findAll(rawLower).forEach { m ->
            val tok = m.value.trim('.', '-', '_')
            if (tok.length >= 2 && tok !in EN_STOPWORDS) {
                result += tok
            }
        }
        ASCII_TOKEN_RE.findAll(camelExpanded).forEach { m ->
            val tok = m.value.trim('.', '-', '_')
            if (tok.length >= 2 && tok !in EN_STOPWORDS) {
                result += tok
            }
        }

        CJK_RUN_RE.findAll(rawLower).forEach { m ->
            val run = m.value
            if (run.length <= 4) {
                result += run
            }
            for (i in 0 until run.length - 1) {
                val bi = run.substring(i, i + 2)
                if (bi !in setOf("怎么", "如何", "什么", "请问", "可以", "是否", "为什么")) {
                    result += bi
                }
            }
        }
        return result.toList()
    }

    private fun parseStringList(elem: kotlinx.serialization.json.JsonElement?): List<String> {
        val arr = elem as? JsonArray ?: return emptyList()
        return arr.mapNotNull { (it as? JsonPrimitive)?.content?.trim()?.lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct()
    }
}
