package com.nemotex.app.data.call

import com.nemotex.app.R
import com.nemotex.app.data.auth.AuthState
import com.nemotex.app.data.auth.SessionProvider
import com.nemotex.app.data.realtime.ChatSocket
import com.nemotex.app.data.realtime.ChatSocketEvent
import com.nemotex.app.data.remote.AnswerCallRequest
import com.nemotex.app.data.remote.CallApi
import com.nemotex.app.data.remote.CallConfigDto
import com.nemotex.app.data.remote.CallDto
import com.nemotex.app.data.remote.CallIceRequest
import com.nemotex.app.data.remote.IceCandidateDto
import com.nemotex.app.data.remote.IceServerDto
import com.nemotex.app.data.remote.PeerDto
import com.nemotex.app.data.remote.ProfileDto
import com.nemotex.app.data.remote.PublicUserDto
import com.nemotex.app.data.remote.StartCallRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private class FakeCallApi : CallApi {
    var configResult = CallConfigDto(
        enabled = true,
        iceServers = listOf(IceServerDto(urls = listOf("stun:stun.example.org:3478"))),
    )
    val started = mutableListOf<StartCallRequest>()
    val answers = mutableListOf<Pair<String, AnswerCallRequest>>()
    val iceSent = mutableListOf<Triple<String, CallIceRequest, Unit>>()
    val declined = mutableListOf<String>()
    val ended = mutableListOf<String>()

    override suspend fun config(accessToken: String): CallConfigDto = configResult

    override suspend fun start(accessToken: String, request: StartCallRequest): CallDto {
        started += request
        return CallDto(
            id = "call-1",
            conversationId = request.conversationId,
            kind = request.kind,
            status = "RINGING",
            callerId = "me",
            calleeId = "peer",
            createdAt = "2026-12-23T12:00:00.000Z",
        )
    }

    override suspend fun answer(
        accessToken: String,
        callId: String,
        request: AnswerCallRequest,
    ): CallDto {
        answers += callId to request
        return CallDto(
            id = callId,
            conversationId = "conv-1",
            kind = "AUDIO",
            status = "ACTIVE",
            callerId = "peer",
            calleeId = "me",
            createdAt = "2026-12-23T12:00:00.000Z",
            answeredAt = "2026-12-23T12:00:05.000Z",
        )
    }

    override suspend fun ice(accessToken: String, callId: String, request: CallIceRequest) {
        iceSent += Triple(callId, request, Unit)
    }

    override suspend fun decline(accessToken: String, callId: String) {
        declined += callId
    }

    override suspend fun end(accessToken: String, callId: String) {
        ended += callId
    }
}

private class FakeCallSocket : ChatSocket {
    private val _events = MutableSharedFlow<ChatSocketEvent>(extraBufferCapacity = 16)
    override val events: SharedFlow<ChatSocketEvent> = _events.asSharedFlow()
    override fun start() = Unit
    override fun stop() = Unit
    fun emit(event: ChatSocketEvent) {
        assertTrue(_events.tryEmit(event))
    }
}

private class FakeCallSession : SessionProvider {
    override val state: StateFlow<AuthState> = MutableStateFlow(
        AuthState.SignedIn(
            PublicUserDto(
                id = "me",
                email = "me@example.com",
                username = "me_user",
                emailVerified = true,
                createdAt = "2026-12-23T00:00:00.000Z",
                profile = ProfileDto(displayName = "Me"),
            ),
        ),
    )

    override suspend fun <T> withToken(block: suspend (String) -> T): T = block("access-token")
    override suspend fun freshToken(): String = "access-token"
    override fun currentUserId(): String? = "me"
}

private class FakeCallMediaEngine : CallMediaEngine {
    var iceServers: List<IceServerDto>? = null
    var video = false
    var released = false
    var mutedState = false
    var acceptedOffer: String? = null
    var remoteAnswer: String? = null
    val remoteCandidates = mutableListOf<IceCandidateDto>()

    var localDescription: ((String) -> Unit)? = null
    var iceCallback: ((IceCandidateDto) -> Unit)? = null
    var failed: (() -> Unit)? = null

    override fun prepare(iceServers: List<IceServerDto>, video: Boolean) {
        this.iceServers = iceServers
        this.video = video
    }

