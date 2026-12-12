package com.exikun00.tessh.domain.security

import com.exikun00.tessh.domain.model.SshKeyAlgorithm
import com.exikun00.tessh.domain.model.SshKeyRecord

class GeneratedSshKeyPair(
    val record: SshKeyRecord,
    val privateKeyBytes: ByteArray
) {
    fun clearPrivateKey() {
        privateKeyBytes.fill(0)
    }
}

interface SshKeyGenerator {
    suspend fun generateKeyPair(
        name: String,
        algorithm: SshKeyAlgorithm
    ): GeneratedSshKeyPair
}
