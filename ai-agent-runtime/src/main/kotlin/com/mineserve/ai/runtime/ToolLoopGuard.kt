package com.mineserve.ai.runtime

import com.mineserve.ai.api.AiToolResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale

/**
 * 单轮 Agent 工具调用防死循环与空转熔断器。
 *
 * 针对真实场景中模型易陷入的典型退化循环提供硬保护：
 * 1. 对同一 `web_fetch` URL 连续使用不同 `search` 关键词枚举试探且持续未命中（例如逐个猜 `11.5.0.0.1170..1208`）；
 * 2. 对同一 URL 在单轮内反复抓取超过上限；
 * 3. 对非轮询类工具以完全相同参数重复调用 ≥ 3 次；
 * 4. 对 `send_command` 连续盲猜无效命令/gamerule 名称或重复从控制台执行仅限玩家命令触发熔断。
 */
internal class ToolLoopGuard {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val webFetchMissByUrl = HashMap<String, Int>()
    private val webFetchMissByBasePath = HashMap<String, Int>()
    private val webFetchTotalByUrl = HashMap<String, Int>()
    private val exactCallCounts = HashMap<String, Int>()
    private var sendCommandSyntaxErrorStreak = 0
    private var sendCommandGameruleErrorCount = 0
    private var sendCommandPlayerOnlyErrorCount = 0

    /**
     * 在执行工具前检查是否触发熔断；若需拦截，返回明确的错误结果（`isError=true`），否则返回 null。
     */
    fun checkBeforeCall(toolName: String, argumentsJson: String): AiToolResult? {
        val parsed = parseObj(argumentsJson)

        if (toolName == ToolRouter.TOOL_WEB_FETCH) {
            val normUrl = normalizeUrl(str(parsed, "url"))
            val basePath = normalizeBasePath(normUrl)
            val searchKey = str(parsed, "search")
            if (normUrl.isNotEmpty()) {
                val missCount = webFetchMissByUrl[normUrl] ?: 0
                val baseMissCount = webFetchMissByBasePath[basePath] ?: 0
                if (searchKey.isNotEmpty() && (
                        missCount >= MAX_WEB_FETCH_SEARCH_MISSES_PER_URL ||
                            baseMissCount >= MAX_WEB_FETCH_SEARCH_MISSES_PER_BASE_PATH
                        )
                ) {
                    return AiToolResult(
                        "已触发防死循环熔断：本轮已对同一目标页面多次 search 关键词均未命中（$normUrl）。" +
                            "该文档内容已经固定，严禁继续枚举猜测版本号或微调查询参数重试！请立即停止抓取此地址，" +
                            "改用原生工具（如 search_plugins / search_mods / install_plugin）或其他渠道，或直接基于已有结果继续。",
                        isError = true
                    )
                }
                val totalCount = webFetchTotalByUrl[normUrl] ?: 0
                if (totalCount >= MAX_WEB_FETCH_CALLS_PER_URL) {
                    return AiToolResult(
                        "已触发防死循环熔断：本轮已对同一 URL 反复抓取 $totalCount 次（$normUrl），达到单轮上限。" +
                            "请勿继续抓取该页面，改用其他原生工具或直接整理已有信息推进任务。",
                        isError = true
                    )
                }
            }
        }

        if (toolName == TOOL_SEND_COMMAND) {
            val cmdLower = extractConsoleCommandsLower(parsed, argumentsJson)
            if (cmdLower.contains("gamerule") && sendCommandGameruleErrorCount >= MAX_GAMERULE_SYNTAX_ERRORS) {
                return AiToolResult(
                    "已触发防死循环熔断：本轮已连续多次因 gamerule 名称或参数不匹配失败（Incorrect argument for command）。" +
                        "严禁继续盲猜 gamerule 名称！提示：Minecraft 1.21.11+（Paper 1.21.11/26.x）已改为下划线蛇形命名" +
                        "（如 keep_inventory、immediate_respawn、natural_health_regeneration、show_advancement_messages、mob_griefing、tnt_explodes），" +
                        "非核心必需的游戏规则请直接跳过并向用户汇报当前已完成结果。",
                    isError = true
                )
            }
            if ((cmdLower.contains("setspawn") || cmdLower.contains("setwarp")) &&
                sendCommandPlayerOnlyErrorCount >= 1
            ) {
                return AiToolResult(
                    "已触发防死循环熔断：控制台不支持执行仅限游戏内玩家的命令（如 setspawn / setwarp）。" +
                        "请勿继续从控制台重试，直接提示用户在游戏内执行即可。",
                    isError = true
                )
            }
            if (sendCommandSyntaxErrorStreak >= MAX_SEND_COMMAND_SYNTAX_STREAK) {
                return AiToolResult(
                    "已触发防死循环熔断：本轮 send_command 已连续 $sendCommandSyntaxErrorStreak 轮返回控制台命令语法/参数错误。" +
                        "请立即停止盲猜控制台命令，改用配置文件调整或直接整理已完成内容向用户汇报。",
                    isError = true
                )
            }
        }

        if (toolName !in POLLING_OR_STATEFUL_TOOLS) {
            val sig = buildSignature(toolName, parsed, argumentsJson)
            val prev = exactCallCounts[sig] ?: 0
            if (prev >= MAX_IDENTICAL_CALLS) {
                return AiToolResult(
                    "已拦截重复工具调用：本轮已以完全相同参数调用 $toolName $prev 次，结果不会变化。" +
                        "请直接利用已有结果推进下一步或更换方案，切勿原样重试。",
                    isError = true
                )
            }
        }
        return null
    }

