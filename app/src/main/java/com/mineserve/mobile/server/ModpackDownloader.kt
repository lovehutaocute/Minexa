package com.mineserve.mobile.server

import com.mineserve.mobile.data.DownloadPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * 整合包高并发下载引擎（纯 JVM，无 Android 依赖，便于单元测试）：
 *
 * 针对整合包导入（100~400 个独立小/中体积 JAR 文件）的根因瓶颈设计：
 *  1. **有界协程并发**（默认 4~8 路并发，遵循 [DownloadPrefs] 配置），消除串行 RTT 累加；
 *  2. **HTTP/1.1 Keep-Alive 连接池复用**：提高 `http.maxConnections` 并在 2xx 读至 EOF 后不调用
 *     `disconnect()`，避免每个模组重复 TCP + TLS 1.3 握手；
 *  3. **单遍流式哈希校验 + 128 KB 缓冲写入 `.part` 后原子改名**：下载过程中实时计算 SHA-1/SHA-512，
 *     省去在 Android FUSE 上对每个文件再读盘校验一遍的双倍磁盘 I/O；
 *  4. **瞬断自动退避重试 + 429 `Retry-After` 感知 + 跨协议重定向跟随**：避免单个网络抖动导致整包导入前功尽弃；
 *  5. **滑动窗口实时网速统计**，供导入进度条实时反馈下载吞吐。
 */
internal object ModpackDownloader {

    private const val STREAM_BUFFER_BYTES = 128 * 1024
    private const val CONNECT_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_MS = 45_000
    private const val MAX_ATTEMPTS = 3
    private const val MAX_REDIRECTS = 5
    private const val DEFAULT_MIN_PARALLELISM = 4
    private const val DEFAULT_MAX_PARALLELISM = 8
    private const val USER_AGENT = "Mineoxa/1.5"

    init {
        ensureKeepAlivePoolConfigured()
    }

    internal fun ensureKeepAlivePoolConfigured() {
        runCatching {
            System.setProperty("http.keepAlive", "true")
            val current = System.getProperty("http.maxConnections")?.toIntOrNull() ?: 5
            if (current < 16) {
                System.setProperty("http.maxConnections", "16")
            }
        }
    }

    data class Task(
        val id: String,
        val target: File,
        val urls: List<String>,
        val expectedSha1: String? = null,
        val expectedSha512: String? = null
    )

    data class BatchProgress(
        val completedCount: Int,
        val totalCount: Int,
        val downloadedBytes: Long,
        val bytesPerSecond: Long,
        val currentFileName: String
    )

    data class BatchResult(
        val downloadedCount: Int,
        val skippedCount: Int,
        val failedTasks: List<Pair<Task, Throwable>>,
        val totalBytesDownloaded: Long,
        val elapsedMs: Long
    )

    /** 依据用户下载偏好决定整合包文件并发数：关闭多线程时退回 1，否则控制在 4~8 路（兼顾吞吐与防 CDN 429）。 */
    fun recommendedParallelism(taskCount: Int): Int {
        if (taskCount <= 1) return 1
        if (!DownloadPrefs.isEnabled()) return 1
        val desired = DownloadPrefs.threadCount().coerceIn(DEFAULT_MIN_PARALLELISM, DEFAULT_MAX_PARALLELISM)
        return minOf(desired, taskCount)
    }

