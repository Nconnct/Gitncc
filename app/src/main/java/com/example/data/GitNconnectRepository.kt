package com.example.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.ai.AiStreamClient
import com.example.ai.AiStreamEvent
import com.example.ai.DeviceMemorySummary
import com.example.ai.GgufParser
import com.example.ai.LocalDiffIntelligence
import com.example.data.local.AiProviderEntity
import com.example.data.local.AiProviderType
import com.example.data.local.AppDatabase
import com.example.data.local.AppPreferences
import com.example.data.local.AuthType
import com.example.data.local.ConfigBackupManager
import com.example.data.local.LocalModelEntity
import com.example.data.local.RepositoryEntity
import com.example.data.local.SecretVault
import com.example.data.local.SshKeyEntity
import com.example.data.local.SyncLogEntity
import com.example.data.local.SyncStatus
import com.example.data.local.ThemeMode
import com.example.data.local.UserSettings
import com.example.git.GitBranchInfo
import com.example.git.GitCommitInfo
import com.example.git.GitEngine
import com.example.git.GitStatusSummary
import com.example.git.GitSyncResult
import com.example.git.RepoFileEntry
import com.example.git.SshKeyGenerator
import com.example.sync.SyncScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class GitNconnectRepository(private val context: Context) {
    private val db = AppDatabase.getInstance(context)
    private val repoDao = db.repositoryDao()
    private val syncLogDao = db.syncLogDao()
    private val aiProviderDao = db.aiProviderDao()
    private val localModelDao = db.localModelDao()
    private val sshKeyDao = db.sshKeyDao()

    val prefs = AppPreferences(context)
    val vault = SecretVault(context)
    val gitEngine = GitEngine()
    val aiClient = AiStreamClient()

    private val reposRootDir: File
        get() = File(context.filesDir, "repos").apply { if (!exists()) mkdirs() }

    private val modelsRootDir: File
        get() = File(context.filesDir, "gguf_models").apply { if (!exists()) mkdirs() }

    private val sshRootDir: File
        get() = File(context.filesDir, "ssh_keys").apply { if (!exists()) mkdirs() }

    val repositories: Flow<List<RepositoryEntity>> = repoDao.observeAll()
    val recentSyncLogs: Flow<List<SyncLogEntity>> = syncLogDao.observeRecent()
    val aiProviders: Flow<List<AiProviderEntity>> = aiProviderDao.observeAll()
    val localModels: Flow<List<LocalModelEntity>> = localModelDao.observeAll()
    val sshKeys: Flow<List<SshKeyEntity>> = sshKeyDao.observeAll()
    val settings: Flow<UserSettings> = prefs.settings

    suspend fun ensureDefaultsSeeded() {
        val existing = aiProviderDao.getAllOnce()
        if (existing.isEmpty()) {
            val defaults = listOf(
                AiProviderEntity(
                    id = "builtin_offline",
                    name = "Offline Diff Analyzer",
                    providerType = AiProviderType.OFFLINE_ANALYZER.name,
                    baseUrl = "",
                    modelName = "on-device-heuristic-v1",
                    contextLimit = 16384,
                    isActive = true,
                    isBuiltIn = true,
                ),
                AiProviderEntity(
                    id = "builtin_local_server",
                    name = "Local GGUF / llama.cpp Server",
                    providerType = AiProviderType.LOCAL_OPENAI_SERVER.name,
                    baseUrl = "http://127.0.0.1:8080/v1",
                    modelName = "local-model",
                    contextLimit = 8192,
                    isActive = false,
                    isBuiltIn = true,
                ),
                AiProviderEntity(
                    id = "builtin_openai",
                    name = "OpenAI (BYO Key)",
                    providerType = AiProviderType.OPENAI.name,
                    baseUrl = "https://api.openai.com/v1",
                    modelName = "gpt-4o-mini",
                    apiKeyRef = "ai_key_builtin_openai",
                    contextLimit = 16384,
                    isActive = false,
                    isBuiltIn = true,
                ),
                AiProviderEntity(
                    id = "builtin_anthropic",
                    name = "Anthropic Claude (BYO Key)",
                    providerType = AiProviderType.ANTHROPIC.name,
                    baseUrl = "https://api.anthropic.com",
                    modelName = "claude-3-5-haiku-latest",
                    apiKeyRef = "ai_key_builtin_anthropic",
                    contextLimit = 16384,
                    isActive = false,
                    isBuiltIn = true,
                ),
                AiProviderEntity(
                    id = "builtin_google",
                    name = "Google Gemini (BYO Key)",
                    providerType = AiProviderType.GOOGLE_GEMINI.name,
                    baseUrl = "https://generativelanguage.googleapis.com",
                    modelName = "gemini-2.5-flash",
                    apiKeyRef = "ai_key_builtin_google",
                    contextLimit = 32768,
                    isActive = false,
                    isBuiltIn = true,
                ),
            )
            defaults.forEach { aiProviderDao.upsert(it) }
        }
    }

    suspend fun initLocalRepository(
        name: String,
        defaultBranch: String,
        remoteUrl: String,
        username: String,
        token: String,
        autoSync: Boolean,
        intervalMinutes: Int,
        wifiOnly: Boolean,
    ): RepositoryEntity {
        val cleanName = name.trim().ifEmpty { "untitled-repo" }
        val id = UUID.randomUUID().toString()
        val dir = File(reposRootDir, id)
        val userSettings = prefs.settings.first()
        val status = gitEngine.initRepository(
            repoDir = dir,
            repoName = cleanName,
            defaultBranch = defaultBranch,
            createInitialCommit = true,
            authorName = userSettings.authorName,
            authorEmail = userSettings.authorEmail,
            remoteUrl = remoteUrl,
        )

        val credRef = if (token.isNotBlank()) "repo_token_$id" else ""
        if (credRef.isNotBlank()) vault.putSecret(credRef, token)

        val entity = RepositoryEntity(
            id = id,
            name = cleanName,
            remoteUrl = remoteUrl.trim(),
            localPath = dir.absolutePath,
            currentBranch = status.currentBranch,
            authType = if (token.isNotBlank()) AuthType.HTTPS_TOKEN.name else AuthType.NONE.name,
            username = username.trim(),
            credentialRef = credRef,
            autoSyncEnabled = autoSync,
            syncIntervalMinutes = intervalMinutes,
            wifiOnly = wifiOnly,
            lastSyncStatus = SyncStatus.SUCCESS.name,
            lastSyncMessage = "Initialized locally",
            lastSyncedAt = System.currentTimeMillis(),
            hasLfsFilter = status.hasLfsFilter,
            hasCryptFilter = status.hasCryptFilter,
        )
        repoDao.upsert(entity)
        syncLogDao.insert(
            SyncLogEntity(
                repoId = id,
                repoName = cleanName,
                operation = "INIT",
                status = SyncStatus.SUCCESS.name,
                message = "Initialized local repository on branch ${status.currentBranch}",
            ),
        )
        SyncScheduler.scheduleRepoPeriodicSync(context, entity)
        return entity
    }

    suspend fun cloneRemoteRepository(
        name: String,
        remoteUrl: String,
        username: String,
        token: String,
        autoSync: Boolean,
        intervalMinutes: Int,
        wifiOnly: Boolean,
        syncSubmodules: Boolean,
        onProgress: (String) -> Unit,
    ): RepositoryEntity {
        val cleanUrl = remoteUrl.trim()
        require(cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
            "Use an HTTPS or HTTP repository URL (SSH remote transport is configured via public key export; HTTPS + token is supported for direct clone)."
        }
        val inferredName = name.trim().ifEmpty {
            cleanUrl.substringAfterLast('/').removeSuffix(".git").ifEmpty { "cloned-repo" }
        }
        val id = UUID.randomUUID().toString()
        val dir = File(reposRootDir, id)
        val status = gitEngine.cloneRepository(
            remoteUrl = cleanUrl,
            repoDir = dir,
            username = username.trim(),
            token = token,
            syncSubmodules = syncSubmodules,
            onProgress = onProgress,
        )

        val credRef = if (token.isNotBlank()) "repo_token_$id" else ""
        if (credRef.isNotBlank()) vault.putSecret(credRef, token)

        val entity = RepositoryEntity(
            id = id,
            name = inferredName,
            remoteUrl = cleanUrl,
            localPath = dir.absolutePath,
            currentBranch = status.currentBranch,
            authType = if (token.isNotBlank()) AuthType.HTTPS_TOKEN.name else AuthType.NONE.name,
            username = username.trim(),
            credentialRef = credRef,
            autoSyncEnabled = autoSync,
            syncIntervalMinutes = intervalMinutes,
            wifiOnly = wifiOnly,
            syncSubmodules = syncSubmodules,
            lastSyncStatus = SyncStatus.SUCCESS.name,
            lastSyncMessage = "Cloned ${status.currentBranch}",
            lastSyncedAt = System.currentTimeMillis(),
            hasLfsFilter = status.hasLfsFilter,
            hasCryptFilter = status.hasCryptFilter,
        )
        repoDao.upsert(entity)
        syncLogDao.insert(
            SyncLogEntity(
                repoId = id,
                repoName = inferredName,
                operation = "CLONE",
                status = SyncStatus.SUCCESS.name,
                message = "Cloned from $cleanUrl",
            ),
        )
        SyncScheduler.scheduleRepoPeriodicSync(context, entity)
        return entity
    }

    suspend fun syncRepository(repoId: String): GitSyncResult {
        val repo = repoDao.getById(repoId) ?: return GitSyncResult(false, message = "Repository not found")
        repoDao.update(repo.copy(lastSyncStatus = SyncStatus.SYNCING.name))
        val token = vault.getSecret(repo.credentialRef)
        val result = runCatching {
            gitEngine.sync(File(repo.localPath), repo.username, token)
        }.getOrElse { err ->
            GitSyncResult(false, message = err.message ?: "Sync failed", currentBranch = repo.currentBranch)
        }

        val statusEnum = when {
            result.hasConflicts -> SyncStatus.CONFLICT
            result.success -> SyncStatus.SUCCESS
            else -> SyncStatus.ERROR
        }
        val freshStatus = runCatching { gitEngine.getStatus(File(repo.localPath)) }.getOrNull()
        repoDao.update(
            repo.copy(
                currentBranch = result.currentBranch,
                lastSyncStatus = statusEnum.name,
                lastSyncMessage = result.message,
                lastSyncedAt = System.currentTimeMillis(),
                hasLfsFilter = freshStatus?.hasLfsFilter ?: repo.hasLfsFilter,
                hasCryptFilter = freshStatus?.hasCryptFilter ?: repo.hasCryptFilter,
            ),
        )
        syncLogDao.insert(
            SyncLogEntity(
                repoId = repo.id,
                repoName = repo.name,
                operation = "SYNC",
                status = statusEnum.name,
                message = result.message,
                filesChanged = result.filesChanged,
            ),
        )
        return result
    }

    suspend fun pullRepository(repoId: String): GitSyncResult {
        val repo = repoDao.getById(repoId) ?: return GitSyncResult(false, message = "Repository not found")
        val token = vault.getSecret(repo.credentialRef)
        val result = runCatching {
            gitEngine.pull(File(repo.localPath), repo.username, token)
        }.getOrElse { err ->
            GitSyncResult(false, message = err.message ?: "Pull failed", currentBranch = repo.currentBranch)
        }
        val statusEnum = when {
            result.hasConflicts -> SyncStatus.CONFLICT
            result.success -> SyncStatus.SUCCESS
            else -> SyncStatus.ERROR
        }
        repoDao.update(
            repo.copy(
                currentBranch = result.currentBranch,
                lastSyncStatus = statusEnum.name,
                lastSyncMessage = result.message,
                lastSyncedAt = System.currentTimeMillis(),
            ),
        )
        syncLogDao.insert(
            SyncLogEntity(
                repoId = repo.id,
                repoName = repo.name,
                operation = "PULL",
                status = statusEnum.name,
                message = result.message,
            ),
        )
        return result
    }

    suspend fun pushRepository(repoId: String): GitSyncResult {
        val repo = repoDao.getById(repoId) ?: return GitSyncResult(false, message = "Repository not found")
        val token = vault.getSecret(repo.credentialRef)
        val result = runCatching {
            gitEngine.push(File(repo.localPath), repo.username, token)
        }.getOrElse { err ->
            GitSyncResult(false, message = err.message ?: "Push failed", currentBranch = repo.currentBranch)
        }
        val statusEnum = if (result.success) SyncStatus.SUCCESS else SyncStatus.ERROR
        repoDao.update(
            repo.copy(
                currentBranch = result.currentBranch,
                lastSyncStatus = statusEnum.name,
                lastSyncMessage = result.message,
                lastSyncedAt = System.currentTimeMillis(),
            ),
        )
        syncLogDao.insert(
            SyncLogEntity(
                repoId = repo.id,
                repoName = repo.name,
                operation = "PUSH",
                status = statusEnum.name,
                message = result.message,
                filesChanged = result.filesChanged,
            ),
        )
        return result
    }

    suspend fun updateRepoSyncSettings(
        repoId: String,
        autoSync: Boolean,
        intervalMinutes: Int,
        wifiOnly: Boolean,
        remoteUrl: String,
        username: String,
        newToken: String?,
    ) {
        val repo = repoDao.getById(repoId) ?: return
        val dir = File(repo.localPath)
        if (remoteUrl.trim() != repo.remoteUrl && dir.exists()) {
            runCatching { gitEngine.updateRemoteUrl(dir, remoteUrl) }
        }
        var credRef = repo.credentialRef
        if (newToken != null) {
            if (newToken.isBlank()) {
                vault.removeSecret(credRef)
                credRef = ""
            } else {
                if (credRef.isBlank()) credRef = "repo_token_${repo.id}"
                vault.putSecret(credRef, newToken)
            }
        }
        val updated = repo.copy(
            remoteUrl = remoteUrl.trim(),
            username = username.trim(),
            credentialRef = credRef,
            authType = if (credRef.isNotBlank()) AuthType.HTTPS_TOKEN.name else AuthType.NONE.name,
            autoSyncEnabled = autoSync,
            syncIntervalMinutes = intervalMinutes.coerceAtLeast(15),
            wifiOnly = wifiOnly,
        )
        repoDao.update(updated)
        SyncScheduler.scheduleRepoPeriodicSync(context, updated)
    }

    suspend fun deleteRepository(repoId: String) {
        val repo = repoDao.getById(repoId) ?: return
        SyncScheduler.cancelRepoPeriodicSync(context, repoId)
        vault.removeSecret(repo.credentialRef)
        withContext(Dispatchers.IO) {
            File(repo.localPath).deleteRecursively()
        }
        syncLogDao.clearForRepo(repoId)
        repoDao.deleteById(repoId)
    }

    suspend fun getRepository(repoId: String): RepositoryEntity? = repoDao.getById(repoId)

    suspend fun getStatus(repo: RepositoryEntity): GitStatusSummary {
        val status = gitEngine.getStatus(File(repo.localPath))
        if (status.currentBranch != repo.currentBranch ||
            status.hasLfsFilter != repo.hasLfsFilter ||
            status.hasCryptFilter != repo.hasCryptFilter
        ) {
            repoDao.update(
                repo.copy(
                    currentBranch = status.currentBranch,
                    hasLfsFilter = status.hasLfsFilter,
                    hasCryptFilter = status.hasCryptFilter,
                ),
            )
        }
        return status
    }

    suspend fun stageFile(repo: RepositoryEntity, path: String) =
        gitEngine.stageFile(File(repo.localPath), path)

    suspend fun stageAll(repo: RepositoryEntity) =
        gitEngine.stageAll(File(repo.localPath))

    suspend fun unstageFile(repo: RepositoryEntity, path: String) =
        gitEngine.unstageFile(File(repo.localPath), path)

    suspend fun commit(repo: RepositoryEntity, message: String): GitCommitInfo {
        val userSettings = prefs.settings.first()
        val info = gitEngine.commit(
            repoDir = File(repo.localPath),
            message = message,
            authorName = userSettings.authorName,
            authorEmail = userSettings.authorEmail,
        )
        syncLogDao.insert(
            SyncLogEntity(
                repoId = repo.id,
                repoName = repo.name,
                operation = "COMMIT",
                status = SyncStatus.SUCCESS.name,
                message = "${info.shortSha}: ${info.message.lines().firstOrNull().orEmpty()}",
            ),
        )
        return info
    }

    suspend fun getCommits(repo: RepositoryEntity): List<GitCommitInfo> =
        gitEngine.getCommitHistory(File(repo.localPath))

    suspend fun getWorkingDiff(repo: RepositoryEntity, path: String? = null): String =
        gitEngine.getWorkingTreeDiff(File(repo.localPath), path)

    suspend fun getCommitDiff(repo: RepositoryEntity, sha: String): String =
        gitEngine.getCommitDiff(File(repo.localPath), sha)

    suspend fun getBranches(repo: RepositoryEntity): List<GitBranchInfo> =
        gitEngine.getBranches(File(repo.localPath))

    suspend fun createBranch(repo: RepositoryEntity, name: String) {
        gitEngine.createBranch(File(repo.localPath), name, checkout = true)
        repoDao.update(repo.copy(currentBranch = name.trim()))
    }

    suspend fun checkoutBranch(repo: RepositoryEntity, shortName: String) {
        gitEngine.checkoutBranch(File(repo.localPath), shortName)
        val newBranch = shortName.removePrefix("origin/")
        repoDao.update(repo.copy(currentBranch = newBranch))
    }

    suspend fun listFiles(repo: RepositoryEntity, subPath: String): List<RepoFileEntry> =
        gitEngine.listFiles(File(repo.localPath), subPath)

    suspend fun readFile(repo: RepositoryEntity, path: String): String =
        gitEngine.readFileText(File(repo.localPath), path)

    suspend fun writeFile(repo: RepositoryEntity, path: String, content: String) =
        gitEngine.writeFileText(File(repo.localPath), path, content)

    suspend fun createFolder(repo: RepositoryEntity, path: String) =
        gitEngine.createFolder(File(repo.localPath), path)

    suspend fun deleteWorkspaceEntry(repo: RepositoryEntity, path: String) =
        gitEngine.deleteEntry(File(repo.localPath), path)

    // --- Backup & Restore (Unlimited Repositories, zero culling) ---

    suspend fun exportBackupJson(): String {
        val repos = repoDao.getAllOnce()
        val providers = aiProviderDao.getAllOnce()
        return ConfigBackupManager.exportJson(repos, providers)
    }

    suspend fun importBackupJson(rawJson: String): Int {
        val bundle = ConfigBackupManager.parseJson(rawJson)
        val userSettings = prefs.settings.first()
        var importedCount = 0
        for (dto in bundle.repositories) {
            val existing = repoDao.getById(dto.id)
            if (existing != null) continue
            val dir = File(reposRootDir, dto.id)
            if (!File(dir, ".git").exists()) {
                gitEngine.initRepository(
                    repoDir = dir,
                    repoName = dto.name,
                    defaultBranch = dto.currentBranch.ifBlank { "main" },
                    createInitialCommit = false,
                    authorName = userSettings.authorName,
                    authorEmail = userSettings.authorEmail,
                    remoteUrl = dto.remoteUrl,
                )
            }
            val entity = RepositoryEntity(
                id = dto.id,
                name = dto.name,
                remoteUrl = dto.remoteUrl,
                localPath = dir.absolutePath,
                currentBranch = dto.currentBranch,
                authType = AuthType.NONE.name,
                username = dto.username,
                autoSyncEnabled = dto.autoSyncEnabled,
                syncIntervalMinutes = dto.syncIntervalMinutes,
                wifiOnly = dto.wifiOnly,
                syncSubmodules = dto.syncSubmodules,
                lastSyncStatus = SyncStatus.IDLE.name,
                lastSyncMessage = "Restored from backup",
            )
            repoDao.upsert(entity)
            SyncScheduler.scheduleRepoPeriodicSync(context, entity)
            importedCount++
        }
        for (p in bundle.aiProviders) {
            aiProviderDao.upsert(
                AiProviderEntity(
                    id = p.id,
                    name = p.name,
                    providerType = p.providerType,
                    baseUrl = p.baseUrl,
                    modelName = p.modelName,
                    apiKeyRef = "ai_key_${p.id}",
                    contextLimit = p.contextLimit,
                    isActive = false,
                    isBuiltIn = false,
                ),
            )
        }
        return importedCount
    }

    // --- SSH Keys ---

    suspend fun generateSshKey(label: String): SshKeyEntity {
        val id = UUID.randomUUID().toString().take(8)
        val generated = SshKeyGenerator.generateRsaKeyPair(sshRootDir, id, label)
        val entity = SshKeyEntity(
            id = id,
            label = label.trim().ifEmpty { "GitNconnect Key" },
            algorithm = generated.algorithm,
            publicKey = generated.publicKeyOpenSsh,
            privateKeyPath = generated.privateKeyPemPath,
        )
        sshKeyDao.upsert(entity)
        return entity
    }

    suspend fun deleteSshKey(key: SshKeyEntity) {
        withContext(Dispatchers.IO) {
            File(key.privateKeyPath).delete()
            File(key.privateKeyPath + ".pub").delete()
        }
        sshKeyDao.deleteById(key.id)
    }

    // --- AI Providers & Local GGUF Models ---

    suspend fun setActiveAiProvider(id: String) = aiProviderDao.setActive(id)

    suspend fun updateAiProviderConfig(
        provider: AiProviderEntity,
        baseUrl: String,
        modelName: String,
        contextLimit: Int,
        newApiKey: String?,
    ) {
        var ref = provider.apiKeyRef
        if (newApiKey != null) {
            if (ref.isBlank()) ref = "ai_key_${provider.id}"
            vault.putSecret(ref, newApiKey.trim())
        }
        aiProviderDao.upsert(
            provider.copy(
                baseUrl = baseUrl.trim(),
                modelName = modelName.trim(),
                contextLimit = contextLimit.coerceIn(1024, 262144),
                apiKeyRef = ref,
            ),
        )
    }

    suspend fun addCustomAiProvider(
        name: String,
        baseUrl: String,
        modelName: String,
        apiKey: String,
        contextLimit: Int,
    ) {
        val id = "custom_${UUID.randomUUID().toString().take(8)}"
        val ref = "ai_key_$id"
        if (apiKey.isNotBlank()) vault.putSecret(ref, apiKey.trim())
        aiProviderDao.upsert(
            AiProviderEntity(
                id = id,
                name = name.trim().ifEmpty { "Custom OpenAI Endpoint" },
                providerType = AiProviderType.LOCAL_OPENAI_SERVER.name,
                baseUrl = baseUrl.trim(),
                modelName = modelName.trim().ifEmpty { "local-model" },
                apiKeyRef = ref,
                contextLimit = contextLimit.coerceIn(1024, 131072),
                isActive = false,
                isBuiltIn = false,
            ),
        )
    }

    suspend fun deleteCustomAiProvider(id: String) {
        vault.removeSecret("ai_key_$id")
        aiProviderDao.deleteCustom(id)
    }

    suspend fun testAiProvider(provider: AiProviderEntity): Result<String> {
        val key = vault.getSecret(provider.apiKeyRef)
        return aiClient.testConnection(provider, key)
    }

    fun hasAiKey(provider: AiProviderEntity): Boolean = vault.hasSecret(provider.apiKeyRef)

    suspend fun draftCommitMessage(repo: RepositoryEntity): String {
        val status = getStatus(repo)
        val diff = getWorkingDiff(repo)
        return LocalDiffIntelligence.generateCommitMessage(status, diff)
    }

    suspend fun streamAiPrompt(
        provider: AiProviderEntity,
        systemPrompt: String,
        userPrompt: String,
        repoStatus: GitStatusSummary?,
        repoDiff: String,
    ): Flow<AiStreamEvent> {
        val type = runCatching { AiProviderType.valueOf(provider.providerType) }
            .getOrDefault(AiProviderType.OFFLINE_ANALYZER)
        if (type == AiProviderType.OFFLINE_ANALYZER) {
            return kotlinx.coroutines.flow.flow {
                val reply = LocalDiffIntelligence.analyzeOffline(userPrompt, repoStatus, repoDiff)
                emit(AiStreamEvent.Token(reply))
                emit(AiStreamEvent.Completed)
            }
        }
        val key = vault.getSecret(provider.apiKeyRef)
        return aiClient.streamCompletion(
            provider = provider,
            apiKey = key,
            systemPrompt = systemPrompt,
            userPrompt = userPrompt,
        )
    }

    suspend fun importGgufModel(uri: Uri): LocalModelEntity = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(uri) ?: "model_${System.currentTimeMillis()}.gguf"
        val safeFileName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val destFile = File(modelsRootDir, safeFileName)
        context.contentResolver.openInputStream(uri)?.use { input ->
            destFile.outputStream().use { output ->
                input.copyTo(output)
            }
        } ?: error("Unable to open selected file")

        val inspected = GgufParser.inspectFile(destFile)
        val entity = LocalModelEntity(
            id = UUID.randomUUID().toString().take(8),
            name = inspected.modelName.ifBlank { safeFileName },
            filePath = destFile.absolutePath,
            fileSizeBytes = inspected.fileSizeBytes,
            architecture = inspected.architecture,
            quantization = inspected.quantization,
            contextLength = inspected.contextLength,
            tensorCount = inspected.tensorCount,
            isValidGguf = inspected.isValidGguf,
        )
        localModelDao.upsert(entity)
        entity
    }

    suspend fun deleteLocalModel(model: LocalModelEntity) {
        withContext(Dispatchers.IO) {
            File(model.filePath).delete()
        }
        localModelDao.deleteById(model.id)
    }

    fun getDeviceMemory(): DeviceMemorySummary = GgufParser.getDeviceMemory(context)

    fun triggerImmediateSyncAll() = SyncScheduler.triggerImmediateSyncAll(context)

    suspend fun updateAuthorSettings(name: String, email: String) = prefs.updateAuthor(name, email)
    suspend fun setAiEnabled(enabled: Boolean) = prefs.setAiEnabled(enabled)
    suspend fun setSyncNotificationsEnabled(enabled: Boolean) = prefs.setSyncNotificationsEnabled(enabled)
    suspend fun setThemeMode(mode: ThemeMode) = prefs.setThemeMode(mode)
    suspend fun updateOAuthClients(github: String, gitlab: String, gitea: String, giteaUrl: String) =
        prefs.updateOAuthClients(github, gitlab, gitea, giteaUrl)

    private fun resolveDisplayName(uri: Uri): String? {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }
}
