package com.mineserve.mobile.ai

import com.mineserve.mobile.data.DownloadMirror
import com.mineserve.mobile.data.DownloadSource
import kotlinx.serialization.Serializable

/**
 * AI Agent 分发清单配置（合并托管于主仓库 `lovehutaocute/Mineoxa` 的 `ai-registry/` 目录）。
 *
 * 托管内容：
 * - `ai-registry/manifest.json`（版本索引、ABI 契约版本、最低 App 版本与强制 SHA-256）
 * - `ai-registry/releases/vX.Y.Z/ai-agent-runtime.dex`（运行时字节码包）
 * - `ai-registry/releases/vX.Y.Z/tool-pack.json`（工具中文名、分组映射、快捷指令与运维 Playbook）
 */
object AiRegistryConfig {

    /** AI 组件分发仓库（owner/repo，已合并至主仓库 Mineoxa） */
    const val DEFAULT_REGISTRY_REPO = "lovehutaocute/Mineoxa"
    const val DEFAULT_REGISTRY_BRANCH = "master"
    const val DEFAULT_REGISTRY_DIR = "ai-registry"

    private const val MANIFEST_PATH = "$DEFAULT_REGISTRY_BRANCH/$DEFAULT_REGISTRY_DIR/manifest.json"

    /**
     * 校验远端组件/清单下载链接：强制 HTTPS 且具备有效主机名，严禁明文 HTTP 防止 DEX 中间人篡改。
     */
    fun isSecureHttpsUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) return false
        val uri = runCatching { java.net.URI(trimmed) }.getOrNull() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
    }

    /**
     * 构造 `manifest.json` 的多源下载地址列表（自定义清单地址优先；否则 GitHub 直连优先以避开 jsDelivr `@master` 12h 缓存，jsDelivr 与反代作为后备）。
     */
    fun manifestSources(
        preferredMirror: DownloadMirror,
        customManifestUrl: String = ""
    ): List<DownloadSource> {
        val custom = customManifestUrl.trim()
        if (custom.isNotEmpty()) {
            require(isSecureHttpsUrl(custom)) {
                "自定义 AI 清单地址必须使用有效的 HTTPS 链接（已拦截明文 HTTP，防止动态运行时被中间人篡改）"
            }
            return listOf(DownloadSource("自定义 AI 清单源", custom))
        }
        val rawGithub = "https://raw.githubusercontent.com/$DEFAULT_REGISTRY_REPO/$MANIFEST_PATH"
        val jsdelivr = "https://cdn.jsdelivr.net/gh/$DEFAULT_REGISTRY_REPO@$DEFAULT_REGISTRY_BRANCH/$DEFAULT_REGISTRY_DIR/manifest.json"
        val fastlyJsdelivr = "https://fastly.jsdelivr.net/gh/$DEFAULT_REGISTRY_REPO@$DEFAULT_REGISTRY_BRANCH/$DEFAULT_REGISTRY_DIR/manifest.json"
        return buildMirroredSources(
            rawUrls = listOf(rawGithub, jsdelivr, fastlyJsdelivr),
            preferredMirror = preferredMirror,
            preferGithubDirect = true
        )
    }

    /**
     * 将清单里的原始 URL 列表按用户所选 [DownloadMirror] 展开为有序的多源候选列表。
     */
    fun artifactSources(
        urls: List<String>,
        preferredMirror: DownloadMirror
    ): List<DownloadSource> = buildMirroredSources(urls, preferredMirror, preferGithubDirect = false)

    private fun buildMirroredSources(
        rawUrls: List<String>,
        preferredMirror: DownloadMirror,
        preferGithubDirect: Boolean = false
    ): List<DownloadSource> {
        val cleaned = rawUrls.map { it.trim() }.filter { isSecureHttpsUrl(it) }
        val result = mutableListOf<DownloadSource>()
        val seen = LinkedHashSet<String>()

        fun add(label: String, url: String) {
            if (seen.add(url)) result += DownloadSource(label, url)
        }

        val githubUrls = cleaned.filter { isGithubDirectUrl(it) }
        val nonGithubUrls = cleaned.filterNot { isGithubDirectUrl(it) }

        val orderedMirrors = buildList {
            if (preferredMirror != DownloadMirror.Auto && !preferredMirror.retired && preferredMirror != DownloadMirror.GitHub) {
                add(preferredMirror)
            }
            DownloadMirror.active.forEach { m ->
                if (m != DownloadMirror.GitHub && m !in this) add(m)
            }
        }

        fun addNonGithub() {
            nonGithubUrls.forEachIndexed { idx, url ->
                val host = runCatching { java.net.URI(url).host ?: "CDN-${idx + 1}" }.getOrDefault("CDN-${idx + 1}")
                add(host, url)
            }
        }

        fun addMirroredGithub() {
            for (mirror in orderedMirrors) {
                val prefix = mirror.proxyPrefix
                if (prefix.isEmpty()) continue
                for (url in githubUrls) {
                    add("${mirror.displayName}", prefix + url)
                }
            }
        }

        fun addGithubDirect() {
            for (url in githubUrls) {
                add("GitHub 直连", url)
            }
        }

        val effectiveDirect = preferGithubDirect ||
            com.mineserve.mobile.data.MirrorUrlResolver.effectiveMirror(preferredMirror) == DownloadMirror.GitHub
        if (effectiveDirect) {
            // 清单需尽快感知新版，优先直连 raw.githubusercontent.com 绕过 jsDelivr 缓存，CDN 与反代作后备
            addGithubDirect()
            addNonGithub()
            addMirroredGithub()
        } else {
            // 1. 优先尝试非 GitHub 边缘 CDN（如 jsDelivr），对国内通常最快
            addNonGithub()
            // 2. GitHub URL 按镜像顺序包装
            addMirroredGithub()
            // 3. GitHub 直连兜底
            addGithubDirect()
        }

        return result
    }

    private fun isGithubDirectUrl(url: String): Boolean =
        url.startsWith("https://github.com/") || url.startsWith("https://raw.githubusercontent.com/")
}

@Serializable
data class AiDistManifest(
    val schemaVersion: Int = 1,
    val registryRepo: String = "",
    val updatedAt: String = "",
    val runtime: AiDistRuntimeArtifact? = null,
    val toolPack: AiDistToolPackArtifact? = null
)

@Serializable
data class AiDistRuntimeArtifact(
    val versionName: String = "",
    val versionCode: Int = 0,
    val abiVersion: Int = 1,
    val minAppVersionCode: Int = 0,
    val size: Long = 0L,
    val sha256: String = "",
    val urls: List<String> = emptyList()
)

@Serializable
data class AiDistToolPackArtifact(
    val version: String = "",
    val size: Long = 0L,
    val sha256: String = "",
    val urls: List<String> = emptyList()
)

@Serializable
data class AiInstalledMeta(
    val runtimeVersionName: String = "",
    val runtimeVersionCode: Int = 0,
    val runtimeAbiVersion: Int = 0,
    val runtimeSha256: String = "",
    val runtimeDexFileName: String = "",
    val toolPackVersion: String = "",
    val toolPackSha256: String = "",
    val installedAtMs: Long = 0L,
    val sourceLabel: String = ""
)
