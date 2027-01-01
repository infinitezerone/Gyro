package dev.gyro.feature.player.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.theme.GyroPlayer

/**
 * Inline two-endpoint action row of the frame-by-frame gallery: `[start] [end] [clear]`.
 *
 * Shares a row with the bottom timecode; the same compact capsule is used by A-B loop, intro and outro.
 */
@Composable
internal fun GalleryRangeActionRow(
    startText: String,
    startActive: Boolean,
    onSetStart: () -> Unit,
    endText: String,
    endActive: Boolean,
    onSetEnd: () -> Unit,
    accent: Color,
    modifier: Modifier = Modifier,
    clearLabel: String? = null,
    onClear: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GalleryRangeChip(
            label = startText,
            active = startActive,
            accent = accent,
            onClick = onSetStart,
        )
        GalleryRangeChip(
            label = endText,
            active = endActive,
            accent = accent,
            onClick = onSetEnd,
        )
        if (clearLabel != null && onClear != null) {
            Box(
                modifier = Modifier
                    .heightIn(min = 40.dp)
                    .clickable(role = Role.Button, onClick = onClear)
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = clearLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = GyroPlayer.Tokens.inkSecondary,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

/** Single endpoint capsule: shows guidance like 'Set A' when unset, and the time highlighted once set. */
@Composable
private fun GalleryRangeChip(
    label: String,
    active: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    val tokens = GyroPlayer.Tokens
    val containerColor by animateColorAsState(
        targetValue = if (active) accent.copy(alpha = 0.22f) else tokens.hudFill,
        animationSpec = tween(140),
        label = "chip_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (active) accent else tokens.hudBorder,
        animationSpec = tween(140),
        label = "chip_border",
    )
    val textColor by animateColorAsState(
        targetValue = if (active) accent else tokens.ink,
        animationSpec = tween(140),
        label = "chip_text",
    )

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
        border = BorderStroke(width = 0.5.dp, color = borderColor),
        modifier = Modifier.heightIn(min = 40.dp),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = TextStyle(
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = textColor,
                    fontFeatureSettings = "tnum",
                ),
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
