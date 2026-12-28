package com.nemotex.app.push

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import com.nemotex.app.MainActivity
import com.nemotex.app.calls.IncomingCallActionReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IncomingCallNotificationActionTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Before
    fun grantNotificationPermission() {
        Shadows.shadowOf(context as Application)
            .grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test
    fun acceptActionUsesDirectActivityPendingIntentAndDeclineStaysABroadcast() {
        val callId = "call-accept-pending"
        IncomingCallNotifications.show(context, callId, "conv-1", "AUDIO", "Ada")

        val manager = context.getSystemService(NotificationManager::class.java)
        val notification = manager.activeNotifications
            .first { it.id == callId.hashCode() }
            .notification

        val accept = notification.actions.first { it.title.toString() == "Accept" }
        val acceptPending = Shadows.shadowOf(accept.actionIntent)
        assertTrue("Accept must be an Activity PendingIntent", acceptPending.isActivityIntent)
        val acceptIntent = acceptPending.savedIntent
        assertEquals(MainActivity::class.java.name, acceptIntent.component?.className)
        assertEquals(IncomingCallNotifications.ACTION_ACCEPT_CALL, acceptIntent.action)
        assertEquals(callId, acceptIntent.getStringExtra(IncomingCallNotifications.EXTRA_CALL_ID))
        assertTrue(acceptIntent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)

        val decline = notification.actions.first { it.title.toString() == "Decline" }
        val declinePending = Shadows.shadowOf(decline.actionIntent)
        assertTrue("Decline must stay a BroadcastReceiver action", declinePending.isBroadcastIntent)
        val declineIntent = declinePending.savedIntent
        assertEquals(IncomingCallActionReceiver::class.java.name, declineIntent.component?.className)
        assertEquals(IncomingCallActionReceiver.ACTION_DECLINE, declineIntent.action)
    }

    @Test
    fun acceptCallIdRequiresTheExplicitAcceptAction() {
        val accept = Intent(context, MainActivity::class.java).apply {
            action = IncomingCallNotifications.ACTION_ACCEPT_CALL
            putExtra(IncomingCallNotifications.EXTRA_CALL_ID, "call-1")
        }
        assertEquals("call-1", IncomingCallNotifications.acceptCallId(accept))

        val other = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            putExtra(IncomingCallNotifications.EXTRA_CALL_ID, "call-1")
        }
        assertNull(IncomingCallNotifications.acceptCallId(other))
        assertNull(IncomingCallNotifications.acceptCallId(null))

        val blank = Intent(context, MainActivity::class.java).apply {
            action = IncomingCallNotifications.ACTION_ACCEPT_CALL
            putExtra(IncomingCallNotifications.EXTRA_CALL_ID, "  ")
        }
        assertNull(IncomingCallNotifications.acceptCallId(blank))
    }
}
