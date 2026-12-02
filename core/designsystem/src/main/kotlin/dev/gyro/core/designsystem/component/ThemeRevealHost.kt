package dev.gyro.core.designsystem.component

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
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

private const val REVEAL_DURATION_MS = 400L

private const val HOLE_REVEAL_AGSL = """
uniform shader content;
uniform float2 origin;
uniform float radius;
half4 main(float2 fragCoord) {
    float d = distance(fragCoord, origin);
    float alpha = smoothstep(radius - 1.5, radius + 1.5, d);
    return content.eval(fragCoord) * alpha;
}
"""

/**
 * Telegram 风格原生 View 圆形扩散 / 收缩（Circular Reveal）主题切换宿主：
 * - 切换前通过 Compose GPU [rememberGraphicsLayer.toImageBitmap] 硬件读回旧画面像素；
 * - 主题重组当次同步向窗口根容器挂载原生 [ThemeRevealOverlayView]，保证新主题首帧零闪烁；
 * - 动画期完全脱离 Compose 渲染树，由原生 `ValueAnimator` + `BitmapShader`（收缩）/ AGSL 单 Pass 着色器（扩张）
 *   驱动，并在 Android 15+ 主动投票高刷新率（[View.REQUESTED_FRAME_RATE_CATEGORY_HIGH]）。
 */
