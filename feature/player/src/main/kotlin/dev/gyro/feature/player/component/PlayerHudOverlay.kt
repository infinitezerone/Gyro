package dev.gyro.feature.player.component

import android.graphics.BlurMaskFilter
import android.graphics.Paint as AndroidPaint
import dev.gyro.core.common.time.GyroClock
import dev.gyro.feature.player.PlayerScrubState
import dev.gyro.feature.player.PlayerWindowLayout
import dev.gyro.feature.player.gesture.DoubleTapSide
import dev.gyro.feature.player.gesture.GestureHudState
import dev.gyro.feature.player.gesture.GestureHudStateHolder
import dev.gyro.feature.player.rememberPlayerWindowLayout

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import dev.gyro.core.designsystem.theme.GyroMotion
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroPlayer
import dev.gyro.core.model.PlaybackSpeed
import dev.gyro.core.model.time.formatDuration
import dev.gyro.core.designsystem.icon.GyroIcons

private val LevelHudWidth = 168.dp
private val LevelHudExpandedHeight = 34.dp
private val LevelHudCompactHeight = 8.dp
internal const val LEVEL_HUD_COLLAPSE_DELAY_MS = 600L

internal enum class LevelHudKind { NONE, BRIGHTNESS, VOLUME }

internal data class LevelHudMorphState(
    val activeKind: LevelHudKind = LevelHudKind.NONE,
    val sessionStartMs: Long = 0L,
    val isCompact: Boolean = false
) {
    fun onHudUpdate(kind: LevelHudKind, nowMs: Long): LevelHudMorphState {
        if (kind == LevelHudKind.NONE) {
            // Keep isCompact during AnimatedVisibility exit fade-out so the pill never pops back open.
            return if (activeKind == LevelHudKind.NONE) this else copy(activeKind = LevelHudKind.NONE)
        }
        if (kind != activeKind) {
            return LevelHudMorphState(
                activeKind = kind,
                sessionStartMs = nowMs,
                isCompact = false
            )
        }
        val elapsedMs = (nowMs - sessionStartMs).coerceAtLeast(0L)
        val shouldCollapse = isCompact || elapsedMs >= LEVEL_HUD_COLLAPSE_DELAY_MS
        return if (shouldCollapse == isCompact) this else copy(isCompact = shouldCollapse)
    }
}

/**
 * Clean, lightweight HUD overlay:
 * 1. Top-center scrub time preview while dragging the progress bar（屏幕正上方统一时间预览）.
 * 2. Center floating capsule slider for Volume & Brightness（居中呈现，避开顶/底栏）.
 * 3. Top-center floating pill for 2.0x playback speed.
 * 4. YouTube-style side jump pills for Double-Tap.
 * Note: Seeking HUD directly reuses the bottom progress bar in PlayerControlsOverlay.
 */
