package com.mineserve.mobile.ui

/**
 * 终端显示层日志汉化（仅改变显示，不修改原始日志数据）。
 *
 * 规则分四档、按优先级执行：
 *  1. 结构化摘要翻译（summaryRegexRules）：提取关键参数（耗时/版本/端口/数量等）生成准确中文摘要，并附原文
 *  2. 整行/摘要翻译（fullLineRules）：命中高频核心/错误语句后输出中文摘要，并附原文
 *  3. 正则/短语行内替换（inlineRegexRules、phraseRules）：保留时间戳、线程前缀、玩家名等上下文
 *  4. 级别前缀标注：识别 Java / BDS / Allay / Log4j / 原生日志的 ERROR / FATAL / SEVERE / WARN 标签并加中文前缀
 */
object TerminalLogTranslator {

    private val LEVEL_ERROR_RE = Regex(
        """(?:\[(?:[^\]]*/)?(?:ERROR|FATAL|SEVERE)\]|\[\d{4}-\d{2}-\d{2}[^\]]*\s(?:ERROR|FATAL)\]|\[\d{2}:\d{2}:\d{2}\s+(?:ERROR|FATAL|SEVERE)\]|^\s*(?:ERROR|FATAL|SEVERE):)""",
        RegexOption.IGNORE_CASE
    )
    private val LEVEL_WARN_RE = Regex(
        """(?:\[(?:[^\]]*/)?(?:WARN|WARNING)\]|\[\d{4}-\d{2}-\d{2}[^\]]*\s(?:WARN|WARNING)\]|\[\d{2}:\d{2}:\d{2}\s+(?:WARN|WARNING)\]|^\s*(?:WARN|WARNING):)""",
        RegexOption.IGNORE_CASE
    )
    private val ALREADY_TAGGED_PREFIX_RE = Regex("""^(?:错误|警告|信息|调试)：""")
    private val APP_LOG_PREFIX_RE = Regex(
        """^\[(?:bds|startMc|bootstrap|download|import|auto|repair|core|stun|playit|probe|crash|tunnel|termux-env|version|install|ca)\]\s*""",
        RegexOption.IGNORE_CASE
    )

    fun translate(line: String): String {
        if (line.isBlank()) return line
        // 应用自身已输出中文的内部日志直接透传，避免其中提及英文关键词（如 "Starting Server"）时被二次误翻
        if (APP_LOG_PREFIX_RE.containsMatchIn(line) && line.any { it in '\u4E00'..'\u9FFF' }) {
            return line
        }

        // ── 1. 结构化摘要翻译（保留关键参数 + 附原文） ──────────────
        for ((rx, builder) in summaryRegexRules) {
            val match = rx.find(line)
            if (match != null) {
                return "${builder(match)}\n  原文: $line"
            }
        }

        // ── 2. 整行 / 摘要级翻译（附原文） ─────────────────────────
        for ((pattern, chinese) in fullLineRules) {
            if (line.contains(pattern, ignoreCase = true)) {
                return "$chinese\n  原文: $line"
            }
        }

        // ── 3. 行内正则替换（保留时间戳、前缀、玩家名等上下文） ───────
        for ((rx, replacement) in inlineRegexRules) {
            if (rx.containsMatchIn(line)) {
                return rx.replace(line, replacement)
            }
        }

        // ── 4. 短语替换（保留上下文） ──────────────────────────────
        for ((from, to) in phraseRules) {
            if (line.contains(from, ignoreCase = true)) {
                return line.replace(from, to, ignoreCase = true)
            }
        }

        // ── 5. 日志级别前缀标注（覆盖 Java/BDS/Allay/Log4j 常见格式） ─
        if (!ALREADY_TAGGED_PREFIX_RE.containsMatchIn(line)) {
            if (LEVEL_ERROR_RE.containsMatchIn(line)) {
                return "错误：$line\n  原文: $line"
            }
            if (LEVEL_WARN_RE.containsMatchIn(line)) {
                return "警告：$line\n  原文: $line"
            }
        }
        return line
    }

    /**
     * 单行紧凑汉化：用于仅有 1 行空间的预览条（如下载日志预览、隧道副标题），
     * 去除 `\n  原文: ...` 换行后缀，避免单行省略号截断翻译结果。
     */
    fun translateSingleLine(line: String): String {
        val translated = translate(line)
        val nl = translated.indexOf('\n')
        return if (nl >= 0) translated.substring(0, nl) else translated
    }

