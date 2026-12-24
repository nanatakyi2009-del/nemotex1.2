package com.nemotex.app.feature.chats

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nemotex.app.R
import com.nemotex.app.data.chat.ChatRepository
import com.nemotex.app.data.local.ConversationEntity
import com.nemotex.app.data.studio.AvatarCodec
import com.nemotex.app.feature.auth.fieldErrorRes
import com.nemotex.app.ui.brand.PixelAvatar
import com.nemotex.app.ui.components.NemoCard
import com.nemotex.app.ui.components.NemoEmptyState
import com.nemotex.app.ui.components.NemoErrorState
import com.nemotex.app.ui.components.NemoLoadingState
import com.nemotex.app.ui.components.NemoScreen
import com.nemotex.app.ui.components.NemoTextField

@Composable
fun ChatsScreen(
    chatRepository: ChatRepository,
    onOpenNearby: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenConversation: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ChatsViewModel = viewModel(factory = ChatsViewModel.factory(chatRepository)),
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
        title = stringResource(R.string.chats_title),
        modifier = modifier,
        actions = {
            TextButton(onClick = onOpenNearby) {
                Text(stringResource(R.string.nearby_open))
            }
            IconButton(onClick = viewModel::openNewChat) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = stringResource(R.string.chats_new_chat),
                )
            }
            TextButton(onClick = viewModel::openNewGroup) {
                Text(stringResource(R.string.chats_new_group))
            }
            IconButton(onClick = onOpenSettings) {
                Icon(
                    imageVector = Icons.Filled.Settings,
                    contentDescription = stringResource(R.string.settings_title),
                )
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            val errorRes = state.errorRes
            when {
                state.loading -> NemoLoadingState(text = stringResource(R.string.chats_loading))
                errorRes != null && state.conversations.isEmpty() -> NemoErrorState(
                    message = stringResource(errorRes),
                    retryText = stringResource(R.string.action_try_again),
                    onRetry = viewModel::refresh,
                )
                state.conversations.isEmpty() -> NemoEmptyState(
                    title = stringResource(R.string.chats_empty_title),
                    body = stringResource(R.string.chats_empty_body),
                    actionText = stringResource(R.string.chats_new_chat),
                    onAction = viewModel::openNewChat,
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        horizontal = 16.dp,
                        vertical = 8.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(state.conversations, key = { it.id }) { conversation ->
                        ConversationRow(
                            conversation = conversation,
                            onClick = { onOpenConversation(conversation.id) },
                        )
                    }
                }
            }
        }

        if (state.newChatOpen) {
            NewChatDialog(
                username = state.newChatUsername,
                fieldErrorRes = state.newChatFieldError?.let { fieldErrorRes(it) },
                errorRes = state.newChatErrorRes,
                busy = state.openingChat,
                onUsernameChange = viewModel::onNewChatUsernameChange,
                onConfirm = viewModel::submitNewChat,
                onDismiss = viewModel::dismissNewChat,
            )
        }

        if (state.newGroupOpen) {
            NewGroupDialog(
                title = state.newGroupTitle,
                description = state.newGroupDescription,
                usernames = state.newGroupUsernames,
                errorRes = state.newGroupErrorRes,
                busy = state.creatingGroup,
                onTitleChange = viewModel::onNewGroupTitleChange,
                onDescriptionChange = viewModel::onNewGroupDescriptionChange,
                onUsernamesChange = viewModel::onNewGroupUsernamesChange,
                onConfirm = viewModel::submitNewGroup,
                onDismiss = viewModel::dismissNewGroup,
            )
        }
    }
}

@Composable
private fun ConversationRow(
    conversation: ConversationEntity,
    onClick: () -> Unit,
) {
    NemoCard(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val avatar = AvatarCodec.decode(conversation.peerAvatar)
            if (avatar != null) {
                PixelAvatar(config = avatar, size = 44.dp)
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = conversation.title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (conversation.isNearby) {
                        Text(
                            text = " · ${stringResource(R.string.chat_nearby_badge)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    if (conversation.isGroup) {
                        val members = conversation.memberCount
                        if (members != null && members > 0) {
                            Spacer(Modifier.height(0.dp))
                            Text(
                                text = " · $members",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                val preview = conversation.lastMessagePreview
                if (!preview.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = preview,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (conversation.unreadCount > 0) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.padding(start = 8.dp),
                ) {
                    Text(
                        text = conversation.unreadCount.toString(),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun NewChatDialog(
    username: String,
    fieldErrorRes: Int?,
    errorRes: Int?,
    busy: Boolean,
    onUsernameChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.chats_new_chat_title)) },
        text = {
            Column {
                NemoTextField(
                    value = username,
                    onValueChange = onUsernameChange,
                    label = stringResource(R.string.label_username),
                    errorText = fieldErrorRes?.let { stringResource(it) },
                )
                if (errorRes != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(errorRes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !busy) {
                Text(stringResource(R.string.action_start_chat))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun NewGroupDialog(
    title: String,
    description: String,
    usernames: String,
    errorRes: Int?,
    busy: Boolean,
    onTitleChange: (String) -> Unit,
    onDescriptionChange: (String) -> Unit,
    onUsernamesChange: (String) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(stringResource(R.string.chats_new_group_title)) },
        text = {
            Column {
                NemoTextField(
                    value = title,
                    onValueChange = onTitleChange,
                    label = stringResource(R.string.chats_group_title_label),
                )
                Spacer(Modifier.height(8.dp))
                NemoTextField(
                    value = description,
                    onValueChange = onDescriptionChange,
                    label = stringResource(R.string.chats_group_description_label),
                )
                Spacer(Modifier.height(8.dp))
                NemoTextField(
                    value = usernames,
                    onValueChange = onUsernamesChange,
                    label = stringResource(R.string.chats_group_members_label),
                )
                if (errorRes != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(errorRes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = !busy) {
                Text(stringResource(R.string.action_start_chat))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}
