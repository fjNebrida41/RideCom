package com.fj.ridecom

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class VoiceState {
    Offline, Connecting, Connected, Reconnecting, Disconnected, ReconnectFailed
}

enum class PlaybackState {
    Stopped, Paused, Playing, WaitingForSync
}

data class PlaybackSnapshot(
    val trackIndex: Int,
    val positionMs: Int,
    val state: PlaybackState,
    val volume: Float,
    val timestamp: Long
)

data class RideSessionState(
    val voiceState: VoiceState = VoiceState.Offline,
    val playbackState: PlaybackState = PlaybackState.Stopped,
    val sessionId: String? = null,
    val peerPresent: Boolean = false
)

class MainActivity : ComponentActivity() {

    private val requestPermissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            // handled by UI refresh
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val settingsManager = SettingsManager(this)
        requestRequiredPermissions()
        setContent {
            val themeMode by settingsManager.themeModeFlow.collectAsState(initial = "dark")
            val darkTheme = when (themeMode) {
                "light" -> false
                "dark" -> true
                else -> isSystemInDarkTheme()
            }
            RideComTheme(darkTheme = darkTheme) {
                RideComApp(context = this, settingsManager = settingsManager, isDark = darkTheme)
            }
        }
    }

    private fun requestRequiredPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        requestPermissions.launch(permissions.toTypedArray())
    }
}

@Composable
fun RideComTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = Color(0xFF00E5FF),
            background = Color(0xFF0B0D11),
            surface = Color(0xFF161B22),
            onBackground = Color.White,
            onSurface = Color.White
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF00B8D4),
            background = Color(0xFFF5F5F5),
            surface = Color.White,
            onBackground = Color.Black,
            onSurface = Color.Black
        )
    }

    MaterialTheme(
        colorScheme = colorScheme,
        content = content
    )
}

@Composable
fun RideComApp(context: Context, settingsManager: SettingsManager, isDark: Boolean) {
    var currentScreen by remember { mutableStateOf("home") }

    if (currentScreen != "home") {
        BackHandler {
            currentScreen = "home"
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                if (isDark) {
                    Brush.linearGradient(
                        colors = listOf(
                            Color(0xFF0B0D11),
                            Color(0xFF161B22)
                        )
                    )
                } else {
                    Brush.linearGradient(
                        colors = listOf(
                            Color(0xFFF5F5F5),
                            Color(0xFFE0E0E0)
                        )
                    )
                }
            )
    ) {
        when (currentScreen) {
            "home" -> HomeScreen(
                onHost = { currentScreen = "host" },
                onJoin = { currentScreen = "join" }
            )
            "host" -> LocalIntercomScreen(
                context = context,
                role = "host",
                settingsManager = settingsManager,
                onBack = { currentScreen = "home" }
            )
            "join" -> LocalIntercomScreen(
                context = context,
                role = "joiner",
                settingsManager = settingsManager,
                onBack = { currentScreen = "home" }
            )
        }
    }
}

