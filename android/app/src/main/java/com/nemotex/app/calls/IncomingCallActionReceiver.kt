package com.nemotex.app.calls

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Handles the Accept and Decline actions of the incoming-call notification.
 *
 * It uses goAsync() so the broadcast stays alive until the call repository
 * finishes the network work. Cold start works because the application creates
 * its container (and the bridge) before the receiver runs, and the repository
 * recovers authentication from the stored session. The pending result always
 * finishes, even when the action fails.
 */
class IncomingCallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        val action = intent.action
        val callId = intent.getStringExtra(EXTRA_CALL_ID)
        if (!isSupportedAction(action) || callId.isNullOrBlank()) {
            pendingResult?.finish()
            return
        }
        val appContext = context.applicationContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                dispatch(action, callId)
            } catch (error: Exception) {
                Log.w(TAG, "Incoming call action failed", error)
            } finally {
                pendingResult?.finish()
            }
        }
    }

    companion object {
        const val ACTION_ACCEPT = "com.nemotex.app.action.ACCEPT_CALL"
        const val ACTION_DECLINE = "com.nemotex.app.action.DECLINE_CALL"
        const val EXTRA_CALL_ID = "callId"
        private const val TAG = "IncomingCallAction"

        internal fun isSupportedAction(action: String?): Boolean =
            action == ACTION_ACCEPT || action == ACTION_DECLINE

        /**
         * Runs one notification action to completion. Returns false when the
         * action is unknown or the bridge is not ready.
         */
        internal suspend fun dispatch(action: String?, callId: String?): Boolean {
            if (callId.isNullOrBlank()) return false
            return when (action) {
                ACTION_ACCEPT -> {
                    val handler = CallServiceBridge.acceptCall ?: return false
                    handler(callId)
                    true
                }
                ACTION_DECLINE -> {
                    val handler = CallServiceBridge.declineCall ?: return false
                    handler(callId)
                    true
                }
                else -> false
            }
        }
    }
}
