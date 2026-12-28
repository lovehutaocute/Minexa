package com.mineserve.mobile.webadmin

import java.net.InetAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** 活跃 Web 管理面板会话 */
data class WebAdminSession(
    val id: String,
    val token: String,
    val clientIp: String,
    val isRemote: Boolean,
    val createdAtMs: Long,
    val expiresAtMs: Long
)

/** 一次性高风险操作确认令牌 */
data class ConfirmChallenge(
    val token: String,
    val sessionId: String,
    val action: String,
    val payloadKey: String,
    val summary: String,
    val expiresAtMs: Long
)

/** 指令白名单校验结果 */
sealed interface CommandCheckResult {
    data class Allowed(val normalizedCommand: String, val requiresConfirmation: Boolean) : CommandCheckResult
    data class Denied(val reason: String) : CommandCheckResult
}

/**
 * Web 管理面板白名单指令策略：
 * 严格按白名单放行（默认拒绝一切未列明指令），杜绝 `op` / `execute` / `lp` / 换行注入等提权风险。
 */
object WebAdminCommandPolicy {
    /** 低风险白名单（无需二次确认） */
    val SAFE_COMMANDS: Set<String> = setOf(
        "list", "tps", "seed", "say", "tell", "msg",
        "save-all", "save-on", "save-off", "weather", "difficulty"
    )

    /** 高风险白名单（必须经过前后端一次性 confirmToken 二次确认） */
    val HIGH_RISK_COMMANDS: Set<String> = setOf(
        "whitelist", "allowlist", "kick", "ban", "pardon", "gamerule"
    )

    /** 给 UI 展示的完整白名单清单 */
    val ALL_ALLOWED_DISPLAY: List<String> = listOf(
        "list", "tps", "seed", "say", "tell / msg",
        "save-all / save hold / save resume",
        "time query / time set*", "weather", "difficulty",
        "whitelist* / allowlist*", "kick*", "ban*", "pardon*", "gamerule*"
    )

    fun evaluate(rawCommand: String): CommandCheckResult {
        if (rawCommand.any { it == '\n' || it == '\r' || it == '\u0000' || it.code < 0x20 }) {
            return CommandCheckResult.Denied("指令包含非法控制字符或换行，已拒绝")
        }
        val trimmed = rawCommand.trim().removePrefix("/").trim()
        if (trimmed.isEmpty()) {
            return CommandCheckResult.Denied("指令不能为空")
        }
        if (trimmed.length > 240) {
            return CommandCheckResult.Denied("指令长度超过上限 (240)")
        }
        val parts = trimmed.split(Regex("\\s+"))
        val head = parts[0].lowercase(Locale.ROOT)
        val sub = parts.getOrNull(1)?.lowercase(Locale.ROOT).orEmpty()

        return when (head) {
            in SAFE_COMMANDS -> CommandCheckResult.Allowed(trimmed, requiresConfirmation = false)
            in HIGH_RISK_COMMANDS -> CommandCheckResult.Allowed(trimmed, requiresConfirmation = true)
            "save" -> when (sub) {
                "hold", "resume", "query" -> CommandCheckResult.Allowed(trimmed, requiresConfirmation = false)
                else -> CommandCheckResult.Denied("仅允许 save hold / save resume / save query")
            }
            "time" -> when (sub) {
                "query" -> CommandCheckResult.Allowed(trimmed, requiresConfirmation = false)
                "set", "add" -> CommandCheckResult.Allowed(trimmed, requiresConfirmation = true)
                else -> CommandCheckResult.Denied("仅允许 time query / time set / time add")
            }
            else -> CommandCheckResult.Denied("指令 '$head' 不在 Web 面板白名单内（已拒绝）")
        }
    }
}

/**
 * Web 管理面板安全引擎（参考 MineServe `WebAdminSecurity` + MC Host `PanelApi.java:158`）：
 * - [isPrivateAddress] 只放行回环、RFC1918 局域网、链路本地、Tailscale `100.64.0.0/10`、IPv6 ULA `fc00::/7`；
 * - 全来源（含经 frp/playit 从 `127.0.0.1` 转发的远程流量）强制 PIN + HttpOnly 会话 Cookie；
 * - 单来源 + 全局双重防爆破锁定（3 次错误锁 30s 逐级翻倍至 15 分钟）；
 * - 30 秒一次性 `confirmToken` 强约束高风险操作二次确认。
 */
