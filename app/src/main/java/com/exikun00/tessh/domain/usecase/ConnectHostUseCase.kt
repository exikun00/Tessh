package com.exikun00.tessh.domain.usecase

import com.exikun00.tessh.domain.engine.SshSessionManager
import com.exikun00.tessh.domain.engine.ViewerSessionManager
import com.exikun00.tessh.domain.logic.EndpointResolver
import com.exikun00.tessh.domain.model.AuthCredentials
import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.ConnectionProtocol
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.KnownHost
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.repository.HostRepository
import com.exikun00.tessh.domain.repository.KnownHostRepository
import com.exikun00.tessh.domain.repository.SettingsRepository
import com.exikun00.tessh.domain.repository.SshKeyRepository
import com.exikun00.tessh.domain.security.SecureVault
import javax.inject.Inject

sealed interface ConnectHostOutcome {
    data class Connected(
        val sessionId: String,
        val protocol: ConnectionProtocol,
        val hostId: String
    ) : ConnectHostOutcome

    data class RequirePasswordPrompt(
        val hostId: String,
        val hostName: String,
        val sshUser: String,
        val effectiveIp: String,
        val protocol: ConnectionProtocol
    ) : ConnectHostOutcome

    data class HostKeyMismatchWarning(
        val hostId: String,
        val hostName: String,
        val protocol: ConnectionProtocol,
        val hostAndPort: String,
        val expectedFingerprint: String,
        val actualFingerprint: String,
        val keyType: String
    ) : ConnectHostOutcome

    data class Failed(val error: TesshError) : ConnectHostOutcome
}

