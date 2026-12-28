package com.mineserve.mobile.server.tunnel

import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.TunnelState
import com.mineserve.mobile.data.TunnelStatus
import com.mineserve.mobile.data.TunnelType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Collections
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * STUN 直连隧道：不依赖任何中转服务器，靠 NAT 打洞把公网地址直接映射到本机端口。
 *
 * ## 核心稳定性与保端口架构（参考 Natter + 移动网络实测优化）
 *
 * 1. **双标志端口复用（`SO_REUSEADDR` + `SO_REUSEPORT`）**：
 *    在 Android 13+（API 33+）及 Linux 上同时启用 `SO_REUSEPORT`，使得保活重连与周期 STUN
 *    复检可以在**完全不关闭监听套接字**的情况下复用同一本地端口 P，消除入站断窗。
 * 2. **保活与 STUN 服务器解耦（独立 HTTP/1.1 Keep-Alive）**：
 *    公开 STUN 服务器大多不支持长期保持 TCP 连接，频繁 RST 极易触发四元组 TIME_WAIT。
 *    本实现将 NAT 映射保活交给绑定在**同一本地端口 P** 上的轻量 HTTP/1.1 长连接池
 *    （[StunHttpKeepAlive]），断线时轮换到不同目标 IP 彻底避开四元组 TIME_WAIT 冲突；
 *    仅在端口 80 被拦截时自动回落到 STUN 长连接保活。
 * 3. **多服务器同端口保活恢复（[reconnectPreservePort]）**：
 *    全锥形 NAT 的外网端口只与本地端口 P 有关，与目标 STUN 服务器无关。
 *    恢复时轮换多台 STUN 服务器强行复用原本地端口 P（避开刚断开的那台四元组 TIME_WAIT），
 *    最大限度保住公网端口不变。
 * 4. **自动 UPnP IGD 辅助映射（[UpnpPortMapper]）**：
 *    在家庭 Wi-Fi 路由器下后台自动下发 `AddPortMapping(TCP P → localIp:P)`，解决
 *    「STUN 拿到公网 IP 但路由器防火墙拦截入站」的问题，并锁定外网端口。
 * 5. **同端口双 STUN NAT 类型校验**：
 *    启动时用同一本地端口向第二台 STUN 服务器快速校验，及时识别全锥形 NAT 与对称型 NAT。
 */
class StunTunnelBackend : TunnelBackend {

    override val type: TunnelType = TunnelType.Stun

    private val _state = MutableStateFlow(TunnelState())
    override val state: StateFlow<TunnelState> = _state.asStateFlow()

    // ── STUN 专属诊断（供「STUN 直连」卡片展示） ──────────────

    private val _diagnostics = MutableStateFlow(StunDiagnostics())

    val diagnostics: StateFlow<StunDiagnostics> = _diagnostics.asStateFlow()

    private fun updateDiagnostics(transform: (StunDiagnostics) -> StunDiagnostics) {
        _diagnostics.value = transform(_diagnostics.value)
    }

    @Volatile private var logSink: (String) -> Unit = {}

    override fun attachLog(logger: (String) -> Unit) {
        logSink = logger
    }

    // ── 运行期句柄 ────────────────────────────────────────────

    @Volatile private var session: StunTcpSession? = null
    @Volatile private var httpKeepAlive: StunHttpKeepAlive? = null
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var listenerReusePort: Boolean = false
    @Volatile private var runThread: Thread? = null
    private val upnpMapper = UpnpPortMapper()

    private val generation = AtomicInteger(0)

    /** 当前对外公布的地址，保活期间可能就地更新。 */
    @Volatile private var published: StunMappedAddress? = null

    /** 上次成功建立隧道所用的服务器 + 本地端口（跨重建与启停保留，用于保端口）。 */
    @Volatile private var lastGood: Endpoint? = null

    /** 最近一次对外公布过的公网地址（不随重建清空，用于判断端口是否保住）。 */
    @Volatile private var lastPublished: StunMappedAddress? = null

    private val activeConnections = AtomicInteger(0)
    private val totalUpload = AtomicLong(0)
    private val totalDownload = AtomicLong(0)
    private val idleTimeouts = AtomicInteger(0)
    private val limitRejects = AtomicInteger(0)

    @Volatile private var sessionRenewals = 0

    @Volatile private var speedThread: Thread? = null
    private val lastUpload = AtomicLong(0)
    private val lastDownload = AtomicLong(0)

    private val liveSockets: MutableSet<Socket> =
        Collections.newSetFromMap(ConcurrentHashMap())

    // ── 日志环形缓冲 ──────────────────────────────────────────

    private val maxLogLines = 500
    private val logBuffer = ArrayDeque<String>()

    private fun log(message: String) {
        synchronized(logBuffer) {
            logBuffer.addLast(message)
            while (logBuffer.size > maxLogLines) logBuffer.removeFirst()
        }
        logSink(message)
    }

    fun logSnapshot(): List<String> = synchronized(logBuffer) { logBuffer.toList() }

    fun clearLog() {
        synchronized(logBuffer) { logBuffer.clear() }
    }

    // ── 启动 ──────────────────────────────────────────────────

    override suspend fun start(config: McConfig): Result<Unit> {
        withContext(Dispatchers.IO) { teardown() }

        val myGeneration = generation.incrementAndGet()
        log("[stun] 开始启动（第 $myGeneration 次请求）")

        val targetPort = if (config.stunLocalPort > 0) config.stunLocalPort else config.localPort
        if (targetPort !in 1..65535) {
            val msg = "目标端口无效（$targetPort）"
            log("[stun] $msg")
            updateState(TunnelStatus.Failed, "", msg)
            return Result.failure(IllegalArgumentException(msg))
        }

        val customServers = StunClient.parseServers(config.stunServers)
        val probeServers = customServers.ifEmpty { StunClient.defaultProbeServers() }
        val pureStunServers = customServers.ifEmpty { StunClient.defaultPureStunServers() }
        if (probeServers.isEmpty()) {
            val msg = "没有可用的 STUN 服务器"
            log("[stun] $msg")
            updateState(TunnelStatus.Failed, "", msg)
            return Result.failure(IllegalStateException(msg))
        }

        resetCounters()
        _diagnostics.value = StunDiagnostics()
        updateState(TunnelStatus.Starting, "")
        log("[stun] 隧道启动中，转发目标端口 $targetPort")

        startSpeedTicker(myGeneration)

        val runner = thread(name = "stun-loop", isDaemon = true) {
            try {
                runLoop(config, targetPort, probeServers, pureStunServers, myGeneration)
            } catch (e: Throwable) {
                log("[stun] 主循环异常终止：${e.javaClass.simpleName}: ${e.message}")
                failAndCleanup("隧道内部异常：${e.message}", myGeneration)
            }
        }
        runThread = runner
        return Result.success(Unit)
    }

