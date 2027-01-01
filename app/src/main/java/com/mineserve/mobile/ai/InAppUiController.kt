package com.mineserve.mobile.ai

import android.app.Activity
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import com.mineserve.ai.api.AiToolResult
import com.mineserve.mobile.ui.McTab
import com.mineserve.mobile.ui.SubPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.lang.ref.WeakReference
import java.util.Locale

/**
 * Mineoxa 原生应用内 UI 交互引擎（零截图、零无障碍权限、零悬浮窗权限、零私有 API 反射）。
 *
 * 实现原理：
 * 1. 通过 [WindowInspector.getGlobalWindowViews]（Android 10+ 公开 SDK API，低版本回退 DecorView）
 *    获取本进程内当前活跃的所有 Compose 窗口（主界面、AlertDialog、ModalBottomSheet、DropdownMenu）；
 * 2. 遍历其中的 [RootForTest]（`AndroidComposeView` 公开实现的标准接口）读取实时 [SemanticsNode] 语义树；
 * 3. 直接在主线程调用原生 [SemanticsActions]（`OnClick` / `OnLongClick` / `SetText` / `ScrollBy` /
 *    `ScrollToIndex` / `SetProgress` / `Expand` / `Collapse` / `Dismiss`）与 [McApp] 内部导航桥接；
 * 4. 严禁截取、分析或上传屏幕截图；跳过 AI 自身状态悬浮条节点避免误触。
 */
class InAppUiController {

    interface NavBridge {
        fun currentRouteSummary(): String
        fun selectTab(tab: McTab)
        fun navigateSubPage(page: SubPage, arg: String = "")
        fun openLogs()
        fun goBack()
    }

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Volatile
    private var currentActivityRef: WeakReference<Activity>? = null

    @Volatile
    private var navBridge: NavBridge? = null

    fun onActivityResumed(activity: Activity) {
        currentActivityRef = WeakReference(activity)
    }

    fun onActivityPaused(activity: Activity) {
        if (currentActivityRef?.get() === activity) {
            // 保留弱引用以便弹窗/短暂失焦时仍可查找，仅在销毁时清空
        }
    }

    fun onActivityDestroyed(activity: Activity) {
        if (currentActivityRef?.get() === activity) {
            currentActivityRef = null
        }
    }

    fun attachNavBridge(bridge: NavBridge) {
        navBridge = bridge
    }

    fun detachNavBridge(bridge: NavBridge) {
        if (navBridge === bridge) {
            navBridge = null
        }
    }

    fun currentScreenSummary(): String {
        val route = navBridge?.currentRouteSummary().orEmpty().ifBlank { "未知页面（主界面未处于前台）" }
        return route
    }

    suspend fun executeAction(action: String, argumentsJson: String): AiToolResult {
        val args = runCatching {
            if (argumentsJson.isBlank()) JsonObject(emptyMap())
            else (json.parseToJsonElement(argumentsJson) as? JsonObject) ?: JsonObject(emptyMap())
        }.getOrElse { JsonObject(emptyMap()) }

        return when (action) {
            "ui_get_screen_info" -> handleGetScreenInfo()
            "ui_inspect_screen" -> handleInspectScreen(args)
            "ui_navigate" -> handleNavigate(args)
            "ui_click" -> handleClick(args)
            "ui_input_text" -> handleInputText(args)
            "ui_scroll" -> handleScroll(args)
            "ui_set_value" -> handleSetValue(args)
            "ui_go_back" -> handleGoBack()
            else -> AiToolResult("未知 UI 交互工具：$action", isError = true)
        }
    }

    private suspend fun handleGetScreenInfo(): AiToolResult = withContext(Dispatchers.Main) {
        val route = navBridge?.currentRouteSummary() ?: "主界面未就绪"
        val roots = collectComposeRoots()
        val windowInfo = if (roots.size > 1) {
            "当前共有 ${roots.size} 个 Compose 窗口（含顶层弹窗/底部面板）"
        } else {
            "当前有 ${roots.size} 个活跃 Compose 窗口"
        }
        AiToolResult(
            buildString {
                appendLine("当前页面：$route")
                appendLine("窗口状态：$windowInfo")
                appendLine("可直达页面标识（供 ui_navigate 使用）：")
                appendLine("- 一级 Tab：dashboard(概览), download/create/guided_setup(建服/引导式开服), servers(服务器), terminal(终端), settings(设置), more(更多)")
                appendLine("- 二级页面：files(文件管理), installed_cores(已安装核心列表), properties(服务端配置), network(网络穿透), backup(外部备份), worlds(世界管理), world_map(原生世界地图, 可传 arg=世界名), addons(BDS附加包), plugins(插件/模组), players(玩家管理), env_manager(依赖与环境), diagnostics(运行诊断), crashes(崩溃报告), keep_alive(保活), mcp(MCP服务), ftp(FTP服务), automation(自动化), appearance(外观设置), theme(主题包), widgets(桌面组件), logs(实时日志), ai_agent(AI对话页)")
            }.trimEnd()
        )
    }

