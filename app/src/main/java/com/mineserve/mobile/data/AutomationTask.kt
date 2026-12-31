package com.mineserve.mobile.data

import kotlinx.serialization.Serializable
import java.util.Calendar
import java.util.UUID

/**
 * 自动化任务的触发方式。
 *
 * - [Schedule]：按时间计划触发（默认，兼容旧版全部定时任务）
 * - 其余枚举为事件/状态触发：在后台由服务与日志监控实时驱动
 */
@Serializable
enum class AutomationTriggerType {
    /** 定时触发（间隔 / 每天 / 每周 / 单次 / Cron） */
    Schedule,
    /** 服务器启动完成进入就绪状态时 */
    OnServerReady,
    /** 服务器正常停止后 */
    OnServerStopped,
    /** 服务器异常崩溃退出后 */
    OnServerCrash,
    /** 有玩家加入服务器时 */
    OnPlayerJoin,
    /** 服务器运行中且持续无人在线达到指定分钟数时 */
    OnServerEmpty,
    /** 服务器 TPS 连续低于阈值时 */
    OnLowTps,
    /** 设备进入温控降频（中度/严重/临界过热）时 */
    OnThermalThrottle
}

/**
 * 自动化任务的动作类型。
 *
 * 保留前 7 种既有枚举名以确保旧版 JSON 配置反序列化 100% 兼容，
 * 新增动作充分利用服务端现有能力（保存世界 / 区块清理 / 日志清理 / 穿透控制 / 系统通知）。
 */
@Serializable
enum class AutomationTaskType {
    StartServer,
    StopServer,
    WorldBackup,
    FullBackup,
    RestartServer,
    BroadcastMessage,
    CustomCommand,
    /** 立即保存世界存档（Java: save-all；基岩: save hold + save resume） */
    SaveWorld,
    /** 清理低停留区块释放磁盘空间（复用 ChunkOptimizer，仅停服时执行） */
    OptimizeChunks,
    /** 清理过期服务端日志与崩溃报告 */
    CleanLogs,
    /** 启动内网穿透通道 */
    StartTunnel,
    /** 停止内网穿透通道 */
    StopTunnel,
    /** 发送本地系统状态通知 */
    SendNotification,
    /** 按备份页已勾选的自定义范围备份至外部存储 */
    CustomBackup,
    /** 将最新本地备份立即上传至已配置的 WebDAV 云端 */
    WebDavSync
}

/**
 * 定时任务的触发频率。
 *
 * [EveryXDays] 的 `dayInterval == 1` 即「每天定时」；
 * [Once] 用于单次定时任务，执行完毕后自动停用。
 */
@Serializable
enum class AutomationFrequency {
    /** 固定间隔（分钟） */
    Interval,
    /** 每 N 天的某一时刻（N=1 即每天） */
    EveryXDays,
    /** 每周的固定几天（可选每 N 周） */
    WeeklyDays,
    /** 5 段式 Cron 表达式 */
    CustomCron,
    /** 单次定时（到点执行一次后自动停用） */
    Once
}

/**
 * 执行前置条件：服务器当前状态过滤。
 */
@Serializable
enum class AutomationServerCondition {
    /** 不限制 */
    Any,
    /** 仅服务器运行中时执行 */
    OnlyWhenRunning,
    /** 仅服务器已停止时执行 */
    OnlyWhenStopped,
    /** 仅当前有在线玩家（> 0）时执行 */
    OnlyWhenPlayersOnline,
    /** 仅当前无人在线（== 0）时执行 */
    OnlyWhenNoPlayers
}

/**
 * 穿透控制动作的作用通道。
 */
@Serializable
enum class AutomationTunnelScope {
    Frp,
    Playit,
    Stun,
    All
}

/**
 * 任务最近一次执行的结果状态。
 */
@Serializable
enum class AutomationRunStatus {
    None,
    Success,
    Skipped,
    Failed
}

/**
 * 一条自动化任务（支持定时触发与事件驱动）。
 *
 * 持久化在 [McConfig.automationTasks]（JSON），所有新增字段均带默认值，
 * 旧配置反序列化不受影响。
 *
 * 注意：`daysOfWeek` 使用 [Calendar] 的常量（SUNDAY=1 … SATURDAY=7）。
 */
