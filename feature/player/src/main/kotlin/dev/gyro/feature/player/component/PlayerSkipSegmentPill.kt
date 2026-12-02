package dev.gyro.feature.player.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.SkipOrigin
import dev.gyro.core.model.SkipSegment
import dev.gyro.core.model.SkipSegmentKind
import dev.gyro.core.model.UpcomingSkip

@Composable
private fun SkipActionPillContainer(
    borderColor: Color = Color.White.copy(alpha = 0.22f),
    content: @Composable () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = Color.Black.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, borderColor),
        content = content,
    )
}

@Composable
internal fun PlayerNoticePill(
    visible: Boolean,
    message: String?,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible && !message.isNullOrBlank(),
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier,
    ) {
        if (message.isNullOrBlank()) return@AnimatedVisibility
        SkipActionPillContainer {
            Text(
                text = message,
                color = Color.White.copy(alpha = 0.92f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
internal fun PlayerSkipSegmentPill(
    visible: Boolean,
    segment: SkipSegment?,
    hasNextEpisode: Boolean,
    durationMs: Long,
    onSkip: (SkipSegment) -> Unit,
    onDismiss: (SkipSegmentKind) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible && segment != null,
        enter = fadeIn() + slideInHorizontally { it / 2 },
        exit = fadeOut() + slideOutHorizontally { it / 2 },
        modifier = modifier,
    ) {
        if (segment == null) return@AnimatedVisibility
        val labelRes = when (segment.kind) {
            SkipSegmentKind.INTRO -> R.string.skip_intro_action
            SkipSegmentKind.OUTRO -> {
                val hasPostCredits = segment.fromChapter && segment.endMs < durationMs - 3_000L
                if (!hasPostCredits && hasNextEpisode) {
                    R.string.skip_outro_next_action
                } else {
                    R.string.skip_outro_action
                }
            }
        }
        SkipActionPillContainer {
            Row(
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp))
                        .clickable(role = Role.Button) { onSkip(segment) }
                        .padding(start = 14.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = GyroIcons.FastForward,
                        contentDescription = null,
                        tint = GyroColors.PrimaryLight,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(labelRes),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }

                Box(
                    modifier = Modifier
                        .width(0.8.dp)
                        .height(16.dp)
                        .background(Color.White.copy(alpha = 0.20f)),
                )

                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { onDismiss(segment.kind) }
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = GyroIcons.Close,
                        contentDescription = stringResource(R.string.cd_dismiss_skip),
                        tint = Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun PlayerSkipUndoPill(
    visible: Boolean,
    kind: SkipSegmentKind?,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible && kind != null,
        enter = fadeIn() + slideInHorizontally { it / 2 },
        exit = fadeOut() + slideOutHorizontally { it / 2 },
        modifier = modifier,
    ) {
        if (kind == null) return@AnimatedVisibility
        val labelRes = when (kind) {
            SkipSegmentKind.INTRO -> R.string.skip_auto_skipped_intro
            SkipSegmentKind.OUTRO -> R.string.skip_auto_skipped_outro
        }
        SkipActionPillContainer {
            Row(
                modifier = Modifier.padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(labelRes),
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = 13.sp,
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(GyroColors.Primary.copy(alpha = 0.24f))
                        .clickable(role = Role.Button, onClick = onUndo)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.action_undo),
                        color = GyroColors.PrimaryLight,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PlayerSkipUpcomingPill(
    visible: Boolean,
    upcoming: UpcomingSkip?,
    hasNextEpisode: Boolean,
    durationMs: Long,
    onSkipNow: (UpcomingSkip) -> Unit,
    onCancel: (SkipSegmentKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible && upcoming != null,
        enter = fadeIn() + slideInHorizontally { it / 2 },
        exit = fadeOut() + slideOutHorizontally { it / 2 },
        modifier = modifier,
    ) {
        if (upcoming == null) return@AnimatedVisibility
        val secondsLeft = ((upcoming.remainingMs + 999L) / 1_000L).toInt().coerceIn(1, 99)
        val labelRes = when (upcoming.kind) {
            SkipSegmentKind.INTRO -> R.string.skip_upcoming_intro_fmt
            SkipSegmentKind.OUTRO -> {
                val hasPostCredits = upcoming.origin == SkipOrigin.CHAPTER &&
                    upcoming.range.endMs < durationMs - 3_000L
                if (!hasPostCredits && hasNextEpisode) {
                    R.string.skip_upcoming_outro_next_fmt
                } else {
                    R.string.skip_upcoming_outro_fmt
                }
            }
        }
        SkipActionPillContainer(borderColor = GyroColors.PrimaryLight.copy(alpha = 0.45f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp))
                        .clickable(role = Role.Button) { onSkipNow(upcoming) }
                        .padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = GyroIcons.FastForward,
                        contentDescription = null,
                        tint = GyroColors.PrimaryLight,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(labelRes, secondsLeft),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }

                Box(
                    modifier = Modifier
                        .width(0.8.dp)
                        .height(16.dp)
                        .background(Color.White.copy(alpha = 0.22f)),
                )

                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(topEnd = 20.dp, bottomEnd = 20.dp))
                        .clickable(role = Role.Button) { onCancel(upcoming.kind) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.action_cancel),
                        color = GyroColors.PrimaryLight,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}
