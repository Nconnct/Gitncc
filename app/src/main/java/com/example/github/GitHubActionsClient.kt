package com.example.github

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

@Serializable
data class GitHubWorkflow(
    val id: Long,
    val name: String,
    val path: String,
    val state: String,
    val htmlUrl: String = "",
) {
    val isApkBuildLikely: Boolean
        get() {
            val haystack = "$name $path".lowercase()
            return haystack.contains("apk") ||
                haystack.contains("android") ||
                haystack.contains("build") ||
                haystack.contains("gradle") ||
                haystack.contains("flutter")
        }
}

@Serializable
data class GitHubWorkflowRun(
    val id: Long,
    val workflowId: Long,
    val name: String,
    val runNumber: Int,
    val status: String, // queued, in_progress, completed, waiting
    val conclusion: String, // success, failure, cancelled, skipped, ""
    val headBranch: String,
    val headSha: String,
    val displayTitle: String,
    val event: String,
    val htmlUrl: String,
    val createdAt: String,
    val updatedAt: String,
) {
    val isActive: Boolean
        get() = status == "queued" || status == "in_progress" || status == "waiting" || status == "requested"
}

@Serializable
data class GitHubWorkflowStep(
    val name: String,
    val status: String,
    val conclusion: String,
    val number: Int,
)

@Serializable
data class GitHubWorkflowJob(
    val id: Long,
    val name: String,
    val status: String,
    val conclusion: String,
    val steps: List<GitHubWorkflowStep> = emptyList(),
)

@Serializable
data class GitHubArtifact(
    val id: Long,
    val name: String,
    val sizeInBytes: Long,
    val archiveDownloadUrl: String,
    val expired: Boolean = false,
    val createdAt: String = "",
)

enum class ApkProjectType(val label: String) {
    ANDROID_GRADLE("Android Gradle (Kotlin/Java)"),
    FLUTTER("Flutter Mobile"),
}

data class SavedApkResult(
    val fileName: String,
    val sizeBytes: Long,
    val uriString: String,
    val savedLocationLabel: String,
    val mimeType: String = "application/octet-stream",
    val artifactId: Long = 0L,
)

