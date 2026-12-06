package com.mineserve.mobile.server

import com.mineserve.mobile.data.ServerCore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ServerLaunchFilesTest {

    private fun tempDir(name: String): File =
        Files.createTempDirectory("mcs-launch-" + name).toFile().apply { deleteOnExit() }

    @Test
    fun parsesModrinthManifestAndSkipsUnsupportedServerFiles() {
        val raw = """
            {
              "name": "My Fabric Pack",
              "dependencies": {
                "minecraft": "1.20.1",
                "fabric-loader": "0.15.11"
              },
              "files": [
                {
                  "path": "mods/sodium.jar",
                  "env": { "client": "required", "server": "unsupported" },
                  "downloads": ["https://example.com/sodium.jar"],
                  "hashes": { "sha1": "abc" }
                },
                {
                  "path": "mods/lithium.jar",
                  "env": { "client": "optional", "server": "required" },
                  "downloads": ["https://example.com/lithium.jar"],
                  "hashes": { "sha1": "def" }
                }
              ]
            }
        """.trimIndent()

        val parsed = ServerLaunchFiles.parseModrinthManifest(raw)
        assertEquals(ServerCore.Fabric, parsed.core)
        assertEquals("1.20.1", parsed.mcVersion)
        assertEquals("0.15.11", parsed.loaderVersion)
        assertEquals(1, parsed.skippedClientOnlyCount)
        assertEquals(1, parsed.files.size)
        assertEquals("mods/lithium.jar", parsed.files.first().relativePath)
    }

    @Test
    fun parsesCurseForgeManifestAndIgnoresBdsManifest() {
        val cf = """
            {
              "manifestType": "minecraftModpack",
              "name": "CF NeoForge Pack",
              "overrides": "overrides",
              "minecraft": {
                "version": "1.21.1",
                "modLoaders": [{ "id": "neoforge-21.1.73", "primary": true }]
              },
              "files": [{ "projectID": 123, "fileID": 456, "required": true }]
            }
        """.trimIndent()
        val parsed = ServerLaunchFiles.parseCurseForgeManifest(cf)!!
        assertEquals(ServerCore.NeoForge, parsed.core)
        assertEquals("1.21.1", parsed.mcVersion)
        assertEquals("21.1.73", parsed.loaderVersion)
        assertEquals(1, parsed.files.size)

        val bdsManifest = """{ "format_version": 2, "header": { "name": "pack" }, "modules": [] }"""
        assertNull(ServerLaunchFiles.parseCurseForgeManifest(bdsManifest))
    }

    @Test
    fun appliesOverridesWithServerOverridesPrecedence() {
        val dir = tempDir("overrides")
        File(dir, "overrides/config/a.toml").apply { parentFile.mkdirs(); writeText("client") }
        File(dir, "server-overrides/config/a.toml").apply { parentFile.mkdirs(); writeText("server") }
        File(dir, "client-overrides/shader.txt").apply { parentFile.mkdirs(); writeText("ignore") }

        val applied = ServerLaunchFiles.applyOverrideDirectories(dir)
        assertEquals(2, applied)
        assertEquals("server", File(dir, "config/a.toml").readText())
        assertFalse(File(dir, "overrides").exists())
        assertFalse(File(dir, "server-overrides").exists())
        assertFalse(File(dir, "client-overrides").exists())
    }

    @Test
    fun generatesStartScriptAndUserJvmArgsWithoutOverwritingExisting() {
        val forgeDir = tempDir("forge-gen")
        val unixArgs = "libraries/net/minecraftforge/forge/1.20.1-47.2.0/unix_args.txt"
        val created = ServerLaunchFiles.ensureLaunchFiles(
            forgeDir,
            ServerCoreDetector.Detection(ServerCore.Forge, "1.20.1", serverFile = unixArgs)
        )
        assertTrue(created.contains("user_jvm_args.txt"))
        assertTrue(created.contains("start.sh"))
        assertTrue(File(forgeDir, "start.sh").readText().contains(unixArgs))

        val existingDir = tempDir("existing-run")
        val runSh = File(existingDir, "run.sh").apply { writeText("#!/bin/sh\necho custom\n") }
        val created2 = ServerLaunchFiles.ensureLaunchFiles(
            existingDir,
            ServerCoreDetector.Detection(ServerCore.Paper, "1.21.4", serverFile = "paper.jar")
        )
        assertTrue(created2.isEmpty())
        assertEquals("#!/bin/sh\necho custom\n", runSh.readText())
        assertFalse(File(existingDir, "start.sh").exists())
    }
}
