package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object RepositoriesRoute

@Serializable
data class RepoWorkspaceRoute(val repoId: String)

@Serializable
data object AiStudioRoute

@Serializable
data object SettingsRoute
