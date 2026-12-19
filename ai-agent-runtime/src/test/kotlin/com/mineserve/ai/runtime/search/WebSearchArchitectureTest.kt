package com.mineserve.ai.runtime.search

import com.mineserve.ai.api.AiAgentSettings
import com.mineserve.ai.api.AiHostBridge
import com.mineserve.ai.api.AiJobSnapshot
import com.mineserve.ai.api.AiToolDefinition
import com.mineserve.ai.api.AiToolResult
import com.mineserve.ai.api.AiWebSearchDepth
import com.mineserve.ai.api.AiWebSearchProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

class WebSearchArchitectureTest {

    @Test
    fun urlCanonicalizationAndRrfCorroborationBoostMultiEngineResults() {
        val u1 = SearchFusionRanker.canonicalizeUrl("http://www.docs.papermc.io/paper/admin/?utm_source=bing&b=2&a=1#section")
        val u2 = SearchFusionRanker.canonicalizeUrl("https://docs.papermc.io/paper/admin?a=1&b=2&fbclid=xyz")
        assertEquals(u1, u2)
        assertEquals("https://docs.papermc.io/paper/admin?a=1&b=2", u1)

        // 引擎 A 把低相关性推广页排第 1，把官方文档排第 3；引擎 B 与 C 都把官方文档排第 2 -> RRF + 多源印证应让官方文档稳居 [1]
        val hits = listOf(
            RawSearchHit("Paper 广告页", "https://spam.example.com/paper", "Paper 1.21 下载", "engA", "EngineA", 1),
            RawSearchHit("PaperMC Admin Guide", "https://docs.papermc.io/paper/admin?utm_source=a", "Paper 1.21 configuration", "engA", "EngineA", 3),
            RawSearchHit("PaperMC Admin Guide", "https://docs.papermc.io/paper/admin/", "Paper 1.21 configuration and JVM flags", "engB", "EngineB", 2),
            RawSearchHit("PaperMC Admin Guide", "http://www.docs.papermc.io/paper/admin", "Official Paper 1.21 admin reference", "engC", "EngineC", 2)
        )
        val spec = SearchRequestSpec(
            primaryQuery = "Paper 1.21 configuration",
            queries = listOf("Paper 1.21 configuration"),
            focus = SearchFocus.DOCS,
            depth = SearchDepth.BALANCED,
            maxResults = 5,
            includeDomains = emptyList(),
            excludeDomains = emptyList()
        )
        val fused = SearchFusionRanker.fuseAndRank(spec, hits)
        assertEquals(2, fused.size)
        assertEquals(1, fused.first().citationIndex)
        assertEquals("docs.papermc.io", fused.first().domain)
        assertEquals(3, fused.first().corroborationCount)
    }

    @Test
    fun queryPlannerSupportsBatchQueriesFocusAndBilingualTokenization() {
        val spec = SearchQueryPlanner.plan(
            """{"queries":["Paper 1.21 OutOfMemoryError","PaperMC 1.21 JVM flags"],"focus":"docs","depth":"deep","max_results":8,"include_domains":["papermc.io"]}""",
            AiWebSearchDepth.Balanced
        )
        assertEquals(2, spec.queries.size)
        assertEquals(SearchFocus.DOCS, spec.focus)
        assertEquals(SearchDepth.DEEP, spec.depth)
        assertEquals(8, spec.maxResults)
        assertEquals(listOf("papermc.io"), spec.includeDomains)

        val singleSpec = SearchQueryPlanner.plan(
            """{"query":"请问怎么解决 PaperMC 1.21.4 启动报错问题怎么办？"}""",
            AiWebSearchDepth.Balanced
        )
        assertEquals(2, singleSpec.queries.size)
        assertTrue(singleSpec.queries[1].length < singleSpec.queries[0].length)

        val tokens = SearchQueryPlanner.tokenize("FabricSkyBoxes schemaVersion 1.21.4 中文报错")
        assertTrue("fabricskyboxes" in tokens)
        assertTrue("schemaversion" in tokens)
        assertTrue("schema" in tokens)
        assertTrue("1.21.4" in tokens)
        assertTrue("中文" in tokens)
    }

