package com.nemotex.app.data.fallback

enum class DeliveryRoute {
    INTERNET,
    NEARBY,
    SMS,
    WEBRTC,
    CARRIER_CALL,
    CLOUD_AI,
    ON_DEVICE_AI,
    PUSH_NOTIFICATION,
    EMAIL,
}

enum class DeliveryState {
    QUEUED,
    RETRYING,
    AWAITING_USER_APPROVAL,
    SENDING,
    SENT,
    DELIVERED,
    FAILED,
    CANCELLED,
}

data class FallbackPolicy(
    val internetEnabled: Boolean = true,
    val nearbyEnabled: Boolean = false,
    val smsEnabled: Boolean = false,
    val requireSmsApproval: Boolean = true,
)
