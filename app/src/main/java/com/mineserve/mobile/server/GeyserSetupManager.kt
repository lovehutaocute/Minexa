package com.mineserve.mobile.server

import android.util.Log
import com.mineserve.mobile.data.DownloadSource
import com.mineserve.mobile.data.MirrorUrlResolver
import com.mineserve.mobile.data.MultiSourceDownload
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.Tls13Compat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.jar.JarFile

/**
 * Geyser 跨平台互通平台类型。
 */
enum class GeyserPlatform(
    val addonDirName: String,
    val configRelPath: String,
    val modrinthLoader: String
) {
    Spigot("plugins", "plugins/Geyser-Spigot/config.yml", "paper"),
    Fabric("mods", "config/Geyser-Fabric/config.yml", "fabric"),
    NeoForge("mods", "config/Geyser-NeoForge/config.yml", "neoforge");

    companion object {
        fun forCore(core: ServerCore): GeyserPlatform? = when (core) {
            ServerCore.Paper,
            ServerCore.Purpur,
            ServerCore.Leaves,
            ServerCore.Leaf,
            ServerCore.Spigot -> Spigot
            ServerCore.Fabric -> Fabric
            ServerCore.NeoForge -> NeoForge
            else -> null
        }
    }
}

/**
 * 实时查询得到的 Geyser 版本兼容性信息。
 *
 * - 对于 Fabric / NeoForge：直接来自 Modrinth `geyser` 真实发布记录中的 `game_versions` 集合；
 * - 对于 Spigot / Paper / Purpur / Leaves / Leaf：支持 1.16+，旧于 Geyser 原生版本的将标记 [needsViaVersionForOlder]。
 */
data class GeyserCompatibilityInfo(
    val platform: GeyserPlatform,
    val supportedVersions: Set<String>,
    val latestNativeVersion: String? = null,
    val isLiveFetched: Boolean = false
)

/**
 * Geyser 互通全家桶单次安装结果。
 */
data class GeyserInstallResult(
    val installedFiles: List<String>,
    val skippedItems: List<String>,
    val warnings: List<String>,
    val configPatched: Boolean
)

/**
 * 下载子任务进度回调。
 */
data class AddonDownloadProgress(
    val itemIndex: Int,
    val totalItems: Int,
    val displayName: String,
    val fileName: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speedBps: Long,
    val sourceLabel: String
)

/**
 * Geyser 跨平台互通安装器与配置修补器：
 *
 * 1. 实时查询 Modrinth / GeyserMC API 获取准确的 Geyser 支持版本（解决 Fabric/NeoForge 误报支持问题）；
 * 2. 一键下载对应平台的完整互通依赖栈：
 *    - Paper/Purpur/Leaves/Leaf/Spigot: `Geyser-Spigot` + `Floodgate-Spigot` (+ 旧版自动补 `ViaVersion`)
 *    - Fabric: `Geyser-Fabric` + `Floodgate-Fabric` + `Fabric API`
 *    - NeoForge: `Geyser-NeoForge` + `Floodgate-NeoForge`
 * 3. 自动修补 `config.yml`：写入 `auth-type: floodgate`、`clone-remote-port: false`、`port: 19132`，
 *    并清理 `config-version:` 后可能出现的尾部脏内容，确保基岩版玩家免正版登录无缝直连。
 */
object GeyserSetupManager {

    private const val TAG = "GeyserSetupManager"
    private const val GEYSER_API_BASE = "https://download.geysermc.org/v2"
    private val json = Json { ignoreUnknownKeys = true }

    internal data class ResolvedArtifact(
        val displayName: String,
        val fileName: String,
        val sources: List<DownloadSource>,
        val expectedSha256: String? = null,
        val expectedSha1: String? = null
    )

