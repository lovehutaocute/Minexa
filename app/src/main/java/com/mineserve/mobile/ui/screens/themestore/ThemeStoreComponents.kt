package com.mineserve.mobile.ui.screens.themestore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Wallpaper
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mineserve.mobile.data.skin.store.DYNAMIC_TAG
import com.mineserve.mobile.data.skin.store.R18_TAG
import com.mineserve.mobile.data.skin.store.ThemeDownloadProgress
import com.mineserve.mobile.data.skin.store.ThemeStoreDefaults
import com.mineserve.mobile.data.skin.store.ThemeStoreItem
import com.mineserve.mobile.data.skin.store.ThemeStoreRepository
import com.mineserve.mobile.data.skin.store.ThemeStoreSource
import com.mineserve.mobile.data.skin.store.canonicalThemeTag
import com.mineserve.mobile.data.skin.store.formatTransferBytes
import com.mineserve.mobile.data.skin.store.isAdaptiveTheme
import com.mineserve.mobile.data.skin.store.isDynamicTheme
import com.mineserve.mobile.data.skin.store.isR18Theme
import com.mineserve.mobile.data.skin.store.themeTagDisplayLabel
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.LocalSkin
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.Muted

/**
 * 移植自 SukiSU-Nova `ThemeStoreExpressive.kt` 与 `ThemeStoreDetail.kt` 的 Material 3 商店组件集。
 */

@Composable
internal fun ThemeStoreSectionCard(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    subtitle?.takeIf { it.isNotBlank() }?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            content()
        }
    }
}

@Composable
internal fun ThemeStoreInlineNotice(
    text: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    icon: ImageVector? = null
) {
    val containerColor = if (isError) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val contentColor = if (isError) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = containerColor,
        contentColor = contentColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            icon?.let {
                Icon(imageVector = it, contentDescription = null, modifier = Modifier.size(16.dp))
            }
            Text(text = text, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun ThemeStoreTag(text: String) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
    ) {
        Text(
            text = themeTagDisplayLabel(text),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
        )
    }
}

@Composable
internal fun ThemeStoreSpeedBadge(
    bytesPerSecond: Long,
    modifier: Modifier = Modifier
) {
    if (bytesPerSecond <= 0L) return
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Speed,
                contentDescription = null,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = "${formatTransferBytes(bytesPerSecond)}/s",
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@Composable
internal fun ThemeR18Badge(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.94f),
        contentColor = MaterialTheme.colorScheme.onErrorContainer
    ) {
        Text(
            text = "R18",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
internal fun AdaptiveThemeBadge(
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
    ) {
        if (compact) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = "自适应",
                modifier = Modifier
                    .padding(4.dp)
                    .size(13.dp)
            )
        } else {
            Text(
                text = "自适应",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
internal fun DynamicThemeBadge(
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.92f),
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer
    ) {
        if (compact) {
            Icon(
                imageVector = Icons.Rounded.Wallpaper,
                contentDescription = "动态",
                modifier = Modifier
                    .padding(4.dp)
                    .size(13.dp)
            )
        } else {
            Text(
                text = "动态",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
            )
        }
    }
}

/** 异步加载并缓存主题商店预览图（自动支持 `SKM1` 加密媒体解包）。 */
@Composable
internal fun ThemeStoreRemoteImage(
    url: String?,
    repository: ThemeStoreRepository,
    targetWidthPx: Int = 540,
    contentDescription: String? = null,
    contentScale: ContentScale = ContentScale.Crop,
    modifier: Modifier = Modifier
) {
    var bitmap by remember(url, targetWidthPx) { mutableStateOf<ImageBitmap?>(null) }
    var loading by remember(url, targetWidthPx) { mutableStateOf(url != null) }

    LaunchedEffect(url, targetWidthPx) {
        if (url.isNullOrBlank()) {
            bitmap = null
            loading = false
            return@LaunchedEffect
        }
        loading = true
        bitmap = repository.loadPreviewBitmap(url, targetWidthPx)
        loading = false
    }

    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = contentDescription,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize()
            )
        } else if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Palette,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier.size(28.dp)
            )
        }
    }
}

