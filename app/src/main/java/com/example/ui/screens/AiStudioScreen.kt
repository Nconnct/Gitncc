package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ai.GgufParser
import com.example.data.local.AiProviderEntity
import com.example.data.local.AiProviderType
import com.example.data.local.LocalModelEntity
import com.example.data.local.RepositoryEntity
import com.example.ui.AiStudioUiState
import com.example.ui.theme.MonoTextStyle
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiStudioScreen(
    aiEnabled: Boolean,
    aiState: AiStudioUiState,
    repositories: List<RepositoryEntity>,
    providers: List<AiProviderEntity>,
    localModels: List<LocalModelEntity>,
    hasAiKey: (AiProviderEntity) -> Boolean,
    onSetAiEnabled: (Boolean) -> Unit,
    onSelectRepo: (String?) -> Unit,
    onToggleLiveDiff: (Boolean) -> Unit,
    onSendPrompt: (String) -> Unit,
    onCancelStream: () -> Unit,
    onClearChat: () -> Unit,
    onSetActiveProvider: (String) -> Unit,
    onUpdateProvider: (AiProviderEntity, String, String, Int, String?) -> Unit,
    onAddCustomProvider: (String, String, String, String, Int) -> Unit,
    onDeleteCustomProvider: (String) -> Unit,
    onTestProvider: (AiProviderEntity) -> Unit,
    onImportGguf: (Uri) -> Unit,
    onDeleteLocalModel: (LocalModelEntity) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val activeProvider = providers.firstOrNull { it.isActive } ?: providers.firstOrNull()

    val ggufPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri -> uri?.let(onImportGguf) },
    )

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("AI Studio", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            text = if (aiEnabled) activeProvider?.name ?: "Ready" else "Disabled by user",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(end = 12.dp),
                    ) {
                        Text(
                            text = if (aiEnabled) "On" else "Off",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        Switch(
                            checked = aiEnabled,
                            onCheckedChange = onSetAiEnabled,
                            modifier = Modifier.testTag("ai_master_toggle"),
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
                    .widthIn(max = 760.dp),
            ) {
                if (!aiEnabled) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(48.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = stringResource(R.string.ai_disabled_title),
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = stringResource(R.string.ai_disabled_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    PrimaryTabRow(selectedTabIndex = selectedTab) {
                        Tab(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            text = { Text("Assistant") },
                            modifier = Modifier.testTag("ai_tab_assistant"),
                        )
                        Tab(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            text = { Text("Providers") },
                            modifier = Modifier.testTag("ai_tab_providers"),
                        )
                        Tab(
                            selected = selectedTab == 2,
                            onClick = { selectedTab = 2 },
                            text = { Text("Local GGUF") },
                            modifier = Modifier.testTag("ai_tab_gguf"),
                        )
                    }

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
                        label = "aiTabContent",
                        modifier = Modifier.weight(1f),
                    ) { tab ->
                        when (tab) {
                            0 -> AiAssistantTab(
                                aiState = aiState,
                                repositories = repositories,
                                activeProvider = activeProvider,
                                onSelectRepo = onSelectRepo,
                                onToggleLiveDiff = onToggleLiveDiff,
                                onSendPrompt = onSendPrompt,
                                onCancelStream = onCancelStream,
                                onClearChat = onClearChat,
                            )
                            1 -> AiProvidersTab(
                                providers = providers,
                                hasAiKey = hasAiKey,
                                onSetActive = onSetActiveProvider,
                                onUpdateProvider = onUpdateProvider,
                                onAddCustomProvider = onAddCustomProvider,
                                onDeleteCustomProvider = onDeleteCustomProvider,
                                onTestProvider = onTestProvider,
                            )
                            2 -> LocalGgufModelsTab(
                                aiState = aiState,
                                localModels = localModels,
                                onImportClick = { ggufPicker.launch(arrayOf("*/*")) },
                                onDeleteModel = onDeleteLocalModel,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AiAssistantTab(
    aiState: AiStudioUiState,
    repositories: List<RepositoryEntity>,
    activeProvider: AiProviderEntity?,
    onSelectRepo: (String?) -> Unit,
    onToggleLiveDiff: (Boolean) -> Unit,
    onSendPrompt: (String) -> Unit,
    onCancelStream: () -> Unit,
    onClearChat: () -> Unit,
) {
    var promptInput by remember { mutableStateOf("") }
    val selectedRepoId = aiState.selectedRepoId ?: repositories.firstOrNull()?.id

    Column(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(116.dp)
                        .clip(RoundedCornerShape(18.dp)),
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_ai_banner_1797446372917),
                        contentDescription = "AI Workspace Banner",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.horizontalGradient(
                                    listOf(
                                        Color(0xD90B111E),
                                        Color(0x660B111E),
                                    ),
                                ),
                            )
                            .padding(16.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        Column {
                            Text(
                                text = activeProvider?.name ?: "Offline Diff Analyzer",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                            )
                            Text(
                                text = "Free local intelligence + optional BYO API keys",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFCBD5E1),
                            )
                        }
                    }
                }
            }

            if (repositories.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(repositories, key = { it.id }) { repo ->
                                FilterChip(
                                    selected = repo.id == selectedRepoId,
                                    onClick = { onSelectRepo(repo.id) },
                                    label = { Text(repo.name) },
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "Attach live git status & diff context",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Switch(
                                checked = aiState.includeLiveDiff,
                                onCheckedChange = onToggleLiveDiff,
                            )
                        }
                    }
                }
            }

            if (aiState.messages.isEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Quick Prompts",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        listOf(
                            "Draft a Conventional Commit message for my pending changes",
                            "Summarize what changed in my current working diff",
                            "Review my pending changes for edge cases or bugs",
                        ).forEach { suggestion ->
                            OutlinedButton(
                                onClick = { onSendPrompt(suggestion) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(suggestion, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            } else {
                items(aiState.messages, key = { it.id }) { msg ->
                    Surface(
                        color = if (msg.isUser) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else if (msg.isError) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(
                                text = if (msg.isUser) "You" else msg.providerLabel.ifBlank { "Assistant" },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = msg.text.ifEmpty { "..." },
                                style = if (msg.isUser) MaterialTheme.typography.bodyMedium else MonoTextStyle,
                            )
                        }
                    }
                }
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 4.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (aiState.messages.isNotEmpty() && !aiState.isStreaming) {
                    TextButton(onClick = onClearChat) { Text("Clear") }
                }
                OutlinedTextField(
                    value = promptInput,
                    onValueChange = { promptInput = it },
                    placeholder = { Text("Ask about diffs, commits, or Git...") },
                    maxLines = 3,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("ai_prompt_input"),
                )
                if (aiState.isStreaming) {
                    IconButton(
                        onClick = onCancelStream,
                        modifier = Modifier.testTag("ai_stop_button"),
                    ) {
                        Icon(
                            Icons.Rounded.Stop,
                            contentDescription = "Stop generating",
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                } else {
                    IconButton(
                        onClick = {
                            val text = promptInput
                            promptInput = ""
                            onSendPrompt(text)
                        },
                        enabled = promptInput.isNotBlank(),
                        modifier = Modifier.testTag("ai_send_button"),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "Send prompt",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AiProvidersTab(
    providers: List<AiProviderEntity>,
    hasAiKey: (AiProviderEntity) -> Boolean,
    onSetActive: (String) -> Unit,
    onUpdateProvider: (AiProviderEntity, String, String, Int, String?) -> Unit,
    onAddCustomProvider: (String, String, String, String, Int) -> Unit,
    onDeleteCustomProvider: (String) -> Unit,
    onTestProvider: (AiProviderEntity) -> Unit,
) {
    var editingProvider by remember { mutableStateOf<AiProviderEntity?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Local & BYO API Providers",
                    style = MaterialTheme.typography.titleMedium,
                )
                OutlinedButton(onClick = { showAddDialog = true }) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Custom URL")
                }
            }
        }

        items(providers, key = { it.id }) { provider ->
            val keySaved = hasAiKey(provider)
            val isOffline = provider.providerType == AiProviderType.OFFLINE_ANALYZER.name
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (provider.isActive) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    },
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable { onSetActive(provider.id) },
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = provider.isActive,
                            onClick = { onSetActive(provider.id) },
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(provider.name, style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "${provider.modelName} • ctx ${provider.contextLimit}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (!isOffline) {
                                Text(
                                    text = if (keySaved) "API key saved in encrypted vault" else if (provider.providerType == AiProviderType.LOCAL_OPENAI_SERVER.name) provider.baseUrl else "No API key configured",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (!isOffline) {
                            IconButton(onClick = { editingProvider = provider }) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Configure ${provider.name}")
                            }
                        }
                        if (!provider.isBuiltIn) {
                            IconButton(onClick = { onDeleteCustomProvider(provider.id) }) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete provider")
                            }
                        }
                    }
                    if (!isOffline) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = { onTestProvider(provider) }) {
                                Text("Test Connection")
                            }
                        }
                    }
                }
            }
        }
    }

    editingProvider?.let { p ->
        var baseUrl by remember(p.id) { mutableStateOf(p.baseUrl) }
        var modelName by remember(p.id) { mutableStateOf(p.modelName) }
        var contextLimit by remember(p.id) { mutableStateOf(p.contextLimit.toString()) }
        var apiKey by remember(p.id) { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { editingProvider = null },
            title = { Text("Configure ${p.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("Base URL") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = modelName,
                        onValueChange = { modelName = it },
                        label = { Text("Model ID") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = contextLimit,
                        onValueChange = { contextLimit = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Context limit (tokens)") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text("API Key (leave blank to keep existing)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateProvider(
                            p,
                            baseUrl,
                            modelName,
                            contextLimit.toIntOrNull() ?: p.contextLimit,
                            apiKey.takeIf { it.isNotBlank() },
                        )
                        editingProvider = null
                    },
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingProvider = null }) { Text("Cancel") }
            },
        )
    }

    if (showAddDialog) {
        var name by remember { mutableStateOf("") }
        var baseUrl by remember { mutableStateOf("http://192.168.1.10:11434/v1") }
        var modelName by remember { mutableStateOf("qwen2.5-coder:7b") }
        var apiKey by remember { mutableStateOf("") }
        var contextLimit by remember { mutableStateOf("8192") }

        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("Add OpenAI-Compatible Endpoint") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Display Name") },
                        placeholder = { Text("Home Ollama Server") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("Endpoint Base URL") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = modelName,
                        onValueChange = { modelName = it },
                        label = { Text("Model Name") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = contextLimit,
                        onValueChange = { contextLimit = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Context Tokens") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text("Optional Bearer Token") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onAddCustomProvider(
                            name,
                            baseUrl,
                            modelName,
                            apiKey,
                            contextLimit.toIntOrNull() ?: 8192,
                        )
                        showAddDialog = false
                    },
                    enabled = baseUrl.isNotBlank(),
                ) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun LocalGgufModelsTab(
    aiState: AiStudioUiState,
    localModels: List<LocalModelEntity>,
    onImportClick: () -> Unit,
    onDeleteModel: (LocalModelEntity) -> Unit,
) {
    val mem = aiState.deviceMemory
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            shape = RoundedCornerShape(18.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Memory, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text("Device Memory & GGUF Guidance", style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    text = String.format(
                        Locale.US,
                        "Device RAM: %.1f GB total • %.1f GB currently available",
                        mem.totalRamGb,
                        mem.availableRamGb,
                    ),
                    style = MonoTextStyle,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Text(
                    text = "Import .gguf model files to inspect their binary GGUF header (architecture, quantization, context length, tensor count) and check RAM fit. Pair with a local llama.cpp server (127.0.0.1:8080) or use the built-in Offline Diff Analyzer.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onImportClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("import_gguf_button"),
                ) {
                    Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Import .gguf Model File")
                }
            }
        }

        if (localModels.isEmpty()) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text("No GGUF models imported", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Recommended for 6–8 GB Android phones: 1B–3B parameter Q4_K_M models (0.8–2.1 GB).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            localModels.forEach { model ->
                val sizeMb = (model.fileSizeBytes / (1024.0 * 1024.0))
                val guidance = GgufParser.evaluateMemoryGuidance(model.fileSizeBytes, mem)
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                if (model.isValidGguf) {
                                    Icon(
                                        Icons.Rounded.CheckCircle,
                                        contentDescription = "Valid GGUF",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                Text(model.name, style = MaterialTheme.typography.titleSmall)
                            }
                            IconButton(onClick = { onDeleteModel(model) }) {
                                Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete model")
                            }
                        }
                        Text(
                            text = String.format(
                                Locale.US,
                                "Arch: %s • Quant: %s • Ctx: %d • Tensors: %d • %.1f MB",
                                model.architecture,
                                model.quantization,
                                model.contextLength,
                                model.tensorCount,
                                sizeMb,
                            ),
                            style = MonoTextStyle,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                        Text(
                            text = guidance,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
