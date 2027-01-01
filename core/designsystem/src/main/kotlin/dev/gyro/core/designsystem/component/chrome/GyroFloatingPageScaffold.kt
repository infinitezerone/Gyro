package dev.gyro.core.designsystem.component.chrome
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.component.control.clearFocusOnTap

enum class GyroTopBarMode {
    Immersive,
    Solid,
}

/** Default size constants for the page-level floating scaffold (following the MiniBgm spec). */
object GyroFloatingPageScaffoldDefaults {
    /** Standard floating top bar height. */
    val TopBarHeight: Dp = 56.dp

    /** Sink distance between the floating bottom bar and the navigation bar safe area. */
    val FloatingChromeSink: Dp = 24.dp

    /** Sink distance of the floating bottom bar in compact height (phone landscape). */
    val FloatingChromeSinkCompactHeight: Dp = 12.dp

    /** Height of the fade tail extending below the top bar. */
    val TopScrimFadeTail: Dp = 16.dp

    /** Minimum top inset for the first scrolled item in immersive mode (covers the top bar plus the fade tail safe margin). */
    val ContentTopClearance: Dp = TopBarHeight + TopScrimFadeTail

    /** Bottom inset reserved for scrolling content when a floating bottom bar is present. */
    val ContentBottomClearance: Dp = 108.dp

    /** Bottom inset reserved for scrolling content in compact height (phone landscape) with a floating bottom bar. */
    val ContentBottomClearanceCompactHeight: Dp = 92.dp

    /** Bottom inset reserved for scrolling content when there is no floating bottom bar. */
    val ContentBottomClearanceNoBar: Dp = 24.dp

}

