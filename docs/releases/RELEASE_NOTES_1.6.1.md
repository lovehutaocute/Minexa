# Minexa 1.6.1 更新日志（versionCode 72）

> 汇总自 `v1.6.0`（`018e80d`）以来的全部改动（共 8 个功能/修复提交，含德语 PR #5 及其后续补全）。

① **桌面小组件全面重设计与点击反馈（移除核心/Java 切换器）**（`c6007ed`）
- **视觉重绘与深浅色语义配色**：在 `values/colors.xml` 与 `values-night/colors.xml` 新增 `widget_*` 语义化颜色令牌（修复深色模式下 `@color/indigo` 配白字对比度不足问题）；重绘 `widget_bg.xml`（22dp 圆角与描边）、`widget_refresh_icon.xml`、`widget_status_dot.xml`（默认填充改为 `@color/widget_status_stopped`，修复启动器小组件选择器预览中状态点隐形）；新增 15 个矢量图标/胶囊/徽章/波纹资源（`widget_badge_bg`、`widget_btn_danger`、`widget_btn_disabled`、`widget_card_ripple`、`widget_ic_backup`、`widget_ic_log`、`widget_ic_play`、`widget_ic_plugin`、`widget_ic_save`、`widget_ic_server`、`widget_ic_stop`、`widget_pill_bg`、`widget_pill_running`、`widget_pill_starting`、`widget_pill_stopped`），并将 `widget_btn`、`widget_btn_gray`、`widget_icon_btn` 全部升级为 `<ripple>` 按压反馈。
- **总览小组件（`widget_overview.xml`，4×1）**：左侧状态点/状态文案/在线人数，中间 4 项带标签指标胶囊（`TPS`、`内存`、`时长`、`CPU`），右侧 28dp 波纹刷新按钮，点击根布局打开 App；收紧间距并启用 `ellipsize="end"` 以适配 `250dp` 最小宽度。
- **控制台小组件（`widget_console.xml`，4×2）**：彻底移除「核心切换（◀ 核心 ▶）」与「Java 版本切换（◀ Java ▶）」两行及相关广播/函数/多语言词条（`ACTION_CORE_*`、`ACTION_JAVA_*`、`cycleCore`、`cycleJava`、`awaitConfigSaved`、`widget_console_server`、`widget_console_java`）；改为顶部只读服务器图标/名称/副标题 + 状态胶囊，分割线下方为 3 个 44dp 垂直图标操作磁贴（启动/停止[运行态切换为红色危险按钮]、保存、备份），总高度控制约 `106dp` ≤ `110dp` 最小高度。
- **事件日志与模组/插件小组件**：`widget_event_log.xml` / `widget_event_log_item.xml` 增加图标标题栏、分割线、波纹刷新按钮、胶囊时间戳与自适应状态点颜色；`widget_mod_plugin.xml` / `widget_mod_plugin_item.xml` 增加图标标题栏、分割线、刷新按钮、独立 `section_header` 分组行（消除空图标框）、圆角字母徽章与自适应状态点/副标题颜色。
- **点击反馈与线程安全修复**：`WidgetUpdater` 新增 `refreshNow`、`showToast`、`markActionBusy`、`finishAction` 与基于 `ConcurrentHashMap<String, Long>` 的 `busyDeadlines`，避免多按钮并发点击互相覆盖忙碌态，主线程 `scheduleNextExpiry` 统一按最早截止时间调度并在状态落定后自动清除 `START`/`STOP` 忙碌标记；`WidgetActionReceiver` 在派发备份前检查 `WidgetConsoleActions.isBackupRunning` 防止冲突 Toast，并校验 `McForegroundService.enqueueWidgetAction(...)`（返回 `Boolean`）结果再进入忙碌态，失败时给出明确提示；`WidgetConsoleActions` 校验 `TermuxRuntime.sendSaveWorld`（返回 `Boolean`）结果并显式重抛 `CancellationException`；`ModPluginWidgetService` 缓存签名补齐 `isSection` 与 `isEnabled`，空边界兜底时同时隐藏分组与内容行；5 种语言同步补充 `widget_metric_*`、`widget_feedback_*`（含 `save_failed` / `service_failed`）并缩短德语 `widget_metric_uptime` 为 `Zeit`。

