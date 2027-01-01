package com.mineserve.mobile.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.VolunteerActivism
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.BuildConfig
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.R
import com.mineserve.mobile.data.AppLanguage
import com.mineserve.mobile.data.AppUpdateService
import com.mineserve.mobile.data.AptMirror
import com.mineserve.mobile.data.DownloadMirror
import com.mineserve.mobile.data.DownloadPrefs
import com.mineserve.mobile.data.LocaleManager
import com.mineserve.mobile.ui.IconBadge
import com.mineserve.mobile.ui.McSwitch
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.QqGroupDialog
import com.mineserve.mobile.ui.SegmentedTabs
import com.mineserve.mobile.ui.SubPage
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.components.DownloadUpstreamDetailsDialog
import com.mineserve.mobile.ui.components.MirrorSpeedTestDialog
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
import com.mineserve.mobile.ui.theme.FieldBg
import com.mineserve.mobile.ui.theme.FieldGray
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.LocalGlassEnabled
import com.mineserve.mobile.ui.theme.LocalSkin
import com.mineserve.mobile.ui.theme.McIcon
import com.mineserve.mobile.ui.theme.McMotion
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.MintSoft
import com.mineserve.mobile.ui.theme.Muted
import com.mineserve.mobile.ui.theme.frostedGlass
import com.mineserve.mobile.ui.theme.pressScale
import com.mineserve.mobile.ui.theme.rememberTickHaptic
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

/** 意见反馈邮箱。底部图标与 mailto 共用一处，避免两处写死不同的地址。 */
private const val FEEDBACK_EMAIL = "167245484@qq.com"

/**
 * 设置页。
 *
 * 采用现代 Android 分组列表容器规范：
 * 1. 紧凑级一级页头（标题 + 版本胶囊），给首屏提供稳定锚点；
 * 2. 「通用」「下载与更新」「关于与支持」三组归拢进各自 TonalSurfaceCard，
 *    组内以缩进分割线与 34dp 轻色调图标徽章区隔行项；
 * 3. APT 软件源内联折叠，低频项收起时仅显示当前镜像值；
 * 4. 保留全部原有设置项、测速弹窗、语言即时切换与底部外链。
 */
@Composable
fun SettingsScreen(vm: McViewModel, onNavigate: (SubPage) -> Unit = {}) {
    val lastCheckResult by vm.lastUpdateCheckResult.collectAsState()
    var showLicenses by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        vm.errorFlow.collectLatest { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        vm.messageFlow.collectLatest { snackbarHostState.showSnackbar(it) }
    }

    Scaffold(
        containerColor = Color.Transparent,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0.dp)
    ) { innerPadding ->
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
            .verticalScroll(rememberScrollState())
    ) {
        SettingsHeader()

        // ── 通用 ──────────────────────────────────────────────────
        SettingsGroupLabel(stringResource(R.string.set_group_general))
        TonalSurfaceCard(contentPadding = PaddingValues(0.dp)) {
            LanguageRow()
            SettingDivider()
            EventNotifyBlock(vm)
        }

        // ── 下载与更新 ─────────────────────────────────────────────
        SettingsGroupLabel(stringResource(R.string.set_group_download))
        TonalSurfaceCard(contentPadding = PaddingValues(0.dp), animateSize = false) {
            DownloadSourceBlock(vm)
            SettingDivider()
            AptMirrorCollapsibleBlock(vm)
            SettingDivider()
            DownloadTuningBlock(vm)
        }

        // ── 关于与支持 ─────────────────────────────────────────────
        SettingsGroupLabel(stringResource(R.string.set_group_about))
        TonalSurfaceCard(contentPadding = PaddingValues(0.dp)) {
            SettingInfoRow(
                title = stringResource(R.string.update_current_version),
                value = "v${BuildConfig.VERSION_NAME}"
            )
            SettingDivider()
            SettingEntry(
                icon = Icons.Outlined.Refresh,
                iconBg = IndigoSoft,
                iconTint = Indigo,
                title = stringResource(R.string.update_check),
                subtitle = lastCheckResult.orEmpty(),
                onClick = { vm.checkForUpdate(manual = true) }
            )
            SettingDivider()
            SettingEntry(
                icon = Icons.AutoMirrored.Outlined.HelpOutline,
                iconBg = MintSoft,
                iconTint = Mint,
                title = stringResource(R.string.s1021),
                subtitle = stringResource(R.string.s1022),
                onClick = { onNavigate(SubPage.DownloadHelp) }
            )
            SettingDivider()
            SettingEntry(
                icon = Icons.Outlined.Info,
                iconBg = IndigoSoft,
                iconTint = Indigo,
                title = stringResource(R.string.set_licenses_title),
                subtitle = stringResource(R.string.set_licenses_subtitle),
                onClick = { showLicenses = true }
            )
            SettingDivider()
            SettingEntry(
                icon = Icons.Outlined.VolunteerActivism,
                iconBg = CoralSoft,
                iconTint = Coral,
                title = stringResource(R.string.donate_entry_title),
                subtitle = stringResource(R.string.donate_entry_subtitle),
                onClick = { onNavigate(SubPage.Donate) }
            )
        }

        SettingsFooter()
    }
    }
    if (showLicenses) OpenSourceLicensesDialog(onDismiss = { showLicenses = false })
}