@Composable
fun HomeScreen(onHost: () -> Unit, onJoin: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(
                painter = painterResource(id = R.drawable.app_logo),
                contentDescription = null,
                modifier = Modifier.size(180.dp)
            )
            Spacer(modifier = Modifier.height(24.dp))
            Text(
                text = "RideCom",
                style = MaterialTheme.typography.displayMedium,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.onBackground
            )
            Text(
                text = "Local Rider Intercom",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f)
            )
            Spacer(modifier = Modifier.height(64.dp))
            
            GlassButton(
                onClick = onHost,
                icon = Icons.Rounded.SettingsRemote,
                text = "Host / Rider"
            )
            
            Spacer(modifier = Modifier.height(16.dp))
            
            GlassButton(
                onClick = onJoin,
                icon = Icons.Rounded.Group,
                text = "Join / Backride",
                isOutlined = true
            )
            
            Spacer(modifier = Modifier.height(48.dp))
            Text(
                text = "Connect via Hotspot for zero-latency voice chat.",
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.6f)
            )
        }
        Column(
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "© 2026 FJ Nebrida. All rights reserved.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.4f)
            )
            Text(
                text = "Created with Passion. v1.0.0",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.5f),
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
fun GlassButton(
    onClick: () -> Unit,
    icon: ImageVector,
    text: String,
    isOutlined: Boolean = false
) {
    val accentColor = MaterialTheme.colorScheme.primary
    Button(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (isOutlined) Color.Transparent else accentColor.copy(alpha = 0.1f))
            .border(
                1.dp,
                if (isOutlined) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f) else accentColor.copy(alpha = 0.4f),
                RoundedCornerShape(16.dp)
            ),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent,
            contentColor = if (isOutlined) MaterialTheme.colorScheme.onSurface else accentColor
        ),
        elevation = null
    ) {
        Icon(icon, contentDescription = null)
        Spacer(modifier = Modifier.width(12.dp))
        Text(text, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LocalIntercomScreen(context: Context, role: String, settingsManager: SettingsManager, onBack: () -> Unit) {
    BackHandler {
        onBack()
    }
    val isHost = role == "host"
    val scope = rememberCoroutineScope()
    val soundManager = remember { SoundManager() }
    
    var sessionState by remember { mutableStateOf(RideSessionState()) }
    
    var activeAudioDevice by remember { mutableStateOf(getIntercomAudioDevice(context)) }
    var micLevel by remember { mutableIntStateOf(0) }
    var remoteMicLevel by remember { mutableIntStateOf(0) }

    var webRtcManager by remember { mutableStateOf<WebRtcManager?>(null) }
    var musicShareManager by remember { mutableStateOf<MusicShareManager?>(null) }
    var micMonitor by remember { mutableStateOf<MicLevelMonitor?>(null) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var musicSelected by remember { mutableStateOf(false) }
    var musicTransferBusy by remember { mutableStateOf(false) }
    var transferProgressMessage by remember { mutableStateOf("") }
    var pendingHostPlay by remember { mutableStateOf(false) }
    var pendingHostPlayPositionMs by remember { mutableIntStateOf(0) }
    
    var playbackStatusText by remember { mutableStateOf("Off") }

    var showWaitButton by remember { mutableStateOf(false) }

    var signalStrength by remember { mutableIntStateOf(100) }

    // Persisted Settings State
    val baseMusicVolume by settingsManager.musicVolumeFlow.collectAsState(initial = 0.60f)
    val duckMicThreshold by settingsManager.micSensitivityFlow.collectAsState(initial = 15)
    val duckMusicVolumeFactor by settingsManager.duckedVolumeFactorFlow.collectAsState(initial = 0.05f)
    val isDuckingEnabled by settingsManager.duckingEnabledFlow.collectAsState(initial = true)
    val soundFeedbackEnabled by settingsManager.soundFeedbackEnabledFlow.collectAsState(initial = true)
    val themeMode by settingsManager.themeModeFlow.collectAsState(initial = "dark")

    // Music Player State
    var playerTrackIndex by remember { mutableIntStateOf(-1) }
    var currentQueueIndex by remember { mutableIntStateOf(0) }
    var musicDuration by remember { mutableIntStateOf(0) }
    var musicCurrentPosition by remember { mutableIntStateOf(0) }
    val musicQueue = remember { mutableStateListOf<Uri>() }
    val joinerLocalQueue = remember { mutableStateMapOf<Int, File>() }
    var tracksReadyCount by remember { mutableIntStateOf(0) }
    val hostReadyTracks = remember { mutableStateMapOf<Int, Boolean>() }

    // Host authoritative playback state
    var hostPlaybackTrackIndex by remember { mutableIntStateOf(currentQueueIndex) }
    var hostPlaybackPositionMs by remember { mutableIntStateOf(0) }
    var hostPlaybackVolume by remember { mutableFloatStateOf(baseMusicVolume) }

    var latestHostPlaybackSnapshot by remember { mutableStateOf<PlaybackSnapshot?>(null) }

    var lastHostVolume by remember { mutableStateOf<Float?>(0.6f) }

    var isMuted by remember { mutableStateOf(false) }
    var isRemoteMuted by remember { mutableStateOf(false) }

    val connected = sessionState.voiceState == VoiceState.Connected

    val isLocalTalking = micLevel >= duckMicThreshold && !isMuted
    val isRemoteTalking = remoteMicLevel >= duckMicThreshold && !isRemoteMuted

    val canAddToQueue = isHost && 
                        musicQueue.size < 5

    var isDucking by remember { mutableStateOf(false) }
    LaunchedEffect(micLevel, remoteMicLevel, sessionState.voiceState, duckMicThreshold, isDuckingEnabled, isMuted, isRemoteMuted) {
        if (!isDuckingEnabled) {
            isDucking = false
            return@LaunchedEffect
        }
        val shouldDuck = (isLocalTalking || isRemoteTalking) && connected
        if (shouldDuck) {
            isDucking = true
        } else {
            if (isDucking) {
                delay(500) // Wait for a short silence before restoring volume
            }
            isDucking = false
        }
    }
    val targetMusicVolume = if (isDucking) {
        (if (isHost) baseMusicVolume else (lastHostVolume ?: 0.6f)) * duckMusicVolumeFactor
    } else {
        if (isHost) baseMusicVolume else (lastHostVolume ?: 0.6f)
    }

    val displayedMusicVolume = if (isHost) {
        targetMusicVolume
    } else {
        lastHostVolume ?: 0.0f
    }

    LaunchedEffect(musicTransferBusy) {
        showWaitButton = musicTransferBusy
    }

    var isDisposed by remember { mutableStateOf(false) }

    DisposableEffect(context) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val callback = object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                if (isDisposed) return
                activeAudioDevice = getIntercomAudioDevice(context)
                useBluetoothForIntercom(context)
            }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                if (isDisposed) return
                activeAudioDevice = getIntercomAudioDevice(context)
                useBluetoothForIntercom(context)
            }
        }
        audioManager.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
        
        // Handle Audio Focus to recover Bluetooth after phone calls
        val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
            if (isDisposed) return@OnAudioFocusChangeListener
            if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
                useBluetoothForIntercom(context)
                activeAudioDevice = getIntercomAudioDevice(context)
            }
        }
        val focusRequest = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build()
        } else null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioManager.requestAudioFocus(focusRequest!!)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(focusChangeListener, AudioManager.STREAM_VOICE_CALL, AudioManager.AUDIOFOCUS_GAIN)
        }
        
        val serviceIntent = Intent(context, IntercomService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(serviceIntent)
        } else {
            context.startService(serviceIntent)
        }
        
        onDispose {
            isDisposed = true
            try {
                webRtcManager?.sendPeerLeft()
            } catch (_: Exception) {}
            
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try { audioManager.abandonAudioFocusRequest(focusRequest!!) } catch (_: Exception) {}
            } else {
                @Suppress("DEPRECATION")
                try { audioManager.abandonAudioFocus(focusChangeListener) } catch (_: Exception) {}
            }
            try { audioManager.unregisterAudioDeviceCallback(callback) } catch (_: Exception) {}
            
            micMonitor?.stop()
            webRtcManager?.dispose()
            musicShareManager?.stop()
            
            mediaPlayer?.let {
                try {
                    it.stop()
                    it.release()
                } catch (_: Exception) {}
            }
            mediaPlayer = null

            soundManager.release()
            context.stopService(serviceIntent)
        }
    }

    var hasConnectedOnce by remember { mutableStateOf(false) }
    var wasReconnecting by remember { mutableStateOf(false) }

    fun syncPlaybackStateToJoiner(
        playbackState: PlaybackState = sessionState.playbackState,
        trackIndex: Int = hostPlaybackTrackIndex,
        positionMs: Int = mediaPlayer?.currentPosition ?: hostPlaybackPositionMs,
        volume: Float = hostPlaybackVolume
    ) {
        if (!isHost || sessionState.voiceState != VoiceState.Connected) return

        println("RideCom: Sending sync - State: $playbackState, Track: $trackIndex, Pos: $positionMs, Vol: $volume")
        webRtcManager?.sendPlaybackSync(
            trackIndex = trackIndex,
            positionMs = positionMs,
            state = playbackState.name.lowercase(),
            volume = volume,
            queueSize = musicQueue.size,
            hasSelectedTrack = musicSelected
        )
    }

    fun loadQueueTrack(index: Int) {
        if (index < 0 || index >= musicQueue.size) return
        val uri = musicQueue[index]
        try {
            mediaPlayer?.stop()
            mediaPlayer?.release()
            mediaPlayer = null
            
            val player = createRideMusicPlayer(context, sourceUri = uri, volume = targetMusicVolume)
            player.setOnCompletionListener {
                if (currentQueueIndex + 1 < musicQueue.size) {
                    val nextIndex = currentQueueIndex + 1
                    loadQueueTrack(nextIndex)
                    mediaPlayer?.start()
                    sessionState = sessionState.copy(playbackState = PlaybackState.Playing)
                    syncPlaybackStateToJoiner(playbackState = PlaybackState.Playing, trackIndex = nextIndex, positionMs = 0)
                } else if (musicQueue.isNotEmpty()) {
                    // Loop back to the first track
                    loadQueueTrack(0)
                    mediaPlayer?.start()
                    sessionState = sessionState.copy(playbackState = PlaybackState.Playing)
                    syncPlaybackStateToJoiner(playbackState = PlaybackState.Playing, trackIndex = 0, positionMs = 0)
                } else {
                    sessionState = sessionState.copy(playbackState = PlaybackState.Stopped)
                    syncPlaybackStateToJoiner(playbackState = PlaybackState.Stopped)
                    playbackStatusText = "Queue Finished"
                }
            }
            mediaPlayer = player
            musicDuration = player.duration
            currentQueueIndex = index
            playerTrackIndex = index
            hostPlaybackTrackIndex = index
            sessionState = sessionState.copy(playbackState = PlaybackState.Paused)
            musicSelected = true
            playbackStatusText = "Track ${index + 1} Ready"
            syncPlaybackStateToJoiner(playbackState = PlaybackState.Paused, trackIndex = index, positionMs = 0)
        } catch (e: Exception) {
            playbackStatusText = "Failed to load Track ${index + 1}"
            mediaPlayer = null
            musicSelected = false
        }
    }

    fun playQueueTrack(index: Int, positionMs: Int = 0) {
        if (mediaPlayer == null || currentQueueIndex != index) {
            loadQueueTrack(index)
        }
        mediaPlayer?.let {
            it.seekTo(positionMs)
            it.start()
            sessionState = sessionState.copy(playbackState = PlaybackState.Playing)
            syncPlaybackStateToJoiner(playbackState = PlaybackState.Playing, trackIndex = index, positionMs = positionMs)
        }
    }

    fun sendQueuedMusicToJoiner() {
        if (!isHost || sessionState.voiceState != VoiceState.Connected) return

        musicQueue.forEachIndexed { index, uri ->
            println("RideCom: Re-sending queued track ${index + 1} to joiner")
            hostReadyTracks[index] = false
            musicShareManager?.sendMusic(index, uri)
        }
    }

    LaunchedEffect(Unit) {
        useBluetoothForIntercom(context)
        activeAudioDevice = getIntercomAudioDevice(context)

        val manager = WebRtcManager(
            context = context,
            onStatus = { status -> 
                if (isDisposed) return@WebRtcManager
                val newVoiceState = when (status) {
                    "Connecting" -> VoiceState.Connecting
                    "Connected" -> VoiceState.Connected
                    "Reconnecting" -> VoiceState.Reconnecting
                    "Disconnected" -> VoiceState.Disconnected
                    "Reconnect Failed" -> VoiceState.ReconnectFailed
                    "Peer left session" -> VoiceState.Disconnected
                    else -> sessionState.voiceState
                }
                
                if (newVoiceState != sessionState.voiceState) {
                    println("RideCom: Voice State Changed: ${sessionState.voiceState} -> $newVoiceState")
                }
                
                if (status == "Peer left session") {
                    sessionState = sessionState.copy(
                        voiceState = VoiceState.Disconnected,
                        peerPresent = false,
                        playbackState = PlaybackState.Stopped
                    )
                    remoteMicLevel = 0
                    isRemoteMuted = false
                    musicTransferBusy = false
                    hostReadyTracks.clear()
                    wasReconnecting = false
                    musicShareManager?.cleanupTransferSocketsOnly()
                    if (isHost) {
                        musicShareManager?.startHostMusicServer()
                    }
                    if (soundFeedbackEnabled) soundManager.playDisconnected()
                    return@WebRtcManager
                }
                
                if (status == "Reconnecting") {
                    wasReconnecting = true
                    musicTransferBusy = false
                    musicShareManager?.cleanupTransferSocketsOnly()
                    remoteMicLevel = 0
                    isRemoteMuted = false
                    
                    if (!isHost) {
                        mediaPlayer?.pause()
                        sessionState = sessionState.copy(
                            voiceState = VoiceState.Reconnecting,
                            playbackState = PlaybackState.WaitingForSync
                        )
                    } else {
                        if (sessionState.playbackState == PlaybackState.Playing) {
                            mediaPlayer?.pause()
                        }
                        sessionState = sessionState.copy(
                            voiceState = VoiceState.Reconnecting,
                            playbackState = PlaybackState.Paused
                        )
                    }
                } else if (status == "Connected") {
                    sessionState = sessionState.copy(voiceState = VoiceState.Connected, peerPresent = true)
                    
                    if (isHost) {
                        musicShareManager?.startHostMusicServer()
                        webRtcManager?.sendDuckingSettings(isDuckingEnabled, duckMicThreshold, duckMusicVolumeFactor)
                        
                        scope.launch {
                            repeat(3) {
                                syncPlaybackStateToJoiner()
                                delay(500)
                            }
                        }
                    } else {
                        getHotspotGatewayIp(context)?.let {
                            musicShareManager?.connectAsJoiner(it)
                        }
                    }
                    
                    webRtcManager?.mute(isMuted)
                    webRtcManager?.sendMuteStatus(isMuted)
                    webRtcManager?.sendMicLevel(micLevel)
                    
                    useBluetoothForIntercom(context)
                    activeAudioDevice = getIntercomAudioDevice(context)
                    
                    wasReconnecting = false
                } else if (status == "Reconnect Failed") {
                    sessionState = sessionState.copy(voiceState = VoiceState.ReconnectFailed)
                }

                if (soundFeedbackEnabled) {
                    when (status) {
                        "Connected" -> {
                            if (wasReconnecting) soundManager.playReconnected()
                            else if (!hasConnectedOnce) soundManager.playConnected()
                        }
                        "Disconnected" -> {
                            if (!wasReconnecting) soundManager.playDisconnected()
                        }
                        "Reconnect Failed" -> soundManager.playDisconnected()
                        "Reconnecting" -> soundManager.playReconnecting()
                    }
                }
            },
            onRemoteMicLevel = { level -> remoteMicLevel = level },
            onRemoteMuteStatus = { muted -> isRemoteMuted = muted },
            onRemoteTrackReady = { index ->
                if (isHost) {
                    println("RideCom: Host received TrackReady for index=$index")
                    hostReadyTracks[index] = true
                    if (hostReadyTracks.size == musicQueue.size) {
                        musicTransferBusy = false
                    }
                    syncPlaybackStateToJoiner()
                }
            },
            onMusicCommand = { action, index, positionMs, volume ->
                if (!isHost) {
                    when (action) {
                        "queue_remove" -> {
                            joinerLocalQueue.remove(index)
                            // Re-index remaining
                            val newQueue = mutableMapOf<Int, File>()
                            joinerLocalQueue.forEach { (k, v) ->
                                if (k < index) newQueue[k] = v
                                else if (k > index) newQueue[k - 1] = v
                            }
                            joinerLocalQueue.clear()
                            joinerLocalQueue.putAll(newQueue)
                            tracksReadyCount = joinerLocalQueue.size
                            
                            if (playerTrackIndex == index) {
                                mediaPlayer?.stop()
                                mediaPlayer?.release()
                                mediaPlayer = null
                                playerTrackIndex = -1
                                playbackStatusText = "Track Removed"
                            } else if (playerTrackIndex > index) {
                                playerTrackIndex--
                            }
                        }
                        "queue_clear" -> {
                            joinerLocalQueue.clear()
                            tracksReadyCount = 0
                            mediaPlayer?.stop()
                            mediaPlayer?.release()
                            mediaPlayer = null
                            playerTrackIndex = -1
                            playbackStatusText = "Queue Cleared"
                        }
                    }
                }
            },
            onPlaybackSync = { message ->
                if (!isHost) {
                    val trackIndex = message.optInt("trackIndex")
                    val positionMs = message.optInt("positionMs")
                    val stateStr = message.optString("state")
                    val volume = message.optDouble("volume").toFloat()
                    val timestamp = message.optLong("timestamp")
                    val hostHasSelectedTrack = message.optBoolean("hasSelectedTrack", true)
                    
                    if (!hostHasSelectedTrack) {
                        sessionState = sessionState.copy(playbackState = PlaybackState.Stopped)
                        playbackStatusText = "Waiting for Host music selection"
                        mediaPlayer?.pause()
                        musicSelected = false
                    } else {
                        val newPlaybackState = when(stateStr) {
                            "playing" -> PlaybackState.Playing
                            "paused" -> PlaybackState.Paused
                            "stopped" -> PlaybackState.Stopped
                            else -> PlaybackState.WaitingForSync
                        }
                        
                        musicSelected = true

                        val snapshot = PlaybackSnapshot(trackIndex, positionMs, newPlaybackState, volume, timestamp)
                        latestHostPlaybackSnapshot = snapshot
                        
                        println("RideCom: Received sync - State: $newPlaybackState, Track: $trackIndex")

                        lastHostVolume = volume
                        mediaPlayer?.setVolume(volume, volume)
                        
                        val trackFile = joinerLocalQueue[trackIndex]
                        
                        sessionState = sessionState.copy(playbackState = newPlaybackState)
                        
                        if (trackFile != null) {
                            val isNewTrack = playerTrackIndex != trackIndex
                            var playerError = false
                            if (isNewTrack || mediaPlayer == null) {
                                try {
                                    mediaPlayer?.stop()
                                    mediaPlayer?.release()
                                    val player = createRideMusicPlayer(context, sourcePath = trackFile.absolutePath, volume = volume)
                                    mediaPlayer = player
                                    musicDuration = player.duration
                                    playerTrackIndex = trackIndex
                                } catch (e: Exception) {
                                    println("RideCom: Failed to create player: ${e.message}")
                                    playbackStatusText = "Playback Error"
                                    playerError = true
                                }
                            }
                            
                            if (!playerError) {
                                mediaPlayer?.let { player ->
                                    player.setVolume(volume, volume)
                                    when(newPlaybackState) {
                                        PlaybackState.Playing -> {
                                            val desync = abs(player.currentPosition - positionMs)
                                            if (desync > 400) player.seekTo(positionMs)
                                            if (!player.isPlaying) player.start()
                                            playbackStatusText = "Track ${trackIndex + 1} Playing"
                                        }
                                        PlaybackState.Paused -> {
                                            if (player.isPlaying) player.pause()
                                            player.seekTo(positionMs)
                                            playbackStatusText = "Paused by host"
                                        }
                                        PlaybackState.Stopped -> {
                                            if (player.isPlaying) player.pause()
                                            player.seekTo(0)
                                            playbackStatusText = "Stopped by host"
                                        }
                                        else -> {}
                                    }
                                }
                                webRtcManager?.sendPlaybackSyncAck(
                                    trackIndex = trackIndex,
                                    appliedState = newPlaybackState.name.lowercase(),
                                    positionMs = mediaPlayer?.currentPosition ?: 0,
                                    hasTrackFile = true
                                )
                            }
                        } else {
                            if (mediaPlayer?.isPlaying == true) {
                                mediaPlayer?.pause()
                            }
                            playbackStatusText = "Waiting for Track ${trackIndex + 1}..."
                            pendingHostPlay = true
                            pendingHostPlayPositionMs = positionMs
                            webRtcManager?.sendPlaybackSyncAck(
                                trackIndex = trackIndex,
                                appliedState = newPlaybackState.name.lowercase(),
                                positionMs = 0,
                                hasTrackFile = false
                            )
                        }
                    }
                }
            },
            onPlaybackSyncAck = { message ->
                if (isHost) {
                    val trackIndex = message.optInt("trackIndex")
                    val hasFile = message.optBoolean("hasTrackFile", true)
                    val type = message.optString("type")

                    println("RideCom: Host received SyncAck/Request - Type: $type, Track: $trackIndex, HasFile: $hasFile")

                    if (!hasFile && trackIndex in musicQueue.indices && !musicTransferBusy) {
                        println("RideCom: Joiner missing Track ${trackIndex + 1}. Re-sending file.")
                        hostReadyTracks[trackIndex] = false
                        musicShareManager?.sendMusic(trackIndex, musicQueue[trackIndex])
                    }

                    if (type == "syncRequest") {
                        scope.launch {
                            repeat(3) {
                                syncPlaybackStateToJoiner()
                                delay(500)
                            }
                        }
                    }
                }
            },
            onMusicChannelReady = {
                if (isHost) {
                    println("RideCom: Received musicChannelReady from Joiner")

                    scope.launch {
                        sendQueuedMusicToJoiner()

                        delay(1000)
                        syncPlaybackStateToJoiner()

                        delay(500)
                        syncPlaybackStateToJoiner()
                    }
                }
            },
            onHeartbeat = {
                sessionState = sessionState.copy(peerPresent = true)
            }
        )
        webRtcManager = manager

        val musicManager = MusicShareManager(
            context = context,
            onStatus = { status ->
                musicTransferBusy = status.contains("sending", true) || status.contains("receiving", true)
                if (musicTransferBusy) {
                    transferProgressMessage = status
                }

                if (!isHost && status.contains("Music: connected", true)) {
                    webRtcManager?.sendMusicChannelReady()
                    webRtcManager?.sendSyncRequest()
                }
                
                if (!isHost) {
                    val isChannelFailed = status.contains("failed", true) || 
                                       status.contains("lost", true) || 
                                       status.contains("disconnected", true) || 
                                       status.contains("not ready", true)
                    
                    if (isChannelFailed) {
                        mediaPlayer?.pause()
                        sessionState = sessionState.copy(playbackState = PlaybackState.WaitingForSync)
                        playbackStatusText = "Music connection lost. Waiting for sync..."
                    }
                }
            },
            onTransferStarted = { index ->
                musicTransferBusy = true
            },
            onMusicReceived = { index, file ->
                if (!isHost) {
                    if (file.exists() && file.length() > 0L) {
                        println("RideCom: Joiner received track $index successfully. Path: ${file.absolutePath}, Size: ${file.length()} bytes")
                        joinerLocalQueue[index] = file
                        tracksReadyCount = joinerLocalQueue.size
                        
                        webRtcManager?.sendTrackReady(index)
                        
                        val snapshot = latestHostPlaybackSnapshot
                        if (snapshot != null) {
                            if (snapshot.trackIndex == index) {
                                println("RideCom: Joiner auto-playing received track $index to match host snapshot")
                                try {
                                    mediaPlayer?.stop()
                                    mediaPlayer?.release()
                                    val player = createRideMusicPlayer(context, sourcePath = file.absolutePath, volume = snapshot.volume)
                                    mediaPlayer = player
                                    musicDuration = player.duration
                                    playerTrackIndex = index
                                    player.seekTo(snapshot.positionMs)
                                    if (snapshot.state == PlaybackState.Playing) {
                                        player.start()
                                        playbackStatusText = "Track ${index + 1} Playing"
                                    } else {
                                        playbackStatusText = "Track ${index + 1} Ready (Host Paused)"
                                    }
                                } catch (e: Exception) {
                                    println("RideCom: Joiner failed to play received track $index: ${e.message}")
                                }
                            }
                        } else {
                            println("RideCom: Joiner received track $index but no host snapshot. Requesting sync...")
                            webRtcManager?.sendSyncRequest()
                        }
                    } else {
                        println("RideCom: Joiner received invalid/empty file for track $index")
                    }
                }
            }
        )
        musicShareManager = musicManager

        if (isHost) {
            musicManager.startHostMusicServer()
            manager.startAsHost()
        } else {
            scope.launch {
                var gatewayIp: String? = null
                // Retry getting hotspot IP for up to 60 seconds (hotspot takes time to stabilize)
                for (i in 1..30) {
                    gatewayIp = getHotspotGatewayIp(context)
                    if (gatewayIp != null) break
                    delay(2000)
                }
                
                gatewayIp?.let {
                    musicManager.connectAsJoiner(it)
                    manager.startAsJoiner(it)
                } ?: run {
                    sessionState = sessionState.copy(voiceState = VoiceState.Disconnected)
                }
            }
        }

        val monitor = MicLevelMonitor(context) { level -> micLevel = level }
        micMonitor = monitor
        monitor.start()
    }

    LaunchedEffect(connected) {
        if (connected) {
            if (isHost) {
                musicShareManager?.startHostMusicServer()
            } else {
                getHotspotGatewayIp(context)?.let {
                    musicShareManager?.connectAsJoiner(it)
                }
            }
            if (!isHost) {
                webRtcManager?.sendSyncRequest()
            }
        }
    }

    LaunchedEffect(isMuted, connected) {
        webRtcManager?.mute(isMuted)
        if (connected) webRtcManager?.sendMuteStatus(isMuted)
    }

    LaunchedEffect(sessionState.voiceState) {
        if (sessionState.voiceState == VoiceState.Connected) hasConnectedOnce = true
        if (sessionState.voiceState == VoiceState.ReconnectFailed) {
            onBack()
        }
    }

    LaunchedEffect(connected, micLevel) {
        if (connected) webRtcManager?.sendMicLevel(micLevel)
    }

    val isMusicPlaying = sessionState.playbackState == PlaybackState.Playing

    LaunchedEffect(isMusicPlaying, mediaPlayer) {
        if (isMusicPlaying) {
            while (isMusicPlaying) {
                mediaPlayer?.let {
                    musicCurrentPosition = it.currentPosition
                }
                delay(500)
            }
        }
    }

    LaunchedEffect(connected, sessionState.voiceState) {
        if (!connected) {
            mediaPlayer?.pause()
            if (sessionState.voiceState == VoiceState.ReconnectFailed || (sessionState.voiceState == VoiceState.Disconnected && !hasConnectedOnce)) {
                mediaPlayer?.release()
                mediaPlayer = null
                musicSelected = false
            } else if (sessionState.voiceState == VoiceState.Reconnecting) {
                playbackStatusText = "Pausing - Reconnecting..."
            }
        }
    }

    LaunchedEffect(connected, isHost) {
        if (isHost) {
            signalStrength = 100
            return@LaunchedEffect
        }
        
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        while (true) {
            val rssi = wifiManager.connectionInfo.rssi
            // Map RSSI (-100 to -50) to 0-100%
            signalStrength = when {
                rssi >= -50 -> 100
                rssi <= -100 -> 0
                else -> (rssi + 100) * 2
            }
            if (signalStrength < 40 && soundFeedbackEnabled) {
                soundManager.playWeakSignal()
            }
            delay(3000)
        }
    }

    LaunchedEffect(targetMusicVolume, isMusicPlaying, connected, mediaPlayer) {
        if (isMusicPlaying) {
            mediaPlayer?.setVolume(targetMusicVolume, targetMusicVolume)
        }
    }

    LaunchedEffect(isDuckingEnabled, duckMicThreshold, duckMusicVolumeFactor) {
        if (isHost && connected) {
            webRtcManager?.sendDuckingSettings(isDuckingEnabled, duckMicThreshold, duckMusicVolumeFactor)
        }
    }

    LaunchedEffect(baseMusicVolume) {
        if (isHost && connected) {
            syncPlaybackStateToJoiner()
        }
    }

    LaunchedEffect(baseMusicVolume) {
        if (isHost) {
            hostPlaybackVolume = baseMusicVolume
            if (connected) {
                syncPlaybackStateToJoiner(volume = baseMusicVolume)
            }
        }
    }

    LaunchedEffect(sessionState.voiceState, musicSelected, hostPlaybackVolume) {
        if (isHost && 
            sessionState.voiceState == VoiceState.Connected
        ) {
            syncPlaybackStateToJoiner(volume = hostPlaybackVolume)
        }
    }

    // Drifting correction for music sync
    LaunchedEffect(isMusicPlaying, connected, isHost) {
        if (isHost && connected && isMusicPlaying) {
            while (isMusicPlaying) {
                delay(3000)
                mediaPlayer?.let {
                    syncPlaybackStateToJoiner()
                }
            }
        }
    }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    val musicPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null && isHost) {
            if (musicQueue.size < 5) {
                val newIndex = musicQueue.size
                musicQueue.add(uri)
                hostReadyTracks[newIndex] = false

                if (!musicSelected) {
                    loadQueueTrack(0)
                }

                println(
                    "RideCom: Track selected index=$newIndex, " +
                            "voiceState=${sessionState.voiceState}"
                )

                if (
                    sessionState.voiceState == VoiceState.Connected
                ) {
                    println("RideCom: Sending Track ${newIndex + 1} now")
                    musicShareManager?.sendMusic(newIndex, uri)
                } else {
                    println("RideCom: Delayed sending Track ${newIndex + 1}")
                }
            } else {
                playbackStatusText = "Queue is full (max 5)"
            }
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.colorScheme.surface,
                drawerContentColor = MaterialTheme.colorScheme.onSurface,
                drawerShape = RoundedCornerShape(topEnd = 32.dp, bottomEnd = 32.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(320.dp)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.05f),
                                    Color.Transparent
                                )
                            )
                        )
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(12.dp))
                        Text("App Settings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                    }
                    
                    Spacer(modifier = Modifier.height(16.dp))

                    // Theme Switch
                    GlassCard(containerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Dark Mode", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                Text(if (themeMode == "dark") "OLED optimized" else "Classic light", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f))
                            }
                            Switch(
                                checked = themeMode == "dark",
                                onCheckedChange = { scope.launch { settingsManager.saveThemeMode(if (it) "dark" else "light") } },
                                modifier = Modifier.scale(0.8f)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    // Sound Feedback Switch
                    GlassCard(containerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Sound Feedback", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                Text("Status sound effects", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f))
                            }
                            Switch(
                                checked = soundFeedbackEnabled,
                                onCheckedChange = { scope.launch { settingsManager.saveSoundFeedbackEnabled(it) } },
                                modifier = Modifier.scale(0.8f)
                            )
                        }
                    }

                    if (isHost) {
                        Spacer(modifier = Modifier.height(16.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
                        Spacer(modifier = Modifier.height(16.dp))
                        
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.VolumeUp, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.width(12.dp))
                            Text("Ducking Settings", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold)
                        }
                        
                        Spacer(modifier = Modifier.height(16.dp))
                        
                        GlassCard(
                            containerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Audio Ducking", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                    Text(
                                        if (isDuckingEnabled) "Auto-lowers music" else "Constant volume",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                                    )
                                }
                                Switch(
                                    checked = isDuckingEnabled,
                                    onCheckedChange = { scope.launch { settingsManager.saveDuckingEnabled(it) } },
                                    modifier = Modifier.scale(0.8f)
                                )
                            }
                        }

                        if (isDuckingEnabled) {
                            Spacer(modifier = Modifier.height(8.dp))
                            GlassCard(
                                containerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
                            ) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text("Mic Sensitivity", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                    Text("$duckMicThreshold%", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
                                }
                                var tempMicThreshold by remember(duckMicThreshold) { mutableFloatStateOf(duckMicThreshold.toFloat()) }
                                Slider(
                                    value = tempMicThreshold,
                                    onValueChange = { tempMicThreshold = it },
                                    onValueChangeFinished = { scope.launch { settingsManager.saveMicSensitivity(tempMicThreshold.toInt()) } },
                                    valueRange = 5f..50f,
                                    modifier = Modifier.fillMaxWidth().height(24.dp)
                                )
                            }
                            
                            Spacer(modifier = Modifier.height(8.dp))
                            
                            GlassCard(
                                containerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
                            ) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text("Ducked Volume", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                    Text("${(duckMusicVolumeFactor * 100).toInt()}%", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
                                }
                                var tempDuckedVolume by remember(duckMusicVolumeFactor) { mutableFloatStateOf(duckMusicVolumeFactor) }
                                Slider(
                                    value = tempDuckedVolume,
                                    onValueChange = { tempDuckedVolume = it },
                                    onValueChangeFinished = { scope.launch { settingsManager.saveDuckedVolumeFactor(tempDuckedVolume) } },
                                    valueRange = 0f..0.5f,
                                    modifier = Modifier.fillMaxWidth().height(24.dp)
                                )
                            }
                        }
                    }
                    
                    Spacer(modifier = Modifier.height(16.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
                    Spacer(modifier = Modifier.height(16.dp))
                    
                    Text("About RideCom", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    Text(
                        "Connectivity shouldn't depend on a signal. RideCom uses local networking for a zero-lag communication bridge. Stay synced, stay safe.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                        lineHeight = 14.sp
                    )

                    Spacer(modifier = Modifier.height(16.dp))
                    
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.05f)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Person, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Developer", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        Text("FJ Nebrida", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Black)
                        
                        Spacer(modifier = Modifier.height(4.dp))
                        
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Email, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f), modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("nebridafj@gmail.com", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Phone, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f), modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("+639 925 473 748", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f))
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        "Ride safe. Stay connected. v1.1.0",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )
                }
            }
        },
        gesturesEnabled = true
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                CenterAlignedTopAppBar(
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(
                        containerColor = Color.Transparent,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                        navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                        actionIconContentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    title = {
                        Text(
                            text = if (isHost) "Host Mode" else "Join Mode",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Rounded.Settings, contentDescription = "Settings")
                        }
                    }
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // Helper Guidance
                val helperMessage = when {
                    connected && activeAudioDevice == "Speaker" -> "Use earbuds/headset to avoid audio feedback."
                    connected -> null
                    sessionState.voiceState == VoiceState.Reconnecting -> "Connection interrupted. Attempting to reconnect…"
                    isHost -> "Turn on your mobile hotspot so your friend can connect and join your session."
                    else -> "Connect to your friend’s hotspot for a more stable connection before joining."
                }

                if (helperMessage != null) {
                    Text(
                        text = helperMessage,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (connected && activeAudioDevice == "Speaker") Color(0xFFFF5252) else MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }

                StatusCard(
                    sessionState = sessionState,
                    activeAudioDevice = activeAudioDevice,
                    signalStrength = signalStrength,
                    isHost = isHost,
                    musicSelected = musicSelected
                )
                Spacer(modifier = Modifier.height(12.dp))
                VoiceCard(
                    connected = connected,
                    isLocalTalking = isLocalTalking,
                    localMicLevel = micLevel,
                    isOtherTalking = isRemoteTalking,
                    otherMicLevel = remoteMicLevel,
                    otherLabel = if (isHost) "Joiner" else "Host",
                    isMuted = isMuted,
                    isOtherMuted = isRemoteMuted,
                    onMuteToggle = { 
                        isMuted = !isMuted
                        if (soundFeedbackEnabled) soundManager.playMuteChanged(isMuted)
                    }
                )
                Spacer(modifier = Modifier.height(12.dp))
                MusicCard(
                    role = role,
                    sessionState = sessionState,
                    musicSelected = musicSelected,
                    musicTransferBusy = musicTransferBusy,
                    showWaitButton = showWaitButton,
                    transferProgressMessage = transferProgressMessage,
                    playbackStatus = playbackStatusText,
                    musicVolume = if (isHost) baseMusicVolume else (lastHostVolume ?: 0.6f),
                    lastHostVolume = lastHostVolume,
                    effectiveVolume = displayedMusicVolume,
                    musicDuration = musicDuration,
                    musicCurrentPosition = musicCurrentPosition,
                    currentQueueIndex = currentQueueIndex,
                    musicQueue = musicQueue,
                    tracksReady = if (isHost) hostReadyTracks[currentQueueIndex] == true && musicQueue.isNotEmpty() else joinerLocalQueue.containsKey(currentQueueIndex),
                    canAddToQueue = canAddToQueue,
                    onSelectMusic = {
                        if (canAddToQueue) {
                            musicPickerLauncher.launch("audio/*")
                        } else {
                            if (musicQueue.size >= 5) {
                                playbackStatusText = "Queue is full (max 5)"
                            }
                        }
                    },
                    onRemoveFromQueue = { index ->
                        if (isHost && index < musicQueue.size && connected) {
                            musicQueue.removeAt(index)
                            
                            // Re-index hostReadyTracks
                            val newReadyTracks = mutableMapOf<Int, Boolean>()
                            hostReadyTracks.forEach { (k, v) ->
                                if (k < index) newReadyTracks[k] = v
                                else if (k > index) newReadyTracks[k - 1] = v
                            }
                            hostReadyTracks.clear()
                            hostReadyTracks.putAll(newReadyTracks)
                            
                            // Signal joiner to remove and re-index
                            webRtcManager?.sendMusicCommand(action = "queue_remove", index = index, positionMs = 0, volume = baseMusicVolume)

                            if (musicQueue.isEmpty()) {
                                mediaPlayer?.release()
                                mediaPlayer = null
                                musicSelected = false
                                hostReadyTracks.clear()
                                currentQueueIndex = 0
                                hostPlaybackTrackIndex = 0
                                sessionState = sessionState.copy(playbackState = PlaybackState.Stopped)
                                playbackStatusText = "Select local music"
                            } else {
                                if (index == currentQueueIndex) {
                                    mediaPlayer?.release()
                                    mediaPlayer = null
                                    musicSelected = false
                                    if (currentQueueIndex >= musicQueue.size) {
                                        currentQueueIndex = musicQueue.size - 1
                                    }
                                    loadQueueTrack(currentQueueIndex)
                                } else if (index < currentQueueIndex) {
                                    currentQueueIndex--
                                    hostPlaybackTrackIndex = currentQueueIndex
                                }
                            }
                            syncPlaybackStateToJoiner()
                        }
                    },
                    onPlayFromQueue = { index ->
                        val trackReady = hostReadyTracks[index] == true
                        if (isHost && !musicTransferBusy && connected) {
                             if (!trackReady) {
                                 playbackStatusText = "Waiting for Joiner to receive track..."
                             } else {
                                 loadQueueTrack(index)
                             }
                        }
                    },
                    onTogglePlay = {
                        val trackReady = hostReadyTracks[currentQueueIndex] == true
                        if (isHost && !musicTransferBusy && connected) {
                            if (!trackReady) {
                                playbackStatusText = "Waiting for Joiner to receive track..."
                                return@MusicCard
                            }
                            mediaPlayer?.let { player ->
                                val newState = if (sessionState.playbackState == PlaybackState.Playing) PlaybackState.Paused else PlaybackState.Playing
                                if (newState == PlaybackState.Paused) {
                                    player.pause()
                                } else {
                                    player.start()
                                }
                                sessionState = sessionState.copy(playbackState = newState)
                                hostPlaybackPositionMs = player.currentPosition
                                syncPlaybackStateToJoiner(playbackState = newState, positionMs = player.currentPosition)
                            }
                        }
                    },
                    onSeek = { position ->
                        if (isHost && !musicTransferBusy && connected) {
                            mediaPlayer?.seekTo(position)
                            musicCurrentPosition = position
                            hostPlaybackPositionMs = position
                            syncPlaybackStateToJoiner(positionMs = position)
                        }
                    },
                    onVolumeChange = { newVol ->
                        mediaPlayer?.setVolume(newVol, newVol)
                        hostPlaybackVolume = newVol
                        if (isHost && connected) {
                            scope.launch { settingsManager.saveMusicVolume(newVol) }
                            syncPlaybackStateToJoiner(volume = newVol)
                        }
                    }
                )
                Spacer(modifier = Modifier.height(24.dp))
                
                Spacer(modifier = Modifier.height(80.dp))
            }
        }
    }
}

