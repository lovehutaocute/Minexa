package com.mineserve.mobile.ui.screens

// 性能修改理由：资源订阅保持局部化，输入框使用本地编辑状态，并让概览内容避让输入法。
import android.content.res.Configuration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import com.mineserve.mobile.R

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import android.content.Intent
import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Construction
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.data.JavaRuntime
import com.mineserve.mobile.data.TunnelStatus
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.PhpVersion
import com.mineserve.mobile.data.ProotDistro
import com.mineserve.mobile.data.RuntimeKind
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.StartupPhase
import com.mineserve.mobile.data.StorageLocation
import com.mineserve.mobile.data.ServerState
import com.mineserve.mobile.data.isProotGuestRuntime
import com.mineserve.mobile.ui.AnimatedCardVisibility
import com.mineserve.mobile.ui.DebouncedTextField
import com.mineserve.mobile.ui.McSwitch
import com.mineserve.mobile.ui.HeaderBlock
import com.mineserve.mobile.ui.HeroBlock
import com.mineserve.mobile.ui.McCard
import com.mineserve.mobile.ui.pageSurface
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.SmoothProgressBar
import com.mineserve.mobile.ui.QqGroupDialog
import com.mineserve.mobile.ui.startupPhaseLabel
import com.mineserve.mobile.ui.preview.PreviewPane
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
import com.mineserve.mobile.ui.theme.FieldBg
import com.mineserve.mobile.ui.theme.FieldGray
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.ui.components.hasSkinTile
import com.mineserve.mobile.ui.components.skinSurface
import com.mineserve.mobile.ui.components.skinTileOverlay
import com.mineserve.mobile.ui.theme.LocalSkin
import com.mineserve.mobile.ui.theme.McIcon
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.MintSoft
import com.mineserve.mobile.ui.theme.Muted
import com.mineserve.mobile.ui.theme.pressScale
import com.mineserve.mobile.ui.theme.rememberTickHaptic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.mineserve.mobile.ui.components.skinButtonColors
import com.mineserve.mobile.ui.components.AppDialog

/**
 * 在线说明书站点（punycode 形式，避免部分系统解析中文域名失败）。
 */
private const val MANUAL_URL = "https://manual.xn--fjqu03a.top/"

/** 用系统浏览器打开外链；无可用浏览器时静默失败（与 QQ 群入口同一策略）。 */
private fun openUrl(context: android.content.Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: Exception) {
        // 无可用应用时静默
    }
}

/**
 * 概览页：完全对齐参考界面 hero + 安装步骤 + 核心选择 + 启停按钮
 * 插件与端口字段拆到对应 Tab，但概览页提供入口按钮（参考界面把插件/端口也放在首页）
 */
@Suppress("UNUSED_PARAMETER")
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    vm: McViewModel,
    onShowDownloadHelp: () -> Unit = {},
    onShowDiagnostics: () -> Unit,
    onEnvManager: (Int) -> Unit,
    onOpenPlayers: () -> Unit = {},
    onOpenAiAgent: () -> Unit = {}
) {
    val isBootstrapped by vm.isBootstrapped.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    var showStartSettings by remember { mutableStateOf(false) }
    // QQ 群弹窗（顶部企鹅图标触发）
    var showQqDialog by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val manualDesc = stringResource(R.string.manual_entry_desc)

    // 进入概览页及从系统设置/外部文件管理器切回前台时刷新一次配置，
    // 避免其它设备补授「所有文件访问」权限或外部修改 server.properties 后卡片仍不显示。
    DisposableEffect(lifecycleOwner, vm) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                vm.loadServerProperties()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 收集 errorFlow 和 messageFlow，显示 Snackbar
    LaunchedEffect(Unit) {
        vm.errorFlow.collectLatest { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }
    LaunchedEffect(Unit) {
        vm.messageFlow.collectLatest { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }
    // 首屏优先完成布局；各功能卡片自行订阅并刷新局部状态。

    Scaffold(

        containerColor = pageSurface(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        // 嵌套在外层 McApp Scaffold 内：insets 已由外层消费，这里不再重复应用，避免顶部空白/白色遮挡
        contentWindowInsets = WindowInsets(0.dp)
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .imePadding()
        ) {
            item(key = "header") {
                HeaderBlock(
                    eyebrow = stringResource(R.string.eyebrow_dashboard),
                    title = stringResource(R.string.s340),
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // AI Agent 快捷入口：无描边、无文字，仅保留放大的图标并置于原位
                            val aiMgr = remember(context) {
                                (context.applicationContext as com.mineserve.mobile.McApplication).aiAgentManager
                            }
                            val aiBusy by aiMgr.isBusy.collectAsState()
                            val aiApproval by aiMgr.pendingApproval.collectAsState()
                            val tickHaptic = rememberTickHaptic()
                            Box(modifier = Modifier.size(44.dp)) {
                                IconButton(
                                    onClick = {
                                        tickHaptic()
                                        onOpenAiAgent()
                                    },
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(McShape.Circle)
                                        .pressScale(pressedScale = 0.92f)
                                ) {
                                    Image(
                                        painter = painterResource(R.drawable.ic_minexa_ai),
                                        contentDescription = stringResource(R.string.ai_agent_entry_desc),
                                        modifier = Modifier.size(34.dp),
                                        contentScale = ContentScale.Fit
                                    )
                                }
                                if (aiBusy || aiApproval != null) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(if (aiApproval != null) Coral else Mint)
                                    )
                                }
                            }
                            Spacer(Modifier.width(2.dp))
                            // 说明书入口：无边框轻量图标键，点击用系统浏览器打开在线说明书站点
                            IconButton(
                                onClick = { openUrl(context, MANUAL_URL) },
                                modifier = Modifier
                                    .size(McIcon.TouchCompact)
                                    .clip(McShape.Circle)
                                    .pressScale(pressedScale = 0.92f)
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Outlined.MenuBook,
                                    contentDescription = manualDesc,
                                    tint = Indigo,
                                    modifier = Modifier.size(McIcon.Display)
                                )
                            }
                            Spacer(Modifier.width(2.dp))
                            // QQ 群入口：无边框轻量企鹅图标键，点开弹窗显示群号 / 复制 / 加群
                            IconButton(
                                onClick = { showQqDialog = true },
                                modifier = Modifier
                                    .size(McIcon.TouchCompact)
                                    .clip(McShape.Circle)
                                    .pressScale(pressedScale = 0.92f)
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_qq_penguin),
                                    contentDescription = stringResource(R.string.s1051),
                                    tint = Indigo,
                                    modifier = Modifier.size(McIcon.Display)
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            // 视觉突出的「依赖与环境管理」长圆形胶囊入口（靛蓝渐变 + 图标，高对比）
                            val pill = LocalSkin.current.ext
                            val pillTile = hasSkinTile(SkinTileSlots.PILL_BUTTON)
                            val pillShape = McShape.Circle
                            Button(
                                onClick = { onEnvManager(0) },
                                colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                                elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
                                shape = pillShape,
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .height(36.dp)
                                    .pressScale(pressedScale = 0.96f)
                                    .then(
                                        if (pillTile) Modifier else Modifier.background(
                                            Brush.linearGradient(listOf(pill.pillStart, pill.pillEnd)),
                                            pillShape
                                        )
                                    )
                                    .skinTileOverlay(
                                        SkinTileSlots.PILL_BUTTON,
                                        pillShape,
                                        tint = pill.pillStart
                                    )
                                    .then(
                                        when {
                                            pillTile -> Modifier
                                            pill.hasExplicitGold -> Modifier.border(
                                                1.dp,
                                                pill.gold.copy(alpha = 0.85f),
                                                pillShape
                                            )
                                            else -> Modifier.border(
                                                1.dp,
                                                Color.White.copy(alpha = 0.18f),
                                                pillShape
                                            )
                                        }
                                    )
                            ) {
                                Icon(
                                    Icons.Outlined.Construction,
                                    contentDescription = stringResource(R.string.env_entry_desc),
                                    tint = androidx.compose.ui.graphics.Color.White,
                                    modifier = Modifier.size(McIcon.Inline)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    stringResource(R.string.env_title),
                                    color = androidx.compose.ui.graphics.Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                )
            }

            item(key = "hero") {
                DashboardHeroBlock(
                    vm = vm,
                    onRefresh = { vm.refreshServerStatus() },
                    onOpenPlayers = onOpenPlayers
                )
            }

            item(key = "thermal_warning") {
                DashboardThermalWarningBanner(vm = vm)
            }

            item(key = "startup_progress") {
                // 独立的启动进度卡片：从 Hero 状态卡片中拆分，不再强行拉扯 Hero 布局
                DashboardStartupProgressCard(vm = vm)
            }

            item(key = "security_notice") {
                // 独立的安全与准入提示卡片：正版验证 / 白名单提醒单独成卡，结构协调美观
                DashboardSecurityNoticeCard(vm = vm, onOpenPlayers = onOpenPlayers)
            }

            item(key = "java_install") {
                // Java 运行环境未安装时的初始入口（安装成功后平滑收起隐藏）
                DashboardJavaInstallCard(vm = vm)
            }

            // 主界面「运行环境卡片」已按需求移除，相关入口统一保留在右上角「依赖与环境管理」。
            item(key = "core_selection") {
                // 「启动服务端」卡片：核心选择 + 运行环境摘要 + 底部启停按钮（含启动设置抽屉入口）
                DashboardCoreSelectionCard(
                    vm = vm,
                    isBootstrapped = isBootstrapped,
                    onShowSettings = { showStartSettings = true },
                    onShowDiagnostics = onShowDiagnostics,
                    onShowMessage = { message -> scope.launch { snackbarHostState.showSnackbar(message) } }
                )
            }

            item(key = "address") {
                DashboardAddressCard(vm = vm)
            }

            item(key = "plugins") {
                DashboardPluginsCard(vm = vm)
            }
        }

        // QQ 交流群弹窗
        if (showQqDialog) {
            QqGroupDialog(onDismiss = { showQqDialog = false })
        }

        // 服务器启动设置抽屉（底部滑出）
        if (showStartSettings) {
            StartSettingsSheet(
                vm = vm,
                onDismiss = { showStartSettings = false }
            )
        }
    }
}

/**
 * 设备温控降频提示胶囊：正常与轻度发热时完全隐藏不占空间，
 * 仅在进入 Moderate 及以上降频时展示温和警示与电池温度。
 */
@Composable
private fun DashboardThermalWarningBanner(vm: McViewModel) {
    val thermal by remember(vm) {
        vm.serverResources
            .map { Triple(it.isThermalThrottling, it.thermalLevel, it.batteryTempC) }
            .distinctUntilChanged()
    }.collectAsState(initial = Triple(false, com.mineserve.mobile.runtime.ThermalLevel.Normal, null))
    val (throttling, level, batteryTempC) = thermal

    AnimatedVisibility(
        visible = throttling,
        enter = fadeIn(tween(200)) + expandVertically(),
        exit = fadeOut(tween(150)) + shrinkVertically()
    ) {
        val isSevere = level.severity >= com.mineserve.mobile.runtime.ThermalLevel.Severe.severity
        val accent = if (isSevere) Coral else Color(0xFFD9822B)
        val bg = if (isSevere) CoralSoft else Color(0x26D9822B)
        val levelLabel = when (level) {
            com.mineserve.mobile.runtime.ThermalLevel.Critical -> stringResource(R.string.thermal_level_critical)
            com.mineserve.mobile.runtime.ThermalLevel.Severe -> stringResource(R.string.thermal_level_severe)
            else -> stringResource(R.string.thermal_level_moderate)
        }
        val titleText = if (batteryTempC != null) {
            stringResource(
                R.string.dash_thermal_banner_title_temp,
                levelLabel,
                String.format(java.util.Locale.US, "%.1f", batteryTempC)
            )
        } else {
            stringResource(R.string.dash_thermal_banner_title, levelLabel)
        }
        androidx.compose.material3.Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = McSpacing.Page)
                .padding(bottom = 10.dp),
            shape = McShape.Control,
            color = bg,
            border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Outlined.Warning,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = titleText,
                        color = accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.dash_thermal_banner_subtitle),
                        color = Muted,
                        fontSize = 10.sp,
                        maxLines = 2
                    )
                }
            }
        }
    }
}

