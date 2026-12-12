package com.exikun00.tessh.core.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.exikun00.tessh.domain.security.SecureVault
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.aead.PredefinedAeadParameters
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Abstraction over authenticated encryption so [SecureVaultImpl] can use Google Tink
 * (backed by Android Keystore) in production, fall back to direct AndroidKeyStore AES-GCM,
 * and be tested deterministically in pure JVM unit tests.
 */
internal interface VaultCipher {
    fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray
    fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray
}

/**
 * Primary production cipher using Google Tink [AndroidKeysetManager] with an AES256_GCM
 * keyset protected by a non-exportable Android Keystore master key.
 */
internal class TinkAeadVaultCipher(private val aead: Aead) : VaultCipher {
    override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray =
        aead.encrypt(plaintext, associatedData)

    override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray =
        aead.decrypt(ciphertext, associatedData)
}

/**
 * Fallback cipher using direct AndroidKeyStore AES/GCM/NoPadding (256-bit) if Tink's
 * AndroidKeysetManager fails to initialize on a device or test harness.
 */
internal class AndroidKeyStoreAesGcmCipher(
    private val keyAlias: String = FALLBACK_KEY_ALIAS
) : VaultCipher {

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    override fun encrypt(plaintext: ByteArray, associatedData: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        cipher.updateAAD(associatedData)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(plaintext)
        return ByteBuffer.allocate(1 + iv.size + encrypted.size)
            .put(iv.size.toByte())
            .put(iv)
            .put(encrypted)
            .array()
    }

    override fun decrypt(ciphertext: ByteArray, associatedData: ByteArray): ByteArray {
        require(ciphertext.size > 1) { "Ciphertext payload is truncated" }
        val ivLength = ciphertext[0].toInt() and 0xFF
        require(ivLength in 12..16 && ciphertext.size > 1 + ivLength) {
            "Invalid GCM IV length: $ivLength"
        }
        val iv = ciphertext.copyOfRange(1, 1 + ivLength)
        val body = ciphertext.copyOfRange(1 + ivLength, ciphertext.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(associatedData)
        return cipher.doFinal(body)
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val FALLBACK_KEY_ALIAS = "tessh_vault_aes_gcm_fallback_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128
    }
}

@Singleton
class SecureVaultImpl internal constructor(
    private val storageDir: File,
    private val cipherProvider: () -> VaultCipher
) : SecureVault {

    @Inject
    constructor(@ApplicationContext context: Context) : this(
        storageDir = File(context.noBackupFilesDir ?: context.filesDir, VAULT_DIR_NAME),
        cipherProvider = { createDefaultCipher(context) }
    )

    private val mutex = Mutex()
    private val cipher: VaultCipher by lazy { cipherProvider() }

    override suspend fun storeHostPassword(hostId: String, password: CharArray) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val plaintext = charsToUtf8Bytes(password)
                try {
                    val aad = buildAssociatedData(PREFIX_PASSWORD, hostId)
                    val encrypted = cipher.encrypt(plaintext, aad)
                    writeBlob(fileFor(PREFIX_PASSWORD, hostId), encrypted)
                } finally {
                    plaintext.fill(0)
                }
            }
        }
    }

    override suspend fun getHostPassword(hostId: String): CharArray? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val file = fileFor(PREFIX_PASSWORD, hostId)
                if (!file.exists()) return@withLock null
                val encrypted = file.readBytes()
                if (encrypted.isEmpty()) return@withLock null
                val aad = buildAssociatedData(PREFIX_PASSWORD, hostId)
                val decrypted = try {
                    cipher.decrypt(encrypted, aad)
                } catch (_: GeneralSecurityException) {
                    return@withLock null
                } catch (_: IllegalArgumentException) {
                    return@withLock null
                }
                try {
                    utf8BytesToChars(decrypted)
                } finally {
                    decrypted.fill(0)
                }
            }
        }

    override suspend fun hasHostPassword(hostId: String): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val file = fileFor(PREFIX_PASSWORD, hostId)
                file.exists() && file.length() > 0L
            }
        }

    override suspend fun deleteHostPassword(hostId: String) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                secureDelete(fileFor(PREFIX_PASSWORD, hostId))
            }
        }
    }

    override suspend fun storePrivateKey(alias: String, privateKeyBytes: ByteArray) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val copy = privateKeyBytes.copyOf()
                try {
                    val aad = buildAssociatedData(PREFIX_PRIVATE_KEY, alias)
                    val encrypted = cipher.encrypt(copy, aad)
                    writeBlob(fileFor(PREFIX_PRIVATE_KEY, alias), encrypted)
                } finally {
                    copy.fill(0)
                }
            }
        }
    }

    override suspend fun getPrivateKey(alias: String): ByteArray? =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val file = fileFor(PREFIX_PRIVATE_KEY, alias)
                if (!file.exists()) return@withLock null
                val encrypted = file.readBytes()
                if (encrypted.isEmpty()) return@withLock null
                val aad = buildAssociatedData(PREFIX_PRIVATE_KEY, alias)
                try {
                    cipher.decrypt(encrypted, aad)
                } catch (_: GeneralSecurityException) {
                    null
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
        }

    override suspend fun deletePrivateKey(alias: String) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                secureDelete(fileFor(PREFIX_PRIVATE_KEY, alias))
            }
        }
    }

    private fun fileFor(prefix: String, key: String): File {
        if (!storageDir.exists()) {
            storageDir.mkdirs()
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$prefix:$key".toByteArray(StandardCharsets.UTF_8))
        val fileName = buildString(digest.size * 2 + 4) {
            for (byte in digest) {
                append(HEX_CHARS[(byte.toInt() ushr 4) and 0x0F])
                append(HEX_CHARS[byte.toInt() and 0x0F])
            }
            append(".enc")
        }
        return File(storageDir, fileName)
    }

    private fun writeBlob(target: File, data: ByteArray) {
        target.parentFile?.mkdirs()
        val tempFile = File(target.parentFile, "${target.name}.tmp")
        tempFile.writeBytes(data)
        if (!tempFile.renameTo(target)) {
            target.writeBytes(data)
            tempFile.delete()
        }
    }

    private fun secureDelete(file: File) {
        if (!file.exists()) return
        runCatching {
            val length = file.length().toInt().coerceIn(0, MAX_OVERWRITE_BYTES)
            if (length > 0) {
                file.writeBytes(ByteArray(length))
            }
        }
        file.delete()
    }

    private fun buildAssociatedData(prefix: String, key: String): ByteArray =
        "tessh:vault:$prefix:$key".toByteArray(StandardCharsets.UTF_8)

    private fun charsToUtf8Bytes(chars: CharArray): ByteArray {
        val charBuffer = CharBuffer.wrap(chars)
        val byteBuffer = StandardCharsets.UTF_8.encode(charBuffer)
        val result = ByteArray(byteBuffer.remaining())
        byteBuffer.get(result)
        if (byteBuffer.hasArray()) {
            byteBuffer.array().fill(0)
        }
        return result
    }

    private fun utf8BytesToChars(bytes: ByteArray): CharArray {
        val charBuffer = StandardCharsets.UTF_8.decode(ByteBuffer.wrap(bytes))
        val result = CharArray(charBuffer.remaining())
        charBuffer.get(result)
        if (charBuffer.hasArray()) {
            charBuffer.array().fill('\u0000')
        }
        return result
    }

    companion object {
        private const val VAULT_DIR_NAME = "tessh_secure_vault"
        private const val KEYSET_NAME = "tessh_master_keyset"
        private const val KEYSET_PREF_FILE = "tessh_tink_keyset_prefs"
        private const val MASTER_KEY_URI = "android-keystore://tessh_vault_master_key"
        private const val PREFIX_PASSWORD = "pwd"
        private const val PREFIX_PRIVATE_KEY = "ssh_key"
        private const val MAX_OVERWRITE_BYTES = 1024 * 1024
        private val HEX_CHARS = charArrayOf(
            '0', '1', '2', '3', '4', '5', '6', '7',
            '8', '9', 'a', 'b', 'c', 'd', 'e', 'f'
        )

        private fun createDefaultCipher(context: Context): VaultCipher {
            // 1. Preferred: Google Tink AndroidKeysetManager backed by Android Keystore AES256_GCM
            runCatching {
                AeadConfig.register()
                val keysetHandle = AndroidKeysetManager.Builder()
                    .withSharedPref(context, KEYSET_NAME, KEYSET_PREF_FILE)
                    .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
                    .withMasterKeyUri(MASTER_KEY_URI)
                    .build()
                    .keysetHandle
                val aead = keysetHandle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
                return TinkAeadVaultCipher(aead)
            }

            // 2. Fallback: Direct AndroidKeyStore AES/GCM/NoPadding
            runCatching {
                val fallback = AndroidKeyStoreAesGcmCipher()
                // Probe AndroidKeyStore availability with a quick no-op round-trip
                val probeAad = "probe".toByteArray(StandardCharsets.UTF_8)
                val probeCiphertext = fallback.encrypt(byteArrayOf(1), probeAad)
                fallback.decrypt(probeCiphertext, probeAad).fill(0)
                return fallback
            }

            // 3. Test/Robolectric fallback when AndroidKeyStore provider is not registered
            AeadConfig.register()
            val ephemeralHandle = KeysetHandle.newBuilder()
                .addEntry(
                    KeysetHandle.generateEntryFromParameters(PredefinedAeadParameters.AES256_GCM)
                        .withRandomId()
                        .makePrimary()
                )
                .build()
            val aead = ephemeralHandle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
            return TinkAeadVaultCipher(aead)
        }
    }
}
