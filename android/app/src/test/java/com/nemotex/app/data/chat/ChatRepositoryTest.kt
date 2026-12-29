package com.nemotex.app.data.chat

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
import com.nemotex.app.data.nearby.NearbyEvent
import com.nemotex.app.data.nearby.NearbyTransport
import com.nemotex.app.data.realtime.ChatSocket
import com.nemotex.app.data.realtime.ChatSocketEvent
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.AttachmentDto
import com.nemotex.app.data.remote.ChatApi
import com.nemotex.app.data.remote.ConversationDto
import com.nemotex.app.data.remote.CreateGroupRequest
import com.nemotex.app.data.remote.MemberDto
import com.nemotex.app.data.remote.MessageDto
import com.nemotex.app.data.remote.MessagesPageDto
import com.nemotex.app.data.remote.PeerDto
import com.nemotex.app.data.remote.ProfileDto
import com.nemotex.app.data.remote.PublicUserDto
import com.nemotex.app.data.remote.ReadResultDto
import com.nemotex.app.data.remote.SendMessageRequest
import com.nemotex.app.data.remote.UpdateConversationRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private class FakeConversationDao : ConversationDao {
    val rows = LinkedHashMap<String, ConversationEntity>()
    var yieldOnUpsert = false
    private val flow = MutableStateFlow<List<ConversationEntity>>(emptyList())

    private fun publish() {
        flow.value = rows.values.sortedByDescending { it.lastMessageAt ?: 0L }
    }

    override fun observeAll(): Flow<List<ConversationEntity>> = flow
    override fun observeById(id: String): Flow<ConversationEntity?> = flow.map { it.firstOrNull { c -> c.id == id } }
    override suspend fun findById(id: String): ConversationEntity? = rows[id]
    override suspend fun upsert(conversation: ConversationEntity) {
        if (yieldOnUpsert) yield()
        rows[conversation.id] = conversation
        publish()
    }
    override suspend fun delete(id: String) {
        rows.remove(id)
        publish()
    }
    override suspend fun deleteServerNotIn(ids: List<String>) {
        rows.keys.removeAll { key ->
            val row = rows[key]
            row != null && !row.isNearby && key !in ids
        }
        publish()
    }
    override suspend fun deleteAllServer() {
        rows.keys.removeAll { key -> rows[key]?.isNearby == false }
        publish()
    }
}

private class FakeMessageDao : MessageDao {
    val rows = LinkedHashMap<String, MessageEntity>()
    var yieldOnClientLookup = false
    var beforeMarkFailed: (suspend () -> Unit)? = null
    private val flow = MutableStateFlow<List<MessageEntity>>(emptyList())

    private fun publish() {
        flow.value = rows.values.sortedBy { it.createdAt }
    }

    override fun observeByConversation(conversationId: String): Flow<List<MessageEntity>> =
        flow.map { list -> list.filter { it.conversationId == conversationId } }

    override suspend fun page(conversationId: String, limit: Int, offset: Int): List<MessageEntity> =
        rows.values.filter { it.conversationId == conversationId }
            .sortedBy { it.createdAt }.drop(offset).take(limit)

    override suspend fun queuedForSync(): List<MessageEntity> =
        rows.values.filter { it.status in setOf(MessageStatus.PENDING, MessageStatus.SENDING, MessageStatus.FAILED) }

    override suspend fun findByClientMessageId(clientMessageId: String): MessageEntity? {
        val found = rows.values.firstOrNull { it.clientMessageId == clientMessageId }
        if (yieldOnClientLookup) yield()
        return found
    }

    override suspend fun findById(id: String): MessageEntity? = rows[id]

    override suspend fun minSeq(conversationId: String): Int? =
        rows.values.filter { it.conversationId == conversationId }.mapNotNull { it.seq }.minOrNull()

    override suspend fun maxSeq(conversationId: String): Int? =
        rows.values.filter { it.conversationId == conversationId }.mapNotNull { it.seq }.maxOrNull()

    override suspend fun maxSeqByConversation(): List<ConversationCheckpoint> =
        rows.values.filter { it.seq != null }
            .groupBy { it.conversationId }
            .map { (conversationId, list) -> ConversationCheckpoint(conversationId, list.maxOf { it.seq!! }) }

    override suspend fun upsert(message: MessageEntity) {
        rows.values.removeAll { it.id == message.id || it.clientMessageId == message.clientMessageId }
        rows[message.id] = message
        publish()
    }

    override suspend fun updateStatus(id: String, status: MessageStatus, serverId: String?, errorCode: String?) {
        val current = rows[id] ?: return
        rows[id] = current.copy(
            status = status,
            serverId = serverId ?: current.serverId,
            errorCode = errorCode,
        )
        publish()
    }

    override suspend fun markFailedIfUnconfirmed(id: String, errorCode: String?): Int {
        beforeMarkFailed?.invoke()
        val current = rows[id] ?: return 0
        if (current.serverId != null || !MessageStateMachine.isQueued(current.status)) return 0
        if (current.status == MessageStatus.FAILED) return 0
        rows[id] = current.copy(status = MessageStatus.FAILED, errorCode = errorCode)
        publish()
        return 1
    }

    override suspend fun markOwnRead(conversationId: String, senderId: String, upToSeq: Int) {
        rows.replaceAll { _, m ->
            if (m.conversationId == conversationId && m.senderId == senderId &&
                m.seq != null && m.seq <= upToSeq &&
                (m.status == MessageStatus.SENT || m.status == MessageStatus.DELIVERED)
            ) {
                m.copy(status = MessageStatus.READ)
            } else {
                m
            }
        }
        publish()
    }

    override suspend fun deleteSynced(conversationId: String) {
        rows.values.removeAll {
            it.conversationId == conversationId &&
                (it.status == MessageStatus.SENT || it.status == MessageStatus.DELIVERED || it.status == MessageStatus.READ)
        }
        publish()
    }

    override suspend fun deleteByConversation(conversationId: String) {
        rows.values.removeAll { it.conversationId == conversationId }
        publish()
    }

    override suspend fun clearServerMessages() {
        rows.values.removeAll { !it.conversationId.startsWith(NearbyChatRepository.PREFIX) }
        publish()
    }
}

private data class MessageCall(
    val conversationId: String,
    val beforeSeq: Int?,
    val afterSeq: Int?,
    val limit: Int,
)

private class FakeChatApi : ChatApi {
    var conversationList: List<ConversationDto> = emptyList()
    var createResult: ConversationDto = sampleConversation()
    var groupResult: ConversationDto = sampleGroupConversation()
    var uploadResult: AttachmentDto = sampleAttachment()
    var failNextUpload = false
    var pages = ArrayDeque<MessagesPageDto>()
    var failNextSend = false
    var failSendsRemaining = 0
    var sendGate: CompletableDeferred<Unit>? = null
    var messagesGate: CompletableDeferred<Unit>? = null
    var messagesError: ApiException? = null
    val sentRequests = mutableListOf<SendMessageRequest>()
    val messageCalls = mutableListOf<MessageCall>()
    val messageCallsCompleted = Channel<MessageCall>(Channel.UNLIMITED)
    val readCalls = mutableListOf<Pair<String, Int>>()
    val uploadedFiles = mutableListOf<PickedUpload>()
    val updateRequests = mutableListOf<UpdateConversationRequest>()
    val removedMembers = mutableListOf<Pair<String, String>>()
    var membersList: MutableList<MemberDto> = mutableListOf()
    var groupRequests = mutableListOf<CreateGroupRequest>()
    var conversationById: ConversationDto? = null
    var conversationGetError: ApiException? = null
    var mediaBytes: ByteArray = ByteArray(0)
    var seqCounter = 100

