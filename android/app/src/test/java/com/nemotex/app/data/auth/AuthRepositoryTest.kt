package com.nemotex.app.data.auth

import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.AuthApi
import com.nemotex.app.data.remote.AuthResultDto
import com.nemotex.app.data.remote.AvatarConfigDto
import com.nemotex.app.data.remote.ContactDto
import com.nemotex.app.data.remote.DeviceViewDto
import com.nemotex.app.data.remote.LoginRequest
import com.nemotex.app.data.remote.NotificationSettingsDto
import com.nemotex.app.data.remote.PetConfigDto
import com.nemotex.app.data.remote.UpdateCustomizationRequest
import com.nemotex.app.data.remote.UpdateMeRequest
import com.nemotex.app.data.remote.UpdateNotificationSettingsRequest
import com.nemotex.app.data.remote.UserSearchDto
import com.nemotex.app.data.remote.ProfileDto
import com.nemotex.app.data.remote.PublicUserDto
import com.nemotex.app.data.remote.RegisterRequest
import com.nemotex.app.data.remote.StoredSession
import com.nemotex.app.data.remote.TokenPairDto
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private class InMemoryTokenStore : TokenStore {
    var session: StoredSession? = null
    override fun load(): StoredSession? = session
    override fun save(session: StoredSession) {
        this.session = session
    }
    override fun clear() {
        session = null
    }
}

private class FakeAuthApi : AuthApi {
    var registerResult: AuthResultDto = sampleAuthResult()
    var loginResult: AuthResultDto = sampleAuthResult()
    var loginError: Exception? = null
    var registerError: Exception? = null
    var logoutError: Exception? = null
    var refreshCalls = 0
    var logoutCalls = 0
    var lastLoginRequest: LoginRequest? = null
    var lastRegisterRequest: RegisterRequest? = null
    val meTokens = mutableListOf<String>()
    val meResponses = ArrayDeque<Result<PublicUserDto>>()
    val refreshResponses = ArrayDeque<Result<TokenPairDto>>()

    override suspend fun register(request: RegisterRequest): AuthResultDto {
        lastRegisterRequest = request
        registerError?.let { throw it }
        return registerResult
    }

    override suspend fun login(request: LoginRequest): AuthResultDto {
        lastLoginRequest = request
        loginError?.let { throw it }
        return loginResult
    }

    override suspend fun refresh(refreshToken: String): TokenPairDto {
        refreshCalls++
        return refreshResponses.removeFirst().getOrThrow()
    }

    override suspend fun logout(accessToken: String) {
        logoutCalls++
        logoutError?.let { throw it }
    }

    override suspend fun me(accessToken: String): PublicUserDto {
        meTokens += accessToken
        return meResponses.removeFirst().getOrThrow()
    }

    var updateMeResult: PublicUserDto = sampleUser()
    var lastUpdateMe: UpdateMeRequest? = null
    var devicesResult: List<DeviceViewDto> = emptyList()
    val revokedDevices = mutableListOf<String>()
    val emailVerifyRequests = mutableListOf<Pair<String, String>>()
    val verifiedCodes = mutableListOf<String>()
    var updatePhoneResult: PublicUserDto? = null
    val phoneUpdates = mutableListOf<String?>()
    val forgotCalls = mutableListOf<String>()
    val resetCalls = mutableListOf<Triple<String, String, String>>()
    var searchResult: List<UserSearchDto> = emptyList()
    val searchQueries = mutableListOf<String>()
    var contactsResult: List<ContactDto> = emptyList()
    val addedContacts = mutableListOf<String>()
    val removedContacts = mutableListOf<String>()
    var notificationResult = NotificationSettingsDto()
    val notificationUpdates = mutableListOf<UpdateNotificationSettingsRequest>()

    override suspend fun updateMe(accessToken: String, request: UpdateMeRequest): PublicUserDto {
        lastUpdateMe = request
        return updateMeResult
    }

    override suspend fun devices(accessToken: String): List<DeviceViewDto> = devicesResult

    override suspend fun revokeDevice(accessToken: String, deviceId: String) {
        revokedDevices += deviceId
    }

    override suspend fun updatePhone(accessToken: String, phone: String?): PublicUserDto {
        phoneUpdates += phone
        return updatePhoneResult ?: sampleUser().copy(phone = phone)
    }

