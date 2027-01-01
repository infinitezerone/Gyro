package dev.gyro.feature.player.component

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.provider.Settings
import android.view.Display
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.gyro.core.model.PlaybackOrientation
import dev.gyro.feature.player.ManualOrientationOverride
import dev.gyro.feature.player.PlayerScrubState
import dev.gyro.feature.player.PlayerState
import kotlin.math.abs
import kotlinx.coroutines.delay

/**
 * Handles window, display, and OS-level side effects for [dev.gyro.feature.player.PlayerScreen]:
 * - Authoritative Window Color Mode switching (HDR / Display P3 Wide Color Gamut / sRGB restore)
 * - Screen-on flag maintenance during playback
 * - Immersive sticky system bars lifecycle
 * - Controls auto-hide timer
 * - Software audio gain cleanup on exit
 */
@Composable
internal fun PlayerSystemEffects(
    activity: Activity?,
    componentActivity: ComponentActivity?,
    playerState: PlayerState,
    isPlaying: Boolean,
    isPipLayout: Boolean,
    isLandscape: Boolean,
    isLargeScreen: Boolean = false,
    isHdr: Boolean,
    orientationPolicy: PlaybackOrientation = PlaybackOrientation.BY_VIDEO,
    activeUri: String = "",
    manualOrientationOverride: ManualOrientationOverride? = null,
    videoWidth: Int = 0,
    videoHeight: Int = 0,
    videoFrameRate: Float = 0f,
    geometryReady: Boolean = false,
    scrubState: PlayerScrubState,
    onResetAudioGain: () -> Unit,
    onHdrHeadroomChanged: (Float) -> Unit = {},
) {
    // 1. Authoritative window color space management (restores original colorMode on committed back or exit)
    DisposableEffect(componentActivity) {
        onDispose {
            onHdrHeadroomChanged(0f)
            playerState.restoreWindowColorMode()
        }
    }

    var wasHdr by remember { mutableStateOf(false) }
    var enterTransitionSettled by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(320L)
        enterTransitionSettled = true
    }

    val colorEffectGate = isHdr || wasHdr || enterTransitionSettled
    LaunchedEffect(componentActivity, isHdr, colorEffectGate) {
        if (!colorEffectGate) return@LaunchedEffect
        val act = componentActivity ?: return@LaunchedEffect
        @Suppress("DEPRECATION")
        val display: Display? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            act.display
        } else {
            act.windowManager.defaultDisplay
        }
        val supportsHdr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.isHdr == true
        } else {
            @Suppress("DEPRECATION")
            display?.hdrCapabilities?.supportedHdrTypes?.isNotEmpty() == true
        }
        val supportsWideGamut = display?.isWideColorGamut == true
        val targetColorMode = when {
            isHdr && supportsHdr -> ActivityInfo.COLOR_MODE_HDR
            supportsWideGamut -> ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
            else -> ActivityInfo.COLOR_MODE_DEFAULT
        }
        val headroomEasing = CubicBezierEasing(0.35f, 0.0f, 0.2f, 1.0f)

        @Suppress("DEPRECATION")
        val panelPeakNits = display?.hdrCapabilities?.desiredMaxLuminance ?: 0f
        val isRatioAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM &&
            display != null &&
            display.isHdrSdrRatioAvailable
        val currentRatio = if (isRatioAvailable) display.hdrSdrRatio else 0f

        if (isHdr && supportsHdr) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                // Ramp headroom solely on the video SurfaceView's SurfaceControl so initial frames
                // match SDR brightness and rise gently WITHOUT spamming Window relayoutWindow IPCs.
                onHdrHeadroomChanged(1.0f)
                playerState.applyWindowColorMode(targetColorMode)
                wasHdr = true
                val targetRatio = resolveTargetHdrHeadroom(
                    isHdrSdrRatioAvailable = isRatioAvailable,
                    currentHdrSdrRatio = currentRatio,
                    panelPeakNits = panelPeakNits,
                )
                var lastApplied = 1.0f
                animate(
                    initialValue = 1.0f,
                    targetValue = targetRatio,
                    animationSpec = tween(durationMillis = 850, easing = headroomEasing),
                ) { value, _ ->
                    if (abs(value - lastApplied) >= 0.01f || value == targetRatio) {
                        lastApplied = value
                        onHdrHeadroomChanged(value)
                    }
                }
                onHdrHeadroomChanged(0f)
            } else {
                playerState.applyWindowColorMode(targetColorMode)
                wasHdr = true
            }
        } else {
            if (wasHdr && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                val startRatio = resolveTargetHdrHeadroom(
                    isHdrSdrRatioAvailable = isRatioAvailable,
                    currentHdrSdrRatio = currentRatio,
                    panelPeakNits = panelPeakNits,
                )
                var lastApplied = startRatio
                animate(
                    initialValue = startRatio,
                    targetValue = 1.0f,
                    animationSpec = tween(durationMillis = 450, easing = headroomEasing),
                ) { value, _ ->
                    if (abs(value - lastApplied) >= 0.01f || value == 1.0f) {
                        lastApplied = value
                        onHdrHeadroomChanged(value)
                    }
                }
            }
            playerState.applyWindowColorMode(targetColorMode)
            onHdrHeadroomChanged(0f)
            wasHdr = false
        }
    }

    // 3. Keep screen on while playing; release flag on pause or disposal
    DisposableEffect(activity, isPlaying) {
        val window = activity?.window
        if (isPlaying) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // 4. Sticky immersive system bars (Transient Swipe) — stay hidden in both orientations, never toggle with controls
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(isPipLayout, isLandscape, enterTransitionSettled) {
        if (enterTransitionSettled || isPipLayout) {
            playerState.applySystemBars(isPipLayout = isPipLayout)
        }
    }
    DisposableEffect(lifecycleOwner, isPipLayout) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                playerState.applySystemBars(isPipLayout = isPipLayout)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            playerState.restoreSystemBars()
        }
    }

    // 5. Controls auto-hide timer (3.5s of inactivity while playing)
    LaunchedEffect(
        playerState.showControls,
        isPlaying,
        scrubState.isActive,
        scrubState.isPreciseSeeking,
        playerState.isLocked,
        isPipLayout,
        playerState.activeSheetTab,
        playerState.isTopBarMenuOpen,
        playerState.lastInteractionTrigger
    ) {
        if (playerState.canAutoHide(
                isScrubbing = scrubState.isActive,
                isPipLayout = isPipLayout,
                isPreciseSeeking = scrubState.isPreciseSeeking
            )
        ) {
            playerState.autoHideAfter()
        }
    }

    // 6. Clean up software gain on exit
    DisposableEffect(Unit) {
        onDispose {
            onResetAudioGain()
        }
    }

    // 7. Apply playback orientation policy automatically (unless manually overridden, large screen, or in PiP)
    LaunchedEffect(
        activity,
        orientationPolicy,
        videoWidth,
        videoHeight,
        geometryReady,
        isPipLayout,
        isLargeScreen,
        playerState.isLocked,
        activeUri,
        manualOrientationOverride,
    ) {
        val act = activity ?: return@LaunchedEffect
        if (isPipLayout || act.isChangingConfigurations) {
            return@LaunchedEffect
        }
        if (isLargeScreen) {
            if (act.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
            return@LaunchedEffect
        }
        val targetOrientation = resolveEffectiveRequestedOrientation(
            policy = orientationPolicy,
            activeUri = activeUri,
            manualOverride = manualOrientationOverride,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            geometryReady = geometryReady,
            isLocked = playerState.isLocked,
            autoRotateEnabled = isAutoRotateEnabled(act),
            entryOrientation = playerState.orientationOnEntry,
        ) ?: return@LaunchedEffect
        if (act.requestedOrientation != targetOrientation) {
            act.requestedOrientation = targetOrientation
        }
    }

    // 8. Restore default screen orientation when PlayerScreen leaves composition (unless rotating)
    DisposableEffect(activity) {
        onDispose {
            val act = activity ?: return@onDispose
            if (!act.isChangingConfigurations &&
                act.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            ) {
                act.requestedOrientation = resolvePlayerExitOrientation(
                    autoRotateEnabled = isAutoRotateEnabled(act),
                    entryOrientation = playerState.orientationOnEntry,
                )
            }
        }
    }

    // 8. Request a seamless high-refresh display mode on Window while player sheets animate/drag
    // or while playing >60fps video, so ColorOS DisplayModeDirector lifts its 60Hz cap and restores
    // on settle/pause/exit.
    val requestHighRefresh = shouldRequestHighRefreshRate(
        isSheetMotionActive = playerState.isSheetMotionActive,
        isPlaying = isPlaying,
        videoFrameRate = videoFrameRate,
        isPipLayout = isPipLayout,
    )
    DisposableEffect(activity, requestHighRefresh) {
        val window = activity?.window
        if (window != null) {
            if (requestHighRefresh) {
                val display = resolveActivityDisplay(activity)
                val currentMode = display?.mode
                val supported = display?.supportedModes
                val target = if (currentMode != null && supported != null) {
                    selectHighRefreshMode(
                        currentWidth = currentMode.physicalWidth,
                        currentHeight = currentMode.physicalHeight,
                        candidates = supported.map {
                            DisplayModeCandidate(
                                modeId = it.modeId,
                                width = it.physicalWidth,
                                height = it.physicalHeight,
                                refreshRate = it.refreshRate,
                            )
                        },
                    )
                } else {
                    null
                }
                if (target != null) {
                    applyWindowRefreshRequest(window, target.modeId, target.refreshRate)
                }
            } else {
                applyWindowRefreshRequest(window, 0, 0f)
            }
        }
        onDispose {
            activity?.window?.let { applyWindowRefreshRequest(it, 0, 0f) }
        }
    }
}

