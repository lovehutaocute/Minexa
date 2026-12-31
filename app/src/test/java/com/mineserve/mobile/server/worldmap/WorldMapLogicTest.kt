package com.mineserve.mobile.server.worldmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.DeflaterOutputStream

class WorldMapLogicTest {

    @Test
    fun convertPortalCoords_handlesOverworldNetherAndEnd() {
        val toNether = WorldMapLogic.convertPortalCoords(WorldDimension.Overworld, 800, -160)
        assertEquals(WorldDimension.Nether to (100 to -20), toNether)

        val toOverworld = WorldMapLogic.convertPortalCoords(WorldDimension.Nether, -10, 25)
        assertEquals(WorldDimension.Overworld to (-80 to 200), toOverworld)

        assertNull(WorldMapLogic.convertPortalCoords(WorldDimension.End, 0, 0))
    }

    @Test
    fun resolveWaypointCapabilities_adaptsAcrossAllVersions() {
        val v114 = WorldMapLogic.resolveWaypointCapabilities("1.14.4")
        assertTrue(v114.supportsTellrawCard)
        assertTrue(v114.supportsActionBarGuide)
        assertFalse(v114.supportsLodestoneCompass)
        assertFalse(v114.supportsLocatorBar)

        val v1204 = WorldMapLogic.resolveWaypointCapabilities("1.20.4")
        assertTrue(v1204.supportsLodestoneCompass)
        assertFalse(v1204.supportsLocatorBar)

        val v1216 = WorldMapLogic.resolveWaypointCapabilities("1.21.6")
        assertTrue(v1216.supportsLodestoneCompass)
        assertTrue(v1216.supportsLocatorBar)

        val v261 = WorldMapLogic.resolveWaypointCapabilities("26.1")
        assertTrue(v261.supportsLocatorBar)
    }

    @Test
    fun commandBuilders_generateValidMultiVersionCommands() {
        val wp = MapWaypoint(name = "主基地", dimension = WorldDimension.Overworld, x = 120, y = 70, z = -80, kind = WaypointKind.Home, isHome = true)

        val tellraw = WorldMapLogic.buildTellrawWaypointCommand(wp, "@a")
        assertTrue(tellraw.startsWith("tellraw @a "))
        assertTrue(tellraw.contains("主基地"))
        assertTrue(tellraw.contains("120 70 -80"))

        val actionBar = WorldMapLogic.buildActionBarGuideCommand("Steve", 0.0, 0.0, wp)
        assertTrue(actionBar.startsWith("title Steve actionbar "))
        assertTrue(actionBar.contains("东北"))

        val compassOld = WorldMapLogic.buildLodestoneCompassCommand("Steve", wp, "1.20.4")
        assertTrue(compassOld.contains("LodestonePos:{X:120,Y:70,Z:-80}"))

        val compassNew = WorldMapLogic.buildLodestoneCompassCommand("Steve", wp, "1.21.4")
        assertTrue(compassNew.contains("minecraft:lodestone_tracker"))

        val locator = WorldMapLogic.buildLocatorBarWaypointCommand(wp)
        assertTrue(locator.contains("locator_bar_icon"))
    }

    @Test
    fun formatMcDayTime_convertsTicksAccurately() {
        assertEquals("06:00", WorldMapLogic.formatMcDayTime(0L))
        assertEquals("12:00", WorldMapLogic.formatMcDayTime(6000L))
        assertEquals("18:00", WorldMapLogic.formatMcDayTime(12000L))
        assertEquals("00:00", WorldMapLogic.formatMcDayTime(18000L))
    }

