package dev.gyro.feature.player

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.provider.Settings
import android.util.Rational
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import dev.gyro.core.designsystem.component.FavoriteFolderOption
import dev.gyro.core.designsystem.component.FavoriteTargetPickerSheet
import dev.gyro.core.designsystem.theme.GyroMotion
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.domain.model.PlaybackFailureReason
import dev.gyro.core.domain.model.PlaybackSessionEvent
import dev.gyro.core.domain.model.PlaybackTriggerSource
import dev.gyro.core.domain.session.PlaylistRepeatMode
import dev.gyro.core.domain.session.SleepTimerMode
import dev.gyro.core.model.ChapterInfo
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.SkipPlan
import dev.gyro.core.model.SkipProfile
import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipSegment
import dev.gyro.core.model.SkipSegmentKind
import dev.gyro.core.model.SkipTimeline
import dev.gyro.core.model.UserSettings
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.engine.model.PlaybackSnapshot
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.ResizeMode
import dev.gyro.engine.model.TrackType
import dev.gyro.engine.model.VideoDimensions
import dev.gyro.feature.player.surface.GyroSurfaceView
import dev.gyro.feature.player.component.PlayerBackendFallbackSnackbar
import dev.gyro.feature.player.component.PlayerBufferingSpinner
import dev.gyro.feature.player.component.PlayerControlsOverlay
import dev.gyro.feature.player.component.PlayerEmptyStateOverlay
import dev.gyro.feature.player.component.PlayerErrorOverlayHost
import dev.gyro.feature.player.component.PlayerErrorUiState
import dev.gyro.feature.player.component.PlayerHudOverlay
import dev.gyro.feature.player.component.PlayerNoticeStage
import dev.gyro.feature.player.component.PlayerOverlayActions
import dev.gyro.feature.player.component.PlayerPipLifecycleEffects
import dev.gyro.feature.player.component.PlayerSkipSegmentPill
import dev.gyro.feature.player.component.PlayerSkipUndoPill
import dev.gyro.feature.player.component.PlayerSkipUpcomingPill
import dev.gyro.feature.player.component.PlayerStatsOverlay
import dev.gyro.feature.player.component.PlayerSystemEffects
import dev.gyro.feature.player.component.PlayerVideoFeedLayer
import dev.gyro.feature.player.component.sheet.PlayerSheetRoute
import dev.gyro.feature.player.component.sheet.panels.SleepTimerCustomWheelSheet
import dev.gyro.feature.player.component.sheet.panels.resolveCustomSleepTimerInitialMinutes
import dev.gyro.feature.player.gesture.PlayerZoomState

/**
 * Top-level Player destination Composable.
 * Orchestrates player states and delegates visual and lifecycle concerns into modular layers:
 * - [PlayerSystemEffects]: Window flags, immersive bars, color gamut, power monitor
 * - [PlayerPipLifecycleEffects]: Picture-in-Picture negotiation, broadcast receiver, orientation memory
 * - [PlayerVideoFeedLayer]: Video surface, aspect ratio, vertical feed pager, poster thumbnails
 * - Direct overlays: Control chrome, gesture HUD, diagnostic telemetry, bottom sheets
 */
