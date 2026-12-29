package com.nemotex.app.data.chat

import java.io.File

import com.nemotex.app.data.auth.AuthState
import com.nemotex.app.data.auth.SessionProvider
import com.nemotex.app.data.local.ConversationCheckpoint
import com.nemotex.app.data.local.ConversationDao
import com.nemotex.app.data.local.ConversationEntity
import com.nemotex.app.data.local.MessageDao
import com.nemotex.app.data.local.MessageEntity
import com.nemotex.app.data.local.MessageStateMachine
import com.nemotex.app.data.local.MessageStatus
import com.nemotex.app.data.nearby.NearbyChatRepository
import com.nemotex.app.data.realtime.ChatSocket
import com.nemotex.app.data.realtime.ChatSocketEvent
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.AttachmentDto
import com.nemotex.app.data.remote.ChatApi
import com.nemotex.app.data.remote.ConversationDto
import com.nemotex.app.data.studio.AvatarCodec
import com.nemotex.app.data.remote.CreateGroupRequest
import com.nemotex.app.data.remote.MemberDto
import com.nemotex.app.data.remote.MessageDto
import com.nemotex.app.data.remote.SendMessageRequest
import com.nemotex.app.data.remote.UpdateConversationRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Messaging store: the server is the source of truth, Room is the local cache
 * for instant display and retries, and the WebSocket pushes new messages.
 */
