package com.mineserve.mobile.data.skin

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.ui.graphics.ImageBitmap
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mineserve.mobile.data.skin.store.SukiThemeImportMeta
import java.io.File
import java.io.OutputStream
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** 列表里的一条主题。只带 UI 需要展示的字段，图片路径留给 UI 自己按需解码。 */
data class SkinEntry(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val previewFile: File?,
    val isBuiltin: Boolean,
    /** 目录存在但 manifest 解析失败 —— 列表里标红，允许删除。 */
    val broken: Boolean = false
)

data class SkinState(
    val loading: Boolean = true,
    val installed: List<SkinEntry> = emptyList(),
    val activeId: String = "",
    /** 已加载的运行时；light/dark 的解析交给 Compose 层（见 MineServeMobileTheme）。 */
    val active: SkinRuntime? = null,
    /** 当前 [active] 在主屏目标宽度下的位图是否已预热完成（防止复用实例时被 Compose 跳过重组）。 */
    val activeAssetsReady: Boolean = false,
    /**
     * 毛玻璃的手动设置：null = 没手动设过，跟随主题（启用主题包就开、未启用就关）。
     *
     * 用户在「外观」页拨动开关后会持久化为明确布尔值，应用重启后保持不变。
     */
    val glassOverride: Boolean? = null,
    /** 用户在「外观」页配置的自定义配色与自定义背景元数据。 */
    val appearance: AppearanceConfig = AppearanceConfig(),
    /** 已解码的自定义背景图（与主题包背景互斥叠加，优先于主题包背景）。 */
    val customBackdrop: ImageBitmap? = null,
    /** 自定义背景图的预模糊小图（供毛玻璃面板采样）。 */
    val customBlurredBackdrop: ImageBitmap? = null,
    /** 最近一次从背景图提取出的色板，用于外观页展示候选提取色。 */
    val extractedPalette: ExtractedPalette? = null,
    /** 一次性提示，消费后置空。 */
    val message: String? = null
) {
    /** 当前是否启用毛玻璃 = 手动设置优先，其次主题包偏好，否则跟随「是否有背景图」。 */
    val glassEnabled: Boolean
        get() = glassOverride
            ?: active?.takeIf { !it.isFallback }?.defaultGlassEnabled()
            ?: (activeId.isNotEmpty() && hasBackdropImage)

    /** 当前是否具备可提取色调的背景图片（自定义背景图或当前生效主题包的背景图）。 */
    val hasBackdropImage: Boolean
        get() = customBackdrop != null ||
            appearance.hasCustomBackdrop ||
            (active != null && !active.isFallback && active.backgroundFile() != null)
}

/** DataStore 委托必须是顶层属性：放在类里会对每个实例重复创建，触发多实例崩溃。 */
private val Context.skinDataStore: DataStore<Preferences> by preferencesDataStore(name = "skin")

/**
 * 主题与外观仓库：管理已安装主题包、自定义主题颜色、自定义背景图片、提取色调与卡片毛玻璃开关。
 *
 * 所有设置持久化于 DataStore，冷启动同步预解析色彩令牌避免首帧闪烁，位图解码放 IO 线程。
 */