@Composable
fun PlayerScreen(
    viewModel: PlayerViewModel,
    modifier: Modifier = Modifier,
    currentUri: Uri? = null,
    isActiveDestination: Boolean = true,
    isExitingDestination: Boolean = false,
    onBack: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenOnlineSubtitleSources: () -> Unit = onOpenSettings,
) {
    val context = LocalContext.current
    val componentActivity = remember(context) { context.findComponentActivity() }
    val activity: Activity? = componentActivity
    val configuration = LocalConfiguration.current
    val scope = rememberCoroutineScope()
    val playerState = rememberPlayerState(activity = activity)
    var isExiting by remember { mutableStateOf(false) }

    // Back committed (predictive gesture accepted or HUD back press): disable auto-PiP
    // synchronously alongside system-bar and orientation release so leaving via Home during the
    // pop transition never pulls an already-exited player into PiP, and reset transient A-B loop & speed.
    val clearSessionOnlyControlsOnExit = remember(viewModel) {
        {
            if (viewModel.state.value.abLoopASeconds >= 0.0 || viewModel.state.value.abLoopBSeconds >= 0.0) {
                viewModel.clearAbLoop()
            }
            if ("speed" !in viewModel.mpvConfOverriddenKeys.value && viewModel.state.value.speed != 1.0f) {
                viewModel.setSpeed(1.0f)
            }
        }
    }
    val onBackCommitted = remember(playerState, componentActivity, clearSessionOnlyControlsOnExit, onBack) {
        {
            if (!isExiting) {
                isExiting = true
                disableAutoEnterPip(componentActivity)
                playerState.releaseSystemUi()
                clearSessionOnlyControlsOnExit()
            }
            onBack()
        }
    }
    LaunchedEffect(isExitingDestination) {
        if (isExitingDestination) {
            isExiting = true
            disableAutoEnterPip(componentActivity)
            playerState.releaseSystemUi()
            clearSessionOnlyControlsOnExit()
        }
    }

    // 1. Session & Playback States
    val snapshot by viewModel.state.collectAsStateWithLifecycle()
    val playbackState = snapshot.playbackState
    val isPlaying = snapshot.isPlaying
    val durationMs = snapshot.durationMs

    // Sticky for the lifetime of this screen instance: a session teardown must never be able to
    // make an already-playing screen look like it was opened empty.
    var hasEverHadContent by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(playbackState, durationMs) {
        if (durationMs > 0L || playbackState != PlaybackState.IDLE) {
            hasEverHadContent = true
        }
    }
    val timePosState = viewModel.timePosMs.collectAsStateWithLifecycle()
    val bufferedPosState = viewModel.bufferedPosMs.collectAsStateWithLifecycle()
    val hwdecMode = snapshot.hwdecMode
    val speed = snapshot.speed
    val tracks = snapshot.tracks
    val resizeMode = snapshot.resizeMode
    val videoDimensions = snapshot.videoDimensions
    val videoAspect = snapshot.videoAspect
    val mediaTitle = snapshot.mediaTitle
    val chapters = snapshot.chapters
    val hdrFormat = snapshot.hdrFormat

    val liveSettings by viewModel.settings.collectAsStateWithLifecycle()
    val failureReason by viewModel.failureReason.collectAsStateWithLifecycle()
    val renderBackendNotice by viewModel.renderBackendNotice.collectAsStateWithLifecycle()

    val resources = LocalResources.current
    var pendingAutoSkipUndo by remember { mutableStateOf<PlaybackSessionEvent.AutoSkipped?>(null) }
    LaunchedEffect(pendingAutoSkipUndo) {
        if (pendingAutoSkipUndo != null) {
            delay(4_000L)
            pendingAutoSkipUndo = null
        }
    }
    LaunchedEffect(playerState.noticeTrigger) {
        if (playerState.noticeTrigger > 0 && playerState.noticeMessage != null) {
            delay(2_500L)
            playerState.clearNotice()
        }
    }
    LaunchedEffect(viewModel, playerState, resources) {
        viewModel.events.collect { event ->
            when (event) {
                is PlaybackSessionEvent.AbLoopIntervalTooShort -> {
                    playerState.showNotice(
                        resources.getString(dev.gyro.core.designsystem.R.string.ab_loop_interval_too_short),
                    )
                }
                is PlaybackSessionEvent.AutoSkipped -> {
                    pendingAutoSkipUndo = event
                }
                else -> Unit
            }
        }
    }

    // Subtitle quick-toggle state
    val subtitleTracks = tracks.filter { it.type == TrackType.SUBTITLE }
    val subtitleEnabled = subtitleTracks.any { it.isSelected }
    val hasSubtitleTracks = subtitleTracks.isNotEmpty()
    var lastSubTrackId by remember { mutableIntStateOf(-1) }
    LaunchedEffect(tracks) {
        tracks.firstOrNull { it.type == TrackType.SUBTITLE && it.isSelected }?.let { lastSubTrackId = it.id }
    }

    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val isLifecycleStarted = lifecycleState.isAtLeast(Lifecycle.State.STARTED)

    var surfaceViewRef by remember { mutableStateOf<GyroSurfaceView?>(null) }
    val screenshotController = rememberPlayerScreenshotController(
        onSaveScreenshot = viewModel::saveScreenshot,
        onCaptureNativeScreenshot = { title, pos ->
            viewModel.captureNativeScreenshot(title, pos)
        },
        onShowNotice = playerState::showNotice,
    )

    val vmActiveUri by viewModel.activeUri.collectAsStateWithLifecycle()
    val engineCurrentUri = snapshot.currentUri
    val activeUri = vmActiveUri ?: engineCurrentUri ?: currentUri

    // Network sources cannot produce filmstrip frames (the retriever needs a local file), so the
    // precise seeking panel degrades to a time ruler for them.
    val framePreviewAvailable = remember(viewModel, activeUri) { viewModel.canPreviewFrames(activeUri) }

    val playlistMgr = viewModel.playlistManager
    val playlist by playlistMgr.items.collectAsStateWithLifecycle()
    val currentPlaylistIndex by playlistMgr.currentIndex.collectAsStateWithLifecycle()
    LaunchedEffect(activeUri) {
        pendingAutoSkipUndo = null
        if (liveSettings.playbackOrientationMode == dev.gyro.core.model.PlaybackOrientation.BY_VIDEO) {
            playerState.hasManualOrientationOverride = false
        }
    }
    val skipProfile by viewModel.skipProfile.collectAsStateWithLifecycle()
    // 片头/片尾设定按剧集保存；识别不到所在文件夹时画廊里不提供这两组工具。
    val skipCalibrationAvailable = remember(activeUri, playlist) {
        isSkipCalibrationAvailable(activeUri, playlist)
    }
    val skipPlan = remember(
        durationMs,
        skipProfile,
        liveSettings.skipIntroSeconds,
        liveSettings.skipOutroSeconds,
    ) {
        SkipTimeline.plan(
            durationMs = durationMs,
            profile = skipProfile,
            globalIntroSeconds = liveSettings.skipIntroSeconds,
            globalOutroSeconds = liveSettings.skipOutroSeconds,
        )
    }
    val playlistRepeatMode by viewModel.playlistRepeatMode.collectAsStateWithLifecycle()
    // 列表循环时最后一集也有“下一个”（回到第一集），否则按钮会在循环开启后莫名消失。
    val hasNext = playlistMgr.hasNext ||
        (playlistRepeatMode == PlaylistRepeatMode.LOOP_ALL && playlist.size > 1)

    val currentPosterBitmap by produceState<android.graphics.Bitmap?>(initialValue = null, activeUri) {
        value = activeUri?.let { viewModel.loadPosterBitmap(it) }
    }

    fun openUri(uri: Uri) {
        val item = playlist.firstOrNull { it.uriString == uri.toString() }
        viewModel.openUri(
            uri,
            initialWidth = item?.width ?: 0,
            initialHeight = item?.height ?: 0
        )
    }

    // Aspect ratio & Viewport calculations
    val targetAspectRatio = remember(videoDimensions, videoAspect) {
        val ratio = when {
            videoAspect > 0f -> videoAspect
            videoDimensions.height > 0 -> videoDimensions.width.toFloat() / videoDimensions.height
            else -> 16f / 9f
        }.coerceIn(0.42f, 2.38f)
        Rational((ratio * 1000).toInt(), 1000)
    }

    val viewport = rememberPlayerViewportState()
    val videoSourceRect = remember(
        viewport.fullscreenContainerOriginInWindow,
        viewport.fullscreenContainerSize,
        targetAspectRatio,
        resizeMode,
    ) {
        val fs = viewport.fullscreenContainerSize
        if (fs.width > 0 && fs.height > 0) {
            val origin = viewport.fullscreenContainerOriginInWindow
            calculateVideoSourceRect(
                Rect(
                    origin.x,
                    origin.y,
                    origin.x + fs.width,
                    origin.y + fs.height
                ),
                targetAspectRatio,
                resizeMode
            )
        } else null
    }

    // Picture-in-Picture State
    var showControlsAfterPipDismiss by remember { mutableStateOf(false) }
    val pipState = rememberPlayerPipState(
        activity = componentActivity,
        isPlaying = isPlaying,
        autoPipEnabled = shouldEnableAutoPip(
            isPlaying = isPlaying,
            autoPipEnabled = liveSettings.autoPip,
            isExiting = isExiting || isExitingDestination,
            isActiveDestination = isActiveDestination,
        ),
        targetAspectRatio = targetAspectRatio,
        videoSourceRect = videoSourceRect,
        onControlsVisibilityChange = { playerState.showControls = it },
        onPipDismissed = {
            viewModel.onPipDismissed()
            showControlsAfterPipDismiss = true
        }
    )
    val isPipLayout = pipState.isPipLayout
    val hideChrome = pipState.shouldHideChrome
    val freezeViewportFullscreen = hideChrome || pipState.isTransitionActive

    // Telemetry sampling state (active strictly when stats overlay is visible and screen is started)
    val isStatsActive by remember(isLifecycleStarted, playerState) {
        derivedStateOf {
            isLifecycleStarted && playerState.statsOverlayEnabled
        }
    }
    val telemetryState = rememberPlayerTelemetryState(
        diagnosticsFlow = viewModel.diagnostics,
        isActive = isPlaying && isStatsActive,
    )

    LaunchedEffect(isPipLayout) {
        if (isPipLayout) {
            playerState.activeSheetTab = null
            playerState.clearNotice()
        }
    }

    val windowLayout = rememberPlayerWindowLayout(configuration)
    val isLargeScreen = windowLayout.isLargeScreen
    val isLandscape = windowLayout.isLandscape
    val handleCast: () -> Unit = {
        val started = runCatching {
            context.startActivity(Intent(Settings.ACTION_CAST_SETTINGS))
        }.isSuccess
        if (!started) {
            playerState.showNotice(
                resources.getString(dev.gyro.core.designsystem.R.string.cast_unavailable_notice),
            )
        }
    }
    val overlayActions = rememberPlayerScreenActions(
        viewModel = viewModel,
        playerState = playerState,
        screenshotController = screenshotController,
        activity = componentActivity,
        configuration = configuration,
        onBack = onBackCommitted,
        durationMsProvider = { durationMs },
        timePosMsProvider = { timePosState.value },
        surfaceViewProvider = { surfaceViewRef },
        mediaTitleProvider = { snapshot.mediaTitle },
        subtitleEnabled = subtitleEnabled,
        lastSubTrackId = lastSubTrackId,
        hasSubtitleTracks = hasSubtitleTracks,
        onEnterPiP = { pipState.enterPip() },
        onCast = handleCast,
    )

    val scrubState = playerState.scrubState
    val zoomState = playerState.zoomState
    val filePickers = rememberPlayerFilePickers(
        viewModel = viewModel,
        onShowNotice = playerState::showNotice,
    )

    val videoFrameBounds = rememberVideoFrameBounds(
        viewport = viewport,
        videoAspect = videoAspect,
        videoDimensions = videoDimensions,
        resizeMode = resizeMode,
        videoSourceRect = videoSourceRect,
    )
    val composeVideoBounds = videoFrameBounds.rect
    val videoBottomDp = videoFrameBounds.bottomDp

    val dynamicConfig = liveSettings.gestureConfig
    // Error and first-frame init have no meaningful timeline to seek or frame to zoom: only
    // tap-to-reveal-controls is left here. The configured vertical mode still applies - SWITCH_VIDEO
    // is owned by the pager, BRIGHTNESS_AND_VOLUME is simply inert. Mid-play rebuffering counts as
    // ready because a decoded frame is on screen.
    val playbackReadyForGestures = snapshot.playbackState != PlaybackState.ERROR &&
        !snapshot.session.isSwitching &&
        snapshot.firstFrameRendered
    val gestureConfig = remember(
        dynamicConfig,
        liveSettings.gesturesEnabled,
        playerState.isLocked,
        playbackReadyForGestures
    ) {
        effectiveGestureConfig(
            base = dynamicConfig,
            gesturesEnabled = liveSettings.gesturesEnabled,
            locked = playerState.isLocked,
            playbackReadyForGestures = playbackReadyForGestures,
        )
    }

    PlayerNeighborPosterPrefetch(
        context = context,
        playlist = playlist,
        currentPlaylistIndex = currentPlaylistIndex,
        verticalSwipeMode = gestureConfig.verticalSwipeMode,
    )

    val rawGestureModifier = rememberPlayerGestureModifier(
        context = context,
        windowLayout = windowLayout,
        isPipActive = isPipLayout || hideChrome,
        activeUri = activeUri,
        playerState = playerState,
        isPlaying = isPlaying,
        currentPosMsProvider = { timePosState.value },
        durationMs = durationMs,
        speed = speed,
        scope = scope,
        zoomState = zoomState,
        scrubState = scrubState,
        containerSize = viewport.containerSize,
        composeVideoBounds = composeVideoBounds,
        viewModel = viewModel,
        gestureConfig = gestureConfig
    )
    val gestureModifier = if (!isPipLayout) rawGestureModifier else Modifier

    // Vertical Pager sync
    val pageCount = playlist.size.coerceAtLeast(1)
    val initialPage = currentPlaylistIndex.coerceIn(0, (pageCount - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(
        initialPage = initialPage,
        pageCount = { pageCount }
    )
    PlayerPagerSync(
        pagerState = pagerState,
        playlist = playlist,
        currentPlaylistIndex = currentPlaylistIndex,
        pageCount = pageCount,
        playerState = playerState,
        scrubState = scrubState,
        activeUri = activeUri,
        onSettledPageChange = { page ->
            viewModel.playAtIndex(page, source = PlaybackTriggerSource.SHORT_VIDEO_SWIPE)
        },
    )

    // 2. Delegate System & Window Effects
    PlayerSystemEffects(
        activity = activity,
        componentActivity = componentActivity,
        playerState = playerState,
        isPlaying = isPlaying,
        isPipLayout = isPipLayout,
        isLandscape = isLandscape,
        isLargeScreen = isLargeScreen,
        isHdr = snapshot.isHdr,
        orientationPolicy = liveSettings.playbackOrientationMode,
        videoWidth = videoDimensions.width,
        videoHeight = videoDimensions.height,
        geometryReady = snapshot.geometryReady,
        scrubState = scrubState,
        onResetAudioGain = { viewModel.session.audio.resetSoftwareGain() },
        onHdrHeadroomChanged = { surfaceViewRef?.applyHdrHeadroom(it) },
    )

    // 3. Delegate PiP Lifecycle Effects
    PlayerPipLifecycleEffects(
        activity = activity,
        playerState = playerState,
        zoomState = zoomState,
        isPipLayout = isPipLayout,
        hideChrome = hideChrome,
        isLandscape = isLandscape,
        onTogglePlayPause = { overlayActions.onTogglePlayPause() },
        onRewind = { viewModel.seekRelative(-10_000L) },
        onForward = { viewModel.seekRelative(10_000L) },
        showControlsAfterPipDismiss = showControlsAfterPipDismiss,
        onConsumeShowControlsAfterPipDismiss = { showControlsAfterPipDismiss = false },
    )

    // 4. Main Player Canvas Box (Optical-neutral monochrome dark mode for color-accurate playback)
    GyroTheme(darkTheme = true, monochrome = true) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Black)
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.nativeKeyEvent.action == android.view.KeyEvent.ACTION_DOWN) {
                    when (keyEvent.nativeKeyEvent.keyCode) {
                        android.view.KeyEvent.KEYCODE_SPACE,
                        android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                            overlayActions.onTogglePlayPause()
                            true
                        }
                        else -> false
                    }
                } else false
            }
            .clipToBounds()
            .onGloballyPositioned { coords ->
                if (!freezeViewportFullscreen && !isPipLayout &&
                    (viewport.fullscreenContainerSize == androidx.compose.ui.unit.IntSize.Zero ||
                        coords.size == viewport.fullscreenContainerSize)
                ) {
                    val pos = coords.positionInWindow()
                    if (kotlin.math.abs(pos.x) < 1f) {
                        viewport.onContainerPositionedInWindow(
                            IntOffset(pos.x.roundToInt(), pos.y.roundToInt()),
                            freezeFullscreen = false
                        )
                    }
                }
            }
            .onSizeChanged { viewport.onContainerSized(it, freezeViewportFullscreen) }
    ) {
        // 1. Video Canvas & Vertical Pager Feed
        PlayerVideoFeedLayer(
            renderController = viewModel.renderController,
            snapshot = snapshot,
            playlist = playlist,
            currentPlaylistIndex = currentPlaylistIndex,
            activeUri = activeUri,
            playerState = playerState,
            viewport = viewport,
            zoomState = zoomState,
            pagerState = pagerState,
            gestureConfig = gestureConfig,
            gestureModifier = gestureModifier,
            isPipLayout = isPipLayout,
            isLandscape = isLandscape,
            freezeViewportFullscreen = freezeViewportFullscreen,
            onSurfaceViewAvailable = { surfaceViewRef = it },
        )

        // 1b. 错误浮层：后端失败与播放错误互斥，最多一张卡
        PlayerErrorOverlayHost(
            state = PlayerErrorUiState(
                backendNotice = renderBackendNotice,
                playbackError =
                    if (snapshot.playbackState == PlaybackState.ERROR) snapshot.error else null,
                failureReason = failureReason,
                isPipLayout = isPipLayout,
            ),
            onSwitchToGpu = { viewModel.switchRenderBackendToGpu() },
            onRetry = { activeUri?.let { openUri(it) } },
            onRetryWithSoftware = if (failureReason is PlaybackFailureReason.CodecCrash && activeUri != null) {
                {
                    viewModel.session.setHwdec(HwdecMode.SOFTWARE)
                    openUri(activeUri)
                }
            } else {
                null
            },
            onSkipNext = if (hasNext) ({ viewModel.playNext() }) else null,
            modifier = Modifier.padding(24.dp),
        )

        // 1c. 缓冲圈
        if (playbackState == PlaybackState.BUFFERING && !isPipLayout) {
            val scheme = activeUri?.scheme?.lowercase()
            val isNetwork = scheme != null && scheme != "content" && scheme != "file"
            PlayerBufferingSpinner(
                diagnosticsFlow = viewModel.diagnostics,
                isNetworkSource = isNetwork,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        // 1d. 空态浮层
        PlayerEmptyStateOverlay(
            visible = !hasEverHadContent &&
                playbackState == PlaybackState.IDLE &&
                durationMs == 0L &&
                !isPipLayout,
            onOpenFile = filePickers.onOpenVideoFile,
            modifier = Modifier.padding(24.dp),
        )

        // 4. Touch HUD (Volume / Brightness / Scrub / Speed / Double-Tap)
        PlayerHudHost(
            playerState = playerState,
            scrubState = scrubState,
            isPipLayout = isPipLayout,
            hideChrome = hideChrome,
            windowLayout = windowLayout,
            durationMs = { durationMs },
        )

        // 5. Real-time Diagnostics HUD (behind controls so TopBar remains clear, zero jump on toggle)
        val shaderLabel = snapshot.shaderState.summaryLabel.orEmpty()
        PlayerStatsHost(
            playerState = playerState,
            viewModel = viewModel,
            activeUri = activeUri,
            isLifecycleStarted = isLifecycleStarted,
            isPipLayout = isPipLayout,
            hideChrome = hideChrome,
            windowLayout = windowLayout,
            diagnosticsFlow = viewModel.diagnostics,
            videoDimensions = videoDimensions,
            videoFrameRate = snapshot.videoFrameRate,
            hwdecMode = hwdecMode,
            hwdecCurrent = snapshot.hwdecCurrent,
            telemetryState = telemetryState,
            hdrLabel = if (snapshot.isHdr) hdrFormat else null,
            mediaTitle = mediaTitle,
            speed = speed,
            deband = snapshot.deband,
            shaderLabel = shaderLabel,
            audioPassthrough = snapshot.audioPassthrough,
            tracks = tracks,
            secondarySubId = snapshot.secondarySubId,
            timePosMs = { timePosState.value },
            bufferedPosMs = { bufferedPosState.value },
        )

        // 6. Top & Bottom Streamline Controls Overlay
        if (!isPipLayout && !hideChrome) {
            PlayerControlsHost(
                playerState = playerState,
                viewModel = viewModel,
                zoomState = zoomState,
                viewport = viewport,
                composeVideoBounds = composeVideoBounds,
                mediaTitle = mediaTitle,
                isPlaying = isPlaying,
                isEnded = playbackState == PlaybackState.ENDED,
                timePosMs = { timePosState.value },
                durationMs = { durationMs },
                bufferedPosMs = { bufferedPosState.value },
                resizeMode = resizeMode,
                speed = speed,
                scrubState = scrubState,
                overlayActions = overlayActions,
                subtitleEnabled = subtitleEnabled,
                abLoopASeconds = snapshot.abLoopASeconds,
                abLoopBSeconds = snapshot.abLoopBSeconds,
                chapters = chapters,
                videoBottomDp = videoBottomDp,
                hdrFormat = hdrFormat,
                activeUri = activeUri,
                posterBitmap = currentPosterBitmap,
                framePreviewAvailable = framePreviewAvailable,
                videoAspectRatio = if (videoDimensions.height > 0) videoDimensions.width.toFloat() / videoDimensions.height.toFloat() else 16f / 9f,
                hwdecMode = hwdecMode,
                showDecoderBadge = snapshot.session is dev.gyro.engine.model.SessionPhase.Loaded &&
                    snapshot.hwdecCurrent.isNotBlank(),
                skipIntroRange = skipPlan.intro?.range,
                skipOutroRange = skipPlan.outro?.range,
                skipProfile = skipProfile,
                skipCalibrationAvailable = skipCalibrationAvailable,
                windowLayout = windowLayout,
            )
        }

        // 7. Modal Tabbed Settings & Playlist Bottom Sheet
        PlayerSheetMountHost(
            playerState = playerState,
            scrubState = scrubState,
            isPipLayout = isPipLayout,
            hideChrome = hideChrome,
            isLandscape = isLandscape,
            viewModel = viewModel,
            snapshot = snapshot,
            playlist = playlist,
            currentPlaylistIndex = currentPlaylistIndex,
            mediaTitle = mediaTitle,
            activeUri = activeUri,
            telemetryState = telemetryState,
            filePickers = filePickers,
            onOpenSettings = onOpenSettings,
            onOpenOnlineSubtitleSources = onOpenOnlineSubtitleSources,
            onEnterPip = { pipState.enterPip() },
            onEnterBackgroundPlayback = {
                viewModel.requestBackgroundPlayback()
                disableAutoEnterPip(componentActivity)
                componentActivity?.moveTaskToBack(true)
            },
            onCast = handleCast,
        )

        // 7b. Skip Intro / Outro floating capsule & auto-skip undo pill
        PlayerSkipSegmentHost(
            playerState = playerState,
            scrubState = scrubState,
            viewModel = viewModel,
            skipPlan = skipPlan,
            autoSkipEnabled = true,
            isAbLoopActive = snapshot.abLoopASeconds >= 0.0 && snapshot.abLoopBSeconds > snapshot.abLoopASeconds,
            pendingAutoSkipUndo = pendingAutoSkipUndo,
            onClearAutoSkipUndo = { pendingAutoSkipUndo = null },
            isPipLayout = isPipLayout,
            hideChrome = hideChrome,
            isLandscape = isLandscape,
            landscapeHorizontalInset = windowLayout.landscapeHorizontalInset,
            durationMs = durationMs,
            activeUri = activeUri,
            playlist = playlist,
            currentPlaylistIndex = currentPlaylistIndex,
            timePosMsProvider = { timePosState.value },
        )

        // 7c. 瞬时提示层
        PlayerNoticeStage(
            message = playerState.noticeMessage,
            showControls = playerState.showControls,
            sheetOpen = playerState.activeSheetTab != null,
            isPipLayout = isPipLayout,
            hideChrome = hideChrome,
            isLandscape = isLandscape,
            landscapeHorizontalInset = windowLayout.landscapeHorizontalInset,
        )

        // 8. Instant camera shutter white flash feedback
        PlayerShutterFlashOverlay(controller = screenshotController)

        // 9. 自动档回退提示
        PlayerBackendFallbackSnackbar(
            fellBackToGpu = renderBackendNotice == RenderBackendNotice.FellBack,
            isPipLayout = isPipLayout,
        )
    }
}
}

