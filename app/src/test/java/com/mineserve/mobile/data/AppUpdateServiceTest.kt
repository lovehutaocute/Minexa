package com.mineserve.mobile.data

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「检测更新」单元测试：覆盖 JSON 边界、版本号比较、多源并发竞速、
 * 慢端点零拖累、防代理旧缓存掩盖新版，以及 Releases Atom 兜底解析。
 */
class AppUpdateServiceTest {

    /** 真实响应片段：发布说明留空 → body 为 null，且夹杂大量未建模字段。 */
    private val emptyBodyRelease = """
        {
          "url": "https://api.github.com/repos/lovehutaocute/Minexa/releases/1",
          "html_url": "https://github.com/lovehutaocute/Minexa/releases/tag/v1.2.6",
          "tag_name": "v1.2.6",
          "name": "Minexa 1.2.6",
          "body": null,
          "draft": false,
          "prerelease": false,
          "zipball_url": "https://api.github.com/repos/lovehutaocute/Minexa/zipball/v1.2.6",
          "assets": [
            {
              "name": "MineServeMobile-arm64-v8a-release.apk",
              "browser_download_url": "https://github.com/lovehutaocute/Minexa/releases/download/v1.2.6/MineServeMobile-arm64-v8a-release.apk",
              "size": 14700000,
              "content_type": "application/vnd.android.package-archive"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun emptyReleaseBodyParsesAsBlankInsteadOfFailing() {
        val release = AppUpdateService.decodeRelease(emptyBodyRelease)

        assertEquals("v1.2.6", release.tag_name)
        assertEquals("", release.body?.trim().orEmpty())
        assertEquals(1, release.assets.size)
        assertEquals("MineServeMobile-arm64-v8a-release.apk", release.assets.first().name)
    }

    @Test
    fun keepsBodyWhenPresent() {
        val release = AppUpdateService.decodeRelease(
            """{"tag_name":"v1.2.7","body":"  修复检测更新失败  ","assets":[]}"""
        )

        assertEquals("修复检测更新失败", release.body?.trim())
    }

    /** 上游把整个字段写成 null 时，应回退到默认值而不是让解析崩溃。 */
    @Test
    fun nullFieldsFallBackToDefaults() {
        val release = AppUpdateService.decodeRelease(
            """{"tag_name":null,"body":null,"assets":null}"""
        )

        assertEquals("", release.tag_name)
        assertEquals("", release.body?.trim().orEmpty())
        assertTrue(release.assets.isEmpty())
    }

    /** 缺少键（旧式精简响应）同样应走默认值。 */
    @Test
    fun missingKeysFallBackToDefaults() {
        val release = AppUpdateService.decodeRelease("{}")

        assertEquals("", release.tag_name)
        assertEquals("", release.body?.trim().orEmpty())
        assertTrue(release.assets.isEmpty())
    }

    /**
     * 版本号按数字段比较。
     * 注意 1.2.6 是 1.2.16 之后的重新编号版本，纯字符串比较会把两者判反。
     */
    @Test
    fun comparesVersionsByNumericSegment() {
        assertTrue(AppUpdateService.compare("1.2.16", "1.2.6") > 0)
        assertTrue(AppUpdateService.compare("1.2.10", "1.2.9") > 0)
        assertTrue(AppUpdateService.compare("26.2", "1.21.11") > 0)
        assertEquals(0, AppUpdateService.compare("v1.2.6", "1.2.6"))
        assertEquals(0, AppUpdateService.compare("V1.2.6", "1.2.6"))
        assertEquals(0, AppUpdateService.compare("1.2.6", "1.2.6"))
        assertTrue(AppUpdateService.compare("1.2.7", "1.2.6") > 0)
        assertTrue(AppUpdateService.compare("1.6.0", "1.6.0-rc1") > 0)
        assertTrue(AppUpdateService.compare("1.5.10-beta.1", "1.5.9") > 0)
    }

    @Test
    fun prefersMinexaApkAndUsesHtmlUrl() {
        val dto = ReleaseDto(
            tag_name = "v1.6.0",
            html_url = "https://github.com/lovehutaocute/Mineoxa/releases/tag/v1.6.0",
            body = "更新内容",
            assets = listOf(
                AssetDto("Minexa-universal.apk", "https://example.com/universal.apk"),
                AssetDto("Minexa-arm64-v8a-release.apk", "https://example.com/Minexa-arm64-v8a-release.apk")
            )
        )
        val release = AppUpdateService.toAppRelease(dto)

        assertNotNull(release)
        assertEquals("1.6.0", release!!.tag)
        assertEquals("https://github.com/lovehutaocute/Mineoxa/releases/tag/v1.6.0", release.releaseUrl)
        assertTrue(release.apkUrls.any { it.endsWith("Minexa-arm64-v8a-release.apk") })
    }

    @Test
    fun rejectsDraftPrereleaseOrAssetlessDto() {
        val baseAsset = listOf(AssetDto("Minexa-arm64-v8a-release.apk", "https://example.com/a.apk"))
        assertNull(AppUpdateService.toAppRelease(ReleaseDto(tag_name = "v1.6.0", draft = true, assets = baseAsset)))
        assertNull(AppUpdateService.toAppRelease(ReleaseDto(tag_name = "v1.6.0-rc1", prerelease = true, assets = baseAsset)))
        assertNull(AppUpdateService.toAppRelease(ReleaseDto(tag_name = "v1.6.0", assets = emptyList())))
        assertNull(AppUpdateService.toAppRelease(ReleaseDto(tag_name = "", assets = baseAsset)))
    }

    @Test
    fun decodesAtomFeedSkippingPrereleasesAndPickingHighestStableVersion() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <id>tag:github.com,2008:Repository/12345/v1.6.1-rc1</id>
                <link rel="alternate" type="text/html" href="https://github.com/lovehutaocute/Mineoxa/releases/tag/v1.6.1-rc1"/>
                <title>v1.6.1-rc1</title>
                <content type="html">&lt;p&gt;预发布测试&lt;/p&gt;</content>
              </entry>
              <entry>
                <id>tag:github.com,2008:Repository/12345/v1.5.9</id>
                <link rel="alternate" type="text/html" href="https://github.com/lovehutaocute/Mineoxa/releases/tag/v1.5.9"/>
                <title>v1.5.9</title>
                <content type="html">&lt;p&gt;旧版本&lt;/p&gt;</content>
              </entry>
              <entry>
                <id>tag:github.com,2008:Repository/12345/v1.6.0</id>
                <link rel="alternate" type="text/html" href="https://github.com/lovehutaocute/Mineoxa/releases/tag/v1.6.0"/>
                <title>v1.6.0</title>
                <content type="html">&lt;ul&gt;&lt;li&gt;优化更新检测&lt;/li&gt;&lt;li&gt;美化界面&lt;/li&gt;&lt;/ul&gt;</content>
              </entry>
            </feed>
        """.trimIndent()

