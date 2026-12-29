package com.nemotex.app.data.call

import com.nemotex.app.R
import com.nemotex.app.data.auth.SessionProvider
import com.nemotex.app.data.realtime.ChatSocket
import com.nemotex.app.data.realtime.ChatSocketEvent
import com.nemotex.app.data.remote.AnswerCallRequest
import com.nemotex.app.data.remote.ApiException
import com.nemotex.app.data.remote.CallApi
import com.nemotex.app.data.remote.CallIceRequest
import com.nemotex.app.data.remote.IceRestartAnswerRequest
import com.nemotex.app.data.remote.IceRestartOfferRequest
import com.nemotex.app.data.remote.IceCandidateDto
import com.nemotex.app.data.remote.IceServerDto
import com.nemotex.app.data.remote.StartCallRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import android.content.Context
import com.nemotex.app.calls.CallForegroundService
import com.nemotex.app.push.IncomingCallNotifications
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.webrtc.PeerConnection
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
    fun setRemoteDescription(sdpAnswer: String, onSuccess: () -> Unit = {}, onFailure: () -> Unit = {})
    fun addIceCandidate(candidate: IceCandidateDto)
    fun setMuted(muted: Boolean)
    fun setIceStateListener(listener: ((org.webrtc.PeerConnection.IceConnectionState) -> Unit)?) {}
    fun setRestartIdentity(restartId: String?, generation: Long?) {}
    fun restartIce(
        restartId: String,
        generation: Long,
        onLocalDescription: (String) -> Unit,
        onIceCandidate: (IceCandidateDto) -> Unit,
        onConnected: () -> Unit,
        onFailed: () -> Unit,
    ) {}
    fun applyIceServers(iceServers: List<IceServerDto>): Boolean = false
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
    private val _isReconnecting = MutableStateFlow(false)
    val isReconnecting: StateFlow<Boolean> = _isReconnecting.asStateFlow()

    private var engine: CallMediaEngine? = null
    private var session: CallSession? = null
    private var started = false
    private val pendingLocalIce = mutableListOf<IceCandidateDto>()
    private val pendingRemoteIce = mutableListOf<IceCandidateDto>()
    private val actionMutex = Mutex()
    private var activeRestartId: String? = null
    private var activeGeneration: Long = 0L
    private var lastHandledRestartId: String? = null
    private var lastHandledGeneration: Long = 0L
    private var restartOfferProcessed: Boolean = false
    private var restartAnswerApplied: Boolean = false
    private var weOwnCurrentRestart: Boolean = false
    private val handledRemoteCandidates = mutableSetOf<String>()
    private var lastIceState: PeerConnection.IceConnectionState? = null
    private val restartMutex = Mutex()
    private var isRestarting = false
    private var turnExpiresAtMillis: Long? = null
    private var turnRefreshJob: Job? = null
    private var turnRefreshAttempts: Int = 0
    private var networkMonitor: NetworkMonitor? = null
    private var networkJob: Job? = null
    private var disconnectedJob: Job? = null
    private var recoveryJob: Job? = null
    private var recoveryGeneration: Int = 0
    private var restartAnswerDeferred: CompletableDeferred<Boolean>? = null
    private var recoveryIceConnectedDeferred: CompletableDeferred<Boolean>? = null
    private var currentNegotiationCompleted: Boolean = false
    private val completedActions = mutableSetOf<String>()
    private val _autoAcceptCallId = MutableStateFlow<String?>(null)
    val autoAcceptCallId: StateFlow<String?> = _autoAcceptCallId.asStateFlow()

    fun start() {
        if (started) return
        started = true
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            socket.events.collect { event -> onSocketEvent(event) }
        }
        if (appContext != null && networkMonitor == null) {
            networkMonitor = NetworkMonitor(
                context = appContext,
                onAvailableChanged = { available ->
                    scope.launch { onNetworkChanged(available) }
                },
            )
        }
    }

    fun clearError() {
        _errorRes.value = null
    }

    fun isRestartOfferProcessed(restartId: String, generation: Long): Boolean =
        restartOfferProcessed && activeRestartId == restartId && activeGeneration == generation

    fun isRestartAnswerProcessed(restartId: String, generation: Long): Boolean =
        restartAnswerApplied && activeRestartId == restartId && activeGeneration == generation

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
        resetRecoveryState()
        val eng = engineFactory()
        engine = eng
        _state.value = CallState.Outgoing(newSession)
        try {
            eng.prepare(config.iceServers, video = kind == VIDEO)
            turnExpiresAtMillis = parseEpochMillis(config.turnCredentialExpiresAt)
            bindEngine(eng)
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
                onFailed = ::onEngineFailed,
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
                turnExpiresAtMillis = parseEpochMillis(config.turnCredentialExpiresAt)
                bindEngine(eng)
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
                    onFailed = ::onEngineFailed,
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
     * Handles the Accept notification action. MainActivity delivers the
     * notification intent directly, so this never launches an Activity. It
     * works when the socket event was missed and after process recreation: the
     * call detail is reloaded from the authenticated backend and the existing
     * call navigation shows the call screen. The screen asks for runtime
     * permissions and then accepts the call.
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
        resetRecoveryState()
        _state.value = CallState.Incoming(newSession, offer)
        return true
    }

    private fun isExpired(call: com.nemotex.app.data.remote.CallDto): Boolean {
        val timeout = call.ringingTimeoutMs ?: DEFAULT_RINGING_TIMEOUT_MS
        val created = runCatching { Instant.parse(call.createdAt).toEpochMilli() }.getOrNull()
            ?: return false
        return System.currentTimeMillis() > created + timeout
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
        // The engine tags candidates by ufrag. A candidate that is still
        // untagged here has no usable ufrag (or was buffered and later flushed
        // with an identity). Never inherit the active restart identity.
        // During an active restart, an untagged candidate is not submitted to
        // an endpoint that rejects candidates without restart metadata.
        if (candidate.restartId == null && candidate.generation == null && isRestarting) {
            return
        }
        val tagged = candidate
        if (callId == null) {
            pendingLocalIce += tagged
            return
        }
        sendIce(callId, tagged)
    }

    private fun sendIce(callId: String, candidate: IceCandidateDto) {
        scope.launch {
            runCatching {
                tokens.withToken { token ->
                    api.ice(
                        token,
                        callId,
                        CallIceRequest(
                            candidate = candidate.candidate,
                            sdpMid = candidate.sdpMid,
                            sdpMLineIndex = candidate.sdpMLineIndex,
                            restartId = candidate.restartId,
                            generation = candidate.generation,
                        ),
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
        cancelRecovery()
        turnRefreshJob?.cancel()
        turnRefreshJob = null
        networkJob?.cancel()
        networkJob = null
        disconnectedJob?.cancel()
        disconnectedJob = null
        networkMonitor?.stop()
        engine?.release()
        engine = null
        session = null
        pendingLocalIce.clear()
        pendingRemoteIce.clear()
        resetRecoveryState()
        _muted.value = false
        _state.value = CallState.Idle
        _autoAcceptCallId.value = null
        appContext?.let { CallForegroundService.stop(it) }
        endingCallId?.let { id -> appContext?.let { IncomingCallNotifications.cancel(it, id) } }
        if (errorRes != null) _errorRes.value = errorRes
    }

    private fun bindEngine(eng: CallMediaEngine) {
        eng.setIceStateListener { state -> scope.launch { onIceStateChanged(state) } }
        networkMonitor?.start()
        scheduleTurnRefresh(turnExpiresAtMillis)
    }

    private fun resetRecoveryState() {
        activeRestartId = null
        activeGeneration = 0L
        lastHandledRestartId = null
        lastHandledGeneration = 0L
        restartOfferProcessed = false
        restartAnswerApplied = false
        weOwnCurrentRestart = false
        handledRemoteCandidates.clear()
        isRestarting = false
        _isReconnecting.value = false
        restartAnswerDeferred = null
        recoveryIceConnectedDeferred = null
        currentNegotiationCompleted = false
        lastIceState = null
    }

    private fun onEngineFailed() {
        scope.launch { startRecoveryIfNeeded() }
    }

    /**
     * Handles a responder-side failure to accept an ICE restart offer. Keeps
     * the attempt bounded by clearing the offer-processed flag and releasing
     * the restart lock so the existing recovery loop can retry or take over.
     * Stale callbacks from a superseded attempt are ignored.
     */
    private fun onResponderRestartFailed(restartId: String, generation: Long) {
        if (activeRestartId != restartId || activeGeneration != generation) return
        recoveryIceConnectedDeferred?.complete(false)
        restartAnswerDeferred?.complete(false)
        restartOfferProcessed = false
        scope.launch {
            restartMutex.withLock {
                if (activeRestartId != restartId || activeGeneration != generation) return@withLock
                // Allow a fresh attempt or takeover on the next recovery pass.
                activeRestartId = null
                activeGeneration = 0L
                weOwnCurrentRestart = false
                currentNegotiationCompleted = false
                if (recoveryJob == null) {
                    isRestarting = false
                }
                recoveryIceConnectedDeferred = null
            }
            if (recoveryJob == null) {
                startRecoveryIfNeeded()
            }
        }
    }

    private fun onIceStateChanged(state: PeerConnection.IceConnectionState) {
        lastIceState = state
        when (state) {
            PeerConnection.IceConnectionState.CONNECTED,
            PeerConnection.IceConnectionState.COMPLETED -> {
                // Cancel any pending disconnect grace timer so a transient
                // disconnection that already recovered cannot trigger a stale
                // recovery later.
                disconnectedJob?.cancel()
                disconnectedJob = null
                recoveryIceConnectedDeferred?.complete(true)
                _isReconnecting.value = false
                if (recoveryJob == null) {
                    // Responder or non-owner: clear restarting flag.
                    isRestarting = false
                    restartAnswerDeferred = null
                }
            }
            PeerConnection.IceConnectionState.DISCONNECTED -> {
                if (!isRestarting) startDisconnectedGrace()
            }
            PeerConnection.IceConnectionState.FAILED -> startRecoveryIfNeeded()
            else -> Unit
        }
    }

    private fun startDisconnectedGrace() {
        disconnectedJob?.cancel()
        disconnectedJob = scope.launch {
            delay(5000)
            // Protect against a stale callback firing after reconnection: only
            // treat this as a genuine disconnection if ICE is still not
            // connected or completed.
            if (lastIceState == PeerConnection.IceConnectionState.CONNECTED ||
                lastIceState == PeerConnection.IceConnectionState.COMPLETED
            ) {
                return@launch
            }
            if (engine != null && !isRestarting && _state.value is CallState.Active) {
                startRecoveryIfNeeded()
            }
        }
    }

    private fun startRecoveryIfNeeded() {
        if (_state.value !is CallState.Active) return
        scope.launch {
            val shouldStart = restartMutex.withLock {
                if (isRestarting) false else {
                    isRestarting = true
                    true
                }
            }
            if (!shouldStart) return@launch
            val thisGeneration = ++recoveryGeneration
            _isReconnecting.value = true
            recoveryJob?.cancel()
            recoveryJob = scope.launch { runRecovery(thisGeneration) }
        }
    }

    private suspend fun runRecovery(recoveryId: Int) {
        val callId = session?.callId ?: run {
            reset(R.string.error_call_lost)
            return
        }
        // A newer recovery job supersedes this one; do not touch call state.
        if (recoveryId != recoveryGeneration) return
        val incoming = session?.incoming ?: false
        weOwnCurrentRestart = false
        currentNegotiationCompleted = false
        val startedAt = System.currentTimeMillis()
        var attempt = 0
        var recovered = false
        try {
            while (attempt < 3 && System.currentTimeMillis() - startedAt < 30000 && !recovered) {
                if (recoveryId != recoveryGeneration) return
                if (session?.callId != callId || _state.value !is CallState.Active) return
                attempt++
                val backoff = when (attempt) {
                    1 -> 0L
                    2 -> 2000L
                    else -> 4000L
                }
                if (backoff > 0) delay(backoff)
                if (incoming && activeRestartId == null) {
                    // Prefer the original caller: wait for its restart offer.
                    withTimeoutOrNull(5000) {
                        while (activeRestartId == null && _state.value is CallState.Active) {
                            delay(100)
                        }
                    }
                }
                // If the current identity already completed a negotiation, do not
                // submit another offer with it. Ask the server for a new one.
                if (weOwnCurrentRestart && currentNegotiationCompleted && activeRestartId != null) {
                    activeRestartId = null
                    activeGeneration = 0L
                    weOwnCurrentRestart = false
                    currentNegotiationCompleted = false
                }
                if (activeRestartId == null) {
                    // Authorized takeover if the preferred initiator did not act.
                    if (!tryBeginRestart(callId)) {
                        delay(2000)
                        continue
                    }
                }
                val currentRestartId = activeRestartId ?: continue
                val currentGeneration = activeGeneration
                val owner = weOwnCurrentRestart
                if (owner) {
                    val deferred = CompletableDeferred<Boolean>()
                    restartAnswerDeferred = deferred
                    currentNegotiationCompleted = false
                    recoveryIceConnectedDeferred = CompletableDeferred()
                    if (lastIceState == PeerConnection.IceConnectionState.CONNECTED ||
                        lastIceState == PeerConnection.IceConnectionState.COMPLETED) {
                        recoveryIceConnectedDeferred?.complete(true)
                    }
                    engine?.setRestartIdentity(currentRestartId, currentGeneration)
                    engine?.restartIce(
                        restartId = currentRestartId,
                        generation = currentGeneration,
                        onLocalDescription = { sdpOffer ->
                            scope.launch {
                                try {
                                    tokens.withToken { token ->
                                        api.iceRestart(
                                            token,
                                            callId,
                                            IceRestartOfferRequest(currentRestartId, currentGeneration, sdpOffer),
                                        )
                                    }
                                } catch (e: Throwable) {
                                    if (e is CancellationException) throw e
                                    deferred.complete(false)
                                }
                            }
                        },
                        onIceCandidate = ::onLocalIce,
                        onConnected = {},
                        onFailed = { deferred.complete(false) },
                    )
                    // Receiving an answer is not recovery; the remote description
                    // must be applied successfully before we wait for ICE.
                    val answered = withTimeoutOrNull(10000) { deferred.await() } == true
                    if (!answered) {
                        continue
                    }
                    currentNegotiationCompleted = true
                    // Wait for ICE to actually reach CONNECTED/COMPLETED.
                    val connected = withTimeoutOrNull(10000) {
                        recoveryIceConnectedDeferred?.await()
                    } == true
                    if (connected) {
                        recovered = true
                    }
                } else {
                    // Responder already processes the offer via the socket.
                    // Wait for ICE to recover or time out.
                    recoveryIceConnectedDeferred = CompletableDeferred()
                    if (lastIceState == PeerConnection.IceConnectionState.CONNECTED ||
                        lastIceState == PeerConnection.IceConnectionState.COMPLETED) {
                        recoveryIceConnectedDeferred?.complete(true)
                    }
                    val connected = withTimeoutOrNull(15000) {
                        recoveryIceConnectedDeferred?.await()
                    } == true
                    if (connected) {
                        recovered = true
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Swallow non-cancellation errors; recovery still fails below.
        }
        if (recoveryId != recoveryGeneration) return
        if (session?.callId != callId) return
        if (recovered) {
            isRestarting = false
            _isReconnecting.value = false
            recoveryJob = null
            recoveryIceConnectedDeferred = null
            restartAnswerDeferred = null
            return
        }
        try {
            tokens.withToken { token -> api.end(token, callId) }
        } catch (_: Exception) {
        }
        reset(R.string.error_call_lost)
    }

    private suspend fun tryBeginRestart(callId: String): Boolean {
        return try {
            val begin = restartMutex.withLock {
                tokens.withToken { token -> api.beginIceRestart(token, callId) }
            }
            activeRestartId = begin.restartId
            activeGeneration = begin.generation
            weOwnCurrentRestart = true
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    private fun cancelRecovery() {
        recoveryJob?.cancel()
        recoveryJob = null
        disconnectedJob?.cancel()
        disconnectedJob = null
        isRestarting = false
        _isReconnecting.value = false
        restartAnswerDeferred?.complete(false)
        restartAnswerDeferred = null
        recoveryIceConnectedDeferred?.complete(false)
        recoveryIceConnectedDeferred = null
    }

    private fun onNetworkChanged(available: Boolean) {
        networkJob?.cancel()
        // Do not leave an obsolete disconnect timer active across a network
        // change; the network path below decides whether recovery is needed.
        disconnectedJob?.cancel()
        disconnectedJob = null
        networkJob = scope.launch {
            delay(1500)
            if (!available) return@launch
            if (lastIceState != PeerConnection.IceConnectionState.CONNECTED &&
                lastIceState != PeerConnection.IceConnectionState.COMPLETED
            ) {
                startRecoveryIfNeeded()
            }
        }
    }

    private fun scheduleTurnRefresh(expiresAtMillis: Long?) {
        turnRefreshJob?.cancel()
        if (expiresAtMillis == null) return
        val now = System.currentTimeMillis()
        val remaining = expiresAtMillis - now
        if (remaining <= 0) {
            turnRefreshJob = scope.launch { refreshTurnCredentials() }
            return
        }
        val delayMs = (remaining * 0.8).toLong().coerceAtLeast(5000)
        turnRefreshJob = scope.launch {
            delay(delayMs)
            refreshTurnCredentials()
        }
    }

    private suspend fun refreshTurnCredentials() {
        try {
            val config = tokens.withToken { token -> api.config(token) }
            val applied = engine?.applyIceServers(config.iceServers) == true
            if (!applied) throw IllegalStateException("applyIceServers returned false")
            turnExpiresAtMillis = parseEpochMillis(config.turnCredentialExpiresAt)
            turnRefreshAttempts = 0
            scheduleTurnRefresh(turnExpiresAtMillis)
            // Rotate credentials in use by performing a coordinated ICE restart,
            // unless a recovery negotiation is already running.
            if (!isRestarting && _state.value is CallState.Active) {
                scope.launch {
                    runTurnRefreshRestart()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            turnRefreshAttempts++
            if (turnRefreshAttempts <= MAX_TURN_REFRESH_RETRIES) {
                val backoff = (2000L * (1L shl (turnRefreshAttempts - 1))).coerceAtMost(8000L)
                turnRefreshJob = scope.launch {
                    delay(backoff)
                    refreshTurnCredentials()
                }
            } else {
                turnRefreshAttempts = 0
                scheduleTurnRefresh(turnExpiresAtMillis)
            }
        }
    }

    private suspend fun runTurnRefreshRestart() {
        if (isRestarting) return
        restartMutex.withLock {
            if (isRestarting) return
            isRestarting = true
        }
        val callId = session?.callId
        if (callId == null) {
            isRestarting = false
            return
        }
        try {
            val begin = restartMutex.withLock {
                tokens.withToken { token -> api.beginIceRestart(token, callId) }
            }
            activeRestartId = begin.restartId
            activeGeneration = begin.generation
            weOwnCurrentRestart = true
            val deferred = CompletableDeferred<Boolean>()
            restartAnswerDeferred = deferred
            engine?.setRestartIdentity(begin.restartId, begin.generation)
            engine?.restartIce(
                restartId = begin.restartId,
                generation = begin.generation,
                onLocalDescription = { sdpOffer ->
                    scope.launch {
                        runCatching {
                            tokens.withToken { token ->
                                api.iceRestart(token, callId, IceRestartOfferRequest(begin.restartId, begin.generation, sdpOffer))
                            }
                        }
                    }
                },
                onIceCandidate = ::onLocalIce,
                onConnected = {},
                onFailed = { deferred.complete(false) },
            )
            withTimeoutOrNull(10000) { deferred.await() }
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            // Do not terminate a healthy call on refresh failure.
        } finally {
            isRestarting = false
            restartAnswerDeferred = null
            weOwnCurrentRestart = false
        }
    }

    private fun parseEpochMillis(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        return try {
            java.time.Instant.parse(iso).toEpochMilli()
        } catch (_: Exception) {
            null
        }
    }

    private fun errorResFor(error: Exception): Int = when {
        error is ApiException && error.statusCode == 401 -> R.string.error_session_expired
        error is ApiException && error.statusCode == 503 -> R.string.error_calls_disabled
        error is ApiException -> R.string.error_call_failed
        else -> R.string.error_network
    }

    private fun onSocketEvent(event: ChatSocketEvent) {
        when (event) {
            is ChatSocketEvent.Connected -> {
                // Do not claim recovery success on reconnect; only keep state.
                if (isRestarting) {
                    _isReconnecting.value = true
                }
            }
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
                handledRemoteCandidates.clear()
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
                // Reject every lower generation.
                if (event.generation != null && event.generation < activeGeneration) return
                // During an active restart, negotiation identity is required.
                if (isRestarting) {
                    if (event.restartId == null || event.generation == null) return
                    if (event.restartId != activeRestartId || event.generation != activeGeneration) return
                } else {
                    if (event.generation != null && event.generation != activeGeneration && activeGeneration != 0L) return
                }
                // Deduplicate by generation, candidate, sdpMid, mLineIndex.
                val dedupKey = "${event.generation ?: 0}|${event.candidate}|${event.sdpMid}|${event.sdpMLineIndex}"
                if (dedupKey in handledRemoteCandidates) return
                handledRemoteCandidates.add(dedupKey)
                val candidate = IceCandidateDto(
                    candidate = event.candidate,
                    sdpMid = event.sdpMid,
                    sdpMLineIndex = event.sdpMLineIndex,
                    restartId = event.restartId,
                    generation = event.generation,
                )
                val eng = engine
                if (eng == null) pendingRemoteIce += candidate else eng.addIceCandidate(candidate)
            }
            is ChatSocketEvent.CallIceRestart -> {
                if (session?.callId != event.callId) return
                // Reject lower generations; never move activeGeneration backwards.
                if (event.generation < activeGeneration) return
                // Exact duplicate of already handled negotiation: do not negotiate again.
                if (event.restartId == lastHandledRestartId && event.generation == lastHandledGeneration) {
                    if (restartOfferProcessed) return
                }
                // Conflicting restart id for same generation: reject.
                if (event.generation == activeGeneration && activeRestartId != null &&
                    activeRestartId != event.restartId) return
                val restartId = event.restartId
                val generation = event.generation
                activeRestartId = restartId
                activeGeneration = generation
                lastHandledRestartId = restartId
                lastHandledGeneration = generation
                isRestarting = true
                _isReconnecting.value = true
                restartOfferProcessed = false
                engine?.setRestartIdentity(restartId, generation)
                if (recoveryIceConnectedDeferred == null) {
                    recoveryIceConnectedDeferred = CompletableDeferred()
                }
                if (lastIceState == PeerConnection.IceConnectionState.CONNECTED ||
                    lastIceState == PeerConnection.IceConnectionState.COMPLETED) {
                    recoveryIceConnectedDeferred?.complete(true)
                }
                if (!restartOfferProcessed) {
                    restartOfferProcessed = true
                    try {
                        engine?.acceptOffer(
                            sdpOffer = event.sdpOffer,
                            onLocalDescription = { sdpAnswer ->
                                // Ignore stale callbacks from a superseded attempt.
                                if (activeRestartId != restartId || activeGeneration != generation) return@acceptOffer
                                scope.launch {
                                    runCatching {
                                        tokens.withToken { token ->
                                            api.iceRestartAnswer(
                                                token,
                                                event.callId,
                                                IceRestartAnswerRequest(restartId, generation, sdpAnswer),
                                            )
                                        }
                                    }
                                }
                            },
                            onIceCandidate = ::onLocalIce,
                            onConnected = {},
                            onFailed = { onResponderRestartFailed(restartId, generation) },
                        )
                    } catch (_: Exception) {
                        onResponderRestartFailed(restartId, generation)
                    }
                }
            }
            is ChatSocketEvent.CallIceRestartAnswered -> {
                if (session?.callId != event.callId) return
                if (event.generation < activeGeneration) return
                if (event.restartId != activeRestartId || event.generation != activeGeneration) return
                if (restartAnswerApplied) return
                restartAnswerApplied = true
                val deferred = restartAnswerDeferred
                if (recoveryIceConnectedDeferred == null) {
                    recoveryIceConnectedDeferred = CompletableDeferred()
                }
                if (lastIceState == PeerConnection.IceConnectionState.CONNECTED ||
                    lastIceState == PeerConnection.IceConnectionState.COMPLETED) {
                    recoveryIceConnectedDeferred?.complete(true)
                }
                engine?.setRemoteDescription(
                    event.sdpAnswer,
                    onSuccess = { deferred?.complete(true) },
                    onFailure = { deferred?.complete(false) },
                ) ?: deferred?.complete(false)
            }
            else -> Unit
        }
    }

    private companion object {
        const val VIDEO = "VIDEO"
        const val DEFAULT_RINGING_TIMEOUT_MS = 40_000L
        const val MAX_COMPLETED_ACTIONS = 32
        const val MAX_TURN_REFRESH_RETRIES = 3
        val TERMINAL_CALL_STATUSES = setOf(403, 404, 409)
    }
}