    private data class Established(
        val session: StunTcpSession,
        val mapped: StunMappedAddress,
        val server: StunServer
    )

    private data class Endpoint(val server: StunServer, val localPort: Int)

    private enum class KeepAliveEnd {
        /** STUN 长连接被对端断开 —— 只需同端口重连。 */
        SessionClosed,

        /** 保活连续失败或网络切换，判定映射已失效 —— 需要完整重建。 */
        Failed,

        /** 世代号变了（stop / 新一轮启动） —— 直接退出。 */
        Stopped
    }

    // ── 主循环 ────────────────────────────────────────────────

    private fun runLoop(
        config: McConfig,
        targetPort: Int,
        probeServers: List<StunServer>,
        pureStunServers: List<StunServer>,
        myGeneration: Int
    ) {
        var failures = 0
        var rapidRebuilds = 0
        while (generation.get() == myGeneration) {
            val previous = lastGood
            var established: Established? = null
            if (previous != null) {
                established = reconnectPreservePort(
                    localPort = previous.localPort,
                    preferredServer = previous.server,
                    servers = probeServers,
                    avoidServer = null,
                    myGeneration = myGeneration,
                    announce = true
                )
                if (established == null) {
                    log("[stun] 原本地端口 ${previous.localPort} 无法复用，改用并行探测")
                }
            }
            if (established == null) established = probe(probeServers, myGeneration)
            if (generation.get() != myGeneration) break

            if (established == null) {
                val diag = _diagnostics.value
                val cause = diag.failCategory
                if (cause == StunFailCategory.NonPublicAddress) {
                    failAndCleanup(failureMessageFor(cause, diag), myGeneration)
                    return
                }
                failures++
                if (failures >= maxConsecutiveFailures) {
                    failAndCleanup(failureMessageFor(cause, diag), myGeneration)
                    return
                }
                log("[stun] 本轮探测失败（$cause），15 秒后重试（$failures/$maxConsecutiveFailures）")
                updateState(TunnelStatus.Starting, "")
                if (!sleepInterruptible(retryProbeDelayMs, myGeneration)) return
                continue
            }

            var activeSession: StunTcpSession? = established.session
            val mapped = established.mapped
            val localPort = established.session.localPort
            val localHostIp = established.session.localHostAddress
            lastGood = Endpoint(established.server, localPort)

            // ① 同端口双 STUN NAT 类型校验（在绑定监听之前完成，兼容 Android 8–16 全版本）
            val natType = verifyNatType(
                localPort = localPort,
                primaryServer = established.server,
                primaryMapped = mapped,
                servers = probeServers,
                myGeneration = myGeneration
            )
            if (generation.get() != myGeneration) {
                activeSession?.close()
                return
            }
            updateDiagnostics { it.copy(natType = natType) }
            when (natType) {
                StunNatType.Cone ->
                    log("[stun] NAT 映射校验通过：同端口对外映射一致（锥形 NAT），直连成功率高")
                StunNatType.Symmetric ->
                    log("[stun] ⚠️ 检测到对称型 NAT（NAT4）：对不同服务器分配了不同外网端口，纯 STUN 直连通常无法穿透，建议改用 FRP 或 EasyTier")
                StunNatType.Unknown -> Unit
            }

            // ② 在 bind ServerSocket 之前建立独立 HTTP/1.1 Keep-Alive（绑定同一本地端口 P）
            //    这样即使在 Android 8–12（无 SO_REUSEPORT）上也能与 ServerSocket 长期共存，
            //    彻底摆脱 STUN 服务器频繁 RST 导致的断窗与端口漂移。
            val httpKa = StunHttpKeepAlive(localPort)
            val httpTarget = httpKa.connectNext()
            if (generation.get() != myGeneration) {
                httpKa.close()
                activeSession?.close()
                return
            }
            val useHttpKeepAlive = httpTarget != null
            if (useHttpKeepAlive) {
                httpKeepAlive = httpKa
                // 探测用的 STUN 短连接已完成使命，立刻释放，避免占用端口或产生多余 RST
                activeSession?.close()
                activeSession = null
                log("[stun] 已建立独立 HTTP 保活通道（$httpTarget，本地端口 $localPort）")
            } else {
                httpKa.close()
                httpKeepAlive = null
                log("[stun] HTTP 保活通道不可达，回退到 STUN 长连接保活")
            }

            // ③ 绑定本地监听端口 P（同时尽力启用 SO_REUSEADDR + SO_REUSEPORT）
            val bound = bindListener(localPort, activeSession, myGeneration)
            if (generation.get() != myGeneration) {
                httpKeepAlive?.close()
                httpKeepAlive = null
                activeSession?.close()
                return
            }
            if (!bound) {
                failures++
                httpKeepAlive?.close()
                httpKeepAlive = null
                activeSession?.close()
                published = null
                updateProbeStateKeep()
                updateDiagnostics {
                    it.copy(
                        verdict = StunVerdict.BindFailed,
                        failCategory = StunFailCategory.BindFailed,
                        publicAddress = "",
                        localPort = 0,
                        httpKeepAliveActive = false,
                        reusePortActive = false
                    )
                }
                if (failures >= maxConsecutiveFailures) {
                    failAndCleanup("无法在映射端口上建立监听，隧道启动失败", myGeneration)
                    return
                }
                if (!sleepInterruptible(retryBindDelayMs, myGeneration)) return
                continue
            }

            failures = 0
            val previousAddress = lastPublished
            published = mapped
            lastPublished = mapped
            val url = "tcp://${mapped.host}:${mapped.port}"
            updateDiagnostics {
                it.copy(
                    reusePortActive = listenerReusePort,
                    httpKeepAliveActive = useHttpKeepAlive
                )
            }
            log(
                "[stun] 隧道已就绪：tcp://127.0.0.1:$targetPort ← tcp://0.0.0.0:$localPort" +
                    "（公网 $url" +
                    (if (listenerReusePort) "，SO_REUSEPORT" else "") +
                    "）"
            )
            when {
                previousAddress == null -> Unit
                previousAddress == mapped -> log("[stun] 公网地址保持不变：$mapped（玩家无需换地址）")
                else -> log("[stun] 公网地址已变化：$previousAddress → $mapped（玩家需要用新地址）")
            }
            if (config.stunProxyProtocol) {
                log("[stun] 已启用 PROXY protocol v2：服务端必须同时开启该支持，否则玩家将无法进入")
            }
            updateState(TunnelStatus.Running, url, "")

            startAcceptLoop(config, targetPort, myGeneration)

            // ④ 后台尽力注册路由器 UPnP IGD 映射（不阻塞启动，提升家用 Wi-Fi 穿透率与端口锁定）
            startUpnpAssistAsync(localHostIp, localPort, myGeneration)

            // ⑤ 进入保活主阶段
            val establishedAt = System.currentTimeMillis()
            if (useHttpKeepAlive) {
                keepAliveHttp(
                    keepAlive = httpKa,
                    localPort = localPort,
                    initialLocalIp = localHostIp,
                    probeServers = probeServers,
                    config = config,
                    targetPort = targetPort,
                    myGeneration = myGeneration
                )
            } else {
                // 退化模式：STUN 长连接保活（含零中断/轻量会话自愈循环）
                var curSession = activeSession
                var curEstablishedAt = establishedAt
                while (curSession != null && generation.get() == myGeneration) {
                    val outcome = keepAliveStun(curSession, config, myGeneration)
                    if (generation.get() != myGeneration) break
                    if (outcome != KeepAliveEnd.SessionClosed) break

                    val endpoint = lastGood
                    val renewed = endpoint?.let {
                        renewStunSessionOnly(
                            previous = it,
                            servers = pureStunServers,
                            config = config,
                            targetPort = targetPort,
                            myGeneration = myGeneration
                        )
                    }
                    if (renewed == null) {
                        log("[stun] 轻量重连未成功，改为完整重建")
                        break
                    }
                    val lifetime = System.currentTimeMillis() - curEstablishedAt
                    curSession = renewed.session
                    lastGood = Endpoint(renewed.server, renewed.session.localPort)
                    curEstablishedAt = System.currentTimeMillis()
                    sessionRenewals++
                    if (renewed.mapped == published) {
                        if (shouldAnnounceRenewal(sessionRenewals)) {
                            log(
                                "[stun] 连接已恢复（第 $sessionRenewals 次，公网地址保持不变 " +
                                    "${renewed.mapped}，玩家无感）"
                            )
                        }
                    } else {
                        applyMappedAddress(renewed.mapped, renewed.session.localPort)
                    }
                    if (lifetime < rapidSessionMs &&
                        !sleepInterruptible(sessionRenewPauseMs, myGeneration)
                    ) return
                }
            }
            if (generation.get() != myGeneration) break

            if (System.currentTimeMillis() - establishedAt < minStableSessionMs) {
                rapidRebuilds++
            } else {
                rapidRebuilds = 0
            }
            // 仅清理本轮隧道套接字与 UPnP，保留 runThread 与速率统计线程
            teardown(stopWorkers = false)
            updateDiagnostics {
                it.copy(
                    upnpMapped = false,
                    reusePortActive = false,
                    httpKeepAliveActive = false,
                    natType = StunNatType.Unknown
                )
            }
            published = null
            updateState(TunnelStatus.Starting, "")
            log("[stun] 正在重建隧道…")
            val delayMs = when {
                rapidRebuilds >= maxRapidRebuilds -> rebuildDelayMs * 2
                lastGood != null -> rebuildFastMs
                else -> rebuildDelayMs
            }
            if (!sleepInterruptible(delayMs, myGeneration)) return
        }
    }

