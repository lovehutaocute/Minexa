package com.mineserve.mobile.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 结构化崩溃分析引擎的行为测试。
 *
 * 用 2026-11 真实用户日志回放：JDK cacerts 损坏导致 Forge/Fabric 安装器全部 HTTPS
 * 失败，旧版把它误诊成「字体运行库缺失」。这里断言新的三层分析链路能：
 *  1) 把 cacerts 规则排到主因；
 *  2) 给出可执行修复（重装 Java）；
 *  3) 证据能回链到具体行号；
 *  4) 相似历史案例与用户反馈能进入结论。
 */
class CrashInsightEngineTest {

    private fun ruleAsset(): File {
        val candidates = listOf(
            File("src/main/assets/rules/server_errors.json"),
            File("app/src/main/assets/rules/server_errors.json")
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("找不到规则文件：${candidates.joinToString { it.absolutePath }}")
    }

    @Before
    fun loadRules() {
        CrashReportAnalyzer.loadFromJson(ruleAsset().readText())
    }

    private val env = EnvInfo(
        core = "Fabric",
        coreVersion = "1.21.1",
        mcVersion = "1.21.1",
        javaVersion = "21",
        javaVendor = "Termux",
        heapMb = 2048,
        android = "14",
        abi = "arm64-v8a",
        device = "Test Device"
    )

    private val cacertsLog = """
        [12:00:00] [main/INFO]: Downloading Minecraft Server
        [12:00:01] [main/WARN]: fontconfig error: Cannot load default config file
        [12:00:05] [main/ERROR]: Exception in thread "main" java.lang.RuntimeException: Failed to setup fabric server
        at net.fabricmc.installer.ServerLauncher.main(ServerLauncher.java:56)
        Caused by: java.io.IOException: Request to https://launchermeta.mojang.com/mc/game/version_manifest_v2.json using DIRECT failed
        at net.fabricmc.installer.util.HttpClient.tryWithProxy(HttpClient.java:179)
        Caused by: javax.net.ssl.SSLException: [internal_error] Unexpected error: java.security.InvalidAlgorithmParameterException: the trustAnchors parameter must be non-empty
        at java.base/sun.security.ssl.X509TrustManagerImpl.checkServerTrusted(X509TrustManagerImpl.java:132)
        [12:00:06] [main/ERROR]: Server stop requested
    """.trimIndent()

    private fun input(logText: String) = CrashInsightEngine.Input(
        crashId = "crash_test_1",
        env = env,
        trigger = TriggerInfo(exitCode = 1),
        logText = logText,
        sessionId = "session-1",
        startedAt = 1_700_000_000_000,
        endedAt = 1_700_000_060_000
    )

    @Test
    fun `cacerts 损坏是主因且给出一键修复`() {
        val insight = CrashInsightEngine().analyze(input(cacertsLog))
        val primary = insight.primaryCause
        assertNotNull("应给出主因", primary)
        assertEquals("java-cacerts-broken", primary!!.ruleId)
        assertEquals("high", primary.confidence)
        assertTrue("主因必须带上证据：${primary.evidence}", primary.evidence.any { it.text.contains("trustAnchors") })
        assertTrue("证据行号必须有效：${primary.evidence.map { it.line }}", primary.evidence.all { it.line > 0 })

        val fix = insight.fixes.firstOrNull()
        assertNotNull("必须给出可执行修复", fix)
        // 一键修复：App 内直接执行重装/重建证书库，而不是把用户丢到环境页自己摸索。
        assertEquals("repair-truststore", fix!!.id)
        assertEquals("action:repair-truststore", fix.appAction)
        assertTrue("修复步骤不能为空", fix.steps.isNotEmpty())
    }

    @Test
    fun `fontconfig 命中只作为备选且标注被排除原因`() {
        val insight = CrashInsightEngine().analyze(input(cacertsLog))
        val fontAlt = insight.cause.alternatives.firstOrNull { it.ruleId == "fontconfig-missing" }
        assertNotNull("fontconfig 命中仍应展示，不静默丢弃", fontAlt)
        assertNotNull("备选需要说明为什么不作为主因", fontAlt!!.rejectedReason)
        assertTrue("备选不得排到主因之上", fontAlt.score < insight.primaryCause!!.score)
    }

    @Test
    fun `结构化字段与会话统计完整`() {
        val insight = CrashInsightEngine().analyze(input(cacertsLog))
        assertTrue(
            "首个异常应被提取：${insight.extraction.firstException}",
            insight.extraction.firstException!!.contains("Exception")
        )
        assertTrue(insight.extraction.causedBy.any { it.contains("trustAnchors") })
        assertTrue("应识别 cacerts 标记", insight.extraction.markers.contains("trustAnchors"))
        assertFalse(insight.extraction.fingerprint.isBlank())
        assertEquals(env, insight.env)
        assertEquals(1, insight.trigger.exitCode)
        assertTrue(insight.session.totalLines > 0)
        assertTrue("关键片段行数应大于 0", insight.session.keyLines > 0)
        assertEquals("session-1", insight.session.id)
    }

    @Test
    fun `Markdown 报告包含根因与修复`() {
        val md = CrashInsightEngine().analyze(input(cacertsLog)).toMarkdown()
        assertTrue(md.contains("Java 证书库缺失或损坏"))
        assertTrue(md.contains("修复建议"))
        assertTrue(md.contains("一键修复 Java 证书库"))
    }

    @Test
    fun `JSON 编解码可往返`() {
        val insight = CrashInsightEngine().analyze(input(cacertsLog))
        val decoded = CrashInsight.decode(CrashInsight.encode(insight))
        assertNotNull(decoded)
        assertEquals(insight.crashId, decoded!!.crashId)
        assertEquals(insight.primaryCause?.ruleId, decoded.primaryCause?.ruleId)
        assertEquals(insight.fixes.size, decoded.fixes.size)
    }

    @Test
    fun `历史案例写入后可被相似检索命中并在反馈后加权`() {
        val dir = Files.createTempDirectory("crash-cases").toFile().also { it.deleteRecursively() }
        val store = CrashCaseStore(dir)
        val engine = CrashInsightEngine(store)

        val first = engine.analyze(input(cacertsLog))
        assertEquals("首次分析应写入一条案例", 1, store.load().size)

        // 同一设备再次崩溃：结构字段一致 + 同一异常类 → 相似度必须过阈值
        val again = engine.analyze(input(cacertsLog).copy(crashId = "crash_test_2"))
        assertTrue("应命中相似历史案例：${again.similar}", again.similar.isNotEmpty())
        assertEquals("crash_test_1", again.similar.first().crashId)

        // 反馈后案例标记为已解决，并参与后续置信度加权
        assertTrue(store.recordFeedback(first.crashId, resolved = true))
        val resolved = store.load().first { it.crashId == first.crashId }
        assertEquals("resolved", resolved.resolution)
        dir.deleteRecursively()
    }

    @Test
    fun `无规则命中且无历史时导出空主因而不崩溃`() {
        val insight = CrashInsightEngine().analyze(input("一切正常，没有任何异常行。"))
        assertEquals(null, insight.primaryCause)
        assertTrue(insight.fixes.isNotEmpty() || insight.extraction.firstException == null)
    }

    // ── 2026-11 用户反馈：Paper 1.20.1 + FCL Java 17，exit=134，本次启动只有 3 行 ──
    //
    // 开发者侧无法复现，唯一可用的证据就是这两行 + logcat 里的 abort message。
    // 这里把它固化成回放用例：只要日志里出现 Pointer tag 截断告警，
    // 主因就必须是「堆指针标签未关闭」，而不是笼统的「native 信号退出」。

    private val abortLog = """
        Downloading mojang_1.20.1.jar
        Pointer tag for 0x77f8906580 was truncated, see 'https://source.android.com/devices/tech/debug/tagged-pointers'.
    """.trimIndent()

    private val abortDiagnostics = """
        --- native abort 诊断 (pid=12345, exit=134, SIG6) ---
        11-16 15:28:36.123  1234  1234 F libc    : Fatal signal 6 (SIGABRT), code=-6, pid 12345 (java)
        11-16 15:28:36.200  1234  1234 F DEBUG   : Abort message: 'Check failed: tagged pointer'
        11-16 15:28:36.210  1234  1234 F DEBUG   : backtrace:
        11-16 15:28:36.220  1234  1234 F DEBUG   :       #00 pc 00000000000abcd libc.so
    """.trimIndent()

    @Test
    fun `exit134 且日志有 Pointer tag 时归因为堆标签未关闭`() {
        val insight = CrashInsightEngine().analyze(
            CrashInsightEngine.Input(
                crashId = "crash_20261116_152836",
                env = env.copy(core = "Paper", coreVersion = "1.20.1", mcVersion = "1.20.1", javaVersion = "17", javaVendor = "FCL"),
                trigger = TriggerInfo(exitCode = 134),
                logText = abortLog,
                abortText = abortDiagnostics
            )
        )
        val primary = insight.primaryCause
        assertNotNull("exit=134 必须给出主因（否则只能是「未能明确归因」）", primary)
        assertEquals("heap-tag-truncated", primary!!.ruleId)
        assertEquals("high", primary.confidence)
        assertTrue(
            "证据必须回链到 Pointer tag 那一行：${primary.evidence}",
            primary.evidence.any { it.text.contains("Pointer tag") }
        )
        assertEquals("switch-java-vendor", insight.fixes.firstOrNull()?.id)
        // 通用 native 退出规则仍作为备选出现，用户才能理解 134 本身的含义
        assertTrue(
            "应同时给出 native-signal-exit 备选：${insight.cause.alternatives.map { it.ruleId }}",
            insight.cause.alternatives.any { it.ruleId == "native-signal-exit" }
        )
        assertTrue("heap-tag 标记要进指纹", insight.extraction.markers.contains("Pointer tag for"))
    }

    @Test
    fun `exit134 且日志无特征时靠退出码归因为 native 信号退出`() {
        val insight = CrashInsightEngine().analyze(
            CrashInsightEngine.Input(
                crashId = "crash_x",
                env = env,
                trigger = TriggerInfo(exitCode = 134),
                logText = "一切正常，没有任何异常行。"
            )
        )
        // 这条断言同时守护 exitCodes 规则：会话日志里不写「退出码: N」，
        // 若不显式把 trigger.exitCode 传给 matchAll，这里会退化成空主因。
        assertEquals("native-signal-exit", insight.primaryCause?.ruleId)
        assertEquals("collect-native-abort", insight.fixes.firstOrNull()?.id)
    }

    @Test
    fun `Paper 1_14_4 使用 Java 17 退出码 0 时识别为 Java 版本过高`() {
        val log = """
            [startMc] 启动环境: 来源=Termux 实现=LibLaunch(PatchedJdk) java=liblaunch.so jre=java-17-openjdk
            Unsupported Java detected (61.0). Only up to Java 13 is supported.
        """.trimIndent()
        val insight = CrashInsightEngine().analyze(
            CrashInsightEngine.Input(
                crashId = "crash_20261214_212554",
                env = env.copy(core = "Paper", coreVersion = "1.14.4", mcVersion = "1.14.4", javaVersion = "17"),
                trigger = TriggerInfo(exitCode = 0),
                logText = log
            )
        )
        assertEquals("java-version-too-high", insight.primaryCause?.ruleId)
        assertEquals("high", insight.primaryCause?.confidence)
        assertEquals("downgrade-java", insight.fixes.firstOrNull()?.id)
        assertTrue(
            "证据应回链到 Unsupported Java 行：${insight.primaryCause?.evidence}",
            insight.primaryCause?.evidence?.any { it.text.contains("Unsupported Java detected") } == true
        )
    }

    @Test
    fun `FCL Java 17 libinstrument hs_err 崩溃准确归因且不抓内部异常作证据`() {
        val hsErrLog = """
            [startMc] 启动环境: 来源=FCL 实现=LibLaunch(PatchedJdk) java=liblaunch.so jre=java-17
            #
            # A fatal error has been detected by the Java Runtime Environment:
            #
            #  SIGSEGV (0xb) at pc=0x0000006dc6288318, pid=18686, tid=18690
            # Problematic frame:
            # C  [libinstrument.so+0x7318]
            #
            Java frames: (J=compiled Java code, j=interpreted, Vv=VM code)
            j  sun.instrument.InstrumentationImpl.appendToClassLoaderSearch0(JLjava/lang/String;Z)V+0 java.instrument@17.0.10
            j  io.papermc.paperclip.Agent.addToClassPath(Ljava/nio/file/Path;)V+35

            Internal exceptions (1 events):
            Event: 0.241 Thread 0xb400006f3920a040 Exception <a 'java/lang/NoSuchMethodError'{0x00000000c008b7c0}: 'void java.lang.invoke.DirectMethodHandle${'$'}Holder.invokeStatic(java.lang.Object)'>

            Dynamic libraries:
            6dd52bb000-6dd6059000 r-xp 00000000 fe:4e 1242055 /data/data/com.mineserve.mobile/files/jvm-fcl/java-17/lib/server/libjvm.so
        """.trimIndent()

        val insight = CrashInsightEngine().analyze(
            CrashInsightEngine.Input(
                crashId = "crash_20261214_213751",
                env = env.copy(core = "Paper", coreVersion = "1.14.4", mcVersion = "1.14.4", javaVersion = "17", javaVendor = "FCL"),
                trigger = TriggerInfo(exitCode = 134),
                logText = hsErrLog
            )
        )
        assertEquals("fcl-libinstrument-crash", insight.primaryCause?.ruleId)
        assertEquals("high", insight.primaryCause?.confidence)
        assertEquals("switch-java-vendor-libinstrument", insight.fixes.firstOrNull()?.id)
        assertTrue(
            "主因证据应指向 Problematic frame / libinstrument.so：${insight.primaryCause?.evidence}",
            insight.primaryCause?.evidence?.any { it.text.contains("libinstrument.so") } == true
        )
        val nativeAlt = insight.cause.alternatives.firstOrNull { it.ruleId == "native-signal-exit" }
        assertNotNull("应保留 native-signal-exit 作为补充说明", nativeAlt)
        assertFalse(
            "native-signal-exit 不应抓取 Internal exceptions 作为证据：${nativeAlt!!.evidence}",
            nativeAlt.evidence.any { it.text.contains("Internal exceptions") || it.text.contains("NoSuchMethodError") }
        )
        assertTrue(
            "不应误报缺库或类不匹配：${insight.cause.alternatives.map { it.ruleId }}",
            insight.cause.alternatives.none { it.ruleId == "missing-native-library" || it.ruleId == "classpath-mismatch" }
        )
    }

    @Test
    fun `Markdown 报告正确渲染相似案例 ID 且不重复拼接版本号`() {
        val base = CrashInsightEngine().analyze(input(cacertsLog))
        val withSimilar = base.copy(
            env = env.copy(core = "1.14.4", coreVersion = "1.14.4", mcVersion = "1.14.4"),
            similar = listOf(
                SimilarCase(
                    crashId = "crash_20261214_212638",
                    createdAt = 1_700_000_000_000,
                    causeLabel = "JVM 启动参数错误",
                    similarity = 0.72,
                    resolution = "unknown"
                )
            )
        )
        val md = withSimilar.toMarkdown()
        assertTrue("应正确插值 crashId：\n$md", md.contains("- `crash_20261214_212638` JVM 启动参数错误"))
        assertFalse("不得把 SimilarCase.toString() 拼进报告：\n$md", md.contains("SimilarCase("))
        assertFalse("环境行不得重复显示 1.14.4 1.14.4：\n$md", md.contains("1.14.4 1.14.4"))
    }

    @Test
    fun `来自诊断附录的证据行号标记为 0 且不重复拼接修复文案`() {
        val insight = CrashInsightEngine().analyze(
            CrashInsightEngine.Input(
                crashId = "crash_appendix_test",
                env = env,
                trigger = TriggerInfo(exitCode = 134),
                logText = "Starting server...\nLoading world...",
                abortText = "--- native abort 诊断 ---\nFatal signal 6 (SIGABRT)\nAbort message: 'tagged pointer check failed'"
            )
        )
        val primary = insight.primaryCause
        assertNotNull(primary)
        assertEquals("native-signal-exit", primary!!.ruleId)
        assertTrue(
            "来自 abortText 附录的证据行号应为 0 以免误跳：${primary.evidence}",
            primary.evidence.isNotEmpty() && primary.evidence.all { it.line == 0 }
        )
        assertTrue("explain 应聚焦原因说明，不拼入 suggestion", primary.explain.contains("退出码 128+N"))
        assertFalse("explain 不应重复拼入修复建议文案", primary.explain.contains("按「native abort 诊断」"))
    }

    @Test
    fun `模组与插件不匹配规则返回专属修复动作`() {
        val modInsight = CrashInsightEngine().analyze(input("Mixin apply failed for example.mixins.json"))
        assertEquals("check-mods", modInsight.fixes.firstOrNull()?.id)
        assertEquals("goto:addons", modInsight.fixes.firstOrNull()?.appAction)

        val pluginInsight = CrashInsightEngine().analyze(input("Could not load plugin FooPlugin.jar: Unsupported API version"))
        assertEquals("check-plugins", pluginInsight.fixes.firstOrNull()?.id)
        assertEquals("goto:plugins", pluginInsight.fixes.firstOrNull()?.appAction)
    }
}