    suspend fun downloadAll(
        tasks: List<Task>,
        parallelism: Int = recommendedParallelism(tasks.size),
        failFast: Boolean = true,
        onProgress: (BatchProgress) -> Unit = {}
    ): BatchResult = coroutineScope {
        val startedAtMs = System.currentTimeMillis()
        if (tasks.isEmpty()) {
            return@coroutineScope BatchResult(0, 0, emptyList(), 0L, 0L)
        }
        ensureKeepAlivePoolConfigured()

        // 预先批量创建去重后的父目录，避免多线程并发在 FUSE 上重复 stat/mkdirs。
        val uniqueParents = LinkedHashSet<File>()
        for (task in tasks) {
            task.target.parentFile?.let { uniqueParents += it }
        }
        for (dir in uniqueParents) {
            if (!dir.isDirectory) dir.mkdirs()
        }

        val effectiveParallelism = parallelism.coerceIn(1, maxOf(1, tasks.size))
        val permits = Semaphore(effectiveParallelism)
        val completedCount = AtomicInteger(0)
        val downloadedCount = AtomicInteger(0)
        val skippedCount = AtomicInteger(0)
        val totalBytes = AtomicLong(0L)
        val failed = java.util.concurrent.ConcurrentLinkedQueue<Pair<Task, Throwable>>()
        val speedTracker = SlidingSpeedTracker()
        val lastChunkEmitMs = AtomicLong(0L)

        val jobs = tasks.map { task ->
            async(Dispatchers.IO) {
                permits.withPermit {
                    currentCoroutineContext().ensureActive()
                    val fileName = task.target.name
                    try {
                        if (task.urls.isEmpty()) {
                            // 无下载地址但条目存在（例如已随 overrides 打包），视为跳过
                            skippedCount.incrementAndGet()
                        } else if (isAlreadyValid(task.target, task.expectedSha1, task.expectedSha512)) {
                            skippedCount.incrementAndGet()
                        } else {
                            downloadSingleWithRetry(
                                task = task,
                                onBytesChunk = { delta ->
                                    val total = totalBytes.addAndGet(delta)
                                    val now = System.currentTimeMillis()
                                    val prev = lastChunkEmitMs.get()
                                    if (now - prev >= 100L && lastChunkEmitMs.compareAndSet(prev, now)) {
                                        val bps = speedTracker.record(total)
                                        onProgress(
                                            BatchProgress(
                                                completedCount = completedCount.get(),
                                                totalCount = tasks.size,
                                                downloadedBytes = total,
                                                bytesPerSecond = bps,
                                                currentFileName = fileName
                                            )
                                        )
                                    }
                                }
                            )
                            downloadedCount.incrementAndGet()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        if (failFast) throw e
                        failed.add(task to e)
                    } finally {
                        val done = completedCount.incrementAndGet()
                        val total = totalBytes.get()
                        val bps = speedTracker.current(total)
                        onProgress(
                            BatchProgress(
                                completedCount = done,
                                totalCount = tasks.size,
                                downloadedBytes = total,
                                bytesPerSecond = bps,
                                currentFileName = fileName
                            )
                        )
                    }
                }
            }
        }
        jobs.awaitAll()

        BatchResult(
            downloadedCount = downloadedCount.get(),
            skippedCount = skippedCount.get(),
            failedTasks = failed.toList(),
            totalBytesDownloaded = totalBytes.get(),
            elapsedMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
        )
    }

    internal suspend fun downloadSingleWithRetry(
        task: Task,
        onBytesChunk: (Long) -> Unit = {}
    ) {
        var lastError: Throwable? = null
        val urls = task.urls
        for (attempt in 0 until MAX_ATTEMPTS) {
            var retryAfterMs = 0L
            for (url in urls) {
                currentCoroutineContext().ensureActive()
                try {
                    streamDownloadAndVerify(
                        urlStr = url,
                        target = task.target,
                        expectedSha1 = task.expectedSha1,
                        expectedSha512 = task.expectedSha512,
                        onBytesChunk = onBytesChunk
                    )
                    return
                } catch (e: CancellationException) {
                    throw e
                } catch (e: HttpRetryableException) {
                    lastError = e
                    retryAfterMs = maxOf(retryAfterMs, e.retryAfterMs)
                } catch (e: Exception) {
                    lastError = e
                }
            }
            if (attempt < MAX_ATTEMPTS - 1) {
                val backoffMs = maxOf(retryAfterMs, 500L * (attempt + 1) * (attempt + 1))
                delay(backoffMs.coerceAtMost(10_000L))
            }
        }
        throw IOException("整合包文件下载失败: ${task.target.name}", lastError)
    }

    private class HttpRetryableException(
        message: String,
        val retryAfterMs: Long = 0L
    ) : IOException(message)

    /**
     * 单遍流式下载 + 边下边算摘要 + 写入 `.part` 后原子改名。
     *
     * 正常读至 EOF 后不调用 `conn.disconnect()`，以便 `HttpURLConnection` 复用底层 Keep-Alive 连接。
     */
    private suspend fun streamDownloadAndVerify(
        urlStr: String,
        target: File,
        expectedSha1: String?,
        expectedSha512: String?,
        onBytesChunk: (Long) -> Unit
    ) {
        target.parentFile?.let { if (!it.isDirectory) it.mkdirs() }
        val tempFile = File(
            target.parentFile,
            "${target.name}.${Thread.currentThread().id}.${System.nanoTime()}.part"
        )
        var conn: HttpURLConnection? = null
        var keepAliveReusable = false
        try {
            conn = openFollowingRedirects(urlStr)
            val code = conn.responseCode
            if (code == 429 || code in 500..599) {
                val retryAfterSec = conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull() ?: 0L
                runCatching { conn.errorStream?.close() }
                throw HttpRetryableException("HTTP $code", (retryAfterSec * 1000L).coerceIn(0L, 10_000L))
            }
            if (code !in 200..299) {
                runCatching { conn.errorStream?.close() }
                throw IOException("HTTP $code")
            }

            val expectedLength = conn.contentLengthLong
            val hashAlg = when {
                !expectedSha1.isNullOrBlank() -> "SHA-1" to expectedSha1.lowercase(Locale.US)
                !expectedSha512.isNullOrBlank() -> "SHA-512" to expectedSha512.lowercase(Locale.US)
                else -> null
            }
            val digest = hashAlg?.let { MessageDigest.getInstance(it.first) }
            val buffer = ByteArray(STREAM_BUFFER_BYTES)
            var written = 0L

            conn.inputStream.use { input ->
                BufferedOutputStream(FileOutputStream(tempFile), STREAM_BUFFER_BYTES).use { output ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (read == 0) continue
                        output.write(buffer, 0, read)
                        digest?.update(buffer, 0, read)
                        written += read
                        onBytesChunk(read.toLong())
                    }
                    output.flush()
                }
            }
            // 成功将响应体读至 EOF 并关闭流：允许底层 socket 回到 Keep-Alive 连接池
            keepAliveReusable = true

            if (expectedLength > 0L && written != expectedLength) {
                throw IOException("文件下载不完整: ${target.name}（期望 $expectedLength 字节，实际 $written 字节）")
            }
            if (hashAlg != null && digest != null) {
                val actualHex = toHex(digest.digest())
                if (actualHex != hashAlg.second) {
                    throw IOException("整合包文件 ${hashAlg.first} 校验失败: ${target.name}")
                }
            }

            if (target.exists() && !target.delete()) {
                // 某些文件系统不允许覆盖前先删除失败，直接尝试 rename/copy
            }
            if (!tempFile.renameTo(target)) {
                tempFile.copyTo(target, overwrite = true)
                tempFile.delete()
            }
        } finally {
            if (!keepAliveReusable) {
                runCatching { conn?.disconnect() }
            }
            if (tempFile.exists()) {
                runCatching { tempFile.delete() }
            }
        }
    }