② **AI Agent 智能助手、防死循环熔断与运行时 v1.4.9**（`6cb5ee9`）
- **动态运行时升级至 `v1.4.9`（`versionCode 17`）**：更新 `ai-agent-runtime/build.gradle.kts`、`default-tool-pack.json`（v1.4.9，15,830 B，SHA-256 `70a24725…`）、`ai-registry/releases/v1.4.9/ai-agent-runtime.dex`（478,336 B，SHA-256 `6d1862db…`）与 `ai-registry/manifest.json`（兼容 `minAppVersionCode: 70`）。
- **新增 `ToolLoopGuard` 防死循环熔断器**：针对 Agent 退化循环提供单轮硬拦截——同 URL / 同基础路径 `web_fetch` 连续 `search` 未命中或总抓取超上限时熔断；非轮询工具以完全相同参数重复调用 ≥ 3 次时拦截；`send_command` 连续盲猜无效命令、旧版 `gamerule` 名称报错（提示 MC 1.21.11+ 已改为下划线蛇形命名如 `keep_inventory`、`immediate_respawn`）或从控制台反复执行仅限玩家命令（`setspawn`/`setwarp`）时熔断。
- **执行准则与检索优化**：升级 `ContextCompactor` 与 `default-tool-pack.json` 中的 `modpack_server_setup` 建服指导（复用环境快照、预写入 `server.properties` 避免空启停服、批量并行装插件并提醒 Paper 1.21+ 内置 `spark`、一步到位 `start_server(wait=true)` / `restart_server(wait=true)`）；优化 `WebSearchCoordinator`、`DocumentChunker`、`ToolPermissionGate`、`ToolRouter` 与 `MinexaAiRuntimeEntryPoint`。
- **MCP 工具与插件管理器增强**：
  - `McpServerManager` / `McpToolCatalog` / `McpToolRunner` 新增 `search_plugins`（Modrinth 与 Hangar 并行搜索，按目标核心自动推断 `loader`，支持精确版本命中过少时自动放宽版本与回退分词查询 `modrinthFallbackQueries`）；
  - 升级 `install_plugin` 支持 4 种安装来源：Modrinth `slug`、Hangar `owner/slug`、GitHub `owner/repo`（自动解析最新 Release `.jar` 并支持 `asset_pattern` 过滤）以及 `http/https` 直链，带实时下载进度上报；
  - `start_server` / `stop_server` / `restart_server` 支持 `wait=true`、`timeout_sec` 与 `settle_ms`，`waitForCondition` 就绪时附带 `buildStartupLogHighlights`（启用插件与报错高亮摘要）；
  - `read_file` 支持 `start_line` / `end_line` 分行读取与 `clipUtf8ToMaxBytes` 安全截断（> 2MB 跳过全量行数统计）；`search_files` 支持限定单个文件路径；`set_download_mirror` 枚举新增 `Gitee`；
  - `PluginManager` 新增 `validatePluginArchive`（校验 JAR 完整性并拦截内嵌 `.jar` 的非插件 ZIP 整合包）、`compatibleModrinthLoaders` 与 `buildModrinthVersionQueries`。

