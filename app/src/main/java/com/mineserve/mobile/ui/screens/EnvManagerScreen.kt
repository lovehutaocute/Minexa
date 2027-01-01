package com.mineserve.mobile.ui.screens

import android.content.Intent
import android.net.Uri
import com.mineserve.mobile.ui.components.rememberSafeLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Coffee
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.R
import com.mineserve.mobile.data.JavaRuntime
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.PhpVersion
import com.mineserve.mobile.data.StepStatus
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.runtime.TermuxBootstrapInstaller
import com.mineserve.mobile.server.tunnel.easytier.EasyTierEngineStore
import com.mineserve.mobile.server.tunnel.frpc.FrpcEngineConfig
import com.mineserve.mobile.ui.AnimatedCardVisibility
import com.mineserve.mobile.ui.HintNote
import com.mineserve.mobile.ui.IconBadge
import com.mineserve.mobile.ui.JavaRuntimeGroupList
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.SegmentedTabs
import com.mineserve.mobile.ui.SmoothProgressBar
import com.mineserve.mobile.ui.StatusDotPill
import com.mineserve.mobile.ui.StepRow
import com.mineserve.mobile.ui.TonalSurfaceCard
import com.mineserve.mobile.ui.WarnNote
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.components.skinButtonColors
import com.mineserve.mobile.ui.components.skinTileOverlay
import com.mineserve.mobile.ui.installStepLabel
import com.mineserve.mobile.ui.pageSurface
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.CoralSoft
import com.mineserve.mobile.ui.theme.FieldBg
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.LocalGlassEnabled
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Mint
import com.mineserve.mobile.ui.theme.MintSoft
import com.mineserve.mobile.ui.theme.Muted
import com.mineserve.mobile.ui.theme.frostedGlass
import com.mineserve.mobile.ui.theme.pressScale
import com.mineserve.mobile.ui.theme.rememberTickHaptic
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** Tab 下标：崩溃页「前往安装」跳转到 Java 模块时使用 */
const val ENV_TAB_JAVA = 0
const val ENV_TAB_DEPS = 1
/** BDS 专用运行环境（PRoot + box64），与 Java 那套无关。 */
const val ENV_TAB_BDS = 4
const val ENV_TAB_TERMUX = 2
const val ENV_TAB_PHP = 3

/**
 * 依赖与环境管理：Java 版本 / 依赖 / 原生环境 / PHP / BDS 五组模块，
 * 保留各自状态实时反馈与卸载 / 重装 / 安装等操作。
 */
@Composable
fun EnvManagerScreen(vm: McViewModel, initialTab: Int, onBack: () -> Unit) {
    var tab by remember { mutableStateOf(initialTab.coerceIn(0, 4)) }
    var confirmText by remember { mutableStateOf<String?>(null) }
    var confirmAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    val isBootstrapped by vm.isBootstrapped.collectAsState()
    val termuxEnv by vm.termuxEnvState.collectAsState()
    val installedJava by vm.installedJava.collectAsState()
    val installedPhp by vm.installedPhp.collectAsState()
    val bdsStatus by vm.bdsEnvStatus.collectAsState()
    val serverState by vm.serverState.collectAsState()
    val depsInstalled = remember(serverState.installSteps) {
        serverState.installSteps
            .filter { it.step != com.mineserve.mobile.data.InstallStep.Jdk }
            .any { it.status == StepStatus.Done }
    }

    LaunchedEffect(Unit) {
        vm.refreshPhp()
        vm.refreshTermuxEnv()
    }
    LaunchedEffect(Unit) {
        vm.errorFlow.collectLatest { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        vm.messageFlow.collectLatest { snackbarHostState.showSnackbar(it) }
    }

    fun requestConfirm(text: String, action: () -> Unit) {
        confirmText = text
        confirmAction = action
    }

    Scaffold(
        containerColor = pageSurface(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        contentWindowInsets = WindowInsets(0.dp)
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            EnvTopHeader(isBootstrapped = isBootstrapped)

            val envTabs = listOf(
                stringResource(R.string.env_tab_java),
                stringResource(R.string.env_tab_deps),
                stringResource(R.string.env_tab_termux),
                stringResource(R.string.env_tab_php),
                stringResource(R.string.env_tab_bds)
            )
            val envDots = listOf(
                if (installedJava.isNotEmpty()) Mint else null,
                if (depsInstalled) Mint else null,
                if (termuxEnv.installed) Mint else null,
                if (installedPhp.isNotEmpty()) Mint else null,
                if (bdsStatus.installed) Mint else null
            )
            SegmentedTabs(
                options = envTabs,
                selectedIndex = tab,
                dots = envDots,
                modifier = Modifier.padding(horizontal = McSpacing.Page, vertical = 6.dp),
                onSelect = { tab = it }
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 2.dp, bottom = 16.dp)
            ) {
                when (tab) {
                    ENV_TAB_JAVA -> JavaModule(vm, ::requestConfirm)
                    ENV_TAB_DEPS -> DependenciesModule(vm, ::requestConfirm)
                    ENV_TAB_PHP -> PhpModule(vm, ::requestConfirm)
                    ENV_TAB_BDS -> BdsEnvironmentModule(vm, ::requestConfirm)
                    else -> TermuxModule(vm, ::requestConfirm)
                }
            }
        }
    }

    confirmText?.let { text ->
        val action = confirmAction
        AppDialog(
            onDismissRequest = { confirmText = null; confirmAction = null },
            shape = McShape.Dialog,
            title = { Text(stringResource(R.string.env_confirm_title), fontWeight = FontWeight.Bold) },
            text = { Text(text, color = Muted, fontSize = 12.sp, lineHeight = 18.sp) },
            confirmButton = {
                TextButton(onClick = {
                    confirmText = null
                    confirmAction?.invoke()
                    confirmAction = null
                }) { Text(stringResource(R.string.env_confirm_ok), color = Coral, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmText = null; confirmAction = null }) {
                    Text(stringResource(R.string.env_cancel), color = Muted)
                }
            }
        )
    }
}

