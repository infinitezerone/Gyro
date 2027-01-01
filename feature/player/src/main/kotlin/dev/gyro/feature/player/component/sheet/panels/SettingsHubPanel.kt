package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.settings.BackgroundPlaybackSwitchRow
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroNavigationRow
import dev.gyro.core.designsystem.component.settings.GyroQuickTile
import dev.gyro.core.designsystem.component.control.GyroSegmentedControl
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.settings.GyroSwitchRow
import dev.gyro.core.designsystem.component.settings.ScreenshotIncludeSubtitlesSwitchRow
import dev.gyro.core.designsystem.component.platform.rememberNotificationPermissionRequester
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.playback.session.PlaylistRepeatMode
import dev.gyro.core.playback.session.SleepTimerMode
import dev.gyro.core.model.PlaybackSpeed
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_BORDER_SIZE_DEFAULT
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipTimeline
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.time.formatDuration
import dev.gyro.engine.model.ResizeMode
import dev.gyro.feature.player.GalleryRangeMode
import dev.gyro.feature.player.R as PlayerR
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetRoute
import dev.gyro.feature.player.PlayerSettingsHubUiState
import dev.gyro.feature.player.component.sheet.common.SheetInlineSelectRow
import dev.gyro.feature.player.component.sheet.common.currentEditionShortLabel
import dev.gyro.feature.player.component.sheet.common.displayLabel
import dev.gyro.feature.player.component.sheet.common.shortCodecName
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

/**
 * Player sheet home:
 * 1. Top quick tiles: picture-in-picture, background audio, cast, add to collection;
 * 2. Core domains (video / audio / subtitles);
 * 3. Playback controls (two-row speed picker, single-row repeat mode picker, sleep timer, A-B loop, skip intro/outro);
 * 4. Switches and info (background playback, subtitles in screenshots, performance overlay, media info, app settings).
 */
@Composable
internal fun SettingsHubPanelContent(
    state: PlayerSettingsHubUiState,
    callbacks: PlayerSheetCallbacks,
    onNavigate: (PlayerSheetRoute) -> Unit,
    statsOverlayEnabled: Boolean,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 6.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        HubQuickActionRow(isCasting = state.isCasting, callbacks = callbacks)

        val onDownloadCurrentVideo = callbacks.onDownloadCurrentVideo
        if (state.canDownloadCurrentVideo && onDownloadCurrentVideo != null) {
            val notificationPermissionRequester = rememberNotificationPermissionRequester()
            GyroSettingsGroup {
                GyroNavigationRow(
                    title = stringResource(R.string.download_current_action),
                    icon = GyroIcons.ArrowDownward,
                    onClick = {
                        onDownloadCurrentVideo()
                        notificationPermissionRequester.requestIfNeeded()
                    },
                )
            }
        }

        CoreDomainsCard(
            state = state,
            onNavigate = onNavigate,
        )

        PlaybackModesGroup(
            state = state,
            callbacks = callbacks,
            onNavigate = onNavigate,
        )

        FooterActionsCard(
            state = state,
            callbacks = callbacks,
            onNavigate = onNavigate,
            statsOverlayEnabled = statsOverlayEnabled,
        )
    }
}

