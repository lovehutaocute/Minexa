package com.mineserve.mobile.runtime

/**
 * 进程 CPU 百分比计算的纯逻辑（无 Android 依赖，便于 JVM 单元测试）。
 * 输入为两次采样之间进程累计的 utime+stime jiffies 增量、真实经过毫秒数、
 * 系统时钟频率（HZ）与可用于归一化的逻辑核心数。
 */
internal object McProcessCpuMath {

    /** 从 `/proc/<pid>/stat` 解析出的关键进程指标。 */
    data class ProcPidStat(
        val pid: Int,
        val utime: Long,
        val stime: Long,
        val startTime: Long,
        val rssPages: Long
    ) {
        val totalJiffies: Long get() = utime + stime
    }

    /**
     * 解析 `/proc/<pid>/stat` 单行文本。
     *
     * 格式为 `pid (comm) state ppid ...`；由于 `comm` 自身可能包含空格甚至右括号，
     * 必须用首个 `(` 与最后一个 `)` 定界，再从第 3 字段（`state`，下标 0）起按空白切分：
     * - 下标 11 / 12：第 14 / 15 字段 `utime` / `stime`
     * - 下标 19：第 22 字段 `starttime`（用于识别 PID 复用）
     * - 下标 21：第 24 字段 `rss`（页数）
     */
    fun parseProcPidStat(raw: String): ProcPidStat? {
        val open = raw.indexOf('(')
        val close = raw.lastIndexOf(')')
        if (open <= 0 || close <= open) return null
        val pid = raw.substring(0, open).trim().toIntOrNull() ?: return null
        if (pid <= 0) return null
        val fields = raw.substring(close + 1).trim().split(Regex("\\s+"))
        val utime = fields.getOrNull(11)?.toLongOrNull() ?: return null
        val stime = fields.getOrNull(12)?.toLongOrNull() ?: return null
        val startTime = fields.getOrNull(19)?.toLongOrNull() ?: return null
        val rssPages = fields.getOrNull(21)?.toLongOrNull() ?: 0L
        if (utime < 0L || stime < 0L) return null
        return ProcPidStat(
            pid = pid,
            utime = utime,
            stime = stime,
            startTime = startTime,
            rssPages = rssPages.coerceAtLeast(0L)
        )
    }

    /**
     * 计算窗口内进程 CPU 占用率（%）。
     * 多线程聚合 CPU 时间按可用核心数归一化，返回值限制在 0..100。
     * 计数器回退/窗口无效/时钟频率无效时返回 null（不可用）。
     *
     * ## 为什么不能因为 jiffiesPrev == 0 就返回 null
     * 早期实现写的是 `jiffiesPrev <= 0L -> null`，把「基线为 0」当成「没有基线」。
     * 但进程**刚启动时 utime+stime 真的可能就是 0**：JVM 从 exec 到第一次被采样
     * 之间还没累积任何 CPU 时间。于是：
     *   1. 首次采样建立基线 `cpuBaselineJiffies = 0`
     *   2. 之后每次都在这一行被 `jiffiesPrev <= 0` 判为不可用
     *   3. CPU 长期返回 null → UI 掉到 "--" 或 0%
     *
     * 实测表现为「CPU 占用率显示 0%」且长时间不恢复。
     *
     * 现在改为只把**负值**视为非法（那才是真的计数器异常），
     * 0 是合法基线；同时用 `jiffiesNow >= jiffiesPrev` 兜住回退。
     */
    fun percent(
        jiffiesNow: Long,
        jiffiesPrev: Long,
        elapsedMs: Long,
        tickHertz: Long,
        cores: Int = 1
    ): Int? {
        // 负值才是非法输入；0 是刚启动进程的合法基线
        if (jiffiesPrev < 0L || jiffiesNow < 0L) return null
        if (jiffiesNow < jiffiesPrev) return null
        if (elapsedMs <= 0L || tickHertz <= 0L) return null
        val coreCount = cores.coerceAtLeast(1)
        val delta = jiffiesNow - jiffiesPrev
        // 进程聚合 CPU 毫秒；除以核数后得到“相对整机可用算力”的占用率。
        val cpuMs = delta.toDouble() * 1000.0 / tickHertz.toDouble() / coreCount.toDouble()
        return (cpuMs * 100.0 / elapsedMs.toDouble())
            .toInt()
            .coerceIn(0, 100)
    }
}
