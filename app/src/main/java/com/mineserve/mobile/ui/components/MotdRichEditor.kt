package com.mineserve.mobile.ui.components

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FormatAlignCenter
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mineserve.mobile.R
import com.mineserve.mobile.ui.theme.LocalSkin
import com.mineserve.mobile.ui.SegPill
import com.mineserve.mobile.ui.theme.Coral
import com.mineserve.mobile.ui.theme.FieldBg
import com.mineserve.mobile.ui.theme.Indigo
import com.mineserve.mobile.ui.theme.IndigoSoft
import com.mineserve.mobile.ui.theme.Line
import com.mineserve.mobile.ui.theme.McShape
import com.mineserve.mobile.ui.theme.Muted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * 单个字符的 Minecraft 经典 `§` 样式。
 */
data class MotdCharStyle(
    val color: Char? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val obfuscated: Boolean = false
) {
    val isPlain: Boolean
        get() = color == null && !bold && !italic && !underline && !strike && !obfuscated

    companion object {
        val Plain = MotdCharStyle()
    }
}

enum class MotdFormatFlag { Bold, Italic, Underline, Strike, Obfuscated }

/**
 * 纯 Kotlin MOTD 富文本样式文档模型：
 * - 无损解析/最小化回写 Minecraft `§` 格式串；
 * - 支持基于选区的上色、样式切换、行居中与经典 16 色渐变；
 * - 支持中英文区分的 Minecraft 客户端视觉宽度估算（每行约 45 单位）。
 */