@Composable
private fun SettingsHeader() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = McSpacing.Page)
            .padding(top = 2.dp, bottom = 6.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column {
            Text(
                text = "SETTINGS",
                color = Indigo,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.s186),
                color = MaterialTheme.colorScheme.onBackground,
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, Line)
        ) {
            Text(
                text = "Mineoxa v${BuildConfig.VERSION_NAME}",
                color = Muted,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"),
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun SettingsFooter() {
    val context = LocalContext.current
    val mailSubject = stringResource(R.string.st_feedback_subject)
    var showQq by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = McSpacing.Page)
            .padding(top = 18.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FooterLinkCard(
                label = stringResource(R.string.set_link_github),
                modifier = Modifier.weight(1f),
                onClick = { openExternal(context, AppUpdateService.PROJECT_URL) }
            ) {
                Icon(Icons.Outlined.Code, null, tint = Indigo, modifier = Modifier.size(19.dp))
            }
            FooterLinkCard(
                label = stringResource(R.string.set_link_email),
                modifier = Modifier.weight(1f),
                onClick = { openMail(context, mailSubject) }
            ) {
                Icon(Icons.Outlined.Email, null, tint = Coral, modifier = Modifier.size(19.dp))
            }
            FooterLinkCard(
                label = stringResource(R.string.set_link_qq),
                modifier = Modifier.weight(1f),
                onClick = { showQq = true }
            ) {
                Icon(
                    painterResource(R.drawable.ic_qq_penguin),
                    null,
                    tint = Indigo,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            "v${BuildConfig.VERSION_NAME} · " + stringResource(R.string.s1025),
            color = Muted,
            fontSize = 10.sp,
            lineHeight = 15.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        )
    }
    if (showQq) QqGroupDialog(onDismiss = { showQq = false })
}

@Composable
private fun FooterLinkCard(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    val haptic = rememberTickHaptic()
    val skin = LocalSkin.current
    val glass = LocalGlassEnabled.current
    val shape = RoundedCornerShape(14.dp)
    Surface(
        modifier = modifier
            .pressScale(0.96f)
            .frostedGlass(shape, glass)
            .clip(shape)
            .clickable {
                haptic()
                onClick()
            },
        shape = shape,
        color = if (glass) Color.Transparent else skin.ext.glassTop,
        border = BorderStroke(1.dp, if (glass) Color.Transparent else skin.ext.cardRim),
        shadowElevation = if (glass) 0.dp else 1.dp
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            icon()
            Text(
                label,
                color = Muted,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun SettingsGroupLabel(text: String) {
    Text(
        text,
        color = Muted,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.6.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = McSpacing.Page + 4.dp,
                end = McSpacing.Page,
                top = 12.dp,
                bottom = 2.dp
            )
    )
}

@Composable
private fun SettingDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 14.dp),
        thickness = 1.dp,
        color = Line
    )
}

@Composable
private fun SettingToggle(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconBadge(
            icon = Icons.Outlined.Speed,
            containerColor = if (checked) IndigoSoft else FieldGray,
            contentColor = if (checked) Indigo else Muted,
            size = 34.dp,
            iconSize = 17.dp,
            cornerRadius = 11.dp
        )
        Spacer(Modifier.width(11.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = Muted, fontSize = 11.sp, lineHeight = 15.sp)
        }
        Spacer(Modifier.width(12.dp))
        McSwitch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SettingEntry(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconBg: Color,
    iconTint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .heightIn(min = 48.dp)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconBadge(
            icon = icon,
            containerColor = iconBg,
            contentColor = iconTint,
            size = 34.dp,
            iconSize = 17.dp,
            cornerRadius = 11.dp
        )
        Spacer(Modifier.width(11.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, color = Muted, fontSize = 11.sp, lineHeight = 15.sp)
            }
        }
        Spacer(Modifier.width(8.dp))
        Icon(
            Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = Indigo,
            modifier = Modifier.size(McIcon.Item)
        )
    }
}

