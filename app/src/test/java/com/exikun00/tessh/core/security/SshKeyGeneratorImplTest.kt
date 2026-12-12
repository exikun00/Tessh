package com.exikun00.tessh.core.security

import com.exikun00.tessh.domain.model.SshKeyAlgorithm
import kotlinx.coroutines.test.runTest
import net.schmizz.sshj.SSHClient
import org.bouncycastle.crypto.params.ECPublicKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.params.RSAKeyParameters
import org.bouncycastle.crypto.util.OpenSSHPublicKeyUtil
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.util.encoders.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.Security

class SshKeyGeneratorImplTest {

    private val generator = SshKeyGeneratorImpl()

    @Test
    fun `generateKeyPair Ed25519 produces valid OpenSSH keypair compatible with SSHJ`() = runTest {
        val generated = generator.generateKeyPair("homelab-ed25519", SshKeyAlgorithm.ED25519)
        try {
            assertEquals("homelab-ed25519", generated.record.name)
            assertEquals(SshKeyAlgorithm.ED25519, generated.record.algorithm)

            val parts = generated.record.publicKeyOpenSsh.split(" ")
            assertEquals(3, parts.size)
            assertEquals("ssh-ed25519", parts[0])
            assertEquals("homelab-ed25519", parts[2])

            val rawBlob = Base64.decode(parts[1])
            val parsedPublic = OpenSSHPublicKeyUtil.parsePublicKey(rawBlob)
            assertTrue(parsedPublic is Ed25519PublicKeyParameters)

            assertFingerprintMatches(generated.record.fingerprintSha256, rawBlob)

            val privatePem = String(generated.privateKeyBytes, StandardCharsets.UTF_8)
            assertTrue(privatePem.startsWith("-----BEGIN OPENSSH PRIVATE KEY-----"))
            assertTrue(privatePem.trimEnd().endsWith("-----END OPENSSH PRIVATE KEY-----"))

            // End-to-end verification that SSHJ loads the generated private key without needing a separate public key file
            val sshClient = SSHClient()
            val keyProvider = sshClient.loadKeys(privatePem, null, null)
            assertNotNull(keyProvider.public)
            assertNotNull(keyProvider.private)
        } finally {
            generated.clearPrivateKey()
        }
        assertTrue(generated.privateKeyBytes.all { it == 0.toByte() })
    }

    @Test
    fun `generateKeyPair ECDSA P-256 produces valid OpenSSH keypair compatible with SSHJ`() = runTest {
        val generated = generator.generateKeyPair("homelab-ecdsa", SshKeyAlgorithm.ECDSA)
        try {
            assertEquals(SshKeyAlgorithm.ECDSA, generated.record.algorithm)

            val parts = generated.record.publicKeyOpenSsh.split(" ")
            assertEquals(3, parts.size)
            assertEquals("ecdsa-sha2-nistp256", parts[0])
            assertEquals("homelab-ecdsa", parts[2])

            val rawBlob = Base64.decode(parts[1])
            val parsedPublic = OpenSSHPublicKeyUtil.parsePublicKey(rawBlob)
            assertTrue(parsedPublic is ECPublicKeyParameters)
            assertEquals(256, (parsedPublic as ECPublicKeyParameters).parameters.curve.fieldSize)

            assertFingerprintMatches(generated.record.fingerprintSha256, rawBlob)

            val privatePem = String(generated.privateKeyBytes, StandardCharsets.UTF_8)
            assertTrue(privatePem.startsWith("-----BEGIN OPENSSH PRIVATE KEY-----"))
            assertTrue(privatePem.trimEnd().endsWith("-----END OPENSSH PRIVATE KEY-----"))

            val sshClient = SSHClient()
            val keyProvider = sshClient.loadKeys(privatePem, null, null)
            assertNotNull(keyProvider.public)
            assertNotNull(keyProvider.private)
        } finally {
            generated.clearPrivateKey()
        }
    }

    @Test
    fun `generateKeyPair RSA 4096 produces real 4096-bit OpenSSH keypair compatible with SSHJ`() = runTest {
        val generated = generator.generateKeyPair("prod-rsa", SshKeyAlgorithm.RSA_4096)
        try {
            assertEquals(SshKeyAlgorithm.RSA_4096, generated.record.algorithm)

            val parts = generated.record.publicKeyOpenSsh.split(" ")
            assertEquals(3, parts.size)
            assertEquals("ssh-rsa", parts[0])
            assertEquals("prod-rsa", parts[2])

            val rawBlob = Base64.decode(parts[1])
            val parsedPublic = OpenSSHPublicKeyUtil.parsePublicKey(rawBlob)
            assertTrue(parsedPublic is RSAKeyParameters)
            assertEquals(4096, (parsedPublic as RSAKeyParameters).modulus.bitLength())

            assertFingerprintMatches(generated.record.fingerprintSha256, rawBlob)

            val privatePem = String(generated.privateKeyBytes, StandardCharsets.UTF_8)
            assertTrue(privatePem.startsWith("-----BEGIN RSA PRIVATE KEY-----"))
            assertTrue(privatePem.trimEnd().endsWith("-----END RSA PRIVATE KEY-----"))

            val sshClient = SSHClient()
            val keyProvider = sshClient.loadKeys(privatePem, null, null)
            assertNotNull(keyProvider.public)
            assertNotNull(keyProvider.private)
        } finally {
            generated.clearPrivateKey()
        }
    }

    @Test
    fun `blank or multiline key names are sanitized safely`() = runTest {
        val blank = generator.generateKeyPair("   ", SshKeyAlgorithm.ED25519)
        assertEquals("tessh", blank.record.name)
        assertTrue(blank.record.publicKeyOpenSsh.endsWith(" tessh"))
        blank.clearPrivateKey()

        val multiline = generator.generateKeyPair("edge\nnode\r01", SshKeyAlgorithm.ED25519)
        assertEquals("edge node 01", multiline.record.name)
        assertTrue(!multiline.record.publicKeyOpenSsh.contains('\n'))
        assertTrue(!multiline.record.publicKeyOpenSsh.contains('\r'))
        multiline.clearPrivateKey()
    }

    private fun assertFingerprintMatches(fingerprint: String, rawPublicKeyBlob: ByteArray) {
        assertTrue(
            "Expected SHA256:<43-char-base64-no-padding>, got $fingerprint",
            SHA256_FINGERPRINT_REGEX.matches(fingerprint)
        )
        assertEquals(
            SshKeyGeneratorImpl.computeSha256Fingerprint(rawPublicKeyBlob),
            fingerprint
        )
    }

    companion object {
        private val SHA256_FINGERPRINT_REGEX = Regex("^SHA256:[A-Za-z0-9+/]{43}$")

        @JvmStatic
        @BeforeClass
        fun registerBouncyCastle() {
            Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
            Security.addProvider(BouncyCastleProvider())
        }
    }
}
