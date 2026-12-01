package com.mineserve.mobile.runtime

import android.util.Log

/**
 * JNI 桥接 `libminexapty.so`：创建带独立会话进程组（setsid）的伪终端子进程，
 * 调整 PTY 窗口尺寸，并按进程组发送信号（解决 sh / proot 残留子进程问题）。
 *
 * 在纯 JVM 单元测试或未加载原生库的环境里，[isAvailable] 安全返回 `false`，
 * 由上层自动回退到标准 `ProcessBuilder` 管道模式。
 */
internal object PtyNative {
    private const val TAG = "PtyNative"

    @Volatile
    private var loaded: Boolean? = null

    fun isAvailable(): Boolean {
        loaded?.let { return it }
        synchronized(this) {
            loaded?.let { return it }
            val ok = runCatching {
                System.loadLibrary("minexapty")
                true
            }.onFailure { e ->
                Log.w(TAG, "libminexapty unavailable, falling back to pipe mode: ${e.message}")
            }.getOrDefault(false)
            loaded = ok
            return ok
        }
    }

    @JvmStatic
    external fun createSubprocess(
        cmdPath: String,
        args: Array<String>,
        env: Array<String>,
        cwdPath: String?,
        cols: Int,
        rows: Int,
        outPid: IntArray
    ): Int

    @JvmStatic
    external fun setWindowSize(masterFd: Int, cols: Int, rows: Int)

    @JvmStatic
    external fun sendSignalGroup(pid: Int, signal: Int): Int

    @JvmStatic
    external fun waitForProcess(pid: Int): Int

    /** 非阻塞探测/回收子进程：仍在运行返回 -2；已退出返回归一化退出码；出错返回 -1。 */
    @JvmStatic
    external fun pollProcessExit(pid: Int): Int

    @JvmStatic
    external fun closeFd(masterFd: Int)
}
