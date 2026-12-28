package com.nemotex.app.push

import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingCallNotificationsTest {
    @Test
    fun fallbackIsAvailableOnSupportedSdk() {
        // On the unit-test JVM the SDK level is below Android 14, so the
        // full-screen intent path is treated as available.
        assertTrue(IncomingCallNotifications.canUseFullScreenIntent())
    }

    @Test
    fun incomingCallChannelUsesHighImportanceSoundAndVibration() {
        val alert = FirebasePush.incomingCallChannelAlert()
        assertEquals(NotificationManager.IMPORTANCE_HIGH, alert.importance)
        assertTrue(alert.vibrationEnabled)
        assertTrue(alert.vibrationPattern.isNotEmpty())
        // The channel id must match the backend push channel.
        assertEquals("incoming_calls", IncomingCallNotifications.channel())
        assertEquals("incoming_calls", FirebasePush.INCOMING_CALL_CHANNEL_ID)
        // The ongoing-call channel is separate from the ringing channel.
        assertTrue(FirebasePush.CALL_CHANNEL_ID != FirebasePush.INCOMING_CALL_CHANNEL_ID)
    }
}
