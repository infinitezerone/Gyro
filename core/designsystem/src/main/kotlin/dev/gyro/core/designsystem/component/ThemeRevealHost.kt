package dev.gyro.core.designsystem.component

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.IntSize
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import kotlinx.coroutines.launch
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

private val RevealEasing = CubicBezierEasing(0.4f, 0.0f, 0.2f, 1.0f)

/**
 * Telegram 风格全屏圆形扩散 / 收缩（Circular Reveal）主题切换宿主：
 * 切换前通过 GPU [rememberGraphicsLayer.toImageBitmap] 硬件读回已渲染像素作为静态快照，
 * 浅→深时从点击原点向外扩散（[BlendMode.Clear] 硬件挖圆），深→浅时向原点收缩，
 * 并在 [themeKey] 变化当次重组中同步挂载快照，消除首帧闪烁与主线程软件绘制卡顿。
 */
@Composable
fun GyroThemeRevealHost(
    modifier: Modifier = Modifier,
    themeKey: Any = Unit,
    isDark: Boolean = false,
    content: @Composable () -> Unit,
) {
    val snapshotLayer = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()

    var isCapturing by remember { mutableStateOf(false) }
    var pendingSnapshot by remember { mutableStateOf<ImageBitmap?>(null) }
    var pendingOrigin by remember { mutableStateOf(Offset.Zero) }
    var pendingMaxRadius by remember { mutableFloatStateOf(0f) }

    var activeSnapshot by remember { mutableStateOf<ImageBitmap?>(null) }
    var isContracting by remember { mutableStateOf(false) }
    var activeOrigin by remember { mutableStateOf(Offset.Zero) }
    var activeMaxRadius by remember { mutableFloatStateOf(0f) }
    val revealProgress = remember { Animatable(0f) }

    var lastCommittedKey by remember { mutableStateOf(themeKey) }
    var lastCommittedDark by remember { mutableStateOf(isDark) }
    var hostPositionInWindow by remember { mutableStateOf(Offset.Zero) }
    var hostSize by remember { mutableStateOf(IntSize.Zero) }
    val reusableClipPath = remember { Path() }

    if (themeKey != lastCommittedKey) {
        val contracting = lastCommittedDark && !isDark
        lastCommittedKey = themeKey
        lastCommittedDark = isDark
        val bmp = pendingSnapshot
        if (bmp != null) {
            pendingSnapshot = null
            activeSnapshot = bmp
            isContracting = contracting
            activeOrigin = pendingOrigin
            activeMaxRadius = pendingMaxRadius
        }
    }

    LaunchedEffect(activeSnapshot) {
        if (activeSnapshot == null) return@LaunchedEffect
        try {
            revealProgress.snapTo(0f)
            withFrameNanos { }
            revealProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 400, easing = RevealEasing),
            )
        } finally {
            activeSnapshot = null
            revealProgress.snapTo(0f)
        }
    }

    val controller = remember(scope) {
        ThemeRevealController { originInWindow, onSwitchTheme ->
            if (activeSnapshot == null && !isCapturing && hostSize.width > 0 && hostSize.height > 0) {
                val width = hostSize.width.toFloat()
                val height = hostSize.height.toFloat()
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
                isCapturing = true
                scope.launch {
                    val captured = runCatching { snapshotLayer.toImageBitmap() }.getOrNull()
                    isCapturing = false
                    if (captured != null) {
                        pendingSnapshot = captured
                        pendingOrigin = localOrigin
                        pendingMaxRadius = maxRadius
                    }
                    onSwitchTheme()
                }
            } else {
                onSwitchTheme()
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                hostPositionInWindow = coords.positionInWindow()
                hostSize = coords.size
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    if (activeSnapshot == null) {
                        snapshotLayer.record {
                            this@drawWithContent.drawContent()
                        }
                        drawLayer(snapshotLayer)
                    } else {
                        drawContent()
                    }
                },
        ) {
            CompositionLocalProvider(LocalThemeRevealController provides controller) {
                content()
            }
        }

        activeSnapshot?.let { bmp ->
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        compositingStrategy = if (isContracting) {
                            CompositingStrategy.Auto
                        } else {
                            CompositingStrategy.Offscreen
                        }
                    }
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent()
                            }
                        }
                    },
            ) {
                val progress = revealProgress.value
                if (isContracting) {
                    val radius = activeMaxRadius * (1f - progress)
                    if (radius > 0f) {
                        reusableClipPath.rewind()
                        reusableClipPath.addOval(Rect(center = activeOrigin, radius = radius))
                        clipPath(reusableClipPath, clipOp = ClipOp.Intersect) {
                            drawImage(image = bmp)
                        }
                    }
                } else {
                    val radius = activeMaxRadius * progress
                    drawImage(image = bmp)
                    if (radius > 0f) {
                        drawCircle(
                            color = Color.Black,
                            radius = radius,
                            center = activeOrigin,
                            blendMode = BlendMode.Clear,
                        )
                    }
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
