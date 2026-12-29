package com.nemotex.app.data.call

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities

/**
 * Reconnect decisions require a system-validated internet connection.
 * INTERNET alone can exist on a captive portal or other unusable network.
 */
internal fun networkCapabilitiesAllowReconnect(capabilities: NetworkCapabilities?): Boolean {
    if (capabilities == null) return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

/**
 * Small pure state machine behind [NetworkMonitor]. It tracks the default
 * network and decides when availability or the default network changed.
 * Kept separate so delayed callbacks and rapid transitions can be unit tested.
 */
internal class DefaultNetworkTracker<T> {
    data class Update(val available: Boolean, val defaultChanged: Boolean = false)

    private var lastDefault: T? = null
    private var seenDefault = false

    fun start(active: T?) {
        lastDefault = active
        seenDefault = active != null
    }

    fun onAvailable(network: T, hasInternet: Boolean): Update {
        val changed = hasInternet && seenDefault && lastDefault != network
        lastDefault = network
        if (hasInternet) seenDefault = true
        return Update(available = hasInternet, defaultChanged = changed)
    }

    /**
     * [active] is the system's current default network, or null. [lost] may
     * arrive after the system already switched to the replacement network.
     */
    fun onLost(lost: T, active: T?, activeHasInternet: Boolean): Update {
        val switched = active != null && active != lost
        val activeUsable = switched && activeHasInternet
        if (lost == lastDefault) {
            val changed = activeUsable && seenDefault
            lastDefault = if (switched) active else null
            if (activeUsable) seenDefault = true
            return Update(available = activeUsable, defaultChanged = changed)
        }
        // A secondary network disappeared. Availability follows the default.
        return Update(available = activeUsable)
    }

    fun onCapabilitiesChanged(network: T, hasInternet: Boolean): Update {
        val changed = hasInternet && seenDefault && lastDefault != network
        lastDefault = network
        if (hasInternet) seenDefault = true
        return Update(available = hasInternet, defaultChanged = changed)
    }
}

class NetworkMonitor(
    context: Context,
    private val onAvailableChanged: (Boolean) -> Unit,
    private val onDefaultNetworkChanged: () -> Unit = {},
) {
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var registered = false
    private val tracker = DefaultNetworkTracker<Network>()

    fun start() {
        if (registered) return
        tracker.start(connectivityManager.activeNetwork)
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val update = tracker.onAvailable(network, hasInternet(network))
                apply(update)
            }

            override fun onLost(network: Network) {
                // Only the default network's loss matters. A secondary network
                // disappearing does not mean connectivity is gone. If the
                // system already switched default networks, report the switch.
                val active = connectivityManager.activeNetwork
                val update = tracker.onLost(
                    lost = network,
                    active = active,
                    activeHasInternet = active != null && hasInternet(active),
                )
                apply(update)
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                apply(tracker.onCapabilitiesChanged(network, networkCapabilitiesAllowReconnect(networkCapabilities)))
            }
        }
        callback = cb
        try {
            connectivityManager.registerDefaultNetworkCallback(cb)
            registered = true
            val active = connectivityManager.activeNetwork
            onAvailableChanged(active != null && hasInternet(active))
        } catch (_: Exception) {
            registered = false
            callback = null
        }
    }

    private fun apply(update: DefaultNetworkTracker.Update) {
        onAvailableChanged(update.available)
        if (update.defaultChanged) onDefaultNetworkChanged()
    }

    fun stop() {
        val cb = callback ?: return
        try {
            connectivityManager.unregisterNetworkCallback(cb)
        } catch (_: Exception) {
            // Ignore unregistration failures.
        }
        callback = null
        registered = false
    }

    private fun hasInternet(network: Network): Boolean =
        networkCapabilitiesAllowReconnect(connectivityManager.getNetworkCapabilities(network))
}