    @Test
    fun readabilityPreservesMarkdownCodeBlocksTablesAndPrunesNavChrome() {
        val html = """
            <html>
              <head><title>Paper Config Reference</title></head>
              <body>
                <nav><a href="/home">Home</a><a href="/blog">Blog</a><a href="/dl">Download</a></nav>
                <main>
                  <h1>Paper Global Config</h1>
                  <p>Configure async chunk loading in <code>paper-global.yml</code> for better TPS.</p>
                  <pre><code class="language-yaml">chunks:
  auto-save-interval: default
  max-concurrent-sends: 2</code></pre>
                  <table>
                    <tr><th>Option</th><th>Default</th></tr>
                    <tr><td>entity-activation</td><td>32</td></tr>
                  </table>
                </main>
                <footer>Copyright 2026</footer>
              </body>
            </html>
        """.trimIndent()

        val extracted = ReadabilityExtractor.extract(html, "https://docs.papermc.io/paper/config")
        assertEquals("Paper Config Reference", extracted.title)
        assertFalse(extracted.isSpaShellSuspected)
        assertTrue(extracted.markdown.contains("# Paper Global Config"))
        assertTrue(extracted.markdown.contains("`paper-global.yml`"))
        assertTrue(extracted.markdown.contains("```yaml"))
        assertTrue(extracted.markdown.contains("max-concurrent-sends: 2"))
        assertTrue(extracted.markdown.contains("| Option | Default |"))
        assertFalse(extracted.markdown.contains("Copyright 2026"))
        assertFalse(extracted.markdown.contains("/blog"))
    }

    @Test
    fun documentChunkerMmrSelectsDiverseRelevantSections() {
        val md = """
            # Overview
            Paper is a high performance Minecraft fork.
            
            ## Memory Settings
            Use Aikar flags with -XX:+UseG1GC and -Xms4G -Xmx4G for Paper 1.21.
            
            ## Memory Settings Duplicate
            Use Aikar flags with -XX:+UseG1GC and -Xms4G -Xmx4G for Paper 1.21.
            
            ## Chunk Tuning
            Adjust view-distance and simulation-distance in server.properties to reduce MSPT.
        """.trimIndent()
        val chunks = DocumentChunker.chunkMarkdown(md, maxChunkChars = 140)
        assertTrue(chunks.size >= 3)
        val ranked = DocumentChunker.rankChunksMmr("Paper 1.21 G1GC memory chunk view-distance", chunks, topK = 2)
        assertEquals(2, ranked.size)
        assertTrue(ranked.any { it.text.contains("UseG1GC") })

        val doc = ExtractedDocument(
            requestedUrl = "https://docs.papermc.io/guide",
            finalUrl = "https://docs.papermc.io/guide",
            title = "Guide",
            contentType = "text/markdown",
            markdown = md
        )
        val focusOutput = DocumentChunker.sliceForToolOutput(doc, maxChars = 1500, focusQuery = "view-distance")
        assertTrue(focusOutput.contains("BM25+MMR"))
        assertTrue(focusOutput.contains("view-distance"))

        // 缓存命中的 search 未命中不应再重复灌入数千字符正文
        val cachedDoc = doc.copy(markdown = "A".repeat(4000), fromCache = true)
        val cachedMiss = DocumentChunker.sliceForToolOutput(cachedDoc, maxChars = 3000, searchKeyword = "11.5.0.0.1170")
        assertTrue(cachedMiss.contains("缓存命中，已省略重复正文"))
        assertTrue("Cached search miss must stay tiny", cachedMiss.length < 360)

        // GitHub Releases 冗长 JSON 在 compactNoisyApiJson 下大幅精简并保留核心版本与直链
        val noisyGithub = """
            [{
              "tag_name": "2.22.0",
              "author": {
                "login": "mdcfe",
                "avatar_url": "https://avatars.githubusercontent.com/u/1",
                "followers_url": "https://api.github.com/users/mdcfe/followers",
                "following_url": "https://api.github.com/users/mdcfe/following",
                "gists_url": "https://api.github.com/users/mdcfe/gists",
                "starred_url": "https://api.github.com/users/mdcfe/starred",
                "subscriptions_url": "https://api.github.com/users/mdcfe/subscriptions",
                "organizations_url": "https://api.github.com/users/mdcfe/orgs",
                "repos_url": "https://api.github.com/users/mdcfe/repos",
                "events_url": "https://api.github.com/users/mdcfe/events",
                "received_events_url": "https://api.github.com/users/mdcfe/received_events"
              },
              "assets": [{
                "name": "EssentialsX-2.22.0.jar",
                "uploader": {"login": "mdcfe", "followers_url": "https://api.github.com/u/1/f"},
                "browser_download_url": "https://github.com/EssentialsX/Essentials/releases/download/2.22.0/EssentialsX-2.22.0.jar"
              }]
            }]
        """.trimIndent()
        val compacted = WebSearchCoordinator.compactNoisyApiJson(noisyGithub)
        assertTrue(compacted.contains("EssentialsX-2.22.0.jar"))
        assertTrue(compacted.contains("browser_download_url"))
        assertFalse(compacted.contains("followers_url"))
        assertFalse(compacted.contains("uploader"))
        assertTrue(compacted.length < noisyGithub.length / 2)
    }

