package com.mineserve.mobile.server.worldmap

import com.mineserve.mobile.server.JavaLevelDat
import com.mineserve.mobile.server.LevelDat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.zip.GZIPInputStream

/**
 * 读取 Java 1.13 ~ 26.1+ 世界的元数据：
 * - 自动兼容 Vanilla 单目录（DIM-1 / DIM1）与 Paper/Spigot 分离目录（<world>_nether / <world>_the_end）；
 * - 解析 `level.dat` 出生点、游戏时间与天气；
 * - 解析 `playerdata` 目录下的 `.dat` 文件与 `usercache.json` 获取玩家离线坐标与死亡点（`LastDeathLocation`）。
 */
object WorldMapMetadataReader {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val MCA_PATTERN = Regex("^r\\.(-?\\d+)\\.(-?\\d+)\\.mca$")

    data class LevelMetadata(
        val spawnX: Int = 0,
        val spawnY: Int = 64,
        val spawnZ: Int = 0,
        val dayTime: Long = 6000L,
        val isRaining: Boolean = false,
        val isThundering: Boolean = false
    )

    data class PlayerScanResult(
        val players: List<PlayerMarker> = emptyList(),
        val deaths: List<DeathMarker> = emptyList()
    )

    /** 定位指定维度对应的 `region/` 目录，自动兼容 Vanilla、Paper 与 Minecraft 26.x (`dimensions/minecraft/...`) 目录布局。 */
    fun resolveRegionDir(serverDir: File, worldDir: File, dimension: WorldDimension): File? {
        val worldName = worldDir.name
        val candidates = when (dimension) {
            WorldDimension.Overworld -> listOf(
                File(worldDir, "dimensions/minecraft/overworld/region"),
                File(worldDir, "region")
            )
            WorldDimension.Nether -> listOf(
                File(worldDir, "dimensions/minecraft/the_nether/region"),
                File(worldDir, "DIM-1/region"),
                File(serverDir, "${worldName}_nether/DIM-1/region"),
                File(serverDir, "${worldName}_nether/dimensions/minecraft/the_nether/region")
            )
            WorldDimension.End -> listOf(
                File(worldDir, "dimensions/minecraft/the_end/region"),
                File(worldDir, "DIM1/region"),
                File(serverDir, "${worldName}_the_end/DIM1/region"),
                File(serverDir, "${worldName}_the_end/dimensions/minecraft/the_end/region")
            )
        }
        return candidates.firstOrNull { dir ->
            dir.isDirectory && (dir.listFiles { f -> f.isFile && MCA_PATTERN.matches(f.name) }?.isNotEmpty() == true)
        }
    }

    /** 列出当前世界真实存在已探索区块的所有维度。 */
    fun availableDimensions(serverDir: File, worldDir: File): List<WorldDimension> {
        val dims = WorldDimension.entries.filter { resolveRegionDir(serverDir, worldDir, it) != null }
        return if (dims.isEmpty()) listOf(WorldDimension.Overworld) else dims
    }

    /** 列出指定维度目录中的所有有效 `.mca` 区域坐标与文件。 */
    fun listRegions(regionDir: File?): Map<RegionCoord, File> {
        if (regionDir == null || !regionDir.isDirectory) return emptyMap()
        val result = linkedMapOf<RegionCoord, File>()
        regionDir.listFiles()?.forEach { file ->
            if (!file.isFile || file.length() < 8192L) return@forEach
            val m = MCA_PATTERN.matchEntire(file.name) ?: return@forEach
            val rx = m.groupValues[1].toIntOrNull() ?: return@forEach
            val rz = m.groupValues[2].toIntOrNull() ?: return@forEach
            result[RegionCoord(rx, rz)] = file
        }
        return result
    }

    /** 读取 `level.dat` 的出生点、时间与天气状态（兼容 1.13 ~ 26.1+）。 */
    fun readLevelMetadata(worldDir: File): LevelMetadata {
        val data = JavaLevelDat.readData(worldDir) ?: return LevelMetadata()
        val spawnObj = JavaLevelDat.compound(data, "spawn")
        val spawnPos = (spawnObj?.get("pos") as? LevelDat.Tag.IntArrayTag)?.value
        val spawnX = spawnPos?.getOrNull(0) ?: JavaLevelDat.intAny(data, "SpawnX") ?: 0
        val spawnY = spawnPos?.getOrNull(1) ?: JavaLevelDat.intAny(data, "SpawnY") ?: 64
        val spawnZ = spawnPos?.getOrNull(2) ?: JavaLevelDat.intAny(data, "SpawnZ") ?: 0
        val dayTime = JavaLevelDat.long(data, "DayTime") ?: 6000L
        val raining = JavaLevelDat.bool(data, "raining") ?: false
        val thundering = JavaLevelDat.bool(data, "thundering") ?: false
        return LevelMetadata(
            spawnX = spawnX,
            spawnY = spawnY,
            spawnZ = spawnZ,
            dayTime = dayTime,
            isRaining = raining,
            isThundering = thundering
        )
    }

