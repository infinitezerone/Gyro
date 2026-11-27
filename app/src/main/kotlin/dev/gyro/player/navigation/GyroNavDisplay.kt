package dev.gyro.player.navigation

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import dev.gyro.core.designsystem.theme.GyroMotion
import dev.gyro.core.navigation.Screen
import dev.gyro.feature.home.FavoritesScreen
import dev.gyro.feature.home.FolderDetailScreen
import dev.gyro.feature.home.FolderDetailViewModel
import dev.gyro.feature.home.HomeScreen
import dev.gyro.feature.player.PlayerScreen
import dev.gyro.feature.player.PlayerViewModel
import dev.gyro.feature.remote.RemoteBrowserScreen
import dev.gyro.feature.remote.RemoteBrowserViewModel
import dev.gyro.feature.remote.RemoteSourceEditorScreen
import dev.gyro.feature.remote.RemoteSourceEditorViewModel
import dev.gyro.feature.settings.AudioSubtitleSettingsScreen
import dev.gyro.feature.settings.SettingsScreen
import dev.gyro.feature.settings.VideoRenderingSettingsScreen
import dev.gyro.feature.settings.folders.FolderManagementScreen
import dev.gyro.feature.settings.gestures.GestureSettingsScreen
import dev.gyro.feature.settings.mpv.MpvConfigEditorScreen
import dev.gyro.player.MainActivityViewModel

/**
 * Top-level navigation display orchestrating screens and transitions via Navigation 3.
 */