@Composable
private fun HubQuickActionRow(
    isCasting: Boolean,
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
            label = stringResource(PlayerR.string.sheet_quick_bg_audio_short),
            icon = GyroIcons.Headphones,
            selected = false,
            onClick = callbacks.onEnterBackgroundPlayback,
            modifier = Modifier.weight(1f),
        )
        GyroQuickTile(
            label = stringResource(R.string.sheet_quick_cast),
            icon = GyroIcons.Cast,
            selected = isCasting,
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
    state: PlayerSettingsHubUiState,
    callbacks: PlayerSheetCallbacks,
    onNavigate: (PlayerSheetRoute) -> Unit,
) {
    val timerBadge = formatSleepTimerBadge(state.sleepTimerMode, state.sleepTimerSecondsRemaining)
    val timerActive = state.sleepTimerMode !is SleepTimerMode.Off
    val speedModified = abs(state.currentSpeed - state.speedBaseline) >= 0.01f
    val repeatModes = listOf(
        PlaylistRepeatMode.STOP to R.string.loop_mode_stop,
        PlaylistRepeatMode.SEQUENTIAL to R.string.loop_mode_none,
        PlaylistRepeatMode.LOOP_ALL to R.string.loop_mode_all,
        PlaylistRepeatMode.LOOP_ONE to R.string.loop_mode_single,
    )

    GyroSettingsGroup {
        // 1. Speed: two rows (upper title goes to the fine-tune page, lower segmented capsules pick directly)
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onNavigate(PlayerSheetRoute.SPEED) }
                    .padding(horizontal = GyroDimens.ContentInset, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = GyroIcons.Speed,
                    contentDescription = null,
                    tint = if (speedModified) GyroColors.PrimaryLight else GyroColors.TextSecondary,
                    modifier = Modifier.size(GyroDimens.IconLeading),
                )
                Spacer(modifier = Modifier.width(GyroDimens.IconGap))
                Text(
                    text = stringResource(R.string.settings_playback_speed),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = GyroColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (speedModified) {
                    Text(
                        text = "${PlaybackSpeed.format(state.currentSpeed)}x",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = GyroColors.PrimaryLight,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Icon(
                    imageVector = GyroIcons.ChevronRight,
                    contentDescription = null,
                    tint = GyroColors.TextSecondary.copy(alpha = 0.55f),
                    modifier = Modifier.size(GyroDimens.Chevron),
                )
            }

            GyroSegmentedControl(
                options = PlaybackSpeed.shortcuts.map { "${PlaybackSpeed.format(it)}x" },
                selectedIndex = PlaybackSpeed.shortcuts.indexOfFirst { abs(state.currentSpeed - it) < 0.01f },
                onSelect = { idx -> callbacks.onSelectSpeed(PlaybackSpeed.shortcuts[idx]) },
                modifier = Modifier.padding(
                    start = GyroDimens.ContentInset,
                    end = GyroDimens.ContentInset,
                    bottom = 12.dp,
                ),
            )
        }

        GyroGroupDivider(insetStart = GyroDimens.DividerInset)

        // 2. Repeat mode: 52dp single-row picker
        SheetInlineSelectRow(
            title = stringResource(R.string.loop_mode_title),
            icon = when (state.playlistRepeatMode) {
                PlaylistRepeatMode.STOP -> GyroIcons.Pause
                PlaylistRepeatMode.SEQUENTIAL -> GyroIcons.PlaylistPlay
                PlaylistRepeatMode.LOOP_ALL -> GyroIcons.Repeat
                PlaylistRepeatMode.LOOP_ONE -> GyroIcons.RepeatOne
            },
            options = repeatModes.map { (_, labelRes) -> stringResource(labelRes) },
            selectedIndex = repeatModes.indexOfFirst { (mode, _) -> state.playlistRepeatMode == mode },
            onSelect = { idx -> callbacks.onSetPlaylistRepeatMode(repeatModes[idx].first) },
            titleHighlighted = state.playlistRepeatMode != PlaylistRepeatMode.SEQUENTIAL,
        )

        GyroGroupDivider(insetStart = GyroDimens.DividerInset)

        // 3. Sleep timer: subpage (preset list + bottom custom wheel)
        GyroNavigationRow(
            title = stringResource(R.string.sleep_timer_title),
            icon = GyroIcons.SleepTimer,
            value = timerBadge.takeIf { timerActive },
            valueHighlighted = timerActive,
            onClick = { onNavigate(PlayerSheetRoute.SLEEP_TIMER) },
        )

        // 4. A-B range loop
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
            onClick = { callbacks.onOpenGalleryMode(GalleryRangeMode.AB_LOOP) },
        )

        // 5. Skip intro/outro: opens the matching tool group in the frame-by-frame gallery directly; very short videos or live streams hide the entry.
        if (state.skipCalibrationAvailable && SkipTimeline.supportsCalibration(state.durationMs)) {
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)

            val skipProfile = state.skipProfile
            val skipSummary = when {
                skipProfile?.intro != null || skipProfile?.outro != null -> listOfNotNull(
                    skipProfile.intro?.let { "${stringResource(R.string.skip_intro_title)} ${formatSkipRange(it)}" },
                    skipProfile.outro?.let { "${stringResource(R.string.skip_outro_title)} ${formatSkipRange(it)}" },
                ).joinToString(" · ")
                else -> null
            }
            GyroNavigationRow(
                title = stringResource(PlayerR.string.skip_intro_outro_short),
                icon = GyroIcons.FastForward,
                value = skipSummary,
                valueHighlighted = skipProfile != null,
                onClick = { callbacks.onOpenGalleryMode(GalleryRangeMode.SKIP_INTRO) },
            )
        }
    }
}