/**
 * 二级页顶部紧凑页头：左侧让出 McApp 悬浮返回键（8 + 40 + 10 = 58dp），
 * 展示页面主标题、副标题与右侧环境总览胶囊。
 */
@Composable
private fun EnvTopHeader(isBootstrapped: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 58.dp, end = McSpacing.Page, top = 6.dp, bottom = 6.dp)
            .heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.env_title),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = stringResource(R.string.env_header_sub),
                fontSize = 10.5.sp,
                color = Muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        StatusDotPill(
            text = stringResource(
                if (isBootstrapped) R.string.env_status_ready_pill
                else R.string.env_status_need_init_pill
            ),
            color = if (isBootstrapped) Mint else Coral
        )
    }
}

/** 三键操作行：卸载（危险柔底）/ 重装（浅靛蓝）/ 安装（实色主操作） */
@Composable
private fun ActionButtonsRow(
    uninstallEnabled: Boolean,
    reinstallEnabled: Boolean,
    installEnabled: Boolean,
    onUninstall: () -> Unit,
    onReinstall: () -> Unit,
    onInstall: () -> Unit,
    reinstallLabelRes: Int = R.string.env_reinstall,
    reinstallWeight: Float = 1f
) {
    val glass = LocalGlassEnabled.current
    val haptic = rememberTickHaptic()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Button(
            onClick = { haptic(); onUninstall() },
            enabled = uninstallEnabled,
            shape = McShape.ControlCompact,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (glass) Color.Transparent else CoralSoft,
                contentColor = Coral,
                disabledContainerColor = if (glass) Color.Transparent else CoralSoft.copy(alpha = 0.45f),
                disabledContentColor = Coral.copy(alpha = 0.45f)
            ),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            modifier = Modifier
                .weight(1f)
                .height(38.dp)
                .pressScale(0.96f, enabled = uninstallEnabled)
                .frostedGlass(McShape.ControlCompact, enabled = glass, withRim = false)
        ) {
            Text(
                stringResource(R.string.env_uninstall),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Button(
            onClick = { haptic(); onReinstall() },
            enabled = reinstallEnabled,
            shape = McShape.ControlCompact,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (glass) Color.Transparent else IndigoSoft,
                contentColor = Indigo,
                disabledContainerColor = if (glass) Color.Transparent else IndigoSoft.copy(alpha = 0.45f),
                disabledContentColor = Indigo.copy(alpha = 0.45f)
            ),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            modifier = Modifier
                .weight(reinstallWeight)
                .height(38.dp)
                .pressScale(0.96f, enabled = reinstallEnabled)
                .frostedGlass(McShape.ControlCompact, enabled = glass, withRim = false)
        ) {
            Text(
                stringResource(reinstallLabelRes),
                fontSize = if (reinstallWeight > 1.2f) 11.sp else 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Button(
            onClick = { haptic(); onInstall() },
            enabled = installEnabled,
            colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, Indigo),
            shape = McShape.ControlCompact,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
            modifier = Modifier
                .weight(1.08f)
                .height(38.dp)
                .pressScale(0.96f, enabled = installEnabled)
                .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact)
        ) {
            Text(
                stringResource(R.string.env_install),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun OperationBadge(operation: String?) {
    if (operation == null) return
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(McShape.Row)
            .background(IndigoSoft)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Indigo)
        Spacer(Modifier.width(8.dp))
        Text(operation, color = Indigo, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun CardSectionHeader(
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color,
    title: String,
    badgeText: String,
    badgeColor: Color,
    pulsing: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconBadge(icon = icon, containerColor = iconBg, contentColor = iconTint)
            Spacer(Modifier.width(10.dp))
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        StatusDotPill(text = badgeText, color = badgeColor, pulsing = pulsing)
    }
}

// ── Java 版本管理 ─────────────────────────────────────────────

@Composable
private fun JavaModule(vm: McViewModel, requestConfirm: (String, () -> Unit) -> Unit) {
    val installed by vm.installedJava.collectAsState()
    val operation by vm.javaOperation.collectAsState()
    val inFlight by vm.javaInFlight.collectAsState()
    val serverState by vm.serverState.collectAsState()
    val config by vm.config.collectAsState()
    val selected = config.selectedJavaRuntime
    val busy = operation != null
    val running = serverState.isRunning
    val javaReinstallConfirmText = stringResource(R.string.env_java_reinstall_confirm)
    val javaUninstallConfirmText = stringResource(
        R.string.env_java_uninstall_confirm,
        selected.displayName
    )

    LaunchedEffect(Unit) { vm.refreshJava() }
    LaunchedEffect(Unit) { vm.refreshProotContainerSizes() }

    TonalSurfaceCard(animateSize = false) {
        CardSectionHeader(
            icon = Icons.Outlined.Coffee,
            iconBg = IndigoSoft,
            iconTint = Indigo,
            title = stringResource(R.string.dash_java_title),
            badgeText = stringResource(R.string.env_java_installed_count, installed.size),
            badgeColor = if (installed.isNotEmpty()) Mint else Muted,
            pulsing = busy
        )
        Spacer(Modifier.height(10.dp))
        HintNote(stringResource(R.string.env_java_hint))
        AnimatedCardVisibility(visible = running) {
            Column {
                Spacer(Modifier.height(8.dp))
                WarnNote(stringResource(R.string.env_java_running_block))
            }
        }
        AnimatedCardVisibility(visible = operation != null) {
            Column {
                Spacer(Modifier.height(8.dp))
                OperationBadge(operation)
            }
        }
        Spacer(Modifier.height(10.dp))

        var expandedVendors by remember { mutableStateOf(emptySet<JavaVendor>()) }
        JavaRuntimeGroupList(
            installed = installed,
            selected = selected,
            onSelect = { vm.setJavaRuntime(it) },
            enabled = !busy && !running,
            inFlight = inFlight,
            expandedVendors = expandedVendors,
            onToggleVendor = { vendor ->
                expandedVendors = if (vendor in expandedVendors) {
                    expandedVendors - vendor
                } else {
                    expandedVendors + vendor
                }
            },
            prootDistro = config.prootDistro,
            onDistroChange = { distro ->
                vm.applyRuntimeSelection(
                    kind = config.runtimeKind,
                    javaRuntime = JavaRuntime(JavaVendor.Proot, selected.version),
                    phpVersion = config.selectedPhpVersion,
                    prootDistro = distro
                )
            }
        )

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(thickness = 1.dp, color = Line)
        Spacer(Modifier.height(10.dp))

        val selectedInstalled = selected in installed
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.env_java_target_prefix),
                    color = Muted,
                    fontSize = 11.sp
                )
                Text(
                    "${selected.vendor.logName} · ${selected.displayName}",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                stringResource(
                    if (selectedInstalled) R.string.dash_java_installed
                    else R.string.env_java_not_installed
                ),
                color = if (selectedInstalled) Mint else Muted,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(8.dp))
        ActionButtonsRow(
            uninstallEnabled = !busy && !running && selectedInstalled,
            reinstallEnabled = !busy && !running && selectedInstalled,
            installEnabled = !busy && !running && !selectedInstalled,
            onUninstall = {
                requestConfirm(javaUninstallConfirmText) { vm.deleteJava(selected) }
            },
            onReinstall = {
                requestConfirm(javaReinstallConfirmText) { vm.reinstallJava(selected) }
            },
            onInstall = { vm.installJava(selected) }
        )

        if (selected.vendor == JavaVendor.Proot) {
            val distro = config.prootDistro
            val sizes by vm.prootContainerSizes.collectAsState()
            val sizeText = formatBytes(sizes[distro] ?: 0L)
            val confirmText = stringResource(
                R.string.env_proot_delete_container_confirm,
                distro.displayName,
                sizeText
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { requestConfirm(confirmText) { vm.deleteProotContainer(distro) } },
                enabled = !busy && !running,
                shape = McShape.ControlCompact,
                border = BorderStroke(1.dp, Coral.copy(alpha = if (!busy && !running) 0.42f else 0.2f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .frostedGlass(McShape.ControlCompact, withRim = false)
            ) {
                Icon(
                    Icons.Outlined.DeleteOutline,
                    contentDescription = null,
                    tint = Coral,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(
                        R.string.env_proot_delete_container_size,
                        distro.shortName,
                        sizeText
                    ),
                    color = Coral,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// ── 依赖管理（解除卡片嵌套，同级平铺）──────────────────────────

@Composable
private fun DependenciesModule(vm: McViewModel, requestConfirm: (String, () -> Unit) -> Unit) {
    val isBootstrapped by vm.isBootstrapped.collectAsState()
    val isInstalling by vm.isInstalling.collectAsState()
    val installSpeed by vm.installSpeed.collectAsState()
    val serverState by vm.serverState.collectAsState()
    val depsUninstallConfirmText = stringResource(R.string.env_deps_uninstall_confirm)
    val depsReinstallConfirmText = stringResource(R.string.env_deps_reinstall_confirm)
    val steps = remember(serverState.installSteps) {
        serverState.installSteps.filter { it.step != com.mineserve.mobile.data.InstallStep.Jdk }
    }
    val doneCount = remember(steps) { steps.count { it.status == StepStatus.Done } }
    val anyInstalled = doneCount > 0

    // 卡片 1：基础运行依赖
    TonalSurfaceCard {
        CardSectionHeader(
            icon = Icons.Outlined.Inventory2,
            iconBg = MintSoft,
            iconTint = Mint,
            title = stringResource(R.string.env_deps_core_title),
            badgeText = stringResource(R.string.env_deps_steps_done, doneCount, steps.size),
            badgeColor = if (doneCount == steps.size && steps.isNotEmpty()) Mint else Muted,
            pulsing = isInstalling
        )
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.env_deps_hint), color = Muted, fontSize = 11.sp, lineHeight = 16.sp)

        if (isInstalling) {
            Spacer(Modifier.height(8.dp))
            OperationBadge(
                "${stringResource(R.string.env_busy)} " +
                    if (installSpeed > 0) formatSpeed(installSpeed) else ""
            )
        }
        if (!isBootstrapped) {
            Spacer(Modifier.height(8.dp))
            WarnNote(stringResource(R.string.env_deps_need_bootstrap))
        }

        Spacer(Modifier.height(10.dp))
        Surface(
            color = FieldBg,
            shape = McShape.Row,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 2.dp)) {
                steps.forEachIndexed { idx, step ->
                    val tag = when (step.status) {
                        StepStatus.Done -> stringResource(R.string.s361)
                        StepStatus.Active -> stringResource(R.string.s362)
                        StepStatus.Wait -> stringResource(R.string.s363)
                    }
                    StepRow(name = "${idx + 1}. ${installStepLabel(step.step)}", status = step.status, tag = tag)
                    if (idx < steps.lastIndex) {
                        HorizontalDivider(thickness = 1.dp, color = Line)
                    }
                }
            }
        }
        if (steps.isNotEmpty() && !anyInstalled) {
            Spacer(Modifier.height(6.dp))
            Text(stringResource(R.string.env_deps_none_installed), color = Muted, fontSize = 11.sp)
        }
        Spacer(Modifier.height(12.dp))
        ActionButtonsRow(
            uninstallEnabled = !isInstalling && anyInstalled,
            reinstallEnabled = !isInstalling && isBootstrapped,
            installEnabled = !isInstalling && isBootstrapped,
            onUninstall = {
                requestConfirm(depsUninstallConfirmText) { vm.deleteDependencies() }
            },
            onReinstall = {
                requestConfirm(depsReinstallConfirmText) { vm.reinstallDependencies() }
            },
            onInstall = { vm.installDependencies() }
        )
    }

    // 卡片 2 & 3 & 4：frpc 引擎、EasyTier 引擎与 Geyser 原生 NetherNet 库
    FrpcEngineSection(vm = vm)
    EasyTierEngineSection(vm = vm)
    NetherNetNativeSection(vm = vm)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NetherNetNativeSection(vm: McViewModel) {
    val status by vm.netherNetStatus.collectAsState()
    val download by vm.netherNetDownload.collectAsState()
    val message by vm.netherNetMessage.collectAsState()

    LaunchedEffect(Unit) { vm.refreshNetherNetNative() }

    var confirmDelete by remember { mutableStateOf(false) }

    if (confirmDelete) {
        AppDialog(
            onDismissRequest = { confirmDelete = false },
            shape = McShape.Dialog,
            title = { Text("删除原生 NetherNet 库", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "删除后，Pojav / Termux 原生 Java 运行 Geyser 互通服时将无法直连基岩版 1.26.60+，需要重新下载或切换 PRoot。",
                    color = Muted,
                    fontSize = 12.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.deleteNetherNetNative()
                }) { Text("删除", color = Coral, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text(stringResource(R.string.env_cancel), color = Muted)
                }
            }
        )
    }

    TonalSurfaceCard {
        CardSectionHeader(
            icon = Icons.Outlined.Hub,
            iconBg = if (status.installed) MintSoft else FieldBg,
            iconTint = if (status.installed) Mint else Muted,
            title = "Geyser 原生 NetherNet 库",
            badgeText = if (status.installed) "已安装" else "按需下载",
            badgeColor = if (status.installed) Mint else Muted
        )

        EngineMetaStrip(status.version, status.sizeBytes, null)

        Spacer(Modifier.height(8.dp))
        Text(
            "Android arm64-v8a 原生 libdatachannel-java.so（约 3.8 MB），让 Pojav 原生 Java 免 PRoot 直接支持基岩版 1.26.60+ / 1.26.71 互通。创建或启动互通服时会自动按需下载与更新。",
            color = Muted,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )

        if (!message.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                message.orEmpty(),
                color = if (message!!.contains("失败")) Coral else Mint,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }

        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val downloading = download is McViewModel.DownloadState.Downloading
            Button(
                modifier = Modifier
                    .height(36.dp)
                    .pressScale(0.96f, enabled = !downloading)
                    .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact),
                colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, MaterialTheme.colorScheme.primary),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                onClick = { vm.downloadOrUpdateNetherNetNative() },
                enabled = !downloading,
                shape = McShape.ControlCompact
            ) {
                if (downloading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                    Spacer(Modifier.size(6.dp))
                    Text(
                        (download as? McViewModel.DownloadState.Downloading)
                            ?.fraction?.takeIf { it >= 0f }
                            ?.let { "${(it * 100).toInt()}%" }
                            ?: "下载中…",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                } else {
                    Text(
                        if (status.installed) "检查更新" else "在线下载",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            if (status.installed) {
                OutlinedButton(
                    onClick = { confirmDelete = true },
                    enabled = !downloading,
                    shape = McShape.ControlCompact,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp)
                ) {
                    Text("删除", color = Coral, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** 引擎信息条：版本 + 体积 + 截断 SHA-256（等宽字体）。 */
@Composable
private fun EngineMetaStrip(version: String?, sizeBytes: Long, sha256: String?) {
    if (version == null && sizeBytes <= 0L && sha256 == null) return
    val sizeText = sizeBytes.takeIf { it > 0L }?.let { "${it / 1024 / 1024} MB" }
    val left = listOfNotNull(version?.let { "v$it" }, sizeText).joinToString(" · ")
    Spacer(Modifier.height(10.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(FieldBg)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        if (left.isNotEmpty()) {
            Text(
                left,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
        }
        sha256?.let { sha ->
            Text(
                "SHA-256: ${sha.take(12)}…",
                color = Muted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

// ── EasyTier 组网引擎（联网下载）───────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EasyTierEngineSection(vm: McViewModel) {
    val engine by vm.easyTierEngine.collectAsState()
    val message by vm.easyTierEngineMessage.collectAsState()
    val download by vm.easyTierDownload.collectAsState()
    val context = LocalContext.current

    LaunchedEffect(Unit) { vm.refreshEasyTierEngine() }

    val importLauncher = rememberSafeLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(vm::importEasyTierEngine) }

    var confirmUninstall by remember { mutableStateOf(false) }

    if (confirmUninstall) {
        AppDialog(
            onDismissRequest = { confirmUninstall = false },
            shape = McShape.Dialog,
            title = { Text(stringResource(R.string.easytier_engine_uninstall), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.easytier_engine_uninstall_confirm), color = Muted, fontSize = 12.sp) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUninstall = false
                    vm.uninstallEasyTierEngine()
                }) { Text(stringResource(R.string.env_uninstall), color = Coral, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUninstall = false }) {
                    Text(stringResource(R.string.env_cancel), color = Muted)
                }
            }
        )
    }

    TonalSurfaceCard {
        CardSectionHeader(
            icon = Icons.Outlined.Hub,
            iconBg = if (engine.installed) IndigoSoft else FieldBg,
            iconTint = if (engine.installed) Indigo else Muted,
            title = stringResource(R.string.easytier_engine_title),
            badgeText = stringResource(
                if (engine.installed) R.string.easytier_engine_installed
                else R.string.easytier_engine_missing
            ),
            badgeColor = if (engine.installed) Mint else Coral
        )

        EngineMetaStrip(engine.version, engine.sizeBytes, engine.sha256)

        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.easytier_engine_hint), color = Muted, fontSize = 11.sp, lineHeight = 16.sp)

        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val downloading = download is McViewModel.DownloadState.Downloading
            Button(
                modifier = Modifier
                    .height(36.dp)
                    .pressScale(0.96f, enabled = !downloading)
                    .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact),
                colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, MaterialTheme.colorScheme.primary),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                onClick = { vm.downloadEasyTierEngine() },
                enabled = !downloading,
                shape = McShape.ControlCompact
            ) {
                if (downloading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                    Spacer(Modifier.size(6.dp))
                    Text(
                        (download as? McViewModel.DownloadState.Downloading)
                            ?.fraction?.takeIf { it >= 0f }
                            ?.let { "${(it * 100).toInt()}%" }
                            ?: stringResource(R.string.easytier_engine_downloading),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                } else {
                    Text(
                        stringResource(
                            if (engine.installed) R.string.easytier_engine_reinstall
                            else R.string.easytier_engine_download
                        ),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            OutlinedButton(
                onClick = { importLauncher.launch(arrayOf("*/*")) },
                shape = McShape.ControlCompact,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier
                    .height(36.dp)
                    .frostedGlass(McShape.ControlCompact, withRim = false)
            ) {
                Text(
                    stringResource(
                        if (engine.installed) R.string.easytier_engine_replace
                        else R.string.easytier_engine_import
                    ),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            OutlinedButton(
                onClick = {
                    try {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(EasyTierEngineStore.RELEASE_PAGE_URL))
                        )
                    } catch (_: Exception) {
                        // 设备无浏览器时静默
                    }
                },
                shape = McShape.ControlCompact,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(36.dp)
            ) {
                Text(stringResource(R.string.easytier_engine_open_release), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            }
            if (engine.installed) {
                TextButton(
                    onClick = { confirmUninstall = true },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp)
                ) {
                    Text(stringResource(R.string.easytier_engine_uninstall), fontSize = 11.5.sp, color = Coral, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.easytier_engine_where), color = Muted, fontSize = 10.sp, lineHeight = 14.sp)

        message?.let { text ->
            Spacer(Modifier.height(8.dp))
            HintNote(text)
            LaunchedEffect(text) {
                delay(4000)
                vm.clearEasyTierEngineMessage()
            }
        }
    }
}

// ── frpc 引擎（frp 系隧道共用）────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FrpcEngineSection(vm: McViewModel) {
    val engine by vm.frpcEngine.collectAsState()
    val message by vm.frpcEngineMessage.collectAsState()
    val download by vm.frpcDownload.collectAsState()

    LaunchedEffect(Unit) { vm.refreshFrpcEngine() }

    val importLauncher = rememberSafeLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let(vm::importFrpcEngine) }

    var confirmUninstall by remember { mutableStateOf(false) }

    if (confirmUninstall) {
        AppDialog(
            onDismissRequest = { confirmUninstall = false },
            shape = McShape.Dialog,
            title = { Text(stringResource(R.string.frpc_engine_uninstall), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.frpc_engine_uninstall_confirm), color = Muted, fontSize = 12.sp) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUninstall = false
                    vm.uninstallFrpcEngine()
                }) { Text(stringResource(R.string.env_uninstall), color = Coral, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUninstall = false }) {
                    Text(stringResource(R.string.env_cancel), color = Muted)
                }
            }
        )
    }

    TonalSurfaceCard {
        CardSectionHeader(
            icon = Icons.Outlined.Dns,
            iconBg = if (engine.installed) IndigoSoft else FieldBg,
            iconTint = if (engine.installed) Indigo else Muted,
            title = stringResource(R.string.frpc_engine_title),
            badgeText = stringResource(
                if (engine.installed) R.string.frpc_engine_installed
                else R.string.frpc_engine_missing
            ),
            badgeColor = if (engine.installed) Mint else Coral
        )

        EngineMetaStrip(engine.version, engine.sizeBytes, engine.sha256)

        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.frpc_engine_hint), color = Muted, fontSize = 11.sp, lineHeight = 16.sp)

        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (vm.frpcOnlineAvailable) {
                val downloading = download is McViewModel.DownloadState.Downloading
                Button(
                    modifier = Modifier
                        .height(36.dp)
                        .pressScale(0.96f, enabled = !downloading)
                        .skinTileOverlay(SkinTileSlots.PRIMARY_BUTTON, McShape.ControlCompact),
                    colors = skinButtonColors(SkinTileSlots.PRIMARY_BUTTON, MaterialTheme.colorScheme.primary),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    onClick = { vm.downloadFrpcEngine() },
                    enabled = !downloading,
                    shape = McShape.ControlCompact
                ) {
                    if (downloading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = Color.White
                        )
                        Spacer(Modifier.size(6.dp))
                        Text(
                            (download as? McViewModel.DownloadState.Downloading)
                                ?.fraction?.takeIf { it >= 0f }
                                ?.let { "${(it * 100).toInt()}%" }
                                ?: stringResource(R.string.frpc_engine_downloading),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    } else {
                        Text(
                            stringResource(
                                if (engine.installed) R.string.frpc_engine_reinstall
                                else R.string.frpc_engine_download
                            ),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
            OutlinedButton(
                onClick = { importLauncher.launch(arrayOf("*/*")) },
                shape = McShape.ControlCompact,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier
                    .height(36.dp)
                    .frostedGlass(McShape.ControlCompact, withRim = false)
            ) {
                Text(
                    stringResource(
                        if (engine.installed) R.string.frpc_engine_replace
                        else R.string.frpc_engine_import
                    ),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            if (engine.installed) {
                TextButton(
                    onClick = { confirmUninstall = true },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp)
                ) {
                    Text(stringResource(R.string.frpc_engine_uninstall), fontSize = 11.5.sp, color = Coral, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.frpc_engine_where), color = Muted, fontSize = 10.sp, lineHeight = 14.sp)

        val context = LocalContext.current
        Spacer(Modifier.height(2.dp))
        Row(
            modifier = Modifier
                .clip(McShape.Small)
                .clickable {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(FrpcEngineConfig.RELEASE_PAGE))
                        )
                    }
                }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.frpc_engine_open_release),
                color = Indigo,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                Icons.AutoMirrored.Outlined.OpenInNew,
                contentDescription = null,
                tint = Indigo,
                modifier = Modifier.size(12.dp)
            )
        }

        message?.let { text ->
            Spacer(Modifier.height(8.dp))
            HintNote(text)
            LaunchedEffect(text) {
                delay(4000)
                vm.clearFrpcEngineMessage()
            }
        }
    }
}

// ── PHP 运行环境（PocketMine-MP 专用）──────────────────────────

@Composable
private fun PhpModule(vm: McViewModel, requestConfirm: (String, () -> Unit) -> Unit) {
    val isBootstrapped by vm.isBootstrapped.collectAsState()
    val isInstalling by vm.isInstalling.collectAsState()
    val serverState by vm.serverState.collectAsState()
    val installedPhp by vm.installedPhp.collectAsState()
    val selectedPhpVersion by vm.selectedPhpVersion.collectAsState()
    val busy = isInstalling || serverState.isRunning
    val phpUninstallConfirm = stringResource(R.string.env_php_uninstall_confirm)
    val selectedInstalled = selectedPhpVersion in installedPhp

    LaunchedEffect(Unit) { vm.refreshPhp() }

    var showPhpVersionDialog by remember { mutableStateOf(false) }

    TonalSurfaceCard {
        CardSectionHeader(
            icon = Icons.Outlined.Info,
            iconBg = if (selectedInstalled) MintSoft else IndigoSoft,
            iconTint = if (selectedInstalled) Mint else Indigo,
            title = stringResource(R.string.env_php_title),
            badgeText = stringResource(
                if (selectedInstalled) R.string.env_php_installed
                else R.string.env_php_not_installed
            ),
            badgeColor = if (selectedInstalled) Mint else Muted,
            pulsing = isInstalling
        )
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.env_php_hint), color = Muted, fontSize = 11.sp, lineHeight = 16.sp)

        if (serverState.isRunning) {
            Spacer(Modifier.height(8.dp))
            WarnNote(stringResource(R.string.env_php_running_block))
        }

        Spacer(Modifier.height(10.dp))
        // 版本选择行（合并到同卡内，点击弹出版本列表）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(McShape.Row)
                .background(FieldBg)
                .border(1.dp, Indigo.copy(alpha = 0.28f), McShape.Row)
                .clickable { showPhpVersionDialog = true }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    selectedPhpVersion.displayName,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Indigo
                )
                selectedPhpVersion.noteRes?.let { note ->
                    Spacer(Modifier.height(2.dp))
                    Text(stringResource(note), color = Muted, fontSize = 10.sp, lineHeight = 14.sp)
                }
            }
            Spacer(Modifier.width(8.dp))
            StatusDotPill(
                text = stringResource(
                    if (selectedInstalled) R.string.env_php_installed
                    else R.string.env_php_not_installed
                ),
                color = if (selectedInstalled) Mint else Muted,
                showDot = false
            )
            Spacer(Modifier.width(4.dp))
            if (isInstalling) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Indigo)
            } else {
                Icon(
                    Icons.Outlined.KeyboardArrowDown,
                    contentDescription = stringResource(R.string.env_php_version_title),
                    tint = Indigo,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        ActionButtonsRow(
            uninstallEnabled = !busy && selectedInstalled,
            reinstallEnabled = !busy && isBootstrapped && selectedInstalled,
            installEnabled = !busy && isBootstrapped && !selectedInstalled,
            onUninstall = {
                requestConfirm(phpUninstallConfirm) { vm.deletePhp(selectedPhpVersion) }
            },
            onReinstall = {
                requestConfirm(phpUninstallConfirm) { vm.deletePhp(selectedPhpVersion) }
            },
            onInstall = { vm.installPhp(selectedPhpVersion) },
            reinstallLabelRes = R.string.env_php_delete_action,
            reinstallWeight = 1.65f
        )
    }

    if (showPhpVersionDialog) {
        AppDialog(
            onDismissRequest = { showPhpVersionDialog = false },
            shape = McShape.Dialog,
            title = { Text(stringResource(R.string.env_php_version_title), fontWeight = FontWeight.Bold) },
            text = {
                Column {
                    Text(stringResource(R.string.env_php_version_desc), color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
                    Spacer(Modifier.height(10.dp))
                    PhpVersion.entries.forEach { version ->
                        val installed = version in installedPhp
                        val selected = version == selectedPhpVersion
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(McShape.Row)
                                .background(if (selected) IndigoSoft else Color.Transparent)
                                .clickable {
                                    vm.setPhpVersion(version)
                                    showPhpVersionDialog = false
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    version.displayName,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) Indigo else MaterialTheme.colorScheme.onSurface
                                )
                                version.noteRes?.let { note ->
                                    Text(stringResource(note), color = Muted, fontSize = 10.sp)
                                }
                            }
                            Text(
                                if (installed) stringResource(R.string.env_php_installed)
                                else stringResource(R.string.env_php_not_installed),
                                color = if (installed) Mint else Muted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPhpVersionDialog = false }) {
                    Text(stringResource(R.string.env_confirm_ok), color = Indigo, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }
}

// ── Termux 终端环境 & 原生运行环境管理 ───────────────────────────

@Composable
private fun TermuxModule(vm: McViewModel, requestConfirm: (String, () -> Unit) -> Unit) {
    val termuxEnv by vm.termuxEnvState.collectAsState()
    val termuxPkgUninstallConfirm = stringResource(R.string.env_termux_pkg_uninstall_confirm)
    val termuxPkgReinstallConfirm = stringResource(R.string.env_termux_pkg_reinstall_confirm)
    val mirrorLabel = vm.termuxMirrorSources.getOrNull(termuxEnv.mirrorIndex)

    // 卡片 1：Termux 终端环境（独立下载/安装，仅作用于终端页面，不影响其他功能）
    TonalSurfaceCard(animateSize = false) {
        CardSectionHeader(
            icon = Icons.Outlined.Terminal,
            iconBg = if (termuxEnv.installed) MintSoft else IndigoSoft,
            iconTint = if (termuxEnv.installed) Mint else Indigo,
            title = stringResource(R.string.env_termux_card_title),
            badgeText = when {
                termuxEnv.installing -> stringResource(R.string.s362)
                termuxEnv.installed -> stringResource(R.string.env_termux_installed)
                else -> stringResource(R.string.env_termux_not_installed)
            },
            badgeColor = when {
                termuxEnv.installing -> Indigo
                termuxEnv.installed -> Mint
                termuxEnv.error != null -> Coral
                else -> Muted
            },
            pulsing = termuxEnv.installing
        )

        Spacer(Modifier.height(8.dp))
        HintNote(stringResource(R.string.env_termux_card_hint))

        AnimatedCardVisibility(visible = termuxEnv.installed && termuxEnv.sizeBytes > 0L && !termuxEnv.installing) {
            Column {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.env_termux_size, formatBytes(termuxEnv.sizeBytes)),
                    color = Muted,
                    fontSize = 11.sp
                )
            }
        }

        AnimatedCardVisibility(visible = termuxEnv.installing) {
            Column {
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(McShape.Row)
                        .background(FieldBg)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    val stageText = when (termuxEnv.phase) {
                        TermuxBootstrapInstaller.InstallPhase.DOWNLOAD_ROOTFS ->
                            stringResource(R.string.env_termux_downloading, termuxEnv.progress)
                        TermuxBootstrapInstaller.InstallPhase.EXTRACT_ROOTFS ->
                            stringResource(R.string.env_termux_extracting, termuxEnv.progress)
                        TermuxBootstrapInstaller.InstallPhase.POST_SETUP,
                        TermuxBootstrapInstaller.InstallPhase.DONE ->
                            stringResource(R.string.env_termux_configuring, termuxEnv.progress)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            stageText,
                            color = Indigo,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "${termuxEnv.progress}%",
                            color = Indigo,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    SmoothProgressBar(
                        progress = termuxEnv.progress / 100f,
                        modifier = Modifier.fillMaxWidth(),
                        color = Indigo,
                        trackColor = Indigo.copy(alpha = 0.15f)
                    )
                    if (termuxEnv.speedBps > 0L || mirrorLabel != null) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                if (mirrorLabel != null) {
                                    Text(
                                        stringResource(R.string.env_termux_mirror_current, mirrorLabel),
                                        color = Muted,
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (termuxEnv.speedBps > 0L) {
                                    Text(
                                        formatSpeed(termuxEnv.speedBps),
                                        color = Muted,
                                        fontSize = 10.sp,
                                        style = TextStyle(fontFeatureSettings = "tnum")
                                    )
                                }
                            }
                            if (mirrorLabel != null && termuxEnv.phase == TermuxBootstrapInstaller.InstallPhase.DOWNLOAD_ROOTFS) {
                                TextButton(
                                    onClick = { vm.switchTermuxMirror() },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                    modifier = Modifier.height(28.dp)
                                ) {
                                    Text(
                                        stringResource(R.string.env_termux_mirror_switch),
                                        color = Indigo,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        AnimatedCardVisibility(visible = termuxEnv.error != null) {
            Column {
                Spacer(Modifier.height(10.dp))
                WarnNote(stringResource(R.string.env_termux_error, termuxEnv.error.orEmpty()))
            }
        }

        Spacer(Modifier.height(12.dp))
        ActionButtonsRow(
            uninstallEnabled = !termuxEnv.installing && termuxEnv.installed,
            reinstallEnabled = !termuxEnv.installing && termuxEnv.installed,
            installEnabled = !termuxEnv.installing && !termuxEnv.installed,
            onUninstall = {
                requestConfirm(termuxPkgUninstallConfirm) { vm.uninstallTermuxEnv() }
            },
            onReinstall = {
                requestConfirm(termuxPkgReinstallConfirm) { vm.reinstallTermuxEnv() }
            },
            onInstall = { vm.installTermuxEnv() }
        )
    }

    // 卡片 2：原生运行环境（供 MC 服务端与 Java/PHP/依赖使用，与 Termux 分离）
    val isBootstrapped by vm.isBootstrapped.collectAsState()
    val bootstrapError by vm.bootstrapError.collectAsState()
    val bootstrapSpeed by vm.bootstrapSpeed.collectAsState()
    val serverState by vm.serverState.collectAsState()
    val nativeUninstallConfirmText = stringResource(R.string.env_termux_uninstall_confirm)
    val nativeReinstallConfirmText = stringResource(R.string.env_termux_reinstall_confirm)
    val progress = serverState.currentProgress
    val serverRunning = serverState.isRunning
    val busy = bootstrapError == null && !isBootstrapped && progress in 1..99

    TonalSurfaceCard {
        CardSectionHeader(
            icon = Icons.Outlined.Terminal,
            iconBg = if (isBootstrapped) MintSoft else IndigoSoft,
            iconTint = if (isBootstrapped) Mint else Indigo,
            title = stringResource(R.string.env_native_title),
            badgeText = when {
                busy -> stringResource(R.string.s362)
                isBootstrapped -> stringResource(R.string.env_termux_ready)
                else -> stringResource(R.string.env_termux_missing)
            },
            badgeColor = when {
                busy -> Indigo
                isBootstrapped -> Mint
                else -> Coral
            },
            pulsing = busy
        )

        Spacer(Modifier.height(8.dp))
        HintNote(stringResource(R.string.env_native_hint))

        if (serverRunning) {
            Spacer(Modifier.height(10.dp))
            WarnNote(stringResource(R.string.env_running_block))
        }

        if (!isBootstrapped && progress in 1..99) {
            Spacer(Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(McShape.Row)
                    .background(FieldBg)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        stringResource(R.string.env_termux_progress_title),
                        color = Indigo,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "$progress%",
                        color = Indigo,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
                Spacer(Modifier.height(8.dp))
                SmoothProgressBar(
                    progress = progress / 100f,
                    modifier = Modifier.fillMaxWidth(),
                    color = Indigo,
                    trackColor = Indigo.copy(alpha = 0.15f)
                )
                if (bootstrapSpeed > 0) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        formatSpeed(bootstrapSpeed),
                        color = Muted,
                        fontSize = 10.sp,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
            }
        }

        bootstrapError?.let {
            Spacer(Modifier.height(10.dp))
            WarnNote(stringResource(R.string.env_termux_error, it))
        }

        Spacer(Modifier.height(12.dp))
        ActionButtonsRow(
            uninstallEnabled = !serverRunning && !busy,
            reinstallEnabled = !serverRunning && !busy && isBootstrapped,
            installEnabled = !serverRunning && !busy && !isBootstrapped,
            onUninstall = {
                requestConfirm(nativeUninstallConfirmText) { vm.forceDeleteBootstrap() }
            },
            onReinstall = {
                requestConfirm(nativeReinstallConfirmText) { vm.deleteBootstrap() }
            },
            onInstall = { vm.retryBootstrap() }
        )
    }
}

private fun formatSpeed(bytesPerSec: Long): String = when {
    bytesPerSec >= 1024 * 1024 -> "%.1f MB/s".format(bytesPerSec / (1024.0 * 1024.0))
    bytesPerSec >= 1024 -> "%.0f KB/s".format(bytesPerSec / 1024.0)
    else -> "$bytesPerSec B/s"
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.1f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024 -> "%.0f MB".format(bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
