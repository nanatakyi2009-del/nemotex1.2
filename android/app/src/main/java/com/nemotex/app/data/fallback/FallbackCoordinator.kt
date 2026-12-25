package com.nemotex.app.data.fallback

data class FallbackDecision(
    val route: DeliveryRoute,
    val state: DeliveryState,
)

object FallbackCoordinator {
    fun nextRoute(
        policy: FallbackPolicy,
        internetFailed: Boolean,
        nearbyAvailable: Boolean,
        nearbyPairedAndTrusted: Boolean,
        smsApproved: Boolean,
    ): FallbackDecision {
        if (!internetFailed) {
            return FallbackDecision(DeliveryRoute.INTERNET, DeliveryState.RETRYING)
        }
        if (
            policy.nearbyEnabled &&
            nearbyAvailable &&
            nearbyPairedAndTrusted
        ) {
            return FallbackDecision(DeliveryRoute.NEARBY, DeliveryState.SENDING)
        }
        if (policy.smsEnabled) {
            if (smsApproved && !policy.requireSmsApproval) {
                return FallbackDecision(DeliveryRoute.SMS, DeliveryState.SENDING)
            }
            return FallbackDecision(
                DeliveryRoute.SMS,
                DeliveryState.AWAITING_USER_APPROVAL,
            )
        }
        return FallbackDecision(DeliveryRoute.INTERNET, DeliveryState.QUEUED)
    }

    fun internetRetryDelayMs(attempt: Int, jitterMillis: Long): Long {
        val exponent = attempt.coerceIn(0, 5)
        val exponential = 1_000L * (1L shl exponent)
        return exponential.coerceAtMost(30_000L) + jitterMillis.coerceIn(0L, 15_000L)
    }
}
