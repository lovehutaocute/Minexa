package com.mineserve.ai.runtime

import com.mineserve.ai.api.AiHostBridge
import com.mineserve.ai.api.AiPermissionMode
import com.mineserve.ai.api.AiToolRiskLevel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 客户端硬拦截安全权限网关。
 *
 * 关键安全原则：
 * 1. 模型（LLM）传来的 `confirm=true` 一律先剥离忽略，防止模型自行绕过人工确认；
 * 2. 经网关评估需要用户确认时，暂停循环弹出审批卡片；用户点击「允许」后才由网关注入 `confirm=true`；
 * 3. 永久删除类与强杀进程类操作禁止「本次会话信任」，每次必须单独确认。
 */
internal object ToolPermissionGate {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    data class Assessment(
        val riskLevel: AiToolRiskLevel,
        val riskReason: String,
        val needsApproval: Boolean,
        val allowSessionTrust: Boolean,
        val sanitizedArgumentsJson: String,
        val approvedArgumentsJson: String,
        val argumentsSummary: String
    )

    private val READ_ONLY_TOOLS = setOf(
        "load_tool_group",
        "web_search", "web_fetch",
        "ui_get_screen_info", "ui_inspect_screen",
        "generate_diagnostic_report",
        "get_server_status", "list_servers", "get_console_logs",
        "get_server_properties", "list_players",
        "list_files", "read_file", "search_files", "file_hash",
        "list_plugins", "list_mods", "search_mods",
        "list_worlds", "list_snapshots",
        "get_bds_status", "list_bds_addons", "list_bds_versions",
        "get_runtime_info", "check_command",
        "run_diagnostics", "get_crash_insight", "list_crash_reports", "read_crash_report",
        "get_app_log", "get_last_run_log", "get_device_info", "check_port", "http_probe",
        "get_tunnel_status", "get_ftp_status", "list_automation_tasks",
        "get_config", "list_core_versions", "wait_for_server", "wait_for_log", "get_job", "list_jobs"
    )

    private val DESTRUCTIVE_UI_KEYWORDS = listOf(
        "删除", "卸载", "清空", "格式化", "强制停止", "强杀", "还原", "恢复出厂",
        "重置", "覆盖", "清除全部", "移除容器", "delete", "uninstall", "wipe", "force stop", "format", "restore"
    )

    /** 永久破坏/不可逆操作：任何模式下都必须逐次确认，不允许「本次会话免确认」。 */
    private val PERMANENT_DESTRUCTIVE_TOOLS = setOf(
        "delete_server", "delete_file", "delete_plugin", "delete_mod",
        "delete_world", "delete_snapshot", "delete_automation_task",
        "remove_java", "remove_php", "delete_proot_container", "remove_dependencies"
    )

    private val SENSITIVE_ARG_KEYS = setOf("password", "token", "secret", "api_key", "apikey", "authorization")
    private val VALUE_REDACT_RULES: List<Pair<Regex, String>> = listOf(
        Regex("""\bsk-ant-[A-Za-z0-9_\-]{12,}\b""") to "[REDACTED_KEY]",
        Regex("""\bsk-[A-Za-z0-9_\-]{12,}\b""") to "[REDACTED_KEY]",
        Regex("""\bAIza[A-Za-z0-9_\-]{20,}\b""") to "[REDACTED_KEY]",
        Regex("""\btvly-[A-Za-z0-9_\-]{12,}\b""") to "[REDACTED_KEY]",
        Regex("""(?i)(Bearer\s+)[A-Za-z0-9._\-+/=]{8,}""") to "$1[REDACTED]",
        Regex("""(?i)\b(password|passwd|pwd|secret|api_key|apikey|token)\s*([:=])\s*([^\s,"'\]}]+)""") to "$1$2[REDACTED]",
        Regex("""\b[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}\b""") to "[REDACTED_EMAIL]",
        Regex("""(?<!\d)1[3-9]\d{9}(?!\d)""") to "[REDACTED_PHONE]"
    )

    private fun redactValue(raw: String): String {
        var text = raw
        for ((re, rep) in VALUE_REDACT_RULES) {
            text = re.replace(text, rep)
        }
        return text
    }

