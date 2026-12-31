package com.mineserve.mobile.ui.vm

import android.content.Context
import android.graphics.Bitmap
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.ServerState
import com.mineserve.mobile.server.worldmap.InGameWaypointCapabilities
import com.mineserve.mobile.server.worldmap.MapCacheInfo
import com.mineserve.mobile.server.worldmap.MapLayerMode
import com.mineserve.mobile.server.worldmap.MapWaypoint
import com.mineserve.mobile.server.worldmap.PlayerMarker
import com.mineserve.mobile.server.worldmap.DeathMarker
import com.mineserve.mobile.server.worldmap.RegionCoord
import com.mineserve.mobile.server.worldmap.WaypointKind
import com.mineserve.mobile.server.worldmap.WorldDimension
import com.mineserve.mobile.server.worldmap.WorldMapEngine
import com.mineserve.mobile.server.worldmap.WorldMapLogic
import com.mineserve.mobile.server.worldmap.WorldMapMetadataReader
import com.mineserve.mobile.server.worldmap.WorldMapWaypointStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class WorldMapUiState(
    val serverDirName: String = "",
    val worldName: String = "",
    val dimension: WorldDimension = WorldDimension.Overworld,
    val availableDimensions: List<WorldDimension> = listOf(WorldDimension.Overworld),
    val layerMode: MapLayerMode = MapLayerMode.Terrain,
    val tiles: Map<RegionCoord, Bitmap> = emptyMap(),
    val isRendering: Boolean = false,
    val renderedRegions: Int = 0,
    val totalRegions: Int = 0,
    val spawnX: Int = 0,
    val spawnY: Int = 64,
    val spawnZ: Int = 0,
    val dayTime: Long = 6000L,
    val isRaining: Boolean = false,
    val isThundering: Boolean = false,
    val exploredWidthBlocks: Int = 0,
    val exploredHeightBlocks: Int = 0,
    val prunableChunksEstimate: Int = 0,
    val players: List<PlayerMarker> = emptyList(),
    val deaths: List<DeathMarker> = emptyList(),
    val waypoints: List<MapWaypoint> = emptyList(),
    val cacheInfo: MapCacheInfo = MapCacheInfo(),
    val waypointCapabilities: InGameWaypointCapabilities = WorldMapLogic.resolveWaypointCapabilities("1.20.4"),
    val unsupportedReason: String? = null,
    val errorMessage: String? = null
)

/**
 * 原生世界地图交互委托：
 * 负责瓦片增量渲染、维度/图层切换、缓存清理、路标全生命周期管理，
 * 以及开服时的实时控制（全版本游戏内路标同步、安全传送、时间/天气控制与快捷聊天）。
 */
