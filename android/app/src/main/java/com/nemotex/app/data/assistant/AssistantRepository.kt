package com.nemotex.app.data.assistant

import androidx.annotation.StringRes
import com.nemotex.app.R
import com.nemotex.app.data.auth.SessionProvider
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.AssistantApi
import com.nemotex.app.data.remote.AssistantChatRequest
import com.nemotex.app.data.remote.AssistantMessageDto
import com.nemotex.app.data.remote.SmartRepliesRequest
import com.nemotex.app.data.remote.TranslateRequest

@StringRes
fun assistantErrorRes(error: ApiException): Int = when (error.statusCode) {
    503 -> R.string.error_assistant_disabled
    else -> R.string.error_assistant_failed
}

/** Client for the server's AI assistant: chat, smart replies and translation. */
class AssistantRepository(
    private val api: AssistantApi,
    private val tokens: SessionProvider,
) {
    suspend fun isEnabled(): Boolean = tokens.withToken { token -> api.config(token) }.enabled

    /** Sends the conversation so far. `conversationId` lets the assistant read that chat. */
    suspend fun chat(
        messages: List<AssistantMessageDto>,
        conversationId: String? = null,
    ): String = tokens.withToken { token ->
        api.chat(token, AssistantChatRequest(messages, conversationId)).reply
    }.trim()

    suspend fun smartReplies(conversationId: String): List<String> =
        tokens.withToken { token ->
            api.smartReplies(token, SmartRepliesRequest(conversationId)).suggestions
        }.map { it.trim() }.filter { it.isNotEmpty() }

    suspend fun translate(text: String, targetLanguage: String): String =
        tokens.withToken { token ->
            api.translate(token, TranslateRequest(text, targetLanguage)).translatedText
        }.trim()
}
