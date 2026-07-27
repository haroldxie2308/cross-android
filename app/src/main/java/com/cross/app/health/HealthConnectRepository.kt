package com.cross.app.health

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.FloorsClimbedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.meters
import androidx.health.connect.client.units.percent
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Writes watch-originated snapshots into the phone's Health Connect datastore. */
class HealthConnectRepository(context: Context) {
    private val appContext = context.applicationContext

    val isAvailable: Boolean
        get() = HealthConnectClient.getSdkStatus(appContext) == HealthConnectClient.SDK_AVAILABLE

    fun createPermissionManagementIntent(): Intent = Intent(ACTION_MANAGE_HEALTH_PERMISSIONS)
        .putExtra(Intent.EXTRA_PACKAGE_NAME, appContext.packageName)

    fun createManageDataIntent(): Intent = HealthConnectClient.getHealthConnectManageDataIntent(appContext)

    suspend fun writeSnapshot(snapshot: HealthSnapshot) {
        val client = clientOrNull() ?: return
        runCatching {
            val granted = client.permissionController.getGrantedPermissions()
            val records = buildRecords(snapshot, granted)
            if (records.isNotEmpty()) client.insertRecords(records)
        }.onFailure { Log.w(TAG, "Could not write watch health snapshot to Health Connect", it) }
    }

    private fun clientOrNull(): HealthConnectClient? = if (isAvailable) HealthConnectClient.getOrCreate(appContext) else null

    private fun buildRecords(snapshot: HealthSnapshot, granted: Set<String>): List<androidx.health.connect.client.records.Record> {
        val date = runCatching { LocalDate.parse(snapshot.day) }.getOrElse { LocalDate.now() }
        val zone = ZoneId.systemDefault()
        val dayStart = date.atStartOfDay(zone).toInstant()
        val measuredAt = Instant.ofEpochMilli(snapshot.measuredAtMs ?: System.currentTimeMillis())
        val now = Instant.now()
        val end = measuredAt.coerceIn(dayStart.plusSeconds(1), now)
        val offsetAtStart = zone.rules.getOffset(dayStart)
        val offsetAtEnd = zone.rules.getOffset(end)
        val version = (snapshot.measuredAtMs ?: System.currentTimeMillis()).coerceAtLeast(1L)
        val records = mutableListOf<androidx.health.connect.client.records.Record>()

        if (snapshot.steps > 0 && WRITE_STEPS in granted) {
            records += StepsRecord(
                count = snapshot.steps.toLong(),
                startTime = dayStart,
                endTime = end,
                startZoneOffset = offsetAtStart,
                endZoneOffset = offsetAtEnd,
                metadata = metadata("steps", snapshot.day, version),
            )
        }
        snapshot.heartRate?.takeIf { it > 0 }?.let { bpm ->
            if (WRITE_HEART_RATE in granted) {
                val sampleTime = end.minusSeconds(1).coerceAtLeast(dayStart)
                records += HeartRateRecord(
                    startTime = sampleTime,
                    endTime = end,
                    startZoneOffset = zone.rules.getOffset(sampleTime),
                    endZoneOffset = offsetAtEnd,
                    samples = listOf(HeartRateRecord.Sample(time = sampleTime, beatsPerMinute = bpm.toLong())),
                    metadata = metadata("heart-rate", snapshot.day, version),
                )
            }
        }
        snapshot.sleepMinutes.takeIf { it > 0 }?.let { minutes ->
            if (WRITE_SLEEP in granted) {
                val sleepStart = end.minus(Duration.ofMinutes(minutes.toLong())).coerceAtLeast(dayStart)
                records += SleepSessionRecord(
                    startTime = sleepStart,
                    endTime = end,
                    startZoneOffset = zone.rules.getOffset(sleepStart),
                    endZoneOffset = offsetAtEnd,
                    title = "Apple Watch sleep",
                    metadata = metadata("sleep", snapshot.day, version),
                )
            }
        }
        snapshot.activeEnergyKcal?.takeIf { it > 0.0 }?.let { calories ->
            if (WRITE_ACTIVE_CALORIES in granted) {
                records += ActiveCaloriesBurnedRecord(
                    energy = Energy.kilocalories(calories),
                    startTime = dayStart,
                    endTime = end,
                    startZoneOffset = offsetAtStart,
                    endZoneOffset = offsetAtEnd,
                    metadata = metadata("active-calories", snapshot.day, version),
                )
            }
        }
        snapshot.restingHeartRateBpm?.takeIf { it > 0 }?.let { bpm ->
            if (WRITE_RESTING_HEART_RATE in granted) {
                records += RestingHeartRateRecord(
                    time = end,
                    zoneOffset = offsetAtEnd,
                    beatsPerMinute = bpm.toLong(),
                    metadata = metadata("resting-heart-rate", snapshot.day, version),
                )
            }
        }
        snapshot.heartRateVariabilityMs?.takeIf { it in 1.0..200.0 }?.let { hrv ->
            if (WRITE_HEART_RATE_VARIABILITY in granted) {
                records += HeartRateVariabilityRmssdRecord(
                    time = end,
                    zoneOffset = offsetAtEnd,
                    heartRateVariabilityMillis = hrv,
                    metadata = metadata("heart-rate-variability", snapshot.day, version),
                )
            }
        }
        snapshot.respiratoryRateBpm?.takeIf { it > 0.0 }?.let { rate ->
            if (WRITE_RESPIRATORY_RATE in granted) {
                records += RespiratoryRateRecord(
                    time = end,
                    zoneOffset = offsetAtEnd,
                    rate = rate,
                    metadata = metadata("respiratory-rate", snapshot.day, version),
                )
            }
        }
        snapshot.oxygenSaturationPercent?.takeIf { it > 0.0 && it <= 100.0 }?.let { percentage ->
            if (WRITE_OXYGEN_SATURATION in granted) {
                records += OxygenSaturationRecord(
                    time = end,
                    zoneOffset = offsetAtEnd,
                    percentage = percentage.percent,
                    metadata = metadata("oxygen-saturation", snapshot.day, version),
                )
            }
        }
        snapshot.distanceMeters?.takeIf { it > 0.0 }?.let { distance ->
            if (WRITE_DISTANCE in granted) {
                records += DistanceRecord(
                    startTime = dayStart,
                    startZoneOffset = offsetAtStart,
                    endTime = end,
                    endZoneOffset = offsetAtEnd,
                    distance = distance.meters,
                    metadata = metadata("distance", snapshot.day, version),
                )
            }
        }
        snapshot.flightsClimbed?.takeIf { it > 0.0 }?.let { floors ->
            if (WRITE_FLOORS_CLIMBED in granted) {
                records += FloorsClimbedRecord(
                    startTime = dayStart,
                    startZoneOffset = offsetAtStart,
                    endTime = end,
                    endZoneOffset = offsetAtEnd,
                    floors = floors,
                    metadata = metadata("flights-climbed", snapshot.day, version),
                )
            }
        }
        return records
    }

