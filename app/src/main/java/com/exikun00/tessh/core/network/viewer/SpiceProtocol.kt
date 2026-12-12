package com.exikun00.tessh.core.network.viewer

import com.exikun00.tessh.domain.model.TesshError
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.spec.MGF1ParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

/**
 * Official SPICE v2 (`REDQ`) protocol constants (`spice/protocol.h`, `spice/enums.h`, `spice/vd_agent.h`).
 */
object SpiceConstants {
    const val MAGIC = "REDQ"
    const val MAJOR_VERSION = 2
    const val MINOR_VERSION = 2

    const val LINK_HEADER_SIZE = 16
    const val LINK_MESS_FIXED_SIZE = 18
    const val TICKET_PUBKEY_BYTES = 162
    const val TICKET_ENCRYPTED_BYTES = 128

    // Channel types (SPICE_CHANNEL_*)
    const val CHANNEL_MAIN = 1
    const val CHANNEL_DISPLAY = 2
    const val CHANNEL_INPUTS = 3
    const val CHANNEL_CURSOR = 4
    const val CHANNEL_PLAYBACK = 5
    const val CHANNEL_RECORD = 6

    // Link error codes (SPICE_LINK_ERR_*)
    const val LINK_ERR_OK = 0
    const val LINK_ERR_ERROR = 1
    const val LINK_ERR_INVALID_MAGIC = 2
    const val LINK_ERR_INVALID_DATA = 3
    const val LINK_ERR_VERSION_MISMATCH = 4
    const val LINK_ERR_NEED_SECURED = 5
    const val LINK_ERR_NEED_UNSECURED = 6
    const val LINK_ERR_PERMISSION_DENIED = 7
    const val LINK_ERR_BAD_CONNECTION_ID = 8
    const val LINK_ERR_CHANNEL_NOT_AVAILABLE = 9

    // Common capability bit indices (SPICE_COMMON_CAP_*)
    const val COMMON_CAP_PROTOCOL_AUTH_SELECTION = 0
    const val COMMON_CAP_AUTH_SPICE = 1
    const val COMMON_CAP_AUTH_SASL = 2
    const val COMMON_CAP_MINI_HEADER = 3

    // Main channel capability bit indices (SPICE_MAIN_CAP_*)
    const val MAIN_CAP_SEMI_SEAMLESS_MIGRATE = 0
    const val MAIN_CAP_NAME_AND_UUID = 1
    const val MAIN_CAP_AGENT_CONNECTED_TOKENS = 2
    const val MAIN_CAP_SEAMLESS_MIGRATE = 3

    // Display channel capability bit indices (SPICE_DISPLAY_CAP_*)
    const val DISPLAY_CAP_SIZED_STREAM = 0
    const val DISPLAY_CAP_MONITORS_CONFIG = 1
    const val DISPLAY_CAP_COMPOSITE = 2
    const val DISPLAY_CAP_A8_SURFACE = 3
    const val DISPLAY_CAP_STREAM_REPORT = 4
    const val DISPLAY_CAP_LZ4_COMPRESSION = 5
    const val DISPLAY_CAP_PREF_COMPRESSION = 6
    const val DISPLAY_CAP_GL_SCANOUT = 7
    const val DISPLAY_CAP_MULTI_CODEC = 8
    const val DISPLAY_CAP_CODEC_MJPEG = 9

    // Common server-to-client messages (SPICE_MSG_*)
    const val MSG_MIGRATE = 1
    const val MSG_MIGRATE_DATA = 2
    const val MSG_SET_ACK = 3
    const val MSG_PING = 4
    const val MSG_WAIT_FOR_CHANNELS = 5
    const val MSG_DISCONNECTING = 6
    const val MSG_NOTIFY = 7
    const val MSG_LIST = 8

    // Common client-to-server messages (SPICE_MSGC_*)
    const val MSGC_ACK_SYNC = 1
    const val MSGC_ACK = 2
    const val MSGC_PONG = 3
    const val MSGC_MIGRATE_FLUSH_MARK = 4
    const val MSGC_MIGRATE_DATA = 5
    const val MSGC_DISCONNECTING = 6

