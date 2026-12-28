package com.nemotex.app.data.call

import android.content.Context
import com.nemotex.app.data.remote.IceCandidateDto
import com.nemotex.app.data.remote.IceServerDto
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RendererCommon
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.SurfaceViewRenderer
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.AudioDeviceModule
import org.webrtc.audio.JavaAudioDeviceModule

class WebRtcCallEngine(private val context: Context) : CallMediaEngine {
    private var eglBase: EglBase? = null
    private var audioDeviceModule: AudioDeviceModule? = null
    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var videoCapturer: VideoCapturer? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var remoteVideoTrack: VideoTrack? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var localRenderer: SurfaceViewRenderer? = null
    private var remoteRenderer: SurfaceViewRenderer? = null
    private var localRendererReady = false
    private var remoteRendererReady = false
    private var onIceCandidate: ((IceCandidateDto) -> Unit)? = null
    private var onFailed: (() -> Unit)? = null
    private var onIceStateChanged: ((PeerConnection.IceConnectionState) -> Unit)? = null
    private var currentRestartId: String? = null
    private var currentGeneration: Long? = null
    private val tracker = IceNegotiationTracker()

    override fun prepare(iceServers: List<IceServerDto>, video: Boolean) {
        initFactoryIfNeeded()
        tracker.reset()
        localRendererReady = false
        remoteRendererReady = false
        currentRestartId = null
        currentGeneration = null

        val egl = EglBase.create()
        eglBase = egl
        val adm = JavaAudioDeviceModule.builder(context)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .createAudioDeviceModule()
        audioDeviceModule = adm
        val peerFactory = PeerConnectionFactory.builder()
            .setAudioDeviceModule(adm)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
        factory = peerFactory

        val rtcServers = iceServers.map { server ->
            val builder = PeerConnection.IceServer.builder(server.urls)
            server.username?.let { builder.setUsername(it) }
            server.credential?.let { builder.setPassword(it) }
            builder.createIceServer()
        }
        val config = PeerConnection.RTCConfiguration(rtcServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }
        val pc = peerFactory.createPeerConnection(config, peerObserver)
            ?: throw IllegalStateException("Could not create the WebRTC connection")
        peerConnection = pc

        val aSource = peerFactory.createAudioSource(MediaConstraints())
        audioSource = aSource
        val aTrack = peerFactory.createAudioTrack("audio0", aSource)
        audioTrack = aTrack
        pc.addTrack(aTrack, listOf("stream0"))

        if (video) addVideoTrack(peerFactory, pc)
    }

    private fun addVideoTrack(peerFactory: PeerConnectionFactory, pc: PeerConnection) {
        val enumerator = Camera2Enumerator(context)
        val deviceName = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
            ?: enumerator.deviceNames.firstOrNull()
            ?: return
        val capturer = enumerator.createCapturer(deviceName, null) ?: return
        videoCapturer = capturer
        val source = peerFactory.createVideoSource(capturer.isScreencast)
        videoSource = source
        val helper = SurfaceTextureHelper.create("WebRtcCapture", eglBase?.eglBaseContext)
        surfaceTextureHelper = helper
        capturer.initialize(helper, context, source.capturerObserver)
        capturer.startCapture(1280, 720, 30)
        val track = peerFactory.createVideoTrack("video0", source)
        videoTrack = track
        pc.addTrack(track, listOf("stream0"))
        bindLocalRenderer()
    }

    override fun createOffer(
        onLocalDescription: (String) -> Unit,
        onIceCandidate: (IceCandidateDto) -> Unit,
        onConnected: () -> Unit,
        onFailed: () -> Unit,
    ) {
        setCallbacks(onIceCandidate, onFailed)
        val identityRestartId = currentRestartId
        val identityGeneration = currentGeneration
        tracker.beginRemoteNegotiation(identityRestartId, identityGeneration)
        val pc = peerConnection ?: throw IllegalStateException("Call is not prepared")
        pc.createOffer(
            object : SimpleSdpObserver() {
                override fun onCreateSuccess(description: SessionDescription?) {
                    if (description == null) return
                    pc.setLocalDescription(
                        object : SimpleSdpObserver() {
                            override fun onSetSuccess() {
                                val flushed = tracker.onLocalDescription(description.description, identityRestartId, identityGeneration)
                                flushed.forEach { candidate -> onIceCandidate?.invoke(candidate) }
                                onLocalDescription(description.description)
                            }

                            override fun onSetFailure(error: String?) {
                                tracker.onLocalDescriptionFailed(description.description)
                                onFailed()
                            }
                        },
                        description,
                    )
                }

                override fun onCreateFailure(error: String?) {
                    onFailed()
                }
            },
            MediaConstraints(),
        )
    }

