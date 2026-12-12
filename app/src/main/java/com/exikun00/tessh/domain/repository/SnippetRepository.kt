package com.exikun00.tessh.domain.repository

import com.exikun00.tessh.domain.model.CommandSnippet
import kotlinx.coroutines.flow.Flow

interface SnippetRepository {
    fun observeSnippets(): Flow<List<CommandSnippet>>
    suspend fun addSnippet(label: String, command: String): CommandSnippet
    suspend fun deleteSnippet(snippetId: String)
}
