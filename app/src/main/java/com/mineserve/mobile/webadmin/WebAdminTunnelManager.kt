package com.mineserve.mobile.webadmin

import com.mineserve.mobile.data.FrpProfile
import com.mineserve.mobile.data.FrpProfileKind
import com.mineserve.mobile.data.FrpProfiles
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.TunnelState
import com.mineserve.mobile.data.TunnelStatus
import com.mineserve.mobile.data.WebAdminStunProfile
import com.mineserve.mobile.data.WebAdminTunnelAddress
import com.mineserve.mobile.server.tunnel.FrpBackend
import com.mineserve.mobile.server.tunnel.MeFrpBackend
import com.mineserve.mobile.server.tunnel.SakuraFrpBackend
import com.mineserve.mobile.server.tunnel.StunDiagnostics
import com.mineserve.mobile.server.tunnel.StunTunnelBackend
import com.mineserve.mobile.server.tunnel.TunnelBackend
import com.mineserve.mobile.server.tunnel.frpc.FrpcProcessManager
import com.mineserve.mobile.server.tunnel.frpc.FrpcRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * Web 管理面板专属的多隧道生命周期管理器（仅支持 FRP 与 STUN 直连）。
 *
 * 与游戏服的 [com.mineserve.mobile.server.TunnelManager] 彻底隔离：
 * - FRP 槽位使用独立前缀 `webadmin-frp-<id>`，绝不与网络页的 `FrpProfile.id` 冲突；
 * - STUN 为每条 [WebAdminStunProfile] 独立创建 [StunTunnelBackend] 实例，固定转发至
 *   `127.0.0.1:${config.webAdminPort}` 且强制关闭 `stunProxyProtocol`（保护 HTTP 协议）；
 * - 任一侧的启停或「停止全部」互不影响。
 */
