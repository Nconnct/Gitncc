package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.UserSettings
import com.example.github.GitHubRepo
import com.example.ui.GitHubUiState
import com.example.ui.components.FolderWipeWarningBanner
import com.example.ui.components.FolderWipeWarningDialog

/**
 * Startup onboarding sheet shown on first launch so the user can connect GitHub,
 * choose a repository, and pick a local storage folder right at startup.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StartupConnectSheet(
    settings: UserSettings,
    githubState: GitHubUiState,
    resolveFolderName: (Uri) -> String,
    onSignInToken: (String) -> Unit,
    onStartDeviceFlow: (String) -> Unit,
    onCheckDeviceFlowNow: () -> Unit = {},
    onCancelDeviceFlow: () -> Unit,
    onSelectFolderAndConnectGitHubRepo: (
        ghRepo: GitHubRepo,
        folderUri: Uri,
        autoSync: Boolean,
    ) -> Unit,
    onCreateLocalRepoWithFolder: (
        repoName: String,
        folderUri: Uri,
        autoSync: Boolean,
    ) -> Unit,
    onDismiss: () -> Unit,
    hasClientSecret: Boolean = false,
    buildAuthorizeUrl: (String) -> String = { "" },
) {
    var selectedFolderUri by remember { mutableStateOf<Uri?>(null) }
    var selectedFolderName by remember { mutableStateOf("") }
    var selectedGitHubRepo by remember { mutableStateOf<GitHubRepo?>(null) }
    var localRepoName by remember { mutableStateOf("") }
    var autoSync by remember { mutableStateOf(true) }
    var pendingWipeClone by remember { mutableStateOf<Pair<GitHubRepo, Uri>?>(null) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
        onResult = { uri ->
            if (uri != null) {
                selectedFolderUri = uri
                val name = resolveFolderName(uri)
                selectedFolderName = name
                if (localRepoName.isBlank()) localRepoName = name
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
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Connect Folder & GitHub", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "Any changes in your selected phone folder will sync with your repository.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onDismiss) { Text("Skip") }
            }

            // Step 1: Select Local Storage Folder
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            imageVector = if (selectedFolderUri != null) Icons.Rounded.CheckCircle else Icons.Rounded.FolderOpen,
                            contentDescription = null,
                            tint = if (selectedFolderUri != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
                        )
                        Text("Step 1 • Select Local Storage Folder", style = MaterialTheme.typography.titleSmall)
                    }
                    FilledTonalButton(
                        onClick = { folderPicker.launch(null) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("startup_pick_folder_button"),
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (selectedFolderName.isNotBlank()) "Selected: $selectedFolderName"
                            else "Choose Phone Folder",
                        )
                    }
                    if (selectedFolderUri != null && settings.githubLogin.isNotBlank()) {
                        FolderWipeWarningBanner(folderName = selectedFolderName)
                    }
                }
            }

            // Step 2: Connect GitHub or Create Local Repo
            if (settings.githubLogin.isBlank()) {
                GitHubSignInCard(
                    savedClientId = settings.githubOAuthClientId,
                    githubState = githubState,
                    onSignInToken = onSignInToken,
                    onStartDeviceFlow = onStartDeviceFlow,
                    onCheckDeviceFlowNow = onCheckDeviceFlowNow,
                    onCancelDeviceFlow = onCancelDeviceFlow,
                    hasClientSecret = hasClientSecret,
                    buildAuthorizeUrl = buildAuthorizeUrl,
                )

                if (selectedFolderUri != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Or start offline with this folder first", style = MaterialTheme.typography.titleSmall)
                            OutlinedTextField(
                                value = localRepoName,
                                onValueChange = { localRepoName = it },
                                label = { Text("Repository name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedButton(
                                onClick = {
                                    selectedFolderUri?.let { uri ->
                                        onCreateLocalRepoWithFolder(localRepoName, uri, autoSync)
                                    }
                                },
                                enabled = localRepoName.isNotBlank(),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Initialize Local Repo with Folder")
                            }
                        }
                    }
                }
            } else {
                var startupRepoQuery by remember { mutableStateOf("") }
                val filteredStartupRepos = remember(githubState.repos, startupRepoQuery) {
                    if (startupRepoQuery.isBlank()) githubState.repos
                    else githubState.repos.filter {
                        it.fullName.contains(startupRepoQuery, ignoreCase = true)
                    }
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Step 2 • Pick GitHub Repo (@${settings.githubLogin})",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        if (githubState.repos.isEmpty()) {
                            Text(
                                "Loading your GitHub repositories...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            OutlinedTextField(
                                value = startupRepoQuery,
                                onValueChange = { startupRepoQuery = it },
                                label = { Text("Search your GitHub repos") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            filteredStartupRepos.take(8).forEach { repo ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { selectedGitHubRepo = repo }
                                        .padding(vertical = 4.dp),
                                ) {
                                    RadioButton(
                                        selected = selectedGitHubRepo?.id == repo.id,
                                        onClick = { selectedGitHubRepo = repo },
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(repo.fullName, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            repo.defaultBranch,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Auto-commit & two-way sync (30m)", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = autoSync, onCheckedChange = { autoSync = it })
                }

                Button(
                    onClick = {
                        val uri = selectedFolderUri ?: return@Button
                        val repo = selectedGitHubRepo ?: return@Button
                        pendingWipeClone = repo to uri
                    },
                    enabled = selectedFolderUri != null && selectedGitHubRepo != null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                ) {
                    Icon(Icons.Rounded.Sync, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Connect Folder & Clone Repo")
                }
            }
        }
    }

    pendingWipeClone?.let { (repo, uri) ->
        FolderWipeWarningDialog(
            folderName = selectedFolderName,
            repoLabel = repo.fullName,
            onConfirm = {
                pendingWipeClone = null
                onSelectFolderAndConnectGitHubRepo(repo, uri, autoSync)
            },
            onDismiss = { pendingWipeClone = null },
        )
    }
}