    @Test
    fun waypointStore_persistsAndSortsHomeFirst() {
        val tmpDir = Files.createTempDirectory("wm_wp_test").toFile()
        try {
            val p1 = MapWaypoint(name = "矿洞", x = 10, z = 20, kind = WaypointKind.Mine, createdAtMs = 1000L)
            val home = MapWaypoint(name = "家", x = 0, z = 0, kind = WaypointKind.Home, isHome = true, createdAtMs = 500L)
            WorldMapWaypointStore.upsert(tmpDir, p1)
            val list = WorldMapWaypointStore.upsert(tmpDir, home)
            assertEquals(2, list.size)
            assertEquals("家", list[0].name)
            assertTrue(list[0].isHome)

            val afterDel = WorldMapWaypointStore.delete(tmpDir, p1.id)
            assertEquals(1, afterDel.size)
            assertEquals("家", afterDel[0].name)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun anvilTileRenderer_rendersSyntheticMcaChunkAndDetectsPrunable() {
        val tmpDir = Files.createTempDirectory("wm_mca_test").toFile()
        try {
            val mca = File(tmpDir, "r.0.0.mca")
            val chunkNbt = buildMinimalChunkNbt(inhabitedTime = 50L, sectionY = 4, blockName = "minecraft:grass_block")
            val compressed = ByteArrayOutputStream().apply {
                DeflaterOutputStream(this).use { it.write(chunkNbt) }
            }.toByteArray()

            // 8192 header + 4096 sector for chunk (0,0) at sector 2
            val fileBytes = ByteArray(8192 + 4096)
            // Chunk 0 header: offset=2 (3 bytes), sectorCount=1 (1 byte)
            fileBytes[2] = 2
            fileBytes[3] = 1
            // Sector 2 payload: length (4 bytes), compression=2 (1 byte), compressed bytes
            val payloadLen = compressed.size + 1
            fileBytes[8192] = ((payloadLen ushr 24) and 0xFF).toByte()
            fileBytes[8193] = ((payloadLen ushr 16) and 0xFF).toByte()
            fileBytes[8194] = ((payloadLen ushr 8) and 0xFF).toByte()
            fileBytes[8195] = (payloadLen and 0xFF).toByte()
            fileBytes[8196] = 2
            System.arraycopy(compressed, 0, fileBytes, 8197, compressed.size)
            mca.writeBytes(fileBytes)

            val rendered = AnvilTileRenderer.renderRegionFile(mca, WorldDimension.Overworld)
            assertEquals(1, rendered.renderedChunks)
            assertEquals(1, rendered.prunableChunks)
            assertNotEquals(0, rendered.terrainPixels[0])
            assertEquals(4 * 16 + 15 + 1, rendered.safeTeleportY(0, 0, WorldDimension.Overworld))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    private fun buildMinimalChunkNbt(inhabitedTime: Long, sectionY: Int, blockName: String): ByteArray {
        val baos = ByteArrayOutputStream()
        val dos = DataOutputStream(baos)
        // Root Compound ""
        dos.writeByte(10); dos.writeShort(0)
        // DataVersion = 3955 (1.21)
        dos.writeByte(3); dos.writeUTF("DataVersion"); dos.writeInt(3955)
        // InhabitedTime
        dos.writeByte(4); dos.writeUTF("InhabitedTime"); dos.writeLong(inhabitedTime)
        // sections: List of 1 Compound
        dos.writeByte(9); dos.writeUTF("sections"); dos.writeByte(10); dos.writeInt(1)
        // section[0]
        dos.writeByte(1); dos.writeUTF("Y"); dos.writeByte(sectionY)
        // block_states compound
        dos.writeByte(10); dos.writeUTF("block_states")
        // palette: List of 1 Compound
        dos.writeByte(9); dos.writeUTF("palette"); dos.writeByte(10); dos.writeInt(1)
        dos.writeByte(8); dos.writeUTF("Name"); dos.writeUTF(blockName)
        dos.writeByte(0) // end palette entry
        dos.writeByte(0) // end block_states
        dos.writeByte(0) // end section[0]
        dos.writeByte(0) // end root
        dos.flush()
        return baos.toByteArray()
    }
}
