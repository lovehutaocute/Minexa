package com.mineserve.mobile.ui.vm

import android.content.Context
import com.mineserve.mobile.R
import com.mineserve.mobile.data.McConfig
import com.mineserve.mobile.data.ServerCore
import com.mineserve.mobile.runtime.TermuxRuntime
import com.mineserve.mobile.server.CrashCaseStore
import com.mineserve.mobile.server.CrashInsight
import com.mineserve.mobile.server.CrashInsightEngine
import com.mineserve.mobile.server.CrashLogView
import com.mineserve.mobile.server.CrashReportAnalyzer
import com.mineserve.mobile.server.CrashReportManager
import com.mineserve.mobile.server.CrashShareFormatter
import com.mineserve.mobile.server.EnvInfo
import com.mineserve.mobile.server.McServerController
import com.mineserve.mobile.server.TriggerInfo
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class CrashDetailsDelegate(
    private val app: Context,
    private val scope: CoroutineScope,
    private val config: StateFlow<McConfig>,
    private val crashReportManager: CrashReportManager,
    private val termuxRuntime: TermuxRuntime,
    private val timeNow: () -> String,
    private val crashReportPath: (String) -> String?,
    private val reportError: (String) -> Unit
) {
    /** 当前查看的崩溃报告全文（供 UI 展示） */
    private val _currentCrashContent = MutableStateFlow<String?>(null)
    val currentCrashContent: StateFlow<String?> = _currentCrashContent.asStateFlow()
    private val _currentCrashAnalysis = MutableStateFlow<CrashReportAnalyzer.Analysis?>(null)
    val currentCrashAnalysis: StateFlow<CrashReportAnalyzer.Analysis?> = _currentCrashAnalysis.asStateFlow()

    /** 结构化报告（分析页主数据源）；生成失败时为 null，UI 退回纯规则归因 */
    private val _currentCrashInsight = MutableStateFlow<CrashInsight?>(null)
    val currentCrashInsight: StateFlow<CrashInsight?> = _currentCrashInsight.asStateFlow()

    /** 本次启动的日志视图（关键日志 / 全部日志）；与报告 sidecar 一一对应 */
    private val _currentCrashLog = MutableStateFlow<CrashLogView?>(null)
    val currentCrashLog: StateFlow<CrashLogView?> = _currentCrashLog.asStateFlow()

    /** 是否正在重新分析当前崩溃报告 */
    private val _isAnalyzingCrash = MutableStateFlow(false)
    val isAnalyzingCrash: StateFlow<Boolean> = _isAnalyzingCrash.asStateFlow()

    /** 当前打开崩溃报告的原始输入上下文，供弹窗内「重新分析」复用。 */
    private data class CrashAnalysisContext(
        val crashId: String,
        val persistSidecar: Boolean,
        val exitCode: Int,
        val logText: String,
        val sessionId: String,
        val startedAt: Long,
        val endedAt: Long,
        val fallbackText: String,
        val truncated: Boolean,
        val fallbackToLatestLog: Boolean,
        val abortText: String?,
        val nativeReportText: String?,
        /** 重新分析历史报告时保留原始环境快照，避免被当前切换过的配置覆盖。 */
        val envOverride: EnvInfo? = null
    )

    @Volatile
    private var currentContext: CrashAnalysisContext? = null

    /** L2 历史案例库（懒加载，避免拖慢 ViewModel 构建） */
    private val crashCaseStore by lazy { CrashCaseStore(File(app.filesDir, "crash-cases")) }
    private val crashInsightEngine by lazy { CrashInsightEngine(crashCaseStore) }

    /** 崩溃分析用的环境快照：从用户配置读取，比从日志里猜更可靠。 */
    private fun crashEnv(): EnvInfo {
        val c = config.value
        val activeCore = c.installedCores.find { it.name == c.activeCoreName }
        val coreLabel = activeCore?.core
            ?.takeUnless { it == ServerCore.Unknown }
            ?.displayName
            ?: c.activeCoreName?.takeIf { it.isNotBlank() }
            ?: "unknown"
        val mcVer = activeCore?.version?.takeIf { it.isNotBlank() } ?: c.mcVersion
        return EnvInfo(
            core = coreLabel,
            coreVersion = mcVer,
            mcVersion = mcVer,
            javaVersion = c.selectedJavaVersion.displayName.removePrefix("Java "),
            javaVendor = c.selectedJavaVendor.logName,
            heapMb = c.maxHeapMb,
            android = android.os.Build.VERSION.RELEASE.orEmpty(),
            abi = android.os.Build.SUPPORTED_ABIS.firstOrNull().orEmpty(),
            device = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}".trim()
        )
    }

    /**
     * 生成结构化报告（失败返回 null，绝不阻塞弹窗）。
     * @param logText 必须是**本次启动**的日志切片（会话日志或 sidecar `.log`）
     */
    private fun buildInsight(
        crashId: String,
        exitCode: Int,
        logText: String,
        sessionId: String,
        startedAt: Long,
        endedAt: Long,
        fallbackText: String,
        truncated: Boolean = false,
        fallbackToLatestLog: Boolean = false,
        /** native 信号退出时抓到的 abort 诊断；没有采集到传 null。 */
        abortText: String? = null,
        /** MC 原生崩溃报告正文；没有采集到传 null。 */
        nativeReportText: String? = null,
        /** 可选的历史环境快照（优先于当前实时配置）。 */
        envOverride: EnvInfo? = null
    ): CrashInsight? = runCatching {
        crashInsightEngine.analyze(
            CrashInsightEngine.Input(
                crashId = crashId,
                env = envOverride ?: crashEnv(),
                trigger = TriggerInfo(exitCode = exitCode),
                logText = logText.ifBlank { fallbackText },
                nativeReportText = nativeReportText,
                abortText = abortText,
                sessionId = sessionId,
                startedAt = startedAt,
                endedAt = if (endedAt > 0L) endedAt else System.currentTimeMillis(),
                truncated = truncated,
                fallbackToLatestLog = fallbackToLatestLog
            )
        )
    }.getOrNull()

    /** Shows a structured report when validation fails before a process can create its own crash file. */
    fun showStartupFailureReport(error: Throwable) {
        val now = System.currentTimeMillis()
        val text = buildString {
            appendLine(str(R.string.startup_report_title))
            appendLine(str(R.string.startup_report_time, timeNow()))
            appendLine(str(R.string.startup_report_exception, error::class.java.name, error.message ?: str(R.string.startup_report_no_detail)))
            appendLine()
            append(error.stackTraceToString())
        }
        val crashId = "startup_$now"
        val ctx = CrashAnalysisContext(
            crashId = crashId,
            persistSidecar = false,
            exitCode = -1,
            logText = "",
            sessionId = "",
            startedAt = now,
            endedAt = now,
            fallbackText = text,
            truncated = false,
            fallbackToLatestLog = false,
            abortText = null,
            nativeReportText = null
        )
        currentContext = ctx
        _currentCrashContent.value = text
        _currentCrashAnalysis.value = CrashReportAnalyzer.analyze(text)
        _currentCrashInsight.value = null
        _currentCrashLog.value = null
        _isAnalyzingCrash.value = true
        scope.launch(Dispatchers.IO) {
            val insight = buildInsight(
                crashId = ctx.crashId,
                exitCode = ctx.exitCode,
                logText = ctx.logText,
                sessionId = ctx.sessionId,
                startedAt = ctx.startedAt,
                endedAt = ctx.endedAt,
                fallbackText = ctx.fallbackText
            )
            withContext(Dispatchers.Main) {
                if (currentContext?.crashId == crashId) {
                    _currentCrashInsight.value = insight
                    _isAnalyzingCrash.value = false
                }
            }
        }
    }

    fun showStartupFailureReport(failure: McServerController.StartupFailure) {
        scope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val report = failure.reportPath?.let { runCatching { File(it).readText() }.getOrNull() }
            val text = report ?: buildString {
                appendLine(str(R.string.startup_report_title))
                appendLine(str(R.string.startup_report_time, timeNow()))
                appendLine(str(R.string.startup_report_exitcode, failure.code))
                appendLine(str(R.string.startup_report_reason, failure.detail))
                appendLine(str(R.string.startup_report_hint))
            }
            val crashId = failure.reportPath?.let { File(it).name.removeSuffix(".txt") }
                ?: "live_$now"
            val sections = CrashShareFormatter.extractReportSections(text)
            // 本次启动的会话切片（启动即失败时可能只有应用侧几行，但依然是有效证据）
            val session = termuxRuntime.currentLaunchSession()
            val sessionLog = session?.let { termuxRuntime.readSessionLog(it) }.orEmpty()
            val startedAt = session?.startedAt?.takeIf { it > 0L } ?: sections.timeMillis
            val sessionId = session?.id.orEmpty().ifBlank { sections.sessionId.orEmpty() }
            val abortText = termuxRuntime.lastNativeAbort() ?: sections.abortText
            val logView = sessionLog.takeIf { it.isNotBlank() }?.let {
                CrashLogView.from(
                    scopeId = sessionId,
                    startedAt = startedAt,
                    logText = it,
                    truncated = sections.truncated,
                    fallbackToLatestLog = sections.fallbackToLatestLog
                )
            }
            val ctx = CrashAnalysisContext(
                crashId = crashId,
                persistSidecar = failure.reportPath != null,
                exitCode = failure.code,
                logText = sessionLog,
                sessionId = sessionId,
                startedAt = startedAt,
                endedAt = now,
                fallbackText = text,
                truncated = sections.truncated,
                fallbackToLatestLog = sections.fallbackToLatestLog,
                abortText = abortText,
                nativeReportText = sections.nativeReportText,
                envOverride = crashEnv()
            )
            currentContext = ctx
            val insight = buildInsight(
                crashId = ctx.crashId,
                exitCode = ctx.exitCode,
                logText = ctx.logText,
                sessionId = ctx.sessionId,
                startedAt = ctx.startedAt,
                endedAt = ctx.endedAt,
                fallbackText = ctx.fallbackText,
                truncated = ctx.truncated,
                fallbackToLatestLog = ctx.fallbackToLatestLog,
                abortText = ctx.abortText,
                nativeReportText = ctx.nativeReportText,
                envOverride = ctx.envOverride
            )
            if (insight != null && ctx.persistSidecar) {
                crashReportManager.writeInsight(crashId, CrashInsight.encode(insight))
            }
            withContext(Dispatchers.Main) {
                if (currentContext?.crashId == crashId) {
                    _currentCrashContent.value = text
                    _currentCrashAnalysis.value = CrashReportAnalyzer.analyze(text)
                    _currentCrashInsight.value = insight
                    _currentCrashLog.value = logView
                    _isAnalyzingCrash.value = false
                }
            }
        }
    }

    /**
     * 读取崩溃报告全文。
     *
     * 日志视图只从该报告的会话 sidecar（`{crashId}.log`）读取 —— 那是崩溃当时冻结的
     * 本次启动日志，App 重启后再打开也不会掺入任何历史启动内容。
     */
    fun readCrashReport(fileName: String) {
        scope.launch {
            try {
                val path = crashReportPath(fileName)
                val text = withContext(Dispatchers.IO) {
                    path?.let { File(it).takeIf { f -> f.isFile }?.readText() }
                }
                if (text == null) {
                    reportError(str(R.string.s288))
                    return@launch
                }
                val crashId = fileName.removeSuffix(".txt")
                val loaded = withContext(Dispatchers.IO) {
                    val sections = CrashShareFormatter.extractReportSections(text)
                    val sessionLog = crashReportManager.readSessionLogSidecar(crashId)
                    val parsedAnalysis = CrashReportAnalyzer.analyze(text)
                    val exitCode = sections.exitCode ?: parsedAnalysis.exitCode ?: -1
                    val cachedInsight = crashReportManager.readInsight(crashId)
                    val startedAt = cachedInsight?.session?.startedAt?.takeIf { it > 0L } ?: sections.timeMillis
                    val endedAt = cachedInsight?.session?.endedAt?.takeIf { it > 0L } ?: sections.timeMillis
                    val sessionId = cachedInsight?.session?.id?.takeIf { it.isNotBlank() } ?: sections.sessionId.orEmpty()
                    val ctx = CrashAnalysisContext(
                        crashId = crashId,
                        persistSidecar = true,
                        exitCode = exitCode,
                        logText = sessionLog,
                        sessionId = sessionId,
                        startedAt = startedAt,
                        endedAt = endedAt,
                        fallbackText = text,
                        truncated = cachedInsight?.session?.truncated ?: sections.truncated,
                        fallbackToLatestLog = cachedInsight?.session?.fallbackToLatestLog ?: sections.fallbackToLatestLog,
                        abortText = sections.abortText,
                        nativeReportText = sections.nativeReportText,
                        envOverride = cachedInsight?.env
                    )
                    val insight = cachedInsight
                        ?: buildInsight(
                            crashId = ctx.crashId,
                            exitCode = ctx.exitCode,
                            logText = ctx.logText,
                            sessionId = ctx.sessionId,
                            startedAt = ctx.startedAt,
                            endedAt = ctx.endedAt,
                            fallbackText = ctx.fallbackText,
                            truncated = ctx.truncated,
                            fallbackToLatestLog = ctx.fallbackToLatestLog,
                            abortText = ctx.abortText,
                            nativeReportText = ctx.nativeReportText,
                            envOverride = ctx.envOverride
                        )?.also { crashReportManager.writeInsight(crashId, CrashInsight.encode(it)) }
                    val resolvedCtx = if (ctx.envOverride == null && insight != null) {
                        ctx.copy(envOverride = insight.env)
                    } else ctx
                    val logView = sessionLog.takeIf { it.isNotBlank() }?.let {
                        CrashLogView.from(
                            scopeId = sessionId,
                            startedAt = startedAt,
                            logText = it,
                            truncated = resolvedCtx.truncated,
                            fallbackToLatestLog = resolvedCtx.fallbackToLatestLog
                        )
                    }
                    currentContext = resolvedCtx
                    Triple(insight, logView, parsedAnalysis)
                }
                if (currentContext?.crashId == crashId) {
                    _currentCrashContent.value = text
                    _currentCrashAnalysis.value = loaded.third
                    _currentCrashInsight.value = loaded.first
                    _currentCrashLog.value = loaded.second
                    _isAnalyzingCrash.value = false
                }
            } catch (e: Exception) {
                _isAnalyzingCrash.value = false
                reportError(str(R.string.s289, e.message))
            }
        }
    }

    /** 使用最新规则表、在线知识库与当前环境重新分析当前崩溃报告。 */
    fun reanalyzeCurrentCrash() {
        val ctx = currentContext ?: return
        if (_isAnalyzingCrash.value) return
        _isAnalyzingCrash.value = true
        scope.launch(Dispatchers.IO) {
            val freshAnalysis = CrashReportAnalyzer.analyze(ctx.fallbackText)
            val freshInsight = buildInsight(
                crashId = ctx.crashId,
                exitCode = ctx.exitCode,
                logText = ctx.logText,
                sessionId = ctx.sessionId,
                startedAt = ctx.startedAt,
                endedAt = ctx.endedAt,
                fallbackText = ctx.fallbackText,
                truncated = ctx.truncated,
                fallbackToLatestLog = ctx.fallbackToLatestLog,
                abortText = ctx.abortText,
                nativeReportText = ctx.nativeReportText,
                envOverride = ctx.envOverride
            )
            if (freshInsight != null && ctx.persistSidecar) {
                crashReportManager.writeInsight(ctx.crashId, CrashInsight.encode(freshInsight))
            }
            withContext(Dispatchers.Main) {
                if (currentContext?.crashId == ctx.crashId) {
                    _currentCrashAnalysis.value = freshAnalysis
                    _currentCrashInsight.value = freshInsight
                    _isAnalyzingCrash.value = false
                }
            }
        }
    }

    /** 用户反馈：回写 L2 案例库，让后续相似崩溃的建议更准。 */
    fun recordCrashFeedback(resolved: Boolean) {
        val crashId = _currentCrashInsight.value?.crashId ?: return
        scope.launch(Dispatchers.IO) {
            runCatching { crashCaseStore.recordFeedback(crashId, resolved) }
        }
    }

    /** 关闭崩溃报告详情视图 */
    fun clearCrashContent() {
        currentContext = null
        _isAnalyzingCrash.value = false
        _currentCrashContent.value = null
        _currentCrashAnalysis.value = null
        _currentCrashInsight.value = null
        _currentCrashLog.value = null
    }

    private fun str(id: Int, vararg args: Any?): String =
        app.getString(id, *args)
}