    override suspend fun conversations(accessToken: String): List<ConversationDto> = conversationList

    override suspend fun conversation(accessToken: String, conversationId: String): ConversationDto {
        conversationGetError?.let { throw it }
        return conversationById
            ?: conversationList.firstOrNull { it.id == conversationId }
            ?: throw ApiException(404, "Conversation not found")
    }

    override suspend fun createConversation(accessToken: String, username: String): ConversationDto {
        lastCreatedUsername = username
        return createResult
    }

    var lastCreatedUsername: String? = null

    override suspend fun createGroup(
        accessToken: String,
        request: CreateGroupRequest,
    ): ConversationDto {
        groupRequests += request
        return groupResult
    }

    override suspend fun updateConversation(
        accessToken: String,
        conversationId: String,
        request: UpdateConversationRequest,
    ): ConversationDto {
        updateRequests += request
        val current = conversationById ?: groupResult
        val disappearing = request.disappearingSeconds?.let { if (it == 0) null else it }
            ?: current.disappearingSeconds
        return current.copy(
            title = request.title ?: current.title,
            description = request.description ?: current.description,
            disappearingSeconds = disappearing,
        )
    }

    override suspend fun members(accessToken: String, conversationId: String): List<MemberDto> =
        membersList.toList()

    override suspend fun addMember(
        accessToken: String,
        conversationId: String,
        username: String,
    ): MemberDto {
        val member = MemberDto(
            userId = "user-$username",
            username = username,
            displayName = username,
            role = "MEMBER",
            joinedAt = "2026-12-22T10:00:00.000Z",
        )
        membersList += member
        return member
    }

    override suspend fun setMemberRole(
        accessToken: String,
        conversationId: String,
        userId: String,
        role: String,
    ): MemberDto {
        val updated = membersList.first { it.userId == userId }.copy(role = role)
        membersList = membersList.map { if (it.userId == userId) updated else it }.toMutableList()
        return updated
    }

    override suspend fun removeMember(accessToken: String, conversationId: String, userId: String) {
        removedMembers += conversationId to userId
        membersList.removeAll { it.userId == userId }
    }

    override suspend fun uploadMedia(
        accessToken: String,
        fileName: String?,
        durationMs: Long?,
        data: ByteArray,
    ): AttachmentDto {
        uploadedFiles += PickedUpload(fileName, durationMs, data)
        if (failNextUpload) {
            failNextUpload = false
            throw ApiException(400, "Unsupported file type")
        }
        return uploadResult.copy(fileName = fileName ?: uploadResult.fileName)
    }

    override suspend fun downloadMedia(accessToken: String, attachmentId: String): ByteArray = mediaBytes

    override suspend fun downloadMediaToFile(accessToken: String, attachmentId: String, destination: java.io.File): java.io.File {
        destination.parentFile?.mkdirs()
        destination.writeBytes(mediaBytes)
        return destination
    }

    override suspend fun deleteMedia(accessToken: String, attachmentId: String) = Unit

    override suspend fun messages(
        accessToken: String,
        conversationId: String,
        beforeSeq: Int?,
        afterSeq: Int?,
        limit: Int,
    ): MessagesPageDto {
        val call = MessageCall(conversationId, beforeSeq, afterSeq, limit)
        messageCalls += call
        messagesGate?.await()
        messagesError?.let { throw it }
        val page = pages.removeFirstOrNull() ?: MessagesPageDto(emptyList(), hasMore = false)
        messageCallsCompleted.trySend(call)
        return page
    }

    override suspend fun sendMessage(
        accessToken: String,
        conversationId: String,
        request: SendMessageRequest,
    ): MessageDto {
        sentRequests += request
        sendGate?.await()
        if (failNextSend) {
            failNextSend = false
            throw ApiException(500, "Server error")
        }
        if (failSendsRemaining > 0) {
            failSendsRemaining--
            throw ApiException(500, "Server error")
        }
        val attachment = request.attachmentId?.let { id -> uploadResult.copy(id = id) }
        return MessageDto(
            id = "srv-${request.clientMessageId}",
            seq = ++seqCounter,
            conversationId = conversationId,
            senderId = "me",
            clientMessageId = request.clientMessageId,
            body = request.body.orEmpty(),
            createdAt = "2026-12-22T10:00:00.000Z",
            kind = attachment?.kind ?: "TEXT",
            attachment = attachment,
        )
    }

    override suspend fun markRead(accessToken: String, conversationId: String, upToSeq: Int): ReadResultDto {
        readCalls += conversationId to upToSeq
        return ReadResultDto(conversationId, "me", upToSeq)
    }

    val editedCalls = mutableListOf<Triple<String, String, String>>()
    val deletedCalls = mutableListOf<Pair<String, String>>()

    override suspend fun editMessage(
        accessToken: String,
        conversationId: String,
        messageId: String,
        body: String,
    ): MessageDto {
        editedCalls += Triple(conversationId, messageId, body)
        return MessageDto(
            id = messageId,
            seq = 1,
            conversationId = conversationId,
            senderId = "me",
            clientMessageId = "c-1",
            body = body,
            createdAt = "2026-12-22T09:30:00.000Z",
            editedAt = "2026-12-22T10:05:00.000Z",
        )
    }

    override suspend fun deleteMessage(accessToken: String, conversationId: String, messageId: String) {
        deletedCalls += conversationId to messageId
    }
}

private class FakeChatSocket : ChatSocket {
    private val _events = MutableSharedFlow<ChatSocketEvent>(extraBufferCapacity = 8)
    override val events: SharedFlow<ChatSocketEvent> = _events.asSharedFlow()
    var starts = 0
    var stops = 0
    override fun start() {
        starts++
    }
    override fun stop() {
        stops++
    }
}

private class FakeSessionProvider : SessionProvider {
    val mutableState = MutableStateFlow<AuthState>(
        AuthState.SignedIn(
            PublicUserDto(
                id = "me",
                email = "me@example.com",
                username = "me_user",
                emailVerified = false,
                createdAt = "2026-12-22T00:00:00.000Z",
                profile = ProfileDto(displayName = "Me"),
            ),
        ),
    )
    override val state: StateFlow<AuthState> = mutableState
    override suspend fun <T> withToken(block: suspend (String) -> T): T = block("access-token")
    override suspend fun freshToken(): String = "access-token"
    override fun currentUserId(): String? = (mutableState.value as? AuthState.SignedIn)?.user?.id
}

private const val CONVERSATION_ID = "conv-1"

private data class PickedUpload(val fileName: String?, val durationMs: Long?, val data: ByteArray)

private fun samplePeer() = PeerDto(id = "peer", username = "bob_builder", displayName = "Bob")

private fun sampleAttachment(
    id: String = "att-1",
    kind: String = "IMAGE",
    fileName: String = "photo.png",
    durationMs: Long? = null,
) = AttachmentDto(
    id = id,
    kind = kind,
    contentType = if (kind == "IMAGE") "image/png" else "audio/mp4",
    fileName = fileName,
    sizeBytes = 3L,
    durationMs = durationMs,
    createdAt = "2026-12-22T10:00:00.000Z",
)

