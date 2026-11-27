package dev.gyro.player.navigation

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp as lerpRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlin.math.roundToInt
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.metadata
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import dev.gyro.core.designsystem.component.FolderLaunchOrigin
import dev.gyro.core.designsystem.component.LocalLaunchingFolderKey
import dev.gyro.core.designsystem.component.LocalOnFolderLaunchOrigin
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroMotion
import dev.gyro.core.navigation.Screen
import dev.gyro.feature.home.FavoritesScreen
import dev.gyro.feature.home.FolderDetailScreen
import dev.gyro.feature.home.FolderDetailViewModel
import dev.gyro.feature.home.FolderLaunchGhostCard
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
    val folderLaunchOriginHolder = remember {
        object {
            var value = FolderLaunchOrigin()
        }
    }
    val consumedRevealTokenHolder = remember {
        object {
            var value = 0L
        }
    }
    var nextLaunchToken by remember { mutableLongStateOf(0L) }
    var activeGhostLaunch by remember { mutableStateOf<FolderLaunchOrigin?>(null) }
    var readyRevealToken by remember { mutableLongStateOf(0L) }
    var completedRevealToken by remember { mutableLongStateOf(0L) }
    val sharedRevealAnim = remember(activeGhostLaunch?.launchToken) { Animatable(0f) }
    var displayRootOrigin by remember { mutableStateOf(Offset.Zero) }
    var displayContainerSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(activeGhostLaunch?.launchToken, readyRevealToken) {
        val launch = activeGhostLaunch ?: return@LaunchedEffect
        if (readyRevealToken == launch.launchToken) {
            sharedRevealAnim.snapTo(0f)
            sharedRevealAnim.animateTo(
                targetValue = 1f,
                animationSpec = GyroMotion.navContainerTransformSpec,
            )
            completedRevealToken = launch.launchToken
            if (activeGhostLaunch?.launchToken == launch.launchToken) {
                activeGhostLaunch = null
            }
        }
    }

    CompositionLocalProvider(
        LocalOnFolderLaunchOrigin provides { origin ->
            val token = ++nextLaunchToken
            val stamped = origin.copy(launchToken = token)
            folderLaunchOriginHolder.value = stamped
            if (stamped.boundsInRoot != ComposeRect.Zero) {
                activeGhostLaunch = stamped
            }
        },
        LocalLaunchingFolderKey provides activeGhostLaunch
            ?.takeIf { readyRevealToken == it.launchToken }
            ?.itemKey,
    ) {
        Box(
            modifier = modifier
                .onSizeChanged { displayContainerSize = it }
                .onGloballyPositioned { coords ->
                    if (coords.isAttached) {
                        displayRootOrigin = coords.boundsInRoot().topLeft
                    }
                },
        ) {
        NavDisplay(
            backStack = appState.backStack,
            modifier = Modifier.fillMaxSize(),
            entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator()
        ),
        onBack = {
            activeGhostLaunch = null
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
                        appState.backStack.add(Screen.FolderDetail(folderName))
                    },
                    onOpenAllVideos = {
                        appState.backStack.add(Screen.FolderDetail(null))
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
            entry<Screen.FolderDetail>(
                metadata = metadata {
                    put(NavDisplay.TransitionKey) {
                        val launch = folderLaunchOriginHolder.value
                        val hasBounds = launch.launchToken > 0L && launch.boundsInRoot != ComposeRect.Zero
                        ContentTransform(
                            targetContentEnter = if (hasBounds) {
                                EnterTransition.None
                            } else {
                                fadeIn(animationSpec = GyroMotion.navExpandFadeSpec)
                            },
                            initialContentExit = fadeOut(
                                targetAlpha = 0.0f,
                                animationSpec = GyroMotion.navContainerTransformSpec,
                            ),
                            targetContentZIndex = 1f,
                        )
                    }
                    put(NavDisplay.PopTransitionKey) {
                        fadeIn(
                            animationSpec = GyroMotion.navFadeSpec,
                        ) togetherWith
                            fadeOut(
                                animationSpec = GyroMotion.navFadeSpec,
                            )
                    }
                    put(NavDisplay.PredictivePopTransitionKey) {
                        fadeIn(
                            animationSpec = GyroMotion.navPredictiveFadeSpec,
                        ) togetherWith
                            fadeOut(
                                animationSpec = GyroMotion.navPredictiveFadeSpec,
                            )
                    }
                },
            ) { folderDetailRoute ->
                val revealOrigin = remember(folderDetailRoute) {
                    folderLaunchOriginHolder.value.takeIf {
                        it.launchToken > 0L &&
                            it.boundsInRoot != ComposeRect.Zero &&
                            it.launchToken != consumedRevealTokenHolder.value
                    }?.also {
                        consumedRevealTokenHolder.value = it.launchToken
                    }
                }
                val revealProgress = if (
                    revealOrigin != null &&
                    completedRevealToken != revealOrigin.launchToken &&
                    activeGhostLaunch?.launchToken == revealOrigin.launchToken
                ) {
                    sharedRevealAnim.value
                } else {
                    1f
                }
                LaunchedEffect(revealOrigin?.launchToken) {
                    if (revealOrigin != null && activeGhostLaunch?.launchToken == revealOrigin.launchToken) {
                        readyRevealToken = revealOrigin.launchToken
                    }
                }
                DisposableEffect(revealOrigin?.launchToken) {
                    onDispose {
                        if (revealOrigin != null && activeGhostLaunch?.launchToken == revealOrigin.launchToken) {
                            activeGhostLaunch = null
                        }
                    }
                }
                FolderCarrierRevealBox(
                    launchOrigin = revealOrigin,
                    progress = revealProgress,
                    displayRootOrigin = displayRootOrigin,
                    preMeasuredSize = displayContainerSize,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    FolderDetailScreen(
                        onBack = {
                            activeGhostLaunch = null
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

        activeGhostLaunch?.let { ghost ->
            FolderLaunchGhostOverlay(
                origin = ghost,
                progress = sharedRevealAnim.value,
                isReady = readyRevealToken == ghost.launchToken,
                displayRootOrigin = displayRootOrigin,
                containerSize = displayContainerSize,
            )
        }
        }
    }
}

/**
 * Expanding translucent carrier card wrapper for [FolderDetailScreen]: clips and fades in from
 * the tapped folder card's bounds toward full screen, then hands off cleanly with zero layout
 * cost once settled.
 */
@Composable
private fun FolderCarrierRevealBox(
    launchOrigin: FolderLaunchOrigin?,
    progress: Float,
    displayRootOrigin: Offset,
    preMeasuredSize: IntSize,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    var localMeasuredSize by remember { mutableStateOf(IntSize.Zero) }
    val containerSize = if (localMeasuredSize.width > 0 && localMeasuredSize.height > 0) {
        localMeasuredSize
    } else {
        preMeasuredSize
    }
    val density = LocalDensity.current
    val isAnimating = launchOrigin != null && progress < 0.999f

    val isDark = GyroColors.IsDark
    val surfaceTint = if (isDark) GyroColors.SurfaceVariant else GyroColors.Surface
    val useGridCover = launchOrigin != null && launchOrigin.isGrid && launchOrigin.coverBoundsInRoot != ComposeRect.Zero
    val cardAlpha = if (useGridCover) {
        1f
    } else {
        (0.18f + (progress / 0.24f).coerceIn(0f, 1f) * 0.62f + progress * 0.20f).coerceIn(0f, 1f)
    }
    val pageContentAlpha = if (useGridCover) {
        val u = ((progress - 0.12f) / 0.44f).coerceIn(0f, 1f)
        u * u * (3f - 2f * u)
    } else {
        (progress / 0.55f).coerceIn(0f, 1f)
    }
    val coverFadeAlpha = if (useGridCover) {
        val t = ((progress - 0.05f) / 0.37f).coerceIn(0f, 1f)
        (1f - t * t).coerceIn(0f, 1f)
    } else {
        0f
    }

    val hasMeasuredBounds = isAnimating && containerSize.width > 0 && containerSize.height > 0
    val startRect = if (hasMeasuredBounds) {
        (if (useGridCover) launchOrigin.coverBoundsInRoot else launchOrigin.boundsInRoot)
            .translate(-displayRootOrigin)
    } else {
        ComposeRect.Zero
    }
    val targetRect = if (hasMeasuredBounds) {
        ComposeRect(
            left = 0f,
            top = 0f,
            right = containerSize.width.toFloat(),
            bottom = containerSize.height.toFloat(),
        )
    } else {
        ComposeRect.Zero
    }
    val currentRect = if (hasMeasuredBounds) lerpRect(startRect, targetRect, progress) else ComposeRect.Zero
    val startCornerPx = with(density) {
        (if (useGridCover) 6.dp else if (launchOrigin?.isGrid != false) 16.dp else 12.dp).toPx()
    }
    val cornerPx = startCornerPx * (1f - progress)
    val pageScale = if (hasMeasuredBounds) {
        if (launchOrigin.isGrid) {
            (currentRect.width / containerSize.width.toFloat()).coerceIn(0.2f, 1f)
        } else {
            0.88f + 0.12f * progress
        }
    } else {
        1f
    }

    Box(
        modifier = modifier
            .onSizeChanged { localMeasuredSize = it }
            .then(
                when {
                    hasMeasuredBounds -> {
                        Modifier
                            .graphicsLayer {
                                clip = true
                                shape = CarrierRectShape(currentRect, cornerPx)
                            }
                            .drawWithContent {
                                // Expanding translucent carrier backdrop visible immediately behind
                                // the zooming folder while the scaled destination page grows inside it.
                                drawRoundRect(
                                    color = surfaceTint.copy(alpha = cardAlpha),
                                    topLeft = currentRect.topLeft,
                                    size = currentRect.size,
                                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                                )
                                drawContent()
                            }
                    }
                    isAnimating -> Modifier.graphicsLayer { alpha = 0f }
                    else -> Modifier
                }
            ),
    ) {
        if (hasMeasuredBounds) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0f)
                        translationX = currentRect.left
                        translationY = currentRect.top
                        scaleX = pageScale
                        scaleY = pageScale
                        alpha = pageContentAlpha
                    },
            ) {
                content()
            }
            if (useGridCover && coverFadeAlpha > 0.005f) {
                val coverWidthDp = with(density) { currentRect.width.toDp() }
                val coverHeightDp = with(density) { currentRect.height.toDp() }
                Box(
                    modifier = Modifier
                        .size(width = coverWidthDp, height = coverHeightDp)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin(0f, 0f)
                            translationX = currentRect.left
                            translationY = currentRect.top
                            alpha = coverFadeAlpha
                        },
                ) {
                    val bitmap = launchOrigin.previewBitmap
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.linearGradient(
                                        if (isDark) {
                                            listOf(Color(0xFF28282E), Color(0xFF141417))
                                        } else {
                                            listOf(Color(0xFFE4E4EA), Color(0xFFD0D0D8))
                                        }
                                    )
                                ),
                        )
                    }
                }
            }
        } else {
            content()
        }
    }
}

