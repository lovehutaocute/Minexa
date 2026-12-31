package com.mineserve.mobile.mcp

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.mineserve.mobile.BuildConfig
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.R
import com.mineserve.mobile.data.InstalledCore
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.ProotDistro
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.ServerPort
import com.mineserve.mobile.data.ServerRepository
import com.mineserve.mobile.data.ServerStorage
import com.mineserve.mobile.data.StartupPhase
import com.mineserve.mobile.data.StorageLocation
import com.mineserve.mobile.server.McServerController
import com.mineserve.mobile.server.PluginManager
import com.mineserve.mobile.server.PowerNukkitXConfigManager
import com.mineserve.mobile.server.ServerCoreDetector
import com.mineserve.mobile.server.ServerImportLayout
import com.mineserve.mobile.server.ServerLaunchFiles
import com.mineserve.mobile.server.ServerPropertiesManager
import com.mineserve.mobile.service.McForegroundService
import com.mineserve.mobile.ui.TerminalContainer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Collections
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** UI 展示用的近期工具调用记录 */
data class McpCallLog(
    val toolName: String,
    val ok: Boolean,
    val durationMs: Long,
    val timestampMs: Long,
    val summary: String
)

/** UI 展示用的后台任务快照 */
data class McpJobSnapshot(
    val id: String,
    val action: String,
    val state: String,
    val elapsedMs: Long,
    val summary: String
)

/** 后台任务实时详情（供 AI Agent 进度条与日志流订阅） */
data class McpJobDetail(
    val id: String,
    val action: String,
    val state: String,
    val isFinished: Boolean,
    val elapsedMs: Long,
    val summary: String,
    val lineCount: Int,
    val tailLines: List<String>
)

/**
 * 内嵌 MCP（Model Context Protocol）服务器管理器：
 *  - 收集 McConfig，按 (mcpEnabled, mcpPort, mcpToken, mcpAllowLan) 变化自动启停/重启 HTTP 服务
 *  - Streamable HTTP 传输：单端点 POST /mcp（无状态），通知返回 202，GET/DELETE 返回 405
 *  - 所有请求（OPTIONS 预检除外）需 Bearer 令牌鉴权
 *  - 带 Origin 头的请求一律拒绝：MCP 客户端是原生程序不带该头，而浏览器/DNS rebinding 必带
 *  - 工具执行桥接到 McServerController / ServerRepository / TermuxRuntime / TunnelManager 等模块
 */