private fun sampleGroupConversation(
    id: String = "group-1",
    title: String = "Team",
) = ConversationDto(
    id = id,
    type = "GROUP",
    title = title,
    description = "Planning",
    createdAt = "2026-12-22T09:00:00.000Z",
    updatedAt = "2026-12-22T09:00:00.000Z",
    myRole = "OWNER",
    memberCount = 3,
)

private fun sampleConversation(
    id: String = CONVERSATION_ID,
    lastMessage: MessageDto? = null,
    unread: Int = 0,
) = ConversationDto(
    id = id,
    createdAt = "2026-12-22T09:00:00.000Z",
    updatedAt = "2026-12-22T09:00:00.000Z",
    peer = samplePeer(),
    lastMessage = lastMessage,
    unreadCount = unread,
)

private fun serverMessage(
    id: String,
    seq: Int,
    senderId: String,
    body: String,
    clientMessageId: String = "c-$seq",
) = MessageDto(
    id = id,
    seq = seq,
    conversationId = CONVERSATION_ID,
    senderId = senderId,
    clientMessageId = clientMessageId,
    body = body,
    createdAt = "2026-12-22T09:30:00.000Z",
)

class ChatRepositoryTest {
    private val api = FakeChatApi()
    private val conversationDao = FakeConversationDao()
    private val messageDao = FakeMessageDao()
    private val tokens = FakeSessionProvider()
    private val socket = FakeChatSocket()
    private val transactionMutex = Mutex()
    private val runInTransaction: suspend (suspend () -> Unit) -> Unit = { block ->
        transactionMutex.withLock { block() }
    }

    private fun TestRepositoryScope(): ChatRepository = ChatRepository(
        api = api,
        conversations = conversationDao,
        messages = messageDao,
        tokens = tokens,
        socket = socket,
        scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
        runInTransaction = runInTransaction,
    )

    @Test
    fun nearbyChatsSendWithoutServerAndKeepHistoryOnRefresh() = runTest {
        val transport = object : NearbyTransport {
            val sent = mutableListOf<Pair<String, String>>()
            var sink: ((NearbyEvent) -> Unit)? = null
            override fun start(identity: String, onEvent: (NearbyEvent) -> Unit) {
                sink = onEvent
            }
            override fun connect(endpointId: String) = Unit
            override fun accept(endpointId: String) = Unit
            override fun reject(endpointId: String) = Unit
            override fun send(endpointId: String, text: String) {
                sent += endpointId to text
            }
            override fun stop() = Unit
        }
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val nearby = NearbyChatRepository(transport, conversationDao, messageDao, scope) { "Me" }
        nearby.start()
        transport.sink!!(NearbyEvent.Connected("ep1", "Bob"))
        val nearbyConversationId = NearbyChatRepository.conversationId("ep1")
        assertEquals(true, conversationDao.rows[nearbyConversationId]?.isNearby)
        val repository = ChatRepository(
            api = api,
            conversations = conversationDao,
            messages = messageDao,
            tokens = tokens,
            socket = socket,
            scope = scope,
            nearby = nearby,
            runInTransaction = runInTransaction,
        )

        repository.sendMessage(nearbyConversationId, "  Hello nearby  ")

        assertEquals(1, transport.sent.size)
        assertEquals("ep1", transport.sent.single().first)
        assertTrue(transport.sent.single().second.contains("Hello nearby"))
        assertTrue(api.sentRequests.isEmpty())
        assertEquals(
            MessageStatus.SENT,
            messageDao.rows.values.single { it.body == "Hello nearby" }.status,
        )

        // Editing and deleting go to the peer and stay local.
        val sentId = messageDao.rows.values.single { it.body == "Hello nearby" }.id
        repository.editMessage(nearbyConversationId, sentId, "Changed")
        assertTrue(transport.sent.last().second.contains("Changed"))
        assertTrue(api.editedCalls.isEmpty())
        repository.deleteMessage(nearbyConversationId, sentId)
        assertTrue(transport.sent.last().second.contains("delete"))
        assertTrue(api.deletedCalls.isEmpty())

        // An incoming message updates the preview and unread count without the server.
        transport.sink!!(
            NearbyEvent.Message(
                "ep1",
                """{"type":"message","messageId":"m-peer","body":"Hi back","createdAt":123}""",
            ),
        )
        assertEquals("Hi back", conversationDao.rows[nearbyConversationId]?.lastMessagePreview)
        assertEquals(1, conversationDao.rows[nearbyConversationId]?.unreadCount)
        repository.markRead(nearbyConversationId)
        assertEquals(0, conversationDao.rows[nearbyConversationId]?.unreadCount)
        assertTrue(api.readCalls.isEmpty())

        // A server conversation refresh keeps the nearby chat.
        api.conversationList = listOf(sampleConversation(id = "conv-server"))
        repository.refreshConversations()
        assertNotNull(conversationDao.rows[nearbyConversationId])
        assertNotNull(conversationDao.rows["conv-server"])
    }

    @Test
    fun refreshConversationsCachesRowsAndRemovesStaleOnes() = runTest {
        val repository = TestRepositoryScope()
        conversationDao.upsert(ConversationEntity("stale", "Old", null, 1L))
        api.conversationList = listOf(
            sampleConversation(id = "conv-1"),
            sampleConversation(id = "conv-2"),
        )

        repository.refreshConversations()

        assertNull(conversationDao.findById("stale"))
        assertNotNull(conversationDao.findById("conv-1"))
        assertEquals("Bob", conversationDao.findById("conv-1")!!.title)

        api.conversationList = emptyList()
        repository.refreshConversations()
        assertTrue(conversationDao.rows.isEmpty())
    }

    @Test
    fun openConversationUsesLowercaseUsernameAndLoadsLatestMessages() = runTest {
        val repository = TestRepositoryScope()
        api.createResult = sampleConversation()
        api.pages += MessagesPageDto(listOf(serverMessage("m1", 1, "peer", "Hi")), hasMore = false)

        val id = repository.openConversation("  BOB_Builder ")

        assertEquals(CONVERSATION_ID, id)
        assertEquals("bob_builder", api.lastCreatedUsername)
        assertEquals(listOf(MessageCall(CONVERSATION_ID, null, null, 50)), api.messageCalls)
        val stored = messageDao.findByClientMessageId("c-1")
        assertNotNull(stored)
        assertEquals(MessageStatus.DELIVERED, stored!!.status)
    }

    @Test
    fun sendMessageInsertsOptimisticThenConfirmsWithServerId() = runTest {
        val repository = TestRepositoryScope()
        conversationDao.upsert(ConversationEntity(CONVERSATION_ID, "Bob", null, null))

        repository.sendMessage(CONVERSATION_ID, "  Hello Bob  ")

        assertEquals(1, api.sentRequests.size)
        assertEquals("Hello Bob", api.sentRequests[0].body)
        val stored = messageDao.findByClientMessageId(api.sentRequests[0].clientMessageId)!!
        assertEquals(MessageStatus.SENT, stored.status)
        assertEquals("srv-${stored.clientMessageId}", stored.serverId)
        assertEquals(101, stored.seq)
        assertEquals("me", stored.senderId)
        assertEquals("Hello Bob", conversationDao.findById(CONVERSATION_ID)!!.lastMessagePreview)
    }

