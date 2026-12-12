package com.exikun00.tessh.domain.security

interface SecureVault {
    suspend fun storeHostPassword(hostId: String, password: CharArray)
    suspend fun getHostPassword(hostId: String): CharArray?
    suspend fun hasHostPassword(hostId: String): Boolean
    suspend fun deleteHostPassword(hostId: String)

    suspend fun storePrivateKey(alias: String, privateKeyBytes: ByteArray)
    suspend fun getPrivateKey(alias: String): ByteArray?
    suspend fun deletePrivateKey(alias: String)
}
