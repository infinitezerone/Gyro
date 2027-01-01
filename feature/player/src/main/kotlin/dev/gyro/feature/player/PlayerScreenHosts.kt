package dev.gyro.feature.player

import android.graphics.Bitmap
import android.net.Uri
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect as ComposeRect
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.ui.component.media.FavoriteFolderOption
import dev.gyro.core.ui.component.media.FavoriteTargetPickerSheet
import dev.gyro.core.playback.model.PlaybackSessionEvent
import dev.gyro.core.model.ChapterInfo
import dev.gyro.core.model.DanmakuConfig
import dev.gyro.core.model.DanmakuDisplaySettings
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.SkipPlan
import dev.gyro.core.model.SkipProfile
import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipSegment
import dev.gyro.core.model.SkipSegmentKind
import dev.gyro.core.model.SkipTimeline
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.engine.model.EditionInfo
import dev.gyro.engine.model.PlaybackDiagnostics
import dev.gyro.engine.model.ResizeMode
import dev.gyro.engine.model.TrackInfo
import dev.gyro.engine.model.TrackType
import dev.gyro.engine.model.VideoDimensions
import dev.gyro.feature.player.component.DanmakuOverlay
import dev.gyro.feature.player.component.PlayerControlsOverlay
import dev.gyro.feature.player.component.PlayerHudOverlay
import dev.gyro.feature.player.component.PlayerOverlayActions
import dev.gyro.feature.player.component.PlayerSkipSegmentPill
import dev.gyro.feature.player.component.PlayerSkipUndoPill
import dev.gyro.feature.player.gesture.DoubleTapSide
import dev.gyro.feature.player.component.PlayerSkipUpcomingPill
import dev.gyro.feature.player.component.PlayerStatsOverlay
import dev.gyro.feature.player.component.sheet.PlayerSheetRoute
import dev.gyro.feature.player.component.sheet.panels.SleepTimerCustomWheelSheet
import dev.gyro.feature.player.component.sheet.panels.resolveCustomSleepTimerInitialMinutes
import dev.gyro.feature.player.gesture.GestureHudState
import dev.gyro.feature.player.gesture.PlayerZoomState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@Composable
internal fun PlayerDanmakuHost(
    viewModel: PlayerViewModel,
    activeUri: Uri?,
    danmakuEnabled: Boolean,
    danmakuConfig: DanmakuConfig,
    danmakuDisplay: DanmakuDisplaySettings,
    isPlaying: Boolean,
    playbackSpeed: Float,
    isPipLayout: Boolean,
    isCasting: Boolean,
) {
    LaunchedEffect(viewModel, activeUri, danmakuEnabled, danmakuConfig) {
        viewModel.syncDanmakuForMedia(
            uri = activeUri,
            enabled = danmakuEnabled,
            config = danmakuConfig,
        )
    }
    if (!danmakuEnabled || isPipLayout || isCasting) return
    val danmakuState by viewModel.danmakuState.collectAsStateWithLifecycle()
    if (danmakuState.items.isEmpty()) return
    val timeline by viewModel.timeline.collectAsStateWithLifecycle()

    DanmakuOverlay(
        danmakus = danmakuState.items,
        currentPositionMs = timeline.timePosMs,
        isEnabled = true,
        isPlaying = isPlaying,
        playbackSpeed = playbackSpeed,
        timeOffsetMs = danmakuState.timeOffsetMs,
        displaySettings = danmakuDisplay,
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
internal fun BoxScope.PlayerHudHost(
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
internal fun BoxScope.PlayerStatsHost(
    playerState: PlayerState,
    viewModel: PlayerViewModel,
    activeUri: Uri?,
    isLifecycleStarted: Boolean,
    isPipLayout: Boolean,
    hideChrome: Boolean,
    windowLayout: PlayerWindowLayout,
    diagnosticsFlow: StateFlow<PlaybackDiagnostics>,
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
    tracks: List<TrackInfo>,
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
internal fun BoxScope.PlayerControlsHost(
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
    danmakuEnabled: Boolean = false,
    abLoopASeconds: Double,
    abLoopBSeconds: Double,
    chapters: List<ChapterInfo>,
    videoBottomDp: Dp?,
    hdrFormat: String,
    activeUri: Uri?,
    posterBitmap: Bitmap?,
    framePreviewAvailable: Boolean,
    videoAspectRatio: Float,
    hwdecMode: HwdecMode,
    showDecoderBadge: Boolean,
    skipIntroRange: SkipRange?,
    skipOutroRange: SkipRange?,
    skipProfile: SkipProfile?,
    skipCalibrationAvailable: Boolean,
    windowLayout: PlayerWindowLayout,
    isCasting: Boolean = false,
    showPlaylistButton: Boolean = true,
    showNextButton: Boolean = false,
    editions: List<EditionInfo> = emptyList(),
) {
    val scope = rememberCoroutineScope()
    val showDanmakuButton = danmakuEnabled
    val resolvedMediaUri by viewModel.resolvedMediaUri.collectAsStateWithLifecycle()
    val peekFilmstripThumbnail: (Long) -> Bitmap? = remember(viewModel, resolvedMediaUri) {
        { timeMs: Long -> viewModel.peekFilmstripThumbnail(timeMs) }
    }
    val loadFilmstripThumbnail: suspend (Long) -> Bitmap? = remember(viewModel, resolvedMediaUri) {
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
    val doubleTapHud = playerState.gestureHud.current as? GestureHudState.DoubleTap
    val doubleTapPreviewMs = doubleTapHud
        ?.targetMs
        ?.takeIf { it >= 0L }
    val doubleTapDeltaSeconds = doubleTapHud?.let {
        if (it.side == DoubleTapSide.LEFT) -it.seconds else it.seconds
    }
    val doubleTapToken = doubleTapHud?.token ?: 0L
    val speedHud = playerState.gestureHud.current as? GestureHudState.Speed
    val fastForwardSpeed = speedHud?.speed
    var fastForwardBarDismissed by remember(fastForwardSpeed) { mutableStateOf(false) }
    var fastForwardPillDismissed by remember(fastForwardSpeed) { mutableStateOf(false) }
    var holdBarForReleaseShrink by remember { mutableStateOf(false) }
    val showFastForwardBar = (fastForwardSpeed != null && !fastForwardBarDismissed) || holdBarForReleaseShrink
    val showFastForwardPill = fastForwardSpeed != null && !fastForwardPillDismissed
    LaunchedEffect(fastForwardSpeed) {
        if (fastForwardSpeed != null) {
            holdBarForReleaseShrink = true
            delay(1600L)
            fastForwardPillDismissed = true
            delay(320L)
            holdBarForReleaseShrink = false
            fastForwardBarDismissed = true
        } else if (holdBarForReleaseShrink) {
            delay(280L)
            holdBarForReleaseShrink = false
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
        doubleTapPreviewMs = doubleTapPreviewMs,
        doubleTapDeltaSeconds = doubleTapDeltaSeconds,
        doubleTapToken = doubleTapToken,
        fastForwardSpeed = fastForwardSpeed.takeIf { showFastForwardPill },
        showFastForwardProgressBar = showFastForwardBar,
        isEnded = isEnded,
        subtitleEnabled = subtitleEnabled,
        showDanmakuButton = showDanmakuButton,
        danmakuEnabled = danmakuEnabled,
        abLoopASeconds = abLoopASeconds,
        abLoopBSeconds = abLoopBSeconds,
        chapters = chapters,
        videoBottomDp = videoBottomDp,
        hdrFormat = hdrFormat,
        activeUri = activeUri,
        posterBitmap = posterBitmap,
        peekFilmstripThumbnail = peekFilmstripThumbnail,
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
        isCasting = isCasting,
        showPlaylistButton = showPlaylistButton,
        showNextButton = showNextButton,
        editions = editions,
        windowLayout = windowLayout,
    )
}

@Composable
internal fun PlayerSheetMountHost(
    playerState: PlayerState,
    scrubState: PlayerScrubState,
    isPipLayout: Boolean,
    hideChrome: Boolean,
    isLandscape: Boolean,
    viewModel: PlayerViewModel,
    playbackUiState: PlayerPlaybackUiState,
    mediaTitle: String,
    activeUri: Uri?,
    filePickers: PlayerFilePickers,
    onOpenSettings: () -> Unit,
    onOpenOnlineSubtitleSources: () -> Unit,
    onOpenAiSubtitleSettings: () -> Unit = onOpenSettings,
    onEnterPip: () -> Unit,
    onEnterBackgroundPlayback: () -> Unit,
    onCast: () -> Unit,
    onScreenshot: () -> Unit = {},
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
    LaunchedEffect(showFavoritePicker, showCustomSleepTimerSheet, isPipLayout, hideChrome) {
        playerState.setExternalSheetOpen(
            "modal_pickers",
            (showFavoritePicker || showCustomSleepTimerSheet) && !isPipLayout && !hideChrome,
        )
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
    val handleScreenshot = remember(playerState, onScreenshot) {
        {
            playerState.activeSheetTab = null
            mountedSheetTab = null
            onScreenshot()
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
    val handleOpenGalleryMode = remember(playerState, scrubState, viewModel, playbackUiState.snapshot.durationMs, playbackUiState.snapshot.isPlaying) {
        { mode: GalleryRangeMode ->
            val currentMs = viewModel.currentTimePosMs().coerceAtLeast(0L)
            val duration = playbackUiState.snapshot.durationMs
            if (duration > 0L) {
                scrubState.update((currentMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f))
            }
            scrubState.enterPreciseSeeking(currentMs, playbackUiState.snapshot.isPlaying, mode)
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
            mediaTitle = mediaTitle,
            activeUri = activeUri,
            shaderState = playbackUiState.snapshot.shaderState,
            onImportCustomShader = filePickers.onImportCustomShader,
            onAddExternalSubtitle = filePickers.onAddExternalSubtitle,
            onExportEmbeddedSubtitle = filePickers.onExportEmbeddedSubtitle,
            onImportSubtitleFonts = filePickers.onImportSubtitleFonts,
            onGrantSubtitleFolder = filePickers.onGrantSubtitleFolder,
            onAddExternalAudio = filePickers.onAddExternalAudio,
            onPickDanmakuXml = filePickers.onPickDanmakuXml,
            onOpenFullSettings = onOpenSettings,
            onOpenOnlineSubtitleSources = onOpenOnlineSubtitleSources,
            onOpenAiSubtitleSettings = onOpenAiSubtitleSettings,
            onEnterPip = handleEnterPip,
            onEnterBackgroundPlayback = handleEnterBackgroundPlayback,
            onCast = handleCast,
            onScreenshot = handleScreenshot,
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
        val sleepTimer = viewModel.currentSleepTimerState()
        SleepTimerCustomWheelSheet(
            initialMinutes = resolveCustomSleepTimerInitialMinutes(
                sleepTimer.mode,
                sleepTimer.secondsRemaining,
            ),
            onDismiss = { showCustomSleepTimerSheet = false },
            onConfirm = { minutes ->
                showCustomSleepTimerSheet = false
                viewModel.setSleepTimer(minutes)
            },
        )
    }
}

@Composable
internal fun BoxScope.PlayerSkipSegmentHost(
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
    suppressedAutoSkipKinds: Set<SkipSegmentKind>,
    timePosMsProvider: () -> Long,
) {
    val isScrubbingOrSeeking = scrubState.isActive || scrubState.isPreciseSeeking
    val isSheetVisible = playerState.isAnySheetOpen && !isPipLayout && !hideChrome
    var dismissedSkipKinds by remember(activeUri) { mutableStateOf(emptySet<SkipSegmentKind>()) }
    val isOverlayBlocked = isPipLayout || hideChrome || isScrubbingOrSeeking || isAbLoopActive
    val canEvaluateSkip = !isOverlayBlocked && durationMs > 0L
    val activeSkip by remember(canEvaluateSkip, skipPlan) {
        derivedStateOf {
            if (canEvaluateSkip) {
                SkipTimeline.activeAt(skipPlan, timePosMsProvider())
            } else {
                null
            }
        }
    }
    val upcomingSkip by remember(
        autoSkipEnabled,
        canEvaluateSkip,
        skipPlan,
        suppressedAutoSkipKinds,
    ) {
        derivedStateOf {
            if (autoSkipEnabled && canEvaluateSkip) {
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
    // Suspend auto-skip while calibrating in the gallery: otherwise right after marking the intro, the playback position falls inside the new range and jumps instantly.
    val isSkipCalibrationOpen = scrubState.isPreciseSeeking && !isPipLayout && !hideChrome
    DisposableEffect(viewModel, isSkipCalibrationOpen) {
        viewModel.setSkipCalibrationOpen(isSkipCalibrationOpen)
        onDispose {
            viewModel.setSkipCalibrationOpen(false)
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
        onSkip = { segment -> viewModel.performSkip(segment.kind, segment.endMs) },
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
        onSkipNow = { target -> viewModel.performSkip(target.kind, target.range.endMs) },
        onCancel = { kind ->
            viewModel.suppressAutoSkipForCurrentItem(kind)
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
                viewModel.undoAutoSkip(undo.kind, undo.fromPositionMs)
            }
            onClearAutoSkipUndo()
        },
        modifier = Modifier
            .align(Alignment.BottomStart)
            .navigationBarsPadding()
            .padding(start = pillPaddingStart, bottom = pillPaddingBottom),
    )
}