    @Test
    fun commercialSearchParsersAndDeepResearchWithJinaFallbackWork() = runBlocking {
        val bochaJson = """{"data":{"webPages":{"value":[{"name":"Bocha Result","url":"https://example.cn/bocha","summary":"Bocha summary","siteName":"ExampleCN","dateLastCrawled":"2026-08-01T10:00:00Z"}]}}}"""
        val bochaHits = SearchProviders.parseBochaJson(bochaJson, 5)
        assertEquals(1, bochaHits.size)
        assertEquals("Bocha Result", bochaHits.first().title)

        val exaJson = """{"results":[{"title":"Exa Doc","url":"https://docs.example.com/exa","publishedDate":"2026-09-01","highlights":["Exa highlighted excerpt"]}]}"""
        val exaHits = SearchProviders.parseExaJson(exaJson, 5)
        assertEquals(1, exaHits.size)
        assertEquals("Exa highlighted excerpt", exaHits.first().snippet)

        val jinaJson = """{"data":[{"title":"Jina Hit","url":"https://jina.example.com","description":"Jina desc"}]}"""
        val jinaHits = SearchProviders.parseJinaSearchJson(jinaJson, 5)
        assertEquals(1, jinaHits.size)

        // 测试 depth=deep 自动抓包 + SPA 空壳触发 r.jina.ai 回退
        WebSearchCoordinator.resetForTest()
        try {
            val stubBridge = object : AiHostBridge {
                override fun toolDefinitions() = emptyList<AiToolDefinition>()
                override suspend fun executeLocalTool(name: String, argumentsJson: String) = AiToolResult("")
                override fun jobProgress(jobId: String, tailLines: Int): AiJobSnapshot? = null
                override fun serverFileExists(relPath: String, serverName: String?) = false
                override fun buildEnvironmentSnapshot() = ""
                override fun logDebug(tag: String, message: String) {}
                override fun readAttachmentImageBase64(localPath: String, maxDimensionPx: Int): Pair<String, String>? = null
                override suspend fun executeUiAction(action: String, argumentsJson: String) = AiToolResult("")
                override fun getCurrentScreenSummary() = ""
                override fun openHttpConnection(url: String): HttpURLConnection = when {
                    url.contains("uapis.cn") -> stubConn(
                        url, 200, "application/json",
                        """{"results":[{"title":"Paper 1.21 Deep Guide","url":"https://docs.example.com/paper-deep","snippet":"Paper 1.21 deep tuning guide"}]}"""
                    )
                    url == "https://docs.example.com/paper-deep" -> stubConn(
                        url, 200, "text/html",
                        """<html><head><title>Paper Deep</title></head><body><div id="__next"></div></body></html>"""
                    )
                    url == "https://r.jina.ai/https://docs.example.com/paper-deep" -> stubConn(
                        url, 200, "text/markdown",
                        "# Paper 1.21 Deep Tuning\n\nSet `simulation-distance=6` and enable Paper 1.21 async chunk IO for smooth TPS."
                    )
                    else -> stubConn(url, 504, "text/plain", "timeout")
                }
            }

            val deepRes = WebSearchCoordinator.executeSearch(
                argumentsJson = """{"query":"Paper 1.21 tuning","depth":"deep"}""",
                settings = AiAgentSettings(
                    webSearchEnabled = true,
                    webSearchProvider = AiWebSearchProvider.BuiltIn,
                    webSearchReaderFallback = true
                ),
                apiKey = "",
                bridge = stubBridge
            )
            assertFalse(deepRes.isError)
            assertTrue(deepRes.text.contains("正文提炼"))
            assertTrue(deepRes.text.contains("simulation-distance=6"))
            assertTrue(deepRes.text.contains("[1]"))
        } finally {
            WebSearchCoordinator.resetForTest()
        }
    }

    private fun stubConn(url: String, code: Int, ct: String, body: String): HttpURLConnection =
        object : HttpURLConnection(URL(url)) {
            private val out = ByteArrayOutputStream()
            override fun connect() {}
            override fun disconnect() {}
            override fun usingProxy() = false
            override fun getResponseCode() = code
            override fun getContentType() = ct
            override fun getOutputStream(): OutputStream = out
            override fun getInputStream(): InputStream = ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
            override fun getErrorStream(): InputStream = ByteArrayInputStream(body.toByteArray(Charsets.UTF_8))
        }
}
