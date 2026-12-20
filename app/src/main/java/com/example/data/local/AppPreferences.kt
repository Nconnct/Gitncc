package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "gitnconnect_prefs")

enum class ThemeMode {
    SYSTEM,
    DARK,
    LIGHT
}

data class UserSettings(
    val authorName: String = "GitNconnect User",
    val authorEmail: String = "user@gitnconnect.local",
    val aiEnabled: Boolean = true,
    val syncNotificationsEnabled: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val githubOAuthClientId: String = AppPreferences.DEFAULT_GITHUB_OAUTH_CLIENT_ID,
    val gitlabOAuthClientId: String = "",
    val giteaOAuthClientId: String = "",
    val giteaInstanceUrl: String = "https://gitea.com",
    val githubLogin: String = "",
    val githubDisplayName: String = "",
    val githubAvatarUrl: String = "",
    val githubScopes: String = "",
    val githubTokenExpiresAtMs: Long = 0L,
    val githubRefreshTokenExpiresAtMs: Long = 0L,
    val githubSessionClientId: String = "",
    val hasCompletedStartupWizard: Boolean = false,
)

data class PendingDeviceFlowRecord(
    val clientId: String,
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresAtMs: Long,
    val intervalSeconds: Int,
)

class AppPreferences(private val context: Context) {
    private object Keys {
        val AUTHOR_NAME = stringPreferencesKey("author_name")
        val AUTHOR_EMAIL = stringPreferencesKey("author_email")
        val AI_ENABLED = booleanPreferencesKey("ai_enabled")
        val SYNC_NOTIFICATIONS = booleanPreferencesKey("sync_notifications")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val GITHUB_CLIENT_ID = stringPreferencesKey("github_oauth_client_id")
        val GITLAB_CLIENT_ID = stringPreferencesKey("gitlab_oauth_client_id")
        val GITEA_CLIENT_ID = stringPreferencesKey("gitea_oauth_client_id")
        val GITEA_INSTANCE_URL = stringPreferencesKey("gitea_instance_url")
        val GITHUB_LOGIN = stringPreferencesKey("github_login")
        val GITHUB_DISPLAY_NAME = stringPreferencesKey("github_display_name")
        val GITHUB_AVATAR_URL = stringPreferencesKey("github_avatar_url")
        val GITHUB_SCOPES = stringPreferencesKey("github_oauth_scopes")
        val GITHUB_TOKEN_EXPIRES_AT = androidx.datastore.preferences.core.longPreferencesKey("github_token_expires_at_ms")
        val GITHUB_REFRESH_EXPIRES_AT = androidx.datastore.preferences.core.longPreferencesKey("github_refresh_expires_at_ms")
        val GITHUB_SESSION_CLIENT_ID = stringPreferencesKey("github_session_client_id")
        val STARTUP_WIZARD_DONE = booleanPreferencesKey("startup_wizard_done")
        val PENDING_DF_CLIENT_ID = stringPreferencesKey("pending_df_client_id")
        val PENDING_DF_DEVICE_CODE = stringPreferencesKey("pending_df_device_code")
        val PENDING_DF_USER_CODE = stringPreferencesKey("pending_df_user_code")
        val PENDING_DF_VERIFY_URI = stringPreferencesKey("pending_df_verify_uri")
        val PENDING_DF_EXPIRES_AT = androidx.datastore.preferences.core.longPreferencesKey("pending_df_expires_at")
        val PENDING_DF_INTERVAL = androidx.datastore.preferences.core.intPreferencesKey("pending_df_interval")
    }

