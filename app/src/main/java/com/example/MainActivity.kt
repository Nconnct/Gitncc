package com.example

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.ReportDrawn
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.FolderCopy
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.ai.configureAppCheck
import com.example.data.local.ThemeMode
import com.example.ui.MainViewModel
import com.example.ui.navigation.ActionsRoute
import com.example.ui.navigation.AiStudioRoute
import com.example.ui.navigation.GitHubRoute
import com.example.ui.navigation.RepoWorkspaceRoute
import com.example.ui.navigation.RepositoriesRoute
import com.example.ui.navigation.SettingsRoute
import com.example.ui.screens.ActionsScreen
import com.example.ui.screens.AiStudioScreen
import com.example.ui.screens.GitHubScreen
import com.example.ui.screens.RepoWorkspaceScreen
import com.example.ui.screens.RepositoriesScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.StartupConnectSheet
import com.example.ui.theme.GitNconnectTheme

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Must run before setContent, ViewModels, or any Firebase.ai inference calls.
        configureAppCheck(this, intent)
        enableEdgeToEdge()
        intent?.data?.let { viewModel.handleOAuthDeepLink(it) }

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val darkTheme = when (settings.themeMode) {
                ThemeMode.DARK -> true
                ThemeMode.LIGHT -> false
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
            }

            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced = false
                }
                onDispose {}
            }

            ReportDrawn()

            GitNconnectTheme(darkTheme = darkTheme) {
                GitNconnectAppShell(viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.hasExtra("FIREBASE_APPCHECK_DEBUG_TOKEN")) {
            configureAppCheck(this, intent)
        }
        intent.data?.let { viewModel.handleOAuthDeepLink(it) }
    }

    override fun onResume() {
        super.onResume()
        // Immediately check GitHub device-flow authorization when user presses Back from Chrome Custom Tab
        viewModel.pollDeviceFlowImmediately()
    }
}

