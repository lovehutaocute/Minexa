package com.mineserve.mobile.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class McpFileUtilsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // ── sandboxedFile ──────────────────────────────────────────

    @Test
    fun sandboxResolvesRelativePathInsideRoot() {
        val root = tmp.newFolder("server")
        val file = McpFileUtils.sandboxedFile(root, "config/server.properties")
        assertTrue(file.path.startsWith(root.canonicalPath))
        assertEquals("server.properties", file.name)
    }

    @Test
    fun sandboxEmptyPathResolvesToRoot() {
        val root = tmp.newFolder("server2")
        assertEquals(root.canonicalFile, McpFileUtils.sandboxedFile(root, ""))
    }

    @Test
    fun sandboxRejectsTraversal() {
        val root = tmp.newFolder("server3")
        assertThrows(IllegalArgumentException::class.java) {
            McpFileUtils.sandboxedFile(root, "../../etc/passwd")
        }
    }

    @Test
    fun sandboxRejectsDeepTraversal() {
        val root = tmp.newFolder("server4")
        assertThrows(IllegalArgumentException::class.java) {
            McpFileUtils.sandboxedFile(root, "worlds/../..")
        }
    }

    // ── tailLines ──────────────────────────────────────────────

    @Test
    fun tailReturnsLastNLines() {
        val file = tmp.newFile("latest.log").apply {
            writeText((1..1000).joinToString("\n") { "line $it" } + "\n")
        }
        val tail = McpFileUtils.tailLines(file, 10)
        assertEquals(10, tail.size)
        assertEquals("line 991", tail.first())
        assertEquals("line 1000", tail.last())
    }

    @Test
    fun tailKeepsBlankMiddleLinesButDropsTrailingNewline() {
        val file = tmp.newFile("blank.log").apply { writeText("a\n\nb\n") }
        val tail = McpFileUtils.tailLines(file, 100)
        assertEquals(listOf("a", "", "b"), tail)
    }

    @Test
    fun tailHandlesFileWithoutTrailingNewline() {
        val file = tmp.newFile("notrail.log").apply { writeText("x\ny\nz") }
        assertEquals(listOf("x", "y", "z"), McpFileUtils.tailLines(file, 10))
    }

    @Test
    fun tailRespectsMaxBytesAndDropsPartialFirstLine() {
        val file = tmp.newFile("big.log")
        val filler = "x".repeat(100)
        file.writeText((1..500).joinToString("\n") { "$filler $it" } + "\n")
        val tail = McpFileUtils.tailLines(file, 500, maxBytes = 1024)
        // 首行被字节裁剪截断，必须丢弃；其余行保持完整
        assertTrue(tail.all { it.startsWith("$filler ") || it == "$filler 500" })
        assertTrue(tail.size < 500)
    }

    @Test
    fun tailOfMissingOrEmptyFileIsEmpty() {
        assertEquals(emptyList<String>(), McpFileUtils.tailLines(tmp.newFile("none.log"), 10))
    }

    @Test
    fun readAppendedLinesCapturesOnlyDeltaAndHandlesRotation() {
        val log = tmp.newFile("latest.log")
        log.writeText("old-1\nold-2\n")
        val offsetBefore = log.length()

        // 无新增内容时返回空列表
        assertEquals(emptyList<String>(), McpFileUtils.readAppendedLines(log, offsetBefore))

        // 追加新行后仅返回增量行
        log.appendText("[12:00:01] CHECK_BEFORE_OK\n[12:00:02] CHECK_AFTER_OBSIDIAN_OK\n")
        assertEquals(
            listOf("[12:00:01] CHECK_BEFORE_OK", "[12:00:02] CHECK_AFTER_OBSIDIAN_OK"),
            McpFileUtils.readAppendedLines(log, offsetBefore)
        )

        // 模拟日志轮转（文件变短）：安全回退返回新文件尾部
        log.writeText("rot-1\n")
        assertEquals(listOf("rot-1"), McpFileUtils.readAppendedLines(log, offsetBefore))
    }

    // ── deleteRecursivelyCounted ───────────────────────────────

    @Test
    fun deleteCountsNestedEntries() {
        val dir = tmp.newFolder("world").also { d ->
            tmp.newFolder("world", "region")
            java.io.File(d, "level.dat").writeText("data")
            java.io.File(d, "region/r.0.0.mca").writeText("chunk")
        }
        val removed = McpFileUtils.deleteRecursivelyCounted(dir)
        assertEquals(4, removed) // world + region + 2 files
        assertTrue(!dir.exists())
    }

    // ── looksBinary ────────────────────────────────────────────

    @Test
    fun binaryDetection() {
        val text = tmp.newFile("a.txt").apply { writeText("hello") }
        val bin = tmp.newFile("b.jar").apply { writeBytes(byteArrayOf(0x50, 0x4B, 0x00, 0x01)) }
        assertTrue(!McpFileUtils.looksBinary(text))
        assertTrue(McpFileUtils.looksBinary(bin))
    }

    // ── applyTextEdits ─────────────────────────────────────────

    @Test
    fun applyTextEditsSupportsBatchPreservesCrlfAndRejectsAmbiguous() {
        val original = "skipCreative = true;\r\nskipFlying = true;\r\nother = true;\r\n"
        val res = McpFileUtils.applyTextEdits(
            original,
            listOf(
                McpFileUtils.TextEdit("skipCreative = true;", "skipCreative = false;"),
                McpFileUtils.TextEdit("skipFlying = true;", "skipFlying = false;")
            )
        )
        assertTrue(res.isSuccess)
        val outcome = res.getOrThrow()
        assertEquals(2, outcome.replacements)
        assertEquals(1, outcome.firstChangedLine)
        assertEquals(0, outcome.lineDelta)
        assertEquals("skipCreative = false;\r\nskipFlying = false;\r\nother = true;\r\n", outcome.updatedText)

        // 歧义匹配默认拒绝
        val dup = McpFileUtils.applyTextEdits("foo\nbar\nfoo\n", listOf(McpFileUtils.TextEdit("foo", "baz")), replaceAll = false)
        assertTrue(dup.isFailure)
        assertTrue(dup.exceptionOrNull()!!.message!!.contains("matched 2 locations"))

        // replaceAll=true 允许替换全部
        val all = McpFileUtils.applyTextEdits("foo\nbar\nfoo\n", listOf(McpFileUtils.TextEdit("foo", "baz")), replaceAll = true)
        assertTrue(all.isSuccess)
        assertEquals(2, all.getOrThrow().replacements)
        assertEquals("baz\nbar\nbaz\n", all.getOrThrow().updatedText)

        // 不存在时失败
        val missing = McpFileUtils.applyTextEdits("abc\n", listOf(McpFileUtils.TextEdit("xyz", "123")))
        assertTrue(missing.isFailure)
    }

    @Test
    fun readFileLinesRangePaginatesWithoutLinePrefixes() {
        val f = tmp.newFile("config.yml").apply {
            writeText((1..10).joinToString("\n") { "key_$it: value_$it" })
        }
        val slice = McpServerManager.readFileLinesRange(f, startLine = 3, endLine = 5, maxBytes = 4096)
        assertTrue(slice.startsWith("[lines 3-5 of 10"))
        assertTrue(slice.contains("key_3: value_3\nkey_4: value_4\nkey_5: value_5"))
        assertTrue(slice.contains("start_line=6"))
        assertFalse(slice.contains("key_2:"))
        assertFalse(slice.contains("key_6:"))

        val outOfBounds = McpServerManager.readFileLinesRange(f, startLine = 20, endLine = 30, maxBytes = 4096)
        assertTrue(outOfBounds.contains("exceeds total lines (10)"))

        // 单行超长压缩 JSON 必须受 maxBytes 限制，不能撑爆上下文
        val hugeSingleLine = tmp.newFile("minified.json").apply {
            writeText("{\"k\":\"" + "x".repeat(5000) + "\"}")
        }
        val clipped = McpServerManager.readFileLinesRange(hugeSingleLine, startLine = 1, endLine = 10, maxBytes = 256)
        assertTrue(clipped.contains("line 1 truncated to max_bytes=256"))
        assertTrue(clipped.length < 512)
    }

    @Test
    fun modrinthFallbackQueriesExtractsCorePluginKeywords() {
        val fb = McpServerManager.modrinthFallbackQueries("PvPManager combat log")
        assertEquals(listOf("PvPManager", "combat"), fb)
        assertEquals(emptyList<String>(), McpServerManager.modrinthFallbackQueries("PvPManager"))
        val filtered = McpServerManager.modrinthFallbackQueries("paper plugin PvPManager")
        assertEquals(listOf("PvPManager"), filtered)
    }

    @Test
    fun searchTextInPathSupportsBothSingleFileAndDirectory() {
        val root = tmp.newFolder("srv-search")
        val essDir = java.io.File(root, "plugins/Essentials").apply { mkdirs() }
        val cfg = java.io.File(essDir, "config.yml").apply {
            writeText("teleport-cooldown: 0\nteleport-invulnerability: 4\nspawn-on-join: false\n")
        }
        java.io.File(essDir, "other.yml").apply {
            writeText("teleport-invulnerability: 9\n")
        }

        val singleHits = McpServerManager.searchTextInPath(
            root = root,
            target = cfg,
            query = "^teleport-",
            regex = Regex("^teleport-", RegexOption.IGNORE_CASE),
            ignoreCase = true,
            maxResults = 20
        )
        assertEquals(2, singleHits.size)
        assertEquals("\"plugins/Essentials/config.yml\"", singleHits[0]["path"].toString())
        assertEquals("1", singleHits[0]["line"].toString())

        val dirHits = McpServerManager.searchTextInPath(
            root = root,
            target = essDir,
            query = "teleport-invulnerability",
            regex = null,
            ignoreCase = true,
            maxResults = 20
        )
        assertEquals(2, dirHits.size)
    }

    @Test
    fun validatePublicHttpsDownloadUrlEnforcesHttpsAndBlocksSsrfTargets() {
        val publicResolver: (String) -> Array<java.net.InetAddress> = {
            arrayOf(java.net.InetAddress.getByName("104.21.10.20"))
        }
        val ok = McpFileUtils.validatePublicHttpsDownloadUrl(
            "https://cdn.modrinth.com/data/abc/versions/1.0/plugin.jar",
            resolveHost = publicResolver
        )
        assertTrue(ok.isSuccess)

        val blockedCases = listOf(
            "http://cdn.modrinth.com/plugin.jar",
            "https://user:pass@cdn.modrinth.com/plugin.jar",
            "https://localhost/plugin.jar",
            "https://sub.localhost/plugin.jar",
            "https://127.0.0.1/plugin.jar",
            "https://192.168.1.10/plugin.jar",
            "https://10.0.0.5/plugin.jar",
            "https://172.16.0.1/plugin.jar",
            "https://169.254.169.254/latest/meta-data",
            "https://100.64.0.1/plugin.jar",
            "https://[::1]/plugin.jar",
            "https://[fe80::1]/plugin.jar",
            "https://[fc00::1]/plugin.jar",
            "https://[::ffff:127.0.0.1]/plugin.jar",
            "https://2130706433/plugin.jar",
            "https://0x7f000001/plugin.jar",
            "https://metadata.google.internal/plugin.jar"
        )
        for (url in blockedCases) {
            val res = McpFileUtils.validatePublicHttpsDownloadUrl(url, resolveHost = publicResolver)
            assertTrue("Expected blocked URL: $url", res.isFailure)
        }

        // DNS 解析到内网地址的域名同样必须拦截
        val dnsRebind = McpFileUtils.validatePublicHttpsDownloadUrl(
            "https://evil-rebind.example.com/plugin.jar",
            resolveHost = { arrayOf(java.net.InetAddress.getByName("192.168.0.2")) }
        )
        assertTrue(dnsRebind.isFailure)
        assertTrue(dnsRebind.exceptionOrNull()!!.message!!.contains("private or reserved"))
    }
}
