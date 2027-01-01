package com.mineserve.mobile.server

import java.text.SimpleDateFormat
import java.util.Locale

/**
 * 崩溃日志分析与分享的纯 JVM 格式化/解析工具。
 *
 * 负责两件事：
 * 1. 从 `CrashReportManager` 生成的 `.txt` 报告中安全拆出启动环境、native abort、
 *    本次启动日志与 MC 原生崩溃报告，避免重复或丢失诊断上下文；
 * 2. 生成**精简、聚焦「环境信息 + 全部日志」**的分享文本，不再夹带冗长的分析正文、
 *    修复建议、相似案例、知识来源与重复的关键片段。
 */
object CrashShareFormatter {

    data class ReportSections(
        val timeText: String? = null,
        val timeMillis: Long = 0L,
        val sessionId: String? = null,
        val exitCode: Int? = null,
        val envSummary: String? = null,
        val abortText: String? = null,
        val sessionLog: String? = null,
        val nativeReportText: String? = null,
        val fallbackToLatestLog: Boolean = false,
        val truncated: Boolean = false
    )

    private val TIME_REGEX = Regex("""^时间:\s*(\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2})""", RegexOption.MULTILINE)
    private val SESSION_REGEX = Regex("""^会话:\s*(\S+)""", RegexOption.MULTILINE)
    private val EXIT_CODE_REGEX = Regex("""^退出码:\s*(-?\d+)""", RegexOption.MULTILINE)

    private const val MARKER_APP_LOG = "--- Mineoxa 应用日志"
    private const val LEGACY_MARKER_APP_LOG = "--- Minexa 应用日志"
    private const val MARKER_ENV_DIAG = "--- 启动环境 / native 诊断 ---"
    private const val MARKER_KEY_SEG = "--- 关键片段"
    private const val MARKER_SESSION_LOG = "--- 本次启动日志"
    private const val MARKER_NATIVE_REPORT = "--- MC 原生崩溃报告 ---"
    private const val MARKER_ABORT = "--- native abort 诊断"

    private val ENV_PLACEHOLDER_PREFIXES = listOf(
        "(本次启动没有环境摘要",
        "(未采集到 native abort 诊断"
    )
    private val LOG_PLACEHOLDER_PREFIXES = listOf(
        "(说明: 本次启动没有产生任何输出",
        "(说明: 日志超出 4MB 上限"
    )
    private val NATIVE_PLACEHOLDER_PREFIXES = listOf(
        "(本次启动无 MC 原生崩溃报告)"
    )

    /** 规范化核心与版本号拼接，避免 `1.14.4 1.14.4` 之类的重复显示。 */
    fun formatCoreSummary(env: EnvInfo): String {
        val core = env.core.trim()
        val cv = env.coreVersion.trim()
        val mc = env.mcVersion.trim()
        return buildString {
            if (core.isNotEmpty() && !core.equals("unknown", ignoreCase = true)) {
                append(core)
            }
            if (cv.isNotEmpty() &&
                !cv.equals(core, ignoreCase = true) &&
                !cv.equals(mc, ignoreCase = true)
            ) {
                if (isNotEmpty()) append(' ')
                append(cv)
            }
            if (isEmpty() && mc.isNotEmpty()) {
                append(mc)
            }
        }.ifBlank { env.core.ifBlank { "unknown" } }
    }

    /** 顶部环境胶囊列表（自动去重）。 */
    fun buildEnvTags(env: EnvInfo): List<String> = buildList {
        val coreText = formatCoreSummary(env)
        if (coreText.isNotBlank() && !coreText.equals("unknown", ignoreCase = true)) {
            add(coreText)
        }
        val mc = env.mcVersion.trim()
        if (mc.isNotEmpty() && !coreText.contains(mc, ignoreCase = true)) {
            add("MC $mc")
        }
        if (env.javaVersion.isNotBlank()) {
            add("Java ${env.javaVersion.trim()}")
        }
        if (env.heapMb > 0) {
            add("${env.heapMb}MB")
        }
    }