    /** 结构化摘要规则：命中后保留关键参数并附加原文 */
    private val summaryRegexRules: List<Pair<Regex, (MatchResult) -> String>> = listOf(
        // Java / Paper / Spigot / Fabric 启动完成（保留耗时）
        Regex("""Done\s*\(([\d.]+s)\)!?""", RegexOption.IGNORE_CASE) to { m ->
            "服务端已启动完成（耗时 ${m.groupValues[1]}）"
        },
        // Java 服务端版本号
        Regex("""Starting minecraft server version\s+([^\r\n]+)""", RegexOption.IGNORE_CASE) to { m ->
            "正在启动 Minecraft 服务端（版本 ${m.groupValues[1].trim()}）"
        },
        // Java 服务端监听端口
        Regex("""Starting Minecraft server on\s+([^\r\n]+)""", RegexOption.IGNORE_CASE) to { m ->
            "正在监听服务端地址：${m.groupValues[1].trim()}"
        },
        // Fabric / Quilt 加载器
        Regex("""Loading Minecraft\s+([^\s]+)\s+with\s+(Fabric|Quilt)\s+Loader\s+([^\s]+)""", RegexOption.IGNORE_CASE) to { m ->
            "正在使用 ${m.groupValues[2]} 加载器 ${m.groupValues[3]} 加载 Minecraft ${m.groupValues[1]}"
        },
        // 出生点准备百分比
        Regex("""Preparing spawn area:\s*(\d+%)""", RegexOption.IGNORE_CASE) to { m ->
            "正在准备出生点区域：${m.groupValues[1]}"
        },
        // 世界加载
        Regex("""Preparing level\s+"([^"]+)"""", RegexOption.IGNORE_CASE) to { m ->
            "正在加载世界「${m.groupValues[1]}」"
        },
        // 维度出生区域
        Regex("""Preparing start region for dimension\s+([^\r\n]+)""", RegexOption.IGNORE_CASE) to { m ->
            "正在准备维度 ${m.groupValues[1].trim()} 的出生区域"
        },
        // 准备耗时
        Regex("""Time elapsed:\s*(\d+)\s*ms""", RegexOption.IGNORE_CASE) to { m ->
            "阶段耗时：${m.groupValues[1]} 毫秒"
        },
        // 模组 / 插件 / 配方 / 进度 / 资源包数量
        Regex("""Loading\s+(\d+)\s+mods:""", RegexOption.IGNORE_CASE) to { m ->
            "正在加载 ${m.groupValues[1]} 个模组"
        },
        Regex("""Loaded\s+(\d+)\s+recipes""", RegexOption.IGNORE_CASE) to { m ->
            "已加载 ${m.groupValues[1]} 个合成配方"
        },
        Regex("""Loaded\s+(\d+)\s+advancements""", RegexOption.IGNORE_CASE) to { m ->
            "已加载 ${m.groupValues[1]} 个游戏进度"
        },
        Regex("""Loaded\s+(\d+)\s+packs""", RegexOption.IGNORE_CASE) to { m ->
            "已加载 ${m.groupValues[1]} 个资源/行为包"
        },
        Regex("""Loaded\s+(\d+)\s+plugins?""", RegexOption.IGNORE_CASE) to { m ->
            "已加载 ${m.groupValues[1]} 个插件"
        },
        Regex("""Successfully executed\s+(\d+)\s+function entries""", RegexOption.IGNORE_CASE) to { m ->
            "已成功执行 ${m.groupValues[1]} 条函数指令"
        },
        // BDS 专属日志
        Regex("""IPv4 supported,\s*port:\s*(\d+)""", RegexOption.IGNORE_CASE) to { m ->
            "已启用 IPv4 监听（端口 ${m.groupValues[1]}）"
        },
        Regex("""IPv6 supported,\s*port:\s*(\d+)""", RegexOption.IGNORE_CASE) to { m ->
            "已启用 IPv6 监听（端口 ${m.groupValues[1]}）"
        },
        Regex("""Accepting clients on\s+([^\r\n]+)""", RegexOption.IGNORE_CASE) to { m ->
            "正在监听客户端连接：${m.groupValues[1].trim()}（核心仍在完成初始化）"
        },
        Regex("""Opening level\s+'([^']+)'""", RegexOption.IGNORE_CASE) to { m ->
            "正在打开世界存档「${m.groupValues[1]}」"
        },
        Regex("""(?:^|\]\s*)opening\s+(worlds/[^\r\n]+)""", RegexOption.IGNORE_CASE) to { m ->
            "正在打开世界存档「${m.groupValues[1].trim()}」"
        },
        Regex("""(?:^|\]\s*)Level Name:\s*([^\r\n]+)""", RegexOption.IGNORE_CASE) to { m ->
            "世界名称：${m.groupValues[1].trim()}"
        },
        Regex("""(?:^|\]\s*)Game mode:\s*([^\r\n]+)""", RegexOption.IGNORE_CASE) to { m ->
            "默认游戏模式：${m.groupValues[1].trim()}"
        },
        Regex("""(?:^|\]\s*)Difficulty:\s*([^\r\n]+)""", RegexOption.IGNORE_CASE) to { m ->
            "游戏难度：${m.groupValues[1].trim()}"
        },
        Regex("""(?:^|\]\s*)Version:?\s+(\d+\.\d+[^\r\n]*)""", RegexOption.IGNORE_CASE) to { m ->
            "服务端版本：${m.groupValues[1].trim()}"
        },
        // Allay / Velocity / 通用网络接口就绪
        Regex("""Network interface started at\s+([^\r\n]+)""", RegexOption.IGNORE_CASE) to { m ->
            "网络接口已启动于 ${m.groupValues[1].trim()}"
        },
        Regex("""World\s+([^\s]+)\s+is loaded""", RegexOption.IGNORE_CASE) to { m ->
            "世界「${m.groupValues[1]}」加载完成"
        },
        Regex("""Server language was set to\s+([^\r\n]+)""", RegexOption.IGNORE_CASE) to { m ->
            "服务端语言已设为 ${m.groupValues[1].trim()}"
        },
        Regex("""This server is running\s+([^\r\n]+)""", RegexOption.IGNORE_CASE) to { m ->
            "当前运行服务端：${m.groupValues[1].trim()}"
        },
        // 应用自身版本规范化日志
        Regex("""Minecraft target normalized from\s+([^\s]+)\s+to\s+([^\s]+)""", RegexOption.IGNORE_CASE) to { m ->
            "Minecraft 目标版本已规范化：${m.groupValues[1]} → ${m.groupValues[2]}"
        }
    )

