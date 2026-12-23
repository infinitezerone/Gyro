package dev.gyro.feature.player.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.model.AiSubtitleSessionState
import dev.gyro.core.model.LiveSubtitleCue
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_BORDER_SIZE_DEFAULT
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE

internal data class AiSubtitleVisualStyle(
    val scale: Double = 1.0,
    val textColorHex: String = SUBTITLE_COLOR_WHITE,
    val backColorHex: String = SUBTITLE_BACK_COLOR_TRANSPARENT,
    val borderSize: Double = SUBTITLE_BORDER_SIZE_DEFAULT,
    val positionPercent: Long = 100L,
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

/**
 * 解析双语/单语字幕槽位文本：
 * 开启双语且开启翻译时，原文固定在次行槽位，译文到达后填入主行槽位，
 * 避免“原文先大字居中、译文到来后突然缩小下跳”的排版跳动。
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

internal fun computeAiSubtitleBottomPaddingDp(
    showControls: Boolean,
    isLandscape: Boolean,
    positionPercent: Long,
): Int {
    if (showControls) {
        return if (isLandscape) 124 else 132
    }
    val base = if (isLandscape) 24 else 36
    val offset = ((100L - positionPercent.coerceIn(20L, 100L)) * 3L).toInt()
    return base + offset
}

/**
 * 播放器双语 AI 实时字幕叠加层（非交互，不拦截手势）。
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
) {
    val running = state as? AiSubtitleSessionState.Running
    if (running?.isNativeTrackMounted == true) return

    val activeCue = running?.activeCue
    val displayCue = activeCue ?: running?.recentCue
    val isLingering = activeCue == null && displayCue != null

    val lines = resolveOverlayDisplayLines(
        cue = displayCue,
        showBilingual = showBilingual,
        translationEnabled = translationEnabled,
    )
    val hasContent = lines.primaryText.isNotEmpty() || lines.secondaryText.isNotEmpty()

    val bottomPadding by animateDpAsState(
        targetValue = computeAiSubtitleBottomPaddingDp(
            showControls = showControls,
            isLandscape = isLandscape,
            positionPercent = visualStyle.positionPercent,
        ).dp,
        label = "aiSubtitleBottomPadding",
    )

    val scaleFactor = visualStyle.scale.coerceIn(0.6, 2.0).toFloat()
    val textColor = parseSubtitleHexColor(visualStyle.textColorHex, Color.White)
    val backColor = parseSubtitleHexColor(visualStyle.backColorHex, Color.Transparent)
    val borderSize = visualStyle.borderSize.coerceIn(0.0, 6.0).toFloat()
    val hasExplicitBack = backColor.alpha > 0.01f
    val containerColor = when {
        hasExplicitBack -> backColor
        borderSize < 0.5f -> Color.Black.copy(alpha = 0.36f)
        else -> Color.Transparent
    }
    val textShadow = if (hasExplicitBack) {
        null
    } else {
        val blur = (borderSize * 2.2f).coerceIn(2.5f, 10f)
        Shadow(
            color = Color.Black.copy(alpha = 0.92f),
            offset = Offset(0f, 1.5f),
            blurRadius = blur,
        )
    }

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
        visible = hasContent,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(bottom = bottomPadding),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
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
                        horizontal = if (containerColor.alpha > 0.01f) 12.dp else 4.dp,
                        vertical = if (containerColor.alpha > 0.01f) 6.dp else 2.dp,
                    )
                    .animateContentSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (lines.primaryText.isNotEmpty()) {
                    Text(
                        text = lines.primaryText,
                        style = primaryStyle,
                    )
                }
                if (lines.secondaryText.isNotEmpty()) {
                    Text(
                        text = lines.secondaryText,
                        style = secondaryStyle,
                    )
                }
            }
        }
    }
}