    /** 解析标准崩溃报告 `.txt` 中的各段落。 */
    fun extractReportSections(reportText: String): ReportSections {
        if (reportText.isBlank()) return ReportSections()
        val timeText = TIME_REGEX.find(reportText)?.groupValues?.getOrNull(1)?.trim()
        val timeMillis = timeText?.let { parseReportTimeMillis(it) } ?: 0L
        val sessionId = SESSION_REGEX.find(reportText)?.groupValues?.getOrNull(1)?.trim()
            ?.takeUnless { it.equals("unknown", ignoreCase = true) }
        val exitCode = EXIT_CODE_REGEX.find(reportText)?.groupValues?.getOrNull(1)?.toIntOrNull()

        val lines = reportText.lines()
        val envSectionLines = sliceSection(lines, MARKER_ENV_DIAG)
        val envLines = mutableListOf<String>()
        val abortLines = mutableListOf<String>()
        var inAbort = false
        for (line in envSectionLines) {
            val trimmed = line.trim()
            if (trimmed.startsWith(MARKER_ABORT)) {
                inAbort = true
                abortLines += line
                continue
            }
            if (inAbort) {
                abortLines += line
            } else if (trimmed.isNotEmpty() && ENV_PLACEHOLDER_PREFIXES.none { trimmed.startsWith(it) }) {
                envLines += line
            }
        }

        val sessionHeaderLine = lines.firstOrNull { it.trim().startsWith(MARKER_SESSION_LOG) }.orEmpty()
        val fallbackToLatestLog = sessionHeaderLine.contains("回退 latest.log")
        val rawSessionLines = sliceSection(lines, MARKER_SESSION_LOG)
        val truncated = rawSessionLines.any { it.contains("超出 4MB 上限") }
        val cleanedSessionLines = rawSessionLines.filterNot { line ->
            val trimmed = line.trim()
            LOG_PLACEHOLDER_PREFIXES.any { trimmed.startsWith(it) }
        }.dropLastWhile { it.isBlank() }

        val rawNativeLines = sliceSection(lines, MARKER_NATIVE_REPORT)
        val cleanedNativeLines = rawNativeLines.filterNot { line ->
            val trimmed = line.trim()
            NATIVE_PLACEHOLDER_PREFIXES.any { trimmed.startsWith(it) }
        }.dropWhile { it.isBlank() }.dropLastWhile { it.isBlank() }

        return ReportSections(
            timeText = timeText,
            timeMillis = timeMillis,
            sessionId = sessionId,
            exitCode = exitCode,
            envSummary = envLines.joinToString("\n").trim().takeIf { it.isNotEmpty() },
            abortText = abortLines.joinToString("\n").trim().takeIf { it.isNotEmpty() },
            sessionLog = cleanedSessionLines.joinToString("\n").takeIf { it.isNotBlank() },
            nativeReportText = cleanedNativeLines.joinToString("\n").takeIf { it.isNotBlank() },
            fallbackToLatestLog = fallbackToLatestLog,
            truncated = truncated
        )
    }

    /**
     * 构建精简的分享文本：仅保留**环境信息 + 全部日志**（以及存在真实内容时的 native abort / MC 原生崩溃报告）。
     */
    fun buildSharePayload(
        content: String,
        insight: CrashInsight?,
        logView: CrashLogView?,
        fallbackExitCode: Int? = null,
        thermalSummary: String? = null
    ): String {
        val sections = extractReportSections(content)
        val env = insight?.env
        val exitCode = insight?.trigger?.exitCode?.takeIf { it >= 0 }
            ?: fallbackExitCode?.takeIf { it >= 0 }
            ?: sections.exitCode?.takeIf { it >= 0 }
        val fullLogLines: List<String> = when {
            logView != null && logView.lines.isNotEmpty() -> logView.lines
            !sections.sessionLog.isNullOrBlank() -> sections.sessionLog.lines()
            else -> emptyList()
        }
        val needOverlapCheck = sections.envSummary != null ||
            sections.abortText != null ||
            sections.nativeReportText != null
        val fullLogJoined = if (needOverlapCheck && fullLogLines.isNotEmpty()) {
            fullLogLines.joinToString("\n")
        } else {
            ""
        }

        return buildString {
            appendLine("=== Mineoxa 崩溃日志 ===")
            appendLine()

            // 1. 环境信息（高密度、去重、无冗余）
            appendEnvHeader(
                env = env,
                exitCode = exitCode,
                userStop = insight?.trigger?.userStop == true,
                timeText = sections.timeText,
                sessionId = insight?.session?.id?.takeIf { it.isNotBlank() } ?: sections.sessionId,
                envSummary = sections.envSummary?.takeUnless { fullLogJoined.isNotEmpty() && fullLogJoined.contains(it) },
                thermalSummary = thermalSummary
            )
            appendLine()

            // 2. 全部日志（无重复的关键片段、无长篇分析报告）
            val scopeFlags = buildList {
                if (logView?.fallbackToLatestLog == true || sections.fallbackToLatestLog) add("回退 latest.log")
                if (logView?.truncated == true || sections.truncated) add("已截断，仅保留尾部")
            }
            val scopeSuffix = if (scopeFlags.isNotEmpty()) "（${scopeFlags.joinToString(" · ")}）" else ""

            if (fullLogLines.isNotEmpty()) {
                appendLine("--- 全部日志（共 ${fullLogLines.size} 行）$scopeSuffix ---")
                fullLogLines.forEach { appendLine(it) }
            } else {
                // 没有独立的会话日志（例如启动前异常或旧报告无本次启动段）时，
                // 去除重复报告头、关键片段与空占位段后直接保留有效输出。
                val fallbackBody = stripRedundantSections(content).trim()
                appendLine("--- 全部日志$scopeSuffix ---")
                if (fallbackBody.isNotEmpty()) {
                    appendLine(fallbackBody)
                } else {
                    appendLine("(本次运行没有产生日志输出)")
                }
            }

            // 3. 若存在 native abort 诊断且尚未包含在全部日志中，补充附上（native 退出场景的唯一关键证据）
            sections.abortText?.takeIf {
                fullLogLines.isNotEmpty() && !contentAlreadyIncluded(fullLogJoined, it)
            }?.let {
                appendLine()
                appendLine(it)
            }

            // 4. 若存在真实 MC 原生崩溃报告且尚未包含在全部日志中，补充附上
            sections.nativeReportText?.takeIf {
                fullLogLines.isNotEmpty() && !contentAlreadyIncluded(fullLogJoined, it)
            }?.let {
                appendLine()
                appendLine(MARKER_NATIVE_REPORT)
                appendLine(it)
            }
        }.trimEnd() + "\n"
    }

