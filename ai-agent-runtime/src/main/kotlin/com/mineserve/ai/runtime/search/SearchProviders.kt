package com.mineserve.ai.runtime.search

import com.mineserve.ai.api.AiHostBridge
import com.mineserve.ai.api.AiProviderProfile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

internal data class ProviderSearchContext(
    val query: String,
    val spec: SearchRequestSpec,
    val apiKey: String = "",
    val baseUrl: String = "",
    val profile: AiProviderProfile? = null,
    val llmApiKey: String = ""
)

internal interface SearchProvider {
    val id: String
    val displayName: String
    val domesticDirect: Boolean
    val defaultWeight: Double
    fun search(ctx: ProviderSearchContext, bridge: AiHostBridge, call: CancellableHttpCall): List<RawSearchHit>
}

internal object SearchProviders {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val TAG_RE = Regex("""<[^>]+>""")

    fun isDeepSeekOfficial(baseUrl: String): Boolean {
        val host = runCatching { URI(baseUrl.trim()).host?.lowercase(Locale.ROOT) }.getOrNull().orEmpty()
        return host == "api.deepseek.com" || host.endsWith(".deepseek.com")
    }

    // ── 1. DeepSeek 官方原生检索 ────────────────────────────────────

    val deepSeekNative = object : SearchProvider {
        override val id = "deepseek_native"
        override val displayName = "DeepSeek 原生检索"
        override val domesticDirect = true
        override val defaultWeight = 1.25

        override fun search(ctx: ProviderSearchContext, bridge: AiHostBridge, call: CancellableHttpCall): List<RawSearchHit> {
            val base = ctx.profile?.baseUrl.orEmpty().trim().trimEnd('/')
            if (base.isEmpty() || ctx.llmApiKey.isBlank() || !isDeepSeekOfficial(base)) {
                throw ProviderException(ProviderFailureKind.AUTH_ERROR, "未激活 DeepSeek 官方接口")
            }
            val endpoint = if (base.endsWith("/v1")) "$base/tools/search" else "$base/v1/tools/search"
            val payload = buildJsonObject {
                put("query", ctx.query)
                put("count", ctx.spec.maxResults.coerceIn(1, 10))
            }.toString()
            val resp = SsrfGuard.postJson(
                url = endpoint,
                jsonBody = payload,
                bridge = bridge,
                call = call,
                headers = mapOf("Authorization" to "Bearer ${ctx.llmApiKey}"),
                connectTimeoutMs = 4_000,
                readTimeoutMs = 6_000
            )
            checkHttpError(resp)
            return parseDeepSeekJson(resp.body, ctx.spec.maxResults, id, displayName, defaultWeight)
        }
    }

    internal fun parseDeepSeekJson(
        raw: String,
        limit: Int,
        engineId: String = "deepseek_native",
        engineLabel: String = "DeepSeek 原生检索",
        weight: Double = 1.25
    ): List<RawSearchHit> {
        val root = parseJsonObj(raw) ?: return emptyList()
        val arr = (root["results"] ?: root["data"] ?: root["items"]) as? JsonArray ?: return emptyList()
        return arr.mapIndexedNotNull { idx, elem ->
            val o = elem as? JsonObject ?: return@mapIndexedNotNull null
            val title = str(o, "title").ifBlank { str(o, "name") }
            val url = str(o, "url").ifBlank { str(o, "link") }
            val site = str(o, "site_name")
            val date = str(o, "date").take(10)
            val summary = str(o, "summary").ifBlank { str(o, "snippet") }
            val meta = listOfNotNull(site.takeIf { it.isNotBlank() }, date.takeIf { it.isNotBlank() }).joinToString(" · ")
            val snippet = if (meta.isNotEmpty() && summary.isNotEmpty()) "[$meta] $summary" else summary
            if (url.isBlank()) null
            else RawSearchHit(title, url, snippet, engineId, engineLabel, idx + 1, date, site, engineWeight = weight)
        }.take(limit)
    }

    // ── 2. UApiPro 免 Key 聚合 JSON ─────────────────────────────────

    val uapiPro = object : SearchProvider {
        override val id = "uapipro"
        override val displayName = "UApiPro 聚合"
        override val domesticDirect = true
        override val defaultWeight = 1.12

        override fun search(ctx: ProviderSearchContext, bridge: AiHostBridge, call: CancellableHttpCall): List<RawSearchHit> {
            val payload = buildJsonObject {
                put("query", ctx.query)
                put("limit", ctx.spec.maxResults.coerceIn(1, 10))
                put("fetch_full", false)
            }.toString()
            val resp = SsrfGuard.postJson(
                url = "https://uapis.cn/api/v1/search/aggregate",
                jsonBody = payload,
                bridge = bridge,
                call = call,
                connectTimeoutMs = 4_000,
                readTimeoutMs = 5_800
            )
            checkHttpError(resp)
            return parseUapiProJson(resp.body, ctx.spec.maxResults)
        }
    }

