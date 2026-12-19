package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.MergeType
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.github.GitHubIssue
import com.example.github.GitHubPullRequest
import com.example.github.GitHubRepo
import com.example.ui.theme.MonoTextStyle

@Composable
fun EditGitHubRepoDialog(
    repo: GitHubRepo,
    onDismiss: () -> Unit,
    onSave: (
        newName: String,
        description: String,
        homepage: String,
        isPrivate: Boolean,
        defaultBranch: String,
        hasIssues: Boolean,
        hasWiki: Boolean,
        archived: Boolean,
        topics: List<String>,
    ) -> Unit,
) {
    var name by remember(repo.id) { mutableStateOf(repo.name) }
    var description by remember(repo.id) { mutableStateOf(repo.description) }
    var homepage by remember(repo.id) { mutableStateOf(repo.homepage) }
    var defaultBranch by remember(repo.id) { mutableStateOf(repo.defaultBranch.ifBlank { "main" }) }
    var topicsText by remember(repo.id) { mutableStateOf(repo.topics.joinToString(", ")) }
    var isPrivate by remember(repo.id) { mutableStateOf(repo.isPrivate) }
    var hasIssues by remember(repo.id) { mutableStateOf(repo.hasIssues) }
    var hasWiki by remember(repo.id) { mutableStateOf(repo.hasWiki) }
    var archived by remember(repo.id) { mutableStateOf(repo.archived) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Edit Repository")
                Text(
                    repo.fullName,
                    style = MonoTextStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Repository name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_repo_name_input"),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description") },
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_repo_description_input"),
                )
                OutlinedTextField(
                    value = homepage,
                    onValueChange = { homepage = it },
                    label = { Text("Homepage URL (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = defaultBranch,
                    onValueChange = { defaultBranch = it },
                    label = { Text("Default branch") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = topicsText,
                    onValueChange = { topicsText = it },
                    label = { Text("Topics (comma separated)") },
                    placeholder = { Text("android, kotlin, compose") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))

                RepoSettingToggleRow("Private repository", isPrivate) { isPrivate = it }
                RepoSettingToggleRow("Issues enabled", hasIssues) { hasIssues = it }
                RepoSettingToggleRow("Wiki enabled", hasWiki) { hasWiki = it }
                RepoSettingToggleRow("Archive (read-only)", archived) { archived = it }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val topics = topicsText.split(',')
                        .map { it.trim().lowercase().replace(' ', '-') }
                        .filter { it.isNotBlank() }
                        .distinct()
                    onSave(
                        name.trim(),
                        description.trim(),
                        homepage.trim(),
                        isPrivate,
                        defaultBranch.trim().ifBlank { repo.defaultBranch },
                        hasIssues,
                        hasWiki,
                        archived,
                        topics,
                    )
                },
                enabled = name.isNotBlank(),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("edit_repo_save_button"),
            ) {
                Text("Save Changes")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
                Text("Cancel")
            }
        },
    )
}

@Composable
private fun RepoSettingToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
fun DeleteGitHubRepoDialog(
    repo: GitHubRepo,
    hasDeleteScope: Boolean,
    onDismiss: () -> Unit,
    onConfirmDelete: () -> Unit,
) {
    var confirmInput by remember(repo.id) { mutableStateOf("") }
    val matches = confirmInput.trim() == repo.name

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                Icons.Rounded.DeleteForever,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = { Text("Delete Repository?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "This permanently deletes ${repo.fullName}, including all code, branches, issues, and Actions runs on GitHub. This cannot be undone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!hasDeleteScope) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                "Your sign-in token may lack 'delete_repo'. If GitHub returns HTTP 403, sign out and sign in again.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }
                Text(
                    "Type ${repo.name} to confirm:",
                    style = MaterialTheme.typography.labelMedium,
                )
                OutlinedTextField(
                    value = confirmInput,
                    onValueChange = { confirmInput = it },
                    placeholder = { Text(repo.name) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("delete_repo_confirm_input"),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmDelete,
                enabled = matches,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("delete_repo_confirm_button"),
            ) {
                Text("Delete Forever")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.height(48.dp)) {
                Text("Cancel")
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitHubIssuesPrSheet(
    repo: GitHubRepo,
    issues: List<GitHubIssue>,
    pullRequests: List<GitHubPullRequest>,
    isLoading: Boolean,
    isCreatingIssue: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onCreateIssue: (title: String, body: String) -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTab by remember { mutableIntStateOf(0) }
    var showNewIssueForm by remember { mutableStateOf(false) }
    var issueTitle by remember { mutableStateOf("") }
    var issueBody by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        repo.name,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "Issues & Pull Requests",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (selectedTab == 0) {
                    TextButton(
                        onClick = { showNewIssueForm = !showNewIssueForm },
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("toggle_new_issue_button"),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (showNewIssueForm) "Hide" else "New Issue")
                    }
                }
            }

            PrimaryTabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("Issues (${issues.size})", maxLines = 1) },
                    icon = { Icon(Icons.Rounded.BugReport, contentDescription = null, modifier = Modifier.size(18.dp)) },
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("PRs (${pullRequests.size})", maxLines = 1) },
                    icon = { Icon(Icons.Rounded.MergeType, contentDescription = null, modifier = Modifier.size(18.dp)) },
                )
            }

            if (showNewIssueForm && selectedTab == 0) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = issueTitle,
                            onValueChange = { issueTitle = it },
                            label = { Text("Issue title") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("new_issue_title_input"),
                        )
                        OutlinedTextField(
                            value = issueBody,
                            onValueChange = { issueBody = it },
                            label = { Text("Details (optional)") },
                            minLines = 2,
                            maxLines = 4,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = {
                                onCreateIssue(issueTitle.trim(), issueBody.trim())
                                issueTitle = ""
                                issueBody = ""
                                showNewIssueForm = false
                            },
                            enabled = issueTitle.isNotBlank() && !isCreatingIssue,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("submit_new_issue_button"),
                        ) {
                            Text(if (isCreatingIssue) "Creating..." else "Create Issue")
                        }
                    }
                }
            }

            error?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(10.dp),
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

            if (isLoading) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Loading from GitHub...", style = MaterialTheme.typography.bodyMedium)
                }
            } else if (selectedTab == 0) {
                if (issues.isEmpty()) {
                    Text(
                        "No open issues in this repository.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 18.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(issues, key = { it.id }) { issue ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "#${issue.number} ${issue.title}",
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            "by @${issue.authorLogin} • ${issue.commentsCount} comments",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    IconButton(onClick = { onOpenUrl(issue.htmlUrl) }) {
                                        Icon(
                                            Icons.AutoMirrored.Rounded.OpenInNew,
                                            contentDescription = "Open issue on GitHub",
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                if (pullRequests.isEmpty()) {
                    Text(
                        "No open pull requests in this repository.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 18.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(pullRequests, key = { it.id }) { pr ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "#${pr.number} ${if (pr.draft) "[Draft] " else ""}${pr.title}",
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            "${pr.headBranch} → ${pr.baseBranch} • @${pr.authorLogin}",
                                            style = MonoTextStyle,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    IconButton(onClick = { onOpenUrl(pr.htmlUrl) }) {
                                        Icon(
                                            Icons.AutoMirrored.Rounded.OpenInNew,
                                            contentDescription = "Open pull request on GitHub",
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
}
