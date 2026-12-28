package com.mineserve.mobile.runtime

import android.util.Log
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.util.concurrent.atomic.AtomicInteger

/**
 * 统一的服务端进程启动器与流监控器：
 * - 优先通过 [PtyProcess] 创建带独立会话进程组（setsid）的伪终端进程；
 * - 原生库不可用（纯 JVM 单测等）时无缝回退到 [ProcessBuilder] 管道；
 * - 统一环境变量（均继承宿主环境并覆盖 `req.env`）、raw 字节回调（供交互式 VT100 终端渲染）、
 *   ANSI 清洗后的整行日志落盘（128 行 / 500ms 刷盘，带 8MB 单份上限自动轮转）、
 *   `MINEXA_PID=` 探针拦截、BDS 退出兜底，并在等待 reader 线程读完尾部字节后再关闭 PTY master fd。
 */
internal object ServerProcessRunner {

    private const val TAG = "ServerProcessRunner"
    private const val MAX_LINE_BYTES = 16 * 1024
    private const val INITIAL_LINE_BUF_BYTES = 512
    private const val READER_DRAIN_JOIN_MS = 1_500L
    private const val LOG_WRITER_BUFFER_CHARS = 16 * 1024
    private const val LOG_FLUSH_LINE_BATCH = 128
    private const val LOG_FLUSH_INTERVAL_MS = 500L
    internal const val DEFAULT_MAX_LOG_BYTES = 8L * 1024L * 1024L

    data class LaunchRequest(
        val label: String,
        val command: List<String>,
        val env: Map<String, String>,
        val workingDir: File,
        val logFile: File,
        val pidProbePrefix: String? = null,
        val cols: Int = 80,
        val rows: Int = 24,
        val watchBdsQuitGuard: Boolean = false,
        val sessionLogLock: Any,
        val maxLogBytes: Long = DEFAULT_MAX_LOG_BYTES,
        val onLogRotated: (() -> Unit)? = null,
        val trackProcess: (Process, File) -> Unit,
        val clearIfCurrent: (Process) -> Boolean,
        val onRawBytes: (ByteArray, Int) -> Unit,
        val onLine: (String) -> Unit,
        val onAbortCheck: ((Int, Int) -> Unit)? = null,
        val onExit: (Int) -> Unit
    )

    fun buildUnifiedEnv(overrides: Map<String, String>): Map<String, String> =
        LinkedHashMap<String, String>(System.getenv()).apply { putAll(overrides) }

