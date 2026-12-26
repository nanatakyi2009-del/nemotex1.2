package com.nemotex.app.data.remote

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import okhttp3.OkHttpClient
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import kotlin.concurrent.thread

private class OneShotHttpServer(
    private val status: Int,
    private val body: String,
) : AutoCloseable {
    private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
    val baseUrl: String = "http://127.0.0.1:${server.localPort}/v1/"

    @Volatile
    var requestLine: String? = null

    private val worker = thread(start = true, isDaemon = true) {
        try {
            server.accept().use { socket ->
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                requestLine = reader.readLine()
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }
                val bytes = body.toByteArray(Charsets.UTF_8)
                val reason = if (status == 200) "OK" else "Error"
                val headers = "HTTP/1.1 $status $reason\r\n" +
                    "Content-Type: application/json; charset=utf-8\r\n" +
                    "Content-Length: ${bytes.size}\r\n" +
                    "Connection: close\r\n\r\n"
                val output = socket.getOutputStream()
                output.write(headers.toByteArray(Charsets.US_ASCII))
                output.write(bytes)
                output.flush()
            }
        } catch (_: Exception) {
            // The test closes the server when it ends.
        }
    }

    override fun close() {
        server.close()
        worker.join(2_000)
    }
}

class ApiClientTest {
    @Test
    fun getUsesConfiguredBaseUrlForHealthEndpoint() = runBlocking {
        val body = """{"status":"ok","service":"nemotex-api"}"""
        OneShotHttpServer(status = 200, body = body).use { server ->
            val client = ApiClient(server.baseUrl.removeSuffix("/"), log = {})

            assertEquals(body, client.get("health"))
            assertEquals("GET /v1/health HTTP/1.1", server.requestLine)
        }
    }

    @Test
    fun httpErrorBecomesApiExceptionWithServerMessage() = runBlocking {
        val body = """{"message":"Invalid credentials","error":"Unauthorized","statusCode":401}"""
        OneShotHttpServer(status = 401, body = body).use { server ->
            val client = ApiClient(server.baseUrl, log = {})
            try {
                client.post("auth/login", body = """{"identifier":"a","password":"b"}""")
                fail("Expected ApiException")
            } catch (error: ApiException) {
                assertEquals(401, error.statusCode)
                assertEquals("Invalid credentials", error.message)
            }
            assertEquals("POST /v1/auth/login HTTP/1.1", server.requestLine)
        }
    }

    @Test
    fun httpErrorLogsStatusAndServerMessageWithoutSensitiveData() = runBlocking {
        val body = """{"message":["device.platform must be one of the following values: ANDROID, WEB, DESKTOP"],"error":"Bad Request","statusCode":400}"""
        val logs = mutableListOf<String>()
        OneShotHttpServer(status = 400, body = body).use { server ->
            val client = ApiClient(server.baseUrl, log = { message -> logs += message })
            try {
                client.post(
                    "auth/register",
                    body = """{"email":"ada@example.com","password":"correct-horse-9"}""",
                )
                fail("Expected ApiException")
            } catch (error: ApiException) {
                assertEquals(400, error.statusCode)
            }
        }

        val output = logs.single()
        assertTrue(output.contains("HTTP error"))
        assertTrue(output.contains("method=POST"))
        assertTrue(output.contains("status=400"))
        assertTrue(output.contains("device.platform"))
        assertFalse(output.contains("correct-horse-9"))
        assertFalse(output.contains("ada@example.com"))
    }

    @Test
    fun networkFailureLogsEndpointWithoutTokenPasswordOrQuery() = runBlocking {
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val logs = mutableListOf<String>()
        val client = ApiClient(
            baseUrl = "http://127.0.0.1:$port/v1/",
            log = { message -> logs += message },
        )

        try {
            client.get("users/search?q=hidden-query", token = "secret-token-123")
            fail("Expected IOException")
        } catch (_: IOException) {
            // Expected: nothing listens on this port.
        }

        val output = logs.joinToString("\n")
        assertTrue(output.contains("Network error"))
        assertTrue(output.contains("method=GET"))
        assertTrue(output.contains("endpoint=http://127.0.0.1:$port/v1/users/search"))
        assertTrue(output.contains("kind=connection_refused"))
        assertFalse(output.contains("secret-token-123"))
        assertFalse(output.contains("hidden-query"))
    }

    private fun failingClient(error: IOException, logs: MutableList<String>): ApiClient {
        val http = OkHttpClient.Builder()
            .addInterceptor { throw error }
            .build()
        return ApiClient(
            baseUrl = "https://nemotex1-2.onrender.com/v1/",
            http = http,
            log = { message -> logs += message },
        )
    }

    private val registerBody =
        """{"email":"ada@example.com","password":"secret-pass-9","device":{"name":"SM-A125F","platform":"ANDROID"}}"""

    @Test
    fun dnsFailureIsLoggedAsDnsWithoutSecrets() = runBlocking {
        val logs = mutableListOf<String>()
        val client = failingClient(UnknownHostException("Unable to resolve host nemotex1-2.onrender.com"), logs)

        try {
            client.post("auth/register", body = registerBody)
            fail("Expected UnknownHostException")
        } catch (_: UnknownHostException) {
            // Expected.
        }

        val output = logs.single()
        assertTrue(output.contains("kind=dns"))
        assertTrue(output.contains("method=POST"))
        assertTrue(output.contains("endpoint=https://nemotex1-2.onrender.com/v1/auth/register"))
        assertFalse(output.contains("secret-pass-9"))
        assertFalse(output.contains("ada@example.com"))
    }

    @Test
    fun sslFailureIsLoggedAsSslWithoutSecrets() = runBlocking {
        val logs = mutableListOf<String>()
        val client = failingClient(SSLHandshakeException("Trust anchor for certification path not found"), logs)

        try {
            client.post("auth/register", body = registerBody)
            fail("Expected SSLHandshakeException")
        } catch (_: SSLHandshakeException) {
            // Expected.
        }

        val output = logs.single()
        assertTrue(output.contains("kind=ssl"))
        assertTrue(output.contains("error=SSLHandshakeException"))
        assertFalse(output.contains("secret-pass-9"))
        assertFalse(output.contains("ada@example.com"))
    }

    @Test
    fun timeoutIsLoggedAsTimeoutWithoutSecrets() = runBlocking {
        val logs = mutableListOf<String>()
        val client = failingClient(SocketTimeoutException("timeout"), logs)

        try {
            client.post("auth/register", body = registerBody)
            fail("Expected SocketTimeoutException")
        } catch (_: SocketTimeoutException) {
            // Expected.
        }

        val output = logs.single()
        assertTrue(output.contains("kind=timeout"))
        assertTrue(output.contains("endpoint=https://nemotex1-2.onrender.com/v1/auth/register"))
        assertFalse(output.contains("secret-pass-9"))
        assertFalse(output.contains("ada@example.com"))
    }

    @Test
    fun defaultClientTimeoutCoversRenderColdStart() {
        val client = ApiClient.defaultClient()
        assertTrue(client.connectTimeoutMillis >= 15_000)
        assertTrue(client.readTimeoutMillis >= 60_000)
        assertTrue(client.writeTimeoutMillis >= 20_000)
        assertTrue(client.callTimeoutMillis >= client.readTimeoutMillis)
    }
}
