package com.mineserve.mobile.server.tunnel

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.StandardSocketOptions
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * STUN（RFC 5389）over TCP 的实现，用于 NAT1（全锥形 NAT）打洞。
 *
 * 与常见的 STUN over UDP 不同，这里刻意走 **TCP**：隧道要接受的是 TCP 入站
 * 连接（Minecraft Java 版），只有用 TCP 向 STUN 服务器发起探测，NAT 才会为
 * 「本地 TCP 端口 P」建立映射，随后外部才能经由该映射连回本机的监听端口。
 */
object StunClient {

    /** STUN 默认端口。 */
    const val DEFAULT_PORT = 3478

    /**
     * 内置的纯 STUN 服务器列表（均经实网验证支持 **TCP** 3478）。
     *
     * 顺序即默认尝试顺序。刻意不放 TURN 服务器（`turn.*` / `global.turn.*`），
     * 以便在退化到 STUN 长连接保活模式时尽量减少被对端单方面掐断的概率。
     */
    val DEFAULT_SERVERS = listOf(
        "fwa.lifesizecloud.com",
        "stun.radiojar.com",
        "stun.freeswitch.org",
        "stun.nextcloud.com",
        "stun.sonetel.com",
        "stun.voip.blackberry.com",
        "stun.fitauto.ru",
        "stun.telnyx.com",
        "stun.hot-chilli.net"
    )

    /**
     * 仅用于**一次性地址探测**的高可用补充节点（含国内低延迟 80 端口与 Anycast 节点）。
     *
     * 为什么与 [DEFAULT_SERVERS] 分开：
     * - 校园网/企业网/部分宽带会封锁 TCP 3478，但放行 TCP 80；`turn.cloud-rtc.com:80`
     *   在国内实测 ~70ms 且走 80 端口，可显著提升首轮探测成功率与速度。
     * - TURN 节点不适合当长连接保活对端，但如今 NAT 保活已解耦给独立 HTTP Keep-Alive
     *   （[StunHttpKeepAlive]），探测只做「一问一答」即可关闭，TURN 节点的短连接特性
     *   不再影响稳定性或端口保持。
     */
    val EXTRA_PROBE_SERVERS = listOf(
        "turn.cloud-rtc.com:80",
        "turn.cloudflare.com",
        "global.turn.twilio.com"
    )

    /** 默认探测全集：纯 STUN + 80 端口/Anycast 补充节点，去重保序。 */
    fun defaultProbeServers(): List<StunServer> =
        (DEFAULT_SERVERS + EXTRA_PROBE_SERVERS).mapNotNull { parseServer(it) }.distinct()

    /** 纯 STUN 列表（退化为 STUN 保活时优先选用）。 */
    fun defaultPureStunServers(): List<StunServer> =
        DEFAULT_SERVERS.mapNotNull { parseServer(it) }.distinct()

    private const val MAX_BUFFER = 8192
    internal const val HEADER_SIZE = 20
    internal val MAGIC_COOKIE: ByteArray = byteArrayOf(0x21, 0x12, 0xA4.toByte(), 0x42)

    // ── 轻量 DNS 缓存（避免重连时因 DNS 瞬时抖动丢掉本地端口） ──

    private data class CachedDns(val address: InetAddress, val expiresAt: Long)

    private const val DNS_CACHE_TTL_MS = 5 * 60 * 1000L
    private val dnsCache = ConcurrentHashMap<String, CachedDns>()

    /**
     * 解析服务器 IPv4 地址（优先取 IPv4，带 5 分钟缓存）。
     *
     * STUN 直连绑定的是 IPv4 映射，若域名同时有 A 和 AAAA 记录，`InetSocketAddress(host, port)`
     * 在双栈网络下可能连上 IPv6，导致 STUN 返回 IPv6 映射（被本实现忽略）而白白失败。
     * 显式筛选 [Inet4Address] 可直接提升双栈（5G / 家庭 IPv6）环境下的探测成功率。
     */
    internal fun resolveIpv4(host: String): InetAddress {
        val now = System.currentTimeMillis()
        dnsCache[host]?.let { cached ->
            if (cached.expiresAt > now) return cached.address
        }
        val all = InetAddress.getAllByName(host)
        val ipv4 = all.firstOrNull { it is Inet4Address } ?: all.first()
        dnsCache[host] = CachedDns(ipv4, now + DNS_CACHE_TTL_MS)
        return ipv4
    }