    /**
     * 分享附件成功时的精简 `EXTRA_TEXT` 摘要（仅环境概要 + 行数 + 附件提示），
     * 避免社交软件同时发出「超长文本墙 + 文件附件」造成重复。
     */
    fun buildSharePreview(
        content: String,
        insight: CrashInsight?,
        logView: CrashLogView?,
        fallbackExitCode: Int? = null
    ): String {
        val sections = extractReportSections(content)
        val env = insight?.env
        val exitCode = insight?.trigger?.exitCode?.takeIf { it >= 0 }
            ?: fallbackExitCode?.takeIf { it >= 0 }
            ?: sections.exitCode?.takeIf { it >= 0 }
        val lineCount = when {
            logView != null && logView.lines.isNotEmpty() -> logView.lines.size
            !sections.sessionLog.isNullOrBlank() -> sections.sessionLog.lines().size
            else -> 0
        }
        return buildString {
            appendLine("Mineoxa 崩溃日志（含环境信息与全部日志，详见附件 minexa-crash-log.txt）")
            if (env != null) {
                val coreText = formatCoreSummary(env)
                val mcText = env.mcVersion.trim()
                val corePart = if (mcText.isNotEmpty() && !coreText.contains(mcText, ignoreCase = true)) {
                    "$coreText (MC $mcText)"
                } else coreText
                val javaPart = env.javaVersion.trim().takeIf { it.isNotEmpty() }?.let { "Java $it" }
                val heapPart = env.heapMb.takeIf { it > 0 }?.let { "${it}MB" }
                val summary = listOfNotNull(corePart.takeIf { it.isNotBlank() }, javaPart, heapPart)
                    .joinToString(" · ")
                if (summary.isNotEmpty()) appendLine("环境: $summary")
            }
            if (exitCode != null) appendLine("退出码: $exitCode")
            if (lineCount > 0) appendLine("日志行数: $lineCount 行")
        }.trimEnd()
    }

    private fun StringBuilder.appendEnvHeader(
        env: EnvInfo?,
        exitCode: Int?,
        userStop: Boolean,
        timeText: String?,
        sessionId: String?,
        envSummary: String?,
        thermalSummary: String? = null
    ) {
        appendLine("--- 环境信息 ---")
        if (env != null) {
            val coreText = formatCoreSummary(env)
            val mcText = env.mcVersion.trim()
            val coreLine = buildString {
                append("核心: ").append(coreText)
                if (mcText.isNotEmpty() && !coreText.contains(mcText, ignoreCase = true)) {
                    append(" (MC ").append(mcText).append(')')
                }
            }
            appendLine(coreLine)
            if (env.javaVersion.isNotBlank()) {
                val vendor = env.javaVendor.trim()
                append("Java: ").append(env.javaVersion.trim())
                if (vendor.isNotEmpty()) append(" (").append(vendor).append(')')
                appendLine()
            }
            if (env.heapMb > 0) {
                appendLine("堆内存: -Xmx ${env.heapMb} MB")
            }
            val deviceParts = listOfNotNull(
                env.device.trim().takeIf { it.isNotEmpty() },
                env.android.trim().takeIf { it.isNotEmpty() }?.let { "Android $it" },
                env.abi.trim().takeIf { it.isNotEmpty() }
            )
            if (deviceParts.isNotEmpty()) {
                appendLine("设备: ${deviceParts.joinToString(" · ")}")
            }
        }
        if (exitCode != null) {
            val stopSuffix = if (userStop) "（用户主动停止）" else ""
            appendLine("退出码: $exitCode$stopSuffix")
        }
        timeText?.let { appendLine("时间: $it") }
        if (!sessionId.isNullOrBlank()) {
            appendLine("会话: $sessionId")
        }
        if (!thermalSummary.isNullOrBlank()) {
            appendLine("温控: $thermalSummary")
        }
        envSummary?.let { appendLine("启动参数: $it") }
    }

