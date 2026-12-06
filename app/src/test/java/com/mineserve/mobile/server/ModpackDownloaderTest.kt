package com.mineserve.mobile.server

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class ModpackDownloaderTest {

    private data class MockResponse(val status: Int, val body: ByteArray = ByteArray(0))

    private fun shaHex(bytes: ByteArray, alg: String): String =
        MessageDigest.getInstance(alg).digest(bytes).joinToString("") { "%02x".format(it) }

    private fun withMockHttpServer(
        handler: (String) -> MockResponse,
        block: (String) -> Unit
    ) {
        val server = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        val running = AtomicBoolean(true)
        val pool = Executors.newCachedThreadPool()
        val acceptThread = Thread {
            while (running.get()) {
                val socket = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                pool.execute {
                    socket.use { s ->
                        val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.ISO_8859_1))
                        val requestLine = reader.readLine() ?: return@use
                        val path = requestLine.split(' ').getOrNull(1) ?: "/"
                        while (true) {
                            val header = reader.readLine() ?: break
                            if (header.isEmpty()) break
                        }
                        val resp = handler(path)
                        val reason = when (resp.status) {
                            200 -> "OK"
                            404 -> "Not Found"
                            503 -> "Service Unavailable"
                            else -> "Status"
                        }
                        val out = s.getOutputStream()
                        val head = "HTTP/1.1 ${resp.status} $reason\r\n" +
                            "Content-Length: ${resp.body.size}\r\n" +
                            "Connection: close\r\n\r\n"
                        out.write(head.toByteArray(Charsets.ISO_8859_1))
                        if (resp.body.isNotEmpty()) out.write(resp.body)
                        out.flush()
                    }
                }
            }
        }
        acceptThread.start()
        try {
            block("http://127.0.0.1:${server.localPort}")
        } finally {
            running.set(false)
            runCatching { server.close() }
            pool.shutdownNow()
        }
    }

    @Test
    fun downloadsConcurrentlyWithStreamingHashAndSkipsExistingValidFiles() {
        val dir = Files.createTempDirectory("modpack-dl-concurrent").toFile().apply { deleteOnExit() }
        val inFlight = AtomicInteger(0)
        val maxConcurrent = AtomicInteger(0)
        val requestCount = AtomicInteger(0)

        val payloads = (1..12).associate { idx ->
            val data = ("mod-binary-payload-$idx-" + "x".repeat(4096)).toByteArray()
            "mod-$idx.jar" to data
        }

        withMockHttpServer(
            handler = { path ->
                requestCount.incrementAndGet()
                val active = inFlight.incrementAndGet()
                maxConcurrent.accumulateAndGet(active, ::maxOf)
                try {
                    Thread.sleep(100)
                    val name = path.substringAfterLast('/')
                    val bytes = payloads[name]
                    if (bytes == null) MockResponse(404) else MockResponse(200, bytes)
                } finally {
                    inFlight.decrementAndGet()
                }
            }
        ) { baseUrl ->
            val preExistingName = "mod-1.jar"
            File(dir, "mods/$preExistingName").apply {
                parentFile.mkdirs()
                writeBytes(payloads.getValue(preExistingName))
            }

            val tasks = payloads.entries.map { (name, bytes) ->
                ModpackDownloader.Task(
                    id = name,
                    target = File(dir, "mods/$name"),
                    urls = listOf("$baseUrl/mods/$name"),
                    expectedSha1 = if (name.endsWith("2.jar")) null else shaHex(bytes, "SHA-1"),
                    expectedSha512 = if (name.endsWith("2.jar")) shaHex(bytes, "SHA-512") else null
                )
            }

            val result = runBlocking {
                ModpackDownloader.downloadAll(tasks = tasks, parallelism = 6, failFast = true)
            }

            assertEquals(11, result.downloadedCount)
            assertEquals(1, result.skippedCount)
            assertTrue(result.failedTasks.isEmpty())
            assertEquals(11, requestCount.get())
            assertTrue("应实际并发执行（maxConcurrent=${maxConcurrent.get()}）", maxConcurrent.get() >= 3)
            for ((name, expected) in payloads) {
                assertEquals(expected.size.toLong(), File(dir, "mods/$name").length())
            }
        }
    }

    @Test
    fun retriesTransient503AndFallsBackToMirrorAndRejectsCorruptHash() {
        val dir = Files.createTempDirectory("modpack-dl-retry").toFile().apply { deleteOnExit() }
        val goodBytes = "valid-mod-jar-content".toByteArray()
        val goodSha1 = shaHex(goodBytes, "SHA-1")
        val flakyHits = AtomicInteger(0)

        withMockHttpServer(
            handler = { path ->
                when (path) {
                    "/flaky.jar" -> {
                        if (flakyHits.incrementAndGet() == 1) MockResponse(503) else MockResponse(200, goodBytes)
                    }
                    "/bad.jar" -> MockResponse(200, "corrupted-content".toByteArray())
                    "/mirror.jar" -> MockResponse(200, goodBytes)
                    else -> MockResponse(404)
                }
            }
        ) { baseUrl ->
            val tasks = listOf(
                ModpackDownloader.Task(
                    id = "flaky",
                    target = File(dir, "mods/flaky.jar"),
                    urls = listOf("$baseUrl/flaky.jar"),
                    expectedSha1 = goodSha1
                ),
                ModpackDownloader.Task(
                    id = "fallback",
                    target = File(dir, "mods/fallback.jar"),
                    urls = listOf("$baseUrl/bad.jar", "$baseUrl/mirror.jar"),
                    expectedSha1 = goodSha1
                ),
                ModpackDownloader.Task(
                    id = "always-bad",
                    target = File(dir, "mods/always-bad.jar"),
                    urls = listOf("$baseUrl/bad.jar"),
                    expectedSha1 = goodSha1
                )
            )

            val result = runBlocking {
                ModpackDownloader.downloadAll(tasks = tasks, parallelism = 3, failFast = false)
            }

            assertEquals(2, result.downloadedCount)
            assertEquals(1, result.failedTasks.size)
            assertEquals("always-bad", result.failedTasks.first().first.id)
            assertTrue(File(dir, "mods/flaky.jar").isFile)
            assertTrue(File(dir, "mods/fallback.jar").isFile)
            assertFalse("校验失败的目标文件不应落盘", File(dir, "mods/always-bad.jar").exists())
            val leftoverParts = File(dir, "mods").listFiles()?.filter { it.name.endsWith(".part") }.orEmpty()
            assertTrue("不应遗留临时 .part 文件: $leftoverParts", leftoverParts.isEmpty())
        }
    }
}
