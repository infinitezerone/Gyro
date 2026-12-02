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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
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
 * 切换前先暂存旧画面快照，当 [themeKey] 在重组中发生实际变化时同步将快照晋升为
 * [activeSnapshot]（确保新主题第一帧即被旧快照覆盖，消除闪烁），再由 `LaunchedEffect(activeSnapshot)`
 * 从点击坐标扩散露出新主题；无任何硬编码超时或竞态阻塞。
 */
@Composable
fun GyroThemeRevealHost(
    modifier: Modifier = Modifier,
    themeKey: Any = Unit,
    content: @Composable () -> Unit,
) {
    val view = LocalView.current

    // 暂存快照：尚未渲染叠层、不拦截触摸；只有 themeKey 真正变化时才同步晋升为 activeSnapshot。
    var pendingSnapshot by remember { mutableStateOf<ImageBitmap?>(null) }
    var pendingOrigin by remember { mutableStateOf(Offset.Zero) }
    var pendingMaxRadius by remember { mutableFloatStateOf(0f) }

    var activeSnapshot by remember { mutableStateOf<ImageBitmap?>(null) }
    var activeOrigin by remember { mutableStateOf(Offset.Zero) }
    var activeMaxRadius by remember { mutableFloatStateOf(0f) }
    val revealRadius = remember { Animatable(0f) }
    var lastCommittedKey by remember { mutableStateOf(themeKey) }
    var hostPositionInWindow by remember { mutableStateOf(Offset.Zero) }

    if (themeKey != lastCommittedKey) {
        lastCommittedKey = themeKey
        val bmp = pendingSnapshot
        if (bmp != null) {
            pendingSnapshot = null
            activeSnapshot = bmp
            activeOrigin = pendingOrigin
            activeMaxRadius = pendingMaxRadius
        }
    }

    LaunchedEffect(activeSnapshot) {
        if (activeSnapshot == null) return@LaunchedEffect
        try {
            revealRadius.snapTo(0f)
            revealRadius.animateTo(
                targetValue = activeMaxRadius,
                animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing),
            )
        } finally {
            activeSnapshot = null
            revealRadius.snapTo(0f)
        }
    }

    val controller = remember(view) {
        ThemeRevealController { originInWindow, onSwitchTheme ->
            if (activeSnapshot == null && view.width > 0 && view.height > 0) {
                val captured = runCatching { view.drawToBitmap(Bitmap.Config.ARGB_8888) }.getOrNull()
                if (captured != null) {
                    val width = view.width.toFloat()
                    val height = view.height.toFloat()
                    val localOrigin = Offset(
                        x = (originInWindow.x - hostPositionInWindow.x).coerceIn(0f, width),
                        y = (originInWindow.y - hostPositionInWindow.y).coerceIn(0f, height),
                    )
                    pendingSnapshot = captured.asImageBitmap()
                    pendingOrigin = localOrigin
                    pendingMaxRadius = maxOf(
                        hypot(localOrigin.x, localOrigin.y),
                        hypot(width - localOrigin.x, localOrigin.y),
                        hypot(localOrigin.x, height - localOrigin.y),
                        hypot(width - localOrigin.x, height - localOrigin.y),
                    )
                }
            }
            onSwitchTheme()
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

        activeSnapshot?.let { bmp ->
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
                            addOval(Rect(center = activeOrigin, radius = radius))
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
