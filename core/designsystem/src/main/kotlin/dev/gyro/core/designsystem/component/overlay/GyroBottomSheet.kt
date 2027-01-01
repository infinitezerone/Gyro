package dev.gyro.core.designsystem.component.overlay
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColorScheme
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.designsystem.theme.LocalGyroColorScheme
import kotlinx.coroutines.launch
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.chrome.GyroWindowWidthClass
import dev.gyro.core.designsystem.component.chrome.rememberGyroWindowMetrics
import dev.gyro.core.designsystem.component.control.clearFocusOnTap

private val SheetTopShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

internal class GyroSheetEntry(
    title: String,
    subtitle: String?,
    modifier: Modifier,
    gyroColors: GyroColorScheme,
    materialColors: ColorScheme,
    onDismissRequest: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    var title by mutableStateOf(title)
    var subtitle by mutableStateOf(subtitle)
    var modifier by mutableStateOf(modifier)
    var gyroColors by mutableStateOf(gyroColors)
    var materialColors by mutableStateOf(materialColors)
    var onDismissRequest by mutableStateOf(onDismissRequest)
    var content by mutableStateOf(content)
}

class GyroBottomSheetHostState internal constructor() {
    internal val entries = mutableStateListOf<GyroSheetEntry>()

    internal fun add(entry: GyroSheetEntry) {
        if (entry !in entries) {
            entries.add(entry)
        }
    }

    internal fun remove(entry: GyroSheetEntry) {
        entries.remove(entry)
    }
}

val LocalGyroBottomSheetHost = staticCompositionLocalOf<GyroBottomSheetHostState?> { null }

/**
 * Same-window bottom sheet host: renders [GyroBottomSheet] at the top of the host Activity's own window,
 * avoiding cross-window IME desync, preemption and two-stage delay issues.
 */
@Composable
fun GyroBottomSheetHost(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val hostState = remember { GyroBottomSheetHostState() }
    CompositionLocalProvider(LocalGyroBottomSheetHost provides hostState) {
        Box(modifier = modifier.fillMaxSize()) {
            content()
            hostState.entries.forEach { entry ->
                key(entry) {
                    GyroInWindowBottomSheet(entry = entry)
                }
            }
        }
    }
}