    internal fun parseUapiProJson(raw: String, limit: Int): List<RawSearchHit> {
        val root = parseJsonObj(raw) ?: return emptyList()
        val arr = (root["results"] ?: root["data"]) as? JsonArray ?: return emptyList()
        return arr.mapIndexedNotNull { idx, elem ->
            val o = elem as? JsonObject ?: return@mapIndexedNotNull null
            val title = str(o, "title")
            val url = str(o, "url")
            val domain = str(o, "domain")
            val date = str(o, "publish_time").take(10)
            val snippetRaw = str(o, "snippet").ifBlank { str(o, "content") }
            val meta = listOfNotNull(domain.takeIf { it.isNotBlank() }, date.takeIf { it.isNotBlank() }).joinToString(" · ")
            val snippet = if (meta.isNotEmpty() && snippetRaw.isNotEmpty()) "[$meta] $snippetRaw" else snippetRaw
            if (url.isBlank()) null
            else RawSearchHit(title, url, snippet, "uapipro", "UApiPro 聚合", idx + 1, date, domain, engineWeight = 1.12)
        }.take(limit)
    }

    // ── 3. 必应中文（RSS 优先 + HTML 回退）──────────────────────────

    val bingCn = object : SearchProvider {
        override val id = "bing_cn"
        override val displayName = "必应中文"
        override val domesticDirect = true
        override val defaultWeight = 1.05

        override fun search(ctx: ProviderSearchContext, bridge: AiHostBridge, call: CancellableHttpCall): List<RawSearchHit> {
            val encoded = enc(ctx.query)
            val rssResp = runCatching {
                SsrfGuard.getWithRedirects(
                    rawUrl = "https://cn.bing.com/search?q=$encoded&format=rss&ensearch=0",
                    bridge = bridge,
                    call = call,
                    connectTimeoutMs = 4_000,
                    readTimeoutMs = 5_500,
                    enforcePublicAddress = false
                )
            }.getOrNull()
            if (rssResp != null && rssResp.statusCode in 200..299 && "<item>" in rssResp.body) {
                val rssHits = parseBingRss(rssResp.body, ctx.spec.maxResults)
                if (rssHits.isNotEmpty()) return rssHits
            }

            val htmlResp = SsrfGuard.getWithRedirects(
                rawUrl = "https://cn.bing.com/search?q=$encoded&ensearch=0",
                bridge = bridge,
                call = call,
                connectTimeoutMs = 4_000,
                readTimeoutMs = 5_800,
                enforcePublicAddress = false
            )
            checkHttpError(htmlResp)
            if (looksLikeCaptcha(htmlResp.body)) {
                throw ProviderException(ProviderFailureKind.CAPTCHA, "必应中文触发安全验证")
            }
            return parseBingHtml(htmlResp.body, ctx.spec.maxResults)
        }
    }

    internal fun parseBingRss(xml: String, limit: Int): List<RawSearchHit> {
        val itemRe = Regex("""(?is)<item>(.*?)</item>""")
        val titleRe = Regex("""(?is)<title>(.*?)</title>""")
        val linkRe = Regex("""(?is)<link>(.*?)</link>""")
        val descRe = Regex("""(?is)<description>(.*?)</description>""")
        val out = mutableListOf<RawSearchHit>()
        itemRe.findAll(xml).forEachIndexed { idx, m ->
            if (out.size >= limit) return@forEachIndexed
            val block = m.groupValues[1]
            val title = cleanXml(titleRe.find(block)?.groupValues?.getOrNull(1).orEmpty())
            val url = cleanXml(linkRe.find(block)?.groupValues?.getOrNull(1).orEmpty())
            val desc = cleanXml(descRe.find(block)?.groupValues?.getOrNull(1).orEmpty())
            if (url.startsWith("http", true)) {
                out += RawSearchHit(title, url, desc, "bing_cn", "必应中文", out.size + 1, engineWeight = 1.05)
            }
        }
        return out
    }

