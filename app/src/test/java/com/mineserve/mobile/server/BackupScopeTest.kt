package com.mineserve.mobile.server

import com.mineserve.mobile.data.BackupScopeItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

class BackupScopeTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `BackupScopeItem code encoding and decoding round-trip`() {
        val selected = setOf(BackupScopeItem.Addons, BackupScopeItem.Worlds, BackupScopeItem.Configs)
        val codes = BackupScopeItem.toCodes(selected)
        assertEquals("WCA", codes)
        assertEquals(selected, BackupScopeItem.fromCodes(codes))
        assertEquals("WCAKO", BackupScopeItem.toCodes(BackupScopeItem.entries.toSet()))
    }

    @Test
    fun `classifyTopLevelEntries accurately separates Java server entries and excludes logs and locks`() {
        val dir = tempFolder.newFolder("java-server")
        File(dir, "server.properties").writeText("level-name=survival\nserver-port=25565\n")
        File(dir, "whitelist.json").writeText("[]")
        File(dir, "config/fabric.toml").apply { parentFile?.mkdirs(); writeText("ok=true") }
        File(dir, "survival/level.dat").apply { parentFile?.mkdirs(); writeText("world-data") }
        File(dir, "survival_nether/level.dat").apply { parentFile?.mkdirs(); writeText("nether-data") }
        File(dir, "mods/lithium.jar").apply { parentFile?.mkdirs(); writeText("mod-bytes") }
        File(dir, "server.jar").writeText("jar-bytes")
        File(dir, "libraries/asm.jar").apply { parentFile?.mkdirs(); writeText("lib-bytes") }
        File(dir, "custom_notes.txt").writeText("notes")
        // Excluded entries
        File(dir, "logs/latest.log").apply { parentFile?.mkdirs(); writeText("log") }
        File(dir, "session.lock").writeText("lock")
        File(dir, "survival.bak.2026-01-01").apply { mkdirs() }
        File(dir, ".addon-backups/old.jar").apply { parentFile?.mkdirs(); writeText("old") }

        val manager = BackupManager(null)
        val preview = manager.inspectScopeEntriesInDir(dir)

        assertTrue(preview.items[BackupScopeItem.Worlds]!!.matchedEntries.containsAll(listOf("survival/", "survival_nether/")))
        assertTrue(preview.items[BackupScopeItem.Configs]!!.matchedEntries.containsAll(listOf("server.properties", "whitelist.json", "config/")))
        assertEquals(listOf("mods/"), preview.items[BackupScopeItem.Addons]!!.matchedEntries)
        assertTrue(preview.items[BackupScopeItem.Core]!!.matchedEntries.containsAll(listOf("server.jar", "libraries/")))
        assertEquals(listOf("custom_notes.txt"), preview.items[BackupScopeItem.OtherFiles]!!.matchedEntries)

        val allMatched = preview.items.values.flatMap { it.matchedEntries }
        assertFalse(allMatched.any { it.contains("logs") || it.contains("session.lock") || it.contains(".bak.") || it.contains(".addon-backups") })

        // worldTargetNames must also include custom level-name and its dimensions so "Worlds only" backup stays consistent with preview
        val worldTargets = manager.worldTargetNames(dir)
        assertTrue(worldTargets.containsAll(listOf("survival", "survival_nether", "survival_the_end")))
    }

    @Test
    fun `custom scope backup and safe overlay merge restore preserves unchecked worlds and core`() {
        val dir = tempFolder.newFolder("merge-restore-server")
        File(dir, "world/level.dat").apply { parentFile?.mkdirs(); writeText("precious-world-v2") }
        File(dir, "server.properties").writeText("motd=Original")
        File(dir, "mods/mod-a.jar").apply { parentFile?.mkdirs(); writeText("v1") }
        File(dir, "server.jar").writeText("core-binary")

        val manager = BackupManager(null)
        val zipFile = File(tempFolder.root, "custom_merge-restore-server_2026-12-27_12-00-00_Fabric_CA_手动.zip")

        // Back up ONLY Configs + Addons (NOT Worlds, NOT Core)
        assertTrue(manager.zipSelectedScopeInDir(dir, setOf(BackupScopeItem.Configs, BackupScopeItem.Addons), zipFile))
        assertTrue(manager.validateZipFile(zipFile))

        // Verify zip contains manifest, server.properties, mods/mod-a.jar — and NOT world/ or server.jar
        ZipFile(zipFile).use { zip ->
            val names = zip.entries().toList().map { it.name }
            assertTrue(".minexa-backup-manifest.json" in names)
            assertTrue("server.properties" in names)
            assertTrue("mods/mod-a.jar" in names)
            assertFalse(names.any { it.startsWith("world/") })
            assertFalse("server.jar" in names)
        }

        // Mutate server files after backup
        File(dir, "world/level.dat").writeText("precious-world-v3-newer")
        File(dir, "server.properties").writeText("motd=BrokenChange")
        File(dir, "mods/mod-a.jar").writeText("v2-broken")
        File(dir, "mods/mod-extra.jar").writeText("unwanted")

        // Safe overlay merge restore
        assertTrue(manager.restoreCustomFromZip(zipFile, dir))

        // Restored items revert cleanly to backup state
        assertEquals("motd=Original", File(dir, "server.properties").readText())
        assertEquals("v1", File(dir, "mods/mod-a.jar").readText())
        assertFalse(File(dir, "mods/mod-extra.jar").exists())
        // Manifest must NOT be extracted into server directory
        assertFalse(File(dir, ".minexa-backup-manifest.json").exists())
        // Unchecked world & core MUST remain untouched!
        assertEquals("precious-world-v3-newer", File(dir, "world/level.dat").readText())
        assertEquals("core-binary", File(dir, "server.jar").readText())
        // Temporary .bak.* backup entries must be cleaned up after successful restore
        assertFalse(dir.listFiles().orEmpty().any { ".bak." in it.name })
    }

    @Test
    fun `parseExternalBackup parses custom scope filename with scope codes`() {
        val manager = BackupManager(null)
        val info = manager.parseExternalBackup("custom_server-20261227-fabric-a1b2_2026-12-27_12-30-00_Fabric_WCA_自动.zip")

        assertEquals(BackupManager.BackupKind.Custom, info.kind)
        assertEquals("server-20261227-fabric-a1b2", info.dirName)
        assertEquals("Fabric", info.coreTag)
        assertEquals(BackupManager.BackupOrigin.Automatic, info.origin)
        assertEquals(setOf(BackupScopeItem.Worlds, BackupScopeItem.Configs, BackupScopeItem.Addons), info.scopeItems)
    }
}
