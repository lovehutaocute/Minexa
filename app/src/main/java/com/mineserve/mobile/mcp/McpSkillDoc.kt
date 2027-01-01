package com.mineserve.mobile.mcp

/**
 * 导出给 AI 用的「技能」文档（SKILL.md）。
 *
 * 两点设计取舍：
 *  - 工具清单**由 [McpToolCatalog] 现算**，不手抄。手抄的清单一定会随版本漂移，
 *    而这份文档正是给 AI 看的「能力边界」，写错了比没有更糟。
 *  - 端点与令牌在导出时写入，用户把文件交给 AI 就能直接连上，不必再照屏幕手抄配置。
 *    因此这份文件含凭据，导出后应只交给可信的 AI 客户端。
 */
object McpSkillDoc {

    /** 导出文件名（多数 MCP 客户端的技能约定文件名）。 */
    const val FILE_NAME = "SKILL.md"

    /** 多行内容用占位符替换，避免参与 trimMargin 的公共缩进计算而被吃掉缩进。 */
    private const val TOOLS_SLOT = "@@TOOLS@@"
    private const val COUNT_SLOT = "@@COUNT@@"

    /**
     * 生成技能文档。
     *
     * @param endpoint MCP 端点，例如 `http://192.168.1.99:8931/mcp`
     * @param token 访问令牌；为空时给出「尚未生成」的提示，而不是留一个空的 Bearer
     */
    fun build(
        endpoint: String,
        token: String,
        tools: List<McpToolDef> = McpToolCatalog.definitions()
    ): String {
        val tokenValue = token.ifBlank { "尚未生成：请先在 App 的 MCP 页面开启服务" }
        val body = """
            |---
            |name: minexa-mobile
            |description: 用 MCP 驱动 Mineoxa —— 手机上的 Minecraft 服务端 App。当用户要求在这台手机上「开服 / 装服务端核心 / 装插件模组或 BDS 附加包 / 改 server.properties 或管理玩家 / 启停与重启服务端 / 查看控制台与崩溃分析 / 备份还原与区块优化 / 配置内网穿透或自动化任务」，或给出 Mineoxa 的 MCP 端点（形如 http://192.168.x.x:8931/mcp 加 Bearer 令牌）时使用。
            |---
            |
            |# Mineoxa · AI 操作手册
            |
            |手机上的 Minecraft 服务端 App（Java 系 Paper / Purpur / Leaves / Leaf / Spigot / CraftBukkit /
            |Fabric / Forge / NeoForge / Quilt / Vanilla / Velocity / BungeeCord，
            |基岩系 PowerNukkitX / PocketMine / Allay / 官方 BDS）。
            |应用内置 MCP HTTP 服务端，以下能力全部通过单端点 JSON-RPC 2.0 调用。
            |
            |## 一、连接
            |
            |现成的客户端配置（端点与令牌在导出时已写入）：
            |
            |```json
            |{
            |  "mcpServers": {
            |    "minexa": {
            |      "type": "http",
            |      "url": "$endpoint",
            |      "headers": {
            |        "Authorization": "Bearer $tokenValue"
            |      }
            |    }
            |  }
            |}
            |```
            |
            |- 传输：Streamable HTTP 上的 JSON-RPC 2.0，单端点 `POST`。请求头固定三件套：
            |  `Authorization: Bearer <令牌>`、`Content-Type: application/json`、
            |  `Accept: application/json, text/event-stream`。
            |- 鉴权语义：没带或带错令牌 → 401；带了 `Origin` 头 → 403（浏览器 CSRF 防护）；调用不存在的工具 → -32602。
            |- 端点默认只监听 `127.0.0.1`。要让局域网内的其他设备连入，请先在 App MCP 页面打开「允许局域网访问」。
            |- 令牌可在 App 内重新生成，旧配置会立即失效。
            |
            |## 二、调用姿势
            |
            |### 长任务不要同步等
            |
            |装依赖、下载核心、区块优化、备份与重装环境等耗时操作走后台任务队列：调用后立刻拿到
            |`job-N` 任务 ID，用 `get_job` 轮询或 `list_jobs` 总览。
            |
            |- 传 `wait: true` 与 `timeout_sec` 可在宽限期内直接拿最终结果（客户端 HTTP 超时也应相应放宽）。
            |- 通过 `get_job` 的 `lines` 参数可截取任务日志末尾。
            |
            |### 常用操作链路
            |
            |1. **从零开服**：`get_runtime_info` 看环境 → 缺 Java 就 `install_java`（支持 Termux / Fcl / Proot 三套来源与 `distro` 发行版选择），PocketMine 用 `install_php`，官方 BDS 先调 `init_bds_environment` → `list_core_versions` 挑版本 → `create_server` → `start_server`（或 `restart_server`）→ `wait_for_server` 等待 `ready` → `get_server_status` 核对端口与在线人数。执行容器命令用 `run_shell_command`（`container` 支持 native / proot / termux）。
            |2. **服务端配置、玩家与世界**：`get_server_properties` / `set_server_properties` 读写配置（自动适配 `server.properties` 与 PowerNukkitX 的 `pnx.yml`）；`list_players` / `manage_player` 管理 OP、白名单、封禁、踢人与经验模式；`list_worlds` / `switch_world` 切换存档；`optimize_chunks` 清理闲置区块（默认 `dry_run` 仅预演）；`backup_server` 导出公共外部备份（支持仅世界 / 自定义范围 / 整服），`sync_webdav_backup` 同步最新备份到已配置的 WebDAV 云端，`create_snapshot` / `list_snapshots` / `restore_snapshot` / `delete_snapshot` 管理内部快照。
            |3. **插件、模组与 BDS 附加包**：`search_plugins` / `install_plugin`（支持 Modrinth slug、Hangar `owner/slug`、GitHub `owner/repo` 与直链） / `list_plugins` / `toggle_plugin` / `delete_plugin`；`search_mods` / `install_mod` / `list_mods` / `toggle_mod` / `delete_mod`；`update_addons` 通过 SHA-1 检查并批量更新已装模组/插件（默认 `dry_run` 仅检查）；BDS 行为包与资源包使用 `get_bds_status` / `list_bds_addons` / `toggle_bds_addon`。
            |4. **诊断、日志与崩溃分析**：先跑 `run_diagnostics` 全量体检（含移动端 JVM 优化与设备温控检查）；`get_server_status` 一并返回温控降频状态；控制台看 `get_console_logs`、`get_last_run_log`、`wait_for_log`；历史压缩日志 `.log.gz` 与大日志可直接用 `read_file(path=..., tail_lines=...)` 透明读取；应用日志用 `get_app_log` / `clear_app_log`；崩溃查看 `list_crash_reports` / `read_crash_report` / `get_crash_insight`；连通性用 `check_port`（支持 TCP 与 Bedrock UDP）与 `check_command`。
            |5. **穿透隧道、Web 面板、自动化与全局配置**：`get_tunnel_status` / `control_tunnel` 管理 FRP、Playit、STUN 与 EasyTier；`control_web_admin` 查询或启停 Web 管理面板；`list_automation_tasks` / `create_automation_task` / `update_automation_task` / `run_automation_task` / `toggle_automation_task` 管理定时与事件任务（含 `OnThermalThrottle` 温控降频保护）；`get_config` / `set_config` 修改全局设置（含 `mobileJvmOptimizationsEnabled`）；`search_files` / `list_files` / `read_file` / `write_file` / `edit_file` / `upload_file` / `extract_archive` / `file_hash` 操作服务器目录内文件。
            |
            |## 三、边界（别撞墙）
            |
            |- **不能通过 MCP 修改 MCP 自身配置**：`set_config` 拒绝写入自锁字段，防止通道当场断开，需用户在 App UI 修改。
            |- **破坏性操作必须显式确认**：`delete_server` / `delete_file` / `delete_plugin` / `delete_mod` / `delete_snapshot` / `restore_snapshot` / `remove_java` / `remove_dependencies` / `delete_proot_container` / `stop_server`（强杀时）/ `optimize_chunks`（真裁剪时）均要求传入 `confirm: true`。
            |- **运行中禁止改写运行时与包目录**：服务器运行期间，`install_java`、`remove_java`、`reinstall_java`、`install_dependencies`、`remove_dependencies`、`install_apt_package`、`repair_runtime`、`install_plugin`、`toggle_plugin`、`delete_plugin`、`install_mod`、`toggle_mod`、`delete_mod`、`update_addons`（实际更新时）、`switch_world`、`optimize_chunks`、`toggle_bds_addon`、`delete_proot_container` 均会被安全拦截。
            |- **明文 HTTP 与下载安全**：`http_probe` 支持 `http://` 与 `https://`（含内网服务诊断）；`install_plugin` 的自定义 `url` 强制要求公开 `https://` 并拦截内网/回环地址，通过 Modrinth 安装/更新会自动校验 SHA-1。
            |- **以实测为准**：用 `check_port` 查端口，用 `check_command` 查命令，用 `run_diagnostics` 查环境。
            |
            |## 四、工具清单（$COUNT_SLOT 个）
            |
            |$TOOLS_SLOT
            |
            |---
            |
            |本文件由 Mineoxa 导出，工具清单按当前版本的 `tools/list` 生成。
        """.trimMargin()
        val toolList = tools
            .groupBy { it.category }
            .entries
            .joinToString("\n\n") { (cat, list) ->
                "### ${cat.labelZh}（${list.size} 个）\n\n" +
                    list.joinToString("\n") { tool ->
                        "- `${tool.name}` — ${tool.description.lineSequence().first().trim()}"
                    }
            }
        return body
            .replace(TOOLS_SLOT, toolList)
            .replace(COUNT_SLOT, tools.size.toString())
            .trimEnd() + "\n"
    }
}
