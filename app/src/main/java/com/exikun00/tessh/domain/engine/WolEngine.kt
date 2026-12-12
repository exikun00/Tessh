package com.exikun00.tessh.domain.engine

import com.exikun00.tessh.domain.model.TesshResult

interface WolEngine {
    fun validateMacAddress(mac: String): Boolean

    fun buildMagicPacket(mac: String): ByteArray

    suspend fun sendWakeOnLan(macAddress: String, port: Int = 9): TesshResult<Unit>
}
