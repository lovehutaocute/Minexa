package com.mineserve.mobile.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotdSpanDocumentTest {

    @Test
    fun `parses and minimally serializes legacy section codes losslessly`() {
        val raw = "§a§lHello §bWorld\n§6Line 2"
        val doc = MotdSpanDocument.parse(raw)
        assertEquals("Hello World\nLine 2", doc.text)
        assertEquals('a', doc.styles[0].color)
        assertTrue(doc.styles[0].bold)
        assertEquals('b', doc.styles[6].color)
        assertFalse(doc.styles[6].bold)
        assertEquals(raw, doc.toLegacyMotd())
    }

    @Test
    fun `selection coloring and format toggling works cleanly`() {
        val base = MotdSpanDocument.parse("Welcome to Minexa")
        val colored = base.applyColor(11, 17, 'e').toggleFormat(11, 17, MotdFormatFlag.Bold)
        assertEquals("Welcome to §e§lMinexa", colored.toLegacyMotd())

        // Toggling Bold again removes bold cleanly
        val unbolded = colored.toggleFormat(11, 17, MotdFormatFlag.Bold)
        assertEquals("Welcome to §eMinexa", unbolded.toLegacyMotd())

        // Clearing styles returns plain text
        assertEquals("Welcome to Minexa", unbolded.clearStyles(0, unbolded.text.length).toLegacyMotd())
    }

    @Test
    fun `applyTextEdit preserves existing styles across insertions and deletions`() {
        val doc = MotdSpanDocument.parse("§aHi §cBob")
        val edited = doc.applyTextEdit("Hi Super Bob", MotdCharStyle(color = 'e'))
        assertEquals("§aHi §eSuper §cBob", edited.toLegacyMotd())
    }

    @Test
    fun `calculates CJK wider than Latin and centers line properly`() {
        val latin = MotdSpanDocument.parse("Hello")
        val cjk = MotdSpanDocument.parse("你好世界啊")
        assertTrue(cjk.lineVisualWidths().first() > latin.lineVisualWidths().first() * 1.5)

        val centered = latin.centerLineAt(0, targetUnits = 45.0)
        assertTrue(centered.text.startsWith(" "))
        assertTrue(centered.text.trim() == "Hello")
    }

    @Test
    fun `applies legacy 16-color gradient across selection without redundant reset codes on spaces`() {
        val doc = MotdSpanDocument.parse("A Minecraft Server")
        val grad = doc.applyGradient(0, doc.text.length, listOf('c', '6', 'e'))
        val legacy = grad.toLegacyMotd()
        assertTrue(legacy.contains("§c"))
        assertTrue(legacy.contains("§6"))
        assertTrue(legacy.contains("§e"))
        assertFalse("Gradient should not emit redundant §r resets on spaces: $legacy", legacy.contains("§r"))
        assertEquals("A Minecraft Server", MotdSpanDocument.parse(legacy).text)
    }
}
