package com.mineserve.mobile.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DonateRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun validJson(version: Int = 1, msg: String = "感谢支持 Minexa"): String = """
        {
          "schemaVersion": 1,
          "version": $version,
          "updatedAt": "2026-12-05T03:45:00.000Z",
          "enabled": true,
          "authorMessage": "$msg",
          "wechat": { "enabled": true, "url": "wxp://f2f04KccKUDzUKecjJ9Sq2INvfq8lRiXeZsMOo" },
          "alipay": { "enabled": true, "url": "https://qr.alipay.com/fkx19816n1hgibs4ckzg3bb" }
        }
    """.trimIndent()

    @Test
    fun validatorRejectsMaliciousAndMalformedPayloads() {
        val badPayloads = listOf(
            "",
            "<html>502 Bad Gateway</html>",
            """{"schemaVersion":2,"version":1,"enabled":true,"authorMessage":"hi","wechat":{"enabled":true,"url":"wxp://f2f01234567890"},"alipay":{"enabled":false,"url":""}}""",
            """{"schemaVersion":1,"version":0,"enabled":true,"authorMessage":"hi","wechat":{"enabled":true,"url":"wxp://f2f01234567890"},"alipay":{"enabled":false,"url":""}}""",
            """{"schemaVersion":1,"version":1,"enabled":true,"authorMessage":"<script>alert(1)</script>","wechat":{"enabled":true,"url":"wxp://f2f01234567890"},"alipay":{"enabled":false,"url":""}}""",
            """{"schemaVersion":1,"version":1,"enabled":true,"authorMessage":"hi","wechat":{"enabled":true,"url":"https://evil.com/pay"},"alipay":{"enabled":false,"url":""}}""",
            """{"schemaVersion":1,"version":1,"enabled":true,"authorMessage":"hi","wechat":{"enabled":false,"url":""},"alipay":{"enabled":true,"url":"http://qr.alipay.com/fkx123"}}""",
            """{"schemaVersion":1,"version":1,"enabled":true,"authorMessage":"hi","wechat":{"enabled":false,"url":""},"alipay":{"enabled":true,"url":"https://evil.com/fkx123"}}""",
            """{"schemaVersion":1,"version":1,"enabled":true,"authorMessage":"hi","wechat":{"enabled":false,"url":""},"alipay":{"enabled":false,"url":""}}"""
        )

        for (raw in badPayloads) {
            val res = DonateConfigValidator.parseAndValidate(raw)
            assertTrue("Expected invalid for $raw", res is DonateConfigValidator.ValidationResult.Invalid)
        }
    }

    @Test
    fun primarySuccessCachesAndReturnsCloudflareSource() = runTest {
        val cacheFile = File(tmp.root, "donate_cache.json")
        val repo = DonateRepository(
            cacheFile = cacheFile,
            fetcher = { url ->
                assertEquals(DonateRepository.PRIMARY_URL, url)
                validJson(version = 2)
            },
            retryDelayMs = 0L
        )

        val result = repo.fetchLatest()
        assertNotNull(result.config)
        assertEquals(2, result.config?.version)
        assertEquals(DonateConfigSource.CLOUDFLARE_PRIMARY, result.source)
        assertFalse(result.fromCacheFallback)
        assertEquals(2, repo.readCached()?.version)
    }

    @Test
    fun primaryRetriesBeforeFailover() = runTest {
        val cacheFile = File(tmp.root, "donate_cache.json")
        var cfCalls = 0
        val repo = DonateRepository(
            cacheFile = cacheFile,
            fetcher = { url ->
                if (url == DonateRepository.PRIMARY_URL) {
                    cfCalls++
                    if (cfCalls == 1) throw IllegalStateException("transient timeout")
                    validJson(version = 3)
                } else {
                    error("Should not hit fallback when retry succeeds")
                }
            },
            primaryRetries = 2,
            retryDelayMs = 0L
        )

        val result = repo.fetchLatest()
        assertEquals(2, cfCalls)
        assertEquals(DonateConfigSource.CLOUDFLARE_PRIMARY, result.source)
        assertEquals(3, result.config?.version)
    }

    @Test
    fun failoverToGithubWhenCloudflareAndFirstMirrorFail() = runTest {
        val cacheFile = File(tmp.root, "donate_cache.json")
        val repo = DonateRepository(
            cacheFile = cacheFile,
            fetcher = { url ->
                when {
                    url == DonateRepository.PRIMARY_URL -> "<html>Cloudflare 522</html>"
                    url.contains("cdn.jsdelivr.net") -> throw IllegalStateException("CDN timeout")
                    url.contains("raw.githubusercontent.com") -> validJson(version = 4, msg = "GitHub备用源")
                    else -> error("Unexpected url: $url")
                }
            },
            primaryRetries = 2,
            retryDelayMs = 0L
        )

        val result = repo.fetchLatest()
        assertEquals(DonateConfigSource.GITHUB_FALLBACK, result.source)
        assertEquals(4, result.config?.version)
        assertEquals("GitHub备用源", result.config?.authorMessage)
        assertFalse(result.fromCacheFallback)
        assertEquals(4, repo.readCached()?.version)
    }

    @Test
    fun fallsBackToCacheWhenAllRemoteFailAndPreservesValidCache() = runTest {
        val cacheFile = File(tmp.root, "donate_cache.json")
        cacheFile.writeText(validJson(version = 5, msg = "上次有效配置"), Charsets.UTF_8)

        val repo = DonateRepository(
            cacheFile = cacheFile,
            fetcher = { url ->
                // Return tampered malicious URL from one endpoint and network failure from others
                if (url == DonateRepository.PRIMARY_URL) {
                    """{"schemaVersion":1,"version":99,"enabled":true,"authorMessage":"hacked","wechat":{"enabled":true,"url":"https://evil.com/steal"},"alipay":{"enabled":false,"url":""}}"""
                } else {
                    throw IllegalStateException("offline")
                }
            },
            primaryRetries = 1,
            retryDelayMs = 0L
        )

        val result = repo.fetchLatest()
        assertEquals(DonateConfigSource.LOCAL_CACHE, result.source)
        assertTrue(result.fromCacheFallback)
        assertEquals(5, result.config?.version)
        assertEquals("上次有效配置", result.config?.authorMessage)
        // Ensure cache was NOT overwritten by invalid payload
        assertEquals(5, repo.readCached()?.version)
    }

    @Test
    fun returnsNullWithAttemptsWhenAllFailAndNoCache() = runTest {
        val cacheFile = File(tmp.root, "donate_cache.json")
        val repo = DonateRepository(
            cacheFile = cacheFile,
            fetcher = { throw IllegalStateException("network unreachable") },
            primaryRetries = 1,
            retryDelayMs = 0L
        )

        val result = repo.fetchLatest()
        assertNull(result.config)
        assertNull(result.source)
        assertFalse(result.fromCacheFallback)
        assertTrue(result.attempts.size >= 4)
        assertTrue(result.attempts.all { !it.ok })
    }
}
