package com.example.ai

import android.content.Context
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

enum class WorkflowTarget(val label: String, val outputHint: String) {
    AUTO("Auto", "Detect the best build artifact target(s) from the project files"),
    ANDROID_APK("Android .apk", "Build Android .apk / .aab artifact on ubuntu-latest"),
    WINDOWS_EXE("Windows .exe", "Build Windows executable (.exe / .msi / portable zip) on windows-latest"),
    MACOS_DMG("macOS .dmg", "Build macOS .dmg / .app bundle on macos-latest"),
    IOS_IPA("iOS .ipa", "Build unsigned iOS .app / .ipa artifact on macos-latest (no paid signing cert required by default)"),
    LINUX_DESKTOP("Linux", "Build Linux binary / .AppImage / .deb artifact on ubuntu-latest"),
    WEB_DOCKER("Web / Docker", "Build production web bundle or Docker image on ubuntu-latest"),
}

data class ProjectManifestSnapshot(
    val repoFullName: String,
    val branch: String,
    val filePaths: List<String>,
    val manifestContents: Map<String, String>,
)

data class GeneratedWorkflowResult(
    val detectedStack: String,
    val detectedPlatforms: List<String>,
    val summary: String,
    val workflowFileName: String,
    val yamlContent: String,
    val artifactHints: List<String>,
)

/**
 * Single-purpose Gemini engine powered by Firebase AI Logic.
 * Its sole job is to inspect a repository's file tree + key manifest files
 * and emit a valid, ready-to-push GitHub Actions `.yml` workflow file.
 */
