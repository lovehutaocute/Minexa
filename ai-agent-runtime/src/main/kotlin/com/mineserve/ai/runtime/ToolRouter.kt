package com.mineserve.ai.runtime

import com.mineserve.ai.api.AiAgentSettings
import com.mineserve.ai.api.AiHostBridge
import com.mineserve.ai.api.AiOperationMode
import com.mineserve.ai.api.AiRemoteMcpServer
import com.mineserve.ai.api.AiToolDefinition
import com.mineserve.ai.api.AiToolLoadMode
import com.mineserve.ai.api.AiToolPack
import com.mineserve.ai.api.AiToolResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream

/**
 * 动态工具组路由 + 远端 MCP Server 客户端。
 *
 * - DynamicGroups 模式：仅常驻 ~18 个高频核心工具 + `load_tool_group` 元工具，
 *   AI 需要模组/玩家/世界/BDS/运行环境/隧道/自动化/Shell 时实时展开对应分组，节省 ~70% Token；
 * - AllTools 模式：直接向模型提供全部本地工具与已启用的远端 MCP 工具。
 */
internal object ToolRouter {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    const val META_LOAD_TOOL_GROUP = "load_tool_group"
    const val TOOL_WEB_SEARCH = "web_search"
    const val TOOL_WEB_FETCH = "web_fetch"
    const val TOOL_DIAGNOSTIC_REPORT = "generate_diagnostic_report"

    val UI_TOOL_NAMES: Set<String> = setOf(
        "ui_get_screen_info", "ui_inspect_screen", "ui_navigate",
        "ui_click", "ui_input_text", "ui_scroll", "ui_set_value", "ui_go_back"
    )

    val BUILTIN_WEB_TOOLS: List<AiToolDefinition> = listOf(
        AiToolDefinition(
            name = TOOL_WEB_SEARCH,
            description = "多引擎 RRF 融合联网搜索（支持并发子查询 queries、领域聚焦 focus 与 depth=deep 自动深读抓包）。适合查询 Minecraft 服务端/模组/插件报错、官方文档、GitHub Issue 或最新动态。",
            categoryId = "web",
            inputSchemaJson = """{"type":"object","properties":{"query":{"type":"string","description":"主搜索关键词（支持中英文；与 queries 至少提供一项）"},"queries":{"type":"array","items":{"type":"string"},"description":"可选：最多 3 条并发检索子查询（复杂问题一次拆解多视角查询以减少轮次）"},"focus":{"type":"string","enum":["general","docs","code","wiki","news"],"description":"检索领域聚焦：general(综合) / docs(技术文档) / code(代码与GitHub) / wiki(百科) / news(动态)"},"depth":{"type":"string","enum":["fast","balanced","deep"],"description":"检索深度：fast(快速摘要) / balanced(多源RRF融合) / deep(自动并发抓取Top3正文并BM25提炼引文)"},"max_results":{"type":"integer","description":"返回条数（1-10，默认 6）"},"include_domains":{"type":"array","items":{"type":"string"},"description":"可选：仅保留指定域名列表（如 [\"docs.papermc.io\",\"github.com\"]）"},"exclude_domains":{"type":"array","items":{"type":"string"},"description":"可选：排除指定域名列表"}}}"""
        ),
        AiToolDefinition(
            name = TOOL_WEB_FETCH,
            description = "抓取指定公开网页（http/https）并经 Readability 算法提炼结构化 Markdown 正文（保留标题、代码块与表格），支持 SPA 回退；API JSON 在 raw=false 时自动裁剪头像/模板链接等冗余字段以省 Token。长文档支持 focus_query（BM25+MMR）、search（关键词定位）或 offset 翻页。注意：若缓存文档中 search 未命中，严禁反复枚举猜测关键词；找 MC 插件请优先用 search_plugins/install_plugin。",
            categoryId = "web",
            inputSchemaJson = """{"type":"object","properties":{"url":{"type":"string","description":"目标公开网页 URL"},"max_chars":{"type":"integer","description":"最多返回字符数（500-20000，默认 8000）"},"focus_query":{"type":"string","description":"可选主题/问题：自动用 BM25+MMR 算法抽取文档中最相关的多个高密度段落"},"search":{"type":"string","description":"可选精确关键词（不区分大小写），在长文档中定位多处上下文片段（未命中时切勿继续枚举猜测）"},"offset":{"type":"integer","description":"可选起始字符偏移量（默认 0），用于长文档翻页阅读"},"raw":{"type":"boolean","description":"是否原样返回未清洗文本（默认 false；抓取 GitHub/Hangar API JSON 时建议保持 false 自动精简噪音字段）"},"use_reader_fallback":{"type":"boolean","description":"遇到前端 SPA 空壳或 403 时是否允许回退 Reader 提炼（默认跟随设置）"}},"required":["url"]}"""
        )
    )

