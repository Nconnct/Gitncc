package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object RepositoriesRoute

@Serializable
data object GitHubRoute

@Serializable
data object ActionsRoute

@Serializable
data class RepoWorkspaceRoute(val repoId: String)

@Serializable
data object AiStudioRoute

@Serializable
data object SettingsRoute
