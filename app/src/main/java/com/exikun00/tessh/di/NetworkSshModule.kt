package com.exikun00.tessh.di

import com.exikun00.tessh.core.network.ssh.SshSessionManagerImpl
import com.exikun00.tessh.core.network.telemetry.HostMonitorManagerImpl
import com.exikun00.tessh.core.network.telemetry.RemotePowerEngineImpl
import com.exikun00.tessh.core.network.wol.WolEngineImpl
import com.exikun00.tessh.domain.engine.HostMonitorManager
import com.exikun00.tessh.domain.engine.RemotePowerEngine
import com.exikun00.tessh.domain.engine.SessionServiceController
import com.exikun00.tessh.domain.engine.SshSessionManager
import com.exikun00.tessh.domain.engine.WolEngine
import com.exikun00.tessh.service.SessionServiceControllerImpl
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class NetworkSshModule {

    @Binds
    @Singleton
    abstract fun bindSshSessionManager(
        impl: SshSessionManagerImpl
    ): SshSessionManager

    @Binds
    @Singleton
    abstract fun bindWolEngine(
        impl: WolEngineImpl
    ): WolEngine

    @Binds
    @Singleton
    abstract fun bindRemotePowerEngine(
        impl: RemotePowerEngineImpl
    ): RemotePowerEngine

    @Binds
    @Singleton
    abstract fun bindHostMonitorManager(
        impl: HostMonitorManagerImpl
    ): HostMonitorManager

    @Binds
    @Singleton
    abstract fun bindSessionServiceController(
        impl: SessionServiceControllerImpl
    ): SessionServiceController
}