    private suspend fun handleInspectScreen(args: JsonObject): AiToolResult = withContext(Dispatchers.Main) {
        val filter = (args["filter"] as? JsonPrimitive)?.content?.trim().orEmpty()
        val onlyInteractive = (args["only_interactive"] as? JsonPrimitive)?.booleanOrNull ?: false
        val maxNodes = ((args["max_nodes"] as? JsonPrimitive)?.intOrNull ?: 120).coerceIn(20, 260)

        val roots = collectComposeRoots()
        if (roots.isEmpty()) {
            return@withContext AiToolResult(
                "未找到前台 Compose 界面树（请确保 Mineoxa 主界面处于前台打开状态）。当前路由：${currentScreenSummary()}",
                isError = true
            )
        }

        val lines = mutableListOf<String>()
        lines += "当前页面：${currentScreenSummary()}"
        if (filter.isNotEmpty()) lines += "过滤关键字：$filter"
        lines += "（提示：可直接使用方括号内的 node_id 或文本标签调用 ui_click / ui_input_text / ui_scroll / ui_set_value）"

        var totalEmitted = 0
        // 顶层窗口（如弹窗/底部抽屉）排在最前，便于 AI 第一时间感知遮罩层
        roots.reversed().forEachIndexed { winIdx, root ->
            val label = if (roots.size > 1 && winIdx == 0) "顶层弹窗/面板窗口" else "页面窗口 #${roots.size - winIdx}"
            lines += "\n=== $label ==="
            val rootNode = runCatching { root.semanticsOwner.rootSemanticsNode }.getOrNull() ?: return@forEachIndexed
            val emittedBefore = totalEmitted
            collectNodeLines(
                node = rootNode,
                depth = 0,
                filter = filter.lowercase(Locale.ROOT),
                onlyInteractive = onlyInteractive,
                maxNodes = maxNodes,
                out = lines,
                counter = { totalEmitted },
                incCounter = { totalEmitted++ }
            )
            if (totalEmitted == emittedBefore) {
                lines += "  （无匹配节点）"
            }
        }
        if (totalEmitted >= maxNodes) {
            lines += "\n… 已达本次最大节点上限 ($maxNodes)，可使用 filter 关键字缩小范围或调用 ui_scroll 滚动查看更多。"
        }
        AiToolResult(lines.joinToString("\n"))
    }

    private suspend fun handleNavigate(args: JsonObject): AiToolResult {
        val target = (args["target"] as? JsonPrimitive)?.content?.trim().orEmpty()
        val subArg = (args["arg"] as? JsonPrimitive)?.content?.trim().orEmpty()
        if (target.isEmpty()) {
            return AiToolResult("缺少 target 参数（例如 dashboard / download / servers / settings / appearance / ai_agent）", isError = true)
        }
        val bridge = navBridge ?: return AiToolResult("主界面导航桥未就绪（App 可能不在前台）", isError = true)

        val resolved = resolveRoute(target)
            ?: return AiToolResult("无法识别目标页面 '$target'，请先调用 ui_get_screen_info 查看支持的页面标识。", isError = true)

        withContext(Dispatchers.Main) {
            when (resolved) {
                is RouteTarget.Tab -> bridge.selectTab(resolved.tab)
                is RouteTarget.Sub -> bridge.navigateSubPage(resolved.page, subArg)
                RouteTarget.Logs -> bridge.openLogs()
            }
        }
        delay(350)
        return AiToolResult("已导航到：$target（当前页面：${currentScreenSummary()}）。可继续调用 ui_inspect_screen 查看该页组件。")
    }

