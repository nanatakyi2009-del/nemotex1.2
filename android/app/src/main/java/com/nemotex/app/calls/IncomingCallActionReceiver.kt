package com.nemotex.app.calls

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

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
        handleAction(
            action = intent.action,
            callId = intent.getStringExtra(EXTRA_CALL_ID),
            finishAction = { pendingResult?.finish() },
        )
    }

    /**
     * Runs the action and finishes the pending result after the work completes.
     * A slow recovery cannot keep the broadcast open: the pending result always
     * finishes within [timeoutMs]. The action may still complete in the
     * background and update the call state when the server responds.
     */
    internal fun handleAction(
        action: String?,
        callId: String?,
        finishAction: () -> Unit,
        timeoutMs: Long = ACTION_TIMEOUT_MS,
    ) {
        if (!isSupportedAction(action) || callId.isNullOrBlank()) {
            runCatching { finishAction() }
            return
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            val actionJob = launch {
                try {
                    dispatch(action, callId)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "Incoming call action failed", error)
                }
            }
            try {
                val joined = withTimeoutOrNull(timeoutMs) { actionJob.join() }
                if (joined == null) {
                    Log.w(TAG, "Incoming call action is still running after ${timeoutMs}ms")
                }
            } finally {
                // Finish the pending result even if joining failed, so the
                // broadcast never leaks and never times out in the system.
                runCatching { finishAction() }
            }
        }
    }

    companion object {
        const val ACTION_ACCEPT = "com.nemotex.app.action.ACCEPT_CALL"
        const val ACTION_DECLINE = "com.nemotex.app.action.DECLINE_CALL"
        const val EXTRA_CALL_ID = "callId"
        internal const val ACTION_TIMEOUT_MS = 9_000L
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
