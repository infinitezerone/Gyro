package dev.gyro.core.designsystem.component.chrome

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.hypot
import kotlin.math.roundToInt

@Stable
class ThemeRevealController internal constructor(
    private val trigger: (originInWindow: Offset, onSwitchTheme: () -> Unit) -> Unit,
) {
    /** True while capturing the old frame or playing the reveal overlay; hides the anchor icon in-place. */
    internal var hideAnchorIcon by mutableStateOf(false)

    /** Latest live tint reported by [GyroDayNightIcon] so the floating icon interpolates seamlessly. */
    internal var latestIconTint: Color = Color.Unspecified

    fun revealFrom(originInWindow: Offset, onSwitchTheme: () -> Unit) {
        trigger(originInWindow, onSwitchTheme)
    }
}

val LocalThemeRevealController = staticCompositionLocalOf<ThemeRevealController?> { null }

private const val REVEAL_DURATION_MS = 450

/** Feathered edge radius ratio, matching Telegram ThemeRevealView.SOFT_EDGE. */
private const val SOFT_EDGE = 0.4f

private class RevealSignalHolder {
    var capture: CompletableDeferred<Unit>? = null
}

/**
 * Telegram-style circular reveal theme switch host, built cheaply:
 * - before switching, freeze the old frame with one `toImageBitmap()` (avoids recomposition mutating the live RenderNode);
 * - the mask is a fixed-ratio radial gradient Brush (texture sampling) instead of per-pixel AGSL math;
 * - reveal progress [Animatable] (0f..1f) drives both mask radius and the sun/moon icon floating above the mask,
 * fully visible and strictly in sync from frame 0 in both light->dark and dark->light, invalidating only the draw phase per frame without recomposition.
 * The whole-tree recomposition caused by the theme change happens under the mask, so the user never sees that frame.
 */
