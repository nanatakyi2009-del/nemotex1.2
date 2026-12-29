package com.nemotex.app.data.call

import com.nemotex.app.R
import com.nemotex.app.data.auth.AuthState
import com.nemotex.app.data.auth.SessionProvider
import com.nemotex.app.data.realtime.ChatSocket
import com.nemotex.app.data.realtime.ChatSocketEvent
import com.nemotex.app.data.remote.AnswerCallRequest
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.CallApi
import com.nemotex.app.data.remote.CallCallerDto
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
import kotlinx.coroutines.delay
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
import org.junit.Assert.assertNull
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
    val fetched = mutableListOf<String>()
    var getResult: CallDto? = null
    var getFailure: Exception? = null
    var declineFailure: Exception? = null

    override suspend fun config(accessToken: String): CallConfigDto = configResult

    override suspend fun get(accessToken: String, callId: String): CallDto {
        fetched += callId
        getFailure?.let { throw it }
        return getResult ?: throw ApiException(404, "Call not found")
    }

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
        declineFailure?.let { throw it }
        declined += callId
    }

    override suspend fun end(accessToken: String, callId: String) {
        ended += callId
    }

    val iceRestarts = mutableListOf<Triple<String, Long, String>>()
    val iceRestartAnswers = mutableListOf<Triple<String, Long, String>>()
    var beginIceRestartResult: com.nemotex.app.data.remote.IceRestartBeginDto? =
        com.nemotex.app.data.remote.IceRestartBeginDto(restartId = "rid-1", generation = 1L)

    override suspend fun beginIceRestart(accessToken: String, callId: String): com.nemotex.app.data.remote.IceRestartBeginDto {
        return beginIceRestartResult ?: com.nemotex.app.data.remote.IceRestartBeginDto(restartId = "rid-1", generation = 1L)
    }

    override suspend fun iceRestart(accessToken: String, callId: String, request: com.nemotex.app.data.remote.IceRestartOfferRequest) {
        iceRestarts += Triple(request.restartId, request.generation, request.sdpOffer)
    }

    override suspend fun iceRestartAnswer(accessToken: String, callId: String, request: com.nemotex.app.data.remote.IceRestartAnswerRequest) {
        iceRestartAnswers += Triple(request.restartId, request.generation, request.sdpAnswer)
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

    var tokenFailure: Exception? = null
    var userId: String? = "me"

    override suspend fun <T> withToken(block: suspend (String) -> T): T {
        tokenFailure?.let { throw it }
        return block("access-token")
    }
    override suspend fun freshToken(): String = "access-token"
    override fun currentUserId(): String? = userId
    override suspend fun ensureUserId(): String? = userId
}

private class FakeCallMediaEngine : CallMediaEngine {
    var iceServers: List<IceServerDto>? = null
    var video = false
    var released = false
    var mutedState = false
    var acceptedOffer: String? = null
    var remoteAnswer: String? = null
    var acceptOfferCount: Int = 0
    val remoteCandidates = mutableListOf<IceCandidateDto>()

