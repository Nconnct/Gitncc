package com.example.git

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.eclipse.jgit.api.CreateBranchCommand
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.ListBranchCommand
import org.eclipse.jgit.api.ResetCommand
import org.eclipse.jgit.diff.DiffFormatter
import org.eclipse.jgit.diff.RawTextComparator
import org.eclipse.jgit.lib.BranchTrackingStatus
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.ProgressMonitor
import org.eclipse.jgit.revwalk.RevCommit
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import org.eclipse.jgit.transport.RemoteRefUpdate
import org.eclipse.jgit.transport.URIish
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import org.eclipse.jgit.treewalk.CanonicalTreeParser
import org.eclipse.jgit.treewalk.FileTreeIterator
import org.eclipse.jgit.treewalk.filter.PathFilter
import java.io.ByteArrayOutputStream
import java.io.File

class GitEngine {

    suspend fun initRepository(
        repoDir: File,
        repoName: String,
        defaultBranch: String = "main",
        createInitialCommit: Boolean = true,
        authorName: String = "GitNconnect User",
        authorEmail: String = "user@gitnconnect.local",
        remoteUrl: String = "",
    ): GitStatusSummary = withContext(Dispatchers.IO) {
        if (!repoDir.exists()) repoDir.mkdirs()

        Git.init()
            .setDirectory(repoDir)
            .setInitialBranch(defaultBranch.ifBlank { "main" })
            .call().use { git ->
                if (remoteUrl.isNotBlank()) {
                    git.remoteAdd()
                        .setName("origin")
                        .setUri(URIish(remoteUrl.trim()))
                        .call()
                }
                if (createInitialCommit) {
                    val readme = File(repoDir, "README.md")
                    if (!readme.exists()) {
                        readme.writeText(
                            "# $repoName\n\nInitialized locally with GitNconnect.\n",
                        )
                    }
                    git.add().addFilepattern("README.md").call()
                    val ident = PersonIdent(authorName, authorEmail)
                    git.commit()
                        .setAuthor(ident)
                        .setCommitter(ident)
                        .setMessage("chore: initialize $repoName")
                        .call()
                }
            }
        getStatusInternal(repoDir)
    }

    suspend fun cloneRepository(
        remoteUrl: String,
        repoDir: File,
        username: String = "",
        token: String = "",
        syncSubmodules: Boolean = false,
        onProgress: (String) -> Unit = {},
    ): GitStatusSummary = withContext(Dispatchers.IO) {
        if (repoDir.exists()) {
            repoDir.deleteRecursively()
        }
        repoDir.mkdirs()

        val cmd = Git.cloneRepository()
            .setURI(remoteUrl.trim())
            .setDirectory(repoDir)
            .setCloneSubmodules(syncSubmodules)
            .setProgressMonitor(object : ProgressMonitor {
                override fun start(totalTasks: Int) {}
                override fun beginTask(title: String?, totalWork: Int) {
                    if (!title.isNullOrBlank()) onProgress(title)
                }
                override fun update(completed: Int) {}
                override fun endTask() {}
                override fun isCancelled(): Boolean = false
            })

        buildCredentials(username, token)?.let { cmd.setCredentialsProvider(it) }
        cmd.call().use { }
        getStatusInternal(repoDir)
    }

    suspend fun pull(
        repoDir: File,
        username: String = "",
        token: String = "",
    ): GitSyncResult = withContext(Dispatchers.IO) {
        openGit(repoDir).use { git ->
            val remote = git.repository.config.getString("remote", "origin", "url").orEmpty()
            if (remote.isBlank()) {
                return@withContext GitSyncResult(
                    success = false,
                    message = "No remote 'origin' configured for this repository.",
                    currentBranch = git.repository.branch ?: "main",
                )
            }
            val cmd = git.pull()
            buildCredentials(username, token)?.let { cmd.setCredentialsProvider(it) }
            val result = cmd.call()
            val mergeResult = result.mergeResult
            val conflicts = mergeResult?.conflicts?.keys?.toList().orEmpty()
            if (conflicts.isNotEmpty()) {
                return@withContext GitSyncResult(
                    success = false,
                    hasConflicts = true,
                    message = "Merge conflicts in ${conflicts.size} file(s): ${conflicts.take(3).joinToString()}",
                    filesChanged = conflicts.size,
                    currentBranch = git.repository.branch ?: "main",
                )
            }
            val ok = result.isSuccessful
            val msg = if (ok) {
                mergeResult?.mergeStatus?.toString() ?: "Pull completed"
            } else {
                "Pull failed: ${mergeResult?.mergeStatus ?: "unknown error"}"
            }
            GitSyncResult(
                success = ok,
                message = msg,
                currentBranch = git.repository.branch ?: "main",
            )
        }
    }

