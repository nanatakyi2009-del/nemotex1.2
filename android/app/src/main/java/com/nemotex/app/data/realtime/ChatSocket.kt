package com.nemotex.app.data.realtime

import android.util.Log
import com.nemotex.app.data.auth.SessionProvider
import com.nemotex.app.data.remote.ApiConfiguration
import com.nemotex.app.data.remote.MessageDto
import com.nemotex.app.data.remote.PeerDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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

    /**
     * Android network availability changed. [networkChanged] is true when
     * the default network switched, for example from Wi-Fi to mobile data.
     */
    fun onNetworkChanged(available: Boolean, networkChanged: Boolean = false) {}
}

/**
 * OkHttp WebSocket client. It connects with the current access token, emits
 * server events, and reconnects with a bounded, jittered delay after a drop.
 * Network availability events wake the reconnect wait immediately.
 */
class OkHttpChatSocket(
    private val url: String,
    private val http: OkHttpClient,
    private val tokens: SessionProvider,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = { message -> Log.w("NEMOTEX-NET", message) },
    private val initialReconnectDelayMs: Long = INITIAL_RECONNECT_DELAY_MS,
    private val maxReconnectDelayMs: Long = MAX_RECONNECT_DELAY_MS,
    private val parseEvent: (String) -> ChatSocketEvent? = RealtimeEvents::parse,
) : ChatSocket {
    private val _events = MutableSharedFlow<ChatSocketEvent>(extraBufferCapacity = 64)
    override val events: SharedFlow<ChatSocketEvent> = _events.asSharedFlow()
    private var job: Job? = null
    @Volatile
    private var socket: WebSocket? = null
    @Volatile
    private var connected = false
    @Volatile
    private var stopped = true
    @Volatile
    private var reconnectAttempt = 0
    /** Identity of the connection the loop currently owns. Stale callbacks fail this check. */
    @Volatile
    private var connectionToken: Any? = null
    private val reconnectSignal = Channel<Unit>(Channel.CONFLATED)

    @Synchronized
    override fun start() {
        if (job?.isActive == true) return
        stopped = false
        connected = false
        reconnectAttempt = 0
        connectionToken = null
        drainReconnectSignals()
        job = scope.launch { loop() }
    }

    @Synchronized
    override fun stop() {
        stopped = true
        connected = false
        reconnectAttempt = 0
        val current = socket
        socket = null
        connectionToken = null
        if (current != null) {
            // close() returns false while the handshake is still in progress.
            if (!current.close(1000, "bye")) current.cancel()
        }
        job?.cancel()
        job = null
        drainReconnectSignals()
    }

    @Synchronized
    override fun onNetworkChanged(available: Boolean, networkChanged: Boolean) {
        if (stopped) return
        if (!available) {
            // Drop the dead socket now instead of waiting for a ping timeout.
            val current = socket
            socket = null
            connectionToken = null
            connected = false
            current?.cancel()
            return
        }
        // Start the next attempt with the shortest delay.
        reconnectAttempt = 0
        val current = socket
        if (networkChanged) {
            socket = null
            connectionToken = null
            connected = false
            current?.cancel()
            reconnectSignal.trySend(Unit)
            return
        }
        when {
            current == null -> reconnectSignal.trySend(Unit)
            // The socket failed or is failing. Wake the wait as soon as it starts.
            !connected -> reconnectSignal.trySend(Unit)
        }
    }

    /** Access for deterministic callback tests. Production always uses loop's token. */
    internal fun currentConnectionToken(): Any? = connectionToken

    /** Connection callbacks share one ownership gate with stop and network changes. */
    internal fun createListener(connection: Any, closed: CompletableDeferred<Unit>): WebSocketListener =
        object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val accepted = synchronized(this@OkHttpChatSocket) {
                    if (stopped || connectionToken !== connection) {
                        false
                    } else {
                        socket = webSocket
                        connected = true
                        reconnectAttempt = 0
                        drainReconnectSignals()
                        _events.tryEmit(ChatSocketEvent.Connected)
                        true
                    }
                }
                if (!accepted) {
                    // A replaced connection can wake its loop. A stopped socket is ignored.
                    synchronized(this@OkHttpChatSocket) {
                        if (!stopped) closed.complete(Unit)
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val event = parseEvent(text) ?: return
                synchronized(this@OkHttpChatSocket) {
                    if (stopped || connectionToken !== connection) return
                    _events.tryEmit(event)
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                val accepted = synchronized(this@OkHttpChatSocket) {
                    if (stopped || connectionToken !== connection) {
                        false
                    } else {
                        connected = false
                        true
                    }
                }
                if (accepted) webSocket.close(code, reason)
                synchronized(this@OkHttpChatSocket) {
                    if (!stopped) closed.complete(Unit)
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                synchronized(this@OkHttpChatSocket) {
                    if (!stopped && connectionToken === connection) connected = false
                    if (!stopped) closed.complete(Unit)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val accepted = synchronized(this@OkHttpChatSocket) {
                    if (stopped || connectionToken !== connection) {
                        false
                    } else {
                        connected = false
                        true
                    }
                }
                if (accepted) {
                    val reason = t.message.orEmpty()
                        .replace('\n', ' ')
                        .replace('\r', ' ')
                        .take(200)
                    log(
                        "WebSocket error: endpoint=${ApiConfiguration.safeEndpoint(url)} " +
                            "error=${t.javaClass.simpleName} message=$reason",
                    )
                }
                synchronized(this@OkHttpChatSocket) {
                    if (!stopped) closed.complete(Unit)
                }
            }
        }

    private suspend fun loop() {
        while (!stopped && currentCoroutineContext().isActive) {
            val token = tokens.freshToken()
            if (token == null) {
                waitBeforeRetry()
                continue
            }
            val closed = CompletableDeferred<Unit>()
            val connection = Any()
            connectionToken = connection
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .build()
            val ws = http.newWebSocket(request, createListener(connection, closed))
            synchronized(this) {
                if (connectionToken === connection) {
                    socket = ws
                }
            }
            if (stopped || connectionToken !== connection) {
                // stop() or a network change replaced this connection.
                ws.cancel()
            }
            closed.await()
            synchronized(this) {
                if (connectionToken === connection) {
                    if (socket === ws) socket = null
                    connectionToken = null
                    connected = false
                }
            }
            if (!stopped) {
                waitBeforeRetry()
            }
        }
    }

    /** Waits for the backoff delay, or earlier when network availability returns. */
    private suspend fun waitBeforeRetry() {
        val waitMs = nextReconnectDelay()
        val signalled = withTimeoutOrNull(waitMs) {
            reconnectSignal.receive()
            true
        } ?: false
        if (signalled) {
            reconnectAttempt = 0
            drainReconnectSignals()
        }
    }

    private fun drainReconnectSignals() {
        while (reconnectSignal.tryReceive().isSuccess) {
            // Remove stale wake-up signals.
        }
    }

    private suspend fun nextReconnectDelay(): Long {
        val exponential = (initialReconnectDelayMs * (1L shl reconnectAttempt.coerceAtMost(5)))
            .coerceAtMost(maxReconnectDelayMs)
        reconnectAttempt = (reconnectAttempt + 1).coerceAtMost(6)
        val jitter = Random.nextLong(0L, (exponential / 2).coerceAtLeast(1L))
        return exponential + jitter
    }

    private companion object {
        const val INITIAL_RECONNECT_DELAY_MS = 1_000L
        const val MAX_RECONNECT_DELAY_MS = 30_000L
    }
}