    /**
     * 实时获取指定核心对应的 Geyser 版本兼容集合。
     * 网络异常时安全降级返回 `isLiveFetched = false`，不阻塞界面。
     */
    suspend fun fetchCompatibility(core: ServerCore): GeyserCompatibilityInfo? = withContext(Dispatchers.IO) {
        val platform = GeyserPlatform.forCore(core) ?: return@withContext null
        return@withContext when (platform) {
            GeyserPlatform.Fabric, GeyserPlatform.NeoForge -> {
                val versions = fetchModrinthSupportedVersions("geyser", platform.modrinthLoader)
                GeyserCompatibilityInfo(
                    platform = platform,
                    supportedVersions = versions,
                    latestNativeVersion = versions.firstOrNull(),
                    isLiveFetched = versions.isNotEmpty()
                )
            }
            GeyserPlatform.Spigot -> {
                val latestVer = runCatching { fetchLatestGeyserMcBuild("geyser")?.first }.getOrNull()
                GeyserCompatibilityInfo(
                    platform = platform,
                    supportedVersions = emptySet(),
                    latestNativeVersion = latestVer,
                    isLiveFetched = latestVer != null
                )
            }
        }
    }

    /**
     * 判断 Paper/Purpur 等插件端在该 MC 版本下是否建议自动补装 ViaVersion。
     * （当目标版本早于 Geyser 原生支持的最新版本时，自动补装 ViaVersion 避免协议不匹配。）
     */
    fun needsViaVersionForSpigot(mcVersion: String, latestNativeVersion: String? = null): Boolean {
        val target = parseVersionTuple(mcVersion) ?: return false
        val native = latestNativeVersion?.let(::parseVersionTuple) ?: Triple(26, 4, 1)
        return compareVersionTuple(target, native) < 0
    }

