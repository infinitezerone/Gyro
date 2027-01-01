package dev.gyro.core.designsystem.component.control
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.theme.GyroColors

/**
 * Modern micro-interaction circular action button (GyroCircleActionButton).
 *
 * Follows modern minimal design with natural lighting:
 * - 40dp visual disc, expanded to a >=48dp touch target via [minimumInteractiveComponentSize] (Fitts and accessibility);
 * - spring press feel ([expressivePress]) with 0.92f shrink and a smooth rebound free of ripple smudges;
 * - two-layer Gaussian diffuse shadow ([aquamorphicShadow]) that is soft and never a hard dark ring.
 */
@Composable
fun GyroCircleActionButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 40.dp,
    iconSize: Dp = 22.dp,
    onLongClick: (() -> Unit)? = null,
    containerColor: Color = Color.Black.copy(alpha = 0.45f),
    contentColor: Color = Color.White,
    border: BorderStroke? = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.22f)),
    hasDiffuseShadow: Boolean = true,
    shadowElevation: Dp = 0.dp,
    shadowAlpha: Float = 1f,
) {
    GyroCircleActionButton(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier,
        enabled = enabled,
        size = size,
        containerColor = containerColor,
        contentColor = contentColor,
        border = border,
        hasDiffuseShadow = hasDiffuseShadow,
        shadowElevation = shadowElevation,
        shadowAlpha = shadowAlpha,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(iconSize),
            tint = if (enabled) contentColor else contentColor.copy(alpha = contentColor.alpha * 0.38f),
        )
    }
}

/** Custom content slot variant: for content that is not a single icon (e.g. spinner, text). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GyroCircleActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 40.dp,
    onLongClick: (() -> Unit)? = null,
    containerColor: Color = Color.Black.copy(alpha = 0.45f),
    contentColor: Color = Color.White,
    border: BorderStroke? = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.22f)),
    hasDiffuseShadow: Boolean = true,
    shadowElevation: Dp = 0.dp,
    shadowAlpha: Float = 1f,
    content: @Composable BoxScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        interactionSource = interactionSource,
                        indication = null,
                        enabled = enabled,
                        role = Role.Button,
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
                } else {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        enabled = enabled,
                        role = Role.Button,
                        onClick = onClick,
                    )
                }
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .expressivePress(
                    interactionSource = interactionSource,
                    pressedScale = 0.92f,
                    enabled = enabled,
                )
                .then(
                    when {
                        hasDiffuseShadow && enabled && containerColor.alpha > 0f && shadowAlpha > 0.01f -> Modifier.aquamorphicShadow(
                            shape = CircleShape,
                            isDark = GyroColors.IsDark,
                            alphaMultiplier = shadowAlpha,
                        )
                        shadowElevation > 0.dp && enabled && containerColor.alpha > 0f -> Modifier.diffuseDropShadow(
                            shape = CircleShape,
                            blur = shadowElevation,
                            offsetY = shadowElevation * 0.35f,
                            alpha = if (GyroColors.IsDark) 0.32f else 0.14f,
                        )
                        else -> Modifier
                    }
                )
                .size(size)
                .background(
                    color = if (enabled) containerColor else containerColor.copy(alpha = 0.25f),
                    shape = CircleShape,
                )
                .then(
                    if (border != null) {
                        Modifier.border(border, CircleShape)
                    } else {
                        Modifier
                    }
                )
                .clip(CircleShape),
            contentAlignment = Alignment.Center,
            content = content,
        )
    }
}
