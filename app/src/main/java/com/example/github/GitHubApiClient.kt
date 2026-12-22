package com.example.github

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

@Serializable
data class GitHubUser(
    val login: String,
    val name: String = "",
    val email: String = "",
    val avatarUrl: String = "",
    val publicRepos: Int = 0,
    val privateRepos: Int = 0,
    val grantedScopes: String = "",
)

@Serializable
data class GitHubRepo(
    val id: Long,
    val name: String,
    val fullName: String,
    val description: String = "",
    val homepage: String = "",
    val cloneUrl: String,
    val htmlUrl: String,
    val defaultBranch: String = "main",
    val isPrivate: Boolean = false,
    val language: String = "",
    val stargazersCount: Int = 0,
    val updatedAt: String = "",
    val ownerLogin: String = "",
    val hasIssues: Boolean = true,
    val hasWiki: Boolean = true,
    val archived: Boolean = false,
    val topics: List<String> = emptyList(),
)

@Serializable
data class GitHubIssue(
    val id: Long,
    val number: Int,
    val title: String,
    val body: String = "",
    val state: String = "open",
    val authorLogin: String = "",
    val htmlUrl: String = "",
    val commentsCount: Int = 0,
    val isPullRequest: Boolean = false,
    val updatedAt: String = "",
)

@Serializable
data class GitHubPullRequest(
    val id: Long,
    val number: Int,
    val title: String,
    val state: String = "open",
    val authorLogin: String = "",
    val headBranch: String = "",
    val baseBranch: String = "",
    val htmlUrl: String = "",
    val draft: Boolean = false,
)

data class GitHubDeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresInSeconds: Int,
    val intervalSeconds: Int,
)

data class GitHubOAuthToken(
    val accessToken: String,
    val refreshToken: String = "",
    val expiresInSeconds: Long = 0L,
    val refreshTokenExpiresInSeconds: Long = 0L,
    val scope: String = "",
)

class GitHubAuthException(
    val statusCode: Int,
    override val message: String,
    val errorCode: String = "",
) : IllegalStateException(message)

sealed class DevicePollResult {
    data class Authorized(val token: GitHubOAuthToken) : DevicePollResult() {
        val accessToken: String get() = token.accessToken
    }
    data object Pending : DevicePollResult()
    data class SlowDown(val intervalSeconds: Int) : DevicePollResult()
    data class TransientError(val message: String) : DevicePollResult()
    data class FatalError(val message: String) : DevicePollResult()
}