    /**
     * 安装完整的 Geyser 互通依赖栈到 [serverDir]。
     */
    suspend fun installCrossPlayStack(
        serverDir: File,
        core: ServerCore,
        mcVersion: String,
        bedrockPort: Int = 19132,
        onProgress: (AddonDownloadProgress) -> Unit = {}
    ): GeyserInstallResult = withContext(Dispatchers.IO) {
        val platform = GeyserPlatform.forCore(core)
            ?: return@withContext GeyserInstallResult(
                installedFiles = emptyList(),
                skippedItems = emptyList(),
                warnings = listOf("${core.displayName} 暂不支持 Geyser 跨平台互通"),
                configPatched = false
            )

        val addonDir = File(serverDir, platform.addonDirName).apply { mkdirs() }
        val artifacts = mutableListOf<ResolvedArtifact>()
        val skipped = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        when (platform) {
            GeyserPlatform.Spigot -> {
                val geyserBuild = runCatching { fetchLatestGeyserMcArtifact("geyser", "spigot", "Geyser-Spigot") }.getOrNull()
                if (geyserBuild != null) {
                    artifacts += geyserBuild
                } else {
                    resolveModrinthArtifact("geyser", "Geyser-Spigot", mcVersion, listOf("paper", "spigot", "purpur"), strictMcVersion = false)
                        ?.let { artifacts += it }
                        ?: warnings.add("未能解析 Geyser-Spigot 下载地址")
                }

                val floodgateBuild = runCatching { fetchLatestGeyserMcArtifact("floodgate", "spigot", "Floodgate-Spigot") }.getOrNull()
                if (floodgateBuild != null) {
                    artifacts += floodgateBuild
                } else {
                    resolveModrinthArtifact("floodgate", "Floodgate-Spigot", mcVersion, listOf("paper", "spigot", "purpur"), strictMcVersion = false)
                        ?.let { artifacts += it }
                        ?: warnings.add("未能解析 Floodgate-Spigot 下载地址")
                }

                val latestNative = runCatching { fetchLatestGeyserMcBuild("geyser")?.first }.getOrNull()
                if (needsViaVersionForSpigot(mcVersion, latestNative)) {
                    resolveModrinthArtifact("viaversion", "ViaVersion", mcVersion, listOf("paper", "spigot", "purpur"), strictMcVersion = false)
                        ?.let { artifacts += it }
                        ?: skipped.add("ViaVersion（未找到可用构建）")
                }
            }

            GeyserPlatform.Fabric -> {
                resolveModrinthArtifact("fabric-api", "Fabric API", mcVersion, listOf("fabric"), strictMcVersion = true)
                    ?.let { artifacts += it }
                    ?: warnings.add("未找到适配 $mcVersion 的 Fabric API")

                resolveModrinthArtifact("geyser", "Geyser-Fabric", mcVersion, listOf("fabric"), strictMcVersion = true)
                    ?.let { artifacts += it }
                    ?: warnings.add("Geyser-Fabric 暂不支持 $mcVersion")

                resolveModrinthArtifact("floodgate", "Floodgate-Fabric", mcVersion, listOf("fabric"), strictMcVersion = true)
                    ?.let { artifacts += it }
                    ?: resolveModrinthArtifact("floodgate", "Floodgate-Fabric", mcVersion, listOf("fabric"), strictMcVersion = false)
                        ?.let { artifacts += it }
                    ?: warnings.add("未找到适配 $mcVersion 的 Floodgate-Fabric")
            }

            GeyserPlatform.NeoForge -> {
                resolveModrinthArtifact("geyser", "Geyser-NeoForge", mcVersion, listOf("neoforge"), strictMcVersion = true)
                    ?.let { artifacts += it }
                    ?: warnings.add("Geyser-NeoForge 暂不支持 $mcVersion")

                resolveModrinthArtifact("floodgate", "Floodgate-NeoForge", mcVersion, listOf("neoforge"), strictMcVersion = true)
                    ?.let { artifacts += it }
                    ?: resolveModrinthArtifact("floodgate", "Floodgate-NeoForge", mcVersion, listOf("neoforge"), strictMcVersion = false)
                        ?.let { artifacts += it }
                    ?: warnings.add("未找到适配 $mcVersion 的 Floodgate-NeoForge")
            }
        }

        val installed = mutableListOf<String>()
        val totalItems = artifacts.size.coerceAtLeast(1)
        artifacts.forEachIndexed { idx, artifact ->
            val targetFile = File(addonDir, artifact.fileName)
            // 如果同名组件已有旧版文件，先清理避免双份冲突
            removeConflictingPrefix(addonDir, artifact.displayName, artifact.fileName)
            val sourceLabel = artifact.sources.firstOrNull()?.label ?: "官方源"
            onProgress(
                AddonDownloadProgress(
                    itemIndex = idx + 1,
                    totalItems = totalItems,
                    displayName = artifact.displayName,
                    fileName = artifact.fileName,
                    downloadedBytes = 0L,
                    totalBytes = -1L,
                    speedBps = 0L,
                    sourceLabel = sourceLabel
                )
            )
            runCatching {
                MultiSourceDownload.download(
                    sources = artifact.sources,
                    target = targetFile,
                    perSourceTimeoutMs = 90_000L,
                    overallTimeoutMs = 180_000L,
                    onProgress = { downloaded, total, speed ->
                        onProgress(
                            AddonDownloadProgress(
                                itemIndex = idx + 1,
                                totalItems = totalItems,
                                displayName = artifact.displayName,
                                fileName = artifact.fileName,
                                downloadedBytes = downloaded,
                                totalBytes = total,
                                speedBps = speed,
                                sourceLabel = sourceLabel
                            )
                        )
                    },
                    validate = { file -> validateDownloadedJar(file, artifact.expectedSha256, artifact.expectedSha1) }
                )
            }.onSuccess {
                installed += "${artifact.displayName} (${artifact.fileName})"
            }.onFailure { err ->
                Log.w(TAG, "Failed to install ${artifact.displayName}: ${err.message}")
                warnings += "${artifact.displayName} 下载失败：${err.message ?: "网络异常"}"
            }
        }

        val patched = patchGeyserConfigIfNeeded(serverDir, core, bedrockPort)
        GeyserInstallResult(
            installedFiles = installed,
            skippedItems = skipped,
            warnings = warnings,
            configPatched = patched
        )
    }

    /**
     * 检查并修补 Geyser `config.yml`（如果已存在）。
     * 在开服前和首次启动生成 config.yml 后均可安全重复调用（幂等）。
     */
    fun patchGeyserConfigIfNeeded(
        serverDir: File,
        core: ServerCore? = null,
        bedrockPort: Int = 19132
    ): Boolean {
        val candidateRelPaths = buildList {
            core?.let { GeyserPlatform.forCore(it)?.configRelPath }?.let(::add)
            GeyserPlatform.entries.forEach { add(it.configRelPath) }
        }.distinct()

        var anyPatched = false
        for (rel in candidateRelPaths) {
            val file = File(serverDir, rel)
            if (!file.isFile) continue
            runCatching {
                val original = file.readText(Charsets.UTF_8)
                val updated = patchGeyserConfigText(original, bedrockPort)
                if (updated != original) {
                    file.writeText(updated, Charsets.UTF_8)
                    anyPatched = true
                    Log.i(TAG, "Patched Geyser config: ${file.absolutePath}")
                }
            }.onFailure { e ->
                Log.w(TAG, "Failed to patch ${file.absolutePath}: ${e.message}")
            }
        }
        return anyPatched
    }

