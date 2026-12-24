package com.nemotex.app.feature.auth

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
}