    private fun blockIfSensitiveSecurityScreen(actionName: String): AiToolResult? {
        val route = navBridge?.currentRouteSummary().orEmpty()
        if (!isSensitiveSecurityScreen(route)) return null
        return AiToolResult(
            "安全拦截：当前处于安全敏感配置页（$route），禁止通过 $actionName 修改密钥、MCP、FTP 或 AI 安全档位。" +
                "请引导用户手动操作该页面，或改用受权限网关管控的后端工具。",
            isError = true
        )
    }

    private suspend fun handleClick(args: JsonObject): AiToolResult {
        blockIfSensitiveSecurityScreen("ui_click")?.let { return it }
        val nodeId = (args["node_id"] as? JsonPrimitive)?.intOrNull
        val text = (args["text"] as? JsonPrimitive)?.content?.trim().orEmpty()
        val longClick = (args["long_click"] as? JsonPrimitive)?.booleanOrNull ?: false
        val confirmed = (args["confirm"] as? JsonPrimitive)?.booleanOrNull ?: false

        if (nodeId == null && text.isEmpty()) {
            return AiToolResult("请提供 node_id 或 text 参数以指定要点击的组件。", isError = true)
        }

        val outcome = withContext(Dispatchers.Main) {
            val target = findTargetNode(nodeId, text, requireAction = if (longClick) ActionKind.LongClick else ActionKind.Click)
                ?: return@withContext AiToolResult(
                    "未找到可点击的目标组件（node_id=$nodeId, text='$text'）。请调用 ui_inspect_screen 刷新当前界面树。",
                    isError = true
                )

            val label = describeNodeLabel(target)
            // 客户端二次硬防线：即便 LLM 试图通过 node_id 绕过文本高危检查，宿主侧同样复核真实节点文本
            if (!confirmed && isDestructiveUiLabel(label)) {
                return@withContext AiToolResult(
                    "安全拦截：目标组件「$label」属于高危/破坏性操作按钮，请在 ui_click 中携带 target_label=\"$label\" 以触发人工确认弹窗后再执行。",
                    isError = true
                )
            }

            if (target.config.getOrNull(SemanticsProperties.Disabled) != null) {
                return@withContext AiToolResult("目标组件「$label」(#${target.id}) 当前处于禁用状态，无法点击。", isError = true)
            }

            val action = if (longClick) {
                target.config.getOrNull(SemanticsActions.OnLongClick)
            } else {
                target.config.getOrNull(SemanticsActions.OnClick)
            } ?: return@withContext AiToolResult("目标组件「$label」(#${target.id}) 不支持${if (longClick) "长按" else "点击"}操作。", isError = true)

            val ok = runCatching { action.action?.invoke() == true }.getOrDefault(false)
            if (ok) {
                AiToolResult("已${if (longClick) "长按" else "点击"}组件：「$label」(#${target.id})")
            } else {
                AiToolResult("触发组件「$label」(#${target.id}) 点击未生效，请调用 ui_inspect_screen 确认界面状态。", isError = true)
            }
        }
        if (!outcome.isError) delay(350)
        return outcome
    }

    private suspend fun handleInputText(args: JsonObject): AiToolResult {
        blockIfSensitiveSecurityScreen("ui_input_text")?.let { return it }
        val nodeId = (args["node_id"] as? JsonPrimitive)?.intOrNull
        val labelHint = (args["label"] as? JsonPrimitive)?.content?.trim().orEmpty()
        val text = (args["text"] as? JsonPrimitive)?.content ?: ""
        val append = (args["append"] as? JsonPrimitive)?.booleanOrNull ?: false

        if (nodeId == null && labelHint.isEmpty()) {
            return AiToolResult("请提供 node_id 或 label 参数定位输入框。", isError = true)
        }

        val outcome = withContext(Dispatchers.Main) {
            val target = findTargetNode(nodeId, labelHint, requireAction = ActionKind.SetText)
                ?: return@withContext AiToolResult(
                    "未找到可输入文本的输入框（node_id=$nodeId, label='$labelHint'）。请调用 ui_inspect_screen 确认输入框 node_id。",
                    isError = true
                )
            val setTextAction = target.config.getOrNull(SemanticsActions.SetText)
                ?: return@withContext AiToolResult("目标组件 #${target.id} 不支持原生文本输入（SetText）。", isError = true)

            runCatching { target.config.getOrNull(SemanticsActions.RequestFocus)?.action?.invoke() }
            val existing = target.config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
            val finalText = if (append) existing + text else text
            val ok = runCatching { setTextAction.action?.invoke(AnnotatedString(finalText)) == true }.getOrDefault(false)
            val label = describeNodeLabel(target)
            if (ok) {
                AiToolResult("已向输入框「$label」(#${target.id}) 写入文本（共 ${finalText.length} 字符）。")
            } else {
                AiToolResult("向输入框「$label」(#${target.id}) 写入文本失败。", isError = true)
            }
        }
        if (!outcome.isError) delay(200)
        return outcome
    }

