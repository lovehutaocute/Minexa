package com.mineserve.mobile.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Router
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SyncAlt
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.data.DownloadMirror
import com.mineserve.mobile.data.DownloadPrefs
import com.mineserve.mobile.data.MirrorUrlResolver
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.server.FabricOptimizationPack
import com.mineserve.mobile.server.GeyserCompatibilityInfo
import com.mineserve.mobile.server.GeyserPlatform
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.components.rememberSafeLauncherForActivityResult
import com.mineserve.mobile.ui.pageSurface
import com.mineserve.mobile.ui.theme.Amber
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.LocalSkin
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.Muted
import com.mineserve.mobile.ui.vm.CoreCategoryFilter
import com.mineserve.mobile.ui.vm.CoreRecommendation
import com.mineserve.mobile.ui.vm.EnvReadinessInfo
import com.mineserve.mobile.ui.vm.GuidedSetupDraft
import com.mineserve.mobile.ui.vm.GuidedSetupLogic
import com.mineserve.mobile.ui.vm.RamRecommendation
import com.mineserve.mobile.ui.vm.SetupAudience
import com.mineserve.mobile.ui.vm.SetupExecutionStage
import com.mineserve.mobile.ui.vm.SetupExecutionState
import com.mineserve.mobile.ui.vm.SetupStep
import com.mineserve.mobile.ui.vm.SetupTunnelChoice
import com.mineserve.mobile.ui.vm.TunnelRecommendation
import com.mineserve.mobile.ui.vm.VersionCompatibility
import kotlin.math.roundToInt

private enum class CreatePageMode { Hub, Wizard, LocalImport }

/**
 * Mineoxa 创建服务器中心：
 * - 入口 Hub 一屏极简（引导建服主卡 + 本地导入 / 旧版下载 / 管理已安装分组卡），无多余顶部/底部占位；
 * - 进入「引导建服」后，顶部仅保留 1 行紧凑导航（返回箭头 + 标题 + 第 X/6 步）与 3dp 进度条，
 *   底部仅保留 1 个干净的全宽操作胶囊，每步聚焦一件事，一屏看完不用来回翻找；
 * - 实时重名校验 + 自动避重名，绝不会出现点创建没反应的情况。
 */
