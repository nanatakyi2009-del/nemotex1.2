package com.nemotex.app.data.remote

import kotlinx.serialization.builtins.ListSerializer

/** Safety endpoints from docs/api/openapi.yaml: reports, appeals and SOS. */
interface SafetyApi {
    suspend fun report(accessToken: String, request: CreateReportRequest): ReportDto
    suspend fun myReports(accessToken: String): List<ReportDto>
    suspend fun createAppeal(accessToken: String, request: CreateAppealRequest): AppealDto
    suspend fun myAppeals(accessToken: String): List<AppealDto>
    suspend fun emergencyContacts(accessToken: String): List<EmergencyContactDto>
    suspend fun addEmergencyContact(
        accessToken: String,
        request: AddEmergencyContactRequest,
    ): EmergencyContactDto
    suspend fun removeEmergencyContact(accessToken: String, contactId: String)
    suspend fun triggerSos(accessToken: String, request: SosTriggerRequest): SosResultDto
}

class HttpSafetyApi(private val client: ApiClient) : SafetyApi {
    private val json get() = client.json

    override suspend fun report(accessToken: String, request: CreateReportRequest): ReportDto {
        val body = json.encodeToString(CreateReportRequest.serializer(), request)
        val response = client.post("reports", token = accessToken, body = body)
        return json.decodeFromString(ReportDto.serializer(), response)
    }

    override suspend fun myReports(accessToken: String): List<ReportDto> {
        val response = client.get("reports/me", token = accessToken)
        return json.decodeFromString(ListSerializer(ReportDto.serializer()), response)
    }

    override suspend fun createAppeal(accessToken: String, request: CreateAppealRequest): AppealDto {
        val body = json.encodeToString(CreateAppealRequest.serializer(), request)
        val response = client.post("appeals", token = accessToken, body = body)
        return json.decodeFromString(AppealDto.serializer(), response)
    }

    override suspend fun myAppeals(accessToken: String): List<AppealDto> {
        val response = client.get("appeals/me", token = accessToken)
        return json.decodeFromString(ListSerializer(AppealDto.serializer()), response)
    }

    override suspend fun emergencyContacts(accessToken: String): List<EmergencyContactDto> {
        val response = client.get("sos/contacts", token = accessToken)
        return json.decodeFromString(ListSerializer(EmergencyContactDto.serializer()), response)
    }

    override suspend fun addEmergencyContact(
        accessToken: String,
        request: AddEmergencyContactRequest,
    ): EmergencyContactDto {
        val body = json.encodeToString(AddEmergencyContactRequest.serializer(), request)
        val response = client.post("sos/contacts", token = accessToken, body = body)
        return json.decodeFromString(EmergencyContactDto.serializer(), response)
    }

    override suspend fun removeEmergencyContact(accessToken: String, contactId: String) {
        client.delete("sos/contacts/$contactId", token = accessToken)
    }

    override suspend fun triggerSos(accessToken: String, request: SosTriggerRequest): SosResultDto {
        val body = json.encodeToString(SosTriggerRequest.serializer(), request)
        val response = client.post("sos/trigger", token = accessToken, body = body)
        return json.decodeFromString(SosResultDto.serializer(), response)
    }
}
