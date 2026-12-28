package com.mineserve.mobile.runtime

import android.util.Log
import com.mineserve.mobile.server.SessionLogReader
import com.mineserve.mobile.ui.terminal.TerminalBuffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.io.Writer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * 运行时日志与启动会话记录器：负责 `mineserve.log` 异步落盘、安装现场捕获、
 * `LaunchSession` 切片边界管理以及终端缓冲区推送。
 */
internal class RuntimeSessionLogger(
    private val paths: RuntimePaths,
    private val executor: CommandExecutor
) {
    val mcTerminalBuffer = TerminalBuffer(initialCols = 80, initialRows = 24)
    private val _mcTerminalVersion = MutableStateFlow(0L)
    val mcTerminalVersion: StateFlow<Long> = _mcTerminalVersion.asStateFlow()

    @Volatile
    var lastLaunchEnvSummary: String? = null

    @Volatile
    var lastNativeAbortDiagnostics: String? = null

    @Volatile
    var lastMcLogFile: File? = null

    @Volatile
    var lastMcLogStartOffset: Long = 0L

    @Volatile
    private var currentSession: LaunchSession? = null

    val sessionLogLock = Any()
    private var sessionLogOut: FileOutputStream? = null
    private var sessionLogStreamOwner: LaunchSession? = null

    private val appLogFile: File
        get() = File(paths.installer.rootDir, "home/logs/mineserve.log")

    private val appLogQueue = LinkedBlockingQueue<String>(APP_LOG_QUEUE_LIMIT)

    @Volatile
    private var appLogWriterStarted = false
    private val appLogLock = Any()
    private var appLogWriter: Writer? = null
    private var appLogBytes = 0L

    private val installCaptureLock = Any()
    private var installCaptureDepth = 0
    private var installCaptureLines: ArrayDeque<String>? = null

    fun notifyTerminalUpdated() {
        _mcTerminalVersion.value = mcTerminalBuffer.version
    }

    fun lastLaunchEnvironment(): String? = lastLaunchEnvSummary

    fun lastNativeAbort(): String? = lastNativeAbortDiagnostics

    fun currentLaunchSession(): LaunchSession? = currentSession

    fun freezeLaunchSession(): LaunchSession? {
        val session = currentSession ?: return null
        synchronized(sessionLogLock) { closeSessionLogStreamLocked() }
        val length = runCatching { session.logFile.length() }.getOrDefault(session.startOffset)
        session.freeze(length)
        return session
    }

    private fun closeSessionLogStreamLocked() {
        runCatching { sessionLogOut?.close() }
        sessionLogOut = null
        sessionLogStreamOwner = null
    }

    fun beginInstallCapture() {
        synchronized(installCaptureLock) {
            if (installCaptureDepth++ == 0) installCaptureLines = ArrayDeque()
        }
    }

    fun endInstallCapture(): List<String> = synchronized(installCaptureLock) {
        if (installCaptureDepth == 0) return emptyList()
        installCaptureDepth--
        if (installCaptureDepth > 0) return emptyList()
        val out = installCaptureLines?.toList().orEmpty()
        installCaptureLines = null
        out
    }

    private fun captureInstallLine(line: String) {
        synchronized(installCaptureLock) {
            val buffer = installCaptureLines ?: return
            if (buffer.size >= INSTALL_CAPTURE_MAX_LINES) buffer.removeFirst()
            buffer.addLast(line)
        }
    }

    private fun openAppLogWriter(): Writer? = runCatching {
        val file = appLogFile
        file.parentFile?.mkdirs()
        rotateAppLogIfNeeded(file)
        appLogBytes = file.length()
        FileOutputStream(file, true).bufferedWriter(Charsets.UTF_8)
    }.getOrNull()

    private fun rotateAppLogIfNeeded(file: File) {
        if (file.length() <= APP_LOG_MAX_BYTES) return
        val prev = File(file.parentFile, file.name + ".1")
        runCatching { prev.delete() }
        runCatching { file.renameTo(prev) }
    }

    private fun persistAppLog(line: String) {
        captureInstallLine(line)
        if (APP_LOG_KEEP_MARKERS.none { line.contains(it) }) return
        startAppLogWriterIfNeeded()
        appLogQueue.offer(line)
    }

    private fun startAppLogWriterIfNeeded() {
        if (appLogWriterStarted) return
        synchronized(appLogLock) {
            if (appLogWriterStarted) return
            appLogWriterStarted = true
            Thread({
                while (true) {
                    val line = try {
                        appLogQueue.poll(1, TimeUnit.SECONDS)
                    } catch (_: InterruptedException) {
                        return@Thread
                    }
                    try {
                        if (line != null) {
                            val writer = appLogWriter ?: openAppLogWriter()?.also { appLogWriter = it }
                            if (writer != null) {
                                writer.write(line)
                                writer.write("\n")
                                writer.flush()
                                appLogBytes += line.length + 1L
                                if (appLogBytes > APP_LOG_MAX_BYTES) {
                                    runCatching { writer.close() }
                                    appLogWriter = null
                                }
                            }
                        }
                    } catch (e: Exception) {
                        runCatching { appLogWriter?.close() }
                        appLogWriter = null
                        Log.w(TAG, "写入 mineserve.log 失败: ${e.message}")
                    }
                }
            }, "mineserve-app-log").apply { isDaemon = true }.start()
        }
    }

    fun readAppLogTail(maxLines: Int = 400): List<String> {
        val file = appLogFile
        if (!file.isFile) return emptyList()
        return runCatching {
            val window = 256L * 1024
            RandomAccessFile(file, "r").use { raf ->
                val size = raf.length()
                val from = (size - window).coerceAtLeast(0L)
                val buf = ByteArray((size - from).toInt())
                raf.seek(from)
                raf.readFully(buf)
                val text = String(buf, Charsets.UTF_8)
                val lines = text.split('\n')
                (if (from > 0L) lines.drop(1) else lines).takeLast(maxLines)
            }
        }.getOrDefault(emptyList())
    }

    fun clearAppLog() {
        runCatching { appLogFile.takeIf { it.isFile }?.writeText("") }
    }

    fun emitLog(line: String) {
        executor.emit(line)
        mcTerminalBuffer.feedText(line + "\r\n")
        _mcTerminalVersion.value = mcTerminalBuffer.version
        runCatching { persistAppLog(line) }
        appendToSessionLog(line)
    }

    fun appendToSessionLog(line: String) {
        val session = currentSession ?: return
        if (session.isFrozen) return
        runCatching {
            synchronized(sessionLogLock) {
                if (session.isFrozen) return
                if (sessionLogStreamOwner !== session || sessionLogOut == null) {
                    closeSessionLogStreamLocked()
                    sessionLogOut = FileOutputStream(session.logFile, true)
                    sessionLogStreamOwner = session
                }
                sessionLogOut?.write((line + "\n").toByteArray(Charsets.UTF_8))
            }
        }
    }

    fun writeSessionBytesLocked(block: () -> Unit) {
        synchronized(sessionLogLock) {
            block()
        }
    }

    fun onConsoleLogRotated(logFile: File) {
        synchronized(sessionLogLock) {
            closeSessionLogStreamLocked()
            if (lastMcLogFile == logFile) {
                lastMcLogStartOffset = 0L
            }
            val session = currentSession
            if (session != null && !session.isFrozen && session.logFile == logFile) {
                session.resetStartOffset(0L)
            }
        }
    }

    fun prepareMcLogFile(serverDir: File): File {
        val file = File(serverDir, RuntimePaths.MC_CONSOLE_LOG_NAME)
        synchronized(sessionLogLock) {
            closeSessionLogStreamLocked()
            file.parentFile?.mkdirs()
            rotateConsoleLogIfNeeded(file)
            file.createNewFile()
            lastMcLogFile = file
            lastMcLogStartOffset = file.length()
            currentSession = LaunchSession(
                id = "${System.currentTimeMillis()}-${serverDir.name}",
                dirName = serverDir.name,
                logFile = file,
                startOffset = lastMcLogStartOffset,
                startedAt = System.currentTimeMillis()
            )
        }
        return file
    }

    private fun rotateConsoleLogIfNeeded(file: File) {
        if (!file.isFile || file.length() <= CONSOLE_LOG_MAX_BYTES) return
        val prev = File(file.parentFile, file.name + ".1")
        runCatching { prev.delete() }
        if (!runCatching { file.renameTo(prev) }.getOrDefault(false)) {
            runCatching { FileOutputStream(file, false).close() }
        }
    }

    suspend fun readRecentMcLog(
        dirName: String,
        maxLines: Int = 300,
        fromOffset: Long = 0L
    ): List<String> = withContext(Dispatchers.IO) {
        val source = paths.mcLogFileFor(dirName) ?: return@withContext emptyList()
        if (fromOffset <= 0L) {
            return@withContext source.useLines(Charsets.UTF_8) { lines ->
                lines.toList().takeLast(maxLines)
            }
        }
        val length = source.length()
        if (length <= fromOffset) return@withContext emptyList()
        val start = maxOf(fromOffset, length - LOG_TAIL_WINDOW_BYTES)
        val bytes = RandomAccessFile(source, "r").use { raf ->
            raf.seek(start)
            val size = (length - start).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            ByteArray(size).also { raf.readFully(it) }
        }
        val lines = String(bytes, Charsets.UTF_8).split('\n')
        val body = if (start > fromOffset) lines.drop(1) else lines
        body.takeLast(maxLines).filter { it.isNotEmpty() }
    }

    suspend fun readLastMcRunLog(maxBytes: Long = 4L * 1024L * 1024L): String = withContext(Dispatchers.IO) {
        currentSession?.let { session ->
            val frozen = session.frozenEndOffset
            val end = frozen ?: session.logFile.length()
            return@withContext SessionLogReader.read(session.logFile, session.startOffset, end, maxBytes)
                ?.text.orEmpty()
        }
        val file = lastMcLogFile ?: return@withContext ""
        if (!file.isFile) return@withContext ""
        SessionLogReader.read(file, lastMcLogStartOffset, file.length(), maxBytes)?.text.orEmpty()
    }

    fun readSessionLog(session: LaunchSession, maxBytes: Long = SessionLogReader.DEFAULT_MAX_BYTES): String {
        val end = session.effectiveEnd(runCatching { session.logFile.length() }.getOrDefault(0L))
        return SessionLogReader.read(session.logFile, session.startOffset, end, maxBytes)?.text.orEmpty()
    }

    companion object {
        private const val TAG = "TermuxRuntime"
        private const val APP_LOG_QUEUE_LIMIT = 4096
        private const val INSTALL_CAPTURE_MAX_LINES = 4000
        private const val APP_LOG_MAX_BYTES = 4L * 1024 * 1024
        internal const val CONSOLE_LOG_MAX_BYTES = ServerProcessRunner.DEFAULT_MAX_LOG_BYTES
        private const val LOG_TAIL_WINDOW_BYTES = 256L * 1024L
        private val APP_LOG_KEEP_MARKERS = listOf(
            "[startMc]", "[bootstrap]", "[java]", "[crash]", "[restart]", "[core]",
            "[repair]", "[jvm]", "[proot]", "错误", "失败", "警告", "异常"
        )
    }
}
