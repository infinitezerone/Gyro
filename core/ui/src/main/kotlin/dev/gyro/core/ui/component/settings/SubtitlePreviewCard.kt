package dev.gyro.core.ui.component.settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_BORDER_SIZE_DEFAULT
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.designsystem.component.overlay.parseGyroHexColor

/**
 * Subtitle style preview card: dark backdrop + sample CJK/Latin text rendered from the parameters.
 *
 * Stroke uses the same solid outline as libass (bottom Stroke plus top fill layered), not blurred shadows --
 * shared by the player sheet and global settings so both previews match.
 */
@Composable
fun SubtitlePreviewCard(
    fontScale: Double,
    subPos: Long,
    modifier: Modifier = Modifier,
    textColorHex: String = SUBTITLE_COLOR_WHITE,
    borderSize: Double = SUBTITLE_BORDER_SIZE_DEFAULT,
    backColorHex: String = SUBTITLE_BACK_COLOR_TRANSPARENT,
    frameAspectRatio: Float = 16f / 9f,
) {
    val bottomPaddingDp = ((100L - subPos).coerceIn(0L, 20L) * 3.2f + 10f).dp
    val textColor = parseGyroHexColor(textColorHex, Color.White)
    val backColor = parseGyroHexColor(backColorHex, Color.Transparent)
    // libass expands borderSize outward; Stroke centers the path, so width must be 2x to align visually.
    val outlineWidthPx = with(LocalDensity.current) {
        (borderSize * 2f).coerceIn(0.0, 12.0).dp.toPx()
    }

    Surface(
        shape = GyroShapes.Card,
        color = Color.Black,
        border = BorderStroke(GyroDimens.HairlineBorder, GyroColors.PanelDivider),
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(frameAspectRatio),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF2B303A),
                            Color(0xFF1A1D24),
                            Color(0xFF0E1014),
                        ),
                    ),
                )
                .padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .padding(bottom = bottomPaddingDp)
                    .background(backColor, RoundedCornerShape(4.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                OutlinedText(
                    text = stringResource(R.string.sub_preview_sample_cn),
                    fill = textColor,
                    outlineWidthPx = outlineWidthPx,
                    fontSize = (12.5 * fontScale).coerceIn(10.0, 20.0).sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(modifier = Modifier.height(2.dp))
                OutlinedText(
                    text = stringResource(R.string.sub_preview_sample_en),
                    fill = textColor.copy(alpha = 0.85f),
                    outlineWidthPx = outlineWidthPx,
                    fontSize = (9.5 * fontScale).coerceIn(8.0, 16.0).sp,
                )
            }
        }
    }
}

@Composable
private fun OutlinedText(
    text: String,
    fill: Color,
    outlineWidthPx: Float,
    fontSize: TextUnit,
    fontWeight: FontWeight = FontWeight.Normal,
) {
    val style = TextStyle(fontSize = fontSize, fontWeight = fontWeight)
    Box {
        if (outlineWidthPx >= 0.5f) {
            Text(
                text = text,
                color = Color.Black,
                style = style.copy(
                    drawStyle = Stroke(
                        width = outlineWidthPx,
                        miter = 4f,
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    )
                ),
            )
        }
        Text(text = text, color = fill, style = style)
    }
}
