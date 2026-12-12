package com.mineserve.ai.runtime.search

import java.util.concurrent.ConcurrentHashMap

/**
 * 借鉴 SearXNG 引擎健康度追踪与 Resilience4j 滑动窗口熔断器：
 * - 按失败类型分级冷却（验证码 / 限流 / 鉴权失败 / 网络超时）；
 * - 指数退避，防止重复撞击触发验证码的风控源；
 * - 记录 EWMA 平滑延迟用于路由优先级与健康探针展示。
 */
internal object SearchHealthRegistry {

    data class Snapshot(
        val id: String,
        val healthy: Boolean,
        val consecutiveFailures: Int,
        val cooldownRemainingSec: Long,
        val ewmaLatencyMs: Long,
        val lastFailureKind: ProviderFailureKind,
        val lastNote: String
    )

    private data class EngineState(
        val consecutiveFailures: Int = 0,
        val totalSuccesses: Long = 0L,
        val totalFailures: Long = 0L,
        val ewmaLatencyMs: Double = 0.0,
        val cooldownUntilMs: Long = 0L,
        val lastFailureKind: ProviderFailureKind = ProviderFailureKind.NONE,
        val lastNote: String = ""
    )

    private val states = ConcurrentHashMap<String, EngineState>()

    fun resetForTest() {
        states.clear()
    }

    fun isAvailable(id: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val st = states[id] ?: return true
        return nowMs >= st.cooldownUntilMs
    }

    fun recordSuccess(id: String, latencyMs: Long, nowMs: Long = System.currentTimeMillis()) {
        states.compute(id) { _, prev ->
            val p = prev ?: EngineState()
            val safeLat = latencyMs.coerceAtLeast(1L).toDouble()
            val ewma = if (p.ewmaLatencyMs <= 0.0) safeLat else (0.35 * safeLat + 0.65 * p.ewmaLatencyMs)
            p.copy(
                consecutiveFailures = 0,
                totalSuccesses = p.totalSuccesses + 1,
                ewmaLatencyMs = ewma,
                cooldownUntilMs = 0L,
                lastFailureKind = ProviderFailureKind.NONE,
                lastNote = "正常"
            )
        }
    }

    fun recordFailure(
        id: String,
        kind: ProviderFailureKind,
        note: String = "",
        nowMs: Long = System.currentTimeMillis()
    ) {
        states.compute(id) { _, prev ->
            val p = prev ?: EngineState()
            val nextFailures = p.consecutiveFailures + 1
            val cooldownMs = computeCooldownMs(kind, nextFailures)
            p.copy(
                consecutiveFailures = nextFailures,
                totalFailures = p.totalFailures + 1,
                cooldownUntilMs = if (cooldownMs > 0L) nowMs + cooldownMs else p.cooldownUntilMs,
                lastFailureKind = kind,
                lastNote = note.ifBlank { kind.code }
            )
        }
    }

    fun snapshot(id: String, nowMs: Long = System.currentTimeMillis()): Snapshot {
        val st = states[id] ?: return Snapshot(
            id = id,
            healthy = true,
            consecutiveFailures = 0,
            cooldownRemainingSec = 0L,
            ewmaLatencyMs = 0L,
            lastFailureKind = ProviderFailureKind.NONE,
            lastNote = ""
        )
        val remainMs = (st.cooldownUntilMs - nowMs).coerceAtLeast(0L)
        return Snapshot(
            id = id,
            healthy = remainMs == 0L,
            consecutiveFailures = st.consecutiveFailures,
            cooldownRemainingSec = (remainMs + 999L) / 1000L,
            ewmaLatencyMs = st.ewmaLatencyMs.toLong(),
            lastFailureKind = st.lastFailureKind,
            lastNote = st.lastNote
        )
    }

    private fun computeCooldownMs(kind: ProviderFailureKind, failures: Int): Long {
        val exp = (failures - 1).coerceIn(0, 3)
        return when (kind) {
            ProviderFailureKind.NONE -> 0L
            ProviderFailureKind.CAPTCHA -> (120_000L shl exp).coerceAtMost(600_000L)
            ProviderFailureKind.RATE_LIMITED -> (60_000L shl exp).coerceAtMost(300_000L)
            ProviderFailureKind.AUTH_ERROR -> 180_000L
            ProviderFailureKind.TIMEOUT,
            ProviderFailureKind.NETWORK_ERROR -> (25_000L shl exp).coerceAtMost(180_000L)
            ProviderFailureKind.BAD_REQUEST -> 15_000L
            ProviderFailureKind.EMPTY_RESULT -> if (failures >= 3) 15_000L else 0L
        }
    }
}
