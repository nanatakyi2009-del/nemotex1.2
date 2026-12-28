package com.nemotex.app.calls

/**
 * Connects Android entry points (notification receiver, foreground service)
 * to the call repository. Notification actions are suspending so the receiver
 * can keep its pending result alive until the network work finishes.
 */
object CallServiceBridge {
    var acceptCall: (suspend (String) -> Unit)? = null
    var declineCall: (suspend (String) -> Unit)? = null
    var endCall: (() -> Unit)? = null
}
