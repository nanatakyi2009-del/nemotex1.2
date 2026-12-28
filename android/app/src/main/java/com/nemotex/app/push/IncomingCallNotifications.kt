package com.nemotex.app.push

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.nemotex.app.MainActivity
import com.nemotex.app.R
import com.nemotex.app.calls.IncomingCallActionReceiver

object IncomingCallNotifications {
    const val EXTRA_CALL_ID = "incomingCallId"
    const val EXTRA_CONVERSATION_ID = "incomingConversationId"
    const val EXTRA_CALLER_NAME = "incomingCallerName"
    const val EXTRA_CALL_KIND = "incomingCallKind"
    const val ACTION_ACCEPT_CALL = "com.nemotex.app.action.ACCEPT_INCOMING_CALL"

    fun channel(): String = FirebasePush.INCOMING_CALL_CHANNEL_ID

    /** Returns the call id when the Activity intent is an incoming-call Accept action. */
    fun acceptCallId(intent: Intent?): String? {
        if (intent?.action != ACTION_ACCEPT_CALL) return null
        return intent.getStringExtra(EXTRA_CALL_ID)?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun canUseFullScreenIntent(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE

    fun canUseFullScreenIntent(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val manager = context.getSystemService(android.app.NotificationManager::class.java)
            manager?.canUseFullScreenIntent() == true
        } else {
            true
        }
    }

    fun show(
        context: Context,
        callId: String,
        conversationId: String?,
        kind: String,
        callerName: String,
    ) {
        if (!NotificationPermission.notificationsEnabled(context)) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        FirebasePush.createChannels(context)

        val fullScreenIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_CALL_ID, callId)
            putExtra(EXTRA_CONVERSATION_ID, conversationId)
            putExtra(EXTRA_CALLER_NAME, callerName)
            putExtra(EXTRA_CALL_KIND, kind)
        }
        val fullScreenPending = PendingIntent.getActivity(
            context,
            callId.hashCode(),
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        // Accept goes straight to MainActivity. A receiver must not start an
        // Activity, because Android 12+ blocks notification trampolines.
        val acceptIntent = Intent(context, MainActivity::class.java).apply {
            action = ACTION_ACCEPT_CALL
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_CALL_ID, callId)
        }
        val acceptPending = PendingIntent.getActivity(
            context,
            callId.hashCode() + 1,
            acceptIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val declineIntent = Intent(context, IncomingCallActionReceiver::class.java).apply {
            action = IncomingCallActionReceiver.ACTION_DECLINE
            putExtra(IncomingCallActionReceiver.EXTRA_CALL_ID, callId)
        }
        val declinePending = PendingIntent.getBroadcast(
            context,
            callId.hashCode() + 2,
            declineIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = callerName.ifBlank { "NEMOTEX" }
        val body = if (kind == "VIDEO") "Incoming video call" else "Incoming voice call"

        val builder = NotificationCompat.Builder(context, channel())
            .setSmallIcon(R.drawable.ic_stat_nemotex)
            .setContentTitle(title)
            .setContentText(body)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setAutoCancel(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(R.drawable.ic_stat_nemotex, "Accept", acceptPending)
            .addAction(R.drawable.ic_stat_nemotex, "Decline", declinePending)

        if (canUseFullScreenIntent(context)) {
            builder.setFullScreenIntent(fullScreenPending, true)
        } else {
            builder.setContentIntent(fullScreenPending)
        }

        // Ringtone and vibration come from the incoming_calls channel (see
        // FirebasePush.createChannels). Do not call setSound or setVibrate on
        // the builder: on Android 8+ they do not change an existing channel.
        runCatching {
            NotificationManagerCompat.from(context).notify(callId, callNotificationId(callId), builder.build())
        }
    }

    fun cancel(context: Context, callId: String) {
        runCatching {
            NotificationManagerCompat.from(context).cancel(callNotificationId(callId))
        }
    }

    private fun callNotificationId(callId: String): Int = callId.hashCode()
}
