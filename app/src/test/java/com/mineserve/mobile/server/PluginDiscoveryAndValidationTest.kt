package com.mineserve.mobile.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PluginDiscoveryAndValidationTest {

    @Test
    fun modrinthVersionQueriesKeepLoaderConstraintToPreventCrossInstall() {
        val paperLoaders = PluginManager.compatibleModrinthLoaders("paper")
        assertEquals(listOf("paper", "purpur", "spigot", "bukkit"), paperLoaders)

        val paperQueries = PluginManager.buildModrinthVersionQueries("1.21.11", paperLoaders)
        assertEquals(2, paperQueries.size)
        assertTrue(paperQueries[0].contains("game_versions=") && paperQueries[0].contains("loaders="))
        assertTrue(!paperQueries[1].contains("game_versions=") && paperQueries[1].contains("loaders="))
        // 绝不退化为无 loader 的纯 game_versions 查询（避免给 Paper 错装 Fabric 模组）
        assertTrue(paperQueries.all { it.contains("loaders=") })

        val fabricQueries = PluginManager.buildModrinthVersionQueries("1.21.11", PluginManager.compatibleModrinthLoaders("fabric"))
        assertEquals(2, fabricQueries.size)
        assertTrue(fabricQueries.all { it.contains("fabric") })
    }

    @Test
    fun validatePluginArchiveAcceptsValidPluginJarAndRejectsNestedZipBundleOrHtml() {
        val tmpDir = kotlin.io.path.createTempDirectory("plugin-validate-test").toFile()
        try {
            // 1. 合法插件 JAR（含 plugin.yml）
            val validJar = File(tmpDir, "DemoPlugin.jar")
            ZipOutputStream(FileOutputStream(validJar)).use { zos ->
                zos.putNextEntry(ZipEntry("plugin.yml"))
                zos.write("name: Demo\nversion: 1.0\nmain: com.example.Demo\n".toByteArray())
                zos.closeEntry()
            }
            PluginManager.validatePluginArchive(validJar)

            // 2. 伪装为 .jar 的多文件 ZIP 整合包（如 CombatLogX-11.4.0.0.1156.zip，内含嵌套 jar）
            val nestedZip = File(tmpDir, "CombatLogX.jar")
            ZipOutputStream(FileOutputStream(nestedZip)).use { zos ->
                zos.putNextEntry(ZipEntry("CombatLogX.jar"))
                zos.write(ByteArray(64))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("expansions/CheatPrevention.jar"))
                zos.write(ByteArray(64))
                zos.closeEntry()
            }
            try {
                PluginManager.validatePluginArchive(nestedZip)
                fail("Expected nested ZIP bundle to be rejected")
            } catch (e: RuntimeException) {
                assertTrue(e.message.orEmpty().contains("ZIP bundle"))
                assertTrue(e.message.orEmpty().contains("CombatLogX.jar"))
            }

            // 3. 损坏/HTML 错误页
            val htmlFile = File(tmpDir, "Broken.jar")
            htmlFile.writeText("<html><body>404 Not Found</body></html>")
            try {
                PluginManager.validatePluginArchive(htmlFile)
                fail("Expected HTML error page to be rejected")
            } catch (e: RuntimeException) {
                assertTrue(e.message.orEmpty().contains("not a valid JAR/ZIP"))
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun parseHangarSearchAndVersionsPreferExactReleaseOverBeta() {
        val pm = instantiatePluginManagerForUnitParsing()
        val searchJson = """
            {
              "result": [
                {
                  "name": "BlueSlimeCore",
                  "namespace": {"owner": "SirBlobman", "slug": "BlueSlimeCore"},
                  "description": "Core library for SirBlobman plugins",
                  "stats": {"downloads": 12345}
                }
              ]
            }
        """.trimIndent()
        val hits = pm.parseHangarSearch(searchJson)
        assertEquals(1, hits.size)
        assertEquals("SirBlobman/BlueSlimeCore", hits[0].fullSlug)
        assertEquals(12345L, hits[0].downloads)

        val versionsJson = """
            {
              "result": [
                {
                  "name": "2.9.10.Beta-543",
                  "channel": {"name": "Beta"},
                  "downloads": {
                    "PAPER": {
                      "fileInfo": {"name": "BlueSlimeCore-2.9.10.Beta-543.jar"},
                      "downloadUrl": "https://hangarcdn.papermc.io/beta.jar"
                    }
                  },
                  "platformDependencies": {"PAPER": ["1.21.11"]}
                },
                {
                  "name": "2.9.9.529",
                  "channel": {"name": "Release"},
                  "downloads": {
                    "PAPER": {
                      "fileInfo": {"name": "BlueSlimeCore-2.9.9.529.jar"},
                      "downloadUrl": "https://hangarcdn.papermc.io/release.jar"
                    }
                  },
                  "platformDependencies": {"PAPER": ["1.21.11", "26.1.2"]}
                }
              ]
            }
        """.trimIndent()
        val chosen = pm.parseHangarVersions(versionsJson, mcVersion = "1.21.11", platform = "PAPER")
        assertNotNull(chosen)
        assertEquals("2.9.9.529", chosen!!.version)
        assertEquals("https://hangarcdn.papermc.io/release.jar", chosen.downloadUrl)
    }

    @Test
    fun parseGithubReleaseAssetsMatchesJarAndReportsNonJarZipCleanly() {
        val pm = instantiatePluginManagerForUnitParsing()

        val essentialsJson = """
            {
              "tag_name": "2.22.0",
              "assets": [
                {"name": "EssentialsX-2.22.0.jar", "browser_download_url": "https://github.com/a/EssentialsX-2.22.0.jar"},
                {"name": "EssentialsXChat-2.22.0.jar", "browser_download_url": "https://github.com/a/EssentialsXChat-2.22.0.jar"},
                {"name": "EssentialsX-2.22.0-sources.jar", "browser_download_url": "https://github.com/a/sources.jar"}
              ]
            }
        """.trimIndent()
        val chatRes = pm.parseGithubReleaseAssets(essentialsJson, "EssentialsXChat")
        assertEquals("2.22.0", chatRes.tagName)
        assertEquals("https://github.com/a/EssentialsXChat-2.22.0.jar", chatRes.downloadUrl)

        val combatLogXJson = """
            {
              "tag_name": "v11.4.0.0.1156",
              "assets": [
                {"name": "CombatLogX-11.4.0.0.1156.zip", "browser_download_url": "https://github.com/a/CombatLogX.zip"}
              ]
            }
        """.trimIndent()
        val zipOnlyRes = pm.parseGithubReleaseAssets(combatLogXJson, "")
        assertNull(zipOnlyRes.downloadUrl)
        assertEquals(listOf("CombatLogX-11.4.0.0.1156.zip"), zipOnlyRes.availableAssets)
    }

    @Test
    fun parseOwnerSlugPairHandlesUrlsAndRejectsTraversal() {
        assertEquals("EssentialsX" to "Essentials", PluginManager.parseOwnerSlugPair("EssentialsX/Essentials", "github.com"))
        assertEquals(
            "EssentialsX" to "Essentials",
            PluginManager.parseOwnerSlugPair("https://github.com/EssentialsX/Essentials/releases/latest", "github.com")
        )
        assertEquals(
            "SirBlobman" to "BlueSlimeCore",
            PluginManager.parseOwnerSlugPair("https://hangar.papermc.io/SirBlobman/BlueSlimeCore?tab=versions", "hangar.papermc.io")
        )
        assertNull(PluginManager.parseOwnerSlugPair("../etc/passwd", "github.com"))
        assertNull(PluginManager.parseOwnerSlugPair("onlyone", "github.com"))
        assertNull(PluginManager.parseOwnerSlugPair("bad owner/repo", "github.com"))
    }

    private fun instantiatePluginManagerForUnitParsing(): PluginManager {
        // 使用 sun.misc.Unsafe 绕过 Android Context 构造参数，仅测试纯 JSON 解析逻辑
        val unsafeField = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe")
        unsafeField.isAccessible = true
        val unsafe = unsafeField.get(null)
        val allocate = unsafe.javaClass.getMethod("allocateInstance", Class::class.java)
        val pm = allocate.invoke(unsafe, PluginManager::class.java) as PluginManager
        val jsonField = PluginManager::class.java.getDeclaredField("modrinthJson")
        jsonField.isAccessible = true
        jsonField.set(pm, kotlinx.serialization.json.Json { ignoreUnknownKeys = true })
        return pm
    }
}
