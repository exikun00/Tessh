package com.exikun00.tessh.core.sync.crypto

import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import org.bouncycastle.util.encoders.Base64
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class SyncEphemeralKeyPair private constructor(
    private val privateKey: X25519PrivateKeyParameters,
    private val rawPrivateBytes: ByteArray,
    val publicKeyBytes: ByteArray
) {
    fun computeSharedSecret(peerPublicKeyBytes: ByteArray): ByteArray {
        require(peerPublicKeyBytes.size == X25519_KEY_SIZE) {
            "Invalid peer X25519 public key length: ${peerPublicKeyBytes.size}"
        }
        val peerPublic = X25519PublicKeyParameters(peerPublicKeyBytes, 0)
        val shared = ByteArray(X25519_KEY_SIZE)
        privateKey.generateSecret(peerPublic, shared, 0)
        // Reject all-zero low-order point shared secrets
        var nonZero = 0
        for (b in shared) nonZero = nonZero or (b.toInt() and 0xFF)
        if (nonZero == 0) {
            shared.fill(0)
            throw GeneralSecurityException("Rejected weak X25519 shared secret")
        }
        return shared
    }

    fun clear() {
        rawPrivateBytes.fill(0)
    }

    companion object {
        const val X25519_KEY_SIZE = 32

        fun generate(random: SecureRandom = SecureRandom()): SyncEphemeralKeyPair {
            val rawPriv = ByteArray(X25519_KEY_SIZE)
            random.nextBytes(rawPriv)
            val privateKey = X25519PrivateKeyParameters(rawPriv, 0)
            val publicKey = privateKey.generatePublicKey().encoded
            return SyncEphemeralKeyPair(
                privateKey = privateKey,
                rawPrivateBytes = rawPriv,
                publicKeyBytes = publicKey
            )
        }
    }
}

class SyncHandshakeMaterial(
    val initiatorToResponderKey: ByteArray,
    val responderToInitiatorKey: ByteArray,
    val sasCode: String,
    val initiatorVerifyToken: ByteArray,
    val responderVerifyToken: ByteArray,
    val transcriptHash: ByteArray
) {
    fun openChannel(isInitiator: Boolean): SyncSecureChannel = SyncSecureChannel(
        txKey = (if (isInitiator) initiatorToResponderKey else responderToInitiatorKey).copyOf(),
        rxKey = (if (isInitiator) responderToInitiatorKey else initiatorToResponderKey).copyOf(),
        isInitiator = isInitiator,
        transcriptHash = transcriptHash.copyOf()
    )

    fun localVerifyToken(isInitiator: Boolean): ByteArray =
        (if (isInitiator) initiatorVerifyToken else responderVerifyToken).copyOf()

    fun expectedPeerVerifyToken(isInitiator: Boolean): ByteArray =
        (if (isInitiator) responderVerifyToken else initiatorVerifyToken).copyOf()

    fun clear() {
        initiatorToResponderKey.fill(0)
        responderToInitiatorKey.fill(0)
        initiatorVerifyToken.fill(0)
        responderVerifyToken.fill(0)
        transcriptHash.fill(0)
    }
}

class SyncSecureChannel(
    private val txKey: ByteArray,
    private val rxKey: ByteArray,
    private val isInitiator: Boolean,
    private val transcriptHash: ByteArray
) {
    private val txLock = Any()
    private val rxLock = Any()
    private var nextTxSeq: Long = 0L
    private var expectedRxSeq: Long = 0L
    @Volatile
    private var closed: Boolean = false

    fun encrypt(plaintext: ByteArray): ByteArray = synchronized(txLock) {
        check(!closed) { "SyncSecureChannel is closed" }
        val seq = nextTxSeq
        require(seq >= 0L) { "Sequence number overflow" }
        val dirByte: Byte = if (isInitiator) DIR_INITIATOR_TO_RESPONDER else DIR_RESPONDER_TO_INITIATOR
        val nonce = buildNonce(dirByte, seq)
        val aad = buildAad(dirByte, seq)

        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(txKey, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, nonce)
        )
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        nextTxSeq = seq + 1L

        ByteBuffer.allocate(8 + ciphertext.size)
            .putLong(seq)
            .put(ciphertext)
            .array()
    }

    fun decrypt(framePayload: ByteArray): ByteArray = synchronized(rxLock) {
        check(!closed) { "SyncSecureChannel is closed" }
        if (framePayload.size <= 8 + GCM_TAG_BYTES) {
            throw GeneralSecurityException("Encrypted sync frame is truncated")
        }
        val buffer = ByteBuffer.wrap(framePayload)
        val seq = buffer.long
        if (seq != expectedRxSeq) {
            throw GeneralSecurityException(
                "Out-of-order or replayed sync frame: expected=$expectedRxSeq actual=$seq"
            )
        }
        val ciphertext = ByteArray(framePayload.size - 8)
        buffer.get(ciphertext)

        val dirByte: Byte = if (isInitiator) DIR_RESPONDER_TO_INITIATOR else DIR_INITIATOR_TO_RESPONDER
        val nonce = buildNonce(dirByte, seq)
        val aad = buildAad(dirByte, seq)

        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(rxKey, "AES"),
            GCMParameterSpec(GCM_TAG_BITS, nonce)
        )
        cipher.updateAAD(aad)
        val plaintext = cipher.doFinal(ciphertext)
        expectedRxSeq = seq + 1L
        plaintext
    }

    fun close() {
        closed = true
        synchronized(txLock) { txKey.fill(0) }
        synchronized(rxLock) { rxKey.fill(0) }
        transcriptHash.fill(0)
    }

    private fun buildNonce(dirByte: Byte, seq: Long): ByteArray =
        ByteBuffer.allocate(GCM_NONCE_BYTES)
            .put(dirByte)
            .put(0)
            .put(0)
            .put(0)
            .putLong(seq)
            .array()

    private fun buildAad(dirByte: Byte, seq: Long): ByteArray =
        ByteBuffer.allocate(PROTOCOL_AAD_PREFIX.size + 1 + 8 + transcriptHash.size)
            .put(PROTOCOL_AAD_PREFIX)
            .put(dirByte)
            .putLong(seq)
            .put(transcriptHash)
            .array()

    companion object {
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
        private const val GCM_TAG_BYTES = 16
        private const val GCM_NONCE_BYTES = 12
        private const val DIR_INITIATOR_TO_RESPONDER: Byte = 0x01
        private const val DIR_RESPONDER_TO_INITIATOR: Byte = 0x02
        private val PROTOCOL_AAD_PREFIX = "tessh-sync-v1".toByteArray(StandardCharsets.UTF_8)
    }
}

