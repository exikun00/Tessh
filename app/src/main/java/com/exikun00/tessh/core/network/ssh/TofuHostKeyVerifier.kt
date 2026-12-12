package com.exikun00.tessh.core.network.ssh

import com.exikun00.tessh.domain.model.KnownHost
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.repository.KnownHostRepository
import kotlinx.coroutines.runBlocking
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.common.KeyType
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import org.bouncycastle.util.encoders.Base64
import java.security.MessageDigest
import java.security.PublicKey

/**
 * Trust-On-First-Use (TOFU) [HostKeyVerifier] backed by [KnownHostRepository].
 *
 * When [strictHostKeyVerification] is enabled:
 * - First connection to `host:port`: persists SHA-256 fingerprint and allows connection.
 * - Subsequent connection with matching fingerprint: allows connection.
 * - Subsequent connection with mismatched fingerprint:
 *   - If [acceptNewHostKey] is true: updates stored fingerprint and allows connection.
 *   - Otherwise: records [hostKeyChangedError] and aborts handshake by returning `false`.
 */
class TofuHostKeyVerifier(
    private val knownHostRepository: KnownHostRepository,
    private val strictHostKeyVerification: Boolean,
    private val acceptNewHostKey: Boolean = false
) : HostKeyVerifier {

    @Volatile
    var hostKeyChangedError: TesshError.HostKeyChanged? = null
        private set

    override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
        if (!strictHostKeyVerification) {
            return true
        }

        val hostAndPort = "$hostname:$port"
        val keyType = KeyType.fromKey(key).toString()
        val actualFingerprint = computeSha256Fingerprint(key)

        return runBlocking {
            val existing = knownHostRepository.getKnownHost(hostAndPort)
            when {
                existing == null -> {
                    knownHostRepository.saveKnownHost(
                        KnownHost(
                            hostAndPort = hostAndPort,
                            keyType = keyType,
                            fingerprintSha256 = actualFingerprint,
                            trustedAt = System.currentTimeMillis()
                        )
                    )
                    true
                }

                existing.fingerprintSha256 == actualFingerprint -> true

                acceptNewHostKey -> {
                    knownHostRepository.saveKnownHost(
                        KnownHost(
                            hostAndPort = hostAndPort,
                            keyType = keyType,
                            fingerprintSha256 = actualFingerprint,
                            trustedAt = System.currentTimeMillis()
                        )
                    )
                    true
                }

                else -> {
                    hostKeyChangedError = TesshError.HostKeyChanged(
                        hostAndPort = hostAndPort,
                        expectedFingerprint = existing.fingerprintSha256,
                        actualFingerprint = actualFingerprint,
                        keyType = keyType
                    )
                    false
                }
            }
        }
    }

    override fun findExistingAlgorithms(hostname: String, port: Int): List<String> {
        if (!strictHostKeyVerification) return emptyList()
        val existing = runBlocking {
            knownHostRepository.getKnownHost("$hostname:$port")
        } ?: return emptyList()
        return if (existing.keyType.isNotBlank()) listOf(existing.keyType) else emptyList()
    }

    companion object {
        /**
         * Computes standard OpenSSH SHA-256 fingerprint (`SHA256:<base64_without_padding>`)
         * over the wire-encoded SSH public key blob.
         */
        fun computeSha256Fingerprint(publicKey: PublicKey): String {
            val buffer = Buffer.PlainBuffer().putPublicKey(publicKey)
            val blob = buffer.compactData
            val digest = MessageDigest.getInstance("SHA-256").digest(blob)
            val encoded = Base64.toBase64String(digest).trimEnd('=')
            return "SHA256:$encoded"
        }
    }
}
