package com.mineserve.mobile.webadmin

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.mineserve.mobile.McApplication
import com.mineserve.mobile.ai.AiCredentialVault
import com.mineserve.mobile.data.JavaVendor
import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.PhpVersion
import com.mineserve.mobile.data.ProotDistro
import com.mineserve.mobile.data.RuntimeKind
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.ServerPort
import com.mineserve.mobile.data.ServerRepository
import com.mineserve.mobile.data.StartupPhase
import com.mineserve.mobile.data.StorageLocation
import com.mineserve.mobile.data.TunnelStatus
import com.mineserve.mobile.mcp.McpFileUtils
import com.mineserve.mobile.mcp.McpHttpServer
import com.mineserve.mobile.server.BdsEnvironmentManager
import com.mineserve.mobile.server.PowerNukkitXConfigManager
import com.mineserve.mobile.server.ServerPropertiesManager
import com.mineserve.mobile.service.McForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.InetAddress
import java.net.URLDecoder
import java.util.Locale

/**
 * 内嵌 Web 管理面板管理器（复用 [McpHttpServer] 与 [com.mineserve.mobile.mcp.McpServerManager] 的 allowLan 骨架）。
 *
 * 安全红线：
 * 1. 默认关闭，端口默认 8932（与 MCP 8931 隔离）；
 * 2. 只放行 `isPrivateAddress()` 来源（回环/LAN/链路本地/Tailscale 100.64/10/ULA），拒绝公网直连；
 * 3. **全来源（含经 frp/playit 从 127.0.0.1 转发的远程流量）强制 PIN + HttpOnly 会话 Cookie**；
 * 4. 严格只开放四项功能：看状态（在线玩家/TPS/内存）、开关服、发白名单指令、看日志尾部；
 * 5. 高风险操作（关服/重启/踢人/封禁/白名单/gamerule）强制前后端一次性 confirmToken 二次确认；
 * 6. 日志输出与面板审计日志严禁出现任何 token / PIN / Cookie / API Key。
 */