    var lastCustomization: UpdateCustomizationRequest? = null

    override suspend fun updateCustomization(
        accessToken: String,
        request: UpdateCustomizationRequest,
    ): PublicUserDto {
        lastCustomization = request
        val base = sampleUser()
        return base.copy(
            profile = base.profile.copy(avatarConfig = request.avatarConfig, pet = request.pet),
        )
    }

    override suspend fun requestEmailVerification(accessToken: String, channel: String) {
        emailVerifyRequests += accessToken to channel
    }

    override suspend fun verifyEmail(accessToken: String, code: String): PublicUserDto {
        verifiedCodes += code
        return sampleUser().copy(emailVerified = true)
    }

    override suspend fun forgotPassword(email: String) {
        forgotCalls += email
    }

    override suspend fun resetPassword(email: String, code: String, newPassword: String) {
        resetCalls += Triple(email, code, newPassword)
    }

    override suspend fun searchUsers(accessToken: String, query: String): List<UserSearchDto> {
        searchQueries += query
        return searchResult
    }

    override suspend fun contacts(accessToken: String): List<ContactDto> = contactsResult

    override suspend fun addContact(accessToken: String, username: String): ContactDto {
        addedContacts += username
        return ContactDto(
            userId = "user-2",
            username = username,
            displayName = "Bob",
            addedAt = "2026-12-23T00:00:00.000Z",
        )
    }

    override suspend fun removeContact(accessToken: String, userId: String) {
        removedContacts += userId
    }

    override suspend fun notificationSettings(accessToken: String): NotificationSettingsDto =
        notificationResult

    override suspend fun updateNotificationSettings(
        accessToken: String,
        request: UpdateNotificationSettingsRequest,
    ): NotificationSettingsDto {
        notificationUpdates += request
        notificationResult = NotificationSettingsDto(
            pushEnabled = request.pushEnabled ?: notificationResult.pushEnabled,
            previewEnabled = request.previewEnabled ?: notificationResult.previewEnabled,
            stealthEnabled = request.stealthEnabled ?: notificationResult.stealthEnabled,
        )
        return notificationResult
    }
}

private fun sampleUser(displayName: String = "Ada") = PublicUserDto(
    id = "user-1",
    email = "ada@example.com",
    username = "ada_lovelace",
    emailVerified = false,
    createdAt = "2026-12-22T00:00:00.000Z",
    profile = ProfileDto(displayName = displayName),
)

private fun sampleTokens(access: String = "access-1", refresh: String = "refresh-1") = TokenPairDto(
    accessToken = access,
    accessTokenExpiresAt = "2026-12-22T01:00:00.000Z",
    refreshToken = refresh,
    refreshTokenExpiresAt = "2027-01-21T00:00:00.000Z",
)

private fun sampleAuthResult() = AuthResultDto(user = sampleUser(), tokens = sampleTokens())

private fun storedSession(access: String = "old-access", refresh: String = "old-refresh") = StoredSession(
    accessToken = access,
    accessTokenExpiresAt = "2026-12-22T01:00:00.000Z",
    refreshToken = refresh,
    refreshTokenExpiresAt = "2027-01-21T00:00:00.000Z",
)

class AuthRepositoryTest {
    private val api = FakeAuthApi()
    private val store = InMemoryTokenStore()
    private val repository = AuthRepository(api, store, deviceName = "Test Device")

    @Test
    fun registerStoresTokensAndSignsIn() = runTest {
        repository.register(
            email = "  Ada@Example.com ",
            username = "Ada_Lovelace",
            password = "correct-horse-9",
            displayName = " Ada ",
        )

        val saved = store.session
        assertNotNull(saved)
        assertEquals("access-1", saved!!.accessToken)
        assertEquals("refresh-1", saved.refreshToken)
        val request = api.lastRegisterRequest!!
        assertEquals("ada@example.com", request.email)
        assertEquals("ada_lovelace", request.username)
        assertEquals("Ada", request.displayName)
        assertEquals("ANDROID", request.device?.platform)
        assertEquals("Test Device", request.device?.name)
        val state = repository.state.value
        assertTrue(state is AuthState.SignedIn)
        assertEquals("Ada", (state as AuthState.SignedIn).user.profile.displayName)
    }

