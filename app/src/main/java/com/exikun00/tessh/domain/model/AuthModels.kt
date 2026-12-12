package com.exikun00.tessh.domain.model

enum class ConnectionProtocol {
    SSH,
    VIEWER
}

sealed interface AuthCredentials {
    fun clear() {}

    class Password(val password: CharArray) : AuthCredentials {
        override fun clear() {
            password.fill('\u0000')
        }
    }

    class SshKey(
        val keyId: String,
        val privateKeyBytes: ByteArray,
        val passphrase: CharArray? = null
    ) : AuthCredentials {
        override fun clear() {
            privateKeyBytes.fill(0)
            passphrase?.fill('\u0000')
        }
    }

    data object None : AuthCredentials
}

data class HostKeyDecision(
    val hostAndPort: String,
    val keyType: String,
    val fingerprintSha256: String,
    val accepted: Boolean
)
