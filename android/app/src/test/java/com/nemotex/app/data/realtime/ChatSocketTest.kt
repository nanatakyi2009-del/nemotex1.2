package com.nemotex.app.data.realtime

import com.nemotex.app.data.auth.AuthState
import com.nemotex.app.data.auth.SessionProvider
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