    // Main channel server-to-client messages (SPICE_MSG_MAIN_*)
    const val MSG_MAIN_MIGRATE_BEGIN = 101
    const val MSG_MAIN_MIGRATE_CANCEL = 102
    const val MSG_MAIN_INIT = 103
    const val MSG_MAIN_CHANNELS_LIST = 104
    const val MSG_MAIN_MOUSE_MODE = 105
    const val MSG_MAIN_MULTI_MEDIA_TIME = 106
    const val MSG_MAIN_AGENT_CONNECTED = 107
    const val MSG_MAIN_AGENT_DISCONNECTED = 108
    const val MSG_MAIN_AGENT_DATA = 109
    const val MSG_MAIN_AGENT_TOKEN = 110
    const val MSG_MAIN_MIGRATE_SWITCH_HOST = 111
    const val MSG_MAIN_MIGRATE_END = 112
    const val MSG_MAIN_NAME = 113
    const val MSG_MAIN_UUID = 114
    const val MSG_MAIN_AGENT_CONNECTED_TOKENS = 115

    // Main channel client-to-server messages (SPICE_MSGC_MAIN_*)
    const val MSGC_MAIN_CLIENT_INFO = 101
    const val MSGC_MAIN_MIGRATE_CONNECTED = 102
    const val MSGC_MAIN_MIGRATE_CONNECT_ERROR = 103
    const val MSGC_MAIN_ATTACH_CHANNELS = 104
    const val MSGC_MAIN_MOUSE_MODE_REQUEST = 105
    const val MSGC_MAIN_AGENT_START = 106
    const val MSGC_MAIN_AGENT_DATA = 107
    const val MSGC_MAIN_AGENT_TOKEN = 108

    // Mouse modes (SPICE_MOUSE_MODE_*)
    const val MOUSE_MODE_SERVER = 1
    const val MOUSE_MODE_CLIENT = 2

    // Display channel server-to-client messages (SPICE_MSG_DISPLAY_*)
    const val MSG_DISPLAY_MODE = 101
    const val MSG_DISPLAY_MARK = 102
    const val MSG_DISPLAY_RESET = 103
    const val MSG_DISPLAY_COPY_BITS = 104
    const val MSG_DISPLAY_INVAL_LIST = 105
    const val MSG_DISPLAY_INVAL_ALL_PIXMAPS = 106
    const val MSG_DISPLAY_INVAL_PALETTE = 107
    const val MSG_DISPLAY_INVAL_ALL_PALETTES = 108
    const val MSG_DISPLAY_STREAM_CREATE = 122
    const val MSG_DISPLAY_STREAM_DATA = 123
    const val MSG_DISPLAY_STREAM_CLIP = 124
    const val MSG_DISPLAY_STREAM_DESTROY = 125
    const val MSG_DISPLAY_STREAM_DESTROY_ALL = 126
    const val MSG_DISPLAY_DRAW_FILL = 302
    const val MSG_DISPLAY_DRAW_OPAQUE = 303
    const val MSG_DISPLAY_DRAW_COPY = 304
    const val MSG_DISPLAY_DRAW_BLEND = 305
    const val MSG_DISPLAY_DRAW_BLACKNESS = 306
    const val MSG_DISPLAY_DRAW_WHITENESS = 307
    const val MSG_DISPLAY_DRAW_INVERS = 308
    const val MSG_DISPLAY_DRAW_ROP3 = 309
    const val MSG_DISPLAY_DRAW_STROKE = 310
    const val MSG_DISPLAY_DRAW_TEXT = 311
    const val MSG_DISPLAY_DRAW_TRANSPARENT = 312
    const val MSG_DISPLAY_DRAW_ALPHA_BLEND = 313
    const val MSG_DISPLAY_SURFACE_CREATE = 314
    const val MSG_DISPLAY_SURFACE_DESTROY = 315
    const val MSG_DISPLAY_STREAM_DATA_SIZED = 316
    const val MSG_DISPLAY_MONITORS_CONFIG = 317

    // Display channel client-to-server messages (SPICE_MSGC_DISPLAY_*)
    const val MSGC_DISPLAY_INIT = 101
    const val MSGC_DISPLAY_STREAM_REPORT = 102
    const val MSGC_DISPLAY_PREFERRED_COMPRESSION = 103

