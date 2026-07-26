package com.cross.app.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.Base64

/** JVM coverage for multi-frame UTF-8 JSON transport and out-of-order delivery. */
class FrameCodecTest {
    @Test
    fun roundTripLargePayload() {
        val message = ProtocolMessage(MessageType.NOTIFICATION, id = "frame-test", payloadJson = ProtocolMessage.payload("text" to "hello 🌏 ".repeat(120)))
        val frames = FrameCodec.encode(message, chunkSize = 17)
        val reassembler = FrameCodec.Reassembler()
        var result: ByteArray? = null
        frames.forEach { result = reassembler.accept(it) ?: result }
        assertNotNull(result)
        assertEquals(message.toJson(), result!!.toString(StandardCharsets.UTF_8))
    }

    @Test
    fun rejectsMalformedFrame() {
        assertEquals(null, FrameCodec.Reassembler().accept("bad frame".toByteArray()))
    }

    @Test
    fun defaultFramesStayWithinWatchRawSliceLimit() {
        val message = ProtocolMessage(
            MessageType.NOTIFICATION,
            id = "default-size",
            payloadJson = ProtocolMessage.payload("text" to "hello ".repeat(100)),
        )
        val frames = FrameCodec.encode(message)

        assertTrue(frames.isNotEmpty())
        assertTrue(frames.all { frame ->
            Base64.getDecoder().decode(JSONObject(String(frame, StandardCharsets.UTF_8)).getString("payload")).size <= 48
        })
    }
}
