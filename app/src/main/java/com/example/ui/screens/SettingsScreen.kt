package com.example.ui.screens

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.SshKeyEntity
import com.example.data.local.ThemeMode
import com.example.data.local.UserSettings
import com.example.ui.theme.MonoTextStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: UserSettings,
    sshKeys: List<SshKeyEntity>,
    onUpdateAuthor: (String, String) -> Unit,
    onSetSyncNotifications: (Boolean) -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onUpdateOAuthClients: (String, String, String, String) -> Unit,
    onGenerateSshKey: (String) -> Unit,
    onDeleteSshKey: (SshKeyEntity) -> Unit,
    onExportBackup: (Uri) -> Unit,
    onImportBackup: (Uri) -> Unit,
    onNotifyCopied: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var authorName by remember(settings.authorName) { mutableStateOf(settings.authorName) }
    var authorEmail by remember(settings.authorEmail) { mutableStateOf(settings.authorEmail) }
    var sshLabel by remember { mutableStateOf("android-device") }

    var githubId by remember(settings.githubOAuthClientId) { mutableStateOf(settings.githubOAuthClientId) }
    var gitlabId by remember(settings.gitlabOAuthClientId) { mutableStateOf(settings.gitlabOAuthClientId) }
    var giteaId by remember(settings.giteaOAuthClientId) { mutableStateOf(settings.giteaOAuthClientId) }
    var giteaUrl by remember(settings.giteaInstanceUrl) { mutableStateOf(settings.giteaInstanceUrl) }

    val clipboard = LocalClipboardManager.current

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted ->
            onSetSyncNotifications(granted)
        },
    )

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
        onResult = { uri -> uri?.let(onExportBackup) },
    )

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri -> uri?.let(onImportBackup) },
    )

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Settings", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            "Identity, credentials, sync & backup",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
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
                    .widthIn(max = 680.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Git Identity
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Person, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Git Author Identity", style = MaterialTheme.typography.titleMedium)
                        }
                        OutlinedTextField(
                            value = authorName,
                            onValueChange = { authorName = it },
                            label = { Text("Author Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("author_name_input"),
                        )
                        OutlinedTextField(
                            value = authorEmail,
                            onValueChange = { authorEmail = it },
                            label = { Text("Author Email") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("author_email_input"),
                        )
                        Button(
                            onClick = { onUpdateAuthor(authorName, authorEmail) },
                            modifier = Modifier.fillMaxWidth().testTag("save_author_button"),
                        ) {
                            Text("Save Author Identity")
                        }
                    }
                }

                // Sync & Notifications
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Notifications, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                            Text("Background Sync & Quick Tile", style = MaterialTheme.typography.titleMedium)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Sync notifications", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Scheduled WorkManager & Quick Settings Tile sync run without Accessibility permissions.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = settings.syncNotificationsEnabled,
                                onCheckedChange = { wantEnable ->
                                    if (wantEnable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        onSetSyncNotifications(wantEnable)
                                    }
                                },
                            )
                        }
                    }
                }

                // SSH Key Vault
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("SSH Keypair Vault", style = MaterialTheme.typography.titleMedium)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = sshLabel,
                                onValueChange = { sshLabel = it },
                                label = { Text("Key label") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            Button(
                                onClick = { onGenerateSshKey(sshLabel) },
                                modifier = Modifier.testTag("generate_ssh_button"),
                            ) {
                                Text("Generate")
                            }
                        }
                        sshKeys.forEach { key ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${key.label} (${key.algorithm})", style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            text = key.publicKey,
                                            style = MonoTextStyle,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(key.publicKey))
                                            onNotifyCopied("Copied public SSH key")
                                        },
                                    ) {
                                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy public key")
                                    }
                                    IconButton(onClick = { onDeleteSshKey(key) }) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete SSH key")
                                    }
                                }
                            }
                        }
                    }
                }

                // OAuth PKCE Configuration
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("OAuth PKCE Callback (gitnconnect://auth)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Register your own OAuth Client IDs with callback URI gitnconnect://auth. No private secrets are embedded in the APK.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = githubId,
                            onValueChange = { githubId = it },
                            label = { Text("GitHub OAuth Client ID") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = gitlabId,
                            onValueChange = { gitlabId = it },
                            label = { Text("GitLab OAuth Client ID") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = giteaUrl,
                                onValueChange = { giteaUrl = it },
                                label = { Text("Gitea URL") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = giteaId,
                                onValueChange = { giteaId = it },
                                label = { Text("Gitea Client ID") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        FilledTonalButton(
                            onClick = { onUpdateOAuthClients(githubId, gitlabId, giteaId, giteaUrl) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Save OAuth Config")
                        }
                    }
                }

                // Backup & Restore
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Backup & Restore (Unlimited Repos)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Export or restore all repository containers and AI endpoints without limits or feature locks.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { exportLauncher.launch("gitnconnect-backup.json") },
                                modifier = Modifier.weight(1f).testTag("export_backup_button"),
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Export JSON")
                            }
                            OutlinedButton(
                                onClick = { importLauncher.launch(arrayOf("application/json", "*/*")) },
                                modifier = Modifier.weight(1f).testTag("import_backup_button"),
                            ) {
                                Icon(Icons.Rounded.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Import JSON")
                            }
                        }
                    }
                }

                // Appearance
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Appearance", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ThemeMode.entries.forEach { mode ->
                                if (settings.themeMode == mode) {
                                    FilledTonalButton(
                                        onClick = { onSetThemeMode(mode) },
                                        modifier = Modifier.weight(1f),
                                    ) { Text(mode.name.lowercase().replaceFirstChar { it.uppercase() }) }
                                } else {
                                    OutlinedButton(
                                        onClick = { onSetThemeMode(mode) },
                                        modifier = Modifier.weight(1f),
                                    ) { Text(mode.name.lowercase().replaceFirstChar { it.uppercase() }) }
                                }
                            }
                        }
                    }
                }

                // Free & GNU GPL-3.0 Notice
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("Free, Ad-Free & GNU GPL-3.0", style = MaterialTheme.typography.titleSmall)
                        }
                        Text(
                            text = stringResource(R.string.gpl_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