    // Image compression preferences (SPICE_IMAGE_COMPRESSION_*)
    const val IMAGE_COMPRESSION_OFF = 1
    const val IMAGE_COMPRESSION_AUTO_GLZ = 2
    const val IMAGE_COMPRESSION_AUTO_LZ = 3
    const val IMAGE_COMPRESSION_QUIC = 4
    const val IMAGE_COMPRESSION_GLZ = 5
    const val IMAGE_COMPRESSION_LZ = 6
    const val IMAGE_COMPRESSION_LZ4 = 7

    // Image types (SPICE_IMAGE_TYPE_*)
    const val IMAGE_TYPE_BITMAP = 0
    const val IMAGE_TYPE_QUIC = 1
    const val IMAGE_TYPE_LZ_PLT = 100
    const val IMAGE_TYPE_LZ_RGB = 101
    const val IMAGE_TYPE_GLZ_RGB = 102
    const val IMAGE_TYPE_FROM_CACHE = 103
    const val IMAGE_TYPE_SURFACE = 104
    const val IMAGE_TYPE_JPEG = 105
    const val IMAGE_TYPE_FROM_CACHE_LOSSLESS = 106
    const val IMAGE_TYPE_ZLIB_GLZ_RGB = 107
    const val IMAGE_TYPE_JPEG_ALPHA = 108
    const val IMAGE_TYPE_LZ4 = 109

    // Image descriptor flags (SPICE_IMAGE_FLAGS_*)
    const val IMAGE_FLAGS_CACHE_ME = 1 shl 0
    const val IMAGE_FLAGS_HIGH_BITS_SET = 1 shl 1
    const val IMAGE_FLAGS_CACHE_REPLACE_ME = 1 shl 2

    // Bitmap formats (SPICE_BITMAP_FMT_*)
    const val BITMAP_FMT_INVALID = 0
    const val BITMAP_FMT_1BIT_LE = 1
    const val BITMAP_FMT_1BIT_BE = 2
    const val BITMAP_FMT_4BIT_LE = 3
    const val BITMAP_FMT_4BIT_BE = 4
    const val BITMAP_FMT_8BIT = 5
    const val BITMAP_FMT_16BIT = 6
    const val BITMAP_FMT_24BIT = 7
    const val BITMAP_FMT_32BIT = 8
    const val BITMAP_FMT_RGBA = 9
    const val BITMAP_FMT_8BIT_A = 10

    // Bitmap flags (SPICE_BITMAP_FLAGS_*)
    const val BITMAP_FLAGS_PAL_CACHE_ME = 1 shl 0
    const val BITMAP_FLAGS_PAL_FROM_CACHE = 1 shl 1
    const val BITMAP_FLAGS_TOP_DOWN = 1 shl 2

    // LZ_PLT flags (SPICE_LZ_PLT_FLAGS_*)
    const val LZ_PLT_FLAG_PALETTE_FROM_CACHE = 1 shl 0
    const val LZ_PLT_FLAG_PALETTE_CACHE_ME = 1 shl 1
    const val LZ_PLT_FLAG_TOP_DOWN = 1 shl 2

    // JPEG_ALPHA flags
    const val JPEG_ALPHA_FLAGS_TOP_DOWN = 1 shl 0

    // Surface formats & flags
    const val SURFACE_FMT_16_555 = 16
    const val SURFACE_FMT_16_565 = 80
    const val SURFACE_FMT_32_XRGB = 32
    const val SURFACE_FMT_32_ARGB = 96
    const val SURFACE_FLAGS_PRIMARY = 1 shl 0

    // Brush types (SPICE_BRUSH_TYPE_*)
    const val BRUSH_TYPE_NONE = 0
    const val BRUSH_TYPE_SOLID = 1
    const val BRUSH_TYPE_PATTERN = 2

    // Clip types (SPICE_CLIP_TYPE_*)
    const val CLIP_TYPE_NONE = 0
    const val CLIP_TYPE_RECTS = 1

    // Resource types
    const val RES_TYPE_PIXMAP = 1

    // Video stream codecs
    const val VIDEO_CODEC_TYPE_MJPEG = 1

    // Inputs channel server-to-client messages (SPICE_MSG_INPUTS_*)
    const val MSG_INPUTS_INIT = 101
    const val MSG_INPUTS_KEY_MODIFIERS = 102
    const val MSG_INPUTS_MOUSE_MOTION_ACK = 111

