package com.mineserve.mobile.ui.terminal

import java.util.concurrent.atomic.AtomicLong

private val terminalLineIdSeq = AtomicLong(1L)

internal fun nextTerminalLineId(): Long = terminalLineIdSeq.getAndIncrement()

/** 单个样式片段：连续相同前景色/背景色/粗体属性合并为一段，减少 Compose Span 数量。 */
data class TerminalSpan(
    val text: String,
    val fgArgb: Int? = null,
    val bgArgb: Int? = null,
    val bold: Boolean = false
)

data class TerminalStyledLine(
    val spans: List<TerminalSpan>,
    val plainText: String,
    val id: Long = nextTerminalLineId()
)

data class TerminalSnapshot(
    val lines: List<TerminalStyledLine>,
    val cursorLineIndex: Int,
    val cursorCol: Int,
    val cols: Int,
    val rows: Int,
    val version: Long = 0L
)

/**
 * 增量 UTF-8 字节解码器：处理跨 read() 分片截断的多字节字符，避免中文被拆成 U+FFFD。
 */
internal class Utf8CarryDecoder {
    private val pending = ByteArray(4)
    private var pendingLen = 0

    fun decode(chunk: ByteArray, length: Int = chunk.size): String {
        val safeLen = length.coerceAtMost(chunk.size)
        if (safeLen <= 0) return ""
        if (pendingLen == 0) {
            val tailIncomplete = incompleteTailCount(chunk, safeLen)
            val validLen = safeLen - tailIncomplete
            if (tailIncomplete > 0) {
                System.arraycopy(chunk, validLen, pending, 0, tailIncomplete)
                pendingLen = tailIncomplete
            }
            if (validLen <= 0) return ""
            return String(chunk, 0, validLen, Charsets.UTF_8)
        }
        val combined = ByteArray(pendingLen + safeLen)
        System.arraycopy(pending, 0, combined, 0, pendingLen)
        System.arraycopy(chunk, 0, combined, pendingLen, safeLen)
        pendingLen = 0

        val tailIncomplete = incompleteTailCount(combined, combined.size)
        val validLen = combined.size - tailIncomplete
        if (tailIncomplete > 0) {
            System.arraycopy(combined, validLen, pending, 0, tailIncomplete)
            pendingLen = tailIncomplete
        }
        if (validLen <= 0) return ""
        return String(combined, 0, validLen, Charsets.UTF_8)
    }

    fun reset() {
        pendingLen = 0
    }

    private fun incompleteTailCount(bytes: ByteArray, len: Int): Int {
        if (len <= 0) return 0
        // 回溯最多 3 个字节找 UTF-8 起始字节
        var cont = 0
        var idx = len - 1
        while (idx >= 0 && cont < 3 && (bytes[idx].toInt() and 0xC0) == 0x80) {
            cont++
            idx--
        }
        if (idx < 0) return 0
        val lead = bytes[idx].toInt() and 0xFF
        val expectedLen = when {
            lead and 0x80 == 0 -> 1
            lead and 0xE0 == 0xC0 -> 2
            lead and 0xF0 == 0xE0 -> 3
            lead and 0xF8 == 0xF0 -> 4
            else -> 1
        }
        val actual = len - idx
        return if (actual < expectedLen) actual else 0
    }
}

/**
 * 轻量级纯 Kotlin VT100/ANSI 终端屏幕缓冲器（带回滚历史）。
 *
 * 支持：
 * - 控制符：`\r`, `\n`, `\b`, `\t`
 * - CSI：SGR (`m`, 含 16 色 / 256 色 / 24 位 RGB / 粗体 / 反色)、擦除行 (`K`)、
 *   擦除屏 (`J`)、光标移动 (`H`, `f`, `A`, `B`, `C`, `D`, `G`)
 * - OSC (`\x1B]...\x07` / `ST`)：静默忽略标题设置等控制序列
 * - 线程安全：所有状态变更经 `synchronized(lock)` 串行化
 */
