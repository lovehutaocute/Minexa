package com.mineserve.mobile.server.worldmap

import com.mineserve.mobile.server.LevelDat
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * 纯 Kotlin Java 1.13 ~ 26.1+ Anvil `.mca` 区域瓦片渲染器（无 Android 依赖，可 JVM 单测）。
 *
 * 单次扫描同步生成：
 * - `terrainPixels`：真实方块色 + 水深着色 + 西北坡度阴影（512×512 ARGB）
 * - `elevationPixels`：高度地形等高着色（512×512 ARGB）
 * - `activityPixels`：区块活跃度与可清理废区块高亮（联动 ChunkOptimizer 的 `InhabitedTime`）
 * - `surfaceHeights`：每格地表高度（用于点击地图安全传送 Y 坐标计算）
 */
object AnvilTileRenderer {

    const val TILE_SIZE = 512
    private const val HEADER_SIZE = 8192
    private const val SECTOR_SIZE = 4096
    private const val MAX_CHUNK_PAYLOAD = 8 * 1024 * 1024
    private const val PRUNABLE_THRESHOLD_TICKS = 200L
    const val HEIGHT_UNKNOWN: Short = Short.MIN_VALUE

    class RenderedRegion(
        val terrainPixels: IntArray,
        val elevationPixels: IntArray,
        val activityPixels: IntArray,
        val surfaceHeights: ShortArray,
        val renderedChunks: Int,
        val prunableChunks: Int
    ) {
        fun safeTeleportY(localX: Int, localZ: Int, dimension: WorldDimension): Int {
            val lx = localX.coerceIn(0, TILE_SIZE - 1)
            val lz = localZ.coerceIn(0, TILE_SIZE - 1)
            val h = surfaceHeights[lz * TILE_SIZE + lx]
            return if (h == HEIGHT_UNKNOWN) {
                if (dimension == WorldDimension.Nether) 64 else 80
            } else {
                (h.toInt() + 1).coerceIn(-60, 318)
            }
        }
    }