    /** 连接失败时失效对应域名的 DNS 缓存，防止连到已迁移的旧 IP。 */
    internal fun invalidateDns(host: String) {
        dnsCache.remove(host)
    }

    /**
     * 解析一行服务器配置：接受 `host`、`host:port`，以及带 `stun://` 前缀的写法。
     *
     * 返回 null 表示这一行无法使用（空行、端口非法、端口越界），调用方应跳过而不是报错——
     * 用户手写的服务器列表里混进个别错行，不该让整条隧道起不来。
     */
    fun parseServer(line: String): StunServer? {
        val trimmed = line.trim()
            .removePrefix("stun://")
            .removePrefix("turn://")
            .trim()
            .trimEnd('/')
        if (trimmed.isEmpty()) return null
        val host: String
        val port: Int
        if (trimmed.contains(':')) {
            val idx = trimmed.lastIndexOf(':')
            host = trimmed.substring(0, idx).trim()
            val portText = trimmed.substring(idx + 1).trim()
            port = portText.toIntOrNull() ?: return null
            if (port !in 1..65535) return null
        } else {
            host = trimmed
            port = DEFAULT_PORT
        }
        if (host.isEmpty()) return null
        return StunServer(host, port)
    }

    /** 从整段文本解析服务器列表（每行一条），自动去重、保序。 */
    fun parseServers(text: String): List<StunServer> =
        text.lineSequence()
            .mapNotNull { parseServer(it) }
            .distinct()
            .toList()
}

/**
 * STUN / KeepAlive / 监听套接字共用的端口复用选项工具。
 *
 * ## 为什么必须同时尽力启用 `SO_REUSEADDR` 和 `SO_REUSEPORT`
 *
 * Linux 内核在 `inet_csk_bind_conflict` 中规定：
 * - 若同一本地端口 P 上已经存在 `TCP_LISTEN` 套接字，新的出站套接字要 `bind(P)`，
 *   **必须双方都带有 `SO_REUSEPORT`** 才能放行（仅有 `SO_REUSEADDR` 会报 `EADDRINUSE`）。
 * - 双方都启用 `SO_REUSEPORT` 后（Android 13+ / Linux），保活重连和周期 STUN 复检
 *   可以**完全不关闭监听套接字**直接复用本地端口 P —— 零入站断窗、零踢人、端口不变概率拉满。
 * - 在 Android 8–12（API 26–32）或 Windows JVM 上 `StandardSocketOptions.SO_REUSEPORT`
 *   不可用，本工具会静默回退到 `SO_REUSEADDR` 并返回 `false`，由上层走兼容路径。
 */
internal object StunSocketOptions {

    /**
     * 判断当前运行环境是否支持 `java.net.Socket#setOption`（JDK 9+ JVM 或 Android 13+ / API 33+）。
     *
     * 在本地 JVM 单测里 `Build.VERSION.SDK_INT` 为 0（android.jar stub 常量），因此
     * `SDK_INT == 0` 视为桌面 JVM，可以调用 `setOption`；在 Android 真机上仅 API >= 33 调用。
     */
    private fun supportsJavaNetSetOption(): Boolean {
        val sdk = try {
            android.os.Build.VERSION.SDK_INT
        } catch (_: Throwable) {
            0
        }
        return sdk == 0 || sdk >= android.os.Build.VERSION_CODES.TIRAMISU
    }