class TerminalBuffer(
    initialCols: Int = 80,
    initialRows: Int = 24,
    private val maxScrollback: Int = 1000
) {
    private class MutableRow(initialCols: Int) {
        var id: Long = nextTerminalLineId()
        private var chars = CharArray(initialCols.coerceAtLeast(1)) { ' ' }
        private var fgColors = IntArray(chars.size)
        private var bgColors = IntArray(chars.size)
        private var flags = ByteArray(chars.size)
        var size: Int = 0
            private set
        private var cachedLine: TerminalStyledLine? = null

        private fun ensureCapacity(capacity: Int) {
            if (capacity <= chars.size) return
            val nextCap = maxOf(capacity, chars.size * 2)
            val oldCap = chars.size
            chars = chars.copyOf(nextCap).apply { fill(' ', oldCap, nextCap) }
            fgColors = fgColors.copyOf(nextCap)
            bgColors = bgColors.copyOf(nextCap)
            flags = flags.copyOf(nextCap)
        }

        fun ensureCol(col: Int) {
            ensureCapacity(col + 1)
            if (col + 1 > size) size = col + 1
        }

        fun charAt(col: Int): Char = if (col in 0 until size) chars[col] else ' '

        fun setCell(col: Int, ch: Char, fg: Int?, bg: Int?, bold: Boolean) {
            ensureCol(col)
            chars[col] = ch
            var f = 0
            if (fg != null) {
                fgColors[col] = fg
                f = f or FLAG_HAS_FG
            } else {
                fgColors[col] = 0
            }
            if (bg != null) {
                bgColors[col] = bg
                f = f or FLAG_HAS_BG
            } else {
                bgColors[col] = 0
            }
            if (bold) f = f or FLAG_BOLD
            flags[col] = f.toByte()
            cachedLine = null
        }

        fun clearCell(col: Int) {
            if (col !in 0 until size) return
            chars[col] = ' '
            fgColors[col] = 0
            bgColors[col] = 0
            flags[col] = 0
            cachedLine = null
        }

        fun clearRange(from: Int, toExclusive: Int) {
            val start = from.coerceAtLeast(0)
            val end = minOf(toExclusive, size)
            if (start >= end) return
            chars.fill(' ', start, end)
            fgColors.fill(0, start, end)
            bgColors.fill(0, start, end)
            flags.fill(0, start, end)
            if (start == 0 && end == size) size = 0
            cachedLine = null
        }

        fun resetForReuse(minCols: Int) {
            if (size > 0) {
                chars.fill(' ', 0, size)
                fgColors.fill(0, 0, size)
                bgColors.fill(0, 0, size)
                flags.fill(0, 0, size)
                size = 0
            }
            if (chars.size < minCols) ensureCapacity(minCols)
            id = nextTerminalLineId()
            cachedLine = null
        }

        fun trimTrailingSpaces(): Int {
            var last = size - 1
            while (last >= 0 && chars[last] == ' ' && (flags[last].toInt() and FLAG_HAS_BG) == 0) {
                last--
            }
            return last + 1
        }

        fun toStyledLine(): TerminalStyledLine {
            cachedLine?.let { return it }
            val used = trimTrailingSpaces()
            if (used <= 0) {
                return TerminalStyledLine(emptyList(), "", id).also { cachedLine = it }
            }
            var spans: ArrayList<TerminalSpan>? = null
            var plain: StringBuilder? = null
            val run = StringBuilder(used)
            var curFlags = flags[0].toInt()
            var curFgVal = fgColors[0]
            var curBgVal = bgColors[0]

            for (i in 0 until used) {
                val c = chars[i]
                if (c == WIDE_CONTINUATION) continue
                plain?.append(c)
                val f = flags[i].toInt()
                val fgVal = fgColors[i]
                val bgVal = bgColors[i]
                if (f != curFlags || fgVal != curFgVal || bgVal != curBgVal) {
                    if (run.isNotEmpty()) {
                        if (spans == null) {
                            spans = ArrayList(2)
                            plain = StringBuilder(used).append(run).append(c)
                        }
                        spans.add(buildSpan(run.toString(), curFlags, curFgVal, curBgVal))
                        run.setLength(0)
                    }
                    curFlags = f
                    curFgVal = fgVal
                    curBgVal = bgVal
                }
                run.append(c)
            }
            val result = if (spans == null) {
                val text = run.toString()
                TerminalStyledLine(
                    spans = listOf(buildSpan(text, curFlags, curFgVal, curBgVal)),
                    plainText = text,
                    id = id
                )
            } else {
                if (run.isNotEmpty()) {
                    spans.add(buildSpan(run.toString(), curFlags, curFgVal, curBgVal))
                }
                TerminalStyledLine(spans, plain?.toString().orEmpty(), id)
            }
            cachedLine = result
            return result
        }

        private fun buildSpan(text: String, flagBits: Int, fgVal: Int, bgVal: Int): TerminalSpan =
            TerminalSpan(
                text = text,
                fgArgb = if ((flagBits and FLAG_HAS_FG) != 0) fgVal else null,
                bgArgb = if ((flagBits and FLAG_HAS_BG) != 0) bgVal else null,
                bold = (flagBits and FLAG_BOLD) != 0
            )

        companion object {
            private const val FLAG_HAS_FG = 1
            private const val FLAG_HAS_BG = 2
            private const val FLAG_BOLD = 4
        }
    }

    private enum class ParserState { Ground, Esc, Csi, Osc, OscEsc }

    private val lock = Any()
    private val utf8 = Utf8CarryDecoder()
    private val scrollback = ArrayDeque<TerminalStyledLine>()
    private val screen = ArrayList<MutableRow>()

    private var cols = initialCols.coerceAtLeast(20)
    private var rows = initialRows.coerceAtLeast(6)
    private var cursorRow = 0
    private var cursorCol = 0

    private var curFg: Int? = null
    private var curBg: Int? = null
    private var curBold = false

    private var state = ParserState.Ground
    private val paramBuf = StringBuilder()

    @Volatile
    var version: Long = 0L
        private set

    init {
        repeat(rows) { screen += MutableRow(cols) }
    }

    fun feedBytes(bytes: ByteArray, length: Int = bytes.size) {
        val text = synchronized(lock) { utf8.decode(bytes, length) }
        if (text.isNotEmpty()) feedText(text)
    }

    fun feedText(text: String) {
        synchronized(lock) {
            for (ch in text) processChar(ch)
            version++
        }
    }

    fun resize(newCols: Int, newRows: Int) {
        val c = newCols.coerceAtLeast(20)
        val r = newRows.coerceAtLeast(6)
        synchronized(lock) {
            if (c == cols && r == rows) return
            cols = c
            while (screen.size < r) screen.add(MutableRow(cols))
            while (screen.size > r) {
                val top = screen.removeAt(0)
                pushScrollback(top.toStyledLine())
                if (cursorRow > 0) cursorRow--
            }
            rows = r
            cursorRow = cursorRow.coerceIn(0, rows - 1)
            cursorCol = cursorCol.coerceIn(0, cols - 1)
            version++
        }
    }

    fun clear() {
        synchronized(lock) {
            utf8.reset()
            scrollback.clear()
            screen.clear()
            repeat(rows) { screen += MutableRow(cols) }
            cursorRow = 0
            cursorCol = 0
            curFg = null
            curBg = null
            curBold = false
            state = ParserState.Ground
            paramBuf.setLength(0)
            version++
        }
    }

    fun snapshot(): TerminalSnapshot = synchronized(lock) {
        val allLines = ArrayList<TerminalStyledLine>(scrollback.size + screen.size)
        allLines.addAll(scrollback)
        // 去掉屏幕末尾纯空行（光标之下未使用的部分），保持紧凑但至少保留到光标所在行
        var lastNonEmpty = cursorRow
        for (r in screen.indices.reversed()) {
            if (screen[r].trimTrailingSpaces() > 0) {
                lastNonEmpty = maxOf(lastNonEmpty, r)
                break
            }
        }
        val screenStartIndex = scrollback.size
        for (r in 0..lastNonEmpty) {
            allLines += screen[r].toStyledLine()
        }
        TerminalSnapshot(
            lines = allLines,
            cursorLineIndex = screenStartIndex + cursorRow,
            cursorCol = cursorCol,
            cols = cols,
            rows = rows,
            version = version
        )
    }

    private fun pushScrollback(line: TerminalStyledLine) {
        scrollback.addLast(line)
        while (scrollback.size > maxScrollback) scrollback.removeFirst()
    }

    private fun processChar(ch: Char) {
        when (state) {
            ParserState.Ground -> processGround(ch)
            ParserState.Esc -> when (ch) {
                '[' -> {
                    paramBuf.setLength(0)
                    state = ParserState.Csi
                }
                ']' -> state = ParserState.Osc
                else -> state = ParserState.Ground
            }
            ParserState.Csi -> {
                if (ch.code in 0x40..0x7E) {
                    executeCsi(ch, paramBuf.toString())
                    state = ParserState.Ground
                } else if (paramBuf.length < 64) {
                    paramBuf.append(ch)
                }
            }
            ParserState.Osc -> when (ch) {
                '\u0007' -> state = ParserState.Ground
                '\u001B' -> state = ParserState.OscEsc
            }
            ParserState.OscEsc -> {
                state = ParserState.Ground
            }
        }
    }

    private fun processGround(ch: Char) {
        when (ch) {
            '\u001B' -> state = ParserState.Esc
            '\r' -> cursorCol = 0
            '\n' -> {
                cursorCol = 0
                lineFeed()
            }
            '\b' -> if (cursorCol > 0) cursorCol--
            '\t' -> {
                val nextStop = ((cursorCol / 8) + 1) * 8
                cursorCol = minOf(nextStop, cols - 1)
            }
            '\u0007' -> Unit
            else -> {
                if (ch.code >= 0x20) putPrintable(ch)
            }
        }
    }

    private fun putPrintable(ch: Char) {
        val width = charWidth(ch)
        if (cursorCol >= cols || (width == 2 && cursorCol >= cols - 1)) {
            cursorCol = 0
            lineFeed()
        }
        val row = screen[cursorRow]
        row.ensureCol(cursorCol + width - 1)
        // Clear any wide glyph left/right half being overwritten
        if (row.charAt(cursorCol) == WIDE_CONTINUATION && cursorCol > 0) {
            row.clearCell(cursorCol - 1)
        }
        if (row.charAt(cursorCol + 1) == WIDE_CONTINUATION) {
            row.clearCell(cursorCol + 1)
        }
        row.setCell(cursorCol, ch, curFg, curBg, curBold)
        if (width == 2) {
            if (row.charAt(cursorCol + 2) == WIDE_CONTINUATION) {
                row.clearCell(cursorCol + 2)
            }
            row.setCell(cursorCol + 1, WIDE_CONTINUATION, curFg, curBg, curBold)
        }
        cursorCol += width
    }

    private fun lineFeed() {
        if (cursorRow + 1 < rows) {
            cursorRow++
        } else {
            val evicted = screen.removeAt(0)
            pushScrollback(evicted.toStyledLine())
            // Recycle evicted row buffer to avoid heap churn under high log rates.
            evicted.resetForReuse(cols)
            screen.add(evicted)
        }
    }

    private fun executeCsi(cmd: Char, rawParams: String) {
        // 忽略私有模式前缀 '?' / '>'（如 ?25h 隐藏光标）
        val cleaned = rawParams.trimStart('?', '>')
        val parts = if (cleaned.isEmpty()) emptyList() else cleaned.split(';')
        fun param(index: Int, default: Int): Int =
            parts.getOrNull(index)?.toIntOrNull() ?: default

        when (cmd) {
            'm' -> applySgr(parts)
            'K' -> {
                val mode = param(0, 0)
                val row = screen[cursorRow]
                when (mode) {
                    0 -> row.clearRange(cursorCol, row.size)
                    1 -> row.clearRange(0, cursorCol + 1)
                    2 -> row.clearRange(0, row.size)
                }
            }
            'J' -> {
                when (param(0, 0)) {
                    0 -> {
                        screen[cursorRow].clearRange(cursorCol, screen[cursorRow].size)
                        for (r in cursorRow + 1 until rows) screen[r].clearRange(0, screen[r].size)
                    }
                    1 -> {
                        for (r in 0 until cursorRow) screen[r].clearRange(0, screen[r].size)
                        screen[cursorRow].clearRange(0, cursorCol + 1)
                    }
                    2, 3 -> {
                        for (r in 0 until rows) screen[r].clearRange(0, screen[r].size)
                        cursorRow = 0
                        cursorCol = 0
                    }
                }
            }
            'H', 'f' -> {
                cursorRow = (param(0, 1) - 1).coerceIn(0, rows - 1)
                cursorCol = (param(1, 1) - 1).coerceIn(0, cols - 1)
            }
            'A' -> cursorRow = (cursorRow - param(0, 1).coerceAtLeast(1)).coerceAtLeast(0)
            'B' -> cursorRow = (cursorRow + param(0, 1).coerceAtLeast(1)).coerceAtMost(rows - 1)
            'C' -> cursorCol = (cursorCol + param(0, 1).coerceAtLeast(1)).coerceAtMost(cols - 1)
            'D' -> cursorCol = (cursorCol - param(0, 1).coerceAtLeast(1)).coerceAtLeast(0)
            'G' -> cursorCol = (param(0, 1) - 1).coerceIn(0, cols - 1)
        }
    }

    private fun applySgr(parts: List<String>) {
        if (parts.isEmpty()) {
            curFg = null
            curBg = null
            curBold = false
            return
        }
        var i = 0
        while (i < parts.size) {
            val code = parts[i].toIntOrNull() ?: 0
            when (code) {
                0 -> {
                    curFg = null
                    curBg = null
                    curBold = false
                }
                1 -> curBold = true
                22 -> curBold = false
                in 30..37 -> curFg = ansi16Color(code - 30, bright = false)
                39 -> curFg = null
                in 40..47 -> curBg = ansi16Color(code - 40, bright = false)
                49 -> curBg = null
                in 90..97 -> curFg = ansi16Color(code - 90, bright = true)
                in 100..107 -> curBg = ansi16Color(code - 100, bright = true)
                38, 48 -> {
                    val isFg = code == 38
                    val mode = parts.getOrNull(i + 1)?.toIntOrNull()
                    if (mode == 5) {
                        val idx = parts.getOrNull(i + 2)?.toIntOrNull()
                        if (idx != null) {
                            val rgb = ansi256Color(idx)
                            if (isFg) curFg = rgb else curBg = rgb
                        }
                        i += 2
                    } else if (mode == 2) {
                        val r = parts.getOrNull(i + 2)?.toIntOrNull()?.coerceIn(0, 255)
                        val g = parts.getOrNull(i + 3)?.toIntOrNull()?.coerceIn(0, 255)
                        val b = parts.getOrNull(i + 4)?.toIntOrNull()?.coerceIn(0, 255)
                        if (r != null && g != null && b != null) {
                            val argb = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                            if (isFg) curFg = argb else curBg = argb
                        }
                        i += 4
                    }
                }
            }
            i++
        }
    }

    private fun ansi16Color(index: Int, bright: Boolean): Int {
        val base = when (index) {
            0 -> if (bright) 0xFF6B7280.toInt() else 0xFF1F2937.toInt()
            1 -> if (bright) 0xFFF87171.toInt() else 0xFFEF4444.toInt()
            2 -> if (bright) 0xFF4ADE80.toInt() else 0xFF22C55E.toInt()
            3 -> if (bright) 0xFFFACC15.toInt() else 0xFFEAB308.toInt()
            4 -> if (bright) 0xFF60A5FA.toInt() else 0xFF3B82F6.toInt()
            5 -> if (bright) 0xFFC084FC.toInt() else 0xFFA855F7.toInt()
            6 -> if (bright) 0xFF22D3EE.toInt() else 0xFF06B6D4.toInt()
            else -> if (bright) 0xFFF9FAFB.toInt() else 0xFFD1D5DB.toInt()
        }
        return base
    }

    private fun ansi256Color(idx: Int): Int {
        if (idx < 0) return 0xFFD1D5DB.toInt()
        if (idx < 8) return ansi16Color(idx, bright = false)
        if (idx < 16) return ansi16Color(idx - 8, bright = true)
        if (idx in 16..231) {
            val n = idx - 16
            val r = (n / 36) * 51
            val g = ((n % 36) / 6) * 51
            val b = (n % 6) * 51
            return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val gray = ((idx - 232) * 10 + 8).coerceIn(0, 255)
        return (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
    }

    companion object {
        private const val WIDE_CONTINUATION = '\u0000'

        fun charWidth(ch: Char): Int {
            val code = ch.code
            return if (
                code in 0x1100..0x115F ||
                code in 0x2E80..0x303E ||
                code in 0x3041..0x33FF ||
                code in 0x3400..0x4DBF ||
                code in 0x4E00..0x9FFF ||
                code in 0xA960..0xA97F ||
                code in 0xAC00..0xD7AF ||
                code in 0xF900..0xFAFF ||
                code in 0xFE10..0xFE19 ||
                code in 0xFE30..0xFE6F ||
                code in 0xFF01..0xFF60 ||
                code in 0xFFE0..0xFFE6
            ) 2 else 1
        }

        fun displayWidth(text: String): Int {
            var total = 0
            for (ch in text) {
                if (ch != WIDE_CONTINUATION) total += charWidth(ch)
            }
            return total
        }
    }
}