    val settings: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        val themeStr = prefs[Keys.THEME_MODE] ?: ThemeMode.DARK.name
        UserSettings(
            authorName = prefs[Keys.AUTHOR_NAME] ?: "GitNconnect User",
            authorEmail = prefs[Keys.AUTHOR_EMAIL] ?: "user@gitnconnect.local",
            aiEnabled = prefs[Keys.AI_ENABLED] ?: true,
            syncNotificationsEnabled = prefs[Keys.SYNC_NOTIFICATIONS] ?: true,
            themeMode = runCatching { ThemeMode.valueOf(themeStr) }.getOrDefault(ThemeMode.DARK),
            githubOAuthClientId = prefs[Keys.GITHUB_CLIENT_ID]?.ifBlank { DEFAULT_GITHUB_OAUTH_CLIENT_ID }
                ?: DEFAULT_GITHUB_OAUTH_CLIENT_ID,
            gitlabOAuthClientId = prefs[Keys.GITLAB_CLIENT_ID] ?: "",
            giteaOAuthClientId = prefs[Keys.GITEA_CLIENT_ID] ?: "",
            giteaInstanceUrl = prefs[Keys.GITEA_INSTANCE_URL] ?: "https://gitea.com",
            githubLogin = prefs[Keys.GITHUB_LOGIN] ?: "",
            githubDisplayName = prefs[Keys.GITHUB_DISPLAY_NAME] ?: "",
            githubAvatarUrl = prefs[Keys.GITHUB_AVATAR_URL] ?: "",
            githubScopes = prefs[Keys.GITHUB_SCOPES] ?: "",
            githubTokenExpiresAtMs = prefs[Keys.GITHUB_TOKEN_EXPIRES_AT] ?: 0L,
            githubRefreshTokenExpiresAtMs = prefs[Keys.GITHUB_REFRESH_EXPIRES_AT] ?: 0L,
            githubSessionClientId = prefs[Keys.GITHUB_SESSION_CLIENT_ID] ?: "",
            hasCompletedStartupWizard = prefs[Keys.STARTUP_WIZARD_DONE] ?: false,
        )
    }

    val pendingDeviceFlow: Flow<PendingDeviceFlowRecord?> = context.dataStore.data.map { prefs ->
        val deviceCode = prefs[Keys.PENDING_DF_DEVICE_CODE].orEmpty()
        val expiresAt = prefs[Keys.PENDING_DF_EXPIRES_AT] ?: 0L
        if (deviceCode.isBlank() || expiresAt <= System.currentTimeMillis()) {
            null
        } else {
            PendingDeviceFlowRecord(
                clientId = prefs[Keys.PENDING_DF_CLIENT_ID] ?: DEFAULT_GITHUB_OAUTH_CLIENT_ID,
                deviceCode = deviceCode,
                userCode = prefs[Keys.PENDING_DF_USER_CODE].orEmpty(),
                verificationUri = prefs[Keys.PENDING_DF_VERIFY_URI] ?: "https://github.com/login/device",
                expiresAtMs = expiresAt,
                intervalSeconds = prefs[Keys.PENDING_DF_INTERVAL] ?: 5,
            )
        }
    }

    suspend fun savePendingDeviceFlow(record: PendingDeviceFlowRecord) {
        context.dataStore.edit { prefs ->
            prefs[Keys.PENDING_DF_CLIENT_ID] = record.clientId
            prefs[Keys.PENDING_DF_DEVICE_CODE] = record.deviceCode
            prefs[Keys.PENDING_DF_USER_CODE] = record.userCode
            prefs[Keys.PENDING_DF_VERIFY_URI] = record.verificationUri
            prefs[Keys.PENDING_DF_EXPIRES_AT] = record.expiresAtMs
            prefs[Keys.PENDING_DF_INTERVAL] = record.intervalSeconds
        }
    }

    suspend fun updatePendingDeviceFlowInterval(intervalSeconds: Int) {
        context.dataStore.edit { prefs ->
            prefs[Keys.PENDING_DF_INTERVAL] = intervalSeconds.coerceAtLeast(5)
        }
    }

    suspend fun clearPendingDeviceFlow() {
        context.dataStore.edit { prefs ->
            prefs.remove(Keys.PENDING_DF_CLIENT_ID)
            prefs.remove(Keys.PENDING_DF_DEVICE_CODE)
            prefs.remove(Keys.PENDING_DF_USER_CODE)
            prefs.remove(Keys.PENDING_DF_VERIFY_URI)
            prefs.remove(Keys.PENDING_DF_EXPIRES_AT)
            prefs.remove(Keys.PENDING_DF_INTERVAL)
        }
    }

    suspend fun updateAuthor(name: String, email: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.AUTHOR_NAME] = name.trim().ifEmpty { "GitNconnect User" }
            prefs[Keys.AUTHOR_EMAIL] = email.trim().ifEmpty { "user@gitnconnect.local" }
        }
    }

    suspend fun setAiEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AI_ENABLED] = enabled }
    }

    suspend fun setSyncNotificationsEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SYNC_NOTIFICATIONS] = enabled }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun updateOAuthClients(
        githubClientId: String,
        gitlabClientId: String,
        giteaClientId: String,
        giteaInstanceUrl: String,
    ) {
        context.dataStore.edit { prefs ->
            prefs[Keys.GITHUB_CLIENT_ID] = githubClientId.trim()
            prefs[Keys.GITLAB_CLIENT_ID] = gitlabClientId.trim()
            prefs[Keys.GITEA_CLIENT_ID] = giteaClientId.trim()
            prefs[Keys.GITEA_INSTANCE_URL] = giteaInstanceUrl.trim().ifEmpty { "https://gitea.com" }
        }
    }

    suspend fun saveGitHubOAuthClientId(clientId: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.GITHUB_CLIENT_ID] = clientId.trim()
        }
    }

    suspend fun saveGitHubProfile(
        login: String,
        displayName: String,
        email: String,
        avatarUrl: String,
        scopes: String = "",
    ) {
        context.dataStore.edit { prefs ->
            prefs[Keys.GITHUB_LOGIN] = login
            prefs[Keys.GITHUB_DISPLAY_NAME] = displayName
            prefs[Keys.GITHUB_AVATAR_URL] = avatarUrl
            prefs[Keys.GITHUB_SCOPES] = scopes
            if (displayName.isNotBlank()) prefs[Keys.AUTHOR_NAME] = displayName
            if (email.isNotBlank()) prefs[Keys.AUTHOR_EMAIL] = email
        }
    }

    suspend fun saveGitHubScopes(scopes: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.GITHUB_SCOPES] = scopes
        }
    }

    suspend fun saveGitHubTokenMetadata(
        accessTokenExpiresAtMs: Long,
        refreshTokenExpiresAtMs: Long,
        sessionClientId: String,
    ) {
        context.dataStore.edit { prefs ->
            prefs[Keys.GITHUB_TOKEN_EXPIRES_AT] = accessTokenExpiresAtMs
            prefs[Keys.GITHUB_REFRESH_EXPIRES_AT] = refreshTokenExpiresAtMs
            if (sessionClientId.isNotBlank()) {
                prefs[Keys.GITHUB_SESSION_CLIENT_ID] = sessionClientId.trim()
            }
        }
    }

    suspend fun clearGitHubProfile() {
        context.dataStore.edit { prefs ->
            prefs[Keys.GITHUB_LOGIN] = ""
            prefs[Keys.GITHUB_DISPLAY_NAME] = ""
            prefs[Keys.GITHUB_AVATAR_URL] = ""
            prefs[Keys.GITHUB_SCOPES] = ""
            prefs.remove(Keys.GITHUB_TOKEN_EXPIRES_AT)
            prefs.remove(Keys.GITHUB_REFRESH_EXPIRES_AT)
            prefs.remove(Keys.GITHUB_SESSION_CLIENT_ID)
        }
    }

    suspend fun setStartupWizardCompleted(completed: Boolean) {
        context.dataStore.edit { it[Keys.STARTUP_WIZARD_DONE] = completed }
    }

    companion object {
        const val DEFAULT_GITHUB_OAUTH_CLIENT_ID = "Ov23li8xnwUGGsyZKu4L"
    }
}
