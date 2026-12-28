package com.nemotex.app.data.realtime

import android.util.Log
import com.nemotex.app.data.auth.SessionProvider
import com.nemotex.app.data.remote.ApiConfiguration
import com.nemotex.app.data.remote.MessageDto
import com.nemotex.app.data.remote.PeerDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import kotlin.random.Random

sealed interface ChatSocketEvent {
    /** The socket is open and ready. Sent again after every reconnect. */
    data object Connected : ChatSocketEvent
    data class MessageNew(val conversationId: String, val message: MessageDto) : ChatSocketEvent
    data class MessageRead(
        val conversationId: String,
        val userId: String,
        val upToSeq: Int,
    ) : ChatSocketEvent
    /** Group details, members or roles changed. Refresh that conversation. */
    data class ConversationUpdated(val conversationId: String) : ChatSocketEvent
    /** A message was edited or deleted. */
    data class MessageUpdated(val conversationId: String, val message: MessageDto) : ChatSocketEvent

    /** Someone calls the signed-in user. */
    data class CallIncoming(
        val callId: String,
        val conversationId: String,
        val kind: String,
        val from: PeerDto,
        val sdpOffer: String,
    ) : ChatSocketEvent
    /** The callee accepted the call and sent an SDP answer. */
    data class CallAnswered(val callId: String, val sdpAnswer: String) : ChatSocketEvent
    /** The callee rejected the call. */
    data class CallDeclined(val callId: String) : ChatSocketEvent
    /** The call ended, or the caller canceled while it rang. */
    data class CallEnded(val callId: String) : ChatSocketEvent
    /** One ICE candidate from the peer. */
    data class CallIce(
        val callId: String,
        val candidate: String,
        val sdpMid: String?,
        val sdpMLineIndex: Int?,
        val restartId: String? = null,
        val generation: Long? = null,
    ) : ChatSocketEvent
    /** ICE restart offer from the peer. */
    data class CallIceRestart(
        val callId: String,
        val restartId: String,
        val generation: Long,
        val sdpOffer: String,
    ) : ChatSocketEvent
    /** ICE restart answer from the peer. */
    data class CallIceRestartAnswered(
        val callId: String,
        val restartId: String,
        val generation: Long,
        val sdpAnswer: String,
    ) : ChatSocketEvent
}

