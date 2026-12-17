package com.example.editor

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

data class SyntaxPalette(
    val keyword: Color,
    val type: Color,
    val builtin: Color,
    val stringLiteral: Color,
    val number: Color,
    val comment: Color,
    val directive: Color,
    val operatorOrPunctuation: Color,
) {
    companion object {
        val DarkPlus = SyntaxPalette(
            keyword = Color(0xFFC586C0),
            type = Color(0xFF4EC9B0),
            builtin = Color(0xFFDCDCAA),
            stringLiteral = Color(0xFFCE9178),
            number = Color(0xFFB5CEA8),
            comment = Color(0xFF6A9955),
            directive = Color(0xFF9CDCFE),
            operatorOrPunctuation = Color(0xFF808CA3),
        )

        val LightPlus = SyntaxPalette(
            keyword = Color(0xFFAF00DB),
            type = Color(0xFF267F99),
            builtin = Color(0xFF795E26),
            stringLiteral = Color(0xFFA31515),
            number = Color(0xFF098658),
            comment = Color(0xFF008000),
            directive = Color(0xFF0070C1),
            operatorOrPunctuation = Color(0xFF525A6A),
        )
    }
}

class CodeSyntaxVisualTransformation(
    private val language: LanguageSpec,
    private val darkTheme: Boolean,
) : VisualTransformation {
    private var lastInput: String? = null
    private var lastOutput: TransformedText? = null

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val cached = lastOutput
        if (raw == lastInput && cached != null) {
            return cached
        }
        val highlighted = if (raw.length <= 120_000) {
            CodeHighlightEngine.highlight(raw, language, darkTheme)
        } else {
            AnnotatedString(raw)
        }
        return TransformedText(highlighted, OffsetMapping.Identity).also {
            lastInput = raw
            lastOutput = it
        }
    }
}

object CodeHighlightEngine {

    fun highlight(code: String, language: LanguageSpec, darkTheme: Boolean): AnnotatedString {
        if (code.isEmpty()) return AnnotatedString("")
        val palette = if (darkTheme) SyntaxPalette.DarkPlus else SyntaxPalette.LightPlus
        val builder = AnnotatedString.Builder(code)

        if (language.id == "markdown") {
            highlightMarkdown(code, builder, palette)
            return builder.toAnnotatedString()
        }

        val len = code.length
        var i = 0
        val singleComment = language.lineComment
        val blockStart = language.blockCommentStart
        val blockEnd = language.blockCommentEnd

        while (i < len) {
            val ch = code[i]

            // 1. Block comments (/* ... */, <!-- ... -->, """ ... """)
            if (blockStart != null && blockEnd != null && code.startsWith(blockStart, i)) {
                val endIdx = code.indexOf(blockEnd, i + blockStart.length)
                val end = if (endIdx >= 0) endIdx + blockEnd.length else len
                builder.addStyle(
                    SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic),
                    i,
                    end,
                )
                i = end
                continue
            }

            // 2. Single-line comments (//, #, --)
            val isHashDirective = singleComment == "#" && language.id in setOf("c", "cpp")
            if (!isHashDirective && singleComment.isNotEmpty() && code.startsWith(singleComment, i)) {
                val lineEnd = code.indexOf('\n', i).let { if (it < 0) len else it }
                builder.addStyle(
                    SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic),
                    i,
                    lineEnd,
                )
                i = lineEnd
                continue
            }

            // 3. C / C++ preprocessor directives (#include, #define) & Python/TS/Kotlin @annotations
            if ((ch == '#' && language.id in setOf("c", "cpp")) ||
                (ch == '@' && language.id in setOf("python", "kotlin", "java", "typescript", "css"))
            ) {
                val lineEnd = code.indexOf('\n', i).let { if (it < 0) len else it }
                val tokenEnd = if (ch == '#') lineEnd else {
                    var j = i + 1
                    while (j < len && (code[j].isLetterOrDigit() || code[j] == '_')) j++
                    j
                }
                builder.addStyle(SpanStyle(color = palette.directive), i, tokenEnd)
                i = tokenEnd
                continue
            }