    /** 解析单个 `.mca` 文件为 512×512 像素与高度数据。任何损坏区块均安全跳过不崩溃。 */
    fun renderRegionFile(mcaFile: File, dimension: WorldDimension): RenderedRegion {
        val baseColors = IntArray(TILE_SIZE * TILE_SIZE)
        val heights = ShortArray(TILE_SIZE * TILE_SIZE) { HEIGHT_UNKNOWN }
        val chunkInhabited = LongArray(1024) { -1L }
        var renderedChunks = 0
        var prunableChunks = 0

        if (!mcaFile.isFile || mcaFile.length() < HEADER_SIZE) {
            return RenderedRegion(
                IntArray(TILE_SIZE * TILE_SIZE),
                IntArray(TILE_SIZE * TILE_SIZE),
                IntArray(TILE_SIZE * TILE_SIZE),
                heights,
                0,
                0
            )
        }

        val header = ByteArray(4096)
        RandomAccessFile(mcaFile, "r").use { raf ->
            raf.readFully(header)
            val fileLen = raf.length()

            for (chunkIndex in 0 until 1024) {
                val off = chunkIndex * 4
                val sectorOffset = ((header[off].toInt() and 0xFF) shl 16) or
                    ((header[off + 1].toInt() and 0xFF) shl 8) or
                    (header[off + 2].toInt() and 0xFF)
                val sectorCount = header[off + 3].toInt() and 0xFF
                if (sectorOffset < 2 || sectorCount <= 0) continue

                val byteOffset = sectorOffset.toLong() * SECTOR_SIZE
                if (byteOffset + 5 > fileLen) continue

                val chunkBytes = runCatching {
                    raf.seek(byteOffset)
                    val length = raf.readInt()
                    val compressionType = raf.readUnsignedByte()
                    if (length <= 1 || length > MAX_CHUNK_PAYLOAD || byteOffset + 4L + length > fileLen) {
                        null
                    } else {
                        val compressed = ByteArray(length - 1)
                        raf.readFully(compressed)
                        decompressChunk(compressed, compressionType)
                    }
                }.getOrNull() ?: continue

                val root = runCatching { readBigEndianNbt(chunkBytes) }.getOrNull() ?: continue
                val chunkXLocal = chunkIndex and 31
                val chunkZLocal = chunkIndex ushr 5

                val inhabited = extractInhabitedTime(root)
                chunkInhabited[chunkIndex] = inhabited
                if (inhabited in 0L..PRUNABLE_THRESHOLD_TICKS) prunableChunks++

                if (renderChunkInto(root, dimension, chunkXLocal, chunkZLocal, baseColors, heights)) {
                    renderedChunks++
                }
            }
        }

        // 生成三种图层像素
        val terrain = IntArray(TILE_SIZE * TILE_SIZE)
        val elevation = IntArray(TILE_SIZE * TILE_SIZE)
        val activity = IntArray(TILE_SIZE * TILE_SIZE)

        for (z in 0 until TILE_SIZE) {
            val rowOff = z * TILE_SIZE
            val cz = z ushr 4
            for (x in 0 until TILE_SIZE) {
                val idx = rowOff + x
                val rgb = baseColors[idx]
                if (rgb == 0) continue
                val h = heights[idx].toInt()

                // 西北坡度阴影
                val hNorth = if (z > 0 && heights[idx - TILE_SIZE] != HEIGHT_UNKNOWN) heights[idx - TILE_SIZE].toInt() else h
                val hWest = if (x > 0 && heights[idx - 1] != HEIGHT_UNKNOWN) heights[idx - 1].toInt() else h
                val slope = ((h - hNorth) + (h - hWest)).coerceIn(-6, 6)
                val shade = 1.0f + slope * 0.045f

                val shadedTerrain = scaleRgb(rgb, shade)
                terrain[idx] = shadedTerrain
                elevation[idx] = scaleRgb(hypsometricColor(h, dimension), 0.92f + slope * 0.03f)

                val cIdx = (cz shl 5) or (x ushr 4)
                val inh = chunkInhabited[cIdx]
                val overlay = chunkActivityOverlay(inh)
                activity[idx] = blendArgb(scaleRgb(shadedTerrain, 0.55f), overlay)
            }
        }

        return RenderedRegion(
            terrainPixels = terrain,
            elevationPixels = elevation,
            activityPixels = activity,
            surfaceHeights = heights,
            renderedChunks = renderedChunks,
            prunableChunks = prunableChunks
        )
    }

    private fun decompressChunk(data: ByteArray, compressionType: Int): ByteArray? = when (compressionType) {
        1 -> GZIPInputStream(ByteArrayInputStream(data)).use { it.readBytes() }
        2 -> InflaterInputStream(ByteArrayInputStream(data)).use { it.readBytes() }
        3 -> data
        else -> null
    }

    private fun extractInhabitedTime(root: LevelDat.Tag.CompoundTag): Long {
        val direct = (root["InhabitedTime"] as? LevelDat.Tag.LongTag)?.value
        if (direct != null) return direct
        val level = root["Level"] as? LevelDat.Tag.CompoundTag
        return (level?.get("InhabitedTime") as? LevelDat.Tag.LongTag)?.value ?: -1L
    }

    private data class ParsedSection(
        val y: Int,
        val palette: List<String>,
        val data: LongArray?,
        val bitsPerEntry: Int,
        val padded: Boolean
    )