③ **AI 执行态悬浮窗、环境辉光、页面重构与图标焕新**（`9cb706c`）
- **AI 实时执行快照（`AiExecutionSnapshot.kt`）**：新增 `AiLiveExecutionSnapshot` 与 `AiExecutionSnapshotMapper`，统一映射步骤进度、阶段标签、当前工具与后台任务进度、耗时及待审批高危操作状态。
- **应用内执行浮层与环境辉光**：新增 `InAppAiExecutionOverlay.kt`（支持小球态 `FloatingAiOrb`、紧凑胶囊态 `FloatingAiCompactPill` 与展开详情卡 `FloatingAiExpandedCard`）及 `AiAmbientGlowBackdrop`（`AiAmbientGlow.kt`）；在 `McApp.kt` 与 `AiAgentScreen.kt` 联动接入。
- **应用外系统悬浮窗**：新增 `AiAgentOverlayCoordinator.kt`（含可测策略 `AiOverlayVisibilityPolicy`）与 `AiAgentSystemOverlay.kt`，在 App 退后台且用户开启开关并授悬浮窗权限时按需挂载（含呼吸脉冲指示灯、耗时刷新与审批高亮），点击「打开对话」经 `MainActivity` `EXTRA_OPEN_AI_AGENT` 直达 AI 智能体页；`McApplication` 新增 `isAppForeground` 与 `openAiAgentRequest` 状态流；`AiConfigStore` 新增 `AiHostUiPrefs`（`ambientGlowEnabled`、`backgroundOverlayEnabled`）。
- **设置与界面升级**：`AiAgentSettingsSheet` 新增辉光/系统悬浮窗开关、去授权跳转与 8 秒「预览」按钮；新增 `DownloadUpstreamDetailsDialog.kt` 并在 `SettingsScreen` 添加下载策略详情入口；重构 `MoreScreen`（顶部工具计数、AI Agent 特色卡片、分组瓷砖）与 `ServerManagementScreen`（服务器档案卡、Bento 卡片与分组列表）；优化 `AiAgentScreen`、`CrashDetailsDelegate`、`DownloadMirrorDelegate`；调整 `AiRegistryConfig` `effectiveDirect` 策略。
- **应用图标焕新**：全套更新 `ic_launcher`、`ic_launcher_foreground`、`ic_launcher_round`（`mipmap-anydpi-v26` 与 `mdpi` ~ `xxxhdpi` 全部 WebP 资产）并同步更新 5 种语言文案。

④ **崩溃诊断、分享格式化与详情页重做**（`1291e22`, `3120996`）
- **新增 `CrashShareFormatter`**：解析 `.txt` 崩溃报告中的时间/会话/退出码/启动环境/native abort/本次启动日志/MC 原生崩溃报告，生成精简、聚焦「环境信息 + 全部日志」的分享内容（不再夹带冗余分析正文、修复建议、相似案例与重复关键片段），并提供 `formatCoreSummary` 与 `buildEnvTags`。
- **`CrashReportsScreen` 重做与重新分析**：重构详情界面并新增 `CrashExtractionCard`、`CrashEnvCard`、`EnvInfoRow`、`CollapsibleCrashSection`、`riskText`、`formatSessionScope` 及针对 `cacerts`/Java 版本厂商问题的快捷引导；`CrashDetailsDelegate` 与 `McViewModel` 新增 `reanalyzeCurrentCrash()` 一键重分析当前报告。
- **分析引擎与噪声过滤**：`CrashInsightEngine` 区分本次会话日志切片（1 基行号）与追加诊断附录（行号记为 `0`，报告与 UI 显示「诊断附录」防止跳错行），`explain` 与 `fixes` 去重；`CrashInsight` 报告头补全 `-Xmx` 堆大小、设备型号、Android 版本与 ABI；`CrashReportAnalyzer` 新增 `stripHotSpotDiagnosticNoise` 跳过 `hs_err` 启动期内部异常噪声段。
- **错误规则库 `assets/rules/server_errors.json` 更新**：新增 `fcl-libinstrument-crash`（精准识别 FCL/EdgeCube JRE 的 `libinstrument.so` SIGSEGV 并引导切 Termux JDK / PRoot）、新增 `java-version-too-high`（识别 `Unsupported Java detected` / `Only up to Java X` 并提示降级 Java 8/11）、更新 `heap-tag-truncated` 说明双层关闭状态、调整 `.so` 缺失规则正则避免误报并支持 `not found`。