            // 4. String literals ('...', "...", `...`)
            if (ch == '"' || ch == '\'' || (ch == '`' && language.id in setOf("javascript", "typescript", "go", "sql"))) {
                var j = i + 1
                while (j < len) {
                    if (code[j] == '\\' && j + 1 < len) {
                        j += 2
                        continue
                    }
                    if (code[j] == ch) {
                        j++
                        break
                    }
                    if (code[j] == '\n' && ch != '`') break
                    j++
                }
                builder.addStyle(SpanStyle(color = palette.stringLiteral), i, j)
                i = j
                continue
            }

            // 5. HTML/XML tags
            if (ch == '<' && language.id in setOf("html", "xml", "typescript", "javascript")) {
                var j = i + 1
                if (j < len && (code[j].isLetter() || code[j] == '/')) {
                    if (code[j] == '/') j++
                    val nameStart = j
                    while (j < len && (code[j].isLetterOrDigit() || code[j] == '-' || code[j] == ':')) j++
                    if (j > nameStart) {
                        builder.addStyle(SpanStyle(color = palette.type, fontWeight = FontWeight.Medium), nameStart, j)
                        i = j
                        continue
                    }
                }
            }

            // 6. Numbers
            if (ch.isDigit() && (i == 0 || !code[i - 1].isLetterOrDigit() && code[i - 1] != '_')) {
                var j = i + 1
                while (j < len && (code[j].isLetterOrDigit() || code[j] == '.' || code[j] == '_')) j++
                builder.addStyle(SpanStyle(color = palette.number), i, j)
                i = j
                continue
            }

            // 7. Identifiers -> Keywords / Types / Builtins
            if (ch.isLetter() || ch == '_') {
                var j = i + 1
                while (j < len && (code[j].isLetterOrDigit() || code[j] == '_' || code[j] == '!')) j++
                val word = code.substring(i, j)
                when {
                    word in language.keywords || (language.id == "sql" && word.uppercase() in language.keywords) -> {
                        builder.addStyle(
                            SpanStyle(color = palette.keyword, fontWeight = FontWeight.SemiBold),
                            i,
                            j,
                        )
                    }
                    word in language.types -> {
                        builder.addStyle(SpanStyle(color = palette.type), i, j)
                    }
                    word in language.builtins -> {
                        builder.addStyle(SpanStyle(color = palette.builtin), i, j)
                    }
                }
                i = j
                continue
            }

            // 8. Brackets & delimiters
            if (ch in "{}()[]") {
                builder.addStyle(SpanStyle(color = palette.operatorOrPunctuation, fontWeight = FontWeight.Bold), i, i + 1)
            }
            i++
        }
        return builder.toAnnotatedString()
    }

    private fun highlightMarkdown(code: String, builder: AnnotatedString.Builder, palette: SyntaxPalette) {
        var offset = 0
        code.split('\n').forEach { line ->
            val end = offset + line.length
            val trimmed = line.trimStart()
            when {
                trimmed.startsWith("#") -> {
                    builder.addStyle(SpanStyle(color = palette.keyword, fontWeight = FontWeight.Bold), offset, end)
                }
                trimmed.startsWith("```") -> {
                    builder.addStyle(SpanStyle(color = palette.type), offset, end)
                }
                trimmed.startsWith(">") -> {
                    builder.addStyle(SpanStyle(color = palette.comment, fontStyle = FontStyle.Italic), offset, end)
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    builder.addStyle(SpanStyle(color = palette.directive), offset, (offset + 2).coerceAtMost(end))
                }
            }
            offset = end + 1
        }
    }
}

object CodeAnalyzer {