fun createRideMusicPlayer(context: Context, sourceUri: Uri? = null, sourcePath: String? = null, volume: Float = 1.0f): MediaPlayer {
    val player = MediaPlayer().apply {
        setAudioAttributes(AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build())
        
        setOnErrorListener { mp, what, extra ->
            println("RideCom: MediaPlayer Error: what=$what, extra=$extra")
            true
        }
        
        setOnPreparedListener {
            println("RideCom: MediaPlayer Prepared")
        }
    }
    
    try {
        if (sourceUri != null) {
            player.setDataSource(context, sourceUri)
        } else if (sourcePath != null) {
            val file = File(sourcePath)
            if (file.exists()) {
                player.setDataSource(sourcePath)
            } else {
                println("RideCom: Player failed - File not found at $sourcePath")
                return player
            }
        }
        player.isLooping = false
        player.prepare()
        player.setVolume(volume, volume)
    } catch (e: Exception) {
        println("RideCom: createRideMusicPlayer Failed: ${e.message}")
    }
    return player
}

@Composable
fun StatusCard(sessionState: RideSessionState, activeAudioDevice: String, signalStrength: Int, isHost: Boolean, musicSelected: Boolean) {
    val accentColor = MaterialTheme.colorScheme.primary
    
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            StatusItem(
                label = "App Session",
                status = "Started",
                icon = Icons.Rounded.CloudDone,
                color = accentColor
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
                StatusItem(
                label = "Voice Connection",
                status = sessionState.voiceState.name,
                icon = Icons.Rounded.Link,
                color = when(sessionState.voiceState) {
                    VoiceState.Connected -> accentColor
                    VoiceState.Reconnecting -> Color(0xFFFFC107)
                    VoiceState.ReconnectFailed -> Color(0xFFFF5252)
                    else -> MaterialTheme.colorScheme.onSurface
                }
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
            
            val playbackStatus = if (sessionState.playbackState == PlaybackState.Stopped || sessionState.playbackState == PlaybackState.WaitingForSync) {
                 "Off"
            } else {
                 sessionState.playbackState.name
            }
            
            StatusItem(
                label = "Playback",
                status = playbackStatus,
                icon = Icons.Rounded.PlayCircle,
                color = if (sessionState.playbackState == PlaybackState.Playing) accentColor else MaterialTheme.colorScheme.onSurface
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
            
            val outputLabel = when (activeAudioDevice) {
                "Wired Headset" -> "Wired Headset"
                "Bluetooth Earbuds" -> "BT Device"
                else -> "Phone Speaker"
            }
            val outputIcon = when (activeAudioDevice) {
                "Wired Headset" -> Icons.Rounded.Headset
                "Bluetooth Earbuds" -> Icons.Rounded.Earbuds
                else -> Icons.Rounded.Speaker
            }
            
            StatusItem(
                label = "Audio Output",
                status = outputLabel,
                icon = outputIcon,
                color = if (activeAudioDevice != "None") accentColor else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
            )
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
            StatusItem(
                label = "Signal Strength",
                status = if (signalStrength >= 80) "Strong" else if (signalStrength >= 40) "Fair" else "Weak",
                icon = if (signalStrength >= 80) Icons.Rounded.SignalWifi4Bar else if (signalStrength >= 40) Icons.Rounded.NetworkWifi3Bar else Icons.Rounded.NetworkWifi1Bar,
                color = if (signalStrength >= 80) accentColor else if (signalStrength >= 40) Color(0xFFFFC107) else Color(0xFFFF5252)
            )
        }
    }
}

@Composable
fun StatusItem(label: String, status: String, icon: ImageVector, color: Color) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(12.dp))
            Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f))
        }
        Text(text = status, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, color = color)
    }
}

