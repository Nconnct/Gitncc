package com.example.data.local

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class BackupRepositoryDto(
    val id: String,
    val name: String,
    val remoteUrl: String,
    val currentBranch: String,
    val authType: String,
    val username: String,
    val autoSyncEnabled: Boolean,
    val syncIntervalMinutes: Int,
    val wifiOnly: Boolean,
    val syncSubmodules: Boolean,
    val linkedFolderUri: String = "",
    val linkedFolderName: String = "",
    val autoCommitOnSync: Boolean = true,
)

@Serializable
data class BackupAiProviderDto(
    val id: String,
    val name: String,
    val providerType: String,
    val baseUrl: String,
    val modelName: String,
    val contextLimit: Int,
    val isActive: Boolean,
)

@Serializable
data class GitNconnectBackupBundle(
    val schemaVersion: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val note: String = "Secrets (tokens/API keys) are excluded from backups for security.",
    val repositories: List<BackupRepositoryDto> = emptyList(),
    val aiProviders: List<BackupAiProviderDto> = emptyList(),
)

/**
 * Exports and imports all unlimited repository containers and AI provider configs
 * without any premium gating or repository count limits.
 */
object ConfigBackupManager {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun exportJson(
        repos: List<RepositoryEntity>,
        providers: List<AiProviderEntity>,
    ): String {
        val bundle = GitNconnectBackupBundle(
            repositories = repos.map {
                BackupRepositoryDto(
                    id = it.id,
                    name = it.name,
                    remoteUrl = it.remoteUrl,
                    currentBranch = it.currentBranch,
                    authType = it.authType,
                    username = it.username,
                    autoSyncEnabled = it.autoSyncEnabled,
                    syncIntervalMinutes = it.syncIntervalMinutes,
                    wifiOnly = it.wifiOnly,
                    syncSubmodules = it.syncSubmodules,
                    linkedFolderUri = it.linkedFolderUri,
                    linkedFolderName = it.linkedFolderName,
                    autoCommitOnSync = it.autoCommitOnSync,
                )
            },
            aiProviders = providers.filter { !it.isBuiltIn }.map {
                BackupAiProviderDto(
                    id = it.id,
                    name = it.name,
                    providerType = it.providerType,
                    baseUrl = it.baseUrl,
                    modelName = it.modelName,
                    contextLimit = it.contextLimit,
                    isActive = it.isActive,
                )
            },
        )
        return json.encodeToString(bundle)
    }

    fun parseJson(rawJson: String): GitNconnectBackupBundle {
        return json.decodeFromString<GitNconnectBackupBundle>(rawJson)
    }
}