    @Test
    fun registerSendsDevicePlatformThatMatchesBackendValidation() = runTest {
        repository.register(
            email = "ada@example.com",
            username = "ada_lovelace",
            password = "correct-horse-9",
            displayName = "Ada",
        )

        // The client serializer skips default values, so platform must not be omitted.
        val json = Json { encodeDefaults = false }
        val body = json.encodeToString(
            RegisterRequest.serializer(),
            api.lastRegisterRequest!!,
        )
        val decoded = Json.parseToJsonElement(body) as kotlinx.serialization.json.JsonObject
        val device = decoded["device"] as kotlinx.serialization.json.JsonObject
        assertEquals("ANDROID", (device["platform"] as kotlinx.serialization.json.JsonPrimitive).content)
        assertEquals("Test Device", (device["name"] as kotlinx.serialization.json.JsonPrimitive).content)
    }

    @Test
    fun duplicateRegistrationErrorsReachTheCaller() = runTest {
        api.registerError = ApiException(409, "That email is already in use")
        try {
            repository.register("ada@example.com", "ada_lovelace", "correct-horse-9", "Ada")
            fail("Expected ApiException")
        } catch (error: ApiException) {
            assertEquals(409, error.statusCode)
            assertEquals("That email is already in use", error.message)
        }
        assertNull(store.session)
        assertEquals(AuthState.Loading, repository.state.value)
    }

    @Test
    fun registrationNetworkFailureLeavesSessionSignedOut() = runTest {
        api.registerError = IOException("Failed to connect")
        try {
            repository.register("ada@example.com", "ada_lovelace", "correct-horse-9", "Ada")
            fail("Expected IOException")
        } catch (error: IOException) {
            assertEquals("Failed to connect", error.message)
        }
        assertNull(store.session)
        assertEquals(AuthState.Loading, repository.state.value)
    }

    @Test
    fun failedLoginKeepsSessionSignedOut() = runTest {
        api.loginError = ApiException(401, "Invalid credentials")
        try {
            repository.login("ada@example.com", "wrong-password")
            fail("Expected ApiException")
        } catch (error: ApiException) {
            assertEquals(401, error.statusCode)
        }
        assertNull(store.session)
        assertEquals(AuthState.Loading, repository.state.value)
    }

    @Test
    fun restoreWithoutSavedSessionIsSignedOut() = runTest {
        repository.restoreSession()
        assertEquals(AuthState.SignedOut, repository.state.value)
        assertEquals(0, api.refreshCalls)
    }

    @Test
    fun restoreLoadsUserWithSavedAccessToken() = runTest {
        store.session = storedSession()
        api.meResponses += Result.success(sampleUser())

        repository.restoreSession()

        assertEquals(listOf("old-access"), api.meTokens)
        assertEquals(0, api.refreshCalls)
        assertEquals(AuthState.SignedIn(sampleUser()), repository.state.value)
    }

    @Test
    fun expiredAccessTokenIsRefreshedOnceAndRequestRetried() = runTest {
        store.session = storedSession()
        api.meResponses += Result.failure(ApiException(401, "Expired"))
        api.meResponses += Result.success(sampleUser())
        api.refreshResponses += Result.success(sampleTokens(access = "access-2", refresh = "refresh-2"))

        repository.restoreSession()

        assertEquals(1, api.refreshCalls)
        assertEquals(listOf("old-access", "access-2"), api.meTokens)
        assertEquals("access-2", store.session?.accessToken)
        assertEquals("refresh-2", store.session?.refreshToken)
        assertTrue(repository.state.value is AuthState.SignedIn)
    }

    @Test
    fun failedRefreshClearsSessionAndSignsOut() = runTest {
        store.session = storedSession()
        api.meResponses += Result.failure(ApiException(401, "Expired"))
        api.refreshResponses += Result.failure(ApiException(401, "Invalid refresh token"))

        repository.restoreSession()

        assertEquals(1, api.refreshCalls)
        assertNull(store.session)
        assertEquals(AuthState.SignedOut, repository.state.value)
    }

    @Test
    fun logoutClearsSessionEvenWhenServerCallFails() = runTest {
        store.session = storedSession()
        api.meResponses += Result.success(sampleUser())
        repository.restoreSession()
        api.logoutError = ApiException(500, "Server error")

        repository.logout()

        assertEquals(1, api.logoutCalls)
        assertNull(store.session)
        assertEquals(AuthState.SignedOut, repository.state.value)
    }

