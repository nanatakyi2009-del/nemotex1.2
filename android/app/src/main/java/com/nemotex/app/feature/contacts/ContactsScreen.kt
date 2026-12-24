package com.nemotex.app.feature.contacts

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.nemotex.app.R
import com.nemotex.app.data.auth.AuthRepository
import com.nemotex.app.data.chat.ChatRepository
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.ContactDto
import com.nemotex.app.data.remote.UserSearchDto
import com.nemotex.app.feature.settings.settingsErrorRes
import com.nemotex.app.ui.components.NemoCard
import com.nemotex.app.ui.components.NemoErrorState
import com.nemotex.app.ui.components.NemoLoadingState
import com.nemotex.app.ui.components.NemoPrimaryButton
import com.nemotex.app.ui.components.NemoScreen
import com.nemotex.app.ui.components.NemoTextField
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException

data class ContactsUiState(
    val contacts: List<ContactDto> = emptyList(),
    val loading: Boolean = true,
    val query: String = "",
    val results: List<UserSearchDto> = emptyList(),
    val searched: Boolean = false,
    val searching: Boolean = false,
    val busy: Boolean = false,
    val openedConversationId: String? = null,
    @param:StringRes val errorRes: Int? = null,
    @param:StringRes val infoRes: Int? = null,
)

class ContactsViewModel(
    private val authRepository: AuthRepository,
    private val chatRepository: ChatRepository,
) : ViewModel() {
    private val _uiState = MutableStateFlow(ContactsUiState())
    val uiState: StateFlow<ContactsUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load() {
        _uiState.update { it.copy(loading = true, errorRes = null) }
        viewModelScope.launch {
            try {
                val contacts = authRepository.listContacts()
                _uiState.update { it.copy(contacts = contacts, loading = false) }
            } catch (error: ApiException) {
                _uiState.update { it.copy(loading = false, errorRes = contactsErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(loading = false, errorRes = R.string.error_network) }
            }
        }
    }

    fun onQueryChange(value: String) {
        _uiState.update {
            it.copy(
                query = value.lowercase(),
                results = emptyList(),
                searched = false,
                errorRes = null,
                infoRes = null,
            )
        }
    }

    fun search() {
        val current = _uiState.value
        if (current.searching) return
        val query = current.query.trim()
        if (!USERNAME_PATTERN.matches(query)) {
            _uiState.update { it.copy(errorRes = R.string.error_search_query, infoRes = null) }
            return
        }
        _uiState.update {
            it.copy(searching = true, searched = false, results = emptyList(), errorRes = null, infoRes = null)
        }
        viewModelScope.launch {
            try {
                val results = authRepository.searchUsers(query)
                _uiState.update {
                    it.copy(searching = false, searched = true, results = results)
                }
            } catch (error: ApiException) {
                _uiState.update {
                    it.copy(
                        searching = false,
                        errorRes = if (error.statusCode == 400) {
                            R.string.error_search_query
                        } else {
                            contactsErrorRes(error)
                        },
                    )
                }
            } catch (_: IOException) {
                _uiState.update { it.copy(searching = false, errorRes = R.string.error_network) }
            }
        }
    }

    fun addContact(username: String) {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, errorRes = null, infoRes = null) }
        viewModelScope.launch {
            try {
                val added = authRepository.addContact(username)
                val contacts = authRepository.listContacts()
                _uiState.update {
                    it.copy(
                        contacts = contacts,
                        results = it.results.filterNot { row -> row.username == added.username },
                        busy = false,
                        infoRes = R.string.contacts_added_info,
                    )
                }
            } catch (error: ApiException) {
                _uiState.update { it.copy(busy = false, errorRes = contactsErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(busy = false, errorRes = R.string.error_network) }
            }
        }
    }

    fun removeContact(userId: String) {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, errorRes = null, infoRes = null) }
        viewModelScope.launch {
            try {
                authRepository.removeContact(userId)
                val contacts = authRepository.listContacts()
                _uiState.update {
                    it.copy(contacts = contacts, busy = false, infoRes = R.string.contacts_removed_info)
                }
            } catch (error: ApiException) {
                _uiState.update { it.copy(busy = false, errorRes = contactsErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(busy = false, errorRes = R.string.error_network) }
            }
        }
    }

    /** Opens (or creates) the direct chat with a contact or search result. */
    fun openChat(username: String) {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, errorRes = null, infoRes = null) }
        viewModelScope.launch {
            try {
                val conversationId = chatRepository.openConversation(username)
                _uiState.update { it.copy(busy = false, openedConversationId = conversationId) }
            } catch (error: ApiException) {
                _uiState.update { it.copy(busy = false, errorRes = contactsErrorRes(error)) }
            } catch (_: IOException) {
                _uiState.update { it.copy(busy = false, errorRes = R.string.error_network) }
            }
        }
    }

    fun consumeOpenedConversation() {
        _uiState.update { it.copy(openedConversationId = null) }
    }

    companion object {
        private val USERNAME_PATTERN = Regex("^[a-z0-9_]{2,30}$")

        fun factory(
            authRepository: AuthRepository,
            chatRepository: ChatRepository,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { ContactsViewModel(authRepository, chatRepository) }
        }
    }
}