    /**
     * 纯函数：对 Geyser `config.yml` 文本执行安全修补（便于单元测试）：
     * - `auth-type: ...` → `auth-type: floodgate`
     * - `clone-remote-port: ...` → `clone-remote-port: false`
     * - `bedrock:` 区块内的 `port: ...` → `port: <bedrockPort>`
     * - 清理 `config-version:` 之后异常残余的非法 YAML 尾部行（仅保留空行与注释行）
     */
    fun patchGeyserConfigText(raw: String, bedrockPort: Int = 19132): String {
        if (raw.isBlank()) return raw
        val lines = raw.replace("\r\n", "\n").split("\n").toMutableList()
        var inBedrockSection = false
        var configVersionLineIdx = -1

        for (i in lines.indices) {
            val line = lines[i]
            val trimmed = line.trim()

            // 检测顶级 section 切换（无前导空格的 key:）
            if (line.isNotEmpty() && !line[0].isWhitespace() && !trimmed.startsWith("#") && trimmed.endsWith(":")) {
                inBedrockSection = trimmed.equals("bedrock:", ignoreCase = true)
            }

            // 1. bedrock 区块内端口与 clone-remote-port
            if (inBedrockSection && !trimmed.startsWith("#")) {
                val portMatch = Regex("^(\\s*port\\s*:\\s*)(\\d+)(.*)$").matchEntire(line)
                if (portMatch != null) {
                    lines[i] = "${portMatch.groupValues[1]}$bedrockPort${portMatch.groupValues[3]}"
                    continue
                }
                val cloneMatch = Regex("^(\\s*clone-remote-port\\s*:\\s*)(true|false)(.*)$", RegexOption.IGNORE_CASE)
                    .matchEntire(line)
                if (cloneMatch != null) {
                    lines[i] = "${cloneMatch.groupValues[1]}false${cloneMatch.groupValues[3]}"
                    continue
                }
                val webrtcPortMatch = Regex("^(\\s*webrtc-port\\s*:\\s*)(\\d+)(.*)$", RegexOption.IGNORE_CASE)
                    .matchEntire(line)
                if (webrtcPortMatch != null) {
                    val altPort = if (bedrockPort < 65535) bedrockPort + 1 else bedrockPort - 1
                    lines[i] = "${webrtcPortMatch.groupValues[1]}$altPort${webrtcPortMatch.groupValues[3]}"
                    continue
                }
                val transportMatch = Regex("^(\\s*transport\\s*:\\s*)([^#\\s]+)(.*)$", RegexOption.IGNORE_CASE)
                    .matchEntire(line)
                if (transportMatch != null) {
                    // Geyser 2.13+ 移除了纯 raknet，默认 nethernet 依赖 glibc/musl 原生 WebRTC 库，
                    // 在 Android Bionic 上会加载失败导致基岩监听完全不启动；设为 both 后可保留纯 Java RakNet 监听。
                    lines[i] = "${transportMatch.groupValues[1]}both${transportMatch.groupValues[3]}"
                    continue
                }
            }

            // 2. auth-type: online / offline / floodgate -> floodgate
            if (!trimmed.startsWith("#")) {
                val authMatch = Regex("^(\\s*auth-type\\s*:\\s*)([^#\\s]+)(.*)$", RegexOption.IGNORE_CASE)
                    .matchEntire(line)
                if (authMatch != null) {
                    lines[i] = "${authMatch.groupValues[1]}floodgate${authMatch.groupValues[3]}"
                    continue
                }
            }

            // 3. 记录 config-version 所在行，用于防止尾部损坏
            if (!trimmed.startsWith("#") && trimmed.startsWith("config-version:")) {
                configVersionLineIdx = i
            }
        }

        // 清理 config-version: 之后非注释/非空行的脏数据（Anvil-MC 曾遇到的 YAML 截断/污染问题）
        if (configVersionLineIdx >= 0 && configVersionLineIdx < lines.lastIndex) {
            val cleaned = lines.subList(0, configVersionLineIdx + 1).toMutableList()
            for (j in (configVersionLineIdx + 1) until lines.size) {
                val t = lines[j].trim()
                if (t.isEmpty() || t.startsWith("#")) {
                    cleaned += lines[j]
                }
            }
            return cleaned.joinToString("\n")
        }

        return lines.joinToString("\n")
    }

