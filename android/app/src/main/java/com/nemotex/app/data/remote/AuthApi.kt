package com.nemotex.app.data.remote

import kotlinx.serialization.builtins.ListSerializer

/**
 * Auth, profile and device endpoints from docs/api/openapi.yaml.
 * An interface so unit tests can replace the network with a fake.
 */
interface AuthApi {
    suspend fun register(request: RegisterRequest): AuthResultDto
    suspend fun login(request: LoginRequest): AuthResultDto
    suspend fun refresh(refreshToken: String): TokenPairDto
    suspend fun logout(accessToken: String)
    suspend fun me(accessToken: String): PublicUserDto
    suspend fun updateMe(accessToken: String, request: UpdateMeRequest): PublicUserDto
    suspend fun updatePhone(accessToken: String, phone: String?): PublicUserDto
    suspend fun updateCustomization(
        accessToken: String,
        request: UpdateCustomizationRequest,
    ): PublicUserDto
    suspend fun devices(accessToken: String): List<DeviceViewDto>
    suspend fun revokeDevice(accessToken: String, deviceId: String)
    suspend fun requestEmailVerification(accessToken: String, channel: String)
    suspend fun verifyEmail(accessToken: String, code: String): PublicUserDto
    suspend fun forgotPassword(email: String)
    suspend fun resetPassword(email: String, code: String, newPassword: String)
    suspend fun searchUsers(accessToken: String, query: String): List<UserSearchDto>
    suspend fun contacts(accessToken: String): List<ContactDto>
    suspend fun addContact(accessToken: String, username: String): ContactDto
    suspend fun removeContact(accessToken: String, userId: String)
    suspend fun notificationSettings(accessToken: String): NotificationSettingsDto
    suspend fun updateNotificationSettings(
        accessToken: String,
        request: UpdateNotificationSettingsRequest,
    ): NotificationSettingsDto
}

class HttpAuthApi(private val client: ApiClient) : AuthApi {
    private val json get() = client.json

    override suspend fun register(request: RegisterRequest): AuthResultDto {
        val body = json.encodeToString(RegisterRequest.serializer(), request)
        val response = client.post("auth/register", body = body)
        return json.decodeFromString(AuthResultDto.serializer(), response)
    }

    override suspend fun login(request: LoginRequest): AuthResultDto {
        val body = json.encodeToString(LoginRequest.serializer(), request)
        val response = client.post("auth/login", body = body)
        return json.decodeFromString(AuthResultDto.serializer(), response)
    }

    override suspend fun refresh(refreshToken: String): TokenPairDto {
        val body = json.encodeToString(RefreshRequest.serializer(), RefreshRequest(refreshToken))
        val response = client.post("auth/refresh", body = body)
        return json.decodeFromString(TokenPairDto.serializer(), response)
    }

    override suspend fun logout(accessToken: String) {
        client.post("auth/logout", token = accessToken)
    }

    override suspend fun me(accessToken: String): PublicUserDto {
        val response = client.get("users/me", token = accessToken)
        return json.decodeFromString(PublicUserDto.serializer(), response)
    }

    override suspend fun updateMe(accessToken: String, request: UpdateMeRequest): PublicUserDto {
        val body = json.encodeToString(UpdateMeRequest.serializer(), request)
        val response = client.patch("users/me", token = accessToken, body = body)
        return json.decodeFromString(PublicUserDto.serializer(), response)
    }

    override suspend fun updatePhone(accessToken: String, phone: String?): PublicUserDto {
        val body = json.encodeToString(UpdatePhoneRequest.serializer(), UpdatePhoneRequest(phone))
        val response = client.patch("users/me", token = accessToken, body = body)
        return json.decodeFromString(PublicUserDto.serializer(), response)
    }

    override suspend fun updateCustomization(
        accessToken: String,
        request: UpdateCustomizationRequest,
    ): PublicUserDto {
        val body = json.encodeToString(UpdateCustomizationRequest.serializer(), request)
        val response = client.patch("users/me", token = accessToken, body = body)
        return json.decodeFromString(PublicUserDto.serializer(), response)
    }

    override suspend fun devices(accessToken: String): List<DeviceViewDto> {
        val response = client.get("devices", token = accessToken)
        return json.decodeFromString(ListSerializer(DeviceViewDto.serializer()), response)
    }

    override suspend fun revokeDevice(accessToken: String, deviceId: String) {
        client.delete("devices/$deviceId", token = accessToken)
    }

    override suspend fun requestEmailVerification(accessToken: String, channel: String) {
        val body = json.encodeToString(
            RequestEmailVerificationRequest.serializer(),
            RequestEmailVerificationRequest(channel),
        )
        client.post("auth/email/verify/request", token = accessToken, body = body)
    }

    override suspend fun verifyEmail(accessToken: String, code: String): PublicUserDto {
        val body = json.encodeToString(VerifyEmailRequest.serializer(), VerifyEmailRequest(code.trim()))
        val response = client.post("auth/email/verify", token = accessToken, body = body)
        return json.decodeFromString(PublicUserDto.serializer(), response)
    }

    override suspend fun forgotPassword(email: String) {
        val body = json.encodeToString(ForgotPasswordRequest.serializer(), ForgotPasswordRequest(email))
        client.post("auth/password/forgot", body = body)
    }

    override suspend fun resetPassword(email: String, code: String, newPassword: String) {
        val body = json.encodeToString(
            ResetPasswordRequest.serializer(),
            ResetPasswordRequest(email, code.trim(), newPassword),
        )
        client.post("auth/password/reset", body = body)
    }

    override suspend fun searchUsers(accessToken: String, query: String): List<UserSearchDto> {
        val encoded = java.net.URLEncoder.encode(query, "UTF-8")
        val response = client.get("users/search?q=$encoded", token = accessToken)
        return json.decodeFromString(ListSerializer(UserSearchDto.serializer()), response)
    }

    override suspend fun contacts(accessToken: String): List<ContactDto> {
        val response = client.get("contacts", token = accessToken)
        return json.decodeFromString(ListSerializer(ContactDto.serializer()), response)
    }

    override suspend fun addContact(accessToken: String, username: String): ContactDto {
        val body = json.encodeToString(AddContactRequest.serializer(), AddContactRequest(username))
        val response = client.post("contacts", token = accessToken, body = body)
        return json.decodeFromString(ContactDto.serializer(), response)
    }

    override suspend fun removeContact(accessToken: String, userId: String) {
        client.delete("contacts/$userId", token = accessToken)
    }

    override suspend fun notificationSettings(accessToken: String): NotificationSettingsDto {
        val response = client.get("users/me/notifications", token = accessToken)
        return json.decodeFromString(NotificationSettingsDto.serializer(), response)
    }

    override suspend fun updateNotificationSettings(
        accessToken: String,
        request: UpdateNotificationSettingsRequest,
    ): NotificationSettingsDto {
        val body = json.encodeToString(UpdateNotificationSettingsRequest.serializer(), request)
        val response = client.patch("users/me/notifications", token = accessToken, body = body)
        return json.decodeFromString(NotificationSettingsDto.serializer(), response)
    }
}
