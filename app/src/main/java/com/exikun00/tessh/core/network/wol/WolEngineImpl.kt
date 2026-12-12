package com.exikun00.tessh.core.network.wol

import com.exikun00.tessh.domain.engine.WolEngine
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshException
import com.exikun00.tessh.domain.model.TesshResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WolEngineImpl @Inject constructor() : WolEngine {

    override fun validateMacAddress(mac: String): Boolean {
        val trimmed = mac.trim()
        return COLON_MAC_REGEX.matches(trimmed) || DASH_MAC_REGEX.matches(trimmed)
    }

    override fun buildMagicPacket(mac: String): ByteArray {
        val macBytes = parseMacBytes(mac)
            ?: throw TesshException(TesshError.InvalidMacAddress)

        val packet = ByteArray(MAGIC_PACKET_SIZE)
        for (i in 0 until SYNC_STREAM_LENGTH) {
            packet[i] = 0xFF.toByte()
        }
        for (rep in 0 until MAC_REPETITIONS) {
            val offset = SYNC_STREAM_LENGTH + rep * MAC_BYTE_LENGTH
            System.arraycopy(macBytes, 0, packet, offset, MAC_BYTE_LENGTH)
        }
        return packet
    }

    override suspend fun sendWakeOnLan(macAddress: String, port: Int): TesshResult<Unit> =
        withContext(Dispatchers.IO) {
            if (!validateMacAddress(macAddress)) {
                return@withContext TesshResult.Failure(TesshError.InvalidMacAddress)
            }

            val magicPacket = try {
                buildMagicPacket(macAddress)
            } catch (e: TesshException) {
                return@withContext TesshResult.Failure(e.error)
            }

            val primaryPort = if (port in 1..65535) port else FALLBACK_WOL_PORT
            val portsToTry = if (primaryPort == FALLBACK_WOL_PORT) {
                listOf(primaryPort)
            } else {
                listOf(primaryPort, FALLBACK_WOL_PORT)
            }

            val targets = collectBroadcastAddresses()
            var anySent = false
            var lastError: Throwable? = null

            try {
                DatagramSocket().use { socket ->
                    socket.broadcast = true

                    // First send on primary configured port to all subnet broadcasts + 255.255.255.255
                    for (address in targets) {
                        try {
                            socket.send(DatagramPacket(magicPacket, magicPacket.size, address, primaryPort))
                            anySent = true
                        } catch (t: Throwable) {
                            lastError = t
                        }
                    }

                    // Fallback to port 7 if primary port failed completely or for NICs listening on port 7
                    if (portsToTry.size > 1 && !anySent) {
                        for (address in targets) {
                            try {
                                socket.send(
                                    DatagramPacket(magicPacket, magicPacket.size, address, FALLBACK_WOL_PORT)
                                )
                                anySent = true
                            } catch (t: Throwable) {
                                lastError = t
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                lastError = t
            }

            if (anySent) {
                TesshResult.Success(Unit)
            } else {
                TesshResult.Failure(
                    TesshError.Unknown(
                        lastError?.message ?: "No se pudo enviar el paquete Wake-on-LAN"
                    )
                )
            }
        }

    internal fun parseMacBytes(mac: String): ByteArray? {
        if (!validateMacAddress(mac)) return null
        val trimmed = mac.trim()
        val separator = if (trimmed.contains(':')) ':' else '-'
        val parts = trimmed.split(separator)
        if (parts.size != MAC_BYTE_LENGTH) return null

        val result = ByteArray(MAC_BYTE_LENGTH)
        for (i in 0 until MAC_BYTE_LENGTH) {
            val value = parts[i].toIntOrNull(16) ?: return null
            result[i] = value.toByte()
        }
        return result
    }

    private fun collectBroadcastAddresses(): List<InetAddress> {
        val addresses = LinkedHashSet<InetAddress>()
        runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces != null && interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                for (ifaceAddr in iface.interfaceAddresses) {
                    val broadcast = ifaceAddr.broadcast
                    if (broadcast is Inet4Address) {
                        addresses.add(broadcast)
                    }
                }
            }
        }
        runCatching {
            addresses.add(InetAddress.getByName(GLOBAL_BROADCAST_IP))
        }
        return addresses.toList()
    }

    companion object {
        const val SYNC_STREAM_LENGTH = 6
        const val MAC_BYTE_LENGTH = 6
        const val MAC_REPETITIONS = 16
        const val MAGIC_PACKET_SIZE = SYNC_STREAM_LENGTH + MAC_BYTE_LENGTH * MAC_REPETITIONS // 102
        const val FALLBACK_WOL_PORT = 7
        const val GLOBAL_BROADCAST_IP = "255.255.255.255"

        private val COLON_MAC_REGEX = Regex("^([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}$")
        private val DASH_MAC_REGEX = Regex("^([0-9A-Fa-f]{2}-){5}[0-9A-Fa-f]{2}$")
    }
}
