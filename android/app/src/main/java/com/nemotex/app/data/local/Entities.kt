package com.nemotex.app.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "conversations")
data class ConversationEntity(
    @PrimaryKey val id: String,
    val title: String,
    val lastMessagePreview: String?,
    val lastMessageAt: Long?,
    val unreadCount: Int = 0,
    val isGroup: Boolean = false,
    val isNearby: Boolean = false,
    val isSms: Boolean = false,
    /** Highest message sequence the other user has read. */
    val peerLastReadSeq: Int? = null,
    val description: String? = null,
    /** Null means disappearing messages are off. */
    val disappearingSeconds: Int? = null,
    /** OWNER, ADMIN or MEMBER for group chats. */
    val myRole: String? = null,
    val memberCount: Int? = null,
    /** Peer avatar studio choices as JSON, or null for the default avatar. */
    val peerAvatar: String? = null,
)

@Entity(
    tableName = "messages",
    indices = [
        Index(value = ["conversationId"]),
        Index(value = ["clientMessageId"], unique = true),
        Index(value = ["status"]),
    ],
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val conversationId: String,
    /** Stable identifier created on the device; retries reuse it to prevent duplicates. */
    val clientMessageId: String,
    val senderId: String,
    val body: String,
    val status: MessageStatus,
    val createdAt: Long,
    val serverId: String? = null,
    val errorCode: String? = null,
    /** Server sequence number, null until the server confirms the message. */
    val seq: Int? = null,
    /** TEXT, IMAGE, AUDIO, VIDEO or FILE. Null is treated as TEXT. */
    val kind: String? = null,
    /** When set, the message disappears at this time (epoch milliseconds). */
    val expiresAt: Long? = null,
    val attachmentId: String? = null,
    val attachmentKind: String? = null,
    val attachmentFileName: String? = null,
    val attachmentContentType: String? = null,
    val attachmentSizeBytes: Long? = null,
    val editedAt: Long? = null,
    val deletedAt: Long? = null,
    val attachmentDurationMs: Long? = null,
)

@Entity(
    tableName = "fallback_attempts",
    indices = [
        Index(value = ["messageId"]),
        Index(value = ["conversationId"]),
        Index(value = ["createdAt"]),
    ],
)
data class FallbackAttemptEntity(
    @PrimaryKey val id: String,
    val messageId: String,
    val conversationId: String,
    val route: String,
    val state: String,
    val providerMessageId: String? = null,
    val idempotencyKey: String,
    val consentRecorded: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(tableName = "fallback_policies")
data class FallbackPolicyEntity(
    @PrimaryKey val conversationId: String,
    val internetEnabled: Boolean = true,
    val nearbyEnabled: Boolean = false,
    val smsEnabled: Boolean = false,
    val requireSmsApproval: Boolean = true,
)
