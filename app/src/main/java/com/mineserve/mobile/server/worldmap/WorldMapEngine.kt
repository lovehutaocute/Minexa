package com.mineserve.mobile.server.worldmap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

/**
 * 原生世界地图渲染与缓存引擎：
 * - 按 `serverDir/worldName/dimension` 隔离磁盘瓦片缓存（存入 `context.cacheDir/world_maps/`）；
 * - 通过 `.mca` 的 `lastModified + length` 签名自动增量跳过未变更区域；
 * - 按视口中心距离优先调度渲染，避免大存档卡顿或 OOM；
 * - 同时缓存地表高度图用于点击安全传送。
 */
class WorldMapEngine(private val context: Context) {

    data class TileKey(
        val serverDirName: String,
        val worldName: String,
        val dimension: WorldDimension,
        val region: RegionCoord,
        val layer: MapLayerMode
    )

    private val bitmapCache = object : LruCache<TileKey, Bitmap>(36) {
        override fun sizeOf(key: TileKey, value: Bitmap): Int = 1
    }

    private val heightCache = LruCache<String, ShortArray>(24)

    private fun cacheRoot(serverDirName: String, worldName: String, dimension: WorldDimension): File {
        val safeServer = serverDirName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val safeWorld = worldName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(File(File(File(context.cacheDir, "world_maps"), safeServer), safeWorld), dimension.id)
    }

    fun getCachedTile(key: TileKey): Bitmap? = bitmapCache.get(key)

    /** 估算某世界所有维度的磁盘缓存体积与区域数 */
    fun inspectCache(serverDirName: String, worldName: String): MapCacheInfo {
        var bytes = 0L
        var regions = 0
        WorldDimension.entries.forEach { dim ->
            val dir = cacheRoot(serverDirName, worldName, dim)
            if (dir.isDirectory) {
                dir.listFiles()?.forEach { f ->
                    if (f.isFile) {
                        bytes += f.length()
                        if (f.name.endsWith(".sig")) regions++
                    }
                }
            }
        }
        return MapCacheInfo(totalBytes = bytes, cachedRegions = regions)
    }

    /** 清理指定世界的瓦片缓存（绝不碰存档文件） */
    fun clearCache(serverDirName: String, worldName: String) {
        bitmapCache.evictAll()
        heightCache.evictAll()
        WorldDimension.entries.forEach { dim ->
            cacheRoot(serverDirName, worldName, dim).deleteRecursively()
        }
    }

    /** 查某世界坐标的安全传送 Y 值（优先读缓存高度图，缺失则回退合理高度） */
    fun lookupSafeTeleportY(
        serverDirName: String,
        worldName: String,
        dimension: WorldDimension,
        blockX: Int,
        blockZ: Int
    ): Int {
        val rx = Math.floorDiv(blockX, 512)
        val rz = Math.floorDiv(blockZ, 512)
        val lx = Math.floorMod(blockX, 512)
        val lz = Math.floorMod(blockZ, 512)
        val hKey = "$serverDirName/$worldName/${dimension.id}/$rx.$rz"
        val arr = heightCache.get(hKey) ?: loadHeightsFromDisk(
            cacheRoot(serverDirName, worldName, dimension),
            RegionCoord(rx, rz)
        )?.also { heightCache.put(hKey, it) }

        val h = arr?.getOrNull(lz * AnvilTileRenderer.TILE_SIZE + lx) ?: AnvilTileRenderer.HEIGHT_UNKNOWN
        return if (h == AnvilTileRenderer.HEIGHT_UNKNOWN) {
            if (dimension == WorldDimension.Nether) 64 else 80
        } else {
            (h.toInt() + 1).coerceIn(-60, 318)
        }
    }

