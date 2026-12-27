package com.nemotex.app.calls

import android.app.Notification
import android.app.Service
import android.content.Context
import android.app.PendingIntent
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.nemotex.app.R
import com.nemotex.app.push.FirebasePush

class CallForegroundService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) {
            CallServiceBridge.endCall?.invoke()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val peerName = intent?.getStringExtra(EXTRA_PEER_NAME).orEmpty().ifBlank { "Call" }
        val callId = intent?.getStringExtra(EXTRA_CALL_ID).orEmpty()
        FirebasePush.createChannels(this)
        val endIntent = Intent(this, CallForegroundService::class.java).apply { action = ACTION_END }
        val endPending = PendingIntent.getService(
            this,
            callId.hashCode(),
            endIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification: Notification = NotificationCompat.Builder(this, FirebasePush.CALL_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_nemotex)
            .setContentTitle("Call with $peerName")
            .setContentText("Ongoing call")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .addAction(R.drawable.ic_stat_nemotex, "End", endPending)
            .build()
        startForeground(NOTIFICATION_ID, notification)
        return START_NOT_STICKY
    }

    companion object {
        const val EXTRA_CALL_ID = "callId"
        const val EXTRA_PEER_NAME = "peerName"
        const val ACTION_END = "com.nemotex.app.action.END_FOREGROUND_CALL"
        private const val NOTIFICATION_ID = 4242

        fun start(context: Context, callId: String, peerName: String) {
            val intent = Intent(context, CallForegroundService::class.java).apply {
                putExtra(EXTRA_CALL_ID, callId)
                putExtra(EXTRA_PEER_NAME, peerName)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CallForegroundService::class.java))
        }
    }
}
