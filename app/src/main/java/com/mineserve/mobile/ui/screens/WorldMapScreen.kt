package com.mineserve.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AddLocationAlt
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Navigation
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.server.worldmap.MapLayerMode
import com.mineserve.mobile.server.worldmap.MapWaypoint
import com.mineserve.mobile.server.worldmap.PlayerMarker
import com.mineserve.mobile.server.worldmap.WaypointKind
import com.mineserve.mobile.server.worldmap.WorldDimension
import com.mineserve.mobile.server.worldmap.WorldMapLogic
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.theme.Amber
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.Muted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

private data class SelectedMapSpot(
    val title: String,
    val subtitle: String,
    val x: Int,
    val y: Int,
    val z: Int,
    val waypoint: MapWaypoint? = null
)

/**
 * 原生全屏服务器世界地图浏览器（零插件离线直读 + 开服实时联动 + 全版本路标同步）。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WorldMapScreen(
    vm: McViewModel,
    worldName: String,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val uiState by vm.worldMapState.collectAsState()
    val serverState by vm.serverState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    // 视口变换状态：centerX/centerZ 为屏幕中心对应的世界方块坐标，scale 为像素/方块
    var centerX by remember(worldName) { mutableFloatStateOf(0f) }
    var centerZ by remember(worldName) { mutableFloatStateOf(0f) }
    var scale by remember(worldName) { mutableFloatStateOf(0.85f) }
    var centeredOnce by remember(worldName) { mutableStateOf(false) }

    var selectedSpot by remember { mutableStateOf<SelectedMapSpot?>(null) }
    var showLayersSheet by remember { mutableStateOf(false) }
    var showWaypointsSheet by remember { mutableStateOf(false) }
    var showTimePanel by remember { mutableStateOf(false) }
    var showChatBar by remember { mutableStateOf(false) }
    var chatInput by remember { mutableStateOf("") }

    var waypointDialogSpot by remember { mutableStateOf<SelectedMapSpot?>(null) }
    var teleportTargetSpot by remember { mutableStateOf<SelectedMapSpot?>(null) }
    var syncWaypointDialog by remember { mutableStateOf<MapWaypoint?>(null) }
    var showClearCacheConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(worldName) {
        vm.openWorldMap(worldName)
    }
    DisposableEffect(Unit) {
        onDispose { vm.cancelWorldMapRendering() }
    }
    LaunchedEffect(uiState.spawnX, uiState.spawnZ, uiState.dimension) {
        if (!centeredOnce) {
            centerX = uiState.spawnX.toFloat()
            centerZ = uiState.spawnZ.toFloat()
            centeredOnce = true
        }
    }
    LaunchedEffect(Unit) {
        vm.messageFlow.collectLatest { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        vm.errorFlow.collectLatest { snackbarHostState.showSnackbar(it) }
    }

    val dimWaypoints = remember(uiState.waypoints, uiState.dimension) {
        uiState.waypoints.filter { it.dimension == uiState.dimension }
    }
    val dimPlayers = remember(uiState.players, uiState.dimension) {
        uiState.players.filter { it.dimension == uiState.dimension }
    }
    val dimDeaths = remember(uiState.deaths, uiState.dimension) {
        uiState.deaths.filter { it.dimension == uiState.dimension }
    }

    Scaffold(
        containerColor = Color(0xFF0E1117),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0.dp)
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // 1) 全屏交互地图画布
            if (uiState.unsupportedReason != null || (uiState.errorMessage != null && uiState.tiles.isEmpty())) {
                MapEmptyOrErrorState(
                    title = if (uiState.unsupportedReason != null) "暂不支持该存档格式" else "暂无可绘制的世界地图",
                    body = uiState.unsupportedReason ?: uiState.errorMessage.orEmpty(),
                    onRetry = if (uiState.unsupportedReason == null) { { vm.refreshWorldMap(forceRedraw = false) } } else null
                )
            } else {
                WorldMapCanvas(
                    tiles = uiState.tiles,
                    centerX = centerX,
                    centerZ = centerZ,
                    scale = scale,
                    spawnX = uiState.spawnX,
                    spawnZ = uiState.spawnZ,
                    showSpawn = uiState.dimension == WorldDimension.Overworld,
                    waypoints = dimWaypoints,
                    players = dimPlayers,
                    deaths = dimDeaths,
                    selectedSpot = selectedSpot,
                    onTransform = { panDelta, zoomFactor ->
                        val nextScale = (scale * zoomFactor).coerceIn(0.12f, 12f)
                        centerX -= panDelta.x / nextScale
                        centerZ -= panDelta.y / nextScale
                        scale = nextScale
                    },
                    onTapWorld = { wx, wz ->
                        // 优先命中附近路标
                        val hitRadius = (24f / scale).coerceAtLeast(8f)
                        val hitWp = dimWaypoints.minByOrNull { hypot((it.x - wx).toDouble(), (it.z - wz).toDouble()) }
                            ?.takeIf { hypot((it.x - wx).toDouble(), (it.z - wz).toDouble()) <= hitRadius }
                        if (hitWp != null) {
                            selectedSpot = SelectedMapSpot(
                                title = "${hitWp.kind.emoji} ${hitWp.name}",
                                subtitle = hitWp.kind.label,
                                x = hitWp.x,
                                y = hitWp.y ?: vm.lookupWorldMapSafeY(hitWp.x, hitWp.z),
                                z = hitWp.z,
                                waypoint = hitWp
                            )
                        } else {
                            val bx = wx.roundToInt()
                            val bz = wz.roundToInt()
                            val safeY = vm.lookupWorldMapSafeY(bx, bz)
                            selectedSpot = SelectedMapSpot(
                                title = "地图选点",
                                subtitle = uiState.dimension.displayName,
                                x = bx,
                                y = safeY,
                                z = bz
                            )
                        }
                    }
                )
            }

            // 2) 顶部浮动胶囊栏（返回、维度切换、时间与天气）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = onBack,
                    shape = CircleShape,
                    color = Color(0xCC161B26),
                    border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.14f))
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "返回",
                        tint = Color.White,
                        modifier = Modifier
                            .padding(10.dp)
                            .size(20.dp)
                    )
                }

                Spacer(Modifier.weight(1f))

                // 维度胶囊
                if (uiState.availableDimensions.size > 1) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0xCC161B26),
                        border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.14f))
                    ) {
                        Row(
                            modifier = Modifier.padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            uiState.availableDimensions.forEach { dim ->
                                val active = dim == uiState.dimension
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(if (active) Indigo else Color.Transparent)
                                        .clickable {
                                            selectedSpot = null
                                            centeredOnce = false
                                            vm.switchWorldMapDimension(dim)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = dim.displayName,
                                        color = Color.White,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                }

                // 时间/天气胶囊
                Surface(
                    onClick = { showTimePanel = !showTimePanel },
                    shape = CircleShape,
                    color = Color(0xCC161B26),
                    border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.14f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WbSunny,
                            contentDescription = "时间与天气",
                            tint = if (uiState.isThundering) Coral else if (uiState.isRaining) Color(0xFF60A5FA) else Amber,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = WorldMapLogic.formatMcDayTime(uiState.dayTime),
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            // 3) 底部浮动面板区（时间表盘 / 聊天条 / Spot 卡片 / 主状态卡）
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (showTimePanel) {
                    SkyTimeWeatherCard(
                        dayTime = uiState.dayTime,
                        isRunning = serverState.isRunning,
                        isRaining = uiState.isRaining,
                        isThundering = uiState.isThundering,
                        onSetTime = { vm.setWorldMapTime(it) },
                        onSetWeather = { vm.setWorldMapWeather(it) },
                        onClose = { showTimePanel = false }
                    )
                }

                if (showChatBar) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, Line)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = chatInput,
                                onValueChange = { chatInput = it },
                                placeholder = { Text("向全服玩家发消息…", fontSize = 13.sp) },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(6.dp))
                            IconButton(
                                onClick = {
                                    vm.sendWorldMapChat(chatInput)
                                    chatInput = ""
                                    showChatBar = false
                                }
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.Send, "发送", tint = Indigo)
                            }
                            IconButton(onClick = { showChatBar = false }) {
                                Icon(Icons.Outlined.Close, "关闭", tint = Muted)
                            }
                        }
                    }
                }

                val spot = selectedSpot
                if (spot != null) {
                    SelectedSpotCard(
                        spot = spot,
                        dimension = uiState.dimension,
                        isRunning = serverState.isRunning,
                        onCopy = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("mc_coords", "${spot.x} ${spot.y} ${spot.z}"))
                            scope.launch { snackbarHostState.showSnackbar("已复制坐标：${spot.x} ${spot.y} ${spot.z}") }
                        },
                        onAddOrEditWaypoint = { waypointDialogSpot = spot },
                        onTeleport = { teleportTargetSpot = spot },
                        onSyncInGame = spot.waypoint?.let { wp -> { syncWaypointDialog = wp } },
                        onClose = { selectedSpot = null }
                    )
                } else {
                    MainMapStatusCard(
                        worldName = uiState.worldName.ifBlank { worldName },
                        exploredText = if (uiState.exploredWidthBlocks > 0) {
                            "${uiState.exploredWidthBlocks} × ${uiState.exploredHeightBlocks} 格 · ${uiState.layerMode.displayName}"
                        } else {
                            uiState.layerMode.displayName
                        },
                        prunableHint = if (uiState.layerMode == MapLayerMode.ChunkActivity && uiState.prunableChunksEstimate > 0) {
                            "发现约 ${uiState.prunableChunksEstimate} 个低停留废区块（红色）"
                        } else null,
                        isRendering = uiState.isRendering,
                        rendered = uiState.renderedRegions,
                        total = uiState.totalRegions,
                        players = dimPlayers,
                        onLocateHome = {
                            val home = dimWaypoints.firstOrNull { it.isHome }
                            centerX = (home?.x ?: uiState.spawnX).toFloat()
                            centerZ = (home?.z ?: uiState.spawnZ).toFloat()
                        },
                        onOpenWaypoints = { showWaypointsSheet = true },
                        onOpenLayers = { showLayersSheet = true },
                        onRefresh = { vm.refreshWorldMap(forceRedraw = false) },
                        onToggleChat = { showChatBar = !showChatBar },
                        onFocusPlayer = { p ->
                            centerX = p.x.toFloat()
                            centerZ = p.z.toFloat()
                            selectedSpot = SelectedMapSpot(
                                title = "玩家：${p.name}",
                                subtitle = if (p.isOnline) "在线" else "上次离线位置",
                                x = p.x.roundToInt(),
                                y = p.y.roundToInt(),
                                z = p.z.roundToInt()
                            )
                        }
                    )
                }
            }
        }
    }

    // ── 图层与缓存 BottomSheet ──────────────────────────────────
    if (showLayersSheet) {
        ModalBottomSheet(onDismissRequest = { showLayersSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("地图图层与缓存", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MapLayerMode.entries.forEach { mode ->
                        FilterChip(
                            selected = uiState.layerMode == mode,
                            onClick = { vm.switchWorldMapLayer(mode) },
                            label = { Text(mode.displayName) }
                        )
                    }
                }
                if (uiState.layerMode == MapLayerMode.ChunkActivity) {
                    Text(
                        text = "图例：红色 = 低停留可清理废区块（≤10秒） · 琥珀 = 路过区块 · 蓝 = 常规探索 · 绿 = 高活跃基地。可在「世界管理 → 区块优化」一键瘦身。",
                        fontSize = 12.sp,
                        color = Muted,
                        lineHeight = 17.sp
                    )
                }
                HorizontalDivider(color = Line.copy(alpha = 0.6f))
                Text(
                    text = "已缓存 ${uiState.cacheInfo.cachedRegions} 个区域，占用 ${formatCacheSize(uiState.cacheInfo.totalBytes)}",
                    fontSize = 12.5.sp,
                    color = Muted
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = {
                            showLayersSheet = false
                            vm.refreshWorldMap(forceRedraw = true)
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("全量重绘") }
                    OutlinedButton(
                        onClick = {
                            showLayersSheet = false
                            showClearCacheConfirm = true
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("清理缓存", color = Coral) }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }

    // ── 路标列表 BottomSheet ───────────────────────────────────
    if (showWaypointsSheet) {
        ModalBottomSheet(onDismissRequest = { showWaypointsSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("路标管理（${uiState.dimension.displayName}）", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(
                            text = "游戏内同步：${uiState.waypointCapabilities.summaryLabel}",
                            fontSize = 11.5.sp,
                            color = Indigo
                        )
                    }
                    TextButton(
                        onClick = {
                            showWaypointsSheet = false
                            val cx = centerX.roundToInt()
                            val cz = centerZ.roundToInt()
                            waypointDialogSpot = SelectedMapSpot(
                                title = "新建路标",
                                subtitle = uiState.dimension.displayName,
                                x = cx,
                                y = vm.lookupWorldMapSafeY(cx, cz),
                                z = cz
                            )
                        }
                    ) { Text("+ 新建") }
                }

                if (dimWaypoints.isEmpty()) {
                    Text(
                        text = "暂无路标。点击地图任意位置即可快速添加路标，并可同步到所有版本的 Minecraft 游戏内。",
                        fontSize = 13.sp,
                        color = Muted,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    dimWaypoints.forEach { wp ->
                        Surface(
                            onClick = {
                                showWaypointsSheet = false
                                centerX = wp.x.toFloat()
                                centerZ = wp.z.toFloat()
                                selectedSpot = SelectedMapSpot(
                                    title = "${wp.kind.emoji} ${wp.name}",
                                    subtitle = wp.kind.label,
                                    x = wp.x,
                                    y = wp.y ?: vm.lookupWorldMapSafeY(wp.x, wp.z),
                                    z = wp.z,
                                    waypoint = wp
                                )
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            border = BorderStroke(0.8.dp, Line),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(wp.kind.emoji, fontSize = 20.sp)
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (wp.isHome) "${wp.name}（基地）" else wp.name,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "X:${wp.x}  Y:${wp.y ?: "~"}  Z:${wp.z}",
                                        fontSize = 12.sp,
                                        color = Muted
                                    )
                                }
                                IconButton(onClick = { syncWaypointDialog = wp }) {
                                    Icon(Icons.Outlined.Navigation, "同步到游戏", tint = Indigo, modifier = Modifier.size(19.dp))
                                }
                                IconButton(onClick = { vm.deleteWorldMapWaypoint(wp.id) }) {
                                    Icon(Icons.Outlined.DeleteOutline, "删除", tint = Coral, modifier = Modifier.size(19.dp))
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }

    // ── 添加/编辑路标弹窗 ──────────────────────────────────────
    waypointDialogSpot?.let { spot ->
        val existing = spot.waypoint
        var wpName by remember(spot) { mutableStateOf(existing?.name.orEmpty()) }
        var wpX by remember(spot) { mutableStateOf(spot.x.toString()) }
        var wpZ by remember(spot) { mutableStateOf(spot.z.toString()) }
        var wpKind by remember(spot) { mutableStateOf(existing?.kind ?: WaypointKind.Place) }
        var isHome by remember(spot) { mutableStateOf(existing?.isHome ?: false) }

        AppDialog(
            onDismissRequest = { waypointDialogSpot = null },
            title = { Text(if (existing != null) "编辑路标" else "添加路标") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = wpName,
                        onValueChange = { wpName = it },
                        label = { Text("路标名称") },
                        placeholder = { Text("例如：主基地 / 僵尸刷怪塔") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = wpX,
                            onValueChange = { wpX = it },
                            label = { Text("X") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = wpZ,
                            onValueChange = { wpZ = it },
                            label = { Text("Z") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        WaypointKind.entries.forEach { k ->
                            FilterChip(
                                selected = wpKind == k,
                                onClick = {
                                    wpKind = k
                                    isHome = k == WaypointKind.Home
                                },
                                label = { Text("${k.emoji} ${k.label}", fontSize = 11.5.sp) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val px = wpX.trim().toIntOrNull() ?: spot.x
                        val pz = wpZ.trim().toIntOrNull() ?: spot.z
                        vm.saveWorldMapWaypoint(
                            name = wpName,
                            x = px,
                            y = spot.y,
                            z = pz,
                            kind = wpKind,
                            isHome = isHome,
                            editId = existing?.id
                        )
                        waypointDialogSpot = null
                        selectedSpot = null
                    }
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { waypointDialogSpot = null }) { Text("取消") }
            }
        )
    }

    // ── 安全传送玩家弹窗 ───────────────────────────────────────
    teleportTargetSpot?.let { spot ->
        var targetPlayer by remember(spot) { mutableStateOf(dimPlayers.firstOrNull()?.name ?: "@a") }
        AppDialog(
            onDismissRequest = { teleportTargetSpot = null },
            title = { Text("安全传送玩家") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "目标：${uiState.dimension.displayName} X:${spot.x} Y:${spot.y} Z:${spot.z}（已按地表高度自动计算安全落脚点）",
                        fontSize = 12.5.sp,
                        color = Muted
                    )
                    OutlinedTextField(
                        value = targetPlayer,
                        onValueChange = { targetPlayer = it },
                        label = { Text("玩家名（或 @a / @p）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (dimPlayers.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            dimPlayers.forEach { p ->
                                FilterChip(
                                    selected = targetPlayer == p.name,
                                    onClick = { targetPlayer = p.name },
                                    label = { Text(p.name, fontSize = 12.sp) }
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        vm.teleportPlayerOnWorldMap(targetPlayer.trim().ifBlank { "@p" }, spot.x, spot.z)
                        teleportTargetSpot = null
                    }
                ) { Text("确认传送") }
            },
            dismissButton = {
                TextButton(onClick = { teleportTargetSpot = null }) { Text("取消") }
            }
        )
    }

    // ── 全版本游戏内路标同步弹窗（1.13 ~ 26.1+ 自适应） ────────
    syncWaypointDialog?.let { wp ->
        val caps = uiState.waypointCapabilities
        var targetPlayer by remember(wp) { mutableStateOf(dimPlayers.firstOrNull()?.name ?: "@a") }
        AppDialog(
            onDismissRequest = { syncWaypointDialog = null },
            title = { Text("同步路标到游戏内") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "当前服务端版本 ${caps.mcVersion} · ${caps.summaryLabel}",
                        fontSize = 12.sp,
                        color = Indigo,
                        fontWeight = FontWeight.Medium
                    )
                    OutlinedTextField(
                        value = targetPlayer,
                        onValueChange = { targetPlayer = it },
                        label = { Text("目标玩家（默认 @a 全服）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            vm.broadcastWorldMapWaypointCard(wp, targetPlayer.trim().ifBlank { "@a" })
                            syncWaypointDialog = null
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("发送彩色坐标卡（全版本 · 点击可传送）") }

                    val matchedPlayer = dimPlayers.firstOrNull { it.name.equals(targetPlayer.trim(), ignoreCase = true) }
                        ?: dimPlayers.firstOrNull()
                    if (matchedPlayer != null) {
                        OutlinedButton(
                            onClick = {
                                vm.guidePlayerToWorldMapWaypoint(matchedPlayer, wp)
                                syncWaypointDialog = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("发送 ActionBar 方向与距离指引（全版本）") }
                    }

                    if (caps.supportsLodestoneCompass) {
                        OutlinedButton(
                            onClick = {
                                vm.giveWorldMapLodestoneCompass(targetPlayer.trim().ifBlank { "@p" }, wp)
                                syncWaypointDialog = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("发放指向该路标的磁石指南针（1.16+）") }
                    }

                    if (caps.supportsLocatorBar) {
                        OutlinedButton(
                            onClick = {
                                vm.syncWorldMapLocatorBar(wp)
                                syncWaypointDialog = null
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("添加到游戏内定位栏（1.21.6+ 原生）") }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { syncWaypointDialog = null }) { Text("关闭") }
            }
        )
    }

    // ── 清理瓦片缓存二次确认 ───────────────────────────────────
    if (showClearCacheConfirm) {
        AppDialog(
            onDismissRequest = { showClearCacheConfirm = false },
            title = { Text("清理地图瓦片缓存？") },
            text = { Text("仅删除本机渲染生成的地图图片缓存（${formatCacheSize(uiState.cacheInfo.totalBytes)}），绝不会触碰你的 Minecraft 世界存档。清理后将立即重新绘制。") },
            confirmButton = {
                Button(
                    onClick = {
                        showClearCacheConfirm = false
                        vm.clearWorldMapCacheAndRedraw()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = Coral)
                ) { Text("确认清理") }
            },
            dismissButton = {
                TextButton(onClick = { showClearCacheConfirm = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun WorldMapCanvas(
    tiles: Map<com.mineserve.mobile.server.worldmap.RegionCoord, Bitmap>,
    centerX: Float,
    centerZ: Float,
    scale: Float,
    spawnX: Int,
    spawnZ: Int,
    showSpawn: Boolean,
    waypoints: List<MapWaypoint>,
    players: List<PlayerMarker>,
    deaths: List<com.mineserve.mobile.server.worldmap.DeathMarker>,
    selectedSpot: SelectedMapSpot?,
    onTransform: (pan: Offset, zoom: Float) -> Unit,
    onTapWorld: (Float, Float) -> Unit
) {
    var canvasWidth by remember { mutableFloatStateOf(1f) }
    var canvasHeight by remember { mutableFloatStateOf(1f) }

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    onTransform(pan, zoom)
                }
            }
            .pointerInput(centerX, centerZ, scale) {
                detectTapGestures { offset ->
                    val wx = centerX + (offset.x - canvasWidth / 2f) / scale
                    val wz = centerZ + (offset.y - canvasHeight / 2f) / scale
                    onTapWorld(wx, wz)
                }
            }
    ) {
        canvasWidth = size.width
        canvasHeight = size.height
        val halfW = size.width / 2f
        val halfH = size.height / 2f

        fun worldToScreen(wx: Float, wz: Float): Offset =
            Offset(halfW + (wx - centerX) * scale, halfH + (wz - centerZ) * scale)

        // 绘制视口内区域瓦片
        val tilePx = (512f * scale).roundToInt().coerceAtLeast(1)
        tiles.forEach { (coord, bmp) ->
            val tl = worldToScreen(coord.minBlockX.toFloat(), coord.minBlockZ.toFloat())
            if (tl.x + tilePx < 0f || tl.x > size.width || tl.y + tilePx < 0f || tl.y > size.height) {
                return@forEach
            }
            drawImage(
                image = bmp.asImageBitmap(),
                dstOffset = IntOffset(tl.x.roundToInt(), tl.y.roundToInt()),
                dstSize = IntSize(tilePx + 1, tilePx + 1),
                filterQuality = if (scale >= 2f) FilterQuality.None else FilterQuality.Low
            )
        }

        // 出生点标记
        if (showSpawn) {
            val sp = worldToScreen(spawnX.toFloat(), spawnZ.toFloat())
            drawCircle(Color(0xFF22C55E), radius = 10f, center = sp)
            drawCircle(Color.White, radius = 10f, center = sp, style = Stroke(width = 3f))
        }

        // 死亡点标记（红叉圆点）
        deaths.forEach { d ->
            val dp = worldToScreen(d.x.toFloat(), d.z.toFloat())
            drawCircle(Color(0xFFEF4444), radius = 8f, center = dp)
            drawCircle(Color.White, radius = 8f, center = dp, style = Stroke(width = 2.5f))
        }

        // 路标标记
        waypoints.forEach { wp ->
            val p = worldToScreen(wp.x.toFloat(), wp.z.toFloat())
            val col = Color(0xFF000000L or (wp.colorHex and 0xFFFFFF))
            drawCircle(col, radius = if (wp.isHome) 12f else 9.5f, center = p)
            drawCircle(Color.White, radius = if (wp.isHome) 12f else 9.5f, center = p, style = Stroke(width = 3f))
        }

        // 玩家标记
        players.forEach { pl ->
            val p = worldToScreen(pl.x.toFloat(), pl.z.toFloat())
            drawCircle(if (pl.isOnline) Color(0xFF38BDF8) else Color(0xFF94A3B8), radius = 10f, center = p)
            drawCircle(Color.White, radius = 10f, center = p, style = Stroke(width = 3f))
        }

        // 当前点击选点十字准星
        if (selectedSpot != null) {
            val sp = worldToScreen(selectedSpot.x.toFloat(), selectedSpot.z.toFloat())
            drawCircle(Color(0x554F46E5), radius = 22f, center = sp)
            drawCircle(Color.White, radius = 14f, center = sp, style = Stroke(width = 3f))
        }
    }
}

@Composable
private fun MainMapStatusCard(
    worldName: String,
    exploredText: String,
    prunableHint: String?,
    isRendering: Boolean,
    rendered: Int,
    total: Int,
    players: List<PlayerMarker>,
    onLocateHome: () -> Unit,
    onOpenWaypoints: () -> Unit,
    onOpenLayers: () -> Unit,
    onRefresh: () -> Unit,
    onToggleChat: () -> Unit,
    onFocusPlayer: (PlayerMarker) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(worldName, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(exploredText, fontSize = 12.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (prunableHint != null) {
                        Text(prunableHint, fontSize = 11.5.sp, color = Coral, fontWeight = FontWeight.Medium)
                    }
                }
                IconButton(onClick = onLocateHome, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Outlined.MyLocation, "回到出生点/基地", modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onOpenWaypoints, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Outlined.Flag, "路标", modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onOpenLayers, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Outlined.Layers, "图层与缓存", modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = onToggleChat, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Outlined.ChatBubbleOutline, "快捷聊天", modifier = Modifier.size(19.dp))
                }
                IconButton(onClick = onRefresh, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Outlined.Refresh, "刷新地图", modifier = Modifier.size(20.dp))
                }
            }

            if (isRendering && total > 0) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { (rendered.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape),
                    color = Indigo
                )
            }

            if (players.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    players.forEach { p ->
                        Surface(
                            onClick = { onFocusPlayer(p) },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
                            border = BorderStroke(0.8.dp, Line)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(if (p.isOnline) Mint else Muted)
                                )
                                Text(p.name, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectedSpotCard(
    spot: SelectedMapSpot,
    dimension: WorldDimension,
    isRunning: Boolean,
    onCopy: () -> Unit,
    onAddOrEditWaypoint: () -> Unit,
    onTeleport: () -> Unit,
    onSyncInGame: (() -> Unit)?,
    onClose: () -> Unit
) {
    val portalCoords = remember(dimension, spot.x, spot.z) {
        WorldMapLogic.convertPortalCoords(dimension, spot.x, spot.z)
    }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        border = BorderStroke(1.dp, Indigo.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(spot.title, fontSize = 15.5.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = "X ${spot.x}  Y ${spot.y}  Z ${spot.z}" + (portalCoords?.let {
                            "  ·  ${it.first.displayName} (${it.second.first}, ${it.second.second})"
                        }.orEmpty()),
                        fontSize = 12.sp,
                        color = Muted
                    )
                }
                IconButton(onClick = onCopy, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.ContentCopy, "复制坐标", modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onClose, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Outlined.Close, "关闭", modifier = Modifier.size(18.dp))
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = onAddOrEditWaypoint,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.AddLocationAlt, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (spot.waypoint != null) "编辑路标" else "加路标", fontSize = 12.sp)
                }
                if (onSyncInGame != null) {
                    OutlinedButton(
                        onClick = onSyncInGame,
                        enabled = isRunning,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Outlined.Navigation, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("同步游戏", fontSize = 12.sp)
                    }
                }
                Button(
                    onClick = onTeleport,
                    enabled = isRunning,
                    colors = ButtonDefaults.buttonColors(containerColor = Indigo),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Outlined.Explore, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("安全传送", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun SkyTimeWeatherCard(
    dayTime: Long,
    isRunning: Boolean,
    isRaining: Boolean,
    isThundering: Boolean,
    onSetTime: (Long) -> Unit,
    onSetWeather: (String) -> Unit,
    onClose: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        border = BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("时间与天气直控", fontSize = 14.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(WorldMapLogic.formatMcDayTime(dayTime), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Indigo)
                IconButton(onClick = onClose, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Outlined.Close, "关闭", modifier = Modifier.size(18.dp))
                }
            }

            // 简约环形昼夜表盘指示器
            val dialRingColor = Indigo.copy(alpha = 0.45f)
            val dialSunColor = Amber
            Canvas(modifier = Modifier.size(84.dp)) {
                val r = size.minDimension / 2f - 8f
                val c = Offset(size.width / 2f, size.height / 2f)
                drawCircle(Color(0xFF1E293B), radius = r, center = c)
                drawCircle(dialRingColor, radius = r, center = c, style = Stroke(width = 6f))
                val angleRad = ((dayTime % 24000L) / 24000.0 * 2.0 * PI) - PI / 2.0
                val dot = Offset(
                    c.x + (cos(angleRad) * r).toFloat(),
                    c.y + (sin(angleRad) * r).toFloat()
                )
                val isNight = (dayTime % 24000L) >= 13000L
                drawCircle(if (isNight) Color(0xFF93C5FD) else dialSunColor, radius = 9f, center = dot)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                listOf("黎明" to 0L, "正午" to 6000L, "黄昏" to 12000L, "午夜" to 18000L).forEach { (label, ticks) ->
                    OutlinedButton(
                        onClick = { onSetTime(ticks) },
                        enabled = isRunning,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text(label, fontSize = 11.5.sp) }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                listOf(
                    Triple("clear", "晴天", !isRaining && !isThundering),
                    Triple("rain", "雨天", isRaining && !isThundering),
                    Triple("thunder", "雷暴", isThundering)
                ).forEach { (cmd, label, active) ->
                    FilterChip(
                        selected = active,
                        enabled = isRunning,
                        onClick = { onSetWeather(cmd) },
                        label = { Text(label, fontSize = 12.sp) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            if (!isRunning) {
                Text("启动服务器后即可实时修改时间与天气", fontSize = 11.5.sp, color = Muted)
            }
        }
    }
}

@Composable
private fun MapEmptyOrErrorState(
    title: String,
    body: String,
    onRetry: (() -> Unit)?
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Outlined.Home, null, tint = Indigo, modifier = Modifier.size(48.dp))
        Spacer(Modifier.height(14.dp))
        Text(title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(body, color = Color(0xFF9AA4B2), fontSize = 13.sp, lineHeight = 19.sp)
        if (onRetry != null) {
            Spacer(Modifier.height(18.dp))
            Button(
                onClick = onRetry,
                colors = ButtonDefaults.buttonColors(containerColor = Indigo)
            ) { Text("重试加载") }
        }
    }
}

private fun formatCacheSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "${bytes / 1024L} KB"
    else -> "$bytes B"
}