    val BUILTIN_DIAGNOSTIC_TOOL: AiToolDefinition = AiToolDefinition(
        name = TOOL_DIAGNOSTIC_REPORT,
        description = "当确认或高度怀疑存在 APP Bug、权限异常、Android 系统/后台限制、设备兼容问题或运行环境异常时，自动采集真实权限与日志并生成已脱敏的本地 TXT 诊断文件（绝不自动上传，由用户审阅后自行发送给 APP 作者）。",
        categoryId = "diagnostics",
        inputSchemaJson = """{"type":"object","properties":{"title":{"type":"string","description":"简短问题标题"},"symptom":{"type":"string","description":"详细问题现象"},"steps":{"type":"array","items":{"type":"string"},"description":"实际执行的操作/复现步骤"},"confirmed_causes":{"type":"array","items":{"type":"string"},"description":"有明确日志/返回实证的已确认原因"},"suspected_causes":{"type":"array","items":{"type":"string"},"description":"尚未完全证实的推测性原因"},"involved_permissions":{"type":"array","items":{"type":"string"},"description":"可能涉及的系统权限列表"},"impact_scope":{"type":"string","description":"受影响的功能与范围"},"suggested_fix":{"type":"string","description":"面向用户或 APP 作者的建议修复方案"},"observed_errors":{"type":"string","description":"本次实际观测到的真实报错原文（严禁编造）"}},"required":["title","symptom","suggested_fix"]}"""
    )

