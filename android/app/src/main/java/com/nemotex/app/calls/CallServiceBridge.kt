package com.nemotex.app.calls

/**
 * Connects Android entry points (decline notification receiver, foreground
 * service) to the call repository. Decline is suspending so the receiver can
 * keep its pending result alive until the network work finishes. Accept comes
 * from MainActivity and calls the repository directly.
 */
object CallServiceBridge {
    var declineCall: (suspend (String) -> Unit)? = null
    var endCall: (() -> Unit)? = null
}
