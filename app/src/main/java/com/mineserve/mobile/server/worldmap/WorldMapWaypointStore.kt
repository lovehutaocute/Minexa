package com.mineserve.mobile.server.worldmap

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 路标持久化仓库：存于 `<worldDir>/.minexa/waypoints.json`，不修改原版存档文件。
 * 写盘采用临时文件原子替换，排序默认「基地置顶 + 创建时间倒序」。
 */
object WorldMapWaypointStore {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private fun fileFor(worldDir: File): File =
        File(File(worldDir, ".minexa"), "waypoints.json")

    fun load(worldDir: File): List<MapWaypoint> {
        val f = fileFor(worldDir)
        if (!f.isFile) return emptyList()
        return runCatching {
            json.decodeFromString<List<MapWaypoint>>(f.readText())
                .sortedWith(compareByDescending<MapWaypoint> { it.isHome }.thenByDescending { it.createdAtMs })
        }.getOrDefault(emptyList())
    }

    fun saveAll(worldDir: File, list: List<MapWaypoint>): Boolean = runCatching {
        val f = fileFor(worldDir)
        f.parentFile?.mkdirs()
        val sorted = list.sortedWith(
            compareByDescending<MapWaypoint> { it.isHome }.thenByDescending { it.createdAtMs }
        )
        val tmp = File(f.parentFile, "waypoints.json.tmp")
        tmp.writeText(json.encodeToString(sorted))
        if (!tmp.renameTo(f)) {
            tmp.copyTo(f, overwrite = true)
            tmp.delete()
        }
        true
    }.getOrDefault(false)

    fun upsert(worldDir: File, waypoint: MapWaypoint): List<MapWaypoint> {
        val current = load(worldDir).toMutableList()
        if (waypoint.isHome) {
            for (i in current.indices) {
                if (current[i].dimension == waypoint.dimension && current[i].isHome && current[i].id != waypoint.id) {
                    current[i] = current[i].copy(isHome = false)
                }
            }
        }
        val idx = current.indexOfFirst { it.id == waypoint.id }
        if (idx >= 0) current[idx] = waypoint else current.add(waypoint)
        saveAll(worldDir, current)
        return load(worldDir)
    }

    fun delete(worldDir: File, waypointId: String): List<MapWaypoint> {
        val next = load(worldDir).filterNot { it.id == waypointId }
        saveAll(worldDir, next)
        return load(worldDir)
    }
}
