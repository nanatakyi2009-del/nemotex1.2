package com.nemotex.app.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.nemotex.app.NemotexApplication
import com.nemotex.app.data.auth.SessionProvider
import com.nemotex.app.data.remote.PushApi

/**
 * Registers this device's FCM token for the signed-in user and removes it
 * from the server before sign-out. Failures are ignored: push is best effort
 * and must never block sign-in or sign-out.
 */
class PushRegistrar(
    private val pushApi: PushApi,
    private val session: SessionProvider,
) {
    private var registeredToken: String? = null

    /** Sends the token to the server for the current user. */
    suspend fun register(token: String) {
        val ok = runCatching {
            session.withToken { access -> pushApi.register(access, token) }
        }.isSuccess
        if (ok) registeredToken = token
    }

    /** Removes the last registered token while the session is still valid. */
    suspend fun onSignOut() {
        val token = registeredToken ?: return
        runCatching {
            session.withToken { access -> pushApi.unregister(access, token) }
        }
        // Clear it even when the server call fails, for example when offline.
        registeredToken = null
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
        val title = message.notification?.title ?: getString(com.nemotex.app.R.string.app_name)
        val body = message.notification?.body ?: message.data["preview"].orEmpty()
        val conversationId = message.data["conversationId"]
        FirebasePush.showMessage(this, title, body, conversationId)
    }
}
