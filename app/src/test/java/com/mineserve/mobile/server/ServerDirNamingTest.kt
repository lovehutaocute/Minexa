package com.mineserve.mobile.server

import com.mineserve.mobile.data.ServerCore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 验证从 McServerController 抽离到 ServerDirNaming 的目录命名规则。
 */
class ServerDirNamingTest {

    @Test
    fun `uniqueDirName resolves both taken-set and filesystem collisions`() {
        val tempDir = kotlin.io.path.createTempDirectory("dir-naming").toFile()
        try {
            File(tempDir, "paper_2").mkdirs()
            val chosen = McServerController.uniqueDirName(
                base = "paper",
                taken = setOf("paper", "paper_3"),
                serversDir = tempDir
            )
            assertEquals("paper_4", chosen)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `dirNameForDisplayName preserves clean ASCII and falls back for non-ASCII`() {
        assertEquals(
            "paper-1_21_4",
            McServerController.dirNameForDisplayName("paper-1_21_4", ServerCore.Paper)
        )
        assertTrue(
            McServerController.dirNameForDisplayName("paper-1.21.4", ServerCore.Paper)
                .startsWith("paper-1_21_4-")
        )
        val zhName = McServerController.dirNameForDisplayName("我的生存服", ServerCore.Fabric)
        assertTrue(zhName.matches(Regex("""server-\d{8}-fabric-[a-z0-9]{4}""")))
        val importedName = McServerController.dirNameForDisplayName("测试整合包", kind = "imported")
        assertTrue(importedName.matches(Regex("""server-\d{8}-imported-[a-z0-9]{4}""")))
    }

    @Test
    fun `sanitizeDirName appends deterministic hash when rewritten`() {
        assertEquals("clean-name_1", ServerDirNaming.sanitizeDirName("clean-name_1"))
        val a = ServerDirNaming.sanitizeDirName("生存服 A")
        val b = ServerDirNaming.sanitizeDirName("生存服 B")
        assertTrue(a.all { it.code in 32..126 })
        assertNotEquals(a, b)
        assertEquals(a, ServerDirNaming.sanitizeDirName("生存服 A"))
    }
}