    /**
     * 判断某个服务器目录是否已安装 Geyser（用于 PluginsScreen 展示自动更新开关）。
     */
    fun findInstalledGeyserJar(serverDir: File): File? {
        val dirs = listOf(File(serverDir, "plugins"), File(serverDir, "mods"))
        for (dir in dirs) {
            if (!dir.isDirectory) continue
            val match = dir.listFiles()?.firstOrNull { f ->
                f.isFile &&
                    f.name.endsWith(".jar", ignoreCase = true) &&
                    f.name.contains("geyser", ignoreCase = true)
            }
            if (match != null) return match
        }
        return null
    }

    internal fun fetchModrinthSupportedVersions(slug: String, loader: String): Set<String> {
        val encLoader = URLEncoder.encode("[\"$loader\"]", "UTF-8")
        val officialUrl = "https://api.modrinth.com/v2/project/$slug/version?loaders=$encLoader"
        val body = fetchTextWithFallback(MirrorUrlResolver.modrinthApiUrls(officialUrl)) ?: return emptySet()
        val arr = runCatching { json.parseToJsonElement(body).jsonArray }.getOrNull() ?: return emptySet()
        val result = linkedSetOf<String>()
        for (elem in arr) {
            val gv = elem.jsonObject["game_versions"] as? JsonArray ?: continue
            for (v in gv) {
                v.jsonPrimitive.contentOrNull?.takeIf { it.isNotBlank() }?.let { result += it }
            }
        }
        return result
    }

    internal fun resolveModrinthArtifact(
        slug: String,
        displayName: String,
        mcVersion: String,
        loaders: List<String>,
        strictMcVersion: Boolean
    ): ResolvedArtifact? {
        val loaderJson = loaders.joinToString(",") { "\"$it\"" }
        val encLoaders = URLEncoder.encode("[$loaderJson]", "UTF-8")
        val queries = buildList {
            if (mcVersion.isNotBlank()) {
                val encMc = URLEncoder.encode("[\"$mcVersion\"]", "UTF-8")
                add("?game_versions=$encMc&loaders=$encLoaders")
            }
            if (!strictMcVersion) {
                add("?loaders=$encLoaders")
            }
        }
        for (q in queries) {
            val officialUrl = "https://api.modrinth.com/v2/project/$slug/version$q"
            val body = fetchTextWithFallback(MirrorUrlResolver.modrinthApiUrls(officialUrl)) ?: continue
            val arr = runCatching { json.parseToJsonElement(body).jsonArray }.getOrNull() ?: continue
            val firstObj = arr.firstOrNull()?.jsonObject ?: continue
            val files = firstObj["files"]?.jsonArray ?: continue
            val chosen = files.firstOrNull { it.jsonObject["primary"]?.jsonPrimitive?.contentOrNull == "true" }
                ?: files.firstOrNull()
                ?: continue
            val fileObj = chosen.jsonObject
            val url = fileObj["url"]?.jsonPrimitive?.contentOrNull ?: continue
            val fileName = fileObj["filename"]?.jsonPrimitive?.contentOrNull ?: "$slug.jar"
            val hashes = fileObj["hashes"] as? JsonObject
            val sha1 = hashes?.get("sha1")?.jsonPrimitive?.contentOrNull
            val sha256 = hashes?.get("sha512")?.jsonPrimitive?.contentOrNull?.takeIf { false } // sha512 not sha256
            return ResolvedArtifact(
                displayName = displayName,
                fileName = fileName,
                sources = MirrorUrlResolver.modrinthCdnSources(url),
                expectedSha256 = sha256,
                expectedSha1 = sha1
            )
        }
        return null
    }