@Composable
fun VoiceCard(connected: Boolean, isLocalTalking: Boolean, localMicLevel: Int, isOtherTalking: Boolean, otherMicLevel: Int, otherLabel: String, isMuted: Boolean, isOtherMuted: Boolean, onMuteToggle: () -> Unit) {
    val accentColor = MaterialTheme.colorScheme.primary
    val muteColor = Color(0xFFFF5252)
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(imageVector = Icons.Rounded.GraphicEq, contentDescription = null, tint = accentColor, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(text = "Live Intercom Feed", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                }
                
                IconButton(
                    onClick = onMuteToggle,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isMuted) muteColor.copy(alpha = 0.2f) else accentColor.copy(alpha = 0.1f))
                ) {
                    Icon(
                        imageVector = if (isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                        contentDescription = "Mute",
                        tint = if (isMuted) muteColor else accentColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(24.dp))
            VoiceLevelItem(label = "My Microphone", level = if (connected && !isMuted) localMicLevel else 0, isTalking = isLocalTalking && connected && !isMuted, activeColor = if (isMuted) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f) else accentColor)
            Spacer(modifier = Modifier.height(24.dp))
            VoiceLevelItem(label = "$otherLabel's Voice", level = if (connected && !isOtherMuted) otherMicLevel else 0, isTalking = isOtherTalking && connected && !isOtherMuted, activeColor = if (isOtherMuted) muteColor else accentColor)
        }
    }
}