    // ── 多服务器同端口保活恢复 ─────────────────────────────────

    /**
     * 在保持本地端口 [localPort] 不变的前提下，轮换候选 STUN 服务器建立会话。
     *
     * ## 为什么比单服务器重连保端口概率高得多
     *
     * 全锥形 NAT 的外网端口只由本机 `(IP, localPort)` 决定，与目标 STUN 服务器无关。
     * 若只重连上次那台服务器，一旦该四元组处于 60 秒 TIME_WAIT（`EADDRNOTAVAIL`）或该节点
     * 瞬时波动，就会直接退回随机端口。这里把 [avoidServer] 挪到队尾，优先用**不同目标 IP**
     * 从同一本地端口 P 连接，彻底避开四元组 TIME_WAIT 冲突。
     */
    private fun reconnectPreservePort(
        localPort: Int,
        preferredServer: StunServer?,
        servers: List<StunServer>,
        avoidServer: StunServer?,
        myGeneration: Int,
        announce: Boolean
    ): Established? {
        val candidates = buildPreservePortCandidates(servers, preferredServer, avoidServer)
            .take(maxPreservePortCandidates)
        if (candidates.isEmpty()) return null
        if (announce) {
            log("[stun] 尝试原地复用本地端口 $localPort（候选 ${candidates.size} 台服务器）…")
        }
        val startedAt = System.currentTimeMillis()
        var triedCount = 0
        var connectedCount = 0
        for (candidate in candidates) {
            if (generation.get() != myGeneration) return null
            triedCount++
            var opened: StunTcpSession? = null
            try {
                val s = StunTcpSession.connect(
                    server = candidate,
                    connectTimeoutMs = probeResponseTimeoutMs,
                    reuseLocalPort = localPort,
                    allowRandomFallback = false
                )
                connectedCount++
                opened = s
                if (generation.get() != myGeneration) {
                    s.close()
                    return null
                }
                val mapped = s.requestMapping(probeResponseTimeoutMs)
                if (generation.get() != myGeneration) {
                    s.close()
                    return null
                }
                val reason = nonPublicIpv4Reason(mapped.host)
                if (reason != null) {
                    log("[stun] 复用端口得到的地址不是公网地址：${mapped.host}:${mapped.port}（$reason）")
                    s.close()
                    return null
                }
                if (announce) {
                    log("[stun] 端口复用成功：$candidate → 本地端口 ${s.localPort} → 公网 ${mapped.host}:${mapped.port}")
                }
                updateDiagnostics {
                    it.copy(
                        verdict = StunVerdict.PublicDirect,
                        failCategory = StunFailCategory.None,
                        publicAddress = "${mapped.host}:${mapped.port}",
                        localPort = s.localPort,
                        nonPublicAddress = "",
                        probeDurationMs = System.currentTimeMillis() - startedAt,
                        serversTried = triedCount,
                        serversConnected = connectedCount
                    )
                }
                return Established(s, mapped, candidate)
            } catch (e: Throwable) {
                runCatching { opened?.close() }
                if (announce) {
                    log("[stun] 同端口连接 $candidate 失败：${e.message}")
                }
            }
        }
        return null
    }

    /**
     * 同端口双 STUN 交叉验证 NAT 类型。
     * 耗时上限 2.5s；失败时返回 [StunNatType.Unknown]，绝不阻塞隧道建立。
     */
    private fun verifyNatType(
        localPort: Int,
        primaryServer: StunServer,
        primaryMapped: StunMappedAddress,
        servers: List<StunServer>,
        myGeneration: Int
    ): StunNatType {
        val secondary = servers.firstOrNull { it != primaryServer && it.host != primaryServer.host }
            ?: return StunNatType.Unknown
        var probeSession: StunTcpSession? = null
        return try {
            val s = StunTcpSession.connect(
                server = secondary,
                connectTimeoutMs = natCheckTimeoutMs,
                reuseLocalPort = localPort,
                allowRandomFallback = false
            )
            probeSession = s
            if (generation.get() != myGeneration) return StunNatType.Unknown
            val secondMapped = s.requestMapping(natCheckTimeoutMs)
            classifyNatMapping(primaryMapped, secondMapped)
        } catch (_: Throwable) {
            StunNatType.Unknown
        } finally {
            runCatching { probeSession?.close() }
        }
    }