⑤ **运行时、原生库、启动校验与 MTDataFilesProvider 修复**（`1291e22`）
- **双层关闭 bionic 堆指针标签（TBI/MTE）修复**：修正 `app/src/main/cpp/heaptagfix.c`、`jniLibs/arm64-v8a/libheaptagfix.so` 与 `jvm_launcher.c` 中错误的常量（原 `55` 修正为 NDK r27+ 核实的 `M_BIONIC_SET_HEAP_TAGGING_LEVEL = -204`），修正 `mallopt`（返回 `1` 为成功）与 `android_mallopt`（`_Bool`，返回 `true` 为成功）返回值判断；在 `liblaunch.so` 中通过 `__attribute__((constructor))` 在任何堆分配之前提前关闭；`JvmLaunchCommandBuilder` 新增 `buildHostFclJvmEnv` 为 FCL JVM 也补齐 `LD_PRELOAD`，启动环境摘要明确输出 `内置mallopt(-204)`。
- **私有 `jvm-tmp` 隔离与自动清理**：`RuntimePaths.serverTmpDirFor` 将 `-Djava.io.tmpdir`、`-Djna.tmpdir`、`-Dorg.sqlite.tmpdir` 与 `TMPDIR` 从共享存储迁至 App 私有目录 `files/jvm-tmp/<safeName>`，并由 `FclLaunchSpecBuilder` 加入原生库搜索路径，修复 shared storage `noexec`/linker namespace 导致的 sqlite-jdbc / JNA `dlopen failed`；启动前通过 `prepareCleanServerTmpDir` 自动清理上次强杀残留文件。
- **旧版核心 Java 版本上限校验**：`LaunchArtifacts` 新增 `maxSupportedJavaForMinecraft`，覆盖 Forge ≤ 1.16 及 Paper/Purpur/Spigot/CraftBukkit ≤ 1.15（Java 11/8 上限）；`LaunchPlanResolver` 在检测到超限时自动切换或给出明确的 Termux JDK / PRoot 切换引导，并保持 Allay ≥ Java 21 下限校验。
- **`MTDataFilesProvider` 加固**：`AndroidManifest.xml` 显式声明 `android:enabled="true"`（含 `MTDataFilesWakeUpActivity`）；`proguard-rules.pro` 完整保留 `bin.mt.file.content.**` 防止 R8 裁剪；`MTDataFilesProvider.java` 增加 `ensurePackageName`、`queryRoots` 判空、仅在 `dataDir` 解析成功后置 `pathsInitialized` 与外置存储未就绪时的 `retryExternalDirsIfMissing` 轻量补查；`LegacyPrivateStore.kt` 新增 `ProviderHealth.ensureEnabledAndNotify(context)` 并在 `BootReceiver` 开机/覆盖更新后自动调用。

⑥ **统一下载源调度 `MirrorUrlResolver` 与 Gitee 国内源**（`1291e22`）
- `DownloadMirror` 枚举新增 `Gitee`（「Gitee 国内源」），`DownloadPrefs` 新增 `download_mirror` 持久化缓存与读写（`downloadMirror()` / `setDownloadMirror()`），`McApplication` 启动时同步应用到 `termuxRuntime`。
- 新增统一调度工具 `MirrorUrlResolver`（`DownloadSources.kt`），根据所选下载源及系统语言动态排序 `minexa-assets/runtime-assets` 的 Gitee Release / GitHub Release / jsDelivr / 多路 GitHub 反代与直连候选地址。
- 全链路接入：`AppUpdateService`、`BdsEnvironment`（`BdsSources`）、`BdsVersions`（`BdsVersionCatalogLoader`）、`BootstrapInstaller`、`FclJreInstaller`（`jre25` 保留上游 `EdgeCubePackage-JRE` Gitee 直链兜底）、`JavaAndPhpInstaller`、`TermuxBootstrapInstaller`、`RemoteArtifact`、`CoreVersionCatalog`、`CoreDownloadCoordinator`、`FrpcEngineConfig` / `FrpcRuntimeDownloader`、`EasyTierEngineStore`。

