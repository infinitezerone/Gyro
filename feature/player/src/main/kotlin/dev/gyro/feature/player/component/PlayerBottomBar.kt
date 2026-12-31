package dev.gyro.feature.player.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.control.GyroCircleActionButton
import dev.gyro.core.designsystem.component.chrome.rememberGyroWindowMetrics
import dev.gyro.core.designsystem.theme.GyroPlayer
import dev.gyro.core.model.ChapterInfo
import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.time.formatDuration
import dev.gyro.engine.model.EditionInfo
import dev.gyro.engine.model.ResizeMode
import dev.gyro.feature.player.PlayerScrubState
import dev.gyro.feature.player.component.sheet.PlayerSheetRoute
import dev.gyro.feature.player.component.sheet.common.currentEditionShortLabel
import dev.gyro.core.designsystem.icon.GyroIcons

internal val PortraitBarBottomPadding = 20.dp
internal val PortraitControlRowHeight = 52.dp
internal val PortraitScrubRowHeight = 28.dp
internal val PortraitSideRowHeight = 48.dp
internal val PortraitSideRowBottomPadding = 62.dp
internal val PortraitSideRowHorizontalPadding = 10.dp
internal val PortraitActionButtonSize = 46.dp
internal val BottomTimeChapterRowHeight = 22.dp

/**
 * Ensures bottom controls clear system navigation bars / display cutouts without double-padding
 * when bars are visible or collapsing when bars are hidden in immersive mode.
 */
@Composable
internal fun rememberPlayerBottomPadding(isLandscape: Boolean): Dp {
    val basePadding = if (isLandscape) LandscapeBottomBarBottomPadding else PortraitBarBottomPadding
    val density = LocalDensity.current
    val bottomInsetDp = with(density) {
        WindowInsets.navigationBars
            .union(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Bottom)
            .getBottom(this)
            .toDp()
    }
    return maxOf(basePadding, bottomInsetDp + 8.dp)
}

/**
 * 沉浸式底部控制栏 (PlayerBottomBar)
 *
 * - 竖屏专属辅助行（仅竖屏显示）：左 [锁屏]、右 [截图]，无圆形底框纯白图标下沉收拢至下半区；
 * - 进度条左上角行：[当前时间 / 总时长或剩余时间]，有章节时在右侧以 `·` 衔接可点击的当前章节入口；
 * - 进度条行：全宽通栏自适应弹性进度条；
 * - 核心操作行：左 [播放/暂停/重播]，右 [字幕(横)] + [比例(横)] + [选集] + [倍速] + [全屏/退出全屏]。
 */