    /** 后台尽力尝试路由器 UPnP IGD 映射（仅在局域网私有 IPv4 下执行）。 */
    private fun startUpnpAssistAsync(localIp: String, localPort: Int, myGeneration: Int) {
        if (!isPrivateLanIpv4(localIp)) return
        thread(name = "stun-upnp", isDaemon = true) {
            if (generation.get() != myGeneration) return@thread
            val mapped = runCatching { upnpMapper.discoverAndMap(localIp, localPort) }.getOrNull()
                ?: return@thread
            if (generation.get() != myGeneration) {
                // 仅清理本世代刚建出的映射，绝不误删新世代的映射
                upnpMapper.unmapMappingAsync(mapped)
                return@thread
            }
            upnpMapper.register(mapped)
            updateDiagnostics { it.copy(upnpMapped = true) }
            log("[stun] UPnP 已自动放行路由器 TCP 端口 $localPort → $localIp:$localPort（租期 ${if (mapped.leaseSeconds == 0) "永久" else "${mapped.leaseSeconds}s"}）")
        }
    }

    // ── 独立 HTTP/1.1 Keep-Alive 主循环 ───────────────────────

    /**
     * 独立 HTTP/1.1 保活循环：
     * - 周期性在同一本地端口 P 上发送轻量 `HEAD` 心跳维持 NAT 映射；
     * - 对端关闭时自动轮换到下一台不同 IP 的保活主机（彻底避开四元组 TIME_WAIT）；
     * - 启用 `SO_REUSEPORT` 时全程不关闭监听套接字、周期性后台复检公网映射并在变化时就地切换；
     * - 未启用 `SO_REUSEPORT`（Android 8–12）时仅在保活连接实际断开时短暂摘挂监听（玩家不断线）。
     */
    private fun keepAliveHttp(
        keepAlive: StunHttpKeepAlive,
        localPort: Int,
        initialLocalIp: String,
        probeServers: List<StunServer>,
        config: McConfig,
        targetPort: Int,
        myGeneration: Int
    ): KeepAliveEnd {
        val intervalMs = config.stunKeepAliveSeconds.coerceAtLeast(5) * 1000L
        var consecutiveFailures = 0
        var ticksSinceRecheck = 0
        var lastStunRecheckAt = System.currentTimeMillis()
        var lastUpnpRenewAt = System.currentTimeMillis()
        var currentLocalIp = initialLocalIp

        while (generation.get() == myGeneration) {
            val waitMs = if (consecutiveFailures == 0) intervalMs else keepAliveRetryDelayMs
            if (!sleepInterruptible(waitMs, myGeneration)) return KeepAliveEnd.Stopped

            var needReconnect = !keepAlive.isConnected
            if (!needReconnect) {
                try {
                    val stayOpen = keepAlive.pulse()
                    consecutiveFailures = 0
                    ticksSinceRecheck++
                    if (!stayOpen) {
                        // 对端在响应头里携带了 Connection: close，立即静默轮换到下一个目标
                        needReconnect = true
                    }
                    syncCounters()
                } catch (_: Throwable) {
                    needReconnect = true
                }
            }

            if (needReconnect) {
                val reconnected = reconnectHttpKeepAlive(
                    keepAlive = keepAlive,
                    localPort = localPort,
                    config = config,
                    targetPort = targetPort,
                    myGeneration = myGeneration
                )
                if (generation.get() != myGeneration) return KeepAliveEnd.Stopped
                if (reconnected) {
                    consecutiveFailures = 0
                    sessionRenewals++
                    val newIp = keepAlive.localHostAddress
                    val ipChanged = currentLocalIp.isNotBlank() && newIp.isNotBlank() && newIp != currentLocalIp
                    if (ipChanged) {
                        log("[stun] 检测到本机局域网 IP 变化（$currentLocalIp → $newIp），立即重建隧道")
                        return KeepAliveEnd.Failed
                    }
                    if (newIp.isNotBlank()) currentLocalIp = newIp
                    if (shouldAnnounceRenewal(sessionRenewals)) {
                        log(
                            "[stun] 保活通道已自动续接（第 $sessionRenewals 次 → ${keepAlive.currentTarget}，" +
                                "公网地址 ${published ?: ""}，玩家无感）"
                        )
                    }
                    // 重连后若支持 SO_REUSEPORT 且距上次复检已满节流窗口，顺手做一次无中断公网地址复检
                    val now = System.currentTimeMillis()
                    if (listenerReusePort && now - lastStunRecheckAt >= minStunRecheckGapMs) {
                        lastStunRecheckAt = now
                        recheckExternalMappingZeroDowntime(localPort, probeServers, myGeneration)
                        ticksSinceRecheck = 0
                    }
                } else {
                    consecutiveFailures++
                    if (consecutiveFailures <= keepAliveRetries) {
                        log(
                            "[stun] 保活心跳重试中（第 $consecutiveFailures 次）；" +
                                "${keepAliveRetryDelayMs / 1000} 秒后再次尝试"
                        )
                        continue
                    }
                    log("[stun] HTTP 保活连续失败 $consecutiveFailures 次，判定网络或映射已失效")
                    return KeepAliveEnd.Failed
                }
            }

            // 周期性无中断 STUN 公网地址复检（仅在 SO_REUSEPORT 启用时做，零入站断窗）
            if (listenerReusePort && ticksSinceRecheck >= httpStunRecheckCycles) {
                ticksSinceRecheck = 0
                lastStunRecheckAt = System.currentTimeMillis()
                recheckExternalMappingZeroDowntime(localPort, probeServers, myGeneration)
            }

            // 周期性 UPnP 续租（每 20 分钟）
            if (upnpMapper.activeMapping != null &&
                System.currentTimeMillis() - lastUpnpRenewAt >= upnpRenewIntervalMs
            ) {
                lastUpnpRenewAt = System.currentTimeMillis()
                thread(name = "stun-upnp-renew", isDaemon = true) {
                    runCatching { upnpMapper.renew() }
                }
            }
        }
        return KeepAliveEnd.Stopped
    }