    private fun renderChunkInto(
        root: LevelDat.Tag.CompoundTag,
        dimension: WorldDimension,
        chunkXLocal: Int,
        chunkZLocal: Int,
        baseColors: IntArray,
        heights: ShortArray
    ): Boolean {
        val dataVersion = (root["DataVersion"] as? LevelDat.Tag.IntTag)?.value ?: 2566
        val padded = dataVersion >= 2529 // 1.16+ packed arrays do not cross 64-bit boundaries
        val levelTag = root["Level"] as? LevelDat.Tag.CompoundTag
        val sectionsTag = (root["sections"] as? LevelDat.Tag.ListTag)
            ?: (levelTag?.get("Sections") as? LevelDat.Tag.ListTag)
            ?: return false

        val sections = mutableListOf<ParsedSection>()
        for (item in sectionsTag.items) {
            val sec = item as? LevelDat.Tag.CompoundTag ?: continue
            val secY = when (val yTag = sec["Y"]) {
                is LevelDat.Tag.ByteTag -> yTag.value
                is LevelDat.Tag.IntTag -> yTag.value
                else -> continue
            }
            val blockStates = sec["block_states"] as? LevelDat.Tag.CompoundTag
            val paletteList = ((blockStates?.get("palette") ?: sec["Palette"]) as? LevelDat.Tag.ListTag) ?: continue
            if (paletteList.items.isEmpty()) continue
            val palette = paletteList.items.map { entry ->
                extractPaletteBlockName(entry) ?: "minecraft:air"
            }
            if (palette.isEmpty()) continue
            val dataArr = ((blockStates?.get("data") ?: sec["BlockStates"]) as? LevelDat.Tag.LongArrayTag)?.value
            val bits = if (palette.size <= 1) 0 else max(4, ceil(ln(palette.size.toDouble()) / ln(2.0)).toInt())
            sections += ParsedSection(secY, palette, dataArr, bits, padded)
        }
        if (sections.isEmpty()) return false
        sections.sortByDescending { it.y }

        val originX = chunkXLocal * 16
        val originZ = chunkZLocal * 16
        var anyBlock = false

        for (lz in 0 until 16) {
            val rowOff = (originZ + lz) * TILE_SIZE + originX
            for (lx in 0 until 16) {
                var waterDepth = 0
                var seenNetherAir = dimension != WorldDimension.Nether
                var foundColor = 0
                var foundY = HEIGHT_UNKNOWN

                secLoop@ for (sec in sections) {
                    val baseY = sec.y * 16
                    if (dimension == WorldDimension.Nether && baseY >= 128) continue

                    // 快速跳过整段纯空气区段
                    if (sec.palette.size == 1 && isAirBlock(sec.palette[0])) {
                        if (dimension == WorldDimension.Nether && baseY < 120) seenNetherAir = true
                        continue
                    }

                    for (ly in 15 downTo 0) {
                        val worldY = baseY + ly
                        if (dimension == WorldDimension.Nether && worldY >= 122) continue

                        val blockName = sampleBlock(sec, lx, ly, lz)
                        if (isAirBlock(blockName)) {
                            if (dimension == WorldDimension.Nether) seenNetherAir = true
                            continue
                        }
                        if (!seenNetherAir) continue

                        if (isWaterBlock(blockName)) {
                            if (foundY == HEIGHT_UNKNOWN) foundY = worldY.toShort()
                            waterDepth++
                            if (waterDepth >= 10) {
                                foundColor = tintWater(0xFF2858A8.toInt(), waterDepth)
                                break@secLoop
                            }
                            continue
                        }

                        val c = blockColorFor(blockName)
                        foundColor = if (waterDepth > 0) tintWater(c, waterDepth) else c
                        if (foundY == HEIGHT_UNKNOWN) foundY = worldY.toShort()
                        break@secLoop
                    }
                }

                if (foundColor != 0) {
                    baseColors[rowOff + lx] = foundColor
                    heights[rowOff + lx] = foundY
                    anyBlock = true
                }
            }
        }
        return anyBlock
    }

    private fun extractPaletteBlockName(entry: LevelDat.Tag): String? = when (entry) {
        is LevelDat.Tag.StringTag -> entry.value
        is LevelDat.Tag.CompoundTag -> {
            // 1.13~1.21: { Name: "minecraft:..." }
            // 26.x: StringTag, { "": "minecraft:..." }, 或 { id: "minecraft:...", properties: {...} }
            (entry["Name"] as? LevelDat.Tag.StringTag)?.value
                ?: (entry["id"] as? LevelDat.Tag.StringTag)?.value
                ?: (entry[""] as? LevelDat.Tag.StringTag)?.value
                ?: (entry[""] as? LevelDat.Tag.CompoundTag)?.let { inner ->
                    (inner["Name"] as? LevelDat.Tag.StringTag)?.value
                        ?: (inner["id"] as? LevelDat.Tag.StringTag)?.value
                }
        }
        else -> null
    }

