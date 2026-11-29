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
    fun encodesCtrlAndArrowModifiers() {
        assertArrayEquals(byteArrayOf(0x03), TerminalKeyMap.encodeText("c", ctrl = true, alt = false))
        assertArrayEquals(byteArrayOf(0x1B, 'b'.code.toByte()), TerminalKeyMap.encodeText("b", ctrl = false, alt = true))
        assertArrayEquals("\u001B[1;5A".toByteArray(), TerminalKeyMap.encodeSpecialKey(TerminalSpecialKey.Up, ctrl = true))
        assertArrayEquals(byteArrayOf(0x09), TerminalKeyMap.encodeSpecialKey(TerminalSpecialKey.Tab))
    }
}
