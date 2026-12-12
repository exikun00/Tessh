package com.exikun00.tessh.ui.components

import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

enum class BiometricAvailability {
    AVAILABLE,
    NO_HARDWARE,
    NOT_ENROLLED,
    UNAVAILABLE
}

sealed interface BiometricResult {
    data object Success : BiometricResult
    data object Cancelled : BiometricResult
    data class Error(val code: Int, val message: String) : BiometricResult
}

/**
 * Clean AndroidX BiometricPrompt helper for optional biometric gating in Credentials.
 * Handles API 24–29 vs API 30+ allowed authenticator flags cleanly so it never throws
 * IllegalArgumentException on older devices.
 */
object BiometricHelper {

    private fun allowedAuthenticators(allowDeviceCredential: Boolean): Int {
        return if (!allowDeviceCredential) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        }
    }

    fun checkAvailability(
        context: Context,
        allowDeviceCredential: Boolean = true
    ): BiometricAvailability {
        val manager = BiometricManager.from(context)
        return when (manager.canAuthenticate(allowedAuthenticators(allowDeviceCredential))) {
            BiometricManager.BIOMETRIC_SUCCESS -> BiometricAvailability.AVAILABLE
            BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> BiometricAvailability.NO_HARDWARE
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricAvailability.NOT_ENROLLED
            else -> BiometricAvailability.UNAVAILABLE
        }
    }

    fun authenticate(
        activity: FragmentActivity,
        title: String = "Autenticación requerida",
        subtitle: String = "Confirma tu identidad para acceder a credenciales",
        negativeButtonText: String = "Cancelar",
        allowDeviceCredential: Boolean = true,
        onResult: (BiometricResult) -> Unit
    ) {
        val availability = checkAvailability(activity, allowDeviceCredential)
        if (availability != BiometricAvailability.AVAILABLE) {
            onResult(
                BiometricResult.Error(
                    code = BiometricPrompt.ERROR_HW_NOT_PRESENT,
                    message = when (availability) {
                        BiometricAvailability.NO_HARDWARE -> "Este dispositivo no cuenta con biometría"
                        BiometricAvailability.NOT_ENROLLED -> "No hay biometría ni bloqueo de pantalla configurado"
                        else -> "Autenticación biométrica no disponible"
                    }
                )
            )
            return
        }

        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                onResult(BiometricResult.Success)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                if (
                    errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                    errorCode == BiometricPrompt.ERROR_CANCELED
                ) {
                    onResult(BiometricResult.Cancelled)
                } else {
                    onResult(BiometricResult.Error(errorCode, errString.toString()))
                }
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                // Framework keeps prompt open and shows retry feedback automatically.
            }
        }

        val prompt = BiometricPrompt(activity, executor, callback)
        val authenticators = allowedAuthenticators(allowDeviceCredential)
        val promptInfoBuilder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(authenticators)

        if (!allowDeviceCredential) {
            promptInfoBuilder.setNegativeButtonText(negativeButtonText)
        }

        runCatching {
            prompt.authenticate(promptInfoBuilder.build())
        }.onFailure { throwable ->
            onResult(
                BiometricResult.Error(
                    code = BiometricPrompt.ERROR_UNABLE_TO_PROCESS,
                    message = throwable.message ?: "No se pudo iniciar la autenticación biométrica"
                )
            )
        }
    }
}

/**
 * Unwraps a [Context] chain to locate the hosting [FragmentActivity] for [BiometricHelper].
 */
fun Context.findFragmentActivity(): FragmentActivity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is FragmentActivity) return current
        current = current.baseContext
    }
    return current as? FragmentActivity
}
