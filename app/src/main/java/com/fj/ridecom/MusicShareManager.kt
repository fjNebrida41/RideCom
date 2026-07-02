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
    private val onTransferStarted: (Int) -> Unit = {}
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

    fun startHostMusicServer() {
        if (running && isHostMode && serverSocket != null && !serverSocket!!.isClosed) {
            println("MusicShareManager: Host server already running")
            return
        }
        
        println("MusicShareManager: Starting Host music server")
        stop(emitStopped = false)
        
        isHostMode = true
        running = true
        isMusicServerWaiting = true
        println("MusicShareManager: Host music server started")

        hostThread = Thread {
            try {
                val server = ServerSocket().apply {
                    reuseAddress = true
                    soTimeout = 0
                    bind(InetSocketAddress("0.0.0.0", MUSIC_PORT))
                }
                serverSocket = server

                while (running) {
                    val accepted = try {
                        server.accept()
                    } catch (e: Exception) {
                        null
                    } ?: break 

                    if (!running) {
                        closeSocket(accepted)
                        break
                    }

                    println("MusicShareManager: Host accepted Joiner socket")
                    cleanupTransferSocketsOnly()
                    
                    transferSocket = accepted.apply {
                        tcpNoDelay = true
                        keepAlive = true
                    }

                    isMusicServerWaiting = false
                    isTransferReady = true
                    emitStatus("Music: joiner connected")

                    startContinuousReceiver(transferSocket!!)
// Do not break. Keep the host server alive so it can accept reconnects.
                }
            } catch (e: Exception) {
                if (running) {
                    emitStatus("Music server error: ${formatError(e)}")
                    isTransferReady = false
                    isMusicServerWaiting = false
                }
            }
        }.apply {
            name = "RideCom-Music-Host"
            start()
        }
    }

    fun connectAsJoiner(hostIp: String) {
        if (running && !isHostMode && transferSocket?.isConnected == true) return
        
        println("MusicShareManager: Connecting as Joiner")
        stop(emitStopped = false)
        
        isHostMode = false
        hostIpAddress = hostIp
        running = true
        isMusicConnecting = true
        println("MusicShareManager: Joiner connecting to Host $hostIp")

        joinerThread = Thread {
            try {
                emitStatus("Music: connecting to host...")
                val client = Socket()
                client.connect(InetSocketAddress(hostIp, MUSIC_PORT), CONNECT_TIMEOUT_MS)

                transferSocket = client
                isMusicConnecting = false
                isTransferReady = true
                emitStatus("Music: connected")
                
                startContinuousReceiver(client)
            } catch (e: Exception) {
                if (running) {
                    emitStatus("Music: connection failed")
                    isMusicConnecting = false
                    isTransferReady = false
                }
            }
        }.apply {
            name = "RideCom-Music-Joiner"
            start()
        }
    }

    fun sendMusic(index: Int, uri: Uri) {
        val socket = transferSocket

        if (!running || socket == null || socket.isClosed || !isTransferReady) {
            emitStatus("Music: channel not ready yet")
            return
        }

        Thread {
            synchronized(sendLock) {
                sending = true

                try {
                    val inputStream = context.contentResolver.openInputStream(uri) ?: return@synchronized
                    val fileSize = getFileSize(uri)

                    if (fileSize <= 0L || fileSize > MAX_MUSIC_FILE_SIZE_BYTES) {
                        emitStatus("Music: track ${index + 1} invalid or too large")
                        inputStream.close()
                        return@synchronized
                    }

                    emitStatus("Sending track ${index + 1}...")

                    val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                    socket.tcpNoDelay = true
                    output.writeInt(index)
                    output.writeLong(fileSize)
                    output.flush()

                    val buffer = ByteArray(BUFFER_SIZE)
                    var totalSent = 0L
                    var lastPercent = -1L

                    while (running) {
                        val read = inputStream.read(buffer)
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
                    inputStream.close()
                    emitStatus("Music: track ${index + 1} sent")
                } catch (e: Exception) {
                    if (running) {
                        emitStatus("Music send error")
                    }
                } finally {
                    sending = false
                }
            }
        }.start()
    }

    private fun startContinuousReceiver(socket: Socket) {
        receiverThread = Thread {
            try {
                val input = DataInputStream(BufferedInputStream(socket.getInputStream()))

                while (running && !socket.isClosed) {
                    val index = input.readInt()
                    val fileSize = input.readLong()

                    if (fileSize <= 0L || fileSize > MAX_MUSIC_FILE_SIZE_BYTES) {
                        skipBytes(input, fileSize)
                        continue
                    }

                    mainHandler.post { onTransferStarted(index) }
                    receiveOneMusicFile(input, index, fileSize)
                }
            } catch (e: Exception) {
                // Ignore socket close/read error
            } finally {
                closeSocket(socket)

                if (transferSocket == socket) {
                    transferSocket = null
                    isTransferReady = false
                    sending = false

                    if (isHostMode && running) {
                        isMusicServerWaiting = true
                        emitStatus("Music: waiting for joiner")
                    } else if (running) {
                        emitStatus("Music: disconnected")
                    }
                }
            }
        }.apply {
            name = "RideCom-Music-Receiver"
            start()
        }
    }

    private fun receiveOneMusicFile(input: DataInputStream, index: Int, fileSize: Long) {
        val finalFile = File(context.cacheDir, "ridecom_shared_music_$index.audio")

        try {
            FileOutputStream(finalFile).use { fileOutput ->
                val buffer = ByteArray(BUFFER_SIZE)
                var totalReceived = 0L
                var lastPercent = -1L

                while (running && totalReceived < fileSize) {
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
            }

            if (finalFile.exists() && finalFile.length() > 0L) {
                emitStatus("Music: track ${index + 1} ready")
                mainHandler.post { onMusicReceived(index, finalFile) }
            }
        } catch (e: Exception) {
            // Ignore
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
    }

    private fun cleanupAllSocketsAndThreads() {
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
    }

    fun stop(emitStopped: Boolean = true) {
        running = false
        cleanupAllSocketsAndThreads()
        isHostMode = false
        hostIpAddress = null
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

    private fun skipBytes(input: DataInputStream, byteCount: Long) {
        val buffer = ByteArray(BUFFER_SIZE)
        var remaining = byteCount

        while (running && remaining > 0L) {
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