/** Parses JSON frames sent by the backend WebSocket at `/v1/ws`. */
object RealtimeEvents {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(text: String): ChatSocketEvent? {
        val root = try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: return null
        val type = root["type"]?.jsonPrimitive?.content ?: return null
        return try {
            when (type) {
                "message.new" -> {
                    val conversationId = root["conversationId"]?.jsonPrimitive?.content
                        ?: return null
                    val message = root["message"] ?: return null
                    ChatSocketEvent.MessageNew(
                        conversationId = conversationId,
                        message = json.decodeFromJsonElement(MessageDto.serializer(), message),
                    )
                }
                "message.read" -> ChatSocketEvent.MessageRead(
                    conversationId = root["conversationId"]?.jsonPrimitive?.content ?: return null,
                    userId = root["userId"]?.jsonPrimitive?.content ?: return null,
                    upToSeq = root["upToSeq"]?.jsonPrimitive?.content?.toIntOrNull() ?: return null,
                )
                "conversation.updated" -> {
                    val conversationId = root["conversationId"]?.jsonPrimitive?.content
                        ?: return null
                    ChatSocketEvent.ConversationUpdated(conversationId)
                }
                "message.updated" -> {
                    val conversationId = root["conversationId"]?.jsonPrimitive?.content
                        ?: return null
                    val message = root["message"] ?: return null
                    ChatSocketEvent.MessageUpdated(
                        conversationId = conversationId,
                        message = json.decodeFromJsonElement(MessageDto.serializer(), message),
                    )
                }
                "call.incoming" -> {
                    val from = root["from"] ?: return null
                    ChatSocketEvent.CallIncoming(
                        callId = root["callId"]?.jsonPrimitive?.content ?: return null,
                        conversationId = root["conversationId"]?.jsonPrimitive?.content ?: return null,
                        kind = root["kind"]?.jsonPrimitive?.content ?: return null,
                        from = json.decodeFromJsonElement(PeerDto.serializer(), from),
                        sdpOffer = root["sdpOffer"]?.jsonPrimitive?.content ?: return null,
                    )
                }
                "call.answered" -> ChatSocketEvent.CallAnswered(
                    callId = root["callId"]?.jsonPrimitive?.content ?: return null,
                    sdpAnswer = root["sdpAnswer"]?.jsonPrimitive?.content ?: return null,
                )
                "call.declined" -> ChatSocketEvent.CallDeclined(
                    callId = root["callId"]?.jsonPrimitive?.content ?: return null,
                )
                "call.ended" -> ChatSocketEvent.CallEnded(
                    callId = root["callId"]?.jsonPrimitive?.content ?: return null,
                )
                "call.ice" -> ChatSocketEvent.CallIce(
                    callId = root["callId"]?.jsonPrimitive?.content ?: return null,
                    candidate = root["candidate"]?.jsonPrimitive?.content ?: return null,
                    sdpMid = root["sdpMid"]?.jsonPrimitive?.contentOrNull,
                    sdpMLineIndex = root["sdpMLineIndex"]?.jsonPrimitive?.content?.toIntOrNull(),
                    restartId = root["restartId"]?.jsonPrimitive?.contentOrNull,
                    generation = root["generation"]?.jsonPrimitive?.content?.toLongOrNull(),
                )
                "call.ice_restart" -> ChatSocketEvent.CallIceRestart(
                    callId = root["callId"]?.jsonPrimitive?.content ?: return null,
                    restartId = root["restartId"]?.jsonPrimitive?.content ?: return null,
                    generation = root["generation"]?.jsonPrimitive?.content?.toLongOrNull() ?: return null,
                    sdpOffer = root["sdpOffer"]?.jsonPrimitive?.content ?: return null,
                )
                "call.ice_restart_answered" -> ChatSocketEvent.CallIceRestartAnswered(
                    callId = root["callId"]?.jsonPrimitive?.content ?: return null,
                    restartId = root["restartId"]?.jsonPrimitive?.content ?: return null,
                    generation = root["generation"]?.jsonPrimitive?.content?.toLongOrNull() ?: return null,
                    sdpAnswer = root["sdpAnswer"]?.jsonPrimitive?.content ?: return null,
                )
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }
}

interface ChatSocket {
    val events: SharedFlow<ChatSocketEvent>
    fun start()
    fun stop()
}

/**
 * OkHttp WebSocket client. It connects with the current access token, emits
 * server events, and reconnects with a short delay after a drop.
 */
class OkHttpChatSocket(
    private val url: String,
    private val http: OkHttpClient,
    private val tokens: SessionProvider,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = { message -> Log.w("NEMOTEX-NET", message) },
) : ChatSocket {
    private val _events = MutableSharedFlow<ChatSocketEvent>(extraBufferCapacity = 64)
    override val events: SharedFlow<ChatSocketEvent> = _events.asSharedFlow()
    private var job: Job? = null
    private var socket: WebSocket? = null
    @Volatile
    private var stopped = true
    private var reconnectAttempt = 0

    override fun start() {
        if (job?.isActive == true) return
        stopped = false
        job = scope.launch { loop() }
    }

    override fun stop() {
        stopped = true
        reconnectAttempt = 0
        socket?.close(1000, "bye")
        socket = null
        job?.cancel()
        job = null
    }

    private suspend fun loop() {
        while (!stopped && currentCoroutineContext().isActive) {
            val token = tokens.freshToken()
            if (token == null) {
                delay(nextReconnectDelay())
                continue
            }
            val closed = CompletableDeferred<Unit>()
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .build()
            val ws = http.newWebSocket(
                request,
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        reconnectAttempt = 0
                        _events.tryEmit(ChatSocketEvent.Connected)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        RealtimeEvents.parse(text)?.let { _events.tryEmit(it) }
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(code, reason)
                        closed.complete(Unit)
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        closed.complete(Unit)
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        val reason = t.message.orEmpty()
                            .replace('\n', ' ')
                            .replace('\r', ' ')
                            .take(200)
                        log(
                            "WebSocket error: endpoint=${ApiConfiguration.safeEndpoint(url)} " +
                                "error=${t.javaClass.simpleName} message=$reason",
                        )
                        closed.complete(Unit)
                    }
                },
            )
            socket = ws
            closed.await()
            socket = null
            if (!stopped) {
                delay(nextReconnectDelay())
            }
        }
    }

    private suspend fun nextReconnectDelay(): Long {
        val exponential = (INITIAL_RECONNECT_DELAY_MS * (1L shl reconnectAttempt.coerceAtMost(5)))
            .coerceAtMost(MAX_RECONNECT_DELAY_MS)
        reconnectAttempt = (reconnectAttempt + 1).coerceAtMost(6)
        val jitter = Random.nextLong(0L, (exponential / 2).coerceAtLeast(1L))
        return exponential + jitter
    }

    private companion object {
        const val INITIAL_RECONNECT_DELAY_MS = 1_000L
        const val MAX_RECONNECT_DELAY_MS = 30_000L
    }
}