data class MotdSpanDocument(
    val text: String,
    val styles: List<MotdCharStyle>
) {
    init {
        require(styles.size == text.length) {
            "styles size (${styles.size}) must match text length (${text.length})"
        }
    }

    val hasObfuscated: Boolean
        get() = styles.any { it.obfuscated }

    /** 最小化回写为标准 Minecraft `§` 代码串（合并相邻同样式、去除冗余代码）。 */
    fun toLegacyMotd(): String = buildString {
        var current = MotdCharStyle.Plain
        for (i in text.indices) {
            val ch = text[i]
            if (ch == '\n') {
                append('\n')
                current = MotdCharStyle.Plain
                continue
            }
            val target = styles[i]
            if (target != current) {
                if (target.isPlain) {
                    if (!current.isPlain) append("§r")
                } else {
                    val formatRemoved =
                        (current.bold && !target.bold) ||
                            (current.italic && !target.italic) ||
                            (current.underline && !target.underline) ||
                            (current.strike && !target.strike) ||
                            (current.obfuscated && !target.obfuscated)
                    val colorChanged = target.color != current.color
                    if (colorChanged || formatRemoved) {
                        if (target.color != null) {
                            append('§').append(target.color)
                        } else {
                            append("§r")
                        }
                        appendFormatFlags(target)
                    } else {
                        if (target.bold && !current.bold) append("§l")
                        if (target.italic && !current.italic) append("§o")
                        if (target.underline && !current.underline) append("§n")
                        if (target.strike && !current.strike) append("§m")
                        if (target.obfuscated && !current.obfuscated) append("§k")
                    }
                }
                current = target
            }
            append(ch)
        }
    }

    /** 逐行估算 Minecraft 客户端视觉宽度（单位：标准拉丁字符宽，多人列表单行约 45）。 */
    fun lineVisualWidths(): List<Double> {
        val result = mutableListOf<Double>()
        var width = 0.0
        for (i in text.indices) {
            val ch = text[i]
            if (ch == '\n') {
                result += width
                width = 0.0
            } else {
                width += charVisualWidth(ch, styles[i].bold)
            }
        }
        result += width
        return result
    }

    /** 增量文本变更（保持未改部分字符样式完全不变，新输入字符使用 [typingStyle]）。 */
    fun applyTextEdit(newText: String, typingStyle: MotdCharStyle): MotdSpanDocument {
        if (newText == text) return this
        val oldLen = text.length
        val newLen = newText.length
        var prefix = 0
        val minLen = minOf(oldLen, newLen)
        while (prefix < minLen && text[prefix] == newText[prefix]) {
            prefix++
        }
        var suffix = 0
        while (suffix < (minLen - prefix) &&
            text[oldLen - 1 - suffix] == newText[newLen - 1 - suffix]
        ) {
            suffix++
        }
        val insertedLen = newLen - prefix - suffix
        val nextStyles = ArrayList<MotdCharStyle>(newLen)
        for (i in 0 until prefix) {
            nextStyles += styles[i]
        }
        for (i in 0 until insertedLen) {
            val ch = newText[prefix + i]
            nextStyles += if (ch == '\n') MotdCharStyle.Plain else typingStyle
        }
        for (i in (oldLen - suffix) until oldLen) {
            nextStyles += styles[i]
        }
        return MotdSpanDocument(newText, nextStyles)
    }

    /** 对选区 `[start, end)` 应用样式变换（自动跳过换行符）。 */
    fun transformRange(start: Int, end: Int, transform: (MotdCharStyle) -> MotdCharStyle): MotdSpanDocument {
        val s = start.coerceIn(0, text.length)
        val e = end.coerceIn(s, text.length)
        if (s == e) return this
        val next = styles.toMutableList()
        for (i in s until e) {
            if (text[i] != '\n') {
                next[i] = transform(next[i])
            }
        }
        return MotdSpanDocument(text, next)
    }

    fun applyColor(start: Int, end: Int, color: Char?): MotdSpanDocument =
        transformRange(start, end) { it.copy(color = color) }

    fun toggleFormat(start: Int, end: Int, flag: MotdFormatFlag): MotdSpanDocument {
        val s = start.coerceIn(0, text.length)
        val e = end.coerceIn(s, text.length)
        if (s == e) return this
        val targetIndices = (s until e).filter { text[it] != '\n' }
        if (targetIndices.isEmpty()) return this
        val allEnabled = targetIndices.all { idx -> hasFlag(styles[idx], flag) }
        val nextVal = !allEnabled
        return transformRange(s, e) { st -> setFlag(st, flag, nextVal) }
    }

    fun clearStyles(start: Int, end: Int): MotdSpanDocument =
        transformRange(start, end) { MotdCharStyle.Plain }

    /** 对选区（无选区时对所在整行）套用经典 16 色阶梯渐变。 */
    fun applyGradient(start: Int, end: Int, palette: List<Char>): MotdSpanDocument {
        if (palette.isEmpty() || text.isEmpty()) return this
        val (s, e) = if (start < end) {
            start.coerceIn(0, text.length) to end.coerceIn(0, text.length)
        } else {
            lineBoundsAt(start.coerceIn(0, text.length))
        }
        val paintIndices = (s until e).filter { !text[it].isWhitespace() }
        if (paintIndices.isEmpty()) return this
        val next = styles.toMutableList()
        val count = paintIndices.size
        val firstPainted = paintIndices.first()
        val lastPainted = paintIndices.last()
        var paintedSeen = 0
        var lastColor = palette[0]
        for (charIdx in firstPainted..lastPainted) {
            val ch = text[charIdx]
            if (ch == '\n') continue
            if (!ch.isWhitespace()) {
                val paletteIdx = if (count == 1) {
                    0
                } else {
                    ((paintedSeen.toDouble() / (count - 1)) * (palette.size - 1)).roundToInt()
                        .coerceIn(0, palette.lastIndex)
                }
                lastColor = palette[paletteIdx]
                paintedSeen++
                next[charIdx] = next[charIdx].copy(color = lastColor)
            } else {
                // 词间空格延续前一个渐变色，避免序列化时反复插入无意义的 §r 与重复色码
                next[charIdx] = next[charIdx].copy(color = lastColor)
            }
        }
        return MotdSpanDocument(text, next)
    }

    /** 将光标所在行按 Minecraft 视觉宽度补前导空格居中。 */
    fun centerLineAt(cursor: Int, targetUnits: Double = MAX_LINE_UNITS): MotdSpanDocument {
        val (lineStart, lineEnd) = lineBoundsAt(cursor.coerceIn(0, text.length))
        var contentStart = lineStart
        while (contentStart < lineEnd && text[contentStart] == ' ') {
            contentStart++
        }
        var contentEnd = lineEnd
        while (contentEnd > contentStart && text[contentEnd - 1] == ' ') {
            contentEnd--
        }
        if (contentStart == contentEnd) return this
        var contentWidth = 0.0
        for (i in contentStart until contentEnd) {
            contentWidth += charVisualWidth(text[i], styles[i].bold)
        }
        val padSpaces = floor(((targetUnits - contentWidth) / 2.0) / SPACE_VISUAL_UNITS)
            .toInt()
            .coerceAtLeast(0)
        val prefixText = text.substring(0, lineStart)
        val bodyText = text.substring(contentStart, contentEnd)
        val suffixText = text.substring(lineEnd)
        val newText = prefixText + " ".repeat(padSpaces) + bodyText + suffixText
        val newStyles = ArrayList<MotdCharStyle>(newText.length).apply {
            for (i in 0 until lineStart) add(styles[i])
            repeat(padSpaces) { add(MotdCharStyle.Plain) }
            for (i in contentStart until contentEnd) add(styles[i])
            for (i in lineEnd until text.length) add(styles[i])
        }
        return MotdSpanDocument(newText, newStyles)
    }

    fun lineBoundsAt(cursor: Int): Pair<Int, Int> {
        val c = cursor.coerceIn(0, text.length)
        val start = text.lastIndexOf('\n', (c - 1).coerceAtLeast(0)).let { idx ->
            if (c == 0 || idx < 0) 0 else idx + 1
        }
        val end = text.indexOf('\n', c).let { idx -> if (idx < 0) text.length else idx }
        return start to end
    }

    companion object {
        const val MAX_LINE_UNITS = 45.0
        private const val SPACE_VISUAL_UNITS = 0.67

        val LEGACY_COLOR_CODES: List<Pair<Char, Long>> = listOf(
            '0' to 0xFF000000, '1' to 0xFF0000AA, '2' to 0xFF00AA00, '3' to 0xFF00AAAA,
            '4' to 0xFFAA0000, '5' to 0xFFAA00AA, '6' to 0xFFFFAA00, '7' to 0xFFAAAAAA,
            '8' to 0xFF555555, '9' to 0xFF5555FF, 'a' to 0xFF55FF55, 'b' to 0xFF55FFFF,
            'c' to 0xFFFF5555, 'd' to 0xFFFF55FF, 'e' to 0xFFFFFF55, 'f' to 0xFFFFFFFF
        )

        val COLOR_MAP: Map<Char, Long> = LEGACY_COLOR_CODES.toMap()

        data class GradientPreset(val labelRes: Int, val codes: List<Char>)

        val GRADIENT_PRESETS: List<GradientPreset> = listOf(
            GradientPreset(R.string.motd_grad_sunset, listOf('c', '6', 'e')),
            GradientPreset(R.string.motd_grad_ocean, listOf('1', '9', '3', 'b')),
            GradientPreset(R.string.motd_grad_emerald, listOf('2', 'a', 'e')),
            GradientPreset(R.string.motd_grad_neon, listOf('5', 'd', 'b')),
            GradientPreset(R.string.motd_grad_rainbow, listOf('c', '6', 'e', 'a', 'b', '9', 'd'))
        )

        fun parse(legacyMotd: String): MotdSpanDocument {
            val sb = StringBuilder(legacyMotd.length)
            val stList = ArrayList<MotdCharStyle>(legacyMotd.length)
            var current = MotdCharStyle.Plain
            var i = 0
            while (i < legacyMotd.length) {
                val ch = legacyMotd[i]
                if (ch == '§' && i + 1 < legacyMotd.length) {
                    val code = legacyMotd[i + 1].lowercaseChar()
                    when {
                        code in COLOR_MAP -> {
                            current = MotdCharStyle(color = code)
                            i += 2
                            continue
                        }
                        code == 'l' -> { current = current.copy(bold = true); i += 2; continue }
                        code == 'o' -> { current = current.copy(italic = true); i += 2; continue }
                        code == 'n' -> { current = current.copy(underline = true); i += 2; continue }
                        code == 'm' -> { current = current.copy(strike = true); i += 2; continue }
                        code == 'k' -> { current = current.copy(obfuscated = true); i += 2; continue }
                        code == 'r' -> { current = MotdCharStyle.Plain; i += 2; continue }
                    }
                }
                sb.append(ch)
                if (ch == '\n') {
                    stList += MotdCharStyle.Plain
                    current = MotdCharStyle.Plain
                } else {
                    stList += current
                }
                i++
            }
            return MotdSpanDocument(sb.toString(), stList)
        }

        fun charVisualWidth(ch: Char, bold: Boolean = false): Double {
            val base = when {
                ch == ' ' -> SPACE_VISUAL_UNITS
                ch in "il!.,:;|'`" -> 0.55
                ch.code >= 0x2E80 || ch.code in 0xFF01..0xFF60 -> 1.75
                else -> 1.0
            }
            return if (bold && ch != ' ') base + 0.15 else base
        }

        fun hasFlag(style: MotdCharStyle, flag: MotdFormatFlag): Boolean = when (flag) {
            MotdFormatFlag.Bold -> style.bold
            MotdFormatFlag.Italic -> style.italic
            MotdFormatFlag.Underline -> style.underline
            MotdFormatFlag.Strike -> style.strike
            MotdFormatFlag.Obfuscated -> style.obfuscated
        }

        fun setFlag(style: MotdCharStyle, flag: MotdFormatFlag, enabled: Boolean): MotdCharStyle = when (flag) {
            MotdFormatFlag.Bold -> style.copy(bold = enabled)
            MotdFormatFlag.Italic -> style.copy(italic = enabled)
            MotdFormatFlag.Underline -> style.copy(underline = enabled)
            MotdFormatFlag.Strike -> style.copy(strike = enabled)
            MotdFormatFlag.Obfuscated -> style.copy(obfuscated = enabled)
        }

        private fun StringBuilder.appendFormatFlags(st: MotdCharStyle) {
            if (st.bold) append("§l")
            if (st.italic) append("§o")
            if (st.underline) append("§n")
            if (st.strike) append("§m")
            if (st.obfuscated) append("§k")
        }
    }
}