    fun extractSymbols(code: String, language: LanguageSpec): List<CodeSymbol> {
        val symbols = mutableListOf<CodeSymbol>()
        val lines = code.lines()

        lines.forEachIndexed { idx, raw ->
            val lineNum = idx + 1
            val line = raw.trim()
            if (line.isEmpty()) return@forEachIndexed

            when (language.id) {
                "c", "cpp" -> {
                    val classMatch = Regex("""^(class|struct|enum|namespace)\s+([A-Za-z_]\w*)""").find(line)
                    if (classMatch != null) {
                        symbols += CodeSymbol(classMatch.groupValues[2], classMatch.groupValues[1], lineNum)
                    } else if (!line.startsWith("if") && !line.startsWith("for") && !line.startsWith("while") && !line.startsWith("switch")) {
                        val fnMatch = Regex("""^[A-Za-z_][\w:<>*&\s]+\s+([A-Za-z_]\w*)\s*\([^;]*\)\s*(const\s*)?(noexcept\s*)?\{?$""").find(line)
                        if (fnMatch != null) {
                            symbols += CodeSymbol(fnMatch.groupValues[1], "fn", lineNum)
                        }
                    }
                }
                "python" -> {
                    val pyMatch = Regex("""^(async\s+)?(def|class)\s+([A-Za-z_]\w*)""").find(line)
                    if (pyMatch != null) {
                        val kind = if (pyMatch.groupValues[2] == "class") "class" else "fn"
                        symbols += CodeSymbol(pyMatch.groupValues[3], kind, lineNum)
                    }
                }
                "sql" -> {
                    val sqlMatch = Regex("""^CREATE\s+(?:OR\s+REPLACE\s+)?(?:TEMPORARY\s+)?(TABLE|VIEW|INDEX|TRIGGER)\s+(?:IF\s+NOT\s+EXISTS\s+)?([`"\[\]A-Za-z_]\w*)""", RegexOption.IGNORE_CASE).find(line)
                    if (sqlMatch != null) {
                        symbols += CodeSymbol(sqlMatch.groupValues[2], sqlMatch.groupValues[1].lowercase(), lineNum)
                    }
                }
                "javascript", "typescript" -> {
                    val jsMatch = Regex("""^(?:export\s+)?(?:default\s+)?(?:async\s+)?(function|class|interface|type|const)\s+([A-Za-z_$][\w$]*)""").find(line)
                    if (jsMatch != null) {
                        val rawKind = jsMatch.groupValues[1]
                        if (rawKind != "const" || line.contains("=>") || line.contains("= function")) {
                            symbols += CodeSymbol(jsMatch.groupValues[2], if (rawKind == "function" || rawKind == "const") "fn" else rawKind, lineNum)
                        }
                    }
                }
                "kotlin", "java", "rust", "go" -> {
                    val match = Regex("""^(?:pub\s+|public\s+|private\s+|internal\s+|suspend\s+|data\s+|sealed\s+|open\s+|override\s+)*(fun|func|fn|class|interface|struct|enum|object)\s+([A-Za-z_]\w*)""").find(line)
                    if (match != null) {
                        symbols += CodeSymbol(match.groupValues[2], match.groupValues[1], lineNum)
                    }
                }
                "css" -> {
                    if (line.endsWith("{") && !line.startsWith("@")) {
                        symbols += CodeSymbol(line.removeSuffix("{").trim(), "rule", lineNum)
                    }
                }
                "markdown" -> {
                    if (line.startsWith("#")) {
                        symbols += CodeSymbol(line.trimStart('#', ' '), "heading", lineNum)
                    }
                }
            }
        }
        return symbols
    }

