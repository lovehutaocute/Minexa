package com.mineserve.mobile.server

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.DeflaterOutputStream
import kotlin.math.ceil

class ChunkOptimizerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun extractsInhabitedTimeFromRootAndNestedLevelCompound() {
        val modernPayload = zlibNbt(rootName = "") { out ->
            out.writeByte(8) // TAG_String
            out.writeUTF("Status")
            out.writeUTF("minecraft:full")

            out.writeByte(4) // TAG_Long
            out.writeUTF("InhabitedTime")
            out.writeLong(2400L)

            out.writeByte(0)
        }
        assertEquals(2400L, ChunkOptimizer.extractInhabitedTimeOrNull(modernPayload, 2))

        val legacyPayload = zlibNbt(rootName = "") { out ->
            out.writeByte(10) // Level compound
            out.writeUTF("Level")
            out.writeByte(9) // List of Int (skip test)
            out.writeUTF("Biomes")
            out.writeByte(3)
            out.writeInt(3)
            out.writeInt(1)
            out.writeInt(2)
            out.writeInt(3)
            out.writeByte(4) // TAG_Long
            out.writeUTF("InhabitedTime")
            out.writeLong(150L)
            out.writeByte(0)
            out.writeByte(0)
        }
        assertEquals(150L, ChunkOptimizer.extractInhabitedTimeOrNull(legacyPayload, 2))
    }

    @Test
    fun unsupportedOrExternalCompressionReturnsNullForFailSafeKeep() {
        val raw = zlibNbt(rootName = "") { out ->
            out.writeByte(4)
            out.writeUTF("InhabitedTime")
            out.writeLong(0L)
            out.writeByte(0)
        }
        assertNull(ChunkOptimizer.extractInhabitedTimeOrNull(raw, 4)) // e.g. LZ4
        assertNull(ChunkOptimizer.extractInhabitedTimeOrNull(byteArrayOf(1, 2, 3), 2))
    }

    @Test
    fun dryRunPreviewsAndOptimizePrunesLowInhabitedChunksWhileCompacting() = runBlocking {
        val worldDir = tempFolder.newFolder("world")
        val regionDir = File(worldDir, "region").apply { mkdirs() }
        val entitiesDir = File(worldDir, "entities").apply { mkdirs() }
        val poiDir = File(worldDir, "poi").apply { mkdirs() }

        val mcaA = File(regionDir, "r.0.0.mca")
        val keepChunk = zlibChunk(5000L, timestamp = 111)
        val pruneChunk = zlibChunk(50L, timestamp = 222)
        writeMca(mcaA, listOf(0 to keepChunk, 5 to pruneChunk))

        val mcaEmptyAfterPrune = File(regionDir, "r.1.0.mca")
        writeMca(mcaEmptyAfterPrune, listOf(10 to zlibChunk(0L, timestamp = 333)))
        File(entitiesDir, "r.1.0.mca").writeBytes(ByteArray(32))
        File(poiDir, "r.1.0.mca").writeBytes(ByteArray(32))

        val preview = ChunkOptimizer.optimizeWorld(listOf(worldDir), thresholdTicks = 200L, dryRun = true)
        assertTrue(preview.dryRun)
        assertEquals(2, preview.scannedRegions)
        assertEquals(3, preview.scannedChunks)
        assertEquals(2, preview.prunedChunks)
        assertEquals(1, preview.deletedRegions)
        assertTrue(mcaA.exists())
        assertTrue(mcaEmptyAfterPrune.exists())
        assertTrue(File(entitiesDir, "r.1.0.mca").exists())

        val result = ChunkOptimizer.optimizeWorld(listOf(worldDir), thresholdTicks = 200L, dryRun = false)
        assertFalse(result.dryRun)
        assertEquals(2, result.scannedRegions)
        assertEquals(3, result.scannedChunks)
        assertEquals(2, result.prunedChunks)
        assertEquals(1, result.deletedRegions)
        assertTrue(result.savedBytes > 0L)
        assertTrue(mcaA.exists())
        assertFalse(mcaEmptyAfterPrune.exists())
        assertFalse(File(entitiesDir, "r.1.0.mca").exists())
        assertFalse(File(poiDir, "r.1.0.mca").exists())

        // Remaining chunk in r.0.0.mca should still parse cleanly and match kept inhabited time
        val secondRun = ChunkOptimizer.optimizeWorld(listOf(worldDir), thresholdTicks = 200L, dryRun = true)
        assertEquals(1, secondRun.scannedChunks)
        assertEquals(0, secondRun.prunedChunks)
    }

    @Test
    fun chunkMissingInhabitedTimeReturnsNullAndIsPreservedFailSafe() = runBlocking {
        val noInhabitedPayload = zlibNbt(rootName = "") { out ->
            out.writeByte(8) // TAG_String
            out.writeUTF("Status")
            out.writeUTF("minecraft:structure_starts")
            out.writeByte(0)
        }
        assertNull(ChunkOptimizer.extractInhabitedTimeOrNull(noInhabitedPayload, 2))

        val worldDir = tempFolder.newFolder("world_missing_tag")
        val regionDir = File(worldDir, "region").apply { mkdirs() }
        val mca = File(regionDir, "r.0.0.mca")
        writeMca(mca, listOf(0 to Triple(111, 2.toByte(), noInhabitedPayload)))

        val res = ChunkOptimizer.optimizeWorld(listOf(worldDir), thresholdTicks = 10_000L, dryRun = false)
        assertEquals(1, res.scannedRegions)
        assertEquals(1, res.scannedChunks)
        assertEquals(0, res.prunedChunks)
        assertEquals(0, res.deletedRegions)
        assertTrue(mca.exists())
    }

    @Test
    fun corruptRegionWithOutOfBoundsOffsetsIsPreservedFailSafeAndReported() = runBlocking {
        val worldDir = tempFolder.newFolder("world_corrupt")
        val regionDir = File(worldDir, "region").apply { mkdirs() }
        val mca = File(regionDir, "r.0.0.mca")
        // Write 8KB header pointing chunk 0 to out-of-bounds sector 99999
        RandomAccessFile(mca, "rw").use { raf ->
            val hdr = ByteArray(8192)
            hdr[0] = 0x01; hdr[1] = 0x86.toByte(); hdr[2] = 0x9F.toByte(); hdr[3] = 0x01
            raf.write(hdr)
        }

        val res = ChunkOptimizer.optimizeWorld(listOf(worldDir), thresholdTicks = 10_000L, dryRun = false)
        assertEquals(1, res.scannedRegions)
        assertEquals(1, res.skippedChunks)
        assertEquals(1, res.failedRegions)
        assertEquals(0, res.deletedRegions)
        assertEquals(0, res.prunedChunks)
        assertTrue(mca.exists())
    }

    private fun zlibChunk(inhabitedTicks: Long, timestamp: Int): Triple<Int, Byte, ByteArray> {
        val payload = zlibNbt(rootName = "") { out ->
            out.writeByte(4)
            out.writeUTF("InhabitedTime")
            out.writeLong(inhabitedTicks)
            out.writeByte(0)
        }
        return Triple(timestamp, 2.toByte(), payload)
    }

    private fun zlibNbt(rootName: String, writer: (DataOutputStream) -> Unit): ByteArray {
        val raw = ByteArrayOutputStream()
        DataOutputStream(raw).use { out ->
            out.writeByte(10)
            out.writeUTF(rootName)
            writer(out)
        }
        val compressed = ByteArrayOutputStream()
        DeflaterOutputStream(compressed).use { it.write(raw.toByteArray()) }
        return compressed.toByteArray()
    }

    private fun writeMca(file: File, entries: List<Pair<Int, Triple<Int, Byte, ByteArray>>>) {
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(0)
            val header = ByteArray(8192)
            var currentSector = 2
            raf.seek(8192)

            for ((index, data) in entries) {
                val (timestamp, compression, payload) = data
                val rawLen = payload.size + 1
                val neededBytes = rawLen + 4
                val neededSectors = ceil(neededBytes / 4096.0).toInt()

                val loc = index * 4
                header[loc] = ((currentSector shr 16) and 0xFF).toByte()
                header[loc + 1] = ((currentSector shr 8) and 0xFF).toByte()
                header[loc + 2] = (currentSector and 0xFF).toByte()
                header[loc + 3] = (neededSectors and 0xFF).toByte()

                val ts = 4096 + loc
                header[ts] = ((timestamp shr 24) and 0xFF).toByte()
                header[ts + 1] = ((timestamp shr 16) and 0xFF).toByte()
                header[ts + 2] = ((timestamp shr 8) and 0xFF).toByte()
                header[ts + 3] = (timestamp and 0xFF).toByte()

                raf.writeInt(rawLen)
                raf.writeByte(compression.toInt() and 0xFF)
                raf.write(payload)
                val pad = neededSectors * 4096 - neededBytes
                if (pad > 0) raf.write(ByteArray(pad))
                currentSector += neededSectors
            }
            raf.seek(0)
            raf.write(header)
        }
    }
}