    private fun sampleBlock(sec: ParsedSection, x: Int, y: Int, z: Int): String {
        if (sec.palette.size == 1 || sec.data == null || sec.bitsPerEntry == 0) {
            return sec.palette[0]
        }
        val blockIdx = (y shl 8) or (z shl 4) or x
        val mask = (1L shl sec.bitsPerEntry) - 1L
        val paletteIdx = if (sec.padded) {
            val perLong = 64 / sec.bitsPerEntry
            val longIdx = blockIdx / perLong
            if (longIdx >= sec.data.size) return sec.palette[0]
            val bitOff = (blockIdx % perLong) * sec.bitsPerEntry
            ((sec.data[longIdx] ushr bitOff) and mask).toInt()
        } else {
            val startBit = blockIdx * sec.bitsPerEntry
            val longIdx = startBit ushr 6
            val bitOff = startBit and 63
            if (longIdx >= sec.data.size) return sec.palette[0]
            var v = sec.data[longIdx] ushr bitOff
            if (bitOff + sec.bitsPerEntry > 64 && longIdx + 1 < sec.data.size) {
                v = v or (sec.data[longIdx + 1] shl (64 - bitOff))
            }
            (v and mask).toInt()
        }
        return sec.palette.getOrElse(paletteIdx) { sec.palette[0] }
    }

    private fun isAirBlock(name: String): Boolean {
        val n = name.removePrefix("minecraft:")
        return n == "air" || n == "cave_air" || n == "void_air" || n == "barrier" || n == "light"
    }

    private fun isWaterBlock(name: String): Boolean {
        val n = name.removePrefix("minecraft:")
        return n == "water" || n == "kelp" || n == "kelp_plant" || n == "seagrass" || n == "tall_seagrass" || n == "bubble_column"
    }