    internal fun fetchLatestGeyserMcBuild(project: String): Pair<String, Int>? {
        val url = "$GEYSER_API_BASE/projects/$project/versions/latest/builds/latest"
        val body = fetchTextWithFallback(listOf(url)) ?: return null
        val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val version = obj["version"]?.jsonPrimitive?.contentOrNull ?: return null
        val build = obj["build"]?.jsonPrimitive?.intOrNull ?: return null
        return version to build
    }

    private fun fetchLatestGeyserMcArtifact(
        project: String,
        downloadKey: String,
        displayName: String
    ): ResolvedArtifact? {
        val url = "$GEYSER_API_BASE/projects/$project/versions/latest/builds/latest"
        val body = fetchTextWithFallback(listOf(url)) ?: return null
        val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
        val version = obj["version"]?.jsonPrimitive?.contentOrNull ?: return null
        val build = obj["build"]?.jsonPrimitive?.intOrNull ?: return null
        val dlObj = obj["downloads"]?.jsonObject?.get(downloadKey)?.jsonObject ?: return null
        val fileName = dlObj["name"]?.jsonPrimitive?.contentOrNull ?: "$displayName.jar"
        val sha256 = dlObj["sha256"]?.jsonPrimitive?.contentOrNull
        val downloadUrl = "$GEYSER_API_BASE/projects/$project/versions/$version/builds/$build/downloads/$downloadKey"
        return ResolvedArtifact(
            displayName = displayName,
            fileName = fileName,
            sources = MirrorUrlResolver.geyserDownloadSources(downloadUrl),
            expectedSha256 = sha256
        )
    }

    internal fun validateDownloadedJar(
        file: File,
        expectedSha256: String? = null,
        expectedSha1: String? = null
    ): String? {
        if (!file.isFile || file.length() < 1024L) return "文件过小或为空"
        if (!expectedSha256.isNullOrBlank()) {
            val actual = MultiSourceDownload.sha256(file)
            if (!actual.equals(expectedSha256, ignoreCase = true)) {
                return "SHA-256 校验失败"
            }
        }
        if (!expectedSha1.isNullOrBlank()) {
            val actual = PluginManager.computeSha1Hex(file)
            if (!actual.equals(expectedSha1, ignoreCase = true)) {
                return "SHA-1 校验失败"
            }
        }
        val validZip = runCatching {
            JarFile(file).use { it.entries().hasMoreElements() }
        }.getOrDefault(false)
        return if (validZip) null else "非有效 JAR 归档"
    }

    private fun removeConflictingPrefix(dir: File, displayName: String, keepFileName: String) {
        val key = displayName.substringBefore('-').lowercase()
        if (key.length < 4) return
        dir.listFiles()?.forEach { f ->
            if (f.isFile &&
                f.name != keepFileName &&
                f.name.endsWith(".jar", ignoreCase = true) &&
                f.name.lowercase().startsWith(key)
            ) {
                f.delete()
            }
        }
    }

    private fun fetchTextWithFallback(urls: List<String>, timeoutMs: Int = 8_000): String? {
        for (urlStr in urls) {
            val conn = runCatching { URL(urlStr).openConnection() as HttpURLConnection }.getOrNull() ?: continue
            try {
                Tls13Compat.configure(conn)
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.setRequestProperty("User-Agent", "Mineoxa/1.0 (mcserver-manager)")
                if (conn.responseCode in 200..299) {
                    return conn.inputStream.bufferedReader().use { it.readText() }
                }
            } catch (_: Exception) {
                // try next source
            } finally {
                conn.disconnect()
            }
        }
        return null
    }

    internal fun parseVersionTuple(ver: String): Triple<Int, Int, Int>? {
        val nums = ver.split('.').mapNotNull { it.takeWhile(Char::isDigit).toIntOrNull() }
        if (nums.isEmpty()) return null
        return Triple(nums[0], nums.getOrNull(1) ?: 0, nums.getOrNull(2) ?: 0)
    }

    private fun compareVersionTuple(a: Triple<Int, Int, Int>, b: Triple<Int, Int, Int>): Int {
        if (a.first != b.first) return a.first.compareTo(b.first)
        if (a.second != b.second) return a.second.compareTo(b.second)
        return a.third.compareTo(b.third)
    }
}
