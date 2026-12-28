package com.mineserve.mobile.data

import kotlinx.serialization.Serializable
import java.util.UUID

/**
 * Web 管理面板专用的独立 STUN 直连隧道配置。
 *
 * 与网络页的游戏服 STUN 配置完全隔离：固定转发至 `127.0.0.1:${config.webAdminPort}` 且强制关闭
 * PROXY protocol v2（避免破坏 HTTP 报文），支持创建多条独立实例并发启停。
 */
@Serializable
data class WebAdminStunProfile(
    val id: String,
    val name: String,
    val keepAliveSeconds: Int = 20,
    val maxConnections: Int = 64,
    val showConnectionLog: Boolean = false,
    val stunServers: String = ""
)

data class WebAdminTunnelAddress(
    val profileId: String,
    val profileName: String,
    val kind: String, // "FRP" or "STUN"
    val address: String
)

object WebAdminStunProfiles {
    fun defaultName(existing: List<WebAdminStunProfile>): String {
        val taken = existing.map { it.name }.toSet()
        var index = 1
        while (true) {
            val candidate = "面板 STUN $index"
            if (candidate !in taken) return candidate
            index++
        }
    }

    fun create(
        existing: List<WebAdminStunProfile>,
        name: String = defaultName(existing),
        keepAliveSeconds: Int = 20,
        maxConnections: Int = 64,
        showConnectionLog: Boolean = false,
        stunServers: String = ""
    ): WebAdminStunProfile = WebAdminStunProfile(
        id = UUID.randomUUID().toString(),
        name = name.trim().ifBlank { defaultName(existing) },
        keepAliveSeconds = keepAliveSeconds.coerceIn(5, 300),
        maxConnections = maxConnections.coerceIn(4, 256),
        showConnectionLog = showConnectionLog,
        stunServers = stunServers.trim()
    )
}

fun defaultWebAdminFrpToml(panelPort: Int): String = """
    serverAddr = "你的FRP服务器地址"
    serverPort = 7000
    auth.token = "你的Token"

    [[proxies]]
    name = "minexa-web-panel"
    type = "tcp"
    localIP = "127.0.0.1"
    localPort = $panelPort
    remotePort = 18932
""".trimIndent()
