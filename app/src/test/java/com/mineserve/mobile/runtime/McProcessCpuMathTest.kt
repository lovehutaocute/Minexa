package com.mineserve.mobile.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class McProcessCpuMathTest {

    @Test
    fun fullSingleCoreWindowIs100Percent() {
        // 100Hz 时钟下 1000 jiffies == 10 秒 CPU，窗口恰好 10 秒 → 100%
        assertEquals(100, McProcessCpuMath.percent(2000L, 1000L, 10_000L, 100L, cores = 1))
    }

    @Test
    fun oneCoreHalfUsedIs50Percent() {
        // 500 jiffies == 5 秒 CPU，窗口 10 秒 → 50%
        assertEquals(50, McProcessCpuMath.percent(1500L, 1000L, 10_000L, 100L, cores = 1))
    }

    @Test
    fun eightThreadsOnEightCoresIs100Percent() {
        // 8 线程跑满：8000 jiffies == 80 秒 CPU，窗口 10 秒，8 核 → 100%
        assertEquals(100, McProcessCpuMath.percent(9000L, 1000L, 10_000L, 100L, cores = 8))
    }

    @Test
    fun twoThreadsOnEightCoresIs25Percent() {
        // 2 线程满载：2000 jiffies == 20 秒 CPU，窗口 10 秒，8 核 → 25%
        assertEquals(25, McProcessCpuMath.percent(3000L, 1000L, 10_000L, 100L, cores = 8))
    }

    @Test
    fun oneCoreEquivalentOnManyCoresIsLowPercent() {
        // 单核满载：1000 jiffies == 10 秒 CPU，窗口 10 秒，8 核 → 12.5 → 12
        assertEquals(12, McProcessCpuMath.percent(2000L, 1000L, 10_000L, 100L, cores = 8))
    }

    @Test
    fun percentIsClampedTo100() {
        // 极端多线程/极小窗口值也稳定收敛在显示上限 100。
        assertEquals(100, McProcessCpuMath.percent(2_000_000L, 1_000_000L, 1L, 1L, cores = 1))
        assertEquals(100, McProcessCpuMath.percent(2_000_000L, 1_000_000L, 1L, 1L, cores = 4))
    }

    @Test
    fun zeroBaselineIsValidAndYieldsReading() {
        // 回归：进程刚启动时 utime+stime 可能为 0，这是**合法基线**而非"缺失"。
        // 旧实现把它判为 null，导致 CPU 长期显示 0% / --。
        // 0 → 1000 jiffies(100Hz == 10s CPU)，窗口 10s，单核 → 100%
        assertEquals(100, McProcessCpuMath.percent(1000L, 0L, 10_000L, 100L))
    }

    @Test
    fun zeroBaselineIdleProcessIsZeroPercent() {
        // 基线为 0 且窗口内没有新增 CPU 时间 → 真实的 0%，而不是"不可用"
        assertEquals(0, McProcessCpuMath.percent(0L, 0L, 10_000L, 100L))
    }

    @Test
    fun negativeValuesReturnNull() {
        // 负值才是真正的非法输入（计数器异常）
        assertNull(McProcessCpuMath.percent(1000L, -1L, 10_000L, 100L))
        assertNull(McProcessCpuMath.percent(-5L, 0L, 10_000L, 100L))
    }

    @Test
    fun counterRollbackReturnsNull() {
        assertNull(McProcessCpuMath.percent(500L, 1000L, 10_000L, 100L))
    }

    @Test
    fun zeroElapsedWindowReturnsNull() {
        assertNull(McProcessCpuMath.percent(1000L, 500L, 0L, 100L))
    }

    @Test
    fun zeroTickHertzReturnsNull() {
        assertNull(McProcessCpuMath.percent(1000L, 500L, 10_000L, 0L))
    }

    @Test
    fun idleProcessIsZeroPercent() {
        assertEquals(0, McProcessCpuMath.percent(1000L, 1000L, 10_000L, 100L))
    }

    @Test
    fun zeroOrNegativeCoresFallBackToOneCore() {
        assertEquals(100, McProcessCpuMath.percent(2000L, 1000L, 10_000L, 100L, cores = 0))
        assertEquals(100, McProcessCpuMath.percent(2000L, 1000L, 10_000L, 100L, cores = -2))
    }

    @Test
    fun parsesProcPidStatWithSpacesAndParensInComm() {
        // 字段 1..24：pid=4321, comm="java (mc srv)", state=S, utime=1200, stime=300, starttime=98765, rss=51200
        val line = "4321 (java (mc srv)) S 4000 4321 4000 0 -1 4194304 100 0 10 0 1200 300 0 0 20 0 32 0 98765 104857600 51200"
        val parsed = McProcessCpuMath.parseProcPidStat(line)!!
        assertEquals(4321, parsed.pid)
        assertEquals(1200L, parsed.utime)
        assertEquals(300L, parsed.stime)
        assertEquals(1500L, parsed.totalJiffies)
        assertEquals(98765L, parsed.startTime)
        assertEquals(51200L, parsed.rssPages)
    }

    @Test
    fun rejectsMalformedProcPidStat() {
        assertNull(McProcessCpuMath.parseProcPidStat(""))
        assertNull(McProcessCpuMath.parseProcPidStat("0 (java) S 1 1 1 0 0 0 0 0 0 0 10 10 0 0 20 0 1 0 100 0 0"))
        assertNull(McProcessCpuMath.parseProcPidStat("123 (java) S 1 2 3"))
    }
}
