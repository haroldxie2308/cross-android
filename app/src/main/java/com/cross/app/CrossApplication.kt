package com.cross.app

import android.app.Application
import android.util.Log
import com.cross.app.ble.CrossBleForegroundService
import com.cross.app.ble.CrossBleServer
import com.cross.app.health.HealthRepository
import com.cross.app.health.HealthConnectRepository
import com.cross.app.health.HealthBatchAcceptance
import com.cross.app.health.HealthSyncJson
import com.cross.app.health.HealthSyncOutcome
import com.cross.app.media.MediaManager
import com.cross.app.notifications.NotificationRules
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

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
    private val healthSyncMutex = Mutex()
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
                    transport.send(com.cross.app.ble.ProtocolMessage(com.cross.app.ble.MessageType.HELLO, payloadJson = com.cross.app.ble.ProtocolMessage.payload("device_id" to "android", "device_name" to "Cross Android", "app_version" to "1.0", "capabilities" to listOf("notifications", "media", "volume", "health", "find_device"))))
                    media.refresh()
                }
                com.cross.app.ble.MessageType.MEDIA_COMMAND -> media.handle(message)
                com.cross.app.ble.MessageType.NOTIFICATION_ACTION -> com.cross.app.notifications.CrossNotificationListenerService.performAction(message.payloadJson)
                com.cross.app.ble.MessageType.NOTIFICATION_SYNC_REQUEST -> com.cross.app.notifications.CrossNotificationListenerService.syncActiveNotificationIDs()
                com.cross.app.ble.MessageType.HEALTH_SYNC -> handleHealthSync(message, transport)
                com.cross.app.ble.MessageType.FIND_DEVICE -> handleFindDevice(message.payloadJson)
                com.cross.app.ble.MessageType.PING -> transport.send(com.cross.app.ble.ProtocolMessage.ack(message.id))
                else -> Unit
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

    private fun handleHealthSync(message: com.cross.app.ble.ProtocolMessage, transport: CrossBleServer) {
        val batch = try {
            HealthSyncJson.decode(message.payloadJson)
        } catch (error: Exception) {
            healthConnect.reportImportFailure(error)
            transport.send(com.cross.app.ble.ProtocolMessage.ack(message.id, success = false, error = "Invalid health_sync: $error"))
            return
        }
        scope.launch {
            val ack = withContext(Dispatchers.IO) {
                healthSyncMutex.withLock { importHealthSync(message.id, batch) }
            }
            transport.send(ack)
        }
    }

    private suspend fun importHealthSync(
        requestId: String,
        batch: com.cross.app.health.HealthSyncBatch,
    ): com.cross.app.ble.ProtocolMessage = try {
        when (health.accept(requestId, batch)) {
            HealthBatchAcceptance.ALREADY_IMPORTED -> com.cross.app.ble.ProtocolMessage.ack(requestId)
            HealthBatchAcceptance.NEEDS_IMPORT -> when (healthConnect.sync(batch)) {
                HealthSyncOutcome.Completed -> {
                    health.markSynced(batch)
                    com.cross.app.ble.ProtocolMessage.ack(requestId)
                }
                HealthSyncOutcome.Unavailable -> com.cross.app.ble.ProtocolMessage.ack(
                    requestId,
                    success = false,
                    error = "Health Connect is unavailable; the generation remains pending",
                )
                HealthSyncOutcome.PermissionRequired -> com.cross.app.ble.ProtocolMessage.ack(
                    requestId,
                    success = false,
                    error = "Health Connect permissions are required; the generation remains pending",
                )
            }
        }
    } catch (error: Exception) {
        Log.e(TAG, "Health Connect import failed", error)
        healthConnect.reportImportFailure(error)
        com.cross.app.ble.ProtocolMessage.ack(requestId, success = false, error = "Health Connect import failed: $error")
    }

    private fun handleFindDevice(payloadJson: String) {
        if (JSONObject(payloadJson).optString("target") == "phone") {
            deviceLocator.ringPhone()
        }
    }

    fun syncPendingHealthToHealthConnect() {
        scope.launch(Dispatchers.IO) {
            healthSyncMutex.withLock {
                val batch = health.latest.value
                if (batch == null || !health.hasPendingSync) {
                    healthConnect.refreshStatus(batch)
                    return@withLock
                }
                try {
                    if (healthConnect.sync(batch) == HealthSyncOutcome.Completed) {
                        health.markSynced(batch)
                    }
                } catch (error: Exception) {
                    Log.e(TAG, "Health Connect sync failed", error)
                }
            }
        }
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
        const val TAG = "CrossHealthSync"
    }
}
