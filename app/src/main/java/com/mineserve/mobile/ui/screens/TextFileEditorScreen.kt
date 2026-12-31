package com.mineserve.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.R
import com.mineserve.mobile.data.skin.SkinTileSlots
import com.mineserve.mobile.server.SafeTextFile
import com.mineserve.mobile.ui.McViewModel
import com.mineserve.mobile.ui.components.AppDialog
import com.mineserve.mobile.ui.components.skinTileOverlay
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.McIcon
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Muted
import java.io.File
import java.util.Locale
import kotlinx.coroutines.launch

private val MatchHighlightBg = Color(0x55F59E0B)
private val ActiveMatchHighlightBg = Color(0xCCF59E0B)
private val ActiveMatchTextFg = Color(0xFF111827)

@Composable
fun TextFileEditorScreen(vm: McViewModel, file: McViewModel.TextEditorFile, onBack: () -> Unit) {
    var fieldValue by remember(file.path, file.content) {
        mutableStateOf(if (file.readOnly) TextFieldValue("") else TextFieldValue(file.content))
    }
    val readOnlyLines = remember(file.path, file.content, file.readOnly) {
        if (file.readOnly) file.content.split('\n') else emptyList()
    }
    val readOnlyListState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    var confirmRunningSave by remember { mutableStateOf(false) }
    var searchVisible by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var activeMatchIdx by remember { mutableIntStateOf(0) }
    val state by vm.serverState.collectAsState()
    val context = LocalContext.current
    val isEditableJson = !file.readOnly && file.name.endsWith(".json", ignoreCase = true)

    // 只读大文件/压缩日志按行索引命中，避免在主线程把 512 KB 塞进单个 TextField 造成卡顿
    val readOnlyMatches = remember(readOnlyLines, searchQuery, file.readOnly) {
        if (!file.readOnly || searchQuery.isEmpty()) emptyList()
        else buildList<Pair<Int, Int>> {
            val q = searchQuery
            val step = q.length.coerceAtLeast(1)
            for (lineIdx in readOnlyLines.indices) {
                val line = readOnlyLines[lineIdx]
                var col = line.indexOf(q, startIndex = 0, ignoreCase = true)
                while (col >= 0 && size < 2000) {
                    add(lineIdx to col)
                    col = line.indexOf(q, startIndex = col + step, ignoreCase = true)
                }
                if (size >= 2000) break
            }
        }
    }

    val editableMatchOffsets = remember(fieldValue.text, searchQuery, file.readOnly) {
        if (file.readOnly || searchQuery.isEmpty()) emptyList()
        else buildList {
            val q = searchQuery
            val hay = fieldValue.text
            val step = q.length.coerceAtLeast(1)
            var idx = hay.indexOf(q, startIndex = 0, ignoreCase = true)
            while (idx >= 0 && size < 2000) {
                add(idx)
                idx = hay.indexOf(q, startIndex = idx + step, ignoreCase = true)
            }
        }
    }

    val totalMatches = if (file.readOnly) readOnlyMatches.size else editableMatchOffsets.size

    fun jumpToMatch(index: Int) {
        if (totalMatches == 0) return
        val wrapped = ((index % totalMatches) + totalMatches) % totalMatches
        activeMatchIdx = wrapped
        if (file.readOnly) {
            val (lineIdx, _) = readOnlyMatches[wrapped]
            scope.launch {
                readOnlyListState.scrollToItem((lineIdx - 2).coerceAtLeast(0))
            }
        } else {
            val start = editableMatchOffsets[wrapped]
            val end = (start + searchQuery.length).coerceAtMost(fieldValue.text.length)
            fieldValue = fieldValue.copy(selection = TextRange(start, end))
        }
    }

    // 搜索关键词变更时自动定位到首个命中行
    LaunchedEffect(searchQuery, readOnlyMatches) {
        if (file.readOnly && readOnlyMatches.isNotEmpty()) {
            activeMatchIdx = 0
            val firstLine = readOnlyMatches[0].first
            readOnlyListState.scrollToItem((firstLine - 2).coerceAtLeast(0))
        }
    }

    val activeEditableOffset = if (!file.readOnly && editableMatchOffsets.isNotEmpty()) {
        editableMatchOffsets[activeMatchIdx.coerceIn(0, editableMatchOffsets.lastIndex)]
    } else -1

    val editableSearchTransformation = remember(searchQuery, editableMatchOffsets, activeEditableOffset, file.readOnly) {
        if (file.readOnly || searchQuery.isEmpty() || editableMatchOffsets.isEmpty()) {
            VisualTransformation.None
        } else {
            val qLen = searchQuery.length
            val capped = editableMatchOffsets.take(500)
            VisualTransformation { text ->
                val styled = buildAnnotatedString {
                    append(text.text)
                    for (start in capped) {
                        val end = (start + qLen).coerceAtMost(text.text.length)
                        if (start < end) {
                            val isActive = start == activeEditableOffset
                            addStyle(
                                style = SpanStyle(
                                    background = if (isActive) ActiveMatchHighlightBg else MatchHighlightBg,
                                    color = if (isActive) ActiveMatchTextFg else Color.Unspecified
                                ),
                                start = start,
                                end = end
                            )
                        }
                    }
                }
                TransformedText(styled, OffsetMapping.Identity)
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .imePadding()
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = McSpacing.Page, top = 6.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(McIcon.Touch)) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.s404), modifier = Modifier.size(McIcon.Item))
            }
            Column(modifier = Modifier.weight(1f).padding(end = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = file.name,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (file.readOnly) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.tfe_readonly_badge),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Indigo,
                            modifier = Modifier
                                .clip(McShape.Circle)
                                .background(IndigoSoft)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            IconButton(
                onClick = {
                    searchVisible = !searchVisible
                    if (!searchVisible) {
                        searchQuery = ""
                        activeMatchIdx = 0
                    }
                },
                modifier = Modifier.size(McIcon.Touch)
            ) {
                Icon(
                    Icons.Outlined.Search,
                    stringResource(R.string.tfe_search_desc),
                    tint = if (searchVisible) Indigo else LocalContentColor.current,
                    modifier = Modifier.size(McIcon.Item)
                )
            }
            if (isEditableJson) {
                IconButton(
                    onClick = {
                        runCatching { SafeTextFile.prettyPrintJson(fieldValue.text) }
                            .onSuccess { formatted ->
                                fieldValue = TextFieldValue(formatted)
                                Toast.makeText(context, context.getString(R.string.tfe_json_formatted), Toast.LENGTH_SHORT).show()
                            }
                            .onFailure { e ->
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.tfe_json_invalid, e.message ?: ""),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                    },
                    modifier = Modifier.size(McIcon.Touch)
                ) {
                    Icon(Icons.Outlined.AutoFixHigh, stringResource(R.string.tfe_format_json), modifier = Modifier.size(McIcon.Item))
                }
            }
            IconButton(onClick = { vm.openTextFile(File(file.path)) }, modifier = Modifier.size(McIcon.Touch)) {
                Icon(Icons.Outlined.Refresh, stringResource(R.string.tfe_refresh), modifier = Modifier.size(McIcon.Item))
            }
            IconButton(
                onClick = {
                    val copyText = if (file.readOnly) file.content else fieldValue.text
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText(file.name, copyText))
                    Toast.makeText(context, context.getString(R.string.tfe_copied), Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.size(McIcon.Touch)
            ) {
                Icon(Icons.Outlined.ContentCopy, stringResource(R.string.crash_copy), modifier = Modifier.size(McIcon.Item))
            }
            if (!file.readOnly) {
                IconButton(
                    onClick = {
                        if (state.isRunning) confirmRunningSave = true
                        else vm.saveTextFile(file.path, fieldValue.text)
                    },
                    modifier = Modifier.size(McIcon.Touch)
                ) {
                    Icon(Icons.Outlined.Save, stringResource(R.string.tfe_save), modifier = Modifier.size(McIcon.Item))
                }
            }
        }

        // 按需展开的搜索栏
        AnimatedVisibility(visible = searchVisible) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { q ->
                        searchQuery = q
                        activeMatchIdx = 0
                        if (!file.readOnly && q.isNotEmpty()) {
                            val first = fieldValue.text.indexOf(q, ignoreCase = true)
                            if (first >= 0) {
                                fieldValue = fieldValue.copy(selection = TextRange(first, first + q.length))
                            }
                        }
                    },
                    placeholder = { Text(stringResource(R.string.tfe_search_hint), fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    textStyle = LocalTextStyle.current.copy(fontSize = 12.sp)
                )
                if (searchQuery.isNotEmpty()) {
                    Text(
                        text = if (totalMatches == 0) "0/0" else "${(activeMatchIdx % totalMatches) + 1}/$totalMatches",
                        fontSize = 11.sp,
                        color = Muted
                    )
                    IconButton(onClick = { jumpToMatch(activeMatchIdx - 1) }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Outlined.KeyboardArrowUp, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = { jumpToMatch(activeMatchIdx + 1) }, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                }
                IconButton(
                    onClick = {
                        searchVisible = false
                        searchQuery = ""
                    },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
        }

        // 只读 / 压缩日志 / 大文件截断提示条（仅需要时展示）
        if (file.readOnly || file.isCompressed || file.truncated) {
            val sizeText = formatEditorFileSize(file.originalBytes)
            val bannerText = when {
                file.isCompressed && file.truncated -> stringResource(R.string.tfe_banner_gzip_truncated, sizeText)
                file.isCompressed -> stringResource(R.string.tfe_banner_gzip, sizeText)
                file.truncated -> stringResource(R.string.tfe_banner_large_truncated, sizeText)
                else -> stringResource(R.string.tfe_banner_readonly)
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                shape = McShape.Control,
                color = IndigoSoft,
                border = BorderStroke(1.dp, Indigo.copy(alpha = 0.35f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Outlined.Info,
                        contentDescription = null,
                        tint = Indigo,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = bannerText,
                        fontSize = 11.sp,
                        color = Indigo,
                        lineHeight = 15.sp
                    )
                }
            }
        }

        if (file.readOnly) {
            // 虚拟化按行只读预览：512 KB 日志毫秒级秒开、120 FPS 丝滑滚动、支持选区复制与关键词高亮跳转
            val activeReadOnlyPair = readOnlyMatches.getOrNull(activeMatchIdx)
            val gutterMinWidth = remember(readOnlyLines.size) {
                when {
                    readOnlyLines.size >= 10000 -> 42.dp
                    readOnlyLines.size >= 1000 -> 34.dp
                    else -> 28.dp
                }
            }
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp)
                    .skinTileOverlay(SkinTileSlots.INPUT_FIELD, McShape.Row),
                shape = McShape.Row,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, Line)
            ) {
                SelectionContainer {
                    LazyColumn(
                        state = readOnlyListState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        itemsIndexed(readOnlyLines) { idx, line ->
                            val highlighted = remember(line, searchQuery, activeReadOnlyPair, idx) {
                                buildHighlightedLine(
                                    line = line,
                                    query = searchQuery,
                                    activeCol = if (activeReadOnlyPair?.first == idx) activeReadOnlyPair.second else -1
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    text = (idx + 1).toString(),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    lineHeight = 16.sp,
                                    color = Muted.copy(alpha = 0.65f),
                                    textAlign = TextAlign.End,
                                    modifier = Modifier
                                        .widthIn(min = gutterMinWidth)
                                        .padding(end = 8.dp)
                                )
                                Text(
                                    text = highlighted,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.sp,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        } else {
            OutlinedTextField(
                value = fieldValue,
                onValueChange = { fieldValue = it },
                visualTransformation = editableSearchTransformation,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp)
                    .skinTileOverlay(SkinTileSlots.INPUT_FIELD, McShape.Row),
                textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
                minLines = 20
            )
        }
    }

    if (confirmRunningSave && !file.readOnly) {
        AppDialog(
            onDismissRequest = { confirmRunningSave = false },
            title = { Text(stringResource(R.string.sm_running)) },
            text = { Text(stringResource(R.string.tfe_save_running)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRunningSave = false
                        vm.saveTextFile(file.path, fieldValue.text)
                    }
                ) { Text(stringResource(R.string.tfe_save)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRunningSave = false }) {
                    Text(stringResource(R.string.props_cancel))
                }
            }
        )
    }
}

private fun buildHighlightedLine(line: String, query: String, activeCol: Int): AnnotatedString {
    if (query.isEmpty()) return AnnotatedString(line)
    val first = line.indexOf(query, ignoreCase = true)
    if (first < 0) return AnnotatedString(line)
    return buildAnnotatedString {
        append(line)
        val step = query.length.coerceAtLeast(1)
        var pos = first
        while (pos >= 0) {
            val end = (pos + query.length).coerceAtMost(line.length)
            val isActive = pos == activeCol
            addStyle(
                style = SpanStyle(
                    background = if (isActive) ActiveMatchHighlightBg else MatchHighlightBg,
                    color = if (isActive) ActiveMatchTextFg else Color.Unspecified
                ),
                start = pos,
                end = end
            )
            pos = line.indexOf(query, startIndex = pos + step, ignoreCase = true)
        }
    }
}

private fun formatEditorFileSize(bytes: Long): String = when {
    bytes <= 0L -> "0 B"
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
}
