package com.cross.app.health

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.time.Instant

/** Local health domain records; sync remains on-device when Health Connect is absent. */
data class HealthSnapshot(
    val day: String,
    val steps: Int,
    val heartRate: Int?,
    val sleepMinutes: Int,
    val activeEnergyKcal: Double? = null,
    val source: String = "local",
    val measuredAtMs: Long? = null,
    val restingHeartRateBpm: Int? = null,
    val heartRateVariabilityMs: Double? = null,
    val respiratoryRateBpm: Double? = null,
    val oxygenSaturationPercent: Double? = null,
    val distanceMeters: Double? = null,
    val flightsClimbed: Double? = null,
    val exerciseMinutes: Int? = null,
    val sleepAwakeMinutes: Int? = null,
    val sleepCoreMinutes: Int? = null,
    val sleepDeepMinutes: Int? = null,
    val sleepRemMinutes: Int? = null,
)

/** Small durable repository using SharedPreferences, suitable for a single private companion. */
class HealthRepository(context: Context) {
    private val prefs = context.getSharedPreferences("cross_health", Context.MODE_PRIVATE)
    private val _snapshot = MutableStateFlow(loadSnapshot())
    val snapshot: StateFlow<HealthSnapshot> = _snapshot.asStateFlow()

    fun replace(snapshot: HealthSnapshot) = save(snapshot)

    private fun save(snapshot: HealthSnapshot) {
        _snapshot.value = snapshot
        prefs.edit().putString("snapshot", HealthSnapshotJson.encode(snapshot)).apply()
    }

    private fun loadSnapshot(): HealthSnapshot = runCatching {
        HealthSnapshotJson.decode(prefs.getString("snapshot", "{}") ?: "{}")
    }.getOrElse {
        Log.w("HealthRepository", "Could not load local health data", it)
        HealthSnapshot(Instant.now().toString().take(10), 0, null, 0, null)
    }
}

/** Stable JSON boundary for the private SharedPreferences health record. */
internal object HealthSnapshotJson {
    fun encode(snapshot: HealthSnapshot): String = JSONObject()
        .put("day", snapshot.day)
        .put("steps", snapshot.steps)
        .putNullable("heartRate", snapshot.heartRate)
        .put("sleepMinutes", snapshot.sleepMinutes)
        .putNullable("activeEnergyKcal", snapshot.activeEnergyKcal)
        .put("source", snapshot.source)
        .putNullable("measuredAtMs", snapshot.measuredAtMs)
        .putNullable("resting_heart_rate_bpm", snapshot.restingHeartRateBpm)
        .putNullable("heart_rate_variability_ms", snapshot.heartRateVariabilityMs)
        .putNullable("respiratory_rate_bpm", snapshot.respiratoryRateBpm)
        .putNullable("oxygen_saturation_percent", snapshot.oxygenSaturationPercent)
        .putNullable("distance_meters", snapshot.distanceMeters)
        .putNullable("flights_climbed", snapshot.flightsClimbed)
        .putNullable("exercise_minutes", snapshot.exerciseMinutes)
        .putNullable("sleep_awake_minutes", snapshot.sleepAwakeMinutes)
        .putNullable("sleep_core_minutes", snapshot.sleepCoreMinutes)
        .putNullable("sleep_deep_minutes", snapshot.sleepDeepMinutes)
        .putNullable("sleep_rem_minutes", snapshot.sleepRemMinutes)
        .toString()

    fun decode(json: String): HealthSnapshot {
        val item = JSONObject(json)
        val source = item.optString("source", "local")
        return HealthSnapshot(
            day = item.optString("day", Instant.now().toString().take(10)),
            steps = item.optInt("steps", 0),
            heartRate = item.optNullableDouble("heartRate")?.toInt(),
            sleepMinutes = item.optInt("sleepMinutes", 0),
            activeEnergyKcal = item.optNullableDouble("activeEnergyKcal"),
            source = source.ifBlank { "local" },
            measuredAtMs = item.optNullableDouble("measuredAtMs")?.toLong()?.takeIf { it > 0L },
            restingHeartRateBpm = item.optNullableDouble("resting_heart_rate_bpm")?.toInt(),
            heartRateVariabilityMs = item.optNullableDouble("heart_rate_variability_ms"),
            respiratoryRateBpm = item.optNullableDouble("respiratory_rate_bpm"),
            oxygenSaturationPercent = item.optNullableDouble("oxygen_saturation_percent"),
            distanceMeters = item.optNullableDouble("distance_meters"),
            flightsClimbed = item.optNullableDouble("flights_climbed"),
            exerciseMinutes = item.optNullableDouble("exercise_minutes")?.toInt(),
            sleepAwakeMinutes = item.optNullableDouble("sleep_awake_minutes")?.toInt(),
            sleepCoreMinutes = item.optNullableDouble("sleep_core_minutes")?.toInt(),
            sleepDeepMinutes = item.optNullableDouble("sleep_deep_minutes")?.toInt(),
            sleepRemMinutes = item.optNullableDouble("sleep_rem_minutes")?.toInt(),
        )
    }

    private fun JSONObject.putNullable(key: String, value: Any?): JSONObject = put(key, value ?: JSONObject.NULL)

    private fun JSONObject.optNullableDouble(key: String): Double? =
        if (!has(key) || isNull(key)) null else optDouble(key, Double.NaN).takeUnless { it.isNaN() }
}
