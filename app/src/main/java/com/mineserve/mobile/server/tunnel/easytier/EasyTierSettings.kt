package com.mineserve.mobile.server.tunnel.easytier

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.absoluteValue

/**
 * 一次 EasyTier 组网的完整参数。
 *
 * 全部字段都由 App 生成或用户填写，**不含设备相关状态** —— 这样 [toToml] 是纯函数，
 * 可以在单测里直接断言生成的 TOML，而不必起进程或真机。
 */
data class EasyTierSettings(
    val instanceName: String = "minexa",
    val hostname: String = "minexa",
    val virtualIp: String,
    val networkName: String,
    val networkSecret: String,
    val serverPort: Int = 25565,
    val peers: List<String> = DEFAULT_PEERS
) {
    /**
     * 生成本机（房主端）EasyTier 的 TOML 配置。
     *
     * 三处真机约束：
     * 1. `no_tun = true` —— 由 VpnService 建 TUN 并通过 `setTunFd` 交给 core；
     * 2. `ipv4` 不带 `/24` —— 掩码交给 `VpnService.Builder.addAddress(ip, 24)`；
     * 3. `bind_addr` 使用独立转发端口 [forwardPort]（默认 25566），避免与 MC 服务端冲突。
     */
    fun toToml(): String = buildString {
        appendLine("instance_name = \"${tomlEscape(instanceName)}\"")
        appendLine("hostname = \"${tomlEscape(hostname)}\"")
        appendLine("ipv4 = \"${tomlEscape(virtualIp)}\"")
        appendLine()
        appendLine(
            "network_identity = { network_name = \"${tomlEscape(networkName)}\", " +
                "network_secret = \"${tomlEscape(networkSecret)}\" }"
        )
        appendLine()
        peers.filter { it.isNotBlank() }.forEach { peer ->
            appendLine("[[peer]]")
            appendLine("uri = \"${tomlEscape(peer.trim())}\"")
        }
        appendLine()
        appendLine("[[port_forward]]")
        appendLine("bind_addr = \"0.0.0.0:$forwardPort\"")
        appendLine("dst_addr = \"127.0.0.1:$serverPort\"")
        appendLine("proto = \"tcp\"")
        appendLine()
        appendLine("[flags]")
        appendLine("no_tun = true")
    }

    /** 玩家实际要连的转发端口。 */
    val forwardPort: Int get() = forwardPortFor(serverPort)

    /** VpnService 需要的地址/掩码长度。 */
    val tunPrefixLength: Int get() = 24

    companion object {
        /** 默认引荐节点（社区可用公共节点）。 */
        const val DEFAULT_PUBLIC_PEER = "tcp://et.gbc.moe:11010"

        /** 备用引荐节点。只用来提高「第一次相遇」的成功率。 */
        val FALLBACK_PUBLIC_PEERS = listOf(
            "tcp://easytier.weiai.org.cn:11010",
            "tcp://boi.de5.net:11010"
        )

        /** 默认 peer 列表：主节点 + 备用。 */
        val DEFAULT_PEERS: List<String> = listOf(DEFAULT_PUBLIC_PEER) + FALLBACK_PUBLIC_PEERS

        const val FORWARD_PORT = 25566

        /** URL Scheme 前缀（兼容支持 `easytier://` 导入的客户端）。 */
        const val SHARE_URI_PREFIX = "easytier://config-import?data="

        fun forwardPortFor(serverPort: Int): Int =
            if (serverPort == FORWARD_PORT) FORWARD_PORT + 1 else FORWARD_PORT

        /** 玩家地址：`虚拟IP:转发端口`。 */
        fun playerAddress(virtualIp: String, serverPort: Int): String {
            if (virtualIp.isBlank()) return ""
            return "$virtualIp:${forwardPortFor(serverPort)}"
        }

        /** 生成 32 位十六进制网络密钥。 */
        fun generateSecret(random: kotlin.random.Random = kotlin.random.Random.Default): String =
            (1..32).map { "0123456789abcdef"[random.nextInt(16)] }.joinToString("")

        /** 按网络名稳定派生本机虚拟 IP（落在 EasyTier DHCP 默认网段 `10.126.126.0/24`）。 */
        fun deriveVirtualIp(networkName: String): String {
            var hash = 0
            networkName.forEach { hash = hash * 31 + it.code }
            val last = 20 + (hash.absoluteValue % 200)
            return "10.126.126.$last"
        }

        /**
         * 生成**给玩家扫码/导入加入**的标准 EasyTier TOML 配置。
         *
         * 兼容全部主流 EasyTier GUI：
         * - **EasyTier-EUI**（手机/桌面/NAS）：扫码新增 / 剪贴板导入直接调用 `parse_toml` 解析本格式；
         * - **官方 easytier-gui**（v2.x Tauri）：「导入配置 (.toml)」或「作为文件编辑」粘贴直接调用
         *   `TomlConfigLoader::new_from_str` 解析本格式；
         * - **easytier-core**：可直接 `-c config.toml` 启动。
         *
         * 关键约束（与房主端 [toToml] 的区别）：
         * - 使用 `dhcp = true`（不写房主的静态 `ipv4`，避免与房主 IP 冲突，且自动落入同一 `10.126.126.0/24` 网段）；
         * - 不写 `no_tun = true`（玩家端 GUI 需正常创建虚拟网卡）；
         * - 不写 `[[port_forward]]`（端口转发只在房主端运行）；
         * - 携带与房主端完全一致的 `[[peer]]` 列表，确保玩家无需手填节点就能立刻与房主相遇。
         */
        fun toPlayerJoinToml(
            networkName: String,
            networkSecret: String,
            peers: List<String> = DEFAULT_PEERS
        ): String {
            val cleanName = networkName.trim()
            if (cleanName.isBlank()) return ""
            val cleanSecret = networkSecret.trim()
            val cleanPeers = peers.map { it.trim() }.filter { it.isNotBlank() }.distinct()
            return buildString {
                appendLine("dhcp = true")
                appendLine()
                appendLine("[network_identity]")
                appendLine("network_name = \"${tomlEscape(cleanName)}\"")
                appendLine("network_secret = \"${tomlEscape(cleanSecret)}\"")
                if (cleanPeers.isNotEmpty()) {
                    appendLine()
                    cleanPeers.forEach { peer ->
                        appendLine("[[peer]]")
                        appendLine("uri = \"${tomlEscape(peer)}\"")
                    }
                }
            }.trimEnd() + "\n"
        }

        /**
         * 生成 `easytier://config-import?data=<Base64(Gzip(TOML))>` 协议链接。
         *
         * 供支持 EasyTier URL Scheme（社区 Issue #1352 规范）的客户端一键扫码或深链导入。
         */
        fun toShareUri(
            networkName: String,
            networkSecret: String,
            peers: List<String> = DEFAULT_PEERS
        ): String {
            val toml = toPlayerJoinToml(networkName, networkSecret, peers)
            if (toml.isBlank()) return ""
            val gzipBytes = ByteArrayOutputStream().use { baos ->
                GZIPOutputStream(baos).use { gz ->
                    gz.write(toml.toByteArray(Charsets.UTF_8))
                }
                baos.toByteArray()
            }
            val b64 = Base64.getEncoder().encodeToString(gzipBytes)
            val encoded = URLEncoder.encode(b64, Charsets.UTF_8.name())
            return "$SHARE_URI_PREFIX$encoded"
        }

        /** 解码 [toShareUri] 生成的链接回原始 TOML（用于校验与单测）。 */
        internal fun decodeShareUri(uri: String): String? {
            if (!uri.startsWith(SHARE_URI_PREFIX)) return null
            return runCatching {
                val rawParam = uri.removePrefix(SHARE_URI_PREFIX).substringBefore('&')
                val b64 = URLDecoder.decode(rawParam, Charsets.UTF_8.name())
                val compressed = Base64.getDecoder().decode(b64)
                GZIPInputStream(ByteArrayInputStream(compressed)).use { gz ->
                    gz.readBytes().toString(Charsets.UTF_8)
                }
            }.getOrNull()
        }

        /** 为导出的 `.toml` 配置文件生成安全的文件名。 */
        fun shareFileName(networkName: String): String {
            val sanitized = networkName.trim()
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .trim('_', '.')
                .take(40)
                .trimEnd('_', '.')
            return if (sanitized.isBlank()) "minexa-easytier.toml" else "$sanitized.toml"
        }

        /** 转义 TOML 基本字符串中的反斜杠、双引号及控制字符，防止配置语法破坏。 */
        internal fun tomlEscape(value: String): String = buildString(value.length) {
            for (ch in value) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\r', '\n', '\t' -> append(' ')
                    else -> if (ch.code >= 0x20) append(ch)
                }
            }
        }
    }
}
