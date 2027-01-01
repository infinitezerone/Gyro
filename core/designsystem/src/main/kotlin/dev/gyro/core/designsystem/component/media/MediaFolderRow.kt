package dev.gyro.core.designsystem.component.media
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.designsystem.component.control.expressivePress

@Composable
fun DefaultMediaFolderIcon(modifier: Modifier = Modifier) {
    GyroCompactFolderIcon(modifier = modifier)
}

/**
 * Source-agnostic full-bleed folder row (serves local folders and SMB / WebDAV remote directories alike).
 *
 * [trailing] is an extra element right of the name, before the chevron (e.g. a source type badge); [enabled] = false marks
 * non-clickable content (e.g. non-video files in a directory): the chevron is hidden, the row dims and taps are disabled.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaFolderRow(
    name: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    showDivider: Boolean = false,
    leading: @Composable BoxScope.() -> Unit = { DefaultMediaFolderIcon() },
    trailing: (@Composable () -> Unit)? = null,
    showChevron: Boolean = false,
    hasIconBackground: Boolean = false,
    enabled: Boolean = true,
    interactive: Boolean = true,
    iconModifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.55f)
            .then(
                if (interactive) {
                    Modifier
                        .expressivePress(
                            interactionSource = interactionSource,
                            pressedScale = 0.985f,
                        )
                        .combinedClickable(
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Button,
                            enabled = enabled,
                            onClick = onClick,
                            onLongClick = onLongClick,
                        )
                } else {
                    Modifier
                }
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasIconBackground) {
                Box(
                    modifier = iconModifier
                        .size(52.dp)
                        .clip(GyroShapes.Group)
                        .background(GyroColors.Primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    leading()
                }
            } else {
                // Keep outer slot at 54x46dp while expanding the sharedBounds GraphicsLayer to 64x56dp
                // so the compact folder's dropShadow is never clipped by the transition offscreen buffer.
                Box(
                    modifier = Modifier
                        .size(width = 54.dp, height = 46.dp)
                        .wrapContentSize(unbounded = true, align = Alignment.Center)
                        .then(iconModifier)
                        .size(width = 64.dp, height = 56.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    leading()
                }
            }

            Spacer(modifier = Modifier.width(if (hasIconBackground) 14.dp else 12.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = name,
                    style = GyroTypography.CardTitle,
                    color = GyroColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = GyroTypography.Subtitle.copy(fontFeatureSettings = "tnum"),
                        color = GyroColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            if (trailing != null) {
                trailing()
            }

            if (showChevron && enabled) {
                if (trailing != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Icon(
                    imageVector = GyroIcons.ChevronRight,
                    contentDescription = null,
                    tint = GyroColors.TextMuted,
                    modifier = Modifier.size(16.dp),
                )
            }
        }

        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 82.dp, end = 16.dp),
                thickness = 0.5.dp,
                color = GyroColors.PanelDivider,
            )
        }
    }
}
