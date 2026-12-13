package dev.gyro.feature.player.component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.component.GyroCircleActionButton
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroPlayer
import dev.gyro.feature.player.GalleryRangeMode
import dev.gyro.feature.player.PlayerWindowLayout
import dev.gyro.feature.player.R as PlayerR

/**
 * 逐帧画廊专属顶栏：左侧退出、右侧平铺区间工具胶囊与截屏动作。
 *
 * 与底部时间轴工作台上下分离，避免把所有控制项挤在底部渐变遮罩里。
 */
@Composable
internal fun GalleryTopBar(
    mode: GalleryRangeMode?,
    onSelectMode: (GalleryRangeMode?) -> Unit,
    skipEnabled: Boolean,
    abConfigured: Boolean,
    skipIntroCalibrated: Boolean,
    skipOutroCalibrated: Boolean,
    onScreenshot: () -> Unit,
    onDismiss: () -> Unit,
    windowLayout: PlayerWindowLayout,
    modifier: Modifier = Modifier,
) {
    val loopAccent = GyroPlayer.Tokens.timelineLoopAccent
    val skipAccent = GyroPlayer.Tokens.timelineSkipAccent

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.Black.copy(alpha = 0.65f),
                        Color.Black.copy(alpha = 0.25f),
                        Color.Transparent,
                    )
                )
            )
            .then(
                if (windowLayout.isLandscape) {
                    Modifier
                        .windowInsetsPadding(
                            WindowInsets.displayCutout
                                .union(WindowInsets.statusBars)
                                .only(WindowInsetsSides.Top)
                        )
                        .padding(
                            start = windowLayout.landscapeHorizontalInset + LandscapeBarHorizontalExtra,
                            end = windowLayout.landscapeHorizontalInset + LandscapeBarHorizontalExtra,
                            top = LandscapeTopBarTopPadding,
                            bottom = 8.dp,
                        )
                } else {
                    Modifier
                        .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout))
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                }
            )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GyroCircleActionButton(
                onClick = onDismiss,
                icon = GyroIcons.Close,
                contentDescription = stringResource(PlayerR.string.gallery_action_close),
                containerColor = Color.Transparent,
                contentColor = Color.White,
                border = null,
                hasDiffuseShadow = false,
                size = 40.dp,
                iconSize = 22.dp,
            )

            Spacer(modifier = Modifier.weight(1f))

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GalleryToolPill(
                    label = stringResource(PlayerR.string.gallery_tool_ab),
                    selected = mode == GalleryRangeMode.AB_LOOP,
                    configured = abConfigured,
                    accent = loopAccent,
                    onClick = {
                        onSelectMode(if (mode == GalleryRangeMode.AB_LOOP) null else GalleryRangeMode.AB_LOOP)
                    },
                )
                if (skipEnabled) {
                    GalleryToolPill(
                        label = stringResource(PlayerR.string.gallery_tool_intro),
                        selected = mode == GalleryRangeMode.SKIP_INTRO,
                        configured = skipIntroCalibrated,
                        accent = skipAccent,
                        onClick = {
                            onSelectMode(
                                if (mode == GalleryRangeMode.SKIP_INTRO) null else GalleryRangeMode.SKIP_INTRO
                            )
                        },
                    )
                    GalleryToolPill(
                        label = stringResource(PlayerR.string.gallery_tool_outro),
                        selected = mode == GalleryRangeMode.SKIP_OUTRO,
                        configured = skipOutroCalibrated,
                        accent = skipAccent,
                        onClick = {
                            onSelectMode(
                                if (mode == GalleryRangeMode.SKIP_OUTRO) null else GalleryRangeMode.SKIP_OUTRO
                            )
                        },
                    )
                }
            }

            Spacer(modifier = Modifier.width(4.dp))

            GyroCircleActionButton(
                onClick = onScreenshot,
                icon = GyroIcons.Screenshot,
                contentDescription = stringResource(PlayerR.string.gallery_action_screenshot),
                containerColor = Color.Transparent,
                contentColor = Color.White,
                border = null,
                hasDiffuseShadow = false,
                size = 40.dp,
                iconSize = 22.dp,
            )
        }
    }
}

@Composable
private fun GalleryToolPill(
    label: String,
    selected: Boolean,
    configured: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(9.dp),
        color = if (selected) accent.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.10f),
        border = BorderStroke(
            width = 0.5.dp,
            color = if (selected) accent else Color.White.copy(alpha = 0.16f),
        ),
        modifier = Modifier.height(30.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (!selected && configured) {
                Box(
                    modifier = Modifier
                        .size(5.dp)
                        .background(color = accent, shape = RoundedCornerShape(999.dp))
                )
            }
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) accent else Color.White,
                maxLines = 1,
            )
        }
    }
}
