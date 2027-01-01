package dev.gyro.feature.player

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import android.util.Rational
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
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
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.compose.ui.Alignment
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import dev.gyro.core.designsystem.R as DesignR
import dev.gyro.core.designsystem.component.overlay.GyroBottomSheet
import dev.gyro.core.designsystem.component.settings.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.settings.GyroOptionItem
import dev.gyro.core.designsystem.component.platform.rememberLocalNetworkPermissionRunner
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroMotion
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.HlsResolvedVariant
import dev.gyro.core.playback.model.PlaybackSessionEvent
import dev.gyro.core.playback.model.PlaybackTriggerSource
import dev.gyro.core.playback.session.PlaylistRepeatMode
import dev.gyro.core.playback.session.SleepTimerMode
import dev.gyro.core.model.CastSessionState
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.SkipTimeline
import dev.gyro.core.model.UserSettings
import dev.gyro.engine.model.PlaybackState
import dev.gyro.engine.model.ResizeMode
import dev.gyro.engine.model.TrackType
import dev.gyro.engine.model.VideoDimensions
import dev.gyro.feature.player.surface.GyroSurfaceView
import dev.gyro.feature.player.component.AiLiveSubtitleOverlay
import dev.gyro.feature.player.component.AiSubtitleVisualStyle
import dev.gyro.feature.player.component.CastControlOverlay
import dev.gyro.feature.player.component.CastDevicePickerSheet
import dev.gyro.feature.player.component.PlayerBufferingIndicatorHost
import dev.gyro.feature.player.component.PlayerEmptyStateOverlay
import dev.gyro.feature.player.component.PlayerErrorOverlayHost
import dev.gyro.feature.player.component.PlayerErrorUiState
import dev.gyro.feature.player.component.PlayerNoticeStage
import dev.gyro.feature.player.component.PlayerPipLifecycleEffects
import dev.gyro.feature.player.component.PlayerSystemEffects
import dev.gyro.feature.player.component.PlayerTransientSnackbarHost
import dev.gyro.feature.player.component.PlayerVideoFeedLayer
import dev.gyro.feature.player.component.shouldOfferSoftwareRetry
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
    isRootDestination: Boolean = false,
    onBack: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenOnlineSubtitleSources: () -> Unit = onOpenSettings,
    onOpenAiSubtitleSettings: () -> Unit = onOpenSettings,
    onOpenDiagnostics: () -> Unit = onOpenSettings,
) {
    val context = LocalContext.current
    val componentActivity = remember(context) { context.findComponentActivity() }
    val activity: Activity? = componentActivity
    val configuration = LocalConfiguration.current
    val scope = rememberCoroutineScope()
    // 1. Session & Playback States
    val uiState by viewModel.playbackUiState.collectAsStateWithLifecycle()
    val activeUri = uiState.snapshot.currentUri ?: currentUri
    val scrubState = rememberPlayerScrubState(
        activeUriProvider = { activeUri },
        onSeek = viewModel::seekTo,
    )
    val playerState = rememberPlayerState(
        activity = activity,
        scrubState = scrubState,
    )
    var isExiting by remember { mutableStateOf(false) }

    // Back committed (predictive gesture accepted or HUD back press): disable auto-PiP
    // synchronously alongside system-bar and orientation release so leaving via Home during the
    // pop transition never pulls an already-exited player into PiP, and reset transient A-B loop & speed.
    val onBackCommitted = remember(viewModel, playerState, componentActivity, onBack) {
        {
            if (!isExiting) {
                isExiting = true
                disableAutoEnterPip(componentActivity)
                playerState.releaseSystemUi()
                playerState.scrubState.resetSeekThrottle()
                viewModel.resetTransientControlsOnExit()
            }
            onBack()
        }
    }
    BackHandler(enabled = isRootDestination) {
        onBackCommitted()
    }
    LaunchedEffect(isExitingDestination) {
        if (isExitingDestination) {
            isExiting = true
            disableAutoEnterPip(componentActivity)
            playerState.releaseSystemUi()
            playerState.scrubState.resetSeekThrottle()
            viewModel.resetTransientControlsOnExit()
        }
    }

    val playbackState = uiState.snapshot.playbackState
    val isPlaying = uiState.snapshot.isPlaying
    val durationMs = uiState.snapshot.durationMs

    // Sticky for the lifetime of this screen instance: a session teardown must never be able to
    // make an already-playing screen look like it was opened empty.
    var hasEverHadContent by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(playbackState, durationMs) {
        if (durationMs > 0L || playbackState != PlaybackState.IDLE) {
            hasEverHadContent = true
        }
    }
    val hwdecMode = uiState.snapshot.hwdecMode
    val speed = uiState.snapshot.speed
    val tracks = uiState.snapshot.tracks
    val resizeMode = uiState.snapshot.resizeMode
    val videoDimensions = uiState.snapshot.videoDimensions
    val videoAspect = uiState.snapshot.videoAspect
    val mediaTitle = uiState.snapshot.mediaTitle
    val chapters = uiState.snapshot.chapters
    val hdrFormat = uiState.snapshot.hdrFormat

    val liveSettings by viewModel.settings.collectAsStateWithLifecycle()
    val aiSubtitleState by viewModel.aiSubtitleState.collectAsStateWithLifecycle()
    val failureReason = uiState.failureReason
    val renderBackendNotice = uiState.renderBackendNotice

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
    val hlsDownloadPicker by viewModel.hlsDownloadPicker.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel, playerState, resources) {
        viewModel.downloadEvents.collect { event ->
            val message = when (event) {
                PlayerDownloadEvent.Queued -> resources.getString(DesignR.string.download_queued_message)
                PlayerDownloadEvent.LiveUnsupported ->
                    resources.getString(DesignR.string.download_hls_live_unsupported)
                is PlayerDownloadEvent.UnsupportedEncryption ->
                    resources.getString(DesignR.string.download_hls_drm_unsupported_fmt, event.method)
                PlayerDownloadEvent.ProbeFailed -> resources.getString(DesignR.string.download_hls_probe_failed)
                PlayerDownloadEvent.Failed -> resources.getString(DesignR.string.download_enqueue_failed_message)
            }
            playerState.showNotice(message)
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

    // Network sources cannot produce filmstrip frames unless resolved to a local offline download,
    // so key availability on resolvedMediaUri and degrade to a time ruler otherwise.
    val resolvedMediaUri by viewModel.resolvedMediaUri.collectAsStateWithLifecycle()
    val framePreviewAvailable = remember(viewModel, activeUri, resolvedMediaUri) {
        viewModel.canPreviewFrames(activeUri)
    }

    val playlist = uiState.playlist.items
    val currentPlaylistIndex = uiState.playlist.currentIndex
    LaunchedEffect(activeUri) {
        pendingAutoSkipUndo = null
        playerState.scrubState.resetSeekThrottle()
        playerState.scrubState.clearPendingSeek()
    }
    val manualOrientationOverride by viewModel.manualOrientationOverride.collectAsStateWithLifecycle()
    val skipProfile = uiState.skipProfile
    // Intro/outro calibration is saved per series; when the containing folder cannot be identified, the gallery does not offer these two tools.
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
    val playlistRepeatMode = uiState.playlist.repeatMode
    // In playlist loop the last episode also has a 'next' (wraps to the first); otherwise the button would vanish once loop is enabled.
    val hasNext = uiState.playlist.hasNext ||
        (playlistRepeatMode == PlaylistRepeatMode.LOOP_ALL && playlist.size > 1)

    val currentPosterBitmap by produceState<android.graphics.Bitmap?>(
        initialValue = null,
        key1 = activeUri,
        key2 = resolvedMediaUri,
    ) {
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
    val withLocalNetworkPermission = rememberLocalNetworkPermissionRunner()
    val localNetworkPermissionMessage = resources.getString(
        dev.gyro.core.designsystem.R.string.remote_local_network_permission_required,
    )
    val withCastLocalNetworkPermission = remember(
        withLocalNetworkPermission,
        localNetworkPermissionMessage,
        playerState,
    ) {
        localNetworkPermissionGate(withLocalNetworkPermission) {
            playerState.showNotice(localNetworkPermissionMessage)
        }
    }
    val castSessionState = uiState.castSessionState
    val castDevices = uiState.castDevices
    val isCastScanning = uiState.isCastScanning
    var showCastSheet by remember { mutableStateOf(false) }
    var castSheetMounted by remember { mutableStateOf(false) }
    LaunchedEffect(showCastSheet) {
        if (showCastSheet) castSheetMounted = true
    }
    LaunchedEffect(showCastSheet, hlsDownloadPicker, isPipLayout, hideChrome) {
        playerState.setExternalSheetOpen(
            "cast_or_hls",
            (showCastSheet || hlsDownloadPicker != null) && !isPipLayout && !hideChrome,
        )
    }
    val isCasting = castSessionState !is CastSessionState.Disconnected

    LaunchedEffect(isPipLayout) {
        if (isPipLayout) {
            showCastSheet = false
        }
    }
    LaunchedEffect(scrubState.isActive, scrubState.isPreciseSeeking, activeUri) {
        if (activeUri != null) {
            viewModel.setScrubbing(scrubState.isActive || scrubState.isPreciseSeeking)
        }
    }
    val pendingSeekFraction = scrubState.pendingSeekFraction
    val needsLiveTimeline =
        (!isPipLayout && !hideChrome && (
            playerState.showControls || playerState.statsOverlayEnabled ||
                skipPlan.intro != null || skipPlan.outro != null ||
                playerState.gestureHud.current is dev.gyro.feature.player.gesture.GestureHudState.Speed
            )) || pendingSeekFraction != null || scrubState.isActive || scrubState.isPreciseSeeking
    // Subscribe directly to hot session clocks so Frame 0 on show never flashes a stale WhileSubscribed value.
    val liveTimePos = if (needsLiveTimeline) viewModel.timePosMs.collectAsStateWithLifecycle() else null
    val liveBufferedPos = if (needsLiveTimeline) viewModel.bufferedPosMs.collectAsStateWithLifecycle() else null
    val readTimePosMs: () -> Long = { liveTimePos?.value ?: viewModel.currentTimePosMs() }
    val readBufferedPosMs: () -> Long = { liveBufferedPos?.value ?: viewModel.bufferedPosMs.value }
    LaunchedEffect(pendingSeekFraction, durationMs) {
        if (pendingSeekFraction == null) return@LaunchedEffect
        if (durationMs > 0L) {
            val expectedMs = (pendingSeekFraction * durationMs).toLong()
            withTimeoutOrNull(350L) {
                viewModel.timePosMs
                    .first { kotlin.math.abs(it - expectedMs) <= 250L }
            }
        } else {
            delay(350L)
        }
        scrubState.clearPendingSeek()
    }
    DisposableEffect(showCastSheet, isPipLayout, hideChrome) {
        if (showCastSheet && !isPipLayout && !hideChrome) {
            viewModel.startCastDiscovery()
        }
        onDispose {
            viewModel.stopCastDiscovery()
        }
    }

    val openSystemCastSettings: () -> Unit = {
        val started = runCatching {
            context.startActivity(Intent(Settings.ACTION_CAST_SETTINGS))
        }.isSuccess
        if (!started) {
            playerState.showNotice(
                resources.getString(dev.gyro.core.designsystem.R.string.cast_unavailable_notice),
            )
        }
    }
    val handleCast: () -> Unit = {
        withCastLocalNetworkPermission { showCastSheet = true }
    }
    val refreshCastDiscovery: () -> Unit = {
        withCastLocalNetworkPermission(viewModel::startCastDiscovery)
    }
    val overlayActions = rememberPlayerScreenActions(
        viewModel = viewModel,
        playerState = playerState,
        screenshotController = screenshotController,
        activity = componentActivity,
        configuration = configuration,
        onBack = onBackCommitted,
        durationMsProvider = { durationMs },
        timePosMsProvider = readTimePosMs,
        surfaceViewProvider = { surfaceViewRef },
        mediaTitleProvider = { uiState.snapshot.mediaTitle },
        subtitleEnabled = subtitleEnabled,
        lastSubTrackId = lastSubTrackId,
        activeUri = activeUri?.toString().orEmpty(),
        orientationPolicy = liveSettings.playbackOrientationMode,
        hasSubtitleTracks = hasSubtitleTracks,
        danmakuEnabled = liveSettings.danmakuEnabled,
        onEnterPiP = { pipState.enterPip() },
        onCast = handleCast,
    )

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
    val playbackReadyForGestures = uiState.snapshot.playbackState != PlaybackState.ERROR &&
        !uiState.snapshot.session.isSwitching &&
        uiState.snapshot.firstFrameRendered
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
        currentPosMsProvider = readTimePosMs,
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
        isHdr = uiState.snapshot.isHdr,
        orientationPolicy = liveSettings.playbackOrientationMode,
        activeUri = activeUri?.toString().orEmpty(),
        manualOrientationOverride = manualOrientationOverride,
        videoWidth = videoDimensions.width,
        videoHeight = videoDimensions.height,
        videoFrameRate = uiState.snapshot.videoFrameRate,
        geometryReady = uiState.snapshot.geometryReady,
        scrubState = scrubState,
        onResetAudioGain = { viewModel.resetSoftwareGain() },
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
            playbackUiState = uiState,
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
            ambientMode = liveSettings.ambientMode,
            freezeViewportFullscreen = freezeViewportFullscreen,
            onSurfaceViewAvailable = { surfaceViewRef = it },
        )

        if (!isPipLayout) {
            val aiOverlay = liveSettings.aiSubtitle.overlay
            val aiVisualStyle = if (aiOverlay.followSubtitleStyle) {
                AiSubtitleVisualStyle(
                    scale = liveSettings.subtitleScale,
                    textColorHex = liveSettings.subtitleColor,
                    backColorHex = liveSettings.subtitleBackColor,
                    borderSize = liveSettings.subtitleBorderSize,
                    positionPercent = liveSettings.subtitlePositionPercent,
                    useDefaultBackdrop = true,
                )
            } else {
                AiSubtitleVisualStyle(
                    scale = aiOverlay.scale,
                    textColorHex = aiOverlay.textColor,
                    backColorHex = aiOverlay.backColor,
                    borderSize = aiOverlay.borderSize,
                    positionPercent = liveSettings.subtitlePositionPercent,
                    useDefaultBackdrop = false,
                )
            }
            AiLiveSubtitleOverlay(
                state = aiSubtitleState,
                showBilingual = liveSettings.aiSubtitle.showBilingual,
                translationEnabled = liveSettings.aiSubtitle.effectiveTranslationTarget() != null,
                showControls = playerState.showControls,
                isLandscape = isLandscape,
                visualStyle = aiVisualStyle,
                visible = aiOverlay.visible,
                nativeSubtitleVisible = subtitleEnabled,
                avoidNativeSubtitle = aiOverlay.avoidNativeSubtitle,
                freeDrag = aiOverlay.freeDrag,
                anchorFraction = aiOverlay.anchorFraction,
                portraitVideoBottomDp = videoBottomDp,
                onAnchorFractionChanged = viewModel::setAiSubtitleAnchorFraction,
                modifier = Modifier.matchParentSize(),
            )
        }

        // 1a. Danmaku render layer (above the video canvas, below controls and the error overlay)
        PlayerDanmakuHost(
            viewModel = viewModel,
            activeUri = activeUri,
            danmakuEnabled = liveSettings.danmakuEnabled,
            danmakuConfig = liveSettings.danmakuConfig,
            danmakuDisplay = liveSettings.danmakuDisplay,
            isPlaying = isPlaying,
            playbackSpeed = speed,
            isPipLayout = isPipLayout,
            isCasting = isCasting,
        )

        // 1b. Error overlay: backend failure and playback error are mutually exclusive, at most one card; no error card flicker during auto-retry
        PlayerErrorOverlayHost(
            state = PlayerErrorUiState(
                backendNotice = renderBackendNotice,
                playbackError =
                    if (uiState.snapshot.playbackState == PlaybackState.ERROR && !uiState.isRetrying) {
                        uiState.snapshot.error
                    } else {
                        null
                    },
                failureReason = if (uiState.isRetrying) null else failureReason,
                isPipLayout = isPipLayout,
            ),
            onSwitchToGpu = { viewModel.switchRenderBackendToGpu() },
            onRetry = { activeUri?.let { openUri(it) } },
            onRetryWithSoftware = if (
                shouldOfferSoftwareRetry(
                    hasActiveUri = activeUri != null,
                    failureReason = failureReason,
                    hwdecCurrent = uiState.snapshot.hwdecCurrent,
                    hwdecRequested = uiState.snapshot.hwdecRequested,
                    defaultHwdecMode = liveSettings.defaultHwdecMode,
                ) && activeUri != null
            ) {
                {
                    viewModel.setHwdec(HwdecMode.SOFTWARE)
                    openUri(activeUri)
                }
            } else {
                null
            },
            onSkipNext = if (hasNext) ({ viewModel.playNext() }) else null,
            onOpenDiagnostics = onOpenDiagnostics,
            modifier = Modifier.padding(24.dp),
        )

        // 1c. Buffering spinner (local sources delay 1s to prevent flicker; network sources and retrying show immediately)
        PlayerBufferingIndicatorHost(
            playbackState = playbackState,
            isRetrying = uiState.isRetrying,
            activeUri = activeUri,
            diagnosticsFlow = viewModel.diagnostics,
            visible = !isPipLayout && !isCasting,
            modifier = Modifier.align(Alignment.Center),
        )

        // 1d. Empty-state overlay
        PlayerEmptyStateOverlay(
            visible = uiState.isHydrated &&
                !hasEverHadContent &&
                playbackState == PlaybackState.IDLE &&
                durationMs == 0L &&
                !isPipLayout &&
                !isCasting,
            onOpenFile = filePickers.onOpenVideoFile,
            modifier = Modifier.padding(24.dp),
        )

        // 1e. DLNA cast remote control overlay
        if (isCasting && !isPipLayout && !hideChrome) {
            CastControlOverlay(
                sessionState = castSessionState,
                onTogglePlayPause = viewModel::togglePlayPause,
                onSeekRelative = viewModel::seekRelative,
                onSetVolume = viewModel::setCastVolume,
                onToggleMute = viewModel::toggleCastMute,
                onSwitchDevice = handleCast,
                onRetry = { device -> viewModel.castToDevice(device) },
                onDisconnectResumeLocal = { viewModel.disconnectCast(resumeLocal = true) },
                onDisconnect = { viewModel.disconnectCast(resumeLocal = false) },
            )
        }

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
        val shaderLabel = uiState.snapshot.shaderState.summaryLabel.orEmpty()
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
            videoFrameRate = uiState.snapshot.videoFrameRate,
            hwdecMode = hwdecMode,
            hwdecCurrent = uiState.snapshot.hwdecCurrent,
            telemetryState = telemetryState,
            hdrLabel = if (uiState.snapshot.isHdr) hdrFormat else null,
            mediaTitle = mediaTitle,
            speed = speed,
            deband = uiState.snapshot.deband,
            shaderLabel = shaderLabel,
            audioPassthrough = uiState.snapshot.passthroughStatus.spdifOptionValue.isNotEmpty(),
            tracks = tracks,
            secondarySubId = uiState.snapshot.secondarySubId,
            timePosMs = readTimePosMs,
            bufferedPosMs = readBufferedPosMs,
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
                timePosMs = readTimePosMs,
                durationMs = { durationMs },
                bufferedPosMs = { if (isCasting) 0L else readBufferedPosMs() },
                resizeMode = resizeMode,
                speed = speed,
                scrubState = scrubState,
                overlayActions = overlayActions,
                subtitleEnabled = subtitleEnabled,
                danmakuEnabled = liveSettings.danmakuEnabled,
                abLoopASeconds = uiState.snapshot.abLoopASeconds,
                abLoopBSeconds = uiState.snapshot.abLoopBSeconds,
                chapters = chapters,
                videoBottomDp = videoBottomDp,
                hdrFormat = hdrFormat,
                activeUri = activeUri,
                posterBitmap = currentPosterBitmap,
                framePreviewAvailable = framePreviewAvailable,
                videoAspectRatio = if (videoDimensions.height > 0) videoDimensions.width.toFloat() / videoDimensions.height.toFloat() else 16f / 9f,
                hwdecMode = hwdecMode,
                showDecoderBadge = uiState.snapshot.session is dev.gyro.engine.model.SessionPhase.Loaded &&
                    uiState.snapshot.hwdecCurrent.isNotBlank(),
                skipIntroRange = skipPlan.intro?.range,
                skipOutroRange = skipPlan.outro?.range,
                skipProfile = skipProfile,
                skipCalibrationAvailable = skipCalibrationAvailable,
                windowLayout = windowLayout,
                isCasting = isCasting,
                showPlaylistButton = playlist.size > 1,
                showNextButton = hasNext,
                editions = uiState.snapshot.editions,
            )
        }

        var reopenOnlineSearchOnResume by rememberSaveable { mutableStateOf(false) }
        androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
            if (reopenOnlineSearchOnResume) {
                reopenOnlineSearchOnResume = false
                playerState.activeSheetTab = dev.gyro.feature.player.component.sheet.PlayerSheetRoute.ONLINE_SUBTITLES
                val currentQuery = viewModel.onlineSubtitleState.value.query
                if (currentQuery.isNotBlank()) {
                    viewModel.searchOnlineSubtitles(currentQuery)
                }
            }
            onPauseOrDispose {}
        }

        // 7. Modal Tabbed Settings & Playlist Bottom Sheet
        PlayerSheetMountHost(
            playerState = playerState,
            scrubState = scrubState,
            isPipLayout = isPipLayout,
            hideChrome = hideChrome,
            isLandscape = isLandscape,
            viewModel = viewModel,
            playbackUiState = uiState,
            mediaTitle = mediaTitle,
            activeUri = activeUri,
            filePickers = filePickers,
            onOpenSettings = onOpenSettings,
            onOpenOnlineSubtitleSources = {
                reopenOnlineSearchOnResume = true
                onOpenOnlineSubtitleSources()
            },
            onOpenAiSubtitleSettings = onOpenAiSubtitleSettings,
            onEnterPip = { pipState.enterPip() },
            onEnterBackgroundPlayback = {
                viewModel.requestBackgroundPlayback()
                disableAutoEnterPip(componentActivity)
                componentActivity?.moveTaskToBack(true)
            },
            onCast = handleCast,
            onScreenshot = overlayActions.onScreenshot,
        )

        // 7b. Skip Intro / Outro floating capsule & auto-skip undo pill
        PlayerSkipSegmentHost(
            playerState = playerState,
            scrubState = scrubState,
            viewModel = viewModel,
            skipPlan = skipPlan,
            autoSkipEnabled = true,
            isAbLoopActive = uiState.snapshot.abLoopASeconds >= 0.0 && uiState.snapshot.abLoopBSeconds > uiState.snapshot.abLoopASeconds,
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
            suppressedAutoSkipKinds = uiState.suppressedAutoSkipKinds,
            timePosMsProvider = readTimePosMs,
        )

        // 7c. Transient hint layer
        PlayerNoticeStage(
            message = playerState.noticeMessage,
            showControls = playerState.showControls,
            sheetOpen = playerState.activeSheetTab != null || showCastSheet || hlsDownloadPicker != null,
            isPipLayout = isPipLayout,
            hideChrome = hideChrome,
            isLandscape = isLandscape,
            landscapeHorizontalInset = windowLayout.landscapeHorizontalInset,
        )

        // 8. Instant camera shutter white flash feedback
        PlayerShutterFlashOverlay(controller = screenshotController)

        // 9. Transient missing-glyph subtitle hint
        PlayerTransientSnackbarHost(
            missingFonts = uiState.snapshot.missingSubtitleFonts,
            isPipLayout = isPipLayout,
            hideChrome = hideChrome,
            onImportFonts = filePickers.onImportSubtitleFonts,
        )

        // 10. DLNA cast device picker sheet
        if (castSheetMounted && !isPipLayout && !hideChrome) {
            CastDevicePickerSheet(
                devices = castDevices,
                isScanning = isCastScanning,
                sessionState = castSessionState,
                isLandscape = isLandscape,
                visible = showCastSheet,
                onSelectDevice = { device ->
                    if (activeUri == null) {
                        playerState.showNotice(
                            resources.getString(dev.gyro.core.designsystem.R.string.cast_no_media_notice),
                        )
                    } else {
                        viewModel.castToDevice(device)
                    }
                },
                onRefresh = refreshCastDiscovery,
                onDisconnect = { viewModel.disconnectCast(resumeLocal = false) },
                onOpenSystemCastSettings = openSystemCastSettings,
                onDismiss = { showCastSheet = false },
                onBindSheetMetricsProvider = playerState::bindSheetMetrics,
                onUnbindSheetMetricsProvider = playerState::unbindSheetMetrics,
                onSheetMotionActiveChanged = { playerState.setSheetMotionActive("cast", it) },
                onHidden = { castSheetMounted = false },
            )
        }

        // 11. HLS VOD offline download quality picker sheet
        if (!isPipLayout && !hideChrome) {
            when (val picker = hlsDownloadPicker) {
                is PlayerHlsDownloadPicker.Probing -> {
                    GyroBottomSheet(
                        title = stringResource(DesignR.string.download_hls_quality_title),
                        subtitle = picker.item.displayName,
                        onDismissRequest = viewModel::dismissHlsDownloadPicker,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(
                                color = GyroColors.Primary,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(28.dp),
                            )
                            Text(
                                text = stringResource(DesignR.string.download_hls_probing),
                                style = GyroTypography.Subtitle,
                                color = GyroColors.TextSecondary,
                            )
                        }
                    }
                }
                is PlayerHlsDownloadPicker.Ready -> {
                    val collapsed = remember(picker.variants) { collapsePlayerHlsVariants(picker.variants) }
                    val hasExtra = collapsed.size < picker.variants.size
                    var showAll by remember(picker.item.uriString) { mutableStateOf(false) }
                    val visibleVariants = if (showAll || !hasExtra) picker.variants else collapsed
                    val options = buildList {
                        visibleVariants.forEach { resolved ->
                            add(
                                GyroOptionItem(
                                    title = formatPlayerHlsTitle(resolved, resources),
                                    subtitle = formatPlayerHlsSubtitle(resolved, context, resources),
                                ),
                            )
                        }
                        if (hasExtra) {
                            add(
                                GyroOptionItem(
                                    title = if (showAll) {
                                        resources.getString(DesignR.string.download_hls_hide_extra_bitrates)
                                    } else {
                                        resources.getString(
                                            DesignR.string.download_hls_show_all_bitrates_fmt,
                                            picker.variants.size,
                                        )
                                    },
                                ),
                            )
                        }
                    }
                    GyroOptionBottomSheet(
                        title = stringResource(DesignR.string.download_hls_quality_title),
                        options = options,
                        dismissOnSelect = false,
                        onSelect = { index ->
                            if (hasExtra && index == visibleVariants.size) {
                                showAll = !showAll
                            } else {
                                visibleVariants.getOrNull(index)?.let(viewModel::selectHlsDownloadVariant)
                            }
                        },
                        onDismiss = viewModel::dismissHlsDownloadPicker,
                    )
                }
                null -> Unit
            }
        }
    }
}
}

