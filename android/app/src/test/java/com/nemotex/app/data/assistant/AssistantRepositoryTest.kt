package com.nemotex.app.data.assistant

import com.nemotex.app.R
import com.nemotex.app.data.auth.AuthState
import com.nemotex.app.data.auth.SessionProvider
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.AssistantApi
import com.nemotex.app.data.remote.AssistantChatRequest
import com.nemotex.app.data.remote.AssistantConfigDto
import com.nemotex.app.data.remote.AssistantMessageDto
import com.nemotex.app.data.remote.AssistantReplyDto
import com.nemotex.app.data.remote.SmartRepliesDto
import com.nemotex.app.data.remote.SmartRepliesRequest
import com.nemotex.app.data.remote.TranslateRequest
import com.nemotex.app.data.remote.TranslationDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private class FakeAssistantApi : AssistantApi {
    var enabled = true
    var reply = "  Hello from the assistant  "
    var suggestions = listOf("  Sure ", "", "   ", "Later")
    var translation = " Bonjour "
    var error: ApiException? = null
    val tokensSeen = mutableListOf<String>()
    val chatRequests = mutableListOf<AssistantChatRequest>()
    val smartRequests = mutableListOf<SmartRepliesRequest>()
    val translateRequests = mutableListOf<TranslateRequest>()

    private fun check(token: String) {
        tokensSeen += token
        error?.let { throw it }
    }

    override suspend fun config(accessToken: String): AssistantConfigDto {
        check(accessToken)
        return AssistantConfigDto(enabled = enabled)
    }

    override suspend fun chat(
        accessToken: String,
        request: AssistantChatRequest,
    ): AssistantReplyDto {
        check(accessToken)
        chatRequests += request
        return AssistantReplyDto(reply = reply)
    }

    override suspend fun smartReplies(
        accessToken: String,
        request: SmartRepliesRequest,
    ): SmartRepliesDto {
        check(accessToken)
        smartRequests += request
        return SmartRepliesDto(suggestions = suggestions)
    }

    override suspend fun translate(
        accessToken: String,
        request: TranslateRequest,
    ): TranslationDto {
        check(accessToken)
        translateRequests += request
        return TranslationDto(translatedText = translation)
    }
}

private class FakeAssistantSession : SessionProvider {
    override val state: StateFlow<AuthState> = MutableStateFlow(AuthState.SignedOut)
    override suspend fun <T> withToken(block: suspend (String) -> T): T = block("access-token")
    override suspend fun freshToken(): String = "access-token"
    override fun currentUserId(): String? = null
}

class AssistantRepositoryTest {
    private val api = FakeAssistantApi()
    private val repository = AssistantRepository(api, FakeAssistantSession())

    @Test
    fun readsTheEnabledFlagWithTheAccessToken() = runTest {
        assertTrue(repository.isEnabled())
        api.enabled = false
        assertFalse(repository.isEnabled())
        assertEquals(listOf("access-token", "access-token"), api.tokensSeen)
    }

    @Test
    fun chatSendsTheHistoryAndTrimsTheReply() = runTest {
        val history = listOf(
            AssistantMessageDto("user", "Hi"),
            AssistantMessageDto("assistant", "Hello"),
            AssistantMessageDto("user", "What can you do?"),
        )

        val reply = repository.chat(history)

        assertEquals("Hello from the assistant", reply)
        assertEquals(1, api.chatRequests.size)
        assertEquals(history, api.chatRequests.single().messages)
        assertEquals(null, api.chatRequests.single().conversationId)
    }

    @Test
    fun chatCanAttachOneConversation() = runTest {
        repository.chat(listOf(AssistantMessageDto("user", "Summarize this chat")), "conv-1")
        assertEquals("conv-1", api.chatRequests.single().conversationId)
    }

    @Test
    fun smartRepliesTrimAndDropEmptySuggestions() = runTest {
        val suggestions = repository.smartReplies("conv-1")
        assertEquals(listOf("Sure", "Later"), suggestions)
        assertEquals("conv-1", api.smartRequests.single().conversationId)
    }

    @Test
    fun translateSendsTextAndTargetLanguage() = runTest {
        val translated = repository.translate("Hello", "French")
        assertEquals("Bonjour", translated)
        assertEquals(TranslateRequest("Hello", "French"), api.translateRequests.single())
    }

    @Test
    fun errorsMapToAssistantMessages() = runTest {
        api.error = ApiException(503, "AI assistant is not enabled on this server")
        try {
            repository.chat(listOf(AssistantMessageDto("user", "Hi")))
            fail("Expected ApiException")
        } catch (error: ApiException) {
            assertEquals(R.string.error_assistant_disabled, assistantErrorRes(error))
        }
        api.error = ApiException(502, "The AI assistant could not answer")
        assertEquals(R.string.error_assistant_failed, assistantErrorRes(api.error!!))
        assertEquals(R.string.error_assistant_failed, assistantErrorRes(ApiException(429, "slow down")))
    }
}
