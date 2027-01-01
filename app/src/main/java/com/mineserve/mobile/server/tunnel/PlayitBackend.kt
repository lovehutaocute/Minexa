package com.mineserve.mobile.server.tunnel

import android.content.Context
import android.os.Build
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.TunnelState
import com.mineserve.mobile.data.TunnelStatus
import com.mineserve.mobile.data.TunnelType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

internal data class PlayitTunnelInfo(
    val id: String,
    val name: String,
    val assignedDomain: String,
    val customDomain: String?,
    val portFrom: Int,
    val portTo: Int,
    val proto: String,
    val localPort: Int
) {
    fun formatPublicAddress(): String {
        val host = customDomain?.takeIf { it.isNotBlank() } ?: assignedDomain
        return if (portFrom == 25565 && host.endsWith("joinmc.link", ignoreCase = true)) {
            host
        } else {
            "$host:$portFrom"
        }
    }
}

internal data class PlayitRunData(
    val agentId: String,
    val accountStatus: String,
    val tunnels: List<PlayitTunnelInfo>
)

internal object PlayitParser {
    private val ANSI_REGEX = Regex("\\x1B\\[[0-9;]*[a-zA-Z]")
    private val CLAIM_URL_REGEX = Regex("""https://playit\.gg/claim/[a-zA-Z0-9_-]+""")
    private val MAPPING_ARROW_REGEX = Regex(
        """([a-zA-Z0-9_.-]+(?::[0-9]+)?)\s*=>\s*(?:127\.0\.0\.1|localhost|0\.0\.0\.0|\[::1\]|local)""",
        RegexOption.IGNORE_CASE
    )
    private val DOMAIN_ADDR_REGEX = Regex(
        """\b([a-zA-Z0-9_.-]+\.(?:ply\.gg|joinmc\.link))(?::([0-9]+))?\b""",
        RegexOption.IGNORE_CASE
    )
    private val IP_PORT_ARROW_REGEX = Regex("""\b((?:\d{1,3}\.){3}\d{1,3}):([0-9]+)\s*=>""")
    private val SECRET_TOML_REGEX = Regex("""secret(?:_key)?\s*=\s*["']([^"']+)["']""")
    private val ENV_SECRET_REGEX = Regex(
        """(?:SECRET_KEY|PLAYIT_SECRET)\s*[:=]\s*["']?([A-Za-z0-9_-]{16,})["']?""",
        RegexOption.IGNORE_CASE
    )
    private val CLI_SECRET_REGEX = Regex(
        """(?:--secret|-s)(?:=|\s+)["']?([A-Za-z0-9_-]{16,})["']?""",
        RegexOption.IGNORE_CASE
    )
    private val AGENT_KEY_HEADER_REGEX = Regex(
        """Agent-Key\s+([A-Za-z0-9_-]{16,})""",
        RegexOption.IGNORE_CASE
    )
    private val NON_TUNNEL_HOST_PREFIXES = listOf("api.", "agents.", "control.", "www.", "ping.", "ping-")

    fun stripAnsi(text: String): String = ANSI_REGEX.replace(text, "")

    fun extractClaimUrl(line: String): String? = CLAIM_URL_REGEX.find(line)?.value

