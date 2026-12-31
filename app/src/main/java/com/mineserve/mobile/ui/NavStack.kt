package com.mineserve.mobile.ui

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver

/**
 * 二级页面类型。
 *
 * 只有底部 Tab（[McTab]）算一级页面；这里列出的每个页面进入时都要压入返回栈，
 * 因此它们进入后底部导航栏隐藏、左上角出现悬浮返回键。
 *
 * 放在 NavStack.kt 而不是 McApp.kt：返回栈的序列化需要它，两者放一起才不会各改各的。
 */
enum class SubPage {
    Properties,
    Network,
    Backup,
    WorldManage,
    Addons,
    DownloadHelp,
    MtGuide,
    KeepAlive,
    OpLevelGuide,
    Diagnostics,
    Plugins,
    ServerIcon,
    CrashReports,
    WidgetSettings,
    Mcp,
    EnvManager,
    Ftp,
    FrpProfileEditor,
    EasyTierGuide,
    More,
    Automation,
    /** 外观 → 主题：主题包列表 / 导入 / 导出 / 删除。加在末尾，避免历史返回栈的编码错位。 */
    Theme,
    /** 玩家管理：从「服务器」管理页或概览 Hero 状态卡玩家人数入口进入。 */
    Players,
    /** 捐赠作者：从「设置 → 关于与支持」进入。 */
    Donate,
    /** 外观设置：主题颜色、背景图片与色调提取、卡片毛玻璃、主题包入口。加在末尾保持栈兼容。 */
    Appearance,
    /** 内置 AI Agent 自主运维智能体对话页（从概览页顶栏与「更多」页置顶入口进入）。 */
    AiAgent,
    /** 内嵌 Web 管理面板配置页（默认关闭，PIN 登录，仅四项受限能力）。 */
    WebAdmin,
    /** Web 管理面板独立 FRP 配置编辑页（与网络页 FrpProfileEditor 列表隔离）。加在末尾保持返回栈兼容。 */
    WebAdminFrpEditor,
    /** 文件管理：从底部导航移出后，由「服务器」页与「更多」页作为二级页进入。加在末尾保持返回栈兼容。 */
    Files,
    /** 已安装核心列表：从「下载」页迁出后，由「服务器」页作为独立二级页进入。加在末尾保持返回栈兼容。 */
    InstalledCores,
    /** 原生服务器世界地图浏览器（由「世界管理」作为唯一主入口进入）。加在末尾保持返回栈兼容。 */
    WorldMap
}

/**
 * 返回栈里的一层。
 *
 * [arg] 承载「打开这一页时带的参数」（FRP 配置 id、环境管理页的初始模块号）。
 * 它参与 [key] 的计算，于是同一个页面用不同参数打开时状态互不串味：
 * 「从崩溃报告进 Java 安装」和「从概览进依赖管理」各自保留自己的选中模块。
 */
data class NavEntry(val page: SubPage, val arg: String = "") {

    /** 页面状态（滚动位置、选中项）在 [androidx.compose.runtime.saveable.SaveableStateHolder] 里的键。 */
    val key: String get() = encode()

    /**
     * 是否属于「一级页面」。
     *
     * 「更多」挂在底部导航栏的最后一个位置、是从任何 Tab 都能直达到的入口页，
     * 它在层级上等同 Tab 页：压栈只是为了记住「从哪个 Tab 进来的」，
     * 但不能因此隐藏底栏、也不能给它加悬浮返回键（底栏本身就是返回入口）。
     */
    val isRootLevel: Boolean get() = page == SubPage.More

    fun encode(): String = if (arg.isEmpty()) page.name else "${page.name}#$arg"

    companion object {
        /** 解析失败（旧版本残留、枚举被删）返回 null，由调用方丢弃该层而不是崩溃。 */
        fun decode(raw: String): NavEntry? {
            if (raw.isEmpty()) return null
            val sep = raw.indexOf('#')
            val name = if (sep < 0) raw else raw.substring(0, sep)
            val arg = if (sep < 0) "" else raw.substring(sep + 1)
            val page = SubPage.entries.firstOrNull { it.name == name } ?: return null
            return NavEntry(page, arg)
        }
    }
}

/**
 * 返回栈的 Saveable 化。
 *
 * 用「名字#参数」的字符串编码而不是 Parcelable：枚举名天然稳定，
 * 旋转屏幕 / 进程被系统回收后重建时能原样还原层级，不会把用户甩回首页。
 */
val NavStackSaver: Saver<List<NavEntry>, Any> = listSaver<List<NavEntry>, String>(
    save = { stack -> stack.map { it.encode() } },
    restore = { saved -> saved.mapNotNull { NavEntry.decode(it) } }
)
