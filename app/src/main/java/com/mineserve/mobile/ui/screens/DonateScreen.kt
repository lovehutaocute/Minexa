package com.mineserve.mobile.ui.screens

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.VolunteerActivism
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.R
import com.mineserve.mobile.data.DonateConfig
import com.mineserve.mobile.data.DonateConfigSource
import com.mineserve.mobile.data.DonateRepository
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.ui.BackBar
import com.mineserve.mobile.ui.HeaderBlock
import com.mineserve.mobile.ui.IconBadge
import com.mineserve.mobile.ui.QqGroupDialog
import com.mineserve.mobile.ui.SegmentedTabs
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.components.QrCodeImage
import com.mineserve.mobile.ui.components.encodeQrBitmap
import com.mineserve.mobile.ui.components.skinButtonColors
import com.mineserve.mobile.ui.components.skinTileOverlay
import com.mineserve.mobile.ui.pageSurface
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
import com.mineserve.mobile.ui.theme.FieldGray
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.McIcon
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.MintSoft
import com.mineserve.mobile.ui.theme.Muted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

private const val GITHUB_REPO_URL = "https://github.com/lovehutaocute/Mineoxa"
private val WECHAT_GREEN = Color(0xFF07C160)
private val ALIPAY_BLUE = Color(0xFF1677FF)

private enum class DonateChannelKind { WECHAT, ALIPAY }

private data class DonateChannelItem(
    val kind: DonateChannelKind,
    val label: String,
    val url: String,
    val dotColor: Color
)

