package com.mineserve.mobile.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalMonitorTest {

    @Test
    fun `maps Android thermal statuses to expected levels`() {
        assertEquals(ThermalLevel.Normal, mapAndroidThermalStatus(0))
        assertEquals(ThermalLevel.Light, mapAndroidThermalStatus(1))
        assertEquals(ThermalLevel.Moderate, mapAndroidThermalStatus(2))
        assertEquals(ThermalLevel.Severe, mapAndroidThermalStatus(3))
        assertEquals(ThermalLevel.Critical, mapAndroidThermalStatus(4))
        assertEquals(ThermalLevel.Critical, mapAndroidThermalStatus(6))
        assertFalse(ThermalLevel.Light.isThrottling)
        assertTrue(ThermalLevel.Moderate.isThrottling)
    }

    @Test
    fun `infers thermal level from battery temperature fallback`() {
        assertEquals(ThermalLevel.Normal, inferLevelFromBatteryTemp(null))
        assertEquals(ThermalLevel.Normal, inferLevelFromBatteryTemp(36.5f))
        assertEquals(ThermalLevel.Light, inferLevelFromBatteryTemp(41.2f))
        assertEquals(ThermalLevel.Moderate, inferLevelFromBatteryTemp(44.0f))
        assertEquals(ThermalLevel.Severe, inferLevelFromBatteryTemp(47.5f))
        assertEquals(ThermalLevel.Critical, inferLevelFromBatteryTemp(50.1f))
    }

    @Test
    fun `combines system status, battery temp and headroom conservatively`() {
        assertEquals(
            ThermalLevel.Moderate,
            combineThermalLevel(ThermalLevel.Normal, batteryTempC = 44.5f, headroom = null)
        )
        assertEquals(
            ThermalLevel.Severe,
            combineThermalLevel(ThermalLevel.Light, batteryTempC = 38.0f, headroom = 1.05f)
        )
        assertEquals(
            ThermalLevel.Normal,
            combineThermalLevel(ThermalLevel.Normal, batteryTempC = 35.0f, headroom = Float.NaN)
        )
    }

    @Test
    fun `transition tracker emits enter, escalation, debounce and recovery properly`() {
        val tracker = ThermalTransitionTracker(debounceMs = 15_000L)

        // Normal & Light never trigger
        assertEquals(ThermalTransition.None, tracker.onLevel(ThermalLevel.Normal, 1_000L))
        assertEquals(ThermalTransition.None, tracker.onLevel(ThermalLevel.Light, 2_000L))

        // Enter Moderate -> immediate ThrottlingEntered
        assertEquals(
            ThermalTransition.ThrottlingEntered(ThermalLevel.Moderate),
            tracker.onLevel(ThermalLevel.Moderate, 10_000L)
        )

        // Same level -> no duplicate emit
        assertEquals(ThermalTransition.None, tracker.onLevel(ThermalLevel.Moderate, 12_000L))

        // Escalate to Severe within debounce window -> suppressed
        assertEquals(ThermalTransition.None, tracker.onLevel(ThermalLevel.Severe, 18_000L))

        // Escalate to Severe after debounce window -> emitted
        assertEquals(
            ThermalTransition.ThrottlingEscalated(ThermalLevel.Moderate, ThermalLevel.Severe),
            tracker.onLevel(ThermalLevel.Severe, 26_000L)
        )

        // Escalate to Critical bypasses debounce immediately
        assertEquals(
            ThermalTransition.ThrottlingEscalated(ThermalLevel.Severe, ThermalLevel.Critical),
            tracker.onLevel(ThermalLevel.Critical, 28_000L)
        )

        // Drop back to Light -> Recovered
        assertEquals(
            ThermalTransition.Recovered(ThermalLevel.Critical, ThermalLevel.Light),
            tracker.onLevel(ThermalLevel.Light, 40_000L)
        )

        // Rapid re-enter Moderate within debounce -> suppressed
        assertEquals(ThermalTransition.None, tracker.onLevel(ThermalLevel.Moderate, 45_000L))

        // Re-enter after debounce -> emitted
        assertEquals(
            ThermalTransition.ThrottlingEntered(ThermalLevel.Moderate),
            tracker.onLevel(ThermalLevel.Moderate, 60_000L)
        )
    }
}
