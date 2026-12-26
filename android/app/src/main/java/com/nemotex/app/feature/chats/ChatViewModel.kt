package com.nemotex.app.feature.chats

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.nemotex.app.R
import com.nemotex.app.data.assistant.AssistantRepository
import com.nemotex.app.data.assistant.assistantErrorRes
import com.nemotex.app.data.call.CallRepository
import com.nemotex.app.data.chat.ChatRepository
import com.nemotex.app.data.local.MessageEntity
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.safety.SafetyRepository
import com.nemotex.app.data.safety.safetyErrorRes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.Locale

data class ChatTranslation(val original: String, val translated: String)

data class ChatUiState(
    val title: String = "",
    val messages: List<MessageEntity> = emptyList(),
    val input: String = "",
    val isSending: Boolean = false,
    val uploading: Boolean = false,
    val hasMore: Boolean = true,
    val loadingOlder: Boolean = false,
    val loading: Boolean = true,
    val isGroup: Boolean = false,
    val isNearby: Boolean = false,
    val disappearingSeconds: Int? = null,
    val smartReplies: List<String> = emptyList(),
    val loadingReplies: Boolean = false,
    val translating: Boolean = false,
    val translation: ChatTranslation? = null,
    val reporting: Boolean = false,
    val reportSent: Boolean = false,
    @param:StringRes val errorRes: Int? = null,
)

