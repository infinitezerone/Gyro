package dev.gyro.feature.player.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
 * 逐帧画廊专属顶栏：
 * - 左：退出画廊圆形 HUD 按钮
 * - 中：仅在选中「片头尾」时淡入二级切换 `[ 片头 | 片尾 ]`
 * - 右：一级连体分段胶囊 `[ A-B | 片头尾 ]` + 截屏圆形 HUD 按钮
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
    val tokens = GyroPlayer.Tokens
    val loopAccent = tokens.timelineLoopAccent
    val skipAccent = tokens.timelineSkipAccent
    val isSkipMode = mode == GalleryRangeMode.SKIP_INTRO || mode == GalleryRangeMode.SKIP_OUTRO

    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.Black.copy(alpha = 0.68f),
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
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                }
            )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GyroCircleActionButton(
                    onClick = onDismiss,
                    icon = GyroIcons.Close,
                    contentDescription = stringResource(PlayerR.string.gallery_action_close),
                    containerColor = tokens.hudFill,
                    contentColor = tokens.ink,
                    border = BorderStroke(0.5.dp, tokens.hudBorder),
                    hasDiffuseShadow = false,
                    size = 38.dp,
                    iconSize = 20.dp,
                )

                Spacer(modifier = Modifier.weight(1f))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = tokens.hudFill,
                        border = BorderStroke(0.5.dp, tokens.hudBorder),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GallerySegmentTab(
                                label = stringResource(PlayerR.string.gallery_tool_ab),
                                selected = mode == GalleryRangeMode.AB_LOOP,
                                configured = abConfigured,
                                accent = loopAccent,
                                onClick = {
                                    onSelectMode(
                                        if (mode == GalleryRangeMode.AB_LOOP) null else GalleryRangeMode.AB_LOOP
                                    )
                                },
                            )
                            if (skipEnabled) {
                                GallerySegmentTab(
                                    label = stringResource(PlayerR.string.gallery_tool_skip),
                                    selected = isSkipMode,
                                    configured = skipIntroCalibrated || skipOutroCalibrated,
                                    accent = skipAccent,
                                    onClick = {
                                        if (isSkipMode) {
                                            onSelectMode(null)
                                        } else {
                                            val target = if (!skipIntroCalibrated && skipOutroCalibrated) {
                                                GalleryRangeMode.SKIP_OUTRO
                                            } else {
                                                GalleryRangeMode.SKIP_INTRO
                                            }
                                            onSelectMode(target)
                                        }
                                    },
                                )
                            }
                        }
                    }

                    GyroCircleActionButton(
                        onClick = onScreenshot,
                        icon = GyroIcons.Screenshot,
                        contentDescription = stringResource(PlayerR.string.gallery_action_screenshot),
                        containerColor = tokens.hudFill,
                        contentColor = tokens.ink,
                        border = BorderStroke(0.5.dp, tokens.hudBorder),
                        hasDiffuseShadow = false,
                        size = 38.dp,
                        iconSize = 20.dp,
                    )
                }
            }

            AnimatedVisibility(
                visible = skipEnabled && isSkipMode,
                enter = fadeIn(animationSpec = tween(150)),
                exit = fadeOut(animationSpec = tween(120)),
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = 6.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = tokens.hudFill,
                    border = BorderStroke(0.5.dp, tokens.hudBorder),
                    modifier = Modifier.height(30.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GallerySegmentTab(
                            label = stringResource(PlayerR.string.gallery_tool_intro),
                            selected = mode == GalleryRangeMode.SKIP_INTRO,
                            configured = skipIntroCalibrated,
                            accent = skipAccent,
                            onClick = { onSelectMode(GalleryRangeMode.SKIP_INTRO) },
                        )
                        GallerySegmentTab(
                            label = stringResource(PlayerR.string.gallery_tool_outro),
                            selected = mode == GalleryRangeMode.SKIP_OUTRO,
                            configured = skipOutroCalibrated,
                            accent = skipAccent,
                            onClick = { onSelectMode(GalleryRangeMode.SKIP_OUTRO) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GallerySegmentTab(
    label: String,
    selected: Boolean,
    configured: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    val bgColor by animateColorAsState(
        targetValue = if (selected) accent.copy(alpha = 0.24f) else Color.Transparent,
        animationSpec = tween(140),
        label = "segment_bg",
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) accent else GyroPlayer.Tokens.ink.copy(alpha = 0.88f),
        animationSpec = tween(140),
        label = "segment_text",
    )

    Row(
        modifier = Modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (!selected && configured) {
            Box(
                modifier = Modifier
                    .size(4.dp)
                    .background(color = accent, shape = RoundedCornerShape(999.dp))
            )
        }
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = textColor,
            maxLines = 1,
        )
    }
}
