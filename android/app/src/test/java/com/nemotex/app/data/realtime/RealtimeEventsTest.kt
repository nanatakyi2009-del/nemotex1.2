package com.nemotex.app.data.realtime

import com.nemotex.app.realtimeUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RealtimeEventsTest {
    @Test
    fun parsesMessageNewFrame() {
        val frame = """
            {"type":"message.new","conversationId":"conv-1","message":{"id":"m1","seq":4,
            "conversationId":"conv-1","senderId":"peer","clientMessageId":"c-4","body":"Hello",
            "createdAt":"2026-12-22T09:30:00.000Z","editedAt":null,"deletedAt":null}}
        """.trimIndent().replace("\n", "")

        val event = RealtimeEvents.parse(frame)

        assertTrue(event is ChatSocketEvent.MessageNew)
        val newMessage = event as ChatSocketEvent.MessageNew
        assertEquals("conv-1", newMessage.conversationId)
        assertEquals("m1", newMessage.message.id)
        assertEquals(4, newMessage.message.seq)
        assertEquals("Hello", newMessage.message.body)
    }

    @Test
    fun parsesMessageReadFrame() {
        val event = RealtimeEvents.parse(
            """{"type":"message.read","conversationId":"conv-1","userId":"peer","upToSeq":7}""",
        )
        assertEquals(ChatSocketEvent.MessageRead("conv-1", "peer", 7), event)
    }

    @Test
    fun parsesMessageUpdatedFrame() {
        val frame = """{"type":"message.updated","conversationId":"conv-1","message":{"id":"m1","seq":4,
            "conversationId":"conv-1","senderId":"peer","clientMessageId":"c-4","body":"Edited",
            "createdAt":"2026-12-22T09:30:00.000Z","editedAt":"2026-12-22T10:00:00.000Z","deletedAt":null}}"""
            .replace("\n", "")

        val event = RealtimeEvents.parse(frame)

        assertTrue(event is ChatSocketEvent.MessageUpdated)
        val updated = event as ChatSocketEvent.MessageUpdated
        assertEquals("conv-1", updated.conversationId)
        assertEquals("Edited", updated.message.body)
        assertEquals("2026-12-22T10:00:00.000Z", updated.message.editedAt)
    }

    @Test
    fun parsesConversationUpdatedFrame() {
        val event = RealtimeEvents.parse(
            """{"type":"conversation.updated","conversationId":"group-1"}""",
        )
        assertEquals(ChatSocketEvent.ConversationUpdated("group-1"), event)
    }

    @Test
    fun parsesMessageNewFrameWithAttachmentAndExpiry() {
        val frame = """{"type":"message.new","conversationId":"group-1","message":{"id":"m2","seq":9,
            "conversationId":"group-1","senderId":"peer","clientMessageId":"c-9","body":"",
            "createdAt":"2026-12-22T09:30:00.000Z","kind":"AUDIO","expiresAt":"2026-12-22T10:30:00.000Z",
            "attachment":{"id":"att-1","kind":"AUDIO","contentType":"audio/mp4","fileName":"voice.m4a",
            "sizeBytes":2048,"durationMs":4200,"createdAt":"2026-12-22T09:30:00.000Z"}}}"""
            .replace("\n", "")

        val event = RealtimeEvents.parse(frame)

        assertTrue(event is ChatSocketEvent.MessageNew)
        val message = (event as ChatSocketEvent.MessageNew).message
        assertEquals("AUDIO", message.kind)
        assertEquals("2026-12-22T10:30:00.000Z", message.expiresAt)
        assertEquals("att-1", message.attachment?.id)
        assertEquals(4200L, message.attachment?.durationMs)
    }

    @Test
    fun parsesCallSignalingFrames() {
        val incoming = RealtimeEvents.parse(
            """{"type":"call.incoming","callId":"call-1","conversationId":"conv-1","kind":"VIDEO",
            "sdpOffer":"v=0 offer","from":{"id":"peer","username":"bob_builder","displayName":"Bob","avatarUrl":null}}"""
                .replace("\n", ""),
        )
        assertEquals(
            ChatSocketEvent.CallIncoming(
                callId = "call-1",
                conversationId = "conv-1",
                kind = "VIDEO",
                from = com.nemotex.app.data.remote.PeerDto("peer", "bob_builder", "Bob", null),
                sdpOffer = "v=0 offer",
            ),
            incoming,
        )
        assertEquals(
            ChatSocketEvent.CallAnswered("call-1", "v=0 answer"),
            RealtimeEvents.parse(
                """{"type":"call.answered","callId":"call-1","sdpAnswer":"v=0 answer"}""",
            ),
        )
        assertEquals(
            ChatSocketEvent.CallDeclined("call-1"),
            RealtimeEvents.parse("""{"type":"call.declined","callId":"call-1"}"""),
        )
        assertEquals(
            ChatSocketEvent.CallEnded("call-1"),
            RealtimeEvents.parse(
                """{"type":"call.ended","callId":"call-1","reason":"ended"}""",
            ),
        )
        assertEquals(
            ChatSocketEvent.CallIce("call-1", "candidate:1", "0", 0),
            RealtimeEvents.parse(
                """{"type":"call.ice","callId":"call-1","candidate":"candidate:1","sdpMid":"0","sdpMLineIndex":0}""",
            ),
        )
        assertEquals(
            ChatSocketEvent.CallIce("call-1", "candidate:2", null, null),
            RealtimeEvents.parse(
                """{"type":"call.ice","callId":"call-1","candidate":"candidate:2","sdpMid":null,"sdpMLineIndex":null}""",
            ),
        )
        // Incomplete call frames are ignored.
        assertNull(RealtimeEvents.parse("""{"type":"call.incoming","callId":"call-1"}"""))
        assertNull(RealtimeEvents.parse("""{"type":"call.ice","callId":"call-1"}"""))
        assertNull(RealtimeEvents.parse("""{"type":"call.answered","callId":"call-1"}"""))
    }

    @Test
    fun ignoresUnknownAndMalformedFrames() {
        assertNull(RealtimeEvents.parse("""{"type":"connected","userId":"me"}"""))
        assertNull(RealtimeEvents.parse("""{"type":"message.new"}"""))
        assertNull(RealtimeEvents.parse("not json"))
    }

    @Test
    fun realtimeUrlConvertsHttpBaseToWebSocketEndpoint() {
        assertEquals("ws://10.0.2.2:3000/v1/ws", realtimeUrl("http://10.0.2.2:3000/v1/"))
        assertEquals("ws://10.0.2.2:3000/v1/ws", realtimeUrl("http://10.0.2.2:3000/v1"))
        assertEquals("wss://api.example.com/v1/ws", realtimeUrl("https://api.example.com/v1/"))
    }
}