    /** 给普通出站 [Socket] 设置 `SO_REUSEADDR` 并尽力启用 `SO_REUSEPORT`。返回是否启用了 `SO_REUSEPORT`。 */
    @android.annotation.SuppressLint("NewApi")
    fun enableReuse(socket: Socket): Boolean {
        runCatching { socket.reuseAddress = true }
        if (!supportsJavaNetSetOption()) return false
        runCatching { socket.setOption(StandardSocketOptions.SO_REUSEADDR, true) }
        return try {
            socket.setOption(StandardSocketOptions.SO_REUSEPORT, true)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** 给监听 [ServerSocket] 设置 `SO_REUSEADDR` 并尽力启用 `SO_REUSEPORT`。返回是否启用了 `SO_REUSEPORT`。 */
    @android.annotation.SuppressLint("NewApi")
    fun enableReuse(serverSocket: ServerSocket): Boolean {
        runCatching { serverSocket.reuseAddress = true }
        if (!supportsJavaNetSetOption()) return false
        runCatching { serverSocket.setOption(StandardSocketOptions.SO_REUSEADDR, true) }
        return try {
            serverSocket.setOption(StandardSocketOptions.SO_REUSEPORT, true)
            true
        } catch (_: Throwable) {
            false
        }
    }
}

/** 一台 STUN 服务器。 */
data class StunServer(val host: String, val port: Int = StunClient.DEFAULT_PORT) {
    override fun toString(): String = if (port == StunClient.DEFAULT_PORT) host else "$host:$port"
}

/** STUN 返回的公网映射地址（本机某个本地端口在 NAT 外侧的样子）。 */
data class StunMappedAddress(val host: String, val port: Int) {
    override fun toString(): String = "$host:$port"
}

/** STUN 协议层面的错误（超时、响应不合法、服务器返回 ERROR-CODE 等）。 */
class StunException(message: String) : IOException(message)

/**
 * 与单台 STUN 服务器之间的一条 TCP 会话。
 *
 * 既可以用于一次性探测（获取 `(localAddress, localPort)` 与公网映射后立刻关闭，
 * 把保活交给独立的 [StunHttpKeepAlive]），也可以在不支持 HTTP 保活的环境下退化为
 * STUN 长连接保活会话。
 *
 * 所有阻塞 IO 都在调用方指定的线程上执行，本类自身不创建额外业务线程（仅一条守护读线程）。
 */
class StunTcpSession private constructor(
    private val socket: Socket,
    /** 服务器标识，仅用于日志。 */
    val server: String,
    /**
     * 想要复用旧本地端口却没占到时，内核给出的原因。
     *
     * `null` = 没尝试复用，或复用成功。
     */
    val bindNote: String? = null,
    /** 本连接是否成功启用了 `SO_REUSEPORT`。 */
    val reusePortEnabled: Boolean = false
) {

    companion object {
        /** 单条 STUN 消息不会很大，超出上限说明对端不是 STUN 服务器。 */
        private const val MAX_READ_BUFFER = 8192

        /**
         * 建立会话：向 STUN 服务器发起 TCP 连接，并完成 `SO_REUSEADDR` / `SO_REUSEPORT` 准备。
         *
         * @param reuseLocalPort 指定时先 `bind` 到该本地端口再 `connect`，用于保住公网端口不变或
         *   对多台 STUN 服务器做同端口 NAT 类型交叉验证。
         * @param allowRandomFallback 当 [reuseLocalPort] 无法抢占时是否回退到内核随机端口。
         *   多服务器轮换保端口场景传 `false`（换下一台服务器继续保旧端口，而不是过早退回随机端口）。
         */
        fun connect(
            server: StunServer,
            connectTimeoutMs: Int = 5000,
            reuseLocalPort: Int? = null,
            allowRandomFallback: Boolean = true
        ): StunTcpSession {
            if (reuseLocalPort != null) {
                var lastReason: String? = null
                for (attempt in 0 until portReuseAttempts) {
                    val reused = try {
                        openSession(server, connectTimeoutMs, reuseLocalPort)
                    } catch (e: Exception) {
                        if (!isPortUnavailable(e)) {
                            StunClient.invalidateDns(server.host)
                            throw StunException(e.message ?: e.toString())
                        }
                        lastReason = e.message ?: "端口暂不可用"
                        if (attempt < portReuseAttempts - 1) {
                            runCatching { Thread.sleep(portReuseBackoffMs[attempt].toLong()) }
                        }
                        continue
                    }
                    if (reused.localPort == reuseLocalPort) return reused
                    lastReason = reused.bindNote ?: "内核未分配该端口"
                    reused.close()
                    if (attempt < portReuseAttempts - 1) {
                        runCatching { Thread.sleep(portReuseBackoffMs[attempt].toLong()) }
                    }
                }
                if (!allowRandomFallback) {
                    throw StunException("无法复用本地端口 $reuseLocalPort（${lastReason ?: "端口暂不可用"}）")
                }
                return try {
                    openSession(server, connectTimeoutMs, null, lastReason)
                } catch (e: Exception) {
                    StunClient.invalidateDns(server.host)
                    throw StunException(e.message ?: e.toString())
                }
            }
            return try {
                openSession(server, connectTimeoutMs, null)
            } catch (e: Exception) {
                StunClient.invalidateDns(server.host)
                throw StunException(e.message ?: e.toString())
            }
        }

        /** 建立一条会话：可选先占住 [localPort]，随后 connect 并启动读线程。 */
        private fun openSession(
            server: StunServer,
            connectTimeoutMs: Int,
            localPort: Int?,
            bindFailure: String? = null
        ): StunTcpSession {
            val socket = Socket()
            var bindNote = bindFailure
            var reusePort = false
            try {
                socket.tcpNoDelay = true
                runCatching { socket.keepAlive = true }
                // 必须在 bind / connect 之前设置 SO_REUSEADDR + SO_REUSEPORT
                reusePort = StunSocketOptions.enableReuse(socket)
                if (localPort != null) {
                    // 绑定失败直接抛出（由上层 connect() 决定短重试或回退随机端口），
                    // 避免绑定失败后还对远端 STUN 服务器发起无意义的随机端口连接。
                    socket.bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), localPort))
                }
                val remoteIp = StunClient.resolveIpv4(server.host)
                socket.connect(InetSocketAddress(remoteIp, server.port), connectTimeoutMs)
                // 连接后再补设一次，保证底层 fd 在所有 Android 版本上均带有复用标志
                if (!reusePort) {
                    reusePort = StunSocketOptions.enableReuse(socket)
                } else {
                    StunSocketOptions.enableReuse(socket)
                }
            } catch (e: Exception) {
                runCatching { socket.close() }
                throw e
            }
            val session = StunTcpSession(socket, server.toString(), bindNote, reusePort)
            session.startReader()
            return session
        }

