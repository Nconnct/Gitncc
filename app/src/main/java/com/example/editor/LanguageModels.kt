package com.example.editor

enum class StackCategory(val label: String) {
    SYSTEMS("Systems"),
    BACKEND("Backend"),
    FRONTEND("Frontend"),
    DATABASE("Database"),
    MOBILE("Mobile"),
    CONFIG("Config & Docs"),
}

data class LibrarySnippet(
    val title: String,
    val library: String,
    val description: String,
    val code: String,
)

data class LanguageSpec(
    val id: String,
    val displayName: String,
    val shortBadge: String,
    val category: StackCategory,
    val extensions: List<String>,
    val exactFilenames: List<String> = emptyList(),
    val shebangTokens: List<String> = emptyList(),
    val lineComment: String,
    val blockCommentStart: String? = null,
    val blockCommentEnd: String? = null,
    val indentSize: Int = 4,
    val keywords: Set<String>,
    val types: Set<String>,
    val builtins: Set<String>,
    val snippets: List<LibrarySnippet>,
)

data class CompletionItem(
    val label: String,
    val detail: String,
    val insertText: String,
    val kind: String, // "KW", "TYPE", "LIB", "SNIP"
)

data class CodeSymbol(
    val name: String,
    val kind: String, // "fn", "class", "struct", "table", "heading", "rule"
    val lineNumber: Int,
)

enum class DiagnosticSeverity { ERROR, WARNING, INFO }

data class ProblemDiagnostic(
    val lineNumber: Int,
    val message: String,
    val severity: DiagnosticSeverity,
    val source: String = "GitNconnect",
)

data class ProjectDependency(
    val manifestFile: String,
    val ecosystem: String,
    val name: String,
    val versionSpec: String,
)

object LanguageRegistry {

