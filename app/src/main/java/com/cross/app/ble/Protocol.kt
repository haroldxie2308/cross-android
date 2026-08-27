package com.cross.app.ble

import org.json.JSONObject
import org.json.JSONArray
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.UUID

/** Cross v1 wire messages. The JSON shape mirrors the watchOS Codable envelope. */
enum class MessageType(val wireName: String) {
    HELLO("hello"),
    NOTIFICATION("notification"),
    NOTIFICATION_REMOVED("notification_removed"),
    NOTIFICATION_SYNC_REQUEST("notification_sync_request"),
    NOTIFICATION_SYNC("notification_sync"),
    NOTIFICATION_ACTION("notification_action"),
    MEDIA_STATE("media_state"),
    MEDIA_COMMAND("media_command"),
    HEALTH_SNAPSHOT("health_snapshot"),
    FIND_DEVICE("find_device"),
    PING("ping"),
    ACK("ack");

    companion object {
        fun fromWireName(value: String): MessageType? = entries.firstOrNull { it.wireName == value }
    }
}

/** A platform-neutral message whose payload is kept as JSON to avoid a shared runtime dependency. */
data class ProtocolMessage(
    val type: MessageType,
    val id: String = UUID.randomUUID().toString(),
    val payloadJson: String = "{}",
    val timestampMs: Long = System.currentTimeMillis(),
    val ackFor: String? = null,
) {
    /** Encodes the message using the envelope consumed by the Swift watch client. */
    fun toJson(): String {
        val payload = JSONObject(payloadJson)
        return JSONObject()
            .put("schema_version", 1)
            .put("type", type.wireName)
            .put("request_id", id)
            .put("timestamp_ms", timestampMs)
            .also { root -> addTypedPayload(root, payload, ackFor) }
            .toString()
    }

    companion object {
        /** Decodes either the current watch envelope or the original generic Android envelope. */
        fun fromJson(json: String): ProtocolMessage {
            val root = JSONObject(json)
            val type = MessageType.fromWireName(root.getString("type")) ?: error("Unsupported Cross message type")
            val helloRequestId = root.opt("request_id")
            if (type == MessageType.HELLO && (helloRequestId !is String || helloRequestId.isBlank() || helloRequestId.length > 128)) {
                error("HELLO is missing a nonblank string request_id")
            }
            val id = if (type == MessageType.HELLO) {
                helloRequestId as String
            } else {
                root.optString("request_id", root.optString("id", "")).takeIf { it.isNotBlank() } ?: ""
            }
            val payload = extractTypedPayload(root, type)
            val ackFor = if (type == MessageType.ACK) {
                root.optString("ack_for", root.optString("for")).takeIf { it.isNotBlank() }
                    ?: error("ACK is missing ack_for")
            } else {
                null
            }
            return ProtocolMessage(type, id, payload, root.optLong("timestamp_ms", System.currentTimeMillis()), ackFor)
        }

        /** Incoming ACKs are terminal; other messages need a real request ID to be acknowledged. */
        fun shouldAutomaticallyAck(message: ProtocolMessage): Boolean =
            message.type != MessageType.ACK && message.id.isNotBlank()

        /** Builds an ACK with an explicit correlation target and a successful result by default. */
        fun ack(ackFor: String, success: Boolean = true, error: String? = null): ProtocolMessage = ProtocolMessage(
            type = MessageType.ACK,
            payloadJson = JSONObject().apply {
                put("success", success)
                if (error != null) put("error", error)
            }.toString(),
            ackFor = ackFor,
        )

        fun payload(vararg values: Pair<String, Any?>): String = JSONObject().apply {
            values.forEach { (key, value) -> put(key, value ?: JSONObject.NULL) }
        }.toString()

        private fun addTypedPayload(root: JSONObject, payload: JSONObject, ackFor: String?) {
            when (MessageType.fromWireName(root.getString("type"))) {
                MessageType.NOTIFICATION -> root.put("notification", payload)
                MessageType.NOTIFICATION_REMOVED, MessageType.NOTIFICATION_SYNC -> copyIfPresent(payload, root, "notification_id", "notification_ids")
                MessageType.NOTIFICATION_SYNC_REQUEST -> Unit
                MessageType.MEDIA_STATE -> root.put("media_state", payload)
                MessageType.HEALTH_SNAPSHOT -> root.put("health_snapshot", payload)
                MessageType.NOTIFICATION_ACTION -> copyIfPresent(payload, root, "notification_id", "action_id", "reply")
                MessageType.MEDIA_COMMAND -> copyIfPresent(payload, root, "command")
                MessageType.FIND_DEVICE -> copyIfPresent(payload, root, "target", "duration_ms")
                MessageType.PING -> copyIfPresent(payload, root, "nonce")
                MessageType.ACK -> {
                    val correlationId = ackFor ?: payload.optString("ack_for", payload.optString("for")).takeIf { it.isNotBlank() }
                        ?: error("ACK is missing ackFor")
                    root.put("ack_for", correlationId)
                    root.put("success", if (payload.has("success") && !payload.isNull("success")) payload.getBoolean("success") else true)
                    copyIfPresent(payload, root, "error")
                }
                MessageType.HELLO -> copyIfPresent(payload, root, "device_id", "device_name", "app_version", "capabilities")
                null -> Unit
            }
        }

        private fun extractTypedPayload(root: JSONObject, type: MessageType): String {
            val payload = when (type) {
                MessageType.NOTIFICATION -> root.optJSONObject("notification")
                MessageType.MEDIA_STATE -> root.optJSONObject("media_state")
                MessageType.HEALTH_SNAPSHOT -> root.optJSONObject("health_snapshot")
                MessageType.ACK -> JSONObject().also { target ->
                    val correlationId = root.optString("ack_for", root.optString("for"))
                    if (correlationId.isNotBlank()) target.put("ack_for", correlationId)
                    copyIfPresent(root, target, "success", "error")
                }
                else -> JSONObject().also { target ->
                    copyIfPresent(root, target, "notification_id", "notification_ids", "action_id", "reply", "command", "target", "duration_ms", "nonce", "device_id", "device_name", "app_version", "capabilities")
                }
            }
            return (payload ?: JSONObject()).toString()
        }

        private fun copyIfPresent(source: JSONObject, target: JSONObject, vararg keys: String) {
            keys.forEach { key -> if (source.has(key)) target.put(key, source.get(key)) }
        }
    }
}