@Composable
private fun SettingInfoRow(title: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconBadge(
            icon = Icons.Outlined.Info,
            containerColor = FieldGray,
            contentColor = Muted,
            size = 34.dp,
            iconSize = 17.dp,
            cornerRadius = 11.dp
        )
        Spacer(Modifier.width(11.dp))
        Text(
            title,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Text(
            value,
            color = Muted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = "tnum")
        )
    }
}

/** 镜像选择小胶囊（支持勾选图标 + 按压缩放 + 轻触觉）。 */
@Composable
private fun MirrorChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val haptic = rememberTickHaptic()
    val shape = RoundedCornerShape(9.dp)
    Row(
        modifier = Modifier
            .pressScale(0.95f)
            .clip(shape)
            .background(if (selected) Indigo else FieldBg)
            .border(1.dp, if (selected) Indigo else Line, shape)
            .clickable {
                if (!selected) haptic()
                onClick()
            }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (selected) {
            Icon(
                imageVector = Icons.Outlined.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(12.dp)
            )
        }
        Text(
            text = text,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else Muted,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

/** 事件通知档位（3 段式滑动分段器）。 */
@Composable
private fun EventNotifyBlock(vm: McViewModel) {
    val notifyLevel by vm.eventNotifyLevel.collectAsState()
    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(
                icon = Icons.Outlined.Notifications,
                containerColor = MintSoft,
                contentColor = Mint,
                size = 34.dp,
                iconSize = 17.dp,
                cornerRadius = 11.dp
            )
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.set_notify_title),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    stringResource(R.string.set_notify_hint),
                    color = Muted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        SegmentedTabs(
            options = listOf(
                stringResource(R.string.set_notify_off),
                stringResource(R.string.set_notify_important),
                stringResource(R.string.set_notify_all)
            ),
            selectedIndex = notifyLevel.coerceIn(0, 2),
            onSelect = { vm.setEventNotifyLevel(it) }
        )
    }
}

