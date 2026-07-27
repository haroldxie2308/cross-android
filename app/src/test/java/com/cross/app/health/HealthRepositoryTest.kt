package com.cross.app.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** JVM coverage for the SharedPreferences JSON representation and old records. */
class HealthRepositoryTest {
    @Test
    fun jsonRoundTripPersistsAllOptionalFields() {
        val original = HealthSnapshot(
            day = "2026-07-27",
            steps = 1234,
            heartRate = 65,
            sleepMinutes = 420,
            activeEnergyKcal = 512.5,
            source = "Apple Watch",
            measuredAtMs = 1_735_689_600_000L,
            restingHeartRateBpm = 51,
            heartRateVariabilityMs = 42.5,
            respiratoryRateBpm = 14.25,
            oxygenSaturationPercent = 98.5,
            distanceMeters = 3210.75,
            flightsClimbed = 8.0,
            exerciseMinutes = 37,
            sleepAwakeMinutes = 31,
            sleepCoreMinutes = 248,
            sleepDeepMinutes = 76,
            sleepRemMinutes = 65,
        )

        assertEquals(original, HealthSnapshotJson.decode(HealthSnapshotJson.encode(original)))
    }

    @Test
    fun oldJsonLoadsWithNewFieldsNull() {
        val snapshot = HealthSnapshotJson.decode(
            """{"day":"2026-07-27","steps":12,"heartRate":60,"sleepMinutes":30,"activeEnergyKcal":100.0,"source":"Apple Watch","measuredAtMs":1735689600000}""",
        )

        assertEquals(12, snapshot.steps)
        assertEquals(60, snapshot.heartRate)
        assertEquals(30, snapshot.sleepMinutes)
        assertEquals(100.0, snapshot.activeEnergyKcal!!, 0.0)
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