@Composable
fun VoiceLevelItem(label: String, level: Int, isTalking: Boolean, activeColor: Color) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            Text(text = label, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
            Text(text = "$level%", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.ExtraBold, color = if (isTalking) activeColor else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f))
        }
        Spacer(modifier = Modifier.height(6.dp))
        Box(modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))) {
            Box(modifier = Modifier.fillMaxWidth(level / 100f).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(Brush.horizontalGradient(colors = listOf(activeColor.copy(alpha = 0.6f), activeColor))))
        }
    }
}

@Composable
fun MusicCard(
    role: String,
    sessionState: RideSessionState,
    musicSelected: Boolean,
    musicTransferBusy: Boolean,
    showWaitButton: Boolean,
    transferProgressMessage: String,
    playbackStatus: String,
    musicVolume: Float,
    lastHostVolume: Float?,
    effectiveVolume: Float,
    musicDuration: Int,
    musicCurrentPosition: Int,
    currentQueueIndex: Int,
    musicQueue: List<Uri>,
    tracksReady: Boolean,
    canAddToQueue: Boolean,
    onSelectMusic: () -> Unit,
    onRemoveFromQueue: (Int) -> Unit,
    onPlayFromQueue: (Int) -> Unit,
    onTogglePlay: () -> Unit,
    onSeek: (Int) -> Unit,
    onVolumeChange: (Float) -> Unit
) {
    val isHost = role == "host"
    val connected = sessionState.voiceState == VoiceState.Connected
    val isMusicPlaying = sessionState.playbackState == PlaybackState.Playing
    val accentColor = MaterialTheme.colorScheme.primary
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = accentColor)
                    Spacer(modifier = Modifier.width(12.dp))
                    Text("Shared Music", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                }
                if (isHost && musicQueue.isNotEmpty()) {
                    Text("${musicQueue.size}/5", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f))
                }
            }
            
            if (isHost && musicQueue.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                // Individual track indicators removed as per user request
            }

            Spacer(modifier = Modifier.height(12.dp))
            
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val displayStatus = when {
                    sessionState.voiceState == VoiceState.Reconnecting -> "Reconnecting"
                    musicTransferBusy -> transferProgressMessage
                    !musicSelected -> "Off"
                    tracksReady -> {
                        if (isMusicPlaying) "Playing" else "Ready"
                    }
                    else -> "Ready"
                }

                Text(
                    text = "Playback: $displayStatus",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isMusicPlaying) accentColor else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                    fontWeight = FontWeight.Bold
                )
            }
            
            if (musicSelected && musicDuration > 0) {
                Spacer(modifier = Modifier.height(12.dp))
                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                        Text(text = "Music Progress", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                        Text(text = "${formatTime(musicCurrentPosition)} / ${formatTime(musicDuration)}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.ExtraBold, color = accentColor)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))) {
                        Box(modifier = Modifier.fillMaxWidth(if (musicDuration > 0) musicCurrentPosition.toFloat() / musicDuration else 0f).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(Brush.horizontalGradient(colors = listOf(accentColor.copy(alpha = 0.6f), accentColor))))
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                Text(
                    text = if (isHost) "Shared Music Volume" else "Host Music Volume",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
                Text(
                    text = if (!isHost && lastHostVolume == null) "--" else "${(effectiveVolume * 100).toInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (musicSelected || (!isHost && lastHostVolume != null)) accentColor else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            if (isHost && musicSelected) {
                var tempVolume by remember(musicVolume) { mutableFloatStateOf(musicVolume) }
                Slider(
                    value = tempVolume,
                    onValueChange = { 
                        tempVolume = it
                        onVolumeChange(it)
                    },
                    onValueChangeFinished = { onVolumeChange(tempVolume) },
                    modifier = Modifier.fillMaxWidth().height(24.dp),
                    colors = SliderDefaults.colors(thumbColor = MaterialTheme.colorScheme.onSurface, activeTrackColor = accentColor, inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f))
                )
            } else {
                LinearProgressIndicator(
                    progress = if (connected && musicSelected) effectiveVolume else 0f,
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = accentColor,
                    trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            if (isHost) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val addEnabled = canAddToQueue && !showWaitButton && sessionState.voiceState != VoiceState.Reconnecting
                    OutlinedButton(
                        onClick = onSelectMusic,
                        enabled = addEnabled,
                        modifier = if (musicQueue.isNotEmpty()) Modifier.weight(1f) else Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, if (addEnabled) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = if (addEnabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                        )
                    ) { Text("Add to Queue", style = MaterialTheme.typography.labelLarge) }
                    
                    if (musicQueue.isNotEmpty()) {
                        Button(
                            onClick = onTogglePlay,
                            enabled = connected && musicSelected && !showWaitButton && tracksReady,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accentColor.copy(alpha = 0.25f),
                                contentColor = accentColor,
                                disabledContainerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
                                disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)
                            ),
                            border = BorderStroke(1.dp, if (connected && musicSelected && !showWaitButton && tracksReady) accentColor.copy(alpha = 0.5f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f))
                        ) {
                            Icon(if (isMusicPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = null)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (showWaitButton) "Wait" else if (isMusicPlaying) "Pause" else "Play",
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }
            }
else {
                Text(text = "Host manages the shared playback", style = MaterialTheme.typography.bodySmall, color = accentColor, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center, fontWeight = FontWeight.Medium)
            }
        }
    }
}

fun formatTime(ms: Int): String {
    val totalSeconds = ms / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format("%d:%02d", minutes, seconds)
}

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f),
    content: @Composable ColumnScope.() -> Unit
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(containerColor)
            .border(
                1.dp,
                Brush.linearGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f),
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
                    )
                ),
                RoundedCornerShape(24.dp)
            )
            .padding(16.dp)
    ) {
        Column(content = content)
    }
}