/**
 * Unified bottom sheet base: edge-to-edge full width, 28dp top radius, no drag handle, reusing the floating circular close button at top-right.
 * When inside [GyroBottomSheetHost] it renders as a same-window overlay to stay in sync with the IME animation;
 * in standalone previews or other host-less environments it falls back to [ModalBottomSheet].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GyroBottomSheet(
    title: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val hostState = LocalGyroBottomSheetHost.current
    if (hostState != null) {
        val gyroColors = LocalGyroColorScheme.current
        val materialColors = MaterialTheme.colorScheme
        val entry = remember {
            GyroSheetEntry(
                title = title,
                subtitle = subtitle,
                modifier = modifier,
                gyroColors = gyroColors,
                materialColors = materialColors,
                onDismissRequest = onDismissRequest,
                content = content,
            )
        }
        entry.title = title
        entry.subtitle = subtitle
        entry.modifier = modifier
        entry.gyroColors = gyroColors
        entry.materialColors = materialColors
        entry.onDismissRequest = onDismissRequest
        entry.content = content

        DisposableEffect(hostState, entry) {
            hostState.add(entry)
            onDispose { hostState.remove(entry) }
        }
        return
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val windowMetrics = rememberGyroWindowMetrics()
    val sheetMaxWidth = if (windowMetrics.widthClass == GyroWindowWidthClass.Compact) {
        Dp.Unspecified
    } else {
        GyroAdaptiveWidthDefaults.BottomSheetMaxWidth
    }
    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        sheetMaxWidth = sheetMaxWidth,
        shape = SheetTopShape,
        containerColor = GyroColors.PanelBackground,
        contentColor = GyroColors.TextPrimary,
        tonalElevation = 0.dp,
        scrimColor = Color.Black.copy(alpha = 0.42f),
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        GyroBottomSheetBody(
            title = title,
            subtitle = subtitle,
            onDismissRequest = onDismissRequest,
            modifier = modifier,
            content = content,
        )
    }
}

@Composable
private fun GyroInWindowBottomSheet(entry: GyroSheetEntry) {
    val windowMetrics = rememberGyroWindowMetrics()
    val density = LocalDensity.current
    val screenHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    val sheetMaxWidth = if (windowMetrics.widthClass == GyroWindowWidthClass.Compact) {
        Dp.Unspecified
    } else {
        GyroAdaptiveWidthDefaults.BottomSheetMaxWidth
    }

    // 1f = hidden below the bottom of the screen, 0f = fully expanded
    val hiddenFraction = remember { Animatable(1f) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    var isDismissing by remember { mutableStateOf(false) }

    val dismissThresholdPx = with(density) { 80.dp.toPx() }
    val fallbackHeightPx = with(density) { 360.dp.toPx() }

    fun dismissWithAnimation() {
        if (isDismissing) return
        isDismissing = true
        focusManager.clearFocus()
        scope.launch {
            hiddenFraction.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 190, easing = FastOutSlowInEasing),
            )
            entry.onDismissRequest()
        }
    }

    LaunchedEffect(Unit) {
        hiddenFraction.animateTo(
            targetValue = 0f,
            animationSpec = tween(durationMillis = 230, easing = FastOutSlowInEasing),
        )
    }

    BackHandler(enabled = !isDismissing) {
        dismissWithAnimation()
    }

    CompositionLocalProvider(LocalGyroColorScheme provides entry.gyroColors) {
        MaterialTheme(colorScheme = entry.materialColors) {
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawBehind {
                            val alpha = 0.42f * (1f - hiddenFraction.value).coerceIn(0f, 1f)
                            drawRect(Color.Black.copy(alpha = alpha))
                        }
                        .pointerInput(Unit) {
                            detectTapGestures { dismissWithAnimation() }
                        },
                )

                Surface(
                    shape = SheetTopShape,
                    color = GyroColors.PanelBackground,
                    contentColor = GyroColors.TextPrimary,
                    tonalElevation = 0.dp,
                    shadowElevation = 16.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .heightIn(max = screenHeight * 0.85f)
                        .then(
                            if (sheetMaxWidth != Dp.Unspecified) {
                                Modifier.widthIn(max = sheetMaxWidth)
                            } else {
                                Modifier.fillMaxWidth()
                            },
                        )
                .graphicsLayer {
                    val height = if (size.height > 0f) size.height else fallbackHeightPx
                    translationY = height * hiddenFraction.value + dragOffsetPx
                }
                .pointerInput(Unit) {
                    // Prevent taps on empty panel space from leaking to the outside scrim and dismissing by mistake
                    detectTapGestures { focusManager.clearFocus() }
                }
                .draggable(
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { delta ->
                        dragOffsetPx = (dragOffsetPx + delta).coerceAtLeast(0f)
                    },
                    onDragStopped = { velocity ->
                        if (dragOffsetPx > dismissThresholdPx || velocity > 700f) {
                            dismissWithAnimation()
                        } else {
                            scope.launch {
                                val start = dragOffsetPx
                                val settle = Animatable(start)
                                settle.animateTo(0f, tween(160, easing = FastOutSlowInEasing)) {
                                    dragOffsetPx = value
                                }
                            }
                        }
                    },
                ),
        ) {
            GyroBottomSheetBody(
                title = entry.title,
                subtitle = entry.subtitle,
                onDismissRequest = ::dismissWithAnimation,
                modifier = entry.modifier,
                content = entry.content,
            )
        }
    }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GyroBottomSheetBody(
    title: String,
    subtitle: String?,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clearFocusOnTap()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .windowInsetsPadding(
                WindowInsets.navigationBarsIgnoringVisibility
                    .only(WindowInsetsSides.Bottom)
                    .union(WindowInsets.ime),
            )
            .padding(bottom = 24.dp),
    ) {
        if (title.isBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 36.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(GyroColors.PanelBorder),
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = GyroTypography.SheetTitle,
                        color = GyroColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = subtitle,
                            style = GyroTypography.Subtitle,
                            color = GyroColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                GyroFloatingTopBarActionButton(
                    onClick = onDismissRequest,
                    icon = GyroIcons.Close,
                    contentDescription = null,
                )
            }
        }

        content()
    }
}