class McpServerManager(
    private val app: McApplication,
    private val repo: ServerRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // 复用进程级单例 McServerController，保证生命周期与崩溃退避状态全局一致
    private val controller by lazy { app.serverController }
    private val pluginManager by lazy { PluginManager(app.termuxRuntime, app) }

    /** 长任务注册表：安装运行时、下载核心、还原快照等异步任务都在这里排队执行 */
    private val jobs by lazy { McpJobRegistry() }

    /** 扩展工具集（环境依赖、核心安装、配置、快照、世界、玩家、BDS、诊断、隧道、自动化等） */
    private val tools by lazy { McpToolRunner(app, repo, controller, pluginManager, jobs, ::startForegroundKeepAlive) }

    /** 串行化 Shell 一次性执行 */
    private val shellMutex = Mutex()

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    /** 绑定失败等原因，供 UI 展示；null 表示正常 */
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    /** 已处理的工具调用总数（供 UI 状态卡展示） */
    private val _requestCount = MutableStateFlow(0L)
    val requestCount: StateFlow<Long> = _requestCount.asStateFlow()

    /** 最近调用记录（最新在前，上限 15 条，供 UI 活动面板展示） */
    private val _recentCalls = MutableStateFlow<List<McpCallLog>>(emptyList())
    val recentCalls: StateFlow<List<McpCallLog>> = _recentCalls.asStateFlow()

    /** 获取当前后台任务列表快照（供 UI 展示） */
    fun jobsSnapshot(): List<McpJobSnapshot> = jobs.listNewestFirst().map { job ->
        McpJobSnapshot(
            id = job.id,
            action = job.action,
            state = job.state.label,
            elapsedMs = job.elapsedMs,
            summary = job.summary
        )
    }

    /** 按 ID 查询后台任务实时状态与尾部日志（供内置 AI Agent 进度追踪复用） */
    fun jobProgress(jobId: String, tailLines: Int = 40): McpJobDetail? {
        val job = jobs.get(jobId) ?: return null
        return McpJobDetail(
            id = job.id,
            action = job.action,
            state = job.state.label,
            isFinished = job.isFinished,
            elapsedMs = job.elapsedMs,
            summary = job.summary,
            lineCount = job.lineCount,
            tailLines = job.tailLines(tailLines)
        )
    }

    /** 全部内置工具定义清单（供内置 AI Agent 复用） */
    fun toolDefinitions(): List<McpToolDef> = McpToolCatalog.definitions()

    /** 检查目标服务器目录内指定相对路径是否已存在（供 AI 权限网关判定 write_file 是否构成覆盖） */
    fun serverFileExists(relPath: String, serverName: String? = null): Boolean {
        val trimmed = relPath.trim()
        if (trimmed.isEmpty()) return false
        return runCatching {
            val cfg = repo.currentConfig()
            val core = if (!serverName.isNullOrBlank()) {
                cfg.installedCores.firstOrNull { it.name.equals(serverName, true) || it.dirName.equals(serverName, true) }
            } else {
                cfg.installedCores.firstOrNull { it.name == cfg.activeCoreName } ?: cfg.installedCores.firstOrNull()
            } ?: return false
            val target = McpFileUtils.sandboxedFile(app.termuxRuntime.serverDirFor(core.dirName), trimmed)
            target.exists()
        }.getOrDefault(false)
    }

    /**
     * 应用进程内直接调用任意已注册工具（无需开启本地 MCP HTTP 端口）。
     * 专供内置 AI Agent 安全网关放行后复用同一套真实执行引擎，并同步写入调用审计记录。
     */
    suspend fun invokeToolDirect(name: String, args: JsonObject?): McpToolResult {
        val started = SystemClock.elapsedRealtime()
        val result = try {
            withContext(Dispatchers.IO) { callTool(name, args) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            McpToolResult("Tool execution failed: ${e.message ?: e.javaClass.simpleName}", isError = true)
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "direct tool '$name' ran out of memory", e)
            McpToolResult(
                "Tool execution ran out of memory; the operation was aborted. " +
                    "Try a smaller file or a more limited range.",
                isError = true
            )
        }
        val elapsed = (SystemClock.elapsedRealtime() - started).coerceAtLeast(0L)
        recordCall(name, !result.isError, elapsed, result.text)
        return result
    }

    fun clearCallLogs() {
        _recentCalls.value = emptyList()
    }

    private val lock = Any()
    private var httpServer: McpHttpServer? = null
    private var servingSpec: ServingSpec? = null

    private data class ServingSpec(val enabled: Boolean, val port: Int, val token: String, val allowLan: Boolean)

    /** 在应用启动时调用：开始观察配置并按需启停 */
    fun start() {
        scope.launch {
            repo.configFlow.collect { config -> applyConfig(config) }
        }
    }

    /** 进程退出前调用（一般无需手动调用） */
    fun shutdown() {
        scope.cancel()
        synchronized(lock) {
            httpServer?.stop()
            httpServer = null
            servingSpec = null
            _isRunning.value = false
        }
    }

    private suspend fun applyConfig(config: McConfig) {
        var token = config.mcpToken
        if (config.mcpEnabled && token.isBlank()) {
            val generated = generateToken()
            token = repo.updateAndSaveConfig { current ->
                if (current.mcpToken.isBlank()) current.copy(mcpToken = generated) else current
            }.mcpToken
        }
        val spec = ServingSpec(config.mcpEnabled, config.mcpPort, token, config.mcpAllowLan)
        synchronized(lock) {
            if (spec == servingSpec) return
            stopLocked()
            if (!spec.enabled) return
            val server = McpHttpServer(
                port = spec.port,
                preflight = { method, target, headers ->
                    preflightCheck(method, target, headers, spec.token)
                }
            ) { request -> onRequest(request, spec.token) }
            if (server.start(spec.allowLan)) {
                httpServer = server
                servingSpec = spec
                _isRunning.value = true
                _lastError.value = null
                val bindAddr = if (spec.allowLan) "0.0.0.0" else "127.0.0.1"
                Log.i(TAG, "MCP server listening on $bindAddr:${spec.port} (lan=${spec.allowLan})")
            } else {
                _lastError.value = server.lastBindError ?: "bind failed"
                Log.e(TAG, "MCP server bind failed: ${_lastError.value}")
            }
        }
    }

    private fun stopLocked() {
        httpServer?.stop()
        httpServer = null
        servingSpec = null
        _isRunning.value = false
        _lastError.value = null
    }

    // ── HTTP 处理 ─────────────────────────────────────────────

    private fun preflightCheck(
        method: String,
        target: String,
        headers: Map<String, String>,
        token: String
    ): McpHttpServer.Response? {
        if (headers.containsKey("origin")) {
            return McpHttpServer.Response.json(
                403, "{\"error\":\"requests with an Origin header are not accepted\"}"
            )
        }
        if (method == "OPTIONS") {
            return McpHttpServer.Response(
                204, McpHttpServer.Response.reasonFor(204), null, ByteArray(0), corsHeaders
            )
        }
        if (target.substringBefore('?') != MCP_PATH) {
            return McpHttpServer.Response.json(404, "{\"error\":\"not found\"}", corsHeaders)
        }
        if (!isAuthorized(headers, token)) {
            return McpHttpServer.Response.json(
                401, "{\"error\":\"unauthorized\"}",
                corsHeaders + listOf("WWW-Authenticate" to "Bearer")
            )
        }
        return null
    }

    private fun onRequest(request: McpHttpServer.Request, token: String): McpHttpServer.Response {
        if (request.headers.containsKey("origin")) {
            return McpHttpServer.Response.json(
                403, "{\"error\":\"requests with an Origin header are not accepted\"}"
            )
        }
        val path = request.path.substringBefore('?')
        if (request.method == "OPTIONS") {
            return McpHttpServer.Response(
                204, McpHttpServer.Response.reasonFor(204), null, ByteArray(0), corsHeaders
            )
        }
        if (path != MCP_PATH) {
            return McpHttpServer.Response.json(404, "{\"error\":\"not found\"}", corsHeaders)
        }
        if (!isAuthorized(request.headers, token)) {
            return McpHttpServer.Response.json(
                401, "{\"error\":\"unauthorized\"}",
                corsHeaders + listOf("WWW-Authenticate" to "Bearer")
            )
        }
        return when (request.method) {
            "POST" -> handlePost(request)
            "GET", "DELETE" -> methodNotAllowed()
            else -> methodNotAllowed()
        }
    }

    /** 常量时间比较，避免令牌时序泄露 */
    private fun isAuthorized(headers: Map<String, String>, token: String): Boolean {
        if (token.isEmpty()) return false
        val header = headers["authorization"]?.trim() ?: return false
        if (!header.startsWith("Bearer ", ignoreCase = true)) return false
        val presented = header.substring("Bearer ".length).trim()
        if (presented.isEmpty()) return false
        return MessageDigest.isEqual(presented.encodeToByteArray(), token.encodeToByteArray())
    }

    private fun handlePost(request: McpHttpServer.Request): McpHttpServer.Response {
        val text = request.body.toString(Charsets.UTF_8)
        return when (val outcome = McpProtocol.handle(text, BuildConfig.VERSION_NAME, ::executeTool)) {
            is McpOutcome.Notification ->
                McpHttpServer.Response(202, McpHttpServer.Response.reasonFor(202), null, ByteArray(0), corsHeaders)
            is McpOutcome.Response ->
                McpHttpServer.Response(
                    200, McpHttpServer.Response.reasonFor(200), "application/json; charset=utf-8",
                    outcome.body.toString().encodeToByteArray(), corsHeaders
                )
        }
    }

    private fun methodNotAllowed(): McpHttpServer.Response =
        McpHttpServer.Response.json(
            405, "{\"error\":\"method not allowed\"}",
            corsHeaders + listOf(
                "Allow" to "POST, OPTIONS",
                "Access-Control-Allow-Methods" to "POST, OPTIONS"
            )
        )

    private val corsHeaders = listOf(
        "Access-Control-Allow-Methods" to "POST, OPTIONS",
        "Access-Control-Allow-Headers" to "Content-Type, Authorization, Mcp-Session-Id, Mcp-Protocol-Version, Last-Event-ID",
        "Access-Control-Expose-Headers" to "Mcp-Session-Id",
        "Access-Control-Max-Age" to "86400"
    )

    // ── 工具实现 ───────────────────────────────────────────────

    private fun executeTool(name: String, args: JsonObject?): McpToolResult {
        val started = SystemClock.elapsedRealtime()
        val result = try {
            runBlocking { callTool(name, args) }
        } catch (e: Exception) {
            McpToolResult("Tool execution failed: ${e.message ?: e.javaClass.simpleName}", isError = true)
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "tool '$name' ran out of memory", e)
            McpToolResult(
                "Tool execution ran out of memory; the operation was aborted. " +
                    "Try a smaller file or a more limited range.",
                isError = true
            )
        }
        val elapsed = (SystemClock.elapsedRealtime() - started).coerceAtLeast(0L)
        recordCall(name, !result.isError, elapsed, result.text)
        return result
    }

    private fun recordCall(name: String, ok: Boolean, durationMs: Long, text: String) {
        val firstLine = text.lineSequence().firstOrNull()?.trim().orEmpty().take(120)
        val entry = McpCallLog(
            toolName = name,
            ok = ok,
            durationMs = durationMs,
            timestampMs = System.currentTimeMillis(),
            summary = firstLine
        )
        synchronized(lock) {
            _requestCount.value = _requestCount.value + 1L
            _recentCalls.value = (listOf(entry) + _recentCalls.value).take(MAX_CALL_LOG)
        }
    }

    private suspend fun callTool(name: String, args: JsonObject?): McpToolResult = when (name) {
        "get_server_status" -> toolServerStatus()
        "list_servers" -> toolListServers()
        "select_server" -> toolSelectServer(args)
        "start_server" -> toolStartServer(args)
        "stop_server" -> toolStopServer(args)
        "send_command" -> toolSendCommand(args)
        "get_console_logs" -> toolConsoleLogs(args)
        "run_shell_command" -> toolRunShell(args)
        "list_files" -> toolListFiles(args)
        "read_file" -> toolReadFile(args)
        "write_file" -> toolWriteFile(args)
        "edit_file" -> toolEditFile(args)
        "delete_file" -> toolDeleteFile(args)
        "rename_file" -> toolRenameFile(args)
        "make_dir" -> toolMakeDir(args)
        "upload_file" -> toolUploadFile(args)
        "extract_archive" -> toolExtractArchive(args)
        "search_files" -> toolSearchFiles(args)
        "import_server" -> toolImportServer(args)
        "search_plugins" -> toolSearchPlugins(args)
        "list_mods" -> toolListMods(args)
        "search_mods" -> toolSearchMods(args)
        "toggle_mod" -> toolToggleMod(args)
        "delete_mod" -> toolDeleteMod(args)
        else -> tools.call(name, args) ?: McpToolResult("Unknown tool: $name", isError = true)
    }

    private fun toolServerStatus(): McpToolResult {
        val config = repo.currentConfig()
        val state = repo.serverState.value
        val active = config.installedCores.firstOrNull { it.name == config.activeCoreName }
        val configuredPort = active?.let { core ->
            val props = if (core.core == ServerCore.PowerNukkitX) {
                PowerNukkitXConfigManager(app.termuxRuntime).read(core.dirName)
            } else {
                ServerPropertiesManager(app.termuxRuntime).readProperties(core.dirName)
            }
            ServerPort.resolve(props["server-port"], core.core, config.localPort)
        } ?: config.localPort

        val json = buildJsonObject {
            put("isRunning", state.isRunning)
            put("startupPhase", state.startupPhase.name)
            put("playersOnline", state.onlinePlayers)
            put("maxPlayers", state.maxPlayers)
            put("tps", state.tps)
            put("usedMemoryMb", state.usedMemoryMb)
            put("maxMemoryMb", state.maxMemoryMb)
            state.cpuPercent?.let { put("cpuPercent", it) }
            if (state.isRunning && state.runningSinceMs > 0) {
                put("uptimeSeconds", (SystemClock.elapsedRealtime() - state.runningSinceMs) / 1000L)
            }
            put("serverPort", configuredPort)
            put("localPortMirror", config.localPort)
            put("standbyActive", state.standbyActive)
            state.standbyPort?.let { put("standbyPort", it) }
            val activeJvmOpts = com.mineserve.mobile.runtime.activeMobileJvmOptimizations(
                javaVersion = config.selectedJavaVersion,
                enabled = config.mobileJvmOptimizationsEnabled
            )
            put("mobileJvmOptimizations", buildJsonObject {
                put("enabled", config.mobileJvmOptimizationsEnabled)
                put("active", buildJsonArray { activeJvmOpts.forEach { add(JsonPrimitive(it.logTag)) } })
            })
            val thermal = runCatching { app.thermalMonitor.sampleNow() }.getOrNull()
            if (thermal != null) {
                put("thermal", buildJsonObject {
                    put("level", thermal.level.name)
                    put("severity", thermal.level.severity)
                    put("throttling", thermal.isThrottling)
                    thermal.batteryTempC?.let { put("batteryTempC", it) }
                    thermal.headroom?.let { put("headroom", it) }
                })
            }
            active?.let {
                put("activeServer", buildJsonObject {
                    put("name", it.name)
                    put("dirName", it.dirName)
                    put("core", it.core.name)
                    put("version", it.version)
                    put("isBedrock", it.core.isBedrock)
                    put("location", it.location.name)
                })
            }
        }
        return McpToolResult(json.toString())
    }

    private fun toolListServers(): McpToolResult {
        val config = repo.currentConfig()
        val json = buildJsonArray {
            config.installedCores.forEach { core ->
                val dir = app.termuxRuntime.serverDirFor(core.dirName)
                add(buildJsonObject {
                    put("name", core.name)
                    put("dirName", core.dirName)
                    put("core", core.core.name)
                    put("version", core.version)
                    put("isBedrock", core.core.isBedrock)
                    put("location", core.location.name)
                    core.serverFile?.let { put("serverFile", it) }
                    put("dirExists", dir.isDirectory)
                    put("isActive", core.name == config.activeCoreName)
                })
            }
        }
        return McpToolResult(json.toString())
    }

    private suspend fun requireServer(args: JsonObject?): Pair<McConfig, InstalledCore> =
        McpServers.resolve(repo, args)

    private fun toolSelectServer(args: JsonObject?): McpToolResult {
        val wanted = stringArg(args, "server")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return McpToolResult("Missing required argument: server (see list_servers)", isError = true)
        val config = repo.currentConfig()
        val core = config.installedCores.firstOrNull { it.name.equals(wanted, ignoreCase = true) }
            ?: config.installedCores.firstOrNull { it.dirName.equals(wanted, ignoreCase = true) }
            ?: return McpToolResult(
                "Server '$wanted' not found. Installed servers: " +
                    config.installedCores.joinToString(", ") { it.name }.ifEmpty { "(none)" },
                isError = true
            )
        if (core.name == config.activeCoreName) {
            return McpToolResult("Server '${core.name}' is already active.")
        }
        repo.updateAndSaveConfig { it.copy(activeCoreName = core.name) }
        return McpToolResult("Active server switched to '${core.name}' (${core.core.displayName} ${core.version}).")
    }

    private suspend fun toolStartServer(args: JsonObject?): McpToolResult {
        if (!app.termuxRuntime.isReady()) {
            return McpToolResult("Native runtime is not ready yet. Wait for initialization or run repair_runtime(target='bootstrap').", isError = true)
        }
        val state = repo.serverState.value
        if (state.isRunning && state.startupPhase != StartupPhase.Failed) {
            return McpToolResult("Server is already running (phase: ${state.startupPhase.name}). Use get_server_status to inspect.")
        }
        val (config, core) = requireServer(args)
        if (core.location == StorageLocation.Legacy) {
            return McpToolResult(
                "Server '${core.name}' is still in Legacy private storage and must be migrated in the app UI before starting.",
                isError = true
            )
        }
        val launchConfig = if (core.name != config.activeCoreName) {
            repo.updateAndSaveConfig { it.copy(activeCoreName = core.name) }
        } else {
            config
        }
        app.termuxRuntime.selectedProotDistro = launchConfig.prootDistro
        app.termuxRuntime.selectedProotVendor = launchConfig.selectedJavaVendor

        repo.updateServerState {
            it.copy(
                isRunning = true,
                runningSinceMs = 0L,
                startupPhase = StartupPhase.PreparingEnvironment
            )
        }
        scope.launch {
            try {
                controller.start(launchConfig)
                if (repo.serverState.value.isRunning) {
                    startForegroundKeepAlive()
                }
            } catch (e: Exception) {
                repo.updateServerState {
                    it.copy(isRunning = false, runningSinceMs = 0L, startupPhase = StartupPhase.Failed)
                }
                repo.termuxRuntime.emitLog("[mcp] 启动失败: ${e.message}")
            }
        }
        val wait = McpArgs.bool(args, "wait") == true
        if (wait) {
            val timeoutSec = (McpProtocol.intArg(args, "timeout_sec") ?: 180).coerceIn(10, 600)
            val settleMs = (McpProtocol.intArg(args, "settle_ms") ?: 2000).coerceIn(0, 15_000)
            val waitRes = tools.waitForCondition(
                condition = "ready",
                timeoutSec = timeoutSec,
                pollMs = 1000,
                settleMs = settleMs,
                serverArgs = args,
                includeReadyHighlights = true
            )
            return McpToolResult(
                text = "Started '${core.name}': ${waitRes.text}",
                isError = waitRes.isError
            )
        }
        return McpToolResult("Start initiated for '${core.name}'. Tip: pass wait=true to start_server next time, or poll with wait_for_server.")
    }

    private suspend fun toolStopServer(args: JsonObject?): McpToolResult {
        val force = McpArgs.bool(args, "force") == true
        val wait = McpArgs.bool(args, "wait") == true
        if (!repo.serverState.value.isRunning) {
            return McpToolResult("Server is not running.")
        }
        if (force) {
            if (McpArgs.bool(args, "confirm") != true) {
                return McpToolResult(
                    "Refusing to force-kill the server without confirmation (may cause world data loss). Re-issue with \"force\": true, \"confirm\": true.",
                    isError = true
                )
            }
            controller.forceStop()
            return McpToolResult("Server force-stopped.")
        }
        controller.stop()
        if (wait) {
            val timeoutSec = (McpProtocol.intArg(args, "timeout_sec") ?: 60).coerceIn(5, 300)
            val waitRes = tools.waitForCondition(
                condition = "stopped",
                timeoutSec = timeoutSec,
                pollMs = 500,
                settleMs = 0,
                serverArgs = args,
                includeReadyHighlights = false
            )
            return McpToolResult(
                text = "Stop requested: ${waitRes.text}",
                isError = waitRes.isError
            )
        }
        return McpToolResult("Server stop requested.")
    }

    private suspend fun toolSendCommand(args: JsonObject?): McpToolResult {
        val commands = parseConsoleCommands(args)
        if (commands.isEmpty()) {
            return McpToolResult("Missing required argument: command (or commands array)", isError = true)
        }
        if (commands.size > MAX_BATCH_CONSOLE_COMMANDS) {
            return McpToolResult(
                "Too many commands in one batch (${commands.size} > $MAX_BATCH_CONSOLE_COMMANDS); split into smaller batches.",
                isError = true
            )
        }
        if (!repo.serverState.value.isRunning) {
            return McpToolResult("Server is not running; cannot send command.", isError = true)
        }
        val waitMs = (McpProtocol.intArg(args, "wait_ms") ?: DEFAULT_COMMAND_WAIT_MS).coerceIn(0, MAX_COMMAND_WAIT_MS)
        val delayBetweenMs = (McpProtocol.intArg(args, "delay_between_ms") ?: DEFAULT_BATCH_DELAY_MS).coerceIn(0, 1_000)

        val activeDirName = runCatching { requireServer(null).second.dirName }.getOrNull()
        val logFileBefore = activeDirName?.let { app.termuxRuntime.mcLogFileFor(it) }
        val startOffset = logFileBefore?.takeIf { it.isFile }?.length() ?: -1L

        commands.forEachIndexed { idx, cmd ->
            controller.sendCommand(cmd)
            if (idx < commands.lastIndex && delayBetweenMs > 0) {
                delay(delayBetweenMs.toLong())
            }
        }

        val header = when {
            commands.size == 1 -> "Command sent to console: ${commands.first()}"
            commands.size <= 6 -> "Sent ${commands.size} commands to console:\n" +
                commands.mapIndexed { idx, cmd -> "${idx + 1}. $cmd" }.joinToString("\n")
            else -> "Sent ${commands.size} commands to console (1: ${commands.first()} ... ${commands.size}: ${commands.last()})."
        }
        val batchNote = if (commands.size > 1) {
            "\n(All ${commands.size} commands were delivered to server stdin; async plugins like LuckPerms may finish logging remaining lines shortly — do NOT re-send the same batch.)"
        } else {
            ""
        }
        if (waitMs <= 0) {
            return McpToolResult(header + batchNote)
        }

        delay(waitMs.toLong())
        val logFileAfter = logFileBefore?.takeIf { it.isFile }
            ?: activeDirName?.let { app.termuxRuntime.mcLogFileFor(it) }
        val newLines = if (logFileAfter != null) {
            McpFileUtils.readAppendedLines(logFileAfter, startOffset, maxLines = 80)
        } else {
            emptyList()
        }
        val outputSection = if (newLines.isNotEmpty()) {
            "\n--- console output (+${newLines.size} lines, waited ${waitMs}ms) ---\n" +
                newLines.joinToString("\n")
        } else {
            "\n(no new console output captured within ${waitMs}ms)"
        }
        return McpToolResult(header + outputSection + batchNote)
    }

    private suspend fun toolConsoleLogs(args: JsonObject?): McpToolResult {
        val requested = McpProtocol.intArg(args, "lines") ?: 100
        val lines = requested.coerceIn(1, 2000)
        val (_, core) = requireServer(args)
        val logFile = app.termuxRuntime.mcLogFileFor(core.dirName)
            ?: return McpToolResult("Console log is empty (the server may never have started).")
        val recent = McpFileUtils.tailLines(logFile, lines)
        if (recent.isEmpty()) {
            return McpToolResult("Console log is empty (the server may never have started).")
        }
        val prefix = if (recent.size < lines) "" else "[last ${recent.size} lines of ${core.name}]\n"
        return McpToolResult(prefix + recent.joinToString("\n"))
    }

    // ── Shell 运行环境 ────────────────────────────────────────

    private suspend fun toolRunShell(args: JsonObject?): McpToolResult {
        val command = stringArg(args, "command")?.takeIf { it.isNotBlank() }
            ?: return McpToolResult("Missing required argument: command", isError = true)
        val containerArg = stringArg(args, "container")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "native"
        val timeoutSec = (McpProtocol.intArg(args, "timeout_sec") ?: 60).coerceIn(5, 300)
        val config = repo.currentConfig()

        val container: TerminalContainer = when (containerArg) {
            "native" -> TerminalContainer.Native
            "termux" -> {
                if (!app.termuxRuntime.isTermuxEnvReady()) {
                    return McpToolResult(
                        "The optional Termux container is not installed. Install it from the Terminal screen or use container='native' / 'proot'.",
                        isError = true
                    )
                }
                TerminalContainer.Termux
            }
            "proot" -> {
                val distroRaw = stringArg(args, "distro")?.trim()
                val distro = if (distroRaw.isNullOrEmpty()) {
                    config.prootDistro
                } else {
                    ProotDistro.entries.firstOrNull {
                        it.name.equals(distroRaw, true) || it.codename.equals(distroRaw, true)
                    } ?: return McpToolResult(
                        "Unknown distro '$distroRaw'. Use Focal or Jammy.",
                        isError = true
                    )
                }
                val st = app.termuxRuntime.prootContainerState(distro)
                if (!st.shellUsable) {
                    return McpToolResult(
                        "PRoot container ${distro.displayName} is not installed or shell is unavailable. Install a PRoot Java or initialize BDS first.",
                        isError = true
                    )
                }
                TerminalContainer.Proot(distro)
            }
            else -> return McpToolResult(
                "Unknown container '$containerArg'. Use one of: native, proot, termux.",
                isError = true
            )
        }

        val maxOutputLines = 800
        shellMutex.withLock {
            if (container == TerminalContainer.Native) {
                withContext(Dispatchers.IO) {
                    app.termuxRuntime.ensureShellRcFile(
                        config.selectedJavaVersion,
                        config.selectedJavaVendor,
                        config.jvmFlavor
                    )
                }
            }
            val output = Collections.synchronizedList(ArrayList<String>())
            val done = CompletableDeferred<Int>()
            val processRef = AtomicReference<Process?>(null)
            val aborted = AtomicBoolean(false)
            val worker = thread(start = true, isDaemon = true, name = "mcp-shell") {
                var code = Int.MIN_VALUE
                try {
                    code = app.termuxRuntime.execContainerCommand(
                        container = container,
                        command = command,
                        onProcessStarted = { proc ->
                            processRef.set(proc)
                            if (aborted.get()) {
                                processRef.getAndSet(null)?.let { app.termuxRuntime.destroyProcessTree(it) }
                            }
                        }
                    ) { line ->
                        if (output.size < maxOutputLines) output.add(line)
                    }
                } catch (e: Exception) {
                    if (!aborted.get()) output.add("[mcp] exec error: ${e.message}")
                } finally {
                    processRef.set(null)
                    done.complete(code)
                }
            }
            val exitCode = try {
                withTimeoutOrNull(timeoutSec * 1000L) { done.await() }
            } finally {
                if (!done.isCompleted) {
                    aborted.set(true)
                    processRef.getAndSet(null)?.let { app.termuxRuntime.destroyProcessTree(it) }
                    worker.interrupt()
                }
            }
            val text = synchronized(output) { output.joinToString("\n") }
            return if (exitCode != null) {
                if (text.isBlank()) McpToolResult("(no output; exit code $exitCode)")
                else McpToolResult("$text\n[exit code: $exitCode]")
            } else {
                McpToolResult(
                    "Command timed out after ${timeoutSec}s and the process tree was terminated. Partial output:\n$text",
                    isError = true
                )
            }
        }
    }

    // ── 服务器文件管理（沙盒限定在服务器目录内） ────────────────

    private suspend fun sandboxedTarget(args: JsonObject?, key: String): Pair<InstalledCore, File> {
        val (_, core) = requireServer(args)
        val rel = stringArg(args, key) ?: ""
        return core to McpFileUtils.sandboxedFile(app.termuxRuntime.serverDirFor(core.dirName), rel)
    }

    private fun requiredPath(args: JsonObject?, key: String = "path"): String? =
        stringArg(args, key)?.trim()?.takeIf { it.isNotEmpty() }

    private fun missingArg(key: String) = McpToolResult("Missing required argument: $key", isError = true)

    private suspend fun toolListFiles(args: JsonObject?): McpToolResult {
        val rel = stringArg(args, "path")?.trim().orEmpty()
        val (_, core) = requireServer(args)
        val dir = McpFileUtils.sandboxedFile(app.termuxRuntime.serverDirFor(core.dirName), rel)
        if (!dir.exists() || !dir.isDirectory) {
            return McpToolResult("Directory not found: ${rel.ifEmpty { "server root" }}", isError = true)
        }
        val entries = dir.listFiles()?.sortedWith(
            compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() }
        ) ?: emptyList()
        if (entries.isEmpty()) return McpToolResult("(empty directory)")
        val cap = 500
        val json = buildJsonArray {
            entries.take(cap).forEach { f ->
                add(buildJsonObject {
                    put("name", f.name)
                    put("type", if (f.isDirectory) "dir" else "file")
                    if (f.isFile) put("size", f.length())
                    put("modified", f.lastModified() / 1000L)
                })
            }
        }
        val note = if (entries.size > cap) "\n[showing $cap of ${entries.size} entries]" else ""
        return McpToolResult(json.toString() + note)
    }

    private suspend fun toolReadFile(args: JsonObject?): McpToolResult {
        val path = requiredPath(args) ?: return missingArg("path")
        val (_, file) = sandboxedTarget(args, "path")
        if (!file.isFile) return McpToolResult("File not found: $path", isError = true)
        val maxBytes = (McpProtocol.intArg(args, "max_bytes") ?: 131_072).coerceIn(1, 524_288)
        val tailLinesArg = McpProtocol.intArg(args, "tail_lines")?.coerceIn(1, 2_000)

        if (com.mineserve.mobile.server.SafeTextFile.isGzipTextFile(file)) {
            return try {
                val tail = com.mineserve.mobile.server.SafeTextFile.readGzipTailRaw(file, maxBytes)
                val body = if (tailLinesArg != null) {
                    tail.text.lines().takeLast(tailLinesArg).joinToString("\n")
                } else {
                    tail.text
                }
                val header = "[compressed=gzip, rawBytes=${file.length()}, scannedBytes=${tail.totalScannedBytes}, truncated=${tail.truncated}]\n"
                McpToolResult(header + body)
            } catch (e: Exception) {
                McpToolResult("Cannot read gzip file: ${e.message ?: e.javaClass.simpleName}", isError = true)
            }
        }

        if (McpFileUtils.looksBinary(file)) {
            return McpToolResult("Binary file (${file.length()} bytes); text reading is not available.", isError = true)
        }
        if (tailLinesArg != null) {
            val lines = McpFileUtils.tailLines(file, tailLinesArg)
            val joined = lines.joinToString("\n")
            val clipped = if (joined.toByteArray(Charsets.UTF_8).size > maxBytes) {
                clipUtf8ToMaxBytes(joined, maxBytes) + "\n[truncated to max_bytes=$maxBytes]"
            } else {
                joined
            }
            val header = "[tail ${lines.size} lines (${file.length()} bytes)]\n"
            return McpToolResult(header + clipped)
        }
        val startLineArg = McpProtocol.intArg(args, "start_line")
        val endLineArg = McpProtocol.intArg(args, "end_line")
        if (startLineArg != null || endLineArg != null) {
            val startLine = (startLineArg ?: 1).coerceAtLeast(1)
            val endLine = endLineArg?.coerceAtLeast(startLine)
            return McpToolResult(readFileLinesRange(file, startLine, endLine, maxBytes))
        }
        val bytes = readAtMost(file, maxBytes + 1)
        val truncated = bytes.size > maxBytes
        val text = String(bytes, 0, if (truncated) maxBytes else bytes.size, Charsets.UTF_8)
        val note = when {
            truncated -> "\n[truncated at $maxBytes of ${file.length()} bytes; pass start_line/end_line or tail_lines to read specific sections]"
            text.length > 10_000 -> "\n[file size=${file.length()} bytes; pass start_line/end_line or tail_lines if you need a specific section later]"
            else -> ""
        }
        return McpToolResult(text + note)
    }

    private fun readAtMost(file: File, limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(minOf(limit, 64 * 1024))
        val buf = ByteArray(64 * 1024)
        java.io.FileInputStream(file).use { input ->
            var remaining = limit
            while (remaining > 0) {
                val n = input.read(buf, 0, minOf(buf.size, remaining))
                if (n == -1) break
                out.write(buf, 0, n)
                remaining -= n
            }
        }
        return out.toByteArray()
    }

    private suspend fun toolWriteFile(args: JsonObject?): McpToolResult {
        val relPath = requiredPath(args) ?: return missingArg("path")
        val content = stringArg(args, "content") ?: return missingArg("content")
        val (_, file) = sandboxedTarget(args, "path")
        if (file.isDirectory) {
            return McpToolResult("Target is a directory: $relPath", isError = true)
        }
        val bytes = content.toByteArray(Charsets.UTF_8)
        if (bytes.size > 1_048_576) {
            return McpToolResult("Content too large (${bytes.size} bytes); limit is 1 MB.", isError = true)
        }
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
        return McpToolResult("Wrote ${bytes.size} bytes to $relPath.")
    }

    private suspend fun toolEditFile(args: JsonObject?): McpToolResult {
        val relPath = requiredPath(args) ?: return missingArg("path")
        val edits = parseTextEdits(args)
        if (edits.isEmpty()) {
            return McpToolResult(
                "Missing required arguments: provide old_text + new_text or non-empty edits array.",
                isError = true
            )
        }
        val (_, file) = sandboxedTarget(args, "path")
        if (!file.exists()) {
            return McpToolResult("File not found: $relPath", isError = true)
        }
        if (file.isDirectory) {
            return McpToolResult("Target is a directory: $relPath", isError = true)
        }
        if (file.length() > 1_048_576L) {
            return McpToolResult("File too large (${file.length()} bytes); edit_file limit is 1 MB.", isError = true)
        }
        if (McpFileUtils.looksBinary(file)) {
            return McpToolResult("Refusing to edit binary file: $relPath", isError = true)
        }
        val replaceAll = McpArgs.bool(args, "replace_all") == true
        val original = file.readText(Charsets.UTF_8)
        val outcome = McpFileUtils.applyTextEdits(original, edits, replaceAll).getOrElse { err ->
            return McpToolResult(err.message ?: "Failed to apply edit", isError = true)
        }
        val outBytes = outcome.updatedText.toByteArray(Charsets.UTF_8)
        if (outBytes.size > 1_048_576) {
            return McpToolResult("Resulting file too large (${outBytes.size} bytes); limit is 1 MB.", isError = true)
        }
        file.writeBytes(outBytes)
        val deltaText = if (outcome.lineDelta >= 0) "+${outcome.lineDelta}" else "${outcome.lineDelta}"
        return McpToolResult(
            "Edited $relPath: applied ${outcome.replacements} replacement(s) starting at line ${outcome.firstChangedLine} ($deltaText lines, ${outBytes.size} bytes)."
        )
    }

    private suspend fun toolDeleteFile(args: JsonObject?): McpToolResult {
        val path = requiredPath(args) ?: return missingArg("path")
        val (_, core) = requireServer(args)
        val root = app.termuxRuntime.serverDirFor(core.dirName).canonicalFile
        val target = McpFileUtils.sandboxedFile(root, path)
        if (target == root) {
            return McpToolResult("Refusing to delete the server root directory.", isError = true)
        }
        if (!target.exists()) {
            return McpToolResult("Path not found: $path", isError = true)
        }
        if (McpArgs.bool(args, "confirm") != true) {
            val kind = if (target.isDirectory) "directory and everything under it" else "file"
            return McpToolResult(
                "Refusing to delete $path ($kind) in '${core.name}' without confirmation. " +
                    "Re-issue with \"confirm\": true to proceed.",
                isError = true
            )
        }
        val removed = McpFileUtils.deleteRecursivelyCounted(target)
        return McpToolResult("Deleted $removed entr${if (removed == 1) "y" else "ies"} ($path).")
    }

    private suspend fun toolRenameFile(args: JsonObject?): McpToolResult {
        val path = requiredPath(args) ?: return missingArg("path")
        val newPath = requiredPath(args, "new_path") ?: return missingArg("new_path")
        val (_, core) = requireServer(args)
        val root = app.termuxRuntime.serverDirFor(core.dirName).canonicalFile
        val source = McpFileUtils.sandboxedFile(root, path)
        val target = McpFileUtils.sandboxedFile(root, newPath)
        if (!source.exists()) return McpToolResult("Source not found: $path", isError = true)
        if (target.exists()) return McpToolResult("Target already exists: $newPath", isError = true)
        target.parentFile?.mkdirs()
        if (!source.renameTo(target)) {
            return McpToolResult("Rename failed (cross-device or permission issue).", isError = true)
        }
        return McpToolResult("Renamed $path -> $newPath.")
    }

    private suspend fun toolMakeDir(args: JsonObject?): McpToolResult {
        val path = requiredPath(args) ?: return missingArg("path")
        val (_, file) = sandboxedTarget(args, "path")
        if (file.exists()) {
            return McpToolResult(
                if (file.isDirectory) "Directory already exists." else "A file with that name exists.",
                isError = true
            )
        }
        if (!file.mkdirs()) return McpToolResult("mkdir failed: $path", isError = true)
        return McpToolResult("Directory created: $path")
    }

    private suspend fun toolUploadFile(args: JsonObject?): McpToolResult {
        val relPath = requiredPath(args) ?: return missingArg("path")
        var payload = stringArg(args, "content_base64")?.trim() ?: return missingArg("content_base64")
        if (payload.startsWith("data:")) payload = payload.substringAfter("base64,").trim()
        if (payload.length > MAX_UPLOAD_B64_CHARS) {
            return McpToolResult(
                "Chunk too large (${payload.length} base64 chars; limit $MAX_UPLOAD_B64_CHARS). " +
                    "Split the file and send chunks with append=true.",
                isError = true
            )
        }
        val bytes = try {
            java.util.Base64.getDecoder().decode(payload.replace("\n", "").replace("\r", ""))
        } catch (e: IllegalArgumentException) {
            return McpToolResult("Invalid base64 content: ${e.message}", isError = true)
        }
        val (_, file) = sandboxedTarget(args, "path")
        if (file.isDirectory) {
            return McpToolResult("Target is a directory: $relPath", isError = true)
        }
        file.parentFile?.mkdirs()
        val append = McpArgs.bool(args, "append") ?: false
        val existing = if (append && file.exists()) file.length() else 0L
        if (existing + bytes.size > MAX_UPLOAD_TOTAL_BYTES) {
            runCatching { file.delete() }
            return McpToolResult(
                "Upload would exceed the ${MAX_UPLOAD_TOTAL_BYTES / (1024L * 1024 * 1024)} GiB per-file limit " +
                    "(existing $existing + this chunk ${bytes.size} bytes). The partial file was removed.",
                isError = true
            )
        }
        java.io.FileOutputStream(file, append).use { it.write(bytes) }
        val size = file.length()
        return McpToolResult(
            "${if (append) "Appended" else "Wrote"} ${bytes.size} bytes → $relPath (total $size bytes). " +
                "If this is a zip/tar archive you can unpack it with extract_archive."
        )
    }

    private suspend fun toolExtractArchive(args: JsonObject?): McpToolResult {
        val path = requiredPath(args) ?: return missingArg("path")
        val destRel = stringArg(args, "dest")?.trim().orEmpty()
        val (_, core) = requireServer(args)
        val root = app.termuxRuntime.serverDirFor(core.dirName).canonicalFile
        val archive = McpFileUtils.sandboxedFile(root, path)
        if (!archive.isFile) return McpToolResult("Archive not found: $path", isError = true)
        val dest = McpFileUtils.sandboxedFile(root, destRel).apply { mkdirs() }
        val stats = withContext(Dispatchers.IO) { McpArchive.extract(archive, dest) }
        return McpToolResult("${stats.describe()} → ${dest.relativeTo(root).path.ifEmpty { "server root" }}")
    }

    private suspend fun toolSearchFiles(args: JsonObject?): McpToolResult {
        val query = stringArg(args, "query")?.takeIf { it.isNotEmpty() }
            ?: return missingArg("query")
        val useRegex = McpArgs.bool(args, "regex") == true
        val ignoreCase = McpArgs.bool(args, "ignore_case") ?: true
        val maxResults = (McpProtocol.intArg(args, "max_results") ?: 50).coerceIn(1, 200)
        val regex = if (useRegex) {
            val opts = if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
            runCatching { Regex(query, opts) }.getOrElse {
                return McpToolResult("Invalid regex: ${it.message}", isError = true)
            }
        } else null

        val subPath = stringArg(args, "path")?.trim().orEmpty()
        val (_, core) = requireServer(args)
        val root = app.termuxRuntime.serverDirFor(core.dirName).canonicalFile
        val target = McpFileUtils.sandboxedFile(root, subPath)
        if (!target.exists()) {
            return McpToolResult("Path not found: ${subPath.ifEmpty { "server root" }}", isError = true)
        }
        if (target.isFile) {
            if (target.length() > MAX_SEARCH_FILE_BYTES) {
                return McpToolResult(
                    "File too large to search (${target.length()} bytes; limit $MAX_SEARCH_FILE_BYTES bytes).",
                    isError = true
                )
            }
            if (target.length() > 0L && runCatching { McpFileUtils.looksBinary(target) }.getOrDefault(true)) {
                return McpToolResult("Binary file cannot be searched: $subPath", isError = true)
            }
        }

        val matches = withContext(Dispatchers.IO) {
            searchTextInPath(
                root = root,
                target = target,
                query = query,
                regex = regex,
                ignoreCase = ignoreCase,
                maxResults = maxResults
            )
        }
        if (matches.isEmpty()) return McpToolResult("(no matches for '$query')")
        val arr = buildJsonArray { matches.forEach { add(it) } }
        return McpToolResult(arr.toString())
    }

    private suspend fun toolImportServer(args: JsonObject?): McpToolResult {
        ServerStorage.requireInternalWritable(app)
        val name = stringArg(args, "name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return missingArg("name")
        val archiveRel = requiredPath(args, "archive") ?: return missingArg("archive")
        val config = repo.currentConfig()
        if (config.installedCores.any { it.name.equals(name, ignoreCase = true) }) {
            return McpToolResult("A server named '$name' already exists.", isError = true)
        }
        val (_, stagingCore) = requireServer(null)
        val archive = McpFileUtils.sandboxedFile(
            app.termuxRuntime.serverDirFor(stagingCore.dirName), archiveRel
        )
        if (!archive.isFile) return McpToolResult("Archive not found: ${archive.name}", isError = true)
        val dirName = McServerController.dirNameForDisplayName(name)
        val target = File(app.termuxRuntime.serversDir, dirName)
        if (target.exists()) {
            return McpToolResult("Server folder '$dirName' already exists; delete it first or pick another name.", isError = true)
        }
        target.mkdirs()
        val stats = try {
            withContext(Dispatchers.IO) {
                McpArchive.extract(archive, target).also {
                    ServerImportLayout.organizeExtractedDirectory(target)
                }
            }
        } catch (e: Exception) {
            com.mineserve.mobile.data.FileOps.deleteRecursively(target)
            throw e
        }
        val detected = withContext(Dispatchers.IO) {
            ServerCoreDetector.detect(target).also { det ->
                ServerLaunchFiles.ensureLaunchFiles(target, det)
            }
        }
        val registered = InstalledCore(
            name = name,
            core = detected.core ?: ServerCore.Unknown,
            version = detected.version ?: app.getString(R.string.ver_imported),
            dirName = dirName,
            serverFile = detected.serverFile,
            location = StorageLocation.Internal
        )
        repo.updateAndSaveConfig { it.copy(installedCores = it.installedCores + registered) }
        archive.delete()
        val jarNote = if (registered.serverFile == null) {
            " No runnable entry detected — add the core file before starting."
        } else ""
        return McpToolResult(
            "Imported '${registered.name}' (${registered.core.displayName} ${registered.version}, dirName=$dirName) — " +
                stats.describe() + ".$jarNote Use select_server to switch to it."
        )
    }

    private suspend fun toolSearchPlugins(args: JsonObject?): McpToolResult {
        val query = stringArg(args, "query")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return McpToolResult("Missing required argument: query", isError = true)
        val core = runCatching { requireServer(args).second }.getOrNull()
        val mcVersion = stringArg(args, "mc_version")?.trim().takeIf { !it.isNullOrEmpty() }
            ?: core?.version.orEmpty()
        val inferredLoader = core?.let { pluginLoaderFor(it.core) } ?: "paper"
        val loader = stringArg(args, "loader")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
            ?: inferredLoader
        val source = stringArg(args, "source")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: "all"
        if (source !in setOf("all", "modrinth", "hangar")) {
            return McpToolResult("Invalid source '$source'. Use: all, modrinth, or hangar.", isError = true)
        }
        val limit = (McpProtocol.intArg(args, "limit") ?: 5).coerceIn(1, 12)
        val hangarLimit = minOf(limit, 4)
        val compatibleLoaders = PluginManager.compatibleModrinthLoaders(loader).ifEmpty { listOf("paper", "purpur", "spigot", "bukkit") }
        val hangarPlatform = hangarPlatformFor(loader)

        val (modrinthHits, hangarHits) = withTimeout(MODRINTH_TIMEOUT_MS) {
            coroutineScope {
                val modDeferred = if (source == "all" || source == "modrinth") {
                    async(Dispatchers.IO) {
                        val exact = pluginManager.searchModrinth(
                            query = query,
                            loaders = compatibleLoaders,
                            sort = "relevance",
                            projectType = "plugin",
                            mcVersion = mcVersion
                        )
                        val merged = if (exact.size >= minOf(limit, 4) || mcVersion.isBlank()) {
                            exact.take(limit)
                        } else {
                            // 补齐同平台通用插件（部分 1.21.x 插件尚未标记最新小版本号如 1.21.11，但通常可直接兼容）
                            val broad = pluginManager.searchModrinth(
                                query = query,
                                loaders = compatibleLoaders,
                                sort = "relevance",
                                projectType = "plugin",
                                mcVersion = ""
                            )
                            (exact + broad).distinctBy { it.slug.lowercase(Locale.ROOT) }.take(limit)
                        }
                        if (merged.isNotEmpty()) {
                            merged
                        } else {
                            // Modrinth 对多词查询按严格 AND 匹配，搜 "PvPManager combat log" 易返回空；拆出核心词自动兜底
                            var fallbackHits = emptyList<PluginManager.ModrinthHit>()
                            for (fallbackQuery in modrinthFallbackQueries(query)) {
                                val fb = pluginManager.searchModrinth(
                                    query = fallbackQuery,
                                    loaders = compatibleLoaders,
                                    sort = "relevance",
                                    projectType = "plugin",
                                    mcVersion = mcVersion
                                ).ifEmpty {
                                    if (mcVersion.isBlank()) emptyList()
                                    else pluginManager.searchModrinth(
                                        query = fallbackQuery,
                                        loaders = compatibleLoaders,
                                        sort = "relevance",
                                        projectType = "plugin",
                                        mcVersion = ""
                                    )
                                }
                                if (fb.isNotEmpty()) {
                                    fallbackHits = fb.take(limit)
                                    break
                                }
                            }
                            fallbackHits
                        }
                    }
                } else null
                val hangarDeferred = if (source == "all" || source == "hangar") {
                    async(Dispatchers.IO) {
                        pluginManager.searchHangar(query = query, platform = hangarPlatform, limit = hangarLimit)
                    }
                } else null
                (modDeferred?.await().orEmpty()) to (hangarDeferred?.await().orEmpty())
            }
        }

        if (modrinthHits.isEmpty() && hangarHits.isEmpty()) {
            return McpToolResult(
                "No plugin results for '$query' (MC $mcVersion, loader $loader, source=$source). " +
                    "Try a shorter English keyword, or install via install_plugin {\"github_repo\":\"owner/repo\"} or direct url."
            )
        }
        val json = buildJsonArray {
            modrinthHits.forEach { h ->
                add(buildJsonObject {
                    put("source", "modrinth")
                    put("title", h.title)
                    put("slug", h.slug)
                    put("downloads", h.downloads)
                    put("description", h.description.take(90))
                })
            }
            hangarHits.forEach { h ->
                add(buildJsonObject {
                    put("source", "hangar")
                    put("title", h.name)
                    put("hangar", h.fullSlug)
                    put("downloads", h.downloads)
                    put("description", h.description.take(90))
                })
            }
        }
        return McpToolResult(
            "$json\nInstall with install_plugin {\"slug\":\"...\"} (Modrinth), " +
                "{\"hangar\":\"owner/slug\"} (Hangar), {\"github_repo\":\"owner/repo\"} (GitHub), or {\"url\":\"https://...jar\"}."
        )
    }

    private fun pluginLoaderFor(core: ServerCore): String = when (core) {
        ServerCore.Paper, ServerCore.Leaves, ServerCore.Leaf -> "paper"
        ServerCore.Purpur -> "purpur"
        ServerCore.Spigot -> "spigot"
        ServerCore.CraftBukkit -> "bukkit"
        ServerCore.Velocity -> "velocity"
        ServerCore.BungeeCord -> "bungeecord"
        else -> "paper"
    }

    private fun hangarPlatformFor(loader: String): String = when (loader.trim().lowercase(Locale.ROOT)) {
        "velocity" -> "VELOCITY"
        "bungeecord", "waterfall" -> "WATERFALL"
        else -> "PAPER"
    }

    // ── 模组（Modrinth + 启停/删除） ─────────────────────────────

    private suspend fun toolListMods(args: JsonObject?): McpToolResult {
        val (_, core) = requireServer(args)
        val mods = pluginManager.readMods(core.dirName)
        if (mods.isEmpty()) return McpToolResult("(no mods installed)")
        val json = buildJsonArray {
            mods.forEach { m ->
                add(buildJsonObject {
                    put("fileName", m.fileName)
                    put("name", m.baseName)
                    put("size", m.sizeText)
                    put("enabled", m.isEnabled)
                })
            }
        }
        return McpToolResult(json.toString())
    }

    private suspend fun toolSearchMods(args: JsonObject?): McpToolResult {
        val query = stringArg(args, "query")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return McpToolResult("Missing required argument: query", isError = true)
        val (_, core) = requireServer(args)
        val mcVersion = stringArg(args, "mc_version")?.trim().takeIf { !it.isNullOrEmpty() } ?: core.version
        val loader = stringArg(args, "loader")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            ?: coreLoader(core.core) ?: "fabric"
        val hits = withTimeout(MODRINTH_TIMEOUT_MS) {
            withContext(Dispatchers.IO) {
                pluginManager.searchModrinth(query, listOf(loader), "relevance", projectType = "mod", mcVersion = mcVersion)
            }
        }
        if (hits.isEmpty()) {
            return McpToolResult("No results for '$query' (MC $mcVersion, loader $loader). Check the version/loader or loosen filters.")
        }
        val json = buildJsonArray {
            hits.forEach { h ->
                add(buildJsonObject {
                    put("title", h.title)
                    put("slug", h.slug)
                    put("author", h.author)
                    put("downloads", h.downloads)
                    if (h.server_side.isNotBlank()) put("serverSide", h.server_side)
                    if (h.client_side.isNotBlank()) put("clientSide", h.client_side)
                    put("description", h.description)
                })
            }
        }
        return McpToolResult("${json}\nInstall with install_mod {\"slug\": \"...\"}.")
    }

    private fun isPlainFileName(name: String): Boolean =
        name.isNotEmpty() && name != "." && name != ".." &&
            !name.contains('/') && !name.contains('\\') && !name.contains("..") && !name.contains('\u0000')

    private suspend fun toolToggleMod(args: JsonObject?): McpToolResult {
        val fileName = stringArg(args, "file_name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return missingArg("file_name")
        if (!isPlainFileName(fileName)) {
            return McpToolResult("Invalid file_name '$fileName': must be a plain file name inside mods/.", isError = true)
        }
        val (_, core) = requireServer(args)
        if (app.termuxRuntime.isMcRunningIn(core.dirName)) {
            return McpToolResult("'${core.name}' is running; stop it before toggling mods.", isError = true)
        }
        val newName = pluginManager.toggleModEnabled(fileName, core.dirName)
            ?: return McpToolResult("Mod '$fileName' not found in ${core.name}/mods.", isError = true)
        return McpToolResult("Renamed mod '$fileName' -> '$newName'.")
    }

    private suspend fun toolDeleteMod(args: JsonObject?): McpToolResult {
        val fileName = stringArg(args, "file_name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return missingArg("file_name")
        if (!isPlainFileName(fileName)) {
            return McpToolResult("Invalid file_name '$fileName': must be a plain file name inside mods/.", isError = true)
        }
        val (_, core) = requireServer(args)
        if (McpArgs.bool(args, "confirm") != true) {
            return McpToolResult(
                "Refusing to delete mod '$fileName' from '${core.name}'. Re-issue with \"confirm\": true to proceed.",
                isError = true
            )
        }
        if (app.termuxRuntime.isMcRunningIn(core.dirName)) {
            return McpToolResult("'${core.name}' is running; stop it before deleting mods.", isError = true)
        }
        val ok = pluginManager.deleteMod(fileName, core.dirName)
        return McpToolResult(
            if (ok) "Deleted mod '$fileName'." else "Mod '$fileName' not found.",
            isError = !ok
        )
    }

    private fun coreLoader(core: ServerCore): String? = when (core) {
        ServerCore.Fabric -> "fabric"
        ServerCore.Forge -> "forge"
        ServerCore.NeoForge -> "neoforge"
        ServerCore.Quilt -> "quilt"
        else -> null
    }

    private fun stringArg(args: JsonObject?, key: String): String? = McpArgs.string(args, key)

    private fun startForegroundKeepAlive() {
        try {
            val intent = Intent(app, McForegroundService::class.java)
                .setAction(McForegroundService.ACTION_START)
            app.startForegroundService(intent)
        } catch (e: Exception) {
            Log.w(TAG, "startForegroundService failed: ${e.message}")
        }
    }

    companion object {
        private const val TAG = "McpServerManager"
        private const val MCP_PATH = "/mcp"
        private const val MODRINTH_TIMEOUT_MS = 60_000L
        private const val MAX_CALL_LOG = 15

        private const val MAX_UPLOAD_B64_CHARS = 16 * 1024 * 1024
        private const val MAX_UPLOAD_TOTAL_BYTES = 4L * 1024 * 1024 * 1024
        private const val MAX_SEARCH_FILE_BYTES = 2L * 1024 * 1024
        private const val MAX_BATCH_CONSOLE_COMMANDS = 20
        private const val DEFAULT_COMMAND_WAIT_MS = 800
        private const val MAX_COMMAND_WAIT_MS = 5_000
        private const val DEFAULT_BATCH_DELAY_MS = 120
        private val SKIP_SEARCH_EXTS = setOf("jar", "zip", "tar", "gz", "xz", "bz2", "7z", "png", "jpg", "jpeg", "mca", "ldb", "dat", "so")
        private val GENERIC_PLUGIN_SEARCH_WORDS = setOf(
            "plugin", "plugins", "minecraft", "paper", "purpur", "spigot", "bukkit",
            "velocity", "bungeecord", "server", "mc", "mod", "mods", "for", "the", "and", "with"
        )

        /**
         * 当多词插件查询在 Modrinth（严格 AND 匹配）无结果时，提取最多 2 个核心词作为兜底查询。
         * 例如 `"PvPManager combat log"` -> `["PvPManager", "combat"]`。
         */
        internal fun modrinthFallbackQueries(query: String): List<String> {
            val trimmed = query.trim()
            val tokens = trimmed.split(Regex("[\\s/,+|]+"))
                .map { it.trim() }
                .filter { it.length >= 2 }
            if (tokens.size <= 1) return emptyList()
            val meaningful = tokens.filter { it.lowercase(Locale.ROOT) !in GENERIC_PLUGIN_SEARCH_WORDS }
            val pool = meaningful.ifEmpty { tokens }
            val out = LinkedHashSet<String>()
            pool.firstOrNull()?.let { out += it }
            pool.maxByOrNull { it.length }?.let { out += it }
            pool.drop(1).firstOrNull()?.let { out += it }
            return out.filterNot { it.equals(trimmed, ignoreCase = true) }.take(2)
        }

        /**
         * 在目录（递归）或单个文本文件中搜索关键词/正则，返回匹配条目列表。
         */
        internal fun searchTextInPath(
            root: File,
            target: File,
            query: String,
            regex: Regex?,
            ignoreCase: Boolean,
            maxResults: Int
        ): List<JsonObject> {
            val hits = ArrayList<JsonObject>()
            var scannedFiles = 0
            fun scanFile(f: File, checkExt: Boolean) {
                if (hits.size >= maxResults || scannedFiles >= 2000) return
                if (!f.isFile || f.length() !in 1L..MAX_SEARCH_FILE_BYTES) return
                if (java.nio.file.Files.isSymbolicLink(f.toPath())) return
                if (checkExt && f.extension.lowercase() in SKIP_SEARCH_EXTS) return
                if (runCatching { McpFileUtils.looksBinary(f) }.getOrDefault(true)) return
                scannedFiles++
                val rel = runCatching { f.relativeTo(root).path.replace('\\', '/') }.getOrDefault(f.name)
                runCatching {
                    f.bufferedReader(Charsets.UTF_8).use { reader ->
                        var lineNo = 0
                        while (hits.size < maxResults) {
                            val line = reader.readLine() ?: break
                            lineNo++
                            val matched = if (regex != null) {
                                regex.containsMatchIn(line)
                            } else {
                                line.contains(query, ignoreCase = ignoreCase)
                            }
                            if (matched) {
                                hits += buildJsonObject {
                                    put("path", rel)
                                    put("line", lineNo)
                                    put("text", line.trim().take(240))
                                }
                            }
                        }
                    }
                }
            }

            fun walk(dir: File, depth: Int) {
                if (depth > 8 || hits.size >= maxResults || scannedFiles >= 2000) return
                val children = dir.listFiles()?.sortedBy { it.name.lowercase() } ?: return
                for (f in children) {
                    if (hits.size >= maxResults || scannedFiles >= 2000) break
                    if (java.nio.file.Files.isSymbolicLink(f.toPath())) continue
                    if (f.isDirectory) {
                        val lname = f.name.lowercase()
                        if (lname == ".git" || lname == "region" || lname == "db") continue
                        walk(f, depth + 1)
                    } else {
                        scanFile(f, checkExt = true)
                    }
                }
            }

            if (target.isFile) {
                scanFile(target, checkExt = false)
            } else if (target.isDirectory) {
                walk(target, 0)
            }
            return hits
        }

        /**
         * 按 1-based 行号区间读取文本文件（受 `maxBytes` 保护），保留原始文本不加行号前缀，方便直接配合 `edit_file` 使用。
         */
        internal fun readFileLinesRange(
            file: File,
            startLine: Int,
            endLine: Int?,
            maxBytes: Int
        ): String {
            val safeStart = startLine.coerceAtLeast(1)
            val safeEnd = endLine?.coerceAtLeast(safeStart)
            val skipFullCount = file.length() > 2L * 1024 * 1024
            val selected = StringBuilder()
            var totalLines = 0
            var actualStart = 0
            var actualEnd = 0
            var byteBudgetHit = false
            var reachedEof = true
            var bytesUsed = 0

            file.bufferedReader(Charsets.UTF_8).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    totalLines++
                    if (totalLines < safeStart) continue
                    if (safeEnd != null && totalLines > safeEnd) {
                        if (skipFullCount) {
                            reachedEof = false
                            break
                        }
                        continue
                    }
                    if (byteBudgetHit) {
                        if (skipFullCount) {
                            reachedEof = false
                            break
                        }
                        continue
                    }
                    val utf8 = line.toByteArray(Charsets.UTF_8)
                    val lineBytes = utf8.size + 1
                    if (actualStart == 0 && utf8.size > maxBytes) {
                        actualStart = totalLines
                        actualEnd = totalLines
                        // 防止超长单行（如 2MB 压缩 JSON）绕过 maxBytes 撑爆上下文
                        val clipped = clipUtf8ToMaxBytes(line, maxBytes)
                        selected.append(clipped)
                        bytesUsed = maxBytes
                        byteBudgetHit = true
                        if (skipFullCount) {
                            reachedEof = false
                            break
                        }
                        continue
                    }
                    if (actualStart > 0 && bytesUsed + lineBytes > maxBytes) {
                        byteBudgetHit = true
                        if (skipFullCount) {
                            reachedEof = false
                            break
                        }
                        continue
                    }
                    if (actualStart == 0) {
                        actualStart = totalLines
                    } else {
                        selected.append('\n')
                    }
                    selected.append(line)
                    bytesUsed += lineBytes
                    actualEnd = totalLines
                }
            }

            if (totalLines == 0) {
                return "(empty file)"
            }
            if (actualStart == 0) {
                return "[start_line=$safeStart exceeds total lines ($totalLines)]"
            }
            val totalLabel = if (reachedEof) "$totalLines" else "$totalLines+"
            val hasMore = !reachedEof || actualEnd < totalLines
            val header = "[lines $actualStart-$actualEnd of $totalLabel (${file.length()} bytes)]\n"
            val footer = when {
                byteBudgetHit && actualStart == actualEnd ->
                    "\n[line $actualStart truncated to max_bytes=$maxBytes; use search_files to locate specific keys]"
                hasMore && byteBudgetHit ->
                    "\n[max_bytes=$maxBytes reached; call read_file with start_line=${actualEnd + 1} for more]"
                hasMore ->
                    "\n[more lines available: call read_file with start_line=${actualEnd + 1}]"
                else -> ""
            }
            return header + selected.toString() + footer
        }

        private fun clipUtf8ToMaxBytes(text: String, maxBytes: Int): String {
            if (maxBytes <= 0) return ""
            val sb = StringBuilder()
            var used = 0
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                val charCount = Character.charCount(cp)
                val cpBytes = when {
                    cp <= 0x7F -> 1
                    cp <= 0x7FF -> 2
                    cp <= 0xFFFF -> 3
                    else -> 4
                }
                if (used + cpBytes > maxBytes) break
                sb.appendCodePoint(cp)
                used += cpBytes
                i += charCount
            }
            return sb.toString()
        }

        /**
         * 解析 `send_command` 的单条 `command` 或批量 `commands` 数组参数。
         * 注意不按逗号拆分，以保留 `tellraw` / `execute` / `say` 等命令内部自带的逗号。
         */
        internal fun parseConsoleCommands(args: JsonObject?): List<String> {
            if (args == null) return emptyList()
            val out = mutableListOf<String>()
            McpArgs.string(args, "command")?.trim()?.takeIf { it.isNotEmpty() }?.let { out += it }
            val arr = args["commands"] as? JsonArray
            if (arr != null) {
                for (el in arr) {
                    val prim = el as? JsonPrimitive ?: continue
                    if (!prim.isString && prim.content == "null") continue
                    val cmd = prim.content.trim()
                    if (cmd.isNotEmpty()) out += cmd
                }
            }
            return out
        }

        /** 解析 `edit_file` 的单处 `old_text`/`new_text` 或批量 `edits` 数组。 */
        internal fun parseTextEdits(args: JsonObject?): List<McpFileUtils.TextEdit> {
            if (args == null) return emptyList()
            val editsArr = args["edits"] as? JsonArray
            if (editsArr != null) {
                val list = mutableListOf<McpFileUtils.TextEdit>()
                for (el in editsArr) {
                    val obj = el as? JsonObject ?: continue
                    val oldText = McpArgs.string(obj, "old_text") ?: continue
                    val newText = McpArgs.string(obj, "new_text") ?: ""
                    list += McpFileUtils.TextEdit(oldText, newText)
                }
                if (list.isNotEmpty()) return list
            }
            val oldText = McpArgs.string(args, "old_text") ?: return emptyList()
            val newText = McpArgs.string(args, "new_text") ?: ""
            return listOf(McpFileUtils.TextEdit(oldText, newText))
        }

        /** 生成 32 位十六进制访问令牌 */
        fun generateToken(): String {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}
