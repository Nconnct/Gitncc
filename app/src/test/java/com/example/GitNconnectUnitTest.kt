package com.example

import com.example.ai.GgufParser
import com.example.ai.LocalDiffIntelligence
import com.example.data.local.AiProviderEntity
import com.example.data.local.AiProviderType
import com.example.data.local.ConfigBackupManager
import com.example.data.local.RepositoryEntity
import com.example.editor.CodeAnalyzer
import com.example.editor.CodeFormatter
import com.example.editor.DiagnosticSeverity
import com.example.editor.LanguageRegistry
import com.example.editor.SandboxRunner
import com.example.git.GitEngine
import com.example.sync.LocalFolderBridge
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

    @Test
    fun languageRegistry_detectsFullStackAndSystemsLanguages() {
        assertEquals("c", LanguageRegistry.detectLanguage("src/kernel.c").id)
        assertEquals("cpp", LanguageRegistry.detectLanguage("engine/solver.hpp").id)
        assertEquals("python", LanguageRegistry.detectLanguage("api/main.py").id)
        assertEquals("sql", LanguageRegistry.detectLanguage("db/migrations/001.sql").id)
        assertEquals("typescript", LanguageRegistry.detectLanguage("web/App.tsx").id)
        assertEquals("docker", LanguageRegistry.detectLanguage("Dockerfile").id)
        assertEquals(
            "python",
            LanguageRegistry.detectLanguage("run_task", "#!/usr/bin/env python3\nprint('ok')").id,
        )
    }

    @Test
    fun codeIntelligence_analyzesSymbolsDiagnosticsFormattingAndDeps() {
        val pyLang = LanguageRegistry.findById("python")
        val pyCode = "class Worker:\n    def run(self)\n        print('hi')\n"
        val pySymbols = CodeAnalyzer.extractSymbols(pyCode, pyLang)
        assertEquals(listOf("Worker", "run"), pySymbols.map { it.name })
        val pyProblems = CodeAnalyzer.analyzeDiagnostics(pyCode, pyLang)
        assertTrue(pyProblems.any { it.severity == DiagnosticSeverity.ERROR && it.lineNumber == 2 })

        val cppLang = LanguageRegistry.findById("cpp")
        val rawCpp = "int main() {\nstd::vector<int> v;\nreturn 0;\n}"
        val formattedCpp = CodeFormatter.formatCode(rawCpp, cppLang)
        assertTrue(formattedCpp.contains("    std::vector<int> v;"))

        val (commented, _) = CodeFormatter.toggleLineComment("int x = 1;", 2, cppLang)
        assertEquals("// int x = 1;", commented)

        val completions = CodeAnalyzer.suggestCompletions("std::vec", 8, cppLang)
        assertTrue(completions.any { it.label == "vector" })

        val sqlParts = SandboxRunner.splitSqlStatements(
            "-- comment ; ignored\nCREATE TABLE t(a TEXT);\nINSERT INTO t VALUES ('a;b');\nSELECT * FROM t;",
        )
        assertEquals(3, sqlParts.size)

        val projectDir = tempFolder.newFolder("fullstack-proj")
        File(projectDir, "requirements.txt").writeText("fastapi>=0.115.0\npandas==2.2.0\n")
        File(projectDir, "CMakeLists.txt").writeText("find_package(OpenSSL REQUIRED)\n")
        File(projectDir, "package.json").writeText("{\"dependencies\":{\"react\":\"^19.0.0\"}}")
        val deps = CodeFormatter.scanRepoDependencies(projectDir)
        assertTrue(deps.any { it.name == "fastapi" })
        assertTrue(deps.any { it.name == "OpenSSL" })
        assertTrue(deps.any { it.name == "react" })
    }

    @Test
    fun safMimeType_preservesCodeFileExtensionsWithoutTxtSuffix() {
        assertEquals("application/octet-stream", LocalFolderBridge.guessMimeType("file.py"))
        assertEquals("application/octet-stream", LocalFolderBridge.guessMimeType("main.cpp"))
        assertEquals("application/octet-stream", LocalFolderBridge.guessMimeType("schema.sql"))
        assertEquals("application/octet-stream", LocalFolderBridge.guessMimeType("App.tsx"))
        assertEquals("application/octet-stream", LocalFolderBridge.guessMimeType("README.md"))
        assertEquals("text/plain", LocalFolderBridge.guessMimeType("notes.txt"))
        assertEquals("Ov23li8xnwUGGsyZKu4L", com.example.data.local.AppPreferences.DEFAULT_GITHUB_OAUTH_CLIENT_ID)

        // Newer GitHub OAuth Apps start with Ov23li and MUST request repo & workflow scopes.
        val oauthAppUrl = com.example.github.GitHubApiClient.buildAuthorizeUrl("Ov23li8xnwUGGsyZKu4L", "nonce123")
        assertTrue(oauthAppUrl.contains("client_id=Ov23li8xnwUGGsyZKu4L"))
        assertTrue(oauthAppUrl.contains("redirect_uri=gitnconnect%3A%2F%2Fauth"))
        assertTrue(oauthAppUrl.contains("scope="))
        assertTrue(oauthAppUrl.contains("repo"))
        assertTrue(oauthAppUrl.contains("workflow"))

        // GitHub Apps start with Iv1. / Iv23 and omit scope=.
        val ghAppUrl = com.example.github.GitHubApiClient.buildAuthorizeUrl("Iv1.abc123", "nonce123")
        assertFalse(ghAppUrl.contains("scope="))

        assertTrue(com.example.github.GitHubApiClient.hasRequiredRepoScope("repo, workflow, read:user"))
        assertFalse(com.example.github.GitHubApiClient.hasRequiredRepoScope(""))
        assertFalse(com.example.github.GitHubApiClient.hasRequiredRepoScope("read:user, user:email"))

        val androidYaml = com.example.github.ApkWorkflowTemplates.androidGradleWorkflow("main")
        assertTrue(androidYaml.contains("workflow_dispatch:"))
        assertTrue(androidYaml.contains("assembleDebug"))
        assertTrue(androidYaml.contains("upload-artifact@v4"))

        val flutterYaml = com.example.github.ApkWorkflowTemplates.flutterWorkflow("main")
        assertTrue(flutterYaml.contains("workflow_dispatch:"))
        assertTrue(flutterYaml.contains("flutter build apk"))

        assertTrue(com.example.github.GitHubApiClient.hasDeleteRepoScope("repo, workflow, delete_repo"))
        assertFalse(com.example.github.GitHubApiClient.hasDeleteRepoScope("repo, workflow, read:user"))
        assertFalse(com.example.github.GitHubApiClient.hasDeleteRepoScope(""))

        assertEquals("512 B", LocalFolderBridge.formatByteSize(512L))
        assertEquals("2.0 KB", LocalFolderBridge.formatByteSize(2048L))
        assertEquals("1.5 MB", LocalFolderBridge.formatByteSize((1.5 * 1024 * 1024).toLong()))
        assertTrue(LocalFolderBridge.HEAVY_BUILD_DIRS.contains("node_modules"))
        assertTrue(LocalFolderBridge.HEAVY_BUILD_DIRS.contains("build"))

        assertTrue(com.example.github.ApkDownloadHelper.isExtractableBuildFile("outputs/apk/app-debug.apk"))
        assertTrue(com.example.github.ApkDownloadHelper.isExtractableBuildFile("dist/setup.exe"))
        assertTrue(com.example.github.ApkDownloadHelper.isExtractableBuildFile("release/MyApp.dmg"))
        assertTrue(com.example.github.ApkDownloadHelper.isExtractableBuildFile("ios/MyApp.ipa"))
        assertTrue(com.example.github.ApkDownloadHelper.isExtractableBuildFile("linux/MyApp.AppImage"))
        assertFalse(com.example.github.ApkDownloadHelper.isExtractableBuildFile("README.md"))
        assertEquals(
            "application/vnd.android.package-archive",
            com.example.github.ApkDownloadHelper.guessMimeType("app-debug.apk"),
        )
        assertEquals(
            "application/zip",
            com.example.github.ApkDownloadHelper.guessMimeType("web-dist.zip"),
        )
        assertEquals(
            "application/octet-stream",
            com.example.github.ApkDownloadHelper.guessMimeType("MyApp.exe"),
        )
    }

    @Test
    fun gitHubApiClient_parsesOAuthTokensAndClassifiesAuthErrors() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val expiringObj = json.parseToJsonElement(
            """
            {
              "access_token": "ghu_sample_access",
              "refresh_token": "ghr_sample_refresh",
              "expires_in": 28800,
              "refresh_token_expires_in": 15897600,
              "scope": "repo workflow"
            }
            """.trimIndent(),
        ) as kotlinx.serialization.json.JsonObject
        val parsed = com.example.github.GitHubApiClient.parseOAuthTokenResponse(expiringObj)
        assertEquals("ghu_sample_access", parsed?.accessToken)
        assertEquals("ghr_sample_refresh", parsed?.refreshToken)
        assertEquals(28800L, parsed?.expiresInSeconds)
        assertEquals(15897600L, parsed?.refreshTokenExpiresInSeconds)
        assertEquals("repo workflow", parsed?.scope)

        val nonExpiringObj = json.parseToJsonElement(
            """{"access_token":"gho_plain","scope":"repo"}""",
        ) as kotlinx.serialization.json.JsonObject
        val plain = com.example.github.GitHubApiClient.parseOAuthTokenResponse(nonExpiringObj)
        assertEquals("gho_plain", plain?.accessToken)
        assertEquals("", plain?.refreshToken)
        assertEquals(0L, plain?.expiresInSeconds)

        val missingObj = json.parseToJsonElement("""{"error":"authorization_pending"}""")
            as kotlinx.serialization.json.JsonObject
        assertEquals(null, com.example.github.GitHubApiClient.parseOAuthTokenResponse(missingObj))

        assertTrue(
            com.example.github.GitHubApiClient.isUnauthorizedError(
                com.example.github.GitHubAuthException(401, "Bad credentials"),
            ),
        )
        assertTrue(
            com.example.github.GitHubApiClient.isUnauthorizedError(
                IllegalStateException("Failed to load workflows (HTTP 401): Bad credentials"),
            ),
        )
        assertFalse(
            com.example.github.GitHubApiClient.isUnauthorizedError(
                java.net.SocketTimeoutException("timeout"),
            ),
        )
        assertTrue(
            com.example.github.GitHubApiClient.isTransientNetworkError(
                java.net.UnknownHostException("Unable to resolve host"),
            ),
        )
        assertTrue(
            com.example.github.GitHubApiClient.isTransientNetworkError(
                com.example.github.GitHubAuthException(503, "Service unavailable"),
            ),
        )
        assertFalse(
            com.example.github.GitHubApiClient.isTransientNetworkError(
                com.example.github.GitHubAuthException(401, "Bad credentials"),
            ),
        )
    }

    @Test
    fun gitEngine_pushAndSync_handlesUntrackedRemoteEmptyRepoUncommittedAndMovedRemote() = runTest {
        val engine = GitEngine()
        val bareRemoteDir = tempFolder.newFolder("bare-origin.git")
        org.eclipse.jgit.api.Git.init().setBare(true).setDirectory(bareRemoteDir).setInitialBranch("main").call().close()
        val remoteUrl = bareRemoteDir.toURI().toString()

        val localDir = tempFolder.newFolder("local-client-1")
        engine.initRepository(
            repoDir = localDir,
            repoName = "push-test",
            defaultBranch = "main",
            createInitialCommit = true,
            authorName = "Dev One",
            authorEmail = "one@gitnconnect.local",
            remoteUrl = remoteUrl,
        )

        // Before first push, upstream tracking ref does not exist yet — aheadCount must still be 1.
        val beforeFirstPush = engine.getStatus(localDir)
        assertEquals(1, beforeFirstPush.aheadCount)

        // Sync against an empty remote must NOT abort on pull; it must push refs/heads/main.
        val firstSync = engine.sync(localDir)
        assertTrue("Expected first sync to succeed: ${firstSync.message}", firstSync.success)
        assertTrue(firstSync.message.contains("Pushed"))

        val afterFirstPush = engine.getStatus(localDir)
        assertEquals(0, afterFirstPush.aheadCount)

        // Staging changes without committing must NOT falsely report "Everything up to date".
        engine.writeFileText(localDir, "app.txt", "hello world\n")
        engine.stageAll(localDir)
        val pushUncommitted = engine.push(localDir)
        assertFalse(pushUncommitted.success)
        assertTrue(pushUncommitted.message.contains("uncommitted"))

        // Commit local change, then simulate another developer pushing a different file to origin/main.
        engine.commit(localDir, "feat: add app.txt", "Dev One", "one@gitnconnect.local")

        val otherDir = tempFolder.newFolder("local-client-2")
        engine.cloneRepository(remoteUrl, otherDir)
        engine.writeFileText(otherDir, "remote.txt", "from another device\n")
        engine.stageAll(otherDir)
        engine.commit(otherDir, "feat: add remote.txt", "Dev Two", "two@gitnconnect.local")
        val otherPush = engine.push(otherDir)
        assertTrue("Expected second client push to succeed: ${otherPush.message}", otherPush.success)

        // Push from localDir should auto-pull remote.txt, merge cleanly, and push app.txt!
        val progressUpdates = mutableListOf<String>()
        val recoveredPush = engine.push(localDir, onProgress = { progressUpdates.add(it) })
        assertTrue("Expected auto-recovered push to succeed: ${recoveredPush.message}", recoveredPush.success)
        assertTrue(File(localDir, "remote.txt").exists())

        // Verify bare remote now contains BOTH app.txt and remote.txt.
        val verifyDir = tempFolder.newFolder("verify-clone")
        engine.cloneRepository(remoteUrl, verifyDir)
        assertTrue(File(verifyDir, "app.txt").exists())
        assertTrue(File(verifyDir, "remote.txt").exists())

        // Helper classification checks
        assertTrue(GitEngine.isUnsupportedSshRemote("git@github.com:org/repo.git"))
        assertTrue(GitEngine.isUnsupportedSshRemote("ssh://git@github.com/org/repo.git"))
        assertFalse(GitEngine.isUnsupportedSshRemote("https://github.com/org/repo.git"))
        assertTrue(
            GitEngine.isRemoteMovedMessage(
                "refs/heads/main: REJECTED_OTHER_REASON cannot lock ref 'refs/heads/main': is at abc but expected def",
            ),
        )
        assertTrue(GitEngine.isAuthFailure("Push failed: GitHub authentication rejected."))
        assertTrue(GitEngine.isAuthFailure("not authorized"))
    }

    @Test
    fun gitEngine_stagePaths_handlesThousandsOfSmallFilesWithProgressAndGitIgnore() = runTest {
        val engine = GitEngine()
        val bareRemoteDir = tempFolder.newFolder("bulk-origin.git")
        org.eclipse.jgit.api.Git.init().setBare(true).setDirectory(bareRemoteDir).setInitialBranch("main").call().close()
        val remoteUrl = bareRemoteDir.toURI().toString()

        val repoDir = tempFolder.newFolder("bulk-repo")
        engine.initRepository(
            repoDir = repoDir,
            repoName = "bulk-repo",
            defaultBranch = "main",
            createInitialCommit = true,
            authorName = "Bulk Dev",
            authorEmail = "bulk@gitnconnect.local",
            remoteUrl = remoteUrl,
        )

        // Add .gitignore rule to verify stagePaths respects ignored files
        File(repoDir, ".gitignore").writeText("ignored/\n*.tmp\n")
        val paths = mutableListOf(".gitignore")
        val fileCount = 1500
        for (i in 0 until fileCount) {
            val sub = "pkg_${i / 50}"
            val dir = File(repoDir, sub)
            if (!dir.exists()) dir.mkdirs()
            val rel = "$sub/file_$i.txt"
            File(repoDir, rel).writeText("content $i\n")
            paths.add(rel)
        }
        val ignoredDir = File(repoDir, "ignored").apply { mkdirs() }
        File(ignoredDir, "cache.dat").writeText("skip me")
        File(repoDir, "scratch.tmp").writeText("skip me too")
        paths.add("ignored/cache.dat")
        paths.add("scratch.tmp")

        val progressEvents = mutableListOf<Pair<Int, Int>>()
        val stagedCount = engine.stagePaths(repoDir, paths) { done, total ->
            progressEvents.add(done to total)
        }

        assertEquals(fileCount + 1, stagedCount)
        assertTrue("Expected live progress callbacks", progressEvents.isNotEmpty())
        assertEquals(paths.size, progressEvents.last().first)

        val status = engine.getStatus(repoDir)
        assertEquals(fileCount + 1, status.staged.size)
        assertFalse(status.staged.any { it.path.startsWith("ignored/") || it.path.endsWith(".tmp") })

        val commit = engine.commit(repoDir, "feat: import $fileCount files", "Bulk Dev", "bulk@gitnconnect.local")
        assertTrue(commit.sha.isNotBlank())

        val pushRes = engine.push(repoDir)
        assertTrue("Expected bulk push to succeed: ${pushRes.message}", pushRes.success)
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
