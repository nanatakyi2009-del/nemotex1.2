package com.nemotex.app.data.call

import com.nemotex.app.R
import com.nemotex.app.data.auth.SessionProvider
import com.nemotex.app.data.realtime.ChatSocket
import com.nemotex.app.data.realtime.ChatSocketEvent
import com.nemotex.app.data.remote.AnswerCallRequest
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.CallApi
import com.nemotex.app.data.remote.CallIceRequest
import com.nemotex.app.data.remote.IceCandidateDto
import com.nemotex.app.data.remote.IceServerDto
import com.nemotex.app.data.remote.StartCallRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import android.content.Context
import com.nemotex.app.calls.CallForegroundService
import com.nemotex.app.calls.CallServiceBridge
import com.nemotex.app.push.IncomingCallNotifications
import org.webrtc.SurfaceViewRenderer

/**
 * WebRTC media engine. It creates the offer or answer, gathers ICE candidates,
 * and sends and receives audio and video. Tests replace it with a fake.
 */
interface CallMediaEngine {
    fun prepare(iceServers: List<IceServerDto>, video: Boolean)
    fun createOffer(
        onLocalDescription: (String) -> Unit,
        onIceCandidate: (IceCandidateDto) -> Unit,
        onConnected: () -> Unit,
        onFailed: () -> Unit,
    )
    fun acceptOffer(
        sdpOffer: String,
        onLocalDescription: (String) -> Unit,
        onIceCandidate: (IceCandidateDto) -> Unit,
        onConnected: (() -> Unit),
        onFailed: () -> Unit,
    )
    fun setRemoteDescription(sdpAnswer: String)
    fun addIceCandidate(candidate: IceCandidateDto)
    fun setMuted(muted: Boolean)
    fun release()
}

data class CallSession(
    val callId: String?,
    val conversationId: String,
    val kind: String,
    val peerName: String,
    val incoming: Boolean,
)

sealed interface CallState {
    data object Idle : CallState
    data class Outgoing(val session: CallSession) : CallState
    data class Incoming(val session: CallSession, val sdpOffer: String) : CallState
    data class Active(val session: CallSession) : CallState
}

/**
 * Owns one call at a time. REST starts and ends the call; the WebSocket brings
 * the peer's answer, ICE candidates and call end. Media runs peer to peer.
 */