    private suspend fun handleScroll(args: JsonObject): AiToolResult {
        val nodeId = (args["node_id"] as? JsonPrimitive)?.intOrNull
        val direction = (args["direction"] as? JsonPrimitive)?.content?.trim()?.lowercase(Locale.ROOT) ?: "down"
        val distancePx = ((args["distance"] as? JsonPrimitive)?.floatOrNull ?: 650f).coerceIn(100f, 3000f)
        val toIndex = (args["to_index"] as? JsonPrimitive)?.intOrNull

        val outcome = withContext(Dispatchers.Main) {
            val target = findScrollableNode(nodeId, direction)
                ?: return@withContext AiToolResult("当前界面未找到可滚动容器。", isError = true)

            if (toIndex != null) {
                val scrollToIdx = target.config.getOrNull(SemanticsActions.ScrollToIndex)
                if (scrollToIdx != null) {
                    val ok = runCatching { scrollToIdx.action?.invoke(toIndex.coerceAtLeast(0)) == true }.getOrDefault(false)
                    return@withContext if (ok) AiToolResult("已滚动容器 #${target.id} 至索引 $toIndex")
                    else AiToolResult("滚动至索引 $toIndex 未生效", isError = true)
                }
            }

            val scrollBy = target.config.getOrNull(SemanticsActions.ScrollBy)
                ?: return@withContext AiToolResult("容器 #${target.id} 不支持原生 ScrollBy 滚动。", isError = true)
            val (dx, dy) = when (direction) {
                "down" -> 0f to distancePx
                "up" -> 0f to -distancePx
                "right" -> distancePx to 0f
                "left" -> -distancePx to 0f
                else -> 0f to distancePx
            }
            val ok = runCatching { scrollBy.action?.invoke(dx, dy) == true }.getOrDefault(false)
            if (ok) {
                AiToolResult("已向 $direction 方向滚动容器 #${target.id}（偏移 ${distancePx.toInt()}px）。可调用 ui_inspect_screen 查看新出现的内容。")
            } else {
                AiToolResult("容器 #${target.id} 已到达滚动边界或滚动未生效。", isError = false)
            }
        }
        if (!outcome.isError) delay(300)
        return outcome
    }

    private suspend fun handleSetValue(args: JsonObject): AiToolResult {
        blockIfSensitiveSecurityScreen("ui_set_value")?.let { return it }
        val nodeId = (args["node_id"] as? JsonPrimitive)?.intOrNull
        val labelHint = (args["label"] as? JsonPrimitive)?.content?.trim().orEmpty()
        val actionType = (args["action"] as? JsonPrimitive)?.content?.trim()?.lowercase(Locale.ROOT) ?: "progress"
        val value = (args["value"] as? JsonPrimitive)?.floatOrNull

        val outcome = withContext(Dispatchers.Main) {
            when (actionType) {
                "progress", "slider" -> {
                    if (value == null) return@withContext AiToolResult("调节滑块需要提供数值参数 value。", isError = true)
                    val target = findTargetNode(nodeId, labelHint, ActionKind.SetProgress)
                        ?: return@withContext AiToolResult("未找到可调节滑块组件（node_id=$nodeId, label='$labelHint'）。", isError = true)
                    val setProgress = target.config.getOrNull(SemanticsActions.SetProgress)
                        ?: return@withContext AiToolResult("组件 #${target.id} 不支持滑块调节。", isError = true)
                    val ok = runCatching { setProgress.action?.invoke(value) == true }.getOrDefault(false)
                    if (ok) AiToolResult("已将滑块「${describeNodeLabel(target)}」(#${target.id}) 设为 $value")
                    else AiToolResult("滑块设置 $value 未生效", isError = true)
                }
                "expand" -> {
                    val target = findTargetNode(nodeId, labelHint, ActionKind.Expand)
                        ?: return@withContext AiToolResult("未找到可展开组件。", isError = true)
                    val ok = runCatching { target.config.getOrNull(SemanticsActions.Expand)?.action?.invoke() == true }.getOrDefault(false)
                    if (ok) AiToolResult("已展开组件「${describeNodeLabel(target)}」(#${target.id})")
                    else AiToolResult("展开操作未生效", isError = true)
                }
                "collapse" -> {
                    val target = findTargetNode(nodeId, labelHint, ActionKind.Collapse)
                        ?: return@withContext AiToolResult("未找到可折叠组件。", isError = true)
                    val ok = runCatching { target.config.getOrNull(SemanticsActions.Collapse)?.action?.invoke() == true }.getOrDefault(false)
                    if (ok) AiToolResult("已折叠组件「${describeNodeLabel(target)}」(#${target.id})")
                    else AiToolResult("折叠操作未生效", isError = true)
                }
                "dismiss" -> {
                    val target = findTargetNode(nodeId, labelHint, ActionKind.Dismiss)
                        ?: return@withContext AiToolResult("当前未找到可关闭的弹窗/面板节点，可尝试调用 ui_go_back。", isError = true)
                    val ok = runCatching { target.config.getOrNull(SemanticsActions.Dismiss)?.action?.invoke() == true }.getOrDefault(false)
                    if (ok) AiToolResult("已关闭顶层弹窗/面板。")
                    else AiToolResult("关闭弹窗未生效，可尝试调用 ui_go_back。", isError = true)
                }
                else -> AiToolResult("不支持的 action='$actionType'，可选：progress / expand / collapse / dismiss", isError = true)
            }
        }
        if (!outcome.isError) delay(250)
        return outcome
    }

