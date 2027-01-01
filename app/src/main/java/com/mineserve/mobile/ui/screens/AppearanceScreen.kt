package com.mineserve.mobile.ui.screens

import com.mineserve.mobile.ui.components.rememberSafeLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Colorize
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.R
import com.mineserve.mobile.data.skin.AppearanceColorRole
import com.mineserve.mobile.data.skin.AppearancePresets
import com.mineserve.mobile.data.skin.CARD_ALPHA_MAX
import com.mineserve.mobile.data.skin.CARD_ALPHA_MIN
import com.mineserve.mobile.data.skin.formatRgbHex
import com.mineserve.mobile.data.skin.parseHexColor
import com.mineserve.mobile.ui.CardHeaderRow
import com.mineserve.mobile.ui.IconBadge
import com.mineserve.mobile.ui.McSurfaceCard
import com.mineserve.mobile.ui.McSwitch
import com.mineserve.mobile.ui.SubPageTopHeader
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.pageSurface
import com.mineserve.mobile.ui.theme.FieldBg
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.LocalSkin
import com.mineserve.mobile.ui.theme.McIcon
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.MintSoft
import com.mineserve.mobile.ui.theme.Muted
import com.mineserve.mobile.ui.theme.pressScale
import com.mineserve.mobile.ui.theme.rememberTickHaptic
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/**
 * 「外观」设置页：
 * ① 主题颜色（主颜色预设 + 各语义角色自由调色器）；
 * ② 背景设置（更换应用背景 + 提取背景色调并一键应用）；
 * ③ 卡片毛玻璃开关（开启磨砂质感 / 关闭恢复普通实色卡片）；
 * ④ 页面底部「主题包」入口（直连已有 `.mctheme` 主题包管理页）。
 */