    // Inputs channel client-to-server messages (SPICE_MSGC_INPUTS_*)
    const val MSGC_INPUTS_KEY_DOWN = 101
    const val MSGC_INPUTS_KEY_UP = 102
    const val MSGC_INPUTS_KEY_MODIFIERS = 103
    const val MSGC_INPUTS_KEY_SCANCODE = 104
    const val MSGC_INPUTS_MOUSE_MOTION = 111
    const val MSGC_INPUTS_MOUSE_POSITION = 112
    const val MSGC_INPUTS_MOUSE_PRESS = 113
    const val MSGC_INPUTS_MOUSE_RELEASE = 114

    // Mouse buttons (SPICE_MOUSE_BUTTON_*)
    const val MOUSE_BUTTON_INVALID = 0
    const val MOUSE_BUTTON_LEFT = 1
    const val MOUSE_BUTTON_MIDDLE = 2
    const val MOUSE_BUTTON_RIGHT = 3
    const val MOUSE_BUTTON_UP = 4
    const val MOUSE_BUTTON_DOWN = 5

    // Mouse button state masks (SPICE_MOUSE_BUTTON_MASK_*)
    const val MOUSE_BUTTON_MASK_LEFT = 1 shl 0
    const val MOUSE_BUTTON_MASK_MIDDLE = 1 shl 1
    const val MOUSE_BUTTON_MASK_RIGHT = 1 shl 2

    // VDAgent protocol constants (spice/vd_agent.h)
    const val VD_AGENT_PROTOCOL = 1
    const val VD_AGENT_CLIPBOARD = 4
    const val VD_AGENT_ANNOUNCE_CAPABILITIES = 6
    const val VD_AGENT_CLIPBOARD_GRAB = 7
    const val VD_AGENT_CLIPBOARD_REQUEST = 8
    const val VD_AGENT_CLIPBOARD_RELEASE = 9
    const val VD_AGENT_CLIPBOARD_NONE = 0
    const val VD_AGENT_CLIPBOARD_UTF8_TEXT = 1
    const val VD_AGENT_CAP_CLIPBOARD = 4
    const val VD_AGENT_CAP_CLIPBOARD_BY_DEMAND = 5
    const val VD_AGENT_CAP_CLIPBOARD_SELECTION = 6

    // Framing limits
    const val MINI_HEADER_SIZE = 6
    const val FULL_HEADER_SIZE = 18
    const val MAX_MESSAGE_SIZE = 64 * 1024 * 1024
    const val MAX_LINK_BODY_SIZE = 1024 * 1024

    fun hasCap(caps: IntArray, capIndex: Int): Boolean {
        if (capIndex < 0) return false
        val wordIdx = capIndex ushr 5
        if (wordIdx >= caps.size) return false
        return (caps[wordIdx] and (1 shl (capIndex and 31))) != 0
    }

    fun capMask(vararg capIndices: Int): IntArray {
        if (capIndices.isEmpty()) return IntArray(0)
        val maxIndex = capIndices.max()
        val words = IntArray((maxIndex ushr 5) + 1)
        for (idx in capIndices) {
            words[idx ushr 5] = words[idx ushr 5] or (1 shl (idx and 31))
        }
        return words
    }
}

/**
 * SPICE rectangle struct (`SpiceRect`).
 *
 * CRITICAL wire ordering: `(top: i32, left: i32, bottom: i32, right: i32)`!
 */
data class SpiceRect(
    val top: Int,
    val left: Int,
    val bottom: Int,
    val right: Int
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val isEmpty: Boolean get() = right <= left || bottom <= top
}

/**
 * SPICE point struct (`SpicePoint`): `(x: i32, y: i32)`.
 */
data class SpicePoint(
    val x: Int,
    val y: Int
)

/**
 * Bounds-checked little-endian binary reader for SPICE v2 wire payloads.
 */
