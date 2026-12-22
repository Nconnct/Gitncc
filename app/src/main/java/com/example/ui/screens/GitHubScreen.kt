package com.example.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.horizontalScroll
import com.example.data.local.RepositoryEntity
import com.example.data.local.UserSettings
import com.example.github.GitHubApiClient
import com.example.github.GitHubRepo
import com.example.ui.GitHubUiState
import com.example.ui.RepoExtrasUiState
import com.example.ui.components.FolderWipeWarningBanner
import com.example.ui.components.FolderWipeWarningDialog
import com.example.ui.theme.MonoTextStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitHubScreen(
    settings: UserSettings,
    githubState: GitHubUiState,
    repoExtrasState: RepoExtrasUiState = RepoExtrasUiState(),
    localRepositories: List<RepositoryEntity>,
    resolveFolderName: (Uri) -> String,
    onSignInToken: (String) -> Unit,
    onStartDeviceFlow: (String) -> Unit,
    onCheckDeviceFlowNow: () -> Unit = {},
    onCancelDeviceFlow: () -> Unit,
    onSignOut: () -> Unit,
    onReconnectGitHub: () -> Unit = { onStartDeviceFlow("") },
    onRefreshRepos: () -> Unit,
    onCloneGitHubRepo: (
        repo: GitHubRepo,
        linkedFolderUri: Uri?,
        autoSync: Boolean,
    ) -> Unit,
    onCreateGitHubRepo: (
        name: String,
        description: String,
        isPrivate: Boolean,
        linkedFolderUri: Uri?,
        autoSync: Boolean,
    ) -> Unit,
    onEditGitHubRepo: (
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
    ) -> Unit = { _, _, _, _, _, _, _, _, _, _ -> },
    onDeleteGitHubRepo: (GitHubRepo) -> Unit = {},
    onStarGitHubRepo: (GitHubRepo) -> Unit = {},
    onOpenRepoIssues: (GitHubRepo) -> Unit = {},
    onCloseRepoIssues: () -> Unit = {},
    onCreateIssue: (title: String, body: String) -> Unit = { _, _ -> },
    onOpenRepoActions: (GitHubRepo) -> Unit = {},
    onNotify: (String) -> Unit = {},
    onOpenConnectedRepo: (String) -> Unit,
    hasClientSecret: Boolean = false,
    buildAuthorizeUrl: (String) -> String = { "" },
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val isSignedIn = settings.githubLogin.isNotBlank()
    var searchQuery by remember { mutableStateOf("") }
    var filterMode by remember { mutableStateOf("ALL") }
    var repoToClone by remember { mutableStateOf<GitHubRepo?>(null) }
    var repoToEdit by remember { mutableStateOf<GitHubRepo?>(null) }
    var repoToDelete by remember { mutableStateOf<GitHubRepo?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var lastReconnectOpenedCode by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(isSignedIn, githubState.sessionExpired, githubState.activeDeviceCode?.deviceCode) {
        if (!isSignedIn || !githubState.sessionExpired) return@LaunchedEffect
        val active = githubState.activeDeviceCode ?: return@LaunchedEffect
        if (lastReconnectOpenedCode != active.deviceCode) {
            lastReconnectOpenedCode = active.deviceCode
            clipboard.setText(AnnotatedString(active.userCode))
            if (!launchCustomTab(context, active.verificationUri)) {
                onNotify("Open ${active.verificationUri} in your browser and enter ${active.userCode}")
            }
        }
    }

    val connectedByUrl = remember(localRepositories) {
        localRepositories.associateBy { it.remoteUrl.removeSuffix(".git").lowercase() }
    }

    val filteredRepos = remember(githubState.repos, searchQuery, filterMode, connectedByUrl) {
        githubState.repos.filter { repo ->
            val matchesQuery = searchQuery.isBlank() ||
                repo.fullName.contains(searchQuery, ignoreCase = true) ||
                repo.description.contains(searchQuery, ignoreCase = true)
            val isConnected = connectedByUrl.containsKey(repo.cloneUrl.removeSuffix(".git").lowercase())
            val matchesFilter = when (filterMode) {
                "PRIVATE" -> repo.isPrivate
                "CONNECTED" -> isConnected
                else -> true
            }
            matchesQuery && matchesFilter
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("GitHub", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            text = if (isSignedIn) "@${settings.githubLogin} • ${githubState.repos.size} repos" else "Connect your GitHub account",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    if (isSignedIn) {
                        IconButton(onClick = { showCreateDialog = true }) {
                            Icon(Icons.Rounded.Add, contentDescription = "Create GitHub repository")
                        }
                        IconButton(onClick = onRefreshRepos) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh GitHub repositories")
                        }
                        IconButton(onClick = onSignOut) {
                            Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = "Sign out of GitHub")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp)
                    .padding(horizontal = 16.dp),
            ) {
                AnimatedVisibility(visible = githubState.isLoading) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp),
                    )
                }

                AnimatedContent(
                    targetState = isSignedIn,
                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(170)) },
                    label = "githubAuthOrRepos",
                    modifier = Modifier.weight(1f),
                ) { signedIn ->
                    if (!signedIn) {
                        GitHubSignInCard(
                            savedClientId = settings.githubOAuthClientId,
                            githubState = githubState,
                            onSignInToken = onSignInToken,
                            onStartDeviceFlow = onStartDeviceFlow,
                            onCheckDeviceFlowNow = onCheckDeviceFlowNow,
                            onCancelDeviceFlow = onCancelDeviceFlow,
                            hasClientSecret = hasClientSecret,
                            buildAuthorizeUrl = buildAuthorizeUrl,
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                        )
                    } else {
                        Column(modifier = Modifier.fillMaxSize()) {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                placeholder = { Text("Search all your GitHub repositories...") },
                                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 10.dp),
                            )

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(bottom = 10.dp),
                            ) {
                                listOf("ALL" to "All (${githubState.repos.size})", "PRIVATE" to "Private", "CONNECTED" to "Connected").forEach { (key, label) ->
                                    FilterChip(
                                        selected = filterMode == key,
                                        onClick = { filterMode = key },
                                        label = { Text(label) },
                                    )
                                }
                            }

                            val needsScopeReconnect = remember(settings.githubScopes, settings.githubOAuthClientId) {
                                !com.example.github.GitHubApiClient.isGitHubAppClientId(settings.githubOAuthClientId) &&
                                    settings.githubScopes.isNotBlank() &&
                                    !com.example.github.GitHubApiClient.hasRequiredRepoScope(settings.githubScopes)
                            }
                            if (needsScopeReconnect) {
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 10.dp),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(
                                                Icons.Rounded.Warning,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Text(
                                                "Reconnect to Enable Create Repo & APK Actions",
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                            )
                                        }
                                        Text(
                                            "Your current GitHub sign-in has read-only public access. Sign out and sign in again to grant 'repo' and 'workflow' permissions.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                        )
                                        Button(
                                            onClick = onSignOut,
                                            modifier = Modifier.height(48.dp),
                                        ) {
                                            Text("Sign Out & Reconnect")
                                        }
                                    }
                                }
                            }

                            if (githubState.sessionExpired) {
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 10.dp),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            Icon(
                                                Icons.Rounded.Warning,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Text(
                                                "GitHub Session Expired",
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                            )
                                        }
                                        val activeCode = githubState.activeDeviceCode
                                        if (activeCode != null) {
                                            Text(
                                                "Code copied! Paste in GitHub and tap Continue: ${activeCode.userCode}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                            )
                                            if (githubState.deviceFlowStatusText.isNotBlank()) {
                                                Text(
                                                    githubState.deviceFlowStatusText,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                                )
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Button(
                                                    onClick = onCheckDeviceFlowNow,
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(48.dp),
                                                ) { Text("Check Login") }
                                                FilledTonalButton(
                                                    onClick = {
                                                        clipboard.setText(AnnotatedString(activeCode.userCode))
                                                        if (!launchCustomTab(context, activeCode.verificationUri)) {
                                                            onNotify("Open ${activeCode.verificationUri} in your browser")
                                                        }
                                                    },
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(48.dp),
                                                ) { Text("Re-open") }
                                            }
                                            TextButton(
                                                onClick = onCancelDeviceFlow,
                                                modifier = Modifier
                                                    .align(Alignment.End)
                                                    .height(48.dp),
                                            ) { Text("Cancel") }
                                        } else {
                                            Text(
                                                "Your saved GitHub token expired or was revoked. Reconnect now without losing your local repositories.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Button(
                                                    onClick = onReconnectGitHub,
                                                    modifier = Modifier
                                                        .height(48.dp)
                                                        .testTag("github_reconnect_session_button"),
                                                ) { Text("Reconnect") }
                                                TextButton(
                                                    onClick = onSignOut,
                                                    modifier = Modifier.height(48.dp),
                                                ) { Text("Sign Out") }
                                            }
                                        }
                                    }
                                }
                            }

                            githubState.error?.takeIf { !githubState.sessionExpired }?.let { err ->
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 10.dp),
                                ) {
                                    Text(
                                        text = err,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(12.dp),
                                    )
                                }
                            }

                            LazyColumn(
                                contentPadding = PaddingValues(bottom = 32.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                items(filteredRepos, key = { it.id }) { ghRepo ->
                                    val localRepo = connectedByUrl[ghRepo.cloneUrl.removeSuffix(".git").lowercase()]
                                    GitHubRepoCard(
                                        repo = ghRepo,
                                        localRepo = localRepo,
                                        onCloneAndLink = { repoToClone = ghRepo },
                                        onOpenLocal = { localRepo?.let { onOpenConnectedRepo(it.id) } },
                                        onEdit = { repoToEdit = ghRepo },
                                        onIssues = { onOpenRepoIssues(ghRepo) },
                                        onOpenActions = { onOpenRepoActions(ghRepo) },
                                        onStar = { onStarGitHubRepo(ghRepo) },
                                        onCopyCloneUrl = {
                                            clipboard.setText(AnnotatedString(ghRepo.cloneUrl))
                                            onNotify("Copied clone URL")
                                        },
                                        onOpenOnGitHub = {
                                            runCatching { launchCustomTab(context, ghRepo.htmlUrl) }
                                        },
                                        onDelete = { repoToDelete = ghRepo },
                                        modifier = Modifier.animateItem(
                                            fadeInSpec = tween(200),
                                            placementSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    repoToClone?.let { target ->
        CloneAndLinkFolderSheet(
            repoName = target.name,
            remoteUrl = target.cloneUrl,
            resolveFolderName = resolveFolderName,
            onDismiss = { repoToClone = null },
            onConfirm = { folderUri, autoSync ->
                val chosen = target
                repoToClone = null
                onCloneGitHubRepo(chosen, folderUri, autoSync)
            },
        )
    }

    if (showCreateDialog) {
        CreateGitHubRepoDialog(
            resolveFolderName = resolveFolderName,
            onDismiss = { showCreateDialog = false },
            onCreate = { name, desc, isPriv, folderUri, autoSync ->
                showCreateDialog = false
                onCreateGitHubRepo(name, desc, isPriv, folderUri, autoSync)
            },
        )
    }

    repoToEdit?.let { target ->
        EditGitHubRepoDialog(
            repo = target,
            onDismiss = { repoToEdit = null },
            onSave = { newName, desc, homepage, isPriv, defaultBranch, hasIssues, hasWiki, archived, topics ->
                repoToEdit = null
                onEditGitHubRepo(
                    target,
                    newName,
                    desc,
                    homepage,
                    isPriv,
                    defaultBranch,
                    hasIssues,
                    hasWiki,
                    archived,
                    topics,
                )
            },
        )
    }

    repoToDelete?.let { target ->
        val hasDeleteScope = remember(settings.githubScopes, settings.githubOAuthClientId) {
            GitHubApiClient.isGitHubAppClientId(settings.githubOAuthClientId) ||
                settings.githubScopes.isBlank() ||
                GitHubApiClient.hasDeleteRepoScope(settings.githubScopes)
        }
        DeleteGitHubRepoDialog(
            repo = target,
            hasDeleteScope = hasDeleteScope,
            onDismiss = { repoToDelete = null },
            onConfirmDelete = {
                repoToDelete = null
                onDeleteGitHubRepo(target)
            },
        )
    }

    repoExtrasState.activeRepo?.let { target ->
        GitHubIssuesPrSheet(
            repo = target,
            issues = repoExtrasState.issues,
            pullRequests = repoExtrasState.pullRequests,
            isLoading = repoExtrasState.isLoading,
            isCreatingIssue = repoExtrasState.isCreatingIssue,
            error = repoExtrasState.error,
            onDismiss = onCloseRepoIssues,
            onCreateIssue = onCreateIssue,
            onOpenUrl = { url -> runCatching { launchCustomTab(context, url) } },
        )
    }
}

private fun launchCustomTab(context: Context, url: String): Boolean {
    return runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            val extras = Bundle().apply {
                putBinder("android.support.customtabs.extra.SESSION", null)
            }
            putExtras(extras)
            putExtra("android.support.customtabs.extra.TITLE_VISIBILITY", 1)
            putExtra("androidx.browser.customtabs.extra.COLOR_SCHEME", 2)
            putExtra("android.support.customtabs.extra.TOOLBAR_COLOR", 0xFF151D30.toInt())
        }
        context.startActivity(intent)
        true
    }.getOrElse {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            true
        }.getOrDefault(false)
    }
}

@Composable
fun GitHubSignInCard(
    savedClientId: String,
    githubState: GitHubUiState,
    onSignInToken: (String) -> Unit,
    onStartDeviceFlow: (String) -> Unit,
    onCheckDeviceFlowNow: () -> Unit = {},
    onCancelDeviceFlow: () -> Unit,
    modifier: Modifier = Modifier,
    hasClientSecret: Boolean = false,
    buildAuthorizeUrl: (String) -> String = { "" },
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var tokenInput by remember { mutableStateOf("") }
    var clientIdInput by remember(savedClientId) {
        mutableStateOf(savedClientId.ifBlank { "Ov23li8xnwUGGsyZKu4L" })
    }
    var showFallbackOptions by remember { mutableStateOf(false) }
    var lastOpenedDeviceCode by rememberSaveable { mutableStateOf("") }

    var browserLaunchError by remember { mutableStateOf<String?>(null) }

    // Automatically copy code and open GitHub Custom Tab ONCE per generated device code
    // (never re-launch Chrome when user presses Back to return to GitNconnect).
    LaunchedEffect(githubState.activeDeviceCode?.deviceCode) {
        val active = githubState.activeDeviceCode ?: return@LaunchedEffect
        if (lastOpenedDeviceCode != active.deviceCode) {
            lastOpenedDeviceCode = active.deviceCode
            clipboard.setText(AnnotatedString(active.userCode))
            val opened = launchCustomTab(context, active.verificationUri)
            browserLaunchError = if (!opened) {
                "No browser app found. Open ${active.verificationUri} manually and enter ${active.userCode}."
            } else {
                null
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            shape = RoundedCornerShape(20.dp),
        ) {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Continue with GitHub", style = MaterialTheme.typography.titleLarge)
                Text(
                    if (hasClientSecret) {
                        "One-tap browser sign-in for GitNconnect (${clientIdInput.take(10)}...). Tap Continue in GitHub to connect instantly."
                    } else {
                        "Verify in Chrome Custom Tab with one-tap auto-copy: GitNconnect copies your 8-character code and opens GitHub—just paste and tap Continue."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                val activeCode = githubState.activeDeviceCode
                if (activeCode != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Code copied to clipboard! Paste in GitHub & tap Continue:", style = MaterialTheme.typography.labelMedium)
                            Text(
                                activeCode.userCode,
                                style = MaterialTheme.typography.headlineMedium,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clickable {
                                        clipboard.setText(AnnotatedString(activeCode.userCode))
                                        android.widget.Toast.makeText(
                                            context,
                                            "Code copied",
                                            android.widget.Toast.LENGTH_SHORT,
                                        ).show()
                                    }
                                    .testTag("github_device_code_text"),
                            )
                            if (githubState.deviceFlowStatusText.isNotBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                    Text(
                                        githubState.deviceFlowStatusText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Button(
                                    onClick = onCheckDeviceFlowNow,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("github_check_login_now_button"),
                                ) { Text("Check Login") }
                                FilledTonalButton(
                                    onClick = {
                                        clipboard.setText(AnnotatedString(activeCode.userCode))
                                        val opened = launchCustomTab(context, activeCode.verificationUri)
                                        browserLaunchError = if (!opened) {
                                            "No browser app found. Open ${activeCode.verificationUri} and enter ${activeCode.userCode}."
                                        } else {
                                            null
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp),
                                ) { Text("Re-open") }
                            }
                            TextButton(
                                onClick = onCancelDeviceFlow,
                                modifier = Modifier
                                    .align(Alignment.End)
                                    .height(48.dp),
                            ) { Text("Cancel") }
                        }
                    }
                } else if (hasClientSecret) {
                    Button(
                        onClick = {
                            val effectiveId = clientIdInput.trim().ifBlank { "Ov23li8xnwUGGsyZKu4L" }
                            val authUrl = buildAuthorizeUrl(effectiveId)
                            if (authUrl.isNotBlank()) {
                                launchCustomTab(context, authUrl)
                            }
                        },
                        enabled = !githubState.isLoading,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("github_oneclick_oauth_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("1-Tap GitHub OAuth Login")
                    }
                } else {
                    Button(
                        onClick = {
                            val effectiveId = clientIdInput.trim().ifBlank { "Ov23li8xnwUGGsyZKu4L" }
                            onStartDeviceFlow(effectiveId)
                        },
                        enabled = !githubState.isLoading,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("github_oneclick_oauth_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Sign in with GitHub (Auto-Copy Code)")
                    }
                }

                (githubState.error ?: browserLaunchError)?.let { err ->
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }

                TextButton(
                    onClick = { showFallbackOptions = !showFallbackOptions },
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Text(if (showFallbackOptions) "Hide Token & Client ID Options" else "Or use Personal Access Token")
                }

                AnimatedVisibility(visible = showFallbackOptions) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = clientIdInput,
                            onValueChange = { clientIdInput = it },
                            label = { Text("GitHub App / OAuth Client ID") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        if (hasClientSecret && activeCode == null) {
                            OutlinedButton(
                                onClick = {
                                    val effectiveId = clientIdInput.trim().ifBlank { "Ov23li8xnwUGGsyZKu4L" }
                                    onStartDeviceFlow(effectiveId)
                                },
                                enabled = !githubState.isLoading,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                            ) {
                                Text("Device Code Sign-In")
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    val url = "https://github.com/settings/tokens/new?description=GitNconnect+Android&scopes=repo,read:user,user:email"
                                    if (!launchCustomTab(context, url)) {
                                        browserLaunchError = "No browser app found to open GitHub token settings."
                                    }
                                },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Get Token")
                            }
                            Button(
                                onClick = {
                                    val clip = clipboard.getText()?.text?.trim().orEmpty()
                                    if (clip.isNotBlank()) {
                                        tokenInput = clip
                                        onSignInToken(clip)
                                    } else if (tokenInput.isNotBlank()) {
                                        onSignInToken(tokenInput)
                                    }
                                },
                                enabled = !githubState.isLoading,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("github_paste_signin_button"),
                            ) {
                                Text("Paste & Login")
                            }
                        }

                        OutlinedTextField(
                            value = tokenInput,
                            onValueChange = { tokenInput = it },
                            label = { Text("Or paste token (ghp_... / github_pat_...)") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("github_token_input"),
                        )

                        OutlinedButton(
                            onClick = { onSignInToken(tokenInput) },
                            enabled = tokenInput.isNotBlank() && !githubState.isLoading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("github_signin_button"),
                        ) {
                            Text("Sign In with Token")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GitHubRepoCard(
    repo: GitHubRepo,
    localRepo: RepositoryEntity?,
    onCloneAndLink: () -> Unit,
    onOpenLocal: () -> Unit,
    onEdit: () -> Unit,
    onIssues: () -> Unit,
    onOpenActions: () -> Unit,
    onStar: () -> Unit,
    onCopyCloneUrl: () -> Unit,
    onOpenOnGitHub: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(18.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = if (repo.isPrivate) Icons.Rounded.Lock else Icons.Rounded.Public,
                        contentDescription = if (repo.isPrivate) "Private" else "Public",
                        tint = if (repo.isPrivate) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = repo.fullName,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (repo.archived) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier.padding(end = 6.dp),
                        ) {
                            Text(
                                "Archived",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    if (repo.stargazersCount > 0) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier.padding(end = 2.dp),
                        ) {
                            Icon(Icons.Rounded.Star, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.tertiary)
                            Text("${repo.stargazersCount}", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    Box {
                        IconButton(
                            onClick = { menuExpanded = true },
                            modifier = Modifier.testTag("repo_menu_${repo.name}"),
                        ) {
                            Icon(Icons.Rounded.MoreVert, contentDescription = "Repository actions")
                        }
                        DropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Edit Repository") },
                                leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onEdit()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Issues & PRs") },
                                leadingIcon = { Icon(Icons.Rounded.BugReport, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onIssues()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Build APK / Actions") },
                                leadingIcon = { Icon(Icons.Rounded.Build, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onOpenActions()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Star Repository") },
                                leadingIcon = { Icon(Icons.Rounded.Star, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onStar()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Copy Clone URL") },
                                leadingIcon = { Icon(Icons.Rounded.ContentCopy, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onCopyCloneUrl()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Open on GitHub") },
                                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onOpenOnGitHub()
                                },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("Delete Repository", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = {
                                    Icon(
                                        Icons.Rounded.DeleteForever,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onDelete()
                                },
                            )
                        }
                    }
                }
            }

            if (repo.description.isNotBlank()) {
                Text(
                    text = repo.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (repo.topics.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    repo.topics.take(5).forEach { topic ->
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text(
                                text = topic,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(repo.defaultBranch, style = MonoTextStyle, color = MaterialTheme.colorScheme.secondary)
                    if (repo.language.isNotBlank()) {
                        Text("• ${repo.language}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (localRepo != null) {
                    FilledTonalButton(onClick = onOpenLocal) {
                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (localRepo.linkedFolderName.isNotBlank()) "Folder: ${localRepo.linkedFolderName}" else "Open Local")
                    }
                } else {
                    Button(onClick = onCloneAndLink) {
                        Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Clone & Link")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CloneAndLinkFolderSheet(
    repoName: String,
    remoteUrl: String,
    resolveFolderName: (Uri) -> String,
    onDismiss: () -> Unit,
    onConfirm: (linkedFolderUri: Uri?, autoSync: Boolean) -> Unit,
) {
    var selectedFolderUri by remember { mutableStateOf<Uri?>(null) }
    var selectedFolderName by remember { mutableStateOf("") }
    var autoSync by remember { mutableStateOf(true) }
    var showWipeWarning by remember { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
        onResult = { uri ->
            if (uri != null) {
                selectedFolderUri = uri
                selectedFolderName = resolveFolderName(uri)
            }
        },
    )

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Clone $repoName", style = MaterialTheme.typography.headlineSmall)
            Text(
                remoteUrl,
                style = MonoTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Local Storage Folder (Recommended)", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Pick a folder on your phone storage. Its existing files will be deleted on first setup, then replaced with a clean clone of this repository for fast, accurate sync.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = { folderPicker.launch(null) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (selectedFolderName.isNotBlank()) "Folder: $selectedFolderName"
                            else "Select Local Storage Folder",
                        )
                    }
                    if (selectedFolderUri != null) {
                        FolderWipeWarningBanner(folderName = selectedFolderName)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("Enable background auto-sync (30m)", style = MaterialTheme.typography.bodyMedium)
                Switch(checked = autoSync, onCheckedChange = { autoSync = it })
            }

            Button(
                onClick = {
                    if (selectedFolderUri != null) {
                        showWipeWarning = true
                    } else {
                        onConfirm(null, autoSync)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
            ) {
                Text(if (selectedFolderUri != null) "Clone & Link Folder" else "Clone to App Workspace")
            }
        }
    }

    if (showWipeWarning && selectedFolderUri != null) {
        FolderWipeWarningDialog(
            folderName = selectedFolderName,
            repoLabel = repoName,
            onConfirm = {
                showWipeWarning = false
                onConfirm(selectedFolderUri, autoSync)
            },
            onDismiss = { showWipeWarning = false },
        )
    }
}

@Composable
private fun CreateGitHubRepoDialog(
    resolveFolderName: (Uri) -> String,
    onDismiss: () -> Unit,
    onCreate: (String, String, Boolean, Uri?, Boolean) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var isPrivate by remember { mutableStateOf(true) }
    var autoSync by remember { mutableStateOf(true) }
    var folderUri by remember { mutableStateOf<Uri?>(null) }
    var folderName by remember { mutableStateOf("") }
    var showWipeWarning by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
        onResult = { uri ->
            if (uri != null) {
                folderUri = uri
                folderName = resolveFolderName(uri)
            }
        },
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create GitHub Repository") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Repository name") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description (optional)") },
                    singleLine = true,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Private repository")
                    Switch(checked = isPrivate, onCheckedChange = { isPrivate = it })
                }
                OutlinedButton(
                    onClick = { picker.launch(null) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (folderName.isNotBlank()) "Folder: $folderName" else "Select Local Folder (optional)")
                }
                if (folderUri != null) {
                    FolderWipeWarningBanner(folderName = folderName)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Auto-sync every 30m")
                    Switch(checked = autoSync, onCheckedChange = { autoSync = it })
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (folderUri != null) {
                        showWipeWarning = true
                    } else {
                        onCreate(name, description, isPrivate, null, autoSync)
                    }
                },
                enabled = name.isNotBlank(),
            ) { Text("Create & Clone") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )

    if (showWipeWarning && folderUri != null) {
        FolderWipeWarningDialog(
            folderName = folderName,
            repoLabel = name.ifBlank { "this new repository" },
            onConfirm = {
                showWipeWarning = false
                onCreate(name, description, isPrivate, folderUri, autoSync)
            },
            onDismiss = { showWipeWarning = false },
        )
    }
}
