package com.exikun00.tessh.domain.usecase

import com.exikun00.tessh.domain.repository.HostRepository
import com.exikun00.tessh.domain.security.SecureVault
import javax.inject.Inject

class DeleteHostUseCase @Inject constructor(
    private val hostRepository: HostRepository,
    private val secureVault: SecureVault
) {
    suspend operator fun invoke(hostId: String) {
        secureVault.deleteHostPassword(hostId)
        hostRepository.deleteHost(hostId)
    }
}