/**
 * Foreground pocket flap (in grid mode) or folder icon (in list mode) that breathes slightly and
 * dissolves briskly in place as the solid cover card expands out from behind it.
 */
@Composable
private fun FolderLaunchGhostOverlay(
    origin: FolderLaunchOrigin,
    progress: Float,
    isReady: Boolean,
    displayRootOrigin: Offset,
    containerSize: IntSize,
) {
    val density = LocalDensity.current
    val useGridFlap = origin.isGrid && origin.frontFlapBoundsInRoot != ComposeRect.Zero
    val startRect = (if (useGridFlap) origin.frontFlapBoundsInRoot else origin.boundsInRoot)
        .translate(-displayRootOrigin)
    if (startRect.width <= 0f || startRect.height <= 0f) return

    val widthDp = with(density) { startRect.width.toDp() }
    val heightDp = with(density) { startRect.height.toDp() }
    val (scale, rawAlpha, overlayLeft, overlayTop, pivotOrigin) = if (useGridFlap) {
        val fadeT = (progress / 0.28f).coerceIn(0f, 1f)
        GhostTransform(
            scale = 1f + 0.08f * fadeT,
            alpha = 1f - fadeT,
            left = startRect.left,
            top = startRect.top,
            origin = TransformOrigin.Center,
        )
    } else {
        val targetRect = if (containerSize.width > 0 && containerSize.height > 0) {
            ComposeRect(
                left = 0f,
                top = 0f,
                right = containerSize.width.toFloat(),
                bottom = containerSize.height.toFloat(),
            )
        } else {
            startRect
        }
        val currentCarrierRect = lerpRect(startRect, targetRect, progress)
        val fadeT = (progress / 0.34f).coerceIn(0f, 1f)
        val scale = 1f + 0.30f * fadeT
        val scaledW = startRect.width * scale
        val scaledH = startRect.height * scale
        val px = if (containerSize.width > 0) {
            (startRect.center.x / containerSize.width.toFloat()).coerceIn(0f, 1f)
        } else {
            0.5f
        }
        val py = if (containerSize.height > 0) {
            (startRect.center.y / containerSize.height.toFloat()).coerceIn(0f, 1f)
        } else {
            0.5f
        }
        GhostTransform(
            scale = scale,
            alpha = 1f - fadeT,
            left = currentCarrierRect.left + (currentCarrierRect.width - scaledW) * px,
            top = currentCarrierRect.top + (currentCarrierRect.height - scaledH) * py,
            origin = TransformOrigin(0f, 0f),
        )
    }
    val iconAlpha = if (isReady) rawAlpha else 0f
    if (isReady && iconAlpha <= 0f) return

    Box(
        modifier = Modifier
            .size(width = widthDp, height = heightDp)
            .graphicsLayer {
                transformOrigin = pivotOrigin
                translationX = overlayLeft
                translationY = overlayTop
                scaleX = scale
                scaleY = scale
                alpha = iconAlpha
            },
    ) {
        FolderLaunchGhostCard(
            origin = origin,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

private data class GhostTransform(
    val scale: Float,
    val alpha: Float,
    val left: Float,
    val top: Float,
    val origin: TransformOrigin,
)

private class CarrierRectShape(
    private val rect: ComposeRect,
    private val cornerPx: Float,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline = Outline.Rounded(
        RoundRect(
            rect = rect,
            cornerRadius = CornerRadius(cornerPx, cornerPx),
        )
    )
}
