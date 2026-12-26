package com.nemotex.app.data.remote

import com.nemotex.app.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiConfigurationTest {
    @Test
    fun normalizeBaseUrlTrimsSpacesQuotesAndTrailingSlashes() {
        assertEquals("https://api.example.com/v1/", ApiConfiguration.normalizeBaseUrl(" https://api.example.com/v1 "))
        assertEquals("https://api.example.com/v1/", ApiConfiguration.normalizeBaseUrl("\"https://api.example.com/v1/\""))
        assertEquals("https://api.example.com/v1/", ApiConfiguration.normalizeBaseUrl("https://api.example.com/v1///"))
    }

    @Test
    fun emulatorHostsAreDetected() {
        assertTrue(ApiConfiguration.isEmulatorOnly("http://10.0.2.2:3000/v1/"))
        assertTrue(ApiConfiguration.isEmulatorOnly("http://localhost:3000/v1/"))
        assertTrue(ApiConfiguration.isEmulatorOnly("http://127.0.0.1:3000/v1/"))
        assertFalse(ApiConfiguration.isEmulatorOnly("https://nemotex1-2.onrender.com/v1/"))
        assertFalse(ApiConfiguration.isEmulatorOnly("http://192.168.1.20:3000/v1/"))
    }

    @Test
    fun deviceConfigurationRequiresHttpsAndNonEmulatorHost() {
        assertNull(ApiConfiguration.deviceProblem("https://nemotex1-2.onrender.com/v1/"))
        assertNotNull(ApiConfiguration.deviceProblem("http://10.0.2.2:3000/v1/"))
        assertNotNull(ApiConfiguration.deviceProblem("http://192.168.1.20:3000/v1/"))
        assertNotNull(ApiConfiguration.deviceProblem("https://localhost/v1/"))
        assertNotNull(ApiConfiguration.deviceProblem(" "))
    }

    @Test
    fun safeEndpointHidesQueriesAndCredentials() {
        assertEquals(
            "https://nemotex1-2.onrender.com/v1/health",
            ApiConfiguration.safeEndpoint("https://user:password@nemotex1-2.onrender.com/v1/", "health"),
        )
        assertEquals(
            "https://nemotex1-2.onrender.com/v1/users/search",
            ApiConfiguration.safeEndpoint(
                "https://nemotex1-2.onrender.com/v1",
                "users/search?q=hidden-query",
            ),
        )
        assertEquals(
            "http://127.0.0.1:8080/v1/auth/login",
            ApiConfiguration.safeEndpoint("http://127.0.0.1:8080/v1/", "/auth/login"),
        )
    }

    @Test
    fun buildConfigApiBaseUrlIsNormalizedAndNotInsecureRemote() {
        val url = BuildConfig.API_BASE_URL
        assertTrue(url.endsWith("/"))
        assertTrue(
            "Remote API URL must use HTTPS: $url",
            url.startsWith("https://") || ApiConfiguration.isEmulatorOnly(url),
        )
    }
}