/** 下载源（Termux bootstrap rootfs）+ 带标签的「测速」按钮。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DownloadSourceBlock(vm: McViewModel) {
    val config by vm.config.collectAsState()
    var showSpeedTest by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }
    val haptic = rememberTickHaptic()

    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconBadge(
                icon = Icons.Outlined.CloudDownload,
                containerColor = IndigoSoft,
                contentColor = Indigo,
                size = 34.dp,
                iconSize = 17.dp,
                cornerRadius = 11.dp
            )
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.s1009),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    stringResource(R.string.st_mirror_hint),
                    color = Muted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            Row(
                modifier = Modifier
                    .pressScale(0.94f)
                    .clip(CircleShape)
                    .background(IndigoSoft)
                    .clickable {
                        haptic()
                        showSpeedTest = true
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Icon(
                    Icons.Outlined.Bolt,
                    contentDescription = stringResource(R.string.mirror_speed_title),
                    tint = Indigo,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    stringResource(R.string.set_speed_test_btn),
                    color = Indigo,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            (listOf(DownloadMirror.Auto) + DownloadMirror.active).forEach { mirror ->
                MirrorChip(
                    text = downloadMirrorLabel(mirror),
                    selected = config.downloadMirror == mirror,
                    onClick = { vm.setDownloadMirror(mirror) }
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(0.98f)
                .clip(RoundedCornerShape(10.dp))
                .background(FieldBg)
                .border(1.dp, Line, RoundedCornerShape(10.dp))
                .clickable {
                    haptic()
                    showDetails = true
                }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Outlined.Info,
                contentDescription = null,
                tint = Indigo,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.mirror_details_btn),
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = Indigo
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.mirror_details_hint),
                fontSize = 11.sp,
                color = Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.End
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                Icons.Outlined.ChevronRight,
                contentDescription = null,
                tint = Muted,
                modifier = Modifier.size(14.dp)
            )
        }
    }

    if (showSpeedTest) {
        MirrorSpeedTestDialog(vm = vm, onDismiss = { showSpeedTest = false })
    }
    if (showDetails) {
        DownloadUpstreamDetailsDialog(
            mirror = config.downloadMirror,
            onDismiss = { showDetails = false }
        )
    }
}

/** APT 软件源：内联折叠行，收起时显示当前选中的镜像名称。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AptMirrorCollapsibleBlock(vm: McViewModel) {
    val config by vm.config.collectAsState()
    var expanded by rememberSaveable { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(durationMillis = McMotion.DurationMedium, easing = FastOutSlowInEasing),
        label = "apt-chevron-rotation"
    )

    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconBadge(
                icon = Icons.Outlined.Storage,
                containerColor = if (expanded) IndigoSoft else FieldGray,
                contentColor = if (expanded) Indigo else Muted,
                size = 34.dp,
                iconSize = 17.dp,
                cornerRadius = 11.dp
            )
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.s1010),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    stringResource(R.string.s1011),
                    color = Muted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
            if (!expanded) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = aptMirrorLabel(config.aptMirror),
                    color = Muted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(76.dp),
                    textAlign = TextAlign.End
                )
            }
            Spacer(Modifier.width(4.dp))
            Icon(
                Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = if (expanded) Indigo else Muted,
                modifier = Modifier
                    .size(McIcon.Item)
                    .graphicsLayer { rotationZ = chevronRotation }
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(160)) + expandVertically(tween(McMotion.DurationMedium)),
            exit = fadeOut(tween(120)) + shrinkVertically(tween(180))
        ) {
            FlowRow(
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AptMirror.active.forEach { mirror ->
                    MirrorChip(
                        text = aptMirrorLabel(mirror),
                        selected = config.aptMirror == mirror,
                        onClick = { vm.setAptMirror(mirror) }
                    )
                }
            }
        }
    }
}

/** 多线程下载加速 + 线程数滑块面板。 */
@Composable
private fun DownloadTuningBlock(vm: McViewModel) {
    val enabledState = remember { mutableStateOf(vm.isMultiThreadDownloadEnabled()) }
    val threadState = remember { mutableStateOf(vm.downloadThreadCount()) }

    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
        SettingToggle(
            title = stringResource(R.string.s1065),
            subtitle = if (enabledState.value) {
                stringResource(R.string.s1066)
            } else {
                stringResource(R.string.set_threads_disabled_hint)
            },
            checked = enabledState.value,
            onChange = {
                enabledState.value = it
                vm.setMultiThreadDownloadEnabled(it)
            }
        )
        Spacer(Modifier.height(10.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (enabledState.value) 1f else 0.48f)
                .clip(McShape.Row)
                .background(FieldBg)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.s1067),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (enabledState.value) IndigoSoft else FieldGray)
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        stringResource(R.string.st_threads_count, threadState.value),
                        color = if (enabledState.value) Indigo else Muted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
            }
            Slider(
                value = threadState.value.toFloat(),
                onValueChange = { threadState.value = it.roundToInt() },
                onValueChangeFinished = { vm.setDownloadThreadCount(threadState.value) },
                valueRange = DownloadPrefs.MIN_THREADS.toFloat()..DownloadPrefs.MAX_THREADS.toFloat(),
                steps = DownloadPrefs.MAX_THREADS - DownloadPrefs.MIN_THREADS - 1,
                enabled = enabledState.value,
                colors = SliderDefaults.colors(
                    thumbColor = Indigo,
                    activeTrackColor = Indigo,
                    inactiveTrackColor = Line,
                    disabledThumbColor = Muted,
                    disabledActiveTrackColor = Line,
                    disabledInactiveTrackColor = Line
                )
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    DownloadPrefs.MIN_THREADS.toString(),
                    color = Muted,
                    fontSize = 10.sp,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                Text(
                    stringResource(R.string.st_threads_range, DownloadPrefs.MIN_THREADS, DownloadPrefs.MAX_THREADS),
                    color = Muted,
                    fontSize = 10.sp
                )
                Text(
                    DownloadPrefs.MAX_THREADS.toString(),
                    color = Muted,
                    fontSize = 10.sp,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
            }
        }
    }
}