    /**
     * 在工具真实执行完成后记录观测信号（供后续步骤判断是否陷入死循环）。
     * 当执行了会产生状态变更的非只读工具时，重置本地只读工具的重复计数，避免「读文件 → 改文件 → 复核」被误拦截。
     */
    fun recordResult(
        toolName: String,
        argumentsJson: String,
        result: AiToolResult,
        isMutating: Boolean = false
    ) {
        val parsed = parseObj(argumentsJson)

        if (isMutating && !result.isError) {
            val it = exactCallCounts.keys.iterator()
            while (it.hasNext()) {
                val key = it.next()
                val recordedTool = key.substringBefore(':')
                if (recordedTool !in EXTERNAL_STATIC_TOOLS) {
                    it.remove()
                }
            }
        }

        if (toolName == ToolRouter.TOOL_WEB_FETCH) {
            val normUrl = normalizeUrl(str(parsed, "url"))
            val basePath = normalizeBasePath(normUrl)
            val searchKey = str(parsed, "search")
            if (normUrl.isNotEmpty()) {
                webFetchTotalByUrl[normUrl] = (webFetchTotalByUrl[normUrl] ?: 0) + 1
                if (searchKey.isNotEmpty() && isWebFetchSearchMiss(result.text)) {
                    webFetchMissByUrl[normUrl] = (webFetchMissByUrl[normUrl] ?: 0) + 1
                    if (basePath.isNotEmpty()) {
                        webFetchMissByBasePath[basePath] = (webFetchMissByBasePath[basePath] ?: 0) + 1
                    }
                }
            }
        }

        if (toolName == TOOL_SEND_COMMAND) {
            val cmdLower = extractConsoleCommandsLower(parsed, argumentsJson)
            val syntaxErr = hasConsoleSyntaxError(result.text)
            if (syntaxErr) {
                sendCommandSyntaxErrorStreak++
                if (cmdLower.contains("gamerule")) {
                    sendCommandGameruleErrorCount++
                }
            } else if (!result.isError) {
                sendCommandSyntaxErrorStreak = 0
            }
            if (hasPlayerOnlyConsoleError(result.text)) {
                sendCommandPlayerOnlyErrorCount++
            }
        }

        // 注：失败调用（result.isError == true）同样计入 exactCallCounts，
        // 避免模型对确定性失败（权限拒绝、参数非法等）以完全相同参数无限空转重试。
        if (toolName !in POLLING_OR_STATEFUL_TOOLS) {
            val sig = buildSignature(toolName, parsed, argumentsJson)
            exactCallCounts[sig] = (exactCallCounts[sig] ?: 0) + 1
        }
    }

