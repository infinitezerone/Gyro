package dev.gyro.core.designsystem.component.control
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.theme.GyroColors

enum class GyroButtonStyle {
    Primary,
    Tonal,
    Outlined,
    Destructive,
}

/** Unified full-capsule button: [CircleShape] radius + [expressivePress] physical shrink feel, replacing scattered native Material3 buttons. */
@Composable
fun GyroButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: GyroButtonStyle = GyroButtonStyle.Primary,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    height: Dp = 44.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp),
) {
    val interactionSource = remember { MutableInteractionSource() }
    val containerColor = when (style) {
        GyroButtonStyle.Primary -> GyroColors.Primary
        GyroButtonStyle.Tonal -> GyroColors.Primary.copy(alpha = 0.14f)
        GyroButtonStyle.Outlined -> Color.Transparent
        GyroButtonStyle.Destructive -> GyroColors.Error.copy(alpha = 0.14f)
    }
    val contentColor = when (style) {
        GyroButtonStyle.Primary -> GyroColors.OnPrimary
        GyroButtonStyle.Tonal -> GyroColors.PrimaryLight
        GyroButtonStyle.Outlined -> GyroColors.PrimaryLight
        GyroButtonStyle.Destructive -> GyroColors.Error
    }
    val border: BorderStroke? = when (style) {
        GyroButtonStyle.Outlined -> BorderStroke(1.dp, GyroColors.PanelBorder)
        else -> null
    }

    Row(
        modifier = modifier
            .height(height)
            .alpha(if (enabled) 1f else 0.45f)
            .expressivePress(
                interactionSource = interactionSource,
                pressedScale = 0.96f,
                enabled = enabled,
            )
            .clip(CircleShape)
            .background(containerColor)
            .then(if (border != null) Modifier.border(border, CircleShape) else Modifier)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Text(
            text = text,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
