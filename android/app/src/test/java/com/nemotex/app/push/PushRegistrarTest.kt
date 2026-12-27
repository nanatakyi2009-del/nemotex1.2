package com.nemotex.app.push

import com.nemotex.app.data.auth.AuthState
import com.nemotex.app.data.auth.SessionProvider
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.PushApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private class RecordingPushApi : PushApi {
    val registered = mutableListOf<String>()
    val unregistered = mutableListOf<String>()
    var registerError: Exception? = null
    var unregisterError: Exception? = null
    var unregisterFailuresRemaining = 0

    override suspend fun register(accessToken: String, token: String) {
        registerError?.let { throw it }
        registered += token
    }

    override suspend fun unregister(accessToken: String, token: String) {
        if (unregisterFailuresRemaining > 0) {
            unregisterFailuresRemaining -= 1
            throw ApiException(500, "Server error")
        }
        unregisterError?.let { throw it }
        unregistered += token
    }
}

private class FakeSession : SessionProvider {
    override val state: StateFlow<AuthState> = MutableStateFlow(AuthState.SignedOut)
    var accessToken: String? = "access-1"
    var userId: String? = "user-1"

    override suspend fun <T> withToken(block: suspend (String) -> T): T {
        val token = accessToken ?: throw ApiException(401, "Not signed in")
        return block(token)
    }

    override suspend fun freshToken(): String? = accessToken
    override fun currentUserId(): String? = userId
}

private class MemoryPushTokenStore(
    private var state: PushRegistrationState = PushRegistrationState(),
) : PushTokenStore {
    override fun read(): PushRegistrationState = state
    override fun write(state: PushRegistrationState) {
        this.state = state
    }
}

class PushRegistrarTest {
    private val api = RecordingPushApi()
    private val session = FakeSession()
    private val store = MemoryPushTokenStore()
    private val registrar = PushRegistrar(api, session, store, retryDelayMs = 0)

    @Test
    fun registerPersistsTokenAndSignOutUnregistersItOnce() = runTest {
        registrar.register("fcm-token-1")

        assertEquals(listOf("fcm-token-1"), api.registered)
        assertEquals("fcm-token-1", store.read().registeredToken)
        assertEquals("user-1", store.read().registeredUserId)
        assertEquals(emptyList<String>(), api.unregistered)

        registrar.onSignOut()
        assertEquals(listOf("fcm-token-1"), api.unregistered)
        assertNull(store.read().registeredToken)
        assertNull(store.read().pendingToken)

        // A second sign-out has nothing left to remove.
        registrar.onSignOut()
        assertEquals(listOf("fcm-token-1"), api.unregistered)
    }

    @Test
    fun signOutAfterRestartStillUnregistersPersistedToken() = runTest {
        registrar.register("fcm-token-1")
        val restarted = PushRegistrar(api, session, store, retryDelayMs = 0)

        restarted.onSignOut()

        assertEquals(listOf("fcm-token-1"), api.unregistered)
        assertNull(store.read().registeredToken)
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
        assertNull(store.read().registeredToken)
    }

    @Test
    fun failedUnregisterRetriesThenSucceedsOnSignOut() = runTest {
        registrar.register("fcm-token-1")
        api.unregisterFailuresRemaining = 2

        registrar.onSignOut()

        assertEquals(listOf("fcm-token-1"), api.unregistered)
        assertNull(store.read().registeredToken)
        assertNull(store.read().pendingToken)
    }

    @Test
    fun failedUnregisterIsKeptForLaterReconcile() = runTest {
        registrar.register("fcm-token-1")
        api.unregisterError = ApiException(500, "Server error")

        registrar.onSignOut()

        assertNull(store.read().registeredToken)
        assertEquals("fcm-token-1", store.read().pendingToken)
        assertEquals("user-1", store.read().pendingUserId)

        api.unregisterError = null
        registrar.reconcile("fcm-token-2")

        assertEquals(listOf("fcm-token-1"), api.unregistered)
        assertNull(store.read().pendingToken)
        assertEquals("fcm-token-2", store.read().registeredToken)
    }

    @Test
    fun sameTokenOnNextSignInClearsPendingWithoutUnregister() = runTest {
        store.write(
            PushRegistrationState(pendingToken = "fcm-token-1", pendingUserId = "user-1"),
        )

        registrar.reconcile("fcm-token-1")

        assertEquals(emptyList<String>(), api.unregistered)
        assertEquals(listOf("fcm-token-1"), api.registered)
        assertNull(store.read().pendingToken)
        assertEquals("fcm-token-1", store.read().registeredToken)
    }

    @Test
    fun pendingTokenForAnotherAccountIsDroppedOnNewSignIn() = runTest {
        store.write(
            PushRegistrationState(pendingToken = "old-token", pendingUserId = "user-1"),
        )
        session.userId = "user-2"

        registrar.reconcile("new-token")

        assertEquals(emptyList<String>(), api.unregistered)
        assertEquals(listOf("new-token"), api.registered)
        assertNull(store.read().pendingToken)
        assertEquals("user-2", store.read().registeredUserId)
    }

    @Test
    fun rotatedTokenReplacesStoredTokenAndReconcileRemovesOldPendingToken() = runTest {
        registrar.register("fcm-token-1")
        store.write(
            store.read().copy(pendingToken = "fcm-token-old", pendingUserId = "user-1"),
        )

        registrar.reconcile("fcm-token-2")

        assertEquals(listOf("fcm-token-old"), api.unregistered)
        assertEquals(listOf("fcm-token-1", "fcm-token-2"), api.registered)
        assertEquals("fcm-token-2", store.read().registeredToken)
        assertNull(store.read().pendingToken)
    }

    @Test
    fun unauthorizedUnregisterIsNotRetried() = runTest {
        registrar.register("fcm-token-1")
        api.unregisterError = ApiException(401, "Session ended")

        registrar.onSignOut()

        // One attempt only: the session cannot be used to remove the token.
        assertEquals(emptyList<String>(), api.unregistered)
        assertEquals("fcm-token-1", store.read().pendingToken)
    }

    @Test
    fun failedUnregisterLeavesPendingRetryInsteadOfActiveRegistration() = runTest {
        registrar.register("fcm-token-1")
        api.unregisterError = ApiException(500, "Server error")

        registrar.onSignOut()

        // The local install is no longer marked registered, so it cannot keep
        // using the stale token; the pending entry drives a later retry.
        assertNull(store.read().registeredToken)
        assertEquals("fcm-token-1", store.read().pendingToken)
        assertEquals("user-1", store.read().pendingUserId)

        api.unregisterError = null
        registrar.reconcile("fcm-token-2")
        assertEquals(listOf("fcm-token-1"), api.unregistered)
        assertNull(store.read().pendingToken)
        assertEquals("fcm-token-2", store.read().registeredToken)
    }

    @Test
    fun signOutDoesNotUnregisterAnotherAccountsToken() = runTest {
        store.write(
            PushRegistrationState(registeredToken = "other-token", registeredUserId = "user-2"),
        )
        session.userId = "user-1"

        registrar.onSignOut()

        assertEquals(emptyList<String>(), api.unregistered)
        assertNull(store.read().registeredToken)
        assertNull(store.read().pendingToken)
    }
}
