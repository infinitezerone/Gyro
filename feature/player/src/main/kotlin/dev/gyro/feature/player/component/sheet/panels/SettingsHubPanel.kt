package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.BackgroundPlaybackSwitchRow
import dev.gyro.core.designsystem.component.GyroActionRow
import dev.gyro.core.designsystem.component.GyroChip
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroNavigationRow
import dev.gyro.core.designsystem.component.GyroQuickTile
import dev.gyro.core.designsystem.component.GyroSegmentedControl
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.ScreenshotIncludeSubtitlesSwitchRow
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.domain.session.PlaylistRepeatMode
import dev.gyro.core.domain.session.SleepTimerMode
import dev.gyro.core.model.PlaybackSpeed
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_BORDER_SIZE_DEFAULT
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipTimeline
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.engine.model.ResizeMode
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetRoute
import dev.gyro.feature.player.component.sheet.PlayerSheetUiState
import dev.gyro.feature.player.component.sheet.common.displayLabel
import dev.gyro.feature.player.component.sheet.common.shortCodecName
import dev.gyro.core.model.time.formatDuration
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

/**
 * 播放页抽屉首页 (SettingsHubPanel)。
 *
 * 保持极简两层结构（首页 <-> 各专注领域页，无三级页、无返回键）：
 * 1. 顶部纯动作磁贴：画中画、后台听视频、投屏、加入合集；
 * 2. 倍速卡片 + 播放控制（循环、定时关闭平铺 Chips、后台/截图开关、A-B 循环、跳过片头尾）；
 * 3. 三大核心领域（画面 / 声音 / 字幕）：点进后在单一页面内按分块标题直接平铺所有配置；
 * 4. 实时统计开关 + 媒体信息 + 应用设置。
 */
@Composable
internal fun SettingsHubPanelContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    onNavigate: (PlayerSheetRoute) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 6.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
    ) {
        HubQuickActionRow(callbacks = callbacks)

        SpeedQuickCard(
            currentSpeed = state.currentSpeed,
            onSelectSpeed = callbacks.onSelectSpeed,
            onOpenFineTune = { onNavigate(PlayerSheetRoute.SPEED) },
        )

        PlaybackModesGroup(
            state = state,
            callbacks = callbacks,
            onNavigate = onNavigate,
        )

        CoreDomainsCard(
            state = state,
            onNavigate = onNavigate,
        )

        FooterActionsCard(
            state = state,
            callbacks = callbacks,
            onNavigate = onNavigate,
        )
    }
}

