package com.example.ui.screens

import android.app.DownloadManager
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ai.GeneratedWorkflowResult
import com.example.ai.WorkflowTarget
import com.example.data.local.UserSettings
import com.example.github.ApkProjectType
import com.example.github.GitHubApiClient
import com.example.github.GitHubArtifact
import com.example.github.GitHubRepo
import com.example.github.GitHubWorkflow
import com.example.github.GitHubWorkflowJob
import com.example.github.GitHubWorkflowRun
import com.example.github.SavedApkResult
import com.example.ui.ActionsUiState
import com.example.ui.theme.MonoTextStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActionsScreen(
    settings: UserSettings,
    repos: List<GitHubRepo>,
    state: ActionsUiState,
    onSelectRepo: (GitHubRepo) -> Unit,
    onSelectBranch: (String) -> Unit,
    onRefresh: () -> Unit,
    onTriggerBuild: (Long) -> Unit,
    onAddApkWorkflow: (ApkProjectType) -> Unit,
    onToggleRunDetails: (Long) -> Unit,
    onRerunWorkflow: (Long) -> Unit,
    onCancelWorkflow: (Long) -> Unit,
    onDownloadArtifact: (GitHubArtifact) -> Unit,
    onOpenGitHubTab: () -> Unit,
    onReconnectGitHub: () -> Unit,
    sessionExpired: Boolean = false,
    onSelectAiTarget: (WorkflowTarget) -> Unit = {},
    onGenerateAiWorkflow: () -> Unit = {},
    onUpdateGeneratedYaml: (String) -> Unit = {},
    onUpdateGeneratedFileName: (String) -> Unit = {},
    onPushGeneratedWorkflow: () -> Unit = {},
    onClearGeneratedWorkflow: () -> Unit = {},
    onNotify: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val isSignedIn = settings.githubLogin.isNotBlank()
    val hasRepoScope = remember(settings.githubScopes, settings.githubOAuthClientId) {
        GitHubApiClient.isGitHubAppClientId(settings.githubOAuthClientId) ||
            settings.githubScopes.isBlank() ||
            GitHubApiClient.hasRequiredRepoScope(settings.githubScopes)
    }
    var repoMenuExpanded by remember { mutableStateOf(false) }
    var selectedProjectType by remember(state.selectedRepo?.id, state.detectedProjectType) {
        mutableStateOf(state.detectedProjectType)
    }

    LaunchedEffect(repos, state.selectedRepo?.id) {
        if (isSignedIn && state.selectedRepo == null && repos.isNotEmpty()) {
            onSelectRepo(repos.first())
        }
    }

    val refreshTransition = rememberInfiniteTransition(label = "actionsRefresh")
    val refreshRotation by refreshTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "actionsRefreshAngle",
    )

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Actions & APK", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            text = state.selectedRepo?.fullName ?: "Build APKs with GitHub Actions",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    if (isSignedIn && state.selectedRepo != null) {
                        IconButton(
                            onClick = onRefresh,
                            modifier = Modifier.testTag("actions_refresh_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Refresh workflows and runs",
                                modifier = Modifier.rotate(if (state.isLoading) refreshRotation else 0f),
                            )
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
                    .widthIn(max = 760.dp)
                    .padding(horizontal = 16.dp),
            ) {
                AnimatedVisibility(visible = state.isLoading || state.isTriggering) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                    )
                }

                AnimatedContent(
                    targetState = isSignedIn,
                    transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) },
                    label = "actionsSignedInState",
                    modifier = Modifier.weight(1f),
                ) { signedIn ->
                    if (!signedIn) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                shape = RoundedCornerShape(22.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Android,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(44.dp),
                                    )
                                    Text("Cloud APK Builds", style = MaterialTheme.typography.titleLarge)
                                    Text(
                                        "Sign in to GitHub to run Android or Flutter build workflows, watch live build steps, and download APKs directly to your Downloads folder.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Button(
                                        onClick = onOpenGitHubTab,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(50.dp)
                                            .testTag("actions_open_github_signin_button"),
                                    ) {
                                        Text("Sign in on GitHub Tab")
                                    }
                                }
                            }
                        }
                    } else if (repos.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.RocketLaunch,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(40.dp),
                                )
                                Text("No GitHub repositories loaded yet", style = MaterialTheme.typography.titleMedium)
                                FilledTonalButton(onClick = onOpenGitHubTab) {
                                    Text("Open GitHub Tab")
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(bottom = 32.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            if (!hasRepoScope) {
                                item(key = "scope_warning") {
                                    Surface(
                                        color = MaterialTheme.colorScheme.errorContainer,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Warning,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                                )
                                                Text(
                                                    "Reconnect GitHub to Build APKs",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                                )
                                            }
                                            Text(
                                                "Your current sign-in session is missing 'repo' / 'workflow' permissions. Sign out and sign in once to unlock repo creation, workflow pushes, and APK builds.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                            )
                                            Button(
                                                onClick = onReconnectGitHub,
                                                modifier = Modifier.height(48.dp),
                                            ) {
                                                Text("Sign Out & Reconnect")
                                            }
                                        }
                                    }
                                }
                            }

                            // Repository & Branch selector card
                            item(key = "repo_selector") {
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Box {
                                            Surface(
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .clickable { repoMenuExpanded = true }
                                                    .testTag("actions_repo_selector"),
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                ) {
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            "Repository",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        )
                                                        Text(
                                                            state.selectedRepo?.fullName ?: "Select repository",
                                                            style = MaterialTheme.typography.titleMedium,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    }
                                                    Icon(Icons.Rounded.ArrowDropDown, contentDescription = "Choose repository")
                                                }
                                            }
                                            DropdownMenu(
                                                expanded = repoMenuExpanded,
                                                onDismissRequest = { repoMenuExpanded = false },
                                            ) {
                                                repos.forEach { repo ->
                                                    DropdownMenuItem(
                                                        text = {
                                                            Text(
                                                                repo.fullName,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                            )
                                                        },
                                                        onClick = {
                                                            repoMenuExpanded = false
                                                            onSelectRepo(repo)
                                                        },
                                                    )
                                                }
                                            }
                                        }

                                        if (state.branches.isNotEmpty()) {
                                            Row(
                                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    "Branch:",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                                state.branches.forEach { branch ->
                                                    FilterChip(
                                                        selected = state.selectedBranch == branch,
                                                        onClick = { onSelectBranch(branch) },
                                                        label = { Text(branch, maxLines = 1) },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // Single-purpose AI Workflow .yml Generator (Firebase AI Logic)
                            item(key = "ai_workflow_generator") {
                                AiWorkflowGeneratorCard(
                                    selectedTarget = state.selectedAiTarget,
                                    branch = state.selectedBranch,
                                    isGenerating = state.isGeneratingWorkflow,
                                    statusText = state.aiWorkflowStatusText,
                                    error = state.aiWorkflowError,
                                    generated = state.generatedWorkflow,
                                    isPushing = state.isPushingWorkflow,
                                    onSelectTarget = onSelectAiTarget,
                                    onGenerate = onGenerateAiWorkflow,
                                    onUpdateFileName = onUpdateGeneratedFileName,
                                    onUpdateYaml = onUpdateGeneratedYaml,
                                    onCopyYaml = { yaml ->
                                        clipboard.setText(AnnotatedString(yaml))
                                        onNotify("Copied workflow YAML")
                                    },
                                    onPushToGitHub = onPushGeneratedWorkflow,
                                    onClear = onClearGeneratedWorkflow,
                                )
                            }

                            // Last downloaded file card
                            state.lastDownloadedApk?.let { savedFile ->
                                item(key = "last_downloaded_apk") {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primaryContainer,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Icon(
                                                    Icons.Rounded.CheckCircle,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        "Saved to Downloads",
                                                        style = MaterialTheme.typography.titleSmall,
                                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    )
                                                    Text(
                                                        "${savedFile.fileName} • ${formatBytes(savedFile.sizeBytes)}",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Button(
                                                    onClick = { openDownloadedFile(context, savedFile, onNotify) },
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(48.dp),
                                                ) {
                                                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(4.dp))
                                                    Text("Open")
                                                }
                                                FilledTonalButton(
                                                    onClick = { shareDownloadedFile(context, savedFile, onNotify) },
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .height(48.dp),
                                                ) {
                                                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(4.dp))
                                                    Text("Share")
                                                }
                                                IconButton(
                                                    onClick = { openDownloadsFolder(context, onNotify) },
                                                ) {
                                                    Icon(
                                                        Icons.Rounded.FolderOpen,
                                                        contentDescription = "Open Downloads folder",
                                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // Session expired banner
                            if (sessionExpired) {
                                item(key = "actions_session_expired") {
                                    Surface(
                                        color = MaterialTheme.colorScheme.errorContainer,
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                text = "GitHub Session Expired",
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                            )
                                            Text(
                                                text = "Reconnect your GitHub account to continue running workflows and downloading builds.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                            )
                                            Button(
                                                onClick = onReconnectGitHub,
                                                modifier = Modifier.height(48.dp),
                                            ) {
                                                Text("Reconnect GitHub")
                                            }
                                        }
                                    }
                                }
                            }

                            // Error banner
                            state.error?.takeIf { !sessionExpired }?.let { err ->
                                item(key = "actions_error") {
                                    Surface(
                                        color = MaterialTheme.colorScheme.errorContainer,
                                        shape = RoundedCornerShape(14.dp),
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
                            }

                            // Workflows / Build APK section
                            item(key = "workflows_card") {
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                                    shape = RoundedCornerShape(18.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Android,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                )
                                                Text("Build APK Workflows", style = MaterialTheme.typography.titleMedium)
                                            }
                                            Text(
                                                "${state.workflows.size} found",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }

                                        if (state.workflows.isEmpty()) {
                                            Text(
                                                "No GitHub Actions workflow found in this repo yet. Add a ready-to-run Build APK workflow with one tap:",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        } else {
                                            state.workflows.forEach { wf ->
                                                WorkflowDispatchRow(
                                                    workflow = wf,
                                                    isTriggering = state.isTriggering,
                                                    onBuild = { onTriggerBuild(wf.id) },
                                                )
                                            }
                                        }

                                        // Always offer 1-tap Add/Update Build APK Workflow
                                        Surface(
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            shape = RoundedCornerShape(14.dp),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(12.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                Text(
                                                    if (state.workflows.isEmpty()) "Setup APK Builder" else "Add / Reset APK Builder Workflow",
                                                    style = MaterialTheme.typography.labelLarge,
                                                )
                                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    ApkProjectType.entries.forEach { type ->
                                                        FilterChip(
                                                            selected = selectedProjectType == type,
                                                            onClick = { selectedProjectType = type },
                                                            label = {
                                                                Text(
                                                                    if (type == ApkProjectType.ANDROID_GRADLE) "Android" else "Flutter",
                                                                    maxLines = 1,
                                                                )
                                                            },
                                                        )
                                                    }
                                                }
                                                OutlinedButton(
                                                    onClick = { onAddApkWorkflow(selectedProjectType) },
                                                    enabled = !state.isTriggering,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(48.dp)
                                                        .testTag("add_apk_workflow_button"),
                                                ) {
                                                    Icon(Icons.Rounded.Build, contentDescription = null, modifier = Modifier.size(18.dp))
                                                    Spacer(Modifier.width(8.dp))
                                                    Text("Push .github/workflows/build-apk.yml")
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            // Recent runs header
                            item(key = "runs_header") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        "Recent Builds (${state.runs.size})",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    if (state.runs.any { it.isActive }) {
                                        Text(
                                            "Auto-updating every 8s",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                            }

                            if (state.runs.isEmpty() && !state.isLoading) {
                                item(key = "runs_empty") {
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            "No workflow runs yet. Tap Build APK above to trigger your first cloud build.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(16.dp),
                                        )
                                    }
                                }
                            } else {
                                items(state.runs, key = { it.id }) { run ->
                                    val isExpanded = state.expandedRunId == run.id
                                    WorkflowRunCard(
                                        run = run,
                                        isExpanded = isExpanded,
                                        isLoadingDetails = state.loadingRunDetailsId == run.id,
                                        jobs = state.jobsByRunId[run.id].orEmpty(),
                                        artifacts = state.artifactsByRunId[run.id].orEmpty(),
                                        downloadingArtifactId = state.downloadingArtifactId,
                                        downloadProgressBytes = state.downloadProgressBytes,
                                        downloadTotalBytes = state.downloadTotalBytes,
                                        downloadedFilesByArtifactId = state.downloadedFilesByArtifactId,
                                        downloadErrorByArtifactId = state.downloadErrorByArtifactId,
                                        onToggleExpand = { onToggleRunDetails(run.id) },
                                        onRerun = { onRerunWorkflow(run.id) },
                                        onCancel = { onCancelWorkflow(run.id) },
                                        onDownloadArtifact = onDownloadArtifact,
                                        onOpenFile = { file -> openDownloadedFile(context, file, onNotify) },
                                        onShareFile = { file -> shareDownloadedFile(context, file, onNotify) },
                                        onOpenDownloads = { openDownloadsFolder(context, onNotify) },
                                        onOpenInBrowser = {
                                            runCatching {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(run.htmlUrl)))
                                            }
                                        },
                                        modifier = Modifier.animateItem(
                                            fadeInSpec = tween(190),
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
}

@Composable
private fun AiWorkflowGeneratorCard(
    selectedTarget: WorkflowTarget,
    branch: String,
    isGenerating: Boolean,
    statusText: String,
    error: String?,
    generated: GeneratedWorkflowResult?,
    isPushing: Boolean,
    onSelectTarget: (WorkflowTarget) -> Unit,
    onGenerate: () -> Unit,
    onUpdateFileName: (String) -> Unit,
    onUpdateYaml: (String) -> Unit,
    onCopyYaml: (String) -> Unit,
    onPushToGitHub: () -> Unit,
    onClear: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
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
                        Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Column {
                        Text("AI Workflow Generator (.yml)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Reads your project files & builds .yml for APK, EXE, DMG, iOS, Linux or Web",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                WorkflowTarget.entries.forEach { target ->
                    FilterChip(
                        selected = selectedTarget == target,
                        onClick = { onSelectTarget(target) },
                        label = { Text(target.label, maxLines = 1) },
                    )
                }
            }

            Button(
                onClick = onGenerate,
                enabled = !isGenerating && !isPushing,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("ai_generate_workflow_button"),
            ) {
                if (isGenerating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Analyzing project...")
                } else {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Scan Project & Generate .yml")
                }
            }

            if (isGenerating && statusText.isNotBlank()) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            error?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }

            AnimatedVisibility(visible = generated != null) {
                generated?.let { result ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(8.dp),
                                ) {
                                    Text(
                                        result.detectedStack,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                                IconButton(onClick = onClear) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Dismiss generated workflow")
                                }
                            }

                            if (result.detectedPlatforms.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    result.detectedPlatforms.forEach { plat ->
                                        Surface(
                                            color = MaterialTheme.colorScheme.secondaryContainer,
                                            shape = RoundedCornerShape(6.dp),
                                        ) {
                                            Text(
                                                plat,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            if (result.summary.isNotBlank()) {
                                Text(
                                    result.summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            OutlinedTextField(
                                value = result.workflowFileName,
                                onValueChange = onUpdateFileName,
                                label = { Text("File in .github/workflows/") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ai_workflow_filename_input"),
                            )

                            OutlinedTextField(
                                value = result.yamlContent,
                                onValueChange = onUpdateYaml,
                                label = { Text("Generated YAML") },
                                textStyle = MonoTextStyle,
                                minLines = 8,
                                maxLines = 16,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ai_workflow_yaml_editor"),
                            )

                            if (result.artifactHints.isNotEmpty()) {
                                Text(
                                    "Artifacts: ${result.artifactHints.joinToString(", ")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = { onCopyYaml(result.yamlContent) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .testTag("ai_workflow_copy_button"),
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Copy")
                                }
                                Button(
                                    onClick = onPushToGitHub,
                                    enabled = !isPushing && result.yamlContent.isNotBlank(),
                                    modifier = Modifier
                                        .weight(1.4f)
                                        .height(48.dp)
                                        .testTag("ai_workflow_push_button"),
                                ) {
                                    if (isPushing) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                        )
                                    } else {
                                        Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (isPushing) "Pushing..." else "Push to $branch")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkflowDispatchRow(
    workflow: GitHubWorkflow,
    isTriggering: Boolean,
    onBuild: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    workflow.name.ifBlank { workflow.path },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    workflow.path,
                    style = MonoTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Button(
                onClick = onBuild,
                enabled = !isTriggering,
                modifier = Modifier
                    .height(48.dp)
                    .testTag("build_apk_dispatch_${workflow.id}"),
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (workflow.isApkBuildLikely) "Build APK" else "Run")
            }
        }
    }
}

@Composable
private fun WorkflowRunCard(
    run: GitHubWorkflowRun,
    isExpanded: Boolean,
    isLoadingDetails: Boolean,
    jobs: List<GitHubWorkflowJob>,
    artifacts: List<GitHubArtifact>,
    downloadingArtifactId: Long?,
    downloadProgressBytes: Long,
    downloadTotalBytes: Long,
    downloadedFilesByArtifactId: Map<Long, List<SavedApkResult>>,
    downloadErrorByArtifactId: Map<Long, String>,
    onToggleExpand: () -> Unit,
    onRerun: () -> Unit,
    onCancel: () -> Unit,
    onDownloadArtifact: (GitHubArtifact) -> Unit,
    onOpenFile: (SavedApkResult) -> Unit,
    onShareFile: (SavedApkResult) -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenInBrowser: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spinTransition = rememberInfiniteTransition(label = "runSpin")
    val spinAngle by spinTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "runSpinAngle",
    )

    val (statusColor, statusLabel, statusIcon) = when {
        run.isActive -> Triple(
            MaterialTheme.colorScheme.primary,
            if (run.status == "queued") "Queued" else "Building",
            Icons.Rounded.Sync,
        )
        run.conclusion == "success" -> Triple(Color(0xFF22C55E), "Success", Icons.Rounded.CheckCircle)
        run.conclusion == "failure" -> Triple(MaterialTheme.colorScheme.error, "Failed", Icons.Rounded.Error)
        run.conclusion == "cancelled" -> Triple(MaterialTheme.colorScheme.outline, "Cancelled", Icons.Rounded.Cancel)
        else -> Triple(MaterialTheme.colorScheme.secondary, run.conclusion.ifBlank { run.status }, Icons.Rounded.Schedule)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(18.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = statusIcon,
                    contentDescription = statusLabel,
                    tint = statusColor,
                    modifier = Modifier
                        .size(22.dp)
                        .rotate(if (run.isActive) spinAngle else 0f),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "${run.name.ifBlank { "Workflow" }} #${run.runNumber}",
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        run.displayTitle.ifBlank { run.headBranch },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            "${run.headBranch} • ${run.headSha} • $statusLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = statusColor,
                        )
                        val activeArtifactsCount = artifacts.count { !it.expired }
                        if (activeArtifactsCount > 0 && !isExpanded) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(6.dp),
                            ) {
                                Text(
                                    "$activeArtifactsCount file${if (activeArtifactsCount == 1) "" else "s"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                )
                            }
                        }
                    }
                }
                Icon(
                    imageVector = if (isExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (isExpanded) "Collapse details" else "Expand details",
                )
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(tween(150)),
                exit = shrinkVertically(tween(150)) + fadeOut(tween(120)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .padding(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (isLoadingDetails) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text("Loading steps & build files...", style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    // Artifacts (APK, EXE, DMG, IPA, ZIP, etc.)
                    if (artifacts.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Build Artifacts (${artifacts.size})", style = MaterialTheme.typography.labelLarge)
                            TextButton(
                                onClick = onOpenDownloads,
                                modifier = Modifier.height(48.dp),
                            ) {
                                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Downloads")
                            }
                        }
                        artifacts.forEach { art ->
                            val isDl = downloadingArtifactId == art.id
                            val savedFiles = downloadedFilesByArtifactId[art.id].orEmpty()
                            val artError = downloadErrorByArtifactId[art.id]
                            val looksLikeAndroid = art.name.contains("apk", ignoreCase = true) ||
                                art.name.contains("android", ignoreCase = true)

                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Icon(
                                            if (looksLikeAndroid) Icons.Rounded.Android else Icons.Rounded.FolderZip,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(22.dp),
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                art.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                when {
                                                    art.expired -> "Expired on GitHub"
                                                    isDl && downloadTotalBytes > 0L -> "${formatBytes(downloadProgressBytes)} / ${formatBytes(downloadTotalBytes)}"
                                                    isDl -> "Downloading ${formatBytes(downloadProgressBytes)}..."
                                                    savedFiles.isNotEmpty() -> "Saved • ${formatBytes(art.sizeInBytes)}"
                                                    else -> formatBytes(art.sizeInBytes)
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                                            )
                                        }
                                        Button(
                                            onClick = { onDownloadArtifact(art) },
                                            enabled = !art.expired && downloadingArtifactId == null,
                                            modifier = Modifier
                                                .height(48.dp)
                                                .testTag("download_artifact_${art.id}"),
                                        ) {
                                            if (isDl) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(16.dp),
                                                    strokeWidth = 2.dp,
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                )
                                            } else {
                                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                            }
                                            Spacer(Modifier.width(4.dp))
                                            Text(
                                                when {
                                                    isDl -> "Saving..."
                                                    savedFiles.isNotEmpty() -> "Again"
                                                    else -> "Download"
                                                },
                                                maxLines = 1,
                                            )
                                        }
                                    }

                                    if (isDl) {
                                        if (downloadTotalBytes > 0L) {
                                            LinearProgressIndicator(
                                                progress = {
                                                    (downloadProgressBytes.toFloat() / downloadTotalBytes.toFloat()).coerceIn(0f, 1f)
                                                },
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        } else {
                                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                        }
                                    }

                                    if (!artError.isNullOrBlank()) {
                                        Surface(
                                            color = MaterialTheme.colorScheme.errorContainer,
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Text(
                                                artError,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                                modifier = Modifier.padding(8.dp),
                                            )
                                        }
                                    }

                                    if (savedFiles.isNotEmpty()) {
                                        savedFiles.forEach { file ->
                                            Surface(
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                ) {
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            file.fileName,
                                                            style = MonoTextStyle,
                                                            color = MaterialTheme.colorScheme.onSurface,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                        Text(
                                                            file.savedLocationLabel,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    }
                                                    TextButton(
                                                        onClick = { onOpenFile(file) },
                                                        modifier = Modifier.height(48.dp),
                                                    ) {
                                                        Text("Open")
                                                    }
                                                    IconButton(onClick = { onShareFile(file) }) {
                                                        Icon(Icons.Rounded.Share, contentDescription = "Share ${file.fileName}")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else if (!isLoadingDetails && !run.isActive && run.conclusion == "success") {
                        Text(
                            "No downloadable artifacts were uploaded by this run.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    // Jobs & Steps
                    jobs.forEach { job ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(job.name, style = MaterialTheme.typography.labelLarge)
                                job.steps.forEach { step ->
                                    val stepColor = when {
                                        step.conclusion == "success" -> Color(0xFF22C55E)
                                        step.conclusion == "failure" -> MaterialTheme.colorScheme.error
                                        step.status == "in_progress" -> MaterialTheme.colorScheme.primary
                                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = when {
                                                step.conclusion == "success" -> "✓"
                                                step.conclusion == "failure" -> "✗"
                                                step.status == "in_progress" -> "◌"
                                                else -> "•"
                                            },
                                            color = stepColor,
                                            style = MonoTextStyle,
                                        )
                                        Text(
                                            step.name,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Action buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (run.isActive) {
                            OutlinedButton(
                                onClick = onCancel,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp),
                            ) {
                                Icon(Icons.Rounded.Cancel, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Cancel")
                            }
                        } else {
                            OutlinedButton(
                                onClick = onRerun,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp),
                            ) {
                                Icon(Icons.Rounded.Replay, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Re-run")
                            }
                        }
                        TextButton(
                            onClick = onOpenInBrowser,
                            modifier = Modifier.height(48.dp),
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Logs")
                        }
                    }
                }
            }
        }
    }
}

private fun openDownloadedFile(
    context: Context,
    file: SavedApkResult,
    onNotify: (String) -> Unit,
) {
    val uri = Uri.parse(file.uriString)
    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, file.mimeType)
        clipData = ClipData.newRawUri(file.fileName, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val opened = runCatching {
        context.startActivity(Intent.createChooser(viewIntent, "Open ${file.fileName}"))
    }.isSuccess
    if (!opened) {
        shareDownloadedFile(context, file, onNotify)
    }
}

private fun shareDownloadedFile(
    context: Context,
    file: SavedApkResult,
    onNotify: (String) -> Unit,
) {
    val uri = Uri.parse(file.uriString)
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = file.mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(file.fileName, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    runCatching {
        context.startActivity(Intent.createChooser(shareIntent, "Share ${file.fileName}"))
    }.onFailure {
        onNotify("Saved at ${file.savedLocationLabel}")
    }
}

private fun openDownloadsFolder(
    context: Context,
    onNotify: (String) -> Unit,
) {
    runCatching {
        context.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
    }.onFailure {
        onNotify("Open Files → Downloads/GitNconnect")
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format("%.1f KB", kb)
    val mb = kb / 1024.0
    return String.format("%.1f MB", mb)
}
