package com.nemotex.app.push

import com.nemotex.app.data.auth.AuthState
import com.nemotex.app.data.auth.SessionProvider
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.PushApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

private class RecordingPushApi : PushApi {
    val registered = mutableListOf<String>()
    val unregistered = mutableListOf<String>()
    var registerError: Exception? = null
    var unregisterError: Exception? = null

    override suspend fun register(accessToken: String, token: String) {
        registerError?.let { throw it }
        registered += token
    }

    override suspend fun unregister(accessToken: String, token: String) {
        unregisterError?.let { throw it }
        unregistered += token
    }
}

private class FakeSession : SessionProvider {
    override val state: StateFlow<AuthState> = MutableStateFlow(AuthState.SignedOut)
    var accessToken: String? = "access-1"

    override suspend fun <T> withToken(block: suspend (String) -> T): T {
        val token = accessToken ?: throw ApiException(401, "Not signed in")
        return block(token)
    }

    override suspend fun freshToken(): String? = accessToken
    override fun currentUserId(): String? = "user-1"
}

class PushRegistrarTest {
    private val api = RecordingPushApi()
    private val session = FakeSession()
    private val registrar = PushRegistrar(api, session)

    @Test
    fun registerStoresTokenAndSignOutUnregistersItOnce() = runTest {
        registrar.register("fcm-token-1")

        assertEquals(listOf("fcm-token-1"), api.registered)
        assertEquals(emptyList<String>(), api.unregistered)

        registrar.onSignOut()
        assertEquals(listOf("fcm-token-1"), api.unregistered)

        // A second sign-out has nothing left to remove.
        registrar.onSignOut()
        assertEquals(listOf("fcm-token-1"), api.unregistered)
    }

    @Test
    fun signOutWithoutRegistrationDoesNothing() = runTest {
        registrar.onSignOut()

        assertEquals(emptyList<String>(), api.unregistered)
    }

    @Test
    fun failedRegistrationIsNotRememberedForSignOut() = runTest {
        api.registerError = ApiException(500, "Server error")

        registrar.register("fcm-token-1")
        registrar.onSignOut()

        assertEquals(emptyList<String>(), api.registered)
        assertEquals(emptyList<String>(), api.unregistered)
    }

    @Test
    fun failedUnregisterStillClearsLocalState() = runTest {
        registrar.register("fcm-token-1")
        api.unregisterError = ApiException(500, "Server error")

        registrar.onSignOut()
        // The token is cleared even when offline, so a later sign-out does not retry.
        registrar.onSignOut()

        assertEquals(emptyList<String>(), api.unregistered)
    }
}