/**
 * Java 运行环境初始入口卡片：仅在所选 Java 版本缺失时显示，安装成功后自动隐藏。
 * 完整的 Java 版本管理（卸载/重装/多版本）在「依赖与环境管理」页。
 */
@Composable
private fun DashboardJavaInstallCard(vm: McViewModel) {
    val isBootstrapped by vm.isBootstrapped.collectAsState()
    val installed by vm.installedJava.collectAsState()
    val selected by remember(vm) {
        vm.config.map { it.selectedJavaRuntime }.distinctUntilChanged()
    }.collectAsState(initial = vm.config.value.selectedJavaRuntime)
    val isInstalling by vm.isInstalling.collectAsState()
    val operation by vm.javaOperation.collectAsState()

    // 进入页面与环境就绪时刷新已装 Java 列表，保证卡片随安装结果实时隐藏。
    // 不按 isBootstrapped 设门槛：FCL 来源的 JRE 不依赖 Termux 前缀。
    LaunchedEffect(isBootstrapped) { vm.refreshJava() }

    // FCL 来源是 Android 原生二进制，环境没初始化也能下载安装；
    // Termux 来源必须先有环境（apt 装在里面）。
    val canInstall = selected.vendor == JavaVendor.Fcl || isBootstrapped
    val visible = canInstall && selected !in installed
    val op = operation

    AnimatedCardVisibility(visible = visible) {
        McCard(title = stringResource(R.string.dash_java_title), compact = true, animateSize = false) {
            Text(
                stringResource(R.string.env_java_need, javaRuntimeLabel(selected)),
                color = Coral,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
            if (selected.vendor == JavaVendor.Fcl) {
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.java_group_fcl_note), color = Muted, fontSize = 10.sp)
            }
            Spacer(Modifier.height(8.dp))
            AnimatedCardVisibility(visible = op != null) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Indigo)
                        Spacer(Modifier.width(8.dp))
                        Text(op.orEmpty(), color = Indigo, fontSize = 12.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            Button(
                onClick = { vm.installJava(selected) },
                enabled = !isInstalling,
                colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
                shape = McShape.Control,
                modifier = Modifier.fillMaxWidth().skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.Control)
            ) {
                Text(stringResource(R.string.env_java_install_btn), color = Color.White, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/**
 * 「启动服务端」卡片：核心选择 + 运行环境摘要 + 底部启停长条按钮。
 *
 * 右上角的齿轮是**启动设置抽屉**的唯一入口（运行环境 / 各来源版本 / 自定义启动命令 /
 * 崩溃自动重启 / 跳过启动中进度）。原先散在「服务控制」卡片里的启停按钮与
 * 「高级启动选项」卡片里的自定义命令，现在都收进这一张卡片与抽屉里。
 */
@Composable
private fun DashboardCoreSelectionCard(
    vm: McViewModel,
    isBootstrapped: Boolean,
    onShowSettings: () -> Unit,
    onShowDiagnostics: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    // 只在统一存储目录里的服务器才可启动：还留在旧私有目录的记录要等迁移，
    // 列表里不显示（显示出来只会让用户点了启动再看到「找不到 jar」）。
    val installedCores by remember(vm) {
        vm.config
            .map { cfg -> cfg.installedCores.filter { it.location == StorageLocation.Internal } }
            .distinctUntilChanged()
    }.collectAsState(initial = remember(vm) { vm.config.value.installedCores.filter { it.location == StorageLocation.Internal } })
    val activeCoreName by remember(vm) {
        vm.config.map { it.activeCoreName }.distinctUntilChanged()
    }.collectAsState(initial = remember(vm) { vm.config.value.activeCoreName })
    val runtimeKind by remember(vm) {
        vm.config.map { it.runtimeKind }.distinctUntilChanged()
    }.collectAsState(initial = remember(vm) { vm.config.value.runtimeKind })
    val selectedJavaRuntime by remember(vm) {
        vm.config.map { it.selectedJavaRuntime }.distinctUntilChanged()
    }.collectAsState(initial = remember(vm) { vm.config.value.selectedJavaRuntime })
    val selectedJavaVersion by remember(vm) {
        vm.config.map { it.selectedJavaVersion }.distinctUntilChanged()
    }.collectAsState(initial = remember(vm) { vm.config.value.selectedJavaVersion })
    val selectedPhpVersion by remember(vm) {
        vm.config.map { it.selectedPhpVersion }.distinctUntilChanged()
    }.collectAsState(initial = remember(vm) { vm.config.value.selectedPhpVersion })
    val installedPhp by vm.installedPhp.collectAsState()
    val isRunning by remember(vm) {
        vm.serverState.map { it.isRunning }.distinctUntilChanged()
    }.collectAsState(initial = remember(vm) { vm.serverState.value.isRunning })
    val stopInFlight by vm.stopInFlight.collectAsState()
    val forceStopInFlight by vm.forceStopInFlight.collectAsState()
    var showCoreDropdown by remember { mutableStateOf(false) }
    var showForceStopConfirm by remember { mutableStateOf(false) }
    var showBatteryOptPrompt by remember { mutableStateOf(false) }
    var bypassBatteryPromptOnce by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var batteryExempt by remember(context) {
        mutableStateOf(com.mineserve.mobile.service.KeepAliveDiagnostics.isIgnoringBatteryOptimizations(context))
    }
    var oemBgDismissed by remember(context) {
        mutableStateOf(com.mineserve.mobile.service.KeepAliveDiagnostics.isOemBackgroundPromptDismissed(context))
    }
    val requiresOemBgPrompt = remember {
        com.mineserve.mobile.service.KeepAliveDiagnostics.requiresManufacturerBackgroundPrompt()
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                batteryExempt = com.mineserve.mobile.service.KeepAliveDiagnostics.isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val activeCore = installedCores.find { it.name == activeCoreName }
    val phpInstalled = selectedPhpVersion in installedPhp
    // BDS 的运行环境与 Java 那套无关：选中官方 BDS 时必须显示 BDS 环境，
    // 否则会显示「Pojav · Java 25」这种与基岩版毫无关系的名称。
    val bdsEnv by vm.bdsEnvStatus.collectAsState()
    val isBdsCore = activeCore?.core == ServerCore.Bds

    if (showForceStopConfirm) {
        AppDialog(
            onDismissRequest = { showForceStopConfirm = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Warning, contentDescription = null, tint = Coral, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.dash_force_stop_confirm_title), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            },
            text = {
                Text(stringResource(R.string.dash_force_stop_confirm_msg), fontSize = 12.sp, color = Muted)
            },
            confirmButton = {
                TextButton(onClick = {
                    showForceStopConfirm = false
                    vm.forceStopServer()
                }) {
                    Text(stringResource(R.string.dash_force_stop_confirm_ok), color = Coral, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showForceStopConfirm = false }) {
                    Text(stringResource(R.string.env_cancel), color = Muted)
                }
            }
        )
    }

    if (showBatteryOptPrompt) {
        AppDialog(
            onDismissRequest = { showBatteryOptPrompt = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Warning, contentDescription = null, tint = Coral, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.dash_battery_opt_dialog_title), fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
            },
            text = {
                Text(stringResource(R.string.dash_battery_opt_dialog_msg), fontSize = 12.sp, color = Muted)
            },
            confirmButton = {
                TextButton(onClick = {
                    showBatteryOptPrompt = false
                    com.mineserve.mobile.service.KeepAliveDiagnostics.requestIgnoreBatteryOptimizations(
                        context,
                        toastOnAlreadyExempt = false
                    )
                }) {
                    Text(stringResource(R.string.dash_battery_opt_dialog_allow), color = Indigo, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showBatteryOptPrompt = false
                    bypassBatteryPromptOnce = true
                    vm.startServer()
                }) {
                    Text(stringResource(R.string.dash_battery_opt_dialog_continue), color = Muted)
                }
            }
        )
    }

    // 「运行诊断」入口原在已删除的「服务端资源」卡片右上角，现移到本卡片齿轮左侧。
    // 颜色/文案语义保持不变：修复中/诊断中=Indigo，未诊断=Muted，通过=Mint，有问题=Coral，
    // 结论文案挂 contentDescription，读屏仍能获知诊断结果。
    val diagnosticReport by vm.diagnosticReport.collectAsState()
    val isDiagnosing by vm.isDiagnosing.collectAsState()
    val isRepairingRuntime by vm.isRepairingRuntime.collectAsState()
    val diagnosticIssues = diagnosticReport.issueCount
    val diagnosticSummary = when {
        isRepairingRuntime -> stringResource(R.string.dash_diag_repairing)
        isDiagnosing -> stringResource(R.string.dash_diag_running)
        diagnosticReport.generatedAtMs == 0L -> stringResource(R.string.dash_diag_not_run)
        diagnosticIssues == 0 -> stringResource(R.string.dash_diag_pass)
        else -> stringResource(R.string.dash_diag_issues, diagnosticIssues)
    }
    val diagnosticTint = when {
        isRepairingRuntime || isDiagnosing -> Indigo
        diagnosticReport.generatedAtMs == 0L -> Muted
        diagnosticIssues == 0 -> Mint
        else -> Coral
    }

    val runtimeSummaryText = when {
        // 官方 BDS 不跑 JVM：显示它自己的运行环境，而不是某个 Java 版本
        isBdsCore -> stringResource(
            if (bdsEnv.installed) R.string.dash_env_bds else R.string.dash_env_bds_missing
        )
        runtimeKind == RuntimeKind.Php ->
            stringResource(R.string.dash_env_php) + " · " + selectedPhpVersion.displayName
        else -> javaRuntimeLabel(selectedJavaRuntime)
    }
    val runtimeSummaryTint = if (isBdsCore && !bdsEnv.installed) Coral else Indigo
    val runtimeSummaryBg = if (isBdsCore && !bdsEnv.installed) CoralSoft else IndigoSoft

    McCard(
        title = stringResource(R.string.s368),
        compact = true,
        titleBadge = {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(runtimeSummaryBg)
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text(
                    text = runtimeSummaryText,
                    color = runtimeSummaryTint,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 诊断入口（警示图标）排在齿轮左侧；命中区与图标沿用原资源卡片中的收敛尺寸，
                // 但为避免与 40dp 齿轮并排时命中区过小，这里统一到 36dp / 18dp。
                IconButton(
                    onClick = onShowDiagnostics,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        Icons.Outlined.Warning,
                        contentDescription = diagnosticSummary,
                        tint = diagnosticTint,
                        modifier = Modifier.size(17.dp)
                    )
                }
                // 齿轮入口：紧致对齐标题行
                IconButton(
                    onClick = onShowSettings,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        Icons.Outlined.Settings,
                        contentDescription = stringResource(R.string.s378),
                        tint = Indigo,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    ) {
        if (installedCores.isEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(IndigoSoft),
                    contentAlignment = Alignment.Center
                ) {
                    Text("↓", color = Indigo, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.s369), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.s370), color = Muted, fontSize = 11.sp)
                }
            }
        } else {
            Box(modifier = Modifier.fillMaxWidth()) {
                // 整行核心选择磁贴（v2 `assets.rowButton`）：有图时容器让成透明，
                // 由贴图承担底色；无图时用柔和表面底 + 1dp 描边 + 核心首字母角标 + 「切换 ⌄」。
                val hasRowTile = hasSkinTile(SkinTileSlots.ROW_BUTTON)
                val badgeBg = if (activeCore != null) Indigo else Coral
                val badgeLetter = activeCore?.core?.displayName?.firstOrNull()?.uppercase() ?: "?"
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pressScale(pressedScale = 0.985f)
                        .clip(McShape.Control)
                        .then(
                            if (hasRowTile) Modifier
                            else Modifier
                                .background(FieldBg.copy(alpha = 0.65f))
                                .border(1.dp, Line, McShape.Control)
                        )
                        .skinTileOverlay(SkinTileSlots.ROW_BUTTON, McShape.Control)
                        .clickable { showCoreDropdown = true }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(McShape.Small)
                            .background(badgeBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            badgeLetter,
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            activeCore?.name ?: stringResource(R.string.s375),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (activeCore != null) MaterialTheme.colorScheme.onSurface else Coral,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(1.dp))
                        Text(
                            if (activeCore != null) "${activeCore.core.displayName} ${activeCore.version}"
                            else stringResource(R.string.s373),
                            color = if (activeCore != null) Muted else Coral,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Row(
                        modifier = Modifier
                            .clip(McShape.Small)
                            .background(IndigoSoft)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stringResource(R.string.dash_core_switch),
                            color = Indigo,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        Spacer(Modifier.width(2.dp))
                        Icon(
                            Icons.Outlined.KeyboardArrowDown,
                            contentDescription = null,
                            tint = Indigo,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
                DropdownMenu(
                    expanded = showCoreDropdown,
                    onDismissRequest = { showCoreDropdown = false }
                ) {
                    installedCores.forEach { core ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(core.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text("${core.core.displayName} ${core.version}", color = Muted, fontSize = 11.sp)
                                    if (core.core.isBedrock) {
                                        Text(
                                            stringResource(R.string.dash_bedrock_udp),
                                            color = Coral,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            },
                            onClick = {
                                vm.setActiveCore(core.name)
                                showCoreDropdown = false
                                onShowMessage(context.getString(R.string.s376, core.name))
                            }
                        )
                    }
                }
            }
        }

        // 运行环境摘要已并入卡片标题右侧胶囊徽章，此处不再单占一行。
        AnimatedCardVisibility(
            visible = activeCore?.core == ServerCore.PowerNukkitX &&
                (selectedJavaVersion == JavaVersion.Java8 || selectedJavaVersion == JavaVersion.Java17)
        ) {
            Column {
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.dash_pnx_java_note), color = Coral, fontSize = 11.sp)
            }
        }
        AnimatedCardVisibility(visible = runtimeKind == RuntimeKind.Php && !phpInstalled) {
            Column {
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.dash_php_not_installed_note), color = Coral, fontSize = 11.sp)
            }
        }
        AnimatedCardVisibility(visible = !isRunning && !batteryExempt) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .clip(McShape.Control)
                    .background(CoralSoft)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Outlined.Warning,
                    contentDescription = null,
                    tint = Coral,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.dash_battery_opt_warn),
                    color = Coral,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(6.dp))
                TextButton(
                    onClick = {
                        com.mineserve.mobile.service.KeepAliveDiagnostics.requestIgnoreBatteryOptimizations(
                            context,
                            toastOnAlreadyExempt = false
                        )
                    }
                ) {
                    Text(
                        stringResource(R.string.dash_battery_opt_btn),
                        color = Coral,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        AnimatedCardVisibility(visible = batteryExempt && !oemBgDismissed && requiresOemBgPrompt) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .background(Indigo.copy(alpha = 0.08f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.dash_oem_bg_warn),
                    color = Muted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = {
                        com.mineserve.mobile.service.KeepAliveDiagnostics.openManufacturerAutostart(context)
                    }
                ) {
                    Text(
                        stringResource(R.string.dash_oem_bg_btn),
                        color = Indigo,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                TextButton(
                    onClick = {
                        com.mineserve.mobile.service.KeepAliveDiagnostics.dismissOemBackgroundPrompt(context)
                        oemBgDismissed = true
                    }
                ) {
                    Text(
                        stringResource(R.string.dash_oem_bg_done),
                        color = Muted,
                        fontSize = 11.sp
                    )
                }
            }
        }
        AnimatedCardVisibility(visible = !isRunning) {
            Column {
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.s385), color = Muted, fontSize = 10.sp)
            }
        }

        // ── 底部启停长条：未运行 = 一整条「启动」；运行中 = 水滴分裂成「强制停止 | 停止」──
        Spacer(Modifier.height(8.dp))
        StartStopBar(
            isRunning = isRunning,
            startEnabled = isBootstrapped,
            stopInFlight = stopInFlight,
            forceStopInFlight = forceStopInFlight,
            onStart = {
                if (!batteryExempt && !bypassBatteryPromptOnce) {
                    showBatteryOptPrompt = true
                } else {
                    vm.startServer()
                }
            },
            onStop = { vm.stopServer() },
            onForceStop = { showForceStopConfirm = true }
        )
    }
}

