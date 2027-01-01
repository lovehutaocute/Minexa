package com.mineserve.mobile.server

import android.util.Log
import com.mineserve.mobile.data.MirrorUrlResolver
import com.mineserve.mobile.data.MultiSourceDownload
import com.mineserve.mobile.data.ServerCore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Serializable
private data class GeyserUpdateState(
    val lastCheckedAtMs: Long = 0L,
    val lastVersionTag: String = ""
)

/**
 * Geyser 自动更新检查结果。
 */
data class GeyserUpdateResult(
    val checked: Boolean,
    val updated: Boolean,
    val message: String,
    val backupPath: String? = null
)

/**
 * Geyser 启动前自动更新器：
 *
 * - 默认 24 小时节流（`force = false` 时），避免每次开服都发起重复网络请求；
 * - 启动前检查总预算限制在 8 秒内（`force = false`），网络异常/超时直接跳过，绝不阻塞开服；
 * - 更新前自动备份旧 JAR 至 `{serverDir}/.addon-backups/geyser-auto/<timestamp>/`（保留最近 3 批）；
 * - 校验 SHA-256 / SHA-1 与 JAR 完整性后再原子替换。
 */
object GeyserAutoUpdater {

    private const val TAG = "GeyserAutoUpdater"
    private const val STATE_FILE_NAME = ".geyser-update-state.json"
    private const val CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
    private const val PRELAUNCH_TIMEOUT_MS = 8_000L
    private const val MAX_BACKUPS = 3
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * 检查并在有新版时自动更新 Geyser。
     *
     * @param force 为 true 时忽略 24h 节流并给予更宽裕超时（用于用户手动点击「立即检查更新」）。
     */
    suspend fun checkAndUpdateIfNeeded(
        serverDir: File,
        core: ServerCore,
        mcVersion: String,
        force: Boolean = false,
        onLog: (String) -> Unit = {}
    ): GeyserUpdateResult = withContext(Dispatchers.IO) {
        val platform = GeyserPlatform.forCore(core)
            ?: return@withContext GeyserUpdateResult(false, false, "当前核心不使用 Geyser")

        val installedJar = GeyserSetupManager.findInstalledGeyserJar(serverDir)
            ?: return@withContext GeyserUpdateResult(false, false, "未检测到已安装的 Geyser")

        val stateFile = File(serverDir, STATE_FILE_NAME)
        val now = System.currentTimeMillis()
        val prevState = runCatching {
            if (stateFile.isFile) json.decodeFromString<GeyserUpdateState>(stateFile.readText()) else null
        }.getOrNull()

        if (!force && prevState != null && (now - prevState.lastCheckedAtMs) < CHECK_INTERVAL_MS) {
            return@withContext GeyserUpdateResult(false, false, "24 小时内已检查过 Geyser 更新")
        }

        val timeoutMs = if (force) 60_000L else PRELAUNCH_TIMEOUT_MS
        val result = withTimeoutOrNull(timeoutMs) {
            performUpdate(serverDir, platform, mcVersion, installedJar, stateFile, now, onLog)
        }
        result ?: GeyserUpdateResult(
            checked = true,
            updated = false,
            message = "Geyser 更新检查超时，已跳过以保障快速启动"
        )
    }