    override fun createOffer(
        onLocalDescription: (String) -> Unit,
        onIceCandidate: (IceCandidateDto) -> Unit,
        onConnected: () -> Unit,
        onFailed: () -> Unit,
    ) {
        localDescription = onLocalDescription
        iceCallback = onIceCandidate
        failed = onFailed
    }

    override fun acceptOffer(
        sdpOffer: String,
        onLocalDescription: (String) -> Unit,
        onIceCandidate: (IceCandidateDto) -> Unit,
        onConnected: (() -> Unit),
        onFailed: () -> Unit,
    ) {
        acceptedOffer = sdpOffer
        localDescription = onLocalDescription
        iceCallback = onIceCandidate
        failed = onFailed
    }

    override fun setRemoteDescription(sdpAnswer: String) {
        remoteAnswer = sdpAnswer
    }

    override fun addIceCandidate(candidate: IceCandidateDto) {
        remoteCandidates += candidate
    }

    override fun setMuted(muted: Boolean) {
        mutedState = muted
    }

    override fun release() {
        released = true
    }
}

private val PEER = PeerDto(id = "peer", username = "bob_builder", displayName = "Bob")

class CallRepositoryTest {
    private val api = FakeCallApi()
    private val tokens = FakeCallSession()
    private val socket = FakeCallSocket()
    private val engine = FakeCallMediaEngine()
    private var engineCreated = 0

    private fun repository(): CallRepository = CallRepository(
        api = api,
        tokens = tokens,
        socket = socket,
        scope = CoroutineScope(Dispatchers.Unconfined),
        engineFactory = {
            engineCreated++
            engine
        },
    ).also { it.start() }

    @Test
    fun outgoingCallSendsOfferIceAndConnectsWhenAnswered() = runTest {
        val repository = repository()

        repository.startCall("conv-1", "VIDEO", "Bob")

        assertEquals(1, engineCreated)
        assertEquals(true, engine.video)
        assertEquals(listOf("stun:stun.example.org:3478"), engine.iceServers?.single()?.urls)
        val ringing = repository.state.value as CallState.Outgoing
        assertEquals("Bob", ringing.session.peerName)
        assertEquals("conv-1", ringing.session.conversationId)

        // ICE gathered before the server confirms the call is queued.
        engine.iceCallback!!(IceCandidateDto("cand-early", "0", 0))
        assertTrue(api.iceSent.isEmpty())

        engine.localDescription!!("offer-sdp")
        assertEquals(1, api.started.size)
        assertEquals("offer-sdp", api.started.single().sdpOffer)
        assertEquals("VIDEO", api.started.single().kind)
        val queued = api.iceSent.single()
        assertEquals("call-1", queued.first)
        assertEquals("cand-early", queued.second.candidate)
        assertEquals("call-1", (repository.state.value as CallState.Outgoing).session.callId)

        // More ICE goes out right away once the call exists.
        engine.iceCallback!!(IceCandidateDto("cand-later", null, null))
        assertEquals(2, api.iceSent.size)

        // The callee's answer opens the connection.
        socket.emit(ChatSocketEvent.CallAnswered("call-1", "answer-sdp"))
        assertEquals("answer-sdp", engine.remoteAnswer)
        assertTrue(repository.state.value is CallState.Active)

        // Remote ICE reaches the engine.
        socket.emit(ChatSocketEvent.CallIce("call-1", "remote-cand", "0", 1))
        assertEquals(listOf("remote-cand"), engine.remoteCandidates.map { it.candidate })

        // Mute toggles the audio track through the engine.
        repository.toggleMute()
        assertTrue(engine.mutedState)
        assertTrue(repository.muted.value)
        repository.toggleMute()
        assertFalse(engine.mutedState)

        repository.hangUp()
        assertEquals(listOf("call-1"), api.ended)
        assertTrue(engine.released)
        assertEquals(CallState.Idle, repository.state.value)
    }

