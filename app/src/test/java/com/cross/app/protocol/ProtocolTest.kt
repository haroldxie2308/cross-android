package com.cross.app.protocol

import com.cross.app.ble.MessageType
import com.cross.app.ble.ProtocolMessage
import org.junit.Assert.assertEquals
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
    fun allProtocolTypesHaveWireNames() = MessageType.entries.forEach { assertEquals(it, MessageType.fromWireName(it.wireName)) }
}
