package com.mineserve.mobile.server

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import kotlin.math.ceil

/**
 * Pure-Kotlin Anvil `.mca` region optimizer for Minecraft Java worlds.
 *
 * Scans chunk `InhabitedTime` tags via a streaming NBT reader (no full NBT DOM allocation)
 * and strips chunks whose `InhabitedTime <= thresholdTicks`, compacting remaining sectors
 * atomically via temporary `.opt` files.
 *
 * Fail-safe contract:
 * - Chunks missing `InhabitedTime`, using unsupported compression (e.g., LZ4/external `.mcc`),
 *   or failing NBT parsing are always preserved (`null` return).
 * - Region files with any corrupt/out-of-bounds/oversized chunk entry are left untouched
 *   (never compacted or deleted) and accounted for in [OptimizeResult.failedRegions] /
 *   [OptimizeResult.skippedChunks].
 */
object ChunkOptimizer {

    private const val TAG = "ChunkOptimizer"
    private const val SECTOR_SIZE = 4096
    private const val HEADER_SIZE = 8192
    private const val CHUNK_COUNT = 1024
    private const val MAX_NBT_DEPTH = 20
    private const val MAX_CHUNK_PAYLOAD_BYTES = 16 * 1024 * 1024
    private const val MAX_SECTORS_PER_CHUNK = 255
    private const val INHABITED_TIME_NOT_FOUND = Long.MIN_VALUE

    enum class PrunePreset(val ticks: Long) {
        UNINHABITED(0L),
        UNDER_10_SEC(200L),
        UNDER_1_MIN(1_200L),
        UNDER_5_MIN(6_000L),
        UNDER_15_MIN(18_000L)
    }

    data class OptimizeResult(
        val scannedRegions: Int,
        val scannedChunks: Int,
        val prunedChunks: Int,
        val deletedRegions: Int,
        val bytesBefore: Long,
        val bytesAfter: Long,
        val dryRun: Boolean = false,
        val skippedChunks: Int = 0,
        val failedRegions: Int = 0
    ) {
        val savedBytes: Long get() = (bytesBefore - bytesAfter).coerceAtLeast(0L)
    }

    /**
     * Collects all Anvil `region/` directories belonging to a world (Overworld + vanilla/Paper Nether & End).
     */
    fun collectRegionDirs(worldRoots: List<File>): List<File> {
        val dirs = LinkedHashSet<File>()
        for (root in worldRoots) {
            if (!root.isDirectory) continue
            listOf(
                File(root, "dimensions/minecraft/overworld/region"),
                File(root, "dimensions/minecraft/the_nether/region"),
                File(root, "dimensions/minecraft/the_end/region"),
                File(root, "region"),
                File(root, "DIM-1/region"),
                File(root, "DIM1/region")
            ).filterTo(dirs) { it.isDirectory }
        }
        return dirs.toList()
    }

