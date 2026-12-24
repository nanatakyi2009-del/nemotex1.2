package com.nemotex.app.data.remote

/** AI assistant endpoints from docs/api/openapi.yaml. */
interface AssistantApi {
    suspend fun config(accessToken: String): AssistantConfigDto
    suspend fun chat(accessToken: String, request: AssistantChatRequest): AssistantReplyDto
    suspend fun smartReplies(accessToken: String, request: SmartRepliesRequest): SmartRepliesDto
    suspend fun translate(accessToken: String, request: TranslateRequest): TranslationDto
}

class HttpAssistantApi(private val client: ApiClient) : AssistantApi {
    private val json get() = client.json

    override suspend fun config(accessToken: String): AssistantConfigDto {
        val response = client.get("assistant/config", token = accessToken)
        return json.decodeFromString(AssistantConfigDto.serializer(), response)
    }

    override suspend fun chat(
        accessToken: String,
        request: AssistantChatRequest,
    ): AssistantReplyDto {
        val body = json.encodeToString(AssistantChatRequest.serializer(), request)
        val response = client.post("assistant/chat", token = accessToken, body = body)
        return json.decodeFromString(AssistantReplyDto.serializer(), response)
    }

    override suspend fun smartReplies(
        accessToken: String,
        request: SmartRepliesRequest,
    ): SmartRepliesDto {
        val body = json.encodeToString(SmartRepliesRequest.serializer(), request)
        val response = client.post("assistant/smart-replies", token = accessToken, body = body)
        return json.decodeFromString(SmartRepliesDto.serializer(), response)
    }

    override suspend fun translate(
        accessToken: String,
        request: TranslateRequest,
    ): TranslationDto {
        val body = json.encodeToString(TranslateRequest.serializer(), request)
        val response = client.post("assistant/translate", token = accessToken, body = body)
        return json.decodeFromString(TranslationDto.serializer(), response)
    }
}