private const val OBFUSCATED_GLYPHS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789#@%&*?"

/** 将 [MotdSpanDocument] 渲染为 Compose [AnnotatedString]（支持 `§k` 乱码帧动画）。 */
fun MotdSpanDocument.toAnnotatedString(
    defaultColor: Color = Color(0xFFE6E6E6),
    obfuscateTick: Int = -1
): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < text.length) {
        val style = styles[i]
        var j = i + 1
        while (j < text.length && styles[j] == style && text[j] != '\n' && text[i] != '\n') {
            j++
        }
        val segment = if (style.obfuscated && obfuscateTick >= 0) {
            buildString(j - i) {
                for (k in i until j) {
                    val c = text[k]
                    if (c.isWhitespace()) append(c)
                    else {
                        val idx = ((k * 31 + obfuscateTick * 17) and 0x7FFFFFFF) % OBFUSCATED_GLYPHS.length
                        append(OBFUSCATED_GLYPHS[idx])
                    }
                }
            }
        } else {
            text.substring(i, j)
        }
        val argb = style.color?.let { MotdSpanDocument.COLOR_MAP[it] }
        val resolvedColor = if (argb != null) Color(argb) else defaultColor
        val decoration = when {
            style.underline && style.strike -> TextDecoration.combine(
                listOf(TextDecoration.Underline, TextDecoration.LineThrough)
            )
            style.underline -> TextDecoration.Underline
            style.strike -> TextDecoration.LineThrough
            else -> null
        }
        val span = SpanStyle(
            color = resolvedColor,
            fontWeight = if (style.bold) FontWeight.Bold else FontWeight.Normal,
            fontStyle = if (style.italic) FontStyle.Italic else FontStyle.Normal,
            textDecoration = decoration
        )
        pushStyle(span)
        append(segment)
        pop()
        i = j
    }
}

