package com.mineserve.mobile.runtime

import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * 基于 `libminexapty.so` 的 `java.lang.Process` 实现。
 *
 * 与标准 `ProcessBuilder` 管道的差异：
 * 1. 子进程运行在真正的 PTY 从设备上（`isatty() == true`），JLine/bash/vim 等交互能力完整；
 * 2. 子进程通过 `setsid()` 拥有独立会话与进程组（`pgid == pid`），[destroy] 与
 *    [destroyForcibly] 通过 `kill(-pid, ...)` 一次性回收 `sh` / `proot` / `java` 整棵子进程树；
 * 3. 支持 [resize] 动态调整终端行列数，以及 [writeRaw] 发送 `Ctrl+C`、`Tab`、方向键等原始控制字节。
 */
class PtyProcess private constructor(
    private val masterFd: Int,
    val pid: Int
) : Process() {

    private val pfd: ParcelFileDescriptor = ParcelFileDescriptor.adoptFd(masterFd)
    private val inStream = FileInputStream(pfd.fileDescriptor)
    private val outStream = FileOutputStream(pfd.fileDescriptor)

    private val closed = AtomicBoolean(false)
    private val exitCode = AtomicInteger(EXIT_UNSET)
    private val waitLock = Object()

    override fun getOutputStream(): OutputStream = outStream

    override fun getInputStream(): InputStream = inStream

    override fun getErrorStream(): InputStream = EMPTY_STREAM

    override fun waitFor(): Int {
        val cached = exitCode.get()
        if (cached != EXIT_UNSET) return cached
        synchronized(waitLock) {
            val again = exitCode.get()
            if (again != EXIT_UNSET) return again
            val code = PtyNative.waitForProcess(pid)
            val normalized = if (code < 0) 1 else code
            exitCode.set(normalized)
            return normalized
        }
    }

    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
        if (exitCode.get() != EXIT_UNSET) return true
        val deadlineNanos = System.nanoTime() + unit.toNanos(timeout.coerceAtLeast(0L))
        while (isAlive) {
            val remMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime())
            if (remMs <= 0L) return !isAlive
            Thread.sleep(minOf(remMs, 25L))
        }
        waitFor()
        return true
    }

    override fun exitValue(): Int {
        val code = exitCode.get()
        if (code != EXIT_UNSET) return code
        if (isAlive) throw IllegalThreadStateException("process has not exited: pid=$pid")
        return waitFor()
    }

    override fun isAlive(): Boolean {
        if (exitCode.get() != EXIT_UNSET) return false
        return PtyNative.sendSignalGroup(pid, 0) == 0 && File("/proc/$pid").exists()
    }

    override fun destroy() {
        if (exitCode.get() == EXIT_UNSET) {
            PtyNative.sendSignalGroup(pid, SIGTERM)
        }
    }

    override fun destroyForcibly(): Process {
        if (exitCode.get() == EXIT_UNSET) {
            PtyNative.sendSignalGroup(pid, SIGKILL)
        }
        closeMaster()
        return this
    }

    fun resize(cols: Int, rows: Int) {
        if (!closed.get() && cols > 0 && rows > 0) {
            PtyNative.setWindowSize(masterFd, cols, rows)
        }
    }

    fun writeRaw(bytes: ByteArray) {
        if (bytes.isEmpty() || closed.get()) return
        synchronized(outStream) {
            outStream.write(bytes)
            outStream.flush()
        }
    }

    fun sendInterrupt() {
        writeRaw(byteArrayOf(0x03))
    }

    fun closeMaster() {
        if (closed.compareAndSet(false, true)) {
            runCatching { outStream.close() }
            runCatching { inStream.close() }
            runCatching { pfd.close() }
        }
    }

    companion object {
        private const val EXIT_UNSET = Int.MIN_VALUE
        private const val SIGTERM = 15
        private const val SIGKILL = 9

        private val EMPTY_STREAM = object : InputStream() {
            override fun read(): Int = -1
        }

        /**
         * 使用原生 PTY 拉起子进程。若原生库不可用则返回 `null`（调用方回退到管道模式）。
         */
        fun start(
            command: List<String>,
            env: Map<String, String>,
            cwd: File,
            cols: Int = 80,
            rows: Int = 24
        ): PtyProcess? {
            if (!PtyNative.isAvailable() || command.isEmpty()) return null
            val outPid = IntArray(1)
            val envArray = env.entries.map { "${it.key}=${it.value}" }.toTypedArray()
            val fd = PtyNative.createSubprocess(
                cmdPath = command.first(),
                args = command.toTypedArray(),
                env = envArray,
                cwdPath = cwd.absolutePath,
                cols = cols.coerceAtLeast(20),
                rows = rows.coerceAtLeast(6),
                outPid = outPid
            )
            if (fd < 0 || outPid[0] <= 0) {
                throw IOException("PtyNative.createSubprocess failed (fd=$fd, pid=${outPid[0]})")
            }
            return PtyProcess(fd, outPid[0])
        }
    }
}
