package com.mineserve.mobile.runtime

/**
 * 整机 CPU 总使用率计算的纯逻辑（无 Android 依赖，便于 JVM 单元测试）。
 *
 * 与 [McProcessCpuMath] 的区别：
 *  - [McProcessCpuMath] 算的是**单个进程**的 CPU，并且要按核心数归一化（多线程可跑满多核）。
 *  - 本类算的是**整机所有核心**的总占用率，天然就是 0..100，**不做**核数归一化。
 *
 * 数据来源是 `/proc/stat` 第一行 `cpu`:
 * ```
 * cpu  user nice system idle iowait irq softirq steal guest guest_nice
 *     (1)  (2)   (3)    (4)   (5)    (6)  (7)     (8)   (9)    (10)
 * ```
 * 使用率 = (总增量 - idle 增量) / 总增量。
 *
 * ## 两个必须注意的坑
 *
 * **1. guest / guest_nice 不能计入总和。** 内核 `kernel/sched/cputime.c` 的
 * `account_guest_time()` 把 guest 时间**同时**记进 `CPUTIME_USER` 与 `CPUTIME_GUEST`
 * （guest_nice 同理记进 NICE 与 GUEST_NICE），即 `guest ⊂ user`、`guest_nice ⊂ nice`。
 * 因此只对**前 8 列**求和；把十列直接 `sum()` 会重复计数，分母偏大、读数偏低。
 *
 * **2. idle 只取 `idle` 一列。** `iowait` 虽然进程没在跑，但它表示 CPU 在等 IO，
 * 不属于「空闲」，算进 idle 会让磁盘繁忙时读数偏低（Android 上很常见）。
 * 注：man7 `proc_stat(5)` 也明确写 iowait「is not reliable」。
 */
internal object DeviceCpuMath {

    /**
     * 参与求和的字段个数。
     *
     * `/proc/stat` 的 `cpu` 行最多十列，后两列 guest / guest_nice 已被计入 user / nice
     * （见类注释），只取前八列：user nice system idle iowait irq softirq steal。
     */
    private const val COUNTED_FIELDS = 8

    /** `/proc/stat` 中一行的累计计数（jiffies）。 */
    data class Sample(val total: Long, val idle: Long)

    /**
     * 解析 `/proc/stat` 第一行 `cpu` 的计数字段。
     *
     * 入参可以是整行文本（含开头的 `cpu `），返回 [Sample]；解析不到足够字段时返回 null。
     */
    fun parse(line: String): Sample? {
        val trimmed = line.trim()
        if (!trimmed.startsWith("cpu")) return null
        // "cpu  1 2 3" 里第一个 token 是标签，其后的都是计数。
        val parts = trimmed.split(Regex("\\s+"))
        if (parts.firstOrNull() != "cpu") return null
        val values = parts.drop(1).mapNotNull { it.toLongOrNull() }
        // 至少要有 user/nice/system/idle 四列才可用。
        if (values.size < 4) return null
        val idle = values[3]
        // 只累加前八列：guest/guest_nice 已包含在 user/nice 里，再算一遍会让分母偏大。
        val total = values.take(COUNTED_FIELDS).sum()
        if (idle < 0L || total <= 0L || idle > total) return null
        return Sample(total = total, idle = idle)
    }

    /**
     * 计算两个采样点之间整机 CPU 总使用率（%）。
     *
     * 计数器回退、总增量非正（两次采样间隔太短或数据异常）时返回 null。
     * 返回值限制在 0..100。**不按核心数归一化**——它本来就是整机口径。
     */
    fun percent(now: Sample, prev: Sample): Int? {
        val totalDelta = now.total - prev.total
        if (totalDelta <= 0L) return null
        val idleDelta = (now.idle - prev.idle).coerceIn(0L, totalDelta)
        val busyDelta = totalDelta - idleDelta
        return (busyDelta.toDouble() * 100.0 / totalDelta.toDouble())
            .toInt()
            .coerceIn(0, 100)
    }

    // ── cpufreq 频率比方案（big.LITTLE 容量加权 + EMA 平滑） ──────────

    /**
     * 单核的当前/最小/最大频率（kHz）、架构算力权重与在线状态。
     *
     * - [capacityWeight] 来自 `/sys/devices/system/cpu/cpuX/cpu_capacity`（通常 0..1024）；
     *   不可用时回退使用 [maxKhz] 作为大小核相对算力权重，避免 4 个小核拉高整机读数。
     * - [online] 为 false（核心热插拔下线）时按 0% 负载计入总算力分母。
     */
    data class CoreFreq(
        val curKhz: Long,
        val minKhz: Long,
        val maxKhz: Long,
        val capacityWeight: Long = 0L,
        val online: Boolean = true
    )

    /**
     * 由多个核心的频率比按算力权重求整机 CPU 使用率（%）。
     *
     * 参考 EdgeCube / souch/AndroidCPU 方案并针对 Android big.LITTLE 与 `schedutil` 优化：
     * - 使用 `cpu_capacity`（回退 `maxKhz`）做算力加权，防止小核高频拉高整体百分比。
     * - 离线核心按 0% 负载参与加权平均，避免仅剩少数在线核跑满时显示 100%。
     * - 若所有在线核都无法读取有效频率，返回 null（不伪造 0%）。
     */
    fun percentFromFreqs(cores: List<CoreFreq>): Int? {
        var weightedSum = 0.0
        var totalWeight = 0.0
        var validOnline = 0
        for (core in cores) {
            val weight = when {
                core.capacityWeight > 0L -> core.capacityWeight.toDouble()
                core.maxKhz > 0L -> core.maxKhz.toDouble()
                else -> continue
            }
            if (!core.online) {
                totalWeight += weight
                continue
            }
            if (core.maxKhz <= 0L || core.minKhz < 0L || core.curKhz <= 0L) continue
            if (core.minKhz > core.maxKhz) continue
            val ratio = if (core.maxKhz > core.minKhz) {
                (core.curKhz - core.minKhz).toDouble() / (core.maxKhz - core.minKhz).toDouble()
            } else {
                if (core.curKhz >= core.maxKhz) 1.0 else 0.0
            }
            weightedSum += ratio.coerceIn(0.0, 1.0) * weight
            totalWeight += weight
            validOnline++
        }
        if (validOnline == 0 || totalWeight <= 0.0) return null
        return ((weightedSum / totalWeight) * 100.0).toInt().coerceIn(0, 100)
    }

    /**
     * 对瞬时频率采样做指数移动平均（EMA）平滑，抑制触控/唤醒瞬间调频尖峰。
     */
    fun smoothFreqPercent(
        rawPercent: Int,
        prevSmoothed: Double?,
        alpha: Double = FREQ_SMOOTH_ALPHA
    ): Double {
        val clamped = rawPercent.coerceIn(0, 100).toDouble()
        if (prevSmoothed == null) return clamped
        val a = alpha.coerceIn(0.05, 1.0)
        return (a * clamped + (1.0 - a) * prevSmoothed).coerceIn(0.0, 100.0)
    }

    private const val FREQ_SMOOTH_ALPHA = 0.35
}
