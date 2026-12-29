package com.nemotex.app.data.call

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultNetworkTrackerTest {
    private fun tracker(active: String?): DefaultNetworkTracker<String> =
        DefaultNetworkTracker<String>().apply { start(active) }

    @Test
    fun delayedOnLostAfterSwitchReportsTheSwitchOnce() {
        val tracker = tracker("wifi")
        // The system already switched to mobile when onLost(wifi) arrives.
        val lost = tracker.onLost("wifi", active = "mobile", activeHasInternet = true)
        assertTrue(lost.available)
        assertTrue(lost.defaultChanged)

        val available = tracker.onAvailable("mobile", hasInternet = true)
        assertTrue(available.available)
        assertFalse("The switch must not be reported twice", available.defaultChanged)

        val secondary = tracker.onLost("wifi", active = "mobile", activeHasInternet = true)
        assertTrue(secondary.available)
        assertFalse(secondary.defaultChanged)
    }

    @Test
    fun onAvailableFirstThenDelayedOnLostReportsSwitchOnce() {
        val tracker = tracker("wifi")
        val available = tracker.onAvailable("mobile", hasInternet = true)
        assertTrue(available.available)
        assertTrue(available.defaultChanged)

        val lost = tracker.onLost("wifi", active = "mobile", activeHasInternet = true)
        assertTrue(lost.available)
        assertFalse(lost.defaultChanged)
    }

    @Test
    fun onLostBeforeSystemSwitchesAllowsNextNetworkToCountAsSwitch() {
        val tracker = tracker("wifi")
        val lost = tracker.onLost("wifi", active = "wifi", activeHasInternet = true)
        assertFalse(lost.available)
        assertFalse(lost.defaultChanged)

        val available = tracker.onAvailable("mobile", hasInternet = true)
        assertTrue(available.available)
        assertTrue("A new default after a loss must trigger a switch", available.defaultChanged)
    }

    @Test
    fun capabilitiesWithoutInternetNeverReportUsableOrSwitched() {
        val tracker = tracker("wifi")
        val switched = tracker.onAvailable("mobile", hasInternet = true)
        assertTrue(switched.defaultChanged)

        val noInternet = tracker.onCapabilitiesChanged("mobile", hasInternet = false)
        assertFalse(noInternet.available)
        assertFalse(noInternet.defaultChanged)

        val internetBack = tracker.onCapabilitiesChanged("mobile", hasInternet = true)
        assertTrue(internetBack.available)
        assertFalse(internetBack.defaultChanged)
    }

    @Test
    fun networkWithoutInternetAtFirstIsNotUsable() {
        val tracker = tracker("wifi")
        val available = tracker.onAvailable("portal", hasInternet = false)
        assertFalse(available.available)
        assertFalse(available.defaultChanged)

        val caps = tracker.onCapabilitiesChanged("portal", hasInternet = false)
        assertFalse(caps.available)
        assertFalse(caps.defaultChanged)

        val capsOnline = tracker.onCapabilitiesChanged("portal", hasInternet = true)
        assertTrue(capsOnline.available)
        assertFalse(capsOnline.defaultChanged)
    }

    @Test
    fun rapidLossAndRestoreOnSameNetworkReportsUsableAndChanged() {
        val tracker = tracker("wifi")
        val lost = tracker.onLost("wifi", active = null, activeHasInternet = false)
        assertFalse(lost.available)

        val restored = tracker.onAvailable("wifi", hasInternet = true)
        assertTrue(restored.available)
        assertTrue(restored.defaultChanged)
    }

    @Test
    fun secondaryNetworkLossKeepsDefaultUsableWithoutSwitch() {
        val tracker = tracker("wifi")
        val lost = tracker.onLost("vpn", active = "wifi", activeHasInternet = true)
        assertTrue(lost.available)
        assertFalse(lost.defaultChanged)
    }

    @Test
    fun firstNetworkWithoutInternetDoesNotReportSwitch() {
        val tracker = tracker(null)
        val available = tracker.onAvailable("wifi", hasInternet = false)
        assertEquals(false, available.available)
        assertFalse(available.defaultChanged)

        val online = tracker.onCapabilitiesChanged("wifi", hasInternet = true)
        assertTrue(online.available)
        assertFalse(online.defaultChanged)
    }
}