@Suppress("UNUSED_PARAMETER") // themeKey kept for API compatibility; animation direction is derived from isDark
@Composable
fun GyroThemeRevealHost(
    modifier: Modifier = Modifier,
    themeKey: Any = Unit,
    isDark: Boolean = false,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snapshotLayer = rememberGraphicsLayer()
    val currentIsDark by rememberUpdatedState(isDark)
    val progress = remember { Animatable(0f) }
    val layerPaint = remember { Paint() }
    val moonPainter = rememberVectorPainter(GyroIcons.SleepTimerOutline)
    val sunPainter = rememberVectorPainter(GyroIcons.LightModeOutline)

    var capturing by remember { mutableStateOf(false) }
    // Non-Snapshot state holder: avoids invalidating again when clearing the signal during draw.
    val signals = remember { RevealSignalHolder() }
    var revealJob by remember { mutableStateOf<Job?>(null) }
    var overlayVisible by remember { mutableStateOf(false) }
    // Must freeze pixels into an ImageBitmap before onSwitchTheme(): a GraphicsLayer DisplayList
    // references live child RenderNodes that mutate in place once GyroTheme recomposes, which
    // would draw the new theme on top of itself and make the reveal completely invisible.
    var frozenBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var contracting by remember { mutableStateOf(false) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var coverRadiusPx by remember { mutableStateOf(0f) }
    var startIconTint by remember { mutableStateOf(Color.Unspecified) }
    var endIconTint by remember { mutableStateOf(Color.Unspecified) }
    var hostPositionInWindow by remember { mutableStateOf(Offset.Zero) }
    var hostSize by remember { mutableStateOf(IntSize.Zero) }

    val controller = remember(scope) {
        lateinit var self: ThemeRevealController
        self = ThemeRevealController { originInWindow, onSwitchTheme ->
            // Ignore taps while a reveal transition is in progress so rapid clicks cannot
            // interrupt the frozen snapshot or desync the floating icon.
            if (revealJob?.isActive == true || overlayVisible || capturing) {
                return@ThemeRevealController
            }
            if (hostSize.width <= 0 || hostSize.height <= 0) {
                onSwitchTheme()
                return@ThemeRevealController
            }
            val localOrigin = Offset(
                x = (originInWindow.x - hostPositionInWindow.x).coerceIn(0f, hostSize.width.toFloat()),
                y = (originInWindow.y - hostPositionInWindow.y).coerceIn(0f, hostSize.height.toFloat()),
            )
            val coverRadius = maxOf(
                hypot(localOrigin.x, localOrigin.y),
                hypot(hostSize.width - localOrigin.x, localOrigin.y),
                hypot(localOrigin.x, hostSize.height - localOrigin.y),
                hypot(hostSize.width - localOrigin.x, hostSize.height - localOrigin.y),
            ) / (1f - SOFT_EDGE)
            // Switching to dark: the new theme expands from the touch point (erasing the old theme inside the circle); to light: the old theme shrinks back into the point.
            val initialIsDark = currentIsDark
            val toLight = initialIsDark
            val capturedStartTint = self.latestIconTint
            revealJob = scope.launch {
                try {
                    origin = localOrigin
                    coverRadiusPx = coverRadius
                    contracting = toLight
                    startIconTint = capturedStartTint
                    endIconTint = capturedStartTint
                    progress.snapTo(0f)
                    // Hide the original icon only when the anchor icon color was really provided (the top layer draws a stand-in icon),
                    // so pages without an icon do not end up hiding the original with no stand-in during the reveal.
                    self.hideAnchorIcon = capturedStartTint != Color.Unspecified
                    val recorded = CompletableDeferred<Unit>()
                    signals.capture = recorded
                    capturing = true
                    // Timeout fallback: drawing may never happen (e.g. app moved to background), so capturing must not stay stuck forever.
                    val captured = withTimeoutOrNull(500L) { recorded.await() } != null
                    capturing = false
                    signals.capture = null
                    if (!captured) {
                        onSwitchTheme()
                        return@launch
                    }
                    // Capture the old frame pixels into an immutable ImageBitmap before switching themes.
                    val snapshot = runCatching { snapshotLayer.toImageBitmap() }.getOrNull()
                    if (snapshot == null) {
                        onSwitchTheme()
                        return@launch
                    }
                    frozenBitmap = snapshot
                    overlayVisible = true
                    onSwitchTheme()
                    // SettingsScreen writes the theme toggle to DataStore asynchronously; start the animation only after isDark really flips,
                    // so the first half of the reveal does not run over the old theme. If it never flips (e.g. follow-system with the same theme), just collapse.
                    val themeFlipped = withTimeoutOrNull(300L) {
                        snapshotFlow { currentIsDark }.first { it != initialIsDark }
                    } != null
                    if (!themeFlipped) {
                        return@launch
                    }
                    // Wait for one full frame commit of the new theme before animating, and capture the target icon color under the new theme.
                    withFrameNanos { }
                    withFrameNanos { }
                    endIconTint = self.latestIconTint
                    progress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(REVEAL_DURATION_MS, easing = FastOutSlowInEasing),
                    )
                } finally {
                    capturing = false
                    overlayVisible = false
                    self.hideAnchorIcon = false
                    frozenBitmap = null
                    signals.capture = null
                    revealJob = null
                }
            }
        }
        self
    }

    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    hostPositionInWindow = coords.positionInWindow()
                    hostSize = coords.size
                }
                .drawWithContent {
                    if (capturing) {
                        snapshotLayer.record { this@drawWithContent.drawContent() }
                        drawLayer(snapshotLayer)
                        signals.capture?.let { signal ->
                            signal.complete(Unit)
                            signals.capture = null
                        }
                    } else {
                        drawContent()
                    }
                    val snapshot = frozenBitmap
                    if (overlayVisible && snapshot != null) {
                        val p = progress.value
                        val r = if (contracting) coverRadiusPx * (1f - p) else coverRadiusPx * p
                        if (r > 1f || !contracting) {
                            drawContext.canvas.saveLayer(Rect(Offset.Zero, size), layerPaint)
                            try {
                                drawImage(
                                    image = snapshot,
                                    dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                                )
                                if (r > 1f) {
                                    // Use DstOut for both directions (DstIn misbehaves with some HWUI/Skia
                                    // saveLayer paths): expand erases inside r; contract erases outside r.
                                    val maskBrush = if (contracting) {
                                        Brush.radialGradient(
                                            colorStops = arrayOf(
                                                0f to Color.Transparent,
                                                (1f - SOFT_EDGE) to Color.Transparent,
                                                1f to Color.Black,
                                            ),
                                            center = origin,
                                            radius = r,
                                        )
                                    } else {
                                        Brush.radialGradient(
                                            colorStops = arrayOf(
                                                0f to Color.Black,
                                                (1f - SOFT_EDGE) to Color.Black,
                                                1f to Color.Transparent,
                                            ),
                                            center = origin,
                                            radius = r,
                                        )
                                    }
                                    drawRect(
                                        brush = maskBrush,
                                        blendMode = BlendMode.DstOut,
                                    )
                                }
                            } finally {
                                drawContext.canvas.restore()
                            }
                        }
                    }
                },
        ) {
            CompositionLocalProvider(LocalThemeRevealController provides controller) {
                content()
            }
        }

        // Telegram style: the sun <-> moon icon floats above the reveal mask and shares progress with the circle radius.
        val showFloatingIcon = (capturing || overlayVisible) &&
            startIconTint != Color.Unspecified
        if (showFloatingIcon) {
            Box(
                modifier = Modifier
                    .offset {
                        val half = (GyroDimens.IconLeading.toPx() / 2f).roundToInt()
                        IntOffset(
                            x = origin.x.roundToInt() - half,
                            y = origin.y.roundToInt() - half,
                        )
                    }
                    .size(GyroDimens.IconLeading)
                    .drawBehind {
                        val p = progress.value
                        val fromDegrees = if (contracting) 0f else 180f
                        val toDegrees = if (contracting) 180f else 0f
                        val rotation = fromDegrees + (toDegrees - fromDegrees) * p
                        val targetTint = if (endIconTint != Color.Unspecified) endIconTint else startIconTint
                        val tint = lerp(startIconTint, targetTint, p)
                        val colorFilter = ColorFilter.tint(tint)
                        val outAlpha = (1f - p * 1.6f).coerceIn(0f, 1f)
                        val inAlpha = ((p - 0.25f) / 0.65f).coerceIn(0f, 1f)
                        val moonAlpha = if (contracting) outAlpha else inAlpha
                        val sunAlpha = if (contracting) inAlpha else outAlpha
                        rotate(degrees = rotation) {
                            if (moonAlpha > 0f) {
                                with(moonPainter) {
                                    draw(size = size, alpha = moonAlpha, colorFilter = colorFilter)
                                }
                            }
                            if (sunAlpha > 0f) {
                                with(sunPainter) {
                                    draw(size = size, alpha = sunAlpha, colorFilter = colorFilter)
                                }
                            }
                        }
                    },
            )
        }
    }
}

