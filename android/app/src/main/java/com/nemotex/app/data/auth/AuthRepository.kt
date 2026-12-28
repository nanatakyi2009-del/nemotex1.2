package com.nemotex.app.data.auth

import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.AuthApi
import com.nemotex.app.data.remote.AuthResultDto
import com.nemotex.app.data.remote.AvatarConfigDto
import com.nemotex.app.data.remote.ContactDto
import com.nemotex.app.data.remote.DeviceDto
import com.nemotex.app.data.remote.DeviceViewDto
import com.nemotex.app.data.remote.LoginRequest
import com.nemotex.app.data.remote.NotificationSettingsDto
import com.nemotex.app.data.remote.PetConfigDto
import com.nemotex.app.data.remote.PublicUserDto
import com.nemotex.app.data.remote.RegisterRequest
import com.nemotex.app.data.remote.StoredSession
import com.nemotex.app.data.remote.UpdateCustomizationRequest
import com.nemotex.app.data.remote.UpdateMeRequest
import com.nemotex.app.data.remote.UpdateNotificationSettingsRequest
import com.nemotex.app.data.remote.UserSearchDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant

sealed interface AuthState {
    data object Loading : AuthState
    data object SignedOut : AuthState
    data class SignedIn(val user: PublicUserDto) : AuthState
}

/**
 * Owns the signed-in session. Access tokens are short lived; when a request
 * gets 401 the repository rotates the refresh token once (serialised with a
 * mutex) and retries. If rotation fails, the local session is cleared.
 */
