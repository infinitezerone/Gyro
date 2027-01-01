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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.designsystem.component.control.expressivePress

/**
 * Unified folder grid card: 16:9 centered [GyroFolderIcon] container + centered title and optional subtitle.
 * Keeps the same 16:9 ratio as [MediaItemGridCard] so mixed rows align.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaFolderGridCard(
    name: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onLongClick: (() -> Unit)? = null,
    iconModifier: Modifier = Modifier,
    previewContent: (@Composable () -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .expressivePress(
                interactionSource = interactionSource,
                pressedScale = 0.97f,
            )
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f),
            contentAlignment = Alignment.Center,
        ) {
            // Keep outer footprint at 100x84dp while expanding the sharedBounds GraphicsLayer to 116x100dp
            // so GyroFolderIcon's front-flap dropShadow is never clipped during list/grid transitions.
            Box(
                modifier = Modifier
                    .size(width = 100.dp, height = 84.dp)
                    .wrapContentSize(unbounded = true, align = Alignment.Center)
                    .then(iconModifier)
                    .size(width = 116.dp, height = 100.dp),
                contentAlignment = Alignment.Center,
            ) {
                GyroFolderIcon(
                    previewContent = previewContent,
                )
            }
        }
        Spacer(modifier = Modifier.height(7.dp))
        Text(
            text = name,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.Medium,
            color = GyroColors.TextPrimary,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                color = GyroColors.TextSecondary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Unified media grid card: 16:9 rounded cover (with play-state badge, progress bar and optional top-right badge) + clear three-level info area and optional `⋮` button. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MediaItemGridCard(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    accentBadge: String? = null,
    durationBadge: String? = null,
    progressFraction: Float? = null,
    isCompleted: Boolean = false,
    topEndBadge: String? = null,
    topEndBadgeColor: Color = GyroColors.Primary,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onMoreClick: (() -> Unit)? = null,
    thumbnailBackground: Color = GyroColors.SurfaceVariant,
    thumbnailModifier: Modifier = Modifier,
    thumbnailContent: @Composable BoxScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val activeProgress = progressFraction?.takeIf { it > 0f && !isCompleted }
    val hasProgressBar = activeProgress != null
    val hasMetaRow = !accentBadge.isNullOrBlank() || !subtitle.isNullOrBlank()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .expressivePress(
                interactionSource = interactionSource,
                pressedScale = 0.97f,
                enabled = enabled,
            )
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
                onLongClick = onLongClick ?: onMoreClick,
            ),
    ) {
        Box(
            modifier = thumbnailModifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
                .background(thumbnailBackground),
            contentAlignment = Alignment.Center,
        ) {
            thumbnailContent()
            if (isCompleted) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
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
            if (!topEndBadge.isNullOrBlank()) {
                Text(
                    text = topEndBadge,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = topEndBadgeColor,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(GyroColors.Surface.copy(alpha = 0.85f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
            if (!durationBadge.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(
                            end = 6.dp,
                            bottom = if (hasProgressBar) 8.dp else 6.dp,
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
        Spacer(modifier = Modifier.height(7.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = title,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (enabled) GyroColors.TextPrimary else GyroColors.TextMuted,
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
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                fontSize = 11.5.sp,
                                lineHeight = 15.sp,
                                color = GyroColors.TextSecondary,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                    }
                }
            }
            if (onMoreClick != null) {
                IconButton(
                    onClick = onMoreClick,
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        imageVector = GyroIcons.MoreVert,
                        contentDescription = stringResource(R.string.cd_more_options),
                        tint = GyroColors.TextSecondary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}