    internal fun parseBingHtml(html: String, limit: Int): List<RawSearchHit> {
        val algoRe = Regex("""(?is)<li\b[^>]*class="[^"]*\bb_algo\b[^"]*"[^>]*>(.*?)</li>""")
        val linkRe = Regex("""(?is)<h2[^>]*>\s*<a\b[^>]*href="([^"]+)"[^>]*>(.*?)</a>""")
        val pRe = Regex("""(?is)<p[^>]*>(.*?)</p>""")
        val out = mutableListOf<RawSearchHit>()
        for (m in algoRe.findAll(html)) {
            if (out.size >= limit) break
            val block = m.groupValues[1]
            val lm = linkRe.find(block) ?: continue
            val rawHref = ReadabilityExtractor.decodeEntities(lm.groupValues[1]).trim()
            val url = SearchFusionRanker.unwrapSearchRedirect(rawHref)
            val title = cleanHtmlText(lm.groupValues[2])
            val snippet = cleanHtmlText(pRe.find(block)?.groupValues?.getOrNull(1).orEmpty())
            if (url.startsWith("http", true) && title.isNotBlank()) {
                out += RawSearchHit(title, url, snippet, "bing_cn", "必应中文", out.size + 1, engineWeight = 1.05)
            }
        }
        return out
    }

    // ── 4. 神马 / 夸克移动搜索 ──────────────────────────────────────

    val shenma = object : SearchProvider {
        override val id = "shenma"
        override val displayName = "神马 / 夸克"
        override val domesticDirect = true
        override val defaultWeight = 1.0

        override fun search(ctx: ProviderSearchContext, bridge: AiHostBridge, call: CancellableHttpCall): List<RawSearchHit> {
            val resp = SsrfGuard.getWithRedirects(
                rawUrl = "https://m.sm.cn/s?q=${enc(ctx.query)}&from=smor&safe=1",
                bridge = bridge,
                call = call,
                connectTimeoutMs = 4_000,
                readTimeoutMs = 5_800,
                enforcePublicAddress = false
            )
            checkHttpError(resp)
            if (looksLikeCaptcha(resp.body)) {
                throw ProviderException(ProviderFailureKind.CAPTCHA, "神马搜索触发安全验证")
            }
            return parseShenmaHtml(resp.body, ctx.spec.maxResults)
        }
    }

    internal fun parseShenmaHtml(html: String, limit: Int): List<RawSearchHit> {
        val out = mutableListOf<RawSearchHit>()
        val recoRe = Regex("""(?is)data-reco=(["'])(.*?)\1(.*?)(?=data-reco=|$)""")
        val summaryRe = Regex("""(?is)class="[^"]*(?:qk-paragraph|c-abstract|desc|summary)[^"]*"[^>]*>(.*?)</(?:div|p|span)>""")
        for (m in recoRe.findAll(html)) {
            if (out.size >= limit) break
            val decodedJson = ReadabilityExtractor.decodeEntities(m.groupValues[2])
            val obj = parseJsonObj(decodedJson) ?: continue
            val rawTitle = str(obj, "article_title").ifBlank { str(obj, "title") }
            val rawUrl = str(obj, "norm_url").ifBlank { str(obj, "url") }
            val title = decodePercentSafe(rawTitle).replace(TAG_RE, "").trim()
            val url = decodePercentSafe(rawUrl).trim()
            if (!url.startsWith("http", true) || title.isBlank()) continue
            val snippet = cleanHtmlText(summaryRe.find(m.groupValues[3])?.groupValues?.getOrNull(1).orEmpty())
            out += RawSearchHit(title, url, snippet, "shenma", "神马 / 夸克", out.size + 1, engineWeight = 1.0)
        }
        return out
    }

    // ── 5. 360 搜索（移动 + 桌面回退 + 验证码识别）─────────────────

    val so360 = object : SearchProvider {
        override val id = "so360"
        override val displayName = "360 搜索"
        override val domesticDirect = true
        override val defaultWeight = 0.95

        override fun search(ctx: ProviderSearchContext, bridge: AiHostBridge, call: CancellableHttpCall): List<RawSearchHit> {
            val encoded = enc(ctx.query)
            val mResp = SsrfGuard.getWithRedirects(
                rawUrl = "https://m.so.com/s?q=$encoded",
                bridge = bridge,
                call = call,
                connectTimeoutMs = 4_000,
                readTimeoutMs = 5_500,
                enforcePublicAddress = false
            )
            if (isSo360Captcha(mResp.body)) {
                throw ProviderException(ProviderFailureKind.CAPTCHA, "360 搜索触发安全验证")
            }
            if (mResp.statusCode in 200..299) {
                val hits = parseSo360MobileHtml(mResp.body, ctx.spec.maxResults)
                if (hits.isNotEmpty()) return hits
            }
            val dResp = SsrfGuard.getWithRedirects(
                rawUrl = "https://www.so.com/s?q=$encoded",
                bridge = bridge,
                call = call,
                connectTimeoutMs = 4_000,
                readTimeoutMs = 5_500,
                enforcePublicAddress = false
            )
            if (isSo360Captcha(dResp.body)) {
                throw ProviderException(ProviderFailureKind.CAPTCHA, "360 搜索触发安全验证")
            }
            checkHttpError(dResp)
            return parseSo360DesktopHtml(dResp.body, ctx.spec.maxResults)
        }
    }

