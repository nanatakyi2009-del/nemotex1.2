package com.nemotex.app.data.nearby

import androidx.annotation.StringRes
import com.nemotex.app.R
import com.nemotex.app.data.local.ConversationDao
import com.nemotex.app.data.local.ConversationEntity
import com.nemotex.app.data.local.MessageDao
import com.nemotex.app.data.local.MessageEntity
import com.nemotex.app.data.local.MessageStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

data class NearbyPeer(val endpointId: String, val name: String)

data class NearbyUiState(
    val active: Boolean = false,
    val peers: List<NearbyPeer> = emptyList(),
    val pairingRequests: List<NearbyPeer> = emptyList(),
    val connected: List<NearbyPeer> = emptyList(),
    @param:StringRes val errorRes: Int? = null,
    val openedConversationId: String? = null,
)

@Serializable
data class NearbyEnvelope(
    val type: String,
    val messageId: String? = null,
    val body: String? = null,
    val createdAt: Long = 0L,
)

/**
 * Local chats with phones close by. Messages go straight over the nearby
 * transport and are stored in Room like other chats, marked `isNearby`.
 * Nothing is sent to the NEMOTEX server.
 */
class NearbyChatRepository(
    private val transport: NearbyTransport,
    private val conversations: ConversationDao,
    private val messages: MessageDao,
    private val scope: CoroutineScope,
    private val identity: () -> String,
) {
    private val _state = MutableStateFlow(NearbyUiState())
    val state: StateFlow<NearbyUiState> = _state.asStateFlow()
    private val json = Json { ignoreUnknownKeys = true }
    private val names = mutableMapOf<String, String>()
    private var started = false

    fun start() {
        if (started) return
        started = true
        _state.update { it.copy(active = true, errorRes = null) }
        transport.start(identity()) { event ->
            scope.launch { onEvent(event) }
        }
    }

    fun stop() {
        if (!started) return
        started = false
        transport.stop()
        names.clear()
        _state.value = NearbyUiState()
    }

    fun connect(endpointId: String) {
        transport.connect(endpointId)
    }

    fun approvePairing(endpointId: String) {
        transport.accept(endpointId)
        _state.update { state ->
            state.copy(pairingRequests = state.pairingRequests.filterNot { it.endpointId == endpointId })
        }
    }

    fun rejectPairing(endpointId: String) {
        transport.reject(endpointId)
        _state.update { state ->
            state.copy(pairingRequests = state.pairingRequests.filterNot { it.endpointId == endpointId })
        }
    }

    fun consumeOpenedConversation() {
        _state.update { it.copy(openedConversationId = null) }
    }

    fun isNearbyConversationId(conversationId: String): Boolean =
        conversationId.startsWith(PREFIX)

    /** Sends a text message to the connected peer of this nearby chat. */
    fun sendMessage(conversationId: String, messageId: String, body: String, createdAt: Long) {
        send(conversationId, NearbyEnvelope("message", messageId, body, createdAt))
    }

    fun sendEdit(conversationId: String, messageId: String, body: String) {
        send(conversationId, NearbyEnvelope("edit", messageId, body))
    }

    fun sendDelete(conversationId: String, messageId: String) {
        send(conversationId, NearbyEnvelope("delete", messageId))
    }

    private fun send(conversationId: String, envelope: NearbyEnvelope) {
        val endpointId = conversationId.removePrefix(PREFIX)
        transport.send(endpointId, json.encodeToString(NearbyEnvelope.serializer(), envelope))
    }

    private suspend fun onEvent(event: NearbyEvent) {
        when (event) {
            is NearbyEvent.PeerFound -> {
                names[event.endpointId] = event.name
                _state.update { state ->
                    state.copy(
                        peers = state.peers.filterNot { it.endpointId == event.endpointId } +
                            NearbyPeer(event.endpointId, event.name),
                    )
                }
            }
            is NearbyEvent.PeerLost -> {
                names.remove(event.endpointId)
                _state.update { state ->
                    state.copy(peers = state.peers.filterNot { it.endpointId == event.endpointId })
                }
                is NearbyEvent.PairingRequested -> {
                    names[event.endpointId] = event.name
                    _state.update { state ->
                        state.copy(
                            pairingRequests = state.pairingRequests.filterNot { it.endpointId == event.endpointId } +
                                NearbyPeer(event.endpointId, event.name),
                        )
                    }
                }
                is NearbyEvent.PairingExpired -> {
                    names.remove(event.endpointId)
                    _state.update { state ->
                        state.copy(pairingRequests = state.pairingRequests.filterNot { it.endpointId == event.endpointId })
                    }
                }
            }
            is NearbyEvent.Connected -> {
                names[event.endpointId] = event.name
                val conversationId = openConversation(event.endpointId, event.name)
                _state.update { state ->
                    state.copy(
                        peers = state.peers.filterNot { it.endpointId == event.endpointId },
                        connected = state.connected.filterNot { it.endpointId == event.endpointId } +
                            NearbyPeer(event.endpointId, event.name),
                        errorRes = null,
                        openedConversationId = conversationId,
                    )
                }
            }
            is NearbyEvent.Disconnected -> {
                _state.update { state ->
                    state.copy(connected = state.connected.filterNot { it.endpointId == event.endpointId })
                }
            }
            is NearbyEvent.Message -> handleIncoming(event.endpointId, event.text)
            NearbyEvent.Failed -> {
                _state.update { it.copy(errorRes = R.string.error_nearby_failed) }
            }
        }
    }

    private fun newConversation(id: String, name: String, now: Long) = ConversationEntity(
        id = id,
        title = name,
        lastMessagePreview = null,
        lastMessageAt = now,
        isNearby = true,
    )

    private suspend fun openConversation(endpointId: String, name: String): String {
        val id = conversationId(endpointId)
        val existing = conversations.findById(id)
        conversations.upsert(
            existing?.copy(title = name) ?: newConversation(id, name, System.currentTimeMillis()),
        )
        return id
    }

    private suspend fun handleIncoming(endpointId: String, text: String) {
        val envelope = runCatching {
            json.decodeFromString(NearbyEnvelope.serializer(), text)
        }.getOrNull() ?: return
        val id = conversationId(endpointId)
        val name = names[endpointId] ?: endpointId
        when (envelope.type) {
            "message" -> {
                val messageId = envelope.messageId ?: return
                val body = envelope.body.orEmpty()
                val createdAt = envelope.createdAt.takeIf { it > 0 } ?: System.currentTimeMillis()
                messages.upsert(
                    MessageEntity(
                        id = messageId,
                        conversationId = id,
                        clientMessageId = messageId,
                        senderId = "nearby-$endpointId",
                        body = body,
                        status = MessageStatus.DELIVERED,
                        createdAt = createdAt,
                    ),
                )
                val existing = conversations.findById(id) ?: newConversation(id, name, createdAt)
                conversations.upsert(
                    existing.copy(
                        lastMessagePreview = body,
                        lastMessageAt = createdAt,
                        unreadCount = existing.unreadCount + 1,
                    ),
                )
            }
            "edit" -> {
                val messageId = envelope.messageId ?: return
                val existing = messages.findById(messageId) ?: return
                messages.upsert(existing.copy(body = envelope.body.orEmpty(), editedAt = System.currentTimeMillis()))
            }
            "delete" -> {
                val messageId = envelope.messageId ?: return
                val existing = messages.findById(messageId) ?: return
                messages.upsert(existing.copy(body = "", deletedAt = System.currentTimeMillis()))
            }
        }
    }

    companion object {
        const val PREFIX = "nearby-"

        fun conversationId(endpointId: String): String = "$PREFIX$endpointId"
    }
}
