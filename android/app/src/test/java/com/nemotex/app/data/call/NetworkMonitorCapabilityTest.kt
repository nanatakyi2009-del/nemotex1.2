package com.nemotex.app.data.call

import android.net.NetworkCapabilities
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

/**
 * Tests the capability rule that NetworkMonitor applies before telling the
 * chat socket that the default network is usable.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NetworkMonitorCapabilityTest {
    private fun capabilities(vararg values: Int): NetworkCapabilities {
        val capabilities = ShadowNetworkCapabilities.newInstance()
        val shadow = Shadows.shadowOf(capabilities)
        values.forEach { shadow.addCapability(it) }
        return capabilities
    }

    @Test
    fun internetWithoutValidationIsNotUsableForReconnect() {
        val portal = capabilities(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        assertFalse(networkCapabilitiesAllowReconnect(portal))

        val validated = capabilities(
            NetworkCapabilities.NET_CAPABILITY_INTERNET,
            NetworkCapabilities.NET_CAPABILITY_VALIDATED,
        )
        assertTrue(networkCapabilitiesAllowReconnect(validated))
        assertFalse(networkCapabilitiesAllowReconnect(null))
    }

    @Test
    fun captivePortalDoesNotCountAsAvailableOrTriggerDefaultSwitch() {
        val portal = capabilities(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val tracker = DefaultNetworkTracker<String>().apply { start("wifi") }

        // Wi-Fi keeps NET_CAPABILITY_INTERNET but loses validation.
        val unavailable = tracker.onCapabilitiesChanged("wifi", networkCapabilitiesAllowReconnect(portal))
        assertFalse(unavailable.available)
        assertFalse(unavailable.defaultChanged)

        // A switch to another unvalidated network is not a usable default.
        val blockedSwitch = tracker.onLost(
            lost = "wifi",
            active = "mobile",
            activeHasInternet = networkCapabilitiesAllowReconnect(portal),
        )
        assertFalse(blockedSwitch.available)
        assertFalse(blockedSwitch.defaultChanged)

        // Validation restores availability without reporting a duplicate switch.
        val validatedMobile = capabilities(
            NetworkCapabilities.NET_CAPABILITY_INTERNET,
            NetworkCapabilities.NET_CAPABILITY_VALIDATED,
        )
        val restored = tracker.onCapabilitiesChanged("mobile", networkCapabilitiesAllowReconnect(validatedMobile))
        assertTrue(restored.available)
    }
}