        /** 判断异常是否属于「本地端口暂时拿不到」（值得在固定端口上短重试）。 */
        internal fun isPortUnavailable(e: Exception): Boolean {
            if (e is java.net.BindException) return true
            val msg = (e.message ?: "").lowercase()
            return msg.contains("cannot assign requested address") ||
                msg.contains("address already in use") ||
                msg.contains("bind failed") ||
                msg.contains("eaddrnotavail") ||
                msg.contains("eaddrinuse")
        }

        /** 占用旧端口的重试次数与间隔（毫秒）：端口残留通常只有几十毫秒。 */
        private const val portReuseAttempts = 4
        private val portReuseBackoffMs = intArrayOf(40, 120, 300)
    }

    /** 本地端口 —— NAT 映射的内侧端点，隧道监听套接字要绑定的就是它。 */
    val localPort: Int get() = socket.localPort

    /** 本地出站 IP（如 Wi-Fi 局域网 IP），供 UPnP 映射与网络切换检测使用。 */
    val localHostAddress: String get() = socket.localAddress?.hostAddress.orEmpty()

    private val pending = ConcurrentHashMap<String, PendingTxn>()
    private val alive = AtomicBoolean(true)

    /** 连接断开（正常关闭或出错）时被计数到 0。 */
    private val closedLatch = CountDownLatch(1)

    @Volatile
    private var closeReason: String? = null

    val isClosed: Boolean get() = !alive.get()

    /** 阻塞等待连接断开，返回断开原因；[timeoutMs] 为 0 表示无限等待。 */
    fun awaitClosed(timeoutMs: Long): String? {
        if (timeoutMs <= 0) closedLatch.await() else closedLatch.await(timeoutMs, TimeUnit.MILLISECONDS)
        return closeReason
    }

    private class PendingTxn(val latch: CountDownLatch = CountDownLatch(1)) {
        @Volatile var result: StunMappedAddress? = null
        @Volatile var error: String? = null
    }

    // ── 读线程 ────────────────────────────────────────────────

    private fun startReader() {
        val thread = Thread({ readLoop() }, "stun-reader")
        thread.isDaemon = true
        thread.setUncaughtExceptionHandler { _, e ->
            shutdown("探测连接读线程异常：${e.message}")
        }
        thread.start()
    }

    private fun readLoop() {
        val chunk = ByteArray(4096)
        val pendingBytes = java.io.ByteArrayOutputStream()
        try {
            val input: InputStream = socket.getInputStream()
            while (true) {
                val read = input.read(chunk)
                if (read < 0) {
                    shutdown("探测连接已被对端关闭")
                    return
                }
                pendingBytes.write(chunk, 0, read)
                val data = pendingBytes.toByteArray()

                var offset = 0
                while (data.size - offset >= StunClient.HEADER_SIZE) {
                    val payloadLength = ((data[offset + 2].toInt() and 0xFF) shl 8) or
                        (data[offset + 3].toInt() and 0xFF)
                    if (payloadLength > MAX_READ_BUFFER) {
                        shutdown("响应长度异常（$payloadLength 字节，非 STUN 服务器？）")
                        return
                    }
                    val total = StunClient.HEADER_SIZE + payloadLength
                    if (data.size - offset < total) break
                    handleMessage(data, offset, total)
                    offset += total
                }

                pendingBytes.reset()
                if (offset < data.size) {
                    pendingBytes.write(data, offset, data.size - offset)
                }
                if (pendingBytes.size() > MAX_READ_BUFFER) {
                    shutdown("响应数据异常（非 STUN 服务器？）")
                    return
                }
            }
        } catch (e: Throwable) {
            shutdown("探测连接出错：${e.message}")
        }
    }

    private fun handleMessage(buffer: ByteArray, start: Int, length: Int) {
        if (length < StunClient.HEADER_SIZE || start + StunClient.HEADER_SIZE > buffer.size) return
        val cookie = StunClient.MAGIC_COOKIE
        if (buffer[start + 4] != cookie[0] ||
            buffer[start + 5] != cookie[1] ||
            buffer[start + 6] != cookie[2] ||
            buffer[start + 7] != cookie[3]
        ) return

        val type = ((buffer[start].toInt() and 0xFF) shl 8) or (buffer[start + 1].toInt() and 0xFF)
        val txId = ByteArray(12)
        System.arraycopy(buffer, start + 8, txId, 0, 12)
        val txn = pending.remove(hex(txId)) ?: return

        when (type) {
            0x0111 -> {
                txn.error = "STUN 服务器返回错误：${parseErrorCode(buffer, start, length) ?: "未知"}"
                txn.latch.countDown()
            }
            0x0101 -> {
                val mapped = parseMappedAddress(buffer, start, length)
                if (mapped == null) {
                    txn.error = "响应中没有可用的映射地址"
                } else {
                    txn.result = mapped
                }
                txn.latch.countDown()
            }
            else -> {
                txn.error = "非预期的 STUN 响应类型 0x${type.toString(16)}"
                txn.latch.countDown()
            }
        }
    }

    // ── 事务 ──────────────────────────────────────────────────

    @Throws(StunException::class)
    fun requestMapping(timeoutMs: Int = 5000): StunMappedAddress {
        if (isClosed) throw StunException("探测连接已关闭")
        val txId = ByteArray(12).also { StunClient.secureRandom().nextBytes(it) }
        val key = hex(txId)
        val txn = PendingTxn()
        pending[key] = txn
        try {
            val out: OutputStream = socket.getOutputStream()
            out.write(buildBindingRequest(txId))
            out.flush()
        } catch (e: Exception) {
            pending.remove(key)
            throw StunException("发送 Binding 请求失败：${e.message}")
        }
        val ok = try {
            txn.latch.await(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
        pending.remove(key)
        if (!ok) throw StunException("等待 STUN 响应超时")
        txn.error?.let { throw StunException(it) }
        return txn.result ?: throw StunException("响应中没有可用的映射地址")
    }

    fun close() {
        shutdown(null)
        runCatching { socket.close() }
    }

    private fun shutdown(reason: String?) {
        if (!alive.compareAndSet(true, false)) return
        closeReason = reason ?: "探测连接已关闭"
        pending.values.forEach { txn ->
            if (txn.error == null && txn.result == null) txn.error = closeReason
            txn.latch.countDown()
        }
        pending.clear()
        closedLatch.countDown()
        runCatching { socket.close() }
    }

    private fun hex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) sb.append(String.format("%02x", b))
        return sb.toString()
    }
}

