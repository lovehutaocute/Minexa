package com.mineserve.mobile.ui.vm

import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.TunnelType

/** 引导式开服：玩家端意图 */
enum class SetupAudience {
    /** 仅基岩版（手机 / 平板 / 主机 / Win10） */
    BedrockOnly,
    /** 仅 Java 版（PC / Mac） */
    JavaOnly,
    /** Java + 基岩跨平台互通（Java 核心 + Geyser） */
    CrossPlay
}

/** 引导式开服：玩法偏向 */
enum class SetupPlaystyle {
    /** 纯净生存 / 轻度优化 */
    Survival,
    /** 插件社交 / 生存服 */
    Plugins,
    /** 模组服（Fabric / NeoForge / Forge） */
    Modded
}

/** 引导式开服：5 步流程 */
enum class SetupStep(val index: Int, val groupIndex: Int) {
    Audience(0, 0),
    CoreAndVersion(1, 1),
    IdentityAndRules(2, 2),
    NetworkAndExtras(3, 2),
    ReviewAndCreate(4, 3);

    fun next(): SetupStep? = entries.getOrNull(index + 1)
    fun prev(): SetupStep? = entries.getOrNull(index - 1)
}

/** 引导式开服：联机方式偏好 */
enum class SetupTunnelChoice {
    LocalOnly,
    Playit,
    Frp,
    SakuraFrp,
    MeFrp,
    EasyTier,
    Later;

    fun toTunnelType(): TunnelType? = when (this) {
        Playit -> TunnelType.Playit
        Frp -> TunnelType.Frp
        SakuraFrp -> TunnelType.SakuraFrp
        MeFrp -> TunnelType.MeFrp
        else -> null
    }
}

/** 内存推荐三档预设（基于设备真实物理内存计算） */
data class RamRecommendation(
    val totalDeviceMb: Int,
    val lowMb: Int,
    val recommendedMb: Int,
    val highMb: Int,
    val maxSafeMb: Int
)

/** 核心推荐卡片模型 */
data class CoreRecommendation(
    val core: ServerCore,
    val tag: String,
    val description: String,
    val isPrimary: Boolean = false
)

/** 版本兼容性评估 */
data class VersionCompatibility(
    val version: String,
    val compatible: Boolean,
    val recommended: Boolean = false,
    val badge: String? = null,
    val reason: String? = null
)

/** 所需运行环境预检状态 */
data class EnvReadinessInfo(
    val runtimeLabel: String,
    val isReady: Boolean,
    val detail: String,
    val requiredJava: JavaVersion? = null,
    val needsBdsEnv: Boolean = false,
    val needsPhpEnv: Boolean = false
)

/** 引导式开服草稿（可跨步骤保留与修改） */
data class GuidedSetupDraft(
    val audience: SetupAudience = SetupAudience.CrossPlay,
    val playstyle: SetupPlaystyle = SetupPlaystyle.Plugins,
    val core: ServerCore = ServerCore.Paper,
    val version: String = "",
    val serverName: String = "",
    val motd: String = "§a欢迎来到我的 Minecraft 世界！",
    val maxHeapMb: Int = 1536,
    val gamemode: String = "survival",
    val difficulty: String = "normal",
    val maxPlayers: Int = 10,
    val onlineMode: Boolean = true,
    val tunnelChoice: SetupTunnelChoice = SetupTunnelChoice.LocalOnly,
    val enableGeyserHint: Boolean = true,
    val applyMobilePerfPreset: Boolean = true,
    val autoPrepareEnv: Boolean = true
)

/** 一键装配执行阶段 */
enum class SetupExecutionStage {
    Idle,
    PreparingEnvironment,
    DownloadingCore,
    ApplyingConfig,
    Success,
    Failed
}

data class SetupExecutionState(
    val stage: SetupExecutionStage = SetupExecutionStage.Idle,
    val progressPercent: Int = 0,
    val statusText: String = "",
    val detailText: String = "",
    val errorMessage: String? = null,
    val createdServerName: String? = null,
    val createdDirName: String? = null
)

/** Minecraft MOTD 颜色/样式片段（供预览与测试共用，纯 JVM 无 Android 依赖） */
data class MotdSegment(
    val text: String,
    val colorRgb: Int? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikethrough: Boolean = false
)

