package com.exikun00.tessh.data.sync

import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.exikun00.tessh.data.local.dao.SyncDao
import com.exikun00.tessh.data.local.entity.SyncPeerEntity
import com.exikun00.tessh.domain.sync.SyncDeviceIdentity
import com.exikun00.tessh.domain.sync.SyncPeerSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

interface SyncMetadataStore {
    fun observeIdentity(): Flow<SyncDeviceIdentity>
    suspend fun getOrCreateIdentity(): SyncDeviceIdentity
    suspend fun setDeviceName(name: String)
    fun observePeers(): Flow<List<SyncPeerSummary>>
    suspend fun getPeer(peerDeviceId: String): SyncPeerSummary?
    suspend fun recordPeerSync(peer: SyncPeerSummary)
}

@Singleton
class SyncMetadataRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val syncDao: SyncDao
) : SyncMetadataStore {

    override fun observeIdentity(): Flow<SyncDeviceIdentity> =
        dataStore.data
            .catch { exception ->
                if (exception is IOException) emit(emptyPreferences()) else throw exception
            }
            .map { prefs ->
                val id = prefs[KEY_DEVICE_ID].orEmpty()
                val name = prefs[KEY_DEVICE_NAME]?.takeIf { it.isNotBlank() } ?: defaultDeviceName()
                SyncDeviceIdentity(deviceId = id, deviceName = name)
            }

    override suspend fun getOrCreateIdentity(): SyncDeviceIdentity {
        val current = observeIdentity().first()
        if (current.deviceId.isNotBlank()) return current

        val generatedId = UUID.randomUUID().toString()
        val defaultName = current.deviceName.ifBlank { defaultDeviceName() }
        dataStore.edit { prefs ->
            if (prefs[KEY_DEVICE_ID].isNullOrBlank()) {
                prefs[KEY_DEVICE_ID] = generatedId
            }
            if (prefs[KEY_DEVICE_NAME].isNullOrBlank()) {
                prefs[KEY_DEVICE_NAME] = defaultName
            }
        }
        val persisted = observeIdentity().first()
        return SyncDeviceIdentity(
            deviceId = persisted.deviceId.ifBlank { generatedId },
            deviceName = persisted.deviceName.ifBlank { defaultName }
        )
    }

    override suspend fun setDeviceName(name: String) {
        val trimmed = name.trim().take(40)
        if (trimmed.isEmpty()) return
        dataStore.edit { prefs ->
            prefs[KEY_DEVICE_NAME] = trimmed
        }
    }

    override fun observePeers(): Flow<List<SyncPeerSummary>> =
        syncDao.observePeers().map { list ->
            list.map {
                SyncPeerSummary(
                    peerDeviceId = it.peerDeviceId,
                    peerDeviceName = it.peerDeviceName,
                    lastSyncAt = it.lastSyncAt,
                    lastSyncPlanHash = it.lastSyncPlanHash
                )
            }
        }

    override suspend fun getPeer(peerDeviceId: String): SyncPeerSummary? =
        syncDao.getPeer(peerDeviceId)?.let {
            SyncPeerSummary(
                peerDeviceId = it.peerDeviceId,
                peerDeviceName = it.peerDeviceName,
                lastSyncAt = it.lastSyncAt,
                lastSyncPlanHash = it.lastSyncPlanHash
            )
        }

    override suspend fun recordPeerSync(peer: SyncPeerSummary) {
        syncDao.upsertPeer(
            SyncPeerEntity(
                peerDeviceId = peer.peerDeviceId,
                peerDeviceName = peer.peerDeviceName,
                lastSyncAt = peer.lastSyncAt,
                lastSyncPlanHash = peer.lastSyncPlanHash
            )
        )
    }

    private fun defaultDeviceName(): String {
        val manufacturer = runCatching { Build.MANUFACTURER }.getOrNull().orEmpty().trim()
        val model = runCatching { Build.MODEL }.getOrNull().orEmpty().trim()
        return when {
            model.isBlank() -> "Dispositivo Tessh"
            manufacturer.isNotBlank() && !model.startsWith(manufacturer, ignoreCase = true) ->
                "${manufacturer.replaceFirstChar { it.uppercaseChar() }} $model"
            else -> model
        }.take(40)
    }

    companion object {
        private val KEY_DEVICE_ID = stringPreferencesKey("sync_local_device_id")
        private val KEY_DEVICE_NAME = stringPreferencesKey("sync_local_device_name")
    }
}
