package com.mineserve.mobile.server

import android.content.Context
import android.util.Log
import com.mineserve.mobile.data.BdsChannel
import com.mineserve.mobile.data.BdsVersionCatalogLoader
import com.mineserve.mobile.data.DownloadSourceHealth
import com.mineserve.mobile.data.ServerCore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

private val VERSION_DIGITS = Regex("\\d+")

/**
 * Maven metadata / GitHub release 里的 `<version>` 取值与 PNX 前缀提取。
 */
private val PNX_METADATA_VERSION = Regex("<version>\\s*([^<]+?)\\s*</version>")
private val PNX_VERSION_PREFIX = Regex("^([0-9]+(?:\\.[0-9]+){1,3})(?:-r\\d+|-PNX)?$")

/**
 * 一个核心的下载描述：直链 + 官方随接口给出的摘要。
 */
internal data class CoreDownload(
    val url: String,
    val sha1: String? = null,
    val sha256: String? = null
) {
    /** 有摘要时的可读标签，用于日志；没有摘要返回 null。 */
    val digestLabel: String?
        get() = when {
            sha256 != null -> "sha256"
            sha1 != null -> "sha1"
            else -> null
        }
}

data class CoreVersionOption(
    val version: String,
    val supportedGameVersion: String? = null,
    val sourceRepository: String? = null,
    val releaseTag: String? = null,
    val assetUrl: String? = null,
    val assetDigest: String? = null,
    val publishedAt: String = "",
    /**
     * 该项来自内置兜底列表（接口不可达/返回空）。
     */
    val isFallback: Boolean = false
)

/**
 * 把 PaperMC v3 的 `versions` 字段平铺成字符串列表。
 */
