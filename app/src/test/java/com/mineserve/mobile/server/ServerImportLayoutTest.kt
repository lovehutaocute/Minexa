package com.mineserve.mobile.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ServerImportLayoutTest {

    private fun strip(vararg entries: String): String? {
        // 统一正斜杠（模拟压缩包条目名）
        val normalized = entries.map { it.replace('\\', '/') }
        return ServerImportLayout.computeStripPrefix(normalized)
    }

    private fun tempDir(name: String): File =
        Files.createTempDirectory("mcs-layout-" + name).toFile().apply { deleteOnExit() }

    @Test
    fun singleWrapperDirIsStripped() {
        assertEquals("我的服务器", strip("我的服务器/", "我的服务器/server.jar", "我的服务器/world/", "我的服务器/world/level.dat"))
    }

    @Test
    fun noWrapperWhenFilesAtRoot() {
        assertNull(strip("server.jar", "eula.txt", "world/", "world/level.dat"))
    }

    @Test
    fun twoServerDirsNotStripped() {
        assertNull(strip("a/server.jar", "b/server.jar"))
    }

    @Test
    fun junkEntriesIgnored() {
        assertEquals("我的服务器", strip("__MACOSX/._server.jar", "我的服务器/server.jar", "我的服务器/world/"))
    }

    @Test
    fun emptyDirEntryOnlyNotStripped() {
        assertNull(strip("我的服务器/"))
    }

    @Test
    fun windowsSeparatorsNormalized() {
        assertEquals("我的服务器", strip("我的服务器\\server.jar", "我的服务器\\world\\level.dat"))
    }

    @Test
    fun wrapperPlusFlatReadmeStripped() {
        assertEquals("我的服务器", strip("我的服务器/server.jar", "readme.txt"))
    }

    @Test
    fun wrapperPlusNestedOtherDirNotStripped() {
        assertNull(strip("我的服务器/server.jar", "docs/readme.txt"))
    }

    @Test
    fun pluginsAndWorldTwoDirsNotStripped() {
        assertNull(strip("plugins/x.jar", "world/level.dat"))
    }

    @Test
    fun strippedPathBasic() {
        assertNull(ServerImportLayout.strippedPath("我的服务器/", "我的服务器"))
        assertEquals("server.jar", ServerImportLayout.strippedPath("我的服务器/server.jar", "我的服务器"))
        assertEquals("server.jar", ServerImportLayout.strippedPath("server.jar", null))
        assertEquals("x/y/z.txt", ServerImportLayout.strippedPath("我的服务器/x/y/z.txt", "我的服务器"))
    }

    @Test
    fun isJunkEntryVariants() {
        assert(ServerImportLayout.isJunkEntry("__MACOSX/._x"))
        assert(ServerImportLayout.isJunkEntry(".DS_Store"))
        assert(ServerImportLayout.isJunkEntry("a/b/Thumbs.db"))
        assert(ServerImportLayout.isJunkEntry("a/._apple"))
        assert(!ServerImportLayout.isJunkEntry("server.jar"))
        assert(!ServerImportLayout.isJunkEntry("world/level.dat"))
    }

    @Test
    fun jarImportKeepsSourceFileName() {
        assertEquals("leaves-1.21.8.jar", ServerImportLayout.importedJarFileName("leaves-1.21.8.jar"))
        assertEquals("unknown-core.jar", ServerImportLayout.importedJarFileName("folder\\unknown-core.jar"))
    }

    @Test
    fun organizePromotesDeeplyNestedServerAndRemovesJunk() {
        val dir = tempDir("deep-nest")
        File(dir, "__MACOSX/._junk").apply { parentFile.mkdirs(); writeText("junk") }
        File(dir, ".DS_Store").writeText("junk")
        File(dir, "整合包v1/服务端/server.jar").apply { parentFile.mkdirs(); writeText("jar") }
        File(dir, "整合包v1/服务端/mods/a.jar").apply { parentFile.mkdirs(); writeText("mod") }

        val res = ServerImportLayout.organizeExtractedDirectory(dir)
        assertTrue(res.organized)
        assertEquals("整合包v1/服务端", res.promotedFrom)
        assertTrue(File(dir, "server.jar").isFile)
        assertTrue(File(dir, "mods/a.jar").isFile)
        assertFalse(File(dir, "__MACOSX").exists())
        assertFalse(File(dir, ".DS_Store").exists())
        assertFalse(File(dir, "整合包v1").exists())
    }

    @Test
    fun organizePrefersServerDirOverClientAndDocsDirs() {
        val dir = tempDir("server-vs-client")
        File(dir, "客户端/options.txt").apply { parentFile.mkdirs(); writeText("fov:70") }
        File(dir, "客户端/assets/a.json").apply { parentFile.mkdirs(); writeText("{}") }
        File(dir, "客户端/mods/clientmod.jar").apply { parentFile.mkdirs(); writeText("jar") }
        File(dir, "docs/guide.txt").apply { parentFile.mkdirs(); writeText("readme") }
        File(dir, "服务端/run.sh").apply { parentFile.mkdirs(); writeText("java @libraries/net/minecraftforge/forge/1.20.1-47.2.0/unix_args.txt") }
        File(dir, "服务端/libraries/net/minecraftforge/forge/1.20.1-47.2.0/unix_args.txt").apply {
            parentFile.mkdirs(); writeText("-p")
        }
        File(dir, "服务端/mods/servermod.jar").apply { parentFile.mkdirs(); writeText("jar") }

        val res = ServerImportLayout.organizeExtractedDirectory(dir)
        assertTrue(res.organized)
        assertEquals("服务端", res.promotedFrom)
        assertTrue(File(dir, "run.sh").isFile)
        assertTrue(File(dir, "libraries/net/minecraftforge/forge/1.20.1-47.2.0/unix_args.txt").isFile)
        assertTrue(File(dir, "mods/servermod.jar").isFile)
        assertTrue(File(dir, "docs/guide.txt").isFile)
    }

    @Test
    fun organizeHandlesSameNameCollisionDuringPromotion() {
        val dir = tempDir("collision")
        File(dir, "wrapper/server/server/server.jar").apply { parentFile.mkdirs(); writeText("ok") }
        File(dir, "wrapper/server/server/eula.txt").apply { parentFile.mkdirs(); writeText("eula=true") }

        val res = ServerImportLayout.organizeExtractedDirectory(dir)
        assertTrue(res.organized)
        assertTrue(File(dir, "server.jar").isFile)
        assertTrue(File(dir, "eula.txt").isFile)
    }
}
