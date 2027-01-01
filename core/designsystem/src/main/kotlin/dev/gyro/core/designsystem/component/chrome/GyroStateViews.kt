package dev.gyro.core.designsystem.component.chrome
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import kotlinx.coroutines.delay
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroButtonStyle

/** Unified empty-state scaffold: 56dp soft circular backdrop + 26dp centered icon + title + optional description + optional action row. */
@Composable
fun GyroEmptyState(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    iconTint: Color = GyroColors.TextSecondary,
    iconContainerColor: Color = GyroColors.SurfaceVariant,
    actions: (@Composable RowScope.() -> Unit)? = null,
    secondaryContent: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 360.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(iconContainerColor),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(26.dp),
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = GyroColors.TextPrimary,
                textAlign = TextAlign.Center,
            )
            if (!description.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = description,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                    color = GyroColors.TextSecondary,
                    textAlign = TextAlign.Center,
                )
            }
            if (actions != null) {
                Spacer(modifier = Modifier.height(18.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            }
            if (secondaryContent != null) {
                Spacer(modifier = Modifier.height(8.dp))
                secondaryContent()
            }
        }
    }
}

/** Unified loading-state scaffold: built-in 120ms anti-flicker delay + 32dp themed indicator + optional caption. */
@Composable
fun GyroLoadingState(
    modifier: Modifier = Modifier,
    message: String? = null,
    delayMillis: Long = 120L,
) {
    var visible by remember(delayMillis) { mutableStateOf(delayMillis <= 0L) }
    if (delayMillis > 0L) {
        LaunchedEffect(delayMillis) {
            delay(delayMillis)
            visible = true
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (visible) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(
                    color = GyroColors.Primary,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(32.dp),
                )
                if (!message.isNullOrBlank()) {
                    Text(
                        text = message,
                        style = GyroTypography.Subtitle,
                        color = GyroColors.TextSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** Unified error-state scaffold reusing [GyroEmptyState]'s centered layout with an optional title and retry button. */
@Composable
fun GyroErrorState(
    message: String,
    modifier: Modifier = Modifier,
    title: String? = null,
    icon: ImageVector = GyroIcons.Info,
    retryLabel: String? = null,
    onRetry: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
) {
    GyroEmptyState(
        icon = icon,
        title = title ?: message,
        modifier = modifier,
        description = if (title != null) message else null,
        iconTint = GyroColors.Error,
        iconContainerColor = GyroColors.Error.copy(alpha = 0.12f),
        actions = if ((retryLabel != null && onRetry != null) ||
            (secondaryActionLabel != null && onSecondaryAction != null)
        ) {
            {
                if (retryLabel != null && onRetry != null) {
                    GyroButton(
                        text = retryLabel,
                        onClick = onRetry,
                    )
                }
                if (secondaryActionLabel != null && onSecondaryAction != null) {
                    GyroButton(
                        text = secondaryActionLabel,
                        onClick = onSecondaryAction,
                        style = GyroButtonStyle.Tonal,
                    )
                }
            }
        } else {
            null
        },
    )
}
