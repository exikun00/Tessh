package com.exikun00.tessh.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.exikun00.tessh.data.local.entity.CommandSnippetEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SnippetDao {

    @Query("SELECT * FROM command_snippets ORDER BY sortOrder ASC")
    fun observeSnippets(): Flow<List<CommandSnippetEntity>>

    @Query("SELECT * FROM command_snippets ORDER BY sortOrder ASC")
    suspend fun getAllSnippets(): List<CommandSnippetEntity>

    @Query("SELECT * FROM command_snippets WHERE id = :snippetId LIMIT 1")
    suspend fun getSnippetById(snippetId: String): CommandSnippetEntity?

    @Query("SELECT COALESCE(MAX(sortOrder), -1) FROM command_snippets")
    suspend fun getMaxSortOrder(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSnippet(snippet: CommandSnippetEntity)

    @Query("DELETE FROM command_snippets WHERE id = :snippetId")
    suspend fun deleteSnippet(snippetId: String)
}
