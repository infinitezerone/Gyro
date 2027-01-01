package dev.gyro.core.designsystem.component.overlay
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.RichTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import kotlinx.coroutines.launch

/** Tap-to-expand anchored explainer bubble icon (for in-place clarification of 1-2 sentences of jargon). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GyroInfoTooltipIcon(
    text: String,
    modifier: Modifier = Modifier,
    iconSize: Dp = 16.dp,
    touchTargetSize: Dp = 28.dp,
    tint: Color = GyroColors.TextMuted,
) {
    val tooltipState = rememberTooltipState(isPersistent = true)
    val coroutineScope = rememberCoroutineScope()

    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = {
            RichTooltip(
                shape = GyroShapes.Group,
                colors = TooltipDefaults.richTooltipColors(
                    containerColor = GyroColors.PanelCardElevated,
                    contentColor = GyroColors.TextPrimary,
                ),
            ) {
                Text(
                    text = text,
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextPrimary,
                )
            }
        },
        state = tooltipState,
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .size(touchTargetSize)
                .clip(CircleShape)
                .clickable(
                    role = Role.Button,
                    onClickLabel = stringResource(R.string.action_more_info),
                    onClick = {
                        coroutineScope.launch {
                            if (tooltipState.isVisible) {
                                tooltipState.dismiss()
                            } else {
                                tooltipState.show()
                            }
                        }
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = GyroIcons.Info,
                contentDescription = stringResource(R.string.action_more_info),
                tint = tint,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}