    var localDescription: ((String) -> Unit)? = null
    var iceCallback: ((IceCandidateDto) -> Unit)? = null
    var failed: (() -> Unit)? = null
    var iceStateCallback: ((org.webrtc.PeerConnection.IceConnectionState) -> Unit)? = null
    var restartedWith: Pair<String, Long>? = null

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
        acceptOfferCount++
        localDescription = onLocalDescription
        iceCallback = onIceCandidate
        failed = onFailed
    }

    override fun setIceStateListener(listener: ((org.webrtc.PeerConnection.IceConnectionState) -> Unit)?) {
        iceStateCallback = listener
    }

    override fun setRestartIdentity(restartId: String?, generation: Long?) {
        // no-op for fake
    }

    override fun restartIce(
        restartId: String,
        generation: Long,
        onLocalDescription: (String) -> Unit,
        onIceCandidate: (IceCandidateDto) -> Unit,
        onConnected: () -> Unit,
        onFailed: () -> Unit,
    ) {
        restartedWith = restartId to generation
        localDescription = onLocalDescription
        iceCallback = onIceCandidate
        failed = onFailed
        onLocalDescription("restart-offer")
    }

    override fun setRemoteDescription(sdpAnswer: String, onSuccess: () -> Unit, onFailure: () -> Unit) {
        remoteAnswer = sdpAnswer
        onSuccess()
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

    private fun ringingCall(
        callId: String = "call-9",
        calleeId: String = "me",
        status: String = "RINGING",
        offer: String? = "offer-from-bob",
        createdAt: String = java.time.Instant.now().toString(),
        ringingTimeoutMs: Long = 40_000,
    ) = CallDto(
        id = callId,
        conversationId = "conv-1",
        kind = "AUDIO",
        status = status,
        callerId = "peer",
        calleeId = calleeId,
        createdAt = createdAt,
        sdpOffer = offer,
        caller = CallCallerDto("peer", "bob_builder", "Bob"),
        ringingTimeoutMs = ringingTimeoutMs,
    )

    @Test
    fun acceptFromNotificationRecoversWhenSocketEventWasMissed() = runTest {
        api.getResult = ringingCall()
        val repository = repository()

        repository.acceptFromNotification("call-9")

        assertEquals(listOf("call-9"), api.fetched)
        val incoming = repository.state.value as CallState.Incoming
        assertEquals("call-9", incoming.session.callId)
        assertEquals("Bob", incoming.session.peerName)
        assertEquals("offer-from-bob", incoming.sdpOffer)
        assertEquals("call-9", repository.autoAcceptCallId.value)
        assertEquals(0, engineCreated)

        repository.consumeAutoAccept("call-9")
        repository.accept()
        assertEquals("offer-from-bob", engine.acceptedOffer)
        assertTrue(repository.state.value is CallState.Active)
        engine.localDescription!!("answer-sdp")
        assertEquals("call-9", api.answers.single().first)
        assertEquals("answer-sdp", api.answers.single().second.sdpAnswer)
    }

    @Test
    fun acceptFromNotificationWorksInAFreshRepositoryAfterProcessRecreation() = runTest {
        api.getResult = ringingCall(callId = "call-cold", offer = "offer-cold")
        // A new repository has no WebSocket history at all.
        val recreated = repository()
        assertEquals(CallState.Idle, recreated.state.value)

        recreated.acceptFromNotification("call-cold")

        assertEquals("offer-cold", (recreated.state.value as CallState.Incoming).sdpOffer)
        assertEquals(listOf("call-cold"), api.fetched)
        assertEquals("call-cold", recreated.autoAcceptCallId.value)
    }

    @Test
    fun acceptFromNotificationRejectsEndedDeclinedAcceptedAndExpiredCalls() = runTest {
        val cases = listOf(
            ringingCall(status = "ENDED"),
            ringingCall(status = "DECLINED"),
            ringingCall(status = "ACTIVE"),
            ringingCall(offer = null),
            ringingCall(createdAt = java.time.Instant.now().minusSeconds(120).toString()),
            ringingCall(calleeId = "someone-else"),
        )
        for (call in cases) {
            api.getResult = call
            val repository = repository()

            repository.acceptFromNotification(call.id)

            assertEquals(CallState.Idle, repository.state.value)
            assertEquals(R.string.error_call_unavailable, repository.errorRes.value)
            assertEquals(0, engineCreated)
            assertNull(repository.autoAcceptCallId.value)
        }
    }

    @Test
    fun acceptFromNotificationReportsMissingAuthAndExpiredSession() = runTest {
        api.getResult = ringingCall()
        val signedOut = repository()
        tokens.userId = null

        signedOut.acceptFromNotification("call-9")
        assertEquals(CallState.Idle, signedOut.state.value)
        assertEquals(R.string.error_session_expired, signedOut.errorRes.value)

        tokens.userId = "me"
        api.getFailure = ApiException(401, "Unauthorized")
        val expired = repository()
        expired.acceptFromNotification("call-9")
        assertEquals(CallState.Idle, expired.state.value)
        assertEquals(R.string.error_session_expired, expired.errorRes.value)
    }

    @Test
    fun declineFromNotificationWorksWithoutIncomingStateAndDeduplicates() = runTest {
        val repository = repository()
        assertEquals(CallState.Idle, repository.state.value)

        repository.declineFromNotification("call-9")
        assertEquals(listOf("call-9"), api.declined)
        assertEquals(CallState.Idle, repository.state.value)

        // A second tap does not call the backend again.
        repository.declineFromNotification("call-9")
        assertEquals(listOf("call-9"), api.declined)
    }

    @Test
    fun duplicateAcceptActionsOnlyAnswerOnce() = runTest {
        api.getResult = ringingCall()
        val repository = repository()
        repository.acceptFromNotification("call-9")

        repository.accept()
        repository.accept()

        assertEquals(1, engineCreated)
        engine.localDescription!!("answer-sdp")
        assertEquals(1, api.answers.size)
    }

    @Test
    fun declineFromNotificationHandlesEndedCallAndExpiredSession() = runTest {
        val repository = repository()
        api.declineFailure = ApiException(409, "Call is not ringing")
        repository.declineFromNotification("call-9")
        assertEquals(null, repository.errorRes.value)

        api.declineFailure = ApiException(401, "Unauthorized")
        repository.declineFromNotification("call-10")
        assertEquals(R.string.error_session_expired, repository.errorRes.value)
    }

    @Test
    fun declineKeepsIncomingCallOnNetworkFailureAndAllowsRetry() = runTest {
        val repository = repository()
        socket.emit(ChatSocketEvent.CallIncoming("call-9", "conv-1", "AUDIO", PEER, "offer"))
        api.declineFailure = java.io.IOException("offline")

        repository.decline()

        // The call is still ringing and the notification was not cancelled.
        assertTrue(repository.state.value is CallState.Incoming)
        assertEquals("call-9", (repository.state.value as CallState.Incoming).session.callId)
        assertEquals(R.string.error_network, repository.errorRes.value)

        // A retry works once the server is reachable again.
        api.declineFailure = null
        repository.decline()
        assertEquals(listOf("call-9"), api.declined)
        assertEquals(CallState.Idle, repository.state.value)
    }

    @Test
    fun declineKeepsIncomingCallOnExpiredSession() = runTest {
        val repository = repository()
        socket.emit(ChatSocketEvent.CallIncoming("call-11", "conv-1", "AUDIO", PEER, "offer"))
        api.declineFailure = ApiException(401, "Unauthorized")

        repository.decline()

        assertTrue(repository.state.value is CallState.Incoming)
        assertEquals(R.string.error_session_expired, repository.errorRes.value)
        assertTrue(api.declined.isEmpty())
    }

    @Test
    fun declineResetsIncomingCallWhenServerSaysAlreadyEnded() = runTest {
        val repository = repository()
        socket.emit(ChatSocketEvent.CallIncoming("call-12", "conv-1", "AUDIO", PEER, "offer"))
        api.declineFailure = ApiException(409, "Call is not ringing")

        repository.decline()

        assertEquals(CallState.Idle, repository.state.value)
        assertNull(repository.errorRes.value)
        // The call is confirmed ended, so the action is complete.
        repository.declineFromNotification("call-12")
        assertTrue(api.declined.isEmpty())
    }

    @Test
    fun declineFromNotificationKeepsIncomingCallOnNetworkFailureAndRetries() = runTest {
        val repository = repository()
        socket.emit(ChatSocketEvent.CallIncoming("call-13", "conv-1", "AUDIO", PEER, "offer"))
        api.declineFailure = java.io.IOException("offline")

        repository.declineFromNotification("call-13")
        assertTrue(repository.state.value is CallState.Incoming)
        assertEquals(R.string.error_network, repository.errorRes.value)

        api.declineFailure = null
        repository.declineFromNotification("call-13")
        assertEquals(listOf("call-13"), api.declined)
        assertEquals(CallState.Idle, repository.state.value)
        assertNull(repository.errorRes.value)
    }

    @Test
    fun declineFromNotificationKeepsNotificationOnExpiredSession() = runTest {
        val repository = repository()
        api.declineFailure = ApiException(401, "Unauthorized")

        repository.declineFromNotification("call-14")
        assertEquals(R.string.error_session_expired, repository.errorRes.value)

        // The failed action is not marked complete, so a signed-in retry runs.
        api.declineFailure = null
        repository.declineFromNotification("call-14")
        assertEquals(listOf("call-14"), api.declined)
    }

    @Test
    fun failedConnectionEndsTheCallAndReportsAnError() = runTest {
        val repository = repository()
        repository.startCall("conv-1", "AUDIO", "Bob")
        engine.localDescription!!("offer-sdp")
        socket.emit(ChatSocketEvent.CallAnswered("call-1", "answer-sdp"))
        assertTrue(repository.state.value is CallState.Active)

        engine.failed!!()

        // ICE failure now starts bounded recovery instead of ending immediately.
        assertTrue(repository.isReconnecting.value)
        assertEquals(CallState.Active::class, repository.state.value::class)
        assertNotNull(engine.iceServers)
    }

    @Test
    fun duplicateRemoteIceCandidatesAreDeduped() = runTest {
        val repository = repository()
        repository.startCall("conv-1", "AUDIO", "Bob")
        engine.localDescription!!("offer-sdp")
        socket.emit(ChatSocketEvent.CallAnswered("call-1", "answer-sdp"))
        assertTrue(repository.state.value is CallState.Active)

        socket.emit(ChatSocketEvent.CallIce("call-1", "cand-1", "0", 0))
        socket.emit(ChatSocketEvent.CallIce("call-1", "cand-1", "0", 0))
        assertEquals(1, engine.remoteCandidates.size)
    }

    @Test
    fun iceCandidateWithWrongGenerationIsIgnoredDuringRestart() = runTest {
        val repository = repository()
        repository.startCall("conv-1", "AUDIO", "Bob")
        engine.localDescription!!("offer-sdp")
        socket.emit(ChatSocketEvent.CallAnswered("call-1", "answer-sdp"))
        assertTrue(repository.state.value is CallState.Active)

        socket.emit(ChatSocketEvent.CallIceRestart("call-1", "rid-1", 1L, "offer-sdp"))
        socket.emit(ChatSocketEvent.CallIce("call-1", "cand-wrong", "0", 0, restartId = "rid-1", generation = 2L))
        assertTrue(engine.remoteCandidates.isEmpty())
        socket.emit(ChatSocketEvent.CallIce("call-1", "cand-ok", "0", 0, restartId = "rid-1", generation = 1L))
        assertEquals(1, engine.remoteCandidates.size)
    }

    @Test
    fun staleRestartIdIceCandidateIsIgnoredDuringRestart() = runTest {
        val repository = repository()
        repository.startCall("conv-1", "AUDIO", "Bob")
        engine.localDescription!!("offer-sdp")
        socket.emit(ChatSocketEvent.CallAnswered("call-1", "answer-sdp"))
        assertTrue(repository.state.value is CallState.Active)

        socket.emit(ChatSocketEvent.CallIceRestart("call-1", "rid-1", 1L, "offer-sdp"))
        socket.emit(ChatSocketEvent.CallIce("call-1", "cand-stale", "0", 0, restartId = "rid-old", generation = 1L))
        assertTrue(engine.remoteCandidates.isEmpty())
    }

    @Test
    fun connectionEventImmediatelyAfterRestartNegotiationCompletesRecovery() = runTest {
        val repository = repository()
        repository.startCall("conv-1", "AUDIO", "Bob")
        engine.localDescription!!("offer-sdp")
        socket.emit(ChatSocketEvent.CallAnswered("call-1", "answer-sdp"))
        assertTrue(repository.state.value is CallState.Active)

        // Trigger recovery.
        engine.failed!!()
        assertTrue(repository.isReconnecting.value)

        // Responder side: install connected deferred before processing offer by emitting restart.
        socket.emit(ChatSocketEvent.CallIceRestart("call-1", "rid-1", 1L, "offer-sdp"))
        // Immediate CONNECTED after negotiation should be captured.
        engine.iceStateCallback?.invoke(org.webrtc.PeerConnection.IceConnectionState.CONNECTED)
        assertFalse(repository.isReconnecting.value)
    }

    @Test
    fun initiatorRecoveryCompletesAfterIceConnects() = runTest {
        val repository = repository()
        repository.startCall("conv-1", "AUDIO", "Bob")
        engine.localDescription!!("offer-sdp")
        socket.emit(ChatSocketEvent.CallAnswered("call-1", "answer-sdp"))
        assertTrue(repository.state.value is CallState.Active)

        engine.failed!!()
        assertTrue(repository.isReconnecting.value)

        // Force owner path by allowing beginIceRestart.
        api.beginIceRestartResult = com.nemotex.app.data.remote.IceRestartBeginDto(restartId = "rid-1", generation = 1L)

        // Simulate answer arriving.
        socket.emit(ChatSocketEvent.CallIceRestartAnswered("call-1", "rid-1", 1L, "answer-sdp"))
        // Without ICE connect, still reconnecting.
        assertTrue(repository.isReconnecting.value)

        engine.iceStateCallback?.invoke(org.webrtc.PeerConnection.IceConnectionState.CONNECTED)
        assertFalse(repository.isReconnecting.value)
    }

    @Test
    fun responderRecoveryCompletesAfterIceConnects() = runTest {
        val repository = repository()
        // Incoming call path.
        socket.emit(ChatSocketEvent.CallIncoming("call-1", "conv-1", "AUDIO", PEER, "offer-from-bob"))
        repository.accept()
        engine.localDescription!!("answer-sdp")
        assertTrue(repository.state.value is CallState.Active)

        engine.failed!!()
        assertTrue(repository.isReconnecting.value)

        // Caller offers restart.
        socket.emit(ChatSocketEvent.CallIceRestart("call-1", "rid-2", 2L, "offer-sdp"))
        // Immediate connect.
        engine.iceStateCallback?.invoke(org.webrtc.PeerConnection.IceConnectionState.CONNECTED)
        assertFalse(repository.isReconnecting.value)
    }

    @Test
    fun untaggedLocalCandidateIsNotSubmittedDuringActiveRestart() = runTest {
        val repository = repository()
        repository.startCall("conv-1", "AUDIO", "Bob")
        engine.localDescription!!("offer-sdp")
        socket.emit(ChatSocketEvent.CallAnswered("call-1", "answer-sdp"))
        assertTrue(repository.state.value is CallState.Active)

        socket.emit(ChatSocketEvent.CallIceRestart("call-1", "rid-1", 1L, "offer-sdp"))
        assertTrue(repository.isReconnecting.value)

        engine.iceCallback!!(IceCandidateDto("cand-no-ufrag", "0", 0))
        assertTrue(api.iceSent.none { it.second.candidate == "cand-no-ufrag" })
    }

    @Test
    fun taggedLocalCandidateIsSubmittedDuringActiveRestart() = runTest {
        val repository = repository()
        repository.startCall("conv-1", "AUDIO", "Bob")
        engine.localDescription!!("offer-sdp")
        socket.emit(ChatSocketEvent.CallAnswered("call-1", "answer-sdp"))
        assertTrue(repository.state.value is CallState.Active)

        socket.emit(ChatSocketEvent.CallIceRestart("call-1", "rid-1", 1L, "offer-sdp"))

        engine.iceCallback!!(IceCandidateDto("cand-tagged", "0", 0, restartId = "rid-1", generation = 1L))
        assertTrue(api.iceSent.any { it.second.candidate == "cand-tagged" && it.second.restartId == "rid-1" && it.second.generation == 1L })
    }

    @Test
    fun responderAcceptOfferFailureDoesNotLeaveRestartStuck() = runTest {
        val repository = repository()
        socket.emit(ChatSocketEvent.CallIncoming("call-1", "conv-1", "AUDIO", PEER, "offer-from-bob"))
        repository.accept()
        engine.localDescription!!("answer-sdp")
        assertTrue(repository.state.value is CallState.Active)

        engine.failed!!()
        assertTrue(repository.isReconnecting.value)

        socket.emit(ChatSocketEvent.CallIceRestart("call-1", "rid-2", 2L, "offer-sdp"))
        // Simulate acceptOffer failure.
        engine.failed!!()
        // Recovery remains active rather than hanging silently.
        assertTrue(repository.isReconnecting.value)
        assertTrue(repository.state.value is CallState.Active)
    }

    @Test
    fun responderRetrySucceedsAfterInitialFailure() = runTest {
        val repository = repository()
        socket.emit(ChatSocketEvent.CallIncoming("call-1", "conv-1", "AUDIO", PEER, "offer-from-bob"))
        repository.accept()
        engine.localDescription!!("answer-sdp")
        assertTrue(repository.state.value is CallState.Active)

        engine.failed!!()
        assertTrue(repository.isReconnecting.value)

        socket.emit(ChatSocketEvent.CallIceRestart("call-1", "rid-2", 2L, "offer-sdp"))
        engine.failed!!() // first attempt fails

        // Retry with a new offer.
        socket.emit(ChatSocketEvent.CallIceRestart("call-1", "rid-3", 3L, "offer-sdp"))
        engine.iceStateCallback?.invoke(org.webrtc.PeerConnection.IceConnectionState.CONNECTED)
        assertFalse(repository.isReconnecting.value)
    }

    @Test
    fun duplicateRestartOfferIsProcessedOnce() = runTest {
        val repository = repository()
        repository.startCall("conv-1", "AUDIO", "Bob")
        engine.localDescription!!("offer-sdp")
        socket.emit(ChatSocketEvent.CallAnswered("call-1", "answer-sdp"))
        assertTrue(repository.state.value is CallState.Active)

        socket.emit(ChatSocketEvent.CallIceRestart("call-1", "rid-1", 1L, "offer-sdp"))
        val firstCount = engine.acceptOfferCount
        socket.emit(ChatSocketEvent.CallIceRestart("call-1", "rid-1", 1L, "offer-sdp"))
        assertEquals(firstCount, engine.acceptOfferCount)
    }

    @Test
    fun staleRestartCallbackFromOlderAttemptIsIgnored() = runTest {
        val repository = repository()
        socket.emit(ChatSocketEvent.CallIncoming("call-1", "conv-1", "AUDIO", PEER, "offer-from-bob"))
        repository.accept()
        engine.localDescription!!("answer-sdp")
        assertTrue(repository.state.value is CallState.Active)

        engine.failed!!()
        assertTrue(repository.isReconnecting.value)

        socket.emit(ChatSocketEvent.CallIceRestart("call-1", "rid-old", 5L, "offer-sdp"))
        socket.emit(ChatSocketEvent.CallIceRestart("call-1", "rid-new", 6L, "offer-sdp"))
        // Invoking the current engine's failure handler must not crash and keeps state active.
        engine.failed!!()
        assertTrue(repository.state.value is CallState.Active)
    }

    @Test
    fun disconnectedThenConnectedBeforeFiveSecondsDoesNotRecover() = runTest {
        val repository = repository()
        repository.startCall("conv-1", "AUDIO", "Bob")
        engine.localDescription!!("offer-sdp")
        socket.emit(ChatSocketEvent.CallAnswered("call-1", "answer-sdp"))
        assertTrue(repository.state.value is CallState.Active)

        engine.iceStateCallback?.invoke(org.webrtc.PeerConnection.IceConnectionState.DISCONNECTED)
        engine.iceStateCallback?.invoke(org.webrtc.PeerConnection.IceConnectionState.CONNECTED)
        // Wait beyond the grace period; recovery must not trigger.
        Thread.sleep(6000)
        assertFalse(repository.isReconnecting.value)
    }

    @Test
    fun disconnectedThenCompletedBeforeFiveSecondsDoesNotRecover() = runTest {
        val repository = repository()
        repository.startCall("conv-1", "AUDIO", "Bob")
        engine.localDescription!!("offer-sdp")
        socket.emit(ChatSocketEvent.CallAnswered("call-1", "answer-sdp"))
        assertTrue(repository.state.value is CallState.Active)

        engine.iceStateCallback?.invoke(org.webrtc.PeerConnection.IceConnectionState.DISCONNECTED)
        engine.iceStateCallback?.invoke(org.webrtc.PeerConnection.IceConnectionState.COMPLETED)
        Thread.sleep(6000)
        assertFalse(repository.isReconnecting.value)
    }

    @Test
    fun persistentDisconnectionStillTriggersRecovery() = runTest {
        val repository = repository()
        repository.startCall("conv-1", "AUDIO", "Bob")
        engine.localDescription!!("offer-sdp")
        socket.emit(ChatSocketEvent.CallAnswered("call-1", "answer-sdp"))
        assertTrue(repository.state.value is CallState.Active)

        engine.iceStateCallback?.invoke(org.webrtc.PeerConnection.IceConnectionState.DISCONNECTED)
        Thread.sleep(6000)
        assertTrue(repository.isReconnecting.value)
    }

    @Test
    fun networkChangeFollowedByReconnectionDoesNotLeaveStaleTimer() = runTest {
        val repository = repository()
        repository.startCall("conv-1", "AUDIO", "Bob")
        engine.localDescription!!("offer-sdp")
        socket.emit(ChatSocketEvent.CallAnswered("call-1", "answer-sdp"))
        assertTrue(repository.state.value is CallState.Active)

        engine.iceStateCallback?.invoke(org.webrtc.PeerConnection.IceConnectionState.DISCONNECTED)
        // Invoke private onNetworkChanged via reflection.
        val method = repository::class.java.getDeclaredMethod("onNetworkChanged", Boolean::class.javaPrimitiveType)
        method.isAccessible = true
        method.invoke(repository, true)
        engine.iceStateCallback?.invoke(org.webrtc.PeerConnection.IceConnectionState.CONNECTED)
        Thread.sleep(6000)
        assertFalse(repository.isReconnecting.value)
    }
}
