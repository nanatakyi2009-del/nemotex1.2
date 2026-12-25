package com.nemotex.app.data.nearby

import android.content.Context
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsClient
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy

/** Local, internet-free link between two nearby phones. Tests replace it with a fake. */
interface NearbyTransport {
    fun start(identity: String, onEvent: (NearbyEvent) -> Unit)
    fun connect(endpointId: String)
    fun accept(endpointId: String)
    fun reject(endpointId: String)
    fun send(endpointId: String, text: String)
    fun stop()
}

sealed interface NearbyEvent {
    data class PeerFound(val endpointId: String, val name: String) : NearbyEvent
    data class PeerLost(val endpointId: String) : NearbyEvent
    data class PairingRequested(val endpointId: String, val name: String) : NearbyEvent
    data class PairingExpired(val endpointId: String) : NearbyEvent
    data class Connected(val endpointId: String, val name: String) : NearbyEvent
    data class Disconnected(val endpointId: String) : NearbyEvent
    data class Message(val endpointId: String, val text: String) : NearbyEvent
    data object Failed : NearbyEvent
}

/**
 * Google Nearby Connections transport (Play Services). It advertises and
 * discovers over Bluetooth and Wi-Fi, and exchanges small text payloads with
 * connected phones. No internet connection is used.
 */
class NearbyConnectionsTransport(private val context: Context) : NearbyTransport {
    private val client: ConnectionsClient by lazy { Nearby.getConnectionsClient(context) }
    private var identity = "NEMOTEX user"
    private var eventSink: ((NearbyEvent) -> Unit)? = null
    private var connectionCallback: ConnectionLifecycleCallback? = null
    private val peerNames = mutableMapOf<String, String>()

    override fun start(identity: String, onEvent: (NearbyEvent) -> Unit) {
        this.identity = identity
        eventSink = onEvent
        peerNames.clear()

        val lifecycle = object : ConnectionLifecycleCallback() {
            override fun onConnectionInitiated(endpointId: String, info: ConnectionInfo) {
                peerNames[endpointId] = info.endpointName
                onEvent(NearbyEvent.PairingRequested(endpointId, info.endpointName))
            }

            override fun onConnectionResult(endpointId: String, result: ConnectionResolution) {
                if (result.status.isSuccess) {
                    onEvent(NearbyEvent.Connected(endpointId, peerNames[endpointId] ?: endpointId))
                } else {
                    onEvent(NearbyEvent.PairingExpired(endpointId))
                    onEvent(NearbyEvent.Failed)
                }
            }

            override fun onDisconnected(endpointId: String) {
                peerNames.remove(endpointId)
                onEvent(NearbyEvent.Disconnected(endpointId))
            }
        }
        connectionCallback = lifecycle

        val discovery = object : EndpointDiscoveryCallback() {
            override fun onEndpointFound(endpointId: String, info: DiscoveredEndpointInfo) {
                onEvent(NearbyEvent.PeerFound(endpointId, info.endpointName))
            }

            override fun onEndpointLost(endpointId: String) {
                onEvent(NearbyEvent.PeerLost(endpointId))
            }
        }

        val strategy = Strategy.P2P_CLUSTER
        client.startAdvertising(
            identity,
            SERVICE_ID,
            lifecycle,
            AdvertisingOptions.Builder().setStrategy(strategy).build(),
        )
        client.startDiscovery(
            SERVICE_ID,
            discovery,
            DiscoveryOptions.Builder().setStrategy(strategy).build(),
        )
    }

    private val payloadCallback = object : PayloadCallback() {
        override fun onPayloadReceived(endpointId: String, payload: Payload) {
            val bytes = payload.asBytes() ?: return
            eventSink?.invoke(NearbyEvent.Message(endpointId, String(bytes, Charsets.UTF_8)))
        }

        override fun onPayloadTransferUpdate(endpointId: String, update: PayloadTransferUpdate) = Unit
    }

    override fun connect(endpointId: String) {
        val lifecycle = connectionCallback ?: return
        client.requestConnection(identity, endpointId, lifecycle)
    }

    override fun accept(endpointId: String) {
        runCatching { client.acceptConnection(endpointId, payloadCallback) }
    }

    override fun reject(endpointId: String) {
        runCatching { client.rejectConnection(endpointId) }
        peerNames.remove(endpointId)
        eventSink?.invoke(NearbyEvent.Disconnected(endpointId))
    }

    override fun send(endpointId: String, text: String) {
        client.sendPayload(endpointId, Payload.fromBytes(text.toByteArray(Charsets.UTF_8)))
    }

    override fun stop() {
        runCatching { client.stopAllEndpoints() }
        runCatching { client.stopAdvertising() }
        runCatching { client.stopDiscovery() }
        eventSink = null
        connectionCallback = null
        peerNames.clear()
    }

    companion object {
        const val SERVICE_ID = "com.nemotex.app.nearby"
    }
}