class GitHubActionsClient {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    // Separate client with followRedirects = false so we never forward Authorization header to blob storage.
    private val rawRedirectClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.MINUTES)
        .writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.MINUTES)
        .writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private fun Request.Builder.withGitHubHeaders(token: String): Request.Builder = this
        .addHeader("Accept", "application/vnd.github+json")
        .addHeader("Authorization", "Bearer ${token.trim()}")
        .addHeader("X-GitHub-Api-Version", "2022-11-28")

    suspend fun listBranches(
        token: String,
        owner: String,
        repo: String,
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/branches?per_page=50")
                .withGitHubHeaders(token)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Failed to load branches (HTTP ${resp.code}): ${extractMessage(body)}")
                json.parseToJsonElement(body).jsonArray.mapNotNull {
                    it.jsonObject["name"]?.jsonPrimitive?.contentOrNull
                }
            }
        }
    }

    suspend fun listWorkflows(
        token: String,
        owner: String,
        repo: String,
    ): Result<List<GitHubWorkflow>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/actions/workflows?per_page=50")
                .withGitHubHeaders(token)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Failed to load workflows (HTTP ${resp.code}): ${extractMessage(body)}")
                val arr = json.parseToJsonElement(body).jsonObject["workflows"]?.jsonArray ?: return@use emptyList()
                arr.map { el ->
                    val obj = el.jsonObject
                    GitHubWorkflow(
                        id = obj["id"]?.jsonPrimitive?.longOrNull ?: 0L,
                        name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        path = obj["path"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        state = obj["state"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        htmlUrl = obj["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    )
                }.sortedByDescending { it.isApkBuildLikely }
            }
        }
    }

    suspend fun listWorkflowRuns(
        token: String,
        owner: String,
        repo: String,
    ): Result<List<GitHubWorkflowRun>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/actions/runs?per_page=20")
                .withGitHubHeaders(token)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Failed to load workflow runs (HTTP ${resp.code}): ${extractMessage(body)}")
                val arr = json.parseToJsonElement(body).jsonObject["workflow_runs"]?.jsonArray ?: return@use emptyList()
                arr.map { el ->
                    val obj = el.jsonObject
                    GitHubWorkflowRun(
                        id = obj["id"]?.jsonPrimitive?.longOrNull ?: 0L,
                        workflowId = obj["workflow_id"]?.jsonPrimitive?.longOrNull ?: 0L,
                        name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        runNumber = obj["run_number"]?.jsonPrimitive?.intOrNull ?: 0,
                        status = obj["status"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        conclusion = obj["conclusion"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        headBranch = obj["head_branch"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        headSha = obj["head_sha"]?.jsonPrimitive?.contentOrNull.orEmpty().take(7),
                        displayTitle = obj["display_title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        event = obj["event"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        htmlUrl = obj["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        createdAt = obj["created_at"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        updatedAt = obj["updated_at"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    )
                }
            }
        }
    }

    suspend fun listRunJobs(
        token: String,
        owner: String,
        repo: String,
        runId: Long,
    ): Result<List<GitHubWorkflowJob>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/actions/runs/$runId/jobs?per_page=20")
                .withGitHubHeaders(token)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Failed to load jobs (HTTP ${resp.code}): ${extractMessage(body)}")
                val arr = json.parseToJsonElement(body).jsonObject["jobs"]?.jsonArray ?: return@use emptyList()
                arr.map { el ->
                    val obj = el.jsonObject
                    val steps = obj["steps"]?.jsonArray?.map { s ->
                        val so = s.jsonObject
                        GitHubWorkflowStep(
                            name = so["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            status = so["status"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            conclusion = so["conclusion"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            number = so["number"]?.jsonPrimitive?.intOrNull ?: 0,
                        )
                    }.orEmpty()
                    GitHubWorkflowJob(
                        id = obj["id"]?.jsonPrimitive?.longOrNull ?: 0L,
                        name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        status = obj["status"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        conclusion = obj["conclusion"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        steps = steps,
                    )
                }
            }
        }
    }

    suspend fun listRunArtifacts(
        token: String,
        owner: String,
        repo: String,
        runId: Long,
    ): Result<List<GitHubArtifact>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/actions/runs/$runId/artifacts?per_page=50")
                .withGitHubHeaders(token)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Failed to load artifacts (HTTP ${resp.code}): ${extractMessage(body)}")
                val arr = json.parseToJsonElement(body).jsonObject["artifacts"]?.jsonArray ?: return@use emptyList()
                arr.map { el ->
                    val obj = el.jsonObject
                    GitHubArtifact(
                        id = obj["id"]?.jsonPrimitive?.longOrNull ?: 0L,
                        name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        sizeInBytes = obj["size_in_bytes"]?.jsonPrimitive?.longOrNull ?: 0L,
                        archiveDownloadUrl = obj["archive_download_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        expired = obj["expired"]?.jsonPrimitive?.contentOrNull == "true",
                        createdAt = obj["created_at"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    )
                }
            }
        }
    }

    suspend fun dispatchWorkflow(
        token: String,
        owner: String,
        repo: String,
        workflowId: Long,
        ref: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildJsonObject {
                put("ref", JsonPrimitive(ref.trim()))
            }.toString()
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/actions/workflows/$workflowId/dispatches")
                .withGitHubHeaders(token)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    val msg = if (resp.code == 422) {
                        "Workflow does not support manual runs yet (missing 'workflow_dispatch:' trigger on branch '$ref')."
                    } else if (resp.code == 403 || resp.code == 404) {
                        "Missing 'workflow' or 'repo' permission. Sign out and sign in again to run Actions."
                    } else {
                        "Failed to trigger build (HTTP ${resp.code}): ${extractMessage(body)}"
                    }
                    error(msg)
                }
            }
        }
    }

    suspend fun rerunWorkflow(
        token: String,
        owner: String,
        repo: String,
        runId: Long,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/actions/runs/$runId/rerun")
                .withGitHubHeaders(token)
                .post("{}".toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    error("Re-run failed (HTTP ${resp.code}): ${extractMessage(body)}")
                }
            }
        }
    }

    suspend fun cancelWorkflowRun(
        token: String,
        owner: String,
        repo: String,
        runId: Long,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/actions/runs/$runId/cancel")
                .withGitHubHeaders(token)
                .post("{}".toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    error("Cancel failed (HTTP ${resp.code}): ${extractMessage(body)}")
                }
            }
        }
    }

    suspend fun detectProjectType(
        token: String,
        owner: String,
        repo: String,
        ref: String,
    ): ApkProjectType = withContext(Dispatchers.IO) {
        val hasPubspec = getFileSha(token, owner, repo, "pubspec.yaml", ref) != null
        if (hasPubspec) ApkProjectType.FLUTTER else ApkProjectType.ANDROID_GRADLE
    }

    suspend fun getFileSha(
        token: String,
        owner: String,
        repo: String,
        path: String,
        ref: String,
    ): String? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/contents/$path?ref=$ref")
                .withGitHubHeaders(token)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                json.parseToJsonElement(body).jsonObject["sha"]?.jsonPrimitive?.contentOrNull
            }
        }.getOrNull()
    }

    suspend fun commitApkBuildWorkflow(
        token: String,
        owner: String,
        repo: String,
        branch: String,
        projectType: ApkProjectType,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val path = ".github/workflows/build-apk.yml"
            val existingSha = getFileSha(token, owner, repo, path, branch)
            val yaml = ApkWorkflowTemplates.forProjectType(projectType, branch)
            val encoded = Base64.encodeToString(yaml.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

            val payload = buildJsonObject {
                put("message", JsonPrimitive("ci: add GitHub Actions APK build workflow"))
                put("content", JsonPrimitive(encoded))
                put("branch", JsonPrimitive(branch))
                if (!existingSha.isNullOrBlank()) {
                    put("sha", JsonPrimitive(existingSha))
                }
            }.toString()

            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/contents/$path")
                .withGitHubHeaders(token)
                .put(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val msg = if (resp.code == 403 || resp.code == 404) {
                        "Missing 'workflow' permission to push .github/workflows/build-apk.yml. Sign out and sign back in to grant full access."
                    } else {
                        "Failed to add workflow (HTTP ${resp.code}): ${extractMessage(body)}"
                    }
                    error(msg)
                }
                path
            }
        }
    }

    suspend fun listRepoFileTree(
        token: String,
        owner: String,
        repo: String,
        branch: String,
    ): Result<List<String>> = withContext(Dispatchers.IO) {
        runCatching {
            val encodedBranch = java.net.URLEncoder.encode(branch, "UTF-8").replace("+", "%20")
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/git/trees/$encodedBranch?recursive=1")
                .withGitHubHeaders(token)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Failed to scan repo files (HTTP ${resp.code}): ${extractMessage(body)}")
                val tree = json.parseToJsonElement(body).jsonObject["tree"]?.jsonArray ?: return@use emptyList()
                tree.mapNotNull { el ->
                    val obj = el.jsonObject
                    val type = obj["type"]?.jsonPrimitive?.contentOrNull
                    val path = obj["path"]?.jsonPrimitive?.contentOrNull
                    if (type == "blob" && !path.isNullOrBlank()) path else null
                }
            }
        }
    }

    suspend fun readRepoFileText(
        token: String,
        owner: String,
        repo: String,
        path: String,
        ref: String,
        maxChars: Int = 5000,
    ): String? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/contents/$path?ref=$ref")
                .withGitHubHeaders(token)
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                val obj = json.parseToJsonElement(body).jsonObject
                val contentB64 = obj["content"]?.jsonPrimitive?.contentOrNull ?: return@use null
                val decoded = String(
                    Base64.decode(contentB64.replace("\n", "").replace("\r", ""), Base64.DEFAULT),
                    Charsets.UTF_8,
                )
                decoded.take(maxChars)
            }
        }.getOrNull()
    }

    suspend fun commitCustomWorkflowFile(
        token: String,
        owner: String,
        repo: String,
        branch: String,
        fileName: String,
        yamlContent: String,
        commitMessage: String = "ci: add AI-generated build workflow",
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val safeName = fileName.trim()
                .substringAfterLast('/')
                .replace(Regex("[^a-zA-Z0-9._-]"), "-")
                .let { if (it.endsWith(".yml") || it.endsWith(".yaml")) it else "$it.yml" }
                .ifBlank { "ai-build.yml" }
            val path = ".github/workflows/$safeName"
            val existingSha = getFileSha(token, owner, repo, path, branch)
            val encoded = Base64.encodeToString(yamlContent.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

            val payload = buildJsonObject {
                put("message", JsonPrimitive(commitMessage))
                put("content", JsonPrimitive(encoded))
                put("branch", JsonPrimitive(branch))
                if (!existingSha.isNullOrBlank()) {
                    put("sha", JsonPrimitive(existingSha))
                }
            }.toString()

            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repo/contents/$path")
                .withGitHubHeaders(token)
                .put(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val msg = if (resp.code == 403 || resp.code == 404) {
                        "Missing 'workflow' permission to push $path. Sign out and sign back in to grant full access."
                    } else {
                        "Failed to push workflow (HTTP ${resp.code}): ${extractMessage(body)}"
                    }
                    error(msg)
                }
                path
            }
        }
    }

    suspend fun downloadArtifactZip(
        token: String,
        archiveDownloadUrl: String,
        destZipFile: File,
        expectedSizeBytes: Long = 0L,
        fallbackOwner: String = "",
        fallbackRepo: String = "",
        artifactId: Long = 0L,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val initialUrl = archiveDownloadUrl.trim().ifBlank {
                if (fallbackOwner.isNotBlank() && fallbackRepo.isNotBlank() && artifactId > 0L) {
                    "https://api.github.com/repos/$fallbackOwner/$fallbackRepo/actions/artifacts/$artifactId/zip"
                } else {
                    error("Artifact download URL is missing.")
                }
            }

            var currentUrl = initialUrl
            var redirectCount = 0
            val maxRedirects = 6

            while (true) {
                val isGitHubApiHost = runCatching {
                    URI(currentUrl).host.equals("api.github.com", ignoreCase = true)
                }.getOrDefault(false)

                val reqBuilder = Request.Builder()
                    .url(currentUrl)
                    .get()
                if (isGitHubApiHost) {
                    reqBuilder.withGitHubHeaders(token)
                }

                val activeClient = if (isGitHubApiHost) rawRedirectClient else downloadClient
                var nextUrl: String? = null
                var finishedFile: File? = null

                activeClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.code in 301..308) {
                        val location = resp.header("Location")?.trim()
                        if (location.isNullOrBlank()) {
                            error("GitHub redirected without a download location (HTTP ${resp.code}).")
                        }
                        if (redirectCount >= maxRedirects) {
                            error("Too many redirects while downloading artifact.")
                        }
                        nextUrl = runCatching {
                            URI(currentUrl).resolve(location).toString()
                        }.getOrDefault(location)
                        redirectCount++
                    } else if (resp.isSuccessful) {
                        val body = resp.body ?: error("Empty artifact response from server.")
                        val contentLength = body.contentLength().takeIf { it > 0L } ?: expectedSizeBytes
                        destZipFile.parentFile?.mkdirs()
                        if (destZipFile.exists()) destZipFile.delete()
                        body.byteStream().use { input ->
                            FileOutputStream(destZipFile).use { out ->
                                val buffer = ByteArray(32 * 1024)
                                var totalRead = 0L
                                var lastReported = 0L
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    out.write(buffer, 0, read)
                                    totalRead += read
                                    if (totalRead - lastReported >= 64 * 1024L || totalRead == contentLength) {
                                        lastReported = totalRead
                                        onProgress(totalRead, contentLength)
                                    }
                                }
                                out.flush()
                                onProgress(totalRead, if (contentLength > 0L) contentLength else totalRead)
                            }
                        }
                        if (!destZipFile.exists() || destZipFile.length() == 0L) {
                            error("Downloaded artifact file was empty.")
                        }
                        finishedFile = destZipFile
                    } else {
                        val errBody = resp.body?.string().orEmpty()
                        val msg = when (resp.code) {
                            401 -> "GitHub sign-in expired. Please sign out and sign back in."
                            403 -> "Permission denied downloading artifact (HTTP 403). Sign out and sign in again to grant full 'repo' access."
                            404 -> "Artifact not found or no longer available (HTTP 404)."
                            410 -> "This artifact has expired on GitHub and can no longer be downloaded."
                            else -> "Artifact download failed (HTTP ${resp.code}): ${extractMessage(errBody)}"
                        }
                        error(msg)
                    }
                }

                if (finishedFile != null) return@runCatching finishedFile!!
                currentUrl = nextUrl ?: error("No download URL received.")
            }
            @Suppress("UNREACHABLE_CODE")
            destZipFile
        }
    }

    private fun extractMessage(body: String): String =
        runCatching {
            json.parseToJsonElement(body).jsonObject["message"]?.jsonPrimitive?.contentOrNull
        }.getOrNull() ?: body.take(160)
}

