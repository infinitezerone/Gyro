package dev.gyro.core.designsystem.component.overlay
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroPlayer
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroButtonStyle

/**
 * Unified dialog container centralizing corner radius (20dp), surface color and title/body color levels,
 * so screens do not call the default Material3 [AlertDialog] and end up with inconsistent dark/light styling.
 */
@Composable
fun GyroAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    shape: Shape = GyroShapes.Dialog,
    containerColor: Color = GyroColors.PanelCardElevated,
) {
    // Translucent landscape player sheets override PanelCardElevated to 13% white alpha;
    // dialogs must always sit on an opaque surface so inputs and text stay legible over video.
    val resolvedContainerColor = if (containerColor.alpha < 0.99f) {
        GyroPlayer.Tokens.sheetBackground
    } else {
        containerColor
    }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            Box(
                modifier = Modifier.heightIn(min = 48.dp),
                contentAlignment = Alignment.Center,
            ) {
                confirmButton()
            }
        },
        modifier = modifier,
        dismissButton = dismissButton?.let { button ->
            {
                Box(
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    button()
                }
            }
        },
        icon = icon,
        title = title?.let { { ProvideTextStyle(GyroTypography.DialogTitle, it) } },
        text = text?.let { { ProvideTextStyle(GyroTypography.Body, it) } },
        shape = shape,
        containerColor = resolvedContainerColor,
        iconContentColor = GyroColors.PrimaryLight,
        titleContentColor = GyroColors.TextPrimary,
        textContentColor = GyroColors.TextSecondary,
    )
}

/** Unified confirmation dialog: applies the standard title/body sizes and uses a capsule [GyroButton] as the primary action (supports a red destructive background). */
@Composable
fun GyroConfirmDialog(
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    dismissText: String? = null,
    isDestructive: Boolean = false,
    icon: (@Composable () -> Unit)? = null,
    messageMaxLines: Int = Int.MAX_VALUE,
) {
    GyroAlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        icon = icon,
        title = {
            Text(
                text = title,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Text(
                text = message,
                maxLines = messageMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
        },
        confirmButton = {
            GyroButton(
                text = confirmText,
                onClick = onConfirm,
                style = if (isDestructive) GyroButtonStyle.Destructive else GyroButtonStyle.Primary,
                height = 38.dp,
                contentPadding = PaddingValues(horizontal = 16.dp),
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = dismissText ?: stringResource(R.string.action_cancel),
                    color = GyroColors.TextSecondary,
                )
            }
        },
    )
}

/**
 * Soft capsule badge for technical/engine state (e.g. HW+, Anime4K, HDR, Live):
 * mint translucent background + high-contrast emerald text for both comfort and technical legibility.
 */
@Composable
fun GyroTechBadge(
    text: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = GyroShapes.Badge,
        color = GyroColors.AccentGreenContainer,
    ) {
        Text(
            text = text,
            style = GyroTypography.Badge,
            color = GyroColors.AccentGreenStrong,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}