@Composable
fun BoxScope.PlayerHudOverlay(
    hud: GestureHudStateHolder,
    scrubState: PlayerScrubState,
    durationMs: () -> Long,
    modifier: Modifier = Modifier,
    windowLayout: PlayerWindowLayout = rememberPlayerWindowLayout(),
    clock: GyroClock = GyroClock.System,
) {
    val hudState = hud.current
    val effectiveIsLandscape = windowLayout.isLandscape
    val landscapeHorizontalInset = windowLayout.landscapeHorizontalInset

    Box(modifier = modifier.fillMaxSize()) {
        // 0. Top-Center Scrub & Double-Tap Seek Time Preview（拖拽进度条、屏幕横滑或双击快进/快退，统一在顶部居中显示目标时间）
        // 顶部时间只跟随 scrub 或 DoubleTap HUD 的生命周期，避免出现两套时间提示。
        val doubleTapState = hudState as? GestureHudState.DoubleTap
        val isSeeking = scrubState.isActive && !scrubState.isPreciseSeeking
        val isDoubleTapSeeking = doubleTapState != null && doubleTapState.targetMs >= 0L && !scrubState.isPreciseSeeking
        val total = durationMs()
        val currentPreviewMs: Long? = when {
            isSeeking && total > 0L -> (scrubState.fraction * total).toLong().coerceIn(0L, total)
            isDoubleTapSeeking && total > 0L -> doubleTapState.targetMs.coerceIn(0L, total)
            else -> null
        }
        var lastPreviewMs by remember { mutableLongStateOf(0L) }
        if (currentPreviewMs != null) {
            lastPreviewMs = currentPreviewMs
        }

        AnimatedVisibility(
            visible = currentPreviewMs != null,
            enter = fadeIn(animationSpec = tween(100)),
            exit = fadeOut(animationSpec = tween(200)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .displayCutoutPadding()
                .statusBarsPadding()
                .padding(top = if (effectiveIsLandscape) 24.dp else 64.dp)
        ) {
            if (total > 0L) {
                ScrubTimePreview(
                    targetMs = lastPreviewMs,
                    totalMs = total
                )
            }
        }

        // 1. 屏幕正上方两段式形态收窄药丸（音量 / 亮度 HUD：初现为纯白一体胶囊带图标，固定时间后收窄成 8dp 极细白条）
        var lastLevelHud by remember { mutableStateOf<GestureHudState?>(null) }
        var levelMorphState by remember { mutableStateOf(LevelHudMorphState()) }
        val currentLevelKind = when (hudState) {
            is GestureHudState.Brightness -> LevelHudKind.BRIGHTNESS
            is GestureHudState.Volume -> LevelHudKind.VOLUME
            else -> LevelHudKind.NONE
        }
        if (currentLevelKind != LevelHudKind.NONE) {
            lastLevelHud = hudState
        }
        SideEffect {
            val next = levelMorphState.onHudUpdate(
                kind = currentLevelKind,
                nowMs = clock.uptimeMs()
            )
            if (next != levelMorphState) {
                levelMorphState = next
            }
        }
        LaunchedEffect(currentLevelKind) {
            if (currentLevelKind != LevelHudKind.NONE) {
                delay(LEVEL_HUD_COLLAPSE_DELAY_MS)
                val next = levelMorphState.onHudUpdate(
                    kind = currentLevelKind,
                    nowMs = clock.uptimeMs()
                )
                if (next != levelMorphState) {
                    levelMorphState = next
                }
            }
        }

        AnimatedVisibility(
            visible = currentLevelKind != LevelHudKind.NONE,
            enter = fadeIn(animationSpec = tween(150)) + slideInVertically(animationSpec = tween(150)) { -it / 2 },
            exit = fadeOut(animationSpec = tween(250)) + slideOutVertically(animationSpec = tween(200)) { -it / 2 },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .displayCutoutPadding()
                .statusBarsPadding()
                .padding(top = if (effectiveIsLandscape) 24.dp else 64.dp)
                .testTag("player_hud_level_pill")
        ) {
            when (val displayHud = lastLevelHud) {
                is GestureHudState.Brightness -> {
                    TopFillPillHud(
                        icon = GyroIcons.Brightness,
                        contentDescription = stringResource(R.string.cd_brightness),
                        ratio = displayHud.brightnessRatio,
                        isCompact = levelMorphState.isCompact
                    )
                }
                is GestureHudState.Volume -> {
                    val icon = when {
                        displayHud.percent <= 0 -> GyroIcons.VolumeMute
                        displayHud.percent <= 50 -> GyroIcons.VolumeLow
                        else -> GyroIcons.VolumeHigh
                    }
                    TopFillPillHud(
                        icon = icon,
                        contentDescription = stringResource(R.string.cd_volume),
                        ratio = displayHud.volumeRatio,
                        isCompact = levelMorphState.isCompact
                    )
                }
                else -> Unit
            }
        }

        // 2. Top-Center Speed Boost Capsule (Long-press 2.0x)
        AnimatedVisibility(
            visible = hudState is GestureHudState.Speed,
            enter = fadeIn(animationSpec = tween(150)) + slideInVertically(animationSpec = tween(150)) { -it / 2 },
            exit = fadeOut(animationSpec = tween(300)) + slideOutVertically(animationSpec = tween(300)) { -it / 2 },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .displayCutoutPadding()
                .statusBarsPadding()
                .padding(top = if (effectiveIsLandscape) 24.dp else 64.dp)
        ) {
            val speedState = hudState as? GestureHudState.Speed
            if (speedState != null) {
                val speedLabel = PlaybackSpeed.format(speedState.speed).removeSuffix(".0")
                Box(
                    modifier = Modifier
                        .height(34.dp)
                        .exteriorPillShadow()
                        .clip(CircleShape)
                        .background(GyroPlayer.Tokens.hudFill)
                        .border(0.5.dp, GyroPlayer.Tokens.hudBorder, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.hud_speed_indicator, speedLabel),
                        modifier = Modifier.padding(horizontal = 14.dp),
                        style = TextStyle(
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    )
                }
            }
        }

        // 3. 现代极简双击快进/快退指示（参考 MiniBGM：无底座纯净设计 + 方向箭头微冲击 + 弹簧数字跳动）
        var lastDoubleTap by remember { mutableStateOf<GestureHudState.DoubleTap?>(null) }
        if (doubleTapState != null) {
            lastDoubleTap = doubleTapState
        }
        AnimatedVisibility(
            visible = doubleTapState != null,
            enter = fadeIn(tween(120)) + scaleIn(tween(160), initialScale = 0.85f),
            exit = fadeOut(tween(200)) + scaleOut(tween(200), targetScale = 0.9f),
            modifier = Modifier.fillMaxSize()
        ) {
            val displayDoubleTap = lastDoubleTap
            if (displayDoubleTap != null) {
                DoubleTapSeekIndicator(
                    state = displayDoubleTap,
                    effectiveIsLandscape = effectiveIsLandscape,
                    landscapeHorizontalInset = landscapeHorizontalInset
                )
            }
        }
    }
}

@Composable
private fun DoubleTapSeekIndicator(
    state: GestureHudState.DoubleTap,
    effectiveIsLandscape: Boolean,
    landscapeHorizontalInset: Dp,
    modifier: Modifier = Modifier
) {
    val isLeft = state.side == DoubleTapSide.LEFT
    var arrowOffsetDp by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(state.token) {
        arrowOffsetDp = if (isLeft) -5f else 5f
        delay(50)
        arrowOffsetDp = 0f
    }
    val animatedArrowOffset by animateFloatAsState(
        targetValue = arrowOffsetDp,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "DoubleTapArrowOffset"
    )

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = if (isLeft) Alignment.CenterStart else Alignment.CenterEnd
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = if (effectiveIsLandscape) {
                Modifier.padding(horizontal = landscapeHorizontalInset + 96.dp)
            } else {
                Modifier
                    .displayCutoutPadding()
                    .padding(horizontal = 52.dp)
            }
        ) {
            if (isLeft) {
                Icon(
                    imageVector = GyroIcons.ChevronRight,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier
                        .size(18.dp)
                        .offset { IntOffset(x = animatedArrowOffset.dp.roundToPx(), y = 0) }
                        .rotate(180f)
                )
            }
            AnimatedContent(
                targetState = state.seconds,
                transitionSpec = {
                    if (targetState > initialState) {
                        (
                            slideInVertically(
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMedium
                                ),
                                initialOffsetY = { it / 3 }
                            ) +
                                scaleIn(
                                    animationSpec = spring(
                                        dampingRatio = Spring.DampingRatioMediumBouncy,
                                        stiffness = Spring.StiffnessMedium
                                    ),
                                    initialScale = 0.72f
                                ) + fadeIn(tween(140))
                            ) togetherWith (
                            slideOutVertically(
                                animationSpec = tween(120),
                                targetOffsetY = { -it / 3 }
                            ) +
                                scaleOut(
                                    animationSpec = tween(120),
                                    targetScale = 1.2f
                                ) + fadeOut(tween(120))
                            )
                    } else {
                        (
                            scaleIn(
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioMediumBouncy,
                                    stiffness = Spring.StiffnessMedium
                                ),
                                initialScale = 0.8f
                            ) + fadeIn(tween(140))
                            ) togetherWith (
                            scaleOut(animationSpec = tween(120), targetScale = 1.1f) + fadeOut(tween(120))
                            )
                    }
                },
                label = "DoubleTapSecondsAnimation"
            ) { targetSeconds ->
                Text(
                    text = stringResource(R.string.hud_double_tap_seconds, targetSeconds),
                    style = TextStyle(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        fontFeatureSettings = "tnum",
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.55f),
                            offset = Offset(0f, 1f),
                            blurRadius = 4f
                        )
                    )
                )
            }
            if (!isLeft) {
                Icon(
                    imageVector = GyroIcons.ChevronRight,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier
                        .size(18.dp)
                        .offset { IntOffset(x = animatedArrowOffset.dp.roundToPx(), y = 0) }
                )
            }
        }
    }
}

