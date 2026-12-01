package com.mineserve.mobile.ui.terminal

/** 单个样式片段：连续相同前景色/背景色/粗体属性合并为一段，减少 Compose Span 数量。 */
data class TerminalSpan(
    val text: String,
    val fgArgb: Int? = null,
    val bgArgb: Int? = null,
    val bold: Boolean = false
)

data class TerminalStyledLine(
    val spans: List<TerminalSpan>,
    val plainText: String
)

data class TerminalSnapshot(
    val lines: List<TerminalStyledLine>,
    val cursorLineIndex: Int,
    val cursorCol: Int,
    val cols: Int,
    val rows: Int
)

/**
 * 增量 UTF-8 字节解码器：处理跨 read() 分片截断的多字节字符，避免中文被拆成 U+FFFD。
 */
internal class Utf8CarryDecoder {
    private val pending = ByteArray(4)
    private var pendingLen = 0

    fun decode(chunk: ByteArray, length: Int = chunk.size): String {
        if (length <= 0) return ""
        val combined = ByteArray(pendingLen + length)
        if (pendingLen > 0) System.arraycopy(pending, 0, combined, 0, pendingLen)
        System.arraycopy(chunk, 0, combined, pendingLen, length)
        pendingLen = 0

        val tailIncomplete = incompleteTailCount(combined)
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

    private fun incompleteTailCount(bytes: ByteArray): Int {
        val len = bytes.size
        if (len == 0) return 0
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
    private data class Cell(
        var ch: Char = ' ',
        var fgArgb: Int? = null,
        var bgArgb: Int? = null,
        var bold: Boolean = false
    )

    private class MutableRow(initialCols: Int) {
        val cells = ArrayList<Cell>(initialCols)

        fun ensureCol(col: Int) {
            while (cells.size <= col) cells.add(Cell())
        }

        fun clearRange(from: Int, toExclusive: Int) {
            val end = minOf(toExclusive, cells.size)
            for (i in from.coerceAtLeast(0) until end) {
                cells[i] = Cell()
            }
        }

        fun trimTrailingSpaces(): Int {
            var last = cells.size - 1
            while (last >= 0 && cells[last].ch == ' ' && cells[last].bgArgb == null) {
                last--
            }
            return last + 1
        }

        fun toStyledLine(): TerminalStyledLine {
            val used = trimTrailingSpaces()
            if (used <= 0) return TerminalStyledLine(emptyList(), "")
            val spans = ArrayList<TerminalSpan>()
            val plain = StringBuilder(used)
            val run = StringBuilder()
            var curFg: Int? = cells[0].fgArgb
            var curBg: Int? = cells[0].bgArgb
            var curBold = cells[0].bold

            for (i in 0 until used) {
                val c = cells[i]
                if (c.ch == WIDE_CONTINUATION) continue
                plain.append(c.ch)
                if (c.fgArgb != curFg || c.bgArgb != curBg || c.bold != curBold) {
                    if (run.isNotEmpty()) {
                        spans += TerminalSpan(run.toString(), curFg, curBg, curBold)
                        run.setLength(0)
                    }
                    curFg = c.fgArgb
                    curBg = c.bgArgb
                    curBold = c.bold
                }
                run.append(c.ch)
            }
            if (run.isNotEmpty()) {
                spans += TerminalSpan(run.toString(), curFg, curBg, curBold)
            }
            return TerminalStyledLine(spans, plain.toString())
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
            rows = rows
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
        if (row.cells[cursorCol].ch == WIDE_CONTINUATION && cursorCol > 0) {
            row.cells[cursorCol - 1] = Cell()
        }
        if (cursorCol + 1 < row.cells.size && row.cells[cursorCol + 1].ch == WIDE_CONTINUATION) {
            row.cells[cursorCol + 1] = Cell()
        }
        row.cells[cursorCol] = Cell(ch, curFg, curBg, curBold)
        if (width == 2) {
            if (cursorCol + 2 < row.cells.size && row.cells[cursorCol + 2].ch == WIDE_CONTINUATION) {
                row.cells[cursorCol + 2] = Cell()
            }
            row.cells[cursorCol + 1] = Cell(WIDE_CONTINUATION, curFg, curBg, curBold)
        }
        cursorCol += width
    }

    private fun lineFeed() {
        if (cursorRow + 1 < rows) {
            cursorRow++
        } else {
            val evicted = screen.removeAt(0)
            pushScrollback(evicted.toStyledLine())
            screen.add(MutableRow(cols))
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
                    0 -> row.clearRange(cursorCol, row.cells.size)
                    1 -> row.clearRange(0, cursorCol + 1)
                    2 -> row.clearRange(0, row.cells.size)
                }
            }
            'J' -> {
                when (param(0, 0)) {
                    0 -> {
                        screen[cursorRow].clearRange(cursorCol, screen[cursorRow].cells.size)
                        for (r in cursorRow + 1 until rows) screen[r].clearRange(0, screen[r].cells.size)
                    }
                    1 -> {
                        for (r in 0 until cursorRow) screen[r].clearRange(0, screen[r].cells.size)
                        screen[cursorRow].clearRange(0, cursorCol + 1)
                    }
                    2, 3 -> {
                        for (r in 0 until rows) screen[r].clearRange(0, screen[r].cells.size)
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