object ApkWorkflowTemplates {
    fun forProjectType(type: ApkProjectType, branch: String): String = when (type) {
        ApkProjectType.ANDROID_GRADLE -> androidGradleWorkflow(branch)
        ApkProjectType.FLUTTER -> flutterWorkflow(branch)
    }

    fun androidGradleWorkflow(branch: String = "main"): String = """
name: Build Android APK

on:
  workflow_dispatch:
  push:
    branches:
      - $branch

jobs:
  build-apk:
    name: Build APK
    runs-on: ubuntu-latest

    steps:
      - name: Checkout repository
        uses: actions/checkout@v4

      - name: Set up JDK 21
        uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: "21"

      - name: Setup Gradle caching
        uses: gradle/actions/setup-gradle@v4

      - name: Make gradlew executable
        run: chmod +x gradlew

      - name: Build Debug APK
        run: ./gradlew assembleDebug

      - name: Collect APKs
        run: |
          mkdir -p dist
          find . -path "*/outputs/apk/*.apk" -type f -exec cp {} dist/ \;
          ls -lh dist/

      - name: Upload APK artifact
        uses: actions/upload-artifact@v4
        with:
          name: app-debug-apk
          path: dist/*.apk
          if-no-files-found: error
""".trimIndent() + "\n"

    fun flutterWorkflow(branch: String = "main"): String = """
name: Build Flutter APK

on:
  workflow_dispatch:
  push:
    branches:
      - $branch

jobs:
  build-apk:
    name: Build Flutter APK
    runs-on: ubuntu-latest

    steps:
      - name: Checkout repository
        uses: actions/checkout@v4

      - name: Set up JDK 17
        uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: "17"

      - name: Set up Flutter
        uses: subosito/flutter-action@v2
        with:
          channel: stable
          cache: true

      - name: Install packages
        run: flutter pub get

      - name: Build Release APK
        run: flutter build apk --release

      - name: Upload APK artifact
        uses: actions/upload-artifact@v4
        with:
          name: flutter-release-apk
          path: build/app/outputs/flutter-apk/*.apk
          if-no-files-found: error
""".trimIndent() + "\n"
}