    @Test
    fun failedSendStaysFailedAndRetryReusesTheSameClientMessageId() = runTest {
        val repository = TestRepositoryScope()
        conversationDao.upsert(ConversationEntity(CONVERSATION_ID, "Bob", null, null))
        api.failNextSend = true

        try {
            repository.sendMessage(CONVERSATION_ID, "Hello")
            fail("Expected the send to fail")
        } catch (error: ApiException) {
            assertEquals(500, error.statusCode)
        }

        val clientId = api.sentRequests.single().clientMessageId
        val failed = messageDao.findByClientMessageId(clientId)!!
        assertEquals(MessageStatus.FAILED, failed.status)
        assertFalse(failed.status == MessageStatus.SENT)

        repository.retryMessage(failed.id)

        assertEquals(2, api.sentRequests.size)
        assertEquals(clientId, api.sentRequests[1].clientMessageId)
        assertEquals(MessageStatus.SENT, messageDao.findByClientMessageId(clientId)!!.status)
        // Room's unique clientMessageId index means one local row, not two.
        assertEquals(1, messageDao.rows.size)
    }

    @Test
    fun reconnectResendsFailedMessageWithSameClientMessageId() = runTest {
        val repository = TestRepositoryScope()
        conversationDao.upsert(ConversationEntity(CONVERSATION_ID, "Bob", null, null))
        api.failNextSend = true
        runCatching { repository.sendMessage(CONVERSATION_ID, "Offline hello") }
        val clientId = api.sentRequests.single().clientMessageId
        assertEquals(MessageStatus.FAILED, messageDao.findByClientMessageId(clientId)!!.status)

        repository.onSocketEvent(ChatSocketEvent.Connected)

        assertEquals(2, api.sentRequests.size)
        assertEquals(clientId, api.sentRequests[1].clientMessageId)
        val stored = messageDao.findByClientMessageId(clientId)!!
        assertEquals(MessageStatus.SENT, stored.status)
        assertEquals("srv-$clientId", stored.serverId)
        assertEquals(1, messageDao.rows.size)
    }

    @Test
    fun reconnectResendsPendingAndSendingRowsFromPreviousRun() = runTest {
        val repository = TestRepositoryScope()
        conversationDao.upsert(ConversationEntity(CONVERSATION_ID, "Bob", null, null))
        messageDao.upsert(
            MessageEntity("local-1", CONVERSATION_ID, "c-pending", "me", "Pending", MessageStatus.PENDING, 1L),
        )
        messageDao.upsert(
            MessageEntity("local-2", CONVERSATION_ID, "c-sending", "me", "Sending", MessageStatus.SENDING, 2L),
        )

        repository.onSocketEvent(ChatSocketEvent.Connected)

        assertEquals(listOf("c-pending", "c-sending"), api.sentRequests.map { it.clientMessageId })
        assertEquals(MessageStatus.SENT, messageDao.findById("local-1")!!.status)
        assertEquals(MessageStatus.SENT, messageDao.findById("local-2")!!.status)
        assertEquals(2, messageDao.rows.size)
    }

    @Test
    fun reconnectReplayKeepsFailedMessageAndSendsTheNextOne() = runTest {
        val repository = TestRepositoryScope()
        conversationDao.upsert(ConversationEntity(CONVERSATION_ID, "Bob", null, null))
        messageDao.upsert(
            MessageEntity("local-1", CONVERSATION_ID, "c-1", "me", "First", MessageStatus.FAILED, 1L),
        )
        messageDao.upsert(
            MessageEntity("local-2", CONVERSATION_ID, "c-2", "me", "Second", MessageStatus.FAILED, 2L),
        )
        api.failSendsRemaining = 1

        repository.onSocketEvent(ChatSocketEvent.Connected)

        assertEquals(listOf("c-1", "c-2"), api.sentRequests.map { it.clientMessageId })
        assertEquals(MessageStatus.FAILED, messageDao.findById("local-1")!!.status)
        assertEquals(MessageStatus.SENT, messageDao.findById("local-2")!!.status)
    }

    @Test
    fun reconnectReplayDoesNotResendConfirmedMessages() = runTest {
        val repository = TestRepositoryScope()
        conversationDao.upsert(ConversationEntity(CONVERSATION_ID, "Bob", null, null))
        repository.sendMessage(CONVERSATION_ID, "Already sent")

        repository.onSocketEvent(ChatSocketEvent.Connected)

        assertEquals(1, api.sentRequests.size)
    }

    @Test
    fun socketEchoDoesNotDuplicateOwnMessage() = runTest {
        val repository = TestRepositoryScope()
        conversationDao.upsert(ConversationEntity(CONVERSATION_ID, "Bob", null, null))
        repository.sendMessage(CONVERSATION_ID, "Hello")
        val clientId = api.sentRequests.single().clientMessageId
        val local = messageDao.findByClientMessageId(clientId)!!

        repository.onSocketEvent(
            ChatSocketEvent.MessageNew(
                CONVERSATION_ID,
                serverMessage(local.serverId!!, local.seq!!, "me", "Hello", clientId),
            ),
        )

        assertEquals(1, messageDao.rows.size)
        assertEquals(MessageStatus.SENT, messageDao.findById(local.id)!!.status)
        assertEquals(0, conversationDao.findById(CONVERSATION_ID)!!.unreadCount)
    }

    @Test
    fun incomingMessageBumpsUnreadAndMarkReadResetsIt() = runTest {
        val repository = TestRepositoryScope()
        conversationDao.upsert(ConversationEntity(CONVERSATION_ID, "Bob", null, null))

        repository.onSocketEvent(
            ChatSocketEvent.MessageNew(CONVERSATION_ID, serverMessage("m1", 5, "peer", "Ping")),
        )

        val afterIncoming = conversationDao.findById(CONVERSATION_ID)!!
        assertEquals(1, afterIncoming.unreadCount)
        assertEquals("Ping", afterIncoming.lastMessagePreview)
        assertEquals(MessageStatus.DELIVERED, messageDao.findByClientMessageId("c-5")!!.status)

        repository.markRead(CONVERSATION_ID)

        assertEquals(listOf(CONVERSATION_ID to 5), api.readCalls)
        assertEquals(0, conversationDao.findById(CONVERSATION_ID)!!.unreadCount)
    }

    @Test
    fun peerReadReceiptMarksOwnMessagesReadAndStoresPointer() = runTest {
        val repository = TestRepositoryScope()
        conversationDao.upsert(ConversationEntity(CONVERSATION_ID, "Bob", null, null))
        repository.sendMessage(CONVERSATION_ID, "One")
        val own = messageDao.rows.values.single()

        repository.onSocketEvent(
            ChatSocketEvent.MessageRead(CONVERSATION_ID, "peer", own.seq!!),
        )

        assertEquals(MessageStatus.READ, messageDao.findById(own.id)!!.status)
        assertEquals(own.seq, conversationDao.findById(CONVERSATION_ID)!!.peerLastReadSeq)

        // Own receipt is ignored: it must not mark the peer's messages as read by us.
        repository.onSocketEvent(ChatSocketEvent.MessageRead(CONVERSATION_ID, "me", 999))
        assertEquals(own.seq, conversationDao.findById(CONVERSATION_ID)!!.peerLastReadSeq)
    }

