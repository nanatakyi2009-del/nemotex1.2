package com.nemotex.app

import android.content.Intent
import android.os.Bundle
import com.nemotex.app.data.auth.AuthState
import com.nemotex.app.data.auth.SessionProvider
import com.nemotex.app.data.call.CallRepository
import com.nemotex.app.data.call.CallState
import com.nemotex.app.data.realtime.ChatSocket
import com.nemotex.app.data.realtime.ChatSocketEvent
import com.nemotex.app.data.remote.AnswerCallRequest
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.CallApi
import com.nemotex.app.data.remote.CallCallerDto
import com.nemotex.app.data.remote.CallConfigDto
import com.nemotex.app.data.remote.CallDto
import com.nemotex.app.data.remote.CallIceRequest
import com.nemotex.app.data.remote.StartCallRequest
import com.nemotex.app.push.IncomingCallNotifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

private class MainViewModelApi : CallApi {
    var getResult: CallDto? = null
    val fetched = mutableListOf<String>()
    override suspend fun config(accessToken: String): CallConfigDto =
        CallConfigDto(enabled = true, iceServers = emptyList())
    override suspend fun get(accessToken: String, callId: String): CallDto {
        fetched += callId
        return getResult ?: throw ApiException(404, "none")
    }
    override suspend fun start(accessToken: String, request: StartCallRequest): CallDto =
        throw ApiException(500, "unused")
    override suspend fun answer(accessToken: String, callId: String, request: AnswerCallRequest): CallDto =
        throw ApiException(500, "unused")
    override suspend fun ice(accessToken: String, callId: String, request: CallIceRequest) = Unit
    override suspend fun decline(accessToken: String, callId: String) = Unit
    override suspend fun end(accessToken: String, callId: String) = Unit
}

private class MainViewModelSession : SessionProvider {
    override val state: StateFlow<AuthState> = MutableStateFlow(AuthState.SignedOut)
    override suspend fun <T> withToken(block: suspend (String) -> T): T = block("token")
    override suspend fun freshToken(): String = "token"
    override fun currentUserId(): String? = "me"
}

private class MainViewModelSocket : ChatSocket {
    private val _events = MutableSharedFlow<ChatSocketEvent>()
    override val events: SharedFlow<ChatSocketEvent> = _events.asSharedFlow()
    override fun start() = Unit
    override fun stop() = Unit
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MainViewModelTest {
    private val api = MainViewModelApi()

    @Before
    fun setMainDispatcher() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun resetMainDispatcher() {
        Dispatchers.resetMain()
    }

    private fun repository() = CallRepository(
        api = api,
        tokens = MainViewModelSession(),
        socket = MainViewModelSocket(),
        scope = CoroutineScope(Dispatchers.Unconfined),
        engineFactory = { throw IllegalStateException("unused") },
    )

    private fun ringingCall(callId: String) = CallDto(
        id = callId,
        conversationId = "conv-1",
        kind = "AUDIO",
        status = "RINGING",
        callerId = "peer",
        calleeId = "me",
        createdAt = java.time.Instant.now().toString(),
        sdpOffer = "offer-from-peer",
        caller = CallCallerDto("peer", "peer_user", "Peer"),
        ringingTimeoutMs = 40_000,
    )

    private fun acceptIntent(callId: String): Intent =
        Intent(RuntimeEnvironment.getApplication(), MainActivity::class.java).apply {
            action = IncomingCallNotifications.ACTION_ACCEPT_CALL
            putExtra(IncomingCallNotifications.EXTRA_CALL_ID, callId)
        }

    @Test
    fun coldStartAcceptIntentRecoversCallAndRequestsAutoAccept() = runTest {
        api.getResult = ringingCall("call-cold")
        val repository = repository()
        val viewModel = MainViewModel(repository)

        viewModel.handleCreateIntent(acceptIntent("call-cold"), savedInstanceState = null)

        val incoming = repository.state.value as CallState.Incoming
        assertEquals("call-cold", incoming.session.callId)
        assertEquals("call-cold", repository.autoAcceptCallId.value)
        assertEquals(listOf("call-cold"), api.fetched)
    }

    @Test
    fun existingActivityNewIntentRecoversCallAndRequestsAutoAccept() = runTest {
        api.getResult = ringingCall("call-existing")
        val repository = repository()
        val viewModel = MainViewModel(repository)

        viewModel.handleNewIntent(acceptIntent("call-existing"))

        val incoming = repository.state.value as CallState.Incoming
        assertEquals("call-existing", incoming.session.callId)
        assertEquals("call-existing", repository.autoAcceptCallId.value)
        assertEquals(listOf("call-existing"), api.fetched)
    }

    @Test
    fun recreatedActivityDoesNotReplayTheAcceptAction() = runTest {
        api.getResult = ringingCall("call-recreated")
        val repository = repository()
        val viewModel = MainViewModel(repository)

        viewModel.handleCreateIntent(acceptIntent("call-recreated"), Bundle())

        assertEquals(CallState.Idle, repository.state.value)
        assertNull(repository.autoAcceptCallId.value)
        assertEquals(emptyList<String>(), api.fetched)
    }

    @Test
    fun duplicateAcceptIntentDoesNotRecoverOrAcceptTwice() = runTest {
        api.getResult = ringingCall("call-dup")
        val repository = repository()
        val viewModel = MainViewModel(repository)

        viewModel.handleCreateIntent(acceptIntent("call-dup"), savedInstanceState = null)
        viewModel.handleNewIntent(acceptIntent("call-dup"))

        assertEquals(listOf("call-dup"), api.fetched)
        assertEquals("call-dup", repository.autoAcceptCallId.value)
    }
}
