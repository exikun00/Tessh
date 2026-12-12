package com.exikun00.tessh.core.network.viewer

import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.jce.provider.BouncyCastleProvider

/**
 * RFB 3.8 protocol constants (RFC 6143) plus standard Tight / DesktopSize extensions.
 */
object RfbConstants {
    // Security types
    const val SECURITY_INVALID = 0
    const val SECURITY_NONE = 1
    const val SECURITY_VNC_AUTH = 2

    // SecurityResult values
    const val SECURITY_RESULT_OK = 0
    const val SECURITY_RESULT_FAILED = 1

    // Client-to-server message types
    const val MSG_C2S_SET_PIXEL_FORMAT = 0
    const val MSG_C2S_SET_ENCODINGS = 2
    const val MSG_C2S_FRAMEBUFFER_UPDATE_REQUEST = 3
    const val MSG_C2S_KEY_EVENT = 4
    const val MSG_C2S_POINTER_EVENT = 5
    const val MSG_C2S_CLIENT_CUT_TEXT = 6

    // Server-to-client message types
    const val MSG_S2C_FRAMEBUFFER_UPDATE = 0
    const val MSG_S2C_SET_COLOUR_MAP_ENTRIES = 1
    const val MSG_S2C_BELL = 2
    const val MSG_S2C_SERVER_CUT_TEXT = 3

    // Encodings
    const val ENCODING_RAW = 0
    const val ENCODING_COPY_RECT = 1
    const val ENCODING_TIGHT = 7
    const val ENCODING_ZRLE = 16
    const val ENCODING_TIGHT_QUALITY_LEVEL_6 = -26 // -32 + 6
    const val ENCODING_DESKTOP_SIZE = -223
    const val ENCODING_COMPRESS_LEVEL_6 = -250 // -256 + 6

    // Tight compression control modes (high nibble)
    const val TIGHT_FILL = 0x08
    const val TIGHT_JPEG = 0x09
    const val TIGHT_FILTER_COPY = 0
    const val TIGHT_FILTER_PALETTE = 1
    const val TIGHT_FILTER_GRADIENT = 2

    // Pointer button masks (RFB 3.8 Section 7.5.5)
    const val BUTTON_LEFT = 1 shl 0
    const val BUTTON_MIDDLE = 1 shl 1
    const val BUTTON_RIGHT = 1 shl 2
    const val BUTTON_SCROLL_UP = 1 shl 3
    const val BUTTON_SCROLL_DOWN = 1 shl 4
}

data class RfbVersion(
    val major: Int,
    val minor: Int
) : Comparable<RfbVersion> {
    override fun compareTo(other: RfbVersion): Int {
        val majorCmp = major.compareTo(other.major)
        return if (majorCmp != 0) majorCmp else minor.compareTo(other.minor)
    }

    fun toProtocolString(): String =
        "RFB %03d.%03d\n".format(java.util.Locale.US, major, minor)
}

/**
 * Pure RFB handshake helpers (version parsing, negotiation, and security type selection).
 */
object VncRfbHandshake {
    val VERSION_3_3 = RfbVersion(3, 3)
    val VERSION_3_7 = RfbVersion(3, 7)
    val VERSION_3_8 = RfbVersion(3, 8)

    /**
     * Parses a 12-byte server ProtocolVersion banner such as `"RFB 003.008\n"`.
     */
    fun parseServerVersion(banner: ByteArray): RfbVersion? {
        if (banner.size < 12) return null
        val text = String(banner, 0, 12, StandardCharsets.US_ASCII)
        if (!text.startsWith("RFB ") || text[7] != '.' || text[11] != '\n') return null
        val major = text.substring(4, 7).toIntOrNull() ?: return null
        val minor = text.substring(8, 11).toIntOrNull() ?: return null
        return RfbVersion(major, minor)
    }

    /**
     * Selects the highest RFB version supported by both server and this client (up to 3.8).
     */
    fun negotiateVersion(serverVersion: RfbVersion): RfbVersion = when {
        serverVersion >= VERSION_3_8 -> VERSION_3_8
        serverVersion >= VERSION_3_7 -> VERSION_3_7
        else -> VERSION_3_3
    }

