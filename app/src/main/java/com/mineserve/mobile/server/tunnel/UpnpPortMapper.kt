package com.mineserve.mobile.server.tunnel

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * 轻量纯 Kotlin UPnP IGD 端口映射助手（辅助提升家庭宽带 Wi-Fi 下 STUN 直连成功率与端口稳定性）。
 *
 * ## 为什么需要它
 *
 * 不少家庭宽带已拿到公网 IPv4 或 NAT1，但光猫/家用路由器默认开启了受限锥形 NAT 或 SPI 防火墙，
 * 会丢弃未经许可的入站 TCP SYN。此时 STUN 探测能顺利拿到公网地址，玩家却始终连接超时。
 * 若路由器开启了 UPnP，在探测到本地端口 P 后顺手下发一条 `AddPortMapping(TCP P → localIp:P)`：
 * 1. 直接在路由器上放行入站流量，把「探测成功但进不去」变成稳定可直连；
 * 2. 锁定路由器上的外部端口映射，显著降低映射漂移概率。
 *
 * 全部操作都是 **尽力而为（best-effort）**：在蜂窝网络、无 UPnP 或超时场景下安静跳过，
 * 绝不阻塞或影响 STUN 隧道主流程。
 */
internal class UpnpPortMapper {

    /** 发现到的路由器 IGD 控制端点。 */
    data class IgdEndpoint(
        val controlUrl: String,
        val serviceType: String
    )

    /** 一条成功建立的 UPnP 映射记录（用于周期续租与停止时清理）。 */
    data class ActiveMapping(
        val endpoint: IgdEndpoint,
        val localIp: String,
        val port: Int,
        val leaseSeconds: Int
    )

    private val activeMappingRef = AtomicReference<ActiveMapping?>(null)

    val activeMapping: ActiveMapping?
        get() = activeMappingRef.get()

    /**
     * 尝试发现局域网内的 UPnP 网关并添加 TCP 端口映射（`port -> localIp:port`）。
     *
     * 仅返回新建立的映射对象，不直接写入共享状态；由调用方在确认世代号仍有效后调用 [register]，
     * 避免并发启停时旧世代线程覆盖新世代的映射句柄。
     *
     * @return 成功建立的映射；不支持 UPnP 或失败返回 `null`。
     */
    fun discoverAndMap(localIp: String, port: Int): ActiveMapping? {
        if (localIp.isBlank() || port !in 1..65535) return null
        val locations = discoverLocations()
        if (locations.isEmpty()) return null
        for (loc in locations) {
            val endpoint = fetchIgdEndpoint(loc) ?: continue
            val mapped = addMapping(endpoint, localIp, port)
            if (mapped != null) return mapped
        }
        return null
    }

    /** 将有效世代建立的映射登记为当前活跃映射（若之前已有旧映射则异步清理）。 */
    fun register(mapping: ActiveMapping) {
        val old = activeMappingRef.getAndSet(mapping)
        if (old != null && old != mapping) {
            unmapMappingAsync(old)
        }
    }

    /** 续租当前 UPnP 映射；失败时返回 false。 */
    fun renew(): Boolean {
        val cur = activeMappingRef.get() ?: return false
        return addMapping(cur.endpoint, cur.localIp, cur.port) != null
    }

    /** 立即清空当前活跃映射并在后台发送 `DeletePortMapping`（绝不阻塞停止或重建流程）。 */
    fun unmapAsync() {
        val cur = activeMappingRef.getAndSet(null) ?: return
        unmapMappingAsync(cur)
    }

    /** 在后台删除指定的一条映射（不触碰当前活跃映射，用于清理已过期世代的映射）。 */
    fun unmapMappingAsync(mapping: ActiveMapping) {
        thread(name = "stun-upnp-unmap", isDaemon = true) {
            runCatching {
                sendSoap(
                    endpoint = mapping.endpoint,
                    action = "DeletePortMapping",
                    body = buildDeletePortMappingSoap(mapping.endpoint.serviceType, mapping.port),
                    timeoutMs = UNMAP_HTTP_TIMEOUT_MS
                )
            }
        }
    }

