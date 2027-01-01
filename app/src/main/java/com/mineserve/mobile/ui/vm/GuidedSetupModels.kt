package com.mineserve.mobile.ui.vm

import com.mineserve.mobile.data.JavaVersion
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.data.TunnelType
import com.mineserve.mobile.server.FabricOptimizationPack
import com.mineserve.mobile.server.GeyserCompatibilityInfo
import com.mineserve.mobile.server.GeyserPlatform
import com.mineserve.mobile.server.GeyserSetupManager

/** 引导式开服：玩家端意图 */
enum class SetupAudience {
    /** 仅基岩版（手机 / 平板 / 主机 / Win10） */
    BedrockOnly,
    /** 仅 Java 版（PC / Mac） */
    JavaOnly,
    /** Java + 基岩跨平台互通（Java 核心 + Geyser） */
    CrossPlay
}

/** 引导式开服：核心分类轻量筛选（仅筛选高亮，绝不强行隐藏兼容核心） */
enum class CoreCategoryFilter(val label: String) {
    All("全部"),
    Plugins("插件端"),
    Modded("模组端"),
    Vanilla("原版/生电")
}

/** 保留旧枚举别名以兼容可能残留的测试或引用 */
enum class SetupPlaystyle {
    Survival,
    Plugins,
    Modded
}

/** 引导式开服：6 步专注流程（每步一屏看完，告别上下反复翻找） */
enum class SetupStep(val index: Int, val groupIndex: Int) {
    Audience(0, 0),
    Core(1, 1),
    Version(2, 1),
    IdentityAndRules(3, 2),
    NetworkAndExtras(4, 2),
    ReviewAndCreate(5, 3);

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

/** 联机方案推荐项（按国内/国际网络环境差异化推荐） */
data class TunnelRecommendation(
    val choice: SetupTunnelChoice,
    val title: String,
    val subtitle: String,
    val badge: String? = null,
    val isRecommended: Boolean = false,
    val isWarningBadge: Boolean = false
)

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
    val category: CoreCategoryFilter = CoreCategoryFilter.Plugins,
    val isPrimary: Boolean = false
)

