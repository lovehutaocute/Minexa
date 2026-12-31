package com.mineserve.mobile.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RocketLaunch
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.ui.McSurfaceCard
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.pageSurface
import com.mineserve.mobile.ui.theme.Amber
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.LocalSkin
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.Muted
import com.mineserve.mobile.ui.vm.CoreRecommendation
import com.mineserve.mobile.ui.vm.EnvReadinessInfo
import com.mineserve.mobile.ui.vm.GuidedSetupDraft
import com.mineserve.mobile.ui.vm.GuidedSetupLogic
import com.mineserve.mobile.ui.vm.RamRecommendation
import com.mineserve.mobile.ui.vm.SetupAudience
import com.mineserve.mobile.ui.vm.SetupExecutionStage
import com.mineserve.mobile.ui.vm.SetupExecutionState
import com.mineserve.mobile.ui.vm.SetupPlaystyle
import com.mineserve.mobile.ui.vm.SetupStep
import com.mineserve.mobile.ui.vm.SetupTunnelChoice
import com.mineserve.mobile.ui.vm.VersionCompatibility
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.roundToInt

/**
 * 引导式开服向导（承载于底栏特色「建服」Tab，支持一键切换到完整保留的旧版下载页）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GuidedSetupScreen(
    vm: McViewModel,
    onSwitchToLegacy: () -> Unit,
    onGoDashboard: () -> Unit,
    onOpenInstalledCores: () -> Unit
) {
    val availableVersions by vm.availableVersions.collectAsState()
    val isLoadingVersions by vm.isLoadingVersions.collectAsState()
    val execution by vm.guidedSetupExecution.collectAsState()
    val installedJava by vm.installedJava.collectAsState()
    val installedPhp by vm.installedPhp.collectAsState()
    val bdsEnvStatus by vm.bdsEnvStatus.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    val ramRec = remember { vm.computeDeviceRamRecommendation() }

    var stepIndex by rememberSaveable { mutableIntStateOf(0) }
    var audienceOrd by rememberSaveable { mutableIntStateOf(SetupAudience.CrossPlay.ordinal) }
    var playstyleOrd by rememberSaveable { mutableIntStateOf(SetupPlaystyle.Plugins.ordinal) }
    var coreName by rememberSaveable { mutableStateOf(ServerCore.Paper.name) }
    var selectedVersion by rememberSaveable { mutableStateOf("") }
    var serverName by rememberSaveable { mutableStateOf("") }
    var motd by rememberSaveable { mutableStateOf("§a欢迎来到我的 Minecraft 世界！") }
    var maxHeapMb by rememberSaveable { mutableIntStateOf(ramRec.recommendedMb) }
    var gamemode by rememberSaveable { mutableStateOf("survival") }
    var difficulty by rememberSaveable { mutableStateOf("normal") }
    var maxPlayers by rememberSaveable { mutableIntStateOf(10) }
    var onlineMode by rememberSaveable { mutableStateOf(true) }
    var tunnelOrd by rememberSaveable { mutableIntStateOf(SetupTunnelChoice.LocalOnly.ordinal) }
    var enableGeyserHint by rememberSaveable { mutableStateOf(true) }
    var applyMobilePerfPreset by rememberSaveable { mutableStateOf(true) }
    var autoPrepareEnv by rememberSaveable { mutableStateOf(true) }

    val currentStep = SetupStep.entries.getOrElse(stepIndex) { SetupStep.Audience }
    val audience = SetupAudience.entries.getOrElse(audienceOrd) { SetupAudience.CrossPlay }
    val playstyle = SetupPlaystyle.entries.getOrElse(playstyleOrd) { SetupPlaystyle.Plugins }
    val selectedCore = remember(coreName) {
        ServerCore.entries.firstOrNull { it.name == coreName } ?: ServerCore.Paper
    }
    val tunnelChoice = SetupTunnelChoice.entries.getOrElse(tunnelOrd) { SetupTunnelChoice.LocalOnly }

    val recommendedCores = remember(audience, playstyle) {
        GuidedSetupLogic.recommendedCoresFor(audience, playstyle)
    }

    // 切换玩家端或玩法时，如果当前核心不在推荐列表中则自动切到首推核心
    LaunchedEffect(audience, playstyle) {
        if (recommendedCores.none { it.core == selectedCore }) {
            coreName = recommendedCores.first().core.name
            selectedVersion = ""
        }
    }

    // 进入核心步骤或切换核心时拉取版本列表
    LaunchedEffect(selectedCore, currentStep) {
        if (currentStep == SetupStep.CoreAndVersion || selectedVersion.isBlank()) {
            vm.selectCore(selectedCore)
            vm.loadVersions(selectedCore)
        }
    }

    val evaluatedVersions = remember(selectedCore, availableVersions, audience) {
        GuidedSetupLogic.evaluateVersions(selectedCore, availableVersions, audience)
    }

    // 列表加载完毕后自动选中首推稳定版
    LaunchedEffect(evaluatedVersions) {
        if (evaluatedVersions.isNotEmpty() && evaluatedVersions.none { it.version == selectedVersion && it.compatible }) {
            val firstBest = evaluatedVersions.firstOrNull { it.recommended }
                ?: evaluatedVersions.firstOrNull { it.compatible }
                ?: evaluatedVersions.first()
            selectedVersion = firstBest.version
        }
    }

    val envReadiness = remember(selectedCore, selectedVersion, installedJava, installedPhp, bdsEnvStatus) {
        vm.checkGuidedEnvReadiness(selectedCore, selectedVersion)
    }

    val currentDraft = GuidedSetupDraft(
        audience = audience,
        playstyle = playstyle,
        core = selectedCore,
        version = selectedVersion,
        serverName = serverName.ifBlank { "${selectedCore.displayName} ${selectedVersion}".trim() },
        motd = motd,
        maxHeapMb = maxHeapMb,
        gamemode = gamemode,
        difficulty = difficulty,
        maxPlayers = maxPlayers,
        onlineMode = onlineMode,
        tunnelChoice = tunnelChoice,
        enableGeyserHint = enableGeyserHint,
        applyMobilePerfPreset = applyMobilePerfPreset,
        autoPrepareEnv = autoPrepareEnv
    )

    LaunchedEffect(Unit) {
        vm.messageFlow.collectLatest { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        vm.errorFlow.collectLatest { snackbarHostState.showSnackbar(it) }
    }

    val isExecuting = execution.stage != SetupExecutionStage.Idle

    Scaffold(
        containerColor = pageSurface(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0.dp)
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .statusBarsPadding()
        ) {
            // 顶部标题栏 + 切换到旧版下载页按钮
            GuidedTopBar(
                isExecuting = isExecuting,
                onSwitchToLegacy = onSwitchToLegacy
            )

            if (isExecuting) {
                SetupExecutionPanel(
                    state = execution,
                    onCancel = { vm.cancelGuidedSetup() },
                    onRetry = { vm.executeGuidedSetup(currentDraft) },
                    onStartNow = {
                        vm.resetGuidedSetup()
                        vm.startServer()
                        onGoDashboard()
                    },
                    onGoDashboard = {
                        vm.resetGuidedSetup()
                        onGoDashboard()
                    },
                    onCreateAnother = {
                        vm.resetGuidedSetup()
                        stepIndex = 0
                        serverName = ""
                    }
                )
            } else {
                // 4 段分组进度条
                StepProgressHeader(
                    currentStep = currentStep,
                    onJumpStep = { target ->
                        if (target.index <= currentStep.index) stepIndex = target.index
                    }
                )
                HorizontalDivider(color = Line.copy(alpha = 0.65f), thickness = 0.8.dp)

                // 中间滚动内容区
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (currentStep) {
                        SetupStep.Audience -> StepAudienceContent(
                            audience = audience,
                            playstyle = playstyle,
                            onSelectAudience = { audienceOrd = it.ordinal },
                            onSelectPlaystyle = { playstyleOrd = it.ordinal },
                            onOpenInstalledCores = onOpenInstalledCores
                        )

                        SetupStep.CoreAndVersion -> StepCoreAndVersionContent(
                            recommendedCores = recommendedCores,
                            selectedCore = selectedCore,
                            versions = evaluatedVersions,
                            selectedVersion = selectedVersion,
                            isLoadingVersions = isLoadingVersions,
                            envReadiness = envReadiness,
                            autoPrepareEnv = autoPrepareEnv,
                            onSelectCore = {
                                coreName = it.name
                                selectedVersion = ""
                            },
                            onSelectVersion = { selectedVersion = it },
                            onReloadVersions = { vm.loadVersions(selectedCore, force = true) },
                            onToggleAutoPrepareEnv = { autoPrepareEnv = it }
                        )

                        SetupStep.IdentityAndRules -> StepIdentityAndRulesContent(
                            audience = audience,
                            playstyle = playstyle,
                            core = selectedCore,
                            serverName = serverName,
                            motd = motd,
                            maxHeapMb = maxHeapMb,
                            ramRec = ramRec,
                            gamemode = gamemode,
                            difficulty = difficulty,
                            maxPlayers = maxPlayers,
                            onlineMode = onlineMode,
                            onServerNameChange = { serverName = it },
                            onMotdChange = { motd = it },
                            onMaxHeapChange = { maxHeapMb = it },
                            onGamemodeChange = { gamemode = it },
                            onDifficultyChange = { difficulty = it },
                            onMaxPlayersChange = { maxPlayers = it },
                            onOnlineModeChange = { onlineMode = it }
                        )

                        SetupStep.NetworkAndExtras -> StepNetworkAndExtrasContent(
                            audience = audience,
                            core = selectedCore,
                            tunnelChoice = tunnelChoice,
                            enableGeyserHint = enableGeyserHint,
                            applyMobilePerfPreset = applyMobilePerfPreset,
                            onSelectTunnel = { tunnelOrd = it.ordinal },
                            onToggleGeyserHint = { enableGeyserHint = it },
                            onToggleMobilePerf = { applyMobilePerfPreset = it }
                        )

                        SetupStep.ReviewAndCreate -> StepReviewContent(
                            draft = currentDraft,
                            envReadiness = envReadiness,
                            onJumpToStep = { stepIndex = it.index }
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                }

                // 底部固定操作栏
                GuidedBottomBar(
                    currentStep = currentStep,
                    canProceed = when (currentStep) {
                        SetupStep.CoreAndVersion -> selectedVersion.isNotBlank()
                        else -> true
                    },
                    onPrev = { currentStep.prev()?.let { stepIndex = it.index } },
                    onNext = {
                        if (currentStep == SetupStep.ReviewAndCreate) {
                            vm.executeGuidedSetup(currentDraft)
                        } else {
                            if (currentStep == SetupStep.CoreAndVersion && serverName.isBlank()) {
                                serverName = "${selectedCore.displayName} $selectedVersion".trim()
                            }
                            currentStep.next()?.let { stepIndex = it.index }
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun GuidedTopBar(
    isExecuting: Boolean,
    onSwitchToLegacy: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Outlined.AutoAwesome,
            contentDescription = null,
            tint = Indigo,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "引导式开服",
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "5 步轻松搭好你的专属服务器",
                fontSize = 11.5.sp,
                color = Muted
            )
        }
        if (!isExecuting) {
            Surface(
                onClick = onSwitchToLegacy,
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                border = BorderStroke(0.8.dp, Line)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SwapHoriz,
                        contentDescription = null,
                        tint = Muted,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "旧版下载页",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

@Composable
private fun StepProgressHeader(
    currentStep: SetupStep,
    onJumpStep: (SetupStep) -> Unit
) {
    val groups = listOf("意图", "核心与版本", "配置", "确认创建")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        groups.forEachIndexed { idx, label ->
            val active = idx == currentStep.groupIndex
            val done = idx < currentStep.groupIndex
            val barColor = when {
                active -> Indigo
                done -> Mint
                else -> Line
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(enabled = done) {
                        val firstOfGroup = SetupStep.entries.firstOrNull { it.groupIndex == idx }
                        if (firstOfGroup != null) onJumpStep(firstOfGroup)
                    }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(barColor)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = label,
                    fontSize = 10.5.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    color = if (active) Indigo else if (done) Mint else Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepAudienceContent(
    audience: SetupAudience,
    playstyle: SetupPlaystyle,
    onSelectAudience: (SetupAudience) -> Unit,
    onSelectPlaystyle: (SetupPlaystyle) -> Unit,
    onOpenInstalledCores: () -> Unit
) {
    Text(
        text = "你的朋友们用什么设备玩？",
        fontSize = 20.sp,
        fontWeight = FontWeight.Bold
    )
    Text(
        text = "告诉我们玩家设备，Minexa 会自动避坑并推荐最合适的核心与配置。",
        fontSize = 13.sp,
        color = Muted
    )

    AudienceOptionCard(
        icon = Icons.Outlined.Devices,
        title = "Java + 基岩跨平台互通",
        badge = "最受欢迎",
        description = "电脑 Java 版和手机/主机基岩版一起玩同一个世界",
        selected = audience == SetupAudience.CrossPlay,
        onClick = { onSelectAudience(SetupAudience.CrossPlay) }
    )
    AudienceOptionCard(
        icon = Icons.Outlined.Smartphone,
        title = "仅基岩版（手机 / 平板 / 主机）",
        badge = "官方 BDS",
        description = "原生基岩版体验，支持官方 BDS、PowerNukkitX 与 PocketMine",
        selected = audience == SetupAudience.BedrockOnly,
        onClick = { onSelectAudience(SetupAudience.BedrockOnly) }
    )
    AudienceOptionCard(
        icon = Icons.Outlined.Computer,
        title = "仅 Java 版（电脑端）",
        badge = "模组 / 生电",
        description = "支持 Paper 插件、Fabric/NeoForge/Forge 模组与原版生电",
        selected = audience == SetupAudience.JavaOnly,
        onClick = { onSelectAudience(SetupAudience.JavaOnly) }
    )

    // 动态影响说明卡片
    val impactBullets = when (audience) {
        SetupAudience.CrossPlay -> listOf(
            "底层运行 Java 高性能核心，配合 Geyser 插件让基岩玩家直接加入",
            "基岩与 Java 玩家共用同一个世界，开服后可在插件页一键安装 Geyser",
            "自定义模组方块在基岩客户端上可能无法显示，推荐优先使用服务端插件"
        )
        SetupAudience.BedrockOnly -> listOf(
            "推荐官方 BDS 核心：原版红石、生物与附加包（.mcpack）兼容性最佳",
            "所有手机、平板与 Win10 基岩版可直接通过端口 19132 加入"
        )
        SetupAudience.JavaOnly -> listOf(
            "仅 Java 版玩家可加入，可自由选择插件端、原版端或大型模组加载器",
            "之后随时可以在「服务器 → 插件」中补充跨平台互通能力"
        )
    }
    McSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Info, null, tint = Indigo, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("这意味着什么", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            impactBullets.forEach { bullet ->
                Text("• $bullet", fontSize = 12.sp, color = Muted, lineHeight = 17.sp)
            }
        }
    }

    if (audience != SetupAudience.BedrockOnly) {
        Spacer(Modifier.height(2.dp))
        Text("想怎么玩？（决定推荐核心）", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                SetupPlaystyle.Plugins to "插件生存（推荐）",
                SetupPlaystyle.Survival to "纯净原版 / 生电",
                SetupPlaystyle.Modded to "模组冒险"
            ).forEach { (style, label) ->
                FilterChip(
                    selected = playstyle == style,
                    onClick = { onSelectPlaystyle(style) },
                    label = { Text(label, fontSize = 12.5.sp) }
                )
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        TextButton(onClick = onOpenInstalledCores) {
            Text("查看已安装的服务器 →", fontSize = 12.5.sp, color = Indigo)
        }
    }
}

@Composable
private fun AudienceOptionCard(
    icon: ImageVector,
    title: String,
    badge: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val borderColor = if (selected) Indigo else Line
    val bgColor = if (selected) IndigoSoft.copy(alpha = if (LocalSkin.current.isDark) 0.25f else 0.55f)
    else MaterialTheme.colorScheme.surface
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        border = BorderStroke(if (selected) 1.6.dp else 1.dp, borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) Indigo else MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) Color.White else Muted,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = badge,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) Indigo else Muted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (selected) Indigo.copy(alpha = 0.14f) else Line.copy(alpha = 0.4f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(text = description, fontSize = 12.sp, color = Muted, lineHeight = 16.sp)
            }
            if (selected) {
                Spacer(Modifier.width(6.dp))
                Icon(Icons.Outlined.CheckCircle, null, tint = Indigo, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepCoreAndVersionContent(
    recommendedCores: List<CoreRecommendation>,
    selectedCore: ServerCore,
    versions: List<VersionCompatibility>,
    selectedVersion: String,
    isLoadingVersions: Boolean,
    envReadiness: EnvReadinessInfo,
    autoPrepareEnv: Boolean,
    onSelectCore: (ServerCore) -> Unit,
    onSelectVersion: (String) -> Unit,
    onReloadVersions: () -> Unit,
    onToggleAutoPrepareEnv: (Boolean) -> Unit
) {
    var showOtherCores by rememberSaveable { mutableStateOf(false) }
    var showAllVersions by rememberSaveable { mutableStateOf(false) }

    Text("选择核心与版本", fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Text("已为你优先置顶最推荐的组合，并自动检测运行环境。", fontSize = 13.sp, color = Muted)

    val primary = recommendedCores.firstOrNull()
    val others = recommendedCores.drop(1)

    if (primary != null) {
        CoreChoiceRow(
            rec = primary,
            selected = selectedCore == primary.core,
            onClick = { onSelectCore(primary.core) }
        )
    }

    if (others.isNotEmpty()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { showOtherCores = !showOtherCores }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "查看其他 ${others.size} 个可选核心",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = Indigo,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = if (showOtherCores) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                tint = Indigo,
                modifier = Modifier.size(18.dp)
            )
        }
        AnimatedVisibility(visible = showOtherCores || others.any { it.core == selectedCore }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                others.forEach { rec ->
                    CoreChoiceRow(
                        rec = rec,
                        selected = selectedCore == rec.core,
                        onClick = { onSelectCore(rec.core) }
                    )
                }
            }
        }
    }

    // 版本选择区块
    McSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${selectedCore.displayName} 版本",
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = onReloadVersions,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Icon(Icons.Outlined.Refresh, null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("刷新", fontSize = 12.sp)
                }
            }

            if (isLoadingVersions && versions.isEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(vertical = 8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text("正在拉取可用版本列表…", fontSize = 12.5.sp, color = Muted)
                }
            } else if (versions.isEmpty()) {
                Text(
                    text = "暂未获取到版本列表，请检查网络后点击右上角刷新。",
                    fontSize = 12.5.sp,
                    color = Coral
                )
            } else {
                val recVer = versions.firstOrNull { it.recommended } ?: versions.first()
                val recSelected = selectedVersion == recVer.version
                Surface(
                    onClick = { if (recVer.compatible) onSelectVersion(recVer.version) },
                    shape = RoundedCornerShape(12.dp),
                    color = if (recSelected) IndigoSoft.copy(alpha = if (LocalSkin.current.isDark) 0.25f else 0.55f)
                    else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(if (recSelected) 1.5.dp else 1.dp, if (recSelected) Indigo else Line),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Minecraft ${recVer.version}",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = recVer.badge ?: "推荐稳定版本",
                                fontSize = 11.5.sp,
                                color = Mint
                            )
                        }
                        if (recSelected) {
                            Icon(Icons.Outlined.CheckCircle, null, tint = Indigo, modifier = Modifier.size(20.dp))
                        }
                    }
                }

                val moreVersions = versions.filterNot { it.version == recVer.version }
                if (moreVersions.isNotEmpty()) {
                    val displayed = if (showAllVersions) moreVersions else moreVersions.take(12)
                    Text("或选择其他版本", fontSize = 12.sp, color = Muted)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        displayed.forEach { item ->
                            val isSel = selectedVersion == item.version
                            Surface(
                                onClick = { if (item.compatible) onSelectVersion(item.version) },
                                enabled = item.compatible,
                                shape = RoundedCornerShape(9.dp),
                                color = when {
                                    isSel -> Indigo
                                    !item.compatible -> Line.copy(alpha = 0.35f)
                                    else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                                },
                                border = BorderStroke(0.8.dp, if (isSel) Indigo else Line)
                            ) {
                                Text(
                                    text = item.version,
                                    fontSize = 12.sp,
                                    fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                    color = when {
                                        isSel -> Color.White
                                        !item.compatible -> Muted.copy(alpha = 0.5f)
                                        else -> MaterialTheme.colorScheme.onSurface
                                    },
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                    if (moreVersions.size > 12) {
                        TextButton(
                            onClick = { showAllVersions = !showAllVersions },
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Text(
                                text = if (showAllVersions) "收起旧版本" else "展开全部 ${moreVersions.size} 个版本",
                                fontSize = 12.sp,
                                color = Indigo
                            )
                        }
                    }
                    val firstIncompatible = moreVersions.firstOrNull { !it.compatible && it.reason != null }
                    if (firstIncompatible != null) {
                        Text(
                            text = "注：灰显版本暂不兼容（${firstIncompatible.reason}）",
                            fontSize = 11.sp,
                            color = Muted
                        )
                    }
                }
            }
        }
    }

    // 运行环境预检卡片（Minexa 独有闭环优势）
    McSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (envReadiness.isReady) Icons.Outlined.CheckCircle else Icons.Outlined.Info,
                contentDescription = null,
                tint = if (envReadiness.isReady) Mint else Amber,
                modifier = Modifier.size(22.dp)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(envReadiness.runtimeLabel, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                Text(envReadiness.detail, fontSize = 12.sp, color = Muted, lineHeight = 16.sp)
            }
            if (!envReadiness.isReady) {
                Switch(
                    checked = autoPrepareEnv,
                    onCheckedChange = onToggleAutoPrepareEnv
                )
            }
        }
    }
}

@Composable
private fun CoreChoiceRow(
    rec: CoreRecommendation,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) IndigoSoft.copy(alpha = if (LocalSkin.current.isDark) 0.25f else 0.5f)
        else MaterialTheme.colorScheme.surface,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) Indigo else Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(rec.core.displayName, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = rec.tag,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (rec.isPrimary) Indigo else Muted,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (rec.isPrimary) Indigo.copy(alpha = 0.14f) else Line.copy(alpha = 0.4f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(rec.description, fontSize = 12.sp, color = Muted, lineHeight = 16.sp)
            }
            if (selected) {
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Outlined.CheckCircle, null, tint = Indigo, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepIdentityAndRulesContent(
    audience: SetupAudience,
    playstyle: SetupPlaystyle,
    core: ServerCore,
    serverName: String,
    motd: String,
    maxHeapMb: Int,
    ramRec: RamRecommendation,
    gamemode: String,
    difficulty: String,
    maxPlayers: Int,
    onlineMode: Boolean,
    onServerNameChange: (String) -> Unit,
    onMotdChange: (String) -> Unit,
    onMaxHeapChange: (Int) -> Unit,
    onGamemodeChange: (String) -> Unit,
    onDifficultyChange: (String) -> Unit,
    onMaxPlayersChange: (Int) -> Unit,
    onOnlineModeChange: (Boolean) -> Unit
) {
    Text("命名、内存与玩法", fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Text("这些参数创建后随时都能在「服务器配置」里修改。", fontSize = 13.sp, color = Muted)

    // 名称 + 快捷建议
    McSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedTextField(
                value = serverName,
                onValueChange = onServerNameChange,
                label = { Text("服务器名称") },
                placeholder = { Text("例如：好友生存服") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                GuidedSetupLogic.defaultNameSuggestions(audience, playstyle).forEach { suggestion ->
                    FilterChip(
                        selected = serverName == suggestion,
                        onClick = { onServerNameChange(suggestion) },
                        label = { Text(suggestion, fontSize = 11.5.sp) }
                    )
                }
            }

            OutlinedTextField(
                value = motd,
                onValueChange = onMotdChange,
                label = { Text("服务器标语（MOTD）") },
                placeholder = { Text("支持 § 颜色码，展示在玩家服务器列表") },
                maxLines = 2,
                modifier = Modifier.fillMaxWidth()
            )
            MotdQuickColorBar(onInsertCode = { code -> onMotdChange(motd + code) })
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF181C24))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                MinecraftMotdText(raw = motd, fontSize = 12.5.sp)
            }
        }
    }

    // 仅 JVM 核心显示内存预设滑块
    val usesJvmRam = core != ServerCore.Bds && core != ServerCore.PocketMine
    if (usesJvmRam) {
        McSurfaceCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("JVM 内存上限", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text(
                        text = "${maxHeapMb} MB（本机约 ${ramRec.totalDeviceMb / 1024} GB）",
                        fontSize = 12.sp,
                        color = Indigo,
                        fontWeight = FontWeight.Bold
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "省电 ${ramRec.lowMb}M" to ramRec.lowMb,
                        "推荐 ${ramRec.recommendedMb}M" to ramRec.recommendedMb,
                        "高性能 ${ramRec.highMb}M" to ramRec.highMb
                    ).forEach { (label, mb) ->
                        FilterChip(
                            selected = maxHeapMb == mb,
                            onClick = { onMaxHeapChange(mb) },
                            label = { Text(label, fontSize = 11.5.sp) }
                        )
                    }
                }
                Slider(
                    value = maxHeapMb.toFloat().coerceIn(512f, ramRec.maxSafeMb.toFloat()),
                    onValueChange = { raw ->
                        val snapped = ((raw / 256f).roundToInt() * 256).coerceIn(512, ramRec.maxSafeMb)
                        onMaxHeapChange(snapped)
                    },
                    valueRange = 512f..ramRec.maxSafeMb.toFloat()
                )
                if (maxHeapMb > ramRec.recommendedMb + 512) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Warning, null, tint = Amber, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "内存偏高时后台可能被系统回收，建议保持在推荐档附近。",
                            fontSize = 11.5.sp,
                            color = Amber
                        )
                    }
                }
            }
        }
    }

    // 玩法规则卡片
    McSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("基础游戏规则", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text("游戏模式", fontSize = 12.sp, color = Muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("survival" to "生存", "creative" to "创造", "adventure" to "冒险").forEach { (v, l) ->
                    FilterChip(
                        selected = gamemode == v,
                        onClick = { onGamemodeChange(v) },
                        label = { Text(l, fontSize = 12.sp) }
                    )
                }
            }

            Text("游戏难度", fontSize = 12.sp, color = Muted)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("peaceful" to "和平", "easy" to "简单", "normal" to "普通", "hard" to "困难").forEach { (v, l) ->
                    FilterChip(
                        selected = difficulty == v,
                        onClick = { onDifficultyChange(v) },
                        label = { Text(l, fontSize = 12.sp) }
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("最大玩家人数", fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text("$maxPlayers 人", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Indigo)
            }
            Slider(
                value = maxPlayers.toFloat(),
                onValueChange = { onMaxPlayersChange(it.roundToInt().coerceIn(2, 50)) },
                valueRange = 2f..50f
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("正版账号验证（online-mode）", fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = if (onlineMode) "开启后仅正版账号可进，皮肤与防盗号最安全"
                        else "已关闭（离线模式）：允许非正版加入，强烈建议同时开启白名单或登录插件",
                        fontSize = 11.5.sp,
                        color = if (onlineMode) Muted else Amber
                    )
                }
                Switch(checked = onlineMode, onCheckedChange = onOnlineModeChange)
            }
        }
    }
}

@Composable
private fun StepNetworkAndExtrasContent(
    audience: SetupAudience,
    core: ServerCore,
    tunnelChoice: SetupTunnelChoice,
    enableGeyserHint: Boolean,
    applyMobilePerfPreset: Boolean,
    onSelectTunnel: (SetupTunnelChoice) -> Unit,
    onToggleGeyserHint: (Boolean) -> Unit,
    onToggleMobilePerf: (Boolean) -> Unit
) {
    Text("联机方式与开服优化", fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Text("直接复用 Minexa 现有联机通道，无需任何绑定或付费。", fontSize = 13.sp, color = Muted)

    val options = listOf(
        Triple(SetupTunnelChoice.LocalOnly, "仅本地 Wi-Fi 联机", "同一路由器下零延迟直连，无需额外配置"),
        Triple(SetupTunnelChoice.Playit, "Playit.gg（免费固定域名）", "同时支持 Java TCP 与基岩 UDP，开箱即用"),
        Triple(SetupTunnelChoice.SakuraFrp, "SakuraFrp 节点穿透", "国内低延迟节点，使用自己的 Token 拉取隧道"),
        Triple(SetupTunnelChoice.MeFrp, "ME Frp 免费穿透", "国内免费节点，支持一键拉取配置"),
        Triple(SetupTunnelChoice.Frp, "自建 FRP 服务器", "使用自己的公网服务器 frpc.toml 配置"),
        Triple(SetupTunnelChoice.EasyTier, "EasyTier 虚拟局域网组网", "去中心化点对点组网，不依赖中转带宽"),
        Triple(SetupTunnelChoice.Later, "暂不配置，稍后去网络页决定", "先创建好本地服务器")
    )

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (choice, title, desc) ->
            val selected = tunnelChoice == choice
            Surface(
                onClick = { onSelectTunnel(choice) },
                shape = RoundedCornerShape(12.dp),
                color = if (selected) IndigoSoft.copy(alpha = if (LocalSkin.current.isDark) 0.25f else 0.5f)
                else MaterialTheme.colorScheme.surface,
                border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) Indigo else Line),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(desc, fontSize = 11.5.sp, color = Muted)
                    }
                    if (selected) {
                        Icon(Icons.Outlined.CheckCircle, null, tint = Indigo, modifier = Modifier.size(19.dp))
                    }
                }
            }
        }
    }

    McSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Tune, null, tint = Indigo, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("移动端开服增强", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("应用手机流畅视野预设", fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = if (core == ServerCore.Bds) "自动写入 view-distance=12、tick-distance=4，兼顾流畅与省电"
                        else "自动写入 view-distance=8、simulation-distance=6，大幅减少跑图卡顿",
                        fontSize = 11.5.sp,
                        color = Muted
                    )
                }
                Switch(checked = applyMobilePerfPreset, onCheckedChange = onToggleMobilePerf)
            }
            if (audience == SetupAudience.CrossPlay && !core.isBedrock) {
                HorizontalDivider(color = Line.copy(alpha = 0.6f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("跨平台互通准备提示（Geyser）", fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = "创建完成后引导你在插件页一键安装 Geyser + Floodgate",
                            fontSize = 11.5.sp,
                            color = Muted
                        )
                    }
                    Switch(checked = enableGeyserHint, onCheckedChange = onToggleGeyserHint)
                }
            }
        }
    }
}

@Composable
private fun StepReviewContent(
    draft: GuidedSetupDraft,
    envReadiness: EnvReadinessInfo,
    onJumpToStep: (SetupStep) -> Unit
) {
    Text("确认并创建服务器", fontSize = 20.sp, fontWeight = FontWeight.Bold)
    Text("以下是玩家在游戏列表里看到的预览效果，点击任意摘要行可快速返回修改。", fontSize = 12.5.sp, color = Muted)

    McServerListPreviewCard(
        serverName = draft.serverName,
        motd = draft.motd,
        maxPlayers = draft.maxPlayers,
        coreLabel = "${draft.core.displayName} ${draft.version}"
    )

    McSurfaceCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(vertical = 4.dp)) {
            SummaryEditRow(
                label = "玩家类型",
                value = when (draft.audience) {
                    SetupAudience.CrossPlay -> "Java + 基岩互通"
                    SetupAudience.BedrockOnly -> "仅基岩版"
                    SetupAudience.JavaOnly -> "仅 Java 版"
                },
                onClick = { onJumpToStep(SetupStep.Audience) }
            )
            HorizontalDivider(color = Line.copy(alpha = 0.55f))
            SummaryEditRow(
                label = "核心与版本",
                value = "${draft.core.displayName} ${draft.version}",
                onClick = { onJumpToStep(SetupStep.CoreAndVersion) }
            )
            HorizontalDivider(color = Line.copy(alpha = 0.55f))
            SummaryEditRow(
                label = "运行环境",
                value = if (envReadiness.isReady) "已就绪" else if (draft.autoPrepareEnv) "创建时自动准备" else "稍后手动安装",
                onClick = { onJumpToStep(SetupStep.CoreAndVersion) }
            )
            if (draft.core != ServerCore.Bds && draft.core != ServerCore.PocketMine) {
                HorizontalDivider(color = Line.copy(alpha = 0.55f))
                SummaryEditRow(
                    label = "JVM 内存",
                    value = "${draft.maxHeapMb} MB",
                    onClick = { onJumpToStep(SetupStep.IdentityAndRules) }
                )
            }
            HorizontalDivider(color = Line.copy(alpha = 0.55f))
            SummaryEditRow(
                label = "模式 / 难度 / 验证",
                value = "${draft.gamemode} · ${draft.difficulty} · ${if (draft.onlineMode) "正版" else "离线"}",
                onClick = { onJumpToStep(SetupStep.IdentityAndRules) }
            )
            HorizontalDivider(color = Line.copy(alpha = 0.55f))
            SummaryEditRow(
                label = "联机偏好",
                value = when (draft.tunnelChoice) {
                    SetupTunnelChoice.LocalOnly -> "仅本地 Wi-Fi"
                    SetupTunnelChoice.Playit -> "Playit.gg"
                    SetupTunnelChoice.SakuraFrp -> "SakuraFrp"
                    SetupTunnelChoice.MeFrp -> "ME Frp"
                    SetupTunnelChoice.Frp -> "自建 FRP"
                    SetupTunnelChoice.EasyTier -> "EasyTier 组网"
                    SetupTunnelChoice.Later -> "稍后配置"
                },
                onClick = { onJumpToStep(SetupStep.NetworkAndExtras) }
            )
        }
    }
}

@Composable
private fun SummaryEditRow(
    label: String,
    value: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 13.sp, color = Muted, modifier = Modifier.weight(1f))
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.width(6.dp))
        Icon(Icons.Outlined.Edit, null, tint = Muted, modifier = Modifier.size(14.dp))
    }
}

@Composable
private fun GuidedBottomBar(
    currentStep: SetupStep,
    canProceed: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit
) {
    HorizontalDivider(color = Line.copy(alpha = 0.65f), thickness = 0.8.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (currentStep.prev() != null) {
            OutlinedButton(
                onClick = onPrev,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.height(46.dp)
            ) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(4.dp))
                Text("上一步", fontSize = 13.5.sp)
            }
        }
        Button(
            onClick = onNext,
            enabled = canProceed,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Indigo),
            modifier = Modifier
                .weight(1f)
                .height(46.dp)
        ) {
            val isFinal = currentStep == SetupStep.ReviewAndCreate
            if (isFinal) {
                Icon(Icons.Outlined.RocketLaunch, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("开始创建服务器", fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
            } else {
                Text("下一步", fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(6.dp))
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, modifier = Modifier.size(17.dp))
            }
        }
    }
}

@Composable
private fun SetupExecutionPanel(
    state: SetupExecutionState,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onStartNow: () -> Unit,
    onGoDashboard: () -> Unit,
    onCreateAnother: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        when (state.stage) {
            SetupExecutionStage.Success -> {
                Icon(Icons.Outlined.CheckCircle, null, tint = Mint, modifier = Modifier.size(64.dp))
                Spacer(Modifier.height(16.dp))
                Text(state.statusText, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(state.detailText, fontSize = 13.sp, color = Muted, lineHeight = 18.sp)
                Spacer(Modifier.height(24.dp))
                Button(
                    onClick = onStartNow,
                    colors = ButtonDefaults.buttonColors(containerColor = Indigo),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Icon(Icons.Outlined.PlayArrow, null)
                    Spacer(Modifier.width(6.dp))
                    Text("立即启动服务器", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = onGoDashboard,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("前往概览") }
                    OutlinedButton(
                        onClick = onCreateAnother,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("再建一个") }
                }
            }

            SetupExecutionStage.Failed -> {
                Icon(Icons.Outlined.ErrorOutline, null, tint = Coral, modifier = Modifier.size(60.dp))
                Spacer(Modifier.height(14.dp))
                Text(state.statusText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(state.errorMessage ?: state.detailText, fontSize = 13.sp, color = Coral)
                Spacer(Modifier.height(22.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = onCancel,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("返回修改") }
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.buttonColors(containerColor = Indigo),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) { Text("重试创建") }
                }
            }

            else -> {
                CircularProgressIndicator(color = Indigo, modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(18.dp))
                Text(state.statusText, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(state.detailText, fontSize = 12.5.sp, color = Muted)
                Spacer(Modifier.height(18.dp))
                LinearProgressIndicator(
                    progress = { (state.progressPercent / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(CircleShape),
                    color = Indigo
                )
                Spacer(Modifier.height(6.dp))
                Text("${state.progressPercent}%", fontSize = 12.sp, color = Muted)
                Spacer(Modifier.height(22.dp))
                TextButton(onClick = onCancel) {
                    Text("取消创建", color = Coral)
                }
            }
        }
    }
}
