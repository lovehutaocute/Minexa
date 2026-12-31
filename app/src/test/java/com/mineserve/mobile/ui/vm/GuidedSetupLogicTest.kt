package com.mineserve.mobile.ui.vm

import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.ServerCore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuidedSetupLogicTest {

    @Test
    fun computeRamRecommendation_scalesSafelyWithDeviceMemory() {
        val lowDevice = GuidedSetupLogic.computeRamRecommendation(3072)
        assertEquals(1024, lowDevice.recommendedMb)
        assertTrue(lowDevice.lowMb <= lowDevice.recommendedMb)
        assertTrue(lowDevice.highMb <= lowDevice.maxSafeMb)

        val midDevice = GuidedSetupLogic.computeRamRecommendation(8192)
        assertEquals(2048, midDevice.recommendedMb)
        assertEquals(3072, midDevice.highMb)

        val highDevice = GuidedSetupLogic.computeRamRecommendation(16384)
        assertEquals(3072, highDevice.recommendedMb)
        assertTrue(highDevice.maxSafeMb <= 6144)
    }

    @Test
    fun recommendedCoresFor_matchesAudienceAndPlaystyle() {
        val bedrock = GuidedSetupLogic.recommendedCoresFor(SetupAudience.BedrockOnly, SetupPlaystyle.Survival)
        assertEquals(ServerCore.Bds, bedrock.first().core)
        assertTrue(bedrock.first().isPrimary)

        val crossPlay = GuidedSetupLogic.recommendedCoresFor(SetupAudience.CrossPlay, SetupPlaystyle.Plugins)
        assertEquals(ServerCore.Paper, crossPlay.first().core)

        val javaMod = GuidedSetupLogic.recommendedCoresFor(SetupAudience.JavaOnly, SetupPlaystyle.Modded)
        assertEquals(ServerCore.Fabric, javaMod.first().core)
        assertTrue(javaMod.any { it.core == ServerCore.NeoForge })
        assertTrue(javaMod.any { it.core == ServerCore.Forge })
    }

    @Test
    fun requiredJavaForMcVersion_mapsCorrectlyAcrossVersions() {
        assertNull(GuidedSetupLogic.requiredJavaForMcVersion(ServerCore.Bds, "1.21.84"))
        assertNull(GuidedSetupLogic.requiredJavaForMcVersion(ServerCore.PocketMine, "5.20.0"))
        assertEquals(JavaVersion.Java8, GuidedSetupLogic.requiredJavaForMcVersion(ServerCore.Paper, "1.12.2"))
        assertEquals(JavaVersion.Java17, GuidedSetupLogic.requiredJavaForMcVersion(ServerCore.Paper, "1.20.4"))
        assertEquals(JavaVersion.Java21, GuidedSetupLogic.requiredJavaForMcVersion(ServerCore.Paper, "1.20.5"))
        assertEquals(JavaVersion.Java21, GuidedSetupLogic.requiredJavaForMcVersion(ServerCore.Fabric, "1.21.4"))
        assertEquals(JavaVersion.Java25, GuidedSetupLogic.requiredJavaForMcVersion(ServerCore.Paper, "26.1"))
    }

    @Test
    fun evaluateVersions_filtersCrossPlayIncompatibleVersions() {
        val list = GuidedSetupLogic.evaluateVersions(
            core = ServerCore.Paper,
            versions = listOf("25w10a", "1.21.4", "1.20.4", "1.12.2"),
            audience = SetupAudience.CrossPlay
        )
        assertFalse(list[0].compatible) // snapshot
        assertTrue(list[1].compatible)
        assertTrue(list[1].recommended) // 1.21.4 is first compatible stable
        assertTrue(list[2].compatible)
        assertFalse(list[3].compatible) // 1.12.2 < 1.16
    }

    @Test
    fun parseMinecraftMotd_parsesColorsAndFormatting() {
        val segments = GuidedSetupLogic.parseMinecraftMotd("§a§lHello &cWorld§r!")
        assertEquals(3, segments.size)
        assertEquals("Hello ", segments[0].text)
        assertEquals(0x55FF55, segments[0].colorRgb)
        assertTrue(segments[0].bold)

        assertEquals("World", segments[1].text)
        assertEquals(0xFF5555, segments[1].colorRgb)
        assertFalse(segments[1].bold)

        assertEquals("!", segments[2].text)
        assertNull(segments[2].colorRgb)
        assertEquals("Hello World!", GuidedSetupLogic.stripColorCodes("§a§lHello &cWorld§r!"))
    }
}
