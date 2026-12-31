package com.mineserve.mobile.server.worldmap

import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Java 版世界维度 */
@Serializable
enum class WorldDimension(val id: String, val displayName: String, val mcDimensionId: String) {
    Overworld("overworld", "主世界", "minecraft:overworld"),
    Nether("nether", "下界", "minecraft:the_nether"),
    End("end", "末地", "minecraft:the_end");

    companion object {
        fun fromMcId(raw: String?): WorldDimension {
            val s = raw?.lowercase().orEmpty()
            return when {
                s.contains("nether") || s == "-1" -> Nether
                s.contains("end") || s == "1" -> End
                else -> Overworld
            }
        }
    }
}

/** 地图渲染图层模式 */
enum class MapLayerMode(val key: String, val displayName: String) {
    Terrain("terrain", "地形图"),
    Elevation("elevation", "高度地形"),
    ChunkActivity("activity", "区块活跃度");

    companion object {
        fun fromKey(key: String?): MapLayerMode =
            entries.firstOrNull { it.key == key } ?: Terrain
    }
}

/** 路标分类图标 */
@Serializable
enum class WaypointKind(val label: String, val emoji: String, val defaultColorHex: Long) {
    Home("基地", "🏠", 0xFF22C55E),
    House("建筑", "🏡", 0xFF3B82F6),
    Mine("矿洞", "⛏️", 0xFF94A3B8),
    Farm("刷怪/农场", "🌾", 0xFFEAB308),
    Portal("传送门", "🌀", 0xFFA855F7),
    Danger("危险区", "⚠️", 0xFFEF4444),
    Treasure("遗迹/宝藏", "💎", 0xFF06B6D4),
    Place("地标", "📍", 0xFFF97316)
}

/** 持久化路标条目 */
@Serializable
data class MapWaypoint(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val dimension: WorldDimension = WorldDimension.Overworld,
    val x: Int,
    val y: Int? = null,
    val z: Int,
    val kind: WaypointKind = WaypointKind.Place,
    val colorHex: Long = kind.defaultColorHex,
    val isHome: Boolean = false,
    val createdAtMs: Long = System.currentTimeMillis()
)

/** 玩家地图标记（支持离线 playerdata 与开服实时位置） */
data class PlayerMarker(
    val name: String,
    val uuid: String,
    val dimension: WorldDimension,
    val x: Double,
    val y: Double,
    val z: Double,
    val isOnline: Boolean = false
)

/** 玩家死亡点标记（来自 playerdata LastDeathLocation） */
data class DeathMarker(
    val playerName: String,
    val dimension: WorldDimension,
    val x: Int,
    val y: Int,
    val z: Int
)

/** 区域坐标 r.<rx>.<rz>.mca（每区域 512×512 方块） */
data class RegionCoord(val rx: Int, val rz: Int) {
    val minBlockX: Int get() = rx * 512
    val minBlockZ: Int get() = rz * 512
}

/** 地图缓存统计 */
data class MapCacheInfo(
    val totalBytes: Long = 0L,
    val cachedRegions: Int = 0
)

/** 世界地图综合摘要（供 UI 与 MCP 共用） */
data class WorldMapSummary(
    val worldName: String,
    val availableDimensions: List<WorldDimension>,
    val spawnX: Int,
    val spawnY: Int,
    val spawnZ: Int,
    val dayTime: Long,
    val isRaining: Boolean,
    val isThundering: Boolean,
    val exploredWidthBlocks: Int,
    val exploredHeightBlocks: Int,
    val totalRegions: Int,
    val prunableChunksEstimate: Int,
    val players: List<PlayerMarker>,
    val deaths: List<DeathMarker>,
    val waypoints: List<MapWaypoint>
)

/**
 * 全版本游戏内路标同步能力矩阵（1.13 ~ 26.1+ 自动分级，无需任何插件或外网资源包）。
 */