@Composable
fun GuidedSetupScreen(
    vm: McViewModel,
    onSwitchToLegacy: () -> Unit,
    onGoDashboard: () -> Unit,
    onOpenInstalledCores: () -> Unit
) {
    val config by vm.config.collectAsState()
    val availableVersions by vm.availableVersions.collectAsState()
    val isLoadingVersions by vm.isLoadingVersions.collectAsState()
    val execution by vm.guidedSetupExecution.collectAsState()
    val installedJava by vm.installedJava.collectAsState()
    val installedPhp by vm.installedPhp.collectAsState()
    val bdsEnvStatus by vm.bdsEnvStatus.collectAsState()
    val geyserCompatMap by vm.geyserCompatibility.collectAsState()

    val ramRec = remember { vm.computeDeviceRamRecommendation() }
    val isChinese = remember { MirrorUrlResolver.isChineseLocale() }
    val existingNames = remember(config.installedCores) { config.installedCores.map { it.name } }

    var pageModeOrd by rememberSaveable { mutableIntStateOf(CreatePageMode.Hub.ordinal) }
    var stepIndex by rememberSaveable { mutableIntStateOf(0) }
    var audienceOrd by rememberSaveable { mutableIntStateOf(SetupAudience.CrossPlay.ordinal) }
    var categoryOrd by rememberSaveable { mutableIntStateOf(CoreCategoryFilter.All.ordinal) }
    var coreName by rememberSaveable { mutableStateOf(ServerCore.Paper.name) }
    var selectedVersion by rememberSaveable { mutableStateOf("") }
    var serverName by rememberSaveable { mutableStateOf("") }
    var lastAutoServerName by rememberSaveable { mutableStateOf("") }
    var motd by rememberSaveable { mutableStateOf("§a欢迎来到我的 Minecraft 世界！") }
    var maxHeapMb by rememberSaveable { mutableIntStateOf(ramRec.recommendedMb) }
    var gamemode by rememberSaveable { mutableStateOf("survival") }
    var difficulty by rememberSaveable { mutableStateOf("normal") }
    var maxPlayers by rememberSaveable { mutableIntStateOf(10) }
    var onlineMode by rememberSaveable { mutableStateOf(true) }
    var serverPort by rememberSaveable { mutableIntStateOf(25565) }
    var worldSeed by rememberSaveable { mutableStateOf("") }
    var whiteList by rememberSaveable { mutableStateOf(false) }
    var pvp by rememberSaveable { mutableStateOf(true) }
    var iconPresetId by rememberSaveable { mutableStateOf<String?>(null) }
    var tunnelOrd by rememberSaveable { mutableIntStateOf(SetupTunnelChoice.LocalOnly.ordinal) }
    var installGeyserStack by rememberSaveable { mutableStateOf(true) }
    var autoUpdateGeyser by rememberSaveable { mutableStateOf(true) }
    var installFabricOptPack by rememberSaveable { mutableStateOf(true) }
    var selectedOptSlugs by remember { mutableStateOf(FabricOptimizationPack.MODS.map { it.slug }.toSet()) }
    var applyMobilePerfPreset by rememberSaveable { mutableStateOf(true) }
    var autoPrepareEnv by rememberSaveable { mutableStateOf(true) }

    var inlineError by remember { mutableStateOf<String?>(null) }
    var showMirrorDialog by remember { mutableStateOf(false) }
    var showOptPackDialog by remember { mutableStateOf(false) }
    var showMoreRulesDialog by remember { mutableStateOf(false) }
    var selectedMirror by remember { mutableStateOf(DownloadPrefs.downloadMirror()) }

    val pageMode = CreatePageMode.entries.getOrElse(pageModeOrd) { CreatePageMode.Hub }
    val currentStep = SetupStep.entries.getOrElse(stepIndex) { SetupStep.Audience }
    val audience = SetupAudience.entries.getOrElse(audienceOrd) { SetupAudience.CrossPlay }
    val categoryFilter = CoreCategoryFilter.entries.getOrElse(categoryOrd) { CoreCategoryFilter.All }
    val selectedCore = remember(coreName) {
        ServerCore.entries.firstOrNull { it.name == coreName } ?: ServerCore.Paper
    }
    val tunnelChoice = SetupTunnelChoice.entries.getOrElse(tunnelOrd) { SetupTunnelChoice.LocalOnly }

    val allAudienceCores = remember(audience) {
        GuidedSetupLogic.allCoresForAudience(audience, CoreCategoryFilter.All)
    }
    val visibleCores = remember(audience, categoryFilter) {
        GuidedSetupLogic.allCoresForAudience(audience, categoryFilter)
    }

    LaunchedEffect(audience) {
        if (allAudienceCores.none { it.core == selectedCore }) {
            coreName = allAudienceCores.first().core.name
            selectedVersion = ""
            categoryOrd = CoreCategoryFilter.All.ordinal
        }
    }

    // 静默拉取版本与 Geyser 兼容表（绝不调 selectCore，无底部黑条）
    LaunchedEffect(selectedCore, pageMode, currentStep) {
        if (pageMode == CreatePageMode.Wizard &&
            (currentStep == SetupStep.Core || currentStep == SetupStep.Version || selectedVersion.isBlank())
        ) {
            vm.loadVersionsForGuided(selectedCore, force = false)
        }
    }

    val coreCompatInfo = geyserCompatMap[selectedCore]
    val evaluatedVersions = remember(selectedCore, availableVersions, audience, coreCompatInfo) {
        GuidedSetupLogic.evaluateVersions(selectedCore, availableVersions, audience, coreCompatInfo)
    }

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

    val effectiveName = remember(serverName, selectedCore, selectedVersion, existingNames) {
        serverName.trim().ifBlank {
            GuidedSetupLogic.makeUniqueServerName("${selectedCore.displayName} $selectedVersion".trim(), existingNames)
        }
    }
    val duplicateNameMatch = remember(effectiveName, existingNames) {
        GuidedSetupLogic.findDuplicateName(effectiveName, existingNames)
    }

    val currentDraft = GuidedSetupDraft(
        audience = audience,
        categoryFilter = categoryFilter,
        core = selectedCore,
        version = selectedVersion,
        serverName = effectiveName,
        motd = motd,
        maxHeapMb = maxHeapMb,
        gamemode = gamemode,
        difficulty = difficulty,
        maxPlayers = maxPlayers,
        onlineMode = onlineMode,
        serverPort = serverPort,
        worldSeed = worldSeed,
        whiteList = whiteList,
        pvp = pvp,
        iconPresetId = iconPresetId,
        tunnelChoice = tunnelChoice,
        installGeyserStack = installGeyserStack,
        autoUpdateGeyser = autoUpdateGeyser,
        installFabricOptPack = installFabricOptPack,
        selectedOptPackSlugs = selectedOptSlugs,
        applyMobilePerfPreset = applyMobilePerfPreset,
        autoPrepareEnv = autoPrepareEnv
    )

    val isExecuting = execution.stage != SetupExecutionStage.Idle

    BackHandler(enabled = !isExecuting && pageMode != CreatePageMode.Hub) {
        inlineError = null
        if (pageMode == CreatePageMode.LocalImport) {
            pageModeOrd = CreatePageMode.Hub.ordinal
        } else if (currentStep == SetupStep.Audience) {
            pageModeOrd = CreatePageMode.Hub.ordinal
        } else {
            currentStep.prev()?.let { stepIndex = it.index }
        }
    }

    if (showMirrorDialog) {
        DownloadMirrorQuickDialog(
            current = selectedMirror,
            onSelect = { mirror ->
                selectedMirror = mirror
                vm.setDownloadMirror(mirror)
                showMirrorDialog = false
            },
            onDismiss = { showMirrorDialog = false }
        )
    }

    if (showOptPackDialog) {
        FabricOptPackCustomizeDialog(
            enabled = installFabricOptPack,
            selectedSlugs = selectedOptSlugs,
            onToggleEnabled = { installFabricOptPack = it },
            onToggleSlug = { slug ->
                selectedOptSlugs = if (slug in selectedOptSlugs) selectedOptSlugs - slug else selectedOptSlugs + slug
            },
            onDismiss = { showOptPackDialog = false }
        )
    }

    if (showMoreRulesDialog) {
        MoreServerRulesDialog(
            core = selectedCore,
            audience = audience,
            motd = motd,
            iconPresetId = iconPresetId,
            maxPlayers = maxPlayers,
            onlineMode = onlineMode,
            serverPort = serverPort,
            worldSeed = worldSeed,
            whiteList = whiteList,
            pvp = pvp,
            onMotdChange = { motd = it },
            onIconPresetChange = { iconPresetId = it },
            onMaxPlayersChange = { maxPlayers = it },
            onOnlineModeChange = { onlineMode = it },
            onServerPortChange = { serverPort = it },
            onWorldSeedChange = { worldSeed = it },
            onWhiteListChange = { whiteList = it },
            onPvpChange = { pvp = it },
            onDismiss = { showMoreRulesDialog = false }
        )
    }

    Scaffold(
        containerColor = pageSurface(),
        contentWindowInsets = WindowInsets(0.dp)
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .statusBarsPadding()
        ) {
            if (isExecuting) {
                CompactTopBar(
                    title = "创建服务器",
                    showBack = false,
                    onBack = {},
                    trailing = {}
                )
                SetupExecutionPanel(
                    state = execution,
                    onCancel = { vm.cancelGuidedSetup() },
                    onRetry = {
                        vm.resetGuidedSetup()
                        vm.executeGuidedSetup(currentDraft)
                    },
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
                        lastAutoServerName = ""
                        pageModeOrd = CreatePageMode.Hub.ordinal
                    }
                )
            } else when (pageMode) {
                CreatePageMode.Hub -> {
                    val mirrorShort = when (MirrorUrlResolver.effectiveMirror(selectedMirror, isChinese)) {
                        DownloadMirror.Gitee -> "国内源"
                        DownloadMirror.GitHub -> "国际源"
                        else -> "镜像源"
                    }
                    CompactTopBar(
                        title = "创建服务器",
                        showBack = false,
                        onBack = {},
                        trailing = {
                            Surface(
                                onClick = { showMirrorDialog = true },
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, Line.copy(alpha = 0.8f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(Icons.Outlined.Language, null, tint = Indigo, modifier = Modifier.size(13.dp))
                                    Text(mirrorShort, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        }
                    )
                    CreateServerHubContent(
                        installedCount = config.installedCores.size,
                        onStartGuided = {
                            inlineError = null
                            stepIndex = 0
                            pageModeOrd = CreatePageMode.Wizard.ordinal
                        },
                        onOpenLocalImport = {
                            inlineError = null
                            pageModeOrd = CreatePageMode.LocalImport.ordinal
                        },
                        onSwitchToLegacy = onSwitchToLegacy,
                        onOpenInstalledCores = onOpenInstalledCores
                    )
                }

                CreatePageMode.LocalImport -> {
                    CompactTopBar(
                        title = "导入本地核心",
                        showBack = true,
                        onBack = { pageModeOrd = CreatePageMode.Hub.ordinal },
                        trailing = {}
                    )
                    HorizontalDivider(color = Line.copy(alpha = 0.5f), thickness = 0.8.dp)
                    LocalImportPane(
                        vm = vm,
                        existingNames = existingNames,
                        onImported = onOpenInstalledCores
                    )
                }

                CreatePageMode.Wizard -> {
                    CompactTopBar(
                        title = "引导建服",
                        showBack = true,
                        onBack = {
                            inlineError = null
                            if (currentStep == SetupStep.Audience) {
                                pageModeOrd = CreatePageMode.Hub.ordinal
                            } else {
                                currentStep.prev()?.let { stepIndex = it.index }
                            }
                        },
                        trailing = {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, Line.copy(alpha = 0.8f))
                            ) {
                                Text(
                                    text = "第 ${currentStep.index + 1}/${SetupStep.entries.size} 步",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Mint,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    )
                    CompactStepProgressBar(
                        currentStep = currentStep,
                        onJumpStep = { target ->
                            if (target.index <= currentStep.index) {
                                inlineError = null
                                stepIndex = target.index
                            }
                        }
                    )
                    HorizontalDivider(color = Line.copy(alpha = 0.45f), thickness = 0.8.dp)

                    AnimatedContent(
                        targetState = currentStep,
                        transitionSpec = {
                            val forward = targetState.index >= initialState.index
                            val enterOffset = if (forward) 90 else -90
                            val exitOffset = if (forward) -90 else 90
                            (slideInHorizontally(tween(190)) { enterOffset } + fadeIn(tween(150)))
                                .togetherWith(slideOutHorizontally(tween(170)) { exitOffset } + fadeOut(tween(120)))
                        },
                        label = "wizard_step",
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) { step ->
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 18.dp, vertical = 14.dp)
                        ) {
                            when (step) {
                                SetupStep.Audience -> Step1AudienceCompact(
                                    audience = audience,
                                    onSelect = { nextAud ->
                                        audienceOrd = nextAud.ordinal
                                        serverPort = if (nextAud == SetupAudience.BedrockOnly) 19132 else 25565
                                        installGeyserStack = nextAud == SetupAudience.CrossPlay
                                        inlineError = null
                                    }
                                )

                                SetupStep.Core -> Step2CoreCompact(
                                    categoryFilter = categoryFilter,
                                    allAudienceCores = allAudienceCores,
                                    visibleCores = visibleCores,
                                    selectedCore = selectedCore,
                                    installFabricOptPack = installFabricOptPack,
                                    selectedOptCount = selectedOptSlugs.size,
                                    onSelectCategory = { categoryOrd = it.ordinal },
                                    onSelectCore = {
                                        coreName = it.name
                                        selectedVersion = ""
                                        inlineError = null
                                    },
                                    onOpenOptPackDialog = { showOptPackDialog = true }
                                )

                                SetupStep.Version -> Step3VersionCompact(
                                    audience = audience,
                                    selectedCore = selectedCore,
                                    versions = evaluatedVersions,
                                    selectedVersion = selectedVersion,
                                    isLoadingVersions = isLoadingVersions,
                                    geyserCompat = coreCompatInfo,
                                    envReadiness = envReadiness,
                                    autoPrepareEnv = autoPrepareEnv,
                                    onSelectVersion = {
                                        selectedVersion = it
                                        inlineError = null
                                    },
                                    onReloadVersions = { vm.loadVersionsForGuided(selectedCore, force = true) },
                                    onToggleAutoEnv = { autoPrepareEnv = it }
                                )

                                SetupStep.IdentityAndRules -> Step4IdentityAndRulesCompact(
                                    audience = audience,
                                    core = selectedCore,
                                    serverName = serverName,
                                    placeholderName = effectiveName,
                                    duplicateName = duplicateNameMatch,
                                    maxHeapMb = maxHeapMb,
                                    ramRec = ramRec,
                                    gamemode = gamemode,
                                    difficulty = difficulty,
                                    moreSummary = "端口 $serverPort · $maxPlayers 人 · ${if (onlineMode) "正版" else "离线"}",
                                    onServerNameChange = {
                                        serverName = it
                                        inlineError = null
                                    },
                                    onMaxHeapChange = { maxHeapMb = it },
                                    onGamemodeChange = { gamemode = it },
                                    onDifficultyChange = { difficulty = it },
                                    onOpenMoreRules = { showMoreRulesDialog = true }
                                )

                                SetupStep.NetworkAndExtras -> Step5NetworkCompact(
                                    audience = audience,
                                    core = selectedCore,
                                    isChinese = isChinese,
                                    tunnelChoice = tunnelChoice,
                                    installGeyserStack = installGeyserStack,
                                    autoUpdateGeyser = autoUpdateGeyser,
                                    applyMobilePerfPreset = applyMobilePerfPreset,
                                    onSelectTunnel = { tunnelOrd = it.ordinal },
                                    onToggleInstallGeyser = { installGeyserStack = it },
                                    onToggleAutoUpdateGeyser = { autoUpdateGeyser = it },
                                    onToggleMobilePerf = { applyMobilePerfPreset = it }
                                )

                                SetupStep.ReviewAndCreate -> Step6ReviewCompact(
                                    draft = currentDraft,
                                    duplicateName = duplicateNameMatch,
                                    envReadiness = envReadiness,
                                    isChinese = isChinese,
                                    onJumpToStep = {
                                        inlineError = null
                                        stepIndex = it.index
                                    }
                                )
                            }
                        }
                    }

                    // 非侵入式内联错误条
                    AnimatedVisibility(
                        visible = inlineError != null,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 4.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(Coral.copy(alpha = 0.12f))
                                .border(1.dp, Coral.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Outlined.ErrorOutline, null, tint = Coral, modifier = Modifier.size(16.dp))
                            Text(
                                text = inlineError.orEmpty(),
                                color = Coral,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = "关闭",
                                tint = Coral,
                                modifier = Modifier
                                    .size(15.dp)
                                    .clickable { inlineError = null }
                            )
                        }
                    }

                    // 极简单按钮底栏（返回用顶部 ←，底部绝不臃肿遮挡）
                    CompactBottomCta(
                        isFinal = currentStep == SetupStep.ReviewAndCreate,
                        enabled = when (currentStep) {
                            SetupStep.Version -> selectedVersion.isNotBlank()
                            SetupStep.IdentityAndRules -> duplicateNameMatch == null
                            SetupStep.ReviewAndCreate -> duplicateNameMatch == null
                            else -> true
                        },
                        onClick = {
                            val err = validateStep(currentStep, currentDraft, evaluatedVersions, duplicateNameMatch)
                            if (err != null) {
                                inlineError = err
                            } else {
                                inlineError = null
                                if (currentStep == SetupStep.ReviewAndCreate) {
                                    vm.executeGuidedSetup(currentDraft)
                                } else {
                                    if (currentStep == SetupStep.Version && (serverName.isBlank() || serverName == lastAutoServerName)) {
                                        val auto = GuidedSetupLogic.makeUniqueServerName(
                                            "${selectedCore.displayName} $selectedVersion".trim(),
                                            existingNames
                                        )
                                        serverName = auto
                                        lastAutoServerName = auto
                                    }
                                    currentStep.next()?.let { stepIndex = it.index }
                                }
                            }
                        }
                    )
                }
            }
        }
    }
}

