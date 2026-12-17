package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        RepositoryEntity::class,
        SyncLogEntity::class,
        AiProviderEntity::class,
        LocalModelEntity::class,
        SshKeyEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun repositoryDao(): RepositoryDao
    abstract fun syncLogDao(): SyncLogDao
    abstract fun aiProviderDao(): AiProviderDao
    abstract fun localModelDao(): LocalModelDao
    abstract fun sshKeyDao(): SshKeyDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE repositories ADD COLUMN linkedFolderUri TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE repositories ADD COLUMN linkedFolderName TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE repositories ADD COLUMN autoCommitOnSync INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE repositories ADD COLUMN lastFolderSyncAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "gitnconnect.db",
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
