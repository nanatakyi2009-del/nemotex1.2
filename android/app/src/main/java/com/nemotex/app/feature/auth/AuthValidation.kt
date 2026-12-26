package com.nemotex.app.feature.auth

import androidx.annotation.StringRes
import com.nemotex.app.R
import com.nemotex.app.data.remote.ApiException

enum class FieldError {
    REQUIRED,
    INVALID_EMAIL,
    INVALID_PHONE,
    INVALID_USERNAME,
    PASSWORD_TOO_SHORT,
    PASSWORD_TOO_LONG,
    DISPLAY_NAME_INVALID,
    IDENTIFIER_TOO_SHORT,
    IDENTIFIER_TOO_LONG,
}

/** Local form checks. Rules match the backend DTO validation. */
object AuthValidation {
    private val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
    private val PHONE = Regex("^\\+[1-9]\\d{7,14}$")
    private val USERNAME = Regex("^[a-z0-9_]{3,30}$")

    fun email(value: String): FieldError? {
        val v = value.trim().lowercase()
        return when {
            v.isEmpty() -> FieldError.REQUIRED
            v.length > 254 || !EMAIL.matches(v) -> FieldError.INVALID_EMAIL
            else -> null
        }
    }

    /** Phone is optional: a blank value is valid and means no phone number. */
    fun phone(value: String): FieldError? {
        val v = value.trim()
        return when {
            v.isEmpty() -> null
            !PHONE.matches(v) -> FieldError.INVALID_PHONE
            else -> null
        }
    }

    fun username(value: String): FieldError? {
        val v = value.trim().lowercase()
        return when {
            v.isEmpty() -> FieldError.REQUIRED
            !USERNAME.matches(v) -> FieldError.INVALID_USERNAME
            else -> null
        }
    }

    fun newPassword(value: String): FieldError? = when {
        value.isEmpty() -> FieldError.REQUIRED
        value.length < 8 -> FieldError.PASSWORD_TOO_SHORT
        value.length > 128 -> FieldError.PASSWORD_TOO_LONG
        else -> null
    }

    fun loginPassword(value: String): FieldError? = when {
        value.isEmpty() -> FieldError.REQUIRED
        value.length > 128 -> FieldError.PASSWORD_TOO_LONG
        else -> null
    }

    fun displayName(value: String): FieldError? {
        val v = value.trim()
        return when {
            v.isEmpty() || v.length > 50 -> FieldError.DISPLAY_NAME_INVALID
            else -> null
        }
    }

    fun identifier(value: String): FieldError? {
        val v = value.trim()
        return when {
            v.length < 3 -> FieldError.IDENTIFIER_TOO_SHORT
            v.length > 254 -> FieldError.IDENTIFIER_TOO_LONG
            else -> null
        }
    }
}

@StringRes
fun fieldErrorRes(error: FieldError): Int = when (error) {
    FieldError.REQUIRED -> R.string.error_required
    FieldError.INVALID_EMAIL -> R.string.error_invalid_email
    FieldError.INVALID_PHONE -> R.string.error_invalid_phone
    FieldError.INVALID_USERNAME -> R.string.error_invalid_username
    FieldError.PASSWORD_TOO_SHORT -> R.string.error_password_too_short
    FieldError.PASSWORD_TOO_LONG -> R.string.error_password_too_long
    FieldError.DISPLAY_NAME_INVALID -> R.string.error_display_name
    FieldError.IDENTIFIER_TOO_SHORT -> R.string.error_identifier_short
    FieldError.IDENTIFIER_TOO_LONG -> R.string.error_identifier_too_long
}

@StringRes
fun authErrorRes(error: ApiException): Int = when (error.statusCode) {
    400 -> R.string.error_invalid_details
    401 -> R.string.error_invalid_credentials
    409 -> conflictErrorRes(error.message.orEmpty())
    429 -> R.string.error_too_many_attempts
    in 500..599 -> R.string.error_server
    else -> R.string.error_generic
}

@StringRes
internal fun conflictErrorRes(serverMessage: String): Int {
    val text = serverMessage.lowercase()
    return when {
        "email" in text && "username" in text -> R.string.error_already_registered
        "email" in text -> R.string.error_email_in_use
        "username" in text -> R.string.error_username_in_use
        "phone" in text -> R.string.error_phone_in_use
        else -> R.string.error_already_registered
    }
}
