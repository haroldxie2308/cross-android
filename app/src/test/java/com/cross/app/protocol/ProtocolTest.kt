package com.cross.app.protocol

import com.cross.app.ble.MessageType
import com.cross.app.ble.ProtocolMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.json.JSONObject
import org.junit.Test

/** JVM coverage for the stable JSON envelope and all supported wire names. */
class ProtocolTest {
    @Test
    fun envelopeRoundTrips() {
        val original = ProtocolMessage(MessageType.MEDIA_COMMAND, "command-1", ProtocolMessage.payload("command" to "next"))
        val decoded = ProtocolMessage.fromJson(original.toJson())
        assertEquals(2, JSONObject(original.toJson()).getInt("schema_version"))
        assertEquals(original.type, decoded.type)
        assertEquals(original.id, decoded.id)
        assertEquals("next", org.json.JSONObject(decoded.payloadJson).getString("command"))
    }

    @Test
    fun ackRoundTripsWithCorrelationAndResult() {
        val original = ProtocolMessage.ack("request-42", success = false, error = "unsupported")
        val encoded = JSONObject(original.toJson())
        val decoded = ProtocolMessage.fromJson(original.toJson())

        assertEquals("request-42", encoded.getString("ack_for"))
        assertEquals(false, encoded.getBoolean("success"))
        assertEquals("request-42", decoded.ackFor)
        assertEquals(false, JSONObject(decoded.payloadJson).getBoolean("success"))
        assertEquals("unsupported", JSONObject(decoded.payloadJson).getString("error"))
    }

    @Test
    fun ackForFieldIsAcceptedAndNormalized() {
        val decoded = ProtocolMessage.fromJson(
            "{\"schema_version\":2,\"type\":\"ack\",\"request_id\":\"ack-1\",\"timestamp_ms\":1735689600000,\"ack_for\":\"request-42\",\"success\":true}",
        )

        assertEquals("request-42", decoded.ackFor)
        assertEquals("request-42", JSONObject(decoded.payloadJson).getString("ack_for"))
        assertEquals("request-42", JSONObject(ProtocolMessage.ack(decoded.ackFor!!).toJson()).getString("ack_for"))
    }

    @Test
    fun automaticAckOnlyAppliesToNonAckMessages() {
        val request = ProtocolMessage(MessageType.PING, id = "request-1")
        val healthSync = ProtocolMessage(MessageType.HEALTH_SYNC, id = "health-1")
        val incomingAck = ProtocolMessage.fromJson(
            "{\"schema_version\":2,\"type\":\"ack\",\"request_id\":\"ack-1\",\"timestamp_ms\":1735689600000,\"ack_for\":\"request-1\"}",
        )

        assertEquals(true, ProtocolMessage.shouldAutomaticallyAck(request))
        assertEquals(false, ProtocolMessage.shouldAutomaticallyAck(healthSync))
        assertEquals(false, ProtocolMessage.shouldAutomaticallyAck(incomingAck))
        assertEquals("request-1", JSONObject(ProtocolMessage.ack(request.id).toJson()).getString("ack_for"))
        assertThrows(Exception::class.java) {
            ProtocolMessage.fromJson("{\"schema_version\":2,\"type\":\"ping\",\"timestamp_ms\":1735689600000}")
        }
    }

    @Test
    fun healthSyncUsesTheRequiredV2NestedPayload() {
        val payload = ProtocolMessage.payload(
            "generation_ms" to 1_735_689_600_000L,
            "sleep_sessions" to emptyList<Any>(),
            "workouts" to emptyList<Any>(),
            "deleted" to emptyList<Any>(),
        )
        val encoded = JSONObject(ProtocolMessage(MessageType.HEALTH_SYNC, "health-1", payload).toJson())
        val decoded = ProtocolMessage.fromJson(encoded.toString())

        assertEquals(2, encoded.getInt("schema_version"))
        assertEquals(1_735_689_600_000L, encoded.getJSONObject("health_sync").getLong("generation_ms"))
        assertEquals(1_735_689_600_000L, JSONObject(decoded.payloadJson).getLong("generation_ms"))
    }

    @Test
    fun allProtocolTypesHaveWireNames() = MessageType.entries.forEach { assertEquals(it, MessageType.fromWireName(it.wireName)) }
}
