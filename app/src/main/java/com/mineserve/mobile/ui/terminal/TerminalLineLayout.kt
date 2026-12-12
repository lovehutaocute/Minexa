package com.mineserve.mobile.ui.terminal

/**
 * Text width measurer abstraction used by [TerminalLineLayout] so both Android [android.graphics.Paint]
 * rendering and pure-JVM unit tests execute the exact same layout math.
 */
internal fun interface TerminalTextMeasurer {
    fun measure(text: String, start: Int, end: Int, bold: Boolean): Float
}

internal data class MeasuredSpanRun(
    val spanIndex: Int,
    val span: TerminalSpan,
    val plainStart: Int,
    val plainEnd: Int,
    val startX: Float,
    val widthPx: Float
)

internal data class NormalizedSelection(
    val startRow: Int,
    val startCol: Int,
    val endRow: Int,
    val endCol: Int
)

/**
 * Variable-width terminal line measurement, grapheme/surrogate boundary stepping,
 * and selection extraction helpers.
 *
 * Unlike grid-multiplied estimates (`cols * width("M")`), every span's visual advance is
 * measured directly via [TerminalTextMeasurer] (`paint.measureText`) so fallback CJK and
 * emoji fonts never accumulate horizontal drift or bisect surrogate pairs.
 */
internal object TerminalLineLayout {

    fun snapClusterStart(text: String, index: Int): Int {
        if (text.isEmpty()) return 0
        var i = index.coerceIn(0, text.length)
        if (i == text.length || i == 0) return i
        if (Character.isLowSurrogate(text[i]) && Character.isHighSurrogate(text[i - 1])) {
            i--
        }
        return i
    }

    fun nextClusterEnd(text: String, index: Int): Int {
        val len = text.length
        val start = snapClusterStart(text, index)
        if (start >= len) return len
        var end = Character.offsetByCodePoints(text, start, 1)
        var prevCp = Character.codePointAt(text, start)
        if (isRegionalIndicator(prevCp) && end < len) {
            val nextCp = Character.codePointAt(text, end)
            if (isRegionalIndicator(nextCp)) {
                end += Character.charCount(nextCp)
            }
        }
        while (end < len) {
            val cp = Character.codePointAt(text, end)
            if (cp == 0x200D) {
                end += Character.charCount(cp)
                if (end < len) {
                    val joinedCp = Character.codePointAt(text, end)
                    end += Character.charCount(joinedCp)
                }
            } else if (isClusterExtend(cp)) {
                end += Character.charCount(cp)
            } else {
                break
            }
        }
        return end
    }

    fun prevClusterStart(text: String, index: Int): Int {
        val target = index.coerceIn(0, text.length)
        if (target <= 0) return 0
        var cur = 0
        while (cur < target) {
            val next = nextClusterEnd(text, cur)
            if (next >= target) return cur
            cur = next
        }
        return cur
    }

    private fun isRegionalIndicator(cp: Int): Boolean = cp in 0x1F1E6..0x1F1FF

    private fun isClusterExtend(cp: Int): Boolean {
        if (cp in 0xFE00..0xFE0F || cp in 0xE0100..0xE01EF) return true
        if (cp in 0x1F3FB..0x1F3FF) return true
        return when (Character.getType(cp)) {
            Character.NON_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt(),
            Character.COMBINING_SPACING_MARK.toInt() -> true
            else -> false
        }
    }

    fun measureSpanRuns(
        spans: List<TerminalSpan>,
        startX: Float,
        measurer: TerminalTextMeasurer
    ): List<MeasuredSpanRun> {
        if (spans.isEmpty()) return emptyList()
        val runs = ArrayList<MeasuredSpanRun>(spans.size)
        var x = startX
        var plainOffset = 0
        for (i in spans.indices) {
            val span = spans[i]
            val len = span.text.length
            val w = if (len == 0) 0f else measurer.measure(span.text, 0, len, span.bold)
            runs.add(
                MeasuredSpanRun(
                    spanIndex = i,
                    span = span,
                    plainStart = plainOffset,
                    plainEnd = plainOffset + len,
                    startX = x,
                    widthPx = w
                )
            )
            x += w
            plainOffset += len
        }
        return runs
    }

    fun xForCharIndex(
        line: TerminalStyledLine,
        charIndex: Int,
        startX: Float,
        measurer: TerminalTextMeasurer
    ): Float {
        if (line.spans.isEmpty() || charIndex <= 0) return startX
        var x = startX
        var plainOffset = 0
        for (span in line.spans) {
            val text = span.text
            val len = text.length
            if (len == 0) continue
            if (charIndex <= plainOffset + len) {
                val local = snapClusterStart(text, (charIndex - plainOffset).coerceIn(0, len))
                return x + if (local <= 0) 0f else measurer.measure(text, 0, local, span.bold)
            }
            x += measurer.measure(text, 0, len, span.bold)
            plainOffset += len
        }
        return x
    }