@Composable
fun GitNconnectAppShell(viewModel: MainViewModel) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val destination = backStackEntry?.destination
    val snackbarHostState = remember { SnackbarHostState() }

    val repositories by viewModel.repositories.collectAsStateWithLifecycle()
    val syncLogs by viewModel.syncLogs.collectAsStateWithLifecycle()
    val aiProviders by viewModel.aiProviders.collectAsStateWithLifecycle()
    val localModels by viewModel.localModels.collectAsStateWithLifecycle()
    val sshKeys by viewModel.sshKeys.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val workspace by viewModel.workspace.collectAsStateWithLifecycle()
    val aiState by viewModel.aiState.collectAsStateWithLifecycle()
    val githubState by viewModel.githubState.collectAsStateWithLifecycle()
    val actionsState by viewModel.actionsState.collectAsStateWithLifecycle()
    val repoExtrasState by viewModel.repoExtrasState.collectAsStateWithLifecycle()
    val isCloning by viewModel.isCloningOrCreating.collectAsStateWithLifecycle()
    val cloneProgress by viewModel.cloneProgress.collectAsStateWithLifecycle()

    var manualStartupOpen by remember { mutableStateOf(false) }
    val showStartupWizard = manualStartupOpen ||
        (!settings.hasCompletedStartupWizard && repositories.isEmpty())

    LaunchedEffect(Unit) {
        viewModel.snackbarEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val showBottomBar = destination?.hasRoute<RepoWorkspaceRoute>() != true
    val isRepos = destination?.hasRoute<RepositoriesRoute>() == true
    val isGitHub = destination?.hasRoute<GitHubRoute>() == true
    val isActions = destination?.hasRoute<ActionsRoute>() == true
    val isAi = destination?.hasRoute<AiStudioRoute>() == true
    val isSettings = destination?.hasRoute<SettingsRoute>() == true

    fun navigateTopLevel(route: Any) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                AnimatedVisibility(
                    visible = showBottomBar && !useRail,
                    enter = fadeIn(tween(180)),
                    exit = fadeOut(tween(140)),
                ) {
                    NavigationBar {
                        NavigationBarItem(
                            selected = isRepos,
                            onClick = { navigateTopLevel(RepositoriesRoute) },
                            icon = {
                                Icon(
                                    imageVector = if (isRepos) Icons.Rounded.FolderCopy else Icons.Outlined.FolderCopy,
                                    contentDescription = stringResource(R.string.nav_repositories),
                                )
                            },
                            label = {
                                Text(
                                    stringResource(R.string.nav_repositories),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.testTag("nav_repositories"),
                        )

                        NavigationBarItem(
                            selected = isGitHub,
                            onClick = { navigateTopLevel(GitHubRoute) },
                            icon = {
                                Icon(
                                    imageVector = if (isGitHub) Icons.Rounded.Cloud else Icons.Outlined.Cloud,
                                    contentDescription = stringResource(R.string.nav_github),
                                )
                            },
                            label = {
                                Text(
                                    stringResource(R.string.nav_github),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.testTag("nav_github"),
                        )

                        NavigationBarItem(
                            selected = isActions,
                            onClick = { navigateTopLevel(ActionsRoute) },
                            icon = {
                                Icon(
                                    imageVector = if (isActions) Icons.Rounded.Build else Icons.Outlined.Build,
                                    contentDescription = stringResource(R.string.nav_actions),
                                )
                            },
                            label = {
                                Text(
                                    stringResource(R.string.nav_actions),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.testTag("nav_actions"),
                        )

                        NavigationBarItem(
                            selected = isAi,
                            onClick = { navigateTopLevel(AiStudioRoute) },
                            icon = {
                                Icon(
                                    imageVector = if (isAi) Icons.Rounded.AutoAwesome else Icons.Outlined.AutoAwesome,
                                    contentDescription = stringResource(R.string.nav_ai_studio),
                                )
                            },
                            label = {
                                Text(
                                    stringResource(R.string.nav_ai_studio),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.testTag("nav_ai_studio"),
                        )

                        NavigationBarItem(
                            selected = isSettings,
                            onClick = { navigateTopLevel(SettingsRoute) },
                            icon = {
                                Icon(
                                    imageVector = if (isSettings) Icons.Rounded.Settings else Icons.Outlined.Settings,
                                    contentDescription = stringResource(R.string.nav_settings),
                                )
                            },
                            label = {
                                Text(
                                    stringResource(R.string.nav_settings),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier.testTag("nav_settings"),
                        )
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                AnimatedVisibility(visible = showBottomBar && useRail) {
                    NavigationRail(
                        modifier = Modifier
                            .fillMaxHeight()
                            .safeDrawingPadding(),
                    ) {
                        Spacer(Modifier.weight(1f))
                        NavigationRailItem(
                            selected = isRepos,
                            onClick = { navigateTopLevel(RepositoriesRoute) },
                            icon = {
                                Icon(
                                    imageVector = if (isRepos) Icons.Rounded.FolderCopy else Icons.Outlined.FolderCopy,
                                    contentDescription = stringResource(R.string.nav_repositories),
                                )
                            },
                            label = { Text(stringResource(R.string.nav_repositories), maxLines = 1) },
                            modifier = Modifier.testTag("nav_repositories"),
                        )
                        NavigationRailItem(
                            selected = isGitHub,
                            onClick = { navigateTopLevel(GitHubRoute) },
                            icon = {
                                Icon(
                                    imageVector = if (isGitHub) Icons.Rounded.Cloud else Icons.Outlined.Cloud,
                                    contentDescription = stringResource(R.string.nav_github),
                                )
                            },
                            label = { Text(stringResource(R.string.nav_github), maxLines = 1) },
                            modifier = Modifier.testTag("nav_github"),
                        )
                        NavigationRailItem(
                            selected = isActions,
                            onClick = { navigateTopLevel(ActionsRoute) },
                            icon = {
                                Icon(
                                    imageVector = if (isActions) Icons.Rounded.Build else Icons.Outlined.Build,
                                    contentDescription = stringResource(R.string.nav_actions),
                                )
                            },
                            label = { Text(stringResource(R.string.nav_actions), maxLines = 1) },
                            modifier = Modifier.testTag("nav_actions"),
                        )
                        NavigationRailItem(
                            selected = isAi,
                            onClick = { navigateTopLevel(AiStudioRoute) },
                            icon = {
                                Icon(
                                    imageVector = if (isAi) Icons.Rounded.AutoAwesome else Icons.Outlined.AutoAwesome,
                                    contentDescription = stringResource(R.string.nav_ai_studio),
                                )
                            },
                            label = { Text(stringResource(R.string.nav_ai_studio), maxLines = 1) },
                            modifier = Modifier.testTag("nav_ai_studio"),
                        )
                        NavigationRailItem(
                            selected = isSettings,
                            onClick = { navigateTopLevel(SettingsRoute) },
                            icon = {
                                Icon(
                                    imageVector = if (isSettings) Icons.Rounded.Settings else Icons.Outlined.Settings,
                                    contentDescription = stringResource(R.string.nav_settings),
                                )
                            },
                            label = { Text(stringResource(R.string.nav_settings), maxLines = 1) },
                            modifier = Modifier.testTag("nav_settings"),
                        )
                        Spacer(Modifier.weight(1f))
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = RepositoriesRoute,
                    enterTransition = {
                        fadeIn(animationSpec = tween(190, easing = FastOutSlowInEasing)) +
                            scaleIn(initialScale = 0.985f, animationSpec = tween(190, easing = FastOutSlowInEasing))
                    },
                    exitTransition = {
                        fadeOut(animationSpec = tween(140))
                    },
                    popEnterTransition = {
                        fadeIn(animationSpec = tween(190, easing = FastOutSlowInEasing))
                    },
                    popExitTransition = {
                        fadeOut(animationSpec = tween(150))
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .then(if (useRail) Modifier.navigationBarsPadding() else Modifier),
                ) {
            composable<RepositoriesRoute> {
                RepositoriesScreen(
                    repositories = repositories,
                    syncLogs = syncLogs,
                    isBusy = isCloning,
                    busyMessage = cloneProgress,
                    resolveFolderName = viewModel::resolveFolderName,
                    onOpenRepo = { repoId ->
                        navController.navigate(RepoWorkspaceRoute(repoId))
                    },
                    onSyncRepo = viewModel::syncRepoNow,
                    onSyncAll = viewModel::syncAllNow,
                    onLinkFolderToRepo = viewModel::linkLocalFolder,
                    onOpenStartupConnect = { manualStartupOpen = true },
                    onDeleteRepo = { id -> viewModel.deleteRepo(id) },
                    onCloneRepo = { name, url, user, token, autoSync, interval, wifiOnly, submodules, folderUri ->
                        viewModel.cloneRemoteRepo(
                            name = name,
                            remoteUrl = url,
                            username = user,
                            token = token,
                            autoSync = autoSync,
                            intervalMinutes = interval,
                            wifiOnly = wifiOnly,
                            syncSubmodules = submodules,
                            linkedFolderUri = folderUri,
                            onCreated = { createdId ->
                                navController.navigate(RepoWorkspaceRoute(createdId))
                            },
                        )
                    },
                    onInitLocalRepo = { name, branch, url, user, token, autoSync, interval, wifiOnly, folderUri ->
                        viewModel.initLocalRepo(
                            name = name,
                            defaultBranch = branch,
                            remoteUrl = url,
                            username = user,
                            token = token,
                            autoSync = autoSync,
                            intervalMinutes = interval,
                            wifiOnly = wifiOnly,
                            linkedFolderUri = folderUri,
                            onCreated = { createdId ->
                                navController.navigate(RepoWorkspaceRoute(createdId))
                            },
                        )
                    },
                )
            }

            composable<GitHubRoute> {
                GitHubScreen(
                    settings = settings,
                    githubState = githubState,
                    repoExtrasState = repoExtrasState,
                    localRepositories = repositories,
                    resolveFolderName = viewModel::resolveFolderName,
                    onSignInToken = viewModel::signInWithGitHubToken,
                    onStartDeviceFlow = viewModel::startGitHubDeviceFlow,
                    onCheckDeviceFlowNow = viewModel::pollDeviceFlowImmediately,
                    onCancelDeviceFlow = viewModel::cancelGitHubDeviceFlow,
                    onSignOut = viewModel::signOutGitHub,
                    onReconnectGitHub = { viewModel.reconnectGitHub() },
                    onRefreshRepos = viewModel::refreshGitHubRepos,
                    onCloneGitHubRepo = { ghRepo, folderUri, autoSync ->
                        viewModel.cloneRemoteRepo(
                            name = ghRepo.name,
                            remoteUrl = ghRepo.cloneUrl,
                            username = ghRepo.ownerLogin,
                            token = "",
                            autoSync = autoSync,
                            intervalMinutes = 30,
                            wifiOnly = true,
                            syncSubmodules = false,
                            linkedFolderUri = folderUri,
                            autoCommitOnSync = true,
                            onCreated = { createdId ->
                                navController.navigate(RepoWorkspaceRoute(createdId))
                            },
                        )
                    },
                    onCreateGitHubRepo = { name, desc, isPriv, folderUri, autoSync ->
                        viewModel.createGitHubRepoAndClone(
                            name = name,
                            description = desc,
                            isPrivate = isPriv,
                            linkedFolderUri = folderUri,
                            autoSync = autoSync,
                            onCreated = { createdId ->
                                navController.navigate(RepoWorkspaceRoute(createdId))
                            },
                        )
                    },
                    onEditGitHubRepo = viewModel::updateGitHubRepo,
                    onDeleteGitHubRepo = viewModel::deleteGitHubRepo,
                    onStarGitHubRepo = viewModel::starGitHubRepo,
                    onOpenRepoIssues = viewModel::openRepoIssuesSheet,
                    onCloseRepoIssues = viewModel::closeRepoIssuesSheet,
                    onCreateIssue = viewModel::createGitHubIssue,
                    onOpenRepoActions = { ghRepo ->
                        viewModel.selectActionsRepo(ghRepo)
                        navigateTopLevel(ActionsRoute)
                    },
                    onNotify = viewModel::emitMessage,
                    onOpenConnectedRepo = { repoId ->
                        navController.navigate(RepoWorkspaceRoute(repoId))
                    },
                    hasClientSecret = viewModel.hasGitHubClientSecret(),
                    buildAuthorizeUrl = viewModel::buildGitHubAuthorizeUrl,
                )
            }

            composable<ActionsRoute> {
                ActionsScreen(
                    settings = settings,
                    repos = githubState.repos,
                    state = actionsState,
                    onSelectRepo = viewModel::selectActionsRepo,
                    onSelectBranch = viewModel::selectActionsBranch,
                    onRefresh = { viewModel.refreshActionsData() },
                    onTriggerBuild = viewModel::triggerApkBuild,
                    onAddApkWorkflow = viewModel::addApkWorkflowToRepo,
                    onToggleRunDetails = viewModel::toggleRunDetails,
                    onRerunWorkflow = viewModel::rerunActionsWorkflow,
                    onCancelWorkflow = viewModel::cancelActionsWorkflow,
                    onDownloadArtifact = viewModel::downloadArtifactApk,
                    onOpenGitHubTab = { navigateTopLevel(GitHubRoute) },
                    sessionExpired = githubState.sessionExpired,
                    onReconnectGitHub = {
                        viewModel.reconnectGitHub()
                        navigateTopLevel(GitHubRoute)
                    },
                    onSelectAiTarget = viewModel::selectAiWorkflowTarget,
                    onGenerateAiWorkflow = viewModel::generateAiWorkflowYaml,
                    onUpdateGeneratedYaml = viewModel::updateGeneratedWorkflowYaml,
                    onUpdateGeneratedFileName = viewModel::updateGeneratedWorkflowFileName,
                    onPushGeneratedWorkflow = viewModel::pushGeneratedWorkflowToGitHub,
                    onClearGeneratedWorkflow = viewModel::clearGeneratedWorkflow,
                    onNotify = viewModel::emitMessage,
                )
            }

            composable<RepoWorkspaceRoute>(
                enterTransition = {
                    slideInHorizontally(animationSpec = tween(240, easing = FastOutSlowInEasing)) { it / 4 } +
                        fadeIn(animationSpec = tween(210))
                },
                exitTransition = {
                    fadeOut(animationSpec = tween(160))
                },
                popEnterTransition = {
                    fadeIn(animationSpec = tween(190))
                },
                popExitTransition = {
                    slideOutHorizontally(animationSpec = tween(220, easing = FastOutSlowInEasing)) { it / 4 } +
                        fadeOut(animationSpec = tween(180))
                },
            ) { entry ->
                val route: RepoWorkspaceRoute = entry.toRoute()
                RepoWorkspaceScreen(
                    repoId = route.repoId,
                    state = workspace,
                    onLoadWorkspace = viewModel::loadWorkspace,
                    onBack = { navController.popBackStack() },
                    onSyncNow = viewModel::syncRepoNow,
                    onPull = viewModel::pullCurrentRepo,
                    onPush = viewModel::pushCurrentRepo,
                    onLinkFolder = viewModel::linkLocalFolder,
                    onUnlinkFolder = viewModel::unlinkLocalFolder,
                    onStageFile = viewModel::stageFile,
                    onStageAll = viewModel::stageAll,
                    onUnstageFile = viewModel::unstageFile,
                    onUpdateCommitMessage = viewModel::updateDraftCommitMessage,
                    onDraftCommitWithAi = viewModel::draftCommitMessageWithAi,
                    onCommit = viewModel::commitChanges,
                    onInspectDiff = viewModel::inspectWorkingDiff,
                    onClearDiff = viewModel::clearWorkingDiff,
                    onNavigateDirectory = viewModel::navigateDirectory,
                    onOpenFile = viewModel::openFileInEditor,
                    onSelectEditorTab = viewModel::selectEditorTab,
                    onCloseEditorTab = viewModel::closeEditorTab,
                    onChangeEditorLanguage = viewModel::changeEditorLanguage,
                    onUpdateOpenFile = viewModel::updateOpenFileContent,
                    onSaveOpenFile = viewModel::saveOpenFile,
                    onCloseEditor = viewModel::closeEditor,
                    onCreateFile = viewModel::createNewFile,
                    onCreateFolder = viewModel::createNewFolder,
                    onDeleteEntry = viewModel::deleteFileEntry,
                    onInspectCommitDiff = viewModel::inspectCommitDiff,
                    onCreateBranch = viewModel::createBranch,
                    onCheckoutBranch = viewModel::checkoutBranch,
                    onUpdateRepoConfig = viewModel::updateRepoConfig,
                )
            }

            composable<AiStudioRoute> {
                AiStudioScreen(
                    aiEnabled = settings.aiEnabled,
                    aiState = aiState,
                    repositories = repositories,
                    providers = aiProviders,
                    localModels = localModels,
                    hasAiKey = viewModel::hasAiKey,
                    onSetAiEnabled = viewModel::setAiEnabled,
                    onSelectRepo = viewModel::selectAiRepo,
                    onToggleLiveDiff = viewModel::toggleIncludeLiveDiff,
                    onSendPrompt = viewModel::sendAiPrompt,
                    onCancelStream = viewModel::cancelAiStreaming,
                    onClearChat = viewModel::clearAiChat,
                    onSetActiveProvider = viewModel::setActiveAiProvider,
                    onUpdateProvider = viewModel::updateAiProvider,
                    onAddCustomProvider = viewModel::addCustomAiProvider,
                    onDeleteCustomProvider = viewModel::deleteCustomAiProvider,
                    onTestProvider = viewModel::testAiProvider,
                    onImportGguf = viewModel::importGgufModel,
                    onDeleteLocalModel = viewModel::deleteLocalModel,
                )
            }

            composable<SettingsRoute> {
                SettingsScreen(
                    settings = settings,
                    sshKeys = sshKeys,
                    onUpdateAuthor = viewModel::updateAuthor,
                    onSetSyncNotifications = viewModel::setSyncNotificationsEnabled,
                    onSetThemeMode = viewModel::setThemeMode,
                    onUpdateOAuthClients = viewModel::updateOAuthClients,
                    onGenerateSshKey = viewModel::generateSshKey,
                    onDeleteSshKey = viewModel::deleteSshKey,
                    onExportBackup = viewModel::exportBackupToUri,
                    onImportBackup = viewModel::importBackupFromUri,
                    onNotifyCopied = viewModel::emitMessage,
                )
            }
            }
        }
    }
    }

    if (showStartupWizard) {
        StartupConnectSheet(
            settings = settings,
            githubState = githubState,
            resolveFolderName = viewModel::resolveFolderName,
            onSignInToken = viewModel::signInWithGitHubToken,
            onStartDeviceFlow = viewModel::startGitHubDeviceFlow,
            onCheckDeviceFlowNow = viewModel::pollDeviceFlowImmediately,
            onCancelDeviceFlow = viewModel::cancelGitHubDeviceFlow,
            onSelectFolderAndConnectGitHubRepo = { ghRepo, folderUri, autoSync ->
                manualStartupOpen = false
                viewModel.dismissStartupWizard()
                viewModel.cloneRemoteRepo(
                    name = ghRepo.name,
                    remoteUrl = ghRepo.cloneUrl,
                    username = ghRepo.ownerLogin,
                    token = "",
                    autoSync = autoSync,
                    intervalMinutes = 30,
                    wifiOnly = true,
                    syncSubmodules = false,
                    linkedFolderUri = folderUri,
                    autoCommitOnSync = true,
                    onCreated = { createdId ->
                        navController.navigate(RepoWorkspaceRoute(createdId))
                    },
                )
            },
            onCreateLocalRepoWithFolder = { repoName, folderUri, autoSync ->
                manualStartupOpen = false
                viewModel.dismissStartupWizard()
                viewModel.initLocalRepo(
                    name = repoName,
                    defaultBranch = "main",
                    remoteUrl = "",
                    username = "",
                    token = "",
                    autoSync = autoSync,
                    intervalMinutes = 30,
                    wifiOnly = true,
                    linkedFolderUri = folderUri,
                    autoCommitOnSync = true,
                    onCreated = { createdId ->
                        navController.navigate(RepoWorkspaceRoute(createdId))
                    },
                )
            },
            onDismiss = {
                manualStartupOpen = false
                viewModel.dismissStartupWizard()
            },
            hasClientSecret = viewModel.hasGitHubClientSecret(),
            buildAuthorizeUrl = viewModel::buildGitHubAuthorizeUrl,
        )
    }
}
