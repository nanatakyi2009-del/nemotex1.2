package com.nemotex.app.push

import android.content.Context
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.nemotex.app.NemotexApplication
import com.nemotex.app.R
import com.nemotex.app.data.auth.SessionProvider
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.PushApi
import kotlinx.coroutines.delay

/** Saved push state for one install. It survives app restarts. */
data class PushRegistrationState(
    val registeredToken: String? = null,
    val registeredUserId: String? = null,
    val pendingToken: String? = null,
    val pendingUserId: String? = null,
)

interface PushTokenStore {
    fun read(): PushRegistrationState
    fun write(state: PushRegistrationState)
}

class SharedPreferencesPushTokenStore(context: Context) : PushTokenStore {
    private val prefs = context.applicationContext
        .getSharedPreferences("nemotex_push_registration", Context.MODE_PRIVATE)

    override fun read(): PushRegistrationState = PushRegistrationState(
        registeredToken = prefs.getString(KEY_REGISTERED_TOKEN, null),
        registeredUserId = prefs.getString(KEY_REGISTERED_USER_ID, null),
        pendingToken = prefs.getString(KEY_PENDING_TOKEN, null),
        pendingUserId = prefs.getString(KEY_PENDING_USER_ID, null),
    )

    override fun write(state: PushRegistrationState) {
        val editor = prefs.edit()
        editor.putOrRemove(KEY_REGISTERED_TOKEN, state.registeredToken)
        editor.putOrRemove(KEY_REGISTERED_USER_ID, state.registeredUserId)
        editor.putOrRemove(KEY_PENDING_TOKEN, state.pendingToken)
        editor.putOrRemove(KEY_PENDING_USER_ID, state.pendingUserId)
        editor.apply()
    }

    private fun android.content.SharedPreferences.Editor.putOrRemove(key: String, value: String?) {
        if (value == null) remove(key) else putString(key, value)
    }

    private companion object {
        const val KEY_REGISTERED_TOKEN = "registered_token"
        const val KEY_REGISTERED_USER_ID = "registered_user_id"
        const val KEY_PENDING_TOKEN = "pending_token"
        const val KEY_PENDING_USER_ID = "pending_user_id"
    }
}

/**
 * Registers this device's FCM token for the signed-in user and removes it
 * from the server before sign-out. The token and failed removals are stored
 * on disk so a restart does not lose them. Push is best effort and must never
 * block sign-in or sign-out.
 */