    fun analyzeDiagnostics(code: String, language: LanguageSpec): List<ProblemDiagnostic> {
        val problems = mutableListOf<ProblemDiagnostic>()
        if (code.isBlank()) return problems

        if (language.id == "json") {
            val trimmed = code.trim()
            try {
                Json.parseToJsonElement(trimmed)
            } catch (e: Exception) {
                val lineGuess = Regex("""line\s+(\d+)""", RegexOption.IGNORE_CASE)
                    .find(e.message.orEmpty())?.groupValues?.get(1)?.toIntOrNull() ?: 1
                problems += ProblemDiagnostic(
                    lineNumber = lineGuess,
                    message = e.message ?: "Invalid JSON syntax",
                    severity = DiagnosticSeverity.ERROR,
                    source = "JSON Validator",
                )
            }
            return problems
        }

        // Bracket balance check across code languages
        if (language.id !in setOf("markdown", "plaintext", "yaml")) {
            val stack = ArrayDeque<Pair<Char, Int>>()
            val pairs = mapOf(')' to '(', ']' to '[', '}' to '{')
            var inSingleQuote = false
            var inDoubleQuote = false
            var lineNum = 1
            var i = 0
            while (i < code.length) {
                val c = code[i]
                if (c == '\n') {
                    lineNum++
                    inSingleQuote = false
                    inDoubleQuote = false
                    i++
                    continue
                }
                if (c == '\\' && (inSingleQuote || inDoubleQuote)) {
                    i += 2
                    continue
                }
                if (!inDoubleQuote && c == '\'' && language.id != "rust") {
                    inSingleQuote = !inSingleQuote
                } else if (!inSingleQuote && c == '"') {
                    inDoubleQuote = !inDoubleQuote
                } else if (!inSingleQuote && !inDoubleQuote) {
                    if (c in "([{") {
                        stack.addLast(c to lineNum)
                    } else if (c in ")]}") {
                        val expected = pairs[c]
                        if (stack.isEmpty() || stack.last().first != expected) {
                            problems += ProblemDiagnostic(lineNum, "Unmatched closing '$c'", DiagnosticSeverity.ERROR)
                        } else {
                            stack.removeLast()
                        }
                    }
                }
                i++
            }
            while (stack.isNotEmpty()) {
                val (openChar, openLine) = stack.removeLast()
                problems += ProblemDiagnostic(openLine, "Unclosed '$openChar'", DiagnosticSeverity.ERROR)
            }
        }

        // Language-specific lint checks
        val lines = code.lines()
        lines.forEachIndexed { idx, raw ->
            val lineNum = idx + 1
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return@forEachIndexed

            when (language.id) {
                "c", "cpp" -> {
                    if (trimmed.contains("gets(") || trimmed.contains("strcpy(")) {
                        problems += ProblemDiagnostic(lineNum, "Unsafe C buffer call; prefer fgets/strncpy or std::string", DiagnosticSeverity.WARNING, "C/C++ Lint")
                    }
                }
                "python" -> {
                    if (raw.contains('\t') && raw.startsWith(" ")) {
                        problems += ProblemDiagnostic(lineNum, "Mixed tabs and spaces in indentation", DiagnosticSeverity.WARNING, "Python Lint")
                    }
                    if (Regex("""^(def|class|if|elif|else|for|while|try|except|finally|with)\b.*""").matches(trimmed) &&
                        !trimmed.startsWith("#") &&
                        !trimmed.endsWith(":") &&
                        !trimmed.endsWith("\\") &&
                        !trimmed.endsWith(",") &&
                        !trimmed.endsWith("(")
                    ) {
                        problems += ProblemDiagnostic(lineNum, "Expected ':' at end of Python block header", DiagnosticSeverity.ERROR, "Python Lint")
                    }
                }
                "sql" -> {
                    val upper = trimmed.uppercase()
                    if ((upper.startsWith("DELETE FROM ") || upper.startsWith("UPDATE ")) && !upper.contains("WHERE")) {
                        problems += ProblemDiagnostic(lineNum, "DELETE/UPDATE without WHERE affects every row", DiagnosticSeverity.WARNING, "SQL Guard")
                    }
                }
                "javascript", "typescript" -> {
                    if (trimmed.startsWith("var ")) {
                        problems += ProblemDiagnostic(lineNum, "Prefer 'const' or 'let' instead of 'var'", DiagnosticSeverity.INFO, "ESLint")
                    }
                }
            }
        }
        return problems.take(30)
    }