@Composable
private fun BoxScope.PlayerHudHost(
    playerState: PlayerState,
    scrubState: PlayerScrubState,
    isPipLayout: Boolean,
    hideChrome: Boolean,
    windowLayout: PlayerWindowLayout,
    durationMs: () -> Long,
) {
    if (!isPipLayout && !hideChrome) {
        PlayerHudOverlay(
            hud = playerState.gestureHud,
            scrubState = scrubState,
            durationMs = durationMs,
            windowLayout = windowLayout,
        )
    }
}

@Composable
private fun BoxScope.PlayerStatsHost(
    playerState: PlayerState,
    viewModel: PlayerViewModel,
    activeUri: Uri?,
    isLifecycleStarted: Boolean,
    isPipLayout: Boolean,
    hideChrome: Boolean,
    windowLayout: PlayerWindowLayout,
    diagnosticsFlow: kotlinx.coroutines.flow.StateFlow<dev.gyro.engine.model.PlaybackDiagnostics>,
    videoDimensions: VideoDimensions,
    videoFrameRate: Float,
    hwdecMode: HwdecMode,
    hwdecCurrent: String,
    telemetryState: PlayerTelemetryState,
    hdrLabel: String?,
    mediaTitle: String,
    speed: Float,
    deband: Boolean,
    shaderLabel: String,
    audioPassthrough: Boolean,
    tracks: List<dev.gyro.engine.model.TrackInfo>,
    secondarySubId: Int,
    timePosMs: () -> Long,
    bufferedPosMs: () -> Long,
) {
    val isStatsOverlayVisible =
        isLifecycleStarted && !isPipLayout && !hideChrome && playerState.statsOverlayEnabled
    if (isStatsOverlayVisible) {
        LaunchedEffect(activeUri, mediaTitle) {
            viewModel.refreshMediaInfo(
                fallbackTitle = mediaTitle,
                fallbackUri = activeUri?.toString() ?: "",
            )
        }
        val primarySub = tracks.firstOrNull { it.type == TrackType.SUBTITLE && it.isSelected }
        val subtitleSummary = primarySub?.let { track ->
            val name = listOfNotNull(
                track.title?.takeIf { it.isNotBlank() },
                track.lang?.takeIf { it.isNotBlank() && it != track.title },
            ).joinToString(" · ").ifBlank { "#${track.id}" }
            if (secondarySubId > 0) "$name (+1)" else name
        }.orEmpty()
        val sourceTypeLabel = when {
            activeUri == null -> ""
            PlaybackProgress.isNetworkStreamUri(activeUri.toString()) ||
                RemoteUri.isRemoteUri(activeUri.toString()) -> "NET"
            else -> "LOCAL"
        }
        val isLandscape = windowLayout.isLandscape
        val landscapeHorizontalInset = windowLayout.landscapeHorizontalInset
        val horizontalSidePadding = if (isLandscape) landscapeHorizontalInset + 8.dp else 12.dp
        val insetModifier = if (isLandscape) {
            Modifier.windowInsetsPadding(
                WindowInsets.displayCutout
                    .union(WindowInsets.statusBars)
                    .only(WindowInsetsSides.Top)
            )
        } else {
            Modifier.windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout))
        }
        PlayerStatsOverlay(
            diagnosticsFlow = diagnosticsFlow,
            videoDimensions = videoDimensions,
            videoFrameRate = videoFrameRate,
            hwdecMode = hwdecMode,
            bitrate = telemetryState.liveVideoBitrate,
            hdrLabel = hdrLabel,
            mediaInfoFlow = viewModel.mediaInfo,
            mediaTitle = mediaTitle,
            hwdecCurrent = hwdecCurrent,
            speed = speed,
            deband = deband,
            shaderLabel = shaderLabel,
            audioPassthrough = audioPassthrough,
            timePosMs = timePosMs,
            bufferedPosMs = bufferedPosMs,
            isLandscape = isLandscape,
            subtitleSummary = subtitleSummary,
            sourceTypeLabel = sourceTypeLabel,
            onDismiss = { playerState.statsOverlayEnabled = false },
            modifier = Modifier
                .align(Alignment.TopStart)
                .then(insetModifier)
                .padding(horizontal = horizontalSidePadding, vertical = 8.dp),
        )
    }
}