@Suppress("UNUSED_PARAMETER")
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppearanceScreen(
    onBack: () -> Unit,
    onOpenThemePacks: () -> Unit
) {
    val context = LocalContext.current
    val repo = remember { McApplication.get(context).skinRepository }
    val state by repo.state.collectAsState()
    val skin = LocalSkin.current
    val scope = rememberCoroutineScope()
    val haptic = rememberTickHaptic()
    val snackbarHostState = remember { SnackbarHostState() }

    var editingRole by remember { mutableStateOf<AppearanceColorRole?>(null) }
    var busyBackdrop by remember { mutableStateOf(false) }
    var busyExtract by remember { mutableStateOf(false) }

    val imagePicker = rememberSafeLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberSafeLauncherForActivityResult
        scope.launch {
            busyBackdrop = true
            repo.setCustomBackdrop(uri)
                .onSuccess {
                    snackbarHostState.showSnackbar(context.getString(R.string.appearance_bg_updated))
                }
                .onFailure { err ->
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.appearance_bg_failed, err.message ?: "")
                    )
                }
            busyBackdrop = false
        }
    }

    val appearance = state.appearance
    val activePackName = remember(state.activeId, state.installed) {
        if (state.activeId.isEmpty()) null
        else state.installed.firstOrNull { it.id == state.activeId }?.name ?: state.activeId
    }

    Scaffold(
        containerColor = pageSurface(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0.dp)
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            SubPageTopHeader(
                title = stringResource(R.string.theme_appearance),
                subtitle = stringResource(R.string.appearance_subtitle)
            )

            // ── ① 主题颜色 ───────────────────────────────────────────────
            TonalSurfaceCard {
                CardHeaderRow(
                    icon = Icons.Outlined.Palette,
                    iconBg = IndigoSoft,
                    iconTint = Indigo,
                    title = stringResource(R.string.appearance_color_title),
                    trailing = if (appearance.hasAnyColorOverride) {
                        {
                            TextButton(
                                onClick = {
                                    haptic()
                                    scope.launch {
                                        repo.resetColors()
                                        snackbarHostState.showSnackbar(
                                            context.getString(R.string.appearance_color_reset_done)
                                        )
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.heightIn(min = 30.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Refresh,
                                    contentDescription = null,
                                    tint = Indigo,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    stringResource(R.string.appearance_reset),
                                    color = Indigo,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    } else {
                        null
                    }
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.appearance_color_desc),
                    color = Muted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
                Spacer(Modifier.height(12.dp))

                // 主色快捷预设
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val isCustomPrimary = appearance.primaryColor != null &&
                        AppearancePresets.PRIMARY.none { it.argb == appearance.primaryColor }

                    AppearancePresets.PRIMARY.forEach { preset ->
                        val selected = preset.argb == appearance.primaryColor
                        val swatchColor = if (preset.argb == null && state.activeId.isNotEmpty()) {
                            skin.scheme.primary
                        } else {
                            Color(preset.previewArgb)
                        }
                        ColorSwatchCircle(
                            color = swatchColor,
                            selected = selected,
                            onClick = {
                                haptic()
                                scope.launch { repo.setColor(AppearanceColorRole.Primary, preset.argb) }
                            }
                        )
                    }

                    // 自由调色入口圆钮
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(
                                if (isCustomPrimary) Color(appearance.primaryColor!!)
                                else FieldBg
                            )
                            .border(
                                width = if (isCustomPrimary) 2.dp else 1.dp,
                                color = if (isCustomPrimary) Indigo else Line,
                                shape = CircleShape
                            )
                            .clickable {
                                haptic()
                                editingRole = AppearanceColorRole.Primary
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Outlined.Colorize,
                            contentDescription = stringResource(R.string.appearance_custom_color),
                            tint = if (isCustomPrimary) {
                                if (Color(appearance.primaryColor!!).luminance() > 0.5f) Color(0xFF1F2430) else Color.White
                            } else {
                                Indigo
                            },
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = Line.copy(alpha = 0.65f))
                Spacer(Modifier.height(12.dp))

                Text(
                    stringResource(R.string.appearance_more_colors),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Muted
                )
                Spacer(Modifier.height(8.dp))

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppearanceColorRole.entries.forEach { role ->
                        val customArgb = appearance.colorFor(role)
                        val displayColor = when (role) {
                            AppearanceColorRole.Primary -> customArgb?.let(::Color) ?: skin.scheme.primary
                            AppearanceColorRole.Secondary -> customArgb?.let(::Color) ?: skin.scheme.secondary
                            AppearanceColorRole.Tertiary -> customArgb?.let(::Color) ?: skin.scheme.tertiary
                            AppearanceColorRole.Background -> customArgb?.let(::Color) ?: skin.scheme.background
                            AppearanceColorRole.Surface -> customArgb?.let(::Color) ?: skin.scheme.surface
                        }
                        ColorRoleChip(
                            label = roleLabel(role),
                            color = displayColor,
                            valueText = customArgb?.let(::formatRgbHex)
                                ?: stringResource(R.string.appearance_role_default),
                            customized = customArgb != null,
                            onClick = {
                                haptic()
                                editingRole = role
                            }
                        )
                    }
                }
            }

            // ── ② 背景设置 ───────────────────────────────────────────────
            TonalSurfaceCard {
                CardHeaderRow(
                    icon = Icons.Outlined.Image,
                    iconBg = MintSoft,
                    iconTint = Mint,
                    title = stringResource(R.string.appearance_bg_title),
                    trailing = if (appearance.hasCustomBackdrop) {
                        {
                            TextButton(
                                onClick = {
                                    haptic()
                                    scope.launch {
                                        repo.clearCustomBackdrop()
                                        snackbarHostState.showSnackbar(
                                            context.getString(R.string.appearance_bg_cleared)
                                        )
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.heightIn(min = 30.dp)
                            ) {
                                Text(
                                    stringResource(R.string.appearance_bg_restore),
                                    color = Indigo,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    } else {
                        null
                    }
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.appearance_bg_desc),
                    color = Muted,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
                Spacer(Modifier.height(12.dp))

                // 当前背景预览框
                val previewBitmap = state.customBackdrop ?: skin.assets.background
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(126.dp)
                        .clip(McShape.Row)
                        .background(skin.scheme.background)
                        .border(1.dp, Line, McShape.Row)
                        .clickable(enabled = !busyBackdrop) {
                            haptic()
                            imagePicker.launch(arrayOf("image/*"))
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (previewBitmap != null) {
                        Image(
                            bitmap = previewBitmap,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        // 左下角轻标签说明背景来源
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(8.dp)
                                .clip(McShape.Small)
                                .background(Color(0x99000000))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = stringResource(
                                    if (appearance.hasCustomBackdrop) R.string.appearance_bg_source_custom
                                    else R.string.appearance_bg_source_pack
                                ),
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Outlined.Image,
                                contentDescription = null,
                                tint = Muted,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                stringResource(R.string.appearance_bg_empty_hint),
                                color = Muted,
                                fontSize = 11.5.sp
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                // 更换背景 + 提取背景色调
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            haptic()
                            imagePicker.launch(arrayOf("image/*"))
                        },
                        enabled = !busyBackdrop && !busyExtract,
                        shape = McShape.Control,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Indigo,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (busyBackdrop) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(
                                Icons.Outlined.Image,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(
                                if (appearance.hasCustomBackdrop) R.string.appearance_bg_change
                                else R.string.appearance_bg_pick
                            ),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    OutlinedButton(
                        onClick = {
                            haptic()
                            scope.launch {
                                busyExtract = true
                                repo.extractAndApplyBackdropColors()
                                    .onSuccess {
                                        snackbarHostState.showSnackbar(
                                            context.getString(R.string.appearance_extract_done)
                                        )
                                    }
                                    .onFailure { err ->
                                        snackbarHostState.showSnackbar(
                                            context.getString(
                                                R.string.appearance_extract_failed,
                                                err.message ?: ""
                                            )
                                        )
                                    }
                                busyExtract = false
                            }
                        },
                        enabled = state.hasBackdropImage && !busyBackdrop && !busyExtract,
                        shape = McShape.Control,
                        border = BorderStroke(
                            1.dp,
                            if (state.hasBackdropImage) Indigo.copy(alpha = 0.5f) else Line
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = Indigo,
                            disabledContentColor = Muted.copy(alpha = 0.55f)
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        if (busyExtract) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp,
                                color = Indigo
                            )
                        } else {
                            Icon(
                                Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(R.string.appearance_extract_button),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // 若刚刚提取过色调，展示候选提取色板，方便一键切换不同主色倾向
                val extracted = state.extractedPalette
                if (extracted != null && extracted.swatches.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            stringResource(R.string.appearance_extracted_swatches),
                            color = Muted,
                            fontSize = 10.5.sp
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            extracted.swatches.forEach { argb ->
                                ColorSwatchCircle(
                                    color = Color(argb),
                                    selected = appearance.primaryColor == argb,
                                    sizeDp = 24,
                                    onClick = {
                                        haptic()
                                        scope.launch {
                                            repo.setColor(AppearanceColorRole.Primary, argb)
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }

            // ── ③ 卡片毛玻璃 ─────────────────────────────────────────────
            TonalSurfaceCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconBadge(
                        icon = Icons.Outlined.BlurOn,
                        containerColor = IndigoSoft,
                        contentColor = Indigo,
                        size = 36.dp,
                        iconSize = 19.dp
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.appearance_glass_title),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            stringResource(R.string.appearance_glass_desc),
                            fontSize = 11.sp,
                            lineHeight = 15.5.sp,
                            color = Muted
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    McSwitch(
                        checked = state.glassEnabled,
                        onCheckedChange = { on ->
                            scope.launch { repo.setGlass(on) }
                        }
                    )
                }

                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 12.dp),
                    color = Line.copy(alpha = 0.65f)
                )

                val currentCardAlpha = (appearance.cardAlpha ?: skin.cardAlpha)
                    .coerceIn(CARD_ALPHA_MIN, CARD_ALPHA_MAX)
                var sliderAlpha by remember(currentCardAlpha) { mutableFloatStateOf(currentCardAlpha) }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "卡片不透明度",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "${(sliderAlpha * 100f).roundToInt()}%",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = Indigo
                    )
                    if (appearance.cardAlpha != null) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "重置",
                            fontSize = 11.sp,
                            color = Muted,
                            modifier = Modifier
                                .clip(McShape.Chip)
                                .clickable {
                                    haptic()
                                    sliderAlpha = CARD_ALPHA_MAX
                                    scope.launch { repo.setCardAlpha(null) }
                                }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Slider(
                    value = sliderAlpha,
                    onValueChange = { sliderAlpha = it },
                    onValueChangeFinished = {
                        val value = if (sliderAlpha >= 0.995f) null else sliderAlpha
                        scope.launch { repo.setCardAlpha(value) }
                    },
                    valueRange = CARD_ALPHA_MIN..CARD_ALPHA_MAX,
                    colors = SliderDefaults.colors(
                        thumbColor = Indigo,
                        activeTrackColor = Indigo,
                        inactiveTrackColor = Line
                    )
                )
            }

            // ── ③b 高级视觉微调（默认折叠，保持页面清爽）──────────────────
            var showAdvancedEffects by remember { mutableStateOf(false) }
            val hasAdvancedOverride = appearance.backgroundBlurPercent != null ||
                appearance.backgroundScrimPercent != null ||
                !appearance.dynamicWallpaperEnabled ||
                appearance.themeModeOverride != null
            val effectiveBlur = (appearance.backgroundBlurPercent ?: skin.backgroundBlurPercent).coerceIn(0, 100)
            val effectiveScrim = appearance.backgroundScrimPercent ?: skin.backgroundScrimPercent
            val modeLabel = when (appearance.themeModeOverride) {
                1 -> "浅色"
                2 -> "深色"
                0 -> "跟随系统"
                else -> "跟随主题"
            }

            TonalSurfaceCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(McShape.Row)
                        .clickable {
                            haptic()
                            showAdvancedEffects = !showAdvancedEffects
                        }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconBadge(
                        icon = Icons.Outlined.Tune,
                        containerColor = IndigoSoft,
                        contentColor = Indigo,
                        size = 36.dp,
                        iconSize = 19.dp
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "背景与动态效果微调",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "模糊 $effectiveBlur% · 压罩 ${effectiveScrim?.let { "$it%" } ?: "默认"} · 动态${if (appearance.dynamicWallpaperEnabled) "开" else "关"} · $modeLabel",
                            fontSize = 11.sp,
                            color = Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = if (showAdvancedEffects) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        contentDescription = null,
                        tint = Muted,
                        modifier = Modifier.size(20.dp)
                    )
                }

                if (showAdvancedEffects) {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 12.dp),
                        color = Line.copy(alpha = 0.65f)
                    )

                    // 背景模糊度
                    var blurSlider by remember(effectiveBlur) { mutableFloatStateOf(effectiveBlur.toFloat()) }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "背景模糊度",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "${blurSlider.roundToInt()}%",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = Indigo
                        )
                    }
                    Slider(
                        value = blurSlider,
                        onValueChange = { blurSlider = it },
                        onValueChangeFinished = {
                            scope.launch { repo.setBackgroundBlurPercent(blurSlider.roundToInt()) }
                        },
                        valueRange = 0f..100f,
                        colors = SliderDefaults.colors(
                            thumbColor = Indigo,
                            activeTrackColor = Indigo,
                            inactiveTrackColor = Line
                        )
                    )

                    // 背景暗色压罩
                    val scrimInit = (effectiveScrim ?: if (skin.isDark) 56 else 0).toFloat()
                    var scrimSlider by remember(effectiveScrim, skin.isDark) { mutableFloatStateOf(scrimInit) }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "背景暗色压罩",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "${scrimSlider.roundToInt()}%",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = Indigo
                        )
                    }
                    Slider(
                        value = scrimSlider,
                        onValueChange = { scrimSlider = it },
                        onValueChangeFinished = {
                            scope.launch { repo.setBackgroundScrimPercent(scrimSlider.roundToInt()) }
                        },
                        valueRange = 0f..90f,
                        colors = SliderDefaults.colors(
                            thumbColor = Indigo,
                            activeTrackColor = Indigo,
                            inactiveTrackColor = Line
                        )
                    )

                    // 动态壁纸与动态 Hero 卡片开关
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "动态壁纸与动态 Hero 卡片",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "关闭后将优先展示静态背景图以节省电量",
                                fontSize = 10.5.sp,
                                color = Muted
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        McSwitch(
                            checked = appearance.dynamicWallpaperEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch { repo.setDynamicWallpaperEnabled(enabled) }
                            }
                        )
                    }

                    Spacer(Modifier.height(8.dp))

                    // 深浅模式覆盖
                    Text(
                        "深浅模式",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            null to "跟随主题",
                            0 to "跟随系统",
                            1 to "浅色",
                            2 to "深色"
                        ).forEach { (modeVal, label) ->
                            val selected = appearance.themeModeOverride == modeVal
                            Box(
                                modifier = Modifier
                                    .clip(McShape.Chip)
                                    .background(if (selected) IndigoSoft else FieldBg)
                                    .border(
                                        1.dp,
                                        if (selected) Indigo else Line,
                                        McShape.Chip
                                    )
                                    .clickable {
                                        haptic()
                                        scope.launch { repo.setThemeModeOverride(modeVal) }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    label,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) Indigo else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    if (hasAdvancedOverride) {
                        Spacer(Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            TextButton(
                                onClick = {
                                    haptic()
                                    scope.launch {
                                        repo.resetAdvancedEffects()
                                        snackbarHostState.showSnackbar("已还原为主题默认效果")
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Refresh,
                                    contentDescription = null,
                                    tint = Indigo,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("还原主题默认", fontSize = 12.sp, color = Indigo)
                            }
                        }
                    }
                }
            }

            // ── ④ 主题包（底部入口，直连已有主题包管理页）──────────────────
            McSurfaceCard(
                onClick = {
                    haptic()
                    onOpenThemePacks()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = McSpacing.Page, vertical = McSpacing.CardGap)
                    .pressScale(pressedScale = 0.985f),
                shape = McShape.Card
            ) {
                Row(
                    modifier = Modifier.padding(McSpacing.CardInner),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(McShape.Row)
                            .background(IndigoSoft),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Outlined.Style,
                            contentDescription = null,
                            tint = Indigo,
                            modifier = Modifier.size(McIcon.Item)
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.appearance_theme_pack_title),
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (activePackName != null) {
                                stringResource(R.string.appearance_theme_pack_active, activePackName)
                            } else {
                                stringResource(R.string.appearance_theme_pack_desc)
                            },
                            color = Muted,
                            fontSize = 11.sp,
                            lineHeight = 15.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        Icons.Outlined.ChevronRight,
                        contentDescription = null,
                        tint = Muted,
                        modifier = Modifier.size(McIcon.Action)
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }

    // ── 自由调色弹窗 ─────────────────────────────────────────────────────
    val activeEditRole = editingRole
    if (activeEditRole != null) {
        val currentCustom = appearance.colorFor(activeEditRole)
        val initialColor = when (activeEditRole) {
            AppearanceColorRole.Primary -> currentCustom?.let(::Color) ?: skin.scheme.primary
            AppearanceColorRole.Secondary -> currentCustom?.let(::Color) ?: skin.scheme.secondary
            AppearanceColorRole.Tertiary -> currentCustom?.let(::Color) ?: skin.scheme.tertiary
            AppearanceColorRole.Background -> currentCustom?.let(::Color) ?: skin.scheme.background
            AppearanceColorRole.Surface -> currentCustom?.let(::Color) ?: skin.scheme.surface
        }
        val quickSwatches = remember(activeEditRole, state.extractedPalette) {
            val base = when (activeEditRole) {
                AppearanceColorRole.Primary -> AppearancePresets.PRIMARY.map { it.previewArgb }
                AppearanceColorRole.Secondary -> AppearancePresets.SECONDARY
                AppearanceColorRole.Tertiary -> AppearancePresets.TERTIARY
                AppearanceColorRole.Background -> AppearancePresets.BACKGROUND
                AppearanceColorRole.Surface -> AppearancePresets.SURFACE
            }
            val extracted = if (activeEditRole == AppearanceColorRole.Primary ||
                activeEditRole == AppearanceColorRole.Secondary ||
                activeEditRole == AppearanceColorRole.Tertiary
            ) {
                state.extractedPalette?.swatches.orEmpty()
            } else {
                emptyList()
            }
            (extracted + base).distinct().take(8)
        }
        ColorPickerDialog(
            title = stringResource(R.string.appearance_pick_color_title, roleLabel(activeEditRole)),
            initialColor = initialColor,
            hasCustomOverride = currentCustom != null,
            quickSwatches = quickSwatches,
            onDismiss = { editingRole = null },
            onReset = {
                editingRole = null
                scope.launch { repo.setColor(activeEditRole, null) }
            },
            onConfirm = { pickedArgb ->
                editingRole = null
                scope.launch { repo.setColor(activeEditRole, pickedArgb) }
            }
        )
    }
}

@Composable
private fun roleLabel(role: AppearanceColorRole): String = when (role) {
    AppearanceColorRole.Primary -> stringResource(R.string.appearance_role_primary)
    AppearanceColorRole.Secondary -> stringResource(R.string.appearance_role_secondary)
    AppearanceColorRole.Tertiary -> stringResource(R.string.appearance_role_tertiary)
    AppearanceColorRole.Background -> stringResource(R.string.appearance_role_background)
    AppearanceColorRole.Surface -> stringResource(R.string.appearance_role_surface)
}

@Composable
private fun ColorSwatchCircle(
    color: Color,
    selected: Boolean,
    sizeDp: Int = 36,
    onClick: () -> Unit
) {
    val ringColor = if (selected) Indigo else Line
    val checkTint = if (color.luminance() > 0.52f) Color(0xFF1F2430) else Color.White
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .border(width = if (selected) 2.5.dp else 1.dp, color = ringColor, shape = CircleShape)
            .padding(if (selected) 3.dp else 0.dp)
            .clip(CircleShape)
            .background(color)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Icon(
                Icons.Outlined.Check,
                contentDescription = null,
                tint = checkTint,
                modifier = Modifier.size((sizeDp * 0.45f).dp)
            )
        }
    }
}

@Composable
private fun ColorRoleChip(
    label: String,
    color: Color,
    valueText: String,
    customized: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(McShape.ControlCompact)
            .background(if (customized) IndigoSoft.copy(alpha = 0.65f) else FieldBg)
            .border(
                width = 1.dp,
                color = if (customized) Indigo.copy(alpha = 0.45f) else Line,
                shape = McShape.ControlCompact
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(
            modifier = Modifier
                .size(16.dp)
                .clip(CircleShape)
                .background(color)
                .border(1.dp, Line, CircleShape)
        )
        Column {
            Text(
                label,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            Text(
                valueText,
                fontSize = 9.5.sp,
                fontFamily = if (customized) FontFamily.Monospace else FontFamily.Default,
                color = if (customized) Indigo else Muted,
                maxLines = 1
            )
        }
    }
}

/**
 * 灵活的 HSV + HEX 自由调色弹窗：
 * 支持二维饱和度/明度色盘拖动、色相彩虹滑条拖动、HEX 直接输入以及快捷色板点选。
 */
@Composable
private fun ColorPickerDialog(
    title: String,
    initialColor: Color,
    hasCustomOverride: Boolean,
    quickSwatches: List<Int>,
    onDismiss: () -> Unit,
    onReset: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    val initHsv = remember(initialColor) { rgbToHsv(initialColor.toArgb()) }
    var hue by remember(initialColor) { mutableFloatStateOf(initHsv[0]) }
    var sat by remember(initialColor) { mutableFloatStateOf(initHsv[1]) }
    var value by remember(initialColor) { mutableFloatStateOf(initHsv[2]) }

    val selectedArgb = remember(hue, sat, value) { hsvToArgb(hue, sat, value) }
    val selectedColor = Color(selectedArgb)
    var hexText by remember(initialColor) { mutableStateOf(formatRgbHex(initialColor.toArgb())) }
    var hexError by remember { mutableStateOf(false) }

    fun syncFromHsv(nextH: Float, nextS: Float, nextV: Float) {
        hue = nextH.coerceIn(0f, 360f)
        sat = nextS.coerceIn(0f, 1f)
        value = nextV.coerceIn(0f, 1f)
        hexText = formatRgbHex(hsvToArgb(hue, sat, value))
        hexError = false
    }

    fun applyArgb(argb: Int) {
        val hsv = rgbToHsv(argb)
        syncFromHsv(hsv[0], hsv[1], hsv[2])
    }

    AppDialog(
        onDismissRequest = onDismiss,
        shape = McShape.Dialog,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(selectedColor)
                        .border(1.5.dp, Line, CircleShape)
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 二维饱和度 × 明度色板
                val pureHueColor = remember(hue) { Color(hsvToArgb(hue, 1f, 1f)) }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(156.dp)
                        .clip(McShape.Row)
                        .border(1.dp, Line, McShape.Row)
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                val nextS = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                val nextV = 1f - (offset.y / size.height.toFloat()).coerceIn(0f, 1f)
                                syncFromHsv(hue, nextS, nextV)
                            }
                        }
                        .pointerInput(Unit) {
                            detectDragGestures { change, _ ->
                                change.consume()
                                val pos = change.position
                                val nextS = (pos.x / size.width.toFloat()).coerceIn(0f, 1f)
                                val nextV = 1f - (pos.y / size.height.toFloat()).coerceIn(0f, 1f)
                                syncFromHsv(hue, nextS, nextV)
                            }
                        }
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(Color.White, pureHueColor)
                            )
                        )
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black)
                            )
                        )
                        val cx = sat * size.width
                        val cy = (1f - value) * size.height
                        drawCircle(
                            color = Color.Black.copy(alpha = 0.35f),
                            radius = 10.dp.toPx(),
                            center = Offset(cx, cy),
                            style = Stroke(width = 3.dp.toPx())
                        )
                        drawCircle(
                            color = Color.White,
                            radius = 8.5.dp.toPx(),
                            center = Offset(cx, cy),
                            style = Stroke(width = 2.5.dp.toPx())
                        )
                    }
                }

                // 色相彩虹滑条
                val rainbow = remember {
                    listOf(
                        Color(0xFFFF0000),
                        Color(0xFFFFFF00),
                        Color(0xFF00FF00),
                        Color(0xFF00FFFF),
                        Color(0xFF0000FF),
                        Color(0xFFFF00FF),
                        Color(0xFFFF0000)
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                        .clip(CircleShape)
                        .border(1.dp, Line, CircleShape)
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                val nextH = ((offset.x / size.width.toFloat()).coerceIn(0f, 1f)) * 360f
                                syncFromHsv(nextH, sat, value)
                            }
                        }
                        .pointerInput(Unit) {
                            detectDragGestures { change, _ ->
                                change.consume()
                                val nextH = ((change.position.x / size.width.toFloat()).coerceIn(0f, 1f)) * 360f
                                syncFromHsv(nextH, sat, value)
                            }
                        }
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawRoundRect(
                            brush = Brush.horizontalGradient(rainbow),
                            cornerRadius = CornerRadius(size.height / 2f, size.height / 2f)
                        )
                        val thumbX = (hue / 360f).coerceIn(0f, 1f) * size.width
                        val center = Offset(thumbX.coerceIn(size.height / 2f, size.width - size.height / 2f), size.height / 2f)
                        drawCircle(
                            color = Color.White,
                            radius = size.height * 0.44f,
                            center = center
                        )
                        drawCircle(
                            color = pureHueColor,
                            radius = size.height * 0.30f,
                            center = center
                        )
                    }
                }

                // HEX 色值输入 + 新旧对比
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = hexText,
                        onValueChange = { input ->
                            val cleaned = input.uppercase().filter { it == '#' || it in '0'..'9' || it in 'A'..'F' }.take(7)
                            val normalized = if (cleaned.isEmpty() || cleaned.startsWith("#")) cleaned else "#$cleaned"
                            hexText = normalized
                            val parsed = if (normalized.length == 7) parseHexColor(normalized) else null
                            if (parsed != null) {
                                val hsv = rgbToHsv(parsed.toArgb())
                                hue = hsv[0]
                                sat = hsv[1]
                                value = hsv[2]
                                hexError = false
                            } else {
                                hexError = normalized.length == 7
                            }
                        },
                        singleLine = true,
                        isError = hexError,
                        label = { Text(stringResource(R.string.appearance_hex_label), fontSize = 11.sp) },
                        textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                        shape = McShape.Control,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Indigo,
                            unfocusedBorderColor = Line
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    // 原色 / 新色双色块预览
                    Row(
                        modifier = Modifier
                            .height(44.dp)
                            .width(68.dp)
                            .clip(McShape.ControlCompact)
                            .border(1.dp, Line, McShape.ControlCompact)
                    ) {
                        Box(Modifier.weight(1f).fillMaxSize().background(initialColor))
                        Box(Modifier.weight(1f).fillMaxSize().background(selectedColor))
                    }
                }

                // 快捷预设色块
                if (quickSwatches.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        quickSwatches.forEach { argb ->
                            ColorSwatchCircle(
                                color = Color(argb),
                                selected = (argb and 0x00FFFFFF) == (selectedArgb and 0x00FFFFFF),
                                sizeDp = 26,
                                onClick = { applyArgb(argb) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (hasCustomOverride) {
                    TextButton(onClick = onReset) {
                        Text(stringResource(R.string.appearance_reset), color = Muted)
                    }
                }
                TextButton(onClick = { onConfirm(selectedArgb) }) {
                    Text(
                        stringResource(R.string.theme_apply),
                        color = Indigo,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.s620), color = Muted)
            }
        }
    )
}

