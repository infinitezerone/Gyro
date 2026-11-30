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
import dev.gyro.core.designsystem.component.GyroChip
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroNavigationRow
import dev.gyro.core.designsystem.component.GyroQuickTile
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.domain.session.PlaylistRepeatMode
import dev.gyro.core.model.GlslShader
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_BORDER_SIZE_DEFAULT
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.engine.model.ResizeMode
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetRoute
import dev.gyro.feature.player.component.sheet.PlayerSheetUiState
import dev.gyro.feature.player.component.sheet.common.displayLabel
import dev.gyro.feature.player.component.sheet.common.shortCodecName
import java.util.Locale
import dev.gyro.core.designsystem.component.GyroFineTuneSliderRow
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt

private val HubSpeedPresets = listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f, 4.0f)

/**
 * 播放页抽屉首页 (SettingsHubPanel)。
 *
 * 按渐进式披露与“纯动作归磁贴、状态归列表行”原则组织，全页最多 2 层：
 * 1. 顶部纯动作磁贴：画中画（一次性触发动作，无状态驻留）；
 * 2. 播放方式分组：循环模式（Chips平铺直选）、后台播放（Switch）、定时关闭（折叠行带剩余时间摘要）；
 * 3. 倍速直控卡片：标题行右侧可进入连续微调，下方直接点选常用档位；
 * 4. 三大核心领域（画面 / 声音 / 字幕）：带状态摘要与非默认高亮；
 * 5. 媒体信息与诊断 + 应用设置。
 */
@Composable
internal fun SettingsHubPanelContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    onNavigate: (PlayerSheetRoute) -> Unit,
) {
    var timerExpanded by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 6.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
    ) {
        HubQuickActionRow(callbacks = callbacks)

        PlaybackModesGroup(
            state = state,
            timerExpanded = timerExpanded,
            onToggleTimerExpanded = { timerExpanded = !timerExpanded },
            callbacks = callbacks,
        )

        SpeedQuickCard(
            currentSpeed = state.currentSpeed,
            onSelectSpeed = callbacks.onSelectSpeed,
            onOpenFineTune = { onNavigate(PlayerSheetRoute.SPEED) },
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
        // 磁贴只放“一次性动作”，保持标准栅格比例，空位自然留白
        Spacer(modifier = Modifier.weight(3f))
    }
}

