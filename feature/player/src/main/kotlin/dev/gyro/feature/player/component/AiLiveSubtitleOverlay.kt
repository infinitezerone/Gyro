package dev.gyro.feature.player.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.model.AI_SUBTITLE_DEFAULT_BACKDROP_HEX
import dev.gyro.core.model.AiSubtitleSessionState
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.core.model.SUBTITLE_BORDER_SIZE_DEFAULT
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE

internal data class AiSubtitleVisualStyle(
    val scale: Double = 1.0,
    val textColorHex: String = SUBTITLE_COLOR_WHITE,
    val backColorHex: String = AI_SUBTITLE_DEFAULT_BACKDROP_HEX,
    val borderSize: Double = SUBTITLE_BORDER_SIZE_DEFAULT,
    val positionPercent: Long = 100L,
    /** Whether to fall back to the default translucent black backing when no background color is set explicitly (enabled when following normal subtitles). */
    val useDefaultBackdrop: Boolean = true,
)

internal data class AiSubtitleDisplayLines(
    val primaryText: String,
    val secondaryText: String,
    val primaryIsTranslation: Boolean,
)

internal fun parseSubtitleHexColor(hex: String, fallback: Color): Color {
    val clean = hex.trim().removePrefix("#")
    val parsed = when (clean.length) {
        6 -> clean.toLongOrNull(16)?.or(0xFF000000L)
        8 -> clean.toLongOrNull(16)
        else -> null
    } ?: return fallback
    return Color(parsed.toInt())
}

internal fun resolveAiSubtitleContainerColor(
    backColor: Color,
    useDefaultBackdrop: Boolean,
): Color = when {
    backColor.alpha > 0.01f -> backColor
    useDefaultBackdrop -> parseSubtitleHexColor(AI_SUBTITLE_DEFAULT_BACKDROP_HEX, Color.Black)
    else -> Color.Transparent
}

/**
 * Resolves bilingual/monolingual subtitle slot text:
 * with bilingual and translation both on, source text stays in the secondary slot while the translation fills the primary slot once it arrives,
 * avoiding the layout jump of 'source centered large, then shrinking and dropping when the translation arrives'.
 */
internal fun resolveOverlayDisplayLines(
    cue: LiveSubtitleCue?,
    showBilingual: Boolean,
    translationEnabled: Boolean,
): AiSubtitleDisplayLines {
    val original = cue?.originalText?.trim().orEmpty()
    val translated = cue?.translatedText?.trim().orEmpty()
    return if (showBilingual && translationEnabled) {
        AiSubtitleDisplayLines(
            primaryText = translated,
            secondaryText = original,
            primaryIsTranslation = translated.isNotEmpty(),
        )
    } else {
        val single = translated.ifEmpty { original }
        AiSubtitleDisplayLines(
            primaryText = single,
            secondaryText = "",
            primaryIsTranslation = translated.isNotEmpty(),
        )
    }
}

internal const val AI_AVOID_NATIVE_SUBTITLE_DP = 72
internal const val AI_PORTRAIT_VIDEO_GAP_DP = 8
internal const val AI_PORTRAIT_BELOW_VIDEO_MIN_SPACE_DP = 88

internal fun computeAiSubtitleBottomPaddingDp(
    showControls: Boolean,
    isLandscape: Boolean,
    positionPercent: Long,
    avoidNativeSubtitle: Boolean = true,
    nativeSubtitleVisible: Boolean = false,
): Int {
    if (showControls) return if (isLandscape) 124 else 132
    val base = if (isLandscape) 24 else 36
    val offset = ((100L - positionPercent.coerceIn(20L, 100L)) * 3L).toInt()
    val avoidNative = if (avoidNativeSubtitle && nativeSubtitleVisible) {
        AI_AVOID_NATIVE_SUBTITLE_DP
    } else {
        0
    }
    return base + offset + avoidNative
}

internal fun canAnchorAiSubtitleBelowVideo(
    containerHeightDp: Float,
    videoBottomDp: Float?,
): Boolean = videoBottomDp != null &&
    containerHeightDp - videoBottomDp >= AI_PORTRAIT_BELOW_VIDEO_MIN_SPACE_DP

/**
 * Player AI live subtitle overlay.
 *
 * By default lets gestures pass through non-interactively; with free dragging on, it intercepts vertical drags only inside the subtitle area.
 */