object SyncCrypto {
    const val NONCE_SIZE = 32
    private const val AES_KEY_SIZE = 32
    private const val VERIFY_TOKEN_SIZE = 32
    private const val SAS_BYTES = 4
    private const val PROTOCOL_INFO_PREFIX = "tessh-sync-v1|"
    private val HEX_CHARS = "0123456789abcdef".toCharArray()

    fun generateNonce(random: SecureRandom = SecureRandom()): ByteArray {
        val bytes = ByteArray(NONCE_SIZE)
        random.nextBytes(bytes)
        return bytes
    }

    fun deriveHandshakeMaterial(
        sharedSecret: ByteArray,
        initiatorDeviceId: String,
        responderDeviceId: String,
        initiatorPublicKey: ByteArray,
        responderPublicKey: ByteArray,
        initiatorNonce: ByteArray,
        responderNonce: ByteArray
    ): SyncHandshakeMaterial {
        val transcriptDigest = MessageDigest.getInstance("SHA-256").apply {
            update("tessh-sync-transcript-v1".toByteArray(StandardCharsets.UTF_8))
            updateLengthPrefixed(initiatorDeviceId.toByteArray(StandardCharsets.UTF_8))
            updateLengthPrefixed(responderDeviceId.toByteArray(StandardCharsets.UTF_8))
            updateLengthPrefixed(initiatorPublicKey)
            updateLengthPrefixed(responderPublicKey)
            updateLengthPrefixed(initiatorNonce)
            updateLengthPrefixed(responderNonce)
        }.digest()

        val salt = ByteArray(initiatorNonce.size + responderNonce.size).apply {
            System.arraycopy(initiatorNonce, 0, this, 0, initiatorNonce.size)
            System.arraycopy(responderNonce, 0, this, initiatorNonce.size, responderNonce.size)
        }
        val infoPrefix = PROTOCOL_INFO_PREFIX.toByteArray(StandardCharsets.UTF_8)
        val info = ByteArray(infoPrefix.size + transcriptDigest.size).apply {
            System.arraycopy(infoPrefix, 0, this, 0, infoPrefix.size)
            System.arraycopy(transcriptDigest, 0, this, infoPrefix.size, transcriptDigest.size)
        }

        val totalOutput = AES_KEY_SIZE * 2 + VERIFY_TOKEN_SIZE * 2 + SAS_BYTES
        val okm = ByteArray(totalOutput)
        val hkdf = HKDFBytesGenerator(SHA256Digest())
        hkdf.init(HKDFParameters(sharedSecret, salt, info))
        hkdf.generateBytes(okm, 0, okm.size)

        try {
            var offset = 0
            val i2r = okm.copyOfRange(offset, offset + AES_KEY_SIZE); offset += AES_KEY_SIZE
            val r2i = okm.copyOfRange(offset, offset + AES_KEY_SIZE); offset += AES_KEY_SIZE
            val iToken = okm.copyOfRange(offset, offset + VERIFY_TOKEN_SIZE); offset += VERIFY_TOKEN_SIZE
            val rToken = okm.copyOfRange(offset, offset + VERIFY_TOKEN_SIZE); offset += VERIFY_TOKEN_SIZE
            val sasRaw = ByteBuffer.wrap(okm, offset, SAS_BYTES).int.toLong() and 0xFFFFFFFFL
            val sasNumber = (sasRaw % 1_000_000L).toInt()
            val sasCode = sasNumber.toString().padStart(6, '0')

            return SyncHandshakeMaterial(
                initiatorToResponderKey = i2r,
                responderToInitiatorKey = r2i,
                sasCode = sasCode,
                initiatorVerifyToken = iToken,
                responderVerifyToken = rToken,
                transcriptHash = transcriptDigest
            )
        } finally {
            okm.fill(0)
            salt.fill(0)
        }
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].toInt() xor b[i].toInt())
        }
        return diff == 0
    }

    fun constantTimeEquals(a: String?, b: String?): Boolean {
        if (a == null && b == null) return true
        if (a == null || b == null) return false
        return constantTimeEquals(
            a.toByteArray(StandardCharsets.UTF_8),
            b.toByteArray(StandardCharsets.UTF_8)
        )
    }

    fun sha256Hex(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
        return buildString(digest.size * 2) {
            for (byte in digest) {
                append(HEX_CHARS[(byte.toInt() ushr 4) and 0x0F])
                append(HEX_CHARS[byte.toInt() and 0x0F])
            }
        }
    }

    fun toBase64(bytes: ByteArray): String = Base64.toBase64String(bytes)

    fun fromBase64(encoded: String): ByteArray = Base64.decode(encoded)

    private fun MessageDigest.updateLengthPrefixed(bytes: ByteArray) {
        update(ByteBuffer.allocate(4).putInt(bytes.size).array())
        update(bytes)
    }
}