    val allLanguages: List<LanguageSpec> = listOf(
        LanguageSpec(
            id = "c",
            displayName = "C",
            shortBadge = "C",
            category = StackCategory.SYSTEMS,
            extensions = listOf("c", "h"),
            lineComment = "//",
            blockCommentStart = "/*",
            blockCommentEnd = "*/",
            indentSize = 4,
            keywords = setOf(
                "auto", "break", "case", "const", "continue", "default", "do", "else",
                "enum", "extern", "for", "goto", "if", "inline", "register", "restrict",
                "return", "sizeof", "static", "struct", "switch", "typedef", "union",
                "volatile", "while", "_Alignas", "_Atomic", "_Bool", "_Static_assert",
            ),
            types = setOf(
                "void", "char", "short", "int", "long", "float", "double", "signed",
                "unsigned", "size_t", "ssize_t", "int8_t", "int16_t", "int32_t", "int64_t",
                "uint8_t", "uint16_t", "uint32_t", "uint64_t", "bool", "FILE",
            ),
            builtins = setOf(
                "printf", "fprintf", "sprintf", "snprintf", "scanf", "malloc", "calloc",
                "realloc", "free", "memcpy", "memset", "strlen", "strcmp", "strncmp",
                "fopen", "fclose", "fread", "fwrite", "exit", "perror", "assert",
                "NULL", "EOF", "true", "false",
            ),
            snippets = listOf(
                LibrarySnippet(
                    title = "C Standard Program (stdio / stdlib)",
                    library = "<stdio.h> <stdlib.h>",
                    description = "Entry point with CLI args and memory-safe pattern",
                    code = "#include <stdio.h>\n#include <stdlib.h>\n\nint main(int argc, char *argv[]) {\n    printf(\"Hello from C!\\n\");\n    return EXIT_SUCCESS;\n}\n",
                ),
                LibrarySnippet(
                    title = "POSIX Dynamic Array Struct",
                    library = "<stdlib.h> <stdint.h>",
                    description = "Resizable buffer with malloc/realloc",
                    code = "typedef struct {\n    int *data;\n    size_t len;\n    size_t cap;\n} IntVec;\n\nvoid vec_push(IntVec *v, int val) {\n    if (v->len == v->cap) {\n        v->cap = v->cap ? v->cap * 2 : 8;\n        v->data = realloc(v->data, v->cap * sizeof(int));\n    }\n    v->data[v->len++] = val;\n}\n",
                ),
                LibrarySnippet(
                    title = "C Header Include Guard",
                    library = "Preprocessor",
                    description = "Standard #ifndef header guard",
                    code = "#ifndef MODULE_H\n#define MODULE_H\n\n// Declarations\n\n#endif // MODULE_H\n",
                ),
            ),
        ),
        LanguageSpec(
            id = "cpp",
            displayName = "C++",
            shortBadge = "C++",
            category = StackCategory.SYSTEMS,
            extensions = listOf("cpp", "cc", "cxx", "hpp", "hh", "hxx"),
            lineComment = "//",
            blockCommentStart = "/*",
            blockCommentEnd = "*/",
            indentSize = 4,
            keywords = setOf(
                "alignas", "alignof", "and", "asm", "auto", "bool", "break", "case",
                "catch", "class", "concept", "const", "consteval", "constexpr", "constinit",
                "const_cast", "continue", "co_await", "co_return", "co_yield", "decltype",
                "default", "delete", "do", "dynamic_cast", "else", "enum", "explicit",
                "export", "extern", "false", "final", "for", "friend", "goto", "if",
                "inline", "mutable", "namespace", "new", "noexcept", "nullptr", "operator",
                "override", "private", "protected", "public", "requires", "return",
                "sizeof", "static", "static_assert", "static_cast", "struct", "switch",
                "template", "this", "throw", "true", "try", "typedef", "typeid",
                "typename", "union", "using", "virtual", "volatile", "while",
            ),
            types = setOf(
                "void", "int", "long", "short", "char", "float", "double", "size_t",
                "int32_t", "int64_t", "uint32_t", "uint64_t", "string", "wstring",
                "vector", "map", "unordered_map", "set", "unordered_set", "pair", "tuple",
                "optional", "variant", "unique_ptr", "shared_ptr", "weak_ptr", "span",
                "string_view", "array", "deque", "thread", "mutex", "future",
            ),
            builtins = setOf(
                "std", "cout", "cin", "cerr", "endl", "make_unique", "make_shared",
                "move", "forward", "sort", "find", "transform", "begin", "end",
                "push_back", "emplace_back", "size", "empty", "format", "println",
            ),
            snippets = listOf(
                LibrarySnippet(
                    title = "C++20 STL Starter",
                    library = "<iostream> <vector> <algorithm>",
                    description = "Modern C++ main with std::vector and range loop",
                    code = "#include <algorithm>\n#include <iostream>\n#include <string>\n#include <vector>\n\nint main() {\n    std::vector<std::string> items = {\"Git\", \"C++\", \"STL\"};\n    std::sort(items.begin(), items.end());\n    for (const auto& item : items) {\n        std::cout << item << '\\n';\n    }\n    return 0;\n}\n",
                ),
                LibrarySnippet(
                    title = "RAII Smart Pointer Class",
                    library = "<memory>",
                    description = "Class with std::unique_ptr & rule-of-zero",
                    code = "#include <memory>\n#include <string>\n\nclass Service {\npublic:\n    explicit Service(std::string name) : name_(std::move(name)) {}\n    const std::string& name() const noexcept { return name_; }\nprivate:\n    std::string name_;\n};\n",
                ),
                LibrarySnippet(
                    title = "CMake C++20 Target",
                    library = "CMake",
                    description = "Standard CMakeLists.txt executable setup",
                    code = "cmake_minimum_required(VERSION 3.20)\nproject(app LANGUAGES CXX)\nset(CMAKE_CXX_STANDARD 20)\nadd_executable(app main.cpp)\n",
                ),
            ),
        ),
        LanguageSpec(
            id = "python",
            displayName = "Python",
            shortBadge = "PY",
            category = StackCategory.BACKEND,
            extensions = listOf("py", "pyw", "pyi"),
            shebangTokens = listOf("python", "python3"),
            lineComment = "#",
            blockCommentStart = "\"\"\"",
            blockCommentEnd = "\"\"\"",
            indentSize = 4,
            keywords = setOf(
                "False", "None", "True", "and", "as", "assert", "async", "await",
                "break", "class", "continue", "def", "del", "elif", "else", "except",
                "finally", "for", "from", "global", "if", "import", "in", "is",
                "lambda", "match", "case", "nonlocal", "not", "or", "pass", "raise",
                "return", "try", "while", "with", "yield",
            ),
            types = setOf(
                "int", "float", "str", "bool", "bytes", "list", "dict", "set", "tuple",
                "frozenset", "object", "Any", "Optional", "Union", "Callable",
                "Path", "DataFrame", "Series", "FastAPI", "BaseModel", "Exception",
            ),
            builtins = setOf(
                "print", "len", "range", "enumerate", "zip", "map", "filter", "sorted",
                "sum", "min", "max", "abs", "round", "open", "isinstance", "issubclass",
                "super", "property", "staticmethod", "classmethod", "dataclass",
                "asyncio", "json", "sqlite3", "os", "sys", "pathlib", "typing",
                "fastapi", "numpy", "pandas", "pytest", "requests",
            ),
            snippets = listOf(
                LibrarySnippet(
                    title = "Python CLI / Pathlib Script",
                    library = "pathlib, argparse, json",
                    description = "Typed Python 3 entrypoint",
                    code = "from pathlib import Path\nimport json\n\n\ndef main() -> None:\n    data = {\"status\": \"ok\", \"items\": [1, 2, 3]}\n    print(json.dumps(data, indent=2))\n\n\nif __name__ == \"__main__\":\n    main()\n",
                ),
                LibrarySnippet(
                    title = "FastAPI Backend Endpoint",
                    library = "fastapi, pydantic",
                    description = "REST API service with Pydantic validation",
                    code = "from fastapi import FastAPI\nfrom pydantic import BaseModel\n\napp = FastAPI(title=\"GitNconnect API\")\n\nclass Item(BaseModel):\n    name: str\n    active: bool = True\n\n@app.get(\"/health\")\ndef health() -> dict[str, str]:\n    return {\"status\": \"healthy\"}\n\n@app.post(\"/items\")\ndef create_item(item: Item) -> Item:\n    return item\n",
                ),
                LibrarySnippet(
                    title = "Python Asyncio + SQLite Helper",
                    library = "asyncio, sqlite3",
                    description = "Context-managed SQLite query function",
                    code = "import sqlite3\n\ndef query_users(db_path: str) -> list[tuple]:\n    with sqlite3.connect(db_path) as conn:\n        cur = conn.execute(\"SELECT id, username FROM users ORDER BY id\")\n        return cur.fetchall()\n",
                ),
            ),
        ),
        LanguageSpec(
            id = "sql",
            displayName = "SQL",
            shortBadge = "SQL",
            category = StackCategory.DATABASE,
            extensions = listOf("sql", "ddl", "dml"),
            lineComment = "--",
            blockCommentStart = "/*",
            blockCommentEnd = "*/",
            indentSize = 2,
            keywords = setOf(
                "SELECT", "FROM", "WHERE", "INSERT", "INTO", "VALUES", "UPDATE", "SET",
                "DELETE", "CREATE", "ALTER", "DROP", "TABLE", "INDEX", "VIEW", "TRIGGER",
                "JOIN", "INNER", "LEFT", "RIGHT", "FULL", "OUTER", "CROSS", "ON", "AS",
                "GROUP", "BY", "HAVING", "ORDER", "ASC", "DESC", "LIMIT", "OFFSET",
                "DISTINCT", "UNION", "ALL", "WITH", "RECURSIVE", "CASE", "WHEN", "THEN",
                "ELSE", "END", "AND", "OR", "NOT", "IN", "EXISTS", "BETWEEN", "LIKE",
                "IS", "NULL", "PRIMARY", "KEY", "FOREIGN", "REFERENCES", "UNIQUE",
                "CHECK", "DEFAULT", "AUTOINCREMENT", "IF", "BEGIN", "COMMIT", "ROLLBACK",
                "PRAGMA", "EXPLAIN",
                "select", "from", "where", "insert", "into", "values", "update", "set",
                "delete", "create", "table", "join", "inner", "left", "on", "as", "group",
                "by", "order", "limit", "and", "or", "not", "primary", "key", "null",
            ),
            types = setOf(
                "INTEGER", "INT", "BIGINT", "REAL", "FLOAT", "DOUBLE", "NUMERIC",
                "DECIMAL", "TEXT", "VARCHAR", "CHAR", "BOOLEAN", "BLOB", "DATE",
                "DATETIME", "TIMESTAMP", "JSON", "UUID",
            ),
            builtins = setOf(
                "COUNT", "SUM", "AVG", "MIN", "MAX", "COALESCE", "IFNULL", "NULLIF",
                "LOWER", "UPPER", "LENGTH", "SUBSTR", "TRIM", "CURRENT_TIMESTAMP",
                "DATE", "DATETIME", "JSON_EXTRACT", "ROW_NUMBER", "RANK", "OVER", "PARTITION",
            ),
            snippets = listOf(
                LibrarySnippet(
                    title = "Create Tables + Sample Query (Runnable)",
                    library = "SQLite / PostgreSQL",
                    description = "Ready-to-run schema, seed rows, and JOIN query",
                    code = "CREATE TABLE IF NOT EXISTS users (\n  id INTEGER PRIMARY KEY AUTOINCREMENT,\n  username TEXT NOT NULL UNIQUE,\n  role TEXT NOT NULL DEFAULT 'dev'\n);\n\nCREATE TABLE IF NOT EXISTS commits (\n  id INTEGER PRIMARY KEY AUTOINCREMENT,\n  user_id INTEGER NOT NULL,\n  message TEXT NOT NULL,\n  FOREIGN KEY (user_id) REFERENCES users(id)\n);\n\nINSERT OR IGNORE INTO users (id, username, role) VALUES (1, 'alex', 'maintainer'), (2, 'sam', 'contributor');\nINSERT INTO commits (user_id, message) VALUES (1, 'feat: initial schema'), (2, 'fix: index lookup');\n\nSELECT u.username, u.role, c.message\nFROM commits c\nJOIN users u ON u.id = c.user_id\nORDER BY c.id DESC;\n",
                ),
                LibrarySnippet(
                    title = "Analytics CTE + Aggregation",
                    library = "Window / CTE",
                    description = "WITH Common Table Expression summary",
                    code = "WITH role_counts AS (\n  SELECT role, COUNT(*) AS total\n  FROM users\n  GROUP BY role\n)\nSELECT role, total FROM role_counts ORDER BY total DESC;\n",
                ),
            ),
        ),
        LanguageSpec(
            id = "typescript",
            displayName = "TypeScript / TSX",
            shortBadge = "TS",
            category = StackCategory.FRONTEND,
            extensions = listOf("ts", "tsx", "mts", "cts"),
            lineComment = "//",
            blockCommentStart = "/*",
            blockCommentEnd = "*/",
            indentSize = 2,
            keywords = setOf(
                "abstract", "as", "async", "await", "break", "case", "catch", "class",
                "const", "continue", "debugger", "declare", "default", "delete", "do",
                "else", "enum", "export", "extends", "false", "finally", "for", "from",
                "function", "if", "implements", "import", "in", "instanceof", "interface",
                "keyof", "let", "module", "namespace", "new", "null", "of", "private",
                "protected", "public", "readonly", "return", "satisfies", "static",
                "super", "switch", "this", "throw", "true", "try", "type", "typeof",
                "undefined", "var", "void", "while", "with", "yield",
            ),
            types = setOf(
                "string", "number", "boolean", "unknown", "never", "any", "object",
                "Record", "Partial", "Required", "Pick", "Omit", "Readonly", "Promise",
                "Array", "Map", "Set", "React", "FC", "JSX", "Response", "Request",
            ),
            builtins = setOf(
                "console", "fetch", "JSON", "Math", "Object", "Promise", "useState",
                "useEffect", "useMemo", "useCallback", "useRef", "describe", "it", "expect",
            ),
            snippets = listOf(
                LibrarySnippet(
                    title = "React Functional Component (TSX)",
                    library = "react",
                    description = "Typed props + useState hook",
                    code = "import React, { useState } from 'react';\n\ninterface CounterProps {\n  title: string;\n  initial?: number;\n}\n\nexport const Counter: React.FC<CounterProps> = ({ title, initial = 0 }) => {\n  const [count, setCount] = useState<number>(initial);\n  return (\n    <button onClick={() => setCount((c) => c + 1)}>\n      {title}: {count}\n    </button>\n  );\n};\n",
                ),
                LibrarySnippet(
                    title = "Typed Fetch API Client",
                    library = "Fetch / Web API",
                    description = "Async generic JSON request helper",
                    code = "export async function fetchJson<T>(url: string, init?: RequestInit): Promise<T> {\n  const res = await fetch(url, {\n    headers: { 'Content-Type': 'application/json', ...init?.headers },\n    ...init,\n  });\n  if (!res.ok) throw new Error(`HTTP \${res.status}`);\n  return res.json() as Promise<T>;\n}\n",
                ),
            ),
        ),
        LanguageSpec(
            id = "javascript",
            displayName = "JavaScript / JSX",
            shortBadge = "JS",
            category = StackCategory.FRONTEND,
            extensions = listOf("js", "jsx", "mjs", "cjs"),
            shebangTokens = listOf("node", "deno", "bun"),
            lineComment = "//",
            blockCommentStart = "/*",
            blockCommentEnd = "*/",
            indentSize = 2,
            keywords = setOf(
                "async", "await", "break", "case", "catch", "class", "const", "continue",
                "debugger", "default", "delete", "do", "else", "export", "extends",
                "false", "finally", "for", "from", "function", "if", "import", "in",
                "instanceof", "let", "new", "null", "of", "return", "static", "super",
                "switch", "this", "throw", "true", "try", "typeof", "undefined", "var",
                "void", "while", "yield",
            ),
            types = setOf("Array", "Object", "Promise", "Map", "Set", "Error", "Date", "RegExp"),
            builtins = setOf(
                "console", "fetch", "JSON", "Math", "document", "window", "localStorage",
                "setTimeout", "setInterval", "module", "require", "process", "express",
            ),
            snippets = listOf(
                LibrarySnippet(
                    title = "Express Backend Router",
                    library = "express (Node.js)",
                    description = "REST GET & POST routes with JSON middleware",
                    code = "import express from 'express';\n\nconst app = express();\napp.use(express.json());\n\napp.get('/api/health', (_req, res) => {\n  res.json({ ok: true, timestamp: Date.now() });\n});\n\napp.listen(3000, () => console.log('API running on :3000'));\n",
                ),
            ),
        ),
        LanguageSpec(
            id = "html",
            displayName = "HTML",
            shortBadge = "HTML",
            category = StackCategory.FRONTEND,
            extensions = listOf("html", "htm", "vue", "svelte"),
            lineComment = "<!--",
            blockCommentStart = "<!--",
            blockCommentEnd = "-->",
            indentSize = 2,
            keywords = setOf(
                "DOCTYPE", "html", "head", "meta", "title", "link", "style", "script",
                "body", "header", "nav", "main", "section", "article", "aside", "footer",
                "div", "span", "h1", "h2", "h3", "p", "a", "img", "button", "input",
                "form", "label", "ul", "ol", "li", "table", "thead", "tbody", "tr", "td",
            ),
            types = setOf("class", "id", "href", "src", "type", "name", "value", "rel", "charset"),
            builtins = setOf("addEventListener", "querySelector", "textContent"),
            snippets = listOf(
                LibrarySnippet(
                    title = "Modern Responsive HTML5 Page",
                    library = "HTML5 + CSS + JS (Live Previewable)",
                    description = "Complete full-stack frontend card with live JS interaction",
                    code = "<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n  <meta charset=\"UTF-8\" />\n  <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\" />\n  <title>GitNconnect Preview</title>\n  <style>\n    body { font-family: system-ui, sans-serif; background: #0d1117; color: #e6edf3; padding: 24px; }\n    .card { background: #161b22; border: 1px solid #30363d; border-radius: 14px; padding: 20px; }\n    button { background: #58a6ff; color: #0d1117; border: 0; padding: 10px 16px; border-radius: 8px; font-weight: 600; }\n  </style>\n</head>\n<body>\n  <div class=\"card\">\n    <h2>Full-Stack Web Preview</h2>\n    <p id=\"status\">Ready inside GitNconnect.</p>\n    <button onclick=\"document.getElementById('status').textContent = 'Clicked at ' + new Date().toLocaleTimeString()\">Test JS</button>\n  </div>\n</body>\n</html>\n",
                ),
            ),
        ),
        LanguageSpec(
            id = "css",
            displayName = "CSS / SCSS",
            shortBadge = "CSS",
            category = StackCategory.FRONTEND,
            extensions = listOf("css", "scss", "sass", "less"),
            lineComment = "//",
            blockCommentStart = "/*",
            blockCommentEnd = "*/",
            indentSize = 2,
            keywords = setOf(
                "@media", "@import", "@keyframes", "@supports", "@layer", "@mixin", "@include",
                "important", "from", "to", "hover", "focus", "active", "root",
            ),
            types = setOf(
                "display", "flex-direction", "justify-content", "align-items", "gap",
                "grid-template-columns", "padding", "margin", "border", "border-radius",
                "background", "color", "font-family", "font-size", "font-weight",
                "position", "width", "height", "max-width", "box-shadow", "transition",
            ),
            builtins = setOf("flex", "grid", "block", "none", "relative", "absolute", "var", "calc", "clamp"),
            snippets = listOf(
                LibrarySnippet(
                    title = "Responsive Flex + Grid Layout",
                    library = "Modern CSS3",
                    description = "CSS custom properties with adaptive grid",
                    code = ":root {\n  --bg: #0f172a;\n  --surface: #1e293b;\n  --accent: #38bdf8;\n}\n\n.grid-shell {\n  display: grid;\n  grid-template-columns: repeat(auto-fit, minmax(260px, 1fr));\n  gap: 16px;\n  background: var(--bg);\n  padding: 20px;\n}\n",
                ),
            ),
        ),
        LanguageSpec(
            id = "kotlin",
            displayName = "Kotlin",
            shortBadge = "KT",
            category = StackCategory.MOBILE,
            extensions = listOf("kt", "kts"),
            lineComment = "//",
            blockCommentStart = "/*",
            blockCommentEnd = "*/",
            indentSize = 4,
            keywords = setOf(
                "abstract", "actual", "annotation", "as", "break", "by", "catch", "class",
                "companion", "const", "constructor", "continue", "crossinline", "data",
                "do", "else", "enum", "expect", "false", "final", "finally", "for", "fun",
                "if", "import", "in", "infix", "init", "inline", "inner", "interface",
                "internal", "is", "lateinit", "noinline", "null", "object", "open",
                "operator", "out", "override", "package", "private", "protected", "public",
                "reified", "return", "sealed", "super", "suspend", "this", "throw",
                "true", "try", "typealias", "val", "var", "vararg", "when", "where", "while",
            ),
            types = setOf(
                "String", "Int", "Long", "Float", "Double", "Boolean", "Unit", "Any",
                "List", "MutableList", "Map", "Set", "Flow", "StateFlow", "Result",
                "Modifier", "Composable", "Coroutines",
            ),
            builtins = setOf(
                "println", "listOf", "mutableListOf", "mapOf", "setOf", "remember",
                "mutableStateOf", "LaunchedEffect", "runCatching", "let", "apply", "also",
            ),
            snippets = listOf(
                LibrarySnippet(
                    title = "Kotlin Coroutines Data Class",
                    library = "kotlinx.coroutines",
                    description = "Suspend repository call with Result",
                    code = "data class UserProfile(val id: String, val name: String)\n\nsuspend fun loadProfile(id: String): Result<UserProfile> = runCatching {\n    UserProfile(id = id, name = \"Developer\")\n}\n",
                ),
            ),
        ),
        LanguageSpec(
            id = "java",
            displayName = "Java",
            shortBadge = "JAVA",
            category = StackCategory.BACKEND,
            extensions = listOf("java"),
            lineComment = "//",
            blockCommentStart = "/*",
            blockCommentEnd = "*/",
            indentSize = 4,
            keywords = setOf(
                "abstract", "assert", "break", "case", "catch", "class", "const", "continue",
                "default", "do", "else", "enum", "extends", "final", "finally", "for",
                "if", "implements", "import", "instanceof", "interface", "native", "new",
                "null", "package", "private", "protected", "public", "record", "return",
                "sealed", "static", "super", "switch", "synchronized", "this", "throw",
                "throws", "transient", "try", "var", "void", "volatile", "while", "true", "false",
            ),
            types = setOf(
                "String", "Integer", "Long", "Double", "Boolean", "int", "long", "double",
                "boolean", "List", "ArrayList", "Map", "HashMap", "Optional", "Stream",
            ),
            builtins = setOf("System", "out", "println", "Objects", "Collections", "Arrays", "Math"),
            snippets = listOf(
                LibrarySnippet(
                    title = "Java Record + Main Class",
                    library = "java.util",
                    description = "Modern Java 17+ record class",
                    code = "import java.util.List;\n\npublic class Main {\n    public record Task(String title, boolean done) {}\n\n    public static void main(String[] args) {\n        var tasks = List.of(new Task(\"Sync repo\", true));\n        tasks.forEach(System.out::println);\n    }\n}\n",
                ),
            ),
        ),
        LanguageSpec(
            id = "rust",
            displayName = "Rust",
            shortBadge = "RS",
            category = StackCategory.SYSTEMS,
            extensions = listOf("rs"),
            lineComment = "//",
            blockCommentStart = "/*",
            blockCommentEnd = "*/",
            indentSize = 4,
            keywords = setOf(
                "as", "async", "await", "break", "const", "continue", "crate", "dyn",
                "else", "enum", "extern", "false", "fn", "for", "if", "impl", "in",
                "let", "loop", "match", "mod", "move", "mut", "pub", "ref", "return",
                "self", "Self", "static", "struct", "super", "trait", "true", "type",
                "unsafe", "use", "where", "while",
            ),
            types = setOf(
                "i8", "i16", "i32", "i64", "isize", "u8", "u16", "u32", "u64", "usize",
                "f32", "f64", "bool", "char", "str", "String", "Vec", "Option", "Result",
                "Box", "Rc", "Arc", "HashMap",
            ),
            builtins = setOf("println!", "format!", "vec!", "Some", "None", "Ok", "Err", "unwrap", "expect"),
            snippets = listOf(
                LibrarySnippet(
                    title = "Rust Result & Struct",
                    library = "std::error",
                    description = "Idiomatic Rust struct + Result return",
                    code = "#[derive(Debug)]\nstruct Config {\n    host: String,\n    port: u16,\n}\n\nfn main() {\n    let cfg = Config { host: \"127.0.0.1\".into(), port: 8080 };\n    println!(\"Listening on {}:{}\", cfg.host, cfg.port);\n}\n",
                ),
            ),
        ),
        LanguageSpec(
            id = "go",
            displayName = "Go",
            shortBadge = "GO",
            category = StackCategory.BACKEND,
            extensions = listOf("go"),
            lineComment = "//",
            blockCommentStart = "/*",
            blockCommentEnd = "*/",
            indentSize = 4,
            keywords = setOf(
                "break", "case", "chan", "const", "continue", "default", "defer", "else",
                "fallthrough", "for", "func", "go", "goto", "if", "import", "interface",
                "map", "package", "range", "return", "select", "struct", "switch", "type", "var",
            ),
            types = setOf("string", "int", "int64", "float64", "bool", "byte", "rune", "error", "any"),
            builtins = setOf("fmt", "http", "json", "context", "make", "len", "append", "cap", "nil", "true", "false"),
            snippets = listOf(
                LibrarySnippet(
                    title = "Go HTTP Server",
                    library = "net/http",
                    description = "Standard library HTTP JSON handler",
                    code = "package main\n\nimport (\n    \"fmt\"\n    \"net/http\"\n)\n\nfunc main() {\n    http.HandleFunc(\"/health\", func(w http.ResponseWriter, r *http.Request) {\n        fmt.Fprintln(w, \"ok\")\n    })\n    http.ListenAndServe(\":8080\", nil)\n}\n",
                ),
            ),
        ),
        LanguageSpec(
            id = "shell",
            displayName = "Shell / Bash",
            shortBadge = "SH",
            category = StackCategory.BACKEND,
            extensions = listOf("sh", "bash", "zsh"),
            shebangTokens = listOf("sh", "bash", "zsh"),
            lineComment = "#",
            indentSize = 2,
            keywords = setOf(
                "if", "then", "else", "elif", "fi", "for", "in", "do", "done", "while",
                "until", "case", "esac", "function", "return", "local", "export", "source",
            ),
            types = emptySet(),
            builtins = setOf("echo", "printf", "cd", "ls", "grep", "sed", "awk", "curl", "git", "mkdir", "set", "exit"),
            snippets = listOf(
                LibrarySnippet(
                    title = "Safe Bash Script Header",
                    library = "POSIX / Bash",
                    description = "Strict mode (set -euo pipefail)",
                    code = "#!/usr/bin/env bash\nset -euo pipefail\n\necho \"Running build script...\"\n",
                ),
            ),
        ),
        LanguageSpec(
            id = "json",
            displayName = "JSON",
            shortBadge = "JSON",
            category = StackCategory.CONFIG,
            extensions = listOf("json", "jsonc"),
            lineComment = "//",
            indentSize = 2,
            keywords = setOf("true", "false", "null"),
            types = emptySet(),
            builtins = emptySet(),
            snippets = listOf(
                LibrarySnippet(
                    title = "package.json Full-Stack Starter",
                    library = "npm / Node",
                    description = "Vite + TypeScript + Express scripts",
                    code = "{\n  \"name\": \"fullstack-app\",\n  \"version\": \"1.0.0\",\n  \"type\": \"module\",\n  \"scripts\": {\n    \"dev\": \"vite\",\n    \"build\": \"tsc && vite build\"\n  }\n}\n",
                ),
            ),
        ),
        LanguageSpec(
            id = "yaml",
            displayName = "YAML",
            shortBadge = "YML",
            category = StackCategory.CONFIG,
            extensions = listOf("yml", "yaml"),
            lineComment = "#",
            indentSize = 2,
            keywords = setOf("true", "false", "null", "yes", "no", "on", "off"),
            types = emptySet(),
            builtins = setOf("name", "on", "jobs", "runs-on", "steps", "uses", "with", "run", "services", "ports"),
            snippets = emptyList(),
        ),
        LanguageSpec(
            id = "toml",
            displayName = "TOML",
            shortBadge = "TOML",
            category = StackCategory.CONFIG,
            extensions = listOf("toml"),
            lineComment = "#",
            indentSize = 2,
            keywords = setOf("true", "false"),
            types = emptySet(),
            builtins = setOf("package", "dependencies", "dev-dependencies", "build-system"),
            snippets = emptyList(),
        ),
        LanguageSpec(
            id = "xml",
            displayName = "XML / SVG",
            shortBadge = "XML",
            category = StackCategory.CONFIG,
            extensions = listOf("xml", "svg", "plist", "manifest"),
            lineComment = "<!--",
            blockCommentStart = "<!--",
            blockCommentEnd = "-->",
            indentSize = 2,
            keywords = setOf("version", "encoding", "xmlns", "android", "tools"),
            types = emptySet(),
            builtins = emptySet(),
            snippets = emptyList(),
        ),
        LanguageSpec(
            id = "markdown",
            displayName = "Markdown",
            shortBadge = "MD",
            category = StackCategory.CONFIG,
            extensions = listOf("md", "mdx", "markdown"),
            lineComment = "<!--",
            blockCommentStart = "<!--",
            blockCommentEnd = "-->",
            indentSize = 2,
            keywords = emptySet(),
            types = emptySet(),
            builtins = emptySet(),
            snippets = listOf(
                LibrarySnippet(
                    title = "Project README Template",
                    library = "Markdown",
                    description = "Structured README with setup & stack badges",
                    code = "# Project Name\n\n## Stack\n- Frontend: TypeScript / HTML\n- Backend: Python / C++\n- Database: SQL\n\n## Setup\n```bash\ngit clone <repo-url>\n```\n",
                ),
            ),
        ),
        LanguageSpec(
            id = "docker",
            displayName = "Dockerfile",
            shortBadge = "DOCK",
            category = StackCategory.CONFIG,
            extensions = listOf("dockerfile"),
            exactFilenames = listOf("dockerfile", "containerfile"),
            lineComment = "#",
            indentSize = 2,
            keywords = setOf("FROM", "WORKDIR", "COPY", "ADD", "RUN", "ENV", "ARG", "EXPOSE", "CMD", "ENTRYPOINT", "AS"),
            types = emptySet(),
            builtins = emptySet(),
            snippets = emptyList(),
        ),
        LanguageSpec(
            id = "plaintext",
            displayName = "Plain Text",
            shortBadge = "TXT",
            category = StackCategory.CONFIG,
            extensions = listOf("txt", "log", "env", "gitignore", "gitattributes", "csv"),
            exactFilenames = listOf(".gitignore", ".gitattributes", ".env", ".env.example", "license"),
            lineComment = "#",
            indentSize = 2,
            keywords = emptySet(),
            types = emptySet(),
            builtins = emptySet(),
            snippets = emptyList(),
        ),
    )