    internal fun isSo360Captcha(html: String): Boolean {
        val low = html.lowercase(Locale.ROOT)
        return "qcaptcha.so.com" in low || "访问异常出错" in low || ("so.com" in low && "captcha" in low)
    }

    internal fun parseSo360MobileHtml(html: String, limit: Int): List<RawSearchHit> {
        val cardRe = Regex("""(?is)<div[^>]+class="[^"]*\bres-list\b[^"]*"[^>]+data-pcurl="([^"]+)"[^>]*>(.*?)</div>""")
        val h3Re = Regex("""(?is)<h3[^>]*>(.*?)</h3>""")
        val pRe = Regex("""(?is)<p[^>]*class="[^"]*res-list-summary[^"]*"[^>]*>(.*?)</p>""")
        val out = mutableListOf<RawSearchHit>()
        for (m in cardRe.findAll(html)) {
            if (out.size >= limit) break
            val url = ReadabilityExtractor.decodeEntities(m.groupValues[1]).trim()
            val body = m.groupValues[2]
            val title = cleanHtmlText(h3Re.find(body)?.groupValues?.getOrNull(1).orEmpty())
            val snippet = cleanHtmlText(pRe.find(body)?.groupValues?.getOrNull(1).orEmpty())
            if (url.startsWith("http", true) && title.isNotBlank()) {
                out += RawSearchHit(title, url, snippet, "so360", "360 搜索", out.size + 1, engineWeight = 0.95)
            }
        }
        return out
    }