    suspend fun push(
        repoDir: File,
        username: String = "",
        token: String = "",
    ): GitSyncResult = withContext(Dispatchers.IO) {
        openGit(repoDir).use { git ->
            val remote = git.repository.config.getString("remote", "origin", "url").orEmpty()
            if (remote.isBlank()) {
                return@withContext GitSyncResult(
                    success = false,
                    message = "No remote 'origin' configured.",
                    currentBranch = git.repository.branch ?: "main",
                )
            }
            val cmd = git.push()
            buildCredentials(username, token)?.let { cmd.setCredentialsProvider(it) }
            val results = cmd.call().toList()
            val updates = results.flatMap { it.remoteUpdates }
            val failed = updates.filter {
                it.status != RemoteRefUpdate.Status.OK &&
                    it.status != RemoteRefUpdate.Status.UP_TO_DATE
            }
            if (failed.isNotEmpty()) {
                val reason = failed.joinToString("; ") { "${it.remoteName}: ${it.status} ${it.message.orEmpty()}" }
                return@withContext GitSyncResult(
                    success = false,
                    message = reason,
                    currentBranch = git.repository.branch ?: "main",
                )
            }
            val pushedCount = updates.count { it.status == RemoteRefUpdate.Status.OK }
            GitSyncResult(
                success = true,
                message = if (pushedCount > 0) "Pushed $pushedCount ref(s) to origin" else "Everything up to date",
                filesChanged = pushedCount,
                currentBranch = git.repository.branch ?: "main",
            )
        }
    }

    suspend fun sync(
        repoDir: File,
        username: String = "",
        token: String = "",
    ): GitSyncResult = withContext(Dispatchers.IO) {
        val statusBefore = getStatusInternal(repoDir)
        if (statusBefore.remoteUrl.isBlank()) {
            return@withContext GitSyncResult(
                success = true,
                message = "Local-only repo verified (${statusBefore.totalPendingCount} local change(s))",
                currentBranch = statusBefore.currentBranch,
            )
        }
        val pullResult = pull(repoDir, username, token)
        if (!pullResult.success) return@withContext pullResult

        val statusAfterPull = getStatusInternal(repoDir)
        if (statusAfterPull.aheadCount > 0) {
            val firstPush = push(repoDir, username, token)
            if (firstPush.success) return@withContext firstPush
            // Auto-recover once when the remote branch moved during push (e.g. concurrent commit / stale ref).
            val msg = firstPush.message.lowercase()
            if (msg.contains("cannot lock ref") || msg.contains("nonfastforward") || msg.contains("rejected_nonfastforward")) {
                val retryPull = pull(repoDir, username, token)
                if (!retryPull.success) return@withContext retryPull
                return@withContext push(repoDir, username, token)
            }
            return@withContext firstPush
        }
        GitSyncResult(
            success = true,
            message = if (statusAfterPull.isClean) {
                "Synced with origin (${statusAfterPull.currentBranch})"
            } else {
                "Pulled remote; ${statusAfterPull.totalPendingCount} local change(s) ready to commit"
            },
            filesChanged = pullResult.filesChanged,
            currentBranch = statusAfterPull.currentBranch,
        )
    }

    suspend fun getStatus(repoDir: File): GitStatusSummary = withContext(Dispatchers.IO) {
        getStatusInternal(repoDir)
    }