/** Minimal linear sun <-> moon rotating icon, matching Gyro's restrained high-contrast style. */
@Composable
fun GyroDayNightIcon(
    isDark: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = GyroColors.PrimaryLight,
) {
    val revealController = LocalThemeRevealController.current
    SideEffect {
        revealController?.latestIconTint = tint
    }

    // When the reveal overlay is driving the floating icon, snap the hidden anchor immediately so
    // it is guaranteed settled at handoff regardless of REVEAL_DURATION_MS (zero timing coupling).
    val isDrivenByOverlay = revealController?.hideAnchorIcon == true
    val rotation by animateFloatAsState(
        targetValue = if (isDark) 0f else 180f,
        animationSpec = if (isDrivenByOverlay) {
            snap()
        } else {
            tween(durationMillis = REVEAL_DURATION_MS, easing = FastOutSlowInEasing)
        },
        label = "dayNightRotation",
    )

    Box(
        modifier = modifier
            .size(GyroDimens.IconLeading)
            .graphicsLayer {
                alpha = if (isDrivenByOverlay) 0f else 1f
            }
            .rotate(rotation),
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(
            targetState = isDark,
            animationSpec = if (isDrivenByOverlay) {
                snap()
            } else {
                tween(durationMillis = REVEAL_DURATION_MS)
            },
            label = "dayNightIcon",
        ) { dark ->
            Icon(
                imageVector = if (dark) GyroIcons.SleepTimerOutline else GyroIcons.LightModeOutline,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(GyroDimens.IconLeading),
            )
        }
    }
}
