package com.nemotex.app.push

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.nemotex.app.BuildConfig
import com.nemotex.app.MainActivity
import com.nemotex.app.R
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Firebase Cloud Messaging setup. Push is active only when the build has
 * Firebase app values (see the `nemotexFcm*` Gradle properties). Without
 * them the app still works; it just does not register a push token.
 */
object FirebasePush {
    const val MESSAGE_CHANNEL_ID = "messages"
    const val CALL_CHANNEL_ID = "calls"
    const val INCOMING_CALL_CHANNEL_ID = "incoming_calls"

    fun isConfigured(): Boolean =
        BuildConfig.FCM_PROJECT_ID.isNotEmpty() &&
            BuildConfig.FCM_APP_ID.isNotEmpty() &&
            BuildConfig.FCM_API_KEY.isNotEmpty() &&
            BuildConfig.FCM_SENDER_ID.isNotEmpty()

    fun init(context: Context) {
        // Create the channels even when push is off, so Android settings stay stable.
        createChannels(context)
        if (!isConfigured()) return
        if (FirebaseApp.getApps(context).isEmpty()) {
            val options = FirebaseOptions.Builder()
                .setProjectId(BuildConfig.FCM_PROJECT_ID)
                .setApplicationId(BuildConfig.FCM_APP_ID)
                .setApiKey(BuildConfig.FCM_API_KEY)
                .setGcmSenderId(BuildConfig.FCM_SENDER_ID)
                .build()
            FirebaseApp.initializeApp(context, options)
        }
    }

    /** Creates message and call channels. Existing channels keep the user's choices. */
    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(
            manager,
            context,
            MESSAGE_CHANNEL_ID,
            R.string.notification_channel_messages,
            R.string.notification_channel_messages_desc,
            NotificationManager.IMPORTANCE_HIGH,
        )
        ensureChannel(
            manager,
            context,
            CALL_CHANNEL_ID,
            R.string.notification_channel_calls,
            R.string.notification_channel_calls_desc,
            NotificationManager.IMPORTANCE_LOW,
        ) { channel ->
            // Ongoing-call notification: no sound and no vibration.
            channel.setSound(null, null)
            channel.enableVibration(false)
        }
        ensureChannel(
            manager,
            context,
            INCOMING_CALL_CHANNEL_ID,
            R.string.notification_channel_incoming_calls,
            R.string.notification_channel_incoming_calls_desc,
            incomingCallChannelAlert().importance,
        ) { channel ->
            // Android 8+ takes ringtone and vibration from the channel. The
            // system mutes the ringtone in vibrate/silent mode, and mutes the
            // vibration in silent mode. A channel that already exists keeps
            // the user's own settings.
            val alert = incomingCallChannelAlert()
            val ringtone = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            channel.setSound(ringtone, attributes)
            channel.enableVibration(alert.vibrationEnabled)
            channel.vibrationPattern = alert.vibrationPattern
        }
    }

    internal data class IncomingCallChannelAlert(
        val importance: Int,
        val vibrationEnabled: Boolean = true,
        val vibrationPattern: LongArray = VIBRATION_PATTERN,
    ) {
        private companion object {
            val VIBRATION_PATTERN = longArrayOf(0, 1000, 1000, 1000)
        }
    }

    internal fun incomingCallChannelAlert(): IncomingCallChannelAlert =
        IncomingCallChannelAlert(importance = NotificationManager.IMPORTANCE_HIGH)

    private fun ensureChannel(
        manager: NotificationManager,
        context: Context,
        id: String,
        nameRes: Int,
        descriptionRes: Int,
        importance: Int,
        configure: (NotificationChannel) -> Unit = {},
    ) {
        if (manager.getNotificationChannel(id) != null) return
        val channel = NotificationChannel(
            id,
            context.getString(nameRes),
            importance,
        ).apply {
            description = context.getString(descriptionRes)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            configure(this)
        }
        manager.createNotificationChannel(channel)
    }

    /** Returns the current FCM token, or null when Firebase is not set up. */
    suspend fun currentToken(context: Context): String? {
        if (!isConfigured() || FirebaseApp.getApps(context).isEmpty()) return null
        return suspendCancellableCoroutine { cont ->
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                cont.resume(if (task.isSuccessful) task.result else null)
            }
        }
    }

    /** Shows a notification when permission is granted and the chat is not open. */
    fun showMessage(context: Context, title: String, body: String, conversationId: String?) {
        if (!NotificationPermission.notificationsEnabled(context)) return
        // Explicit check for Android lint; the helper above also verifies this.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val validConversationId = NotificationTap.validConversationId(conversationId)
        if (ConversationVisibility.isVisible(validConversationId)) return
        createChannels(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (validConversationId != null) {
                putExtra(NotificationTap.EXTRA_CONVERSATION_ID, validConversationId)
            }
        }
        val notificationId = validConversationId?.hashCode() ?: System.currentTimeMillis().toInt()
        val pending = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, MESSAGE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_nemotex)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(pending)
            .build()
        val tag = validConversationId?.let { conversationTag(it) }
        runCatching {
            val manager = NotificationManagerCompat.from(context)
            if (tag != null) {
                manager.notify(tag, notificationId, notification)
            } else {
                manager.notify(notificationId, notification)
            }
        }
    }

    /** Removes the notification of one conversation, for example when its chat opens. */
    fun cancelConversation(context: Context, conversationId: String) {
        val valid = NotificationTap.validConversationId(conversationId) ?: return
        runCatching {
            NotificationManagerCompat.from(context).cancel(conversationTag(valid), valid.hashCode())
        }
    }

    /** Removes every notification. Used on sign-out so old accounts leave no state. */
    fun cancelAllNotifications(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancelAll() }
    }

    private fun conversationTag(conversationId: String): String = "conversation-$conversationId"
}
