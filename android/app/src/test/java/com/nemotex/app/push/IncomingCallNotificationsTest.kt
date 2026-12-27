package com.nemotex.app.push

import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingCallNotificationsTest {
    @Test
    fun fallbackIsAvailableOnSupportedSdk() {
        // On the unit-test JVM the SDK level is below Android 14, so the
        // full-screen intent path is treated as available.
        assertTrue(IncomingCallNotifications.canUseFullScreenIntent())
    }
}
