package dev.gyro.core.designsystem.component.media
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.designsystem.component.control.expressivePress
import dev.gyro.core.designsystem.component.overlay.GyroBottomSheet
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup

/**
 * Full-bleed media row shared by local videos and remote sources (SMB / WebDAV).
 *
 * Left 16:9 cover slot + centered title/meta block matching the cover height (title top-aligned, meta bottom-aligned) + trailing more-actions,
 * supporting an inset hairline divider and a physical spring press.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaItemCard(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onMoreClick: (() -> Unit)? = null,
    accentBadge: String? = null,
    durationBadge: String? = null,
    progressFraction: Float? = null,
    isCompleted: Boolean = false,
    showDivider: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    thumbnailModifier: Modifier = Modifier,
    thumbnail: @Composable BoxScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val activeProgress = progressFraction?.takeIf { it > 0f && !isCompleted }
    val hasProgressBar = activeProgress != null

    Column(
        modifier = modifier
            .fillMaxWidth()
            .expressivePress(
                interactionSource = interactionSource,
                pressedScale = 0.985f,
            )
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick ?: onMoreClick,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 16.dp,
                    end = if (onMoreClick != null && trailing == null) 8.dp else 16.dp,
                    top = 10.dp,
                    bottom = 10.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 1. Left 16:9 cover visual slot
            val thumbnailWidth = 124.dp
            val thumbnailHeight = 70.dp
            Box(
                modifier = thumbnailModifier
                    .width(thumbnailWidth)
                    .height(thumbnailHeight)
                    .clip(GyroShapes.Chip)
                    .background(GyroColors.SurfaceVariant),
            ) {
                thumbnail()

                if (isCompleted) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(4.dp)
                            .background(Color.Black.copy(alpha = 0.72f), CircleShape)
                            .padding(4.dp),
                    ) {
                        Icon(
                            imageVector = GyroIcons.Check,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(10.dp),
                        )
                    }
                }

                if (!durationBadge.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(
                                end = 4.dp,
                                bottom = if (hasProgressBar) 7.dp else 4.dp,
                            )
                            .background(Color.Black.copy(alpha = 0.76f), RoundedCornerShape(5.dp))
                            .padding(horizontal = 5.dp, vertical = 1.5.dp),
                    ) {
                        Text(
                            text = durationBadge,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                        )
                    }
                }

                if (activeProgress != null) {
                    LinearProgressIndicator(
                        progress = { activeProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .align(Alignment.BottomCenter),
                        color = GyroColors.Primary,
                        trackColor = Color.White.copy(alpha = 0.22f),
                    )
                }
            }

            Spacer(modifier = Modifier.width(12.dp))

            // 2. Center text block matches the 16:9 cover height: title top-aligned to the cover top, meta bottom-aligned to the cover bottom
            val hasMetaRow = !accentBadge.isNullOrBlank() || subtitle.isNotBlank()
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = thumbnailHeight),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = title,
                    style = GyroTypography.CardTitle,
                    color = GyroColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                if (hasMetaRow) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (!accentBadge.isNullOrBlank()) {
                            Text(
                                text = accentBadge,
                                style = GyroTypography.Badge,
                                color = GyroColors.PrimaryLight,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(GyroColors.Primary.copy(alpha = 0.12f))
                                    .padding(horizontal = 4.5.dp, vertical = 1.dp),
                            )
                        }

                        if (subtitle.isNotBlank()) {
                            Text(
                                text = subtitle,
                                style = GyroTypography.Subtitle.copy(fontFeatureSettings = "tnum"),
                                color = GyroColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                    }
                }
            }

            // 3. Right action/selection slot
            if (trailing != null) {
                Spacer(modifier = Modifier.width(8.dp))
                trailing()
            } else if (onMoreClick != null) {
                IconButton(
                    onClick = onMoreClick,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = GyroIcons.MoreVert,
                        contentDescription = stringResource(R.string.cd_more_options),
                        tint = GyroColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 152.dp, end = 16.dp),
                thickness = 0.5.dp,
                color = GyroColors.PanelDivider,
            )
        }
    }
}

/** Action menu item model for the bottom sheet of a media card. */
data class MediaActionItem(
    val label: String,
    val icon: ImageVector,
    val isDestructive: Boolean = false,
    val onClick: () -> Unit,
)

/** Unified bottom action sheet for media cards (triggered by the `⋮` button or a long press). */
@Composable
fun MediaActionBottomSheet(
    title: String,
    subtitle: String?,
    actions: List<MediaActionItem>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GyroBottomSheet(
        title = title,
        subtitle = subtitle,
        onDismissRequest = onDismiss,
        modifier = modifier,
    ) {
        GyroSettingsGroup {
            actions.forEachIndexed { index, action ->
                if (index > 0) {
                    GyroGroupDivider(insetStart = 48.dp)
                }
                val interactionSource = remember { MutableInteractionSource() }
                val tint = if (action.isDestructive) GyroColors.Error else GyroColors.TextPrimary
                val iconTint = if (action.isDestructive) GyroColors.Error else GyroColors.TextSecondary
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .expressivePress(
                            interactionSource = interactionSource,
                            pressedScale = 0.985f,
                        )
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Button,
                        ) {
                            onDismiss()
                            action.onClick()
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = action.icon,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Text(
                        text = action.label,
                        style = GyroTypography.RowTitle.copy(fontWeight = FontWeight.Medium),
                        color = tint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