    /**
     * 按距中心区域（出生点/视口中心）由近到远渲染区域，并回调每个已就绪瓦片。
     * @return 本次扫描统计到的可清理废区块总数
     */
    suspend fun renderDimensionRegions(
        serverDirName: String,
        worldName: String,
        dimension: WorldDimension,
        regions: Map<RegionCoord, File>,
        centerBlockX: Int,
        centerBlockZ: Int,
        activeLayer: MapLayerMode,
        forceRedraw: Boolean = false,
        onTileReady: (RegionCoord, Bitmap, Int, Int) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        if (regions.isEmpty()) return@withContext 0
        val dir = cacheRoot(serverDirName, worldName, dimension)
        dir.mkdirs()

        val centerRx = Math.floorDiv(centerBlockX, 512)
        val centerRz = Math.floorDiv(centerBlockZ, 512)
        val ordered = regions.entries.sortedBy { (coord, _) ->
            abs(coord.rx - centerRx) + abs(coord.rz - centerRz)
        }

        var doneCount = 0
        var totalPrunable = 0
        for ((coord, mcaFile) in ordered) {
            coroutineContext.ensureActive()
            val sig = "v2_${mcaFile.lastModified()}_${mcaFile.length()}"
            val sigFile = File(dir, "r.${coord.rx}.${coord.rz}.sig")
            val activePng = pngFile(dir, coord, activeLayer)

            val upToDate = !forceRedraw &&
                sigFile.isFile &&
                runCatching { sigFile.readText() == sig }.getOrDefault(false) &&
                activePng.isFile

            val bitmap = if (upToDate) {
                val key = TileKey(serverDirName, worldName, dimension, coord, activeLayer)
                bitmapCache.get(key) ?: BitmapFactory.decodeFile(activePng.absolutePath)?.also {
                    bitmapCache.put(key, it)
                }
            } else {
                val rendered = AnvilTileRenderer.renderRegionFile(mcaFile, dimension)
                totalPrunable += rendered.prunableChunks

                val terrainBmp = pixelsToBitmap(rendered.terrainPixels)
                val elevBmp = pixelsToBitmap(rendered.elevationPixels)
                val actBmp = pixelsToBitmap(rendered.activityPixels)

                saveBitmap(pngFile(dir, coord, MapLayerMode.Terrain), terrainBmp)
                saveBitmap(pngFile(dir, coord, MapLayerMode.Elevation), elevBmp)
                saveBitmap(pngFile(dir, coord, MapLayerMode.ChunkActivity), actBmp)
                saveHeightsToDisk(dir, coord, rendered.surfaceHeights)
                runCatching { sigFile.writeText(sig) }

                val hKey = "$serverDirName/$worldName/${dimension.id}/${coord.rx}.${coord.rz}"
                heightCache.put(hKey, rendered.surfaceHeights)

                bitmapCache.put(TileKey(serverDirName, worldName, dimension, coord, MapLayerMode.Terrain), terrainBmp)
                bitmapCache.put(TileKey(serverDirName, worldName, dimension, coord, MapLayerMode.Elevation), elevBmp)
                bitmapCache.put(TileKey(serverDirName, worldName, dimension, coord, MapLayerMode.ChunkActivity), actBmp)

                when (activeLayer) {
                    MapLayerMode.Terrain -> terrainBmp
                    MapLayerMode.Elevation -> elevBmp
                    MapLayerMode.ChunkActivity -> actBmp
                }
            }

            doneCount++
            if (bitmap != null) {
                onTileReady(coord, bitmap, doneCount, ordered.size)
            }
        }
        totalPrunable
    }

    /** 切换图层时直接从磁盘/内存加载目标图层瓦片（无需重解析 `.mca`） */
    suspend fun loadLayerTiles(
        serverDirName: String,
        worldName: String,
        dimension: WorldDimension,
        regions: Set<RegionCoord>,
        layer: MapLayerMode
    ): Map<RegionCoord, Bitmap> = withContext(Dispatchers.IO) {
        val dir = cacheRoot(serverDirName, worldName, dimension)
        val result = linkedMapOf<RegionCoord, Bitmap>()
        for (coord in regions) {
            coroutineContext.ensureActive()
            val key = TileKey(serverDirName, worldName, dimension, coord, layer)
            val bmp = bitmapCache.get(key) ?: pngFile(dir, coord, layer)
                .takeIf { it.isFile }
                ?.let { BitmapFactory.decodeFile(it.absolutePath) }
                ?.also { bitmapCache.put(key, it) }
            if (bmp != null) result[coord] = bmp
        }
        result
    }

    private fun pngFile(dir: File, coord: RegionCoord, layer: MapLayerMode): File =
        File(dir, "r.${coord.rx}.${coord.rz}.${layer.key}.png")

    private fun pixelsToBitmap(pixels: IntArray): Bitmap =
        Bitmap.createBitmap(pixels, AnvilTileRenderer.TILE_SIZE, AnvilTileRenderer.TILE_SIZE, Bitmap.Config.ARGB_8888)

    private fun saveBitmap(file: File, bmp: Bitmap) {
        runCatching {
            FileOutputStream(file).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 90, out)
            }
        }
    }

    private fun saveHeightsToDisk(dir: File, coord: RegionCoord, heights: ShortArray) {
        runCatching {
            val f = File(dir, "r.${coord.rx}.${coord.rz}.h16")
            DataOutputStream(FileOutputStream(f).buffered()).use { dos ->
                for (v in heights) dos.writeShort(v.toInt())
            }
        }
    }

    private fun loadHeightsFromDisk(dir: File, coord: RegionCoord): ShortArray? {
        val f = File(dir, "r.${coord.rx}.${coord.rz}.h16")
        if (!f.isFile || f.length() != (AnvilTileRenderer.TILE_SIZE * AnvilTileRenderer.TILE_SIZE * 2L)) return null
        return runCatching {
            DataInputStream(f.inputStream().buffered()).use { dis ->
                ShortArray(AnvilTileRenderer.TILE_SIZE * AnvilTileRenderer.TILE_SIZE) { dis.readShort() }
            }
        }.getOrNull()
    }
}