    private suspend fun performUpdate(
        serverDir: File,
        platform: GeyserPlatform,
        mcVersion: String,
        installedJar: File,
        stateFile: File,
        now: Long,
        onLog: (String) -> Unit
    ): GeyserUpdateResult {
        return try {
            when (platform) {
                GeyserPlatform.Spigot -> {
                    val buildInfo = fetchLatestSpigotInfo()
                        ?: return GeyserUpdateResult(true, false, "暂时无法连接 GeyserMC 更新服务器")
                    val (version, build, fileName, sha256, downloadUrl) = buildInfo
                    val currentSha256 = MultiSourceDownload.sha256(installedJar)
                    saveState(stateFile, GeyserUpdateState(now, "$version-b$build"))
                    if (sha256 != null && currentSha256.equals(sha256, ignoreCase = true)) {
                        return GeyserUpdateResult(true, false, "Geyser 已是最新版本 ($version #$build)")
                    }
                    onLog("[Mineoxa] 发现新版 Geyser-Spigot ($version #$build)，正在自动更新…")
                    val backup = backupOldJar(serverDir, installedJar)
                    val target = File(installedJar.parentFile, fileName)
                    MultiSourceDownload.download(
                        sources = MirrorUrlResolver.geyserDownloadSources(downloadUrl),
                        target = target,
                        perSourceTimeoutMs = 30_000L,
                        overallTimeoutMs = 45_000L,
                        validate = { f -> GeyserSetupManager.validateDownloadedJar(f, expectedSha256 = sha256) }
                    )
                    if (installedJar.absolutePath != target.absolutePath && installedJar.isFile) {
                        installedJar.delete()
                    }
                    onLog("[Mineoxa] Geyser-Spigot 已更新至 $version #$build（旧版已备份）")
                    GeyserUpdateResult(true, true, "已更新至 Geyser $version #$build", backup.absolutePath)
                }

                GeyserPlatform.Fabric, GeyserPlatform.NeoForge -> {
                    val artifact = GeyserSetupManager.resolveModrinthArtifact(
                        slug = "geyser",
                        displayName = "Geyser-${platform.name}",
                        mcVersion = mcVersion,
                        loaders = listOf(platform.modrinthLoader),
                        strictMcVersion = true
                    ) ?: return GeyserUpdateResult(true, false, "未找到适配 $mcVersion 的新版 Geyser")

                    val currentSha1 = PluginManager.computeSha1Hex(installedJar)
                    saveState(stateFile, GeyserUpdateState(now, artifact.fileName))
                    if (!artifact.expectedSha1.isNullOrBlank() && currentSha1.equals(artifact.expectedSha1, ignoreCase = true)) {
                        return GeyserUpdateResult(true, false, "Geyser 已是当前 MC 版本的最新构建")
                    }
                    onLog("[Mineoxa] 发现新版 ${artifact.displayName} (${artifact.fileName})，正在自动更新…")
                    val backup = backupOldJar(serverDir, installedJar)
                    val target = File(installedJar.parentFile, artifact.fileName)
                    MultiSourceDownload.download(
                        sources = artifact.sources,
                        target = target,
                        perSourceTimeoutMs = 30_000L,
                        overallTimeoutMs = 45_000L,
                        validate = { f -> GeyserSetupManager.validateDownloadedJar(f, expectedSha1 = artifact.expectedSha1) }
                    )
                    if (installedJar.absolutePath != target.absolutePath && installedJar.isFile) {
                        installedJar.delete()
                    }
                    onLog("[Mineoxa] ${artifact.displayName} 已更新为 ${artifact.fileName}")
                    GeyserUpdateResult(true, true, "已更新为 ${artifact.fileName}", backup.absolutePath)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Geyser auto-update skipped: ${e.message}")
            GeyserUpdateResult(true, false, "检查失败：${e.message ?: "网络异常"}")
        }
    }

    private data class SpigotLatestInfo(
        val version: String,
        val build: Int,
        val fileName: String,
        val sha256: String?,
        val downloadUrl: String
    )

    private fun fetchLatestSpigotInfo(): SpigotLatestInfo? {
        val buildPair = GeyserSetupManager.fetchLatestGeyserMcBuild("geyser") ?: return null
        val (version, build) = buildPair
        val url = "https://download.geysermc.org/v2/projects/geyser/versions/$version/builds/$build"
        val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        return try {
            com.mineserve.mobile.data.Tls13Compat.configure(conn)
            conn.connectTimeout = 5_000
            conn.readTimeout = 5_000
            conn.setRequestProperty("User-Agent", "Mineoxa/1.0 (mcserver-manager)")
            if (conn.responseCode !in 200..299) return null
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            val obj = json.parseToJsonElement(text) as? kotlinx.serialization.json.JsonObject ?: return null
            val dlObj = (obj["downloads"] as? kotlinx.serialization.json.JsonObject)
                ?.get("spigot") as? kotlinx.serialization.json.JsonObject ?: return null
            val name = (dlObj["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "Geyser-Spigot.jar"
            val sha256 = (dlObj["sha256"] as? kotlinx.serialization.json.JsonPrimitive)?.content
            val dlUrl = "https://download.geysermc.org/v2/projects/geyser/versions/$version/builds/$build/downloads/spigot"
            SpigotLatestInfo(version, build, name, sha256, dlUrl)
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun backupOldJar(serverDir: File, oldJar: File): File {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
        val backupRoot = File(File(serverDir, PluginManager.ADDON_BACKUPS_DIR), "geyser-auto")
        val batchDir = File(backupRoot, stamp).apply { mkdirs() }
        val dest = File(batchDir, oldJar.name)
        oldJar.copyTo(dest, overwrite = true)
        // 清理更旧的备份批次
        backupRoot.listFiles { f -> f.isDirectory }
            ?.sortedByDescending { it.name }
            ?.drop(MAX_BACKUPS)
            ?.forEach { it.deleteRecursively() }
        return dest
    }

    private fun saveState(stateFile: File, state: GeyserUpdateState) {
        runCatching {
            stateFile.writeText(json.encodeToString(state))
        }
    }
}
