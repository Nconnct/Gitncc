package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.RepositoryEntity
import com.example.data.local.SyncLogEntity
import com.example.ui.components.BranchPill
import com.example.ui.components.FolderWipeWarningBanner
import com.example.ui.components.FolderWipeWarningDialog
import com.example.ui.components.SyncStatusBadge
import com.example.ui.components.formatRelativeTimestamp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepositoriesScreen(
    repositories: List<RepositoryEntity>,
    syncLogs: List<SyncLogEntity>,
    isBusy: Boolean,
    busyMessage: String,
    resolveFolderName: (Uri) -> String,
    onOpenRepo: (String) -> Unit,
    onSyncRepo: (String) -> Unit,
    onSyncAll: () -> Unit,
    onLinkFolderToRepo: (String, Uri) -> Unit,
    onOpenStartupConnect: () -> Unit,
    onDeleteRepo: (String) -> Unit,
    onCloneRepo: (
        name: String,
        url: String,
        username: String,
        token: String,
        autoSync: Boolean,
        intervalMinutes: Int,
        wifiOnly: Boolean,
        submodules: Boolean,
        linkedFolderUri: Uri?,
    ) -> Unit,
    onInitLocalRepo: (
        name: String,
        branch: String,
        remoteUrl: String,
        username: String,
        token: String,
        autoSync: Boolean,
        intervalMinutes: Int,
        wifiOnly: Boolean,
        linkedFolderUri: Uri?,
    ) -> Unit,
    modifier: Modifier = Modifier,
) {
    var searchQuery by remember { mutableStateOf("") }
    var showAddSheet by remember { mutableStateOf(false) }
    var showLogsSheet by remember { mutableStateOf(false) }
    var repoToDelete by remember { mutableStateOf<RepositoryEntity?>(null) }
    var folderTargetRepoId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingLinkFolder by remember { mutableStateOf<Triple<String, String, Uri>?>(null) }

    val cardFolderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
        onResult = { uri ->
            val targetId = folderTargetRepoId
            folderTargetRepoId = null
            if (uri != null && targetId != null) {
                val repoLabel = repositories.firstOrNull { it.id == targetId }?.name ?: "this repository"
                pendingLinkFolder = Triple(targetId, repoLabel, uri)
            }
        },
    )

    pendingLinkFolder?.let { (targetId, repoLabel, uri) ->
        FolderWipeWarningDialog(
            folderName = resolveFolderName(uri),
            repoLabel = repoLabel,
            onConfirm = {
                pendingLinkFolder = null
                onLinkFolderToRepo(targetId, uri)
            },
            onDismiss = { pendingLinkFolder = null },
        )
    }

    val filtered = remember(repositories, searchQuery) {
        if (searchQuery.isBlank()) repositories
        else repositories.filter {
            it.name.contains(searchQuery, ignoreCase = true) ||
                it.remoteUrl.contains(searchQuery, ignoreCase = true) ||
                it.currentBranch.contains(searchQuery, ignoreCase = true) ||
                it.linkedFolderName.contains(searchQuery, ignoreCase = true)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = "${repositories.size} repository container(s) • Free & Ad-Free",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showLogsSheet = true },
                        modifier = Modifier.testTag("sync_logs_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = "Sync activity logs",
                        )
                    }
                    if (repositories.isNotEmpty()) {
                        val allSpinAngle = if (isBusy) {
                            val inf = rememberInfiniteTransition(label = "allSync")
                            inf.animateFloat(
                                initialValue = 0f,
                                targetValue = 360f,
                                animationSpec = infiniteRepeatable(
                                    animation = tween(900, easing = LinearEasing),
                                    repeatMode = RepeatMode.Restart,
                                ),
                                label = "allSyncRot",
                            ).value
                        } else {
                            0f
                        }
                        IconButton(
                            onClick = onSyncAll,
                            modifier = Modifier.testTag("sync_all_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Sync,
                                contentDescription = "Sync all repositories",
                                modifier = Modifier.graphicsLayer { rotationZ = allSpinAngle },
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showAddSheet = true },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("add_repo_fab"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "Add or clone repository",
                )
            }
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
                    .widthIn(max = 680.dp)
                    .padding(horizontal = 16.dp),
            ) {
                AnimatedVisibility(visible = isBusy) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                )
                                Text(
                                    text = busyMessage.ifBlank { "Working..." },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }

                if (repositories.isNotEmpty()) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search repos, folders, or branches...") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                            .testTag("repo_search_input"),
                    )
                }

                AnimatedContent(
                    targetState = repositories.isEmpty(),
                    transitionSpec = {
                        fadeIn(tween(220)) togetherWith fadeOut(tween(180))
                    },
                    label = "reposEmptyOrList",
                    modifier = Modifier.weight(1f),
                ) { isEmpty ->
                    if (isEmpty) {
                        EmptyRepositoriesState(
                            onStartupWizardClick = onOpenStartupConnect,
                            onAddClick = { showAddSheet = true },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(bottom = 96.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(filtered, key = { it.id }) { repo ->
                                RepositoryCard(
                                    repo = repo,
                                    onOpen = { onOpenRepo(repo.id) },
                                    onSync = { onSyncRepo(repo.id) },
                                    onLinkFolder = {
                                        folderTargetRepoId = repo.id
                                        cardFolderPicker.launch(null)
                                    },
                                    onDelete = { repoToDelete = repo },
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

    if (showAddSheet) {
        AddRepositorySheet(
            resolveFolderName = resolveFolderName,
            onDismiss = { showAddSheet = false },
            onClone = { name, url, user, token, autoSync, interval, wifiOnly, submodules, folderUri ->
                showAddSheet = false
                onCloneRepo(name, url, user, token, autoSync, interval, wifiOnly, submodules, folderUri)
            },
            onInitLocal = { name, branch, url, user, token, autoSync, interval, wifiOnly, folderUri ->
                showAddSheet = false
                onInitLocalRepo(name, branch, url, user, token, autoSync, interval, wifiOnly, folderUri)
            },
        )
    }

    if (showLogsSheet) {
        SyncLogsBottomSheet(
            logs = syncLogs,
            onDismiss = { showLogsSheet = false },
        )
    }

    repoToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { repoToDelete = null },
            title = { Text("Remove ${target.name}?") },
            text = {
                Text("This deletes the app's Git clone and credentials. Your GitHub remote and any external phone folder files remain intact.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteRepo(target.id)
                        repoToDelete = null
                    },
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { repoToDelete = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun EmptyRepositoriesState(
    onStartupWizardClick: () -> Unit,
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.surfaceContainer,
                            MaterialTheme.colorScheme.background,
                        ),
                    ),
                ),
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_empty_repos_1797446325433),
                contentDescription = "GitNconnect repository graph illustration",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(Modifier.height(20.dp))
        Text(
            text = stringResource(R.string.empty_repos_title),
            style = MaterialTheme.typography.headlineSmall,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.empty_repos_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = onStartupWizardClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .testTag("empty_connect_folder_button"),
        ) {
            Icon(Icons.Rounded.FolderOpen, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Connect GitHub & Local Folder")
        }
        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = onAddClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("empty_add_repo_button"),
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Manual Clone / Local Init")
        }
    }
}

@Composable
private fun RepositoryCard(
    repo: RepositoryEntity,
    onOpen: () -> Unit,
    onSync: () -> Unit,
    onLinkFolder: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onOpen)
            .testTag("repo_card_${repo.id}"),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.size(40.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.FolderCopy,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = repo.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = repo.remoteUrl.ifBlank { "Local-only workspace" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                SyncStatusBadge(statusName = repo.lastSyncStatus)
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BranchPill(branchName = repo.currentBranch)
                if (repo.linkedFolderUri.isNotBlank()) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FolderOpen,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = repo.linkedFolderName.ifBlank { "Linked Folder" },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (repo.autoSyncEnabled) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Schedule,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "${repo.syncIntervalMinutes}m",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = formatRelativeTimestamp(repo.lastSyncedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (repo.lastSyncMessage.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = repo.lastSyncMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("delete_repo_${repo.id}"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Delete repository",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(
                    onClick = onLinkFolder,
                    modifier = Modifier.padding(end = 6.dp),
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (repo.linkedFolderUri.isNotBlank()) "Folder" else "Link Folder")
                }
                FilledTonalButton(
                    onClick = onSync,
                    modifier = Modifier.testTag("sync_repo_${repo.id}"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Sync,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("Sync")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddRepositorySheet(
    resolveFolderName: (Uri) -> String,
    onDismiss: () -> Unit,
    onClone: (
        name: String,
        url: String,
        username: String,
        token: String,
        autoSync: Boolean,
        intervalMinutes: Int,
        wifiOnly: Boolean,
        submodules: Boolean,
        linkedFolderUri: Uri?,
    ) -> Unit,
    onInitLocal: (
        name: String,
        branch: String,
        remoteUrl: String,
        username: String,
        token: String,
        autoSync: Boolean,
        intervalMinutes: Int,
        wifiOnly: Boolean,
        linkedFolderUri: Uri?,
    ) -> Unit,
) {
    var isCloneMode by remember { mutableStateOf(true) }
    var name by remember { mutableStateOf("") }
    var remoteUrl by remember { mutableStateOf("") }
    var defaultBranch by remember { mutableStateOf("main") }
    var username by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var autoSync by remember { mutableStateOf(true) }
    var intervalMinutes by remember { mutableIntStateOf(30) }
    var wifiOnly by remember { mutableStateOf(true) }
    var syncSubmodules by remember { mutableStateOf(false) }
    var linkedFolderUri by remember { mutableStateOf<Uri?>(null) }
    var linkedFolderName by remember { mutableStateOf("") }
    var showWipeWarning by remember { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
        onResult = { uri ->
            if (uri != null) {
                linkedFolderUri = uri
                linkedFolderName = resolveFolderName(uri)
            }
        },
    )

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Add Repository Container",
                style = MaterialTheme.typography.headlineSmall,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isCloneMode) {
                    Button(
                        onClick = { isCloneMode = true },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Clone HTTPS")
                    }
                    OutlinedButton(
                        onClick = { isCloneMode = false },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.FolderCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("New Local")
                    }
                } else {
                    OutlinedButton(
                        onClick = { isCloneMode = true },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Clone HTTPS")
                    }
                    Button(
                        onClick = { isCloneMode = false },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.FolderCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("New Local")
                    }
                }
            }

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(if (isCloneMode) "Display name (optional)" else "Repository name") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sheet_repo_name_input"),
            )

            OutlinedTextField(
                value = remoteUrl,
                onValueChange = { remoteUrl = it },
                label = { Text(if (isCloneMode) "Remote HTTPS URL" else "Optional origin HTTPS URL") },
                placeholder = { Text("https://github.com/user/repo.git") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sheet_remote_url_input"),
            )

            OutlinedButton(
                onClick = { folderPicker.launch(null) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    if (linkedFolderName.isNotBlank()) "Linked Folder: $linkedFolderName"
                    else "Select Local Storage Folder (optional)",
                )
            }

            if (isCloneMode && linkedFolderUri != null) {
                FolderWipeWarningBanner(folderName = linkedFolderName)
            }

            if (!isCloneMode) {
                OutlinedTextField(
                    value = defaultBranch,
                    onValueChange = { defaultBranch = it },
                    label = { Text("Initial branch") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username (if needed)") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("PAT (or GitHub login)") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Background auto-sync", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Auto-syncs linked phone folder ↔ GitHub via WorkManager",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = autoSync, onCheckedChange = { autoSync = it })
            }

            AnimatedVisibility(visible = autoSync) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(15, 30, 60, 360).forEach { mins ->
                            val label = if (mins >= 60) "${mins / 60}h" else "${mins}m"
                            if (intervalMinutes == mins) {
                                FilledTonalButton(
                                    onClick = { intervalMinutes = mins },
                                    modifier = Modifier.weight(1f),
                                ) { Text(label) }
                            } else {
                                OutlinedButton(
                                    onClick = { intervalMinutes = mins },
                                    modifier = Modifier.weight(1f),
                                ) { Text(label) }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Sync on Wi-Fi only", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = wifiOnly, onCheckedChange = { wifiOnly = it })
                    }
                }
            }

            if (isCloneMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Clone submodules (no paywall)", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = syncSubmodules, onCheckedChange = { syncSubmodules = it })
                }
            }

            Spacer(Modifier.height(4.dp))

            Button(
                onClick = {
                    if (isCloneMode) {
                        if (linkedFolderUri != null) {
                            showWipeWarning = true
                        } else {
                            onClone(
                                name,
                                remoteUrl,
                                username,
                                token,
                                autoSync,
                                intervalMinutes,
                                wifiOnly,
                                syncSubmodules,
                                null,
                            )
                        }
                    } else {
                        onInitLocal(
                            name,
                            defaultBranch,
                            remoteUrl,
                            username,
                            token,
                            autoSync,
                            intervalMinutes,
                            wifiOnly,
                            linkedFolderUri,
                        )
                    }
                },
                enabled = if (isCloneMode) remoteUrl.isNotBlank() else name.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("confirm_add_repo_button"),
            ) {
                Text(if (isCloneMode) "Clone Repository" else "Initialize Local Repository")
            }
        }
    }

    if (showWipeWarning && linkedFolderUri != null) {
        FolderWipeWarningDialog(
            folderName = linkedFolderName,
            repoLabel = name.ifBlank { remoteUrl.substringAfterLast('/').removeSuffix(".git").ifBlank { "this repository" } },
            onConfirm = {
                showWipeWarning = false
                onClone(
                    name,
                    remoteUrl,
                    username,
                    token,
                    autoSync,
                    intervalMinutes,
                    wifiOnly,
                    syncSubmodules,
                    linkedFolderUri,
                )
            },
            onDismiss = { showWipeWarning = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SyncLogsBottomSheet(
    logs: List<SyncLogEntity>,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            Text("Recent Sync & Git Activity", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(12.dp))
            if (logs.isEmpty()) {
                Text(
                    "No sync or commit events recorded yet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.height(340.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(logs, key = { it.id }) { log ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${log.repoName} • ${log.operation}",
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    Text(
                                        text = log.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                Column(horizontalAlignment = Alignment.End) {
                                    SyncStatusBadge(statusName = log.status)
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = formatRelativeTimestamp(log.timestamp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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
