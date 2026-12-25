package com.nemotex.app.data.fallback

import org.junit.Assert.assertEquals
import org.junit.Test

class FallbackCoordinatorTest {
    @Test
    fun internetSuccessNeverTriggersFallback() {
        val decision = FallbackCoordinator.nextRoute(
            policy = FallbackPolicy(nearbyEnabled = true, smsEnabled = true),
            internetFailed = false,
            nearbyAvailable = true,
            nearbyPairedAndTrusted = true,
            smsApproved = false,
        )
        assertEquals(DeliveryRoute.INTERNET, decision.route)
        assertEquals(DeliveryState.RETRYING, decision.state)
    }

    @Test
    fun nearbyRequiresEnabledReachableAndTrusted() {
        val denied = FallbackCoordinator.nextRoute(
            policy = FallbackPolicy(nearbyEnabled = true),
            internetFailed = true,
            nearbyAvailable = true,
            nearbyPairedAndTrusted = false,
            smsApproved = false,
        )
        assertEquals(DeliveryRoute.INTERNET, denied.route)
        assertEquals(DeliveryState.QUEUED, denied.state)

        val allowed = FallbackCoordinator.nextRoute(
            policy = FallbackPolicy(nearbyEnabled = true),
            internetFailed = true,
            nearbyAvailable = true,
            nearbyPairedAndTrusted = true,
            smsApproved = false,
        )
        assertEquals(DeliveryRoute.NEARBY, allowed.route)
        assertEquals(DeliveryState.SENDING, allowed.state)
    }

    @Test
    fun smsAlwaysWaitsForExplicitApproval() {
        val decision = FallbackCoordinator.nextRoute(
            policy = FallbackPolicy(smsEnabled = true),
            internetFailed = true,
            nearbyAvailable = false,
            nearbyPairedAndTrusted = false,
            smsApproved = false,
        )
        assertEquals(DeliveryRoute.SMS, decision.route)
        assertEquals(DeliveryState.AWAITING_USER_APPROVAL, decision.state)

        val approved = FallbackCoordinator.nextRoute(
            policy = FallbackPolicy(smsEnabled = true, requireSmsApproval = false),
            internetFailed = true,
            nearbyAvailable = false,
            nearbyPairedAndTrusted = false,
            smsApproved = true,
        )
        assertEquals(DeliveryState.SENDING, approved.state)
    }

    @Test
    fun retryBackoffIsBoundedAndIncludesJitter() {
        assertEquals(1_000L, FallbackCoordinator.internetRetryDelayMs(0, 0))
        assertEquals(2_000L, FallbackCoordinator.internetRetryDelayMs(1, 0))
        assertEquals(30_015L, FallbackCoordinator.internetRetryDelayMs(10, 15))
    }
}
