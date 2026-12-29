package com.nemotex.app.data.realtime

import com.nemotex.app.data.auth.AuthState
import com.nemotex.app.data.auth.SessionProvider
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

private const val TEST_TOKEN = "test-access-token"

private class TestSessionProvider : SessionProvider {
    override val state: StateFlow<AuthState> = MutableStateFlow(AuthState.Loading)
    override suspend fun <T> withToken(block: suspend (String) -> T): T = block(TEST_TOKEN)
    override suspend fun freshToken(): String = TEST_TOKEN
    override fun currentUserId(): String? = null
}

/** Hands out a new token on each freshToken() call, like a refreshed session. */
private class RotatingSessionProvider : SessionProvider {
    override val state: StateFlow<AuthState> = MutableStateFlow(AuthState.Loading)
    var tokenCalls = 0
    override suspend fun <T> withToken(block: suspend (String) -> T): T = block(TEST_TOKEN)
    override suspend fun freshToken(): String {
        tokenCalls += 1
        return "token-$tokenCalls"
    }
    override fun currentUserId(): String? = null
}

class ChatSocketTest {
    private lateinit var server: MockWebServer
    private lateinit var scope: CoroutineScope

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After
    fun tearDown() {
        scope.cancel()
        runCatching { server.shutdown() }
    }

    private fun newSocket(
        initialDelayMs: Long = 5_000L,
        maxDelayMs: Long = 30_000L,
    ): OkHttpChatSocket = OkHttpChatSocket(
        url = server.url("/v1/ws").toString(),
        http = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build(),
        tokens = TestSessionProvider(),
        scope = scope,
        log = {},
        initialReconnectDelayMs = initialDelayMs,
        maxReconnectDelayMs = maxDelayMs,
    )

