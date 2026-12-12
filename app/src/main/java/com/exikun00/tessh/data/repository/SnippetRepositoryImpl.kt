package com.exikun00.tessh.data.repository

import com.exikun00.tessh.data.local.dao.SnippetDao
import com.exikun00.tessh.data.local.dao.SyncDao
import com.exikun00.tessh.data.local.entity.CommandSnippetEntity
import com.exikun00.tessh.data.local.entity.SyncTombstoneEntity
import com.exikun00.tessh.data.mapper.toDomain
import com.exikun00.tessh.domain.model.CommandSnippet
import com.exikun00.tessh.domain.repository.SnippetRepository
import com.exikun00.tessh.domain.sync.SyncEntityType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SnippetRepositoryImpl @Inject constructor(
    private val snippetDao: SnippetDao,
    private val syncDao: SyncDao
) : SnippetRepository {

    override fun observeSnippets(): Flow<List<CommandSnippet>> =
        snippetDao.observeSnippets().map { list ->
            list.map { it.toDomain() }
        }

    override suspend fun addSnippet(label: String, command: String): CommandSnippet {
        val nextSortOrder = snippetDao.getMaxSortOrder() + 1
        val now = System.currentTimeMillis()
        val entity = CommandSnippetEntity(
            id = UUID.randomUUID().toString(),
            label = label.trim(),
            command = command.trim(),
            sortOrder = nextSortOrder,
            updatedAt = now
        )
        snippetDao.insertSnippet(entity)
        syncDao.deleteTombstone(SyncEntityType.SNIPPET, entity.id)
        return entity.toDomain()
    }

    override suspend fun deleteSnippet(snippetId: String) {
        val existing = snippetDao.getSnippetById(snippetId)
        snippetDao.deleteSnippet(snippetId)
        if (existing != null) {
            syncDao.upsertTombstone(
                SyncTombstoneEntity(
                    entityType = SyncEntityType.SNIPPET,
                    entityId = snippetId,
                    displayName = existing.label,
                    deletedAt = System.currentTimeMillis()
                )
            )
        }
    }
}