@Composable
fun PlayerBottomBar(
    isVisible: Boolean,
    isPlaying: Boolean,
    timePosMs: () -> Long,
    durationMs: () -> Long,
    bufferedPosMs: () -> Long,
    speed: Float,
    resizeMode: ResizeMode,
    scrubState: PlayerScrubState,
    onTogglePlayPause: () -> Unit,
    onSeekToFraction: (Float) -> Unit,
    onOpenSheetTab: (PlayerSheetRoute) -> Unit,
    onToggleOrientation: () -> Unit,
    modifier: Modifier = Modifier,
    previewPosMs: Long? = null,
    seekDeltaSeconds: Int? = null,
    seekDeltaToken: Long = 0L,
    fastForwardSpeed: Float? = null,
    isLandscape: Boolean = false,
    landscapeHorizontalInset: Dp = if (isLandscape) rememberLandscapeHorizontalInset() else 0.dp,
    isEnded: Boolean = false,
    subtitleEnabled: Boolean = true,
    onToggleSubtitle: () -> Unit = {},
    showDanmakuButton: Boolean = false,
    danmakuEnabled: Boolean = false,
    onToggleDanmaku: () -> Unit = {},
    abLoopASeconds: Double = -1.0,
    abLoopBSeconds: Double = -1.0,
    onClearAbLoop: () -> Unit = {},
    onToggleLock: () -> Unit = {},
    onScreenshot: () -> Unit = {},
    chapters: List<ChapterInfo> = emptyList(),
    skipIntroRange: SkipRange? = null,
    skipOutroRange: SkipRange? = null,
    onEnterPreciseSeeking: (Long) -> Unit = {},
    isScreenTransformed: Boolean = false,
    onResetScreenTransform: () -> Unit = {},
    showOrientationToggle: Boolean = true,
    showPlaylistButton: Boolean = true,
    showNextButton: Boolean = false,
    onPlayNext: () -> Unit = {},
    editions: List<EditionInfo> = emptyList(),
) {
    // 竖屏手指更好按，整体放大并抬高；横屏空间宽阔，保持紧凑并避开圆角与挖孔区域。
    val barBottomPadding = rememberPlayerBottomPadding(isLandscape = isLandscape)
    val controlRowHeight = if (isLandscape) 48.dp else PortraitControlRowHeight
    val actionSize = if (isLandscape) LandscapeActionButtonSize else PortraitActionButtonSize
    val actionIconSize = if (isLandscape) 25.dp else 27.dp
    val playIconSize = if (isLandscape) 34.dp else 36.dp
    val pauseIconSize = if (isLandscape) 30.dp else 32.dp
    val replayIconSize = if (isLandscape) 24.dp else 25.dp
    val timeFontSize = if (isLandscape) 14.sp else 15.sp
    val sideRowHeight = PortraitSideRowHeight
    val sideRowBottomPadding = PortraitSideRowBottomPadding

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (isLandscape) {
                    Modifier.padding(horizontal = landscapeHorizontalInset)
                } else {
                    Modifier.windowInsetsPadding(
                        WindowInsets.displayCutout
                            .union(WindowInsets.navigationBars)
                            .only(WindowInsetsSides.Horizontal)
                    )
                }
            )
            .padding(bottom = barBottomPadding)
    ) {
        val totalMs = durationMs()
        val activeOrPendingFraction = scrubState.displayFraction
        val rawPos = when {
            activeOrPendingFraction != null -> if (totalMs > 0L) (activeOrPendingFraction * totalMs).toLong() else 0L
            previewPosMs != null -> previewPosMs.coerceIn(0L, totalMs.coerceAtLeast(0L))
            else -> timePosMs()
        }
        val displayPos = if (activeOrPendingFraction == null && previewPosMs == null && isEnded && totalMs > 0L) totalMs else rawPos

        // 1. 竖屏先放临时胶囊（还原画面 / A-B 清除），再放锁屏/截图行，避免窄屏下与左右按钮挤压重叠。
        if (!isLandscape) {
            BottomBarTransientPills(
                isVisible = isVisible,
                isScreenTransformed = isScreenTransformed,
                onResetScreenTransform = onResetScreenTransform,
                abLoopASeconds = abLoopASeconds,
                abLoopBSeconds = abLoopBSeconds,
                padHours = totalMs >= 3_600_000L,
                onClearAbLoop = onClearAbLoop,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(bottom = 6.dp),
            )
            Box(modifier = Modifier.fillMaxWidth()) {
                if (!isVisible) {
                    Spacer(modifier = Modifier.height(sideRowHeight + sideRowBottomPadding))
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = PortraitSideRowHorizontalPadding)
                            .padding(bottom = sideRowBottomPadding)
                            .height(sideRowHeight),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        GyroCircleActionButton(
                            onClick = onToggleLock,
                            icon = GyroIcons.LockOpen,
                            contentDescription = stringResource(R.string.cd_lock),
                            size = actionSize,
                            iconSize = 25.dp,
                            containerColor = Color.Transparent,
                            contentColor = Color.White,
                            border = null,
                            hasDiffuseShadow = false
                        )

                        Spacer(modifier = Modifier.weight(1f))

                        GyroCircleActionButton(
                            onClick = onScreenshot,
                            icon = GyroIcons.Screenshot,
                            contentDescription = stringResource(R.string.cd_screenshot),
                            size = actionSize,
                            iconSize = 26.dp,
                            containerColor = Color.Transparent,
                            contentColor = Color.White,
                            border = null,
                            hasDiffuseShadow = false
                        )
                    }
                }
            }
        } else {
            BottomBarTransientPills(
                isVisible = isVisible,
                isScreenTransformed = isScreenTransformed,
                onResetScreenTransform = onResetScreenTransform,
                abLoopASeconds = abLoopASeconds,
                abLoopBSeconds = abLoopBSeconds,
                padHours = totalMs >= 3_600_000L,
                onClearAbLoop = onClearAbLoop,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(bottom = 8.dp),
            )
        }

        // 2. 进度条左上方：时间（当前 / 总时长或剩余时间）+ 章节入口（有章节时点右侧「· 章节名 ›」）
        var showRemainingTime by remember { mutableStateOf(false) }
        val padHours = totalMs >= 3_600_000L
        val currentText = formatDuration(displayPos, padHours = padHours)
        val totalOrRemainingText = if (showRemainingTime && totalMs > 0L) {
            "-" + formatDuration((totalMs - displayPos).coerceAtLeast(0L), padHours = padHours)
        } else {
            formatDuration(totalMs, padHours = padHours)
        }
        val activeChapter = remember(chapters, displayPos) {
            if (chapters.isEmpty()) null
            else chapters.lastOrNull { it.timeMs <= displayPos } ?: chapters.first()
        }
        val rowHorizontalPadding = if (isLandscape) LandscapeBarHorizontalExtra + 6.dp else 14.dp
        val textShadow = Shadow(color = Color.Black.copy(alpha = 0.85f), blurRadius = 6f)
        val rowLineHeight = (timeFontSize.value + 2f).sp
        val baseTextStyle = TextStyle(
            fontSize = timeFontSize,
            lineHeight = rowLineHeight,
            shadow = textShadow,
            platformStyle = PlatformTextStyle(includeFontPadding = false),
            lineHeightStyle = LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Center,
                trim = LineHeightStyle.Trim.Both,
            ),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(BottomTimeChapterRowHeight)
                .padding(horizontal = rowHorizontalPadding),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (isVisible) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .wrapContentHeight(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val timeText = remember(currentText, totalOrRemainingText) {
                        buildAnnotatedString {
                            withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = Color.White)) {
                                append(currentText)
                            }
                            withStyle(SpanStyle(fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.70f))) {
                                append(" / $totalOrRemainingText")
                            }
                        }
                    }
                    Text(
                        text = timeText,
                        style = baseTextStyle.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        modifier = Modifier
                            .alignByBaseline()
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(enabled = isVisible) { showRemainingTime = !showRemainingTime },
                    )

                    if (activeChapter != null) {
                        val chapterInteraction = remember { MutableInteractionSource() }
                        Text(
                            text = " · ",
                            style = baseTextStyle.copy(
                                fontWeight = FontWeight.Bold,
                                color = Color.White.copy(alpha = 0.55f),
                            ),
                            maxLines = 1,
                            modifier = Modifier.alignByBaseline(),
                        )
                        Text(
                            text = activeChapter.title.ifBlank { stringResource(R.string.sheet_tab_chapters) },
                            style = baseTextStyle.copy(
                                fontWeight = FontWeight.Medium,
                                color = Color.White.copy(alpha = 0.88f),
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f, fill = false)
                                .alignByBaseline()
                                .clickable(
                                    interactionSource = chapterInteraction,
                                    indication = null,
                                ) { onOpenSheetTab(PlayerSheetRoute.CHAPTERS) },
                        )
                        Icon(
                            imageVector = GyroIcons.ChevronRight,
                            contentDescription = stringResource(R.string.sheet_tab_chapters),
                            tint = Color.White.copy(alpha = 0.72f),
                            modifier = Modifier
                                .padding(start = 1.dp)
                                .size(15.dp)
                                .alignBy { (it.measuredHeight * 0.86f).roundToInt() }
                                .clickable(
                                    interactionSource = chapterInteraction,
                                    indication = null,
                                ) { onOpenSheetTab(PlayerSheetRoute.CHAPTERS) },
                        )
                    }
                }
            }
        }

        // 3. 通栏全宽进度条
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (!isLandscape) Modifier.height(PortraitScrubRowHeight) else Modifier)
                .padding(horizontal = rowHorizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerScrubBar(
                timePosMs = displayPos,
                durationMs = totalMs,
                bufferedPosMs = bufferedPosMs(),
                scrubState = scrubState,
                onSeekToFraction = onSeekToFraction,
                seekDeltaSeconds = seekDeltaSeconds,
                seekDeltaToken = seekDeltaToken,
                fastForwardSpeed = fastForwardSpeed,
                chapters = chapters,
                abLoopASeconds = abLoopASeconds,
                abLoopBSeconds = abLoopBSeconds,
                skipIntroRange = skipIntroRange,
                skipOutroRange = skipOutroRange,
                onEnterPreciseSeeking = onEnterPreciseSeeking,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // 4. 操作控制行
        if (isLandscape) {
            Spacer(modifier = Modifier.height(2.dp))
        }
        if (!isVisible) {
            Spacer(modifier = Modifier.height(controlRowHeight))
        } else {
            val windowWidthDp = rememberGyroWindowMetrics().widthDp
            val showInlineQuality = isLandscape || windowWidthDp >= 420.dp
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(controlRowHeight)
                    .padding(horizontal = if (isLandscape) LandscapeBarHorizontalExtra else 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 播放 / 暂停 / 重播
                GyroCircleActionButton(
                    onClick = onTogglePlayPause,
                    icon = when {
                        isPlaying -> GyroIcons.Pause
                        isEnded -> GyroIcons.Replay
                        else -> GyroIcons.Play
                    },
                    contentDescription = if (isPlaying) stringResource(R.string.cd_pause) else stringResource(R.string.cd_play),
                    size = actionSize,
                    iconSize = when {
                        isPlaying -> pauseIconSize
                        isEnded -> replayIconSize
                        else -> playIconSize
                    },
                    containerColor = Color.Transparent,
                    contentColor = Color.White,
                    border = null,
                    hasDiffuseShadow = false
                )

                // 下一个（仅存在下一集或开启列表循环时显示）
                if (showNextButton) {
                    Spacer(modifier = Modifier.width(if (isLandscape) 4.dp else 2.dp))
                    GyroCircleActionButton(
                        onClick = onPlayNext,
                        icon = GyroIcons.SkipNext,
                        contentDescription = stringResource(R.string.cd_next_video),
                        size = actionSize,
                        iconSize = actionIconSize,
                        containerColor = Color.Transparent,
                        contentColor = Color.White,
                        border = null,
                        hasDiffuseShadow = false,
                    )
                }

                Spacer(modifier = Modifier.weight(1f))

                // 选集入口（仅播放列表超过 1 项时显示，单文件播放不占位）
                if (showPlaylistButton) {
                    GyroCircleActionButton(
                        onClick = { onOpenSheetTab(PlayerSheetRoute.PLAYLIST) },
                        icon = GyroIcons.PlaylistPlay,
                        contentDescription = stringResource(R.string.cd_playlist),
                        size = actionSize,
                        iconSize = actionIconSize,
                        containerColor = Color.Transparent,
                        contentColor = Color.White,
                        border = null,
                        hasDiffuseShadow = false
                    )
                    Spacer(modifier = Modifier.width(if (isLandscape) 4.dp else 2.dp))
                }

                // 弹幕快开钮（按需出现：单击切换弹幕显隐，长按打开弹幕面板）
                if (showDanmakuButton) {
                    GyroCircleActionButton(
                        onClick = onToggleDanmaku,
                        onLongClick = { onOpenSheetTab(PlayerSheetRoute.DANMAKU) },
                        icon = GyroIcons.Danmaku,
                        contentDescription = stringResource(R.string.hub_group_danmaku),
                        size = actionSize,
                        iconSize = actionIconSize,
                        containerColor = Color.Transparent,
                        contentColor = if (danmakuEnabled) Color.White else Color.White.copy(alpha = 0.45f),
                        border = null,
                        hasDiffuseShadow = false,
                    )
                    Spacer(modifier = Modifier.width(if (isLandscape) 4.dp else 2.dp))
                }

                // 字幕快开钮（短按开关字幕，长按打开字幕面板；置于高频参数区与清晰度/倍速相邻）
                GyroCircleActionButton(
                    onClick = onToggleSubtitle,
                    onLongClick = { onOpenSheetTab(PlayerSheetRoute.SUBTITLES) },
                    icon = if (subtitleEnabled) GyroIcons.Subtitles else GyroIcons.SubtitlesOutline,
                    contentDescription = stringResource(R.string.sheet_tab_subtitles),
                    size = actionSize,
                    iconSize = actionIconSize,
                    containerColor = Color.Transparent,
                    contentColor = if (subtitleEnabled) Color.White else Color.White.copy(alpha = 0.45f),
                    border = null,
                    hasDiffuseShadow = false
                )
                Spacer(modifier = Modifier.width(if (isLandscape) 4.dp else 2.dp))

                // 清晰度（多码率/多版本流时在横屏及宽屏竖屏显示；窄屏竖屏收口至「更多」菜单）
                val qualityLabel = remember(editions) { currentEditionShortLabel(editions) }
                if (qualityLabel != null && showInlineQuality) {
                    PlayerTextActionButton(
                        text = qualityLabel,
                        onClick = { onOpenSheetTab(PlayerSheetRoute.QUALITY) }
                    )
                    Spacer(modifier = Modifier.width(if (isLandscape) 4.dp else 2.dp))
                }

                // 倍速
                val speedLabel = if (speed == 1.0f) "1.0x" else "${speed}x"
                PlayerTextActionButton(
                    text = speedLabel,
                    onClick = { onOpenSheetTab(PlayerSheetRoute.SPEED) }
                )

                // 全屏 / 退出全屏（仅在紧凑屏显示；大屏/展开折叠屏由系统窗口管理）
                if (showOrientationToggle) {
                    Spacer(modifier = Modifier.width(2.dp))

                    GyroCircleActionButton(
                        onClick = onToggleOrientation,
                        icon = if (isLandscape) GyroIcons.FullscreenExit else GyroIcons.FullscreenEnter,
                        contentDescription = if (isLandscape) {
                            stringResource(R.string.cd_exit_fullscreen)
                        } else {
                            stringResource(R.string.cd_enter_fullscreen)
                        },
                        size = actionSize,
                        iconSize = actionIconSize,
                        containerColor = Color.Transparent,
                        contentColor = Color.White,
                        border = null,
                        hasDiffuseShadow = false
                    )
                }
            }
        }
    }
}