@Composable
fun DonateScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repo = remember(context) { DonateRepository(context) }
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var config by remember { mutableStateOf(repo.readCached()) }
    var source by remember {
        mutableStateOf(if (config != null) DonateConfigSource.LOCAL_CACHE else null)
    }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var showQqDialog by remember { mutableStateOf(false) }

    val savedOkMsg = stringResource(R.string.donate_saved_ok)
    val savedFailMsg = stringResource(R.string.donate_saved_failed)
    val alipayMissingMsg = stringResource(R.string.donate_alipay_missing)
    val wechatMissingMsg = stringResource(R.string.donate_wechat_missing)

    // Android 9 (API 28) 写入 Pictures/Minexa 需 WRITE_EXTERNAL_STORAGE 运行时权限；
    // Android 10–17 走 MediaStore 无需存储权限。
    var pendingSaveAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val legacyWritePermLauncher = com.mineserve.mobile.ui.components.rememberSafeLauncherForActivityResult(
        contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
        unavailableMessageRes = R.string.err_activity_not_found_generic
    ) { granted ->
        val action = pendingSaveAction
        pendingSaveAction = null
        if (granted) {
            action?.invoke()
        } else {
            scope.launch { snackbarHostState.showSnackbar(savedFailMsg) }
        }
    }
    fun runWithGalleryWritePermission(block: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            block()
            return
        }
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            context, android.Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) {
            block()
        } else {
            pendingSaveAction = block
            if (!legacyWritePermLauncher.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                pendingSaveAction = null
            }
        }
    }

    fun refreshRemote() {
        scope.launch {
            loading = true
            loadError = null
            val res = repo.fetchLatest()
            if (res.config != null) {
                config = res.config
                source = res.source
                loadError = null
            } else {
                loadError = res.errorMessage ?: "load failed"
            }
            loading = false
        }
    }

    LaunchedEffect(Unit) {
        refreshRemote()
    }

    Scaffold(
        containerColor = pageSurface(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0.dp)
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
        ) {
            BackBar(title = stringResource(R.string.s186), onBack = onBack)
            HeaderBlock(
                eyebrow = stringResource(R.string.donate_eyebrow),
                title = stringResource(R.string.donate_title),
                statusBarPadding = false
            )

            // 1. 顶部作者寄语卡
            TonalSurfaceCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    IconBadge(
                        icon = Icons.Outlined.VolunteerActivism,
                        containerColor = CoralSoft,
                        contentColor = Coral
                    )
                    Text(
                        text = stringResource(R.string.donate_message_title),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Spacer(Modifier.height(10.dp))
                val msg = config?.authorMessage?.takeIf { it.isNotBlank() }
                    ?: stringResource(R.string.donate_default_message)
                Text(
                    text = msg,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
                )
            }

            // 2. 中间微信 / 支付宝切换二维码卡
            val activeCfg = config
            val channels = buildChannels(
                cfg = activeCfg,
                wechatLabel = stringResource(R.string.donate_channel_wechat),
                alipayLabel = stringResource(R.string.donate_channel_alipay)
            )
            if (selectedTab !in channels.indices) selectedTab = 0

            TonalSurfaceCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        IconBadge(
                            icon = Icons.Outlined.QrCode2,
                            containerColor = IndigoSoft,
                            contentColor = Indigo
                        )
                        Text(
                            text = stringResource(R.string.donate_qr_title),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(
                        onClick = { if (!loading) refreshRemote() },
                        modifier = Modifier.size(34.dp)
                    ) {
                        if (loading && activeCfg != null) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Indigo
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Refresh,
                                contentDescription = stringResource(R.string.donate_refresh),
                                tint = Indigo,
                                modifier = Modifier.size(McIcon.Item)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                when {
                    activeCfg == null && loading -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(color = Indigo, strokeWidth = 2.5.dp)
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = stringResource(R.string.donate_loading),
                                color = Muted,
                                fontSize = 12.sp
                            )
                        }
                    }

                    activeCfg == null -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = stringResource(R.string.donate_load_failed),
                                color = Coral,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center
                            )
                            if (!loadError.isNullOrBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = loadError.orEmpty(),
                                    color = Muted,
                                    fontSize = 11.sp,
                                    textAlign = TextAlign.Center
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = { refreshRemote() },
                                colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                                shape = McShape.Chip
                            ) {
                                Text(stringResource(R.string.donate_retry), color = Color.White, fontSize = 12.sp)
                            }
                        }
                    }

                    !activeCfg.enabled || channels.isEmpty() -> {
                        Text(
                            text = stringResource(R.string.donate_paused),
                            color = Muted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 12.dp)
                        )
                    }

                    else -> {
                        if (channels.size > 1) {
                            SegmentedTabs(
                                options = channels.map { it.label },
                                selectedIndex = selectedTab,
                                dots = channels.map { it.dotColor },
                                onSelect = { selectedTab = it }
                            )
                            Spacer(Modifier.height(16.dp))
                        }

                        val currentChannel = channels[selectedTab]
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = Color.White,
                                border = BorderStroke(1.dp, Line),
                                shadowElevation = 1.dp
                            ) {
                                QrCodeImage(
                                    content = currentChannel.url,
                                    size = 216.dp,
                                    padding = 14.dp
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = when (currentChannel.kind) {
                                    DonateChannelKind.WECHAT -> stringResource(R.string.donate_scan_wechat)
                                    DonateChannelKind.ALIPAY -> stringResource(R.string.donate_scan_alipay)
                                },
                                color = Muted,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(14.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        runWithGalleryWritePermission {
                                            scope.launch {
                                                val ok = saveQrCodeToGallery(
                                                    context = context,
                                                    content = currentChannel.url,
                                                    prefix = if (currentChannel.kind == DonateChannelKind.WECHAT) "wechat" else "alipay"
                                                )
                                                snackbarHostState.showSnackbar(if (ok) savedOkMsg else savedFailMsg)
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, Line),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        Icons.Outlined.Download,
                                        contentDescription = null,
                                        tint = Indigo,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = stringResource(R.string.donate_save_qr),
                                        color = Indigo,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }

                                Button(
                                    onClick = {
                                        when (currentChannel.kind) {
                                            DonateChannelKind.ALIPAY -> {
                                                val launched = openAlipayDonate(context, currentChannel.url)
                                                if (!launched) {
                                                    scope.launch { snackbarHostState.showSnackbar(alipayMissingMsg) }
                                                }
                                            }
                                            DonateChannelKind.WECHAT -> {
                                                scope.launch {
                                                    saveQrCodeToGallery(context, currentChannel.url, "wechat")
                                                    val launched = openWechatApp(context)
                                                    if (!launched) {
                                                        snackbarHostState.showSnackbar(wechatMissingMsg)
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                                    shape = RoundedCornerShape(14.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .weight(1.25f)
                                        .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, RoundedCornerShape(14.dp))
                                ) {
                                    Icon(
                                        Icons.Outlined.OpenInNew,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = when (currentChannel.kind) {
                                            DonateChannelKind.ALIPAY -> stringResource(R.string.donate_open_alipay)
                                            DonateChannelKind.WECHAT -> stringResource(R.string.donate_save_and_open_wechat)
                                        },
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(14.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(FieldGray)
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            val sourceText = when (source) {
                                DonateConfigSource.CLOUDFLARE_PRIMARY -> stringResource(R.string.donate_source_cf)
                                DonateConfigSource.GITHUB_FALLBACK -> stringResource(R.string.donate_source_github)
                                DonateConfigSource.LOCAL_CACHE -> stringResource(R.string.donate_source_cache)
                                null -> stringResource(R.string.donate_source_cache)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when (source) {
                                                DonateConfigSource.CLOUDFLARE_PRIMARY -> Mint
                                                DonateConfigSource.GITHUB_FALLBACK -> Indigo
                                                else -> Muted
                                            }
                                        )
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(sourceText, color = Muted, fontSize = 11.sp)
                            }
                            Text(
                                text = stringResource(R.string.donate_version_label, activeCfg.version),
                                color = Muted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }

            // 3. 底部免费支持与自愿声明
            TonalSurfaceCard {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    IconBadge(
                        icon = Icons.Outlined.FavoriteBorder,
                        containerColor = MintSoft,
                        contentColor = Mint
                    )
                    Text(
                        text = stringResource(R.string.donate_free_title),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.donate_free_desc),
                    color = Muted,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { openExternalUrl(context, GITHUB_REPO_URL) },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, Line),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            Icons.Outlined.StarOutline,
                            contentDescription = null,
                            tint = Indigo,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = stringResource(R.string.donate_star_github),
                            color = Indigo,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                    OutlinedButton(
                        onClick = { showQqDialog = true },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, Line),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_qq_penguin),
                            contentDescription = null,
                            tint = Indigo,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = stringResource(R.string.donate_join_qq),
                            color = Indigo,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }

            Text(
                text = stringResource(R.string.donate_voluntary_note),
                color = Muted,
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = McSpacing.Page, vertical = 14.dp)
            )
            Spacer(Modifier.height(16.dp))
        }
    }

    if (showQqDialog) {
        QqGroupDialog(onDismiss = { showQqDialog = false })
    }
}

private fun buildChannels(
    cfg: DonateConfig?,
    wechatLabel: String,
    alipayLabel: String
): List<DonateChannelItem> {
    if (cfg == null) return emptyList()
    val list = mutableListOf<DonateChannelItem>()
    if (cfg.wechat.enabled && cfg.wechat.url.isNotBlank()) {
        list += DonateChannelItem(DonateChannelKind.WECHAT, wechatLabel, cfg.wechat.url, WECHAT_GREEN)
    }
    if (cfg.alipay.enabled && cfg.alipay.url.isNotBlank()) {
        list += DonateChannelItem(DonateChannelKind.ALIPAY, alipayLabel, cfg.alipay.url, ALIPAY_BLUE)
    }
    return list
}

private fun openExternalUrl(context: Context, url: String): Boolean {
    return try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (_: Exception) {
        false
    }
}

private fun openAlipayDonate(context: Context, qrUrl: String): Boolean {
    val schemeUri = Uri.parse("alipays://platformapi/startapp?saId=10000007&qrcode=${Uri.encode(qrUrl)}")
    val launchedScheme = try {
        context.startActivity(Intent(Intent.ACTION_VIEW, schemeUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: Exception) {
        false
    }
    if (launchedScheme) return true
    return openExternalUrl(context, qrUrl)
}

private fun openWechatApp(context: Context): Boolean {
    val launchIntent = context.packageManager.getLaunchIntentForPackage("com.tencent.mm")
    if (launchIntent != null) {
        return try {
            context.startActivity(launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: Exception) {
            false
        }
    }
    return openExternalUrl(context, "weixin://")
}

private suspend fun saveQrCodeToGallery(
    context: Context,
    content: String,
    prefix: String
): Boolean = withContext(Dispatchers.IO) {
    val bmp = encodeQrBitmap(content, sizePx = 960) ?: return@withContext false
    val fileName = "minexa_${prefix}_${System.currentTimeMillis()}.png"
    return@withContext runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Mineoxa")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@runCatching false
            val wrote = resolver.openOutputStream(uri)?.use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            } ?: false
            if (!wrote) {
                resolver.delete(uri, null, null)
                return@runCatching false
            }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            true
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                "Mineoxa"
            )
            dir.mkdirs()
            val target = File(dir, fileName)
            FileOutputStream(target).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf("image/png"), null)
            true
        }
    }.getOrDefault(false)
}