fun getHotspotGatewayIp(context: Context): String? {
    try {
        // Method 1: ConnectivityManager (Modern)
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val activeNetwork = cm.activeNetwork
        if (activeNetwork != null) {
            val lp = cm.getLinkProperties(activeNetwork)
            lp?.routes?.forEach { route ->
                if (route.isDefaultRoute && route.gateway is Inet4Address) {
                    val addr = route.gateway?.hostAddress
                    if (addr != null && addr != "0.0.0.0") return addr
                }
            }
        }

        // Method 2: WifiManager DhcpInfo (Legacy but reliable on Hotspots)
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val dhcp = wm.dhcpInfo
        if (dhcp != null && dhcp.gateway != 0) {
            val ip = (dhcp.gateway and 0xFF).toString() + "." +
                    (dhcp.gateway shr 8 and 0xFF) + "." +
                    (dhcp.gateway shr 16 and 0xFF) + "." +
                    (dhcp.gateway shr 24 and 0xFF)
            if (ip != "0.0.0.0") return ip
        }

        // Method 3: Network Interface (Fallback)
        val interfaces = NetworkInterface.getNetworkInterfaces()
        while (interfaces.hasMoreElements()) {
            val intf = interfaces.nextElement()
            if (intf.isLoopback || !intf.isUp) continue
            val addrs = intf.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val host = addr.hostAddress ?: continue
                    // Typically gateway is .1 or .129 in Android hotspots
                    if (host.startsWith("192.168.43.") || host.startsWith("192.168.49.")) {
                        val parts = host.split(".")
                        if (parts.size == 4) return "${parts[0]}.${parts[1]}.${parts[2]}.1"
                    }
                }
            }
        }
    } catch (e: Exception) {
        println("RideCom: IP Discovery Error: ${e.message}")
    }
    return null
}

