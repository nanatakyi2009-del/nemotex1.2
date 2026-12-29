package com.nemotex.app

/**
 * Process-level foreground state. Owned by [AppContainer], not by an Activity
 * instance, so Activity recreation does not hide a return to the foreground.
 */
internal class ForegroundSyncGate {
    @Volatile
    private var inForeground = false

    /** Returns true when this start is a return to the foreground. */
    @Synchronized
    fun onActivityStarted(): Boolean {
        val wasInForeground = inForeground
        inForeground = true
        return !wasInForeground
    }

    @Synchronized
    fun onActivityStopped() {
        inForeground = false
    }
}