    /** 显式处理 301/302/303/307/308（含 HTTP <-> HTTPS 跨协议跳转），同时保持 Keep-Alive 头。 */
    private fun openFollowingRedirects(initialUrl: String): HttpURLConnection {
        var currentUrl = initialUrl
        repeat(MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Connection", "keep-alive")
                setRequestProperty("Accept-Encoding", "identity")
            }
            val code = conn.responseCode
            if (code in setOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                runCatching { conn.inputStream?.close() }
                conn.disconnect()
                if (location.isNullOrBlank()) throw IOException("重定向缺少 Location 头")
                currentUrl = URL(URL(currentUrl), location).toString()
            } else {
                return conn
            }
        }
        throw IOException("重定向次数过多: $initialUrl")
    }

    internal fun isAlreadyValid(file: File, expectedSha1: String?, expectedSha512: String?): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        if (!expectedSha1.isNullOrBlank()) {
            return runCatching { digestHex(file, "SHA-1") == expectedSha1.lowercase(Locale.US) }.getOrDefault(false)
        }
        if (!expectedSha512.isNullOrBlank()) {
            return runCatching { digestHex(file, "SHA-512") == expectedSha512.lowercase(Locale.US) }.getOrDefault(false)
        }
        return false
    }

    internal fun digestHex(file: File, algorithm: String): String {
        val digest = MessageDigest.getInstance(algorithm)
        FileInputStream(file).use { input ->
            val buffer = ByteArray(STREAM_BUFFER_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return toHex(digest.digest())
    }

    private fun toHex(bytes: ByteArray): String {
        val hexChars = "0123456789abcdef"
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = hexChars[v ushr 4]
            out[i * 2 + 1] = hexChars[v and 0x0F]
        }
        return String(out)
    }

    /** 线程安全的 3 秒滑动窗口网速计算器，限频采样避免多线程竞争。 */
    private class SlidingSpeedTracker {
        private val lock = Any()
        private val samples = ArrayDeque<Pair<Long, Long>>()
        private var lastSampleAtMs = 0L
        @Volatile private var cachedBps = 0L

        fun record(totalBytes: Long): Long {
            val now = System.currentTimeMillis()
            if (now - lastSampleAtMs < 150L) return cachedBps
            synchronized(lock) {
                if (now - lastSampleAtMs < 150L) return cachedBps
                lastSampleAtMs = now
                samples.addLast(now to totalBytes)
                val cutoff = now - 3_000L
                while (samples.size > 2 && samples.first().first < cutoff) {
                    samples.removeFirst()
                }
                cachedBps = computeLocked()
                return cachedBps
            }
        }

        fun current(totalBytes: Long): Long {
            val now = System.currentTimeMillis()
            synchronized(lock) {
                val cutoff = now - 3_000L
                while (samples.size > 2 && samples.first().first < cutoff) {
                    samples.removeFirst()
                }
                if (samples.isEmpty() || totalBytes > samples.last().second) {
                    samples.addLast(now to totalBytes)
                }
                cachedBps = computeLocked()
                return cachedBps
            }
        }

        private fun computeLocked(): Long {
            if (samples.size < 2) return 0L
            val first = samples.first()
            val last = samples.last()
            val elapsed = last.first - first.first
            val delta = last.second - first.second
            return if (elapsed > 0L && delta > 0L) delta * 1_000L / elapsed else 0L
        }
    }
}
