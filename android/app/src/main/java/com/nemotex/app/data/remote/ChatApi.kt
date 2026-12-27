package com.nemotex.app.data.remote

import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.net.URLEncoder

/** Messaging and media endpoints from docs/api/openapi.yaml. */
interface ChatApi {
    suspend fun conversations(accessToken: String): List<ConversationDto>
    suspend fun conversation(accessToken: String, conversationId: String): ConversationDto
    suspend fun createConversation(accessToken: String, username: String): ConversationDto
    suspend fun createGroup(accessToken: String, request: CreateGroupRequest): ConversationDto
    suspend fun updateConversation(
        accessToken: String,
        conversationId: String,
        request: UpdateConversationRequest,
    ): ConversationDto
    suspend fun members(accessToken: String, conversationId: String): List<MemberDto>
    suspend fun addMember(accessToken: String, conversationId: String, username: String): MemberDto
    suspend fun setMemberRole(
        accessToken: String,
        conversationId: String,
        userId: String,
        role: String,
    ): MemberDto
    suspend fun removeMember(accessToken: String, conversationId: String, userId: String)
    suspend fun messages(
        accessToken: String,
        conversationId: String,
        beforeSeq: Int?,
        afterSeq: Int?,
        limit: Int,
    ): MessagesPageDto
    suspend fun sendMessage(
        accessToken: String,
        conversationId: String,
        request: SendMessageRequest,
    ): MessageDto
    suspend fun editMessage(
        accessToken: String,
        conversationId: String,
        messageId: String,
        body: String,
    ): MessageDto
    suspend fun deleteMessage(accessToken: String, conversationId: String, messageId: String)
    suspend fun markRead(accessToken: String, conversationId: String, upToSeq: Int): ReadResultDto
    suspend fun uploadMedia(
        accessToken: String,
        fileName: String?,
        durationMs: Long?,
        data: ByteArray,
    ): AttachmentDto
    suspend fun downloadMedia(accessToken: String, attachmentId: String): ByteArray
    suspend fun downloadMediaToFile(accessToken: String, attachmentId: String, destination: File): File
    suspend fun deleteMedia(accessToken: String, attachmentId: String)
}

class HttpChatApi(private val client: ApiClient) : ChatApi {
    private val json get() = client.json

    override suspend fun conversations(accessToken: String): List<ConversationDto> {
        val response = client.get("conversations", token = accessToken)
        return json.decodeFromString(ListSerializer(ConversationDto.serializer()), response)
    }

    override suspend fun conversation(accessToken: String, conversationId: String): ConversationDto {
        val response = client.get("conversations/$conversationId", token = accessToken)
        return json.decodeFromString(ConversationDto.serializer(), response)
    }

    override suspend fun createConversation(
        accessToken: String,
        username: String,
    ): ConversationDto {
        val body = json.encodeToString(
            CreateConversationRequest.serializer(),
            CreateConversationRequest(username),
        )
        val response = client.post("conversations", token = accessToken, body = body)
        return json.decodeFromString(ConversationDto.serializer(), response)
    }

    override suspend fun createGroup(
        accessToken: String,
        request: CreateGroupRequest,
    ): ConversationDto {
        val body = json.encodeToString(CreateGroupRequest.serializer(), request)
        val response = client.post("conversations/groups", token = accessToken, body = body)
        return json.decodeFromString(ConversationDto.serializer(), response)
    }

    override suspend fun updateConversation(
        accessToken: String,
        conversationId: String,
        request: UpdateConversationRequest,
    ): ConversationDto {
        val body = json.encodeToString(UpdateConversationRequest.serializer(), request)
        val response = client.patch("conversations/$conversationId", token = accessToken, body = body)
        return json.decodeFromString(ConversationDto.serializer(), response)
    }

    override suspend fun members(accessToken: String, conversationId: String): List<MemberDto> {
        val response = client.get("conversations/$conversationId/members", token = accessToken)
        return json.decodeFromString(ListSerializer(MemberDto.serializer()), response)
    }

