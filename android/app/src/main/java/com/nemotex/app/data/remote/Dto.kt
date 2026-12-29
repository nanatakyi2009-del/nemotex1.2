package com.nemotex.app.data.remote

import kotlinx.serialization.Serializable

@Serializable
/** No default on platform: encodeDefaults=false would omit it from the JSON. */
data class DeviceDto(
    val name: String,
    val platform: String,
)

@Serializable
data class RegisterRequest(
    val email: String,
    val username: String,
    val password: String,
    val displayName: String,
    val phone: String? = null,
    val device: DeviceDto? = null,
)

@Serializable
data class LoginRequest(
    val identifier: String,
    val password: String,
    val device: DeviceDto? = null,
)

@Serializable
data class RefreshRequest(val refreshToken: String)

@Serializable
data class TokenPairDto(
    val accessToken: String,
    val accessTokenExpiresAt: String,
    val refreshToken: String,
    val refreshTokenExpiresAt: String,
)

@Serializable
data class ProfileDto(
    val displayName: String,
    val bio: String? = null,
    val avatarUrl: String? = null,
    val avatarConfig: AvatarConfigDto? = null,
    val pet: PetConfigDto? = null,
)

@Serializable
data class PublicUserDto(
    val id: String,
    val email: String,
    val phone: String? = null,
    val username: String,
    val emailVerified: Boolean,
    val createdAt: String,
    val profile: ProfileDto,
)

@Serializable
data class AuthResultDto(
    val user: PublicUserDto,
    val tokens: TokenPairDto,
)

@Serializable
data class PeerDto(
    val id: String,
    val username: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val avatarConfig: AvatarConfigDto? = null,
)

@Serializable
data class AttachmentDto(
    val id: String,
    val kind: String,
    val contentType: String,
    val fileName: String,
    val sizeBytes: Long,
    val durationMs: Long? = null,
    val createdAt: String,
)

@Serializable
data class MessageDto(
    val id: String,
    val seq: Int,
    val conversationId: String,
    val senderId: String,
    val clientMessageId: String,
    val body: String,
    val createdAt: String,
    val kind: String = "TEXT",
    val expiresAt: String? = null,
    val attachment: AttachmentDto? = null,
    val editedAt: String? = null,
    val deletedAt: String? = null,
)

@Serializable
data class UpdateMeRequest(
    val displayName: String? = null,
    val bio: String? = null,
)

@Serializable
data class DeviceViewDto(
    val id: String,
    val name: String,
    val platform: String,
    val lastSeenAt: String,
    val createdAt: String,
    val current: Boolean = false,
)

/** Sends the phone value as-is, so null clears the number on the server. */
@Serializable
data class UpdatePhoneRequest(val phone: String?)

@Serializable
data class RequestEmailVerificationRequest(val channel: String)

@Serializable
data class VerifyEmailRequest(val code: String)

@Serializable
data class ForgotPasswordRequest(val email: String)

@Serializable
data class ResetPasswordRequest(
    val email: String,
    val code: String,
    val newPassword: String,
)

@Serializable
data class EditMessageRequest(val body: String)

@Serializable
data class IceServerDto(
    val urls: List<String>,
    val username: String? = null,
    val credential: String? = null,
)

@Serializable
data class CallConfigDto(
    val enabled: Boolean = false,
    val iceServers: List<IceServerDto> = emptyList(),
    val ringingTimeoutMs: Long? = null,
    /** ISO time when the generated TURN username and credential expire. */
    val turnCredentialExpiresAt: String? = null,
)

@Serializable
data class StartCallRequest(
    val conversationId: String,
    val kind: String,
    val sdpOffer: String,
)

@Serializable
data class CallCallerDto(
    val id: String,
    val username: String,
    val displayName: String,
    val avatarUrl: String? = null,
)

@Serializable
data class CallDto(
    val id: String,
    val conversationId: String,
    val kind: String,
    val status: String,
    val callerId: String,
    val calleeId: String,
    val createdAt: String,
    val answeredAt: String? = null,
    val endedAt: String? = null,
    /** Present on call retrieval while the call is ringing. */
    val sdpOffer: String? = null,
    val caller: CallCallerDto? = null,
    val ringingTimeoutMs: Long? = null,
)

@Serializable
data class AnswerCallRequest(val sdpAnswer: String)

@Serializable
data class IceCandidateDto(
    val candidate: String,
    val sdpMid: String? = null,
    val sdpMLineIndex: Int? = null,
    val restartId: String? = null,
    val generation: Long? = null,
)

@Serializable
data class CallIceRequest(
    val candidate: String,
    val sdpMid: String? = null,
    val sdpMLineIndex: Int? = null,
    val restartId: String? = null,
    val generation: Long? = null,
)

@Serializable
data class IceRestartBeginDto(
    val restartId: String,
    val generation: Long,
)

@Serializable
data class IceRestartOfferRequest(
    val restartId: String,
    val generation: Long,
    val sdpOffer: String,
)

@Serializable
data class IceRestartAnswerRequest(
    val restartId: String,
    val generation: Long,
    val sdpAnswer: String,
)

@Serializable
data class UserSearchDto(
    val id: String,
    val username: String,
    val displayName: String,
    val avatarUrl: String? = null,
)

@Serializable
data class ContactDto(
    val userId: String,
    val username: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val addedAt: String,
)

@Serializable
data class AddContactRequest(val username: String)

