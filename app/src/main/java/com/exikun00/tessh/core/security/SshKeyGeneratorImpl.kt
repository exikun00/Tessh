package com.exikun00.tessh.core.security

import com.exikun00.tessh.domain.model.SshKeyAlgorithm
import com.exikun00.tessh.domain.model.SshKeyRecord
import com.exikun00.tessh.domain.security.GeneratedSshKeyPair
import com.exikun00.tessh.domain.security.SshKeyGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bouncycastle.asn1.sec.SECNamedCurves
import org.bouncycastle.asn1.sec.SECObjectIdentifiers
import org.bouncycastle.crypto.AsymmetricCipherKeyPair
import org.bouncycastle.crypto.generators.ECKeyPairGenerator
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.generators.RSAKeyPairGenerator
import org.bouncycastle.crypto.params.AsymmetricKeyParameter
import org.bouncycastle.crypto.params.ECKeyGenerationParameters
import org.bouncycastle.crypto.params.ECNamedDomainParameters
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.RSAKeyGenerationParameters
import org.bouncycastle.crypto.util.OpenSSHPrivateKeyUtil
import org.bouncycastle.crypto.util.OpenSSHPublicKeyUtil
import org.bouncycastle.util.encoders.Base64
import org.bouncycastle.util.io.pem.PemObject
import org.bouncycastle.util.io.pem.PemWriter
import java.io.StringWriter
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SshKeyGeneratorImpl @Inject constructor() : SshKeyGenerator {

    private val secureRandom = SecureRandom()

    override suspend fun generateKeyPair(
        name: String,
        algorithm: SshKeyAlgorithm
    ): GeneratedSshKeyPair = withContext(Dispatchers.Default) {
        val sanitizedName = sanitizeComment(name)
        val keyPair = when (algorithm) {
            SshKeyAlgorithm.ED25519 -> generateEd25519()
            SshKeyAlgorithm.RSA_4096 -> generateRsa(RSA_KEY_SIZE_BITS)
            SshKeyAlgorithm.ECDSA -> generateEcdsaP256()
        }
        encodeGeneratedKeyPair(
            name = sanitizedName,
            algorithm = algorithm,
            keyPair = keyPair
        )
    }

    internal fun generateRsaWithSizeForTesting(
        name: String,
        keySizeBits: Int
    ): GeneratedSshKeyPair {
        val sanitizedName = sanitizeComment(name)
        val keyPair = generateRsa(keySizeBits)
        return encodeGeneratedKeyPair(
            name = sanitizedName,
            algorithm = SshKeyAlgorithm.RSA_4096,
            keyPair = keyPair
        )
    }

    private fun generateEd25519(): AsymmetricCipherKeyPair {
        val generator = Ed25519KeyPairGenerator()
        generator.init(Ed25519KeyGenerationParameters(secureRandom))
        return generator.generateKeyPair()
    }

    private fun generateRsa(keySizeBits: Int): AsymmetricCipherKeyPair {
        val generator = RSAKeyPairGenerator()
        generator.init(
            RSAKeyGenerationParameters(
                RSA_PUBLIC_EXPONENT,
                secureRandom,
                keySizeBits,
                RSA_CERTAINTY
            )
        )
        return generator.generateKeyPair()
    }

    private fun generateEcdsaP256(): AsymmetricCipherKeyPair {
        val curveParams = SECNamedCurves.getByOID(SECObjectIdentifiers.secp256r1)
            ?: error("BouncyCastle curve $NIST_P256_CURVE_NAME unavailable")
        val domainParams = ECNamedDomainParameters(
            SECObjectIdentifiers.secp256r1,
            curveParams.curve,
            curveParams.g,
            curveParams.n,
            curveParams.h,
            curveParams.seed
        )
        val generator = ECKeyPairGenerator()
        generator.init(ECKeyGenerationParameters(domainParams, secureRandom))
        return generator.generateKeyPair()
    }

    private fun encodeGeneratedKeyPair(
        name: String,
        algorithm: SshKeyAlgorithm,
        keyPair: AsymmetricCipherKeyPair
    ): GeneratedSshKeyPair {
        val publicKeyBlob = OpenSSHPublicKeyUtil.encodePublicKey(keyPair.public)
        val publicKeyPrefix = openSshTypePrefix(algorithm)
        val publicKeyBase64 = Base64.toBase64String(publicKeyBlob)
        val publicKeyOpenSsh = "$publicKeyPrefix $publicKeyBase64 $name"
        val fingerprintSha256 = computeSha256Fingerprint(publicKeyBlob)

        val privateKeyPemBytes = encodePrivateKeyPem(algorithm, keyPair.private)

        val record = SshKeyRecord(
            id = UUID.randomUUID().toString(),
            name = name,
            algorithm = algorithm,
            publicKeyOpenSsh = publicKeyOpenSsh,
            fingerprintSha256 = fingerprintSha256
        )
        return GeneratedSshKeyPair(
            record = record,
            privateKeyBytes = privateKeyPemBytes
        )
    }

    private fun encodePrivateKeyPem(
        algorithm: SshKeyAlgorithm,
        privateKey: AsymmetricKeyParameter
    ): ByteArray {
        val rawPrivate = OpenSSHPrivateKeyUtil.encodePrivateKey(privateKey)
        // BouncyCastle's OpenSSHPrivateKeyUtil outputs openssh-key-v1 for Ed25519/ECDSA
        // and PKCS#1 ASN.1 DER for RSA, which maps to "RSA PRIVATE KEY" PEM for SSHJ/OpenSSH.
        val pemType = when (algorithm) {
            SshKeyAlgorithm.RSA_4096 -> RSA_PRIVATE_KEY_HEADER
            SshKeyAlgorithm.ED25519, SshKeyAlgorithm.ECDSA -> OPENSSH_PRIVATE_KEY_HEADER
        }
        return try {
            val writer = StringWriter()
            PemWriter(writer).use { pemWriter ->
                pemWriter.writeObject(PemObject(pemType, rawPrivate))
            }
            val pemString = writer.toString()
            // Clear StringWriter's internal StringBuffer after extracting bytes
            val bytes = pemString.toByteArray(StandardCharsets.UTF_8)
            writer.buffer.setLength(0)
            bytes
        } finally {
            rawPrivate.fill(0)
        }
    }

    private fun openSshTypePrefix(algorithm: SshKeyAlgorithm): String = when (algorithm) {
        SshKeyAlgorithm.ED25519 -> "ssh-ed25519"
        SshKeyAlgorithm.RSA_4096 -> "ssh-rsa"
        SshKeyAlgorithm.ECDSA -> "ecdsa-sha2-nistp256"
    }

    private fun sanitizeComment(rawName: String): String {
        val cleaned = rawName.replace('\r', ' ').replace('\n', ' ').trim()
        return cleaned.ifEmpty { DEFAULT_KEY_COMMENT }
    }

    companion object {
        private const val RSA_KEY_SIZE_BITS = 4096
        private const val RSA_CERTAINTY = 112
        private val RSA_PUBLIC_EXPONENT = BigInteger.valueOf(65537L)
        private const val NIST_P256_CURVE_NAME = "secp256r1"
        private const val OPENSSH_PRIVATE_KEY_HEADER = "OPENSSH PRIVATE KEY"
        private const val RSA_PRIVATE_KEY_HEADER = "RSA PRIVATE KEY"
        private const val DEFAULT_KEY_COMMENT = "tessh"

        /**
         * Computes the standard OpenSSH `SHA256:<base64_no_padding>` fingerprint over the
         * raw wire-format OpenSSH public key blob.
         */
        fun computeSha256Fingerprint(openSshPublicKeyBlob: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(openSshPublicKeyBlob)
            val base64NoPadding = Base64.toBase64String(digest).trimEnd('=')
            return "SHA256:$base64NoPadding"
        }
    }
}