    val BUILTIN_UI_TOOLS: List<AiToolDefinition> = listOf(
        AiToolDefinition(
            name = "ui_get_screen_info",
            description = "获取本 App 当前所在页面路由、活跃弹窗状态以及所有可直达页面标识（原生接口，不使用截图）。",
            categoryId = "ui",
            inputSchemaJson = """{"type":"object","properties":{}}"""
        ),
        AiToolDefinition(
            name = "ui_inspect_screen",
            description = "读取本 App 当前屏幕的实时原生 Compose 组件语义树（返回每个按钮、开关、输入框、滑块、列表项的 node_id、文本、状态与可执行动作；严禁使用截图）。",
            categoryId = "ui",
            inputSchemaJson = """{"type":"object","properties":{"filter":{"type":"string","description":"可选关键字过滤，缩小节点范围"},"only_interactive":{"type":"boolean","description":"是否仅返回可交互控件（默认 false）"},"max_nodes":{"type":"integer","description":"最多返回节点数（20-260，默认 120）"}}}"""
        ),
        AiToolDefinition(
            name = "ui_navigate",
            description = "直接切换到本 App 内部的指定 Tab 或二级页面（如 dashboard/download/servers/files/terminal/settings/more/appearance/network/backup/automation/worlds/ftp/web_admin/diagnostics/crashes/keep_alive/mcp/players/properties/plugins/env_manager/ai_agent）。注意：这会真实切走用户当前的聊天界面！严禁仅为了「顺便看一下列表或状态」调用本工具（此类信息一律查后端工具）；仅当用户明确要求打开某页面或后端无对应工具时才使用，操作完如有必要应切回 ai_agent。",
            categoryId = "ui",
            inputSchemaJson = """{"type":"object","properties":{"target":{"type":"string","description":"目标页面标识"},"arg":{"type":"string","description":"可选页面参数（如 env_manager 的子页索引 0/1/2）"}},"required":["target"]}"""
        ),
        AiToolDefinition(
            name = "ui_click",
            description = "原生点击（或长按）本 App 当前界面中的按钮、开关、标签页或卡片（支持通过 node_id 或文本定位）。若涉及删除/卸载/重置等破坏性按钮，请务必填写 target_label 以便安全网关弹窗确认。",
            categoryId = "ui",
            inputSchemaJson = """{"type":"object","properties":{"node_id":{"type":"integer","description":"来自 ui_inspect_screen 的节点 ID"},"text":{"type":"string","description":"目标按钮文本或描述（可替代 node_id）"},"target_label":{"type":"string","description":"目标控件可读名称，用于安全风险审计"},"long_click":{"type":"boolean","description":"是否执行长按（默认 false）"}}}"""
        ),
        AiToolDefinition(
            name = "ui_input_text",
            description = "向本 App 当前界面中的原生输入框写入文本（直接调用 Compose SetText，不依赖软键盘输入法）。",
            categoryId = "ui",
            inputSchemaJson = """{"type":"object","properties":{"node_id":{"type":"integer","description":"输入框节点 ID"},"label":{"type":"string","description":"输入框标签文本"},"text":{"type":"string","description":"要写入的文本内容"},"append":{"type":"boolean","description":"是否追加而非覆盖（默认 false）"}},"required":["text"]}"""
        ),
        AiToolDefinition(
            name = "ui_scroll",
            description = "原生滚动本 App 当前界面中的列表或滚动容器（支持 up/down/left/right 或滚动至指定索引）。",
            categoryId = "ui",
            inputSchemaJson = """{"type":"object","properties":{"node_id":{"type":"integer","description":"可选滚动容器节点 ID（留空自动选主滚动容器）"},"direction":{"type":"string","description":"滚动方向：down / up / left / right（默认 down）"},"distance":{"type":"number","description":"滚动距离像素（默认 650）"},"to_index":{"type":"integer","description":"可选：直接滚动到 Lazy 列表的第 N 项"}}}"""
        ),
        AiToolDefinition(
            name = "ui_set_value",
            description = "调节本 App 原生滑块数值（action=progress），或展开/折叠卡片（expand/collapse）、关闭顶层弹窗（dismiss）。",
            categoryId = "ui",
            inputSchemaJson = """{"type":"object","properties":{"action":{"type":"string","description":"操作类型：progress / expand / collapse / dismiss"},"node_id":{"type":"integer","description":"目标节点 ID"},"label":{"type":"string","description":"目标节点文本"},"value":{"type":"number","description":"滑块目标数值（action=progress 时必填）"}},"required":["action"]}"""
        ),
        AiToolDefinition(
            name = "ui_go_back",
            description = "在 App 内执行返回上一级（关闭弹窗或退回上一页）。",
            categoryId = "ui",
            inputSchemaJson = """{"type":"object","properties":{}}"""
        )
    )

    val CORE_TOOLS: Set<String> = setOf(
        "get_server_status", "list_servers", "select_server",
        "start_server", "stop_server", "restart_server", "wait_for_server",
        "send_command", "get_console_logs",
        "get_server_properties", "set_server_properties",
        "list_files", "read_file", "write_file", "edit_file", "search_files",
        "run_diagnostics", "get_crash_insight",
        "get_job", "list_jobs"
    )

