package com.mineserve.mobile.runtime

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 设备温控档位（映射 Android PowerManager THERMAL_STATUS 与电池温度辅助兜底）。
 */
enum class ThermalLevel(val severity: Int) {
    Normal(0),
    Light(1),
    Moderate(2),
    Severe(3),
    Critical(4);

    /** 是否已进入明显温控降频区间（Moderate 及以上）。 */
    val isThrottling: Boolean
        get() = severity >= Moderate.severity

    companion object {
        fun fromSeverity(severity: Int): ThermalLevel = when {
            severity <= 0 -> Normal
            severity == 1 -> Light
            severity == 2 -> Moderate
            severity == 3 -> Severe
            else -> Critical
        }
    }
}

/**
 * 设备温控实时快照。
 */
data class ThermalSnapshot(
    val level: ThermalLevel = ThermalLevel.Normal,
    val batteryTempC: Float? = null,
    val headroom: Float? = null,
    val isThrottling: Boolean = level.isThrottling,
    val updatedAtMs: Long = 0L
)

/**
 * 温控状态跃迁事件（供日志记录与自动化触发使用）。
 */
sealed interface ThermalTransition {
    data object None : ThermalTransition
    data class ThrottlingEntered(val level: ThermalLevel) : ThermalTransition
    data class ThrottlingEscalated(val previous: ThermalLevel, val current: ThermalLevel) : ThermalTransition
    data class Recovered(val previous: ThermalLevel, val current: ThermalLevel) : ThermalTransition
}

/** 将 Android `PowerManager.THERMAL_STATUS_*` 整数映射为 [ThermalLevel]。 */
fun mapAndroidThermalStatus(status: Int): ThermalLevel = when {
    status <= 0 -> ThermalLevel.Normal
    status == 1 -> ThermalLevel.Light
    status == 2 -> ThermalLevel.Moderate
    status == 3 -> ThermalLevel.Severe
    else -> ThermalLevel.Critical
}

/** 基于电池温度（℃）的辅助温控估计（兜底 API < 29 或系统温控上报迟钝的 ROM）。 */
fun inferLevelFromBatteryTemp(tempC: Float?): ThermalLevel {
    val t = tempC ?: return ThermalLevel.Normal
    if (t.isNaN() || t <= 0f || t > 120f) return ThermalLevel.Normal
    return when {
        t >= 49.0f -> ThermalLevel.Critical
        t >= 46.0f -> ThermalLevel.Severe
        t >= 43.0f -> ThermalLevel.Moderate
        t >= 40.0f -> ThermalLevel.Light
        else -> ThermalLevel.Normal
    }
}

/** 融合系统温控状态、电池温度与温控余量，取最保守（最严重）档位。 */
fun combineThermalLevel(
    systemLevel: ThermalLevel?,
    batteryTempC: Float?,
    headroom: Float?
): ThermalLevel {
    var best = systemLevel ?: ThermalLevel.Normal
    val batteryLevel = inferLevelFromBatteryTemp(batteryTempC)
    if (batteryLevel.severity > best.severity) best = batteryLevel
    if (headroom != null && !headroom.isNaN() && headroom > 0f) {
        val headroomLevel = when {
            headroom >= 1.0f -> ThermalLevel.Severe
            headroom >= 0.92f -> ThermalLevel.Moderate
            else -> ThermalLevel.Normal
        }
        if (headroomLevel.severity > best.severity) best = headroomLevel
    }
    return best
}

/**
 * 温控跃迁防抖跟踪器（纯 Kotlin 状态机，便于单元测试）：
 * - 首次跨入 `>= Moderate` 立即发出 [ThermalTransition.ThrottlingEntered]；
 * - 降频区间内等级进一步升高（如 Moderate -> Severe）时，受防抖窗口控制（升到 Critical 立刻放行）；
 * - 回到 `<= Light` 时发出 [ThermalTransition.Recovered]。
 */
class ThermalTransitionTracker(
    private val debounceMs: Long = 15_000L
) {
    private var inThrottling = false
    private var lastReportedLevel = ThermalLevel.Normal
    private var lastEmitAtMs = Long.MIN_VALUE

    @Synchronized
    fun onLevel(level: ThermalLevel, nowMs: Long): ThermalTransition {
        if (level.isThrottling) {
            if (!inThrottling) {
                val withinDebounce = lastEmitAtMs != Long.MIN_VALUE && (nowMs - lastEmitAtMs) < debounceMs
                if (withinDebounce && level != ThermalLevel.Critical) {
                    return ThermalTransition.None
                }
                inThrottling = true
                lastReportedLevel = level
                lastEmitAtMs = nowMs
                return ThermalTransition.ThrottlingEntered(level)
            }
            if (level.severity > lastReportedLevel.severity) {
                val withinDebounce = lastEmitAtMs != Long.MIN_VALUE && (nowMs - lastEmitAtMs) < debounceMs
                if (withinDebounce && level != ThermalLevel.Critical) {
                    return ThermalTransition.None
                }
                val prev = lastReportedLevel
                lastReportedLevel = level
                lastEmitAtMs = nowMs
                return ThermalTransition.ThrottlingEscalated(prev, level)
            }
            return ThermalTransition.None
        }

        if (inThrottling) {
            val prev = lastReportedLevel
            inThrottling = false
            lastReportedLevel = level
            lastEmitAtMs = nowMs
            return ThermalTransition.Recovered(prev, level)
        }
        lastReportedLevel = level
        return ThermalTransition.None
    }

    @Synchronized
    fun reset() {
        inThrottling = false
        lastReportedLevel = ThermalLevel.Normal
        lastEmitAtMs = Long.MIN_VALUE
    }
}