class SpiceByteReader(
    val buffer: ByteArray,
    private var offset: Int = 0,
    private val endOffset: Int = buffer.size
) {
    val position: Int get() = offset
    val remaining: Int get() = (endOffset - offset).coerceAtLeast(0)

    fun seek(newOffset: Int) {
        if (newOffset < 0 || newOffset > endOffset) {
            throw EOFException("SPICE seek out of bounds: $newOffset (end=$endOffset)")
        }
        offset = newOffset
    }

    fun skip(count: Int) {
        if (count < 0 || offset + count > endOffset) {
            throw EOFException("SPICE skip out of bounds: $count (remaining=$remaining)")
        }
        offset += count
    }

    fun readUInt8(): Int {
        ensureAvailable(1)
        return buffer[offset++].toInt() and 0xFF
    }

    fun readUInt16(): Int {
        ensureAvailable(2)
        val b0 = buffer[offset++].toInt() and 0xFF
        val b1 = buffer[offset++].toInt() and 0xFF
        return b0 or (b1 shl 8)
    }

    fun readInt16(): Int = readUInt16().toShort().toInt()

    fun readInt32(): Int {
        ensureAvailable(4)
        val b0 = buffer[offset++].toInt() and 0xFF
        val b1 = buffer[offset++].toInt() and 0xFF
        val b2 = buffer[offset++].toInt() and 0xFF
        val b3 = buffer[offset++].toInt() and 0xFF
        return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
    }

    fun readUInt32(): Long = readInt32().toLong() and 0xFFFF_FFFFL

    fun readInt64(): Long {
        val lo = readUInt32()
        val hi = readUInt32()
        return lo or (hi shl 32)
    }

    fun readBytes(length: Int): ByteArray {
        if (length < 0) throw IOException("Negative SPICE read length: $length")
        ensureAvailable(length)
        val out = buffer.copyOfRange(offset, offset + length)
        offset += length
        return out
    }

    fun readAscii(length: Int): String = String(readBytes(length), StandardCharsets.US_ASCII)

    fun readRect(): SpiceRect {
        val top = readInt32()
        val left = readInt32()
        val bottom = readInt32()
        val right = readInt32()
        return SpiceRect(top = top, left = left, bottom = bottom, right = right)
    }

    fun readPoint(): SpicePoint {
        val x = readInt32()
        val y = readInt32()
        return SpicePoint(x = x, y = y)
    }

    fun readerAt(absoluteOffset: Int): SpiceByteReader {
        if (absoluteOffset < 0 || absoluteOffset > endOffset) {
            throw EOFException("SPICE offset out of bounds: $absoluteOffset (end=$endOffset)")
        }
        return SpiceByteReader(buffer, absoluteOffset, endOffset)
    }

    private fun ensureAvailable(needed: Int) {
        if (needed < 0 || offset + needed > endOffset) {
            throw EOFException("Unexpected end of SPICE payload (need=$needed, remaining=$remaining)")
        }
    }
}

/**
 * Little-endian binary writer for SPICE v2 wire payloads.
 */
class SpiceByteWriter(initialCapacity: Int = 64) {
    private val out = ByteArrayOutputStream(initialCapacity)

    val size: Int get() = out.size()

    fun writeUInt8(value: Int): SpiceByteWriter {
        out.write(value and 0xFF)
        return this
    }

    fun writeUInt16(value: Int): SpiceByteWriter {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        return this
    }

    fun writeInt32(value: Int): SpiceByteWriter {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
        return this
    }

    fun writeUInt32(value: Long): SpiceByteWriter = writeInt32(value.toInt())

    fun writeInt64(value: Long): SpiceByteWriter {
        writeInt32(value.toInt())
        writeInt32((value ushr 32).toInt())
        return this
    }

    fun writeBytes(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size): SpiceByteWriter {
        out.write(bytes, offset, length)
        return this
    }

    fun writeAscii(text: String): SpiceByteWriter {
        out.write(text.toByteArray(StandardCharsets.US_ASCII))
        return this
    }

    fun writeRect(rect: SpiceRect): SpiceByteWriter {
        writeInt32(rect.top)
        writeInt32(rect.left)
        writeInt32(rect.bottom)
        writeInt32(rect.right)
        return this
    }

    fun writePoint(point: SpicePoint): SpiceByteWriter {
        writeInt32(point.x)
        writeInt32(point.y)
        return this
    }

    fun toByteArray(): ByteArray = out.toByteArray()
}

data class SpiceLinkHeader(
    val magic: String,
    val majorVersion: Int,
    val minorVersion: Int,
    val size: Int
)

data class SpiceLinkReply(
    val error: Int,
    val pubKeyDer: ByteArray,
    val commonCaps: IntArray,
    val channelCaps: IntArray
)

data class SpiceChannelId(
    val type: Int,
    val id: Int
)

data class SpiceMessageFrame(
    val type: Int,
    val payload: ByteArray,
    val serial: Long = 0L,
    val subListOffset: Int = 0
)

