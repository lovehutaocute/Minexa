package com.mineserve.mobile.ui.theme

import android.app.Activity
import android.content.ContextWrapper
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.mineserve.mobile.data.skin.AppearanceConfig
import com.mineserve.mobile.data.skin.SkinRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 全局主题入口：把「当前主题包 + 自定义外观覆盖」解析成 Material3 配色 + 形状，并下发给整棵树。
 *
 * 三件事必须按顺序发生：
 * 1. [SkinRuntime.resolve] + [AppearanceColorEngine.applyOverrides] 合成最终令牌与背景；
 * 2. [SkinPalette.install] 把结果装进全局桥，供 `Color.kt` 里 700+ 处旧常量读取；
 * 3. `LocalSkin` + `MaterialTheme` 下发，子内容才开始组合。
 */
@Composable
fun MineServeMobileTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    skin: SkinRuntime? = null,
    /**
     * 仓库层预热完成标志：用于避免复用同一 [SkinRuntime] 实例时 Compose 跳过重组，
     * 导致重启应用后始终停留在无位图的首帧令牌快照。
     */
    assetsPrewarmed: Boolean = false,
    /**
     * 毛玻璃总开关（由 `SkinState.glassEnabled` 算出：手动设置优先，否则跟随主题包）。
     */
    glassEnabled: Boolean = false,
    /** 用户在「外观」页配置的个性化颜色与自定义背景图元数据。 */
    appearance: AppearanceConfig = AppearanceConfig(),
    /** 已解码的自定义背景图（优先于主题包背景）。 */
    customBackdrop: ImageBitmap? = null,
    /** 自定义背景图的预模糊底图（供毛玻璃面板采样）。 */
    customBlurredBackdrop: ImageBitmap? = null,
    content: @Composable () -> Unit
) {
    val runtime = skin ?: remember { SkinRuntime.builtin() }
    // 读取 LocalConfiguration 确保横竖屏、折叠屏展开、分屏缩放（configChanges 不重建 Activity）
    // 以及 Android 16/17 自适应大屏缩放时正确触发重组并重算位图目标宽度。
    val configuration = LocalConfiguration.current
    val context = LocalContext.current
    val widthPx = remember(configuration.screenWidthDp, configuration.densityDpi) {
        context.resources.displayMetrics.widthPixels
    }
    // 位图解码绝不放在主线程组合阶段：未预热时先用纯色彩/形状令牌完成首帧绘制，
    // 由 IO 协程异步 prewarm 后递增版本号无感补齐背景与贴图。
    val lifecycleOwner = LocalLifecycleOwner.current
    var assetPrewarmTick by remember(runtime, widthPx) { mutableIntStateOf(0) }
    val assetsReady = runtime.isPrewarmed(widthPx)
    LaunchedEffect(lifecycleOwner, runtime, widthPx, assetsPrewarmed) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (!runtime.isPrewarmed(widthPx)) {
                withContext(Dispatchers.IO) {
                    runCatching { runtime.prewarm(widthPx) }
                }
                assetPrewarmTick++
            }
        }
    }
    // 解析最终生效的深浅模式：外观页手动覆盖 > 主题包显式偏好 > 系统深浅色
    val effectiveDarkTheme = when (appearance.themeModeOverride) {
        1 -> false
        2 -> true
        0 -> darkTheme
        else -> when (runtime.preferredThemeMode()) {
            1 -> false
            2 -> true
            else -> darkTheme
        }
    }

    val resolved = remember(
        runtime,
        effectiveDarkTheme,
        widthPx,
        assetsReady,
        assetPrewarmTick,
        appearance,
        customBackdrop,
        customBlurredBackdrop
    ) {
        // 兜底实例（首启 bootstrap 未完成 / 未启用主题包）用工程默认配色，冷启动不闪烁。
        val base = if (runtime.isFallback) SkinDefaults.baseline(effectiveDarkTheme)
        else runtime.resolve(effectiveDarkTheme, widthPx, allowSyncAssetDecode = false)
        AppearanceColorEngine.applyOverrides(
            base = base,
            config = appearance,
            dark = effectiveDarkTheme,
            customBackdrop = customBackdrop,
            customBlurredBackdrop = customBlurredBackdrop
        )
    }

    // MainActivity 声明了 configChanges="...|uiMode"：系统深浅色或自定义暗色背景切换时实时同步
    // 状态栏/导航栏图标亮暗色，防止出现白底白字或黑底黑字。
    val lightSystemBars = !resolved.isDark && resolved.scheme.background.luminance() >= 0.42f
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = lightSystemBars
            controller.isAppearanceLightNavigationBars = lightSystemBars
        }
    }

    // 在子内容组合之前安装：同一帧内所有 getter 读到的都是新配色。
    SkinPalette.install(resolved)

    val shapes = remember(resolved.shape) {
        Shapes(
            extraSmall = RoundedCornerShape(resolved.shape.controlRadius.dp),
            small = RoundedCornerShape(resolved.shape.controlRadius.dp),
            medium = RoundedCornerShape(resolved.shape.cardRadius.dp),
            large = RoundedCornerShape(resolved.shape.dialogRadius.dp),
            extraLarge = RoundedCornerShape(resolved.shape.dialogRadius.dp)
        )
    }

    CompositionLocalProvider(LocalSkin provides resolved) {
        MaterialTheme(
            colorScheme = resolved.scheme,
            typography = McTypography,
            shapes = shapes
        ) {
            // 终端调色板不在这里下发：终端的深浅色是终端页自己的开关（默认深色），
            // 与 App 主题无关，由 TerminalScreen 在页面内 provide。
            CompositionLocalProvider(
                LocalGlassEnabled provides glassEnabled
            ) {
                content()
            }
        }
    }
}

private tailrec fun android.content.Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