    @Test
    fun updateProfileSendsTrimmedValuesAndUpdatesSignedInUser() = runTest {
        repository.register("ada@example.com", "ada_lovelace", "correct-horse-9", "Ada")
        api.updateMeResult = sampleUser(displayName = "Ada L.").copy(
            profile = ProfileDto(displayName = "Ada L.", bio = "Analyst"),
        )

        repository.updateProfile(" Ada L. ", "  Analyst ")

        val request = api.lastUpdateMe!!
        assertEquals("Ada L.", request.displayName)
        assertEquals("Analyst", request.bio)
        val user = (repository.state.value as AuthState.SignedIn).user
        assertEquals("Ada L.", user.profile.displayName)
        assertEquals("Analyst", user.profile.bio)
    }

    @Test
    fun verifyEmailMarksUserVerified() = runTest {
        store.session = storedSession()
        api.meResponses += Result.success(sampleUser())
        repository.restoreSession()

        repository.requestEmailVerification()
        repository.requestEmailVerificationBySms()
        repository.verifyEmail(" ABC123 ")

        assertEquals(
            listOf("old-access" to "EMAIL", "old-access" to "SMS"),
            api.emailVerifyRequests,
        )
        assertEquals(listOf("ABC123"), api.verifiedCodes)
        val user = (repository.state.value as AuthState.SignedIn).user
        assertTrue(user.emailVerified)
    }

    @Test
    fun registerSendsTrimmedPhoneAndOmitsBlankPhone() = runTest {
        repository.register(
            email = "ada@example.com",
            username = "ada_lovelace",
            password = "correct-horse-9",
            displayName = "Ada",
            phone = " +15551234567 ",
        )
        assertEquals("+15551234567", api.lastRegisterRequest?.phone)

        repository.register(
            email = "bob@example.com",
            username = "bob_builder",
            password = "correct-horse-9",
            displayName = "Bob",
            phone = "   ",
        )
        assertNull(api.lastRegisterRequest?.phone)
    }

    @Test
    fun updatePhoneSetsAndClearsPhoneOnSignedInUser() = runTest {
        repository.register("ada@example.com", "ada_lovelace", "correct-horse-9", "Ada")

        val withPhone = repository.updatePhone(" +15551234567 ")
        assertEquals("+15551234567", withPhone.phone)
        assertEquals("+15551234567", (repository.state.value as AuthState.SignedIn).user.phone)

        val cleared = repository.updatePhone("  ")
        assertNull(cleared.phone)
        assertNull((repository.state.value as AuthState.SignedIn).user.phone)
        assertEquals(listOf("+15551234567", null), api.phoneUpdates)
    }

    @Test
    fun updateCustomizationSendsAvatarAndPetAndRefreshesUser() = runTest {
        store.session = storedSession()
        api.meResponses += Result.success(sampleUser())
        repository.restoreSession()
        val avatar = AvatarConfigDto("coral", "mist", "star", "crown")
        val pet = PetConfigDto("dragon", "gold", "sparkle", "Spark")

        val updated = repository.updateCustomization(avatar, pet)

        assertEquals(UpdateCustomizationRequest(avatar, pet), api.lastCustomization)
        assertEquals(avatar, updated.profile.avatarConfig)
        assertEquals(pet, updated.profile.pet)
        val state = (repository.state.value as AuthState.SignedIn).user
        assertEquals(avatar, state.profile.avatarConfig)
        assertEquals(pet, state.profile.pet)

        // A null pet removes the pet on the server.
        repository.updateCustomization(avatar, null)
        assertNull(api.lastCustomization?.pet)
        assertNull((repository.state.value as AuthState.SignedIn).user.profile.pet)
    }

    @Test
    fun forgotAndResetPasswordNormalizeEmail() = runTest {
        repository.forgotPassword("  Ada@Example.com ")
        repository.resetPassword("Ada@Example.com", " CODE1 ", "new-password-9")

        assertEquals(listOf("ada@example.com"), api.forgotCalls)
        assertEquals(
            listOf(Triple("ada@example.com", "CODE1", "new-password-9")),
            api.resetCalls,
        )
    }