class PushRegistrar(
    private val pushApi: PushApi,
    private val session: SessionProvider,
    private val store: PushTokenStore,
    private val retryAttempts: Int = DEFAULT_RETRY_ATTEMPTS,
    private val retryDelayMs: Long = DEFAULT_RETRY_DELAY_MS,
) {
    /** Sends the token to the server for the current user. */
    suspend fun register(token: String) {
        val userId = session.currentUserId() ?: return
        if (token.isBlank()) return
        val ok = runCatching {
            session.withToken { access -> pushApi.register(access, token) }
        }.isSuccess
        if (!ok) return
        val current = store.read()
        if (current.pendingToken == token) {
            store.write(
                PushRegistrationState(registeredToken = token, registeredUserId = userId),
            )
            return
        }
        // Keep a failed removal only when it belongs to this same user and is
        // a different token. Another account's token cannot be removed here.
        val keepPending = current.pendingUserId == userId && current.pendingToken != null
        store.write(
            PushRegistrationState(
                registeredToken = token,
                registeredUserId = userId,
                pendingToken = if (keepPending) current.pendingToken else null,
                pendingUserId = if (keepPending) current.pendingUserId else null,
            ),
        )
    }

    /** Called when the app has a signed-in user and knows the current FCM token. */
    suspend fun reconcile(token: String) {
        val userId = session.currentUserId() ?: return
        val current = store.read()
        val pendingToken = current.pendingToken
        if (pendingToken != null) {
            when {
                current.pendingUserId != userId -> {
                    // Server logout already removed the old device's tokens.
                    store.write(current.copy(pendingToken = null, pendingUserId = null))
                }
                pendingToken == token -> {
                    store.write(current.copy(pendingToken = null, pendingUserId = null))
                }
                unregisterWithRetry(pendingToken) -> {
                    val latest = store.read()
                    if (latest.pendingToken == pendingToken) {
                        store.write(latest.copy(pendingToken = null, pendingUserId = null))
                    }
                }
            }
        }
        register(token)
    }

    /** Removes the stored token while the session is still valid. */
    suspend fun onSignOut() {
        val current = store.read()
        val token = current.registeredToken ?: current.pendingToken ?: return
        val storedUserId = current.registeredUserId ?: current.pendingUserId
        val sessionUserId = session.currentUserId()
        // Never remove a token that belongs to another account or device.
        if (storedUserId != null && sessionUserId != null && storedUserId != sessionUserId) {
            val base = if (current.registeredToken == token) {
                current.copy(registeredToken = null, registeredUserId = null)
            } else {
                current
            }
            store.write(
                base.copy(
                    pendingToken = if (base.pendingToken == token) null else base.pendingToken,
                    pendingUserId = if (base.pendingToken == token) null else base.pendingUserId,
                ),
            )
            return
        }
        val userId = storedUserId ?: sessionUserId
        val removed = unregisterWithRetry(token)
        val latest = store.read()
        val base = if (latest.registeredToken == token) {
            latest.copy(registeredToken = null, registeredUserId = null)
        } else {
            latest
        }
        if (removed) {
            val pendingWasToken = base.pendingToken == token
            store.write(
                base.copy(
                    pendingToken = if (pendingWasToken) null else base.pendingToken,
                    pendingUserId = if (pendingWasToken) null else base.pendingUserId,
                ),
            )
        } else {
            // Keep it for a safe retry on a later sign-in or start.
            store.write(base.copy(pendingToken = token, pendingUserId = userId))
        }
    }

    private suspend fun unregisterWithRetry(token: String): Boolean {
        val attempts = retryAttempts.coerceAtLeast(1)
        repeat(attempts) { attempt ->
            val result = runCatching {
                session.withToken { access -> pushApi.unregister(access, token) }
            }
            if (result.isSuccess) return true
            if (!isRetryable(result.exceptionOrNull())) return false
            if (attempt < attempts - 1 && retryDelayMs > 0) delay(retryDelayMs)
        }
        return false
    }

    private fun isRetryable(error: Throwable?): Boolean {
        if (error is ApiException && error.statusCode in NON_RETRYABLE_STATUS) return false
        return true
    }

    private companion object {
        const val DEFAULT_RETRY_ATTEMPTS = 3
        const val DEFAULT_RETRY_DELAY_MS = 500L
        val NON_RETRYABLE_STATUS = setOf(400, 401, 403, 404)
    }
}

/**
 * Receives FCM messages and token refreshes. It is declared in the manifest
 * and stays idle when Firebase is not configured.
 */
class NemotexMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        val app = application as? NemotexApplication ?: return
        app.container.onPushTokenRefreshed(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val type = message.data["type"]
        if (type == "call.incoming") {
            val callId = message.data["callId"] ?: return
            val conversationId = message.data["conversationId"]
            val kind = message.data["kind"] ?: "AUDIO"
            val callerName = message.data["callerDisplayName"]
                ?: message.notification?.title
                ?: getString(R.string.app_name)
            IncomingCallNotifications.show(this, callId, conversationId, kind, callerName)
            return
        }
        if (type != null && type != "message.new") return
        val conversationId = NotificationTap.validConversationId(message.data["conversationId"])
        if (ConversationVisibility.isVisible(conversationId)) return
        val title = message.notification?.title ?: getString(R.string.app_name)
        val body = message.notification?.body ?: message.data["preview"].orEmpty()
        FirebasePush.showMessage(this, title, body, conversationId)
    }
}
