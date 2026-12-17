package com.example.ui.components

import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.editor.CodeSymbol
import com.example.editor.DiagnosticSeverity
import com.example.editor.LanguageRegistry
import com.example.editor.LanguageSpec
import com.example.editor.LibrarySnippet
import com.example.editor.ProblemDiagnostic
import com.example.editor.ProjectDependency
import com.example.editor.SandboxRunResult
import com.example.ui.theme.MonoTextStyle

@Composable
fun VsCodeBottomPanel(
    selectedPanelTab: Int,
    onSelectPanelTab: (Int) -> Unit,
    onClosePanel: () -> Unit,
    problems: List<ProblemDiagnostic>,
    symbols: List<CodeSymbol>,
    language: LanguageSpec,
    repoDependencies: List<ProjectDependency>,
    runResult: SandboxRunResult?,
    onJumpToLine: (Int) -> Unit,
    onInsertSnippet: (LibrarySnippet) -> Unit,
    onRunSandbox: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .height(250.dp),
    ) {
        Column {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TabRow(
                    selectedTabIndex = selectedPanelTab,
                    modifier = Modifier.weight(1f),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ) {
                    Tab(
                        selected = selectedPanelTab == 0,
                        onClick = { onSelectPanelTab(0) },
                        text = { Text("Problems (${problems.size})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                    Tab(
                        selected = selectedPanelTab == 1,
                        onClick = { onSelectPanelTab(1) },
                        text = { Text("Outline (${symbols.size})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                    Tab(
                        selected = selectedPanelTab == 2,
                        onClick = { onSelectPanelTab(2) },
                        text = { Text("Libraries", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                    Tab(
                        selected = selectedPanelTab == 3,
                        onClick = { onSelectPanelTab(3) },
                        text = { Text("Output", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
                IconButton(onClick = onClosePanel) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close bottom panel")
                }
            }

            when (selectedPanelTab) {
                0 -> ProblemsPanelContent(problems = problems, onJumpToLine = onJumpToLine)
                1 -> OutlinePanelContent(symbols = symbols, onJumpToLine = onJumpToLine)
                2 -> LibrariesPanelContent(
                    language = language,
                    repoDependencies = repoDependencies,
                    onInsertSnippet = onInsertSnippet,
                )
                3 -> OutputPanelContent(
                    language = language,
                    runResult = runResult,
                    onRunSandbox = onRunSandbox,
                )
            }
        }
    }
}

@Composable
private fun ProblemsPanelContent(
    problems: List<ProblemDiagnostic>,
    onJumpToLine: (Int) -> Unit,
) {
    if (problems.isEmpty()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("No problems detected in this file.", style = MaterialTheme.typography.titleSmall)
            Text(
                "Static linting checks brackets, quotes, JSON validity, Python colons/indentation, SQL WHERE safety, and unsafe C calls.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(problems) { diag ->
            val icon = when (diag.severity) {
                DiagnosticSeverity.ERROR -> Icons.Rounded.Error
                DiagnosticSeverity.WARNING -> Icons.Rounded.Warning
                DiagnosticSeverity.INFO -> Icons.Rounded.Info
            }
            val tint = when (diag.severity) {
                DiagnosticSeverity.ERROR -> MaterialTheme.colorScheme.error
                DiagnosticSeverity.WARNING -> MaterialTheme.colorScheme.tertiary
                DiagnosticSeverity.INFO -> MaterialTheme.colorScheme.secondary
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onJumpToLine(diag.lineNumber) },
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(diag.message, style = MaterialTheme.typography.bodySmall)
                        Text(
                            "Line ${diag.lineNumber} • ${diag.source}",
                            style = MonoTextStyle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OutlinePanelContent(
    symbols: List<CodeSymbol>,
    onJumpToLine: (Int) -> Unit,
) {
    if (symbols.isEmpty()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("No functions, classes, tables, or headings detected.", style = MaterialTheme.typography.bodySmall)
        }
        return
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(symbols) { sym ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onJumpToLine(sym.lineNumber) },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(6.dp),
                        ) {
                            Text(
                                text = sym.kind.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                        Text(sym.name, style = MonoTextStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(
                        text = "Ln ${sym.lineNumber}",
                        style = MonoTextStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun LibrariesPanelContent(
    language: LanguageSpec,
    repoDependencies: List<ProjectDependency>,
    onInsertSnippet: (LibrarySnippet) -> Unit,
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (language.snippets.isNotEmpty()) {
            item {
                Text(
                    "${language.displayName} Standard Libraries & Templates",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            items(language.snippets) { snippet ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(snippet.title, style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${snippet.library} • ${snippet.description}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(onClick = { onInsertSnippet(snippet) }) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Insert")
                        }
                    }
                }
            }
        }

        if (repoDependencies.isNotEmpty()) {
            item {
                Spacer(Modifier.height(4.dp))
                Text(
                    "Detected Project Libraries (${repoDependencies.size})",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.secondary,
                )
            }
            items(repoDependencies) { dep ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("${dep.name} (${dep.ecosystem})", style = MonoTextStyle)
                        Text(dep.versionSpec, style = MonoTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        } else if (language.snippets.isEmpty()) {
            item {
                Text(
                    "Add package.json, requirements.txt, CMakeLists.txt, Cargo.toml, or go.mod to detect project dependencies.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(8.dp),
                )
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun OutputPanelContent(
    language: LanguageSpec,
    runResult: SandboxRunResult?,
    onRunSandbox: () -> Unit,
) {
    if (runResult == null) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("Ready to run or inspect ${language.displayName}.", style = MaterialTheme.typography.bodySmall)
            FilledTonalButton(onClick = onRunSandbox) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    when (language.id) {
                        "sql" -> "Execute SQL (SQLite In-Memory)"
                        "html", "css", "javascript" -> "Run Live WebView Preview"
                        else -> "Run Static Inspector & Checks"
                    },
                )
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${runResult.title} (${runResult.durationMs}ms)",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (runResult.success) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
                TextButton(onClick = onRunSandbox) { Text("Re-run") }
            }
        }

        val html = runResult.htmlPreviewContent
        if (html != null) {
            item {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.allowFileAccess = false
                            loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                        }
                    },
                    update = { webView ->
                        webView.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(165.dp)
                        .clip(RoundedCornerShape(10.dp)),
                )
            }
        }

        items(runResult.sqlTables) { table ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        table.columns.forEach { col ->
                            Text(
                                text = col,
                                style = MonoTextStyle.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.width(110.dp),
                            )
                        }
                    }
                    table.rows.forEach { row ->
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f)),
                        ) {
                            row.forEach { cell ->
                                Text(
                                    text = cell,
                                    style = MonoTextStyle,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.width(110.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        if (runResult.logOutput.isNotBlank()) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = runResult.logOutput,
                        style = MonoTextStyle,
                        modifier = Modifier.padding(10.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun LanguageSelectorDialog(
    currentLanguage: LanguageSpec,
    onSelectLanguage: (LanguageSpec) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select Language Mode") },
        text = {
            LazyColumn(
                modifier = Modifier.height(340.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(LanguageRegistry.allLanguages, key = { it.id }) { lang ->
                    val selected = lang.id == currentLanguage.id
                    Surface(
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                onSelectLanguage(lang)
                                onDismiss()
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Rounded.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                                Column {
                                    Text(lang.displayName, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "${lang.category.label} • ${lang.extensions.joinToString(", ") { ".$it" }}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Text(lang.shortBadge, style = MonoTextStyle, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
