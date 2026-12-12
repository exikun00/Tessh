package com.exikun00.tessh.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.exikun00.tessh.data.local.dao.HostDao
import com.exikun00.tessh.data.local.dao.KnownHostDao
import com.exikun00.tessh.data.local.dao.SnippetDao
import com.exikun00.tessh.data.local.dao.SshKeyDao
import com.exikun00.tessh.data.local.dao.SyncDao
import com.exikun00.tessh.data.local.entity.AlternativeAddressEntity
import com.exikun00.tessh.data.local.entity.CommandSnippetEntity
import com.exikun00.tessh.data.local.entity.HostEntity
import com.exikun00.tessh.data.local.entity.KnownHostEntity
import com.exikun00.tessh.data.local.entity.SshKeyEntity
import com.exikun00.tessh.data.local.entity.SyncPeerEntity
import com.exikun00.tessh.data.local.entity.SyncTombstoneEntity

@Database(
    entities = [
        HostEntity::class,
        AlternativeAddressEntity::class,
        CommandSnippetEntity::class,
        SshKeyEntity::class,
        KnownHostEntity::class,
        SyncPeerEntity::class,
        SyncTombstoneEntity::class
    ],
    version = 2,
    exportSchema = false
)
@TypeConverters(TesshTypeConverters::class)
abstract class TesshDatabase : RoomDatabase() {

    abstract fun hostDao(): HostDao
    abstract fun snippetDao(): SnippetDao
    abstract fun sshKeyDao(): SshKeyDao
    abstract fun knownHostDao(): KnownHostDao
    abstract fun syncDao(): SyncDao

    companion object {
        const val DATABASE_NAME = "tessh.db"

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE hosts ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE hosts ADD COLUMN passwordUpdatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE ssh_keys ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE command_snippets ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_peers` (
                        `peerDeviceId` TEXT NOT NULL,
                        `peerDeviceName` TEXT NOT NULL,
                        `lastSyncAt` INTEGER NOT NULL,
                        `lastSyncPlanHash` TEXT NOT NULL,
                        PRIMARY KEY(`peerDeviceId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `sync_tombstones` (
                        `entityType` TEXT NOT NULL,
                        `entityId` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `deletedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`entityType`, `entityId`)
                    )
                    """.trimIndent()
                )
            }
        }

        /**
         * Exactly 3 default terminal command snippets preloaded on first database creation.
         */
        val DEFAULT_SNIPPETS: List<CommandSnippetEntity> = listOf(
            CommandSnippetEntity(
                id = "default_clear",
                label = "clear",
                command = "clear",
                sortOrder = 0
            ),
            CommandSnippetEntity(
                id = "default_htop",
                label = "htop",
                command = "htop",
                sortOrder = 1
            ),
            CommandSnippetEntity(
                id = "default_ls",
                label = "ls",
                command = "ls -la",
                sortOrder = 2
            )
        )

        val PrepopulateCallback: Callback = object : Callback() {
            override fun onCreate(db: SupportSQLiteDatabase) {
                super.onCreate(db)
                prepopulateDefaultSnippets(db)
            }
        }

        internal fun prepopulateDefaultSnippets(db: SupportSQLiteDatabase) {
            db.beginTransaction()
            try {
                for (snippet in DEFAULT_SNIPPETS) {
                    db.execSQL(
                        """
                        INSERT OR IGNORE INTO command_snippets (id, label, command, sortOrder, updatedAt)
                        VALUES (?, ?, ?, ?, ?)
                        """.trimIndent(),
                        arrayOf<Any>(snippet.id, snippet.label, snippet.command, snippet.sortOrder, snippet.updatedAt)
                    )
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }
}
