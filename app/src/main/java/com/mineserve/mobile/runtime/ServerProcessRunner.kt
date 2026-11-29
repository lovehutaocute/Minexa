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
 * - 统一处理 raw 字节回调（供交互式 VT100 终端渲染）、ANSI 清洗后的整行日志落盘
 *   （20 行 / 500ms 刷盘）、`MINEXA_PID=` 探针拦截、BDS 退出卡死兜底与退出监听。
 */
internal object ServerProcessRunner {

    private const val TAG = "ServerProcessRunner"
    private const val MAX_LINE_BYTES = 16 * 1024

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
        val trackProcess: (Process, File) -> Unit,
        val clearIfCurrent: (Process) -> Boolean,
        val onRawBytes: (ByteArray, Int) -> Unit,
        val onLine: (String) -> Unit,
        val onAbortCheck: ((Int, Int) -> Unit)? = null,
        val onExit: (Int) -> Unit
    )

    fun startAndMonitor(req: LaunchRequest): Process {
        val process: Process = PtyProcess.start(
            command = req.command,
            env = req.env,
            cwd = req.workingDir,
            cols = req.cols,
            rows = req.rows
        ) ?: ProcessBuilder(req.command).apply {
            redirectErrorStream(true)
            directory(req.workingDir)
            environment().putAll(req.env)
        }.start()

        req.trackProcess(process, req.workingDir)
        val probedPid = AtomicInteger((process as? PtyProcess)?.pid ?: 0)

        Thread({
            var writer: BufferedWriter? = null
            val lineBuf = java.io.ByteArrayOutputStream()
            var lineCount = 0
            var lastFlushAt = System.currentTimeMillis()
            var quitGuardArmed = false

            fun flushLine() {
                if (lineBuf.size() == 0) return
                val raw = String(lineBuf.toByteArray(), Charsets.UTF_8)
                lineBuf.reset()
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
                        sink.appendLine(clean)
                        val now = System.currentTimeMillis()
                        if (++lineCount >= 20 || now - lastFlushAt >= 500L) {
                            sink.flush()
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

            try {
                writer = BufferedWriter(
                    OutputStreamWriter(FileOutputStream(req.logFile, true), Charsets.UTF_8),
                    8192
                )
                val input = process.inputStream
                val buf = ByteArray(4096)
                var probePending = req.pidProbePrefix != null
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    if (probePending) {
                        // 首行可能携带内部 PID 探针：等拿到完整首行后再决定是否透传给终端渲染
                        for (i in 0 until read) {
                            val b = buf[i].toInt() and 0xFF
                            if (b == '\n'.code) {
                                val firstRaw = lineBuf.toByteArray()
                                val firstClean = ConsoleAnsiStripper.stripLine(String(firstRaw, Charsets.UTF_8))
                                val probe = req.pidProbePrefix
                                if (probe != null && firstClean.startsWith(probe)) {
                                    firstClean.removePrefix(probe).trim().toIntOrNull()?.let { probedPid.set(it) }
                                    lineBuf.reset()
                                } else {
                                    req.onRawBytes(firstRaw, firstRaw.size)
                                    req.onRawBytes(byteArrayOf('\n'.code.toByte()), 1)
                                    flushLine()
                                }
                                probePending = false
                                val restStart = i + 1
                                if (restStart < read) {
                                    val rest = buf.copyOfRange(restStart, read)
                                    req.onRawBytes(rest, rest.size)
                                    for (j in rest.indices) {
                                        val rb = rest[j].toInt() and 0xFF
                                        if (rb == '\n'.code) flushLine() else {
                                            lineBuf.write(rb)
                                            if (lineBuf.size() >= MAX_LINE_BYTES) flushLine()
                                        }
                                    }
                                }
                                break
                            } else {
                                lineBuf.write(b)
                                if (lineBuf.size() >= MAX_LINE_BYTES) {
                                    val chunk = lineBuf.toByteArray()
                                    req.onRawBytes(chunk, chunk.size)
                                    flushLine()
                                    probePending = false
                                }
                            }
                        }
                        continue
                    }
                    req.onRawBytes(buf, read)
                    for (i in 0 until read) {
                        val b = buf[i].toInt() and 0xFF
                        if (b == '\n'.code) {
                            flushLine()
                        } else {
                            lineBuf.write(b)
                            if (lineBuf.size() >= MAX_LINE_BYTES) {
                                flushLine()
                            }
                        }
                    }
                }
                flushLine()
                synchronized(req.sessionLogLock) { writer?.flush() }
            } catch (e: Exception) {
                Log.w(TAG, "${req.label} stdout reader error: ${e.message}")
            } finally {
                runCatching { writer?.close() }
            }
        }, "${req.label}-stdout-reader").start()

        Thread({
            val code = runCatching { process.waitFor() }.getOrElse { 1 }
            Log.w(TAG, "${req.label} exited code=$code")
            req.onAbortCheck?.invoke(probedPid.get(), code)
            (process as? PtyProcess)?.closeMaster()
            if (req.clearIfCurrent(process)) {
                req.onExit(code)
            }
        }, "${req.label}-watch").start()

        return process
    }
}