    /** 读取 `usercache.json` 与 `players/data`（26.x）/`playerdata`（≤1.21）目录下的 `.dat` 文件提取玩家坐标与死亡点。 */
    fun readPlayersAndDeaths(serverDir: File, worldDir: File): PlayerScanResult {
        val nameMap = readUserCache(serverDir)
        val playerDataDir = listOf(
            File(worldDir, "players/data"),
            File(worldDir, "playerdata")
        ).firstOrNull { it.isDirectory } ?: return PlayerScanResult()

        val players = mutableListOf<PlayerMarker>()
        val deaths = mutableListOf<DeathMarker>()

        playerDataDir.listFiles { f ->
            f.isFile && f.name.endsWith(".dat") && !f.name.endsWith(".dat_old") && f.length() in 32L..(4 * 1024 * 1024L)
        }?.forEach { file ->
            val uuid = file.name.removeSuffix(".dat")
            val root = readGzipNbtCompound(file) ?: return@forEach
            val displayName = nameMap[uuid.lowercase()] ?: uuid.take(8)

            // Pos: ListTag of 3 Doubles
            val posList = (root["Pos"] as? LevelDat.Tag.ListTag)?.items
            if (posList != null && posList.size >= 3) {
                val px = tagAsDouble(posList[0])
                val py = tagAsDouble(posList[1])
                val pz = tagAsDouble(posList[2])
                if (px != null && py != null && pz != null) {
                    val dimStr = when (val dimTag = root["Dimension"]) {
                        is LevelDat.Tag.StringTag -> dimTag.value
                        is LevelDat.Tag.IntTag -> dimTag.value.toString()
                        else -> "minecraft:overworld"
                    }
                    players += PlayerMarker(
                        name = displayName,
                        uuid = uuid,
                        dimension = WorldDimension.fromMcId(dimStr),
                        x = px,
                        y = py,
                        z = pz,
                        isOnline = false
                    )
                }
            }

            // LastDeathLocation: Compound { dimension: String, pos: IntArray[3] }
            val deathTag = root["LastDeathLocation"] as? LevelDat.Tag.CompoundTag
            if (deathTag != null) {
                val dPos = (deathTag["pos"] as? LevelDat.Tag.IntArrayTag)?.value
                val dDim = (deathTag["dimension"] as? LevelDat.Tag.StringTag)?.value
                if (dPos != null && dPos.size >= 3) {
                    deaths += DeathMarker(
                        playerName = displayName,
                        dimension = WorldDimension.fromMcId(dDim),
                        x = dPos[0],
                        y = dPos[1],
                        z = dPos[2]
                    )
                }
            }
        }

        return PlayerScanResult(players = players, deaths = deaths)
    }

    private fun readUserCache(serverDir: File): Map<String, String> {
        val f = File(serverDir, "usercache.json")
        if (!f.isFile) return emptyMap()
        return runCatching {
            val arr = json.parseToJsonElement(f.readText()) as? JsonArray ?: return emptyMap()
            buildMap {
                for (el in arr) {
                    val obj = el as? JsonObject ?: continue
                    val uuid = obj["uuid"]?.jsonPrimitive?.content?.lowercase() ?: continue
                    val name = obj["name"]?.jsonPrimitive?.content ?: continue
                    put(uuid, name)
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun readGzipNbtCompound(file: File): LevelDat.Tag.CompoundTag? =
        JavaLevelDat.read(file)?.root

    private fun tagAsDouble(tag: LevelDat.Tag): Double? = when (tag) {
        is LevelDat.Tag.DoubleTag -> tag.value
        is LevelDat.Tag.FloatTag -> tag.value.toDouble()
        is LevelDat.Tag.IntTag -> tag.value.toDouble()
        else -> null
    }
}
