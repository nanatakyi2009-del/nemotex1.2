package com.nemotex.app.data.remote

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CallConfigDtoTest {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    @Test
    fun decodesStunOnlyConfig() {
        val config = json.decodeFromString(
            CallConfigDto.serializer(),
            """{"enabled":true,"iceServers":[{"urls":["stun:stun.example.org:3478"]}],"ringingTimeoutMs":40000,"turnCredentialExpiresAt":null}""",
        )
        assertEquals(true, config.enabled)
        assertEquals(
            listOf(IceServerDto(urls = listOf("stun:stun.example.org:3478"))),
            config.iceServers,
        )
        assertEquals(40000L, config.ringingTimeoutMs)
        assertNull(config.turnCredentialExpiresAt)
    }

    @Test
    fun decodesTimeLimitedTurnCredentialConfig() {
        val config = json.decodeFromString(
            CallConfigDto.serializer(),
            """{"enabled":true,"iceServers":[{"urls":["stun:stun.example.org:3478"]},{"urls":["turn:turn.example.org:3478","turns:turn.example.org:5349"],"username":"1800003600:user-1","credential":"signed-value"}],"ringingTimeoutMs":40000,"turnCredentialExpiresAt":"2027-01-15T09:00:00.000Z"}""",
        )
        assertEquals(2, config.iceServers.size)
        assertEquals(listOf("stun:stun.example.org:3478"), config.iceServers[0].urls)
        assertEquals(
            listOf("turn:turn.example.org:3478", "turns:turn.example.org:5349"),
            config.iceServers[1].urls,
        )
        assertEquals("1800003600:user-1", config.iceServers[1].username)
        assertEquals("signed-value", config.iceServers[1].credential)
        assertEquals("2027-01-15T09:00:00.000Z", config.turnCredentialExpiresAt)
    }

    @Test
    fun acceptsOlderConfigResponseWithoutNewFields() {
        val config = json.decodeFromString(
            CallConfigDto.serializer(),
            """{"enabled":true,"iceServers":[]}""",
        )
        assertEquals(true, config.enabled)
        assertNull(config.ringingTimeoutMs)
        assertNull(config.turnCredentialExpiresAt)
    }
}