private fun validateStep(
    step: SetupStep,
    draft: GuidedSetupDraft,
    versions: List<VersionCompatibility>,
    duplicateName: String?
): String? = when (step) {
    SetupStep.Version -> {
        if (draft.version.isBlank()) "请先选择一个游戏版本"
        else versions.firstOrNull { it.version == draft.version }
            ?.takeIf { !it.compatible }
            ?.let { it.reason ?: "当前版本不支持跨平台互通" }
    }
    SetupStep.IdentityAndRules -> {
        if (duplicateName != null) "已存在同名服务器「$duplicateName」，请换一个名称"
        else if (draft.serverPort !in 1024..65535) "端口号需在 1024 ~ 65535 之间"
        else null
    }
    SetupStep.ReviewAndCreate -> {
        if (duplicateName != null) "已存在同名服务器「$duplicateName」，请点击上方预览卡修改名称"
        else if (draft.version.isBlank()) "请先选择游戏版本"
        else null
    }
    else -> null
}

// ═════════════════════════════════════════════════════════════════════════════
// 顶部紧凑栏 & 4 段细进度条（总高度压至 ~70dp，把屏幕空间还给内容）
// ═════════════════════════════════════════════════════════════════════════════

@Composable
private fun CompactTopBar(
    title: String,
    showBack: Boolean,
    onBack: () -> Unit,
    trailing: @Composable () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .padding(horizontal = if (showBack) 8.dp else 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showBack) {
            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = "返回",
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(4.dp))
        }
        Text(
            text = title,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f)
        )
        trailing()
        if (showBack) Spacer(Modifier.width(8.dp))
    }
}

@Composable
private fun CompactStepProgressBar(
    currentStep: SetupStep,
    onJumpStep: (SetupStep) -> Unit
) {
    val groups = listOf("平台", "核心", "设置", "确认")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp)
            .padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        groups.forEachIndexed { idx, label ->
            val active = idx == currentStep.groupIndex
            val done = idx < currentStep.groupIndex
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(enabled = done) {
                        SetupStep.entries.firstOrNull { it.groupIndex == idx }?.let(onJumpStep)
                    }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                active || done -> Mint
                                else -> Line.copy(alpha = 0.7f)
                            }
                        )
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = label,
                    fontSize = 10.5.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active || done) Mint else Muted,
                    maxLines = 1
                )
            }
        }
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// 入口 Hub（一屏看完，无底部遮挡栏）
// ═════════════════════════════════════════════════════════════════════════════

@Composable
private fun CreateServerHubContent(
    installedCount: Int,
    onStartGuided: () -> Unit,
    onOpenLocalImport: () -> Unit,
    onSwitchToLegacy: () -> Unit,
    onOpenInstalledCores: () -> Unit
) {
    val isDark = LocalSkin.current.isDark
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp)
    ) {
        Text(
            text = "你想如何开始？",
            fontSize = 23.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "选择创建方式，所有设置均可稍后修改。",
            fontSize = 13.sp,
            color = Muted
        )
        Spacer(Modifier.height(16.dp))

        // 主推荐卡：引导建服
        Surface(
            onClick = onStartGuided,
            shape = RoundedCornerShape(18.dp),
            color = if (isDark) Mint.copy(alpha = 0.10f) else Mint.copy(alpha = 0.08f),
            border = BorderStroke(1.5.dp, Mint.copy(alpha = 0.65f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(Mint),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Outlined.Bolt, null, tint = Color(0xFF0A1F14), modifier = Modifier.size(24.dp))
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "引导建服",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(3.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "推荐",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = Mint,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(Mint.copy(alpha = 0.16f))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                            Text("约 1 分钟 · 自动配互通与优化", fontSize = 11.5.sp, color = Muted)
                        }
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                        contentDescription = null,
                        tint = Mint,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "分步向导，自动完成选核心、装 Geyser 互通、Fabric 手机优化包与内存推荐。",
                    fontSize = 12.5.sp,
                    color = Muted,
                    lineHeight = 18.sp
                )
            }
        }

        SectionLabel("更多方式", topPadding = 20.dp)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, Line),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                HubActionRow(
                    icon = Icons.Outlined.UploadFile,
                    tint = Amber,
                    title = "导入本地核心 / 整合包",
                    subtitle = "直接导入已有 .jar、.zip 压缩包或服务器目录",
                    onClick = onOpenLocalImport
                )
                HorizontalDivider(color = Line.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 16.dp))
                HubActionRow(
                    icon = Icons.Outlined.SwapHoriz,
                    tint = Indigo,
                    title = "高级自由下载（旧版页面）",
                    subtitle = "自由选择任意核心与自定义构建，一次性配置",
                    onClick = onSwitchToLegacy
                )
                HorizontalDivider(color = Line.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 16.dp))
                HubActionRow(
                    icon = Icons.Outlined.FolderOpen,
                    tint = Color(0xFF38BDF8),
                    title = "管理已安装服务器",
                    subtitle = if (installedCount > 0) "当前已有 $installedCount 个本地服务器实例" else "查看、切换或清理已有核心",
                    onClick = onOpenInstalledCores
                )
            }
        }
    }
}

