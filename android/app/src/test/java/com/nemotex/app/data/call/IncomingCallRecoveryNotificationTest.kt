package com.nemotex.app.data.call

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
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
import com.nemotex.app.data.remote.StartCallRequest
import com.nemotex.app.push.FirebasePush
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

private class RecoveryApi : CallApi {
    var getFailure: Exception? = null
    var getResult: CallDto? = null
    override suspend fun config(accessToken: String): CallConfigDto =
        CallConfigDto(enabled = true, iceServers = emptyList())
    override suspend fun get(accessToken: String, callId: String): CallDto {
        getFailure?.let { throw it }
        return getResult ?: throw ApiException(404, "Call not found")
    }
    override suspend fun start(accessToken: String, request: StartCallRequest): CallDto =
        throw ApiException(500, "unused")
    override suspend fun answer(accessToken: String, callId: String, request: AnswerCallRequest): CallDto =
        throw ApiException(500, "unused")
    override suspend fun ice(accessToken: String, callId: String, request: CallIceRequest) = Unit
    override suspend fun decline(accessToken: String, callId: String) = Unit
    override suspend fun end(accessToken: String, callId: String) = Unit
}

private class RecoverySession : SessionProvider {
    override val state: StateFlow<AuthState> = MutableStateFlow(AuthState.SignedOut)
    override suspend fun <T> withToken(block: suspend (String) -> T): T = block("token")
    override suspend fun freshToken(): String = "token"
    override fun currentUserId(): String? = "me"
}

private class RecoverySocket : ChatSocket {
    private val _events = MutableSharedFlow<ChatSocketEvent>()
    override val events: SharedFlow<ChatSocketEvent> = _events.asSharedFlow()
    override fun start() = Unit
    override fun stop() = Unit
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IncomingCallRecoveryNotificationTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    private fun showCallNotification(callId: String) {
        FirebasePush.createChannels(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        val notification = Notification.Builder(context, FirebasePush.INCOMING_CALL_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_nemotex)
            .setContentTitle("Ada")
            .setContentText("Incoming voice call")
            .build()
        manager.notify(callId.hashCode(), notification)
    }

    private fun hasCallNotification(callId: String): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return manager.activeNotifications.any { it.id == callId.hashCode() }
    }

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

    private fun repository(api: RecoveryApi) = CallRepository(
        api = api,
        tokens = RecoverySession(),
        socket = RecoverySocket(),
        scope = CoroutineScope(Dispatchers.Unconfined),
        engineFactory = { throw IllegalStateException("unused") },
        appContext = context,
    )

    @Test
    fun networkFailureKeepsNotificationAndAllowsRetry() = runTest {
        val api = RecoveryApi()
        val repository = repository(api)
        val callId = "call-recover-network"
        showCallNotification(callId)
        api.getFailure = java.io.IOException("offline")

        repository.acceptFromNotification(callId)

        assertEquals(CallState.Idle, repository.state.value)
        assertEquals(R.string.error_network, repository.errorRes.value)
        assertTrue("Notification must stay after a network failure", hasCallNotification(callId))

        // Connectivity returns: the same Accept action can be retried.
        api.getFailure = null
        api.getResult = ringingCall(callId)
        repository.acceptFromNotification(callId)

        val incoming = repository.state.value as CallState.Incoming
        assertEquals(callId, incoming.session.callId)
        assertEquals(callId, repository.autoAcceptCallId.value)
        assertNull(repository.errorRes.value)
        assertTrue("Recovery success does not cancel the notification before accept", hasCallNotification(callId))
    }

    @Test
    fun timeoutAndServerErrorKeepNotification() = runTest {
        val failures = listOf(
            java.net.SocketTimeoutException("timeout"),
            ApiException(500, "Server error"),
        )
        failures.forEachIndexed { index, failure ->
            val api = RecoveryApi()
            val repository = repository(api)
            val callId = "call-recover-transient-$index"
            showCallNotification(callId)
            api.getFailure = failure

            repository.acceptFromNotification(callId)

            assertEquals(CallState.Idle, repository.state.value)
            val expected = if (failure is ApiException) R.string.error_call_failed else R.string.error_network
            assertEquals(expected, repository.errorRes.value)
            assertTrue("Notification must stay after a transient failure", hasCallNotification(callId))
        }
    }

    @Test
    fun expiredSessionKeepsNotificationAndAllowsRetry() = runTest {
        val api = RecoveryApi()
        val repository = repository(api)
        val callId = "call-recover-401"
        showCallNotification(callId)
        api.getFailure = ApiException(401, "Unauthorized")

        repository.acceptFromNotification(callId)

        assertEquals(CallState.Idle, repository.state.value)
        assertEquals(R.string.error_session_expired, repository.errorRes.value)
        assertTrue("Notification must stay after an expired session", hasCallNotification(callId))

        // The user signs in again and retries Accept.
        api.getFailure = null
        api.getResult = ringingCall(callId)
        repository.acceptFromNotification(callId)

        assertEquals(callId, (repository.state.value as CallState.Incoming).session.callId)
        assertEquals(callId, repository.autoAcceptCallId.value)
        assertNull(repository.errorRes.value)
    }

    @Test
    fun terminalResponsesCancelNotification() = runTest {
        for (status in listOf(403, 404, 409)) {
            val api = RecoveryApi()
            val repository = repository(api)
            val callId = "call-recover-terminal-$status"
            showCallNotification(callId)
            api.getFailure = ApiException(status, "Terminal")

            repository.acceptFromNotification(callId)

            assertEquals(CallState.Idle, repository.state.value)
            assertEquals(R.string.error_call_unavailable, repository.errorRes.value)
            assertNull(repository.autoAcceptCallId.value)
            assertFalse(
                "Notification clears when the server says the call is gone ($status)",
                hasCallNotification(callId),
            )
        }
    }
}