    @Test
    fun loadOlderRequestsPageBeforeOldestSeq() = runTest {
        val repository = TestRepositoryScope()
        api.pages += MessagesPageDto(listOf(serverMessage("m10", 10, "peer", "New")), hasMore = false)
        repository.openConversation("bob_builder")
        api.pages += MessagesPageDto(listOf(serverMessage("m5", 5, "peer", "Old")), hasMore = true)

        val hasMore = repository.loadOlder(CONVERSATION_ID)

        assertTrue(hasMore)
        assertEquals(MessageCall(CONVERSATION_ID, 10, null, 50), api.messageCalls.last())
        assertNotNull(messageDao.findByClientMessageId("c-5"))
    }

    @Test
    fun reconnectPullsMessagesMissedWhileOfflineWithAfterSeq() = runTest {
        val repository = TestRepositoryScope()
        api.conversationList = listOf(sampleConversation(unread = 2))
        messageDao.upsert(
            MessageEntity(
                id = "m10",
                conversationId = CONVERSATION_ID,
                clientMessageId = "c-10",
                senderId = "me",
                body = "Old",
                status = MessageStatus.SENT,
                createdAt = 1L,
                serverId = "m10",
                seq = 10,
            ),
        )
        api.pages += MessagesPageDto(
            listOf(
                serverMessage("m11", 11, "peer", "Missed 1"),
                serverMessage("m12", 12, "peer", "Missed 2"),
            ),
            hasMore = false,
        )

        repository.onSocketEvent(ChatSocketEvent.Connected)

        assertEquals(listOf(MessageCall(CONVERSATION_ID, null, 10, 50)), api.messageCalls)
        val missed = messageDao.findByClientMessageId("c-11")!!
        assertEquals("Missed 1", missed.body)
        assertEquals(11, missed.seq)
        assertEquals(MessageStatus.DELIVERED, missed.status)
        assertNotNull(messageDao.findByClientMessageId("c-12"))
        assertEquals(2, conversationDao.findById(CONVERSATION_ID)!!.unreadCount)
    }

    @Test
    fun sendAttachmentUploadsThenSendsWithAttachmentIdAndCaption() = runTest {
        val repository = TestRepositoryScope()
        conversationDao.upsert(ConversationEntity(CONVERSATION_ID, "Bob", null, null))

        repository.sendAttachment(
            CONVERSATION_ID,
            byteArrayOf(1, 2, 3),
            "photo.png",
            durationMs = null,
            caption = "  Look  ",
        )

        assertEquals(1, api.uploadedFiles.size)
        assertEquals("photo.png", api.uploadedFiles[0].fileName)
        val request = api.sentRequests.single()
        assertEquals("att-1", request.attachmentId)
        assertEquals("Look", request.body)
        val stored = messageDao.findByClientMessageId(request.clientMessageId)!!
        assertEquals(MessageStatus.SENT, stored.status)
        assertEquals("IMAGE", stored.kind)
        assertEquals("att-1", stored.attachmentId)
        assertEquals("photo.png", stored.attachmentFileName)
        assertEquals("Look", conversationDao.findById(CONVERSATION_ID)!!.lastMessagePreview)
    }

    @Test
    fun failedAttachmentSendStaysFailedAndRetryReusesTheAttachment() = runTest {
        val repository = TestRepositoryScope()
        conversationDao.upsert(ConversationEntity(CONVERSATION_ID, "Bob", null, null))
        api.failNextSend = true

        runCatching {
            repository.sendAttachment(CONVERSATION_ID, byteArrayOf(9, 8, 7), "voice.m4a", durationMs = 1200)
        }

        val clientId = api.sentRequests.single().clientMessageId
        val failed = messageDao.findByClientMessageId(clientId)!!
        assertEquals(MessageStatus.FAILED, failed.status)
        assertEquals("att-1", failed.attachmentId)

        repository.retryMessage(failed.id)

        assertEquals(2, api.sentRequests.size)
        assertEquals("att-1", api.sentRequests[1].attachmentId)
        assertEquals(clientId, api.sentRequests[1].clientMessageId)
        assertEquals(MessageStatus.SENT, messageDao.findByClientMessageId(clientId)!!.status)
    }

    @Test
    fun uploadFailureDoesNotCreateALocalMessage() = runTest {
        val repository = TestRepositoryScope()
        conversationDao.upsert(ConversationEntity(CONVERSATION_ID, "Bob", null, null))
        api.failNextUpload = true

        val error = runCatching {
            repository.sendAttachment(CONVERSATION_ID, byteArrayOf(1), "bad.exe", null)
        }.exceptionOrNull()

        assertTrue(error is ApiException)
        assertEquals(400, (error as ApiException).statusCode)
        assertTrue(messageDao.rows.isEmpty())
        assertTrue(api.sentRequests.isEmpty())
    }

    @Test
    fun createGroupCachesGroupConversation() = runTest {
        val repository = TestRepositoryScope()

        val id = repository.createGroup(" Team ", " Planning ", listOf("bob_builder"))

        assertEquals("group-1", id)
        val request = api.groupRequests.single()
        assertEquals("Team", request.title)
        assertEquals("Planning", request.description)
        assertEquals(listOf("bob_builder"), request.memberUsernames)
        val stored = conversationDao.findById("group-1")!!
        assertEquals("Team", stored.title)
        assertTrue(stored.isGroup)
        assertEquals("OWNER", stored.myRole)
        assertEquals(3, stored.memberCount)
    }

    @Test
    fun updateConversationSendsDisappearingOffAsZeroAndKeepsNullInCache() = runTest {
        val repository = TestRepositoryScope()
        api.groupResult = sampleGroupConversation()
        api.conversationById = sampleGroupConversation()

        val updated = repository.updateConversation("group-1", disappearingSeconds = 0)

        assertEquals(0, api.updateRequests.single().disappearingSeconds)
        assertNull(updated.disappearingSeconds)
        assertNull(conversationDao.findById("group-1")!!.disappearingSeconds)
    }

    @Test
    fun conversationUpdatedEventRefreshesAndRemovesConversationsOn404() = runTest {
        val repository = TestRepositoryScope()
        conversationDao.upsert(ConversationEntity("conv-1", "Old title", null, null))
        messageDao.upsert(
            MessageEntity("m1", "conv-1", "c-1", "peer", "Hi", MessageStatus.DELIVERED, 1L, seq = 1),
        )
        api.conversationById = sampleGroupConversation(id = "conv-1", title = "New title")

        repository.onSocketEvent(ChatSocketEvent.ConversationUpdated("conv-1"))

        assertEquals("New title", conversationDao.findById("conv-1")!!.title)
        assertEquals("OWNER", conversationDao.findById("conv-1")!!.myRole)
        assertNotNull(messageDao.findById("m1"))

        api.conversationGetError = ApiException(404, "Conversation not found")
        repository.onSocketEvent(ChatSocketEvent.ConversationUpdated("conv-1"))

        assertNull(conversationDao.findById("conv-1"))
        assertNull(messageDao.findById("m1"))
    }