@Composable
private fun downloadMirrorLabel(mirror: DownloadMirror): String = when (mirror) {
    DownloadMirror.Auto -> stringResource(R.string.mirror_auto)
    DownloadMirror.Gitee -> stringResource(R.string.mirror_gitee)
    DownloadMirror.GitHub -> stringResource(R.string.mirror_github)
    else -> mirror.displayName
}

@Composable
private fun aptMirrorLabel(mirror: AptMirror): String = when (mirror) {
    AptMirror.Tuna -> stringResource(R.string.mirror_tuna)
    AptMirror.Huawei -> stringResource(R.string.mirror_huawei)
    AptMirror.Aliyun -> stringResource(R.string.mirror_aliyun)
    AptMirror.Ustc -> stringResource(R.string.mirror_ustc)
    AptMirror.Nju -> stringResource(R.string.mirror_nju)
    AptMirror.Hust -> stringResource(R.string.mirror_hust)
    AptMirror.Bfsu -> stringResource(R.string.mirror_bfsu)
    AptMirror.Zju -> stringResource(R.string.mirror_zju)
    AptMirror.Official -> stringResource(R.string.mirror_official)
}

/** 语言选择行 + 弹窗。 */
@Composable
private fun LanguageRow() {
    val context = LocalContext.current
    val current = remember { LocaleManager.current(context) }
    var expanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = true }
            .heightIn(min = 52.dp)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconBadge(
            icon = Icons.Outlined.Language,
            containerColor = IndigoSoft,
            contentColor = Indigo,
            size = 34.dp,
            iconSize = 17.dp,
            cornerRadius = 11.dp
        )
        Spacer(Modifier.width(11.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                stringResource(R.string.set_language_title),
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(Modifier.height(2.dp))
            Text(
                stringResource(R.string.set_language_hint),
                color = Muted,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(IndigoSoft)
                .padding(horizontal = 9.dp, vertical = 4.dp)
        ) {
            Text(
                text = languageLabel(current),
                color = Indigo,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
        Spacer(Modifier.width(4.dp))
        Icon(
            Icons.Outlined.ChevronRight,
            contentDescription = stringResource(R.string.set_language_change),
            tint = Muted,
            modifier = Modifier.size(McIcon.Item)
        )
    }

    if (expanded) {
        AppDialog(
            onDismissRequest = { expanded = false },
            shape = McShape.Dialog,
            title = { Text(stringResource(R.string.set_language_title), fontWeight = FontWeight.Bold) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AppLanguage.selectable().forEach { language ->
                        val selected = language == current
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(11.dp))
                                .background(if (selected) IndigoSoft else Color.Transparent)
                                .clickable {
                                    expanded = false
                                    if (LocaleManager.select(context, language)) {
                                        McApplication.get().refreshLocalizedSurfaces()
                                        (context as? android.app.Activity)?.recreate()
                                    }
                                }
                                .heightIn(min = 46.dp)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = null
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                languageLabel(language),
                                fontSize = 13.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                color = if (selected) Indigo else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            if (selected) {
                                Text(
                                    stringResource(R.string.set_language_current_badge),
                                    color = Indigo,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { expanded = false }) {
                    Text(stringResource(R.string.s620), color = Muted)
                }
            }
        )
    }
}

private data class OpenSourceNotice(
    val name: String,
    val version: String,
    val license: String,
    val upstreamUrl: String
)

private val OPEN_SOURCE_NOTICES = listOf(
    OpenSourceNotice(
        name = "PRoot (Termux fork)",
        version = "5.4.0-minexa",
        license = "GPL-2.0-or-later",
        upstreamUrl = "https://github.com/termux/proot"
    ),
    OpenSourceNotice(
        name = "talloc",
        version = "2.4",
        license = "LGPL-3.0-or-later",
        upstreamUrl = "https://talloc.samba.org/"
    ),
    OpenSourceNotice(
        name = "mksh (MirBSD Korn Shell)",
        version = "R59 (2025/12/23)",
        license = "MirOS",
        upstreamUrl = "https://www.mirbsd.org/mksh.htm"
    ),
    OpenSourceNotice(
        name = "zstd-jni",
        version = "1.5.7-12",
        license = "BSD-2-Clause",
        upstreamUrl = "https://github.com/luben/zstd-jni"
    ),
    OpenSourceNotice(
        name = "Apache Commons Compress",
        version = "1.27.1",
        license = "Apache-2.0",
        upstreamUrl = "https://commons.apache.org/proper/commons-compress/"
    ),
    OpenSourceNotice(
        name = "XZ for Java",
        version = "1.10",
        license = "0BSD / Public Domain",
        upstreamUrl = "https://tukaani.org/xz/java.html"
    ),
    OpenSourceNotice(
        name = "Apache FtpServer",
        version = "1.2.0",
        license = "Apache-2.0",
        upstreamUrl = "https://mina.apache.org/ftpserver-project/"
    ),
    OpenSourceNotice(
        name = "ZXing",
        version = "3.5.3",
        license = "Apache-2.0",
        upstreamUrl = "https://github.com/zxing/zxing"
    )
)

@Composable
private fun OpenSourceLicensesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    AppDialog(
        onDismissRequest = onDismiss,
        shape = McShape.Dialog,
        title = { Text(stringResource(R.string.set_licenses_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.set_licenses_intro),
                    color = Muted,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp
                )
                OPEN_SOURCE_NOTICES.forEach { item ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = FieldGray,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${item.name} · ${item.version}",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.width(6.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(IndigoSoft)
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = item.license,
                                        color = Indigo,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Text(
                                text = item.upstreamUrl,
                                color = Indigo,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { openExternal(context, item.upstreamUrl) }
                                    .padding(vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.s620), color = Indigo, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
private fun languageLabel(language: AppLanguage): String =
    if (language.isSystem) stringResource(R.string.set_language_system) else language.endonym

private fun openExternal(context: android.content.Context, url: String) {
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: Exception) {
        // 设备无可用的浏览器，静默
    }
}

private fun openMail(context: android.content.Context, subject: String) {
    try {
        context.startActivity(
            Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$FEEDBACK_EMAIL"))
                .putExtra(Intent.EXTRA_SUBJECT, subject)
        )
    } catch (_: Exception) {
        // 设备无邮件客户端，静默
    }
}
