package com.nemotex.app.data.remote

/** Call signaling endpoints from docs/api/openapi.yaml. */
interface CallApi {
    suspend fun config(accessToken: String): CallConfigDto
    suspend fun get(accessToken: String, callId: String): CallDto
    suspend fun start(accessToken: String, request: StartCallRequest): CallDto
    suspend fun answer(accessToken: String, callId: String, request: AnswerCallRequest): CallDto
    suspend fun ice(accessToken: String, callId: String, request: CallIceRequest)
    suspend fun beginIceRestart(accessToken: String, callId: String): IceRestartBeginDto = throw NotImplementedError()
    suspend fun iceRestart(accessToken: String, callId: String, request: IceRestartOfferRequest): Unit = throw NotImplementedError()
    suspend fun iceRestartAnswer(accessToken: String, callId: String, request: IceRestartAnswerRequest): Unit = throw NotImplementedError()
    suspend fun decline(accessToken: String, callId: String)
    suspend fun end(accessToken: String, callId: String)
}

class HttpCallApi(private val client: ApiClient) : CallApi {
    private val json get() = client.json

    override suspend fun config(accessToken: String): CallConfigDto {
        val response = client.get("calls/config", token = accessToken)
        return json.decodeFromString(CallConfigDto.serializer(), response)
    }

    override suspend fun get(accessToken: String, callId: String): CallDto {
        val response = client.get("calls/$callId", token = accessToken)
        return json.decodeFromString(CallDto.serializer(), response)
    }

    override suspend fun start(accessToken: String, request: StartCallRequest): CallDto {
        val body = json.encodeToString(StartCallRequest.serializer(), request)
        val response = client.post("calls", token = accessToken, body = body)
        return json.decodeFromString(CallDto.serializer(), response)
    }

    override suspend fun answer(
        accessToken: String,
        callId: String,
        request: AnswerCallRequest,
    ): CallDto {
        val body = json.encodeToString(AnswerCallRequest.serializer(), request)
        val response = client.post("calls/$callId/answer", token = accessToken, body = body)
        return json.decodeFromString(CallDto.serializer(), response)
    }

    override suspend fun ice(accessToken: String, callId: String, request: CallIceRequest) {
        val body = json.encodeToString(CallIceRequest.serializer(), request)
        client.post("calls/$callId/ice", token = accessToken, body = body)
    }

    override suspend fun beginIceRestart(accessToken: String, callId: String): IceRestartBeginDto {
        val response = client.post("calls/$callId/ice-restart/begin", token = accessToken)
        return json.decodeFromString(IceRestartBeginDto.serializer(), response)
    }

    override suspend fun iceRestart(accessToken: String, callId: String, request: IceRestartOfferRequest) {
        val body = json.encodeToString(IceRestartOfferRequest.serializer(), request)
        client.post("calls/$callId/ice-restart", token = accessToken, body = body)
    }

    override suspend fun iceRestartAnswer(accessToken: String, callId: String, request: IceRestartAnswerRequest) {
        val body = json.encodeToString(IceRestartAnswerRequest.serializer(), request)
        client.post("calls/$callId/ice-restart/answer", token = accessToken, body = body)
    }

    override suspend fun decline(accessToken: String, callId: String) {
        client.post("calls/$callId/decline", token = accessToken)
    }

    override suspend fun end(accessToken: String, callId: String) {
        client.post("calls/$callId/end", token = accessToken)
    }
}