class CallRepository(
    private val api: CallApi,
    private val tokens: SessionProvider,
    private val socket: ChatSocket,
    private val scope: CoroutineScope,
    private val engineFactory: () -> CallMediaEngine,
    private val appContext: Context? = null,
) {
    private val _state = MutableStateFlow<CallState>(CallState.Idle)
    val state: StateFlow<CallState> = _state.asStateFlow()
    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted.asStateFlow()
    private val _errorRes = MutableStateFlow<Int?>(null)
    val errorRes: StateFlow<Int?> = _errorRes.asStateFlow()

    private var engine: CallMediaEngine? = null
    private var session: CallSession? = null
    private var started = false
    private val pendingLocalIce = mutableListOf<IceCandidateDto>()
    private val pendingRemoteIce = mutableListOf<IceCandidateDto>()

    fun start() {
        if (started) return
        started = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            socket.events.collect { event -> onSocketEvent(event) }
        }
    }

    fun clearError() {
        _errorRes.value = null
    }

    /**
     * Starts an outgoing call. Throws when the server cannot be reached or
     * refuses the call; the error resource is set in that case.
     */
    suspend fun startCall(
        conversationId: String,
        kind: String,
        peerName: String,
        permissionsGranted: Boolean = true,
    ) {
        if (_state.value != CallState.Idle) return
        _errorRes.value = null
        // The UI performs the platform permission check. This repository guard
        // also prevents any capture engine from being created after denial.
        if (!permissionsGranted) {
            _errorRes.value = R.string.error_call_permissions
            throw IllegalStateException("Call capture permission was denied")
        }
        val config = tokens.withToken { token -> api.config(token) }
        if (!config.enabled) {
            _errorRes.value = R.string.error_calls_disabled
            throw IllegalStateException("Calls are not enabled")
        }
        val newSession = CallSession(
            callId = null,
            conversationId = conversationId,
            kind = kind,
            peerName = peerName,
            incoming = false,
        )
        session = newSession
        pendingLocalIce.clear()
        pendingRemoteIce.clear()
        val eng = engineFactory()
        engine = eng
        _state.value = CallState.Outgoing(newSession)
        try {
            eng.prepare(config.iceServers, video = kind == VIDEO)
            eng.createOffer(
                onLocalDescription = { sdpOffer ->
                    scope.launch {
                        try {
                            val call = tokens.withToken { token ->
                                api.start(token, StartCallRequest(conversationId, kind, sdpOffer))
                            }
                            if (_state.value == CallState.Idle || session?.callId != null) {
                                // The caller hung up before the server answered.
                                runCatching {
                                    tokens.withToken { token -> api.end(token, call.id) }
                                }
                                return@launch
                            }
                            val updated = newSession.copy(callId = call.id)
                            session = updated
                            if (_state.value is CallState.Outgoing) {
                                _state.value = CallState.Outgoing(updated)
                            }
                            flushLocalIce()
                        } catch (error: Exception) {
                            reset(errorResFor(error))
                        }
                    }
                },
                onIceCandidate = ::onLocalIce,
                onConnected = {},
                onFailed = ::handleFailure,
            )
        } catch (error: Exception) {
            reset(R.string.error_call_failed)
            throw error
        }
    }

    /** Callee accepts the ringing call with an SDP answer. */
    suspend fun accept(permissionsGranted: Boolean = true) {
        val current = _state.value as? CallState.Incoming ?: return
        val callId = current.session.callId ?: return
        _errorRes.value = null
        if (!permissionsGranted) {
            _errorRes.value = R.string.error_call_permissions
            throw IllegalStateException("Call capture permission was denied")
        }
        val config = tokens.withToken { token -> api.config(token) }
        if (!config.enabled) {
            _errorRes.value = R.string.error_calls_disabled
            return
        }
        val eng = engineFactory()
        engine = eng
        try {
            eng.prepare(config.iceServers, video = current.session.kind == VIDEO)
            eng.acceptOffer(
                sdpOffer = current.sdpOffer,
                onLocalDescription = { sdpAnswer ->
                    scope.launch {
                        try {
                            tokens.withToken { token ->
                                api.answer(token, callId, AnswerCallRequest(sdpAnswer))
                            }
                        } catch (error: Exception) {
                            reset(errorResFor(error))
                        }
                    }
                },
                onIceCandidate = ::onLocalIce,
                onConnected = {},
                onFailed = ::handleFailure,
            )
            if (_state.value is CallState.Incoming) {
                _state.value = CallState.Active(current.session)
                appContext?.let { CallForegroundService.start(it, current.session.callId ?: "", current.session.peerName) }
            }
            flushRemoteIce()
        } catch (error: Exception) {
            reset(R.string.error_call_failed)
            throw error
        }
    }

    /** Callee rejects the ringing call. */
    suspend fun decline() {
        val current = _state.value as? CallState.Incoming ?: return
        val callId = current.session.callId
        if (callId != null) {
            runCatching { tokens.withToken { token -> api.decline(token, callId) } }
        }
        reset(null)
    }

    /** Either side ends the call. */
    suspend fun hangUp() {
        if (_state.value == CallState.Idle) return
        val callId = session?.callId
        if (callId != null) {
            runCatching { tokens.withToken { token -> api.end(token, callId) } }
        }
        reset(null)
    }

    fun toggleMute() {
        val next = !_muted.value
        _muted.value = next
        engine?.setMuted(next)
    }

    /** Connects the video views to the WebRTC tracks. The screen owns the views. */
    fun attachRenderers(local: SurfaceViewRenderer?, remote: SurfaceViewRenderer?) {
        (engine as? WebRtcCallEngine)?.attachRenderers(local, remote)
    }

    private fun onLocalIce(candidate: IceCandidateDto) {
        val callId = session?.callId
        if (callId == null) {
            pendingLocalIce += candidate
            return
        }
        sendIce(callId, candidate)
    }

    private fun sendIce(callId: String, candidate: IceCandidateDto) {
        scope.launch {
            runCatching {
                tokens.withToken { token ->
                    api.ice(
                        token,
                        callId,
                        CallIceRequest(candidate.candidate, candidate.sdpMid, candidate.sdpMLineIndex),
                    )
                }
            }
        }
    }

    private fun flushLocalIce() {
        val callId = session?.callId ?: return
        val items = pendingLocalIce.toList()
        pendingLocalIce.clear()
        items.forEach { sendIce(callId, it) }
    }

    private fun flushRemoteIce() {
        val eng = engine ?: return
        val items = pendingRemoteIce.toList()
        pendingRemoteIce.clear()
        items.forEach { eng.addIceCandidate(it) }
    }

    private fun handleFailure() {
        val callId = session?.callId
        if (callId != null) {
            scope.launch {
                runCatching { tokens.withToken { token -> api.end(token, callId) } }
            }
        }
        reset(R.string.error_call_lost)
    }

    private fun reset(errorRes: Int?) {
        val endingCallId = session?.callId
        engine?.release()
        engine = null
        session = null
        pendingLocalIce.clear()
        pendingRemoteIce.clear()
        _muted.value = false
        _state.value = CallState.Idle
        appContext?.let { CallForegroundService.stop(it) }
        endingCallId?.let { id -> appContext?.let { IncomingCallNotifications.cancel(it, id) } }
        if (errorRes != null) _errorRes.value = errorRes
    }

    private fun errorResFor(error: Exception): Int = when {
        error is ApiException && error.statusCode == 503 -> R.string.error_calls_disabled
        error is ApiException -> R.string.error_call_failed
        else -> R.string.error_network
    }

    private fun onSocketEvent(event: ChatSocketEvent) {
        when (event) {
            is ChatSocketEvent.CallIncoming -> {
                if (_state.value != CallState.Idle) return
                _errorRes.value = null
                val newSession = CallSession(
                    callId = event.callId,
                    conversationId = event.conversationId,
                    kind = event.kind,
                    peerName = event.from.displayName.ifBlank { event.from.username },
                    incoming = true,
                )
                session = newSession
                pendingLocalIce.clear()
                pendingRemoteIce.clear()
                _state.value = CallState.Incoming(newSession, event.sdpOffer)
            }
            is ChatSocketEvent.CallAnswered -> {
                if (session?.callId != event.callId) return
                engine?.setRemoteDescription(event.sdpAnswer)
                val current = session
                if (current != null && _state.value is CallState.Outgoing) {
                    _state.value = CallState.Active(current)
                    appContext?.let { CallForegroundService.start(it, current.callId ?: "", current.peerName) }
                }
            }
            is ChatSocketEvent.CallDeclined -> {
                if (session?.callId == event.callId) reset(null)
            }
            is ChatSocketEvent.CallEnded -> {
                if (session?.callId == event.callId) reset(null)
            }
            is ChatSocketEvent.CallIce -> {
                if (session?.callId != event.callId) return
                val candidate = IceCandidateDto(event.candidate, event.sdpMid, event.sdpMLineIndex)
                val eng = engine
                if (eng == null) pendingRemoteIce += candidate else eng.addIceCandidate(candidate)
            }
            else -> Unit
        }
    }

    private companion object {
        const val VIDEO = "VIDEO"
    }
}
