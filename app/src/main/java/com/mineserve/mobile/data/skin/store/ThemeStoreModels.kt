package com.mineserve.mobile.data.skin.store

import java.util.Locale
import kotlinx.serialization.Serializable

/**
 * SukiSU-Nova 官方主题商店内置源列表（直接沿用 `ThemeStoreDefaults`）。
 */
object ThemeStoreDefaults {
    const val PRIMARY_BASE_URL = "https://theme.shirkneko.top/"
    const val SECONDARY_BASE_URL = "https://themes.neko.shirkneko.top:8443/"

    val BUILTIN_SOURCES = listOf(
        ThemeStoreSource(
            name = "主源 (theme.shirkneko.top)",
            baseUrl = PRIMARY_BASE_URL,
            isDefault = true
        ),
        ThemeStoreSource(
            name = "备用源 (neko.shirkneko.top)",
            baseUrl = SECONDARY_BASE_URL,
            isDefault = false
        )
    )

    fun normalizeBaseUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (!trimmed.startsWith("https://", ignoreCase = true) &&
            !trimmed.startsWith("http://", ignoreCase = true)
        ) {
            return null
        }
        return if (trimmed.endsWith("/")) trimmed else "$trimmed/"
    }
}

@Serializable
data class ThemeStoreSource(
    val name: String = "",
    val baseUrl: String = "",
    val isDefault: Boolean = false
)

/**
 * 主题商店目录结构（直接沿用 SukiSU-Nova `ThemeStoreCatalog`）。
 */
@Serializable
data class ThemeStoreCatalog(
    val schema: Int = 1,
    val formatVersion: Int = 1,
    val minFormatVersion: Int = 1,
    val supportedFormats: List<Int> = emptyList(),
    val generatedAt: String? = null,
    val maintenance: Boolean = false,
    val themes: List<ThemeStoreEntry> = emptyList()
)

@Serializable
data class ThemeStoreEntry(
    val id: String = "",
    val version: Int = 1,
    val name: String = "",
    val author: String = "",
    val authorHash: String = "",
    val description: String = "",
    val tags: List<String> = emptyList(),
    val adaptive: Boolean = false,
    val dynamic: Boolean = false,
    val r18: Boolean = false,
    val license: String = "",
    val minManagerVersion: Long = 0L,
    val formatVersion: Int = 1,
    val size: Long = 0L,
    val sha256: String = "",
    val path: String = "",
    val previewPath: String = "",
    val avatarPath: String = "",
    val screenshotPaths: List<String> = emptyList(),
    val updatedAt: String = "",
    val changelog: String = "",
    val downloads: Long = 0L,
    val heat: Long = 0L
)

data class ThemeStoreItem(
    val entry: ThemeStoreEntry,
    val source: ThemeStoreSource
) {
    val key: String get() = "${source.baseUrl}|${entry.id}"

    /** 安装到 Mineoxa 本地后的目标主题 ID（与 SukiThemeAdapter 一致）。 */
    val localSkinId: String get() = SukiThemeAdapter.sanitizeId(entry.id.ifBlank { entry.name })
}

enum class ThemeStoreSort(val label: String) {
    Heat("热度"),
    Downloads("下载量"),
    Updated("最近更新"),
    Name("名称")
}

// ── 直接复用自 SukiSU-Nova `ThemeStoreBrowse.kt` 的标签归一化、筛选与分页逻辑 ──

internal const val ADAPTIVE_TAG = "adaptive"
internal const val DYNAMIC_TAG = "dynamic"
internal const val R18_TAG = "r18"
internal const val DYNAMIC_FORMAT_VERSION = 6
internal const val STORE_PAGE_SIZE = 10

private val ADAPTIVE_TAG_ALIASES = setOf(
    "adaptive", "auto", "automatic", "lightdark", "light/dark",
    "自适应", "自适应主题", "自适应主题包"
)

private val DYNAMIC_TAG_ALIASES = setOf(
    DYNAMIC_TAG, "live", "livewallpaper", "live-wallpaper", "animated",
    "动态", "动态壁纸", "动态背景"
)

private val R18_TAGS = setOf(
    R18_TAG, "r-18", "18+", "nsfw", "adult",
    "成人", "成人向", "限制级"
)

internal fun canonicalThemeTag(tag: String): String =
    when (val normalized = tag.trim().lowercase(Locale.ROOT)) {
        in ADAPTIVE_TAG_ALIASES -> ADAPTIVE_TAG
        in DYNAMIC_TAG_ALIASES -> DYNAMIC_TAG
        else -> normalized
    }

internal fun isAdaptiveThemeTag(tag: String): Boolean = canonicalThemeTag(tag) == ADAPTIVE_TAG

