package com.nemotex.app.feature.groups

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
import com.nemotex.app.data.remote.MemberDto
import com.nemotex.app.feature.auth.AuthValidation
import com.nemotex.app.feature.chats.groupErrorRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

data class ConversationInfoUiState(
    val conversation: ConversationEntity? = null,
    val members: List<MemberDto> = emptyList(),
    val loading: Boolean = true,
    @param:StringRes val errorRes: Int? = null,
    @param:StringRes val infoRes: Int? = null,
    val titleInput: String = "",
    val descriptionInput: String = "",
    val addMemberUsername: String = "",
    @param:StringRes val addMemberErrorRes: Int? = null,
    val busy: Boolean = false,
    val left: Boolean = false,
)

class ConversationInfoViewModel(
    private val repository: ChatRepository,
    private val conversationId: String,
) : ViewModel() {
    private val _uiState = MutableStateFlow(ConversationInfoUiState())
    val uiState: StateFlow<ConversationInfoUiState> = _uiState.asStateFlow()
    private var inputsInitialized = false

    init {
        repository.start()
        viewModelScope.launch {
            repository.conversation(conversationId).collect { conversation ->
                if (conversation == null) return@collect
                _uiState.update { state ->
                    val initialized = inputsInitialized
                    inputsInitialized = true
                    state.copy(
                        conversation = conversation,
                        loading = false,
                        titleInput = if (initialized) state.titleInput else conversation.title,
                        descriptionInput = if (initialized) state.descriptionInput else conversation.description.orEmpty(),
                    )
                }
                if (conversation.isGroup) runCatching { loadMembers() }
            }
        }
    }

    fun myUserId(): String? = repository.currentUserId()

    private suspend fun loadMembers() {
        val members = repository.listMembers(conversationId)
        _uiState.update { it.copy(members = members) }
    }

    fun onTitleChange(value: String) {
        _uiState.update { it.copy(titleInput = value, infoRes = null, errorRes = null) }
    }

    fun onDescriptionChange(value: String) {
        _uiState.update { it.copy(descriptionInput = value, infoRes = null, errorRes = null) }
    }

    fun onAddMemberUsernameChange(value: String) {
        _uiState.update {
            it.copy(addMemberUsername = value.lowercase(), addMemberErrorRes = null, errorRes = null)
        }
    }

    fun saveDetails() {
        val current = _uiState.value
        if (current.busy) return
        val title = current.titleInput.trim()
        if (title.isEmpty() || title.length > 80) {
            _uiState.update { it.copy(errorRes = R.string.error_group_title) }
            return
        }
        val description = current.descriptionInput.trim()
        runAction(
            onError = { error -> groupErrorRes(error) },
            onSuccess = { R.string.info_saved },
        ) {
            repository.updateConversation(
                conversationId,
                title = title,
                description = description,
            )
        }
    }

    fun setDisappearing(seconds: Int) {
        if (_uiState.value.busy) return
        runAction(
            onError = { error -> groupErrorRes(error) },
            onSuccess = { R.string.info_saved },
        ) {
            repository.updateConversation(conversationId, disappearingSeconds = seconds)
        }
    }

    fun addMember() {
        val current = _uiState.value
        if (current.busy) return
        val username = current.addMemberUsername.trim()
        if (AuthValidation.username(username) != null) {
            _uiState.update { it.copy(addMemberErrorRes = R.string.error_invalid_username) }
            return
        }
        _uiState.update { it.copy(busy = true, addMemberErrorRes = null, errorRes = null) }
        viewModelScope.launch {
            try {
                repository.addMember(conversationId, username)
                loadMembers()
                _uiState.update { it.copy(busy = false, addMemberUsername = "") }
            } catch (error: ApiException) {
                _uiState.update {
                    it.copy(
                        busy = false,
                        addMemberErrorRes = if (error.statusCode == 404) {
                            R.string.error_user_not_found
                        } else {
                            groupErrorRes(error)
                        },
                    )
                }
            } catch (_: IOException) {
                _uiState.update { it.copy(busy = false, addMemberErrorRes = R.string.error_network) }
            }
        }
    }

    fun removeMember(userId: String) {
        if (_uiState.value.busy) return
        runAction(
            onError = { error -> groupErrorRes(error) },
            onSuccess = { null },
        ) {
            repository.removeMember(conversationId, userId)
            loadMembers()
        }
    }

    fun toggleRole(member: MemberDto) {
        if (_uiState.value.busy) return
        val newRole = if (member.role == "ADMIN") "MEMBER" else "ADMIN"
        runAction(
            onError = { error -> groupErrorRes(error) },
            onSuccess = { null },
        ) {
            repository.setMemberRole(conversationId, member.userId, newRole)
            loadMembers()
        }
    }

    fun leaveGroup() {
        val myId = myUserId() ?: return
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, errorRes = null) }
        viewModelScope.launch {
            try {
                repository.removeMember(conversationId, myId)
                _uiState.update { it.copy(busy = false, left = true) }
            } catch (error: ApiException) {
                _uiState.update { it.copy(busy = false, errorRes = groupErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(busy = false, errorRes = R.string.error_network) }
            }
        }
    }

    private fun runAction(
        onError: (ApiException) -> Int,
        onSuccess: () -> Int?,
        block: suspend () -> Unit,
    ) {
        _uiState.update { it.copy(busy = true, errorRes = null, infoRes = null) }
        viewModelScope.launch {
            try {
                block()
                _uiState.update { it.copy(busy = false, infoRes = onSuccess()) }
            } catch (error: ApiException) {
                _uiState.update { it.copy(busy = false, errorRes = onError(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(busy = false, errorRes = R.string.error_network) }
            }
        }
    }

    companion object {
        fun factory(repository: ChatRepository, conversationId: String): ViewModelProvider.Factory =
            viewModelFactory {
                initializer { ConversationInfoViewModel(repository, conversationId) }
            }
    }
}
