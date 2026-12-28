package com.nemotex.app.data.call

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest

class NetworkMonitor(
    context: Context,
    private val onAvailableChanged: (Boolean) -> Unit,
) {
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var registered = false

    fun start() {
        if (registered) return
        val request = NetworkRequest.Builder().build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                onAvailableChanged(true)
            }

            override fun onLost(network: Network) {
                onAvailableChanged(false)
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                val hasInternet = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                onAvailableChanged(hasInternet)
            }
        }
        callback = cb
        try {
            connectivityManager.registerNetworkCallback(request, cb)
            registered = true
        } catch (_: Exception) {
            registered = false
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
}