fun getIntercomAudioDevice(context: Context): String {
    val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    
    // Check for Wired Headset first (highest priority for "Headset" label)
    val wiredPriority = listOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET)
    if (devices.any { dev -> wiredPriority.contains(dev.type) }) {
        return "Wired Headset"
    }
    
    // Then check for Bluetooth
    val bluetoothPriority = listOf(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
    if (devices.any { dev -> bluetoothPriority.contains(dev.type) }) {
        return "Bluetooth Earbuds"
    }

    return "Speaker"
}

fun useBluetoothForIntercom(context: Context): String {
    val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
    
    val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    val hasWired = devices.any { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
    val hasBluetooth = devices.any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        // 1. Try Bluetooth SCO first for communication
        val bluetoothDevice = audioManager.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
        if (bluetoothDevice != null) {
            audioManager.setCommunicationDevice(bluetoothDevice)
            return "Bluetooth enabled"
        }
        
        // 2. If wired headset is present, let the system handle it naturally (clear communication device)
        if (hasWired) {
            audioManager.clearCommunicationDevice()
            return "Wired headset active"
        }

        // 3. Only force speaker if NO other output is available
        if (!hasBluetooth && !hasWired) {
            val speakerDevice = audioManager.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            if (speakerDevice != null) {
                audioManager.setCommunicationDevice(speakerDevice)
            }
        }
    } else {
        @Suppress("DEPRECATION")
        if (hasBluetooth) {
            audioManager.startBluetoothSco()
            audioManager.isBluetoothScoOn = true
        } else {
            audioManager.stopBluetoothSco()
            audioManager.isBluetoothScoOn = false
        }
        
        // Only force speakerphone if no external device is connected
        @Suppress("DEPRECATION")
        audioManager.isSpeakerphoneOn = !hasWired && !hasBluetooth
    }
    return "Audio routed"
}

class MicLevelMonitor(private val context: Context, private val onLevelChanged: (Int) -> Unit) {
    private var audioRecord: AudioRecord? = null
    private var isRunning = false
    private var thread: Thread? = null

    fun start() {
        if (isRunning) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onLevelChanged(0)
            return
        }
        val sampleRate = 48000
        val minBufferSize = AudioRecord.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBufferSize <= 0) return
        audioRecord = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBufferSize)
        isRunning = true
        audioRecord?.startRecording()
        thread = Thread {
            val buffer = ShortArray(minBufferSize)
            while (isRunning) {
                val read = audioRecord?.read(buffer, 0, buffer.size) ?: 0
                if (read > 0) {
                    var sum = 0L
                    for (i in 0 until read) sum += abs(buffer[i].toInt())
                    val average = (sum / read).toInt()
                    onLevelChanged(((average / 32767f) * 1000).toInt().coerceIn(0, 100))
                }
                Thread.sleep(50)
            }
        }
        thread?.start()
    }

    fun stop() {
        isRunning = false
        try { audioRecord?.stop(); audioRecord?.release() } catch (_: Exception) {}
        audioRecord = null; thread = null; onLevelChanged(0)
    }
}