class WebAdminServerManager(
    private val app: McApplication,
    private val repo: ServerRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val controller by lazy { app.serverController }
    private val vault by lazy { AiCredentialVault(app) }
    internal val security = WebAdminSecurity()
    private val jsonCodec = Json { ignoreUnknownKeys = true }

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _activeSessions = MutableStateFlow<List<WebAdminSession>>(emptyList())
    val activeSessions: StateFlow<List<WebAdminSession>> = _activeSessions.asStateFlow()

    private val lock = Any()
    private val pinLock = Any()
    private val powerLock = Any()
    private var httpServer: McpHttpServer? = null
    private var servingSpec: ServingSpec? = null

    private data class ServingSpec(
        val enabled: Boolean,
        val port: Int,
        val allowLan: Boolean,
        val pinRevision: Int
    )

    private val cachedIndexHtml: String by lazy {
        runCatching {
            app.assets.open("webadmin/index.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrElse {
            "<!doctype html><html><body><h3>Mineoxa Web Admin asset missing</h3></body></html>"
        }
    }

    /** 读取当前 PIN（不存在时仅在 [createIfMissing] 为 true 时自动生成并加密存入 AndroidKeyStore，线程安全防竞态） */
    fun currentPin(createIfMissing: Boolean = false): String = synchronized(pinLock) {
        val existing = runCatching { vault.getSecret(VAULT_PIN_KEY) }.getOrDefault("").trim()
        if (existing.isNotEmpty() || !createIfMissing) return@synchronized existing
        val generated = WebAdminSecurity.generatePin()
        vault.putSecret(VAULT_PIN_KEY, generated)
        generated
    }

    /** 更新或随机重置 PIN，并立即踢出所有旧会话 */
    fun updatePin(newPin: String? = null): Result<String> = synchronized(pinLock) {
        runCatching {
            val clean = (newPin ?: WebAdminSecurity.generatePin()).trim()
            require(clean.length in 6..16) { "PIN 长度需为 6 至 16 位" }
            require(clean.all { it.code in 0x21..0x7E }) { "PIN 仅支持可见数字、字母与符号" }
            vault.putSecret(VAULT_PIN_KEY, clean)
            security.revokeAllSessions()
            publishSessions()
            repo.updateAndSaveConfig { it.copy(webAdminPinRevision = it.webAdminPinRevision + 1) }
            clean
        }
    }

    fun revokeAllSessions() {
        security.revokeAllSessions()
        publishSessions()
        app.termuxRuntime.emitLog("[webadmin] 已注销全部 Web 面板活跃会话")
    }

    fun start() {
        scope.launch {
            repo.configFlow.collect { cfg -> applyConfig(cfg) }
        }
    }

    fun shutdown() {
        scope.cancel()
        synchronized(lock) {
            stopLocked()
        }
    }

    private fun applyConfig(config: McConfig) {
        if (config.webAdminEnabled && currentPin(createIfMissing = false).isEmpty()) {
            runCatching { currentPin(createIfMissing = true) }.onFailure { e ->
                _lastError.value = "无法初始化安全 PIN：${e.message}"
                return
            }
        }
        val spec = ServingSpec(
            enabled = config.webAdminEnabled,
            port = config.webAdminPort.coerceIn(1024, 65535),
            allowLan = config.webAdminAllowLan,
            pinRevision = config.webAdminPinRevision
        )
        synchronized(lock) {
            if (spec == servingSpec) return
            val oldPinRev = servingSpec?.pinRevision
            stopLocked()
            if (oldPinRev != null && oldPinRev != spec.pinRevision) {
                security.revokeAllSessions()
                publishSessions()
            }
            if (!spec.enabled) return
            val server = McpHttpServer(
                port = spec.port,
                remotePreflight = { method, target, headers, remoteAddr ->
                    preflightCheck(method, target, headers, remoteAddr)
                },
                maxBodyBytes = MAX_WEBADMIN_BODY_BYTES
            ) { request ->
                handleRequest(request)
            }
            if (server.start(spec.allowLan)) {
                httpServer = server
                servingSpec = spec
                _isRunning.value = true
                _lastError.value = null
                val bindAddr = if (spec.allowLan) "0.0.0.0" else "127.0.0.1"
                Log.i(TAG, "WebAdmin listening on $bindAddr:${spec.port} (lan=${spec.allowLan})")
            } else {
                _lastError.value = server.lastBindError ?: "端口绑定失败"
                Log.e(TAG, "WebAdmin bind failed: ${_lastError.value}")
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

    private fun publishSessions() {
        _activeSessions.value = security.listActiveSessions()
    }

    /** 读取当前活跃的 Web 面板独立隧道地址（仅来自 WebAdminTunnelManager 的 FRP / STUN，与网络页完全隔离） */
    fun detectRemoteTunnelAddresses(config: McConfig): List<String> =
        runCatching {
            app.webAdminTunnelManager.activePublicAddresses(config).map { it.address }
        }.getOrDefault(emptyList())

    private fun isPanelExposedByTunnel(): Boolean =
        runCatching { detectRemoteTunnelAddresses(repo.currentConfig()).isNotEmpty() }.getOrDefault(false)

    internal data class InstalledRuntimeOption(
        val id: String,
        val runtimeKind: RuntimeKind,
        val vendor: JavaVendor?,
        val javaVersion: JavaVersion?,
        val prootDistro: ProotDistro?,
        val phpVersion: PhpVersion?,
        val label: String,
        val selected: Boolean
    )

    internal var installedRuntimesOverride: ((McConfig) -> List<InstalledRuntimeOption>)? = null
    internal var bdsReadyOverride: (() -> Boolean)? = null

    private fun isBdsEnvReady(): Boolean =
        bdsReadyOverride?.invoke() ?: runCatching {
            BdsEnvironmentManager.isReady(app.termuxRuntime.installer.rootDir)
        }.getOrDefault(false)

    private fun vendorLabel(vendor: JavaVendor): String = runCatching {
        when (vendor) {
            JavaVendor.Termux -> app.getString(com.mineserve.mobile.R.string.java_vendor_termux)
            JavaVendor.Fcl -> app.getString(com.mineserve.mobile.R.string.java_vendor_fcl)
            JavaVendor.Proot -> app.getString(com.mineserve.mobile.R.string.java_vendor_proot)
        }
    }.getOrElse { vendor.logName }

    internal fun collectInstalledRuntimes(config: McConfig): List<InstalledRuntimeOption> {
        installedRuntimesOverride?.let { return it(config) }
        val result = mutableListOf<InstalledRuntimeOption>()
        val rt = app.termuxRuntime
        for (vendor in listOf(JavaVendor.Fcl, JavaVendor.Termux)) {
            for (ver in vendor.versions) {
                val installed = runCatching { rt.isJavaInstalled(ver, vendor) }.getOrDefault(false)
                if (!installed) continue
                val selected = config.runtimeKind == RuntimeKind.Java &&
                    config.selectedJavaVendor == vendor &&
                    config.selectedJavaVersion == ver
                result += InstalledRuntimeOption(
                    id = "java:${vendor.name}:${ver.name}",
                    runtimeKind = RuntimeKind.Java,
                    vendor = vendor,
                    javaVersion = ver,
                    prootDistro = null,
                    phpVersion = null,
                    label = "${vendorLabel(vendor)} · ${ver.displayName}",
                    selected = selected
                )
            }
        }
        for (distro in ProotDistro.entries) {
            for (ver in distro.availableJavaVersions) {
                val installed = runCatching { rt.isJavaReadyForDistro(ver, distro) }.getOrDefault(false)
                if (!installed) continue
                val selected = config.runtimeKind == RuntimeKind.Java &&
                    config.selectedJavaVendor == JavaVendor.Proot &&
                    config.prootDistro == distro &&
                    config.selectedJavaVersion == ver
                result += InstalledRuntimeOption(
                    id = "java:Proot:${distro.name}:${ver.name}",
                    runtimeKind = RuntimeKind.Java,
                    vendor = JavaVendor.Proot,
                    javaVersion = ver,
                    prootDistro = distro,
                    phpVersion = null,
                    label = "PRoot (${distro.shortName}) · ${ver.displayName}",
                    selected = selected
                )
            }
        }
        val installedPhps = runCatching { rt.installedPhpVersions() }.getOrDefault(emptySet())
        for (phpVer in PhpVersion.entries) {
            if (phpVer !in installedPhps) continue
            val selected = config.runtimeKind == RuntimeKind.Php && config.selectedPhpVersion == phpVer
            result += InstalledRuntimeOption(
                id = "php:${phpVer.name}",
                runtimeKind = RuntimeKind.Php,
                vendor = null,
                javaVersion = null,
                prootDistro = null,
                phpVersion = phpVer,
                label = "${phpVer.displayName} (PocketMine)",
                selected = selected
            )
        }
        return result
    }

    // ── Preflight（读请求体之前强制网络访问控制与鉴权） ─────────────

    internal fun preflightCheck(
        method: String,
        target: String,
        headers: Map<String, String>,
        remoteAddress: InetAddress?
    ): McpHttpServer.Response? {
        if (!WebAdminSecurity.isPrivateAddress(remoteAddress)) {
            return McpHttpServer.Response.json(
                403,
                """{"error":"forbidden: private/LAN or tunnel access only"}""",
                SECURITY_HEADERS
            )
        }
        val path = target.substringBefore('?')
        if (method == "POST" && !WebAdminSecurity.isAllowedOrigin(headers["origin"], headers["host"])) {
            return McpHttpServer.Response.json(
                403,
                """{"error":"forbidden: cross-origin request blocked"}""",
                SECURITY_HEADERS
            )
        }
        if (method == "GET" && (path == "/" || path == "/index.html" || path == "/api/auth/state")) {
            return null
        }
        if (method == "POST" && path == "/api/login") {
            return null
        }
        // 免 PIN 状态查看模式开启时，仅允许无 Cookie 访问只读 GET /api/status；
        // 其余全部接口（包括 /api/logs 及所有写操作）一律严格要求有效 PIN 会话。
        if (method == "GET" && path == "/api/status" && repo.currentConfig().webAdminGuestStatusEnabled) {
            return null
        }
        val cookieToken = WebAdminSecurity.extractCookie(headers["cookie"])
        val session = security.validateSession(cookieToken)
        if (session == null) {
            return McpHttpServer.Response.json(
                401,
                """{"error":"unauthorized: PIN login required"}""",
                SECURITY_HEADERS
            )
        }
        if (method == "POST" && headers[WebAdminSecurity.PANEL_CSRF_HEADER] != "1") {
            return McpHttpServer.Response.json(
                403,
                """{"error":"missing panel confirmation header"}""",
                SECURITY_HEADERS
            )
        }
        return null
    }

    // ── 主路由分发（状态/环境/开关服/白名单指令/脱敏日志） ───────────

    internal fun handleRequest(request: McpHttpServer.Request): McpHttpServer.Response {
        val path = request.path.substringBefore('?')
        val query = parseQuery(request.path.substringAfter('?', ""))
        val method = request.method

        if (method == "GET" && (path == "/" || path == "/index.html")) {
            return McpHttpServer.Response.html(200, cachedIndexHtml, SECURITY_HEADERS + HTML_CSP_HEADERS)
        }
        if (method == "GET" && path == "/api/auth/state") {
            return handleAuthState(request)
        }
        if (method == "POST" && path == "/api/login") {
            return handleLogin(request)
        }

        val cookieToken = WebAdminSecurity.extractCookie(request.headers["cookie"])
        val session = security.validateSession(cookieToken)

        if (method == "GET" && path == "/api/status") {
            if (session != null || repo.currentConfig().webAdminGuestStatusEnabled) {
                return handleStatus(session, request)
            }
            return McpHttpServer.Response.json(401, """{"error":"unauthorized"}""", SECURITY_HEADERS)
        }

        if (session == null) {
            return McpHttpServer.Response.json(401, """{"error":"unauthorized"}""", SECURITY_HEADERS)
        }

        return when {
            method == "POST" && path == "/api/logout" -> handleLogout(cookieToken)
            method == "POST" && path == "/api/confirm" -> handleIssueConfirm(request, session)
            method == "POST" && path == "/api/server/start" -> handleServerStart(session)
            method == "POST" && path == "/api/server/stop" -> handleServerStop(request, session)
            method == "POST" && path == "/api/server/restart" -> handleServerRestart(request, session)
            method == "POST" && path == "/api/core/select" -> handleCoreSelect(request, session)
            method == "POST" && path == "/api/runtime/select" -> handleRuntimeSelect(request, session)
            method == "POST" && path == "/api/command" -> handleCommand(request, session)
            method == "GET" && path == "/api/logs" -> handleLogs(query)
            else -> McpHttpServer.Response.json(404, """{"error":"endpoint not found"}""", SECURITY_HEADERS)
        }
    }

    private fun handleAuthState(request: McpHttpServer.Request): McpHttpServer.Response {
        val config = repo.currentConfig()
        val cookieToken = WebAdminSecurity.extractCookie(request.headers["cookie"])
        val session = security.validateSession(cookieToken)
        val (_, rateKeys) = WebAdminSecurity.buildRateKeys(request.remoteAddress, request.headers)
        val isRemote = WebAdminSecurity.isRemoteAccess(request.remoteAddress, request.headers, isPanelExposedByTunnel())
        val accessMode = when {
            session != null -> "admin"
            config.webAdminGuestStatusEnabled -> "guest"
            else -> "login_required"
        }
        val payload = buildJsonObject {
            put("authorized", session != null)
            put("guestStatusEnabled", config.webAdminGuestStatusEnabled)
            put("accessMode", accessMode)
            put("retryAfterSec", security.lockLeftSec(rateKeys))
            put("triesLeft", security.triesLeft(rateKeys))
            put("remoteAccess", session?.isRemote ?: isRemote)
            put("allowedCommands", buildJsonArray {
                WebAdminCommandPolicy.ALL_ALLOWED_DISPLAY.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
            })
        }
        return McpHttpServer.Response.json(200, payload.toString(), SECURITY_HEADERS)
    }

    private fun handleLogin(request: McpHttpServer.Request): McpHttpServer.Response {
        val bodyJson = parseJsonObject(request.body)
        val pin = bodyJson?.get("pin")?.jsonPrimitive?.contentOrNull.orEmpty()
        val (displayIp, rateKeys) = WebAdminSecurity.buildRateKeys(request.remoteAddress, request.headers)
        val isRemote = WebAdminSecurity.isRemoteAccess(request.remoteAddress, request.headers, isPanelExposedByTunnel())
        val expectedPin = currentPin(createIfMissing = false)
        return when (val res = security.login(pin, expectedPin, displayIp, rateKeys, isRemote)) {
            is WebAdminSecurity.LoginResult.Success -> {
                publishSessions()
                val sourceTag = if (isRemote) "远程" else "局域网"
                app.termuxRuntime.emitLog("[webadmin] 登录成功（$sourceTag · $displayIp）")
                val maxAgeSec = ((res.session.expiresAtMs - res.session.createdAtMs) / 1000L).coerceAtLeast(60L)
                val secureFlag = if (request.headers["x-forwarded-proto"].equals("https", ignoreCase = true)) "; Secure" else ""
                val cookie = "${WebAdminSecurity.SESSION_COOKIE_NAME}=${res.session.token}; Path=/; HttpOnly; SameSite=Strict; Max-Age=$maxAgeSec$secureFlag"
                val json = buildJsonObject {
                    put("ok", true)
                    put("remoteAccess", isRemote)
                }
                McpHttpServer.Response.json(200, json.toString(), SECURITY_HEADERS + ("Set-Cookie" to cookie))
            }
            is WebAdminSecurity.LoginResult.Locked -> {
                runCatching { Thread.sleep(400L) }
                app.termuxRuntime.emitLog("[webadmin] 登录被锁定（$displayIp · ${res.retryAfterSec}s）")
                val json = buildJsonObject {
                    put("ok", false)
                    put("error", res.message)
                    put("retryAfterSec", res.retryAfterSec)
                }
                McpHttpServer.Response.json(429, json.toString(), SECURITY_HEADERS)
            }
            is WebAdminSecurity.LoginResult.InvalidPin -> {
                runCatching { Thread.sleep(400L) }
                val json = buildJsonObject {
                    put("ok", false)
                    put("error", res.message)
                    put("triesLeft", res.triesLeft)
                    put("retryAfterSec", res.retryAfterSec)
                }
                McpHttpServer.Response.json(403, json.toString(), SECURITY_HEADERS)
            }
        }
    }

    private fun handleLogout(cookieToken: String?): McpHttpServer.Response {
        security.invalidateSession(cookieToken)
        publishSessions()
        val clearCookie = "${WebAdminSecurity.SESSION_COOKIE_NAME}=; Path=/; HttpOnly; SameSite=Strict; Max-Age=0"
        return McpHttpServer.Response.json(200, """{"ok":true}""", SECURITY_HEADERS + ("Set-Cookie" to clearCookie))
    }

    private fun handleIssueConfirm(request: McpHttpServer.Request, session: WebAdminSession): McpHttpServer.Response {
        val bodyJson = parseJsonObject(request.body)
        val action = bodyJson?.get("action")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val command = bodyJson?.get("command")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val (payloadKey, summary) = when (action) {
            ACTION_STOP -> "stop" to "确认优雅关闭 Minecraft 服务器？当前在线 ${repo.serverState.value.onlinePlayers} 人"
            ACTION_RESTART -> "restart" to "确认重启 Minecraft 服务器？当前在线 ${repo.serverState.value.onlinePlayers} 人"
            ACTION_COMMAND -> {
                when (val check = WebAdminCommandPolicy.evaluate(command)) {
                    is CommandCheckResult.Denied ->
                        return McpHttpServer.Response.json(403, jsonError(check.reason), SECURITY_HEADERS)
                    is CommandCheckResult.Allowed ->
                        check.normalizedCommand to "确认执行高风险指令：${check.normalizedCommand}"
                }
            }
            ACTION_CORE_SELECT -> {
                if (repo.serverState.value.isRunning) {
                    return McpHttpServer.Response.json(409, jsonError("服务器运行中无法切换核心，请先停服"), SECURITY_HEADERS)
                }
                val coreName = bodyJson?.get("coreName")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (coreName.isEmpty()) {
                    return McpHttpServer.Response.json(400, jsonError("缺少目标核心名称"), SECURITY_HEADERS)
                }
                val target = repo.currentConfig().installedCores.firstOrNull {
                    it.name == coreName && it.location == StorageLocation.Internal
                } ?: return McpHttpServer.Response.json(400, jsonError("未找到可用的已安装核心：$coreName"), SECURITY_HEADERS)
                target.name to "确认切换服务器核心为「${target.name}」（${target.core.displayName} ${target.version}）？"
            }
            ACTION_RUNTIME_SELECT -> {
                if (repo.serverState.value.isRunning) {
                    return McpHttpServer.Response.json(409, jsonError("服务器运行中无法切换运行依赖，请先停服"), SECURITY_HEADERS)
                }
                val matched = resolveRequestedRuntime(bodyJson, repo.currentConfig())
                    ?: return McpHttpServer.Response.json(
                        400,
                        jsonError("所选运行依赖尚未安装，请先在 App「依赖与环境管理」中安装"),
                        SECURITY_HEADERS
                    )
                matched.id to "确认切换运行依赖为「${matched.label}」？"
            }
            else -> return McpHttpServer.Response.json(400, jsonError("不支持的确认操作类型"), SECURITY_HEADERS)
        }
        val challenge = security.issueConfirmation(session, action, payloadKey, summary)
        val resp = buildJsonObject {
            put("ok", true)
            put("confirmToken", challenge.token)
            put("summary", challenge.summary)
            put("expiresInSec", 30)
        }
        return McpHttpServer.Response.json(200, resp.toString(), SECURITY_HEADERS)
    }

    private fun resolveRequestedRuntime(bodyJson: JsonObject?, config: McConfig): InstalledRuntimeOption? {
        val requestedId = bodyJson?.get("id")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val reqKind = bodyJson?.get("runtimeKind")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val reqVendor = bodyJson?.get("vendor")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val reqVersion = bodyJson?.get("version")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val reqDistro = bodyJson?.get("prootDistro")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val installed = collectInstalledRuntimes(config)
        return installed.firstOrNull { opt ->
            if (requestedId.isNotEmpty()) {
                opt.id == requestedId
            } else {
                val kindOk = opt.runtimeKind.name.equals(reqKind, ignoreCase = true)
                when (opt.runtimeKind) {
                    RuntimeKind.Php -> kindOk && opt.phpVersion?.name.equals(reqVersion, ignoreCase = true)
                    RuntimeKind.Java -> kindOk &&
                        opt.vendor?.name.equals(reqVendor, ignoreCase = true) &&
                        opt.javaVersion?.name.equals(reqVersion, ignoreCase = true) &&
                        (opt.vendor != JavaVendor.Proot || opt.prootDistro?.name.equals(reqDistro, ignoreCase = true))
                }
            }
        }
    }

    // ── ① 看状态（在线玩家 / TPS / 内存；核心与已安装依赖清单仅登录后返回） ────

    private fun handleStatus(
        session: WebAdminSession?,
        request: McpHttpServer.Request
    ): McpHttpServer.Response {
        val config = repo.currentConfig()
        val state = repo.serverState.value
        val isAdmin = session != null

        val uptimeSec = if (state.isRunning && state.runningSinceMs > 0L) {
            ((SystemClock.elapsedRealtime() - state.runningSinceMs) / 1000L).coerceAtLeast(0L)
        } else 0L

        val isRemote = session?.isRemote
            ?: WebAdminSecurity.isRemoteAccess(request.remoteAddress, request.headers, isPanelExposedByTunnel())

        val json = buildJsonObject {
            put("readOnly", !isAdmin)
            put("accessMode", if (isAdmin) "admin" else "guest")
            put("isRunning", state.isRunning)
            put("startupPhase", state.startupPhase.name)
            put("startupPhaseLabel", state.startupPhase.label)
            put("startupProgress", state.startupPhase.progress)
            put("playersOnline", state.onlinePlayers)
            put("maxPlayers", state.maxPlayers)
            put("tps", state.tps)
            put("usedMemoryMb", state.usedMemoryMb)
            put("maxMemoryMb", state.maxMemoryMb)
            state.cpuPercent?.let { put("cpuPercent", it) }
            put("uptimeSeconds", uptimeSec)
            put("remoteAccess", isRemote)
            val thermal = runCatching { app.thermalMonitor.sampleNow() }.getOrNull()
            if (thermal != null) {
                put("thermal", buildJsonObject {
                    put("level", thermal.level.name)
                    put("severity", thermal.level.severity)
                    put("throttling", thermal.isThrottling)
                    thermal.batteryTempC?.let { put("batteryTempC", it) }
                })
            }

            // 免 PIN 访客模式仅暴露基础运行指标（运行状态/在线人数/TPS/内存/运行时长），
            // 已安装核心列表、运行依赖清单与端口等环境指纹仅在 PIN 登录后返回。
            if (isAdmin) {
                val selectableCores = config.installedCores.filter { it.location == StorageLocation.Internal }
                val active = selectableCores.firstOrNull { it.name == config.activeCoreName }
                    ?: config.installedCores.firstOrNull { it.name == config.activeCoreName }
                    ?: selectableCores.firstOrNull()
                val configuredPort = active?.let { core ->
                    val props = runCatching {
                        if (core.core == ServerCore.PowerNukkitX) {
                            PowerNukkitXConfigManager(app.termuxRuntime).read(core.dirName)
                        } else {
                            ServerPropertiesManager(app.termuxRuntime).readProperties(core.dirName)
                        }
                    }.getOrDefault(emptyMap())
                    ServerPort.resolve(props["server-port"], core.core, config.localPort)
                } ?: config.localPort

                val isBds = active?.core == ServerCore.Bds
                val bdsReady = isBdsEnvReady()
                val installedRuntimes = collectInstalledRuntimes(config)
                val runtimeLabel = when {
                    isBds -> if (bdsReady) "BDS 专属运行环境（已就绪）" else "BDS 专属运行环境（未初始化）"
                    active?.core == ServerCore.PocketMine || config.runtimeKind == RuntimeKind.Php ->
                        config.selectedPhpVersion.displayName
                    config.selectedJavaVendor == JavaVendor.Proot ->
                        "PRoot (${config.prootDistro.shortName}) · ${config.selectedJavaVersion.displayName}"
                    else -> "${vendorLabel(config.selectedJavaVendor)} · ${config.selectedJavaVersion.displayName}"
                }

                put("serverPort", configuredPort)
                put("activeCoreName", active?.name ?: "")
                put("serverName", active?.name ?: "未选择核心")
                put("coreName", active?.core?.displayName ?: "--")
                put("mcVersion", active?.version ?: config.mcVersion)
                put("installedCores", buildJsonArray {
                    selectableCores.forEach { core ->
                        add(buildJsonObject {
                            put("name", core.name)
                            put("core", core.core.name)
                            put("coreDisplayName", core.core.displayName)
                            put("version", core.version)
                            put("isBedrock", core.core.isBedrock)
                            put("active", core.name == active?.name)
                        })
                    }
                })
                put("currentRuntime", buildJsonObject {
                    put("runtimeKind", config.runtimeKind.name)
                    put("javaVendor", config.selectedJavaVendor.name)
                    put("javaVersion", config.selectedJavaVersion.name)
                    put("prootDistro", config.prootDistro.name)
                    put("phpVersion", config.selectedPhpVersion.name)
                    put("displayLabel", runtimeLabel)
                    put("isBds", isBds)
                    put("bdsReady", bdsReady)
                })
                put("installedRuntimes", buildJsonArray {
                    installedRuntimes.forEach { opt ->
                        add(buildJsonObject {
                            put("id", opt.id)
                            put("runtimeKind", opt.runtimeKind.name)
                            opt.vendor?.let { put("vendor", it.name) }
                            put("version", opt.javaVersion?.name ?: opt.phpVersion?.name ?: "")
                            opt.prootDistro?.let { put("prootDistro", it.name) }
                            put("label", opt.label)
                            put("selected", opt.selected)
                        })
                    }
                })
            }
        }
        return McpHttpServer.Response.json(200, json.toString(), SECURITY_HEADERS)
    }

    // ── ①b 切换服务器核心与已安装运行依赖（仅管理员、仅停服状态、强制二次确认） ───

    private fun handleCoreSelect(request: McpHttpServer.Request, session: WebAdminSession): McpHttpServer.Response {
        if (repo.serverState.value.isRunning) {
            return McpHttpServer.Response.json(
                409,
                jsonError("服务器运行中无法切换核心，请先停服"),
                SECURITY_HEADERS
            )
        }
        val bodyJson = parseJsonObject(request.body)
        val coreName = bodyJson?.get("coreName")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val confirmToken = bodyJson?.get("confirmToken")?.jsonPrimitive?.contentOrNull
        if (coreName.isEmpty()) {
            return McpHttpServer.Response.json(400, jsonError("缺少目标核心名称"), SECURITY_HEADERS)
        }
        val config = repo.currentConfig()
        val target = config.installedCores.firstOrNull {
            it.name == coreName && it.location == StorageLocation.Internal
        } ?: return McpHttpServer.Response.json(400, jsonError("未找到可用的已安装核心：$coreName"), SECURITY_HEADERS)

        if (!security.consumeConfirmation(session, confirmToken, ACTION_CORE_SELECT, target.name)) {
            return McpHttpServer.Response.json(
                409,
                """{"error":"切换服务器核心需二次确认","confirmationRequired":true}""",
                SECURITY_HEADERS
            )
        }

        repo.updateAndSaveConfig { cur ->
            val prevCore = cur.installedCores.firstOrNull { it.name == cur.activeCoreName }?.core
            val nextRuntimeKind = when (target.core) {
                ServerCore.PocketMine -> RuntimeKind.Php
                ServerCore.Bds -> cur.runtimeKind
                else -> RuntimeKind.Java
            }
            val nextPort = ServerPort.migrateOnCoreSwitch(cur.localPort, prevCore, target.core)
            cur.copy(
                activeCoreName = target.name,
                runtimeKind = nextRuntimeKind,
                localPort = nextPort
            )
        }
        app.termuxRuntime.emitLog(
            "[webadmin] 切换服务器核心为 '${target.name}'（${target.core.displayName} ${target.version}，来源 ${session.clientIp}）"
        )
        val resp = buildJsonObject {
            put("ok", true)
            put("message", "已切换服务器核心为 ${target.name}")
            put("activeCoreName", target.name)
        }
        return McpHttpServer.Response.json(200, resp.toString(), SECURITY_HEADERS)
    }

    private fun handleRuntimeSelect(request: McpHttpServer.Request, session: WebAdminSession): McpHttpServer.Response {
        if (repo.serverState.value.isRunning) {
            return McpHttpServer.Response.json(
                409,
                jsonError("服务器运行中无法切换运行依赖，请先停服"),
                SECURITY_HEADERS
            )
        }
        val bodyJson = parseJsonObject(request.body)
        val confirmToken = bodyJson?.get("confirmToken")?.jsonPrimitive?.contentOrNull
        val config = repo.currentConfig()
        val matched = resolveRequestedRuntime(bodyJson, config) ?: return McpHttpServer.Response.json(
            400,
            jsonError("所选运行依赖尚未安装，请先在 App「依赖与环境管理」中安装"),
            SECURITY_HEADERS
        )

        if (!security.consumeConfirmation(session, confirmToken, ACTION_RUNTIME_SELECT, matched.id)) {
            return McpHttpServer.Response.json(
                409,
                """{"error":"切换运行依赖需二次确认","confirmationRequired":true}""",
                SECURITY_HEADERS
            )
        }

        val updated = repo.updateAndSaveConfig { cur ->
            when (matched.runtimeKind) {
                RuntimeKind.Php -> cur.copy(
                    runtimeKind = RuntimeKind.Php,
                    selectedPhpVersion = matched.phpVersion ?: cur.selectedPhpVersion
                )
                RuntimeKind.Java -> cur.copy(
                    runtimeKind = RuntimeKind.Java,
                    selectedJavaVendor = matched.vendor ?: cur.selectedJavaVendor,
                    selectedJavaVersion = matched.javaVersion ?: cur.selectedJavaVersion,
                    prootDistro = matched.prootDistro ?: cur.prootDistro
                )
            }
        }
        runCatching {
            app.termuxRuntime.selectedProotDistro = updated.prootDistro
            app.termuxRuntime.selectedProotVendor = updated.selectedJavaVendor
        }
        app.termuxRuntime.emitLog("[webadmin] 切换运行依赖为 '${matched.label}'（来源 ${session.clientIp}）")
        val resp = buildJsonObject {
            put("ok", true)
            put("message", "已切换运行依赖为 ${matched.label}")
            put("runtimeId", matched.id)
        }
        return McpHttpServer.Response.json(200, resp.toString(), SECURITY_HEADERS)
    }

    // ── ② 开关服 ──────────────────────────────────────────────

    private fun handleServerStart(session: WebAdminSession): McpHttpServer.Response {
        if (!app.termuxRuntime.isReady()) {
            return McpHttpServer.Response.json(400, jsonError("原生运行环境尚未就绪"), SECURITY_HEADERS)
        }
        val (alreadyRunning, coreName, launchConfig) = synchronized(powerLock) {
            val state = repo.serverState.value
            if (state.isRunning && state.startupPhase != StartupPhase.Failed) {
                return@synchronized Triple(true, "", null)
            }
            val config = repo.currentConfig()
            val core = config.installedCores.firstOrNull { it.name == config.activeCoreName }
                ?: config.installedCores.firstOrNull()
                ?: return McpHttpServer.Response.json(400, jsonError("尚未安装或选中任何服务端核心"), SECURITY_HEADERS)
            if (core.location == StorageLocation.Legacy) {
                return McpHttpServer.Response.json(400, jsonError("旧版私有目录服务器需先在 App 内迁移"), SECURITY_HEADERS)
            }
            val cfg = if (core.name != config.activeCoreName) {
                repo.updateAndSaveConfig { it.copy(activeCoreName = core.name) }
            } else config

            app.termuxRuntime.selectedProotDistro = cfg.prootDistro
            app.termuxRuntime.selectedProotVendor = cfg.selectedJavaVendor
            repo.updateServerState {
                it.copy(isRunning = true, runningSinceMs = 0L, startupPhase = StartupPhase.PreparingEnvironment)
            }
            Triple(false, core.name, cfg)
        }
        if (alreadyRunning || launchConfig == null) {
            return McpHttpServer.Response.json(200, """{"ok":true,"message":"服务器已在运行中"}""", SECURITY_HEADERS)
        }
        app.termuxRuntime.emitLog("[webadmin] 启动服务器 '$coreName'（来源 ${session.clientIp}）")
        scope.launch {
            try {
                controller.start(launchConfig)
                if (repo.serverState.value.isRunning) startForegroundKeepAlive()
            } catch (e: Exception) {
                repo.updateServerState {
                    it.copy(isRunning = false, runningSinceMs = 0L, startupPhase = StartupPhase.Failed)
                }
                app.termuxRuntime.emitLog("[webadmin] 启动失败: ${e.message}")
            }
        }
        return McpHttpServer.Response.json(200, """{"ok":true,"message":"正在启动服务器"}""", SECURITY_HEADERS)
    }

    private fun handleServerStop(request: McpHttpServer.Request, session: WebAdminSession): McpHttpServer.Response {
        val bodyJson = parseJsonObject(request.body)
        val confirmToken = bodyJson?.get("confirmToken")?.jsonPrimitive?.contentOrNull
        if (!security.consumeConfirmation(session, confirmToken, ACTION_STOP, "stop")) {
            return McpHttpServer.Response.json(
                409,
                """{"error":"high-risk action requires double confirmation","confirmationRequired":true}""",
                SECURITY_HEADERS
            )
        }
        if (!repo.serverState.value.isRunning) {
            return McpHttpServer.Response.json(200, """{"ok":true,"message":"服务器当前未运行"}""", SECURITY_HEADERS)
        }
        app.termuxRuntime.emitLog("[webadmin] 请求优雅关闭服务器（来源 ${session.clientIp}）")
        scope.launch { runCatching { controller.stop() } }
        return McpHttpServer.Response.json(200, """{"ok":true,"message":"已发送停服指令"}""", SECURITY_HEADERS)
    }

    private fun handleServerRestart(request: McpHttpServer.Request, session: WebAdminSession): McpHttpServer.Response {
        val bodyJson = parseJsonObject(request.body)
        val confirmToken = bodyJson?.get("confirmToken")?.jsonPrimitive?.contentOrNull
        if (!security.consumeConfirmation(session, confirmToken, ACTION_RESTART, "restart")) {
            return McpHttpServer.Response.json(
                409,
                """{"error":"high-risk action requires double confirmation","confirmationRequired":true}""",
                SECURITY_HEADERS
            )
        }
        app.termuxRuntime.emitLog("[webadmin] 请求重启服务器（来源 ${session.clientIp}）")
        scope.launch {
            var starting = false
            try {
                if (repo.serverState.value.isRunning) {
                    controller.stop()
                    var waited = 0
                    while (repo.serverState.value.isRunning && waited < 30_000) {
                        delay(500L)
                        waited += 500
                    }
                }
                if (repo.serverState.value.isRunning) {
                    app.termuxRuntime.emitLog("[webadmin] 重启中止：旧服务器进程在 30 秒内未退出")
                    return@launch
                }
                val cfg = repo.currentConfig()
                app.termuxRuntime.selectedProotDistro = cfg.prootDistro
                app.termuxRuntime.selectedProotVendor = cfg.selectedJavaVendor
                starting = true
                repo.updateServerState {
                    it.copy(isRunning = true, runningSinceMs = 0L, startupPhase = StartupPhase.PreparingEnvironment)
                }
                controller.start(cfg)
                if (repo.serverState.value.isRunning) startForegroundKeepAlive()
            } catch (e: Exception) {
                if (starting) {
                    repo.updateServerState {
                        it.copy(isRunning = false, runningSinceMs = 0L, startupPhase = StartupPhase.Failed)
                    }
                }
                app.termuxRuntime.emitLog("[webadmin] 重启失败: ${e.message}")
            }
        }
        return McpHttpServer.Response.json(200, """{"ok":true,"message":"正在重启服务器"}""", SECURITY_HEADERS)
    }

    // ── ③ 发白名单指令 ────────────────────────────────────────

    private fun handleCommand(request: McpHttpServer.Request, session: WebAdminSession): McpHttpServer.Response {
        val bodyJson = parseJsonObject(request.body)
        val rawCmd = bodyJson?.get("command")?.jsonPrimitive?.contentOrNull.orEmpty()
        val confirmToken = bodyJson?.get("confirmToken")?.jsonPrimitive?.contentOrNull

        val allowed = when (val check = WebAdminCommandPolicy.evaluate(rawCmd)) {
            is CommandCheckResult.Denied ->
                return McpHttpServer.Response.json(403, jsonError(check.reason), SECURITY_HEADERS)
            is CommandCheckResult.Allowed -> check
        }
        if (allowed.requiresConfirmation &&
            !security.consumeConfirmation(session, confirmToken, ACTION_COMMAND, allowed.normalizedCommand)
        ) {
            return McpHttpServer.Response.json(
                409,
                """{"error":"该指令为高风险操作，需二次确认","confirmationRequired":true}""",
                SECURITY_HEADERS
            )
        }
        if (!repo.serverState.value.isRunning) {
            return McpHttpServer.Response.json(400, jsonError("服务器未运行，无法发送指令"), SECURITY_HEADERS)
        }

        val config = repo.currentConfig()
        val activeDir = (config.installedCores.firstOrNull { it.name == config.activeCoreName }
            ?: config.installedCores.firstOrNull())?.dirName
        val logFileBefore = activeDir?.let { app.termuxRuntime.mcLogFileFor(it) }
        val startOffset = logFileBefore?.takeIf { it.isFile }?.length() ?: -1L

        val safeAuditCmd = WebAdminLogSanitizer.sanitize(allowed.normalizedCommand, collectDynamicSecrets())
        app.termuxRuntime.emitLog("[webadmin] 执行白名单指令: $safeAuditCmd（来源 ${session.clientIp}）")

        val outputLines = runBlocking {
            controller.sendCommand(allowed.normalizedCommand)
            delay(650L)
            val logFile = logFileBefore?.takeIf { it.isFile } ?: activeDir?.let { app.termuxRuntime.mcLogFileFor(it) }
            val appended = if (logFile != null) McpFileUtils.readAppendedLines(logFile, startOffset, maxLines = 30) else emptyList()
            WebAdminLogSanitizer.sanitizeLines(appended, collectDynamicSecrets())
        }

        val resp = buildJsonObject {
            put("ok", true)
            put("command", safeAuditCmd)
            put("output", buildJsonArray {
                outputLines.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
            })
        }
        return McpHttpServer.Response.json(200, resp.toString(), SECURITY_HEADERS)
    }

    // ── ④ 看日志尾部（严格脱敏） ──────────────────────────────

    private fun handleLogs(query: Map<String, String>): McpHttpServer.Response {
        val linesReq = (query["lines"]?.toIntOrNull() ?: 120).coerceIn(10, 500)
        val config = repo.currentConfig()
        val core = config.installedCores.firstOrNull { it.name == config.activeCoreName }
            ?: config.installedCores.firstOrNull()
        val logFile = core?.let { app.termuxRuntime.mcLogFileFor(it.dirName) }
        val rawLines = if (logFile != null && logFile.isFile) {
            McpFileUtils.tailLines(logFile, linesReq)
        } else {
            emptyList()
        }
        val safeLines = WebAdminLogSanitizer.sanitizeLines(rawLines, collectDynamicSecrets())
        val resp = buildJsonObject {
            put("serverName", core?.name ?: "")
            put("lineCount", safeLines.size)
            put("lines", buildJsonArray {
                safeLines.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) }
            })
        }
        return McpHttpServer.Response.json(200, resp.toString(), SECURITY_HEADERS)
    }

    // ── 辅助方法 ──────────────────────────────────────────────

    private fun collectDynamicSecrets(): List<String> {
        val cfg = repo.currentConfig()
        return buildList {
            if (cfg.mcpToken.isNotBlank()) add(cfg.mcpToken)
            if (cfg.sakuraToken.isNotBlank()) add(cfg.sakuraToken)
            if (cfg.meFrpToken.isNotBlank()) add(cfg.meFrpToken)
            if (cfg.playitSecret.isNotBlank()) add(cfg.playitSecret)
            cfg.frpProfiles.forEach { p ->
                if (p.token.isNotBlank()) add(p.token)
            }
            cfg.webAdminFrpProfiles.forEach { p ->
                if (p.token.isNotBlank()) add(p.token)
            }
            // 包含 AndroidKeyStore 中全部受保护密钥（AI API Key、WebDAV 密码、Web 面板 PIN）
            addAll(runCatching { vault.getAllSecrets() }.getOrDefault(emptyList()))
            addAll(security.activeSessionTokens())
        }
    }

    private fun startForegroundKeepAlive() {
        runCatching {
            val intent = Intent(app, McForegroundService::class.java).setAction(McForegroundService.ACTION_START)
            app.startForegroundService(intent)
        }
    }

    private fun parseJsonObject(bytes: ByteArray): JsonObject? = runCatching {
        val text = bytes.toString(Charsets.UTF_8).trim()
        if (text.isEmpty()) return null
        jsonCodec.parseToJsonElement(text).jsonObject
    }.getOrNull()

    private fun parseQuery(raw: String): Map<String, String> {
        if (raw.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in raw.split('&')) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val k = runCatching { URLDecoder.decode(pair.substring(0, idx), "UTF-8") }.getOrDefault(pair.substring(0, idx))
            val v = runCatching { URLDecoder.decode(pair.substring(idx + 1), "UTF-8") }.getOrDefault(pair.substring(idx + 1))
            out[k] = v
        }
        return out
    }

    private fun jsonError(message: String): String = buildJsonObject {
        put("ok", false)
        put("error", message)
    }.toString()

    companion object {
        private const val TAG = "WebAdminServerManager"
        const val VAULT_PIN_KEY = "web_admin_pin"
        private const val MAX_WEBADMIN_BODY_BYTES = 64 * 1024

        const val ACTION_STOP = "server_stop"
        const val ACTION_RESTART = "server_restart"
        const val ACTION_COMMAND = "console_command"
        const val ACTION_CORE_SELECT = "core_select"
        const val ACTION_RUNTIME_SELECT = "runtime_select"

        private val SECURITY_HEADERS = listOf(
            "X-Content-Type-Options" to "nosniff",
            "X-Frame-Options" to "DENY",
            "Referrer-Policy" to "no-referrer",
            "Cache-Control" to "no-store"
        )
        private val HTML_CSP_HEADERS = listOf(
            "Content-Security-Policy" to "default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'"
        )
    }
}