// ── 报文编解码（模块内可见，便于 JVM 单测做字节级断言） ────────

/** Binding Request：类型 0x0001、长度 0、magic cookie、12 字节事务 ID。 */
internal fun buildBindingRequest(txId: ByteArray): ByteArray {
    val message = ByteArray(20)
    message[0] = 0x00
    message[1] = 0x01
    message[2] = 0x00
    message[3] = 0x00
    message[4] = 0x21
    message[5] = 0x12
    message[6] = 0xA4.toByte()
    message[7] = 0x42
    System.arraycopy(txId, 0, message, 8, 12)
    return message
}

/**
 * 遍历属性，优先取 XOR-MAPPED-ADDRESS（0x0020），回退 MAPPED-ADDRESS（0x0001）。
 * 只接受 IPv4（family = 0x01）。
 */
internal fun parseMappedAddress(buffer: ByteArray, start: Int, length: Int): StunMappedAddress? {
    val payloadLength = ((buffer[start + 2].toInt() and 0xFF) shl 8) or (buffer[start + 3].toInt() and 0xFF)
    val end = minOf(start + 20 + payloadLength, start + length)
    var offset = start + 20
    var fallback: StunMappedAddress? = null
    while (offset + 4 <= end) {
        val type = ((buffer[offset].toInt() and 0xFF) shl 8) or (buffer[offset + 1].toInt() and 0xFF)
        val attrLength = ((buffer[offset + 2].toInt() and 0xFF) shl 8) or (buffer[offset + 3].toInt() and 0xFF)
        val valueStart = offset + 4
        if (valueStart + attrLength > end) break

        if ((type == 0x0020 || type == 0x0001) && attrLength >= 8) {
            val family = buffer[valueStart + 1].toInt() and 0xFF
            if (family == 0x01) {
                var port = ((buffer[valueStart + 2].toInt() and 0xFF) shl 8) or
                    (buffer[valueStart + 3].toInt() and 0xFF)
                val ip = ByteArray(4)
                System.arraycopy(buffer, valueStart + 4, ip, 0, 4)
                if (type == 0x0020) {
                    port = port xor 0x2112
                    ip[0] = (ip[0].toInt() xor 0x21).toByte()
                    ip[1] = (ip[1].toInt() xor 0x12).toByte()
                    ip[2] = (ip[2].toInt() xor 0xA4).toByte()
                    ip[3] = (ip[3].toInt() xor 0x42).toByte()
                }
                val address = StunMappedAddress(ipv4ToString(ip), port)
                if (type == 0x0020) return address
                if (fallback == null) fallback = address
            }
        }
        offset = valueStart + attrLength + ((4 - (attrLength % 4)) % 4)
    }
    return fallback
}