/**
 * 独立启动进度卡片：仅在服务端启动阶段出现，与 Hero 状态卡片解耦，避免拉伸 Hero 高度。
 */
@Composable
private fun DashboardStartupProgressCard(vm: McViewModel) {
    val state by remember(vm) {
        vm.serverState
            .map { Triple(it.isRunning, it.runningSinceMs, it.startupPhase) }
            .distinctUntilChanged()
    }.collectAsState(
        initial = remember(vm) {
            val s = vm.serverState.value
            Triple(s.isRunning, s.runningSinceMs, s.startupPhase)
        }
    )
    val skipStartupProgress by remember(vm) {
        vm.config.map { it.skipStartupProgress }.distinctUntilChanged()
    }.collectAsState(initial = remember(vm) { vm.config.value.skipStartupProgress })

    val (isRunning, runningSinceMs, phase) = state
    val isStarting = isRunning && runningSinceMs == 0L && !skipStartupProgress

    AnimatedCardVisibility(visible = isStarting) {
        val percent = (phase.progress * 100).toInt().coerceIn(0, 100)
        val stageOrder = listOf(
            StartupPhase.PreparingEnvironment,
            StartupPhase.StartingJava,
            StartupPhase.DownloadingDependencies,
            StartupPhase.LoadingCore,
            StartupPhase.StartingNetwork,
            StartupPhase.CreatingWorld
        )
        val activeIndex = stageOrder.indexOf(phase)
        McCard(
            title = stringResource(R.string.dash_startup_progress_title),
            compact = true,
            animateSize = false,
            trailing = {
                Box(
                    modifier = Modifier
                        .clip(McShape.Circle)
                        .background(IndigoSoft)
                        .padding(horizontal = 9.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = stringResource(R.string.dash_startup_badge, percent, startupPhaseLabel(phase)),
                        color = Indigo,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        ) {
            SmoothProgressBar(
                progress = phase.progress,
                modifier = Modifier.fillMaxWidth(),
                color = Indigo,
                trackColor = IndigoSoft
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                stageOrder.forEachIndexed { idx, stepPhase ->
                    val done = activeIndex > idx || phase == StartupPhase.Ready
                    val active = activeIndex == idx
                    val bg = when {
                        done -> MintSoft
                        active -> IndigoSoft
                        else -> FieldGray
                    }
                    val fg = when {
                        done -> Mint
                        active -> Indigo
                        else -> Muted
                    }
                    Row(
                        modifier = Modifier
                            .clip(McShape.Small)
                            .background(bg)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (done) {
                            Icon(
                                Icons.Outlined.Check,
                                contentDescription = null,
                                tint = fg,
                                modifier = Modifier.size(11.dp)
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(if (active) Indigo else Muted.copy(alpha = 0.45f))
                            )
                        }
                        Text(
                            text = startupPhaseLabel(stepPhase),
                            color = fg,
                            fontSize = 10.sp,
                            fontWeight = if (active || done) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/** 「安全与准入」卡片的显隐判定结果，提取为纯函数便于单测覆盖各核心键名差异。 */
internal data class SecurityNoticeState(
    val onlineModeEnabled: Boolean,
    val whitelistEnabled: Boolean
) {
    val visible: Boolean get() = onlineModeEnabled || whitelistEnabled
}

internal fun resolveSecurityNoticeState(
    serverProperties: Map<String, String>,
    activeCore: ServerCore?
): SecurityNoticeState {
    val onlineModeEnabled = serverProperties["online-mode"]
        ?.trim()
        ?.equals("true", ignoreCase = true) == true
    val whitelistKey = if (activeCore == ServerCore.Bds) "allow-list" else "white-list"
    val whitelistEnabled = serverProperties[whitelistKey]
        ?.trim()
        ?.equals("true", ignoreCase = true) == true
    return SecurityNoticeState(
        onlineModeEnabled = onlineModeEnabled,
        whitelistEnabled = whitelistEnabled
    )
}

/**
 * 独立安全与准入卡片：将正版验证与白名单提醒从 Hero 状态卡片中拆分出来，
 * 两者按需显隐，避免在 Hero 内强行换行拉扯高度。
 */
@Composable
private fun DashboardSecurityNoticeCard(
    vm: McViewModel,
    onOpenPlayers: () -> Unit
) {
    val serverProperties by vm.serverProperties.collectAsState()
    val activeCoreType by remember(vm) {
        vm.config
            .map { cfg -> cfg.installedCores.firstOrNull { it.name == cfg.activeCoreName }?.core }
            .distinctUntilChanged()
    }.collectAsState(
        initial = remember(vm) {
            val cfg = vm.config.value
            cfg.installedCores.firstOrNull { it.name == cfg.activeCoreName }?.core
        }
    )
    val notice = remember(serverProperties, activeCoreType) {
        resolveSecurityNoticeState(serverProperties, activeCoreType)
    }

    AnimatedCardVisibility(visible = notice.visible) {
        McCard(
            title = stringResource(R.string.dash_security_notice_title),
            compact = true,
            animateSize = false
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AnimatedCardVisibility(visible = notice.onlineModeEnabled) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(McShape.Row)
                            .background(CoralSoft)
                            .border(1.dp, Coral.copy(alpha = 0.25f), McShape.Row)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.Lock,
                            contentDescription = null,
                            tint = Coral,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.hero_online_mode_warning),
                            color = Coral,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                AnimatedCardVisibility(visible = notice.whitelistEnabled) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .pressScale(pressedScale = 0.985f)
                            .clip(McShape.Row)
                            .background(IndigoSoft)
                            .border(1.dp, Indigo.copy(alpha = 0.22f), McShape.Row)
                            .clickable(onClick = onOpenPlayers)
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Outlined.People,
                            contentDescription = null,
                            tint = Indigo,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.hero_whitelist_on),
                            color = Indigo,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(6.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(McShape.Small)
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.8f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.hero_online_tap),
                                color = Indigo,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Icon(
                                Icons.Outlined.ChevronRight,
                                contentDescription = null,
                                tint = Indigo,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardHeroBlock(
    vm: McViewModel,
    onRefresh: () -> Unit,
    onOpenPlayers: () -> Unit
) {
    val installedCores by remember(vm) {
        vm.config
            .map { cfg -> cfg.installedCores.filter { it.location == StorageLocation.Internal } }
            .distinctUntilChanged()
    }.collectAsState(initial = remember(vm) { vm.config.value.installedCores.filter { it.location == StorageLocation.Internal } })
    val activeCoreName by remember(vm) { vm.config.map { it.activeCoreName }.distinctUntilChanged() }
        .collectAsState(initial = remember(vm) { vm.config.value.activeCoreName })
    val selectedCore by remember(vm) { vm.config.map { it.selectedCore }.distinctUntilChanged() }
        .collectAsState(initial = remember(vm) { vm.config.value.selectedCore })
    val mcVersion by remember(vm) { vm.config.map { it.mcVersion }.distinctUntilChanged() }
        .collectAsState(initial = remember(vm) { vm.config.value.mcVersion })
    val activeCore = installedCores.find { it.name == activeCoreName }
    val coreLabel = activeCore?.let { "${it.name} (${it.core.displayName} ${it.version})" }
        ?: "${selectedCore.displayName} ${mcVersion}"
    val heroState by remember(vm) {
        vm.serverState
            .map { state ->
                ServerState(
                    isRunning = state.isRunning,
                    tps = state.tps,
                    onlinePlayers = state.onlinePlayers,
                    maxPlayers = state.maxPlayers,
                    usedMemoryMb = state.usedMemoryMb,
                    runningSinceMs = state.runningSinceMs,
                    startupPhase = state.startupPhase
                )
            }
            .distinctUntilChanged()
    }.collectAsState(
        initial = remember(vm) {
            val state = vm.serverState.value
            ServerState(
                isRunning = state.isRunning,
                tps = state.tps,
                onlinePlayers = state.onlinePlayers,
                maxPlayers = state.maxPlayers,
                usedMemoryMb = state.usedMemoryMb,
                runningSinceMs = state.runningSinceMs,
                startupPhase = state.startupPhase
            )
        }
    )
    val resources by vm.serverResources.collectAsState()
    val isRefreshingStatus by vm.isRefreshingStatus.collectAsState()
    val lastRefreshAtMs by vm.lastStatusRefreshAtMs.collectAsState()
    val skipStartupProgress by remember(vm) {
        vm.config.map { it.skipStartupProgress }.distinctUntilChanged()
    }.collectAsState(initial = remember(vm) { vm.config.value.skipStartupProgress })
    val maxHeapMb by remember(vm) {
        vm.config.map { it.maxHeapMb }.distinctUntilChanged()
    }.collectAsState(initial = remember(vm) { vm.config.value.maxHeapMb })
    HeroBlock(
        state = heroState,
        coreLabel = coreLabel,
        cpuPercent = resources.deviceCpuPercent,
        maxHeapMb = maxHeapMb,
        isRefreshing = isRefreshingStatus,
        lastRefreshAtMs = lastRefreshAtMs,
        skipStartupProgress = skipStartupProgress,
        onRefresh = onRefresh,
        onPlayersClick = onOpenPlayers
    )
}

@Composable
private fun DashboardAddressCard(vm: McViewModel) {
    // 端口取真源（服务端配置文件里的 server-port），与「服务器配置」页和诊断同源。
    val localPort by vm.serverPort.collectAsState()
    val lanIp by vm.lanIp.collectAsState()
    val config by vm.config.collectAsState()
    val frpState by vm.frpState.collectAsState()
    val frpProfileStates by vm.frpProfileStates.collectAsState()
    val playitState by vm.playitState.collectAsState()
    val stunState by vm.stunState.collectAsState()
    val easyTierState by vm.easyTierState.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) { vm.refreshLanIp() }
    // 本地地址 + 两条隧道公网地址：属于「需要时才看」的信息，默认收起。
    // 展开后内容与原来完全一致，只是首屏不再被三行地址撑长。
    McCard(
        title = stringResource(R.string.s386),
        compact = true,
        collapsible = true,
        initiallyExpanded = false
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(McShape.Row)
                .background(FieldBg.copy(alpha = 0.65f))
                .padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.s387), color = Muted, fontSize = 10.sp)
                Text(
                    "${lanIp}:${localPort}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            // 命中区统一到 36dp、图标 18dp，避免把浅底行撑得过高。
            IconButton(
                onClick = { vm.refreshLanIp() },
                modifier = Modifier
                    .size(McIcon.TouchCompact)
                    .pressScale(pressedScale = 0.9f)
            ) {
                Icon(Icons.Outlined.Refresh, stringResource(R.string.s333), tint = Indigo, modifier = Modifier.size(McIcon.Action))
            }
            IconButton(
                onClick = {
                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("", "${lanIp}:${localPort}"))
                },
                modifier = Modifier
                    .size(McIcon.TouchCompact)
                    .pressScale(pressedScale = 0.9f)
            ) {
                Icon(Icons.Outlined.ContentCopy, stringResource(R.string.s388), tint = Indigo, modifier = Modifier.size(McIcon.Action))
            }
        }
        // 各并发通道公网地址：多 FRP、Playit.gg、STUN 谁在跑显示谁。
        val runningFrpProfiles = config.frpProfiles.mapNotNull { profile ->
            val st = frpProfileStates[profile.id]
            val url = st?.publicUrl?.takeIf { st.status == TunnelStatus.Running }.orEmpty()
            if (url.isNotBlank()) profile.name to url else null
        }
        if (runningFrpProfiles.isNotEmpty()) {
            runningFrpProfiles.forEach { (name, url) ->
                DashboardTunnelAddressRow(
                    label = "${stringResource(R.string.net_dash_frp_address)} · $name",
                    url = url,
                    onCopy = { vm.copyPublicUrl(context, it) }
                )
            }
        } else {
            DashboardTunnelAddressRow(
                label = stringResource(R.string.net_dash_frp_address),
                url = frpState.publicUrl.takeIf { frpState.status == TunnelStatus.Running }.orEmpty(),
                onCopy = { vm.copyPublicUrl(context, it) }
            )
        }
        DashboardTunnelAddressRow(
            label = stringResource(R.string.net_dash_playit_address),
            url = playitState.publicUrl.takeIf { playitState.status == TunnelStatus.Running }.orEmpty(),
            onCopy = { vm.copyPublicUrl(context, it) }
        )
        DashboardTunnelAddressRow(
            label = stringResource(R.string.net_dash_stun_address),
            url = stunState.publicUrl.takeIf { stunState.status == TunnelStatus.Running }.orEmpty(),
            onCopy = { vm.copyPublicUrl(context, it) }
        )
        val easyTierUrl = if (easyTierState.status == TunnelStatus.Running) {
            val virtualIp = config.easyTierVirtualIp.trim().ifBlank {
                val name = config.easyTierNetworkName.trim()
                if (name.isBlank()) "" else com.mineserve.mobile.server.tunnel.easytier.EasyTierSettings.deriveVirtualIp(name)
            }
            com.mineserve.mobile.server.tunnel.easytier.EasyTierSettings.playerAddress(virtualIp, localPort)
        } else {
            ""
        }
        DashboardTunnelAddressRow(
            label = stringResource(R.string.net_hero_via_easytier),
            url = easyTierUrl,
            onCopy = { vm.copyPublicUrl(context, it) }
        )
    }
}

/**
 * 概览页的一条隧道公网地址。地址为空（该通道没在跑）时整行不渲染 ——
 * 停止后地址即失效，留在界面上会被当成可用地址发给玩家。
 */
@Composable
private fun DashboardTunnelAddressRow(label: String, url: String, onCopy: (String) -> Unit) {
    if (url.isBlank()) return
    Spacer(Modifier.height(6.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(McShape.Row)
            .background(IndigoSoft.copy(alpha = 0.55f))
            .padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = Indigo, fontSize = 10.sp, fontWeight = FontWeight.Medium)
            Text(
                url,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = Indigo,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(
            onClick = { onCopy(url) },
            modifier = Modifier
                .size(McIcon.TouchCompact)
                .pressScale(pressedScale = 0.9f)
        ) {
            Icon(Icons.Outlined.ContentCopy, stringResource(R.string.s388), tint = Indigo, modifier = Modifier.size(McIcon.Action))
        }
    }
}

@Composable
private fun DashboardPluginsCard(vm: McViewModel) {
    val config by vm.config.collectAsState()
    val activeCore = config.installedCores.firstOrNull { it.name == config.activeCoreName }?.core
    val supportsPlugins = activeCore?.supportsPlugins == true
    val supportsMods = activeCore?.supportsMods == true
    // 插件与模组都不支持（或未选中核心）时隐藏此卡片，避免误导或占位。
    if (!supportsPlugins && !supportsMods) return

    val installedPlugins by vm.installedPlugins.collectAsState()
    val installedMods by vm.mods.collectAsState()

    LaunchedEffect(config.activeCoreName, supportsPlugins, supportsMods) {
        if (supportsPlugins) vm.refreshInstalledPlugins()
        if (supportsMods) vm.refreshMods()
    }

    val cardTitle = when {
        supportsPlugins && supportsMods -> "插件与模组"
        supportsMods -> "已安装模组"
        else -> stringResource(R.string.s390)
    }
    val totalCount = (if (supportsPlugins) installedPlugins.size else 0) +
        (if (supportsMods) installedMods.size else 0)
    val summaryText = when {
        supportsPlugins && supportsMods -> {
            if (totalCount == 0) "暂未安装插件或模组"
            else "已安装 ${installedPlugins.size} 个插件 · ${installedMods.size} 个模组"
        }
        supportsMods -> {
            if (installedMods.isEmpty()) "暂未安装模组"
            else "已安装 ${installedMods.size} 个模组"
        }
        else -> {
            if (installedPlugins.isEmpty()) stringResource(R.string.s391)
            else stringResource(R.string.s392, installedPlugins.size)
        }
    }

    McCard(
        title = cardTitle,
        compact = true,
        collapsible = true,
        initiallyExpanded = false,
        trailing = if (totalCount > 0) {
            {
                Box(
                    modifier = Modifier
                        .clip(McShape.Small)
                        .background(IndigoSoft)
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        stringResource(R.string.dash_plugins_badge, totalCount),
                        color = Indigo,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        } else {
            null
        }
    ) {
        Column(
            modifier = Modifier.clearAndSetSemantics {
                contentDescription = summaryText
            }
        ) {
            Text(
                summaryText,
                color = if (totalCount == 0) Muted else MaterialTheme.colorScheme.onSurface,
                fontSize = 11.sp
            )
        }
    }
}

/**
 * 「来源 · 版本」形式的短标签，用在空间有限、又必须区分来源的地方
 * （启动卡片上的运行环境按钮）。
 *
 * 两套 JDK 的版本号完全重合（都有 17/21/25），只写「Java 21」等于没说是哪一套。
 * 弹窗与依赖页都按来源分组、靠分组标题区分，所以那边不用这个函数。
 */
@Composable
private fun javaRuntimeLabel(runtime: JavaRuntime): String {
    val vendor = stringResource(
        when (runtime.vendor) {
            JavaVendor.Termux -> R.string.java_vendor_termux
            JavaVendor.Fcl -> R.string.java_vendor_fcl
            JavaVendor.Proot -> R.string.java_vendor_proot
        }
    )
    return "$vendor · ${runtime.displayName}"
}

// ── 启动区域：长条启停按钮 + 启动设置抽屉 ──────────────────────────────

/**
 * 溢出模式下启动条插画的放大倍数：高 1.18（上下各探出约 4dp）、宽 1.06（左右各 3%）。
 * 数值克制 —— 再大就会压到上一张卡片的文字。
 */
private const val ACCENT_OVERFLOW_HEIGHT_SCALE = 1.18f
private const val ACCENT_OVERFLOW_WIDTH_SCALE = 1.06f

/**
 * 卡片底部的启停长条。
 *
 * 未运行时是一整条「启动」；运行中则以「水滴分裂」的方式分成左右两个按钮
 * （左：强制停止，右：停止）。
 *
 * 分裂用一个 0f→1f 的 [animateFloatAsState] 驱动：
 * 左按钮宽度由整宽收缩到半宽、右按钮宽度由 0 长到半宽、中间间隙同步张开。
 * 三者的宽度之和恒等于容器宽度，所以整条按钮的外框在任何一帧都不会跳动；
 * 颜色（填充绿 → 描边红 / 填充红）也用 [animateColorAsState] 插值，
 * 避免中途替换控件造成颜色瞬变。
 */
@Composable
private fun StartStopBar(
    isRunning: Boolean,
    startEnabled: Boolean,
    stopInFlight: Boolean,
    forceStopInFlight: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onForceStop: () -> Unit
) {
    // 启停是全 App 权重最高的操作：按下给一次轻触觉，手指在屏幕外也能
    // 确认「确实点到了」——启动耗时数十秒，没点中的代价是干等。
    val haptic = rememberTickHaptic()
    val split by animateFloatAsState(
        targetValue = if (isRunning) 1f else 0f,
        animationSpec = tween(durationMillis = 460, easing = FastOutSlowInEasing),
        label = "startStopSplit"
    )
    val leftContainer by animateColorAsState(
        targetValue = if (isRunning) Color.Transparent else Mint,
        animationSpec = tween(durationMillis = 460, easing = FastOutSlowInEasing),
        label = "startStopLeftContainer"
    )
    val leftContent by animateColorAsState(
        targetValue = if (isRunning) Coral else Color.White,
        animationSpec = tween(durationMillis = 460, easing = FastOutSlowInEasing),
        label = "startStopLeftContent"
    )
    val leftBorder by animateColorAsState(
        targetValue = if (isRunning) Coral else Color.Transparent,
        animationSpec = tween(durationMillis = 460, easing = FastOutSlowInEasing),
        label = "startStopLeftBorder"
    )
    val shape = McShape.Control

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
    ) {
        val full = maxWidth
        val gap = 10.dp
        val half = (full - gap) / 2
        val leftWidth = full * (1f - split) + half * split
        val rightWidth = half * split

        // ── 左：启动（未运行）→ 强制停止（运行中）──
        // 主题包给了 `assets.accent`（启动条插画）时，未运行的整条按钮铺这张图；
        // 运行中随着 split 动画把图淡出、换成珊瑚色描边 + 红字 —— 停止/强停的警示语义
        // 不能被主题改掉，所以插画只在「可以启动」这个状态出现。
        val accentArt = LocalSkin.current.assets.accent
        val accentOverflow = LocalSkin.current.assets.accentOverflow
        // 组件贴图（v2 `assets.startButton`）比 accent 插画更具体：它是「按钮皮肤」，
        // 尺寸和圆角都对得上；accent 是一整条插画，两者同时给时优先贴图。
        val startTile = hasSkinTile(SkinTileSlots.START_BUTTON)

        // 溢出层：画在按钮本体**之外**（不受按钮 clip 约束），让插画能探出上下边缘。
        // 只在未运行、且主题包把 accent 声明成 overflow 时出现；按钮本体因此不再画图。
        if (accentArt != null && accentOverflow) {
            Image(
                bitmap = accentArt,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .align(Alignment.Center)
                    .width(leftWidth * ACCENT_OVERFLOW_WIDTH_SCALE)
                    .fillMaxHeight(ACCENT_OVERFLOW_HEIGHT_SCALE)
                    .alpha((1f - split) * if (!isRunning && !startEnabled) 0.45f else 1f)
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .width(leftWidth)
                .fillMaxHeight()
                .pressScale(pressedScale = 0.97f, enabled = if (isRunning) !forceStopInFlight else startEnabled)
                .alpha(if (!isRunning && !startEnabled) 0.45f else 1f)
                .clip(shape)
                .skinTileOverlay(SkinTileSlots.START_BUTTON, shape, tint = Mint)
                .border(BorderStroke(1.5.dp, leftBorder), shape)
                .clickable(
                    enabled = if (isRunning) !forceStopInFlight else startEnabled,
                    onClick = {
                        haptic()
                        if (isRunning) onForceStop() else onStart()
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            if (startTile) {
                // 贴图已由上面的 modifier 画好，这里什么都不加。
            } else if (accentArt != null && !accentOverflow) {
                Image(
                    bitmap = accentArt,
                    contentDescription = null,
                    modifier = Modifier
                        .matchParentSize()
                        .alpha(1f - split)
                        // 同 Hero：插画自带透明圆角，放大一点把它推出按钮边界。
                        .scale(1.06f),
                    contentScale = ContentScale.Crop
                )
            } else if (accentArt == null) {
                Box(
                    Modifier
                        .matchParentSize()
                        .background(leftContainer)
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    // 图标族统一：全工程 170 处图标均为 Outlined 线性风格，
                    // 这里原先混入唯一一个 Filled 实心 PlayArrow，视觉重量与相邻
                    // 描边图标不一致。改用 Outlined（终端页的同款图标已是 Outlined）。
                    if (isRunning) Icons.Outlined.Warning else Icons.Outlined.PlayArrow,
                    contentDescription = null,
                    tint = leftContent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Crossfade(
                    targetState = isRunning,
                    animationSpec = tween(durationMillis = 220),
                    label = "startStopLeftLabel"
                ) { running ->
                    Text(
                        if (running) stringResource(R.string.dash_force_stop)
                        else stringResource(R.string.s380),
                        color = leftContent,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // ── 右：停止（随分裂进度从右边缘长出来并淡入）──
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(rightWidth)
                .fillMaxHeight()
                .pressScale(pressedScale = 0.97f, enabled = split > 0.6f && !stopInFlight)
                .alpha(split)
                // 停止键可换皮（v2 `assets.stopButton`），但**语义色不许改**：
                // 没图时仍是 Coral；有图时由作者画的图承担底色，文字恒为白色，
                // 位置恒在右侧、恒在「运行中」才出现 —— 危险操作的辨识度不靠颜色也能成立。
                .skinSurface(SkinTileSlots.STOP_BUTTON, Coral, shape)
                .clickable(
                    enabled = split > 0.6f && !stopInFlight,
                    onClick = { haptic(); onStop() }
                )
        ) {
            // 内层固定半宽并贴右：外层宽度增长时文字原地不动、由左向右被"揭开"，
            // 不会随着宽度变化左右滑动。
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(half)
                    .fillMaxHeight(),
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (stopInFlight) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = Color.White,
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        if (stopInFlight) stringResource(R.string.s381) else stringResource(R.string.s382),
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

/** 抽屉下拉框的一项：key 是写回配置用的稳定标识，label/note 只用于展示。 */
private data class SheetOption(val key: String, val label: String, val note: String? = null)

private const val ENV_TERMUX_JAVA = "termux_java"
private const val ENV_FCL_JAVA = "fcl_java"
private const val ENV_PROOT_JAVA = "proot_java"
private const val ENV_PHP = "php"

/**
 * 通用下拉行：灰底胶囊 + 右侧箭头，点开 [DropdownMenu]。
 *
 * 与卡片里核心选择的行内样式同源（FieldGray + Indigo 文字），保持视觉一致。
 */
@Composable
private fun SheetDropdownRow(
    label: String,
    selectedLabel: String,
    options: List<SheetOption>,
    selectedKey: String,
    enabled: Boolean,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(label, color = Muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Box(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(FieldGray)
                    .alpha(if (enabled) 1f else 0.5f)
                    .clickable(enabled = enabled) { expanded = true }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    selectedLabel,
                    color = Indigo,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    Icons.Outlined.KeyboardArrowDown,
                    contentDescription = null,
                    tint = Indigo,
                    modifier = Modifier.size(18.dp)
                )
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false }
            ) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(
                                    option.label,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (option.key == selectedKey) Indigo
                                    else MaterialTheme.colorScheme.onSurface
                                )
                                option.note?.let { Text(it, color = Muted, fontSize = 10.sp) }
                            }
                        },
                        onClick = {
                            expanded = false
                            onSelect(option.key)
                        }
                    )
                }
            }
        }
    }
}

/** 抽屉里的开关行：左标题 + 说明，右开关。 */
@Composable
private fun SheetSwitchRow(
    title: String,
    note: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .alpha(if (enabled) 1f else 0.5f),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(note, color = Muted, fontSize = 10.sp)
        }
        Spacer(Modifier.width(10.dp))
        McSwitch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

/**
 * 启动设置抽屉（Bottom Sheet）。
 *
 * 承载原先「服务控制」卡片里的运行环境选择与「高级启动选项」卡片里的自定义启动命令，
 * 外加运行模式、崩溃自动重启、跳过启动中进度。顺序固定为：
 * ① 运行环境 → ② 版本 → ③ JVM 内存上限 → ④ 自定义启动命令 → ⑤ 崩溃自动重启 → ⑥ 跳过启动中进度。
 *
 * 版本选择按运行环境**互不混用**：选 Termux Java 只列 Termux 的版本，选 FCL Java
 * 只列 FCL 已发布的版本（上游没有 8/11），选 PHP 只列 PHP。改动一律走
 * [McViewModel.applyRuntimeSelection] 一次原子写入 —— 拆成多次 set 会被 config 的
 * 300ms 落盘 debounce 互相覆盖。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StartSettingsSheet(
    vm: McViewModel,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    // 必须先把下滑动画播完再移除组件：ModalBottomSheet 不会自己退场，
    // 直接 onDismiss() 会让抽屉"啪"地消失。
    val closeSheet: () -> Unit = {
        scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
    }

    val runtimeKind by remember(vm) { vm.config.map { it.runtimeKind }.distinctUntilChanged() }.collectAsState(initial = RuntimeKind.Java)
    val selectedJavaRuntime by remember(vm) { vm.config.map { it.selectedJavaRuntime }.distinctUntilChanged() }.collectAsState(initial = JavaRuntime.Default)
    val selectedPhpVersion by remember(vm) { vm.config.map { it.selectedPhpVersion }.distinctUntilChanged() }.collectAsState(initial = PhpVersion.Default)
    val installedJava by vm.installedJava.collectAsState()
    val installedPhp by vm.installedPhp.collectAsState()
    val prootDistro by remember(vm) { vm.config.map { it.prootDistro }.distinctUntilChanged() }.collectAsState(initial = ProotDistro.Default)
    val customCommandEnabled by remember(vm) { vm.config.map { it.advancedCustomCommandEnabled }.distinctUntilChanged() }.collectAsState(initial = false)
    val customCommand by remember(vm) { vm.config.map { it.advancedCustomCommand }.distinctUntilChanged() }.collectAsState(initial = "")
    val autoRestartOnCrash by remember(vm) { vm.config.map { it.autoRestartOnCrash }.distinctUntilChanged() }.collectAsState(initial = false)
    val skipStartupProgress by remember(vm) { vm.config.map { it.skipStartupProgress }.distinctUntilChanged() }.collectAsState(initial = false)
    val maxHeapMb by remember(vm) { vm.config.map { it.maxHeapMb }.distinctUntilChanged() }.collectAsState(initial = 1024)
    val mobileJvmOptimizationsEnabled by remember(vm) { vm.config.map { it.mobileJvmOptimizationsEnabled }.distinctUntilChanged() }.collectAsState(initial = true)
    val isRunning by remember(vm) { vm.serverState.map { it.isRunning }.distinctUntilChanged() }.collectAsState(initial = false)

    val installedLabel = stringResource(R.string.dash_java_installed)
    val notInstalledLabel = stringResource(R.string.dash_java_not_installed)
    // 打开抽屉时刷新一次已装列表：版本下拉里的「已安装/未安装」必须是最新的，
    // 否则刚在依赖页装完的版本会显示成未安装。
    LaunchedEffect(Unit) {
        vm.refreshJava()
        vm.refreshPhp()
    }
    // 运行环境与启动命令只在启动那一刻读一次 config，运行中改动无法生效，
    // 因此运行中一律置灰（而不是骗用户"改了就好"）。
    val editable = !isRunning

    val envKey = when {
        runtimeKind == RuntimeKind.Php -> ENV_PHP
        selectedJavaRuntime.vendor == JavaVendor.Fcl -> ENV_FCL_JAVA
        // Proot 来源必须单独成一项。此前没有这一支，于是选了 Proot 的用户
        // 打开抽屉会看到「Termux Java」被选中，而版本列表又是 Termux 的那一份 ——
        // 界面显示的来源与实际运行的来源不一致。
        selectedJavaRuntime.vendor == JavaVendor.Proot -> ENV_PROOT_JAVA
        // 历史配置可能是 Termux + Java 8（它实际跑在容器里）。这里按实际链路
        // 归到 Proot 那一项，而不是让用户在「Termux Java」下看到一个
        // 已经不再列出的版本。
        isProotGuestRuntime(selectedJavaRuntime.vendor, selectedJavaRuntime.version) -> ENV_PROOT_JAVA
        else -> ENV_TERMUX_JAVA
    }

    val envOptions = listOf(
        SheetOption(ENV_TERMUX_JAVA, stringResource(R.string.dash_env_termux_java)),
        SheetOption(ENV_FCL_JAVA, stringResource(R.string.dash_env_fcl_java)),
        SheetOption(ENV_PROOT_JAVA, stringResource(R.string.dash_env_proot_java)),
        SheetOption(ENV_PHP, stringResource(R.string.dash_env_php))
    )

    val versionLabel: String
    val versionOptions: List<SheetOption>
    val versionKey: String
    when (envKey) {
        ENV_PHP -> {
            versionLabel = stringResource(R.string.dash_env_version_php)
            versionKey = selectedPhpVersion.name
            versionOptions = PhpVersion.entries.map { version ->
                SheetOption(
                    key = version.name,
                    label = version.displayName,
                    note = if (version in installedPhp) installedLabel else notInstalledLabel
                )
            }
        }
        ENV_FCL_JAVA -> {
            versionLabel = stringResource(R.string.dash_env_version_fcl_java)
            versionKey = selectedJavaRuntime.version.name
            versionOptions = JavaVendor.Fcl.versions.map { version ->
                SheetOption(
                    key = version.name,
                    label = version.displayName,
                    note = if (JavaRuntime(JavaVendor.Fcl, version) in installedJava) installedLabel else notInstalledLabel
                )
            }
        }
        ENV_PROOT_JAVA -> {
            versionLabel = stringResource(R.string.dash_env_version_proot_java)
            versionKey = selectedJavaRuntime.version.name
            // 只列**当前发行版确实提供**的版本。列并集会出现「看得到但装不上」的项
            // （focal 没有 Java 21、jammy 没有 Java 8），点下去 apt 只会报
            // 「Unable to locate package」，用户无法理解为什么。
            versionOptions = prootDistro.availableJavaVersions.map { version ->
                SheetOption(
                    key = version.name,
                    label = version.displayName,
                    note = if (JavaRuntime(JavaVendor.Proot, version) in installedJava) {
                        installedLabel
                    } else {
                        notInstalledLabel
                    }
                )
            }
        }
        else -> {
            versionLabel = stringResource(R.string.dash_env_version_termux_java)
            versionKey = selectedJavaRuntime.version.name
            versionOptions = JavaVendor.Termux.versions.map { version ->
                SheetOption(
                    key = version.name,
                    label = version.displayName,
                    note = if (JavaRuntime(JavaVendor.Termux, version) in installedJava) installedLabel else notInstalledLabel
                )
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        // 明显的暗色遮罩：抽屉是"浮在原页面之上"的一层，顶部留出的那部分原页面必须被压暗。
        scrimColor = Color.Black.copy(alpha = 0.5f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = McSpacing.Page)
                .padding(bottom = McSpacing.Page)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.s395),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        stringResource(R.string.dash_start_settings_subtitle),
                        color = Muted,
                        fontSize = 10.sp
                    )
                }
                TextButton(onClick = closeSheet) {
                    Text(stringResource(R.string.s73), color = Indigo, fontWeight = FontWeight.Bold)
                }
            }

            if (isRunning) {
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.env_java_running_block), color = Coral, fontSize = 10.sp)
            }

            Spacer(Modifier.height(10.dp))

            // ① 运行环境
            SheetDropdownRow(
                label = stringResource(R.string.dash_runtime_env),
                selectedLabel = envOptions.first { it.key == envKey }.label,
                options = envOptions,
                selectedKey = envKey,
                enabled = editable
            ) { key ->
                val php = selectedPhpVersion
                when (key) {
                    ENV_PHP -> vm.applyRuntimeSelection(RuntimeKind.Php, selectedJavaRuntime, php)
                    ENV_FCL_JAVA -> vm.applyRuntimeSelection(
                        RuntimeKind.Java, JavaRuntime(JavaVendor.Fcl, selectedJavaRuntime.version), php
                    )
                    // 切到 Proot 时把版本对齐到当前发行版：从 FCL/Termux 切过来时
                    // 手上可能是 Java 25（两个发行版都没有），必须落到一个装得上的版本。
                    ENV_PROOT_JAVA -> vm.applyRuntimeSelection(
                        RuntimeKind.Java,
                        JavaRuntime(JavaVendor.Proot, selectedJavaRuntime.version),
                        php,
                        prootDistro = prootDistro
                    )
                    else -> vm.applyRuntimeSelection(
                        RuntimeKind.Java, JavaRuntime(JavaVendor.Termux, selectedJavaRuntime.version), php
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // ①b 发行版：只在选了 PRoot 容器时出现。
            // 放在版本之前，因为它决定版本列表 —— 顺序反了会让人以为「换了发行版
            // 版本却没变」是 bug（实际是被自动对齐到了一个该发行版提供的版本）。
            if (envKey == ENV_PROOT_JAVA) {
                SheetDropdownRow(
                    label = stringResource(R.string.dash_env_distro_label),
                    selectedLabel = prootDistro.displayName,
                    options = ProotDistro.entries.map { SheetOption(it.name, it.displayName) },
                    selectedKey = prootDistro.name,
                    enabled = editable
                ) { key ->
                    val picked = ProotDistro.fromName(key) ?: return@SheetDropdownRow
                    // 换发行版必须同时重新挑版本：focal 与 jammy 的可用版本不同，
                    // 沿用旧版本会写出一个该发行版装不上的组合。
                    vm.applyRuntimeSelection(
                        RuntimeKind.Java,
                        JavaRuntime(JavaVendor.Proot, selectedJavaRuntime.version),
                        selectedPhpVersion,
                        prootDistro = picked
                    )
                }
                Spacer(Modifier.height(12.dp))
            }

            // ② 版本（随运行环境切换，三者互不混用）
            SheetDropdownRow(
                label = versionLabel,
                selectedLabel = versionOptions.firstOrNull { it.key == versionKey }?.label ?: "",
                options = versionOptions,
                selectedKey = versionKey,
                enabled = editable
            ) { key ->
                val php = selectedPhpVersion
                when (envKey) {
                    ENV_PHP -> PhpVersion.fromName(key)?.let { picked ->
                        vm.applyRuntimeSelection(RuntimeKind.Php, selectedJavaRuntime, picked)
                    }
                    ENV_FCL_JAVA -> JavaVersion.entries.firstOrNull { it.name == key }?.let { picked ->
                        vm.applyRuntimeSelection(
                            RuntimeKind.Java,
                            JavaRuntime(JavaVendor.Fcl, picked),
                            php
                        )
                    }
                    ENV_PROOT_JAVA -> JavaVersion.entries.firstOrNull { it.name == key }?.let { picked ->
                        vm.applyRuntimeSelection(
                            RuntimeKind.Java,
                            JavaRuntime(JavaVendor.Proot, picked),
                            php,
                            prootDistro = prootDistro
                        )
                    }
                    else -> JavaVersion.entries.firstOrNull { it.name == key }?.let { picked ->
                        vm.applyRuntimeSelection(
                            RuntimeKind.Java,
                            JavaRuntime(JavaVendor.Termux, picked),
                            php
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            // ③ JVM 内存上限（原在设置页，现统一收到启动设置里：它本来就是启动参数 -Xmx）
            Text(
                stringResource(R.string.s1003),
                color = Muted,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            DebouncedTextField(
                value = maxHeapMb.toString(),
                onValueChange = { value ->
                    // 范围 256–65536 MB。超界**不写回**，只提示：
                    // 旧实现在每次防抖回调里 coerceIn 并落盘，于是清空后打第一位「4」
                    // 停顿超过 300ms 就会被夹成 256 写回输入框，后续数字接在 256 后面
                    // （「4096」变成「2560」/「25604」），最终以错误的 -Xmx 启动。
                    val raw = value.toIntOrNull()
                    if (raw != null) {
                        if (raw < 256 || raw > 65536) {
                            android.widget.Toast.makeText(
                                context,
                                context.getString(R.string.set_max_heap_range_hint),
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            vm.setMaxHeap(raw)
                        }
                    }
                },
                sanitize = { it.filter(Char::isDigit) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.s1006), fontSize = 11.sp) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp)
            )
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.s1004),
                color = Muted,
                fontSize = 10.sp
            )
            Spacer(Modifier.height(2.dp))
            Text(
                stringResource(R.string.s1005),
                color = Coral,
                fontSize = 10.sp
            )

            Spacer(Modifier.height(14.dp))

            // ③b 移动端 JVM 优化（仅 Java 运行环境显示，默认开启，动态提示当前生效项）
            if (runtimeKind == RuntimeKind.Java) {
                val activeMobileOpts = remember(selectedJavaRuntime.version, mobileJvmOptimizationsEnabled) {
                    com.mineserve.mobile.runtime.activeMobileJvmOptimizations(
                        javaVersion = selectedJavaRuntime.version,
                        enabled = mobileJvmOptimizationsEnabled
                    )
                }
                val hasCompactHeaders = com.mineserve.mobile.runtime.MobileJvmOptimization.CompactObjectHeaders in activeMobileOpts
                val hasDisableZipMmap = com.mineserve.mobile.runtime.MobileJvmOptimization.DisableZipMmap in activeMobileOpts
                val mobileOptNote = when {
                    !mobileJvmOptimizationsEnabled -> stringResource(R.string.dash_jvm_opt_disabled_note)
                    hasCompactHeaders && hasDisableZipMmap -> stringResource(R.string.dash_jvm_opt_active_both)
                    hasCompactHeaders -> stringResource(R.string.dash_jvm_opt_active_compact_headers)
                    hasDisableZipMmap -> stringResource(R.string.dash_jvm_opt_active_zip_mmap)
                    else -> stringResource(R.string.dash_jvm_opt_standby_note)
                }
                SheetSwitchRow(
                    title = stringResource(R.string.dash_jvm_opt_title),
                    note = mobileOptNote,
                    checked = mobileJvmOptimizationsEnabled,
                    enabled = editable,
                    onCheckedChange = vm::setMobileJvmOptimizationsEnabled
                )
                Spacer(Modifier.height(10.dp))
            }

            // ④ 自定义启动命令
            SheetSwitchRow(
                title = stringResource(R.string.dash_custom_command_title),
                note = stringResource(R.string.dash_custom_command_note),
                checked = customCommandEnabled,
                enabled = editable,
                onCheckedChange = { enabled ->
                    vm.updateConfig { it.copy(advancedCustomCommandEnabled = enabled) }
                }
            )
            AnimatedVisibility(
                visible = customCommandEnabled,
                enter = fadeIn(tween(180)) + expandVertically(tween(220)),
                exit = fadeOut(tween(140)) + shrinkVertically(tween(180))
            ) {
                Column {
                    Spacer(Modifier.height(4.dp))
                    DebouncedTextField(
                        value = customCommand,
                        onValueChange = { value ->
                            vm.updateConfig { it.copy(advancedCustomCommand = value) }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.dash_custom_command_label), fontSize = 11.sp) },
                        placeholder = {
                            Text(
                                stringResource(R.string.dash_custom_command_placeholder),
                                fontSize = 11.sp,
                                color = Muted
                            )
                        },
                        minLines = 3,
                        maxLines = 6,
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp)
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // ⑤ 崩溃自动重启
            SheetSwitchRow(
                title = stringResource(R.string.s396),
                note = stringResource(R.string.s397),
                checked = autoRestartOnCrash,
                onCheckedChange = { vm.setAutoRestart(it) }
            )

            Spacer(Modifier.height(6.dp))

            // ⑥ 跳过启动中进度
            SheetSwitchRow(
                title = stringResource(R.string.dash_skip_startup_progress),
                note = stringResource(R.string.dash_skip_startup_progress_note),
                checked = skipStartupProgress,
                onCheckedChange = { vm.setSkipStartupProgress(it) }
            )
        }
    }
}

// ════════════════════════════════════════════════════════════════════════════
// 预览（Android Studio Design 面板专用）：只被 @Preview 调用，release 由 R8 裁掉
// ════════════════════════════════════════════════════════════════════════════

@Preview(name = "StartStopBar · 运行中", showBackground = true)
@Preview(name = "StartStopBar · 运行中 (Dark)", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PreviewStartStopBarRunning() {
    PreviewPane {
        StartStopBar(
            isRunning = true,
            startEnabled = false,
            stopInFlight = false,
            forceStopInFlight = false,
            onStart = {},
            onStop = {},
            onForceStop = {}
        )
    }
}

@Preview(name = "StartStopBar · 已停止", showBackground = true)
@Preview(name = "StartStopBar · 已停止 (Dark)", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PreviewStartStopBarIdle() {
    PreviewPane {
        StartStopBar(
            isRunning = false,
            startEnabled = true,
            stopInFlight = false,
            forceStopInFlight = false,
            onStart = {},
            onStop = {},
            onForceStop = {}
        )
    }
}

@Preview(name = "SheetRow · Light", showBackground = true)
@Preview(name = "SheetRow · Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PreviewSheetRows() {
    PreviewPane {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            SheetSwitchRow(
                title = "崩溃后自动重启",
                note = "进程异常退出时重新拉起",
                checked = true,
                onCheckedChange = {}
            )
            SheetDropdownRow(
                label = "Java 运行时",
                selectedLabel = "Termux Java 17",
                options = listOf(
                    SheetOption(ENV_TERMUX_JAVA, "Termux Java 17"),
                    SheetOption(ENV_PROOT_JAVA, "PRoot JDK 17")
                ),
                selectedKey = ENV_TERMUX_JAVA,
                enabled = true,
                onSelect = {}
            )
        }
    }
}