/**
 * Android 设备温控实时监听器：
 * - API 29+ 监听 `PowerManager.OnThermalStatusChangedListener`；
 * - API 30+ 限频查询 `PowerManager.getThermalHeadroom(10)`（避免触发系统 10s 限流）；
 * - 全版本读取 `BatteryManager.EXTRA_TEMPERATURE` 作为辅助温度与低版本兜底。
 */
class ThermalMonitor(private val context: Context) {

    private val _snapshot = MutableStateFlow(ThermalSnapshot())
    val snapshot: StateFlow<ThermalSnapshot> = _snapshot.asStateFlow()

    private val tracker = ThermalTransitionTracker()
    private val listeners = CopyOnWriteArrayList<(ThermalTransition, ThermalSnapshot) -> Unit>()
    private val stateLock = Any()

    @Volatile
    private var registered = false

    @Volatile
    private var lastHeadroomAtMs = 0L

    @Volatile
    private var cachedHeadroom: Float? = null

    private var thermalListener: Any? = null

    fun addTransitionListener(listener: (ThermalTransition, ThermalSnapshot) -> Unit) {
        listeners.addIfAbsent(listener)
        ensureRegistered()
    }

    fun removeTransitionListener(listener: (ThermalTransition, ThermalSnapshot) -> Unit) {
        listeners.remove(listener)
        if (listeners.isEmpty()) {
            unregisterSystemListener()
        }
    }

    /** 立即采样一次当前温控与电池温度，并更新 [snapshot]。 */
    fun sampleNow(systemStatusOverride: Int? = null): ThermalSnapshot {
        val now = System.currentTimeMillis()
        val pm = runCatching { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }.getOrNull()
        val systemLevel = when {
            systemStatusOverride != null -> mapAndroidThermalStatus(systemStatusOverride)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pm != null ->
                runCatching { mapAndroidThermalStatus(pm.currentThermalStatus) }.getOrNull()
            else -> null
        }
        val batteryTempC = readBatteryTempC()
        val headroom = readThermalHeadroomThrottled(pm, now)
        val combined = combineThermalLevel(systemLevel, batteryTempC, headroom)
        val snap = ThermalSnapshot(
            level = combined,
            batteryTempC = batteryTempC,
            headroom = headroom,
            isThrottling = combined.isThrottling,
            updatedAtMs = now
        )
        _snapshot.value = snap

        val transition = tracker.onLevel(combined, now)
        if (transition != ThermalTransition.None) {
            listeners.forEach { cb -> runCatching { cb(transition, snap) } }
        }
        return snap
    }

    /** 返回易读的温度/温控摘要文本（供崩溃报告、日志和诊断复用）。 */
    fun formatCompactSummary(snap: ThermalSnapshot = _snapshot.value): String {
        val levelText = when (snap.level) {
            ThermalLevel.Normal -> "正常"
            ThermalLevel.Light -> "轻度发热"
            ThermalLevel.Moderate -> "中度降频"
            ThermalLevel.Severe -> "严重降频"
            ThermalLevel.Critical -> "临界过热"
        }
        val tempPart = snap.batteryTempC?.let { String.format(java.util.Locale.US, "%.1f°C", it) }
        return if (tempPart != null) "$levelText ($tempPart)" else levelText
    }

    private fun ensureRegistered() {
        if (registered || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        synchronized(stateLock) {
            if (registered || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
            val pm = runCatching { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }.getOrNull()
                ?: return
            val listener = PowerManager.OnThermalStatusChangedListener { status ->
                runCatching { sampleNow(systemStatusOverride = status) }
            }
            runCatching {
                pm.addThermalStatusListener(listener)
                thermalListener = listener
                registered = true
            }.onFailure { e ->
                Log.w(TAG, "注册温控监听器失败: ${e.message}")
            }
        }
        runCatching { sampleNow() }
    }

    private fun unregisterSystemListener() {
        if (!registered || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        synchronized(stateLock) {
            if (!registered || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
            val pm = runCatching { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }.getOrNull()
            val listener = thermalListener as? PowerManager.OnThermalStatusChangedListener
            if (pm != null && listener != null) {
                runCatching { pm.removeThermalStatusListener(listener) }
            }
            thermalListener = null
            registered = false
        }
    }

    private fun readBatteryTempC(): Float? = runCatching {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return@runCatching null
        val tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        if (tenths == Int.MIN_VALUE || tenths <= 0) null else tenths / 10.0f
    }.getOrNull()

    private fun readThermalHeadroomThrottled(pm: PowerManager?, nowMs: Long): Float? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || pm == null) return null
        if (nowMs - lastHeadroomAtMs < HEADROOM_MIN_INTERVAL_MS) return cachedHeadroom
        lastHeadroomAtMs = nowMs
        val value = runCatching { pm.getThermalHeadroom(10) }.getOrNull()
        cachedHeadroom = value?.takeIf { !it.isNaN() && it > 0f }
        return cachedHeadroom
    }

    companion object {
        private const val TAG = "ThermalMonitor"
        private const val HEADROOM_MIN_INTERVAL_MS = 15_000L
    }
}