    /**
     * 续接 HTTP 保活连接：
     * - 若已启用 `SO_REUSEPORT`：直接 `connectNext()`，**不关闭监听套接字**；
     * - 若未启用 `SO_REUSEPORT`（Android 8–12）：先短暂摘掉监听（玩家连接全部保留），
     *   轮换连接到下一台保活主机后再把监听绑回同一端口。
     */
    private fun reconnectHttpKeepAlive(
        keepAlive: StunHttpKeepAlive,
        localPort: Int,
        config: McConfig,
        targetPort: Int,
        myGeneration: Int
    ): Boolean {
        if (listenerReusePort) {
            if (keepAlive.connectNext() != null) return true
            if (!keepAlive.lastConnectHadBindConflict) return false
            // 部分定制内核即使 setOption(SO_REUSEPORT) 成功也可能在 bind 时冲突：自动降级为暂摘监听路径，不踢玩家
            listenerReusePort = false
            updateDiagnostics { it.copy(reusePortActive = false) }
            log("[stun] 当前内核不允许在监听存活时复用本地端口，自动切换为兼容保活模式（不影响已连入玩家）")
        }
        // Android 8–12 及内核兼容路径：暂摘 ServerSocket，保留全部玩家连接
        val listener = serverSocket
        serverSocket = null
        runCatching { listener?.close() }

        val target = keepAlive.connectNext()
        if (generation.get() != myGeneration) {
            keepAlive.close()
            return false
        }
        if (target == null) {
            // 尽量把监听绑回，避免短暂重试期间新玩家连不进来
            if (bindListener(localPort, null, myGeneration, announce = false)) {
                startAcceptLoop(config, targetPort, myGeneration, announce = false)
            }
            return false
        }
        if (!bindListener(localPort, null, myGeneration, announce = false)) {
            keepAlive.close()
            return false
        }
        startAcceptLoop(config, targetPort, myGeneration, announce = false)
        return true
    }

    /**
     * 在启用 `SO_REUSEPORT` 的前提下，完全不关闭监听套接字，从同一本地端口 P 向 STUN
     * 服务器做一次快速公网地址复检；若外网地址漂移则就地切换。
     */
    private fun recheckExternalMappingZeroDowntime(
        localPort: Int,
        servers: List<StunServer>,
        myGeneration: Int
    ) {
        val checked = reconnectPreservePort(
            localPort = localPort,
            preferredServer = lastGood?.server,
            servers = servers,
            // 轮换到另一台 STUN 服务器复检，避免与上一轮复检的四元组 TIME_WAIT 撞车
            avoidServer = if (servers.size > 1) lastGood?.server else null,
            myGeneration = myGeneration,
            announce = false
        ) ?: return
        try {
            lastGood = Endpoint(checked.server, localPort)
            if (checked.mapped != published) {
                log("[stun] 周期复检发现公网地址变化：$published → ${checked.mapped}")
                applyMappedAddress(checked.mapped, localPort)
            }
        } finally {
            checked.session.close()
        }
    }

    // ── STUN 退化保活轻量自愈 ──────────────────────────────────

    private fun renewStunSessionOnly(
        previous: Endpoint,
        servers: List<StunServer>,
        config: McConfig,
        targetPort: Int,
        myGeneration: Int
    ): Established? {
        val pausedListener = !listenerReusePort
        if (pausedListener) {
            val listener = serverSocket
            serverSocket = null
            runCatching { listener?.close() }
        }

        val dead = session
        session = null
        runCatching { dead?.close() }

        var renewed: Established? = null
        for (attempt in 0 until renewAttempts) {
            // 优先换一台不同的 STUN 服务器复用同一本地端口 P，避开刚断开的那台四元组 TIME_WAIT
            renewed = reconnectPreservePort(
                localPort = previous.localPort,
                preferredServer = previous.server,
                servers = servers,
                avoidServer = previous.server,
                myGeneration = myGeneration,
                announce = false
            )
            if (renewed != null) break
            if (generation.get() != myGeneration) return null
            if (attempt < renewAttempts - 1 &&
                !sleepInterruptible(renewRetryDelayMs, myGeneration)
            ) return null
        }
        if (renewed == null) return null
        if (generation.get() != myGeneration) {
            renewed.session.close()
            return null
        }

        if (pausedListener) {
            if (!bindListener(renewed.session.localPort, renewed.session, myGeneration, announce = false)) {
                renewed.session.close()
                return null
            }
            startAcceptLoop(config, targetPort, myGeneration, announce = false)
        } else {
            session = renewed.session
        }
        return renewed
    }

    // ── 并行探测 ──────────────────────────────────────────────

    private fun probe(
        servers: List<StunServer>,
        myGeneration: Int
    ): Established? {
        log("[stun] 开始并行探测公网映射（共 ${servers.size} 台服务器）")
        val startedAt = System.currentTimeMillis()
        val tried = AtomicInteger(0)
        val connected = AtomicInteger(0)
        val won = AtomicBoolean(false)
        val nonPublic = AtomicReference("")
        val failures = Collections.synchronizedList(mutableListOf<StunFailCategory>())
        val lastError = AtomicReference<String?>(null)

        val pool = Executors.newFixedThreadPool(
            minOf(servers.size, maxProbeConcurrency),
            probeThreadFactory
        )
        val done = ExecutorCompletionService<Established?>(pool)
        servers.forEach { server ->
            done.submit(Callable {
                if (won.get()) return@Callable null
                tried.incrementAndGet()
                var candidate: StunTcpSession? = null
                try {
                    candidate = StunTcpSession.connect(server)
                    connected.incrementAndGet()
                    if (won.get()) {
                        candidate.close()
                        return@Callable null
                    }
                    val mapped = candidate.requestMapping(probeResponseTimeoutMs)
                    if (generation.get() != myGeneration || won.get()) {
                        candidate.close()
                        return@Callable null
                    }
                    val reason = nonPublicIpv4Reason(mapped.host)
                    if (reason != null) {
                        nonPublic.set("${mapped.host}:${mapped.port}（$reason）")
                        failures.add(StunFailCategory.NonPublicAddress)
                        log("[stun] $server 返回的地址不是公网地址：${mapped.host}:${mapped.port}（$reason）")
                        candidate.close()
                        return@Callable null
                    }
                    if (!won.compareAndSet(false, true)) {
                        candidate.close()
                        return@Callable null
                    }
                    log("[stun] 探测成功：$server → 本地端口 ${candidate.localPort} → 公网 ${mapped.host}:${mapped.port}")
                    Established(candidate, mapped, server)
                } catch (e: Throwable) {
                    runCatching { candidate?.close() }
                    failures.add(classifyProbeFailure(e))
                    lastError.compareAndSet(null, "$server 不可用：${e.message}")
                    null
                }
            })
        }

        var winner: Established? = null
        var remaining = servers.size
        val deadline = startedAt + probeBudgetMs
        while (winner == null && remaining > 0) {
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) break
            val future = try {
                done.poll(left, TimeUnit.MILLISECONDS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            } ?: break
            remaining--
            try {
                winner = future.get()
            } catch (e: ExecutionException) {
                log("[stun] 探测任务异常：${e.cause?.message}")
            }
        }
        won.set(true)
        pool.shutdownNow()

        val elapsed = System.currentTimeMillis() - startedAt
        if (winner != null) {
            val winnerSession = winner.session
            val mapped = winner.mapped
            updateDiagnostics {
                it.copy(
                    verdict = StunVerdict.PublicDirect,
                    failCategory = StunFailCategory.None,
                    publicAddress = "${mapped.host}:${mapped.port}",
                    localPort = winnerSession.localPort,
                    nonPublicAddress = "",
                    probeDurationMs = elapsed,
                    serversTried = tried.get(),
                    serversConnected = connected.get()
                )
            }
            return winner
        }

        val category = dominantFailure(failures)
        updateDiagnostics {
            it.copy(
                verdict = if (category == StunFailCategory.NonPublicAddress) {
                    StunVerdict.NonPublicAddress
                } else {
                    StunVerdict.Unreachable
                },
                failCategory = category,
                publicAddress = "",
                localPort = 0,
                nonPublicAddress = nonPublic.get(),
                probeDurationMs = elapsed,
                serversTried = tried.get(),
                serversConnected = connected.get()
            )
        }
        log(
            "[stun] 探测结束：${servers.size} 台全部失败（$category），耗时 ${elapsed}ms" +
                (lastError.get()?.let { "；最后错误：$it" } ?: "")
        )
        return null
    }

