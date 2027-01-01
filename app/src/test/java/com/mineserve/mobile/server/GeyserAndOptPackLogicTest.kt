package com.mineserve.mobile.server

import com.mineserve.mobile.data.DownloadMirror
import com.mineserve.mobile.data.MirrorUrlResolver
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.ui.vm.CoreCategoryFilter
import com.mineserve.mobile.ui.vm.GuidedSetupLogic
import com.mineserve.mobile.ui.vm.SetupAudience
import com.mineserve.mobile.ui.vm.SetupTunnelChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeyserAndOptPackLogicTest {

    @Test
    fun crossPlayCores_matchExpectedSixSupportedCores() {
        val cores = GuidedSetupLogic.allCoresForAudience(SetupAudience.CrossPlay, CoreCategoryFilter.All)
            .map { it.core }
        assertEquals(
            listOf(
                ServerCore.Paper,
                ServerCore.Fabric,
                ServerCore.Purpur,
                ServerCore.NeoForge,
                ServerCore.Leaves,
                ServerCore.Leaf
            ),
            cores
        )
    }

    @Test
    fun patchGeyserConfigText_setsFloodgatePortCloneTransportAndCleansTrailingJunk() {
        val raw = """
            bedrock:
              address: 0.0.0.0
              port: 19133
              webrtc-port: 0
              transport: nethernet
              clone-remote-port: true
            remote:
              address: auto
              port: 25565
              auth-type: online
            config-version: 4
            corrupted_trailing_line: broken
            # keep this comment
        """.trimIndent()

        val patched = GeyserSetupManager.patchGeyserConfigText(raw, bedrockPort = 19132)
        assertTrue(patched.contains("port: 19132"))
        assertTrue(patched.contains("webrtc-port: 19133"))
        assertTrue(patched.contains("transport: both"))
        assertTrue(patched.contains("clone-remote-port: false"))
        assertTrue(patched.contains("auth-type: floodgate"))
        assertTrue(patched.contains("port: 25565")) // remote port untouched
        assertFalse(patched.contains("corrupted_trailing_line"))
        assertTrue(patched.contains("# keep this comment"))
    }

    @Test
    fun evaluateVersions_fabricUsesLiveGeyserSupportedSet() {
        val compat = GeyserCompatibilityInfo(
            platform = GeyserPlatform.Fabric,
            supportedVersions = setOf("1.21.4", "1.21.1"),
            latestNativeVersion = "1.21.4",
            isLiveFetched = true
        )
        val evaluated = GuidedSetupLogic.evaluateVersions(
            core = ServerCore.Fabric,
            versions = listOf("1.21.5", "1.21.4", "1.21.2", "1.21.1"),
            audience = SetupAudience.CrossPlay,
            geyserCompat = compat
        )
        assertFalse(evaluated[0].compatible) // 1.21.5 not in set
        assertTrue(evaluated[1].compatible)  // 1.21.4 supported & recommended
        assertTrue(evaluated[1].recommended)
        assertFalse(evaluated[2].compatible) // 1.21.2 not in set
        assertTrue(evaluated[3].compatible)  // 1.21.1 supported
    }

    @Test
    fun evaluateVersions_paperMarksOlderVersionsAsNeedsViaVersion() {
        val compat = GeyserCompatibilityInfo(
            platform = GeyserPlatform.Spigot,
            supportedVersions = emptySet(),
            latestNativeVersion = "1.21.4",
            isLiveFetched = true
        )
        val evaluated = GuidedSetupLogic.evaluateVersions(
            core = ServerCore.Paper,
            versions = listOf("1.21.4", "1.20.4", "1.12.2"),
            audience = SetupAudience.CrossPlay,
            geyserCompat = compat
        )
        assertTrue(evaluated[0].compatible)
        assertFalse(evaluated[0].needsViaVersion)
        assertTrue(evaluated[1].compatible)
        assertTrue(evaluated[1].needsViaVersion)
        assertFalse(evaluated[2].compatible) // < 1.16 unsupported
    }

    @Test
    fun recommendedTunnels_domesticNeverRecommendsPlayit() {
        val cn = GuidedSetupLogic.recommendedTunnels(isChinese = true)
        val playitCn = cn.first { it.choice == SetupTunnelChoice.Playit }
        assertFalse(playitCn.isRecommended)
        assertTrue(playitCn.isWarningBadge)
        assertTrue(cn.any { it.choice == SetupTunnelChoice.SakuraFrp && it.isRecommended })
        assertTrue(cn.any { it.choice == SetupTunnelChoice.MeFrp && it.isRecommended })

        val intl = GuidedSetupLogic.recommendedTunnels(isChinese = false)
        val playitIntl = intl.first { it.choice == SetupTunnelChoice.Playit }
        assertTrue(playitIntl.isRecommended)
    }

    @Test
    fun modrinthMirrors_orderDomesticVsInternationalProperly() {
        val url = "https://api.modrinth.com/v2/project/geyser/version"
        val cnUrls = MirrorUrlResolver.modrinthApiUrls(url, mirror = DownloadMirror.Auto, isChinese = true)
        assertTrue(cnUrls.first().contains("mcimirror.top"))
        assertEquals(url, cnUrls.last())

        val intlUrls = MirrorUrlResolver.modrinthApiUrls(url, mirror = DownloadMirror.Auto, isChinese = false)
        assertEquals(url, intlUrls.first())
        assertTrue(intlUrls.last().contains("mcimirror.top"))
    }

    @Test
    fun fabricOptPack_containsEightExpectedMods() {
        assertEquals(8, FabricOptimizationPack.MODS.size)
        val slugs = FabricOptimizationPack.MODS.map { it.slug }.toSet()
        assertTrue("lithium" in slugs)
        assertTrue("ferrite-core" in slugs)
        assertTrue("krypton" in slugs)
        assertTrue("c2me-fabric" in slugs)
        assertTrue("scalablelux" in slugs)
        assertTrue("vmp-fabric" in slugs)
        assertTrue("alternate-current" in slugs)
        assertTrue("servercore" in slugs)
    }

    @Test
    fun emaAndEtaCalculation_behavesPredictably() {
        val speed = GuidedSetupLogic.computeEmaSpeed(1_000_000L, 2_000_000L)
        assertTrue(speed in 1_200_000L..1_500_000L)
        val eta = GuidedSetupLogic.computeEtaSeconds(downloadedBytes = 10_000_000L, totalBytes = 30_000_000L, speedBps = 2_000_000L)
        assertNotNull(eta)
        assertEquals(10L, eta)
        assertEquals("约 10 秒", GuidedSetupLogic.formatEta(eta))
    }
}
