package com.mineserve.ai.runtime.search

import java.net.URI
import java.net.URLDecoder
import java.util.Base64
import java.util.Locale
import kotlin.math.ln

/**
 * 借鉴 SearXNG 元搜索融合、QSearch 信任语料库与 Perplexica 重排机制：
 * - 统一 URL 规范化与跳转链接解包（消除 utm/追踪参数/重定向包装带来的重复结果）；
 * - 多引擎 Reciprocal Rank Fusion（RRF）跨引擎融合；
 * - 多源印证加分（被多个独立搜索引擎同时命中的页面显著优先）；
 * - 词法相关性（加权 BM25 近似评分 + 精确短语加分）与 0 匹配诱饵/垃圾页过滤；
 * - 按检索聚焦模式（docs/code/wiki/news）对权威域名动态加权。
 */
internal object SearchFusionRanker {

    private const val RRF_K = 60.0

    private val TRACKING_QUERY_KEYS = setOf(
        "utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content",
        "fbclid", "gclid", "msclkid", "spm", "from", "ref", "source", "ved", "ei", "sa"
    )

    private val LOW_SIGNAL_DOMAINS = setOf(
        "pinterest.com", "pinterest.cn", "wenku.baidu.com", "csdnimg.cn"
    )

    private val DOCS_AUTHORITY_SUFFIXES = listOf(
        "docs.papermc.io", "papermc.io", "modrinth.com", "fabricmc.net", "neoforged.net",
        "minecraftforge.net", "github.com", "raw.githubusercontent.com",
        "minecraft.wiki", "zh.minecraft.wiki", "developer.android.com", "kotlinlang.org",
        "stackoverflow.com", "spigotmc.org", "purpurmc.org", "leavesmc.org"
    )

    private val WIKI_AUTHORITY_SUFFIXES = listOf(
        "wikipedia.org", "minecraft.wiki", "zh.minecraft.wiki", "baike.baidu.com", "moegirl.org.cn"
    )

    private val CODE_AUTHORITY_SUFFIXES = listOf(
        "github.com", "gitlab.com", "gist.github.com", "stackoverflow.com", "jitpack.io", "maven.org"
    )

    private data class CandidateAccumulator(
        val canonicalUrl: String,
        var displayUrl: String,
        val domain: String,
        var bestTitle: String,
        var bestSnippet: String,
        var publishedAt: String,
        val engines: LinkedHashSet<String>,
        var rrfScore: Double,
        var bestRelevance: Double
    )