@Composable
private fun HubActionRow(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val isDark = LocalSkin.current.isDark
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(tint.copy(alpha = if (isDark) 0.18f else 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(13.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, fontSize = 12.sp, color = Muted)
        }
        Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, tint = Muted, modifier = Modifier.size(17.dp))
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// Step 1: 玩家平台（一屏看完）
// ═════════════════════════════════════════════════════════════════════════════

@Composable
private fun Step1AudienceCompact(
    audience: SetupAudience,
    onSelect: (SetupAudience) -> Unit
) {
    StepTitle("谁会加入这个服务器？", "按玩家端选择平台，互通服将自动安装 Geyser + Floodgate。")
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            val options = listOf(
                Triple(SetupAudience.CrossPlay, Icons.Outlined.SyncAlt to Mint, "Java + 基岩双端互通" to "电脑与手机/平板/主机同服，自动配 Geyser 免正版直连"),
                Triple(SetupAudience.JavaOnly, Icons.Outlined.Computer to Color(0xFF3B82F6), "仅 Java 版" to "PC / 启动器专属，10 款插件、原版与模组核心全开放"),
                Triple(SetupAudience.BedrockOnly, Icons.Outlined.Smartphone to Amber, "仅基岩版" to "手机 / 平板 / Win10 原生协议，首推官方 BDS")
            )
            options.forEachIndexed { idx, (aud, iconPair, textPair) ->
                val sel = audience == aud
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (sel) Mint.copy(alpha = 0.08f) else Color.Transparent)
                        .clickable { onSelect(aud) }
                        .padding(horizontal = 14.dp, vertical = 15.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(iconPair.second.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(iconPair.first, null, tint = iconPair.second, modifier = Modifier.size(21.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(textPair.first, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            if (aud == SetupAudience.CrossPlay) {
                                Spacer(Modifier.width(7.dp))
                                Text(
                                    text = "推荐",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Mint,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(Mint.copy(alpha = 0.16f))
                                        .padding(horizontal = 7.dp, vertical = 1.5.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(textPair.second, fontSize = 12.sp, color = Muted, lineHeight = 16.5.sp)
                    }
                    Spacer(Modifier.width(8.dp))
                    SelectionCheckCircle(selected = sel)
                }
                if (idx < options.lastIndex) {
                    HorizontalDivider(color = Line.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 16.dp))
                }
            }
        }
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// Step 2: 选择核心（一屏全览，Fabric 优化包收为 1 行点击弹窗微调）
// ═════════════════════════════════════════════════════════════════════════════

@Composable
private fun Step2CoreCompact(
    categoryFilter: CoreCategoryFilter,
    allAudienceCores: List<CoreRecommendation>,
    visibleCores: List<CoreRecommendation>,
    selectedCore: ServerCore,
    installFabricOptPack: Boolean,
    selectedOptCount: Int,
    onSelectCategory: (CoreCategoryFilter) -> Unit,
    onSelectCore: (ServerCore) -> Unit,
    onOpenOptPackDialog: () -> Unit
) {
    StepTitle("选择服务端核心", "全部兼容核心直接展示，无隐藏限制。")

    val availableCategories = remember(allAudienceCores) {
        CoreCategoryFilter.entries.filter { cat ->
            cat == CoreCategoryFilter.All || allAudienceCores.any { it.category == cat }
        }
    }
    if (availableCategories.size > 2) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            availableCategories.forEach { cat ->
                val active = categoryFilter == cat
                Surface(
                    onClick = { onSelectCategory(cat) },
                    shape = CircleShape,
                    color = if (active) Mint.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, if (active) Mint else Line)
                ) {
                    Text(
                        text = cat.label,
                        fontSize = 12.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) Mint else Muted,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            visibleCores.forEachIndexed { idx, rec ->
                val isSel = selectedCore == rec.core
                val badgeColor = coreAccentColor(rec.core)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (isSel) Mint.copy(alpha = 0.08f) else Color.Transparent)
                        .clickable { onSelectCore(rec.core) }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioCircleIndicator(selected = isSel)
                    Spacer(Modifier.width(10.dp))
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(badgeColor.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(coreIcon(rec.core), null, tint = badgeColor, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(rec.core.displayName, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(7.dp))
                            Text(
                                text = rec.tag,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (rec.isPrimary) Mint else Muted,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(if (rec.isPrimary) Mint.copy(alpha = 0.14f) else Line.copy(alpha = 0.4f))
                                    .padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                        Text(
                            text = rec.description,
                            fontSize = 11.5.sp,
                            color = Muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (idx < visibleCores.lastIndex) {
                    HorizontalDivider(color = Line.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 14.dp))
                }
            }
        }
    }

    // Fabric 专属：1 行紧凑入口，点开弹窗自定义 8 款手机优化模组
    AnimatedVisibility(visible = selectedCore == ServerCore.Fabric) {
        Column {
            Spacer(Modifier.height(10.dp))
            Surface(
                onClick = onOpenOptPackDialog,
                shape = RoundedCornerShape(14.dp),
                color = Mint.copy(alpha = 0.08f),
                border = BorderStroke(1.dp, Mint.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Outlined.Speed, null, tint = Mint, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Fabric 手机优化包", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (installFabricOptPack) "已开启 · 自动装 $selectedOptCount/8 款纯服务端优化模组" else "已关闭 · 点击开启",
                            fontSize = 11.sp,
                            color = Muted
                        )
                    }
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Mint, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// Step 3: 选择版本（一屏工整 3 列网格 + 实时 Geyser 兼容 + 环境状态）
// ═════════════════════════════════════════════════════════════════════════════

@Composable
private fun Step3VersionCompact(
    audience: SetupAudience,
    selectedCore: ServerCore,
    versions: List<VersionCompatibility>,
    selectedVersion: String,
    isLoadingVersions: Boolean,
    geyserCompat: GeyserCompatibilityInfo?,
    envReadiness: EnvReadinessInfo,
    autoPrepareEnv: Boolean,
    onSelectVersion: (String) -> Unit,
    onReloadVersions: () -> Unit,
    onToggleAutoEnv: (Boolean) -> Unit
) {
    var showAll by rememberSaveable(selectedCore.name) { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "选择 ${selectedCore.displayName} 版本",
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground
            )
            val sub = when {
                audience == SetupAudience.CrossPlay && geyserCompat?.isLiveFetched == true &&
                    (geyserCompat.platform == GeyserPlatform.Fabric || geyserCompat.platform == GeyserPlatform.NeoForge) ->
                    "已实时同步 Geyser 支持的 ${geyserCompat.supportedVersions.size} 个版本"
                audience == SetupAudience.CrossPlay && GeyserPlatform.forCore(selectedCore) == GeyserPlatform.Spigot ->
                    "1.16+ 均支持互通，旧版本自动补装 ViaVersion"
                else -> "优先推荐最新稳定版，已自动校验所需运行环境"
            }
            Text(sub, fontSize = 12.sp, color = Muted)
        }
        IconButton(onClick = onReloadVersions, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Outlined.Refresh, contentDescription = "刷新", tint = Mint, modifier = Modifier.size(18.dp))
        }
    }
    Spacer(Modifier.height(14.dp))

    if (isLoadingVersions && versions.isEmpty()) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, Line),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Mint)
                Text("正在获取 ${selectedCore.displayName} 版本列表…", fontSize = 12.5.sp, color = Muted)
            }
        }
    } else if (versions.isEmpty()) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Coral.copy(alpha = 0.08f),
            border = BorderStroke(1.dp, Coral.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "暂未获取到版本列表，请检查网络后点击右上角刷新。",
                fontSize = 12.5.sp,
                color = Coral,
                modifier = Modifier.padding(14.dp)
            )
        }
    } else {
        val displayed = if (showAll) versions else versions.take(12)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            displayed.chunked(3).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowItems.forEach { item ->
                        val isSel = selectedVersion == item.version
                        Surface(
                            onClick = { if (item.compatible) onSelectVersion(item.version) },
                            enabled = item.compatible,
                            shape = RoundedCornerShape(11.dp),
                            color = when {
                                isSel -> Mint
                                !item.compatible -> Line.copy(alpha = 0.25f)
                                item.recommended -> Mint.copy(alpha = 0.10f)
                                else -> MaterialTheme.colorScheme.surface
                            },
                            border = BorderStroke(
                                width = if (isSel) 0.dp else 1.dp,
                                color = when {
                                    isSel -> Color.Transparent
                                    item.recommended -> Mint.copy(alpha = 0.5f)
                                    else -> Line
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = item.version,
                                    fontSize = 12.5.sp,
                                    fontWeight = if (isSel || item.recommended) FontWeight.Bold else FontWeight.Medium,
                                    color = when {
                                        isSel -> Color(0xFF0A1F14)
                                        !item.compatible -> Muted.copy(alpha = 0.4f)
                                        else -> MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1
                                )
                                val tinyTag = when {
                                    item.recommended -> "推荐"
                                    item.needsViaVersion && item.compatible -> "自动补Via"
                                    !item.compatible -> "不支持互通"
                                    else -> null
                                }
                                if (tinyTag != null) {
                                    Text(
                                        text = tinyTag,
                                        fontSize = 8.5.sp,
                                        color = when {
                                            isSel -> Color(0xFF0A1F14).copy(alpha = 0.8f)
                                            !item.compatible -> Coral.copy(alpha = 0.7f)
                                            item.needsViaVersion -> Amber
                                            else -> Mint
                                        }
                                    )
                                }
                            }
                        }
                    }
                    repeat(3 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        if (versions.size > 12) {
            TextButton(
                onClick = { showAll = !showAll },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                modifier = Modifier.padding(top = 4.dp)
            ) {
                Text(
                    text = if (showAll) "收起旧版本" else "显示全部 ${versions.size} 个版本",
                    fontSize = 12.sp,
                    color = Mint,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }

    // 紧凑运行环境预检条
    Spacer(Modifier.height(12.dp))
    val envAccent = if (envReadiness.isReady) Mint else Amber
    Surface(
        shape = RoundedCornerShape(13.dp),
        color = envAccent.copy(alpha = 0.09f),
        border = BorderStroke(1.dp, envAccent.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (envReadiness.isReady) Icons.Outlined.CheckCircle else Icons.Outlined.Info,
                null,
                tint = envAccent,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(9.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(envReadiness.runtimeLabel, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                Text(envReadiness.detail, fontSize = 11.sp, color = Muted)
            }
            if (!envReadiness.isReady) {
                Switch(checked = autoPrepareEnv, onCheckedChange = onToggleAutoEnv)
            }
        }
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// Step 4: 名称（含实时重名提醒）、内存与基础玩法 + 更多设置弹窗（一屏看完）
// ═════════════════════════════════════════════════════════════════════════════

@Composable
private fun Step4IdentityAndRulesCompact(
    audience: SetupAudience,
    core: ServerCore,
    serverName: String,
    placeholderName: String,
    duplicateName: String?,
    maxHeapMb: Int,
    ramRec: RamRecommendation,
    gamemode: String,
    difficulty: String,
    moreSummary: String,
    onServerNameChange: (String) -> Unit,
    onMaxHeapChange: (Int) -> Unit,
    onGamemodeChange: (String) -> Unit,
    onDifficultyChange: (String) -> Unit,
    onOpenMoreRules: () -> Unit
) {
    StepTitle("命名与基础设置", "低频项（MOTD、图标、端口、白名单等）收在底部「更多设置」里。")

    // 名称输入 + 实时重名红字提醒
    OutlinedTextField(
        value = serverName,
        onValueChange = onServerNameChange,
        label = { Text("服务器名称") },
        placeholder = { Text(placeholderName) },
        singleLine = true,
        isError = duplicateName != null,
        supportingText = if (duplicateName != null) {
            { Text("已存在同名服务器「$duplicateName」，请换一个名称", color = Coral) }
        } else null,
        shape = RoundedCornerShape(13.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Mint,
            unfocusedBorderColor = Line,
            errorBorderColor = Coral
        ),
        modifier = Modifier.fillMaxWidth()
    )
    Spacer(Modifier.height(6.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        GuidedSetupLogic.defaultNameSuggestions(audience, core).forEach { sug ->
            Surface(
                onClick = { onServerNameChange(sug) },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(0.8.dp, Line)
            ) {
                Text(sug, fontSize = 11.5.sp, color = Muted, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
            }
        }
    }

    // 内存三档 + 滑块（紧凑布局）
    if (core != ServerCore.Bds && core != ServerCore.PocketMine) {
        Spacer(Modifier.height(14.dp))
        Surface(
            shape = RoundedCornerShape(15.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, Line),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Memory, null, tint = Mint, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(7.dp))
                    Text("内存上限 (RAM)", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text("$maxHeapMb MB", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Mint)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    listOf(
                        "省电 ${ramRec.lowMb}M" to ramRec.lowMb,
                        "推荐 ${ramRec.recommendedMb}M" to ramRec.recommendedMb,
                        "高配 ${ramRec.highMb}M" to ramRec.highMb
                    ).forEach { (label, mb) ->
                        val active = maxHeapMb == mb
                        Surface(
                            onClick = { onMaxHeapChange(mb) },
                            shape = RoundedCornerShape(10.dp),
                            color = if (active) Mint.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, if (active) Mint else Line),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = label,
                                fontSize = 11.5.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) Mint else MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(vertical = 7.dp)
                            )
                        }
                    }
                }
                Slider(
                    value = maxHeapMb.toFloat().coerceIn(512f, ramRec.maxSafeMb.toFloat()),
                    onValueChange = { raw ->
                        onMaxHeapChange(((raw / 256f).roundToInt() * 256).coerceIn(512, ramRec.maxSafeMb))
                    },
                    valueRange = 512f..ramRec.maxSafeMb.toFloat(),
                    colors = SliderDefaults.colors(thumbColor = Mint, activeTrackColor = Mint),
                    modifier = Modifier.height(28.dp)
                )
            }
        }
    }

    // 游戏模式 & 难度（紧凑分段）
    Spacer(Modifier.height(12.dp))
    Surface(
        shape = RoundedCornerShape(15.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SegmentedOptionBar(
                options = listOf("survival" to "生存", "creative" to "创造", "adventure" to "冒险"),
                selected = gamemode,
                onSelect = onGamemodeChange
            )
            SegmentedOptionBar(
                options = listOf("peaceful" to "和平", "easy" to "简单", "normal" to "普通", "hard" to "困难"),
                selected = difficulty,
                onSelect = onDifficultyChange
            )
        }
    }

    // 低频高级设置收进弹窗入口（绝不撑爆页面）
    Spacer(Modifier.height(10.dp))
    Surface(
        onClick = onOpenMoreRules,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Outlined.Tune, null, tint = Indigo, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("更多设置（MOTD / 图标 / 高级参数）", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(moreSummary, fontSize = 11.sp, color = Muted)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Muted, modifier = Modifier.size(18.dp))
        }
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// Step 5: 联机与互通（一屏紧凑展示）
// ═════════════════════════════════════════════════════════════════════════════

@Composable
private fun Step5NetworkCompact(
    audience: SetupAudience,
    core: ServerCore,
    isChinese: Boolean,
    tunnelChoice: SetupTunnelChoice,
    installGeyserStack: Boolean,
    autoUpdateGeyser: Boolean,
    applyMobilePerfPreset: Boolean,
    onSelectTunnel: (SetupTunnelChoice) -> Unit,
    onToggleInstallGeyser: (Boolean) -> Unit,
    onToggleAutoUpdateGeyser: (Boolean) -> Unit,
    onToggleMobilePerf: (Boolean) -> Unit
) {
    val tunnels = remember(isChinese) { GuidedSetupLogic.recommendedTunnels(isChinese) }

    StepTitle(
        "联机与互通设置",
        if (isChinese) "已按国内网络优先推荐低延迟穿透方案。" else "Choose how players connect."
    )

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            tunnels.forEachIndexed { idx, item ->
                val isSel = tunnelChoice == item.choice
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (isSel) Mint.copy(alpha = 0.08f) else Color.Transparent)
                        .clickable { onSelectTunnel(item.choice) }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioCircleIndicator(selected = isSel)
                    Spacer(Modifier.width(10.dp))
                    Icon(tunnelIcon(item.choice), null, tint = if (isSel) Mint else Muted, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(item.title, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                            if (item.badge != null) {
                                Spacer(Modifier.width(6.dp))
                                val bColor = if (item.isWarningBadge) Amber else if (item.isRecommended) Mint else Muted
                                Text(
                                    text = item.badge,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = bColor,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(bColor.copy(alpha = 0.14f))
                                        .padding(horizontal = 6.dp, vertical = 1.dp)
                                )
                            }
                        }
                        Text(item.subtitle, fontSize = 11.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (idx < tunnels.lastIndex) {
                    HorizontalDivider(color = Line.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 14.dp))
                }
            }
        }
    }

    Spacer(Modifier.height(12.dp))
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) {
            if (audience == SetupAudience.CrossPlay && GeyserPlatform.forCore(core) != null) {
                CompactSwitchRow(
                    title = "自动安装 Geyser 互通全家桶",
                    subtitle = "Geyser + Floodgate + 自动校准 config.yml",
                    checked = installGeyserStack,
                    onCheckedChange = onToggleInstallGeyser
                )
                if (installGeyserStack) {
                    HorizontalDivider(color = Line.copy(alpha = 0.5f))
                    CompactSwitchRow(
                        title = "启动前自动更新 Geyser",
                        subtitle = "24h 节流检查，更新前自动备份旧版",
                        checked = autoUpdateGeyser,
                        onCheckedChange = onToggleAutoUpdateGeyser
                    )
                }
                HorizontalDivider(color = Line.copy(alpha = 0.5f))
            }
            CompactSwitchRow(
                title = "应用手机流畅视野预设",
                subtitle = "自动优化视距与模拟距离，减少掉帧发热",
                checked = applyMobilePerfPreset,
                onCheckedChange = onToggleMobilePerf
            )
        }
    }
}

@Composable
private fun CompactSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, fontSize = 11.sp, color = Muted)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// Step 6: 确认清单（一屏全览，左侧图标 + 右侧值 + 点击直达修改）
// ═════════════════════════════════════════════════════════════════════════════