internal class WorldMapDelegate(
    private val app: Context,
    private val scope: CoroutineScope,
    private val config: StateFlow<McConfig>,
    private val serverState: StateFlow<ServerState>,
    private val serverDirFor: (String) -> File,
    private val activeDirName: () -> String?,
    private val sendCommand: (String) -> Unit,
    private val updateConfig: ((McConfig) -> McConfig) -> Unit,
    private val reportMessage: (String) -> Unit,
    private val reportError: (String) -> Unit
) {
    private val engine = WorldMapEngine(app)
    private val _uiState = MutableStateFlow(WorldMapUiState())
    val uiState: StateFlow<WorldMapUiState> = _uiState.asStateFlow()

    private var renderJob: Job? = null

    fun openWorld(worldName: String, forceRedraw: Boolean = false) {
        val dirName = activeDirName() ?: return
        val cfg = config.value
        val activeCore = cfg.installedCores.firstOrNull { it.dirName == dirName }
        val mcVer = activeCore?.version?.takeIf { it.isNotBlank() } ?: cfg.mcVersion
        val capabilities = WorldMapLogic.resolveWaypointCapabilities(mcVer)

        if (activeCore?.core?.isBedrock == true) {
            _uiState.value = WorldMapUiState(
                serverDirName = dirName,
                worldName = worldName,
                waypointCapabilities = capabilities,
                unsupportedReason = "当前服务器为核心「${activeCore.core.displayName}」（基岩版 LevelDB 存档），原生离线地图一期暂仅支持 Java 1.13 ~ 26.1+ 存档。"
            )
            return
        }

        val initialLayer = MapLayerMode.fromKey(cfg.worldMapDefaultLayer)
        loadDimension(
            dirName = dirName,
            worldName = worldName,
            dimension = _uiState.value.takeIf { it.worldName == worldName }?.dimension ?: WorldDimension.Overworld,
            layer = initialLayer,
            capabilities = capabilities,
            forceRedraw = forceRedraw
        )
    }

    fun switchDimension(dimension: WorldDimension) {
        val cur = _uiState.value
        if (cur.worldName.isBlank() || cur.dimension == dimension) return
        loadDimension(
            dirName = cur.serverDirName,
            worldName = cur.worldName,
            dimension = dimension,
            layer = cur.layerMode,
            capabilities = cur.waypointCapabilities,
            forceRedraw = false
        )
    }

    fun switchLayer(layer: MapLayerMode) {
        val cur = _uiState.value
        if (cur.layerMode == layer) return
        updateConfig { it.copy(worldMapDefaultLayer = layer.key) }
        _uiState.value = cur.copy(layerMode = layer)
        if (cur.worldName.isBlank()) return

        scope.launch {
            val loaded = engine.loadLayerTiles(
                serverDirName = cur.serverDirName,
                worldName = cur.worldName,
                dimension = cur.dimension,
                regions = cur.tiles.keys,
                layer = layer
            )
            if (loaded.isNotEmpty()) {
                _uiState.value = _uiState.value.copy(tiles = loaded)
            } else {
                loadDimension(
                    dirName = cur.serverDirName,
                    worldName = cur.worldName,
                    dimension = cur.dimension,
                    layer = layer,
                    capabilities = cur.waypointCapabilities,
                    forceRedraw = false
                )
            }
        }
    }

    fun refreshMap(forceRedraw: Boolean = false) {
        val cur = _uiState.value
        if (cur.worldName.isBlank()) return
        scope.launch {
            if (serverState.value.isRunning) {
                sendCommand("save-all")
                delay(900L)
            }
            loadDimension(
                dirName = cur.serverDirName,
                worldName = cur.worldName,
                dimension = cur.dimension,
                layer = cur.layerMode,
                capabilities = cur.waypointCapabilities,
                forceRedraw = forceRedraw
            )
        }
    }

    fun clearCacheAndRedraw() {
        val cur = _uiState.value
        if (cur.worldName.isBlank()) return
        renderJob?.cancel()
        scope.launch {
            withContext(Dispatchers.IO) {
                engine.clearCache(cur.serverDirName, cur.worldName)
            }
            reportMessage("已清理地图瓦片缓存，正在重新绘制…")
            loadDimension(
                dirName = cur.serverDirName,
                worldName = cur.worldName,
                dimension = cur.dimension,
                layer = cur.layerMode,
                capabilities = cur.waypointCapabilities,
                forceRedraw = true
            )
        }
    }

    fun cancelRendering() {
        renderJob?.cancel()
        renderJob = null
    }

    fun lookupSafeTeleportY(blockX: Int, blockZ: Int): Int {
        val cur = _uiState.value
        return engine.lookupSafeTeleportY(
            serverDirName = cur.serverDirName,
            worldName = cur.worldName,
            dimension = cur.dimension,
            blockX = blockX,
            blockZ = blockZ
        )
    }

    fun saveWaypoint(
        name: String,
        x: Int,
        y: Int?,
        z: Int,
        kind: WaypointKind,
        isHome: Boolean = false,
        editId: String? = null
    ) {
        val cur = _uiState.value
        val trimmed = name.trim()
        if (trimmed.isBlank()) {
            reportError("路标名称不能为空")
            return
        }
        val worldDir = File(serverDirFor(cur.serverDirName), cur.worldName)
        scope.launch {
            val updated = withContext(Dispatchers.IO) {
                val wp = MapWaypoint(
                    id = editId ?: java.util.UUID.randomUUID().toString(),
                    name = trimmed,
                    dimension = cur.dimension,
                    x = x,
                    y = y,
                    z = z,
                    kind = if (isHome) WaypointKind.Home else kind,
                    colorHex = (if (isHome) WaypointKind.Home else kind).defaultColorHex,
                    isHome = isHome
                )
                WorldMapWaypointStore.upsert(worldDir, wp)
            }
            _uiState.value = _uiState.value.copy(waypoints = updated)
            reportMessage(if (isHome) "已设为基地路标：$trimmed" else "已保存路标：$trimmed")
        }
    }

    fun deleteWaypoint(waypointId: String) {
        val cur = _uiState.value
        val worldDir = File(serverDirFor(cur.serverDirName), cur.worldName)
        scope.launch {
            val updated = withContext(Dispatchers.IO) {
                WorldMapWaypointStore.delete(worldDir, waypointId)
            }
            _uiState.value = _uiState.value.copy(waypoints = updated)
            reportMessage("已删除路标")
        }
    }

    // ── 开服实时联动（全版本通用） ───────────────────────────────

    fun teleportPlayerTo(playerName: String, x: Int, z: Int) {
        if (!serverState.value.isRunning) {
            reportError("请先启动服务器再传送玩家")
            return
        }
        val cur = _uiState.value
        val safeY = lookupSafeTeleportY(x, z)
        val cmd = WorldMapLogic.buildSafeTeleportCommand(playerName, cur.dimension, x, safeY, z)
        sendCommand(cmd)
        reportMessage("已将 $playerName 传送至 (${cur.dimension.displayName} X:$x Y:$safeY Z:$z)")
    }

    /** 1.13 ~ 26.1+ 全版本通用：向游戏聊天栏发送彩色可点击路标卡片 */
    fun broadcastWaypointCard(wp: MapWaypoint, targetSelector: String = "@a") {
        if (!serverState.value.isRunning) {
            reportError("请先启动服务器再同步路标")
            return
        }
        sendCommand(WorldMapLogic.buildTellrawWaypointCommand(wp, targetSelector))
        reportMessage("已向游戏内播报路标「${wp.name}」")
    }

    /** 1.13 ~ 26.1+ 全版本通用：向玩家发送 ActionBar 方向与距离指引 */
    fun guidePlayerToWaypoint(player: PlayerMarker, wp: MapWaypoint) {
        if (!serverState.value.isRunning) {
            reportError("请先启动服务器再发送方向指引")
            return
        }
        sendCommand(WorldMapLogic.buildActionBarGuideCommand(player.name, player.x, player.z, wp))
        reportMessage("已向 ${player.name} 发送方向与距离指引")
    }

    /** 1.16 ~ 26.1+ 通用：发放指向该路标的磁石指南针 */
    fun giveLodestoneCompass(playerName: String, wp: MapWaypoint) {
        if (!serverState.value.isRunning) {
            reportError("请先启动服务器再发放指南针")
            return
        }
        val caps = _uiState.value.waypointCapabilities
        if (!caps.supportsLodestoneCompass) {
            reportError("当前版本（${caps.mcVersion}）低于 1.16，暂不支持磁石指南针，请改用聊天卡片或方向指引")
            return
        }
        sendCommand(WorldMapLogic.buildLodestoneCompassCommand(playerName, wp, caps.mcVersion))
        reportMessage("已向 $playerName 发放指向「${wp.name}」的磁石指南针")
    }

    /** 1.21.6+ 增强：同步到游戏内原生定位栏（Locator Bar） */
    fun syncLocatorBarWaypoint(wp: MapWaypoint) {
        if (!serverState.value.isRunning) {
            reportError("请先启动服务器再同步定位栏路标")
            return
        }
        val caps = _uiState.value.waypointCapabilities
        if (!caps.supportsLocatorBar) {
            reportError("当前版本（${caps.mcVersion}）低于 1.21.6，请使用全版本通用的聊天卡片 / 方向指引 / 磁石指南针")
            return
        }
        sendCommand(WorldMapLogic.buildLocatorBarWaypointCommand(wp))
        reportMessage("已将「${wp.name}」同步到游戏内定位栏")
    }

    fun setGameTime(ticks: Long) {
        if (!serverState.value.isRunning) {
            reportError("请先启动服务器再修改游戏时间")
            return
        }
        val normalized = ((ticks % 24000L) + 24000L) % 24000L
        sendCommand("time set $normalized")
        _uiState.value = _uiState.value.copy(dayTime = normalized)
        reportMessage("已将游戏时间设为 ${WorldMapLogic.formatMcDayTime(normalized)}")
    }

    fun setWeather(mode: String) {
        if (!serverState.value.isRunning) {
            reportError("请先启动服务器再修改天气")
            return
        }
        sendCommand("weather $mode")
        _uiState.value = _uiState.value.copy(
            isRaining = mode == "rain" || mode == "thunder",
            isThundering = mode == "thunder"
        )
        val label = when (mode) {
            "rain" -> "雨天"
            "thunder" -> "雷暴"
            else -> "晴天"
        }
        reportMessage("已切换天气为：$label")
    }

    fun sendMapChat(message: String) {
        val text = message.trim()
        if (text.isBlank()) return
        if (!serverState.value.isRunning) {
            reportError("服务器未运行，无法发送游戏内聊天")
            return
        }
        sendCommand("say $text")
        reportMessage("已发送消息至游戏内")
    }

    private fun loadDimension(
        dirName: String,
        worldName: String,
        dimension: WorldDimension,
        layer: MapLayerMode,
        capabilities: InGameWaypointCapabilities,
        forceRedraw: Boolean
    ) {
        renderJob?.cancel()
        renderJob = scope.launch {
            try {
                val serverDir = serverDirFor(dirName)
                val worldDir = File(serverDir, worldName)
                if (!worldDir.isDirectory) {
                    _uiState.value = WorldMapUiState(
                        serverDirName = dirName,
                        worldName = worldName,
                        waypointCapabilities = capabilities,
                        errorMessage = "未找到世界目录「$worldName」，请先启动服务器生成世界后再查看地图。"
                    )
                    return@launch
                }

                val metaBundle = withContext(Dispatchers.IO) {
                    val dims = WorldMapMetadataReader.availableDimensions(serverDir, worldDir)
                    val targetDim = if (dimension in dims) dimension else dims.first()
                    val regionDir = WorldMapMetadataReader.resolveRegionDir(serverDir, worldDir, targetDim)
                    val regions = WorldMapMetadataReader.listRegions(regionDir)
                    val levelMeta = WorldMapMetadataReader.readLevelMetadata(worldDir)
                    val playerScan = WorldMapMetadataReader.readPlayersAndDeaths(serverDir, worldDir)
                    val waypoints = WorldMapWaypointStore.load(worldDir)
                    val cacheInfo = engine.inspectCache(dirName, worldName)
                    Triple(
                        Triple(dims, targetDim, regions),
                        Triple(levelMeta, playerScan, waypoints),
                        cacheInfo
                    )
                }

                val (dims, targetDim, regions) = metaBundle.first
                val (levelMeta, playerScan, waypoints) = metaBundle.second
                val cacheInfo = metaBundle.third

                val minRx = regions.keys.minOfOrNull { it.rx } ?: 0
                val maxRx = regions.keys.maxOfOrNull { it.rx } ?: 0
                val minRz = regions.keys.minOfOrNull { it.rz } ?: 0
                val maxRz = regions.keys.maxOfOrNull { it.rz } ?: 0
                val exploredW = if (regions.isEmpty()) 0 else (maxRx - minRx + 1) * 512
                val exploredH = if (regions.isEmpty()) 0 else (maxRz - minRz + 1) * 512

                _uiState.value = WorldMapUiState(
                    serverDirName = dirName,
                    worldName = worldName,
                    dimension = targetDim,
                    availableDimensions = dims,
                    layerMode = layer,
                    tiles = emptyMap(),
                    isRendering = regions.isNotEmpty(),
                    renderedRegions = 0,
                    totalRegions = regions.size,
                    spawnX = levelMeta.spawnX,
                    spawnY = levelMeta.spawnY,
                    spawnZ = levelMeta.spawnZ,
                    dayTime = levelMeta.dayTime,
                    isRaining = levelMeta.isRaining,
                    isThundering = levelMeta.isThundering,
                    exploredWidthBlocks = exploredW,
                    exploredHeightBlocks = exploredH,
                    players = playerScan.players,
                    deaths = playerScan.deaths,
                    waypoints = waypoints,
                    cacheInfo = cacheInfo,
                    waypointCapabilities = capabilities,
                    errorMessage = if (regions.isEmpty()) "该维度尚未探索任何区块，进入游戏探索后再刷新即可查看。" else null
                )

                if (regions.isEmpty()) return@launch

                val tileMap = LinkedHashMap<RegionCoord, Bitmap>()
                val prunable = engine.renderDimensionRegions(
                    serverDirName = dirName,
                    worldName = worldName,
                    dimension = targetDim,
                    regions = regions,
                    centerBlockX = levelMeta.spawnX,
                    centerBlockZ = levelMeta.spawnZ,
                    activeLayer = layer,
                    forceRedraw = forceRedraw
                ) { coord, bmp, done, total ->
                    tileMap[coord] = bmp
                    _uiState.value = _uiState.value.copy(
                        tiles = tileMap.toMap(),
                        renderedRegions = done,
                        totalRegions = total,
                        isRendering = done < total
                    )
                }

                val updatedCache = withContext(Dispatchers.IO) {
                    engine.inspectCache(dirName, worldName)
                }
                _uiState.value = _uiState.value.copy(
                    isRendering = false,
                    prunableChunksEstimate = prunable,
                    cacheInfo = updatedCache
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(
                    isRendering = false,
                    errorMessage = "读取世界地图失败：${e.message ?: "未知错误"}"
                )
            }
        }
    }
}
