package dev.gyro.feature.player.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroPlayer
import dev.gyro.feature.player.GalleryRangeMode
import dev.gyro.feature.player.R as PlayerR

/**
 * 逐帧画廊的区间入口：一个胶囊 + 两选一菜单。
 *
 * A-B 循环与跳过片头/片尾是两类不同的区间，不做平级三选一：胶囊显示当前模式（未选时为
 * 中性的「区间」），点开只在两类之间切换，再点已选中的那一类即收起。
 */
@Composable
internal fun GalleryRangeEntry(
    mode: GalleryRangeMode?,
    onSelectMode: (GalleryRangeMode?) -> Unit,
    modifier: Modifier = Modifier,
    skipEnabled: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    val loopAccent = GyroPlayer.Tokens.timelineLoopAccent
    val skipAccent = GyroPlayer.Tokens.timelineSkipAccent
    val accent = when (mode) {
        GalleryRangeMode.AB_LOOP -> loopAccent
        GalleryRangeMode.SKIP -> skipAccent
        null -> Color.White.copy(alpha = 0.85f)
    }
    val label = when (mode) {
        GalleryRangeMode.AB_LOOP -> stringResource(R.string.ab_loop_title)
        GalleryRangeMode.SKIP -> stringResource(R.string.skip_intro_outro_title)
        null -> stringResource(PlayerR.string.gallery_range_entry)
    }

    Box(modifier) {
        Surface(
            onClick = { expanded = true },
            shape = RoundedCornerShape(9.dp),
            color = if (mode != null) accent.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.10f),
            border = BorderStroke(
                width = 0.5.dp,
                color = if (mode != null) accent else Color.White.copy(alpha = 0.16f),
            ),
            modifier = Modifier.height(28.dp),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    fontSize = 12.sp,
                    fontWeight = if (mode != null) FontWeight.SemiBold else FontWeight.Normal,
                    color = accent,
                    maxLines = 1,
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "▾",
                    fontSize = 10.sp,
                    color = accent.copy(alpha = 0.75f),
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = GyroPlayer.Tokens.sheetBackgroundTranslucent,
            border = BorderStroke(0.5.dp, GyroColors.OverlayStroke),
            modifier = Modifier.widthIn(min = 172.dp, max = 232.dp),
        ) {
            GalleryRangeModeItem(
                label = stringResource(R.string.ab_loop_title),
                selected = mode == GalleryRangeMode.AB_LOOP,
                accent = loopAccent,
                onClick = {
                    expanded = false
                    onSelectMode(if (mode == GalleryRangeMode.AB_LOOP) null else GalleryRangeMode.AB_LOOP)
                },
            )
            if (skipEnabled) {
                GalleryRangeModeItem(
                    label = stringResource(R.string.skip_intro_outro_title),
                    selected = mode == GalleryRangeMode.SKIP,
                    accent = skipAccent,
                    onClick = {
                        expanded = false
                        onSelectMode(if (mode == GalleryRangeMode.SKIP) null else GalleryRangeMode.SKIP)
                    },
                )
            }
        }
    }
}

@Composable
private fun GalleryRangeModeItem(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        onClick = onClick,
        text = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(6.dp)
                        .height(6.dp)
                        .then(
                            Modifier.background(
                                color = if (selected) accent else accent.copy(alpha = 0.35f),
                                shape = RoundedCornerShape(999.dp),
                            ),
                        ),
                )
                Text(
                    text = label,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) accent else Color.White.copy(alpha = 0.88f),
                    maxLines = 1,
                )
            }
        },
    )
}
