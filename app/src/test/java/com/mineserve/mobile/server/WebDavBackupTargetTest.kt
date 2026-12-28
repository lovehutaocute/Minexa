package com.mineserve.mobile.server

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class WebDavBackupTargetTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `parsePropfindEntries parses Nextcloud and Jianguoyun XML with percent-encoded Chinese names`() {
        val nextcloudXml = """
            <?xml version="1.0"?>
            <d:multistatus xmlns:d="DAV:">
              <d:response>
                <d:href>/remote.php/dav/files/alice/MinexaBackups/paper1/</d:href>
                <d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat>
              </d:response>
              <d:response>
                <d:href>/remote.php/dav/files/alice/MinexaBackups/paper1/world_paper1_2026-12-26_12-00-00_%E8%87%AA%E5%8A%A8.zip</d:href>
                <d:propstat><d:prop><d:resourcetype/><d:getcontentlength>1048576</d:getcontentlength><d:getlastmodified>Sat, 26 Dec 2026 12:00:00 GMT</d:getlastmodified></d:prop></d:propstat>
              </d:response>
            </d:multistatus>
        """.trimIndent()

        val ncEntries = WebDavBackupTarget.parsePropfindEntries(
            nextcloudXml,
            "/remote.php/dav/files/alice/MinexaBackups/paper1/"
        )
        assertEquals(1, ncEntries.size)
        assertEquals("world_paper1_2026-12-26_12-00-00_自动.zip", ncEntries[0].name)
        assertEquals(1048576L, ncEntries[0].sizeBytes)

        val jianguoyunXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <D:multistatus xmlns:D="DAV:">
              <D:response>
                <D:href>/dav/MinexaBackups/fabric/</D:href>
                <D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop></D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/MinexaBackups/fabric/world_fabric_2026-12-25.zip</D:href>
                <D:propstat><D:prop><D:resourcetype/><D:getcontentlength>51200</D:getcontentlength></D:prop></D:propstat>
              </D:response>
            </D:multistatus>
        """.trimIndent()

        val jgyEntries = WebDavBackupTarget.parsePropfindEntries(
            jianguoyunXml,
            "/dav/MinexaBackups/fabric/"
        )
        assertEquals(1, jgyEntries.size)
        assertEquals("world_fabric_2026-12-25.zip", jgyEntries[0].name)
        assertEquals(51200L, jgyEntries[0].sizeBytes)
    }

    @Test
    fun `end to end WebDavBackupTarget over loopback mock supports upload list retention and download`() = runBlocking {
        val stored = ConcurrentHashMap<String, ByteArray>()
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val worker = thread(isDaemon = true) {
            while (running.get()) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    sock.use { s ->
                        val ins = BufferedInputStream(s.getInputStream())
                        val out = s.getOutputStream()
                        val reqLine = readLine(ins) ?: return@use
                        val parts = reqLine.split(' ')
                        val method = parts[0]
                        val path = parts[1]
                        var contentLen = 0
                        while (true) {
                            val h = readLine(ins) ?: break
                            if (h.isEmpty()) break
                            if (h.startsWith("Content-Length:", ignoreCase = true)) {
                                contentLen = h.substringAfter(':').trim().toIntOrNull() ?: 0
                            }
                        }
                        val body = if (contentLen > 0) {
                            val buf = ByteArray(contentLen)
                            var off = 0
                            while (off < contentLen) {
                                val n = ins.read(buf, off, contentLen - off)
                                if (n <= 0) break
                                off += n
                            }
                            buf
                        } else ByteArray(0)

                        when (method) {
                            "MKCOL" -> writeResp(out, 201, "Created", "text/plain", ByteArray(0))
                            "PUT" -> {
                                stored[path] = body
                                writeResp(out, 201, "Created", "text/plain", ByteArray(0))
                            }
                            "DELETE" -> {
                                stored.remove(path)
                                writeResp(out, 204, "No Content", "text/plain", ByteArray(0))
                            }
                            "GET" -> {
                                val data = stored[path]
                                if (data != null) writeResp(out, 200, "OK", "application/zip", data)
                                else writeResp(out, 404, "Not Found", "text/plain", ByteArray(0))
                            }
                            "PROPFIND" -> {
                                val prefix = path.trimEnd('/') + "/"
                                val itemsXml = buildString {
                                    append("""<?xml version="1.0" encoding="utf-8"?><d:multistatus xmlns:d="DAV:">""")
                                    append("""<d:response><d:href>$path</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>""")
                                    stored.entries.forEach { (k, v) ->
                                        if (k == path || k.startsWith(prefix)) {
                                            append("""<d:response><d:href>$k</d:href><d:propstat><d:prop><d:resourcetype/><d:getcontentlength>${v.size}</d:getcontentlength></d:prop></d:propstat></d:response>""")
                                        }
                                    }
                                    append("</d:multistatus>")
                                }
                                writeResp(out, 207, "Multi-Status", "application/xml; charset=utf-8", itemsXml.toByteArray())
                            }
                            else -> writeResp(out, 405, "Method Not Allowed", "text/plain", ByteArray(0))
                        }
                    }
                }
            }
        }

        try {
            val target = WebDavBackupTarget(
                url = "http://127.0.0.1:$port/dav",
                username = "tester",
                password = "app-password",
                remotePath = "/MinexaBackups"
            )
            assertTrue(target.testConnection().isSuccess)

            // 上传 3 份，保留最近 2 份
            val f1 = tmp.newFile("world_srv_2026-12-24_01-00-00_自动.zip").apply { writeText("zip-1") }
            val f2 = tmp.newFile("world_srv_2026-12-25_01-00-00_自动.zip").apply { writeText("zip-2") }
            val f3 = tmp.newFile("world_srv_2026-12-26_01-00-00_自动.zip").apply { writeText("zip-3-latest") }

            WebDavBackupSyncer.syncFileWithTarget(target, f1, "srv", keepCount = 2, retryDelaysMs = longArrayOf(10L))
            WebDavBackupSyncer.syncFileWithTarget(target, f2, "srv", keepCount = 2, retryDelaysMs = longArrayOf(10L))
            val res3 = WebDavBackupSyncer.syncFileWithTarget(target, f3, "srv", keepCount = 2, retryDelaysMs = longArrayOf(10L))
            assertTrue(res3.ok)
            assertEquals(1, res3.prunedCount)

            val remaining = target.listFiles("srv").map { it.name }
            assertEquals(listOf(f3.name, f2.name), remaining)

            val pulled = File(tmp.root, "pulled.zip")
            target.download("srv", f3.name, pulled)
            assertEquals("zip-3-latest", pulled.readText())
        } finally {
            running.set(false)
            runCatching { server.close() }
            worker.join(1000)
        }
    }

    @Test
    fun `syncFileWithTarget retries transient error and fast-fails on 401`() = runBlocking {
        val sample = tmp.newFile("backup.zip").apply { writeText("payload") }

        // 1) Transient failure twice then succeeds on 3rd attempt
        val transientAttempts = AtomicInteger(0)
        val transientTarget = object : BackupTarget {
            override suspend fun testConnection() = Result.success(Unit)
            override suspend fun ensureDir(instanceId: String) {}
            override suspend fun upload(localFile: File, instanceId: String, fileName: String, onProgress: (Long, Long) -> Unit) {
                if (transientAttempts.incrementAndGet() < 3) throw java.io.IOException("timeout")
            }
            override suspend fun listFiles(instanceId: String) = emptyList<RemoteBackupEntry>()
            override suspend fun delete(instanceId: String, fileName: String) {}
            override suspend fun download(instanceId: String, fileName: String, destFile: File, onProgress: (Long, Long) -> Unit) {}
        }
        val okOutcome = WebDavBackupSyncer.syncFileWithTarget(
            target = transientTarget,
            localFile = sample,
            instanceId = "srv",
            keepCount = 3,
            retryDelaysMs = longArrayOf(5L, 5L)
        )
        assertTrue(okOutcome.ok)
        assertEquals(3, transientAttempts.get())

        // 2) HTTP 401 does NOT retry
        val authAttempts = AtomicInteger(0)
        val authFailTarget = object : BackupTarget {
            override suspend fun testConnection() = Result.failure<Unit>(WebDavHttpException(401, "Unauthorized"))
            override suspend fun ensureDir(instanceId: String) {
                authAttempts.incrementAndGet()
                throw WebDavHttpException(401, "应用密码错误")
            }
            override suspend fun upload(localFile: File, instanceId: String, fileName: String, onProgress: (Long, Long) -> Unit) {}
            override suspend fun listFiles(instanceId: String) = emptyList<RemoteBackupEntry>()
            override suspend fun delete(instanceId: String, fileName: String) {}
            override suspend fun download(instanceId: String, fileName: String, destFile: File, onProgress: (Long, Long) -> Unit) {}
        }
        val failOutcome = WebDavBackupSyncer.syncFileWithTarget(
            target = authFailTarget,
            localFile = sample,
            instanceId = "srv",
            keepCount = 3,
            retryDelaysMs = longArrayOf(5L, 5L)
        )
        assertFalse(failOutcome.ok)
        assertEquals(1, authAttempts.get())
    }

    @Test
    fun `isDnsHostName excludes IP literals and sync signature reacts to WebDAV endpoint changes`() {
        assertTrue(WebDavBackupTarget.isDnsHostName("dav.jianguoyun.com"))
        assertTrue(WebDavBackupTarget.isDnsHostName("cloud.example.org"))
        assertFalse(WebDavBackupTarget.isDnsHostName("192.168.1.10"))
        assertFalse(WebDavBackupTarget.isDnsHostName("127.0.0.1"))
        assertFalse(WebDavBackupTarget.isDnsHostName("fd00::1"))
        assertFalse(WebDavBackupTarget.isDnsHostName("::1"))

        val f = tmp.newFile("world_srv_2026-12-26.zip").apply { writeText("data") }
        val cfg1 = com.mineserve.mobile.data.McConfig(
            webDavUrl = "https://dav.jianguoyun.com/dav/",
            webDavRemotePath = "/MinexaBackups"
        )
        val cfg2 = cfg1.copy(webDavUrl = "https://nextcloud.example.com/remote.php/dav/files/u/")
        val cfg3 = cfg1.copy(webDavRemotePath = "/AnotherFolder")

        val sig1 = WebDavBackupSyncer.buildSyncSignature(f, cfg1)
        val sig2 = WebDavBackupSyncer.buildSyncSignature(f, cfg2)
        val sig3 = WebDavBackupSyncer.buildSyncSignature(f, cfg3)
        assertFalse("Changing WebDAV URL must change sync signature", sig1 == sig2)
        assertFalse("Changing WebDAV remotePath must change sync signature", sig1 == sig3)
    }

    @Test
    fun `parseHttpDateToMillis and formatRemoteLastModified convert RFC1123 GMT to local timezone`() {
        val rawGmt = "Sun, 27 Dec 2026 05:15:30 GMT"
        val ms = WebDavBackupTarget.parseHttpDateToMillis(rawGmt)
        assertTrue("Expected positive epoch millis", ms > 0L)

        // 05:15:30 GMT == 13:15:30 Asia/Shanghai (UTC+8)
        val shanghai = java.time.ZoneId.of("Asia/Shanghai")
        assertEquals(
            "2026-12-27 13:15:30",
            WebDavBackupTarget.formatRemoteLastModified(ms, rawGmt, zoneId = shanghai)
        )

        // ISO-8601 UTC format also converts to Asia/Shanghai
        val isoMs = WebDavBackupTarget.parseHttpDateToMillis("2026-12-27T05:00:00Z")
        assertEquals(
            "2026-12-27 13:00:00",
            WebDavBackupTarget.formatRemoteLastModified(isoMs, "", zoneId = shanghai)
        )

        // parsePropfindEntries populates lastModifiedMs cleanly
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <D:multistatus xmlns:D="DAV:">
              <D:response>
                <D:href>/dav/MinexaBackups/srv/test.zip</D:href>
                <D:propstat><D:prop><D:resourcetype/><D:getcontentlength>1024</D:getcontentlength><D:getlastmodified>Sun, 27 Dec 2026 05:15:30 GMT</D:getlastmodified></D:prop></D:propstat>
              </D:response>
            </D:multistatus>
        """.trimIndent()
        val entries = WebDavBackupTarget.parsePropfindEntries(xml, "/dav/MinexaBackups/srv/")
        assertEquals(1, entries.size)
        assertEquals(ms, entries[0].lastModifiedMs)
        assertEquals(
            "2026-12-27 13:15:30",
            WebDavBackupTarget.formatRemoteLastModified(entries[0].lastModifiedMs, entries[0].lastModifiedText, zoneId = shanghai)
        )
    }

    @Test
    fun `isIntervalElapsed prevents 30-minute auto-backup from bypassing 1-hour WebDAV interval`() {
        val base = 1_700_000_000_000L
        // Never synced -> allow immediately
        assertTrue(WebDavBackupSyncer.isIntervalElapsed(0L, base, intervalHours = 1))
        // 30 minutes elapsed with 1h interval -> MUST skip
        assertFalse(WebDavBackupSyncer.isIntervalElapsed(base, base + 30 * 60_000L, intervalHours = 1))
        // 55 minutes elapsed with 1h interval -> MUST skip
        assertFalse(WebDavBackupSyncer.isIntervalElapsed(base, base + 55 * 60_000L, intervalHours = 1))
        // 59 minutes elapsed (within 1-min jitter grace) -> allow
        assertTrue(WebDavBackupSyncer.isIntervalElapsed(base, base + 59 * 60_000L, intervalHours = 1))
        // 60 minutes elapsed -> allow
        assertTrue(WebDavBackupSyncer.isIntervalElapsed(base, base + 60 * 60_000L, intervalHours = 1))
        // 3h interval: 2h elapsed -> MUST skip, 3h elapsed -> allow
        assertFalse(WebDavBackupSyncer.isIntervalElapsed(base, base + 120 * 60_000L, intervalHours = 3))
        assertTrue(WebDavBackupSyncer.isIntervalElapsed(base, base + 180 * 60_000L, intervalHours = 3))
    }

    @Test
    fun `advanced WebDAV schedule supports minute-accurate intervals and daily fixed HH_mm`() {
        val shanghai = java.time.ZoneId.of("Asia/Shanghai")

        // 1) Minute-accurate interval: 25 minutes
        val intervalCfg = com.mineserve.mobile.data.McConfig(
            webDavScheduleMode = com.mineserve.mobile.data.WebDavSyncScheduleMode.Interval,
            webDavSyncIntervalMinutes = 25
        )
        assertEquals(25, intervalCfg.effectiveWebDavIntervalMinutes)
        assertEquals("每 25 分钟同步", WebDavBackupSyncer.formatScheduleSummary(intervalCfg))
        val t0 = 1_766_800_000_000L
        assertFalse(WebDavBackupSyncer.isSyncDue(intervalCfg, t0, t0 + 20 * 60_000L, shanghai))
        assertTrue(WebDavBackupSyncer.isSyncDue(intervalCfg, t0, t0 + 25 * 60_000L, shanghai))

        // Legacy fallback when webDavSyncIntervalMinutes == 0
        val legacyCfg = com.mineserve.mobile.data.McConfig(webDavSyncIntervalHours = 2, webDavSyncIntervalMinutes = 0)
        assertEquals(120, legacyCfg.effectiveWebDavIntervalMinutes)

        // 2) Daily fixed time: 03:30 Asia/Shanghai
        val dailyCfg = com.mineserve.mobile.data.McConfig(
            webDavScheduleMode = com.mineserve.mobile.data.WebDavSyncScheduleMode.Daily,
            webDavDailyHour = 3,
            webDavDailyMinute = 30
        )
        assertEquals("每天 03:30 同步", WebDavBackupSyncer.formatScheduleSummary(dailyCfg))

        val dec27_0200 = java.time.ZonedDateTime.of(2026, 12, 27, 2, 0, 0, 0, shanghai).toInstant().toEpochMilli()
        val dec27_0330 = java.time.ZonedDateTime.of(2026, 12, 27, 3, 30, 0, 0, shanghai).toInstant().toEpochMilli()
        val dec27_0331 = java.time.ZonedDateTime.of(2026, 12, 27, 3, 31, 0, 0, shanghai).toInstant().toEpochMilli()
        val dec27_1400 = java.time.ZonedDateTime.of(2026, 12, 27, 14, 0, 0, 0, shanghai).toInstant().toEpochMilli()
        val dec28_0330 = java.time.ZonedDateTime.of(2026, 12, 28, 3, 30, 0, 0, shanghai).toInstant().toEpochMilli()

        // Before 03:30 -> NOT due (local auto-backup at 02:00 must NOT prematurely upload)
        assertFalse(WebDavBackupSyncer.isSyncDue(dailyCfg, 0L, dec27_0200, shanghai))
        assertEquals(dec27_0330, WebDavBackupSyncer.computeNextScheduledRunMs(dailyCfg, 0L, dec27_0200, shanghai))

        // At 03:30 -> due!
        assertTrue(WebDavBackupSyncer.isSyncDue(dailyCfg, 0L, dec27_0330, shanghai))

        // Already synced at 03:31 -> later at 14:00 MUST skip, and next scheduled run is tomorrow 03:30
        assertFalse(WebDavBackupSyncer.isSyncDue(dailyCfg, dec27_0331, dec27_1400, shanghai))
        assertEquals(dec28_0330, WebDavBackupSyncer.computeNextScheduledRunMs(dailyCfg, dec27_0331, dec27_1400, shanghai))
    }

    @Test
    fun `pruneRemoteBackups keeps newest backup by timestamp across world server and custom prefixes`() = runBlocking {
        val deleted = mutableListOf<String>()
        val fakeTarget = object : BackupTarget {
            override suspend fun testConnection() = Result.success(Unit)
            override suspend fun ensureDir(instanceId: String) {}
            override suspend fun upload(localFile: File, instanceId: String, fileName: String, onProgress: (Long, Long) -> Unit) {}
            override suspend fun listFiles(instanceId: String) = listOf(
                // Older world_ backup alphabetically sorts AFTER custom_ & server_ — must still be pruned first!
                RemoteBackupEntry("world_srv_2026-12-20_01-00-00_自动.zip", 100L, lastModifiedMs = 1_000L),
                RemoteBackupEntry("server_srv_2026-12-26_01-00-00_Fabric_自动.zip", 200L, lastModifiedMs = 2_000L),
                RemoteBackupEntry("custom_srv_2026-12-27_01-00-00_Fabric_WCA_自动.zip", 300L, lastModifiedMs = 3_000L)
            )
            override suspend fun delete(instanceId: String, fileName: String) { deleted += fileName }
            override suspend fun download(instanceId: String, fileName: String, destFile: File, onProgress: (Long, Long) -> Unit) {}
        }

        val count = WebDavBackupSyncer.pruneRemoteBackups(
            target = fakeTarget,
            instanceId = "srv",
            keepCount = 2,
            keepFileName = "custom_srv_2026-12-27_01-00-00_Fabric_WCA_自动.zip"
        )
        assertEquals(1, count)
        assertEquals(listOf("world_srv_2026-12-20_01-00-00_自动.zip"), deleted)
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

    private fun writeResp(out: java.io.OutputStream, code: Int, reason: String, ct: String, body: ByteArray) {
        val head = "HTTP/1.1 $code $reason\r\nContent-Type: $ct\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.US_ASCII))
        if (body.isNotEmpty()) out.write(body)
        out.flush()
    }
}