@Composable
private fun BoxScope.PlayerControlsHost(
    playerState: PlayerState,
    viewModel: PlayerViewModel,
    zoomState: PlayerZoomState,
    viewport: PlayerViewportState,
    composeVideoBounds: ComposeRect?,
    mediaTitle: String,
    isPlaying: Boolean,
    isEnded: Boolean,
    timePosMs: () -> Long,
    durationMs: () -> Long,
    bufferedPosMs: () -> Long,
    resizeMode: ResizeMode,
    speed: Float,
    scrubState: PlayerScrubState,
    overlayActions: PlayerOverlayActions,
    subtitleEnabled: Boolean,
    abLoopASeconds: Double,
    abLoopBSeconds: Double,
    chapters: List<ChapterInfo>,
    videoBottomDp: Dp?,
    hdrFormat: String,
    activeUri: Uri?,
    posterBitmap: Bitmap?,
    framePreviewAvailable: Boolean,
    videoAspectRatio: Float,
    hwdecMode: dev.gyro.core.model.HwdecMode,
    showDecoderBadge: Boolean,
    skipIntroRange: SkipRange?,
    skipOutroRange: SkipRange?,
    skipProfile: SkipProfile?,
    skipCalibrationAvailable: Boolean,
    windowLayout: PlayerWindowLayout,
) {
    val scope = rememberCoroutineScope()
    val loadFilmstripThumbnail: suspend (Long) -> Bitmap? = remember(viewModel) {
        { timeMs: Long -> viewModel.getFilmstripThumbnail(timeMs) }
    }
    val onResetScreenTransform = remember(playerState, scope, zoomState, viewport, composeVideoBounds) {
        {
            playerState.resetControlsTimeout()
            scope.launch {
                zoomState.animateReset(
                    viewportSize = viewport.containerSize.toSize(),
                    contentBounds = composeVideoBounds
                )
            }
            Unit
        }
    }
    PlayerControlsOverlay(
        isVisible = playerState.showControls,
        isLocked = playerState.isLocked,
        title = mediaTitle.ifBlank { "Gyro Player" },
        isPlaying = isPlaying,
        timePosMs = timePosMs,
        durationMs = durationMs,
        bufferedPosMs = bufferedPosMs,
        resizeMode = resizeMode,
        speed = speed,
        scrubState = scrubState,
        actions = overlayActions,
        isEnded = isEnded,
        subtitleEnabled = subtitleEnabled,
        abLoopASeconds = abLoopASeconds,
        abLoopBSeconds = abLoopBSeconds,
        chapters = chapters,
        videoBottomDp = videoBottomDp,
        hdrFormat = hdrFormat,
        activeUri = activeUri,
        posterBitmap = posterBitmap,
        loadFilmstripThumbnail = loadFilmstripThumbnail,
        framePreviewAvailable = framePreviewAvailable,
        videoAspectRatio = videoAspectRatio,
        hwdecMode = hwdecMode,
        showDecoderBadge = showDecoderBadge,
        skipIntroRange = skipIntroRange,
        skipOutroRange = skipOutroRange,
        skipIntroCalibrated = skipProfile?.intro != null,
        skipOutroCalibrated = skipProfile?.outro != null,
        skipCalibrationAvailable = skipCalibrationAvailable,
        isScreenTransformed = zoomState.isTransformed,
        onResetScreenTransform = onResetScreenTransform,
        windowLayout = windowLayout,
    )
}