/** 解析 ERROR-CODE（0x0009）属性，形如 `401 Unauthorized`。 */
internal fun parseErrorCode(buffer: ByteArray, start: Int, length: Int): String? {
    val payloadLength = ((buffer[start + 2].toInt() and 0xFF) shl 8) or (buffer[start + 3].toInt() and 0xFF)
    val end = minOf(start + 20 + payloadLength, start + length)
    var offset = start + 20
    while (offset + 4 <= end) {
        val type = ((buffer[offset].toInt() and 0xFF) shl 8) or (buffer[offset + 1].toInt() and 0xFF)
        val attrLength = ((buffer[offset + 2].toInt() and 0xFF) shl 8) or (buffer[offset + 3].toInt() and 0xFF)
        val valueStart = offset + 4
        if (valueStart + attrLength > end) break
        if (type == 0x0009 && attrLength >= 4) {
            val code = (buffer[valueStart + 2].toInt() and 0xFF) * 100 +
                (buffer[valueStart + 3].toInt() and 0xFF)
            val reason = String(
                buffer, valueStart + 4, attrLength - 4,
                Charsets.ISO_8859_1
            )
            return "$code $reason"
        }
        offset = valueStart + attrLength + ((4 - (attrLength % 4)) % 4)
    }
    return null
}