    internal fun parseSo360DesktopHtml(html: String, limit: Int): List<RawSearchHit> {
        val liRe = Regex("""(?is)<li\b[^>]*class="[^"]*\bres-list\b[^"]*"[^>]*>(.*?)</li>""")
        val aRe = Regex("""(?is)<h3[^>]*>\s*<a\b([^>]*)>(.*?)</a>""")
        val mdUrlRe = Regex("""(?is)data-mdurl="([^"]+)"""")
        val hrefRe = Regex("""(?is)href="([^"]+)"""")
        val descRe = Regex("""(?is)<p[^>]*class="[^"]*(?:res-desc|res-rich)[^"]*"[^>]*>(.*?)</p>""")
        val out = mutableListOf<RawSearchHit>()
        for (m in liRe.findAll(html)) {
            if (out.size >= limit) break
            val block = m.groupValues[1]
            val am = aRe.find(block) ?: continue
            val attrs = am.groupValues[1]
            val rawUrl = mdUrlRe.find(attrs)?.groupValues?.getOrNull(1)
                ?: hrefRe.find(attrs)?.groupValues?.getOrNull(1).orEmpty()
            val url = SearchFusionRanker.unwrapSearchRedirect(ReadabilityExtractor.decodeEntities(rawUrl))
            val title = cleanHtmlText(am.groupValues[2])
            val snippet = cleanHtmlText(descRe.find(block)?.groupValues?.getOrNull(1).orEmpty())
            if (url.startsWith("http", true) && title.isNotBlank()) {
                out += RawSearchHit(title, url, snippet, "so360", "360 搜索", out.size + 1, engineWeight = 0.95)
            }
        }
        return out
    }

    // ── 6. 国际与知识图谱回退源（DuckDuckGo / Wikipedia / GitHub）──

    val duckDuckGo = object : SearchProvider {
        override val id = "duckduckgo"
        override val displayName = "DuckDuckGo"
        override val domesticDirect = false
        override val defaultWeight = 1.0

        override fun search(ctx: ProviderSearchContext, bridge: AiHostBridge, call: CancellableHttpCall): List<RawSearchHit> {
            val resp = SsrfGuard.getWithRedirects(
                rawUrl = "https://html.duckduckgo.com/html/?q=${enc(ctx.query)}",
                bridge = bridge,
                call = call,
                connectTimeoutMs = 4_500,
                readTimeoutMs = 6_000,
                enforcePublicAddress = false
            )
            checkHttpError(resp)
            return parseDuckDuckGoHtml(resp.body, ctx.spec.maxResults)
        }
    }

    internal fun parseDuckDuckGoHtml(html: String, limit: Int): List<RawSearchHit> {
        val anchorRe = Regex("""(?is)<a\b[^>]*class="[^"]*result__a[^"]*"[^>]*href="([^"]+)"[^>]*>(.*?)</a>(.*?)(?=<a\b[^>]*class="[^"]*result__a|$)""")
        val snipRe = Regex("""(?is)class="[^"]*result__snippet[^"]*"[^>]*>(.*?)</(?:a|div|span)>""")
        val out = mutableListOf<RawSearchHit>()
        for (m in anchorRe.findAll(html)) {
            if (out.size >= limit) break
            val url = SearchFusionRanker.unwrapSearchRedirect(ReadabilityExtractor.decodeEntities(m.groupValues[1]))
            val title = cleanHtmlText(m.groupValues[2])
            val snippet = cleanHtmlText(snipRe.find(m.groupValues[3])?.groupValues?.getOrNull(1).orEmpty())
            if (url.startsWith("http", true) && title.isNotBlank()) {
                out += RawSearchHit(title, url, snippet, "duckduckgo", "DuckDuckGo", out.size + 1, engineWeight = 1.0)
            }
        }
        return out
    }

    val wikipedia = object : SearchProvider {
        override val id = "wikipedia"
        override val displayName = "Wikipedia"
        override val domesticDirect = false
        override val defaultWeight = 0.85

        override fun search(ctx: ProviderSearchContext, bridge: AiHostBridge, call: CancellableHttpCall): List<RawSearchHit> {
            val hasCjk = ctx.query.any { it.code in 0x4E00..0x9FFF }
            val lang = if (hasCjk) "zh" else "en"
            val api = "https://$lang.wikipedia.org/w/api.php?action=query&list=search&srsearch=${enc(ctx.query)}&srlimit=${ctx.spec.maxResults.coerceIn(1, 8)}&format=json&utf8=1"
            val resp = SsrfGuard.getWithRedirects(
                rawUrl = api,
                bridge = bridge,
                call = call,
                headers = mapOf("Accept" to "application/json"),
                connectTimeoutMs = 4_000,
                readTimeoutMs = 5_500,
                enforcePublicAddress = false
            )
            checkHttpError(resp)
            val root = parseJsonObj(resp.body) ?: return emptyList()
            val arr = root["query"]?.jsonObject?.get("search") as? JsonArray ?: return emptyList()
            return arr.mapIndexedNotNull { idx, el ->
                val o = el as? JsonObject ?: return@mapIndexedNotNull null
                val title = str(o, "title")
                val snippet = cleanHtmlText(str(o, "snippet"))
                if (title.isBlank()) null
                else {
                    val pageUrl = "https://$lang.wikipedia.org/wiki/${enc(title.replace(' ', '_'))}"
                    RawSearchHit(title, pageUrl, snippet, "wikipedia", "Wikipedia ($lang)", idx + 1, engineWeight = 0.85)
                }
            }
        }
    }

    val githubApi = object : SearchProvider {
        override val id = "github"
        override val displayName = "GitHub 开源检索"
        override val domesticDirect = false
        override val defaultWeight = 1.15

        override fun search(ctx: ProviderSearchContext, bridge: AiHostBridge, call: CancellableHttpCall): List<RawSearchHit> {
            val limit = ctx.spec.maxResults.coerceIn(1, 6)
            val url = "https://api.github.com/search/repositories?q=${enc(ctx.query)}&sort=stars&order=desc&per_page=$limit"
            val resp = SsrfGuard.getWithRedirects(
                rawUrl = url,
                bridge = bridge,
                call = call,
                headers = mapOf("Accept" to "application/vnd.github+json"),
                connectTimeoutMs = 4_000,
                readTimeoutMs = 5_500,
                enforcePublicAddress = false
            )
            checkHttpError(resp)
            val root = parseJsonObj(resp.body) ?: return emptyList()
            val items = root["items"] as? JsonArray ?: return emptyList()
            return items.mapIndexedNotNull { idx, el ->
                val o = el as? JsonObject ?: return@mapIndexedNotNull null
                val fullName = str(o, "full_name")
                val htmlUrl = str(o, "html_url")
                val desc = str(o, "description")
                val stars = o["stargazers_count"]?.jsonPrimitive?.content.orEmpty()
                val lang = str(o, "language")
                val updated = str(o, "updated_at").take(10)
                val meta = listOfNotNull(
                    stars.takeIf { it.isNotBlank() }?.let { "★$it" },
                    lang.takeIf { it.isNotBlank() },
                    updated.takeIf { it.isNotBlank() }
                ).joinToString(" · ")
                val snippet = if (meta.isNotEmpty()) "[$meta] $desc" else desc
                if (htmlUrl.isBlank()) null
                else RawSearchHit(fullName, htmlUrl, snippet, "github", "GitHub", idx + 1, updated, "github.com", engineWeight = 1.15)
            }
        }
    }

    // ── 7. 商业与自建 AI Search API（Tavily / Brave / Bocha / Exa / Jina / SearXNG）──

    val tavily = object : SearchProvider {
        override val id = "tavily"
        override val displayName = "Tavily AI Search"
        override val domesticDirect = false
        override val defaultWeight = 1.25

        override fun search(ctx: ProviderSearchContext, bridge: AiHostBridge, call: CancellableHttpCall): List<RawSearchHit> {
            if (ctx.apiKey.isBlank()) {
                throw ProviderException(ProviderFailureKind.AUTH_ERROR, "未配置 Tavily API Key")
            }
            val payload = buildJsonObject {
                put("api_key", ctx.apiKey)
                put("query", ctx.query)
                put("max_results", ctx.spec.maxResults)
                put("search_depth", if (ctx.spec.depth == SearchDepth.DEEP) "advanced" else "basic")
                if (ctx.spec.focus == SearchFocus.NEWS) put("topic", "news")
                if (ctx.spec.includeDomains.isNotEmpty()) {
                    put("include_domains", buildJsonArray { ctx.spec.includeDomains.forEach { add(JsonPrimitive(it)) } })
                }
                if (ctx.spec.excludeDomains.isNotEmpty()) {
                    put("exclude_domains", buildJsonArray { ctx.spec.excludeDomains.forEach { add(JsonPrimitive(it)) } })
                }
            }.toString()
            val resp = SsrfGuard.postJson("https://api.tavily.com/search", payload, bridge, call)
            checkHttpError(resp)
            val root = parseJsonObj(resp.body) ?: return emptyList()
            val arr = root["results"] as? JsonArray ?: return emptyList()
            return arr.mapIndexedNotNull { idx, el ->
                val o = el as? JsonObject ?: return@mapIndexedNotNull null
                val title = str(o, "title")
                val url = str(o, "url")
                val content = str(o, "content")
                if (url.isBlank()) null
                else RawSearchHit(title, url, content, "tavily", "Tavily", idx + 1, engineWeight = 1.25)
            }
        }
    }

    val brave = object : SearchProvider {
        override val id = "brave"
        override val displayName = "Brave Search"
        override val domesticDirect = false
        override val defaultWeight = 1.2

        override fun search(ctx: ProviderSearchContext, bridge: AiHostBridge, call: CancellableHttpCall): List<RawSearchHit> {
            if (ctx.apiKey.isBlank()) {
                throw ProviderException(ProviderFailureKind.AUTH_ERROR, "未配置 Brave Search API Key")
            }
            val url = "https://api.search.brave.com/res/v1/web/search?q=${enc(ctx.query)}&count=${ctx.spec.maxResults}"
            val resp = SsrfGuard.getWithRedirects(
                rawUrl = url,
                bridge = bridge,
                call = call,
                headers = mapOf("Accept" to "application/json", "X-Subscription-Token" to ctx.apiKey),
                enforcePublicAddress = false
            )
            checkHttpError(resp)
            val root = parseJsonObj(resp.body) ?: return emptyList()
            val results = root["web"]?.jsonObject?.get("results") as? JsonArray ?: return emptyList()
            return results.mapIndexedNotNull { idx, el ->
                val o = el as? JsonObject ?: return@mapIndexedNotNull null
                val title = str(o, "title")
                val link = str(o, "url")
                val desc = str(o, "description")
                val age = str(o, "age")
                if (link.isBlank()) null
                else RawSearchHit(title, link, desc, "brave", "Brave", idx + 1, age, engineWeight = 1.2)
            }
        }
    }

    val bocha = object : SearchProvider {
        override val id = "bocha"
        override val displayName = "博查 Bocha AI"
        override val domesticDirect = true
        override val defaultWeight = 1.25

        override fun search(ctx: ProviderSearchContext, bridge: AiHostBridge, call: CancellableHttpCall): List<RawSearchHit> {
            if (ctx.apiKey.isBlank()) {
                throw ProviderException(ProviderFailureKind.AUTH_ERROR, "未配置 Bocha API Key")
            }
            val payload = buildJsonObject {
                put("query", ctx.query)
                put("summary", true)
                put("count", ctx.spec.maxResults.coerceIn(1, 10))
                if (ctx.spec.focus == SearchFocus.NEWS) put("freshness", "oneMonth")
            }.toString()
            val resp = SsrfGuard.postJson(
                url = "https://api.bochaai.com/v1/web-search",
                jsonBody = payload,
                bridge = bridge,
                call = call,
                headers = mapOf("Authorization" to "Bearer ${ctx.apiKey}")
            )
            checkHttpError(resp)
            return parseBochaJson(resp.body, ctx.spec.maxResults)
        }
    }

    internal fun parseBochaJson(raw: String, limit: Int): List<RawSearchHit> {
        val root = parseJsonObj(raw) ?: return emptyList()
        val dataObj = root["data"] as? JsonObject ?: root
        val pages = dataObj["webPages"]?.jsonObject?.get("value") as? JsonArray
            ?: dataObj["results"] as? JsonArray
            ?: return emptyList()
        return pages.mapIndexedNotNull { idx, el ->
            val o = el as? JsonObject ?: return@mapIndexedNotNull null
            val title = str(o, "name").ifBlank { str(o, "title") }
            val url = str(o, "url")
            val site = str(o, "siteName")
            val date = str(o, "dateLastCrawled").take(10)
            val snippet = str(o, "summary").ifBlank { str(o, "snippet") }
            if (url.isBlank()) null
            else RawSearchHit(title, url, snippet, "bocha", "博查 Bocha", idx + 1, date, site, engineWeight = 1.25)
        }.take(limit)
    }

    val exa = object : SearchProvider {
        override val id = "exa"
        override val displayName = "Exa Neural Search"
        override val domesticDirect = false
        override val defaultWeight = 1.25

        override fun search(ctx: ProviderSearchContext, bridge: AiHostBridge, call: CancellableHttpCall): List<RawSearchHit> {
            if (ctx.apiKey.isBlank()) {
                throw ProviderException(ProviderFailureKind.AUTH_ERROR, "未配置 Exa API Key")
            }
            val payload = buildJsonObject {
                put("query", ctx.query)
                put("numResults", ctx.spec.maxResults.coerceIn(1, 10))
                put("type", "auto")
                put("contents", buildJsonObject {
                    put("highlights", buildJsonObject { put("maxCharacters", 600) })
                })
                if (ctx.spec.includeDomains.isNotEmpty()) {
                    put("includeDomains", buildJsonArray { ctx.spec.includeDomains.forEach { add(JsonPrimitive(it)) } })
                }
                if (ctx.spec.excludeDomains.isNotEmpty()) {
                    put("excludeDomains", buildJsonArray { ctx.spec.excludeDomains.forEach { add(JsonPrimitive(it)) } })
                }
            }.toString()
            val resp = SsrfGuard.postJson(
                url = "https://api.exa.ai/search",
                jsonBody = payload,
                bridge = bridge,
                call = call,
                headers = mapOf("x-api-key" to ctx.apiKey)
            )
            checkHttpError(resp)
            return parseExaJson(resp.body, ctx.spec.maxResults)
        }
    }

    internal fun parseExaJson(raw: String, limit: Int): List<RawSearchHit> {
        val root = parseJsonObj(raw) ?: return emptyList()
        val arr = root["results"] as? JsonArray ?: return emptyList()
        return arr.mapIndexedNotNull { idx, el ->
            val o = el as? JsonObject ?: return@mapIndexedNotNull null
            val title = str(o, "title")
            val url = str(o, "url")
            val pub = str(o, "publishedDate").take(10)
            val highlights = (o["highlights"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.content?.trim() }
                ?.filter { it.isNotEmpty() }
                ?.joinToString(" ... ")
                .orEmpty()
            val snippet = highlights.ifBlank { str(o, "text").take(500) }
            if (url.isBlank()) null
            else RawSearchHit(title, url, snippet, "exa", "Exa", idx + 1, pub, engineWeight = 1.25)
        }.take(limit)
    }

    val jinaSearch = object : SearchProvider {
        override val id = "jina"
        override val displayName = "Jina Search"
        override val domesticDirect = false
        override val defaultWeight = 1.1

        override fun search(ctx: ProviderSearchContext, bridge: AiHostBridge, call: CancellableHttpCall): List<RawSearchHit> {
            val headers = buildMap {
                put("Accept", "application/json")
                if (ctx.apiKey.isNotBlank()) put("Authorization", "Bearer ${ctx.apiKey}")
            }
            val resp = SsrfGuard.getWithRedirects(
                rawUrl = "https://s.jina.ai/?q=${enc(ctx.query)}",
                bridge = bridge,
                call = call,
                headers = headers,
                connectTimeoutMs = 5_000,
                readTimeoutMs = 7_500,
                enforcePublicAddress = false
            )
            checkHttpError(resp)
            return parseJinaSearchJson(resp.body, ctx.spec.maxResults)
        }
    }

    internal fun parseJinaSearchJson(raw: String, limit: Int): List<RawSearchHit> {
        val root = parseJsonObj(raw) ?: return emptyList()
        val arr = root["data"] as? JsonArray ?: return emptyList()
        return arr.mapIndexedNotNull { idx, el ->
            val o = el as? JsonObject ?: return@mapIndexedNotNull null
            val title = str(o, "title")
            val url = str(o, "url")
            val desc = str(o, "description").ifBlank { str(o, "content").take(450) }
            if (url.isBlank()) null
            else RawSearchHit(title, url, desc, "jina", "Jina Search", idx + 1, engineWeight = 1.1)
        }.take(limit)
    }

    val searxng = object : SearchProvider {
        override val id = "searxng"
        override val displayName = "SearXNG"
        override val domesticDirect = false
        override val defaultWeight = 1.2

        override fun search(ctx: ProviderSearchContext, bridge: AiHostBridge, call: CancellableHttpCall): List<RawSearchHit> {
            val base = ctx.baseUrl.trim().trimEnd('/')
            if (base.isEmpty()) {
                throw ProviderException(ProviderFailureKind.BAD_REQUEST, "未配置 SearXNG 实例地址")
            }
            val category = when (ctx.spec.focus) {
                SearchFocus.DOCS, SearchFocus.CODE -> "it"
                SearchFocus.NEWS -> "news"
                SearchFocus.WIKI, SearchFocus.GENERAL -> "general"
            }
            val url = "$base/search?q=${enc(ctx.query)}&format=json&categories=$category"
            val resp = SsrfGuard.getWithRedirects(
                rawUrl = url,
                bridge = bridge,
                call = call,
                headers = mapOf("Accept" to "application/json"),
                enforcePublicAddress = false
            )
            checkHttpError(resp)
            val root = parseJsonObj(resp.body) ?: return emptyList()
            val arr = root["results"] as? JsonArray ?: return emptyList()
            return arr.mapIndexedNotNull { idx, el ->
                val o = el as? JsonObject ?: return@mapIndexedNotNull null
                val title = str(o, "title")
                val link = str(o, "url")
                val content = str(o, "content")
                val eng = str(o, "engine").ifBlank { "SearXNG" }
                if (link.isBlank()) null
                else RawSearchHit(title, link, content, "searxng", "SearXNG($eng)", idx + 1, engineWeight = 1.2)
            }.take(ctx.spec.maxResults)
        }
    }

    /**
     * Jina Reader (`r.jina.ai`) 正文提炼回退：仅对已通过 SSRF 校验的公开 URL 生效。
     */
    fun fetchViaJinaReader(
        publicUrl: String,
        jinaApiKey: String,
        bridge: AiHostBridge,
        call: CancellableHttpCall?
    ): String {
        val safeUri = SsrfGuard.validatePublicUrl(publicUrl)
        val headers = buildMap {
            put("Accept", "text/markdown, text/plain;q=0.9")
            put("X-Return-Format", "markdown")
            if (jinaApiKey.isNotBlank()) put("Authorization", "Bearer $jinaApiKey")
        }
        val resp = SsrfGuard.getWithRedirects(
            rawUrl = "https://r.jina.ai/$safeUri",
            bridge = bridge,
            call = call,
            headers = headers,
            connectTimeoutMs = 5_000,
            readTimeoutMs = 8_500,
            maxBytes = 512 * 1024,
            enforcePublicAddress = false
        )
        checkHttpError(resp)
        return resp.body.trim()
    }

    private fun checkHttpError(resp: SsrfGuard.HttpResponsePayload) {
        when (resp.statusCode) {
            in 200..299 -> return
            401, 403 -> throw ProviderException(ProviderFailureKind.AUTH_ERROR, "HTTP ${resp.statusCode} 鉴权或访问受限")
            429 -> throw ProviderException(ProviderFailureKind.RATE_LIMITED, "HTTP 429 请求频次受限")
            408, 504 -> throw ProviderException(ProviderFailureKind.TIMEOUT, "HTTP ${resp.statusCode} 网关超时")
            else -> throw ProviderException(ProviderFailureKind.NETWORK_ERROR, "HTTP ${resp.statusCode}")
        }
    }

    private fun looksLikeCaptcha(html: String): Boolean {
        val low = html.lowercase(Locale.ROOT)
        return "captcha" in low || "人机验证" in low || "安全验证" in low || "访问异常出错" in low
    }

    private fun parseJsonObj(raw: String): JsonObject? =
        runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()

    private fun str(obj: JsonObject, key: String): String =
        (obj[key] as? JsonPrimitive)?.content?.trim().orEmpty()

    private fun cleanXml(raw: String): String {
        val noCdata = raw.replace("<![CDATA[", "").replace("]]>", "")
        return ReadabilityExtractor.decodeEntities(noCdata.replace(TAG_RE, " "))
            .replace(Regex("""\s+"""), " ")
            .trim()
    }

    private fun cleanHtmlText(raw: String): String =
        ReadabilityExtractor.decodeEntities(raw.replace(TAG_RE, " "))
            .replace(Regex("""\s+"""), " ")
            .trim()

    private fun decodePercentSafe(raw: String): String =
        if ('%' in raw) runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw) else raw

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}
