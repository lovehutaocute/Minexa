package com.mineserve.mobile.server.tunnel

import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.TunnelLane
import com.mineserve.mobile.data.TunnelState
import com.mineserve.mobile.data.TunnelStateAggregator
import com.mineserve.mobile.data.TunnelStatus
import com.mineserve.mobile.data.TunnelType
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class BoreAndPlayitProtocolTest {

    @Test
    fun `TunnelStateAggregator 按 Frp 大于 Playit 大于 Stun 大于 EasyTier 聚合`() {
        val playit = TunnelState(status = TunnelStatus.Running, activeType = TunnelType.Playit, publicUrl = "a.joinmc.link")
        val stun = TunnelState(status = TunnelStatus.Running, activeType = TunnelType.Stun, publicUrl = "1.2.3.4:25565")

        val playitOverStun = TunnelStateAggregator.aggregate(
            frp = TunnelState(),
            playit = playit,
            stun = stun,
            easyTier = TunnelState()
        )
        assertEquals(TunnelType.Playit, playitOverStun.activeType)
        assertEquals(4, TunnelLane.entries.size)
    }

    @Test
    fun `PlayitParser 解析认领链接 映射地址 密钥与 rundata API 正确`() {
        val rawClaim = "\u001B[32mVisit https://playit.gg/claim/abc-123_XYZ to claim\u001B[0m"
        val cleanClaim = PlayitParser.stripAnsi(rawClaim)
        assertEquals("https://playit.gg/claim/abc-123_XYZ", PlayitParser.extractClaimUrl(cleanClaim))

        assertEquals(
            "cool.ply.gg:12345",
            PlayitParser.extractAddressFromLine("cool.ply.gg:12345 => 127.0.0.1:25565")
        )
        assertEquals(
            "myserver.joinmc.link",
            PlayitParser.extractAddressFromLine("myserver.joinmc.link => 127.0.0.1:25565")
        )
        assertEquals(
            "147.185.221.16:19132",
            PlayitParser.extractAddressFromLine("147.185.221.16:19132 => 127.0.0.1:19132")
        )

        val toml = """
            secret_key = "sk_test_998877"
        """.trimIndent()
        assertEquals("sk_test_998877", PlayitParser.extractSecretFromToml(toml))

        val rundataJson = """
            {
              "status": "success",
              "data": {
                "agent_id": "ag-1",
                "account_status": "verified",
                "tunnels": [
                  {
                    "id": "t-java",
                    "name": "Java",
                    "assigned_domain": "alpha.gl.joinmc.link",
                    "custom_domain": null,
                    "proto": "tcp",
                    "local_port": 25565,
                    "port": { "from": 25565, "to": 25565 }
                  },
                  {
                    "id": "t-bedrock",
                    "name": "Bedrock",
                    "assigned_domain": "beta.gl.at.ply.gg",
                    "custom_domain": "play.myworld.net",
                    "proto": "udp",
                    "local_port": 19132,
                    "port": { "from": 19132, "to": 19132 }
                  }
                ]
              }
            }
        """.trimIndent()
        val parsed = PlayitParser.parseRunData(rundataJson)
        assertNotNull(parsed)
        assertEquals(2, parsed!!.tunnels.size)
        assertEquals("alpha.gl.joinmc.link", parsed.tunnels[0].formatPublicAddress())
        assertEquals("play.myworld.net:19132", parsed.tunnels[1].formatPublicAddress())

        // 回归验证：控制节点/错误日志/已禁用或未分配域名的条目不能误显示为可用公网地址
        assertNull(PlayitParser.extractAddressFromLine("ERROR playit_api_client: request to https://api.playit.gg/agents/rundata failed"))
        assertNull(PlayitParser.extractAddressFromLine("WARN trying control.playit.gg and ping.ply.gg"))
        assertNull(PlayitParser.extractAddressFromLine("connecting to some-edge.ply.gg"))

        val unreadyJson = """
            {
              "status": "success",
              "data": {
                "agent_id": "ag-2",
                "account_status": "verified",
                "tunnels": [
                  {
                    "id": "t-disabled",
                    "name": "Disabled",
                    "assigned_domain": "off.tun.ply.gg",
                    "custom_domain": null,
                    "disabled": "user",
                    "proto": "tcp",
                    "local_port": 25565,
                    "port": { "from": 25565, "to": 25565 }
                  },
                  {
                    "id": "t-pending",
                    "name": "Pending",
                    "assigned_domain": "",
                    "custom_domain": null,
                    "disabled": null,
                    "proto": "tcp",
                    "local_port": 25565,
                    "port": { "from": 0, "to": 0 }
                  }
                ]
              }
            }
        """.trimIndent()
        val unreadyParsed = PlayitParser.parseRunData(unreadyJson)
        assertNotNull(unreadyParsed)
        assertTrue(unreadyParsed!!.tunnels.isEmpty())
    }

    @Test
    fun `PlayitParser 清洗 Docker Compose 片段并拒绝非法多行 Header 密钥`() {
        val dockerCompose = """
            version: '3'

            services:
              playit:
                image: ghcr.io/playit-cloud/playit-agent:2.1
                network_mode: host
                environment:
                - SECRET_KEY=5dfec4c319043b962962afac720005678c9705a09986579865166f4d7faff275
        """.trimIndent()
        assertEquals(
            "5dfec4c319043b962962afac720005678c9705a09986579865166f4d7faff275",
            PlayitParser.normalizeSecretKey(dockerCompose)
        )
        assertEquals(
            "5dfec4c319043b962962afac720005678c9705a09986579865166f4d7faff275",
            PlayitParser.normalizeSecretKey("playit --secret 5dfec4c319043b962962afac720005678c9705a09986579865166f4d7faff275")
        )
        assertEquals(
            "5dfec4c319043b962962afac720005678c9705a09986579865166f4d7faff275",
            PlayitParser.normalizeSecretKey("Agent-Key 5dfec4c319043b962962afac720005678c9705a09986579865166f4d7faff275")
        )
        assertEquals(
            "sk_test_9988776655443322",
            PlayitParser.normalizeSecretKey("  \"sk_test_9988776655443322\"  ")
        )
        // 无密钥字段的多行 YAML、换行符、空格、非 ASCII 必须返回 null，防止 OkHttp 抛 IllegalArgumentException
        assertNull(PlayitParser.normalizeSecretKey("version: '3'\nservices:\n  playit:"))
        assertNull(PlayitParser.normalizeSecretKey("abc\ndef"))
        assertNull(PlayitParser.normalizeSecretKey("包含中文密钥"))
        assertNull(PlayitParser.normalizeSecretKey("   "))
    }
}