    override fun acceptOffer(
        sdpOffer: String,
        onLocalDescription: (String) -> Unit,
        onIceCandidate: (IceCandidateDto) -> Unit,
        onConnected: () -> Unit,
        onFailed: () -> Unit,
    ) {
        setCallbacks(onIceCandidate, onFailed)
        val identityRestartId = currentRestartId
        val identityGeneration = currentGeneration
        tracker.beginRemoteNegotiation(identityRestartId, identityGeneration)
        val pc = peerConnection ?: throw IllegalStateException("Call is not prepared")
        pc.setRemoteDescription(
            object : SimpleSdpObserver() {
                override fun onSetSuccess() {
                    val queued = tracker.onRemoteDescriptionInstalled(identityRestartId, identityGeneration)
                    attachRemoteVideo(pc)
                    queued.forEach { addCandidateNow(it) }
                    pc.createAnswer(
                        object : SimpleSdpObserver() {
                            override fun onCreateSuccess(description: SessionDescription?) {
                                if (description == null) return
                                pc.setLocalDescription(
                                    object : SimpleSdpObserver() {
                                        override fun onSetSuccess() {
                                            val flushed = tracker.onLocalDescription(description.description, identityRestartId, identityGeneration)
                                            flushed.forEach { candidate -> onIceCandidate?.invoke(candidate) }
                                            onLocalDescription(description.description)
                                        }

                                        override fun onSetFailure(error: String?) {
                                            tracker.onLocalDescriptionFailed(description.description)
                                            onFailed()
                                        }
                                    },
                                    description,
                                )
                            }

                            override fun onCreateFailure(error: String?) {
                                onFailed()
                            }
                        },
                        MediaConstraints(),
                    )
                }

                override fun onSetFailure(error: String?) {
                    tracker.onRemoteDescriptionFailed(identityRestartId, identityGeneration)
                    onFailed()
                }
            },
            SessionDescription(SessionDescription.Type.OFFER, sdpOffer),
        )
    }

    override fun setRemoteDescription(
        sdpAnswer: String,
        onSuccess: () -> Unit,
        onFailure: () -> Unit,
    ) {
        val pc = peerConnection ?: run {
            onFailure()
            return
        }
        val identityRestartId = currentRestartId
        val identityGeneration = currentGeneration
        tracker.beginRemoteNegotiation(identityRestartId, identityGeneration)
        pc.setRemoteDescription(
            object : SimpleSdpObserver() {
                override fun onSetSuccess() {
                    val queued = tracker.onRemoteDescriptionInstalled(identityRestartId, identityGeneration)
                    attachRemoteVideo(pc)
                    queued.forEach { addCandidateNow(it) }
                    onSuccess()
                }

                override fun onSetFailure(error: String?) {
                    tracker.onRemoteDescriptionFailed(identityRestartId, identityGeneration)
                    onFailed?.invoke()
                    onFailure()
                }
            },
            SessionDescription(SessionDescription.Type.ANSWER, sdpAnswer),
        )
    }

    override fun addIceCandidate(candidate: IceCandidateDto) {
        when (tracker.addRemoteCandidate(candidate)) {
            IceNegotiationTracker.RemoteCandidateResult.APPLY_NOW -> addCandidateNow(candidate)
            IceNegotiationTracker.RemoteCandidateResult.QUEUED -> Unit
            IceNegotiationTracker.RemoteCandidateResult.DUPLICATE -> Unit
            IceNegotiationTracker.RemoteCandidateResult.IGNORED -> Unit
        }
    }

    override fun setMuted(muted: Boolean) {
        audioTrack?.setEnabled(!muted)
    }

    override fun setIceStateListener(listener: ((PeerConnection.IceConnectionState) -> Unit)?) {
        onIceStateChanged = listener
    }

    override fun setRestartIdentity(restartId: String?, generation: Long?) {
        currentRestartId = restartId
        currentGeneration = generation
    }

    override fun restartIce(
        restartId: String,
        generation: Long,
        onLocalDescription: (String) -> Unit,
        onIceCandidate: (IceCandidateDto) -> Unit,
        onConnected: () -> Unit,
        onFailed: () -> Unit,
    ) {
        setCallbacks(onIceCandidate, onFailed)
        currentRestartId = restartId
        currentGeneration = generation
        tracker.beginRemoteNegotiation(restartId, generation)
        val pc = peerConnection ?: throw IllegalStateException("Call is not prepared")
        pc.restartIce()
        pc.createOffer(
            object : SimpleSdpObserver() {
                override fun onCreateSuccess(description: SessionDescription?) {
                    if (description == null) return
                    pc.setLocalDescription(
                        object : SimpleSdpObserver() {
                            override fun onSetSuccess() {
                                val flushed = tracker.onLocalDescription(description.description, restartId, generation)
                                flushed.forEach { candidate -> onIceCandidate?.invoke(candidate) }
                                onLocalDescription(description.description)
                            }

                            override fun onSetFailure(error: String?) {
                                tracker.onLocalDescriptionFailed(description.description)
                                onFailed()
                            }
                        },
                        description,
                    )
                }

                override fun onCreateFailure(error: String?) {
                    onFailed()
                }
            },
            MediaConstraints(),
        )
    }