    private fun contentAlreadyIncluded(fullLogJoined: String, snippet: String): Boolean {
        if (fullLogJoined.isEmpty()) return false
        if (fullLogJoined.contains(snippet)) return true
        // 跳过 `--- xxx ---` 标题行与 `(来源: ...)` 注解，用实际正文行判定是否已包含
        val bodyLines = snippet.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("---") && !it.startsWith("(来源:") }
            .take(2)
            .toList()
        if (bodyLines.isEmpty()) return true
        return bodyLines.all { fullLogJoined.contains(it) }
    }

    /** 从标准报告文本中截取指定 `--- xxx ---` 段落内容，遇到下一个 `--- ` 分段头即停止。 */
    private fun sliceSection(lines: List<String>, startPrefix: String): List<String> {
        val startIndex = lines.indexOfFirst { it.trim().startsWith(startPrefix) }
        if (startIndex < 0) return emptyList()
        val result = mutableListOf<String>()
        for (i in (startIndex + 1) until lines.size) {
            val trimmed = lines[i].trim()
            if (isTopLevelSectionHeader(trimmed)) break
            result += lines[i]
        }
        return result
    }

    private fun isTopLevelSectionHeader(trimmed: String): Boolean {
        if (!trimmed.startsWith("--- ")) return false
        return trimmed.startsWith(MARKER_APP_LOG) ||
            trimmed.startsWith(LEGACY_MARKER_APP_LOG) ||
            trimmed.startsWith(MARKER_ENV_DIAG) ||
            trimmed.startsWith(MARKER_KEY_SEG) ||
            trimmed.startsWith(MARKER_SESSION_LOG) ||
            trimmed.startsWith(MARKER_NATIVE_REPORT)
    }

    /** 兜底路径：剥离标准报告的重复头部横幅、「关键片段」重复段与空占位符，保留有效日志。 */
    private fun stripRedundantSections(raw: String): String {
        val lines = raw.lines()
        val hasStandardSections = lines.any {
            val t = it.trim()
            isTopLevelSectionHeader(t) || t.startsWith("====")
        }
        if (!hasStandardSections) return raw

        val out = mutableListOf<String>()
        var skipSection = false
        var inHeaderBanner = false
        var bannerCount = 0
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("====") && bannerCount < 2) {
                bannerCount++
                inHeaderBanner = bannerCount == 1
                continue
            }
            if (inHeaderBanner) continue
            if (trimmed.startsWith(MARKER_KEY_SEG)) {
                skipSection = true
                continue
            }
            if (skipSection && isTopLevelSectionHeader(trimmed)) {
                skipSection = false
            }
            if (skipSection) continue
            if (ENV_PLACEHOLDER_PREFIXES.any { trimmed.startsWith(it) }) continue
            if (LOG_PLACEHOLDER_PREFIXES.any { trimmed.startsWith(it) }) continue
            if (NATIVE_PLACEHOLDER_PREFIXES.any { trimmed.startsWith(it) }) continue
            if (trimmed.startsWith(MARKER_NATIVE_REPORT)) {
                val nativeLines = sliceSection(lines, MARKER_NATIVE_REPORT)
                    .filterNot { n -> NATIVE_PLACEHOLDER_PREFIXES.any { n.trim().startsWith(it) } }
                if (nativeLines.all { it.isBlank() }) {
                    skipSection = true
                    continue
                }
            }
            out += line
        }
        return out.joinToString("\n").replace(Regex("""\n{3,}"""), "\n\n")
    }

    private fun parseReportTimeMillis(text: String): Long = runCatching {
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse(text)?.time ?: 0L
    }.getOrDefault(0L)
}