data class InGameWaypointCapabilities(
    val mcVersion: String,
    val supportsTellrawCard: Boolean = true,
    val supportsActionBarGuide: Boolean = true,
    val supportsLodestoneCompass: Boolean = false,
    val supportsLocatorBar: Boolean = false
) {
    val summaryLabel: String
        get() = when {
            supportsLocatorBar -> "全功能（定位栏 + 指南针 + 聊天卡/方向指引）"
            supportsLodestoneCompass -> "通用增强（磁石指南针 + 聊天卡 + ActionBar 方向指引）"
            else -> "经典兼容（聊天坐标卡 + ActionBar 方向指引）"
        }
}

/** 纯 JVM 地图数学、坐标换算与全版本指令构造工具（便于单测覆盖） */
object WorldMapLogic {

    /**
     * 主世界 ↔ 下界 8:1 坐标换算；末地返回 null。
     */
    fun convertPortalCoords(dimension: WorldDimension, x: Int, z: Int): Pair<WorldDimension, Pair<Int, Int>>? =
        when (dimension) {
            WorldDimension.Overworld -> WorldDimension.Nether to (Math.floorDiv(x, 8) to Math.floorDiv(z, 8))
            WorldDimension.Nether -> WorldDimension.Overworld to (x * 8 to z * 8)
            WorldDimension.End -> null
        }

    /**
     * 解析 MC 版本并决定可用的全版本游戏内路标同步能力。
     */
    fun resolveWaypointCapabilities(mcVersion: String): InGameWaypointCapabilities {
        val parts = mcVersion.split('.').mapNotNull { it.takeWhile(Char::isDigit).toIntOrNull() }
        val major = parts.getOrNull(0) ?: 1
        val minor = parts.getOrNull(1) ?: 20
        val patch = parts.getOrNull(2) ?: 0
        val supportsLodestone = major >= 2 || (major == 1 && minor >= 16)
        val supportsLocatorBar = major >= 26 || major >= 2 || (major == 1 && (minor > 21 || (minor == 21 && patch >= 6)))
        return InGameWaypointCapabilities(
            mcVersion = mcVersion,
            supportsTellrawCard = true,
            supportsActionBarGuide = true,
            supportsLodestoneCompass = supportsLodestone,
            supportsLocatorBar = supportsLocatorBar
        )
    }

    /** 构造全版本兼容（1.13+）的 `/tellraw` 彩色路标卡片指令（含 OP 点击传送）。 */
    fun buildTellrawWaypointCommand(wp: MapWaypoint, targetSelector: String = "@a"): String {
        val safeName = escapeJson(wp.name)
        val yStr = wp.y?.toString() ?: "~"
        val tpY = wp.y?.toString() ?: "100"
        val portalText = convertPortalCoords(wp.dimension, wp.x, wp.z)?.let { (otherDim, coords) ->
            " | ${otherDim.displayName}: ${coords.first}, ${coords.second}"
        }.orEmpty()
        val tpCmd = "/execute in ${wp.dimension.mcDimensionId} run tp @s ${wp.x} $tpY ${wp.z}"
        return "tellraw $targetSelector [{\"text\":\"[${wp.kind.label}] \",\"color\":\"gold\",\"bold\":true}," +
            "{\"text\":\"$safeName \",\"color\":\"white\",\"bold\":true}," +
            "{\"text\":\"(${wp.dimension.displayName} X:${wp.x} Y:$yStr Z:${wp.z}$portalText) \",\"color\":\"aqua\"}," +
            "{\"text\":\"[点击传送]\",\"color\":\"green\",\"bold\":true,\"clickEvent\":{\"action\":\"run_command\",\"value\":\"$tpCmd\"}}]"
    }

    /** 构造全版本兼容（1.13+）的 `/title actionbar` 实时方向与距离指引指令。 */
    fun buildActionBarGuideCommand(
        playerName: String,
        playerX: Double,
        playerZ: Double,
        wp: MapWaypoint
    ): String {
        val dx = wp.x - playerX
        val dz = wp.z - playerZ
        val dist = hypot(dx, dz).roundToInt()
        val dir = compassDirectionLabel(dx, dz)
        val text = escapeJson("${wp.kind.emoji} ${wp.name} · 方向 $dir · 距离 ${dist}m (X:${wp.x} Z:${wp.z})")
        return "title $playerName actionbar {\"text\":\"$text\",\"color\":\"yellow\"}"
    }