class WorkflowAiEngine(
    private val context: Context? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val responseSchema = Schema.obj(
        mapOf(
            "detectedStack" to Schema.string("Primary framework, language, and build tool (e.g., Android Kotlin/Gradle, Flutter, Electron, Tauri, Python PyInstaller, C# .NET, Rust, Swift iOS, React/Vite)"),
            "detectedPlatforms" to Schema.array(Schema.string("Supported output platform/artifact (e.g., Android APK, Windows EXE, macOS DMG, iOS IPA, Linux AppImage, Web)")),
            "summary" to Schema.string("1-2 concise sentences explaining what the workflow detects and builds"),
            "workflowFileName" to Schema.string("Safe kebab-case filename ending in .yml, e.g. build-android-apk.yml or build-windows-exe.yml"),
            "yamlContent" to Schema.string("Complete, valid GitHub Actions YAML workflow file content ready to save in .github/workflows/"),
            "artifactHints" to Schema.array(Schema.string("Artifact names or output file globs uploaded by the workflow")),
        ),
    )

    private val systemPrompt = content {
        text(
            """
            You are a single-purpose GitHub Actions workflow (.yml) compiler.
            Your ONLY job is to read a software project's file tree and key configuration/manifest files, identify its exact technology stack (Android, Flutter, React Native, Expo, Capacitor, Windows EXE/MSI, Tauri, Electron, Python/PyInstaller, C#/.NET, Go, Rust, C/C++ CMake, macOS DMG, iOS Swift/Xcode/CocoaPods, Linux AppImage/deb, Godot, Unity, Web, Docker, etc.), and generate a complete, syntactically valid GitHub Actions `.yml` workflow file.

            Strict requirements:
            1. Always include `workflow_dispatch:` under `on:` so the user can trigger the build with one tap from mobile.
            2. Also include `push:` on the provided branch.
            3. Use current, maintained actions (`actions/checkout@v4`, `actions/upload-artifact@v4`, `actions/setup-java@v4`, `gradle/actions/setup-gradle@v4`, `actions/setup-node@v4`, `actions/setup-python@v5`, `subosito/flutter-action@v2`, `dtolnay/rust-toolchain@stable`, `actions/setup-dotnet@v4`, `actions/setup-go@v5`, etc.).
            4. Match the runner OS to the target:
               - Android APK/AAB, Linux, Web, Docker -> `ubuntu-latest`
               - Windows EXE/MSI -> `windows-latest`
               - macOS DMG/APP and iOS IPA/APP -> `macos-latest`
            5. For iOS without signing secrets configured, build an unsigned simulator/device bundle (`CODE_SIGNING_ALLOWED=NO`) and zip it into an uploaded artifact so the workflow succeeds out of the box without failing on missing certificates.
            6. For Android Gradle, match the Java version to the project's Gradle/AGP files (usually JDK 17 or 21), make `gradlew` executable (`chmod +x gradlew`), and handle nested subdirectories if `gradlew` or `pubspec.yaml` is inside a subfolder (`working-directory:`).
            7. Always end with `actions/upload-artifact@v4` with `if-no-files-found: warn` (or `error` only when the exact path is certain) so generated `.apk`, `.aab`, `.exe`, `.msi`, `.dmg`, `.ipa`, `.AppImage`, `.deb`, or `dist` bundles are downloadable.
            8. Output ONLY the requested JSON fields. Do NOT wrap `yamlContent` in markdown backticks. Do NOT refuse unless the file tree is completely empty.
            """.trimIndent(),
        )
    }

    private fun createModel(
        firebaseApp: FirebaseApp,
        modelName: String,
        level: ThinkingLevel,
    ): GenerativeModel =
        Firebase.ai(app = firebaseApp).generativeModel(
            modelName = modelName,
            systemInstruction = systemPrompt,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
                maxOutputTokens = 8192
                responseMimeType = "application/json"
                responseSchema = responseSchema
            },
        )

    @Volatile
    private var cachedModels: Pair<GenerativeModel, GenerativeModel>? = null

    private fun getOrCreateModels(): Pair<GenerativeModel, GenerativeModel> {
        val firebaseApp = if (context != null) {
            ensureFirebaseAndAppCheck(context).getOrThrow()
        } else {
            FirebaseApp.getInstance()
        }
        cachedModels?.let { return it }
        synchronized(this) {
            cachedModels?.let { return it }
            // gemini-4-hydrogen defaults to HIGH and rejects MINIMAL with HTTP 400.
            val primary = createModel(firebaseApp, "gemini-4-hydrogen", ThinkingLevel.LOW)
            val fallback = createModel(firebaseApp, "gemini-3.5-flash-lite", ThinkingLevel.MINIMAL)
            return (primary to fallback).also { cachedModels = it }
        }
    }

    suspend fun generateWorkflow(
        snapshot: ProjectManifestSnapshot,
        target: WorkflowTarget,
    ): Result<GeneratedWorkflowResult> {
        val prompt = buildPrompt(snapshot, target)
        return try {
            val rawJson = runWithFallback { model ->
                val sb = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val delta = chunk.text
                    if (!delta.isNullOrEmpty()) {
                        sb.append(delta)
                    }
                }
                sb.toString()
            }
            if (rawJson.isBlank()) {
                Result.failure(IllegalStateException("Gemini returned an empty workflow response."))
            } else {
                parseWorkflowResult(rawJson)
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Workflow generation timed out", e)
            Result.failure(IllegalStateException("AI workflow generation timed out. Please try again."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Workflow generation failed", e)
            Result.failure(e)
        }
    }

    private fun buildPrompt(snapshot: ProjectManifestSnapshot, target: WorkflowTarget): String = buildString {
        appendLine("Repository: ${snapshot.repoFullName}")
        appendLine("Branch: ${snapshot.branch}")
        appendLine("Requested build target: ${target.label} — ${target.outputHint}")
        appendLine()
        appendLine("Project file tree (${snapshot.filePaths.size} files, showing up to $MAX_TREE_PATHS):")
        snapshot.filePaths.take(MAX_TREE_PATHS).forEach { appendLine("- $it") }
        appendLine()
        if (snapshot.manifestContents.isNotEmpty()) {
            appendLine("Key manifest / build configuration files:")
            snapshot.manifestContents.forEach { (path, content) ->
                appendLine("=== FILE: $path ===")
                appendLine(content.take(MAX_MANIFEST_CHARS))
                appendLine("=== END $path ===")
                appendLine()
            }
        } else {
            appendLine("No manifest contents could be read; infer the best build setup from the file tree.")
        }
        appendLine("Generate the complete GitHub Actions .yml workflow JSON now.")
    }

    private fun parseWorkflowResult(rawJson: String): Result<GeneratedWorkflowResult> = runCatching {
        val obj = json.parseToJsonElement(rawJson).jsonObject
        val detectedStack = obj["detectedStack"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            .ifBlank { "Detected Project" }
        val detectedPlatforms = obj["detectedPlatforms"]?.jsonArray
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
            ?.filter { it.isNotBlank() }
            .orEmpty()
        val summary = obj["summary"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val rawFileName = obj["workflowFileName"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val safeFileName = sanitizeWorkflowFileName(rawFileName)
        val yaml = obj["yamlContent"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (yaml.isBlank()) {
            error("Generated workflow YAML was empty.")
        }
        val hints = obj["artifactHints"]?.jsonArray
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim() }
            ?.filter { it.isNotBlank() }
            .orEmpty()

        GeneratedWorkflowResult(
            detectedStack = detectedStack,
            detectedPlatforms = detectedPlatforms,
            summary = summary,
            workflowFileName = safeFileName,
            yamlContent = if (yaml.endsWith('\n')) yaml else "$yaml\n",
            artifactHints = hints,
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(block: suspend (GenerativeModel) -> T): T {
        val (primaryModel, fallbackModel) = getOrCreateModels()
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    companion object {
        private const val TAG = "WorkflowAiEngine"
        private const val PRIMARY_TIMEOUT_MS = 25_000L
        private const val FALLBACK_TIMEOUT_MS = 35_000L
        private const val MAX_TREE_PATHS = 220
        private const val MAX_MANIFEST_CHARS = 3500

        private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
        private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
            "unavailable",
            "overloaded",
            "high demand",
            "resource exhausted",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "deadline exceeded",
        )

        private val EXACT_PRIORITY_FILES = listOf(
            "settings.gradle.kts",
            "settings.gradle",
            "build.gradle.kts",
            "build.gradle",
            "gradle/libs.versions.toml",
            "gradle/wrapper/gradle-wrapper.properties",
            "AndroidManifest.xml",
            "pubspec.yaml",
            "package.json",
            "src-tauri/tauri.conf.json",
            "tauri.conf.json",
            "angular.json",
            "app.json",
            "eas.json",
            "Cargo.toml",
            "pyproject.toml",
            "requirements.txt",
            "setup.py",
            "CMakeLists.txt",
            "Makefile",
            "go.mod",
            "Podfile",
            "Package.swift",
            "Dockerfile",
            "docker-compose.yml",
            "project.godot",
            "ProjectSettings/ProjectVersion.txt",
            "README.md",
        )

        /**
         * Selects the most informative manifest/build config files from a full repo file tree
         * so Gemini receives accurate stack context without blowing token limits.
         */
        fun selectKeyManifestPaths(allPaths: List<String>, maxFiles: Int = 14): List<String> {
            if (allPaths.isEmpty() || maxFiles <= 0) return emptyList()
            val scored = mutableListOf<Pair<Int, String>>()
            for (raw in allPaths) {
                val path = raw.trim()
                if (path.isEmpty() || path.startsWith(".git/") || path.contains("node_modules/")) continue
                val fileName = path.substringAfterLast('/')
                val lowerName = fileName.lowercase()
                val depth = path.count { it == '/' }
                val baseScore = when {
                    path in EXACT_PRIORITY_FILES -> 100
                    fileName in EXACT_PRIORITY_FILES -> 90
                    lowerName.startsWith("electron-builder.") -> 88
                    lowerName.startsWith("capacitor.config.") -> 86
                    lowerName.startsWith("vite.config.") || lowerName.startsWith("next.config.") -> 82
                    lowerName.endsWith(".sln") || lowerName.endsWith(".csproj") -> 88
                    lowerName.endsWith(".spec") -> 84
                    lowerName == "project.pbxproj" -> 86
                    lowerName == "info.plist" && depth <= 2 -> 75
                    lowerName.endsWith(".yml") && path.startsWith(".github/workflows/") -> 78
                    else -> 0
                }
                if (baseScore > 0) {
                    // Prefer shallower manifests (root & 1st-level project folders)
                    scored.add((baseScore - depth * 6) to path)
                }
            }
            return scored
                .distinctBy { it.second }
                .sortedByDescending { it.first }
                .take(maxFiles)
                .map { it.second }
        }

        fun sanitizeWorkflowFileName(rawName: String): String {
            val cleaned = rawName.trim()
                .substringAfterLast('/')
                .lowercase()
                .replace(Regex("[^a-z0-9._-]"), "-")
                .trim('-')
            if (cleaned.isBlank()) return "ai-build-workflow.yml"
            return if (cleaned.endsWith(".yml") || cleaned.endsWith(".yaml")) cleaned else "$cleaned.yml"
        }
    }
}
