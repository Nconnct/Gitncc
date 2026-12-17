package com.example

import com.example.ai.GgufParser
import com.example.ai.LocalDiffIntelligence
import com.example.data.local.AiProviderEntity
import com.example.data.local.AiProviderType
import com.example.data.local.ConfigBackupManager
import com.example.data.local.RepositoryEntity
import com.example.git.GitEngine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GitNconnectUnitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun gitEngine_initEditStageCommitDiffBranch_worksEndToEnd() = runTest {
        val engine = GitEngine()
        val repoDir = tempFolder.newFolder("sample-repo")

        val initStatus = engine.initRepository(
            repoDir = repoDir,
            repoName = "sample-repo",
            defaultBranch = "main",
            createInitialCommit = true,
            authorName = "Dev User",
            authorEmail = "dev@gitnconnect.local",
        )
        assertEquals("main", initStatus.currentBranch)
        assertTrue(initStatus.isClean)

        // Write a new file and check status + diff
        engine.writeFileText(repoDir, "src/Main.kt", "fun main() {\n    println(\"hello\")\n}\n")
        val dirtyStatus = engine.getStatus(repoDir)
        assertFalse(dirtyStatus.isClean)
        assertEquals(1, dirtyStatus.unstaged.size)

        val diff = engine.getWorkingTreeDiff(repoDir, "src/Main.kt")
        assertTrue(diff.contains("+fun main()"))

        val draft = LocalDiffIntelligence.generateCommitMessage(dirtyStatus, diff)
        assertTrue(draft.startsWith("feat:"))

        engine.stageAll(repoDir)
        val commit = engine.commit(repoDir, draft, "Dev User", "dev@gitnconnect.local")
        assertEquals(draft, commit.message)

        val history = engine.getCommitHistory(repoDir)
        assertEquals(2, history.size)

        // Create and switch branch
        engine.createBranch(repoDir, "feature/sync", checkout = true)
        val branches = engine.getBranches(repoDir)
        assertTrue(branches.any { it.shortName == "feature/sync" && it.isCurrent })

        // Verify .gitattributes detection
        engine.writeFileText(repoDir, ".gitattributes", "*.bin filter=lfs diff=lfs merge=lfs -text\nsecret/* filter=git-crypt diff=git-crypt\n")
        val filterStatus = engine.getStatus(repoDir)
        assertTrue(filterStatus.hasLfsFilter)
        assertTrue(filterStatus.hasCryptFilter)
    }

    @Test
    fun configBackup_preservesUnlimitedRepos_withoutSecrets() {
        val repos = (1..5).map { idx ->
            RepositoryEntity(
                id = "repo-$idx",
                name = "Project $idx",
                remoteUrl = "https://github.com/org/project-$idx.git",
                localPath = "/tmp/repo-$idx",
                credentialRef = "secret_ref_$idx",
                autoSyncEnabled = idx % 2 == 0,
                linkedFolderUri = if (idx == 1) "content://com.android.externalstorage.documents/tree/primary%3ANotes" else "",
                linkedFolderName = if (idx == 1) "Notes" else "",
                autoCommitOnSync = true,
            )
        }
        val providers = listOf(
            AiProviderEntity(
                id = "custom_1",
                name = "Local Ollama",
                providerType = AiProviderType.LOCAL_OPENAI_SERVER.name,
                baseUrl = "http://127.0.0.1:11434/v1",
                modelName = "qwen2.5-coder:7b",
                apiKeyRef = "should_not_appear",
                isBuiltIn = false,
            ),
        )

        val exported = ConfigBackupManager.exportJson(repos, providers)
        assertFalse(exported.contains("secret_ref_"))
        assertFalse(exported.contains("should_not_appear"))

        val parsed = ConfigBackupManager.parseJson(exported)
        assertEquals(5, parsed.repositories.size)
        assertEquals(1, parsed.aiProviders.size)
        assertEquals("Project 5", parsed.repositories.last().name)
        assertEquals("Notes", parsed.repositories.first().linkedFolderName)
        assertTrue(parsed.repositories.first().autoCommitOnSync)
    }

    @Test
    fun ggufParser_parsesValidHeader_andRejectsInvalidFile() {
        val validFile = tempFolder.newFile("qwen2.5-coder-1.5b-Q4_K_M.gguf")
        validFile.writeBytes(
            buildTestGgufHeader(
                architecture = "llama",
                modelName = "Qwen2.5-Coder-1.5B",
                contextLength = 32768,
            ),
        )

        val inspected = GgufParser.inspectFile(validFile)
        assertTrue(inspected.isValidGguf)
        assertEquals(3, inspected.version)
        assertEquals("llama", inspected.architecture)
        assertEquals("Qwen2.5-Coder-1.5B", inspected.modelName)
        assertEquals("Q4_K_M", inspected.quantization)
        assertEquals(32768, inspected.contextLength)

        val invalidFile = tempFolder.newFile("not_a_model.bin")
        invalidFile.writeText("plain text payload not gguf")
        assertFalse(GgufParser.inspectFile(invalidFile).isValidGguf)
    }

    private fun buildTestGgufHeader(
        architecture: String,
        modelName: String,
        contextLength: Int,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        fun writeLeInt(v: Int) {
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        }
        fun writeLeLong(v: Long) {
            out.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array())
        }
        fun writeGgufString(s: String) {
            val bytes = s.toByteArray(Charsets.UTF_8)
            writeLeLong(bytes.size.toLong())
            out.write(bytes)
        }

        out.write("GGUF".toByteArray(Charsets.US_ASCII))
        writeLeInt(3) // version
        writeLeLong(128L) // tensor count
        writeLeLong(3L) // kv count

        writeGgufString("general.architecture")
        writeLeInt(8) // string
        writeGgufString(architecture)

        writeGgufString("general.name")
        writeLeInt(8) // string
        writeGgufString(modelName)

        writeGgufString("llama.context_length")
        writeLeInt(4) // uint32
        writeLeInt(contextLength)

        return out.toByteArray()
    }
}