@Composable
private fun PlayerSheetMountHost(
    playerState: PlayerState,
    scrubState: PlayerScrubState,
    isPipLayout: Boolean,
    hideChrome: Boolean,
    isLandscape: Boolean,
    viewModel: PlayerViewModel,
    snapshot: PlaybackSnapshot,
    playlist: List<VideoMediaItem>,
    currentPlaylistIndex: Int,
    mediaTitle: String,
    activeUri: Uri?,
    telemetryState: PlayerTelemetryState,
    filePickers: PlayerFilePickers,
    onOpenSettings: () -> Unit,
    onOpenOnlineSubtitleSources: () -> Unit,
    onEnterPip: () -> Unit,
    onEnterBackgroundPlayback: () -> Unit,
    onCast: () -> Unit,
) {
    // Keep the sheet mounted until AnchoredSheetScaffold finishes sliding to Hidden so exit
    // springs and drag-dismiss settle cleanly without a second wrapper animation fighting them.
    val openSheetTab = playerState.activeSheetTab
    val isSheetVisible = openSheetTab != null && !isPipLayout && !hideChrome
    var mountedSheetTab by remember { mutableStateOf<PlayerSheetRoute?>(null) }
    var showFavoritePicker by remember { mutableStateOf(false) }
    var showCustomSleepTimerSheet by remember { mutableStateOf(false) }
    if (isSheetVisible) {
        mountedSheetTab = openSheetTab
    } else if (isPipLayout || hideChrome) {
        mountedSheetTab = null
        showFavoritePicker = false
        showCustomSleepTimerSheet = false
    }

    val handleEnterPip = remember(playerState, onEnterPip) {
        {
            playerState.activeSheetTab = null
            mountedSheetTab = null
            onEnterPip()
        }
    }
    val handleEnterBackgroundPlayback = remember(playerState, onEnterBackgroundPlayback) {
        {
            playerState.activeSheetTab = null
            mountedSheetTab = null
            onEnterBackgroundPlayback()
        }
    }
    val handleCast = remember(playerState, onCast) {
        {
            playerState.activeSheetTab = null
            mountedSheetTab = null
            onCast()
        }
    }
    val handleAddToCollection = remember(playerState, activeUri) {
        {
            if (activeUri != null) {
                playerState.activeSheetTab = null
                mountedSheetTab = null
                showFavoritePicker = true
            }
        }
    }
    val handleOpenCustomSleepTimer = remember(playerState) {
        {
            playerState.activeSheetTab = null
            mountedSheetTab = null
            showCustomSleepTimerSheet = true
        }
    }
    val handleOpenGalleryMode = remember(playerState, scrubState, viewModel, snapshot.durationMs, snapshot.isPlaying) {
        { mode: GalleryRangeMode ->
            val currentMs = viewModel.timePosMs.value.coerceAtLeast(0L)
            val duration = snapshot.durationMs
            if (duration > 0L) {
                scrubState.update((currentMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f))
            }
            scrubState.enterPreciseSeeking(currentMs, snapshot.isPlaying, mode)
            viewModel.pause()
            playerState.showControls = true
            playerState.activeSheetTab = null
            mountedSheetTab = null
        }
    }
    val handleHidden = remember(isSheetVisible) {
        {
            if (!isSheetVisible) {
                mountedSheetTab = null
            }
        }
    }

    mountedSheetTab?.let { tab ->
        PlayerSheetsHost(
            tab = tab,
            visible = isSheetVisible,
            isLandscape = isLandscape,
            viewModel = viewModel,
            playerState = playerState,
            snapshot = snapshot,
            playlist = playlist,
            currentPlaylistIndex = currentPlaylistIndex,
            mediaTitle = mediaTitle,
            activeUri = activeUri,
            telemetryState = telemetryState,
            onImportCustomShader = filePickers.onImportCustomShader,
            onAddExternalSubtitle = filePickers.onAddExternalSubtitle,
            onImportSubtitleFonts = filePickers.onImportSubtitleFonts,
            onGrantSubtitleFolder = filePickers.onGrantSubtitleFolder,
            onAddExternalAudio = filePickers.onAddExternalAudio,
            onOpenFullSettings = onOpenSettings,
            onOpenOnlineSubtitleSources = onOpenOnlineSubtitleSources,
            onEnterPip = handleEnterPip,
            onEnterBackgroundPlayback = handleEnterBackgroundPlayback,
            onCast = handleCast,
            onAddToCollection = handleAddToCollection,
            onOpenCustomSleepTimer = handleOpenCustomSleepTimer,
            onOpenGalleryMode = handleOpenGalleryMode,
            onHidden = handleHidden,
        )
    }

    if (showFavoritePicker && activeUri != null) {
        val uriString = activeUri.toString()
        val displayTitle = mediaTitle.ifBlank {
            activeUri.lastPathSegment.orEmpty().ifBlank { uriString }
        }
        val favoriteFolders by viewModel.favoriteFolders.collectAsStateWithLifecycle()
        val resources = LocalResources.current
        FavoriteTargetPickerSheet(
            folders = favoriteFolders.map { FavoriteFolderOption(it.id, it.title) },
            onPickFolder = { folderId ->
                showFavoritePicker = false
                viewModel.addToCollection(uriString, displayTitle, folderId) { folderTitle ->
                    val message = if (folderTitle.isNotBlank()) {
                        resources.getString(dev.gyro.core.designsystem.R.string.favorite_added_to_fmt, folderTitle)
                    } else {
                        resources.getString(dev.gyro.core.designsystem.R.string.favorite_added_snackbar)
                    }
                    playerState.showNotice(message)
                }
            },
            onCreateNewFolder = { folderName ->
                showFavoritePicker = false
                viewModel.addToNewCollection(uriString, displayTitle, folderName) { createdTitle ->
                    playerState.showNotice(
                        resources.getString(dev.gyro.core.designsystem.R.string.favorite_added_to_fmt, createdTitle),
                    )
                }
            },
            onDismiss = { showFavoritePicker = false },
        )
    }

    if (showCustomSleepTimerSheet) {
        val sleepTimerMode by viewModel.sleepTimerMode.collectAsStateWithLifecycle()
        val sleepTimerSec by viewModel.sleepTimerSecondsRemaining.collectAsStateWithLifecycle()
        SleepTimerCustomWheelSheet(
            initialMinutes = resolveCustomSleepTimerInitialMinutes(sleepTimerMode, sleepTimerSec),
            onDismiss = { showCustomSleepTimerSheet = false },
            onConfirm = { minutes ->
                showCustomSleepTimerSheet = false
                viewModel.session.setSleepTimer(minutes)
            },
        )
    }
}

