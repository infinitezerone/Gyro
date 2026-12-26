package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.common.subtitle.SubtitleQueryParser
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.overlay.DanmakuServiceConfigDialog
import dev.gyro.core.designsystem.component.settings.GyroActionRow
import dev.gyro.core.designsystem.component.overlay.GyroBottomSheet
import dev.gyro.core.designsystem.component.settings.GyroFineTuneSliderRow
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroNavigationRow
import androidx.compose.foundation.text.input.TextFieldState
import dev.gyro.core.designsystem.component.control.GyroSearchBar
import dev.gyro.core.designsystem.component.control.GyroSegmentedControl
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.settings.GyroSwitchRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.DanmakuDisplaySettings
import dev.gyro.core.model.DanmakuEpisodeCandidate
import dev.gyro.core.model.DanmakuMatchState
import dev.gyro.core.model.DanmakuSourceType
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.PlayerDanmakuPanelUiState
import dev.gyro.feature.player.component.sheet.common.DelayCalibrationBlock
import dev.gyro.feature.player.component.sheet.common.SheetSectionHeader
import dev.gyro.feature.player.component.sheet.common.SheetSectionSpacing
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val AreaOptions = listOf(0.25f, 0.50f, 0.75f, 1.0f)

/**
 * 「弹幕」二级设置面板：开关、在线/本地 XML 来源与分集匹配、时间偏移、显示与类型过滤。
 */
