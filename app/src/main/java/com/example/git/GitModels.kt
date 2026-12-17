package com.example.git

enum class FileChangeKind {
    ADDED,
    MODIFIED,
    DELETED,
    UNTRACKED,
    CONFLICTING
}

data class GitFileChange(
    val path: String,
    val kind: FileChangeKind,
    val staged: Boolean,
)

data class GitStatusSummary(
    val currentBranch: String,
    val remoteUrl: String,
    val isClean: Boolean,
    val staged: List<GitFileChange>,
    val unstaged: List<GitFileChange>,
    val conflicts: List<String>,
    val aheadCount: Int,
    val behindCount: Int,
    val hasLfsFilter: Boolean,
    val hasCryptFilter: Boolean,
) {
    val totalPendingCount: Int
        get() = staged.size + unstaged.size + conflicts.size
}

data class GitCommitInfo(
    val sha: String,
    val shortSha: String,
    val message: String,
    val authorName: String,
    val authorEmail: String,
    val timestampMs: Long,
)

data class GitBranchInfo(
    val name: String,
    val shortName: String,
    val isCurrent: Boolean,
    val isRemote: Boolean,
)

data class RepoFileEntry(
    val name: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
)

data class GitSyncResult(
    val success: Boolean,
    val hasConflicts: Boolean = false,
    val message: String,
    val filesChanged: Int = 0,
    val currentBranch: String = "main",
)