/**
 * 纯平通透文字功能按键 (PlayerTextActionButton)
 * - 纯文字呈现，杜绝外嵌厚重胶囊和实线描边；
 * - 携带底层文字阴影保证高光背景下依然清晰；
 * - 支持平滑水波触控反馈。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlayerTextActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    color: Color = Color.White.copy(alpha = 0.95f),
    fontSize: TextUnit = 14.sp,
    fontWeight: FontWeight = FontWeight.SemiBold
) {
    val clickModifier = if (onLongClick != null) {
        Modifier.combinedClickable(
            role = Role.Button,
            onClick = onClick,
            onLongClick = onLongClick,
        )
    } else {
        Modifier.clickable(
            role = Role.Button,
            onClick = onClick,
        )
    }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 44.dp)
            .clip(RoundedCornerShape(6.dp))
            .then(clickModifier)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = TextStyle(
                fontSize = fontSize,
                fontWeight = fontWeight,
                color = color,
                fontFeatureSettings = "tnum",
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.85f),
                    blurRadius = 6f
                )
            ),
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun BottomBarTransientPills(
    isVisible: Boolean,
    isScreenTransformed: Boolean,
    onResetScreenTransform: () -> Unit,
    abLoopASeconds: Double,
    abLoopBSeconds: Double,
    padHours: Boolean,
    onClearAbLoop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RestoreScreenTransformPill(
            visible = isVisible && isScreenTransformed,
            onClick = onResetScreenTransform,
        )
        AbLoopActivePill(
            visible = isVisible && (abLoopASeconds >= 0.0 || abLoopBSeconds >= 0.0),
            abLoopASeconds = abLoopASeconds,
            abLoopBSeconds = abLoopBSeconds,
            padHours = padHours,
            onClick = onClearAbLoop,
        )
    }
}

@Composable
private fun AbLoopActivePill(
    visible: Boolean,
    abLoopASeconds: Double,
    abLoopBSeconds: Double,
    padHours: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = GyroPlayer.Tokens.timelineLoopAccent
    val label = when {
        abLoopASeconds >= 0.0 && abLoopBSeconds >= 0.0 ->
            "A-B ${formatDuration((abLoopASeconds * 1000.0).toLong(), padHours)}–${formatDuration((abLoopBSeconds * 1000.0).toLong(), padHours)}"
        abLoopASeconds >= 0.0 ->
            "A ${formatDuration((abLoopASeconds * 1000.0).toLong(), padHours)}"
        abLoopBSeconds >= 0.0 ->
            "B ${formatDuration((abLoopBSeconds * 1000.0).toLong(), padHours)}"
        else -> ""
    }
    var displayedLabel by remember { mutableStateOf("") }
    if (label.isNotEmpty()) {
        displayedLabel = label
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(160)) + expandHorizontally(
            animationSpec = tween(200),
            expandFrom = Alignment.CenterHorizontally,
        ),
        exit = fadeOut(animationSpec = tween(120)) + shrinkHorizontally(
            animationSpec = tween(200),
            shrinkTowards = Alignment.CenterHorizontally,
        ),
        modifier = modifier
    ) {
        Box(modifier = Modifier.padding(horizontal = 4.dp)) {
            Surface(
                onClick = onClick,
                shape = RoundedCornerShape(16.dp),
                color = Color.Black.copy(alpha = 0.70f),
                border = BorderStroke(0.6.dp, accent.copy(alpha = 0.75f)),
                shadowElevation = 4.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = GyroIcons.Repeat,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = displayedLabel,
                        style = TextStyle(
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            fontFeatureSettings = "tnum",
                        ),
                        maxLines = 1,
                        softWrap = false,
                    )
                    Icon(
                        imageVector = GyroIcons.Close,
                        contentDescription = stringResource(R.string.ab_loop_clear),
                        tint = Color.White.copy(alpha = 0.78f),
                        modifier = Modifier.size(13.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun RestoreScreenTransformPill(
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = tween(160)) + expandHorizontally(
            animationSpec = tween(200),
            expandFrom = Alignment.CenterHorizontally,
        ),
        exit = fadeOut(animationSpec = tween(120)) + shrinkHorizontally(
            animationSpec = tween(200),
            shrinkTowards = Alignment.CenterHorizontally,
        ),
        modifier = modifier
    ) {
        Box(modifier = Modifier.padding(horizontal = 4.dp)) {
            Surface(
                onClick = onClick,
                shape = RoundedCornerShape(16.dp),
                color = Color.Black.copy(alpha = 0.70f),
                border = BorderStroke(0.5.dp, Color.White.copy(alpha = 0.25f)),
                shadowElevation = 4.dp
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = GyroIcons.FitScreen,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = stringResource(R.string.action_restore_screen),
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}