private fun rgbToHsv(argb: Int): FloatArray {
    val r = ((argb ushr 16) and 0xFF) / 255f
    val g = ((argb ushr 8) and 0xFF) / 255f
    val b = (argb and 0xFF) / 255f
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val delta = maxC - minC
    val h = when {
        delta == 0f -> 0f
        maxC == r -> 60f * (((g - b) / delta) % 6f)
        maxC == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    val s = if (maxC == 0f) 0f else delta / maxC
    return floatArrayOf(h, s.coerceIn(0f, 1f), maxC.coerceIn(0f, 1f))
}

private fun hsvToArgb(h: Float, s: Float, v: Float): Int {
    val hue = ((h % 360f) + 360f) % 360f
    val sat = s.coerceIn(0f, 1f)
    val value = v.coerceIn(0f, 1f)
    val c = value * sat
    val x = c * (1f - abs((hue / 60f) % 2f - 1f))
    val m = value - c
    val (r1, g1, b1) = when {
        hue < 60f -> Triple(c, x, 0f)
        hue < 120f -> Triple(x, c, 0f)
        hue < 180f -> Triple(0f, c, x)
        hue < 240f -> Triple(0f, x, c)
        hue < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    val r = ((r1 + m) * 255f).roundToInt().coerceIn(0, 255)
    val g = ((g1 + m) * 255f).roundToInt().coerceIn(0, 255)
    val b = ((b1 + m) * 255f).roundToInt().coerceIn(0, 255)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}