/**
 * 引导式开服纯业务规则（无 Android 依赖，便于单元测试 100% 覆盖）。
 */
object GuidedSetupLogic {

    /**
     * 按设备物理内存计算安全且合理的三档 JVM 堆上限预设（单位 MB，256MB 对齐）。
     */
    fun computeRamRecommendation(totalDeviceMb: Int): RamRecommendation {
        val safeTotal = totalDeviceMb.coerceAtLeast(2048)
        val maxSafe = ((safeTotal * 0.55).toInt() / 256 * 256).coerceIn(1024, 6144)
        val recommended = when {
            safeTotal <= 3072 -> 1024
            safeTotal <= 4096 -> 1280
            safeTotal <= 6144 -> 1536
            safeTotal <= 8192 -> 2048
            safeTotal <= 12288 -> 2560
            else -> 3072
        }.coerceAtMost(maxSafe)
        val low = (recommended - 512).coerceAtLeast(768)
        val high = (recommended + 1024).coerceAtMost(maxSafe)
        return RamRecommendation(
            totalDeviceMb = safeTotal,
            lowMb = low,
            recommendedMb = recommended,
            highMb = high,
            maxSafeMb = maxSafe
        )
    }

    /**
     * 根据「玩家端 + 玩法偏向」输出排序后的核心推荐列表（首项为最推荐核心）。
     */
    fun recommendedCoresFor(
        audience: SetupAudience,
        playstyle: SetupPlaystyle
    ): List<CoreRecommendation> = when (audience) {
        SetupAudience.BedrockOnly -> listOf(
            CoreRecommendation(
                core = ServerCore.Bds,
                tag = "官方原版 · 推荐",
                description = "Mojang 官方基岩版服务端，原版红石、生物群系与附加包兼容性最好",
                isPrimary = true
            ),
            CoreRecommendation(
                core = ServerCore.PowerNukkitX,
                tag = "支持插件",
                description = "Java 编写的基岩版插件服务端，生态丰富，适合小游戏与生存插件"
            ),
            CoreRecommendation(
                core = ServerCore.PocketMine,
                tag = "轻量 PHP",
                description = "内存占用极低，适合老旧手机与纯插件小游戏服（部分原版生物受限）"
            ),
            CoreRecommendation(
                core = ServerCore.Allay,
                tag = "新一代基岩",
                description = "现代多线程基岩核心，性能优秀，适合尝鲜与轻量插件"
            )
        )

        SetupAudience.CrossPlay -> when (playstyle) {
            SetupPlaystyle.Modded -> listOf(
                CoreRecommendation(
                    core = ServerCore.Fabric,
                    tag = "互通模组 · 推荐",
                    description = "轻量现代模组端，支持 Geyser-Fabric 互通与服务端性能优化模组",
                    isPrimary = true
                ),
                CoreRecommendation(
                    core = ServerCore.Paper,
                    tag = "最稳互通",
                    description = "如果更看重基岩端稳定体验，建议用 Paper + Geyser 插件方案"
                )
            )
            else -> listOf(
                CoreRecommendation(
                    core = ServerCore.Paper,
                    tag = "跨平台首选",
                    description = "性能强、插件多，与 Geyser + Floodgate 配合最成熟稳定",
                    isPrimary = true
                ),
                CoreRecommendation(
                    core = ServerCore.Purpur,
                    tag = "趣味配置多",
                    description = "基于 Paper 扩展，提供海量玩法开关与细节调优"
                ),
                CoreRecommendation(
                    core = ServerCore.Leaves,
                    tag = "生电友好",
                    description = "保留原版生电特性与假人支持，兼顾插件与互通"
                ),
                CoreRecommendation(
                    core = ServerCore.Fabric,
                    tag = "轻量模组",
                    description = "支持服务端模组与 Geyser-Fabric 互通"
                )
            )
        }

        SetupAudience.JavaOnly -> when (playstyle) {
            SetupPlaystyle.Survival -> listOf(
                CoreRecommendation(
                    core = ServerCore.Paper,
                    tag = "高帧流畅 · 推荐",
                    description = "比官方端省内存、更流畅，完全兼容原版客户端直接加入",
                    isPrimary = true
                ),
                CoreRecommendation(
                    core = ServerCore.Leaves,
                    tag = "原版生电",
                    description = "修复性能优化同时保留红石与刷铁/刷沙等原版特性"
                ),
                CoreRecommendation(
                    core = ServerCore.Vanilla,
                    tag = "100% 官方原版",
                    description = "Mojang 官方原版服务端，零改动，适合纯原汁原味体验"
                ),
                CoreRecommendation(
                    core = ServerCore.Fabric,
                    tag = "原版+优化模组",
                    description = "可加 Lithium/FerriteCore 等服务端优化模组，原版客户端直连"
                )
            )

            SetupPlaystyle.Plugins -> listOf(
                CoreRecommendation(
                    core = ServerCore.Paper,
                    tag = "插件首选",
                    description = "绝大多数 Bukkit/Spigot/Paper 插件开箱即用，手机端性能出色",
                    isPrimary = true
                ),
                CoreRecommendation(
                    core = ServerCore.Purpur,
                    tag = "高可玩性",
                    description = "兼容全部 Paper 插件，额外内置丰富的自定义游戏机制"
                ),
                CoreRecommendation(
                    core = ServerCore.Leaf,
                    tag = "极致性能",
                    description = "面向高负载优化的 Paper 分支，适合中大型插件服"
                ),
                CoreRecommendation(
                    core = ServerCore.Spigot,
                    tag = "经典兼容",
                    description = "老牌插件端，适合依赖旧版 Spigot 行为的老插件"
                )
            )

            SetupPlaystyle.Modded -> listOf(
                CoreRecommendation(
                    core = ServerCore.Fabric,
                    tag = "手机最流畅 · 推荐",
                    description = "启动快、内存占用低，现代模组生态最活跃，手机运行最轻松",
                    isPrimary = true
                ),
                CoreRecommendation(
                    core = ServerCore.NeoForge,
                    tag = "新版大型模组",
                    description = "1.20.4+ 主流大型模组加载器，适合机械动力、暮色森林等"
                ),
                CoreRecommendation(
                    core = ServerCore.Forge,
                    tag = "经典老版本模组",
                    description = "适合 1.20.1 / 1.19.2 / 1.16.5 / 1.12.2 等经典大型模组包"
                ),
                CoreRecommendation(
                    core = ServerCore.Quilt,
                    tag = "Fabric 兼容分支",
                    description = "兼容大多数 Fabric 模组并提供额外模块化能力"
                )
            )
        }
    }