internal fun validateHelloMessage(message: ProtocolMessage): String {
    require(message.type == MessageType.HELLO) { "Expected a HELLO message" }
    require(message.id.isNotBlank() && message.id.length <= 128) { "HELLO is missing request_id" }
    val payload = JSONObject(message.payloadJson)
    mapOf("device_id" to 128, "device_name" to 128, "app_version" to 64).forEach { (key, maxLength) ->
        require(payload.has(key) && payload.get(key) is String && payload.getString(key).isNotBlank() && payload.getString(key).length <= maxLength) {
            "HELLO is missing nonblank $key"
        }
    }
    require(payload.has("capabilities") && payload.get("capabilities") is JSONArray) {
        "HELLO capabilities must be an array"
    }
    val capabilities = payload.getJSONArray("capabilities")
    require(capabilities.length() > 0) { "HELLO capabilities must not be empty" }
    for (index in 0 until capabilities.length()) {
        require(capabilities.get(index) is String && capabilities.getString(index).isNotBlank()) {
            "HELLO capabilities must contain only nonblank strings"
        }
    }
    val advertisedCapabilities = (0 until capabilities.length()).map(capabilities::getString).toSet()
    require(advertisedCapabilities.containsAll(setOf("media", "health", "find_device"))) {
        "HELLO is missing required capabilities"
    }
    return PeerBindingCodec.normalizeDeviceId(payload.getString("device_id"))
}

