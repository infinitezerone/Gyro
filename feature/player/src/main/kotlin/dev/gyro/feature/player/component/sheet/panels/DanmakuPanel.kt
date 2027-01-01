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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import dev.gyro.core.ui.component.overlay.DanmakuServiceConfigForm
import dev.gyro.core.designsystem.component.settings.GyroActionRow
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

/** 'Danmaku' subpage: toggle, online/local XML source and episode matching, time offset, display and type filters. */
@Composable
internal fun DanmakuPanelContent(
    state: PlayerDanmakuPanelUiState,
    callbacks: PlayerSheetCallbacks,
    onOpenDanmakuSearch: () -> Unit = {},
    onOpenDanmakuService: () -> Unit = {},
) {
    val danmaku = state.danmakuState
    val display = state.danmakuDisplay
    val onlineConfigured = state.danmakuConfig.isConfigured

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 6.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(SheetSectionSpacing),
    ) {
        // 1. Enable toggle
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
                // 2. Danmaku source and matching
                Column(modifier = Modifier.fillMaxWidth()) {
                    SheetSectionHeader(title = stringResource(R.string.danmaku_section_source))
                    GyroSettingsGroup {
                        DanmakuStatusRow(state = state)

                        GyroGroupDivider()

                        if (onlineConfigured) {
                            GyroNavigationRow(
                                title = stringResource(R.string.danmaku_search_online),
                                icon = GyroIcons.Search,
                                value = danmaku.match?.chosen?.episodeTitle,
                                valueHighlighted = danmaku.match?.state == DanmakuMatchState.FALLBACK,
                                onClick = onOpenDanmakuSearch,
                            )
                        } else {
                            GyroActionRow(
                                title = stringResource(R.string.danmaku_configure_service),
                                icon = GyroIcons.Settings,
                                onClick = onOpenDanmakuService,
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

                // 3. Timeline calibration (reusing DelayCalibrationBlock)
                GyroSettingsGroup {
                    DelayCalibrationBlock(
                        label = stringResource(R.string.danmaku_section_sync),
                        currentSec = danmaku.timeOffsetMs / 1000.0,
                        onValueChange = { sec ->
                            callbacks.onSetDanmakuTimeOffset((sec * 1000.0).roundToLong())
                        },
                    )
                }

                // 4. Display and filtering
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
                    danmaku.items.isEmpty() ->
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
                    color = GyroColors.TextPrimary,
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
internal fun DanmakuServicePanelContent(
    state: PlayerDanmakuPanelUiState,
    callbacks: PlayerSheetCallbacks,
    onSaved: () -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 12.dp),
    ) {
        GyroSettingsGroup {
            DanmakuServiceConfigForm(
                currentConfig = state.danmakuConfig,
                onSave = { config ->
                    callbacks.onSetDanmakuConfig(config)
                    onSaved()
                },
                modifier = Modifier.padding(GyroDimens.ContentInset),
            )
        }
    }
}

@Composable
internal fun DanmakuSearchPanelContent(
    state: PlayerDanmakuPanelUiState,
    callbacks: PlayerSheetCallbacks,
    onSelected: () -> Unit = {},
    onOpenDanmakuService: () -> Unit = {},
) {
    val danmaku = state.danmakuState
    val defaultQuery = rememberSaveable(state.mediaTitle) {
        SubtitleQueryParser.parse(state.mediaTitle).title
            .ifBlank { SubtitleQueryParser.stripVideoExtension(state.mediaTitle) }
            .trim()
    }
    val initialQuery = danmaku.lastQuery.ifBlank { defaultQuery }
    val queryState = remember(initialQuery) { TextFieldState(initialQuery) }
    val keyboard = LocalSoftwareKeyboardController.current
    val submitSearch = {
        keyboard?.hide()
        callbacks.onSearchDanmaku(queryState.text.toString())
    }
    val candidates = danmaku.match?.candidates.orEmpty()
    val selected = danmaku.match?.chosen

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = GyroDimens.ContentInset),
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
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(GyroColors.PanelCardElevated)
                    .clickable(onClick = onOpenDanmakuService),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GyroIcons.Settings,
                    contentDescription = stringResource(R.string.danmaku_service_title),
                    tint = GyroColors.TextSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        when {
            danmaku.isLoading -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = GyroColors.PrimaryLight,
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.danmaku_status_loading),
                        fontSize = 13.sp,
                        color = GyroColors.TextSecondary,
                    )
                }
            }
            danmaku.errorMessage != null -> {
                val rawError = danmaku.errorMessage
                val isNetworkError = rawError.contains("Failed to connect", ignoreCase = true) ||
                    rawError.contains("timeout", ignoreCase = true) ||
                    rawError.contains("Unable to resolve host", ignoreCase = true) ||
                    rawError.contains("Socket", ignoreCase = true) ||
                    rawError.contains("ConnectException", ignoreCase = true) ||
                    rawError.contains("HTTP", ignoreCase = false)
                Text(
                    text = if (isNetworkError) {
                        stringResource(R.string.danmaku_search_error_connect)
                    } else {
                        rawError
                    },
                    fontSize = 13.sp,
                    color = GyroColors.Error,
                    modifier = Modifier.padding(horizontal = GyroDimens.ContentInset, vertical = 4.dp),
                )
            }
            candidates.isNotEmpty() -> {
                GyroSettingsGroup {
                    candidates.forEachIndexed { index, candidate ->
                        if (index > 0) {
                            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        }
                        val isSelected = candidate.episodeId == selected?.episodeId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    callbacks.onSelectDanmakuCandidate(candidate)
                                    onSelected()
                                }
                                .padding(horizontal = GyroDimens.ContentInset, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = isSelected,
                                onClick = {
                                    callbacks.onSelectDanmakuCandidate(candidate)
                                    onSelected()
                                },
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
            }
        }
    }
}