    fun suggestCompletions(
        code: String,
        cursorIndex: Int,
        language: LanguageSpec,
    ): List<CompletionItem> {
        val safeCursor = cursorIndex.coerceIn(0, code.length)
        var start = safeCursor
        while (start > 0 && (code[start - 1].isLetterOrDigit() || code[start - 1] == '_')) {
            start--
        }
        val prefix = code.substring(start, safeCursor)
        if (prefix.length < 2) return emptyList()

        val items = linkedMapOf<String, CompletionItem>()
        language.keywords.filter { it.startsWith(prefix, ignoreCase = true) && it != prefix }.take(6).forEach { kw ->
            items[kw] = CompletionItem(kw, "${language.displayName} keyword", kw, "KW")
        }
        language.types.filter { it.startsWith(prefix, ignoreCase = true) && it != prefix }.take(6).forEach { t ->
            items[t] = CompletionItem(t, "${language.displayName} type", t, "TYPE")
        }
        language.builtins.filter { it.startsWith(prefix, ignoreCase = true) && it != prefix }.take(8).forEach { b ->
            items[b] = CompletionItem(b, "Stdlib / builtin", b, "LIB")
        }
        extractSymbols(code, language)
            .filter { it.name.startsWith(prefix, ignoreCase = true) && it.name != prefix }
            .take(4)
            .forEach { sym ->
                items[sym.name] = CompletionItem(sym.name, "${sym.kind} (line ${sym.lineNumber})", sym.name, "SYM")
            }
        return items.values.take(12)
    }
}

object CodeFormatter {

