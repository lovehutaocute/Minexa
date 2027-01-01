package com.mineserve.mobile.data.skin

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.mineserve.mobile.ui.theme.AppearanceColorEngine
import com.mineserve.mobile.ui.theme.SkinDefaults
import java.io.File

/** 已按 light/dark 解析完成的扩展语义色。 */
@Immutable
data class ExtColors(
    val glassTop: Color, val glassMid: Color, val glassBottom: Color,
    val glassRim: Color, val cardRim: Color,
    val pillStart: Color, val pillEnd: Color,
    val navActiveStart: Color, val navActiveEnd: Color,
    val heroTrack: Color, val heroBarStart: Color, val heroBarEnd: Color,
    val heroOnDim: Color, val heroOnSoft: Color,
    val inkTitle: Color, val inkBody: Color, val inkHint: Color,
    val night: Color, val deep: Color, val hydro: Color,
    val gold: Color, val goldInk: Color,
    val topGlow: Color, val navSurface: Color,
    val hasExplicitGold: Boolean = false
)

/** 首页 Hero 卡片上的一张已解码贴纸及其位置/缩放/旋转变换。 */
@Immutable
data class ResolvedSticker(
    val bitmap: ImageBitmap,
    val transform: StickerTransform
)

/** 解码后的主题视觉资产（整屏背景、Hero 卡片图与贴纸、底栏自定义图标及动态媒体文件引用）。 */
@Immutable
data class SkinAssets(
    val background: ImageBitmap? = null,
    val blurredBackground: ImageBitmap? = null,
    val heroCardBackground: ImageBitmap? = null,
    val heroCardStickers: List<ResolvedSticker> = emptyList(),
    val bottomBarIcons: Map<String, ImageBitmap> = emptyMap(),
    val dynamicWallpaperFile: File? = null,
    val dynamicHeroCardFile: File? = null,
    val dynamicWallpaperGeometry: DynamicMediaGeometry = DynamicMediaGeometry(),
    val dynamicHeroCardGeometry: DynamicMediaGeometry = DynamicMediaGeometry()
)

/** 一次 resolve 的结果：令牌、背景、覆盖层与视觉资产均已展开成 Compose 可直接消费的对象。 */
@Immutable
data class SkinResolved(
    val id: String,
    val name: String,
    val scheme: ColorScheme,
    val ext: ExtColors,
    val shape: ShapeTokens,
    val metrics: MetricTokens,
    val typography: TypographyTokens,
    val assets: SkinAssets,
    val isBuiltin: Boolean,
    val isDark: Boolean = false,
    /** 卡片不透明度（0.35..1.0）；1.0 为完全不透明。 */
    val cardAlpha: Float = 1f,
    /** 背景模糊度百分比（0..100）；0 表示不额外模糊。 */
    val backgroundBlurPercent: Int = 0,
    /** 背景暗色压罩百分比（0..100）；null 表示跟随 `metrics.backdropScrimDark`。 */
    val backgroundScrimPercent: Int? = null,
    /** 背景图片静态滤镜（饱和度/对比度/亮度/锐化）。 */
    val backgroundEffects: ImageEffectsConfig? = null,
    /** 底部导航栏是否启用悬浮模糊。 */
    val floatingBottomBarBlur: Boolean = false,
    /** 动态壁纸/动态 Hero 卡片总开关。 */
    val dynamicWallpaperEnabled: Boolean = true,
    /** 仅用于 [SkinRuntime] 内部缓存判定，UI 不要读。 */
    val cacheKey: Pair<Boolean, Int> = false to 0
)

/**
 * 轻量主题包（Schema v2）的运行时视图：配置 + 目录 + 按模式缓存的解码视觉资产。
 *
 * 色彩派生统一复用 [AppearanceColorEngine]；
 * 浅/深双套自适应背景图、Hero 卡片图、贴纸、底栏自定义图标均在 IO 线程按需解码并缓存，
 * 切深浅模式无额外 IO。
 */