@Composable
private fun Step6ReviewCompact(
    draft: GuidedSetupDraft,
    duplicateName: String?,
    envReadiness: EnvReadinessInfo,
    isChinese: Boolean,
    onJumpToStep: (SetupStep) -> Unit
) {
    val tunnelName = GuidedSetupLogic.recommendedTunnels(isChinese)
        .firstOrNull { it.choice == draft.tunnelChoice }?.title ?: "仅本地 Wi-Fi"

    // 顶部紧凑服务器预览卡（点击可跳转改名）
    Surface(
        onClick = { onJumpToStep(SetupStep.IdentityAndRules) },
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (duplicateName != null) Coral else Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val preset = GuidedSetupLogic.ICON_PRESETS.firstOrNull { it.id == draft.iconPresetId }
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (preset != null) {
                            Brush.linearGradient(listOf(Color(preset.primaryColorHex), Color(preset.accentColorHex)))
                        } else {
                            Brush.linearGradient(listOf(Indigo, Indigo.copy(alpha = 0.75f)))
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = preset?.symbol ?: draft.serverName.take(2),
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = draft.serverName,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (duplicateName != null) "⚠ 与已有服务器「$duplicateName」重名，点此修改"
                    else GuidedSetupLogic.stripColorCodes(draft.motd),
                    fontSize = 12.sp,
                    color = if (duplicateName != null) Coral else Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Muted, modifier = Modifier.size(18.dp))
        }
    }

    Spacer(Modifier.height(6.dp))
    Text("朋友在服务器列表里看到的样子", fontSize = 11.5.sp, color = Muted)
    Spacer(Modifier.height(12.dp))

    // 单张清爽分组清单卡
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            ReviewIconRow(
                icon = Icons.Outlined.Dns,
                label = "核心",
                value = draft.core.displayName + if (draft.core == ServerCore.Fabric && draft.installFabricOptPack) "（优化版）" else "",
                onClick = { onJumpToStep(SetupStep.Core) }
            )
            HorizontalDivider(color = Line.copy(alpha = 0.45f), modifier = Modifier.padding(horizontal = 14.dp))
            ReviewIconRow(
                icon = Icons.Outlined.Tag,
                label = "版本",
                value = draft.version,
                onClick = { onJumpToStep(SetupStep.Version) }
            )
            if (draft.core == ServerCore.Fabric && draft.installFabricOptPack) {
                HorizontalDivider(color = Line.copy(alpha = 0.45f), modifier = Modifier.padding(horizontal = 14.dp))
                ReviewIconRow(
                    icon = Icons.Outlined.Bolt,
                    label = "性能模组",
                    value = "已选 ${draft.selectedOptPackSlugs.size} 款",
                    onClick = { onJumpToStep(SetupStep.Core) }
                )
            }
            if (draft.core != ServerCore.Bds && draft.core != ServerCore.PocketMine) {
                HorizontalDivider(color = Line.copy(alpha = 0.45f), modifier = Modifier.padding(horizontal = 14.dp))
                ReviewIconRow(
                    icon = Icons.Outlined.Memory,
                    label = "RAM",
                    value = "${draft.maxHeapMb} MB",
                    onClick = { onJumpToStep(SetupStep.IdentityAndRules) }
                )
            }
            HorizontalDivider(color = Line.copy(alpha = 0.45f), modifier = Modifier.padding(horizontal = 14.dp))
            ReviewIconRow(
                icon = Icons.Outlined.SportsEsports,
                label = "模式 · 难度",
                value = "${gamemodeLabel(draft.gamemode)} · ${difficultyLabel(draft.difficulty)}",
                onClick = { onJumpToStep(SetupStep.IdentityAndRules) }
            )
            HorizontalDivider(color = Line.copy(alpha = 0.45f), modifier = Modifier.padding(horizontal = 14.dp))
            ReviewIconRow(
                icon = Icons.Outlined.Shield,
                label = "玩家端",
                value = when (draft.audience) {
                    SetupAudience.CrossPlay -> if (draft.installGeyserStack) "Java + 基岩（含 Geyser）" else "Java + 基岩"
                    SetupAudience.JavaOnly -> "仅 Java 版"
                    SetupAudience.BedrockOnly -> "仅基岩版"
                },
                onClick = { onJumpToStep(SetupStep.Audience) }
            )
            HorizontalDivider(color = Line.copy(alpha = 0.45f), modifier = Modifier.padding(horizontal = 14.dp))
            ReviewIconRow(
                icon = Icons.Outlined.Public,
                label = "联机",
                value = tunnelName,
                onClick = { onJumpToStep(SetupStep.NetworkAndExtras) }
            )
            if (!envReadiness.isReady) {
                HorizontalDivider(color = Line.copy(alpha = 0.45f), modifier = Modifier.padding(horizontal = 14.dp))
                ReviewIconRow(
                    icon = Icons.Outlined.Settings,
                    label = "运行环境",
                    value = if (draft.autoPrepareEnv) "创建时自动准备" else "稍后手动安装",
                    onClick = { onJumpToStep(SetupStep.Version) }
                )
            }
        }
    }
}

