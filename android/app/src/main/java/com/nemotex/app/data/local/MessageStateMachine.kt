package com.nemotex.app.data.local

/** Delivery state of a message stored on the device. */
enum class MessageStatus {
    PENDING,
    SENDING,
    SENT,
    DELIVERED,
    READ,
    FAILED,
}

/**
 * Allowed message state changes. The UI and the sync worker must use this
 * class so a message never jumps to an impossible state.
 */
object MessageStateMachine {
    fun canTransition(from: MessageStatus, to: MessageStatus): Boolean = when (from) {
        MessageStatus.PENDING -> to == MessageStatus.SENDING || to == MessageStatus.FAILED
        MessageStatus.SENDING -> to == MessageStatus.SENT || to == MessageStatus.FAILED
        MessageStatus.SENT -> to == MessageStatus.DELIVERED || to == MessageStatus.READ
        MessageStatus.DELIVERED -> to == MessageStatus.READ
        MessageStatus.READ -> false
        MessageStatus.FAILED -> to == MessageStatus.SENDING
    }

    fun transition(from: MessageStatus, to: MessageStatus): MessageStatus {
        if (!canTransition(from, to)) {
            throw IllegalStateException("Illegal message transition $from -> $to")
        }
        return to
    }

    fun isRetryable(status: MessageStatus): Boolean = status == MessageStatus.FAILED

    /** A message can be queued for sync only while it is not confirmed by the server. */
    fun isQueued(status: MessageStatus): Boolean =
        status == MessageStatus.PENDING || status == MessageStatus.SENDING || status == MessageStatus.FAILED
}
