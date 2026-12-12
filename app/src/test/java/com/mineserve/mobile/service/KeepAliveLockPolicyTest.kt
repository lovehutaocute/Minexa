package com.mineserve.mobile.service

import com.mineserve.mobile.data.TunnelState
import com.mineserve.mobile.data.TunnelStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepAliveLockPolicyTest {

    @Test
    fun idleServerHoldsNoLocks() {
        val decision = KeepAliveLockPolicy.decideLocks(
            mcAlive = false,
            startupPending = false,
            keepCpuWakelock = true,
            keepWifiLock = true,
            onlinePlayers = 3,
            hasActiveTunnel = true
        )
        assertEquals(LockDecision(holdWakeLock = false, holdWifiLock = false), decision)
    }

    @Test
    fun startingServerHoldsWakeLockOnly() {
        val decision = KeepAliveLockPolicy.decideLocks(
            mcAlive = false,
            startupPending = true,
            keepCpuWakelock = true,
            keepWifiLock = true,
            onlinePlayers = 0,
            hasActiveTunnel = true
        )
        assertEquals(LockDecision(holdWakeLock = true, holdWifiLock = false), decision)
    }

    @Test
    fun emptyLocalServerReleasesWifiLock() {
        val decision = KeepAliveLockPolicy.decideLocks(
            mcAlive = true,
            startupPending = false,
            keepCpuWakelock = true,
            keepWifiLock = true,
            onlinePlayers = 0,
            hasActiveTunnel = false
        )
        assertEquals(LockDecision(holdWakeLock = true, holdWifiLock = false), decision)
    }

    @Test
    fun onlinePlayersOrActiveTunnelUpgradesWifiLock() {
        val withPlayer = KeepAliveLockPolicy.decideLocks(
            mcAlive = true,
            startupPending = false,
            keepCpuWakelock = true,
            keepWifiLock = true,
            onlinePlayers = 1,
            hasActiveTunnel = false
        )
        assertEquals(LockDecision(holdWakeLock = true, holdWifiLock = true), withPlayer)

        val withTunnel = KeepAliveLockPolicy.decideLocks(
            mcAlive = true,
            startupPending = false,
            keepCpuWakelock = true,
            keepWifiLock = true,
            onlinePlayers = 0,
            hasActiveTunnel = true
        )
        assertEquals(LockDecision(holdWakeLock = true, holdWifiLock = true), withTunnel)
    }

    @Test
    fun respectsUserLockPreferences() {
        val decision = KeepAliveLockPolicy.decideLocks(
            mcAlive = true,
            startupPending = false,
            keepCpuWakelock = false,
            keepWifiLock = false,
            onlinePlayers = 5,
            hasActiveTunnel = true
        )
        assertEquals(LockDecision(holdWakeLock = false, holdWifiLock = false), decision)
    }

    @Test
    fun detectsActiveTunnelsAcrossLanesAndFrpProfiles() {
        val idle = TunnelState(status = TunnelStatus.Idle)
        val failed = TunnelState(status = TunnelStatus.Failed)
        val stopped = TunnelState(status = TunnelStatus.Stopped)
        val running = TunnelState(status = TunnelStatus.Running)
        val starting = TunnelState(status = TunnelStatus.Starting)

        assertFalse(KeepAliveLockPolicy.hasAnyActiveTunnel(idle, failed, stopped, idle))
        assertTrue(KeepAliveLockPolicy.hasAnyActiveTunnel(running, idle, idle, idle))
        assertTrue(KeepAliveLockPolicy.hasAnyActiveTunnel(idle, starting, idle, idle))
        assertTrue(KeepAliveLockPolicy.hasAnyActiveTunnel(idle, idle, running, idle))
        assertTrue(KeepAliveLockPolicy.hasAnyActiveTunnel(idle, idle, idle, starting))
        assertTrue(
            KeepAliveLockPolicy.hasAnyActiveTunnel(
                idle,
                idle,
                idle,
                idle,
                frpProfiles = listOf(stopped, running)
            )
        )
    }

    @Test
    fun heartbeatAndConsolePollingAdaptToStateAndScreen() {
        assertFalse(KeepAliveLockPolicy.shouldScheduleHeartbeat(true, mcAliveOrStarting = false, standbyActive = false))
        assertFalse(KeepAliveLockPolicy.shouldScheduleHeartbeat(false, mcAliveOrStarting = true, standbyActive = true))
        assertTrue(KeepAliveLockPolicy.shouldScheduleHeartbeat(true, mcAliveOrStarting = true, standbyActive = false))
        assertTrue(KeepAliveLockPolicy.shouldScheduleHeartbeat(true, mcAliveOrStarting = false, standbyActive = true))

        assertTrue(KeepAliveLockPolicy.shouldPollConsoleStatus(tick = 2, isInteractive = true))
        assertFalse(KeepAliveLockPolicy.shouldPollConsoleStatus(tick = 3, isInteractive = true))
        assertFalse(KeepAliveLockPolicy.shouldPollConsoleStatus(tick = 2, isInteractive = false))
        assertTrue(KeepAliveLockPolicy.shouldPollConsoleStatus(tick = 4, isInteractive = false))

        assertTrue(KeepAliveLockPolicy.shouldQueryTps(isInteractive = true))
        assertFalse(KeepAliveLockPolicy.shouldQueryTps(isInteractive = false))
    }
}
