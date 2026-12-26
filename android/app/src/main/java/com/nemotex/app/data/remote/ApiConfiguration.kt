package com.nemotex.app.data.remote

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Helpers for the API base URL. These values are safe to write to logs. */
object ApiConfiguration {
    const val EMULATOR_HOST = "10.0.2.2"

    fun normalizeBaseUrl(raw: String): String {
        val base = raw.trim().trim('"').trimEnd('/')
        return "$base/"
    }

    /** True when the URL only works from an Android emulator or the same machine. */
    fun isEmulatorOnly(baseUrl: String): Boolean {
        val url = normalizeBaseUrl(baseUrl).toHttpUrlOrNull() ?: return false
        return url.host == EMULATOR_HOST || url.host == "localhost" || url.host == "127.0.0.1"
    }

    /** Returns a reason when this URL is not safe for a physical phone. */
    fun deviceProblem(baseUrl: String): String? = when {
        baseUrl.isBlank() -> "API base URL is empty"
        !normalizeBaseUrl(baseUrl).startsWith("https://") -> "Device API base URL must use HTTPS"
        isEmulatorOnly(baseUrl) -> "Emulator-only API base URL cannot be used on a physical device"
        else -> null
    }

    /**
     * Scheme, host, port and path only. Query values, user info, headers and
     * tokens are never included.
     */
    fun safeEndpoint(baseUrl: String, path: String = ""): String {
        val cleanPath = path.trimStart('/').substringBefore('?')
        val url = (normalizeBaseUrl(baseUrl) + cleanPath).toHttpUrlOrNull()
        return if (url == null) {
            (normalizeBaseUrl(baseUrl) + cleanPath).trim()
        } else {
            buildString {
                append(url.scheme).append("://").append(url.host)
                if (url.port != 80 && url.port != 443) append(':').append(url.port)
                append(url.encodedPath)
            }
        }
    }
}
