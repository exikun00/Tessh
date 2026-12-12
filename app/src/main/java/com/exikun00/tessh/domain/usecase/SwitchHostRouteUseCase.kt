package com.exikun00.tessh.domain.usecase

import com.exikun00.tessh.domain.logic.EndpointResolver
import com.exikun00.tessh.domain.model.ResolvedEndpoint
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.repository.HostRepository
import javax.inject.Inject

class SwitchHostRouteUseCase @Inject constructor(
    private val hostRepository: HostRepository
) {
    suspend operator fun invoke(
        hostId: String,
        activeAddressIndex: Int
    ): TesshResult<ResolvedEndpoint> {
        val host = hostRepository.getHostById(hostId)
            ?: return TesshResult.Failure(TesshError.Unknown("Equipo no encontrado"))

        val normalizedIndex = if (activeAddressIndex in host.alternativeAddresses.indices) {
            activeAddressIndex
        } else {
            -1
        }

        hostRepository.updateActiveAddressIndex(hostId, normalizedIndex)
        val resolved = EndpointResolver.resolveEndpoint(
            host.copy(activeAddressIndex = normalizedIndex)
        )
        return TesshResult.Success(resolved)
    }
}
