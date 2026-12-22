package com.example.sync

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@Serializable
data class MirrorFileSnapshot(
    val sha256: String,
    val sizeBytes: Long,
    val safLastModifiedMs: Long = 0L,
    val repoLastModifiedMs: Long = 0L,
)

@Serializable
data class FolderMirrorState(
    val files: Map<String, MirrorFileSnapshot> = emptyMap(),
    val lastSyncedAt: Long = 0L,
)

data class FolderSyncSummary(
    val copiedToRepo: Int = 0,
    val deletedFromRepo: Int = 0,
    val copiedToFolder: Int = 0,
    val deletedFromFolder: Int = 0,
) {
    val totalChanges: Int
        get() = copiedToRepo + deletedFromRepo + copiedToFolder + deletedFromFolder
}

data class FolderCleanCloneSummary(
    val deletedItems: Int = 0,
    val deleteErrors: Int = 0,
    val filesWritten: Int = 0,
    val writeErrors: Int = 0,
)

data class ImportResult(
    val filesCopied: Int = 0,
    val foldersCreated: Int = 0,
    val bytesCopied: Long = 0L,
    val skippedFiles: Int = 0,
    val errors: Int = 0,
    val copiedPaths: List<String> = emptyList(),
)

data class ImportProgress(
    val copied: Int = 0,
    val totalDiscovered: Int = 0,
    val bytesCopied: Long = 0L,
    val isScanning: Boolean = false,
    val currentName: String = "",
)

private data class SafDocEntry(
    val documentId: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val mimeType: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long = 0L,
)

/**
 * Bridges user-selected Android Storage Access Framework (SAF) folder/file URIs
 * (`OpenDocumentTree` / `OpenMultipleDocuments`) with a local Git repository working tree.
 * Uses bulk DocumentsContract cursor queries, buffered streaming IO, and bounded concurrency
 * so large projects import fast without loading whole files into RAM.
 * Requires zero broad storage permissions.
 */
