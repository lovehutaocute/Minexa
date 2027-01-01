package com.mineserve.mobile.server.tunnel

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * 独立的 HTTP/1.1 Keep-Alive 保活目标。
 *
 * 借鉴 Natter 的核心机制：**将 NAT 映射保活与 STUN 服务器解耦**。
 * 公开 STUN 服务器大多不支持长期保持 TCP 长连接（常在一次应答后即 RST），
 * 反复重连同一 STUN 节点极易触发四元组 TIME_WAIT（`EADDRNOTAVAIL`）进而丢掉本地端口。
 *
 * 而全锥形 NAT（NAT1）的映射只看本地 `(IP, 端口 P)`：只要从同一本地端口 P 向任意
 * 高可用 HTTP/1.1 服务发轻量 `HEAD` 心跳，就能持续刷新 NAT 映射老化计时器；
 * 即使某台目标主动关闭连接，切换到**下一台不同 IP 的保活目标**即可彻底避开四元组
 * TIME_WAIT 冲突，极大提升端口不变概率与稳定性。
 */
data class HttpKeepAliveTarget(
    val host: String,
    val port: Int = 80,
    val path: String = "/"
) {
    override fun toString(): String = if (port == 80) host else "$host:$port"
}

/**
 * 绑定在指定本地端口 P 上的 HTTP/1.1 长连接保活会话。
 */
