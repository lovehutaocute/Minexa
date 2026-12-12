package com.mineserve.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mineserve.mobile.ui.MonospaceCodeWell
import com.mineserve.mobile.ui.theme.DarkTerminalPalette
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.McIcon
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.McSpacing
import com.mineserve.mobile.ui.theme.Muted
import kotlinx.coroutines.delay

private sealed class MdBlock {
    data class Code(val lang: String, val content: String) : MdBlock()
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class Quote(val text: String) : MdBlock()
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MdBlock()
    data object HorizontalRule : MdBlock()
    data class Paragraph(val text: String) : MdBlock()
}

/**
 * 轻量纯 Compose Markdown 渲染器（零 WebView 负担，适配全主题与文本选择复制）。
 * 支持标题、粗体、行内代码、代码块（带一键复制）、列表与引用。
 */
@Composable
fun AiMarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.onSurface
) {
    val context = LocalContext.current
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    val codeBg = IndigoSoft.copy(alpha = 0.45f)

    SelectionContainer(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(McSpacing.CardGap)) {
            blocks.forEachIndexed { blockIdx, block ->
                when (block) {
                    is MdBlock.Heading -> {
                        val size = when (block.level) {
                            1 -> 16.5.sp
                            2 -> 15.sp
                            else -> 14.sp
                        }
                        Text(
                            text = parseInlineMarkdown(block.text, codeBg, Indigo),
                            fontSize = size,
                            fontWeight = FontWeight.Bold,
                            color = textColor,
                            lineHeight = (size.value + 6f).sp,
                            modifier = if (blockIdx > 0) Modifier.padding(top = 4.dp) else Modifier
                        )
                    }
                    is MdBlock.Quote -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min)
                                .clip(McShape.Small)
                                .background(IndigoSoft.copy(alpha = 0.28f))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .clip(McShape.Circle)
                                    .background(Indigo)
                            )
                            Spacer(Modifier.width(McSpacing.Row))
                            Text(
                                text = parseInlineMarkdown(block.text, codeBg, Indigo),
                                fontSize = 13.sp,
                                color = Muted,
                                lineHeight = 19.sp
                            )
                        }
                    }
                    is MdBlock.Code -> {
                        var copied by remember(block.content) { mutableStateOf(false) }
                        LaunchedEffect(copied) {
                            if (copied) {
                                delay(1500L)
                                copied = false
                            }
                        }
                        MonospaceCodeWell {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = block.lang.ifBlank { "code" },
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = DarkTerminalPalette.muted
                                )
                                IconButton(
                                    onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("code", block.content))
                                        copied = true
                                        Toast.makeText(context, "已复制代码", Toast.LENGTH_SHORT).show()
                                    },
                                    modifier = Modifier.size(McIcon.TouchCompact)
                                ) {
                                    Icon(
                                        imageVector = if (copied) Icons.Outlined.Check else Icons.Outlined.ContentCopy,
                                        contentDescription = "复制代码",
                                        tint = if (copied) DarkTerminalPalette.logSuccess else DarkTerminalPalette.muted,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                            Text(
                                text = block.content,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                color = DarkTerminalPalette.ink,
                                lineHeight = 17.sp,
                                modifier = Modifier.horizontalScroll(rememberScrollState())
                            )
                        }
                    }
                    is MdBlock.Table -> {
                        MarkdownTableView(
                            headers = block.headers,
                            rows = block.rows,
                            codeBg = codeBg,
                            textColor = textColor
                        )
                    }
                    is MdBlock.HorizontalRule -> {
                        HorizontalDivider(
                            color = Line.copy(alpha = 0.6f),
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                    }
                    is MdBlock.Paragraph -> {
                        Text(
                            text = parseInlineMarkdown(block.text, codeBg, Indigo),
                            fontSize = 14.sp,
                            color = textColor,
                            lineHeight = 21.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkdownTableView(
    headers: List<String>,
    rows: List<List<String>>,
    codeBg: Color,
    textColor: Color
) {
    val colCount = maxOf(headers.size, rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
    val colWidths = remember(headers, rows, colCount) {
        List(colCount) { col ->
            val maxLen = maxOf(
                headers.getOrNull(col)?.length ?: 0,
                rows.maxOfOrNull { it.getOrNull(col)?.length ?: 0 } ?: 0
            )
            when {
                maxLen <= 6 -> 84.dp
                maxLen <= 14 -> 124.dp
                maxLen <= 26 -> 168.dp
                else -> 210.dp
            }
        }
    }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .clip(McShape.Small)
            .border(1.dp, Line.copy(alpha = 0.7f), McShape.Small)
    ) {
        val rawTotal = colWidths.fold(0.dp) { acc, w -> acc + w }
        val extraPerCol = if (rawTotal < maxWidth) (maxWidth - rawTotal) / colCount else 0.dp
        val finalWidths = colWidths.map { it + extraPerCol }
        val tableWidth = maxOf(rawTotal, maxWidth)

        Box(modifier = Modifier.horizontalScroll(rememberScrollState())) {
            Column(modifier = Modifier.width(tableWidth)) {
                if (headers.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(IndigoSoft.copy(alpha = 0.35f))
                    ) {
                        for (c in 0 until colCount) {
                            Text(
                                text = parseInlineMarkdown(headers.getOrNull(c).orEmpty(), codeBg, Indigo),
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = textColor,
                                lineHeight = 17.sp,
                                modifier = Modifier
                                    .width(finalWidths[c])
                                    .padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }
                    }
                    HorizontalDivider(color = Line.copy(alpha = 0.75f))
                }
                rows.forEachIndexed { rIdx, row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (rIdx % 2 == 1) IndigoSoft.copy(alpha = 0.10f) else Color.Transparent
                            )
                    ) {
                        for (c in 0 until colCount) {
                            Text(
                                text = parseInlineMarkdown(row.getOrNull(c).orEmpty(), codeBg, Indigo),
                                fontSize = 12.5.sp,
                                color = textColor,
                                lineHeight = 18.sp,
                                modifier = Modifier
                                    .width(finalWidths[c])
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                    if (rIdx < rows.lastIndex) {
                        HorizontalDivider(color = Line.copy(alpha = 0.45f))
                    }
                }
            }
        }
    }
}

private fun isTableSeparatorLine(line: String): Boolean {
    val trimmed = line.trim()
    if (!trimmed.contains('-')) return false
    val inner = trimmed.removePrefix("|").removeSuffix("|")
    val cells = inner.split('|')
    if (cells.isEmpty()) return false
    return cells.all { cell ->
        val c = cell.trim()
        c.isNotEmpty() && c.all { it == '-' || it == ':' } && c.count { it == '-' } >= 2
    }
}

private fun splitTableRow(line: String): List<String> {
    var s = line.trim()
    if (s.startsWith("|")) s = s.substring(1)
    if (s.endsWith("|")) s = s.substring(0, s.length - 1)
    return s.split('|').map { it.trim() }
}

private fun parseMarkdownBlocks(raw: String): List<MdBlock> {
    val lines = raw.replace("\r\n", "\n").lines()
    val result = mutableListOf<MdBlock>()
    val para = StringBuilder()
    var inCode = false
    var codeLang = ""
    val codeBuf = StringBuilder()

    fun flushPara() {
        val t = para.toString().trimEnd()
        if (t.isNotEmpty()) result += MdBlock.Paragraph(t)
        para.clear()
    }

    var idx = 0
    while (idx < lines.size) {
        val line = lines[idx]
        val trimmed = line.trimStart()
        if (trimmed.startsWith("```")) {
            if (inCode) {
                result += MdBlock.Code(codeLang, codeBuf.toString().trimEnd())
                codeBuf.clear()
                codeLang = ""
                inCode = false
            } else {
                flushPara()
                inCode = true
                codeLang = trimmed.removePrefix("```").trim()
            }
            idx++
            continue
        }
        if (inCode) {
            if (codeBuf.isNotEmpty()) codeBuf.append('\n')
            codeBuf.append(line)
            idx++
            continue
        }
        if (trimmed.isEmpty()) {
            flushPara()
            idx++
            continue
        }
        if (Regex("^[-*_]{3,}$").matches(trimmed.replace(" ", ""))) {
            flushPara()
            result += MdBlock.HorizontalRule
            idx++
            continue
        }
        // GFM 表格检测：当前行含 '|' 且下一行是 |---|---| 分隔行
        if (trimmed.contains('|') && idx + 1 < lines.size && isTableSeparatorLine(lines[idx + 1])) {
            flushPara()
            val headers = splitTableRow(trimmed)
            idx += 2
            val tableRows = mutableListOf<List<String>>()
            while (idx < lines.size) {
                val rLine = lines[idx].trim()
                if (rLine.isEmpty() || !rLine.contains('|')) break
                tableRows += splitTableRow(rLine)
                idx++
            }
            result += MdBlock.Table(headers, tableRows)
            continue
        }
        val headingMatch = Regex("^(#{1,4})\\s+(.+)$").matchEntire(trimmed)
        if (headingMatch != null) {
            flushPara()
            result += MdBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2].trim())
            idx++
            continue
        }
        if (trimmed.startsWith("> ")) {
            flushPara()
            val quoteLines = mutableListOf(trimmed.removePrefix("> ").trim())
            while (idx + 1 < lines.size) {
                val nextTrimmed = lines[idx + 1].trimStart()
                if (nextTrimmed.startsWith("> ")) {
                    quoteLines += nextTrimmed.removePrefix("> ").trim()
                    idx++
                } else {
                    break
                }
            }
            result += MdBlock.Quote(quoteLines.joinToString("\n"))
            idx++
            continue
        }
        val indentCount = line.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }
        val normalized = when {
            trimmed.startsWith("- ") && indentCount >= 2 -> "  ◦ " + trimmed.removePrefix("- ")
            trimmed.startsWith("* ") && indentCount >= 2 -> "  ◦ " + trimmed.removePrefix("* ")
            trimmed.startsWith("- ") -> "• " + trimmed.removePrefix("- ")
            trimmed.startsWith("* ") -> "• " + trimmed.removePrefix("* ")
            else -> line
        }
        if (para.isNotEmpty()) para.append('\n')
        para.append(normalized)
        idx++
    }

    if (inCode && codeBuf.isNotEmpty()) {
        result += MdBlock.Code(codeLang, codeBuf.toString().trimEnd())
    }
    flushPara()
    return result
}

private fun parseInlineMarkdown(text: String, codeBg: Color, codeColor: Color): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        if (text.startsWith("**", i)) {
            val end = text.indexOf("**", i + 2)
            if (end > i + 2) {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                append(text.substring(i + 2, end))
                pop()
                i = end + 2
                continue
            }
        }
        if (text.startsWith("~~", i)) {
            val end = text.indexOf("~~", i + 2)
            if (end > i + 2) {
                pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                append(text.substring(i + 2, end))
                pop()
                i = end + 2
                continue
            }
        }
        if (text[i] == '`') {
            val end = text.indexOf('`', i + 1)
            if (end > i + 1) {
                pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, color = codeColor))
                append(" " + text.substring(i + 1, end) + " ")
                pop()
                i = end + 1
                continue
            }
        }
        if (text[i] == '*' && (i + 1 >= text.length || text[i + 1] != ' ')) {
            val end = text.indexOf('*', i + 1)
            if (end > i + 1) {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(text.substring(i + 1, end))
                pop()
                i = end + 1
                continue
            }
        }
        if (text[i] == '[') {
            val closeBracket = text.indexOf(']', i + 1)
            if (closeBracket > i + 1 && closeBracket + 1 < text.length && text[closeBracket + 1] == '(') {
                val closeParen = text.indexOf(')', closeBracket + 2)
                if (closeParen > closeBracket + 2) {
                    val label = text.substring(i + 1, closeBracket)
                    pushStyle(SpanStyle(color = codeColor, textDecoration = TextDecoration.Underline))
                    append(label)
                    pop()
                    i = closeParen + 1
                    continue
                }
            }
        }
        append(text[i])
        i++
    }
}