    @Test
    fun listAndRevokeDevicesUseAuthorizedCalls() = runTest {
        store.session = storedSession()
        api.meResponses += Result.success(sampleUser())
        repository.restoreSession()
        api.devicesResult = listOf(
            DeviceViewDto(
                id = "dev-1",
                name = "Pixel",
                platform = "ANDROID",
                lastSeenAt = "2026-12-22T10:00:00.000Z",
                createdAt = "2026-12-22T09:00:00.000Z",
                current = true,
            ),
        )

        assertEquals(1, repository.listDevices().size)
        repository.revokeDevice("dev-1")
        assertEquals(listOf("dev-1"), api.revokedDevices)
    }

    @Test
    fun searchAndContactsNormalizeUsername() = runTest {
        store.session = storedSession()
        api.meResponses += Result.success(sampleUser())
        repository.restoreSession()
        api.searchResult = listOf(
            UserSearchDto(id = "user-2", username = "bob_builder", displayName = "Bob"),
        )
        api.contactsResult = listOf(
            ContactDto(
                userId = "user-2",
                username = "bob_builder",
                displayName = "Bob",
                addedAt = "2026-12-23T00:00:00.000Z",
            ),
        )

        val results = repository.searchUsers("  BOB ")
        assertEquals(listOf("bob"), api.searchQueries)
        assertEquals("bob_builder", results.single().username)

        repository.addContact(" Bob_Builder ")
        assertEquals(listOf("bob_builder"), api.addedContacts)
        assertEquals(1, repository.listContacts().size)
        repository.removeContact("user-2")
        assertEquals(listOf("user-2"), api.removedContacts)
    }

    @Test
    fun notificationSettingsReadAndSendOnlyRequestedField() = runTest {
        store.session = storedSession()
        api.meResponses += Result.success(sampleUser())
        repository.restoreSession()

        assertEquals(NotificationSettingsDto(true, true), repository.notificationSettings())
        val updated = repository.updateNotificationSettings(previewEnabled = false)
        assertEquals(NotificationSettingsDto(true, false), updated)
        assertEquals(
            listOf(UpdateNotificationSettingsRequest(pushEnabled = null, previewEnabled = false)),
            api.notificationUpdates,
        )

        // Stealth mode is a separate switch: earlier preview setting stays off.
        val stealth = repository.updateNotificationSettings(stealthEnabled = true)
        assertEquals(true, stealth.stealthEnabled)
        assertEquals(false, stealth.previewEnabled)
        assertEquals(
            UpdateNotificationSettingsRequest(stealthEnabled = true),
            api.notificationUpdates.last(),
        )
    }

    @Test
    fun logoutRunsBeforeLogoutHookWhileSessionIsStillSaved() = runTest {
        store.session = storedSession()
        api.meResponses += Result.success(sampleUser())
        repository.restoreSession()
        var sessionDuringHook: StoredSession? = null
        repository.setBeforeLogout {
            sessionDuringHook = store.session
        }

        repository.logout()

        assertEquals("old-access", sessionDuringHook?.accessToken)
        assertEquals(1, api.logoutCalls)
        assertNull(store.session)
        assertEquals(AuthState.SignedOut, repository.state.value)
    }

    @Test
    fun failedBeforeLogoutHookDoesNotBlockLogout() = runTest {
        store.session = storedSession()
        api.meResponses += Result.success(sampleUser())
        repository.restoreSession()
        repository.setBeforeLogout {
            throw ApiException(500, "Server error")
        }

        repository.logout()

        assertEquals(1, api.logoutCalls)
        assertNull(store.session)
        assertEquals(AuthState.SignedOut, repository.state.value)
    }

    @Test
    fun logoutRotatesExpiredTokenThenEndsSession() = runTest {
        store.session = storedSession()
        api.refreshResponses += Result.success(sampleTokens(access = "access-2", refresh = "refresh-2"))
        // logout uses the refreshed token; authorizedCall retries once on 401.
        api.logoutError = ApiException(401, "Expired")
        try {
            // First call fails with 401, then refresh runs, then retry also throws
            // the same 401 because logoutError stays set.
            repository.logout()
        } catch (_: Exception) {
            fail("logout must not throw")
        }
        assertEquals(1, api.refreshCalls)
        assertNull(store.session)
        assertEquals(AuthState.SignedOut, repository.state.value)
    }
}
