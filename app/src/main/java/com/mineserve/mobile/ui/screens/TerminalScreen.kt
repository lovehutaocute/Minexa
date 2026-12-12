package com.mineserve.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.InputType
import android.view.KeyCharacterMap
import android.view.KeyEvent as AndroidKeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.R
import com.mineserve.mobile.ui.ConfirmDialog
import com.mineserve.mobile.ui.McSwitch
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.TerminalContainer
import com.mineserve.mobile.ui.TerminalContainerStatus
import com.mineserve.mobile.ui.TerminalDisplayLine
import com.mineserve.mobile.ui.TerminalLogTone
import com.mineserve.mobile.ui.TerminalSession
import com.mineserve.mobile.ui.TerminalSessionType
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.terminal.TerminalKeyMap
import com.mineserve.mobile.ui.terminal.TerminalSnapshot
import com.mineserve.mobile.ui.terminal.TerminalSpecialKey
import com.mineserve.mobile.ui.terminal.TerminalStyledLine
import com.mineserve.mobile.ui.theme.DarkTerminalPalette
import com.mineserve.mobile.ui.theme.LightTerminalPalette
import com.mineserve.mobile.ui.theme.LocalTerminalPalette
import com.mineserve.mobile.ui.theme.McIcon
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.TerminalPalette
import kotlinx.coroutines.flow.distinctUntilChanged

private const val LOG_PREFS = "log_prefs"
private const val KEY_TERMINAL_LIGHT = "terminal_light"
private const val KEY_TERMINAL_RAW_MODE = "terminal_raw_mode"
private const val RAW_SENTINEL = "  "

private data class QuickMcCommand(val emoji: String, val labelRes: Int, val command: String)

private val quickMcCommands = listOf(
    QuickMcCommand("☀️", R.string.tc_weather_clear, "weather clear"),
    QuickMcCommand("🌧️", R.string.tc_weather_rain, "weather rain"),
    QuickMcCommand("⛈️", R.string.tc_weather_thunder, "weather thunder"),
    QuickMcCommand("🌅", R.string.tc_time_day, "time set day"),
    QuickMcCommand("🌙", R.string.tc_time_night, "time set night"),
    QuickMcCommand("🕛", R.string.tc_time_noon, "time set noon"),
    QuickMcCommand("🕹️", R.string.tc_gm_survival, "gamemode survival @p"),
    QuickMcCommand("🧱", R.string.tc_gm_creative, "gamemode creative @p"),
    QuickMcCommand("🗺️", R.string.tc_gm_adventure, "gamemode adventure @p"),
    QuickMcCommand("👁️", R.string.tc_gm_spectator, "gamemode spectator @p"),
    QuickMcCommand("🕊️", R.string.tc_diff_peaceful, "difficulty peaceful"),
    QuickMcCommand("⚔️", R.string.tc_diff_normal, "difficulty normal"),
    QuickMcCommand("🔥", R.string.tc_diff_hard, "difficulty hard"),
    QuickMcCommand("💀", R.string.tc_kill_entities, "kill @e[type=!player]"),
    QuickMcCommand("👥", R.string.tc_player_list, "list"),
    QuickMcCommand("📍", R.string.tc_spawnpoint, "spawnpoint @p"),
    QuickMcCommand("🎒", R.string.tc_clear_effects, "effect clear @p"),
    QuickMcCommand("🛡️", R.string.tc_keep_inventory, "gamerule keepInventory true"),
    QuickMcCommand("🚫", R.string.tc_whitelist_off, "whitelist off"),
    QuickMcCommand("✅", R.string.tc_whitelist_on, "whitelist on"),
    QuickMcCommand("💾", R.string.tc_save_world, "save-all"),
    QuickMcCommand("❓", R.string.tc_help, "help"),
    QuickMcCommand("🛑", R.string.tc_stop_server, "stop")
)

@Composable
fun TerminalScreen(
    vm: McViewModel,
    onOpenEnvManager: (Int) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appContext = context.applicationContext
    val persistScope = (appContext as? McApplication)?.scope() ?: scope
    var lightTheme by remember { mutableStateOf(false) }
    var lightThemeTouched by remember { mutableStateOf(false) }
    LaunchedEffect(context) {
        val saved = withContext(Dispatchers.IO) {
            appContext.getSharedPreferences(LOG_PREFS, Context.MODE_PRIVATE).getBoolean(KEY_TERMINAL_LIGHT, false)
        }
        if (!lightThemeTouched) lightTheme = saved
    }
    // 终端页拥有独立的深/浅色背景（默认深色），进入时同步状态栏图标亮暗色，
    // 避免系统浅色模式下在深色终端顶部出现「黑底黑字」不可见的状态栏时间与信号图标。
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val hostView = androidx.compose.ui.platform.LocalView.current
    if (!hostView.isInEditMode) {
        DisposableEffect(lightTheme, systemDark) {
            val window = generateSequence(hostView.context) { (it as? android.content.ContextWrapper)?.baseContext }
                .filterIsInstance<android.app.Activity>()
                .firstOrNull()?.window
            if (window != null) {
                androidx.core.view.WindowCompat.getInsetsController(window, hostView)
                    .isAppearanceLightStatusBars = lightTheme
            }
            onDispose {
                if (window != null) {
                    androidx.core.view.WindowCompat.getInsetsController(window, hostView)
                        .isAppearanceLightStatusBars = !systemDark
                }
            }
        }
    }
    CompositionLocalProvider(
        LocalTerminalPalette provides if (lightTheme) LightTerminalPalette else DarkTerminalPalette
    ) {
        TerminalPane(
            vm = vm,
            lightTheme = lightTheme,
            onLightThemeChange = { on ->
                lightThemeTouched = true
                lightTheme = on
                persistScope.launch(Dispatchers.IO) {
                    appContext.getSharedPreferences(LOG_PREFS, Context.MODE_PRIVATE).edit()
                        .putBoolean(KEY_TERMINAL_LIGHT, on).apply()
                }
            },
            onOpenEnvManager = onOpenEnvManager
        )
    }
}

