package com.exikun00.tessh.core.security

import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.aead.PredefinedAeadParameters
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.StandardCharsets

class SecureVaultImplTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var vaultDir: File
    private lateinit var vault: SecureVaultImpl

    @Before
    fun setUp() {
        AeadConfig.register()
        vaultDir = tempFolder.newFolder("vault")
        val handle = KeysetHandle.newBuilder()
            .addEntry(
                KeysetHandle.generateEntryFromParameters(PredefinedAeadParameters.AES256_GCM)
                    .withRandomId()
                    .makePrimary()
            )
            .build()
        val aead = handle.getPrimitive(RegistryConfiguration.get(), Aead::class.java)
        vault = SecureVaultImpl(
            storageDir = vaultDir,
            cipherProvider = { TinkAeadVaultCipher(aead) }
        )
    }

    @Test
    fun `store retrieve and delete host password encrypts at rest`() = runTest {
        val hostId = "host-proxmox-01"
        val secret = "Sup3r-S3cr3t-Contraseña!".toCharArray()

        assertFalse(vault.hasHostPassword(hostId))
        assertNull(vault.getHostPassword(hostId))

        vault.storeHostPassword(hostId, secret)
        assertTrue(vault.hasHostPassword(hostId))

        // Verify raw files on disk never contain plaintext
        val storedFiles = vaultDir.listFiles().orEmpty()
        assertTrue(storedFiles.isNotEmpty())
        val secretStr = String(secret)
        for (file in storedFiles) {
            val content = String(file.readBytes(), StandardCharsets.UTF_8)
            assertFalse("Plaintext secret leaked to disk!", content.contains(secretStr))
            assertFalse("Plaintext hostId leaked in filename!", file.name.contains(hostId))
        }

        val retrieved = vault.getHostPassword(hostId)
        assertNotNull(retrieved)
        assertArrayEquals(secret, retrieved)
        retrieved!!.fill('\u0000')
        secret.fill('\u0000')

        vault.deleteHostPassword(hostId)
        assertFalse(vault.hasHostPassword(hostId))
        assertNull(vault.getHostPassword(hostId))
    }

    @Test
    fun `store retrieve and delete SSH private key encrypts at rest`() = runTest {
        val alias = "key-ed25519-01"
        val keyMaterial = "-----BEGIN OPENSSH PRIVATE KEY-----\nTEST_MATERIAL\n-----END OPENSSH PRIVATE KEY-----\n"
            .toByteArray(StandardCharsets.UTF_8)

        assertNull(vault.getPrivateKey(alias))

        vault.storePrivateKey(alias, keyMaterial)

        val storedFiles = vaultDir.listFiles().orEmpty()
        assertTrue(storedFiles.isNotEmpty())
        for (file in storedFiles) {
            val content = String(file.readBytes(), StandardCharsets.UTF_8)
            assertFalse("Plaintext private key leaked to disk!", content.contains("TEST_MATERIAL"))
        }

        val retrieved = vault.getPrivateKey(alias)
        assertNotNull(retrieved)
        assertArrayEquals(keyMaterial, retrieved)

        vault.deletePrivateKey(alias)
        assertNull(vault.getPrivateKey(alias))
    }

    @Test
    fun `ciphertext swapped between host IDs fails authenticated decryption`() = runTest {
        vault.storeHostPassword("host-a", "alpha-pass".toCharArray())
        vault.storeHostPassword("host-b", "beta-pass".toCharArray())

        val files = vaultDir.listFiles().orEmpty()
        assertTrue(files.size == 2)

        // Swap the encrypted contents of the two vault files
        val bytes0 = files[0].readBytes()
        val bytes1 = files[1].readBytes()
        files[0].writeBytes(bytes1)
        files[1].writeBytes(bytes0)

        // Both decryptions must fail due to AAD mismatch and return null safely
        assertNull(vault.getHostPassword("host-a"))
        assertNull(vault.getHostPassword("host-b"))
    }
}