⑦ **Playit 穿透校验、全局安全 Activity 启动与动效防崩**（`3120996`）
- **`PlayitBackend` 密钥校验与清洗**：新增 `isHeaderSafeSecret`（拒绝换行/空格/控制字符/非 ASCII，防止 OkHttp `Headers.checkNameAndValue` 抛异常）、`normalizeSecretKey` 与 `sanitizeSecretInput`（自动兼容纯密钥、Docker Compose `SECRET_KEY=...` / `PLAYIT_SECRET=...`、`playit.toml`、CLI `--secret/-s`、`Agent-Key` 请求头与多行粘贴）。
- **EasyTier 提示**：`TunnelControlsDelegate` 与 `McViewModel` 新增 `notifyEasyTierVpnUnavailable()`。
- **全局安全 Activity 启动（`ActivityLaunchSafe.kt`）**：新增 `rememberSafeLauncherForActivityResult`、`launchSafely` 与 `startActivitySafely`，覆盖 `AddonsScreen`、`AiAgentScreen`、`AiAgentSettingsSheet`、`AppearanceScreen`、`AutomationScreen`、`BackupScreen`、`DonateScreen`、`DownloadScreen`、`EnvManagerScreen`、`FileManagerScreen`、`JavaContentTabs`、`McpScreen`、`MtGuideScreen`、`NetworkScreen`、`PlayersScreen`、`PluginsScreen`、`ServerIconScreen`、`ThemeScreen`、`WorldsScreen`、`StorageUi` 及 `MainActivity` 通知权限请求，消除设备缺少文件选择器或外部目标应用时的 `ActivityNotFoundException` 崩溃。
- **动效解绑崩溃修复（`Motion.kt`）**：修复 `PressScaleNode` 在点击退场解绑后 `onCancelPointerInput` / `animateTo` 读取 `coroutineScope` 触发 `IllegalStateException("This node does not have an owner.")` 的崩溃，补齐 `onAttach` 缩放复位与 `onDetach` 协程取消。

⑧ **新增德语（`de`）完整本地化**（`e1b8881`, `329da8f`, `7d9c282`）
- 合并 PR #5 新增 `res/values-de/strings.xml`（2,540+ 条德语译文），并在 `AppLocale.kt` 的 `AppLanguage` 注册德语选项。
- 后续修复在 `app/build.gradle.kts` 的 `androidResources.localeFilters` 中加入 `"de"`（当前保留 `zh / zh-rCN / zh-rTW / en / de / fa` 5 种语言），补齐全部新增德语词条并精简桌面小组件标签避免窄屏截断。

⑨ **Cloudflare 后端升级与统一管理后台 `minexa-admin`**（`bfb2be8`, `3120996`）
- **新增统一管理 Worker `cloudflare-admin`**：按 Hostname 路由整合 `admin.xn--fjqu03a.top`（单密码登录、CSRF 防护、Cookie 会话、使用人数/崩溃日志/捐赠收款链接 Cloudflare KV + GitHub 双端同步 3 大管理页及官网快捷跳转）、`mcc.xn--fjqu03a.top/pulse`、`crash.xn--fjqu03a.top/report` 与 `donate.xn--fjqu03a.top/config`（零破坏兼容已发布 APK，浏览器直访自动 302 跳转统一后台）；拆分为 `lib/auth.js`、`lib/crash.js`、`lib/donate.js`、`lib/security.js`、`lib/ui.js`、`lib/usage.js`。
- **升级 `cloudflare`（使用人数统计 Worker）**：切换至 D1（新增 `schema.sql` 定义 `devices` / `counters` 表），通过 `INSERT OR IGNORE` 与原子计数器保证幂等不重复；接入原生限流（`RL_PULSE` 20/min、`RL_NEW` 5/min、`RL_RESET` 5/min）；`RESET_CODE` 改为 secret 且 fail-closed；提供服务端内联最新数据的 `/` 统计页。
- **升级 `cloudflare-crash`（崩溃上报 Worker）**：接入原生限流 `RL_REPORT`（20/min）与 `RL_LOGIN`（10/min），防止恶意刷请求消耗 KV/D1 写入配额。
- **修复后台内联 JS 转义 Bug**：修复 `cloudflare-admin/lib/ui.js` 中 `split('\n')`/`join('\n')` 转义问题，并在 `cloudflare-admin/test-worker.mjs` 增加 `new vm.Script(...)` 内联 `<script>` 语法解析校验。