class ChatViewModel(
    private val repository: ChatRepository,
    private val conversationId: String,
    private val callRepository: CallRepository? = null,
    private val assistantRepository: AssistantRepository? = null,
    private val safetyRepository: SafetyRepository? = null,
) : ViewModel() {
    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    init {
        repository.start()
        viewModelScope.launch {
            repository.conversation(conversationId).collect { conversation ->
                if (conversation != null) {
                    _uiState.update {
                        it.copy(
                            title = conversation.title,
                            isGroup = conversation.isGroup,
                            isNearby = conversation.isNearby,
                            disappearingSeconds = conversation.disappearingSeconds,
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            // Local rows with an expiry time are hidden as soon as that time passes.
            combine(repository.messages(conversationId), clockFlow()) { list, now ->
                list.filter { it.expiresAt == null || it.expiresAt > now }
            }.collect { list ->
                _uiState.update { it.copy(messages = list, loading = false) }
                if (list.isNotEmpty()) {
                    runCatching { repository.markRead(conversationId) }
                }
            }
        }
        loadLatest()
    }

    fun loadLatest() {
        _uiState.update { it.copy(errorRes = null) }
        viewModelScope.launch {
            try {
                repository.refreshMessages(conversationId)
            } catch (error: ApiException) {
                _uiState.update { it.copy(loading = false, errorRes = chatErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(loading = false, errorRes = R.string.error_network) }
            }
        }
    }

    fun loadOlder() {
        val current = _uiState.value
        if (current.loadingOlder || !current.hasMore) return
        _uiState.update { it.copy(loadingOlder = true) }
        viewModelScope.launch {
            try {
                val hasMore = repository.loadOlder(conversationId)
                _uiState.update { it.copy(loadingOlder = false, hasMore = hasMore) }
            } catch (_: Exception) {
                _uiState.update { it.copy(loadingOlder = false) }
            }
        }
    }

    fun onInputChange(value: String) {
        _uiState.update { it.copy(input = value, errorRes = null) }
    }

    fun reportError(@StringRes errorRes: Int) {
        _uiState.update { it.copy(errorRes = errorRes) }
    }

    fun send() {
        val current = _uiState.value
        if (current.isSending || current.input.isBlank()) return
        val text = current.input
        _uiState.update { it.copy(input = "", smartReplies = emptyList()) }
        sendText(text)
    }

    /** Sends one smart reply suggestion and hides the other suggestions. */
    fun sendSmartReply(text: String) {
        if (_uiState.value.isSending || text.isBlank()) return
        _uiState.update { it.copy(smartReplies = emptyList(), input = "") }
        sendText(text)
    }

    private fun sendText(text: String) {
        _uiState.update { it.copy(isSending = true, errorRes = null) }
        viewModelScope.launch {
            try {
                repository.sendMessage(conversationId, text)
                _uiState.update { it.copy(isSending = false) }
            } catch (error: ApiException) {
                _uiState.update { it.copy(isSending = false, errorRes = chatErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(isSending = false, errorRes = R.string.error_network) }
            }
        }
    }

    /** Asks the assistant for short reply suggestions for this chat. */
    fun loadSmartReplies() {
        val current = _uiState.value
        val assistant = assistantRepository ?: return
        if (current.isNearby || current.loadingReplies) return
        _uiState.update { it.copy(loadingReplies = true, errorRes = null) }
        viewModelScope.launch {
            try {
                val suggestions = assistant.smartReplies(conversationId)
                _uiState.update { it.copy(loadingReplies = false, smartReplies = suggestions) }
            } catch (error: ApiException) {
                _uiState.update {
                    it.copy(loadingReplies = false, errorRes = assistantErrorRes(error))
                }
            } catch (_: IOException) {
                _uiState.update {
                    it.copy(loadingReplies = false, errorRes = R.string.error_network)
                }
            }
        }
    }

    /** Translates one message into the device language and shows the result in a dialog. */
    fun translateMessage(messageId: String) {
        val current = _uiState.value
        val assistant = assistantRepository ?: return
        if (current.isNearby || current.translating) return
        val message = current.messages.firstOrNull { it.id == messageId } ?: return
        if (message.body.isBlank()) return
        val language = Locale.getDefault().displayLanguage.ifBlank { "English" }
        _uiState.update { it.copy(translating = true, errorRes = null) }
        viewModelScope.launch {
            try {
                val translated = assistant.translate(message.body, language)
                _uiState.update {
                    it.copy(
                        translating = false,
                        translation = ChatTranslation(message.body, translated),
                    )
                }
            } catch (error: ApiException) {
                _uiState.update {
                    it.copy(translating = false, errorRes = assistantErrorRes(error))
                }
            } catch (_: IOException) {
                _uiState.update {
                    it.copy(translating = false, errorRes = R.string.error_network)
                }
            }
        }
    }

    fun dismissTranslation() {
        _uiState.update { it.copy(translation = null) }
    }

    /** Reports one message of this chat to the moderation team. */
    fun reportMessage(messageId: String, reason: String, details: String) {
        val safety = safetyRepository ?: return
        if (_uiState.value.reporting) return
        _uiState.update { it.copy(reporting = true, errorRes = null) }
        viewModelScope.launch {
            try {
                safety.reportMessage(messageId, conversationId, reason, details)
                _uiState.update { it.copy(reporting = false, reportSent = true) }
            } catch (error: ApiException) {
                _uiState.update { it.copy(reporting = false, errorRes = safetyErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(reporting = false, errorRes = R.string.error_network) }
            }
        }
    }

    fun consumeReportSent() {
        _uiState.update { it.copy(reportSent = false) }
    }

    /**
     * Uploads and sends a photo, file or voice note. The text in the input
     * becomes the caption.
     */
    fun sendAttachment(data: ByteArray, fileName: String?, durationMs: Long? = null) {
        val current = _uiState.value
        if (current.uploading) return
        if (data.isEmpty()) {
            _uiState.update { it.copy(errorRes = R.string.error_unsupported_file) }
            return
        }
        if (data.size > MAX_ATTACHMENT_BYTES) {
            _uiState.update { it.copy(errorRes = R.string.error_file_too_large) }
            return
        }
        val caption = current.input
        _uiState.update { it.copy(uploading = true, errorRes = null) }
        viewModelScope.launch {
            try {
                repository.sendAttachment(conversationId, data, fileName, durationMs, caption)
                _uiState.update {
                    it.copy(
                        uploading = false,
                        input = if (it.input == caption) "" else it.input,
                    )
                }
            } catch (error: ApiException) {
                _uiState.update { it.copy(uploading = false, errorRes = attachmentErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(uploading = false, errorRes = R.string.error_network) }
            }
        }
    }

    fun retry(messageId: String) {
        viewModelScope.launch {
            try {
                repository.retryMessage(messageId)
            } catch (_: Exception) {
                // The message stays FAILED; the user can tap retry again.
            }
        }
    }

    /** Edits an own message. Empty text and errors leave the message as it was. */
    fun editMessage(messageId: String, newBody: String) {
        if (newBody.isBlank()) return
        _uiState.update { it.copy(errorRes = null) }
        viewModelScope.launch {
            try {
                repository.editMessage(conversationId, messageId, newBody)
            } catch (error: ApiException) {
                _uiState.update { it.copy(errorRes = chatErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(errorRes = R.string.error_network) }
            }
        }
    }

    /** Deletes an own message for everyone. */
    fun deleteMessage(messageId: String) {
        _uiState.update { it.copy(errorRes = null) }
        viewModelScope.launch {
            try {
                repository.deleteMessage(conversationId, messageId)
            } catch (error: ApiException) {
                _uiState.update { it.copy(errorRes = chatErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(errorRes = R.string.error_network) }
            }
        }
    }

    /** Starts a voice or video call in this chat. Reports start errors in the chat. */
    suspend fun startCall(kind: String): Boolean {
        val current = _uiState.value
        if (current.isGroup) return false
        val calls = callRepository ?: return false
        return try {
            calls.startCall(conversationId, kind, current.title.ifBlank { "Chat" }, true)
            true
        } catch (error: ApiException) {
            _uiState.update {
                it.copy(
                    errorRes = if (error.statusCode == 503) {
                        R.string.error_calls_disabled
                    } else {
                        R.string.error_call_failed
                    },
                )
            }
            false
        } catch (_: IOException) {
            val mapped = calls.errorRes.value ?: R.string.error_network
            _uiState.update { it.copy(errorRes = mapped) }
            false
        } catch (_: Exception) {
            val mapped = calls.errorRes.value ?: R.string.error_call_failed
            _uiState.update { it.copy(errorRes = mapped) }
            false
        }
    }

    companion object {
        fun factory(
            repository: ChatRepository,
            conversationId: String,
            callRepository: CallRepository? = null,
            assistantRepository: AssistantRepository? = null,
            safetyRepository: SafetyRepository? = null,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                ChatViewModel(
                    repository,
                    conversationId,
                    callRepository,
                    assistantRepository,
                    safetyRepository,
                )
            }
        }
    }
}

private fun clockFlow() = flow {
    while (true) {
        emit(System.currentTimeMillis())
        delay(15_000L)
    }
}

@StringRes
fun attachmentErrorRes(error: ApiException): Int = when (error.statusCode) {
    400 -> R.string.error_unsupported_file
    413 -> R.string.error_file_too_large
    403 -> R.string.error_not_allowed
    else -> chatErrorRes(error)
}