    private fun getStatusInternal(repoDir: File): GitStatusSummary {
        openGit(repoDir).use { git ->
            val repo = git.repository
            val branch = runCatching { repo.branch }.getOrNull() ?: "main"
            val remoteUrl = repo.config.getString("remote", "origin", "url").orEmpty()
            val status = git.status().call()

            val staged = buildList {
                status.added.sorted().forEach { add(GitFileChange(it, FileChangeKind.ADDED, staged = true)) }
                status.changed.sorted().forEach { add(GitFileChange(it, FileChangeKind.MODIFIED, staged = true)) }
                status.removed.sorted().forEach { add(GitFileChange(it, FileChangeKind.DELETED, staged = true)) }
            }
            val unstaged = buildList {
                status.modified.sorted().forEach { add(GitFileChange(it, FileChangeKind.MODIFIED, staged = false)) }
                status.missing.sorted().forEach { add(GitFileChange(it, FileChangeKind.DELETED, staged = false)) }
                status.untracked.sorted().forEach { add(GitFileChange(it, FileChangeKind.UNTRACKED, staged = false)) }
            }
            val conflicts = status.conflicting.sorted()
            val tracking = runCatching { BranchTrackingStatus.of(repo, branch) }.getOrNull()

            val (hasLfs, hasCrypt) = inspectGitAttributes(repoDir)

            return GitStatusSummary(
                currentBranch = branch,
                remoteUrl = remoteUrl,
                isClean = staged.isEmpty() && unstaged.isEmpty() && conflicts.isEmpty(),
                staged = staged,
                unstaged = unstaged,
                conflicts = conflicts,
                aheadCount = tracking?.aheadCount ?: 0,
                behindCount = tracking?.behindCount ?: 0,
                hasLfsFilter = hasLfs,
                hasCryptFilter = hasCrypt,
            )
        }
    }

    private fun inspectGitAttributes(repoDir: File): Pair<Boolean, Boolean> {
        val attrsFile = File(repoDir, ".gitattributes")
        if (!attrsFile.exists() || !attrsFile.isFile) return false to false
        val text = runCatching { attrsFile.readText() }.getOrDefault("")
        val hasLfs = text.contains("filter=lfs", ignoreCase = true)
        val hasCrypt = text.contains("filter=git-crypt", ignoreCase = true) ||
            text.contains("diff=git-crypt", ignoreCase = true)
        return hasLfs to hasCrypt
    }

    suspend fun stageFile(repoDir: File, relativePath: String) = withContext(Dispatchers.IO) {
        openGit(repoDir).use { git ->
            try {
                val target = File(repoDir, relativePath)
                if (target.exists()) {
                    git.add().addFilepattern(relativePath).call()
                } else {
                    git.rm().addFilepattern(relativePath).call()
                }
            } catch (e: Exception) {
                val rootCause = generateSequence<Throwable>(e) { it.cause }.lastOrNull()?.message
                throw IllegalStateException(rootCause?.takeIf { it.isNotBlank() } ?: e.message ?: "Failed to stage $relativePath", e)
            }
        }
    }

    suspend fun stageAll(repoDir: File) = withContext(Dispatchers.IO) {
        openGit(repoDir).use { git ->
            val primaryError = runCatching {
                git.add().addFilepattern(".").call()
                git.add().setUpdate(true).addFilepattern(".").call()
            }.exceptionOrNull() ?: return@use

            // Fallback for large working trees where JGit's wildcard add throws on a single bad/locked/missing entry.
            val status = git.status().call()
            val toAdd = (status.modified + status.untracked).sorted()
            val toRemove = status.missing.sorted()
            var stagedCount = 0
            var firstFailure: String? = null

            for (chunk in toAdd.chunked(100)) {
                val ok = runCatching {
                    val cmd = git.add()
                    chunk.forEach { cmd.addFilepattern(it) }
                    cmd.call()
                }.isSuccess
                if (ok) {
                    stagedCount += chunk.size
                } else {
                    for (path in chunk) {
                        val file = File(repoDir, path)
                        if (!file.exists()) continue
                        runCatching {
                            git.add().addFilepattern(path).call()
                            stagedCount++
                        }.onFailure { err ->
                            if (firstFailure == null) {
                                firstFailure = generateSequence<Throwable>(err) { it.cause }.lastOrNull()?.message
                                    ?: "$path: ${err.message}"
                            }
                        }
                    }
                }
            }

            for (chunk in toRemove.chunked(100)) {
                val ok = runCatching {
                    val cmd = git.rm()
                    chunk.forEach { cmd.addFilepattern(it) }
                    cmd.call()
                }.isSuccess
                if (ok) {
                    stagedCount += chunk.size
                } else {
                    for (path in chunk) {
                        runCatching {
                            git.rm().addFilepattern(path).call()
                            stagedCount++
                        }.onFailure { err ->
                            if (firstFailure == null) {
                                firstFailure = generateSequence<Throwable>(err) { it.cause }.lastOrNull()?.message
                                    ?: "$path: ${err.message}"
                            }
                        }
                    }
                }
            }

            if (stagedCount == 0 && (toAdd.isNotEmpty() || toRemove.isNotEmpty())) {
                val rootCause = firstFailure
                    ?: generateSequence<Throwable>(primaryError) { it.cause }.lastOrNull()?.message
                    ?: primaryError.message
                    ?: "Failed to stage files"
                throw IllegalStateException(rootCause, primaryError)
            }
        }
    }

