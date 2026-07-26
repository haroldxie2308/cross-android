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
)

/** Small durable repository using SharedPreferences, suitable for a single private companion. */
class HealthRepository(context: Context) {
    private val prefs = context.getSharedPreferences("cross_health", Context.MODE_PRIVATE)
    private val _snapshot = MutableStateFlow(loadSnapshot())
    val snapshot: StateFlow<HealthSnapshot> = _snapshot.asStateFlow()

    fun replace(snapshot: HealthSnapshot) = save(snapshot)

    private fun save(snapshot: HealthSnapshot) {
        _snapshot.value = snapshot
        prefs.edit().putString("snapshot", JSONObject().put("day", snapshot.day).put("steps", snapshot.steps).put("heartRate", snapshot.heartRate).put("sleepMinutes", snapshot.sleepMinutes).put("activeEnergyKcal", snapshot.activeEnergyKcal).put("source", snapshot.source).put("measuredAtMs", snapshot.measuredAtMs).toString()).apply()
    }

    private fun loadSnapshot(): HealthSnapshot = runCatching {
        val item = JSONObject(prefs.getString("snapshot", "{}") ?: "{}")
        val source = item.optString("source", "local")
        HealthSnapshot(item.optString("day", Instant.now().toString().take(10)), item.optInt("steps", 0), if (item.isNull("heartRate")) null else item.optInt("heartRate"), item.optInt("sleepMinutes", 0), item.optDouble("activeEnergyKcal", Double.NaN).takeUnless { it.isNaN() }, source.ifBlank { "local" }, item.optLong("measuredAtMs", 0L).takeIf { it > 0L })
    }.getOrElse {
        Log.w("HealthRepository", "Could not load local health data", it)
        HealthSnapshot(Instant.now().toString().take(10), 0, null, 0, null)
    }
}