@Composable
private fun ReviewIconRow(
    icon: ImageVector,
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
        Icon(icon, null, tint = Muted, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(12.dp))
        Text(label, fontSize = 13.5.sp, color = Muted, modifier = Modifier.weight(1f))
        Text(
            text = value,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.width(4.dp))
        Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = Muted.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
    }
}

private fun gamemodeLabel(mode: String) = when (mode) {
    "creative" -> "创造"
    "adventure" -> "冒险"
    else -> "生存"
}

private fun difficultyLabel(diff: String) = when (diff) {
    "peaceful" -> "和平"
    "easy" -> "简单"
    "hard" -> "困难"
    else -> "普通"
}

// ═════════════════════════════════════════════════════════════════════════════
// 极简底部单按钮 CTA
// ═════════════════════════════════════════════════════════════════════════════

@Composable
private fun CompactBottomCta(
    isFinal: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 10.dp)
    ) {
        Button(
            onClick = onClick,
            enabled = enabled,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isFinal) Mint else Indigo,
                contentColor = if (isFinal) Color(0xFF0A1F14) else Color.White
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
        ) {
            if (isFinal) {
                Icon(Icons.Outlined.PlayArrow, null, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(6.dp))
                Text("开始创建服务器", fontSize = 15.sp, fontWeight = FontWeight.Bold)
            } else {
                Text("继续", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(5.dp))
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, modifier = Modifier.size(17.dp))
            }
        }
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// 本地导入页（带重名校验）
// ═════════════════════════════════════════════════════════════════════════════

