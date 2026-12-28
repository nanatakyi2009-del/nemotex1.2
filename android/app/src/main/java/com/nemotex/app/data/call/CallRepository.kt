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
import android.content.Intent
import com.nemotex.app.MainActivity
import com.nemotex.app.calls.CallForegroundService
import com.nemotex.app.push.IncomingCallNotifications
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.webrtc.SurfaceViewRenderer
import java.time.Instant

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
    private val actionMutex = Mutex()
    private val completedActions = mutableSetOf<String>()
    private val _autoAcceptCallId = MutableStateFlow<String?>(null)
    val autoAcceptCallId: StateFlow<String?> = _autoAcceptCallId.asStateFlow()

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
        runAction(callId, "accept") {
            // Re-read the state inside the lock: a duplicate action may have
            // answered or ended the call while this one was waiting.
            val latest = _state.value as? CallState.Incoming ?: return@runAction
            _errorRes.value = null
            if (!permissionsGranted) {
                _errorRes.value = R.string.error_call_permissions
                throw IllegalStateException("Call capture permission was denied")
            }
            val config = try {
                tokens.withToken { token -> api.config(token) }
            } catch (error: Exception) {
                _errorRes.value = errorResFor(error)
                return@runAction
            }
            if (!config.enabled) {
                _errorRes.value = R.string.error_calls_disabled
                return@runAction
            }
            val eng = engineFactory()
            engine = eng
            try {
                eng.prepare(config.iceServers, video = latest.session.kind == VIDEO)
                eng.acceptOffer(
                    sdpOffer = latest.sdpOffer,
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
                    _state.value = CallState.Active(latest.session)
                    _autoAcceptCallId.value = null
                    appContext?.let { IncomingCallNotifications.cancel(it, callId) }
                    startForegroundServiceIfPossible(latest.session)
                }
                flushRemoteIce()
            } catch (error: Exception) {
                reset(R.string.error_call_failed)
                throw error
            }
        }
    }

    /**
     * Callee rejects the ringing call. A failed decline keeps the incoming
     * call and its notification so the user can retry or still answer it.
     */
    suspend fun decline() {
        val current = _state.value as? CallState.Incoming ?: return
        val callId = current.session.callId ?: return
        runAction(callId, "decline", markCompleted = false) {
            if (_state.value !is CallState.Incoming) return@runAction
            _errorRes.value = null
            when (val outcome = requestDecline(callId)) {
                DeclineOutcome.Declined, DeclineOutcome.NoLongerActive -> {
                    reset(null)
                    addCompleted("decline", callId)
                }
                is DeclineOutcome.Failed -> _errorRes.value = outcome.errorRes
            }
        }
    }

    /** Either side ends the call. */
    suspend fun hangUp() {
        if (_state.value == CallState.Idle) return
        val callId = session?.callId
        if (callId != null) {
            runAction(callId, "end") {
                if (_state.value == CallState.Idle) return@runAction
                runCatching { tokens.withToken { token -> api.end(token, callId) } }
                reset(null)
            }
        } else {
            reset(null)
        }
    }

    /**
     * Retries the foreground service start while the call screen is visible.
     * Android 14+ blocks microphone and camera foreground services from a
     * background context, so this is the allowed foreground path.
     */
    fun startForegroundServiceIfPossible() {
        val active = _state.value as? CallState.Active ?: return
        startForegroundServiceIfPossible(active.session)
    }

    /**
     * Handles the Accept notification action. It works when the socket event
     * was missed and after process recreation: the call detail is reloaded
     * from the authenticated backend and the call screen is opened. The screen
     * asks for runtime permissions and then accepts the call.
     */
    suspend fun acceptFromNotification(callId: String) {
        // A separate key from accept(callId): opening the screen must not block
        // the actual accept that follows, but a duplicate tap does nothing.
        val actionKey = "open:$callId"
        actionMutex.withLock {
            if (actionKey in completedActions) return
            val incoming = _state.value as? CallState.Incoming
            if (incoming?.session?.callId != callId) {
                if (!recoverIncomingCall(callId)) return
            }
            _errorRes.value = null
            _autoAcceptCallId.value = callId
            openCallScreen()
            addCompletedKey(actionKey)
        }
    }

    /**
     * Handles the Decline notification action, with or without an Incoming
     * state. The notification is cancelled only after the server confirms the
     * decline or says the call is no longer active. Network failures and
     * expired sessions keep it so the user can retry.
     */
    suspend fun declineFromNotification(callId: String) {
        runAction(callId, "decline", markCompleted = false) {
            _errorRes.value = null
            val hasIncoming = (_state.value as? CallState.Incoming)?.session?.callId == callId
            when (val outcome = requestDecline(callId)) {
                DeclineOutcome.Declined, DeclineOutcome.NoLongerActive -> {
                    if (hasIncoming) {
                        reset(null)
                    } else {
                        appContext?.let { IncomingCallNotifications.cancel(it, callId) }
                    }
                    addCompleted("decline", callId)
                }
                is DeclineOutcome.Failed -> _errorRes.value = outcome.errorRes
            }
        }
    }

    /** Called when the CallScreen has permissions and can accept a pending notification call. */
    fun consumeAutoAccept(callId: String) {
        if (_autoAcceptCallId.value == callId) _autoAcceptCallId.value = null
    }

    private suspend fun recoverIncomingCall(callId: String): Boolean {
        _errorRes.value = null
        val myId = tokens.ensureUserId()
        if (myId == null) {
            _errorRes.value = R.string.error_session_expired
            return false
        }
        if (_state.value != CallState.Idle) {
            _errorRes.value = R.string.error_call_failed
            return false
        }
        val call = try {
            tokens.withToken { token -> api.get(token, callId) }
        } catch (error: Exception) {
            _errorRes.value = when {
                error is ApiException && error.statusCode == 401 -> R.string.error_session_expired
                error is ApiException && error.statusCode in TERMINAL_CALL_STATUSES ->
                    R.string.error_call_unavailable
                error is ApiException -> R.string.error_call_failed
                else -> R.string.error_network
            }
            // Only a terminal response proves the call is gone. Network, timeout,
            // server and expired-session failures keep the notification so the
            // user can retry Accept once the connection or session is restored.
            if (error is ApiException && error.statusCode in TERMINAL_CALL_STATUSES) {
                appContext?.let { IncomingCallNotifications.cancel(it, callId) }
            }
            return false
        }
        val offer = call.sdpOffer
        if (call.calleeId != myId) {
            // The call belongs to another user, so it is terminal for this device.
            _errorRes.value = R.string.error_call_unavailable
            appContext?.let { IncomingCallNotifications.cancel(it, callId) }
            return false
        }
        if (call.status != "RINGING" || offer.isNullOrBlank() || isExpired(call)) {
            _errorRes.value = R.string.error_call_unavailable
            appContext?.let { IncomingCallNotifications.cancel(it, callId) }
            return false
        }
        val caller = call.caller
        val newSession = CallSession(
            callId = call.id,
            conversationId = call.conversationId,
            kind = call.kind,
            peerName = (caller?.displayName?.takeIf { it.isNotBlank() } ?: caller?.username)
                ?.ifBlank { null }
                ?: "NEMOTEX",
            incoming = true,
        )
        session = newSession
        pendingLocalIce.clear()
        pendingRemoteIce.clear()
        _state.value = CallState.Incoming(newSession, offer)
        return true
    }

    private fun isExpired(call: com.nemotex.app.data.remote.CallDto): Boolean {
        val timeout = call.ringingTimeoutMs ?: DEFAULT_RINGING_TIMEOUT_MS
        val created = runCatching { Instant.parse(call.createdAt).toEpochMilli() }.getOrNull()
            ?: return false
        return System.currentTimeMillis() > created + timeout
    }

    private fun openCallScreen() {
        val context = appContext ?: return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        runCatching { context.startActivity(intent) }
    }

    private fun startForegroundServiceIfPossible(session: CallSession) {
        val context = appContext ?: return
        CallForegroundService.start(
            context,
            session.callId ?: return,
            session.peerName,
            video = session.kind == VIDEO,
        )
    }

    private suspend fun runAction(
        callId: String,
        key: String,
        markCompleted: Boolean = true,
        block: suspend () -> Unit,
    ) {
        val actionKey = "$key:$callId"
        actionMutex.withLock {
            // Duplicate taps and duplicate broadcasts wait for the first
            // action and then do nothing.
            if (actionKey in completedActions) return
            block()
            if (markCompleted) addCompletedKey(actionKey)
        }
    }

    /** Caller must hold [actionMutex] or run while it is held. */
    private fun addCompleted(key: String, callId: String) {
        addCompletedKey("$key:$callId")
    }

    private fun addCompletedKey(actionKey: String) {
        if (completedActions.size >= MAX_COMPLETED_ACTIONS) {
            completedActions.remove(completedActions.first())
        }
        completedActions.add(actionKey)
    }

    private sealed interface DeclineOutcome {
        data object Declined : DeclineOutcome
        data object NoLongerActive : DeclineOutcome
        data class Failed(val errorRes: Int) : DeclineOutcome
    }

    /**
     * Sends the decline and classifies the result. 404/409 mean the call is
     * already ended, expired or answered elsewhere; other failures leave the
     * call state intact.
     */
    private suspend fun requestDecline(callId: String): DeclineOutcome = try {
        tokens.withToken { token -> api.decline(token, callId) }
        DeclineOutcome.Declined
    } catch (error: Exception) {
        when {
            error is ApiException && error.statusCode == 401 ->
                DeclineOutcome.Failed(R.string.error_session_expired)
            error is ApiException && error.statusCode in setOf(404, 409) ->
                DeclineOutcome.NoLongerActive
            error is ApiException && error.statusCode == 403 ->
                DeclineOutcome.Failed(R.string.error_call_unavailable)
            error is ApiException -> DeclineOutcome.Failed(R.string.error_call_failed)
            else -> DeclineOutcome.Failed(R.string.error_network)
        }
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
        _autoAcceptCallId.value = null
        appContext?.let { CallForegroundService.stop(it) }
        endingCallId?.let { id -> appContext?.let { IncomingCallNotifications.cancel(it, id) } }
        if (errorRes != null) _errorRes.value = errorRes
    }

    private fun errorResFor(error: Exception): Int = when {
        error is ApiException && error.statusCode == 401 -> R.string.error_session_expired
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
                    startForegroundServiceIfPossible(current)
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
        const val DEFAULT_RINGING_TIMEOUT_MS = 40_000L
        const val MAX_COMPLETED_ACTIONS = 32
        val TERMINAL_CALL_STATUSES = setOf(403, 404, 409)
    }
}
