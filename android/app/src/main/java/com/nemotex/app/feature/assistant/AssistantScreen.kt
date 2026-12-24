package com.nemotex.app.feature.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nemotex.app.R
import com.nemotex.app.data.assistant.AssistantRepository
import com.nemotex.app.data.assistant.OnDeviceAssistant
import com.nemotex.app.data.assistant.OnDeviceStatus
import com.nemotex.app.ui.components.NemoErrorState
import com.nemotex.app.ui.components.NemoLoadingState
import com.nemotex.app.ui.components.NemoScreen

@Composable
fun AssistantScreen(
    assistantRepository: AssistantRepository,
    onDeviceAssistant: OnDeviceAssistant,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AssistantViewModel = viewModel(
        factory = AssistantViewModel.factory(assistantRepository, onDeviceAssistant),
    ),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    NemoScreen(
        title = stringResource(R.string.assistant_title),
        onBack = onBack,
        modifier = modifier,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .navigationBarsPadding(),
        ) {
            val errorRes = state.errorRes
            val blocked = !state.available &&
                !state.deviceNeedsDownload &&
                state.deviceStatus != OnDeviceStatus.DOWNLOADING
            when {
                state.checking -> NemoLoadingState(text = stringResource(R.string.assistant_checking))
                state.serverEnabled == null && !state.available -> NemoErrorState(
                    message = stringResource(errorRes ?: R.string.error_generic),
                    retryText = stringResource(R.string.action_try_again),
                    onRetry = viewModel::loadConfig,
                )
                blocked -> Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = stringResource(R.string.assistant_disabled),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.assistant_device_unavailable),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> {
                    if (state.serverReady && state.deviceReady) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilterChip(
                                selected = state.mode == AssistantMode.SERVER,
                                onClick = { viewModel.switchMode(AssistantMode.SERVER) },
                                label = { Text(stringResource(R.string.assistant_mode_server)) },
                            )
                            FilterChip(
                                selected = state.mode == AssistantMode.DEVICE,
                                onClick = { viewModel.switchMode(AssistantMode.DEVICE) },
                                label = { Text(stringResource(R.string.assistant_mode_device)) },
                            )
                        }
                    }
                    if (state.mode == AssistantMode.DEVICE && state.deviceReady) {
                        Text(
                            text = stringResource(R.string.assistant_on_device_note),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    if (state.deviceNeedsDownload || state.downloading) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(
                                    if (state.downloading) R.string.assistant_downloading_model
                                    else R.string.assistant_download_prompt,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(
                                onClick = viewModel::downloadModel,
                                enabled = !state.downloading,
                            ) {
                                Text(stringResource(R.string.assistant_download_model))
                            }
                        }
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        if (state.messages.isEmpty()) {
                            Text(
                                text = stringResource(R.string.assistant_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.Center).padding(24.dp),
                            )
                        } else {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                                    horizontal = 16.dp,
                                    vertical = 12.dp,
                                ),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                itemsIndexed(state.messages, key = { index, _ -> index }) { _, message ->
                                    val mine = message.role == "user"
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(18.dp),
                                            color = if (mine) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.surface
                                            },
                                            contentColor = if (mine) {
                                                MaterialTheme.colorScheme.onPrimary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                            modifier = Modifier.widthIn(max = 300.dp),
                                        ) {
                                            Text(
                                                text = message.content,
                                                style = MaterialTheme.typography.bodyLarge,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (state.sending) {
                        Text(
                            text = stringResource(R.string.assistant_thinking),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    if (errorRes != null) {
                        Text(
                            text = stringResource(errorRes),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        OutlinedTextField(
                            value = state.input,
                            onValueChange = viewModel::onInputChange,
                            placeholder = { Text(stringResource(R.string.assistant_input_hint)) },
                            modifier = Modifier.weight(1f),
                            maxLines = 4,
                            shape = RoundedCornerShape(20.dp),
                        )
                        IconButton(
                            onClick = viewModel::send,
                            enabled = state.input.isNotBlank() && !state.sending && state.canChat,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = stringResource(R.string.chat_send),
                            )
                        }
                    }
                }
            }
        }
    }
}
