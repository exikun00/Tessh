package com.exikun00.tessh.domain.usecase

import com.exikun00.tessh.domain.model.AuthType
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.repository.HostRepository
import com.exikun00.tessh.domain.security.SecureVault
import javax.inject.Inject

class UpdateHostAuthUseCase @Inject constructor(
    private val hostRepository: HostRepository,
    private val secureVault: SecureVault
) {
    suspend operator fun invoke(
        hostId: String,
        authType: AuthType,
        authKeyId: String? = null,
        password: CharArray? = null
    ): TesshResult<Unit> {
        try {
            when (authType) {
                AuthType.KEY -> {
                    if (authKeyId.isNullOrBlank()) {
                        return TesshResult.Failure(TesshError.MissingSshKey)
                    }
                    secureVault.deleteHostPassword(hostId)
                    hostRepository.updateHostAuth(hostId, AuthType.KEY, authKeyId)
                }

                AuthType.PASSWORD -> {
                    val passwordChanged = password != null && password.isNotEmpty()
                    if (passwordChanged) {
                        secureVault.storeHostPassword(hostId, password)
                    } else if (!secureVault.hasHostPassword(hostId)) {
                        return TesshResult.Failure(
                            TesshError.Unknown("Ingresa una contraseña para guardar")
                        )
                    }
                    hostRepository.updateHostAuth(hostId, AuthType.PASSWORD, null)
                    if (passwordChanged) {
                        hostRepository.markPasswordUpdated(hostId)
                    }
                }

                AuthType.PROMPT -> {
                    secureVault.deleteHostPassword(hostId)
                    hostRepository.updateHostAuth(hostId, AuthType.PROMPT, null)
                }
            }
            return TesshResult.Success(Unit)
        } finally {
            password?.fill('\u0000')
        }
    }
}