    fun fuseAndRank(
        spec: SearchRequestSpec,
        rawHits: List<RawSearchHit>
    ): List<FusedSearchHit> {
        if (rawHits.isEmpty()) return emptyList()

        val queryTokens = spec.queries
            .flatMap { SearchQueryPlanner.tokenize(it) }
            .distinct()
        val rawLowerQueries = spec.queries.map { it.lowercase(Locale.ROOT) }

        val accumulators = LinkedHashMap<String, CandidateAccumulator>()

        for (hit in rawHits) {
            val unwrapped = unwrapSearchRedirect(hit.url).trim()
            if (!unwrapped.startsWith("http://", true) && !unwrapped.startsWith("https://", true)) {
                continue
            }
            val canonical = canonicalizeUrl(unwrapped)
            val domain = extractDomain(canonical)
            if (domain.isEmpty()) continue
            if (spec.includeDomains.isNotEmpty() && spec.includeDomains.none { domainMatches(domain, it) }) {
                continue
            }
            if (spec.excludeDomains.any { domainMatches(domain, it) }) {
                continue
            }

            val cleanTitle = hit.title.trim()
            val cleanSnippet = hit.snippet.trim()
            if (cleanTitle.isEmpty() && cleanSnippet.isEmpty()) continue

            val relScore = computeLexicalRelevance(
                queryTokens = queryTokens,
                rawLowerQueries = rawLowerQueries,
                title = cleanTitle,
                url = canonical,
                snippet = cleanSnippet
            )
            // 当查询包含 >= 2 个实词但候选标题/URL/摘要完全 0 命中时，判定为风控诱饵或无关噪声页，直接剔除
            if (queryTokens.size >= 2 && relScore <= 0.0) {
                continue
            }

            val rrfDelta = hit.engineWeight / (RRF_K + hit.rankInEngine.coerceAtLeast(1))
            val existing = accumulators[canonical]
            if (existing == null) {
                accumulators[canonical] = CandidateAccumulator(
                    canonicalUrl = canonical,
                    displayUrl = unwrapped,
                    domain = domain,
                    bestTitle = cleanTitle.ifBlank { domain },
                    bestSnippet = cleanSnippet,
                    publishedAt = hit.publishedAt,
                    engines = linkedSetOf(hit.engineLabel),
                    rrfScore = rrfDelta,
                    bestRelevance = relScore
                )
            } else {
                existing.engines.add(hit.engineLabel)
                existing.rrfScore += rrfDelta
                if (relScore > existing.bestRelevance) {
                    existing.bestRelevance = relScore
                }
                if (cleanSnippet.length > existing.bestSnippet.length) {
                    existing.bestSnippet = cleanSnippet
                }
                if (cleanTitle.length > existing.bestTitle.length && cleanTitle.length <= 140) {
                    existing.bestTitle = cleanTitle
                }
                if (existing.publishedAt.isBlank() && hit.publishedAt.isNotBlank()) {
                    existing.publishedAt = hit.publishedAt
                }
            }
        }

        if (accumulators.isEmpty()) return emptyList()

        val maxRrf = accumulators.values.maxOf { it.rrfScore }.coerceAtLeast(1e-6)
        val ranked = accumulators.values.map { acc ->
            val normRrf = (acc.rrfScore / maxRrf) * 45.0
            val corroborationBonus = ((acc.engines.size - 1).coerceAtLeast(0) * 14.0).coerceAtMost(28.0)
            val authorityBonus = computeAuthorityBonus(acc.domain, spec.focus)
            val total = normRrf + acc.bestRelevance * 0.55 + corroborationBonus + authorityBonus
            acc to total
        }.sortedByDescending { it.second }
            .take(spec.maxResults)

        return ranked.mapIndexed { idx, (acc, totalScore) ->
            FusedSearchHit(
                citationIndex = idx + 1,
                title = acc.bestTitle,
                url = acc.displayUrl,
                canonicalUrl = acc.canonicalUrl,
                domain = acc.domain,
                snippet = acc.bestSnippet,
                sources = acc.engines.toList(),
                corroborationCount = acc.engines.size,
                rrfScore = acc.rrfScore,
                relevanceScore = acc.bestRelevance,
                finalScore = totalScore,
                publishedAt = acc.publishedAt
            )
        }
    }

    internal fun computeLexicalRelevance(
        queryTokens: List<String>,
        rawLowerQueries: List<String>,
        title: String,
        url: String,
        snippet: String
    ): Double {
        if (queryTokens.isEmpty()) return 35.0
        val titleLow = title.lowercase(Locale.ROOT)
        val urlLow = url.lowercase(Locale.ROOT)
        val snippetLow = snippet.lowercase(Locale.ROOT)

        var matchedTokens = 0
        var weightedHits = 0.0
        for (tok in queryTokens) {
            var hitWeight = 0.0
            if (tok in titleLow) hitWeight += 3.2
            if (tok in urlLow) hitWeight += 1.6
            if (tok in snippetLow) hitWeight += 1.3
            if (hitWeight > 0.0) {
                matchedTokens++
                // 较长技术词元与版本号给予更高信息量权重（近似 IDF）
                val idfWeight = 1.0 + ln(1.0 + tok.length.coerceAtMost(14).toDouble() / 4.0)
                weightedHits += hitWeight * idfWeight
            }
        }
        if (matchedTokens == 0) return 0.0

        val coverage = matchedTokens.toDouble() / queryTokens.size.toDouble()
        var score = coverage * 55.0 + weightedHits * 2.5
        if (rawLowerQueries.any { q -> q.length >= 4 && (q in titleLow || q in snippetLow) }) {
            score += 22.0
        }
        return score.coerceIn(0.0, 120.0)
    }

