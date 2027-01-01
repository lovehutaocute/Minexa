package com.mineserve.mobile.ai

import com.mineserve.ai.api.AiChatMessage
import com.mineserve.ai.api.AiExecutionPhase
import com.mineserve.ai.api.AiExecutionState
import com.mineserve.ai.api.AiMessageRole
import com.mineserve.ai.api.AiPermissionMode
import com.mineserve.ai.api.AiReasoningEffort
import com.mineserve.ai.api.AiSession
import com.mineserve.ai.api.AiToolCallRecord
import com.mineserve.ai.api.AiToolCallStatus
import com.mineserve.ai.api.AiWebSearchProvider
import com.mineserve.mobile.data.DownloadMirror
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.Locale
import javax.crypto.spec.SecretKeySpec

class AiHostInstallerAndVaultTest {

    @Test
    fun credentialVaultEncryptsAtRestAndMasksSecrets() {
        val dir = Files.createTempDirectory("ai-vault-test").toFile()
        try {
            val file = File(dir, "credentials.enc.json")
            val fixedKey = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
            val vault = AiCredentialVault(file, object : AiCredentialVault.KeyProvider {
                override fun getOrCreateKey() = fixedKey
            })

            val secret = "sk-live-secret-1234567890abcdef"
            vault.putSecret("profile:p1", secret)

            val rawOnDisk = file.readText(Charsets.UTF_8)
            assertFalse("Plaintext API key must never appear on disk", rawOnDisk.contains(secret))
            assertEquals(secret, vault.getSecret("profile:p1"))
            assertTrue(vault.hasSecret("profile:p1"))
            val masked = vault.maskedSecret("profile:p1")
            assertTrue(masked.startsWith("sk-l") && masked.endsWith("cdef") && !masked.contains("1234567890"))

            vault.deleteSecret("profile:p1")
            assertFalse(vault.hasSecret("profile:p1"))
            assertEquals("", vault.getSecret("profile:p1"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun registryConfigUsesMergedMinexaAiRegistryPath() {
        val sources = AiRegistryConfig.manifestSources(DownloadMirror.Auto)
        assertTrue(sources.isNotEmpty())
        assertTrue(sources.all { it.url.contains("lovehutaocute/Mineoxa") && it.url.contains("/ai-registry/manifest.json") })
        assertTrue(
            "manifestSources must prefer raw.githubusercontent.com first to avoid jsDelivr 12h cache",
            sources.first().url.startsWith("https://raw.githubusercontent.com/")
        )
        assertTrue(
            "manifestSources must keep jsDelivr as fallback",
            sources.any { it.url.startsWith("https://cdn.jsdelivr.net/") }
        )

        val mirrorSources = AiRegistryConfig.manifestSources(DownloadMirror.GhProxy)
        assertTrue(mirrorSources.first().url.startsWith("https://raw.githubusercontent.com/"))

        val artifactInput = listOf(
            "https://raw.githubusercontent.com/lovehutaocute/Mineoxa/master/ai-registry/releases/v1.4.7/ai-agent-runtime.dex",
            "https://cdn.jsdelivr.net/gh/lovehutaocute/Mineoxa@master/ai-registry/releases/v1.4.7/ai-agent-runtime.dex",
            "https://fastly.jsdelivr.net/gh/lovehutaocute/Mineoxa@master/ai-registry/releases/v1.4.7/ai-agent-runtime.dex"
        )
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
            val cnArtifactSources = AiRegistryConfig.artifactSources(artifactInput, DownloadMirror.Auto)
            assertTrue(
                "artifactSources under Chinese locale must prefer jsDelivr first",
                cnArtifactSources.first().url.startsWith("https://cdn.jsdelivr.net/")
            )

            Locale.setDefault(Locale.US)
            val usArtifactSources = AiRegistryConfig.artifactSources(artifactInput, DownloadMirror.Auto)
            assertTrue(
                "artifactSources under non-Chinese locale must prefer raw.githubusercontent.com first",
                usArtifactSources.first().url.startsWith("https://raw.githubusercontent.com/")
            )
        } finally {
            Locale.setDefault(originalLocale)
        }

        val custom = AiRegistryConfig.manifestSources(DownloadMirror.Auto, "https://example.com/custom-manifest.json")
        assertEquals(1, custom.size)
        assertEquals("https://example.com/custom-manifest.json", custom.first().url)
    }

    @Test
    fun proguardRulesCoverAllRuntimeDexHostTypes() {
        val releasesDir = listOf(
            File("../ai-registry/releases"),
            File("ai-registry/releases")
        ).firstOrNull { it.isDirectory }
            ?: error("Cannot locate ai-registry/releases directory")
        val latestDex = releasesDir.listFiles()
            .orEmpty()
            .filter { it.isDirectory }
            .sortedByDescending { it.name.removePrefix("v").split('.').map { p -> p.toIntOrNull() ?: 0 }.let { v ->
                (v.getOrElse(0) { 0 } * 1_000_000) + (v.getOrElse(1) { 0 } * 1_000) + v.getOrElse(2) { 0 }
            } }
            .map { File(it, "ai-agent-runtime.dex") }
            .firstOrNull { it.isFile }
            ?: error("Cannot locate any ai-agent-runtime.dex under ${releasesDir.path}")

        val proguardFile = listOf(
            File("proguard-rules.pro"),
            File("app/proguard-rules.pro")
        ).firstOrNull { it.isFile }
            ?: error("Cannot locate app/proguard-rules.pro")
        val keepPatterns = Regex("""^\s*-keep(?:\s+class|classmembers\s+class)\s+([A-Za-z0-9_.$*]+)""", RegexOption.MULTILINE)
            .findAll(proguardFile.readText(Charsets.UTF_8))
            .map { it.groupValues[1] }
            .toList()
        fun isKept(className: String): Boolean = keepPatterns.any { pat ->
            when {
                pat.endsWith(".**") -> className.startsWith(pat.removeSuffix("**"))
                pat.endsWith("*") -> className.startsWith(pat.removeSuffix("*"))
                else -> className == pat
            }
        }

        val dexBytes = latestDex.readBytes()
        val buf = java.nio.ByteBuffer.wrap(dexBytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val stringIdsSize = buf.getInt(56)
        val stringIdsOff = buf.getInt(60)
        val typeIdsSize = buf.getInt(64)
        val typeIdsOff = buf.getInt(68)
        fun readUleb128End(pos: Int): Int {
            var p = pos
            while ((dexBytes[p].toInt() and 0x80) != 0) p++
            return p + 1
        }
        val strings = Array(stringIdsSize) { i ->
            val off = buf.getInt(stringIdsOff + i * 4)
            val start = readUleb128End(off)
            var end = start
            while (dexBytes[end] != 0.toByte()) end++
            String(dexBytes, start, end - start, Charsets.UTF_8)
        }
        val missing = sortedSetOf<String>()
        for (i in 0 until typeIdsSize) {
            val desc = strings[buf.getInt(typeIdsOff + i * 4)]
            if (desc.startsWith("Lkotlin/") || desc.startsWith("Lkotlinx/") || desc.startsWith("Lcom/mineserve/ai/api/")) {
                val cls = desc.removePrefix("L").removeSuffix(";").replace('/', '.')
                if (!isKept(cls)) missing += cls
            }
        }
        assertTrue(
            "Missing R8 -keep rules for host types referenced by ${latestDex.path}: $missing",
            missing.isEmpty()
        )
    }

    @Test
    fun installerValidatesDexMagicSha256AndEnforcesReadOnly() = runBlocking {
        val dir = Files.createTempDirectory("ai-inst-test").toFile()
        try {
            val installer = AiComponentInstaller(dir, appVersionCode = 70)

            // 假 HTML 错误页必须被拒绝
            val badHtml = "<html>404 Not Found</html>".toByteArray()
            val badRes = installer.importLocalDex(ByteArrayInputStream(badHtml))
            assertTrue(badRes.isFailure)
            assertFalse(installer.runtimeDexFile.exists())

            // 合法 DEX 魔数测试导入并检查只读权限
            val fakeDex = ByteArray(256).apply {
                "dex\n039\u0000".toByteArray(Charsets.US_ASCII).copyInto(this)
            }
            val okRes = installer.importLocalDex(ByteArrayInputStream(fakeDex), versionLabel = "1.0.0-test")
            assertTrue(okRes.isSuccess)
            assertTrue(installer.runtimeDexFile.isFile)
            assertFalse("DEX must be read-only for Android 14+ DCL compliance", installer.runtimeDexFile.canWrite())

            val expectedSha = AiComponentInstaller.computeSha256(installer.runtimeDexFile)
            assertNull(installer.validateDexFile(installer.runtimeDexFile, expectedSha))
            assertNotNull(installer.validateDexFile(installer.runtimeDexFile, "0".repeat(64)))

            installer.uninstallComponents()
            assertFalse(installer.runtimeDexFile.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun buildTestManifestBody(ver: String, code: Int, sha: String = "a".repeat(64)): String = """
        {
          "schemaVersion": 1,
          "runtime": {"versionName": "$ver", "versionCode": $code, "abiVersion": 4, "minAppVersionCode": 1, "size": 256, "sha256": "$sha", "urls": ["https://example.com/$ver.dex"]},
          "toolPack": {"version": "$ver", "size": 64, "sha256": "$sha", "urls": ["https://example.com/$ver.json"]}
        }
    """.trimIndent()

    private fun startMockManifestServer(ss: java.net.ServerSocket, delayMs: Long, payload: String) {
        kotlin.concurrent.thread(isDaemon = true) {
            while (!ss.isClosed) {
                val sock = runCatching { ss.accept() }.getOrNull() ?: break
                runCatching {
                    sock.use { s ->
                        val r = java.io.BufferedReader(java.io.InputStreamReader(s.getInputStream()))
                        while (true) {
                            val line = r.readLine() ?: break
                            if (line.isEmpty()) break
                        }
                        if (delayMs > 0) Thread.sleep(delayMs)
                        val bytes = payload.toByteArray(Charsets.UTF_8)
                        val hdr = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                        s.getOutputStream().write(hdr.toByteArray(Charsets.US_ASCII))
                        s.getOutputStream().write(bytes)
                        s.getOutputStream().flush()
                    }
                }
            }
        }
    }

    @Test
    fun installerPrefersHighestVersionCodeWhenStaleCdnMirrorRepliesFirst() = runBlocking {
        val dir = Files.createTempDirectory("ai-stale-cdn-test").toFile()
        val fastStaleServer = java.net.ServerSocket(0)
        val slowerFreshServer = java.net.ServerSocket(0)
        startMockManifestServer(fastStaleServer, 0L, buildTestManifestBody("1.1.0", 2))
        startMockManifestServer(slowerFreshServer, 180L, buildTestManifestBody("1.1.2", 4))

        try {
            val installer = AiComponentInstaller(dir, appVersionCode = 70)
            val sources = listOf(
                com.mineserve.mobile.data.DownloadSource("FastStaleCDN", "http://127.0.0.1:${fastStaleServer.localPort}/manifest.json"),
                com.mineserve.mobile.data.DownloadSource("FreshOrigin", "http://127.0.0.1:${slowerFreshServer.localPort}/manifest.json")
            )
            val (_, chosenSrc, manifest) = installer.raceFetchBestManifestForTest(sources, currentInstalledCode = 3)
            assertEquals("FreshOrigin", chosenSrc.label)
            assertEquals(4, manifest.runtime?.versionCode)
            assertEquals("1.1.2", manifest.runtime?.versionName)
        } finally {
            fastStaleServer.close()
            slowerFreshServer.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun installerWaitsExtendedGraceWhenCachedManifestMatchesInstalledAndNewerArrivesAfter1200ms() = runBlocking {
        val dir = Files.createTempDirectory("ai-stale-cache-1200ms-test").toFile()
        val fastStaleServer = java.net.ServerSocket(0)
        val slowerFreshServer = java.net.ServerSocket(0)
        startMockManifestServer(fastStaleServer, 0L, buildTestManifestBody("1.4.6", 14))
        startMockManifestServer(slowerFreshServer, 1_200L, buildTestManifestBody("1.4.7", 15))

        try {
            val installer = AiComponentInstaller(dir, appVersionCode = 70)
            val sources = listOf(
                com.mineserve.mobile.data.DownloadSource("FastStaleCDN", "http://127.0.0.1:${fastStaleServer.localPort}/manifest.json"),
                com.mineserve.mobile.data.DownloadSource("FreshOrigin", "http://127.0.0.1:${slowerFreshServer.localPort}/manifest.json")
            )
            val (_, chosenSrc, manifest) = installer.raceFetchBestManifestForTest(sources, currentInstalledCode = 14)
            assertEquals("FreshOrigin", chosenSrc.label)
            assertEquals(15, manifest.runtime?.versionCode)
            assertEquals("1.4.7", manifest.runtime?.versionName)
        } finally {
            fastStaleServer.close()
            slowerFreshServer.close()
            dir.deleteRecursively()
        }
    }

    @Test
    fun sessionStoreRecoversInterruptedSessionsOnColdStart() {
        val dir = Files.createTempDirectory("ai-sess-test").toFile()
        try {
            val store = AiSessionStore(dir)
            val runningSession = AiSession(
                id = "s-running",
                title = "排错",
                createdAtMs = 1L,
                updatedAtMs = 100L,
                executionState = AiExecutionState(
                    phase = AiExecutionPhase.RunningTool,
                    currentStep = 4,
                    maxSteps = 20,
                    activeJobId = "job-2"
                )
            )
            store.saveSession(runningSession)

            val recovered = store.listSessionsRecoveringInterrupted()
            assertEquals(1, recovered.size)
            assertEquals(AiExecutionPhase.Interrupted, recovered.first().executionState.phase)
            assertEquals("job-2", recovered.first().executionState.activeJobId)
            assertEquals(4, recovered.first().executionState.currentStep)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun sensitiveDataRedactorMasksSecretsButPreservesLanIps() {
        val raw = """
            Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.secretpayload
            key=sk-ant-abc1234567890XYZ
            rcon.password=SuperSecret123
            email: player@example.com
            phone: 13812345678
            publicIp: 8.8.4.4
            localLan: 192.168.1.95
            loopback: 127.0.0.1
        """.trimIndent()
        val (redacted, count) = SensitiveDataRedactor.redact(raw)
        assertTrue("Expected >= 6 redactions, got $count", count >= 6)
        assertFalse(redacted.contains("secretpayload"))
        assertFalse(redacted.contains("sk-ant-abc1234567890XYZ"))
        assertFalse(redacted.contains("SuperSecret123"))
        assertFalse(redacted.contains("player@example.com"))
        assertFalse(redacted.contains("13812345678"))
        assertFalse(redacted.contains("8.8.4.4"))
        assertTrue(redacted.contains("192.168.1.95"))
        assertTrue(redacted.contains("127.0.0.1"))
    }

    @Test
    fun sessionStoreRecoveryClearsStaleRunningToolSpinnersEvenWhenAlreadyInterrupted() {
        val dir = Files.createTempDirectory("ai-sess-spinner-test").toFile()
        try {
            val store = AiSessionStore(dir)
            val staleSession = AiSession(
                id = "s-stale",
                title = "已暂停但遗留转圈",
                createdAtMs = 1L,
                updatedAtMs = 200L,
                messages = listOf(
                    AiChatMessage(
                        id = "m1",
                        role = AiMessageRole.Assistant,
                        isStreaming = true,
                        toolCalls = listOf(
                            AiToolCallRecord(
                                callId = "c1",
                                toolName = "web_search",
                                status = AiToolCallStatus.Running
                            )
                        )
                    )
                ),
                executionState = AiExecutionState(phase = AiExecutionPhase.Interrupted)
            )
            store.saveSession(staleSession)

            val recovered = store.listSessionsRecoveringInterrupted()
            val msg = recovered.first().messages.first()
            assertFalse(msg.isStreaming)
            assertEquals(AiToolCallStatus.Cancelled, msg.toolCalls.first().status)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun legacySessionAndConfigJsonDeserializeCleanlyWithAbiV3Defaults() {
        val dir = Files.createTempDirectory("ai-compat-v3-test").toFile()
        try {
            val sessionsDir = File(dir, "sessions").apply { mkdirs() }
            File(sessionsDir, "legacy.json").writeText(
                """{"id":"legacy","title":"旧版会话","createdAtMs":1,"updatedAtMs":2,"messages":[{"id":"m1","role":"Assistant","content":"你好"}]}""",
                Charsets.UTF_8
            )
            val sessStore = AiSessionStore(dir)
            val loaded = sessStore.listSessions()
            assertEquals(1, loaded.size)
            assertEquals(0L, loaded.first().lastPromptTokens)
            assertEquals("", loaded.first().compactedSummary)
            assertEquals(0L, loaded.first().messages.first().inputTokens)

            val cfgFile = File(dir, "config.json")
            cfgFile.writeText(
                """{"settings":{"activeProfileId":"p1","maxStepsPerTurn":20},"profiles":[]}""",
                Charsets.UTF_8
            )
            val cfgStore = AiConfigStore(cfgFile)
            val snap = cfgStore.load()
            assertEquals(AiReasoningEffort.Auto, snap.settings.reasoningEffort)
            assertEquals("p1", snap.settings.activeProfileId)

            // 验证新增 FullTrust 安全档位与国内免费搜索引擎枚举可完整往返持久化
            val updated = snap.settings.copy(
                permissionMode = AiPermissionMode.FullTrust,
                webSearchProvider = AiWebSearchProvider.Shenma
            )
            cfgStore.save(snap.copy(settings = updated))
            val reloaded = cfgStore.load()
            assertEquals(AiPermissionMode.FullTrust, reloaded.settings.permissionMode)
            assertEquals(AiWebSearchProvider.Shenma, reloaded.settings.webSearchProvider)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun credentialVaultFailsClosedWithoutAndroidKeystoreAndMasksShortSecrets() {
        val dir = Files.createTempDirectory("ai-vault-failclosed-test").toFile()
        try {
            val file = File(dir, "credentials.enc.json")
            // 默认 AndroidKeystoreKeyProvider 在纯 JVM 环境下无 AndroidKeyStore，必须 fail-closed 抛错且不落盘
            val defaultVault = AiCredentialVault(file)
            var threw = false
            try {
                defaultVault.putSecret("profile:p1", "sk-secret-must-not-write")
            } catch (_: IllegalStateException) {
                threw = true
            }
            assertTrue("Vault must fail-closed when AndroidKeyStore is unavailable", threw)
            assertFalse("No credential file should be written on Keystore failure", file.exists())

            // 9-15 位密钥应全掩码，>=16 位才展示前 4 后 4
            val fixedKey = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
            val vault = AiCredentialVault(file, object : AiCredentialVault.KeyProvider {
                override fun getOrCreateKey() = fixedKey
            })
            vault.putSecret("short12", "123456789012")
            assertEquals("••••••••", vault.maskedSecret("short12"))
            vault.putSecret("long16", "1234567890abcdef")
            assertEquals("1234••••••cdef", vault.maskedSecret("long16"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun registryEnforcesHttpsAndInstallerChecksCompatAndHashedDex() = runBlocking {
        // 自定义明文 HTTP 清单必须被拒绝
        var rejectedHttp = false
        try {
            AiRegistryConfig.manifestSources(DownloadMirror.Auto, "http://evil.example.com/manifest.json")
        } catch (_: IllegalArgumentException) {
            rejectedHttp = true
        }
        assertTrue("Cleartext http:// custom manifest URL must be rejected", rejectedHttp)

        // artifactSources 过滤掉明文 http:// 链接
        val filtered = AiRegistryConfig.artifactSources(
            listOf("http://evil.example.com/a.dex", "https://cdn.example.com/a.dex"),
            DownloadMirror.Auto
        )
        assertEquals(1, filtered.size)
        assertTrue(filtered.first().url.startsWith("https://"))

        // validateManifestText 前置拦截不兼容 ABI、minAppVersionCode 与非 HTTPS 直链
        val dir = Files.createTempDirectory("ai-compat-manifest-test").toFile()
        try {
            val installer = AiComponentInstaller(dir, appVersionCode = 70)
            val sha = "b".repeat(64)
            val badAbiManifest = """
                {"schemaVersion":1,"runtime":{"versionName":"2.0.0","versionCode":20,"abiVersion":99,"minAppVersionCode":70,"sha256":"$sha","urls":["https://example.com/r.dex"]},"toolPack":{"version":"2.0.0","sha256":"$sha","urls":["https://example.com/p.json"]}}
            """.trimIndent()
            assertNotNull(installer.validateManifestText(badAbiManifest))

            val tooNewAppManifest = """
                {"schemaVersion":1,"runtime":{"versionName":"1.5.0","versionCode":15,"abiVersion":4,"minAppVersionCode":999,"sha256":"$sha","urls":["https://example.com/r.dex"]},"toolPack":{"version":"1.5.0","sha256":"$sha","urls":["https://example.com/p.json"]}}
            """.trimIndent()
            assertNotNull(installer.validateManifestText(tooNewAppManifest))
            assertNull(installer.validateManifestText(tooNewAppManifest, enforceCompat = false))

            val httpUrlManifest = """
                {"schemaVersion":1,"runtime":{"versionName":"1.4.6","versionCode":14,"abiVersion":4,"minAppVersionCode":70,"sha256":"$sha","urls":["http://example.com/r.dex"]},"toolPack":{"version":"1.4.6","sha256":"$sha","urls":["https://example.com/p.json"]}}
            """.trimIndent()
            assertNotNull(installer.validateManifestText(httpUrlManifest))

            // 连续导入两个不同 DEX：新 DEX 使用独立哈希文件名且清理旧 DEX
            val dex1 = ByteArray(256).apply { "dex\n039\u0000".toByteArray(Charsets.US_ASCII).copyInto(this); this[20] = 1 }
            val dex2 = ByteArray(256).apply { "dex\n039\u0000".toByteArray(Charsets.US_ASCII).copyInto(this); this[20] = 2 }
            assertTrue(installer.importLocalDex(ByteArrayInputStream(dex1), "1.0.1").isSuccess)
            val firstFile = installer.runtimeDexFile
            assertTrue(firstFile.name.startsWith("ai-agent-runtime-") && firstFile.name.endsWith(".dex"))
            assertTrue(installer.importLocalDex(ByteArrayInputStream(dex2), "1.0.2").isSuccess)
            val secondFile = installer.runtimeDexFile
            assertTrue(firstFile.name != secondFile.name)
            assertTrue(secondFile.isFile)
            assertFalse("Obsolete DEX file should be pruned after upgrade", firstFile.exists())
        } finally {
            dir.deleteRecursively()
        }

        // 安全敏感页识别
        assertTrue(InAppUiController.isSensitiveSecurityScreen("一级 Tab: Settings"))
        assertTrue(InAppUiController.isSensitiveSecurityScreen("二级页: Mcp"))
        assertTrue(InAppUiController.isSensitiveSecurityScreen("二级页: WebAdmin"))
        assertTrue(InAppUiController.isSensitiveSecurityScreen("二级页: Ftp"))
        assertTrue(InAppUiController.isSensitiveSecurityScreen("二级页: AiAgent"))
        assertFalse(InAppUiController.isSensitiveSecurityScreen("一级 Tab: Dashboard"))
        assertFalse(InAppUiController.isSensitiveSecurityScreen("二级页: Plugins"))
    }
}
