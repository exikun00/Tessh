package com.exikun00.tessh

import android.app.Application
import dagger.hilt.android.HiltAndroidApp
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.Security

@HiltAndroidApp
class TesshApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        registerBouncyCastleProvider()
    }

    private fun registerBouncyCastleProvider() {
        // Replace Android's stripped-down BC provider with full BouncyCastle so SSHJ and
        // SshKeyGenerator have native Ed25519/X25519/RSA/ECDSA support without shadowing
        // AndroidKeyStore or Conscrypt.
        Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
        Security.addProvider(BouncyCastleProvider())
    }
}
