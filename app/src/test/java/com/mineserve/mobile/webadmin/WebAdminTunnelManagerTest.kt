package com.mineserve.mobile.webadmin

import com.mineserve.mobile.data.FrpProfile
import com.mineserve.mobile.data.FrpProfileKind
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.TunnelState
import com.mineserve.mobile.data.TunnelStatus
import com.mineserve.mobile.data.TunnelType
import com.mineserve.mobile.data.WebAdminStunProfile
import com.mineserve.mobile.data.WebAdminStunProfiles
import com.mineserve.mobile.server.tunnel.TunnelBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebAdminTunnelManagerTest {

    private class FakeBackend(
        override val type: TunnelType,
        private val publicUrl: String
    ) : TunnelBackend {
        val startedConfigs = mutableListOf<McConfig>()
        var stoppedCount = 0
        private val _state = MutableStateFlow(TunnelState())
        override val state: StateFlow<TunnelState> = _state

        override suspend fun start(config: McConfig): Result<Unit> {
            startedConfigs += config
            _state.value = TunnelState(
                isRunning = true,
                status = TunnelStatus.Running,
                publicUrl = publicUrl,
                activeType = type
            )
            return Result.success(Unit)
        }

        override suspend fun stop() {
            stoppedCount++
            _state.value = TunnelState(isRunning = false, status = TunnelStatus.Stopped, activeType = type)
        }

        override fun attachLog(logger: (String) -> Unit) = Unit
    }

    @Test
    fun `WebAdminTunnelManager isolates FRP slotIds, runs multiple FRP and STUN independently, and disables PROXY protocol for STUN`() = runBlocking {
        val capturedFrpSlots = mutableMapOf<String, String>()
        val frpFakes = mutableMapOf<String, FakeBackend>()
        val stunFakes = mutableMapOf<String, FakeBackend>()

        val manager = WebAdminTunnelManager(
            frpcRuntime = null,
            frpcProcessManager = null,
            injectedFrpBackendFactory = { profile, slotId ->
                capturedFrpSlots[profile.id] = slotId
                FakeBackend(TunnelType.Frp, "frp-${profile.id}.example.com:18932").also {
                    frpFakes[profile.id] = it
                }
            },
            injectedStunBackendFactory = { profile ->
                FakeBackend(TunnelType.Stun, "203.0.113.10:${30000 + profile.name.length}").also {
                    stunFakes[profile.id] = it
                }
            }
        )

        val frp1 = FrpProfile(
            id = "p1",
            name = "面板FRP-1",
            kind = FrpProfileKind.CustomToml,
            configText = "serverAddr = \"a.example.com\"\nlocalPort = 8932"
        )
        val frp2 = FrpProfile(
            id = "p2",
            name = "面板FRP-2",
            kind = FrpProfileKind.CustomToml,
            configText = "serverAddr = \"b.example.com\"\nlocalPort = 8932"
        )
        val stun1 = WebAdminStunProfiles.create(emptyList(), name = "面板STUN-1", keepAliveSeconds = 15, maxConnections = 32)
        val stun2 = WebAdminStunProfiles.create(listOf(stun1), name = "面板STUN-2", keepAliveSeconds = 25, maxConnections = 48)

        val cfg = McConfig(
            localPort = 25565,
            webAdminPort = 8932,
            stunProxyProtocol = true, // Even if game server STUN enabled PROXY protocol, panel STUN must disable it!
            webAdminFrpProfiles = listOf(frp1, frp2),
            webAdminStunProfiles = listOf(stun1, stun2)
        )

        assertTrue(manager.startFrp(frp1, cfg).isSuccess)
        assertTrue(manager.startFrp(frp2, cfg).isSuccess)
        assertTrue(manager.startStun(stun1, cfg).isSuccess)
        assertTrue(manager.startStun(stun2, cfg).isSuccess)

        // Isolated slot IDs with webadmin-frp- prefix
        assertEquals("webadmin-frp-p1", capturedFrpSlots["p1"])
        assertEquals("webadmin-frp-p2", capturedFrpSlots["p2"])

        // STUN configs target webAdminPort (8932), NOT game port (25565), and disable PROXY protocol
        val stun1Cfg = stunFakes[stun1.id]!!.startedConfigs.single()
        assertEquals(8932, stun1Cfg.stunLocalPort)
        assertEquals(8932, stun1Cfg.localPort)
        assertFalse(stun1Cfg.stunProxyProtocol)
        assertEquals(15, stun1Cfg.stunKeepAliveSeconds)
        assertEquals(32, stun1Cfg.stunMaxConnections)

        // All 4 active tunnels appear in activePublicAddresses
        val addrs = manager.activePublicAddresses(cfg)
        assertEquals(4, addrs.size)
        assertEquals(2, addrs.count { it.kind == "FRP" })
        assertEquals(2, addrs.count { it.kind == "STUN" })

        // Stopping FRP 1 does NOT stop FRP 2 or any STUN tunnel
        manager.stopFrp("p1")
        assertEquals(TunnelStatus.Stopped, manager.frpStates.value["p1"]?.status)
        assertEquals(TunnelStatus.Running, manager.frpStates.value["p2"]?.status)
        assertEquals(TunnelStatus.Running, manager.stunStates.value[stun1.id]?.status)
        assertEquals(TunnelStatus.Running, manager.stunStates.value[stun2.id]?.status)

        // Stopping all STUN leaves FRP 2 running
        manager.stopAllStun()
        assertEquals(TunnelStatus.Stopped, manager.stunStates.value[stun1.id]?.status)
        assertEquals(TunnelStatus.Stopped, manager.stunStates.value[stun2.id]?.status)
        assertEquals(TunnelStatus.Running, manager.frpStates.value["p2"]?.status)

        manager.shutdown()
    }

    @Test
    fun `WebAdminTunnelManager serializes concurrent double-start of the same STUN profile without leaking backends`() = runBlocking {
        val created = java.util.Collections.synchronizedList(mutableListOf<FakeBackend>())
        val manager = WebAdminTunnelManager(
            frpcRuntime = null,
            frpcProcessManager = null,
            injectedStunBackendFactory = {
                FakeBackend(TunnelType.Stun, "203.0.113.20:40000").also { created += it }
            }
        )
        val stun = WebAdminStunProfiles.create(emptyList(), name = "面板STUN-并发")
        val cfg = McConfig(webAdminPort = 8932, webAdminStunProfiles = listOf(stun))

        val j1 = async(Dispatchers.IO) { manager.startStun(stun, cfg) }
        val j2 = async(Dispatchers.IO) { manager.startStun(stun, cfg) }
        assertTrue(j1.await().isSuccess)
        assertTrue(j2.await().isSuccess)

        assertEquals(2, created.size)
        // The first backend must have been stopped when the second serialized start replaced it
        assertEquals(1, created.count { it.stoppedCount >= 1 })
        assertEquals(TunnelStatus.Running, manager.stunStates.value[stun.id]?.status)

        manager.shutdown()
    }
}
