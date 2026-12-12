package com.exikun00.tessh.domain.usecase

import com.exikun00.tessh.domain.model.SshKeyAlgorithm
import com.exikun00.tessh.domain.model.SshKeyRecord
import com.exikun00.tessh.domain.model.TesshError
import com.exikun00.tessh.domain.model.TesshResult
import com.exikun00.tessh.domain.repository.SshKeyRepository
import com.exikun00.tessh.domain.security.SecureVault
import com.exikun00.tessh.domain.security.SshKeyGenerator
import javax.inject.Inject

class GenerateSshKeyUseCase @Inject constructor(
    private val sshKeyGenerator: SshKeyGenerator,
    private val sshKeyRepository: SshKeyRepository,
    private val secureVault: SecureVault
) {
    suspend operator fun invoke(
        name: String,
        algorithm: SshKeyAlgorithm
    ): TesshResult<SshKeyRecord> {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) {
            return TesshResult.Failure(TesshError.Unknown("Ingresa un nombre para la llave SSH"))
        }

        val generated = try {
            sshKeyGenerator.generateKeyPair(trimmedName, algorithm)
        } catch (t: Throwable) {
            return TesshResult.Failure(
                TesshError.Unknown(t.message ?: "No se pudo generar la llave SSH")
            )
        }

        return try {
            val alias = "ssh_key_${generated.record.id}"
            secureVault.storePrivateKey(alias, generated.privateKeyBytes)
            sshKeyRepository.saveKey(generated.record, alias)
            TesshResult.Success(generated.record)
        } catch (t: Throwable) {
            TesshResult.Failure(
                TesshError.Unknown(t.message ?: "No se pudo guardar la llave SSH en la bóveda")
            )
        } finally {
            generated.clearPrivateKey()
        }
    }
}