    private fun tintWater(floorColor: Int, depth: Int): Int {
        val factor = (0.35f + min(depth, 10) * 0.055f).coerceIn(0.35f, 0.90f)
        val waterR = 42
        val waterG = 104
        val waterB = 196
        val fr = (floorColor ushr 16) and 0xFF
        val fg = (floorColor ushr 8) and 0xFF
        val fb = floorColor and 0xFF
        val r = (fr * (1f - factor) + waterR * factor).toInt().coerceIn(0, 255)
        val g = (fg * (1f - factor) + waterG * factor).toInt().coerceIn(0, 255)
        val b = (fb * (1f - factor) + waterB * factor).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** 精选原版方块基础配色（覆盖地形、植被、下界、末地与常见建筑方块） */
    internal fun blockColorFor(rawName: String): Int {
        val n = rawName.removePrefix("minecraft:")
        return when {
            n == "grass_block" || n == "short_grass" || n == "tall_grass" || n == "fern" -> 0xFF5D9E42.toInt()
            n.contains("leaves") || n == "vine" || n == "moss_block" || n == "azalea" -> 0xFF3E7A2E.toInt()
            n == "sand" || n == "sandstone" || n == "cut_sandstone" -> 0xFFD9C98E.toInt()
            n == "red_sand" || n == "red_sandstone" -> 0xFFC56B34.toInt()
            n.contains("snow") || n == "powder_snow" -> 0xFFF1F5F9.toInt()
            n.contains("ice") -> 0xFF8CC5F8.toInt()
            n == "lava" || n == "magma_block" -> 0xFFE85D1A.toInt()
            n == "netherrack" || n == "crimson_nylium" -> 0xFF7D2E2E.toInt()
            n == "warped_nylium" || n == "warped_wart_block" -> 0xFF23827C.toInt()
            n == "nether_bricks" || n == "red_nether_bricks" -> 0xFF3F1D23.toInt()
            n == "soul_sand" || n == "soul_soil" -> 0xFF544033.toInt()
            n == "basalt" || n == "blackstone" || n == "deepslate" -> 0xFF474952.toInt()
            n == "end_stone" || n == "end_stone_bricks" -> 0xFFDFDF9E.toInt()
            n == "obsidian" || n == "crying_obsidian" || n == "purpur_block" -> 0xFF4B2B5C.toInt()
            n == "dirt" || n == "coarse_dirt" || n == "podzol" || n == "mud" || n == "farmland" -> 0xFF8C6239.toInt()
            n == "gravel" || n == "clay" -> 0xFF8E9096.toInt()
            n.contains("terracotta") -> 0xFFB86F50.toInt()
            n.contains("log") || n.contains("wood") || n.contains("planks") -> 0xFFA27B4B.toInt()
            n == "stone" || n == "cobblestone" || n == "andesite" || n == "diorite" || n == "granite" || n.contains("stone_bricks") -> 0xFF82868D.toInt()
            n == "bedrock" -> 0xFF2E3036.toInt()
            n.contains("copper") -> 0xFFB86B43.toInt()
            n.contains("gold") || n == "glowstone" || n == "hay_block" -> 0xFFD9B23B.toInt()
            n.contains("diamond") || n.contains("prismarine") -> 0xFF44B5A9.toInt()
            n.contains("redstone") || n.contains("red_") -> 0xFFB83B3B.toInt()
            n.contains("blue_") || n.contains("lapis") -> 0xFF3B66B8.toInt()
            n.contains("white_") || n.contains("quartz") || n.contains("calcite") -> 0xFFE5E7EB.toInt()
            n.contains("black_") || n.contains("coal") -> 0xFF262930.toInt()
            else -> 0xFF777C84.toInt()
        }
    }

    private fun hypsometricColor(y: Int, dim: WorldDimension): Int {
        val norm = when (dim) {
            WorldDimension.Nether -> ((y - 0f) / 128f).coerceIn(0f, 1f)
            WorldDimension.End -> ((y - 20f) / 100f).coerceIn(0f, 1f)
            WorldDimension.Overworld -> ((y + 64f) / 320f).coerceIn(0f, 1f)
        }
        // 深蓝(低) -> 绿(平原) -> 黄(丘陵) -> 棕/白(高山)
        return when {
            norm < 0.35f -> lerpColor(0xFF1D4ED8.toInt(), 0xFF10B981.toInt(), norm / 0.35f)
            norm < 0.65f -> lerpColor(0xFF10B981.toInt(), 0xFFF59E0B.toInt(), (norm - 0.35f) / 0.30f)
            else -> lerpColor(0xFFF59E0B.toInt(), 0xFFF8FAFC.toInt(), (norm - 0.65f) / 0.35f)
        }
    }

    /** 区块活跃度叠加色：低停留废区块（≤200 tick）标橙红，高活跃基地标亮绿 */
    private fun chunkActivityOverlay(inhabitedTicks: Long): Int = when {
        inhabitedTicks < 0L -> 0x00000000
        inhabitedTicks <= PRUNABLE_THRESHOLD_TICKS -> 0x88EF4444.toInt() // 可清理废区块（红）
        inhabitedTicks <= 1200L -> 0x66F59E0B.toInt()                    // 偶尔路过（琥珀）
        inhabitedTicks <= 18000L -> 0x553B82F6.toInt()                   // 常规探索（蓝）
        else -> 0x7722C55E.toInt()                                       // 高活跃基地（绿）
    }

    private fun scaleRgb(argb: Int, factor: Float): Int {
        val a = (argb ushr 24) and 0xFF
        val r = (((argb ushr 16) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val g = (((argb ushr 8) and 0xFF) * factor).toInt().coerceIn(0, 255)
        val b = ((argb and 0xFF) * factor).toInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun lerpColor(c1: Int, c2: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val r = (((c1 ushr 16) and 0xFF) * (1f - f) + ((c2 ushr 16) and 0xFF) * f).toInt()
        val g = (((c1 ushr 8) and 0xFF) * (1f - f) + ((c2 ushr 8) and 0xFF) * f).toInt()
        val b = ((c1 and 0xFF) * (1f - f) + (c2 and 0xFF) * f).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun blendArgb(dst: Int, src: Int): Int {
        val sa = ((src ushr 24) and 0xFF) / 255f
        if (sa <= 0.001f) return dst
        val sr = (src ushr 16) and 0xFF
        val sg = (src ushr 8) and 0xFF
        val sb = src and 0xFF
        val dr = (dst ushr 16) and 0xFF
        val dg = (dst ushr 8) and 0xFF
        val db = dst and 0xFF
        val r = (sr * sa + dr * (1f - sa)).toInt().coerceIn(0, 255)
        val g = (sg * sa + dg * (1f - sa)).toInt().coerceIn(0, 255)
        val b = (sb * sa + db * (1f - sa)).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** 轻量大端 NBT 解析（读取单个区块 payload） */
    private fun readBigEndianNbt(raw: ByteArray): LevelDat.Tag.CompoundTag? {
        val dis = DataInputStream(ByteArrayInputStream(raw))
        val rootType = dis.readUnsignedByte()
        if (rootType != LevelDat.Type.COMPOUND) return null
        val nameLen = dis.readUnsignedShort()
        dis.skipBytes(nameLen)
        return readCompound(dis, 0)
    }

    private fun readCompound(dis: DataInputStream, depth: Int): LevelDat.Tag.CompoundTag {
        val map = LevelDat.Tag.CompoundTag()
        if (depth > 24) return map
        while (true) {
            val t = dis.readUnsignedByte()
            if (t == LevelDat.Type.END) break
            val nameLen = dis.readUnsignedShort()
            val nameBytes = ByteArray(nameLen)
            dis.readFully(nameBytes)
            val name = String(nameBytes, Charsets.UTF_8)
            map[name] = readPayload(dis, t, depth + 1)
        }
        return map
    }

    private fun readPayload(dis: DataInputStream, type: Int, depth: Int): LevelDat.Tag = when (type) {
        LevelDat.Type.BYTE -> LevelDat.Tag.ByteTag(dis.readByte().toInt())
        LevelDat.Type.SHORT -> LevelDat.Tag.ShortTag(dis.readShort().toInt())
        LevelDat.Type.INT -> LevelDat.Tag.IntTag(dis.readInt())
        LevelDat.Type.LONG -> LevelDat.Tag.LongTag(dis.readLong())
        LevelDat.Type.FLOAT -> LevelDat.Tag.FloatTag(dis.readFloat())
        LevelDat.Type.DOUBLE -> LevelDat.Tag.DoubleTag(dis.readDouble())
        LevelDat.Type.BYTE_ARRAY -> {
            val n = dis.readInt().coerceAtLeast(0)
            val arr = ByteArray(n)
            dis.readFully(arr)
            LevelDat.Tag.ByteArrayTag(arr)
        }
        LevelDat.Type.STRING -> {
            val len = dis.readUnsignedShort()
            val b = ByteArray(len)
            dis.readFully(b)
            LevelDat.Tag.StringTag(String(b, Charsets.UTF_8))
        }
        LevelDat.Type.LIST -> {
            val elemType = dis.readUnsignedByte()
            val count = dis.readInt().coerceAtLeast(0)
            val list = ArrayList<LevelDat.Tag>(min(count, 4096))
            repeat(count) { list.add(readPayload(dis, elemType, depth + 1)) }
            LevelDat.Tag.ListTag(elemType, list)
        }
        LevelDat.Type.COMPOUND -> readCompound(dis, depth)
        LevelDat.Type.INT_ARRAY -> {
            val n = dis.readInt().coerceAtLeast(0)
            val arr = IntArray(n) { dis.readInt() }
            LevelDat.Tag.IntArrayTag(arr)
        }
        LevelDat.Type.LONG_ARRAY -> {
            val n = dis.readInt().coerceAtLeast(0)
            val arr = LongArray(n) { dis.readLong() }
            LevelDat.Tag.LongArrayTag(arr)
        }
        else -> LevelDat.Tag.ByteTag(0)
    }
}
