package com.example.git

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.eclipse.jgit.api.CreateBranchCommand
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.ListBranchCommand
import org.eclipse.jgit.api.ResetCommand
import org.eclipse.jgit.api.errors.CheckoutConflictException
import org.eclipse.jgit.api.errors.RefNotAdvertisedException
import org.eclipse.jgit.diff.DiffFormatter
import org.eclipse.jgit.diff.RawTextComparator
import org.eclipse.jgit.dircache.DirCacheEntry
import org.eclipse.jgit.ignore.IgnoreNode
import org.eclipse.jgit.lib.BranchTrackingStatus
import org.eclipse.jgit.lib.Constants
import org.eclipse.jgit.lib.FileMode
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.ProgressMonitor
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.revwalk.RevCommit
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.storage.file.FileRepositoryBuilder
import org.eclipse.jgit.transport.RefSpec
import org.eclipse.jgit.transport.RemoteRefUpdate
import org.eclipse.jgit.transport.URIish
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import org.eclipse.jgit.treewalk.CanonicalTreeParser
import org.eclipse.jgit.treewalk.FileTreeIterator
import org.eclipse.jgit.treewalk.filter.PathFilter
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream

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
        onProgress: (String) -> Unit = {},
    ): GitSyncResult = withContext(Dispatchers.IO) {
        openGit(repoDir).use { git ->
            val branch = runCatching { git.repository.branch }.getOrNull() ?: "main"
            val remote = git.repository.config.getString("remote", "origin", "url").orEmpty().trim()
            if (remote.isBlank()) {
                return@withContext GitSyncResult(
                    success = false,
                    message = "No remote 'origin' configured for this repository.",
                    currentBranch = branch,
                )
            }
            if (isUnsupportedSshRemote(remote)) {
                return@withContext GitSyncResult(
                    success = false,
                    message = "SSH remote URL detected. Switch remote URL to HTTPS (https://github.com/...) in History & Config.",
                    currentBranch = branch,
                )
            }
            pullInternal(git, username, token, branch, onProgress).first
        }
    }

    private fun pullInternal(
        git: Git,
        username: String,
        token: String,
        branch: String,
        onProgress: (String) -> Unit,
    ): Pair<GitSyncResult, Boolean> {
        return try {
            val hasUpstream = git.repository.config.getString("branch", branch, "merge") != null
            val cmd = git.pull()
                .setTimeout(120)
                .setProgressMonitor(createThrottledProgressMonitor("Pulling", onProgress))
            if (!hasUpstream) {
                cmd.setRemote("origin").setRemoteBranchName(branch)
            }
            buildCredentials(username, token)?.let { cmd.setCredentialsProvider(it) }
            val result = cmd.call()
            val mergeResult = result.mergeResult
            val conflicts = mergeResult?.conflicts?.keys?.toList().orEmpty()
            if (conflicts.isNotEmpty()) {
                return GitSyncResult(
                    success = false,
                    hasConflicts = true,
                    message = "Merge conflicts in ${conflicts.size} file(s): ${conflicts.take(3).joinToString()}",
                    filesChanged = conflicts.size,
                    currentBranch = git.repository.branch ?: branch,
                ) to false
            }
            val ok = result.isSuccessful
            val mergeStatus = mergeResult?.mergeStatus
            val msg = if (ok) {
                mergeStatus?.toString() ?: "Pull completed"
            } else {
                val statusStr = mergeStatus?.toString().orEmpty()
                val failingPaths = mergeResult?.failingPaths
                if (statusStr.contains("FAILED", ignoreCase = true) && !failingPaths.isNullOrEmpty()) {
                    "Pull blocked by local changes in ${failingPaths.size} file(s). Commit or stash them first."
                } else {
                    "Pull failed: ${mergeStatus ?: "unknown error"}"
                }
            }
            GitSyncResult(
                success = ok,
                message = msg,
                currentBranch = git.repository.branch ?: branch,
            ) to false
        } catch (e: RefNotAdvertisedException) {
            GitSyncResult(
                success = true,
                message = "Remote branch '$branch' does not exist yet — ready to push.",
                currentBranch = branch,
            ) to true
        } catch (e: CheckoutConflictException) {
            val sample = e.conflictingPaths.take(3).joinToString()
            GitSyncResult(
                success = false,
                hasConflicts = true,
                message = "Local uncommitted changes conflict with remote in: $sample. Commit your changes first, then pull.",
                filesChanged = e.conflictingPaths.size,
                currentBranch = branch,
            ) to false
        } catch (e: Throwable) {
            if (isMissingRemoteBranch(e)) {
                GitSyncResult(
                    success = true,
                    message = "Remote branch '$branch' does not exist yet — ready to push.",
                    currentBranch = branch,
                ) to true
            } else {
                GitSyncResult(
                    success = false,
                    message = formatTransportError("Pull", e),
                    currentBranch = branch,
                ) to false
            }
        }
    }

    suspend fun push(
        repoDir: File,
        username: String = "",
        token: String = "",
        onProgress: (String) -> Unit = {},
    ): GitSyncResult = withContext(Dispatchers.IO) {
        openGit(repoDir).use { git ->
            pushInternal(
                git = git,
                username = username,
                token = token,
                allowRemoteMovedRetry = true,
                onProgress = onProgress,
            )
        }
    }

    private fun pushInternal(
        git: Git,
        username: String,
        token: String,
        allowRemoteMovedRetry: Boolean,
        onProgress: (String) -> Unit,
    ): GitSyncResult {
        val repo = git.repository
        val fullBranch = runCatching { repo.fullBranch }.getOrNull().orEmpty()
        val branch = runCatching { repo.branch }.getOrNull() ?: "main"
        val remote = repo.config.getString("remote", "origin", "url").orEmpty().trim()
        if (remote.isBlank()) {
            return GitSyncResult(
                success = false,
                message = "No remote 'origin' configured. Set a GitHub HTTPS URL in History & Config.",
                currentBranch = branch,
            )
        }
        if (isUnsupportedSshRemote(remote)) {
            return GitSyncResult(
                success = false,
                message = "SSH remote URL detected. Switch remote URL to HTTPS (https://github.com/...) in History & Config.",
                currentBranch = branch,
            )
        }
        if (!fullBranch.startsWith("refs/heads/")) {
            return GitSyncResult(
                success = false,
                message = "HEAD is detached. Switch to a branch (e.g., main) before pushing.",
                currentBranch = branch,
            )
        }

        tuneRepoForLargePush(repo)

        val pendingCount by lazy {
            runCatching {
                val st = git.status().call()
                st.added.size + st.changed.size + st.removed.size +
                    st.modified.size + st.missing.size + st.untracked.size + st.conflicting.size
            }.getOrDefault(0)
        }

        val headId = runCatching { repo.resolve("HEAD") }.getOrNull()
        if (headId == null) {
            val msg = if (pendingCount > 0) {
                "No commits yet — commit your $pendingCount pending change(s) first, then push."
            } else {
                "Repository has no commits yet to push."
            }
            return GitSyncResult(
                success = false,
                message = msg,
                currentBranch = branch,
            )
        }

        val refSpec = RefSpec("refs/heads/$branch:refs/heads/$branch")
        val cmd = git.push()
            .setRemote("origin")
            .setRefSpecs(refSpec)
            .setThin(true)
            .setTimeout(PUSH_TIMEOUT_SECONDS)
            .setProgressMonitor(createThrottledProgressMonitor("Pushing", onProgress))
        buildCredentials(username, token)?.let { cmd.setCredentialsProvider(it) }

        val results = try {
            cmd.call().toList()
        } catch (e: Throwable) {
            return GitSyncResult(
                success = false,
                message = formatTransportError("Push", e),
                currentBranch = branch,
            )
        }

        val updates = results.flatMap { it.remoteUpdates }
        if (updates.isEmpty()) {
            val msg = if (pendingCount > 0) {
                "Nothing pushed — commit your $pendingCount pending change(s) first."
            } else {
                "No matching branch refs were returned by origin for '$branch'."
            }
            return GitSyncResult(
                success = false,
                message = msg,
                currentBranch = branch,
            )
        }

        val failed = updates.filter {
            it.status != RemoteRefUpdate.Status.OK &&
                it.status != RemoteRefUpdate.Status.UP_TO_DATE
        }
        if (failed.isNotEmpty()) {
            val rawReason = failed.joinToString("; ") { "${it.remoteName}: ${it.status} ${it.message.orEmpty()}".trim() }
            if (allowRemoteMovedRetry && isRemoteMovedMessage(rawReason)) {
                onProgress("Remote updated — pulling latest changes before retry...")
                val (pullRes, _) = pullInternal(git, username, token, branch, onProgress)
                if (!pullRes.success) {
                    return GitSyncResult(
                        success = false,
                        hasConflicts = pullRes.hasConflicts,
                        message = "Remote '$branch' has newer commits and auto-pull stopped: ${pullRes.message}",
                        filesChanged = pullRes.filesChanged,
                        currentBranch = branch,
                    )
                }
                onProgress("Retrying push to origin/$branch...")
                return pushInternal(
                    git = git,
                    username = username,
                    token = token,
                    allowRemoteMovedRetry = false,
                    onProgress = onProgress,
                )
            }
            return GitSyncResult(
                success = false,
                message = formatPushFailureMessage(branch, rawReason),
                currentBranch = branch,
            )
        }

        val okUpdates = updates.filter { it.status == RemoteRefUpdate.Status.OK }
        if (okUpdates.isNotEmpty()) {
            ensureUpstreamTracking(repo, branch)
            val pushedHead = okUpdates.firstOrNull { it.remoteName == "refs/heads/$branch" }?.newObjectId
                ?: headId
            updateRemoteTrackingRef(repo, branch, pushedHead)
            return GitSyncResult(
                success = true,
                message = "Pushed to origin/$branch",
                filesChanged = okUpdates.size,
                currentBranch = branch,
            )
        }

        // Status is UP_TO_DATE — warn clearly if user has uncommitted changes waiting locally.
        return if (pendingCount > 0) {
            GitSyncResult(
                success = false,
                message = "Nothing uploaded — you have $pendingCount uncommitted change(s). Commit them first (or tap Commit & Push).",
                currentBranch = branch,
            )
        } else {
            ensureUpstreamTracking(repo, branch)
            GitSyncResult(
                success = true,
                message = "Everything up to date on origin/$branch",
                filesChanged = 0,
                currentBranch = branch,
            )
        }
    }

    suspend fun sync(
        repoDir: File,
        username: String = "",
        token: String = "",
        onProgress: (String) -> Unit = {},
    ): GitSyncResult = withContext(Dispatchers.IO) {
        val statusBefore = getStatusInternal(repoDir)
        if (statusBefore.remoteUrl.isBlank()) {
            return@withContext GitSyncResult(
                success = true,
                message = "Local-only repo verified (${statusBefore.totalPendingCount} local change(s))",
                currentBranch = statusBefore.currentBranch,
            )
        }
        val remoteBranchMissing: Boolean
        val pullResult = openGit(repoDir).use { git ->
            val (res, missing) = pullInternal(git, username, token, statusBefore.currentBranch, onProgress)
            remoteBranchMissing = missing
            res
        }
        if (!pullResult.success) return@withContext pullResult

        val statusAfterPull = getStatusInternal(repoDir)
        val hasLocalCommit = openGit(repoDir).use { it.repository.resolve("HEAD") != null }
        val hasTrackingRef = openGit(repoDir).use {
            it.repository.resolve("refs/remotes/origin/${statusAfterPull.currentBranch}") != null
        }

        if (hasLocalCommit && (statusAfterPull.aheadCount > 0 || remoteBranchMissing || !hasTrackingRef)) {
            return@withContext push(repoDir, username, token, onProgress)
        }
        GitSyncResult(
            success = true,
            message = if (statusAfterPull.isClean) {
                "Synced with origin/${statusAfterPull.currentBranch}"
            } else {
                "Pulled remote; ${statusAfterPull.totalPendingCount} local change(s) ready to commit & push"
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
            val computedAhead = when {
                tracking != null -> tracking.aheadCount
                remoteUrl.isNotBlank() &&
                    repo.resolve("HEAD") != null &&
                    repo.resolve("refs/remotes/origin/$branch") == null ->
                    runCatching { git.log().setMaxCount(99).call().count() }.getOrDefault(0)
                else -> 0
            }

            val (hasLfs, hasCrypt) = inspectGitAttributes(repoDir)

            return GitStatusSummary(
                currentBranch = branch,
                remoteUrl = remoteUrl,
                isClean = staged.isEmpty() && unstaged.isEmpty() && conflicts.isEmpty(),
                staged = staged,
                unstaged = unstaged,
                conflicts = conflicts,
                aheadCount = computedAhead,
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

    /**
     * Stages a known list of newly imported/modified relative paths in ONE single `.git/index` write
     * using JGit `DirCache` + `ObjectInserter` — zero full-tree re-walk and live streaming progress
     * so staging 10,000+ small files stays fast and responsive.
     * Respects `.gitignore` rules found at root or parent directories.
     */
    suspend fun stagePaths(
        repoDir: File,
        relativePaths: List<String>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Int = withContext(Dispatchers.IO) {
        if (relativePaths.isEmpty()) return@withContext 0
        val cleanPaths = relativePaths
            .asSequence()
            .map { it.replace('\\', '/').trim().trimStart('/') }
            .filter { it.isNotEmpty() && !it.startsWith(".git/") && it != ".git" }
            .distinct()
            .toList()
        if (cleanPaths.isEmpty()) return@withContext 0

        openGit(repoDir).use { git ->
            val repo = git.repository
            disableFileModeIfNeeded(repo)
            val rootCanonical = repoDir.canonicalFile
            val ignoreCache = hashMapOf<String, IgnoreNode?>()
            val total = cleanPaths.size
            var stagedCount = 0
            var processed = 0
            var lastEmitMs = 0L

            val inserter = repo.newObjectInserter()
            val dirCache = repo.lockDirCache()
            var committed = false
            try {
                val incomingSet = cleanPaths.toHashSet()
                val builder = dirCache.builder()

                for (i in 0 until dirCache.entryCount) {
                    val existing = dirCache.getEntry(i)
                    if (!incomingSet.contains(existing.pathString)) {
                        builder.add(existing)
                    }
                }

                for (rel in cleanPaths) {
                    currentCoroutineContext().ensureActive()
                    val file = File(rootCanonical, rel)
                    if (file.exists() && file.isFile && !isIgnoredByGitIgnore(rootCanonical, rel, ignoreCache)) {
                        val length = file.length()
                        val objectId = FileInputStream(file).use { fis ->
                            inserter.insert(Constants.OBJ_BLOB, length, fis)
                        }
                        val entry = DirCacheEntry(rel)
                        entry.fileMode = FileMode.REGULAR_FILE
                        entry.setLength(length)
                        entry.setLastModified(file.lastModified())
                        entry.setObjectId(objectId)
                        builder.add(entry)
                        stagedCount++
                    }
                    processed++
                    val now = System.currentTimeMillis()
                    if (processed == total || processed == 1 || (processed % 50 == 0 && now - lastEmitMs >= 140L)) {
                        lastEmitMs = now
                        onProgress(processed, total)
                    }
                }

                inserter.flush()
                committed = builder.commit()
                if (!committed) {
                    dirCache.unlock()
                }
            } catch (e: Throwable) {
                if (!committed) {
                    runCatching { dirCache.unlock() }
                }
                if (e is kotlinx.coroutines.CancellationException) throw e
                // Fall back to standard JGit wildcard add if DirCache lock/write fails
                runCatching { git.add().addFilepattern(".").call() }
                return@withContext total
            } finally {
                runCatching { inserter.close() }
            }

            if (!committed) {
                runCatching { git.add().addFilepattern(".").call() }
            }
            stagedCount
        }
    }

    private fun isIgnoredByGitIgnore(
        rootDir: File,
        relativePath: String,
        cache: MutableMap<String, IgnoreNode?>,
    ): Boolean {
        val segments = relativePath.split('/')
        var currentDirRel = ""
        for (i in 0 until segments.size) {
            val node = cache.getOrPut(currentDirRel) {
                val dir = if (currentDirRel.isEmpty()) rootDir else File(rootDir, currentDirRel)
                val ignoreFile = File(dir, ".gitignore")
                if (ignoreFile.exists() && ignoreFile.isFile) {
                    runCatching {
                        IgnoreNode().also { n ->
                            FileInputStream(ignoreFile).use { n.parse(it) }
                        }
                    }.getOrNull()
                } else {
                    null
                }
            }
            if (node != null) {
                for (endIdx in i until segments.size - 1) {
                    val dirSubPath = segments.subList(i, endIdx + 1).joinToString("/")
                    if (node.isIgnored(dirSubPath, true) == IgnoreNode.MatchResult.IGNORED) {
                        return true
                    }
                }
                val subPath = segments.subList(i, segments.size).joinToString("/")
                val match = node.isIgnored(subPath, false)
                if (match == IgnoreNode.MatchResult.IGNORED) return true
                if (match == IgnoreNode.MatchResult.NOT_IGNORED) return false
            }
            if (i < segments.size - 1) {
                currentDirRel = if (currentDirRel.isEmpty()) segments[i] else "$currentDirRel/${segments[i]}"
            }
        }
        return false
    }

    private fun disableFileModeIfNeeded(repo: Repository) {
        runCatching {
            val cfg = repo.config
            if (cfg.getBoolean("core", "filemode", true)) {
                cfg.setBoolean("core", null, "filemode", false)
                cfg.save()
            }
        }
    }

    private fun tuneRepoForLargePush(repo: Repository) {
        runCatching {
            val cfg = repo.config
            var changed = false
            if (cfg.getString("core", null, "compression") == null) {
                cfg.setInt("core", null, "compression", 1)
                changed = true
            }
            if (cfg.getString("pack", null, "threads") == null) {
                cfg.setInt("pack", null, "threads", 2)
                changed = true
            }
            if (changed) cfg.save()
        }
    }

    suspend fun stageAll(repoDir: File) = withContext(Dispatchers.IO) {
        openGit(repoDir).use { git ->
            disableFileModeIfNeeded(git.repository)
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
                val isSingleFile = !filePath.isNullOrBlank()
                val out = BoundedDiffOutputStream(if (isSingleFile) MAX_SINGLE_DIFF_BYTES else MAX_FULL_DIFF_BYTES)
                var totalDiffCount = 0
                var shownDiffCount = 0
                DiffFormatter(out).use { formatter ->
                    formatter.setRepository(repo)
                    formatter.setDiffComparator(RawTextComparator.DEFAULT)
                    formatter.isDetectRenames = isSingleFile
                    if (isSingleFile) {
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
                    totalDiffCount = diffs.size
                    if (!isSingleFile && totalDiffCount in 1..RENAME_DETECT_FILE_LIMIT) {
                        formatter.isDetectRenames = true
                    }
                    val toFormat = if (isSingleFile) diffs else diffs.take(MAX_FULL_DIFF_FILES)
                    for (entry in toFormat) {
                        if (out.truncated) break
                        formatter.format(entry)
                        shownDiffCount++
                    }
                }
                val diffText = buildString {
                    append(out.toUtf8String())
                    if (!isSingleFile && (totalDiffCount > shownDiffCount || out.truncated)) {
                        appendLine()
                        append("... Diff preview truncated (showing first $shownDiffCount of $totalDiffCount changed files, max ${MAX_FULL_DIFF_BYTES / 1024} KB). Tap an individual file to inspect it.")
                    }
                }
                if (diffText.isNotBlank()) {
                    diffText
                } else {
                    // Fallback for untracked files so user can inspect new file content
                    if (isSingleFile) {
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
                                if (length >= MAX_FULL_DIFF_BYTES) return@forEach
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
                val out = BoundedDiffOutputStream(MAX_COMMIT_DIFF_BYTES)
                var totalDiffCount = 0
                var shownDiffCount = 0
                DiffFormatter(out).use { formatter ->
                    formatter.setRepository(repo)
                    formatter.setDiffComparator(RawTextComparator.DEFAULT)
                    formatter.isDetectRenames = false
                    val reader = repo.newObjectReader()
                    reader.use {
                        val newTree = CanonicalTreeParser().apply { reset(reader, commit.tree.id) }
                        val oldTree = CanonicalTreeParser()
                        if (commit.parentCount > 0) {
                            val parent = revWalk.parseCommit(commit.getParent(0).id)
                            oldTree.reset(reader, parent.tree.id)
                        }
                        val diffs = formatter.scan(oldTree, newTree)
                        totalDiffCount = diffs.size
                        if (totalDiffCount in 1..RENAME_DETECT_FILE_LIMIT) {
                            formatter.isDetectRenames = true
                        }
                        for (entry in diffs.take(MAX_COMMIT_DIFF_FILES)) {
                            if (out.truncated) break
                            formatter.format(entry)
                            shownDiffCount++
                        }
                    }
                }
                buildString {
                    append(out.toUtf8String())
                    if (totalDiffCount > shownDiffCount || out.truncated) {
                        appendLine()
                        append("... Commit diff preview truncated (showing first $shownDiffCount of $totalDiffCount changed files, max ${MAX_COMMIT_DIFF_BYTES / 1024} KB).")
                    }
                }
            }
        }
    }

    private class BoundedDiffOutputStream(private val maxBytes: Int) : OutputStream() {
        private val buffer = ByteArrayOutputStream()
        var truncated: Boolean = false
            private set

        override fun write(b: Int) {
            if (buffer.size() >= maxBytes) {
                truncated = true
                return
            }
            buffer.write(b)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            val remaining = maxBytes - buffer.size()
            if (remaining <= 0) {
                truncated = true
                return
            }
            if (len > remaining) {
                buffer.write(b, off, remaining)
                truncated = true
            } else {
                buffer.write(b, off, len)
            }
        }

        fun toUtf8String(): String = buffer.toString(Charsets.UTF_8.name())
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

    private fun ensureUpstreamTracking(repo: Repository, branch: String) {
        runCatching {
            val cfg = repo.config
            val currentRemote = cfg.getString("branch", branch, "remote")
            val currentMerge = cfg.getString("branch", branch, "merge")
            var changed = false
            if (currentRemote.isNullOrBlank()) {
                cfg.setString("branch", branch, "remote", "origin")
                changed = true
            }
            if (currentMerge.isNullOrBlank()) {
                cfg.setString("branch", branch, "merge", "refs/heads/$branch")
                changed = true
            }
            if (cfg.getString("remote", "origin", "fetch").isNullOrBlank()) {
                cfg.setString("remote", "origin", "fetch", "+refs/heads/*:refs/remotes/origin/*")
                changed = true
            }
            if (changed) cfg.save()
        }
    }

    private fun updateRemoteTrackingRef(repo: Repository, branch: String, objectId: ObjectId?) {
        if (objectId == null || objectId == ObjectId.zeroId()) return
        runCatching {
            val refUpdate = repo.updateRef("refs/remotes/origin/$branch")
            refUpdate.setNewObjectId(objectId)
            refUpdate.forceUpdate()
        }
    }

    private fun createThrottledProgressMonitor(
        defaultPrefix: String,
        onProgress: (String) -> Unit,
    ): ProgressMonitor {
        var currentTitle = defaultPrefix
        var total = 0
        var done = 0
        var lastEmitMs = 0L

        fun emit(force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (!force && now - lastEmitMs < 150L) return
            lastEmitMs = now
            val text = if (total > 0) {
                val pct = ((done.toLong() * 100L) / total.toLong()).coerceIn(0L, 100L)
                "$currentTitle: $pct% ($done/$total)"
            } else {
                currentTitle
            }
            onProgress(text)
        }

        return object : ProgressMonitor {
            override fun start(totalTasks: Int) {}
            override fun beginTask(title: String?, totalWork: Int) {
                currentTitle = title?.takeIf { it.isNotBlank() } ?: defaultPrefix
                total = totalWork.coerceAtLeast(0)
                done = 0
                emit(force = true)
            }
            override fun update(completed: Int) {
                done += completed
                emit(force = false)
            }
            override fun endTask() {}
            override fun isCancelled(): Boolean = false
        }
    }

    private fun formatTransportError(action: String, err: Throwable): String {
        val raw = generateSequence<Throwable>(err) { it.cause }
            .mapNotNull { it.message?.takeIf { msg -> msg.isNotBlank() } }
            .lastOrNull()
            ?: err.message
            ?: "$action failed"
        val lower = raw.lowercase()
        return when {
            isAuthFailure(raw) -> "$action failed: GitHub authentication rejected. Reconnect your account or check token repo permissions."
            lower.contains("repository not found") || lower.contains("404") ->
                "$action failed: Repository not found or your token does not have access."
            lower.contains("timeout") || lower.contains("timed out") ->
                "$action timed out. Try again on a stable connection or skip large build/cache folders."
            lower.contains("unrelated histories") || lower.contains("no common ancestor") ->
                "$action failed: Local and remote branches have unrelated histories."
            else -> "$action failed: $raw"
        }
    }

    private fun formatPushFailureMessage(branch: String, rawReason: String): String {
        val lower = rawReason.lowercase()
        return when {
            lower.contains("cannot lock ref") || lower.contains("nonfastforward") || lower.contains("rejected_nonfastforward") ->
                "Push rejected: remote '$branch' has newer commits. Pull first, resolve any conflicts, then push again."
            lower.contains("protected branch") ->
                "Push rejected: '$branch' is a protected branch on GitHub."
            lower.contains("large file") || lower.contains("exceeds github's file size limit") ->
                "Push rejected: a file exceeds GitHub's 100 MB limit."
            lower.contains("workflow") && lower.contains("scope") ->
                "Push rejected: your GitHub token needs the 'workflow' permission to push .github/workflows files."
            else -> rawReason
        }
    }

    private fun buildCredentials(
        username: String,
        token: String,
    ): UsernamePasswordCredentialsProvider? {
        if (token.isBlank() && username.isBlank()) return null
        val cleanToken = token.trim()
        val user = when {
            cleanToken.startsWith("ghu_") -> "x-access-token"
            username.isNotBlank() -> username.trim()
            cleanToken.startsWith("gho_") ||
                cleanToken.startsWith("ghp_") ||
                cleanToken.startsWith("github_pat_") -> "x-access-token"
            else -> "git"
        }
        return UsernamePasswordCredentialsProvider(user, cleanToken)
    }

    companion object {
        private const val PUSH_TIMEOUT_SECONDS = 300
        private const val MAX_FULL_DIFF_BYTES = 256 * 1024
        private const val MAX_COMMIT_DIFF_BYTES = 512 * 1024
        private const val MAX_SINGLE_DIFF_BYTES = 512 * 1024
        private const val MAX_FULL_DIFF_FILES = 40
        private const val MAX_COMMIT_DIFF_FILES = 60
        private const val RENAME_DETECT_FILE_LIMIT = 100

        fun isUnsupportedSshRemote(url: String): Boolean {
            val trimmed = url.trim().lowercase()
            return trimmed.startsWith("git@") || trimmed.startsWith("ssh://")
        }

        fun isRemoteMovedMessage(message: String): Boolean {
            val lower = message.lowercase()
            return lower.contains("cannot lock ref") ||
                lower.contains("nonfastforward") ||
                lower.contains("rejected_nonfastforward") ||
                lower.contains("rejected_remote_changed") ||
                lower.contains("fetch first") ||
                lower.contains("tip of your current branch is behind")
        }

        fun isMissingRemoteBranch(error: Throwable): Boolean {
            if (error is RefNotAdvertisedException) return true
            val msg = generateSequence<Throwable>(error) { it.cause }
                .mapNotNull { it.message }
                .joinToString(" ")
                .lowercase()
            return msg.contains("couldn't find remote ref") ||
                msg.contains("remote ref does not exist") ||
                msg.contains("does not advertise ref") ||
                msg.contains("remote does not have ref")
        }

        fun isAuthFailure(messageOrError: String): Boolean {
            val lower = messageOrError.lowercase()
            return lower.contains("not authorized") ||
                lower.contains("authentication failed") ||
                lower.contains("authentication rejected") ||
                lower.contains("authentication not supported") ||
                lower.contains("invalid username or password") ||
                lower.contains("could not read password") ||
                lower.contains("http 401") ||
                lower.contains("http 403") ||
                lower.contains("401 unauthorized") ||
                lower.contains("403 forbidden") ||
                lower.contains("bad credentials")
        }
    }
}
