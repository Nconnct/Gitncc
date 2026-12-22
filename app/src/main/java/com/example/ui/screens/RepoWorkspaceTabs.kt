package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Difference
import androidx.compose.material.icons.rounded.DriveFolderUpload
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NoteAdd
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.RepositoryEntity
import com.example.editor.LanguageRegistry
import com.example.git.FileChangeKind
import com.example.git.GitFileChange
import com.example.ui.RepoWorkspaceUiState
import com.example.ui.components.FolderWipeWarningDialog
import com.example.ui.components.UnifiedDiffViewer
import com.example.ui.components.VsCodeEditorWorkbench
import com.example.ui.components.formatRelativeTimestamp
import com.example.ui.theme.MonoTextStyle

@Composable
fun WorkspaceChangesTab(
    repo: RepositoryEntity,
    state: RepoWorkspaceUiState,
    onLinkFolder: (Uri) -> Unit,
    onSyncNow: () -> Unit,
    onStageFile: (String) -> Unit,
    onStageAll: () -> Unit,
    onUnstageFile: (String) -> Unit,
    onUpdateCommitMessage: (String) -> Unit,
    onDraftCommitWithAi: () -> Unit,
    onCommit: (String) -> Unit,
    onCommitAndPush: (String) -> Unit = {},
    onPush: () -> Unit = {},
    onInspectDiff: (String?) -> Unit,
    onClearDiff: () -> Unit,
    resolveFolderName: (Uri) -> String = { it.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/').orEmpty() },
) {
    val status = state.status
    var maxVisibleStaged by remember { mutableIntStateOf(150) }
    var maxVisibleUnstaged by remember { mutableIntStateOf(150) }
    var pendingLinkFolderUri by remember { mutableStateOf<Uri?>(null) }
    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
        onResult = { uri -> if (uri != null) pendingLinkFolderUri = uri },
    )

    pendingLinkFolderUri?.let { uri ->
        FolderWipeWarningDialog(
            folderName = resolveFolderName(uri),
            repoLabel = repo.name,
            onConfirm = {
                pendingLinkFolderUri = null
                onLinkFolder(uri)
            },
            onDismiss = { pendingLinkFolderUri = null },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            val hasLinkedFolder = repo.linkedFolderUri.isNotBlank()
            val folderLabel = repo.linkedFolderName.ifBlank { "Linked Folder" }
            Surface(
                color = if (hasLinkedFolder) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainer
                },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Column {
                            Text(
                                text = if (hasLinkedFolder) {
                                    "Linked Folder: $folderLabel"
                                } else {
                                    "No phone folder linked"
                                },
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = if (hasLinkedFolder) {
                                    "Edits in this phone folder mirror into the repo on sync."
                                } else {
                                    "Connect a local storage folder to sync edits automatically."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (hasLinkedFolder) {
                        FilledTonalButton(
                            onClick = onSyncNow,
                            enabled = !state.isBusy,
                        ) {
                            Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Sync")
                        }
                    } else {
                        OutlinedButton(onClick = { folderPicker.launch(null) }) {
                            Text("Link")
                        }
                    }
                }
            }
        }

        if (status != null && (status.hasLfsFilter || status.hasCryptFilter)) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                        Text(
                            text = ".gitattributes filter detected (${if (status.hasLfsFilter) "Git LFS" else ""}${if (status.hasLfsFilter && status.hasCryptFilter) " & " else ""}${if (status.hasCryptFilter) "git-crypt" else ""}). Native filter transfer is currently In Development.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }
                }
            }
        }

        if (status != null && status.aheadCount > 0 && repo.remoteUrl.isNotBlank()) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudUpload,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Column {
                                Text(
                                    text = "${status.aheadCount} commit(s) ready to push",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                )
                                Text(
                                    text = "Upload local commits to origin/${status.currentBranch}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = onPush,
                            enabled = !state.isBusy,
                            modifier = Modifier.testTag("push_ahead_banner_button"),
                        ) {
                            Text("Push")
                        }
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                shape = RoundedCornerShape(18.dp),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Commit Changes", style = MaterialTheme.typography.titleMedium)
                        FilledTonalButton(
                            onClick = onDraftCommitWithAi,
                            enabled = !state.isBusy,
                            modifier = Modifier.testTag("draft_ai_commit_button"),
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Draft")
                        }
                    }

                    OutlinedTextField(
                        value = state.draftCommitMessage,
                        onValueChange = onUpdateCommitMessage,
                        label = { Text("Commit message") },
                        placeholder = { Text("feat: describe your change") },
                        minLines = 2,
                        maxLines = 4,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("commit_message_input"),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { onInspectDiff(null) },
                            enabled = !state.isBusy && status != null && !status.isClean,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Difference, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Full Diff")
                        }
                        FilledTonalButton(
                            onClick = { onCommit(state.draftCommitMessage) },
                            enabled = !state.isBusy && state.draftCommitMessage.isNotBlank() && status != null && !status.isClean,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("commit_submit_button"),
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Commit")
                        }
                    }

                    if (repo.remoteUrl.isNotBlank() && status != null && !status.isClean) {
                        Button(
                            onClick = { onCommitAndPush(state.draftCommitMessage) },
                            enabled = !state.isBusy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("commit_and_push_button"),
                        ) {
                            Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (state.draftCommitMessage.isNotBlank()) {
                                    "Commit & Push to ${status.currentBranch}"
                                } else {
                                    "Auto-Commit & Push to ${status.currentBranch}"
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        if (state.activeDiffPath != null) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Diff: ${state.activeDiffPath}",
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = onClearDiff) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close diff")
                        }
                    }
                    UnifiedDiffViewer(diffText = state.activeDiffText)
                }
            }
        }

        if (status == null || status.isClean) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(32.dp),
                        )
                        Spacer(Modifier.height(8.dp))
                        Text("Working tree clean", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Edit files in your linked phone folder or the Files tab to see live status and diffs here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            if (status.staged.isNotEmpty()) {
                val stagedCount = status.staged.size
                val visibleStaged = if (stagedCount > maxVisibleStaged) status.staged.take(maxVisibleStaged) else status.staged
                val animateStaged = stagedCount <= 250
                item {
                    Text(
                        text = "Staged ($stagedCount)",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                items(visibleStaged, key = { "staged_${it.path}" }) { item ->
                    ChangeRow(
                        change = item,
                        onToggleStage = { onUnstageFile(item.path) },
                        onInspect = { onInspectDiff(item.path) },
                        modifier = if (animateStaged) {
                            Modifier.animateItem(
                                fadeInSpec = tween(180),
                                placementSpec = spring(stiffness = Spring.StiffnessMediumLow),
                            )
                        } else {
                            Modifier
                        },
                    )
                }
                if (stagedCount > maxVisibleStaged) {
                    item(key = "show_more_staged") {
                        val remaining = stagedCount - maxVisibleStaged
                        OutlinedButton(
                            onClick = { maxVisibleStaged += 250 },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("show_more_staged_button"),
                        ) {
                            Text("Show ${minOf(250, remaining)} more ($remaining remaining)")
                        }
                    }
                }
            }

            if (status.unstaged.isNotEmpty()) {
                val unstagedCount = status.unstaged.size
                val visibleUnstaged = if (unstagedCount > maxVisibleUnstaged) status.unstaged.take(maxVisibleUnstaged) else status.unstaged
                val animateUnstaged = unstagedCount <= 250
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Unstaged ($unstagedCount)",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                        TextButton(
                            onClick = onStageAll,
                            modifier = Modifier.testTag("stage_all_button"),
                        ) {
                            Text("Stage All")
                        }
                    }
                }
                items(visibleUnstaged, key = { "unstaged_${it.path}" }) { item ->
                    ChangeRow(
                        change = item,
                        onToggleStage = { onStageFile(item.path) },
                        onInspect = { onInspectDiff(item.path) },
                        modifier = if (animateUnstaged) {
                            Modifier.animateItem(
                                fadeInSpec = tween(180),
                                placementSpec = spring(stiffness = Spring.StiffnessMediumLow),
                            )
                        } else {
                            Modifier
                        },
                    )
                }
                if (unstagedCount > maxVisibleUnstaged) {
                    item(key = "show_more_unstaged") {
                        val remaining = unstagedCount - maxVisibleUnstaged
                        OutlinedButton(
                            onClick = { maxVisibleUnstaged += 250 },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("show_more_unstaged_button"),
                        ) {
                            Text("Show ${minOf(250, remaining)} more ($remaining remaining)")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ChangeRow(
    change: GitFileChange,
    onToggleStage: () -> Unit,
    onInspect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val badgeColor = when (change.kind) {
        FileChangeKind.ADDED, FileChangeKind.UNTRACKED -> MaterialTheme.colorScheme.primary
        FileChangeKind.MODIFIED -> MaterialTheme.colorScheme.tertiary
        FileChangeKind.DELETED, FileChangeKind.CONFLICTING -> MaterialTheme.colorScheme.error
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onInspect),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                color = badgeColor.copy(alpha = 0.16f),
                shape = RoundedCornerShape(6.dp),
            ) {
                Text(
                    text = change.kind.name.take(1),
                    style = MonoTextStyle,
                    color = badgeColor,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = change.path,
                style = MonoTextStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onToggleStage) {
                Icon(
                    imageVector = if (change.staged) Icons.Rounded.Remove else Icons.Rounded.Add,
                    contentDescription = if (change.staged) "Unstage file" else "Stage file",
                )
            }
        }
    }
}

@Composable
fun WorkspaceFilesTab(
    state: RepoWorkspaceUiState,
    resolveFolderName: (Uri) -> String = { "Selected Folder" },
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
    onImportFiles: (List<Uri>, Boolean) -> Unit = { _, _ -> },
    onImportFolder: (Uri, Boolean, Boolean, Boolean) -> Unit = { _, _, _, _ -> },
) {
    var showNewFileDialog by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newEntryName by remember { mutableStateOf("") }
    var newFileTemplateCode by remember { mutableStateOf("") }

    var pendingImportFolderUri by remember { mutableStateOf<Uri?>(null) }
    var includeRootFolderName by remember { mutableStateOf(false) }
    var skipHeavyBuildDirs by remember { mutableStateOf(false) }
    var autoStageImport by remember { mutableStateOf(true) }

    val multiFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
        onResult = { uris ->
            if (uris.isNotEmpty()) {
                onImportFiles(uris, true)
            }
        },
    )

    val importFolderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
        onResult = { uri ->
            if (uri != null) {
                pendingImportFolderUri = uri
                includeRootFolderName = state.currentSubPath.isNotBlank()
                skipHeavyBuildDirs = false
                autoStageImport = true
            }
        },
    )

    AnimatedContent(
        targetState = state.openFilePath != null,
        transitionSpec = {
            (fadeIn(tween(200, easing = FastOutSlowInEasing)) +
                scaleIn(initialScale = 0.97f, animationSpec = tween(200, easing = FastOutSlowInEasing)))
                .togetherWith(fadeOut(tween(150)))
        },
        label = "filesOrEditor",
    ) { isEditorOpen ->
        val openPath = state.openFilePath
        if (isEditorOpen && openPath != null) {
            val activeTab = state.openTabs.firstOrNull { it.path == openPath }
            VsCodeEditorWorkbench(
                activePath = openPath,
                activeContent = state.openFileContent,
                isDirty = state.isFileDirty,
                openTabs = state.openTabs,
                repoDependencies = state.repoDependencies,
                languageOverrideId = activeTab?.languageOverrideId,
                onSelectTab = onSelectEditorTab,
                onCloseTab = onCloseEditorTab,
                onUpdateContent = onUpdateOpenFile,
                onSave = onSaveOpenFile,
                onCloseWorkspaceEditor = onCloseEditor,
                onChangeLanguage = onChangeEditorLanguage,
            )
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                if (state.currentSubPath.isNotBlank()) {
                    IconButton(
                        onClick = {
                            val parent = state.currentSubPath.substringBeforeLast('/', "")
                            onNavigateDirectory(parent)
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Parent folder")
                    }
                }
                Text(
                    text = "/" + state.currentSubPath,
                    style = MonoTextStyle,
                    color = MaterialTheme.colorScheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row {
                IconButton(
                    onClick = {
                        newEntryName = ""
                        newFileTemplateCode = ""
                        showNewFileDialog = true
                    },
                    modifier = Modifier.testTag("new_file_button"),
                ) {
                    Icon(Icons.Rounded.NoteAdd, contentDescription = "New file")
                }
                IconButton(
                    onClick = {
                        newEntryName = ""
                        showNewFolderDialog = true
                    },
                    modifier = Modifier.testTag("new_folder_button"),
                ) {
                    Icon(Icons.Rounded.CreateNewFolder, contentDescription = "New folder")
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(
                onClick = { multiFilePicker.launch(arrayOf("*/*")) },
                enabled = !state.isBusy,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("import_files_button"),
            ) {
                Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Add Files", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                onClick = { importFolderPicker.launch(null) },
                enabled = !state.isBusy,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("import_folder_button"),
            ) {
                Icon(Icons.Rounded.DriveFolderUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Add Folder", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.files.isEmpty()) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DriveFolderUpload,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(36.dp),
                            )
                            Text("This folder is empty", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Pick files or an entire project folder from your device to copy everything straight into this repository.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            items(state.files, key = { it.relativePath }) { entry ->
                val detected = if (!entry.isDirectory) LanguageRegistry.detectLanguage(entry.relativePath) else null
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateItem(
                            fadeInSpec = tween(170),
                            placementSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        )
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            if (entry.isDirectory) onNavigateDirectory(entry.relativePath)
                            else onOpenFile(entry.relativePath)
                        },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = if (entry.isDirectory) Icons.Rounded.Folder else Icons.AutoMirrored.Rounded.InsertDriveFile,
                            contentDescription = null,
                            tint = if (entry.isDirectory) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(entry.name, style = MaterialTheme.typography.titleSmall)
                            if (!entry.isDirectory && detected != null) {
                                Text(
                                    "${detected.displayName} • ${entry.sizeBytes} bytes",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (detected != null && detected.id != "plaintext") {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier.padding(end = 6.dp),
                            ) {
                                Text(
                                    text = detected.shortBadge,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                        }
                        IconButton(onClick = { onDeleteEntry(entry.relativePath) }) {
                            Icon(
                                Icons.Rounded.DeleteOutline,
                                contentDescription = "Delete ${entry.name}",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        }
        }
    }

    if (showNewFileDialog || showNewFolderDialog) {
        val isFile = showNewFileDialog
        val templates = remember {
            listOf(
                Triple("C", "main.c", LanguageRegistry.findById("c").snippets.first().code),
                Triple("C++", "main.cpp", LanguageRegistry.findById("cpp").snippets.first().code),
                Triple("Python", "app.py", LanguageRegistry.findById("python").snippets.first().code),
                Triple("SQL", "schema.sql", LanguageRegistry.findById("sql").snippets.first().code),
                Triple("React TS", "App.tsx", LanguageRegistry.findById("typescript").snippets.first().code),
                Triple("HTML5", "index.html", LanguageRegistry.findById("html").snippets.first().code),
                Triple("Node JS", "server.js", LanguageRegistry.findById("javascript").snippets.first().code),
                Triple("Kotlin", "Main.kt", LanguageRegistry.findById("kotlin").snippets.first().code),
            )
        }
        AlertDialog(
            onDismissRequest = {
                showNewFileDialog = false
                showNewFolderDialog = false
            },
            title = { Text(if (isFile) "New File / Starter Template" else "New Folder") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = newEntryName,
                        onValueChange = { newEntryName = it },
                        label = { Text(if (isFile) "Filename (e.g. main.cpp, query.sql)" else "Folder name") },
                        singleLine = true,
                        modifier = Modifier.testTag("new_entry_name_input"),
                    )
                    if (isFile) {
                        Text(
                            "Full-Stack Quick Starters:",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            templates.forEach { (label, defaultName, code) ->
                                FilterChip(
                                    selected = newEntryName == defaultName && newFileTemplateCode.isNotEmpty(),
                                    onClick = {
                                        newEntryName = defaultName
                                        newFileTemplateCode = code
                                    },
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (isFile) onCreateFile(newEntryName, newFileTemplateCode) else onCreateFolder(newEntryName)
                        showNewFileDialog = false
                        showNewFolderDialog = false
                    },
                    enabled = newEntryName.isNotBlank(),
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showNewFileDialog = false
                        showNewFolderDialog = false
                    },
                ) { Text("Cancel") }
            },
        )
    }

    pendingImportFolderUri?.let { folderUri ->
        val folderName = remember(folderUri) { resolveFolderName(folderUri) }
        val currentDir = if (state.currentSubPath.isBlank()) "/" else "/${state.currentSubPath}"
        val destPreview = if (includeRootFolderName) {
            if (state.currentSubPath.isBlank()) "/$folderName" else "/${state.currentSubPath}/$folderName"
        } else {
            currentDir
        }
        AlertDialog(
            onDismissRequest = { pendingImportFolderUri = null },
            title = { Text("Add Folder '$folderName'") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Files will be copied fast straight into $destPreview. The .git folder is always skipped to protect history.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { includeRootFolderName = !includeRootFolderName }
                            .padding(vertical = 2.dp),
                    ) {
                        Checkbox(
                            checked = includeRootFolderName,
                            onCheckedChange = { includeRootFolderName = it },
                        )
                        Text(
                            "Keep '$folderName/' wrapper folder",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { autoStageImport = !autoStageImport }
                            .padding(vertical = 2.dp),
                    ) {
                        Checkbox(
                            checked = autoStageImport,
                            onCheckedChange = { autoStageImport = it },
                        )
                        Text(
                            "Auto-stage files for commit",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { skipHeavyBuildDirs = !skipHeavyBuildDirs }
                            .padding(vertical = 2.dp),
                    ) {
                        Checkbox(
                            checked = skipHeavyBuildDirs,
                            onCheckedChange = { skipHeavyBuildDirs = it },
                        )
                        Text(
                            "Skip cache folders (node_modules, build, .gradle)",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Text(
                        "Tip: enable skipping cache folders for much faster imports and pushes on large projects.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val chosen = folderUri
                        val wrap = includeRootFolderName
                        val skip = skipHeavyBuildDirs
                        val stage = autoStageImport
                        pendingImportFolderUri = null
                        onImportFolder(chosen, wrap, skip, stage)
                    },
                    modifier = Modifier.testTag("confirm_import_folder_button"),
                ) {
                    Text("Import All")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingImportFolderUri = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
fun WorkspaceHistoryAndConfigTab(
    repo: RepositoryEntity,
    state: RepoWorkspaceUiState,
    onLinkFolder: (Uri) -> Unit,
    onUnlinkFolder: () -> Unit,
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
    resolveFolderName: (Uri) -> String = { it.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/').orEmpty() },
) {
    var newBranchName by remember { mutableStateOf("") }
    var autoSync by remember(repo.id, repo.autoSyncEnabled) { mutableStateOf(repo.autoSyncEnabled) }
    var intervalMinutes by remember(repo.id, repo.syncIntervalMinutes) { mutableIntStateOf(repo.syncIntervalMinutes) }
    var wifiOnly by remember(repo.id, repo.wifiOnly) { mutableStateOf(repo.wifiOnly) }
    var autoCommitOnSync by remember(repo.id, repo.autoCommitOnSync) { mutableStateOf(repo.autoCommitOnSync) }
    var remoteUrl by remember(repo.id, repo.remoteUrl) { mutableStateOf(repo.remoteUrl) }
    var username by remember(repo.id, repo.username) { mutableStateOf(repo.username) }
    var newToken by remember { mutableStateOf("") }

    var pendingLinkFolderUri by remember { mutableStateOf<Uri?>(null) }
    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
        onResult = { uri -> if (uri != null) pendingLinkFolderUri = uri },
    )

    pendingLinkFolderUri?.let { uri ->
        FolderWipeWarningDialog(
            folderName = resolveFolderName(uri).ifBlank { "Selected Folder" },
            repoLabel = repo.name,
            onConfirm = {
                pendingLinkFolderUri = null
                onLinkFolder(uri)
            },
            onDismiss = { pendingLinkFolderUri = null },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Local Storage Folder Link Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            shape = RoundedCornerShape(18.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val hasLinkedFolder = repo.linkedFolderUri.isNotBlank()
                val folderLabel = repo.linkedFolderName.ifBlank { "Linked Folder" }
                Text("Local Storage Folder Sync", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = if (hasLinkedFolder) {
                        "Connected to phone folder '$folderLabel'. Any edits in that folder are mirrored, auto-committed, and pushed on sync. Changing the folder deletes its existing files first and clones this repo cleanly into it."
                    } else {
                        "No external phone folder linked yet. Selecting a folder deletes its existing files first and clones this repo cleanly into it."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { folderPicker.launch(null) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (hasLinkedFolder) "Change Folder" else "Select Folder")
                    }
                    if (hasLinkedFolder) {
                        OutlinedButton(onClick = onUnlinkFolder) {
                            Text("Unlink")
                        }
                    }
                }
            }
        }

        // Branch management
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            shape = RoundedCornerShape(18.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Branches", style = MaterialTheme.typography.titleMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = newBranchName,
                        onValueChange = { newBranchName = it },
                        label = { Text("New branch name") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            onCreateBranch(newBranchName)
                            newBranchName = ""
                        },
                        enabled = newBranchName.isNotBlank(),
                    ) { Text("Create") }
                }

                state.branches.forEach { b ->
                    Surface(
                        color = if (b.isCurrent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = !b.isCurrent) { onCheckoutBranch(b.shortName) },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(b.shortName, style = MonoTextStyle)
                            Text(
                                text = if (b.isCurrent) "ACTIVE" else if (b.isRemote) "REMOTE" else "SWITCH",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (b.isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // Commit history
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            shape = RoundedCornerShape(18.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Commit History (${state.commits.size})", style = MaterialTheme.typography.titleMedium)
                if (state.commits.isEmpty()) {
                    Text(
                        "No commits yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    state.commits.take(25).forEach { c ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onInspectCommitDiff(c.sha) },
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(c.shortSha, style = MonoTextStyle, color = MaterialTheme.colorScheme.secondary)
                                    Text(
                                        formatRelativeTimestamp(c.timestampMs),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(c.message, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${c.authorName} <${c.authorEmail}>",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (state.selectedCommitSha == c.sha) {
                                    Spacer(Modifier.height(8.dp))
                                    UnifiedDiffViewer(diffText = state.selectedCommitDiff)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Sync & Remote config
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            shape = RoundedCornerShape(18.dp),
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Sync & Remote Configuration", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = remoteUrl,
                    onValueChange = { remoteUrl = it },
                    label = { Text("Origin remote URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = username,
                        onValueChange = { username = it },
                        label = { Text("Username") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = newToken,
                        onValueChange = { newToken = it },
                        label = { Text("New PAT (blank = keep)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Auto-commit folder changes on sync", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = autoCommitOnSync, onCheckedChange = { autoCommitOnSync = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Background auto-sync", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = autoSync, onCheckedChange = { autoSync = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Wi-Fi only constraint", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = wifiOnly, onCheckedChange = { wifiOnly = it })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 30, 60, 360).forEach { mins ->
                        val label = if (mins >= 60) "${mins / 60}h" else "${mins}m"
                        if (intervalMinutes == mins) {
                            FilledTonalButton(onClick = { intervalMinutes = mins }, modifier = Modifier.weight(1f)) {
                                Text(label)
                            }
                        } else {
                            OutlinedButton(onClick = { intervalMinutes = mins }, modifier = Modifier.weight(1f)) {
                                Text(label)
                            }
                        }
                    }
                }
                Button(
                    onClick = {
                        onUpdateRepoConfig(
                            autoSync,
                            intervalMinutes,
                            wifiOnly,
                            autoCommitOnSync,
                            remoteUrl,
                            username,
                            newToken.takeIf { it.isNotBlank() },
                        )
                        newToken = ""
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Save Repository Configuration")
                }
            }
        }
    }
}