    internal fun classifyProbeFailure(e: Throwable): StunFailCategory {
        val message = e.message.orEmpty()
        return when {
            message.contains("超时") -> StunFailCategory.NoResponse
            message.contains("返回错误") -> StunFailCategory.ServerRejected
            message.contains("没有可用") -> StunFailCategory.NoMapping
            else -> StunFailCategory.Unreachable
        }
    }

    internal fun dominantFailure(categories: List<StunFailCategory>): StunFailCategory {
        if (categories.isEmpty()) return StunFailCategory.Unreachable
        return failurePriority.firstOrNull { categories.contains(it) } ?: StunFailCategory.Unreachable
    }

    internal fun failureMessageFor(cause: StunFailCategory, diag: StunDiagnostics): String =
        when (cause) {
            StunFailCategory.NonPublicAddress ->
                "本机公网地址是内网/CGNAT 地址（${diag.nonPublicAddress}），外网无法访问，请改用 frp 或平台隧道"
            StunFailCategory.NoResponse ->
                "STUN 服务器 TCP 可达但均无响应（多为只支持 UDP 的服务器），请更换自定义服务器"
            StunFailCategory.ServerRejected -> "STUN 服务器拒绝了请求，请更换自定义服务器"
            StunFailCategory.NoMapping -> "STUN 服务器未返回可用的映射地址，请更换自定义服务器"
            else ->
                "全部 STUN 服务器均无法连接，当前网络可能不支持（对称 NAT / CGNAT），请改用 frp 或平台隧道"
        }

    // ── 监听与入站转发 ────────────────────────────────────────

    private fun bindListener(
        listenPort: Int,
        activeSession: StunTcpSession?,
        myGeneration: Int,
        announce: Boolean = true
    ): Boolean {
        val listener = ServerSocket()
        return try {
            val reusePort = StunSocketOptions.enableReuse(listener)
            listener.bind(InetSocketAddress(InetAddress.getByName("0.0.0.0"), listenPort), 128)
            if (generation.get() != myGeneration) {
                runCatching { listener.close() }
                return false
            }
            serverSocket = listener
            listenerReusePort = reusePort
            session = activeSession
            if (announce) log("[stun] 已监听映射端口 $listenPort")
            true
        } catch (e: Exception) {
            runCatching { listener.close() }
            log("[stun] 在映射端口 $listenPort 上建立监听失败：${e.message}")
            false
        }
    }

    private fun startAcceptLoop(
        config: McConfig,
        targetPort: Int,
        myGeneration: Int,
        announce: Boolean = true
    ) {
        val listener = serverSocket ?: return
        val maxConnections = config.stunMaxConnections
        val proxyProtocol = config.stunProxyProtocol
        val showConnLog = config.stunShowConnectionLog
        thread(name = "stun-accept", isDaemon = true) {
            if (announce) log("[stun] 开始接受入站连接")
            while (generation.get() == myGeneration) {
                val client: Socket = try {
                    listener.accept()
                } catch (e: Throwable) {
                    if (generation.get() == myGeneration && serverSocket === listener) {
                        log("[stun] 接受连接出错：${e.message}")
                    }
                    break
                }
                val remote = "${client.inetAddress?.hostAddress}:${client.port}"
                if (activeConnections.get() >= maxConnections) {
                    limitRejects.incrementAndGet()
                    if (showConnLog) log("[stun] 拒绝 $remote：已达并发上限 $maxConnections")
                    runCatching { client.close() }
                    syncCounters()
                    continue
                }
                val id = activeConnections.incrementAndGet()
                liveSockets.add(client)
                syncCounters()
                thread(name = "stun-conn-$id", isDaemon = true) {
                    try {
                        handleConnection(client, targetPort, proxyProtocol, showConnLog, id)
                    } finally {
                        activeConnections.decrementAndGet()
                        syncCounters()
                    }
                }
            }
        }
    }

    /** 退化模式下的 STUN 长连接保活。 */
    private fun keepAliveStun(
        activeSession: StunTcpSession,
        config: McConfig,
        myGeneration: Int
    ): KeepAliveEnd {
        val intervalMs = config.stunKeepAliveSeconds.coerceAtLeast(5) * 1000L
        var baseline = published
        var consecutiveFailures = 0
        while (generation.get() == myGeneration) {
            val waitMs = if (consecutiveFailures == 0) intervalMs else keepAliveRetryDelayMs
            val closedReason = try {
                activeSession.awaitClosed(waitMs)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return KeepAliveEnd.Stopped
            }
            if (generation.get() != myGeneration) return KeepAliveEnd.Stopped
            if (closedReason != null || activeSession.isClosed) {
                return KeepAliveEnd.SessionClosed
            }
            try {
                val refreshed = activeSession.requestMapping(timeoutMs = keepAliveResponseTimeoutMs)
                consecutiveFailures = 0
                if (refreshed != baseline) {
                    log("[stun] 检测到公网地址变化：$baseline → $refreshed")
                    baseline = refreshed
                    applyMappedAddress(refreshed, activeSession.localPort)
                }
                syncCounters()
            } catch (e: Throwable) {
                if (activeSession.isClosed) {
                    return KeepAliveEnd.SessionClosed
                }
                consecutiveFailures++
                if (consecutiveFailures <= keepAliveRetries) {
                    log(
                        "[stun] 保活探测失败（第 $consecutiveFailures 次，视为偶发丢包）：${e.message}；" +
                            "${keepAliveRetryDelayMs / 1000} 秒后原地重试"
                    )
                    continue
                }
                log("[stun] 保活探测连续失败 $consecutiveFailures 次，判定映射失效：${e.message}")
                return KeepAliveEnd.Failed
            }
        }
        return KeepAliveEnd.Stopped
    }