    private fun parseObj(raw: String): JsonObject? = runCatching {
        if (raw.isBlank()) null else json.parseToJsonElement(raw) as? JsonObject
    }.getOrNull()

    private fun str(obj: JsonObject?, key: String): String =
        (obj?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()

    private fun extractConsoleCommandsLower(obj: JsonObject?, raw: String): String {
        if (obj == null) return raw.lowercase(Locale.ROOT)
        val parts = mutableListOf<String>()
        str(obj, "command").takeIf { it.isNotEmpty() }?.let { parts += it }
        val arr = obj["commands"] as? JsonArray
        arr?.forEach { el ->
            val p = el as? JsonPrimitive ?: return@forEach
            if (p.isString && p.content.isNotBlank()) parts += p.content.trim()
        }
        return parts.joinToString("\n").lowercase(Locale.ROOT)
    }

    private fun normalizeUrl(raw: String): String =
        raw.trim().substringBefore('#')

    private fun normalizeBasePath(normUrl: String): String =
        normUrl.substringBefore('?').trimEnd('/').lowercase(Locale.ROOT)

    private fun buildSignature(toolName: String, obj: JsonObject?, raw: String): String {
        if (obj == null) return "$toolName:${raw.trim()}"
        val canonical = obj.entries
            .filterNot { it.key == "confirm" }
            .sortedBy { it.key }
            .joinToString("&") { (k, v) -> "$k=${v.toString().trim()}" }
        return "$toolName:$canonical"
    }

    companion object {
        private const val TOOL_SEND_COMMAND = "send_command"
        internal const val MAX_WEB_FETCH_SEARCH_MISSES_PER_URL = 2
        internal const val MAX_WEB_FETCH_SEARCH_MISSES_PER_BASE_PATH = 3
        internal const val MAX_WEB_FETCH_CALLS_PER_URL = 5
        /** 同一非轮询工具完全同参最多允许执行次数（含失败重试计数，第 3 次起熔断）。 */
        internal const val MAX_IDENTICAL_CALLS = 2
        internal const val MAX_GAMERULE_SYNTAX_ERRORS = 2
        internal const val MAX_SEND_COMMAND_SYNTAX_STREAK = 3
        internal const val MAX_CONSECUTIVE_BLOCKED_STEPS = 3

        internal fun isWebFetchSearchMiss(resultText: String): Boolean =
            resultText.contains("未找到关键词") || resultText.contains("未在全文")

        internal fun hasConsoleSyntaxError(resultText: String): Boolean =
            resultText.contains("Incorrect argument for command", ignoreCase = true) ||
                resultText.contains("Unknown or incomplete command", ignoreCase = true) ||
                resultText.contains("Unknown command", ignoreCase = true)

        internal fun hasPlayerOnlyConsoleError(resultText: String): Boolean =
            resultText.contains("Only in-game players can use", ignoreCase = true) ||
                resultText.contains("must be a player", ignoreCase = true)

        /** 外部查询类工具：不受本地写操作重置影响，整轮持续生效。 */
        private val EXTERNAL_STATIC_TOOLS = setOf(
            ToolRouter.TOOL_WEB_FETCH,
            ToolRouter.TOOL_WEB_SEARCH,
            "search_plugins",
            "search_mods",
            "list_core_versions",
            "list_bds_versions"
        )

        /** 允许以相同参数多次合法轮询或重复执行的工具，不纳入完全重复参数熔断。 */
        private val POLLING_OR_STATEFUL_TOOLS = setOf(
            "get_job", "list_jobs",
            "get_server_status", "get_console_logs", "get_app_log", "get_last_run_log",
            "wait_for_server", "wait_for_log",
            "ui_inspect_screen", "ui_get_screen_info", "ui_scroll", "ui_go_back", "ui_click",
            "send_command", "run_shell_command",
            "list_files", "list_plugins", "list_mods", "list_players", "list_servers",
            "check_port", "get_tunnel_status", "get_ftp_status"
        )
    }
}