/** 商店网格卡片（双列封面卡片，复用 SukiSU-Nova 商店视觉语言）。 */
@Composable
internal fun ThemeStoreGridCard(
    item: ThemeStoreItem,
    repository: ThemeStoreRepository,
    installed: Boolean,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val entry = item.entry
    val previewUrl = remember(item.source.baseUrl, entry.previewPath) {
        ThemeStoreRepository.assetUrl(item.source.baseUrl, entry.previewPath)
    }
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        shape = McShape.Card,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        border = BorderStroke(
            if (active) 1.5.dp else 1.dp,
            if (active) Indigo else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        )
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.72f)
                    .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            ) {
                ThemeStoreRemoteImage(
                    url = previewUrl,
                    repository = repository,
                    targetWidthPx = 420,
                    contentDescription = entry.name,
                    modifier = Modifier.fillMaxSize()
                )
                // 底部柔和暗渐层，提升角标与封面过渡质感
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.42f))
                            )
                        )
                )
                // 左上角特征徽章（自适应 / 动态 / R18）
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (item.isAdaptiveTheme()) AdaptiveThemeBadge(compact = true)
                    if (item.isDynamicTheme()) DynamicThemeBadge(compact = true)
                    if (item.isR18Theme()) ThemeR18Badge()
                }
                // 右上角已安装 / 使用中标记
                if (active || installed) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp),
                        shape = CircleShape,
                        color = if (active) Indigo else Mint,
                        contentColor = Color.White
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = if (active) "使用中" else "已装",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
                // 右下角下载量
                if (entry.downloads > 0L) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp),
                        shape = RoundedCornerShape(6.dp),
                        color = Color.Black.copy(alpha = 0.56f),
                        contentColor = Color.White
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FileDownload,
                                contentDescription = null,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(text = entry.downloads.toString(), fontSize = 9.5.sp)
                        }
                    }
                }
            }
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = entry.name.ifBlank { entry.id },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = entry.author.ifBlank { "未知作者" },
                        fontSize = 10.5.sp,
                        color = Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (entry.size > 0L) {
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = formatTransferBytes(entry.size),
                            fontSize = 10.sp,
                            color = Muted
                        )
                    }
                }
            }
        }
    }
}