@Composable
private fun PlaybackModesGroup(
    state: PlayerSheetUiState,
    timerExpanded: Boolean,
    onToggleTimerExpanded: () -> Unit,
    callbacks: PlayerSheetCallbacks,
) {
    val timerBadge = if (state.sleepTimerSecondsRemaining > 0L) {
        val rem = state.sleepTimerSecondsRemaining
        val hours = rem / 3600L
        val minutes = (rem % 3600L) / 60L
        val seconds = rem % 60L
        if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    } else {
        stringResource(R.string.sleep_timer_off)
    }
    val timerActive = state.sleepTimerSecondsRemaining > 0L

    var showCustomDialog by rememberSaveable { mutableStateOf(false) }
    var skipExpanded by rememberSaveable { mutableStateOf(false) }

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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    PlaylistRepeatMode.STOP to R.string.loop_mode_stop,
                    PlaylistRepeatMode.SEQUENTIAL to R.string.loop_mode_none,
                    PlaylistRepeatMode.LOOP_ALL to R.string.loop_mode_all,
                    PlaylistRepeatMode.LOOP_ONE to R.string.loop_mode_single,
                ).forEach { (mode, labelRes) ->
                    val isSelected = state.playlistRepeatMode == mode
                    GyroChip(
                        label = stringResource(labelRes),
                        selected = isSelected,
                        onClick = { callbacks.onSetPlaylistRepeatMode(mode) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        GyroGroupDivider(insetStart = GyroDimens.DividerInset)

        // 2. 后台播放：标准 Switch 行
        GyroSwitchRow(
            title = stringResource(R.string.sheet_quick_bg_audio),
            icon = GyroIcons.Headphones,
            checked = state.backgroundAudio,
            onCheckedChange = callbacks.onToggleBackgroundAudio,
        )

        GyroGroupDivider(insetStart = GyroDimens.DividerInset)

        // 3. 定时关闭：导航行 + 剩余时间摘要，点击就地展开/折叠预设 Chips
        val matchesPreset = listOf(15, 30, 60).any {
            state.sleepTimerSecondsRemaining in (it * 60 - 5L)..(it * 60L)
        }
        val isCustomTimer = state.sleepTimerSecondsRemaining > 0L && !matchesPreset
        val customMinutes = if (state.sleepTimerSecondsRemaining > 0L) {
            ((state.sleepTimerSecondsRemaining + 59L) / 60L).toInt()
        } else {
            45
        }

        GyroNavigationRow(
            title = stringResource(R.string.sleep_timer_title),
            icon = GyroIcons.SleepTimer,
            value = timerBadge,
            valueHighlighted = timerActive,
            onClick = onToggleTimerExpanded,
        )

        AnimatedVisibility(
            visible = timerExpanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    0 to stringResource(R.string.sleep_timer_off),
                    15 to stringResource(R.string.sleep_timer_15m),
                    30 to stringResource(R.string.sleep_timer_30m),
                    60 to stringResource(R.string.sleep_timer_60m),
                ).forEach { (minutes, label) ->
                    val isSelected = (minutes == 0 && state.sleepTimerSecondsRemaining == 0L) ||
                        (minutes > 0 && state.sleepTimerSecondsRemaining in (minutes * 60 - 5L)..(minutes * 60L))
                    GyroChip(
                        label = label,
                        selected = isSelected,
                        onClick = { callbacks.onSetSleepTimer(minutes) },
                        modifier = Modifier.weight(1f),
                    )
                }

                // 完全自定义入口 Chip：非预设时反显具体分钟（如 48m），点击唤起自定义数字设置弹窗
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

        GyroGroupDivider(insetStart = GyroDimens.DividerInset)

        // 4. 跳过片头/片尾：折叠行 + 自动跳过开关 + 片头/片尾预设秒数
        val skipActive = state.skipIntroSeconds > 0 || state.skipOutroSeconds > 0 || state.autoSkipIntroOutro
        val skipSummary = when {
            state.skipIntroSeconds > 0 && state.skipOutroSeconds > 0 ->
                "${state.skipIntroSeconds}s / ${state.skipOutroSeconds}s"
            state.skipIntroSeconds > 0 ->
                "${stringResource(R.string.skip_intro_title)} ${stringResource(R.string.skip_seconds_fmt, state.skipIntroSeconds)}"
            state.skipOutroSeconds > 0 ->
                "${stringResource(R.string.skip_outro_title)} ${stringResource(R.string.skip_seconds_fmt, state.skipOutroSeconds)}"
            state.autoSkipIntroOutro -> stringResource(R.string.skip_intro_outro_auto_only)
            else -> stringResource(R.string.skip_intro_outro_off)
        }
        GyroNavigationRow(
            title = stringResource(R.string.skip_intro_outro_title),
            icon = GyroIcons.FastForward,
            value = skipSummary,
            valueHighlighted = skipActive,
            onClick = { skipExpanded = !skipExpanded },
        )

        AnimatedVisibility(
            visible = skipExpanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
            ) {
                GyroSwitchRow(
                    title = stringResource(R.string.skip_auto_title),
                    subtitle = stringResource(R.string.skip_auto_desc),
                    checked = state.autoSkipIntroOutro,
                    onCheckedChange = callbacks.onSetAutoSkipIntroOutro,
                )
                Spacer(modifier = Modifier.height(4.dp))
                GyroFineTuneSliderRow(
                    label = stringResource(R.string.skip_intro_title),
                    valueText = stringResource(R.string.skip_seconds_fmt, state.skipIntroSeconds),
                    value = state.skipIntroSeconds.toFloat(),
                    valueRange = 0f..300f,
                    step = 5f,
                    snapValue = 0f,
                    snapThreshold = 2f,
                    isModified = state.skipIntroSeconds != 0,
                    onValueChange = { raw ->
                        callbacks.onSetSkipIntroSeconds(((raw / 5f).roundToInt() * 5).coerceIn(0, 300))
                    },
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(0, 60, 90, 120).forEach { seconds ->
                        val label = if (seconds == 0) {
                            stringResource(R.string.skip_intro_outro_off)
                        } else {
                            stringResource(R.string.skip_seconds_fmt, seconds)
                        }
                        GyroChip(
                            label = label,
                            selected = state.skipIntroSeconds == seconds,
                            onClick = { callbacks.onSetSkipIntroSeconds(seconds) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                GyroFineTuneSliderRow(
                    label = stringResource(R.string.skip_outro_title),
                    valueText = stringResource(R.string.skip_seconds_fmt, state.skipOutroSeconds),
                    value = state.skipOutroSeconds.toFloat(),
                    valueRange = 0f..300f,
                    step = 5f,
                    snapValue = 0f,
                    snapThreshold = 2f,
                    isModified = state.skipOutroSeconds != 0,
                    onValueChange = { raw ->
                        callbacks.onSetSkipOutroSeconds(((raw / 5f).roundToInt() * 5).coerceIn(0, 300))
                    },
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(0, 60, 90, 120).forEach { seconds ->
                        val label = if (seconds == 0) {
                            stringResource(R.string.skip_intro_outro_off)
                        } else {
                            stringResource(R.string.skip_seconds_fmt, seconds)
                        }
                        GyroChip(
                            label = label,
                            selected = state.skipOutroSeconds == seconds,
                            onClick = { callbacks.onSetSkipOutroSeconds(seconds) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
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
    val speedScrollState = rememberScrollState()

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
                text = "${formatSpeedValue(currentSpeed)}x · ${stringResource(R.string.sheet_speed_fine_tune)}",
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

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(speedScrollState)
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                HubSpeedPresets.forEach { speed ->
                    GyroChip(
                        label = "${formatSpeedValue(speed)}x",
                        selected = abs(currentSpeed - speed) < 0.01f,
                        onClick = { onSelectSpeed(speed) },
                        modifier = Modifier.widthIn(min = 52.dp),
                    )
                }
            }
            if (speedScrollState.canScrollForward) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .width(28.dp)
                        .height(34.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color.Transparent, GyroColors.PanelCard.copy(alpha = 0.95f))
                            )
                        ),
                )
            }
        }
    }
}

@Composable
private fun CoreDomainsCard(
    state: PlayerSheetUiState,
    onNavigate: (PlayerSheetRoute) -> Unit,
) {
    // 画面摘要
    val aspectLabel = state.currentResizeMode.displayLabel()
    val shaderLabel = when (state.shaderState.activeShader) {
        GlslShader.ANIME4K -> stringResource(R.string.shader_anime4k_short)
        GlslShader.CAS -> stringResource(R.string.shader_cas_short)
        GlslShader.CUSTOM -> state.shaderState.displayName ?: stringResource(R.string.shader_custom)
        else -> null
    }
    val hasColorMod = state.brightness != 0 || state.contrast != 0 || state.saturation != 0
    val colorTag = if (hasColorMod) stringResource(R.string.color_state_tuned) else null
    val videoModified = state.currentResizeMode != ResizeMode.FIT ||
        shaderLabel != null ||
        state.debandStrength.enabled ||
        hasColorMod
    val videoSummary = listOfNotNull(aspectLabel, shaderLabel, colorTag).joinToString(" · ")

    // 声音摘要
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
        state.audioPassthrough
    val audioSummary = listOfNotNull(audioTrackName, volTag, audioDelayTag).joinToString(" · ")

    // 字幕摘要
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
        !state.subCodepage.equals(SUBTITLE_CODEPAGE_AUTO, ignoreCase = true)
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
            value = mediaSummary.ifBlank { stringResource(R.string.action_view_details) },
            onClick = { onNavigate(PlayerSheetRoute.STATS_INFO) },
        )
        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
        GyroNavigationRow(
            title = stringResource(R.string.app_settings),
            icon = GyroIcons.Settings,
            value = stringResource(R.string.app_settings_exit_hint),
            onClick = callbacks.onOpenFullSettings,
        )
    }
}

internal fun formatSpeedValue(speed: Float): String {
    val rounded = round(speed * 100f) / 100f
    return when {
        abs(rounded - rounded.toInt()) < 0.01f -> "${rounded.toInt()}.0"
        abs(rounded * 10f - round(rounded * 10f)) < 0.01f -> String.format(Locale.US, "%.1f", rounded)
        else -> String.format(Locale.US, "%.2f", rounded)
    }
}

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
                            contentColor = Color.White,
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
