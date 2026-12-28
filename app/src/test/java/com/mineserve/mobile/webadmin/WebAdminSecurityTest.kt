package com.mineserve.mobile.webadmin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class WebAdminSecurityTest {

    @Test
    fun `isPrivateAddress matches MC Host privateAddress rules`() {
        val allowed = listOf(
            "127.0.0.1",
            "::1",
            "10.0.0.5",
            "172.16.8.1",
            "192.168.1.42",
            "169.254.12.34",
            "100.64.0.1",      // Tailscale lower bound
            "100.127.255.254", // Tailscale upper bound
            "fd00::1234",      // IPv6 ULA
            "fe80::1"          // IPv6 link-local
        )
        allowed.forEach { ip ->
            assertTrue("Expected $ip to be allowed", WebAdminSecurity.isPrivateAddress(InetAddress.getByName(ip)))
        }

        val blocked = listOf(
            "8.8.8.8",
            "1.1.1.1",
            "100.63.255.255",
            "100.128.0.1",
            "203.0.113.10",
            "240e:3b7:1234::1"
        )
        blocked.forEach { ip ->
            assertFalse("Expected $ip to be rejected", WebAdminSecurity.isPrivateAddress(InetAddress.getByName(ip)))
        }
        assertFalse(WebAdminSecurity.isPrivateAddress(null))
    }

    @Test
    fun `PIN brute force guard locks out after 3 wrong tries and resets on success`() {
        var now = 1_000_000L
        val sec = WebAdminSecurity(clockMs = { now })
        val keys = listOf("sock:192.168.1.10")

        val r1 = sec.login("000000", "482913", "192.168.1.10", keys, isRemote = false)
        assertTrue(r1 is WebAdminSecurity.LoginResult.InvalidPin && r1.triesLeft == 2)

        val r2 = sec.login("111111", "482913", "192.168.1.10", keys, isRemote = false)
        assertTrue(r2 is WebAdminSecurity.LoginResult.InvalidPin && r2.triesLeft == 1)

        val r3 = sec.login("222222", "482913", "192.168.1.10", keys, isRemote = false)
        assertTrue(r3 is WebAdminSecurity.LoginResult.Locked && r3.retryAfterSec >= 30L)

        // Even correct PIN is blocked during lockout
        val duringLock = sec.login("482913", "482913", "192.168.1.10", keys, isRemote = false)
        assertTrue(duringLock is WebAdminSecurity.LoginResult.Locked)

        // Advance past 30s cooldown -> login succeeds
        now += 31_000L
        val ok = sec.login("482913", "482913", "192.168.1.10", keys, isRemote = false)
        assertTrue(ok is WebAdminSecurity.LoginResult.Success)
        val session = (ok as WebAdminSecurity.LoginResult.Success).session
        assertNotNull(sec.validateSession(session.token))

        sec.invalidateSession(session.token)
        assertNull(sec.validateSession(session.token))
    }

    @Test
    fun `single-use confirmToken is bound to session, action, and payload and cannot be replayed`() {
        var now = 5_000_000L
        val sec = WebAdminSecurity(clockMs = { now })
        val s1 = (sec.login("123456", "123456", "192.168.1.2", listOf("sock:192.168.1.2"), false)
            as WebAdminSecurity.LoginResult.Success).session
        val s2 = (sec.login("123456", "123456", "192.168.1.3", listOf("sock:192.168.1.3"), true)
            as WebAdminSecurity.LoginResult.Success).session

        val ch = sec.issueConfirmation(s1, "server_stop", "stop", "Confirm stop")
        // Wrong session rejected (and token stays removed or fails)
        val ch2 = sec.issueConfirmation(s1, "console_command", "kick Steve", "Confirm kick")
        assertFalse(sec.consumeConfirmation(s2, ch2.token, "console_command", "kick Steve"))

        // Valid single use succeeds once, replay fails
        assertTrue(sec.consumeConfirmation(s1, ch.token, "server_stop", "stop"))
        assertFalse(sec.consumeConfirmation(s1, ch.token, "server_stop", "stop"))

        // Expired token fails
        val ch3 = sec.issueConfirmation(s1, "server_restart", "restart", "Confirm restart")
        now += 35_000L
        assertFalse(sec.consumeConfirmation(s1, ch3.token, "server_restart", "restart"))
    }

    @Test
    fun `command policy strictly allows whitelist and blocks op execute and control chars`() {
        val safe = WebAdminCommandPolicy.evaluate("list")
        assertTrue(safe is CommandCheckResult.Allowed && !safe.requiresConfirmation)

        val saveHold = WebAdminCommandPolicy.evaluate("/save hold")
        assertTrue(saveHold is CommandCheckResult.Allowed && !saveHold.requiresConfirmation && saveHold.normalizedCommand == "save hold")

        val highRisk = WebAdminCommandPolicy.evaluate("kick Griefer")
        assertTrue(highRisk is CommandCheckResult.Allowed && highRisk.requiresConfirmation)

        val whitelistAdd = WebAdminCommandPolicy.evaluate("whitelist add Alex")
        assertTrue(whitelistAdd is CommandCheckResult.Allowed && whitelistAdd.requiresConfirmation)

        listOf("op Hacker", "deop Admin", "execute as @a run stop", "stop", "reload", "lp user x permission set *", "list\nop Hacker")
            .forEach { bad ->
                assertTrue("Command '$bad' must be denied", WebAdminCommandPolicy.evaluate(bad) is CommandCheckResult.Denied)
            }
    }

    @Test
    fun `log sanitizer redacts tokens, PINs, cookies, and API keys`() {
        val raw = """
            [INFO] Authorization: Bearer super_secret_token_999
            [INFO] Set-Cookie: minexa_panel_sid=abcdef1234567890
            [INFO] api_key=AIzaSyA1234567890123456789012345
            [INFO] openai sk-proj_1234567890abcdef123456
            [INFO] gh ghp_1234567890abcdefghij123456
            [INFO] custom secret myPin987654 and mcpTok_xyz987
        """.trimIndent()
        val sanitized = WebAdminLogSanitizer.sanitize(raw, listOf("myPin987654", "mcpTok_xyz987"))

        listOf(
            "super_secret_token_999",
            "abcdef1234567890",
            "AIzaSyA1234567890123456789012345",
            "sk-proj_1234567890abcdef123456",
            "ghp_1234567890abcdefghij123456",
            "myPin987654",
            "mcpTok_xyz987"
        ).forEach { leaked ->
            assertFalse("Secret '$leaked' leaked in sanitized output:\n$sanitized", sanitized.contains(leaked))
        }
        assertTrue(sanitized.contains("[REDACTED]"))
    }

    @Test
    fun `isRemoteAccess correctly parses IPv6 Host headers and Playit port filtering`() {
        val lanAddr = InetAddress.getByName("192.168.1.50")
        val loopback = InetAddress.getByName("127.0.0.1")

        // Local IPv6 Host headers must NOT be falsely treated as remote
        assertFalse(WebAdminSecurity.isRemoteAccess(loopback, mapOf("host" to "[::1]:8932"), false))
        assertFalse(WebAdminSecurity.isRemoteAccess(lanAddr, mapOf("host" to "[fd00::1]:8932"), false))
        assertFalse(WebAdminSecurity.isRemoteAccess(lanAddr, mapOf("host" to "192.168.1.10:8932"), false))
        assertFalse(WebAdminSecurity.isRemoteAccess(lanAddr, mapOf("host" to "100.64.1.2:8932"), false))

        // Public IPv6, public domain, or X-Forwarded-For MUST be treated as remote
        assertTrue(WebAdminSecurity.isRemoteAccess(loopback, mapOf("host" to "[240e:3b7::1]:8932"), false))
        assertTrue(WebAdminSecurity.isRemoteAccess(loopback, mapOf("host" to "panel.example.com:8932"), false))
        assertTrue(WebAdminSecurity.isRemoteAccess(loopback, mapOf("host" to "127.0.0.1:8932"), true))
    }

    @Test
    fun `isAllowedOrigin enforces same-host origin checks on POST`() {
        assertTrue(WebAdminSecurity.isAllowedOrigin(null, "192.168.1.166:8932"))
        assertTrue(WebAdminSecurity.isAllowedOrigin("http://192.168.1.166:8932", "192.168.1.166:8932"))
        assertTrue(WebAdminSecurity.isAllowedOrigin("https://panel.example.com", "panel.example.com"))
        assertTrue(WebAdminSecurity.isAllowedOrigin("http://[::1]:8932", "[::1]:8932"))

        assertFalse(WebAdminSecurity.isAllowedOrigin("https://evil.example.com", "192.168.1.166:8932"))
        assertFalse(WebAdminSecurity.isAllowedOrigin("null", "192.168.1.166:8932"))
        assertFalse(WebAdminSecurity.isAllowedOrigin("javascript:alert(1)", "192.168.1.166:8932"))
    }
}
