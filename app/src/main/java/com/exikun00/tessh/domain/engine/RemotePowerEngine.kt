package com.exikun00.tessh.domain.engine

import com.exikun00.tessh.domain.model.AppSettings
import com.exikun00.tessh.domain.model.AuthCredentials
import com.exikun00.tessh.domain.model.HostConfig
import com.exikun00.tessh.domain.model.TesshResult

interface RemotePowerEngine {
    suspend fun powerOnHost(
        host: HostConfig,
        settings: AppSettings,
        parentCredentialsOverride: AuthCredentials? = null
    ): TesshResult<Unit>

    suspend fun waitForHostOnline(
        host: HostConfig,
        settings: AppSettings
    ): TesshResult<Unit>
}