@Composable
internal fun DanmakuPanelContent(
    state: PlayerDanmakuPanelUiState,
    callbacks: PlayerSheetCallbacks,
) {
    val danmaku = state.danmakuState
    val display = state.danmakuDisplay
    val defaultQuery = rememberSaveable(state.mediaTitle) {
        SubtitleQueryParser.parse(state.mediaTitle).title
    }
    val queryState = remember {
        TextFieldState(danmaku.lastQuery.ifBlank { defaultQuery })
    }
    val queryText = queryState.text.toString()
    var showCandidatePicker by remember { mutableStateOf(false) }
    var showServiceDialog by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val onlineConfigured = state.danmakuConfig.isConfigured

    val submitSearch = {
        keyboard?.hide()
        callbacks.onSearchDanmaku(queryText)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 6.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(SheetSectionSpacing),
    ) {
        // 1. 启用开关
        GyroSettingsGroup {
            GyroSwitchRow(
                title = stringResource(R.string.danmaku_enable),
                icon = GyroIcons.Danmaku,
                checked = state.danmakuEnabled,
                onCheckedChange = callbacks.onSetDanmakuEnabled,
            )
        }

        AnimatedVisibility(visible = state.danmakuEnabled) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(SheetSectionSpacing),
            ) {
                // 2. 弹幕来源与匹配
                Column(modifier = Modifier.fillMaxWidth()) {
                    SheetSectionHeader(title = stringResource(R.string.danmaku_section_source))
                    GyroSettingsGroup {
                        DanmakuStatusRow(state = state)

                        GyroGroupDivider()

                        if (onlineConfigured) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = GyroDimens.ContentInset, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                GyroSearchBar(
                                    state = queryState,
                                    placeholder = stringResource(R.string.danmaku_search_hint),
                                    onSubmit = submitSearch,
                                    containerColor = GyroColors.PanelCardElevated,
                                    modifier = Modifier.weight(1f),
                                )
                                val searchEnabled = !danmaku.isLoading && queryText.isNotBlank()
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            if (searchEnabled) GyroColors.Primary.copy(alpha = 0.22f)
                                            else GyroColors.PanelTrack,
                                        )
                                        .clickable(enabled = searchEnabled, onClick = submitSearch),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = GyroIcons.Search,
                                        contentDescription = stringResource(R.string.danmaku_search_action),
                                        tint = if (searchEnabled) GyroColors.PrimaryLight else GyroColors.TextMuted,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        } else {
                            GyroActionRow(
                                title = stringResource(R.string.danmaku_configure_service),
                                icon = GyroIcons.Settings,
                                onClick = { showServiceDialog = true },
                            )
                        }

                        val candidates = danmaku.match?.candidates.orEmpty()
                        if (onlineConfigured && candidates.isNotEmpty()) {
                            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                            GyroNavigationRow(
                                title = stringResource(R.string.danmaku_pick_episode_fmt, candidates.size),
                                icon = GyroIcons.PlaylistPlay,
                                value = danmaku.match?.chosen?.episodeTitle,
                                valueHighlighted = danmaku.match?.state == DanmakuMatchState.FALLBACK,
                                onClick = { showCandidatePicker = true },
                            )
                        }

                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroActionRow(
                            title = stringResource(R.string.danmaku_import_xml),
                            icon = GyroIcons.FolderOpen,
                            onClick = callbacks.onPickDanmakuXml,
                        )

                        if (danmaku.match?.state == DanmakuMatchState.USER_OVERRIDE ||
                            danmaku.sourceType == DanmakuSourceType.LOCAL_XML
                        ) {
                            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                            GyroActionRow(
                                title = stringResource(R.string.danmaku_clear_binding),
                                icon = GyroIcons.Refresh,
                                onClick = callbacks.onClearDanmakuBinding,
                            )
                        }
                    }
                }

                // 3. 时间轴校准（复用 DelayCalibrationBlock）
                GyroSettingsGroup {
                    DelayCalibrationBlock(
                        label = stringResource(R.string.danmaku_section_sync),
                        currentSec = danmaku.timeOffsetMs / 1000.0,
                        onValueChange = { sec ->
                            callbacks.onSetDanmakuTimeOffset((sec * 1000.0).roundToLong())
                        },
                    )
                }

                // 4. 显示与过滤
                Column(modifier = Modifier.fillMaxWidth()) {
                    val isDisplayModified = display != DanmakuDisplaySettings()
                    SheetSectionHeader(
                        title = stringResource(R.string.danmaku_section_display),
                        actionLabel = stringResource(R.string.action_reset),
                        onActionClick = {
                            callbacks.onUpdateDanmakuDisplay { DanmakuDisplaySettings() }
                        },
                        actionEnabled = isDisplayModified,
                    )
                    GyroSettingsGroup {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp, bottom = 10.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.danmaku_area_label),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = GyroColors.TextSecondary,
                                modifier = Modifier.padding(horizontal = GyroDimens.ContentInset),
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            val areaLabels = listOf(
                                stringResource(R.string.danmaku_area_quarter),
                                stringResource(R.string.danmaku_area_half),
                                stringResource(R.string.danmaku_area_three_quarter),
                                stringResource(R.string.danmaku_area_full),
                            )
                            val selectedAreaIndex = AreaOptions.indices.minByOrNull { idx ->
                                abs(AreaOptions[idx] - display.displayAreaRatio)
                            } ?: 2
                            GyroSegmentedControl(
                                options = areaLabels,
                                selectedIndex = selectedAreaIndex,
                                onSelect = { idx ->
                                    val ratio = AreaOptions[idx]
                                    callbacks.onUpdateDanmakuDisplay { it.copy(displayAreaRatio = ratio) }
                                },
                                modifier = Modifier.padding(horizontal = GyroDimens.ContentInset),
                            )
                        }

                        GyroGroupDivider()

                        GyroFineTuneSliderRow(
                            label = stringResource(R.string.danmaku_alpha_label),
                            valueText = "${(display.alpha * 100f).roundToInt()}%",
                            value = display.alpha,
                            valueRange = 0.2f..1.0f,
                            step = 0.05f,
                            snapValue = DanmakuDisplaySettings.DEFAULT_ALPHA,
                            isModified = abs(display.alpha - DanmakuDisplaySettings.DEFAULT_ALPHA) >= 0.02f,
                            onValueChange = { v ->
                                val rounded = (v * 20f).roundToInt() / 20f
                                callbacks.onUpdateDanmakuDisplay { it.copy(alpha = rounded) }
                            },
                            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
                        )

                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)

                        GyroFineTuneSliderRow(
                            label = stringResource(R.string.danmaku_font_size_label),
                            valueText = "${display.fontSizeSp.roundToInt()}sp",
                            value = display.fontSizeSp,
                            valueRange = 12f..24f,
                            step = 1f,
                            snapValue = DanmakuDisplaySettings.DEFAULT_FONT_SIZE_SP,
                            isModified = abs(display.fontSizeSp - DanmakuDisplaySettings.DEFAULT_FONT_SIZE_SP) >= 0.5f,
                            onValueChange = { v ->
                                val snapped = v.roundToInt().toFloat()
                                callbacks.onUpdateDanmakuDisplay { it.copy(fontSizeSp = snapped) }
                            },
                            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
                        )

                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)

                        GyroFineTuneSliderRow(
                            label = stringResource(R.string.danmaku_speed_label),
                            valueText = String.format(Locale.US, "%.1fx", display.speedMultiplier),
                            value = display.speedMultiplier,
                            valueRange = 0.5f..2.0f,
                            step = 0.1f,
                            snapValue = DanmakuDisplaySettings.DEFAULT_SPEED_MULTIPLIER,
                            isModified = abs(display.speedMultiplier - DanmakuDisplaySettings.DEFAULT_SPEED_MULTIPLIER) >= 0.05f,
                            onValueChange = { v ->
                                val rounded = (v * 10f).roundToInt() / 10f
                                callbacks.onUpdateDanmakuDisplay { it.copy(speedMultiplier = rounded) }
                            },
                            modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
                        )

                        GyroGroupDivider()

                        GyroSwitchRow(
                            title = stringResource(R.string.danmaku_filter_scroll),
                            checked = display.showScroll,
                            onCheckedChange = { checked ->
                                callbacks.onUpdateDanmakuDisplay { it.copy(showScroll = checked) }
                            },
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroSwitchRow(
                            title = stringResource(R.string.danmaku_filter_top),
                            checked = display.showTop,
                            onCheckedChange = { checked ->
                                callbacks.onUpdateDanmakuDisplay { it.copy(showTop = checked) }
                            },
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroSwitchRow(
                            title = stringResource(R.string.danmaku_filter_bottom),
                            checked = display.showBottom,
                            onCheckedChange = { checked ->
                                callbacks.onUpdateDanmakuDisplay { it.copy(showBottom = checked) }
                            },
                        )
                    }
                }
            }
        }

        // 5. 服务端点与开放平台凭据
        Column(modifier = Modifier.fillMaxWidth()) {
            SheetSectionHeader(title = stringResource(R.string.danmaku_section_service))
            GyroSettingsGroup {
                GyroNavigationRow(
                    title = stringResource(R.string.danmaku_service_title),
                    subtitle = stringResource(R.string.danmaku_service_subtitle),
                    icon = GyroIcons.Settings,
                    value = state.danmakuConfig.configuredEndpoint
                        .removePrefix("https://")
                        .removePrefix("http://")
                        .ifBlank { stringResource(R.string.danmaku_service_unconfigured) },
                    onClick = { showServiceDialog = true },
                )
            }
        }
    }

    if (showCandidatePicker) {
        DanmakuCandidatePickerSheet(
            candidates = danmaku.match?.candidates.orEmpty(),
            selected = danmaku.match?.chosen,
            onSelect = { candidate ->
                showCandidatePicker = false
                callbacks.onSelectDanmakuCandidate(candidate)
            },
            onDismiss = { showCandidatePicker = false },
        )
    }

    if (showServiceDialog) {
        DanmakuServiceConfigDialog(
            currentConfig = state.danmakuConfig,
            onSave = callbacks.onSetDanmakuConfig,
            onDismiss = { showServiceDialog = false },
        )
    }
}