/** 版本兼容性评估 */
data class VersionCompatibility(
    val version: String,
    val compatible: Boolean,
    val recommended: Boolean = false,
    val needsViaVersion: Boolean = false,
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

/** 服务器图标预设（64x64 像素风生成） */
data class ServerIconPreset(
    val id: String,
    val label: String,
    val primaryColorHex: Int,
    val accentColorHex: Int,
    val symbol: String
)

/** 引导式开服草稿（可跨步骤保留与修改） */
data class GuidedSetupDraft(
    val audience: SetupAudience = SetupAudience.CrossPlay,
    val categoryFilter: CoreCategoryFilter = CoreCategoryFilter.All,
    val core: ServerCore = ServerCore.Paper,
    val version: String = "",
    val serverName: String = "",
    val motd: String = "§a欢迎来到我的 Minecraft 世界！",
    val maxHeapMb: Int = 1536,
    val gamemode: String = "survival",
    val difficulty: String = "normal",
    val maxPlayers: Int = 10,
    val onlineMode: Boolean = true,
    val serverPort: Int = 25565,
    val worldSeed: String = "",
    val whiteList: Boolean = false,
    val pvp: Boolean = true,
    val iconPresetId: String? = null,
    val tunnelChoice: SetupTunnelChoice = SetupTunnelChoice.LocalOnly,
    /** 互通服自动下载 Geyser + Floodgate (+ ViaVersion / Fabric API) 全家桶 */
    val installGeyserStack: Boolean = true,
    /** 互通服启动前自动检查更新 Geyser */
    val autoUpdateGeyser: Boolean = true,
    /** Fabric 核心自动安装 8 款手机端服务端优化模组 */
    val installFabricOptPack: Boolean = true,
    val selectedOptPackSlugs: Set<String> = FabricOptimizationPack.MODS.map { it.slug }.toSet(),
    val applyMobilePerfPreset: Boolean = true,
    val autoPrepareEnv: Boolean = true
)

/** 一键装配执行阶段 */
enum class SetupExecutionStage {
    Idle,
    PreparingEnvironment,
    DownloadingCore,
    InstallingGeyser,
    InstallingOptPack,
    ApplyingConfig,
    Success,
    Failed
}

data class SetupExecutionState(
    val stage: SetupExecutionStage = SetupExecutionStage.Idle,
    val stepIndex: Int = 0,
    val totalSteps: Int = 3,
    val progressPercent: Int = 0,
    val statusText: String = "",
    val detailText: String = "",
    val currentFileName: String = "",
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val speedBps: Long = 0L,
    val etaSeconds: Long? = null,
    val sourceLabel: String = "",
    val completedItems: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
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

    val ICON_PRESETS: List<ServerIconPreset> = listOf(
        ServerIconPreset("emerald", "绿宝石", 0xFF10B981.toInt(), 0xFF065F46.toInt(), "◆"),
        ServerIconPreset("diamond", "钻石蓝", 0xFF38BDF8.toInt(), 0xFF0369A1.toInt(), "❖"),
        ServerIconPreset("nether", "下界焰", 0xFFF97316.toInt(), 0xFF9A3412.toInt(), "▲"),
        ServerIconPreset("amethyst", "紫水晶", 0xFFA855F7.toInt(), 0xFF6B21A8.toInt(), "★"),
        ServerIconPreset("gold", "金锭黄", 0xFFF59E0B.toInt(), 0xFF92400E.toInt(), "●")
    )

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
     * 根据玩家端返回全部兼容核心（绝不隐藏任何合法核心），支持按 [category] 轻量过滤。
     * 互通服严格对齐 Geyser 真实支持的 6 个核心：Paper、Purpur、Fabric、NeoForge、Leaves、Leaf。
     */
    fun allCoresForAudience(
        audience: SetupAudience,
        category: CoreCategoryFilter = CoreCategoryFilter.All
    ): List<CoreRecommendation> {
        val full = when (audience) {
            SetupAudience.BedrockOnly -> listOf(
                CoreRecommendation(
                    core = ServerCore.Bds,
                    tag = "官方原版 · 推荐",
                    description = "Mojang 官方基岩版服务端，红石、生物群系与附加包兼容性最好",
                    category = CoreCategoryFilter.Vanilla,
                    isPrimary = true
                ),
                CoreRecommendation(
                    core = ServerCore.PowerNukkitX,
                    tag = "插件生态",
                    description = "Java 编写的基岩版插件服务端，适合小游戏与生存插件",
                    category = CoreCategoryFilter.Plugins
                ),
                CoreRecommendation(
                    core = ServerCore.PocketMine,
                    tag = "超低内存",
                    description = "PHP 轻量引擎，内存占用极低，适合老旧手机与纯插件小游戏服",
                    category = CoreCategoryFilter.Plugins
                ),
                CoreRecommendation(
                    core = ServerCore.Allay,
                    tag = "多线程新核",
                    description = "现代多线程基岩核心，性能优秀，适合尝鲜与轻量插件",
                    category = CoreCategoryFilter.Plugins
                )
            )

            SetupAudience.CrossPlay -> listOf(
                CoreRecommendation(
                    core = ServerCore.Paper,
                    tag = "互通首选",
                    description = "性能强、插件生态最全，自动装 Geyser + Floodgate 最成熟稳定",
                    category = CoreCategoryFilter.Plugins,
                    isPrimary = true
                ),
                CoreRecommendation(
                    core = ServerCore.Fabric,
                    tag = "互通模组 · 可配优化包",
                    description = "轻量现代模组端，支持 Geyser-Fabric 与一键 8 模组手机优化包",
                    category = CoreCategoryFilter.Modded
                ),
                CoreRecommendation(
                    core = ServerCore.Purpur,
                    tag = "趣味配置多",
                    description = "基于 Paper 扩展，兼容全部插件并提供海量玩法细节开关",
                    category = CoreCategoryFilter.Plugins
                ),
                CoreRecommendation(
                    core = ServerCore.NeoForge,
                    tag = "大型模组互通",
                    description = "1.20.4+ 主流大型模组加载器，支持 Geyser-NeoForge 互通",
                    category = CoreCategoryFilter.Modded
                ),
                CoreRecommendation(
                    core = ServerCore.Leaves,
                    tag = "生电友好",
                    description = "保留原版红石/生电特性与假人支持，兼顾插件与基岩互通",
                    category = CoreCategoryFilter.Vanilla
                ),
                CoreRecommendation(
                    core = ServerCore.Leaf,
                    tag = "极致性能",
                    description = "高负载优化的 Paper 分支，支持 Geyser-Spigot 插件互通",
                    category = CoreCategoryFilter.Plugins
                )
            )

            SetupAudience.JavaOnly -> listOf(
                CoreRecommendation(
                    core = ServerCore.Paper,
                    tag = "综合首选",
                    description = "高帧省内存、兼容原版客户端直连，插件生态最丰富",
                    category = CoreCategoryFilter.Plugins,
                    isPrimary = true
                ),
                CoreRecommendation(
                    core = ServerCore.Fabric,
                    tag = "轻量模组 · 可配优化包",
                    description = "启动快、内存占用低，现代模组最活跃，可一键加手机优化包",
                    category = CoreCategoryFilter.Modded
                ),
                CoreRecommendation(
                    core = ServerCore.Purpur,
                    tag = "高可玩性",
                    description = "兼容全部 Paper 插件，额外内置丰富的自定义游戏机制",
                    category = CoreCategoryFilter.Plugins
                ),
                CoreRecommendation(
                    core = ServerCore.NeoForge,
                    tag = "新版大型模组",
                    description = "1.20.4+ 主流大型模组加载器，适合机械动力、暮色森林等",
                    category = CoreCategoryFilter.Modded
                ),
                CoreRecommendation(
                    core = ServerCore.Forge,
                    tag = "经典模组",
                    description = "适合 1.20.1 / 1.19.2 / 1.16.5 / 1.12.2 等经典大型模组包",
                    category = CoreCategoryFilter.Modded
                ),
                CoreRecommendation(
                    core = ServerCore.Leaves,
                    tag = "原版生电",
                    description = "优化性能同时保留红石与刷铁/刷沙等原版生电特性",
                    category = CoreCategoryFilter.Vanilla
                ),
                CoreRecommendation(
                    core = ServerCore.Leaf,
                    tag = "极致性能",
                    description = "面向高负载优化的 Paper 分支，适合中大型插件服",
                    category = CoreCategoryFilter.Plugins
                ),
                CoreRecommendation(
                    core = ServerCore.Vanilla,
                    tag = "100% 官方原版",
                    description = "Mojang 官方原版服务端，零改动，适合原汁原味体验",
                    category = CoreCategoryFilter.Vanilla
                ),
                CoreRecommendation(
                    core = ServerCore.Spigot,
                    tag = "经典兼容",
                    description = "老牌插件端，适合依赖旧版 Spigot 行为的老插件",
                    category = CoreCategoryFilter.Plugins
                ),
                CoreRecommendation(
                    core = ServerCore.Quilt,
                    tag = "Fabric 分支",
                    description = "兼容多数 Fabric 模组并提供额外模块化能力",
                    category = CoreCategoryFilter.Modded
                )
            )
        }
        return if (category == CoreCategoryFilter.All) full else full.filter { it.category == category }
    }

    /** 兼容旧调用签名 */
    fun recommendedCoresFor(
        audience: SetupAudience,
        playstyle: SetupPlaystyle
    ): List<CoreRecommendation> {
        val filter = when (playstyle) {
            SetupPlaystyle.Modded -> CoreCategoryFilter.Modded
            SetupPlaystyle.Plugins -> CoreCategoryFilter.Plugins
            SetupPlaystyle.Survival -> CoreCategoryFilter.All
        }
        return allCoresForAudience(audience, filter).ifEmpty { allCoresForAudience(audience) }
    }

    /**
     * 按国内/国际网络环境生成联机方式推荐列表：
     * - 国内环境：优先推荐 SakuraFrp / ME Frp / EasyTier，Playit.gg 绝不标注「推荐」，而是明确提示「海外节点（国内延迟较高）」；
     * - 国际环境：优先推荐 Playit.gg 零配置公网隧道。
     */
    fun recommendedTunnels(isChinese: Boolean): List<TunnelRecommendation> = if (isChinese) {
        listOf(
            TunnelRecommendation(
                choice = SetupTunnelChoice.LocalOnly,
                title = "先局域网直连",
                subtitle = "同一 Wi-Fi / 热点下秒连，零延迟，随时可再开公网",
                badge = "默认",
                isRecommended = false
            ),
            TunnelRecommendation(
                choice = SetupTunnelChoice.SakuraFrp,
                title = "SakuraFrp 樱花穿透",
                subtitle = "国内多线节点低延迟，适合电信/联通/移动直连开黑",
                badge = "国内推荐",
                isRecommended = true
            ),
            TunnelRecommendation(
                choice = SetupTunnelChoice.MeFrp,
                title = "ME Frp 镜缘映射",
                subtitle = "国内免费大带宽节点，支持 TCP/UDP（适配基岩互通）",
                badge = "国内推荐",
                isRecommended = true
            ),
            TunnelRecommendation(
                choice = SetupTunnelChoice.EasyTier,
                title = "EasyTier 异地组网",
                subtitle = "P2P 直连组网不限速，适合固定好友圈长期联机",
                badge = "国内推荐",
                isRecommended = true
            ),
            TunnelRecommendation(
                choice = SetupTunnelChoice.Playit,
                title = "Playit.gg 隧道",
                subtitle = "免配置开箱即用，但节点位于海外，国内直连易高延迟或丢包",
                badge = "海外节点 · 国内延迟较高",
                isRecommended = false,
                isWarningBadge = true
            )
        )
    } else {
        listOf(
            TunnelRecommendation(
                choice = SetupTunnelChoice.LocalOnly,
                title = "Local LAN Only",
                subtitle = "Same Wi-Fi / hotspot, zero latency, configure public access later"
            ),
            TunnelRecommendation(
                choice = SetupTunnelChoice.Playit,
                title = "Playit.gg Tunnel",
                subtitle = "Zero-config global Anycast tunnel for Java & Bedrock players",
                badge = "Recommended",
                isRecommended = true
            ),
            TunnelRecommendation(
                choice = SetupTunnelChoice.EasyTier,
                title = "EasyTier Mesh",
                subtitle = "Peer-to-peer virtual LAN for low-latency friend groups"
            ),
            TunnelRecommendation(
                choice = SetupTunnelChoice.SakuraFrp,
                title = "SakuraFrp",
                subtitle = "China mainland FRP tunnel nodes"
            )
        )
    }

    /**
     * 根据 MC 版本号推导所需的最低 Java 版本（与 Mineoxa 启动器规范对齐）。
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
     * 评估每个可选版本的推荐状态与防踩坑提示：
     * - 互通服 + Fabric/NeoForge：结合 Modrinth `geyser` 实时 `game_versions` 精确标出不支持的版本；
     * - 互通服 + Paper/Purpur/Leaves/Leaf：1.16+ 可互通，旧于 Geyser 原生版本时标注「需 ViaVersion（自动装）」。
     */
    fun evaluateVersions(
        core: ServerCore,
        versions: List<String>,
        audience: SetupAudience,
        geyserCompat: GeyserCompatibilityInfo? = null
    ): List<VersionCompatibility> {
        if (versions.isEmpty()) return emptyList()
        var recommendedAssigned = false
        val geyserPlatform = GeyserPlatform.forCore(core)

        return versions.map { ver ->
            val parts = ver.split('.').mapNotNull { it.takeWhile(Char::isDigit).toIntOrNull() }
            val major = parts.getOrNull(0) ?: 1
            val minor = parts.getOrNull(1) ?: 0
            val isSnapshot = ver.contains("snapshot", ignoreCase = true) ||
                ver.contains("-pre", ignoreCase = true) ||
                ver.contains("-rc", ignoreCase = true) ||
                ver.matches(Regex("\\d{2}w\\d{2}[a-z]"))

            var compatible = true
            var reason: String? = null
            var needsVia = false

            if (audience == SetupAudience.CrossPlay && !core.isBedrock) {
                when {
                    isSnapshot -> {
                        compatible = false
                        reason = "快照/预览版不支持 Geyser 跨平台互通"
                    }
                    geyserPlatform == GeyserPlatform.Fabric || geyserPlatform == GeyserPlatform.NeoForge -> {
                        if (geyserCompat != null && geyserCompat.isLiveFetched && geyserCompat.supportedVersions.isNotEmpty()) {
                            if (ver !in geyserCompat.supportedVersions) {
                                compatible = false
                                reason = "Geyser-${geyserPlatform.name} 官方暂未发布 $ver 构建"
                            }
                        } else if (major == 1 && minor < 20) {
                            compatible = false
                            reason = "Geyser-${geyserPlatform.name} 仅适配较新版本"
                        }
                    }
                    geyserPlatform == GeyserPlatform.Spigot -> {
                        if (major == 1 && minor in 1..15) {
                            compatible = false
                            reason = "Geyser 跨平台互通要求 1.16 及以上版本"
                        } else if (GeyserSetupManager.needsViaVersionForSpigot(ver, geyserCompat?.latestNativeVersion)) {
                            needsVia = true
                        }
                    }
                    else -> {
                        compatible = false
                        reason = "${core.displayName} 暂不支持 Geyser 互通"
                    }
                }
            }

            val isRec = compatible && !isSnapshot && !recommendedAssigned
            if (isRec) recommendedAssigned = true

            val badge = when {
                !compatible -> "不支持互通"
                isRec && audience == SetupAudience.CrossPlay -> "推荐 · 原生互通"
                needsVia -> "互通 · 自动补 Via"
                isRec -> "最新稳定 · 推荐"
                isSnapshot -> "测试版"
                else -> null
            }
            VersionCompatibility(
                version = ver,
                compatible = compatible,
                recommended = isRec,
                needsViaVersion = needsVia,
                badge = badge,
                reason = reason
            )
        }
    }

    /** 计算指数平滑下载速度（避免 ETA 剧烈抖动） */
    fun computeEmaSpeed(prevBps: Long, sampleBps: Long): Long {
        if (sampleBps <= 0L) return prevBps
        if (prevBps <= 0L) return sampleBps
        return (prevBps * 0.65 + sampleBps * 0.35).toLong().coerceAtLeast(1L)
    }

    /** 计算预计剩余秒数（未知总大小或速度过低返回 null） */
    fun computeEtaSeconds(downloadedBytes: Long, totalBytes: Long, speedBps: Long): Long? {
        if (totalBytes <= 0L || downloadedBytes >= totalBytes || speedBps < 4096L) return null
        return ((totalBytes - downloadedBytes) / speedBps).coerceIn(1L, 3600L)
    }

    /** 格式化剩余时间文案 */
    fun formatEta(seconds: Long?): String = when {
        seconds == null -> "估算中…"
        seconds < 60L -> "约 ${seconds} 秒"
        else -> "约 ${seconds / 60} 分 ${seconds % 60} 秒"
    }

    /**
     * 检查候选名称是否与已有服务器重名（忽略首尾空格与大小写），命中时返回已有名称。
     */
    fun findDuplicateName(candidate: String, existingNames: Collection<String>): String? {
        val norm = candidate.trim()
        if (norm.isEmpty()) return null
        return existingNames.firstOrNull { it.trim().equals(norm, ignoreCase = true) }
    }

    /**
     * 生成不与已有服务器冲突的唯一默认名称（如 `Paper 1.21.4` → `Paper 1.21.4 (2)`）。
     */
    fun makeUniqueServerName(base: String, existingNames: Collection<String>): String {
        val clean = base.trim().ifBlank { "我的服务器" }
        if (findDuplicateName(clean, existingNames) == null) return clean
        var idx = 2
        while (idx < 999) {
            val candidate = "$clean ($idx)"
            if (findDuplicateName(candidate, existingNames) == null) return candidate
            idx++
        }
        return "$clean-${System.currentTimeMillis() % 1000}"
    }

    /**
     * 生成默认服务器建议名称（确保简洁直观）。
     */
    fun defaultNameSuggestions(audience: SetupAudience, core: ServerCore = ServerCore.Paper): List<String> = when {
        audience == SetupAudience.BedrockOnly -> listOf("基岩生存服", "好友联机世界", "手机基岩小服", "家庭联机服")
        audience == SetupAudience.CrossPlay -> listOf("互通生存服", "跨平台联机世界", "好友开黑服", "全端生存服")
        core == ServerCore.Fabric || core == ServerCore.NeoForge || core == ServerCore.Forge ->
            listOf("模组冒险服", "好友模组世界", "科技魔法服", "轻量模组服")
        else -> listOf("纯净生存服", "好友开黑世界", "休闲养老服", "插件生存服")
    }

    /** 兼容旧调用 */
    fun defaultNameSuggestions(audience: SetupAudience, playstyle: SetupPlaystyle): List<String> = when {
        playstyle == SetupPlaystyle.Modded -> listOf("模组冒险服", "好友模组世界", "科技魔法服", "轻量模组服")
        else -> defaultNameSuggestions(audience, ServerCore.Paper)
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