private const val HIGH_REFRESH_VIDEO_FPS_THRESHOLD = 60.5f

internal fun shouldRequestHighRefreshRate(
    isSheetMotionActive: Boolean,
    isPlaying: Boolean,
    videoFrameRate: Float,
    isPipLayout: Boolean,
): Boolean = !isPipLayout && (
    isSheetMotionActive || (isPlaying && videoFrameRate > HIGH_REFRESH_VIDEO_FPS_THRESHOLD)
)

internal fun resolveTargetHdrHeadroom(
    isHdrSdrRatioAvailable: Boolean,
    currentHdrSdrRatio: Float,
    panelPeakNits: Float,
): Float = when {
    isHdrSdrRatioAvailable && currentHdrSdrRatio.isFinite() && currentHdrSdrRatio > 1.05f ->
        currentHdrSdrRatio.coerceIn(1.5f, 8.0f)
    panelPeakNits.isFinite() && panelPeakNits > 200f ->
        (panelPeakNits / 250f).coerceIn(1.5f, 5.0f)
    else -> 3.0f
}

internal data class DisplayModeCandidate(
    val modeId: Int,
    val width: Int,
    val height: Int,
    val refreshRate: Float,
)

internal fun selectHighRefreshMode(
    currentWidth: Int,
    currentHeight: Int,
    candidates: List<DisplayModeCandidate>,
): DisplayModeCandidate? {
    val sameResHigh = candidates.filter {
        it.width == currentWidth && it.height == currentHeight && it.refreshRate >= 89f
    }
    if (sameResHigh.isEmpty()) return null
    return sameResHigh
        .filter { it.refreshRate <= 120.5f }
        .maxByOrNull { it.refreshRate }
        ?: sameResHigh.minByOrNull { it.refreshRate }
}