    private fun applyMappedAddress(refreshed: StunMappedAddress, localPort: Int) {
        val before = published
        if (before == refreshed) return
        val portChanged = before == null || refreshed.port != before.port
        updateDiagnostics {
            it.copy(
                addressChanges = it.addressChanges + 1,
                lastAddressChangeAt = System.currentTimeMillis(),
                portStable = it.portStable && !portChanged,
                publicAddress = "${refreshed.host}:${refreshed.port}",
                localPort = localPort
            )
        }
        published = refreshed
        lastPublished = refreshed
        val newUrl = "tcp://${refreshed.host}:${refreshed.port}"
        updateState(TunnelStatus.Running, newUrl, "")
        log("[stun] 已就地切换到新地址：$before → $refreshed（连接未中断，玩家需换用新地址）")
    }

    private fun handleConnection(
        client: Socket,
        targetPort: Int,
        proxyProtocol: Boolean,
        showConnLog: Boolean,
        id: Int
    ) {
        val peer = client.inetAddress
        val peerPort = client.port
        val remote = "${peer?.hostAddress}:$peerPort"
        if (showConnLog) log("[stun] 入站连接 $remote")
        var local: Socket? = null
        val closeReason = AtomicReference<String?>(null)
        try {
            client.tcpNoDelay = true
            runCatching { client.keepAlive = true }

            val clientInput: InputStream = try {
                client.soTimeout = firstByteTimeoutMs
                val buffered = PushbackInputStream(client.getInputStream(), 8)
                val first = buffered.read()
                if (first < 0) throw EOFException("对端在发送任何数据前关闭了连接")
                buffered.unread(first)
                buffered
            } finally {
                runCatching { client.soTimeout = 0 }
            }

            local = Socket()
            local.tcpNoDelay = true
            runCatching { local.keepAlive = true }
            local.connect(InetSocketAddress("127.0.0.1", targetPort), 5000)
            liveSockets.add(local)

            if (proxyProtocol) {
                val header = ProxyProtocolV2.buildHeader(peer, peerPort, targetPort)
                local.getOutputStream().write(header)
                local.getOutputStream().flush()
            }

            val target = local
            val targetInput = target.getInputStream()
            // 事件驱动等待任一方向结束（替代 50ms 轮询，零 CPU 空唤醒，立即释放套接字）
            val eitherDone = CountDownLatch(1)
            val up = thread(name = "stun-up-$id", isDaemon = true) {
                try {
                    pump(clientInput, target, upload = true, closeReason)
                } finally {
                    eitherDone.countDown()
                }
            }
            val down = thread(name = "stun-down-$id", isDaemon = true) {
                try {
                    pump(targetInput, client, upload = false, closeReason)
                } finally {
                    eitherDone.countDown()
                }
            }
            eitherDone.await()
            runCatching { client.close() }
            runCatching { target.close() }
            up.join(2000)
            down.join(2000)
        } catch (e: SocketTimeoutException) {
            idleTimeouts.incrementAndGet()
            closeReason.set("${firstByteTimeoutMs / 1000} 秒内未发送任何数据（疑似扫描器）")
            if (showConnLog) log("[stun] 丢弃 $remote：${closeReason.get()}")
            syncCounters()
        } catch (e: Throwable) {
            closeReason.compareAndSet(null, "转发失败：${e.message}")
            if (showConnLog) log("[stun] $remote 转发失败：${e.message}")
        } finally {
            liveSockets.remove(client)
            local?.let { liveSockets.remove(it) }
            runCatching { client.close() }
            runCatching { local?.close() }
            if (showConnLog) log("[stun] 断开连接 $remote（${closeReason.get() ?: "连接关闭"}）")
        }
    }