object ApkDownloadHelper {
    private val EXTRACTABLE_EXTENSIONS = listOf(
        ".apk",
        ".aab",
        ".exe",
        ".msi",
        ".dmg",
        ".ipa",
        ".appimage",
        ".deb",
        ".rpm",
        ".tar.gz",
        ".pkg",
        ".jar",
    )

    fun isExtractableBuildFile(entryName: String): Boolean {
        val lower = entryName.lowercase()
        return EXTRACTABLE_EXTENSIONS.any { lower.endsWith(it) }
    }

    fun guessMimeType(fileName: String): String {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".apk") -> "application/vnd.android.package-archive"
            lower.endsWith(".zip") -> "application/zip"
            lower.endsWith(".tar.gz") || lower.endsWith(".tgz") -> "application/gzip"
            lower.endsWith(".pdf") -> "application/pdf"
            lower.endsWith(".txt") || lower.endsWith(".log") -> "text/plain"
            else -> "application/octet-stream"
        }
    }

    suspend fun extractAndSaveToDownloads(
        context: Context,
        zipFile: File,
        artifactName: String,
        artifactId: Long = 0L,
    ): Result<List<SavedApkResult>> = withContext(Dispatchers.IO) {
        runCatching {
            val saved = mutableListOf<SavedApkResult>()
            val isRealZip = runCatching {
                ZipFile(zipFile).use { zf ->
                    val entries = zf.entries()
                    while (entries.hasMoreElements()) {
                        val entry = entries.nextElement()
                        if (!entry.isDirectory && isExtractableBuildFile(entry.name)) {
                            val baseName = File(entry.name).name.ifBlank { "$artifactName.bin" }
                            val safeName = baseName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                            val tempOut = File(context.cacheDir, "artifact_ext_${artifactId}_$safeName")
                            try {
                                zf.getInputStream(entry).use { input ->
                                    FileOutputStream(tempOut).use { out -> input.copyTo(out) }
                                }
                                if (tempOut.length() > 0L) {
                                    val mime = guessMimeType(safeName)
                                    saved.add(saveFileToDownloads(context, tempOut, safeName, mime, artifactId))
                                }
                            } finally {
                                tempOut.delete()
                            }
                        }
                    }
                    true
                }
            }.getOrDefault(false)

            if (saved.isEmpty()) {
                val ext = if (isRealZip) ".zip" else ""
                val rawName = artifactName.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "build_artifact" }
                val safeName = if (ext.isNotEmpty() && !rawName.lowercase().endsWith(".zip")) "$rawName$ext" else rawName
                val mime = if (isRealZip) "application/zip" else guessMimeType(safeName)
                saved.add(saveFileToDownloads(context, zipFile, safeName, mime, artifactId))
            }
            saved
        }
    }

    private fun saveFileToDownloads(
        context: Context,
        source: File,
        displayName: String,
        mimeType: String,
        artifactId: Long,
    ): SavedApkResult {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/GitNconnect")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri: Uri = runCatching {
                resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            }.getOrNull() ?: run {
                // Retry with generic binary MIME type if provider rejects extension-specific MIME
                values.put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            } ?: error("Could not create '$displayName' in Downloads")

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    source.inputStream().use { input -> input.copyTo(out) }
                } ?: error("Could not open Downloads stream for '$displayName'")

                val finishValues = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(uri, finishValues, null, null)
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }

            SavedApkResult(
                fileName = displayName,
                sizeBytes = source.length(),
                uriString = uri.toString(),
                savedLocationLabel = "Downloads/GitNconnect/$displayName",
                mimeType = mimeType,
                artifactId = artifactId,
            )
        } else {
            val dir = File(
                context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
                "GitNconnect",
            ).apply { mkdirs() }
            val dest = File(dir, displayName)
            source.copyTo(dest, overwrite = true)
            SavedApkResult(
                fileName = displayName,
                sizeBytes = dest.length(),
                uriString = Uri.fromFile(dest).toString(),
                savedLocationLabel = "Downloads/GitNconnect/$displayName",
                mimeType = mimeType,
                artifactId = artifactId,
            )
        }
    }
}
