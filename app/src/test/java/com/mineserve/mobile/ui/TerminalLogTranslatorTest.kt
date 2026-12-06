package com.mineserve.mobile.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalLogTranslatorTest {

    @Test
    fun translatesServerStartup() {
        val out = TerminalLogTranslator.translate("[Server thread/INFO]: Done (5.123s)! For help, type \"help\"")
        assertTrue(out.startsWith("服务端已启动完成"))
        assertTrue(out.contains("原文"))
    }

    @Test
    fun translatesJoinAndLeaveKeepingPlayerName() {
        assertEquals(
            "[Server thread/INFO]: 玩家 Steve 加入了游戏",
            TerminalLogTranslator.translate("[Server thread/INFO]: Steve joined the game")
        )
        assertEquals(
            "[Server thread/INFO]: 玩家 Alex 离开了游戏",
            TerminalLogTranslator.translate("[Server thread/INFO]: Alex left the game")
        )
    }

    @Test
    fun translatesOnlinePlayerCount() {
        assertEquals(
            "[Server thread/INFO]: 当前在线 3/20 人",
            TerminalLogTranslator.translate("[Server thread/INFO]: There are 3 of a max of 20 players online")
        )
    }

    @Test
    fun translatesCommonErrors() {
        assertTrue(TerminalLogTranslator.translate("[Server thread/ERROR]: Failed to bind: Address already in use").startsWith("端口已被占用"))
        assertTrue(TerminalLogTranslator.translate("[Server thread/WARN]: Can't keep up! Is the server overloaded?").startsWith("服务器过载或卡顿"))
        assertTrue(TerminalLogTranslator.translate("java.lang.OutOfMemoryError: Java heap space").startsWith("Java 内存不足"))
        assertTrue(TerminalLogTranslator.translate("[Server thread/ERROR]: Exception in thread \"Server thread\"").startsWith("线程发生异常"))
    }

    @Test
    fun prefixesErrorAndWarnWithOriginal() {
        // 真实日志中的独立 [ERROR] / [WARN] 标签（如 "[12:00:00] [ERROR] ..."）
        val err = TerminalLogTranslator.translate("[12:00:00] [ERROR] Some failure")
        assertTrue("ERR=[" + err + "]", err.startsWith("错误："))
        assertTrue(err.contains("原文"))
        val warn = TerminalLogTranslator.translate("[12:00:00] [WARN] Some warning")
        assertTrue("WARN=[" + warn + "]", warn.startsWith("警告："))
        assertTrue(warn.contains("原文"))
    }

    @Test
    fun leavesUnrelatedLinesUntouched() {
        val line = "[Server thread/INFO]: Custom extension diagnostic"
        assertEquals(line, TerminalLogTranslator.translate(line))
    }

    @Test
    fun translatesWhitelistAndEula() {
        assertTrue(TerminalLogTranslator.translate("[Server thread/WARN]: You need to agree to the EULA to run the server").startsWith("未接受 Minecraft EULA"))
        assertTrue(TerminalLogTranslator.translate("[Server thread/INFO]: You are not white-listed on this server").startsWith("您不在服务器白名单中"))
    }

    @Test
    fun translatesBdsStartupAndPlayerLogsPreservingOriginal() {
        val opening = TerminalLogTranslator.translate("NO LOG FILE! - [2026-11-09 12:34:09:510 INFO] Opening level 'worlds/mv_seed/db'")
        assertTrue(opening.startsWith("正在打开世界存档「worlds/mv_seed/db」"))
        assertTrue(opening.contains("原文:"))

        val accepting = TerminalLogTranslator.translate("NO LOG FILE! - [2026-11-09 12:34:09:562 INFO] Accepting clients on [::]:19311")
        assertTrue(accepting.contains("[::]:19311"))
        assertTrue(accepting.contains("原文:"))

        val started = TerminalLogTranslator.translate("NO LOG FILE! - [2026-11-09 12:34:13:569 INFO] Server started.")
        assertTrue(started.startsWith("服务端已启动完成"))
        assertTrue(started.contains("原文:"))

        val connected = TerminalLogTranslator.translate("[2026-11-09 12:35:00:000 INFO] Player connected: Steve, xuid: 2535412345")
        assertTrue(connected.contains("玩家 Steve 已连接"))
        assertTrue(connected.contains("2535412345"))
    }

    @Test
    fun prefixesJavaAndBdsSlashOrTimestampErrorAndWarnLevels() {
        val javaErr = TerminalLogTranslator.translate("[12:00:00] [Server thread/ERROR]: Unexpected codec mismatch")
        assertTrue("javaErr=$javaErr", javaErr.startsWith("错误："))
        assertTrue(javaErr.contains("原文:"))

        val bdsErr = TerminalLogTranslator.translate("NO LOG FILE! - [2026-11-09 12:34:09:507 ERROR] Custom disk warning")
        assertTrue("bdsErr=$bdsErr", bdsErr.startsWith("错误："))

        val allayWarn = TerminalLogTranslator.translate("[13:19:20 WARN] [main] [MacAddressUtil] Custom warning text")
        assertTrue("allayWarn=$allayWarn", allayWarn.startsWith("警告："))
    }

    @Test
    fun doesNotClobberAlreadyChineseAppLogs() {
        val bdsHint = "[bds] 若见到 box64 的 Loading needed libs 提示可忽略，以出现 Starting Server 为准"
        assertEquals(bdsHint, TerminalLogTranslator.translate(bdsHint))
    }

    @Test
    fun translatesTunnelAndSingleLinePreview() {
        val frp = TerminalLogTranslator.translate("[tunnel] 2026/12/06 [I] [proxy] start proxy success")
        assertTrue(frp.startsWith("FRP 穿透代理启动成功"))
        assertTrue(frp.contains("原文:"))

        val single = TerminalLogTranslator.translateSingleLine("[Server thread/INFO]: Done (2.5s)! For help, type \"help\"")
        assertEquals("服务端已启动完成（耗时 2.5s）", single)
    }
}