class AuthRepository(
    private val api: AuthApi,
    private val tokenStore: TokenStore,
    private val deviceName: String,
) : SessionProvider {
    private val _state = MutableStateFlow<AuthState>(AuthState.Loading)
    override val state: StateFlow<AuthState> = _state.asStateFlow()
    private val refreshMutex = Mutex()
    private var beforeLogout: (suspend () -> Unit)? = null

    /** Sets work that runs while the session is still valid, just before sign-out. */
    fun setBeforeLogout(block: suspend () -> Unit) {
        beforeLogout = block
    }

    /** Called once on app start. Restores a saved session or reports SignedOut. */
    suspend fun restoreSession() {
        val stored = tokenStore.load()
        if (stored == null) {
            _state.value = AuthState.SignedOut
            return
        }
        try {
            _state.value = AuthState.SignedIn(authorizedCall { token -> api.me(token) })
        } catch (_: Exception) {
            tokenStore.clear()
            _state.value = AuthState.SignedOut
        }
    }

    suspend fun register(
        email: String,
        username: String,
        password: String,
        displayName: String,
        phone: String? = null,
    ) {
        val result = api.register(
            RegisterRequest(
                email = email.trim().lowercase(),
                username = username.trim().lowercase(),
                password = password,
                displayName = displayName.trim(),
                phone = phone?.trim()?.ifEmpty { null },
                device = DeviceDto(name = deviceName.take(80), platform = "ANDROID"),
            ),
        )
        accept(result)
    }

    suspend fun login(identifier: String, password: String) {
        val result = api.login(
            LoginRequest(
                identifier = identifier.trim().lowercase(),
                password = password,
                device = DeviceDto(name = deviceName.take(80), platform = "ANDROID"),
            ),
        )
        accept(result)
    }

    suspend fun logout() {
        try {
            // For example, remove this device's push token from the server.
            runCatching { beforeLogout?.invoke() }
            authorizedCall { token -> api.logout(token) }
        } catch (_: Exception) {
            // Sign-out must work offline. The local session is cleared below.
        } finally {
            tokenStore.clear()
            _state.value = AuthState.SignedOut
        }
    }

    suspend fun currentUser(): PublicUserDto = authorizedCall { token -> api.me(token) }

    /** Updates the display name and bio and refreshes the signed-in user. */
    suspend fun updateProfile(displayName: String, bio: String): PublicUserDto {
        val updated = authorizedCall { token ->
            api.updateMe(
                token,
                UpdateMeRequest(
                    displayName = displayName.trim(),
                    bio = bio.trim().ifEmpty { null },
                ),
            )
        }
        _state.value = AuthState.SignedIn(updated)
        return updated
    }

    /** Sets the phone number for SMS verification fallback. Null or blank clears it. */
    suspend fun updatePhone(phone: String?): PublicUserDto {
        val updated = authorizedCall { token ->
            api.updatePhone(token, phone?.trim()?.ifEmpty { null })
        }
        _state.value = AuthState.SignedIn(updated)
        return updated
    }

    /** Saves the avatar and pet studio choices and refreshes the signed-in user. */
    suspend fun updateCustomization(avatarConfig: AvatarConfigDto, pet: PetConfigDto?): PublicUserDto {
        val updated = authorizedCall { token ->
            api.updateCustomization(token, UpdateCustomizationRequest(avatarConfig, pet))
        }
        _state.value = AuthState.SignedIn(updated)
        return updated
    }

    suspend fun listDevices(): List<DeviceViewDto> = authorizedCall { token -> api.devices(token) }

    suspend fun revokeDevice(deviceId: String) {
        authorizedCall { token -> api.revokeDevice(token, deviceId) }
    }

    /** Sends a fresh email verification code to the signed-in user. */
    suspend fun requestEmailVerification() {
        authorizedCall { token -> api.requestEmailVerification(token, "EMAIL") }
    }

    /** Sends a fresh verification code to the signed-in user's phone by SMS. */
    suspend fun requestEmailVerificationBySms() {
        authorizedCall { token -> api.requestEmailVerification(token, "SMS") }
    }

    /** Confirms the email address and refreshes the signed-in user. */
    suspend fun verifyEmail(code: String): PublicUserDto {
        val updated = authorizedCall { token -> api.verifyEmail(token, code.trim()) }
        _state.value = AuthState.SignedIn(updated)
        return updated
    }

    /** Requests a password reset code. The server always accepts the request. */
    suspend fun forgotPassword(email: String) {
        api.forgotPassword(email.trim().lowercase())
    }

    suspend fun resetPassword(email: String, code: String, newPassword: String) {
        api.resetPassword(email.trim().lowercase(), code.trim(), newPassword)
    }

    /** Finds users by part of their username. Results never include email. */
    suspend fun searchUsers(query: String): List<UserSearchDto> =
        authorizedCall { token -> api.searchUsers(token, query.trim().lowercase()) }

    suspend fun listContacts(): List<ContactDto> = authorizedCall { token -> api.contacts(token) }

    suspend fun addContact(username: String): ContactDto =
        authorizedCall { token -> api.addContact(token, username.trim().lowercase()) }

    suspend fun removeContact(userId: String) {
        authorizedCall { token -> api.removeContact(token, userId) }
    }

    suspend fun notificationSettings(): NotificationSettingsDto =
        authorizedCall { token -> api.notificationSettings(token) }

    /** Pass only the fields to change; null fields keep their current value. */
    suspend fun updateNotificationSettings(
        pushEnabled: Boolean? = null,
        previewEnabled: Boolean? = null,
        stealthEnabled: Boolean? = null,
    ): NotificationSettingsDto =
        authorizedCall { token ->
            api.updateNotificationSettings(
                token,
                UpdateNotificationSettingsRequest(pushEnabled, previewEnabled, stealthEnabled),
            )
        }

    private fun accept(result: AuthResultDto) {
        val tokens = result.tokens
        tokenStore.save(
            StoredSession(
                accessToken = tokens.accessToken,
                accessTokenExpiresAt = tokens.accessTokenExpiresAt,
                refreshToken = tokens.refreshToken,
                refreshTokenExpiresAt = tokens.refreshTokenExpiresAt,
            ),
        )
        _state.value = AuthState.SignedIn(result.user)
    }

    override fun currentUserId(): String? =
        (_state.value as? AuthState.SignedIn)?.user?.id

    override suspend fun ensureUserId(): String? {
        currentUserId()?.let { return it }
        // A notification action can run before restoreSession finishes. The
        // stored token is enough to learn the signed-in user id.
        return runCatching { currentUser().id }.getOrNull()
    }

    override suspend fun <T> withToken(block: suspend (String) -> T): T = authorizedCall(block)

    /**
     * Returns an access token for the WebSocket. Refreshes it first when it is
     * near expiry or its expiry time cannot be read.
     */
    override suspend fun freshToken(): String? {
        val session = tokenStore.load() ?: return null
        val expiresAt = runCatching { Instant.parse(session.accessTokenExpiresAt) }.getOrNull()
        if (expiresAt != null && expiresAt.isAfter(Instant.now().plusSeconds(TOKEN_REFRESH_MARGIN_SECONDS))) {
            return session.accessToken
        }
        return try {
            refreshSession(session)?.accessToken
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun <T> authorizedCall(block: suspend (String) -> T): T {
        val session = tokenStore.load() ?: throw ApiException(401, "Not signed in")
        return try {
            block(session.accessToken)
        } catch (error: ApiException) {
            if (error.statusCode != 401) throw error
            val refreshed = refreshSession(session) ?: throw error
            block(refreshed.accessToken)
        }
    }

    private suspend fun refreshSession(failed: StoredSession): StoredSession? {
        return refreshMutex.withLock {
            val current = tokenStore.load()
            if (current != null && current.accessToken != failed.accessToken) {
                // Another call already rotated the token while this one waited.
                return@withLock current
            }
            val tokens = try {
                api.refresh(failed.refreshToken)
            } catch (error: ApiException) {
                if (error.statusCode == 401) {
                    tokenStore.clear()
                    _state.value = AuthState.SignedOut
                    null
                } else {
                    throw error
                }
            } ?: return@withLock null
            val next = StoredSession(
                accessToken = tokens.accessToken,
                accessTokenExpiresAt = tokens.accessTokenExpiresAt,
                refreshToken = tokens.refreshToken,
                refreshTokenExpiresAt = tokens.refreshTokenExpiresAt,
            )
            tokenStore.save(next)
            next
        }
    }

    private companion object {
        const val TOKEN_REFRESH_MARGIN_SECONDS = 60L
    }
}