internal fun isDynamicThemeTag(tag: String): Boolean = canonicalThemeTag(tag) == DYNAMIC_TAG

internal fun ThemeStoreItem.isAdaptiveTheme(): Boolean =
    entry.adaptive || entry.tags.any(::isAdaptiveThemeTag)

internal fun ThemeStoreItem.isDynamicTheme(): Boolean =
    entry.dynamic ||
        entry.formatVersion >= DYNAMIC_FORMAT_VERSION ||
        entry.tags.any(::isDynamicThemeTag)

internal fun ThemeStoreItem.isR18Theme(): Boolean =
    entry.r18 || entry.tags.any { it.trim().lowercase(Locale.ROOT) in R18_TAGS }

internal fun themeTagDisplayLabel(tag: String): String = when {
    isAdaptiveThemeTag(tag) -> "自适应"
    isDynamicThemeTag(tag) -> "动态"
    canonicalThemeTag(tag) == R18_TAG -> "R18"
    else -> tag
}

internal fun List<ThemeStoreItem>.popularThemeTags(limit: Int = 18): List<String> {
    if (limit <= 0) return emptyList()
    val tags = linkedMapOf<String, Pair<String, Int>>()
    for ((entry) in this) {
        for (raw in entry.tags) {
            val display = raw.trim()
            if (display.isEmpty() || display.length > 24) continue
            val canonical = canonicalThemeTag(display)
            val key = canonical.lowercase(Locale.ROOT)
            val shown = when (canonical) {
                ADAPTIVE_TAG -> ADAPTIVE_TAG
                DYNAMIC_TAG -> DYNAMIC_TAG
                else -> display
            }
            val previous = tags[key]
            tags[key] = (previous?.first ?: shown) to ((previous?.second ?: 0) + 1)
        }
    }
    val ranked = tags.values
        .sortedWith(
            compareByDescending<Pair<String, Int>> { it.second }
                .thenBy { it.first.lowercase(Locale.ROOT) }
        )
        .map { it.first }
    val hasDynamic = any { it.isDynamicTheme() }
    val pinned = buildList {
        add(ADAPTIVE_TAG)
        if (hasDynamic) add(DYNAMIC_TAG)
    }
    return (pinned + ranked.filterNot { isAdaptiveThemeTag(it) || isDynamicThemeTag(it) }).take(limit)
}

internal fun List<ThemeStoreItem>.filterByThemeTags(selected: Set<String>): List<ThemeStoreItem> {
    if (selected.isEmpty()) return this
    val keys = selected.mapTo(mutableSetOf()) { canonicalThemeTag(it) }
    if (keys.isEmpty()) return this
    val wantsAdaptive = ADAPTIVE_TAG in keys
    val wantsDynamic = DYNAMIC_TAG in keys
    return filter { item ->
        (wantsAdaptive && item.isAdaptiveTheme()) ||
            (wantsDynamic && item.isDynamicTheme()) ||
            item.entry.tags.any { canonicalThemeTag(it) in keys }
    }
}

internal fun List<ThemeStoreItem>.filterByQuery(query: String): List<ThemeStoreItem> {
    val q = query.trim().lowercase(Locale.ROOT)
    if (q.isEmpty()) return this
    return filter { item ->
        item.entry.name.lowercase(Locale.ROOT).contains(q) ||
            item.entry.author.lowercase(Locale.ROOT).contains(q) ||
            item.entry.description.lowercase(Locale.ROOT).contains(q) ||
            item.entry.id.lowercase(Locale.ROOT).contains(q) ||
            item.entry.tags.any { it.lowercase(Locale.ROOT).contains(q) }
    }
}

internal fun List<ThemeStoreItem>.sortedByStoreOrder(sort: ThemeStoreSort): List<ThemeStoreItem> =
    when (sort) {
        ThemeStoreSort.Heat -> sortedWith(
            compareByDescending<ThemeStoreItem> { it.entry.heat }
                .thenByDescending { it.entry.downloads }
                .thenByDescending { it.entry.updatedAt }
        )
        ThemeStoreSort.Downloads -> sortedWith(
            compareByDescending<ThemeStoreItem> { it.entry.downloads }
                .thenByDescending { it.entry.heat }
        )
        ThemeStoreSort.Updated -> sortedWith(
            compareByDescending<ThemeStoreItem> { it.entry.updatedAt }
                .thenByDescending { it.entry.downloads }
        )
        ThemeStoreSort.Name -> sortedBy { it.entry.name.lowercase(Locale.ROOT) }
    }

internal fun formatTransferBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    return when {
        bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
        bytes >= kb -> String.format(Locale.US, "%.1f KB", bytes / kb)
        else -> "$bytes B"
    }
}