    /** 构造 1.16+ 磁石指南针发放指令（兼容 1.16~1.20.4 NBT 与 1.20.5+ 组件格式）。 */
    fun buildLodestoneCompassCommand(
        playerName: String,
        wp: MapWaypoint,
        mcVersion: String
    ): String {
        val parts = mcVersion.split('.').mapNotNull { it.takeWhile(Char::isDigit).toIntOrNull() }
        val major = parts.getOrNull(0) ?: 1
        val minor = parts.getOrNull(1) ?: 20
        val patch = parts.getOrNull(2) ?: 0
        val usesComponents = major >= 2 || (major == 1 && (minor > 20 || (minor == 20 && patch >= 5)))
        val safeY = wp.y ?: 64
        val safeName = escapeJson("路标: ${wp.name}")
        return if (usesComponents) {
            "give $playerName minecraft:compass[minecraft:lodestone_tracker={target:{dimension:\"${wp.dimension.mcDimensionId}\",pos:[I;${wp.x},$safeY,${wp.z}]},tracked:false},minecraft:custom_name='\"$safeName\"'] 1"
        } else {
            "give $playerName minecraft:compass{LodestoneDimension:\"${wp.dimension.mcDimensionId}\",LodestonePos:{X:${wp.x},Y:$safeY,Z:${wp.z}},LodestoneTracked:0b,display:{Name:'{\"text\":\"$safeName\"}'}} 1"
        }
    }

    /** 构造 1.21.6+ 原版定位栏（Locator Bar）路标指令。 */
    fun buildLocatorBarWaypointCommand(wp: MapWaypoint): String {
        val hex = String.format("%06X", wp.colorHex and 0xFFFFFF)
        val safeY = wp.y ?: 80
        return "execute in ${wp.dimension.mcDimensionId} positioned ${wp.x} $safeY ${wp.z} run summon minecraft:marker ~ ~ ~ {Tags:[\"minexa_wp_${wp.id.take(8)}\"],locator_bar_icon:{color:\"$hex\"}}"
    }

    /** 构造跨维度安全传送指令。 */
    fun buildSafeTeleportCommand(
        playerName: String,
        dimension: WorldDimension,
        x: Int,
        safeY: Int,
        z: Int
    ): String = "execute in ${dimension.mcDimensionId} run tp $playerName $x $safeY $z"

    /** 将 (dx, dz) 转换为中文八方位（Minecraft 中 +Z 为南、-Z 为北、+X 为东、-X 为西）。 */
    fun compassDirectionLabel(dx: Double, dz: Double): String {
        if (hypot(dx, dz) < 3.0) return "已到达"
        // angle: 0 = 东 (+X), 90 = 南 (+Z), -90 = 北 (-Z), ±180 = 西 (-X)
        val deg = Math.toDegrees(atan2(dz, dx))
        return when {
            deg in -22.5..22.5 -> "正东"
            deg in 22.5..67.5 -> "东南"
            deg in 67.5..112.5 -> "正南"
            deg in 112.5..157.5 -> "西南"
            deg >= 157.5 || deg <= -157.5 -> "正西"
            deg in -157.5..-112.5 -> "西北"
            deg in -112.5..-67.5 -> "正北"
            else -> "东北"
        }
    }

    /** 游戏 tick (0..24000) 转 24 小时可读时间（0 tick = 06:00） */
    fun formatMcDayTime(dayTimeTicks: Long): String {
        val norm = ((dayTimeTicks % 24000L) + 24000L) % 24000L
        val totalMinutes = ((norm + 6000L) % 24000L) * 1440L / 24000L
        val h = (totalMinutes / 60L).toInt()
        val m = (totalMinutes % 60L).toInt()
        return String.format("%02d:%02d", h, m)
    }

    private fun escapeJson(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")
}