internal class StunHttpKeepAlive(
    private val localPort: Int,
    private val targets: List<HttpKeepAliveTarget> = DEFAULT_TARGETS,
    private val connectTimeoutMs: Int = 4_000,
    private val readTimeoutMs: Int = 5_000
) {
    companion object {
        /**
         * 多区域高可用 HTTP/1.1 Keep-Alive 目标池（全部实测支持连续 `HEAD` + `Connection: keep-alive`）。
         * 覆盖国内直连与海外 Anycast，断线时轮换下一台避免四元组 TIME_WAIT。
         */
        val DEFAULT_TARGETS = listOf(
            HttpKeepAliveTarget("captive.apple.com", 80, "/hotspot-detect.html"),
            HttpKeepAliveTarget("connect.rom.miui.com", 80, "/generate_204"),
            HttpKeepAliveTarget("www.baidu.com", 80, "/"),
            HttpKeepAliveTarget("cp.cloudflare.com", 80, "/generate_204"),
            HttpKeepAliveTarget("connectivitycheck.gstatic.com", 80, "/generate_204")
        )

        /** 最大响应头体积，防止异常响应占内存。 */
        private const val MAX_HEADER_BYTES = 8192

        /** 构造轻量 `HEAD` 保活报文（无响应体、仅约 110 字节）。 */
        internal fun buildHeadRequest(target: HttpKeepAliveTarget): ByteArray =
            (
                "HEAD ${target.path} HTTP/1.1\r\n" +
                    "Host: ${target.host}\r\n" +
                    "User-Agent: Mineoxa-STUN/1.0\r\n" +
                    "Accept: */*\r\n" +
                    "Connection: keep-alive\r\n\r\n"
                ).toByteArray(Charsets.US_ASCII)

        /**
         * 判断 HTTP 响应头是否要求关闭连接（`Connection: close`，或 HTTP/1.0 未显式声明 keep-alive）。
         * 若对端明确要求关闭，调用方下次脉冲前会主动切到下一台目标，不等到写失败。
         */
        internal fun serverWantsClose(headerText: String): Boolean {
            val lines = headerText.lineSequence().toList()
            val statusLine = lines.firstOrNull().orEmpty()
            val isHttp10 = statusLine.startsWith("HTTP/1.0", ignoreCase = true)
            var sawKeepAlive = false
            for (line in lines.drop(1)) {
                val colon = line.indexOf(':')
                if (colon <= 0) continue
                if (line.substring(0, colon).trim().equals("Connection", ignoreCase = true)) {
                    val value = line.substring(colon + 1).lowercase()
                    if (value.contains("close")) return true
                    if (value.contains("keep-alive")) sawKeepAlive = true
                }
            }
            return isHttp10 && !sawKeepAlive
        }
    }

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var currentTargetIndex: Int = -1

    @Volatile
    var currentTarget: HttpKeepAliveTarget? = null
        private set

    @Volatile
    var localHostAddress: String = ""
        private set

    /** 最近一次 [connectNext] 是否因为本地端口绑定冲突（`EADDRINUSE` / `EADDRNOTAVAIL`）失败。 */
    @Volatile
    var lastConnectHadBindConflict: Boolean = false
        private set

    val isConnected: Boolean
        get() = socket?.let { !it.isClosed && it.isConnected } == true

    /**
     * 尝试从当前偏移轮换连接目标池中的一台主机（**强制绑定在 [localPort]**）。
     *
     * @return 成功连接的目标；全部目标失败时返回 null。
     */
    fun connectNext(): HttpKeepAliveTarget? {
        closeSocketOnly()
        lastConnectHadBindConflict = false
        if (targets.isEmpty()) return null
        val count = targets.size
        val start = if (currentTargetIndex < 0) 0 else (currentTargetIndex + 1) % count
        var sawBindConflict = false
        for (i in 0 until count) {
            val idx = (start + i) % count
            val target = targets[idx]
            val result = tryOpen(target)
            if (result.socket != null) {
                socket = result.socket
                currentTargetIndex = idx
                currentTarget = target
                localHostAddress = result.socket.localAddress?.hostAddress.orEmpty()
                lastConnectHadBindConflict = false
                return target
            }
            if (result.bindConflict) sawBindConflict = true
        }
        lastConnectHadBindConflict = sawBindConflict
        currentTarget = null
        return null
    }

    /**
     * 发送一次轻量 `HEAD` 心跳并读取完整 HTTP 响应头。
     *
     * @return `true` 表示成功刷新 NAT 映射（且连接仍可继续复用）；
     *   `false` 表示对端已关闭或响应异常，调用方需要重连到下一个目标。
     */
    @Throws(IOException::class)
    fun pulse(): Boolean {
        val sock = socket ?: throw IOException("HTTP 保活连接未建立")
        val target = currentTarget ?: throw IOException("HTTP 保活目标为空")
        if (sock.isClosed || !sock.isConnected) throw IOException("HTTP 保活连接已关闭")

        sock.soTimeout = readTimeoutMs
        val out = sock.getOutputStream()
        out.write(buildHeadRequest(target))
        out.flush()

        val headerText = readHttpResponseHeader(sock)
        if (!headerText.startsWith("HTTP/")) {
            throw IOException("保活目标返回非 HTTP 响应")
        }
        if (serverWantsClose(headerText)) {
            closeSocketOnly()
            return false
        }
        return true
    }

    fun close() {
        closeSocketOnly()
        currentTarget = null
    }

    private fun closeSocketOnly() {
        val old = socket
        socket = null
        runCatching { old?.close() }
    }

    private data class OpenResult(val socket: Socket?, val bindConflict: Boolean = false)

    private fun tryOpen(target: HttpKeepAliveTarget): OpenResult {
        val s = Socket()
        var boundOk = false
        return try {
            s.tcpNoDelay = true
            runCatching { s.keepAlive = true }
            StunSocketOptions.enableReuse(s)
            s.bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), localPort))
            if (s.localPort != localPort) {
                runCatching { s.close() }
                return OpenResult(null, bindConflict = true)
            }
            boundOk = true
            val remoteIp = StunClient.resolveIpv4(target.host)
            s.connect(InetSocketAddress(remoteIp, target.port), connectTimeoutMs)
            StunSocketOptions.enableReuse(s)
            OpenResult(s)
        } catch (e: Throwable) {
            runCatching { s.close() }
            val isBindErr = !boundOk || (e is Exception && StunTcpSession.isPortUnavailable(e))
            if (!isBindErr) {
                StunClient.invalidateDns(target.host)
            }
            OpenResult(null, bindConflict = isBindErr)
        }
    }

    private fun readHttpResponseHeader(sock: Socket): String {
        val input = sock.getInputStream()
        val buf = ByteArray(MAX_HEADER_BYTES)
        var len = 0
        var complete = false
        while (len < MAX_HEADER_BYTES) {
            val b = input.read()
            if (b < 0) {
                throw IOException("保活服务器主动关闭连接")
            }
            buf[len++] = b.toByte()
            if (len >= 4 &&
                buf[len - 4] == '\r'.code.toByte() &&
                buf[len - 3] == '\n'.code.toByte() &&
                buf[len - 2] == '\r'.code.toByte() &&
                buf[len - 1] == '\n'.code.toByte()
            ) {
                complete = true
                break
            }
        }
        if (!complete) {
            throw IOException("保活服务器响应头超长或未结束")
        }
        return String(buf, 0, len, Charsets.ISO_8859_1)
    }
}
