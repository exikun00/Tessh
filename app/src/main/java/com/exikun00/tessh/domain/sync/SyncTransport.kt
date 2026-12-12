package com.exikun00.tessh.domain.sync

import kotlinx.coroutines.flow.Flow
import java.io.Closeable

interface SyncConnection : Closeable {
    val remoteAddress: String
    suspend fun sendPlaintextFrame(payload: ByteArray)
    suspend fun receivePlaintextFrame(): ByteArray
    suspend fun sendEncryptedFrame(payload: ByteArray)
    suspend fun receiveEncryptedFrame(): ByteArray
}

interface SyncServer : Closeable {
    val port: Int
    suspend fun accept(): SyncConnection
}

interface SyncTransportFactory {
    suspend fun startServer(): SyncServer
    suspend fun connect(host: String, port: Int, timeoutMs: Int = 8_000): SyncConnection
    fun getLocalIpAddresses(): List<String>
}

interface SyncDiscoveryService {
    fun discoverAndAdvertise(
        identity: SyncDeviceIdentity,
        serverPort: Int
    ): Flow<List<DiscoveredSyncDevice>>
}
