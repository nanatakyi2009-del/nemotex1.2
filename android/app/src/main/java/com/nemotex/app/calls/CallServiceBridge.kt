package com.nemotex.app.calls

object CallServiceBridge {
    var acceptCall: ((String) -> Unit)? = null
    var declineCall: ((String) -> Unit)? = null
    var endCall: (() -> Unit)? = null
}