class GitHubApiClient {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    suspend fun fetchAuthenticatedUser(token: String): Result<GitHubUser> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/user")
                .addHeader("Accept", "application/vnd.github+json")
                .addHeader("Authorization", "Bearer ${token.trim()}")
                .addHeader("X-GitHub-Api-Version", "2022-11-28")
                .get()
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw GitHubAuthException(
                        statusCode = resp.code,
                        message = "GitHub auth failed (HTTP ${resp.code}): ${extractMessage(body)}",
                    )
                }
                val scopesHeader = resp.header("X-OAuth-Scopes").orEmpty().trim()
                val obj = json.parseToJsonElement(body).jsonObject
                val login = obj["login"]?.jsonPrimitive?.contentOrNull
                    ?: error("Invalid GitHub user response")
                val name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                var email = obj["email"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (email.isBlank()) {
                    email = fetchPrimaryEmail(token).orEmpty()
                }
                GitHubUser(
                    login = login,
                    name = name.ifBlank { login },
                    email = email.ifBlank { "$login@users.noreply.github.com" },
                    avatarUrl = obj["avatar_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    publicRepos = obj["public_repos"]?.jsonPrimitive?.intOrNull ?: 0,
                    privateRepos = obj["total_private_repos"]?.jsonPrimitive?.intOrNull ?: 0,
                    grantedScopes = scopesHeader,
                )
            }
        }
    }

    private fun fetchPrimaryEmail(token: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/user/emails")
                .addHeader("Accept", "application/vnd.github+json")
                .addHeader("Authorization", "Bearer ${token.trim()}")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val arr = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonArray
                val primary = arr.firstOrNull {
                    it.jsonObject["primary"]?.jsonPrimitive?.contentOrNull == "true"
                } ?: arr.firstOrNull()
                primary?.jsonObject?.get("email")?.jsonPrimitive?.contentOrNull
            }
        }.getOrNull()
    }

    suspend fun fetchAllRepositories(token: String): Result<List<GitHubRepo>> = withContext(Dispatchers.IO) {
        runCatching {
            val all = mutableListOf<GitHubRepo>()
            var page = 1
            while (page <= 5) {
                val req = Request.Builder()
                    .url("https://api.github.com/user/repos?per_page=100&page=$page&sort=updated&affiliation=owner,collaborator,organization_member")
                    .addHeader("Accept", "application/vnd.github+json")
                    .addHeader("Authorization", "Bearer ${token.trim()}")
                    .addHeader("X-GitHub-Api-Version", "2022-11-28")
                    .get()
                    .build()

                val pageItems = client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw GitHubAuthException(
                            statusCode = resp.code,
                            message = "Failed to load repositories (HTTP ${resp.code}): ${extractMessage(body)}",
                        )
                    }
                    val arr = json.parseToJsonElement(body).jsonArray
                    arr.map { el ->
                        parseRepo(el.jsonObject)
                    }
                }
                all.addAll(pageItems)
                if (pageItems.size < 100) break
                page++
            }
            all
        }
    }

    suspend fun createRepository(
        token: String,
        name: String,
        description: String,
        isPrivate: Boolean,
        autoInit: Boolean = true,
    ): Result<GitHubRepo> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildJsonObject {
                put("name", JsonPrimitive(name.trim()))
                put("description", JsonPrimitive(description.trim()))
                put("private", JsonPrimitive(isPrivate))
                put("auto_init", JsonPrimitive(autoInit))
            }.toString()

            val req = Request.Builder()
                .url("https://api.github.com/user/repos")
                .addHeader("Accept", "application/vnd.github+json")
                .addHeader("Authorization", "Bearer ${token.trim()}")
                .addHeader("X-GitHub-Api-Version", "2022-11-28")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val scopesHeader = resp.header("X-OAuth-Scopes").orEmpty()
                    val msg = if ((resp.code == 404 || resp.code == 403) && !scopesHeader.contains("repo")) {
                        "Your GitHub sign-in is missing the 'repo' permission. Please sign out and sign in again to allow creating repositories & running Actions."
                    } else {
                        "Failed to create repository (HTTP ${resp.code}): ${extractMessage(body)}"
                    }
                    error(msg)
                }
                parseRepo(json.parseToJsonElement(body).jsonObject)
            }
        }
    }

    suspend fun updateRepository(
        token: String,
        owner: String,
        currentRepoName: String,
        newName: String,
        description: String,
        homepage: String,
        isPrivate: Boolean,
        defaultBranch: String,
        hasIssues: Boolean,
        hasWiki: Boolean,
        archived: Boolean,
        topics: List<String>,
    ): Result<GitHubRepo> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildJsonObject {
                put("name", JsonPrimitive(newName.trim()))
                put("description", JsonPrimitive(description.trim()))
                put("homepage", JsonPrimitive(homepage.trim()))
                put("private", JsonPrimitive(isPrivate))
                if (defaultBranch.isNotBlank()) {
                    put("default_branch", JsonPrimitive(defaultBranch.trim()))
                }
                put("has_issues", JsonPrimitive(hasIssues))
                put("has_wiki", JsonPrimitive(hasWiki))
                put("archived", JsonPrimitive(archived))
            }.toString()

            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$currentRepoName")
                .addHeader("Accept", "application/vnd.github+json")
                .addHeader("Authorization", "Bearer ${token.trim()}")
                .addHeader("X-GitHub-Api-Version", "2022-11-28")
                .patch(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            var updated = client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val scopesHeader = resp.header("X-OAuth-Scopes").orEmpty()
                    val msg = if ((resp.code == 403 || resp.code == 404) && !hasRequiredRepoScope(scopesHeader)) {
                        "Missing 'repo' permission to edit repository settings. Sign out and sign in again."
                    } else {
                        "Failed to update repository (HTTP ${resp.code}): ${extractMessage(body)}"
                    }
                    error(msg)
                }
                parseRepo(json.parseToJsonElement(body).jsonObject)
            }

            // Update topics cleanly using the dedicated topics endpoint
            val cleanTopics = topics.map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct()
            val topicsPayload = buildJsonObject {
                put(
                    "names",
                    kotlinx.serialization.json.JsonArray(cleanTopics.map { JsonPrimitive(it) }),
                )
            }.toString()
            val topicsReq = Request.Builder()
                .url("https://api.github.com/repos/$owner/${updated.name}/topics")
                .addHeader("Accept", "application/vnd.github+json")
                .addHeader("Authorization", "Bearer ${token.trim()}")
                .addHeader("X-GitHub-Api-Version", "2022-11-28")
                .put(topicsPayload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            runCatching {
                client.newCall(topicsReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        updated = updated.copy(topics = cleanTopics)
                    }
                }
            }
            updated
        }
    }

    suspend fun deleteRepository(
        token: String,
        owner: String,
        repoName: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repoName")
                .addHeader("Accept", "application/vnd.github+json")
                .addHeader("Authorization", "Bearer ${token.trim()}")
                .addHeader("X-GitHub-Api-Version", "2022-11-28")
                .delete()
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    val scopesHeader = resp.header("X-OAuth-Scopes").orEmpty()
                    val msg = if (resp.code == 403 && !hasDeleteRepoScope(scopesHeader)) {
                        "Your current GitHub sign-in is missing the 'delete_repo' permission. Sign out and sign back in to allow deleting repositories."
                    } else {
                        "Failed to delete repository (HTTP ${resp.code}): ${extractMessage(body)}"
                    }
                    error(msg)
                }
            }
        }
    }

    suspend fun setRepositoryStarred(
        token: String,
        owner: String,
        repoName: String,
        starred: Boolean,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val builder = Request.Builder()
                .url("https://api.github.com/user/starred/$owner/$repoName")
                .addHeader("Accept", "application/vnd.github+json")
                .addHeader("Authorization", "Bearer ${token.trim()}")
                .addHeader("X-GitHub-Api-Version", "2022-11-28")
            val req = if (starred) {
                builder.put("".toRequestBody(null)).build()
            } else {
                builder.delete().build()
            }
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("Failed to update star (HTTP ${resp.code}): ${extractMessage(resp.body?.string().orEmpty())}")
                }
            }
        }
    }

    suspend fun listIssues(
        token: String,
        owner: String,
        repoName: String,
        state: String = "open",
    ): Result<List<GitHubIssue>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repoName/issues?state=$state&per_page=30")
                .addHeader("Accept", "application/vnd.github+json")
                .addHeader("Authorization", "Bearer ${token.trim()}")
                .addHeader("X-GitHub-Api-Version", "2022-11-28")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Failed to load issues (HTTP ${resp.code}): ${extractMessage(body)}")
                json.parseToJsonElement(body).jsonArray.mapNotNull { el ->
                    val obj = el.jsonObject
                    if (obj.containsKey("pull_request")) return@mapNotNull null
                    GitHubIssue(
                        id = obj["id"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
                        number = obj["number"]?.jsonPrimitive?.intOrNull ?: 0,
                        title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        body = obj["body"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        state = obj["state"]?.jsonPrimitive?.contentOrNull ?: "open",
                        authorLogin = obj["user"]?.jsonObject?.get("login")?.jsonPrimitive?.contentOrNull.orEmpty(),
                        htmlUrl = obj["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        commentsCount = obj["comments"]?.jsonPrimitive?.intOrNull ?: 0,
                        isPullRequest = false,
                        updatedAt = obj["updated_at"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    )
                }
            }
        }
    }

    suspend fun createIssue(
        token: String,
        owner: String,
        repoName: String,
        title: String,
        body: String,
    ): Result<GitHubIssue> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildJsonObject {
                put("title", JsonPrimitive(title.trim()))
                if (body.isNotBlank()) put("body", JsonPrimitive(body.trim()))
            }.toString()
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repoName/issues")
                .addHeader("Accept", "application/vnd.github+json")
                .addHeader("Authorization", "Bearer ${token.trim()}")
                .addHeader("X-GitHub-Api-Version", "2022-11-28")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                val respBody = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Failed to create issue (HTTP ${resp.code}): ${extractMessage(respBody)}")
                val obj = json.parseToJsonElement(respBody).jsonObject
                GitHubIssue(
                    id = obj["id"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
                    number = obj["number"]?.jsonPrimitive?.intOrNull ?: 0,
                    title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    body = obj["body"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    state = obj["state"]?.jsonPrimitive?.contentOrNull ?: "open",
                    authorLogin = obj["user"]?.jsonObject?.get("login")?.jsonPrimitive?.contentOrNull.orEmpty(),
                    htmlUrl = obj["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    commentsCount = obj["comments"]?.jsonPrimitive?.intOrNull ?: 0,
                    updatedAt = obj["updated_at"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                )
            }
        }
    }

    suspend fun listPullRequests(
        token: String,
        owner: String,
        repoName: String,
        state: String = "open",
    ): Result<List<GitHubPullRequest>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/repos/$owner/$repoName/pulls?state=$state&per_page=30")
                .addHeader("Accept", "application/vnd.github+json")
                .addHeader("Authorization", "Bearer ${token.trim()}")
                .addHeader("X-GitHub-Api-Version", "2022-11-28")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Failed to load pull requests (HTTP ${resp.code}): ${extractMessage(body)}")
                json.parseToJsonElement(body).jsonArray.map { el ->
                    val obj = el.jsonObject
                    GitHubPullRequest(
                        id = obj["id"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
                        number = obj["number"]?.jsonPrimitive?.intOrNull ?: 0,
                        title = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        state = obj["state"]?.jsonPrimitive?.contentOrNull ?: "open",
                        authorLogin = obj["user"]?.jsonObject?.get("login")?.jsonPrimitive?.contentOrNull.orEmpty(),
                        headBranch = obj["head"]?.jsonObject?.get("ref")?.jsonPrimitive?.contentOrNull.orEmpty(),
                        baseBranch = obj["base"]?.jsonObject?.get("ref")?.jsonPrimitive?.contentOrNull.orEmpty(),
                        htmlUrl = obj["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        draft = obj["draft"]?.jsonPrimitive?.contentOrNull == "true",
                    )
                }
            }
        }
    }

    private fun parseRepo(obj: kotlinx.serialization.json.JsonObject): GitHubRepo {
        val owner = obj["owner"]?.jsonObject?.get("login")?.jsonPrimitive?.contentOrNull.orEmpty()
        val topics = obj["topics"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
        return GitHubRepo(
            id = obj["id"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
            name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            fullName = obj["full_name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            description = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            homepage = obj["homepage"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            cloneUrl = obj["clone_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            htmlUrl = obj["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            defaultBranch = obj["default_branch"]?.jsonPrimitive?.contentOrNull ?: "main",
            isPrivate = obj["private"]?.jsonPrimitive?.contentOrNull == "true",
            language = obj["language"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            stargazersCount = obj["stargazers_count"]?.jsonPrimitive?.intOrNull ?: 0,
            updatedAt = obj["updated_at"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            ownerLogin = owner,
            hasIssues = obj["has_issues"]?.jsonPrimitive?.contentOrNull != "false",
            hasWiki = obj["has_wiki"]?.jsonPrimitive?.contentOrNull != "false",
            archived = obj["archived"]?.jsonPrimitive?.contentOrNull == "true",
            topics = topics,
        )
    }

    suspend fun requestDeviceCode(clientId: String): Result<GitHubDeviceCode> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanId = clientId.trim()
            val formBuilder = FormBody.Builder()
                .add("client_id", cleanId)
            // OAuth Apps (including newer Ov23li... IDs) require explicit scopes.
            // Only GitHub Apps (Iv1. / Iv23li...) define permissions on GitHub instead of OAuth scopes.
            if (!isGitHubAppClientId(cleanId)) {
                formBuilder.add("scope", DEFAULT_OAUTH_SCOPES)
            }
            val form = formBuilder.build()
            val req = Request.Builder()
                .url("https://github.com/login/device/code")
                .addHeader("Accept", "application/json")
                .post(form)
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Device code request failed (HTTP ${resp.code}): ${extractMessage(body)}")
                val obj = json.parseToJsonElement(body).jsonObject
                GitHubDeviceCode(
                    deviceCode = obj["device_code"]?.jsonPrimitive?.contentOrNull
                        ?: error("Missing device_code"),
                    userCode = obj["user_code"]?.jsonPrimitive?.contentOrNull
                        ?: error("Missing user_code"),
                    verificationUri = obj["verification_uri"]?.jsonPrimitive?.contentOrNull
                        ?: "https://github.com/login/device",
                    expiresInSeconds = obj["expires_in"]?.jsonPrimitive?.intOrNull ?: 900,
                    intervalSeconds = obj["interval"]?.jsonPrimitive?.intOrNull ?: 5,
                )
            }
        }
    }

    suspend fun pollDeviceAccessToken(clientId: String, deviceCode: String): DevicePollResult =
        withContext(Dispatchers.IO) {
            try {
                val form = FormBody.Builder()
                    .add("client_id", clientId.trim())
                    .add("device_code", deviceCode)
                    .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                    .build()
                val req = Request.Builder()
                    .url("https://github.com/login/oauth/access_token")
                    .addHeader("Accept", "application/json")
                    .post(form)
                    .build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string().orEmpty()
                    if (resp.code >= 500 || resp.code == 429) {
                        return@withContext DevicePollResult.TransientError("GitHub busy (HTTP ${resp.code})")
                    }
                    if (!resp.isSuccessful) {
                        return@withContext DevicePollResult.TransientError("Poll failed (HTTP ${resp.code})")
                    }
                    val obj = json.parseToJsonElement(body).jsonObject
                    val oauthToken = parseOAuthTokenResponse(obj)
                    if (oauthToken != null) {
                        return@withContext DevicePollResult.Authorized(oauthToken)
                    }
                    val err = obj["error"]?.jsonPrimitive?.contentOrNull
                    when (err) {
                        "authorization_pending" -> DevicePollResult.Pending
                        "slow_down" -> {
                            val nextInterval = obj["interval"]?.jsonPrimitive?.intOrNull ?: 10
                            DevicePollResult.SlowDown(nextInterval.coerceAtLeast(6))
                        }
                        "expired_token", "access_denied", "incorrect_device_code", "incorrect_client_credentials", "device_flow_disabled" -> {
                            DevicePollResult.FatalError(
                                obj["error_description"]?.jsonPrimitive?.contentOrNull ?: err,
                            )
                        }
                        else -> DevicePollResult.TransientError(
                            obj["error_description"]?.jsonPrimitive?.contentOrNull ?: err ?: "Waiting for authorization...",
                        )
                    }
                }
            } catch (e: Exception) {
                // Network drops / timeouts frequently happen while Chrome Custom Tab is foregrounded.
                // Never abort the device flow on transient I/O errors.
                DevicePollResult.TransientError(e.message ?: "Network paused while waiting")
            }
        }

    suspend fun exchangeAuthorizationCode(
        clientId: String,
        clientSecret: String,
        code: String,
        redirectUri: String = "gitnconnect://auth",
    ): Result<GitHubOAuthToken> = withContext(Dispatchers.IO) {
        runCatching {
            val form = FormBody.Builder()
                .add("client_id", clientId.trim())
                .add("client_secret", clientSecret.trim())
                .add("code", code.trim())
                .add("redirect_uri", redirectUri)
                .build()
            val req = Request.Builder()
                .url("https://github.com/login/oauth/access_token")
                .addHeader("Accept", "application/json")
                .post(form)
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw GitHubAuthException(
                        statusCode = resp.code,
                        message = "OAuth code exchange failed (HTTP ${resp.code})",
                    )
                }
                val obj = json.parseToJsonElement(body).jsonObject
                parseOAuthTokenResponse(obj)?.let { return@runCatching it }
                val errCode = obj["error"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val err = obj["error_description"]?.jsonPrimitive?.contentOrNull
                    ?: errCode.ifBlank { "OAuth exchange failed" }
                throw GitHubAuthException(statusCode = 401, message = err, errorCode = errCode)
            }
        }
    }

    suspend fun refreshAccessToken(
        clientId: String,
        clientSecret: String = "",
        refreshToken: String,
    ): Result<GitHubOAuthToken> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanRefresh = refreshToken.trim()
            if (cleanRefresh.isBlank()) {
                throw GitHubAuthException(statusCode = 401, message = "No refresh token available", errorCode = "missing_refresh_token")
            }
            val formBuilder = FormBody.Builder()
                .add("client_id", clientId.trim())
                .add("grant_type", "refresh_token")
                .add("refresh_token", cleanRefresh)
            if (clientSecret.isNotBlank()) {
                formBuilder.add("client_secret", clientSecret.trim())
            }
            val req = Request.Builder()
                .url("https://github.com/login/oauth/access_token")
                .addHeader("Accept", "application/json")
                .post(formBuilder.build())
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw GitHubAuthException(
                        statusCode = resp.code,
                        message = "GitHub session refresh failed (HTTP ${resp.code}): ${extractMessage(body)}",
                    )
                }
                val obj = json.parseToJsonElement(body).jsonObject
                parseOAuthTokenResponse(obj)?.let { return@runCatching it }
                val errCode = obj["error"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val errDesc = obj["error_description"]?.jsonPrimitive?.contentOrNull
                    ?: errCode.ifBlank { "GitHub session refresh failed" }
                val status = when (errCode) {
                    "bad_refresh_token", "invalid_grant", "incorrect_client_credentials", "access_denied" -> 401
                    else -> 400
                }
                throw GitHubAuthException(statusCode = status, message = errDesc, errorCode = errCode)
            }
        }
    }

    private fun extractMessage(body: String): String {
        return runCatching {
            json.parseToJsonElement(body).jsonObject["message"]?.jsonPrimitive?.contentOrNull
        }.getOrNull() ?: body.take(160)
    }

    companion object {
        const val DEFAULT_OAUTH_SCOPES = "repo workflow delete_repo read:user user:email"
        private val HTTP_401_REGEX = Regex("\\bHTTP\\s+401\\b", RegexOption.IGNORE_CASE)

        fun parseOAuthTokenResponse(obj: JsonObject): GitHubOAuthToken? {
            val accessToken = obj["access_token"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            if (accessToken.isBlank()) return null
            val refreshToken = obj["refresh_token"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val expiresIn = obj["expires_in"]?.jsonPrimitive?.let {
                it.longOrNull ?: it.contentOrNull?.toLongOrNull()
            } ?: 0L
            val refreshExpiresIn = obj["refresh_token_expires_in"]?.jsonPrimitive?.let {
                it.longOrNull ?: it.contentOrNull?.toLongOrNull()
            } ?: 0L
            val scope = obj["scope"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            return GitHubOAuthToken(
                accessToken = accessToken,
                refreshToken = refreshToken,
                expiresInSeconds = expiresIn.coerceAtLeast(0L),
                refreshTokenExpiresInSeconds = refreshExpiresIn.coerceAtLeast(0L),
                scope = scope,
            )
        }

        fun isUnauthorizedError(error: Throwable?): Boolean {
            if (error == null) return false
            if (error is GitHubAuthException) return error.statusCode == 401
            val msg = error.message.orEmpty()
            return HTTP_401_REGEX.containsMatchIn(msg) ||
                msg.contains("Bad credentials", ignoreCase = true) ||
                msg.contains("GitHub sign-in expired", ignoreCase = true) ||
                msg.contains("Not signed in to GitHub", ignoreCase = true)
        }

        fun isTransientNetworkError(error: Throwable?): Boolean {
            if (error == null) return false
            if (error is GitHubAuthException) {
                return error.statusCode >= 500 || error.statusCode == 429
            }
            if (error is java.io.IOException) return true
            val msg = error.message.orEmpty()
            return Regex("\\bHTTP\\s+(?:429|5\\d\\d)\\b", RegexOption.IGNORE_CASE).containsMatchIn(msg) ||
                msg.contains("timeout", ignoreCase = true) ||
                msg.contains("Unable to resolve host", ignoreCase = true) ||
                msg.contains("Failed to connect", ignoreCase = true) ||
                msg.contains("Connection reset", ignoreCase = true) ||
                msg.contains("Software caused connection abort", ignoreCase = true)
        }

        fun isGitHubAppClientId(clientId: String): Boolean {
            val id = clientId.trim()
            return id.startsWith("Iv1.") || id.startsWith("Iv23")
        }

        fun hasRequiredRepoScope(scopesHeader: String): Boolean {
            val tokens = scopesHeader.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }
            if (tokens.isEmpty()) return false
            return tokens.contains("repo") || tokens.contains("public_repo")
        }

        fun hasDeleteRepoScope(scopesHeader: String): Boolean {
            val tokens = scopesHeader.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }
            return tokens.contains("delete_repo")
        }

        fun buildAuthorizeUrl(
            clientId: String,
            state: String,
            redirectUri: String = "gitnconnect://auth",
        ): String {
            val cleanId = clientId.trim()
            val encode = { value: String -> java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20") }
            return buildString {
                append("https://github.com/login/oauth/authorize")
                append("?client_id=").append(encode(cleanId))
                append("&redirect_uri=").append(encode(redirectUri))
                append("&state=").append(encode(state))
                if (!isGitHubAppClientId(cleanId)) {
                    append("&scope=").append(encode(DEFAULT_OAUTH_SCOPES))
                }
            }
        }
    }
}