@Composable
private fun LocalImportPane(
    vm: McViewModel,
    existingNames: List<String>,
    onImported: () -> Unit
) {
    var customName by rememberSaveable { mutableStateOf("") }
    val dup = remember(customName, existingNames) { GuidedSetupLogic.findDuplicateName(customName, existingNames) }

    val jarLauncher = rememberSafeLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            vm.importServerFromJar(uri, customName.trim().ifBlank { null })
            onImported()
        }
    }
    val archiveLauncher = rememberSafeLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            vm.importServerFromArchive(uri, customName.trim().ifBlank { null })
            onImported()
        }
    }
    val folderLauncher = rememberSafeLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            vm.importServerFromFolder(uri, customName.trim().ifBlank { null })
            onImported()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        OutlinedTextField(
            value = customName,
            onValueChange = { customName = it },
            label = { Text("自定义服务器名称（可选，留空自动识别）") },
            singleLine = true,
            isError = dup != null,
            supportingText = if (dup != null) {
                { Text("已存在同名服务器「$dup」，请换一个名称", color = Coral) }
            } else null,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )
        SectionLabel("选择导入方式", topPadding = 16.dp)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, Line),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column {
                HubActionRow(
                    icon = Icons.Outlined.UploadFile,
                    tint = Indigo,
                    title = "导入本地核心文件（.jar / .phar）",
                    subtitle = "选取单个核心文件并自动创建独立目录",
                    onClick = { if (dup == null) jarLauncher.launch(arrayOf("*/*")) }
                )
                HorizontalDivider(color = Line.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 16.dp))
                HubActionRow(
                    icon = Icons.Outlined.FolderZip,
                    tint = Mint,
                    title = "导入整合包 / 压缩包（.zip）",
                    subtitle = "自动解压并识别核心与启动入口",
                    onClick = { if (dup == null) archiveLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) }
                )
                HorizontalDivider(color = Line.copy(alpha = 0.5f), modifier = Modifier.padding(horizontal = 16.dp))
                HubActionRow(
                    icon = Icons.Outlined.FolderOpen,
                    tint = Amber,
                    title = "导入本地服务器文件夹",
                    subtitle = "从手机存储直接选取完整服务器目录",
                    onClick = { if (dup == null) folderLauncher.launch(null) }
                )
            }
        }
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// 弹窗：Fabric 8 模组优化包自定义 / 更多设置（MOTD、图标、高级参数） / 线路切换
// ═════════════════════════════════════════════════════════════════════════════

