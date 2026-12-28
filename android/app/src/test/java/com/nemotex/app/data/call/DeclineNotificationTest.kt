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
import com.nemotex.app.data.remote.CallConfigDto
import com.nemotex.app.data.remote.CallDto
import com.nemotex.app.data.remote.CallIceRequest
import com.nemotex.app.data.remote.PublicUserDto
import com.nemotex.app.data.remote.PushApi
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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

private class DeclineNotificationApi : CallApi {
    var failure: Exception? = null
    val declined = mutableListOf<String>()
    override suspend fun config(accessToken: String): CallConfigDto =
        CallConfigDto(enabled = true, iceServers = emptyList())
    override suspend fun get(accessToken: String, callId: String): CallDto = throw ApiException(404, "none")
    override suspend fun start(accessToken: String, request: StartCallRequest): CallDto =
        throw ApiException(500, "unused")
    override suspend fun answer(accessToken: String, callId: String, request: AnswerCallRequest): CallDto =
        throw ApiException(500, "unused")
    override suspend fun ice(accessToken: String, callId: String, request: CallIceRequest) = Unit
    override suspend fun decline(accessToken: String, callId: String) {
        failure?.let { throw it }
        declined += callId
    }
    override suspend fun end(accessToken: String, callId: String) = Unit
}

private class DeclineNotificationSession : SessionProvider {
    override val state: StateFlow<AuthState> = MutableStateFlow(AuthState.SignedOut)
    override suspend fun <T> withToken(block: suspend (String) -> T): T = block("token")
    override suspend fun freshToken(): String = "token"
    override fun currentUserId(): String? = "me"
}

private class DeclineNotificationSocket : ChatSocket {
    private val _events = MutableSharedFlow<ChatSocketEvent>()
    override val events: SharedFlow<ChatSocketEvent> = _events.asSharedFlow()
    override fun start() = Unit
    override fun stop() = Unit
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeclineNotificationTest {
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

    @Test
    fun notificationSurvivesNetworkFailureAndClearsAfterConfirmedDecline() = runTest {
        val api = DeclineNotificationApi()
        val repository = CallRepository(
            api = api,
            tokens = DeclineNotificationSession(),
            socket = DeclineNotificationSocket(),
            scope = CoroutineScope(Dispatchers.Unconfined),
            engineFactory = { throw IllegalStateException("unused") },
            appContext = context,
        )
        val callId = "call-network"
        showCallNotification(callId)
        assertTrue(hasCallNotification(callId))

        api.failure = java.io.IOException("offline")
        repository.declineFromNotification(callId)
        assertEquals(R.string.error_network, repository.errorRes.value)
        assertTrue("Notification must stay after a network failure", hasCallNotification(callId))

        api.failure = null
        repository.declineFromNotification(callId)
        assertEquals(listOf(callId), api.declined)
        assertFalse("Notification clears after a confirmed decline", hasCallNotification(callId))
    }

    @Test
    fun notificationSurvivesExpiredSessionAndClearsWhenCallNoLongerActive() = runTest {
        val api = DeclineNotificationApi()
        val repository = CallRepository(
            api = api,
            tokens = DeclineNotificationSession(),
            socket = DeclineNotificationSocket(),
            scope = CoroutineScope(Dispatchers.Unconfined),
            engineFactory = { throw IllegalStateException("unused") },
            appContext = context,
        )
        val callId = "call-expired"
        showCallNotification(callId)

        api.failure = ApiException(401, "Unauthorized")
        repository.declineFromNotification(callId)
        assertEquals(R.string.error_session_expired, repository.errorRes.value)
        assertTrue(hasCallNotification(callId))

        api.failure = ApiException(409, "Call is not ringing")
        repository.declineFromNotification(callId)
        assertFalse("Notification clears when the server says the call ended", hasCallNotification(callId))
    }
}