/**
 * SPICE v2 Link handshake serialization, framing (`MiniDataHeader` & `DataHeader`), and stream I/O.
 */
object SpiceWireCodec {

    fun encodeLinkMess(
        connectionId: Int,
        channelType: Int,
        channelId: Int,
        commonCaps: IntArray,
        channelCaps: IntArray
    ): ByteArray {
        val body = SpiceByteWriter(
            SpiceConstants.LINK_MESS_FIXED_SIZE + (commonCaps.size + channelCaps.size) * 4
        )
        body.writeInt32(connectionId)
        body.writeUInt8(channelType)
        body.writeUInt8(channelId)
        body.writeInt32(commonCaps.size)
        body.writeInt32(channelCaps.size)
        body.writeInt32(SpiceConstants.LINK_MESS_FIXED_SIZE)
        for (cap in commonCaps) body.writeInt32(cap)
        for (cap in channelCaps) body.writeInt32(cap)
        val bodyBytes = body.toByteArray()

        val full = SpiceByteWriter(SpiceConstants.LINK_HEADER_SIZE + bodyBytes.size)
        full.writeAscii(SpiceConstants.MAGIC)
        full.writeInt32(SpiceConstants.MAJOR_VERSION)
        full.writeInt32(SpiceConstants.MINOR_VERSION)
        full.writeInt32(bodyBytes.size)
        full.writeBytes(bodyBytes)
        return full.toByteArray()
    }

    @Throws(IOException::class)
    fun readLinkHeader(input: InputStream): SpiceLinkHeader {
        val headerBytes = readFully(input, SpiceConstants.LINK_HEADER_SIZE)
        val reader = SpiceByteReader(headerBytes)
        val magic = reader.readAscii(4)
        val major = reader.readInt32()
        val minor = reader.readInt32()
        val size = reader.readInt32()
        if (magic != SpiceConstants.MAGIC) {
            throw IOException("Invalid SPICE link magic: '$magic'")
        }
        if (size < 0 || size > SpiceConstants.MAX_LINK_BODY_SIZE) {
            throw IOException("Invalid SPICE link reply size: $size")
        }
        return SpiceLinkHeader(magic = magic, majorVersion = major, minorVersion = minor, size = size)
    }

    @Throws(IOException::class)
    fun readLinkReply(input: InputStream): SpiceLinkReply {
        val header = readLinkHeader(input)
        val body = readFully(input, header.size)
        val reader = SpiceByteReader(body)
        val error = reader.readInt32()
        if (body.size < 4 + SpiceConstants.TICKET_PUBKEY_BYTES + 12) {
            return SpiceLinkReply(
                error = error,
                pubKeyDer = ByteArray(0),
                commonCaps = IntArray(0),
                channelCaps = IntArray(0)
            )
        }
        val pubKey = reader.readBytes(SpiceConstants.TICKET_PUBKEY_BYTES)
        val numCommonCaps = reader.readInt32().coerceIn(0, 64)
        val numChannelCaps = reader.readInt32().coerceIn(0, 64)
        val capsOffset = reader.readInt32()

        val commonCaps = IntArray(numCommonCaps)
        val channelCaps = IntArray(numChannelCaps)
        if (capsOffset in 0..body.size) {
            val capReader = reader.readerAt(capsOffset)
            for (i in 0 until numCommonCaps) {
                if (capReader.remaining >= 4) commonCaps[i] = capReader.readInt32()
            }
            for (i in 0 until numChannelCaps) {
                if (capReader.remaining >= 4) channelCaps[i] = capReader.readInt32()
            }
        }
        return SpiceLinkReply(
            error = error,
            pubKeyDer = pubKey,
            commonCaps = commonCaps,
            channelCaps = channelCaps
        )
    }

    @Throws(IOException::class)
    fun readMessage(input: InputStream, useMiniHeader: Boolean): SpiceMessageFrame {
        return if (useMiniHeader) {
            val hdr = readFully(input, SpiceConstants.MINI_HEADER_SIZE)
            val reader = SpiceByteReader(hdr)
            val type = reader.readUInt16()
            val size = reader.readInt32()
            validateMessageSize(size)
            val payload = if (size > 0) readFully(input, size) else ByteArray(0)
            SpiceMessageFrame(type = type, payload = payload)
        } else {
            val hdr = readFully(input, SpiceConstants.FULL_HEADER_SIZE)
            val reader = SpiceByteReader(hdr)
            val serial = reader.readInt64()
            val type = reader.readUInt16()
            val size = reader.readInt32()
            val subListOffset = reader.readInt32()
            validateMessageSize(size)
            val payload = if (size > 0) readFully(input, size) else ByteArray(0)
            SpiceMessageFrame(
                type = type,
                payload = payload,
                serial = serial,
                subListOffset = subListOffset
            )
        }
    }

