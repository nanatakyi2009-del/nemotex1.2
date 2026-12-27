package com.nemotex.app.data.remote

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * Error returned by the NEMOTEX API (or the network layer).
 * The API sends `{ statusCode, message, error }`.
 */
class ApiException(val statusCode: Int, message: String) : IOException(message)

/** Network failure groups for safe diagnostics. These names are safe to log. */
enum class NetworkFailureKind(val logValue: String) {
    DNS("dns"),
    SSL("ssl"),
    TIMEOUT("timeout"),
    CONNECTION_REFUSED("connection_refused"),
    OTHER("other"),
}

/** Maps a network exception to a group without reading any request data. */
internal fun classifyNetworkFailure(error: IOException): NetworkFailureKind = when {
    error is UnknownHostException -> NetworkFailureKind.DNS
    error is SSLException -> NetworkFailureKind.SSL
    error is SocketTimeoutException || error is InterruptedIOException -> NetworkFailureKind.TIMEOUT
    error is ConnectException -> NetworkFailureKind.CONNECTION_REFUSED
    else -> NetworkFailureKind.OTHER
}

/**
 * Small HTTP wrapper over OkHttp. Paths are relative to the `/v1` base URL.
 */
class ApiClient(
    baseUrl: String,
    private val http: OkHttpClient = defaultClient(),
    private val log: (String) -> Unit = { message -> Log.w(TAG, message) },
) {
    private val baseUrl = ApiConfiguration.normalizeBaseUrl(baseUrl)
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    suspend fun get(path: String, token: String? = null): String =
        execute("GET", path, token, null)

    suspend fun post(path: String, token: String? = null, body: String? = null): String =
        execute("POST", path, token, body)

    suspend fun patch(path: String, token: String? = null, body: String? = null): String =
        execute("PATCH", path, token, body)

    suspend fun delete(path: String, token: String? = null, body: String? = null): String =
        execute("DELETE", path, token, body)

    /** Uploads raw bytes as the request body. The server detects the file type. */
    suspend fun postBytes(path: String, token: String?, data: ByteArray): String =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder()
                .url(baseUrl + path.trimStart('/'))
                .header("Authorization", "Bearer $token")
                .post(data.toRequestBody(OCTET_STREAM))
            try {
                http.newCall(builder.build()).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val message = errorMessage(text, response.code)
                        logHttpError("POST", path, response.code, message, token != null)
                        throw ApiException(response.code, message)
                    }
                    text
                }
            } catch (error: ApiException) {
                throw error
            } catch (error: IOException) {
                logNetworkFailure("POST", path, error, token != null)
                throw error
            }
        }

    /** Downloads raw bytes from a route such as `media/:id`. */
    suspend fun getBytes(path: String, token: String): ByteArray =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder()
                .url(baseUrl + path.trimStart('/'))
                .header("Authorization", "Bearer $token")
                .get()
            try {
                http.newCall(builder.build()).execute().use { response ->
                    if (!response.isSuccessful) {
                        val text = response.body?.string().orEmpty()
                        val message = errorMessage(text, response.code)
                        logHttpError("GET", path, response.code, message, token != null)
                        throw ApiException(response.code, message)
                    }
                    response.body?.bytes() ?: ByteArray(0)
                }
            } catch (error: ApiException) {
                throw error
            } catch (error: IOException) {
                logNetworkFailure("GET", path, error, token != null)
                throw error
            }
        }

    /** Streams a download into a file instead of loading it all into memory. */
    suspend fun downloadToFile(path: String, token: String, destination: File, maxBytes: Long = 25L * 1024 * 1024): File =
        withContext(Dispatchers.IO) {
            val builder = Request.Builder()
                .url(baseUrl + path.trimStart('/'))
                .header("Authorization", "Bearer $token")
                .get()
            try {
                http.newCall(builder.build()).execute().use { response ->
                    if (!response.isSuccessful) {
                        val text = response.body?.string().orEmpty()
                        val message = errorMessage(text, response.code)
                        logHttpError("GET", path, response.code, message, token != null)
                        throw ApiException(response.code, message)
                    }
                    val body = response.body ?: throw IOException("Empty response body")
                    destination.parentFile?.mkdirs()
                    val part = File(destination.parentFile, destination.name + ".part")
                    try {
                        body.byteStream().use { input ->
                            FileOutputStream(part).use { output ->
                                val buffer = ByteArray(8192)
                                var total = 0L
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    total += read
                                    if (total > maxBytes) {
                                        throw ApiException(413, "File is too large")
                                    }
                                    output.write(buffer, 0, read)
                                }
                                output.flush()
                            }
                        }
                        if (part.exists()) {
                            if (destination.exists()) destination.delete()
                            if (!part.renameTo(destination)) {
                                part.copyTo(destination, overwrite = true)
                                part.delete()
                            }
                        }
                    } catch (error: Exception) {
                        part.delete()
                        destination.delete()
                        throw error
                    }
                    destination
                }
            } catch (error: ApiException) {
                throw error
            } catch (error: IOException) {
                logNetworkFailure("GET", path, error, token != null)
                throw error
            }
        }

    private suspend fun execute(
        method: String,
        path: String,
        token: String?,
        body: String?,
    ): String = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(baseUrl + path.trimStart('/'))
            .method(
                method,
                when {
                    body != null -> body.toRequestBody(JSON_MEDIA_TYPE)
                    method == "GET" -> null
                    // OkHttp requires a body for POST, PATCH and DELETE with a payload.
                    else -> ByteArray(0).toRequestBody(JSON_MEDIA_TYPE)
                },
            )
        if (token != null) {
            builder.header("Authorization", "Bearer $token")
        }
        try {
            http.newCall(builder.build()).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val message = errorMessage(text, response.code)
                    logHttpError(method, path, response.code, message, token != null)
                    throw ApiException(response.code, message)
                }
                text
            }
        } catch (error: ApiException) {
            throw error
        } catch (error: IOException) {
            logNetworkFailure(method, path, error, token != null)
            throw error
        }
    }

    /** Logs the status and server message of a failed request. Never logs bodies of successes. */
    private fun logHttpError(
        method: String,
        path: String,
        status: Int,
        message: String,
        authenticated: Boolean,
    ) {
        val endpoint = ApiConfiguration.safeEndpoint(baseUrl, path)
        val safeMessage = message.replace('\n', ' ').replace('\r', ' ').take(300)
        log(
            "HTTP error: method=${method.uppercase()} endpoint=$endpoint status=$status " +
                "authenticated=$authenticated message=$safeMessage",
        )
    }

    private fun logNetworkFailure(method: String, path: String, error: IOException, authenticated: Boolean) {
        val endpoint = ApiConfiguration.safeEndpoint(baseUrl, path)
        val kind = classifyNetworkFailure(error)
        val reason = error.message.orEmpty().replace('\n', ' ').replace('\r', ' ').take(200)
        log(
            "Network error: method=${method.uppercase()} endpoint=$endpoint " +
                "authenticated=$authenticated kind=${kind.logValue} " +
                "error=${error.javaClass.simpleName} message=$reason",
        )
    }

    private fun errorMessage(text: String, code: Int): String {
        if (text.isBlank()) return "Request failed ($code)"
        return try {
            val root = json.parseToJsonElement(text) as? JsonObject
            when (val message = root?.get("message")) {
                is JsonPrimitive -> message.content
                is JsonArray -> message.mapNotNull { (it as? JsonPrimitive)?.content }.joinToString("; ")
                else -> "Request failed ($code)"
            }
        } catch (_: Exception) {
            "Request failed ($code)"
        }
    }

    companion object {
        private const val TAG = "NEMOTEX-NET"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val OCTET_STREAM = "application/octet-stream".toMediaType()

        // Render Free web services sleep after 15 minutes of no traffic and
        // need about one minute to wake. The read timeout must cover that wake.
        internal const val CONNECT_TIMEOUT_SECONDS = 20L
        internal const val READ_TIMEOUT_SECONDS = 90L
        internal const val WRITE_TIMEOUT_SECONDS = 30L
        internal const val CALL_TIMEOUT_SECONDS = 120L

        internal fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }
}