class LocalFolderBridge(private val context: Context) {
    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
    }

    fun resolveFolderDisplayName(treeUri: Uri): String {
        val resolver = context.contentResolver
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull().orEmpty()
        if (rootDocId.isNotBlank()) {
            runCatching {
                val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
                resolver.query(
                    docUri,
                    arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val name = cursor.getString(0)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return rootDocId.substringAfterLast(':').substringAfterLast('/').ifBlank { "Selected Folder" }
    }

    fun resolveDocumentDisplayName(uri: Uri): String {
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val name = cursor.getString(0)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        return uri.lastPathSegment
            ?.substringAfterLast(':')
            ?.substringAfterLast('/')
            ?.ifBlank { "imported_file" }
            ?: "imported_file"
    }

    /**
     * Fast GitHub Desktop-style import of one or more picked files into `repoDir/targetSubPath`.
     * Uses a fixed worker pool with reused 32 KB buffers (near-zero GC pressure even for 10,000+ small files).
     */
    suspend fun importFilesToRepo(
        uris: List<Uri>,
        repoDir: File,
        targetSubPath: String,
        onProgress: (ImportProgress) -> Unit = {},
    ): ImportResult = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext ImportResult()
        val total = uris.size
        val rootCanonical = repoDir.canonicalFile
        val basePrefix = targetSubPath.trim().trim('/')
        val copied = AtomicInteger(0)
        val bytes = AtomicLong(0L)
        val errors = AtomicInteger(0)
        val doneCount = AtomicInteger(0)
        val lastReportMs = AtomicLong(0L)
        val nextIndex = AtomicInteger(0)
        val createdDirs = ConcurrentHashMap.newKeySet<String>()
        val copiedPaths = ConcurrentLinkedQueue<String>()
        val workerCount = PARALLEL_COPY_WORKERS.coerceAtMost(total)

        onProgress(ImportProgress(copied = 0, totalDiscovered = total, bytesCopied = 0L, isScanning = false))

        coroutineScope {
            repeat(workerCount) {
                launch(Dispatchers.IO) {
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val idx = nextIndex.getAndIncrement()
                        if (idx >= total) break
                        val uri = uris[idx]
                        val rawName = sanitizeSegment(resolveDocumentDisplayName(uri))
                        if (rawName.isBlank() || rawName == ".git") {
                            errors.incrementAndGet()
                        } else {
                            val relPath = if (basePrefix.isEmpty()) rawName else "$basePrefix/$rawName"
                            val ok = runCatching {
                                val dest = resolveUnderRoot(rootCanonical, relPath)
                                ensureParentDirCached(dest, createdDirs)
                                val written = copyUriToFileFast(uri, dest, buffer)
                                bytes.addAndGet(written)
                                copied.incrementAndGet()
                                copiedPaths.add(relPath)
                                true
                            }.getOrDefault(false)
                            if (!ok) errors.incrementAndGet()
                        }

                        val done = doneCount.incrementAndGet()
                        val now = System.currentTimeMillis()
                        val prev = lastReportMs.get()
                        if (done == total || done == 1 || now - prev >= PROGRESS_THROTTLE_MS) {
                            if (lastReportMs.compareAndSet(prev, now) || done == total) {
                                onProgress(
                                    ImportProgress(
                                        copied = copied.get(),
                                        totalDiscovered = total,
                                        bytesCopied = bytes.get(),
                                        isScanning = false,
                                        currentName = rawName,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }

        ImportResult(
            filesCopied = copied.get(),
            foldersCreated = 0,
            bytesCopied = bytes.get(),
            errors = errors.get(),
            copiedPaths = copiedPaths.toList(),
        )
    }

    /**
     * Streaming GitHub Desktop-style bulk import of an entire SAF folder tree into `repoDir/targetSubPath`.
     * Scans subdirectories concurrently with BFS while copy workers IMMEDIATELY stream files to disk
     * (no waiting for the full 10,000-file scan to finish first, zero coroutine bloat, reused 32 KB buffers).
     * Always skips `.git` to protect repository metadata; optionally skips heavy build/cache folders.
     */
    suspend fun importFolderToRepo(
        treeUri: Uri,
        repoDir: File,
        targetSubPath: String,
        includeRootFolderName: Boolean,
        skipHeavyBuildDirs: Boolean,
        onProgress: (ImportProgress) -> Unit = {},
    ): ImportResult = withContext(Dispatchers.IO) {
        val skippedDirs = if (skipHeavyBuildDirs) HEAVY_BUILD_DIRS else emptySet()
        val rootCanonical = repoDir.canonicalFile
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val folderPrefix = buildList {
            val sub = targetSubPath.trim().trim('/')
            if (sub.isNotEmpty()) add(sub)
            if (includeRootFolderName) {
                val rootName = sanitizeSegment(resolveFolderDisplayName(treeUri))
                if (rootName.isNotBlank() && rootName != ".git") add(rootName)
            }
        }.joinToString("/")

        val dirChannel = Channel<Pair<String, String>>(Channel.UNLIMITED)
        val fileChannel = Channel<SafDocEntry>(Channel.UNLIMITED)
        val pendingDirs = AtomicInteger(1)
        val scanningActive = AtomicBoolean(true)
        val discoveredFiles = AtomicInteger(0)
        val foldersCreated = AtomicInteger(0)
        val copied = AtomicInteger(0)
        val bytes = AtomicLong(0L)
        val errors = AtomicInteger(0)
        val lastReportMs = AtomicLong(0L)
        val createdDirs = ConcurrentHashMap.newKeySet<String>()
        val copiedPaths = ConcurrentLinkedQueue<String>()
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )

        fun maybeEmitProgress(currentName: String, force: Boolean = false) {
            val now = System.currentTimeMillis()
            val prev = lastReportMs.get()
            if (!force && now - prev < PROGRESS_THROTTLE_MS) return
            if (force || lastReportMs.compareAndSet(prev, now)) {
                onProgress(
                    ImportProgress(
                        copied = copied.get(),
                        totalDiscovered = discoveredFiles.get(),
                        bytesCopied = bytes.get(),
                        isScanning = scanningActive.get(),
                        currentName = currentName,
                    ),
                )
            }
        }

        maybeEmitProgress("Starting scan...", force = true)
        dirChannel.trySend(rootDocId to "")

        try {
            coroutineScope {
                // Parallel BFS directory scanners
                val scanners = List(PARALLEL_SCAN_WORKERS) {
                    launch(Dispatchers.IO) {
                        for ((parentDocId, prefix) in dirChannel) {
                            currentCoroutineContext().ensureActive()
                            try {
                                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
                                runCatching {
                                    context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                                        val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                                        val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                                        val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                                        val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                                        if (idIdx < 0 || nameIdx < 0 || mimeIdx < 0) return@use

                                        while (cursor.moveToNext()) {
                                            currentCoroutineContext().ensureActive()
                                            val docId = cursor.getString(idIdx) ?: continue
                                            val rawName = cursor.getString(nameIdx) ?: continue
                                            if (rawName == ".git") continue
                                            val mime = cursor.getString(mimeIdx).orEmpty()
                                            val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                                            val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                                            if (isDir && skippedDirs.contains(rawName)) continue

                                            val safeName = sanitizeSegment(rawName)
                                            if (safeName.isBlank() || safeName == "." || safeName == "..") continue
                                            val innerRel = if (prefix.isEmpty()) safeName else "$prefix/$safeName"
                                            val destRel = if (folderPrefix.isEmpty()) innerRel else "$folderPrefix/$innerRel"

                                            if (isDir) {
                                                val dir = resolveUnderRoot(rootCanonical, destRel)
                                                if (createdDirs.add(dir.path)) {
                                                    runCatching {
                                                        if (!dir.exists() && dir.mkdirs()) {
                                                            foldersCreated.incrementAndGet()
                                                        }
                                                    }
                                                }
                                                pendingDirs.incrementAndGet()
                                                dirChannel.trySend(docId to innerRel)
                                            } else {
                                                discoveredFiles.incrementAndGet()
                                                fileChannel.trySend(SafDocEntry(docId, destRel, false, mime, size))
                                            }
                                        }
                                    }
                                }
                                maybeEmitProgress(prefix.ifEmpty { "root" })
                            } finally {
                                if (pendingDirs.decrementAndGet() == 0) {
                                    scanningActive.set(false)
                                    dirChannel.close()
                                    fileChannel.close()
                                }
                            }
                        }
                    }
                }

                // Fixed copy worker pool draining discovered files immediately while scan runs
                val copiers = List(PARALLEL_COPY_WORKERS) {
                    launch(Dispatchers.IO) {
                        val buffer = ByteArray(COPY_BUFFER_BYTES)
                        for (entry in fileChannel) {
                            currentCoroutineContext().ensureActive()
                            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, entry.documentId)
                            val ok = runCatching {
                                val dest = resolveUnderRoot(rootCanonical, entry.relativePath)
                                ensureParentDirCached(dest, createdDirs)
                                val written = copyUriToFileFast(docUri, dest, buffer)
                                bytes.addAndGet(written)
                                copied.incrementAndGet()
                                copiedPaths.add(entry.relativePath)
                                true
                            }.getOrDefault(false)
                            if (!ok) errors.incrementAndGet()
                            maybeEmitProgress(entry.relativePath.substringAfterLast('/'))
                        }
                    }
                }

                scanners.forEach { it.join() }
                copiers.forEach { it.join() }
            }
        } finally {
            dirChannel.close()
            fileChannel.close()
        }

        maybeEmitProgress("Done", force = true)
        ImportResult(
            filesCopied = copied.get(),
            foldersCreated = foldersCreated.get(),
            bytesCopied = bytes.get(),
            errors = errors.get(),
            copiedPaths = copiedPaths.toList(),
        )
    }

    /**
     * Clean first-setup mirror (GitSync-style):
     * 1. Deletes every file and subfolder directly inside the user-selected SAF folder.
     * 2. Copies the repository working tree into the clean folder in a single streaming pass,
     *    computing SHA-256 while writing and recording per-file timestamps so future syncs are
     *    both fast and accurate.
     */
    suspend fun clearAndCloneRepoToFolder(
        treeUri: Uri,
        repoDir: File,
        onProgress: (String) -> Unit = {},
    ): FolderCleanCloneSummary = withContext(Dispatchers.IO) {
        val (deletedItems, deleteErrors) = clearSafFolderContents(treeUri, onProgress)

        val repoFiles = listRepoFiles(repoDir)
        val total = repoFiles.size
        val dirCache = ConcurrentHashMap<String, String>()
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        dirCache[""] = rootDocId

        // Pre-create all needed parent directories sequentially in depth order
        // so parallel file writers never race to create the same directory.
        val uniqueDirs = repoFiles.keys
            .mapNotNull { rel ->
                val idx = rel.lastIndexOf('/')
                if (idx > 0) rel.substring(0, idx) else null
            }
            .flatMap { dirPath ->
                val parts = dirPath.split('/')
                parts.indices.map { depth -> parts.take(depth + 1).joinToString("/") }
            }
            .distinct()
            .sortedBy { it.count { ch -> ch == '/' } }

        val canAssumeEmpty = deleteErrors == 0
        var createdDirs = 0
        var lastReportMs = 0L
        for (dirRel in uniqueDirs) {
            currentCoroutineContext().ensureActive()
            val parentRel = dirRel.substringBeforeLast('/', "")
            val segment = dirRel.substringAfterLast('/')
            if (segment.isBlank()) continue
            val parentDocId = dirCache[parentRel] ?: runCatching {
                ensureSafDirectory(treeUri, parentRel.split('/').filter { it.isNotBlank() }, dirCache)
            }.getOrNull() ?: continue

            val dirDocId = runCatching {
                if (canAssumeEmpty) {
                    val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
                    val created = DocumentsContract.createDocument(
                        context.contentResolver,
                        parentUri,
                        DocumentsContract.Document.MIME_TYPE_DIR,
                        segment,
                    ) ?: error("Failed to create folder $segment")
                    DocumentsContract.getDocumentId(created)
                } else {
                    ensureSafDirectory(treeUri, dirRel.split('/').filter { it.isNotBlank() }, dirCache)
                }
            }.getOrNull()
            if (dirDocId != null) {
                dirCache[dirRel] = dirDocId
            }
            createdDirs++
            val now = System.currentTimeMillis()
            if (createdDirs == 1 || createdDirs == uniqueDirs.size || now - lastReportMs >= PROGRESS_THROTTLE_MS) {
                lastReportMs = now
                onProgress("Creating folders ($createdDirs/${uniqueDirs.size})...")
            }
        }

        // Stream-copy all working-tree files in parallel while hashing in the same single pass
        val entries = repoFiles.entries.toList()
        val nextIndex = AtomicInteger(0)
        val writtenCount = AtomicInteger(0)
        val errorCount = AtomicInteger(0)
        val doneCount = AtomicInteger(0)
        val lastFileReportMs = AtomicLong(0L)
        val snapshotMap = ConcurrentHashMap<String, MirrorFileSnapshot>()
        val workerCount = COPY_TO_SAF_WORKERS.coerceAtMost(total.coerceAtLeast(1))

        if (total > 0) {
            onProgress("Cloning 0/$total files to folder...")
            coroutineScope {
                repeat(workerCount) {
                    launch(Dispatchers.IO) {
                        val buffer = ByteArray(COPY_BUFFER_BYTES)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val idx = nextIndex.getAndIncrement()
                            if (idx >= total) break
                            val (relPath, repoFile) = entries[idx]
                            val ok = runCatching {
                                val parentRel = relPath.substringBeforeLast('/', "")
                                val fileName = relPath.substringAfterLast('/')
                                val parentDocId = dirCache[parentRel]
                                    ?: error("Missing folder for $relPath")
                                val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
                                val mime = guessMimeType(fileName)
                                var targetUri = DocumentsContract.createDocument(
                                    context.contentResolver,
                                    parentUri,
                                    mime,
                                    fileName,
                                ) ?: error("Failed to create $fileName")

                                val createdName = queryDisplayName(targetUri)
                                if (createdName != null && createdName != fileName) {
                                    targetUri = runCatching {
                                        DocumentsContract.renameDocument(context.contentResolver, targetUri, fileName)
                                    }.getOrNull() ?: targetUri
                                }

                                val repoMtime = repoFile.lastModified()
                                val repoSize = repoFile.length()
                                val sha256 = copyFileToUriWithSha256(repoFile, targetUri, buffer)
                                val safMtime = queryLastModified(targetUri)
                                snapshotMap[relPath] = MirrorFileSnapshot(
                                    sha256 = sha256,
                                    sizeBytes = repoSize,
                                    safLastModifiedMs = safMtime,
                                    repoLastModifiedMs = repoMtime,
                                )
                                writtenCount.incrementAndGet()
                                true
                            }.getOrDefault(false)
                            if (!ok) errorCount.incrementAndGet()

                            val done = doneCount.incrementAndGet()
                            val now = System.currentTimeMillis()
                            val prev = lastFileReportMs.get()
                            if (done == 1 || done == total || now - prev >= PROGRESS_THROTTLE_MS) {
                                if (lastFileReportMs.compareAndSet(prev, now) || done == total) {
                                    onProgress("Cloning $done/$total files to folder...")
                                }
                            }
                        }
                    }
                }
            }
        }

        saveMirrorState(
            repoDir,
            FolderMirrorState(
                files = snapshotMap.toMap(),
                lastSyncedAt = System.currentTimeMillis(),
            ),
        )

        FolderCleanCloneSummary(
            deletedItems = deletedItems,
            deleteErrors = deleteErrors,
            filesWritten = writtenCount.get(),
            writeErrors = errorCount.get(),
        )
    }

    private suspend fun clearSafFolderContents(
        treeUri: Uri,
        onProgress: (String) -> Unit,
    ): Pair<Int, Int> {
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, rootDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val topLevel = mutableListOf<Triple<String, String, Boolean>>()
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
            if (idIdx < 0 || nameIdx < 0) return@use
            while (cursor.moveToNext()) {
                val docId = cursor.getString(idIdx) ?: continue
                val name = cursor.getString(nameIdx).orEmpty()
                val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                topLevel.add(Triple(docId, name, mime == DocumentsContract.Document.MIME_TYPE_DIR))
            }
        }
        if (topLevel.isEmpty()) return 0 to 0

        val total = topLevel.size
        val nextIndex = AtomicInteger(0)
        val deleted = AtomicInteger(0)
        val failed = AtomicInteger(0)
        val done = AtomicInteger(0)
        val lastReportMs = AtomicLong(0L)
        val workerCount = COPY_TO_SAF_WORKERS.coerceAtMost(total)

        onProgress("Clearing selected folder (0/$total)...")
        coroutineScope {
            repeat(workerCount) {
                launch(Dispatchers.IO) {
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val idx = nextIndex.getAndIncrement()
                        if (idx >= total) break
                        val (docId, _, isDir) = topLevel[idx]
                        val ok = deleteSafDocumentRecursive(treeUri, docId, isDir)
                        if (ok) deleted.incrementAndGet() else failed.incrementAndGet()

                        val completed = done.incrementAndGet()
                        val now = System.currentTimeMillis()
                        val prev = lastReportMs.get()
                        if (completed == 1 || completed == total || now - prev >= PROGRESS_THROTTLE_MS) {
                            if (lastReportMs.compareAndSet(prev, now) || completed == total) {
                                onProgress("Clearing selected folder ($completed/$total)...")
                            }
                        }
                    }
                }
            }
        }
        return deleted.get() to failed.get()
    }

    private fun deleteSafDocumentRecursive(treeUri: Uri, docId: String, isDir: Boolean): Boolean {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        val directDeleted = runCatching {
            DocumentsContract.deleteDocument(context.contentResolver, docUri)
        }.getOrDefault(false)
        if (directDeleted) return true
        if (!isDir) return false

        // Fallback for storage providers that refuse deleting a non-empty directory
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        val children = mutableListOf<Pair<String, Boolean>>()
        runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                if (idIdx < 0) return@use
                while (cursor.moveToNext()) {
                    val childId = cursor.getString(idIdx) ?: continue
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                    children.add(childId to (mime == DocumentsContract.Document.MIME_TYPE_DIR))
                }
            }
        }
        for ((childId, childIsDir) in children) {
            deleteSafDocumentRecursive(treeUri, childId, childIsDir)
        }
        return runCatching {
            DocumentsContract.deleteDocument(context.contentResolver, docUri)
        }.getOrDefault(false)
    }

    /**
     * Step 1 (Before git pull):
     * Mirrors edits, additions, and deletions made in the user's phone storage folder
     * into the local Git working tree using streaming IO & SHA-256.
     */
    suspend fun syncFolderToRepo(
        treeUri: Uri,
        repoDir: File,
        onProgress: (String) -> Unit = {},
    ): FolderSyncSummary =
        withContext(Dispatchers.IO) {
            val previousState = loadMirrorState(repoDir)
            val safeSyncedAt = (previousState.lastSyncedAt - MTIME_SAFETY_WINDOW_MS).coerceAtLeast(0L)
            onProgress("Scanning linked folder...")
            val safFiles = listSafTreeEntriesParallel(treeUri, onProgress)
                .filterValues { !it.isDirectory }
            val repoFiles = listRepoFiles(repoDir)

            var copiedToRepo = 0
            var deletedFromRepo = 0
            var checked = 0
            val total = safFiles.size
            var lastReportMs = 0L

            // 1. Copy new or changed files from SAF folder -> Git working tree
            for ((relPath, safEntry) in safFiles) {
                currentCoroutineContext().ensureActive()
                checked++
                val now = System.currentTimeMillis()
                if (checked == 1 || checked == total || now - lastReportMs >= PROGRESS_THROTTLE_MS) {
                    lastReportMs = now
                    onProgress("Checking folder $checked/$total...")
                }

                runCatching {
                    // Skip stray '<name>.<ext>.txt' SAF artifacts when '<name>.<ext>' is already tracked in repo
                    if (relPath.endsWith(".txt", ignoreCase = true) && !repoFiles.containsKey(relPath)) {
                        val baseWithoutTxt = relPath.removeSuffix(".txt")
                        if (baseWithoutTxt.contains('.') && repoFiles.containsKey(baseWithoutTxt)) {
                            return@runCatching
                        }
                    }
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, safEntry.documentId)
                    val repoFile = safeResolve(repoDir, relPath)
                    val prev = previousState.files[relPath]

                    // Fast path: unchanged since last sync based on size + exact SAF mtime (or legacy safety window)
                    val mtimeUnchanged = when {
                        prev == null || safEntry.lastModifiedMs <= 0L -> false
                        prev.safLastModifiedMs > 0L -> safEntry.lastModifiedMs == prev.safLastModifiedMs
                        else -> safeSyncedAt > 0L && safEntry.lastModifiedMs <= safeSyncedAt
                    }
                    if (prev != null &&
                        repoFile.exists() &&
                        repoFile.isFile &&
                        safEntry.sizeBytes >= 0L &&
                        safEntry.sizeBytes == prev.sizeBytes &&
                        repoFile.length() == prev.sizeBytes &&
                        mtimeUnchanged
                    ) {
                        return@runCatching
                    }

                    // Fast path: if file doesn't exist in repo yet, stream-copy directly with zero hashing overhead
                    if (!repoFile.exists() && prev == null) {
                        repoFile.parentFile?.mkdirs()
                        copyUriToFile(docUri, repoFile)
                        copiedToRepo++
                        return@runCatching
                    }

                    val safHash = sha256Uri(docUri) ?: return@runCatching
                    val repoHash = if (repoFile.exists() && repoFile.isFile) {
                        sha256File(repoFile)
                    } else {
                        null
                    }

                    val folderChangedSinceLastSync = prev == null || prev.sha256 != safHash
                    if (folderChangedSinceLastSync && repoHash != safHash) {
                        repoFile.parentFile?.mkdirs()
                        copyUriToFile(docUri, repoFile)
                        copiedToRepo++
                    }
                }
            }

            // 2. Delete files in Git working tree that were deleted from the SAF folder
            for ((relPath, prevSnap) in previousState.files) {
                currentCoroutineContext().ensureActive()
                if (!safFiles.containsKey(relPath)) {
                    val repoFile = repoFiles[relPath]
                    if (repoFile != null && repoFile.exists()) {
                        val currentRepoHash = sha256File(repoFile)
                        if (currentRepoHash == prevSnap.sha256) {
                            repoFile.delete()
                            deletedFromRepo++
                        }
                    }
                }
            }

            FolderSyncSummary(
                copiedToRepo = copiedToRepo,
                deletedFromRepo = deletedFromRepo,
            )
        }

    /**
     * Step 2 (After git pull / clone):
     * Mirrors new/updated/deleted files from the Git working tree back to the phone folder
     * and records the unified mirror snapshot in `.git/gitnconnect_mirror.json`.
     */
    suspend fun syncRepoToFolder(
        treeUri: Uri,
        repoDir: File,
        onProgress: (String) -> Unit = {},
    ): FolderSyncSummary =
        withContext(Dispatchers.IO) {
            val previousState = loadMirrorState(repoDir)
            val safeSyncedAt = (previousState.lastSyncedAt - MTIME_SAFETY_WINDOW_MS).coerceAtLeast(0L)
            onProgress("Scanning linked folder...")
            val safEntries = listSafTreeEntriesParallel(treeUri, onProgress)
            val safFiles = safEntries.filterValues { !it.isDirectory }
            val repoFiles = listRepoFiles(repoDir)

            var copiedToFolder = 0
            var deletedFromFolder = 0
            var processed = 0
            val total = repoFiles.size
            var lastReportMs = 0L
            val nextSnapshot = linkedMapOf<String, MirrorFileSnapshot>()
            val dirCache = hashMapOf<String, String>()
            dirCache[""] = DocumentsContract.getTreeDocumentId(treeUri)

            // 1. Copy repo files -> SAF folder if new or changed (and repair stray *.ext.txt duplicates)
            for ((relPath, repoFile) in repoFiles) {
                currentCoroutineContext().ensureActive()
                processed++
                val now = System.currentTimeMillis()
                if (processed == 1 || processed == total || now - lastReportMs >= PROGRESS_THROTTLE_MS) {
                    lastReportMs = now
                    onProgress("Mirroring $processed/$total to folder...")
                }

                runCatching {
                    val repoSize = repoFile.length()
                    val repoMtime = repoFile.lastModified()
                    val existingSaf = safFiles[relPath]
                    val prev = previousState.files[relPath]

                    val safMtimeUnchanged = when {
                        existingSaf == null || prev == null || existingSaf.lastModifiedMs <= 0L -> false
                        prev.safLastModifiedMs > 0L -> existingSaf.lastModifiedMs == prev.safLastModifiedMs
                        else -> safeSyncedAt > 0L && existingSaf.lastModifiedMs <= safeSyncedAt
                    }
                    val repoMtimeUnchanged = when {
                        prev == null || repoMtime <= 0L -> false
                        prev.repoLastModifiedMs > 0L -> repoMtime == prev.repoLastModifiedMs
                        else -> safeSyncedAt > 0L && repoMtime <= safeSyncedAt
                    }

                    // Fast path: reuse snapshot and skip re-hashing when both sides are unchanged since last sync
                    if (existingSaf != null &&
                        prev != null &&
                        existingSaf.sizeBytes >= 0L &&
                        existingSaf.sizeBytes == repoSize &&
                        repoSize == prev.sizeBytes &&
                        safMtimeUnchanged &&
                        repoMtimeUnchanged
                    ) {
                        nextSnapshot[relPath] = prev
                        return@runCatching
                    }

                    val repoHash = sha256File(repoFile)

                    if (existingSaf == null) {
                        val strayTxtPath = "$relPath.txt"
                        val straySaf = if (!repoFiles.containsKey(strayTxtPath) && relPath.contains('.')) {
                            safFiles[strayTxtPath]
                        } else null

                        if (straySaf != null) {
                            val strayUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, straySaf.documentId)
                            val renamedUri = runCatching {
                                DocumentsContract.renameDocument(
                                    context.contentResolver,
                                    strayUri,
                                    relPath.substringAfterLast('/'),
                                )
                            }.getOrNull()
                            if (renamedUri != null) {
                                copyFileToUri(repoFile, renamedUri)
                                nextSnapshot[relPath] = MirrorFileSnapshot(
                                    sha256 = repoHash,
                                    sizeBytes = repoSize,
                                    safLastModifiedMs = queryLastModified(renamedUri),
                                    repoLastModifiedMs = repoMtime,
                                )
                                copiedToFolder++
                                return@runCatching
                            } else {
                                runCatching { DocumentsContract.deleteDocument(context.contentResolver, strayUri) }
                            }
                        }

                        val writtenUri = writeSafFile(treeUri, relPath, repoFile, dirCache)
                        nextSnapshot[relPath] = MirrorFileSnapshot(
                            sha256 = repoHash,
                            sizeBytes = repoSize,
                            safLastModifiedMs = writtenUri?.let(::queryLastModified) ?: 0L,
                            repoLastModifiedMs = repoMtime,
                        )
                        copiedToFolder++
                    } else {
                        val safUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, existingSaf.documentId)
                        val safHash = sha256Uri(safUri)
                        val finalSafMtime = if (safHash != repoHash) {
                            copyFileToUri(repoFile, safUri)
                            copiedToFolder++
                            queryLastModified(safUri)
                        } else {
                            existingSaf.lastModifiedMs
                        }
                        nextSnapshot[relPath] = MirrorFileSnapshot(
                            sha256 = repoHash,
                            sizeBytes = repoSize,
                            safLastModifiedMs = finalSafMtime,
                            repoLastModifiedMs = repoMtime,
                        )
                    }
                }
            }

            // 2. Delete files from SAF folder that were removed in the repo since last sync
            for (relPath in previousState.files.keys) {
                currentCoroutineContext().ensureActive()
                if (!repoFiles.containsKey(relPath)) {
                    val existingSaf = safFiles[relPath]
                    if (existingSaf != null) {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, existingSaf.documentId)
                        val deleted = runCatching {
                            DocumentsContract.deleteDocument(context.contentResolver, docUri)
                        }.getOrDefault(false)
                        if (deleted) deletedFromFolder++
                    }
                }
            }

            saveMirrorState(
                repoDir,
                FolderMirrorState(files = nextSnapshot, lastSyncedAt = System.currentTimeMillis()),
            )

            FolderSyncSummary(
                copiedToFolder = copiedToFolder,
                deletedFromFolder = deletedFromFolder,
            )
        }

    private fun copyUriToFileFast(srcUri: Uri, destFile: File, buffer: ByteArray): Long {
        val input = context.contentResolver.openInputStream(srcUri)
            ?: error("Unable to open selected file")
        return input.use { rawIn ->
            FileOutputStream(destFile).use { rawOut ->
                var total = 0L
                while (true) {
                    val read = rawIn.read(buffer)
                    if (read == -1) break
                    rawOut.write(buffer, 0, read)
                    total += read
                }
                total
            }
        }
    }

    private fun resolveUnderRoot(rootCanonical: File, relativePath: String): File {
        val clean = relativePath.trim().trimStart('/')
        require(clean.isNotEmpty() && !clean.contains('\u0000')) { "Invalid path" }
        val parts = clean.split('/')
        require(parts.none { it == ".." || it == "." }) { "Invalid path traversal" }
        return File(rootCanonical, clean)
    }

    private fun ensureParentDirCached(destFile: File, createdDirs: MutableSet<String>) {
        val parent = destFile.parentFile ?: return
        val path = parent.path
        if (createdDirs.add(path)) {
            if (!parent.exists()) parent.mkdirs()
        }
    }

    private fun copyUriToFile(srcUri: Uri, destFile: File): Long {
        val input = context.contentResolver.openInputStream(srcUri)
            ?: error("Unable to open selected file")
        return input.use { rawIn ->
            BufferedInputStream(rawIn, IO_BUFFER_BYTES).use { bufIn ->
                BufferedOutputStream(FileOutputStream(destFile), IO_BUFFER_BYTES).use { bufOut ->
                    copyBuffered(bufIn, bufOut)
                }
            }
        }
    }

    private fun copyFileToUri(srcFile: File, destUri: Uri): Long {
        val out = runCatching {
            context.contentResolver.openOutputStream(destUri, "wt")
        }.getOrNull() ?: context.contentResolver.openOutputStream(destUri, "w")
            ?: error("Unable to write to SAF file")
        return out.use { rawOut ->
            BufferedOutputStream(rawOut, IO_BUFFER_BYTES).use { bufOut ->
                BufferedInputStream(FileInputStream(srcFile), IO_BUFFER_BYTES).use { bufIn ->
                    copyBuffered(bufIn, bufOut)
                }
            }
        }
    }

    private fun copyFileToUriWithSha256(srcFile: File, destUri: Uri, buffer: ByteArray): String {
        val out = runCatching {
            context.contentResolver.openOutputStream(destUri, "wt")
        }.getOrNull() ?: context.contentResolver.openOutputStream(destUri, "w")
            ?: error("Unable to write to SAF file")
        val digest = MessageDigest.getInstance("SHA-256")
        out.use { rawOut ->
            BufferedOutputStream(rawOut, IO_BUFFER_BYTES).use { bufOut ->
                FileInputStream(srcFile).use { rawIn ->
                    while (true) {
                        val read = rawIn.read(buffer)
                        if (read == -1) break
                        bufOut.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                    }
                    bufOut.flush()
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun copyBuffered(input: InputStream, output: BufferedOutputStream): Long {
        val buffer = ByteArray(IO_BUFFER_BYTES)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            output.write(buffer, 0, read)
            total += read
        }
        output.flush()
        return total
    }

    private suspend fun listSafTreeEntriesParallel(
        treeUri: Uri,
        onProgress: (String) -> Unit = {},
    ): Map<String, SafDocEntry> = coroutineScope {
        val result = ConcurrentHashMap<String, SafDocEntry>()
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val dirChannel = Channel<Pair<String, String>>(Channel.UNLIMITED)
        val pendingDirs = AtomicInteger(1)
        val discovered = AtomicInteger(0)
        val lastReportMs = AtomicLong(0L)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )

        dirChannel.trySend(rootDocId to "")

        try {
            val scanners = List(PARALLEL_SCAN_WORKERS) {
                launch(Dispatchers.IO) {
                    for ((parentDocId, prefix) in dirChannel) {
                        currentCoroutineContext().ensureActive()
                        try {
                            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
                            runCatching {
                                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                                    val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                                    val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                                    val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                                    if (idIdx < 0 || nameIdx < 0 || mimeIdx < 0) return@use

                                    while (cursor.moveToNext()) {
                                        currentCoroutineContext().ensureActive()
                                        val docId = cursor.getString(idIdx) ?: continue
                                        val name = cursor.getString(nameIdx) ?: continue
                                        if (name == ".git") continue
                                        val mime = cursor.getString(mimeIdx).orEmpty()
                                        val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else -1L
                                        val lastMod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L
                                        val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                                        val relPath = if (prefix.isEmpty()) name else "$prefix/$name"
                                        result[relPath] = SafDocEntry(docId, relPath, isDir, mime, size, lastMod)
                                        if (isDir) {
                                            pendingDirs.incrementAndGet()
                                            dirChannel.trySend(docId to relPath)
                                        } else {
                                            val count = discovered.incrementAndGet()
                                            val now = System.currentTimeMillis()
                                            val prev = lastReportMs.get()
                                            if (now - prev >= PROGRESS_THROTTLE_MS && lastReportMs.compareAndSet(prev, now)) {
                                                onProgress("Scanning linked folder ($count files)...")
                                            }
                                        }
                                    }
                                }
                            }
                        } finally {
                            if (pendingDirs.decrementAndGet() == 0) {
                                dirChannel.close()
                            }
                        }
                    }
                }
            }
            scanners.forEach { it.join() }
        } finally {
            dirChannel.close()
        }
        result
    }



    private fun ensureSafDirectory(
        treeUri: Uri,
        dirSegments: List<String>,
        dirCache: MutableMap<String, String>,
    ): String {
        val fullKey = dirSegments.joinToString("/")
        dirCache[fullKey]?.let { return it }

        var currentDocId = dirCache[""] ?: DocumentsContract.getTreeDocumentId(treeUri)
        val builtPath = StringBuilder()
        for (segment in dirSegments) {
            if (segment.isBlank()) continue
            if (builtPath.isNotEmpty()) builtPath.append('/')
            builtPath.append(segment)
            val key = builtPath.toString()
            val cached = dirCache[key]
            if (cached != null) {
                currentDocId = cached
                continue
            }
            val existingChild = findChildByName(treeUri, currentDocId, segment)
            currentDocId = if (existingChild != null && existingChild.isDirectory) {
                existingChild.documentId
            } else {
                val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, currentDocId)
                val created = DocumentsContract.createDocument(
                    context.contentResolver,
                    parentUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    segment,
                ) ?: error("Failed to create folder $segment")
                DocumentsContract.getDocumentId(created)
            }
            dirCache[key] = currentDocId
        }
        return currentDocId
    }

    private fun findChildByName(treeUri: Uri, parentDocId: String, targetName: String): SafDocEntry? {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(1) ?: continue
                if (name == targetName) {
                    val docId = cursor.getString(0)
                    val mime = cursor.getString(2).orEmpty()
                    val size = cursor.getLong(3)
                    return SafDocEntry(
                        documentId = docId,
                        relativePath = name,
                        isDirectory = mime == DocumentsContract.Document.MIME_TYPE_DIR,
                        mimeType = mime,
                        sizeBytes = size,
                    )
                }
            }
        }
        return null
    }

    private fun writeSafFile(
        treeUri: Uri,
        relativePath: String,
        srcFile: File,
        dirCache: MutableMap<String, String>,
    ): Uri? {
        val parts = relativePath.split('/').filter { it.isNotBlank() }
        if (parts.isEmpty()) return null
        val fileName = parts.last()
        val parentDocId = ensureSafDirectory(treeUri, parts.dropLast(1), dirCache)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        val mime = guessMimeType(fileName)
        var targetUri = DocumentsContract.createDocument(
            context.contentResolver,
            parentUri,
            mime,
            fileName,
        ) ?: return null

        // Guard against Android ExternalStorageProvider appending .txt to code files
        val createdName = queryDisplayName(targetUri)
        if (createdName != null && createdName != fileName) {
            targetUri = runCatching {
                DocumentsContract.renameDocument(context.contentResolver, targetUri, fileName)
            }.getOrNull() ?: targetUri
        }

        copyFileToUri(srcFile, targetUri)
        return targetUri
    }

    private fun queryDisplayName(docUri: Uri): String? {
        return runCatching {
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    private fun queryLastModified(docUri: Uri): Long {
        return runCatching {
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else 0L
            }
        }.getOrNull() ?: 0L
    }

    private fun listRepoFiles(repoDir: File): Map<String, File> {
        if (!repoDir.exists()) return emptyMap()
        val root = repoDir.canonicalFile
        val map = linkedMapOf<String, File>()
        root.walkTopDown()
            .onEnter { dir -> dir.name != ".git" }
            .filter { it.isFile }
            .forEach { file ->
                val rel = file.canonicalFile.relativeTo(root).path.replace(File.separatorChar, '/')
                if (!rel.startsWith(".git/")) {
                    map[rel] = file
                }
            }
        return map
    }

    private fun safeResolve(repoDir: File, relativePath: String): File {
        val clean = relativePath.trim().trimStart('/')
        val resolved = File(repoDir, clean).canonicalFile
        val root = repoDir.canonicalFile
        require(resolved.path.startsWith(root.path + File.separator)) { "Invalid path" }
        return resolved
    }

    private fun sanitizeSegment(name: String): String {
        return name.replace('/', '_').replace('\\', '_').trim()
    }

    private fun loadMirrorState(repoDir: File): FolderMirrorState {
        val stateFile = File(repoDir, ".git/gitnconnect_mirror.json")
        if (!stateFile.exists()) return FolderMirrorState()
        return runCatching {
            json.decodeFromString<FolderMirrorState>(stateFile.readText())
        }.getOrDefault(FolderMirrorState())
    }

    private fun saveMirrorState(repoDir: File, state: FolderMirrorState) {
        val gitDir = File(repoDir, ".git")
        if (!gitDir.exists()) return
        val stateFile = File(gitDir, "gitnconnect_mirror.json")
        runCatching { stateFile.writeText(json.encodeToString(state)) }
    }

    private fun sha256File(file: File): String {
        return BufferedInputStream(FileInputStream(file), IO_BUFFER_BYTES).use(::sha256Stream)
    }

    private fun sha256Uri(uri: Uri): String? {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { raw ->
                BufferedInputStream(raw, IO_BUFFER_BYTES).use(::sha256Stream)
            }
        }.getOrNull()
    }

    private fun sha256Stream(input: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(IO_BUFFER_BYTES)
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            digest.update(buffer, 0, read)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val IO_BUFFER_BYTES = 64 * 1024
        private const val COPY_BUFFER_BYTES = 32 * 1024
        private const val PARALLEL_SCAN_WORKERS = 6
        private const val PARALLEL_COPY_WORKERS = 8
        private const val COPY_TO_SAF_WORKERS = 4
        private const val PROGRESS_THROTTLE_MS = 140L
        private const val MTIME_SAFETY_WINDOW_MS = 2_000L

        val HEAVY_BUILD_DIRS = setOf(
            "node_modules",
            ".gradle",
            "build",
            ".dart_tool",
            "__pycache__",
            ".next",
            "target",
        )

        /**
         * Returns "text/plain" ONLY for actual .txt/.log files.
         * Source code files (.py, .c, .cpp, .sql, .js, .ts, .kt, etc.) use
         * "application/octet-stream" so Android ExternalStorageProvider never appends ".txt".
         */
        fun guessMimeType(name: String): String {
            val ext = name.substringAfterLast('.', "").lowercase()
            return when (ext) {
                "txt", "log" -> "text/plain"
                "json" -> "application/json"
                "html", "htm" -> "text/html"
                "png" -> "image/png"
                "jpg", "jpeg" -> "image/jpeg"
                else -> "application/octet-stream"
            }
        }

        fun formatByteSize(bytes: Long): String = when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> "${"%.1f".format(bytes / 1024.0)} KB"
            else -> "${"%.1f".format(bytes / (1024.0 * 1024.0))} MB"
        }
    }
}