private fun resolveActivityDisplay(activity: Activity): Display? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        activity.display
    } else {
        @Suppress("DEPRECATION")
        activity.windowManager.defaultDisplay
    }

private fun applyWindowRefreshRequest(
    window: android.view.Window,
    modeId: Int,
    refreshRate: Float,
) {
    val params = window.attributes
    if (params.preferredDisplayModeId != modeId || params.preferredRefreshRate != refreshRate) {
        params.preferredDisplayModeId = modeId
        params.preferredRefreshRate = refreshRate
        window.attributes = params
    }
}

internal fun resolveEffectiveRequestedOrientation(
    policy: PlaybackOrientation,
    activeUri: String,
    manualOverride: ManualOrientationOverride?,
    videoWidth: Int,
    videoHeight: Int,
    geometryReady: Boolean,
    isLocked: Boolean = false,
    autoRotateEnabled: Boolean = true,
    entryOrientation: Int = Configuration.ORIENTATION_PORTRAIT,
): Int? {
    if (isLocked) {
        return ActivityInfo.SCREEN_ORIENTATION_LOCKED
    }
    if (manualOverride != null && manualOverride.appliesTo(activeUri, policy)) {
        return manualOverride.requestedOrientation
    }
    return resolveRequestedOrientation(
        policy = policy,
        videoWidth = videoWidth,
        videoHeight = videoHeight,
        geometryReady = geometryReady,
        autoRotateEnabled = autoRotateEnabled,
        entryOrientation = entryOrientation,
    )
}

internal fun resolveRequestedOrientation(
    policy: PlaybackOrientation,
    videoWidth: Int,
    videoHeight: Int,
    geometryReady: Boolean,
    autoRotateEnabled: Boolean = true,
    entryOrientation: Int = Configuration.ORIENTATION_PORTRAIT,
): Int? = when (policy) {
    PlaybackOrientation.SYSTEM -> if (autoRotateEnabled) {
        ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    } else {
        lockedScreenOrientation(entryOrientation)
    }
    PlaybackOrientation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    PlaybackOrientation.BY_VIDEO -> {
        if (!geometryReady || videoWidth <= 0 || videoHeight <= 0) {
            null
        } else if (videoWidth >= videoHeight) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
    }
}

/**
 * With auto-rotate off, clearing the request leaves Android on its system rotation lock, which a
 * forced player landscape may have changed to landscape. Restore the pre-player orientation instead.
 */
internal fun resolvePlayerExitOrientation(
    autoRotateEnabled: Boolean,
    entryOrientation: Int,
): Int = if (autoRotateEnabled) {
    ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
} else {
    lockedScreenOrientation(entryOrientation)
}

private fun lockedScreenOrientation(entryOrientation: Int): Int =
    if (entryOrientation == Configuration.ORIENTATION_LANDSCAPE) {
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    } else {
        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }

internal fun isAutoRotateEnabled(activity: Activity): Boolean =
    Settings.System.getInt(
        activity.contentResolver,
        Settings.System.ACCELEROMETER_ROTATION,
        0,
    ) != 0