    /**
     * 根据 MC 版本号推导所需的最低 Java 版本（与 Minexa 启动器规范对齐）。
     */
    fun requiredJavaForMcVersion(core: ServerCore, version: String): JavaVersion? {
        if (core == ServerCore.Bds || core == ServerCore.PocketMine) return null
        if (core == ServerCore.PowerNukkitX || core == ServerCore.Allay) return JavaVersion.Java21
        val parts = version.split('.').mapNotNull { it.takeWhile(Char::isDigit).toIntOrNull() }
        if (parts.isEmpty()) return JavaVersion.Java21
        val major = parts[0]
        val minor = parts.getOrNull(1) ?: 0
        val patch = parts.getOrNull(2) ?: 0
        return when {
            major >= 26 -> JavaVersion.Java25
            major == 1 && (minor > 20 || (minor == 20 && patch >= 5)) -> JavaVersion.Java21
            major == 1 && minor >= 18 -> JavaVersion.Java17
            major == 1 && minor == 17 -> JavaVersion.Java17
            else -> JavaVersion.Java8
        }
    }

    /**
     * 评估每个可选版本的推荐状态与防踩坑提示。
     */
    fun evaluateVersions(
        core: ServerCore,
        versions: List<String>,
        audience: SetupAudience
    ): List<VersionCompatibility> {
        if (versions.isEmpty()) return emptyList()
        var recommendedAssigned = false
        return versions.map { ver ->
            val parts = ver.split('.').mapNotNull { it.takeWhile(Char::isDigit).toIntOrNull() }
            val major = parts.getOrNull(0) ?: 1
            val minor = parts.getOrNull(1) ?: 0
            val isSnapshot = ver.contains("snapshot", ignoreCase = true) ||
                ver.contains("-pre", ignoreCase = true) ||
                ver.contains("-rc", ignoreCase = true) ||
                ver.matches(Regex("\\d{2}w\\d{2}[a-z]"))

            val crossPlayUnsupported = audience == SetupAudience.CrossPlay &&
                !core.isBedrock &&
                ((major == 1 && minor in 1..15) || isSnapshot)

            val compatible = !crossPlayUnsupported
            val reason = when {
                crossPlayUnsupported && isSnapshot -> "快照/预览版暂不适合跨平台互通"
                crossPlayUnsupported -> "Geyser 跨平台互通要求 1.16 及以上版本"
                else -> null
            }
            val isRec = compatible && !isSnapshot && !recommendedAssigned
            if (isRec) recommendedAssigned = true

            val badge = when {
                isRec && audience == SetupAudience.CrossPlay -> "推荐 · 支持互通"
                isRec -> "最新稳定 · 推荐"
                isSnapshot -> "测试版"
                else -> null
            }
            VersionCompatibility(
                version = ver,
                compatible = compatible,
                recommended = isRec,
                badge = badge,
                reason = reason
            )
        }
    }

