package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface RepositoryDao {
    @Query("SELECT * FROM repositories ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<RepositoryEntity>>

    @Query("SELECT * FROM repositories ORDER BY createdAt DESC")
    suspend fun getAllOnce(): List<RepositoryEntity>

    @Query("SELECT * FROM repositories WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): RepositoryEntity?

    @Query("SELECT * FROM repositories WHERE autoSyncEnabled = 1")
    suspend fun getAutoSyncRepos(): List<RepositoryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(repo: RepositoryEntity)

    @Update
    suspend fun update(repo: RepositoryEntity)

    @Query(
        "UPDATE repositories SET linkedFolderUri = :uri, linkedFolderName = :name, autoCommitOnSync = :autoCommit, lastFolderSyncAt = :lastFolderSyncAt WHERE id = :id",
    )
    suspend fun updateLinkedFolder(
        id: String,
        uri: String,
        name: String,
        autoCommit: Boolean,
        lastFolderSyncAt: Long,
    )

    @Query(
        "UPDATE repositories SET lastSyncStatus = :status WHERE id = :id",
    )
    suspend fun updateSyncStatus(id: String, status: String)

    @Query(
        "UPDATE repositories SET currentBranch = :branch, hasLfsFilter = :hasLfs, hasCryptFilter = :hasCrypt WHERE id = :id",
    )
    suspend fun updateRepoMetadata(id: String, branch: String, hasLfs: Boolean, hasCrypt: Boolean)

    @Query("UPDATE repositories SET currentBranch = :branch WHERE id = :id")
    suspend fun updateBranch(id: String, branch: String)

    @Query("DELETE FROM repositories WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface SyncLogDao {
    @Query("SELECT * FROM sync_logs ORDER BY timestamp DESC LIMIT 100")
    fun observeRecent(): Flow<List<SyncLogEntity>>

    @Query("SELECT * FROM sync_logs WHERE repoId = :repoId ORDER BY timestamp DESC LIMIT 40")
    fun observeForRepo(repoId: String): Flow<List<SyncLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: SyncLogEntity)

    @Query("DELETE FROM sync_logs WHERE repoId = :repoId")
    suspend fun clearForRepo(repoId: String)
}

@Dao
interface AiProviderDao {
    @Query("SELECT * FROM ai_providers ORDER BY isBuiltIn DESC, name ASC")
    fun observeAll(): Flow<List<AiProviderEntity>>

    @Query("SELECT * FROM ai_providers WHERE isActive = 1 LIMIT 1")
    suspend fun getActiveOnce(): AiProviderEntity?

    @Query("SELECT * FROM ai_providers")
    suspend fun getAllOnce(): List<AiProviderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(provider: AiProviderEntity)

    @Query("UPDATE ai_providers SET isActive = CASE WHEN id = :id THEN 1 ELSE 0 END")
    suspend fun setActive(id: String)

    @Query("DELETE FROM ai_providers WHERE id = :id AND isBuiltIn = 0")
    suspend fun deleteCustom(id: String)
}

@Dao
interface LocalModelDao {
    @Query("SELECT * FROM local_models ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<LocalModelEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(model: LocalModelEntity)

    @Query("DELETE FROM local_models WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Dao
interface SshKeyDao {
    @Query("SELECT * FROM ssh_keys ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<SshKeyEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(key: SshKeyEntity)

    @Query("DELETE FROM ssh_keys WHERE id = :id")
    suspend fun deleteById(id: String)
}
