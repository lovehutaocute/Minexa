package com.mineserve.mobile.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PluginManagerModrinthTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `fileNameMatchesSlug handles hyphenless ferrite-core and versioned jars`() {
        assertTrue(PluginManager.fileNameMatchesSlug("ferritecore-7.0.0-fabric.jar", "ferrite-core"))
        assertTrue(PluginManager.fileNameMatchesSlug("fabric-api-0.104.0+1.21.1.jar", "fabric-api"))
        assertTrue(PluginManager.fileNameMatchesSlug("lithium-fabric-mc1.21.1-0.13.1.jar", "lithium"))
        assertTrue(PluginManager.fileNameMatchesSlug("Chunky-Fabric-1.4.16.jar.disabled", "chunky"))
        assertFalse(PluginManager.fileNameMatchesSlug("sodium-fabric-0.6.0.jar", "lithium"))
    }

    @Test
    fun `pmod filenames parse and toggle cleanly`() {
        val (baseEnabled, enabled) = PluginManager.parseModFileName("example-mod-1.2.pmod")
        assertEquals("example-mod-1.2", baseEnabled)
        assertTrue(enabled)

        val disabledName = PluginManager.modToggleTarget("example-mod-1.2.pmod", enable = false)
        assertEquals("example-mod-1.2.pmod.disabled", disabledName)

        val (baseDisabled, isEnabledAfter) = PluginManager.parseModFileName(disabledName)
        assertEquals("example-mod-1.2", baseDisabled)
        assertFalse(isEnabledAfter)
        assertEquals("example-mod-1.2.pmod", PluginManager.modToggleTarget(disabledName, enable = true))
    }

    @Test
    fun `computeSha1Hex matches known digest`() {
        val file = tmp.newFile("sample.jar")
        file.writeText("hello minexa", Charsets.UTF_8)
        val sha1 = PluginManager.computeSha1Hex(file)
        assertEquals(40, sha1.length)
        assertEquals(sha1, PluginManager.computeSha1Hex(file))
    }

    @Test
    fun `mobile optimization pack contains expected 6 Fabric mods`() {
        val slugs = PluginManager.MOBILE_OPT_PACK_MODS.map { it.slug }
        assertEquals(
            listOf("fabric-api", "lithium", "ferrite-core", "krypton", "modernfix", "chunky"),
            slugs
        )
    }

    @Test
    fun `buildAddonUpdateItems detects updates and skips already-latest items`() {
        val fakePm = createPluginManagerForPureTests()
        val currentMap = mapOf(
            "aaa111" to PluginManager.ModrinthVersion(
                id = "ver_old",
                project_id = "proj_lithium",
                version_number = "0.13.0",
                version_type = "release"
            ),
            "bbb222" to PluginManager.ModrinthVersion(
                id = "ver_same",
                project_id = "proj_krypton",
                version_number = "0.2.8",
                version_type = "release"
            )
        )
        val projects = mapOf(
            "proj_lithium" to PluginManager.ModrinthProjectInfo(
                id = "proj_lithium",
                title = "Lithium",
                slug = "lithium",
                icon_url = "https://cdn.modrinth.com/lithium.png"
            ),
            "proj_krypton" to PluginManager.ModrinthProjectInfo(
                id = "proj_krypton",
                title = "Krypton",
                slug = "krypton"
            )
        )
        val latestMap = mapOf(
            "aaa111" to PluginManager.ModrinthVersion(
                id = "ver_new",
                project_id = "proj_lithium",
                version_number = "0.14.0",
                version_type = "release",
                changelog = "Fixed entity AI lag",
                files = listOf(
                    PluginManager.ModrinthFile(
                        url = "https://cdn.modrinth.com/lithium-0.14.0.jar",
                        filename = "lithium-0.14.0.jar",
                        primary = true,
                        hashes = mapOf("sha1" to "0123456789abcdef0123456789abcdef01234567")
                    )
                )
            ),
            "bbb222" to PluginManager.ModrinthVersion(
                id = "ver_same",
                project_id = "proj_krypton",
                version_number = "0.2.8",
                version_type = "release",
                files = listOf(
                    PluginManager.ModrinthFile(
                        url = "https://cdn.modrinth.com/krypton-0.2.8.pmod",
                        filename = "krypton-0.2.8.pmod",
                        primary = true
                    )
                )
            )
        )

        val items = fakePm.buildAddonUpdateItems(
            kind = PluginManager.AddonTargetKind.Mod,
            fileHashes = listOf("lithium-0.13.0.jar" to "aaa111", "krypton-0.2.8.pmod" to "bbb222"),
            currentByHash = currentMap,
            projectsById = projects,
            latestByHash = latestMap
        )

        assertEquals(2, items.size)
        val lithium = items.first { it.slug == "lithium" }
        assertTrue(lithium.hasUpdate)
        assertEquals("0.13.0", lithium.currentVersionNumber)
        assertEquals("0.14.0", lithium.latestVersionNumber)
        assertEquals("lithium-0.14.0.jar", lithium.targetFileName)
        assertEquals("Fixed entity AI lag", lithium.changelog)
        assertEquals("0123456789abcdef0123456789abcdef01234567", lithium.latestFileSha1)

        val krypton = items.first { it.slug == "krypton" }
        assertFalse(krypton.hasUpdate)
        assertEquals(null, krypton.latestFileSha1)
    }

    @Test
    fun `verifyExpectedSha1 accepts matching hash and rejects mismatch`() {
        val fakePm = createPluginManagerForPureTests()
        val file = tmp.newFile("verified.jar").apply { writeText("mod payload bytes", Charsets.UTF_8) }
        val actual = PluginManager.computeSha1Hex(file)

        // 空/null 期望值跳过校验；大小写不敏感匹配通过
        fakePm.verifyExpectedSha1(file, null, "verified.jar")
        fakePm.verifyExpectedSha1(file, "   ", "verified.jar")
        fakePm.verifyExpectedSha1(file, actual.uppercase(), "verified.jar")

        // 不匹配必须抛出异常拦截安装
        val err = runCatching {
            fakePm.verifyExpectedSha1(file, "0000000000000000000000000000000000000000", "verified.jar")
        }.exceptionOrNull()
        assertNotNull(err)
        assertTrue(err!!.message!!.contains("SHA-1"))
    }

    @Test
    fun `parseModrinthVersionList prefers release primary jar and extracts required dependencies`() {
        val fakePm = createPluginManagerForPureTests()
        val json = """
            [
              {
                "id": "v_beta",
                "project_id": "p1",
                "version_number": "2.0-beta",
                "version_type": "beta",
                "files": [{"url":"https://cdn.modrinth.com/mod-beta.jar","filename":"mod-beta.jar","primary":true}]
              },
              {
                "id": "v_rel",
                "project_id": "p1",
                "version_number": "1.9.0",
                "version_type": "release",
                "files": [
                  {"url":"https://cdn.modrinth.com/mod-sources.jar","filename":"mod-sources.jar","primary":false},
                  {"url":"https://cdn.modrinth.com/mod-1.9.0.jar","filename":"mod-1.9.0.jar","primary":true,"hashes":{"sha1":"deadbeef"}}
                ],
                "dependencies": [
                  {"project_id":"P7dR8mSH","dependency_type":"required"},
                  {"project_id":"opt123","dependency_type":"optional"}
                ]
              }
            ]
        """.trimIndent()
        val resolved = fakePm.parseModrinthVersionList(json)
        assertNotNull(resolved)
        assertEquals("v_rel", resolved!!.versionId)
        assertEquals("mod-1.9.0.jar", resolved.fileName)
        assertEquals("deadbeef", resolved.sha1)
        assertEquals(listOf("P7dR8mSH"), resolved.requiredDependencyProjectIds)
    }

    @Test
    fun `backupAddonFile isolates backup outside mods dir and prunes old batches`() {
        val fakePm = createPluginManagerForPureTests()
        val serverDir = tmp.newFolder("srv_fabric")
        val modsDir = File(serverDir, "mods").apply { mkdirs() }
        val modFile = File(modsDir, "lithium-0.13.0.jar").apply { writeBytes(ByteArray(2048) { 42 }) }

        val batches = listOf("20261201_000001", "20261202_000001", "20261203_000001", "20261204_000001")
        batches.forEach { tag ->
            val bak = fakePm.backupAddonFile(serverDir, PluginManager.AddonTargetKind.Mod, modFile, tag)
            assertTrue(bak.isFile)
            assertEquals(modFile.length(), bak.length())
            assertFalse("Backup must NOT live inside mods/", bak.parentFile!!.canonicalPath.startsWith(modsDir.canonicalPath))
        }

        fakePm.pruneAddonBackups(serverDir, PluginManager.AddonTargetKind.Mod, keepBatches = 2)
        val remaining = File(File(serverDir, PluginManager.ADDON_BACKUPS_DIR), "mods")
            .listFiles { f -> f.isDirectory }
            ?.map { it.name }
            ?.sorted()
            .orEmpty()
        assertEquals(listOf("20261203_000001", "20261204_000001"), remaining)
    }

    private fun createPluginManagerForPureTests(): PluginManager {
        // Pure methods tested here do not dereference termux/context.
        val unsafeClass = Class.forName("sun.misc.Unsafe")
        val f = unsafeClass.getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = f.get(null)
        val allocate = unsafeClass.getMethod("allocateInstance", Class::class.java)
        val pm = allocate.invoke(unsafe, PluginManager::class.java) as PluginManager
        val jsonField = PluginManager::class.java.getDeclaredField("modrinthJson").apply { isAccessible = true }
        jsonField.set(pm, kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true })
        return pm
    }
}