/** 异步安全解码服务器目录中的 `server-icon.png`（存在即显示真实 64x64 像素风图标）。 */
@Composable
fun rememberServerIconBitmap(iconFile: File?): ImageBitmap? {
    val path = iconFile?.absolutePath
    val lastMod = iconFile?.takeIf { it.isFile }?.lastModified() ?: 0L
    val bitmap by produceState<ImageBitmap?>(initialValue = null, key1 = path, key2 = lastMod) {
        value = if (iconFile != null && iconFile.isFile && iconFile.length() in 1L..(2L * 1024 * 1024)) {
            withContext(Dispatchers.IO) {
                runCatching { BitmapFactory.decodeFile(iconFile.absolutePath)?.asImageBitmap() }.getOrNull()
            }
        } else null
    }
    return bitmap
}

/**
 * 1:1 真实多人游戏服务器列表预览条（支持 `server-icon.png` + `§k` 动态乱码）。
 */
@Composable
fun MotdLiveServerPreview(
    legacyMotd: String,
    maxPlayers: Int,
    emptyText: String,
    serverIconFile: File? = null,
    modifier: Modifier = Modifier
) {
    val doc = remember(legacyMotd) { MotdSpanDocument.parse(legacyMotd) }
    var obfTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(doc.hasObfuscated) {
        if (!doc.hasObfuscated) return@LaunchedEffect
        while (true) {
            delay(110L)
            obfTick++
        }
    }
    val iconBitmap = rememberServerIconBitmap(serverIconFile)
    val skinExt = LocalSkin.current.ext

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(McShape.Row)
            .background(Color(0xFF101014))
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(McShape.Small)
                .background(Brush.linearGradient(listOf(Indigo, skinExt.pillEnd))),
            contentAlignment = Alignment.Center
        ) {
            if (iconBitmap != null) {
                Image(
                    bitmap = iconBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.None,
                    modifier = Modifier.size(40.dp)
                )
            } else {
                Text("M", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold)
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            if (doc.text.isBlank()) {
                Text(
                    text = emptyText,
                    color = Color(0xFFE6E6E6),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                // 严格按显式换行拆成最多 2 行，单行不自动折行，避免居中空格导致单行 MOTD 被错误挤到第 2 行
                val lineAnnotated = remember(doc, obfTick) {
                    val full = doc.toAnnotatedString(
                        defaultColor = Color(0xFFE6E6E6),
                        obfuscateTick = if (doc.hasObfuscated) obfTick else -1
                    )
                    val lines = mutableListOf<AnnotatedString>()
                    var start = 0
                    val raw = full.text
                    while (lines.size < 2 && start <= raw.length) {
                        val nl = raw.indexOf('\n', start)
                        if (nl < 0) {
                            lines += full.subSequence(start, raw.length)
                            break
                        } else {
                            lines += full.subSequence(start, nl)
                            start = nl + 1
                        }
                    }
                    lines
                }
                lineAnnotated.forEach { lineText ->
                    Text(
                        text = lineText,
                        color = Color(0xFFE6E6E6),
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = (-0.25).sp,
                        lineHeight = 14.sp,
                        softWrap = false,
                        maxLines = 1,
                        overflow = TextOverflow.Clip
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Text(
                stringResource(R.string.prop_ui_preview_sub, maxPlayers),
                color = Color(0xFF8A8F9C),
                fontSize = 9.5.sp
            )
        }
        Spacer(Modifier.width(8.dp))
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            listOf(5.dp, 9.dp, 13.dp).forEach { h ->
                Box(
                    Modifier
                        .size(width = 3.dp, height = h)
                        .clip(CircleShape)
                        .background(Color(0xFF55FF55))
                )
            }
        }
    }
}

/**
 * 可视化所见即所得 MOTD 精修编辑器弹窗：
 * - 双模式无缝切换（所见即所得富文本 ↔ 原始 `§` 代码）；
 * - 支持拖选任意文字精准上色/加粗/斜体/下划线/删除线/乱码；
 * - 支持真实 `server-icon.png` 预览、`§k` 动态乱码、每行 MC 视觉宽度计数、行居中与 16 色阶梯渐变。
 */
@Composable
fun MotdVisualEditorDialog(
    initialMotd: String,
    maxPlayers: Int,
    singleLine: Boolean,
    serverIconFile: File?,
    onDismiss: () -> Unit,
    onApply: (String) -> Unit
) {
    var doc by remember(initialMotd) { mutableStateOf(MotdSpanDocument.parse(initialMotd)) }
    var visualField by remember(initialMotd) {
        val parsed = MotdSpanDocument.parse(initialMotd)
        mutableStateOf(TextFieldValue(parsed.text, TextRange(parsed.text.length)))
    }
    var rawField by remember(initialMotd) {
        mutableStateOf(TextFieldValue(initialMotd, TextRange(initialMotd.length)))
    }
    var isRawMode by remember { mutableStateOf(false) }
    var activeStyle by remember { mutableStateOf(MotdCharStyle.Plain) }
    val undoStack = remember { mutableStateListOf<MotdSpanDocument>() }

    fun pushUndo(snapshot: MotdSpanDocument) {
        if (undoStack.lastOrNull() != snapshot) {
            undoStack += snapshot
            if (undoStack.size > 30) undoStack.removeAt(0)
        }
    }

    fun updateDoc(next: MotdSpanDocument, keepSelection: TextRange = visualField.selection) {
        pushUndo(doc)
        doc = next
        val clampedStart = keepSelection.start.coerceIn(0, next.text.length)
        val clampedEnd = keepSelection.end.coerceIn(0, next.text.length)
        visualField = TextFieldValue(next.text, TextRange(clampedStart, clampedEnd))
        val legacy = next.toLegacyMotd()
        rawField = TextFieldValue(legacy, TextRange(legacy.length))
    }

    fun insertRawCode(code: String) {
        val sel = rawField.selection
        val s = minOf(sel.start, sel.end).coerceIn(0, rawField.text.length)
        val e = maxOf(sel.start, sel.end).coerceIn(s, rawField.text.length)
        val nextText = if (s == e) {
            rawField.text.substring(0, s) + code + rawField.text.substring(s)
        } else {
            rawField.text.substring(0, s) + code + rawField.text.substring(s, e) + "§r" + rawField.text.substring(e)
        }
        val nextCursor = if (s == e) s + code.length else e + code.length + 2
        pushUndo(doc)
        rawField = TextFieldValue(nextText, TextRange(nextCursor))
        doc = MotdSpanDocument.parse(nextText)
        visualField = TextFieldValue(doc.text, TextRange(doc.text.length))
    }

    val currentLegacy = remember(doc, rawField.text, isRawMode) {
        if (isRawMode) rawField.text else doc.toLegacyMotd()
    }
    val lineWidths = remember(doc) { doc.lineVisualWidths() }

    val visualTransformation = remember(doc) {
        VisualTransformation { _ ->
            TransformedText(
                text = doc.toAnnotatedString(defaultColor = Color(0xFFE6E6E6), obfuscateTick = -1),
                offsetMapping = OffsetMapping.Identity
            )
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 20.dp)
                .imePadding(),
            shape = McShape.Card,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, Line)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 680.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                // 顶栏
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.motd_editor_title),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            stringResource(R.string.motd_editor_subtitle),
                            fontSize = 10.5.sp,
                            color = Muted
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                }

                Spacer(Modifier.height(10.dp))

                // 1:1 服务器列表实时预览
                MotdLiveServerPreview(
                    legacyMotd = currentLegacy,
                    maxPlayers = maxPlayers,
                    emptyText = stringResource(R.string.prop_ui_motd_empty),
                    serverIconFile = serverIconFile
                )

                Spacer(Modifier.height(8.dp))

                // 模式切换 + 行宽度计数
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SegPill(
                            text = stringResource(R.string.motd_mode_visual),
                            compact = true,
                            selected = !isRawMode
                        ) {
                            if (isRawMode) {
                                doc = MotdSpanDocument.parse(rawField.text)
                                visualField = TextFieldValue(doc.text, TextRange(doc.text.length))
                                isRawMode = false
                            }
                        }
                        SegPill(
                            text = stringResource(R.string.motd_mode_raw),
                            compact = true,
                            selected = isRawMode
                        ) {
                            if (!isRawMode) {
                                val legacy = doc.toLegacyMotd()
                                rawField = TextFieldValue(legacy, TextRange(legacy.length))
                                isRawMode = true
                            }
                        }
                    }

                    // 每行视觉宽度计数
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val shownLines = if (singleLine) lineWidths.take(1) else lineWidths.take(2)
                        shownLines.forEachIndexed { idx, w ->
                            val rounded = w.roundToInt()
                            val over = w > MotdSpanDocument.MAX_LINE_UNITS
                            Text(
                                text = stringResource(R.string.motd_line_width, idx + 1, rounded),
                                fontSize = 10.sp,
                                fontWeight = if (over) FontWeight.Bold else FontWeight.Medium,
                                color = if (over) Coral else Muted
                            )
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                // 输入编辑框（暗底模拟 MC 列表对比度，让白色/亮色字清晰可见）
                if (!isRawMode) {
                    OutlinedTextField(
                        value = visualField,
                        onValueChange = { next ->
                            val cleaned = if (singleLine) next.text.replace('\n', ' ') else next.text
                            if (cleaned != doc.text) {
                                val cursorBefore = visualField.selection.start
                                val inheritedStyle = if (activeStyle != MotdCharStyle.Plain) {
                                    activeStyle
                                } else if (cursorBefore in 1..doc.styles.size && doc.text[cursorBefore - 1] != '\n') {
                                    doc.styles[cursorBefore - 1]
                                } else {
                                    MotdCharStyle.Plain
                                }
                                pushUndo(doc)
                                doc = doc.applyTextEdit(cleaned, inheritedStyle)
                            }
                            visualField = if (cleaned == next.text) next else next.copy(text = cleaned)
                            val selStart = visualField.selection.start
                            if (selStart in 1..doc.styles.size && visualField.selection.collapsed) {
                                activeStyle = doc.styles[selStart - 1]
                            }
                        },
                        visualTransformation = visualTransformation,
                        minLines = if (singleLine) 1 else 2,
                        maxLines = if (singleLine) 2 else 3,
                        placeholder = {
                            Text(
                                stringResource(R.string.motd_editor_placeholder),
                                fontSize = 12.sp,
                                color = Color(0xFF7B8090)
                            )
                        },
                        textStyle = TextStyle(
                            color = Color(0xFFE6E6E6),
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 18.sp
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(McShape.Control)
                            .background(Color(0xFF161820))
                    )
                } else {
                    OutlinedTextField(
                        value = rawField,
                        onValueChange = { next ->
                            val cleaned = if (singleLine) next.text.replace('\n', ' ') else next.text
                            rawField = if (cleaned == next.text) next else next.copy(text = cleaned)
                            doc = MotdSpanDocument.parse(cleaned)
                        },
                        minLines = if (singleLine) 1 else 2,
                        maxLines = if (singleLine) 2 else 4,
                        textStyle = TextStyle(fontSize = 12.sp, fontFamily = FontFamily.Monospace),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Spacer(Modifier.height(10.dp))

                // 16 色板
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    contentPadding = PaddingValues(horizontal = 2.dp)
                ) {
                    items(MotdSpanDocument.LEGACY_COLOR_CODES) { (code, argb) ->
                        val isSelected = !isRawMode && activeStyle.color == code
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(Color(argb))
                                .border(
                                    width = if (isSelected) 2.5.dp else 1.dp,
                                    color = if (isSelected) Indigo else Color.Black.copy(alpha = 0.2f),
                                    shape = CircleShape
                                )
                                .clickable {
                                    if (isRawMode) {
                                        insertRawCode("§$code")
                                    } else {
                                        val s = minOf(visualField.selection.start, visualField.selection.end)
                                        val e = maxOf(visualField.selection.start, visualField.selection.end)
                                        activeStyle = activeStyle.copy(color = code)
                                        if (s < e) {
                                            updateDoc(doc.applyColor(s, e, code), visualField.selection)
                                        }
                                    }
                                }
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                // 6 个格式芯片（B / I / U / S / 乱码 / 清样式）+ 居中 + 撤销
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MotdFormatChip("B", FontWeight.ExtraBold, FontStyle.Normal, null, !isRawMode && activeStyle.bold) {
                        if (isRawMode) insertRawCode("§l")
                        else {
                            val s = minOf(visualField.selection.start, visualField.selection.end)
                            val e = maxOf(visualField.selection.start, visualField.selection.end)
                            if (s < e) updateDoc(doc.toggleFormat(s, e, MotdFormatFlag.Bold))
                            activeStyle = activeStyle.copy(bold = !activeStyle.bold)
                        }
                    }
                    MotdFormatChip("I", FontWeight.Normal, FontStyle.Italic, null, !isRawMode && activeStyle.italic) {
                        if (isRawMode) insertRawCode("§o")
                        else {
                            val s = minOf(visualField.selection.start, visualField.selection.end)
                            val e = maxOf(visualField.selection.start, visualField.selection.end)
                            if (s < e) updateDoc(doc.toggleFormat(s, e, MotdFormatFlag.Italic))
                            activeStyle = activeStyle.copy(italic = !activeStyle.italic)
                        }
                    }
                    MotdFormatChip("U", FontWeight.Normal, FontStyle.Normal, TextDecoration.Underline, !isRawMode && activeStyle.underline) {
                        if (isRawMode) insertRawCode("§n")
                        else {
                            val s = minOf(visualField.selection.start, visualField.selection.end)
                            val e = maxOf(visualField.selection.start, visualField.selection.end)
                            if (s < e) updateDoc(doc.toggleFormat(s, e, MotdFormatFlag.Underline))
                            activeStyle = activeStyle.copy(underline = !activeStyle.underline)
                        }
                    }
                    MotdFormatChip("S", FontWeight.Normal, FontStyle.Normal, TextDecoration.LineThrough, !isRawMode && activeStyle.strike) {
                        if (isRawMode) insertRawCode("§m")
                        else {
                            val s = minOf(visualField.selection.start, visualField.selection.end)
                            val e = maxOf(visualField.selection.start, visualField.selection.end)
                            if (s < e) updateDoc(doc.toggleFormat(s, e, MotdFormatFlag.Strike))
                            activeStyle = activeStyle.copy(strike = !activeStyle.strike)
                        }
                    }
                    MotdFormatChip(stringResource(R.string.motd_fmt_obfuscate), FontWeight.SemiBold, FontStyle.Normal, null, !isRawMode && activeStyle.obfuscated) {
                        if (isRawMode) insertRawCode("§k")
                        else {
                            val s = minOf(visualField.selection.start, visualField.selection.end)
                            val e = maxOf(visualField.selection.start, visualField.selection.end)
                            if (s < e) updateDoc(doc.toggleFormat(s, e, MotdFormatFlag.Obfuscated))
                            activeStyle = activeStyle.copy(obfuscated = !activeStyle.obfuscated)
                        }
                    }
                    MotdFormatChip(stringResource(R.string.motd_fmt_reset), FontWeight.Medium, FontStyle.Normal, null, false) {
                        if (isRawMode) insertRawCode("§r")
                        else {
                            val s = minOf(visualField.selection.start, visualField.selection.end)
                            val e = maxOf(visualField.selection.start, visualField.selection.end)
                            activeStyle = MotdCharStyle.Plain
                            if (s < e) updateDoc(doc.clearStyles(s, e))
                            else updateDoc(doc.clearStyles(0, doc.text.length))
                        }
                    }
                    // 一键居中当前行
                    Surface(
                        onClick = {
                            val cursor = if (isRawMode) doc.text.length else visualField.selection.start
                            updateDoc(doc.centerLineAt(cursor))
                        },
                        shape = McShape.Small,
                        color = FieldBg,
                        border = BorderStroke(1.dp, Line)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.FormatAlignCenter, null, tint = Indigo, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.motd_action_center), fontSize = 11.sp, color = Indigo)
                        }
                    }
                    // 撤销
                    if (undoStack.isNotEmpty()) {
                        Surface(
                            onClick = {
                                val prev = undoStack.removeAt(undoStack.lastIndex)
                                doc = prev
                                visualField = TextFieldValue(prev.text, TextRange(prev.text.length))
                                val legacy = prev.toLegacyMotd()
                                rawField = TextFieldValue(legacy, TextRange(legacy.length))
                            },
                            shape = McShape.Small,
                            color = FieldBg,
                            border = BorderStroke(1.dp, Line)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.Undo, null, tint = Muted, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(3.dp))
                                Text(stringResource(R.string.motd_action_undo), fontSize = 11.sp, color = Muted)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // 经典 16 色阶梯渐变快捷行
                Text(
                    stringResource(R.string.motd_gradient_title),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Muted
                )
                Spacer(Modifier.height(5.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MotdSpanDocument.GRADIENT_PRESETS.forEach { preset ->
                        val colors = preset.codes.mapNotNull { MotdSpanDocument.COLOR_MAP[it]?.let(::Color) }
                        Surface(
                            onClick = {
                                val s = if (isRawMode) 0 else minOf(visualField.selection.start, visualField.selection.end)
                                val e = if (isRawMode) doc.text.length else maxOf(visualField.selection.start, visualField.selection.end)
                                updateDoc(doc.applyGradient(s, e, preset.codes))
                            },
                            shape = McShape.Circle,
                            color = FieldBg,
                            border = BorderStroke(1.dp, Line)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(width = 22.dp, height = 8.dp)
                                        .clip(CircleShape)
                                        .background(Brush.horizontalGradient(colors))
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(preset.labelRes), fontSize = 11.sp)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = Line.copy(alpha = 0.6f))
                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f),
                        shape = McShape.Control
                    ) {
                        Text(stringResource(R.string.props_cancel))
                    }
                    Button(
                        onClick = { onApply(currentLegacy) },
                        modifier = Modifier.weight(1f),
                        shape = McShape.Control
                    ) {
                        Text(stringResource(R.string.motd_editor_apply))
                    }
                }
            }
        }
    }
}

@Composable
private fun MotdFormatChip(
    label: String,
    weight: FontWeight,
    style: FontStyle,
    decoration: TextDecoration?,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = McShape.Small,
        color = if (selected) IndigoSoft else MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (selected) Indigo else Line)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (selected) Indigo else MaterialTheme.colorScheme.onSurface,
                fontSize = 11.sp,
                fontWeight = weight,
                fontStyle = style,
                textDecoration = decoration
            )
        }
    }
}