    suspend fun optimizeWorld(
        worldRoots: List<File>,
        thresholdTicks: Long,
        dryRun: Boolean = false,
        onProgress: (phase: String, percent: Int) -> Unit = { _, _ -> }
    ): OptimizeResult = withContext(Dispatchers.IO) {
        val regionDirs = collectRegionDirs(worldRoots)
        val mcaFiles = regionDirs.flatMap { dir ->
            dir.listFiles { f -> f.isFile && f.name.endsWith(".mca") && f.length() >= HEADER_SIZE }
                ?.toList()
                .orEmpty()
        }

        if (mcaFiles.isEmpty()) {
            onProgress("Done", 100)
            return@withContext OptimizeResult(0, 0, 0, 0, 0L, 0L, dryRun)
        }

        val totalBytesBefore = mcaFiles.sumOf { it.length() }
        var scannedRegions = 0
        var totalScannedChunks = 0
        var totalPrunedChunks = 0
        var totalSkippedChunks = 0
        var deletedRegions = 0
        var failedRegions = 0
        var estimatedDryRunBytesAfter = 0L

        for ((index, mcaFile) in mcaFiles.withIndex()) {
            currentCoroutineContext().ensureActive()
            val percent = ((index.toDouble() / mcaFiles.size) * 100).toInt().coerceIn(0, 99)
            onProgress("${mcaFile.name} (${index + 1}/${mcaFiles.size})", percent)

            try {
                val stats = optimizeSingleRegion(mcaFile, thresholdTicks, dryRun)
                scannedRegions++
                totalScannedChunks += stats.scannedChunks
                totalPrunedChunks += stats.prunedChunks
                totalSkippedChunks += stats.skippedChunks
                if (stats.failedRegion) {
                    failedRegions++
                }
                if (stats.wasDeleted) {
                    deletedRegions++
                    if (!dryRun) {
                        cleanupCompanionFiles(mcaFile)
                    }
                }
                if (dryRun) {
                    estimatedDryRunBytesAfter += stats.estimatedBytesAfter
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failedRegions++
                logWarn("Failed optimizing region ${mcaFile.name}: ${e.message}")
                if (dryRun) {
                    estimatedDryRunBytesAfter += mcaFile.length()
                }
            }
        }

        val totalBytesAfter = if (dryRun) {
            estimatedDryRunBytesAfter.coerceAtMost(totalBytesBefore)
        } else {
            regionDirs.sumOf { dir ->
                dir.listFiles { f -> f.isFile && f.name.endsWith(".mca") }
                    ?.sumOf { it.length() }
                    ?: 0L
            }
        }

        onProgress("Done", 100)
        OptimizeResult(
            scannedRegions = scannedRegions,
            scannedChunks = totalScannedChunks,
            prunedChunks = totalPrunedChunks,
            deletedRegions = deletedRegions,
            bytesBefore = totalBytesBefore,
            bytesAfter = totalBytesAfter,
            dryRun = dryRun,
            skippedChunks = totalSkippedChunks,
            failedRegions = failedRegions
        )
    }

    private data class RegionOptimizeResult(
        val scannedChunks: Int,
        val prunedChunks: Int,
        val skippedChunks: Int,
        val failedRegion: Boolean,
        val wasDeleted: Boolean,
        val estimatedBytesAfter: Long
    )

    private class ChunkData(
        val index: Int,
        val timestamp: Int,
        val compressionType: Byte,
        val payload: ByteArray
    )

    private fun optimizeSingleRegion(
        mcaFile: File,
        thresholdTicks: Long,
        dryRun: Boolean
    ): RegionOptimizeResult {
        val originalLength = mcaFile.length()
        if (!mcaFile.exists() || originalLength < HEADER_SIZE) {
            return RegionOptimizeResult(0, 0, 0, failedRegion = true, wasDeleted = false, estimatedBytesAfter = originalLength)
        }

        val headerBuffer = ByteArray(HEADER_SIZE)
        val chunksToKeep = ArrayList<ChunkData>(256)
        var scannedCount = 0
        var prunedCount = 0
        var skippedCount = 0
        var keptSectors = 0

        RandomAccessFile(mcaFile, "r").use { raf ->
            raf.readFully(headerBuffer)

            for (i in 0 until CHUNK_COUNT) {
                val locOffset = i * 4
                val sectorOffset = ((headerBuffer[locOffset].toInt() and 0xFF) shl 16) or
                    ((headerBuffer[locOffset + 1].toInt() and 0xFF) shl 8) or
                    (headerBuffer[locOffset + 2].toInt() and 0xFF)
                val sectorCount = headerBuffer[locOffset + 3].toInt() and 0xFF
                if (sectorOffset == 0 || sectorCount == 0) continue

                scannedCount++
                val chunkBytePos = sectorOffset.toLong() * SECTOR_SIZE
                if (sectorOffset < 2 || chunkBytePos + 5L > originalLength) {
                    skippedCount++
                    continue
                }

                raf.seek(chunkBytePos)
                val length = raf.readInt()
                val compressionType = raf.readByte()
                if (length < 1 || length > MAX_CHUNK_PAYLOAD_BYTES || chunkBytePos + 4L + length > originalLength) {
                    skippedCount++
                    continue
                }

                val payload = if (length > 1) {
                    ByteArray(length - 1).also { raf.readFully(it) }
                } else {
                    ByteArray(0)
                }

                val compressionInt = compressionType.toInt() and 0xFF
                val isExternal = (compressionInt and 0x80) != 0
                val inhabitedTime = if (isExternal) null else extractInhabitedTimeOrNull(payload, compressionInt)

                if (inhabitedTime != null && inhabitedTime <= thresholdTicks) {
                    prunedCount++
                } else {
                    val neededBytes = payload.size + 5
                    val neededSectors = ceil(neededBytes.toDouble() / SECTOR_SIZE).toInt()
                    if (neededSectors !in 1..MAX_SECTORS_PER_CHUNK) {
                        skippedCount++
                        continue
                    }
                    val tsOffset = 4096 + (i * 4)
                    val timestamp = ((headerBuffer[tsOffset].toInt() and 0xFF) shl 24) or
                        ((headerBuffer[tsOffset + 1].toInt() and 0xFF) shl 16) or
                        ((headerBuffer[tsOffset + 2].toInt() and 0xFF) shl 8) or
                        (headerBuffer[tsOffset + 3].toInt() and 0xFF)
                    keptSectors += neededSectors
                    chunksToKeep.add(ChunkData(i, timestamp, compressionType, payload))
                }
            }
        }

        // Fail-safe: any corrupt/out-of-bounds/oversized entry aborts rewrite & delete so original region is preserved.
        if (skippedCount > 0) {
            logWarn("Skipping ${mcaFile.name}: $skippedCount corrupt/oversized chunk(s) preserved fail-safe")
            return RegionOptimizeResult(
                scannedChunks = scannedCount,
                prunedChunks = 0,
                skippedChunks = skippedCount,
                failedRegion = true,
                wasDeleted = false,
                estimatedBytesAfter = originalLength
            )
        }

        if (scannedCount == 0 || chunksToKeep.isEmpty()) {
            if (!dryRun && mcaFile.exists()) {
                mcaFile.delete()
            }
            return RegionOptimizeResult(scannedCount, prunedCount, 0, failedRegion = false, wasDeleted = true, estimatedBytesAfter = 0L)
        }

        if (prunedCount == 0) {
            return RegionOptimizeResult(scannedCount, 0, 0, failedRegion = false, wasDeleted = false, estimatedBytesAfter = originalLength)
        }

        val estimatedBytesAfter = HEADER_SIZE.toLong() + keptSectors.toLong() * SECTOR_SIZE
        if (dryRun) {
            return RegionOptimizeResult(scannedCount, prunedCount, 0, failedRegion = false, wasDeleted = false, estimatedBytesAfter = estimatedBytesAfter)
        }

        val tempFile = File(mcaFile.parentFile, "${mcaFile.name}.opt")
        try {
            RandomAccessFile(tempFile, "rw").use { outRaf ->
                outRaf.setLength(0)
                val newHeader = ByteArray(HEADER_SIZE)
                var currentSector = 2
                outRaf.seek(HEADER_SIZE.toLong())

                for (chunk in chunksToKeep) {
                    val rawLength = chunk.payload.size + 1
                    val neededBytes = rawLength + 4
                    val neededSectors = ceil(neededBytes.toDouble() / SECTOR_SIZE).toInt()
                    check(neededSectors in 1..MAX_SECTORS_PER_CHUNK) {
                        "Chunk sector overflow ($neededSectors) in ${mcaFile.name}"
                    }

                    val locOffset = chunk.index * 4
                    newHeader[locOffset] = ((currentSector shr 16) and 0xFF).toByte()
                    newHeader[locOffset + 1] = ((currentSector shr 8) and 0xFF).toByte()
                    newHeader[locOffset + 2] = (currentSector and 0xFF).toByte()
                    newHeader[locOffset + 3] = neededSectors.toByte()

                    val tsOffset = 4096 + (chunk.index * 4)
                    newHeader[tsOffset] = ((chunk.timestamp shr 24) and 0xFF).toByte()
                    newHeader[tsOffset + 1] = ((chunk.timestamp shr 16) and 0xFF).toByte()
                    newHeader[tsOffset + 2] = ((chunk.timestamp shr 8) and 0xFF).toByte()
                    newHeader[tsOffset + 3] = (chunk.timestamp and 0xFF).toByte()

                    outRaf.writeInt(rawLength)
                    outRaf.writeByte(chunk.compressionType.toInt() and 0xFF)
                    outRaf.write(chunk.payload)

                    val padding = (neededSectors * SECTOR_SIZE) - neededBytes
                    if (padding > 0) {
                        outRaf.write(ByteArray(padding))
                    }
                    currentSector += neededSectors
                }

                outRaf.seek(0)
                outRaf.write(newHeader)
                outRaf.channel.force(true)
                outRaf.fd.sync()
            }

            if (tempFile.exists()) {
                try {
                    Files.move(tempFile.toPath(), mcaFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                } catch (_: Exception) {
                    if (mcaFile.exists()) mcaFile.delete()
                    if (!tempFile.renameTo(mcaFile)) {
                        throw IllegalStateException("Failed to replace ${mcaFile.name}")
                    }
                }
            }
            return RegionOptimizeResult(scannedCount, prunedCount, 0, failedRegion = false, wasDeleted = false, estimatedBytesAfter = mcaFile.length())
        } catch (e: Exception) {
            if (tempFile.exists()) tempFile.delete()
            throw e
        }
    }

    /**
     * Extracts `InhabitedTime` (ticks) from a compressed chunk payload; returns `null` when
     * missing, compression is unsupported, or NBT parsing fails so callers fail-safe and keep the chunk.
     */
    fun extractInhabitedTimeOrNull(payload: ByteArray, compressionType: Int): Long? {
        return try {
            val inStream: InputStream = when (compressionType) {
                1 -> GZIPInputStream(ByteArrayInputStream(payload))
                2 -> InflaterInputStream(ByteArrayInputStream(payload))
                3 -> ByteArrayInputStream(payload)
                else -> return null
            }
            DataInputStream(BufferedInputStream(inStream)).use { dataIn ->
                parseNbtForInhabitedTime(dataIn)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseNbtForInhabitedTime(dis: DataInputStream): Long? {
        return try {
            val rootTag = dis.readUnsignedByte()
            if (rootTag != 10) return null
            val rootNameLen = dis.readUnsignedShort()
            if (rootNameLen > 0) skipFully(dis, rootNameLen)
            val result = scanCompound(dis, depth = 0) ?: return null
            if (result == INHABITED_TIME_NOT_FOUND) return null
            result
        } catch (_: Exception) {
            null
        }
    }

    private fun scanCompound(dis: DataInputStream, depth: Int): Long? {
        if (depth > MAX_NBT_DEPTH) return null
        while (true) {
            val tagType = dis.readUnsignedByte()
            if (tagType == 0) return INHABITED_TIME_NOT_FOUND

            val nameLen = dis.readUnsignedShort()
            val nameBytes = ByteArray(nameLen)
            dis.readFully(nameBytes)
            val name = String(nameBytes, Charsets.UTF_8)

            if (tagType == 4 && name == "InhabitedTime") {
                return dis.readLong()
            }
            if (tagType == 10) {
                val found = scanCompound(dis, depth + 1) ?: return null
                if (found != INHABITED_TIME_NOT_FOUND) return found
            } else {
                skipTagPayload(dis, tagType, depth)
            }
        }
    }

    private fun skipTagPayload(dis: DataInputStream, tagType: Int, depth: Int) {
        if (depth > MAX_NBT_DEPTH) throw IllegalArgumentException("Max NBT depth exceeded")
        when (tagType) {
            1 -> skipFully(dis, 1)
            2 -> skipFully(dis, 2)
            3 -> skipFully(dis, 4)
            4 -> skipFully(dis, 8)
            5 -> skipFully(dis, 4)
            6 -> skipFully(dis, 8)
            7 -> {
                val len = dis.readInt()
                if (len < 0) throw IllegalArgumentException("Negative byte array length")
                if (len > 0) skipFully(dis, len)
            }
            8 -> {
                val len = dis.readUnsignedShort()
                if (len > 0) skipFully(dis, len)
            }
            9 -> {
                val elemType = dis.readUnsignedByte()
                val count = dis.readInt()
                if (count < 0) throw IllegalArgumentException("Negative list length")
                for (i in 0 until count) {
                    if (elemType == 10) {
                        skipCompoundPayload(dis, depth + 1)
                    } else {
                        skipTagPayload(dis, elemType, depth + 1)
                    }
                }
            }
            11 -> {
                val len = dis.readInt()
                if (len < 0) throw IllegalArgumentException("Negative int array length")
                if (len > 0) skipFully(dis, len * 4L)
            }
            12 -> {
                val len = dis.readInt()
                if (len < 0) throw IllegalArgumentException("Negative long array length")
                if (len > 0) skipFully(dis, len * 8L)
            }
            else -> throw IllegalArgumentException("Unknown NBT tag type: $tagType")
        }
    }

    private fun skipCompoundPayload(dis: DataInputStream, depth: Int) {
        if (depth > MAX_NBT_DEPTH) throw IllegalArgumentException("Max NBT depth exceeded")
        while (true) {
            val type = dis.readUnsignedByte()
            if (type == 0) break
            val nameLen = dis.readUnsignedShort()
            if (nameLen > 0) skipFully(dis, nameLen)
            if (type == 10) {
                skipCompoundPayload(dis, depth + 1)
            } else {
                skipTagPayload(dis, type, depth + 1)
            }
        }
    }

    private fun skipFully(dis: DataInputStream, bytesToSkip: Int) {
        skipFully(dis, bytesToSkip.toLong())
    }

    private fun skipFully(dis: DataInputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        while (remaining > 0L) {
            val skipped = dis.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                if (dis.read() == -1) throw EOFException("Unexpected EOF while skipping $remaining bytes")
                remaining--
            }
        }
    }

    private fun cleanupCompanionFiles(regionFile: File) {
        val dimDir = regionFile.parentFile?.parentFile ?: return
        val fileName = regionFile.name
        File(dimDir, "entities/$fileName").takeIf { it.exists() }?.delete()
        File(dimDir, "poi/$fileName").takeIf { it.exists() }?.delete()
    }

    private fun logWarn(msg: String) {
        runCatching { Log.w(TAG, msg) }
    }
}