    /**
     * Expands a SPICE message frame into individual messages if it carries `sub_list` (full header)
     * or is a `SPICE_MSG_LIST` (type 8) container.
     */
    fun expandSubMessages(frame: SpiceMessageFrame): List<SpiceMessageFrame> {
        if (frame.type == SpiceConstants.MSG_LIST) {
            return parseSubMessageList(frame.payload, 0)
        }
        if (frame.subListOffset > 0 && frame.subListOffset < frame.payload.size) {
            val subMessages = parseSubMessageList(frame.payload, frame.subListOffset)
            val result = ArrayList<SpiceMessageFrame>(subMessages.size + 1)
            result.addAll(subMessages)
            result.add(frame.copy(subListOffset = 0))
            return result
        }
        return listOf(frame)
    }

    private fun parseSubMessageList(payload: ByteArray, listOffset: Int): List<SpiceMessageFrame> {
        if (listOffset < 0 || listOffset + 2 > payload.size) return emptyList()
        val reader = SpiceByteReader(payload, listOffset)
        val count = reader.readUInt16()
        if (count <= 0 || reader.remaining < count * 4) return emptyList()
        val offsets = IntArray(count) { reader.readInt32() }
        val result = ArrayList<SpiceMessageFrame>(count)
        for (subOffset in offsets) {
            if (subOffset < 0 || subOffset + 6 > payload.size) continue
            val subReader = SpiceByteReader(payload, subOffset)
            val subType = subReader.readUInt16()
            val subSize = subReader.readInt32()
            if (subSize >= 0 && subReader.remaining >= subSize) {
                val subPayload = if (subSize > 0) subReader.readBytes(subSize) else ByteArray(0)
                result.add(SpiceMessageFrame(type = subType, payload = subPayload))
            }
        }
        return result
    }

    @Throws(IOException::class)
    fun writeMessage(
        output: OutputStream,
        useMiniHeader: Boolean,
        serial: Long,
        type: Int,
        payload: ByteArray
    ) {
        val headerSize = if (useMiniHeader) SpiceConstants.MINI_HEADER_SIZE else SpiceConstants.FULL_HEADER_SIZE
        val writer = SpiceByteWriter(headerSize + payload.size)
        if (useMiniHeader) {
            writer.writeUInt16(type)
            writer.writeInt32(payload.size)
        } else {
            writer.writeInt64(serial)
            writer.writeUInt16(type)
            writer.writeInt32(payload.size)
            writer.writeInt32(0) // sub_list
        }
        if (payload.isNotEmpty()) {
            writer.writeBytes(payload)
        }
        output.write(writer.toByteArray())
        output.flush()
    }

    @Throws(IOException::class)
    fun readUInt32Le(input: InputStream): Int {
        val bytes = readFully(input, 4)
        return SpiceByteReader(bytes).readInt32()
    }

    @Throws(IOException::class)
    fun writeUInt32Le(output: OutputStream, value: Int) {
        output.write(SpiceByteWriter(4).writeInt32(value).toByteArray())
        output.flush()
    }

    @Throws(IOException::class)
    fun readFully(input: InputStream, length: Int): ByteArray {
        val buffer = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(buffer, offset, length - offset)
            if (read < 0) {
                throw EOFException("Unexpected EOF while reading SPICE stream ($offset/$length bytes)")
            }
            offset += read
        }
        return buffer
    }

    private fun validateMessageSize(size: Int) {
        if (size < 0 || size > SpiceConstants.MAX_MESSAGE_SIZE) {
            throw IOException("Invalid SPICE message size: $size")
        }
    }
}

/**
 * SPICE RSA-OAEP ticket authentication (`RSA/ECB/OAEPWithSHA-1AndMGF1Padding`) over the server's
 * 162-byte DER SubjectPublicKeyInfo 1024-bit RSA public key.
 */