    fun extractAddressFromLine(line: String): String? {
        // 忽略错误日志与普通 http/https 链接，避免把 api.playit.gg 或控制节点地址误认作玩家公网地址
        if (line.contains("http://", ignoreCase = true) ||
            line.contains("https://", ignoreCase = true) ||
            line.contains("ERROR ", ignoreCase = true) ||
            line.contains("WARN ", ignoreCase = true)
        ) {
            return MAPPING_ARROW_REGEX.find(line)?.groupValues?.get(1)
        }
        MAPPING_ARROW_REGEX.find(line)?.let { return it.groupValues[1] }
        DOMAIN_ADDR_REGEX.find(line)?.let { m ->
            val host = m.groupValues[1]
            val lower = host.lowercase()
            if (NON_TUNNEL_HOST_PREFIXES.any { lower.startsWith(it) }) return null
            val port = m.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() }
            // *.ply.gg 必须带端口才视为有效映射地址，避免控制节点域名误匹配
            if (lower.endsWith(".ply.gg") && port == null) return null
            return if (port != null) "$host:$port" else host
        }
        IP_PORT_ARROW_REGEX.find(line)?.let { m ->
            return "${m.groupValues[1]}:${m.groupValues[2]}"
        }
        return null
    }

    fun extractSecretFromToml(content: String): String? =
        SECRET_TOML_REGEX.find(content)?.groupValues?.get(1)?.trim()?.takeIf { isHeaderSafeSecret(it) }

    /**
     * 校验密钥是否可安全写入 HTTP Authorization Header（禁止换行/空格/控制字符/非 ASCII，
     * 避免 OkHttp Headers.checkNameAndValue 抛出 IllegalArgumentException）。
     */
    fun isHeaderSafeSecret(secret: String): Boolean =
        secret.isNotEmpty() && secret.all { ch -> ch.code in 0x21..0x7E }

    /**
     * 从用户输入中提取合法的单行 Playit Agent Secret Key。
     * 兼容直接粘贴纯密钥、Docker Compose 片段（含 `SECRET_KEY=...`）、`playit.toml`、
     * CLI `--secret ...` 参数或 `Agent-Key ...` 请求头。
     */
    fun normalizeSecretKey(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val candidate = ENV_SECRET_REGEX.find(trimmed)?.groupValues?.get(1)
            ?: SECRET_TOML_REGEX.find(trimmed)?.groupValues?.get(1)
            ?: CLI_SECRET_REGEX.find(trimmed)?.groupValues?.get(1)
            ?: AGENT_KEY_HEADER_REGEX.find(trimmed)?.groupValues?.get(1)
            ?: trimmed.removeSurrounding("\"").removeSurrounding("'")
        val cleaned = candidate.trim()
        return cleaned.takeIf { isHeaderSafeSecret(it) }
    }

    /**
     * 给输入框的实时清洗器：
     * - 粘贴含 `SECRET_KEY=...` / `secret_key = "..."` / `--secret ...` / `Agent-Key ...` 时立刻提取纯密钥；
     * - 含换行符但未命中已知字段时取首个非空行，避免多行内容残留；
     * - 正常手工输入时原样返回，不干扰编辑。
     */
    fun sanitizeSecretInput(raw: String): String {
        val extracted = ENV_SECRET_REGEX.find(raw)?.groupValues?.get(1)
            ?: SECRET_TOML_REGEX.find(raw)?.groupValues?.get(1)
            ?: CLI_SECRET_REGEX.find(raw)?.groupValues?.get(1)
            ?: AGENT_KEY_HEADER_REGEX.find(raw)?.groupValues?.get(1)
        if (extracted != null) {
            val cleaned = extracted.trim()
            if (isHeaderSafeSecret(cleaned)) return cleaned
        }
        if (raw.any { it == '\n' || it == '\r' }) {
            return raw.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        }
        return raw
    }

    private val jsonCodec = Json { ignoreUnknownKeys = true }

    fun parseRunData(jsonString: String): PlayitRunData? = runCatching {
        val root = jsonCodec.parseToJsonElement(jsonString).jsonObject
        if (root["status"]?.jsonPrimitive?.contentOrNull != "success") return@runCatching null
        val data = root["data"]?.jsonObject ?: return@runCatching null
        val agentId = data["agent_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val accountStatus = data["account_status"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val tunnelsArray = data["tunnels"]?.jsonArray ?: return@runCatching PlayitRunData(agentId, accountStatus, emptyList())
        val tunnelsList = buildList {
            for (elem in tunnelsArray) {
                val item = elem.jsonObject
                val disabledElem = item["disabled"]
                val isDisabled = disabledElem != null && disabledElem !is JsonNull &&
                    disabledElem.jsonPrimitive.contentOrNull != null
                if (isDisabled) continue

                val assigned = item["assigned_domain"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                val customElem = item["custom_domain"]
                val custom = if (customElem == null || customElem is JsonNull) null else customElem.jsonPrimitive.contentOrNull?.trim()
                val effectiveHost = custom?.takeIf { it.isNotBlank() } ?: assigned
                val portObj = item["port"]?.let { if (it is JsonNull) null else it.jsonObject }
                val portFrom = portObj?.get("from")?.jsonPrimitive?.intOrNull ?: 0
                val portTo = portObj?.get("to")?.jsonPrimitive?.intOrNull ?: portFrom
                if (effectiveHost.isBlank() || portFrom !in 1..65535) continue

                add(
                    PlayitTunnelInfo(
                        id = item["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        name = item["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        assignedDomain = assigned,
                        customDomain = custom,
                        portFrom = portFrom,
                        portTo = portTo,
                        proto = item["proto"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        localPort = item["local_port"]?.jsonPrimitive?.intOrNull ?: 25565
                    )
                )
            }
        }
        PlayitRunData(agentId, accountStatus, tunnelsList)
    }.getOrNull()
}

/**
 * Playit.gg 隧道后端（借鉴 devwithzachary/MineServe 的 PlayitTunnelClient）。
 *
 * 使用随 APK 打包在 `nativeLibraryDir` 的原生 `libplayit.so`（Android Bionic arm64 PIE，
 * 16KB 页对齐），无需 Termux/PRoot 与额外下载：
 * - 支持无密钥首次浏览器认领（自动捕获 `https://playit.gg/claim/...`）
 * - 支持直接填写 Agent Secret Key 免认领启动
 * - 轮询 `api.playit.gg/agents/rundata` 与解析 stdout 双通道获取所有映射的公网域名与端口
 * - 原生同时支持 TCP（Java 版）与 UDP（基岩版 / Geyser）
 */
class PlayitBackend(private val context: Context) : TunnelBackend {

    companion object {
        const val BINARY_NAME = "libplayit.so"
        const val AGENTS_DASHBOARD_URL = "https://playit.gg/account/agents"
        private const val RUNDATA_URL = "https://api.playit.gg/agents/rundata"
        private const val API_POLL_INTERVAL_MS = 2500L
        private const val RETRY_DELAY_MS = 5000L

        fun normalizeSecretKey(raw: String): String? = PlayitParser.normalizeSecretKey(raw)

        fun sanitizeSecretInput(raw: String): String = PlayitParser.sanitizeSecretInput(raw)
    }

    override val type: TunnelType = TunnelType.Playit

    private val _state = MutableStateFlow(TunnelState())
    override val state: StateFlow<TunnelState> = _state.asStateFlow()

    @Volatile
    private var log: (String) -> Unit = {}

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val stateLock = Any()

    @Volatile
    private var tunnelJob: Job? = null

    @Volatile
    internal var process: Process? = null

    /** 在持有 [stateLock] 下登记当前进程；若期间已停止则返回 false。 */
    internal fun trackProcess(proc: Process): Boolean = synchronized(stateLock) {
        if (isExplicitlyStopped.get()) {
            false
        } else {
            process = proc
            true
        }
    }

    /** 仅当当前登记的进程仍是 [owned] 时才清空引用，防止旧重连协程的 finally 误伤新启动的进程。 */
    internal fun releaseOwnedProcess(owned: Process): Boolean = synchronized(stateLock) {
        if (process !== owned) return@synchronized false
        process = null
        true
    }

    private val isExplicitlyStopped = AtomicBoolean(false)

    @Volatile
    private var startedAtMs: Long = 0L

    override fun attachLog(logger: (String) -> Unit) {
        log = logger
    }

    /** 检查是否已经保存过本地认领密钥文件。 */
    fun hasSavedSecret(): Boolean = findSecretKey("") != null

    /** 清除本地保存的 Playit 认领密钥文件（用于重新绑定账号）。 */
    fun clearSavedSecret(): Boolean {
        val file = secretConfigFile()
        return !file.exists() || file.delete()
    }

    /** 原生 Playit 二进制是否已打包在 nativeLibraryDir。 */
    fun isBinaryAvailable(): Boolean {
        val bin = binaryFile() ?: return false
        return bin.exists() && bin.canExecute()
    }

    private fun binaryFile(): File? =
        context.applicationInfo?.nativeLibraryDir?.let { File(it, BINARY_NAME) }

    private fun secretConfigFile(): File {
        val dir = File(context.filesDir, ".config/playit_gg").apply { mkdirs() }
        return File(dir, "playit.toml")
    }

    override suspend fun start(config: McConfig): Result<Unit> {
        stopInternal(emitStoppedState = false)

        val bin = binaryFile()
        if (bin == null || !bin.exists() || !bin.canExecute()) {
            val err = "未找到内置 Playit 引擎（$BINARY_NAME），请确认已安装完整 arm64 构建"
            _state.value = TunnelState(
                status = TunnelStatus.Failed,
                errorMessage = err,
                activeType = TunnelType.Playit
            )
            return Result.failure(IllegalStateException(err))
        }

        val localPort = config.localPort.takeIf { it in 1..65535 } ?: 25565
        val rawSecret = config.playitSecret.trim()
        val secret = if (rawSecret.isBlank()) {
            ""
        } else {
            PlayitParser.normalizeSecretKey(rawSecret) ?: run {
                val err = "Playit Agent Secret Key 格式无效：请填写单行密钥（或含 SECRET_KEY=... 的配置）"
                _state.value = TunnelState(
                    status = TunnelStatus.Failed,
                    errorMessage = err,
                    activeType = TunnelType.Playit
                )
                log("[playit] $err")
                return Result.failure(IllegalArgumentException(err))
            }
        }

        isExplicitlyStopped.set(false)
        startedAtMs = 0L
        _state.value = TunnelState(
            status = TunnelStatus.Starting,
            statusMessage = "正在初始化 Playit.gg 代理...",
            activeType = TunnelType.Playit
        )
        log("[playit] 正在启动 Playit.gg 代理（本地端口 $localPort）...")

        synchronized(stateLock) {
            tunnelJob?.cancel()
            tunnelJob = scope.launch {
                runPlayitLoop(bin, localPort, secret)
            }
        }
        return Result.success(Unit)
    }

    override suspend fun stop() {
        stopInternal(emitStoppedState = true)
        log("[playit] 隧道已停止")
    }

    private fun stopInternal(emitStoppedState: Boolean) {
        val jobToCancel: Job?
        val procToDestroy: Process?
        synchronized(stateLock) {
            isExplicitlyStopped.set(true)
            jobToCancel = tunnelJob
            tunnelJob = null
            procToDestroy = process
            process = null
            startedAtMs = 0L
        }
        jobToCancel?.cancel()
        destroyProcessSafely(procToDestroy)
        if (emitStoppedState) {
            _state.value = TunnelState(
                status = TunnelStatus.Stopped,
                activeType = TunnelType.Playit
            )
        }
    }

    private suspend fun CoroutineScope.runPlayitLoop(bin: File, localPort: Int, configuredSecret: String) {
        val configFile = secretConfigFile()
        var hasEstablishedSession = false

        while (isActive && !isExplicitlyStopped.get()) {
            var apiPollJob: Job? = null
            var launchedProc: Process? = null
            try {
                if (isExplicitlyStopped.get()) break

                val cmd = mutableListOf(bin.absolutePath, "--stdout")
                if (configuredSecret.isNotBlank()) {
                    cmd += "--secret"
                    cmd += configuredSecret
                } else {
                    cmd += "--secret_path"
                    cmd += configFile.absolutePath
                }
                cmd += "start"

                val pb = ProcessBuilder(cmd).apply {
                    directory(context.filesDir)
                    environment()["HOME"] = context.filesDir.absolutePath
                    environment()["TMPDIR"] = context.cacheDir.absolutePath
                    if (configuredSecret.isNotBlank()) {
                        environment()["PLAYIT_SECRET"] = configuredSecret
                    }
                    redirectErrorStream(true)
                }

                _state.value = TunnelState(
                    status = TunnelStatus.Starting,
                    statusMessage = "正在连接 Playit.gg 网络...",
                    activeType = TunnelType.Playit
                )

                val proc = pb.start()
                launchedProc = proc
                if (!trackProcess(proc)) {
                    destroyProcessSafely(proc)
                    launchedProc = null
                    break
                }

                var assignedAddress: String? = null
                var hasClaimed = configuredSecret.isNotBlank()
                val isDataPlaneRunning = AtomicBoolean(false)
                val diagnosticReason = java.util.concurrent.atomic.AtomicReference<String?>(null)

                apiPollJob = launch(Dispatchers.IO) {
                    while (isActive && !isExplicitlyStopped.get()) {
                        try {
                            val currentSecret = findSecretKey(configuredSecret)
                            if (currentSecret != null) {
                                val runData = fetchPlayitTunnels(currentSecret)
                                if (runData != null) {
                                    hasClaimed = true
                                    val dataPlaneReady = isDataPlaneRunning.get()
                                    if (runData.tunnels.isNotEmpty()) {
                                        if (!dataPlaneReady) {
                                            // 必须等待 libplayit.so 数据通道真正打通（输出 "tunnel running"）再显示公网地址，
                                            // 避免代理 UDP 5525 不可达或尚未配置完时误报"运行中"
                                            if (assignedAddress == null) {
                                                _state.value = TunnelState(
                                                    status = TunnelStatus.Starting,
                                                    statusMessage = diagnosticReason.get() ?: "Agent 已验证，正在打通 Playit 数据通道（UDP 5525）...",
                                                    activeType = TunnelType.Playit
                                                )
                                            }
                                        } else {
                                            val primary = runData.tunnels.firstOrNull { it.localPort == localPort }
                                                ?: runData.tunnels.first()
                                            val primaryAddr = primary.formatPublicAddress()
                                            val allAddrs = runData.tunnels.map { t ->
                                                val protoTag = t.proto.uppercase().takeIf { it.isNotBlank() }
                                                val addr = t.formatPublicAddress()
                                                if (protoTag != null) "$addr ($protoTag → :${t.localPort})" else addr
                                            }.distinct()

                                            if (assignedAddress != primaryAddr ||
                                                _state.value.extraAddresses != allAddrs ||
                                                _state.value.status != TunnelStatus.Running
                                            ) {
                                                if (startedAtMs == 0L) startedAtMs = System.currentTimeMillis()
                                                assignedAddress = primaryAddr
                                                log("[playit] 隧道已就绪: $primaryAddr")
                                                _state.value = TunnelState(
                                                    isRunning = true,
                                                    publicUrl = primaryAddr,
                                                    status = TunnelStatus.Running,
                                                    statusMessage = "Playit.gg 在线（${runData.tunnels.size} 条映射）",
                                                    activeType = TunnelType.Playit,
                                                    startedAtMs = startedAtMs,
                                                    extraAddresses = allAddrs
                                                )
                                            }
                                        }
                                    } else {
                                        // 账号下暂无有效隧道：如果此前曾展示过地址，立即撤回并提示前往网页端创建隧道
                                        if (assignedAddress != null || _state.value.status != TunnelStatus.Starting) {
                                            assignedAddress = null
                                            _state.value = TunnelState(
                                                status = TunnelStatus.Starting,
                                                statusMessage = "Agent 已在线：请前往 playit.gg 添加并启用本地端口 $localPort 的隧道",
                                                activeType = TunnelType.Playit
                                            )
                                        }
                                    }
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            // 轮询通道仅做状态补充，单次异常吞掉待下一轮重试，防止未捕获异常崩溃进程
                        }
                        delay(API_POLL_INTERVAL_MS)
                    }
                }

                BufferedReader(InputStreamReader(proc.inputStream, StandardCharsets.UTF_8)).use { reader ->
                    while (scope.isActive && !isExplicitlyStopped.get()) {
                        val rawLine = reader.readLine() ?: break
                        val line = PlayitParser.stripAnsi(rawLine).trim()
                        if (line.isBlank()) continue
                        log("[playit] $line")

                        if (line.contains("timeout waiting for pong", ignoreCase = true) ||
                            line.contains("failed to ping tunnel server", ignoreCase = true) ||
                            line.contains("No route to host", ignoreCase = true)
                        ) {
                            diagnosticReason.set("Playit 控制节点无响应（UDP 5525 不可达，请检查网络或开启代理 UDP 转发）")
                        }

                        if (line.contains("Got Error", ignoreCase = true) ||
                            line.contains("Failed to setup tunnel", ignoreCase = true)
                        ) {
                            isDataPlaneRunning.set(false)
                            assignedAddress = null
                            val errMsg = diagnosticReason.get() ?: "Playit 数据通道建立失败，请检查网络与 UDP 5525 连通性"
                            _state.value = TunnelState(
                                status = TunnelStatus.Starting,
                                statusMessage = errMsg,
                                activeType = TunnelType.Playit
                            )
                            continue
                        }

                        val claimUrl = PlayitParser.extractClaimUrl(line)
                        if (claimUrl != null && !hasClaimed && assignedAddress == null) {
                            hasEstablishedSession = true
                            _state.value = TunnelState(
                                status = TunnelStatus.Starting,
                                claimUrl = claimUrl,
                                statusMessage = "请在浏览器打开认领链接并批准此设备",
                                activeType = TunnelType.Playit
                            )
                            continue
                        }

                        if (line.contains("tunnel running", ignoreCase = true)) {
                            hasClaimed = true
                            hasEstablishedSession = true
                            if (isDataPlaneRunning.compareAndSet(false, true)) {
                                log("[playit] 控制通道已建立，等待分配公网地址...")
                                if (assignedAddress == null) {
                                    _state.value = TunnelState(
                                        status = TunnelStatus.Starting,
                                        statusMessage = "通道已连接，正在同步 playit.gg 隧道映射...",
                                        activeType = TunnelType.Playit
                                    )
                                }
                            }
                        } else if (!hasClaimed && isClaimApprovedLine(line)) {
                            hasClaimed = true
                            if (assignedAddress == null) {
                                _state.value = TunnelState(
                                    status = TunnelStatus.Starting,
                                    statusMessage = "设备认领成功，正在打通隧道连接...",
                                    activeType = TunnelType.Playit
                                )
                            }
                        }

                        val addrFromLine = PlayitParser.extractAddressFromLine(line)
                        if (addrFromLine != null && assignedAddress == null) {
                            hasEstablishedSession = true
                            isDataPlaneRunning.set(true)
                            if (startedAtMs == 0L) startedAtMs = System.currentTimeMillis()
                            assignedAddress = addrFromLine
                            hasClaimed = true
                            log("[playit] 已获取公网地址: $addrFromLine")
                            _state.value = TunnelState(
                                isRunning = true,
                                publicUrl = addrFromLine,
                                status = TunnelStatus.Running,
                                statusMessage = "Playit.gg 在线",
                                activeType = TunnelType.Playit,
                                startedAtMs = startedAtMs
                            )
                            continue
                        }

                        if (hasClaimed && assignedAddress == null && (
                                line.contains("0 tunnels", ignoreCase = true) ||
                                    line.contains("No tunnels configured", ignoreCase = true)
                                )
                        ) {
                            _state.value = TunnelState(
                                status = TunnelStatus.Starting,
                                statusMessage = "Agent 已在线：请前往 playit.gg 添加本地端口 $localPort 的隧道",
                                activeType = TunnelType.Playit
                            )
                        }
                    }
                }

                apiPollJob.cancel()
                val exitCode = proc.waitFor()
                log("[playit] 代理进程退出 (code=$exitCode)")

                if (isExplicitlyStopped.get()) break
                if (exitCode != 0) {
                    throw IllegalStateException(diagnosticReason.get() ?: "Playit 进程异常退出 (code=$exitCode)")
                }
            } catch (_: CancellationException) {
                break
            } catch (e: Exception) {
                if (isExplicitlyStopped.get() || !isActive) break
                val msg = e.message?.takeIf { it.isNotBlank() } ?: e::class.java.simpleName
                if (!hasEstablishedSession) {
                    log("[playit] 启动失败: $msg")
                    _state.value = TunnelState(
                        status = TunnelStatus.Failed,
                        errorMessage = msg,
                        activeType = TunnelType.Playit
                    )
                    break
                } else {
                    log("[playit] 连接中断: $msg（${RETRY_DELAY_MS / 1000}s 后重连）")
                    _state.value = TunnelState(
                        status = TunnelStatus.Starting,
                        statusMessage = "连接中断: $msg（${RETRY_DELAY_MS / 1000}s 后重连）",
                        activeType = TunnelType.Playit
                    )
                }
            } finally {
                apiPollJob?.cancel()
                val ownedProc = launchedProc
                if (ownedProc != null) {
                    releaseOwnedProcess(ownedProc)
                    destroyProcessSafely(ownedProc)
                }
            }

            if (!isActive || isExplicitlyStopped.get()) break
            delay(RETRY_DELAY_MS)
        }
    }

    private fun isClaimApprovedLine(line: String): Boolean =
        line.contains("Loaded secret", ignoreCase = true) ||
            line.contains("Registered agent", ignoreCase = true) ||
            line.contains("Agent registered", ignoreCase = true) ||
            line.contains("Authenticated with playit", ignoreCase = true) ||
            line.contains("starting up tunnel connection", ignoreCase = true) ||
            line.contains("tunnel running", ignoreCase = true) ||
            line.contains("TUNNELS", ignoreCase = true) ||
            line.contains("setup, secret written", ignoreCase = true)

    private fun findSecretKey(configuredSecret: String): String? {
        if (configuredSecret.isNotBlank()) return PlayitParser.normalizeSecretKey(configuredSecret)
        val file = secretConfigFile()
        if (!file.isFile) return null
        return runCatching {
            PlayitParser.extractSecretFromToml(file.readText())?.let(PlayitParser::normalizeSecretKey)
        }.getOrNull()
    }

    internal fun fetchPlayitTunnels(secretKey: String): PlayitRunData? {
        val safeKey = PlayitParser.normalizeSecretKey(secretKey) ?: return null
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(RUNDATA_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 8_000
                doOutput = true
                setRequestProperty("Authorization", "Agent-Key $safeKey")
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", "Mineoxa")
            }
            conn.outputStream.use { it.write("{}".toByteArray(StandardCharsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            PlayitParser.parseRunData(body)
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun destroyProcessSafely(proc: Process?) {
        if (proc == null) return
        runCatching {
            proc.destroy()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (!proc.waitFor(1500, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                    proc.destroyForcibly()
                }
            }
        }
    }
}