@StringRes
private fun contactsErrorRes(error: ApiException): Int = when (error.statusCode) {
    400 -> R.string.error_contact_self
    404 -> R.string.error_user_not_found
    409 -> R.string.error_contact_exists
    401 -> R.string.error_session_expired
    429 -> R.string.error_too_many_attempts
    else -> R.string.error_generic
}

@Composable
fun ContactsScreen(
    authRepository: AuthRepository,
    chatRepository: ChatRepository,
    onBack: () -> Unit,
    onOpenConversation: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ContactsViewModel = viewModel(
        factory = ContactsViewModel.factory(authRepository, chatRepository),
    ),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(state.openedConversationId) {
        val id = state.openedConversationId
        if (id != null) {
            viewModel.consumeOpenedConversation()
            onOpenConversation(id)
        }
    }

    NemoScreen(
        title = stringResource(R.string.contacts_title),
        onBack = onBack,
        modifier = modifier,
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            val errorRes = state.errorRes
            val infoRes = state.infoRes
            if (state.loading && state.contacts.isEmpty()) {
                NemoLoadingState(text = stringResource(R.string.contacts_loading))
            } else if (errorRes != null && state.contacts.isEmpty()) {
                NemoErrorState(
                    message = stringResource(errorRes),
                    retryText = stringResource(R.string.action_try_again),
                    onRetry = viewModel::load,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    item(key = "search") {
                        Column {
                            NemoTextField(
                                value = state.query,
                                onValueChange = viewModel::onQueryChange,
                                label = stringResource(R.string.contacts_search_hint),
                            )
                            Spacer(Modifier.height(8.dp))
                            NemoPrimaryButton(
                                text = if (state.searching) {
                                    stringResource(R.string.chats_loading)
                                } else {
                                    stringResource(R.string.contacts_search)
                                },
                                onClick = viewModel::search,
                                enabled = !state.searching && state.query.isNotBlank(),
                            )
                            if (errorRes != null) {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = stringResource(errorRes),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            if (infoRes != null) {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = stringResource(infoRes),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }

                    if (state.searched) {
                        item(key = "results-header") {
                            Text(
                                text = stringResource(R.string.contacts_results),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        if (state.results.isEmpty()) {
                            item(key = "no-results") {
                                Text(
                                    text = stringResource(R.string.contacts_no_results),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        items(state.results, key = { "result-${it.id}" }) { user ->
                            val isContact = state.contacts.any { it.userId == user.id }
                            NemoCard(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    PersonText(
                                        displayName = user.displayName,
                                        username = user.username,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (isContact) {
                                        Text(
                                            text = stringResource(R.string.contacts_added),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    } else {
                                        TextButton(
                                            onClick = { viewModel.addContact(user.username) },
                                            enabled = !state.busy,
                                        ) {
                                            Text(stringResource(R.string.contacts_add))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item(key = "contacts-header") {
                        Text(
                            text = stringResource(R.string.contacts_title),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    if (state.contacts.isEmpty()) {
                        item(key = "empty") {
                            Text(
                                text = stringResource(R.string.contacts_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    items(state.contacts, key = { "contact-${it.userId}" }) { contact ->
                        NemoCard(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PersonText(
                                    displayName = contact.displayName,
                                    username = contact.username,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { viewModel.openChat(contact.username) },
                                )
                                TextButton(
                                    onClick = { viewModel.removeContact(contact.userId) },
                                    enabled = !state.busy,
                                ) {
                                    Text(stringResource(R.string.contacts_remove))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PersonText(displayName: String, username: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(text = displayName, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(2.dp))
        Text(
            text = stringResource(R.string.settings_username, username),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
