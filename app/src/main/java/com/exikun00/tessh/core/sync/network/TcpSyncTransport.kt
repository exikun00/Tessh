package com.exikun00.tessh.core.sync.network

import com.exikun00.tessh.core.sync.protocol.SyncFrameCodec
import com.exikun00.tessh.domain.sync.SyncConnection
import com.exikun00.tessh.domain.sync.SyncServer
import com.exikun00.tessh.domain.sync.SyncTransportFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import javax.inject.Inject
import javax.inject.Singleton

class TcpSyncConnection(
    private val socket: Socket
) : SyncConnection {

    private val input = BufferedInputStream(socket.getInputStream(), BUFFER_SIZE)
    private val output = BufferedOutputStream(socket.getOutputStream(), BUFFER_SIZE)
    private val writeMutex = Mutex()
    private val readMutex = Mutex()

    override val remoteAddress: String
        get() = socket.inetAddress?.hostAddress ?: "unknown"

    override suspend fun sendPlaintextFrame(payload: ByteArray) {
        withContext(Dispatchers.IO) {
            writeMutex.withLock {
                SyncFrameCodec.writeFrame(output, SyncFrameCodec.FRAME_PLAINTEXT, payload)
            }
        }
    }

    override suspend fun receivePlaintextFrame(): ByteArray = withContext(Dispatchers.IO) {
        readMutex.withLock {
            val frame = SyncFrameCodec.readFrame(input)
            if (frame.type != SyncFrameCodec.FRAME_PLAINTEXT) {
                throw IOException("Expected plaintext handshake frame, received type=${frame.type}")
            }
            frame.payload
        }
    }

    override suspend fun sendEncryptedFrame(payload: ByteArray) {
        withContext(Dispatchers.IO) {
            writeMutex.withLock {
                SyncFrameCodec.writeFrame(output, SyncFrameCodec.FRAME_ENCRYPTED, payload)
            }
        }
    }

    override suspend fun receiveEncryptedFrame(): ByteArray = withContext(Dispatchers.IO) {
        readMutex.withLock {
            val frame = SyncFrameCodec.readFrame(input)
            if (frame.type != SyncFrameCodec.FRAME_ENCRYPTED) {
                throw IOException("Expected encrypted sync frame, received type=${frame.type}")
            }
            frame.payload
        }
    }

    override fun close() {
        runCatching { socket.close() }
    }

    companion object {
        private const val BUFFER_SIZE = 32 * 1024
    }
}

class TcpSyncServer(
    private val serverSocket: ServerSocket
) : SyncServer {

    override val port: Int
        get() = serverSocket.localPort

    override suspend fun accept(): SyncConnection = withContext(Dispatchers.IO) {
        val client = serverSocket.accept()
        client.tcpNoDelay = true
        client.soTimeout = SOCKET_READ_TIMEOUT_MS
        TcpSyncConnection(client)
    }

    override fun close() {
        runCatching { serverSocket.close() }
    }

    companion object {
        private const val SOCKET_READ_TIMEOUT_MS = 30_000
    }
}

@Singleton
class TcpSyncTransportFactory @Inject constructor() : SyncTransportFactory {

    override suspend fun startServer(): SyncServer = withContext(Dispatchers.IO) {
        val server = ServerSocket()
        server.reuseAddress = true
        server.bind(InetSocketAddress(0))
        TcpSyncServer(server)
    }

    override suspend fun connect(host: String, port: Int, timeoutMs: Int): SyncConnection =
        withContext(Dispatchers.IO) {
            val socket = Socket()
            try {
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(host.trim(), port), timeoutMs)
                socket.soTimeout = SOCKET_READ_TIMEOUT_MS
                TcpSyncConnection(socket)
            } catch (t: Throwable) {
                runCatching { socket.close() }
                throw t
            }
        }

    override fun getLocalIpAddresses(): List<String> = runCatching {
        val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        val candidates = mutableListOf<Pair<Int, String>>()
        for (iface in interfaces) {
            if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
            val name = iface.name.lowercase()
            val priority = when {
                name.startsWith("wlan") || name.startsWith("wifi") -> 0
                name.startsWith("ap") || name.startsWith("swlan") -> 1
                name.startsWith("tun") || name.startsWith("tailscale") || name.startsWith("wg") -> 2
                name.startsWith("eth") -> 3
                else -> 4
            }
            for (addr in iface.inetAddresses.toList()) {
                if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                    val hostAddr = addr.hostAddress ?: continue
                    candidates.add(priority to hostAddr)
                }
            }
        }
        candidates
            .sortedBy { it.first }
            .map { it.second }
            .distinct()
    }.getOrDefault(emptyList())

    companion object {
        private const val SOCKET_READ_TIMEOUT_MS = 30_000
    }
}
