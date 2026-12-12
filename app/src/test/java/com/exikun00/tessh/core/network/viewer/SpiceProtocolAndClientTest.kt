package com.exikun00.tessh.core.network.viewer

import com.exikun00.tessh.domain.model.RemoteKeyCode
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.model.ViewerFrameBuffer
import com.exikun00.tessh.domain.model.ViewerProtocol
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import java.util.Date
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpiceProtocolAndClientTest {

    @Test
    fun byteReaderWriter_andRectWireOrderAreLittleEndian() {
        val writer = SpiceByteWriter()
            .writeUInt8(0xAB)
            .writeUInt16(0x1234)
            .writeInt32(0x11223344)
            .writeInt64(0x0102030405060708L)
            .writeRect(SpiceRect(top = 10, left = 20, bottom = 30, right = 40))
            .writePoint(SpicePoint(x = 123, y = 456))

        val bytes = writer.toByteArray()
        assertEquals(0xAB, bytes[0].toInt() and 0xFF)
        assertEquals(0x34, bytes[1].toInt() and 0xFF)
        assertEquals(0x12, bytes[2].toInt() and 0xFF)

        val reader = SpiceByteReader(bytes)
        assertEquals(0xAB, reader.readUInt8())
        assertEquals(0x1234, reader.readUInt16())
        assertEquals(0x11223344, reader.readInt32())
        assertEquals(0x0102030405060708L, reader.readInt64())

        // Verify SpiceRect wire order is strictly (top, left, bottom, right)
        val rectOffset = reader.position
        assertEquals(10, SpiceByteReader(bytes, rectOffset).readInt32())
        assertEquals(20, SpiceByteReader(bytes, rectOffset + 4).readInt32())
        assertEquals(30, SpiceByteReader(bytes, rectOffset + 8).readInt32())
        assertEquals(40, SpiceByteReader(bytes, rectOffset + 12).readInt32())

        val rect = reader.readRect()
        assertEquals(SpiceRect(top = 10, left = 20, bottom = 30, right = 40), rect)
        assertEquals(SpicePoint(x = 123, y = 456), reader.readPoint())
        assertEquals(0, reader.remaining)
    }

    @Test
    fun wireCodec_encodesLinkMessAndSupportsMiniAndFullDataHeaders() {
        val linkBytes = SpiceWireCodec.encodeLinkMess(
            connectionId = 42,
            channelType = SpiceConstants.CHANNEL_DISPLAY,
            channelId = 0,
            commonCaps = SpiceConstants.capMask(
                SpiceConstants.COMMON_CAP_PROTOCOL_AUTH_SELECTION,
                SpiceConstants.COMMON_CAP_AUTH_SPICE,
                SpiceConstants.COMMON_CAP_MINI_HEADER
            ),
            channelCaps = SpiceConstants.capMask(SpiceConstants.DISPLAY_CAP_PREF_COMPRESSION)
        )
        val reader = SpiceByteReader(linkBytes)
        assertEquals("REDQ", reader.readAscii(4))
        assertEquals(2, reader.readInt32())
        assertEquals(2, reader.readInt32())
        val bodySize = reader.readInt32()
        assertEquals(SpiceConstants.LINK_MESS_FIXED_SIZE + 8, bodySize)
        assertEquals(42, reader.readInt32())
        assertEquals(SpiceConstants.CHANNEL_DISPLAY, reader.readUInt8())
        assertEquals(0, reader.readUInt8())
        assertEquals(1, reader.readInt32())
        assertEquals(1, reader.readInt32())
        assertEquals(18, reader.readInt32()) // caps_offset == 18
        val common0 = reader.readInt32()
        val chan0 = reader.readInt32()
        assertTrue(SpiceConstants.hasCap(intArrayOf(common0), SpiceConstants.COMMON_CAP_MINI_HEADER))
        assertTrue(SpiceConstants.hasCap(intArrayOf(chan0), SpiceConstants.DISPLAY_CAP_PREF_COMPRESSION))

        // Mini header (6 bytes)
        val miniOut = ByteArrayOutputStream()
        SpiceWireCodec.writeMessage(miniOut, useMiniHeader = true, serial = 1, type = 105, payload = byteArrayOf(1, 2))
        assertEquals(8, miniOut.size())
        val miniMsg = SpiceWireCodec.readMessage(ByteArrayInputStream(miniOut.toByteArray()), useMiniHeader = true)
        assertEquals(105, miniMsg.type)
        assertArrayEquals(byteArrayOf(1, 2), miniMsg.payload)

        // Full header (18 bytes) + sub_list expansion
        val subBody = SpiceByteWriter()
            .writeUInt8(99) // main payload byte at offset 0
            .writeUInt16(1) // sub_list at offset 1: count = 1
            .writeInt32(7)  // offset of sub-message = 7
            .writeUInt16(SpiceConstants.MSG_DISPLAY_INVAL_ALL_PIXMAPS)
            .writeInt32(0)
            .toByteArray()
        val fullHdr = SpiceByteWriter()
            .writeInt64(7L)
            .writeUInt16(SpiceConstants.MSG_DISPLAY_MARK)
            .writeInt32(subBody.size)
            .writeInt32(1) // sub_list offset
            .writeBytes(subBody)
            .toByteArray()
        val fullFrame = SpiceWireCodec.readMessage(ByteArrayInputStream(fullHdr), useMiniHeader = false)
        assertEquals(7L, fullFrame.serial)
        assertEquals(SpiceConstants.MSG_DISPLAY_MARK, fullFrame.type)
        val expanded = SpiceWireCodec.expandSubMessages(fullFrame)
        assertEquals(2, expanded.size)
        assertEquals(SpiceConstants.MSG_DISPLAY_INVAL_ALL_PIXMAPS, expanded[0].type)
        assertEquals(SpiceConstants.MSG_DISPLAY_MARK, expanded[1].type)
    }

    @Test
    fun ticketAuth_encryptsPasswordAndEmptyNullByteWithRsa1024OaepSha1() {
        val keyPair = generateRsa1024KeyPair()
        val pubDer = keyPair.public.encoded
        assertEquals(SpiceConstants.TICKET_PUBKEY_BYTES, pubDer.size)

        val encrypted = SpiceTicketAuth.encryptTicket(pubDer, "pve-secret-123".toCharArray())
        assertEquals(SpiceConstants.TICKET_ENCRYPTED_BYTES, encrypted.size)
        val decrypted = decryptRsaOaep(keyPair, encrypted)
        assertArrayEquals("pve-secret-123\u0000".toByteArray(StandardCharsets.UTF_8), decrypted)

        val encryptedEmpty = SpiceTicketAuth.encryptTicket(pubDer, null)
        assertEquals(SpiceConstants.TICKET_ENCRYPTED_BYTES, encryptedEmpty.size)
        assertArrayEquals(byteArrayOf(0), decryptRsaOaep(keyPair, encryptedEmpty))

        assertEquals(
            TesshError.AuthenticationFailed,
            SpiceTicketAuth.mapLinkError(SpiceConstants.LINK_ERR_PERMISSION_DENIED)
        )
    }

    @Test
    fun scancodes_mapNormalAndExtendedXtSet1ToSpiceUint32() {
        // Regular key: 'a' (0x1E)
        assertEquals(0x0000001E, SpiceScancodes.toSpiceCode(0x1E, pressed = true))
        assertEquals(0x0000009E, SpiceScancodes.toSpiceCode(0x1E, pressed = false))

        // Extended key: Arrow Up (0xE048) -> wire LE bytes [0xE0, 0x48, 0x00, 0x00] / [0xE0, 0xC8, 0x00, 0x00]
        assertEquals(0x000048E0, SpiceScancodes.toSpiceCode(0xE048, pressed = true))
        assertEquals(0x0000C8E0, SpiceScancodes.toSpiceCode(0xE048, pressed = false))

        val wireBytes = SpiceByteWriter(4).writeInt32(SpiceScancodes.toSpiceCode(0xE053, pressed = false)).toByteArray()
        assertArrayEquals(byteArrayOf(0xE0.toByte(), 0xD3.toByte(), 0x00, 0x00), wireBytes)
    }

    @Test
    fun bitmapDecoder_decodes32_24_16_andPalettedTopDownAndBottomUp() {
        // 32bpp BGRX bottom-up (2x2)
        val bmp32 = byteArrayOf(
            // row 0 in buffer (bottom row of image): Blue, Green
            0xFF.toByte(), 0x00, 0x00, 0x00, 0x00, 0xFF.toByte(), 0x00, 0x00,
            // row 1 in buffer (top row of image): Red, White
            0x00, 0x00, 0xFF.toByte(), 0x00, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x00
        )
        val decoded32 = SpiceBitmapDecoder.decode(
            format = SpiceConstants.BITMAP_FMT_32BIT,
            width = 2,
            height = 2,
            stride = 8,
            topDown = false,
            data = bmp32
        )!!
        assertEquals(0xFFFF0000.toInt(), decoded32.pixels[0]) // top-left Red
        assertEquals(0xFFFFFFFF.toInt(), decoded32.pixels[1]) // top-right White
        assertEquals(0xFF0000FF.toInt(), decoded32.pixels[2]) // bottom-left Blue
        assertEquals(0xFF00FF00.toInt(), decoded32.pixels[3]) // bottom-right Green

        // 24bpp BGR top-down (2x1)
        val bmp24 = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66)
        val decoded24 = SpiceBitmapDecoder.decode(
            format = SpiceConstants.BITMAP_FMT_24BIT,
            width = 2,
            height = 1,
            stride = 6,
            topDown = true,
            data = bmp24
        )!!
        assertEquals(0xFF332211.toInt(), decoded24.pixels[0])
        assertEquals(0xFF665544.toInt(), decoded24.pixels[1])

        // 16bpp RGB555 top-down: pure red = 0x7C00, pure green = 0x03E0
        val bmp16 = byteArrayOf(0x00, 0x7C, 0xE0.toByte(), 0x03)
        val decoded16 = SpiceBitmapDecoder.decode(
            format = SpiceConstants.BITMAP_FMT_16BIT,
            width = 2,
            height = 1,
            stride = 4,
            topDown = true,
            data = bmp16
        )!!
        assertEquals(0xFFFF0000.toInt(), decoded16.pixels[0])
        assertEquals(0xFF00FF00.toInt(), decoded16.pixels[1])

        // 4bpp BE paletted + 1bpp BE paletted
        val palette = intArrayOf(0xFF000000.toInt(), 0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt())
        val decoded4 = SpiceBitmapDecoder.decode(
            format = SpiceConstants.BITMAP_FMT_4BIT_BE,
            width = 2,
            height = 1,
            stride = 1,
            topDown = true,
            data = byteArrayOf(0x12),
            palette = palette
        )!!
        assertEquals(0xFFFF0000.toInt(), decoded4.pixels[0])
        assertEquals(0xFF00FF00.toInt(), decoded4.pixels[1])

        val decoded1 = SpiceBitmapDecoder.decode(
            format = SpiceConstants.BITMAP_FMT_1BIT_BE,
            width = 2,
            height = 1,
            stride = 1,
            topDown = true,
            data = byteArrayOf(0x80.toByte()),
            palette = palette
        )!!
        assertEquals(0xFFFF0000.toInt(), decoded1.pixels[0])
        assertEquals(0xFF000000.toInt(), decoded1.pixels[1])
    }

    @Test
    fun lzDecoder_decodesLzRgbAndLzPltWithBackReferences() {
        // LZ_RGB 5x1 top-down matching spice-common/common/lz_decompress_tmpl.c:
        // literal 2 pixels (Red, Green), match len=2 ((2<<5) -> (2-1)+1=2) from ofs=2 (1+1) -> Red, Green,
        // then match len=1 ((1<<5) -> (1-1)+1=1) from ofs=2 -> Red.
        val lzRgb = ByteArrayOutputStream().apply {
            writeBeInt32(SpiceLzDecoder.LZ_MAGIC_BE)
            writeBeInt32(0x00010001) // version
            writeBeInt32(SpiceLzDecoder.LZ_IMAGE_TYPE_RGB32)
            writeBeInt32(5) // width
            writeBeInt32(1) // height
            writeBeInt32(20) // stride
            writeBeInt32(1) // top_down
            // ctrl = 1 -> 2 literal BGR pixels
            write(1)
            write(byteArrayOf(0x00, 0x00, 0xFF.toByte())) // Red
            write(byteArrayOf(0x00, 0xFF.toByte(), 0x00)) // Green
            // match: ctrl=(2 << 5) -> len=(2-1)+1=2 pixels, ofs=1 -> 1+1=2 pixels back (Red, Green)
            write((2 shl 5) or 0)
            write(1)
            // match: ctrl=(1 << 5) -> len=(1-1)+1=1 pixel, ofs=1 -> 1+1=2 pixels back (Red)
            write((1 shl 5) or 0)
            write(1)
        }.toByteArray()

        val decodedRgb = SpiceLzDecoder.decodeLz(lzRgb)!!
        assertEquals(5, decodedRgb.width)
        assertEquals(1, decodedRgb.height)
        assertEquals(0xFFFF0000.toInt(), decodedRgb.pixels[0])
        assertEquals(0xFF00FF00.toInt(), decodedRgb.pixels[1])
        assertEquals(0xFFFF0000.toInt(), decodedRgb.pixels[2])
        assertEquals(0xFF00FF00.toInt(), decodedRgb.pixels[3])
        assertEquals(0xFFFF0000.toInt(), decodedRgb.pixels[4])

        // LZ_PLT 8-bit 4x1: literal [1], then match len=3 (1+2) at ofs=1 (0+1) -> [1, 1, 1, 1]
        val lzPlt = ByteArrayOutputStream().apply {
            writeBeInt32(SpiceLzDecoder.LZ_MAGIC_BE)
            writeBeInt32(0x00010001)
            writeBeInt32(SpiceLzDecoder.LZ_IMAGE_TYPE_PLT8)
            writeBeInt32(4)
            writeBeInt32(1)
            writeBeInt32(4)
            writeBeInt32(1)
            write(0) // 1 literal byte
            write(1) // palette index 1
            write(1 shl 5) // match len = 1 + 2 = 3
            write(0) // ofs = 0 + 1 = 1
        }.toByteArray()

        val palette = intArrayOf(0xFF000000.toInt(), 0xFF123456.toInt())
        val decodedPlt = SpiceLzDecoder.decodeLz(lzPlt, palette = palette)!!
        assertTrue(decodedPlt.pixels.all { it == 0xFF123456.toInt() })
    }

    @Test
    fun quicDecoder_decodesGolombRiceAndRleRgb32Image() {
        // Encode a 2x2 solid color (0x10, 0x20, 0x30) using matching QUIC Golomb-Rice (l=7 initial bestcode)
        // Pixel (0,0): pred=0 -> R=0x10 (L=32), G=0x20 (L=64), B=0x30 (L=96).
        // With l=7, q = L >> 7 = 0 -> unary '1', 7-bit remainder = L & 0x7F.
        // Pixel (1,0): pred=prev -> delta=0 (L=0) -> after (0,0) waitcnt=0 updated bucket[0] bestcode.
        // Simpler & exact: encode a 1x1 RGB32 image where each channel starts with bestcode=7!
        val bits = BitWriterMsb()
        // R = 0x12 -> xlatU2L[0x12] = 0x24 (36): q=0 ('1'), r=36 (7 bits)
        bits.writeGolomb(36, 7)
        // G = 0x34 -> xlatU2L[0x34] = 0x68 (104): q=0 ('1'), r=104 (7 bits)
        bits.writeGolomb(104, 7)
        // B = 0x22 -> xlatU2L[0x22] = 0x44 (68): q=0 ('1'), r=68 (7 bits)
        bits.writeGolomb(68, 7)

        val quicBytes = SpiceByteWriter()
            .writeInt32(SpiceQuicDecoder.QUIC_MAGIC_LE)
            .writeInt32(0x00000000)
            .writeInt32(SpiceQuicDecoder.QUIC_IMAGE_TYPE_RGB32)
            .writeInt32(1)
            .writeInt32(1)
            .writeBytes(bits.toLittleEndianWords())
            .toByteArray()

        val decoded = SpiceQuicDecoder.decodeQuic(quicBytes)!!
        assertEquals(1, decoded.width)
        assertEquals(1, decoded.height)
        assertEquals(0xFF123422.toInt(), decoded.pixels[0])
    }

    @Test
    fun canvas_handlesSurfaceDrawFillCopyCacheCopyBitsJpegAndMjpeg() {
        val fakeJpeg = SpiceJpegDecoder { _, w, h -> IntArray(w * h) { 0xFF778899.toInt() } }
        val canvas = SpiceCanvas(jpegDecoder = fakeJpeg)

        // 1. Create primary 8x8 surface (id=0)
        val createPayload = SpiceByteWriter(20)
            .writeInt32(0)
            .writeInt32(8)
            .writeInt32(8)
            .writeInt32(SpiceConstants.SURFACE_FMT_32_XRGB)
            .writeInt32(SpiceConstants.SURFACE_FLAGS_PRIMARY)
            .toByteArray()
        assertNotNull(canvas.handleSurfaceCreate(createPayload))

        // 2. DRAW_FILL solid green into rect (top=0, left=0, bottom=4, right=4) with clip (top=1, left=1, bottom=3, right=3)
        val fillPayload = SpiceByteWriter()
            .writeInt32(0) // surface_id
            .writeRect(SpiceRect(top = 0, left = 0, bottom = 4, right = 4))
            .writeUInt8(SpiceConstants.CLIP_TYPE_RECTS)
            .writeInt32(1)
            .writeRect(SpiceRect(top = 1, left = 1, bottom = 3, right = 3))
            .writeUInt8(SpiceConstants.BRUSH_TYPE_SOLID)
            .writeInt32(0x0000FF00) // green
            .writeUInt16(0) // rop
            .toByteArray()
        assertTrue(canvas.handleDrawFill(fillPayload))
        val p = canvas.primarySurface()!!
        assertEquals(0xFF000000.toInt(), p.pixels[0]) // outside clip
        assertEquals(0xFF00FF00.toInt(), p.pixels[1 * 8 + 1]) // inside clip
        assertEquals(0xFF00FF00.toInt(), p.pixels[2 * 8 + 2]) // inside clip
        assertEquals(0xFF000000.toInt(), p.pixels[3 * 8 + 3]) // outside clip

        // 3. DRAW_COPY 2x2 red BITMAP with CACHE_ME (id=999) into (top=0, left=4, bottom=2, right=6)
        val drawCopyWithBitmap = buildDrawCopyBitmapPayload(
            surfaceId = 0,
            dest = SpiceRect(top = 0, left = 4, bottom = 2, right = 6),
            imageId = 999L,
            imageFlags = SpiceConstants.IMAGE_FLAGS_CACHE_ME,
            bgrColor = byteArrayOf(0x00, 0x00, 0xFF.toByte())
        )
        assertTrue(canvas.handleDrawCopy(drawCopyWithBitmap))
        assertEquals(0xFFFF0000.toInt(), p.pixels[0 * 8 + 4])
        assertNotNull(canvas.getCachedImage(999L))

        // 4. DRAW_COPY FROM_CACHE (id=999) into (top=4, left=4, bottom=6, right=6)
        val drawCopyFromCache = buildDrawCopyFromCachePayload(
            surfaceId = 0,
            dest = SpiceRect(top = 4, left = 4, bottom = 6, right = 6),
            imageId = 999L
        )
        assertTrue(canvas.handleDrawCopy(drawCopyFromCache))
        assertEquals(0xFFFF0000.toInt(), p.pixels[4 * 8 + 4])

        // 5. INVAL_LIST removes cached id 999
        val invalPayload = SpiceByteWriter()
            .writeUInt16(1)
            .writeUInt8(SpiceConstants.RES_TYPE_PIXMAP)
            .writeInt64(999L)
            .toByteArray()
        canvas.handleInvalList(invalPayload)
        assertNull(canvas.getCachedImage(999L))

        // 6. COPY_BITS overlapping scroll: copy (1,1)-(3,3) green block down-right by (1,1) to (2,2)-(4,4)
        val copyBitsPayload = SpiceByteWriter()
            .writeInt32(0)
            .writeRect(SpiceRect(top = 2, left = 2, bottom = 4, right = 4))
            .writeUInt8(SpiceConstants.CLIP_TYPE_NONE)
            .writePoint(SpicePoint(x = 1, y = 1))
            .toByteArray()
        assertTrue(canvas.handleCopyBits(copyBitsPayload))
        assertEquals(0xFF00FF00.toInt(), p.pixels[3 * 8 + 3])

        // 7. MJPEG STREAM_CREATE + STREAM_DATA
        val streamCreate = SpiceByteWriter()
            .writeInt32(0) // surface_id
            .writeInt32(7) // stream id
            .writeInt32(1) // flags (top_down)
            .writeInt32(SpiceConstants.VIDEO_CODEC_TYPE_MJPEG)
            .writeInt64(0L) // stamp
            .writeInt32(2) // stream_width
            .writeInt32(2) // stream_height
            .writeInt32(2) // src_width
            .writeInt32(2) // src_height
            .writeRect(SpiceRect(top = 6, left = 0, bottom = 8, right = 2))
            .writeUInt8(SpiceConstants.CLIP_TYPE_NONE)
            .toByteArray()
        canvas.handleStreamCreate(streamCreate)
        val streamData = SpiceByteWriter()
            .writeInt32(7)
            .writeInt32(100)
            .writeInt32(4)
            .writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte()))
            .toByteArray()
        assertTrue(canvas.handleStreamData(streamData))
        assertEquals(0xFF778899.toInt(), p.pixels[6 * 8 + 0])
        assertEquals(0xFF778899.toInt(), p.pixels[7 * 8 + 1])

        // 8. SURFACE_DESTROY
        canvas.handleSurfaceDestroy(SpiceByteWriter(4).writeInt32(0).toByteArray())
        assertNull(canvas.primarySurface())
    }

    @Test
    fun endToEndTcpLoopback_spiceDisplayClientWithoutNativeSoRendersFramesAndSendsInputs() =
        runBlocking {
            val server = MockSpiceV2Server(expectedPassword = "spice-tcp-pass", useTls = false)
            server.start()
            try {
                val unavailableBridge = unavailableNativeBridge()
                val client = SpiceDisplayClient(
                    nativeBridge = unavailableBridge,
                    ioDispatcher = Dispatchers.IO,
                    pureClientFactory = {
                        PureKotlinSpiceClient(
                            ioDispatcher = Dispatchers.IO,
                            jpegDecoder = SpiceJpegDecoder { _, w, h -> IntArray(w * h) { 0xFF112233.toInt() } }
                        )
                    }
                )

                val connectedLatch = CountDownLatch(1)
                val frameLatch = CountDownLatch(1)
                val clipboardLatch = CountDownLatch(1)
                val desktopNameRef = AtomicReference<String>()
                val latestFrame = AtomicReference<ViewerFrameBuffer>()
                val receivedClipboard = AtomicReference<String>()

                val result = client.connect(
                    config = RemoteDisplayConfig(
                        host = "127.0.0.1",
                        port = server.port,
                        protocol = ViewerProtocol.SPICE,
                        effectiveUri = "spice://127.0.0.1:${server.port}",
                        password = "spice-tcp-pass".toCharArray(),
                        connectionTimeoutSec = 5,
                        useTls = false
                    ),
                    callbacks = object : RemoteDisplayCallbacks {
                        override fun onConnected(width: Int, height: Int, desktopName: String) {
                            desktopNameRef.set(desktopName)
                            connectedLatch.countDown()
                        }

                        override fun onFramebufferUpdate(frameBuffer: ViewerFrameBuffer) {
                            latestFrame.set(frameBuffer)
                            if (frameBuffer.width == 16 && frameBuffer.height == 16 &&
                                frameBuffer.pixels[0] == 0xFF0000FF.toInt() &&
                                frameBuffer.pixels[2 * 16 + 2] == 0xFFFF0000.toInt()
                            ) {
                                frameLatch.countDown()
                            }
                        }

                        override fun onDesktopSizeChanged(width: Int, height: Int) {}
                        override fun onRemoteClipboard(text: String) {
                            receivedClipboard.set(text)
                            clipboardLatch.countDown()
                        }

                        override fun onDisconnected(error: TesshError?) {}
                        override fun onError(error: TesshError) {}
                    }
                )

                assertTrue("Expected SPICE connect success, got $result", result is TesshResult.Success)
                assertTrue(connectedLatch.await(5, TimeUnit.SECONDS))
                assertEquals("Proxmox-VM-101", desktopNameRef.get())

                assertTrue("Expected framebuffer update from Display channel", frameLatch.await(5, TimeUnit.SECONDS))
                val fb = latestFrame.get()!!
                assertEquals(16, fb.width)
                assertEquals(16, fb.height)
                assertEquals(0xFF0000FF.toInt(), fb.pixels[0]) // DRAW_FILL blue
                assertEquals(0xFFFF0000.toInt(), fb.pixels[2 * 16 + 2]) // DRAW_COPY red bitmap

                // Verify ACK_SYNC, PONG, and ACK were sent by client
                assertTrue("Expected Main PONG", server.mainPongLatch.await(5, TimeUnit.SECONDS))
                assertTrue("Expected Display ACK", server.displayAckLatch.await(5, TimeUnit.SECONDS))
                assertTrue("Expected vdagent remote clipboard", clipboardLatch.await(5, TimeUnit.SECONDS))
                assertEquals("hello-from-guest", receivedClipboard.get())

                // Send keyboard (normal + extended) and mouse events (move + left click + release + scroll)
                client.sendKeyEvent(RemoteKeyCode.ENTER, 0xFF0D, 0x1C, pressed = true)
                client.sendKeyEvent(RemoteKeyCode.ENTER, 0xFF0D, 0x1C, pressed = false)
                client.sendXtScancode(0xE048, pressed = true)
                client.sendPointerEvent(10, 12, RfbConstants.BUTTON_LEFT)
                client.sendPointerEvent(10, 12, 0)

                assertTrue("Expected Inputs messages on server", server.inputsReceivedLatch.await(5, TimeUnit.SECONDS))
                assertTrue(server.receivedKeyDowns.contains(0x0000001C))
                assertTrue(server.receivedKeyUps.contains(0x0000009C))
                assertTrue(server.receivedKeyDowns.contains(0x000048E0))
                assertTrue(server.receivedMousePositions.any { it == (10 to 12) })
                assertTrue(server.receivedMousePresses.contains(SpiceConstants.MOUSE_BUTTON_LEFT))
                assertTrue(server.receivedMouseReleases.contains(SpiceConstants.MOUSE_BUTTON_LEFT))

                // Verify pause + requestFullUpdate emits snapshot cleanly
                val prevSeq = latestFrame.get()!!.sequence
                client.setPaused(true)
                client.setPaused(false)
                client.requestFullUpdate()
                assertTrue(latestFrame.get()!!.sequence > prevSeq)

                client.close()
            } finally {
                server.stop()
            }
        }

    @Test
    fun endToEndTcpLoopback_permissionDeniedMapsToAuthenticationFailed() = runBlocking {
        val server = MockSpiceV2Server(expectedPassword = "correct-pass", useTls = false)
        server.start()
        try {
            val client = PureKotlinSpiceClient(ioDispatcher = Dispatchers.IO)
            val result = client.connect(
                config = RemoteDisplayConfig(
                    host = "127.0.0.1",
                    port = server.port,
                    protocol = ViewerProtocol.SPICE,
                    effectiveUri = "spice://127.0.0.1:${server.port}",
                    password = "wrong-pass".toCharArray(),
                    connectionTimeoutSec = 5,
                    useTls = false
                ),
                callbacks = noopCallbacks()
            )
            assertTrue(result is TesshResult.Failure)
            assertEquals(TesshError.AuthenticationFailed, result.errorOrNull())
            client.close()
        } finally {
            server.stop()
        }
    }

    @Test
    fun endToEndTlsLoopback_spicePlusTlsSelfSignedCertConnectsRendersAndSendsInputs() = runBlocking {
        val server = MockSpiceV2Server(expectedPassword = "tls-secret", useTls = true)
        server.start()
        try {
            val client = PureKotlinSpiceClient(ioDispatcher = Dispatchers.IO)
            val frameLatch = CountDownLatch(1)
            val latestFrame = AtomicReference<ViewerFrameBuffer>()

            val result = client.connect(
                config = RemoteDisplayConfig(
                    host = "127.0.0.1",
                    port = server.port,
                    protocol = ViewerProtocol.SPICE,
                    effectiveUri = "spice+tls://127.0.0.1:${server.port}",
                    password = "tls-secret".toCharArray(),
                    connectionTimeoutSec = 5,
                    useTls = true
                ),
                callbacks = object : RemoteDisplayCallbacks {
                    override fun onConnected(width: Int, height: Int, desktopName: String) {}
                    override fun onFramebufferUpdate(frameBuffer: ViewerFrameBuffer) {
                        latestFrame.set(frameBuffer)
                        if (frameBuffer.width == 16 && frameBuffer.pixels[0] == 0xFF0000FF.toInt()) {
                            frameLatch.countDown()
                        }
                    }
                    override fun onDesktopSizeChanged(width: Int, height: Int) {}
                    override fun onRemoteClipboard(text: String) {}
                    override fun onDisconnected(error: TesshError?) {}
                    override fun onError(error: TesshError) {}
                }
            )

            assertTrue("Expected SPICE+TLS connect success, got $result", result is TesshResult.Success)
            assertTrue("Expected framebuffer update over TLS", frameLatch.await(5, TimeUnit.SECONDS))
            assertEquals(0xFF0000FF.toInt(), latestFrame.get()!!.pixels[0])

            client.sendXtScancode(0x1E, pressed = true)
            client.sendXtScancode(0x1E, pressed = false)
            client.sendXtScancode(0xE053, pressed = true)
            client.sendPointerEvent(5, 7, RfbConstants.BUTTON_LEFT)
            client.sendPointerEvent(5, 7, 0)

            assertTrue("Expected Inputs over TLS", server.inputsReceivedLatch.await(5, TimeUnit.SECONDS))
            assertTrue(server.receivedKeyDowns.contains(0x0000001E))
            assertTrue(server.receivedKeyUps.contains(0x0000009E))
            assertTrue(server.receivedKeyDowns.contains(0x000053E0))

            client.close()
        } finally {
            server.stop()
        }
    }

    @Test
    fun canvas_reusesRingBufferAndTracksExactDirtyBounds() {
        val canvas = SpiceCanvas()
        val createPayload = SpiceByteWriter(20)
            .writeInt32(0)
            .writeInt32(64)
            .writeInt32(32)
            .writeInt32(SpiceConstants.SURFACE_FMT_32_XRGB)
            .writeInt32(SpiceConstants.SURFACE_FLAGS_PRIMARY)
            .toByteArray()
        assertNotNull(canvas.handleSurfaceCreate(createPayload))

        val snap1 = canvas.snapshotPrimary()!!
        assertEquals(0, snap1.dirtyLeft)
        assertEquals(0, snap1.dirtyTop)
        assertEquals(64, snap1.dirtyRight)
        assertEquals(32, snap1.dirtyBottom)

        // Small fill at (left=10, top=5, right=20, bottom=12)
        val fillPayload = SpiceByteWriter()
            .writeInt32(0)
            .writeRect(SpiceRect(top = 5, left = 10, bottom = 12, right = 20))
            .writeUInt8(SpiceConstants.CLIP_TYPE_NONE)
            .writeUInt8(SpiceConstants.BRUSH_TYPE_SOLID)
            .writeInt32(0x00FF0000)
            .writeUInt16(0)
            .toByteArray()
        assertTrue(canvas.handleDrawFill(fillPayload))

        val snap2 = canvas.snapshotPrimary()!!
        assertEquals(10, snap2.dirtyLeft)
        assertEquals(5, snap2.dirtyTop)
        assertEquals(20, snap2.dirtyRight)
        assertEquals(12, snap2.dirtyBottom)
        assertEquals(0xFFFF0000.toInt(), snap2.pixels[5 * 64 + 10])

        // 4th snapshot must reuse the 1st ring buffer array (3-slot ring => zero ongoing heap allocations)
        val snap3 = canvas.snapshotPrimary()!!
        val snap4 = canvas.snapshotPrimary()!!
        assertTrue(snap1.pixels !== snap2.pixels)
        assertTrue(snap2.pixels !== snap3.pixels)
        assertTrue("Expected 3-slot ring buffer reuse", snap1.pixels === snap4.pixels)
    }

    @Test
    fun endToEnd_negotiatesAutoLzAndPacesPointerMotionsWithMotionAckWithoutBlockingClicks() =
        runBlocking {
            val server = MockSpiceV2Server(
                expectedPassword = "perf-pass",
                useTls = false,
                extraBurstDraws = 120
            )
            server.start()
            try {
                val client = PureKotlinSpiceClient(ioDispatcher = Dispatchers.IO)
                val frameEmitCount = AtomicInteger(0)
                val finalPixelLatch = CountDownLatch(1)

                val result = client.connect(
                    config = RemoteDisplayConfig(
                        host = "127.0.0.1",
                        port = server.port,
                        protocol = ViewerProtocol.SPICE,
                        effectiveUri = "spice://127.0.0.1:${server.port}",
                        password = "perf-pass".toCharArray(),
                        connectionTimeoutSec = 5,
                        useTls = false
                    ),
                    callbacks = object : RemoteDisplayCallbacks {
                        override fun onConnected(width: Int, height: Int, desktopName: String) {}
                        override fun onFramebufferUpdate(frameBuffer: ViewerFrameBuffer) {
                            frameEmitCount.incrementAndGet()
                            if (frameBuffer.width == 16 && frameBuffer.pixels[15 * 16 + 15] == 0xFF00FF00.toInt()) {
                                finalPixelLatch.countDown()
                            }
                        }
                        override fun onDesktopSizeChanged(width: Int, height: Int) {}
                        override fun onRemoteClipboard(text: String) {}
                        override fun onDisconnected(error: TesshError?) {}
                        override fun onError(error: TesshError) {}
                    }
                )

                assertTrue("Expected connect success, got $result", result is TesshResult.Success)
                assertTrue("Expected final burst pixel", finalPixelLatch.await(5, TimeUnit.SECONDS))
                assertTrue("Expected preferred compression message", server.prefCompressionLatch.await(5, TimeUnit.SECONDS))
                assertEquals(SpiceConstants.IMAGE_COMPRESSION_LZ, server.receivedPreferredCompression.get())
                // 120+ burst draws should be coalesced into far fewer UI frame emissions
                assertTrue(
                    "Expected burst coalescing (< 60 emissions for 120+ draws), got ${frameEmitCount.get()}",
                    frameEmitCount.get() < 60
                )

                // Send 20 rapid pure moves followed by an immediate left-click at (14, 15)
                for (i in 0 until 20) {
                    client.sendPointerEvent(i % 16, (i * 2) % 16, 0)
                }
                client.sendPointerEvent(14, 15, RfbConstants.BUTTON_LEFT)
                client.sendPointerEvent(14, 15, 0)

                assertTrue("Expected click press & release", server.clickPairLatch.await(5, TimeUnit.SECONDS))
                assertTrue(server.receivedMousePositions.any { it == (14 to 15) })
                assertTrue(server.receivedMousePresses.contains(SpiceConstants.MOUSE_BUTTON_LEFT))
                assertTrue(server.receivedMouseReleases.contains(SpiceConstants.MOUSE_BUTTON_LEFT))

                client.close()
            } finally {
                server.stop()
            }
        }

    /**
     * Real loopback SPICE v2 (`REDQ`) mock server supporting both TCP (`ServerSocket`) and
     * TLS (`SSLServerSocket` with a self-signed X.509 certificate generated via BouncyCastle).
     */
    private class MockSpiceV2Server(
        private val expectedPassword: String,
        private val useTls: Boolean,
        private val extraBurstDraws: Int = 0
    ) {
        private val rsaKeyPair = generateRsa1024KeyPair()
        private val serverSocket: ServerSocket = if (useTls) {
            createSelfSignedSslServerSocket()
        } else {
            ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        }
        val port: Int get() = serverSocket.localPort

        @Volatile
        private var running = false
        private var acceptThread: Thread? = null
        private val clientSockets = CopyOnWriteArrayList<Socket>()

        val mainPongLatch = CountDownLatch(1)
        val displayAckLatch = CountDownLatch(1)
        val inputsReceivedLatch = CountDownLatch(5) // 3 key events + press + release
        val prefCompressionLatch = CountDownLatch(1)
        val clickPairLatch = CountDownLatch(2)
        val receivedPreferredCompression = AtomicInteger(-1)

        val receivedKeyDowns = CopyOnWriteArrayList<Int>()
        val receivedKeyUps = CopyOnWriteArrayList<Int>()
        val receivedMousePositions = CopyOnWriteArrayList<Pair<Int, Int>>()
        val receivedMousePresses = CopyOnWriteArrayList<Int>()
        val receivedMouseReleases = CopyOnWriteArrayList<Int>()
        private val displayMsgCounter = AtomicInteger(0)

        fun start() {
            running = true
            acceptThread = thread(isDaemon = true, name = "mock-spice-accept") {
                while (running) {
                    val sock = try {
                        serverSocket.accept()
                    } catch (_: Exception) {
                        break
                    }
                    clientSockets.add(sock)
                    thread(isDaemon = true, name = "mock-spice-conn") {
                        handleConnection(sock)
                    }
                }
            }
        }

        fun stop() {
            running = false
            runCatching { serverSocket.close() }
            for (s in clientSockets) runCatching { s.close() }
            acceptThread?.join(1000)
        }

        private fun handleConnection(sock: Socket) {
            try {
                val input = sock.getInputStream()
                val output = sock.getOutputStream()

                // 1. Read client SpiceLinkHeader + SpiceLinkMess
                val linkHdr = SpiceWireCodec.readLinkHeader(input)
                val linkBody = SpiceWireCodec.readFully(input, linkHdr.size)
                val r = SpiceByteReader(linkBody)
                r.readInt32() // connection_id
                val channelType = r.readUInt8()
                r.readUInt8() // channel_id

                // 2. Send SpiceLinkReply advertising AUTH_SELECTION + AUTH_SPICE + MINI_HEADER
                val commonCaps = SpiceConstants.capMask(
                    SpiceConstants.COMMON_CAP_PROTOCOL_AUTH_SELECTION,
                    SpiceConstants.COMMON_CAP_AUTH_SPICE,
                    SpiceConstants.COMMON_CAP_MINI_HEADER
                )
                val channelCaps = if (channelType == SpiceConstants.CHANNEL_DISPLAY) {
                    SpiceConstants.capMask(SpiceConstants.DISPLAY_CAP_PREF_COMPRESSION)
                } else {
                    IntArray(0)
                }
                val replyBody = SpiceByteWriter()
                    .writeInt32(SpiceConstants.LINK_ERR_OK)
                    .writeBytes(rsaKeyPair.public.encoded)
                    .writeInt32(commonCaps.size)
                    .writeInt32(channelCaps.size)
                    .writeInt32(4 + SpiceConstants.TICKET_PUBKEY_BYTES + 12)
                for (c in commonCaps) replyBody.writeInt32(c)
                for (c in channelCaps) replyBody.writeInt32(c)
                val replyBytes = replyBody.toByteArray()

                val fullReply = SpiceByteWriter()
                    .writeAscii(SpiceConstants.MAGIC)
                    .writeInt32(SpiceConstants.MAJOR_VERSION)
                    .writeInt32(SpiceConstants.MINOR_VERSION)
                    .writeInt32(replyBytes.size)
                    .writeBytes(replyBytes)
                    .toByteArray()
                output.write(fullReply)
                output.flush()

                // 3. Read auth mechanism (u32 = 1) + 128-byte RSA-OAEP encrypted ticket
                val mechanism = SpiceWireCodec.readUInt32Le(input)
                assertEquals(SpiceConstants.COMMON_CAP_AUTH_SPICE, mechanism)
                val encryptedTicket = SpiceWireCodec.readFully(input, SpiceConstants.TICKET_ENCRYPTED_BYTES)
                val decrypted = decryptRsaOaep(rsaKeyPair, encryptedTicket)
                val suppliedPassword = String(decrypted, StandardCharsets.UTF_8).trimEnd('\u0000')
                if (suppliedPassword != expectedPassword) {
                    SpiceWireCodec.writeUInt32Le(output, SpiceConstants.LINK_ERR_PERMISSION_DENIED)
                    return
                }
                SpiceWireCodec.writeUInt32Le(output, SpiceConstants.LINK_ERR_OK)

                when (channelType) {
                    SpiceConstants.CHANNEL_MAIN -> handleMainChannel(input, output)
                    SpiceConstants.CHANNEL_DISPLAY -> handleDisplayChannel(input, output)
                    SpiceConstants.CHANNEL_INPUTS -> handleInputsChannel(input, output)
                }
            } catch (_: Exception) {
                // Socket closed during test teardown
            } finally {
                runCatching { sock.close() }
            }
        }

        private fun handleMainChannel(input: java.io.InputStream, output: java.io.OutputStream) {
            // Send SET_ACK (gen=1, window=20)
            SpiceWireCodec.writeMessage(
                output, true, 0, SpiceConstants.MSG_SET_ACK,
                SpiceByteWriter(8).writeInt32(1).writeInt32(20).toByteArray()
            )
            // Send PING (id=77, timestamp=123456)
            SpiceWireCodec.writeMessage(
                output, true, 0, SpiceConstants.MSG_PING,
                SpiceByteWriter(12).writeInt32(77).writeInt64(123456L).toByteArray()
            )
            // Send MAIN_NAME ("Proxmox-VM-101\0")
            val nameBytes = "Proxmox-VM-101\u0000".toByteArray(StandardCharsets.UTF_8)
            SpiceWireCodec.writeMessage(
                output, true, 0, SpiceConstants.MSG_MAIN_NAME,
                SpiceByteWriter(4 + nameBytes.size).writeInt32(nameBytes.size).writeBytes(nameBytes).toByteArray()
            )
            // Send MAIN_INIT (session_id=0x12345, display_hint=1, supported=SERVER|CLIENT, current=SERVER, agent=1)
            val initPayload = SpiceByteWriter(32)
                .writeInt32(0x12345)
                .writeInt32(1)
                .writeInt32(SpiceConstants.MOUSE_MODE_SERVER or SpiceConstants.MOUSE_MODE_CLIENT)
                .writeInt32(SpiceConstants.MOUSE_MODE_SERVER)
                .writeInt32(1) // agent_connected
                .writeInt32(10)
                .writeInt32(0)
                .writeInt32(0)
                .toByteArray()
            SpiceWireCodec.writeMessage(output, true, 0, SpiceConstants.MSG_MAIN_INIT, initPayload)

            while (running) {
                val msg = SpiceWireCodec.readMessage(input, useMiniHeader = true)
                when (msg.type) {
                    SpiceConstants.MSGC_PONG -> {
                        val r = SpiceByteReader(msg.payload)
                        if (r.readInt32() == 77 && r.readInt64() == 123456L) {
                            mainPongLatch.countDown()
                        }
                    }
                    SpiceConstants.MSGC_MAIN_MOUSE_MODE_REQUEST -> {
                        val mode = SpiceByteReader(msg.payload).readUInt16()
                        val modeResp = SpiceByteWriter(4)
                            .writeUInt16(SpiceConstants.MOUSE_MODE_SERVER or SpiceConstants.MOUSE_MODE_CLIENT)
                            .writeUInt16(mode)
                            .toByteArray()
                        SpiceWireCodec.writeMessage(output, true, 0, SpiceConstants.MSG_MAIN_MOUSE_MODE, modeResp)
                    }
                    SpiceConstants.MSGC_MAIN_ATTACH_CHANNELS -> {
                        val listPayload = SpiceByteWriter(8)
                            .writeInt32(2)
                            .writeUInt8(SpiceConstants.CHANNEL_DISPLAY).writeUInt8(0)
                            .writeUInt8(SpiceConstants.CHANNEL_INPUTS).writeUInt8(0)
                            .toByteArray()
                        SpiceWireCodec.writeMessage(output, true, 0, SpiceConstants.MSG_MAIN_CHANNELS_LIST, listPayload)

                        // Also send a vdagent clipboard UTF-8 payload
                        val clipText = "hello-from-guest".toByteArray(StandardCharsets.UTF_8)
                        val vdData = SpiceByteWriter(4 + clipText.size)
                            .writeInt32(SpiceConstants.VD_AGENT_CLIPBOARD_UTF8_TEXT)
                            .writeBytes(clipText)
                            .toByteArray()
                        val vdMsg = SpiceByteWriter(20 + vdData.size)
                            .writeInt32(SpiceConstants.VD_AGENT_PROTOCOL)
                            .writeInt32(SpiceConstants.VD_AGENT_CLIPBOARD)
                            .writeInt64(0L)
                            .writeInt32(vdData.size)
                            .writeBytes(vdData)
                            .toByteArray()
                        SpiceWireCodec.writeMessage(output, true, 0, SpiceConstants.MSG_MAIN_AGENT_DATA, vdMsg)
                    }
                }
            }
        }

        private fun handleDisplayChannel(input: java.io.InputStream, output: java.io.OutputStream) {
            // Read DISPLAY_INIT (14 bytes) and optional PREFERRED_COMPRESSION
            val initMsg = SpiceWireCodec.readMessage(input, useMiniHeader = true)
            assertEquals(SpiceConstants.MSGC_DISPLAY_INIT, initMsg.type)
            assertEquals(14, initMsg.payload.size)

            // Send SET_ACK with small window = 2 so client sends ACK right after SURFACE_CREATE + DRAW_FILL
            SpiceWireCodec.writeMessage(
                output, true, 0, SpiceConstants.MSG_SET_ACK,
                SpiceByteWriter(8).writeInt32(1).writeInt32(2).toByteArray()
            )
            // Send SURFACE_CREATE 16x16 primary
            SpiceWireCodec.writeMessage(
                output, true, 0, SpiceConstants.MSG_DISPLAY_SURFACE_CREATE,
                SpiceByteWriter(20)
                    .writeInt32(0)
                    .writeInt32(16)
                    .writeInt32(16)
                    .writeInt32(SpiceConstants.SURFACE_FMT_32_XRGB)
                    .writeInt32(SpiceConstants.SURFACE_FLAGS_PRIMARY)
                    .toByteArray()
            )
            // Send DRAW_FILL solid blue across full 16x16
            SpiceWireCodec.writeMessage(
                output, true, 0, SpiceConstants.MSG_DISPLAY_DRAW_FILL,
                SpiceByteWriter()
                    .writeInt32(0)
                    .writeRect(SpiceRect(top = 0, left = 0, bottom = 16, right = 16))
                    .writeUInt8(SpiceConstants.CLIP_TYPE_NONE)
                    .writeUInt8(SpiceConstants.BRUSH_TYPE_SOLID)
                    .writeInt32(0x000000FF) // blue
                    .writeUInt16(0)
                    .toByteArray()
            )
            // Send DRAW_COPY red 2x2 BITMAP at (top=2, left=2, bottom=4, right=4)
            SpiceWireCodec.writeMessage(
                output, true, 0, SpiceConstants.MSG_DISPLAY_DRAW_COPY,
                buildDrawCopyBitmapPayload(
                    surfaceId = 0,
                    dest = SpiceRect(top = 2, left = 2, bottom = 4, right = 4),
                    imageId = 100L,
                    imageFlags = 0,
                    bgrColor = byteArrayOf(0x00, 0x00, 0xFF.toByte())
                )
            )
            // Optional burst of DRAW_FILL ops ending with green at (15, 15) to verify coalescing
            for (i in 0 until extraBurstDraws) {
                val color = if (i == extraBurstDraws - 1) 0x0000FF00 else (0x000000FF + i)
                SpiceWireCodec.writeMessage(
                    output, true, 0, SpiceConstants.MSG_DISPLAY_DRAW_FILL,
                    SpiceByteWriter()
                        .writeInt32(0)
                        .writeRect(SpiceRect(top = 14, left = 14, bottom = 16, right = 16))
                        .writeUInt8(SpiceConstants.CLIP_TYPE_NONE)
                        .writeUInt8(SpiceConstants.BRUSH_TYPE_SOLID)
                        .writeInt32(color)
                        .writeUInt16(0)
                        .toByteArray()
                )
            }
            // Send MARK
            SpiceWireCodec.writeMessage(output, true, 0, SpiceConstants.MSG_DISPLAY_MARK, ByteArray(0))

            while (running) {
                val msg = SpiceWireCodec.readMessage(input, useMiniHeader = true)
                displayMsgCounter.incrementAndGet()
                if (msg.type == SpiceConstants.MSGC_ACK) {
                    displayAckLatch.countDown()
                } else if (msg.type == SpiceConstants.MSGC_DISPLAY_PREFERRED_COMPRESSION && msg.payload.isNotEmpty()) {
                    receivedPreferredCompression.set(msg.payload[0].toInt() and 0xFF)
                    prefCompressionLatch.countDown()
                }
            }
        }

        private fun handleInputsChannel(input: java.io.InputStream, output: java.io.OutputStream) {
            SpiceWireCodec.writeMessage(
                output, true, 0, SpiceConstants.MSG_INPUTS_INIT,
                SpiceByteWriter(2).writeUInt16(0).toByteArray()
            )
            var motionCount = 0
            while (running) {
                val msg = SpiceWireCodec.readMessage(input, useMiniHeader = true)
                val r = SpiceByteReader(msg.payload)
                when (msg.type) {
                    SpiceConstants.MSGC_INPUTS_KEY_DOWN -> {
                        receivedKeyDowns.add(r.readInt32())
                        inputsReceivedLatch.countDown()
                    }
                    SpiceConstants.MSGC_INPUTS_KEY_UP -> {
                        receivedKeyUps.add(r.readInt32())
                        inputsReceivedLatch.countDown()
                    }
                    SpiceConstants.MSGC_INPUTS_MOUSE_POSITION -> {
                        val x = r.readInt32()
                        val y = r.readInt32()
                        receivedMousePositions.add(x to y)
                        motionCount++
                        if (motionCount % 4 == 0) {
                            SpiceWireCodec.writeMessage(
                                output, true, 0, SpiceConstants.MSG_INPUTS_MOUSE_MOTION_ACK, ByteArray(0)
                            )
                        }
                    }
                    SpiceConstants.MSGC_INPUTS_MOUSE_PRESS -> {
                        receivedMousePresses.add(r.readUInt8())
                        inputsReceivedLatch.countDown()
                        clickPairLatch.countDown()
                    }
                    SpiceConstants.MSGC_INPUTS_MOUSE_RELEASE -> {
                        receivedMouseReleases.add(r.readUInt8())
                        inputsReceivedLatch.countDown()
                        clickPairLatch.countDown()
                    }
                }
            }
        }
    }

    private class BitWriterMsb {
        private val words = ArrayList<Int>()
        private var currentWord = 0
        private var bitsFilled = 0

        fun writeBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                val bit = (value ushr i) and 1
                currentWord = (currentWord shl 1) or bit
                bitsFilled++
                if (bitsFilled == 32) {
                    words.add(currentWord)
                    currentWord = 0
                    bitsFilled = 0
                }
            }
        }

        fun writeGolomb(n: Int, l: Int) {
            val q = n ushr l
            val r = n and ((1 shl l) - 1)
            for (i in 0 until q) writeBits(0, 1)
            writeBits(1, 1)
            if (l > 0) writeBits(r, l)
        }

        fun toLittleEndianWords(): ByteArray {
            if (bitsFilled > 0) {
                words.add(currentWord shl (32 - bitsFilled))
                currentWord = 0
                bitsFilled = 0
            }
            // Add one trailing zero word for lookahead
            words.add(0)
            val w = SpiceByteWriter(words.size * 4)
            for (word in words) w.writeInt32(word)
            return w.toByteArray()
        }
    }

    companion object {
        private fun generateRsa1024KeyPair(): KeyPair {
            val gen = KeyPairGenerator.getInstance("RSA")
            gen.initialize(1024, SecureRandom())
            return gen.generateKeyPair()
        }

        private fun decryptRsaOaep(keyPair: KeyPair, cipherBytes: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                keyPair.private,
                OAEPParameterSpec("SHA-1", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)
            )
            return cipher.doFinal(cipherBytes)
        }

        private fun createSelfSignedSslServerSocket(): SSLServerSocket {
            val keyPairGen = KeyPairGenerator.getInstance("RSA")
            keyPairGen.initialize(2048, SecureRandom())
            val certKeyPair = keyPairGen.generateKeyPair()

            val now = System.currentTimeMillis()
            val subject = X500Name("CN=pve-test-hypervisor")
            val builder = JcaX509v3CertificateBuilder(
                subject,
                BigInteger.valueOf(now),
                Date(now - 60_000L),
                Date(now + 86_400_000L),
                subject,
                certKeyPair.public
            )
            val signer = JcaContentSignerBuilder("SHA256WithRSA").build(certKeyPair.private)
            val cert = JcaX509CertificateConverter().getCertificate(builder.build(signer))

            val keyStore = KeyStore.getInstance(KeyStore.getDefaultType())
            val ksPassword = "changeit".toCharArray()
            keyStore.load(null, ksPassword)
            keyStore.setKeyEntry("spice-server", certKeyPair.private, ksPassword, arrayOf(cert))

            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            kmf.init(keyStore, ksPassword)
            val sslContext = SSLContext.getInstance("TLS")
            sslContext.init(kmf.keyManagers, null, SecureRandom())
            return sslContext.serverSocketFactory.createServerSocket(
                0,
                16,
                InetAddress.getByName("127.0.0.1")
            ) as SSLServerSocket
        }

        private fun buildDrawCopyBitmapPayload(
            surfaceId: Int,
            dest: SpiceRect,
            imageId: Long,
            imageFlags: Int,
            bgrColor: ByteArray
        ): ByteArray {
            val w = dest.width
            val h = dest.height
            // Header before image descriptor:
            // DisplayBase (21 bytes: surface_id=4, box=16, clip_type=1)
            // + src_bitmap_offset (4) + src_area (16) + rop (2) + scale_mode (1) + mask (13) = 57 bytes
            val imageOffset = 57
            val writer = SpiceByteWriter()
                .writeInt32(surfaceId)
                .writeRect(dest)
                .writeUInt8(SpiceConstants.CLIP_TYPE_NONE)
                .writeInt32(imageOffset)
                .writeRect(SpiceRect(top = 0, left = 0, bottom = h, right = w))
                .writeUInt16(0) // rop
                .writeUInt8(0) // scale_mode
                .writeUInt8(0).writePoint(SpicePoint(0, 0)).writeInt32(0) // mask (13 bytes)
            assertEquals(imageOffset, writer.size)

            // SpiceImageDescriptor (18 bytes)
            writer.writeInt64(imageId)
                .writeUInt8(SpiceConstants.IMAGE_TYPE_BITMAP)
                .writeUInt8(imageFlags)
                .writeInt32(w)
                .writeInt32(h)
            // SpiceBitmap header (18 bytes) + inline pixel data (32bpp BGRX)
            writer.writeUInt8(SpiceConstants.BITMAP_FMT_32BIT)
                .writeUInt8(SpiceConstants.BITMAP_FLAGS_TOP_DOWN)
                .writeInt32(w)
                .writeInt32(h)
                .writeInt32(w * 4) // stride
                .writeInt32(0) // palette offset = 0
            for (i in 0 until w * h) {
                writer.writeBytes(bgrColor).writeUInt8(0xFF)
            }
            return writer.toByteArray()
        }

        private fun buildDrawCopyFromCachePayload(
            surfaceId: Int,
            dest: SpiceRect,
            imageId: Long
        ): ByteArray {
            val imageOffset = 57
            return SpiceByteWriter()
                .writeInt32(surfaceId)
                .writeRect(dest)
                .writeUInt8(SpiceConstants.CLIP_TYPE_NONE)
                .writeInt32(imageOffset)
                .writeRect(SpiceRect(top = 0, left = 0, bottom = dest.height, right = dest.width))
                .writeUInt16(0)
                .writeUInt8(0)
                .writeUInt8(0).writePoint(SpicePoint(0, 0)).writeInt32(0)
                .writeInt64(imageId)
                .writeUInt8(SpiceConstants.IMAGE_TYPE_FROM_CACHE)
                .writeUInt8(0)
                .writeInt32(dest.width)
                .writeInt32(dest.height)
                .toByteArray()
        }

        private fun ByteArrayOutputStream.writeBeInt32(v: Int) {
            write((v ushr 24) and 0xFF)
            write((v ushr 16) and 0xFF)
            write((v ushr 8) and 0xFF)
            write(v and 0xFF)
        }

        private fun unavailableNativeBridge(): SpiceNativeBridge = object : SpiceNativeBridge {
            override val isNativeLibraryLoaded = false
            override val loadErrorMessage = "libspice-client-glib-2.0.so not found"
            override fun createSession(
                host: String,
                port: Int,
                password: CharArray?,
                timeoutSec: Int,
                callback: SpiceNativeCallback
            ) = 0L
            override fun connect(nativeHandle: Long) = JniSpiceNativeBridge.ERR_NATIVE_UNAVAILABLE
            override fun setDisplayPaused(nativeHandle: Long, paused: Boolean) {}
            override fun requestDisplayUpdate(nativeHandle: Long) {}
            override fun sendPointerPosition(nativeHandle: Long, x: Int, y: Int, buttonMask: Int) {}
            override fun sendKeyScancode(nativeHandle: Long, xtScancode: Int, pressed: Boolean) {}
            override fun sendVdagentClipboard(nativeHandle: Long, text: String) {}
            override fun disconnect(nativeHandle: Long) {}
            override fun destroySession(nativeHandle: Long) {}
        }

        private fun noopCallbacks(): RemoteDisplayCallbacks = object : RemoteDisplayCallbacks {
            override fun onConnected(width: Int, height: Int, desktopName: String) {}
            override fun onFramebufferUpdate(frameBuffer: ViewerFrameBuffer) {}
            override fun onDesktopSizeChanged(width: Int, height: Int) {}
            override fun onRemoteClipboard(text: String) {}
            override fun onDisconnected(error: TesshError?) {}
            override fun onError(error: TesshError) {}
        }
    }
}
