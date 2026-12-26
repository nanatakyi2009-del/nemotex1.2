package com.nemotex.app.feature.auth

import com.nemotex.app.R
import com.nemotex.app.data.remote.ApiException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AuthValidationTest {
    @Test
    fun emailRules() {
        assertNull(AuthValidation.email("ada@example.com"))
        assertNull(AuthValidation.email("  ADA@Example.com "))
        assertEquals(FieldError.REQUIRED, AuthValidation.email("   "))
        assertEquals(FieldError.INVALID_EMAIL, AuthValidation.email("not-an-email"))
        assertEquals(FieldError.INVALID_EMAIL, AuthValidation.email("ada@example"))
        assertEquals(FieldError.INVALID_EMAIL, AuthValidation.email("a".repeat(250) + "@x.com"))
    }

    @Test
    fun phoneRules() {
        assertNull(AuthValidation.phone(""))
        assertNull(AuthValidation.phone("   "))
        assertNull(AuthValidation.phone("+15551234567"))
        assertNull(AuthValidation.phone(" +447911123456 "))
        assertEquals(FieldError.INVALID_PHONE, AuthValidation.phone("5551234567"))
        assertEquals(FieldError.INVALID_PHONE, AuthValidation.phone("+0123456789"))
        assertEquals(FieldError.INVALID_PHONE, AuthValidation.phone("+123"))
        assertEquals(FieldError.INVALID_PHONE, AuthValidation.phone("not-a-phone"))
    }

    @Test
    fun usernameRules() {
        assertNull(AuthValidation.username("ada_99"))
        assertNull(AuthValidation.username("ADA_LOVELACE"))
        assertEquals(FieldError.REQUIRED, AuthValidation.username(""))
        assertEquals(FieldError.INVALID_USERNAME, AuthValidation.username("ab"))
        assertEquals(FieldError.INVALID_USERNAME, AuthValidation.username("ada-lovelace"))
        assertEquals(FieldError.INVALID_USERNAME, AuthValidation.username("ada lovelace"))
        assertEquals(FieldError.INVALID_USERNAME, AuthValidation.username("a".repeat(31)))
    }

    @Test
    fun passwordRules() {
        assertNull(AuthValidation.newPassword("correct-horse-9"))
        assertEquals(FieldError.REQUIRED, AuthValidation.newPassword(""))
        assertEquals(FieldError.PASSWORD_TOO_SHORT, AuthValidation.newPassword("short"))
        assertEquals(FieldError.PASSWORD_TOO_LONG, AuthValidation.newPassword("a".repeat(129)))
        assertNull(AuthValidation.loginPassword("x"))
        assertEquals(FieldError.REQUIRED, AuthValidation.loginPassword(""))
    }

    @Test
    fun displayNameRules() {
        assertNull(AuthValidation.displayName("Ada"))
        assertEquals(FieldError.DISPLAY_NAME_INVALID, AuthValidation.displayName("   "))
        assertEquals(FieldError.DISPLAY_NAME_INVALID, AuthValidation.displayName("a".repeat(51)))
    }

    @Test
    fun identifierRules() {
        assertNull(AuthValidation.identifier("ada@example.com"))
        assertNull(AuthValidation.identifier("ada_lovelace"))
        assertEquals(FieldError.IDENTIFIER_TOO_SHORT, AuthValidation.identifier("ab"))
        assertEquals(FieldError.IDENTIFIER_TOO_LONG, AuthValidation.identifier("a".repeat(255)))
    }

    @Test
    fun knownRegistrationErrorsShowSpecificMessages() {
        assertEquals(
            R.string.error_email_in_use,
            authErrorRes(ApiException(409, "That email is already in use")),
        )
        assertEquals(
            R.string.error_username_in_use,
            authErrorRes(ApiException(409, "That username is already taken")),
        )
        assertEquals(
            R.string.error_phone_in_use,
            authErrorRes(ApiException(409, "That phone number is already in use")),
        )
        assertEquals(
            R.string.error_already_registered,
            authErrorRes(ApiException(409, "Email, username or phone is already registered")),
        )
        assertEquals(R.string.error_invalid_details, authErrorRes(ApiException(400, "Bad Request")))
        assertEquals(R.string.error_invalid_credentials, authErrorRes(ApiException(401, "Unauthorized")))
        assertEquals(R.string.error_too_many_attempts, authErrorRes(ApiException(429, "Too many")))
        assertEquals(R.string.error_server, authErrorRes(ApiException(500, "Server error")))
        assertEquals(R.string.error_server, authErrorRes(ApiException(503, "Unavailable")))
        assertEquals(R.string.error_generic, authErrorRes(ApiException(418, "Unknown")))
    }
}