class ChatRepository(
    private val api: ChatApi,
    private val conversations: ConversationDao,
    private val messages: MessageDao,
    private val tokens: SessionProvider,
    private val socket: ChatSocket,
    private val scope: CoroutineScope,
    private val nearby: NearbyChatRepository? = null,
) {
    private var started = false
    private val sendLock = Mutex()
    private val syncLock = Mutex()
    private val syncRerunRequested = AtomicBoolean(false)

    fun start() {
        if (started) return
        started = true
        // UNDISPATCHED subscribes before the token collector can open the
        // socket, so the first Connected event is never lost on Dispatchers.IO.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            socket.events.collect { event ->
                launch { runCatching { onSocketEvent(event) } }
            }
        }
        scope.launch {
            tokens.state.collect { state ->
                when (state) {
                    is AuthState.SignedIn -> {
                        socket.start()
                        runCatching { refreshConversations() }
                    }
                    AuthState.SignedOut -> {
                        socket.stop()
                        clearLocal()
                    }
                    AuthState.Loading -> Unit
                }
            }
        }
    }

    fun conversations(): Flow<List<ConversationEntity>> = conversations.observeAll()

    fun conversation(id: String): Flow<ConversationEntity?> = conversations.observeById(id)

    fun messages(conversationId: String): Flow<List<MessageEntity>> =
        messages.observeByConversation(conversationId)

    /** ID of the signed-in user, used to mark own member rows. */
    fun currentUserId(): String? = tokens.currentUserId()

    suspend fun clearLocal() {
        // Nearby chats are local only and stay on the device after sign-out.
        conversations.deleteAllServer()
        messages.clearServerMessages()
    }

    suspend fun refreshConversations() {
        val remote = tokens.withToken { token -> api.conversations(token) }
        val entities = remote.map { it.toEntity() }
        entities.forEach { conversations.upsert(it) }
        if (entities.isEmpty()) conversations.deleteAllServer() else conversations.deleteServerNotIn(entities.map { it.id })
    }

    /** Reloads one conversation from the server. Removes it when access is gone. */
    suspend fun refreshConversation(conversationId: String) {
        if (isNearbyConversation(conversationId)) return
        try {
            val dto = tokens.withToken { token -> api.conversation(token, conversationId) }
            conversations.upsert(dto.toEntity())
        } catch (error: ApiException) {
            if (error.statusCode == 404) removeLocalConversation(conversationId) else throw error
        }
    }

    /** Finds or creates the direct chat with a username and returns its ID. */
    suspend fun openConversation(username: String): String {
        val dto = tokens.withToken { token ->
            api.createConversation(token, username.trim().lowercase())
        }
        conversations.upsert(dto.toEntity())
        refreshMessages(dto.id)
        return dto.id
    }

    /** Creates a group chat with the creator as owner and returns its ID. */
    suspend fun createGroup(
        title: String,
        description: String?,
        memberUsernames: List<String>,
        disappearingSeconds: Int? = null,
    ): String {
        val request = CreateGroupRequest(
            title = title.trim(),
            description = description?.trim()?.takeIf { it.isNotEmpty() },
            memberUsernames = memberUsernames,
            disappearingSeconds = disappearingSeconds,
        )
        val dto = tokens.withToken { token -> api.createGroup(token, request) }
        conversations.upsert(dto.toEntity())
        return dto.id
    }

    /** Loads the latest history page and replaces server-confirmed messages. */
    suspend fun refreshMessages(conversationId: String) {
        if (isNearbyConversation(conversationId)) return
        val page = tokens.withToken { token ->
            api.messages(token, conversationId, beforeSeq = null, afterSeq = null, limit = PAGE_SIZE)
        }
        val myId = tokens.currentUserId()
        val peerRead = conversations.findById(conversationId)?.peerLastReadSeq
        messages.deleteSynced(conversationId)
        page.messages.forEach { dto -> storeRemote(dto, myId, peerRead) }
    }

    /** Loads one older history page. Returns true when more pages may exist. */
    suspend fun loadOlder(conversationId: String): Boolean {
        if (isNearbyConversation(conversationId)) return false
        val minSeq = messages.minSeq(conversationId) ?: return false
        val page = tokens.withToken { token ->
            api.messages(token, conversationId, beforeSeq = minSeq, afterSeq = null, limit = PAGE_SIZE)
        }
        val myId = tokens.currentUserId()
        val peerRead = conversations.findById(conversationId)?.peerLastReadSeq
        page.messages.forEach { dto -> storeRemote(dto, myId, peerRead) }
        return page.hasMore
    }

    /**
     * Pulls messages with a sequence number above the newest local one for
     * every conversation that has local history. Runs on socket open or
     * reconnect, so messages sent while offline are stored.
     */
    suspend fun syncMissed() {
        val myId = tokens.currentUserId() ?: return
        for (checkpoint in messages.maxSeqByConversation()) {
            ignoreFailure { syncConversation(checkpoint, myId) }
        }
    }

    /**
     * Pulls missed messages and refreshes the conversation list when the app
     * returns to the foreground. A request that arrives during a running sync
     * is coalesced into one extra pass after it finishes.
     */
    suspend fun syncOnForeground() {
        if (tokens.currentUserId() == null) return
        syncAndRefresh()
    }

    /**
     * Single-flight sync. Concurrent triggers never start parallel syncs and
     * never get lost: they set a rerun flag that the owner drains.
     */
    private suspend fun syncAndRefresh() {
        syncRerunRequested.set(true)
        while (true) {
            if (!syncLock.tryLock()) return
            try {
                while (syncRerunRequested.getAndSet(false)) {
                    ignoreFailure { syncMissed() }
                    ignoreFailure { refreshConversations() }
                }
            } finally {
                syncLock.unlock()
            }
            // A caller may have set the flag and lost tryLock right before unlock.
            if (!syncRerunRequested.get()) return
        }
    }

    /** Runs one sync task without hiding coroutine cancellation. */
    private suspend fun ignoreFailure(block: suspend () -> Unit) {
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // One failed request must not block the other sync tasks.
        }
    }

    private suspend fun syncConversation(checkpoint: ConversationCheckpoint, myId: String) {
        var afterSeq = checkpoint.maxSeq
        while (true) {
            val page = tokens.withToken { token ->
                api.messages(
                    token,
                    checkpoint.conversationId,
                    beforeSeq = null,
                    afterSeq = afterSeq,
                    limit = PAGE_SIZE,
                )
            }
            val peerRead = conversations.findById(checkpoint.conversationId)?.peerLastReadSeq
            page.messages.forEach { dto -> storeRemote(dto, myId, peerRead) }
            val lastSeq = page.messages.lastOrNull()?.seq ?: break
            if (!page.hasMore || lastSeq <= afterSeq) break
            afterSeq = lastSeq
        }
    }

    /**
     * Inserts the message locally, sends it, and marks it SENT. On failure the
     * message stays as FAILED and can be retried with the same clientMessageId.
     */
    suspend fun sendMessage(conversationId: String, rawBody: String) {
        val body = rawBody.trim()
        if (body.isEmpty()) return
        val myId = tokens.currentUserId() ?: return
        val now = System.currentTimeMillis()
        val local = MessageEntity(
            id = UUID.randomUUID().toString(),
            conversationId = conversationId,
            clientMessageId = UUID.randomUUID().toString(),
            senderId = myId,
            body = body,
            status = MessageStatus.PENDING,
            createdAt = now,
        )
        insertAndSend(local, preview = body, now = now)
    }

    /** Uploads a file and sends it as a message with an optional caption. */
    suspend fun sendAttachment(
        conversationId: String,
        data: ByteArray,
        fileName: String?,
        durationMs: Long?,
        caption: String = "",
    ) {
        // Nearby chats carry text only; files need the server.
        if (isNearbyConversation(conversationId)) return
        val myId = tokens.currentUserId() ?: return
        val attachment = tokens.withToken { token ->
            api.uploadMedia(token, fileName, durationMs, data)
        }
        val body = caption.trim()
        val now = System.currentTimeMillis()
        val local = MessageEntity(
            id = UUID.randomUUID().toString(),
            conversationId = conversationId,
            clientMessageId = UUID.randomUUID().toString(),
            senderId = myId,
            body = body,
            status = MessageStatus.PENDING,
            createdAt = now,
            kind = attachment.kind,
            attachmentId = attachment.id,
            attachmentKind = attachment.kind,
            attachmentFileName = attachment.fileName,
            attachmentContentType = attachment.contentType,
            attachmentSizeBytes = attachment.sizeBytes,
            attachmentDurationMs = attachment.durationMs,
        )
        insertAndSend(local, preview = body.ifEmpty { attachment.fileName }, now = now)
    }

    private suspend fun insertAndSend(local: MessageEntity, preview: String, now: Long) {
        messages.upsert(local)
        messages.updateStatus(
            id = local.id,
            status = MessageStateMachine.transition(MessageStatus.PENDING, MessageStatus.SENDING),
            serverId = null,
            errorCode = null,
        )
        touchConversation(local.conversationId, preview, now)
        sendLock.withLock {
            // The reconnect replay can confirm this row before we get the lock.
            val current = messages.findById(local.id) ?: return
            if (!MessageStateMachine.isQueued(current.status)) return
            deliver(current)
        }
    }

    /** Sends one queued row and confirms it. Marks FAILED on error, then rethrows. */
    private suspend fun deliver(local: MessageEntity) {
        try {
            if (isNearbyConversation(local.conversationId)) {
                val near = nearby ?: error("Nearby transport is not available")
                near.sendMessage(local.conversationId, local.id, local.body, local.createdAt)
                messages.updateStatus(local.id, MessageStatus.SENT, null, null)
                return
            }
            val sent = tokens.withToken { token ->
                api.sendMessage(token, local.conversationId, local.toSendRequest())
            }
            confirm(local, sent)
        } catch (error: CancellationException) {
            // Cancellation must propagate; resendQueued will pick up the row later.
            throw error
        } catch (error: Exception) {
            // Delta sync or the socket echo may already have confirmed the row
            // from the server. Never downgrade a confirmed message to FAILED.
            val current = messages.findById(local.id)
            if (current != null && current.serverId == null && MessageStateMachine.isQueued(current.status)) {
                messages.updateStatus(local.id, MessageStatus.FAILED, null, null)
            }
            throw error
        }
    }

    /** Re-sends a FAILED message using its original clientMessageId. */
    suspend fun retryMessage(messageId: String) {
        sendLock.withLock {
            val message = messages.findById(messageId) ?: return
            if (!MessageStateMachine.isRetryable(message.status)) return
            messages.updateStatus(message.id, MessageStatus.SENDING, null, null)
            deliver(message)
        }
    }

    /**
     * Re-sends every message that the server has not confirmed yet: queued
     * sends, failed sends, and sends interrupted by an app restart. Runs when
     * the socket opens or reconnects. Failures stay FAILED for the next try.
     */
    suspend fun resendQueued() {
        sendLock.withLock {
            messages.queuedForSync().forEach { queued ->
                val current = messages.findById(queued.id) ?: return@forEach
                if (!MessageStateMachine.isQueued(current.status)) return@forEach
                if (current.status != MessageStatus.SENDING) {
                    messages.updateStatus(
                        current.id,
                        MessageStateMachine.transition(current.status, MessageStatus.SENDING),
                        null,
                        null,
                    )
                }
                try {
                    deliver(current)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // deliver already marked the row FAILED when it is still unconfirmed.
                }
            }
        }
    }

    /** Tells the server this user read the conversation up to its latest message. */
    suspend fun markRead(conversationId: String) {
        val conversation = conversations.findById(conversationId) ?: return
        if (conversation.unreadCount == 0) return
        if (isNearbyConversation(conversationId)) {
            conversations.upsert(conversation.copy(unreadCount = 0))
            return
        }
        val upToSeq = messages.maxSeq(conversationId) ?: return
        tokens.withToken { token -> api.markRead(token, conversationId, upToSeq) }
        val latest = conversations.findById(conversationId) ?: conversation
        conversations.upsert(latest.copy(unreadCount = 0))
    }

    /** Edits an own message and stores the server copy. */
    suspend fun editMessage(conversationId: String, messageId: String, rawBody: String) {
        val body = rawBody.trim()
        if (body.isEmpty()) return
        if (isNearbyConversation(conversationId)) {
            nearby?.sendEdit(conversationId, messageId, body)
            val existing = messages.findById(messageId) ?: return
            messages.upsert(existing.copy(body = body, editedAt = System.currentTimeMillis()))
            return
        }
        val edited = tokens.withToken { token -> api.editMessage(token, conversationId, messageId, body) }
        val existing = messages.findById(messageId)
        val myId = tokens.currentUserId()
        val peerRead = conversations.findById(conversationId)?.peerLastReadSeq
        if (existing != null) {
            messages.upsert(
                existing.copy(
                    body = edited.body,
                    editedAt = edited.editedAt?.let { parseTime(it) } ?: System.currentTimeMillis(),
                ).withRemoteMetadata(edited),
            )
        } else {
            messages.upsert(edited.toEntity(myId, peerRead))
        }
    }

    /** Deletes an own message for everyone and updates the local copy. */
    suspend fun deleteMessage(conversationId: String, messageId: String) {
        if (isNearbyConversation(conversationId)) {
            nearby?.sendDelete(conversationId, messageId)
            val existing = messages.findById(messageId) ?: return
            messages.upsert(existing.copy(body = "", deletedAt = System.currentTimeMillis()))
            return
        }
        tokens.withToken { token -> api.deleteMessage(token, conversationId, messageId) }
        val existing = messages.findById(messageId) ?: return
        messages.upsert(existing.copy(body = "", deletedAt = System.currentTimeMillis()))
    }

    /** Downloads an attachment's bytes. The server checks access rights. */
    suspend fun downloadAttachment(attachmentId: String): ByteArray =
        tokens.withToken { token -> api.downloadMedia(token, attachmentId) }

    /** Downloads an attachment into a file without loading it all into memory. */
    suspend fun downloadAttachmentToFile(attachmentId: String, destination: File): File =
        tokens.withToken { token -> api.downloadMediaToFile(token, attachmentId, destination) }

    suspend fun listMembers(conversationId: String): List<MemberDto> =
        tokens.withToken { token -> api.members(token, conversationId) }

    suspend fun addMember(conversationId: String, username: String): MemberDto {
        val member = tokens.withToken { token ->
            api.addMember(token, conversationId, username.trim().lowercase())
        }
        runCatching { refreshConversation(conversationId) }
        return member
    }

    suspend fun setMemberRole(conversationId: String, userId: String, role: String): MemberDto {
        val member = tokens.withToken { token -> api.setMemberRole(token, conversationId, userId, role) }
        runCatching { refreshConversation(conversationId) }
        return member
    }

    suspend fun removeMember(conversationId: String, userId: String) {
        tokens.withToken { token -> api.removeMember(token, conversationId, userId) }
        val myId = tokens.currentUserId()
        if (userId == myId) {
            removeLocalConversation(conversationId)
        } else {
            runCatching { refreshConversation(conversationId) }
        }
    }

    /** Updates group details or the disappearing timer and caches the result. */
    suspend fun updateConversation(
        conversationId: String,
        title: String? = null,
        description: String? = null,
        disappearingSeconds: Int? = null,
    ): ConversationEntity {
        val dto = tokens.withToken { token ->
            api.updateConversation(
                token,
                conversationId,
                UpdateConversationRequest(title, description, disappearingSeconds),
            )
        }
        val entity = dto.toEntity()
        conversations.upsert(entity)
        return entity
    }

    suspend fun onSocketEvent(event: ChatSocketEvent) {
        when (event) {
            ChatSocketEvent.Connected -> {
                // Incoming sync starts at once. Outbound retries run in parallel
                // and never hold back missed messages or conversation refresh.
                coroutineScope {
                    launch { ignoreFailure { syncAndRefresh() } }
                    launch { ignoreFailure { resendQueued() } }
                }
            }
            is ChatSocketEvent.MessageNew -> {
                val myId = tokens.currentUserId()
                val incoming = event.message
                val conversation = conversations.findById(event.conversationId)
                // A duplicate event (for example from a socket during a switch)
                // updates the stored row but must not count as unread twice.
                val alreadyStored = messages.findByClientMessageId(incoming.clientMessageId) != null
                storeRemote(incoming, myId, conversation?.peerLastReadSeq)
                if (conversation != null) {
                    val fromPeer = incoming.senderId != myId
                    val countsAsNew = fromPeer && !alreadyStored
                    conversations.upsert(
                        conversation.copy(
                            lastMessagePreview = incoming.previewText(),
                            lastMessageAt = parseTime(incoming.createdAt),
                            unreadCount = if (countsAsNew) conversation.unreadCount + 1 else conversation.unreadCount,
                        ),
                    )
                }
            }
            is ChatSocketEvent.MessageRead -> {
                val myId = tokens.currentUserId() ?: return
                if (event.userId == myId) return
                val conversation = conversations.findById(event.conversationId) ?: return
                val highest = maxOf(conversation.peerLastReadSeq ?: 0, event.upToSeq)
                conversations.upsert(conversation.copy(peerLastReadSeq = highest))
                messages.markOwnRead(event.conversationId, myId, event.upToSeq)
            }
            is ChatSocketEvent.ConversationUpdated -> {
                runCatching { refreshConversation(event.conversationId) }
            }
            is ChatSocketEvent.MessageUpdated -> {
                val myId = tokens.currentUserId()
                val conversation = conversations.findById(event.conversationId)
                storeRemote(event.message, myId, conversation?.peerLastReadSeq)
            }
            // Call signaling is handled by CallRepository.
            is ChatSocketEvent.CallIncoming,
            is ChatSocketEvent.CallAnswered,
            is ChatSocketEvent.CallDeclined,
            is ChatSocketEvent.CallEnded,
            is ChatSocketEvent.CallIce -> Unit
            is ChatSocketEvent.CallIceRestart -> Unit
            is ChatSocketEvent.CallIceRestartAnswered -> Unit
            else -> Unit
        }
    }

    private fun isNearbyConversation(conversationId: String): Boolean =
        nearby?.isNearbyConversationId(conversationId) == true

    /** Stores a server message, merging with a local row that has the same client ID. */
    private suspend fun storeRemote(dto: MessageDto, myId: String?, peerLastReadSeq: Int?) {
        val local = messages.findByClientMessageId(dto.clientMessageId)
        if (local != null) {
            messages.upsert(
                local.copy(
                    serverId = dto.id,
                    seq = dto.seq,
                    body = dto.body,
                    status = confirmedStatus(dto, myId, peerLastReadSeq, local.status),
                ).withRemoteMetadata(dto),
            )
        } else {
            messages.upsert(dto.toEntity(myId, peerLastReadSeq))
        }
    }

    private suspend fun confirm(local: MessageEntity, sent: MessageDto) {
        val existing = messages.findByClientMessageId(local.clientMessageId) ?: local
        val conversation = conversations.findById(local.conversationId)
        val status = confirmedStatus(sent, tokens.currentUserId(), conversation?.peerLastReadSeq, existing.status)
        messages.upsert(
            existing.copy(
                serverId = sent.id,
                seq = sent.seq,
                body = sent.body,
                status = status,
            ).withRemoteMetadata(sent),
        )
    }

    private suspend fun removeLocalConversation(conversationId: String) {
        conversations.delete(conversationId)
        messages.deleteByConversation(conversationId)
    }

    private suspend fun touchConversation(conversationId: String, body: String, at: Long) {
        val conversation = conversations.findById(conversationId) ?: return
        conversations.upsert(
            conversation.copy(lastMessagePreview = body, lastMessageAt = at),
        )
    }

    private fun MessageEntity.toSendRequest(): SendMessageRequest =
        SendMessageRequest(
            clientMessageId = clientMessageId,
            body = body.takeIf { it.isNotEmpty() },
            attachmentId = attachmentId,
        )

    private fun MessageDto.previewText(): String =
        body.ifEmpty { attachment?.fileName ?: "" }

    private fun ConversationDto.toEntity(): ConversationEntity = ConversationEntity(
        id = id,
        title = if (type == "GROUP") {
            title?.takeIf { it.isNotBlank() } ?: "Group"
        } else {
            peer?.displayName?.takeIf { it.isNotBlank() } ?: peer?.username ?: "Chat"
        },
        lastMessagePreview = lastMessage?.previewText(),
        lastMessageAt = lastMessage?.let { parseTime(it.createdAt) } ?: parseTime(updatedAt),
        unreadCount = unreadCount,
        isGroup = type == "GROUP",
        peerLastReadSeq = peerLastReadSeq,
        description = description,
        disappearingSeconds = disappearingSeconds,
        myRole = myRole,
        memberCount = memberCount,
        peerAvatar = peer?.avatarConfig?.let { AvatarCodec.encode(it) },
    )

    private fun MessageDto.toEntity(myId: String?, peerLastReadSeq: Int?): MessageEntity =
        MessageEntity(
            id = id,
            conversationId = conversationId,
            clientMessageId = clientMessageId,
            senderId = senderId,
            body = body,
            status = confirmedStatus(this, myId, peerLastReadSeq),
            createdAt = parseTime(createdAt),
            serverId = id,
            seq = seq,
        ).withRemoteMetadata(this)

    private fun MessageEntity.withRemoteMetadata(dto: MessageDto): MessageEntity {
        val attachment = dto.attachment
        return copy(
            kind = dto.kind,
            expiresAt = dto.expiresAt?.let { parseTime(it) },
            editedAt = dto.editedAt?.let { parseTime(it) } ?: editedAt,
            deletedAt = dto.deletedAt?.let { parseTime(it) },
            attachmentId = attachment?.id ?: attachmentId,
            attachmentKind = attachment?.kind ?: attachmentKind,
            attachmentFileName = attachment?.fileName ?: attachmentFileName,
            attachmentContentType = attachment?.contentType ?: attachmentContentType,
            attachmentSizeBytes = attachment?.sizeBytes ?: attachmentSizeBytes,
            attachmentDurationMs = attachment?.durationMs ?: attachmentDurationMs,
        )
    }

    private fun confirmedStatus(
        dto: MessageDto,
        myId: String?,
        peerLastReadSeq: Int?,
        current: MessageStatus = MessageStatus.SENDING,
    ): MessageStatus {
        if (dto.senderId != myId) return MessageStatus.DELIVERED
        if (peerLastReadSeq != null && peerLastReadSeq >= dto.seq) return MessageStatus.READ
        // Own messages move forward from SENDING to SENT; never backwards.
        return if (current == MessageStatus.READ) MessageStatus.READ else MessageStatus.SENT
    }

    private fun parseTime(value: String): Long =
        runCatching { Instant.parse(value).toEpochMilli() }.getOrElse { System.currentTimeMillis() }

    private companion object {
        const val PAGE_SIZE = 50
    }
}
