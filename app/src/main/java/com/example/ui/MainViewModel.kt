package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ai.AiStreamEvent
import com.example.ai.DeviceMemorySummary
import com.example.data.GitNconnectRepository
import com.example.data.local.AiProviderEntity
import com.example.data.local.LocalModelEntity
import com.example.data.local.RepositoryEntity
import com.example.data.local.SshKeyEntity
import com.example.data.local.SyncLogEntity
import com.example.data.local.ThemeMode
import com.example.data.local.UserSettings
import com.example.editor.ProjectDependency
import com.example.git.GitBranchInfo
import com.example.git.GitCommitInfo
import com.example.git.GitStatusSummary
import com.example.git.RepoFileEntry
import com.example.data.local.PendingDeviceFlowRecord
import com.example.github.ApkProjectType
import com.example.github.DevicePollResult
import com.example.github.GitHubApiClient
import com.example.github.GitHubArtifact
import com.example.github.GitHubDeviceCode
import com.example.github.GitHubIssue
import com.example.github.GitHubPullRequest
import com.example.github.GitHubRepo
import com.example.github.GitHubWorkflow
import com.example.github.GitHubWorkflowJob
import com.example.github.GitHubWorkflowRun
import com.example.github.SavedApkResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class OpenEditorTab(
    val path: String,
    val content: String,
    val isDirty: Boolean = false,
    val languageOverrideId: String? = null,
)

data class RepoWorkspaceUiState(
    val repo: RepositoryEntity? = null,
    val status: GitStatusSummary? = null,
    val commits: List<GitCommitInfo> = emptyList(),
    val branches: List<GitBranchInfo> = emptyList(),
    val currentSubPath: String = "",
    val files: List<RepoFileEntry> = emptyList(),
    val activeDiffPath: String? = null,
    val activeDiffText: String = "",
    val openFilePath: String? = null,
    val openFileContent: String = "",
    val isFileDirty: Boolean = false,
    val openTabs: List<OpenEditorTab> = emptyList(),
    val repoDependencies: List<ProjectDependency> = emptyList(),
    val isBusy: Boolean = false,
    val busyMessage: String = "",
    val importProgress: Float? = null,
    val canCancelImport: Boolean = false,
    val draftCommitMessage: String = "",
    val selectedCommitSha: String? = null,
    val selectedCommitDiff: String = "",
)

data class AiChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val providerLabel: String = "",
    val isError: Boolean = false,
)

data class AiStudioUiState(
    val selectedRepoId: String? = null,
    val includeLiveDiff: Boolean = true,
    val messages: List<AiChatMessage> = emptyList(),
    val isStreaming: Boolean = false,
    val deviceMemory: DeviceMemorySummary = DeviceMemorySummary(4096L, 2048L),
    val testResult: String? = null,
)

data class GitHubUiState(
    val isLoading: Boolean = false,
    val repos: List<GitHubRepo> = emptyList(),
    val error: String? = null,
    val sessionExpired: Boolean = false,
    val activeDeviceCode: GitHubDeviceCode? = null,
    val isPollingDeviceFlow: Boolean = false,
    val deviceFlowStatusText: String = "",
)

data class RepoExtrasUiState(
    val activeRepo: GitHubRepo? = null,
    val issues: List<GitHubIssue> = emptyList(),
    val pullRequests: List<GitHubPullRequest> = emptyList(),
    val isLoading: Boolean = false,
    val isCreatingIssue: Boolean = false,
    val error: String? = null,
)