    private fun collectConnected(socket: ChatSocket): Channel<Unit> {
        val connected = Channel<Unit>(Channel.UNLIMITED)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            socket.events.collect { event ->
                if (event is ChatSocketEvent.Connected) connected.trySend(Unit)
            }
        }
        return connected
    }

    private fun webSocketResponse(
        onServerOpen: (WebSocket) -> Unit = {},
    ): MockResponse = MockResponse().withWebSocketUpgrade(
        object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                onServerOpen(webSocket)
            }
        },
    )

    @Test
    fun networkRestoredDuringBackoffReconnectsImmediately() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(webSocketResponse())
        val socket = newSocket(initialDelayMs = 5_000L, maxDelayMs = 30_000L)
        val connected = collectConnected(socket)
        socket.start()

        val first = server.takeRequest(3, TimeUnit.SECONDS)
        assertNotNull(first)
        assertEquals("Bearer $TEST_TOKEN", first!!.getHeader("Authorization"))
        // Let the failed handshake finish and the loop enter its backoff wait.
        delay(300)

        socket.onNetworkChanged(available = true, networkChanged = false)
        socket.onNetworkChanged(available = true, networkChanged = false)

        withTimeout(2_500) { connected.receive() }
        val second = server.takeRequest(2, TimeUnit.SECONDS)
        assertNotNull(second)
        assertEquals("Bearer $TEST_TOKEN", second!!.getHeader("Authorization"))
        // Repeated signals must not create extra connections.
        delay(200)
        assertEquals(2, server.requestCount)
        socket.stop()
    }

    @Test
    fun networkAvailableAfterServerCloseReconnectsImmediately() = runBlocking {
        server.enqueue(webSocketResponse { webSocket -> webSocket.close(1001, "gone") })
        server.enqueue(webSocketResponse())
        val socket = newSocket(initialDelayMs = 5_000L, maxDelayMs = 30_000L)
        val connected = collectConnected(socket)
        socket.start()

        withTimeout(2_500) { connected.receive() }
        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        // The server closed the socket; the client is now in a long backoff wait.
        delay(300)

        socket.onNetworkChanged(available = true, networkChanged = false)

        withTimeout(2_500) { connected.receive() }
        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        socket.stop()
    }

    @Test
    fun repeatedNetworkAvailableEventsDoNotOpenDuplicateSockets() = runBlocking {
        server.enqueue(webSocketResponse())
        val socket = newSocket()
        val connected = collectConnected(socket)
        socket.start()

        withTimeout(2_500) { connected.receive() }
        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))

        repeat(5) { socket.onNetworkChanged(available = true, networkChanged = false) }
        delay(300)

        assertEquals(1, server.requestCount)
        assertFalse(connected.tryReceive().isSuccess)
        socket.stop()
    }

    @Test
    fun networkSwitchReplacesConnectionAndKeepsAuthentication() = runBlocking {
        server.enqueue(webSocketResponse())
        server.enqueue(webSocketResponse())
        val socket = newSocket()
        val connected = collectConnected(socket)
        socket.start()

        withTimeout(2_500) { connected.receive() }
        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))

        socket.onNetworkChanged(available = true, networkChanged = true)

        withTimeout(2_500) { connected.receive() }
        val second = server.takeRequest(2, TimeUnit.SECONDS)
        assertNotNull(second)
        assertEquals("Bearer $TEST_TOKEN", second!!.getHeader("Authorization"))
        delay(200)
        assertEquals(2, server.requestCount)

        socket.stop()
        delay(300)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun stopStopsReconnectLoopAndCancelsPendingBackoff() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500))
        val socket = newSocket(initialDelayMs = 200L, maxDelayMs = 400L)
        val connected = collectConnected(socket)
        socket.start()

        assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
        delay(100)
        socket.stop()
        delay(700)

        assertEquals(1, server.requestCount)
        assertFalse(connected.tryReceive().isSuccess)
    }

    @Test
    fun stopDuringActiveHandshakeDoesNotConnectOrReconnect() = runBlocking {
        server.enqueue(webSocketResponse().setHeadersDelay(600, TimeUnit.MILLISECONDS))
        server.enqueue(webSocketResponse())
        val socket = newSocket(initialDelayMs = 100L, maxDelayMs = 200L)
        val connected = collectConnected(socket)
        socket.start()

        assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
        socket.stop()

        // Wait past the delayed upgrade and several backoff windows.
        delay(1_200)
        assertFalse(connected.tryReceive().isSuccess)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun stopWhileConnectedClosesSocketAndBlocksNetworkReconnect() = runBlocking {
        val serverClosed = CountDownLatch(1)
        server.enqueue(
            MockResponse().withWebSocketUpgrade(
                object : WebSocketListener() {
                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        serverClosed.countDown()
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        serverClosed.countDown()
                    }
                },
            ),
        )
        val socket = newSocket(initialDelayMs = 100L, maxDelayMs = 200L)
        val connected = collectConnected(socket)
        socket.start()

        withTimeout(2_500) { connected.receive() }
        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))

        socket.stop()
        assertTrue("Server must see the close", serverClosed.await(3, TimeUnit.SECONDS))

        socket.onNetworkChanged(available = true, networkChanged = false)
        socket.onNetworkChanged(available = true, networkChanged = true)
        delay(400)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun reconnectUsesRefreshedAccessToken() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500))
        server.enqueue(webSocketResponse())
        val provider = RotatingSessionProvider()
        val socket = OkHttpChatSocket(
            url = server.url("/v1/ws").toString(),
            http = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build(),
            tokens = provider,
            scope = scope,
            log = {},
            initialReconnectDelayMs = 5_000L,
            maxReconnectDelayMs = 30_000L,
        )
        val connected = collectConnected(socket)
        socket.start()

        val first = server.takeRequest(3, TimeUnit.SECONDS)
        assertNotNull(first)
        assertEquals("Bearer token-1", first!!.getHeader("Authorization"))
        delay(300)

        socket.onNetworkChanged(available = true, networkChanged = false)
        withTimeout(2_500) { connected.receive() }
        val second = server.takeRequest(2, TimeUnit.SECONDS)
        assertNotNull(second)
        assertEquals("Bearer token-2", second!!.getHeader("Authorization"))
        assertTrue(provider.tokenCalls >= 2)
        socket.stop()
    }

    @Test
    fun rapidLossAndRestoreReconnectsImmediately() = runBlocking {
        server.enqueue(webSocketResponse())
        server.enqueue(webSocketResponse())
        val socket = newSocket(initialDelayMs = 5_000L, maxDelayMs = 30_000L)
        val connected = collectConnected(socket)
        socket.start()

        withTimeout(2_500) { connected.receive() }
        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))

        socket.onNetworkChanged(available = false, networkChanged = false)
        socket.onNetworkChanged(available = true, networkChanged = false)

        withTimeout(2_500) { connected.receive() }
        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
        delay(200)
        assertEquals(2, server.requestCount)
        socket.stop()
    }

    @Test
    fun replacedSocketCannotDeliverStaleEvents() = runBlocking {
        val serverSockets = Channel<WebSocket>(2)
        repeat(2) {
            server.enqueue(webSocketResponse { ws -> serverSockets.trySend(ws) })
        }
        val socket = newSocket()
        val connected = collectConnected(socket)
        val messages = Channel<String>(Channel.UNLIMITED)
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            socket.events.collect { event ->
                if (event is ChatSocketEvent.MessageNew) messages.trySend(event.message.id)
            }
        }
        socket.start()

        withTimeout(2_500) { connected.receive() }
        val oldServerSocket = withTimeout(2_500) { serverSockets.receive() }
        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))

        socket.onNetworkChanged(available = true, networkChanged = true)
        withTimeout(2_500) { connected.receive() }
        val newServerSocket = withTimeout(2_500) { serverSockets.receive() }
        assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))

        // The old socket is stale: even if a frame is accepted for sending,
        // the client must ignore it after replacement.
        val staleFrame =
            """{"type":"message.new","conversationId":"conv-1","message":{"id":"stale","seq":1,"conversationId":"conv-1","senderId":"peer","clientMessageId":"c-stale","body":"Stale","createdAt":"2026-12-22T09:30:00.000Z"}}"""
        val newFrame =
            """{"type":"message.new","conversationId":"conv-1","message":{"id":"fresh","seq":2,"conversationId":"conv-1","senderId":"peer","clientMessageId":"c-fresh","body":"Fresh","createdAt":"2026-12-22T09:30:00.000Z"}}"""
        runCatching { oldServerSocket.send(staleFrame) }
        newServerSocket.send(newFrame)

        val firstEvent = withTimeout(2_500) { messages.receive() }
        assertEquals("fresh", firstEvent)
        delay(250)
        assertFalse("Old socket must not deliver events", messages.tryReceive().isSuccess)
        assertEquals(2, server.requestCount)
        socket.stop()
    }

    @Test
    fun failedAttemptWaitsBackoffBeforeRetry() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500))
        val socket = newSocket(initialDelayMs = 1_000L, maxDelayMs = 2_000L)
        val connected = collectConnected(socket)
        socket.start()

        assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
        delay(400)

        // The 1-second backoff has not passed yet, so no retry has started.
        assertEquals(1, server.requestCount)
        socket.stop()
    }
}
