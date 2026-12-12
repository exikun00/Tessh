package com.exikun00.tessh.di

import android.content.Context
import com.exikun00.tessh.core.sync.network.NsdSyncDiscoveryService
import com.exikun00.tessh.core.sync.network.TcpSyncTransportFactory
import com.exikun00.tessh.data.sync.BiometricCapabilityChecker
import com.exikun00.tessh.data.sync.RoomSyncTransactionRunner
import com.exikun00.tessh.data.sync.SyncMergeApplier
import com.exikun00.tessh.data.sync.SyncMetadataRepository
import com.exikun00.tessh.data.sync.SyncMetadataStore
import com.exikun00.tessh.data.sync.SyncPlanApplier
import com.exikun00.tessh.data.sync.SyncSnapshotBuilder
import com.exikun00.tessh.data.sync.SyncSnapshotProvider
import com.exikun00.tessh.data.sync.SyncTransactionRunner
import com.exikun00.tessh.domain.sync.SyncDiscoveryService
import com.exikun00.tessh.domain.sync.SyncTransportFactory
import com.exikun00.tessh.ui.components.BiometricAvailability
import com.exikun00.tessh.ui.components.BiometricHelper
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class SyncModule {

    @Binds
    @Singleton
    abstract fun bindSyncTransportFactory(impl: TcpSyncTransportFactory): SyncTransportFactory

    @Binds
    @Singleton
    abstract fun bindSyncDiscoveryService(impl: NsdSyncDiscoveryService): SyncDiscoveryService

    @Binds
    @Singleton
    abstract fun bindSyncMetadataStore(impl: SyncMetadataRepository): SyncMetadataStore

    @Binds
    @Singleton
    abstract fun bindSyncSnapshotProvider(impl: SyncSnapshotBuilder): SyncSnapshotProvider

    @Binds
    @Singleton
    abstract fun bindSyncTransactionRunner(impl: RoomSyncTransactionRunner): SyncTransactionRunner

    @Binds
    @Singleton
    abstract fun bindSyncPlanApplier(impl: SyncMergeApplier): SyncPlanApplier

    companion object {
        @Provides
        @Singleton
        fun provideBiometricCapabilityChecker(
            @ApplicationContext context: Context
        ): BiometricCapabilityChecker = object : BiometricCapabilityChecker {
            override fun isDeviceBiometricAvailable(): Boolean =
                BiometricHelper.checkAvailability(context, allowDeviceCredential = true) ==
                    BiometricAvailability.AVAILABLE
        }
    }
}
