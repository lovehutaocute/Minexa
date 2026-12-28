package com.mineserve.mobile.server.tunnel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * STUN 直连优化（成功率、稳定性、保端口概率）专项单测：
 * - 独立 HTTP/1.1 Keep-Alive（请求构造、Connection: close 识别、多目标轮换与同端口复用）
 * - UPnP IGD SSDP/XML 解析与 SOAP 报文构造
 * - 多服务器保端口候选排序（避开刚断开节点的四元组 TIME_WAIT）
 * - 同端口双 STUN NAT 类型分类与局域网私网判定
 * - 严格端口复用（`allowRandomFallback = false`）与异常长度防御
 */
class StunOptimizationTest {

    // ── HTTP/1.1 Keep-Alive ───────────────────────────────────

    @Test
    fun `HTTP 保活报文格式合法且声明 Connection keep-alive`() {
        val raw = String(
            StunHttpKeepAlive.buildHeadRequest(
                HttpKeepAliveTarget("captive.apple.com", 80, "/hotspot-detect.html")
            ),
            Charsets.US_ASCII
        )
        assertTrue(raw.startsWith("HEAD /hotspot-detect.html HTTP/1.1\r\n"))
        assertTrue(raw.contains("Host: captive.apple.com\r\n"))
        assertTrue(raw.contains("Connection: keep-alive\r\n"))
        assertTrue(raw.endsWith("\r\n\r\n"))
    }

    @Test
    fun `HTTP 响应头 Connection close 及 HTTP 1_0 默认关闭检测准确`() {
        assertTrue(StunHttpKeepAlive.serverWantsClose("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n"))
        assertTrue(StunHttpKeepAlive.serverWantsClose("HTTP/1.1 204 No Content\r\nconnection: Close\r\n\r\n"))
        assertFalse(StunHttpKeepAlive.serverWantsClose("HTTP/1.1 200 OK\r\nConnection: keep-alive\r\n\r\n"))
        assertFalse(StunHttpKeepAlive.serverWantsClose("HTTP/1.1 204 No Content\r\n\r\n"))
        assertTrue(StunHttpKeepAlive.serverWantsClose("HTTP/1.0 200 OK\r\n\r\n"))
        assertFalse(StunHttpKeepAlive.serverWantsClose("HTTP/1.0 200 OK\r\nConnection: keep-alive\r\n\r\n"))
    }

    @Test
    fun `HTTP 保活支持在单条 TCP 上连续心跳并在对端关闭后自动轮换目标`() {
        val srv1Hits = AtomicInteger(0)
        val srv2Hits = AtomicInteger(0)

        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { srv1 ->
            ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { srv2 ->
                // 服务端 1：第 1 次回 keep-alive，第 2 次回 Connection: close
                val t1 = thread(isDaemon = true) {
                    runCatching {
                        srv1.accept().use { sock ->
                            val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                            val out = sock.getOutputStream()
                            repeat(2) { idx ->
                                while (true) {
                                    val line = reader.readLine() ?: return@use
                                    if (line.isEmpty()) break
                                }
                                srv1Hits.incrementAndGet()
                                val connHeader = if (idx == 0) "keep-alive" else "close"
                                out.write(
                                    "HTTP/1.1 204 No Content\r\nConnection: $connHeader\r\n\r\n"
                                        .toByteArray(Charsets.US_ASCII)
                                )
                                out.flush()
                            }
                        }
                    }
                }
                // 服务端 2：接收轮换后的新保活连接
                val t2 = thread(isDaemon = true) {
                    runCatching {
                        srv2.accept().use { sock ->
                            val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                            while (true) {
                                val line = reader.readLine() ?: return@use
                                if (line.isEmpty()) break
                            }
                            srv2Hits.incrementAndGet()
                            sock.getOutputStream().write(
                                "HTTP/1.1 200 OK\r\nConnection: keep-alive\r\n\r\n"
                                    .toByteArray(Charsets.US_ASCII)
                            )
                            sock.getOutputStream().flush()
                        }
                    }
                }

                // 借一个空闲端口作为本地端口 P
                val freePort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
                val targets = listOf(
                    HttpKeepAliveTarget("127.0.0.1", srv1.localPort, "/p1"),
                    HttpKeepAliveTarget("127.0.0.1", srv2.localPort, "/p2")
                )
                val ka = StunHttpKeepAlive(localPort = freePort, targets = targets)
                try {
                    val first = ka.connectNext()
                    assertEquals(targets[0], first)
                    assertTrue("第一次心跳应保持长连接", ka.pulse())
                    assertFalse("第二次收到 Connection: close 应返回 false 提示轮换", ka.pulse())
                    assertEquals(2, srv1Hits.get())

                    val second = ka.connectNext()
                    assertEquals("重连应轮换到第二个目标以避开四元组 TIME_WAIT", targets[1], second)
                    assertTrue("新目标心跳应成功", ka.pulse())
                    assertEquals(1, srv2Hits.get())
                } finally {
                    ka.close()
                    t1.join(1000)
                    t2.join(1000)
                }
            }
        }
    }

