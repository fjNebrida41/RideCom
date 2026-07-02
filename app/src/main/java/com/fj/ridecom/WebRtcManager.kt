package com.fj.ridecom

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnection.IceServer
import org.webrtc.PeerConnection.Observer
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.audio.JavaAudioDeviceModule

class WebRtcManager(
    private val context: Context,
    private val onStatus: (String) -> Unit,
    private val onRemoteMicLevel: (Int) -> Unit,
    private val onRemoteMuteStatus: (Boolean) -> Unit = {},
    private val onRemoteTrackReady: (Int) -> Unit = {},
    private val onMusicCommand: (action: String, index: Int, positionMs: Int, volume: Float) -> Unit = { _, _, _, _ -> },
    private val onDuckingSettings: (enabled: Boolean, threshold: Int, factor: Float) -> Unit = { _, _, _ -> },
    private val onPlaybackSync: (JSONObject) -> Unit = {},
    private val onPlaybackSyncAck: (JSONObject) -> Unit = {},
    private val onMusicChannelReady: (JSONObject) -> Unit = {},
    private val onHeartbeat: () -> Unit = {}
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    private var peerConnectionFactory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null

    private var audioSource: AudioSource? = null
    private var localAudioTrack: AudioTrack? = null

    private var localSignaling: LocalSignalingManager? = null

    private val pendingIceCandidates = mutableListOf<IceCandidate>()

    private var isStarted = false
    private var isHostMode = false

    private var hostIpAddress: String? = null

    private var reconnectCount = 0
    private val maxReconnectAttempts = 5
    private var isReconnecting = false
    private var reconnectRunnable: Runnable? = null
    
    private var sessionId: String? = null

    private var heartbeatRunnable: Runnable? = null
    private var lastHeartbeatReceived = 0L
    private val heartbeatInterval = 3000L
    private val heartbeatTimeout = 12000L

    fun startAsHost(force: Boolean = false) {
        if (isStarted && isHostMode && !force) return
        
        if (!force) {
            reconnectCount = 0
            isReconnecting = false
            sessionId = System.currentTimeMillis().toString()
        }
        
        isStarted = true
        isHostMode = true

        emitStatus("Connecting")

        // Close old connection before creating a new one
        closePeerConnection()
        setupPeerConnection()

        if (localSignaling == null || force) {
            localSignaling?.stop()
            localSignaling = LocalSignalingManager(
                onStatus = { status ->
                    if (status.contains("error", ignoreCase = true) || status.contains("closed", ignoreCase = true)) {
                        handleDisconnection("Signaling Error: $status")
                    }
                },
                onConnected = {
                    createOffer()
                },
                onMessage = { message ->
                    handleSignalMessage(message)
                }
            )
            localSignaling?.startServer()
        }
    }

    fun startAsJoiner(hostIp: String, force: Boolean = false) {
        if (isStarted && !isHostMode && hostIpAddress == hostIp && !force) return
        
        if (!force) {
            reconnectCount = 0
            isReconnecting = false
            sessionId = System.currentTimeMillis().toString()
        }
        
        isStarted = true
        isHostMode = false
        hostIpAddress = hostIp

        emitStatus("Connecting")

        // Close old connection before creating a new one
        closePeerConnection()
        setupPeerConnection()

        if (localSignaling == null || force) {
            localSignaling?.stop()
            localSignaling = LocalSignalingManager(
                onStatus = { status ->
                    if (status.contains("error", ignoreCase = true) || status.contains("closed", ignoreCase = true)) {
                        handleDisconnection("Signaling Error: $status")
                    }
                },
                onConnected = {
                },
                onMessage = { message ->
                    handleSignalMessage(message)
                }
            )
            localSignaling?.connectToServer(hostIp)
        }
    }

    private fun setupPeerConnection() {
        initializeFactory()

        val rtcConfig = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            iceTransportsType = PeerConnection.IceTransportsType.ALL
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }

        peerConnection = peerConnectionFactory?.createPeerConnection(
            rtcConfig,
            object : Observer {
                override fun onSignalingChange(state: PeerConnection.SignalingState?) {}

                override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                    when (state) {
                        PeerConnection.IceConnectionState.CHECKING -> {
                            emitStatus("Connecting")
                        }

                        PeerConnection.IceConnectionState.CONNECTED,
                        PeerConnection.IceConnectionState.COMPLETED -> {
                            emitStatus("Connected")
                            reconnectCount = 0
                            isReconnecting = false
                            reconnectRunnable?.let { mainHandler.removeCallbacks(it) }
                            reconnectRunnable = null
                            startHeartbeat()
                        }

                        PeerConnection.IceConnectionState.FAILED -> {
                            handleDisconnection("Failed")
                        }

                        PeerConnection.IceConnectionState.DISCONNECTED -> {
                            handleDisconnection("Disconnected")
                        }

                        PeerConnection.IceConnectionState.CLOSED -> {
                            handleDisconnection("Disconnected")
                        }

                        else -> {}
                    }
                }

                override fun onIceConnectionReceivingChange(receiving: Boolean) {}

                override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}

                override fun onIceCandidate(candidate: IceCandidate?) {
                    if (candidate != null) {
                        sendIceCandidate(candidate)
                    }
                }

                override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
                override fun onAddStream(stream: MediaStream?) {}
                override fun onRemoveStream(stream: MediaStream?) {}
                override fun onDataChannel(dataChannel: DataChannel?) {}
                override fun onRenegotiationNeeded() {}

                override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                    val track = receiver?.track()
                    if (track is AudioTrack) {
                        // Boost the incoming voice volume to make it hear louder
                        track.setVolume(1.5)
                    }
                }
            }
        )

        createAudioTrack()
    }

    private fun initializeFactory() {
        if (peerConnectionFactory != null) return

        val initializationOptions = PeerConnectionFactory.InitializationOptions
            .builder(context)
            .createInitializationOptions()

        PeerConnectionFactory.initialize(initializationOptions)

        val audioDeviceModule = JavaAudioDeviceModule.builder(context)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setSampleRate(48000)
            .createAudioDeviceModule()

        peerConnectionFactory = PeerConnectionFactory.builder()
            .setOptions(PeerConnectionFactory.Options())
            .setAudioDeviceModule(audioDeviceModule)
            .createPeerConnectionFactory()
    }

    private fun createAudioTrack() {
        val audioConstraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", "true"))
        }

        audioSource = peerConnectionFactory?.createAudioSource(audioConstraints)
        localAudioTrack = peerConnectionFactory?.createAudioTrack("local_audio_track", audioSource)

        localAudioTrack?.setEnabled(true)
        peerConnection?.addTrack(localAudioTrack, listOf("ridecom_audio"))
    }

    private fun createOffer() {
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
        }

        peerConnection?.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(description: SessionDescription?) {
                if (description == null) {
                    emitStatus("Failed to create offer")
                    return
                }

                peerConnection?.setLocalDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        val mangledSdp = mangleSdp(description.description)
                        val message = JSONObject()
                            .put("type", "offer")
                            .put("sdp", mangledSdp)
                            .put("sessionId", sessionId)

                        localSignaling?.send(message)
                    }

                    override fun onSetFailure(error: String?) {
                    }
                }, description)
            }

            override fun onCreateFailure(error: String?) {
            }
        }, constraints)
    }

    private fun createAnswer() {
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
        }

        peerConnection?.createAnswer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(description: SessionDescription?) {
                if (description == null) {
                    emitStatus("Failed to create answer")
                    return
                }

                peerConnection?.setLocalDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        val mangledSdp = mangleSdp(description.description)
                        val message = JSONObject()
                            .put("type", "answer")
                            .put("sdp", mangledSdp)
                            .put("sessionId", sessionId)

                        localSignaling?.send(message)
                    }

                    override fun onSetFailure(error: String?) {
                    }
                }, description)
            }

            override fun onCreateFailure(error: String?) {
            }
        }, constraints)
    }

    private fun handleSignalMessage(message: JSONObject) {
        val msgSessionId = message.optString("sessionId")
        val type = message.optString("type")

        if (type != "offer" && type != "answer" && sessionId != null && msgSessionId != sessionId) {
            return
        }
        
        // Update sessionId for initial handshake if we are joiner receiving offer
        if (type == "offer" && !isHostMode) {
            sessionId = msgSessionId
        }

        when (type) {
            "offer" -> {
                val sdp = message.optString("sdp")

                val offer = SessionDescription(
                    SessionDescription.Type.OFFER,
                    sdp
                )

                peerConnection?.setRemoteDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        flushPendingIceCandidates()
                        createAnswer()
                    }

                    override fun onSetFailure(error: String?) {
                    }
                }, offer)
            }

            "answer" -> {
                val sdp = message.optString("sdp")

                val answer = SessionDescription(
                    SessionDescription.Type.ANSWER,
                    sdp
                )

                peerConnection?.setRemoteDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        flushPendingIceCandidates()
                    }

                    override fun onSetFailure(error: String?) {
                    }
                }, answer)
            }

            "candidate" -> {
                val candidate = IceCandidate(
                    message.optString("sdpMid"),
                    message.optInt("sdpMLineIndex"),
                    message.optString("candidate")
                )

                if (peerConnection?.remoteDescription == null) {
                    pendingIceCandidates.add(candidate)
                } else {
                    peerConnection?.addIceCandidate(candidate)
                }
            }

            "micLevel" -> {
                val level = message.optInt("level", 0)
                mainHandler.post {
                    onRemoteMicLevel(level)
                }
            }

            "musicCommand" -> {
                val action = message.optString("action")
                val index = message.optInt("index", 0)
                val positionMs = message.optInt("positionMs", 0)
                val volume = message.optDouble("volume", 1.0).toFloat()

                mainHandler.post {
                    onMusicCommand(action, index, positionMs, volume)
                }
            }

            "muteStatus" -> {
                val muted = message.optBoolean("muted", false)
                mainHandler.post {
                    onRemoteMuteStatus(muted)
                }
            }

            "duckingSettings" -> {
                val enabled = message.optBoolean("enabled", true)
                val threshold = message.optInt("threshold", 15)
                val factor = message.optDouble("factor", 0.05).toFloat()
                mainHandler.post {
                    onDuckingSettings(enabled, threshold, factor)
                }
            }

            "trackReady" -> {
                val index = message.optInt("index", 0)
                mainHandler.post {
                    onRemoteTrackReady(index)
                }
            }

            "peerLeft" -> {
                emitStatus("Peer left session")
                isStarted = false
                isReconnecting = false
                reconnectRunnable?.let { mainHandler.removeCallbacks(it) }
                reconnectRunnable = null
                stopHeartbeat()
                closePeerConnection()
            }

            "heartbeat" -> {
                lastHeartbeatReceived = System.currentTimeMillis()
                onHeartbeat()
            }

            "playbackSync" -> {
                mainHandler.post { onPlaybackSync(message) }
            }

            "playbackSyncAck" -> {
                mainHandler.post { onPlaybackSyncAck(message) }
            }

            "musicChannelReady" -> {
                mainHandler.post { onMusicChannelReady(message) }
            }

            "syncRequest" -> {
                println("WebRtcManager: Received syncRequest from peer")
                mainHandler.post { 
                    onPlaybackSyncAck(message)
                }
            }
        }
    }

    private fun startHeartbeat() {
        stopHeartbeat()
        lastHeartbeatReceived = System.currentTimeMillis()
        heartbeatRunnable = object : Runnable {
            override fun run() {
                if (!isStarted || peerConnection == null) return
                
                // Send heartbeat
                val message = JSONObject()
                    .put("type", "heartbeat")
                    .put("sessionId", sessionId)
                localSignaling?.send(message)

                // Check timeout
                if (System.currentTimeMillis() - lastHeartbeatReceived > heartbeatTimeout) {
                    handleDisconnection("Heartbeat Timeout")
                } else {
                    mainHandler.postDelayed(this, heartbeatInterval)
                }
            }
        }
        mainHandler.post(heartbeatRunnable!!)
    }

    private fun stopHeartbeat() {
        heartbeatRunnable?.let { mainHandler.removeCallbacks(it) }
        heartbeatRunnable = null
    }



    private fun flushPendingIceCandidates() {
        pendingIceCandidates.forEach { candidate ->
            peerConnection?.addIceCandidate(candidate)
        }

        pendingIceCandidates.clear()
    }

    private fun sendIceCandidate(candidate: IceCandidate) {
        val message = JSONObject()
            .put("type", "candidate")
            .put("sdpMid", candidate.sdpMid)
            .put("sdpMLineIndex", candidate.sdpMLineIndex)
            .put("candidate", candidate.sdp)
            .put("sessionId", sessionId)

        localSignaling?.send(message)
    }

    private fun mangleSdp(sdp: String): String {
        return sdp.replace("useinbandfec=1", "useinbandfec=1;minptime=10;ptime=10")
    }

    fun sendMicLevel(level: Int) {
        val message = JSONObject()
            .put("type", "micLevel")
            .put("level", level)
            .put("sessionId", sessionId)

        localSignaling?.send(message)
    }

    fun sendMuteStatus(muted: Boolean) {
        val message = JSONObject()
            .put("type", "muteStatus")
            .put("muted", muted)
            .put("sessionId", sessionId)

        localSignaling?.send(message)
    }

    fun sendMusicCommand(action: String, index: Int = 0, positionMs: Int = 0, volume: Float = 1.0f) {
        val message = JSONObject()
            .put("type", "musicCommand")
            .put("action", action)
            .put("index", index)
            .put("positionMs", positionMs)
            .put("volume", volume.toDouble())
            .put("sessionId", sessionId)

        localSignaling?.send(message)
    }

    fun sendDuckingSettings(enabled: Boolean, threshold: Int, factor: Float) {
        val message = JSONObject()
            .put("type", "duckingSettings")
            .put("enabled", enabled)
            .put("threshold", threshold)
            .put("factor", factor.toDouble())
            .put("sessionId", sessionId)

        localSignaling?.send(message)
    }

    fun sendTrackReady(index: Int) {
        val message = JSONObject()
            .put("type", "trackReady")
            .put("index", index)
            .put("sessionId", sessionId)

        localSignaling?.send(message)
    }

    fun sendPeerLeft() {
        val message = JSONObject()
            .put("type", "peerLeft")
            .put("sessionId", sessionId)

        localSignaling?.send(message)
        stopHeartbeat()
    }

    fun sendPlaybackSync(trackIndex: Int, positionMs: Int, state: String, volume: Float, queueSize: Int, hasSelectedTrack: Boolean) {
        val message = JSONObject()
            .put("type", "playbackSync")
            .put("sessionId", sessionId)
            .put("trackIndex", trackIndex)
            .put("positionMs", positionMs)
            .put("state", state)
            .put("volume", volume.toDouble())
            .put("queueSize", queueSize)
            .put("hasSelectedTrack", hasSelectedTrack)
            .put("timestamp", System.currentTimeMillis())
        
        localSignaling?.send(message)
    }

    fun sendMusicChannelReady() {
        val message = JSONObject()
            .put("type", "musicChannelReady")
            .put("sessionId", sessionId)
            .put("timestamp", System.currentTimeMillis())
        
        localSignaling?.send(message)
    }

    fun sendPlaybackSyncAck(trackIndex: Int, appliedState: String, positionMs: Int, hasTrackFile: Boolean) {
        val message = JSONObject()
            .put("type", "playbackSyncAck")
            .put("sessionId", sessionId)
            .put("trackIndex", trackIndex)
            .put("appliedState", appliedState)
            .put("positionMs", positionMs)
            .put("hasTrackFile", hasTrackFile)
            .put("timestamp", System.currentTimeMillis())
        
        localSignaling?.send(message)
    }

    fun sendSyncRequest() {
        val message = JSONObject()
            .put("type", "syncRequest")
            .put("sessionId", sessionId)
            .put("timestamp", System.currentTimeMillis())
        localSignaling?.send(message)
    }

    private fun handleDisconnection(status: String) {
        if (isStarted && !isReconnecting) {
            attemptReconnection()
        } else if (!isStarted && !isReconnecting) {
            emitStatus(status)
        }
    }

    private fun attemptReconnection() {
        if (!isStarted || isReconnecting) return

        isReconnecting = true
        reconnectCount = 0
        emitStatus("Reconnecting")
        scheduleNextReconnectAttempt()
    }

    private fun scheduleNextReconnectAttempt() {
        if (!isStarted || !isReconnecting) return

        if (reconnectCount >= maxReconnectAttempts) {
            isReconnecting = false
            emitStatus("Reconnect Failed")
            return
        }

        reconnectCount++

        reconnectRunnable = Runnable {
            if (!isStarted || !isReconnecting) return@Runnable

            if (isHostMode) {
                startAsHost(force = true)
            } else {
                hostIpAddress?.let {
                    startAsJoiner(it, force = true)
                } ?: run {
                    isReconnecting = false
                    emitStatus("Reconnect Failed")
                    return@Runnable
                }
            }

            // Give this attempt time to connect.
            mainHandler.postDelayed({
                if (isStarted && isReconnecting) {
                    scheduleNextReconnectAttempt()
                }
            }, 3000)
        }

        mainHandler.postDelayed(reconnectRunnable!!, 3000)
    }

    fun mute(muted: Boolean) {
        localAudioTrack?.setEnabled(!muted)
    }

    private fun closePeerConnection() {
        try {
            localAudioTrack?.dispose()
        } catch (_: Exception) {
        }
        try {
            audioSource?.dispose()
        } catch (_: Exception) {
        }
        try {
            peerConnection?.close()
            peerConnection?.dispose()
        } catch (_: Exception) {
        }
        localAudioTrack = null
        audioSource = null
        peerConnection = null
        pendingIceCandidates.clear()
    }

    fun dispose() {
        isStarted = false
        isReconnecting = false
        reconnectCount = 0
        reconnectRunnable?.let { mainHandler.removeCallbacks(it) }
        reconnectRunnable = null
        stopHeartbeat()

        try {
            localSignaling?.stop()
        } catch (_: Exception) {
        }
        localSignaling = null

        closePeerConnection()

        emitStatus("Disconnected")
    }

    private fun emitStatus(message: String) {
        mainHandler.post {
            onStatus(message)
        }
    }
}

open class SimpleSdpObserver : SdpObserver {
    override fun onCreateSuccess(description: SessionDescription?) {}
    override fun onSetSuccess() {}
    override fun onCreateFailure(error: String?) {}
    override fun onSetFailure(error: String?) {}
}