@Composable
private fun CoreDomainsCard(
    state: PlayerSettingsHubUiState,
    onNavigate: (PlayerSheetRoute) -> Unit,
) {
    val aspectLabel = state.currentResizeMode
        .takeIf { it != ResizeMode.FIT }
        ?.displayLabel()
    val shaderLabel = when (val count = state.shaderState.activeShaders.size) {
        0 -> null
        1 -> state.shaderState.activeShaders.first().displayName
        else -> stringResource(R.string.shader_active_count_fmt, count)
    }
    val hasColorMod = state.hasColorModifications
    val colorTag = if (hasColorMod) stringResource(R.string.color_state_tuned) else null
    val videoModified = state.currentResizeMode != ResizeMode.FIT ||
        shaderLabel != null ||
        state.debandStrength.enabled ||
        state.deinterlace ||
        hasColorMod
    val videoSummary = listOfNotNull(aspectLabel, shaderLabel, colorTag)
        .joinToString(" · ")
        .ifBlank { null }

    val audioTrackName = state.audioTracks.firstOrNull { it.isSelected }?.title
    val roundedVol = round(state.softwareVolume).toInt()
    val volTag = if (roundedVol != round(state.softwareVolumeBaseline).toInt()) "$roundedVol%" else null
    val eqMod = state.eqGainsDb.any { abs(it) >= 0.05 }
    val audioDelayTag = if (abs(state.audioDelaySec) >= 0.05) formatDelayTag(state.audioDelaySec) else null
    val audioModified = volTag != null ||
        state.nightMode ||
        eqMod ||
        audioDelayTag != null ||
        state.stereoDownmix ||
        state.audioNormalizeDownmix ||
        state.dialogueBoost ||
        state.headphoneCrossfeed ||
        state.audioChannelMode != dev.gyro.core.model.AudioChannelMode.STEREO ||
        state.audioPassthrough
    val audioSummary = listOfNotNull(audioTrackName, volTag, audioDelayTag)
        .joinToString(" · ")
        .ifBlank { null }

    val primarySub = state.subtitleTracks.firstOrNull { it.isSelected }?.title
    val secondarySubId = state.effectiveSecondarySubId
    val subBase = when {
        primarySub != null && secondarySubId > 0 -> {
            val sec = state.subtitleTracks.firstOrNull { it.id == secondarySubId }?.title
                ?: stringResource(R.string.track_secondary_subtitle)
            "$primarySub + $sec"
        }
        primarySub != null -> primarySub
        else -> null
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
    val subSummary = listOfNotNull(subBase, subDelayTag)
        .joinToString(" · ")
        .ifBlank { null }

    val qualityLabel = currentEditionShortLabel(state.editions)
    GyroSettingsGroup {
        if (qualityLabel != null) {
            GyroNavigationRow(
                title = stringResource(R.string.player_quality_title),
                icon = GyroIcons.Tune,
                value = qualityLabel,
                valueHighlighted = true,
                onClick = { onNavigate(PlayerSheetRoute.QUALITY) },
            )
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
        }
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
        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
        val danmakuSummary = when {
            !state.danmakuEnabled -> null
            state.danmakuState.items.isNotEmpty() ->
                stringResource(R.string.danmaku_summary_count_fmt, state.danmakuState.items.size)
            else -> stringResource(R.string.common_on)
        }
        GyroNavigationRow(
            title = stringResource(R.string.hub_group_danmaku),
            icon = GyroIcons.Danmaku,
            value = danmakuSummary,
            valueHighlighted = state.danmakuEnabled,
            onClick = { onNavigate(PlayerSheetRoute.DANMAKU) },
        )
    }
}

@Composable
private fun FooterActionsCard(
    state: PlayerSettingsHubUiState,
    callbacks: PlayerSheetCallbacks,
    onNavigate: (PlayerSheetRoute) -> Unit,
    statsOverlayEnabled: Boolean,
) {
    val codecText = state.mediaInfo?.videoCodec?.let { shortCodecName(it) }?.ifBlank { null }
    val resolutionText = if (state.videoWidth > 0) "${state.videoHeight}P" else null
    val mediaSummary = listOfNotNull(resolutionText, codecText).joinToString(" · ")
    GyroSettingsGroup {
        BackgroundPlaybackSwitchRow(
            checked = state.backgroundAudio,
            onCheckedChange = callbacks.onToggleBackgroundAudio,
        )
        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
        GyroNavigationRow(
            title = stringResource(R.string.cd_screenshot),
            icon = GyroIcons.Screenshot,
            onClick = callbacks.onScreenshot,
        )
        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
        ScreenshotIncludeSubtitlesSwitchRow(
            checked = state.screenshotIncludeSubtitles,
            onCheckedChange = callbacks.onToggleScreenshotIncludeSubtitles,
        )
        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
        GyroSwitchRow(
            title = stringResource(R.string.stats_overlay_screen_title),
            icon = GyroIcons.Monitoring,
            checked = statsOverlayEnabled,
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