    /**
     * Selects a mutually supported security type from the server's offered list.
     *
     * Prefers [RfbConstants.SECURITY_VNC_AUTH] when a non-empty password is supplied and offered,
     * otherwise prefers [RfbConstants.SECURITY_NONE], falling back to whichever of the two is
     * available.
     */
    fun selectSecurityType(offeredTypes: IntArray, hasPassword: Boolean): Int? {
        val hasNone = offeredTypes.any { it == RfbConstants.SECURITY_NONE }
        val hasVncAuth = offeredTypes.any { it == RfbConstants.SECURITY_VNC_AUTH }
        return when {
            hasPassword && hasVncAuth -> RfbConstants.SECURITY_VNC_AUTH
            !hasPassword && hasNone -> RfbConstants.SECURITY_NONE
            hasVncAuth -> RfbConstants.SECURITY_VNC_AUTH
            hasNone -> RfbConstants.SECURITY_NONE
            else -> null
        }
    }
}

/**
 * Classic RFB / VNC Authentication DES challenge-response implementation (RFC 6143 Section 7.2.2).
 *
 * VNC's DES implementation reverses the bit order of each byte in the 8-byte DES key before
 * encrypting the 16-byte server challenge in ECB mode with no padding.
 */
object VncDesCipher {
    private const val DES_KEY_LENGTH = 8
    private const val CHALLENGE_LENGTH = 16

    /**
     * Reverses the 8 bits of a single byte (MSB <-> LSB), as required by the RFB VNC Auth spec.
     */
    fun reverseBits(byte: Byte): Byte {
        var input = byte.toInt() and 0xFF
        var reversed = 0
        for (i in 0 until 8) {
            reversed = (reversed shl 1) or (input and 1)
            input = input ushr 1
        }
        return reversed.toByte()
    }

    /**
     * Derives the 8-byte bit-reversed DES key from [password].
     * Passwords longer than 8 characters are truncated; shorter ones are padded with 0x00.
     * Caller should zero the returned array after use.
     */
    fun prepareVncKey(password: CharArray): ByteArray {
        val rawKey = ByteArray(DES_KEY_LENGTH)
        val count = minOf(password.size, DES_KEY_LENGTH)
        for (i in 0 until count) {
            rawKey[i] = (password[i].code and 0xFF).toByte()
        }
        val reversedKey = ByteArray(DES_KEY_LENGTH)
        for (i in 0 until DES_KEY_LENGTH) {
            reversedKey[i] = reverseBits(rawKey[i])
        }
        rawKey.fill(0)
        return reversedKey
    }

    /**
     * Encrypts the 16-byte RFB [challenge] using DES/ECB/NoPadding with the VNC bit-reversed key.
     */
    fun encryptChallenge(challenge: ByteArray, password: CharArray): ByteArray {
        require(challenge.size == CHALLENGE_LENGTH) {
            "RFB VNC Authentication challenge must be exactly $CHALLENGE_LENGTH bytes"
        }
        val keyBytes = prepareVncKey(password)
        return try {
            val cipher = createDesCipher()
            val keySpec = SecretKeySpec(keyBytes, "DES")
            cipher.init(Cipher.ENCRYPT_MODE, keySpec)
            cipher.doFinal(challenge)
        } finally {
            keyBytes.fill(0)
        }
    }

    private fun createDesCipher(): Cipher = try {
        Cipher.getInstance("DES/ECB/NoPadding")
    } catch (_: GeneralSecurityException) {
        Cipher.getInstance("DES/ECB/NoPadding", BouncyCastleProvider())
    }
}

/**
 * RFB PixelFormat definition (16 bytes on the wire).
 */