    /** 整行/摘要翻译：contains 命中即整行替换（顺序即优先级，并保留原文） */
    private val fullLineRules = listOf(
        // ── 启动 / 停止 / 世界生命周期 ──────────────────────────────
        "Done (" to "服务端已启动完成",
        "Velocity has started" to "Velocity 代理端已启动完成",
        "Enabled BungeeCord" to "BungeeCord 代理端已启动完成",
        "Booting up Velocity" to "正在启动 Velocity 代理端",
        "Shutting down Velocity" to "正在关闭 Velocity 代理端",
        "Starting up Minecraft: Bedrock Edition server" to "正在启动基岩版服务端",
        "Starting Minecraft: Bedrock Edition server" to "正在启动基岩版服务端",
        "Starting minecraft server" to "正在启动 Minecraft 服务端",
        "NO LOG FILE! - setting up server logging" to "正在初始化 BDS 服务端日志系统",
        "CREATING VANILLA WORLD" to "正在创建原版世界",
        "No existing world data, creating new world" to "未检测到现有世界存档，正在创建新世界",
        "Preparing level" to "正在加载世界",
        "Preparing spawn area" to "正在准备出生点区域",
        "Preparing start region" to "正在准备出生区域",
        "Preparing spawn" to "正在准备出生点",
        "Preparing world" to "正在准备世界",
        "Building terrain" to "正在生成地形",
        "Running delayed init tasks" to "正在执行延迟初始化任务",
        "Timings Reset" to "性能统计（Timings）已重置",
        "Checking version, please wait" to "正在检查服务端版本更新，请稍候",
        "You are running the latest version" to "当前服务端已是最新版本",
        "Loading libraries, please wait" to "正在加载依赖库，请稍候",
        "Generating keypair" to "正在生成加密密钥对",
        "Using epoll channel type" to "使用 Epoll 高性能网络通道",
        "Using default channel type" to "使用默认网络通道",
        "Starting up network interface" to "正在启动网络接口",
        "Signed in to signaling service successfully" to "已成功登录信令服务",
        "Waiting for Minecraft services" to "正在连接 Minecraft 认证服务，请稍候",
        "Could not connect to Minecraft services" to "无法连接 Minecraft 认证服务（请检查网络或改用离线模式）",
        "Content logging to console is enabled" to "已启用控制台内容日志输出",
        "Content logging to disk is enabled" to "已启用磁盘内容日志记录",
        "Content logging to disk is disabled" to "磁盘内容日志已禁用",
        "No CDN config file found" to "未找到 CDN 配置文件（不影响运行）",
        "Server Telemetry is currently not enabled" to "服务端遥测未启用（正常提示，可忽略）",
        "Pack Stack -" to "已加载基岩版附加包栈",
        "Loading packs..." to "正在加载资源/行为包",
        "Server stop requested" to "已收到停止服务端请求",
        "Stopping the server" to "正在停止服务端",
        "Stopping server" to "正在停止服务端",
        "Quit correctly" to "服务端已正常退出",
        "Saving the game" to "正在保存世界",
        "Saved the game" to "世界保存完成",
        "Saved the world" to "世界保存完成",
        "All dimensions are saved" to "所有维度存档已保存",
        "Saving worlds" to "正在保存世界",
        "Saving chunks" to "正在保存区块",
        "Saving players" to "正在保存玩家数据",
        "Saving level" to "正在保存世界",
        "Flushing chunk data" to "正在写入区块数据",
        "Flushing Chunk IO" to "正在刷写区块 I/O 数据",
        "Closing Thread Pool" to "正在关闭线程池",
        "Closing threads" to "正在关闭线程",
        "Closing server" to "正在关闭服务端",
        "Shutting down" to "正在关闭",
        "Deleting level" to "正在删除世界",

        // ── 常见异常与崩溃诊断（优先于通用规则） ─────────────────────
        "You need to agree to the EULA" to "未接受 Minecraft EULA，服务端无法启动",
        "Can't keep up" to "服务器过载或卡顿（TPS 过低），请检查性能",
        "Address already in use" to "端口已被占用，服务端无法监听",
        "BindException" to "端口绑定失败（可能被占用）",
        "OutOfMemoryError" to "Java 内存不足（OutOfMemoryError）",
        "Java heap space" to "Java 堆内存不足",
        "UnsupportedClassVersionError" to "Java 版本不兼容",
        "class file version" to "class 文件版本不兼容（Java 版本过低）",
        "mod loading has failed" to "模组加载失败或版本不匹配",
        "Mixin apply failed" to "Mixin 注入失败（模组冲突或版本不匹配）",
        "Could not load plugin" to "插件加载失败",
        "Unsupported API version" to "插件 API 版本不匹配，无法加载",
        "Error while starting the server" to "启动服务端时发生错误",
        "Failed to start the minecraft server" to "Minecraft 服务端启动失败",
        "Failed to load native library" to "原生库加载失败（已回退纯 Java 实现，通常可忽略）",
        "Advanced terminal features are not available" to "当前环境不支持高级终端特性（正常提示，可忽略）",
        "Failed to start" to "启动失败",
        "You are not white-listed" to "您不在服务器白名单中，无法进入",
        "Authentication servers are down" to "Mojang 验证服务器不可用",
        "Failed to verify username" to "用户名验证失败",
        "Internal Exception" to "内部异常（网络连接中断）",
        "Connection refused" to "连接被拒绝",
        "Connection reset" to "连接被重置",
        "Timed out" to "连接超时",
        "Network is unreachable" to "网络不可达",
        "No route to host" to "无法连接到目标主机",
        "Unknown host" to "未知主机",
        "Broken pipe" to "连接已中断（Broken pipe）",
        "Permission denied" to "权限被拒绝（Permission denied）",
        "No space left on device" to "磁盘空间不足",
        "Read-only file system" to "文件系统为只读",
        "File not found" to "文件或目录不存在",
        "No such file" to "文件或目录不存在",
        "Not a directory" to "路径不是目录",
        "StackOverflowError" to "发生栈溢出（StackOverflowError）",
        "NoClassDefFoundError" to "缺少依赖类（NoClassDefFoundError）",
        "NoSuchMethodError" to "依赖方法缺失或版本不匹配",
        "Exception in thread" to "线程发生异常",
        "Caused by" to "由以下原因引起",
        "The server crashed" to "服务端已崩溃",
        "Minecraft has crashed" to "Minecraft 已崩溃",
        "Server Hang Watchdog" to "服务端卡死看门狗触发（单 Tick 耗时过长）",
        "Saving crash report" to "正在保存崩溃报告",
        "Corruption detected" to "检测到存档损坏",
        "Level is corrupt" to "世界存档已损坏，无法加载",
        "Unable to load world" to "无法加载世界",
        "Failed to load world" to "无法加载世界",

        // ── 安全与模式提示 ─────────────────────────────────────────
        "SERVER IS RUNNING IN OFFLINE/INSECURE MODE" to "警告：服务器正以离线模式（未开启正版验证）运行",
        "Server is running in offline mode" to "服务器以离线模式运行",
        "The server will make no attempt to authenticate usernames" to "服务器将不会验证玩家正版账号，请留意安全",
        "To change this, set \"online-mode\" to \"true\"" to "如需开启正版验证，请在 server.properties 中设置 online-mode=true",
        "Server permissions file permissions.yml is empty" to "权限文件 permissions.yml 为空，已忽略",
        "Whitelist has been enabled" to "白名单已启用",
        "Whitelist has been disabled" to "白名单已关闭",
        "The server is full" to "服务器已满，无法加入",
        "Server is full" to "服务器已满",

        // ── 插件 / 模组 / 依赖 / 配置 ──────────────────────────────
        "SpongePowered MIXIN Subsystem" to "已加载 SpongePowered MIXIN 注入子系统",
        "ModLauncher running" to "ModLauncher 模组引导器正在运行",
        "Reloading ResourceManager" to "正在重载资源管理器",
        "Loading plugins" to "正在加载插件",
        "Enabling plugin" to "正在启用插件",
        "Disabling plugin" to "正在停用插件",
        "Plugin already initialized" to "插件已经初始化",
        "Loaded plugin" to "插件加载完成",
        "Reload complete" to "重新加载完成",
        "Reloading" to "正在重新加载",
        "Failed to load" to "加载失败",
        "Failed to enable" to "启用失败",
        "RCON not running" to "RCON 未开启",
        "RCON running on" to "RCON 远程控制已开启",
        "Starting remote control listener" to "正在启动 RCON 远程控制监听",
        "Thread RCON Listener started" to "RCON 监听线程已启动",
        "Starting GS4 status listener" to "已启动 GS4 状态监听",
        "Started query engine" to "已启动查询引擎",
        "Server started" to "服务端已启动完成",
        "Loading server properties" to "正在加载服务端配置",
        "Loading properties" to "正在加载服务端配置",
        // contains 按列表顺序取首个命中：否定的更长规则必须排在对应 Loading 规则之前，
        // 否则 "Unloading world" 会先命中其子串 "loading world"，把卸载/关服误显示为「正在加载世界」
        "Unloading world" to "正在卸载世界",
        "Loading world" to "正在加载世界",
        "Unloading level" to "正在卸载世界",
        "Loading level" to "正在加载世界",
        "Listening on" to "正在监听地址",
        "Done loading" to "加载完成",

        // ── 隧道（frpc / playit）与应用内部英文日志 ─────────────────
        "login to server success" to "FRP 已成功登录中转服务器",
        "start proxy success" to "FRP 穿透代理启动成功",
        "start proxy error" to "FRP 穿透代理启动失败",
        "connect to server error" to "连接 FRP 服务器失败",
        "try to reconnect to server" to "正在尝试重连 FRP 服务器",
        "incoming a new work connection" to "收到新的隧道工作连接",
        "control writer is closing" to "FRP 控制通道正在关闭",
        "Forge: validating launch jar from verified library" to "Forge：正在校验启动 JAR 依赖",
        "Forge: using ServerLaunchWrapper classpath mode" to "Forge：使用 ServerLaunchWrapper 类路径启动模式",
        "verification failed; the dependency card will remain visible" to "依赖校验失败，安装卡片将保持显示",

        // ── 玩家连接与命令反馈 ─────────────────────────────────────
        "Could not connect" to "无法连接",
        "Connection lost" to "连接已丢失",
        "Login successful" to "登录成功",
        "Invalid username" to "用户名无效",
        "You have been kicked" to "您已被踢出服务器",
        "You have been banned" to "您已被服务器封禁",
        "Unknown command" to "未知命令",
        "Incorrect argument" to "命令参数错误",
        "Usage:" to "用法：",
        "No permission" to "权限不足",
        "Starting server" to "正在启动服务端"
    )

