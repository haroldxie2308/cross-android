package com.cross.app.health

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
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

        val WRITE_PERMISSIONS: Set<String> = setOf(
            HealthPermission.getWritePermission(StepsRecord::class),
            HealthPermission.getWritePermission(HeartRateRecord::class),
            HealthPermission.getWritePermission(SleepSessionRecord::class),
            HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class),
        )

        private const val TAG = "HealthConnect"
        private const val ACTION_MANAGE_HEALTH_PERMISSIONS = "android.health.connect.action.MANAGE_HEALTH_PERMISSIONS"
    }
}