    override fun applyIceServers(iceServers: List<IceServerDto>): Boolean {
        val pc = peerConnection ?: return false
        val rtcServers = iceServers.map { server ->
            val builder = PeerConnection.IceServer.builder(server.urls)
            server.username?.let { builder.setUsername(it) }
            server.credential?.let { builder.setPassword(it) }
            builder.createIceServer()
        }
        val config = PeerConnection.RTCConfiguration(rtcServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
        }
        return pc.setConfiguration(config)
    }

    fun attachRenderers(local: SurfaceViewRenderer?, remote: SurfaceViewRenderer?) {
        if (localRenderer !== local) {
            localRenderer?.let { old -> runCatching { videoTrack?.removeSink(old) } }
            localRenderer = local
            localRendererReady = false
        }
        if (remoteRenderer !== remote) {
            remoteRenderer?.let { old -> runCatching { remoteVideoTrack?.removeSink(old) } }
            remoteRenderer = remote
            remoteRendererReady = false
        }
        bindLocalRenderer()
        bindRemoteRenderer()
    }

    override fun release() {
        runCatching { videoCapturer?.stopCapture() }
        runCatching { videoCapturer?.dispose() }
        videoCapturer = null
        videoTrack?.let { track ->
            localRenderer?.let { runCatching { track.removeSink(it) } }
            runCatching { track.dispose() }
        }
        videoTrack = null
        remoteVideoTrack?.let { track -> remoteRenderer?.let { runCatching { track.removeSink(it) } } }
        remoteVideoTrack = null
        runCatching { videoSource?.dispose() }
        videoSource = null
        runCatching { surfaceTextureHelper?.dispose() }
        surfaceTextureHelper = null
        runCatching { audioTrack?.dispose() }
        audioTrack = null
        runCatching { audioSource?.dispose() }
        audioSource = null
        peerConnection?.let { pc ->
            runCatching { pc.close() }
            runCatching { pc.dispose() }
        }
        peerConnection = null
        eglBase?.let { egl -> runCatching { egl.release() } }
        eglBase = null
        factory?.let { pf -> runCatching { pf.dispose() } }
        factory = null
        audioDeviceModule?.let { adm -> runCatching { adm.release() } }
        audioDeviceModule = null
        onIceCandidate = null
        onFailed = null
        currentRestartId = null
        currentGeneration = null
        tracker.reset()
        localRenderer = null
        remoteRenderer = null
        localRendererReady = false
        remoteRendererReady = false
    }

    private fun setCallbacks(
        onIceCandidate: (IceCandidateDto) -> Unit,
        onFailed: () -> Unit,
    ) {
        this.onIceCandidate = onIceCandidate
        this.onFailed = onFailed
    }

    private fun addCandidateNow(candidate: IceCandidateDto) {
        peerConnection?.addIceCandidate(
            IceCandidate(candidate.sdpMid ?: "", candidate.sdpMLineIndex ?: 0, candidate.candidate),
        )
    }

    private fun attachRemoteVideo(pc: PeerConnection) {
        pc.receivers.forEach { receiver ->
            val track = receiver.track() as? VideoTrack ?: return@forEach
            remoteVideoTrack = track
            bindRemoteRenderer()
        }
    }

    private fun bindLocalRenderer() {
        val egl = eglBase ?: return
        val renderer = localRenderer ?: return
        if (!localRendererReady) {
            renderer.init(egl.eglBaseContext, null)
            renderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
            renderer.setMirror(true)
            localRendererReady = true
        }
        videoTrack?.let { track ->
            runCatching { track.removeSink(renderer) }
            track.addSink(renderer)
        }
    }

    private fun bindRemoteRenderer() {
        val egl = eglBase ?: return
        val renderer = remoteRenderer ?: return
        if (!remoteRendererReady) {
            renderer.init(egl.eglBaseContext, null)
            renderer.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL)
            remoteRendererReady = true
        }
        remoteVideoTrack?.let { track ->
            runCatching { track.removeSink(renderer) }
            track.addSink(renderer)
        }
    }

    private val peerObserver = object : PeerConnection.Observer {
        override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
            if (state != null) onIceStateChanged?.invoke(state)
            if (state == PeerConnection.IceConnectionState.FAILED) onFailed?.invoke()
        }

        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit
        override fun onIceCandidate(candidate: IceCandidate?) {
            candidate?.let {
                val dto = IceCandidateDto(
                    candidate = it.sdp,
                    sdpMid = it.sdpMid,
                    sdpMLineIndex = it.sdpMLineIndex,
                )
                tracker.tagLocalCandidate(dto)?.let { onIceCandidate?.invoke(it) }
            }
        }

        override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>?) = Unit
        override fun onAddStream(stream: MediaStream?) = Unit
        override fun onRemoveStream(stream: MediaStream?) = Unit
        override fun onDataChannel(channel: DataChannel?) = Unit
        override fun onRenegotiationNeeded() = Unit
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription?) = Unit
        override fun onSetSuccess() = Unit
        override fun onCreateFailure(error: String?) = Unit
        override fun onSetFailure(error: String?) = Unit
    }

    private companion object {
        var initialized = false
    }

    private fun initFactoryIfNeeded() {
        if (!initialized) {
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context)
                    .createInitializationOptions(),
            )
            initialized = true
        }
    }
}