    fun loadToolGroupDefinition(availableGroups: List<Pair<String, String>>): AiToolDefinition {
        val groupHint = availableGroups.joinToString("; ") { "${it.first}(${it.second})" }
        val schema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("groups", buildJsonObject {
                    put("type", "array")
                    put("items", buildJsonObject { put("type", "string") })
                    put("description", "要展开的工具分组 ID 列表，可选：$groupHint")
                })
            })
            put("required", buildJsonArray { add(JsonPrimitive("groups")) })
        }
        return AiToolDefinition(
            name = META_LOAD_TOOL_GROUP,
            description = "按需展开更多软件功能工具组（调用后这些工具会立即在下一步可用）。可用分组：$groupHint",
            categoryId = "meta",
            inputSchemaJson = schema.toString()
        )
    }

    fun availableGroups(allTools: List<AiToolDefinition>, pack: AiToolPack): List<Pair<String, String>> {
        if (pack.groups.isNotEmpty()) {
            return pack.groups.map { it.id to it.title }
        }
        val labels = mapOf(
            "server" to "服务器管理与创建导入",
            "console" to "控制台与 Shell 命令",
            "properties" to "服务端配置",
            "players" to "玩家管理",
            "files" to "高级文件与压缩包操作",
            "mods_plugins" to "模组与插件管理",
            "worlds_backups" to "世界、区块优化与快照备份",
            "bds" to "官方 BDS 专项",
            "runtime" to "Java/PHP/PRoot 运行环境与镜像源",
            "diagnostics" to "崩溃报告与网络诊断",
            "network_automation" to "内网穿透、FTP、Web 面板与自动化任务",
            "config_jobs" to "应用配置与轮询等待"
        )
        return allTools.map { it.categoryId }.distinct().map { id -> id to (labels[id] ?: id) }
    }

    fun selectActiveTools(
        allLocalTools: List<AiToolDefinition>,
        remoteTools: List<AiToolDefinition>,
        loadedGroups: Set<String>,
        settings: AiAgentSettings,
        pack: AiToolPack
    ): List<AiToolDefinition> {
        val extras = buildList {
            add(BUILTIN_DIAGNOSTIC_TOOL)
            if (settings.webSearchEnabled) addAll(BUILTIN_WEB_TOOLS)
        }
        if (settings.operationMode == AiOperationMode.UiOnly) {
            return BUILTIN_UI_TOOLS + extras
        }

        val backendTools = selectBackendTools(
            allLocalTools = allLocalTools,
            remoteTools = remoteTools,
            loadedGroups = loadedGroups,
            mode = settings.toolLoadMode,
            pack = pack
        )
        return when (settings.operationMode) {
            AiOperationMode.ToolsOnly -> backendTools + extras
            AiOperationMode.ToolsFirstUiFallback -> backendTools + BUILTIN_UI_TOOLS + extras
            AiOperationMode.UiOnly -> BUILTIN_UI_TOOLS + extras
        }
    }

    fun selectActiveTools(
        allLocalTools: List<AiToolDefinition>,
        remoteTools: List<AiToolDefinition>,
        loadedGroups: Set<String>,
        mode: AiToolLoadMode,
        pack: AiToolPack
    ): List<AiToolDefinition> = selectBackendTools(allLocalTools, remoteTools, loadedGroups, mode, pack)

    private fun selectBackendTools(
        allLocalTools: List<AiToolDefinition>,
        remoteTools: List<AiToolDefinition>,
        loadedGroups: Set<String>,
        mode: AiToolLoadMode,
        pack: AiToolPack
    ): List<AiToolDefinition> {
        if (mode == AiToolLoadMode.AllTools) {
            return allLocalTools + remoteTools
        }
        val groupMap = pack.groups.associateBy { it.id }
        val extraToolNames = mutableSetOf<String>()
        loadedGroups.forEach { gid ->
            groupMap[gid]?.tools?.let { extraToolNames.addAll(it) }
        }
        val selectedLocal = allLocalTools.filter { tool ->
            tool.name in CORE_TOOLS || tool.categoryId in loadedGroups || tool.name in extraToolNames
        }
        val groupsMeta = availableGroups(allLocalTools, pack)
        val unloaded = groupsMeta.filterNot { it.first in loadedGroups }
        return buildList {
            addAll(selectedLocal)
            if (unloaded.isNotEmpty()) {
                add(loadToolGroupDefinition(unloaded))
            }
            addAll(remoteTools)
        }
    }

    fun handleLoadToolGroup(
        argumentsJson: String,
        allLocalTools: List<AiToolDefinition>,
        pack: AiToolPack,
        currentLoaded: Set<String>
    ): Pair<Set<String>, AiToolResult> {
        val parsed = runCatching { json.parseToJsonElement(argumentsJson) as? JsonObject }.getOrNull()
        val rawElem = parsed?.get("groups") ?: parsed?.get("group") ?: parsed?.get("group_id")
        val requested = when (rawElem) {
            is JsonArray -> rawElem.mapNotNull { (it as? JsonPrimitive)?.content?.trim() }.filter { it.isNotEmpty() }
            is JsonPrimitive -> rawElem.content.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }
            else -> emptyList()
        }
        val validIds = availableGroups(allLocalTools, pack).map { it.first }.toSet()
        val matched = requested.filter { it in validIds }
        if (matched.isEmpty()) {
            return currentLoaded to AiToolResult(
                "未匹配到有效工具组。可用分组 ID：${validIds.joinToString(", ")}",
                isError = true
            )
        }
        val next = currentLoaded + matched
        val newlyTools = allLocalTools
            .filter { it.categoryId in matched && it.name !in CORE_TOOLS }
            .map { it.name }
        val msg = "已展开工具组 [${matched.joinToString(", ")}]，新增可用工具（${newlyTools.size} 个）：${newlyTools.joinToString(", ")}。现在可以直接调用它们。"
        return next to AiToolResult(msg)
    }

    fun displayNameFor(toolName: String, pack: AiToolPack): String {
        if (toolName == META_LOAD_TOOL_GROUP) return "按需加载工具组"
        pack.toolLabels[toolName]?.takeIf { it.isNotBlank() }?.let { return it }
        return DEFAULT_ZH_LABELS[toolName] ?: toolName
    }

    private val DEFAULT_ZH_LABELS = mapOf(
        "get_server_status" to "查询服务器状态",
        "list_servers" to "列出已安装服务器",
        "select_server" to "切换活动服务器",
        "create_server" to "下载创建新服务器",
        "delete_server" to "删除服务器实例",
        "start_server" to "启动服务器",
        "stop_server" to "停止服务器",
        "restart_server" to "重启服务器",
        "import_server" to "导入服务器压缩包",
        "send_command" to "发送控制台命令",
        "get_console_logs" to "读取控制台日志",
        "run_shell_command" to "执行 Shell 命令",
        "get_server_properties" to "读取服务端配置",
        "set_server_properties" to "修改服务端配置",
        "list_players" to "查询玩家与名单",
        "manage_player" to "执行玩家管理",
        "list_files" to "浏览服务器目录",
        "read_file" to "读取文本文件",
        "write_file" to "写入服务器文件",
        "edit_file" to "局部修改服务器文件",
        "delete_file" to "删除文件或目录",
        "rename_file" to "重命名/移动文件",
        "make_dir" to "创建目录",
        "upload_file" to "上传二进制文件",
        "extract_archive" to "解压压缩包",
        "search_files" to "搜索文件内容",
        "file_hash" to "计算文件校验摘要",
        "list_plugins" to "列出已装插件",
        "search_plugins" to "搜索服务端插件",
        "install_plugin" to "下载安装插件",
        "toggle_plugin" to "启停插件",
        "delete_plugin" to "删除插件",
        "list_mods" to "列出已装模组",
        "search_mods" to "搜索 Modrinth 模组",
        "install_mod" to "安装 Modrinth 模组",
        "toggle_mod" to "启停模组",
        "delete_mod" to "删除模组",
        "update_addons" to "检查或更新模组/插件",
        "list_worlds" to "列出世界存档",
        "switch_world" to "切换当前世界",
        "create_world" to "新建世界存档",
        "delete_world" to "删除/重置世界",
        "optimize_chunks" to "优化世界区块",
        "list_snapshots" to "列出内部快照",
        "create_snapshot" to "创建世界快照",
        "restore_snapshot" to "还原世界快照",
        "delete_snapshot" to "删除内部快照",
        "backup_server" to "创建外部备份",
        "sync_webdav_backup" to "同步备份至 WebDAV 云端",
        "get_bds_status" to "查询 BDS 运行环境",
        "init_bds_environment" to "初始化 BDS 环境",
        "list_bds_addons" to "扫描 BDS 附加包",
        "toggle_bds_addon" to "启停 BDS 附加包",
        "list_bds_versions" to "查询 BDS 可用版本",
        "update_bds_core" to "安全更换 BDS 核心",
        "get_runtime_info" to "查看运行环境总览",
        "select_java" to "切换默认 Java 运行时",
        "install_java" to "安装 Java 运行时",
        "remove_java" to "卸载 Java 运行时",
        "reinstall_java" to "重装 Java 运行时",
        "delete_proot_container" to "删除 PRoot 容器",
        "install_php" to "安装 PHP 运行时",
        "remove_php" to "卸载 PHP 运行时",
        "install_dependencies" to "安装运行依赖",
        "remove_dependencies" to "卸载运行依赖",
        "install_apt_package" to "安装 APT 软件包",
        "repair_runtime" to "修复运行环境",
        "check_command" to "检查命令可用性",
        "set_download_mirror" to "切换下载镜像源",
        "set_apt_mirror" to "切换 APT 软件源",
        "run_diagnostics" to "执行环境全面体检",
        "get_crash_insight" to "分析崩溃根因",
        "list_crash_reports" to "列出崩溃报告",
        "read_crash_report" to "读取崩溃报告",
        "get_app_log" to "读取应用日志",
        "clear_app_log" to "清空应用日志",
        "get_last_run_log" to "读取上次启动日志",
        "get_device_info" to "获取设备信息",
        "check_port" to "探测端口连通性",
        "http_probe" to "发起 HTTP 探测",
        "get_tunnel_status" to "查询内网穿透状态",
        "control_tunnel" to "启停内网穿透",
        "get_ftp_status" to "查询 FTP 状态",
        "control_ftp" to "启停 FTP 服务",
        "control_web_admin" to "管理 Web 面板",
        "list_automation_tasks" to "列出自动化任务",
        "run_automation_task" to "立即执行自动化任务",
        "toggle_automation_task" to "启停自动化任务",
        "create_automation_task" to "创建自动化任务",
        "update_automation_task" to "修改自动化任务",
        "delete_automation_task" to "删除自动化任务",
        "get_config" to "读取应用配置",
        "set_config" to "修改应用配置",
        "list_core_versions" to "查询核心可用版本",
        "wait_for_server" to "等待服务器状态",
        "wait_for_log" to "等待日志关键字",
        "get_job" to "查询后台任务进度",
        "list_jobs" to "列出后台任务",
        "web_search" to "联网搜索网页",
        "web_fetch" to "抓取网页正文",
        "generate_diagnostic_report" to "生成问题反馈报告",
        "ui_get_screen_info" to "读取当前页面路由",
        "ui_inspect_screen" to "读取原生界面组件树",
        "ui_navigate" to "切换应用内页面",
        "ui_click" to "点击原生界面组件",
        "ui_input_text" to "向原生输入框写入文本",
        "ui_scroll" to "滚动界面列表",
        "ui_set_value" to "调节滑块或面板状态",
        "ui_go_back" to "界面返回上一级"
    )
}