internal fun ipv4ToString(ip: ByteArray): String =
    "${ip[0].toInt() and 0xFF}.${ip[1].toInt() and 0xFF}.${ip[2].toInt() and 0xFF}.${ip[3].toInt() and 0xFF}"

private fun StunClient.secureRandom(): SecureRandom = sharedRandom

private val sharedRandom = SecureRandom()

internal fun isIpv4Literal(text: String): Boolean =
    text.split('.').let { parts ->
        parts.size == 4 && parts.all { p ->
            p.isNotEmpty() && p.length <= 3 && p.all(Char::isDigit) && p.toInt() in 0..255
        }
    }

/**
 * 判断一个 IPv4 字面量是否为**可被外网访问**的公网地址。
 *
 * 排除清单依据 RFC 6890（含 RFC 1918 私网、RFC 6598 CGNAT、RFC 3927 链路本地）。
 *
 * @return null 表示是公网地址；否则返回人类可读的排除原因。
 */
internal fun nonPublicIpv4Reason(text: String): String? {
    if (!isIpv4Literal(text)) return "不是合法的 IPv4 字面量"
    val b = text.split('.').map { it.toInt() }
    val a = b[0]
    val c = b[1]
    return when {
        a == 0 -> "保留段 0.0.0.0/8"
        a == 10 -> "私网地址 10.0.0.0/8"
        a == 100 && c in 64..127 -> "运营商 CGNAT 地址 100.64.0.0/10"
        a == 127 -> "本机回环地址 127.0.0.0/8"
        a == 169 && c == 254 -> "链路本地地址 169.254.0.0/16"
        a == 172 && c in 16..31 -> "私网地址 172.16.0.0/12"
        a == 192 && c == 0 && b[2] == 0 -> "保留段 192.0.0.0/24"
        a == 192 && c == 0 && b[2] == 2 -> "文档用地址 192.0.2.0/24"
        a == 192 && c == 168 -> "私网地址 192.168.0.0/16"
        a == 198 && (c == 18 || c == 19) -> "基准测试段 198.18.0.0/15"
        a == 198 && c == 51 && b[2] == 100 -> "文档用地址 198.51.100.0/24"
        a == 203 && c == 0 && b[2] == 113 -> "文档用地址 203.0.113.0/24"
        a >= 224 -> "组播/保留段（224.0.0.0/4 及以上）"
        else -> null
    }
}

/** [nonPublicIpv4Reason] 的布尔形式。 */
internal fun isPublicIpv4Address(text: String): Boolean = nonPublicIpv4Reason(text) == null