data class RfbPixelFormat(
    val bitsPerPixel: Int = 32,
    val depth: Int = 24,
    val bigEndian: Boolean = false,
    val trueColour: Boolean = true,
    val redMax: Int = 255,
    val greenMax: Int = 255,
    val blueMax: Int = 255,
    val redShift: Int = 16,
    val greenShift: Int = 8,
    val blueShift: Int = 0
) {
    /**
     * Serializes this format to the 16-byte RFB wire representation.
     */
    fun toWireBytes(): ByteArray = byteArrayOf(
        bitsPerPixel.toByte(),
        depth.toByte(),
        if (bigEndian) 1 else 0,
        if (trueColour) 1 else 0,
        ((redMax ushr 8) and 0xFF).toByte(),
        (redMax and 0xFF).toByte(),
        ((greenMax ushr 8) and 0xFF).toByte(),
        (greenMax and 0xFF).toByte(),
        ((blueMax ushr 8) and 0xFF).toByte(),
        (blueMax and 0xFF).toByte(),
        redShift.toByte(),
        greenShift.toByte(),
        blueShift.toByte(),
        0, 0, 0
    )

    companion object {
        /**
         * 32-bit little-endian BGRA/XRGB format that maps directly onto Android ARGB_8888 IntArray.
         */
        val ANDROID_ARGB_32 = RfbPixelFormat(
            bitsPerPixel = 32,
            depth = 24,
            bigEndian = false,
            trueColour = true,
            redMax = 255,
            greenMax = 255,
            blueMax = 255,
            redShift = 16,
            greenShift = 8,
            blueShift = 0
        )

        fun fromWireBytes(bytes: ByteArray): RfbPixelFormat {
            require(bytes.size >= 16)
            return RfbPixelFormat(
                bitsPerPixel = bytes[0].toInt() and 0xFF,
                depth = bytes[1].toInt() and 0xFF,
                bigEndian = bytes[2].toInt() != 0,
                trueColour = bytes[3].toInt() != 0,
                redMax = ((bytes[4].toInt() and 0xFF) shl 8) or (bytes[5].toInt() and 0xFF),
                greenMax = ((bytes[6].toInt() and 0xFF) shl 8) or (bytes[7].toInt() and 0xFF),
                blueMax = ((bytes[8].toInt() and 0xFF) shl 8) or (bytes[9].toInt() and 0xFF),
                redShift = bytes[10].toInt() and 0xFF,
                greenShift = bytes[11].toInt() and 0xFF,
                blueShift = bytes[12].toInt() and 0xFF
            )
        }
    }
}

/**
 * Decodes JPEG payloads inside Tight rectangles into ARGB_8888 pixels.
 */
fun interface VncJpegDecoder {
    fun decodeJpeg(jpegBytes: ByteArray, expectedWidth: Int, expectedHeight: Int): IntArray?
}

object AndroidVncJpegDecoder : VncJpegDecoder {
    override fun decodeJpeg(
        jpegBytes: ByteArray,
        expectedWidth: Int,
        expectedHeight: Int
    ): IntArray? {
        val bitmap = BitmapFactory.decodeByteArray(jpegBytes, 0, jpegBytes.size) ?: return null
        return try {
            val w = minOf(bitmap.width, expectedWidth)
            val h = minOf(bitmap.height, expectedHeight)
            val pixels = IntArray(expectedWidth * expectedHeight)
            bitmap.getPixels(pixels, 0, expectedWidth, 0, 0, w, h)
            pixels
        } finally {
            bitmap.recycle()
        }
    }
}

/**
 * Double-buffered framebuffer & RFB rectangle decoder supporting:
 * - `Raw` (0)
 * - `CopyRect` (1)
 * - `Tight` (7: Fill, JPEG, Basic Copy/Palette/Gradient with 4 persistent zlib streams)
 * - `ZRLE` (16: 64x64 tiles, Raw/Solid/PackedPalette/PlainRLE/PaletteRLE with persistent zlib stream)
 * - `DesktopSize` (-223)
 */