    private suspend fun handleGoBack(): AiToolResult {
        val bridge = navBridge ?: return AiToolResult("主界面导航桥未就绪", isError = true)
        withContext(Dispatchers.Main) {
            bridge.goBack()
        }
        delay(300)
        return AiToolResult("已执行返回上一级，当前页面：${currentScreenSummary()}")
    }

    // ── Compose 语义树遍历与节点定位 ────────────────────────────────

    private enum class ActionKind { Click, LongClick, SetText, SetProgress, Expand, Collapse, Dismiss }

    private fun collectComposeRoots(): List<RootForTest> {
        val rootViews: List<View> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { WindowInspector.getGlobalWindowViews() }.getOrElse { emptyList() }
        } else {
            listOfNotNull(currentActivityRef?.get()?.window?.decorView)
        }
        val results = mutableListOf<RootForTest>()
        for (v in rootViews) {
            if (v.visibility != View.VISIBLE) continue
            findComposeRootsRecursive(v, results)
        }
        if (results.isEmpty()) {
            currentActivityRef?.get()?.window?.decorView?.let { findComposeRootsRecursive(it, results) }
        }
        return results
    }

    private fun findComposeRootsRecursive(view: View, out: MutableList<RootForTest>) {
        if (view is RootForTest) {
            out += view
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val child = view.getChildAt(i) ?: continue
                if (child.visibility == View.VISIBLE) {
                    findComposeRootsRecursive(child, out)
                }
            }
        }
    }

    private fun collectNodeLines(
        node: SemanticsNode,
        depth: Int,
        filter: String,
        onlyInteractive: Boolean,
        maxNodes: Int,
        out: MutableList<String>,
        counter: () -> Int,
        incCounter: () -> Unit
    ) {
        if (counter() >= maxNodes) return
        val tag = node.config.getOrNull(SemanticsProperties.TestTag)
        if (tag == AI_UI_OVERLAY_TAG) return

        val summary = formatNodeForLlm(node)
        val interactive = isInteractiveNode(node)
        val matchesFilter = filter.isEmpty() || (summary != null && summary.lowercase(Locale.ROOT).contains(filter))
        if (summary != null && matchesFilter && (!onlyInteractive || interactive)) {
            val indent = "  ".repeat(depth.coerceAtMost(5))
            out += "$indent$summary"
            incCounter()
        }
        for (child in node.children) {
            if (counter() >= maxNodes) break
            collectNodeLines(child, depth + 1, filter, onlyInteractive, maxNodes, out, counter, incCounter)
        }
    }

    private fun formatNodeForLlm(node: SemanticsNode): String? {
        val cfg = node.config
        val role = cfg.getOrNull(SemanticsProperties.Role)?.toString()
        val texts = cfg.getOrNull(SemanticsProperties.Text)?.map { it.text }?.filter { it.isNotBlank() }.orEmpty()
        val editable = cfg.getOrNull(SemanticsProperties.EditableText)?.text
        val descs = cfg.getOrNull(SemanticsProperties.ContentDescription)?.filter { it.isNotBlank() }.orEmpty()
        val stateDesc = cfg.getOrNull(SemanticsProperties.StateDescription)
        val toggle = cfg.getOrNull(SemanticsProperties.ToggleableState)
        val selected = cfg.getOrNull(SemanticsProperties.Selected)
        val disabled = cfg.getOrNull(SemanticsProperties.Disabled) != null
        val progress = cfg.getOrNull(SemanticsProperties.ProgressBarRangeInfo)

        val actions = mutableListOf<String>()
        if (cfg.getOrNull(SemanticsActions.OnClick) != null) actions += "click"
        if (cfg.getOrNull(SemanticsActions.OnLongClick) != null) actions += "long_click"
        if (cfg.getOrNull(SemanticsActions.SetText) != null) actions += "input"
        if (cfg.getOrNull(SemanticsActions.SetProgress) != null) actions += "slider"
        if (cfg.getOrNull(SemanticsActions.ScrollBy) != null || cfg.getOrNull(SemanticsActions.ScrollToIndex) != null) {
            actions += "scroll"
        }
        if (cfg.getOrNull(SemanticsActions.Expand) != null) actions += "expand"
        if (cfg.getOrNull(SemanticsActions.Collapse) != null) actions += "collapse"
        if (cfg.getOrNull(SemanticsActions.Dismiss) != null) actions += "dismiss"

        val labelParts = (texts + descs).distinct()
        if (labelParts.isEmpty() && editable == null && actions.isEmpty() && toggle == null && progress == null) {
            return null
        }

        val kind = when {
            cfg.getOrNull(SemanticsActions.SetText) != null -> "TextField"
            cfg.getOrNull(SemanticsActions.SetProgress) != null -> "Slider"
            toggle != null -> role ?: "Switch"
            role != null -> role
            actions.contains("scroll") && labelParts.isEmpty() -> "ScrollContainer"
            actions.contains("click") -> "Clickable"
            else -> "Text"
        }

        return buildString {
            append("[#${node.id}] $kind")
            if (labelParts.isNotEmpty()) {
                val joined = labelParts.joinToString(" | ").replace('\n', ' ').take(90)
                append(" \"$joined\"")
            }
            if (editable != null) {
                append(" value=\"${editable.replace('\n', ' ').take(80)}\"")
            }
            if (toggle != null) {
                val checkedStr = when (toggle) {
                    ToggleableState.On -> "on"
                    ToggleableState.Off -> "off"
                    ToggleableState.Indeterminate -> "indeterminate"
                }
                append(" [checked=$checkedStr]")
            }
            if (selected == true) append(" [selected]")
            if (!stateDesc.isNullOrBlank()) append(" [state=$stateDesc]")
            if (progress != null) {
                append(" [val=${"%.2f".format(progress.current)} range=${progress.range.start}..${progress.range.endInclusive}]")
            }
            if (disabled) append(" [DISABLED]")
            if (actions.isNotEmpty()) append(" {${actions.joinToString(",")}}")
        }
    }

    private fun isInteractiveNode(node: SemanticsNode): Boolean {
        val cfg = node.config
        return cfg.getOrNull(SemanticsActions.OnClick) != null ||
            cfg.getOrNull(SemanticsActions.OnLongClick) != null ||
            cfg.getOrNull(SemanticsActions.SetText) != null ||
            cfg.getOrNull(SemanticsActions.SetProgress) != null ||
            cfg.getOrNull(SemanticsActions.ScrollBy) != null ||
            cfg.getOrNull(SemanticsActions.Expand) != null ||
            cfg.getOrNull(SemanticsActions.Collapse) != null ||
            cfg.getOrNull(SemanticsActions.Dismiss) != null
    }

    private fun findTargetNode(nodeId: Int?, matchText: String, requireAction: ActionKind): SemanticsNode? {
        val roots = collectComposeRoots().reversed()
        val allNodes = mutableListOf<SemanticsNode>()
        for (root in roots) {
            val rn = runCatching { root.semanticsOwner.rootSemanticsNode }.getOrNull() ?: continue
            flattenNodes(rn, allNodes)
        }
        // 1. 精确 node_id 匹配（若目标本身不带 action，尝试向上找最近的父节点，或直接返回）
        if (nodeId != null) {
            val exact = allNodes.firstOrNull { it.id == nodeId }
            if (exact != null) {
                if (hasAction(exact, requireAction)) return exact
                var p = exact.parent
                while (p != null) {
                    if (hasAction(p, requireAction)) return p
                    p = p.parent
                }
                return exact
            }
        }
        if (matchText.isBlank()) return null
        val needle = matchText.lowercase(Locale.ROOT)
        // 2. 精确文本匹配且具备目标动作
        val candidates = allNodes.filter { hasAction(it, requireAction) }
        candidates.firstOrNull { describeNodeLabel(it).lowercase(Locale.ROOT) == needle }?.let { return it }
        // 3. 包含匹配
        candidates.firstOrNull { describeNodeLabel(it).lowercase(Locale.ROOT).contains(needle) }?.let { return it }
        // 4. 文本在子节点上、点击动作在父容器上
        val textNode = allNodes.firstOrNull { describeNodeLabel(it).lowercase(Locale.ROOT).contains(needle) }
        var p = textNode?.parent
        while (p != null) {
            if (hasAction(p, requireAction)) return p
            p = p.parent
        }
        return null
    }

    private fun findScrollableNode(nodeId: Int?, direction: String): SemanticsNode? {
        val roots = collectComposeRoots().reversed()
        val allNodes = mutableListOf<SemanticsNode>()
        for (root in roots) {
            val rn = runCatching { root.semanticsOwner.rootSemanticsNode }.getOrNull() ?: continue
            flattenNodes(rn, allNodes)
        }
        if (nodeId != null) {
            allNodes.firstOrNull { it.id == nodeId }?.let { return it }
        }
        val horizontal = direction == "left" || direction == "right"
        val scrollables = allNodes.filter { n ->
            val hasScrollAction = n.config.getOrNull(SemanticsActions.ScrollBy) != null ||
                n.config.getOrNull(SemanticsActions.ScrollToIndex) != null
            if (!hasScrollAction) return@filter false
            if (horizontal) n.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null
            else n.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null
        }
        return scrollables.firstOrNull() ?: allNodes.firstOrNull {
            it.config.getOrNull(SemanticsActions.ScrollBy) != null
        }
    }

    private fun flattenNodes(node: SemanticsNode, out: MutableList<SemanticsNode>) {
        if (node.config.getOrNull(SemanticsProperties.TestTag) == AI_UI_OVERLAY_TAG) return
        out += node
        for (c in node.children) flattenNodes(c, out)
    }

    private fun hasAction(node: SemanticsNode, kind: ActionKind): Boolean = when (kind) {
        ActionKind.Click -> node.config.getOrNull(SemanticsActions.OnClick) != null
        ActionKind.LongClick -> node.config.getOrNull(SemanticsActions.OnLongClick) != null
        ActionKind.SetText -> node.config.getOrNull(SemanticsActions.SetText) != null
        ActionKind.SetProgress -> node.config.getOrNull(SemanticsActions.SetProgress) != null
        ActionKind.Expand -> node.config.getOrNull(SemanticsActions.Expand) != null
        ActionKind.Collapse -> node.config.getOrNull(SemanticsActions.Collapse) != null
        ActionKind.Dismiss -> node.config.getOrNull(SemanticsActions.Dismiss) != null
    }

    private fun describeNodeLabel(node: SemanticsNode): String {
        val cfg = node.config
        val texts = cfg.getOrNull(SemanticsProperties.Text)?.map { it.text }.orEmpty()
        val descs = cfg.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        val editable = cfg.getOrNull(SemanticsProperties.EditableText)?.text?.takeIf { it.isNotBlank() }
        val combined = (texts + descs).filter { it.isNotBlank() }.distinct().joinToString(" / ")
        if (combined.isNotBlank()) return combined.take(100)
        if (editable != null) return editable.take(60)
        return cfg.getOrNull(SemanticsProperties.Role)?.toString() ?: "node#${node.id}"
    }

    private sealed class RouteTarget {
        data class Tab(val tab: McTab) : RouteTarget()
        data class Sub(val page: SubPage) : RouteTarget()
        data object Logs : RouteTarget()
    }

    private fun resolveRoute(raw: String): RouteTarget? {
        val key = raw.trim().lowercase(Locale.ROOT).replace("-", "_")
        return when (key) {
            "dashboard", "home", "概览" -> RouteTarget.Tab(McTab.Dashboard)
            "download", "downloads", "create", "guided_setup", "setup", "建服", "开服", "下载" -> RouteTarget.Tab(McTab.Download)
            "server", "servers", "servermanagement", "server_management", "服务器" -> RouteTarget.Tab(McTab.ServerManagement)
            "file", "files", "file_manager", "文件", "文件管理" -> RouteTarget.Sub(SubPage.Files)
            "installed_cores", "installedcores", "cores", "已安装核心", "核心列表" -> RouteTarget.Sub(SubPage.InstalledCores)
            "terminal", "console", "终端" -> RouteTarget.Tab(McTab.Terminal)
            "settings", "setting", "设置" -> RouteTarget.Tab(McTab.Settings)
            "more", "更多" -> RouteTarget.Sub(SubPage.More)
            "logs", "log", "日志" -> RouteTarget.Logs
            "properties", "server_properties", "配置" -> RouteTarget.Sub(SubPage.Properties)
            "network", "tunnel", "网络" -> RouteTarget.Sub(SubPage.Network)
            "backup", "backups", "备份" -> RouteTarget.Sub(SubPage.Backup)
            "world", "worlds", "world_manage", "世界" -> RouteTarget.Sub(SubPage.WorldManage)
            "world_map", "worldmap", "map", "世界地图", "地图" -> RouteTarget.Sub(SubPage.WorldMap)
            "addons", "addon", "附加包" -> RouteTarget.Sub(SubPage.Addons)
            "plugins", "plugin", "mods", "插件", "模组" -> RouteTarget.Sub(SubPage.Plugins)
            "players", "player", "玩家" -> RouteTarget.Sub(SubPage.Players)
            "env", "env_manager", "environment", "环境", "依赖" -> RouteTarget.Sub(SubPage.EnvManager)
            "diagnostics", "diag", "诊断" -> RouteTarget.Sub(SubPage.Diagnostics)
            "crashes", "crash", "crash_reports", "崩溃" -> RouteTarget.Sub(SubPage.CrashReports)
            "keep_alive", "keepalive", "保活" -> RouteTarget.Sub(SubPage.KeepAlive)
            "mcp", "mcp_server" -> RouteTarget.Sub(SubPage.Mcp)
            "webadmin", "web_admin", "web面板", "管理面板" -> RouteTarget.Sub(SubPage.WebAdmin)
            "ftp", "ftp_server" -> RouteTarget.Sub(SubPage.Ftp)
            "automation", "automations", "自动化" -> RouteTarget.Sub(SubPage.Automation)
            "appearance", "外观" -> RouteTarget.Sub(SubPage.Appearance)
            "theme", "themes", "主题" -> RouteTarget.Sub(SubPage.Theme)
            "widgets", "widget", "widget_settings", "桌面组件" -> RouteTarget.Sub(SubPage.WidgetSettings)
            "server_icon", "icon" -> RouteTarget.Sub(SubPage.ServerIcon)
            "ai", "ai_agent", "agent", "智能体" -> RouteTarget.Sub(SubPage.AiAgent)
            else -> SubPage.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }?.let { RouteTarget.Sub(it) }
        }
    }

    companion object {
        const val AI_UI_OVERLAY_TAG = "minexa_ai_ui_overlay"

        private val DESTRUCTIVE_KEYWORDS = listOf(
            "删除", "卸载", "清空", "格式化", "强制停止", "强杀", "还原", "恢复出厂",
            "重置", "覆盖", "清除全部", "移除容器", "delete", "uninstall", "wipe", "force stop", "format", "restore"
        )

        fun isDestructiveUiLabel(label: String): Boolean {
            val lower = label.lowercase(Locale.ROOT)
            return DESTRUCTIVE_KEYWORDS.any { lower.contains(it) }
        }

        fun isSensitiveSecurityScreen(routeSummary: String): Boolean {
            val trimmed = routeSummary.trim()
            if (trimmed.isEmpty()) return false
            return trimmed.startsWith("一级 Tab: Settings") ||
                trimmed.startsWith("二级页: Mcp") ||
                trimmed.startsWith("二级页: WebAdmin") ||
                trimmed.startsWith("二级页: Ftp") ||
                trimmed.startsWith("二级页: AiAgent")
        }
    }
}
