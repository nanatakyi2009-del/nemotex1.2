package com.nemotex.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundSyncGateTest {
    @Test
    fun firstStartAndReturnFromBackgroundTriggerForegroundSync() {
        val gate = ForegroundSyncGate()
        assertTrue("First start must trigger sync", gate.onActivityStarted())
        assertFalse("Repeated start while foreground must not trigger sync", gate.onActivityStarted())

        gate.onActivityStopped()
        assertTrue("Return from background must trigger sync", gate.onActivityStarted())
        assertFalse(gate.onActivityStarted())
    }

    @Test
    fun recreatedActivityStillSeesForegroundReturn() {
        // The gate lives in AppContainer, not the Activity instance.
        val gate = ForegroundSyncGate()
        assertTrue(gate.onActivityStarted())
        gate.onActivityStopped()

        // A new Activity instance starts after the old one stopped.
        assertTrue("Recreated Activity must trigger foreground sync", gate.onActivityStarted())
        // A second onStart on that same Activity does not repeat the request.
        assertFalse(gate.onActivityStarted())
    }
}