object SpiceTicketAuth {

    private const val RSA_OAEP_TRANSFORMATION = "RSA/ECB/OAEPWithSHA-1AndMGF1Padding"

    /**
     * Encrypts [password] (null-terminated UTF-8, or a single `0x00` byte when empty/null)
     * with the server's 1024-bit RSA DER public key, returning the 128-byte ciphertext.
     * Sensitive intermediate byte buffers are zeroed in `finally`.
     */
    fun encryptTicket(pubKeyDer: ByteArray, password: CharArray?): ByteArray {
        val normalizedDer = trimDerTrailingPadding(pubKeyDer)
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(normalizedDer))
        val cipher = Cipher.getInstance(RSA_OAEP_TRANSFORMATION)
        val oaepParams = OAEPParameterSpec(
            "SHA-1",
            "MGF1",
            MGF1ParameterSpec.SHA1,
            PSource.PSpecified.DEFAULT
        )
        cipher.init(Cipher.ENCRYPT_MODE, publicKey, oaepParams)

        var utf8Buf: ByteBuffer? = null
        var plainBytes: ByteArray? = null
        return try {
            val payload = if (password == null || password.isEmpty()) {
                byteArrayOf(0)
            } else {
                val encoded = StandardCharsets.UTF_8.encode(CharBuffer.wrap(password))
                utf8Buf = encoded
                val len = encoded.remaining()
                val buf = ByteArray(len + 1) // null-terminated
                encoded.get(buf, 0, len)
                buf[len] = 0
                buf
            }
            plainBytes = payload
            cipher.doFinal(payload)
        } finally {
            plainBytes?.fill(0)
            utf8Buf?.let { buf ->
                if (buf.hasArray()) {
                    buf.array().fill(0)
                }
            }
        }
    }

    fun mapLinkError(errorCode: Int): TesshError = when (errorCode) {
        SpiceConstants.LINK_ERR_PERMISSION_DENIED -> TesshError.AuthenticationFailed
        SpiceConstants.LINK_ERR_NEED_SECURED -> TesshError.Unknown(
            "El servidor SPICE requiere TLS (usa spice+tls://)"
        )
        SpiceConstants.LINK_ERR_NEED_UNSECURED -> TesshError.Unknown(
            "El servidor SPICE requiere conexión TCP sin TLS (usa spice://)"
        )
        SpiceConstants.LINK_ERR_VERSION_MISMATCH -> TesshError.Unknown(
            "Versión de protocolo SPICE incompatible"
        )
        SpiceConstants.LINK_ERR_INVALID_MAGIC -> TesshError.Unknown(
            "Cabecera SPICE inválida del servidor"
        )
        else -> TesshError.Unknown("Error de enlace SPICE (código $errorCode)")
    }

    /**
     * Trims any trailing zero padding in the fixed 162-byte `SpiceLinkReply.pub_key` buffer
     * by inspecting the outer ASN.1 DER SEQUENCE length.
     */
    private fun trimDerTrailingPadding(der: ByteArray): ByteArray {
        if (der.size < 4 || (der[0].toInt() and 0xFF) != 0x30) return der
        val lenByte = der[1].toInt() and 0xFF
        val totalLen = when {
            lenByte < 0x80 -> 2 + lenByte
            lenByte == 0x81 -> 3 + (der[2].toInt() and 0xFF)
            lenByte == 0x82 -> 4 + (((der[2].toInt() and 0xFF) shl 8) or (der[3].toInt() and 0xFF))
            else -> der.size
        }
        return if (totalLen in 4 until der.size) der.copyOf(totalLen) else der
    }
}

/**
 * Translates PC/XT Set 1 scancodes from [RemoteInputController] (`0xE0xx` for extended keys)
 * into SPICE `uint32` little-endian scancode values for `KEY_DOWN` and `KEY_UP`.
 */
object SpiceScancodes {

    fun toSpiceCode(xtScancode: Int, pressed: Boolean): Int {
        if (xtScancode == 0) return 0
        val isExtended = (xtScancode and 0xFF00) == 0xE000
        val makeCode = xtScancode and 0x7F
        val codeByte = if (pressed) makeCode else (makeCode or 0x80)
        return if (isExtended) {
            0xE0 or (codeByte shl 8)
        } else {
            codeByte
        }
    }
}