    fun charIndexForX(
        line: TerminalStyledLine,
        targetX: Float,
        startX: Float,
        measurer: TerminalTextMeasurer,
        snapToNearestEdge: Boolean = true
    ): Int {
        if (targetX <= startX || line.spans.isEmpty()) return 0
        var x = startX
        var plainOffset = 0
        for (span in line.spans) {
            val text = span.text
            val len = text.length
            if (len == 0) continue
            val spanW = measurer.measure(text, 0, len, span.bold)
            if (targetX < x + spanW) {
                var cur = 0
                var prevW = 0f
                while (cur < len) {
                    val next = nextClusterEnd(text, cur)
                    val nextW = measurer.measure(text, 0, next, span.bold)
                    val leftX = x + prevW
                    val rightX = x + nextW
                    if (targetX <= rightX) {
                        return if (!snapToNearestEdge || (targetX - leftX) <= (rightX - targetX)) {
                            plainOffset + cur
                        } else {
                            plainOffset + next
                        }
                    }
                    cur = next
                    prevW = nextW
                }
                return plainOffset + len
            }
            x += spanW
            plainOffset += len
        }
        return line.plainText.length
    }

    fun findWordRangeAt(text: String, charIndex: Int): IntRange {
        if (text.isEmpty()) return 0 until 0
        val clampedStart = prevClusterStart(text, (charIndex + 1).coerceAtMost(text.length))
            .coerceIn(0, text.length - 1)
        val cStart = snapClusterStart(text, clampedStart)
        val cEnd = nextClusterEnd(text, cStart)
        val kind = classifyCluster(text, cStart)
        if (kind == ClusterKind.OTHER) {
            return cStart until cEnd
        }
        var left = cStart
        while (left > 0) {
            val prev = prevClusterStart(text, left)
            if (classifyCluster(text, prev) != kind) break
            left = prev
        }
        var right = cEnd
        while (right < text.length) {
            if (classifyCluster(text, right) != kind) break
            right = nextClusterEnd(text, right)
        }
        return left until right
    }

    fun normalizeSelection(
        startRow: Int,
        startCol: Int,
        endRow: Int,
        endCol: Int
    ): NormalizedSelection {
        return if (startRow < endRow || (startRow == endRow && startCol <= endCol)) {
            NormalizedSelection(startRow, startCol, endRow, endCol)
        } else {
            NormalizedSelection(endRow, endCol, startRow, startCol)
        }
    }

    fun extractSelectedText(
        lines: List<TerminalStyledLine>,
        startRow: Int,
        startCol: Int,
        endRow: Int,
        endCol: Int
    ): String {
        if (lines.isEmpty() || startRow < 0 || endRow < 0) return ""
        val norm = normalizeSelection(startRow, startCol, endRow, endCol)
        if (norm.startRow == norm.endRow && norm.startCol == norm.endCol) return ""
        val firstRow = norm.startRow.coerceIn(0, lines.lastIndex)
        val lastRow = norm.endRow.coerceIn(firstRow, lines.lastIndex)
        val sb = StringBuilder()
        for (row in firstRow..lastRow) {
            val text = lines[row].plainText
            val rawStart = if (row == firstRow) norm.startCol else 0
            val rawEnd = if (row == lastRow) norm.endCol else text.length
            val safeStart = snapClusterStart(text, rawStart.coerceIn(0, text.length))
            val safeEnd = snapClusterStart(text, rawEnd.coerceIn(safeStart, text.length))
            if (row > firstRow) sb.append('\n')
            sb.append(text, safeStart, safeEnd)
        }
        return sb.toString()
    }

    private enum class ClusterKind {
        ASCII_WORD,
        CJK,
        WHITESPACE,
        OTHER
    }

    private fun classifyCluster(text: String, start: Int): ClusterKind {
        val cp = Character.codePointAt(text, start)
        if (Character.isWhitespace(cp)) return ClusterKind.WHITESPACE
        if (cp in 0x30..0x39 || cp in 0x41..0x5A || cp in 0x61..0x7A ||
            cp == '_'.code || cp == '.'.code || cp == '-'.code || cp == ':'.code || cp == '/'.code
        ) {
            return ClusterKind.ASCII_WORD
        }
        val script = Character.UnicodeScript.of(cp)
        if (script == Character.UnicodeScript.HAN ||
            script == Character.UnicodeScript.HIRAGANA ||
            script == Character.UnicodeScript.KATAKANA ||
            script == Character.UnicodeScript.HANGUL
        ) {
            return ClusterKind.CJK
        }
        return ClusterKind.OTHER
    }
}
