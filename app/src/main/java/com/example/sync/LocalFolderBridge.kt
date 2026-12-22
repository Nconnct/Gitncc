package com.example.sync

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@Serializable
data class MirrorFileSnapshot(
    val sha256: String,
    val sizeBytes: Long,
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

data class ImportResult(
    val filesCopied: Int = 0,
    val foldersCreated: Int = 0,
    val bytesCopied: Long = 0L,
    val skippedFiles: Int = 0,
    val errors: Int = 0,
)

private data class SafDocEntry(
    val documentId: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val mimeType: String,
    val sizeBytes: Long,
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
     * Streams bytes directly using 64 KB buffers with no full-file memory allocation.
     */
    suspend fun importFilesToRepo(
        uris: List<Uri>,
        repoDir: File,
        targetSubPath: String,
        onProgress: (done: Int, total: Int, currentName: String) -> Unit = { _, _, _ -> },
    ): ImportResult = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext ImportResult()
        val total = uris.size
        val copied = AtomicInteger(0)
        val bytes = AtomicLong(0L)
        val errors = AtomicInteger(0)
        val doneCount = AtomicInteger(0)
        val lastReportMs = AtomicLong(0L)
        val basePrefix = targetSubPath.trim().trim('/')
        val semaphore = Semaphore(PARALLEL_COPY_WORKERS)

        coroutineScope {
            uris.map { uri ->
                async {
                    semaphore.withPermit {
                        val rawName = sanitizeSegment(resolveDocumentDisplayName(uri))
                        if (rawName.isBlank() || rawName == ".git") {
                            errors.incrementAndGet()
                            return@withPermit
                        }
                        val relPath = if (basePrefix.isEmpty()) rawName else "$basePrefix/$rawName"
                        val ok = runCatching {
                            val dest = safeResolve(repoDir, relPath)
                            dest.parentFile?.mkdirs()
                            val written = copyUriToFile(uri, dest)
                            bytes.addAndGet(written)
                            copied.incrementAndGet()
                            true
                        }.getOrDefault(false)
                        if (!ok) errors.incrementAndGet()

                        val done = doneCount.incrementAndGet()
                        val now = System.currentTimeMillis()
                        if (done == total || done - 1 == 0 || now - lastReportMs.get() >= PROGRESS_THROTTLE_MS) {
                            lastReportMs.set(now)
                            onProgress(done, total, relPath)
                        }
                    }
                }
            }.awaitAll()
        }

        ImportResult(
            filesCopied = copied.get(),
            foldersCreated = 0,
            bytesCopied = bytes.get(),
            errors = errors.get(),
        )
    }

    /**
     * Fast GitHub Desktop-style bulk import of an entire SAF folder tree into `repoDir/targetSubPath`.
     * Uses bulk `DocumentsContract` cursor queries and bounded parallel streaming IO.
     * Always skips `.git` to protect repository metadata; optionally skips heavy build/cache folders.
     */
    suspend fun importFolderToRepo(
        treeUri: Uri,
        repoDir: File,
        targetSubPath: String,
        includeRootFolderName: Boolean,
        skipHeavyBuildDirs: Boolean,
        onProgress: (done: Int, total: Int, currentPath: String) -> Unit = { _, _, _ -> },
    ): ImportResult = withContext(Dispatchers.IO) {
        val skippedDirs = if (skipHeavyBuildDirs) HEAVY_BUILD_DIRS else emptySet()
        val entries = linkedMapOf<String, SafDocEntry>()
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        onProgress(0, 0, "Scanning folder...")
        walkSafDirectory(
            treeUri = treeUri,
            parentDocId = rootDocId,
            prefix = "",
            skipDirNames = skippedDirs,
            out = entries,
        )

        val folderPrefix = buildList {
            val sub = targetSubPath.trim().trim('/')
            if (sub.isNotEmpty()) add(sub)
            if (includeRootFolderName) {
                val rootName = sanitizeSegment(resolveFolderDisplayName(treeUri))
                if (rootName.isNotBlank() && rootName != ".git") add(rootName)
            }
        }.joinToString("/")

        var foldersCreated = 0
        val fileEntries = mutableListOf<SafDocEntry>()
        for (entry in entries.values) {
            val destRel = if (folderPrefix.isEmpty()) entry.relativePath else "$folderPrefix/${entry.relativePath}"
            if (entry.isDirectory) {
                runCatching {
                    val dir = safeResolve(repoDir, destRel)
                    if (!dir.exists() && dir.mkdirs()) {
                        foldersCreated++
                    }
                }
            } else {
                fileEntries.add(entry.copy(relativePath = destRel))
            }
        }

        val total = fileEntries.size
        if (total == 0) {
            return@withContext ImportResult(foldersCreated = foldersCreated)
        }

        val copied = AtomicInteger(0)
        val bytes = AtomicLong(0L)
        val errors = AtomicInteger(0)
        val doneCount = AtomicInteger(0)
        val lastReportMs = AtomicLong(0L)
        val semaphore = Semaphore(PARALLEL_COPY_WORKERS)

        coroutineScope {
            fileEntries.map { entry ->
                async {
                    semaphore.withPermit {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, entry.documentId)
                        val ok = runCatching {
                            val dest = safeResolve(repoDir, entry.relativePath)
                            dest.parentFile?.mkdirs()
                            val written = copyUriToFile(docUri, dest)
                            bytes.addAndGet(written)
                            copied.incrementAndGet()
                            true
                        }.getOrDefault(false)
                        if (!ok) errors.incrementAndGet()

                        val done = doneCount.incrementAndGet()
                        val now = System.currentTimeMillis()
                        if (done == total || done == 1 || done % 10 == 0 || now - lastReportMs.get() >= PROGRESS_THROTTLE_MS) {
                            lastReportMs.set(now)
                            onProgress(done, total, entry.relativePath)
                        }
                    }
                }
            }.awaitAll()
        }

        ImportResult(
            filesCopied = copied.get(),
            foldersCreated = foldersCreated,
            bytesCopied = bytes.get(),
            errors = errors.get(),
        )
    }

    /**
     * Step 1 (Before git pull):
     * Mirrors edits, additions, and deletions made in the user's phone storage folder
     * into the local Git working tree using streaming IO & SHA-256.
     */
    suspend fun syncFolderToRepo(treeUri: Uri, repoDir: File): FolderSyncSummary =
        withContext(Dispatchers.IO) {
            val previousState = loadMirrorState(repoDir)
            val safFiles = listSafFiles(treeUri)
            val repoFiles = listRepoFiles(repoDir)

            var copiedToRepo = 0
            var deletedFromRepo = 0

            // 1. Copy new or changed files from SAF folder -> Git working tree
            for ((relPath, safEntry) in safFiles) {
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
    suspend fun syncRepoToFolder(treeUri: Uri, repoDir: File): FolderSyncSummary =
        withContext(Dispatchers.IO) {
            val previousState = loadMirrorState(repoDir)
            val safEntries = listSafTreeEntries(treeUri)
            val safFiles = safEntries.filterValues { !it.isDirectory }
            val repoFiles = listRepoFiles(repoDir)

            var copiedToFolder = 0
            var deletedFromFolder = 0
            val nextSnapshot = linkedMapOf<String, MirrorFileSnapshot>()
            val dirCache = hashMapOf<String, String>()
            dirCache[""] = DocumentsContract.getTreeDocumentId(treeUri)

            // 1. Copy repo files -> SAF folder if new or changed (and repair stray *.ext.txt duplicates)
            for ((relPath, repoFile) in repoFiles) {
                runCatching {
                    val repoHash = sha256File(repoFile)
                    val repoSize = repoFile.length()
                    nextSnapshot[relPath] = MirrorFileSnapshot(sha256 = repoHash, sizeBytes = repoSize)
                    val existingSaf = safFiles[relPath]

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
                                copiedToFolder++
                                return@runCatching
                            } else {
                                runCatching { DocumentsContract.deleteDocument(context.contentResolver, strayUri) }
                            }
                        }

                        writeSafFile(treeUri, relPath, repoFile, dirCache)
                        copiedToFolder++
                    } else {
                        val safUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, existingSaf.documentId)
                        val safHash = sha256Uri(safUri)
                        if (safHash != repoHash) {
                            copyFileToUri(repoFile, safUri)
                            copiedToFolder++
                        }
                    }
                }
            }

            // 2. Delete files from SAF folder that were removed in the repo since last sync
            for (relPath in previousState.files.keys) {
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

    private fun listSafFiles(treeUri: Uri): Map<String, SafDocEntry> {
        return listSafTreeEntries(treeUri).filterValues { !it.isDirectory }
    }

    private fun listSafTreeEntries(treeUri: Uri): Map<String, SafDocEntry> {
        val result = linkedMapOf<String, SafDocEntry>()
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        walkSafDirectory(treeUri, rootDocId, "", emptySet(), result)
        return result
    }

    private fun walkSafDirectory(
        treeUri: Uri,
        parentDocId: String,
        prefix: String,
        skipDirNames: Set<String>,
        out: MutableMap<String, SafDocEntry>,
    ) {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        runCatching {
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                if (idIdx < 0 || nameIdx < 0 || mimeIdx < 0) return@use

                while (cursor.moveToNext()) {
                    val docId = cursor.getString(idIdx) ?: continue
                    val name = cursor.getString(nameIdx) ?: continue
                    if (name == ".git") continue
                    val mime = cursor.getString(mimeIdx).orEmpty()
                    val size = if (sizeIdx >= 0) cursor.getLong(sizeIdx) else 0L
                    val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    if (isDir && skipDirNames.contains(name)) continue
                    val relPath = if (prefix.isEmpty()) name else "$prefix/$name"
                    out[relPath] = SafDocEntry(docId, relPath, isDir, mime, size)
                    if (isDir) {
                        walkSafDirectory(treeUri, docId, relPath, skipDirNames, out)
                    }
                }
            }
        }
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
    ) {
        val parts = relativePath.split('/').filter { it.isNotBlank() }
        if (parts.isEmpty()) return
        val fileName = parts.last()
        val parentDocId = ensureSafDirectory(treeUri, parts.dropLast(1), dirCache)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)
        val mime = guessMimeType(fileName)
        var targetUri = DocumentsContract.createDocument(
            context.contentResolver,
            parentUri,
            mime,
            fileName,
        ) ?: return

        // Guard against Android ExternalStorageProvider appending .txt to code files
        val createdName = queryDisplayName(targetUri)
        if (createdName != null && createdName != fileName) {
            targetUri = runCatching {
                DocumentsContract.renameDocument(context.contentResolver, targetUri, fileName)
            }.getOrNull() ?: targetUri
        }

        copyFileToUri(srcFile, targetUri)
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
        private const val PARALLEL_COPY_WORKERS = 4
        private const val PROGRESS_THROTTLE_MS = 120L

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