private fun collapsePlayerHlsVariants(variants: List<HlsResolvedVariant>): List<HlsResolvedVariant> {
    val seen = mutableSetOf<Triple<String, Int?, String?>>()
    return buildList {
        for (item in variants) {
            val res = item.variant.resolutionLabel
            if (res == null) {
                add(item)
                continue
            }
            val fps = item.variant.frameRate?.takeIf { it > 0.0 }?.let { kotlin.math.round(it).toInt() }
            if (seen.add(Triple(res, fps, item.variant.videoCodecLabel))) {
                add(item)
            }
        }
    }
}

private fun formatPlayerHlsTitle(
    resolved: HlsResolvedVariant,
    resources: android.content.res.Resources,
): String {
    resolved.variant.resolutionLabel?.let { return it }
    return formatPlayerHlsBitrate(resolved.variant.effectiveBandwidth, resources) ?: "HLS"
}

private fun formatPlayerHlsSubtitle(
    resolved: HlsResolvedVariant,
    context: android.content.Context,
    resources: android.content.res.Resources,
): String? {
    val parts = buildList {
        resolved.estimatedBytes?.takeIf { it > 0L }?.let { bytes ->
            add(resources.getString(DesignR.string.download_hls_approx_size_fmt, Formatter.formatShortFileSize(context, bytes)))
        }
        formatPlayerHlsBitrate(resolved.variant.effectiveBandwidth, resources)?.let(::add)
        resolved.variant.videoCodecLabel?.let(::add)
        resolved.variant.frameRate?.takeIf { it > 0.0 }?.let { fps ->
            val label = if (fps % 1.0 == 0.0) fps.toInt().toString() else String.format(java.util.Locale.US, "%.1f", fps)
            add(resources.getString(DesignR.string.download_hls_fps_fmt, label))
        }
        resolved.audioLabel?.takeIf { it.isNotBlank() }?.let(::add)
    }
    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

private fun formatPlayerHlsBitrate(
    bitsPerSec: Long,
    resources: android.content.res.Resources,
): String? {
    if (bitsPerSec <= 0L) return null
    return if (bitsPerSec >= 1_000_000L) {
        resources.getString(DesignR.string.download_hls_bitrate_mbps_fmt, bitsPerSec / 1_000_000.0)
    } else {
        resources.getString(DesignR.string.download_hls_bitrate_kbps_fmt, (bitsPerSec / 1_000L).toInt())
    }
}
