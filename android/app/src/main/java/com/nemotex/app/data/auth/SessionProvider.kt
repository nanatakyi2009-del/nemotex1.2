package com.nemotex.app.data.auth

import kotlinx.coroutines.flow.StateFlow

/**
 * Read-only session access used by the messaging layer: authenticated HTTP
 * calls, a fresh access token for the WebSocket, and the signed-in user ID.
 */
interface SessionProvider {
    val state: StateFlow<AuthState>
    suspend fun <T> withToken(block: suspend (String) -> T): T
    suspend fun freshToken(): String?
    fun currentUserId(): String?

    /**
     * Returns the signed-in user id, even during a cold start while the
     * session is still loading. Defaults to [currentUserId].
     */
    suspend fun ensureUserId(): String? = currentUserId()
}
