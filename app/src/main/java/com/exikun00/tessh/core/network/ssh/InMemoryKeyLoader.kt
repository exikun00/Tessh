package com.exikun00.tessh.core.network.ssh

import com.exikun00.tessh.domain.model.AuthCredentials
import com.hierynomus.sshj.userauth.keyprovider.OpenSSHKeyV1KeyFile
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.userauth.keyprovider.KeyFormat
import net.schmizz.sshj.userauth.keyprovider.KeyProvider
import net.schmizz.sshj.userauth.keyprovider.KeyProviderUtil
import net.schmizz.sshj.userauth.keyprovider.OpenSSHKeyFile
import net.schmizz.sshj.userauth.keyprovider.PKCS8KeyFile
import net.schmizz.sshj.userauth.keyprovider.PuTTYKeyFile
import net.schmizz.sshj.userauth.password.PasswordFinder
import net.schmizz.sshj.userauth.password.PasswordUtils
import org.bouncycastle.util.encoders.Base64
import java.io.IOException
import java.io.StringReader

/**
 * Loads decrypted SSH private keys (OpenSSH v1, PKCS#8 PEM, legacy PEM, PuTTY, or raw PKCS#8 DER)
 * strictly in memory without ever writing plaintext key material to disk.
 */
object InMemoryKeyLoader {

    fun loadKeyProvider(
        client: SSHClient,
        credentials: AuthCredentials.SshKey
    ): KeyProvider {
        val rawBytes = credentials.privateKeyBytes.copyOf()
        val passphraseCopy = credentials.passphrase?.copyOf()
        val passwordFinder: PasswordFinder? = passphraseCopy?.let { PasswordUtils.createOneOff(it) }

        try {
            val pemText = decodeOrWrapAsPem(rawBytes)
            val format = runCatching {
                KeyProviderUtil.detectKeyFileFormat(StringReader(pemText), false)
            }.getOrDefault(KeyFormat.Unknown)

            return when (format) {
                KeyFormat.OpenSSHv1 -> OpenSSHKeyV1KeyFile().apply {
                    init(pemText, null, passwordFinder)
                }

                KeyFormat.OpenSSH -> OpenSSHKeyFile().apply {
                    init(pemText, null, passwordFinder)
                }

                KeyFormat.PKCS8 -> PKCS8KeyFile().apply {
                    init(pemText, null, passwordFinder)
                }

                KeyFormat.PuTTY -> PuTTYKeyFile().apply {
                    init(pemText, null, passwordFinder)
                }

                KeyFormat.Unknown -> {
                    // Fallback to SSHClient built-in detection (e.g. PEM with leading comments)
                    client.loadKeys(pemText, null, passwordFinder)
                }
            }
        } catch (e: IOException) {
            throw e
        } finally {
            rawBytes.fill(0)
            passphraseCopy?.fill('\u0000')
        }
    }

    private fun decodeOrWrapAsPem(bytes: ByteArray): String {
        val asUtf8 = String(bytes, Charsets.UTF_8).trim()
        if (asUtf8.contains("-----BEGIN ") || asUtf8.startsWith("PuTTY-User-Key-File-")) {
            return asUtf8
        }
        // Raw PKCS#8 DER bytes -> wrap into standard PKCS#8 PEM strictly in memory
        val base64 = Base64.toBase64String(bytes)
        val chunked = base64.chunked(64).joinToString("\n")
        return "-----BEGIN PRIVATE KEY-----\n$chunked\n-----END PRIVATE KEY-----\n"
    }
}