    @Test
    fun removingMyselfFromGroupClearsLocalConversation() = runTest {
        val repository = TestRepositoryScope()
        conversationDao.upsert(ConversationEntity("group-1", "Team", null, null, isGroup = true))
        messageDao.upsert(
            MessageEntity("m1", "group-1", "c-1", "peer", "Hi", MessageStatus.DELIVERED, 1L, seq = 1),
        )

        repository.removeMember("group-1", "me")

        assertEquals(listOf("group-1" to "me"), api.removedMembers)
        assertNull(conversationDao.findById("group-1"))
        assertTrue(messageDao.rows.isEmpty())
    }

    @Test
    fun editMessageStoresEditedBodyAndTimestamp() = runTest {
        val repository = TestRepositoryScope()
        messageDao.upsert(
            MessageEntity("m1", CONVERSATION_ID, "c-1", "me", "Old", MessageStatus.SENT, 1L, seq = 1),
        )

        repository.editMessage(CONVERSATION_ID, "m1", "  New text  ")

        assertEquals(Triple(CONVERSATION_ID, "m1", "New text"), api.editedCalls.single())
        val stored = messageDao.findById("m1")!!
        assertEquals("New text", stored.body)
        assertNotNull(stored.editedAt)
    }

    @Test
    fun deleteMessageMarksLocalMessageDeleted() = runTest {
        val repository = TestRepositoryScope()
        messageDao.upsert(
            MessageEntity("m1", CONVERSATION_ID, "c-1", "me", "Old", MessageStatus.SENT, 1L, seq = 1),
        )

        repository.deleteMessage(CONVERSATION_ID, "m1")

        assertEquals(listOf(CONVERSATION_ID to "m1"), api.deletedCalls)
        val stored = messageDao.findById("m1")!!
        assertEquals("", stored.body)
        assertNotNull(stored.deletedAt)
    }

    @Test
    fun messageUpdatedEventUpdatesTheLocalMessage() = runTest {
        val repository = TestRepositoryScope()
        messageDao.upsert(
            MessageEntity("m5", CONVERSATION_ID, "c-5", "peer", "Before", MessageStatus.DELIVERED, 1L, seq = 5),
        )

        repository.onSocketEvent(
            ChatSocketEvent.MessageUpdated(
                CONVERSATION_ID,
                MessageDto(
                    id = "m5",
                    seq = 5,
                    conversationId = CONVERSATION_ID,
                    senderId = "peer",
                    clientMessageId = "c-5",
                    body = "After",
                    createdAt = "2026-12-22T09:30:00.000Z",
                    editedAt = "2026-12-22T10:00:00.000Z",
                ),
            ),
        )

        val stored = messageDao.findById("m5")!!
        assertEquals("After", stored.body)
        assertNotNull(stored.editedAt)
        assertEquals(MessageStatus.DELIVERED, stored.status)
    }

    @Test
    fun reconnectDeltaSyncFollowsNextPages() = runTest {
        val repository = TestRepositoryScope()
        api.conversationList = listOf(sampleConversation())
        messageDao.upsert(
            MessageEntity(
                id = "m3",
                conversationId = CONVERSATION_ID,
                clientMessageId = "c-3",
                senderId = "me",
                body = "Three",
                status = MessageStatus.SENT,
                createdAt = 1L,
                serverId = "m3",
                seq = 3,
            ),
        )
        api.pages += MessagesPageDto(listOf(serverMessage("m4", 4, "peer", "Four")), hasMore = true)
        api.pages += MessagesPageDto(listOf(serverMessage("m5", 5, "peer", "Five")), hasMore = false)

        repository.onSocketEvent(ChatSocketEvent.Connected)

        assertEquals(listOf(3, 4), api.messageCalls.map { it.afterSeq })
        assertNotNull(messageDao.findByClientMessageId("c-4"))
        assertNotNull(messageDao.findByClientMessageId("c-5"))
    }

    @Test
    fun incomingSyncStartsPromptlyWhileOutboundResendIsSlow() = runTest {
        val repository = TestRepositoryScope()
        api.conversationList = listOf(sampleConversation(unread = 1))
        seedConfirmedMessage(seq = 10)
        messageDao.upsert(
            MessageEntity("local-failed", CONVERSATION_ID, "c-failed", "me", "Outbound", MessageStatus.FAILED, 2L),
        )
        api.pages += MessagesPageDto(listOf(serverMessage("m11", 11, "peer", "Missed")), hasMore = false)
        val sendGate = CompletableDeferred<Unit>()
        api.sendGate = sendGate

        val job = launch { repository.onSocketEvent(ChatSocketEvent.Connected) }
        runCurrent()

        // The missed message and list refresh finish while the outbound send waits.
        assertNotNull(messageDao.findByClientMessageId("c-11"))
        assertEquals(1, conversationDao.findById(CONVERSATION_ID)!!.unreadCount)
        assertEquals(listOf("c-failed"), api.sentRequests.map { it.clientMessageId })
        assertTrue(job.isActive)

        sendGate.complete(Unit)
        job.join()

        assertEquals(1, api.sentRequests.size)
        assertEquals("c-failed", api.sentRequests.single().clientMessageId)
        val outbound = messageDao.findByClientMessageId("c-failed")!!
        assertEquals(MessageStatus.SENT, outbound.status)
        assertEquals("srv-c-failed", outbound.serverId)
        assertEquals(1, messageDao.rows.values.count { it.clientMessageId == "c-failed" })
    }

    @Test
    fun incomingSyncAndConversationRefreshRunWhenOutboundResendFails() = runTest {
        val repository = TestRepositoryScope()
        api.conversationList = listOf(sampleConversation(unread = 2))
        seedConfirmedMessage(seq = 10)
        messageDao.upsert(
            MessageEntity("local-failed", CONVERSATION_ID, "c-failed", "me", "Outbound", MessageStatus.FAILED, 2L),
        )
        api.failSendsRemaining = 1
        api.pages += MessagesPageDto(listOf(serverMessage("m11", 11, "peer", "Missed")), hasMore = false)

        repository.onSocketEvent(ChatSocketEvent.Connected)

        assertNotNull(messageDao.findByClientMessageId("c-11"))
        assertEquals(2, conversationDao.findById(CONVERSATION_ID)!!.unreadCount)
        assertEquals(MessageStatus.FAILED, messageDao.findByClientMessageId("c-failed")!!.status)
    }

    @Test
    fun conversationRefreshStillRunsWhenMissedSyncFails() = runTest {
        val repository = TestRepositoryScope()
        api.conversationList = listOf(sampleConversation(unread = 3))
        seedConfirmedMessage(seq = 10)
        api.messagesError = ApiException(500, "Sync failed")

        repository.onSocketEvent(ChatSocketEvent.Connected)

        assertEquals(3, conversationDao.findById(CONVERSATION_ID)!!.unreadCount)
        assertTrue(api.messageCalls.isNotEmpty())
    }

    @Test
    fun foregroundSyncPullsMissedMessagesAndRefreshesConversations() = runTest {
        val repository = TestRepositoryScope()
        api.conversationList = listOf(sampleConversation(unread = 1))
        seedConfirmedMessage(seq = 10)
        api.pages += MessagesPageDto(listOf(serverMessage("m11", 11, "peer", "Missed")), hasMore = false)

        repository.syncOnForeground()

        assertNotNull(messageDao.findByClientMessageId("c-11"))
        assertEquals(listOf(10), api.messageCalls.map { it.afterSeq })
        assertEquals(1, conversationDao.findById(CONVERSATION_ID)!!.unreadCount)
    }