    /** 行内正则替换：保留前缀与玩家名等动态上下文 */
    private val inlineRegexRules = listOf(
        // Java 玩家进出服（兼容含 . / - 的基岩互通玩家名）
        Regex("""([^\s\[\]:]+)\s+joined the game""") to "玩家 $1 加入了游戏",
        Regex("""([^\s\[\]:]+)\s+left the game""") to "玩家 $1 离开了游戏",
        // Java & BDS 在线人数
        Regex("""There are (\d+) of a max of (\d+) players online""") to "当前在线 $1/$2 人",
        Regex("""There are (\d+)/(\d+) players online""") to "当前在线 $1/$2 人",
        // BDS 玩家连接/生成/断开
        Regex("""Player connected:\s*([^,\r\n]+),\s*xuid:\s*(\S+)""", RegexOption.IGNORE_CASE) to "玩家 $1 已连接（XUID: $2）",
        Regex("""Player Spawned:\s*([^,\r\n]+?)\s+xuid:\s*(\S+)""", RegexOption.IGNORE_CASE) to "玩家 $1 已进入世界（XUID: $2）",
        Regex("""Player disconnected:\s*([^,\r\n]+),\s*xuid:\s*(\S+)""", RegexOption.IGNORE_CASE) to "玩家 $1 已断开连接（XUID: $2）",
        // Java 玩家登录/命令/断开/进度/UUID
        Regex("""UUID of player ([^\s]+) is ([0-9a-fA-F-]+)""") to "玩家 $1 的 UUID 为 $2",
        Regex("""([^\s\[\]:]+)\[/([^\]]+)\]\s+logged in with entity id (\d+)""") to "玩家 $1（$2）已登录游戏（实体 ID: $3）",
        Regex("""([^\s\[\]:]+)\s+issued server command:\s*(.+)""") to "玩家 $1 执行了命令：$2",
        Regex("""([^\s\[\]:]+)\s+lost connection:\s*(.+)""") to "玩家 $1 断开连接：$2",
        Regex("""([^\s\[\]:]+)\s+has made the advancement \[([^\]]+)\]""") to "玩家 $1 达成了进度 [$2]",
        Regex("""([^\s\[\]:]+)\s+has completed the challenge \[([^\]]+)\]""") to "玩家 $1 完成了挑战 [$2]",
        Regex("""([^\s\[\]:]+)\s+has reached the goal \[([^\]]+)\]""") to "玩家 $1 达成了目标 [$2]"
    )