data class ActionsUiState(
    val selectedRepo: GitHubRepo? = null,
    val selectedBranch: String = "main",
    val branches: List<String> = emptyList(),
    val workflows: List<GitHubWorkflow> = emptyList(),
    val runs: List<GitHubWorkflowRun> = emptyList(),
    val expandedRunId: Long? = null,
    val jobsByRunId: Map<Long, List<GitHubWorkflowJob>> = emptyMap(),
    val artifactsByRunId: Map<Long, List<GitHubArtifact>> = emptyMap(),
    val loadingRunDetailsId: Long? = null,
    val downloadingArtifactId: Long? = null,
    val downloadProgressBytes: Long = 0L,
    val downloadTotalBytes: Long = 0L,
    val downloadedFilesByArtifactId: Map<Long, List<SavedApkResult>> = emptyMap(),
    val downloadErrorByArtifactId: Map<Long, String> = emptyMap(),
    val lastDownloadedApk: SavedApkResult? = null,
    val detectedProjectType: ApkProjectType = ApkProjectType.ANDROID_GRADLE,
    val isLoading: Boolean = false,
    val isTriggering: Boolean = false,
    val error: String? = null,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = GitNconnectRepository(application)

    val repositories: StateFlow<List<RepositoryEntity>> = repository.repositories
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val syncLogs: StateFlow<List<SyncLogEntity>> = repository.recentSyncLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val aiProviders: StateFlow<List<AiProviderEntity>> = repository.aiProviders
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val localModels: StateFlow<List<LocalModelEntity>> = repository.localModels
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sshKeys: StateFlow<List<SshKeyEntity>> = repository.sshKeys
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<UserSettings> = repository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserSettings())

    private val _workspace = MutableStateFlow(RepoWorkspaceUiState())
    val workspace: StateFlow<RepoWorkspaceUiState> = _workspace.asStateFlow()

    private val _aiState = MutableStateFlow(
        AiStudioUiState(deviceMemory = repository.getDeviceMemory()),
    )
    val aiState: StateFlow<AiStudioUiState> = _aiState.asStateFlow()

    private val _githubState = MutableStateFlow(GitHubUiState())
    val githubState: StateFlow<GitHubUiState> = _githubState.asStateFlow()

    private val _actionsState = MutableStateFlow(ActionsUiState())
    val actionsState: StateFlow<ActionsUiState> = _actionsState.asStateFlow()

    private val _repoExtrasState = MutableStateFlow(RepoExtrasUiState())
    val repoExtrasState: StateFlow<RepoExtrasUiState> = _repoExtrasState.asStateFlow()

    private val _isCloningOrCreating = MutableStateFlow(false)
    val isCloningOrCreating: StateFlow<Boolean> = _isCloningOrCreating.asStateFlow()

    private val _cloneProgress = MutableStateFlow("")
    val cloneProgress: StateFlow<String> = _cloneProgress.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>()
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    private var aiStreamJob: Job? = null
    private var deviceFlowJob: Job? = null
    private var actionsPollJob: Job? = null
    private var activeImportJob: Job? = null
    private var activePendingDeviceFlow: PendingDeviceFlowRecord? = null
    private var pendingOAuthState: String? = null
    private var isCompletingDeviceFlow: Boolean = false
    private val deviceFlowWakeUp = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private var lastDevicePollAtMs: Long = 0L

    init {
        viewModelScope.launch {
            repository.sessionExpired.collect { expired ->
                _githubState.update { it.copy(sessionExpired = expired) }
            }
        }
        viewModelScope.launch {
            repository.ensureDefaultsSeeded()
            val s = repository.settings.first()
            if (s.githubLogin.isNotBlank()) {
                if (repository.hasGitHubSession()) {
                    val scopeRes = repository.refreshGitHubUserScopes()
                    if (scopeRes.isSuccess || !GitHubApiClient.isUnauthorizedError(scopeRes.exceptionOrNull())) {
                        refreshGitHubRepos()
                    } else {
                        _githubState.update {
                            it.copy(
                                isLoading = false,
                                sessionExpired = true,
                                error = "GitHub session expired. Tap Reconnect to sign in again.",
                            )
                        }
                    }
                } else {
                    repository.markSessionExpired(true)
                    _githubState.update {
                        it.copy(
                            isLoading = false,
                            sessionExpired = true,
                            error = "Stored GitHub credentials are unavailable on this device. Tap Reconnect to sign in again.",
                        )
                    }
                }
            } else {
                // If an OAuth token was saved earlier but /user previously failed offline, recover it now.
                if (repository.hasGitHubSession()) {
                    repository.refreshGitHubUserScopes().onSuccess {
                        refreshGitHubRepos()
                    }
                } else {
                    // Resume any unfinished device flow if Android killed the process while user was in Chrome
                    val pending = repository.pendingDeviceFlow.first()
                    if (pending != null) {
                        resumeDeviceFlowPolling(pending, pollImmediately = true)
                    }
                }
            }
        }
    }

    fun emitMessage(msg: String) {
        viewModelScope.launch { _snackbarEvents.emit(msg) }
    }

    fun buildGitHubAuthorizeUrl(clientId: String): String {
        val state = java.util.UUID.randomUUID().toString()
        pendingOAuthState = state
        return GitHubApiClient.buildAuthorizeUrl(clientId = clientId, state = state)
    }

    fun handleOAuthDeepLink(uri: Uri) {
        val code = uri.getQueryParameter("code")
        val error = uri.getQueryParameter("error")
        val returnedState = uri.getQueryParameter("state")
        val expectedState = pendingOAuthState
        if (expectedState != null && !returnedState.isNullOrBlank() && returnedState != expectedState) {
            emitMessage("GitHub OAuth state mismatch. Please try again.")
            return
        }
        pendingOAuthState = null
        if (!error.isNullOrBlank()) {
            val desc = uri.getQueryParameter("error_description") ?: error
            _githubState.update { it.copy(isLoading = false, error = desc) }
            emitMessage("GitHub OAuth error: $desc")
        } else if (!code.isNullOrBlank()) {
            viewModelScope.launch {
                _githubState.update { it.copy(isLoading = true, error = null) }
                repository.exchangeGitHubOAuthCode(code)
                    .onSuccess { user ->
                        _githubState.update { it.copy(sessionExpired = false, error = null) }
                        emitMessage("Signed in to GitHub as @${user.login}")
                        refreshGitHubRepos()
                    }
                    .onFailure { err ->
                        val msg = if (GitHubApiClient.isTransientNetworkError(err) && repository.hasGitHubSession()) {
                            "Signed in! Network paused while loading your profile — pull to refresh when online."
                        } else {
                            err.message ?: "GitHub OAuth exchange failed"
                        }
                        _githubState.update { it.copy(isLoading = false, error = msg) }
                        emitMessage(msg)
                    }
            }
        }
    }

    fun dismissStartupWizard() {
        viewModelScope.launch { repository.setStartupWizardCompleted(true) }
    }

    // --- GitHub Auth & Repo Management ---

    fun signInWithGitHubToken(token: String) {
        if (token.isBlank()) return
        viewModelScope.launch {
            _githubState.update { it.copy(isLoading = true, error = null) }
            repository.signInWithGitHubToken(token)
                .onSuccess { user ->
                    _githubState.update { it.copy(sessionExpired = false, error = null) }
                    emitMessage("Signed in to GitHub as @${user.login}")
                    refreshGitHubRepos()
                }
                .onFailure { err ->
                    val msg = err.message ?: "GitHub sign-in failed"
                    _githubState.update { it.copy(isLoading = false, error = msg) }
                    emitMessage(msg)
                }
        }
    }

    fun startGitHubDeviceFlow(clientId: String) {
        if (clientId.isBlank()) {
            emitMessage("Enter a GitHub OAuth App Client ID first")
            return
        }
        isCompletingDeviceFlow = false
        deviceFlowJob?.cancel()
        viewModelScope.launch {
            _githubState.update {
                it.copy(isLoading = true, error = null, deviceFlowStatusText = "Requesting device code...")
            }
            repository.requestGitHubDeviceCode(clientId)
                .onSuccess { code ->
                    val record = PendingDeviceFlowRecord(
                        clientId = clientId.trim(),
                        deviceCode = code.deviceCode,
                        userCode = code.userCode,
                        verificationUri = code.verificationUri,
                        expiresAtMs = System.currentTimeMillis() + code.expiresInSeconds * 1000L,
                        intervalSeconds = code.intervalSeconds.coerceAtLeast(5),
                    )
                    resumeDeviceFlowPolling(record, pollImmediately = false)
                }
                .onFailure { err ->
                    _githubState.update {
                        it.copy(
                            isLoading = false,
                            deviceFlowStatusText = "",
                            error = err.message ?: "Device flow failed",
                        )
                    }
                }
        }
    }

    private fun resumeDeviceFlowPolling(record: PendingDeviceFlowRecord, pollImmediately: Boolean) {
        if (isCompletingDeviceFlow) return
        activePendingDeviceFlow = record
        // If the polling loop is already active for this exact device code, wake it instead of
        // cancelling an in-flight HTTP request that might be carrying an access_token.
        if (deviceFlowJob?.isActive == true && _githubState.value.activeDeviceCode?.deviceCode == record.deviceCode) {
            if (pollImmediately) {
                deviceFlowWakeUp.trySend(Unit)
            }
            return
        }
        deviceFlowJob?.cancel()
        _githubState.update {
            it.copy(
                isLoading = false,
                error = null,
                activeDeviceCode = GitHubDeviceCode(
                    deviceCode = record.deviceCode,
                    userCode = record.userCode,
                    verificationUri = record.verificationUri,
                    expiresInSeconds = ((record.expiresAtMs - System.currentTimeMillis()) / 1000L)
                        .toInt()
                        .coerceAtLeast(10),
                    intervalSeconds = record.intervalSeconds,
                ),
                isPollingDeviceFlow = true,
                deviceFlowStatusText = "Waiting for GitHub authorization...",
            )
        }
        deviceFlowJob = viewModelScope.launch {
            var currentRecord = record
            var intervalMs = currentRecord.intervalSeconds.coerceAtLeast(5) * 1000L
            var firstPass = pollImmediately
            while (System.currentTimeMillis() < currentRecord.expiresAtMs) {
                if (!firstPass) {
                    kotlinx.coroutines.withTimeoutOrNull(intervalMs) {
                        deviceFlowWakeUp.receive()
                    }
                    // Respect a small cooldown after wake-up so rapid taps don't spam slow_down.
                    val elapsed = System.currentTimeMillis() - lastDevicePollAtMs
                    if (elapsed < 1_500L) {
                        delay(1_500L - elapsed)
                    }
                }
                firstPass = false
                lastDevicePollAtMs = System.currentTimeMillis()
                _githubState.update {
                    if (it.activeDeviceCode != null) {
                        it.copy(deviceFlowStatusText = "Checking GitHub authorization...")
                    } else it
                }
                when (val result = repository.pollGitHubDeviceToken(currentRecord.clientId, currentRecord.deviceCode)) {
                    is DevicePollResult.Authorized -> {
                        isCompletingDeviceFlow = true
                        _githubState.update {
                            it.copy(
                                isLoading = true,
                                isPollingDeviceFlow = false,
                                deviceFlowStatusText = "Finishing GitHub sign-in...",
                            )
                        }
                        val signInRes = repository.completeOAuthSignIn(result.token, currentRecord.clientId)
                        activePendingDeviceFlow = null
                        isCompletingDeviceFlow = false
                        signInRes.onSuccess { user ->
                            _githubState.update {
                                it.copy(
                                    isLoading = false,
                                    activeDeviceCode = null,
                                    isPollingDeviceFlow = false,
                                    deviceFlowStatusText = "",
                                    sessionExpired = false,
                                    error = null,
                                )
                            }
                            emitMessage("Signed in to GitHub as @${user.login}")
                            refreshGitHubRepos()
                        }.onFailure { err ->
                            val transient = GitHubApiClient.isTransientNetworkError(err)
                            val msg = if (transient) {
                                "Authorization saved! Network paused while loading your profile — it will finish automatically once online."
                            } else {
                                err.message ?: "GitHub sign-in failed"
                            }
                            _githubState.update {
                                it.copy(
                                    isLoading = false,
                                    activeDeviceCode = null,
                                    isPollingDeviceFlow = false,
                                    deviceFlowStatusText = "",
                                    error = msg,
                                )
                            }
                            emitMessage(msg)
                        }
                        return@launch
                    }
                    DevicePollResult.Pending -> {
                        _githubState.update {
                            it.copy(deviceFlowStatusText = "Waiting for GitHub authorization...")
                        }
                    }
                    is DevicePollResult.SlowDown -> {
                        val nextSec = result.intervalSeconds.coerceAtLeast(6)
                        intervalMs = nextSec * 1000L
                        currentRecord = currentRecord.copy(intervalSeconds = nextSec)
                        activePendingDeviceFlow = currentRecord
                        repository.updatePendingDeviceFlowInterval(nextSec)
                        _githubState.update {
                            it.copy(deviceFlowStatusText = "Waiting for GitHub (checking every ${nextSec}s)...")
                        }
                    }
                    is DevicePollResult.TransientError -> {
                        // Do NOT cancel when returning from Chrome Custom Tab or on slow mobile data!
                        _githubState.update {
                            it.copy(deviceFlowStatusText = "Slow network — retrying GitHub check...")
                        }
                    }
                    is DevicePollResult.FatalError -> {
                        activePendingDeviceFlow = null
                        repository.clearPendingDeviceFlow()
                        _githubState.update {
                            it.copy(
                                activeDeviceCode = null,
                                isPollingDeviceFlow = false,
                                deviceFlowStatusText = "",
                                error = result.message,
                            )
                        }
                        return@launch
                    }
                }
            }
            activePendingDeviceFlow = null
            repository.clearPendingDeviceFlow()
            _githubState.update {
                it.copy(
                    activeDeviceCode = null,
                    isPollingDeviceFlow = false,
                    deviceFlowStatusText = "",
                    error = "Device code expired. Please try again.",
                )
            }
        }
    }

    /** Called automatically from MainActivity.onResume() and the manual "Check Login" button. */
    fun pollDeviceFlowImmediately() {
        if (isCompletingDeviceFlow) return
        val pending = activePendingDeviceFlow
        if (pending != null && System.currentTimeMillis() < pending.expiresAtMs) {
            if (deviceFlowJob?.isActive == true && _githubState.value.activeDeviceCode?.deviceCode == pending.deviceCode) {
                deviceFlowWakeUp.trySend(Unit)
            } else {
                resumeDeviceFlowPolling(pending, pollImmediately = true)
            }
            return
        }
        viewModelScope.launch {
            if (settings.value.githubLogin.isBlank()) {
                // If token was already saved earlier during a slow/dropped /user fetch, finish login now.
                if (repository.hasGitHubSession()) {
                    repository.refreshGitHubUserScopes().onSuccess {
                        _githubState.update { it.copy(error = null, sessionExpired = false) }
                        refreshGitHubRepos()
                    }
                    return@launch
                }
                val saved = repository.pendingDeviceFlow.first()
                if (saved != null && System.currentTimeMillis() < saved.expiresAtMs) {
                    resumeDeviceFlowPolling(saved, pollImmediately = true)
                }
            }
        }
    }

    fun cancelGitHubDeviceFlow() {
        isCompletingDeviceFlow = false
        deviceFlowJob?.cancel()
        activePendingDeviceFlow = null
        viewModelScope.launch { repository.clearPendingDeviceFlow() }
        _githubState.update {
            it.copy(activeDeviceCode = null, isPollingDeviceFlow = false, deviceFlowStatusText = "")
        }
    }

    fun saveGitHubOAuthConfig(clientId: String, clientSecret: String) {
        viewModelScope.launch {
            repository.saveGitHubOAuthClientSecret(clientSecret)
            if (clientId.isNotBlank()) {
                repository.updateOAuthClients(
                    github = clientId,
                    gitlab = settings.value.gitlabOAuthClientId,
                    gitea = settings.value.giteaOAuthClientId,
                    giteaUrl = settings.value.giteaInstanceUrl,
                )
            }
        }
    }

    fun hasGitHubClientSecret(): Boolean = repository.hasGitHubOAuthClientSecret()

    fun signOutGitHub() {
        actionsPollJob?.cancel()
        activePendingDeviceFlow = null
        isCompletingDeviceFlow = false
        deviceFlowJob?.cancel()
        viewModelScope.launch {
            repository.signOutGitHub()
            _githubState.value = GitHubUiState()
            _actionsState.value = ActionsUiState()
            _repoExtrasState.value = RepoExtrasUiState()
            emitMessage("Signed out of GitHub")
        }
    }

    fun reconnectGitHub(clientId: String = settings.value.githubOAuthClientId) {
        val effectiveId = clientId.trim().ifBlank { com.example.data.local.AppPreferences.DEFAULT_GITHUB_OAUTH_CLIENT_ID }
        startGitHubDeviceFlow(effectiveId)
    }

    fun refreshGitHubRepos() {
        viewModelScope.launch {
            _githubState.update { it.copy(isLoading = true, error = null) }
            repository.refreshGitHubUserScopes()
            repository.fetchAllGitHubRepos()
                .onSuccess { list ->
                    _githubState.update {
                        it.copy(isLoading = false, repos = list, error = null, sessionExpired = false)
                    }
                    val currentSelected = _actionsState.value.selectedRepo
                    if (currentSelected == null && list.isNotEmpty()) {
                        selectActionsRepo(list.first())
                    }
                }
                .onFailure { err ->
                    val expired = GitHubApiClient.isUnauthorizedError(err) && !repository.hasRefreshToken()
                    _githubState.update {
                        it.copy(
                            isLoading = false,
                            sessionExpired = expired || it.sessionExpired,
                            error = if (expired) {
                                "GitHub session expired. Tap Reconnect to sign in again."
                            } else {
                                err.message ?: "Failed to load GitHub repositories"
                            },
                        )
                    }
                }
        }
    }

    // --- GitHub Actions (APK Builds) ---

    fun selectActionsRepo(repo: GitHubRepo) {
        _actionsState.update {
            ActionsUiState(
                selectedRepo = repo,
                selectedBranch = repo.defaultBranch.ifBlank { "main" },
                isLoading = true,
            )
        }
        refreshActionsData(repo)
    }

    fun selectActionsBranch(branch: String) {
        _actionsState.update { it.copy(selectedBranch = branch) }
    }

    fun refreshActionsData(targetRepo: GitHubRepo? = _actionsState.value.selectedRepo) {
        val repo = targetRepo ?: return
        val owner = repo.ownerLogin.ifBlank { repo.fullName.substringBefore('/') }
        val repoName = repo.name
        if (owner.isBlank() || repoName.isBlank()) return

        viewModelScope.launch {
            _actionsState.update { it.copy(isLoading = true, error = null) }
            val branchesRes = repository.listRepoBranches(owner, repoName)
            val workflowsRes = repository.listRepoWorkflows(owner, repoName)
            val runsRes = repository.listRepoWorkflowRuns(owner, repoName)
            val branchList = branchesRes.getOrDefault(listOf(repo.defaultBranch.ifBlank { "main" }))
            val activeBranch = _actionsState.value.selectedBranch.takeIf { it in branchList }
                ?: repo.defaultBranch.takeIf { it in branchList }
                ?: branchList.firstOrNull().orEmpty().ifBlank { "main" }
            val projectType = runCatching {
                repository.detectRepoProjectType(owner, repoName, activeBranch)
            }.getOrDefault(ApkProjectType.ANDROID_GRADLE)

            val firstErr = workflowsRes.exceptionOrNull()?.message ?: runsRes.exceptionOrNull()?.message
            val runs = runsRes.getOrDefault(emptyList())
            val prevExpanded = _actionsState.value.expandedRunId
            val autoExpandId = prevExpanded?.takeIf { id -> runs.any { it.id == id } }
                ?: runs.firstOrNull { !it.isActive && it.conclusion == "success" }?.id

            _actionsState.update {
                it.copy(
                    branches = branchList,
                    selectedBranch = activeBranch,
                    workflows = workflowsRes.getOrDefault(emptyList()),
                    runs = runs,
                    expandedRunId = autoExpandId,
                    detectedProjectType = projectType,
                    isLoading = false,
                    error = firstErr,
                )
            }

            // Pre-load artifacts for the 5 most recent completed runs so Download buttons appear immediately
            val completedRuns = runs.filter { !it.isActive }.take(5)
            for (run in completedRuns) {
                val arts = repository.listRunArtifacts(owner, repoName, run.id).getOrNull()
                if (arts != null) {
                    _actionsState.update { state ->
                        state.copy(artifactsByRunId = state.artifactsByRunId + (run.id to arts))
                    }
                }
            }
            if (autoExpandId != null && _actionsState.value.jobsByRunId[autoExpandId] == null) {
                val jobs = repository.listRunJobs(owner, repoName, autoExpandId).getOrNull()
                if (jobs != null) {
                    _actionsState.update { state ->
                        state.copy(jobsByRunId = state.jobsByRunId + (autoExpandId to jobs))
                    }
                }
            }

            scheduleActionsPollingIfNeeded(repo, runs)
        }
    }

    private fun scheduleActionsPollingIfNeeded(repo: GitHubRepo, runs: List<GitHubWorkflowRun>) {
        actionsPollJob?.cancel()
        if (runs.none { it.isActive }) return
        val owner = repo.ownerLogin.ifBlank { repo.fullName.substringBefore('/') }
        actionsPollJob = viewModelScope.launch {
            var attempts = 0
            while (attempts < 45) {
                delay(8000L)
                attempts++
                if (_actionsState.value.selectedRepo?.id != repo.id) return@launch
                val freshRuns = repository.listRepoWorkflowRuns(owner, repo.name).getOrNull() ?: continue
                _actionsState.update { it.copy(runs = freshRuns) }
                val expandedId = _actionsState.value.expandedRunId
                if (expandedId != null && freshRuns.any { it.id == expandedId }) {
                    val jobs = repository.listRunJobs(owner, repo.name, expandedId).getOrNull()
                    val artifacts = repository.listRunArtifacts(owner, repo.name, expandedId).getOrNull()
                    _actionsState.update { state ->
                        state.copy(
                            jobsByRunId = if (jobs != null) state.jobsByRunId + (expandedId to jobs) else state.jobsByRunId,
                            artifactsByRunId = if (artifacts != null) state.artifactsByRunId + (expandedId to artifacts) else state.artifactsByRunId,
                        )
                    }
                }
                if (freshRuns.none { it.isActive }) return@launch
            }
        }
    }

    fun triggerApkBuild(workflowId: Long) {
        val repo = _actionsState.value.selectedRepo ?: return
        val branch = _actionsState.value.selectedBranch.ifBlank { repo.defaultBranch.ifBlank { "main" } }
        val owner = repo.ownerLogin.ifBlank { repo.fullName.substringBefore('/') }
        viewModelScope.launch {
            _actionsState.update { it.copy(isTriggering = true, error = null) }
            repository.dispatchRepoWorkflow(owner, repo.name, workflowId, branch)
                .onSuccess {
                    emitMessage("APK build started on branch '$branch'")
                    delay(1800L)
                    refreshActionsData(repo)
                }
                .onFailure { err ->
                    val msg = err.message ?: "Failed to start APK build"
                    _actionsState.update { it.copy(error = msg) }
                    emitMessage(msg)
                }
            _actionsState.update { it.copy(isTriggering = false) }
        }
    }

    fun addApkWorkflowToRepo(projectType: ApkProjectType) {
        val repo = _actionsState.value.selectedRepo ?: return
        val branch = _actionsState.value.selectedBranch.ifBlank { repo.defaultBranch.ifBlank { "main" } }
        val owner = repo.ownerLogin.ifBlank { repo.fullName.substringBefore('/') }
        viewModelScope.launch {
            _actionsState.update { it.copy(isTriggering = true, error = null) }
            repository.installApkBuildWorkflow(owner, repo.name, branch, projectType)
                .onSuccess { path ->
                    emitMessage("Added $path to ${repo.name} ($branch)")
                    delay(1500L)
                    refreshActionsData(repo)
                }
                .onFailure { err ->
                    val msg = err.message ?: "Failed to add build workflow"
                    _actionsState.update { it.copy(error = msg) }
                    emitMessage(msg)
                }
            _actionsState.update { it.copy(isTriggering = false) }
        }
    }

    fun toggleRunDetails(runId: Long) {
        val state = _actionsState.value
        if (state.expandedRunId == runId) {
            _actionsState.update { it.copy(expandedRunId = null) }
            return
        }
        val repo = state.selectedRepo ?: return
        val owner = repo.ownerLogin.ifBlank { repo.fullName.substringBefore('/') }
        _actionsState.update { it.copy(expandedRunId = runId, loadingRunDetailsId = runId) }
        viewModelScope.launch {
            val jobs = repository.listRunJobs(owner, repo.name, runId).getOrDefault(emptyList())
            val artifacts = repository.listRunArtifacts(owner, repo.name, runId).getOrDefault(emptyList())
            _actionsState.update { current ->
                current.copy(
                    jobsByRunId = current.jobsByRunId + (runId to jobs),
                    artifactsByRunId = current.artifactsByRunId + (runId to artifacts),
                    loadingRunDetailsId = if (current.loadingRunDetailsId == runId) null else current.loadingRunDetailsId,
                )
            }
        }
    }

    fun rerunActionsWorkflow(runId: Long) {
        val repo = _actionsState.value.selectedRepo ?: return
        val owner = repo.ownerLogin.ifBlank { repo.fullName.substringBefore('/') }
        viewModelScope.launch {
            repository.rerunRepoWorkflow(owner, repo.name, runId)
                .onSuccess {
                    emitMessage("Re-running workflow...")
                    delay(1500L)
                    refreshActionsData(repo)
                }
                .onFailure { emitMessage(it.message ?: "Re-run failed") }
        }
    }

    fun cancelActionsWorkflow(runId: Long) {
        val repo = _actionsState.value.selectedRepo ?: return
        val owner = repo.ownerLogin.ifBlank { repo.fullName.substringBefore('/') }
        viewModelScope.launch {
            repository.cancelRepoWorkflow(owner, repo.name, runId)
                .onSuccess {
                    emitMessage("Cancelling workflow run...")
                    delay(1500L)
                    refreshActionsData(repo)
                }
                .onFailure { emitMessage(it.message ?: "Cancel failed") }
        }
    }

    fun downloadArtifactApk(artifact: GitHubArtifact) {
        val repo = _actionsState.value.selectedRepo
        val owner = repo?.ownerLogin?.ifBlank { repo.fullName.substringBefore('/') }.orEmpty()
        val repoName = repo?.name.orEmpty()
        viewModelScope.launch {
            _actionsState.update {
                it.copy(
                    downloadingArtifactId = artifact.id,
                    downloadProgressBytes = 0L,
                    downloadTotalBytes = artifact.sizeInBytes,
                    downloadErrorByArtifactId = it.downloadErrorByArtifactId - artifact.id,
                    error = null,
                )
            }
            repository.downloadAndSaveArtifact(
                artifact = artifact,
                fallbackOwner = owner,
                fallbackRepo = repoName,
                onProgress = { read, total ->
                    _actionsState.update { state ->
                        if (state.downloadingArtifactId == artifact.id) {
                            state.copy(downloadProgressBytes = read, downloadTotalBytes = total)
                        } else {
                            state
                        }
                    }
                },
            )
                .onSuccess { savedList ->
                    val first = savedList.firstOrNull()
                    _actionsState.update { state ->
                        state.copy(
                            lastDownloadedApk = first,
                            downloadedFilesByArtifactId = state.downloadedFilesByArtifactId + (artifact.id to savedList),
                            downloadErrorByArtifactId = state.downloadErrorByArtifactId - artifact.id,
                        )
                    }
                    val label = if (savedList.size > 1) {
                        "Saved ${savedList.size} files to Downloads/GitNconnect"
                    } else {
                        "Saved to ${first?.savedLocationLabel ?: "Downloads/GitNconnect"}"
                    }
                    emitMessage(label)
                }
                .onFailure { err ->
                    val msg = err.message ?: "Failed to download artifact"
                    _actionsState.update { state ->
                        state.copy(
                            error = msg,
                            downloadErrorByArtifactId = state.downloadErrorByArtifactId + (artifact.id to msg),
                        )
                    }
                    emitMessage(msg)
                }
            _actionsState.update {
                it.copy(
                    downloadingArtifactId = null,
                    downloadProgressBytes = 0L,
                    downloadTotalBytes = 0L,
                )
            }
        }
    }

    // --- GitHub Repository Management (Edit / Delete / Star / Issues / PRs) ---

    fun updateGitHubRepo(
        repo: GitHubRepo,
        newName: String,
        description: String,
        homepage: String,
        isPrivate: Boolean,
        defaultBranch: String,
        hasIssues: Boolean,
        hasWiki: Boolean,
        archived: Boolean,
        topics: List<String>,
    ) {
        val owner = repo.ownerLogin.ifBlank { repo.fullName.substringBefore('/') }
        viewModelScope.launch {
            _githubState.update { it.copy(isLoading = true, error = null) }
            repository.updateGitHubRepository(
                owner = owner,
                currentRepoName = repo.name,
                newName = newName,
                description = description,
                homepage = homepage,
                isPrivate = isPrivate,
                defaultBranch = defaultBranch,
                hasIssues = hasIssues,
                hasWiki = hasWiki,
                archived = archived,
                topics = topics,
            ).onSuccess { updated ->
                _githubState.update { state ->
                    state.copy(
                        isLoading = false,
                        repos = state.repos.map { if (it.id == repo.id) updated else it },
                    )
                }
                if (_actionsState.value.selectedRepo?.id == repo.id) {
                    _actionsState.update { it.copy(selectedRepo = updated, selectedBranch = updated.defaultBranch) }
                }
                emitMessage("Updated ${updated.fullName}")
            }.onFailure { err ->
                val msg = err.message ?: "Failed to update repository"
                _githubState.update { it.copy(isLoading = false, error = msg) }
                emitMessage(msg)
            }
        }
    }

    fun deleteGitHubRepo(repo: GitHubRepo) {
        val owner = repo.ownerLogin.ifBlank { repo.fullName.substringBefore('/') }
        viewModelScope.launch {
            _githubState.update { it.copy(isLoading = true, error = null) }
            repository.deleteGitHubRepository(owner, repo.name)
                .onSuccess {
                    _githubState.update { state ->
                        state.copy(
                            isLoading = false,
                            repos = state.repos.filterNot { it.id == repo.id },
                        )
                    }
                    if (_actionsState.value.selectedRepo?.id == repo.id) {
                        val nextRepo = _githubState.value.repos.firstOrNull()
                        if (nextRepo != null) selectActionsRepo(nextRepo)
                        else _actionsState.value = ActionsUiState()
                    }
                    emitMessage("Deleted ${repo.fullName} from GitHub")
                }
                .onFailure { err ->
                    val msg = err.message ?: "Failed to delete repository"
                    _githubState.update { it.copy(isLoading = false, error = msg) }
                    emitMessage(msg)
                }
        }
    }

    fun starGitHubRepo(repo: GitHubRepo) {
        val owner = repo.ownerLogin.ifBlank { repo.fullName.substringBefore('/') }
        viewModelScope.launch {
            repository.setGitHubRepoStarred(owner, repo.name, starred = true)
                .onSuccess {
                    emitMessage("Starred ${repo.fullName}")
                    refreshGitHubRepos()
                }
                .onFailure { emitMessage(it.message ?: "Could not star repository") }
        }
    }

    fun openRepoIssuesSheet(repo: GitHubRepo) {
        val owner = repo.ownerLogin.ifBlank { repo.fullName.substringBefore('/') }
        _repoExtrasState.value = RepoExtrasUiState(activeRepo = repo, isLoading = true)
        viewModelScope.launch {
            val issuesRes = repository.listGitHubIssues(owner, repo.name)
            val prsRes = repository.listGitHubPullRequests(owner, repo.name)
            val err = issuesRes.exceptionOrNull()?.message ?: prsRes.exceptionOrNull()?.message
            _repoExtrasState.update {
                it.copy(
                    issues = issuesRes.getOrDefault(emptyList()),
                    pullRequests = prsRes.getOrDefault(emptyList()),
                    isLoading = false,
                    error = err,
                )
            }
        }
    }

    fun closeRepoIssuesSheet() {
        _repoExtrasState.value = RepoExtrasUiState()
    }

    fun createGitHubIssue(title: String, body: String) {
        val repo = _repoExtrasState.value.activeRepo ?: return
        val owner = repo.ownerLogin.ifBlank { repo.fullName.substringBefore('/') }
        viewModelScope.launch {
            _repoExtrasState.update { it.copy(isCreatingIssue = true, error = null) }
            repository.createGitHubIssue(owner, repo.name, title, body)
                .onSuccess { created ->
                    _repoExtrasState.update { state ->
                        state.copy(
                            isCreatingIssue = false,
                            issues = listOf(created) + state.issues,
                        )
                    }
                    emitMessage("Created issue #${created.number}")
                }
                .onFailure { err ->
                    val msg = err.message ?: "Failed to create issue"
                    _repoExtrasState.update { it.copy(isCreatingIssue = false, error = msg) }
                    emitMessage(msg)
                }
        }
    }

    fun createGitHubRepoAndClone(
        name: String,
        description: String,
        isPrivate: Boolean,
        linkedFolderUri: Uri?,
        autoSync: Boolean,
        onCreated: (String) -> Unit,
    ) {
        viewModelScope.launch {
            _isCloningOrCreating.value = true
            _cloneProgress.value = "Creating GitHub repository..."
            repository.createGitHubRepository(name, description, isPrivate)
                .onSuccess { ghRepo ->
                    refreshGitHubRepos()
                    cloneRemoteRepo(
                        name = ghRepo.name,
                        remoteUrl = ghRepo.cloneUrl,
                        username = ghRepo.ownerLogin,
                        token = "",
                        autoSync = autoSync,
                        intervalMinutes = 30,
                        wifiOnly = true,
                        syncSubmodules = false,
                        linkedFolderUri = linkedFolderUri,
                        autoCommitOnSync = true,
                        onCreated = onCreated,
                    )
                }
                .onFailure { err ->
                    _isCloningOrCreating.value = false
                    _cloneProgress.value = ""
                    emitMessage(err.message ?: "Failed to create GitHub repository")
                }
        }
    }

    // --- Local Storage Folder Linking ---

    fun resolveFolderName(uri: Uri): String = repository.folderBridge.resolveFolderDisplayName(uri)

    fun linkLocalFolder(repoId: String, treeUri: Uri) {
        viewModelScope.launch {
            _workspace.update { it.copy(isBusy = true, busyMessage = "Clearing folder & cloning files...") }
            runCatching {
                repository.linkLocalFolder(repoId, treeUri) { progress ->
                    if (_workspace.value.repo?.id == repoId) {
                        _workspace.update { it.copy(busyMessage = progress) }
                    }
                }
            }
                .onSuccess { updated ->
                    if (_workspace.value.repo?.id == repoId) {
                        _workspace.update { it.copy(repo = updated) }
                        loadWorkspace(repoId)
                    }
                    emitMessage(updated.lastSyncMessage.ifBlank { "Linked folder '${updated.linkedFolderName}'" })
                }
                .onFailure { err ->
                    if (_workspace.value.repo?.id == repoId) {
                        loadWorkspace(repoId)
                    } else {
                        _workspace.update { it.copy(isBusy = false, busyMessage = "") }
                    }
                    emitMessage("Failed to link folder: ${err.message}")
                }
        }
    }

    fun unlinkLocalFolder(repoId: String) {
        viewModelScope.launch {
            repository.unlinkLocalFolder(repoId)
            emitMessage("Unlinked phone storage folder")
            if (_workspace.value.repo?.id == repoId) {
                loadWorkspace(repoId)
            }
        }
    }

    // --- Repository Management ---

    fun initLocalRepo(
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
        onCreated: (String) -> Unit,
    ) {
        viewModelScope.launch {
            _isCloningOrCreating.value = true
            _cloneProgress.value = "Initializing local repository..."
            runCatching {
                repository.initLocalRepository(
                    name = name,
                    defaultBranch = defaultBranch,
                    remoteUrl = remoteUrl,
                    username = username,
                    token = token,
                    autoSync = autoSync,
                    intervalMinutes = intervalMinutes,
                    wifiOnly = wifiOnly,
                    linkedFolderUri = linkedFolderUri,
                    autoCommitOnSync = autoCommitOnSync,
                )
            }.onSuccess { entity ->
                emitMessage("Created ${entity.name}")
                onCreated(entity.id)
            }.onFailure { err ->
                emitMessage(err.message ?: "Failed to initialize repository")
            }
            _isCloningOrCreating.value = false
            _cloneProgress.value = ""
        }
    }

    fun cloneRemoteRepo(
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
        onCreated: (String) -> Unit,
    ) {
        viewModelScope.launch {
            _isCloningOrCreating.value = true
            _cloneProgress.value = "Cloning from remote..."
            runCatching {
                repository.cloneRemoteRepository(
                    name = name,
                    remoteUrl = remoteUrl,
                    username = username,
                    token = token,
                    autoSync = autoSync,
                    intervalMinutes = intervalMinutes,
                    wifiOnly = wifiOnly,
                    syncSubmodules = syncSubmodules,
                    linkedFolderUri = linkedFolderUri,
                    autoCommitOnSync = autoCommitOnSync,
                    onProgress = { step -> _cloneProgress.value = step },
                )
            }.onSuccess { entity ->
                emitMessage("Cloned ${entity.name}")
                onCreated(entity.id)
            }.onFailure { err ->
                emitMessage("Clone failed: ${err.message ?: "check URL and credentials"}")
            }
            _isCloningOrCreating.value = false
            _cloneProgress.value = ""
        }
    }

    fun syncRepoNow(repoId: String) {
        viewModelScope.launch {
            val isActive = _workspace.value.repo?.id == repoId
            if (isActive) {
                _workspace.update { it.copy(isBusy = true, busyMessage = "Syncing with origin...") }
            }
            val result = repository.syncRepository(repoId) { progressText ->
                if (_workspace.value.repo?.id == repoId) {
                    _workspace.update { it.copy(isBusy = true, busyMessage = progressText) }
                }
            }
            emitMessage(result.message)
            if (_workspace.value.repo?.id == repoId) {
                val activeRepo = _workspace.value.repo
                if (activeRepo != null) {
                    refreshWorkspaceInternal(activeRepo, skipLinkedFolderSync = true)
                } else {
                    loadWorkspace(repoId)
                }
            }
        }
    }

    fun syncAllNow() {
        repository.triggerImmediateSyncAll()
        emitMessage("Two-way sync queued for repositories")
    }

    fun deleteRepo(repoId: String, onDeleted: () -> Unit = {}) {
        viewModelScope.launch {
            repository.deleteRepository(repoId)
            if (_workspace.value.repo?.id == repoId) {
                _workspace.value = RepoWorkspaceUiState()
            }
            emitMessage("Repository removed from GitNconnect")
            onDeleted()
        }
    }

    // --- Active Repository Workspace ---

    fun loadWorkspace(repoId: String) {
        if (_workspace.value.repo?.id == repoId && _workspace.value.isBusy) return
        viewModelScope.launch {
            val repo = repository.getRepository(repoId)
            if (repo == null) {
                _workspace.value = RepoWorkspaceUiState()
                return@launch
            }
            _workspace.update {
                it.copy(
                    repo = if (it.repo?.id == repoId) it.repo else repo,
                    isBusy = true,
                    busyMessage = "Loading workspace...",
                )
            }
            // Never run a full linked-folder SAF scan just to open a workspace —
            // mirror linked phone folders only on explicit Sync so large repos open instantaneously.
            refreshWorkspaceInternal(repo, keepCurrentPath = true, skipLinkedFolderSync = true)
        }
    }

    private suspend fun refreshWorkspaceInternal(
        repo: RepositoryEntity,
        keepCurrentPath: Boolean = true,
        skipLinkedFolderSync: Boolean = false,
    ) {
        val subPath = if (keepCurrentPath) _workspace.value.currentSubPath else ""
        val status = runCatching {
            repository.getStatus(repo, skipLinkedFolderSync = skipLinkedFolderSync)
        }.getOrNull()
        val commits = runCatching { repository.getCommits(repo) }.getOrDefault(emptyList())
        val branches = runCatching { repository.getBranches(repo) }.getOrDefault(emptyList())
        val files = runCatching { repository.listFiles(repo, subPath) }.getOrDefault(emptyList())
        val deps = runCatching { repository.scanRepoDependencies(repo) }.getOrDefault(emptyList())
        val freshRepo = repository.getRepository(repo.id) ?: repo

        _workspace.update {
            it.copy(
                repo = freshRepo,
                status = status,
                commits = commits,
                branches = branches,
                currentSubPath = subPath,
                files = files,
                repoDependencies = deps,
                isBusy = false,
                busyMessage = "",
                importProgress = null,
                canCancelImport = false,
            )
        }
    }

    fun pullCurrentRepo() {
        val repo = _workspace.value.repo ?: return
        viewModelScope.launch {
            _workspace.update { it.copy(isBusy = true, busyMessage = "Pulling from origin...") }
            val res = repository.pullRepository(repo.id) { progressText ->
                _workspace.update { it.copy(isBusy = true, busyMessage = progressText) }
            }
            emitMessage(res.message)
            refreshWorkspaceInternal(repo, skipLinkedFolderSync = true)
        }
    }

    fun pushCurrentRepo() {
        val repo = _workspace.value.repo ?: return
        viewModelScope.launch {
            _workspace.update { it.copy(isBusy = true, busyMessage = "Pushing to origin...") }
            val res = repository.pushRepository(repo.id) { progressText ->
                _workspace.update { it.copy(isBusy = true, busyMessage = progressText) }
            }
            emitMessage(res.message)
            refreshWorkspaceInternal(repo, skipLinkedFolderSync = true)
        }
    }

    fun stageFile(path: String) {
        val repo = _workspace.value.repo ?: return
        viewModelScope.launch {
            runCatching { repository.stageFile(repo, path) }
                .onFailure { emitMessage(it.message ?: "Stage failed") }
            refreshWorkspaceInternal(repo)
        }
    }

    fun stageAll() {
        val repo = _workspace.value.repo ?: return
        viewModelScope.launch {
            runCatching { repository.stageAll(repo) }
                .onFailure { emitMessage(it.message ?: "Stage all failed") }
            refreshWorkspaceInternal(repo)
        }
    }

    fun unstageFile(path: String) {
        val repo = _workspace.value.repo ?: return
        viewModelScope.launch {
            runCatching { repository.unstageFile(repo, path) }
                .onFailure { emitMessage(it.message ?: "Unstage failed") }
            refreshWorkspaceInternal(repo)
        }
    }

    fun updateDraftCommitMessage(msg: String) {
        _workspace.update { it.copy(draftCommitMessage = msg) }
    }

    fun draftCommitMessageWithAi() {
        val repo = _workspace.value.repo ?: return
        viewModelScope.launch {
            val draft = runCatching { repository.draftCommitMessage(repo) }
                .getOrElse { "chore: update workspace" }
            _workspace.update { it.copy(draftCommitMessage = draft) }
        }
    }

    fun commitChanges(message: String) {
        val repo = _workspace.value.repo ?: return
        viewModelScope.launch {
            if (message.isBlank()) {
                emitMessage("Enter a commit message first")
                return@launch
            }
            _workspace.update { it.copy(isBusy = true, busyMessage = "Creating commit...") }
            runCatching {
                val status = repository.getStatus(repo, skipLinkedFolderSync = true)
                if (status.staged.isEmpty() && status.unstaged.isNotEmpty()) {
                    repository.stageAll(repo)
                }
                repository.commit(repo, message)
            }.onSuccess { info ->
                _workspace.update {
                    it.copy(draftCommitMessage = "", activeDiffText = "", activeDiffPath = null)
                }
                emitMessage("Committed ${info.shortSha}")
            }.onFailure { err ->
                emitMessage(err.message ?: "Commit failed")
            }
            refreshWorkspaceInternal(repo, skipLinkedFolderSync = true)
        }
    }

    fun commitAndPushChanges(message: String) {
        val repo = _workspace.value.repo ?: return
        viewModelScope.launch {
            _workspace.update { it.copy(isBusy = true, busyMessage = "Preparing commit & push...") }
            val commitRes = runCatching {
                val status = repository.getStatus(repo, skipLinkedFolderSync = true)
                if (status.isClean && status.aheadCount == 0) {
                    return@runCatching null
                }
                if (status.isClean && status.aheadCount > 0) {
                    return@runCatching null
                }
                if (status.staged.isEmpty() && status.unstaged.isNotEmpty()) {
                    _workspace.update { it.copy(isBusy = true, busyMessage = "Staging changes...") }
                    repository.stageAll(repo)
                }
                val finalMessage = message.trim().ifBlank {
                    runCatching { repository.draftCommitMessage(repo) }
                        .getOrElse { "chore: update ${repo.name}" }
                }
                _workspace.update { it.copy(isBusy = true, busyMessage = "Creating commit...") }
                repository.commit(repo, finalMessage)
            }

            if (commitRes.isFailure) {
                emitMessage(commitRes.exceptionOrNull()?.message ?: "Commit failed")
                refreshWorkspaceInternal(repo, skipLinkedFolderSync = true)
                return@launch
            }

            val commitInfo = commitRes.getOrNull()
            if (commitInfo != null) {
                _workspace.update {
                    it.copy(draftCommitMessage = "", activeDiffText = "", activeDiffPath = null)
                }
            }

            _workspace.update { it.copy(isBusy = true, busyMessage = "Pushing to origin...") }
            val pushRes = repository.pushRepository(repo.id) { progressText ->
                _workspace.update { it.copy(isBusy = true, busyMessage = progressText) }
            }
            val combinedMsg = when {
                commitInfo != null && pushRes.success -> "Committed ${commitInfo.shortSha} • ${pushRes.message}"
                commitInfo != null && !pushRes.success -> "Committed ${commitInfo.shortSha}, but push failed: ${pushRes.message}"
                else -> pushRes.message
            }
            emitMessage(combinedMsg)
            refreshWorkspaceInternal(repo, skipLinkedFolderSync = true)
        }
    }

    fun inspectWorkingDiff(path: String?) {
        val repo = _workspace.value.repo ?: return
        viewModelScope.launch {
            val diff = runCatching { repository.getWorkingDiff(repo, path) }
                .getOrElse { "Unable to generate diff: ${it.message}" }
            _workspace.update {
                it.copy(
                    activeDiffPath = path ?: "All pending changes",
                    activeDiffText = diff.ifBlank { "No textual diff available." },
                )
            }
        }
    }

    fun clearWorkingDiff() {
        _workspace.update { it.copy(activeDiffPath = null, activeDiffText = "") }
    }

    fun inspectCommitDiff(sha: String) {
        val repo = _workspace.value.repo ?: return
        viewModelScope.launch {
            if (_workspace.value.selectedCommitSha == sha) {
                _workspace.update { it.copy(selectedCommitSha = null, selectedCommitDiff = "") }
                return@launch
            }
            val diff = runCatching { repository.getCommitDiff(repo, sha) }
                .getOrElse { "Unable to load commit diff: ${it.message}" }
            _workspace.update {
                it.copy(
                    selectedCommitSha = sha,
                    selectedCommitDiff = diff.ifBlank { "Initial or empty commit diff." },
                )
            }
        }
    }

    fun createBranch(branchName: String) {
        val repo = _workspace.value.repo ?: return
        viewModelScope.launch {
            runCatching { repository.createBranch(repo, branchName) }
                .onSuccess { emitMessage("Switched to new branch $branchName") }
                .onFailure { emitMessage(it.message ?: "Failed to create branch") }
            refreshWorkspaceInternal(repo)
        }
    }

    fun checkoutBranch(shortName: String) {
        val repo = _workspace.value.repo ?: return
        viewModelScope.launch {
            runCatching { repository.checkoutBranch(repo, shortName) }
                .onSuccess { emitMessage("Checked out $shortName") }
                .onFailure { emitMessage(it.message ?: "Checkout failed") }
            refreshWorkspaceInternal(repo)
        }
    }

    fun navigateDirectory(subPath: String) {
        val repo = _workspace.value.repo ?: return
        viewModelScope.launch {
            val files = runCatching { repository.listFiles(repo, subPath) }.getOrDefault(emptyList())
            _workspace.update { it.copy(currentSubPath = subPath, files = files) }
        }
    }

    fun openFileInEditor(relativePath: String) {
        val existingTab = _workspace.value.openTabs.firstOrNull { it.path == relativePath }
        if (existingTab != null) {
            _workspace.update {
                it.copy(
                    openFilePath = existingTab.path,
                    openFileContent = existingTab.content,
                    isFileDirty = existingTab.isDirty,
                )
            }
            return
        }
        val repo = _workspace.value.repo ?: return
        viewModelScope.launch {
            runCatching { repository.readFile(repo, relativePath) }
                .onSuccess { text ->
                    _workspace.update { state ->
                        val newTab = OpenEditorTab(path = relativePath, content = text, isDirty = false)
                        val updatedTabs = state.openTabs.filterNot { it.path == relativePath } + newTab
                        state.copy(
                            openFilePath = relativePath,
                            openFileContent = text,
                            isFileDirty = false,
                            openTabs = updatedTabs,
                        )
                    }
                }
                .onFailure { err ->
                    emitMessage(err.message ?: "Unable to open file")
                }
        }
    }

    fun selectEditorTab(path: String) {
        val tab = _workspace.value.openTabs.firstOrNull { it.path == path } ?: return
        _workspace.update {
            it.copy(
                openFilePath = tab.path,
                openFileContent = tab.content,
                isFileDirty = tab.isDirty,
            )
        }
    }

    fun closeEditorTab(path: String) {
        _workspace.update { state ->
            val remaining = state.openTabs.filterNot { it.path == path }
            if (state.openFilePath != path) {
                state.copy(openTabs = remaining)
            } else {
                val next = remaining.lastOrNull()
                state.copy(
                    openTabs = remaining,
                    openFilePath = next?.path,
                    openFileContent = next?.content.orEmpty(),
                    isFileDirty = next?.isDirty ?: false,
                )
            }
        }
    }

    fun changeEditorLanguage(languageId: String) {
        val active = _workspace.value.openFilePath ?: return
        _workspace.update { state ->
            state.copy(
                openTabs = state.openTabs.map { tab ->
                    if (tab.path == active) tab.copy(languageOverrideId = languageId) else tab
                },
            )
        }
    }

    fun updateOpenFileContent(newText: String) {
        _workspace.update { state ->
            val active = state.openFilePath
            state.copy(
                openFileContent = newText,
                isFileDirty = true,
                openTabs = state.openTabs.map { tab ->
                    if (tab.path == active) tab.copy(content = newText, isDirty = true) else tab
                },
            )
        }
    }

    fun saveOpenFile() {
        val repo = _workspace.value.repo ?: return
        val path = _workspace.value.openFilePath ?: return
        val content = _workspace.value.openFileContent
        viewModelScope.launch {
            runCatching { repository.writeFile(repo, path, content) }
                .onSuccess {
                    _workspace.update { state ->
                        state.copy(
                            isFileDirty = false,
                            openTabs = state.openTabs.map { tab ->
                                if (tab.path == path) tab.copy(isDirty = false) else tab
                            },
                        )
                    }
                    emitMessage("Saved $path")
                    refreshWorkspaceInternal(repo)
                }
                .onFailure { err ->
                    emitMessage(err.message ?: "Save failed")
                }
        }
    }

    fun closeEditor() {
        _workspace.update { it.copy(openFilePath = null, openFileContent = "", isFileDirty = false) }
    }

    fun createNewFile(fileName: String, initialContent: String = "") {
        val repo = _workspace.value.repo ?: return
        val clean = fileName.trim().trimStart('/')
        if (clean.isBlank()) return
        val prefix = _workspace.value.currentSubPath
        val relPath = if (prefix.isBlank()) clean else "$prefix/$clean"
        viewModelScope.launch {
            runCatching {
                repository.writeFile(repo, relPath, initialContent)
            }.onSuccess {
                refreshWorkspaceInternal(repo)
                openFileInEditor(relPath)
            }.onFailure { emitMessage(it.message ?: "Could not create file") }
        }
    }

    fun createNewFolder(folderName: String) {
        val repo = _workspace.value.repo ?: return
        val clean = folderName.trim().trimStart('/')
        if (clean.isBlank()) return
        val prefix = _workspace.value.currentSubPath
        val relPath = if (prefix.isBlank()) clean else "$prefix/$clean"
        viewModelScope.launch {
            runCatching { repository.createFolder(repo, relPath) }
                .onSuccess { refreshWorkspaceInternal(repo) }
                .onFailure { emitMessage(it.message ?: "Could not create folder") }
        }
    }

    fun deleteFileEntry(relativePath: String) {
        val repo = _workspace.value.repo ?: return
        viewModelScope.launch {
            runCatching { repository.deleteWorkspaceEntry(repo, relativePath) }
                .onSuccess {
                    closeEditorTab(relativePath)
                    emitMessage("Deleted $relativePath")
                    refreshWorkspaceInternal(repo, skipLinkedFolderSync = true)
                }
                .onFailure { emitMessage(it.message ?: "Delete failed") }
        }
    }

    fun cancelActiveImport() {
        val job = activeImportJob ?: return
        job.cancel()
        activeImportJob = null
        _workspace.update {
            it.copy(
                isBusy = false,
                importProgress = null,
                canCancelImport = false,
                busyMessage = "",
            )
        }
        emitMessage("Import cancelled")
        val repo = _workspace.value.repo
        if (repo != null) {
            viewModelScope.launch {
                refreshWorkspaceInternal(repo, keepCurrentPath = true, skipLinkedFolderSync = true)
            }
        }
    }

    fun importFilesIntoRepo(uris: List<Uri>, autoStage: Boolean = true) {
        val repo = _workspace.value.repo ?: return
        if (uris.isEmpty()) return
        val targetSubPath = _workspace.value.currentSubPath
        activeImportJob?.cancel()
        activeImportJob = viewModelScope.launch {
            _workspace.update {
                it.copy(
                    isBusy = true,
                    importProgress = 0f,
                    canCancelImport = true,
                    busyMessage = "Importing ${uris.size} file${if (uris.size == 1) "" else "s"}...",
                )
            }
            try {
                val result = repository.importFilesToRepo(
                    repo = repo,
                    targetSubPath = targetSubPath,
                    uris = uris,
                    autoStage = autoStage,
                    onProgress = { p ->
                        val frac = if (p.totalDiscovered > 0) {
                            (p.copied.toFloat() / p.totalDiscovered).coerceIn(0f, 1f)
                        } else null
                        val sizeStr = com.example.sync.LocalFolderBridge.formatByteSize(p.bytesCopied)
                        val label = "Importing ${p.copied}/${p.totalDiscovered} ($sizeStr) • ${p.currentName}"
                        _workspace.update {
                            it.copy(isBusy = true, importProgress = frac, canCancelImport = true, busyMessage = label)
                        }
                    },
                    onStagingProgress = { done, total ->
                        val frac = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
                        _workspace.update {
                            it.copy(
                                isBusy = true,
                                importProgress = frac,
                                canCancelImport = true,
                                busyMessage = "Staging $done/$total files...",
                            )
                        }
                    },
                )
                val sizeLabel = com.example.sync.LocalFolderBridge.formatByteSize(result.bytesCopied)
                val destLabel = if (targetSubPath.isBlank()) "/" else "/$targetSubPath"
                val errSuffix = if (result.errors > 0) " (${result.errors} skipped)" else ""
                val stageSuffix = if (autoStage && result.filesCopied > 0) " • Staged" else ""
                emitMessage("Added ${result.filesCopied} file${if (result.filesCopied == 1) "" else "s"} ($sizeLabel) to $destLabel$stageSuffix$errSuffix")
                refreshWorkspaceInternal(repo, keepCurrentPath = true, skipLinkedFolderSync = true)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (err: Throwable) {
                _workspace.update {
                    it.copy(isBusy = false, importProgress = null, canCancelImport = false, busyMessage = "")
                }
                emitMessage(err.message ?: "Failed to import files")
            } finally {
                activeImportJob = null
            }
        }
    }

    fun importFolderIntoRepo(
        treeUri: Uri,
        includeRootFolderName: Boolean,
        skipHeavyBuildDirs: Boolean,
        autoStage: Boolean = true,
    ) {
        val repo = _workspace.value.repo ?: return
        val targetSubPath = _workspace.value.currentSubPath
        val folderName = resolveFolderName(treeUri)
        activeImportJob?.cancel()
        activeImportJob = viewModelScope.launch {
            _workspace.update {
                it.copy(
                    isBusy = true,
                    importProgress = null,
                    canCancelImport = true,
                    busyMessage = "Scanning & copying '$folderName'...",
                )
            }
            try {
                val result = repository.importFolderToRepo(
                    repo = repo,
                    targetSubPath = targetSubPath,
                    treeUri = treeUri,
                    includeRootFolderName = includeRootFolderName,
                    skipHeavyBuildDirs = skipHeavyBuildDirs,
                    autoStage = autoStage,
                    onProgress = { p ->
                        val frac = if (!p.isScanning && p.totalDiscovered > 0) {
                            (p.copied.toFloat() / p.totalDiscovered).coerceIn(0f, 1f)
                        } else null
                        val sizeStr = com.example.sync.LocalFolderBridge.formatByteSize(p.bytesCopied)
                        val label = when {
                            p.isScanning && p.totalDiscovered == 0 -> "Scanning '$folderName'..."
                            p.isScanning -> "Copied ${p.copied}/${p.totalDiscovered} ($sizeStr) • scanning..."
                            else -> "Copying ${p.copied}/${p.totalDiscovered} ($sizeStr) • ${p.currentName}"
                        }
                        _workspace.update {
                            it.copy(isBusy = true, importProgress = frac, canCancelImport = true, busyMessage = label)
                        }
                    },
                    onStagingProgress = { done, total ->
                        val frac = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
                        _workspace.update {
                            it.copy(
                                isBusy = true,
                                importProgress = frac,
                                canCancelImport = true,
                                busyMessage = "Staging $done/$total files...",
                            )
                        }
                    },
                )
                val sizeLabel = com.example.sync.LocalFolderBridge.formatByteSize(result.bytesCopied)
                val destLabel = buildString {
                    append('/')
                    if (targetSubPath.isNotBlank()) append(targetSubPath)
                    if (includeRootFolderName) {
                        if (targetSubPath.isNotBlank()) append('/')
                        append(folderName)
                    }
                }
                val errSuffix = if (result.errors > 0) " (${result.errors} errors)" else ""
                val stageSuffix = if (autoStage && result.filesCopied > 0) " • Staged" else ""
                emitMessage("Added ${result.filesCopied} files ($sizeLabel) to $destLabel$stageSuffix$errSuffix")
                refreshWorkspaceInternal(repo, keepCurrentPath = true, skipLinkedFolderSync = true)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (err: Throwable) {
                _workspace.update {
                    it.copy(isBusy = false, importProgress = null, canCancelImport = false, busyMessage = "")
                }
                emitMessage(err.message ?: "Failed to import folder")
            } finally {
                activeImportJob = null
            }
        }
    }

    fun updateRepoConfig(
        autoSync: Boolean,
        intervalMinutes: Int,
        wifiOnly: Boolean,
        autoCommitOnSync: Boolean,
        remoteUrl: String,
        username: String,
        newToken: String?,
    ) {
        val repo = _workspace.value.repo ?: return
        viewModelScope.launch {
            repository.updateRepoSyncSettings(
                repoId = repo.id,
                autoSync = autoSync,
                intervalMinutes = intervalMinutes,
                wifiOnly = wifiOnly,
                autoCommitOnSync = autoCommitOnSync,
                remoteUrl = remoteUrl,
                username = username,
                newToken = newToken,
            )
            emitMessage("Repository sync configuration updated")
            refreshWorkspaceInternal(repo)
        }
    }

    // --- AI Studio ---

    fun selectAiRepo(repoId: String?) {
        _aiState.update { it.copy(selectedRepoId = repoId) }
    }

    fun toggleIncludeLiveDiff(include: Boolean) {
        _aiState.update { it.copy(includeLiveDiff = include) }
    }

    fun sendAiPrompt(promptText: String) {
        val clean = promptText.trim()
        if (clean.isBlank()) return
        val currentSettings = settings.value
        if (!currentSettings.aiEnabled) {
            emitMessage("Enable AI features first in AI Studio")
            return
        }
        val activeProvider = aiProviders.value.firstOrNull { it.isActive } ?: aiProviders.value.firstOrNull()
        if (activeProvider == null) {
            emitMessage("No AI provider configured")
            return
        }

        aiStreamJob?.cancel()
        val userMsgId = "u_${System.currentTimeMillis()}"
        val assistantMsgId = "a_${System.currentTimeMillis() + 1}"

        _aiState.update {
            it.copy(
                isStreaming = true,
                messages = it.messages +
                    AiChatMessage(id = userMsgId, isUser = true, text = clean) +
                    AiChatMessage(
                        id = assistantMsgId,
                        isUser = false,
                        text = "",
                        providerLabel = activeProvider.name,
                    ),
            )
        }

        aiStreamJob = viewModelScope.launch {
            val targetRepo = _aiState.value.selectedRepoId?.let { repository.getRepository(it) }
                ?: repositories.value.firstOrNull()
            val status = targetRepo?.let { runCatching { repository.getStatus(it) }.getOrNull() }
            val diff = if (targetRepo != null && _aiState.value.includeLiveDiff) {
                runCatching { repository.getWorkingDiff(targetRepo) }.getOrDefault("")
            } else {
                ""
            }

            val systemPrompt = "You are a concise, accurate Git & code assistant inside GitNconnect on Android. Focus on actionable Git commands, commit messages, and code diff analysis."
            val fullPrompt = buildString {
                if (targetRepo != null && status != null) {
                    appendLine("Active repository: ${targetRepo.name} (branch: ${status.currentBranch})")
                    appendLine("Staged: ${status.staged.size}, Unstaged: ${status.unstaged.size}, Conflicts: ${status.conflicts.size}")
                    if (diff.isNotBlank()) {
                        appendLine("Working tree diff:")
                        appendLine(diff.take(12000))
                    }
                    appendLine("---")
                }
                append(clean)
            }

            repository.streamAiPrompt(
                provider = activeProvider,
                systemPrompt = systemPrompt,
                userPrompt = fullPrompt,
                repoStatus = status,
                repoDiff = diff,
            ).collect { event ->
                when (event) {
                    is AiStreamEvent.Token -> {
                        _aiState.update { state ->
                            state.copy(
                                messages = state.messages.map { m ->
                                    if (m.id == assistantMsgId) m.copy(text = m.text + event.text) else m
                                },
                            )
                        }
                    }
                    is AiStreamEvent.Completed -> {
                        _aiState.update { it.copy(isStreaming = false) }
                    }
                    is AiStreamEvent.Error -> {
                        _aiState.update { state ->
                            state.copy(
                                isStreaming = false,
                                messages = state.messages.map { m ->
                                    if (m.id == assistantMsgId) {
                                        m.copy(
                                            text = if (m.text.isBlank()) event.message else "${m.text}\n\n[Error: ${event.message}]",
                                            isError = true,
                                        )
                                    } else {
                                        m
                                    }
                                },
                            )
                        }
                    }
                }
            }
            _aiState.update { it.copy(isStreaming = false) }
        }
    }

    fun cancelAiStreaming() {
        aiStreamJob?.cancel()
        aiStreamJob = null
        _aiState.update { it.copy(isStreaming = false) }
    }

    fun clearAiChat() {
        cancelAiStreaming()
        _aiState.update { it.copy(messages = emptyList()) }
    }

    fun setActiveAiProvider(id: String) {
        viewModelScope.launch { repository.setActiveAiProvider(id) }
    }

    fun updateAiProvider(
        provider: AiProviderEntity,
        baseUrl: String,
        modelName: String,
        contextLimit: Int,
        newApiKey: String?,
    ) {
        viewModelScope.launch {
            repository.updateAiProviderConfig(provider, baseUrl, modelName, contextLimit, newApiKey)
            emitMessage("Saved ${provider.name} settings")
        }
    }

    fun addCustomAiProvider(
        name: String,
        baseUrl: String,
        modelName: String,
        apiKey: String,
        contextLimit: Int,
    ) {
        viewModelScope.launch {
            repository.addCustomAiProvider(name, baseUrl, modelName, apiKey, contextLimit)
            emitMessage("Added custom endpoint")
        }
    }

    fun deleteCustomAiProvider(id: String) {
        viewModelScope.launch { repository.deleteCustomAiProvider(id) }
    }

    fun testAiProvider(provider: AiProviderEntity) {
        viewModelScope.launch {
            _aiState.update { it.copy(testResult = "Testing ${provider.name}...") }
            val result = repository.testAiProvider(provider)
            val msg = result.getOrElse { "Failed: ${it.message}" }
            _aiState.update { it.copy(testResult = msg) }
            emitMessage(msg)
        }
    }

    fun hasAiKey(provider: AiProviderEntity): Boolean = repository.hasAiKey(provider)

    fun importGgufModel(uri: Uri) {
        viewModelScope.launch {
            emitMessage("Importing and inspecting GGUF header...")
            runCatching { repository.importGgufModel(uri) }
                .onSuccess { model ->
                    val statusText = if (model.isValidGguf) {
                        "Imported valid GGUF (${model.architecture}, ${model.quantization})"
                    } else {
                        "Imported file (GGUF header not detected — verify file format)"
                    }
                    emitMessage(statusText)
                    _aiState.update { it.copy(deviceMemory = repository.getDeviceMemory()) }
                }
                .onFailure { err ->
                    emitMessage(err.message ?: "Failed to import model")
                }
        }
    }

    fun deleteLocalModel(model: LocalModelEntity) {
        viewModelScope.launch {
            repository.deleteLocalModel(model)
            emitMessage("Removed ${model.name}")
        }
    }

    // --- Settings, SSH & Backup ---

    fun updateAuthor(name: String, email: String) {
        viewModelScope.launch {
            repository.updateAuthorSettings(name, email)
            emitMessage("Updated Git author identity")
        }
    }

    fun setAiEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setAiEnabled(enabled) }
    }

    fun setSyncNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setSyncNotificationsEnabled(enabled) }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { repository.setThemeMode(mode) }
    }

    fun updateOAuthClients(github: String, gitlab: String, gitea: String, giteaUrl: String) {
        viewModelScope.launch {
            repository.updateOAuthClients(github, gitlab, gitea, giteaUrl)
            emitMessage("Saved OAuth client configuration")
        }
    }

    fun generateSshKey(label: String) {
        viewModelScope.launch {
            runCatching { repository.generateSshKey(label) }
                .onSuccess { emitMessage("Generated ${it.algorithm} SSH key") }
                .onFailure { emitMessage(it.message ?: "Key generation failed") }
        }
    }

    fun deleteSshKey(key: SshKeyEntity) {
        viewModelScope.launch { repository.deleteSshKey(key) }
    }

    fun exportBackupToUri(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                val jsonText = repository.exportBackupJson()
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(jsonText.toByteArray(Charsets.UTF_8))
                } ?: error("Cannot open output file")
            }.onSuccess {
                emitMessage("Exported all repositories & AI configs (secrets excluded)")
            }.onFailure { err ->
                emitMessage(err.message ?: "Export failed")
            }
        }
    }

    fun importBackupFromUri(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                val raw = getApplication<Application>().contentResolver.openInputStream(uri)?.use {
                    it.bufferedReader().readText()
                } ?: error("Cannot read backup file")
                repository.importBackupJson(raw)
            }.onSuccess { count ->
                emitMessage("Restored $count repository container(s)")
            }.onFailure { err ->
                emitMessage("Import failed: ${err.message}")
            }
        }
    }
}