@Composable
fun GyroNavDisplay(
    appState: GyroAppState,
    viewModel: MainActivityViewModel,
    onFinish: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Invoked once the player destination has actually left the screen.
     *
     * Fires from the player entry's composition disposal, which Nav3 performs only after the pop
     * transition has finished — the earliest moment at which tearing the session down can no longer
     * pull the video surface out of a visible screen.
     */
    onPlayerExited: () -> Unit = {},
) {
    val sessionInfo by viewModel.sessionInfo.collectAsStateWithLifecycle()

    NavDisplay(
        backStack = appState.backStack,
        modifier = modifier.fillMaxSize(),
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator()
            ),
            onBack = {
                val popped = appState.popBack()
                if (popped == null) {
                    onFinish()
                }
            },
        transitionSpec = {
            slideInHorizontally(
                initialOffsetX = { fullWidth -> fullWidth },
                animationSpec = GyroMotion.navSlideSpec,
            ) togetherWith
                slideOutHorizontally(
                    targetOffsetX = { fullWidth -> -fullWidth / 4 },
                    animationSpec = GyroMotion.navSlideSpec,
                ) +
                fadeOut(
                    targetAlpha = 0.0f,
                    animationSpec = GyroMotion.navFadeSpec,
                )
        },
        popTransitionSpec = {
            slideInHorizontally(
                initialOffsetX = { fullWidth -> -fullWidth / 4 },
                animationSpec = GyroMotion.navSlideSpec,
            ) +
                fadeIn(
                    initialAlpha = 0.0f,
                    animationSpec = GyroMotion.navFadeSpec,
                ) togetherWith
                slideOutHorizontally(
                    targetOffsetX = { fullWidth -> fullWidth },
                    animationSpec = GyroMotion.navSlideSpec,
                )
        },
        predictivePopTransitionSpec = {
            slideInHorizontally(
                initialOffsetX = { fullWidth -> -fullWidth / 4 },
                animationSpec = GyroMotion.navSlideSpec,
            ) +
                fadeIn(
                    initialAlpha = 0.0f,
                    animationSpec = GyroMotion.navFadeSpec,
                ) togetherWith
                slideOutHorizontally(
                    targetOffsetX = { fullWidth -> fullWidth },
                    animationSpec = GyroMotion.navSlideSpec,
                )
        },
        entryProvider = entryProvider {
            entry<Screen.Home> {
                HomeScreen(
                    viewModel = hiltViewModel(),
                    favoritesViewModel = hiltViewModel(),
                    onOpenFolder = { folderName ->
                        if (appState.currentScreen is Screen.Home) {
                            appState.backStack.add(Screen.FolderDetail(folderName))
                        }
                    },
                    onOpenAllVideos = {
                        if (appState.currentScreen is Screen.Home) {
                            appState.backStack.add(Screen.FolderDetail(null))
                        }
                    },
                    onPlayVideo = { item, currentList ->
                        viewModel.onPlayVideo(item, currentList)
                        appState.navigateToPlayer(item.uriString.toUri())
                    },
                    onOpenSingleUri = { uri ->
                        viewModel.onPlaySingleUri(uri)
                        appState.navigateToPlayer(uri)
                    },
                    onOpenStreamWithHeaders = { uri, headers ->
                        viewModel.onPlaySingleUri(uri, headers)
                        appState.navigateToPlayer(uri)
                    },
                    onOpenSettings = {
                        appState.navigateToSettings()
                    },
                    onOpenFolderManagement = {
                        appState.backStack.add(Screen.FolderManagement)
                    },
                    onOpenRemoteSource = { sourceId ->
                        appState.backStack.add(Screen.RemoteBrowser(sourceId))
                    },
                    onEditRemoteSource = { sourceId ->
                        appState.backStack.add(Screen.RemoteSourceEditor(sourceId))
                    },
                    onOpenFavorites = {
                        appState.backStack.add(Screen.Favorites)
                    },
                    onOpenHistory = {
                        appState.backStack.add(Screen.History)
                    },
                    onWarmUpPlayer = {
                        viewModel.warmUpPlayerEngine()
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            entry<Screen.FolderDetail> { folderDetailRoute ->
                FolderDetailScreen(
                    onBack = {
                        appState.popBack()
                    },
                    onPlayVideo = { item, currentList ->
                        viewModel.onPlayVideo(item, currentList)
                        appState.navigateToPlayer(item.uriString.toUri())
                    },
                    onOpenUri = { uri ->
                        viewModel.onPlaySingleUri(uri)
                        appState.navigateToPlayer(uri)
                    },
                    viewModel = hiltViewModel<FolderDetailViewModel, FolderDetailViewModel.Factory>(
                        key = folderDetailRoute.folderName ?: "__all_videos__",
                    ) { factory ->
                        factory.create(folderDetailRoute.folderName)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            entry<Screen.RemoteBrowser> { browserRoute ->
                RemoteBrowserScreen(
                    onBack = { appState.popBack() },
                    onPlayVideo = { item, currentList ->
                        viewModel.onPlayVideo(item, currentList)
                        appState.navigateToPlayer(item.uriString.toUri())
                    },
                    viewModel = hiltViewModel<RemoteBrowserViewModel, RemoteBrowserViewModel.Factory>(
                        key = "${browserRoute.sourceId}:${browserRoute.initialPath.orEmpty()}",
                    ) { factory ->
                        factory.create(browserRoute.sourceId, browserRoute.initialPath)
                    },
                )
            }
            entry<Screen.RemoteSourceEditor> { editorRoute ->
                RemoteSourceEditorScreen(
                    onBack = { appState.popBack() },
                    viewModel = hiltViewModel<RemoteSourceEditorViewModel, RemoteSourceEditorViewModel.Factory>(
                        key = editorRoute.sourceId ?: "__new_remote_source__",
                    ) { factory ->
                        factory.create(editorRoute.sourceId)
                    },
                )
            }
            entry<Screen.Favorites> {
                FavoritesScreen(
                    onBack = { appState.popBack() },
                    onPlayVideo = { item, currentList ->
                        viewModel.onPlayVideo(item, currentList)
                        appState.navigateToPlayer(item.uriString.toUri())
                    },
                    onOpenUri = { uri ->
                        viewModel.onPlaySingleUri(uri)
                        appState.navigateToPlayer(uri)
                    },
                    onOpenRemoteBrowser = { sourceId, initialPath ->
                        appState.backStack.add(Screen.RemoteBrowser(sourceId, initialPath))
                    },
                    modifier = Modifier.fillMaxSize(),
                    viewModel = hiltViewModel(),
                )
            }
            entry<Screen.History> {
                dev.gyro.feature.home.HistoryScreen(
                    onBack = { appState.popBack() },
                    onPlayVideo = { item, currentList ->
                        viewModel.onPlayVideo(item, currentList)
                        appState.navigateToPlayer(item.uriString.toUri())
                    },
                    onOpenUri = { uri ->
                        viewModel.onPlaySingleUri(uri)
                        appState.navigateToPlayer(uri)
                    },
                    modifier = Modifier.fillMaxSize(),
                    viewModel = hiltViewModel(),
                )
            }
            entry<Screen.Player> { playerScreen ->
                val playerViewModel: PlayerViewModel = hiltViewModel()
                // The player scene is disposed only once its exit transition is over. Guarding on the
                // back stack keeps a configuration-change replay (which also disposes composition)
                // from being mistaken for the user leaving.
                DisposableEffect(playerScreen) {
                    onDispose {
                        if (!appState.isPlayerOnStack) onPlayerExited()
                    }
                }
                val targetInitUri = if (sessionInfo.isActive && sessionInfo.activeUri != null) {
                    sessionInfo.activeUri
                } else {
                    playerScreen.uri
                }
                LaunchedEffect(playerScreen) {
                    playerViewModel.initialize(targetInitUri)
                }
                PlayerScreen(
                    viewModel = playerViewModel,
                    currentUri = targetInitUri ?: playerScreen.uri,
                    isActiveDestination = appState.currentScreen is Screen.Player,
                    isExitingDestination = !appState.isPlayerOnStack,
                    onBack = {
                        appState.popBack()
                    },
                    onOpenSettings = {
                        appState.navigateToSettings()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.Settings> {
                SettingsScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        appState.popBack()
                    },
                    onOpenFolderManagement = {
                        appState.navigateToFolderManagement()
                    },
                    onNavigateToGestures = {
                        appState.navigateToGestureSettings()
                    },
                    onNavigateToVideoRendering = {
                        appState.navigateToVideoRenderingSettings()
                    },
                    onNavigateToAudioSubtitle = {
                        appState.navigateToAudioSubtitleSettings()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.AudioSubtitleSettings> {
                AudioSubtitleSettingsScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        appState.popBack()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.VideoRenderingSettings> {
                VideoRenderingSettingsScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        appState.popBack()
                    },
                    onNavigateToMpvConfig = {
                        appState.navigateToMpvConfig()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.FolderManagement> {
                FolderManagementScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        appState.popBack()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.MpvConfigEditor> {
                MpvConfigEditorScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        appState.popBack()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            entry<Screen.GestureSettings> {
                GestureSettingsScreen(
                    viewModel = hiltViewModel(),
                    onBack = {
                        appState.popBack()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    )
}