@Composable
private fun TerminalPane(
    vm: McViewModel,
    lightTheme: Boolean,
    onLightThemeChange: (Boolean) -> Unit,
    onOpenEnvManager: (Int) -> Unit
) {
    val sessions by vm.terminalSessions.collectAsState()
    val activeId by vm.activeTerminalSessionId.collectAsState()
    val active = sessions.firstOrNull { it.id == activeId } ?: sessions.firstOrNull() ?: return

    val mcSnapshot by vm.mcTerminalSnapshot.collectAsState()
    val mcConsoleLines by vm.terminalConsoleLines.collectAsState()
    val sessionSnapshots by vm.sessionSnapshots.collectAsState()
    val terminalContainers by vm.terminalContainers.collectAsState()
    val serverProps by vm.serverProperties.collectAsState()
    val context = LocalContext.current
    val pal = LocalTerminalPalette.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var rawFocusTick by remember { mutableIntStateOf(0) }

    // 全新双模式交互体验：默认在容器会话开启原始 PTY 模式，MC 会话可随时一键切换
    var rawMode by remember(active.id) {
        mutableStateOf(active.type == TerminalSessionType.Container)
    }
    LaunchedEffect(active.id, active.type, context) {
        if (active.type != TerminalSessionType.Container) {
            rawMode = withContext(Dispatchers.IO) {
                context.getSharedPreferences(LOG_PREFS, Context.MODE_PRIVATE)
                    .getBoolean(KEY_TERMINAL_RAW_MODE, false)
            }
        }
    }
    var ctrlDown by remember { mutableStateOf(false) }
    var altDown by remember { mutableStateOf(false) }

    // 命令行编辑模式下的历史栈与草稿
    var lineDraft by remember(active.id) { mutableStateOf("") }
    val cmdHistory = remember(active.id) { mutableStateListOf<String>() }
    var histPos by remember(active.id) { mutableIntStateOf(0) }
    var histStash by remember(active.id) { mutableStateOf("") }

    var translateLogs by remember { mutableStateOf(true) }
    var translateLogsTouched by remember { mutableStateOf(false) }
    val appContext = context.applicationContext
    val scope = rememberCoroutineScope()
    val persistScope = (appContext as? McApplication)?.scope() ?: scope
    LaunchedEffect(context) {
        val saved = withContext(Dispatchers.IO) {
            appContext.getSharedPreferences(LOG_PREFS, Context.MODE_PRIVATE)
                .getBoolean("localize", true)
        }
        if (!translateLogsTouched) translateLogs = saved
    }
    var showSettings by remember { mutableStateOf(false) }
    var showContainerPicker by remember { mutableStateOf(false) }
    var containerGuidanceTarget by remember { mutableStateOf<TerminalContainer?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    val isChineseUi = java.util.Locale.getDefault().language == "zh"
    var autoScrollPaused by rememberSaveable(active.id) { mutableStateOf(false) }
    var pendingDangerousCommand by remember { mutableStateOf<String?>(null) }
    val listState = remember(active.id) { LazyListState() }
    val ptySelection = remember(active.id, rawMode) { PtySelectionController() }
    val usePtyViewport = !(active.type == TerminalSessionType.Minecraft && !rawMode)

    val copyToClipboard: (String, Int) -> Unit = { text, toastResId ->
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val safeText = if (text.length > 240_000) text.takeLast(240_000) else text
        runCatching { clipboard.setPrimaryClip(ClipData.newPlainText(active.name, safeText)) }
        Toast.makeText(context, context.getString(toastResId), Toast.LENGTH_SHORT).show()
    }

    LaunchedEffect(translateLogs, isChineseUi) {
        vm.setLogTranslationEnabled(translateLogs && isChineseUi)
    }

    LaunchedEffect(Unit) {
        vm.loadRecentTerminalLog()
        vm.loadServerProperties()
        vm.refreshTerminalContainers()
    }

    LaunchedEffect(showContainerPicker) {
        if (showContainerPicker) {
            containerGuidanceTarget = null
            vm.refreshTerminalContainers()
        }
    }

    LaunchedEffect(active.id, active.type) {
        if (active.type == TerminalSessionType.Container) {
            vm.ensureContainerInteractiveShell(active.id)
        }
    }

    val activeSnapshot: TerminalSnapshot = if (active.type == TerminalSessionType.Minecraft) {
        mcSnapshot
    } else {
        sessionSnapshots[active.id] ?: TerminalSnapshot(emptyList(), 0, 0, 80, 24)
    }

    val sendRawBytes: (ByteArray) -> Unit = { bytes ->
        vm.sendTerminalRawBytes(active.id, bytes)
    }

    val handleSpecialKey: (TerminalSpecialKey) -> Unit = { key ->
        val payload = TerminalKeyMap.encodeSpecialKey(key, ctrl = ctrlDown, alt = altDown)
        ctrlDown = false
        altDown = false
        sendRawBytes(payload)
    }

    val sendCommand: (String) -> Unit = { command ->
        val dangerous = active.type == TerminalSessionType.Minecraft && command.trim() in setOf(
            "stop",
            "kill @e[type=!player]",
            "whitelist off"
        )
        if (dangerous) {
            pendingDangerousCommand = command
        } else if (active.type == TerminalSessionType.Container) {
            vm.executeTerminalCommand(active.id, command)
        } else if (command.trim() == "save-all") {
            vm.saveWorld()
        } else {
            vm.sendCommand(command)
        }
    }

    val submitLineDraft: () -> Unit = {
        val text = lineDraft
        if (text.isNotEmpty()) {
            if (cmdHistory.lastOrNull() != text) {
                cmdHistory.add(text)
                if (cmdHistory.size > 100) cmdHistory.removeAt(0)
            }
            histPos = cmdHistory.size
            histStash = ""
            if (active.type == TerminalSessionType.Container && active.busy) {
                if (!vm.sendTerminalRawBytes(active.id, (text + "\r").toByteArray(Charsets.UTF_8))) {
                    vm.sendTerminalInput(active.id, text)
                }
            } else {
                sendCommand(text)
            }
            lineDraft = ""
        } else if (rawMode) {
            sendRawBytes(byteArrayOf(0x0D))
        }
    }

    val clearSession = {
        if (active.type == TerminalSessionType.Minecraft) vm.clearConsole()
        else vm.clearTerminalSession(active.id)
    }

    Scaffold(
        containerColor = pal.surface,
        contentWindowInsets = WindowInsets(0.dp),
        bottomBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(pal.bar)
                    .imePadding()
            ) {
                HorizontalDivider(color = pal.line)
                TerminalKeysBar(
                    ctrlDown = ctrlDown,
                    altDown = altDown,
                    onToggleCtrl = { ctrlDown = !ctrlDown },
                    onToggleAlt = { altDown = !altDown },
                    onSpecialKey = handleSpecialKey,
                    onLiteralText = { txt ->
                        val bytes = TerminalKeyMap.encodeText(txt, ctrlDown, altDown)
                        ctrlDown = false
                        altDown = false
                        sendRawBytes(bytes)
                    },
                    onToggleKeyboard = {
                        if (rawMode) {
                            rawFocusTick++
                        } else {
                            keyboardController?.show()
                        }
                    },
                    pal = pal
                )
                if (rawMode) {
                    RawPtyFooterStrip(
                        onTapFocus = { rawFocusTick++ },
                        pal = pal
                    )
                } else {
                    HistoryCommandBar(
                        value = lineDraft,
                        onValueChange = { lineDraft = it },
                        onSubmit = submitLineDraft,
                        onHistoryPrev = {
                            if (cmdHistory.isNotEmpty() && histPos > 0) {
                                if (histPos == cmdHistory.size) histStash = lineDraft
                                histPos--
                                lineDraft = cmdHistory[histPos]
                            }
                        },
                        onHistoryNext = {
                            if (histPos < cmdHistory.size) {
                                histPos++
                                lineDraft = if (histPos == cmdHistory.size) histStash else cmdHistory[histPos]
                            }
                        },
                        canPrev = cmdHistory.isNotEmpty() && histPos > 0,
                        canNext = histPos < cmdHistory.size,
                        prompt = if (active.type == TerminalSessionType.Minecraft) ">" else "$",
                        pal = pal
                    )
                }
            }
        }
    ) { terminalPadding ->
        Column(
            Modifier
                .fillMaxSize()
                .background(pal.surface)
                .padding(terminalPadding)
        ) {
            TerminalTopBar(
                rawMode = rawMode,
                onToggleRawMode = {
                    val next = !rawMode
                    rawMode = next
                    if (active.type == TerminalSessionType.Minecraft) {
                        persistScope.launch(Dispatchers.IO) {
                            appContext.getSharedPreferences(LOG_PREFS, Context.MODE_PRIVATE).edit()
                                .putBoolean(KEY_TERMINAL_RAW_MODE, next).apply()
                        }
                    }
                    if (next) {
                        rawFocusTick++
                    }
                },
                autoScrollPaused = autoScrollPaused,
                onTogglePause = { autoScrollPaused = !autoScrollPaused },
                onCopy = {
                    val selected = if (usePtyViewport && ptySelection.hasSelection) {
                        ptySelection.selectedText()
                    } else {
                        ""
                    }
                    if (selected.isNotEmpty()) {
                        copyToClipboard(selected, R.string.tm_copied_selection)
                        ptySelection.clear()
                    } else {
                        val rawText = if (!usePtyViewport) {
                            val original = vm.consoleLines.value
                            if (original.isNotEmpty()) {
                                original.joinToString("\n")
                            } else {
                                activeSnapshot.lines.joinToString("\n") { it.plainText }
                            }
                        } else {
                            activeSnapshot.lines.joinToString("\n") { it.plainText }
                        }
                        copyToClipboard(rawText, R.string.tm_copied)
                    }
                },
                onClear = clearSession,
                onNewSession = { showContainerPicker = true },
                onOpenSettings = { showSettings = true },
                menuOpen = menuOpen,
                onMenuOpenChange = { menuOpen = it },
                pal = pal
            )
            SessionTabs(
                sessions = sessions,
                activeId = activeId,
                onSelect = { vm.selectTerminalSession(it) },
                onClose = { vm.closeTerminalSession(it) },
                onAddSession = { showContainerPicker = true },
                pal = pal
            )
            if (active.type == TerminalSessionType.Minecraft && !rawMode) {
                QuickCommandRow(onSend = sendCommand, pal = pal)
                if (serverProps["allow-cheats"]?.equals("false", ignoreCase = true) == true) {
                    Text(
                        stringResource(R.string.tc_allow_cheats_off_hint),
                        color = pal.logWarning,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (rawMode) {
                    HiddenRawPtyInputBridge(
                        focusTick = rawFocusTick,
                        ctrlDown = ctrlDown,
                        altDown = altDown,
                        onClearModifiers = {
                            ctrlDown = false
                            altDown = false
                        },
                        onBytes = sendRawBytes,
                        onSpecialKey = handleSpecialKey
                    )
                }
                key(active.id, rawMode) {
                    if (!usePtyViewport) {
                        McLineConsoleViewport(
                            lines = mcConsoleLines,
                            emptyMessage = stringResource(R.string.tm_empty),
                            listState = listState,
                            autoScrollPaused = autoScrollPaused,
                            pal = pal,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        PtyTerminalViewport(
                            sessionId = active.id,
                            snapshot = activeSnapshot,
                            emptyMessage = if (active.type == TerminalSessionType.Minecraft) {
                                stringResource(R.string.tm_empty)
                            } else {
                                stringResource(R.string.term_container_empty, active.name)
                            },
                            rawMode = rawMode,
                            listState = listState,
                            autoScrollPaused = autoScrollPaused,
                            selectionController = ptySelection,
                            pal = pal,
                            onResize = { cols, rows -> vm.resizeTerminalSession(active.id, cols, rows) },
                            onTapTerminal = {
                                if (rawMode) {
                                    rawFocusTick++
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                if (usePtyViewport && ptySelection.hasSelection) {
                    // Overlay above PtyTerminalView so entering/leaving selection never resizes
                    // the canvas or shifts lines away from the user's finger.
                    TerminalSelectionActionBar(
                        selectedCount = ptySelection.selectedLength,
                        onCopySelection = {
                            val selected = ptySelection.selectedText()
                            if (selected.isNotEmpty()) {
                                copyToClipboard(selected, R.string.tm_copied_selection)
                            }
                            ptySelection.clear()
                        },
                        onSelectAll = { ptySelection.selectAll() },
                        onCancel = { ptySelection.clear() },
                        pal = pal,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            }
        }
    }

    if (showContainerPicker) {
        TerminalContainerPickerDialog(
            containers = terminalContainers,
            guidanceTarget = containerGuidanceTarget,
            onSelectContainer = { status ->
                if (status.ready) {
                    vm.createTerminalSession(status.container)
                    showContainerPicker = false
                    containerGuidanceTarget = null
                } else {
                    containerGuidanceTarget = status.container
                }
            },
            onGoInstall = { container ->
                showContainerPicker = false
                containerGuidanceTarget = null
                val tab = when (container) {
                    is TerminalContainer.Termux -> ENV_TAB_TERMUX
                    is TerminalContainer.Proot -> ENV_TAB_JAVA
                    is TerminalContainer.Native -> ENV_TAB_TERMUX
                }
                onOpenEnvManager(tab)
            },
            onDismiss = {
                showContainerPicker = false
                containerGuidanceTarget = null
            }
        )
    }

    if (showSettings) {
        val localizeParts = stringResource(R.string.tm_localize).split('\n', limit = 2)
        AppDialog(
            onDismissRequest = { showSettings = false },
            shape = McShape.Dialog,
            title = { Text(stringResource(R.string.tm_settings), fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    TerminalSwitchRow(
                        title = stringResource(R.string.tm_theme_light),
                        subtitle = stringResource(R.string.tm_theme_hint),
                        checked = lightTheme,
                        onCheckedChange = onLightThemeChange
                    )
                    if (isChineseUi) {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 4.dp),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        TerminalSwitchRow(
                            title = localizeParts[0],
                            subtitle = localizeParts.getOrNull(1).orEmpty(),
                            checked = translateLogs,
                            onCheckedChange = {
                                translateLogsTouched = true
                                translateLogs = it
                                persistScope.launch(Dispatchers.IO) {
                                    appContext.getSharedPreferences(LOG_PREFS, Context.MODE_PRIVATE).edit()
                                        .putBoolean("localize", it).apply()
                                }
                                vm.setLogTranslationEnabled(it && isChineseUi)
                            }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSettings = false }) { Text(stringResource(R.string.tm_done)) }
            }
        )
    }

    pendingDangerousCommand?.let { command ->
        AppDialog(
            onDismissRequest = { pendingDangerousCommand = null },
            shape = McShape.Dialog,
            title = { Text(stringResource(R.string.tm_danger_title), color = pal.logError) },
            text = { Text(stringResource(R.string.tm_danger_body, command)) },
            dismissButton = {
                TextButton(onClick = { pendingDangerousCommand = null }) { Text(stringResource(R.string.s402)) }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDangerousCommand = null
                        vm.sendCommand(command)
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = pal.logError)
                ) { Text(stringResource(R.string.tm_danger_confirm)) }
            }
        )
    }
}

private class RawPtyInputView(context: Context) : View(context) {
    var ctrlDown: Boolean = false
    var altDown: Boolean = false
    var onClearModifiers: () -> Unit = {}
    var onBytes: (ByteArray) -> Unit = {}
    var onSpecialKey: (TerminalSpecialKey) -> Unit = {}
    var lastFocusTick: Int = 0

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_NULL
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_ACTION_NONE
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                val str = text?.toString().orEmpty()
                if (str.isNotEmpty()) {
                    emitLiteral(str.replace("\n", "\r"))
                }
                return true
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean = true

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                val count = beforeLength.coerceAtLeast(1)
                repeat(count) { onSpecialKey(TerminalSpecialKey.Backspace) }
                return true
            }

            override fun performEditorAction(actionCode: Int): Boolean {
                onSpecialKey(TerminalSpecialKey.Enter)
                return true
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: AndroidKeyEvent): Boolean {
        val hwCtrl = event.isCtrlPressed || ctrlDown
        val hwAlt = event.isAltPressed || altDown
        val special = when (keyCode) {
            AndroidKeyEvent.KEYCODE_DEL -> TerminalSpecialKey.Backspace
            AndroidKeyEvent.KEYCODE_ENTER, AndroidKeyEvent.KEYCODE_NUMPAD_ENTER -> TerminalSpecialKey.Enter
            AndroidKeyEvent.KEYCODE_TAB -> TerminalSpecialKey.Tab
            AndroidKeyEvent.KEYCODE_ESCAPE -> TerminalSpecialKey.Esc
            AndroidKeyEvent.KEYCODE_DPAD_UP -> TerminalSpecialKey.Up
            AndroidKeyEvent.KEYCODE_DPAD_DOWN -> TerminalSpecialKey.Down
            AndroidKeyEvent.KEYCODE_DPAD_LEFT -> TerminalSpecialKey.Left
            AndroidKeyEvent.KEYCODE_DPAD_RIGHT -> TerminalSpecialKey.Right
            AndroidKeyEvent.KEYCODE_MOVE_HOME -> TerminalSpecialKey.Home
            AndroidKeyEvent.KEYCODE_MOVE_END -> TerminalSpecialKey.End
            AndroidKeyEvent.KEYCODE_PAGE_UP -> TerminalSpecialKey.PageUp
            AndroidKeyEvent.KEYCODE_PAGE_DOWN -> TerminalSpecialKey.PageDown
            else -> null
        }
        if (special != null) {
            val bytes = TerminalKeyMap.encodeSpecialKey(special, hwCtrl, hwAlt)
            onClearModifiers()
            onBytes(bytes)
            return true
        }
        val uni = event.unicodeChar
        if (uni != 0 && (uni and KeyCharacterMap.COMBINING_ACCENT) == 0) {
            val ch = String(Character.toChars(uni))
            val bytes = TerminalKeyMap.encodeText(ch, hwCtrl, hwAlt)
            onClearModifiers()
            onBytes(bytes)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun emitLiteral(text: String) {
        val bytes = TerminalKeyMap.encodeText(text, ctrlDown, altDown)
        onClearModifiers()
        onBytes(bytes)
    }
}

@Composable
private fun HiddenRawPtyInputBridge(
    focusTick: Int,
    ctrlDown: Boolean,
    altDown: Boolean,
    onClearModifiers: () -> Unit,
    onBytes: (ByteArray) -> Unit,
    onSpecialKey: (TerminalSpecialKey) -> Unit
) {
    AndroidView(
        factory = { ctx ->
            RawPtyInputView(ctx).apply {
                this.ctrlDown = ctrlDown
                this.altDown = altDown
                this.onClearModifiers = onClearModifiers
                this.onBytes = onBytes
                this.onSpecialKey = onSpecialKey
                this.lastFocusTick = focusTick
            }
        },
        update = { view ->
            view.ctrlDown = ctrlDown
            view.altDown = altDown
            view.onClearModifiers = onClearModifiers
            view.onBytes = onBytes
            view.onSpecialKey = onSpecialKey
            if (focusTick != view.lastFocusTick) {
                view.lastFocusTick = focusTick
                view.post {
                    view.requestFocus()
                    val imm = view.context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    imm?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
                }
            }
        },
        modifier = Modifier.size(1.dp)
    )
}

@Composable
private fun McLineConsoleViewport(
    lines: List<TerminalDisplayLine>,
    emptyMessage: String,
    listState: LazyListState,
    autoScrollPaused: Boolean,
    pal: TerminalPalette,
    modifier: Modifier = Modifier
) {
    val tailKey = lines.size to (lines.lastOrNull()?.id ?: -1L)
    var userScrolledUp by remember { mutableStateOf(false) }

    LaunchedEffect(listState) {
        snapshotFlow {
            val layout = listState.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
            lastVisible < layout.totalItemsCount - 2
        }.distinctUntilChanged().collect { userScrolledUp = it }
    }
    LaunchedEffect(listState, autoScrollPaused, tailKey) {
        if (autoScrollPaused || userScrolledUp || listState.isScrollInProgress) return@LaunchedEffect
        if (lines.isEmpty()) return@LaunchedEffect
        withFrameNanos { }
        listState.scrollToItem(lines.lastIndex)
    }
    LaunchedEffect(autoScrollPaused) {
        if (!autoScrollPaused && lines.isNotEmpty()) {
            userScrolledUp = false
            listState.scrollToItem(lines.lastIndex)
        }
    }

    if (lines.isEmpty()) {
        EmptyTerminalState(message = emptyMessage, pal = pal, modifier = modifier)
    } else {
        LazyColumn(
            state = listState,
            modifier = modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items(
                count = lines.size,
                key = { idx -> lines[idx].id },
                contentType = { "mc-line" }
            ) { idx ->
                val row = lines[idx]
                val color = when (row.tone) {
                    TerminalLogTone.Command -> pal.logCommand
                    TerminalLogTone.Error -> pal.logError
                    TerminalLogTone.Warning -> pal.logWarning
                    TerminalLogTone.Info -> pal.logInfo
                    TerminalLogTone.Debug -> pal.logDebug
                    TerminalLogTone.Download -> pal.logDownload
                    TerminalLogTone.Success -> pal.logSuccess
                    TerminalLogTone.Default -> pal.logDefault
                }
                Text(
                    text = row.text,
                    color = color,
                    style = logTextStyle,
                    softWrap = true
                )
            }
        }
    }
}

private class PtySelectionController {
    var view: com.mineserve.mobile.ui.terminal.PtyTerminalView? = null
    var hasSelection by mutableStateOf(false)
    var selectedLength by mutableIntStateOf(0)

    fun selectedText(): String = view?.getSelectedText().orEmpty()
    fun selectAll() { view?.selectAll() }
    fun clear() { view?.clearSelection() }
}

@Composable
private fun TerminalSelectionActionBar(
    selectedCount: Int,
    onCopySelection: () -> Unit,
    onSelectAll: () -> Unit,
    onCancel: () -> Unit,
    pal: TerminalPalette,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(pal.bar.copy(alpha = 0.94f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = stringResource(R.string.tm_selected_count, selectedCount),
            color = pal.ink,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        Box(
            modifier = Modifier
                .clip(McShape.ControlCompact)
                .background(pal.chipBg)
                .clickable(onClick = onSelectAll)
                .padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Text(stringResource(R.string.tm_select_all), color = pal.ink, fontSize = 11.sp)
        }
        Box(
            modifier = Modifier
                .clip(McShape.ControlCompact)
                .background(pal.accent)
                .clickable(onClick = onCopySelection)
                .padding(horizontal = 12.dp, vertical = 5.dp)
        ) {
            Text(
                stringResource(R.string.tm_copy_selection),
                color = pal.onAccent,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Box(
            modifier = Modifier
                .clip(McShape.ControlCompact)
                .background(pal.chipBg)
                .clickable(onClick = onCancel)
                .padding(horizontal = 10.dp, vertical = 5.dp)
        ) {
            Text(stringResource(R.string.tm_cancel_selection), color = pal.muted, fontSize = 11.sp)
        }
    }
}

@Suppress("UNUSED_PARAMETER")
@Composable
private fun PtyTerminalViewport(
    sessionId: String,
    snapshot: TerminalSnapshot,
    emptyMessage: String,
    rawMode: Boolean,
    listState: LazyListState,
    autoScrollPaused: Boolean,
    selectionController: PtySelectionController,
    pal: TerminalPalette,
    onResize: (Int, Int) -> Unit,
    onTapTerminal: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (snapshot.lines.isEmpty()) {
        LaunchedEffect(selectionController) {
            selectionController.hasSelection = false
            selectionController.selectedLength = 0
        }
        BoxWithConstraints(
            modifier = modifier
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onTapTerminal
                )
        ) {
            val density = LocalDensity.current
            val textMeasurer = rememberTextMeasurer()
            val charMetrics = remember(textMeasurer) {
                val measured = textMeasurer.measure("MMMMMMMMMM", style = logTextStyle)
                (measured.size.width / 10f).coerceAtLeast(1f) to
                    measured.size.height.toFloat().coerceAtLeast(1f)
            }
            val horizPadPx = with(density) { 24.dp.toPx() }
            val vertPadPx = with(density) { 20.dp.toPx() }
            val cols = ((constraints.maxWidth - horizPadPx) / charMetrics.first).toInt().coerceIn(24, 240)
            val rows = ((constraints.maxHeight - vertPadPx) / charMetrics.second).toInt().coerceIn(8, 120)
            LaunchedEffect(sessionId, cols, rows) {
                kotlinx.coroutines.delay(150L)
                onResize(cols, rows)
            }
            EmptyTerminalState(message = emptyMessage, pal = pal, modifier = Modifier.fillMaxSize())
        }
        return
    }

    val latestOnResize by rememberUpdatedState(onResize)
    val latestOnTap by rememberUpdatedState(onTapTerminal)
    var pendingGrid by remember(sessionId) { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(sessionId, pendingGrid) {
        val grid = pendingGrid ?: return@LaunchedEffect
        kotlinx.coroutines.delay(150L)
        latestOnResize(grid.first, grid.second)
    }

    val defaultColorArgb = pal.logDefault.toArgb()
    val surfaceColorArgb = pal.surface.toArgb()
    val cursorBgArgb = pal.accent.copy(alpha = 0.75f).toArgb()
    val cursorTextArgb = pal.onAccent.toArgb()
    val selectionBgArgb = pal.accent.copy(alpha = 0.35f).toArgb()
    val selectionHandleArgb = pal.accent.toArgb()

    AndroidView(
        factory = { ctx ->
            com.mineserve.mobile.ui.terminal.PtyTerminalView(ctx).apply {
                selectionController.view = this
                this.onResizeGrid = { cols, rows -> pendingGrid = cols to rows }
                this.onTapTerminal = { latestOnTap() }
                this.onSelectionChanged = { hasSel, len ->
                    selectionController.hasSelection = hasSel
                    selectionController.selectedLength = len
                }
            }
        },
        update = { view ->
            selectionController.view = view
            view.onResizeGrid = { cols, rows -> pendingGrid = cols to rows }
            view.onTapTerminal = { latestOnTap() }
            view.onSelectionChanged = { hasSel, len ->
                selectionController.hasSelection = hasSel
                selectionController.selectedLength = len
            }
            view.updateState(
                snapshot = snapshot,
                rawMode = rawMode,
                autoScrollPaused = autoScrollPaused,
                defaultTextColor = defaultColorArgb,
                surfaceBgColor = surfaceColorArgb,
                cursorBgColor = cursorBgArgb,
                cursorTextColor = cursorTextArgb,
                selectionBgColor = selectionBgArgb,
                selectionHandleColor = selectionHandleArgb
            )
        },
        modifier = modifier
    )
}

@Composable
private fun TerminalKeysBar(
    ctrlDown: Boolean,
    altDown: Boolean,
    onToggleCtrl: () -> Unit,
    onToggleAlt: () -> Unit,
    onSpecialKey: (TerminalSpecialKey) -> Unit,
    onLiteralText: (String) -> Unit,
    onToggleKeyboard: () -> Unit,
    pal: TerminalPalette
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(pal.bar)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        TerminalKeyChip("ESC", false, pal) { onSpecialKey(TerminalSpecialKey.Esc) }
        TerminalKeyChip("TAB", false, pal) { onSpecialKey(TerminalSpecialKey.Tab) }
        TerminalKeyChip("CTRL", ctrlDown, pal, onClick = onToggleCtrl)
        TerminalKeyChip("ALT", altDown, pal, onClick = onToggleAlt)
        TerminalKeyChip("^C", false, pal, tint = pal.logError) { onSpecialKey(TerminalSpecialKey.Interrupt) }
        TerminalKeyChip("↑", false, pal) { onSpecialKey(TerminalSpecialKey.Up) }
        TerminalKeyChip("↓", false, pal) { onSpecialKey(TerminalSpecialKey.Down) }
        TerminalKeyChip("←", false, pal) { onSpecialKey(TerminalSpecialKey.Left) }
        TerminalKeyChip("→", false, pal) { onSpecialKey(TerminalSpecialKey.Right) }
        TerminalKeyChip("HOME", false, pal) { onSpecialKey(TerminalSpecialKey.Home) }
        TerminalKeyChip("END", false, pal) { onSpecialKey(TerminalSpecialKey.End) }
        TerminalKeyChip("PGUP", false, pal) { onSpecialKey(TerminalSpecialKey.PageUp) }
        TerminalKeyChip("PGDN", false, pal) { onSpecialKey(TerminalSpecialKey.PageDown) }
        TerminalKeyChip("-", false, pal) { onLiteralText("-") }
        TerminalKeyChip("/", false, pal) { onLiteralText("/") }
        TerminalKeyChip("|", false, pal) { onLiteralText("|") }
        Box(
            modifier = Modifier
                .height(30.dp)
                .clip(McShape.Chip)
                .background(pal.chipBg)
                .clickable(onClick = onToggleKeyboard)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Outlined.Keyboard,
                contentDescription = stringResource(R.string.tm_keyboard),
                tint = pal.ink,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun TerminalKeyChip(
    label: String,
    active: Boolean,
    pal: TerminalPalette,
    tint: Color? = null,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .height(30.dp)
            .clip(McShape.Chip)
            .background(if (active) pal.accent else pal.chipBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            color = if (active) pal.onAccent else (tint ?: pal.ink),
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun RawPtyFooterStrip(
    onTapFocus: () -> Unit,
    pal: TerminalPalette
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onTapFocus)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Outlined.Keyboard,
            contentDescription = null,
            tint = pal.muted,
            modifier = Modifier.size(15.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(R.string.tm_raw_hint),
            color = pal.muted,
            fontSize = 11.sp,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun HistoryCommandBar(
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onHistoryPrev: () -> Unit,
    onHistoryNext: () -> Unit,
    canPrev: Boolean,
    canNext: Boolean,
    prompt: String,
    pal: TerminalPalette
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            prompt,
            color = pal.logCommand,
            fontFamily = FontFamily.Monospace,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .height(CommandFieldHeight)
                .clip(McShape.ControlCompact)
                .background(pal.fieldBg)
                .border(1.dp, pal.line, McShape.ControlCompact),
            contentAlignment = Alignment.CenterStart
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = pal.ink,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace
                ),
                cursorBrush = SolidColor(pal.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSubmit() }),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
            )
        }
        Box(
            modifier = Modifier
                .size(34.dp, CommandFieldHeight)
                .clip(McShape.ControlCompact)
                .background(pal.chipBg)
                .clickable(enabled = canPrev, onClick = onHistoryPrev),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Outlined.KeyboardArrowUp,
                contentDescription = null,
                tint = if (canPrev) pal.ink else pal.muted.copy(alpha = 0.4f),
                modifier = Modifier.size(18.dp)
            )
        }
        Box(
            modifier = Modifier
                .size(34.dp, CommandFieldHeight)
                .clip(McShape.ControlCompact)
                .background(pal.chipBg)
                .clickable(enabled = canNext, onClick = onHistoryNext),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Outlined.KeyboardArrowDown,
                contentDescription = null,
                tint = if (canNext) pal.ink else pal.muted.copy(alpha = 0.4f),
                modifier = Modifier.size(18.dp)
            )
        }
        val canSend = value.isNotBlank()
        Box(
            modifier = Modifier
                .size(CommandFieldHeight)
                .clip(McShape.ControlCompact)
                .background(if (canSend) pal.accent else pal.chipBg)
                .clickable(enabled = canSend, onClick = onSubmit),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.AutoMirrored.Outlined.Send,
                contentDescription = stringResource(R.string.tm_send),
                tint = if (canSend) pal.onAccent else pal.muted,
                modifier = Modifier.size(McIcon.Item)
            )
        }
    }
}

@Composable
private fun TerminalSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        McSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun TerminalTopBar(
    rawMode: Boolean,
    onToggleRawMode: () -> Unit,
    autoScrollPaused: Boolean,
    onTogglePause: () -> Unit,
    onCopy: () -> Unit,
    onClear: () -> Unit,
    onNewSession: () -> Unit,
    onOpenSettings: () -> Unit,
    menuOpen: Boolean,
    onMenuOpenChange: (Boolean) -> Unit,
    pal: TerminalPalette
) {
    var confirmClear by remember { mutableStateOf(false) }
    if (confirmClear) {
        ConfirmDialog(
            title = stringResource(R.string.tm_clear_session),
            message = stringResource(R.string.tm_clear_confirm_content),
            onDismiss = { confirmClear = false },
            onConfirm = {
                confirmClear = false
                onClear()
            }
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .height(30.dp)
                .clip(McShape.Chip)
                .background(if (rawMode) pal.accent else pal.chipBg)
                .clickable(onClick = onToggleRawMode)
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(if (rawMode) R.string.tm_mode_raw else R.string.tm_mode_line),
                color = if (rawMode) pal.onAccent else pal.ink,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Spacer(Modifier.weight(1f))
        TerminalIconAction(
            icon = if (autoScrollPaused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause,
            description = stringResource(
                if (autoScrollPaused) R.string.tm_resume_scroll else R.string.tm_pause_scroll
            ),
            tint = if (autoScrollPaused) pal.logWarning else pal.muted,
            onClick = onTogglePause
        )
        TerminalIconAction(
            icon = Icons.Outlined.ContentCopy,
            description = stringResource(R.string.tm_copy_log),
            tint = pal.muted,
            onClick = onCopy
        )
        Box {
            TerminalIconAction(
                icon = Icons.Outlined.MoreVert,
                description = stringResource(R.string.tm_settings),
                tint = pal.muted,
                onClick = { onMenuOpenChange(true) }
            )
            DropdownMenu(expanded = menuOpen, onDismissRequest = { onMenuOpenChange(false) }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.tm_new_session), fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Outlined.Add, null, modifier = Modifier.size(McIcon.Item), tint = pal.muted) },
                    onClick = {
                        onMenuOpenChange(false)
                        onNewSession()
                    }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.tm_clear_session), fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Outlined.Delete, null, modifier = Modifier.size(McIcon.Item), tint = pal.logError) },
                    onClick = {
                        onMenuOpenChange(false)
                        confirmClear = true
                    }
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.tm_settings), fontSize = 13.sp) },
                    leadingIcon = { Icon(Icons.Outlined.Settings, null, modifier = Modifier.size(McIcon.Item), tint = pal.muted) },
                    onClick = {
                        onMenuOpenChange(false)
                        onOpenSettings()
                    }
                )
            }
        }
    }
}

