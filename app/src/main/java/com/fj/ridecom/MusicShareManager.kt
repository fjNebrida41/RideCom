package com.fj.ridecom

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

class MusicShareManager(
    private val context: Context,
    private val onStatus: (String) -> Unit,
    private val onMusicReceived: (Int, File) -> Unit,
    private val onTransferStarted: (Int) -> Unit = {},
    private val onChannelStateChanged: (MusicChannelState) -> Unit = {}
) {
    companion object {
        const val MUSIC_PORT = 8990
        private const val CONNECT_TIMEOUT_MS = 6000
        private const val RETRY_DELAY_MS = 2000L

        // Better for large MP3 files like 90MB-300MB.
        private const val BUFFER_SIZE = 256 * 1024

        // Allows long MP3 files up to 300 MB.
        private const val MAX_MUSIC_FILE_SIZE_BYTES = 300L * 1024L * 1024L
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sendLock = Any()

    @Volatile
    private var running = false

    @Volatile
    private var isHostMode = false

    @Volatile
    var isTransferReady = false
        private set

    @Volatile
    var isMusicServerWaiting = false
        private set

    @Volatile
    var isMusicConnecting = false
        private set

    @Volatile
    private var sending = false

    @Volatile
    private var hostIpAddress: String? = null

    @Volatile
    private var musicGenerationId = 0

    @Volatile
    private var retryCount = 0

    private var serverSocket: ServerSocket? = null
    private var transferSocket: Socket? = null
    private var hostThread: Thread? = null
    private var joinerThread: Thread? = null
    private var receiverThread: Thread? = null

    fun startHostMusicServer(forceRestart: Boolean = false) {
        if (!forceRestart && running && isHostMode && serverSocket != null && !serverSocket!!.isClosed) {
            println("MusicShareManager: Host server already running gen $musicGenerationId")
            return
        }
        
        musicGenerationId++
        val currentGen = musicGenerationId
        println("MusicShareManager: Starting Host music server gen $currentGen (forceRestart=$forceRestart)")

        if (forceRestart) {
            cleanupAllSocketsAndThreads()
        } else {
            stop(emitStopped = false)
        }
        
        isHostMode = true
        running = true
        isMusicServerWaiting = true
        onChannelStateChanged(MusicChannelState.WaitingForJoiner)
        println("MusicShareManager: Host music server started")

        hostThread = Thread {
            try {
                println("MusicShareManager: Host waiting for Joiner gen $currentGen")
                val server = ServerSocket().apply {
                    reuseAddress = true
                    soTimeout = 0 // wait indefinitely for accept
                    bind(InetSocketAddress("0.0.0.0", MUSIC_PORT))
                }
                serverSocket = server
                println("MusicShareManager: Host server listening on port $MUSIC_PORT gen $currentGen")

                while (running && currentGen == musicGenerationId) {
                    if (transferSocket == null || !isTransferReady) {
                        emitStatus("Music: waiting for joiner...")
                    }
                    
                    val accepted = try {
                        server.accept()
                    } catch (e: Exception) {
                        println("MusicShareManager: Host accept interrupted gen $currentGen: ${e.message}")
                        null
                    } ?: break

                    if (!running || currentGen != musicGenerationId) {
                        println("MusicShareManager: Host rejected socket due to gen mismatch or shutdown (Current: $musicGenerationId, Thread: $currentGen)")
                        closeSocket(accepted)
                        break
                    }

                    println("MusicShareManager: Host accepted Joiner socket gen $currentGen")
                    
                    // Close only the old transfer socket if any, NOT the server socket
                    cleanupTransferSocketsOnly() 
                    
                    // Restore flags after cleanupTransferSocketsOnly reset them
                    running = true
                    
                    transferSocket = accepted.apply {
                        tcpNoDelay = true
                        keepAlive = true
                        soTimeout = 10000 
                    }

                    isMusicServerWaiting = false
                    isTransferReady = true
                    onChannelStateChanged(MusicChannelState.Connected)
                    emitStatus("Music: joiner connected")
                    println("MusicShareManager: Host MusicChannelState.Connected gen $currentGen")
                    
                    startContinuousReceiver(transferSocket!!, currentGen)
                    // Once connected, we break the accept loop so we don't immediately overwrite status
                    // Failure will trigger handleMusicChannelFailure which restarts the server
                    break
                }
            } catch (e: Exception) {
                if (running && currentGen == musicGenerationId) {
                    println("MusicShareManager: Host server error gen $currentGen: ${formatError(e)}")
                    emitStatus("Music server error: ${formatError(e)}")
                    isTransferReady = false
                    isMusicServerWaiting = false
                    onChannelStateChanged(MusicChannelState.Failed)
                }
            } finally {
                println("MusicShareManager: Host server thread exiting gen $currentGen")
            }
        }.apply {
            name = "RideCom-Music-Host-$currentGen"
            start()
        }
    }

    fun connectAsJoiner(hostIp: String, forceReconnect: Boolean = false) {
        if (!forceReconnect && running && !isHostMode && transferSocket?.isConnected == true) return
        
        musicGenerationId++
        val currentGen = musicGenerationId
        println("MusicShareManager: Connecting as Joiner gen $currentGen")
        retryCount = 0

        if (forceReconnect) {
            cleanupTransferSocketsOnly()
        } else {
            stop(emitStopped = false)
        }
        
        isHostMode = false
        hostIpAddress = hostIp
        running = true
        isMusicConnecting = true
        onChannelStateChanged(MusicChannelState.Connecting)
        println("MusicShareManager: Joiner connecting to Host $hostIp")

        startJoinerConnectionLoop(hostIp, currentGen)
    }

    private fun startJoinerConnectionLoop(hostIp: String, currentGen: Int) {
        joinerThread = Thread {
            while (running && currentGen == musicGenerationId && retryCount < 5) {
                try {
                    emitStatus("Music: connecting to host...")

                    val client = Socket()
                    client.tcpNoDelay = true
                    client.keepAlive = true
                    client.soTimeout = 10000
                    client.connect(InetSocketAddress(hostIp, MUSIC_PORT), CONNECT_TIMEOUT_MS)

                    if (currentGen != musicGenerationId) {
                        println("MusicShareManager: Joiner rejected connection due to gen mismatch gen $currentGen")
                        closeSocket(client)
                        break
                    }

                    transferSocket = client
                    isMusicConnecting = false
                    isTransferReady = true
                    retryCount = 0
                    onChannelStateChanged(MusicChannelState.Connected)
                    emitStatus("Music: connected to host")
                    println("MusicShareManager: Joiner connected to Host socket gen $currentGen")
                    println("MusicShareManager: Joiner MusicChannelState.Connected gen $currentGen")

                    startContinuousReceiver(client, currentGen)
                    break 
                } catch (e: Exception) {
                    if (running && currentGen == musicGenerationId) {
                        retryCount++
                        if (retryCount >= 5) {
                            println("MusicShareManager: Joiner connection failed after retries gen $currentGen")
                            emitStatus("Music: connection failed")
                            isMusicConnecting = false
                            isTransferReady = false
                            onChannelStateChanged(MusicChannelState.Failed)
                        } else {
                            onChannelStateChanged(MusicChannelState.Reconnecting)
                            emitStatus("Music: reconnecting... ($retryCount/5)")
                            sleepQuietly(RETRY_DELAY_MS + 1000)
                        }
                    } else {
                        break
                    }
                }
            }
        }.apply {
            name = "RideCom-Music-Joiner-$currentGen"
            start()
        }
    }

    fun sendMusic(index: Int, uri: Uri, connectionStatus: String) {
        if (connectionStatus != "Connected") {
            emitStatus("Music: voice session not connected")
            return
        }
        
        val socket = transferSocket
        val currentGen = musicGenerationId

        if (!running || socket == null || socket.isClosed || !isTransferReady) {
            emitStatus("Music: channel not ready yet")
            return
        }

        Thread {
            synchronized(sendLock) {
                if (sending) return@synchronized
                sending = true

                try {
                    val inputStream = context.contentResolver.openInputStream(uri)

                    if (inputStream == null) {
                        emitStatus("Music: failed to open track ${index + 1}")
                        return@synchronized
                    }

                    val fileSize = getFileSize(uri)

                    if (fileSize <= 0L) {
                        emitStatus("Music: invalid file size for track ${index + 1}")
                        inputStream.close()
                        return@synchronized
                    }

                    if (fileSize > MAX_MUSIC_FILE_SIZE_BYTES) {
                        emitStatus("Music: track ${index + 1} too large. Max is 300 MB")
                        inputStream.close()
                        return@synchronized
                    }

                    emitStatus("Sending track ${index + 1}...")

                    val output = DataOutputStream(
                        BufferedOutputStream(socket.getOutputStream())
                    )

                    output.writeInt(index)
                    output.writeLong(fileSize)
                    output.flush()

                    val bufferedInput = BufferedInputStream(inputStream)
                    val buffer = ByteArray(BUFFER_SIZE)
                    var totalSent = 0L
                    var lastPercent = -1L

                    while (running && currentGen == musicGenerationId) {
                        val read = bufferedInput.read(buffer)

                        if (read == -1) break

                        output.write(buffer, 0, read)
                        totalSent += read.toLong()

                        val percent = ((totalSent * 100L) / fileSize).coerceIn(0L, 100L)

                        if (percent != lastPercent) {
                            lastPercent = percent
                            emitStatus("Music: sending track ${index + 1} ($percent%)")
                        }
                    }

                    output.flush()
                    bufferedInput.close()

                    if (totalSent == fileSize) {
                        emitStatus("Music: track ${index + 1} sent")
                    } else {
                        emitStatus("Music: track ${index + 1} send incomplete")
                    }
                } catch (e: Exception) {
                    if (running && currentGen == musicGenerationId) {
                        val error = formatError(e)
                        emitStatus("Music send error: $error")
                        
                        if (error.contains("Broken pipe", ignoreCase = true) || error.contains("Socket closed", ignoreCase = true)) {
                            handleMusicChannelFailure(currentGen)
                        }
                    }
                } finally {
                    sending = false
                }
            }
        }.apply {
            name = "RideCom-Music-Sender-$currentGen"
            start()
        }
    }

    private fun handleMusicChannelFailure(currentGen: Int) {
        if (currentGen != musicGenerationId) return
        isTransferReady = false
        onChannelStateChanged(MusicChannelState.Reconnecting)
        emitStatus("Music connection lost")
        println("MusicShareManager: Music channel failure handled gen $currentGen")
        
        if (isHostMode) {
            startHostMusicServer(forceRestart = true)
        } else if (hostIpAddress != null) {
            connectAsJoiner(hostIpAddress!!, forceReconnect = true)
        }
    }

    private fun startContinuousReceiver(socket: Socket, currentGen: Int) {
        receiverThread = Thread {
            try {
                val input = DataInputStream(
                    BufferedInputStream(socket.getInputStream())
                )

                while (running && currentGen == musicGenerationId && !socket.isClosed) {
                    val index = try {
                        input.readInt()
                    } catch (e: Exception) {
                        if (running && currentGen == musicGenerationId) {
                            emitStatus("Music: peer disconnected")
                            println("MusicShareManager: Peer disconnected during readInt gen $currentGen")
                            handleMusicChannelFailure(currentGen)
                        }
                        break
                    }

                    val fileSize = try {
                        input.readLong()
                    } catch (e: Exception) {
                        if (running && currentGen == musicGenerationId) {
                            emitStatus("Music: peer disconnected")
                            println("MusicShareManager: Peer disconnected during readLong gen $currentGen")
                            handleMusicChannelFailure(currentGen)
                        }
                        break
                    }

                    if (fileSize <= 0L) {
                        emitStatus("Music: invalid incoming track")
                        continue
                    }

                    if (fileSize > MAX_MUSIC_FILE_SIZE_BYTES) {
                        emitStatus("Music: incoming track too large")
                        skipBytes(input, fileSize, currentGen)
                        continue
                    }

                    mainHandler.post {
                        onTransferStarted(index)
                    }

                    receiveOneMusicFile(input, index, fileSize, currentGen)
                }
            } catch (e: Exception) {
                if (running && currentGen == musicGenerationId) {
                    emitStatus("Music receive error: ${formatError(e)}")
                }
            } finally {
                closeSocket(socket)

                if (transferSocket == socket) {
                    transferSocket = null
                }
            }
        }.apply {
            name = "RideCom-Music-Receiver-$currentGen"
            start()
        }
    }

    private fun receiveOneMusicFile(input: DataInputStream, index: Int, fileSize: Long, currentGen: Int) {
        val tempFile = File(context.cacheDir, "ridecom_shared_music_temp_${currentGen}_$index.audio")
        val finalFile = File(context.cacheDir, "ridecom_shared_music_$index.audio")

        try {
            FileOutputStream(tempFile).use { fileOutput ->
                val buffer = ByteArray(BUFFER_SIZE)
                var totalReceived = 0L
                var lastPercent = -1L

                emitStatus("Music: receiving track ${index + 1}...")

                while (running && currentGen == musicGenerationId && totalReceived < fileSize) {
                    val remaining = fileSize - totalReceived
                    val readSize = minOf(buffer.size.toLong(), remaining).toInt()
                    val read = input.read(buffer, 0, readSize)

                    if (read == -1) break

                    fileOutput.write(buffer, 0, read)
                    totalReceived += read.toLong()

                    val percent = ((totalReceived * 100L) / fileSize).coerceIn(0L, 100L)

                    if (percent != lastPercent) {
                        lastPercent = percent
                        emitStatus("Music: receiving track ${index + 1} ($percent%)")
                    }
                }

                fileOutput.flush()

                if (totalReceived != fileSize) {
                    emitStatus("Music: track ${index + 1} receive incomplete")
                    return
                }
            }

            if (currentGen != musicGenerationId) return

            if (finalFile.exists()) {
                finalFile.delete()
            }

            val renamed = tempFile.renameTo(finalFile)

            val readyFile = if (renamed) finalFile else tempFile

            if (readyFile.exists() && readyFile.length() > 0L) {
                emitStatus("Music: track ${index + 1} ready")
                println("MusicShareManager: Track $index ready ($readyFile) gen $currentGen")

                mainHandler.post {
                    onMusicReceived(index, readyFile)
                }
            } else {
                emitStatus("Music: received track ${index + 1} is empty")
            }
        } catch (e: Exception) {
            if (running && currentGen == musicGenerationId) {
                emitStatus("Music receive track error: ${formatError(e)}")
            }
        }
    }

    fun cleanupTransferSocketsOnly() {
        isTransferReady = false
        isMusicConnecting = false
        sending = false

        try {
            transferSocket?.close()
        } catch (_: Exception) {
        }
        transferSocket = null
        
        receiverThread?.interrupt()
        receiverThread = null
    }

    private fun cleanupAllSocketsAndThreads() {
        println("MusicShareManager: Cleaning up all sockets and threads gen $musicGenerationId")
        isTransferReady = false
        isMusicConnecting = false
        isMusicServerWaiting = false
        sending = false

        try {
            transferSocket?.close()
        } catch (_: Exception) {
        }
        transferSocket = null

        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null

        receiverThread?.interrupt()
        receiverThread = null
        
        hostThread?.interrupt()
        hostThread = null
        
        joinerThread?.interrupt()
        joinerThread = null
    }

    fun stop(emitStopped: Boolean = true) {
        println("MusicShareManager: Stopping MusicShareManager gen $musicGenerationId")
        musicGenerationId++
        running = false
        cleanupAllSocketsAndThreads()
        isHostMode = false
        hostIpAddress = null
        onChannelStateChanged(MusicChannelState.Idle)
        if (emitStopped) emitStatus("Music: stopped")
    }

    private fun getFileSize(uri: Uri): Long {
        return try {
            val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
            val size = descriptor?.statSize ?: -1L
            descriptor?.close()
            size
        } catch (_: Exception) {
            -1L
        }
    }

    private fun skipBytes(input: DataInputStream, byteCount: Long, currentGen: Int) {
        val buffer = ByteArray(BUFFER_SIZE)
        var remaining = byteCount

        while (running && currentGen == musicGenerationId && remaining > 0L) {
            val readSize = minOf(buffer.size.toLong(), remaining).toInt()
            val read = input.read(buffer, 0, readSize)

            if (read == -1) break

            remaining -= read.toLong()
        }
    }

    private fun emitStatus(message: String) {
        mainHandler.post {
            onStatus(message)
        }
    }

    private fun sleepQuietly(delayMs: Long) {
        try {
            Thread.sleep(delayMs)
        } catch (_: Exception) {
        }
    }

    private fun closeSocket(socket: Socket?) {
        try {
            socket?.close()
        } catch (_: Exception) {
        }
    }

    private fun formatError(e: Exception): String {
        return "${e.javaClass.simpleName}: ${e.localizedMessage ?: "no message"}"
    }
}