class SkinRepository(
    private val context: Context,
    private val installer: SkinInstaller,
    private val dataStore: DataStore<Preferences> = context.skinDataStore
) {
    private val _state = MutableStateFlow(SkinState())
    val state: StateFlow<SkinState> = _state.asStateFlow()

    @Volatile private var cachedBackdropVersion: Long = 0L
    @Volatile private var cachedBackdrop: ImageBitmap? = null
    @Volatile private var cachedBlurredBackdrop: ImageBitmap? = null

    private object Key {
        val ACTIVE = stringPreferencesKey("active_id")

        /** 毛玻璃手动设置：`on` / `off` / 不存在（跟随主题）。 */
        val GLASS = stringPreferencesKey("glass_mode")

        val PRIMARY_COLOR = intPreferencesKey("appearance_primary")
        val SECONDARY_COLOR = intPreferencesKey("appearance_secondary")
        val TERTIARY_COLOR = intPreferencesKey("appearance_tertiary")
        val BACKGROUND_COLOR = intPreferencesKey("appearance_background")
        val SURFACE_COLOR = intPreferencesKey("appearance_surface")
        val CARD_ALPHA = floatPreferencesKey("appearance_card_alpha")
        val BACKDROP_VERSION = longPreferencesKey("appearance_backdrop_ver")
        val BACKGROUND_BLUR = intPreferencesKey("appearance_bg_blur")
        val BACKGROUND_SCRIM = intPreferencesKey("appearance_bg_scrim")
        val DYNAMIC_WALLPAPER = booleanPreferencesKey("appearance_dynamic_wallpaper")
        val THEME_MODE_OVERRIDE = intPreferencesKey("appearance_theme_mode")
    }

    private fun glassOf(raw: String?): Boolean? = when (raw) {
        "on" -> true
        "off" -> false
        else -> null
    }

    private fun appearanceDir(): File = File(context.filesDir, "appearance").apply { mkdirs() }

    /** 用户自定义背景图在私有目录的持久化落盘路径（重启与系统重启后永久可读）。 */
    fun customBackdropFile(): File = File(appearanceDir(), "custom_backdrop.jpg")

    private fun readAppearance(prefs: Preferences): AppearanceConfig {
        val storedVer = prefs[Key.BACKDROP_VERSION] ?: 0L
        val effectiveVer = if (storedVer > 0L && customBackdropFile().isFile) storedVer else 0L
        return AppearanceConfig(
            primaryColor = prefs[Key.PRIMARY_COLOR],
            secondaryColor = prefs[Key.SECONDARY_COLOR],
            tertiaryColor = prefs[Key.TERTIARY_COLOR],
            backgroundColor = prefs[Key.BACKGROUND_COLOR],
            surfaceColor = prefs[Key.SURFACE_COLOR],
            cardAlpha = prefs[Key.CARD_ALPHA]?.coerceIn(CARD_ALPHA_MIN, CARD_ALPHA_MAX),
            customBackdropVersion = effectiveVer,
            backgroundBlurPercent = prefs[Key.BACKGROUND_BLUR]?.coerceIn(0, 100),
            backgroundScrimPercent = prefs[Key.BACKGROUND_SCRIM]?.coerceIn(0, 100),
            dynamicWallpaperEnabled = prefs[Key.DYNAMIC_WALLPAPER] ?: true,
            themeModeOverride = prefs[Key.THEME_MODE_OVERRIDE]?.takeIf { it in 0..2 }
        )
    }

    private fun targetDisplayWidthPx(): Int =
        context.resources.displayMetrics.widthPixels.coerceAtLeast(720)

    private fun loadCustomBackdropIfNeeded(version: Long): Pair<ImageBitmap?, ImageBitmap?> {
        if (version <= 0L) {
            cachedBackdropVersion = 0L
            cachedBackdrop = null
            cachedBlurredBackdrop = null
            return null to null
        }
        if (cachedBackdropVersion == version && cachedBackdrop != null) {
            return cachedBackdrop to cachedBlurredBackdrop
        }
        val file = customBackdropFile()
        if (!file.isFile) {
            cachedBackdropVersion = 0L
            cachedBackdrop = null
            cachedBlurredBackdrop = null
            return null to null
        }
        val bmp = SkinRuntime.decodeBitmap(file, targetDisplayWidthPx())
        val blur = bmp?.let { SkinRuntime.blurDownscale(it) }
        cachedBackdropVersion = if (bmp != null) version else 0L
        cachedBackdrop = bmp
        cachedBlurredBackdrop = blur
        return bmp to blur
    }

    /**
     * 异步轻量预解析（运行在调用方的 IO 协程上，不阻塞主线程）。
     * 先把色彩令牌、自定义颜色与毛玻璃状态发给 UI，再继续扫描目录和解码位图。
     */
    private suspend fun primeTokensAsync() {
        runCatching {
            val dir = installer.themesDir()
            val prefs = dataStore.data.first()
            val stored = prefs[Key.ACTIVE]
            val id = stored?.takeIf { SkinPack.validId(it) && File(dir, it).isDirectory } ?: ""
            val runtime = id.takeIf { it.isNotEmpty() }
                ?.let { SkinRuntime.load(File(dir, it), it in SkinRuntime.BUILTIN_IDS) }
                ?: SkinRuntime.builtin()
            _state.value = _state.value.copy(
                activeId = id,
                active = runtime,
                activeAssetsReady = runtime.isPrewarmed(targetDisplayWidthPx()),
                glassOverride = glassOf(prefs[Key.GLASS]),
                appearance = readAppearance(prefs),
                loading = false
            )
        }
    }

    /** 初始化主题目录：先快速发色彩令牌，再清残留、按需清理历史内置包、预热位图并组装完整状态。 */
    suspend fun bootstrap() = withContext(Dispatchers.IO) {
        if (_state.value.loading) {
            primeTokensAsync()
        }
        val dir = installer.themesDir()
        dir.listFiles { f ->
            (f.name.startsWith(".staging-") || f.name.startsWith(".trash-")) &&
                !SkinInstaller.isTempDirActive(f.name)
        }?.forEach { runCatching { it.deleteRecursively() } }

        val marker = File(dir, ".bootstrapped")
        val packNames = runCatching {
            context.assets.list("themes")?.filter { it.endsWith(".mctheme") }?.sorted().orEmpty()
        }.getOrDefault(emptyList())

        if (packNames.isEmpty()) {
            // 当前版本不内置任何主题包：若旧版本曾自动解压过内置包，清理掉旧版自动解压的残留，
            // 保留用户自行导入的任何第三方主题包。
            if (marker.isFile) {
                val oldSig = runCatching { marker.readText() }.getOrDefault("")
                var removedActive = false
                val currentActive = runCatching { dataStore.data.first()[Key.ACTIVE] }.getOrNull()
                SkinRuntime.LEGACY_BUILTIN_IDS.forEach { legacyId ->
                    if (oldSig.contains("$legacyId.mctheme")) {
                        runCatching { installer.delete(legacyId) }
                        if (currentActive == legacyId) removedActive = true
                    }
                }
                if (removedActive) {
                    runCatching { dataStore.edit { it.remove(Key.ACTIVE) } }
                }
                runCatching { marker.delete() }
            }
        } else {
            val signature = packNames.joinToString("|") { name ->
                val size = runCatching {
                    context.assets.openFd("themes/$name").use { it.length }
                }.getOrElse {
                    runCatching {
                        context.assets.open("themes/$name").use { stream ->
                            val buf = ByteArray(8192)
                            var total = 0L
                            while (true) {
                                val n = stream.read(buf)
                                if (n <= 0) break
                                total += n
                            }
                            total
                        }
                    }.getOrDefault(0L)
                }
                "$name:$size"
            }
            if (marker.takeIf { it.isFile }?.readText() != signature) {
                runCatching {
                    packNames.forEach { name ->
                        context.assets.open("themes/$name").use { installer.installStream(it, allowBuiltin = true) }
                    }
                    marker.writeText(signature)
                }
            }
        }
        refresh(reuseActiveRuntime = true)
    }

    /** 扫目录 + 读 DataStore + 预热位图 → 组装 state。 */
    suspend fun refresh() = refresh(reuseActiveRuntime = false)

    private suspend fun refresh(reuseActiveRuntime: Boolean) = withContext(Dispatchers.IO) {
        val dir = installer.themesDir()
        val entries = dir.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }
            ?.map { entry ->
                val manifest = runCatching {
                    SkinPack.parseManifest(File(entry, "manifest.json").readText())
                }.getOrNull()?.takeIf { it.schemaVersion == SkinPack.SCHEMA_VERSION }
                if (manifest == null) {
                    SkinEntry(
                        id = entry.name, name = entry.name, version = "", author = "",
                        description = "", previewFile = null,
                        isBuiltin = entry.name in SkinRuntime.BUILTIN_IDS, broken = true
                    )
                } else {
                    SkinEntry(
                        id = manifest.id.ifBlank { entry.name },
                        name = manifest.name.ifBlank { manifest.id.ifBlank { entry.name } },
                        version = manifest.version,
                        author = manifest.author,
                        description = manifest.description,
                        previewFile = manifest.preview?.let { File(entry, it) }?.takeIf { it.isFile },
                        isBuiltin = manifest.id in SkinRuntime.BUILTIN_IDS
                    )
                }
            }
            ?.sortedWith(compareBy({ !it.isBuiltin }, { it.name }))
            ?: emptyList()

        val prefs = dataStore.data.first()
        val stored = prefs[Key.ACTIVE]
        val glassStored = prefs[Key.GLASS]
        val activeId = stored?.takeIf { id -> entries.any { it.id == id && !it.broken } } ?: ""

        val currentActive = _state.value.active
        val runtime = activeId.takeIf { it.isNotEmpty() }
            ?.let { id ->
                val targetDir = File(dir, id)
                if (reuseActiveRuntime &&
                    currentActive != null &&
                    !currentActive.isFallback &&
                    currentActive.manifest.id == id &&
                    currentActive.dir == targetDir
                ) {
                    currentActive
                } else {
                    SkinRuntime.load(targetDir, id in SkinRuntime.BUILTIN_IDS)
                }
            }
            ?: if (currentActive != null && currentActive.isFallback) currentActive else SkinRuntime.builtin()

        val targetWidth = targetDisplayWidthPx()
        runCatching { runtime.prewarm(targetWidth) }

        val storedBackdropVer = prefs[Key.BACKDROP_VERSION] ?: 0L
        val appearance = readAppearance(prefs)
        if (storedBackdropVer > 0L && !appearance.hasCustomBackdrop) {
            runCatching { dataStore.edit { it.remove(Key.BACKDROP_VERSION) } }
        }
        val (backdropBmp, blurredBmp) = loadCustomBackdropIfNeeded(appearance.customBackdropVersion)

        if (stored != null && stored != activeId) {
            runCatching { dataStore.edit { it.remove(Key.ACTIVE) } }
        }

        _state.value = SkinState(
            loading = false,
            installed = entries,
            activeId = activeId,
            active = runtime,
            activeAssetsReady = !runtime.isFallback && runtime.isPrewarmed(targetWidth),
            glassOverride = glassOf(glassStored),
            appearance = appearance,
            customBackdrop = backdropBmp,
            customBlurredBackdrop = blurredBmp,
            extractedPalette = _state.value.extractedPalette
        )
    }

    /** 设置卡片毛玻璃效果开关（持久化，重启后保留）。 */
    suspend fun setGlass(enabled: Boolean?) = withContext(Dispatchers.IO) {
        dataStore.edit { prefs ->
            when (enabled) {
                null -> prefs.remove(Key.GLASS)
                true -> prefs[Key.GLASS] = "on"
                false -> prefs[Key.GLASS] = "off"
            }
        }
        _state.value = _state.value.copy(glassOverride = enabled)
    }

    /** 更新单个颜色角色（传 `null` 恢复该角色默认值）。 */
    suspend fun setColor(role: AppearanceColorRole, argb: Int?) = withContext(Dispatchers.IO) {
        val opaque = argb?.let { it or 0xFF000000.toInt() }
        dataStore.edit { prefs ->
            val key = keyFor(role)
            if (opaque == null) prefs.remove(key) else prefs[key] = opaque
        }
        val next = _state.value.appearance.withRole(role, opaque)
        _state.value = _state.value.copy(appearance = next)
    }

    /** 更新卡片不透明度（传 `null` 恢复默认）。 */
    suspend fun setCardAlpha(alpha: Float?) = withContext(Dispatchers.IO) {
        val clamped = alpha?.coerceIn(CARD_ALPHA_MIN, CARD_ALPHA_MAX)
        dataStore.edit { prefs ->
            if (clamped == null) prefs.remove(Key.CARD_ALPHA) else prefs[Key.CARD_ALPHA] = clamped
        }
        _state.value = _state.value.copy(
            appearance = _state.value.appearance.copy(cardAlpha = clamped)
        )
    }

    /** 更新背景模糊度覆盖（0..100，传 `null` 恢复主题默认）。 */
    suspend fun setBackgroundBlurPercent(percent: Int?) = withContext(Dispatchers.IO) {
        val clamped = percent?.coerceIn(0, 100)
        dataStore.edit { prefs ->
            if (clamped == null) prefs.remove(Key.BACKGROUND_BLUR) else prefs[Key.BACKGROUND_BLUR] = clamped
        }
        _state.value = _state.value.copy(
            appearance = _state.value.appearance.copy(backgroundBlurPercent = clamped)
        )
    }

    /** 更新背景暗色压罩覆盖（0..100，传 `null` 恢复主题默认）。 */
    suspend fun setBackgroundScrimPercent(percent: Int?) = withContext(Dispatchers.IO) {
        val clamped = percent?.coerceIn(0, 100)
        dataStore.edit { prefs ->
            if (clamped == null) prefs.remove(Key.BACKGROUND_SCRIM) else prefs[Key.BACKGROUND_SCRIM] = clamped
        }
        _state.value = _state.value.copy(
            appearance = _state.value.appearance.copy(backgroundScrimPercent = clamped)
        )
    }

    /** 设置动态壁纸与动态 Hero 卡片开关（持久化，关闭后自动降级为静态图省电）。 */
    suspend fun setDynamicWallpaperEnabled(enabled: Boolean) = withContext(Dispatchers.IO) {
        dataStore.edit { prefs -> prefs[Key.DYNAMIC_WALLPAPER] = enabled }
        _state.value = _state.value.copy(
            appearance = _state.value.appearance.copy(dynamicWallpaperEnabled = enabled)
        )
    }

    /** 设置深浅模式覆盖（null = 跟随主题默认，0 = 跟随系统，1 = 浅色，2 = 深色）。 */
    suspend fun setThemeModeOverride(mode: Int?) = withContext(Dispatchers.IO) {
        val valid = mode?.takeIf { it in 0..2 }
        dataStore.edit { prefs ->
            if (valid == null) prefs.remove(Key.THEME_MODE_OVERRIDE) else prefs[Key.THEME_MODE_OVERRIDE] = valid
        }
        _state.value = _state.value.copy(
            appearance = _state.value.appearance.copy(themeModeOverride = valid)
        )
    }

    /** 一键还原背景模糊、暗色压罩、动态开关与深浅模式到主题包默认。 */
    suspend fun resetAdvancedEffects() = withContext(Dispatchers.IO) {
        dataStore.edit { prefs ->
            prefs.remove(Key.BACKGROUND_BLUR)
            prefs.remove(Key.BACKGROUND_SCRIM)
            prefs.remove(Key.DYNAMIC_WALLPAPER)
            prefs.remove(Key.THEME_MODE_OVERRIDE)
        }
        _state.value = _state.value.copy(
            appearance = _state.value.appearance.copy(
                backgroundBlurPercent = null,
                backgroundScrimPercent = null,
                dynamicWallpaperEnabled = true,
                themeModeOverride = null
            )
        )
    }

    /** 恢复全部自定义主题颜色与卡片透明度为默认。 */
    suspend fun resetColors() = withContext(Dispatchers.IO) {
        dataStore.edit { prefs ->
            clearColorKeys(prefs)
            prefs.remove(Key.CARD_ALPHA)
        }
        _state.value = _state.value.copy(
            appearance = _state.value.appearance.clearColors().copy(cardAlpha = null),
            extractedPalette = null
        )
    }

    /** 将当前外观配置（含颜色、透明度、模糊/压罩、深浅偏好、背景图及当前主题的扩展资产）打包导出为标准 v2 `.mctheme`。 */
    suspend fun exportCurrentAppearance(
        name: String,
        author: String = "Mineoxa User",
        description: String = "从当前外观导出的轻量主题",
        out: OutputStream
    ) = withContext(Dispatchers.IO) {
        val current = _state.value
        val app = current.appearance
        val activeRuntime = current.active?.takeIf { !it.isFallback }
        val activeManifest = activeRuntime?.manifest
        val activeTheme = activeRuntime?.themeConfig
        val safeName = name.trim().ifBlank { "My Theme" }.take(32)
        val slug = safeName.lowercase()
            .replace(Regex("[^a-z0-9._-]+"), "-")
            .trim('-')
            .ifBlank { "custom-theme" }
        val id = ("custom-" + slug).take(SkinPack.MAX_ID_LEN)

        val baseVariant = activeTheme?.default ?: ThemeVariantConfig()
        val variant = baseVariant.copy(
            primaryColor = app.primaryColor?.let(::formatRgbHex) ?: baseVariant.primaryColor,
            secondaryColor = app.secondaryColor?.let(::formatRgbHex) ?: baseVariant.secondaryColor,
            tertiaryColor = app.tertiaryColor?.let(::formatRgbHex) ?: baseVariant.tertiaryColor,
            backgroundColor = app.backgroundColor?.let(::formatRgbHex) ?: baseVariant.backgroundColor,
            surfaceColor = app.surfaceColor?.let(::formatRgbHex) ?: baseVariant.surfaceColor,
            cardAlpha = app.cardAlpha ?: baseVariant.cardAlpha,
            glassEnabled = current.glassEnabled,
            themeMode = app.themeModeOverride ?: baseVariant.themeMode,
            backgroundBlurPercent = app.backgroundBlurPercent ?: baseVariant.backgroundBlurPercent,
            backgroundScrimPercent = app.backgroundScrimPercent ?: baseVariant.backgroundScrimPercent
        )
        val bgFile = when {
            app.hasCustomBackdrop && customBackdropFile().isFile -> customBackdropFile()
            else -> activeRuntime?.backgroundFile()
        }
        val extraFiles = activeRuntime?.exportableExtraFiles().orEmpty()
        val manifest = SkinManifest(
            schemaVersion = SkinPack.SCHEMA_VERSION,
            id = id,
            name = safeName,
            version = "1.0",
            author = author.trim().ifBlank { "Mineoxa User" }.take(64),
            description = description.trim().ifBlank { safeName }.take(200),
            supportsDark = true,
            backgroundLight = if (app.hasCustomBackdrop) null else activeManifest?.backgroundLight,
            backgroundDark = if (app.hasCustomBackdrop) null else activeManifest?.backgroundDark,
            cardBackground = activeManifest?.cardBackground,
            cardBackgroundLight = activeManifest?.cardBackgroundLight,
            cardBackgroundDark = activeManifest?.cardBackgroundDark,
            cardStickers = activeManifest?.cardStickers.orEmpty(),
            cardStickersLight = activeManifest?.cardStickersLight.orEmpty(),
            cardStickersDark = activeManifest?.cardStickersDark.orEmpty(),
            bottomBarIcons = activeManifest?.bottomBarIcons.orEmpty(),
            dynamicWallpaper = activeManifest?.dynamicWallpaper,
            dynamicHeroCard = activeManifest?.dynamicHeroCard
        )
        val config = SkinThemeConfig(
            schemaVersion = SkinPack.SCHEMA_VERSION,
            default = variant,
            light = activeTheme?.light,
            dark = activeTheme?.dark,
            shape = activeTheme?.shape ?: ShapeTokens(),
            metrics = activeTheme?.metrics ?: MetricTokens(),
            typography = activeTheme?.typography ?: TypographyTokens(),
            appearanceOverlay = activeTheme?.appearanceOverlay,
            dynamicWallpaperGeometry = activeTheme?.dynamicWallpaperGeometry,
            dynamicHeroCardGeometry = activeTheme?.dynamicHeroCardGeometry
        )
        installer.exportPack(
            manifest = manifest,
            config = config,
            backgroundFile = bgFile,
            out = out,
            extraFiles = extraFiles
        )
    }

    /**
     * 更换应用背景图片：从 SAF Uri 复制、按 EXIF 校正方向并适度缩放后落盘至私有目录，
     * 同步生成毛玻璃预模糊底图并持久化版本号。
     */
    suspend fun setCustomBackdrop(uri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        val tmp = File(context.cacheDir, "backdrop-import-${System.nanoTime()}.img")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_BACKDROP_IMPORT_BYTES) {
                            return@withContext Result.failure(IllegalStateException("图片体积超过 24MB"))
                        }
                        out.write(buf, 0, n)
                    }
                    out.flush()
                }
            } ?: return@withContext Result.failure(IllegalStateException("无法读取所选图片"))
            saveNormalizedBackdrop(tmp)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            tmp.delete()
        }
    }

    /** 供内部与单测复用的文件落盘路径。 */
    internal suspend fun saveNormalizedBackdrop(sourceFile: File): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(sourceFile.path, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "不是有效的图片文件" }

            val longest = max(bounds.outWidth, bounds.outHeight)
            var sample = 1
            while (longest / (sample * 2) >= MAX_BACKDROP_EDGE) sample *= 2

            val decoded = BitmapFactory.decodeFile(
                sourceFile.path,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
            ) ?: error("图片解码失败")

            val oriented = applyExifOrientation(decoded, sourceFile)
            val normalized = downscaleIfNeeded(oriented, MAX_BACKDROP_EDGE)
            if (oriented !== decoded) decoded.recycle()
            if (normalized !== oriented) oriented.recycle()

            val target = customBackdropFile()
            val staging = File(target.parentFile, "${target.name}.tmp-${System.nanoTime()}")
            try {
                staging.outputStream().use { out ->
                    check(normalized.compress(Bitmap.CompressFormat.JPEG, 92, out)) { "保存背景图片失败" }
                }
                if (target.exists() && !target.delete()) {
                    staging.copyTo(target, overwrite = true)
                    staging.delete()
                } else if (!staging.renameTo(target)) {
                    staging.copyTo(target, overwrite = true)
                    staging.delete()
                }
            } finally {
                normalized.recycle()
                if (staging.exists()) staging.delete()
            }

            val version = System.currentTimeMillis().coerceAtLeast(cachedBackdropVersion + 1L)
            dataStore.edit { it[Key.BACKDROP_VERSION] = version }
            val (bmp, blur) = loadCustomBackdropIfNeeded(version)
            check(bmp != null) { "背景图片加载失败" }

            _state.value = _state.value.copy(
                appearance = _state.value.appearance.copy(customBackdropVersion = version),
                customBackdrop = bmp,
                customBlurredBackdrop = blur,
                extractedPalette = null
            )
        }
    }

    /** 清除自定义背景图，恢复纯色（或当前主题包自带背景）。 */
    suspend fun clearCustomBackdrop() = withContext(Dispatchers.IO) {
        runCatching { customBackdropFile().delete() }
        dataStore.edit { it.remove(Key.BACKDROP_VERSION) }
        cachedBackdropVersion = 0L
        cachedBackdrop = null
        cachedBlurredBackdrop = null
        _state.value = _state.value.copy(
            appearance = _state.value.appearance.copy(customBackdropVersion = 0L),
            customBackdrop = null,
            customBlurredBackdrop = null,
            extractedPalette = null
        )
    }

    /**
     * 提取当前生效背景图片的主要色调（优先自定义背景图，其次当前主题包背景图），
     * 自动写入主色 / 辅助色 / 点缀色并持久化生效。
     */
    suspend fun extractAndApplyBackdropColors(): Result<ExtractedPalette> = withContext(Dispatchers.IO) {
        runCatching {
            val current = _state.value
            val backdropFile = when {
                current.appearance.hasCustomBackdrop && customBackdropFile().isFile -> customBackdropFile()
                else -> current.active?.takeIf { !it.isFallback }?.backgroundFile()
            } ?: error("当前未设置背景图片")

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(backdropFile.path, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "无法读取当前背景图片" }

            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 256) sample *= 2
            val bmp = BitmapFactory.decodeFile(
                backdropFile.path,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
            ) ?: error("背景图片解码失败")

            val palette = try {
                WallpaperColorExtractor.extract(bmp) ?: error("未能从背景图片提取到有效色调")
            } finally {
                bmp.recycle()
            }

            dataStore.edit { prefs ->
                prefs[Key.PRIMARY_COLOR] = palette.primary
                prefs[Key.SECONDARY_COLOR] = palette.secondary
                prefs[Key.TERTIARY_COLOR] = palette.tertiary
            }
            val nextAppearance = _state.value.appearance.copy(
                primaryColor = palette.primary,
                secondaryColor = palette.secondary,
                tertiaryColor = palette.tertiary
            )
            _state.value = _state.value.copy(
                appearance = nextAppearance,
                extractedPalette = palette
            )
            palette
        }
    }

    /** 从主题商店已下载文件安装并立即切换生效。 */
    suspend fun installDownloaded(
        file: File,
        sukiMeta: SukiThemeImportMeta? = null
    ): Result<SkinManifest> = withContext(Dispatchers.IO) {
        when (val result = installer.installFile(file, sukiMeta = sukiMeta)) {
            is SkinInstaller.Result.Failed -> Result.failure(SkinInstallException(result.reason))
            is SkinInstaller.Result.Ok -> {
                clearCustomOverridesOnPackSwitch()
                runCatching { dataStore.edit { it[Key.ACTIVE] = result.manifest.id } }
                refresh()
                Result.success(result.manifest)
            }
        }
    }

    /** 导入用户包。成功后自动切换到新主题，并清除旧的自定义色彩/背景覆盖，确保主题包完整展现。 */
    suspend fun install(uri: Uri): Result<SkinManifest> = withContext(Dispatchers.IO) {
        when (val result = installer.install(uri)) {
            is SkinInstaller.Result.Failed -> Result.failure(SkinInstallException(result.reason))
            is SkinInstaller.Result.Ok -> {
                clearCustomOverridesOnPackSwitch()
                runCatching { dataStore.edit { it[Key.ACTIVE] = result.manifest.id } }
                refresh()
                val warn = result.warnings.size
                _state.value = _state.value.copy(
                    message = if (warn == 0) null else "该主题可读性偏低（$warn 项对比度不足）"
                )
                Result.success(result.manifest)
            }
        }
    }

    /** 切换主题。传空串表示「不使用主题包」，回到默认/自定义外观。 */
    suspend fun select(id: String) = withContext(Dispatchers.IO) {
        if (id.isEmpty()) {
            dataStore.edit { it.remove(Key.ACTIVE) }
        } else {
            clearCustomOverridesOnPackSwitch()
            dataStore.edit { it[Key.ACTIVE] = id }
        }
        refresh()
    }

    /** 删除。当前生效主题不允许删 —— UI 先切走再删，避免「主题变空白」。 */
    suspend fun delete(id: String): Result<Unit> = withContext(Dispatchers.IO) {
        val current = _state.value
        if (id == current.activeId) {
            return@withContext Result.failure(SkinInstallException("正在使用该主题，请先切换到其它主题"))
        }
        if (id in SkinRuntime.BUILTIN_IDS) {
            return@withContext Result.failure(SkinInstallException("内置主题不能删除"))
        }
        runCatching { installer.delete(id) }
            .onFailure { return@withContext Result.failure(it) }
        refresh()
        Result.success(Unit)
    }

    suspend fun export(id: String, out: OutputStream) = withContext(Dispatchers.IO) {
        installer.export(id, out)
    }

    fun consumeMessage() {
        if (_state.value.message != null) _state.value = _state.value.copy(message = null)
    }

    /** Release cached backdrop/theme bitmaps when UI is backgrounded to lower idle PSS. */
    fun trimImageCaches() {
        val current = _state.value
        current.active?.clearAssetCache()
        cachedBackdropVersion = 0L
        cachedBackdrop = null
        cachedBlurredBackdrop = null
        if (current.activeAssetsReady || current.customBackdrop != null ||
            current.customBlurredBackdrop != null || current.extractedPalette != null
        ) {
            _state.value = current.copy(
                activeAssetsReady = false,
                customBackdrop = null,
                customBlurredBackdrop = null,
                extractedPalette = null
            )
        }
    }

    /** Asynchronously restore trimmed theme/backdrop bitmaps when UI returns to foreground. */
    suspend fun restoreTrimmedAssetsIfNeeded() = withContext(Dispatchers.IO) {
        val current = _state.value
        val active = current.active
        val needsPackAssets = active != null && !active.isFallback && !active.isPrewarmed(targetDisplayWidthPx())
        val needsBackdrop = current.appearance.hasCustomBackdrop && current.customBackdrop == null
        if (!needsPackAssets && !needsBackdrop) return@withContext

        if (needsPackAssets) {
            runCatching { active.prewarm(targetDisplayWidthPx()) }
        }
        val (bmp, blur) = if (needsBackdrop) {
            loadCustomBackdropIfNeeded(current.appearance.customBackdropVersion)
        } else {
            current.customBackdrop to current.customBlurredBackdrop
        }
        _state.value = _state.value.copy(
            activeAssetsReady = active == null || active.isFallback || active.isPrewarmed(targetDisplayWidthPx()),
            customBackdrop = bmp,
            customBlurredBackdrop = blur
        )
    }

    private suspend fun clearCustomOverridesOnPackSwitch() {
        runCatching { customBackdropFile().delete() }
        cachedBackdropVersion = 0L
        cachedBackdrop = null
        cachedBlurredBackdrop = null
        dataStore.edit { prefs ->
            clearColorKeys(prefs)
            prefs.remove(Key.CARD_ALPHA)
            prefs.remove(Key.BACKDROP_VERSION)
            prefs.remove(Key.BACKGROUND_BLUR)
            prefs.remove(Key.BACKGROUND_SCRIM)
            prefs.remove(Key.THEME_MODE_OVERRIDE)
        }
        _state.value = _state.value.copy(extractedPalette = null)
    }

    private fun clearColorKeys(prefs: MutablePreferences) {
        prefs.remove(Key.PRIMARY_COLOR)
        prefs.remove(Key.SECONDARY_COLOR)
        prefs.remove(Key.TERTIARY_COLOR)
        prefs.remove(Key.BACKGROUND_COLOR)
        prefs.remove(Key.SURFACE_COLOR)
    }

    private fun keyFor(role: AppearanceColorRole): Preferences.Key<Int> = when (role) {
        AppearanceColorRole.Primary -> Key.PRIMARY_COLOR
        AppearanceColorRole.Secondary -> Key.SECONDARY_COLOR
        AppearanceColorRole.Tertiary -> Key.TERTIARY_COLOR
        AppearanceColorRole.Background -> Key.BACKGROUND_COLOR
        AppearanceColorRole.Surface -> Key.SURFACE_COLOR
    }

    private fun applyExifOrientation(bitmap: Bitmap, file: File): Bitmap {
        val orientation = runCatching {
            ExifInterface(file.path).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        return runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrDefault(bitmap)
    }

    private fun downscaleIfNeeded(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= maxEdge) return bitmap
        val ratio = maxEdge.toFloat() / longest.toFloat()
        val w = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val h = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
    }

    private companion object {
        const val MAX_BACKDROP_IMPORT_BYTES = 24L * 1024 * 1024
        const val MAX_BACKDROP_EDGE = 2160
    }
}

class SkinInstallException(override val message: String) : Exception(message)
