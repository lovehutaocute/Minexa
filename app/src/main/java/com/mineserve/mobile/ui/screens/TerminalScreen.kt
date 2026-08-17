package com.mineserve.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import com.mineserve.mobile.R
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.TerminalLogTranslator
import com.mineserve.mobile.ui.TerminalSessionType
import java.util.Locale

private data class QuickMcCommand(val emoji: String, val labelRes: Int, val command: String)

private val quickMcCommands = listOf(
    QuickMcCommand("☀️", R.string.term_cmd_sunny, "weather clear"),
    QuickMcCommand("🌧️", R.string.term_cmd_rain, "weather rain"),
    QuickMcCommand("🕐", R.string.term_cmd_day, "time set day"),
    QuickMcCommand("🌙", R.string.term_cmd_night, "time set night"),
    QuickMcCommand("⚖️", R.string.term_cmd_difficulty, "difficulty normal"),
    QuickMcCommand("🧱", R.string.term_cmd_creative, "gamemode creative @p"),
    QuickMcCommand("⚔️", R.string.term_cmd_kill, "kill @e[type=!player]"),
    QuickMcCommand("👥", R.string.term_cmd_list, "list"),
    QuickMcCommand("🐢", R.string.term_cmd_tps, "tps"),
    QuickMcCommand("📣", R.string.term_cmd_say, "say "),
    QuickMcCommand("💾", R.string.term_cmd_save, "save-all"),
    QuickMcCommand("⏹️", R.string.term_cmd_stop, "stop")
)

@Composable
fun TerminalScreen(vm: McViewModel) {
    val sessions by vm.terminalSessions.collectAsState()
    val activeId by vm.activeTerminalSessionId.collectAsState()
    val active = sessions.firstOrNull { it.id == activeId } ?: sessions.first()
    val mcLines by vm.consoleLines.collectAsState()
    val context = LocalContext.current
    var input by rememberSaveable(activeId) { mutableStateOf("") }
    // 日志汉化：与「日志页」共用同一偏好（log_prefs/localize），默认开启；仅中文系统语言下生效
    val logPrefs = remember { context.getSharedPreferences("log_prefs", android.content.Context.MODE_PRIVATE) }
    var translateLogs by rememberSaveable { mutableStateOf(logPrefs.getBoolean("localize", true)) }
    val isChineseLocale = Locale.getDefault().language == "zh"
    var showSettings by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val rawLines = if (active.type == TerminalSessionType.Minecraft) mcLines else active.lines
    val visibleLines = remember(rawLines, translateLogs, isChineseLocale, active.type) {
        if (translateLogs && isChineseLocale && active.type == TerminalSessionType.Minecraft) rawLines.map(TerminalLogTranslator::translate) else rawLines
    }
    val focusRequester = remember { FocusRequester() }
    // 切到终端 Tab 时自动聚焦输入框
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    LaunchedEffect(visibleLines.size, activeId) {
        if (visibleLines.isNotEmpty()) listState.scrollToItem(visibleLines.lastIndex)
    }

    val sendInput = {
        if (input.isNotBlank()) {
            if (active.type == TerminalSessionType.Termux) vm.executeTerminalCommand(active.id, input) else vm.sendCommand(input)
            input = ""
        }
    }
    Scaffold(
        containerColor = Color(0xFF121419),
        contentWindowInsets = WindowInsets(0.dp),
        bottomBar = {
            TerminalInputBar(
                isMinecraft = active.type == TerminalSessionType.Minecraft,
                busy = active.busy,
                input = input,
                onInputChange = { input = it },
                onSend = sendInput,
                focusRequester = focusRequester
            )
        }
    ) { terminalPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF121419))
                .padding(terminalPadding)
        ) {
        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.term_title), color = Color(0xFFE8E8E8), fontSize = 22.sp, fontFamily = FontFamily.Monospace)
            Row {
                IconButton(onClick = { showSettings = true }) { Icon(Icons.Outlined.Settings, stringResource(R.string.term_settings), tint = Color.White) }
                IconButton(onClick = {
                    if (active.type == TerminalSessionType.Termux) vm.clearTerminalSession(active.id) else vm.clearConsole()
                }) { Icon(Icons.Outlined.DeleteSweep, stringResource(R.string.term_clear), tint = Color.White) }
                val copyDoneMsg = stringResource(R.string.term_copy_done)
                IconButton(onClick = {
                    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    clipboard.setPrimaryClip(android.content.ClipData.newPlainText(active.name, rawLines.joinToString("\n")))
                    android.widget.Toast.makeText(context, copyDoneMsg, android.widget.Toast.LENGTH_SHORT).show()
                }) { Icon(Icons.Outlined.ContentCopy, stringResource(R.string.term_copy_log), tint = Color.White) }
                IconButton(onClick = vm::createTerminalSession) { Icon(Icons.Outlined.Add, stringResource(R.string.term_new_session), tint = Color.White) }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            sessions.forEach { session ->
                Row(Modifier.background(if (session.id == activeId) Color(0xFF2B313C) else Color(0xFF20242C), RoundedCornerShape(8.dp)).padding(start = 12.dp), horizontalArrangement = Arrangement.Center) {
                    Text(session.name, color = Color(0xFFE8E8E8), fontSize = 12.sp, modifier = Modifier.padding(vertical = 10.dp).clickable { vm.selectTerminalSession(session.id) })
                    if (session.type == TerminalSessionType.Termux) IconButton(onClick = { vm.closeTerminalSession(session.id) }) { Icon(Icons.Outlined.Close, stringResource(R.string.term_close), tint = Color(0xFF999999)) } else Spacer(Modifier.width(8.dp))
                }
            }
        }
        if (active.type == TerminalSessionType.Minecraft) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                quickMcCommands.forEach { item ->
                    AssistChip(
                        onClick = { input = item.command },
                        label = { Text("${item.emoji} ${stringResource(item.labelRes)}", fontSize = 11.sp) }
                    )
                }
            }
        }
        SelectionContainer(modifier = Modifier.weight(1f).fillMaxWidth().padding(16.dp)) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                items(visibleLines) { line ->
                    val color = when {
                        line.startsWith("$ ") -> Color(0xFF57E357)
                        line.startsWith("错误：") || line.contains("[ERROR]", true) || line.contains("[FATAL]", true) -> Color(0xFFFF7B72)
                        line.startsWith("警告：") || line.contains("[WARN]", true) -> Color(0xFFE3B341)
                        else -> Color(0xFFE8E8E8)
                    }
                    Text(line, color = color, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
        }
    }
    if (showSettings) AlertDialog(
        onDismissRequest = { showSettings = false },
        title = { Text(stringResource(R.string.term_settings)) },
        text = { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(stringResource(R.string.term_localize_hint)) ; Switch(checked = translateLogs, onCheckedChange = { translateLogs = it; logPrefs.edit().putBoolean("localize", it).apply() }) } },
        confirmButton = { TextButton(onClick = { showSettings = false }) { Text(stringResource(R.string.term_done)) } }
    )
}

