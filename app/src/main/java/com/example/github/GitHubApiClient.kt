package com.example.github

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
)

@Serializable
data class GitHubRepo(
    val id: Long,
    val name: String,
    val fullName: String,
    val description: String = "",
    val cloneUrl: String,
    val htmlUrl: String,
    val defaultBranch: String = "main",
    val isPrivate: Boolean = false,
    val language: String = "",
    val stargazersCount: Int = 0,
    val updatedAt: String = "",
    val ownerLogin: String = "",
)

data class GitHubDeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresInSeconds: Int,
    val intervalSeconds: Int,
)

class GitHubApiClient {
    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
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
                    error("GitHub auth failed (HTTP ${resp.code}): ${extractMessage(body)}")
                }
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
                        error("Failed to load repositories (HTTP ${resp.code}): ${extractMessage(body)}")
                    }
                    val arr = json.parseToJsonElement(body).jsonArray
                    arr.map { el ->
                        val obj = el.jsonObject
                        val owner = obj["owner"]?.jsonObject?.get("login")?.jsonPrimitive?.contentOrNull.orEmpty()
                        GitHubRepo(
                            id = obj["id"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
                            name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            fullName = obj["full_name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            description = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            cloneUrl = obj["clone_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            htmlUrl = obj["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            defaultBranch = obj["default_branch"]?.jsonPrimitive?.contentOrNull ?: "main",
                            isPrivate = obj["private"]?.jsonPrimitive?.contentOrNull == "true",
                            language = obj["language"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            stargazersCount = obj["stargazers_count"]?.jsonPrimitive?.intOrNull ?: 0,
                            updatedAt = obj["updated_at"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            ownerLogin = owner,
                        )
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
                    error("Failed to create repository (HTTP ${resp.code}): ${extractMessage(body)}")
                }
                val obj = json.parseToJsonElement(body).jsonObject
                val owner = obj["owner"]?.jsonObject?.get("login")?.jsonPrimitive?.contentOrNull.orEmpty()
                GitHubRepo(
                    id = obj["id"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
                    name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    fullName = obj["full_name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    description = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    cloneUrl = obj["clone_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    htmlUrl = obj["html_url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    defaultBranch = obj["default_branch"]?.jsonPrimitive?.contentOrNull ?: "main",
                    isPrivate = obj["private"]?.jsonPrimitive?.contentOrNull == "true",
                    language = obj["language"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    stargazersCount = 0,
                    updatedAt = obj["updated_at"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    ownerLogin = owner,
                )
            }
        }
    }

    suspend fun requestDeviceCode(clientId: String): Result<GitHubDeviceCode> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanId = clientId.trim()
            val formBuilder = FormBody.Builder()
                .add("client_id", cleanId)
            if (!cleanId.startsWith("Ov23li")) {
                formBuilder.add("scope", "repo read:user user:email")
            }
            val form = formBuilder.build()
            val req = Request.Builder()
                .url("https://github.com/login/device/code")
                .addHeader("Accept", "application/json")
                .post(form)
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Device code request failed (HTTP ${resp.code})")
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

    suspend fun pollDeviceAccessToken(clientId: String, deviceCode: String): Result<String?> =
        withContext(Dispatchers.IO) {
            runCatching {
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
                    if (!resp.isSuccessful) error("Token poll failed (HTTP ${resp.code})")
                    val obj = json.parseToJsonElement(body).jsonObject
                    val token = obj["access_token"]?.jsonPrimitive?.contentOrNull
                    if (!token.isNullOrBlank()) return@runCatching token
                    val err = obj["error"]?.jsonPrimitive?.contentOrNull
                    if (err == "authorization_pending" || err == "slow_down") {
                        return@runCatching null
                    }
                    error(obj["error_description"]?.jsonPrimitive?.contentOrNull ?: err ?: "Authorization failed")
                }
            }
        }

    suspend fun exchangeAuthorizationCode(
        clientId: String,
        clientSecret: String,
        code: String,
        redirectUri: String = "gitnconnect://auth",
    ): Result<String> = withContext(Dispatchers.IO) {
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
                if (!resp.isSuccessful) error("OAuth code exchange failed (HTTP ${resp.code})")
                val obj = json.parseToJsonElement(body).jsonObject
                val token = obj["access_token"]?.jsonPrimitive?.contentOrNull
                if (!token.isNullOrBlank()) return@runCatching token
                val err = obj["error_description"]?.jsonPrimitive?.contentOrNull
                    ?: obj["error"]?.jsonPrimitive?.contentOrNull
                    ?: "OAuth exchange failed"
                error(err)
            }
        }
    }

    private fun extractMessage(body: String): String {
        return runCatching {
            json.parseToJsonElement(body).jsonObject["message"]?.jsonPrimitive?.contentOrNull
        }.getOrNull() ?: body.take(120)
    }

    companion object {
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
                if (!cleanId.startsWith("Ov23li")) {
                    append("&scope=").append(encode("repo read:user user:email"))
                }
            }
        }
    }
}
