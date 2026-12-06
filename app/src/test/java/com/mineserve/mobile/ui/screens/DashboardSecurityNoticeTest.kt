package com.mineserve.mobile.ui.screens

import com.mineserve.mobile.data.ServerCore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DashboardSecurityNoticeTest {

    @Test
    fun hiddenWhenPropertiesEmptyOrBothDisabled() {
        assertFalse(resolveSecurityNoticeState(emptyMap(), ServerCore.Paper).visible)
        assertFalse(
            resolveSecurityNoticeState(
                mapOf("online-mode" to "false", "white-list" to "false"),
                ServerCore.Paper
            ).visible
        )
    }

    @Test
    fun javaCoreReadsOnlineModeAndWhiteList() {
        val state = resolveSecurityNoticeState(
            mapOf("online-mode" to " TRUE ", "white-list" to "true"),
            ServerCore.Paper
        )
        assertEquals(SecurityNoticeState(onlineModeEnabled = true, whitelistEnabled = true), state)
        assertTrue(state.visible)
    }

    @Test
    fun bdsCoreReadsAllowListInsteadOfWhiteList() {
        val bdsAllowListOn = resolveSecurityNoticeState(
            mapOf("online-mode" to "true", "allow-list" to "true"),
            ServerCore.Bds
        )
        assertTrue(bdsAllowListOn.onlineModeEnabled)
        assertTrue(bdsAllowListOn.whitelistEnabled)
        assertTrue(bdsAllowListOn.visible)

        val bdsOnlyWhiteListKey = resolveSecurityNoticeState(
            mapOf("online-mode" to "false", "white-list" to "true", "allow-list" to "false"),
            ServerCore.Bds
        )
        assertFalse(bdsOnlyWhiteListKey.whitelistEnabled)
        assertFalse(bdsOnlyWhiteListKey.visible)
    }

    @Test
    fun pnxCoreReadsMappedWhiteListAndOnlineMode() {
        val state = resolveSecurityNoticeState(
            mapOf("online-mode" to "false", "white-list" to "true"),
            ServerCore.PowerNukkitX
        )
        assertFalse(state.onlineModeEnabled)
        assertTrue(state.whitelistEnabled)
        assertTrue(state.visible)
    }
}