    fun startAndMonitor(req: LaunchRequest): Process {
        val mergedEnv = buildUnifiedEnv(req.env)
        val process: Process = PtyProcess.start(
            command = req.command,
            env = mergedEnv,
            cwd = req.workingDir,
            cols = req.cols,
            rows = req.rows
        ) ?: ProcessBuilder(req.command).apply {
            redirectErrorStream(true)
            directory(req.workingDir)
            environment().putAll(mergedEnv)
        }.start()

        req.trackProcess(process, req.workingDir)
        val probedPid = AtomicInteger((process as? PtyProcess)?.pid ?: 0)

        val readerThread = Thread({
            var writer: BufferedWriter? = null
            var lineBuf = ByteArray(INITIAL_LINE_BUF_BYTES)
            var lineLen = 0
            var lineCount = 0
            var lastFlushAt = System.currentTimeMillis()
            var approxLogBytes = 0L
            var quitGuardArmed = false

            fun openLogWriter(): BufferedWriter = BufferedWriter(
                OutputStreamWriter(FileOutputStream(req.logFile, true), Charsets.UTF_8),
                LOG_WRITER_BUFFER_CHARS
            )

            fun rotateLogLocked(currentWriter: BufferedWriter): BufferedWriter {
                currentWriter.flush()
                currentWriter.close()
                val prev = File(req.logFile.parentFile, req.logFile.name + ".1")
                runCatching { prev.delete() }
                val renamed = runCatching { req.logFile.renameTo(prev) }.getOrDefault(false)
                if (!renamed) {
                    runCatching { FileOutputStream(req.logFile, false).close() }
                }
                val reopened = openLogWriter()
                writer = reopened
                approxLogBytes = 0L
                lineCount = 0
                lastFlushAt = System.currentTimeMillis()
                req.onLogRotated?.invoke()
                return reopened
            }

            fun appendLineBytes(src: ByteArray, off: Int, len: Int) {
                if (len <= 0) return
                val needed = lineLen + len
                if (needed > lineBuf.size) {
                    val newCap = maxOf(needed, lineBuf.size * 2).coerceAtMost(MAX_LINE_BYTES)
                    lineBuf = lineBuf.copyOf(maxOf(newCap, needed))
                }
                System.arraycopy(src, off, lineBuf, lineLen, len)
                lineLen = needed
            }

            fun decodeWithoutTrailingCr(src: ByteArray, off: Int, len: Int): String {
                // PTY ONLCR 会把每行末尾写成 "\r\n"；先剥离末尾单个 '\r'，让普通日志行命中零分配快路径。
                val effectiveLen = if (len > 0 && src[off + len - 1] == '\r'.code.toByte()) len - 1 else len
                return if (effectiveLen == 0) "" else String(src, off, effectiveLen, Charsets.UTF_8)
            }

            fun emitDecodedLine(raw: String) {
                val clean = ConsoleAnsiStripper.stripLine(raw)
                val probe = req.pidProbePrefix
                if (probe != null && clean.startsWith(probe)) {
                    clean.removePrefix(probe).trim().toIntOrNull()?.let { probedPid.set(it) }
                    return
                }
                req.onLine(clean)
                val sink = writer
                if (sink != null) {
                    synchronized(req.sessionLogLock) {
                        var activeSink = writer ?: sink
                        activeSink.appendLine(clean)
                        // 按最坏 UTF-8 3 字节/字符估算以零分配触发精确长度检查（ASCII 每 8MB 仅 3 次 stat）
                        approxLogBytes += clean.length * 3L + 1L
                        val now = System.currentTimeMillis()
                        if (req.maxLogBytes > 0L && approxLogBytes >= req.maxLogBytes) {
                            activeSink.flush()
                            val actualLen = runCatching { req.logFile.length() }.getOrDefault(approxLogBytes)
                            if (actualLen >= req.maxLogBytes) {
                                rotateLogLocked(activeSink)
                            } else {
                                approxLogBytes = actualLen
                                lineCount = 0
                                lastFlushAt = now
                            }
                        } else if (++lineCount >= LOG_FLUSH_LINE_BATCH || now - lastFlushAt >= LOG_FLUSH_INTERVAL_MS) {
                            activeSink.flush()
                            lineCount = 0
                            lastFlushAt = now
                        }
                    }
                }
                if (req.watchBdsQuitGuard && !quitGuardArmed && clean.contains("Quit correctly", ignoreCase = true)) {
                    quitGuardArmed = true
                    req.onLine("[bds] 服务端已正常退出")
                    Thread({
                        try {
                            Thread.sleep(8_000)
                        } catch (_: InterruptedException) {
                            return@Thread
                        }
                        if (process.isAlive) {
                            runCatching { req.onLine("[bds] 进程未自行退出，已强制结束") }
                            runCatching { process.destroyForcibly() }
                        }
                    }, "${req.label}-quit-guard").start()
                }
            }

            fun flushBufferedLine() {
                if (lineLen == 0) return
                val raw = decodeWithoutTrailingCr(lineBuf, 0, lineLen)
                lineLen = 0
                emitDecodedLine(raw)
            }

            fun feedPlainBytes(bytes: ByteArray, offset: Int, length: Int) {
                if (length <= 0) return
                if (offset == 0) {
                    req.onRawBytes(bytes, length)
                } else {
                    val slice = bytes.copyOfRange(offset, offset + length)
                    req.onRawBytes(slice, slice.size)
                }
                val end = offset + length
                var pos = offset
                while (pos < end) {
                    var nl = -1
                    for (k in pos until end) {
                        if (bytes[k] == '\n'.code.toByte()) {
                            nl = k
                            break
                        }
                    }
                    if (nl >= 0) {
                        val segLen = nl - pos
                        if (lineLen == 0) {
                            // 整行都在当前读缓冲区内：直接解码，避免二次拷贝
                            if (segLen > 0) {
                                if (segLen <= MAX_LINE_BYTES) {
                                    emitDecodedLine(decodeWithoutTrailingCr(bytes, pos, segLen))
                                } else {
                                    var cur = pos
                                    var rem = segLen
                                    while (rem > 0) {
                                        val take = minOf(rem, MAX_LINE_BYTES)
                                        emitDecodedLine(decodeWithoutTrailingCr(bytes, cur, take))
                                        cur += take
                                        rem -= take
                                    }
                                }
                            }
                        } else {
                            var cur = pos
                            var rem = segLen
                            while (rem > 0) {
                                val space = MAX_LINE_BYTES - lineLen
                                if (rem >= space) {
                                    appendLineBytes(bytes, cur, space)
                                    flushBufferedLine()
                                    cur += space
                                    rem -= space
                                } else {
                                    appendLineBytes(bytes, cur, rem)
                                    cur += rem
                                    rem = 0
                                }
                            }
                            flushBufferedLine()
                        }
                        pos = nl + 1
                    } else {
                        var cur = pos
                        var rem = end - pos
                        while (rem > 0) {
                            val space = MAX_LINE_BYTES - lineLen
                            if (rem >= space) {
                                appendLineBytes(bytes, cur, space)
                                flushBufferedLine()
                                cur += space
                                rem -= space
                            } else {
                                appendLineBytes(bytes, cur, rem)
                                cur += rem
                                rem = 0
                            }
                        }
                        pos = end
                    }
                }
            }

            try {
                req.logFile.parentFile?.mkdirs()
                approxLogBytes = runCatching { req.logFile.length() }.getOrDefault(0L)
                writer = openLogWriter()
                val input = process.inputStream
                val buf = ByteArray(4096)
                var probePending = req.pidProbePrefix != null
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    if (probePending) {
                        for (i in 0 until read) {
                            if (buf[i] == '\n'.code.toByte()) {
                                val firstClean = ConsoleAnsiStripper.stripLine(decodeWithoutTrailingCr(lineBuf, 0, lineLen))
                                val probe = req.pidProbePrefix
                                if (probe != null && firstClean.startsWith(probe)) {
                                    firstClean.removePrefix(probe).trim().toIntOrNull()?.let { probedPid.set(it) }
                                    lineLen = 0
                                } else {
                                    val firstRaw = lineBuf.copyOf(lineLen)
                                    req.onRawBytes(firstRaw, firstRaw.size)
                                    req.onRawBytes(byteArrayOf('\n'.code.toByte()), 1)
                                    flushBufferedLine()
                                }
                                probePending = false
                                val restStart = i + 1
                                feedPlainBytes(buf, restStart, read - restStart)
                                break
                            } else {
                                appendLineBytes(buf, i, 1)
                                if (lineLen >= MAX_LINE_BYTES) {
                                    val chunk = lineBuf.copyOf(lineLen)
                                    req.onRawBytes(chunk, chunk.size)
                                    flushBufferedLine()
                                    probePending = false
                                    val restStart = i + 1
                                    feedPlainBytes(buf, restStart, read - restStart)
                                    break
                                }
                            }
                        }
                        continue
                    }
                    feedPlainBytes(buf, 0, read)
                }
                flushBufferedLine()
                synchronized(req.sessionLogLock) { writer?.flush() }
            } catch (e: Exception) {
                Log.w(TAG, "${req.label} stdout reader error: ${e.message}")
            } finally {
                runCatching {
                    synchronized(req.sessionLogLock) {
                        writer?.flush()
                        writer?.close()
                    }
                }
            }
        }, "${req.label}-stdout-reader").apply { start() }

        Thread({
            val code = runCatching { process.waitFor() }.getOrElse { 1 }
            Log.w(TAG, "${req.label} exited code=$code")
            // Let reader drain remaining PTY buffer & flush latest.log before closing master fd or reading logs.
            runCatching { readerThread.join(READER_DRAIN_JOIN_MS) }
            (process as? PtyProcess)?.closeMaster()
            req.onAbortCheck?.invoke(probedPid.get(), code)
            if (req.clearIfCurrent(process)) {
                req.onExit(code)
            }
        }, "${req.label}-watch").start()

        return process
    }
}