    // ── SSDP 发现 ─────────────────────────────────────────────

    private fun discoverLocations(): List<String> {
        val found = LinkedHashSet<String>()
        val targets = listOf(
            "urn:schemas-upnp-org:device:InternetGatewayDevice:1",
            "urn:schemas-upnp-org:service:WANIPConnection:1",
            "urn:schemas-upnp-org:service:WANPPPConnection:1"
        )
        runCatching {
            DatagramSocket().use { sock ->
                sock.soTimeout = SSDP_READ_TIMEOUT_MS
                val group = InetAddress.getByName("239.255.255.250")
                for (st in targets) {
                    val req = (
                        "M-SEARCH * HTTP/1.1\r\n" +
                            "HOST: 239.255.255.250:1900\r\n" +
                            "MAN: \"ssdp:discover\"\r\n" +
                            "MX: 1\r\n" +
                            "ST: $st\r\n\r\n"
                        ).toByteArray(Charsets.US_ASCII)
                    sock.send(DatagramPacket(req, req.size, group, 1900))
                }
                val deadline = System.currentTimeMillis() + SSDP_TOTAL_BUDGET_MS
                val buf = ByteArray(2048)
                while (System.currentTimeMillis() < deadline && found.size < 4) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(pkt)
                    } catch (_: Throwable) {
                        break
                    }
                    val text = String(pkt.data, 0, pkt.length, Charsets.ISO_8859_1)
                    parseSsdpLocation(text)?.let { found.add(it) }
                }
            }
        }
        return found.toList()
    }

    // ── 设备 XML 解析与 SOAP 调用 ─────────────────────────────

    private fun fetchIgdEndpoint(locationUrl: String): IgdEndpoint? = runCatching {
        val conn = (URL(locationUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = HTTP_TIMEOUT_MS
            readTimeout = HTTP_TIMEOUT_MS
        }
        try {
            if (conn.responseCode !in 200..299) return null
            val xml = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            parseIgdService(xml, locationUrl)
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun addMapping(endpoint: IgdEndpoint, localIp: String, port: Int): ActiveMapping? {
        // 先尝试带 1 小时租期；部分家用路由器只允许永久租期（返回错误码 725 OnlyPermanentLeasesSupported）
        val first = sendSoap(
            endpoint = endpoint,
            action = "AddPortMapping",
            body = buildAddPortMappingSoap(endpoint.serviceType, localIp, port, DEFAULT_LEASE_SECONDS)
        )
        if (first.first in 200..299) {
            return ActiveMapping(endpoint, localIp, port, DEFAULT_LEASE_SECONDS)
        }
        if (first.second.contains("725") || first.second.contains("OnlyPermanentLeasesSupported", ignoreCase = true)) {
            val permanent = sendSoap(
                endpoint = endpoint,
                action = "AddPortMapping",
                body = buildAddPortMappingSoap(endpoint.serviceType, localIp, port, 0)
            )
            if (permanent.first in 200..299) {
                return ActiveMapping(endpoint, localIp, port, 0)
            }
        }
        return null
    }

    private fun sendSoap(
        endpoint: IgdEndpoint,
        action: String,
        body: String,
        timeoutMs: Int = HTTP_TIMEOUT_MS
    ): Pair<Int, String> =
        runCatching {
            val payload = body.toByteArray(Charsets.UTF_8)
            val conn = (URL(endpoint.controlUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
                setRequestProperty("SOAPACTION", "\"${endpoint.serviceType}#$action\"")
                setRequestProperty("Connection", "close")
                setFixedLengthStreamingMode(payload.size)
            }
            try {
                conn.outputStream.use { it.write(payload) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val resp = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                code to resp
            } finally {
                conn.disconnect()
            }
        }.getOrElse { -1 to (it.message ?: "") }

    companion object {
        private const val SSDP_READ_TIMEOUT_MS = 800
        private const val SSDP_TOTAL_BUDGET_MS = 1_500L
        private const val HTTP_TIMEOUT_MS = 2_500
        private const val UNMAP_HTTP_TIMEOUT_MS = 1_000
        private const val DEFAULT_LEASE_SECONDS = 3600

        private val SUPPORTED_SERVICES = listOf(
            "urn:schemas-upnp-org:service:WANIPConnection:2",
            "urn:schemas-upnp-org:service:WANIPConnection:1",
            "urn:schemas-upnp-org:service:WANPPPConnection:1"
        )

        /** 从 SSDP 响应报文提取 `LOCATION` URL。 */
        internal fun parseSsdpLocation(response: String): String? =
            response.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
                ?.substringAfter(':')
                ?.trim()
                ?.takeIf { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }

        /**
         * 从 IGD 设备描述 XML 中提取 `WANIPConnection` / `WANPPPConnection` 的 `controlURL`。
         * 同时兼容绝对路径、相对路径与带命名空间前缀的标签。
         */
        internal fun parseIgdService(xml: String, baseUrl: String): IgdEndpoint? {
            val serviceBlockRegex = Regex("<(?:[a-zA-Z0-9_]+:)?service\\b[^>]*>(.*?)</(?:[a-zA-Z0-9_]+:)?service>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
            val typeRegex = Regex("<(?:[a-zA-Z0-9_]+:)?serviceType\\b[^>]*>(.*?)</(?:[a-zA-Z0-9_]+:)?serviceType>", RegexOption.IGNORE_CASE)
            val ctrlRegex = Regex("<(?:[a-zA-Z0-9_]+:)?controlURL\\b[^>]*>(.*?)</(?:[a-zA-Z0-9_]+:)?controlURL>", RegexOption.IGNORE_CASE)

            val found = mutableMapOf<String, String>()
            for (match in serviceBlockRegex.findAll(xml)) {
                val block = match.groupValues[1]
                val sType = typeRegex.find(block)?.groupValues?.get(1)?.trim() ?: continue
                val ctrl = ctrlRegex.find(block)?.groupValues?.get(1)?.trim() ?: continue
                if (sType in SUPPORTED_SERVICES && ctrl.isNotEmpty()) {
                    found[sType] = ctrl
                }
            }
            for (preferred in SUPPORTED_SERVICES) {
                val rawCtrl = found[preferred] ?: continue
                val resolved = runCatching { URL(URL(baseUrl), rawCtrl).toString() }.getOrNull() ?: continue
                return IgdEndpoint(controlUrl = resolved, serviceType = preferred)
            }
            return null
        }

        internal fun buildAddPortMappingSoap(
            serviceType: String,
            localIp: String,
            port: Int,
            leaseSeconds: Int
        ): String = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:AddPortMapping xmlns:u="$serviceType">
      <NewRemoteHost></NewRemoteHost>
      <NewExternalPort>$port</NewExternalPort>
      <NewProtocol>TCP</NewProtocol>
      <NewInternalPort>$port</NewInternalPort>
      <NewInternalClient>$localIp</NewInternalClient>
      <NewEnabled>1</NewEnabled>
      <NewPortMappingDescription>Mineoxa STUN</NewPortMappingDescription>
      <NewLeaseDuration>$leaseSeconds</NewLeaseDuration>
    </u:AddPortMapping>
  </s:Body>
</s:Envelope>"""

        internal fun buildDeletePortMappingSoap(
            serviceType: String,
            port: Int
        ): String = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:DeletePortMapping xmlns:u="$serviceType">
      <NewRemoteHost></NewRemoteHost>
      <NewExternalPort>$port</NewExternalPort>
      <NewProtocol>TCP</NewProtocol>
    </u:DeletePortMapping>
  </s:Body>
</s:Envelope>"""
    }
}
