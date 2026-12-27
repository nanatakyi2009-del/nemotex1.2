package com.nemotex.app.calls

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.nemotex.app.push.IncomingCallNotifications

class IncomingCallActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val callId = intent.getStringExtra(EXTRA_CALL_ID) ?: return
        when (intent.action) {
            ACTION_ACCEPT -> CallServiceBridge.acceptCall?.invoke(callId)
            ACTION_DECLINE -> {
                CallServiceBridge.declineCall?.invoke(callId)
                IncomingCallNotifications.cancel(context, callId)
            }
        }
    }

    companion object {
        const val ACTION_ACCEPT = "com.nemotex.app.action.ACCEPT_CALL"
        const val ACTION_DECLINE = "com.nemotex.app.action.DECLINE_CALL"
        const val EXTRA_CALL_ID = "callId"
    }
}
