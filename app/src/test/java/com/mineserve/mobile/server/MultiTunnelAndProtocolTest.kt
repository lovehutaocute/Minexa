package com.mineserve.mobile.server

import android.content.Context
import com.mineserve.mobile.data.FrpProfile
import com.mineserve.mobile.data.FrpProfileKind
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.TunnelState
import com.mineserve.mobile.data.TunnelStatus
import com.mineserve.mobile.data.TunnelType
import com.mineserve.mobile.server.tunnel.TunnelBackend
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.ConcurrentHashMap

private class MultiTestFakeBackend(
    override val type: TunnelType,
    private val url: String = ""
) : TunnelBackend {

    private val _state = MutableStateFlow(TunnelState())
    override val state: StateFlow<TunnelState> = _state.asStateFlow()

    var startCalls = 0
        private set
    var stopCalls = 0
        private set

    override fun attachLog(logger: (String) -> Unit) = Unit

    override suspend fun start(config: McConfig): Result<Unit> {
        startCalls++
        _state.value = TunnelState(
            isRunning = true,
            status = TunnelStatus.Running,
            publicUrl = url,
            activeType = type
        )
        return Result.success(Unit)
    }

    override suspend fun stop() {
        stopCalls++
        _state.value = TunnelState(
            isRunning = false,
            status = TunnelStatus.Stopped,
            activeType = type
        )
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MultiTunnelAndProtocolTest {

    private fun ctx(): Context = RuntimeEnvironment.getApplication()

    @Test
    fun `多 FRP 配置可同时运行且互不干扰`() = runBlocking {
        val created = ConcurrentHashMap<String, MultiTestFakeBackend>()
        val playit = MultiTestFakeBackend(TunnelType.Playit, "play.joinmc.link")
        val stun = MultiTestFakeBackend(TunnelType.Stun, "1.2.3.4:25565")

        val manager = TunnelManager(
            context = ctx(),
            logSink = {},
            injectedBackends = mapOf(
                TunnelType.Playit to playit,
                TunnelType.Stun to stun
            ),
            injectedFrpBackendFactory = { profile ->
                val type = when (profile.kind) {
                    FrpProfileKind.CustomToml -> TunnelType.Frp
                    FrpProfileKind.SakuraFrp -> TunnelType.SakuraFrp
                    FrpProfileKind.MeFrp -> TunnelType.MeFrp
                }
                MultiTestFakeBackend(type, "node-${profile.id}.example.com:25565").also {
                    created[profile.id] = it
                }
            }
        )

        val p1 = FrpProfile(id = "frp-1", name = "自建节点", kind = FrpProfileKind.CustomToml, configText = "serverAddr=\"a\"")
        val p2 = FrpProfile(id = "frp-2", name = "Sakura 节点", kind = FrpProfileKind.SakuraFrp, token = "t1", tunnelId = "101")
        val p3 = FrpProfile(id = "frp-3", name = "ME Frp 节点", kind = FrpProfileKind.MeFrp, token = "t2", tunnelId = "202")

        manager.startFrpProfile(p1, McConfig(tunnelType = TunnelType.Frp))
        manager.startFrpProfile(p2, McConfig(tunnelType = TunnelType.SakuraFrp))
        manager.startFrpProfile(p3, McConfig(tunnelType = TunnelType.MeFrp))
        manager.startPlayit(McConfig(tunnelType = TunnelType.Playit))
        manager.startStun(McConfig(tunnelType = TunnelType.Stun))

        val states = manager.frpProfileStates.value
        assertEquals(3, states.size)
        assertEquals(TunnelStatus.Running, states["frp-1"]?.status)
        assertEquals("node-frp-1.example.com:25565", states["frp-1"]?.publicUrl)
        assertEquals(TunnelStatus.Running, states["frp-2"]?.status)
        assertEquals("node-frp-2.example.com:25565", states["frp-2"]?.publicUrl)
        assertEquals(TunnelStatus.Running, states["frp-3"]?.status)
        assertEquals("node-frp-3.example.com:25565", states["frp-3"]?.publicUrl)

        assertEquals(0, created["frp-1"]?.stopCalls)
        assertEquals(0, created["frp-2"]?.stopCalls)
        assertEquals(TunnelStatus.Running, manager.playitState.value.status)
        assertEquals(TunnelStatus.Running, manager.stunState.value.status)

        // 停止其中一条 FRP，不应影响其他 FRP 以及 Playit/STUN
        manager.stopFrpProfile("frp-2")
        assertEquals(TunnelStatus.Stopped, manager.frpProfileStates.value["frp-2"]?.status)
        assertEquals(TunnelStatus.Running, manager.frpProfileStates.value["frp-1"]?.status)
        assertEquals(TunnelStatus.Running, manager.frpProfileStates.value["frp-3"]?.status)
        assertEquals(0, playit.stopCalls)
        assertEquals(0, stun.stopCalls)

        // 删除配置状态仅移除目标条目
        manager.removeFrpProfileState("frp-2")
        assertNull(manager.frpProfileStates.value["frp-2"])
        assertEquals(2, manager.frpProfileStates.value.size)

        // stopFrp 停全部 FRP，仍不影响 Playit/STUN
        manager.stopFrp()
        assertEquals(TunnelStatus.Stopped, manager.frpProfileStates.value["frp-1"]?.status)
        assertEquals(TunnelStatus.Stopped, manager.frpProfileStates.value["frp-3"]?.status)
        assertEquals(0, playit.stopCalls)
        assertEquals(0, stun.stopCalls)

        manager.destroy()
    }
}
