package com.mineserve.mobile.ui.terminal

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class TerminalBufferTest {

    @Test
    fun decodesSplitUtf8AcrossFramesAndAppliesAnsiColors() {
        val buf = TerminalBuffer(initialCols = 40, initialRows = 10)
        val raw = "\u001B[32m你好世界\u001B[0m\r\n".toByteArray(Charsets.UTF_8)
        // 故意在多字节 UTF-8 中间切开
        buf.feedBytes(raw.copyOfRange(0, 7))
        buf.feedBytes(raw.copyOfRange(7, raw.size))

        val snap = buf.snapshot()
        assertEquals("你好世界", snap.lines[0].plainText)
        assertNotNull(snap.lines[0].spans.first().fgArgb)
    }

    @Test
    fun supportsCarriageReturnOverwriteAndEraseLine() {
        val buf = TerminalBuffer(initialCols = 40, initialRows = 10)
        buf.feedText("Loading 10%\rLoading 100%\u001B[K\nDone")
        val snap = buf.snapshot()
        assertEquals("Loading 100%", snap.lines[0].plainText)
        assertEquals("Done", snap.lines[1].plainText)
    }

    @Test
    fun preservesScrollbackIdsAndReusesUnchangedScreenLinesAcrossEviction() {
        val buf = TerminalBuffer(initialCols = 40, initialRows = 6, maxScrollback = 5)
        for (i in 1..12) {
            buf.feedText("line-$i\r\n")
        }
        val firstSnap = buf.snapshot()
        // 5 scrollback lines (line-3..line-7) + 6 screen rows (line-8..line-12 + cursor row)
        assertEquals(5 + 6, firstSnap.lines.size)
        val retainedLines = firstSnap.lines.drop(1).dropLast(1)
        val retainedIds = retainedLines.map { it.id }

        buf.feedText("line-13\r\n")
        val secondSnap = buf.snapshot()
        assertEquals(retainedIds, secondSnap.lines.subList(0, retainedIds.size).map { it.id })
        assertEquals(retainedLines.first(), secondSnap.lines.first())
    }

    @Test
    fun clearsLinesWithAnsiEraseSequencesAndKeepsColors() {
        val buf = TerminalBuffer(initialCols = 30, initialRows = 4)
        buf.feedText("\u001B[31mabcde\u001B[3G\u001B[K")
        val snap = buf.snapshot()
        assertEquals("ab", snap.lines[0].plainText)
        assertEquals(1, snap.lines[0].spans.size)
        assertNotNull(snap.lines[0].spans[0].fgArgb)
    }

    @Test
    fun encodesCtrlAndArrowModifiers() {
        assertArrayEquals(byteArrayOf(0x03), TerminalKeyMap.encodeText("c", ctrl = true, alt = false))
        assertArrayEquals(byteArrayOf(0x1B, 'b'.code.toByte()), TerminalKeyMap.encodeText("b", ctrl = false, alt = true))
        assertArrayEquals("\u001B[1;5A".toByteArray(), TerminalKeyMap.encodeSpecialKey(TerminalSpecialKey.Up, ctrl = true))
        assertArrayEquals(byteArrayOf(0x09), TerminalKeyMap.encodeSpecialKey(TerminalSpecialKey.Tab))
    }

    @Test
    fun tracksDoubleWidthCjkColumnsWithoutSplittingGlyphAtMargin() {
        val buf = TerminalBuffer(initialCols = 20, initialRows = 6)
        // Fill 19 columns with ASCII + 1 wide CJK char (must wrap to next row rather than split)
        buf.feedText("1234567890123456789中A")
        val snap = buf.snapshot()
        assertEquals("1234567890123456789", snap.lines[0].plainText)
        assertEquals("中A", snap.lines[1].plainText)
        assertEquals(3, snap.cursorCol)
    }
}