    suspend fun unstageFile(repoDir: File, relativePath: String) = withContext(Dispatchers.IO) {
        openGit(repoDir).use { git ->
            val hasHead = git.repository.resolve("HEAD") != null
            if (hasHead) {
                git.reset().addPath(relativePath).call()
            } else {
                git.reset().setMode(ResetCommand.ResetType.MIXED).addPath(relativePath).call()
            }
        }
    }

    suspend fun commit(
        repoDir: File,
        message: String,
        authorName: String,
        authorEmail: String,
    ): GitCommitInfo = withContext(Dispatchers.IO) {
        require(message.isNotBlank()) { "Commit message cannot be empty" }
        openGit(repoDir).use { git ->
            val ident = PersonIdent(
                authorName.ifBlank { "GitNconnect User" },
                authorEmail.ifBlank { "user@gitnconnect.local" },
            )
            val rev: RevCommit = git.commit()
                .setAuthor(ident)
                .setCommitter(ident)
                .setMessage(message.trim())
                .call()
            GitCommitInfo(
                sha = rev.name,
                shortSha = rev.name.take(7),
                message = rev.fullMessage.trim(),
                authorName = rev.authorIdent.name,
                authorEmail = rev.authorIdent.emailAddress,
                timestampMs = rev.commitTime * 1000L,
            )
        }
    }

    suspend fun getCommitHistory(repoDir: File, limit: Int = 50): List<GitCommitInfo> =
        withContext(Dispatchers.IO) {
            openGit(repoDir).use { git ->
                if (git.repository.resolve("HEAD") == null) return@withContext emptyList()
                git.log().setMaxCount(limit).call().map { rev ->
                    GitCommitInfo(
                        sha = rev.name,
                        shortSha = rev.name.take(7),
                        message = rev.fullMessage.trim(),
                        authorName = rev.authorIdent.name,
                        authorEmail = rev.authorIdent.emailAddress,
                        timestampMs = rev.commitTime * 1000L,
                    )
                }
            }
        }