@Composable
fun GyroThemeRevealHost(
    modifier: Modifier = Modifier,
    themeKey: Any = Unit,
    isDark: Boolean = false,
    content: @Composable () -> Unit,
) {
    val view = LocalView.current
    val snapshotLayer = rememberGraphicsLayer()
    val scope = rememberCoroutineScope()

    var isCapturing by remember { mutableStateOf(false) }
    var pendingBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var pendingOriginInWindow by remember { mutableStateOf(Offset.Zero) }
    var pendingMaxRadius by remember { mutableFloatStateOf(0f) }

    var activeOverlay by remember { mutableStateOf<ThemeRevealOverlayView?>(null) }
    var lastCommittedKey by remember { mutableStateOf(themeKey) }
    var lastCommittedDark by remember { mutableStateOf(isDark) }
    var hostPositionInWindow by remember { mutableStateOf(Offset.Zero) }
    var hostSize by remember { mutableStateOf(IntSize.Zero) }

    if (themeKey != lastCommittedKey) {
        val contracting = lastCommittedDark && !isDark
        lastCommittedKey = themeKey
        lastCommittedDark = isDark
        val bmp = pendingBitmap
        if (bmp != null) {
            pendingBitmap = null
            val hostGroup = view.rootView as? ViewGroup
            if (hostGroup != null) {
                val rootLocation = IntArray(2)
                hostGroup.getLocationInWindow(rootLocation)
                val originX = pendingOriginInWindow.x - rootLocation[0]
                val originY = pendingOriginInWindow.y - rootLocation[1]
                val offsetX = hostPositionInWindow.x - rootLocation[0]
                val offsetY = hostPositionInWindow.y - rootLocation[1]
                val overlay = ThemeRevealOverlayView(view.context).apply {
                    configure(
                        bitmap = bmp,
                        bitmapOffsetX = offsetX,
                        bitmapOffsetY = offsetY,
                        originX = originX,
                        originY = originY,
                        maxRadius = pendingMaxRadius,
                        isContracting = contracting,
                    )
                }
                hostGroup.addView(
                    overlay,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
                activeOverlay = overlay
            }
        }
    }

    LaunchedEffect(activeOverlay) {
        val overlay = activeOverlay ?: return@LaunchedEffect
        withFrameNanos { }
        overlay.startAnimation {
            overlay.cancelAndDetach()
            if (activeOverlay === overlay) {
                activeOverlay = null
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            activeOverlay?.cancelAndDetach()
            activeOverlay = null
        }
    }

    val controller = remember(scope) {
        ThemeRevealController { originInWindow, onSwitchTheme ->
            if (activeOverlay == null && !isCapturing && hostSize.width > 0 && hostSize.height > 0) {
                val width = hostSize.width.toFloat()
                val height = hostSize.height.toFloat()
                val localX = (originInWindow.x - hostPositionInWindow.x).coerceIn(0f, width)
                val localY = (originInWindow.y - hostPositionInWindow.y).coerceIn(0f, height)
                val maxRadius = maxOf(
                    hypot(localX, localY),
                    hypot(width - localX, localY),
                    hypot(localX, height - localY),
                    hypot(width - localX, height - localY),
                )
                isCapturing = true
                scope.launch {
                    val captured = runCatching { snapshotLayer.toImageBitmap().asAndroidBitmap() }.getOrNull()
                    isCapturing = false
                    if (captured != null) {
                        pendingBitmap = captured
                        pendingOriginInWindow = Offset(
                            x = hostPositionInWindow.x + localX,
                            y = hostPositionInWindow.y + localY,
                        )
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
            }
            .drawWithContent {
                if (activeOverlay == null) {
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
}

private class ThemeRevealOverlayView(context: Context) : View(context) {

    private val bitmapShaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val holeShaderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }
    private val shaderMatrix = Matrix()
    private val revealInterpolator = PathInterpolator(0.4f, 0f, 0.2f, 1f)

    private var snapshot: Bitmap? = null
    private var bitmapOffsetX = 0f
    private var bitmapOffsetY = 0f
    private var originX = 0f
    private var originY = 0f
    private var maxRadius = 0f
    private var isContracting = false
    private var progress = 0f
    private var animator: ValueAnimator? = null
    private var runtimeShader: RuntimeShader? = null

    init {
        setOnTouchListener { _, _ -> true }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            requestedFrameRate = REQUESTED_FRAME_RATE_CATEGORY_HIGH
        }
    }

    fun configure(
        bitmap: Bitmap,
        bitmapOffsetX: Float,
        bitmapOffsetY: Float,
        originX: Float,
        originY: Float,
        maxRadius: Float,
        isContracting: Boolean,
    ) {
        this.snapshot = bitmap
        this.bitmapOffsetX = bitmapOffsetX
        this.bitmapOffsetY = bitmapOffsetY
        this.originX = originX
        this.originY = originY
        this.maxRadius = maxRadius
        this.isContracting = isContracting
        this.progress = 0f

        val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            shaderMatrix.setTranslate(bitmapOffsetX, bitmapOffsetY)
            setLocalMatrix(shaderMatrix)
        }
        bitmapShaderPaint.shader = shader

        if (!isContracting && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val agsl = RuntimeShader(HOLE_REVEAL_AGSL).apply {
                setInputShader("content", shader)
                setFloatUniform("origin", originX, originY)
                setFloatUniform("radius", 0f)
            }
            runtimeShader = agsl
            holeShaderPaint.shader = agsl
            setLayerType(LAYER_TYPE_NONE, null)
        } else if (!isContracting) {
            runtimeShader = null
            setLayerType(LAYER_TYPE_HARDWARE, null)
        } else {
            runtimeShader = null
            setLayerType(LAYER_TYPE_NONE, null)
        }
    }

    fun startAnimation(onFinished: () -> Unit) {
        animator?.cancel()
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = REVEAL_DURATION_MS
            interpolator = revealInterpolator
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            addListener(
                object : AnimatorListenerAdapter() {
                    private var handled = false
                    override fun onAnimationEnd(animation: Animator) {
                        if (!handled) {
                            handled = true
                            onFinished()
                        }
                    }

                    override fun onAnimationCancel(animation: Animator) {
                        if (!handled) {
                            handled = true
                            onFinished()
                        }
                    }
                },
            )
        }
        animator = anim
        anim.start()
    }

    fun cancelAndDetach() {
        animator?.cancel()
        animator = null
        (parent as? ViewGroup)?.removeView(this)
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = snapshot ?: return
        if (isContracting) {
            val radius = maxRadius * (1f - progress)
            if (radius > 0f) {
                canvas.drawCircle(originX, originY, radius, bitmapShaderPaint)
            }
        } else {
            val radius = maxRadius * progress
            if (radius <= 0f) {
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bitmapShaderPaint)
                return
            }
            val agsl = runtimeShader
            if (agsl != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                agsl.setFloatUniform("radius", radius)
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), holeShaderPaint)
            } else {
                canvas.drawBitmap(bmp, bitmapOffsetX, bitmapOffsetY, null)
                canvas.drawCircle(originX, originY, radius, clearPaint)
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
