package com.nemotex.app.feature.chats

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.nemotex.app.R
import com.nemotex.app.data.assistant.AssistantRepository
import com.nemotex.app.data.call.CallRepository
import com.nemotex.app.data.chat.ChatRepository
import com.nemotex.app.data.local.MessageEntity
import com.nemotex.app.data.local.MessageStatus
import com.nemotex.app.data.safety.SafetyRepository
import com.nemotex.app.push.ConversationVisibility
import com.nemotex.app.push.FirebasePush
import com.nemotex.app.ui.components.NemoErrorState
import com.nemotex.app.ui.components.NemoLoadingState
import com.nemotex.app.ui.components.NemoScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ChatScreen(
    chatRepository: ChatRepository,
    callRepository: CallRepository,
    conversationId: String,
    myUserId: String?,
    onBack: () -> Unit,
    onOpenInfo: () -> Unit,
    assistantRepository: AssistantRepository? = null,
    safetyRepository: SafetyRepository? = null,
    modifier: Modifier = Modifier,
    viewModel: ChatViewModel = viewModel(
        key = "chat-$conversationId",
        factory = ChatViewModel.factory(
            chatRepository,
            conversationId,
            callRepository,
            assistantRepository,
            safetyRepository,
        ),
    ),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    // A visible chat suppresses its notification and clears an old one.
    DisposableEffect(lifecycleOwner, conversationId) {
        val show = {
            ConversationVisibility.onConversationVisible(conversationId)
            FirebasePush.cancelConversation(context, conversationId)
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> show()
                Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_DESTROY ->
                    ConversationVisibility.onConversationHidden(conversationId)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) show()
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            ConversationVisibility.onConversationHidden(conversationId)
        }
    }
    var actionMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var editingMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var editText by remember { mutableStateOf("") }
    var deletingMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var reportingMessage by remember { mutableStateOf<MessageEntity?>(null) }
    var reportReason by remember { mutableStateOf("SPAM") }
    var reportDetails by remember { mutableStateOf("") }

    LaunchedEffect(state.reportSent) {
        if (state.reportSent) {
            viewModel.consumeReportSent()
            Toast.makeText(context, R.string.report_sent, Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(state.messages.size) {
        if (state.messages.isNotEmpty()) {
            listState.animateScrollToItem(state.messages.lastIndex)
        }
    }

    // Voice note recording and the microphone permission it needs.
    var recording by remember { mutableStateOf(false) }
    var recordStartedAt by remember { mutableStateOf(0L) }
    var recordingElapsedMs by remember { mutableStateOf(0L) }
    val recorder = remember { VoiceRecorder(context) }
    DisposableEffect(Unit) {
        onDispose { recorder.cancel() }
    }
    val cancelRecording: () -> Unit = {
        recorder.cancel()
        recording = false
        recordingElapsedMs = 0L
    }
    lateinit var stopRecording: () -> Unit
    val startRecording: () -> Unit = {
        recorder.onMaxDurationReached = { stopRecording() }
        recorder.onError = {
            recording = false
            viewModel.reportError(R.string.error_record_failed)
        }
        if (recorder.start()) {
            recordStartedAt = System.currentTimeMillis()
            recording = true
        } else {
            viewModel.reportError(R.string.error_record_failed)
        }
    }
    stopRecording = {
        val durationMs = (System.currentTimeMillis() - recordStartedAt).coerceAtLeast(0L)
        recording = false
        recordingElapsedMs = 0L
        scope.launch(Dispatchers.IO) {
            val picked = recorder.stop()
            if (picked == null) {
                withContext(Dispatchers.Main) { viewModel.reportError(R.string.error_record_failed) }
            } else {
                viewModel.sendAttachment(picked.bytes, picked.name, durationMs)
            }
        }
    }
    LaunchedEffect(recording) {
        if (recording) {
            while (recording) {
                recordingElapsedMs = System.currentTimeMillis() - recordStartedAt
                delay(500)
            }
        } else {
            recordingElapsedMs = 0L
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) startRecording() else viewModel.reportError(R.string.error_record_failed)
    }
    val toggleRecording: () -> Unit = {
        if (recording) {
            stopRecording()
        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            startRecording()
        } else {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val picked = withContext(Dispatchers.IO) { readPickedFile(context, uri) }
                if (picked == null) {
                    viewModel.reportError(R.string.error_unsupported_file)
                } else {
                    viewModel.sendAttachment(picked.bytes, picked.name)
                }
            }
        }
    }
    val loadAttachment: suspend (String) -> ByteArray? = { attachmentId ->
        runCatching { chatRepository.downloadAttachment(attachmentId) }.getOrNull()
    }
    val loadAttachmentFile: suspend (String) -> File? = { attachmentId ->
        val dest = File(File(context.cacheDir, "media"), "play-${System.currentTimeMillis()}.m4a")
        runCatching { chatRepository.downloadAttachmentToFile(attachmentId, dest) }.getOrNull()
    }

    // Call buttons ask for the microphone (and camera) before the call starts.
    var pendingCallKind by remember { mutableStateOf<String?>(null) }
    val callPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        val kind = pendingCallKind
        pendingCallKind = null
        if (kind != null && granted.values.all { it }) {
            scope.launch { viewModel.startCall(kind) }
        } else if (kind != null) {
            viewModel.reportError(R.string.error_call_permissions)
        }
    }
    val startCall: (String) -> Unit = { kind ->
        val needed = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (kind == "VIDEO") add(Manifest.permission.CAMERA)
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) {
            scope.launch { viewModel.startCall(kind) }
        } else {
            pendingCallKind = kind
            callPermissionLauncher.launch(missing.toTypedArray())
        }
    }

    NemoScreen(
        title = state.title.ifBlank { stringResource(R.string.chat_default_title) },
        onBack = onBack,
        modifier = modifier,
        actions = {
            if (!state.isGroup && !state.isNearby) {
                TextButton(onClick = { startCall("AUDIO") }) {
                    Text(stringResource(R.string.chat_call_voice))
                }
                TextButton(onClick = { startCall("VIDEO") }) {
                    Text(stringResource(R.string.chat_call_video))
                }
            }
            if (!state.isNearby) {
                IconButton(onClick = onOpenInfo) {
                    Icon(
                        imageVector = Icons.Filled.Info,
                        contentDescription = stringResource(R.string.chat_info),
                    )
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .navigationBarsPadding(),
        ) {
            if (state.disappearingSeconds != null) {
                Text(
                    text = stringResource(
                        R.string.chat_disappearing_active,
                        stringResource(disappearingLabelRes(state.disappearingSeconds)),
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val errorRes = state.errorRes
                when {
                    state.loading && state.messages.isEmpty() ->
                        NemoLoadingState(text = stringResource(R.string.chats_loading))
                    errorRes != null && state.messages.isEmpty() -> NemoErrorState(
                        message = stringResource(errorRes),
                        retryText = stringResource(R.string.action_try_again),
                        onRetry = viewModel::loadLatest,
                    )
                    state.messages.isEmpty() -> Text(
                        text = stringResource(R.string.chat_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    )
                    else -> LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 16.dp,
                            vertical = 12.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (state.hasMore) {
                            item(key = "older") {
                                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    TextButton(
                                        onClick = viewModel::loadOlder,
                                        enabled = !state.loadingOlder,
                                    ) {
                                        Text(
                                            stringResource(
                                                if (state.loadingOlder) R.string.chat_loading_older
                                                else R.string.chat_load_older,
                                            ),
                                        )
                                    }
                                }
                            }
                        }
                        items(state.messages, key = { it.id }) { message ->
                            val mine = message.senderId == myUserId
                            MessageBubble(
                                message = message,
                                isMine = mine,
                                onRetry = { viewModel.retry(message.id) },
                                onLongPress = if (
                                    message.deletedAt == null &&
                                    (mine || (!state.isNearby && message.body.isNotBlank()))
                                ) {
                                    { actionMessage = message }
                                } else {
                                    null
                                },
                                loadAttachment = loadAttachment,
                                loadAttachmentFile = loadAttachmentFile,
                                onAttachmentError = { viewModel.reportError(R.string.error_not_found) },
                            )
                        }
                    }
                }
            }

            val errorRes = state.errorRes
            if (errorRes != null && state.messages.isNotEmpty()) {
                Text(
                    text = stringResource(errorRes),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            if (state.uploading || recording) {
                Text(
                    text = if (recording) {
                        stringResource(R.string.chat_recording) + " " +
                            formatDuration(recordingElapsedMs) + " / " +
                            formatDuration(VoiceRecorder.MAX_DURATION_MS.toLong())
                    } else {
                        stringResource(R.string.chat_uploading)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }

            if (state.isNearby) {
                Text(
                    text = stringResource(R.string.chat_nearby_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }
            if (!state.isNearby && assistantRepository != null) {
                TextButton(
                    onClick = viewModel::loadSmartReplies,
                    enabled = !state.loadingReplies && state.messages.isNotEmpty(),
                    modifier = Modifier.padding(horizontal = 4.dp),
                ) {
                    Text(
                        stringResource(
                            if (state.loadingReplies) R.string.chat_smart_replies_loading
                            else R.string.chat_smart_replies,
                        ),
                    )
                }
                state.smartReplies.forEach { suggestion ->
                    TextButton(
                        onClick = { viewModel.sendSmartReply(suggestion) },
                        modifier = Modifier.padding(horizontal = 4.dp),
                    ) {
                        Text(suggestion, maxLines = 2)
                    }
                }
            }
            if (state.translating) {
                Text(
                    text = stringResource(R.string.chat_translating),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                if (!state.isNearby) {
                    IconButton(
                        onClick = {
                            filePicker.launch(arrayOf("image/*", "video/*", "audio/*", "application/pdf"))
                        },
                        enabled = !state.uploading && !recording,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = stringResource(R.string.chat_attach),
                        )
                    }
                    TextButton(
                        onClick = toggleRecording,
                        enabled = !state.uploading,
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                    ) {
                        Text(stringResource(if (recording) R.string.chat_record_stop else R.string.chat_record))
                    }
                    if (recording) {
                        TextButton(
                            onClick = cancelRecording,
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                        ) {
                            Text(stringResource(R.string.action_cancel))
                        }
                    }
                }
                OutlinedTextField(
                    value = state.input,
                    onValueChange = viewModel::onInputChange,
                    placeholder = { Text(stringResource(R.string.chat_input_hint)) },
                    modifier = Modifier.weight(1f),
                    maxLines = 4,
                    shape = RoundedCornerShape(20.dp),
                )
                IconButton(
                    onClick = viewModel::send,
                    enabled = state.input.isNotBlank() && !state.isSending,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = stringResource(R.string.chat_send),
                    )
                }
            }
        }
    }

    val selected = actionMessage
    if (selected != null) {
        val selectedMine = selected.senderId == myUserId
        AlertDialog(
            onDismissRequest = { actionMessage = null },
            title = { Text(stringResource(R.string.chat_title)) },
            text = {
                Text(
                    selected.body.ifBlank {
                        selected.attachmentFileName ?: stringResource(R.string.attachment_file)
                    },
                )
            },
            confirmButton = {
                Row {
                    if (!state.isNearby && selected.body.isNotBlank()) {
                        TextButton(
                            onClick = {
                                actionMessage = null
                                viewModel.translateMessage(selected.id)
                            },
                        ) {
                            Text(stringResource(R.string.chat_translate))
                        }
                    }
                    if (selectedMine) {
                        TextButton(
                            onClick = {
                                editText = selected.body
                                actionMessage = null
                                editingMessage = selected
                            },
                        ) {
                            Text(stringResource(R.string.chat_edit))
                        }
                    }
                }
            },
            dismissButton = {
                Row {
                    if (selectedMine) {
                        TextButton(
                            onClick = {
                                actionMessage = null
                                deletingMessage = selected
                            },
                        ) {
                            Text(stringResource(R.string.chat_delete))
                        }
                    }
                    if (!state.isNearby && !selectedMine && safetyRepository != null) {
                        TextButton(
                            onClick = {
                                actionMessage = null
                                reportReason = "SPAM"
                                reportDetails = ""
                                reportingMessage = selected
                            },
                        ) {
                            Text(stringResource(R.string.chat_report))
                        }
                    }
                    TextButton(onClick = { actionMessage = null }) {
                        Text(stringResource(R.string.action_cancel))
                    }
                }
            },
        )
    }
    val editing = editingMessage
    if (editing != null) {
        AlertDialog(
            onDismissRequest = { editingMessage = null },
            title = { Text(stringResource(R.string.chat_edit_title)) },
            text = {
                OutlinedTextField(
                    value = editText,
                    onValueChange = { editText = it },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 4,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.editMessage(editing.id, editText)
                        editingMessage = null
                    },
                    enabled = editText.isNotBlank(),
                ) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { editingMessage = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
    val translation = state.translation
    if (translation != null) {
        AlertDialog(
            onDismissRequest = viewModel::dismissTranslation,
            title = { Text(stringResource(R.string.chat_translation_title)) },
            text = {
                Column {
                    Text(
                        text = translation.original,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(text = translation.translated, style = MaterialTheme.typography.bodyLarge)
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::dismissTranslation) {
                    Text(stringResource(R.string.action_close))
                }
            },
        )
    }
    val deleting = deletingMessage
    if (deleting != null) {
        AlertDialog(
            onDismissRequest = { deletingMessage = null },
            title = { Text(stringResource(R.string.chat_delete_title)) },
            text = { Text(stringResource(R.string.chat_delete_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteMessage(deleting.id)
                        deletingMessage = null
                    },
                ) {
                    Text(stringResource(R.string.chat_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingMessage = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
    val reporting = reportingMessage
    if (reporting != null) {
        AlertDialog(
            onDismissRequest = { if (!state.reporting) reportingMessage = null },
            title = { Text(stringResource(R.string.report_title)) },
            text = {
                Column {
                    Text(
                        text = stringResource(R.string.report_reason),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf("SPAM", "ABUSE", "HARASSMENT", "IMPERSONATION", "OTHER").forEach { option ->
                            FilterChip(
                                selected = reportReason == option,
                                onClick = { reportReason = option },
                                label = { Text(option) },
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = reportDetails,
                        onValueChange = { reportDetails = it.take(500) },
                        label = { Text(stringResource(R.string.report_details)) },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 3,
                        shape = RoundedCornerShape(14.dp),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        reportingMessage = null
                        viewModel.reportMessage(reporting.id, reportReason, reportDetails)
                    },
                    enabled = !state.reporting,
                ) {
                    Text(stringResource(R.string.report_send))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { reportingMessage = null },
                    enabled = !state.reporting,
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageBubble(
    message: MessageEntity,
    isMine: Boolean,
    onRetry: () -> Unit,
    onLongPress: (() -> Unit)?,
    loadAttachment: suspend (String) -> ByteArray?,
    loadAttachmentFile: suspend (String) -> File?,
    onAttachmentError: () -> Unit,
) {
    val deleted = message.deletedAt != null
    val containerColor = if (isMine) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.surface
    }
    val contentColor = if (isMine) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isMine) Alignment.End else Alignment.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isMine) 18.dp else 4.dp,
                bottomEnd = if (isMine) 4.dp else 18.dp,
            ),
            color = containerColor,
            contentColor = contentColor,
            modifier = Modifier
                .widthIn(max = 300.dp)
                .then(
                    if (onLongPress != null) {
                        Modifier.combinedClickable(onClick = {}, onLongClick = onLongPress)
                    } else {
                        Modifier
                    },
                ),
        ) {
            Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                val attachmentId = if (deleted) null else message.attachmentId
                if (deleted) {
                    Text(
                        text = stringResource(R.string.chat_deleted),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
                if (attachmentId != null) {
                    val kind = message.attachmentKind ?: message.kind ?: "FILE"
                    when (kind) {
                        "IMAGE" -> ImageAttachment(
                            attachmentId = attachmentId,
                            fileName = message.attachmentFileName,
                            loadAttachment = loadAttachment,
                            onError = onAttachmentError,
                        )
                        "AUDIO" -> AudioAttachment(
                            attachmentId = attachmentId,
                            fileName = message.attachmentFileName,
                            durationMs = message.attachmentDurationMs,
                            loadAttachmentFile = loadAttachmentFile,
                            onError = onAttachmentError,
                        )
                        else -> FileAttachment(
                            attachmentId = attachmentId,
                            fileName = message.attachmentFileName ?: stringResource(R.string.attachment_file),
                            contentType = message.attachmentContentType ?: "application/octet-stream",
                            sizeBytes = message.attachmentSizeBytes ?: 0L,
                            loadAttachment = loadAttachment,
                            onError = onAttachmentError,
                        )
                    }
                }
                if (!deleted && message.body.isNotBlank()) {
                    Text(
                        text = message.body,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            }
        }
        if (isMine) {
            val labelRes = when (message.status) {
                MessageStatus.PENDING, MessageStatus.SENDING -> R.string.chat_status_sending
                MessageStatus.FAILED -> R.string.chat_status_failed
                MessageStatus.DELIVERED -> R.string.chat_status_delivered
                MessageStatus.READ -> R.string.chat_status_read
                MessageStatus.SENT -> R.string.chat_status_sent
            }
            Spacer(Modifier.height(2.dp))
            val editedSuffix = if (message.editedAt != null && !deleted) {
                " · ${stringResource(R.string.chat_edited)}"
            } else {
                ""
            }
            Text(
                text = stringResource(labelRes) + editedSuffix,
                style = MaterialTheme.typography.labelSmall,
                color = if (message.status == MessageStatus.FAILED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = if (message.status == MessageStatus.FAILED) {
                    Modifier.clickable(onClick = onRetry).padding(horizontal = 4.dp, vertical = 2.dp)
                } else {
                    Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                },
            )
        }
    }
}

@Composable
private fun ImageAttachment(
    attachmentId: String,
    fileName: String?,
    loadAttachment: suspend (String) -> ByteArray?,
    onError: () -> Unit,
) {
    val bytes by produceState<ByteArray?>(initialValue = null, key1 = attachmentId) {
        val result = loadAttachment(attachmentId)
        if (result == null) onError()
        value = result
    }
    val bitmap = remember(bytes) {
        bytes?.let { data ->
            runCatching { BitmapFactory.decodeByteArray(data, 0, data.size)?.asImageBitmap() }.getOrNull()
        }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = fileName ?: stringResource(R.string.attachment_image),
            modifier = Modifier
                .widthIn(max = 260.dp)
                .heightIn(max = 280.dp)
                .padding(4.dp),
            contentScale = ContentScale.Fit,
        )
    } else {
        Text(
            text = stringResource(R.string.attachment_loading),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(4.dp),
        )
    }
}

@Composable
private fun AudioAttachment(
    attachmentId: String,
    fileName: String?,
    durationMs: Long?,
    loadAttachmentFile: suspend (String) -> File?,
    onError: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val player = remember { VoicePlayer(context) }
    var playing by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    DisposableEffect(attachmentId) {
        onDispose { player.stop() }
    }
    val contentColor = LocalContentColor.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(
            onClick = {
                if (playing) {
                    player.stop()
                    playing = false
                } else if (!loading) {
                    loading = true
                    scope.launch {
                        val file = loadAttachmentFile(attachmentId)
                        loading = false
                        if (file == null) {
                            onError()
                            return@launch
                        }
                        val ok = player.playFile(file) { playing = false }
                        playing = ok
                        if (!ok) onError()
                    }
                }
            },
            colors = ButtonDefaults.textButtonColors(contentColor = contentColor),
        ) {
            Text(
                stringResource(
                    when {
                        loading -> R.string.attachment_loading
                        playing -> R.string.attachment_stop
                        else -> R.string.attachment_play
                    },
                ),
            )
        }
        Text(
            text = formatDuration(durationMs ?: 0L),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(end = 6.dp),
        )
    }
}

@Composable
private fun FileAttachment(
    attachmentId: String,
    fileName: String,
    contentType: String,
    sizeBytes: Long,
    loadAttachment: suspend (String) -> ByteArray?,
    onError: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(
        modifier = Modifier
            .clickable {
                scope.launch {
                    val bytes = loadAttachment(attachmentId)
                    if (bytes == null) {
                        onError()
                    } else {
                        withContext(Dispatchers.IO) {
                            openDownloadedFile(context, bytes, fileName, contentType)
                        }
                    }
                }
            }
            .padding(4.dp),
    ) {
        Text(text = fileName, style = MaterialTheme.typography.bodyMedium)
        Text(
            text = "${stringResource(R.string.attachment_file)} · ${formatSize(sizeBytes)}",
            style = MaterialTheme.typography.labelSmall,
        )
    }
}
