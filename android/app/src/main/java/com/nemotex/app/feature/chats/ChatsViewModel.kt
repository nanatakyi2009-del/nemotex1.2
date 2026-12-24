package com.nemotex.app.feature.chats

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.nemotex.app.R
import com.nemotex.app.data.chat.ChatRepository
import com.nemotex.app.data.local.ConversationEntity
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.feature.auth.AuthValidation
import com.nemotex.app.feature.auth.FieldError
import com.nemotex.app.feature.auth.fieldErrorRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

data class ChatsUiState(
    val conversations: List<ConversationEntity> = emptyList(),
    val loading: Boolean = true,
    @param:StringRes val errorRes: Int? = null,
    val newChatOpen: Boolean = false,
    val newChatUsername: String = "",
    val newChatFieldError: FieldError? = null,
    @param:StringRes val newChatErrorRes: Int? = null,
    val openingChat: Boolean = false,
    val openedConversationId: String? = null,
    val newGroupOpen: Boolean = false,
    val newGroupTitle: String = "",
    val newGroupDescription: String = "",
    val newGroupUsernames: String = "",
    @param:StringRes val newGroupErrorRes: Int? = null,
    val creatingGroup: Boolean = false,
)

class ChatsViewModel(private val repository: ChatRepository) : ViewModel() {
    private val _uiState = MutableStateFlow(ChatsUiState())
    val uiState: StateFlow<ChatsUiState> = _uiState.asStateFlow()

    init {
        repository.start()
        viewModelScope.launch {
            repository.conversations().collect { list ->
                _uiState.update { it.copy(conversations = list, loading = false) }
            }
        }
        refresh()
    }

    fun refresh() {
        _uiState.update { it.copy(errorRes = null) }
        viewModelScope.launch {
            try {
                repository.refreshConversations()
            } catch (error: ApiException) {
                _uiState.update { it.copy(loading = false, errorRes = chatErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(loading = false, errorRes = R.string.error_network) }
            }
        }
    }

    fun openNewChat() {
        _uiState.update {
            it.copy(newChatOpen = true, newChatUsername = "", newChatFieldError = null, newChatErrorRes = null)
        }
    }

    fun dismissNewChat() {
        _uiState.update {
            it.copy(newChatOpen = false, newChatFieldError = null, newChatErrorRes = null, openingChat = false)
        }
    }

    fun onNewChatUsernameChange(value: String) {
        _uiState.update {
            it.copy(newChatUsername = value.lowercase(), newChatFieldError = null, newChatErrorRes = null)
        }
    }

    fun submitNewChat() {
        val current = _uiState.value
        if (current.openingChat) return
        val usernameError = AuthValidation.username(current.newChatUsername)
        if (usernameError != null) {
            _uiState.update { it.copy(newChatFieldError = usernameError, newChatErrorRes = null) }
            return
        }
        _uiState.update {
            it.copy(openingChat = true, newChatFieldError = null, newChatErrorRes = null)
        }
        viewModelScope.launch {
            try {
                val conversationId = repository.openConversation(current.newChatUsername)
                _uiState.update {
                    it.copy(openingChat = false, newChatOpen = false, openedConversationId = conversationId)
                }
            } catch (error: ApiException) {
                _uiState.update { it.copy(openingChat = false, newChatErrorRes = newChatErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(openingChat = false, newChatErrorRes = R.string.error_network) }
            }
        }
    }

    fun openNewGroup() {
        _uiState.update {
            it.copy(
                newGroupOpen = true,
                newGroupTitle = "",
                newGroupDescription = "",
                newGroupUsernames = "",
                newGroupErrorRes = null,
            )
        }
    }

    fun dismissNewGroup() {
        _uiState.update { it.copy(newGroupOpen = false, newGroupErrorRes = null, creatingGroup = false) }
    }

    fun onNewGroupTitleChange(value: String) {
        _uiState.update { it.copy(newGroupTitle = value, newGroupErrorRes = null) }
    }

    fun onNewGroupDescriptionChange(value: String) {
        _uiState.update { it.copy(newGroupDescription = value) }
    }

    fun onNewGroupUsernamesChange(value: String) {
        _uiState.update { it.copy(newGroupUsernames = value, newGroupErrorRes = null) }
    }

    fun submitNewGroup() {
        val current = _uiState.value
        if (current.creatingGroup) return
        val title = current.newGroupTitle.trim()
        if (title.isEmpty() || title.length > 80) {
            _uiState.update { it.copy(newGroupErrorRes = R.string.error_group_title) }
            return
        }
        val usernames = current.newGroupUsernames
            .split(',', '\n', ' ')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (usernames.isEmpty()) {
            _uiState.update { it.copy(newGroupErrorRes = R.string.chats_group_empty_members) }
            return
        }
        if (usernames.any { AuthValidation.username(it) != null } || usernames.size > 49) {
            _uiState.update { it.copy(newGroupErrorRes = R.string.error_invalid_username) }
            return
        }
        val description = current.newGroupDescription.trim().ifEmpty { null }
        _uiState.update { it.copy(creatingGroup = true, newGroupErrorRes = null) }
        viewModelScope.launch {
            try {
                val conversationId = repository.createGroup(title, description, usernames)
                _uiState.update {
                    it.copy(
                        creatingGroup = false,
                        newGroupOpen = false,
                        openedConversationId = conversationId,
                    )
                }
            } catch (error: ApiException) {
                _uiState.update { it.copy(creatingGroup = false, newGroupErrorRes = groupErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(creatingGroup = false, newGroupErrorRes = R.string.error_network) }
            }
        }
    }

    fun consumeOpenedConversation() {
        _uiState.update { it.copy(openedConversationId = null) }
    }

    companion object {
        fun factory(repository: ChatRepository): ViewModelProvider.Factory = viewModelFactory {
            initializer { ChatsViewModel(repository) }
        }
    }
}

@StringRes
fun chatErrorRes(error: ApiException): Int = when (error.statusCode) {
    401 -> R.string.error_session_expired
    403 -> R.string.error_not_allowed
    404 -> R.string.error_not_found
    429 -> R.string.error_too_many_attempts
    else -> R.string.error_generic
}

@StringRes
private fun newChatErrorRes(error: ApiException): Int = when (error.statusCode) {
    400 -> R.string.error_self_chat
    404 -> R.string.error_user_not_found
    429 -> R.string.error_too_many_attempts
    else -> R.string.error_generic
}

@StringRes
fun groupErrorRes(error: ApiException): Int = when (error.statusCode) {
    400 -> R.string.error_not_allowed
    403 -> R.string.error_not_allowed
    404 -> R.string.error_user_not_found
    409 -> R.string.error_already_member
    else -> chatErrorRes(error)
}
