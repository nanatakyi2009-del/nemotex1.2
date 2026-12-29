package com.nemotex.app.data.call

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities

class NetworkMonitor(
    context: Context,
    private val onAvailableChanged: (Boolean) -> Unit,
    private val onDefaultNetworkChanged: () -> Unit = {},
) {
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var registered = false
    private var lastDefaultNetwork: Network? = null

    fun start() {
        if (registered) return
        lastDefaultNetwork = connectivityManager.activeNetwork
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val changed = lastDefaultNetwork != null && lastDefaultNetwork != network
                lastDefaultNetwork = network
                onAvailableChanged(true)
                if (changed) onDefaultNetworkChanged()
            }

            override fun onLost(network: Network) {
                // Only the default network's loss matters. A secondary network
                // disappearing does not mean connectivity is gone.
                val active = connectivityManager.activeNetwork
                lastDefaultNetwork = if (active != null) active else null
                onAvailableChanged(active != null && hasInternet(active))
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                val changed = lastDefaultNetwork != null && lastDefaultNetwork != network
                lastDefaultNetwork = network
                val hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                onAvailableChanged(hasInternet)
                if (changed) onDefaultNetworkChanged()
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

    private fun hasInternet(network: Network): Boolean {
        val caps = connectivityManager.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}