⑩ **测试覆盖**
- 新增/扩展 JVM 与 Worker 测试：`CrashFixRegressionTest`、`CrashShareFormatterTest`、`CrashInsightEngineTest`、`CrashReportAnalyzerTest`、`BoreAndPlayitProtocolTest`、`AiOverlayAndUiPrefsTest`、`AiRuntimeEngineTest`、`WebSearchArchitectureTest`、`MirrorUrlResolverTest`、`BundledLibrariesTest`、`StartupOptimizationTest`、`BdsVersionsTest`、`JvmArgfileExpanderTest`、`RuntimePathsAndSessionLoggerTest`、`TermuxBootstrapInstallerTest`、`LaunchArtifactsTest`、`LaunchPlanResolverTest`、`McpFileUtilsTest`、`McpProtocolTest`、`PluginDiscoveryAndValidationTest`、`cloudflare/test-worker.mjs`、`cloudflare-crash/test-worker.mjs`、`cloudflare-admin/test-worker.mjs`。
- 修复 `AiHostInstallerAndVaultTest` 与 `FrpcEngineConfigTest` 未隔离系统 `Locale` 导致的英文环境（CI Ubuntu）单测失败。

⑪ **AI 运行时 R8 裁剪崩溃修复与应用内更新下载提速**
- **修复 `Failed resolution of: Lkotlin/comparisons/ComparisonsKt;`**：基于 `ai-registry/releases/v1.4.9/ai-agent-runtime.dex` 二进制 type 表全量核对，在 `app/proguard-rules.pro` 补齐全部缺失的宿主 Kotlin/Coroutines 保留规则（`kotlin.Metadata`、`kotlin.comparisons.**`、`kotlin.enums.**`、`kotlinx.coroutines.AwaitKt`、`CoroutineScopeKt`、`CoroutineStart`、`Deferred`）；并在 `AiHostInstallerAndVaultTest` 新增静态守卫单测 `proguardRulesCoverAllRuntimeDexHostTypes`，防止后续动态运行时升级再次漏配 R8 规则。
- **应用内更新下载提速（`AppUpdateService.download`）**：接入 `DownloadSourceHealth` 健康度排序与对前 4 个候选源的并发 64KB Range 测速竞速（`rankUpdateUrls` / `raceMirrorProbes`，按吞吐优选并在 `450ms` 窗口收口、主动取消落后连接，同时拦截 `text/html` 与非 `PK` 魔数的伪 200 错误页）；由单线程串行下载升级为内置 `MultiThreadDownloader` 多线程分片下载（启用时至少 4 线程，遵循 `MAX_THREADS`，切换源前自动清理 `.part` 续传态并联动协程取消）；进度回调按 `1%` / `100ms` 节流推送；新增 `raceMirrorProbesRanksByThroughputAndCancelsSlowMirror` 单测。

## 兼容性

- 需要 Android 8.0（API 26）及以上，仅提供 `arm64-v8a`
- 与 1.6.0 同一把密钥签名，**可直接覆盖安装**
- 现有服务器、世界存档与各项设置均不受影响