@Composable
private fun FabricOptPackCustomizeDialog(
    enabled: Boolean,
    selectedSlugs: Set<String>,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleSlug: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("Fabric 手机优化包", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("自动安装手机优化包", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Switch(checked = enabled, onCheckedChange = onToggleEnabled)
                }
                if (enabled) {
                    HorizontalDivider(color = Line.copy(alpha = 0.5f))
                    FabricOptimizationPack.MODS.forEach { mod ->
                        val checked = mod.slug in selectedSlugs
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onToggleSlug(mod.slug) }
                                .padding(vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(mod.displayName, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                Text(mod.summary, fontSize = 11.sp, color = Muted)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("完成", color = Mint, fontWeight = FontWeight.Bold) }
        }
    )
}

@Composable
private fun MoreServerRulesDialog(
    core: ServerCore,
    audience: SetupAudience,
    motd: String,
    iconPresetId: String?,
    maxPlayers: Int,
    onlineMode: Boolean,
    serverPort: Int,
    worldSeed: String,
    whiteList: Boolean,
    pvp: Boolean,
    onMotdChange: (String) -> Unit,
    onIconPresetChange: (String?) -> Unit,
    onMaxPlayersChange: (Int) -> Unit,
    onOnlineModeChange: (Boolean) -> Unit,
    onServerPortChange: (Int) -> Unit,
    onWorldSeedChange: (String) -> Unit,
    onWhiteListChange: (Boolean) -> Unit,
    onPvpChange: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("更多服务器设置", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = motd,
                    onValueChange = onMotdChange,
                    label = { Text("服务器标语 (MOTD)") },
                    maxLines = 2,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                MotdQuickColorBar(onInsertCode = { onMotdChange(motd + it) })

                if (!core.isBedrock) {
                    Text("图标预设 (server-icon.png)", fontSize = 12.sp, color = Muted)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val noneSel = iconPresetId == null
                        Surface(
                            onClick = { onIconPresetChange(null) },
                            shape = RoundedCornerShape(9.dp),
                            color = if (noneSel) Mint.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, if (noneSel) Mint else Line)
                        ) {
                            Text("默认", fontSize = 11.5.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                        }
                        GuidedSetupLogic.ICON_PRESETS.forEach { preset ->
                            val sel = iconPresetId == preset.id
                            Surface(
                                onClick = { onIconPresetChange(preset.id) },
                                shape = RoundedCornerShape(9.dp),
                                color = if (sel) Mint.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceVariant,
                                border = BorderStroke(1.dp, if (sel) Mint else Line)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(Brush.linearGradient(listOf(Color(preset.primaryColorHex), Color(preset.accentColorHex)))),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(preset.symbol, color = Color.White, fontSize = 10.sp)
                                    }
                                    Text(preset.label, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = serverPort.toString(),
                        onValueChange = { t -> t.filter(Char::isDigit).toIntOrNull()?.let { onServerPortChange(it.coerceAtMost(65535)) } },
                        label = { Text("端口") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = maxPlayers.toString(),
                        onValueChange = { t -> t.filter(Char::isDigit).toIntOrNull()?.let { onMaxPlayersChange(it.coerceIn(1, 200)) } },
                        label = { Text("最大人数") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = worldSeed,
                    onValueChange = onWorldSeedChange,
                    label = { Text("世界种子（留空随机）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                CompactSwitchRow(
                    title = "正版账号验证 (online-mode)",
                    subtitle = if (audience == SetupAudience.CrossPlay) "基岩端由 Floodgate 接管" else "关闭允许离线账号进入",
                    checked = onlineMode,
                    onCheckedChange = onOnlineModeChange
                )
                CompactSwitchRow("开启白名单 (white-list)", "仅白名单玩家可加入", whiteList, onWhiteListChange)
                if (!core.isBedrock) {
                    CompactSwitchRow("允许 PVP", "玩家间可互相攻击", pvp, onPvpChange)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("确定", color = Mint, fontWeight = FontWeight.Bold) }
        }
    )
}

@Composable
private fun DownloadMirrorQuickDialog(
    current: DownloadMirror,
    onSelect: (DownloadMirror) -> Unit,
    onDismiss: () -> Unit
) {
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text("切换下载线路", fontSize = 16.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("国内推荐「自动」或「Gitee 国内源」；海外网络可切「GitHub 直连」。", fontSize = 12.sp, color = Muted)
                Spacer(Modifier.height(4.dp))
                DownloadMirror.entries.filterNot { it.retired }.forEach { m ->
                    val sel = m == current
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (sel) Mint.copy(alpha = 0.12f) else Color.Transparent)
                            .clickable { onSelect(m) }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(m.displayName, fontSize = 13.5.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium, color = if (sel) Mint else MaterialTheme.colorScheme.onSurface)
                        if (sel) Icon(Icons.Outlined.Check, null, tint = Mint, modifier = Modifier.size(16.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

// ═════════════════════════════════════════════════════════════════════════════
// 执行进度面板（详细速度 / 大小 / ETA / 来源 + 失败明确提示）
// ═════════════════════════════════════════════════════════════════════════════

@Composable
private fun SetupExecutionPanel(
    state: SetupExecutionState,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onStartNow: () -> Unit,
    onGoDashboard: () -> Unit,
    onCreateAnother: () -> Unit
) {
    val animatedProgress by animateFloatAsState(
        targetValue = (state.progressPercent / 100f).coerceIn(0f, 1f),
        animationSpec = tween(250),
        label = "setup_exec_progress"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        when (state.stage) {
            SetupExecutionStage.Success -> {
                Box(
                    modifier = Modifier.size(72.dp).clip(CircleShape).background(Mint.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Outlined.CheckCircle, null, tint = Mint, modifier = Modifier.size(44.dp))
                }
                Spacer(Modifier.height(16.dp))
                Text(state.statusText, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Spacer(Modifier.height(6.dp))
                Text(state.detailText, fontSize = 13.sp, color = Muted, textAlign = TextAlign.Center)
                if (state.completedItems.isNotEmpty() || state.warnings.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    ExecutionChecklistCard(state.completedItems, state.warnings)
                }
                Spacer(Modifier.height(22.dp))
                Button(
                    onClick = onStartNow,
                    colors = ButtonDefaults.buttonColors(containerColor = Mint, contentColor = Color(0xFF0A1F14)),
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Icon(Icons.Outlined.PlayArrow, null)
                    Spacer(Modifier.width(6.dp))
                    Text("立即启动服务器", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = onGoDashboard, shape = CircleShape, modifier = Modifier.weight(1f).height(42.dp)) { Text("前往概览") }
                    OutlinedButton(onClick = onCreateAnother, shape = CircleShape, modifier = Modifier.weight(1f).height(42.dp)) { Text("再建一个") }
                }
            }

            SetupExecutionStage.Failed -> {
                Box(
                    modifier = Modifier.size(68.dp).clip(CircleShape).background(Coral.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Outlined.ErrorOutline, null, tint = Coral, modifier = Modifier.size(40.dp))
                }
                Spacer(Modifier.height(14.dp))
                Text(state.statusText, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(state.errorMessage ?: state.detailText, fontSize = 13.sp, color = Coral, textAlign = TextAlign.Center)
                Spacer(Modifier.height(22.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(onClick = onCancel, shape = CircleShape, modifier = Modifier.weight(1f).height(44.dp)) { Text("返回修改") }
                    Button(onClick = onRetry, colors = ButtonDefaults.buttonColors(containerColor = Indigo), shape = CircleShape, modifier = Modifier.weight(1f).height(44.dp)) { Text("重试") }
                }
            }

            else -> {
                Box(
                    modifier = Modifier.size(68.dp).clip(CircleShape).background(Mint.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = Mint, strokeWidth = 3.dp, modifier = Modifier.size(34.dp))
                }
                Spacer(Modifier.height(16.dp))
                if (state.totalSteps > 0) {
                    Text("步骤 ${state.stepIndex.coerceAtLeast(1)} / ${state.totalSteps}", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = Mint)
                    Spacer(Modifier.height(4.dp))
                }
                Text(state.statusText, fontSize = 17.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                Spacer(Modifier.height(14.dp))
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier.fillMaxWidth().height(7.dp).clip(CircleShape),
                    color = Mint
                )
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(state.currentFileName.ifBlank { "准备中…" }, fontSize = 12.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Text("${state.progressPercent}%", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Mint)
                }
                Spacer(Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, Line),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 13.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(state.detailText.ifBlank { "正在建立连接…" }, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        if (state.sourceLabel.isNotBlank()) {
                            Text("当前线路：${state.sourceLabel}", fontSize = 11.sp, color = Muted)
                        }
                    }
                }
                if (state.completedItems.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    ExecutionChecklistCard(state.completedItems, emptyList())
                }
                Spacer(Modifier.height(16.dp))
                TextButton(onClick = onCancel) { Text("取消创建", color = Coral) }
            }
        }
    }
}

@Composable
private fun ExecutionChecklistCard(completedItems: List<String>, warnings: List<String>) {
    Surface(
        shape = RoundedCornerShape(13.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            completedItems.forEach { item ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Outlined.Check, null, tint = Mint, modifier = Modifier.size(14.dp))
                    Text(item, fontSize = 12.sp)
                }
            }
            warnings.forEach { w ->
                Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Outlined.Info, null, tint = Amber, modifier = Modifier.size(14.dp))
                    Text(w, fontSize = 11.5.sp, color = Muted)
                }
            }
        }
    }
}

// ═════════════════════════════════════════════════════════════════════════════
// 公共精致视觉原语
// ═════════════════════════════════════════════════════════════════════════════

@Composable
private fun StepTitle(title: String, subtitle: String) {
    Text(title, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
    Spacer(Modifier.height(4.dp))
    Text(subtitle, fontSize = 12.5.sp, color = Muted, lineHeight = 17.sp)
    Spacer(Modifier.height(14.dp))
}

@Composable
private fun SectionLabel(text: String, topPadding: Dp = 14.dp) {
    Text(
        text = text,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.Bold,
        color = Muted,
        modifier = Modifier.padding(top = topPadding, bottom = 8.dp)
    )
}

@Composable
private fun SelectionCheckCircle(selected: Boolean) {
    Box(
        modifier = Modifier
            .size(21.dp)
            .clip(CircleShape)
            .background(if (selected) Mint else Color.Transparent)
            .border(if (selected) 0.dp else 1.5.dp, if (selected) Color.Transparent else Line, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (selected) Icon(Icons.Outlined.Check, null, tint = Color(0xFF0A1F14), modifier = Modifier.size(13.dp))
    }
}

@Composable
private fun RadioCircleIndicator(selected: Boolean) {
    Box(
        modifier = Modifier
            .size(19.dp)
            .clip(CircleShape)
            .border(if (selected) 2.dp else 1.5.dp, if (selected) Mint else Line, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (selected) Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(Mint))
    }
}

@Composable
private fun <T> SegmentedOptionBar(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit
) {
    val isDark = LocalSkin.current.isDark
    val containerBg = if (isDark) Color.White.copy(alpha = 0.06f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(containerBg)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        options.forEach { (value, label) ->
            val active = value == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (active) MaterialTheme.colorScheme.surface else Color.Transparent)
                    .then(if (active) Modifier.border(0.8.dp, Line.copy(alpha = 0.8f), RoundedCornerShape(8.dp)) else Modifier)
                    .clickable { onSelect(value) }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontSize = 12.5.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) Mint else Muted,
                    maxLines = 1
                )
            }
        }
    }
}

private fun coreAccentColor(core: ServerCore): Color = when (core) {
    ServerCore.Paper -> Color(0xFF3B82F6)
    ServerCore.Purpur -> Color(0xFF8B5CF6)
    ServerCore.Spigot -> Color(0xFFF59E0B)
    ServerCore.Fabric -> Color(0xFFD97706)
    ServerCore.NeoForge -> Color(0xFFEA580C)
    ServerCore.Forge -> Color(0xFF64748B)
    ServerCore.Vanilla -> Color(0xFF10B981)
    ServerCore.Leaves -> Color(0xFF14B8A6)
    ServerCore.Leaf -> Color(0xFF0EA5E9)
    ServerCore.Bds -> Color(0xFF22C55E)
    ServerCore.PowerNukkitX -> Color(0xFF06B6D4)
    ServerCore.PocketMine -> Color(0xFFEC4899)
    else -> Color(0xFF6366F1)
}

private fun coreIcon(core: ServerCore): ImageVector = when (core) {
    ServerCore.Paper, ServerCore.Purpur, ServerCore.Spigot, ServerCore.Leaf -> Icons.Outlined.Bolt
    ServerCore.Fabric, ServerCore.NeoForge, ServerCore.Forge, ServerCore.Quilt -> Icons.Outlined.Extension
    ServerCore.Bds, ServerCore.PowerNukkitX, ServerCore.PocketMine, ServerCore.Allay -> Icons.Outlined.Smartphone
    else -> Icons.Outlined.Dns
}

private fun tunnelIcon(choice: SetupTunnelChoice): ImageVector = when (choice) {
    SetupTunnelChoice.LocalOnly -> Icons.Outlined.Wifi
    SetupTunnelChoice.Playit -> Icons.Outlined.Public
    SetupTunnelChoice.SakuraFrp, SetupTunnelChoice.MeFrp -> Icons.Outlined.Cloud
    SetupTunnelChoice.Frp -> Icons.Outlined.Router
    SetupTunnelChoice.EasyTier -> Icons.Outlined.Hub
    SetupTunnelChoice.Later -> Icons.Outlined.Schedule
}