internal fun parseVersionGroups(versionsEl: JsonElement?): List<String> = when (versionsEl) {
    is JsonObject -> versionsEl.values.flatMap { sub ->
        (sub as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
    }
    is JsonArray -> versionsEl.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    else -> emptyList()
}

/**
 * MC 版本号降序比较器：按数字段逐级比较，保证 `26.2 > 1.21.11 > 1.21.4 > 1.20.6` 这类跨编号体系的排序正确。
 */
internal val mcVersionComparator: Comparator<String> = Comparator { left, right ->
    val leftParts = VERSION_DIGITS.findAll(left).map { it.value.toInt() }.toList()
    val rightParts = VERSION_DIGITS.findAll(right).map { it.value.toInt() }.toList()
    leftParts.zip(rightParts).firstOrNull { it.first != it.second }
        ?.let { (a, b) -> b.compareTo(a) }
        ?: rightParts.size.compareTo(leftParts.size).takeIf { it != 0 }
        ?: right.compareTo(left)
}

/**
 * 由 MC 版本号推导 NeoForge 版本号的「段前缀」，**带尾点**以保证段边界。
 */
internal fun buildNeoForgePrefixes(minecraftVersion: String): List<String> {
    val mc = minecraftVersion.trim().removePrefix("v").removePrefix("V")
    val nf = if (mc.startsWith("1.")) mc.removePrefix("1.") else mc
    return listOf("$nf.")
}

/**
 * 判断某个 NeoForge 版本号是否属于给定 MC 版本（严格点号段边界）。
 */
internal fun neoForgeVersionMatches(mcVersion: String, neoForgeVersion: String): Boolean {
    val mc = mcVersion.trim().removePrefix("v").removePrefix("V")
    val nf = if (mc.startsWith("1.")) mc.removePrefix("1.") else mc
    val clean = neoForgeVersion.split('-').first().trim()
    if (clean == nf) return true
    return clean.startsWith("$nf.")
}

internal fun selectNeoForgeVersion(minecraftVersion: String, versions: List<String>): String? {
    return versions.asSequence()
        .filter { full ->
            if (full.contains("-beta", ignoreCase = true)) return@filter false
            neoForgeVersionMatches(minecraftVersion, full)
        }
        .maxWithOrNull(Comparator { left, right ->
            val leftParts = VERSION_DIGITS.findAll(left).map { it.value.toInt() }.toList()
            val rightParts = VERSION_DIGITS.findAll(right).map { it.value.toInt() }.toList()
            leftParts.zip(rightParts).firstOrNull { it.first != it.second }
                ?.let { (a, b) -> a.compareTo(b) }
                ?: leftParts.size.compareTo(rightParts.size).takeIf { it != 0 }
                ?: left.compareTo(right)
        })
}

/**
 * Extracts core version lists and official/mirror download URL resolution out of [McServerController].
 */
internal class CoreVersionCatalog(
    private val context: Context,
    private val onLog: (String) -> Unit
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val powerNukkitXRepos = listOf(
        "PowerNukkitX/PowerNukkitX",
        "PowerNukkitX/PowerNukkitX-Legacy"
    )

    @Volatile
    private var powerNukkitXVersionCache: Map<String, CoreVersionOption> = emptyMap()

    private class FallbackTracker(var hit: Boolean = false)

    private fun builtinFallbackVersions(tracker: FallbackTracker): List<String> {
        tracker.hit = true
        return DEFAULT_MC_VERSIONS
    }

    fun resolveDownload(core: ServerCore, version: String, loaderVersion: String? = null): CoreDownload {
        return when (core) {
            ServerCore.Paper -> resolvePaperUrl(version)
            ServerCore.Purpur -> CoreDownload(resolvePurpurUrl(version))
            ServerCore.Leaves -> resolveLeavesUrl(version)
            ServerCore.Leaf -> resolveLeafUrl(version)
            ServerCore.Spigot -> CoreDownload("https://cdn.getbukkit.org/spigot/spigot-$version.jar")
            ServerCore.CraftBukkit -> CoreDownload("https://cdn.getbukkit.org/craftbukkit/craftbukkit-$version.jar")
            ServerCore.Fabric -> CoreDownload(resolveFabricUrl(version, loaderVersion))
            ServerCore.Forge -> resolveForgeUrl(version, loaderVersion)
            ServerCore.NeoForge -> resolveNeoForgeUrl(version, loaderVersion)
            ServerCore.Quilt -> resolveQuiltUrl(version)
            ServerCore.Vanilla -> resolveVanillaUrl(version)
            ServerCore.Velocity -> resolveVelocityUrl(version)
            ServerCore.BungeeCord -> CoreDownload(resolveBungeeUrl())
            ServerCore.PowerNukkitX -> resolvePowerNukkitXUrl(version)
            ServerCore.PocketMine -> CoreDownload(resolvePocketMineUrl(version))
            ServerCore.Allay -> resolveAllayUrl(version)
            ServerCore.Bds -> CoreDownload(resolveBdsUrl())
            ServerCore.Unknown -> throw IllegalArgumentException("未知核心类型，无法解析下载地址")
        }
    }

    private fun resolveBdsUrl(): String {
        val build = BdsSupport.parseLatestLinux(fetchText(BdsSupport.DOWNLOAD_LINKS_API))
            ?: throw IllegalStateException("无法解析官方 BDS 下载索引")
        return build.url
    }

    fun resolveDownloadUrls(core: ServerCore, version: String, loaderVersion: String? = null): List<CoreDownload> {
        val official = resolveDownload(core, version, loaderVersion)
        val url = official.url
        val mirrors = when (core) {
            ServerCore.Vanilla -> listOf("https://bmclapi2.bangbang93.com/version/$version/server")
            ServerCore.Forge -> {
                val coordinate = url.substringAfter("/forge/").substringBefore("/")
                val forgeVersion = coordinate.removePrefix("$version-")
                listOf("https://bmclapi2.bangbang93.com/forge/download?mcversion=$version&version=$forgeVersion&category=installer&format=jar")
            }
            ServerCore.Fabric -> listOf(url.replace("https://meta.fabricmc.net/", "https://bmclapi2.bangbang93.com/fabric-meta/"))
            ServerCore.NeoForge -> {
                val ver = url.substringAfter("/neoforge/").substringBefore("/")
                listOf("https://bmclapi2.bangbang93.com/maven/net/neoforged/neoforge/$ver/neoforge-$ver-installer.jar")
            }
            ServerCore.PocketMine, ServerCore.Allay -> githubMirrors(url)
            else -> emptyList()
        }
        val ordered = if (core == ServerCore.PowerNukkitX) {
            if (url.contains("maven.org") || url.contains("maven.aliyun.com") || url.contains("huaweicloud.com")) {
                listOf(
                    url,
                    url.replace("https://repo1.maven.org/maven2", "https://maven.aliyun.com/repository/central"),
                    url.replace("https://repo1.maven.org/maven2", "https://repo.huaweicloud.com/repository/maven")
                ).distinct()
            } else {
                githubMirrors(url)
            }
        } else (mirrors + url).distinct()
        return DownloadSourceHealth.rank(ordered).map { CoreDownload(it, official.sha1, official.sha256) }
    }

    private fun githubMirrors(url: String): List<String> = listOf(
        "https://ghfast.top/$url",
        "https://gh-proxy.com/$url",
        "https://cdn.gh-proxy.com/$url",
        "https://ghproxy.net/$url",
        url
    ).distinct()

    private fun resolvePaperUrl(version: String): CoreDownload {
        val buildsUrl = "https://fill.papermc.io/v3/projects/paper/versions/$version/builds"
        val builds = fetchJsonElement(buildsUrl).jsonArray
        if (builds.isEmpty()) {
            throw RuntimeException("PaperMC v3: no builds for version $version")
        }

        val channelPriority = mapOf("STABLE" to 4, "RECOMMENDED" to 3, "BETA" to 2, "ALPHA" to 1)
        var bestEntry: JsonObject? = null
        var bestPriority = 0
        var bestId = -1

        for (entry in builds) {
            val obj = entry.jsonObject
            val channel = obj["channel"]?.jsonPrimitive?.content ?: continue
            val id = obj["id"]?.jsonPrimitive?.content?.toIntOrNull() ?: continue
            val priority = channelPriority[channel] ?: 0
            if (priority > bestPriority || (priority == bestPriority && id > bestId)) {
                val hasServer = obj["downloads"]?.jsonObject
                    ?.get("server:default")?.jsonObject != null
                if (hasServer) {
                    bestPriority = priority
                    bestId = id
                    bestEntry = obj
                }
            }
        }

        if (bestEntry == null) {
            bestEntry = builds.first().jsonObject
        }

        val downloadUrl = bestEntry["downloads"]?.jsonObject
            ?.get("server:default")?.jsonObject
            ?.get("url")?.jsonPrimitive?.content
            ?: throw RuntimeException("PaperMC v3: no server download URL for version $version")
        val sha256 = bestEntry["downloads"]?.jsonObject
            ?.get("server:default")?.jsonObject
            ?.get("checksums")?.jsonObject
            ?.get("sha256")?.jsonPrimitive?.content
            ?.takeIf { it.length == 64 }

        val buildId = bestEntry["id"]?.jsonPrimitive?.content ?: "?"
        val channel = bestEntry["channel"]?.jsonPrimitive?.content ?: "?"
        Log.i(TAG, "PaperMC v3: selected build $buildId (channel=$channel) for $version")
        return CoreDownload(downloadUrl, sha256 = sha256)
    }

    private fun resolveVanillaUrl(version: String): CoreDownload {
        val manifest = fetchJson("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json")
        val versions = manifest["versions"]?.jsonArray
            ?: throw RuntimeException("Mojang: no versions in manifest")

        var versionMetaUrl: String? = null
        for (v in versions) {
            val obj = v.jsonObject
            if (obj["id"]?.jsonPrimitive?.content == version) {
                versionMetaUrl = obj["url"]?.jsonPrimitive?.content
                break
            }
        }
        if (versionMetaUrl == null) {
            throw RuntimeException("Mojang: version $version not found in manifest")
        }

        val versionMeta = fetchJson(versionMetaUrl)
        val serverObj = versionMeta["downloads"]?.jsonObject?.get("server")?.jsonObject
        val serverUrl = serverObj?.get("url")?.jsonPrimitive?.content
            ?: throw RuntimeException("Mojang: no server.jar URL for version $version")
        val sha1 = serverObj["sha1"]?.jsonPrimitive?.content?.takeIf { it.length == 40 }
        return CoreDownload(serverUrl, sha1 = sha1)
    }

    private fun resolveFabricUrl(version: String, pinnedLoaderVersion: String? = null): String {
        val loaderVer = pinnedLoaderVersion?.trim()?.takeIf { it.isNotBlank() } ?: run {
            val loaderResp = runCatching { fetchJsonElement("https://meta.fabricmc.net/v2/versions/loader") }
                .getOrElse { fetchJsonElement("https://bmclapi2.bangbang93.com/fabric-meta/v2/versions/loader") }
            loaderResp.jsonArray.firstOrNull()
                ?.jsonObject?.get("version")?.jsonPrimitive?.content
                ?: "0.16.5"
        }

        val installerVer = runCatching {
            val installerResp = runCatching { fetchJsonElement("https://meta.fabricmc.net/v2/versions/installer") }
                .getOrElse { fetchJsonElement("https://bmclapi2.bangbang93.com/fabric-meta/v2/versions/installer") }
            installerResp.jsonArray.firstOrNull()
                ?.jsonObject?.get("version")?.jsonPrimitive?.content
        }.getOrNull() ?: "1.0.1"

        return "https://meta.fabricmc.net/v2/versions/loader/$version/$loaderVer/$installerVer/server/jar"
    }

    private fun resolveForgeUrl(version: String, pinnedForgeVersion: String? = null): CoreDownload {
        val cleanPinned = pinnedForgeVersion?.trim()
            ?.removePrefix("forge-")
            ?.removePrefix("$version-")
            ?.takeIf { it.isNotBlank() }
        val forgeVer = cleanPinned ?: run {
            val promotionsUrl = "https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json"
            val resp = fetchJson(promotionsUrl)
            val promos = resp["promos"]?.jsonObject
                ?: throw RuntimeException("Forge: no promotions found")

            val recommendedKey = "$version-recommended"
            val latestKey = "$version-latest"
            promos[recommendedKey]?.jsonPrimitive?.content
                ?: promos[latestKey]?.jsonPrimitive?.content
                ?: throw RuntimeException("Forge: no build for MC $version")
        }

        val url = "https://maven.minecraftforge.net/net/minecraftforge/forge/$version-$forgeVer/forge-$version-$forgeVer-installer.jar"
        return CoreDownload(url, sha1 = fetchMavenSha1(url))
    }

    private fun resolvePurpurUrl(version: String): String {
        return "https://api.purpurmc.org/v2/purpur/$version/latest/download"
    }

    private fun resolveLeavesUrl(version: String): CoreDownload {
        val build = fetchJson("https://api.leavesmc.org/v2/projects/leaves/versions/$version/builds/latest")
        val buildNumber = build["build"]?.jsonPrimitive?.content
            ?: throw RuntimeException("Leaves: no build for $version")
        val application = build["downloads"]?.jsonObject?.get("application")?.jsonObject
        val name = application?.get("name")?.jsonPrimitive?.content
            ?: throw RuntimeException("Leaves: no application download for $version")
        val sha256 = application["sha256"]?.jsonPrimitive?.content?.takeIf { it.length == 64 }
        return CoreDownload(
            "https://api.leavesmc.org/v2/projects/leaves/versions/$version/builds/$buildNumber/downloads/$name",
            sha256 = sha256
        )
    }

    private fun resolveLeafUrl(version: String): CoreDownload {
        val versions = fetchJson("https://api.leafmc.one/v2/projects/leaf/versions/$version")
        val build = versions["builds"]?.jsonArray
            ?.mapNotNull { it.jsonPrimitive.content.toIntOrNull() }
            ?.maxOrNull()
            ?: throw RuntimeException("Leaf: no build for $version")
        val buildJson = fetchJson("https://api.leafmc.one/v2/projects/leaf/versions/$version/builds/$build")
        val primary = buildJson["downloads"]?.jsonObject?.get("primary")?.jsonObject
        val name = primary?.get("name")?.jsonPrimitive?.content
            ?: throw RuntimeException("Leaf: no primary download for $version")
        val sha256 = primary["sha256"]?.jsonPrimitive?.content?.takeIf { it.length == 64 }
        return CoreDownload(
            "https://api.leafmc.one/v2/projects/leaf/versions/$version/builds/$build/downloads/$name",
            sha256 = sha256
        )
    }

    private fun resolveVelocityUrl(version: String): CoreDownload {
        val buildsUrl = "https://fill.papermc.io/v3/projects/velocity/versions/$version/builds"
        val best = selectVelocityBuild(fetchJsonElement(buildsUrl))
            ?: throw RuntimeException("Velocity: no downloadable build for version $version")
        Log.i(TAG, "Velocity: selected build ${best.id} (channel=${best.channel}) for $version")
        return best.download
    }

    private fun resolveBungeeUrl(): String {
        return "https://ci.md-5.net/job/BungeeCord/lastSuccessfulBuild/artifact/bootstrap/target/BungeeCord.jar"
    }

    private fun resolvePocketMineUrl(version: String): String {
        val body = fetchGithubJsonElement(
            "https://raw.githubusercontent.com/pmmp/update.pmmp.io/master/channels/$version.json"
        )
        return (body as? JsonObject)?.get("download_url")?.jsonPrimitive?.content
            ?: throw RuntimeException("PocketMine-MP $version: 通道信息中没有 download_url")
    }

    private fun resolveAllayUrl(version: String): CoreDownload {
        val release = fetchGithubJsonElement(
            "https://api.github.com/repos/AllayMC/Allay/releases/tags/$version"
        ).jsonObject
        val assets = release["assets"]?.jsonArray.orEmpty().map { it.jsonObject }
        if (assets.isEmpty()) throw RuntimeException("Allay $version: release has no assets")
        val asset = assets.firstOrNull {
            it["name"]?.jsonPrimitive?.content?.startsWith("allay", ignoreCase = true) == true
        } ?: assets.first()
        val url = asset["browser_download_url"]?.jsonPrimitive?.content
            ?: throw RuntimeException("Allay $version: asset has no download url")
        val sha256 = asset["digest"]?.jsonPrimitive?.content
            ?.removePrefix("sha256:")
            ?.takeIf { it.length == 64 }
        return CoreDownload(url, sha256 = sha256)
    }

    private fun resolvePowerNukkitXUrl(version: String): CoreDownload {
        powerNukkitXVersionCache[version.trim().removePrefix("v").removePrefix("V").lowercase(Locale.ROOT)]
            ?.assetUrl
            ?.takeIf { it.isNotBlank() }
            ?.let { return CoreDownload(it) }
        val normalized = version.trim().removePrefix("v").removePrefix("V")
        if (normalized.contains("-r") || normalized.endsWith("-PNX", ignoreCase = true)) {
            return CoreDownload(
                "https://repo1.maven.org/maven2/cn/powernukkitx/powernukkitx/$normalized/powernukkitx-$normalized-shaded.jar"
            )
        }
        val release = findPowerNukkitXRelease(version)
        val url = powerNukkitXAsset(release)
            ?.get("browser_download_url")?.jsonPrimitive?.content
            ?: throw RuntimeException("PowerNukkitX $version: release has no powernukkitx.jar asset")
        return CoreDownload(url)
    }

    private fun resolveNeoForgeUrl(version: String, pinnedNeoForgeVersion: String? = null): CoreDownload {
        val cleanPinned = pinnedNeoForgeVersion?.trim()
            ?.removePrefix("neoforge-")
            ?.takeIf { it.isNotBlank() }
        val ver = cleanPinned ?: run {
            val xml = fetchNeoForgeMavenMetadata()
            val versions = Regex("<version>([^<]+)</version>").findAll(xml).map { it.groupValues[1] }.toList()
            selectNeoForgeVersion(version, versions)
                ?: throw RuntimeException("NeoForge: 没有适配 MC $version 的构建，请改用其他 MC 版本")
        }
        val url = "https://maven.neoforged.net/releases/net/neoforged/neoforge/$ver/neoforge-$ver-installer.jar"
        return CoreDownload(url, sha1 = fetchMavenSha1(url))
    }

    private fun fetchNeoForgeMavenMetadata(): String {
        val candidates = listOf(
            "https://bmclapi2.bangbang93.com/maven/net/neoforged/neoforge/maven-metadata.xml",
            "https://maven.neoforged.net/releases/net/neoforged/neoforge/maven-metadata.xml"
        )
        var last: Exception? = null
        for (url in candidates) {
            try {
                return fetchText(url)
            } catch (e: Exception) {
                last = e
                Log.w(TAG, "NeoForge 元数据源失败，尝试下一个: $url (${e.message})")
            }
        }
        throw last ?: RuntimeException("NeoForge: maven 元数据不可用")
    }

    private fun resolveQuiltUrl(version: String): CoreDownload {
        val resp = fetchJson("https://meta.quiltmc.org/v3/versions/installer")
        val installerVer = resp.jsonArray.firstOrNull()?.jsonObject
            ?.get("version")?.jsonPrimitive?.content
            ?: throw RuntimeException("Quilt: no installer version")
        val url = "https://maven.quiltmc.org/repository/release/org/quiltmc/quilt-installer/$installerVer/quilt-installer-$installerVer.jar"
        return CoreDownload(url, sha1 = fetchMavenSha1(url))
    }

    private fun fetchMavenSha1(url: String, timeoutMs: Int = 4_000): String? = runCatching {
        val conn = URL("$url.sha1").openConnection() as HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.setRequestProperty("User-Agent", "Minexa/1.0")
        try {
            if (conn.responseCode !in 200..299) return@runCatching null
            conn.inputStream.bufferedReader().use { it.readText() }
                .trim()
                .split(Regex("\\s+"))
                .firstOrNull()
                ?.lowercase(Locale.ROOT)
                ?.takeIf { it.length == 40 && it.all { c -> c in "0123456789abcdef" } }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun fetchText(urlStr: String): String {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", "Minexa/1.0 (Android)")
            val code = conn.responseCode
            if (code !in 200..299) throw RuntimeException("HTTP $code")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchJson(urlStr: String): JsonObject = fetchJsonElement(urlStr).jsonObject

    private fun fetchJsonElement(urlStr: String): JsonElement {
        var lastError: Exception? = null
        repeat(3) { attempt ->
            val conn = URL(urlStr).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 15_000 + attempt * 10_000
                conn.readTimeout = 30_000 + attempt * 10_000
                conn.setRequestProperty("User-Agent", "Minexa/1.0")
                conn.setRequestProperty("Accept", "application/json")
                conn.instanceFollowRedirects = true

                val code = conn.responseCode
                if (code != 200) {
                    val errBody = try { conn.errorStream?.bufferedReader()?.use { it.readText() }?.take(200) } catch (_: Exception) { null }
                    Log.w(TAG, "fetchJsonElement attempt ${attempt + 1}: HTTP $code for $urlStr, body=$errBody")
                    throw RuntimeException("HTTP $code: ${conn.responseMessage}")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                return json.parseToJsonElement(body)
            } catch (e: Exception) {
                Log.w(TAG, "fetchJsonElement attempt ${attempt + 1} failed: ${e.message}")
                lastError = e
                if (attempt < 2) {
                    try { Thread.sleep(1500L * (attempt + 1)) } catch (_: InterruptedException) {}
                }
            } finally {
                conn.disconnect()
            }
        }
        throw lastError ?: RuntimeException("fetchJsonElement failed: $urlStr")
    }

    suspend fun fetchVersions(core: ServerCore): List<String> = fetchVersionOptions(core).map { it.version }

    suspend fun fetchBdsVersionOptions(): List<CoreVersionOption> {
        val catalog = BdsVersionCatalogLoader.load(context).getOrElse { e ->
            throw RuntimeException("无法获取 BDS 版本清单：${e.message ?: "网络不可用"}", e)
        }
        return catalog.entries
            .filter { it.installable }
            .map { entry ->
                CoreVersionOption(
                    version = entry.version,
                    supportedGameVersion = if (entry.channel == BdsChannel.Preview) "Preview" else null,
                    assetUrl = entry.url,
                    assetDigest = entry.sha256
                )
            }
    }

    suspend fun fetchVersionOptions(core: ServerCore): List<CoreVersionOption> {
        val fallback = FallbackTracker()
        val options = when (core) {
            ServerCore.Paper -> fetchPaperVersions(fallback).map(::CoreVersionOption)
            ServerCore.Purpur -> fetchPurpurVersions(fallback).map(::CoreVersionOption)
            ServerCore.Leaves -> fetchLeavesVersions(fallback).map(::CoreVersionOption)
            ServerCore.Leaf -> fetchLeafVersions(fallback).map(::CoreVersionOption)
            ServerCore.Spigot, ServerCore.CraftBukkit -> DEFAULT_MC_VERSIONS.map(::CoreVersionOption)
            ServerCore.Vanilla -> fetchVanillaVersions(fallback).map(::CoreVersionOption)
            ServerCore.Fabric -> fetchFabricVersions(fallback).map(::CoreVersionOption)
            ServerCore.Forge -> fetchForgeVersions(fallback).map(::CoreVersionOption)
            ServerCore.NeoForge -> fetchNeoForgeVersions(fallback).map(::CoreVersionOption)
            ServerCore.Quilt -> fetchQuiltVersions(fallback).map(::CoreVersionOption)
            ServerCore.Velocity -> fetchVelocityVersions(fallback).map(::CoreVersionOption)
            ServerCore.BungeeCord -> fetchBungeeVersions().map(::CoreVersionOption)
            ServerCore.PowerNukkitX -> fetchPowerNukkitXVersionOptions()
            ServerCore.PocketMine -> fetchPocketMineVersions()
            ServerCore.Allay -> fetchAllayVersionOptions()
            ServerCore.Bds -> fetchBdsVersionOptions()
            ServerCore.Unknown -> emptyList()
        }
        return if (!fallback.hit) {
            options
        } else {
            onLog("[version] ${core.displayName} 版本列表接口不可用，已回退到内置列表")
            options.map { it.copy(isFallback = true) }
        }
    }

    private fun fetchPurpurVersions(fallback: FallbackTracker): List<String> {
        val resp = fetchJson("https://api.purpurmc.org/v2/purpur")
        return resp["versions"]?.jsonArray
            ?.map { it.jsonPrimitive.content }
            ?.filter { !it.contains("rc") && !it.contains("pre") }
            ?.sortedWith(mcVersionComparator) ?: builtinFallbackVersions(fallback)
    }

    private fun fetchLeavesVersions(fallback: FallbackTracker): List<String> =
        fetchProjectVersions("https://api.leavesmc.org/v2/projects/leaves", fallback)

    private fun fetchLeafVersions(fallback: FallbackTracker): List<String> =
        fetchProjectVersions("https://api.leafmc.one/v2/projects/leaf", fallback)

    private fun fetchProjectVersions(url: String, fallback: FallbackTracker): List<String> = runCatching {
        fetchJson(url)["versions"]?.jsonArray
            ?.map { it.jsonPrimitive.content }
            ?.filter { it.isNotBlank() }
            ?.sortedWith(mcVersionComparator)
            ?.take(30)
            ?.takeIf { it.isNotEmpty() }
    }.getOrNull() ?: builtinFallbackVersions(fallback)

    private fun fetchVelocityVersions(fallback: FallbackTracker): List<String> {
        val resp = fetchJson("https://fill.papermc.io/v3/projects/velocity")
        val all = parseVersionGroups(resp["versions"])
        val stable = all.filter { it.isNotBlank() && !it.contains("SNAPSHOT", ignoreCase = true) }
        return stable.sortedWith(mcVersionComparator).ifEmpty { builtinFallbackVersions(fallback) }
    }

    private fun fetchBungeeVersions(): List<String> = listOf("latest")

    private fun fetchPocketMineVersions(): List<CoreVersionOption> = runCatching {
        val pattern = Regex("^5(\\.\\d+)*$")
        fetchGithubJsonElement("https://api.github.com/repos/pmmp/update.pmmp.io/contents/channels")
            .jsonArray
            .mapNotNull { it.jsonObject["name"]?.jsonPrimitive?.content }
            .filter { it.endsWith(".json") }
            .map { it.removeSuffix(".json") }
            .filter { pattern.matches(it) }
            .filter { versionAtMost(it, PMMP_MAX_COMPAT_VERSION) }
            .sortedWith(
                Comparator { a, b ->
                    val pa = a.split(".").map { it.toIntOrNull() ?: 0 }
                    val pb = b.split(".").map { it.toIntOrNull() ?: 0 }
                    for (i in 0 until maxOf(pa.size, pb.size)) {
                        val va = pa.getOrElse(i) { 0 }
                        val vb = pb.getOrElse(i) { 0 }
                        if (va != vb) return@Comparator vb - va
                    }
                    0
                }
            )
            .map(::CoreVersionOption)
    }.getOrElse {
        onLog("[download] PocketMine-MP 版本源失败: ${it.message ?: "unknown"}")
        listOf(CoreVersionOption(PMMP_MAX_COMPAT_VERSION, "当前 PHP 运行时兼容的最新版本", isFallback = true))
    }

    private fun versionAtMost(a: String, b: String): Boolean {
        val pa = a.split(".").map { it.toIntOrNull() ?: 0 }
        val pb = b.split(".").map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va < vb
        }
        return true
    }

    private fun fetchAllayVersionOptions(): List<CoreVersionOption> = runCatching {
        fetchGithubJsonElement("https://api.github.com/repos/AllayMC/Allay/releases?per_page=30")
            .jsonArray
            .map { it.jsonObject }
            .filter {
                !(it["draft"]?.jsonPrimitive?.boolean ?: false) &&
                    !(it["prerelease"]?.jsonPrimitive?.boolean ?: false)
            }
            .sortedByDescending { it["published_at"]?.jsonPrimitive?.content.orEmpty() }
            .mapNotNull { release ->
                val tag = release["tag_name"]?.jsonPrimitive?.content?.trim()?.removePrefix("v")
                    ?: return@mapNotNull null
                CoreVersionOption(tag, publishedAt = release["published_at"]?.jsonPrimitive?.content.orEmpty())
            }
    }.getOrElse {
        onLog("[download] Allay 版本源失败: ${it.message ?: "unknown"}")
        listOf(CoreVersionOption("latest", "官方最新版", isFallback = true))
    }

    private fun fetchPowerNukkitXVersionOptions(): List<CoreVersionOption> {
        val releaseObjects = powerNukkitXRepos.flatMap { repoName ->
            runCatching {
                fetchGithubJsonElement("https://api.github.com/repos/$repoName/releases?per_page=100")
                    .jsonArray.map { it.jsonObject }
            }.getOrElse { e ->
                onLog("[download] PowerNukkitX 版本源失败: $repoName (${e.message ?: "unknown"})")
                emptyList()
            }
        }
        val releaseOptions = releaseObjects
            .filter {
                !(it["draft"]?.jsonPrimitive?.boolean ?: false) &&
                    !(it["prerelease"]?.jsonPrimitive?.boolean ?: false)
            }
            .mapNotNull { release ->
                val rawTag = release["tag_name"]?.jsonPrimitive?.content?.trim() ?: return@mapNotNull null
                val tag = rawTag.removePrefix("v").removePrefix("V").trim()
                val assets = release["assets"]?.jsonArray.orEmpty().map { it.jsonObject }
                val asset = assets.firstOrNull { it["name"]?.jsonPrimitive?.content.equals("powernukkitx.jar", true) }
                    ?: assets.firstOrNull { it["name"]?.jsonPrimitive?.content?.endsWith(".jar", true) == true }
                val body = release["body"]?.jsonPrimitive?.content.orEmpty()
                val name = release["name"]?.jsonPrimitive?.content.orEmpty()
                val assetNames = assets.mapNotNull { it["name"]?.jsonPrimitive?.content }
                CoreVersionOption(
                    tag,
                    parsePowerNukkitXGameVersion("$name\n$body", assetNames),
                    sourceRepository = release["html_url"]?.jsonPrimitive?.content
                        ?.removePrefix("https://github.com/")?.substringBefore("/releases"),
                    releaseTag = rawTag,
                    assetUrl = asset?.get("browser_download_url")?.jsonPrimitive?.content,
                    assetDigest = asset?.get("digest")?.jsonPrimitive?.content?.removePrefix("sha256:"),
                    publishedAt = release["published_at"]?.jsonPrimitive?.content.orEmpty()
                )
            }
        val legacyMavenOptions = fetchPowerNukkitXLegacyMavenOptions()
        val options = (releaseOptions + legacyMavenOptions)
            .distinctBy { it.version.lowercase(Locale.ROOT) }
            .sortedWith(compareByDescending<CoreVersionOption> { it.publishedAt }.thenBy { it.version })
        if (options.isNotEmpty()) {
            powerNukkitXVersionCache = options.associateBy { it.version.lowercase(Locale.ROOT) }
            return options
        }
        powerNukkitXVersionCache = emptyMap()
        onLog("[download] PowerNukkitX 核心版本信息获取失败，使用 latest 兜底")
        return listOf(CoreVersionOption("latest", "官方未标注"))
    }

    private fun fetchPowerNukkitXLegacyMavenOptions(): List<CoreVersionOption> {
        val metadataUrls = listOf(
            "https://repo1.maven.org/maven2/cn/powernukkitx/powernukkitx/maven-metadata.xml",
            "https://maven.aliyun.com/repository/central/cn/powernukkitx/powernukkitx/maven-metadata.xml",
            "https://repo.huaweicloud.com/repository/maven/cn/powernukkitx/powernukkitx/maven-metadata.xml"
        )
        val xml = metadataUrls.asSequence().mapNotNull { url -> runCatching { fetchText(url) }.getOrNull() }.firstOrNull()
            ?: return emptyList()
        return PNX_METADATA_VERSION
            .findAll(xml)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotBlank() }
            .map { version ->
                CoreVersionOption(
                    version = version,
                    supportedGameVersion = PNX_VERSION_PREFIX.find(version)?.groupValues?.get(1),
                    sourceRepository = "PowerNukkitX/PowerNukkitX-Legacy",
                    releaseTag = version,
                    assetUrl = "https://repo1.maven.org/maven2/cn/powernukkitx/powernukkitx/$version/powernukkitx-$version-shaded.jar"
                )
            }
            .toList()
            .also { onLog("[download] PowerNukkitX-Legacy Maven 版本: ${it.size} 个") }
    }

    private fun parsePowerNukkitXGameVersion(body: String, assetNames: List<String> = emptyList()): String? {
        val patterns = listOf(
            Regex("(?i)(?:support(?:s|ed)?|compatible with)\\s*(?:bedrock|minecraft)?\\s*(?:version|v)?\\s*[:：-]?\\s*([0-9]+(?:\\.[0-9]+)+)"),
            Regex("(?i)update\\s+to\\s+(?:bedrock\\s+)?([0-9]+(?:\\.[0-9]+)+)"),
            Regex("(?i)(?:bedrock|minecraft)\\s*(?:version|v)?\\s*[|:：-]?\\s*([0-9]+(?:\\.[0-9]+)+)")
        )
        val text = if (assetNames.isEmpty()) body else body + "\n" + assetNames.joinToString("\n")
        return patterns.firstNotNullOfOrNull { pattern -> pattern.find(text)?.groupValues?.get(1) }
    }

    fun resolvePowerNukkitXDigest(version: String): String? {
        val cached = powerNukkitXVersionCache[version.trim().removePrefix("v").removePrefix("V").lowercase(Locale.ROOT)]
        if (cached != null) return cached.assetDigest?.takeIf { it.isNotBlank() }
        return powerNukkitXAsset(findPowerNukkitXRelease(version))
            ?.get("digest")?.jsonPrimitive?.content
            ?.removePrefix("sha256:")
    }

    private fun findPowerNukkitXRelease(version: String): JsonObject {
        var last: Exception? = null
        for (repoName in powerNukkitXRepos) {
            try {
                val normalized = version.trim().removePrefix("v").removePrefix("V")
                val endpoint = if (normalized == "latest") {
                    "https://api.github.com/repos/$repoName/releases/latest"
                } else {
                    val tag = URLEncoder.encode(normalized, "UTF-8")
                    "https://api.github.com/repos/$repoName/releases/tags/$tag"
                }
                val release = runCatching { fetchGithubJson(endpoint) }.getOrNull()
                    ?: if (normalized == "latest") null else {
                        val tag = URLEncoder.encode("v$normalized", "UTF-8")
                        runCatching { fetchGithubJson("https://api.github.com/repos/$repoName/releases/tags/$tag") }.getOrNull()
                    }
                if (release != null && powerNukkitXAsset(release) != null) return release
            } catch (e: Exception) {
                last = e
                onLog("[download] PowerNukkitX 仓库回退: $repoName")
            }
        }
        throw last ?: RuntimeException("PowerNukkitX release unavailable")
    }

    private fun powerNukkitXAsset(release: JsonObject): JsonObject? = release["assets"]?.jsonArray
        ?.map { it.jsonObject }
        ?.firstOrNull { it["name"]?.jsonPrimitive?.content.equals("powernukkitx.jar", true) }

    private fun fetchGithubJson(url: String): JsonObject = fetchGithubJsonElement(url).jsonObject

    private fun fetchGithubJsonElement(url: String): JsonElement {
        val candidates = listOf(
            url,
            "https://cdn.gh-proxy.com/$url",
            "https://ghfast.top/$url",
            "https://gh-proxy.com/$url",
            "https://ghproxy.net/$url"
        ).distinct()
        var last: Exception? = null
        for (candidate in candidates) {
            try {
                return fetchJsonElement(candidate)
            } catch (e: Exception) {
                last = e
                onLog("[download] GitHub 版本源失败，尝试下一个镜像: $candidate")
            }
        }
        throw last ?: RuntimeException("GitHub API unavailable")
    }

    private fun fetchNeoForgeVersions(fallback: FallbackTracker): List<String> = runCatching {
        val xml = fetchNeoForgeMavenMetadata()
        val all = Regex("<version>([^<]+)</version>").findAll(xml).map { it.groupValues[1] }.toList()
        val mcVersions = LinkedHashSet<String>()
        for (full in all) {
            if (full.contains("-beta", ignoreCase = true) || full.contains("-rc", ignoreCase = true)) continue
            val clean = full.split('-').first()
            val parts = clean.split('.')
            if (parts.size < 2) continue
            val mc = if (parts.size >= 4) {
                parts.subList(0, 3).joinToString(".")
            } else {
                parts.subList(0, 2).joinToString(".")
            }
            mcVersions.add(mc)
        }
        if (mcVersions.isEmpty()) return@runCatching builtinFallbackVersions(fallback)
        mcVersions.map { mc ->
            if (mc.startsWith("21.") || mc.startsWith("20.") ||
                mc.startsWith("19.") || mc.startsWith("18.") ||
                mc.startsWith("17.") || mc.startsWith("16.")
            ) "1.$mc" else mc
        }.sortedWith(mcVersionComparator)
    }.getOrNull()?.takeIf { it.isNotEmpty() } ?: builtinFallbackVersions(fallback)

    private fun fetchQuiltVersions(fallback: FallbackTracker): List<String> = runCatching {
        val resp = fetchJsonElement("https://meta.quiltmc.org/v3/versions/game")
        val versions = resp.jsonArray
            .filter { it.jsonObject["stable"]?.jsonPrimitive?.content == "true" }
            .mapNotNull { it.jsonObject["version"]?.jsonPrimitive?.content }
            .filter { it.isNotBlank() }
        if (versions.isEmpty()) return@runCatching builtinFallbackVersions(fallback)
        versions.sortedWith(mcVersionComparator).take(60)
    }.getOrNull()?.takeIf { it.isNotEmpty() } ?: builtinFallbackVersions(fallback)

    private fun fetchPaperVersions(fallback: FallbackTracker): List<String> {
        val resp = fetchJson("https://fill.papermc.io/v3/projects/paper")
        return parseVersionGroups(resp["versions"])
            .filter { it.isNotBlank() && !it.contains("rc") && !it.contains("pre") }
            .sortedWith(mcVersionComparator)
            .ifEmpty { builtinFallbackVersions(fallback) }
    }

    private fun fetchVanillaVersions(fallback: FallbackTracker): List<String> {
        val manifest = fetchJson("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json")
        val versions = manifest["versions"]?.jsonArray
            ?: return builtinFallbackVersions(fallback)
        return versions.map { it.jsonObject["id"]?.jsonPrimitive?.content ?: "" }
            .filter {
                it.isNotEmpty() &&
                    !it.contains("experimental") &&
                    !it.contains("snapshot", ignoreCase = true) &&
                    !it.contains("pre") &&
                    !it.contains("rc")
            }
            .filter { it.count { c -> c == '.' } >= 1 }
            .sortedWith(mcVersionComparator)
            .take(60)
    }

    private fun fetchFabricVersions(fallback: FallbackTracker): List<String> = runCatching {
        val resp = fetchJsonElement("https://meta.fabricmc.net/v2/versions/game")
        val versions = resp.jsonArray
            .filter { it.jsonObject["stable"]?.jsonPrimitive?.boolean ?: false }
            .mapNotNull { it.jsonObject["version"]?.jsonPrimitive?.content }
            .filter { it.isNotBlank() }
        if (versions.isEmpty()) return@runCatching builtinFallbackVersions(fallback)
        versions.sortedWith(mcVersionComparator).take(60)
    }.getOrNull()?.takeIf { it.isNotEmpty() } ?: builtinFallbackVersions(fallback)

    private fun fetchForgeVersions(fallback: FallbackTracker): List<String> = runCatching {
        val resp = fetchJson("https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json")
        val promos = resp["promos"]?.jsonObject ?: return@runCatching builtinFallbackVersions(fallback)
        val mcVersions = promos.keys
            .map { it.substringBeforeLast('-') }
            .filter { it.isNotBlank() && it.count { c -> c == '.' } >= 1 }
            .toSet()
        if (mcVersions.isEmpty()) return@runCatching builtinFallbackVersions(fallback)
        mcVersions.sortedWith(mcVersionComparator)
    }.getOrNull()?.takeIf { it.isNotEmpty() } ?: builtinFallbackVersions(fallback)

    companion object {
        private const val TAG = "CoreVersionCatalog"
        private const val PMMP_MAX_COMPAT_VERSION = "5.33.1"

        private val DEFAULT_MC_VERSIONS = listOf(
            "26.3", "26.2", "26.1",
            "1.21.11", "1.21.10", "1.21.9", "1.21.8", "1.21.7", "1.21.6",
            "1.21.5", "1.21.4", "1.21.3", "1.21.2", "1.21.1", "1.21",
            "1.20.6", "1.20.5", "1.20.4", "1.20.3", "1.20.2", "1.20.1", "1.20",
            "1.19.4", "1.19.3", "1.19.2", "1.19.1", "1.19",
            "1.18.2", "1.18.1", "1.18",
            "1.17.1", "1.17",
            "1.16.5", "1.16.4", "1.16.3", "1.16.2", "1.16.1", "1.16"
        )
    }
}
