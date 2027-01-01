package dev.gyro.feature.player.component.sheet.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.settings.GyroMpvConfBadge
import dev.gyro.core.model.SettingScope
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens

/** Section spacing inside the in-player sheet. */
internal val SheetSectionSpacing = 18.dp

/**
 * Centered lightweight top bar shared by all tool and list subpages:
 * centered 16sp semi-bold title + optional right contextual action or live status readout, no back button and no redundant × close.
 */
@Composable
internal fun SheetToolHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    statusText: String? = null,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(46.dp)
            .padding(horizontal = GyroDimens.ContentInset),
    ) {
        Text(
            text = title,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            color = GyroColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 56.dp),
        )

        if (actionLabel != null && onActionClick != null) {
            Text(
                text = actionLabel,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = GyroColors.PrimaryLight,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button, onClick = onActionClick)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
        } else if (!statusText.isNullOrBlank()) {
            Text(
                text = statusText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = GyroColors.PrimaryLight,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
}

/**
 * Section header inside the in-player sheet: strictly aligned with the grouped card's left edge (16dp), 15sp semi-bold bright white as a visual anchor,
 * with an optional right live status readout or fixed-height action button.
 */
@Composable
internal fun SheetSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    scopeLabel: String? = null,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    actionEnabled: Boolean = true,
    statusText: String? = null,
    showMpvConfBadge: Boolean = false,
) {
    val hasActionSlot = actionLabel != null && onActionClick != null
    val actionClick = onActionClick ?: {}
    val slotPaddingVertical = 2.dp

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = GyroDimens.ContentInset,
                end = GyroDimens.ContentInset,
                top = 2.dp,
                bottom = 8.dp,
            ),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f, fill = false),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(GyroDimens.InlineGap),
        ) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .then(
                        if (hasActionSlot) {
                            Modifier.padding(vertical = slotPaddingVertical)
                        } else {
                            Modifier
                        },
                    ),
            )
            if (!scopeLabel.isNullOrBlank()) {
                SheetScopeBadge(label = scopeLabel)
            }
            if (showMpvConfBadge) {
                GyroMpvConfBadge()
            }
        }

        if (hasActionSlot) {
            Text(
                text = actionLabel.orEmpty(),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = GyroColors.PrimaryLight,
                maxLines = 1,
                modifier = Modifier
                    .alpha(if (actionEnabled) 1f else 0f)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(
                        enabled = actionEnabled,
                        role = Role.Button,
                        onClick = actionClick,
                    )
                    .padding(horizontal = 6.dp, vertical = slotPaddingVertical)
                    .then(if (actionEnabled) Modifier else Modifier.clearAndSetSemantics {}),
            )
        } else if (!statusText.isNullOrBlank()) {
            Text(
                text = statusText,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = GyroColors.PrimaryLight,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun SettingScope.displayLabel(): String = when (this) {
    SettingScope.FILE -> stringResource(R.string.player_scope_file)
    SettingScope.SESSION -> stringResource(R.string.player_scope_playback_session)
    SettingScope.GLOBAL -> stringResource(R.string.player_scope_global)
}

@Composable
internal fun InlineScopeSubHeader(
    title: String,
    scope: SettingScope,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(GyroDimens.InlineGap),
        modifier = modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp),
    ) {
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = GyroColors.TextSecondary,
        )
        SheetScopeBadge(label = scope.displayLabel())
    }
}

@Composable
internal fun SheetScopeBadge(
    label: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = label,
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
        color = GyroColors.TextSecondary,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(GyroColors.PanelTrack)
            .padding(horizontal = 5.dp, vertical = 1.5.dp),
    )
}

/** 52dp single-line inline quick-select row: icon and title on the left (tappable to jump to a fine-tune page), horizontally scrolling text options on the right separated by thin vertical lines. */
@Composable
internal fun SheetInlineSelectRow(
    title: String,
    icon: ImageVector,
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    titleHighlighted: Boolean = false,
    onTitleClick: (() -> Unit)? = null,
) {
    val scrollState = rememberScrollState()
    val leadingTint = if (titleHighlighted) GyroColors.PrimaryLight else GyroColors.TextSecondary

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(horizontal = GyroDimens.ContentInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .then(
                    if (onTitleClick != null) {
                        Modifier.clickable(role = Role.Button, onClick = onTitleClick)
                    } else {
                        Modifier
                    },
                )
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = leadingTint,
                modifier = Modifier.size(GyroDimens.IconLeading),
            )
            Spacer(modifier = Modifier.width(GyroDimens.IconGap))
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = GyroColors.TextPrimary,
                maxLines = 1,
            )
            if (onTitleClick != null) {
                Spacer(modifier = Modifier.width(2.dp))
                Icon(
                    imageVector = GyroIcons.ChevronRight,
                    contentDescription = null,
                    tint = GyroColors.TextSecondary.copy(alpha = 0.55f),
                    modifier = Modifier.size(14.dp),
                )
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Box(
            modifier = Modifier
                .weight(1f)
                .height(36.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Row(
                modifier = Modifier.horizontalScroll(scrollState),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                options.forEachIndexed { index, label ->
                    if (index > 0) {
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 8.dp)
                                .width(0.6.dp)
                                .height(12.dp)
                                .background(GyroColors.PanelDivider),
                        )
                    }
                    val isSelected = index == selectedIndex
                    Text(
                        text = label,
                        fontSize = 13.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) GyroColors.PrimaryLight else GyroColors.TextSecondary,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(role = Role.RadioButton) { onSelect(index) }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                    )
                }
            }

            val fadeEdgeColor = if (GyroColors.PanelCard.alpha >= 0.95f) {
                GyroColors.PanelCard.copy(alpha = 0.96f)
            } else {
                GyroColors.PanelBackground.copy(alpha = 0.72f)
            }
            if (scrollState.canScrollBackward) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .width(24.dp)
                        .height(36.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(fadeEdgeColor, Color.Transparent),
                            ),
                        ),
                )
            }
            if (scrollState.canScrollForward) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(24.dp)
                        .height(36.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color.Transparent, fadeEdgeColor),
                            ),
                        ),
                )
            }
        }
    }
}