    @Test
    fun incomingCallIsAcceptedWithAnswerAndEarlyIceIsBuffered() = runTest {
        val repository = repository()
        socket.emit(
            ChatSocketEvent.CallIncoming(
                callId = "call-9",
                conversationId = "conv-1",
                kind = "AUDIO",
                from = PEER,
                sdpOffer = "offer-from-bob",
            ),
        )
        val incoming = repository.state.value as CallState.Incoming
        assertEquals("call-9", incoming.session.callId)
        assertEquals("Bob", incoming.session.peerName)
        assertTrue(incoming.session.incoming)
        assertEquals("offer-from-bob", incoming.sdpOffer)

        // ICE from the caller arrives before the callee accepts.
        socket.emit(ChatSocketEvent.CallIce("call-9", "early-cand", null, null))
        assertTrue(engine.remoteCandidates.isEmpty())

        repository.accept()
        assertEquals(1, engineCreated)
        assertEquals(false, engine.video)
        assertEquals("offer-from-bob", engine.acceptedOffer)
        assertTrue(repository.state.value is CallState.Active)
        assertEquals(listOf("early-cand"), engine.remoteCandidates.map { it.candidate })

        engine.localDescription!!("answer-sdp")
        assertEquals("call-9", api.answers.single().first)
        assertEquals("answer-sdp", api.answers.single().second.sdpAnswer)

        // ICE from the callee goes to the server.
        engine.iceCallback!!(IceCandidateDto("my-cand", "0", 0))
        assertEquals("call-9", api.iceSent.single().first)
        assertEquals("my-cand", api.iceSent.single().second.candidate)

        // The caller hangs up: the call resets and the engine is released.
        socket.emit(ChatSocketEvent.CallEnded("call-9"))
        assertEquals(CallState.Idle, repository.state.value)
        assertTrue(engine.released)
    }

    @Test
    fun declineSendsDeclineAndIgnoresOtherCalls() = runTest {
        val repository = repository()
        socket.emit(
            ChatSocketEvent.CallIncoming("call-7", "conv-1", "VIDEO", PEER, "offer"),
        )
        // A second incoming call does not replace the ringing one.
        socket.emit(
            ChatSocketEvent.CallIncoming("call-8", "conv-2", "AUDIO", PEER, "offer-2"),
        )
        assertEquals("call-7", (repository.state.value as CallState.Incoming).session.callId)

        repository.decline()
        assertEquals(listOf("call-7"), api.declined)
        assertEquals(CallState.Idle, repository.state.value)

        // Events for an unknown call do nothing.
        socket.emit(ChatSocketEvent.CallDeclined("call-7"))
        socket.emit(ChatSocketEvent.CallEnded("call-7"))
        socket.emit(ChatSocketEvent.CallAnswered("call-7", "late-answer"))
        assertEquals(CallState.Idle, repository.state.value)
    }

    @Test
    fun disabledCallsDoNotCreateAnEngine() = runTest {
        api.configResult = CallConfigDto(enabled = false, iceServers = emptyList())
        val repository = repository()

        try {
            repository.startCall("conv-1", "AUDIO", "Bob")
            fail("Expected the call to be refused")
        } catch (_: IllegalStateException) {
            // Expected: the server has calls off.
        }

        assertEquals(0, engineCreated)
        assertEquals(CallState.Idle, repository.state.value)
        assertEquals(R.string.error_calls_disabled, repository.errorRes.value)
        assertTrue(api.started.isEmpty())
    }

    @Test
    fun deniedCallPermissionsDoNotCreateAnEngine() = runTest {
        val repository = repository()

        try {
            repository.startCall("conv-1", "VIDEO", "Bob", permissionsGranted = false)
            fail("Expected denied permissions to stop the call")
        } catch (_: IllegalStateException) {
            // Expected.
        }

        assertEquals(0, engineCreated)
        assertEquals(CallState.Idle, repository.state.value)
        assertEquals(R.string.error_call_permissions, repository.errorRes.value)
        assertTrue(api.started.isEmpty())
    }

    @Test
    fun failedConnectionEndsTheCallAndReportsAnError() = runTest {
        val repository = repository()
        repository.startCall("conv-1", "AUDIO", "Bob")
        engine.localDescription!!("offer-sdp")
        socket.emit(ChatSocketEvent.CallAnswered("call-1", "answer-sdp"))
        assertTrue(repository.state.value is CallState.Active)

        engine.failed!!()

        assertEquals(listOf("call-1"), api.ended)
        assertEquals(CallState.Idle, repository.state.value)
        assertEquals(R.string.error_call_lost, repository.errorRes.value)
        assertNotNull(engine.iceServers)
    }
}