    fun detectLanguage(filePath: String, content: String = ""): LanguageSpec {
        val fileName = filePath.substringAfterLast('/').lowercase()
        val exact = allLanguages.firstOrNull { spec ->
            spec.exactFilenames.any { it == fileName || fileName.startsWith("$it.") }
        }
        if (exact != null) return exact

        if (fileName == "cmakelists.txt" || fileName.endsWith(".cmake")) {
            return findById("cpp")
        }
        if (fileName == "makefile") {
            return findById("shell")
        }

        val ext = fileName.substringAfterLast('.', "")
        if (ext.isNotEmpty() && ext != fileName) {
            val byExt = allLanguages.firstOrNull { ext in it.extensions }
            if (byExt != null) return byExt
        }

        // Check first-line shebang if extension was unknown or missing
        val firstLine = content.lineSequence().firstOrNull()?.trim().orEmpty()
        if (firstLine.startsWith("#!")) {
            val shebangMatch = allLanguages.firstOrNull { spec ->
                spec.shebangTokens.any { token -> firstLine.contains(token, ignoreCase = true) }
            }
            if (shebangMatch != null) return shebangMatch
        }

        return findById("plaintext")
    }

    fun findById(id: String): LanguageSpec =
        allLanguages.firstOrNull { it.id == id } ?: allLanguages.last()
}
