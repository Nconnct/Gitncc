package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.FormatIndentDecrease
import androidx.compose.material.icons.automirrored.rounded.FormatIndentIncrease
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.WrapText
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LibraryBooks
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.editor.CodeAnalyzer
import com.example.editor.ProblemDiagnostic
import com.example.editor.CodeFormatter
import com.example.editor.CodeSymbol
import com.example.editor.CodeSyntaxVisualTransformation
import com.example.editor.CompletionItem
import com.example.editor.LanguageRegistry
import com.example.editor.LanguageSpec
import com.example.editor.ProjectDependency
import com.example.editor.SandboxRunResult
import com.example.editor.SandboxRunner
import com.example.ui.OpenEditorTab
import com.example.ui.theme.MonoTextStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun VsCodeEditorWorkbench(
    activePath: String,
    activeContent: String,
    isDirty: Boolean,
    openTabs: List<OpenEditorTab>,
    repoDependencies: List<ProjectDependency>,
    languageOverrideId: String?,
    onSelectTab: (String) -> Unit,
    onCloseTab: (String) -> Unit,
    onUpdateContent: (String) -> Unit,
    onSave: () -> Unit,
    onCloseWorkspaceEditor: () -> Unit,
    onChangeLanguage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler { onCloseWorkspaceEditor() }

    val scope = rememberCoroutineScope()
    val darkTheme = isSystemInDarkTheme()

    var fieldValue by remember(activePath) {
        mutableStateOf(TextFieldValue(activeContent, TextRange(0)))
    }
    LaunchedEffect(activePath, activeContent) {
        if (fieldValue.text != activeContent) {
            fieldValue = fieldValue.copy(text = activeContent)
        }
    }

    val undoStack = remember(activePath) { mutableStateListOf<TextFieldValue>() }
    val redoStack = remember(activePath) { mutableStateListOf<TextFieldValue>() }

    fun commitEdit(next: TextFieldValue) {
        if (next.text != fieldValue.text) {
            undoStack.add(fieldValue)
            if (undoStack.size > 60) undoStack.removeAt(0)
            redoStack.clear()
            onUpdateContent(next.text)
        }
        fieldValue = next
    }

    val detectedLang = remember(activePath, fieldValue.text, languageOverrideId) {
        if (languageOverrideId != null) {
            LanguageRegistry.findById(languageOverrideId)
        } else {
            LanguageRegistry.detectLanguage(activePath, fieldValue.text)
        }
    }

    var showFindBar by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var currentMatchIdx by remember { mutableIntStateOf(0) }

    var wordWrap by remember { mutableStateOf(true) }
    var showBottomPanel by remember { mutableStateOf(false) }
    var bottomPanelTab by remember { mutableIntStateOf(0) }
    var showLanguageDialog by remember { mutableStateOf(false) }
    var runResult by remember(activePath) { mutableStateOf<SandboxRunResult?>(null) }

    var problems by remember(activePath) { mutableStateOf<List<ProblemDiagnostic>>(emptyList()) }
    var symbols by remember(activePath) { mutableStateOf<List<CodeSymbol>>(emptyList()) }
    var completions by remember(activePath) { mutableStateOf<List<CompletionItem>>(emptyList()) }

    LaunchedEffect(fieldValue.text, detectedLang.id) {
        delay(160)
        val snapshotText = fieldValue.text
        val lang = detectedLang
        val (diagList, symList) = withContext(Dispatchers.Default) {
            CodeAnalyzer.analyzeDiagnostics(snapshotText, lang) to
                CodeAnalyzer.extractSymbols(snapshotText, lang)
        }
        problems = diagList
        symbols = symList
    }

    LaunchedEffect(fieldValue.text, fieldValue.selection, detectedLang.id) {
        delay(50)
        val snapshotText = fieldValue.text
        val cursor = fieldValue.selection.start
        val lang = detectedLang
        completions = withContext(Dispatchers.Default) {
            CodeAnalyzer.suggestCompletions(snapshotText, cursor, lang)
        }
    }

    val lineCount by remember(fieldValue.text) {
        derivedStateOf { fieldValue.text.count { it == '\n' } + 1 }
    }
    val cursorLineCol by remember(fieldValue.text, fieldValue.selection) {
        derivedStateOf {
            val pos = fieldValue.selection.start.coerceIn(0, fieldValue.text.length)
            val prefix = fieldValue.text.substring(0, pos)
            val line = prefix.count { it == '\n' } + 1
            val col = pos - prefix.lastIndexOf('\n')
            line to col
        }
    }

    val matchOffsets by remember(fieldValue.text, findQuery) {
        derivedStateOf {
            if (findQuery.isEmpty()) emptyList()
            else buildList {
                var idx = fieldValue.text.indexOf(findQuery, ignoreCase = true)
                while (idx >= 0) {
                    add(idx)
                    idx = fieldValue.text.indexOf(findQuery, idx + findQuery.length, ignoreCase = true)
                }
            }
        }
    }

    val editorVerticalScroll = rememberScrollState()
    val editorHorizontalScroll = rememberScrollState()
    val syntaxTransformation = remember(detectedLang.id, darkTheme) {
        CodeSyntaxVisualTransformation(detectedLang, darkTheme)
    }

    fun jumpToLine(targetLine: Int) {
        val lines = fieldValue.text.lines()
        val safeLine = targetLine.coerceIn(1, lines.size)
        var offset = 0
        for (i in 0 until safeLine - 1) {
            offset += lines[i].length + 1
        }
        fieldValue = fieldValue.copy(selection = TextRange(offset.coerceIn(0, fieldValue.text.length)))
    }

    fun runSandbox() {
        showBottomPanel = true
        bottomPanelTab = 3
        scope.launch {
            runResult = SandboxRunner.runFile(
                code = fieldValue.text,
                language = detectedLang,
                fileName = activePath.substringAfterLast('/'),
            )
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // 1. Multi-tab top bar + Save
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = onCloseWorkspaceEditor,
                modifier = Modifier.testTag("close_editor_button"),
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to files")
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                openTabs.forEach { tab ->
                    val isSelected = tab.path == activePath
                    val tabLang = LanguageRegistry.detectLanguage(tab.path, tab.content)
                    Surface(
                        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onSelectTab(tab.path) },
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        ) {
                            Text(
                                text = tabLang.shortBadge,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = tab.path.substringAfterLast('/') + if (tab.isDirty) " •" else "",
                                style = MonoTextStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            IconButton(
                                onClick = { onCloseTab(tab.path) },
                            ) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = "Close ${tab.path}",
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }

            Button(
                onClick = onSave,
                enabled = isDirty,
                modifier = Modifier
                    .padding(start = 6.dp)
                    .testTag("save_file_button"),
            ) {
                Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Save")
            }
        }

        // 2. VS Code Action Toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = {
                    if (undoStack.isNotEmpty()) {
                        val prev = undoStack.removeAt(undoStack.lastIndex)
                        redoStack.add(fieldValue)
                        fieldValue = prev
                        onUpdateContent(prev.text)
                    }
                },
                enabled = undoStack.isNotEmpty(),
            ) {
                Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "Undo")
            }
            IconButton(
                onClick = {
                    if (redoStack.isNotEmpty()) {
                        val next = redoStack.removeAt(redoStack.lastIndex)
                        undoStack.add(fieldValue)
                        fieldValue = next
                        onUpdateContent(next.text)
                    }
                },
                enabled = redoStack.isNotEmpty(),
            ) {
                Icon(Icons.AutoMirrored.Rounded.Redo, contentDescription = "Redo")
            }
            IconButton(onClick = { showFindBar = !showFindBar }) {
                Icon(Icons.Rounded.Search, contentDescription = "Find & Replace")
            }
            IconButton(
                onClick = {
                    val formatted = CodeFormatter.formatCode(fieldValue.text, detectedLang)
                    commitEdit(fieldValue.copy(text = formatted, selection = TextRange(0)))
                },
                modifier = Modifier.testTag("format_code_button"),
            ) {
                Icon(Icons.Rounded.AutoFixHigh, contentDescription = "Format code")
            }
            IconButton(
                onClick = {
                    val (updated, pos) = CodeFormatter.toggleLineComment(
                        fieldValue.text,
                        fieldValue.selection.start,
                        detectedLang,
                    )
                    commitEdit(TextFieldValue(updated, TextRange(pos)))
                },
            ) {
                Icon(Icons.Rounded.Code, contentDescription = "Toggle line comment")
            }
            IconButton(onClick = { wordWrap = !wordWrap }) {
                Icon(
                    Icons.AutoMirrored.Rounded.WrapText,
                    contentDescription = "Toggle word wrap",
                    tint = if (wordWrap) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(
                onClick = {
                    showBottomPanel = true
                    bottomPanelTab = 2
                },
                modifier = Modifier.testTag("libraries_button"),
            ) {
                Icon(Icons.Rounded.LibraryBooks, contentDescription = "Libraries & Snippets")
            }
            IconButton(
                onClick = ::runSandbox,
                modifier = Modifier.testTag("run_sandbox_button"),
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = "Run / Preview", tint = MaterialTheme.colorScheme.primary)
            }
        }

        // 3. Find & Replace Bar
        AnimatedVisibility(
            visible = showFindBar,
            enter = expandVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
            exit = shrinkVertically(spring(stiffness = Spring.StiffnessMedium)) + fadeOut(),
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = findQuery,
                            onValueChange = {
                                findQuery = it
                                currentMatchIdx = 0
                            },
                            placeholder = { Text("Find in file") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (matchOffsets.isEmpty()) "0" else "${(currentMatchIdx % matchOffsets.size) + 1}/${matchOffsets.size}",
                            style = MonoTextStyle,
                        )
                        IconButton(
                            onClick = {
                                if (matchOffsets.isNotEmpty()) {
                                    currentMatchIdx = (currentMatchIdx - 1 + matchOffsets.size) % matchOffsets.size
                                    val pos = matchOffsets[currentMatchIdx]
                                    fieldValue = fieldValue.copy(selection = TextRange(pos, pos + findQuery.length))
                                }
                            },
                        ) { Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = "Previous match") }
                        IconButton(
                            onClick = {
                                if (matchOffsets.isNotEmpty()) {
                                    currentMatchIdx = (currentMatchIdx + 1) % matchOffsets.size
                                    val pos = matchOffsets[currentMatchIdx]
                                    fieldValue = fieldValue.copy(selection = TextRange(pos, pos + findQuery.length))
                                }
                            },
                        ) { Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Next match") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = replaceQuery,
                            onValueChange = { replaceQuery = it },
                            placeholder = { Text("Replace with") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = {
                                if (matchOffsets.isNotEmpty()) {
                                    val pos = matchOffsets[currentMatchIdx % matchOffsets.size]
                                    val updated = fieldValue.text.replaceRange(pos, pos + findQuery.length, replaceQuery)
                                    commitEdit(TextFieldValue(updated, TextRange(pos + replaceQuery.length)))
                                }
                            },
                            enabled = matchOffsets.isNotEmpty(),
                        ) { Text("Replace") }
                        TextButton(
                            onClick = {
                                if (findQuery.isNotEmpty()) {
                                    val updated = fieldValue.text.replace(findQuery, replaceQuery, ignoreCase = true)
                                    commitEdit(TextFieldValue(updated, TextRange(0)))
                                }
                            },
                            enabled = matchOffsets.isNotEmpty(),
                        ) { Text("All") }
                    }
                }
            }
        }

        // 4. Live IntelliSense Autocomplete Strip
        AnimatedVisibility(visible = completions.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                completions.forEach { item ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                val pos = fieldValue.selection.start.coerceIn(0, fieldValue.text.length)
                                var wordStart = pos
                                while (wordStart > 0 && (fieldValue.text[wordStart - 1].isLetterOrDigit() || fieldValue.text[wordStart - 1] == '_')) {
                                    wordStart--
                                }
                                val updated = fieldValue.text.replaceRange(wordStart, pos, item.insertText)
                                commitEdit(TextFieldValue(updated, TextRange(wordStart + item.insertText.length)))
                            },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(item.kind, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            Text(item.label, style = MonoTextStyle)
                        }
                    }
                }
            }
        }

        // 5. Line Number Gutter + Syntax-Highlighted Code Canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(MaterialTheme.colorScheme.surface),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(editorVerticalScroll)
                    .padding(vertical = 8.dp),
            ) {
                // Gutter
                val gutterText = remember(lineCount) {
                    (1..lineCount).joinToString("\n")
                }
                Text(
                    text = gutterText,
                    style = MonoTextStyle.copy(
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                    ),
                    modifier = Modifier
                        .padding(start = 10.dp, end = 8.dp),
                )

                val textModifier = if (wordWrap) {
                    Modifier
                        .weight(1f)
                        .padding(end = 12.dp)
                } else {
                    Modifier
                        .weight(1f)
                        .horizontalScroll(editorHorizontalScroll)
                        .padding(end = 24.dp)
                }

                BasicTextField(
                    value = fieldValue,
                    onValueChange = ::commitEdit,
                    textStyle = MonoTextStyle.copy(
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    visualTransformation = syntaxTransformation,
                    modifier = textModifier.testTag("code_editor_input"),
                )
            }
        }

        // 6. Quick Accessory Keys Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            IconButton(
                onClick = {
                    val (updated, pos) = CodeFormatter.indentCurrentLine(
                        fieldValue.text,
                        fieldValue.selection.start,
                        detectedLang.indentSize,
                    )
                    commitEdit(TextFieldValue(updated, TextRange(pos)))
                },
            ) { Icon(Icons.AutoMirrored.Rounded.FormatIndentIncrease, contentDescription = "Indent") }

            IconButton(
                onClick = {
                    val (updated, pos) = CodeFormatter.unindentCurrentLine(
                        fieldValue.text,
                        fieldValue.selection.start,
                        detectedLang.indentSize,
                    )
                    commitEdit(TextFieldValue(updated, TextRange(pos)))
                },
            ) { Icon(Icons.AutoMirrored.Rounded.FormatIndentDecrease, contentDescription = "Unindent") }

            IconButton(
                onClick = {
                    val (updated, pos) = CodeFormatter.duplicateCurrentLine(fieldValue.text, fieldValue.selection.start)
                    commitEdit(TextFieldValue(updated, TextRange(pos)))
                },
            ) { Icon(Icons.Rounded.ContentCopy, contentDescription = "Duplicate line") }

            listOf("{}" to 1, "()" to 1, "[]" to 1, "<>" to 1, ";" to 1, ":" to 1, "->" to 2, "=>" to 2, "\"\"" to 1).forEach { (sym, cursorDelta) ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            val pos = fieldValue.selection.start.coerceIn(0, fieldValue.text.length)
                            val updated = fieldValue.text.replaceRange(pos, fieldValue.selection.end, sym)
                            commitEdit(TextFieldValue(updated, TextRange(pos + cursorDelta)))
                        },
                ) {
                    Text(
                        text = sym,
                        style = MonoTextStyle,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }
        }

        // 7. Collapsible Bottom Panel (Problems / Outline / Libraries / Output)
        AnimatedVisibility(
            visible = showBottomPanel,
            enter = expandVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
            exit = shrinkVertically(spring(stiffness = Spring.StiffnessMedium)) + fadeOut(),
        ) {
            VsCodeBottomPanel(
                selectedPanelTab = bottomPanelTab,
                onSelectPanelTab = { bottomPanelTab = it },
                onClosePanel = { showBottomPanel = false },
                problems = problems,
                symbols = symbols,
                language = detectedLang,
                repoDependencies = repoDependencies,
                runResult = runResult,
                onJumpToLine = ::jumpToLine,
                onInsertSnippet = { snippet ->
                    val pos = fieldValue.selection.start.coerceIn(0, fieldValue.text.length)
                    val updated = fieldValue.text.replaceRange(pos, fieldValue.selection.end, snippet.code)
                    commitEdit(TextFieldValue(updated, TextRange(pos + snippet.code.length)))
                    showBottomPanel = false
                },
                onRunSandbox = ::runSandbox,
            )
        }

        // 8. VS Code Status Bar
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Ln ${cursorLineCol.first}, Col ${cursorLineCol.second}",
                        style = MonoTextStyle,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                showBottomPanel = true
                                bottomPanelTab = 0
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Icon(
                            Icons.Rounded.ErrorOutline,
                            contentDescription = "Toggle problems panel",
                            modifier = Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Text(
                            text = "${problems.size}",
                            style = MonoTextStyle,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Spaces: ${detectedLang.indentSize}",
                        style = MonoTextStyle,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { showLanguageDialog = true }
                            .testTag("language_mode_badge"),
                    ) {
                        Text(
                            text = detectedLang.displayName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }

    if (showLanguageDialog) {
        LanguageSelectorDialog(
            currentLanguage = detectedLang,
            onSelectLanguage = { lang -> onChangeLanguage(lang.id) },
            onDismiss = { showLanguageDialog = false },
        )
    }
}