    // ── UPnP IGD 解析与 SOAP ─────────────────────────────────

    @Test
    fun `SSDP 响应能正确提取 LOCATION URL`() {
        val resp = """
            HTTP/1.1 200 OK
            CACHE-CONTROL: max-age=1800
            location: http://192.168.1.1:5000/rootDesc.xml
            ST: urn:schemas-upnp-org:device:InternetGatewayDevice:1
        """.trimIndent()
        assertEquals("http://192.168.1.1:5000/rootDesc.xml", UpnpPortMapper.parseSsdpLocation(resp))
        assertNull(UpnpPortMapper.parseSsdpLocation("HTTP/1.1 200 OK\r\nLOCATION: ftp://bad\r\n\r\n"))
    }

    @Test
    fun `IGD XML 优先解析 WANIPConnection v2 并正确拼接相对 controlURL`() {
        val xml = """
            <root xmlns="urn:schemas-upnp-org:device-1-0">
              <device>
                <serviceList>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:WANIPConnection:1</serviceType>
                    <controlURL>/ctl/IPConn1</controlURL>
                  </service>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:WANIPConnection:2</serviceType>
                    <controlURL>/ctl/IPConn2</controlURL>
                  </service>
                </serviceList>
              </device>
            </root>
        """.trimIndent()
        val ep = UpnpPortMapper.parseIgdService(xml, "http://192.168.1.1:49152/igd.xml")
        assertNotNull(ep)
        assertEquals("urn:schemas-upnp-org:service:WANIPConnection:2", ep!!.serviceType)
        assertEquals("http://192.168.1.1:49152/ctl/IPConn2", ep.controlUrl)
    }

    @Test
    fun `IGD XML 兼容 WANPPPConnection 与命名空间前缀`() {
        val xml = """
            <u:root>
              <u:service>
                <u:serviceType>urn:schemas-upnp-org:service:WANPPPConnection:1</u:serviceType>
                <u:controlURL>ipc/ppp</u:controlURL>
              </u:service>
            </u:root>
        """.trimIndent()
        val ep = UpnpPortMapper.parseIgdService(xml, "http://192.168.31.1:1900/desc/root.xml")
        assertNotNull(ep)
        assertEquals("urn:schemas-upnp-org:service:WANPPPConnection:1", ep!!.serviceType)
        assertEquals("http://192.168.31.1:1900/desc/ipc/ppp", ep.controlUrl)
    }

    @Test
    fun `UPnP AddPortMapping 与 DeletePortMapping SOAP 字段完整`() {
        val add = UpnpPortMapper.buildAddPortMappingSoap(
            serviceType = "urn:schemas-upnp-org:service:WANIPConnection:1",
            localIp = "192.168.1.88",
            port = 45678,
            leaseSeconds = 3600
        )
        assertTrue(add.contains("<NewExternalPort>45678</NewExternalPort>"))
        assertTrue(add.contains("<NewInternalPort>45678</NewInternalPort>"))
        assertTrue(add.contains("<NewInternalClient>192.168.1.88</NewInternalClient>"))
        assertTrue(add.contains("<NewProtocol>TCP</NewProtocol>"))
        assertTrue(add.contains("<NewLeaseDuration>3600</NewLeaseDuration>"))

        val del = UpnpPortMapper.buildDeletePortMappingSoap(
            serviceType = "urn:schemas-upnp-org:service:WANIPConnection:1",
            port = 45678
        )
        assertTrue(del.contains("<NewExternalPort>45678</NewExternalPort>"))
        assertTrue(del.contains("<NewProtocol>TCP</NewProtocol>"))
    }

    // ── 保端口候选排序 / NAT 判定 / 局域网判定 ─────────────────

