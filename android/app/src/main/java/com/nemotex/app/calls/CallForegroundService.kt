package com.nemotex.app.calls

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.nemotex.app.R
import com.nemotex.app.push.FirebasePush

/**
 * Keeps an active WebRTC call alive in the foreground.
 *
 * WebRTC captures the microphone for every call and the camera for video
 * calls, so the service declares the `microphone` and `camera` foreground
 * service types. Android 14+ requires the matching runtime permissions and
 * allows these while-in-use types to start only from an allowed foreground
 * context (for example, while the call screen is visible). If the start is
 * refused, the service stops cleanly and the call screen retries while it is
 * in the foreground. Android 12+ can also refuse a background start; the same
 * retry covers it.
 */
class CallForegroundService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) {
            CallServiceBridge.endCall?.invoke()
            stopForeground(STOP_FOREGROUND_REMOVE)
            runningCallId = null
            stopSelf()
            return START_NOT_STICKY
        }
        val callId = intent?.getStringExtra(EXTRA_CALL_ID).orEmpty()
        if (callId.isBlank()) {
            stopSelf()
            return START_NOT_STICKY
        }
        val video = intent?.getBooleanExtra(EXTRA_VIDEO, false) == true
        val peerName = intent?.getStringExtra(EXTRA_PEER_NAME).orEmpty().ifBlank { "Call" }
        FirebasePush.createChannels(this)
        val notification = buildNotification(callId, peerName)
        val started = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(NOTIFICATION_ID, notification, foregroundTypesFor(video))
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (_: SecurityException) {
            false
        } catch (_: IllegalStateException) {
            false
        }
        if (!started) {
            runningCallId = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        runningCallId = callId
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runningCallId = null
        super.onDestroy()
    }

    private fun buildNotification(callId: String, peerName: String): Notification {
        val endIntent = Intent(this, CallForegroundService::class.java).apply { action = ACTION_END }
        val endPending = PendingIntent.getService(
            this,
            callId.hashCode(),
            endIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, FirebasePush.CALL_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_nemotex)
            .setContentTitle("Call with $peerName")
            .setContentText("Ongoing call")
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(R.drawable.ic_stat_nemotex, "End", endPending)
            .build()
    }

    companion object {
        const val EXTRA_CALL_ID = "callId"
        const val EXTRA_PEER_NAME = "peerName"
        const val EXTRA_VIDEO = "video"
        const val ACTION_END = "com.nemotex.app.action.END_FOREGROUND_CALL"
        private const val NOTIFICATION_ID = 4242

        @Volatile
        private var runningCallId: String? = null

        /**
         * The foreground service type flags for a call. Every call captures
         * the microphone; video calls also use the camera.
         */
        fun foregroundTypesFor(video: Boolean, sdk: Int = Build.VERSION.SDK_INT): Int {
            if (sdk < Build.VERSION_CODES.R) return 0
            var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            if (video) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            return types
        }

        /**
         * Starts the foreground service. It returns false when a runtime
         * permission is missing or the platform refuses the start, so callers
         * never crash and can retry from the call screen.
         */
        fun start(context: Context, callId: String, peerName: String, video: Boolean): Boolean {
            if (callId.isBlank()) return false
            if (runningCallId == callId) return true
            val app = context.applicationContext
            val needed = buildList {
                add(Manifest.permission.RECORD_AUDIO)
                if (video) add(Manifest.permission.CAMERA)
            }
            if (needed.any {
                    ContextCompat.checkSelfPermission(app, it) != PackageManager.PERMISSION_GRANTED
                }
            ) {
                return false
            }
            val intent = Intent(app, CallForegroundService::class.java).apply {
                putExtra(EXTRA_CALL_ID, callId)
                putExtra(EXTRA_PEER_NAME, peerName)
                putExtra(EXTRA_VIDEO, video)
            }
            return try {
                ContextCompat.startForegroundService(app, intent)
                true
            } catch (_: SecurityException) {
                false
            } catch (_: IllegalStateException) {
                false
            }
        }

        fun stop(context: Context) {
            runningCallId = null
            runCatching {
                context.applicationContext.stopService(
                    Intent(context.applicationContext, CallForegroundService::class.java),
                )
            }
        }
    }
}