    fun toggleLineComment(code: String, cursorIndex: Int, language: LanguageSpec): Pair<String, Int> {
        val lineStart = code.lastIndexOf('\n', (cursorIndex - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
        val lineEnd = code.indexOf('\n', cursorIndex).let { if (it < 0) code.length else it }
        val line = code.substring(lineStart, lineEnd)
        val token = language.lineComment
        val leadingSpaces = line.takeWhile { it == ' ' || it == '\t' }
        val rest = line.substring(leadingSpaces.length)

        val (newLine, delta) = if (rest.startsWith("$token ")) {
            leadingSpaces + rest.removePrefix("$token ") to -(token.length + 1)
        } else if (rest.startsWith(token)) {
            leadingSpaces + rest.removePrefix(token) to -token.length
        } else {
            "$leadingSpaces$token $rest" to (token.length + 1)
        }
        val updated = code.substring(0, lineStart) + newLine + code.substring(lineEnd)
        return updated to (cursorIndex + delta).coerceIn(0, updated.length)
    }

    fun duplicateCurrentLine(code: String, cursorIndex: Int): Pair<String, Int> {
        val lineStart = code.lastIndexOf('\n', (cursorIndex - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
        val lineEnd = code.indexOf('\n', cursorIndex).let { if (it < 0) code.length else it }
        val line = code.substring(lineStart, lineEnd)
        val updated = code.substring(0, lineEnd) + "\n" + line + code.substring(lineEnd)
        return updated to (lineEnd + 1 + (cursorIndex - lineStart)).coerceIn(0, updated.length)
    }

    fun indentCurrentLine(code: String, cursorIndex: Int, indentSize: Int): Pair<String, Int> {
        val pad = " ".repeat(indentSize)
        val updated = code.substring(0, cursorIndex) + pad + code.substring(cursorIndex)
        return updated to (cursorIndex + pad.length)
    }

    fun unindentCurrentLine(code: String, cursorIndex: Int, indentSize: Int): Pair<String, Int> {
        val lineStart = code.lastIndexOf('\n', (cursorIndex - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
        val lineEnd = code.indexOf('\n', cursorIndex).let { if (it < 0) code.length else it }
        val line = code.substring(lineStart, lineEnd)
        var removed = 0
        while (removed < indentSize && removed < line.length && line[removed] == ' ') removed++
        if (removed == 0 && line.startsWith("\t")) removed = 1
        if (removed == 0) return code to cursorIndex
        val updated = code.substring(0, lineStart) + line.substring(removed) + code.substring(lineEnd)
        return updated to (cursorIndex - removed).coerceAtLeast(lineStart)
    }

    fun formatCode(code: String, language: LanguageSpec): String {
        if (language.id == "json") {
            val trimmed = code.trim()
            return runCatching {
                val prettyJson = Json { prettyPrint = true }
                val element = prettyJson.parseToJsonElement(trimmed)
                prettyJson.encodeToString(JsonElement.serializer(), element)
            }.getOrElse { code }
        }

        if (language.id == "sql") {
            val upperWords = setOf(
                "select", "from", "where", "insert", "into", "values", "update", "set",
                "delete", "create", "table", "if", "not", "exists", "primary", "key",
                "foreign", "references", "join", "inner", "left", "right", "on", "group",
                "by", "having", "order", "asc", "desc", "limit", "and", "or", "as", "with",
            )
            return code.lines().joinToString("\n") { line ->
                val tokens = line.trimEnd().split(Regex("""(\b)"""))
                tokens.joinToString("") { tok ->
                    if (tok.lowercase() in upperWords) tok.uppercase() else tok
                }
            }
        }

        // Brace-based auto-indentation for C, C++, Java, Kotlin, JS, TS, Rust, Go, CSS
        if (language.id in setOf("c", "cpp", "java", "kotlin", "javascript", "typescript", "rust", "go", "css")) {
            val step = " ".repeat(language.indentSize)
            var depth = 0
            return code.lines().joinToString("\n") { raw ->
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) return@joinToString ""
                if (trimmed.startsWith("}") || trimmed.startsWith("]")) {
                    depth = (depth - 1).coerceAtLeast(0)
                }
                val formatted = step.repeat(depth) + trimmed
                val opens = trimmed.count { it == '{' }
                val closes = trimmed.count { it == '}' }
                val net = opens - closes - if (trimmed.startsWith("}")) -1 else 0
                depth = (depth + net).coerceAtLeast(0)
                formatted
            }
        }

        return code.lines().joinToString("\n") { it.trimEnd() }
    }

    fun scanRepoDependencies(repoDir: File): List<ProjectDependency> {
        if (!repoDir.exists()) return emptyList()
        val found = mutableListOf<ProjectDependency>()

        val pkgJson = File(repoDir, "package.json")
        if (pkgJson.exists()) {
            runCatching {
                val rootObj = Json.parseToJsonElement(pkgJson.readText()).jsonObject
                listOf("dependencies" to "npm", "devDependencies" to "npm (dev)").forEach { (key, eco) ->
                    val deps = rootObj[key]?.jsonObject ?: return@forEach
                    deps.forEach { (name, verEl) ->
                        found += ProjectDependency("package.json", eco, name, verEl.jsonPrimitive.content)
                    }
                }
            }
        }

        val reqTxt = File(repoDir, "requirements.txt")
        if (reqTxt.exists()) {
            reqTxt.readLines().forEach { line ->
                val clean = line.substringBefore('#').trim()
                if (clean.isNotEmpty()) {
                    val pkg = clean.split(Regex("""[=<>!~]+"""), limit = 2)
                    found += ProjectDependency("requirements.txt", "Python pip", pkg[0].trim(), pkg.getOrElse(1) { "*" }.trim())
                }
            }
        }

        val cargoToml = File(repoDir, "Cargo.toml")
        if (cargoToml.exists()) {
            var inDeps = false
            cargoToml.readLines().forEach { raw ->
                val line = raw.trim()
                if (line.startsWith("[")) inDeps = line == "[dependencies]"
                else if (inDeps && '=' in line && !line.startsWith("#")) {
                    val k = line.substringBefore('=').trim()
                    val v = line.substringAfter('=').trim().trim('"')
                    found += ProjectDependency("Cargo.toml", "Rust Crate", k, v)
                }
            }
        }

        val cmake = File(repoDir, "CMakeLists.txt")
        if (cmake.exists()) {
            Regex("""find_package\s*\(\s*([A-Za-z0-9_]+)""").findAll(cmake.readText()).forEach { m ->
                found += ProjectDependency("CMakeLists.txt", "C/C++ CMake", m.groupValues[1], "system")
            }
        }

        val goMod = File(repoDir, "go.mod")
        if (goMod.exists()) {
            Regex("""^\s*([a-zA-Z0-9.\-_/]+)\s+(v[0-9.\-+a-zA-Z]+)""", RegexOption.MULTILINE)
                .findAll(goMod.readText()).forEach { m ->
                    found += ProjectDependency("go.mod", "Go Module", m.groupValues[1], m.groupValues[2])
                }
        }

        return found.take(60)
    }
}
