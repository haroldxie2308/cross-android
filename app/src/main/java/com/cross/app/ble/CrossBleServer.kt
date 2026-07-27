package com.cross.app.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.Context
import android.content.pm.PackageManager
import android.os.ParcelUuid
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.charset.StandardCharsets
import java.util.ArrayDeque
import java.util.UUID

/** Phone-side GATT server. The Apple Watch acts as the central and writes RX/read-notifies TX. */
class CrossBleServer(private val context: Context) {
    enum class Status { STOPPED, STARTING, ADVERTISING, CONNECTED, ERROR }
    data class Connection(val status: Status, val deviceName: String? = null, val address: String? = null, val detail: String? = null)

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("7f4f0001-9b6e-4c5b-8b4e-4a7b8b90c001")
        val RX_UUID: UUID = UUID.fromString("7f4f0002-9b6e-4c5b-8b4e-4a7b8b90c001")
        val TX_UUID: UUID = UUID.fromString("7f4f0003-9b6e-4c5b-8b4e-4a7b8b90c001")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val TAG = "CrossBleServer"
    }

    private val bluetoothManager = context.getSystemService(BluetoothManager::class.java)
    private var server: BluetoothGattServer? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var connectedDevice: BluetoothDevice? = null
    private var tx: BluetoothGattCharacteristic? = null
    private var notificationsEnabled = false
    private var notificationInFlight = false
    private val pendingNotifications = ArrayDeque<ByteArray>()
    private val reassembler = FrameCodec.Reassembler()
    private val _connection = MutableStateFlow(Connection(Status.STOPPED))
    val connection: StateFlow<Connection> = _connection.asStateFlow()
    var onMessage: ((ProtocolMessage, BluetoothDevice) -> Unit)? = null

    @SuppressLint("MissingPermission")
    fun start(): Result<Unit> = runCatching {
        if (!hasBluetoothPermissions()) error("Bluetooth permissions are not granted")
        val adapter = bluetoothManager?.adapter ?: error("Bluetooth is not available")
        if (!adapter.isEnabled) error("Bluetooth is turned off")
        if (server != null) return@runCatching Unit
        _connection.value = Connection(Status.STARTING)
        server = bluetoothManager.openGattServer(context, callback)
            ?: error("Could not open the GATT server")
        val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val rx = BluetoothGattCharacteristic(RX_UUID, BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE, BluetoothGattCharacteristic.PERMISSION_WRITE)
        tx = BluetoothGattCharacteristic(TX_UUID, BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_READ, BluetoothGattCharacteristic.PERMISSION_READ)
        tx?.addDescriptor(BluetoothGattDescriptor(CCCD_UUID, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE))
        service.addCharacteristic(rx)
        service.addCharacteristic(tx)
        check(server?.addService(service) == true) { "Could not add Cross GATT service" }
        advertiser = adapter.bluetoothLeAdvertiser ?: error("BLE advertising is not supported")
        advertiser?.startAdvertising(
            AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY).setConnectable(true).setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM).build(),
            // Keep the primary packet within the legacy 31-byte limit. The watch scans by UUID, so the
            // system device name is not needed for discovery and can make Samsung advertising fail with code 1.
            AdvertiseData.Builder().setIncludeDeviceName(false).addServiceUuid(ParcelUuid(SERVICE_UUID)).build(),
            advertiseCallback,
        )
        Log.i(TAG, "GATT server started; advertising ${SERVICE_UUID}")
        _connection.value = Connection(Status.ADVERTISING, detail = "Waiting for Apple Watch")
    }.onFailure {
        Log.e(TAG, "Unable to start GATT server", it)
        _connection.value = Connection(Status.ERROR, detail = it.message)
        stop()
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        advertiser?.stopAdvertising(advertiseCallback)
        advertiser = null
        server?.close()
        server = null
        connectedDevice = null
        notificationsEnabled = false
        notificationInFlight = false
        pendingNotifications.clear()
        reassembler.reset()
        _connection.value = Connection(Status.STOPPED)
        Log.i(TAG, "GATT server stopped")
    }

    @SuppressLint("MissingPermission")
    fun send(message: ProtocolMessage): Boolean {
        val device = connectedDevice ?: return false
        if (tx == null || server == null) return false
        pendingNotifications.addAll(FrameCodec.encode(message))
        sendNextNotification(device)
        return true
    }

    @SuppressLint("MissingPermission")
    private fun sendNextNotification(device: BluetoothDevice? = connectedDevice) {
        val targetDevice = device ?: return
        if (!notificationsEnabled || notificationInFlight) return
        val characteristic = tx ?: return
        val gatt = server ?: return
        if (pendingNotifications.isEmpty()) return

        characteristic.value = pendingNotifications.first
        notificationInFlight = true
        if (!gatt.notifyCharacteristicChanged(targetDevice, characteristic, false)) {
            notificationInFlight = false
            pendingNotifications.removeFirst()
            Log.w(TAG, "BLE notification could not be queued")
            sendNextNotification(targetDevice)
        }
    }

    private fun hasBluetoothPermissions(): Boolean = android.os.Build.VERSION.SDK_INT < 31 ||
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartFailure(errorCode: Int) {
            val detail = advertiseFailureMessage(errorCode)
            Log.e(TAG, "BLE advertising failed: $detail")
            advertiser = null
            server?.close()
            server = null
            connectedDevice = null
            tx = null
            _connection.value = Connection(Status.ERROR, detail = detail)
        }
    }

    private fun advertiseFailureMessage(errorCode: Int): String = when (errorCode) {
        AdvertiseCallback.ADVERTISE_FAILED_DATA_TOO_LARGE -> "BLE advertising data is too large (error 1) even with the compact service-only payload"
        AdvertiseCallback.ADVERTISE_FAILED_TOO_MANY_ADVERTISERS -> "Bluetooth has too many active advertisers; stop another BLE app and retry"
        AdvertiseCallback.ADVERTISE_FAILED_ALREADY_STARTED -> "BLE advertising is already active"
        AdvertiseCallback.ADVERTISE_FAILED_INTERNAL_ERROR -> "Android reported an internal BLE advertising error"
        AdvertiseCallback.ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> "This phone does not support BLE advertising"
        else -> "BLE advertising failed (error $errorCode)"
    }

    private val callback = object : BluetoothGattServerCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            Log.i(TAG, "GATT ${device.address} state=$newState status=$status")
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connectedDevice = device
                reassembler.reset()
                notificationsEnabled = false
                notificationInFlight = false
                pendingNotifications.clear()
                _connection.value = Connection(Status.CONNECTED, device.name ?: "Apple Watch", device.address)
                send(ProtocolMessage(MessageType.HELLO, payloadJson = ProtocolMessage.payload("device_id" to "android", "device_name" to "Cross Android", "app_version" to "1.0", "capabilities" to listOf("notifications", "media", "volume", "health", "find_device"))))
            } else if (connectedDevice?.address == device.address) {
                connectedDevice = null
                reassembler.reset()
                notificationsEnabled = false
                notificationInFlight = false
                pendingNotifications.clear()
                _connection.value = Connection(Status.ADVERTISING, detail = "Watch disconnected; reconnecting")
            }
        }

        @SuppressLint("MissingPermission")
        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            if (connectedDevice?.address != device.address) return
            notificationInFlight = false
            if (pendingNotifications.isNotEmpty()) pendingNotifications.removeFirst()
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.w(TAG, "BLE notification failed with status=$status")
            }
            sendNextNotification(device)
        }

        override fun onCharacteristicWriteRequest(device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic, preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray) {
            if (characteristic.uuid != RX_UUID || preparedWrite || offset != 0) return
            val complete = reassembler.accept(value)
            if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            if (complete != null) runCatching {
                val message = ProtocolMessage.fromJson(complete.toString(StandardCharsets.UTF_8))
                Log.d(TAG, "RX ${message.type.wireName} ${message.id}")
                onMessage?.invoke(message, device)
                if (ProtocolMessage.shouldAutomaticallyAck(message)) {
                    send(ProtocolMessage.ack(message.id))
                }
            }.onFailure { Log.w(TAG, "Malformed Cross frame", it) }
        }

        override fun onDescriptorWriteRequest(device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor, preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray) {
            if (descriptor.uuid == CCCD_UUID && value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)) {
                notificationsEnabled = true
                sendNextNotification(device)
            }
            if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
        }
    }
}
