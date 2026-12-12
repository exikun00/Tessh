package com.exikun00.tessh.core.network.viewer

import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.model.ViewerFrameBuffer
import com.exikun00.tessh.domain.model.ViewerProtocol
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VncRfbProtocolTest {

    @Test
    fun reverseBits_isExactBitwiseMirrorAndInvolutionForAllBytes() {
        assertEquals(0x00.toByte(), VncDesCipher.reverseBits(0x00.toByte()))
        assertEquals(0xFF.toByte(), VncDesCipher.reverseBits(0xFF.toByte()))
        assertEquals(0x01.toByte(), VncDesCipher.reverseBits(0x80.toByte()))
        assertEquals(0x80.toByte(), VncDesCipher.reverseBits(0x01.toByte()))
        assertEquals(0x55.toByte(), VncDesCipher.reverseBits(0xAA.toByte()))
        // 'a' = 0x61 = 0110_0001 -> reversed = 1000_0110 = 0x86
        assertEquals(0x86.toByte(), VncDesCipher.reverseBits('a'.code.toByte()))

        for (v in 0..255) {
            val b = v.toByte()
            assertEquals(b, VncDesCipher.reverseBits(VncDesCipher.reverseBits(b)))
        }
    }

    @Test
    fun prepareVncKey_truncatesAt8CharsAndZeroPadsShorterPasswords() {
        val shortKey = VncDesCipher.prepareVncKey("a".toCharArray())
        assertEquals(8, shortKey.size)
        assertEquals(0x86.toByte(), shortKey[0])
        for (i in 1..7) assertEquals(0x00.toByte(), shortKey[i])

        val longKey = VncDesCipher.prepareVncKey("1234567890EXTRA".toCharArray())
        val exactKey = VncDesCipher.prepareVncKey("12345678".toCharArray())
        assertArrayEquals(exactKey, longKey)
    }

    @Test
    fun encryptChallenge_matchesStandardDesTestVectorAndProduces16Bytes() {
        // Empty password -> 8 zero bytes (bit-reversal of 0 is 0).
        // Standard NIST DES ECB encryption of 0x0000000000000000 with key 0x0000000000000000
        // is 0x8CA64DE9C1B123A7 (repeated across both 8-byte challenge blocks).
        val zeroChallenge = ByteArray(16) { 0 }
        val response = VncDesCipher.encryptChallenge(zeroChallenge, CharArray(0))
        val expected = byteArrayOf(
            0x8C.toByte(), 0xA6.toByte(), 0x4D, 0xE9.toByte(),
            0xC1.toByte(), 0xB1.toByte(), 0x23, 0xA7.toByte(),
            0x8C.toByte(), 0xA6.toByte(), 0x4D, 0xE9.toByte(),
            0xC1.toByte(), 0xB1.toByte(), 0x23, 0xA7.toByte()
        )
        assertArrayEquals(expected, response)

        val nonZeroResp = VncDesCipher.encryptChallenge(zeroChallenge, "secret".toCharArray())
        assertEquals(16, nonZeroResp.size)
        assertNotEquals(expected.toList(), nonZeroResp.toList())
    }

    @Test
    fun handshakeHelpers_parseNegotiateVersionsAndSelectSecurityTypes() {
        assertEquals(
            RfbVersion(3, 8),
            VncRfbHandshake.parseServerVersion("RFB 003.008\n".toByteArray(StandardCharsets.US_ASCII))
        )
        assertEquals(
            RfbVersion(3, 7),
            VncRfbHandshake.parseServerVersion("RFB 003.007\n".toByteArray(StandardCharsets.US_ASCII))
        )
        assertNull(
            VncRfbHandshake.parseServerVersion("HTTP/1.1 200".toByteArray(StandardCharsets.US_ASCII))
        )

        assertEquals(RfbVersion(3, 8), VncRfbHandshake.negotiateVersion(RfbVersion(3, 9)))
        assertEquals(RfbVersion(3, 8), VncRfbHandshake.negotiateVersion(RfbVersion(3, 8)))
        assertEquals(RfbVersion(3, 7), VncRfbHandshake.negotiateVersion(RfbVersion(3, 7)))
        assertEquals(RfbVersion(3, 3), VncRfbHandshake.negotiateVersion(RfbVersion(3, 3)))
        assertEquals("RFB 003.008\n", RfbVersion(3, 8).toProtocolString())

        // Security type selection
        assertEquals(
            RfbConstants.SECURITY_VNC_AUTH,
            VncRfbHandshake.selectSecurityType(intArrayOf(1, 2), hasPassword = true)
        )
        assertEquals(
            RfbConstants.SECURITY_NONE,
            VncRfbHandshake.selectSecurityType(intArrayOf(1, 2), hasPassword = false)
        )
        assertEquals(
            RfbConstants.SECURITY_VNC_AUTH,
            VncRfbHandshake.selectSecurityType(intArrayOf(2), hasPassword = false)
        )
        assertNull(VncRfbHandshake.selectSecurityType(intArrayOf(18, 19), hasPassword = true))
    }

    @Test
    fun pixelFormat_roundTripsWireSerialization() {
        val wire = RfbPixelFormat.ANDROID_ARGB_32.toWireBytes()
        assertEquals(16, wire.size)
        assertEquals(RfbPixelFormat.ANDROID_ARGB_32, RfbPixelFormat.fromWireBytes(wire))
    }

    @Test
    fun frameDecoder_decodesRawCopyRectDesktopSizeZrleAndTight() {
        val decoder = VncFrameDecoder(4, 4)

        // 1. Raw 2x1 red + green pixels at (0, 0) (LE BGRA: B, G, R, X)
        val rawPayload = byteArrayOf(
            0x00, 0x00, 0xFF.toByte(), 0x00, // Red
            0x00, 0xFF.toByte(), 0x00, 0x00  // Green
        )
        decoder.decodeRectangle(
            DataInputStream(ByteArrayInputStream(rawPayload)),
            0, 0, 2, 1, RfbConstants.ENCODING_RAW
        )
        val snap1 = decoder.snapshot()
        assertEquals(0xFFFF0000.toInt(), snap1.pixels[0])
        assertEquals(0xFF00FF00.toInt(), snap1.pixels[1])

        // 2. CopyRect (0,0) -> (1,0) overlapping 2x1
        val copyPayload = ByteArrayOutputStream().apply {
            DataOutputStream(this).apply {
                writeShort(0)
                writeShort(0)
            }
        }.toByteArray()
        decoder.decodeRectangle(
            DataInputStream(ByteArrayInputStream(copyPayload)),
            1, 0, 2, 1, RfbConstants.ENCODING_COPY_RECT
        )
        val snap2 = decoder.snapshot()
        // Previous snapshot must remain immutable (double buffered)
        assertEquals(0xFF00FF00.toInt(), snap1.pixels[1])
        assertEquals(0xFFFF0000.toInt(), snap2.pixels[1])
        assertEquals(0xFF00FF00.toInt(), snap2.pixels[2])

        // 3. ZRLE solid blue tile at (0, 1) size 2x2 (subencoding=1, CPIXEL LE B,G,R = 0xFF,0x00,0x00)
        val zrleUncompressed = byteArrayOf(1, 0xFF.toByte(), 0x00, 0x00)
        val zrleCompressed = zlibCompress(zrleUncompressed)
        val zrleStream = ByteArrayOutputStream().apply {
            DataOutputStream(this).apply {
                writeInt(zrleCompressed.size)
                write(zrleCompressed)
            }
        }.toByteArray()
        decoder.decodeRectangle(
            DataInputStream(ByteArrayInputStream(zrleStream)),
            0, 1, 2, 2, RfbConstants.ENCODING_ZRLE
        )
        val snap3 = decoder.snapshot()
        assertEquals(0xFF0000FF.toInt(), snap3.pixels[1 * 4 + 0])
        assertEquals(0xFF0000FF.toInt(), snap3.pixels[2 * 4 + 1])

        // 4. Tight Fill yellow at (2, 2) size 2x2 (compControl=0x80, TPIXEL R,G,B = 0xFF,0xFF,0x00)
        val tightFill = byteArrayOf(0x80.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x00)
        decoder.decodeRectangle(
            DataInputStream(ByteArrayInputStream(tightFill)),
            2, 2, 2, 2, RfbConstants.ENCODING_TIGHT
        )
        val snap4 = decoder.snapshot()
        assertEquals(0xFFFFFF00.toInt(), snap4.pixels[2 * 4 + 2])
        assertEquals(0xFFFFFF00.toInt(), snap4.pixels[3 * 4 + 3])

        // 5. DesktopSize pseudo-encoding resizes framebuffer to 8x6
        val resized = decoder.decodeRectangle(
            DataInputStream(ByteArrayInputStream(ByteArray(0))),
            0, 0, 8, 6, RfbConstants.ENCODING_DESKTOP_SIZE
        )
        assertTrue(resized)
        assertEquals(8, decoder.width)
        assertEquals(6, decoder.height)

        decoder.release()
    }

    @Test
    fun vncDisplayClient_completesRfb38VncAuthHandshakeAndReceivesFrameAndClipboard() = runBlocking {
        val password = "tessh".toCharArray()
        val challenge = ByteArray(16) { (it + 1).toByte() }
        val expectedResponse = VncDesCipher.encryptChallenge(challenge, password)

        val serverSocket = ServerSocket(0)
        val port = serverSocket.localPort
        val connectedLatch = CountDownLatch(1)
        val frameLatch = CountDownLatch(1)
        val clipboardLatch = CountDownLatch(1)

        var receivedFrame: ViewerFrameBuffer? = null
        var receivedClipboard: String? = null
        var authMatched = false

        val serverThread = Thread {
            serverSocket.use { ss ->
                ss.accept().use { client ->
                    val sIn = DataInputStream(client.getInputStream())
                    val sOut = DataOutputStream(client.getOutputStream())

                    // 1. Send ProtocolVersion
                    sOut.write("RFB 003.008\n".toByteArray(StandardCharsets.US_ASCII))
                    sOut.flush()
                    val clientBanner = ByteArray(12)
                    sIn.readFully(clientBanner)

                    // 2. Offer VNC Auth (2)
                    sOut.writeByte(1)
                    sOut.writeByte(RfbConstants.SECURITY_VNC_AUTH)
                    sOut.flush()
                    val chosenType = sIn.readUnsignedByte()
                    if (chosenType == RfbConstants.SECURITY_VNC_AUTH) {
                        sOut.write(challenge)
                        sOut.flush()
                        val resp = ByteArray(16)
                        sIn.readFully(resp)
                        authMatched = resp.contentEquals(expectedResponse)
                        sOut.writeInt(if (authMatched) 0 else 1)
                        sOut.flush()
                    }

                    // 3. Read ClientInit
                    sIn.readUnsignedByte()

                    // 4. Send ServerInit (2x2 desktop named "TestBox")
                    sOut.writeShort(2)
                    sOut.writeShort(2)
                    sOut.write(RfbPixelFormat.ANDROID_ARGB_32.toWireBytes())
                    val nameBytes = "TestBox".toByteArray(StandardCharsets.UTF_8)
                    sOut.writeInt(nameBytes.size)
                    sOut.write(nameBytes)
                    sOut.flush()

                    // Read SetPixelFormat, SetEncodings, initial FramebufferUpdateRequest
                    val msg0 = sIn.readUnsignedByte()
                    if (msg0 == RfbConstants.MSG_C2S_SET_PIXEL_FORMAT) {
                        sIn.readFully(ByteArray(19))
                    }
                    val msg1 = sIn.readUnsignedByte()
                    if (msg1 == RfbConstants.MSG_C2S_SET_ENCODINGS) {
                        sIn.readUnsignedByte()
                        val encCount = sIn.readUnsignedShort()
                        sIn.readFully(ByteArray(encCount * 4))
                    }
                    val msg2 = sIn.readUnsignedByte()
                    if (msg2 == RfbConstants.MSG_C2S_FRAMEBUFFER_UPDATE_REQUEST) {
                        sIn.readFully(ByteArray(9))
                    }

                    // Send a 1x1 Raw crimson pixel at (0, 0)
                    sOut.writeByte(RfbConstants.MSG_S2C_FRAMEBUFFER_UPDATE)
                    sOut.writeByte(0)
                    sOut.writeShort(1) // 1 rect
                    sOut.writeShort(0) // x
                    sOut.writeShort(0) // y
                    sOut.writeShort(1) // w
                    sOut.writeShort(1) // h
                    sOut.writeInt(RfbConstants.ENCODING_RAW)
                    sOut.write(byteArrayOf(0x4D, 0x1E, 0xE6.toByte(), 0x00)) // BGRA for #E61E4D
                    sOut.flush()

                    // Send ServerCutText clipboard
                    val clipBytes = "hello-tessh".toByteArray(StandardCharsets.ISO_8859_1)
                    sOut.writeByte(RfbConstants.MSG_S2C_SERVER_CUT_TEXT)
                    sOut.writeByte(0)
                    sOut.writeShort(0)
                    sOut.writeInt(clipBytes.size)
                    sOut.write(clipBytes)
                    sOut.flush()

                    clipboardLatch.await(3, TimeUnit.SECONDS)
                }
            }
        }
        serverThread.start()

        val client = VncDisplayClient()
        try {
            val result = client.connect(
                config = RemoteDisplayConfig(
                    host = "127.0.0.1",
                    port = port,
                    protocol = ViewerProtocol.VNC,
                    effectiveUri = "vnc://127.0.0.1:$port",
                    password = password,
                    connectionTimeoutSec = 5,
                    autoSyncClipboard = true
                ),
                callbacks = object : RemoteDisplayCallbacks {
                    override fun onConnected(width: Int, height: Int, desktopName: String) {
                        connectedLatch.countDown()
                    }
                    override fun onFramebufferUpdate(frameBuffer: ViewerFrameBuffer) {
                        receivedFrame = frameBuffer
                        frameLatch.countDown()
                    }
                    override fun onDesktopSizeChanged(width: Int, height: Int) {}
                    override fun onRemoteClipboard(text: String) {
                        receivedClipboard = text
                        clipboardLatch.countDown()
                    }
                    override fun onDisconnected(error: TesshError?) {}
                    override fun onError(error: TesshError) {}
                }
            )

            assertTrue(result is TesshResult.Success)
            assertTrue(connectedLatch.await(3, TimeUnit.SECONDS))
            assertTrue(frameLatch.await(3, TimeUnit.SECONDS))
            assertTrue(clipboardLatch.await(3, TimeUnit.SECONDS))
            assertTrue(authMatched)
            assertEquals(0xFFE61E4D.toInt(), receivedFrame!!.pixels[0])
            assertEquals("hello-tessh", receivedClipboard)
        } finally {
            client.close()
            serverThread.join(2000)
        }
    }

    private fun zlibCompress(input: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(input)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) out.write(buf, 0, n)
        }
        deflater.end()
        return out.toByteArray()
    }
}
