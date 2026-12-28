package com.mineserve.mobile.webadmin

import com.mineserve.mobile.mcp.McpHttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.Socket

class WebAdminHttpIntegrationTest {

    @Test
    fun `McpHttpServer remotePreflight enforces privateAddress, cookie auth, and double confirmation`() {
        val sec = WebAdminSecurity()
        val expectedPin = "654321"
        val secretLeak = "sk-live_secret_do_not_expose_999999"

        val server = McpHttpServer(
            port = 0,
            remotePreflight = { method, target, headers, remoteAddr ->
                if (!WebAdminSecurity.isPrivateAddress(remoteAddr)) {
                    McpHttpServer.Response.json(403, """{"error":"forbidden"}""")
                } else {
                    val path = target.substringBefore('?')
                    if ((method == "GET" && path == "/api/auth/state") || (method == "POST" && path == "/api/login")) {
                        null
                    } else {
                        val tok = WebAdminSecurity.extractCookie(headers["cookie"])
                        if (sec.validateSession(tok) == null) {
                            McpHttpServer.Response.json(401, """{"error":"unauthorized"}""")
                        } else if (method == "POST" && headers[WebAdminSecurity.PANEL_CSRF_HEADER] != "1") {
                            McpHttpServer.Response.json(403, """{"error":"csrf"}""")
                        } else null
                    }
                }
            },
            maxBodyBytes = 64 * 1024
        ) { req ->
            val path = req.path.substringBefore('?')
            val tok = WebAdminSecurity.extractCookie(req.headers["cookie"])
            when {
                req.method == "POST" && path == "/api/login" -> {
                    val pin = Regex(""""pin"\s*:\s*"([^"]+)"""").find(req.body.toString(Charsets.UTF_8))?.groupValues?.get(1).orEmpty()
                    val (ip, keys) = WebAdminSecurity.buildRateKeys(req.remoteAddress, req.headers)
                    when (val res = sec.login(pin, expectedPin, ip, keys, isRemote = true)) {
                        is WebAdminSecurity.LoginResult.Success -> {
                            val cookie = "${WebAdminSecurity.SESSION_COOKIE_NAME}=${res.session.token}; Path=/; HttpOnly; SameSite=Strict"
                            McpHttpServer.Response.json(200, """{"ok":true}""", listOf("Set-Cookie" to cookie))
                        }
                        else -> McpHttpServer.Response.json(403, """{"ok":false}""")
                    }
                }
                req.method == "POST" && path == "/api/confirm" -> {
                    val s = sec.validateSession(tok)!!
                    val ch = sec.issueConfirmation(s, "server_stop", "stop", "Confirm")
                    McpHttpServer.Response.json(200, """{"confirmToken":"${ch.token}"}""")
                }
                req.method == "POST" && path == "/api/server/stop" -> {
                    val s = sec.validateSession(tok)!!
                    val ctok = Regex(""""confirmToken"\s*:\s*"([^"]+)"""").find(req.body.toString(Charsets.UTF_8))?.groupValues?.get(1)
                    if (!sec.consumeConfirmation(s, ctok, "server_stop", "stop")) {
                        McpHttpServer.Response.json(409, """{"confirmationRequired":true}""")
                    } else {
                        McpHttpServer.Response.json(200, """{"ok":true}""")
                    }
                }
                req.method == "GET" && path == "/api/logs" -> {
                    val safe = WebAdminLogSanitizer.sanitize("Boot log token=$secretLeak", listOf(expectedPin))
                    McpHttpServer.Response.json(200, """{"lines":["$safe"]}""")
                }
                else -> McpHttpServer.Response.json(404, """{"error":"not found"}""")
            }
        }

        assertTrue(server.start(bindLan = false))
        val port = server.boundPort!!
        try {
            // 1. Unauthenticated access -> 401
            val unauth = rawHttp(port, "GET", "/api/logs")
            assertEquals(401, unauth.code)

            // 2. Login with PIN -> 200 + HttpOnly SameSite=Strict cookie
            val login = rawHttp(port, "POST", "/api/login", body = """{"pin":"654321"}""")
            assertEquals(200, login.code)
            val setCookie = login.headers["set-cookie"].orEmpty()
            assertTrue(setCookie.contains("HttpOnly"))
            assertTrue(setCookie.contains("SameSite=Strict"))
            val cookiePair = setCookie.substringBefore(';')

            // 3. Stop without CSRF header -> 403
            val noCsrf = rawHttp(port, "POST", "/api/server/stop", headers = mapOf("Cookie" to cookiePair), body = "{}")
            assertEquals(403, noCsrf.code)

            // 4. Stop without confirmToken -> 409
            val noConfirm = rawHttp(
                port, "POST", "/api/server/stop",
                headers = mapOf("Cookie" to cookiePair, "X-Minexa-Panel" to "1"),
                body = "{}"
            )
            assertEquals(409, noConfirm.code)

            // 5. Request confirmToken -> stop succeeds once -> replay returns 409
            val confirmResp = rawHttp(
                port, "POST", "/api/confirm",
                headers = mapOf("Cookie" to cookiePair, "X-Minexa-Panel" to "1"),
                body = """{"action":"server_stop"}"""
            )
            assertEquals(200, confirmResp.code)
            val ctok = Regex(""""confirmToken"\s*:\s*"([^"]+)"""").find(confirmResp.body)!!.groupValues[1]

            val stopOk = rawHttp(
                port, "POST", "/api/server/stop",
                headers = mapOf("Cookie" to cookiePair, "X-Minexa-Panel" to "1"),
                body = """{"confirmToken":"$ctok"}"""
            )
            assertEquals(200, stopOk.code)

            val stopReplay = rawHttp(
                port, "POST", "/api/server/stop",
                headers = mapOf("Cookie" to cookiePair, "X-Minexa-Panel" to "1"),
                body = """{"confirmToken":"$ctok"}"""
            )
            assertEquals(409, stopReplay.code)

            // 6. Logs are redacted
            val logs = rawHttp(port, "GET", "/api/logs", headers = mapOf("Cookie" to cookiePair))
            assertEquals(200, logs.code)
            assertFalse(logs.body.contains(secretLeak))
            assertTrue(logs.body.contains("[REDACTED]"))
        } finally {
            server.stop()
        }
    }

    @Test
    fun `guest status mode allows read-only status without PIN while strictly blocking logs and mutations`() {
        val sec = WebAdminSecurity()
        val expectedPin = "654321"
        var guestStatusEnabled = false
        var serverRunning = false
        var activeCore = "Fabric-1.20.4"
        var activeRuntime = "java:Fcl:Java17"
        val installedRuntimes = setOf("java:Fcl:Java17", "java:Fcl:Java21")

        val server = McpHttpServer(
            port = 0,
            remotePreflight = { method, target, headers, remoteAddr ->
                if (!WebAdminSecurity.isPrivateAddress(remoteAddr)) {
                    McpHttpServer.Response.json(403, """{"error":"forbidden"}""")
                } else {
                    val path = target.substringBefore('?')
                    val allowGuestStatus = method == "GET" && path == "/api/status" && guestStatusEnabled
                    if ((method == "GET" && path == "/api/auth/state") || (method == "POST" && path == "/api/login") || allowGuestStatus) {
                        null
                    } else {
                        val tok = WebAdminSecurity.extractCookie(headers["cookie"])
                        if (sec.validateSession(tok) == null) {
                            McpHttpServer.Response.json(401, """{"error":"unauthorized"}""")
                        } else if (method == "POST" && headers[WebAdminSecurity.PANEL_CSRF_HEADER] != "1") {
                            McpHttpServer.Response.json(403, """{"error":"csrf"}""")
                        } else null
                    }
                }
            },
            maxBodyBytes = 64 * 1024
        ) { req ->
            val path = req.path.substringBefore('?')
            val tok = WebAdminSecurity.extractCookie(req.headers["cookie"])
            val session = sec.validateSession(tok)
            when {
                req.method == "POST" && path == "/api/login" -> {
                    val pin = Regex(""""pin"\s*:\s*"([^"]+)"""").find(req.body.toString(Charsets.UTF_8))?.groupValues?.get(1).orEmpty()
                    val (ip, keys) = WebAdminSecurity.buildRateKeys(req.remoteAddress, req.headers)
                    when (val res = sec.login(pin, expectedPin, ip, keys, isRemote = false)) {
                        is WebAdminSecurity.LoginResult.Success -> {
                            val cookie = "${WebAdminSecurity.SESSION_COOKIE_NAME}=${res.session.token}; Path=/; HttpOnly; SameSite=Strict"
                            McpHttpServer.Response.json(200, """{"ok":true}""", listOf("Set-Cookie" to cookie))
                        }
                        else -> McpHttpServer.Response.json(403, """{"ok":false}""")
                    }
                }
                req.method == "GET" && path == "/api/status" -> {
                    if (session == null && !guestStatusEnabled) {
                        McpHttpServer.Response.json(401, """{"error":"unauthorized"}""")
                    } else if (session == null) {
                        McpHttpServer.Response.json(
                            200,
                            """{"readOnly":true,"accessMode":"guest","isRunning":$serverRunning,"playersOnline":3,"tps":20.0}"""
                        )
                    } else {
                        McpHttpServer.Response.json(
                            200,
                            """{"readOnly":false,"accessMode":"admin","activeCoreName":"$activeCore","installedCores":[{"name":"$activeCore"}],"currentRuntime":{"id":"$activeRuntime"},"installedRuntimes":[{"id":"$activeRuntime"}]}"""
                        )
                    }
                }
                req.method == "POST" && path == "/api/confirm" -> {
                    if (session == null) McpHttpServer.Response.json(401, """{"error":"unauthorized"}""")
                    else {
                        val bodyStr = req.body.toString(Charsets.UTF_8)
                        val action = Regex(""""action"\s*:\s*"([^"]+)"""").find(bodyStr)?.groupValues?.get(1).orEmpty()
                        when (action) {
                            WebAdminServerManager.ACTION_CORE_SELECT -> {
                                val coreName = Regex(""""coreName"\s*:\s*"([^"]+)"""").find(bodyStr)?.groupValues?.get(1).orEmpty()
                                val ch = sec.issueConfirmation(session, action, coreName, "Confirm core $coreName")
                                McpHttpServer.Response.json(200, """{"ok":true,"confirmToken":"${ch.token}"}""")
                            }
                            WebAdminServerManager.ACTION_RUNTIME_SELECT -> {
                                val id = Regex(""""id"\s*:\s*"([^"]+)"""").find(bodyStr)?.groupValues?.get(1).orEmpty()
                                val ch = sec.issueConfirmation(session, action, id, "Confirm runtime $id")
                                McpHttpServer.Response.json(200, """{"ok":true,"confirmToken":"${ch.token}"}""")
                            }
                            else -> McpHttpServer.Response.json(400, """{"error":"unsupported action"}""")
                        }
                    }
                }
                req.method == "POST" && path == "/api/core/select" -> {
                    if (session == null) McpHttpServer.Response.json(401, """{"error":"unauthorized"}""")
                    else if (serverRunning) McpHttpServer.Response.json(409, """{"error":"running"}""")
                    else {
                        val bodyStr = req.body.toString(Charsets.UTF_8)
                        val target = Regex(""""coreName"\s*:\s*"([^"]+)"""").find(bodyStr)?.groupValues?.get(1).orEmpty()
                        val ctok = Regex(""""confirmToken"\s*:\s*"([^"]+)"""").find(bodyStr)?.groupValues?.get(1)
                        if (!sec.consumeConfirmation(session, ctok, WebAdminServerManager.ACTION_CORE_SELECT, target)) {
                            McpHttpServer.Response.json(409, """{"confirmationRequired":true}""")
                        } else {
                            activeCore = target
                            McpHttpServer.Response.json(200, """{"ok":true,"activeCoreName":"$activeCore"}""")
                        }
                    }
                }
                req.method == "POST" && path == "/api/runtime/select" -> {
                    if (session == null) McpHttpServer.Response.json(401, """{"error":"unauthorized"}""")
                    else if (serverRunning) McpHttpServer.Response.json(409, """{"error":"running"}""")
                    else {
                        val bodyStr = req.body.toString(Charsets.UTF_8)
                        val id = Regex(""""id"\s*:\s*"([^"]+)"""").find(bodyStr)?.groupValues?.get(1).orEmpty()
                        val ctok = Regex(""""confirmToken"\s*:\s*"([^"]+)"""").find(bodyStr)?.groupValues?.get(1)
                        if (id !in installedRuntimes) McpHttpServer.Response.json(400, """{"error":"not installed"}""")
                        else if (!sec.consumeConfirmation(session, ctok, WebAdminServerManager.ACTION_RUNTIME_SELECT, id)) {
                            McpHttpServer.Response.json(409, """{"confirmationRequired":true}""")
                        } else {
                            activeRuntime = id
                            McpHttpServer.Response.json(200, """{"ok":true,"runtimeId":"$activeRuntime"}""")
                        }
                    }
                }
                req.method == "GET" && path == "/api/logs" -> {
                    if (session == null) McpHttpServer.Response.json(401, """{"error":"unauthorized"}""")
                    else McpHttpServer.Response.json(200, """{"lines":["ok"]}""")
                }
                else -> McpHttpServer.Response.json(404, """{"error":"not found"}""")
            }
        }

        assertTrue(server.start(bindLan = false))
        val port = server.boundPort!!
        try {
            // Guest mode OFF -> /api/status returns 401
            assertEquals(401, rawHttp(port, "GET", "/api/status").code)

            // Turn Guest mode ON -> /api/status returns 200 readOnly=true without installed inventory
            guestStatusEnabled = true
            val guestStatus = rawHttp(port, "GET", "/api/status")
            assertEquals(200, guestStatus.code)
            assertTrue(guestStatus.body.contains(""""readOnly":true"""))
            assertFalse(guestStatus.body.contains("installedCores"))
            assertFalse(guestStatus.body.contains("installedRuntimes"))
            assertFalse(guestStatus.body.contains("currentRuntime"))

            // Guest mode MUST still block logs and all mutations with 401
            assertEquals(401, rawHttp(port, "GET", "/api/logs").code)
            assertEquals(401, rawHttp(port, "POST", "/api/core/select", headers = mapOf("X-Minexa-Panel" to "1"), body = """{"coreName":"Paper-1.21"}""").code)
            assertEquals(401, rawHttp(port, "POST", "/api/runtime/select", headers = mapOf("X-Minexa-Panel" to "1"), body = """{"id":"java:Fcl:Java21"}""").code)

            // Login as admin -> status readOnly=false with inventory; core/runtime switch requires confirmToken
            val login = rawHttp(port, "POST", "/api/login", body = """{"pin":"654321"}""")
            val cookie = login.headers["set-cookie"]!!.substringBefore(';')
            val adminHeaders = mapOf("Cookie" to cookie, "X-Minexa-Panel" to "1")

            val adminStatus = rawHttp(port, "GET", "/api/status", headers = adminHeaders)
            assertEquals(200, adminStatus.code)
            assertTrue(adminStatus.body.contains("installedCores"))
            assertTrue(adminStatus.body.contains("installedRuntimes"))

            // Missing confirmToken rejected with 409
            assertEquals(409, rawHttp(port, "POST", "/api/core/select", headers = adminHeaders, body = """{"coreName":"Paper-1.21"}""").code)
            assertEquals(409, rawHttp(port, "POST", "/api/runtime/select", headers = adminHeaders, body = """{"id":"java:Fcl:Java21"}""").code)

            // Confirm core switch -> bound to target coreName -> wrong target fails and invalidates token
            val badTargetConfirm = rawHttp(port, "POST", "/api/confirm", headers = adminHeaders, body = """{"action":"core_select","coreName":"Paper-1.21"}""")
            assertEquals(200, badTargetConfirm.code)
            val badTargetTok = Regex(""""confirmToken"\s*:\s*"([^"]+)"""").find(badTargetConfirm.body)!!.groupValues[1]
            assertEquals(409, rawHttp(port, "POST", "/api/core/select", headers = adminHeaders, body = """{"coreName":"Fabric-1.20.4","confirmToken":"$badTargetTok"}""").code)
            assertEquals(409, rawHttp(port, "POST", "/api/core/select", headers = adminHeaders, body = """{"coreName":"Paper-1.21","confirmToken":"$badTargetTok"}""").code)

            // Valid confirmToken succeeds once and blocks replay
            val coreConfirm = rawHttp(port, "POST", "/api/confirm", headers = adminHeaders, body = """{"action":"core_select","coreName":"Paper-1.21"}""")
            assertEquals(200, coreConfirm.code)
            val coreTok = Regex(""""confirmToken"\s*:\s*"([^"]+)"""").find(coreConfirm.body)!!.groupValues[1]
            assertEquals(200, rawHttp(port, "POST", "/api/core/select", headers = adminHeaders, body = """{"coreName":"Paper-1.21","confirmToken":"$coreTok"}""").code)
            assertEquals("Paper-1.21", activeCore)
            assertEquals(409, rawHttp(port, "POST", "/api/core/select", headers = adminHeaders, body = """{"coreName":"Paper-1.21","confirmToken":"$coreTok"}""").code)

            // Confirm runtime switch -> single-use
            val rtConfirm = rawHttp(port, "POST", "/api/confirm", headers = adminHeaders, body = """{"action":"runtime_select","id":"java:Fcl:Java21"}""")
            assertEquals(200, rtConfirm.code)
            val rtTok = Regex(""""confirmToken"\s*:\s*"([^"]+)"""").find(rtConfirm.body)!!.groupValues[1]
            assertEquals(200, rawHttp(port, "POST", "/api/runtime/select", headers = adminHeaders, body = """{"id":"java:Fcl:Java21","confirmToken":"$rtTok"}""").code)
            assertEquals("java:Fcl:Java21", activeRuntime)

            // Uninstalled runtime rejected with 400
            assertEquals(400, rawHttp(port, "POST", "/api/runtime/select", headers = adminHeaders, body = """{"id":"java:Termux:Java25"}""").code)

            // Running server blocks core/runtime switches with 409
            serverRunning = true
            assertEquals(409, rawHttp(port, "POST", "/api/core/select", headers = adminHeaders, body = """{"coreName":"Fabric-1.20.4"}""").code)
            assertEquals(409, rawHttp(port, "POST", "/api/runtime/select", headers = adminHeaders, body = """{"id":"java:Fcl:Java17"}""").code)
        } finally {
            server.stop()
        }
    }

    private data class Resp(val code: Int, val headers: Map<String, String>, val body: String)

    private fun rawHttp(
        port: Int,
        method: String,
        path: String,
        headers: Map<String, String> = emptyMap(),
        body: String = ""
    ): Resp {
        Socket("127.0.0.1", port).use { sock ->
            sock.soTimeout = 5000
            val bytes = body.toByteArray(Charsets.UTF_8)
            val req = buildString {
                append("$method $path HTTP/1.1\r\n")
                append("Host: 127.0.0.1:$port\r\n")
                append("Connection: close\r\n")
                if (bytes.isNotEmpty()) {
                    append("Content-Type: application/json\r\n")
                    append("Content-Length: ${bytes.size}\r\n")
                }
                headers.forEach { (k, v) -> append("$k: $v\r\n") }
                append("\r\n")
            }
            val out = sock.getOutputStream()
            out.write(req.toByteArray(Charsets.UTF_8))
            if (bytes.isNotEmpty()) out.write(bytes)
            out.flush()

            val ins = BufferedInputStream(sock.getInputStream())
            val statusLine = readLine(ins)!!
            val code = statusLine.split(' ')[1].toInt()
            val respHeaders = LinkedHashMap<String, String>()
            while (true) {
                val line = readLine(ins) ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) respHeaders[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
            val bodyOut = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                bodyOut.write(buf, 0, n)
            }
            return Resp(code, respHeaders, bodyOut.toString("UTF-8"))
        }
    }

    private fun readLine(ins: BufferedInputStream): String? {
        val out = ByteArrayOutputStream()
        while (true) {
            val b = ins.read()
            if (b == -1) return if (out.size() == 0) null else out.toString("UTF-8")
            if (b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
        }
        return out.toString("UTF-8")
    }
}