class SkinRuntime private constructor(
    val dir: File?,
    val manifest: SkinManifest,
    val themeConfig: SkinThemeConfig,
    val isBuiltin: Boolean
) {
    private var cachedLight: SkinResolved? = null
    private var cachedDark: SkinResolved? = null
    private var cachedLightTokensOnly: SkinResolved? = null
    private var cachedDarkTokensOnly: SkinResolved? = null

    @Volatile private var cachedWidth = 0
    @Volatile private var cachedLightAssets: SkinAssets = SkinAssets()
    @Volatile private var cachedDarkAssets: SkinAssets = SkinAssets()

    /** 是否为 [SkinRuntime.builtin] 生成的兜底实例（无目录、无自定义配置）。 */
    val isFallback: Boolean get() = dir == null

    /** 当前目标宽度对应的主题视觉位图是否已在后台完成预热。 */
    fun isPrewarmed(targetWidthPx: Int): Boolean =
        isFallback || !manifest.hasAnyVisualAsset || (targetWidthPx > 0 && cachedWidth == targetWidthPx)

    /** 当前主题包在指定深浅模式下的默认毛玻璃偏好（null 表示跟随背景图存在与否）。 */
    fun defaultGlassEnabled(dark: Boolean = false): Boolean? =
        themeConfig.variantFor(dark && manifest.supportsDark).glassEnabled

    /** 当前主题包声明的深浅模式偏好（1 = 浅色，2 = 深色，0/null = 跟随系统）。 */
    fun preferredThemeMode(): Int? =
        themeConfig.default.themeMode?.takeIf { it == 1 || it == 2 }

    /** 当前主题包的背景图文件（优先匹配深浅模式对应的背景，其次共用背景）。 */
    fun backgroundFile(dark: Boolean = false): File? {
        val root = dir ?: return null
        val rel = manifest.backgroundPathFor(dark && manifest.supportsDark)
            ?: manifest.backgroundPathFor(!dark)
            ?: return null
        return resolveInside(root, rel)
    }

    /** 收集当前主题包内除主背景外的扩展文件映射（供导出当前外观时完整保留）。 */
    fun exportableExtraFiles(): Map<String, File> {
        val root = dir ?: return emptyMap()
        return buildMap {
            manifest.declaredImagePaths().forEach { (_, rel) ->
                resolveInside(root, rel)?.let { put(rel, it) }
            }
            manifest.declaredDynamicMediaPaths().forEach { (_, rel) ->
                resolveInside(root, rel)?.let { put(rel, it) }
            }
        }
    }

    /** 在 IO 线程上先把视觉位图解码并预模糊，避免首帧或切主题时阻塞主线程。 */
    fun prewarm(targetWidthPx: Int) {
        if (targetWidthPx > 0) decodeAllModeAssets(targetWidthPx)
    }

    /** 退后台时释放解码位图缓存，降低常驻内存。 */
    @Synchronized
    fun clearAssetCache() {
        cachedWidth = -1
        cachedLightAssets = SkinAssets()
        cachedDarkAssets = SkinAssets()
        cachedLight = null
        cachedDark = null
    }

    fun resolve(
        dark: Boolean,
        targetWidthPx: Int,
        allowSyncAssetDecode: Boolean = true
    ): SkinResolved {
        val useDark = dark && manifest.supportsDark
        val key = useDark to targetWidthPx
        val useAssets = allowSyncAssetDecode || isPrewarmed(targetWidthPx)
        if (useAssets) {
            val hit = if (useDark) cachedDark else cachedLight
            if (hit != null && hit.cacheKey == key) return hit
            return build(useDark, targetWidthPx, decodeAssets = true).also {
                if (useDark) cachedDark = it else cachedLight = it
            }
        }
        val hit = if (useDark) cachedDarkTokensOnly else cachedLightTokensOnly
        if (hit != null && hit.cacheKey == key) return hit
        return build(useDark, targetWidthPx, decodeAssets = false).also {
            if (useDark) cachedDarkTokensOnly = it else cachedLightTokensOnly = it
        }
    }

    private fun build(useDark: Boolean, targetWidthPx: Int, decodeAssets: Boolean): SkinResolved {
        val variant = themeConfig.variantFor(useDark)
        val assets = if (decodeAssets) assetsFor(useDark, targetWidthPx) else resolveDynamicFilesOnly()
        val baseline = SkinDefaults.baseline(useDark).copy(
            id = manifest.id,
            name = manifest.name,
            shape = themeConfig.shape,
            metrics = themeConfig.metrics,
            typography = themeConfig.typography,
            assets = assets,
            isBuiltin = isBuiltin,
            isDark = useDark,
            backgroundBlurPercent = variant.backgroundBlurPercent?.coerceIn(0, 100) ?: 0,
            backgroundScrimPercent = variant.backgroundScrimPercent?.coerceIn(0, 100),
            backgroundEffects = themeConfig.appearanceOverlay?.backgroundEffects,
            floatingBottomBarBlur = variant.floatingBottomBarBlur == true,
            cacheKey = useDark to targetWidthPx
        )
        return AppearanceColorEngine.applyOverrides(
            base = baseline,
            config = variant.toAppearanceConfig(),
            dark = useDark,
            customBackdrop = assets.background,
            customBlurredBackdrop = assets.blurredBackground,
            colorStyle = variant.colorStyle,
            overlayTokens = themeConfig.appearanceOverlay?.tokensFor(useDark)
        ).copy(
            id = manifest.id,
            name = manifest.name,
            shape = themeConfig.shape,
            metrics = themeConfig.metrics,
            typography = themeConfig.typography,
            isBuiltin = isBuiltin,
            backgroundEffects = themeConfig.appearanceOverlay?.backgroundEffects,
            floatingBottomBarBlur = variant.floatingBottomBarBlur == true,
            cacheKey = useDark to targetWidthPx
        )
    }

    private fun resolveDynamicFilesOnly(): SkinAssets {
        val root = dir ?: return SkinAssets()
        return SkinAssets(
            dynamicWallpaperFile = manifest.dynamicWallpaper?.let { resolveInside(root, it) },
            dynamicHeroCardFile = manifest.dynamicHeroCard?.let { resolveInside(root, it) },
            dynamicWallpaperGeometry = themeConfig.dynamicWallpaperGeometry?.sanitized() ?: DynamicMediaGeometry(),
            dynamicHeroCardGeometry = themeConfig.dynamicHeroCardGeometry?.sanitized() ?: DynamicMediaGeometry()
        )
    }

    private fun assetsFor(useDark: Boolean, targetWidthPx: Int): SkinAssets {
        decodeAllModeAssets(targetWidthPx)
        return if (useDark) cachedDarkAssets else cachedLightAssets
    }

    @Synchronized
    private fun decodeAllModeAssets(targetWidthPx: Int) {
        if (targetWidthPx == cachedWidth) return
        val root = dir ?: run {
            cachedLightAssets = SkinAssets()
            cachedDarkAssets = SkinAssets()
            cachedWidth = targetWidthPx
            return
        }

        // 1. 共享资产：底栏自定义图标（按相对路径去重解码，循环复用零冗余内存）+ 动态媒体文件引用
        val iconCache = HashMap<String, ImageBitmap>()
        val bottomIcons = LinkedHashMap<String, ImageBitmap>()
        manifest.bottomBarIcons.forEach { (slot, rel) ->
            val bmp = iconCache[rel] ?: resolveInside(root, rel)?.let { decodeBitmap(it, NAV_ICON_TARGET_PX) }
                ?.also { iconCache[rel] = it }
            if (bmp != null) bottomIcons[slot] = bmp
        }
        val dynamicWallpaperFile = manifest.dynamicWallpaper?.let { resolveInside(root, it) }
        val dynamicHeroCardFile = manifest.dynamicHeroCard?.let { resolveInside(root, it) }
        val wallpaperGeom = themeConfig.dynamicWallpaperGeometry?.sanitized() ?: DynamicMediaGeometry()
        val heroGeom = themeConfig.dynamicHeroCardGeometry?.sanitized() ?: DynamicMediaGeometry()

        // 2. 按模式解码背景图、Hero 卡片背景图与贴纸
        val lightPath = manifest.backgroundPathFor(dark = false)
        val darkPath = manifest.backgroundPathFor(dark = true)
        val lightBg = lightPath?.let { resolveInside(root, it) }?.let { decodeBitmap(it, targetWidthPx) }
        val lightBlur = lightBg?.let { blurDownscale(it) }
        val darkBg = if (darkPath == lightPath) lightBg else darkPath?.let { resolveInside(root, it) }?.let { decodeBitmap(it, targetWidthPx) }
        val darkBlur = if (darkPath == lightPath) lightBlur else darkBg?.let { blurDownscale(it) }

        val heroTargetW = targetWidthPx.coerceAtMost(1080)
        val lightCardPath = manifest.cardBackgroundPathFor(dark = false)
        val darkCardPath = manifest.cardBackgroundPathFor(dark = true)
        val lightCardBg = lightCardPath?.let { resolveInside(root, it) }?.let { decodeBitmap(it, heroTargetW) }
        val darkCardBg = if (darkCardPath == lightCardPath) lightCardBg else darkCardPath?.let { resolveInside(root, it) }?.let { decodeBitmap(it, heroTargetW) }

        val lightStickerPaths = manifest.cardStickersFor(dark = false)
        val darkStickerPaths = manifest.cardStickersFor(dark = true)
        val lightStickerTransforms = themeConfig.variantFor(darkMode = false).cardStickerTransforms
        val darkStickerTransforms = themeConfig.variantFor(darkMode = true).cardStickerTransforms

        val lightStickers = decodeStickers(root, lightStickerPaths, lightStickerTransforms)
        val darkStickers = if (darkStickerPaths == lightStickerPaths && darkStickerTransforms == lightStickerTransforms) {
            lightStickers
        } else {
            decodeStickers(root, darkStickerPaths, darkStickerTransforms)
        }

        cachedLightAssets = SkinAssets(
            background = lightBg,
            blurredBackground = lightBlur,
            heroCardBackground = lightCardBg,
            heroCardStickers = lightStickers,
            bottomBarIcons = bottomIcons,
            dynamicWallpaperFile = dynamicWallpaperFile,
            dynamicHeroCardFile = dynamicHeroCardFile,
            dynamicWallpaperGeometry = wallpaperGeom,
            dynamicHeroCardGeometry = heroGeom
        )
        cachedDarkAssets = SkinAssets(
            background = darkBg,
            blurredBackground = darkBlur,
            heroCardBackground = darkCardBg,
            heroCardStickers = darkStickers,
            bottomBarIcons = bottomIcons,
            dynamicWallpaperFile = dynamicWallpaperFile,
            dynamicHeroCardFile = dynamicHeroCardFile,
            dynamicWallpaperGeometry = wallpaperGeom,
            dynamicHeroCardGeometry = heroGeom
        )
        cachedWidth = targetWidthPx
    }

    private fun decodeStickers(
        root: File,
        paths: List<String>,
        transforms: List<StickerTransform>
    ): List<ResolvedSticker> {
        if (paths.isEmpty()) return emptyList()
        return paths.mapIndexedNotNull { idx, rel ->
            val bmp = resolveInside(root, rel)?.let { decodeBitmap(it, STICKER_TARGET_PX) }
                ?: return@mapIndexedNotNull null
            val transform = transforms.getOrNull(idx)?.coerced() ?: StickerTransform()
            ResolvedSticker(bitmap = bmp, transform = transform)
        }
    }

    private fun resolveInside(dir: File, rel: String): File? = runCatching {
        val root = dir.canonicalFile
        val f = File(root, rel).canonicalFile
        if (!f.path.startsWith(root.path + File.separator)) return null
        if (!f.isFile) return null
        f
    }.getOrNull()

    companion object {
        /** 当前版本不内置旧版重型主题包；默认直接提供清爽品牌外观。 */
        val BUILTIN_IDS: Set<String> = emptySet()

        /** 历史版本曾内置的旧版 v1 主题包 id，升级启动时自动清理残留。 */
        internal val LEGACY_BUILTIN_IDS: Set<String> = setOf("furina-cloud", "firefly-pearl", "mist-neutral")

        /** 毛玻璃预模糊缩略倍数（1/18 边长，兼容 API 26+ 且滚动零卡顿）。 */
        private const val BLUR_DIVISOR = 18
        private const val NAV_ICON_TARGET_PX = 96
        private const val STICKER_TARGET_PX = 384

        internal fun blurDownscale(src: ImageBitmap): ImageBitmap? = runCatching {
            val bmp = src.asAndroidBitmap()
            val targetW = (bmp.width / BLUR_DIVISOR).coerceAtLeast(8)
            val targetH = ((bmp.height.toFloat() * targetW / bmp.width).toInt()).coerceAtLeast(8)
            val quarterW = (bmp.width / 4).coerceAtLeast(targetW)
            val quarterH = ((bmp.height.toFloat() * quarterW / bmp.width).toInt()).coerceAtLeast(targetH)
            val quarter = Bitmap.createScaledBitmap(bmp, quarterW, quarterH, true)
            val blurred = Bitmap.createScaledBitmap(quarter, targetW, targetH, true)
            if (quarter !== blurred) quarter.recycle()
            blurred.asImageBitmap()
        }.getOrNull()

        internal fun decodeBitmap(file: File, targetW: Int): ImageBitmap? {
            if (!file.isFile) return null
            return runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                if (bounds.outWidth <= 0) return null
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= targetW && sample < 8) sample *= 2
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeFile(file.path, opts)?.asImageBitmap()
            }.getOrNull()
        }

        /** 解析一个解包后的 v2 主题目录。版本不符 / JSON 非法 / id 非法时返回 null。 */
        fun load(dir: File, isBuiltin: Boolean = false): SkinRuntime? = runCatching {
            val manifest = SkinPack.parseManifest(File(dir, "manifest.json").readText())
            require(manifest.schemaVersion == SkinPack.SCHEMA_VERSION)
            require(SkinPack.validId(manifest.id))
            val themeFile = File(dir, manifest.theme.ifBlank { "theme.json" })
            val themeConfig = if (themeFile.isFile) {
                SkinPack.parseThemeConfig(themeFile.readText())
            } else {
                SkinThemeConfig()
            }
            require(themeConfig.schemaVersion == SkinPack.SCHEMA_VERSION)
            SkinRuntime(dir, manifest, themeConfig, isBuiltin)
        }.getOrNull()

        /** 无主题包时的默认兜底实例。 */
        fun builtin(): SkinRuntime = SkinRuntime(
            dir = null,
            manifest = SkinManifest(
                schemaVersion = SkinPack.SCHEMA_VERSION,
                id = "",
                name = "默认主题",
                supportsDark = true
            ),
            themeConfig = SkinThemeConfig(),
            isBuiltin = true
        )
    }
}
