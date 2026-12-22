package com.example.data

import android.content.Context
import android.content.Intent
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
import com.example.editor.CodeFormatter
import com.example.editor.ProjectDependency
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
import com.example.data.local.PendingDeviceFlowRecord
import com.example.github.ApkDownloadHelper
import com.example.github.ApkProjectType
import com.example.github.DevicePollResult
import com.example.github.GitHubActionsClient
import com.example.github.GitHubApiClient
import com.example.github.GitHubArtifact
import com.example.github.GitHubDeviceCode
import com.example.github.GitHubIssue
import com.example.github.GitHubOAuthToken
import com.example.github.GitHubPullRequest
import com.example.github.GitHubRepo
import com.example.github.GitHubUser
import com.example.github.GitHubWorkflow
import com.example.github.GitHubWorkflowJob
import com.example.github.GitHubWorkflowRun
import com.example.github.SavedApkResult
import com.example.sync.ImportProgress
import com.example.sync.ImportResult
import com.example.sync.LocalFolderBridge
import com.example.sync.SyncScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    val githubApi = GitHubApiClient()
    val githubActions = GitHubActionsClient()
    val folderBridge = LocalFolderBridge(context)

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

    private val refreshMutex = Mutex()
    private val _sessionExpired = MutableStateFlow(false)
    val sessionExpired: StateFlow<Boolean> = _sessionExpired.asStateFlow()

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

    // --- GitHub Auth & Repo Management ---

    suspend fun signInWithGitHubToken(token: String): Result<GitHubUser> {
        val clean = token.trim()
        val res = githubApi.fetchAuthenticatedUser(clean)
        res.onSuccess { user ->
            saveGitHubOAuthToken(
                oauthToken = GitHubOAuthToken(
                    accessToken = clean,
                    scope = user.grantedScopes,
                ),
                sessionClientId = "",
                clearRefreshToken = true,
            )
            prefs.clearPendingDeviceFlow()
            prefs.saveGitHubProfile(
                login = user.login,
                displayName = user.name,
                email = user.email,
                avatarUrl = user.avatarUrl,
                scopes = user.grantedScopes,
            )
            _sessionExpired.value = false
        }
        return res
    }

    /**
     * Completes Device Flow / OAuth code sign-in.
     * Saves the access token + refresh token + expiry timestamps synchronously BEFORE fetching
     * /user so a brief network drop when returning from Chrome Custom Tab never discards a valid login.
     */
    suspend fun completeOAuthSignIn(
        oauthToken: GitHubOAuthToken,
        sessionClientId: String,
    ): Result<GitHubUser> {
        saveGitHubOAuthToken(
            oauthToken = oauthToken,
            sessionClientId = sessionClientId,
            clearRefreshToken = false,
        )
        prefs.clearPendingDeviceFlow()
        _sessionExpired.value = false

        val userRes = githubApi.fetchAuthenticatedUser(oauthToken.accessToken)
        userRes.onSuccess { user ->
            val effectiveScopes = user.grantedScopes.ifBlank { oauthToken.scope }
            prefs.saveGitHubProfile(
                login = user.login,
                displayName = user.name,
                email = user.email,
                avatarUrl = user.avatarUrl,
                scopes = effectiveScopes,
            )
        }.onFailure { err ->
            // If /user succeeded only after retry or failed transiently, still keep the token saved
            // and avoid wiping the session.
            if (GitHubApiClient.isUnauthorizedError(err)) {
                _sessionExpired.value = true
            }
        }
        return userRes
    }

    private suspend fun saveGitHubOAuthToken(
        oauthToken: GitHubOAuthToken,
        sessionClientId: String,
        clearRefreshToken: Boolean,
    ) {
        val now = System.currentTimeMillis()
        vault.putSecret(KEY_GITHUB_TOKEN, oauthToken.accessToken.trim())
        if (oauthToken.refreshToken.isNotBlank()) {
            vault.putSecret(KEY_GITHUB_REFRESH_TOKEN, oauthToken.refreshToken.trim())
        } else if (clearRefreshToken) {
            vault.removeSecret(KEY_GITHUB_REFRESH_TOKEN)
        }
        val accessExpiresAt = if (oauthToken.expiresInSeconds > 0L) {
            now + oauthToken.expiresInSeconds * 1000L
        } else {
            0L
        }
        val refreshExpiresAt = if (oauthToken.refreshTokenExpiresInSeconds > 0L) {
            now + oauthToken.refreshTokenExpiresInSeconds * 1000L
        } else if (clearRefreshToken) {
            0L
        } else {
            prefs.settings.first().githubRefreshTokenExpiresAtMs
        }
        val effectiveClientId = if (clearRefreshToken) "" else sessionClientId.trim()
        prefs.saveGitHubTokenMetadata(
            accessTokenExpiresAtMs = accessExpiresAt,
            refreshTokenExpiresAtMs = refreshExpiresAt,
            sessionClientId = effectiveClientId,
        )
    }

    suspend fun getValidGitHubToken(forceRefresh: Boolean = false): String {
        val currentToken = vault.getSecret(KEY_GITHUB_TOKEN)
        val refreshToken = vault.getSecret(KEY_GITHUB_REFRESH_TOKEN)
        val userSettings = prefs.settings.first()
        val now = System.currentTimeMillis()
        val expiresAt = userSettings.githubTokenExpiresAtMs
        val isExpiringSoon = expiresAt > 0L && (expiresAt - TOKEN_REFRESH_BUFFER_MS) <= now
        val shouldRefresh = refreshToken.isNotBlank() && (forceRefresh || currentToken.isBlank() || isExpiringSoon)

        if (shouldRefresh) {
            val refreshed = refreshGitHubSession(userSettings, refreshToken, forceRefresh)
            if (refreshed.isSuccess) {
                return refreshed.getOrThrow()
            }
            val err = refreshed.exceptionOrNull()
            if (GitHubApiClient.isUnauthorizedError(err)) {
                _sessionExpired.value = true
                return ""
            }
            // Transient network error during proactive refresh: keep using current token if present.
            if (currentToken.isNotBlank() && !forceRefresh) {
                return currentToken
            }
            return currentToken
        }

        return currentToken
    }

    private suspend fun refreshGitHubSession(
        userSettings: UserSettings,
        knownRefreshToken: String,
        forceRefresh: Boolean,
    ): Result<String> = refreshMutex.withLock {
        val latestSettings = prefs.settings.first()
        val latestAccess = vault.getSecret(KEY_GITHUB_TOKEN)
        val latestRefresh = vault.getSecret(KEY_GITHUB_REFRESH_TOKEN).ifBlank { knownRefreshToken }
        val now = System.currentTimeMillis()
        val stillFresh = latestAccess.isNotBlank() &&
            latestSettings.githubTokenExpiresAtMs > 0L &&
            (latestSettings.githubTokenExpiresAtMs - TOKEN_REFRESH_BUFFER_MS) > now
        if (!forceRefresh && stillFresh) {
            return@withLock Result.success(latestAccess)
        }
        if (latestRefresh.isBlank()) {
            return@withLock Result.failure(IllegalStateException("No refresh token available"))
        }
        val clientId = latestSettings.githubSessionClientId
            .ifBlank { latestSettings.githubOAuthClientId }
            .ifBlank { AppPreferences.DEFAULT_GITHUB_OAUTH_CLIENT_ID }
        val clientSecret = configuredGitHubClientSecret()
        val refreshRes = githubApi.refreshAccessToken(
            clientId = clientId,
            clientSecret = clientSecret,
            refreshToken = latestRefresh,
        )
        refreshRes.fold(
            onSuccess = { newToken ->
                saveGitHubOAuthToken(
                    oauthToken = newToken.copy(
                        refreshToken = newToken.refreshToken.ifBlank { latestRefresh },
                    ),
                    sessionClientId = clientId,
                    clearRefreshToken = false,
                )
                _sessionExpired.value = false
                Result.success(newToken.accessToken)
            },
            onFailure = { err ->
                if (GitHubApiClient.isUnauthorizedError(err)) {
                    _sessionExpired.value = true
                }
                Result.failure(err)
            },
        )
    }

    suspend fun <T> withGitHubToken(block: suspend (token: String) -> Result<T>): Result<T> {
        val token = getValidGitHubToken(forceRefresh = false)
        if (token.isBlank()) {
            if (prefs.settings.first().githubLogin.isNotBlank()) {
                _sessionExpired.value = true
            }
            return Result.failure(IllegalStateException("GitHub session expired. Please reconnect your account."))
        }
        val firstRes = block(token)
        if (firstRes.isSuccess) {
            _sessionExpired.value = false
            return firstRes
        }
        val err = firstRes.exceptionOrNull()
        if (GitHubApiClient.isUnauthorizedError(err)) {
            if (vault.hasReadableSecret(KEY_GITHUB_REFRESH_TOKEN)) {
                val refreshed = getValidGitHubToken(forceRefresh = true)
                if (refreshed.isNotBlank() && refreshed != token) {
                    val retryRes = block(refreshed)
                    if (retryRes.isSuccess) {
                        _sessionExpired.value = false
                        return retryRes
                    }
                    if (GitHubApiClient.isUnauthorizedError(retryRes.exceptionOrNull())) {
                        _sessionExpired.value = true
                    }
                    return retryRes
                }
            }
            _sessionExpired.value = true
        }
        return firstRes
    }

    suspend fun refreshGitHubUserScopes(): Result<GitHubUser> {
        val res = withGitHubToken { token ->
            githubApi.fetchAuthenticatedUser(token)
        }
        res.onSuccess { user ->
            prefs.saveGitHubProfile(
                login = user.login,
                displayName = user.name,
                email = user.email,
                avatarUrl = user.avatarUrl,
                scopes = user.grantedScopes,
            )
        }
        return res
    }

    suspend fun signOutGitHub() {
        vault.removeSecret(KEY_GITHUB_TOKEN)
        vault.removeSecret(KEY_GITHUB_REFRESH_TOKEN)
        prefs.clearPendingDeviceFlow()
        prefs.clearGitHubProfile()
        _sessionExpired.value = false
    }

    fun hasGitHubSession(): Boolean =
        vault.hasReadableSecret(KEY_GITHUB_TOKEN) || vault.hasReadableSecret(KEY_GITHUB_REFRESH_TOKEN)

    fun hasRefreshToken(): Boolean = vault.hasReadableSecret(KEY_GITHUB_REFRESH_TOKEN)

    fun markSessionExpired(expired: Boolean) {
        _sessionExpired.value = expired
    }

    val pendingDeviceFlow: Flow<PendingDeviceFlowRecord?> = prefs.pendingDeviceFlow

    suspend fun savePendingDeviceFlow(record: PendingDeviceFlowRecord) = prefs.savePendingDeviceFlow(record)
    suspend fun updatePendingDeviceFlowInterval(intervalSeconds: Int) = prefs.updatePendingDeviceFlowInterval(intervalSeconds)
    suspend fun clearPendingDeviceFlow() = prefs.clearPendingDeviceFlow()

    suspend fun fetchAllGitHubRepos(): Result<List<GitHubRepo>> =
        withGitHubToken { token -> githubApi.fetchAllRepositories(token) }

    suspend fun createGitHubRepository(
        name: String,
        description: String,
        isPrivate: Boolean,
    ): Result<GitHubRepo> =
        withGitHubToken { token -> githubApi.createRepository(token, name, description, isPrivate, autoInit = true) }

    suspend fun updateGitHubRepository(
        owner: String,
        currentRepoName: String,
        newName: String,
        description: String,
        homepage: String,
        isPrivate: Boolean,
        defaultBranch: String,
        hasIssues: Boolean,
        hasWiki: Boolean,
        archived: Boolean,
        topics: List<String>,
    ): Result<GitHubRepo> =
        withGitHubToken { token ->
            githubApi.updateRepository(
                token = token,
                owner = owner,
                currentRepoName = currentRepoName,
                newName = newName,
                description = description,
                homepage = homepage,
                isPrivate = isPrivate,
                defaultBranch = defaultBranch,
                hasIssues = hasIssues,
                hasWiki = hasWiki,
                archived = archived,
                topics = topics,
            )
        }

    suspend fun deleteGitHubRepository(owner: String, repoName: String): Result<Unit> =
        withGitHubToken { token -> githubApi.deleteRepository(token, owner, repoName) }

    suspend fun setGitHubRepoStarred(owner: String, repoName: String, starred: Boolean): Result<Unit> =
        withGitHubToken { token -> githubApi.setRepositoryStarred(token, owner, repoName, starred) }

    suspend fun listGitHubIssues(owner: String, repoName: String): Result<List<GitHubIssue>> =
        withGitHubToken { token -> githubApi.listIssues(token, owner, repoName) }

    suspend fun createGitHubIssue(
        owner: String,
        repoName: String,
        title: String,
        body: String,
    ): Result<GitHubIssue> =
        withGitHubToken { token -> githubApi.createIssue(token, owner, repoName, title, body) }

    suspend fun listGitHubPullRequests(owner: String, repoName: String): Result<List<GitHubPullRequest>> =
        withGitHubToken { token -> githubApi.listPullRequests(token, owner, repoName) }

    suspend fun requestGitHubDeviceCode(clientId: String): Result<GitHubDeviceCode> {
        val cleanId = clientId.trim()
        val res = githubApi.requestDeviceCode(cleanId)
        res.onSuccess { code ->
            prefs.saveGitHubOAuthClientId(cleanId)
            prefs.savePendingDeviceFlow(
                PendingDeviceFlowRecord(
                    clientId = cleanId,
                    deviceCode = code.deviceCode,
                    userCode = code.userCode,
                    verificationUri = code.verificationUri,
                    expiresAtMs = System.currentTimeMillis() + code.expiresInSeconds * 1000L,
                    intervalSeconds = code.intervalSeconds.coerceAtLeast(5),
                ),
            )
        }
        return res
    }

    suspend fun pollGitHubDeviceToken(clientId: String, deviceCode: String): DevicePollResult =
        githubApi.pollDeviceAccessToken(clientId, deviceCode)

    // --- GitHub Actions (APK Builds) ---

    suspend fun listRepoBranches(owner: String, repo: String): Result<List<String>> =
        withGitHubToken { token -> githubActions.listBranches(token, owner, repo) }

    suspend fun listRepoWorkflows(owner: String, repo: String): Result<List<GitHubWorkflow>> =
        withGitHubToken { token -> githubActions.listWorkflows(token, owner, repo) }

    suspend fun listRepoWorkflowRuns(owner: String, repo: String): Result<List<GitHubWorkflowRun>> =
        withGitHubToken { token -> githubActions.listWorkflowRuns(token, owner, repo) }

    suspend fun listRunJobs(owner: String, repo: String, runId: Long): Result<List<GitHubWorkflowJob>> =
        withGitHubToken { token -> githubActions.listRunJobs(token, owner, repo, runId) }

    suspend fun listRunArtifacts(owner: String, repo: String, runId: Long): Result<List<GitHubArtifact>> =
        withGitHubToken { token -> githubActions.listRunArtifacts(token, owner, repo, runId) }

    suspend fun dispatchRepoWorkflow(
        owner: String,
        repo: String,
        workflowId: Long,
        ref: String,
    ): Result<Unit> =
        withGitHubToken { token -> githubActions.dispatchWorkflow(token, owner, repo, workflowId, ref) }

    suspend fun rerunRepoWorkflow(owner: String, repo: String, runId: Long): Result<Unit> =
        withGitHubToken { token -> githubActions.rerunWorkflow(token, owner, repo, runId) }

    suspend fun cancelRepoWorkflow(owner: String, repo: String, runId: Long): Result<Unit> =
        withGitHubToken { token -> githubActions.cancelWorkflowRun(token, owner, repo, runId) }

    suspend fun detectRepoProjectType(owner: String, repo: String, branch: String): ApkProjectType {
        val token = getValidGitHubToken()
        if (token.isBlank()) return ApkProjectType.ANDROID_GRADLE
        return githubActions.detectProjectType(token, owner, repo, branch)
    }

    suspend fun installApkBuildWorkflow(
        owner: String,
        repo: String,
        branch: String,
        projectType: ApkProjectType,
    ): Result<String> =
        withGitHubToken { token -> githubActions.commitApkBuildWorkflow(token, owner, repo, branch, projectType) }

    suspend fun downloadAndSaveArtifact(
        artifact: GitHubArtifact,
        fallbackOwner: String = "",
        fallbackRepo: String = "",
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Result<List<SavedApkResult>> = withGitHubToken { token ->
        val tempZip = File(context.cacheDir, "gh_artifact_${artifact.id}.zip")
        githubActions.downloadArtifactZip(
            token = token,
            archiveDownloadUrl = artifact.archiveDownloadUrl,
            destZipFile = tempZip,
            expectedSizeBytes = artifact.sizeInBytes,
            fallbackOwner = fallbackOwner,
            fallbackRepo = fallbackRepo,
            artifactId = artifact.id,
            onProgress = onProgress,
        ).fold(
            onSuccess = { zip ->
                val extracted = ApkDownloadHelper.extractAndSaveToDownloads(
                    context = context,
                    zipFile = zip,
                    artifactName = artifact.name,
                    artifactId = artifact.id,
                )
                zip.delete()
                extracted
            },
            onFailure = { err ->
                tempZip.delete()
                Result.failure(err)
            },
        )
    }

    fun saveGitHubOAuthClientSecret(secret: String) {
        if (secret.isBlank()) vault.removeSecret(KEY_GITHUB_CLIENT_SECRET)
        else vault.putSecret(KEY_GITHUB_CLIENT_SECRET, secret.trim())
    }

    private fun configuredGitHubClientSecret(): String =
        vault.getSecret(KEY_GITHUB_CLIENT_SECRET).trim()

    fun hasGitHubOAuthClientSecret(): Boolean = configuredGitHubClientSecret().isNotBlank()

    suspend fun exchangeGitHubOAuthCode(code: String): Result<GitHubUser> {
        val clientId = prefs.settings.first().githubOAuthClientId
            .ifBlank { AppPreferences.DEFAULT_GITHUB_OAUTH_CLIENT_ID }
        val secret = configuredGitHubClientSecret()
        if (secret.isBlank()) {
            return Result.failure(
                IllegalStateException("OAuth redirect requires a Client Secret; use Device Code or Personal Access Token sign-in."),
            )
        }
        val tokenRes = githubApi.exchangeAuthorizationCode(clientId, secret, code)
        val oauthToken = tokenRes.getOrElse { return Result.failure(it) }
        return completeOAuthSignIn(oauthToken, clientId)
    }

    // --- Local Storage Folder (SAF) Linking ---

    fun takeFolderPermission(treeUri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        }
    }

    suspend fun linkLocalFolder(repoId: String, treeUri: Uri): RepositoryEntity {
        takeFolderPermission(treeUri)
        val repo = repoDao.getById(repoId) ?: error("Repository not found")
        val folderName = runCatching { folderBridge.resolveFolderDisplayName(treeUri) }
            .getOrDefault("")
            .ifBlank { "Linked Folder" }
        val dir = File(repo.localPath)
        val now = System.currentTimeMillis()

        // Persist the linked folder FIRST so large mirror operations or single-file SAF errors
        // can never leave the repository stuck showing "No phone folder linked".
        repoDao.updateLinkedFolder(
            id = repoId,
            uri = treeUri.toString(),
            name = folderName,
            autoCommit = true,
            lastFolderSyncAt = now,
        )

        var mirrorWarning: String? = null
        val toRepo = runCatching { folderBridge.syncFolderToRepo(treeUri, dir) }
            .onFailure { mirrorWarning = it.message ?: "Partial folder import error" }
            .getOrDefault(com.example.sync.FolderSyncSummary())
        val toFolder = runCatching { folderBridge.syncRepoToFolder(treeUri, dir) }
            .onFailure { err ->
                if (mirrorWarning == null) mirrorWarning = err.message ?: "Partial folder export error"
            }
            .getOrDefault(com.example.sync.FolderSyncSummary())

        val latest = repoDao.getById(repoId) ?: repo
        val linkMessage = if (mirrorWarning == null) {
            "Linked folder '$folderName' (${toRepo.copiedToRepo} from folder, ${toFolder.copiedToFolder} to folder)"
        } else {
            "Linked folder '$folderName' (initial sync warning: $mirrorWarning)"
        }
        val updated = latest.copy(
            linkedFolderUri = treeUri.toString(),
            linkedFolderName = folderName,
            autoCommitOnSync = true,
            lastFolderSyncAt = System.currentTimeMillis(),
            lastSyncMessage = linkMessage,
        )
        repoDao.update(updated)
        syncLogDao.insert(
            SyncLogEntity(
                repoId = repo.id,
                repoName = repo.name,
                operation = "LINK_FOLDER",
                status = if (mirrorWarning == null) SyncStatus.SUCCESS.name else SyncStatus.ERROR.name,
                message = linkMessage,
                filesChanged = toRepo.totalChanges + toFolder.totalChanges,
            ),
        )
        return updated
    }

    suspend fun unlinkLocalFolder(repoId: String) {
        repoDao.updateLinkedFolder(
            id = repoId,
            uri = "",
            name = "",
            autoCommit = true,
            lastFolderSyncAt = 0L,
        )
    }

    // --- Repository Lifecycle & Two-Way Sync ---

    suspend fun initLocalRepository(
        name: String,
        defaultBranch: String,
        remoteUrl: String,
        username: String,
        token: String,
        autoSync: Boolean,
        intervalMinutes: Int,
        wifiOnly: Boolean,
        linkedFolderUri: Uri? = null,
        autoCommitOnSync: Boolean = true,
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

        var folderUriStr = ""
        var folderName = ""
        if (linkedFolderUri != null) {
            takeFolderPermission(linkedFolderUri)
            folderUriStr = linkedFolderUri.toString()
            folderName = folderBridge.resolveFolderDisplayName(linkedFolderUri)
            folderBridge.syncFolderToRepo(linkedFolderUri, dir)
            val postFolderStatus = gitEngine.getStatus(dir)
            if (!postFolderStatus.isClean) {
                gitEngine.stageAll(dir)
                gitEngine.commit(
                    dir,
                    "feat: import initial files from $folderName",
                    userSettings.authorName,
                    userSettings.authorEmail,
                )
            }
            folderBridge.syncRepoToFolder(linkedFolderUri, dir)
        }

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
            lastSyncMessage = if (folderName.isNotBlank()) "Initialized & linked to '$folderName'" else "Initialized locally",
            lastSyncedAt = System.currentTimeMillis(),
            hasLfsFilter = status.hasLfsFilter,
            hasCryptFilter = status.hasCryptFilter,
            linkedFolderUri = folderUriStr,
            linkedFolderName = folderName,
            autoCommitOnSync = autoCommitOnSync,
            lastFolderSyncAt = if (folderUriStr.isNotBlank()) System.currentTimeMillis() else 0L,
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
        prefs.setStartupWizardCompleted(true)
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
        linkedFolderUri: Uri? = null,
        autoCommitOnSync: Boolean = true,
        onProgress: (String) -> Unit = {},
    ): RepositoryEntity {
        val cleanUrl = remoteUrl.trim()
        require(cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
            "Use an HTTPS or HTTP repository URL."
        }
        val inferredName = name.trim().ifEmpty {
            cleanUrl.substringAfterLast('/').removeSuffix(".git").ifEmpty { "cloned-repo" }
        }
        val id = UUID.randomUUID().toString()
        val dir = File(reposRootDir, id)
        val userSettings = prefs.settings.first()

        val effectiveUser = username.trim().ifBlank { userSettings.githubLogin }
        val effectiveToken = token.ifBlank {
            if (cleanUrl.contains("github.com", ignoreCase = true)) getValidGitHubToken() else ""
        }

        val status = gitEngine.cloneRepository(
            remoteUrl = cleanUrl,
            repoDir = dir,
            username = effectiveUser,
            token = effectiveToken,
            syncSubmodules = syncSubmodules,
            onProgress = onProgress,
        )

        val credRef = if (token.isNotBlank()) "repo_token_$id" else ""
        if (credRef.isNotBlank()) vault.putSecret(credRef, token)

        var folderUriStr = ""
        var folderName = ""
        if (linkedFolderUri != null) {
            onProgress("Mirroring repository into local folder...")
            takeFolderPermission(linkedFolderUri)
            folderUriStr = linkedFolderUri.toString()
            folderName = folderBridge.resolveFolderDisplayName(linkedFolderUri)
            folderBridge.syncFolderToRepo(linkedFolderUri, dir)
            val afterFolderStatus = gitEngine.getStatus(dir)
            if (!afterFolderStatus.isClean && autoCommitOnSync) {
                gitEngine.stageAll(dir)
                gitEngine.commit(
                    dir,
                    "sync: merge initial files from $folderName",
                    userSettings.authorName,
                    userSettings.authorEmail,
                )
            }
            folderBridge.syncRepoToFolder(linkedFolderUri, dir)
        }

        val entity = RepositoryEntity(
            id = id,
            name = inferredName,
            remoteUrl = cleanUrl,
            localPath = dir.absolutePath,
            currentBranch = status.currentBranch,
            authType = if (effectiveToken.isNotBlank()) AuthType.HTTPS_TOKEN.name else AuthType.NONE.name,
            username = effectiveUser,
            credentialRef = credRef,
            autoSyncEnabled = autoSync,
            syncIntervalMinutes = intervalMinutes,
            wifiOnly = wifiOnly,
            syncSubmodules = syncSubmodules,
            lastSyncStatus = SyncStatus.SUCCESS.name,
            lastSyncMessage = if (folderName.isNotBlank()) "Cloned & linked to '$folderName'" else "Cloned ${status.currentBranch}",
            lastSyncedAt = System.currentTimeMillis(),
            hasLfsFilter = status.hasLfsFilter,
            hasCryptFilter = status.hasCryptFilter,
            linkedFolderUri = folderUriStr,
            linkedFolderName = folderName,
            autoCommitOnSync = autoCommitOnSync,
            lastFolderSyncAt = if (folderUriStr.isNotBlank()) System.currentTimeMillis() else 0L,
        )
        repoDao.upsert(entity)
        syncLogDao.insert(
            SyncLogEntity(
                repoId = id,
                repoName = inferredName,
                operation = "CLONE",
                status = SyncStatus.SUCCESS.name,
                message = if (folderName.isNotBlank()) "Cloned & mirrored to '$folderName'" else "Cloned from $cleanUrl",
            ),
        )
        SyncScheduler.scheduleRepoPeriodicSync(context, entity)
        prefs.setStartupWizardCompleted(true)
        return entity
    }

    suspend fun syncRepository(
        repoId: String,
        onProgress: (String) -> Unit = {},
    ): GitSyncResult {
        val repo = repoDao.getById(repoId) ?: return GitSyncResult(false, message = "Repository not found")
        repoDao.updateSyncStatus(repoId, SyncStatus.SYNCING.name)
        val dir = File(repo.localPath)
        val userSettings = prefs.settings.first()

        var folderToRepoChanges = 0
        var autoCommitted = false
        var autoCommitError: String? = null

        // 1. Mirror changes from user's local storage folder -> Git working tree
        if (repo.linkedFolderUri.isNotBlank()) {
            val uri = Uri.parse(repo.linkedFolderUri)
            val summary = runCatching { folderBridge.syncFolderToRepo(uri, dir, onProgress) }.getOrNull()
            folderToRepoChanges = summary?.totalChanges ?: 0
        }

        // 2. Auto-commit local/folder changes when enabled
        onProgress("Checking repository status...")
        val preSyncStatus = runCatching { gitEngine.getStatus(dir) }.getOrNull()
        if (repo.autoCommitOnSync && preSyncStatus != null && !preSyncStatus.isClean && preSyncStatus.conflicts.isEmpty()) {
            runCatching {
                onProgress("Auto-committing ${preSyncStatus.totalPendingCount} change(s)...")
                if (preSyncStatus.unstaged.isNotEmpty()) {
                    gitEngine.stageAll(dir)
                }
                val diff = if (preSyncStatus.totalPendingCount > LARGE_DIFF_FILE_THRESHOLD) {
                    ""
                } else {
                    gitEngine.getWorkingTreeDiff(dir)
                }
                val autoMsg = if (repo.linkedFolderName.isNotBlank()) {
                    "${LocalDiffIntelligence.generateCommitMessage(preSyncStatus, diff)} (${repo.linkedFolderName})"
                } else {
                    LocalDiffIntelligence.generateCommitMessage(preSyncStatus, diff)
                }
                gitEngine.commit(dir, autoMsg, userSettings.authorName, userSettings.authorEmail)
                autoCommitted = true
            }.onFailure { err ->
                autoCommitError = err.message ?: "Auto-commit failed"
            }
        }

        // 3. Git pull + push with remote (retries once if GitHub OAuth token expired)
        val result = executeWithGitHubTokenRetry(repo, userSettings) { effectiveUser, effectiveToken ->
            runCatching {
                gitEngine.sync(dir, effectiveUser, effectiveToken, onProgress)
            }.getOrElse { err ->
                GitSyncResult(false, message = err.message ?: "Sync failed", currentBranch = repo.currentBranch)
            }
        }

        // 4. Mirror updated repo files back to linked local storage folder
        var repoToFolderChanges = 0
        if (result.success && repo.linkedFolderUri.isNotBlank()) {
            val uri = Uri.parse(repo.linkedFolderUri)
            val summary = runCatching { folderBridge.syncRepoToFolder(uri, dir, onProgress) }.getOrNull()
            repoToFolderChanges = summary?.totalChanges ?: 0
        }

        val statusEnum = when {
            result.hasConflicts -> SyncStatus.CONFLICT
            result.success -> SyncStatus.SUCCESS
            else -> SyncStatus.ERROR
        }
        val freshStatus = runCatching { gitEngine.getStatus(dir) }.getOrNull()
        val combinedMsg = buildString {
            append(result.message)
            if (repo.linkedFolderName.isNotBlank()) {
                append(" • Folder '${repo.linkedFolderName}': $folderToRepoChanges→repo, $repoToFolderChanges→folder")
            }
            if (autoCommitted) append(" • Auto-committed")
            if (!autoCommitError.isNullOrBlank()) append(" • Auto-commit failed: $autoCommitError")
        }

        val latestRepo = repoDao.getById(repo.id) ?: repo
        repoDao.update(
            latestRepo.copy(
                currentBranch = result.currentBranch,
                lastSyncStatus = statusEnum.name,
                lastSyncMessage = combinedMsg,
                lastSyncedAt = System.currentTimeMillis(),
                lastFolderSyncAt = if (latestRepo.linkedFolderUri.isNotBlank()) System.currentTimeMillis() else latestRepo.lastFolderSyncAt,
                hasLfsFilter = freshStatus?.hasLfsFilter ?: latestRepo.hasLfsFilter,
                hasCryptFilter = freshStatus?.hasCryptFilter ?: latestRepo.hasCryptFilter,
            ),
        )
        syncLogDao.insert(
            SyncLogEntity(
                repoId = repo.id,
                repoName = repo.name,
                operation = "SYNC",
                status = statusEnum.name,
                message = combinedMsg,
                filesChanged = result.filesChanged + folderToRepoChanges + repoToFolderChanges,
            ),
        )
        return result.copy(message = combinedMsg)
    }

    suspend fun pullRepository(
        repoId: String,
        onProgress: (String) -> Unit = {},
    ): GitSyncResult {
        val repo = repoDao.getById(repoId) ?: return GitSyncResult(false, message = "Repository not found")
        val userSettings = prefs.settings.first()
        val dir = File(repo.localPath)
        val result = executeWithGitHubTokenRetry(repo, userSettings) { user, token ->
            runCatching {
                gitEngine.pull(dir, user, token, onProgress)
            }.getOrElse { err ->
                GitSyncResult(false, message = err.message ?: "Pull failed", currentBranch = repo.currentBranch)
            }
        }
        if (result.success && repo.linkedFolderUri.isNotBlank()) {
            runCatching { folderBridge.syncRepoToFolder(Uri.parse(repo.linkedFolderUri), dir) }
        }
        val statusEnum = when {
            result.hasConflicts -> SyncStatus.CONFLICT
            result.success -> SyncStatus.SUCCESS
            else -> SyncStatus.ERROR
        }
        val latestRepo = repoDao.getById(repo.id) ?: repo
        repoDao.update(
            latestRepo.copy(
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

    suspend fun pushRepository(
        repoId: String,
        onProgress: (String) -> Unit = {},
    ): GitSyncResult {
        val repo = repoDao.getById(repoId) ?: return GitSyncResult(false, message = "Repository not found")
        val userSettings = prefs.settings.first()
        val dir = File(repo.localPath)
        val result = executeWithGitHubTokenRetry(repo, userSettings) { user, token ->
            runCatching {
                gitEngine.push(dir, user, token, onProgress)
            }.getOrElse { err ->
                GitSyncResult(false, message = err.message ?: "Push failed", currentBranch = repo.currentBranch)
            }
        }
        val statusEnum = if (result.success) SyncStatus.SUCCESS else SyncStatus.ERROR
        val latestRepo = repoDao.getById(repo.id) ?: repo
        repoDao.update(
            latestRepo.copy(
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

    private suspend fun executeWithGitHubTokenRetry(
        repo: RepositoryEntity,
        userSettings: UserSettings,
        action: suspend (user: String, token: String) -> GitSyncResult,
    ): GitSyncResult {
        val (user, token) = resolveCredentials(repo, userSettings)
        val first = action(user, token)
        if (first.success || !GitEngine.isAuthFailure(first.message)) {
            return first
        }
        val usingCustomRepoToken = vault.getSecret(repo.credentialRef).isNotBlank()
        val isGitHubRemote = repo.remoteUrl.contains("github.com", ignoreCase = true)
        if (!isGitHubRemote || usingCustomRepoToken) {
            return first
        }
        val refreshedToken = getValidGitHubToken(forceRefresh = true)
        if (refreshedToken.isBlank()) {
            _sessionExpired.value = true
            return first
        }
        val retry = action(repo.username.ifBlank { userSettings.githubLogin }, refreshedToken)
        if (!retry.success && GitEngine.isAuthFailure(retry.message)) {
            _sessionExpired.value = true
        }
        return retry
    }

    private suspend fun resolveCredentials(repo: RepositoryEntity, userSettings: UserSettings): Pair<String, String> {
        val repoToken = vault.getSecret(repo.credentialRef)
        if (repoToken.isNotBlank()) {
            return repo.username.ifBlank { userSettings.githubLogin } to repoToken
        }
        if (repo.remoteUrl.contains("github.com", ignoreCase = true)) {
            val ghToken = getValidGitHubToken()
            if (ghToken.isNotBlank()) {
                return repo.username.ifBlank { userSettings.githubLogin } to ghToken
            }
        }
        return repo.username to ""
    }

    suspend fun updateRepoSyncSettings(
        repoId: String,
        autoSync: Boolean,
        intervalMinutes: Int,
        wifiOnly: Boolean,
        autoCommitOnSync: Boolean,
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
            autoCommitOnSync = autoCommitOnSync,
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

    suspend fun getStatus(repo: RepositoryEntity, skipLinkedFolderSync: Boolean = false): GitStatusSummary {
        val dir = File(repo.localPath)
        if (!skipLinkedFolderSync && repo.linkedFolderUri.isNotBlank()) {
            runCatching { folderBridge.syncFolderToRepo(Uri.parse(repo.linkedFolderUri), dir) }
        }
        val status = gitEngine.getStatus(dir)
        if (status.currentBranch != repo.currentBranch ||
            status.hasLfsFilter != repo.hasLfsFilter ||
            status.hasCryptFilter != repo.hasCryptFilter
        ) {
            repoDao.updateRepoMetadata(
                id = repo.id,
                branch = status.currentBranch,
                hasLfs = status.hasLfsFilter,
                hasCrypt = status.hasCryptFilter,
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
        repoDao.updateBranch(repo.id, name.trim())
    }

    suspend fun checkoutBranch(repo: RepositoryEntity, shortName: String) {
        val dir = File(repo.localPath)
        gitEngine.checkoutBranch(dir, shortName)
        val latest = repoDao.getById(repo.id) ?: repo
        if (latest.linkedFolderUri.isNotBlank()) {
            runCatching { folderBridge.syncRepoToFolder(Uri.parse(latest.linkedFolderUri), dir) }
        }
        val newBranch = shortName.removePrefix("origin/")
        repoDao.updateBranch(repo.id, newBranch)
    }

    suspend fun listFiles(repo: RepositoryEntity, subPath: String): List<RepoFileEntry> =
        gitEngine.listFiles(File(repo.localPath), subPath)

    suspend fun readFile(repo: RepositoryEntity, path: String): String =
        gitEngine.readFileText(File(repo.localPath), path)

    suspend fun writeFile(repo: RepositoryEntity, path: String, content: String) {
        val dir = File(repo.localPath)
        gitEngine.writeFileText(dir, path, content)
        if (repo.linkedFolderUri.isNotBlank()) {
            runCatching { folderBridge.syncRepoToFolder(Uri.parse(repo.linkedFolderUri), dir) }
        }
    }

    suspend fun createFolder(repo: RepositoryEntity, path: String) =
        gitEngine.createFolder(File(repo.localPath), path)

    suspend fun deleteWorkspaceEntry(repo: RepositoryEntity, path: String) {
        val dir = File(repo.localPath)
        gitEngine.deleteEntry(dir, path)
    }

    fun resolveDocumentName(uri: Uri): String = folderBridge.resolveDocumentDisplayName(uri)

    suspend fun importFilesToRepo(
        repo: RepositoryEntity,
        targetSubPath: String,
        uris: List<Uri>,
        autoStage: Boolean,
        onProgress: (ImportProgress) -> Unit = {},
        onStagingProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): ImportResult {
        val dir = File(repo.localPath)
        val result = folderBridge.importFilesToRepo(
            uris = uris,
            repoDir = dir,
            targetSubPath = targetSubPath,
            onProgress = onProgress,
        )
        if (autoStage && result.copiedPaths.isNotEmpty()) {
            onStagingProgress(0, result.copiedPaths.size)
            gitEngine.stagePaths(dir, result.copiedPaths, onStagingProgress)
        }
        return result
    }

    suspend fun importFolderToRepo(
        repo: RepositoryEntity,
        targetSubPath: String,
        treeUri: Uri,
        includeRootFolderName: Boolean,
        skipHeavyBuildDirs: Boolean,
        autoStage: Boolean,
        onProgress: (ImportProgress) -> Unit = {},
        onStagingProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): ImportResult {
        val dir = File(repo.localPath)
        val result = folderBridge.importFolderToRepo(
            treeUri = treeUri,
            repoDir = dir,
            targetSubPath = targetSubPath,
            includeRootFolderName = includeRootFolderName,
            skipHeavyBuildDirs = skipHeavyBuildDirs,
            onProgress = onProgress,
        )
        if (autoStage && result.copiedPaths.isNotEmpty()) {
            onStagingProgress(0, result.copiedPaths.size)
            gitEngine.stagePaths(dir, result.copiedPaths, onStagingProgress)
        }
        return result
    }

    suspend fun scanRepoDependencies(repo: RepositoryEntity): List<ProjectDependency> =
        withContext(Dispatchers.IO) {
            CodeFormatter.scanRepoDependencies(File(repo.localPath))
        }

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
                linkedFolderUri = dto.linkedFolderUri,
                linkedFolderName = dto.linkedFolderName,
                autoCommitOnSync = dto.autoCommitOnSync,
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
        val status = getStatus(repo, skipLinkedFolderSync = true)
        val diff = if (status.totalPendingCount > LARGE_DIFF_FILE_THRESHOLD) {
            ""
        } else {
            getWorkingDiff(repo)
        }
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
    suspend fun setStartupWizardCompleted(completed: Boolean) = prefs.setStartupWizardCompleted(completed)

    private fun resolveDisplayName(uri: Uri): String? {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    companion object {
        private const val KEY_GITHUB_TOKEN = "global_github_oauth_pat"
        private const val KEY_GITHUB_REFRESH_TOKEN = "global_github_oauth_refresh_token"
        private const val KEY_GITHUB_CLIENT_SECRET = "global_github_oauth_client_secret"
        private const val TOKEN_REFRESH_BUFFER_MS = 5 * 60 * 1000L
        private const val LARGE_DIFF_FILE_THRESHOLD = 100
    }
}