@Composable
internal fun AiLiveSubtitleOverlay(
    state: AiSubtitleSessionState,
    showBilingual: Boolean,
    modifier: Modifier = Modifier,
    translationEnabled: Boolean = true,
    showControls: Boolean = false,
    isLandscape: Boolean = false,
    visualStyle: AiSubtitleVisualStyle = AiSubtitleVisualStyle(),
    visible: Boolean = true,
    nativeSubtitleVisible: Boolean = false,
    avoidNativeSubtitle: Boolean = true,
    freeDrag: Boolean = false,
    anchorFraction: Float? = null,
    portraitVideoBottomDp: Dp? = null,
    onAnchorFractionChanged: (Float?) -> Unit = {},
) {
    val running = state as? AiSubtitleSessionState.Running

    val activeCue = running?.activeCue
    val displayCue = activeCue ?: running?.recentCue
    val isLingering = activeCue == null && displayCue != null

    val lines = resolveOverlayDisplayLines(
        cue = displayCue,
        // When native subtitles already show the source text, the AI layer draws only the translation, avoiding duplicate source lines.
        showBilingual = showBilingual && !nativeSubtitleVisible,
        translationEnabled = translationEnabled,
    )
    val hasContent = lines.primaryText.isNotEmpty() || lines.secondaryText.isNotEmpty()

    val scaleFactor = visualStyle.scale.coerceIn(0.6, 2.0).toFloat()
    val textColor = parseSubtitleHexColor(visualStyle.textColorHex, Color.White)
    val backColor = parseSubtitleHexColor(visualStyle.backColorHex, Color.Transparent)
    val borderSize = visualStyle.borderSize.coerceIn(0.0, 6.0).toFloat()
    val containerColor = resolveAiSubtitleContainerColor(
        backColor = backColor,
        useDefaultBackdrop = visualStyle.useDefaultBackdrop,
    )
    val hasBackdrop = containerColor.alpha > 0.01f
    val blur = (borderSize * 2.2f).coerceIn(2.5f, 10f)
    val textShadow = Shadow(
        color = Color.Black.copy(alpha = 0.92f),
        offset = Offset(0f, 1.5f),
        blurRadius = blur,
    )

    val primaryStyle = TextStyle(
        color = textColor,
        fontSize = (18f * scaleFactor).sp,
        lineHeight = (23f * scaleFactor).sp,
        fontWeight = FontWeight.Medium,
        textAlign = TextAlign.Center,
        shadow = textShadow,
    )
    val secondaryStyle = TextStyle(
        color = textColor.copy(alpha = (textColor.alpha * 0.88f).coerceIn(0f, 1f)),
        fontSize = (14f * scaleFactor).sp,
        lineHeight = (19f * scaleFactor).sp,
        fontWeight = FontWeight.Normal,
        textAlign = TextAlign.Center,
        shadow = textShadow,
    )

    AnimatedVisibility(
        visible = hasContent && visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier.fillMaxSize(),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val containerHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
            var dragFraction by remember { mutableStateOf<Float?>(null) }
            var measuredTopPx by remember { mutableFloatStateOf(0f) }
            var measuredHeightPx by remember { mutableIntStateOf(0) }

            LaunchedEffect(freeDrag, anchorFraction) {
                if (!freeDrag || anchorFraction == null) dragFraction = null
            }

            val manualFraction = if (freeDrag) {
                (dragFraction ?: anchorFraction)?.coerceIn(0f, 1f)
            } else {
                null
            }
            val portraitBelowVideo = !isLandscape &&
                avoidNativeSubtitle &&
                portraitVideoBottomDp != null &&
                canAnchorAiSubtitleBelowVideo(
                    containerHeightDp = maxHeight.value,
                    videoBottomDp = portraitVideoBottomDp.value,
                )
            val topAnchored = manualFraction != null || portraitBelowVideo
            val targetTopPadding = when {
                manualFraction != null -> maxHeight * manualFraction
                portraitBelowVideo -> portraitVideoBottomDp + AI_PORTRAIT_VIDEO_GAP_DP.dp
                else -> 0.dp
            }
            val animatedTopPadding by animateDpAsState(
                targetValue = targetTopPadding,
                label = "aiSubtitleTopPadding",
            )
            val bottomPadding by animateDpAsState(
                targetValue = if (topAnchored) {
                    0.dp
                } else {
                    computeAiSubtitleBottomPaddingDp(
                        showControls = showControls,
                        isLandscape = isLandscape,
                        positionPercent = visualStyle.positionPercent,
                        avoidNativeSubtitle = avoidNativeSubtitle,
                        nativeSubtitleVisible = nativeSubtitleVisible,
                    ).dp
                },
                label = "aiSubtitleBottomPadding",
            )
            val effectiveTopPadding = if (manualFraction != null) targetTopPadding else animatedTopPadding

            Box(
                modifier = Modifier
                    .align(if (topAnchored) Alignment.TopCenter else Alignment.BottomCenter)
                    .then(
                        if (topAnchored) {
                            Modifier.padding(top = effectiveTopPadding)
                        } else {
                            Modifier.navigationBarsPadding().padding(bottom = bottomPadding)
                        },
                    )
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .then(
                        if (freeDrag) {
                            Modifier
                                .onGloballyPositioned { coords ->
                                    measuredTopPx = coords.positionInParent().y
                                    measuredHeightPx = coords.size.height
                                }
                                .pointerInput(freeDrag, containerHeightPx) {
                                    detectDragGestures(
                                        onDragStart = {
                                            val maxTop = (containerHeightPx - measuredHeightPx.toFloat())
                                                .coerceAtLeast(0f)
                                            val startTop = measuredTopPx.coerceIn(0f, maxTop)
                                            dragFraction = (startTop / containerHeightPx).coerceIn(0f, 1f)
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            val maxFraction = (
                                                (containerHeightPx - measuredHeightPx.toFloat()) /
                                                    containerHeightPx
                                                ).coerceIn(0f, 1f)
                                            val next = (
                                                (dragFraction ?: 0f) + dragAmount.y / containerHeightPx
                                                ).coerceIn(0f, maxFraction)
                                            dragFraction = next
                                        },
                                        onDragEnd = {
                                            dragFraction?.let(onAnchorFractionChanged)
                                        },
                                        onDragCancel = {
                                            dragFraction?.let(onAnchorFractionChanged)
                                        },
                                    )
                                }
                        } else {
                            Modifier
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 680.dp)
                        .alpha(if (isLingering) 0.92f else 1f)
                        .background(
                            color = containerColor,
                            shape = RoundedCornerShape(8.dp),
                        )
                        .padding(
                            horizontal = if (hasBackdrop) 12.dp else 4.dp,
                            vertical = if (hasBackdrop) 6.dp else 2.dp,
                        )
                        .animateContentSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (lines.primaryText.isNotEmpty()) {
                        AutoFitSingleLineText(
                            text = lines.primaryText,
                            style = primaryStyle,
                        )
                    }
                    if (lines.secondaryText.isNotEmpty()) {
                        AutoFitSingleLineText(
                            text = lines.secondaryText,
                            style = secondaryStyle,
                        )
                    }
                }
            }
        }
    }
}

private const val AI_AUTO_FIT_MIN_SCALE = 0.65f
private const val AI_AUTO_FIT_STEP = 0.04f

/**
 * Single-line subtitle layout: shrinks font size within the available width down to 65% of the base size;
 * only then truncates with an ellipsis, keeping every subtitle on exactly one line.
 */
@Composable
private fun AutoFitSingleLineText(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val maxWidthPx = constraints.maxWidth
        val measurer = rememberTextMeasurer()
        val fittedStyle = remember(text, style, maxWidthPx, measurer) {
            var scale = 1f
            var candidate = style
            while (true) {
                candidate = style.copy(
                    fontSize = style.fontSize * scale,
                    lineHeight = style.lineHeight * scale,
                )
                if (scale <= AI_AUTO_FIT_MIN_SCALE || maxWidthPx <= 0) break
                val measuredWidth = measurer.measure(
                    text = AnnotatedString(text),
                    style = candidate,
                    maxLines = 1,
                    softWrap = false,
                ).size.width
                if (measuredWidth <= maxWidthPx) break
                scale = (scale - AI_AUTO_FIT_STEP).coerceAtLeast(AI_AUTO_FIT_MIN_SCALE)
            }
            candidate
        }
        Text(
            text = text,
            style = fittedStyle,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