    private fun pump(
        from: InputStream,
        to: Socket,
        upload: Boolean,
        closeReason: AtomicReference<String?>
    ) {
        try {
            val output = to.getOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = from.read(buf)
                if (n < 0) {
                    closeReason.compareAndSet(null, "对端正常关闭")
                    break
                }
                output.write(buf, 0, n)
                output.flush()
                if (upload) totalUpload.addAndGet(n.toLong()) else totalDownload.addAndGet(n.toLong())
            }
        } catch (e: SocketTimeoutException) {
            closeReason.compareAndSet(null, "读超时")
        } catch (e: IOException) {
            val message = e.message.orEmpty()
            closeReason.compareAndSet(
                null,
                when {
                    message.contains("Socket closed", ignoreCase = true) -> "本地关闭"
                    message.contains("reset", ignoreCase = true) -> "对端重置连接"
                    else -> "传输中断：$message"
                }
            )
        } catch (_: Throwable) {
            closeReason.compareAndSet(null, "未知错误")
        } finally {
            runCatching { to.shutdownOutput() }
        }
    }

    // ── 速率统计 ──────────────────────────────────────────────

    private fun startSpeedTicker(myGeneration: Int) {
        speedThread = thread(name = "stun-speed", isDaemon = true) {
            while (generation.get() == myGeneration) {
                try {
                    Thread.sleep(1000)
                } catch (_: InterruptedException) {
                    return@thread
                }
                if (generation.get() != myGeneration) return@thread
                runCatching { tickSpeed() }
            }
        }
    }

    private fun tickSpeed() {
        val up = totalUpload.get()
        val down = totalDownload.get()
        val upSpeed = up - lastUpload.getAndSet(up)
        val downSpeed = down - lastDownload.getAndSet(down)
        val current = _state.value
        if (current.status != TunnelStatus.Running) return
        _state.value = current.copy(
            activeConnections = activeConnections.get(),
            totalUploadBytes = up,
            totalDownloadBytes = down,
            uploadBytesPerSecond = if (upSpeed > 0) upSpeed else 0,
            downloadBytesPerSecond = if (downSpeed > 0) downSpeed else 0
        )
        syncDiagnosticsCounters()
    }

    // ── 停止与清理 ────────────────────────────────────────────

    override suspend fun stop() {
        log("[stun] 正在停止隧道")
        generation.incrementAndGet()
        withContext(Dispatchers.IO) { teardown() }
        updateState(TunnelStatus.Stopped, "")
        log("[stun] 隧道已停止")
    }

    private fun failAndCleanup(reason: String, myGeneration: Int) {
        if (generation.get() != myGeneration) return
        teardown()
        updateState(TunnelStatus.Failed, "", reason)
        log("[stun] $reason")
    }

    private fun teardown(stopWorkers: Boolean = true) {
        val listener = serverSocket
        serverSocket = null
        listenerReusePort = false
        runCatching { listener?.close() }

        val currentHttpKa = httpKeepAlive
        httpKeepAlive = null
        runCatching { currentHttpKa?.close() }

        val currentSession = session
        session = null
        runCatching { currentSession?.close() }

        runCatching { upnpMapper.unmapAsync() }

        if (stopWorkers) {
            runThread = null
            runCatching { speedThread?.interrupt() }
            speedThread = null
        }

        val sockets = liveSockets.toList()
        liveSockets.clear()
        sockets.forEach { runCatching { it.close() } }

        published = null
        activeConnections.set(0)
    }

    private fun resetCounters() {
        totalUpload.set(0)
        totalDownload.set(0)
        lastUpload.set(0)
        lastDownload.set(0)
        activeConnections.set(0)
        idleTimeouts.set(0)
        limitRejects.set(0)
        sessionRenewals = 0
    }

    private fun sleepInterruptible(totalMs: Long, myGeneration: Int): Boolean {
        val step = 250L
        var remaining = totalMs
        while (remaining > 0) {
            if (generation.get() != myGeneration) return false
            val slice = if (remaining < step) remaining else step
            try {
                Thread.sleep(slice)
            } catch (_: InterruptedException) {
                return false
            }
            remaining -= slice
        }
        return generation.get() == myGeneration
    }

    // ── 状态更新 ──────────────────────────────────────────────

    private fun updateProbeStateKeep() {
        val current = _state.value
        _state.value = current.copy(
            isRunning = false,
            publicUrl = "",
            status = TunnelStatus.Starting,
            errorMessage = ""
        )
    }

    private fun updateState(
        status: TunnelStatus,
        publicUrl: String,
        errorMessage: String = ""
    ) {
        _state.value = TunnelState(
            isRunning = status == TunnelStatus.Running,
            publicUrl = publicUrl,
            status = status,
            errorMessage = errorMessage,
            activeType = TunnelType.Stun,
            activeConnections = if (status == TunnelStatus.Running) activeConnections.get() else 0,
            totalUploadBytes = totalUpload.get(),
            totalDownloadBytes = totalDownload.get()
        )
    }

    private fun syncCounters() {
        val current = _state.value
        if (current.status != TunnelStatus.Running) return
        _state.value = current.copy(
            activeConnections = activeConnections.get(),
            totalUploadBytes = totalUpload.get(),
            totalDownloadBytes = totalDownload.get()
        )
        syncDiagnosticsCounters()
    }

    private fun syncDiagnosticsCounters() {
        updateDiagnostics {
            it.copy(
                activeConnections = activeConnections.get(),
                idleTimeouts = idleTimeouts.get(),
                limitRejects = limitRejects.get()
            )
        }
    }

    private companion object {
        const val maxConsecutiveFailures = 3
        const val retryProbeDelayMs = 15_000L
        const val retryBindDelayMs = 5_000L
        const val rebuildDelayMs = 3_000L
        const val rebuildFastMs = 800L
        const val minStableSessionMs = 15_000L
        const val rapidSessionMs = 1_000L
        const val sessionRenewPauseMs = 1_000L
        const val renewAttempts = 3
        const val renewRetryDelayMs = 200L
        const val maxRapidRebuilds = 2
        const val keepAliveRetries = 2
        const val keepAliveRetryDelayMs = 3_000L
        const val keepAliveResponseTimeoutMs = 10_000
        const val maxProbeConcurrency = 12
        const val probeResponseTimeoutMs = 5000
        const val probeBudgetMs = 14_000L
        const val firstByteTimeoutMs = 10_000
        const val natCheckTimeoutMs = 2_500
        const val maxPreservePortCandidates = 3
        const val httpStunRecheckCycles = 6
        const val minStunRecheckGapMs = 60_000L
        const val upnpRenewIntervalMs = 20 * 60 * 1000L

        val failurePriority = listOf(
            StunFailCategory.NonPublicAddress,
            StunFailCategory.ServerRejected,
            StunFailCategory.NoMapping,
            StunFailCategory.NoResponse,
            StunFailCategory.Unreachable
        )

        private val probeThreadFactory = ThreadFactory { runnable ->
            Thread(runnable, "stun-probe").apply { isDaemon = true }
        }
    }
}

// ── 模块内纯逻辑辅助函数（便于 JVM 单测直接锁定边界） ─────────

/** 第 [index] 次（从 1 开始）轻量重连/续接是否要写日志。 */
internal fun shouldAnnounceRenewal(index: Int): Boolean =
    index <= RENEW_ANNOUNCE_FIRST || index % RENEW_ANNOUNCE_EVERY == 0

private const val RENEW_ANNOUNCE_FIRST = 3
private const val RENEW_ANNOUNCE_EVERY = 6

/**
 * 为「保本地端口重连」排序候选 STUN 服务器：
 * - 若指定了 [avoidServer]（刚断开的那台，四元组可能处于 60 秒 TIME_WAIT），把它放到队尾，
 *   优先连接其它不同目标 IP 的 STUN 服务器；
 * - 否则若 [preferredServer] 仍在当前配置列表 [servers] 中，优先尝试它，再顺次尝试其它服务器。
 */
internal fun buildPreservePortCandidates(
    servers: List<StunServer>,
    preferredServer: StunServer?,
    avoidServer: StunServer?
): List<StunServer> {
    if (servers.isEmpty()) return emptyList()
    val distinct = servers.distinct()
    if (avoidServer != null) {
        val others = distinct.filter { it != avoidServer }
        val avoided = distinct.filter { it == avoidServer }
        return others + avoided
    }
    if (preferredServer != null && preferredServer in distinct) {
        return listOf(preferredServer) + distinct.filter { it != preferredServer }
    }
    return distinct
}

/** 根据同一本地端口向两台不同 STUN 服务器拿到的映射结果，判定 NAT 映射类型。 */
internal fun classifyNatMapping(
    primary: StunMappedAddress,
    secondary: StunMappedAddress
): StunNatType = when {
    primary.host == secondary.host && primary.port == secondary.port -> StunNatType.Cone
    primary.port != secondary.port -> StunNatType.Symmetric
    else -> StunNatType.Unknown
}

/** 判断本地地址是否为 RFC 1918 局域网私有 IPv4（仅此类网络下路由器可能开启 UPnP IGD）。 */
internal fun isPrivateLanIpv4(ip: String): Boolean {
    if (!isIpv4Literal(ip)) return false
    val parts = ip.split('.').map { it.toInt() }
    val a = parts[0]
    val b = parts[1]
    return a == 10 ||
        (a == 172 && b in 16..31) ||
        (a == 192 && b == 168)
}
