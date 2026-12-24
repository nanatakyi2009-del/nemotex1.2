package com.nemotex.app.data.safety

import com.nemotex.app.R
import com.nemotex.app.data.auth.AuthState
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private class FakeSafetyApi : SafetyApi {
    val reportRequests = mutableListOf<CreateReportRequest>()
    val appealRequests = mutableListOf<CreateAppealRequest>()
    val contactRequests = mutableListOf<AddEmergencyContactRequest>()
    val removedContacts = mutableListOf<String>()
    val sosRequests = mutableListOf<SosTriggerRequest>()
    var error: ApiException? = null
    var reports = emptyList<ReportDto>()
    var appeals = emptyList<AppealDto>()
    var contacts = emptyList<EmergencyContactDto>()
    var sosResult = SosResultDto(id = "sos-1", contactsNotified = 2, totalContacts = 2)

    private fun check(token: String) {
        assertEquals("access-token", token)
        error?.let { throw it }
    }

    override suspend fun report(accessToken: String, request: CreateReportRequest): ReportDto {
        check(accessToken)
        reportRequests += request
        return ReportDto(
            id = "report-1",
            reason = request.reason,
            status = "OPEN",
            createdAt = "2026-12-24T00:00:00.000Z",
        )
    }

    override suspend fun myReports(accessToken: String): List<ReportDto> {
        check(accessToken)
        return reports
    }

    override suspend fun createAppeal(accessToken: String, request: CreateAppealRequest): AppealDto {
        check(accessToken)
        appealRequests += request
        return AppealDto(
            id = "appeal-1",
            reportId = request.reportId,
            text = request.text,
            status = "OPEN",
            createdAt = "2026-12-24T00:00:00.000Z",
        )
    }

    override suspend fun myAppeals(accessToken: String): List<AppealDto> {
        check(accessToken)
        return appeals
    }

    override suspend fun emergencyContacts(accessToken: String): List<EmergencyContactDto> {
        check(accessToken)
        return contacts
    }

    override suspend fun addEmergencyContact(
        accessToken: String,
        request: AddEmergencyContactRequest,
    ): EmergencyContactDto {
        check(accessToken)
        contactRequests += request
        return EmergencyContactDto(id = "contact-1", name = request.name, phone = request.phone)
    }

    override suspend fun removeEmergencyContact(accessToken: String, contactId: String) {
        check(accessToken)
        removedContacts += contactId
    }

    override suspend fun triggerSos(accessToken: String, request: SosTriggerRequest): SosResultDto {
        check(accessToken)
        sosRequests += request
        return sosResult
    }
}

private class FakeSafetySession : SessionProvider {
    override val state: StateFlow<AuthState> = MutableStateFlow(AuthState.SignedOut)
    override suspend fun <T> withToken(block: suspend (String) -> T): T = block("access-token")
    override suspend fun freshToken(): String = "access-token"
    override fun currentUserId(): String? = null
}

class SafetyRepositoryTest {
    private val api = FakeSafetyApi()
    private val repository = SafetyRepository(api, FakeSafetySession())

    @Test
    fun reportMessageSendsTheMessageChatAndTrimmedDetails() = runTest {
        repository.reportMessage("msg-1", "conv-1", "HARASSMENT", "  mean words  ")
        val request = api.reportRequests.single()
        assertEquals("HARASSMENT", request.reason)
        assertEquals("msg-1", request.messageId)
        assertEquals("conv-1", request.conversationId)
        assertEquals("mean words", request.details)
        assertNull(request.reportedUserId)

        // Blank details are left out of the request.
        repository.reportMessage("msg-1", "conv-1", "SPAM", "   ")
        assertNull(api.reportRequests.last().details)
    }

    @Test
    fun reportUserSendsTheUserAndNoMessage() = runTest {
        repository.reportUser("user-2", "IMPERSONATION", "")
        val request = api.reportRequests.single()
        assertEquals("user-2", request.reportedUserId)
        assertNull(request.messageId)
        assertNull(request.conversationId)
        assertNull(request.details)
    }

    @Test
    fun reportsAndAppealsUseTheSignedInToken() = runTest {
        api.reports = listOf(
            ReportDto(id = "r1", reason = "SPAM", status = "RESOLVED", createdAt = "2026-12-24T00:00:00Z"),
        )
        api.appeals = listOf(
            AppealDto(id = "a1", reportId = "r1", text = "Please review", status = "OPEN", createdAt = "2026-12-24T00:00:00Z"),
        )

        assertEquals(1, repository.myReports().size)
        assertEquals(1, repository.myAppeals().size)
        repository.submitAppeal("r1", "  Please review this  ")
        assertEquals(CreateAppealRequest("r1", "Please review this"), api.appealRequests.single())
    }

    @Test
    fun emergencyContactsTrimValuesAndForwardTheTrigger() = runTest {
        api.contacts = listOf(EmergencyContactDto(id = "c1", name = "Mom", phone = "+15551230001"))
        assertEquals(1, repository.emergencyContacts().size)

        repository.addEmergencyContact("  Mom  ", " +15551230001 ")
        assertEquals(AddEmergencyContactRequest("Mom", "+15551230001"), api.contactRequests.single())
        repository.removeEmergencyContact("c1")
        assertEquals(listOf("c1"), api.removedContacts)

        val result = repository.triggerSos("  Need help  ", 51.5, -0.12)
        assertEquals(2, result.contactsNotified)
        assertEquals(SosTriggerRequest("Need help", 51.5, -0.12), api.sosRequests.single())

        // Blank message and missing location are sent as null.
        repository.triggerSos("   ", null, null)
        assertEquals(SosTriggerRequest(null, null, null), api.sosRequests.last())
    }

    @Test
    fun errorsMapToSafetyMessages() {
        assertEquals(R.string.error_session_expired, safetyErrorRes(ApiException(401, "expired")))
        assertEquals(R.string.error_too_many_attempts, safetyErrorRes(ApiException(429, "slow")))
        assertEquals(R.string.error_generic, safetyErrorRes(ApiException(409, "exists")))
        assertEquals(R.string.error_generic, safetyErrorRes(ApiException(400, "bad")))
    }
}
