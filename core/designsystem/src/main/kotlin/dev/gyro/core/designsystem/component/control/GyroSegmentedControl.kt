package dev.gyro.core.designsystem.component.control
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroMotion
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTheme
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.designsystem.theme.LocalGyroExpressive

/**
 * Gyro-style segmented control (groove track + spring-sliding highlight + [expressivePress] physical micro-scale).
 *
 * For mutually exclusive settings with 2-4 choices, replacing clunky bottom sheets or vertical radio lists;
 * automatically responds to [GyroColors]: brand accent on settings pages, optically neutral grays in the player sheet.
 */
@Composable
fun GyroSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (options.isEmpty()) return

    val haptics = LocalHapticFeedback.current
    val hasSelection = selectedIndex in options.indices
    val safeIndex = if (hasSelection) selectedIndex else 0
    val trackBackground = if (GyroColors.IsDark) GyroColors.Surface else GyroColors.PanelTrack
    val thumbShape = RoundedCornerShape(GyroDimens.SegmentedThumbRadius)
    val thumbColor = when {
        GyroColors.IsMonochrome -> Color.White
        GyroColors.IsDark -> GyroColors.PanelCardElevated
        else -> GyroColors.PanelCard
    }
    val thumbBorder = when {
        GyroColors.IsMonochrome -> null
        GyroColors.IsDark -> BorderStroke(GyroDimens.SelectedBorder, GyroColors.Primary.copy(alpha = 0.38f))
        else -> BorderStroke(GyroDimens.SelectedBorder, GyroColors.Primary.copy(alpha = 0.25f))
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .height(GyroDimens.SegmentedHeight)
            .alpha(if (enabled) 1f else 0.45f)
            .clip(GyroShapes.Chip)
            .background(trackBackground)
            .border(GyroDimens.HairlineBorder, GyroColors.PanelBorder, GyroShapes.Chip)
            .padding(GyroDimens.SegmentedTrackPadding),
    ) {
        val segmentWidth = maxWidth / options.size
        val isExpressive = LocalGyroExpressive.current
        val thumbOffsetX by animateDpAsState(
            targetValue = segmentWidth * safeIndex,
            animationSpec = if (isExpressive) GyroMotion.expressiveSpatialSpec() else GyroMotion.defaultSpatialSpec(),
            label = "segmentedThumbOffset",
        )

        if (hasSelection) {
            Surface(
                shape = thumbShape,
                color = thumbColor,
                border = thumbBorder,
                modifier = Modifier
                    .offset { IntOffset(thumbOffsetX.roundToPx(), 0) }
                    .width(segmentWidth)
                    .fillMaxHeight(),
                content = {},
            )
        }

        Row(modifier = Modifier.fillMaxSize()) {
            options.forEachIndexed { index, label ->
                val selected = hasSelection && index == safeIndex
                val interactionSource = remember { MutableInteractionSource() }
                val textColor = when {
                    selected && GyroColors.IsMonochrome -> GyroColors.OnPrimary
                    selected -> GyroColors.PrimaryLight
                    else -> GyroColors.TextSecondary
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(thumbShape)
                        .semantics { this.selected = selected }
                        .expressivePress(
                            interactionSource = interactionSource,
                            pressedScale = 0.96f,
                            enabled = enabled,
                        )
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            enabled = enabled,
                            role = Role.Tab,
                            onClick = {
                                if (!hasSelection || index != safeIndex) {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(index)
                                }
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = GyroTypography.Subtitle.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = textColor,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = GyroDimens.SegmentedLabelPaddingHorizontal),
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun GyroSegmentedControlDarkPreview() {
    GyroTheme(darkTheme = true) {
        var idx by remember { mutableIntStateOf(0) }
        Column(
            modifier = Modifier
                .background(GyroColors.PanelCard)
                .padding(16.dp),
        ) {
            GyroSegmentedControl(
                options = listOf("跟随系统", "浅色", "深色"),
                selectedIndex = idx,
                onSelect = { idx = it },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun GyroSegmentedControlLightPreview() {
    GyroTheme(darkTheme = false) {
        var idx by remember { mutableIntStateOf(1) }
        Column(
            modifier = Modifier
                .background(GyroColors.PanelCard)
                .padding(16.dp),
        ) {
            GyroSegmentedControl(
                options = listOf("5s", "10s", "15s", "30s"),
                selectedIndex = idx,
                onSelect = { idx = it },
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun GyroSegmentedControlMonochromePreview() {
    GyroTheme(monochrome = true) {
        var idx by remember { mutableIntStateOf(2) }
        Column(
            modifier = Modifier
                .background(GyroColors.PanelCard)
                .padding(16.dp),
        ) {
            GyroSegmentedControl(
                options = listOf("硬件直出", "兼容拷贝", "软件解码"),
                selectedIndex = idx,
                onSelect = { idx = it },
            )
        }
    }
}