    override suspend fun addMember(
        accessToken: String,
        conversationId: String,
        username: String,
    ): MemberDto {
        val body = json.encodeToString(AddMemberRequest.serializer(), AddMemberRequest(username))
        val response = client.post("conversations/$conversationId/members", token = accessToken, body = body)
        return json.decodeFromString(MemberDto.serializer(), response)
    }

    override suspend fun setMemberRole(
        accessToken: String,
        conversationId: String,
        userId: String,
        role: String,
    ): MemberDto {
        val body = json.encodeToString(UpdateMemberRoleRequest.serializer(), UpdateMemberRoleRequest(role))
        val response = client.patch(
            "conversations/$conversationId/members/$userId",
            token = accessToken,
            body = body,
        )
        return json.decodeFromString(MemberDto.serializer(), response)
    }

    override suspend fun removeMember(accessToken: String, conversationId: String, userId: String) {
        client.delete("conversations/$conversationId/members/$userId", token = accessToken)
    }

    override suspend fun messages(
        accessToken: String,
        conversationId: String,
        beforeSeq: Int?,
        afterSeq: Int?,
        limit: Int,
    ): MessagesPageDto {
        val query = buildString {
            append("?limit=").append(limit)
            if (beforeSeq != null) append("&beforeSeq=").append(beforeSeq)
            if (afterSeq != null) append("&afterSeq=").append(afterSeq)
        }
        val response = client.get("conversations/$conversationId/messages$query", token = accessToken)
        return json.decodeFromString(MessagesPageDto.serializer(), response)
    }

    override suspend fun sendMessage(
        accessToken: String,
        conversationId: String,
        request: SendMessageRequest,
    ): MessageDto {
        val body = json.encodeToString(SendMessageRequest.serializer(), request)
        val response = client.post(
            "conversations/$conversationId/messages",
            token = accessToken,
            body = body,
        )
        return json.decodeFromString(MessageDto.serializer(), response)
    }

    override suspend fun editMessage(
        accessToken: String,
        conversationId: String,
        messageId: String,
        body: String,
    ): MessageDto {
        val payload = json.encodeToString(EditMessageRequest.serializer(), EditMessageRequest(body))
        val response = client.patch(
            "conversations/$conversationId/messages/$messageId",
            token = accessToken,
            body = payload,
        )
        return json.decodeFromString(MessageDto.serializer(), response)
    }

    override suspend fun deleteMessage(accessToken: String, conversationId: String, messageId: String) {
        client.delete("conversations/$conversationId/messages/$messageId", token = accessToken)
    }

    override suspend fun markRead(
        accessToken: String,
        conversationId: String,
        upToSeq: Int,
    ): ReadResultDto {
        val body = json.encodeToString(MarkReadRequest.serializer(), MarkReadRequest(upToSeq))
        val response = client.post(
            "conversations/$conversationId/read",
            token = accessToken,
            body = body,
        )
        return json.decodeFromString(ReadResultDto.serializer(), response)
    }

    override suspend fun uploadMedia(
        accessToken: String,
        fileName: String?,
        durationMs: Long?,
        data: ByteArray,
    ): AttachmentDto {
        val query = buildString {
            append("?")
            if (!fileName.isNullOrBlank()) {
                append("fileName=").append(URLEncoder.encode(fileName, "UTF-8")).append("&")
            }
            if (durationMs != null) {
                append("durationMs=").append(durationMs)
            }
        }.trimEnd('&', '?')
        val path = if (query.length > 1) "media$query" else "media"
        val response = client.postBytes(path, accessToken, data)
        return json.decodeFromString(AttachmentDto.serializer(), response)
    }

    override suspend fun downloadMedia(accessToken: String, attachmentId: String): ByteArray =
        client.getBytes("media/$attachmentId", accessToken)

    override suspend fun downloadMediaToFile(accessToken: String, attachmentId: String, destination: File): File =
        client.downloadToFile("media/$attachmentId", accessToken, destination)

    override suspend fun deleteMedia(accessToken: String, attachmentId: String) {
        client.delete("media/$attachmentId", token = accessToken)
    }
}
