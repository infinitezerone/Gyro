package dev.gyro.core.designsystem.component.control
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroShapes

/** Default parameters for the unified content card. */
object GyroCardDefaults {
    val Shape: Shape = RoundedCornerShape(16.dp)
    val ContentPadding: PaddingValues = PaddingValues(16.dp)
    val CompactContentPadding: PaddingValues = PaddingValues(12.dp)
}

/**
 * Unified content card container.
 *
 * Centralizes corner radius, surface color, no stroke by default (`border = null`) and the physical press shrink (`0.98f`),
 * supporting display-only, click and long-press interactions.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GyroCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    shape: Shape = GyroShapes.Card,
    containerColor: Color = GyroColors.Surface,
    contentColor: Color = GyroColors.TextPrimary,
    border: BorderStroke? = null,
    contentPadding: PaddingValues = GyroCardDefaults.ContentPadding,
    content: @Composable ColumnScope.() -> Unit,
) {
    val isInteractive = enabled && (onClick != null || onLongClick != null)
    val interactionSource = remember { MutableInteractionSource() }

    val cardModifier =
        if (isInteractive) {
            modifier.expressivePress(
                interactionSource = interactionSource,
                pressedScale = 0.98f,
            )
        } else {
            modifier
        }

    Surface(
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = border,
        modifier = cardModifier,
    ) {
        val interactiveModifier =
            when {
                onLongClick != null ->
                    Modifier.combinedClickable(
                        interactionSource = interactionSource,
                        indication = null,
                        enabled = enabled,
                        role = Role.Button,
                        onClick = { onClick?.invoke() },
                        onLongClick = onLongClick,
                    )
                onClick != null ->
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        enabled = enabled,
                        role = Role.Button,
                        onClick = onClick,
                    )
                else -> Modifier
            }

        Column(
            modifier = interactiveModifier.padding(contentPadding),
            content = content,
        )
    }
}