@Composable
private fun TerminalIconAction(
    icon: ImageVector,
    description: String,
    tint: Color,
    onClick: () -> Unit
) {
    IconButton(onClick = onClick, modifier = Modifier.size(McIcon.Touch)) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(McIcon.Item))
    }
}

@Composable
private fun SessionTabs(
    sessions: List<TerminalSession>,
    activeId: String,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit,
    onAddSession: () -> Unit,
    pal: TerminalPalette
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(pal.bar)
            .horizontalScroll(rememberScrollState())
            .padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        sessions.forEach { session ->
            val selected = session.id == activeId
            val closable = session.type != TerminalSessionType.Minecraft
            val badge = when (val c = session.container) {
                null -> stringResource(R.string.term_badge_mc)
                is TerminalContainer.Native -> stringResource(R.string.term_badge_native)
                is TerminalContainer.Termux -> stringResource(R.string.term_badge_termux)
                is TerminalContainer.Proot -> "PRoot"
            }
            Row(
                modifier = Modifier
                    .height(SessionChipHeight)
                    .clip(McShape.Chip)
                    .background(if (selected) pal.accent else pal.chipBg)
                    .clickable { onSelect(session.id) }
                    .padding(
                        start = 12.dp,
                        end = if (closable) 4.dp else 14.dp
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(McShape.Small)
                        .background(
                            if (selected) pal.onAccent.copy(alpha = 0.18f)
                            else pal.surface.copy(alpha = 0.7f)
                        )
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text(
                        badge,
                        color = if (selected) pal.onAccent else pal.muted,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    session.name,
                    color = if (selected) pal.onAccent else pal.muted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier
                        .widthIn(max = 180.dp)
                        .then(if (closable) Modifier.padding(end = 2.dp) else Modifier)
                )
                if (closable) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable { onClose(session.id) },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.tm_close),
                            tint = if (selected) pal.onAccent else pal.muted,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .size(SessionChipHeight)
                .clip(McShape.Chip)
                .background(pal.chipBg)
                .clickable(onClick = onAddSession),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Outlined.Add,
                contentDescription = stringResource(R.string.tm_new_session),
                tint = pal.ink,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

private val SessionChipHeight = 38.dp

@Composable
private fun QuickCommandRow(onSend: (String) -> Unit, pal: TerminalPalette) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(pal.bar)
            .horizontalScroll(rememberScrollState())
            .padding(start = 14.dp, end = 14.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        quickMcCommands.forEach { item ->
            Box(
                modifier = Modifier
                    .height(30.dp)
                    .clip(McShape.Chip)
                    .background(pal.chipBg)
                    .clickable { onSend(item.command) }
                    .padding(horizontal = 11.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "${item.emoji} ${stringResource(item.labelRes)}",
                    color = pal.ink,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun TerminalContainerPickerDialog(
    containers: List<TerminalContainerStatus>,
    guidanceTarget: TerminalContainer?,
    onSelectContainer: (TerminalContainerStatus) -> Unit,
    onGoInstall: (TerminalContainer) -> Unit,
    onDismiss: () -> Unit
) {
    AppDialog(
        onDismissRequest = onDismiss,
        shape = McShape.Dialog,
        title = { Text(stringResource(R.string.term_picker_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    stringResource(R.string.term_picker_desc),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp
                )
                containers.forEach { item ->
                    val title = when (val c = item.container) {
                        is TerminalContainer.Native -> stringResource(R.string.term_picker_native_title)
                        is TerminalContainer.Termux -> stringResource(R.string.term_picker_termux_title)
                        is TerminalContainer.Proot -> stringResource(R.string.term_picker_proot_title, c.distro.displayName)
                    }
                    val desc = when (item.container) {
                        is TerminalContainer.Native -> stringResource(R.string.term_picker_native_desc)
                        is TerminalContainer.Termux -> stringResource(R.string.term_picker_termux_desc)
                        is TerminalContainer.Proot -> stringResource(R.string.term_picker_proot_desc)
                    }
                    val highlighted = guidanceTarget == item.container
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(McShape.Row)
                            .background(
                                if (highlighted) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            )
                            .border(
                                width = 1.dp,
                                color = if (highlighted) MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                shape = McShape.Row
                            )
                            .clickable { onSelectContainer(item) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                title,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                desc,
                                fontSize = 10.5.sp,
                                lineHeight = 14.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(McShape.Chip)
                                .background(
                                    if (item.ready) Color(0xFF16A34A).copy(alpha = 0.14f)
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = stringResource(
                                    if (item.ready) R.string.term_picker_status_ready
                                    else R.string.term_picker_status_missing
                                ),
                                color = if (item.ready) Color(0xFF15803D)
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
                guidanceTarget?.let { target ->
                    val hint = when (target) {
                        is TerminalContainer.Native -> stringResource(R.string.term_container_not_ready_native)
                        is TerminalContainer.Termux -> stringResource(R.string.term_picker_need_termux_hint)
                        is TerminalContainer.Proot -> stringResource(R.string.term_picker_need_proot_hint)
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(McShape.Row)
                            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f))
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            hint,
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        )
                        if (target !is TerminalContainer.Native) {
                            Spacer(Modifier.height(4.dp))
                            TextButton(
                                onClick = { onGoInstall(target) },
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Text(
                                    stringResource(R.string.term_picker_goto_install),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.env_cancel))
            }
        }
    )
}

@Composable
private fun EmptyTerminalState(
    message: String,
    pal: TerminalPalette,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(pal.chipBg),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Outlined.Terminal,
                contentDescription = null,
                tint = pal.muted,
                modifier = Modifier.size(McIcon.Display)
            )
        }
        Spacer(Modifier.height(14.dp))
        Text(
            message,
            color = pal.muted,
            fontSize = 12.sp,
            lineHeight = 18.sp,
            textAlign = TextAlign.Center
        )
    }
}

private val CommandFieldHeight = 44.dp

private val logTextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 11.5.sp,
    lineHeight = 16.5.sp
)