/**
 * 屏幕正上方拖拽进度时间预览（纯净大字无胶囊，一眼看清，视野开阔通透）
 */
@Composable
private fun ScrubTimePreview(
    targetMs: Long,
    totalMs: Long
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Text(
            text = formatDuration(targetMs, padHours = true),
            style = TextStyle(
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                fontFeatureSettings = "tnum",
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.90f),
                    blurRadius = 12f
                )
            )
        )
        Text(
            text = " / " + formatDuration(totalMs, padHours = true),
            style = TextStyle(
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White.copy(alpha = 0.70f),
                fontFeatureSettings = "tnum",
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.90f),
                    blurRadius = 12f
                )
            )
        )
    }
}

/**
 * 屏幕正上方一体式纯白填充药丸 HUD (TopFillPillHud)：
 * 整颗药丸直接从左到右做纯白实心填充，利用像素级裁剪让图标在白底上自动反转为深墨色；
 * 持续调节时平滑收窄为极细纯白胶囊条并淡出图标，减少观影遮挡。
 */
@Composable
internal fun TopFillPillHud(
    icon: ImageVector,
    contentDescription: String,
    ratio: Float,
    modifier: Modifier = Modifier,
    isCompact: Boolean = false
) {
    val clampedRatio = ratio.coerceIn(0f, 1f)
    val animatedRatio by animateFloatAsState(
        targetValue = clampedRatio,
        animationSpec = GyroMotion.fastEffectsFloatSpec,
        label = "hudRatio"
    )
    val animatedHeight by animateDpAsState(
        targetValue = if (isCompact) LevelHudCompactHeight else LevelHudExpandedHeight,
        animationSpec = GyroMotion.defaultSpatialSpec(),
        label = "hudHeight"
    )
    val iconAlpha by animateFloatAsState(
        targetValue = if (isCompact) 0f else 1f,
        animationSpec = tween(durationMillis = 180),
        label = "hudIconAlpha"
    )
    val a11yDescription = "$contentDescription ${(clampedRatio * 100f).roundToInt()}%"

    Box(
        modifier = modifier
            .width(LevelHudWidth)
            .height(LevelHudExpandedHeight)
            .semantics(mergeDescendants = true) {
                this.contentDescription = a11yDescription
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(animatedHeight)
                .exteriorPillShadow()
                .clip(CircleShape)
                .background(GyroPlayer.Tokens.hudFill)
        ) {
            if (iconAlpha > 0.01f) {
                PillHudIconOverlay(
                    icon = icon,
                    tint = Color.White,
                    alpha = iconAlpha
                )
            }

            // 填充与反色层：按比例裁剪为纯白实心，内部的深墨色图标随进度条扫过自动无缝反色
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clearAndSetSemantics {}
                    .drawWithContent {
                        val fillWidth = size.width * animatedRatio
                        if (fillWidth > 0f) {
                            clipRect(right = fillWidth) {
                                this@drawWithContent.drawContent()
                            }
                        }
                    }
                    .background(Color.White)
            ) {
                if (iconAlpha > 0.01f) {
                    PillHudIconOverlay(
                        icon = icon,
                        tint = GyroPlayer.Tokens.hudInvertedInk,
                        alpha = iconAlpha
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .border(0.5.dp, GyroPlayer.Tokens.hudBorder, CircleShape)
            )
        }
    }
}

private fun Modifier.exteriorPillShadow(
    blurRadius: Dp = 10.dp,
    offsetY: Dp = 2.dp,
    color: Color = Color.Black.copy(alpha = 0.24f)
): Modifier = drawWithCache {
    val radius = size.height / 2f
    val cornerRadius = CornerRadius(radius, radius)
    val pillPath = Path().apply {
        addRoundRect(RoundRect(Rect(Offset.Zero, size), cornerRadius))
    }
    val blurPx = blurRadius.toPx()
    val offsetYPx = offsetY.toPx()
    // 模糊阴影只能落在平台 Paint 上（Compose 的 Paint 没有 maskFilter），
    // 因此这里直接用框架 Paint 绘制，不再走 asFrameworkPaint 转换。
    val shadowColorArgb = color.toArgb()
    val shadowPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
        // 显式 this：不加会被解析成外层 Composable 参数里的 val color。
        this.color = shadowColorArgb
        if (blurPx > 0f) {
            maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
        }
    }
    onDrawBehind {
        clipPath(pillPath, clipOp = ClipOp.Difference) {
            drawIntoCanvas { canvas ->
                canvas.nativeCanvas.drawRoundRect(
                    0f,
                    offsetYPx,
                    size.width,
                    size.height + offsetYPx,
                    radius,
                    radius,
                    shadowPaint
                )
            }
        }
    }
}

@Composable
private fun PillHudIconOverlay(
    icon: ImageVector,
    tint: Color,
    alpha: Float
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 12.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier
                .requiredSize(18.dp)
                .graphicsLayer {
                    this.alpha = alpha
                    val scale = 0.72f + 0.28f * alpha
                    scaleX = scale
                    scaleY = scale
                }
        )
    }
}