class VncFrameDecoder(
    initialWidth: Int,
    initialHeight: Int,
    private val jpegDecoder: VncJpegDecoder = AndroidVncJpegDecoder
) {
    var width: Int = initialWidth.coerceAtLeast(1)
        private set
    var height: Int = initialHeight.coerceAtLeast(1)
        private set

    private var backBuffer: IntArray = IntArray(width * height) { OPAQUE_BLACK }
    private var sequence: Long = 0L

    private val zrleInflater = Inflater()
    private val tightInflaters = Array(4) { Inflater() }

    fun resize(newWidth: Int, newHeight: Int) {
        val safeW = newWidth.coerceAtLeast(1)
        val safeH = newHeight.coerceAtLeast(1)
        width = safeW
        height = safeH
        backBuffer = IntArray(safeW * safeH) { OPAQUE_BLACK }
    }

    /**
     * Produces a snapshot copy of the back buffer so UI consumers never observe torn frames.
     */
    fun snapshot(): com.exikun00.tessh.domain.model.ViewerFrameBuffer {
        sequence += 1L
        return com.exikun00.tessh.domain.model.ViewerFrameBuffer(
            width = width,
            height = height,
            pixels = backBuffer.copyOf(),
            sequence = sequence
        )
    }

    /**
     * Decodes a single RFB rectangle from [input] into [backBuffer].
     * Returns `true` if the desktop size changed (pseudo-encoding `DesktopSize`).
     */
    @Throws(IOException::class)
    fun decodeRectangle(
        input: DataInputStream,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        encoding: Int
    ): Boolean {
        when (encoding) {
            RfbConstants.ENCODING_DESKTOP_SIZE -> {
                resize(w, h)
                return true
            }
            RfbConstants.ENCODING_RAW -> decodeRaw(input, x, y, w, h)
            RfbConstants.ENCODING_COPY_RECT -> decodeCopyRect(input, x, y, w, h)
            RfbConstants.ENCODING_ZRLE -> decodeZrle(input, x, y, w, h)
            RfbConstants.ENCODING_TIGHT -> decodeTight(input, x, y, w, h)
            else -> throw IOException("Unsupported RFB encoding: $encoding")
        }
        return false
    }

    @Throws(IOException::class)
    fun decodeRaw(input: DataInputStream, x: Int, y: Int, w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val rowBytes = ByteArray(w * 4)
        for (row in 0 until h) {
            input.readFully(rowBytes)
            val destY = y + row
            if (destY !in 0 until height) continue
            val rowOffset = destY * width
            for (col in 0 until w) {
                val destX = x + col
                if (destX !in 0 until width) continue
                val i = col * 4
                val b = rowBytes[i].toInt() and 0xFF
                val g = rowBytes[i + 1].toInt() and 0xFF
                val r = rowBytes[i + 2].toInt() and 0xFF
                backBuffer[rowOffset + destX] = packArgb(r, g, b)
            }
        }
    }

    @Throws(IOException::class)
    fun decodeCopyRect(input: DataInputStream, x: Int, y: Int, w: Int, h: Int) {
        val srcX = input.readUnsignedShort()
        val srcY = input.readUnsignedShort()
        if (w <= 0 || h <= 0) return

        // Copy through a temporary buffer so overlapping source/destination regions are always safe.
        val temp = IntArray(w * h)
        for (row in 0 until h) {
            val sy = srcY + row
            if (sy !in 0 until height) continue
            val srcRowOffset = sy * width
            val tmpRowOffset = row * w
            for (col in 0 until w) {
                val sx = srcX + col
                if (sx in 0 until width) {
                    temp[tmpRowOffset + col] = backBuffer[srcRowOffset + sx]
                }
            }
        }
        for (row in 0 until h) {
            val dy = y + row
            if (dy !in 0 until height) continue
            val dstRowOffset = dy * width
            val tmpRowOffset = row * w
            for (col in 0 until w) {
                val dx = x + col
                if (dx in 0 until width) {
                    backBuffer[dstRowOffset + dx] = temp[tmpRowOffset + col]
                }
            }
        }
    }

    @Throws(IOException::class)
    fun decodeZrle(input: DataInputStream, x: Int, y: Int, w: Int, h: Int) {
        val compressedLen = input.readInt()
        if (compressedLen < 0 || compressedLen > MAX_COMPRESSED_RECT_BYTES) {
            throw IOException("Invalid ZRLE compressed length: $compressedLen")
        }
        val compressed = ByteArray(compressedLen)
        input.readFully(compressed)
        if (w <= 0 || h <= 0) return

        val inflated = inflateChunk(zrleInflater, compressed)
        val cursor = ByteCursor(inflated)

        var tileY = y
        while (tileY < y + h) {
            val tileH = minOf(ZRLE_TILE_SIZE, (y + h) - tileY)
            var tileX = x
            while (tileX < x + w) {
                val tileW = minOf(ZRLE_TILE_SIZE, (x + w) - tileX)
                decodeZrleTile(cursor, tileX, tileY, tileW, tileH)
                tileX += ZRLE_TILE_SIZE
            }
            tileY += ZRLE_TILE_SIZE
        }
    }

    private fun decodeZrleTile(
        cursor: ByteCursor,
        tileX: Int,
        tileY: Int,
        tileW: Int,
        tileH: Int
    ) {
        val subencoding = cursor.readUnsignedByte()
        when {
            subencoding == 0 -> {
                // Raw CPIXELs (3 bytes LE: B, G, R)
                for (row in 0 until tileH) {
                    val dy = tileY + row
                    for (col in 0 until tileW) {
                        val argb = cursor.readZrleCpixel()
                        putPixel(tileX + col, dy, argb)
                    }
                }
            }
            subencoding == 1 -> {
                // Solid tile
                val argb = cursor.readZrleCpixel()
                fillRect(tileX, tileY, tileW, tileH, argb)
            }
            subencoding in 2..16 -> {
                // Packed palette
                val palette = IntArray(subencoding) { cursor.readZrleCpixel() }
                val bitsPerIndex = when {
                    subencoding == 2 -> 1
                    subencoding <= 4 -> 2
                    else -> 4
                }
                val mask = (1 shl bitsPerIndex) - 1
                for (row in 0 until tileH) {
                    val dy = tileY + row
                    var currentByte = 0
                    var bitsLeft = 0
                    for (col in 0 until tileW) {
                        if (bitsLeft == 0) {
                            currentByte = cursor.readUnsignedByte()
                            bitsLeft = 8
                        }
                        bitsLeft -= bitsPerIndex
                        val idx = (currentByte ushr bitsLeft) and mask
                        putPixel(tileX + col, dy, palette[idx.coerceIn(0, palette.lastIndex)])
                    }
                }
            }
            subencoding == 128 -> {
                // Plain RLE
                val totalPixels = tileW * tileH
                var pixelIdx = 0
                while (pixelIdx < totalPixels) {
                    val argb = cursor.readZrleCpixel()
                    val runLength = readZrleRunLength(cursor)
                    repeat(runLength) {
                        if (pixelIdx < totalPixels) {
                            val px = tileX + (pixelIdx % tileW)
                            val py = tileY + (pixelIdx / tileW)
                            putPixel(px, py, argb)
                            pixelIdx++
                        }
                    }
                }
            }
            subencoding in 130..255 -> {
                // Palette RLE
                val paletteSize = subencoding - 128
                val palette = IntArray(paletteSize) { cursor.readZrleCpixel() }
                val totalPixels = tileW * tileH
                var pixelIdx = 0
                while (pixelIdx < totalPixels) {
                    val marker = cursor.readUnsignedByte()
                    val idx = (marker and 0x7F).coerceIn(0, palette.lastIndex)
                    val argb = palette[idx]
                    val runLength = if ((marker and 0x80) != 0) readZrleRunLength(cursor) else 1
                    repeat(runLength) {
                        if (pixelIdx < totalPixels) {
                            val px = tileX + (pixelIdx % tileW)
                            val py = tileY + (pixelIdx / tileW)
                            putPixel(px, py, argb)
                            pixelIdx++
                        }
                    }
                }
            }
            else -> throw IOException("Unsupported ZRLE tile subencoding: $subencoding")
        }
    }

    private fun readZrleRunLength(cursor: ByteCursor): Int {
        var length = 1
        while (true) {
            val b = cursor.readUnsignedByte()
            length += b
            if (b != 255) break
        }
        return length
    }

    @Throws(IOException::class)
    fun decodeTight(input: DataInputStream, x: Int, y: Int, w: Int, h: Int) {
        val compControl = input.readUnsignedByte()
        for (i in 0 until 4) {
            if ((compControl and (1 shl i)) != 0) {
                tightInflaters[i].reset()
            }
        }

        val mode = (compControl ushr 4) and 0x0F
        when {
            mode == RfbConstants.TIGHT_FILL -> {
                val r = input.readUnsignedByte()
                val g = input.readUnsignedByte()
                val b = input.readUnsignedByte()
                fillRect(x, y, w, h, packArgb(r, g, b))
            }
            mode == RfbConstants.TIGHT_JPEG -> {
                val jpegLen = readTightCompactLength(input)
                val jpegBytes = ByteArray(jpegLen)
                input.readFully(jpegBytes)
                if (w > 0 && h > 0) {
                    val pixels = jpegDecoder.decodeJpeg(jpegBytes, w, h)
                    if (pixels != null) {
                        blitRect(x, y, w, h, pixels)
                    }
                }
            }
            mode <= 0x07 -> {
                val streamId = mode and 0x03
                val hasFilter = (compControl and 0x40) != 0
                val filterId = if (hasFilter) input.readUnsignedByte() else RfbConstants.TIGHT_FILTER_COPY
                decodeTightBasic(input, x, y, w, h, streamId, filterId)
            }
            else -> throw IOException("Unsupported Tight compression mode: $mode")
        }
    }

    @Throws(IOException::class)
    private fun decodeTightBasic(
        input: DataInputStream,
        x: Int,
        y: Int,
        w: Int,
        h: Int,
        streamId: Int,
        filterId: Int
    ) {
        when (filterId) {
            RfbConstants.TIGHT_FILTER_COPY -> {
                val uncompressedSize = w * h * 3
                val data = readTightData(input, streamId, uncompressedSize)
                var offset = 0
                for (row in 0 until h) {
                    val dy = y + row
                    for (col in 0 until w) {
                        if (offset + 2 < data.size) {
                            val r = data[offset].toInt() and 0xFF
                            val g = data[offset + 1].toInt() and 0xFF
                            val b = data[offset + 2].toInt() and 0xFF
                            putPixel(x + col, dy, packArgb(r, g, b))
                            offset += 3
                        }
                    }
                }
            }
            RfbConstants.TIGHT_FILTER_PALETTE -> {
                val numColors = input.readUnsignedByte() + 1
                val palette = IntArray(numColors) {
                    val r = input.readUnsignedByte()
                    val g = input.readUnsignedByte()
                    val b = input.readUnsignedByte()
                    packArgb(r, g, b)
                }
                if (numColors == 2) {
                    val rowBytes = (w + 7) / 8
                    val data = readTightData(input, streamId, rowBytes * h)
                    for (row in 0 until h) {
                        val dy = y + row
                        val base = row * rowBytes
                        for (col in 0 until w) {
                            val byteVal = data[base + (col ushr 3)].toInt() and 0xFF
                            val bit = (byteVal ushr (7 - (col and 7))) and 1
                            putPixel(x + col, dy, palette[bit])
                        }
                    }
                } else {
                    val data = readTightData(input, streamId, w * h)
                    var offset = 0
                    for (row in 0 until h) {
                        val dy = y + row
                        for (col in 0 until w) {
                            val idx = (data[offset++].toInt() and 0xFF).coerceIn(0, palette.lastIndex)
                            putPixel(x + col, dy, palette[idx])
                        }
                    }
                }
            }
            RfbConstants.TIGHT_FILTER_GRADIENT -> {
                val data = readTightData(input, streamId, w * h * 3)
                val prevRow = IntArray(w * 3)
                val currRow = IntArray(w * 3)
                var offset = 0
                for (row in 0 until h) {
                    val dy = y + row
                    for (col in 0 until w) {
                        val base = col * 3
                        for (c in 0 until 3) {
                            val left = if (col > 0) currRow[base - 3 + c] else 0
                            val above = if (row > 0) prevRow[base + c] else 0
                            val topLeft = if (row > 0 && col > 0) prevRow[base - 3 + c] else 0
                            val predicted = (left + above - topLeft).coerceIn(0, 255)
                            val delta = data[offset++].toInt() and 0xFF
                            currRow[base + c] = (predicted + delta) and 0xFF
                        }
                        putPixel(
                            x + col,
                            dy,
                            packArgb(currRow[base], currRow[base + 1], currRow[base + 2])
                        )
                    }
                    currRow.copyInto(prevRow)
                }
            }
            else -> throw IOException("Unsupported Tight filter ID: $filterId")
        }
    }

    @Throws(IOException::class)
    private fun readTightData(
        input: DataInputStream,
        streamId: Int,
        expectedUncompressedSize: Int
    ): ByteArray {
        if (expectedUncompressedSize <= 0) return ByteArray(0)
        if (expectedUncompressedSize < TIGHT_MIN_TO_COMPRESS) {
            val raw = ByteArray(expectedUncompressedSize)
            input.readFully(raw)
            return raw
        }
        val compressedLen = readTightCompactLength(input)
        val compressed = ByteArray(compressedLen)
        input.readFully(compressed)
        return inflateChunk(tightInflaters[streamId], compressed, expectedUncompressedSize)
    }

    @Throws(IOException::class)
    private fun readTightCompactLength(input: DataInputStream): Int {
        var b = input.readUnsignedByte()
        var length = b and 0x7F
        if ((b and 0x80) != 0) {
            b = input.readUnsignedByte()
            length = length or ((b and 0x7F) shl 7)
            if ((b and 0x80) != 0) {
                b = input.readUnsignedByte()
                length = length or ((b and 0xFF) shl 14)
            }
        }
        if (length > MAX_COMPRESSED_RECT_BYTES) {
            throw IOException("Tight compact length exceeds limit: $length")
        }
        return length
    }

    @Throws(IOException::class)
    private fun inflateChunk(
        inflater: Inflater,
        compressed: ByteArray,
        expectedSizeHint: Int = -1
    ): ByteArray {
        inflater.setInput(compressed)
        val out = ByteArrayOutputStream(
            if (expectedSizeHint > 0) expectedSizeHint else maxOf(compressed.size * 2, 1024)
        )
        val buffer = ByteArray(8192)
        try {
            while (!inflater.needsInput() && !inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count > 0) {
                    out.write(buffer, 0, count)
                    if (expectedSizeHint > 0 && out.size() >= expectedSizeHint) break
                } else {
                    if (inflater.needsDictionary()) {
                        throw IOException("Zlib stream unexpectedly requires a preset dictionary")
                    }
                    break
                }
            }
        } catch (e: DataFormatException) {
            throw IOException("Failed to inflate RFB zlib payload", e)
        }
        return out.toByteArray()
    }

    private fun putPixel(x: Int, y: Int, argb: Int) {
        if (x in 0 until width && y in 0 until height) {
            backBuffer[y * width + x] = argb
        }
    }

    private fun fillRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {
        val startX = x.coerceIn(0, width)
        val endX = (x + w).coerceIn(0, width)
        val startY = y.coerceIn(0, height)
        val endY = (y + h).coerceIn(0, height)
        for (row in startY until endY) {
            backBuffer.fill(argb, row * width + startX, row * width + endX)
        }
    }

    private fun blitRect(x: Int, y: Int, w: Int, h: Int, pixels: IntArray) {
        for (row in 0 until h) {
            val dy = y + row
            if (dy !in 0 until height) continue
            val dstRow = dy * width
            val srcRow = row * w
            for (col in 0 until w) {
                val dx = x + col
                if (dx in 0 until width) {
                    backBuffer[dstRow + dx] = pixels[srcRow + col] or (0xFF shl 24)
                }
            }
        }
    }

    fun release() {
        zrleInflater.end()
        tightInflaters.forEach { it.end() }
    }

    private class ByteCursor(private val data: ByteArray) {
        private var pos = 0

        fun readUnsignedByte(): Int {
            if (pos >= data.size) throw EOFException("Unexpected end of inflated RFB data")
            return data[pos++].toInt() and 0xFF
        }

        /**
         * Reads a 3-byte ZRLE CPIXEL for our little-endian 32bpp/24-depth pixel format (B, G, R).
         */
        fun readZrleCpixel(): Int {
            if (pos + 2 >= data.size) throw EOFException("Unexpected end of ZRLE CPIXEL stream")
            val b = data[pos++].toInt() and 0xFF
            val g = data[pos++].toInt() and 0xFF
            val r = data[pos++].toInt() and 0xFF
            return packArgb(r, g, b)
        }
    }

    companion object {
        private const val OPAQUE_BLACK = 0xFF0D0C0C.toInt()
        private const val ZRLE_TILE_SIZE = 64
        private const val TIGHT_MIN_TO_COMPRESS = 12
        private const val MAX_COMPRESSED_RECT_BYTES = 64 * 1024 * 1024

        fun packArgb(r: Int, g: Int, b: Int): Int =
            (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
    }
}