@Serializable
data class AutomationTask(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String = "",
    val enabled: Boolean = true,
    val type: AutomationTaskType = AutomationTaskType.WorldBackup,
    val frequency: AutomationFrequency = AutomationFrequency.Interval,
    /** 间隔模式的周期（分钟），默认 6 小时 */
    val intervalMinutes: Int = 360,
    /** 每日/每周/单次模式的执行小时（0-23） */
    val hour: Int = 4,
    /** 每日/每周/单次模式的执行分钟（0-59） */
    val minute: Int = 0,
    /** 每 N 天执行一次（N>=1），仅 [AutomationFrequency.EveryXDays] 使用 */
    val dayInterval: Int = 1,
    /** 每周执行的日子（Calendar.SUNDAY..SATURDAY），仅 [AutomationFrequency.WeeklyDays] 使用 */
    val daysOfWeek: List<Int> = emptyList(),
    /** 每 N 周执行一次（N>=1），仅 [AutomationFrequency.WeeklyDays] 使用 */
    val weekInterval: Int = 1,
    /** 5 段式 Cron 表达式，仅 [AutomationFrequency.CustomCron] 使用 */
    val cron: String = "",
    /** 广播内容、自定义控制台命令（支持多行）或通知正文 */
    val command: String = "",
    /** 备份保留数量（0 = 全部保留），仅备份类任务使用 */
    val retentionCount: Int = 5,
    /** 上次执行时间（毫秒） */
    val lastRunMs: Long = 0L,
    /** 下次触发时间（毫秒），<=0 表示未排期或非定时任务 */
    val nextRunMs: Long = 0L,

    // ── 拓展触发条件与参数（全部带默认值，兼容旧配置） ────────────

    /** 触发方式：定时触发或事件触发 */
    val triggerType: AutomationTriggerType = AutomationTriggerType.Schedule,
    /** 单次定时触发时间戳（毫秒），仅 [AutomationFrequency.Once] 使用 */
    val onceAtMs: Long = 0L,
    /** 空服触发阈值（分钟），仅 [AutomationTriggerType.OnServerEmpty] 使用 */
    val emptyMinutes: Int = 15,
    /** 低 TPS 告警阈值，仅 [AutomationTriggerType.OnLowTps] 使用 */
    val lowTpsThreshold: Double = 14.0,
    /** 温控降频触发最低等级（2=中度、3=严重、4=临界），仅 [AutomationTriggerType.OnThermalThrottle] 使用 */
    val thermalMinLevel: Int = 2,
    /** 事件触发冷却时间（秒），防止高频重复触发 */
    val eventCooldownSeconds: Int = 60,

    // ── 执行前置约束 ──────────────────────────────────────────────

    /** 服务器状态条件过滤 */
    val serverCondition: AutomationServerCondition = AutomationServerCondition.Any,
    /** 是否要求仅在 Wi-Fi 下执行 */
    val requireWifi: Boolean = false,
    /** 是否要求仅在充电时执行 */
    val onlyWhenCharging: Boolean = false,
    /** 最低电量要求（0 表示不限制，1..95） */
    val minBatteryPercent: Int = 0,

    // ── 新增动作参数与运行状态反馈 ─────────────────────────────────

    /** 重启前倒计时警告秒数（0 表示不等待立即停服） */
    val countdownSeconds: Int = 10,
    /** 区块清理的 InhabitedTime 阈值（tick），0=无人停留 */
    val chunkPruneTicks: Long = 0L,
    /** 日志/崩溃报告保留天数 */
    val logRetentionDays: Int = 7,
    /** 穿透动作目标通道 */
    val tunnelScope: AutomationTunnelScope = AutomationTunnelScope.Frp,
    /** 系统通知标题（留空则使用任务名） */
    val notifyTitle: String = "",
    /** 最近一次执行状态 */
    val lastRunStatus: AutomationRunStatus = AutomationRunStatus.None,
    /** 最近一次执行结果详情 */
    val lastRunMessage: String = "",
    /** 累计成功执行次数 */
    val runCount: Int = 0
) {
    val isScheduleTrigger: Boolean
        get() = triggerType == AutomationTriggerType.Schedule
}
