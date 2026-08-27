package com.cross.app

import android.app.Application
import com.cross.app.ble.CrossBleForegroundService
import com.cross.app.ble.CrossBleServer
import com.cross.app.health.HealthRepository
import com.cross.app.health.HealthConnectRepository
import com.cross.app.media.MediaManager
import com.cross.app.notifications.NotificationRules
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

/** Application composition root. Background services use the same private runtime instance as the UI. */
class CrossApplication : Application() {
    lateinit var runtime: CrossRuntime
        private set

    override fun onCreate() {
        super.onCreate()
        runtime = CrossRuntime(this)
    }
}

/** Process-local single-user services; no account, cloud, or multi-device identity is introduced. */
class CrossRuntime(context: Application) {
    val appContext: Application = context
    private val connectionPreferences = context.getSharedPreferences("cross_connection", android.content.Context.MODE_PRIVATE)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val rules = NotificationRules(context)
    val health = HealthRepository(context)
    val healthConnect = HealthConnectRepository(context)
    val media = MediaManager(context)
    private val deviceLocator = DeviceLocator(context)
    val ble = CrossBleServer(context).also { transport ->
        transport.onMessage = { message, _ ->
            when (message.type) {
                com.cross.app.ble.MessageType.HELLO -> {
                    transport.send(com.cross.app.ble.ProtocolMessage(com.cross.app.ble.MessageType.HELLO, payloadJson = com.cross.app.ble.ProtocolMessage.payload("device_id" to "android", "device_name" to "Cross Android", "app_version" to "1.0", "capabilities" to listOf("notifications", "media", "volume", "health", "find_device")))).also { queued ->
                        if (queued) media.refresh()
                    }
                }
                com.cross.app.ble.MessageType.MEDIA_COMMAND -> {
                    media.handle(message)
                    true
                }
                com.cross.app.ble.MessageType.NOTIFICATION_ACTION -> com.cross.app.notifications.CrossNotificationListenerService.performAction(message.payloadJson)
                com.cross.app.ble.MessageType.NOTIFICATION_SYNC_REQUEST -> {
                    com.cross.app.notifications.CrossNotificationListenerService.syncActiveNotificationIDs()
                    true
                }
                com.cross.app.ble.MessageType.HEALTH_SNAPSHOT -> {
                    storeHealthSnapshot(message.payloadJson)
                    true
                }
                com.cross.app.ble.MessageType.FIND_DEVICE -> handleFindDevice(message.payloadJson)
                com.cross.app.ble.MessageType.PING -> true
                else -> false
            }
        }
    }

    init {
        media.onStateChanged = { state ->
            ble.send(
                com.cross.app.ble.ProtocolMessage(
                    com.cross.app.ble.MessageType.MEDIA_STATE,
                    payloadJson = com.cross.app.ble.ProtocolMessage.payload(
                        "title" to state.title,
                        "artist" to state.artist,
                        "album" to state.album,
                        "is_playing" to state.isPlaying,
                        "position_ms" to state.positionMs,
                        "duration_ms" to state.durationMs,
                    ),
                ),
            )
        }
    }

    private fun storeHealthSnapshot(payloadJson: String) {
        health.replace(parseHealthSnapshot(payloadJson))
        syncLatestHealthToHealthConnect()
    }

    private fun handleFindDevice(payloadJson: String): Boolean {
        if (JSONObject(payloadJson).optString("target") != "phone") return false
        deviceLocator.ringPhone()
        return true
    }

    fun syncLatestHealthToHealthConnect() {
        scope.launch(Dispatchers.IO) { healthConnect.writeSnapshot(health.snapshot.value) }
    }

    fun startBleService() {
        connectionPreferences.edit().putBoolean(KEY_BLE_ENABLED, true).apply()
        ContextCompat.startForegroundService(
            appContext,
            CrossBleForegroundService.intent(appContext, CrossBleForegroundService.ACTION_START),
        )
    }

    fun stopBleService() {
        connectionPreferences.edit().putBoolean(KEY_BLE_ENABLED, false).apply()
        ble.stop()
        appContext.stopService(CrossBleForegroundService.intent(appContext, CrossBleForegroundService.ACTION_STOP))
    }

    fun shouldStartBleService(): Boolean = connectionPreferences.getBoolean(KEY_BLE_ENABLED, false)

    fun stopPhoneRing() = deviceLocator.stopRingPhone()

    private companion object {
        const val KEY_BLE_ENABLED = "ble_enabled"
    }
}

/** Parses both the original health payload and the optional fields sent by newer watch clients. */
internal fun parseHealthSnapshot(payloadJson: String, nowMs: Long = System.currentTimeMillis()): com.cross.app.health.HealthSnapshot {
    val payload = JSONObject(payloadJson)
    val measuredAtMs = payload.optLong("measured_at_ms", 0L).takeIf { it > 0L } ?: nowMs
    fun optionalDouble(key: String): Double? =
        if (!payload.has(key) || payload.isNull(key)) null else payload.optDouble(key, Double.NaN).takeUnless { it.isNaN() }

    return com.cross.app.health.HealthSnapshot(
        day = Instant.ofEpochMilli(measuredAtMs).atZone(ZoneId.systemDefault()).toLocalDate().toString(),
        steps = payload.optDouble("steps", 0.0).toInt(),
        heartRate = optionalDouble("average_heart_rate_bpm")?.toInt(),
        sleepMinutes = payload.optDouble("sleep_minutes", 0.0).toInt(),
        activeEnergyKcal = optionalDouble("active_energy_kcal"),
        source = "Apple Watch",
        measuredAtMs = measuredAtMs,
        restingHeartRateBpm = optionalDouble("resting_heart_rate_bpm")?.toInt(),
        heartRateVariabilityMs = optionalDouble("heart_rate_variability_ms"),
        respiratoryRateBpm = optionalDouble("respiratory_rate_bpm"),
        oxygenSaturationPercent = optionalDouble("oxygen_saturation_percent"),
        distanceMeters = optionalDouble("distance_meters"),
        flightsClimbed = optionalDouble("flights_climbed"),
        exerciseMinutes = optionalDouble("exercise_minutes")?.toInt(),
        sleepAwakeMinutes = optionalDouble("sleep_awake_minutes")?.toInt(),
        sleepCoreMinutes = optionalDouble("sleep_core_minutes")?.toInt(),
        sleepDeepMinutes = optionalDouble("sleep_deep_minutes")?.toInt(),
        sleepRemMinutes = optionalDouble("sleep_rem_minutes")?.toInt(),
    )
}
