package com.mineserve.mobile.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashShareFormatterTest {

    private val sampleEnv = EnvInfo(
        core = "Paper",
        coreVersion = "1.21.1",
        mcVersion = "1.21.1",
        javaVersion = "21",
        javaVendor = "Termux",
        heapMb = 2048,
        android = "14",
        abi = "arm64-v8a",
        device = "Xiaomi 14"
    )

    private fun sampleInsight(
        env: EnvInfo = sampleEnv,
        exitCode: Int = 1
    ): CrashInsight = CrashInsight(
        crashId = "crash_20261219_120000",
        generatedAt = 1_700_000_000_000L,
        session = SessionInfo(
            id = "sess-42",
            startedAt = 1_700_000_000_000L,
            endedAt = 1_700_000_030_000L,
            totalLines = 3,
            keyLines = 1
        ),
        env = env,
        trigger = TriggerInfo(exitCode = exitCode),
        extraction = ExtractionInfo(firstException = "java.lang.RuntimeException: boom"),
        cause = CauseBlock(
            primary = InsightCause(
                source = "L1",
                ruleId = "java-cacerts-broken",
                label = "Java 证书库缺失或损坏",
                confidence = "high",
                score = 0.9,
                explain = "这是非常长的一段根因分析说明，不应该出现在分享日志中",
                evidence = listOf(EvidenceLine(2, "trustAnchors parameter must be non-empty"))
            ),
            alternatives = listOf(
                InsightCause(
                    source = "L1",
                    ruleId = "fontconfig-missing",
                    label = "字体运行库缺失",
                    confidence = "medium",
                    score = 0.6,
                    explain = "备选分析也不应该出现在分享日志中"
                )
            )
        ),
        fixes = listOf(
            InsightFix(
                id = "repair-truststore",
                title = "一键修复 Java 证书库",
                steps = listOf("长篇修复步骤不应出现在分享日志中")
            )
        ),
        knowledge = listOf(KnowledgeRef("L1", "java-cacerts-broken", "规则：Java 证书库缺失或损坏")),
        similar = listOf(SimilarCase("crash_old", 1_699_000_000_000L, "旧故障", 0.85, "resolved"))
    )

    private val fullReportText = """
        ====================================
        Minexa 崩溃报告
        时间: 2026-12-19 12:00:00
        会话: sess-42
        退出码: 134
        进程状态: 异常退出
        ====================================

        --- Minexa 应用日志 (最后 2 行，共 2 行) ---
        [app] line 1
        [app] line 2

        --- 启动环境 / native 诊断 ---
        [startMc] 启动环境: 来源=FCL 实现=LibLaunch java=liblaunch.so LD_PRELOAD=libheaptagfix.so
        --- native abort 诊断 (pid=123, exit=134, SIG6) ---
        12-19 12:00:00.123 123 123 F DEBUG : Abort message: 'Check failed'

        --- 关键片段 (异常栈 / Watchdog / 致命错误，共 1 行) ---
        [异常栈 · 第 2-2 行]
        java.lang.RuntimeException: boom

        --- 本次启动日志 (共 3 行) （仅本次启动，已排除历史日志） ---
        [12:00:00] Starting server
        [12:00:01] java.lang.RuntimeException: boom
        [12:00:02] Stopping server

        --- MC 原生崩溃报告 ---
        (本次启动无 MC 原生崩溃报告)
    """.trimIndent()

    @Test
    fun `formatCoreSummary 与 buildEnvTags 不重复拼接版本号`() {
        val dup = EnvInfo(core = "1.14.4", coreVersion = "1.14.4", mcVersion = "1.14.4", javaVersion = "17", heapMb = 1024)
        assertEquals("1.14.4", CrashShareFormatter.formatCoreSummary(dup))
        assertEquals(listOf("1.14.4", "Java 17", "1024MB"), CrashShareFormatter.buildEnvTags(dup))

        val normal = EnvInfo(core = "Paper", coreVersion = "1.21.1", mcVersion = "1.21.1", javaVersion = "21", heapMb = 2048)
        assertEquals("Paper", CrashShareFormatter.formatCoreSummary(normal))
        assertEquals(listOf("Paper", "MC 1.21.1", "Java 21", "2048MB"), CrashShareFormatter.buildEnvTags(normal))
    }

    @Test
    fun `extractReportSections 正确拆分环境、abort、会话日志与空原生报告`() {
        val sections = CrashShareFormatter.extractReportSections(fullReportText)
        assertEquals("2026-12-19 12:00:00", sections.timeText)
        assertTrue(sections.timeMillis > 0L)
        assertEquals("sess-42", sections.sessionId)
        assertEquals(134, sections.exitCode)
        assertNotNull(sections.envSummary)
        assertTrue(sections.envSummary!!.contains("LD_PRELOAD=libheaptagfix.so"))
        assertNotNull(sections.abortText)
        assertTrue(sections.abortText!!.contains("Abort message"))
        assertNotNull(sections.sessionLog)
        assertTrue(sections.sessionLog!!.contains("[12:00:00] Starting server"))
        assertFalse(sections.sessionLog!!.contains("[app] line 1"))
        assertNull(sections.nativeReportText)
        assertFalse(sections.fallbackToLatestLog)
    }

    @Test
    fun `buildSharePayload 只包含环境信息与全部日志而不夹带分析报告与重复片段`() {
        val logView = CrashLogView.from(
            scopeId = "sess-42",
            startedAt = 1_700_000_000_000L,
            logText = "[12:00:00] Starting server\n[12:00:01] java.lang.RuntimeException: boom\n[12:00:02] Stopping server"
        )
        val payload = CrashShareFormatter.buildSharePayload(
            content = fullReportText,
            insight = sampleInsight(exitCode = 134),
            logView = logView
        )

        // 必须保留环境与全部日志及 native abort
        assertTrue("应包含环境信息段：\n$payload", payload.contains("--- 环境信息 ---"))
        assertTrue("应包含核心信息：\n$payload", payload.contains("Paper"))
        assertTrue("应包含 Java 与来源：\n$payload", payload.contains("Java: 21 (Termux)"))
        assertTrue("应包含堆内存：\n$payload", payload.contains("-Xmx 2048 MB"))
        assertTrue("应包含设备信息：\n$payload", payload.contains("Xiaomi 14 · Android 14 · arm64-v8a"))
        assertTrue("应包含启动参数摘要：\n$payload", payload.contains("LD_PRELOAD=libheaptagfix.so"))
        assertTrue("应包含全部日志：\n$payload", payload.contains("[12:00:00] Starting server"))
        assertTrue("应包含全部日志尾行：\n$payload", payload.contains("[12:00:02] Stopping server"))
        assertTrue("应保留 native abort 诊断：\n$payload", payload.contains("Abort message: 'Check failed'"))

        // 必须去掉冗长的分析、修复建议、备选、历史、知识来源、应用日志与重复的关键片段
        assertFalse("不应包含分析报告标题：\n$payload", payload.contains("崩溃分析报告"))
        assertFalse("不应包含根因长说明：\n$payload", payload.contains("不应该出现在分享日志中"))
        assertFalse("不应包含修复步骤：\n$payload", payload.contains("长篇修复步骤不应出现在分享日志中"))
        assertFalse("不应包含备选分析：\n$payload", payload.contains("备选分析也不应该出现在分享日志中"))
        assertFalse("不应包含相似案例：\n$payload", payload.contains("crash_old"))
        assertFalse("不应包含知识来源：\n$payload", payload.contains("知识来源"))
        assertFalse("不应包含重复的关键片段段：\n$payload", payload.contains("--- 关键片段"))
        assertFalse("不应包含冗余 Minexa 应用日志段：\n$payload", payload.contains("[app] line 1"))
        assertFalse("不应包含空原生崩溃占位符：\n$payload", payload.contains("本次启动无 MC 原生崩溃报告"))
    }

    @Test
    fun `buildSharePayload 在无 sidecar 时从报告文本提取会话日志并排除关键片段`() {
        val payload = CrashShareFormatter.buildSharePayload(
            content = fullReportText,
            insight = null,
            logView = null
        )
        assertTrue(payload.contains("--- 环境信息 ---"))
        assertTrue(payload.contains("退出码: 134"))
        assertTrue(payload.contains("[12:00:00] Starting server"))
        assertTrue(payload.contains("Abort message: 'Check failed'"))
        assertFalse(payload.contains("--- 关键片段"))
        assertFalse(payload.contains("[app] line 1"))
    }

    @Test
    fun `exitCode 为 -1 时不输出到分享正文与预览`() {
        val payload = CrashShareFormatter.buildSharePayload(
            content = "Minexa 启动失败\njava.lang.IllegalStateException: bad config",
            insight = sampleInsight(exitCode = -1),
            logView = null
        )
        assertFalse("不应输出 退出码: -1：\n$payload", payload.contains("退出码: -1"))
        val preview = CrashShareFormatter.buildSharePreview(
            content = "Minexa 启动失败",
            insight = sampleInsight(exitCode = -1),
            logView = null
        )
        assertFalse("预览不应输出 退出码: -1：\n$preview", preview.contains("退出码: -1"))
        assertTrue("预览应提示附件文件名：\n$preview", preview.contains("minexa-crash-log.txt"))
    }

    @Test
    fun `日志中仅出现 abort 标题行时不误判跳过正文`() {
        val logView = CrashLogView.from(
            scopeId = "sess-42",
            startedAt = 1_700_000_000_000L,
            logText = "Starting\n--- native abort 诊断 (pid=123, exit=134, SIG6) ---\nExiting"
        )
        val payload = CrashShareFormatter.buildSharePayload(
            content = fullReportText,
            insight = sampleInsight(exitCode = 134),
            logView = logView
        )
        assertTrue("应仍附上真实的 Abort message 正文：\n$payload", payload.contains("Abort message: 'Check failed'"))
    }

    @Test
    fun `无会话日志兜底时剥离重复报告头横幅与空占位行`() {
        val noSessionReport = """
            ====================================
            Minexa 崩溃报告
            时间: 2026-12-19 12:00:00
            会话: sess-42
            退出码: 134
            进程状态: 异常退出
            ====================================

            --- Minexa 应用日志 (最后 1 行，共 1 行) ---
            [startMc] failed to spawn

            --- 启动环境 / native 诊断 ---
            (本次启动没有环境摘要：进程未走到 startMc)

            --- 关键片段 (共 1 行) ---
            dup line

            --- 本次启动日志 (共 0 行) ---
            (说明: 本次启动没有产生任何输出)

            --- MC 原生崩溃报告 ---
            (本次启动无 MC 原生崩溃报告)
        """.trimIndent()

        val payload = CrashShareFormatter.buildSharePayload(
            content = noSessionReport,
            insight = sampleInsight(exitCode = 134),
            logView = null
        )
        assertFalse("兜底不应重复输出 ==== 横幅：\n$payload", payload.contains("===="))
        assertFalse("兜底不应保留关键片段：\n$payload", payload.contains("dup line"))
        assertFalse("兜底不应保留空环境占位符：\n$payload", payload.contains("本次启动没有环境摘要"))
        assertFalse("兜底不应保留空原生报告占位符：\n$payload", payload.contains("本次启动无 MC 原生崩溃报告"))
        assertTrue("无会话日志时应保留应用启动日志：\n$payload", payload.contains("[startMc] failed to spawn"))
    }
}