/** JSON chunk codec compatible with CrossFrameCodec on watchOS. */
object FrameCodec {
    // Keep the raw slice aligned with CrossFrameCodec.maxChunkDataBytes on watchOS.
    // The JSON envelope and base64 expansion must fit in common BLE notifications.
    private const val DEFAULT_CHUNK_SIZE = 48
    private const val MAX_MESSAGE_BYTES = 64 * 1024
    private const val MAX_CHUNK_COUNT = (MAX_MESSAGE_BYTES + DEFAULT_CHUNK_SIZE - 1) / DEFAULT_CHUNK_SIZE
    private const val MAX_FRAME_ENVELOPE_BYTES = 1024
    private const val DEFAULT_REASSEMBLY_TIMEOUT_MS = 5_000L

    data class Frame(val messageId: String, val index: Int, val total: Int, val data: ByteArray)

    class Reassembler(
        private val nowMs: () -> Long = { System.currentTimeMillis() },
        private val timeoutMs: Long = DEFAULT_REASSEMBLY_TIMEOUT_MS,
    ) {
        private var messageId: String? = null
        private var total = 0
        private val parts = mutableMapOf<Int, ByteArray>()
        private var payloadBytes = 0
        private var startedAtMs: Long? = null

        init {
            require(timeoutMs > 0) { "timeoutMs must be positive" }
        }

        fun accept(frameBytes: ByteArray): ByteArray? {
            val frame = decodeFrame(frameBytes) ?: return null
            val now = nowMs()
            if (messageId != null && startedAtMs != null && now - startedAtMs!! >= timeoutMs) reset()
            if (messageId != frame.messageId || total != frame.total) {
                reset()
                messageId = frame.messageId
                total = frame.total
                startedAtMs = now
            }
            if (parts.containsKey(frame.index)) return null
            if (payloadBytes + frame.data.size > MAX_MESSAGE_BYTES) {
                reset()
                return null
            }
            parts[frame.index] = frame.data
            payloadBytes += frame.data.size
            if (parts.size != total || (0 until total).any { it !in parts }) return null
            val result = ByteArray(payloadBytes)
            var offset = 0
            parts.toSortedMap().values.forEach { bytes ->
                bytes.copyInto(result, offset)
                offset += bytes.size
            }
            reset()
            return result
        }

        /** Drops any incomplete frame so a new BLE connection can start cleanly. */
        fun reset() {
            messageId = null
            total = 0
            payloadBytes = 0
            startedAtMs = null
            parts.clear()
        }
    }

    fun encode(message: ProtocolMessage, chunkSize: Int = DEFAULT_CHUNK_SIZE): List<ByteArray> {
        require(chunkSize in 1..DEFAULT_CHUNK_SIZE) { "chunkSize must be between 1 and $DEFAULT_CHUNK_SIZE bytes" }
        val bytes = message.toJson().toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= MAX_MESSAGE_BYTES) { "Cross message is too large" }
        val count = maxOf(1, (bytes.size + chunkSize - 1) / chunkSize)
        return (0 until count).map { index ->
            val start = index * chunkSize
            val end = minOf(bytes.size, start + chunkSize)
            JSONObject()
                .put("frame_id", message.id)
                .put("chunk_index", index)
                .put("chunk_count", count)
                .put("payload", Base64.getEncoder().encodeToString(bytes.copyOfRange(start, end)))
                .toString()
                .toByteArray(StandardCharsets.UTF_8)
        }
    }

    private fun decodeFrame(bytes: ByteArray): Frame? {
        return runCatching {
            if (bytes.size > MAX_FRAME_ENVELOPE_BYTES) return@runCatching null
            val root = JSONObject(bytes.toString(StandardCharsets.UTF_8))
            val id = root.getString("frame_id")
            val index = root.getInt("chunk_index")
            val total = root.getInt("chunk_count")
            val data = Base64.getDecoder().decode(root.getString("payload"))
            if (id.isBlank() || total !in 1..MAX_CHUNK_COUNT || index !in 0 until total || data.size > DEFAULT_CHUNK_SIZE) return@runCatching null
            Frame(id, index, total, data)
        }.getOrNull()
    }
}