@Composable
private fun HubQuickActionRow(
    callbacks: PlayerSheetCallbacks,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GyroQuickTile(
            label = stringResource(R.string.sheet_quick_pip),
            icon = GyroIcons.Pip,
            selected = false,
            onClick = callbacks.onEnterPip,
            modifier = Modifier.weight(1f),
        )
        GyroQuickTile(
            label = stringResource(R.string.sheet_quick_bg_audio),
            icon = GyroIcons.Headphones,
            selected = false,
            onClick = callbacks.onEnterBackgroundPlayback,
            modifier = Modifier.weight(1f),
        )
        GyroQuickTile(
            label = stringResource(R.string.sheet_quick_cast),
            icon = GyroIcons.Cast,
            selected = false,
            onClick = callbacks.onCast,
            modifier = Modifier.weight(1f),
        )
        GyroQuickTile(
            label = stringResource(R.string.action_add_favorite),
            icon = GyroIcons.Star,
            selected = false,
            onClick = callbacks.onAddToCollection,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PlaybackModesGroup(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    onNavigate: (PlayerSheetRoute) -> Unit,
) {
    val timerBadge = when (state.sleepTimerMode) {
        is SleepTimerMode.EndOfCurrentEpisode -> stringResource(R.string.sleep_timer_end_of_episode_badge)
        is SleepTimerMode.AfterDuration -> {
            val rem = state.sleepTimerSecondsRemaining
            val hours = rem / 3600L
            val minutes = (rem % 3600L) / 60L
            val seconds = rem % 60L
            if (hours > 0L) {
                String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format(Locale.US, "%02d:%02d", minutes, seconds)
            }
        }
        SleepTimerMode.Off -> stringResource(R.string.sleep_timer_off)
    }
    val timerActive = state.sleepTimerMode !is SleepTimerMode.Off

    var showCustomDialog by rememberSaveable { mutableStateOf(false) }

    GyroSettingsGroup {
        // 1. 循环模式：三态平铺直选，消除连点盲盒
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = when (state.playlistRepeatMode) {
                        PlaylistRepeatMode.STOP -> GyroIcons.Pause
                        PlaylistRepeatMode.SEQUENTIAL -> GyroIcons.PlaylistPlay
                        PlaylistRepeatMode.LOOP_ALL -> GyroIcons.Repeat
                        PlaylistRepeatMode.LOOP_ONE -> GyroIcons.RepeatOne
                    },
                    contentDescription = null,
                    tint = if (state.playlistRepeatMode != PlaylistRepeatMode.SEQUENTIAL) {
                        GyroColors.PrimaryLight
                    } else {
                        GyroColors.TextSecondary
                    },
                    modifier = Modifier.size(GyroDimens.IconLeading),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = stringResource(R.string.loop_mode_title),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = GyroColors.TextPrimary,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            val loopScrollState = rememberScrollState()
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(loopScrollState)
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        PlaylistRepeatMode.STOP to R.string.loop_mode_stop,
                        PlaylistRepeatMode.SEQUENTIAL to R.string.loop_mode_none,
                        PlaylistRepeatMode.LOOP_ALL to R.string.loop_mode_all,
                        PlaylistRepeatMode.LOOP_ONE to R.string.loop_mode_single,
                    ).forEach { (mode, labelRes) ->
                        GyroChip(
                            label = stringResource(labelRes),
                            selected = state.playlistRepeatMode == mode,
                            onClick = { callbacks.onSetPlaylistRepeatMode(mode) },
                        )
                    }
                }
                if (loopScrollState.canScrollBackward) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .width(28.dp)
                            .height(34.dp)
                            .background(
                                Brush.horizontalGradient(
                                    listOf(GyroColors.PanelCard.copy(alpha = 0.95f), Color.Transparent),
                                ),
                            ),
                    )
                }
                if (loopScrollState.canScrollForward) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(28.dp)
                            .height(34.dp)
                            .background(
                                Brush.horizontalGradient(
                                    listOf(Color.Transparent, GyroColors.PanelCard.copy(alpha = 0.95f)),
                                ),
                            ),
                    )
                }
            }
        }

        GyroGroupDivider(insetStart = GyroDimens.DividerInset)

        // 2. 后台播放：全局设置与抽屉共用开关行
        BackgroundPlaybackSwitchRow(
            checked = state.backgroundAudio,
            onCheckedChange = callbacks.onToggleBackgroundAudio,
        )

        GyroGroupDivider(insetStart = GyroDimens.DividerInset)

        ScreenshotIncludeSubtitlesSwitchRow(
            checked = state.screenshotIncludeSubtitles,
            onCheckedChange = callbacks.onToggleScreenshotIncludeSubtitles,
        )

        GyroGroupDivider(insetStart = GyroDimens.DividerInset)

        // 3. 定时关闭：直接平铺预设 Chips，告别点击展开/收起
        val matchesPreset = listOf(15, 30, 60).any {
            state.sleepTimerMode is SleepTimerMode.AfterDuration &&
                state.sleepTimerSecondsRemaining in (it * 60 - 5L)..(it * 60L)
        }
        val isCustomTimer = state.sleepTimerMode is SleepTimerMode.AfterDuration &&
            state.sleepTimerSecondsRemaining > 0L && !matchesPreset
        val customMinutes = if (state.sleepTimerSecondsRemaining > 0L) {
            ((state.sleepTimerSecondsRemaining + 59L) / 60L).toInt()
        } else {
            45
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = GyroIcons.SleepTimer,
                    contentDescription = null,
                    tint = if (timerActive) GyroColors.PrimaryLight else GyroColors.TextSecondary,
                    modifier = Modifier.size(GyroDimens.IconLeading),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = stringResource(R.string.sleep_timer_title),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = GyroColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (timerActive) {
                    Text(
                        text = timerBadge,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = GyroColors.PrimaryLight,
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(
                        0 to stringResource(R.string.sleep_timer_off),
                        15 to stringResource(R.string.sleep_timer_15m),
                        30 to stringResource(R.string.sleep_timer_30m),
                    ).forEach { (minutes, label) ->
                        val isSelected = (minutes == 0 && state.sleepTimerMode is SleepTimerMode.Off) ||
                            (minutes > 0 && state.sleepTimerMode is SleepTimerMode.AfterDuration &&
                                state.sleepTimerSecondsRemaining in (minutes * 60 - 5L)..(minutes * 60L))
                        GyroChip(
                            label = label,
                            selected = isSelected,
                            onClick = { callbacks.onSetSleepTimer(minutes) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    GyroChip(
                        label = stringResource(R.string.sleep_timer_60m),
                        selected = state.sleepTimerMode is SleepTimerMode.AfterDuration &&
                            state.sleepTimerSecondsRemaining in (60 * 60 - 5L)..(60 * 60L),
                        onClick = { callbacks.onSetSleepTimer(60) },
                        modifier = Modifier.weight(1f),
                    )
                    GyroChip(
                        label = stringResource(R.string.sleep_timer_end_of_episode),
                        selected = state.sleepTimerMode is SleepTimerMode.EndOfCurrentEpisode,
                        onClick = { callbacks.onSetSleepTimerEndOfEpisode() },
                        modifier = Modifier.weight(1f),
                    )
                    val customChipLabel = if (isCustomTimer) {
                        "${customMinutes}m"
                    } else {
                        stringResource(R.string.sleep_timer_custom)
                    }
                    GyroChip(
                        label = customChipLabel,
                        selected = isCustomTimer,
                        onClick = { showCustomDialog = true },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // 4. A-B 区间循环：随时查看/设为当前/清除，不用盲找上滑胶卷
        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
        val abLoopSummary = when {
            state.abLoopASeconds >= 0 && state.abLoopBSeconds >= 0 ->
                "${formatDuration((state.abLoopASeconds * 1000).toLong())} → ${formatDuration((state.abLoopBSeconds * 1000).toLong())}"
            state.abLoopASeconds >= 0 ->
                "A ${formatDuration((state.abLoopASeconds * 1000).toLong())}"
            state.abLoopBSeconds >= 0 ->
                "B ${formatDuration((state.abLoopBSeconds * 1000).toLong())}"
            else -> ""
        }
        GyroNavigationRow(
            title = stringResource(R.string.ab_loop_title),
            icon = GyroIcons.Repeat,
            value = abLoopSummary,
            valueHighlighted = abLoopSummary.isNotBlank(),
            onClick = { onNavigate(PlayerSheetRoute.AB_LOOP) },
        )

        // 5. 跳过片头/片尾：仅时长 >= 60s 时展示入口；过短的短视频或直播流直接隐藏。
        if (SkipTimeline.supportsCalibration(state.durationMs)) {
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)

            val skipProfile = state.skipProfile
            val skipSummary = when {
                skipProfile?.intro != null || skipProfile?.outro != null -> listOfNotNull(
                    skipProfile.intro?.let { "${stringResource(R.string.skip_intro_title)} ${formatSkipRange(it)}" },
                    skipProfile.outro?.let { "${stringResource(R.string.skip_outro_title)} ${formatSkipRange(it)}" },
                ).joinToString(" · ")
                else -> stringResource(R.string.skip_intro_outro_off)
            }
            GyroNavigationRow(
                title = stringResource(R.string.skip_intro_outro_title),
                icon = GyroIcons.FastForward,
                value = skipSummary,
                valueHighlighted = skipProfile != null,
                onClick = { onNavigate(PlayerSheetRoute.SKIP) },
            )
        }
    }

    if (showCustomDialog) {
        val initialDialogMins = if (state.sleepTimerSecondsRemaining > 0L) {
            ((state.sleepTimerSecondsRemaining + 59L) / 60L).toInt()
        } else {
            45
        }
        SleepTimerCustomDialog(
            initialMinutes = initialDialogMins,
            onDismiss = { showCustomDialog = false },
            onConfirm = { minutes ->
                showCustomDialog = false
                callbacks.onSetSleepTimer(minutes)
            },
        )
    }
}

@Composable
private fun SpeedQuickCard(
    currentSpeed: Float,
    onSelectSpeed: (Float) -> Unit,
    onOpenFineTune: () -> Unit,
) {
    val speedModified = abs(currentSpeed - 1.0f) >= 0.01f

    GyroSettingsGroup {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenFineTune)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = GyroIcons.Speed,
                contentDescription = null,
                tint = if (speedModified) GyroColors.PrimaryLight else GyroColors.TextSecondary,
                modifier = Modifier.size(GyroDimens.IconLeading),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = stringResource(R.string.settings_playback_speed),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = GyroColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "${PlaybackSpeed.format(currentSpeed)}x",
                fontSize = 13.sp,
                fontWeight = if (speedModified) FontWeight.Medium else FontWeight.Normal,
                color = if (speedModified) GyroColors.PrimaryLight else GyroColors.TextSecondary,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = GyroIcons.ChevronRight,
                contentDescription = null,
                tint = GyroColors.TextSecondary.copy(alpha = 0.55f),
                modifier = Modifier.size(GyroDimens.Chevron),
            )
        }

        GyroSegmentedControl(
            options = PlaybackSpeed.shortcuts.map { "${PlaybackSpeed.format(it)}x" },
            selectedIndex = PlaybackSpeed.shortcuts.indexOfFirst { abs(currentSpeed - it) < 0.01f },
            onSelect = { idx -> onSelectSpeed(PlaybackSpeed.shortcuts[idx]) },
            modifier = Modifier.padding(
                start = GyroDimens.ContentInset,
                end = GyroDimens.ContentInset,
                bottom = 12.dp,
            ),
        )
    }
}

@Composable
private fun CoreDomainsCard(
    state: PlayerSheetUiState,
    onNavigate: (PlayerSheetRoute) -> Unit,
) {
    val aspectLabel = state.currentResizeMode.displayLabel()
    val shaderLabel = when (val count = state.shaderState.activeShaders.size) {
        0 -> null
        1 -> state.shaderState.activeShaders.first().displayName
        else -> stringResource(R.string.shader_active_count_fmt, count)
    }
    val hasColorMod = state.brightness != 0 || state.contrast != 0 || state.saturation != 0
    val colorTag = if (hasColorMod) stringResource(R.string.color_state_tuned) else null
    val videoModified = state.currentResizeMode != ResizeMode.FIT ||
        shaderLabel != null ||
        state.debandStrength.enabled ||
        state.deinterlace ||
        hasColorMod
    val videoSummary = listOfNotNull(aspectLabel, shaderLabel, colorTag).joinToString(" · ")

    val audioTrackName = state.audioTracks.firstOrNull { it.isSelected }?.title
        ?: stringResource(R.string.track_none_audio)
    val roundedVol = round(state.softwareVolume).toInt()
    val volTag = if (roundedVol != 100) "$roundedVol%" else null
    val eqMod = state.eqGainsDb.any { abs(it) >= 0.05 }
    val audioDelayTag = if (abs(state.audioDelaySec) >= 0.05) formatDelayTag(state.audioDelaySec) else null
    val audioModified = volTag != null ||
        state.nightMode ||
        eqMod ||
        audioDelayTag != null ||
        state.stereoDownmix ||
        state.audioNormalizeDownmix ||
        state.audioPassthrough
    val audioSummary = listOfNotNull(audioTrackName, volTag, audioDelayTag).joinToString(" · ")

    val primarySub = state.subtitleTracks.firstOrNull { it.isSelected }?.title
    val secondarySubId = state.effectiveSecondarySubId
    val subBase = when {
        primarySub != null && secondarySubId > 0 -> {
            val sec = state.subtitleTracks.firstOrNull { it.id == secondarySubId }?.title
                ?: stringResource(R.string.track_secondary_subtitle)
            "$primarySub + $sec"
        }
        primarySub != null -> primarySub
        else -> stringResource(R.string.common_off)
    }
    val subDelayTag = if (abs(state.subDelaySec) >= 0.05) formatDelayTag(state.subDelaySec) else null
    val subModified = primarySub != null ||
        secondarySubId > 0 ||
        subDelayTag != null ||
        abs(state.subScale - 1.0) >= 0.05 ||
        state.subPos != 100L ||
        state.subAssOverrideMode != SubAssOverrideMode.RESPECT ||
        !state.subColor.equals(SUBTITLE_COLOR_WHITE, ignoreCase = true) ||
        abs(state.subBorderSize - SUBTITLE_BORDER_SIZE_DEFAULT) >= 0.05 ||
        !state.subBackColor.equals(SUBTITLE_BACK_COLOR_TRANSPARENT, ignoreCase = true) ||
        !state.subCodepage.equals(SUBTITLE_CODEPAGE_AUTO, ignoreCase = true) ||
        state.subtitleFontFamily.isNotBlank()
    val subSummary = listOfNotNull(subBase, subDelayTag).joinToString(" · ")

    GyroSettingsGroup {
        GyroNavigationRow(
            title = stringResource(R.string.hub_group_video),
            icon = GyroIcons.FitScreen,
            value = videoSummary,
            valueHighlighted = videoModified,
            onClick = { onNavigate(PlayerSheetRoute.VIDEO) },
        )
        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
        GyroNavigationRow(
            title = stringResource(R.string.hub_group_audio),
            icon = GyroIcons.AudioTrack,
            value = audioSummary,
            valueHighlighted = audioModified,
            onClick = { onNavigate(PlayerSheetRoute.AUDIO) },
        )
        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
        GyroNavigationRow(
            title = stringResource(R.string.hub_group_subtitles),
            icon = GyroIcons.Subtitles,
            value = subSummary,
            valueHighlighted = subModified,
            onClick = { onNavigate(PlayerSheetRoute.SUBTITLES) },
        )
    }
}

@Composable
private fun FooterActionsCard(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    onNavigate: (PlayerSheetRoute) -> Unit,
) {
    val codecText = state.mediaInfo?.videoCodec?.let { shortCodecName(it) }?.ifBlank { null }
    val resolutionText = if (state.videoWidth > 0) "${state.videoHeight}P" else null
    val mediaSummary = listOfNotNull(resolutionText, codecText).joinToString(" · ")

    GyroSettingsGroup {
        GyroSwitchRow(
            title = stringResource(R.string.stats_overlay_screen_title),
            icon = GyroIcons.Monitoring,
            checked = state.statsOverlayEnabled,
            onCheckedChange = callbacks.onToggleStatsOverlay,
        )
        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
        GyroNavigationRow(
            title = stringResource(R.string.page_stats_info),
            icon = GyroIcons.Info,
            value = mediaSummary.ifBlank { null },
            onClick = { onNavigate(PlayerSheetRoute.STATS_INFO) },
        )
        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
        GyroNavigationRow(
            title = stringResource(R.string.app_settings),
            icon = GyroIcons.Settings,
            onClick = callbacks.onOpenFullSettings,
        )
    }
}

private fun formatSkipRange(range: SkipRange): String =
    "${formatDuration(range.startMs)}–${formatDuration(range.endMs)}"

private fun formatDelayTag(seconds: Double): String =
    String.format(Locale.US, "%+.1fs", seconds)

@Composable
private fun SleepTimerCustomDialog(
    initialMinutes: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var minutesText by remember { mutableStateOf(initialMinutes.coerceIn(1, 720).toString()) }
    val parsedMinutes = minutesText.toIntOrNull()?.coerceIn(1, 720) ?: 0
    val hours = parsedMinutes / 60
    val mins = parsedMinutes % 60
    val approxText = if (hours > 0) {
        stringResource(R.string.sleep_timer_custom_approx_hours_mins, hours, mins)
    } else {
        stringResource(R.string.sleep_timer_custom_approx_mins, mins)
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = GyroColors.PanelCardElevated,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.sleep_timer_custom_dialog_title),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = GyroColors.TextPrimary,
                )

                Spacer(modifier = Modifier.height(16.dp))

                // 输入区域
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = GyroColors.PanelTrack,
                    border = BorderStroke(1.dp, GyroColors.PrimaryLight.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        BasicTextField(
                            value = minutesText,
                            onValueChange = { input ->
                                val digitsOnly = input.filter { it.isDigit() }.take(3)
                                minutesText = digitsOnly
                            },
                            textStyle = TextStyle(
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                                color = GyroColors.TextPrimary,
                                textAlign = TextAlign.Center,
                            ),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done,
                            ),
                            cursorBrush = SolidColor(GyroColors.PrimaryLight),
                            modifier = Modifier.widthIn(min = 40.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.sleep_timer_custom_unit),
                            fontSize = 14.sp,
                            color = GyroColors.TextSecondary,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = approxText,
                    fontSize = 12.sp,
                    color = GyroColors.TextMuted,
                )

                Spacer(modifier = Modifier.height(16.dp))

                // 快捷累加按钮
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf(
                        10 to stringResource(R.string.sleep_timer_custom_add_10m),
                        30 to stringResource(R.string.sleep_timer_custom_add_30m),
                        60 to stringResource(R.string.sleep_timer_custom_add_60m),
                    ).forEach { (addMins, label) ->
                        GyroChip(
                            label = label,
                            selected = false,
                            onClick = {
                                val current = minutesText.toIntOrNull() ?: 0
                                minutesText = (current + addMins).coerceAtMost(720).toString()
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                // 底部动作行
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) {
                        Text(
                            text = stringResource(R.string.action_cancel),
                            color = GyroColors.TextSecondary,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            if (parsedMinutes > 0) {
                                onConfirm(parsedMinutes)
                            }
                        },
                        enabled = parsedMinutes > 0,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = GyroColors.Primary,
                            contentColor = GyroColors.OnPrimary,
                        ),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.action_start_timer),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun AbLoopSubPanelContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
) {
    val durationMs = state.durationMs.coerceAtLeast(0L)
    val padHours = durationMs >= 3_600_000L
    val currentMs = state.currentTimePosMs.coerceAtLeast(0L)
    val currentTimeText = formatDuration(currentMs, padHours = padHours)
    val aMs = if (state.abLoopASeconds >= 0) (state.abLoopASeconds * 1000.0).toLong() else -1L
    val bMs = if (state.abLoopBSeconds >= 0) (state.abLoopBSeconds * 1000.0).toLong() else -1L
    val hasPointA = aMs >= 0L
    val hasPointB = bMs >= 0L

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
    ) {
        // 1. 核心标定区：当前进度 + A/B 端点状态（已设点支持点击跳转） + 设为当前 + 1s 步进微调
        GyroSettingsGroup {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.ab_loop_current_pos),
                    fontSize = 12.sp,
                    color = GyroColors.TextSecondary,
                )
                Text(
                    text = currentTimeText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = GyroColors.TextPrimary,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AbLoopPointCard(
                    title = stringResource(R.string.ab_loop_point_a),
                    timeText = if (hasPointA) formatDuration(aMs, padHours = padHours) else stringResource(R.string.ab_loop_unset),
                    active = hasPointA,
                    onClick = if (hasPointA) { { callbacks.onSeekToMs(aMs) } } else null,
                    modifier = Modifier.weight(1f),
                )
                AbLoopPointCard(
                    title = stringResource(R.string.ab_loop_point_b),
                    timeText = if (hasPointB) formatDuration(bMs, padHours = padHours) else stringResource(R.string.ab_loop_unset),
                    active = hasPointB,
                    onClick = if (hasPointB) { { callbacks.onSeekToMs(bMs) } } else null,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GyroChip(
                    label = stringResource(R.string.ab_loop_mark_a),
                    selected = hasPointA,
                    onClick = { callbacks.onSetAbLoopA(currentMs) },
                    modifier = Modifier.weight(1f),
                )
                GyroChip(
                    label = stringResource(R.string.ab_loop_mark_b),
                    selected = hasPointB,
                    onClick = { callbacks.onSetAbLoopB(currentMs) },
                    modifier = Modifier.weight(1f),
                )
            }

            if (hasPointA) {
                GyroGroupDivider(insetStart = GyroDimens.ContentInset, insetEnd = GyroDimens.ContentInset)
                AbLoopNudgeRow(
                    label = stringResource(R.string.ab_loop_adjust_a),
                    onMinus1s = {
                        val next = (aMs - 1_000L).coerceAtLeast(0L)
                        callbacks.onSetAbLoopA(next)
                    },
                    onPlus1s = {
                        val maxMs = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                        val next = (aMs + 1_000L).coerceAtMost(maxMs)
                        callbacks.onSetAbLoopA(next)
                    },
                )
            }

            if (hasPointB) {
                GyroGroupDivider(insetStart = GyroDimens.ContentInset, insetEnd = GyroDimens.ContentInset)
                AbLoopNudgeRow(
                    label = stringResource(R.string.ab_loop_adjust_b),
                    onMinus1s = {
                        val next = (bMs - 1_000L).coerceAtLeast(0L)
                        callbacks.onSetAbLoopB(next)
                    },
                    onPlus1s = {
                        val maxMs = if (durationMs > 0L) durationMs else Long.MAX_VALUE
                        val next = (bMs + 1_000L).coerceAtMost(maxMs)
                        callbacks.onSetAbLoopB(next)
                    },
                )
            }
        }

        // 2. 辅助动作：跳去缩略图画廊逐帧定界 / 清除循环
        GyroSettingsGroup {
            GyroActionRow(
                title = stringResource(R.string.ab_loop_open_gallery),
                subtitle = stringResource(R.string.ab_loop_open_gallery_desc),
                icon = GyroIcons.Movie,
                onClick = callbacks.onOpenPreciseSeekingGallery,
            )
            if (hasPointA || hasPointB) {
                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                GyroActionRow(
                    title = stringResource(R.string.ab_loop_clear),
                    icon = GyroIcons.Close,
                    onClick = callbacks.onClearAbLoop,
                )
            }
        }
    }
}

@Composable
private fun AbLoopPointCard(
    title: String,
    timeText: String,
    active: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (active) {
        GyroColors.Primary.copy(alpha = 0.14f)
    } else {
        GyroColors.SurfaceVariant
    }
    val shape = RoundedCornerShape(10.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(containerColor)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = title,
            fontSize = 11.sp,
            color = if (active) GyroColors.PrimaryLight else GyroColors.TextSecondary,
        )
        Text(
            text = timeText,
            fontSize = 14.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) GyroColors.TextPrimary else GyroColors.TextMuted,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

@Composable
private fun AbLoopNudgeRow(
    label: String,
    onMinus1s: () -> Unit,
    onPlus1s: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            color = GyroColors.TextSecondary,
            modifier = Modifier.weight(1f),
        )
        GyroChip(
            label = stringResource(R.string.ab_loop_step_minus_1s),
            selected = false,
            onClick = onMinus1s,
        )
        GyroChip(
            label = stringResource(R.string.ab_loop_step_plus_1s),
            selected = false,
            onClick = onPlus1s,
        )
    }
}