    /** 短语替换：行内替换高频英文短语 */
    private val phraseRules = listOf(
        "lost connection" to "失去连接",
        "disconnected" to "已断开连接",
        "was banned" to "被封禁",
        "was unbanned" to "已被解封",
        "was kicked" to "被踢出服务器",
        "whispers to you" to "悄悄对你说",
        "whispered to you" to "悄悄对你说",
        "moved too quickly" to "移动速度过快",
        "Illegal characters in chat" to "聊天内容包含非法字符",
        "is already connected" to "重复连接",
        "Failed to login" to "登录失败",
        "Cannot join server" to "无法加入服务器",
        "Server closed" to "服务端已关闭",
        "Autosaved" to "已自动保存",
        "Auto-saved" to "已自动保存",
        "Unable to save world" to "无法保存世界",
        "Default game type" to "默认游戏模式",
        "Spawn radius" to "出生点半径",
        "Difficulty" to "游戏难度",
        "players online" to "人在线",
        "joined the game" to "加入了游戏",
        "left the game" to "离开了游戏",
        "has joined" to "已加入服务器",
        "has left" to "已离开服务器",
        "logged in" to "已登录",
        "logged out" to "已退出登录",
        "Downloading" to "正在下载",
        "Unpacking" to "正在解包",
        "Patching" to "正在应用补丁",
        "Starting" to "正在启动",
        "Loading" to "正在加载",
        "Loaded" to "已加载",
        "Preparing" to "正在准备",
        "Stopping" to "正在停止",
        "Saving" to "正在保存",
        "Saved" to "已保存",
        "Enabled" to "已启用",
        "Disabled" to "已禁用",
        "successfully" to "成功",
        "failed" to "失败",
        "online" to "在线",
        "offline" to "离线"
    )
}
