package com.example.ai

import com.example.git.FileChangeKind
import com.example.git.GitStatusSummary

/**
 * Pure Kotlin, zero-network offline diff & status analyzer.
 * Produces deterministic Conventional Commit messages and repository summaries
 * without requiring internet access or an external API key.
 */
object LocalDiffIntelligence {

    fun generateCommitMessage(status: GitStatusSummary, diffText: String): String {
        val allChanges = status.staged.ifEmpty { status.unstaged }
        if (allChanges.isEmpty()) return "chore: update workspace"

        val paths = allChanges.map { it.path }
        val onlyDocs = paths.all {
            it.endsWith(".md", true) || it.endsWith(".txt", true) || it.contains("docs/", true)
        }
        val onlyTests = paths.all {
            it.contains("test", true) || it.contains("spec", true)
        }
        val onlyConfig = paths.all {
            it.endsWith(".yml", true) || it.endsWith(".yaml", true) ||
                it.endsWith(".json", true) || it.endsWith(".toml", true) ||
                it.endsWith(".gradle.kts", true)
        }

        val addedCount = allChanges.count { it.kind == FileChangeKind.ADDED || it.kind == FileChangeKind.UNTRACKED }
        val deletedCount = allChanges.count { it.kind == FileChangeKind.DELETED }

        val prefix = when {
            onlyDocs -> "docs"
            onlyTests -> "test"
            onlyConfig -> "chore"
            diffText.contains("fix", ignoreCase = true) || diffText.contains("bug", ignoreCase = true) -> "fix"
            addedCount > 0 && deletedCount == 0 -> "feat"
            else -> "refactor"
        }

        val primaryTarget = paths.first().substringAfterLast('/')
        val scope = if (paths.size == 1) {
            primaryTarget.substringBeforeLast('.')
        } else {
            "${paths.size} files"
        }

        val verb = when {
            addedCount == allChanges.size -> "add"
            deletedCount == allChanges.size -> "remove"
            else -> "update"
        }

        return "$prefix: $verb $scope"
    }

    fun analyzeOffline(prompt: String, status: GitStatusSummary?, diffText: String): String {
        if (status == null) {
            return "Offline Diff Analyzer is ready. Select a repository in Repositories to analyze its live git status and diff hunks offline."
        }

        val lines = diffText.lines()
        val additions = lines.count { it.startsWith("+") && !it.startsWith("+++") }
        val deletions = lines.count { it.startsWith("-") && !it.startsWith("---") }
        val suggestedCommit = generateCommitMessage(status, diffText)

        return buildString {
            appendLine("[Offline Local Analyzer — No Network]")
            appendLine("Branch: ${status.currentBranch}")
            appendLine("Pending files: ${status.totalPendingCount} (staged: ${status.staged.size}, unstaged: ${status.unstaged.size}, conflicts: ${status.conflicts.size})")
            appendLine("Diff footprint: +$additions / -$deletions lines")
            if (status.hasLfsFilter || status.hasCryptFilter) {
                appendLine("Note: .gitattributes declares ${if (status.hasLfsFilter) "LFS" else ""}${if (status.hasLfsFilter && status.hasCryptFilter) " & " else ""}${if (status.hasCryptFilter) "git-crypt" else ""} filters (marked In Development).")
            }
            appendLine()
            appendLine("Suggested commit message:")
            appendLine("  $suggestedCommit")
            if (status.staged.isNotEmpty() || status.unstaged.isNotEmpty()) {
                appendLine()
                appendLine("Changed paths:")
                (status.staged + status.unstaged).take(8).forEach {
                    appendLine("  - [${it.kind.name}] ${it.path}")
                }
            }
            if (prompt.contains("review", true) || prompt.contains("explain", true)) {
                appendLine()
                appendLine("Tip: Connect a local llama.cpp/Ollama server or enable a BYO API provider in AI Studio for deep natural-language code reviews.")
            }
        }.trim()
    }
}