class ConnectHostUseCase @Inject constructor(
    private val hostRepository: HostRepository,
    private val sshKeyRepository: SshKeyRepository,
    private val knownHostRepository: KnownHostRepository,
    private val settingsRepository: SettingsRepository,
    private val secureVault: SecureVault,
    private val sshSessionManager: SshSessionManager,
    private val viewerSessionManager: ViewerSessionManager
) {
    suspend operator fun invoke(
        hostId: String,
        protocol: ConnectionProtocol,
        ephemeralPassword: CharArray? = null,
        savePassword: Boolean = false,
        acceptNewHostKey: Boolean = false
    ): ConnectHostOutcome {
        var credentials: AuthCredentials? = null
        var parentCredentials: AuthCredentials? = null
        try {
            val host = hostRepository.getHostById(hostId)
                ?: return ConnectHostOutcome.Failed(TesshError.Unknown("Equipo no encontrado"))

            val endpoint = EndpointResolver.resolveEndpoint(host)
            val settings = settingsRepository.getSettings()

            if (protocol == ConnectionProtocol.VIEWER) {
                if (!endpoint.hasViewerUri || EndpointResolver.parseViewerScheme(endpoint.viewerUri) == null) {
                    return ConnectHostOutcome.Failed(TesshError.UnsupportedViewerScheme)
                }
            }

            credentials = when {
                ephemeralPassword != null -> {
                    if (savePassword) {
                        secureVault.storeHostPassword(host.id, ephemeralPassword)
                        hostRepository.updateHostAuth(host.id, AuthType.PASSWORD, null)
                    }
                    AuthCredentials.Password(ephemeralPassword.copyOf())
                }

                host.authType == AuthType.KEY -> {
                    resolveKeyCredentials(host)
                        ?: return ConnectHostOutcome.Failed(TesshError.MissingSshKey)
                }

                host.authType == AuthType.PASSWORD -> {
                    val saved = secureVault.getHostPassword(host.id)
                        ?: return ConnectHostOutcome.RequirePasswordPrompt(
                            hostId = host.id,
                            hostName = host.name,
                            sshUser = host.sshUser,
                            effectiveIp = endpoint.ip,
                            protocol = protocol
                        )
                    AuthCredentials.Password(saved)
                }

                else -> {
                    return ConnectHostOutcome.RequirePasswordPrompt(
                        hostId = host.id,
                        hostName = host.name,
                        sshUser = host.sshUser,
                        effectiveIp = endpoint.ip,
                        protocol = protocol
                    )
                }
            }

            val result: TesshResult<String> = when (protocol) {
                ConnectionProtocol.SSH -> sshSessionManager.openSession(
                    host = host,
                    endpoint = endpoint,
                    credentials = credentials,
                    settings = settings,
                    acceptNewHostKey = acceptNewHostKey
                )

                ConnectionProtocol.VIEWER -> {
                    val parentHost = if (!host.hostType.isPhysical && host.parentHostOrMac.isNotBlank()) {
                        hostRepository.findHostByNameOrIp(host.parentHostOrMac)
                    } else {
                        null
                    }
                    parentCredentials = parentHost?.let { resolveStoredCredentialsBestEffort(it) }
                    viewerSessionManager.openSession(
                        host = host,
                        endpoint = endpoint,
                        credentials = credentials,
                        settings = settings,
                        parentHost = parentHost,
                        parentCredentials = parentCredentials
                    )
                }
            }

            return when (result) {
                is TesshResult.Success -> ConnectHostOutcome.Connected(
                    sessionId = result.data,
                    protocol = protocol,
                    hostId = host.id
                )

                is TesshResult.Failure -> when (val err = result.error) {
                    is TesshError.HostKeyChanged -> ConnectHostOutcome.HostKeyMismatchWarning(
                        hostId = host.id,
                        hostName = host.name,
                        protocol = protocol,
                        hostAndPort = err.hostAndPort,
                        expectedFingerprint = err.expectedFingerprint,
                        actualFingerprint = err.actualFingerprint,
                        keyType = err.keyType
                    )

                    else -> ConnectHostOutcome.Failed(err)
                }
            }
        } finally {
            credentials?.clear()
            parentCredentials?.clear()
            ephemeralPassword?.fill('\u0000')
        }
    }

    suspend fun reconnectSshSession(
        sessionId: String,
        hostId: String,
        ephemeralPassword: CharArray? = null,
        savePassword: Boolean = false
    ): ConnectHostOutcome {
        var credentials: AuthCredentials? = null
        try {
            val host = hostRepository.getHostById(hostId)
                ?: return ConnectHostOutcome.Failed(TesshError.Unknown("Equipo no encontrado"))

            val endpoint = EndpointResolver.resolveEndpoint(host)

            credentials = when {
                ephemeralPassword != null -> {
                    if (savePassword) {
                        secureVault.storeHostPassword(host.id, ephemeralPassword)
                        hostRepository.updateHostAuth(host.id, AuthType.PASSWORD, null)
                    }
                    AuthCredentials.Password(ephemeralPassword.copyOf())
                }

                host.authType == AuthType.KEY -> {
                    resolveKeyCredentials(host)
                        ?: return ConnectHostOutcome.Failed(TesshError.MissingSshKey)
                }

                host.authType == AuthType.PASSWORD -> {
                    val saved = secureVault.getHostPassword(host.id)
                        ?: return ConnectHostOutcome.RequirePasswordPrompt(
                            hostId = host.id,
                            hostName = host.name,
                            sshUser = host.sshUser,
                            effectiveIp = endpoint.ip,
                            protocol = ConnectionProtocol.SSH
                        )
                    AuthCredentials.Password(saved)
                }

                else -> {
                    return ConnectHostOutcome.RequirePasswordPrompt(
                        hostId = host.id,
                        hostName = host.name,
                        sshUser = host.sshUser,
                        effectiveIp = endpoint.ip,
                        protocol = ConnectionProtocol.SSH
                    )
                }
            }

            return when (val result = sshSessionManager.reconnectSession(sessionId, credentials)) {
                is TesshResult.Success -> ConnectHostOutcome.Connected(
                    sessionId = sessionId,
                    protocol = ConnectionProtocol.SSH,
                    hostId = host.id
                )

                is TesshResult.Failure -> when (val err = result.error) {
                    is TesshError.HostKeyChanged -> ConnectHostOutcome.HostKeyMismatchWarning(
                        hostId = host.id,
                        hostName = host.name,
                        protocol = ConnectionProtocol.SSH,
                        hostAndPort = err.hostAndPort,
                        expectedFingerprint = err.expectedFingerprint,
                        actualFingerprint = err.actualFingerprint,
                        keyType = err.keyType
                    )

                    else -> ConnectHostOutcome.Failed(err)
                }
            }
        } finally {
            credentials?.clear()
            ephemeralPassword?.fill('\u0000')
        }
    }

    suspend fun trustHostKeyAndReconnect(
        hostId: String,
        protocol: ConnectionProtocol,
        hostAndPort: String,
        keyType: String,
        fingerprintSha256: String,
        ephemeralPassword: CharArray? = null,
        savePassword: Boolean = false,
        reconnectSessionId: String? = null
    ): ConnectHostOutcome {
        knownHostRepository.saveKnownHost(
            KnownHost(
                hostAndPort = hostAndPort,
                keyType = keyType,
                fingerprintSha256 = fingerprintSha256,
                trustedAt = System.currentTimeMillis()
            )
        )
        return if (reconnectSessionId != null && protocol == ConnectionProtocol.SSH) {
            reconnectSshSession(
                sessionId = reconnectSessionId,
                hostId = hostId,
                ephemeralPassword = ephemeralPassword,
                savePassword = savePassword
            )
        } else {
            invoke(
                hostId = hostId,
                protocol = protocol,
                ephemeralPassword = ephemeralPassword,
                savePassword = savePassword,
                acceptNewHostKey = true
            )
        }
    }

    private suspend fun resolveKeyCredentials(host: HostConfig): AuthCredentials.SshKey? {
        val keyId = host.authKeyId ?: return null
        val alias = sshKeyRepository.getPrivateKeyAlias(keyId) ?: return null
        val privateKeyBytes = secureVault.getPrivateKey(alias) ?: return null
        return AuthCredentials.SshKey(keyId = keyId, privateKeyBytes = privateKeyBytes)
    }

    private suspend fun resolveStoredCredentialsBestEffort(host: HostConfig): AuthCredentials? =
        when (host.authType) {
            AuthType.KEY -> resolveKeyCredentials(host)
            AuthType.PASSWORD -> secureVault.getHostPassword(host.id)?.let { AuthCredentials.Password(it) }
            AuthType.PROMPT -> null
        }
}