        val release = AppUpdateService.decodeAtomRelease(xml)

        assertNotNull(release)
        assertEquals("1.6.0", release!!.tag)
        assertEquals("https://github.com/lovehutaocute/Mineoxa/releases/tag/v1.6.0", release.releaseUrl)
        assertTrue(release.notes.contains("优化更新检测"))
        assertTrue(release.notes.contains("美化界面"))
        assertTrue(release.apkUrls.any { it.contains("releases/download/v1.6.0/Mineoxa-arm64-v8a-release.apk") })
    }

    /**
     * 核心回归：最快有效源返回后必须立即返回结果，绝不能像原先 coroutineScope 那样
     * 等待另一个挂起/超时的慢端点（原线上 6~14 秒延迟根因）。
     */
    @Test
    fun fastWinnerReturnsImmediatelyWithoutWaitingForHangingSource() = runBlocking {
        val slowCancelled = CountDownLatch(1)

        val fastSource = ReleaseSource("fast-api", authoritative = true, richMetadata = true) {
            Thread.sleep(50L)
            AppRelease("1.6.0", "新特性", listOf("https://example.com/1.6.0.apk"), "https://example.com/tag/v1.6.0")
        }
        val hangingSource = ReleaseSource("hanging-proxy", authoritative = false, richMetadata = true) { call ->
            val deadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline) {
                if (call.isCancelled) {
                    slowCancelled.countDown()
                    throw IllegalStateException("cancelled")
                }
                Thread.sleep(15L)
            }
            null
        }

        val startMs = System.currentTimeMillis()
        val result = AppUpdateService.latestFromSources(
            currentVersion = "1.5.9",
            sources = listOf(fastSource, hangingSource),
            overallTimeoutMs = 5_000L
        )
        val elapsedMs = System.currentTimeMillis() - startMs

        assertNotNull(result)
        assertEquals("1.6.0", result!!.tag)
        assertTrue("应在最快源完成后立刻返回，实际耗时 ${elapsedMs}ms", elapsedMs < 1_000L)
        assertTrue("胜出后应主动取消慢端点", slowCancelled.await(500L, TimeUnit.MILLISECONDS))
    }

    /**
     * 防代理陈旧缓存掩盖新版：代理源先返回旧版本（<= 当前版本）时，
     * 不得立刻判为「已是最新」而取消直连权威源。
     */
    @Test
    fun staleProxyDoesNotHideNewerVersionFromAuthoritativeSource() = runBlocking {
        val staleProxy = ReleaseSource("stale-proxy", authoritative = false, richMetadata = true) {
            AppRelease("1.5.9", "old", listOf("https://example.com/1.5.9.apk"), "https://example.com/tag/v1.5.9")
        }
        val freshDirect = ReleaseSource("fresh-direct", authoritative = true, richMetadata = true) {
            Thread.sleep(120L)
            AppRelease("1.6.0", "new", listOf("https://example.com/1.6.0.apk"), "https://example.com/tag/v1.6.0")
        }

        val result = AppUpdateService.latestFromSources(
            currentVersion = "1.5.9",
            sources = listOf(staleProxy, freshDirect),
            overallTimeoutMs = 3_000L,
            freshnessGraceMs = 1_500L
        )

        assertNotNull("权威源返回的新版本不应被陈旧代理缓存掩盖", result)
        assertEquals("1.6.0", result!!.tag)
    }

    /**
     * 代理返回残缺/非法响应时必须视为失败，不得中断其它健康源。
     */
    @Test
    fun invalidProxyPayloadDoesNotAbortHealthyFallback() = runBlocking {
        val brokenProxy = ReleaseSource("broken-proxy", authoritative = false, richMetadata = true) {
            AppUpdateService.toAppRelease(AppUpdateService.decodeRelease("""{"message":"API rate limit exceeded"}"""))
        }
        val atomFallback = ReleaseSource("atom-fallback", authoritative = false, richMetadata = false) {
            Thread.sleep(60L)
            AppRelease("1.6.0", "from atom", listOf("https://example.com/1.6.0.apk"), "https://example.com/tag/v1.6.0")
        }

        val result = AppUpdateService.latestFromSources(
            currentVersion = "1.5.9",
            sources = listOf(brokenProxy, atomFallback),
            overallTimeoutMs = 3_000L,
            richUpgradeGraceMs = 200L
        )

        assertNotNull(result)
        assertEquals("1.6.0", result!!.tag)
        assertEquals("from atom", result.notes)
    }

    /**
     * Atom 先发现新版本而 API 挂起时，仅等待极短补全窗口后即刻交付，避免拖慢提示。
     */
    @Test
    fun atomNewerReleaseReturnsAfterShortRichGraceWindow() = runBlocking {
        val atomSource = ReleaseSource("atom-fast", authoritative = false, richMetadata = false) {
            AppRelease("1.6.0", "atom notes", listOf("https://example.com/1.6.0.apk"), "https://example.com/tag/v1.6.0")
        }
        val slowApi = ReleaseSource("api-slow", authoritative = true, richMetadata = true) { call ->
            val end = System.currentTimeMillis() + 4_000L
            while (System.currentTimeMillis() < end && !call.isCancelled) {
                Thread.sleep(20L)
            }
            null
        }

        val startMs = System.currentTimeMillis()
        val result = AppUpdateService.latestFromSources(
            currentVersion = "1.5.9",
            sources = listOf(atomSource, slowApi),
            overallTimeoutMs = 4_000L,
            richUpgradeGraceMs = 150L
        )
        val elapsedMs = System.currentTimeMillis() - startMs

        assertNotNull(result)
        assertEquals("1.6.0", result!!.tag)
        assertTrue("Atom 胜出后不应死等慢 API，实际耗时 ${elapsedMs}ms", elapsedMs < 1_000L)
    }

    /**
     * 新 Release 已创建但 APK 尚未上传完成时，API 会抛出 ReleaseMissingAssetException；
     * 即使 Atom 先拼接了假定下载链接，也不得把尚未就绪的 Release 误报为可下载更新。
     */
    @Test
    fun atomDoesNotBypassMissingApkReportedByAuthoritativeApi() = runBlocking {
        val atomSource = ReleaseSource("atom-early", authoritative = false, richMetadata = false) {
            AppRelease("1.6.0", "notes", listOf("https://example.com/1.6.0.apk"), "https://example.com/tag/v1.6.0")
        }
        val apiNoAsset = ReleaseSource("api-direct", authoritative = true, richMetadata = true) {
            Thread.sleep(80L)
            throw ReleaseMissingAssetException("1.6.0")
        }

        val result = AppUpdateService.latestFromSources(
            currentVersion = "1.5.9",
            sources = listOf(atomSource, apiNoAsset),
            overallTimeoutMs = 3_000L,
            richUpgradeGraceMs = 400L
        )

        assertNull("API 明确确认该版本无 APK 资产时，不得回退采纳 Atom 的推测链接", result)
    }

    /**
     * 非权威源（如直连或代理 Atom）先返回旧版本时，不得抢先中止仍在请求中的权威 API 源。
     */
    @Test
    fun nonAuthoritativeAtomUpToDateDoesNotAbortAuthoritativeApi() = runBlocking {
        val atomStale = ReleaseSource("atom-direct", authoritative = false, richMetadata = false) {
            AppRelease("1.5.9", "old", listOf("https://example.com/1.5.9.apk"), "https://example.com/tag/v1.5.9")
        }
        val apiFresh = ReleaseSource("api-direct", authoritative = true, richMetadata = true) {
            Thread.sleep(100L)
            AppRelease("1.6.0", "new", listOf("https://example.com/1.6.0.apk"), "https://example.com/tag/v1.6.0")
        }

        val result = AppUpdateService.latestFromSources(
            currentVersion = "1.5.9",
            sources = listOf(atomStale, apiFresh),
            overallTimeoutMs = 3_000L,
            freshnessGraceMs = 1_500L
        )

        assertNotNull(result)
        assertEquals("1.6.0", result!!.tag)
    }

    @Test
    fun signaturesMatchTightensMultiSignerWhilePreservingV3Rotation() {
        val installedSingle = AppUpdateService.SignatureSet(setOf("certA"), hasMultipleSigners = false)
        assertTrue(
            AppUpdateService.signaturesMatch(
                installedSingle,
                AppUpdateService.SignatureSet(setOf("certA"), hasMultipleSigners = false)
            )
        )
        // v3 合法密钥轮转：单签名谱系包含旧证书 + 新证书
        assertTrue(
            AppUpdateService.signaturesMatch(
                installedSingle,
                AppUpdateService.SignatureSet(setOf("certA", "certB"), hasMultipleSigners = false)
            )
        )
        // 多签名包混入额外证书：必须拒绝
        assertFalse(
            AppUpdateService.signaturesMatch(
                installedSingle,
                AppUpdateService.SignatureSet(setOf("certA", "certEvil"), hasMultipleSigners = true)
            )
        )
        // 已安装包为多签名时，候选包只匹配其中一张证书：必须拒绝
        val installedMulti = AppUpdateService.SignatureSet(setOf("certA", "certB"), hasMultipleSigners = true)
        assertFalse(
            AppUpdateService.signaturesMatch(
                installedMulti,
                AppUpdateService.SignatureSet(setOf("certA"), hasMultipleSigners = false)
            )
        )
        assertTrue(
            AppUpdateService.signaturesMatch(
                installedMulti,
                AppUpdateService.SignatureSet(setOf("certA", "certB"), hasMultipleSigners = true)
            )
        )
    }

    @Test
    fun raceMirrorProbesRanksByThroughputAndCancelsSlowMirror() = runBlocking {
        DownloadSourceHealth.resetForTest()
        val hungCancelled = AtomicBoolean(false)
        val urls = listOf(
            "https://dead.example/app.apk",
            "https://slow.example/app.apk",
            "https://fast.example/app.apk",
            "https://hung.example/app.apk"
        )
        val startMs = System.currentTimeMillis()
        val winners = AppUpdateService.raceMirrorProbes(urls) { url, call ->
            when {
                url.contains("dead.") -> null
                url.contains("slow.") -> {
                    Thread.sleep(100)
                    AppUpdateService.MirrorProbeResult(url, bytesRead = 16 * 1024, elapsedMs = 200)
                }
                url.contains("fast.") -> {
                    Thread.sleep(60)
                    AppUpdateService.MirrorProbeResult(url, bytesRead = 64 * 1024, elapsedMs = 60)
                }
                else -> {
                    val deadline = System.currentTimeMillis() + 5_000
                    try {
                        while (System.currentTimeMillis() < deadline && !call.isCancelled) {
                            Thread.sleep(20)
                        }
                    } finally {
                        if (call.isCancelled) hungCancelled.set(true)
                    }
                    null
                }
            }
        }
        val elapsedMs = System.currentTimeMillis() - startMs

        assertTrue("Expected fast winner first, got: $winners", winners.firstOrNull()?.url?.contains("fast.") == true)
        assertTrue("Expected slow mirror as runner-up", winners.getOrNull(1)?.url?.contains("slow.") == true)
        assertTrue("Race should finish promptly without waiting for hung mirror (took ${elapsedMs}ms)", elapsedMs < 2_500L)
        Thread.sleep(60)
        assertTrue("Hung mirror probe must be cancelled", hungCancelled.get())
        val rankedAfterFailure = DownloadSourceHealth.rank(listOf("https://dead.example/app.apk", "https://fast.example/app.apk"))
        assertEquals("https://fast.example/app.apk", rankedAfterFailure.first())
    }
}
