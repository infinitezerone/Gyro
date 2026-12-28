package dev.gyro.core.designsystem.component.chrome

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.IntSize
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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

private const val REVEAL_DURATION_MS = 450

/** 羽化带占半径的比例，与 Telegram ThemeRevealView.SOFT_EDGE 一致。 */
private const val SOFT_EDGE = 0.4f

/**
 * Telegram 风格圆形扩散主题切换宿主，低成本实现：
 * - 旧主题录进 [rememberGraphicsLayer] 直接复用绘制，不转 Bitmap、不做 GPU 回读；
 * - 遮罩是固定比例的径向渐变 Brush（贴图采样），不用 AGSL 逐像素计算；
 * - 半径 [Animatable] 只在绘制阶段读取，每帧只失效绘制，不重组、不布局。
 * 主题切换引发的整树重组发生在遮罩之下，用户看不见那一帧。
 */
@Suppress("UNUSED_PARAMETER") // themeKey 保留 API 兼容，动画方向由 isDark 推导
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
    val radius = remember { Animatable(0f) }
    val layerPaint = remember { Paint() }

    var capturing by remember { mutableStateOf(false) }
    // 绘制阶段完成录制/首帧后 complete，协程侧 await；不用状态计数，
    // 避免在绘制阶段写状态引发额外失效。
    var frameSignal by remember { mutableStateOf<CompletableDeferred<Unit>?>(null) }
    var overlayVisible by remember { mutableStateOf(false) }
    var contracting by remember { mutableStateOf(false) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var hostPositionInWindow by remember { mutableStateOf(Offset.Zero) }
    var hostSize by remember { mutableStateOf(IntSize.Zero) }

    val controller = remember(scope) {
        ThemeRevealController { originInWindow, onSwitchTheme ->
            if (overlayVisible || capturing || hostSize.width <= 0 || hostSize.height <= 0) {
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
            // 切深色：新主题从点扩散（擦除旧主题圆内）；切浅色：旧主题收缩回点。
            val toLight = currentIsDark
            scope.launch {
                // 确定性等待：录制在绘制阶段完成后 frameSignal 才 complete，
                // 等它再盖遮罩，不靠猜帧数。
                val recorded = CompletableDeferred<Unit>()
                frameSignal = recorded
                capturing = true
                // 超时兜底：切后台等场景绘制可能不发生，不能让 capturing 永久卡住。
                withTimeoutOrNull(500L) { recorded.await() }
                capturing = false
                origin = localOrigin
                contracting = toLight
                radius.snapTo(if (toLight) coverRadius else 0f)
                overlayVisible = true
                onSwitchTheme()
                // 等新主题完成一帧绘制再起动画，避免重组帧和动画首帧撞在一起。
                val firstFrame = CompletableDeferred<Unit>()
                frameSignal = firstFrame
                withTimeoutOrNull(500L) { firstFrame.await() }
                radius.animateTo(
                    targetValue = if (toLight) 0f else coverRadius,
                    animationSpec = tween(REVEAL_DURATION_MS, easing = FastOutSlowInEasing),
                )
                overlayVisible = false
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { coords ->
                hostPositionInWindow = coords.positionInWindow()
                hostSize = coords.size
            }
            .drawWithContent {
                drawContent()
                if (capturing) {
                    snapshotLayer.record { this@drawWithContent.drawContent() }
                }
                frameSignal?.complete(Unit)
                if (overlayVisible) {
                    val r = radius.value
                    if (r > 1f || !contracting) {
                        drawContext.canvas.saveLayer(Rect(Offset.Zero, size), layerPaint)
                        drawLayer(snapshotLayer)
                        if (r > 1f) {
                            drawRect(
                                brush = Brush.radialGradient(
                                    colorStops = arrayOf(
                                        0f to Color.Black,
                                        (1f - SOFT_EDGE) to Color.Black,
                                        1f to Color.Transparent,
                                    ),
                                    center = origin,
                                    radius = r,
                                ),
                                blendMode = if (contracting) BlendMode.DstIn else BlendMode.DstOut,
                            )
                        }
                        drawContext.canvas.restore()
                    }
                }
            },
    ) {
        CompositionLocalProvider(LocalThemeRevealController provides controller) {
            content()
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
