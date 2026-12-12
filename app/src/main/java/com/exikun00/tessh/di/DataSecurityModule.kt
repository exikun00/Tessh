package com.exikun00.tessh.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Room
import com.exikun00.tessh.core.security.SecureVaultImpl
import com.exikun00.tessh.core.security.SshKeyGeneratorImpl
import com.exikun00.tessh.data.local.TesshDatabase
import com.exikun00.tessh.data.local.dao.HostDao
import com.exikun00.tessh.data.local.dao.KnownHostDao
import com.exikun00.tessh.data.local.dao.SnippetDao
import com.exikun00.tessh.data.local.dao.SshKeyDao
import com.exikun00.tessh.data.local.dao.SyncDao
import com.exikun00.tessh.data.repository.HostRepositoryImpl
import com.exikun00.tessh.data.repository.KnownHostRepositoryImpl
import com.exikun00.tessh.data.repository.SettingsRepositoryImpl
import com.exikun00.tessh.data.repository.SnippetRepositoryImpl
import com.exikun00.tessh.data.repository.SshKeyRepositoryImpl
import com.exikun00.tessh.domain.repository.HostRepository
import com.exikun00.tessh.domain.repository.KnownHostRepository
import com.exikun00.tessh.domain.repository.SettingsRepository
import com.exikun00.tessh.domain.repository.SnippetRepository
import com.exikun00.tessh.domain.repository.SshKeyRepository
import com.exikun00.tessh.domain.security.SecureVault
import com.exikun00.tessh.domain.security.SshKeyGenerator
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

private const val SETTINGS_DATASTORE_NAME = "tessh_settings"

private val Context.tesshSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = SETTINGS_DATASTORE_NAME
)

@Module
@InstallIn(SingletonComponent::class)
abstract class DataSecurityModule {

    @Binds
    @Singleton
    abstract fun bindSecureVault(impl: SecureVaultImpl): SecureVault

    @Binds
    @Singleton
    abstract fun bindSshKeyGenerator(impl: SshKeyGeneratorImpl): SshKeyGenerator

    @Binds
    @Singleton
    abstract fun bindHostRepository(impl: HostRepositoryImpl): HostRepository

    @Binds
    @Singleton
    abstract fun bindSnippetRepository(impl: SnippetRepositoryImpl): SnippetRepository

    @Binds
    @Singleton
    abstract fun bindSshKeyRepository(impl: SshKeyRepositoryImpl): SshKeyRepository

    @Binds
    @Singleton
    abstract fun bindKnownHostRepository(impl: KnownHostRepositoryImpl): KnownHostRepository

    @Binds
    @Singleton
    abstract fun bindSettingsRepository(impl: SettingsRepositoryImpl): SettingsRepository

    companion object {

        @Provides
        @Singleton
        fun provideTesshDatabase(
            @ApplicationContext context: Context
        ): TesshDatabase = Room.databaseBuilder(
            context,
            TesshDatabase::class.java,
            TesshDatabase.DATABASE_NAME
        )
            .addMigrations(TesshDatabase.MIGRATION_1_2)
            .addCallback(TesshDatabase.PrepopulateCallback)
            .build()

        @Provides
        @Singleton
        fun provideHostDao(database: TesshDatabase): HostDao = database.hostDao()

        @Provides
        @Singleton
        fun provideSnippetDao(database: TesshDatabase): SnippetDao = database.snippetDao()

        @Provides
        @Singleton
        fun provideSshKeyDao(database: TesshDatabase): SshKeyDao = database.sshKeyDao()

        @Provides
        @Singleton
        fun provideKnownHostDao(database: TesshDatabase): KnownHostDao = database.knownHostDao()

        @Provides
        @Singleton
        fun provideSyncDao(database: TesshDatabase): SyncDao = database.syncDao()

        @Provides
        @Singleton
        fun provideSettingsDataStore(
            @ApplicationContext context: Context
        ): DataStore<Preferences> = context.tesshSettingsDataStore
    }
}
