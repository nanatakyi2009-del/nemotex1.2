package com.nemotex.app.feature.groups

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nemotex.app.R
import com.nemotex.app.data.chat.ChatRepository
import com.nemotex.app.data.remote.MemberDto
import com.nemotex.app.feature.chats.DISAPPEARING_OPTIONS
import com.nemotex.app.feature.chats.disappearingLabelRes
import com.nemotex.app.ui.components.NemoCard
import com.nemotex.app.ui.components.NemoLoadingState
import com.nemotex.app.ui.components.NemoScreen
import com.nemotex.app.ui.components.NemoSecondaryButton
import com.nemotex.app.ui.components.NemoTextField

@Composable
fun ConversationInfoScreen(
    chatRepository: ChatRepository,
    conversationId: String,
    onBack: () -> Unit,
    onLeft: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ConversationInfoViewModel = viewModel(
        key = "info-$conversationId",
        factory = ConversationInfoViewModel.factory(chatRepository, conversationId),
    ),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val myId = remember { viewModel.myUserId() }

    LaunchedEffect(state.left) {
        if (state.left) onLeft()
    }

    val conversation = state.conversation
    NemoScreen(
        title = stringResource(
            if (conversation?.isGroup == true) R.string.info_group_title else R.string.info_title,
        ),
        onBack = onBack,
        modifier = modifier,
    ) { padding ->
        if (state.loading || conversation == null) {
            NemoLoadingState(text = stringResource(R.string.chats_loading))
            return@NemoScreen
        }
        val myRole = conversation.myRole
        val canManage = conversation.isGroup && (myRole == "OWNER" || myRole == "ADMIN")
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val errorRes = state.errorRes
            if (errorRes != null) {
                Text(
                    text = stringResource(errorRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            val infoRes = state.infoRes
            if (infoRes != null) {
                Text(
                    text = stringResource(infoRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (conversation.isGroup) {
                NemoCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.info_group_name),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Spacer(Modifier.height(6.dp))
                    if (canManage) {
                        NemoTextField(
                            value = state.titleInput,
                            onValueChange = viewModel::onTitleChange,
                            label = stringResource(R.string.chats_group_title_label),
                        )
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(
                            value = state.descriptionInput,
                            onValueChange = viewModel::onDescriptionChange,
                            label = { Text(stringResource(R.string.chats_group_description_label)) },
                            maxLines = 3,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(10.dp))
                        TextButton(
                            onClick = viewModel::saveDetails,
                            enabled = !state.busy,
                        ) {
                            Text(stringResource(R.string.action_save))
                        }
                    } else {
                        Text(
                            text = conversation.title,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        val description = conversation.description
                        if (!description.isNullOrBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            NemoCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.info_disappearing),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.info_disappearing_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                val selected = conversation.disappearingSeconds ?: 0
                val enabled = !state.busy && (canManage || !conversation.isGroup)
                DISAPPEARING_OPTIONS.forEach { option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = enabled) { viewModel.setDisappearing(option) }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selected == option,
                            onClick = if (enabled) ({ viewModel.setDisappearing(option) }) else null,
                            enabled = enabled,
                        )
                        Text(
                            text = stringResource(disappearingLabelRes(option)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (enabled) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }

            if (conversation.isGroup) {
                NemoCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(
                            R.string.info_members,
                            conversation.memberCount ?: state.members.size,
                        ),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(6.dp))
                    state.members.forEach { member ->
                        MemberRow(
                            member = member,
                            myId = myId,
                            myRole = myRole,
                            busy = state.busy,
                            onToggleRole = { viewModel.toggleRole(member) },
                            onRemove = { viewModel.removeMember(member.userId) },
                        )
                    }
                    if (canManage) {
                        Spacer(Modifier.height(10.dp))
                        NemoTextField(
                            value = state.addMemberUsername,
                            onValueChange = viewModel::onAddMemberUsernameChange,
                            label = stringResource(R.string.info_add_member),
                            errorText = state.addMemberErrorRes?.let { stringResource(it) },
                        )
                        Spacer(Modifier.height(6.dp))
                        TextButton(
                            onClick = viewModel::addMember,
                            enabled = !state.busy && state.addMemberUsername.isNotBlank(),
                        ) {
                            Text(stringResource(R.string.action_add))
                        }
                    }
                }
                if (myRole != "OWNER") {
                    NemoSecondaryButton(
                        text = stringResource(R.string.action_leave),
                        onClick = viewModel::leaveGroup,
                        enabled = !state.busy,
                    )
                }
            }
        }
    }
}

@Composable
private fun MemberRow(
    member: MemberDto,
    myId: String?,
    myRole: String?,
    busy: Boolean,
    onToggleRole: () -> Unit,
    onRemove: () -> Unit,
) {
    val isMe = member.userId == myId
    val roleLabel = when (member.role) {
        "OWNER" -> R.string.info_member_owner
        "ADMIN" -> R.string.info_member_admin
        else -> R.string.info_member_member
    }
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isMe) {
                        "${member.displayName} (${stringResource(R.string.info_you)})"
                    } else {
                        member.displayName
                    },
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = "@${member.username} · ${stringResource(roleLabel)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Row {
            if (myRole == "OWNER" && member.role != "OWNER") {
                TextButton(onClick = onToggleRole, enabled = !busy) {
                    Text(
                        stringResource(
                            if (member.role == "ADMIN") R.string.info_make_member else R.string.info_make_admin,
                        ),
                    )
                }
            }
            val canRemove = !isMe && member.role != "OWNER" && (
                myRole == "OWNER" || (myRole == "ADMIN" && member.role == "MEMBER")
            )
            if (canRemove) {
                TextButton(onClick = onRemove, enabled = !busy) {
                    Text(stringResource(R.string.action_remove))
                }
            }
        }
    }
}
