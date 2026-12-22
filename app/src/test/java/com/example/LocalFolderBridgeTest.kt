package com.example

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import com.example.sync.LocalFolderBridge
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocalFolderBridgeTest {

    @Test
    fun `clearAndCloneRepoToFolder wipes stale files and tracks exact edits accurately`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempRoot = Files.createTempDirectory("gitnconnect_bridge_test").toFile()
        val safRoot = File(tempRoot, "saf_folder").apply { mkdirs() }
        val repoDir = File(tempRoot, "repo").apply {
            mkdirs()
            File(this, ".git").mkdirs()
        }

        try {
            // Seed stale files inside the selected SAF folder
            File(safRoot, "old.txt").writeText("delete me")
            File(safRoot, "stale_dir").apply {
                mkdirs()
                File(this, "junk.log").writeText("stale log")
            }

            // Seed repository working tree
            File(repoDir, "README.md").writeText("# Clean Repo\n")
            File(repoDir, "src").apply {
                mkdirs()
                File(this, "Main.kt").writeText("fun main() = println(\"v1\")\n")
            }

            FakeDocumentsProvider.rootDir = safRoot
            val info = ProviderInfo().apply {
                authority = FakeDocumentsProvider.AUTHORITY
                exported = true
                grantUriPermissions = true
            }
            Robolectric.buildContentProvider(FakeDocumentsProvider::class.java).create(info)

            val treeUri = DocumentsContract.buildTreeDocumentUri(FakeDocumentsProvider.AUTHORITY, "root")
            val bridge = LocalFolderBridge(context)

            val summary = bridge.clearAndCloneRepoToFolder(treeUri, repoDir)
            assertEquals("Expected 2 top-level stale items deleted", 2, summary.deletedItems)
            assertEquals("Expected 0 delete errors", 0, summary.deleteErrors)
            assertEquals("Expected 2 repo files cloned", 2, summary.filesWritten)
            assertEquals("Expected 0 write errors", 0, summary.writeErrors)

            assertFalse("old.txt should be deleted", File(safRoot, "old.txt").exists())
            assertFalse("stale_dir should be deleted", File(safRoot, "stale_dir").exists())
            assertEquals("# Clean Repo\n", File(safRoot, "README.md").readText())
            assertEquals("fun main() = println(\"v1\")\n", File(safRoot, "src/Main.kt").readText())

            // Verify mirror state file was created with exact metadata
            val mirrorJson = File(repoDir, ".git/gitnconnect_mirror.json")
            assertTrue("Mirror state JSON should exist", mirrorJson.exists())
            val mirrorText = mirrorJson.readText()
            assertTrue("Expected safLastModifiedMs recorded", mirrorText.contains("safLastModifiedMs"))
            assertTrue("Expected repoLastModifiedMs recorded", mirrorText.contains("repoLastModifiedMs"))

            // No-op sync should detect zero changes
            val noopSync = bridge.syncFolderToRepo(treeUri, repoDir)
            assertEquals(0, noopSync.totalChanges)

            // Modify a single file in the SAF folder with an updated timestamp
            val editedFile = File(safRoot, "src/Main.kt")
            editedFile.writeText("fun main() = println(\"v2 updated\")\n")
            editedFile.setLastModified(System.currentTimeMillis() + 5_000L)

            val editSync = bridge.syncFolderToRepo(treeUri, repoDir)
            assertEquals(1, editSync.copiedToRepo)
            assertEquals(0, editSync.deletedFromRepo)
            assertEquals("fun main() = println(\"v2 updated\")\n", File(repoDir, "src/Main.kt").readText())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    class FakeDocumentsProvider : ContentProvider() {
        companion object {
            const val AUTHORITY = "com.example.test.fake_docs"
            lateinit var rootDir: File
        }

        private val defaultDocProjection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor {
            val cols = projection ?: defaultDocProjection
            val cursor = MatrixCursor(cols)
            val targetDocId = DocumentsContract.getDocumentId(uri)
            val target = resolveFile(targetDocId)
            if (uri.pathSegments.lastOrNull() == "children") {
                target.listFiles().orEmpty().forEach { addFileRow(cursor, cols, it) }
            } else if (target.exists()) {
                addFileRow(cursor, cols, target)
            }
            return cursor
        }

        override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
            val out = Bundle()
            @Suppress("DEPRECATION")
            val docUri = extras?.getParcelable<Uri>("uri")
            val treeUri = docUri?.let {
                runCatching { DocumentsContract.buildTreeDocumentUri(AUTHORITY, DocumentsContract.getTreeDocumentId(it)) }
                    .getOrNull()
            } ?: DocumentsContract.buildTreeDocumentUri(AUTHORITY, "root")
            val docId = docUri?.let { DocumentsContract.getDocumentId(it) } ?: "root"

            when (method) {
                "android:createDocument" -> {
                    val mime = extras?.getString(DocumentsContract.Document.COLUMN_MIME_TYPE).orEmpty()
                    val name = extras?.getString(DocumentsContract.Document.COLUMN_DISPLAY_NAME).orEmpty()
                    val parent = resolveFile(docId)
                    val child = File(parent, name)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        child.mkdirs()
                    } else {
                        child.parentFile?.mkdirs()
                        child.createNewFile()
                    }
                    out.putParcelable("uri", DocumentsContract.buildDocumentUriUsingTree(treeUri, docIdFor(child)))
                }
                "android:deleteDocument" -> {
                    val target = resolveFile(docId)
                    if (!target.deleteRecursively()) {
                        throw IllegalStateException("Failed to delete $docId")
                    }
                }
                "android:renameDocument" -> {
                    val newName = extras?.getString(DocumentsContract.Document.COLUMN_DISPLAY_NAME).orEmpty()
                    val file = resolveFile(docId)
                    val dest = File(file.parentFile, newName)
                    check(file.renameTo(dest)) { "Rename failed" }
                    out.putParcelable("uri", DocumentsContract.buildDocumentUriUsingTree(treeUri, docIdFor(dest)))
                }
            }
            return out
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = resolveFile(DocumentsContract.getDocumentId(uri))
            val pfdMode = if (mode.contains('w')) {
                ParcelFileDescriptor.MODE_WRITE_ONLY or
                    ParcelFileDescriptor.MODE_CREATE or
                    ParcelFileDescriptor.MODE_TRUNCATE
            } else {
                ParcelFileDescriptor.MODE_READ_ONLY
            }
            return ParcelFileDescriptor.open(file, pfdMode)
        }

        override fun getType(uri: Uri): String = "application/octet-stream"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

        private fun resolveFile(documentId: String): File {
            return if (documentId == "root") rootDir else File(rootDir, documentId)
        }

        private fun docIdFor(file: File): String {
            return if (file.canonicalFile == rootDir.canonicalFile) "root"
            else file.canonicalFile.relativeTo(rootDir.canonicalFile).path.replace(File.separatorChar, '/')
        }

        private fun addFileRow(cursor: MatrixCursor, cols: Array<out String>, file: File) {
            val row = cursor.newRow()
            for (col in cols) {
                when (col) {
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID -> row.add(docIdFor(file))
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME -> row.add(file.name)
                    DocumentsContract.Document.COLUMN_MIME_TYPE -> row.add(
                        if (file.isDirectory) DocumentsContract.Document.MIME_TYPE_DIR else "application/octet-stream",
                    )
                    DocumentsContract.Document.COLUMN_SIZE -> row.add(if (file.isFile) file.length() else 0L)
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED -> row.add(file.lastModified())
                    else -> row.add(null)
                }
            }
        }
    }
}