    private fun computeAuthorityBonus(domain: String, focus: SearchFocus): Double {
        if (LOW_SIGNAL_DOMAINS.any { domainMatches(domain, it) }) return -12.0
        val targetList = when (focus) {
            SearchFocus.DOCS -> DOCS_AUTHORITY_SUFFIXES
            SearchFocus.CODE -> CODE_AUTHORITY_SUFFIXES
            SearchFocus.WIKI -> WIKI_AUTHORITY_SUFFIXES
            SearchFocus.GENERAL, SearchFocus.NEWS -> DOCS_AUTHORITY_SUFFIXES + WIKI_AUTHORITY_SUFFIXES
        }
        return if (targetList.any { domainMatches(domain, it) }) 10.0 else 0.0
    }

    fun canonicalizeUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return trimmed
        val host = uri.host?.lowercase(Locale.ROOT)?.removePrefix("www.").orEmpty()
        if (host.isEmpty()) return trimmed
        val portPart = if (uri.port > 0 && uri.port != 80 && uri.port != 443) ":${uri.port}" else ""
        val path = (uri.rawPath ?: "/").ifEmpty { "/" }.let {
            if (it.length > 1) it.trimEnd('/') else it
        }
        val keptParams = uri.rawQuery.orEmpty()
            .split('&')
            .filter { it.isNotBlank() }
            .filterNot { kv ->
                val key = kv.substringBefore('=').lowercase(Locale.ROOT)
                key in TRACKING_QUERY_KEYS || key.startsWith("utm_")
            }
            .sorted()
            .joinToString("&")
        return buildString {
            append("https://")
            append(host)
            append(portPart)
            append(path)
            if (keptParams.isNotEmpty()) {
                append('?')
                append(keptParams)
            }
        }
    }

    fun unwrapSearchRedirect(rawUrl: String): String {
        val url = rawUrl.trim()
        if (url.isEmpty()) return ""
        val lower = url.lowercase(Locale.ROOT)
        if ("bing.com/ck/a" in lower) {
            extractQueryParam(url, "u")?.let { encoded ->
                val b64 = if (encoded.startsWith("a1")) encoded.substring(2) else encoded
                runCatching {
                    val padded = b64.replace('-', '+').replace('_', '/').let {
                        val rem = it.length % 4
                        if (rem == 0) it else it + "=".repeat(4 - rem)
                    }
                    val decoded = String(Base64.getDecoder().decode(padded), Charsets.UTF_8)
                    if (decoded.startsWith("http://", true) || decoded.startsWith("https://", true)) {
                        return decoded
                    }
                }
            }
        }
        if ("duckduckgo.com/l/" in lower) {
            extractQueryParam(url, "uddg")?.let { decoded ->
                if (decoded.startsWith("http://", true) || decoded.startsWith("https://", true)) {
                    return decoded
                }
            }
        }
        if ("so.com/jump" in lower || "so.com/link" in lower) {
            (extractQueryParam(url, "u") ?: extractQueryParam(url, "url"))?.let { decoded ->
                if (decoded.startsWith("http://", true) || decoded.startsWith("https://", true)) {
                    return decoded
                }
            }
        }
        return url
    }

    private fun extractQueryParam(url: String, key: String): String? {
        val query = url.substringAfter('?', "")
        if (query.isEmpty()) return null
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq <= 0) continue
            val k = pair.substring(0, eq)
            if (k == key) {
                val rawVal = pair.substring(eq + 1)
                return runCatching { URLDecoder.decode(rawVal, "UTF-8") }.getOrDefault(rawVal)
            }
        }
        return null
    }

    internal fun extractDomain(url: String): String =
        runCatching { URI(url).host?.lowercase(Locale.ROOT)?.removePrefix("www.").orEmpty() }
            .getOrDefault("")

    private fun domainMatches(actual: String, expected: String): Boolean {
        val norm = expected.lowercase(Locale.ROOT).removePrefix("www.")
        return actual == norm || actual.endsWith(".$norm")
    }
}
