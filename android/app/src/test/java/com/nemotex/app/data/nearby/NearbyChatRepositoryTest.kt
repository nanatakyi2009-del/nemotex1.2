package com.nemotex.app.data.nearby

import com.nemotex.app.data.local.ConversationCheckpoint
import com.nemotex.app.data.local.ConversationDao
import com.nemotex.app.data.local.ConversationEntity
import com.nemotex.app.data.local.MessageDao
import com.nemotex.app.data.local.MessageEntity
import com.nemotex.app.data.local.MessageStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeNearbyTransport : NearbyTransport {
    val sent = mutableListOf<Pair<String, String>>()
    val connected = mutableListOf<String>()
    val accepted = mutableListOf<String>()
    val rejected = mutableListOf<String>()
    var stopped = false
    var identity: String? = null
    var sink: ((NearbyEvent) -> Unit)? = null

    override fun start(identity: String, onEvent: (NearbyEvent) -> Unit) {
        this.identity = identity
        sink = onEvent
    }

    override fun connect(endpointId: String) {
        connected += endpointId
    }

    override fun accept(endpointId: String) {
        accepted += endpointId
    }

    override fun reject(endpointId: String) {
        rejected += endpointId
    }

    override fun send(endpointId: String, text: String) {
        sent += endpointId to text
    }

    override fun stop() {
        stopped = true
    }

    fun emit(event: NearbyEvent) {
        sink!!(event)
    }
}

private class NearbyConversationDao : ConversationDao {
    val rows = LinkedHashMap<String, ConversationEntity>()
    private val flow = MutableStateFlow<List<ConversationEntity>>(emptyList())
    private fun publish() {
        flow.value = rows.values.toList()
    }

    override fun observeAll(): Flow<List<ConversationEntity>> = flow
    override fun observeById(id: String): Flow<ConversationEntity?> =
        flow.map { list -> list.firstOrNull { it.id == id } }
    override suspend fun findById(id: String): ConversationEntity? = rows[id]
    override suspend fun upsert(conversation: ConversationEntity) {
        rows[conversation.id] = conversation
        publish()
    }
    override suspend fun delete(id: String) {
        rows.remove(id)
        publish()
    }
    override suspend fun deleteServerNotIn(ids: List<String>) = Unit
    override suspend fun deleteAllServer() = Unit
}

private class NearbyMessageDao : MessageDao {
    val rows = LinkedHashMap<String, MessageEntity>()
    private val flow = MutableStateFlow<List<MessageEntity>>(emptyList())
    private fun publish() {
        flow.value = rows.values.toList()
    }

    override fun observeByConversation(conversationId: String): Flow<List<MessageEntity>> =
        flow.map { list -> list.filter { it.conversationId == conversationId } }
    override suspend fun page(conversationId: String, limit: Int, offset: Int): List<MessageEntity> =
        rows.values.filter { it.conversationId == conversationId }.drop(offset).take(limit)
    override suspend fun queuedForSync(): List<MessageEntity> = emptyList()
    override suspend fun findByClientMessageId(clientMessageId: String): MessageEntity? =
        rows.values.firstOrNull { it.clientMessageId == clientMessageId }
    override suspend fun findById(id: String): MessageEntity? = rows[id]
    override suspend fun minSeq(conversationId: String): Int? = null
    override suspend fun maxSeq(conversationId: String): Int? = null
    override suspend fun maxSeqByConversation(): List<ConversationCheckpoint> = emptyList()
    override suspend fun upsert(message: MessageEntity) {
        rows[message.id] = message
        publish()
    }
    override suspend fun updateStatus(id: String, status: MessageStatus, serverId: String?, errorCode: String?) {
        rows[id]?.let { rows[id] = it.copy(status = status) }
        publish()
    }
    override suspend fun markFailedIfUnconfirmed(id: String, errorCode: String?): Int {
        val row = rows[id] ?: return 0
        if (row.serverId != null || row.status == MessageStatus.FAILED) return 0
        rows[id] = row.copy(status = MessageStatus.FAILED, errorCode = errorCode)
        publish()
        return 1
    }
    override suspend fun markOwnRead(conversationId: String, senderId: String, upToSeq: Int) = Unit
    override suspend fun deleteSynced(conversationId: String) = Unit
    override suspend fun deleteByConversation(conversationId: String) {
        rows.values.removeAll { it.conversationId == conversationId }
        publish()
    }
    override suspend fun clearServerMessages() = Unit
}

class NearbyChatRepositoryTest {
    private val transport = FakeNearbyTransport()
    private val conversations = NearbyConversationDao()
    private val messages = NearbyMessageDao()
    private val repository = NearbyChatRepository(
        transport = transport,
        conversations = conversations,
        messages = messages,
        scope = CoroutineScope(Dispatchers.Unconfined),
        identity = { "Ada" },
    ).also { it.start() }

