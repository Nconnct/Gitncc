package com.example.ui.screens

import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.RepoWorkspaceUiState
import com.example.ui.components.BranchPill

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepoWorkspaceScreen(
    repoId: String,
    state: RepoWorkspaceUiState,
    onLoadWorkspace: (String) -> Unit,
    onBack: () -> Unit,
    onSyncNow: (String) -> Unit,
    onPull: () -> Unit,
    onPush: () -> Unit,
    onLinkFolder: (String, Uri) -> Unit,
    onUnlinkFolder: (String) -> Unit,
    onStageFile: (String) -> Unit,
    onStageAll: () -> Unit,
    onUnstageFile: (String) -> Unit,
    onUpdateCommitMessage: (String) -> Unit,
    onDraftCommitWithAi: () -> Unit,
    onCommit: (String) -> Unit,
    onCommitAndPush: (String) -> Unit = {},
    onInspectDiff: (String?) -> Unit,
    onClearDiff: () -> Unit,
    onNavigateDirectory: (String) -> Unit,
    onOpenFile: (String) -> Unit,
    onSelectEditorTab: (String) -> Unit,
    onCloseEditorTab: (String) -> Unit,
    onChangeEditorLanguage: (String) -> Unit,
    onUpdateOpenFile: (String) -> Unit,
    onSaveOpenFile: () -> Unit,
    onCloseEditor: () -> Unit,
    onCreateFile: (String, String) -> Unit,
    onCreateFolder: (String) -> Unit,
    onDeleteEntry: (String) -> Unit,
    resolveFolderName: (Uri) -> String = { "Selected Folder" },
    onImportFiles: (List<Uri>, Boolean) -> Unit = { _, _ -> },
    onImportFolder: (Uri, Boolean, Boolean, Boolean) -> Unit = { _, _, _, _ -> },
    onCancelImport: () -> Unit = {},
    onInspectCommitDiff: (String) -> Unit,
    onCreateBranch: (String) -> Unit,
    onCheckoutBranch: (String) -> Unit,
    onUpdateRepoConfig: (
        autoSync: Boolean,
        intervalMinutes: Int,
        wifiOnly: Boolean,
        autoCommitOnSync: Boolean,
        remoteUrl: String,
        username: String,
        newToken: String?,
    ) -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(repoId) {
        onLoadWorkspace(repoId)
    }

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val repo = state.repo

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("workspace_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back to repositories",
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = repo?.name ?: "Workspace",
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (repo != null) {
                            Spacer(Modifier.height(2.dp))
                            BranchPill(branchName = state.status?.currentBranch ?: repo.currentBranch)
                        }
                    }
                },
                actions = {
                    if (repo != null) {
                        IconButton(
                            onClick = onPull,
                            enabled = !state.isBusy,
                            modifier = Modifier.testTag("workspace_pull_button"),
                        ) {
                            Icon(Icons.Rounded.ArrowDownward, contentDescription = "Pull")
                        }
                        IconButton(
                            onClick = onPush,
                            enabled = !state.isBusy,
                            modifier = Modifier.testTag("workspace_push_button"),
                        ) {
                            Icon(Icons.Rounded.ArrowUpward, contentDescription = "Push")
                        }
                        val busyRotation = if (state.isBusy) {
                            val inf = rememberInfiniteTransition(label = "wsSync")
                            inf.animateFloat(
                                initialValue = 0f,
                                targetValue = 360f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(900, easing = LinearEasing),
                                    repeatMode = RepeatMode.Restart,
                                ),
                                label = "wsSyncRot",
                            ).value
                        } else {
                            0f
                        }
                        FilledTonalButton(
                            onClick = { onSyncNow(repo.id) },
                            enabled = !state.isBusy,
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .testTag("workspace_sync_button"),
                        ) {
                            Icon(
                                Icons.Rounded.Sync,
                                contentDescription = null,
                                modifier = Modifier
                                    .size(16.dp)
                                    .graphicsLayer { rotationZ = busyRotation },
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Sync")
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
                    .widthIn(max = 760.dp),
            ) {
                AnimatedVisibility(visible = state.isBusy) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        val progress = state.importProgress
                        if (progress != null) {
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        if (state.busyMessage.isNotBlank() || state.canCancelImport) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = state.busyMessage,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (state.canCancelImport) {
                                    TextButton(
                                        onClick = onCancelImport,
                                        modifier = Modifier.testTag("cancel_import_button"),
                                    ) {
                                        Text("Cancel")
                                    }
                                }
                            }
                        }
                    }
                }

                PrimaryTabRow(selectedTabIndex = selectedTab) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = {
                            val count = state.status?.totalPendingCount ?: 0
                            Text(if (count > 0) "Changes ($count)" else "Changes")
                        },
                        modifier = Modifier.testTag("tab_changes"),
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text("Files") },
                        modifier = Modifier.testTag("tab_files"),
                    )
                    Tab(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        text = { Text("History & Config") },
                        modifier = Modifier.testTag("tab_history"),
                    )
                }

                if (repo == null) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("Loading repository...")
                    }
                } else {
                    AnimatedContent(
                        targetState = selectedTab,
                        transitionSpec = {
                            val direction = if (targetState > initialState) 1 else -1
                            (slideInHorizontally(animationSpec = tween(220, easing = FastOutSlowInEasing)) { direction * it / 5 } +
                                fadeIn(animationSpec = tween(190)))
                                .togetherWith(
                                    slideOutHorizontally(animationSpec = tween(180, easing = FastOutSlowInEasing)) { -direction * it / 6 } +
                                        fadeOut(animationSpec = tween(150)),
                                )
                        },
                        label = "workspaceTabContent",
                        modifier = Modifier.weight(1f),
                    ) { tab ->
                        when (tab) {
                            0 -> WorkspaceChangesTab(
                                repo = repo,
                                state = state,
                                onLinkFolder = { uri -> onLinkFolder(repo.id, uri) },
                                onSyncNow = { onSyncNow(repo.id) },
                                onStageFile = onStageFile,
                                onStageAll = onStageAll,
                                onUnstageFile = onUnstageFile,
                                onUpdateCommitMessage = onUpdateCommitMessage,
                                onDraftCommitWithAi = onDraftCommitWithAi,
                                onCommit = onCommit,
                                onCommitAndPush = onCommitAndPush,
                                onPush = onPush,
                                onInspectDiff = onInspectDiff,
                                onClearDiff = onClearDiff,
                                resolveFolderName = resolveFolderName,
                            )
                            1 -> WorkspaceFilesTab(
                                state = state,
                                resolveFolderName = resolveFolderName,
                                onNavigateDirectory = onNavigateDirectory,
                                onOpenFile = onOpenFile,
                                onSelectEditorTab = onSelectEditorTab,
                                onCloseEditorTab = onCloseEditorTab,
                                onChangeEditorLanguage = onChangeEditorLanguage,
                                onUpdateOpenFile = onUpdateOpenFile,
                                onSaveOpenFile = onSaveOpenFile,
                                onCloseEditor = onCloseEditor,
                                onCreateFile = onCreateFile,
                                onCreateFolder = onCreateFolder,
                                onDeleteEntry = onDeleteEntry,
                                onImportFiles = onImportFiles,
                                onImportFolder = onImportFolder,
                            )
                            2 -> WorkspaceHistoryAndConfigTab(
                                repo = repo,
                                state = state,
                                onLinkFolder = { uri -> onLinkFolder(repo.id, uri) },
                                onUnlinkFolder = { onUnlinkFolder(repo.id) },
                                onInspectCommitDiff = onInspectCommitDiff,
                                onCreateBranch = onCreateBranch,
                                onCheckoutBranch = onCheckoutBranch,
                                onUpdateRepoConfig = onUpdateRepoConfig,
                                resolveFolderName = resolveFolderName,
                            )
                        }
                    }
                }
            }
        }
    }
}