    @Test
    fun `保端口候选排序在指定 avoidServer 时将其挪至队尾避开四元组 TIME_WAIT`() {
        val a = StunServer("a.example.com")
        val b = StunServer("b.example.com")
        val c = StunServer("c.example.com")
        assertEquals(listOf(b, c, a), buildPreservePortCandidates(listOf(a, b, c), preferredServer = a, avoidServer = a))
    }

    @Test
    fun `保端口候选排序在无 avoidServer 时优先上次成功节点 且尊重最新自定义列表`() {
        val a = StunServer("a.example.com")
        val b = StunServer("b.example.com")
        val c = StunServer("c.example.com")
        val removed = StunServer("old.example.com")
        assertEquals(listOf(b, a, c), buildPreservePortCandidates(listOf(a, b, c), preferredServer = b, avoidServer = null))
        assertEquals(listOf(a, b, c), buildPreservePortCandidates(listOf(a, b, c), preferredServer = removed, avoidServer = null))
    }

    @Test
    fun `同端口双 STUN 映射一致性正确区分锥形与对称型 NAT`() {
        assertEquals(
            StunNatType.Cone,
            classifyNatMapping(StunMappedAddress("1.2.3.4", 51234), StunMappedAddress("1.2.3.4", 51234))
        )
        assertEquals(
            StunNatType.Symmetric,
            classifyNatMapping(StunMappedAddress("1.2.3.4", 51234), StunMappedAddress("1.2.3.4", 51235))
        )
        assertEquals(
            StunNatType.Unknown,
            classifyNatMapping(StunMappedAddress("1.2.3.4", 51234), StunMappedAddress("5.6.7.8", 51234))
        )
    }

    @Test
    fun `局域网私有 IPv4 判定准确区分 LAN 与公网 CGNAT`() {
        assertTrue(isPrivateLanIpv4("192.168.1.2"))
        assertTrue(isPrivateLanIpv4("10.0.0.5"))
        assertTrue(isPrivateLanIpv4("172.16.0.1"))
        assertTrue(isPrivateLanIpv4("172.31.255.254"))
        assertFalse(isPrivateLanIpv4("172.32.0.1"))
        assertFalse(isPrivateLanIpv4("100.64.1.1"))
        assertFalse(isPrivateLanIpv4("1.1.1.1"))
        assertFalse(isPrivateLanIpv4(""))
    }

    // ── STUN 服务器池与严格端口复用 ──────────────────────────

    @Test
    fun `探测全集包含 80 端口节点而纯 STUN 列表不含 TURN`() {
        val probeAll = StunClient.defaultProbeServers()
        assertTrue("探测全集应包含 80 端口节点提升防火墙穿透率", probeAll.any { it.port == 80 })
        assertTrue(
            "纯 STUN 列表不应含 TURN",
            StunClient.defaultPureStunServers().none { it.host.startsWith("turn.") || it.host.contains(".turn.") }
        )
    }

    @Test
    fun `严格端口复用模式在端口被占时抛异常而不是静默换随机端口`() {
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
            ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { occupied ->
                val result = runCatching {
                    StunTcpSession.connect(
                        server = StunServer("127.0.0.1", server.localPort),
                        connectTimeoutMs = 2000,
                        reuseLocalPort = occupied.localPort,
                        allowRandomFallback = false
                    )
                }
                assertTrue("allowRandomFallback=false 时端口被占应直接抛错以便上层换服务器重试", result.isFailure)
            }
        }
    }

    @Test
    fun `HTTP 保活收到不完整响应头即断连时抛异常触发重连`() {
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { srv ->
            val t = thread(isDaemon = true) {
                runCatching {
                    srv.accept().use { sock ->
                        val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
                        while (true) {
                            val line = reader.readLine() ?: return@use
                            if (line.isEmpty()) break
                        }
                        // 故意不发结尾的 \r\n\r\n 就关闭连接
                        sock.getOutputStream().write("HTTP/1.1 200 OK\r\n".toByteArray(Charsets.US_ASCII))
                        sock.getOutputStream().flush()
                    }
                }
            }
            val freePort = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
            val ka = StunHttpKeepAlive(
                localPort = freePort,
                targets = listOf(HttpKeepAliveTarget("127.0.0.1", srv.localPort, "/"))
            )
            try {
                assertNotNull(ka.connectNext())
                val pulseResult = runCatching { ka.pulse() }
                assertTrue("半截响应头断连必须抛错，不得误判为连接仍存活", pulseResult.isFailure)
            } finally {
                ka.close()
                t.join(1000)
            }
        }
    }
}
