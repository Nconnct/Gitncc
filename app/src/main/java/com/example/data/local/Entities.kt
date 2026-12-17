package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class AuthType {
    NONE,
    HTTPS_TOKEN,
    SSH_KEY,
    OAUTH_PKCE
}

enum class SyncStatus {
    IDLE,
    SYNCING,
    SUCCESS,
    ERROR,
    CONFLICT
}

enum class AiProviderType {
    OFFLINE_ANALYZER,
    LOCAL_OPENAI_SERVER,
    OPENAI,
    ANTHROPIC,
    GOOGLE_GEMINI
}

@Entity(tableName = "repositories")
data class RepositoryEntity(
    @PrimaryKey val id: String,
    val name: String,
    val remoteUrl: String,
    val localPath: String,
    val currentBranch: String = "main",
    val authType: String = AuthType.NONE.name,
    val username: String = "",
    val credentialRef: String = "",
    val autoSyncEnabled: Boolean = false,
    val syncIntervalMinutes: Int = 30,
    val wifiOnly: Boolean = true,
    val syncSubmodules: Boolean = false,
    val lastSyncStatus: String = SyncStatus.IDLE.name,
    val lastSyncMessage: String = "Ready",
    val lastSyncedAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val hasLfsFilter: Boolean = false,
    val hasCryptFilter: Boolean = false,
    val linkedFolderUri: String = "",
    val linkedFolderName: String = "",
    val autoCommitOnSync: Boolean = true,
    val lastFolderSyncAt: Long = 0L
)

@Entity(tableName = "sync_logs")
data class SyncLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val repoId: String,
    val repoName: String,
    val operation: String,
    val status: String,
    val message: String,
    val filesChanged: Int = 0,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "ai_providers")
data class AiProviderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val providerType: String,
    val baseUrl: String,
    val modelName: String,
    val apiKeyRef: String = "",
    val contextLimit: Int = 8192,
    val isActive: Boolean = false,
    val isBuiltIn: Boolean = false
)

@Entity(tableName = "local_models")
data class LocalModelEntity(
    @PrimaryKey val id: String,
    val name: String,
    val filePath: String,
    val fileSizeBytes: Long,
    val architecture: String,
    val quantization: String,
    val contextLength: Int,
    val tensorCount: Long,
    val isValidGguf: Boolean,
    val addedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "ssh_keys")
data class SshKeyEntity(
    @PrimaryKey val id: String,
    val label: String,
    val algorithm: String,
    val publicKey: String,
    val privateKeyPath: String,
    val createdAt: Long = System.currentTimeMillis()
)