    /**
     * 生成默认服务器建议名称（确保简洁直观）。
     */
    fun defaultNameSuggestions(audience: SetupAudience, playstyle: SetupPlaystyle): List<String> = when {
        audience == SetupAudience.BedrockOnly -> listOf("基岩生存服", "好友联机世界", "手机基岩小服", "家庭联机服")
        audience == SetupAudience.CrossPlay -> listOf("互通生存服", "跨平台联机世界", "好友开黑服", "全端生存服")
        playstyle == SetupPlaystyle.Modded -> listOf("模组冒险服", "好友模组世界", "科技魔法服", "轻量模组服")
        else -> listOf("纯净生存服", "好友开黑世界", "休闲养老服", "插件生存服")
    }

    /**
     * 解析 Minecraft MOTD 颜色码（支持 `§` 与 `&`），用于所见即所得预览。
     */
    fun parseMinecraftMotd(raw: String): List<MotdSegment> {
        if (raw.isEmpty()) return emptyList()
        val result = mutableListOf<MotdSegment>()
        val buf = StringBuilder()
        var color: Int? = null
        var bold = false
        var italic = false
        var underline = false
        var strike = false

        fun flush() {
            if (buf.isNotEmpty()) {
                result += MotdSegment(buf.toString(), color, bold, italic, underline, strike)
                buf.clear()
            }
        }

        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if ((c == '§' || c == '&') && i + 1 < raw.length) {
                val code = raw[i + 1].lowercaseChar()
                val mappedColor = MC_COLOR_MAP[code]
                if (mappedColor != null) {
                    flush()
                    color = mappedColor
                    bold = false
                    italic = false
                    underline = false
                    strike = false
                    i += 2
                    continue
                }
                when (code) {
                    'l' -> { flush(); bold = true; i += 2; continue }
                    'o' -> { flush(); italic = true; i += 2; continue }
                    'n' -> { flush(); underline = true; i += 2; continue }
                    'm' -> { flush(); strike = true; i += 2; continue }
                    'r' -> {
                        flush()
                        color = null; bold = false; italic = false; underline = false; strike = false
                        i += 2
                        continue
                    }
                }
            }
            buf.append(c)
            i++
        }
        flush()
        return result
    }

    /** 移除颜色码后的纯文本长度与展示 */
    fun stripColorCodes(raw: String): String =
        parseMinecraftMotd(raw).joinToString("") { it.text }

    private val MC_COLOR_MAP: Map<Char, Int> = mapOf(
        '0' to 0x000000,
        '1' to 0x0000AA,
        '2' to 0x00AA00,
        '3' to 0x00AAAA,
        '4' to 0xAA0000,
        '5' to 0xAA00AA,
        '6' to 0xFFAA00,
        '7' to 0xAAAAAA,
        '8' to 0x555555,
        '9' to 0x5555FF,
        'a' to 0x55FF55,
        'b' to 0x55FFFF,
        'c' to 0xFF5555,
        'd' to 0xFF55FF,
        'e' to 0xFFFF55,
        'f' to 0xFFFFFF
    )
}
