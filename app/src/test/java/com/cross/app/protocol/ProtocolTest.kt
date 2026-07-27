package com.cross.app.protocol

import com.cross.app.ble.MessageType
import com.cross.app.ble.ProtocolMessage
import org.junit.Assert.assertEquals
import org.json.JSONObject
import org.junit.Test

/** JVM coverage for the stable JSON envelope and all supported wire names. */
class ProtocolTest {
    @Test
    fun envelopeRoundTrips() {
        val original = ProtocolMessage(MessageType.MEDIA_COMMAND, "command-1", ProtocolMessage.payload("command" to "next"))
        val decoded = ProtocolMessage.fromJson(original.toJson())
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
    fun legacyAckForFieldIsAcceptedAndNormalized() {
        val decoded = ProtocolMessage.fromJson(
            "{\"type\":\"ack\",\"request_id\":\"ack-1\",\"for\":\"request-legacy\",\"success\":true}",
        )

        assertEquals("request-legacy", decoded.ackFor)
        assertEquals("request-legacy", JSONObject(decoded.payloadJson).getString("ack_for"))
        assertEquals("request-legacy", JSONObject(ProtocolMessage.ack(decoded.ackFor!!).toJson()).getString("ack_for"))
    }

    @Test
    fun automaticAckRequiresNonAckWithRequestId() {
        val request = ProtocolMessage(MessageType.PING, id = "request-1")
        val missingRequestId = ProtocolMessage.fromJson("{\"type\":\"ping\"}")
        val incomingAck = ProtocolMessage.fromJson(
            "{\"type\":\"ack\",\"request_id\":\"ack-1\",\"ack_for\":\"request-1\"}",
        )

        assertEquals(true, ProtocolMessage.shouldAutomaticallyAck(request))
        assertEquals(false, ProtocolMessage.shouldAutomaticallyAck(missingRequestId))
        assertEquals(false, ProtocolMessage.shouldAutomaticallyAck(incomingAck))
        assertEquals("request-1", JSONObject(ProtocolMessage.ack(request.id).toJson()).getString("ack_for"))
    }

    @Test
    fun allProtocolTypesHaveWireNames() = MessageType.entries.forEach { assertEquals(it, MessageType.fromWireName(it.wireName)) }
}
