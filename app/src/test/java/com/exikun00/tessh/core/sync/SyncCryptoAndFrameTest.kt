package com.exikun00.tessh.core.sync

import com.exikun00.tessh.core.sync.crypto.SyncCrypto
import com.exikun00.tessh.core.sync.crypto.SyncEphemeralKeyPair
import com.exikun00.tessh.core.sync.protocol.SyncFrameCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException

class SyncCryptoAndFrameTest {

    @Test
    fun `X25519 handshake derives identical SAS and bidirectional AES-GCM channels`() {
        val kpA = SyncEphemeralKeyPair.generate()
        val kpB = SyncEphemeralKeyPair.generate()
        val nonceA = SyncCrypto.generateNonce()
        val nonceB = SyncCrypto.generateNonce()

        val sharedA = kpA.computeSharedSecret(kpB.publicKeyBytes)
        val sharedB = kpB.computeSharedSecret(kpA.publicKeyBytes)
        assertArrayEquals(sharedA, sharedB)

        val matA = SyncCrypto.deriveHandshakeMaterial(
            sharedSecret = sharedA,
            initiatorDeviceId = "dev-a",
            responderDeviceId = "dev-b",
            initiatorPublicKey = kpA.publicKeyBytes,
            responderPublicKey = kpB.publicKeyBytes,
            initiatorNonce = nonceA,
            responderNonce = nonceB
        )
        val matB = SyncCrypto.deriveHandshakeMaterial(
            sharedSecret = sharedB,
            initiatorDeviceId = "dev-a",
            responderDeviceId = "dev-b",
            initiatorPublicKey = kpA.publicKeyBytes,
            responderPublicKey = kpB.publicKeyBytes,
            initiatorNonce = nonceA,
            responderNonce = nonceB
        )

        assertEquals(6, matA.sasCode.length)
        assertEquals(matA.sasCode, matB.sasCode)
        assertTrue(SyncCrypto.constantTimeEquals(matA.localVerifyToken(true), matB.expectedPeerVerifyToken(false)))
        assertTrue(SyncCrypto.constantTimeEquals(matB.localVerifyToken(false), matA.expectedPeerVerifyToken(true)))

        val chanA = matA.openChannel(isInitiator = true)
        val chanB = matB.openChannel(isInitiator = false)

        val msg1 = "hola-desde-A".toByteArray(StandardCharsets.UTF_8)
        val ct1 = chanA.encrypt(msg1)
        assertArrayEquals(msg1, chanB.decrypt(ct1))

        val msg2 = "respuesta-desde-B".toByteArray(StandardCharsets.UTF_8)
        val ct2 = chanB.encrypt(msg2)
        assertArrayEquals(msg2, chanA.decrypt(ct2))

        // Replay of ct1 must be rejected by strict monotonic sequence check
        try {
            chanB.decrypt(ct1)
            fail("Expected GeneralSecurityException on replayed frame")
        } catch (_: GeneralSecurityException) {
            // Expected
        }

        // Tampered ciphertext must fail GCM authentication
        val ct3 = chanA.encrypt("secret-payload".toByteArray(StandardCharsets.UTF_8))
        ct3[ct3.lastIndex] = (ct3[ct3.lastIndex].toInt() xor 0xFF).toByte()
        try {
            chanB.decrypt(ct3)
            fail("Expected GeneralSecurityException on tampered frame")
        } catch (_: GeneralSecurityException) {
            // Expected
        }

        chanA.close()
        chanB.close()
        matA.clear()
        matB.clear()
        kpA.clear()
        kpB.clear()
    }

    @Test
    fun `MITM altering public key produces different SAS codes`() {
        val kpA = SyncEphemeralKeyPair.generate()
        val kpB = SyncEphemeralKeyPair.generate()
        val kpMitm = SyncEphemeralKeyPair.generate()
        val nonceA = SyncCrypto.generateNonce()
        val nonceB = SyncCrypto.generateNonce()

        val matA = SyncCrypto.deriveHandshakeMaterial(
            sharedSecret = kpA.computeSharedSecret(kpMitm.publicKeyBytes),
            initiatorDeviceId = "dev-a",
            responderDeviceId = "dev-b",
            initiatorPublicKey = kpA.publicKeyBytes,
            responderPublicKey = kpMitm.publicKeyBytes,
            initiatorNonce = nonceA,
            responderNonce = nonceB
        )
        val matB = SyncCrypto.deriveHandshakeMaterial(
            sharedSecret = kpB.computeSharedSecret(kpMitm.publicKeyBytes),
            initiatorDeviceId = "dev-a",
            responderDeviceId = "dev-b",
            initiatorPublicKey = kpMitm.publicKeyBytes,
            responderPublicKey = kpB.publicKeyBytes,
            initiatorNonce = nonceA,
            responderNonce = nonceB
        )

        assertNotEquals(matA.sasCode, matB.sasCode)
    }

    @Test
    fun `SyncFrameCodec round-trips large payloads and rejects invalid frames`() {
        val largePayload = ByteArray(128 * 1024) { (it % 251).toByte() }
        val baos = ByteArrayOutputStream()
        SyncFrameCodec.writeFrame(baos, SyncFrameCodec.FRAME_ENCRYPTED, largePayload)

        val decoded = SyncFrameCodec.readFrame(ByteArrayInputStream(baos.toByteArray()))
        assertEquals(SyncFrameCodec.FRAME_ENCRYPTED, decoded.type)
        assertArrayEquals(largePayload, decoded.payload)

        // Unknown frame type rejected
        val invalidStream = ByteArrayInputStream(byteArrayOf(0x7F, 0, 0, 0, 1, 0x01))
        try {
            SyncFrameCodec.readFrame(invalidStream)
            fail("Expected IOException for unknown frame type")
        } catch (_: IOException) {
            // Expected
        }
    }
}