/**
 * 主题详情弹窗（直接复用 SukiSU-Nova `ThemeStoreDetail.kt` 的截图胶片、元信息卡片、标签、描述、更新日志与下载进度栏）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ThemeStoreDetailDialog(
    item: ThemeStoreItem,
    repository: ThemeStoreRepository,
    installed: Boolean,
    active: Boolean,
    downloading: Boolean,
    downloadProgress: ThemeDownloadProgress?,
    busyOther: Boolean,
    onDismiss: () -> Unit,
    onDownloadAndInstall: () -> Unit,
    onApplyInstalled: () -> Unit
) {
    val entry = item.entry
    val previewUrl = remember(item.source.baseUrl, entry.previewPath) {
        ThemeStoreRepository.assetUrl(item.source.baseUrl, entry.previewPath)
    }
    val screenshotUrls = remember(item.source.baseUrl, entry.screenshotPaths) {
        entry.screenshotPaths.mapNotNull { ThemeStoreRepository.assetUrl(item.source.baseUrl, it) }.distinct()
    }
    val galleryImages = remember(previewUrl, screenshotUrls) {
        (listOfNotNull(previewUrl) + screenshotUrls).distinct()
    }
    val displayTags = remember(item.key, entry.tags, entry.r18, entry.dynamic, entry.formatVersion) {
        val hasR18Tag = entry.tags.any { canonicalThemeTag(it) == R18_TAG }
        val hasDynamicTag = entry.tags.any { canonicalThemeTag(it) == DYNAMIC_TAG }
        buildList {
            if (item.isR18Theme() && !hasR18Tag) add(R18_TAG)
            if (item.isDynamicTheme() && !hasDynamicTag) add(DYNAMIC_TAG)
            addAll(entry.tags)
        }
    }

    var fullscreenIndex by remember { mutableIntStateOf(-1) }
    val screenH = LocalConfiguration.current.screenHeightDp
    val maxH = (screenH * 0.88f).dp.coerceAtMost(720.dp)
    val skin = LocalSkin.current

    Dialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 560.dp)
                .heightIn(max = maxH),
            shape = McShape.Dialog,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, skin.ext.cardRim),
            tonalElevation = 4.dp,
            shadowElevation = 12.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 顶栏
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.name.ifBlank { entry.id },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = null,
                                tint = Muted,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = entry.author.ifBlank { "未知作者" },
                                fontSize = 11.5.sp,
                                color = Muted
                            )
                            Text("· v${entry.version}", fontSize = 11.5.sp, color = Muted)
                            if (entry.size > 0L) {
                                Text("· ${formatTransferBytes(entry.size)}", fontSize = 11.5.sp, color = Muted)
                            }
                        }
                    }
                    IconButton(onClick = onDismiss, enabled = !downloading) {
                        Icon(Icons.Outlined.Close, contentDescription = "关闭")
                    }
                }

                HorizontalDivider(color = Line.copy(alpha = 0.6f))

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 截图横向胶片条
                    if (galleryImages.isNotEmpty()) {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(end = 4.dp)
                        ) {
                            itemsIndexed(galleryImages) { idx, imgUrl ->
                                ThemeStoreRemoteImage(
                                    url = imgUrl,
                                    repository = repository,
                                    targetWidthPx = 720,
                                    contentDescription = "${entry.name} 预览 ${idx + 1}",
                                    modifier = Modifier
                                        .height(210.dp)
                                        .aspectRatio(0.56f)
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable { fullscreenIndex = idx }
                                )
                            }
                        }
                    }

                    // 特征徽章与标签
                    if (item.isAdaptiveTheme() || displayTags.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (item.isAdaptiveTheme()) AdaptiveThemeBadge()
                            displayTags.forEach { tag -> ThemeStoreTag(tag) }
                        }
                    }

                    // 简介
                    if (entry.description.isNotBlank()) {
                        ThemeStoreSectionCard(
                            title = "主题简介",
                            icon = Icons.Rounded.Description
                        ) {
                            Text(
                                text = entry.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                lineHeight = 18.sp
                            )
                        }
                    }

                    // 更新日志与元数据
                    if (entry.changelog.isNotBlank() || entry.updatedAt.isNotBlank()) {
                        ThemeStoreSectionCard(
                            title = "版本信息",
                            icon = Icons.Rounded.Schedule,
                            subtitle = buildString {
                                append("格式 v${entry.formatVersion}")
                                if (entry.downloads > 0L) append(" · ${entry.downloads} 次下载")
                                if (entry.updatedAt.isNotBlank()) append(" · ${entry.updatedAt.take(10)}")
                            }
                        ) {
                            if (entry.changelog.isNotBlank()) {
                                Text(
                                    text = entry.changelog,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    lineHeight = 18.sp
                                )
                            }
                        }
                    }

                    // 下载进度条 + 实时速度徽章
                    if (downloading) {
                        val prog = downloadProgress
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = if (prog != null && prog.totalBytes > 0L) {
                                        "正在下载并转换安装… ${(prog.fraction * 100).toInt()}% (${formatTransferBytes(prog.bytesRead)} / ${formatTransferBytes(prog.totalBytes)})"
                                    } else {
                                        "正在连接并下载主题包…"
                                    },
                                    fontSize = 11.5.sp,
                                    color = Indigo,
                                    modifier = Modifier.weight(1f)
                                )
                                if (prog != null && prog.bytesPerSecond > 0L) {
                                    ThemeStoreSpeedBadge(prog.bytesPerSecond)
                                }
                            }
                            if (prog != null && prog.totalBytes > 0L) {
                                LinearProgressIndicator(
                                    progress = { prog.fraction },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(CircleShape),
                                    color = Indigo
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(CircleShape),
                                    color = Indigo
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = Line.copy(alpha = 0.6f))

                // 底部操作栏
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (installed && !active) {
                        FilledTonalButton(
                            onClick = onApplyInstalled,
                            enabled = !downloading,
                            modifier = Modifier.weight(1f),
                            shape = McShape.Control
                        ) {
                            Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("直接应用")
                        }
                    }
                    Button(
                        onClick = onDownloadAndInstall,
                        enabled = !downloading && !busyOther && !active,
                        modifier = Modifier.weight(1f),
                        shape = McShape.Control,
                        colors = ButtonDefaults.buttonColors(containerColor = Indigo)
                    ) {
                        if (downloading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("安装中…")
                        } else if (active) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("当前使用中")
                        } else {
                            Icon(Icons.Rounded.FileDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (installed) "重新下载更新" else "下载并应用")
                        }
                    }
                }
            }
        }
    }

    // 点击截图全屏预览
    val fullUrl = galleryImages.getOrNull(fullscreenIndex)
    if (fullUrl != null) {
        Dialog(
            onDismissRequest = { fullscreenIndex = -1 },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.92f))
                    .clickable { fullscreenIndex = -1 },
                contentAlignment = Alignment.Center
            ) {
                ThemeStoreRemoteImage(
                    url = fullUrl,
                    repository = repository,
                    targetWidthPx = 1080,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxWidth(0.92f)
                        .heightIn(max = (screenH * 0.85f).dp)
                        .clip(RoundedCornerShape(12.dp))
                )
            }
        }
    }
}

/** 商店源管理弹窗（支持在主源/备用源之间切换，或添加/删除自定义镜像源）。 */
@Composable
internal fun ThemeStoreSourcesDialog(
    sources: List<ThemeStoreSource>,
    selectedUrl: String,
    onSelect: (ThemeStoreSource) -> Unit,
    onAddCustom: (String) -> String?,
    onRemoveCustom: (ThemeStoreSource) -> Unit,
    onDismiss: () -> Unit
) {
    var inputUrl by remember { mutableStateOf("") }
    var inputError by remember { mutableStateOf<String?>(null) }

    AppDialog(
        onDismissRequest = onDismiss,
        shape = McShape.Dialog,
        title = { Text("主题商店源", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                sources.forEach { src ->
                    val isSelected = src.baseUrl.equals(selectedUrl, ignoreCase = true)
                    val isBuiltin = ThemeStoreDefaults.BUILTIN_SOURCES.any {
                        it.baseUrl.equals(src.baseUrl, ignoreCase = true)
                    }
                    Surface(
                        onClick = { onSelect(src) },
                        shape = McShape.Control,
                        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(
                            1.dp,
                            if (isSelected) Indigo else Line
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = src.name.ifBlank { src.baseUrl },
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = src.baseUrl,
                                    fontSize = 10.5.sp,
                                    color = Muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (isSelected) {
                                Icon(
                                    Icons.Outlined.Check,
                                    contentDescription = "已选中",
                                    tint = Indigo,
                                    modifier = Modifier.size(18.dp)
                                )
                            } else if (!isBuiltin) {
                                IconButton(
                                    onClick = { onRemoveCustom(src) },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        Icons.Outlined.Delete,
                                        contentDescription = "删除源",
                                        tint = Muted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))
                OutlinedTextField(
                    value = inputUrl,
                    onValueChange = {
                        inputUrl = it
                        inputError = null
                    },
                    singleLine = true,
                    label = { Text("自定义商店源 URL", fontSize = 12.sp) },
                    placeholder = { Text("https://example.com/", fontSize = 12.sp) },
                    isError = inputError != null,
                    supportingText = inputError?.let { err -> { Text(err, fontSize = 11.sp) } },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        val err = onAddCustom(inputUrl)
                        if (err != null) {
                            inputError = err
                        } else {
                            inputUrl = ""
                            inputError = null
                        }
                    },
                    shape = McShape.Control,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("添加并使用该源", fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成") }
        }
    )
}
