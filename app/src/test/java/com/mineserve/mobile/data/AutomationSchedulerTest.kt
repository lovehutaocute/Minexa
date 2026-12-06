package com.mineserve.mobile.data

import kotlinx.serialization.json.Json
import java.util.Calendar
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AutomationSchedulerTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    @Test
    fun `legacy AutomationTask JSON deserializes with safe defaults`() {
        val legacyJson = """
            {
              "id": "abc123",
              "name": "旧版备份",
              "enabled": true,
              "type": "WorldBackup",
              "frequency": "EveryXDays",
              "intervalMinutes": 360,
              "hour": 4,
              "minute": 30,
              "dayInterval": 1,
              "daysOfWeek": [],
              "weekInterval": 1,
              "cron": "",
              "command": "",
              "retentionCount": 5,
              "lastRunMs": 0,
              "nextRunMs": 0
            }
        """.trimIndent()

        val task = json.decodeFromString(AutomationTask.serializer(), legacyJson)
        assertEquals("abc123", task.id)
        assertEquals(AutomationTriggerType.Schedule, task.triggerType)
        assertEquals(AutomationServerCondition.Any, task.serverCondition)
        assertEquals(AutomationRunStatus.None, task.lastRunStatus)
        assertFalse(task.requireWifi)
        assertEquals(0, task.minBatteryPercent)
        assertEquals(10, task.countdownSeconds)
    }

    @Test
    fun `withNextRunsAssigned schedules time tasks and clears nextRun for event tasks`() {
        val now = 1_700_000_000_000L
        val scheduleTask = AutomationTask(
            id = "sched",
            enabled = true,
            triggerType = AutomationTriggerType.Schedule,
            frequency = AutomationFrequency.Interval,
            intervalMinutes = 30,
            nextRunMs = 0L
        )
        val eventTask = AutomationTask(
            id = "evt",
            enabled = true,
            triggerType = AutomationTriggerType.OnServerReady,
            nextRunMs = now + 60_000L
        )

        val assigned = AutomationScheduler.withNextRunsAssigned(listOf(scheduleTask, eventTask), now)
        assertEquals(now + 30 * 60_000L, assigned[0].nextRunMs)
        assertEquals(0L, assigned[1].nextRunMs)
    }

    @Test
    fun `collectDueTasks captures multiple simultaneous due tasks in order`() {
        val now = 1_700_000_000_000L
        val t1 = AutomationTask(id = "t1", enabled = true, nextRunMs = now - 1_000L)
        val t2 = AutomationTask(id = "t2", enabled = true, nextRunMs = now + 5_000L)
        val future = AutomationTask(id = "t3", enabled = true, nextRunMs = now + 60_000L)
        val disabled = AutomationTask(id = "t4", enabled = false, nextRunMs = now - 2_000L)
        val event = AutomationTask(
            id = "t5",
            enabled = true,
            triggerType = AutomationTriggerType.OnServerStopped,
            nextRunMs = now - 1_000L
        )

        val due = AutomationScheduler.collectDueTasks(listOf(t2, future, disabled, event, t1), now)
        assertEquals(listOf("t1", "t2"), due.map { it.id })
    }

    @Test
    fun `isOverdueBeyondGrace respects 30m window for repeat and 24h for once`() {
        val now = 1_700_000_000_000L
        val repeatRecent = AutomationTask(frequency = AutomationFrequency.EveryXDays, nextRunMs = now - 10 * 60_000L)
        val repeatOld = AutomationTask(frequency = AutomationFrequency.EveryXDays, nextRunMs = now - 45 * 60_000L)
        val onceWithinDay = AutomationTask(frequency = AutomationFrequency.Once, nextRunMs = now - 2 * 60 * 60_000L)
        val onceExpired = AutomationTask(frequency = AutomationFrequency.Once, nextRunMs = now - 26 * 60 * 60_000L)

        assertFalse(AutomationScheduler.isOverdueBeyondGrace(repeatRecent, now))
        assertTrue(AutomationScheduler.isOverdueBeyondGrace(repeatOld, now))
        assertFalse(AutomationScheduler.isOverdueBeyondGrace(onceWithinDay, now))
        assertTrue(AutomationScheduler.isOverdueBeyondGrace(onceExpired, now))
    }

    @Test
    fun `WeeklyDays with weekInterval 2 preserves other days in the same active week`() {
        // Construct Monday 2026-11-30 10:00 local time
        val monCal = Calendar.getInstance().apply {
            set(2026, Calendar.NOVEMBER, 30, 10, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        assertEquals(Calendar.MONDAY, monCal.get(Calendar.DAY_OF_WEEK))
        val monMs = monCal.timeInMillis

        val task = AutomationTask(
            frequency = AutomationFrequency.WeeklyDays,
            daysOfWeek = listOf(Calendar.MONDAY, Calendar.WEDNESDAY),
            weekInterval = 2,
            hour = 10,
            minute = 0,
            lastRunMs = monMs
        )

        // Next run right after Monday 10:00 should be Wednesday 2026-12-02 10:00 (same active week)
        val nextAfterMon = AutomationScheduler.computeNextRun(task, monMs)
        val nextCal = Calendar.getInstance().apply { timeInMillis = nextAfterMon }
        assertEquals(Calendar.WEDNESDAY, nextCal.get(Calendar.DAY_OF_WEEK))
        assertEquals(2, nextCal.get(Calendar.DAY_OF_MONTH))

        // After Wednesday 10:00 of week 0, week 1 is skipped -> next should be Monday 2026-12-14
        val wedTask = task.copy(lastRunMs = nextAfterMon)
        val nextAfterWed = AutomationScheduler.computeNextRun(wedTask, nextAfterMon)
        val skipCal = Calendar.getInstance().apply { timeInMillis = nextAfterWed }
        assertEquals(Calendar.MONDAY, skipCal.get(Calendar.DAY_OF_WEEK))
        assertEquals(14, skipCal.get(Calendar.DAY_OF_MONTH))
    }

    @Test
    fun `Once frequency returns onceAtMs when future and 0 when past`() {
        val now = 1_700_000_000_000L
        val futureTask = AutomationTask(frequency = AutomationFrequency.Once, onceAtMs = now + 60_000L)
        val pastTask = AutomationTask(frequency = AutomationFrequency.Once, onceAtMs = now - 60_000L)

        assertEquals(now + 60_000L, AutomationScheduler.computeNextRun(futureTask, now))
        assertEquals(0L, AutomationScheduler.computeNextRun(pastTask, now))
        assertEquals(listOf(now + 60_000L), AutomationScheduler.computeUpcomingRuns(futureTask, count = 3, from = now))
    }
}
