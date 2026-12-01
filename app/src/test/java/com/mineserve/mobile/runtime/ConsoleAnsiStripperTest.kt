package com.mineserve.mobile.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

class ConsoleAnsiStripperTest {

    @Test
    fun stripsCsiColorsOscTitlesAndProgressCarriageReturns() {
        val raw = "\u001B]0;Server Title\u0007\u001B[32mDownloading\u001B[0m 10%\r\u001B[32mDownloading\u001B[0m 100%"
        assertEquals("Downloading 100%", ConsoleAnsiStripper.stripLine(raw))
    }

    @Test
    fun preservesTabsAndUnicode() {
        val raw = "\u001B[36m[INFO]\u001B[0m\t玩家 加入游戏"
        assertEquals("[INFO]\t玩家 加入游戏", ConsoleAnsiStripper.stripLine(raw))
    }

    @Test
    fun dropsStaleCrSegmentsWhenLineEndsWithCrAndStripsDel() {
        val raw = "progress 50%\rprogress 100%\r\u007F"
        assertEquals("progress 100%", ConsoleAnsiStripper.stripLine(raw))
    }
}