@Composable
private fun TerminalInputBar(
    isMinecraft: Boolean,
    busy: Boolean,
    input: String,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    focusRequester: FocusRequester
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF121419))
            .imePadding()
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(if (isMinecraft) ">" else "$", color = Color(0xFF57E357), fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 18.dp))
        BasicTextField(
            value = input,
            onValueChange = onInputChange,
            singleLine = true,
            enabled = !busy,
            cursorBrush = SolidColor(Color.White),
            textStyle = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 15.sp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { onSend() }),
            modifier = Modifier
                .weight(1f)
                .height(56.dp)
                .background(Color(0xFF20242C), RoundedCornerShape(6.dp))
                .border(1.dp, Color(0xFF687386), RoundedCornerShape(6.dp))
                .padding(horizontal = 12.dp, vertical = 16.dp)
                .focusRequester(focusRequester),
            decorationBox = { innerTextField ->
                if (input.isEmpty()) Text(
                    if (isMinecraft) stringResource(R.string.term_input_mc) else stringResource(R.string.term_input_shell),
                    color = Color(0xFF9DA7B7), fontSize = 13.sp, fontFamily = FontFamily.Monospace
                )
                innerTextField()
            }
        )
        Button(
            onClick = onSend,
            enabled = !busy,
            modifier = Modifier.width(76.dp).height(56.dp),
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                containerColor = Color(0xFF3478F6), contentColor = Color.White,
                disabledContainerColor = Color(0xFF3A404B), disabledContentColor = Color(0xFFB0B6C0)
            )
        ) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
            else Text(stringResource(R.string.term_send), fontSize = 14.sp)
        }
    }
}
