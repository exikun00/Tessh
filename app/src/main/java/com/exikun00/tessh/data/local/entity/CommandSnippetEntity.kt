package com.exikun00.tessh.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "command_snippets")
data class CommandSnippetEntity(
    @PrimaryKey val id: String,
    val label: String,
    val command: String,
    val sortOrder: Int,
    val updatedAt: Long = 0L
)