/** Missing fields keep their current value on the server. */
@Serializable
data class NotificationSettingsDto(
    val pushEnabled: Boolean = true,
    val previewEnabled: Boolean = true,
    val stealthEnabled: Boolean = false,
)

@Serializable
data class UpdateNotificationSettingsRequest(
    val pushEnabled: Boolean? = null,
    val previewEnabled: Boolean? = null,
    val stealthEnabled: Boolean? = null,
)

@Serializable
data class RegisterPushTokenRequest(val token: String, val platform: String = "ANDROID")

@Serializable
data class UnregisterPushTokenRequest(val token: String)

@Serializable
data class ConversationDto(
    val id: String,
    val type: String = "DIRECT",
    val title: String? = null,
    val description: String? = null,
    val disappearingSeconds: Int? = null,
    val createdAt: String,
    val updatedAt: String,
    val peer: PeerDto? = null,
    val lastMessage: MessageDto? = null,
    val unreadCount: Int = 0,
    val myLastReadSeq: Int = 0,
    val peerLastReadSeq: Int? = null,
    val myRole: String = "MEMBER",
    val memberCount: Int = 0,
)

@Serializable
data class MemberDto(
    val userId: String,
    val username: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val role: String,
    val joinedAt: String,
)

@Serializable
data class MessagesPageDto(
    val messages: List<MessageDto>,
    val hasMore: Boolean = false,
)

@Serializable
data class CreateConversationRequest(val username: String)

@Serializable
data class CreateGroupRequest(
    val title: String,
    val description: String? = null,
    val memberUsernames: List<String>,
    val disappearingSeconds: Int? = null,
)

/** Omitted fields keep their current value on the server. */
@Serializable
data class UpdateConversationRequest(
    val title: String? = null,
    val description: String? = null,
    val disappearingSeconds: Int? = null,
)

@Serializable
data class AddMemberRequest(val username: String)

@Serializable
data class UpdateMemberRoleRequest(val role: String)

@Serializable
data class SendMessageRequest(
    val clientMessageId: String,
    val body: String? = null,
    val attachmentId: String? = null,
)

@Serializable
data class MarkReadRequest(val upToSeq: Int)

@Serializable
data class ReadResultDto(val conversationId: String, val userId: String, val upToSeq: Int)

@Serializable
data class AssistantConfigDto(val enabled: Boolean = false)

@Serializable
data class AssistantMessageDto(val role: String, val content: String)

@Serializable
data class AssistantChatRequest(
    val messages: List<AssistantMessageDto>,
    val conversationId: String? = null,
)

@Serializable
data class AssistantReplyDto(val reply: String)

@Serializable
data class SmartRepliesRequest(val conversationId: String)

@Serializable
data class SmartRepliesDto(val suggestions: List<String> = emptyList())

@Serializable
data class TranslateRequest(val text: String, val targetLanguage: String)

@Serializable
data class TranslationDto(val translatedText: String)

/** Pixel-art avatar choices (Phase 8). Fields have no defaults so every field is sent. */
@Serializable
data class AvatarConfigDto(
    val background: String,
    val body: String,
    val eyes: String,
    val accessory: String,
)

/** Pixel-art pet choices (Phase 8). Fields have no defaults so every field is sent. */
@Serializable
data class PetConfigDto(
    val species: String,
    val color: String,
    val accessory: String,
    val name: String,
)

/** Sends both studio fields. A null pet removes the pet on the server. */
@Serializable
data class UpdateCustomizationRequest(
    val avatarConfig: AvatarConfigDto,
    val pet: PetConfigDto?,
)

// Phase 9: stealth, reports, appeals and Emergency SOS.

/** Sends a message report or a user report. Null fields are left out. */
@Serializable
data class CreateReportRequest(
    val reason: String,
    val messageId: String? = null,
    val conversationId: String? = null,
    val reportedUserId: String? = null,
    val details: String? = null,
)

@Serializable
data class ReportDto(
    val id: String,
    val reporterId: String = "",
    val reportedUserId: String = "",
    val reportedUsername: String = "",
    val reportedDisplayName: String = "",
    val messageId: String? = null,
    val conversationId: String? = null,
    val reason: String,
    val details: String? = null,
    val status: String,
    val resolutionNote: String? = null,
    val role: String = "REPORTER",
    val createdAt: String,
    val resolvedAt: String? = null,
)

@Serializable
data class CreateAppealRequest(val reportId: String, val text: String)

@Serializable
data class AppealDto(
    val id: String,
    val userId: String = "",
    val reportId: String,
    val text: String,
    val status: String,
    val resolutionNote: String? = null,
    val createdAt: String,
    val resolvedAt: String? = null,
)

@Serializable
data class EmergencyContactDto(
    val id: String,
    val name: String,
    val phone: String,
    val createdAt: String = "",
)

@Serializable
data class AddEmergencyContactRequest(val name: String, val phone: String)

@Serializable
data class SosTriggerRequest(
    val message: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
)

@Serializable
data class SosResultDto(
    val id: String,
    val contactsNotified: Int = 0,
    val totalContacts: Int = 0,
    val createdAt: String = "",
)

/** Session kept on the device between app starts. */
@Serializable
data class StoredSession(
    val accessToken: String,
    val accessTokenExpiresAt: String,
    val refreshToken: String,
    val refreshTokenExpiresAt: String,
)
