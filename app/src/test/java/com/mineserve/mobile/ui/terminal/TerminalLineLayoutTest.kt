package com.mineserve.mobile.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class TerminalLineLayoutTest {

    /**
     * Simulates Android fallback fonts where CJK glyphs (~23.5px) and emojis (~26.5px)
     * do NOT match `2 * width('M')` (28px when 'M' = 14px).
     */
    private val nonUniformMeasurer = TerminalTextMeasurer { text, start, end, bold ->
        var width = 0f
        var i = start
        val safeEnd = end.coerceAtMost(text.length)
        while (i < safeEnd) {
            val next = TerminalLineLayout.nextClusterEnd(text, i).coerceAtMost(safeEnd)
            val cp = Character.codePointAt(text, i)
            val baseW = when {
                cp > 0xFFFF || cp in 0x2600..0x27BF -> 26.5f // emoji / symbols
                TerminalBuffer.charWidth(text[i]) == 2 -> 23.5f // CJK (intentionally != 2 * 14f)
                else -> 14.0f // ASCII monospace 'M'
            }
            width += if (bold) baseW + 0.5f else baseW
            i = next
        }
        width
    }

    private fun assertZeroCumulativeDrift(spans: List<TerminalSpan>, label: String) {
        val fullText = spans.joinToString("") { it.text }
        val line = TerminalStyledLine(spans = spans, plainText = fullText)
        val startX = 24f

        val runs = TerminalLineLayout.measureSpanRuns(spans, startX, nonUniformMeasurer)
        var runningX = startX
        for (run in runs) {
            assertEquals("$label: span ${run.spanIndex} startX drifted", runningX, run.startX, 1e-3f)
            val directSpanW = nonUniformMeasurer.measure(run.span.text, 0, run.span.text.length, run.span.bold)
            assertEquals("$label: span ${run.spanIndex} width mismatch", directSpanW, run.widthPx, 1e-3f)
            runningX += directSpanW
        }

        // Verify per-cluster positions across the entire line do not accumulate drift vs measured widths.
        val clusterBoundaries = mutableListOf(0)
        var pos = 0
        while (pos < fullText.length) {
            pos = TerminalLineLayout.nextClusterEnd(fullText, pos)
            clusterBoundaries.add(pos)
        }

        var expectedClusterX = startX
        var spanIdx = 0
        var spanPlainStart = 0
        for (k in clusterBoundaries.indices) {
            val boundary = clusterBoundaries[k]
            val actualX = TerminalLineLayout.xForCharIndex(line, boundary, startX, nonUniformMeasurer)
            assertTrue(
                "$label: offset accumulated at idx=$boundary (actual=$actualX, expected=$expectedClusterX)",
                abs(actualX - expectedClusterX) < 1e-3f
            )
            val mappedBack = TerminalLineLayout.charIndexForX(
                line = line,
                targetX = actualX,
                startX = startX,
                measurer = nonUniformMeasurer,
                snapToNearestEdge = true
            )
            assertEquals("$label: hit-test round-trip drifted at idx=$boundary", boundary, mappedBack)

            if (k < clusterBoundaries.lastIndex) {
                val nextBoundary = clusterBoundaries[k + 1]
                while (spanIdx < spans.lastIndex &&
                    boundary >= spanPlainStart + spans[spanIdx].text.length
                ) {
                    spanPlainStart += spans[spanIdx].text.length
                    spanIdx++
                }
                val span = spans[spanIdx]
                expectedClusterX += nonUniformMeasurer.measure(
                    fullText,
                    boundary,
                    nextBoundary,
                    span.bold
                )
            }
        }
    }

    @Test
    fun pureChineseLineHasZeroCumulativeOffsetDrift() {
        val spans = listOf(
            TerminalSpan("正在初始化", fgArgb = 0xFF22C55E.toInt()),
            TerminalSpan("基岩版服务端", bold = true),
            TerminalSpan("核心世界区块"),
            TerminalSpan("与玩家存档索引完成")
        )
        assertZeroCumulativeDrift(spans, "pure-cjk")
    }

    @Test
    fun mixedChineseAndEnglishLineHasZeroCumulativeOffsetDrift() {
        val spans = listOf(
            TerminalSpan("[20:15:01 INFO] ", fgArgb = 0xFF60A5FA.toInt()),
            TerminalSpan("玩家 ", fgArgb = 0xFFD1D5DB.toInt()),
            TerminalSpan("Steve_01", bold = true),
            TerminalSpan(" 已加入服务器 "),
            TerminalSpan("world=主世界 TPS=20.0")
        )
        assertZeroCumulativeDrift(spans, "mixed-cjk-ascii")
    }

    @Test
    fun lineWithEmojisHasZeroCumulativeOffsetDriftAndWholeClusterHitTesting() {
        val spans = listOf(
            TerminalSpan("🚀 ", fgArgb = 0xFF22C55E.toInt()),
            TerminalSpan("启动成功："),
            TerminalSpan("Minexa 🎮"),
            TerminalSpan(" 已就绪 ✅✨")
        )
        assertZeroCumulativeDrift(spans, "emoji-mixed")

        val fullText = spans.joinToString("") { it.text }
        val line = TerminalStyledLine(spans = spans, plainText = fullText)
        val rocketEnd = fullText.indexOf("🚀") + "🚀".length
        // Querying mid-emoji pixel must never bisect the surrogate pair.
        val rocketStartX = TerminalLineLayout.xForCharIndex(line, fullText.indexOf("🚀"), 24f, nonUniformMeasurer)
        val rocketEndX = TerminalLineLayout.xForCharIndex(line, rocketEnd, 24f, nonUniformMeasurer)
        val midHit = TerminalLineLayout.charIndexForX(
            line = line,
            targetX = (rocketStartX + rocketEndX) * 0.5f,
            startX = 24f,
            measurer = nonUniformMeasurer,
            snapToNearestEdge = false
        )
        assertEquals(fullText.indexOf("🚀"), midHit)
    }

    @Test
    fun extractSelectedTextHandlesMultiLineReversedBoundsAndEmojis() {
        val buf = TerminalBuffer(initialCols = 80, initialRows = 8)
        buf.feedText("\u001B[32m[INFO]\u001B[0m 服务器启动 🚀\r\n")
        buf.feedText("端口: 19132 已就绪\r\n")
        buf.feedText("输入 help 查看帮助")
        val snap = buf.snapshot()

        val forward = TerminalLineLayout.extractSelectedText(
            lines = snap.lines,
            startRow = 0,
            startCol = 7,
            endRow = 2,
            endCol = 7
        )
        assertEquals("服务器启动 🚀\n端口: 19132 已就绪\n输入 help", forward)

        // Reverse drag coordinates must normalize identically.
        val reversed = TerminalLineLayout.extractSelectedText(
            lines = snap.lines,
            startRow = 2,
            startCol = 7,
            endRow = 0,
            endCol = 7
        )
        assertEquals(forward, reversed)
    }

    @Test
    fun findWordRangeSelectsAsciiWordChineseTokenAndSingleEmoji() {
        val line = "[INFO] 服务器启动 🎮 port:19132"
        val infoRange = TerminalLineLayout.findWordRangeAt(line, line.indexOf('N'))
        assertEquals("INFO", line.substring(infoRange))

        val cjkRange = TerminalLineLayout.findWordRangeAt(line, line.indexOf('启'))
        assertEquals("服务器启动", line.substring(cjkRange))

        val emojiIdx = line.indexOf("🎮")
        val emojiRange = TerminalLineLayout.findWordRangeAt(line, emojiIdx)
        assertEquals("🎮", line.substring(emojiRange))
    }

    @Test
    fun ptyTerminalViewMaintainsSelectionAndExtractsFromSnapshot() {
        val app = RuntimeEnvironment.getApplication()
        val view = PtyTerminalView(app)
        val buf = TerminalBuffer(initialCols = 80, initialRows = 6)
        buf.feedText("第一行日志\r\nSecond line\r\n第三行 🎮")
        val snap = buf.snapshot()

        view.updateState(
            snapshot = snap,
            rawMode = true,
            autoScrollPaused = false,
            defaultTextColor = 0xFFFFFFFF.toInt(),
            surfaceBgColor = 0xFF000000.toInt(),
            cursorBgColor = 0xFF6366F1.toInt(),
            cursorTextColor = 0xFFFFFFFF.toInt()
        )
        view.selectAll()
        assertTrue(view.hasSelection)
        assertEquals(0, view.startRow)
        assertEquals(0, view.startCol)
        assertEquals(snap.lines.lastIndex, view.endRow)
        assertEquals(snap.lines.last().plainText.length, view.endCol)
        assertEquals("第一行日志\nSecond line\n第三行 🎮", view.getSelectedText())

        view.clearSelection()
        assertEquals("", view.getSelectedText())
        assertEquals(-1, view.startRow)
        assertEquals(-1, view.endRow)
    }
}