    suspend fun getWorkingTreeDiff(repoDir: File, filePath: String? = null): String =
        withContext(Dispatchers.IO) {
            openGit(repoDir).use { git ->
                val repo = git.repository
                val out = ByteArrayOutputStream()
                DiffFormatter(out).use { formatter ->
                    formatter.setRepository(repo)
                    formatter.setDiffComparator(RawTextComparator.DEFAULT)
                    formatter.isDetectRenames = true
                    if (!filePath.isNullOrBlank()) {
                        formatter.pathFilter = PathFilter.create(filePath)
                    }
                    val headId: ObjectId? = repo.resolve("HEAD^{tree}")
                    val oldTree = CanonicalTreeParser()
                    if (headId != null) {
                        repo.newObjectReader().use { reader ->
                            oldTree.reset(reader, headId)
                        }
                    }
                    val workingTree = FileTreeIterator(repo)
                    val diffs = if (headId != null) {
                        formatter.scan(oldTree, workingTree)
                    } else {
                        formatter.scan(CanonicalTreeParser(), workingTree)
                    }
                    formatter.format(diffs)
                }
                val diffText = out.toString(Charsets.UTF_8.name())
                if (diffText.isNotBlank()) {
                    diffText
                } else {
                    // Fallback for untracked files so user can inspect new file content
                    if (!filePath.isNullOrBlank()) {
                        val file = safeResolve(repoDir, filePath)
                        if (file.exists() && file.isFile) {
                            val lines = file.readLines().take(120)
                            buildString {
                                appendLine("--- /dev/null")
                                appendLine("+++ b/$filePath")
                                appendLine("@@ -0,0 +1,${lines.size} @@")
                                lines.forEach { appendLine("+$it") }
                            }
                        } else {
                            ""
                        }
                    } else {
                        val status = git.status().call()
                        val untracked = status.untracked.sorted().take(5)
                        buildString {
                            untracked.forEach { path ->
                                val f = safeResolve(repoDir, path)
                                if (f.exists() && f.isFile && f.length() < 64_000) {
                                    val lines = f.readLines().take(60)
                                    appendLine("--- /dev/null")
                                    appendLine("+++ b/$path")
                                    appendLine("@@ -0,0 +1,${lines.size} @@")
                                    lines.forEach { appendLine("+$it") }
                                }
                            }
                        }
                    }
                }
            }
        }

    suspend fun getCommitDiff(repoDir: File, sha: String): String = withContext(Dispatchers.IO) {
        openGit(repoDir).use { git ->
            val repo = git.repository
            val commitId = repo.resolve(sha) ?: return@withContext ""
            RevWalk(repo).use { revWalk ->
                val commit = revWalk.parseCommit(commitId)
                val out = ByteArrayOutputStream()
                DiffFormatter(out).use { formatter ->
                    formatter.setRepository(repo)
                    formatter.setDiffComparator(RawTextComparator.DEFAULT)
                    formatter.isDetectRenames = true
                    val reader = repo.newObjectReader()
                    reader.use {
                        val newTree = CanonicalTreeParser().apply { reset(reader, commit.tree.id) }
                        val oldTree = CanonicalTreeParser()
                        if (commit.parentCount > 0) {
                            val parent = revWalk.parseCommit(commit.getParent(0).id)
                            oldTree.reset(reader, parent.tree.id)
                        }
                        val diffs = formatter.scan(oldTree, newTree)
                        formatter.format(diffs)
                    }
                }
                out.toString(Charsets.UTF_8.name())
            }
        }
    }

    suspend fun getBranches(repoDir: File): List<GitBranchInfo> = withContext(Dispatchers.IO) {
        openGit(repoDir).use { git ->
            val currentFull = git.repository.fullBranch
            git.branchList()
                .setListMode(ListBranchCommand.ListMode.ALL)
                .call()
                .map { ref ->
                    val name = ref.name
                    val isRemote = name.startsWith("refs/remotes/")
                    val shortName = name
                        .removePrefix("refs/heads/")
                        .removePrefix("refs/remotes/")
                    GitBranchInfo(
                        name = name,
                        shortName = shortName,
                        isCurrent = name == currentFull,
                        isRemote = isRemote,
                    )
                }
                .filterNot { it.shortName.endsWith("/HEAD") }
        }
    }

    suspend fun createBranch(repoDir: File, branchName: String, checkout: Boolean = true) =
        withContext(Dispatchers.IO) {
            val cleanName = branchName.trim()
            require(cleanName.isNotBlank()) { "Branch name cannot be empty" }
            openGit(repoDir).use { git ->
                git.branchCreate()
                    .setName(cleanName)
                    .setUpstreamMode(CreateBranchCommand.SetupUpstreamMode.TRACK)
                    .call()
                if (checkout) {
                    git.checkout().setName(cleanName).call()
                }
            }
        }

    suspend fun checkoutBranch(repoDir: File, branchShortName: String) =
        withContext(Dispatchers.IO) {
            openGit(repoDir).use { git ->
                val isRemote = branchShortName.startsWith("origin/")
                if (isRemote) {
                    val localName = branchShortName.removePrefix("origin/")
                    val localExists = git.branchList().call().any {
                        it.name == "refs/heads/$localName"
                    }
                    if (localExists) {
                        git.checkout().setName(localName).call()
                    } else {
                        git.checkout()
                            .setCreateBranch(true)
                            .setName(localName)
                            .setStartPoint(branchShortName)
                            .setUpstreamMode(CreateBranchCommand.SetupUpstreamMode.TRACK)
                            .call()
                    }
                } else {
                    git.checkout().setName(branchShortName).call()
                }
            }
        }

