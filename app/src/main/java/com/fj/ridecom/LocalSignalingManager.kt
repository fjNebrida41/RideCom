package com.fj.ridecom

import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class LocalSignalingManager(
    private val onStatus: (String) -> Unit,
    private val onConnected: () -> Unit,
    private val onMessage: (JSONObject) -> Unit
) {
    companion object {
        const val DEFAULT_PORT = 8989
        private const val CONNECT_TIMEOUT_MS = 8000
    }

    private var serverSocket: ServerSocket? = null
    private var socket: Socket? = null
    private var writer: BufferedWriter? = null

    private var serverThread: Thread? = null
    private var clientThread: Thread? = null
    private var readerThread: Thread? = null
    private var writerThread: Thread? = null

    private val outgoingMessages = LinkedBlockingQueue<String>()

    @Volatile
    private var running = false

    @Volatile
    private var connected = false

    fun startServer(port: Int = DEFAULT_PORT) {
        stop()
        running = true
        connected = false

        serverThread = Thread {
            try {
                onStatus("Starting host server...")
                val server = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress("0.0.0.0", port))
                }
                serverSocket = server

                while (running) {
                    onStatus("Waiting for joiner...")
                    val acceptedSocket = try {
                        server.accept()
                    } catch (e: Exception) {
                        if (running) onStatus("Accept error: ${e.message}")
                        null
                    } ?: continue

                    if (!running) {
                        safeCloseSocket(acceptedSocket)
                        break
                    }

                    // Clean up previous connection if it exists
                    stopSignalingThreads()

                    socket = acceptedSocket.apply {
                        tcpNoDelay = true
                        keepAlive = true
                    }

                    writer = BufferedWriter(OutputStreamWriter(socket!!.getOutputStream()))
                    connected = true
                    onStatus("Joiner connected")

                    startWriter()
                    startReader(socket!!)

                    onConnected()
                    // Keep the loop running to accept a new connection if the current one is lost
                }
            } catch (e: Exception) {
                if (running) {
                    onStatus("Server error: ${formatError(e)}")
                }
            }
        }.apply {
            name = "RideCom-Signaling-Server"
            start()
        }
    }

    fun connectToServer(hostIp: String, port: Int = DEFAULT_PORT) {
        stop()
        running = true
        connected = false

        clientThread = Thread {
            try {
                onStatus("Connecting to host $hostIp:$port...")

                val client = Socket()
                client.tcpNoDelay = true
                client.keepAlive = true
                client.connect(InetSocketAddress(hostIp, port), CONNECT_TIMEOUT_MS)

                if (!running) {
                    safeCloseSocket(client)
                    return@Thread
                }

                socket = client
                writer = BufferedWriter(OutputStreamWriter(client.getOutputStream()))

                connected = true
                onStatus("Connected to host")

                startWriter()
                startReader(client)

                onConnected()
            } catch (e: Exception) {
                if (running) {
                    onStatus("Connect error: ${formatError(e)}")
                }
            }
        }.apply {
            name = "RideCom-Signaling-Client"
            start()
        }
    }

    fun send(message: JSONObject): Boolean {
        if (!running || !connected) {
            return false
        }

        return try {
            outgoingMessages.offer(message.toString())
            true
        } catch (e: Exception) {
            if (running) {
                onStatus("Queue send error: ${formatError(e)}")
            }
            false
        }
    }

    fun isConnected(): Boolean {
        return running && connected && socket?.isConnected == true && socket?.isClosed == false
    }

    private fun startWriter() {
        if (writerThread?.isAlive == true) return

        writerThread = Thread {
            while (running) {
                try {
                    val message = outgoingMessages.poll(500, TimeUnit.MILLISECONDS) ?: continue
                    val activeWriter = writer

                    if (activeWriter == null || !connected) {
                        continue
                    }

                    activeWriter.write(message)
                    activeWriter.newLine()
                    activeWriter.flush()
                } catch (e: Exception) {
                    connected = false

                    if (running) {
                        onStatus("Send error: ${formatError(e)}")
                    }

                    break
                }
            }
        }.apply {
            name = "RideCom-Signaling-Writer"
            start()
        }
    }

    private fun startReader(activeSocket: Socket) {
        readerThread = Thread {
            try {
                val reader = BufferedReader(InputStreamReader(activeSocket.getInputStream()))

                while (running && !activeSocket.isClosed) {
                    val line = reader.readLine() ?: break

                    if (line.isBlank()) continue

                    try {
                        val json = JSONObject(line)
                        onMessage(json)
                    } catch (e: Exception) {
                        onStatus("Invalid message: ${formatError(e)}")
                    }
                }

                connected = false

                if (running) {
                    onStatus("Signal connection closed")
                }
            } catch (e: Exception) {
                connected = false

                if (running) {
                    onStatus("Reader error: ${formatError(e)}")
                }
            }
        }.apply {
            name = "RideCom-Signaling-Reader"
            start()
        }
    }

    private fun stopSignalingThreads() {
        connected = false
        try {
            writer?.close()
        } catch (_: Exception) {
        }
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        writer = null
        socket = null
        
        readerThread?.interrupt()
        writerThread?.interrupt()
        readerThread = null
        writerThread = null
    }

    fun stop() {
        running = false
        stopSignalingThreads()

        outgoingMessages.clear()

        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        serverThread = null
        clientThread = null
    }

    private fun safeCloseSocket(target: Socket?) {
        try {
            target?.close()
        } catch (_: Exception) {
        }
    }

    private fun formatError(e: Exception): String {
        return "${e.javaClass.simpleName}: ${e.localizedMessage ?: "no message"}"
    }
}