@Composable
private fun DanmakuStatusRow(state: PlayerDanmakuPanelUiState) {
    val danmaku = state.danmakuState
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GyroDimens.ContentInset, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (danmaku.isLoading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = GyroColors.PrimaryLight,
            )
            Text(
                text = stringResource(R.string.danmaku_status_loading),
                fontSize = 13.sp,
                color = GyroColors.TextSecondary,
            )
        } else {
            Column(modifier = Modifier.weight(1f)) {
                val primaryText = when {
                    danmaku.errorMessage != null -> danmaku.errorMessage
                    danmaku.items.isEmpty() && danmaku.sourceType == DanmakuSourceType.NONE ->
                        stringResource(
                            if (state.danmakuConfig.isConfigured) {
                                R.string.danmaku_status_empty
                            } else {
                                R.string.danmaku_status_unconfigured
                            },
                        )
                    else -> {
                        val label = danmaku.sourceLabel.ifBlank {
                            if (danmaku.sourceType == DanmakuSourceType.LOCAL_XML) {
                                stringResource(R.string.danmaku_status_xml_label)
                            } else {
                                "Dandanplay"
                            }
                        }
                        stringResource(R.string.danmaku_status_count_fmt, label, danmaku.items.size)
                    }
                }
                Text(
                    text = primaryText,
                    fontSize = 13.sp,
                    color = if (danmaku.errorMessage != null) GyroColors.Error else GyroColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val badgeText = when (danmaku.match?.state) {
                DanmakuMatchState.USER_OVERRIDE -> stringResource(R.string.danmaku_match_override)
                DanmakuMatchState.AUTO_MATCHED -> stringResource(R.string.danmaku_match_auto)
                DanmakuMatchState.FALLBACK -> stringResource(R.string.danmaku_match_fallback)
                null -> null
            }
            if (badgeText != null) {
                Text(
                    text = badgeText,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (danmaku.match?.state == DanmakuMatchState.FALLBACK) {
                        GyroColors.AccentOrange
                    } else {
                        GyroColors.PrimaryLight
                    },
                )
            }
        }
    }
}

@Composable
private fun DanmakuCandidatePickerSheet(
    candidates: List<DanmakuEpisodeCandidate>,
    selected: DanmakuEpisodeCandidate?,
    onSelect: (DanmakuEpisodeCandidate) -> Unit,
    onDismiss: () -> Unit,
) {
    GyroBottomSheet(
        title = stringResource(R.string.danmaku_pick_episode_title),
        subtitle = stringResource(R.string.danmaku_pick_episode_subtitle),
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = GyroDimens.ContentInset, vertical = 4.dp),
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp),
            ) {
                items(candidates, key = { it.episodeId }) { candidate ->
                    val isSelected = candidate.episodeId == selected?.episodeId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(candidate) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = { onSelect(candidate) },
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = candidate.animeTitle,
                                fontSize = 12.sp,
                                color = GyroColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = candidate.episodeTitle,
                                fontSize = 14.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = GyroColors.TextPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}
