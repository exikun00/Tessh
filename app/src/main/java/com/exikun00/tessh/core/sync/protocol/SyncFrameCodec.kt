package com.exikun00.tessh.core.sync.protocol

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

object SyncFrameCodec {
    const val FRAME_PLAINTEXT: Byte = 0x01
    const val FRAME_ENCRYPTED: Byte = 0x02
    const val MAX_FRAME_BYTES: Int = 16 * 1024 * 1024 // 16 MiB

    data class Frame(
        val type: Byte,
        val payload: ByteArray
    )

    fun writeFrame(output: OutputStream, type: Byte, payload: ByteArray) {
        if (payload.size > MAX_FRAME_BYTES) {
            throw IOException("Sync frame exceeds maximum size (${payload.size} > $MAX_FRAME_BYTES)")
        }
        val dataOut = DataOutputStream(output)
        dataOut.writeByte(type.toInt())
        dataOut.writeInt(payload.size)
        dataOut.write(payload)
        dataOut.flush()
    }

    fun readFrame(input: InputStream): Frame {
        val dataIn = DataInputStream(input)
        val typeByte = try {
            dataIn.readByte()
        } catch (e: EOFException) {
            throw IOException("Sync connection closed by peer", e)
        }
        if (typeByte != FRAME_PLAINTEXT && typeByte != FRAME_ENCRYPTED) {
            throw IOException("Unknown sync frame type: $typeByte")
        }
        val length = dataIn.readInt()
        if (length < 0 || length > MAX_FRAME_BYTES) {
            throw IOException("Invalid sync frame length: $length")
        }
        val payload = ByteArray(length)
        dataIn.readFully(payload)
        return Frame(type = typeByte, payload = payload)
    }
}
