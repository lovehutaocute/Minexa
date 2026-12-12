package com.mineserve.mobile.server

import android.content.Context
import com.mineserve.mobile.data.FrpProfile
import com.mineserve.mobile.data.FrpProfileKind
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.TunnelLane
import com.mineserve.mobile.data.TunnelState
import com.mineserve.mobile.data.TunnelStateAggregator
import com.mineserve.mobile.data.TunnelStatus
import com.mineserve.mobile.data.TunnelType
import com.mineserve.mobile.server.tunnel.EasyTierBackend
import com.mineserve.mobile.server.tunnel.FrpBackend
import com.mineserve.mobile.server.tunnel.MeFrpBackend
import com.mineserve.mobile.server.tunnel.PlayitBackend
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
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * 内网穿透统一管理器。
 *
 * 支持的穿透方式：
 * - **FRP 多隧道并发**（自建 frp / SakuraFrp / ME Frp）：每份 `FrpProfile` 使用独立
 *   子进程槽位与配置文件，可同时开启多条 FRP 隧道并独立启停、监控；
 * - **Playit.gg**：内置原生 `libplayit.so` 代理，支持 TCP + UDP（Java/基岩版），独立通道；
 * - **STUN 直连**：应用内 socket 打洞，独立通道；
 * - **EasyTier 组网**：App 内 VpnService + JNI 组网，独立通道。
 *
 * 以上四条通道互不抢占资源，可任意组合同时运行。
 */
