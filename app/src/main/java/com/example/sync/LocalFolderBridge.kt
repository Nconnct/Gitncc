package com.example.sync

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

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

private data class SafDocEntry(
    val documentId: String,
    val relativePath: String,
    val isDirectory: Boolean,
    val mimeType: String,
    val sizeBytes: Long,
)

/**
 * Bridges a user-selected Android Storage Access Framework (SAF) folder URI
 * (`OpenDocumentTree`) with a local Git repository working tree in two directions.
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
        return rootDocId.substringAfterLast(':').substringAfterLast('/').ifBlank { "Linked Folder" }
    }

    /**
     * Step 1 (Before git pull):
     * Mirrors edits, additions, and deletions made in the user's phone storage folder
     * into the local Git working tree so they get staged, committed, and pushed.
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
                    val safBytes = readSafBytes(treeUri, safEntry.documentId) ?: return@runCatching
                    val safHash = sha256Hex(safBytes)
                    val prev = previousState.files[relPath]
                    val repoFile = safeResolve(repoDir, relPath)

                    val repoHash = if (repoFile.exists() && repoFile.isFile) {
                        sha256Hex(repoFile.readBytes())
                    } else {
                        null
                    }

                    // If folder differs from last synced snapshot AND differs from repo, copy into repo
                    val folderChangedSinceLastSync = prev == null || prev.sha256 != safHash
                    if (folderChangedSinceLastSync && repoHash != safHash) {
                        repoFile.parentFile?.mkdirs()
                        repoFile.writeBytes(safBytes)
                        copiedToRepo++
                    } else if (!repoFile.exists() && prev == null) {
                        repoFile.parentFile?.mkdirs()
                        repoFile.writeBytes(safBytes)
                        copiedToRepo++
                    }
                }
            }

            // 2. Delete files in Git working tree that were deleted from the SAF folder
            for ((relPath, prevSnap) in previousState.files) {
                if (!safFiles.containsKey(relPath)) {
                    val repoFile = repoFiles[relPath]
                    if (repoFile != null && repoFile.exists()) {
                        val currentRepoHash = sha256Hex(repoFile.readBytes())
                        // Delete from repo if repo didn't have un-mirrored edits on that file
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

            // 1. Copy repo files -> SAF folder if new or changed (and repair stray *.ext.txt duplicates)
            for ((relPath, repoFile) in repoFiles) {
                runCatching {
                    val repoBytes = repoFile.readBytes()
                    val repoHash = sha256Hex(repoBytes)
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
                                val renamedId = DocumentsContract.getDocumentId(renamedUri)
                                overwriteSafFile(treeUri, renamedId, repoBytes)
                                copiedToFolder++
                                return@runCatching
                            } else {
                                runCatching { DocumentsContract.deleteDocument(context.contentResolver, strayUri) }
                            }
                        }

                        writeSafFile(treeUri, relPath, repoBytes)
                        copiedToFolder++
                    } else {
                        val safBytes = readSafBytes(treeUri, existingSaf.documentId)
                        val safHash = safBytes?.let(::sha256Hex)
                        if (safHash != repoHash) {
                            overwriteSafFile(treeUri, existingSaf.documentId, repoBytes)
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

            // 3. Save fresh snapshot based on current repo state
            val nextSnapshot = repoFiles.mapValues { (_, file) ->
                val bytes = file.readBytes()
                MirrorFileSnapshot(
                    sha256 = sha256Hex(bytes),
                    sizeBytes = bytes.size.toLong(),
                )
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

    private fun listSafFiles(treeUri: Uri): Map<String, SafDocEntry> {
        return listSafTreeEntries(treeUri).filterValues { !it.isDirectory }
    }

    private fun listSafTreeEntries(treeUri: Uri): Map<String, SafDocEntry> {
        val result = linkedMapOf<String, SafDocEntry>()
        val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
        walkSafDirectory(treeUri, rootDocId, "", result)
        return result
    }

    private fun walkSafDirectory(
        treeUri: Uri,
        parentDocId: String,
        prefix: String,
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
                    val relPath = if (prefix.isEmpty()) name else "$prefix/$name"
                    val isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    out[relPath] = SafDocEntry(docId, relPath, isDir, mime, size)
                    if (isDir) {
                        walkSafDirectory(treeUri, docId, relPath, out)
                    }
                }
            }
        }
    }

    private fun ensureSafDirectory(treeUri: Uri, dirSegments: List<String>): String {
        var currentDocId = DocumentsContract.getTreeDocumentId(treeUri)
        for (segment in dirSegments) {
            if (segment.isBlank()) continue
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

    private fun writeSafFile(treeUri: Uri, relativePath: String, bytes: ByteArray) {
        val parts = relativePath.split('/').filter { it.isNotBlank() }
        if (parts.isEmpty()) return
        val fileName = parts.last()
        val parentDocId = ensureSafDirectory(treeUri, parts.dropLast(1))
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

        val stream = runCatching {
            context.contentResolver.openOutputStream(targetUri, "wt")
        }.getOrNull() ?: context.contentResolver.openOutputStream(targetUri, "w")
        stream?.use { out ->
            out.write(bytes)
        }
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

    private fun overwriteSafFile(treeUri: Uri, documentId: String, bytes: ByteArray) {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
        val stream = runCatching {
            context.contentResolver.openOutputStream(docUri, "wt")
        }.getOrNull() ?: context.contentResolver.openOutputStream(docUri, "w")
        stream?.use { out ->
            out.write(bytes)
        }
    }

    private fun readSafBytes(treeUri: Uri, documentId: String): ByteArray? {
        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
        return runCatching {
            context.contentResolver.openInputStream(docUri)?.use { it.readBytes() }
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

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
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
    }
}