    @Test
    fun foregroundSyncDuringRunningSyncQueuesOneRerun() = runTest {
        val repository = TestRepositoryScope()
        api.conversationList = listOf(sampleConversation(unread = 1))
        seedConfirmedMessage(seq = 10)
        api.pages += MessagesPageDto(listOf(serverMessage("m11", 11, "peer", "Missed")), hasMore = false)
        val gate = CompletableDeferred<Unit>()
        api.messagesGate = gate

        val first = launch { repository.syncOnForeground() }
        runCurrent()
        assertEquals(1, api.messageCalls.size)

        // Two more requests arrive while the first sync is held.
        repository.syncOnForeground()
        repository.syncOnForeground()
        assertEquals("Concurrent callers must not start parallel requests", 1, api.messageCalls.size)

        gate.complete(Unit)
        first.join()
        assertNotNull(messageDao.findByClientMessageId("c-11"))
        assertEquals("Coalesced requests run one extra pass", 2, api.messageCalls.size)
    }

    @Test
    fun reconnectTriggerDuringForegroundSyncFetchesLatestMessages() = runTest {
        val repository = TestRepositoryScope()
        api.conversationList = listOf(sampleConversation(unread = 1))
        seedConfirmedMessage(seq = 10)
        // The first pass gets an empty page; the queued rerun must fetch m11.
        api.pages += MessagesPageDto(emptyList(), hasMore = false)
        api.pages += MessagesPageDto(listOf(serverMessage("m11", 11, "peer", "Missed")), hasMore = false)
        val gate = CompletableDeferred<Unit>()
        api.messagesGate = gate

        val foreground = launch { repository.syncOnForeground() }
        runCurrent()
        assertEquals(1, api.messageCalls.size)

        // Reconnect arrives while the foreground sync is still running.
        repository.onSocketEvent(ChatSocketEvent.Connected)
        gate.complete(Unit)
        foreground.join()

        assertNotNull(messageDao.findByClientMessageId("c-11"))
        assertEquals(2, api.messageCalls.size)
        assertEquals(listOf(10, 10), api.messageCalls.map { it.afterSeq })
    }

    @Test
    fun cancelledSyncReleasesLockForNextSuccessfulSync() = runTest {
        val repository = TestRepositoryScope()
        api.conversationList = listOf(sampleConversation(unread = 1))
        seedConfirmedMessage(seq = 10)
        val gate = CompletableDeferred<Unit>()
        api.messagesGate = gate

        val first = launch { repository.syncOnForeground() }
        runCurrent()
        assertEquals(1, api.messageCalls.size)

        first.cancel()
        first.join()
        gate.complete(Unit)

        api.pages += MessagesPageDto(listOf(serverMessage("m11", 11, "peer", "Missed")), hasMore = false)
        repository.syncOnForeground()

        assertNotNull(messageDao.findByClientMessageId("c-11"))
        assertEquals(2, api.messageCalls.size)
    }

    @Test
    fun reconnectDeltaSyncMultiPageKeepsOrderAndDeduplicatesSocketEcho() = runTest {
        val repository = TestRepositoryScope()
        api.conversationList = listOf(sampleConversation(unread = 4))
        seedConfirmedMessage(seq = 10)
        // The socket event for seq 11 arrives before the delta sync finishes.
        repository.onSocketEvent(
            ChatSocketEvent.MessageNew(CONVERSATION_ID, serverMessage("m11", 11, "peer", "Eleven")),
        )
        api.pages += MessagesPageDto(
            listOf(
                serverMessage("m11", 11, "peer", "Eleven"),
                serverMessage("m12", 12, "peer", "Twelve"),
            ),
            hasMore = true,
        )
        api.pages += MessagesPageDto(
            listOf(serverMessage("m13", 13, "peer", "Thirteen")),
            hasMore = false,
        )

        repository.onSocketEvent(ChatSocketEvent.Connected)

        assertEquals(listOf(11, 12), api.messageCalls.map { it.afterSeq })
        val serverMessages = messageDao.rows.values.filter { it.seq != null }
        assertEquals(listOf(10, 11, 12, 13), serverMessages.mapNotNull { it.seq }.sorted())
        assertEquals(1, messageDao.rows.values.count { it.clientMessageId == "c-11" })
        assertEquals(4, serverMessages.size)
    }

    @Test
    fun concurrentResendAndDeltaSyncKeepOneConfirmedRow() = runTest {
        val repository = TestRepositoryScope()
        api.conversationList = listOf(sampleConversation())
        seedConfirmedMessage(seq = 10)
        api.seqCounter = 10
        api.pages += MessagesPageDto(
            listOf(serverMessage("srv-c-1", 11, "me", "Hello", clientMessageId = "c-1")),
            hasMore = false,
        )
        messageDao.upsert(
            MessageEntity("local-1", CONVERSATION_ID, "c-1", "me", "Hello", MessageStatus.SENDING, 2L),
        )
        val gate = CompletableDeferred<Unit>()
        api.sendGate = gate

        val resend = launch { repository.resendQueued() }
        runCurrent()
        assertEquals(listOf("c-1"), api.sentRequests.map { it.clientMessageId })

        // Delta sync pulls the same message (same clientMessageId) from the server.
        repository.syncMissed()
        val synced = messageDao.findById("local-1")!!
        assertEquals(MessageStatus.SENT, synced.status)
        assertEquals("srv-c-1", synced.serverId)

        gate.complete(Unit)
        resend.join()

        val rows = messageDao.rows.values.filter { it.clientMessageId == "c-1" }
        assertEquals("Must stay one local row", 1, rows.size)
        assertEquals(MessageStatus.SENT, rows.single().status)
        assertEquals("srv-c-1", rows.single().serverId)
    }

    @Test
    fun confirmedSentStatusSurvivesLateDeliveryFailure() = runTest {
        val repository = TestRepositoryScope()
        api.conversationList = listOf(sampleConversation())
        seedConfirmedMessage(seq = 10)
        api.pages += MessagesPageDto(
            listOf(serverMessage("srv-c-late", 11, "me", "Late", clientMessageId = "c-late")),
            hasMore = false,
        )
        messageDao.upsert(
            MessageEntity("local-late", CONVERSATION_ID, "c-late", "me", "Late", MessageStatus.FAILED, 2L),
        )
        val gate = CompletableDeferred<Unit>()
        api.sendGate = gate
        api.failNextSend = true

        val resend = launch { repository.resendQueued() }
        runCurrent()
        assertEquals(listOf("c-late"), api.sentRequests.map { it.clientMessageId })

        // The server already accepted the message; delta sync confirms it.
        repository.syncMissed()
        val confirmed = messageDao.findByClientMessageId("c-late")!!
        assertEquals(MessageStatus.SENT, confirmed.status)
        assertEquals("srv-c-late", confirmed.serverId)

        // The late HTTP failure must not downgrade the confirmed row.
        gate.complete(Unit)
        resend.join()

        val after = messageDao.findByClientMessageId("c-late")!!
        assertEquals(MessageStatus.SENT, after.status)
        assertEquals("srv-c-late", after.serverId)
        assertEquals(1, messageDao.rows.values.count { it.clientMessageId == "c-late" })
        assertEquals(1, api.sentRequests.size)
    }

