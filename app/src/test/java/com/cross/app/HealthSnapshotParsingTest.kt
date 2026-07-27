package com.cross.app

import com.cross.app.health.HealthSnapshot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** JVM coverage for the optional watch health fields and legacy payload compatibility. */
class HealthSnapshotParsingTest {
    @Test
    fun parsesOptionalSnakeCaseHealthFieldsWithoutLosingFractions() {
        val snapshot = parseHealthSnapshot(
            JSONObject()
                .put("measured_at_ms", 1_735_689_600_000L)
                .put("steps", 1234)
                .put("average_heart_rate_bpm", 64.8)
                .put("sleep_minutes", 420)
                .put("active_energy_kcal", 512.5)
                .put("resting_heart_rate_bpm", 51)
                .put("heart_rate_variability_ms", 42.5)
                .put("respiratory_rate_bpm", 14.25)
                .put("oxygen_saturation_percent", 98.5)
                .put("distance_meters", 3210.75)
                .put("flights_climbed", 8.0)
                .put("exercise_minutes", 37)
                .put("sleep_awake_minutes", 31)
                .put("sleep_core_minutes", 248)
                .put("sleep_deep_minutes", 76)
                .put("sleep_rem_minutes", 65)
                .toString(),
        )

        assertEquals(51, snapshot.restingHeartRateBpm)
        assertEquals(42.5, snapshot.heartRateVariabilityMs!!, 0.0)
        assertEquals(14.25, snapshot.respiratoryRateBpm!!, 0.0)
        assertEquals(98.5, snapshot.oxygenSaturationPercent!!, 0.0)
        assertEquals(3210.75, snapshot.distanceMeters!!, 0.0)
        assertEquals(8.0, snapshot.flightsClimbed!!, 0.0)
        assertEquals(37, snapshot.exerciseMinutes)
        assertEquals(31, snapshot.sleepAwakeMinutes)
        assertEquals(248, snapshot.sleepCoreMinutes)
        assertEquals(76, snapshot.sleepDeepMinutes)
        assertEquals(65, snapshot.sleepRemMinutes)
    }

    @Test
    fun missingOptionalFieldsRemainNullInsteadOfBecomingZeros() {
        val snapshot = parseHealthSnapshot("{\"steps\":12,\"sleep_minutes\":0}", nowMs = 1_700_000_000_000L)

        assertNull(snapshot.restingHeartRateBpm)
        assertNull(snapshot.heartRateVariabilityMs)
        assertNull(snapshot.respiratoryRateBpm)
        assertNull(snapshot.oxygenSaturationPercent)
        assertNull(snapshot.distanceMeters)
        assertNull(snapshot.flightsClimbed)
        assertNull(snapshot.exerciseMinutes)
        assertNull(snapshot.sleepAwakeMinutes)
        assertNull(snapshot.sleepCoreMinutes)
        assertNull(snapshot.sleepDeepMinutes)
        assertNull(snapshot.sleepRemMinutes)
    }

    @Test
    fun modelDefaultsKeepOlderCallersSourceCompatible() {
        val snapshot = HealthSnapshot(day = "2026-07-27", steps = 12, heartRate = null, sleepMinutes = 0)

        assertNull(snapshot.restingHeartRateBpm)
        assertNull(snapshot.heartRateVariabilityMs)
        assertNull(snapshot.respiratoryRateBpm)
        assertNull(snapshot.oxygenSaturationPercent)
        assertNull(snapshot.distanceMeters)
        assertNull(snapshot.flightsClimbed)
        assertNull(snapshot.exerciseMinutes)
        assertNull(snapshot.sleepAwakeMinutes)
        assertNull(snapshot.sleepCoreMinutes)
        assertNull(snapshot.sleepDeepMinutes)
        assertNull(snapshot.sleepRemMinutes)
    }
}
