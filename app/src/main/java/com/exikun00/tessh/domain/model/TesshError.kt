package com.exikun00.tessh.domain.model

sealed interface TesshError {
    data object ConnectionTimeout : TesshError
    data object HostUnreachable : TesshError
    data object AuthenticationFailed : TesshError
    data class HostKeyChanged(
        val hostAndPort: String,
        val expectedFingerprint: String,
        val actualFingerprint: String,
        val keyType: String = ""
    ) : TesshError
    data object MissingSshKey : TesshError
    data object InvalidMacAddress : TesshError
    data object ParentHypervisorNotFound : TesshError
    data class HypervisorCommandFailed(val stderr: String) : TesshError
    data object UnsupportedViewerScheme : TesshError
    data object ViewerDisconnected : TesshError
    data class Unknown(val message: String) : TesshError
}

sealed interface TesshResult<out T> {
    data class Success<T>(val data: T) : TesshResult<T>
    data class Failure(val error: TesshError) : TesshResult<Nothing>

    val isSuccess: Boolean get() = this is Success
    val isFailure: Boolean get() = this is Failure

    fun getOrNull(): T? = (this as? Success)?.data
    fun errorOrNull(): TesshError? = (this as? Failure)?.error
}

class TesshException(
    val error: TesshError,
    cause: Throwable? = null
) : Exception(error.toUserMessage(), cause)

fun TesshError.toUserMessage(): String = when (this) {
    TesshError.ConnectionTimeout -> "Tiempo de espera agotado al conectar con el equipo"
    TesshError.HostUnreachable -> "No se pudo alcanzar el equipo en la red"
    TesshError.AuthenticationFailed -> "Error de autenticación: verifica tus credenciales"
    is TesshError.HostKeyChanged ->
        "La huella SSH de $hostAndPort ha cambiado (esperada: $expectedFingerprint, recibida: $actualFingerprint)"
    TesshError.MissingSshKey -> "No se encontró la llave SSH asociada a este equipo"
    TesshError.InvalidMacAddress -> "La dirección MAC de Wake-on-LAN no es válida"
    TesshError.ParentHypervisorNotFound -> "No se encontró el nodo padre (hipervisor) configurado"
    is TesshError.HypervisorCommandFailed ->
        stderr.ifBlank { "El hipervisor devolvió un error al encender el equipo" }
    TesshError.UnsupportedViewerScheme -> "Esquema de Remote Viewer no soportado (usa vnc:// o spice://)"
    TesshError.ViewerDisconnected -> "La sesión de Remote Viewer se ha desconectado"
    is TesshError.Unknown -> message.ifBlank { "Error inesperado" }
}