class WebAdminTunnelManager internal constructor(
    private val frpcRuntime: FrpcRuntime?,
    private val frpcProcessManager: FrpcProcessManager?,
    private val logSink: (String) -> Unit = {},
    private val injectedFrpBackendFactory: ((FrpProfile, String) -> TunnelBackend)? = null,
    private val injectedStunBackendFactory: ((WebAdminStunProfile) -> TunnelBackend)? = null
) {
    constructor(
        frpcRuntime: FrpcRuntime,
        frpcProcessManager: FrpcProcessManager,
        logSink: (String) -> Unit = {}
    ) : this(
        frpcRuntime = frpcRuntime,
        frpcProcessManager = frpcProcessManager,
        logSink = logSink,
        injectedFrpBackendFactory = null,
        injectedStunBackendFactory = null
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val frpBackends = ConcurrentHashMap<String, TunnelBackend>()
    private val frpJobs = ConcurrentHashMap<String, Job>()
    private val frpLocks = ConcurrentHashMap<String, Mutex>()

    private val stunBackends = ConcurrentHashMap<String, TunnelBackend>()
    private val stunJobs = ConcurrentHashMap<String, Job>()
    private val stunDiagJobs = ConcurrentHashMap<String, Job>()
    private val stunLocks = ConcurrentHashMap<String, Mutex>()

    private fun frpMutex(profileId: String): Mutex = frpLocks.computeIfAbsent(profileId) { Mutex() }
    private fun stunMutex(profileId: String): Mutex = stunLocks.computeIfAbsent(profileId) { Mutex() }

    private val _frpStates = MutableStateFlow<Map<String, TunnelState>>(emptyMap())
    val frpStates: StateFlow<Map<String, TunnelState>> = _frpStates.asStateFlow()

    private val _stunStates = MutableStateFlow<Map<String, TunnelState>>(emptyMap())
    val stunStates: StateFlow<Map<String, TunnelState>> = _stunStates.asStateFlow()

    private val _stunDiagnostics = MutableStateFlow<Map<String, StunDiagnostics>>(emptyMap())
    val stunDiagnostics: StateFlow<Map<String, StunDiagnostics>> = _stunDiagnostics.asStateFlow()

    // ── FRP 多隧道（独立槽位 webadmin-frp-<id>） ────────────────

    suspend fun startFrp(profile: FrpProfile, config: McConfig): Result<Unit> = frpMutex(profile.id).withLock {
        val validationError = FrpProfiles.validationError(profile)
        if (validationError != null) {
            updateFrpState(
                profile.id,
                TunnelState(status = TunnelStatus.Failed, errorMessage = validationError)
            )
            return@withLock Result.failure(IllegalArgumentException(validationError))
        }

        frpJobs.remove(profile.id)?.cancel()
        frpBackends.remove(profile.id)?.let { runCatching { it.stop() } }

        val slotId = frpSlotId(profile.id)
        val backend = createFrpBackend(profile, slotId)
        backend.attachLog { msg -> logSink("[webadmin-tunnel] $msg") }
        frpBackends[profile.id] = backend

        val job = scope.launch {
            backend.state.collect { st ->
                if (frpBackends[profile.id] === backend) {
                    updateFrpState(profile.id, st)
                }
            }
        }
        frpJobs[profile.id] = job
        updateFrpState(profile.id, backend.state.value)

        val panelPort = config.webAdminPort.coerceIn(1024, 65535)
        val projected = FrpProfiles.applyTo(profile, config).copy(localPort = panelPort)
        val result = backend.start(projected)
        if (frpBackends[profile.id] === backend) {
            updateFrpState(profile.id, backend.state.value)
        }
        result.onFailure { e ->
            val reason = e.message?.takeIf { it.isNotBlank() } ?: e::class.java.simpleName
            logSink("[webadmin-tunnel] 面板 FRP「${profile.name}」启动失败: $reason")
        }
        result
    }

    suspend fun stopFrp(profileId: String) = frpMutex(profileId).withLock {
        val backend = frpBackends[profileId] ?: return@withLock
        runCatching { backend.stop() }
        if (frpBackends[profileId] === backend) {
            updateFrpState(profileId, backend.state.value)
        }
    }

    suspend fun stopAllFrp() {
        frpBackends.keys.toList().forEach { id ->
            runCatching { stopFrp(id) }
        }
    }

    fun removeFrpState(profileId: String) {
        frpJobs.remove(profileId)?.cancel()
        val old = frpBackends.remove(profileId)
        _frpStates.update { it - profileId }
        if (old != null) {
            scope.launch {
                frpMutex(profileId).withLock { runCatching { old.stop() } }
            }
        }
    }

    // ── STUN 多隧道（独立 StunTunnelBackend 实例池） ─────────────

    suspend fun startStun(profile: WebAdminStunProfile, config: McConfig): Result<Unit> = stunMutex(profile.id).withLock {
        stunJobs.remove(profile.id)?.cancel()
        stunDiagJobs.remove(profile.id)?.cancel()
        stunBackends.remove(profile.id)?.let { runCatching { it.stop() } }

        val backend = injectedStunBackendFactory?.invoke(profile) ?: StunTunnelBackend()
        backend.attachLog { msg -> logSink("[webadmin-stun:${profile.name}] $msg") }
        stunBackends[profile.id] = backend

        val job = scope.launch {
            backend.state.collect { st ->
                if (stunBackends[profile.id] === backend) {
                    updateStunState(profile.id, st)
                }
            }
        }
        stunJobs[profile.id] = job

        if (backend is StunTunnelBackend) {
            val diagJob = scope.launch {
                backend.diagnostics.collect { diag ->
                    if (stunBackends[profile.id] === backend) {
                        updateStunDiagnostics(profile.id, diag)
                    }
                }
            }
            stunDiagJobs[profile.id] = diagJob
        }

        updateStunState(profile.id, backend.state.value)

        val panelPort = config.webAdminPort.coerceIn(1024, 65535)
        val runtimeConfig = config.copy(
            localPort = panelPort,
            stunLocalPort = panelPort,
            stunProxyProtocol = false, // HTTP 面板严禁发送 PROXY protocol v2 头
            stunKeepAliveSeconds = profile.keepAliveSeconds.coerceIn(5, 300),
            stunMaxConnections = profile.maxConnections.coerceIn(4, 256),
            stunShowConnectionLog = profile.showConnectionLog,
            stunServers = profile.stunServers.trim()
        )

        val result = backend.start(runtimeConfig)
        if (stunBackends[profile.id] === backend) {
            updateStunState(profile.id, backend.state.value)
        }
        result.onFailure { e ->
            val reason = e.message?.takeIf { it.isNotBlank() } ?: e::class.java.simpleName
            logSink("[webadmin-tunnel] 面板 STUN「${profile.name}」启动失败: $reason")
        }
        result
    }

    suspend fun stopStun(profileId: String) = stunMutex(profileId).withLock {
        val backend = stunBackends[profileId] ?: return@withLock
        runCatching { backend.stop() }
        if (stunBackends[profileId] === backend) {
            updateStunState(profileId, backend.state.value)
        }
    }

    suspend fun stopAllStun() {
        stunBackends.keys.toList().forEach { id ->
            runCatching { stopStun(id) }
        }
    }

    fun removeStunState(profileId: String) {
        stunJobs.remove(profileId)?.cancel()
        stunDiagJobs.remove(profileId)?.cancel()
        val old = stunBackends.remove(profileId)
        _stunStates.update { it - profileId }
        _stunDiagnostics.update { it - profileId }
        if (old != null) {
            scope.launch {
                stunMutex(profileId).withLock { runCatching { old.stop() } }
            }
        }
    }

    suspend fun stopAll() {
        stopAllFrp()
        stopAllStun()
    }

    /** 汇总当前所有活跃的 Web 管理面板公网访问地址（仅来自独立面板 FRP / STUN 列表）。 */
    fun activePublicAddresses(config: McConfig): List<WebAdminTunnelAddress> {
        val out = mutableListOf<WebAdminTunnelAddress>()
        val frpMap = _frpStates.value
        config.webAdminFrpProfiles.forEach { profile ->
            val st = frpMap[profile.id]
            if (st?.status == TunnelStatus.Running && st.publicUrl.isNotBlank()) {
                out += WebAdminTunnelAddress(
                    profileId = profile.id,
                    profileName = profile.name,
                    kind = "FRP",
                    address = st.publicUrl.trim()
                )
            }
        }
        val stunMap = _stunStates.value
        val diagMap = _stunDiagnostics.value
        config.webAdminStunProfiles.forEach { profile ->
            val st = stunMap[profile.id]
            val addr = diagMap[profile.id]?.publicAddress?.ifBlank { st?.publicUrl.orEmpty() }
                ?: st?.publicUrl.orEmpty()
            if (st?.status == TunnelStatus.Running && addr.isNotBlank()) {
                out += WebAdminTunnelAddress(
                    profileId = profile.id,
                    profileName = profile.name,
                    kind = "STUN",
                    address = addr.trim()
                )
            }
        }
        return out
    }

    fun shutdown() {
        val frpSnap = frpBackends.values.toList()
        val stunSnap = stunBackends.values.toList()
        frpJobs.values.forEach { it.cancel() }
        stunJobs.values.forEach { it.cancel() }
        stunDiagJobs.values.forEach { it.cancel() }
        frpJobs.clear()
        stunJobs.clear()
        stunDiagJobs.clear()
        frpBackends.clear()
        stunBackends.clear()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            frpSnap.forEach { runCatching { it.stop() } }
            stunSnap.forEach { runCatching { it.stop() } }
        }
        scope.cancel()
    }

    private fun createFrpBackend(profile: FrpProfile, slotId: String): TunnelBackend {
        injectedFrpBackendFactory?.let { return it(profile, slotId) }
        val runtime = requireNotNull(frpcRuntime) { "frpcRuntime is required" }
        val proc = requireNotNull(frpcProcessManager) { "frpcProcessManager is required" }
        val tag = "Web面板·${profile.name}"
        return when (profile.kind) {
            FrpProfileKind.CustomToml -> FrpBackend(runtime, proc, slotId = slotId, logTag = tag)
            FrpProfileKind.SakuraFrp -> SakuraFrpBackend(runtime, proc, slotId = slotId, logTag = tag)
            FrpProfileKind.MeFrp -> MeFrpBackend(runtime, proc, slotId = slotId, logTag = tag)
        }
    }

    private fun updateFrpState(profileId: String, state: TunnelState) {
        _frpStates.update { it + (profileId to state) }
    }

    private fun updateStunState(profileId: String, state: TunnelState) {
        _stunStates.update { it + (profileId to state) }
    }

    private fun updateStunDiagnostics(profileId: String, diag: StunDiagnostics) {
        _stunDiagnostics.update { it + (profileId to diag) }
    }

    companion object {
        const val FRP_SLOT_PREFIX = "webadmin-frp-"

        fun frpSlotId(profileId: String): String = "$FRP_SLOT_PREFIX$profileId"
    }
}
