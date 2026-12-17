package com.example.editor

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class SqlResultTable(
    val statement: String,
    val columns: List<String>,
    val rows: List<List<String>>,
)

data class SandboxRunResult(
    val success: Boolean,
    val title: String,
    val logOutput: String,
    val sqlTables: List<SqlResultTable> = emptyList(),
    val htmlPreviewContent: String? = null,
    val durationMs: Long = 0L,
)

/**
 * Google Play-compliant sandbox execution & preview engine (zero Dynamic Code Loading):
 * - Runs SQL natively against an isolated in-memory Android SQLite engine.
 * - Renders HTML / CSS / JS inside an isolated WebView preview.
 * - Validates JSON & summarizes imports/symbols/CI commands for C, C++, Python, Rust, Go, etc.
 */
object SandboxRunner {

    suspend fun runFile(code: String, language: LanguageSpec, fileName: String): SandboxRunResult =
        withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            when (language.id) {
                "sql" -> runInMemorySql(code, start)
                "html" -> SandboxRunResult(
                    success = true,
                    title = "Live WebView Preview • $fileName",
                    logOutput = "Rendering HTML/CSS/JS in isolated sandbox WebView.",
                    htmlPreviewContent = code,
                    durationMs = System.currentTimeMillis() - start,
                )
                "css" -> SandboxRunResult(
                    success = true,
                    title = "CSS Preview Card • $fileName",
                    logOutput = "Previewing CSS rules against sample DOM elements.",
                    htmlPreviewContent = "<!DOCTYPE html><html><head><style>$code</style></head><body><div class=\"card grid-shell\"><h2>CSS Preview: $fileName</h2><p>Styled sample card &amp; button</p><button>Action</button></div></body></html>",
                    durationMs = System.currentTimeMillis() - start,
                )
                "javascript", "typescript" -> SandboxRunResult(
                    success = true,
                    title = "Frontend Sandbox • $fileName",
                    logOutput = buildStaticInspectorOutput(code, language),
                    htmlPreviewContent = if (language.id == "javascript") {
                        "<!DOCTYPE html><html><body style='background:#0d1117;color:#e6edf3;font-family:monospace;padding:16px'><h3>JS Console Output ($fileName)</h3><pre id='out'></pre><script>const log=(...a)=>{document.getElementById('out').textContent+=a.map(x=>typeof x==='object'?JSON.stringify(x,null,2):String(x)).join(' ')+'\\n';};console.log=log;console.error=(...a)=>log('ERROR:',...a);try{\n$code\n}catch(e){console.error(e.message);}</script></body></html>"
                    } else null,
                    durationMs = System.currentTimeMillis() - start,
                )
                else -> SandboxRunResult(
                    success = CodeAnalyzer.analyzeDiagnostics(code, language).none { it.severity == DiagnosticSeverity.ERROR },
                    title = "${language.displayName} Inspector • $fileName",
                    logOutput = buildStaticInspectorOutput(code, language),
                    durationMs = System.currentTimeMillis() - start,
                )
            }
        }

    fun splitSqlStatements(sql: String): List<String> {
        val statements = mutableListOf<String>()
        val current = StringBuilder()
        var inSingle = false
        var inDouble = false
        var inLineComment = false
        var i = 0
        while (i < sql.length) {
            val c = sql[i]
            val next = if (i + 1 < sql.length) sql[i + 1] else '\u0000'
            if (inLineComment) {
                if (c == '\n') inLineComment = false
                i++
                continue
            }
            if (!inSingle && !inDouble && c == '-' && next == '-') {
                inLineComment = true
                i += 2
                continue
            }
            if (!inDouble && c == '\'') {
                inSingle = !inSingle
            } else if (!inSingle && c == '"') {
                inDouble = !inDouble
            } else if (!inSingle && !inDouble && c == ';') {
                val stmt = current.toString().trim()
                if (stmt.isNotEmpty()) statements += stmt
                current.clear()
                i++
                continue
            }
            current.append(c)
            i++
        }
        val tail = current.toString().trim()
        if (tail.isNotEmpty()) statements += tail
        return statements
    }

    private fun runInMemorySql(sql: String, startMs: Long): SandboxRunResult {
        val statements = splitSqlStatements(sql)
        if (statements.isEmpty()) {
            return SandboxRunResult(
                success = false,
                title = "SQL Runner",
                logOutput = "No SQL statements to execute.",
                durationMs = System.currentTimeMillis() - startMs,
            )
        }

        val tables = mutableListOf<SqlResultTable>()
        val log = StringBuilder()
        var db: SQLiteDatabase? = null
        return try {
            db = SQLiteDatabase.create(null)
            var executed = 0
            for (stmt in statements) {
                val upper = stmt.trimStart().uppercase()
                val returnsRows = upper.startsWith("SELECT") ||
                    upper.startsWith("WITH") ||
                    upper.startsWith("PRAGMA") ||
                    upper.startsWith("EXPLAIN")
                if (returnsRows) {
                    db.rawQuery(stmt, null).use { cursor ->
                        val cols = cursor.columnNames.toList()
                        val rows = mutableListOf<List<String>>()
                        var count = 0
                        while (cursor.moveToNext() && count < 100) {
                            val row = (0 until cursor.columnCount).map { colIdx ->
                                when (cursor.getType(colIdx)) {
                                    android.database.Cursor.FIELD_TYPE_NULL -> "NULL"
                                    android.database.Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(colIdx).toString()
                                    android.database.Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(colIdx).toString()
                                    android.database.Cursor.FIELD_TYPE_BLOB -> "<BLOB ${cursor.getBlob(colIdx).size}B>"
                                    else -> cursor.getString(colIdx).orEmpty()
                                }
                            }
                            rows += row
                            count++
                        }
                        tables += SqlResultTable(stmt, cols, rows)
                        log.appendLine("Query returned ${rows.size} row(s): ${stmt.take(64)}")
                    }
                } else {
                    db.execSQL(stmt)
                    log.appendLine("Executed OK: ${stmt.take(64)}")
                }
                executed++
            }
            SandboxRunResult(
                success = true,
                title = "SQLite In-Memory Runner ($executed stmt${if (executed == 1) "" else "s"})",
                logOutput = log.toString().trim(),
                sqlTables = tables,
                durationMs = System.currentTimeMillis() - startMs,
            )
        } catch (e: Exception) {
            SandboxRunResult(
                success = false,
                title = "SQL Error",
                logOutput = (log.toString() + "\nSQLite Error: ${e.message}").trim(),
                sqlTables = tables,
                durationMs = System.currentTimeMillis() - startMs,
            )
        } finally {
            runCatching { db?.close() }
        }
    }

    private fun buildStaticInspectorOutput(code: String, language: LanguageSpec): String {
        val problems = CodeAnalyzer.analyzeDiagnostics(code, language)
        val symbols = CodeAnalyzer.extractSymbols(code, language)
        val includes = when (language.id) {
            "c", "cpp" -> Regex("""^\s*#include\s+([<"][^>"]+[>"])""", RegexOption.MULTILINE)
                .findAll(code).map { it.groupValues[1] }.toList()
            "python" -> Regex("""^\s*(?:import|from)\s+([A-Za-z0-9_.]+)""", RegexOption.MULTILINE)
                .findAll(code).map { it.groupValues[1] }.distinct().toList()
            "javascript", "typescript" -> Regex("""from\s+['"]([^'"]+)['"]""")
                .findAll(code).map { it.groupValues[1] }.distinct().toList()
            else -> emptyList()
        }

        return buildString {
            appendLine("Language: ${language.displayName} (${language.category.label})")
            appendLine("Lines: ${code.lines().size} • Characters: ${code.length}")
            if (includes.isNotEmpty()) {
                appendLine("Libraries / Imports (${includes.size}): ${includes.joinToString(", ")}")
            }
            if (symbols.isNotEmpty()) {
                appendLine("Symbols (${symbols.size}): ${symbols.joinToString(", ") { "${it.kind} ${it.name}@L${it.lineNumber}" }}")
            }
            if (problems.isEmpty()) {
                appendLine("Diagnostics: 0 errors or warnings.")
            } else {
                appendLine("Diagnostics (${problems.size}):")
                problems.take(10).forEach { p ->
                    appendLine("  [${p.severity.name}] Line ${p.lineNumber}: ${p.message}")
                }
            }
            when (language.id) {
                "c" -> appendLine("\nDesktop/CI Compile Command: gcc -Wall -Wextra -std=c17 main.c -o app && ./app")
                "cpp" -> appendLine("\nDesktop/CI Compile Command: g++ -Wall -Wextra -std=c++20 main.cpp -o app && ./app")
                "python" -> appendLine("\nDesktop/CI Run Command: python3 script.py")
                "rust" -> appendLine("\nDesktop/CI Run Command: cargo run")
                "go" -> appendLine("\nDesktop/CI Run Command: go run .")
                "json" -> appendLine("\nJSON structure is ${if (problems.isEmpty()) "VALID" else "INVALID"}.")
            }
        }.trim()
    }
}
