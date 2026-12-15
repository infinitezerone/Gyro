package dev.gyro.feature.player.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.model.AiSubtitleSessionState

/**
 * 播放器双语 AI 实时字幕叠加层（非交互，不拦截手势）。
 */
@Composable
internal fun AiLiveSubtitleOverlay(
    state: AiSubtitleSessionState,
    showBilingual: Boolean,
    modifier: Modifier = Modifier,
) {
    val running = state as? AiSubtitleSessionState.Running
    if (running?.isNativeTrackMounted == true) return
    val activeCue = running?.activeCue
    val original = activeCue?.originalText?.trim().orEmpty()
    val translated = activeCue?.translatedText?.trim().orEmpty()
    val hasContent = original.isNotEmpty() || translated.isNotEmpty()

    AnimatedVisibility(
        visible = hasContent,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier.fillMaxWidth(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .background(
                        color = Color.Black.copy(alpha = 0.68f),
                        shape = RoundedCornerShape(10.dp),
                    )
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (showBilingual && translated.isNotEmpty() && original.isNotEmpty()) {
                    Text(
                        text = translated,
                        color = Color.White,
                        fontSize = 18.sp,
                        lineHeight = 23.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = original,
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        textAlign = TextAlign.Center,
                    )
                } else {
                    Text(
                        text = translated.ifEmpty { original },
                        color = Color.White,
                        fontSize = 18.sp,
                        lineHeight = 23.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}