    suspend fun updateRemoteUrl(repoDir: File, newUrl: String) = withContext(Dispatchers.IO) {
        openGit(repoDir).use { git ->
            val hasOrigin = git.repository.config.getString("remote", "origin", "url") != null
            if (newUrl.isBlank()) {
                if (hasOrigin) {
                    git.remoteRemove().setRemoteName("origin").call()
                }
            } else if (hasOrigin) {
                git.remoteSetUrl().setRemoteName("origin").setRemoteUri(URIish(newUrl.trim())).call()
            } else {
                git.remoteAdd().setName("origin").setUri(URIish(newUrl.trim())).call()
            }
        }
    }

    suspend fun listFiles(repoDir: File, subPath: String = ""): List<RepoFileEntry> =
        withContext(Dispatchers.IO) {
            val targetDir = if (subPath.isBlank()) repoDir else safeResolve(repoDir, subPath)
            if (!targetDir.exists() || !targetDir.isDirectory) return@withContext emptyList()
            val baseCanonical = repoDir.canonicalFile
            (targetDir.listFiles() ?: emptyArray())
                .filter { it.name != ".git" }
                .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
                .map { file ->
                    val rel = file.canonicalFile.relativeTo(baseCanonical).path
                        .replace(File.separatorChar, '/')
                    RepoFileEntry(
                        name = file.name,
                        relativePath = rel,
                        isDirectory = file.isDirectory,
                        sizeBytes = if (file.isFile) file.length() else 0L,
                        lastModifiedMs = file.lastModified(),
                    )
                }
        }

    suspend fun readFileText(repoDir: File, relativePath: String): String =
        withContext(Dispatchers.IO) {
            val file = safeResolve(repoDir, relativePath)
            require(file.exists() && file.isFile) { "File not found: $relativePath" }
            require(file.length() <= 1_000_000L) { "File is larger than 1 MB; binary or oversized files cannot be edited inline." }
            file.readText()
        }

    suspend fun writeFileText(repoDir: File, relativePath: String, content: String) =
        withContext(Dispatchers.IO) {
            val file = safeResolve(repoDir, relativePath)
            file.parentFile?.mkdirs()
            file.writeText(content)
        }

    suspend fun createFolder(repoDir: File, relativePath: String) =
        withContext(Dispatchers.IO) {
            val dir = safeResolve(repoDir, relativePath)
            dir.mkdirs()
        }

    suspend fun deleteEntry(repoDir: File, relativePath: String) =
        withContext(Dispatchers.IO) {
            val target = safeResolve(repoDir, relativePath)
            require(target.canonicalFile != repoDir.canonicalFile) { "Cannot delete repository root" }
            target.deleteRecursively()
        }

    private fun safeResolve(repoDir: File, relativePath: String): File {
        val clean = relativePath.trim().trimStart('/')
        require(clean.isNotEmpty()) { "Invalid path" }
        val resolved = File(repoDir, clean).canonicalFile
        val root = repoDir.canonicalFile
        require(resolved == root || resolved.path.startsWith(root.path + File.separator)) {
            "Path escapes repository root"
        }
        return resolved
    }

    private fun openGit(repoDir: File): Git {
        val gitDir = File(repoDir, ".git")
        val repository = FileRepositoryBuilder()
            .setGitDir(gitDir)
            .setWorkTree(repoDir)
            .readEnvironment()
            .findGitDir()
            .build()
        return Git(repository)
    }

    private fun buildCredentials(
        username: String,
        token: String,
    ): UsernamePasswordCredentialsProvider? {
        if (token.isBlank() && username.isBlank()) return null
        val user = username.ifBlank {
            if (token.startsWith("ghu_") || token.startsWith("gho_")) "x-access-token" else "git"
        }
        return UsernamePasswordCredentialsProvider(user, token)
    }
}