    @Test
    fun duplicateIncomingMessageDoesNotIncrementUnreadTwice() = runTest {
        val repository = TestRepositoryScope()
        conversationDao.upsert(ConversationEntity(CONVERSATION_ID, "Bob", null, 0))
        val incoming = serverMessage("m5", 5, "peer", "Ping")

        repository.onSocketEvent(ChatSocketEvent.MessageNew(CONVERSATION_ID, incoming))
        repository.onSocketEvent(ChatSocketEvent.MessageNew(CONVERSATION_ID, incoming))

        assertEquals(1, conversationDao.findById(CONVERSATION_ID)!!.unreadCount)
        assertEquals(1, messageDao.rows.values.count { it.clientMessageId == "c-5" })
    }

    @Test
    fun lateFailureCannotOverwriteConfirmationCommittedBeforeConditionalUpdate() = runTest {
        val repository = TestRepositoryScope()
        api.conversationList = listOf(sampleConversation())
        seedConfirmedMessage(seq = 10)
        api.pages += MessagesPageDto(
            listOf(serverMessage("srv-c-late", 11, "me", "Late", clientMessageId = "c-late")),
            hasMore = false,
        )
        messageDao.upsert(
            MessageEntity("local-late", CONVERSATION_ID, "c-late", "me", "Late", MessageStatus.FAILED, 2L),
        )
        val sendGate = CompletableDeferred<Unit>()
        val failureUpdateStarted = CompletableDeferred<Unit>()
        val allowFailureUpdate = CompletableDeferred<Unit>()
        api.sendGate = sendGate
        api.failNextSend = true
        messageDao.beforeMarkFailed = {
            failureUpdateStarted.complete(Unit)
            allowFailureUpdate.await()
        }

        val resend = launch { repository.resendQueued() }
        runCurrent()
        assertEquals(listOf("c-late"), api.sentRequests.map { it.clientMessageId })

        // Trigger the late HTTP failure. The failure path pauses before its DB update.
        sendGate.complete(Unit)
        runCurrent()
        assertTrue(failureUpdateStarted.isCompleted)

        // Confirmation commits while the failure update is paused.
        repository.syncMissed()
        val confirmed = messageDao.findByClientMessageId("c-late")!!
        assertEquals(MessageStatus.SENT, confirmed.status)
        assertEquals("srv-c-late", confirmed.serverId)

        allowFailureUpdate.complete(Unit)
        resend.join()

        val after = messageDao.findByClientMessageId("c-late")!!
        assertEquals(MessageStatus.SENT, after.status)
        assertEquals("srv-c-late", after.serverId)
        assertEquals(1, messageDao.rows.values.count { it.clientMessageId == "c-late" })
    }

    @Test
    fun concurrentIncomingMessagesKeepBothUnreadIncrements() = runTest {
        val repository = TestRepositoryScope()
        conversationDao.upsert(ConversationEntity(CONVERSATION_ID, "Bob", null, 0))
        conversationDao.yieldOnUpsert = true
        val first = serverMessage("m1", 1, "peer", "One", clientMessageId = "c-1")
        val second = serverMessage("m2", 2, "peer", "Two", clientMessageId = "c-2")

        val firstJob = launch {
            repository.onSocketEvent(ChatSocketEvent.MessageNew(CONVERSATION_ID, first))
        }
        val secondJob = launch {
            repository.onSocketEvent(ChatSocketEvent.MessageNew(CONVERSATION_ID, second))
        }
        runCurrent()
        firstJob.join()
        secondJob.join()

        assertEquals(2, conversationDao.findById(CONVERSATION_ID)!!.unreadCount)
        assertNotNull(messageDao.findByClientMessageId("c-1"))
        assertNotNull(messageDao.findByClientMessageId("c-2"))
    }

    @Test
    fun concurrentDuplicateIncomingMessagesIncrementUnreadOnce() = runTest {
        val repository = TestRepositoryScope()
        conversationDao.upsert(ConversationEntity(CONVERSATION_ID, "Bob", null, 0))
        conversationDao.yieldOnUpsert = true
        messageDao.yieldOnClientLookup = true
        val incoming = serverMessage("m5", 5, "peer", "Ping")

        val firstJob = launch {
            repository.onSocketEvent(ChatSocketEvent.MessageNew(CONVERSATION_ID, incoming))
        }
        val secondJob = launch {
            repository.onSocketEvent(ChatSocketEvent.MessageNew(CONVERSATION_ID, incoming))
        }
        runCurrent()
        firstJob.join()
        secondJob.join()

        assertEquals(1, conversationDao.findById(CONVERSATION_ID)!!.unreadCount)
        assertEquals(1, messageDao.rows.values.count { it.clientMessageId == "c-5" })
    }

    @Test
    fun concurrentMessageAndReadEventsPreserveBothConversationChanges() = runTest {
        val repository = TestRepositoryScope()
        conversationDao.upsert(
            ConversationEntity(CONVERSATION_ID, "Bob", null, 0, peerLastReadSeq = 2),
        )
        conversationDao.yieldOnUpsert = true
        val incoming = serverMessage("m5", 5, "peer", "Ping")
        val readReceipt = ChatSocketEvent.MessageRead(
            conversationId = CONVERSATION_ID,
            userId = "peer",
            upToSeq = 5,
        )

        val messageJob = launch {
            repository.onSocketEvent(ChatSocketEvent.MessageNew(CONVERSATION_ID, incoming))
        }
        val readJob = launch {
            repository.onSocketEvent(readReceipt)
        }
        runCurrent()
        messageJob.join()
        readJob.join()

        val conversation = conversationDao.findById(CONVERSATION_ID)!!
        assertEquals(1, conversation.unreadCount)
        assertEquals(5, conversation.peerLastReadSeq)
        assertEquals("Ping", conversation.lastMessagePreview)
    }

    @Test
    fun queuedRerunSurvivesCancellationOfOriginalSyncCaller() = runTest {
        val repository = TestRepositoryScope()
        api.conversationList = listOf(sampleConversation())
        seedConfirmedMessage(seq = 10)
        api.pages += MessagesPageDto(emptyList(), hasMore = false)
        api.pages += MessagesPageDto(
            listOf(serverMessage("m11", 11, "peer", "Missed")),
            hasMore = false,
        )
        val gate = CompletableDeferred<Unit>()
        api.messagesGate = gate

        val first = launch { repository.syncOnForeground() }
        runCurrent()
        assertEquals(1, api.messageCalls.size)

        // Caller B queues a rerun while A owns the running sync.
        repository.syncOnForeground()
        // Cancel A only. The shared sync job must stay alive.
        first.cancel()
        first.join()

        // No further sync request. Releasing the first pass must run the rerun.
        gate.complete(Unit)
        val firstCall = api.messageCallsCompleted.receive()
        val secondCall = api.messageCallsCompleted.receive()
        assertEquals(10, firstCall.afterSeq)
        assertEquals(10, secondCall.afterSeq)
        assertNotNull(messageDao.findByClientMessageId("c-11"))
    }

    private suspend fun seedConfirmedMessage(seq: Int) {
        messageDao.upsert(
            MessageEntity(
                id = "m$seq",
                conversationId = CONVERSATION_ID,
                clientMessageId = "c-$seq",
                senderId = "me",
                body = "Old",
                status = MessageStatus.SENT,
                createdAt = 1L,
                serverId = "m$seq",
                seq = seq,
            ),
        )
    }
}