/**
 * 轻量级远端 MCP Client（Streamable HTTP JSON-RPC 2.0），用于联网挂载外部工具服务器。
 */
internal object RemoteMcpClient {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    data class RemoteToolRef(
        val server: AiRemoteMcpServer,
        val token: String,
        val originalToolName: String,
        val exposedDefinition: AiToolDefinition,
        val readOnlyHint: Boolean = false
    )

    internal fun sanitizeExposedToolName(
        safeSrvId: String,
        origName: String,
        usedNames: MutableSet<String>
    ): String {
        val prefix = "mcp_${safeSrvId}__"
        val maxOrigLen = (64 - prefix.length).coerceAtLeast(8)
        val cleanedOrig = origName
            .map { ch -> if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9' || ch == '_' || ch == '-') ch else '_' }
            .joinToString("")
            .replace(Regex("_+"), "_")
            .trim('_')
            .ifEmpty { "tool" }
        var candidate = prefix + cleanedOrig.take(maxOrigLen)
        if (cleanedOrig.length > maxOrigLen || candidate in usedNames || cleanedOrig != origName) {
            val hash = Integer.toHexString(origName.hashCode()).padStart(8, '0').takeLast(6)
            val baseLimit = (64 - prefix.length - 7).coerceAtLeast(4)
            candidate = "${prefix}${cleanedOrig.take(baseLimit)}_$hash"
            var seq = 2
            while (candidate in usedNames) {
                val suffix = "_${hash}_$seq"
                val lim = (64 - prefix.length - suffix.length).coerceAtLeast(2)
                candidate = "${prefix}${cleanedOrig.take(lim)}$suffix"
                seq++
            }
        }
        usedNames.add(candidate)
        return candidate
    }

    internal fun parseReadOnlyHint(toolObj: JsonObject): Boolean {
        val annotations = toolObj["annotations"] as? JsonObject ?: return false
        val readOnly = annotations["readOnlyHint"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() == true
        val destructive = annotations["destructiveHint"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() == true
        return readOnly && !destructive
    }

    suspend fun discoverTools(
        servers: List<AiRemoteMcpServer>,
        tokens: Map<String, String>,
        bridge: AiHostBridge
    ): List<RemoteToolRef> = withContext(Dispatchers.IO) {
        val out = mutableListOf<RemoteToolRef>()
        val usedExposedNames = LinkedHashSet<String>()
        for (srv in servers.filter { it.enabled && it.url.isNotBlank() }) {
            val token = tokens[srv.id].orEmpty()
            runCatching {
                val payload = """{"jsonrpc":"2.0","id":1,"method":"tools/list","params":{}}"""
                val resp = postJsonRpc(srv.url, token, payload, bridge)
                val toolsArr = resp["result"]?.jsonObject?.get("tools")?.jsonArray ?: return@runCatching
                val safeSrvId = srv.id.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' || it == '-' }
                    .take(16).ifEmpty { "ext" }
                for (elem in toolsArr) {
                    val obj = elem.jsonObject
                    val origName = obj["name"]?.jsonPrimitive?.content ?: continue
                    val desc = obj["description"]?.jsonPrimitive?.content.orEmpty()
                    val schema = obj["inputSchema"]?.toString() ?: """{"type":"object","properties":{}}"""
                    val exposedName = sanitizeExposedToolName(safeSrvId, origName, usedExposedNames)
                    val readOnlyHint = parseReadOnlyHint(obj)
                    out += RemoteToolRef(
                        server = srv,
                        token = token,
                        originalToolName = origName,
                        exposedDefinition = AiToolDefinition(
                            name = exposedName,
                            description = "[远端 MCP:${srv.name}] $desc",
                            categoryId = "remote_mcp",
                            inputSchemaJson = schema
                        ),
                        readOnlyHint = readOnlyHint
                    )
                }
            }.onFailure { e ->
                bridge.logDebug("RemoteMcpClient", "discover '${srv.name}' failed: ${e.message}")
            }
        }
        out
    }

    suspend fun callTool(
        ref: RemoteToolRef,
        argumentsJson: String,
        bridge: AiHostBridge
    ): AiToolResult = withContext(Dispatchers.IO) {
        runCatching {
            val argsObj = runCatching {
                if (argumentsJson.isBlank()) buildJsonObject {}
                else (json.parseToJsonElement(argumentsJson) as? JsonObject) ?: buildJsonObject {}
            }.getOrElse { buildJsonObject {} }
            val req = buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", 2)
                put("method", "tools/call")
                put("params", buildJsonObject {
                    put("name", ref.originalToolName)
                    put("arguments", argsObj)
                })
            }
            val resp = postJsonRpc(ref.server.url, ref.token, req.toString(), bridge)
            resp["error"]?.jsonObject?.let { err ->
                return@runCatching AiToolResult("Remote MCP error: ${err["message"]?.jsonPrimitive?.content ?: err}", isError = true)
            }
            val resObj = resp["result"]?.jsonObject
                ?: return@runCatching AiToolResult("Empty response from remote MCP", isError = true)
            val isErr = resObj["isError"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() == true
            val contentText = resObj["content"]?.jsonArray
                ?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }
                ?.joinToString("\n")
                .orEmpty()
                .ifBlank { resObj.toString() }
            AiToolResult(contentText, isError = isErr)
        }.getOrElse { e ->
            AiToolResult("Remote MCP call failed: ${e.message ?: e.javaClass.simpleName}", isError = true)
        }
    }

    private fun postJsonRpc(
        url: String,
        bearerToken: String,
        body: String,
        bridge: AiHostBridge
    ): JsonObject {
        val conn = bridge.openHttpConnection(url)
        conn.requestMethod = "POST"
        conn.connectTimeout = 12_000
        conn.readTimeout = 45_000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        conn.setRequestProperty("Accept", "application/json, text/event-stream")
        if (bearerToken.isNotBlank()) {
            conn.setRequestProperty("Authorization", "Bearer $bearerToken")
        }
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
        val raw = stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            out.toString("UTF-8")
        }
        conn.disconnect()
        if (code !in 200..299) {
            throw IllegalStateException("HTTP $code: ${raw.take(300)}")
        }
        val jsonText = if (raw.trimStart().startsWith("data:") || raw.contains("\ndata:")) {
            raw.lineSequence()
                .filter { it.startsWith("data:") }
                .map { it.removePrefix("data:").trim() }
                .lastOrNull { it.startsWith("{") }
                ?: raw
        } else {
            raw
        }
        return json.parseToJsonElement(jsonText).jsonObject
    }
}