    fun assess(
        toolName: String,
        rawArgumentsJson: String,
        permissionMode: AiPermissionMode,
        trustedTools: Set<String>,
        bridge: AiHostBridge
    ): Assessment {
        val parsed = runCatching {
            if (rawArgumentsJson.isBlank()) buildJsonObject {}
            else (json.parseToJsonElement(rawArgumentsJson) as? JsonObject) ?: buildJsonObject {}
        }.getOrElse { buildJsonObject {} }

        // 先剥离模型私自传入的 confirm 字段
        val withoutConfirm = buildJsonObject {
            parsed.forEach { (k, v) -> if (k != "confirm") put(k, v) }
        }
        val withConfirm = buildJsonObject {
            withoutConfirm.forEach { (k, v) -> put(k, v) }
            if (needsConfirmParam(toolName, withoutConfirm)) {
                put("confirm", JsonPrimitive(true))
            }
        }

        val (level, reason, allowTrust) = classify(toolName, withoutConfirm, bridge)
        val summary = formatSummary(toolName, withoutConfirm)

        val needsApproval = when {
            permissionMode == AiPermissionMode.FullTrust -> false
            level == AiToolRiskLevel.ReadOnly -> false
            level == AiToolRiskLevel.SafeWrite -> permissionMode == AiPermissionMode.Strict &&
                !(allowTrust && toolName in trustedTools)
            else -> !(allowTrust && toolName in trustedTools)
        }

        return Assessment(
            riskLevel = level,
            riskReason = reason,
            needsApproval = needsApproval,
            allowSessionTrust = allowTrust,
            sanitizedArgumentsJson = withoutConfirm.toString(),
            approvedArgumentsJson = withConfirm.toString(),
            argumentsSummary = summary
        )
    }

    private fun classify(
        toolName: String,
        args: JsonObject,
        bridge: AiHostBridge
    ): Triple<AiToolRiskLevel, String, Boolean> {
        if (toolName in READ_ONLY_TOOLS) {
            return Triple(AiToolRiskLevel.ReadOnly, "只读查询操作", true)
        }
        if (toolName.startsWith("mcp_")) {
            // 远端 MCP 工具无法预知副作用，默认按高危/外部变更处理（可本次会话信任）
            val lower = toolName.lowercase()
            val looksReadOnly = listOf("get_", "list_", "search_", "read_", "query_", "fetch_", "describe_")
                .any { lower.contains(it) }
            return if (looksReadOnly) {
                Triple(AiToolRiskLevel.ReadOnly, "远端 MCP 只读查询", true)
            } else {
                Triple(AiToolRiskLevel.Dangerous, "外部 MCP 工具调用，可能产生远端变更", true)
            }
        }
        if (toolName in PERMANENT_DESTRUCTIVE_TOOLS) {
            return Triple(AiToolRiskLevel.Dangerous, "永久删除/卸载操作，数据不可直接恢复", false)
        }

        return when (toolName) {
            "stop_server" -> {
                val force = args["force"]?.jsonPrimitive?.booleanOrNull == true
                if (force) Triple(AiToolRiskLevel.Dangerous, "强制终止服务端进程，可能导致世界未落盘损坏", false)
                else Triple(AiToolRiskLevel.Dangerous, "停止正在运行的 Minecraft 服务器，在线玩家将断开连接", true)
            }
            "restart_server" ->
                Triple(AiToolRiskLevel.Dangerous, "重启 Minecraft 服务器，在线玩家将暂时掉线", true)
            "write_file", "upload_file" -> {
                val path = args["path"]?.jsonPrimitive?.content.orEmpty()
                val server = args["server"]?.jsonPrimitive?.content
                val exists = path.isNotBlank() && bridge.serverFileExists(path, server)
                if (exists) Triple(AiToolRiskLevel.Dangerous, "将覆盖服务器中已存在的文件：$path", true)
                else Triple(AiToolRiskLevel.SafeWrite, "在服务器目录创建新文件：$path", true)
            }
            "edit_file" -> {
                val path = args["path"]?.jsonPrimitive?.content.orEmpty()
                Triple(AiToolRiskLevel.SafeWrite, "局部修改服务器文本文件：$path", true)
            }
            "extract_archive" ->
                Triple(AiToolRiskLevel.Dangerous, "解压压缩包到服务器目录，可能覆盖现有文件", true)
            "restore_snapshot" ->
                Triple(AiToolRiskLevel.Dangerous, "用历史快照覆盖当前世界目录（运行中会先停服）", false)
            "optimize_chunks" -> {
                val dryRun = args["dry_run"]?.jsonPrimitive?.booleanOrNull ?: true
                if (dryRun) Triple(AiToolRiskLevel.ReadOnly, "区块优化预演扫描（不修改文件）", true)
                else Triple(AiToolRiskLevel.Dangerous, "将永久裁剪低活跃区块并重写 .mca 区域文件", false)
            }
            "update_bds_core" ->
                Triple(AiToolRiskLevel.Dangerous, "更换官方 BDS 核心版本（会自动先备份用户数据）", false)
            "run_shell_command" ->
                Triple(AiToolRiskLevel.Dangerous, "在运行环境内执行任意 Shell 命令", true)
            "control_tunnel" -> {
                val act = args["action"]?.jsonPrimitive?.content?.lowercase()
                if (act == "stop") Triple(AiToolRiskLevel.Dangerous, "停止内网穿透通道，外部玩家将无法通过公网连接", true)
                else Triple(AiToolRiskLevel.SafeWrite, "启动内网穿透通道", true)
            }
            "control_ftp" -> {
                val act = args["action"]?.jsonPrimitive?.content?.lowercase()
                if (act == "stop") Triple(AiToolRiskLevel.Dangerous, "停止 FTP 文件服务", true)
                else Triple(AiToolRiskLevel.SafeWrite, "启动 FTP 文件服务", true)
            }
            "reinstall_java", "repair_runtime" ->
                Triple(AiToolRiskLevel.Dangerous, "重装或修改本地运行时环境文件", true)
            "clear_app_log" ->
                Triple(AiToolRiskLevel.Dangerous, "清空应用运行日志", true)
            "manage_player" -> {
                val act = args["action"]?.jsonPrimitive?.content?.lowercase().orEmpty()
                if (act in setOf("ban", "tempban", "kick", "op", "deop")) {
                    Triple(AiToolRiskLevel.Dangerous, "玩家权限/处罚操作：$act", true)
                } else {
                    Triple(AiToolRiskLevel.SafeWrite, "玩家管理操作：$act", true)
                }
            }
            "ui_click" -> {
                val label = listOfNotNull(
                    args["target_label"]?.jsonPrimitive?.content,
                    args["text"]?.jsonPrimitive?.content
                ).joinToString(" ").lowercase()
                if (DESTRUCTIVE_UI_KEYWORDS.any { label.contains(it) }) {
                    Triple(AiToolRiskLevel.Dangerous, "界面点击涉及破坏性/高危按钮：$label", false)
                } else {
                    Triple(AiToolRiskLevel.SafeWrite, "点击应用内界面组件", true)
                }
            }
            "ui_navigate", "ui_scroll", "ui_go_back", "ui_input_text", "ui_set_value" ->
                Triple(AiToolRiskLevel.SafeWrite, "操作应用内原生界面组件", true)
            else -> Triple(AiToolRiskLevel.SafeWrite, "修改服务器/应用状态或配置", true)
        }
    }

