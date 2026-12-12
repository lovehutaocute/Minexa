package com.mineserve.mobile.service

import com.mineserve.mobile.data.TunnelState
import com.mineserve.mobile.data.TunnelStatus

/**
 * Decision output for [McForegroundService] power and radio locks.
 */
data class LockDecision(
    val holdWakeLock: Boolean,
    val holdWifiLock: Boolean
)

/**
 * Pure power-management policy shared by [McForegroundService] and unit tests.
 *
 * Keeps CPU wake lock scoped to active server execution and upgrades Wi-Fi to
 * `WIFI_MODE_FULL_LOW_LATENCY` only while real-time network traffic is needed
 * (at least one player online or an active external tunnel).
 */
object KeepAliveLockPolicy {

    fun isTunnelActive(status: TunnelStatus): Boolean =
        status == TunnelStatus.Running || status == TunnelStatus.Starting

    fun hasAnyActiveTunnel(
        frp: TunnelState,
        playit: TunnelState,
        stun: TunnelState,
        easyTier: TunnelState,
        frpProfiles: Collection<TunnelState> = emptyList()
    ): Boolean =
        isTunnelActive(frp.status) ||
            isTunnelActive(playit.status) ||
            isTunnelActive(stun.status) ||
            isTunnelActive(easyTier.status) ||
            frpProfiles.any { isTunnelActive(it.status) }

    fun decideLocks(
        mcAlive: Boolean,
        startupPending: Boolean,
        keepCpuWakelock: Boolean,
        keepWifiLock: Boolean,
        onlinePlayers: Int,
        hasActiveTunnel: Boolean
    ): LockDecision {
        val aliveOrStarting = mcAlive || startupPending
        return LockDecision(
            holdWakeLock = aliveOrStarting && keepCpuWakelock,
            holdWifiLock = mcAlive && keepWifiLock && (onlinePlayers > 0 || hasActiveTunnel)
        )
    }

    fun shouldScheduleHeartbeat(
        keepAliveEnabled: Boolean,
        mcAliveOrStarting: Boolean,
        standbyActive: Boolean
    ): Boolean = keepAliveEnabled && (mcAliveOrStarting || standbyActive)

    /** Poll player list every 60s when screen is interactive, or every 120s when screen is off. */
    fun shouldPollConsoleStatus(tick: Int, isInteractive: Boolean): Boolean =
        if (isInteractive) tick % 2 == 0 else tick % 4 == 0

    fun shouldQueryTps(isInteractive: Boolean): Boolean = isInteractive
}
