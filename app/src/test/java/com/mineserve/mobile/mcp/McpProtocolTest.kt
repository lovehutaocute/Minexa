package com.mineserve.mobile.mcp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpProtocolTest {

    private val executorCalls = mutableListOf<Pair<String, JsonObject?>>()

    private val okExecutor: (String, JsonObject?) -> McpToolResult = { name, args ->
        executorCalls.add(name to args)
        McpToolResult("ok:$name")
    }

    private fun handle(text: String, executor: (String, JsonObject?) -> McpToolResult = okExecutor): McpOutcome =
        McpProtocol.handle(text, serverVersion = "1.0.0-test", executor = executor)

    private fun responseOf(text: String): JsonObject {
        val outcome = handle(text)
        assertTrue("expected Response but was $outcome", outcome is McpOutcome.Response)
        return (outcome as McpOutcome.Response).body
    }

    @Test
    fun parseErrorReturnsMinus32700WithNullId() {
        val body = responseOf("{not json")
        assertEquals(-32700, body["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
        assertTrue(body["id"] is kotlinx.serialization.json.JsonNull)
        assertEquals("2.0", body["jsonrpc"]!!.jsonPrimitive.content)
    }

    @Test
    fun notificationReturnsNoBody() {
        val outcome = handle("""{"jsonrpc":"2.0","method":"notifications/initialized"}""")
        assertEquals(McpOutcome.Notification, outcome)
    }

    @Test
    fun initializeEchoesSupportedProtocolVersion() {
        val body = responseOf(
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"t","version":"0"}}}"""
        )
        assertEquals("2025-03-26", body["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content)
        val serverInfo = body["result"]!!.jsonObject["serverInfo"]!!.jsonObject
        assertEquals("Mineoxa", serverInfo["name"]!!.jsonPrimitive.content)
        assertEquals("1.0.0-test", serverInfo["version"]!!.jsonPrimitive.content)
    }

    @Test
    fun initializeFallsBackToLatestForUnknownVersion() {
        val body = responseOf("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"1999-01-01"}}""")
        assertEquals(McpProtocol.LATEST_PROTOCOL_VERSION, body["result"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content)
    }

    @Test
    fun toolsListContainsAllBuiltinTools() {
        val body = responseOf("""{"jsonrpc":"2.0","id":2,"method":"tools/list"}""")
        val tools = body["result"]!!.jsonObject["tools"] as JsonArray
        val names = tools.map { it.jsonObject["name"]!!.jsonPrimitive.content }.toSet()
        assertEquals(
            setOf(
                // 服务器管理
                "get_server_status", "list_servers", "select_server", "create_server", "delete_server",
                "start_server", "stop_server", "restart_server", "import_server",
                // 控制台与命令
                "send_command", "get_console_logs", "run_shell_command",
                // 服务端配置
                "get_server_properties", "set_server_properties",
                // 玩家管理
                "list_players", "manage_player",
                // 文件管理
                "list_files", "read_file", "write_file", "edit_file", "delete_file", "rename_file", "make_dir",
                "upload_file", "extract_archive", "search_files", "file_hash",
                // 模组与插件
                "list_plugins", "search_plugins", "install_plugin", "toggle_plugin", "delete_plugin",
                "list_mods", "search_mods", "install_mod", "toggle_mod", "delete_mod", "update_addons",
                // 世界与备份
                "list_worlds", "switch_world", "create_world", "delete_world", "optimize_chunks",
                "get_world_map_summary", "manage_world_waypoints",
                "list_snapshots", "create_snapshot", "restore_snapshot", "delete_snapshot",
                "backup_server", "sync_webdav_backup",
                // BDS 专项
                "get_bds_status", "init_bds_environment", "list_bds_addons", "toggle_bds_addon",
                "list_bds_versions", "update_bds_core",
                // 运行环境与依赖
                "get_runtime_info", "select_java", "install_java", "remove_java", "reinstall_java", "delete_proot_container",
                "install_php", "remove_php", "install_dependencies", "remove_dependencies",
                "install_apt_package", "repair_runtime", "check_command",
                "set_download_mirror", "set_apt_mirror",
                // 日志与诊断
                "run_diagnostics", "get_crash_insight", "list_crash_reports", "read_crash_report",
                "get_app_log", "clear_app_log", "get_last_run_log", "get_device_info",
                "check_port", "http_probe",
                // 网络与自动化
                "get_tunnel_status", "control_tunnel", "get_ftp_status", "control_ftp", "control_web_admin",
                "list_automation_tasks", "run_automation_task", "toggle_automation_task",
                "create_automation_task", "update_automation_task", "delete_automation_task",
                // 应用配置与任务
                "get_config", "set_config", "list_core_versions",
                "wait_for_server", "wait_for_log", "get_job", "list_jobs"
            ),
            names
        )
        // 每个工具都有 object 类型的 inputSchema
        tools.forEach { assertTrue(it.jsonObject["inputSchema"] is JsonObject) }
    }

    @Test
    fun toolCatalogCategoriesAndParameterSpecsAreWellFormed() {
        val defs = McpToolCatalog.definitions()
        assertEquals(McpToolCategory.entries.toSet(), defs.map { it.category }.toSet())
        defs.forEach { def ->
            val props = def.inputSchema["properties"] as JsonObject
            val required = (def.inputSchema["required"] as? JsonArray)
                ?.map { it.jsonPrimitive.content }
                .orEmpty()
            required.forEach { reqKey ->
                assertTrue("tool '${def.name}' requires missing property '$reqKey'", reqKey in props)
            }
        }
        val serverPropSet = defs.first { it.name == "set_server_properties" }.parameterSpecs().toMap()
        assertEquals(true, serverPropSet["properties"])
        assertEquals(false, serverPropSet["server"])
    }

    @Test
    fun everyToolHasNonEmptyDescriptionAndObjectSchema() {
        val body = responseOf("""{"jsonrpc":"2.0","id":20,"method":"tools/list"}""")
        val tools = (body["result"]!!.jsonObject["tools"] as JsonArray).map { it.jsonObject }
        assertTrue(tools.isNotEmpty())
        tools.forEach { tool ->
            val name = tool["name"]!!.jsonPrimitive.content
            val description = tool["description"]!!.jsonPrimitive.content
            assertTrue("tool '$name' has no description", description.isNotBlank())
            val schema = tool["inputSchema"]!!.jsonObject
            assertEquals("object", schema["type"]!!.jsonPrimitive.content)
        }
        // 工具名不允许重复（重复会让 tools/call 的分发产生歧义）
        val names = tools.map { it["name"]!!.jsonPrimitive.content }
        assertEquals(names.size, names.toSet().size)
    }

    @Test
    fun toolsCallPassesArgumentsAndWrapsTextContent() {
        val body = responseOf(
            """{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"send_command","arguments":{"command":"say hi"}}}"""
        )
        assertEquals(1, executorCalls.size)
        assertEquals("send_command", executorCalls[0].first)
        assertEquals("say hi", executorCalls[0].second?.get("command")?.jsonPrimitive?.content)
        val result = body["result"]!!.jsonObject
        val content = result["content"] as JsonArray
        assertEquals("text", content[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("ok:send_command", content[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertFalse(result.containsKey("isError"))
    }

    @Test
    fun toolsCallMarksErrorResults() {
        val body = McpProtocol.handle(
            """{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"get_console_logs","arguments":{"lines":"80"}}}""",
            serverVersion = "1.0.0-test",
            executor = { _, _ -> McpToolResult("boom", isError = true) }
        )
        val result = (body as McpOutcome.Response).body["result"]!!.jsonObject
        assertEquals(true, result["isError"]!!.jsonPrimitive.content.toBooleanStrict())
        assertEquals("boom", (result["content"] as JsonArray)[0].jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun unknownToolIsMinus32602() {
        val body = responseOf("""{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"nope"}}""")
        assertEquals(-32602, body["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
        assertTrue(body["error"]!!.jsonObject["message"]!!.jsonPrimitive.content.contains("nope"))
    }

    @Test
    fun unknownMethodIsMinus32601() {
        val body = responseOf("""{"jsonrpc":"2.0","id":6,"method":"bogus/method"}""")
        assertEquals(-32601, body["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun pingReturnsEmptyResult() {
        val body = responseOf("""{"jsonrpc":"2.0","id":7,"method":"ping"}""")
        assertTrue(body["result"]!!.jsonObject.isEmpty())
    }

    @Test
    fun requestWithoutMethodAndIdIsInvalidRequest() {
        val body = responseOf("""{"jsonrpc":"2.0","id":8,"params":{}}""")
        assertEquals(-32600, body["error"]!!.jsonObject["code"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun intArgParsesNumericStrings() {
        val args = Json.parseToJsonElement("""{"lines": "120"}""").jsonObject
        assertEquals(120, McpProtocol.intArg(args, "lines"))
        assertNull(McpProtocol.intArg(args, "missing"))
    }
}
