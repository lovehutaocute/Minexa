package com.mineserve.mobile.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * MCP 工具目录（纯 JVM 数据，可单测）：
 * 覆盖服务器管理、MC 控制台与 Shell、服务端属性、玩家、文件、模组/插件、
 * 世界与区块优化、BDS 专项、原生/PRoot/FCL 运行环境、诊断与崩溃报告、网络隧道、自动化与应用配置。
 */
object McpToolCatalog {

    /** 全部内置工具定义（顺序即 tools/list 展示顺序） */
    fun definitions(): List<McpToolDef> = listOf(
        // ── 服务器管理 ──────────────────────────────────────────
        McpToolDef(
            name = "get_server_status",
            description = "获取 Minecraft 服务器运行状态：是否运行、启动阶段、在线玩家、TPS、内存、CPU、运行时长、真实监听端口、待机唤醒状态与当前活动服务器。",
            inputSchema = schema(),
            category = McpToolCategory.Server
        ),
        McpToolDef(
            name = "list_servers",
            description = "列出应用中所有已安装的 Minecraft 服务器，包括核心类型、版本、目录名、存储位置、目录是否存在以及哪一个是当前活动服务器。",
            inputSchema = schema(),
            category = McpToolCategory.Server
        ),
        McpToolDef(
            name = "select_server",
            description = "切换当前活动服务器（会持久化保存）。文件、模组、启动等工具默认作用于活动服务器。",
            inputSchema = schema(
                "server" to strProp("服务器名称或目录名，见 list_servers 返回结果"),
                required = listOf("server")
            ),
            category = McpToolCategory.Server
        ),
        McpToolDef(
            name = "create_server",
            description = "下载并安装一个新的服务端实例（支持 Paper/Purpur/Leaves/Leaf/Spigot/CraftBukkit/Fabric/Forge/NeoForge/Quilt/Vanilla/Velocity/BungeeCord/PowerNukkitX/PocketMine/Allay/Bds）：自动创建目录、写入默认配置与 eula.txt、注册到列表并设为活动服务器。走后台任务，用 get_job 或 wait=true 等待。",
            inputSchema = longTaskSchema(
                "core" to strProp("核心类型，见 list_core_versions"),
                "version" to strProp("Minecraft/核心版本，例如 1.21.4；见 list_core_versions"),
                "name" to strProp("可选：服务器显示名称，缺省为「核心 + 版本」"),
                required = listOf("core", "version")
            ),
            category = McpToolCategory.Server
        ),
        McpToolDef(
            name = "delete_server",
            description = "删除一个服务器实例：连同它的世界存档、配置、插件一并永久删除，并从列表移除。必须显式传 confirm=true，否则只返回提示。",
            inputSchema = schema(
                "server" to strProp("服务器名称或目录名；缺省为当前活动服务器"),
                "confirm" to boolProp("必须为 true 才真正执行删除"),
                required = listOf("confirm")
            ),
            category = McpToolCategory.Server
        ),
        McpToolDef(
            name = "start_server",
            description = "启动一个 Minecraft 服务器。可先切换到指定服务器再启动。推荐传 wait=true 一步等到服务器 Ready 并返回启动日志要点（崩溃会自动快速失败并附带末尾日志），无需再额外调用 wait_for_server。",
            inputSchema = schema(
                "server" to strProp("可选：要切换并启动的服务器名称/目录名；缺省为当前活动服务器"),
                "wait" to boolProp("可选：是否等待服务器进入 Ready 状态后返回（默认 false；推荐 true 省去额外的 wait_for_server 调用）"),
                "timeout_sec" to intProp("可选：wait=true 时的超时秒数，10-600（默认 180）"),
                "settle_ms" to intProp("可选：就绪后的静默缓冲毫秒数，0-15000（默认 2000）")
            ),
            category = McpToolCategory.Server
        ),
        McpToolDef(
            name = "stop_server",
            description = "停止正在运行的 Minecraft 服务器。默认发送 stop 优雅停服；推荐传 wait=true 等待进程完全退出后返回（省去额外 wait_for_server）。若服务端卡死，可传 force=true 且 confirm=true 立即强杀。",
            inputSchema = schema(
                "wait" to boolProp("可选：是否等待服务器完全停止后返回（默认 false；推荐 true）"),
                "timeout_sec" to intProp("可选：wait=true 时的超时秒数，5-300（默认 60）"),
                "force" to boolProp("可选：是否强制结束进程（默认 false；为 true 时必须同时传 confirm=true）"),
                "confirm" to boolProp("force=true 时必须为 true 才执行强杀")
            ),
            category = McpToolCategory.Server
        ),
        McpToolDef(
            name = "restart_server",
            description = "重启 Minecraft 服务器：若正在运行则先优雅停服并等待退出，然后重新启动。传 wait=true 时默认一直等到新进程进入 Ready 并返回启动日志要点（崩溃会快速失败并附带末尾日志），无需再调 wait_for_server。",
            inputSchema = longTaskSchema(
                "server" to strProp("可选：要重启/切换启动的服务器名称或目录名；缺省为当前活动服务器"),
                "wait_ready" to boolProp("可选：配合 wait=true 使用，是否等到服务器 Ready（默认 true；传 false 则仅等到进程拉起）"),
                "settle_ms" to intProp("可选：就绪后的静默缓冲毫秒数，0-15000（默认 2000）")
            ),
            category = McpToolCategory.Server
        ),
        McpToolDef(
            name = "import_server",
            description = "从 upload_file 上传的压缩包导入一个新服务器：解压到统一服务器目录、自动剥离外层包装目录、识别核心类型与版本、补全启动文件并注册到服务器列表。压缩包路径相对于当前活动服务器根目录，导入完成后会删除压缩包。",
            inputSchema = schema(
                "archive" to strProp("压缩包路径，相对当前活动服务器根目录，例如 'mcp-import-staging.zip'"),
                "name" to strProp("新服务器的显示名称"),
                required = listOf("archive", "name")
            ),
            category = McpToolCategory.Server
        ),

        // ── 控制台与命令 ────────────────────────────────────────
        McpToolDef(
            name = "send_command",
            description = "向正在运行的服务器控制台发送一条或多条命令（不要带开头的斜杠）。支持单条 command 或数组 commands 顺序批量发送（最多 20 条），并默认等待一小段时间自动返回执行后的新增控制台输出。批量发送时所有命令均已送达控制台，异步插件（如 LuckPerms）回显可能稍后刷出，勿重复补发；控制台无法执行仅限玩家命令（如 setspawn/setwarp）。",
            inputSchema = schema(
                "command" to strProp("单条控制台命令，不带开头的 /（与 commands 二选一）"),
                "commands" to strArrayProp("按顺序批量发送的多条控制台命令数组（最多 20 条，均不带开头的 /），例如 [\"forceload add 0 0\", \"setblock 0 70 0 minecraft:stone\"]"),
                "wait_ms" to intProp("发送后等待并捕获新增控制台输出的毫秒数，0-5000（默认 800；传 0 则立即返回不抓回显）"),
                "delay_between_ms" to intProp("批量发送 commands 时相邻两条命令的间隔毫秒数，0-1000（默认 120）")
            ),
            category = McpToolCategory.Console
        ),
        McpToolDef(
            name = "get_console_logs",
            description = "读取某服务器控制台日志（优先 logs/latest.log，回退 mineserve-console.log）的末尾若干行，重启后仍可读取历史输出。",
            inputSchema = schema(
                "lines" to intProp("返回末尾的行数，1-2000（默认 100）"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器")
            ),
            category = McpToolCategory.Console
        ),
        McpToolDef(
            name = "run_shell_command",
            description = "在应用运行环境内执行一条 shell 命令，返回合并输出与退出码。支持 container=native（默认，Android mksh+toybox，有 curl/unzip/tar/grep/sed，已内置通过 liblaunch.so 封装的 java/javac/jar/javap 命令可直接编译打包插件，可直接访问 /storage/emulated/0/Minexa/Minecraftserver；切勿按绝对路径 exec bin/javac 以免触发 W^X 权限拒绝）/ proot（独立 Ubuntu 容器，/mnt/servers 直接映射服务器根目录）/ termux。多项检查请合并为单条脚本；等待开服请用 wait_for_server 而非 sleep。",
            inputSchema = schema(
                "command" to strProp("shell 命令，例如 'java -version'、'ls -la'、'df -h'"),
                "container" to strProp("可选：运行容器，native（默认）/ proot / termux"),
                "distro" to strProp("可选：当 container=proot 时指定 Ubuntu 发行版：Focal / Jammy（默认使用配置所选）"),
                "timeout_sec" to intProp("超时秒数，5-300（默认 60）；超时后返回已捕获的部分输出"),
                required = listOf("command")
            ),
            category = McpToolCategory.Console
        ),

        // ── 服务端配置 ──────────────────────────────────────────
        McpToolDef(
            name = "get_server_properties",
            description = "读取目标服务器的结构化配置（Java 系与 BDS 读 server.properties，PowerNukkitX 读 pnx.yml），返回文件是否存在与全部配置键值。",
            inputSchema = schema(
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器")
            ),
            category = McpToolCategory.Properties
        ),
        McpToolDef(
            name = "set_server_properties",
            description = "合并更新目标服务器的配置项并保留注释与行序（Java 系与 BDS 写 server.properties，PowerNukkitX 写 pnx.yml 且运行中禁止修改）；修改 server-port 时会自动同步应用端口镜像。",
            inputSchema = schema(
                "properties" to objProp("要更新的配置键值对对象，例如 {\"motd\": \"My Server\", \"max-players\": 20, \"white-list\": true}"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("properties")
            ),
            category = McpToolCategory.Properties
        ),

        // ── 玩家管理 ────────────────────────────────────────────
        McpToolDef(
            name = "list_players",
            description = "查看服务器的玩家数据：在线人数、OP 列表、白名单列表、封禁列表、白名单开关与默认 OP 等级（自动兼容 Java / PowerNukkitX / 官方 BDS）。",
            inputSchema = schema(
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器")
            ),
            category = McpToolCategory.Players
        ),
        McpToolDef(
            name = "manage_player",
            description = "在服务器运行中执行玩家管理操作：op、deop、whitelist_add、whitelist_remove、whitelist_on、whitelist_off、kick、ban、tempban、pardon、gamemode、xp（自动适配 Java 与 BDS 命令，如 allowlist/xuid/引号；BDS 不支持 ban/tempban/pardon）。",
            inputSchema = schema(
                "action" to strProp("操作类型：op / deop / whitelist_add / whitelist_remove / whitelist_on / whitelist_off / kick / ban / tempban / pardon / gamemode / xp"),
                "player" to strProp("玩家名（whitelist_on / whitelist_off 可省略）"),
                "reason" to strProp("可选：kick / ban / tempban 原因"),
                "level" to intProp("可选：op 等级 1-4（仅 Java 版有效）"),
                "duration" to strProp("可选：tempban 时长，如 30m / 1h / 7d"),
                "mode" to strProp("可选：gamemode 模式，survival/creative/adventure/spectator 或 0-3"),
                "amount" to intProp("可选：xp 经验值（正整数）"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("action")
            ),
            category = McpToolCategory.Players
        ),

        // ── 服务器文件管理（限定在服务器目录内） ──────────────────
        McpToolDef(
            name = "list_files",
            description = "列出服务器目录内的一个目录（世界、插件、模组、配置等）。路径相对于服务器根目录。",
            inputSchema = schema(
                "path" to strProp("相对服务器根目录的目录路径（默认：服务器根目录）"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器")
            ),
            category = McpToolCategory.Files
        ),
        McpToolDef(
            name = "read_file",
            description = "读取服务器目录内的文本文件（配置、properties、日志等，自动透明解压读取 .log.gz / 文本 .gz 压缩日志），二进制文件会被拒绝。支持可选 start_line / end_line 按行分段读取，或 tail_lines 直接读取大日志末尾。",
            inputSchema = schema(
                "path" to strProp("相对服务器根目录的文件路径"),
                "start_line" to intProp("可选：起始行号（从 1 开始，含）"),
                "end_line" to intProp("可选：结束行号（含；省略时读到文件末尾或达到 max_bytes）"),
                "tail_lines" to intProp("可选：读取文件末尾 N 行（1-2000，适合快速排查大日志或 .log.gz 历史日志）"),
                "max_bytes" to intProp("最多返回的字节数，上限 524288（默认 131072）"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("path")
            ),
            category = McpToolCategory.Files
        ),
        McpToolDef(
            name = "write_file",
            description = "在服务器目录内创建或覆盖一个文本文件（如 server.properties、配置 yml）。上限 1MB，父目录会自动创建。",
            inputSchema = schema(
                "path" to strProp("相对服务器根目录的文件路径"),
                "content" to strProp("要写入的完整文本内容（UTF-8）"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("path", "content")
            ),
            category = McpToolCategory.Files
        ),
        McpToolDef(
            name = "edit_file",
            description = "对服务器目录内已存在的文本文件执行精确字符串局部替换（支持单处 old_text/new_text 或批量 edits 数组，自动保留原换行风格，拒绝二进制文件）。改几行代码或配置时优先于 write_file 整文件覆写和 shell sed -i。",
            inputSchema = schema(
                "path" to strProp("相对服务器根目录的文件路径"),
                "old_text" to strProp("单处替换时要匹配的精确原文本（与 new_text 配对）"),
                "new_text" to strProp("单处替换后的新文本（可为空字符串以删除该片段）"),
                "edits" to editsArrayProp("可选：按顺序批量执行的多处替换数组，每项包含 old_text 与 new_text；任一项未匹配时整次原子失败不写盘"),
                "replace_all" to boolProp("是否替换全部匹配项（默认 false：仅允许唯一匹配，避免误改）"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("path")
            ),
            category = McpToolCategory.Files
        ),
        McpToolDef(
            name = "delete_file",
            description = "删除服务器目录内的文件或目录（安全递归，不跟随符号链接）。服务器根目录本身不允许删除。必须显式传 confirm=true。",
            inputSchema = schema(
                "path" to strProp("相对服务器根目录的路径"),
                "confirm" to boolProp("必须为 true 才真正执行删除"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("path", "confirm")
            ),
            category = McpToolCategory.Files
        ),
        McpToolDef(
            name = "rename_file",
            description = "在服务器目录内重命名或移动文件/目录，目标必须不存在。",
            inputSchema = schema(
                "path" to strProp("相对服务器根目录的源路径"),
                "new_path" to strProp("相对服务器根目录的目标路径"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("path", "new_path")
            ),
            category = McpToolCategory.Files
        ),
        McpToolDef(
            name = "make_dir",
            description = "在服务器目录内创建目录（自动创建父目录）。",
            inputSchema = schema(
                "path" to strProp("相对服务器根目录的目录路径"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("path")
            ),
            category = McpToolCategory.Files
        ),
        McpToolDef(
            name = "upload_file",
            description = "把电脑上的二进制文件（模组 jar、世界 zip、附加包 .mcpack 等）上传到服务器目录。content_base64 为标准 base64（也接受 data: URI 前缀）。大于约 12MB 的文件需分块发送：首块 append=false，后续块 append=true。",
            inputSchema = schema(
                "path" to strProp("相对服务器根目录的文件路径"),
                "content_base64" to strProp("base64 编码的文件内容（单块不超过约 16MB base64 文本）"),
                "append" to boolProp("设为 true 时追加写入已有文件而不是覆盖"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("path", "content_base64")
            ),
            category = McpToolCategory.Files
        ),
        McpToolDef(
            name = "extract_archive",
            description = "解压服务器目录内的 zip/tar/tar.gz/tar.bz2/tar.xz 压缩包。不安全的条目（路径穿越、符号链接）会自动跳过。",
            inputSchema = schema(
                "path" to strProp("相对服务器根目录的压缩包路径"),
                "dest" to strProp("解压目标目录，相对服务器根目录（默认：服务器根目录）"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("path")
            ),
            category = McpToolCategory.Files
        ),
        McpToolDef(
            name = "search_files",
            description = "在服务器目录或指定文本文件中搜索关键词或正则表达式，返回匹配的文件路径、行号与行内容预览（自动跳过二进制、压缩包与超大文件）。",
            inputSchema = schema(
                "query" to strProp("要搜索的文本或正则表达式"),
                "path" to strProp("可选：限定搜索的子目录或单个文件路径（默认：整个服务器目录）"),
                "regex" to boolProp("可选：是否把 query 作为正则处理（默认 false）"),
                "ignore_case" to boolProp("可选：是否忽略大小写（默认 true）"),
                "max_results" to intProp("可选：最多返回命中条数，1-200（默认 50）"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("query")
            ),
            category = McpToolCategory.Files
        ),
        McpToolDef(
            name = "file_hash",
            description = "计算服务器目录内某个文件的摘要（md5/sha1/sha256），用来校验上传是否完整、文件是否被改动。",
            inputSchema = schema(
                "path" to strProp("相对服务器根目录的文件路径"),
                "algo" to strProp("摘要算法：md5 / sha1 / sha256（默认 sha256）"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("path")
            ),
            category = McpToolCategory.Files
        ),

        // ── 模组与插件 ──────────────────────────────────────────
        McpToolDef(
            name = "list_plugins",
            description = "列出服务器 plugins/ 目录下的插件（文件名、插件名、版本、启用状态），并附带冲突检测结果。",
            inputSchema = schema(
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器")
            ),
            category = McpToolCategory.ModsPlugins
        ),
        McpToolDef(
            name = "search_plugins",
            description = "在 Modrinth 与 Hangar（PaperMC 官方插件库）并行搜索服务端插件（Paper/Purpur/Spigot/Velocity/BungeeCord），返回可直接交给 install_plugin 的 slug 或 hangar(owner/slug)。优先使用本工具查找插件，无需用 web_fetch 抓取 API JSON。",
            inputSchema = schema(
                "query" to strProp("搜索关键词，例如 'EssentialsX'、'LuckPerms'、'PvPManager'、'TAB'"),
                "mc_version" to strProp("可选：MC 版本过滤，例如 '1.21.11'；缺省按目标服务器版本（若精确版本命中过少会自动放宽版本并保留平台兼容过滤）"),
                "loader" to strProp("可选：插件平台过滤：paper / purpur / spigot / bukkit / velocity / bungeecord；缺省按目标服务器核心自动推断"),
                "source" to strProp("可选：搜索来源：all(默认，同时查 Modrinth 与 Hangar) / modrinth / hangar"),
                "limit" to intProp("可选：每个来源最多返回条数，1-12（默认 5，保持返回精简）"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("query")
            ),
            category = McpToolCategory.ModsPlugins
        ),
        McpToolDef(
            name = "install_plugin",
            description = "下载并安装服务端插件 JAR 到 plugins/（自动校验 JAR 完整性与 Modrinth SHA-1，拦截非插件 ZIP 包，覆盖失败自动回滚）。支持四种来源（四选一）：Modrinth slug（推荐）、Hangar owner/slug（推荐）、GitHub owner/repo（自动解析最新 Release .jar），或直接传入公开 https:// .jar 直链 url（拦截明文 http 与私网/回环地址）。服务器运行中会被拒绝。走后台任务。",
            inputSchema = longTaskSchema(
                "slug" to strProp("可选：Modrinth 插件 slug 或 ID（来自 search_plugins，如 'luckperms'、'viaversion'）"),
                "hangar" to strProp("可选：Hangar 插件标识 owner/slug（来自 search_plugins，如 'SirBlobman/BlueSlimeCore'）"),
                "github_repo" to strProp("可选：GitHub 仓库 owner/repo（如 'EssentialsX/Essentials'），自动解析最新 Release 的 .jar 附件"),
                "asset_pattern" to strProp("可选：配合 github_repo 使用的 .jar 文件名关键字过滤（如 'EssentialsXChat'）"),
                "url" to strProp("可选：插件 .jar 的公开 https:// 直链（不允许明文 http 或内网/回环地址）"),
                "mc_version" to strProp("可选：MC 版本（用于 Modrinth/Hangar 选版，缺省取目标服务器版本）"),
                "loader" to strProp("可选：插件平台（paper/purpur/spigot/velocity/bungeecord，缺省按目标服务器核心自动推断）"),
                "name" to strProp("可选：保存的文件名（缺省从来源自动推导）"),
                "server" to strProp("可选：目标服务器；缺省为当前活动服务器")
            ),
            category = McpToolCategory.ModsPlugins
        ),
        McpToolDef(
            name = "toggle_plugin",
            description = "启用/停用插件（通过给文件名加/去前缀 '-' 实现）。服务器运行中会被拒绝。",
            inputSchema = schema(
                "file_name" to strProp("插件文件名，见 list_plugins"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("file_name")
            ),
            category = McpToolCategory.ModsPlugins
        ),
        McpToolDef(
            name = "delete_plugin",
            description = "删除插件文件，可选一并删除它的数据目录 plugins/<插件名>/。服务器运行中会被拒绝。必须显式传 confirm=true。",
            inputSchema = schema(
                "file_name" to strProp("插件文件名，见 list_plugins"),
                "confirm" to boolProp("必须为 true 才真正执行删除"),
                "also_remove_data" to boolProp("是否同时删除插件数据目录（默认 false）"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("file_name", "confirm")
            ),
            category = McpToolCategory.ModsPlugins
        ),
        McpToolDef(
            name = "list_mods",
            description = "列出某服务器已安装的模组（文件名、大小、启用状态）。",
            inputSchema = schema(
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器")
            ),
            category = McpToolCategory.ModsPlugins
        ),
        McpToolDef(
            name = "search_mods",
            description = "在 Modrinth 搜索模组。默认按目标服务器的 MC 版本与加载器过滤，最多返回 20 条。",
            inputSchema = schema(
                "query" to strProp("搜索关键词，例如 'sodium'"),
                "mc_version" to strProp("可选：MC 版本过滤，例如 '1.21.1'"),
                "loader" to strProp("可选：加载器过滤：fabric / forge / neoforge / quilt"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("query")
            ),
            category = McpToolCategory.ModsPlugins
        ),
        McpToolDef(
            name = "install_mod",
            description = "从 Modrinth 下载并安装服务端兼容模组到服务器的 mods 目录（自动校验 JAR 完整性并默认拦截 server_side=unsupported 的纯客户端渲染/HUD 模组）。服务器运行中会被拒绝。走后台任务。",
            inputSchema = longTaskSchema(
                "slug" to strProp("Modrinth 项目的 slug 或 ID（来自 search_mods）"),
                "mc_version" to strProp("可选：MC 版本；默认为目标服务器的版本"),
                "loader" to strProp("可选：加载器；默认按目标服务器的核心类型推断"),
                "allow_client_only" to boolProp("可选：是否强制允许安装纯客户端模组（默认 false，独立服务端严禁设为 true）"),
                "server" to strProp("可选：目标服务器；缺省为当前活动服务器"),
                required = listOf("slug")
            ),
            category = McpToolCategory.ModsPlugins
        ),
        McpToolDef(
            name = "toggle_mod",
            description = "启用/停用 mods/ 目录下的模组（通过增删 '.disabled' 或 '-' 前缀）。服务器运行中会被拒绝。",
            inputSchema = schema(
                "file_name" to strProp("模组文件名，见 list_mods"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("file_name")
            ),
            category = McpToolCategory.ModsPlugins
        ),
        McpToolDef(
            name = "delete_mod",
            description = "删除 mods/ 目录下的模组文件。服务器运行中会被拒绝。必须显式传 confirm=true。",
            inputSchema = schema(
                "file_name" to strProp("模组文件名，见 list_mods"),
                "confirm" to boolProp("必须为 true 才真正执行删除"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("file_name", "confirm")
            ),
            category = McpToolCategory.ModsPlugins
        ),
        McpToolDef(
            name = "update_addons",
            description = "通过已装 jar/pmod 文件的 SHA-1 向 Modrinth 检查或批量更新模组/插件（默认 dry_run=true 仅列出可更新清单；dry_run=false 执行单个或全部更新并自动备份旧文件，失败自动回滚）。执行更新时服务器运行中会被拒绝。走后台任务。",
            inputSchema = longTaskSchema(
                "kind" to strProp("可选：检测范围：auto（默认，按服务端核心自动选择 mod/plugin）/ mod / plugin"),
                "file_name" to strProp("可选：仅更新指定文件名（缺省处理全部可更新项）"),
                "dry_run" to boolProp("可选：true 仅检查不修改（默认 true）；false 执行实际下载替换"),
                "force_refresh" to boolProp("可选：是否跳过 5 分钟缓存强制联网检查（默认 false）"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器")
            ),
            category = McpToolCategory.ModsPlugins
        ),

        // ── 世界与备份 ──────────────────────────────────────────
        McpToolDef(
            name = "list_worlds",
            description = "列出服务器的所有世界存档（名称、类型 Java/Bedrock、大小、是否当前激活；基岩版附带种子与地形生成信息）。",
            inputSchema = schema(
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器")
            ),
            category = McpToolCategory.WorldsBackups
        ),
        McpToolDef(
            name = "switch_world",
            description = "切换服务器当前使用的世界（修改 server.properties 或 pnx.yml 中的 level-name）。服务器运行中会被拒绝。",
            inputSchema = schema(
                "world" to strProp("目标世界目录名，见 list_worlds"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("world")
            ),
            category = McpToolCategory.WorldsBackups
        ),
        McpToolDef(
            name = "create_world",
            description = "新建一个 Java 版或基岩版世界并设为当前世界（Java 版写入 server.properties 生成参数，基岩版预写 level.dat）。服务器运行中会被拒绝。",
            inputSchema = schema(
                "name" to strProp("新世界目录名，例如 survival_2"),
                "seed" to strProp("可选：世界种子（数字或文本；留空为随机）"),
                "generator" to strProp("可选：地形生成类型。Java 支持 normal/flat/large_biomes/amplified/single_biome；基岩版支持 normal/flat/void（默认 normal）"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("name")
            ),
            category = McpToolCategory.WorldsBackups
        ),
        McpToolDef(
            name = "delete_world",
            description = "删除/重置一个世界存档目录（默认会先导出安全备份 zip，备份失败则中止删除）。服务器运行中会被拒绝。必须显式传 confirm=true。",
            inputSchema = schema(
                "world" to strProp("要删除的世界目录名，见 list_worlds"),
                "backup_first" to boolProp("可选：删除前是否先导出备份（默认 true）"),
                "confirm" to boolProp("必须为 true 才真正执行删除"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("world", "confirm")
            ),
            category = McpToolCategory.WorldsBackups
        ),
        McpToolDef(
            name = "optimize_chunks",
            description = "Java 版 Anvil (.mca) 区块优化器：按 InhabitedTime 停留时间扫描或裁剪低活跃区块并压缩区域文件（默认 dry_run=true 仅预估可节省空间；实际裁剪需 dry_run=false 且 confirm=true）。服务器运行中或基岩版核心会被拒绝。走后台任务。",
            inputSchema = longTaskSchema(
                "world" to strProp("可选：要优化的世界名（缺省为当前激活世界）"),
                "preset" to strProp("可选：停留时间阈值预设：uninhabited(0) / 10s / 1m / 5m / 15m（默认 uninhabited）"),
                "threshold_ticks" to intProp("可选：自定义 InhabitedTime 阈值 tick 数（20 tick = 1 秒），覆盖 preset"),
                "dry_run" to boolProp("是否仅预演扫描（默认 true；设为 false 真正裁剪时必须同时传 confirm=true）"),
                "confirm" to boolProp("当 dry_run=false 时必须为 true 才真正修改区块文件"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器")
            ),
            category = McpToolCategory.WorldsBackups
        ),
        McpToolDef(
            name = "get_world_map_summary",
            description = "读取 Java 1.13~26.1+ 世界的原生离线地图摘要：可用维度、出生点、时间/天气、已探索区域规模、玩家离线位置与死亡点、以及已保存的路标列表与全版本游戏内路标同步能力。",
            inputSchema = schema(
                "world" to strProp("可选：目标世界目录名（缺省为当前激活世界）"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器")
            ),
            category = McpToolCategory.WorldsBackups
        ),
        McpToolDef(
            name = "manage_world_waypoints",
            description = "管理 Java 世界原生地图路标（支持 list / add / delete / broadcast_card）：持久化存于 <worldDir>/.minexa/waypoints.json，broadcast_card 可向运行中服务器发送全版本兼容（1.13+）的 /tellraw 彩色坐标卡。",
            inputSchema = schema(
                "action" to strProp("操作类型：list / add / delete / broadcast_card"),
                "world" to strProp("可选：目标世界目录名（缺省为当前激活世界）"),
                "name" to strProp("路标名称（add 时必填；delete/broadcast_card 可按名称或 id 匹配）"),
                "id" to strProp("可选：路标 ID（delete/broadcast_card 时可替代 name）"),
                "dimension" to strProp("维度：overworld / nether / end（默认 overworld）"),
                "x" to intProp("方块 X 坐标（add 时必填）"),
                "y" to intProp("可选：方块 Y 坐标"),
                "z" to intProp("方块 Z 坐标（add 时必填）"),
                "kind" to strProp("路标类型：Home / House / Mine / Farm / Portal / Danger / Treasure / Place（默认 Place）"),
                "is_home" to boolProp("是否设为基地路标（默认 false）"),
                "target" to strProp("broadcast_card 时的目标选择器（默认 @a）"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("action")
            ),
            category = McpToolCategory.WorldsBackups
        ),
        McpToolDef(
            name = "list_snapshots",
            description = "列出所有内部世界快照（home/snapshots/*.zip），含大小与创建时间。",
            inputSchema = schema(),
            category = McpToolCategory.WorldsBackups
        ),
        McpToolDef(
            name = "create_snapshot",
            description = "为指定服务器的世界目录创建一份内部快照（zip 存到 home/snapshots/），返回的文件名可直接传给 list_snapshots / restore_snapshot / delete_snapshot。会按 maxSnapshots 清理最旧的快照。走后台任务。",
            inputSchema = longTaskSchema(
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器")
            ),
            category = McpToolCategory.WorldsBackups
        ),
        McpToolDef(
            name = "restore_snapshot",
            description = "用一份内部快照覆盖指定服务器的世界目录（运行中会先停服再还原）。必须显式传 confirm=true。走后台任务。",
            inputSchema = longTaskSchema(
                "snapshot" to strProp("快照文件名，见 list_snapshots"),
                "confirm" to boolProp("必须为 true 才真正执行还原"),
                "server" to strProp("可选：目标服务器；缺省为当前活动服务器"),
                required = listOf("snapshot", "confirm")
            ),
            category = McpToolCategory.WorldsBackups
        ),
        McpToolDef(
            name = "delete_snapshot",
            description = "删除一份内部快照文件。必须显式传 confirm=true，否则只返回提示。",
            inputSchema = schema(
                "snapshot" to strProp("快照文件名，见 list_snapshots"),
                "confirm" to boolProp("必须为 true 才真正执行删除"),
                required = listOf("snapshot", "confirm")
            ),
            category = McpToolCategory.WorldsBackups
        ),
        McpToolDef(
            name = "backup_server",
            description = "创建外部持久化备份到公共存储（/storage/emulated/0/世界与服务器的备份/），与 App 备份页同源：支持仅世界（kind=world）、自定义范围（kind=custom）或整服备份（kind=server）。走后台任务。",
            inputSchema = longTaskSchema(
                "kind" to strProp("备份类型：world（仅世界，默认）/ custom（自定义范围）/ server（完整服务器目录）"),
                "scope" to strProp("可选：kind=custom 时指定范围，逗号分隔 Worlds,Configs,Addons,Logs,ServerCore（缺省沿用应用已保存的 backupScopeItems）"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器")
            ),
            category = McpToolCategory.WorldsBackups
        ),
        McpToolDef(
            name = "sync_webdav_backup",
            description = "立即将最新本地外部备份 zip 同步上传到已配置的 WebDAV 云端并按保留份数清理旧备份（需先在 App 备份页填写 WebDAV 账号与密码，不读写密码凭据）。走后台任务。",
            inputSchema = longTaskSchema(
                "force" to boolProp("可选：是否忽略去重与同步间隔强制立即上传（默认 true）")
            ),
            category = McpToolCategory.WorldsBackups
        ),

        // ── BDS 专项 ────────────────────────────────────────────
        McpToolDef(
            name = "get_bds_status",
            description = "查询官方 BDS（Bedrock Dedicated Server）专属运行环境状态（glibc 容器、内置 box64 版本、就绪/代次标记、错误信息），若目标服务器为 BDS 还会返回其版本号与可执行架构检测结果。",
            inputSchema = schema(
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器")
            ),
            category = McpToolCategory.Bds
        ),
        McpToolDef(
            name = "init_bds_environment",
            description = "初始化或重新初始化官方 BDS 专属运行环境（准备 Ubuntu 22.04 glibc 容器 + 部署内置 box64 与 x86_64 运行库 + 校验）。耗时数分钟，走后台任务。",
            inputSchema = longTaskSchema(),
            category = McpToolCategory.Bds
        ),
        McpToolDef(
            name = "list_bds_addons",
            description = "扫描官方 BDS 服务器的行为包（behavior_packs）与资源包（resource_packs），返回各包 UUID、名称、版本、作用域、启用状态、问题诊断及未导入的 .mcpack/.mcaddon 压缩包。",
            inputSchema = schema(
                "server" to strProp("可选：BDS 服务器名称/目录名；缺省为当前活动服务器")
            ),
            category = McpToolCategory.Bds
        ),
        McpToolDef(
            name = "toggle_bds_addon",
            description = "在官方 BDS 服务器的当前世界注册表（world_behavior_packs.json / world_resource_packs.json）中启用或停用指定附加包。服务器运行中会被拒绝。",
            inputSchema = schema(
                "uuid" to strProp("附加包的 header.uuid（见 list_bds_addons）"),
                "kind" to strProp("包类型：behavior 或 resource"),
                "enabled" to boolProp("true 为启用，false 为停用"),
                "server" to strProp("可选：BDS 服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("uuid", "kind", "enabled")
            ),
            category = McpToolCategory.Bds
        ),
        McpToolDef(
            name = "list_bds_versions",
            description = "查询官方 BDS 可安装版本清单（合并官方最新直链、远端 SHA-256 清单与内置历史清单），返回当前服务器版本与最新稳定/预览版。",
            inputSchema = schema(
                "channel" to strProp("可选：频道过滤：all（默认）/ stable / preview"),
                "limit" to intProp("可选：最多返回版本数，1-100（默认 25）"),
                "force_refresh" to boolProp("可选：是否跳过缓存强制刷新（默认 false）"),
                "server" to strProp("可选：BDS 服务器名称/目录名；缺省为当前活动服务器")
            ),
            category = McpToolCategory.Bds
        ),
        McpToolDef(
            name = "update_bds_core",
            description = "安全更换官方 BDS 核心版本（升级/降级/重装）：自动先备份世界与配置，下载并校验包完整性，保留旧核心并在失败时回滚。服务器运行中会被拒绝，必须传 confirm=true。走后台任务。",
            inputSchema = longTaskSchema(
                "version" to strProp("目标 BDS 版本号（见 list_bds_versions，或传 latest_stable / latest_preview）"),
                "confirm" to boolProp("必须为 true 才真正执行换版"),
                "server" to strProp("可选：BDS 服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("version", "confirm")
            ),
            category = McpToolCategory.Bds
        ),

        // ── 运行环境与依赖 ──────────────────────────────────────
        McpToolDef(
            name = "get_runtime_info",
            description = "运行环境总览：原生运行时是否就绪、三套 Java 来源（Termux / Fcl / Proot）各版本的安装与可用性诊断、PRoot 发行版容器状态（Focal/Jammy）、BDS 环境状态、已装 PHP、依赖步骤状态、关键原生命令、下载源与空间信息。",
            inputSchema = schema(),
            category = McpToolCategory.Runtime
        ),
        McpToolDef(
            name = "select_java",
            description = "直接切换默认 Java 运行时（支持已安装的 Termux / Fcl / Proot 各版本），无需通过界面逐项点击。",
            inputSchema = schema(
                "version" to strProp("Java 版本：8 / 11 / 17 / 21 / 25（也接受 Java25 写法）"),
                "vendor" to strProp("可选：Termux / Fcl / Proot（缺省 Termux）"),
                "distro" to strProp("可选：当 vendor=Proot 时指定发行版 Focal / Jammy"),
                required = listOf("version")
            ),
            category = McpToolCategory.Runtime
        ),
        McpToolDef(
            name = "install_java",
            description = "安装指定的 Java 运行时并在成功后自动切换为默认 Java。支持三套来源：vendor=Termux（11/17/21/25，纯 Kotlin APT + liblaunch.so，含完整 JDK 支持 javac/jar/javap）、vendor=Fcl（17/21/25，原生 JRE 自带 IPv6）、vendor=Proot（Ubuntu 容器 glibc JDK，Focal 提供 8/11/17，Jammy 提供 11/17/21）。首次安装耗时几分钟，走后台任务。",
            inputSchema = longTaskSchema(
                "version" to strProp("Java 版本：8 / 11 / 17 / 21 / 25（也接受 Java17 写法；注意 Java 8 仅由 vendor=Proot, distro=Focal 提供）"),
                "vendor" to strProp("可选：Termux / Fcl / Proot（缺省 Termux）"),
                "distro" to strProp("可选：当 vendor=Proot 时指定发行版 Focal / Jammy（缺省使用配置中的 prootDistro）"),
                required = listOf("version")
            ),
            category = McpToolCategory.Runtime
        ),
        McpToolDef(
            name = "remove_java",
            description = "卸载指定来源、指定版本的 Java 运行时（PRoot 来源可指定 distro 精确卸载容器内单个 JDK）。服务器运行中会被拒绝。必须显式传 confirm=true。",
            inputSchema = schema(
                "version" to strProp("Java 版本：8 / 11 / 17 / 21 / 25"),
                "vendor" to strProp("可选：Termux / Fcl / Proot（缺省 Termux）"),
                "distro" to strProp("可选：vendor=Proot 时的发行版 Focal / Jammy"),
                "confirm" to boolProp("必须为 true 才真正执行卸载"),
                required = listOf("version", "confirm")
            ),
            category = McpToolCategory.Runtime
        ),
        McpToolDef(
            name = "reinstall_java",
            description = "重装修复指定 Java 运行时（支持 Termux / Fcl / Proot 三个来源）。耗时较长，走后台任务。",
            inputSchema = longTaskSchema(
                "version" to strProp("可选：Java 版本；缺省用当前所选版本"),
                "vendor" to strProp("可选：Termux / Fcl / Proot；缺省用当前所选来源"),
                "distro" to strProp("可选：vendor=Proot 时的发行版 Focal / Jammy；缺省用当前所选发行版")
            ),
            category = McpToolCategory.Runtime
        ),
        McpToolDef(
            name = "delete_proot_container",
            description = "删除整个 PRoot Ubuntu 发行版容器（Focal 或 Jammy）以释放空间。服务器运行中会被拒绝。必须显式传 confirm=true。",
            inputSchema = schema(
                "distro" to strProp("PRoot 发行版：Focal（Ubuntu 20.04）或 Jammy（Ubuntu 22.04）"),
                "confirm" to boolProp("必须为 true 才真正删除整个容器"),
                required = listOf("distro", "confirm")
            ),
            category = McpToolCategory.Runtime
        ),
        McpToolDef(
            name = "install_php",
            description = "安装 PHP 运行时（PocketMine-MP 服务端用，基于 libphploader.so）。走后台任务，用 get_job 轮询。",
            inputSchema = longTaskSchema(
                "version" to strProp("可选：PHP 版本，当前只有 Php82")
            ),
            category = McpToolCategory.Runtime
        ),
        McpToolDef(
            name = "remove_php",
            description = "卸载 PHP 运行时。服务器运行中会被拒绝。",
            inputSchema = schema(
                "version" to strProp("可选：PHP 版本，当前只有 Php82")
            ),
            category = McpToolCategory.Runtime
        ),
        McpToolDef(
            name = "install_dependencies",
            description = "一键安装运行依赖（通过纯 Kotlin APT 安装 Forge/NeoForge 所需字体运行库并校验内置 PRoot）。服务器运行中会被拒绝。走后台任务。",
            inputSchema = longTaskSchema(),
            category = McpToolCategory.Runtime
        ),
        McpToolDef(
            name = "remove_dependencies",
            description = "清除已安装的字体运行库与原生 APT 记录，用于重装或故障恢复测试。服务器运行中会被拒绝。必须显式传 confirm=true。",
            inputSchema = schema(
                "confirm" to boolProp("必须为 true 才真正执行清除"),
                required = listOf("confirm")
            ),
            category = McpToolCategory.Runtime
        ),
        McpToolDef(
            name = "install_apt_package",
            description = "安装 APT 软件包：container=proot（默认）在 Ubuntu PRoot 容器内运行 apt-get install（可真实运行命令行工具）；container=native 通过纯 Kotlin APT 将 Termux 包解包到原生运行时目录（仅推荐用于共享库/字体，Android 14+ W^X 下不可直接执行宿主解包的 ELF）。走后台任务。",
            inputSchema = longTaskSchema(
                "packages" to strProp("要安装的包名，数组或逗号分隔字符串，例如 [\"curl\",\"unzip\"]"),
                "container" to strProp("可选：proot（默认，Ubuntu 容器内真实安装）或 native（纯 Kotlin APT 到 native-runtime）"),
                "distro" to strProp("可选：container=proot 时指定 Focal / Jammy（缺省使用配置所选）"),
                required = listOf("packages")
            ),
            category = McpToolCategory.Runtime
        ),
        McpToolDef(
            name = "repair_runtime",
            description = "修复运行环境。target 取值：auto（自动修复当前所选 Java 与字体）、refresh（刷新原生 Shell rc 与字体配置）、jvm（校验并修复当前 JDK 与证书库）、truststore（深度检查并重建 Java cacerts 根证书库）、fonts（修复字体配置与字体包）、bootstrap（重建 native-runtime 目录骨架）。走后台任务。",
            inputSchema = longTaskSchema(
                "target" to strProp("修复目标：auto（默认）/ refresh / jvm / truststore / fonts / bootstrap")
            ),
            category = McpToolCategory.Runtime
        ),
        McpToolDef(
            name = "check_command",
            description = "检查某个命令（如 java、proot、php、sh、frpc）在原生运行环境中是否可用；不可用时返回详细环境诊断。",
            inputSchema = schema(
                "command" to strProp("命令名，例如 java、proot、php、frpc"),
                required = listOf("command")
            ),
            category = McpToolCategory.Runtime
        ),
        McpToolDef(
            name = "set_download_mirror",
            description = "切换 GitHub/核心/运行环境的下载源。切换后下一次下载生效。",
            inputSchema = schema(
                "mirror" to strProp("镜像枚举名：Auto / Gitee / GhProxy / GhproxyNet / Nxnow / GhProxyEu / Blfrp / Ghfast / GitHub"),
                required = listOf("mirror")
            ),
            category = McpToolCategory.Runtime
        ),
        McpToolDef(
            name = "set_apt_mirror",
            description = "切换纯 Kotlin APT 软件源（JDK/字体依赖包下载源），若独立 Termux 环境已安装也会同步重写其 sources.list。",
            inputSchema = schema(
                "mirror" to strProp("镜像枚举名：Tuna / Huawei / Ustc / Aliyun / Nju / Hust / Bfsu / Zju"),
                required = listOf("mirror")
            ),
            category = McpToolCategory.Runtime
        ),

        // ── 日志与诊断 ──────────────────────────────────────────
        McpToolDef(
            name = "run_diagnostics",
            description = "执行完整非破坏性健康体检（与 App「环境诊断」页同源）：检查原生运行时、所选 Java、PRoot 容器、必需命令、字体、BDS 环境、当前服务器入口文件、存储空间、端口连通性与最新崩溃报告。",
            inputSchema = schema(
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器")
            ),
            category = McpToolCategory.Diagnostics
        ),
        McpToolDef(
            name = "get_crash_insight",
            description = "获取结构化崩溃分析报告（与 App 崩溃弹窗「分析」页同源）：根因、置信度、证据行号、可执行修复步骤、知识来源与相似历史案例。crash_id 缺省取最新一份报告。",
            inputSchema = schema(
                "crash_id" to strProp("可选：崩溃报告 id 或文件名（如 crash_20260101_101500），缺省为最新一份")
            ),
            category = McpToolCategory.Diagnostics
        ),
        McpToolDef(
            name = "list_crash_reports",
            description = "列出应用侧崩溃/安装失败报告（home/crash-logs/）以及目标服务器的 MC 原生崩溃报告（crash-reports/）。",
            inputSchema = schema(
                "server" to strProp("可选：用于扫描原生 crash-reports/ 的服务器；缺省为当前活动服务器")
            ),
            category = McpToolCategory.Diagnostics
        ),
        McpToolDef(
            name = "read_crash_report",
            description = "读取指定崩溃报告或安装失败现场日志的完整文本内容。",
            inputSchema = schema(
                "file_name" to strProp("报告文件名（来自 list_crash_reports）"),
                "source" to strProp("可选：报告来源 app（默认，home/crash-logs/）或 native（服务器 crash-reports/）"),
                "max_bytes" to intProp("可选：最大返回字节数，1024-524288（默认 262144）"),
                "server" to strProp("可选：当 source=native 时指定服务器；缺省为当前活动服务器"),
                required = listOf("file_name")
            ),
            category = McpToolCategory.Diagnostics
        ),
        McpToolDef(
            name = "get_app_log",
            description = "读取应用自身的运行日志（Bootstrap、安装、Java/PHP、修复流程的输出都在这里）。",
            inputSchema = schema(
                "lines" to intProp("返回末尾行数，1-2000（默认 200）")
            ),
            category = McpToolCategory.Diagnostics
        ),
        McpToolDef(
            name = "clear_app_log",
            description = "清空应用日志。开始一轮测试前调用，可以让之后的日志只包含本次操作。",
            inputSchema = schema(),
            category = McpToolCategory.Diagnostics
        ),
        McpToolDef(
            name = "get_last_run_log",
            description = "读取上一次服务端启动的完整会话日志（服务端进程的原始输出，含堆栈），重启后仍可读。",
            inputSchema = schema(
                "max_bytes" to intProp("最多返回字节数，1024-4194304（默认 262144）")
            ),
            category = McpToolCategory.Diagnostics
        ),
        McpToolDef(
            name = "get_device_info",
            description = "设备与进程信息：Android 版本、ABI、CPU 核数、设备内存、应用数据分区剩余空间、堆上限与内存页大小。",
            inputSchema = schema(),
            category = McpToolCategory.Diagnostics
        ),
        McpToolDef(
            name = "check_port",
            description = "检查某个端口是否可连通（支持 TCP 握手与 Bedrock UDP RakNet Ping 探测）。",
            inputSchema = schema(
                "port" to intProp("端口号，1-65535"),
                "host" to strProp("可选：主机地址（默认 127.0.0.1；可填局域网 IP）"),
                "protocol" to strProp("可选：tcp（默认）或 udp（用于基岩版 RakNet Ping 探测）"),
                "timeout_ms" to intProp("连接超时毫秒数，200-10000（默认 1500）"),
                required = listOf("port")
            ),
            category = McpToolCategory.Diagnostics
        ),
        McpToolDef(
            name = "http_probe",
            description = "从本机发起一次 HTTP/HTTPS 请求并返回状态码、响应头与前 4KB 响应体。支持 GET/HEAD/POST/PUT/DELETE/OPTIONS，明文 http:// 走裸 socket 绕开 Android 明文策略限制。",
            inputSchema = schema(
                "url" to strProp("完整的 http/https URL"),
                "method" to strProp("可选：请求方法，默认 GET"),
                "body" to strProp("可选：请求体（PUT/POST 时以 JSON 发送）"),
                "timeout_ms" to intProp("超时毫秒数，500-60000（默认 10000）"),
                required = listOf("url")
            ),
            category = McpToolCategory.Diagnostics
        ),

        // ── 网络与自动化 ────────────────────────────────────────
        McpToolDef(
            name = "get_tunnel_status",
            description = "查询所有内网穿透通道状态（FRP 多配置实例、Playit.gg、STUN 直连、EasyTier 虚拟局域网），包括公网地址、连接数、流量统计与已配置 FRP 方案摘要（不含敏感令牌）。",
            inputSchema = schema(),
            category = McpToolCategory.NetworkAutomation
        ),
        McpToolDef(
            name = "control_tunnel",
            description = "启动或停止指定内网穿透通道（frp / playit / stun / easytier / all）。启动 frp 时可指定 profile_id（缺省使用当前激活配置）；会自动刷新并对齐真实游戏端口。",
            inputSchema = schema(
                "action" to strProp("操作：start 或 stop"),
                "lane" to strProp("通道：frp / playit / stun / easytier / all（stop 支持 all）"),
                "profile_id" to strProp("可选：当 lane=frp 时指定 FRP 配置 id（见 get_tunnel_status）"),
                required = listOf("action", "lane")
            ),
            category = McpToolCategory.NetworkAutomation
        ),
        McpToolDef(
            name = "list_automation_tasks",
            description = "列出应用中已配置的自动化任务（定时或事件触发），包括启用状态、动作类型、触发条件、下次运行时间、上次执行结果与运行次数。",
            inputSchema = schema(),
            category = McpToolCategory.NetworkAutomation
        ),
        McpToolDef(
            name = "run_automation_task",
            description = "立即手动执行一条自动化任务（与自动化页「立即执行」同源，会校验前置条件并记录执行历史）。走后台任务。",
            inputSchema = longTaskSchema(
                "task_id" to strProp("自动化任务 ID（见 list_automation_tasks）"),
                required = listOf("task_id")
            ),
            category = McpToolCategory.NetworkAutomation
        ),
        McpToolDef(
            name = "toggle_automation_task",
            description = "启用或停用一条自动化任务，并立即持久化且重排系统闹钟。",
            inputSchema = schema(
                "task_id" to strProp("自动化任务 ID（见 list_automation_tasks）"),
                "enabled" to boolProp("true 为启用，false 为停用"),
                required = listOf("task_id", "enabled")
            ),
            category = McpToolCategory.NetworkAutomation
        ),
        McpToolDef(
            name = "create_automation_task",
            description = "创建一条新的自动化任务（定时或事件驱动），自动计算下次执行时间、持久化并注册系统闹钟。",
            inputSchema = schema(
                "name" to strProp("任务名称"),
                "type" to strProp("动作类型：StartServer / StopServer / RestartServer / WorldBackup / CustomBackup / FullBackup / WebDavSync / BroadcastMessage / CustomCommand / SaveWorld / OptimizeChunks / CleanLogs / StartTunnel / StopTunnel / SendNotification"),
                "trigger_type" to strProp("可选：触发方式：Schedule（默认）/ OnServerReady / OnServerStopped / OnServerCrash / OnPlayerJoin / OnServerEmpty / OnLowTps / OnThermalThrottle"),
                "thermal_min_level" to intProp("可选：温控触发最低等级（trigger_type=OnThermalThrottle 时：2=中度、3=严重、4=临界，默认 2）"),
                "frequency" to strProp("可选：定时频率（trigger_type=Schedule 时）：Interval（默认）/ EveryXDays / WeeklyDays / CustomCron / Once"),
                "interval_minutes" to intProp("可选：间隔分钟数（frequency=Interval，默认 360）"),
                "hour" to intProp("可选：执行小时 0-23（默认 4）"),
                "minute" to intProp("可选：执行分钟 0-59（默认 0）"),
                "day_interval" to intProp("可选：每 N 天（frequency=EveryXDays，默认 1）"),
                "days_of_week" to strProp("可选：周几列表，逗号分隔 1-7（1=周日..7=周六，frequency=WeeklyDays 时）"),
                "cron" to strProp("可选：5 段式 Cron 表达式（frequency=CustomCron 时）"),
                "command" to strProp("可选：广播文本、控制台命令或通知内容"),
                "retention_count" to intProp("可选：备份保留份数（0=全部保留，默认 5）"),
                "server_condition" to strProp("可选：前置条件：Any（默认）/ OnlyWhenRunning / OnlyWhenStopped / OnlyWhenPlayersOnline / OnlyWhenNoPlayers"),
                "enabled" to boolProp("可选：创建后是否立即启用（默认 true）"),
                required = listOf("name", "type")
            ),
            category = McpToolCategory.NetworkAutomation
        ),
        McpToolDef(
            name = "update_automation_task",
            description = "修改一条已有自动化任务的名称、动作、触发频率、命令或条件，立即持久化并重排系统闹钟。",
            inputSchema = schema(
                "task_id" to strProp("自动化任务 ID（见 list_automation_tasks）"),
                "name" to strProp("可选：新名称"),
                "type" to strProp("可选：新动作类型"),
                "trigger_type" to strProp("可选：新触发方式（Schedule / OnServerReady / OnServerStopped / OnServerCrash / OnPlayerJoin / OnServerEmpty / OnLowTps / OnThermalThrottle）"),
                "thermal_min_level" to intProp("可选：温控触发最低等级（2=中度、3=严重、4=临界）"),
                "frequency" to strProp("可选：新定时频率"),
                "interval_minutes" to intProp("可选：间隔分钟数"),
                "hour" to intProp("可选：执行小时 0-23"),
                "minute" to intProp("可选：执行分钟 0-59"),
                "day_interval" to intProp("可选：每 N 天"),
                "days_of_week" to strProp("可选：周几列表（逗号分隔 1-7）"),
                "cron" to strProp("可选：5 段式 Cron 表达式"),
                "command" to strProp("可选：广播文本/自定义命令/通知正文"),
                "retention_count" to intProp("可选：备份保留份数"),
                "server_condition" to strProp("可选：前置条件"),
                "enabled" to boolProp("可选：是否启用"),
                required = listOf("task_id")
            ),
            category = McpToolCategory.NetworkAutomation
        ),
        McpToolDef(
            name = "delete_automation_task",
            description = "删除一条自动化任务并重排系统闹钟。必须显式传 confirm=true。",
            inputSchema = schema(
                "task_id" to strProp("自动化任务 ID（见 list_automation_tasks）"),
                "confirm" to boolProp("必须为 true 才真正执行删除"),
                required = listOf("task_id", "confirm")
            ),
            category = McpToolCategory.NetworkAutomation
        ),
        McpToolDef(
            name = "get_ftp_status",
            description = "查询应用内置 FTP 文件服务的运行状态、端口、读写权限、匿名开关与当前保存的用户名（不含密码）。",
            inputSchema = schema(),
            category = McpToolCategory.NetworkAutomation
        ),
        McpToolDef(
            name = "control_ftp",
            description = "启动或停止应用内置 FTP 文件服务（根目录为统一服务器根目录）。启动时可选覆盖端口、可写开关、匿名模式与账密。",
            inputSchema = schema(
                "action" to strProp("操作：start 或 stop"),
                "port" to intProp("可选：监听端口 1024-65535（默认读取当前保存配置，缺省 2121）"),
                "writable" to boolProp("可选：是否允许客户端上传/修改/删除（默认读取当前配置）"),
                "anonymous" to boolProp("可选：是否启用匿名登录（默认读取当前配置，通常为 false）"),
                "username" to strProp("可选：非匿名模式下的用户名"),
                "password" to strProp("可选：非匿名模式下的密码"),
                "ipv6" to boolProp("可选：是否监听 IPv6 双栈（默认 true）"),
                required = listOf("action")
            ),
            category = McpToolCategory.NetworkAutomation
        ),
        McpToolDef(
            name = "control_web_admin",
            description = "查询或启停应用内置 Web 管理面板（支持 status / start / stop；status 返回运行状态、端口、免 PIN 只读状态、活跃会话数与面板独立隧道状态；绝不读取或修改 PIN）。",
            inputSchema = schema(
                "action" to strProp("操作：status（默认）/ start / stop"),
                "allow_lan" to boolProp("可选：action=start 时是否允许局域网/Tailscale 访问（默认沿用当前配置）"),
                "guest_status" to boolProp("可选：action=start 时是否允许免 PIN 只读查看状态（默认沿用当前配置）")
            ),
            category = McpToolCategory.NetworkAutomation
        ),

        // ── 应用配置与任务 ──────────────────────────────────────
        McpToolDef(
            name = "get_config",
            description = "读取应用配置（端口镜像、堆内存、自动重启、所选运行时/发行版、备份策略与自定义范围、WebDAV 同步计划摘要、Web 管理面板状态、下载源、待机唤醒等）。注意：出于安全，MCP 令牌、WebDAV 密码与 Web 管理面板 PIN 绝不在此暴露。",
            inputSchema = schema(),
            category = McpToolCategory.ConfigJobs
        ),
        McpToolDef(
            name = "set_config",
            description = "修改一项应用配置并立即持久化。可写键：localPort, maxHeapMb, mobileJvmOptimizationsEnabled, autoRestartOnCrash, selectedJavaVendor, selectedJavaVersion, prootDistro, selectedPhpVersion, runtimeKind, jvmFlavor, autoBackupIntervalMin, autoBackupType, backupScopeItems, maxSnapshots, stopAutoBackup, webDavScheduleMode, webDavSyncIntervalMinutes, webDavDailyHour, webDavDailyMinute, webDavKeepCount, webDavWifiOnly, webAdminGuestStatusEnabled, standbyAutoWakeEnabled, downloadMirror, aptMirror, keepWifiLock, keepCpuWakelock, keepScreenOnWhileRunning, keepStatusOverlay, skipStartupProgress, advancedCustomCommandEnabled, advancedCustomCommand。",
            inputSchema = schema(
                "key" to strProp("配置键名"),
                "value" to strProp("新值（统一用字符串或对应标量传，布尔支持 true/false）"),
                required = listOf("key", "value")
            ),
            category = McpToolCategory.ConfigJobs
        ),
        McpToolDef(
            name = "list_core_versions",
            description = "查询某个服务端核心可用的版本列表（实时向上游 API 拉取）。用 create_server 之前先用它确认版本号写法。",
            inputSchema = schema(
                "core" to strProp("核心类型：Paper / Purpur / Leaves / Leaf / Spigot / CraftBukkit / Fabric / Forge / NeoForge / Quilt / Vanilla / Velocity / BungeeCord / PowerNukkitX / PocketMine / Allay / Bds"),
                "limit" to intProp("最多返回多少个版本（默认 60，上限 400）"),
                required = listOf("core")
            ),
            category = McpToolCategory.ConfigJobs
        ),
        McpToolDef(
            name = "wait_for_server",
            description = "阻塞轮询直到服务器状态满足条件，然后返回。condition 取值：ready（已启动完成）/ running（进程在跑）/ stopped（已停止）/ failed（启动失败）/ phase:<阶段名>。等待 ready/running 时若服务器崩溃或异常退出会自动快速失败并附带最后 25 行日志。命中 ready/running 后默认静默 2000ms 避开控制台 NPE 窗口。",
            inputSchema = schema(
                "condition" to strProp("等待条件，默认 ready"),
                "timeout_sec" to intProp("超时秒数，1-1800（默认 180）"),
                "poll_ms" to intProp("轮询间隔毫秒，200-10000（默认 1000）"),
                "settle_ms" to intProp("命中 ready/running 后的静默期毫秒，0-15000（默认 2000；0 = 不等）")
            ),
            category = McpToolCategory.ConfigJobs
        ),
        McpToolDef(
            name = "wait_for_log",
            description = "阻塞轮询服务端日志直到出现匹配正则的行，返回匹配到的行。",
            inputSchema = schema(
                "pattern" to strProp("正则表达式，例如 'Done \\\\(.*\\\\)! For help'"),
                "timeout_sec" to intProp("超时秒数，1-1800（默认 120）"),
                "ignore_case" to boolProp("是否忽略大小写（默认 false）"),
                "poll_ms" to intProp("轮询间隔毫秒，200-10000（默认 1000）"),
                "server" to strProp("可选：服务器名称/目录名；缺省为当前活动服务器"),
                required = listOf("pattern")
            ),
            category = McpToolCategory.ConfigJobs
        ),
        McpToolDef(
            name = "get_job",
            description = "查询一个后台任务的进度：状态（running/succeeded/failed）、耗时、日志尾部。",
            inputSchema = schema(
                "job_id" to strProp("任务 id，形如 job-3"),
                "lines" to intProp("返回日志末尾行数，0-500（默认 200）"),
                required = listOf("job_id")
            ),
            category = McpToolCategory.ConfigJobs
        ),
        McpToolDef(
            name = "list_jobs",
            description = "列出最近的后台任务（最新的在前），用于确认任务进度或是否有任务还在跑。",
            inputSchema = schema(),
            category = McpToolCategory.ConfigJobs
        )
    )

    // ── schema 构建辅助 ─────────────────────────────────────────

    private fun schema(vararg properties: Pair<String, JsonObject>, required: List<String> = emptyList()): JsonObject =
        buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                properties.forEach { (name, prop) -> put(name, prop) }
            })
            if (required.isNotEmpty()) {
                put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
            }
        }

    private fun longTaskSchema(
        vararg properties: Pair<String, JsonObject>,
        required: List<String> = emptyList()
    ): JsonObject = schema(
        *properties,
        "wait" to boolProp("是否在本调用内等待任务完成（默认 false：立即返回 job id，用 get_job 轮询）"),
        "timeout_sec" to intProp("wait=true 时的等待上限秒数，5-3600（默认 600）"),
        required = required
    )

    private fun strProp(description: String): JsonObject = buildJsonObject {
        put("type", "string")
        put("description", description)
    }

    private fun intProp(description: String): JsonObject = buildJsonObject {
        put("type", "integer")
        put("description", description)
    }

    private fun boolProp(description: String): JsonObject = buildJsonObject {
        put("type", "boolean")
        put("description", description)
    }

    private fun objProp(description: String): JsonObject = buildJsonObject {
        put("type", "object")
        put("description", description)
    }

    private fun strArrayProp(description: String): JsonObject = buildJsonObject {
        put("type", "array")
        put("items", buildJsonObject { put("type", "string") })
        put("description", description)
    }

    private fun editsArrayProp(description: String): JsonObject = buildJsonObject {
        put("type", "array")
        put("items", buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                put("old_text", strProp("要匹配的精确原文本"))
                put("new_text", strProp("替换后的新文本"))
            })
            put("required", buildJsonArray {
                add(JsonPrimitive("old_text"))
                add(JsonPrimitive("new_text"))
            })
        })
        put("description", description)
    }
}
