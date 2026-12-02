package dev.gyro.core.designsystem.component

import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.core.view.drawToBitmap
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import kotlin.math.hypot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

@Stable
class ThemeRevealController internal constructor(
    private val trigger: (originInWindow: Offset, onSwitchTheme: () -> Unit) -> Unit,
) {
    fun revealFrom(originInWindow: Offset, onSwitchTheme: () -> Unit) {
        trigger(originInWindow, onSwitchTheme)
    }
}

val LocalThemeRevealController = staticCompositionLocalOf<ThemeRevealController?> { null }

/**
 * Telegram 风格全屏圆形扩散（Circular Reveal）主题切换宿主：
 * 切换前截取当前画面作为叠层，随后以点击坐标为圆心裁切扩散，平滑露出底层新主题。
 */
@Composable
fun GyroThemeRevealHost(
    modifier: Modifier = Modifier,
    themeKey: Any = Unit,
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val latestThemeKey = rememberUpdatedState(themeKey)

    var snapshotBitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    var revealOrigin by remember { mutableStateOf(Offset.Zero) }
    val revealRadius = remember { Animatable(0f) }
    var isAnimating by remember { mutableStateOf(false) }
    var hostPositionInWindow by remember { mutableStateOf(Offset.Zero) }

    val controller = remember(view, scope) {
        ThemeRevealController { originInWindow, onSwitchTheme ->
            if (isAnimating || view.width <= 0 || view.height <= 0) {
                onSwitchTheme()
                return@ThemeRevealController
            }
            val captured = runCatching { view.drawToBitmap(Bitmap.Config.ARGB_8888) }.getOrNull()
            if (captured == null) {
                onSwitchTheme()
                return@ThemeRevealController
            }

            val width = view.width.toFloat()
            val height = view.height.toFloat()
            val localOrigin = Offset(
                x = (originInWindow.x - hostPositionInWindow.x).coerceIn(0f, width),
                y = (originInWindow.y - hostPositionInWindow.y).coerceIn(0f, height),
            )
            val maxRadius = maxOf(
                hypot(localOrigin.x, localOrigin.y),
                hypot(width - localOrigin.x, localOrigin.y),
                hypot(localOrigin.x, height - localOrigin.y),
                hypot(width - localOrigin.x, height - localOrigin.y),
            )

            val previousKey = latestThemeKey.value
            snapshotBitmap = captured.asImageBitmap()
            revealOrigin = localOrigin
            isAnimating = true
            onSwitchTheme()

            scope.launch {
                try {
                    revealRadius.snapTo(0f)
                    withTimeoutOrNull(250L) {
                        snapshotFlow { latestThemeKey.value }.first { it != previousKey }
                    }
                    withFrameNanos { }
                    revealRadius.animateTo(
                        targetValue = maxRadius,
                        animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing),
                    )
                } finally {
                    snapshotBitmap = null
                    isAnimating = false
                    revealRadius.snapTo(0f)
                }
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { hostPositionInWindow = it.positionInWindow() },
    ) {
        CompositionLocalProvider(LocalThemeRevealController provides controller) {
            content()
        }

        snapshotBitmap?.let { bmp ->
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent()
                            }
                        }
                    },
            ) {
                val radius = revealRadius.value
                if (radius > 0f) {
                    clipPath(
                        path = Path().apply {
                            addOval(Rect(center = revealOrigin, radius = radius))
                        },
                        clipOp = ClipOp.Difference,
                    ) {
                        drawImage(image = bmp)
                    }
                } else {
                    drawImage(image = bmp)
                }
            }
        }
    }
}

/**
 * 极简线性太阳 ↔ 月亮旋转切换图标，贴合 Gyro 克制高对比风格。
 */
@Composable
fun GyroDayNightIcon(
    isDark: Boolean,
    modifier: Modifier = Modifier,
    tint: Color = GyroColors.TextSecondary,
) {
    val rotation by animateFloatAsState(
        targetValue = if (isDark) 0f else 180f,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "dayNightRotation",
    )

    Box(
        modifier = modifier
            .size(GyroDimens.IconLeading)
            .rotate(rotation),
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(
            targetState = isDark,
            animationSpec = tween(durationMillis = 220),
            label = "dayNightIcon",
        ) { dark ->
            Icon(
                imageVector = if (dark) GyroIcons.SleepTimer else GyroIcons.Brightness,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(GyroDimens.IconLeading),
            )
        }
    }
}