@Composable
private fun BoxScope.PlayerSkipSegmentHost(
    playerState: PlayerState,
    scrubState: PlayerScrubState,
    viewModel: PlayerViewModel,
    skipPlan: SkipPlan,
    autoSkipEnabled: Boolean,
    isAbLoopActive: Boolean,
    pendingAutoSkipUndo: PlaybackSessionEvent.AutoSkipped?,
    onClearAutoSkipUndo: () -> Unit,
    isPipLayout: Boolean,
    hideChrome: Boolean,
    isLandscape: Boolean,
    landscapeHorizontalInset: Dp,
    durationMs: Long,
    activeUri: Uri?,
    playlist: List<VideoMediaItem>,
    currentPlaylistIndex: Int,
    timePosMsProvider: () -> Long,
) {
    val isScrubbingOrSeeking = scrubState.isActive || scrubState.isPreciseSeeking
    val isSheetVisible = playerState.activeSheetTab != null && !isPipLayout && !hideChrome
    var dismissedSkipKinds by remember(activeUri) { mutableStateOf(emptySet<SkipSegmentKind>()) }
    val suppressedAutoSkipKinds by viewModel.suppressedAutoSkipKinds.collectAsStateWithLifecycle()
    val activeSkip by remember(isPipLayout, hideChrome, isScrubbingOrSeeking, isAbLoopActive, skipPlan) {
        derivedStateOf {
            if (!isPipLayout && !hideChrome && !isScrubbingOrSeeking && !isAbLoopActive && durationMs > 0L) {
                SkipTimeline.activeAt(skipPlan, timePosMsProvider())
            } else {
                null
            }
        }
    }
    val upcomingSkip by remember(
        autoSkipEnabled,
        isPipLayout,
        hideChrome,
        isScrubbingOrSeeking,
        isAbLoopActive,
        skipPlan,
        suppressedAutoSkipKinds,
    ) {
        derivedStateOf {
            if (autoSkipEnabled && !isPipLayout && !hideChrome && !isScrubbingOrSeeking && !isAbLoopActive && durationMs > 0L) {
                SkipTimeline.upcomingBefore(skipPlan, timePosMsProvider())
                    ?.takeIf { it.kind !in suppressedAutoSkipKinds }
            } else {
                null
            }
        }
    }
    val activeSkipSegment = activeSkip?.let { active ->
        SkipSegment(
            kind = active.kind,
            startMs = active.range.startMs,
            endMs = active.range.endMs,
        )
    }
    val hasNextEpisode = playlist.size > 1 && currentPlaylistIndex in 0 until playlist.lastIndex
    // 画廊标定期间挂起自动跳过：否则刚标完片头，播放位置正好落在新区间里就会被立刻弹走。
    val isSkipCalibrationOpen = scrubState.isPreciseSeeking && !isPipLayout && !hideChrome
    DisposableEffect(viewModel, isSkipCalibrationOpen) {
        viewModel.session.skip.setCalibrationOpen(isSkipCalibrationOpen)
        onDispose {
            viewModel.session.skip.setCalibrationOpen(false)
        }
    }
    val showSkipPill = activeSkipSegment != null &&
        activeSkipSegment.kind !in dismissedSkipKinds &&
        !isAbLoopActive &&
        !isPipLayout && !hideChrome && !playerState.isLocked &&
        !isSheetVisible && !isSkipCalibrationOpen && !isScrubbingOrSeeking
    val showUpcomingPill = !showSkipPill &&
        upcomingSkip != null &&
        !isAbLoopActive &&
        !isPipLayout && !hideChrome && !playerState.isLocked &&
        !isSheetVisible && !isSkipCalibrationOpen && !isScrubbingOrSeeking
    val showUndoPill = !showSkipPill && !showUpcomingPill &&
        pendingAutoSkipUndo != null &&
        !isPipLayout && !hideChrome && !playerState.isLocked &&
        !isSheetVisible && !isSkipCalibrationOpen && !isScrubbingOrSeeking
    val pillPaddingStart = if (isLandscape) landscapeHorizontalInset + 16.dp else 16.dp
    val pillPaddingBottom = if (playerState.showControls) {
        if (isLandscape) 124.dp else 132.dp
    } else {
        28.dp
    }

    PlayerSkipSegmentPill(
        visible = showSkipPill,
        segment = activeSkipSegment,
        hasNextEpisode = hasNextEpisode,
        durationMs = durationMs,
        onSkip = { segment -> viewModel.session.skip.performSkip(segment.kind, segment.endMs) },
        onDismiss = { kind -> dismissedSkipKinds = dismissedSkipKinds + kind },
        modifier = Modifier
            .align(Alignment.BottomStart)
            .navigationBarsPadding()
            .padding(start = pillPaddingStart, bottom = pillPaddingBottom),
    )

    PlayerSkipUpcomingPill(
        visible = showUpcomingPill,
        upcoming = upcomingSkip,
        hasNextEpisode = hasNextEpisode,
        durationMs = durationMs,
        onSkipNow = { target -> viewModel.session.skip.performSkip(target.kind, target.range.endMs) },
        onCancel = { kind ->
            viewModel.session.skip.suppressAutoSkipForCurrentItem(kind)
            dismissedSkipKinds = dismissedSkipKinds + kind
        },
        modifier = Modifier
            .align(Alignment.BottomStart)
            .navigationBarsPadding()
            .padding(start = pillPaddingStart, bottom = pillPaddingBottom),
    )

    PlayerSkipUndoPill(
        visible = showUndoPill,
        kind = pendingAutoSkipUndo?.kind,
        onUndo = {
            pendingAutoSkipUndo?.let { undo ->
                viewModel.session.skip.undoAutoSkip(undo.kind, undo.fromPositionMs)
            }
            onClearAutoSkipUndo()
        },
        modifier = Modifier
            .align(Alignment.BottomStart)
            .navigationBarsPadding()
            .padding(start = pillPaddingStart, bottom = pillPaddingBottom),
    )
}
