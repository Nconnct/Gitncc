package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        RepositoryEntity::class,
        SyncLogEntity::class,
        AiProviderEntity::class,
        LocalModelEntity::class,
        SshKeyEntity::class,
    ],
    version = 1,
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

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "gitnconnect.db",
                ).build().also { INSTANCE = it }
            }
        }
    }
}
