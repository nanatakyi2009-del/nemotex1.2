package com.nemotex.app.data.remote

/** Push token registration endpoints from docs/api/openapi.yaml. */
interface PushApi {
    suspend fun register(accessToken: String, token: String)
    suspend fun unregister(accessToken: String, token: String)
}

class HttpPushApi(private val client: ApiClient) : PushApi {
    private val json get() = client.json

    override suspend fun register(accessToken: String, token: String) {
        val body = json.encodeToString(
            RegisterPushTokenRequest.serializer(),
            RegisterPushTokenRequest(token),
        )
        client.post("push/tokens", token = accessToken, body = body)
    }

    override suspend fun unregister(accessToken: String, token: String) {
        val body = json.encodeToString(
            UnregisterPushTokenRequest.serializer(),
            UnregisterPushTokenRequest(token),
        )
        client.delete("push/tokens", token = accessToken, body = body)
    }
}