    private fun metadata(kind: String, day: String, version: Long): Metadata = Metadata.autoRecorded(
        device = Device(type = Device.TYPE_WATCH),
        clientRecordId = "cross-watch-$kind-$day",
        clientRecordVersion = version,
    )

    companion object {
        const val WRITE_STEPS = "android.permission.health.WRITE_STEPS"
        const val WRITE_HEART_RATE = "android.permission.health.WRITE_HEART_RATE"
        const val WRITE_SLEEP = "android.permission.health.WRITE_SLEEP"
        const val WRITE_ACTIVE_CALORIES = "android.permission.health.WRITE_ACTIVE_CALORIES_BURNED"
        const val WRITE_RESTING_HEART_RATE = "android.permission.health.WRITE_RESTING_HEART_RATE"
        const val WRITE_HEART_RATE_VARIABILITY = "android.permission.health.WRITE_HEART_RATE_VARIABILITY"
        const val WRITE_RESPIRATORY_RATE = "android.permission.health.WRITE_RESPIRATORY_RATE"
        const val WRITE_OXYGEN_SATURATION = "android.permission.health.WRITE_OXYGEN_SATURATION"
        const val WRITE_DISTANCE = "android.permission.health.WRITE_DISTANCE"
        const val WRITE_FLOORS_CLIMBED = "android.permission.health.WRITE_FLOORS_CLIMBED"

        val WRITE_PERMISSIONS: Set<String> = setOf(
            HealthPermission.getWritePermission(StepsRecord::class),
            HealthPermission.getWritePermission(HeartRateRecord::class),
            HealthPermission.getWritePermission(SleepSessionRecord::class),
            HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class),
            HealthPermission.getWritePermission(RestingHeartRateRecord::class),
            HealthPermission.getWritePermission(HeartRateVariabilityRmssdRecord::class),
            HealthPermission.getWritePermission(RespiratoryRateRecord::class),
            HealthPermission.getWritePermission(OxygenSaturationRecord::class),
            HealthPermission.getWritePermission(DistanceRecord::class),
            HealthPermission.getWritePermission(FloorsClimbedRecord::class),
        )

        private const val TAG = "HealthConnect"
        private const val ACTION_MANAGE_HEALTH_PERMISSIONS = "android.health.connect.action.MANAGE_HEALTH_PERMISSIONS"
    }
}