    private fun needsConfirmParam(toolName: String, args: JsonObject): Boolean = when (toolName) {
        in PERMANENT_DESTRUCTIVE_TOOLS -> true
        "restore_snapshot", "update_bds_core" -> true
        "stop_server" -> args["force"]?.jsonPrimitive?.booleanOrNull == true
        "optimize_chunks" -> args["dry_run"]?.jsonPrimitive?.booleanOrNull == false
        "ui_click" -> {
            val label = listOfNotNull(
                args["target_label"]?.jsonPrimitive?.content,
                args["text"]?.jsonPrimitive?.content
            ).joinToString(" ").lowercase()
            DESTRUCTIVE_UI_KEYWORDS.any { label.contains(it) }
        }
        else -> false
    }

    fun formatSummary(toolName: String, args: JsonObject): String {
        if (args.isEmpty()) return "（无参数）"
        return args.entries.joinToString(" · ") { (k, v) ->
            val raw = when (v) {
                is JsonPrimitive -> if (v.isString) v.content else v.toString()
                else -> v.toString()
            }
            val safe = if (SENSITIVE_ARG_KEYS.any { k.lowercase().contains(it) }) {
                "******"
            } else if (k == "content" || k == "content_base64") {
                "<${raw.length} chars>"
            } else if ((k == "old_text" || k == "new_text" || k == "edits") && raw.length > 90) {
                "<${raw.length} chars>"
            } else {
                val redacted = redactValue(raw).replace('\n', ' ')
                redacted.take(90) + if (redacted.length > 90) "…" else ""
            }
            "$k=$safe"
        }
    }
}