class WebAdminSecurity(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val random: SecureRandom = SecureRandom()
) {
    private val sessions = ConcurrentHashMap<String, WebAdminSession>()
    private val confirmChallenges = ConcurrentHashMap<String, ConfirmChallenge>()
    private val guards = ConcurrentHashMap<String, Guard>()
    private val recentFails = ArrayDeque<Long>()

    @Volatile
    private var globalLockUntilMs: Long = 0L

    private class Guard {
        var fails: Int = 0
        var level: Int = 0
        var lockUntilMs: Long = 0L
    }

    sealed interface LoginResult {
        data class Success(val session: WebAdminSession) : LoginResult
        data class Locked(val retryAfterSec: Long, val message: String) : LoginResult
        data class InvalidPin(val triesLeft: Int, val retryAfterSec: Long, val message: String) : LoginResult
    }

    /** 活跃会话的 token 集合（供日志脱敏器屏蔽任何意外出现的 session token） */
    fun activeSessionTokens(): Set<String> {
        pruneExpired()
        return sessions.keys.toSet()
    }

    fun listActiveSessions(): List<WebAdminSession> {
        pruneExpired()
        return sessions.values.sortedByDescending { it.createdAtMs }
    }

    fun validateSession(token: String?): WebAdminSession? {
        if (token.isNullOrBlank()) return null
        val s = sessions[token] ?: return null
        if (clockMs() > s.expiresAtMs) {
            sessions.remove(token)
            return null
        }
        return s
    }

    fun invalidateSession(token: String?) {
        if (token.isNullOrBlank()) return
        val removed = sessions.remove(token) ?: return
        confirmChallenges.entries.removeIf { it.value.sessionId == removed.id }
    }

    fun revokeAllSessions() {
        sessions.clear()
        confirmChallenges.clear()
    }

    fun lockLeftSec(rateKeys: List<String>): Long {
        val now = clockMs()
        var until = globalLockUntilMs
        for (k in rateKeys) {
            val g = guards[k]
            if (g != null && g.lockUntilMs > until) until = g.lockUntilMs
        }
        return if (until > now) (until - now + 999L) / 1000L else 0L
    }

    fun triesLeft(rateKeys: List<String>): Int {
        var minLeft = MAX_TRIES
        for (k in rateKeys) {
            val g = guards[k] ?: continue
            val left = (MAX_TRIES - g.fails).coerceAtLeast(0)
            if (left < minLeft) minLeft = left
        }
        return minLeft
    }

    /**
     * 校验 PIN 并签发会话（支持按 `[socketIp, forwardedIp]` 双桶限流，防止伪造 `X-Forwarded-For` 绕过锁定）。
     */
    fun login(
        presentedPin: String,
        expectedPin: String,
        clientIpDisplay: String,
        rateKeys: List<String>,
        isRemote: Boolean
    ): LoginResult {
        val keys = rateKeys.distinct().ifEmpty { listOf(clientIpDisplay) }
        val wait = lockLeftSec(keys)
        if (wait > 0L) {
            return LoginResult.Locked(wait, "尝试过于频繁，请在 ${wait} 秒后重试")
        }
        val cleanExpected = expectedPin.trim()
        val cleanPresented = presentedPin.trim()
        val ok = cleanExpected.isNotEmpty() &&
            cleanPresented.isNotEmpty() &&
            MessageDigest.isEqual(cleanPresented.toByteArray(Charsets.UTF_8), cleanExpected.toByteArray(Charsets.UTF_8))
        if (!ok) {
            val now = clockMs()
            var maxLockSec = 0L
            for (key in keys) {
                val g = guards.computeIfAbsent(key) { Guard() }
                synchronized(g) {
                    g.fails++
                    if (g.fails >= MAX_TRIES) {
                        g.level++
                        val secs = minOf(MAX_LOCK_SEC, 30L shl minOf(g.level - 1, 5))
                        g.lockUntilMs = now + secs * 1000L
                        g.fails = 0
                        if (secs > maxLockSec) maxLockSec = secs
                    }
                }
            }
            synchronized(recentFails) {
                recentFails.addLast(now)
                while (recentFails.isNotEmpty() && now - (recentFails.peekFirst() ?: now) > GLOBAL_FAIL_WINDOW_MS) {
                    recentFails.removeFirst()
                }
                if (recentFails.size >= GLOBAL_FAIL_THRESHOLD) {
                    globalLockUntilMs = now + GLOBAL_LOCK_DURATION_MS
                    recentFails.clear()
                    maxLockSec = maxOf(maxLockSec, GLOBAL_LOCK_DURATION_MS / 1000L)
                }
            }
            val retryAfter = lockLeftSec(keys)
            return if (retryAfter > 0L) {
                LoginResult.Locked(retryAfter, "PIN 连续错误，已锁定 ${retryAfter} 秒")
            } else {
                val left = triesLeft(keys)
                LoginResult.InvalidPin(left, 0L, "PIN 错误，剩余 $left 次尝试机会")
            }
        }

        keys.forEach { guards.remove(it) }
        pruneExpired()
        val now = clockMs()
        val ttlMs = if (isRemote) REMOTE_SESSION_TTL_MS else LAN_SESSION_TTL_MS
        val session = WebAdminSession(
            id = randomHex(8),
            token = randomHex(24),
            clientIp = clientIpDisplay,
            isRemote = isRemote,
            createdAtMs = now,
            expiresAtMs = now + ttlMs
        )
        sessions[session.token] = session
        return LoginResult.Success(session)
    }

    /** 签发一次性高风险操作确认令牌（30 秒内有效，绑定当前会话、动作和参数摘要）。 */
    fun issueConfirmation(session: WebAdminSession, action: String, payloadKey: String, summary: String): ConfirmChallenge {
        pruneExpired()
        val challenge = ConfirmChallenge(
            token = randomHex(16),
            sessionId = session.id,
            action = action,
            payloadKey = payloadKey,
            summary = summary,
            expiresAtMs = clockMs() + CONFIRM_TTL_MS
        )
        confirmChallenges[challenge.token] = challenge
        return challenge
    }

    /** 核销一次性确认令牌：必须归属同一会话、同一动作、同一参数且未过期，验证通过后立即删除防重放。 */
    fun consumeConfirmation(session: WebAdminSession, token: String?, action: String, payloadKey: String): Boolean {
        if (token.isNullOrBlank()) return false
        val challenge = confirmChallenges.remove(token) ?: return false
        if (clockMs() > challenge.expiresAtMs) return false
        return challenge.sessionId == session.id &&
            challenge.action == action &&
            challenge.payloadKey == payloadKey
    }

    private fun pruneExpired() {
        val now = clockMs()
        sessions.entries.removeIf { now > it.value.expiresAtMs }
        confirmChallenges.entries.removeIf { now > it.value.expiresAtMs }
    }

    private fun randomHex(byteCount: Int): String {
        val bytes = ByteArray(byteCount)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val SESSION_COOKIE_NAME = "minexa_panel_sid"
        const val PANEL_CSRF_HEADER = "x-minexa-panel"
        const val MAX_TRIES = 3
        private const val MAX_LOCK_SEC = 15L * 60L
        private const val GLOBAL_FAIL_WINDOW_MS = 10L * 60_000L
        private const val GLOBAL_FAIL_THRESHOLD = 25
        private const val GLOBAL_LOCK_DURATION_MS = 5L * 60_000L
        private const val LAN_SESSION_TTL_MS = 24L * 60 * 60_000L
        private const val REMOTE_SESSION_TTL_MS = 12L * 60 * 60_000L
        private const val CONFIRM_TTL_MS = 30_000L

        /** 生成 6 位随机数字 PIN */
        fun generatePin(random: SecureRandom = SecureRandom()): String {
            val value = random.nextInt(900_000) + 100_000
            return value.toString()
        }

        /**
         * 校验对端地址是否属于受信任私网/本地范围（参考 MC Host `PanelApi.java` 第 158 行）：
         * 仅放行回环（127/8, ::1）、RFC1918 局域网、链路本地（169.254/16, fe80::/10）、
         * Tailscale/CGNAT（100.64.0.0/10）与 IPv6 ULA（fc00::/7）；直接拦截移动网络公网 IPv6/IPv4 直连。
         */
        fun isPrivateAddress(addr: InetAddress?): Boolean {
            if (addr == null) return false
            if (addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress) return true
            val b = addr.address
            if (b.size == 4) {
                return (b[0].toInt() and 0xff) == 100 && (b[1].toInt() and 0xc0) == 64
            }
            if (b.size == 16) {
                return (b[0].toInt() and 0xfe) == 0xfc
            }
            return false
        }

        /**
         * 从 HTTP `Host` 头提取主机名或 IP 字面量（兼容 IPv4、域名以及带方括号的 IPv6 如 `[::1]:8932`、`[fd00::1]:8932`）。
         */
        internal fun extractHostFromHeader(rawHost: String?): String {
            val trimmed = rawHost?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (trimmed.isEmpty()) return ""
            if (trimmed.startsWith("[")) {
                val endBracket = trimmed.indexOf(']')
                return if (endBracket > 1) trimmed.substring(1, endBracket) else ""
            }
            // 若含多个冒号则是无方括号的裸 IPv6，直接保留；否则剥离 `:port`
            val firstColon = trimmed.indexOf(':')
            val lastColon = trimmed.lastIndexOf(':')
            return if (firstColon != -1 && firstColon == lastColon) {
                trimmed.substring(0, firstColon)
            } else {
                trimmed
            }
        }

        /**
         * 判断请求是否属于非局域网远程来源（如经由 frp/playit 隧道或反向代理进入）。
         * 注意：无论是否远程，所有访问均强制 PIN + 会话 Cookie；
         * `Host` / `X-Forwarded-*` 头可由上游代理或客户端构造，本方法仅用于会话 TTL 缩短与审计标签，
         * **严禁**将其作为放宽鉴权或权限边界的判据。
         */
        fun isRemoteAccess(
            remoteAddress: InetAddress?,
            headers: Map<String, String>,
            panelPortExposedByTunnel: Boolean
        ): Boolean {
            if (!headers["x-forwarded-for"].isNullOrBlank()) return true
            if (!headers["x-real-ip"].isNullOrBlank()) return true
            val host = extractHostFromHeader(headers["host"])
            if (host.isNotEmpty() && host != "localhost" && host != "127.0.0.1" && host != "::1") {
                val isIpLiteral = host.matches(Regex("""^(\d{1,3}\.){3}\d{1,3}$""")) || host.contains(':')
                val parsed = if (isIpLiteral) {
                    runCatching { InetAddress.getByName(host) }.getOrNull()
                } else {
                    null
                }
                if (parsed == null || !isPrivateAddress(parsed)) {
                    return true
                }
            }
            if (remoteAddress?.isLoopbackAddress == true && panelPortExposedByTunnel) {
                return true
            }
            return false
        }

        /** 从 Cookie 请求头提取指定名称的值 */
        fun extractCookie(cookieHeader: String?, name: String = SESSION_COOKIE_NAME): String? {
            if (cookieHeader.isNullOrBlank()) return null
            for (part in cookieHeader.split(';')) {
                val idx = part.indexOf('=')
                if (idx <= 0) continue
                if (part.substring(0, idx).trim() == name) {
                    return part.substring(idx + 1).trim().takeIf { it.isNotEmpty() }
                }
            }
            return null
        }

        /**
         * 校验浏览器 `Origin` 请求头是否与当前 `Host` 同源（用于所有 POST 写接口的纵深 CSRF 防护）。
         * - 缺失 `Origin` 头（例如非浏览器客户端或部分同源请求）放行（仍需通过 Cookie + `X-Minexa-Panel: 1` 校验）；
         * - 若携带 `Origin` 头，则禁止 `null` 及跨主机来源（严格比对主机名/IP 字面量，兼容 IPv6 方括号）。
         */
        fun isAllowedOrigin(originHeader: String?, hostHeader: String?): Boolean {
            val rawOrigin = originHeader?.trim().orEmpty()
            if (rawOrigin.isEmpty()) return true
            if (rawOrigin.equals("null", ignoreCase = true)) return false
            val originUri = runCatching { java.net.URI(rawOrigin) }.getOrNull() ?: return false
            val scheme = originUri.scheme?.lowercase(Locale.ROOT) ?: return false
            if (scheme != "http" && scheme != "https") return false
            val originHost = extractHostFromHeader(originUri.rawAuthority ?: originUri.host)
            val requestHost = extractHostFromHeader(hostHeader)
            if (originHost.isEmpty() || requestHost.isEmpty()) return false
            return originHost.equals(requestHost, ignoreCase = true)
        }

        /** 构造限流键：若经回环代理且带 X-Forwarded-For，同时限流回环与转发 IP，防止伪造头绕过。 */
        fun buildRateKeys(remoteAddress: InetAddress?, headers: Map<String, String>): Pair<String, List<String>> {
            val sockIp = remoteAddress?.hostAddress ?: "unknown"
            val xff = headers["x-forwarded-for"]?.substringBefore(',')?.trim()?.takeIf { it.isNotBlank() }
            return if (remoteAddress?.isLoopbackAddress == true && xff != null) {
                xff to listOf("xff:$xff", "sock:$sockIp")
            } else {
                sockIp to listOf("sock:$sockIp")
            }
        }
    }
}
