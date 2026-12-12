package com.exikun00.tessh.domain.usecase

import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.repository.HostRepository
import com.exikun00.tessh.domain.security.SecureVault
import java.util.UUID
import javax.inject.Inject

class SaveHostUseCase @Inject constructor(
    private val hostRepository: HostRepository,
    private val secureVault: SecureVault
) {
    suspend operator fun invoke(
        host: HostConfig,
        passwordToSave: CharArray? = null
    ): TesshResult<HostConfig> {
        try {
            val trimmedName = host.name.trim()
            val trimmedIp = host.primaryIp.trim()
            if (trimmedName.isEmpty()) {
                return TesshResult.Failure(TesshError.Unknown("El nombre del equipo es obligatorio"))
            }
            if (trimmedIp.isEmpty()) {
                return TesshResult.Failure(TesshError.Unknown("La IP o host principal es obligatoria"))
            }
            if (host.sshPort !in 1..65535) {
                return TesshResult.Failure(TesshError.Unknown("Puerto SSH inválido (1-65535)"))
            }

            val hostId = host.id.ifBlank { UUID.randomUUID().toString() }
            val cleanedAlternatives = host.alternativeAddresses
                .filter { it.label.isNotBlank() || it.ip.isNotBlank() }
                .map { alt ->
                    alt.copy(
                        id = alt.id.ifBlank { UUID.randomUUID().toString() },
                        label = alt.label.trim(),
                        ip = alt.ip.trim(),
                        viewerUri = alt.viewerUri.trim()
                    )
                }

            val normalizedIndex = if (host.activeAddressIndex in cleanedAlternatives.indices) {
                host.activeAddressIndex
            } else {
                -1
            }

            val finalHost = host.copy(
                id = hostId,
                name = trimmedName,
                primaryIp = trimmedIp,
                sshUser = host.sshUser.trim().ifBlank { "root" },
                osLabel = host.osLabel.trim(),
                parentHostOrMac = host.parentHostOrMac.trim(),
                primaryViewerUri = host.primaryViewerUri.trim(),
                authKeyId = if (host.authType == AuthType.KEY) host.authKeyId else null,
                alternativeAddresses = cleanedAlternatives,
                activeAddressIndex = normalizedIndex
            )

            val passwordChanged = finalHost.authType == AuthType.PASSWORD &&
                passwordToSave != null && passwordToSave.isNotEmpty()
            when (finalHost.authType) {
                AuthType.PASSWORD -> {
                    if (passwordChanged) {
                        secureVault.storeHostPassword(finalHost.id, passwordToSave)
                    }
                }

                AuthType.KEY, AuthType.PROMPT -> {
                    secureVault.deleteHostPassword(finalHost.id)
                }
            }

            hostRepository.saveHost(finalHost)
            if (passwordChanged) {
                hostRepository.markPasswordUpdated(finalHost.id)
            }
            return TesshResult.Success(finalHost)
        } finally {
            passwordToSave?.fill('\u0000')
        }
    }
}