class TunnelManager internal constructor(
    context: Context,
    private val logSink: (String) -> Unit = {},
    injectedBackends: Map<TunnelType, TunnelBackend>? = null,
    private val injectedFrpBackendFactory: ((FrpProfile) -> TunnelBackend)? = null
) {

    constructor(
        context: Context,
        logSink: (String) -> Unit = {}
    ) : this(context, logSink, injectedBackends = null, injectedFrpBackendFactory = null)

    internal constructor(
        context: Context,
        logSink: (String) -> Unit = {},
        injectedBackends: Map<TunnelType, TunnelBackend>? = null
    ) : this(context, logSink, injectedBackends = injectedBackends, injectedFrpBackendFactory = null)

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 内置 frpc 引擎的存储与校验。UI 层（依赖管理页）也需要它来展示/导入引擎。 */
    val frpcRuntime = FrpcRuntime(appContext)

    val frpcProcessManager = FrpcProcessManager.getInstance(appContext)

    private val stunBackendImpl: StunTunnelBackend = StunTunnelBackend()

    /** STUN 直连的实时诊断：公网地址、探测耗时、空连接回收计数。 */
    val stunDiagnostics: StateFlow<StunDiagnostics> = stunBackendImpl.diagnostics

    /**
     * 全部单实例后端映射，按类型索引。
     *
     * 保留此结构以兼容既有单元测试及旧入口 `startFrp(config)`。
     */
    private val backends: Map<TunnelType, TunnelBackend> = injectedBackends ?: mapOf(
        TunnelType.Frp to FrpBackend(frpcRuntime, frpcProcessManager),
        TunnelType.Playit to PlayitBackend(appContext),
        TunnelType.Stun to stunBackendImpl,
        TunnelType.SakuraFrp to SakuraFrpBackend(frpcRuntime, frpcProcessManager),
        TunnelType.MeFrp to MeFrpBackend(frpcRuntime, frpcProcessManager),
        TunnelType.EasyTier to EasyTierBackend(appContext)
    ).onEach { (_, backend) ->
        backend.attachLog { msg -> logSink("[tunnel] $msg") }
    }

    /** 兼容旧单路 FRP 入口的当前后端；null 表示当前未使用旧单路入口运行。 */
    @Volatile
    private var frpBackend: TunnelBackend? = null

    /** 非 FRP 通道当前已启动的后端实例（未启动过则为 null，避免首次启动前误调 stop）。 */
    private val activeBackends = ConcurrentHashMap<TunnelLane, TunnelBackend>()

    /** 多 FRP 并发隧道：每个 `FrpProfile.id` 对应独立的后端实例与状态流监听任务。 */
    private val frpProfileBackends = ConcurrentHashMap<String, TunnelBackend>()
    private val frpProfileJobs = ConcurrentHashMap<String, Job>()

    // ── 对外状态 ──────────────────────────────────────────────

    private val _frpProfileStates = MutableStateFlow<Map<String, TunnelState>>(emptyMap())

    /** 多 FRP 隧道各自实时状态（key = FrpProfile.id）。 */
    val frpProfileStates: StateFlow<Map<String, TunnelState>> = _frpProfileStates.asStateFlow()

    private val _frpState = MutableStateFlow(TunnelState())

    /** FRP 通道聚合实时状态（兼容旧调用方、自动化与概览页）。 */
    val frpState: StateFlow<TunnelState> = _frpState.asStateFlow()

    private val _playitState = MutableStateFlow(TunnelState())

    /** Playit.gg 通道实时状态。 */
    val playitState: StateFlow<TunnelState> = _playitState.asStateFlow()

    private val _stunState = MutableStateFlow(TunnelState())

    /** STUN 通道的实时状态（网络页 STUN 卡片订阅）。 */
    val stunState: StateFlow<TunnelState> = _stunState.asStateFlow()

    private val _easyTierState = MutableStateFlow(TunnelState())

    /** EasyTier 通道的实时状态（网络页组网卡片订阅）。 */
    val easyTierState: StateFlow<TunnelState> = _easyTierState.asStateFlow()

    private val _state = MutableStateFlow(TunnelState())
    val state: StateFlow<TunnelState> = _state.asStateFlow()

    init {
        backends.values.forEach { backend ->
            scope.launch {
                backend.state.collect { backendState ->
                    when (laneOf(backend)) {
                        TunnelLane.Frp ->
                            if (backend === frpBackend) publish(TunnelLane.Frp, backendState)

                        TunnelLane.Playit -> publish(TunnelLane.Playit, backendState)

                        TunnelLane.Stun -> publish(TunnelLane.Stun, backendState)

                        TunnelLane.EasyTier -> publish(TunnelLane.EasyTier, backendState)
                    }
                }
            }
        }
    }

    private fun laneOf(backend: TunnelBackend): TunnelLane = when (backend.type) {
        TunnelType.Playit -> TunnelLane.Playit
        TunnelType.Stun -> TunnelLane.Stun
        TunnelType.EasyTier -> TunnelLane.EasyTier
        else -> TunnelLane.Frp
    }

    private fun typeFor(lane: TunnelLane, config: McConfig): TunnelType = when (lane) {
        TunnelLane.Playit -> TunnelType.Playit
        TunnelLane.Stun -> TunnelType.Stun
        TunnelLane.EasyTier -> TunnelType.EasyTier
        TunnelLane.Frp -> config.tunnelType
    }

    // ── 多 FRP 隧道管理（按配置 id 独立启停、并发运行）────────────

    /**
     * 启动指定 [FrpProfile] 对应的独立 FRP 隧道。
     *
     * 不会停止其他正在运行的 FRP 配置；仅当同一 [profile.id] 已在运行时先停旧实例再重启。
     */
    suspend fun startFrpProfile(profile: FrpProfile, runtimeConfig: McConfig): Result<Unit> {
        frpProfileBackends[profile.id]?.let { runCatching { it.stop() } }
        frpProfileJobs.remove(profile.id)?.cancel()

        val backend = createFrpProfileBackend(profile)
        backend.attachLog { msg -> logSink("[tunnel] $msg") }
        frpProfileBackends[profile.id] = backend

        val job = scope.launch {
            backend.state.collect { st ->
                if (frpProfileBackends[profile.id] === backend) {
                    updateProfileState(profile.id, st)
                }
            }
        }
        frpProfileJobs[profile.id] = job
        updateProfileState(profile.id, backend.state.value)

        val result = backend.start(runtimeConfig)
        updateProfileState(profile.id, backend.state.value)

        result.onFailure { e ->
            val reason = e.message?.takeIf { it.isNotBlank() } ?: e::class.java.simpleName
            logSink("[tunnel] ${profile.name} (${profile.kind.displayName}) 启动失败: $reason")
        }
        return result
    }

    /** 停止指定的 FRP 配置隧道，不影响其他正在运行的 FRP / Bore / Playit / STUN 隧道。 */
    suspend fun stopFrpProfile(profileId: String) {
        val backend = frpProfileBackends[profileId] ?: return
        backend.stop()
        updateProfileState(profileId, backend.state.value)
    }

    /** 停止全部多 FRP 并发隧道。 */
    suspend fun stopAllFrpProfiles() {
        frpProfileBackends.keys.toList().forEach { id ->
            runCatching { stopFrpProfile(id) }
        }
    }

    /** 配置被删除时清理其对应的运行时状态与后台任务。 */
    fun removeFrpProfileState(profileId: String) {
        frpProfileJobs.remove(profileId)?.cancel()
        frpProfileBackends.remove(profileId)
        val map = _frpProfileStates.value.toMutableMap()
        if (map.remove(profileId) != null) {
            _frpProfileStates.value = map
            recomputeFrpAggregateState()
        }
    }

    private fun createFrpProfileBackend(profile: FrpProfile): TunnelBackend {
        injectedFrpBackendFactory?.let { return it(profile) }
        return when (profile.kind) {
            FrpProfileKind.CustomToml -> FrpBackend(
                runtime = frpcRuntime,
                processManager = frpcProcessManager,
                slotId = profile.id,
                logTag = profile.name
            )

            FrpProfileKind.SakuraFrp -> SakuraFrpBackend(
                runtime = frpcRuntime,
                processManager = frpcProcessManager,
                slotId = profile.id,
                logTag = profile.name
            )

            FrpProfileKind.MeFrp -> MeFrpBackend(
                runtime = frpcRuntime,
                processManager = frpcProcessManager,
                slotId = profile.id,
                logTag = profile.name
            )
        }
    }

    private fun updateProfileState(profileId: String, state: TunnelState) {
        val map = _frpProfileStates.value.toMutableMap()
        map[profileId] = state
        _frpProfileStates.value = map
        recomputeFrpAggregateState()
    }

    private fun recomputeFrpAggregateState() {
        val legacy = frpBackend?.state?.value
        val profileStates = _frpProfileStates.value.values.toList()
        val candidates = if (legacy != null) listOf(legacy) + profileStates else profileStates
        val aggregate = when {
            candidates.isEmpty() -> TunnelState()
            else -> candidates.firstOrNull { it.status == TunnelStatus.Running }
                ?: candidates.firstOrNull { it.status == TunnelStatus.Starting }
                ?: candidates.firstOrNull { it.status == TunnelStatus.Failed }
                ?: candidates.firstOrNull { it.status != TunnelStatus.Idle }
                ?: candidates.first()
        }
        publish(TunnelLane.Frp, aggregate)
    }

    // ── 单通道启停（兼容既有接口 + 新增 Bore / Playit 独立通道）──────

    /** 启动旧单路 FRP 通道（兼容既有测试与调用方）。 */
    suspend fun startFrp(config: McConfig): Result<Unit> = startOnLane(TunnelLane.Frp, config)

    /** 启动 Playit.gg 通道。 */
    suspend fun startPlayit(config: McConfig): Result<Unit> = startOnLane(TunnelLane.Playit, config)

    /** 启动 STUN 通道。 */
    suspend fun startStun(config: McConfig): Result<Unit> = startOnLane(TunnelLane.Stun, config)

    /** 启动 EasyTier 组网。 */
    suspend fun startEasyTier(config: McConfig): Result<Unit> = startOnLane(TunnelLane.EasyTier, config)

    /** 停止全部 FRP 通道（含多 FRP 并发实例与旧单路实例）。不影响 Playit / STUN / EasyTier。 */
    suspend fun stopFrp() {
        stopAllFrpProfiles()
        stopLane(TunnelLane.Frp)
    }

    /** 停止 Playit.gg 通道。 */
    suspend fun stopPlayit() = stopLane(TunnelLane.Playit)

    /** 停止 STUN 通道。 */
    suspend fun stopStun() = stopLane(TunnelLane.Stun)

    /** 停止 EasyTier 组网。 */
    suspend fun stopEasyTier() = stopLane(TunnelLane.EasyTier)

    /** EasyTier 后端实例。 */
    val easyTierBackend: EasyTierBackend?
        get() = backends[TunnelType.EasyTier] as? EasyTierBackend

    /** Playit.gg 后端实例（用于检查认领密钥与清除密钥）。 */
    val playitBackend: PlayitBackend?
        get() = backends[TunnelType.Playit] as? PlayitBackend

    fun note(message: String) = logSink("[tunnel] $message")

    /** 兼容旧入口：按 `config.tunnelType` 决定启动哪条通道。 */
    suspend fun start(config: McConfig): Result<Unit> = when (config.tunnelType) {
        TunnelType.Playit -> startPlayit(config)
        TunnelType.Stun -> startStun(config)
        TunnelType.EasyTier -> startEasyTier(config)
        else -> startFrp(config)
    }

    /** 停止全部通道（所有 FRP 隧道 + Playit + STUN + EasyTier）。 */
    suspend fun stop() {
        stopFrp()
        stopPlayit()
        stopStun()
        stopEasyTier()
    }

    private suspend fun startOnLane(lane: TunnelLane, config: McConfig): Result<Unit> {
        currentBackend(lane)?.let { runCatching { it.stop() } }

        val type = typeFor(lane, config)
        val backend = backends[type]
        if (backend == null) {
            val msg = "${type.displayName} 后端尚未实现"
            publish(
                lane,
                TunnelState(
                    status = TunnelStatus.Failed,
                    errorMessage = msg,
                    activeType = type
                )
            )
            logSink("[tunnel] 错误: $msg")
            return Result.failure(IllegalStateException(msg))
        }
        if (laneOf(backend) != lane) {
            val msg = "${type.displayName} 不属于 ${lane.name} 通道"
            logSink("[tunnel] 错误: $msg")
            return Result.failure(IllegalArgumentException(msg))
        }

        if (lane == TunnelLane.Frp) frpBackend = backend else activeBackends[lane] = backend
        publish(lane, backend.state.value)

        val result = backend.start(config)
        publish(lane, backend.state.value)

        result.onFailure { e ->
            val reason = e.message?.takeIf { it.isNotBlank() } ?: e::class.java.simpleName
            logSink("[tunnel] ${type.displayName} 启动失败: $reason")
        }
        return result
    }

    private suspend fun stopLane(lane: TunnelLane) {
        val backend = currentBackend(lane) ?: return
        backend.stop()
        if (lane == TunnelLane.Frp) {
            frpBackend = null
            if (_frpProfileStates.value.isNotEmpty()) {
                recomputeFrpAggregateState()
                return
            }
        } else {
            activeBackends.remove(lane)
        }
        publish(lane, backend.state.value)
    }

    private fun currentBackend(lane: TunnelLane): TunnelBackend? = when (lane) {
        TunnelLane.Frp -> frpBackend
        TunnelLane.Playit, TunnelLane.Stun, TunnelLane.EasyTier -> activeBackends[lane]
    }

    private fun publish(lane: TunnelLane, state: TunnelState) {
        when (lane) {
            TunnelLane.Frp -> _frpState.value = state
            TunnelLane.Playit -> _playitState.value = state
            TunnelLane.Stun -> _stunState.value = state
            TunnelLane.EasyTier -> _easyTierState.value = state
        }
        _state.value = TunnelStateAggregator.aggregate(
            frp = _frpState.value,
            playit = _playitState.value,
            stun = _stunState.value,
            easyTier = _easyTierState.value
        )
    }

    suspend fun shutdown() {
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + kotlinx.coroutines.Dispatchers.IO) {
            frpProfileBackends.values.toList().forEach { runCatching { it.stop() } }
            backends.values.toList().forEach { runCatching { it.stop() } }
        }
        frpProfileJobs.values.forEach { it.cancel() }
        frpProfileJobs.clear()
        frpProfileBackends.clear()
        activeBackends.clear()
        frpBackend = null
        scope.cancel()
    }

    fun destroy() {
        val frpSnapshot = frpProfileBackends.values.toList()
        val backendSnapshot = backends.values.toList()
        frpProfileJobs.values.forEach { it.cancel() }
        frpProfileJobs.clear()
        frpProfileBackends.clear()
        activeBackends.clear()
        frpBackend = null
        // 避免在主线程/onCleared 调用 runBlocking 导致 ANR：将底层进程停止卸载到独立 IO 协程完成
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO).launch {
            frpSnapshot.forEach { runCatching { it.stop() } }
            backendSnapshot.forEach { runCatching { it.stop() } }
        }
        scope.cancel()
    }
}
