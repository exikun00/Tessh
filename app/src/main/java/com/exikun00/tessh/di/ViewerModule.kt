package com.exikun00.tessh.di

import com.exikun00.tessh.core.network.viewer.DefaultRemoteDisplayClientFactory
import com.exikun00.tessh.core.network.viewer.JniSpiceNativeBridge
import com.exikun00.tessh.core.network.viewer.RemoteDisplayClientFactory
import com.exikun00.tessh.core.network.viewer.SpiceNativeBridge
import com.exikun00.tessh.core.network.viewer.ViewerSessionManagerImpl
import com.exikun00.tessh.domain.engine.ViewerSessionManager
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class ViewerModule {

    @Binds
    @Singleton
    abstract fun bindViewerSessionManager(
        impl: ViewerSessionManagerImpl
    ): ViewerSessionManager

    @Binds
    @Singleton
    abstract fun bindRemoteDisplayClientFactory(
        impl: DefaultRemoteDisplayClientFactory
    ): RemoteDisplayClientFactory

    @Binds
    @Singleton
    abstract fun bindSpiceNativeBridge(
        impl: JniSpiceNativeBridge
    ): SpiceNativeBridge
}
