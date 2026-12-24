package com.nemotex.app.data.safety

import androidx.annotation.StringRes
import com.nemotex.app.R
import com.nemotex.app.data.auth.SessionProvider
import com.nemotex.app.data.remote.AddEmergencyContactRequest
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.AppealDto
import com.nemotex.app.data.remote.CreateAppealRequest
import com.nemotex.app.data.remote.CreateReportRequest
import com.nemotex.app.data.remote.EmergencyContactDto
import com.nemotex.app.data.remote.ReportDto
import com.nemotex.app.data.remote.SafetyApi
import com.nemotex.app.data.remote.SosResultDto
import com.nemotex.app.data.remote.SosTriggerRequest

@StringRes
fun safetyErrorRes(error: ApiException): Int = when (error.statusCode) {
    401 -> R.string.error_session_expired
    429 -> R.string.error_too_many_attempts
    else -> R.string.error_generic
}

/** Client for reports, appeals and Emergency SOS. */
class SafetyRepository(
    private val api: SafetyApi,
    private val tokens: SessionProvider,
) {
    suspend fun reportMessage(
        messageId: String,
        conversationId: String?,
        reason: String,
        details: String?,
    ): ReportDto = tokens.withToken { token ->
        api.report(
            token,
            CreateReportRequest(
                reason = reason,
                messageId = messageId,
                conversationId = conversationId,
                details = details?.trim()?.ifEmpty { null },
            ),
        )
    }

    suspend fun reportUser(userId: String, reason: String, details: String?): ReportDto =
        tokens.withToken { token ->
            api.report(
                token,
                CreateReportRequest(
                    reason = reason,
                    reportedUserId = userId,
                    details = details?.trim()?.ifEmpty { null },
                ),
            )
        }

    suspend fun myReports(): List<ReportDto> =
        tokens.withToken { token -> api.myReports(token) }

    suspend fun submitAppeal(reportId: String, text: String): AppealDto =
        tokens.withToken { token ->
            api.createAppeal(token, CreateAppealRequest(reportId, text.trim()))
        }

    suspend fun myAppeals(): List<AppealDto> =
        tokens.withToken { token -> api.myAppeals(token) }

    suspend fun emergencyContacts(): List<EmergencyContactDto> =
        tokens.withToken { token -> api.emergencyContacts(token) }

    suspend fun addEmergencyContact(name: String, phone: String): EmergencyContactDto =
        tokens.withToken { token ->
            api.addEmergencyContact(
                token,
                AddEmergencyContactRequest(name.trim(), phone.trim()),
            )
        }

    suspend fun removeEmergencyContact(contactId: String) {
        tokens.withToken { token -> api.removeEmergencyContact(token, contactId) }
    }

    /** Sends the SOS alert SMS to all saved emergency contacts. */
    suspend fun triggerSos(message: String?, latitude: Double?, longitude: Double?): SosResultDto =
        tokens.withToken { token ->
            api.triggerSos(
                token,
                SosTriggerRequest(
                    message = message?.trim()?.ifEmpty { null },
                    latitude = latitude,
                    longitude = longitude,
                ),
            )
        }
}