/**
 * Page-level floating scaffold (following the MiniBgm [BgmFloatingPageScaffold] spec).
 *
 * Uses an immersive structure where content is full-bleed and chrome floats above it:
 * - [content] fills the page and is drawn under the top/bottom bars, receiving unified [PaddingValues] via callback (already including the status bar, top bar minimum safe distance, navigation bar and optional floating bottom bar insets); scrolling content can flow behind the top bar fade scrim;
 * - when [topBarMode] is [GyroTopBarMode.Immersive], [GyroTopChromeScrim] is layered on top automatically;
 * - [floatingBottomBar] floats independently above the content layer with [GyroFloatingChromeScrim] and the navigation bar sink distance added automatically.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GyroFloatingPageScaffold(
    modifier: Modifier = Modifier,
    topBarMode: GyroTopBarMode = GyroTopBarMode.Immersive,
    topScrimHeight: Dp? = null,
    topScrimSolidHeight: Dp? = null,
    topScrimAlpha: Float = 1f,
    topScrimAlphaProvider: (() -> Float)? = null,
    contentMaxWidth: Dp = Dp.Unspecified,
    topBar: @Composable () -> Unit = {},
    floatingBottomBar: (@Composable () -> Unit)? = null,
    floatingBottomBarSink: Dp = GyroFloatingPageScaffoldDefaults.FloatingChromeSink,
    floatingActionButton: (@Composable () -> Unit)? = null,
    reserveFloatingBottomBarSpace: Boolean = false,
    applyImePadding: Boolean = true,
    content: @Composable BoxScope.(PaddingValues) -> Unit,
) {
    val windowMetrics = rememberGyroWindowMetrics()
    val layoutDirection = LocalLayoutDirection.current
    val safeHorizontalInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)
    val safeHorizontalPadding = safeHorizontalInsets.asPaddingValues()
    val safeStart = safeHorizontalPadding.calculateStartPadding(layoutDirection)
    val safeEnd = safeHorizontalPadding.calculateEndPadding(layoutDirection)
    val effectiveBottomBarSink = if (windowMetrics.isCompactHeight) {
        minOf(floatingBottomBarSink, GyroFloatingPageScaffoldDefaults.FloatingChromeSinkCompactHeight)
    } else {
        floatingBottomBarSink
    }
    val hasBottomBarSpace = floatingBottomBar != null || reserveFloatingBottomBarSpace
    val bottomClearance = when {
        !hasBottomBarSpace -> GyroFloatingPageScaffoldDefaults.ContentBottomClearanceNoBar
        windowMetrics.isCompactHeight -> GyroFloatingPageScaffoldDefaults.ContentBottomClearanceCompactHeight
        else -> GyroFloatingPageScaffoldDefaults.ContentBottomClearance
    }

    val statusBarTop = WindowInsets.statusBarsIgnoringVisibility.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val imeBottom = if (!hasBottomBarSpace && applyImePadding) {
        WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    } else {
        0.dp
    }
    val effectiveBottomInset = (navBarBottom - imeBottom).coerceAtLeast(0.dp)

    val density = LocalDensity.current
    var measuredWidthDp by remember(windowMetrics.widthDp) { mutableStateOf(windowMetrics.widthDp) }
    val extraHorizontal = computeCenteredExtraHorizontal(
        containerWidthDp = measuredWidthDp,
        safeStart = safeStart,
        safeEnd = safeEnd,
        contentMaxWidth = contentMaxWidth,
    )
    val contentPadding = PaddingValues(
        start = safeStart + extraHorizontal,
        top = statusBarTop + GyroFloatingPageScaffoldDefaults.ContentTopClearance,
        end = safeEnd + extraHorizontal,
        bottom = effectiveBottomInset + bottomClearance,
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(GyroColors.Background)
            .clearFocusOnTap()
            .then(
                if (contentMaxWidth != Dp.Unspecified) {
                    Modifier.onSizeChanged { size ->
                        val widthDp = with(density) { size.width.toDp() }
                        if (widthDp != measuredWidthDp) {
                            measuredWidthDp = widthDp
                        }
                    }
                } else {
                    Modifier
                }
            ),
    ) {
        if (!hasBottomBarSpace && applyImePadding) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding(),
            ) {
                content(contentPadding)
            }
        } else {
            content(contentPadding)
        }

        if (topBarMode == GyroTopBarMode.Immersive) {
            GyroTopChromeScrim(
                modifier = Modifier.align(Alignment.TopCenter),
                height = topScrimHeight,
                solidHeight = topScrimSolidHeight,
                scrimAlpha = topScrimAlpha,
                scrimAlphaProvider = topScrimAlphaProvider,
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .windowInsetsPadding(safeHorizontalInsets),
        ) {
            topBar()
        }

        when {
            floatingBottomBar != null && floatingActionButton != null -> {
                GyroFloatingChromeScrim(modifier = Modifier.align(Alignment.BottomCenter))
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(safeHorizontalInsets)
                        .navigationBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, bottom = effectiveBottomBarSink),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    floatingBottomBar()
                    floatingActionButton()
                }
            }
            floatingBottomBar != null -> {
                GyroFloatingChromeScrim(modifier = Modifier.align(Alignment.BottomCenter))
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(safeHorizontalInsets)
                        .navigationBarsPadding()
                        .padding(bottom = effectiveBottomBarSink),
                ) {
                    floatingBottomBar()
                }
            }
            floatingActionButton != null -> {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .windowInsetsPadding(safeHorizontalInsets)
                        .navigationBarsPadding()
                        .padding(end = 16.dp, bottom = 16.dp),
                ) {
                    floatingActionButton()
                }
            }
        }

    }
}

internal fun computeCenteredExtraHorizontal(
    containerWidthDp: Dp,
    safeStart: Dp,
    safeEnd: Dp,
    contentMaxWidth: Dp,
): Dp {
    if (contentMaxWidth == Dp.Unspecified) return 0.dp
    val safeWidthDp = (containerWidthDp - safeStart - safeEnd).coerceAtLeast(0.dp)
    return if (safeWidthDp > contentMaxWidth) (safeWidthDp - contentMaxWidth) / 2f else 0.dp
}