    @Test
    fun discoveryConnectAndOpenConversation() {
        assertEquals("Ada", transport.identity)
        assertTrue(repository.state.value.active)

        transport.emit(NearbyEvent.PeerFound("ep1", "Bob"))
        transport.emit(NearbyEvent.PeerFound("ep2", "Carol"))
        assertEquals(listOf("Bob", "Carol"), repository.state.value.peers.map { it.name })

        transport.emit(NearbyEvent.PeerLost("ep2"))
        assertEquals(listOf("Bob"), repository.state.value.peers.map { it.name })

        repository.connect("ep1")
        assertEquals(listOf("ep1"), transport.connected)

        transport.emit(NearbyEvent.Connected("ep1", "Bob"))
        val id = NearbyChatRepository.conversationId("ep1")
        assertEquals("nearby-ep1", id)
        val conversation = conversations.rows[id]!!
        assertEquals("Bob", conversation.title)
        assertTrue(conversation.isNearby)
        assertEquals(id, repository.state.value.openedConversationId)
        assertEquals(listOf("Bob"), repository.state.value.connected.map { it.name })
        assertTrue(repository.state.value.peers.isEmpty())
        repository.consumeOpenedConversation()
        assertNull(repository.state.value.openedConversationId)

        transport.emit(NearbyEvent.Disconnected("ep1"))
        assertTrue(repository.state.value.connected.isEmpty())
        repository.stop()
        assertTrue(transport.stopped)
        assertEquals(NearbyUiState(), repository.state.value)
    }

    @Test
    fun sendingProducesTextEnvelopesForThePeer() {
        transport.emit(NearbyEvent.Connected("ep1", "Bob"))
        val id = NearbyChatRepository.conversationId("ep1")

        repository.sendMessage(id, "m-1", "Hello Bob", 1000L)
        repository.sendEdit(id, "m-1", "Hello again")
        repository.sendDelete(id, "m-1")

        assertEquals(listOf("ep1", "ep1", "ep1"), transport.sent.map { it.first })
        assertTrue(transport.sent[0].second.contains("\"type\":\"message\""))
        assertTrue(transport.sent[0].second.contains("\"messageId\":\"m-1\""))
        assertTrue(transport.sent[0].second.contains("\"body\":\"Hello Bob\""))
        assertTrue(transport.sent[0].second.contains("\"createdAt\":1000"))
        assertTrue(transport.sent[1].second.contains("\"type\":\"edit\""))
        assertTrue(transport.sent[1].second.contains("\"body\":\"Hello again\""))
        assertTrue(transport.sent[2].second.contains("\"type\":\"delete\""))
    }

    @Test
    fun incomingMessagesEditsAndDeletesUpdateRoom() {
        transport.emit(NearbyEvent.Connected("ep1", "Bob"))
        val id = NearbyChatRepository.conversationId("ep1")

        transport.emit(
            NearbyEvent.Message(
                "ep1",
                """{"type":"message","messageId":"m-peer","body":"Hi Ada","createdAt":2000}""",
            ),
        )
        val stored = messages.rows["m-peer"]!!
        assertEquals(id, stored.conversationId)
        assertEquals("nearby-ep1", stored.senderId)
        assertEquals("Hi Ada", stored.body)
        assertEquals(MessageStatus.DELIVERED, stored.status)
        assertEquals(2000L, stored.createdAt)
        assertEquals("Hi Ada", conversations.rows[id]?.lastMessagePreview)
        assertEquals(2000L, conversations.rows[id]?.lastMessageAt)
        assertEquals(1, conversations.rows[id]?.unreadCount)

        transport.emit(
            NearbyEvent.Message("ep1", """{"type":"edit","messageId":"m-peer","body":"Hi again"}"""),
        )
        assertEquals("Hi again", messages.rows["m-peer"]?.body)
        assertTrue(messages.rows["m-peer"]?.editedAt != null)

        transport.emit(
            NearbyEvent.Message("ep1", """{"type":"delete","messageId":"m-peer"}"""),
        )
        assertEquals("", messages.rows["m-peer"]?.body)
        assertTrue(messages.rows["m-peer"]?.deletedAt != null)

        // Broken or unknown payloads are ignored.
        transport.emit(NearbyEvent.Message("ep1", "not json"))
        transport.emit(NearbyEvent.Message("ep1", """{"type":"message"}"""))
        transport.emit(NearbyEvent.Message("ep1", """{"type":"unknown","messageId":"x"}"""))
        assertEquals(1, messages.rows.size)
    }

    @Test
    fun failedConnectionSetsAnError() {
        transport.emit(NearbyEvent.Failed)
        assertEquals(com.nemotex.app.R.string.error_nearby_failed, repository.state.value.errorRes)
    }

    @Test
    fun pairingRequiresExplicitApproval() {
        transport.emit(NearbyEvent.PairingRequested("ep1", "Bob"))
        assertEquals(listOf("Bob"), repository.state.value.pairingRequests.map { it.name })

        repository.rejectPairing("ep1")
        assertEquals(listOf("ep1"), transport.rejected)
        assertTrue(repository.state.value.pairingRequests.isEmpty())

        transport.emit(NearbyEvent.PairingRequested("ep2", "Carol"))
        repository.approvePairing("ep2")
        assertEquals(listOf("ep2"), transport.accepted)
        assertTrue(repository.state.value.pairingRequests.isEmpty())
    }
}
