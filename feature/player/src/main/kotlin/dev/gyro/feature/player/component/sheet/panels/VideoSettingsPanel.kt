package dev.gyro.feature.player.component.sheet.panels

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.DebandSelectorControl
import dev.gyro.core.designsystem.component.GyroActionRow
import dev.gyro.core.designsystem.component.GyroChip
import dev.gyro.core.designsystem.component.GyroExpandableSection
import dev.gyro.core.designsystem.component.GyroFineTuneSliderRow
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroMpvConfBanner
import dev.gyro.core.designsystem.component.GyroRadioRow
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSegmentedControl
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.component.HwdecSelectorControl
import dev.gyro.core.designsystem.component.hwdecShortLabel
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.DebandStrength
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.RenderBackendMode
import dev.gyro.engine.model.ResizeMode
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetUiState
import dev.gyro.feature.player.component.sheet.common.displayLabel
import java.io.File
import kotlin.math.roundToInt

/**
 * 「画面」领域二级页：
 * - 首屏直控：画面比例一排快捷芯片；
 * - 渐进折叠：画质增强（着色器 + Deband）、色彩校准（预设 + 三轴微调）、解码模式（排障用）。
 */
@Composable
internal fun VideoSettingsPanelContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
) {
    var enhanceExpanded by rememberSaveable { mutableStateOf(false) }
    var colorExpanded by rememberSaveable { mutableStateOf(false) }
    var hwdecExpanded by rememberSaveable { mutableStateOf(false) }
    var backendExpanded by rememberSaveable { mutableStateOf(false) }
    val activeVideoMpvKeys = remember(state.mpvConfOverriddenKeys) {
        state.mpvConfOverriddenKeys
            .map { it.trim().lowercase() }
            .filter { it in MpvConfig.VIDEO_UI_KEYS }
            .sorted()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (activeVideoMpvKeys.isNotEmpty()) {
            GyroMpvConfBanner(
                overriddenKeys = activeVideoMpvKeys,
                subtitle = stringResource(R.string.mpv_config_banner_player_hint),
            )
        }
        VideoGeometryCard(
            currentMode = state.currentResizeMode,
            onSelectMode = callbacks.onSelectResizeMode,
            videoHFlip = state.videoHFlip,
            onToggleHFlip = callbacks.onToggleVideoHFlip,
        )

        PictureEnhanceCard(
            state = state,
            callbacks = callbacks,
            expanded = enhanceExpanded,
            onToggle = { enhanceExpanded = !enhanceExpanded },
        )

        ColorCalibrationCard(
            state = state,
            callbacks = callbacks,
            expanded = colorExpanded,
            onToggle = { colorExpanded = !colorExpanded },
        )

        if (state.editions.size > 1) {
            EditionSelectorCard(
                state = state,
                callbacks = callbacks,
            )
        }

        DecoderModeCard(
            state = state,
            callbacks = callbacks,
            expanded = hwdecExpanded,
            onToggle = { hwdecExpanded = !hwdecExpanded },
        )

        RenderBackendCard(
            state = state,
            callbacks = callbacks,
            expanded = backendExpanded,
            onToggle = { backendExpanded = !backendExpanded },
        )
    }
}

@Composable
private fun VideoGeometryCard(
    currentMode: ResizeMode,
    onSelectMode: (ResizeMode) -> Unit,
    videoHFlip: Boolean,
    onToggleHFlip: () -> Unit,
) {
    val options = listOf(
        ResizeMode.FIT,
        ResizeMode.CROP,
        ResizeMode.STRETCH,
        ResizeMode.ASPECT_16_9,
        ResizeMode.ASPECT_4_3,
    )
    GyroSettingsGroup {
        // 1. 画面比例
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 10.dp),
        ) {
            Text(
                text = stringResource(R.string.aspect_title),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = GyroColors.TextSecondary,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Spacer(modifier = Modifier.height(8.dp))
            GyroSegmentedControl(
                options = options.map { it.displayLabel() },
                selectedIndex = options.indexOf(currentMode).coerceAtLeast(0),
                onSelect = { idx -> onSelectMode(options[idx]) },
                modifier = Modifier.padding(horizontal = GyroDimens.ContentInset),
            )
        }

        GyroGroupDivider()

        // 2. 水平镜像翻转
        GyroSwitchRow(
            title = stringResource(R.string.video_mirror_flip),
            icon = GyroIcons.Flip,
            checked = videoHFlip,
            onCheckedChange = { onToggleHFlip() },
        )
    }
}

@Composable
private fun PictureEnhanceCard(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val activeShaders = state.shaderState.activeShaders
    val shaderLabel = when (activeShaders.size) {
        0 -> stringResource(R.string.shader_none)
        1 -> activeShaders.first().displayName
        else -> stringResource(R.string.shader_active_count_fmt, activeShaders.size)
    }
    val debandTag = if (state.debandStrength.enabled) {
        "${stringResource(R.string.settings_deband)}·${debandStrengthLabel(state.debandStrength)}"
    } else {
        null
    }
    val summary = listOfNotNull(shaderLabel, debandTag).joinToString(" · ")
    val highlighted = state.shaderState.isActive || state.debandStrength.enabled

    GyroSettingsGroup {
        GyroExpandableSection(
            title = stringResource(R.string.sheet_section_picture_enhance),
            icon = GyroIcons.AutoAwesome,
            summary = summary,
            summaryHighlighted = highlighted,
            expanded = expanded,
            onToggle = onToggle,
        ) {
            if (state.customShaders.isEmpty()) {
                Text(
                    text = stringResource(R.string.shader_empty_hint),
                    fontSize = 12.sp,
                    color = GyroColors.TextMuted,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            } else {
                GyroRadioRow(
                    title = stringResource(R.string.shader_none),
                    selected = !state.shaderState.isActive,
                    onClick = callbacks.onClearShaders,
                )
                val activePaths = state.shaderState.activePaths
                state.customShaders.forEach { file ->
                    GyroGroupDivider()
                    val orderIndex = activePaths.indexOf(file.absolutePath)
                    CustomShaderCheckRow(
                        file = file,
                        orderNumber = if (orderIndex >= 0) orderIndex + 1 else null,
                        onToggle = { callbacks.onToggleCustomShaderFile(file) },
                        onDelete = { callbacks.onDeleteCustomShaderFile(file) },
                    )
                }
            }
            GyroGroupDivider()
            GyroActionRow(
                title = stringResource(R.string.shader_import_glsl),
                icon = GyroIcons.Add,
                onClick = callbacks.onImportCustomShader,
            )
            GyroGroupDivider()
            GyroSectionHeader(
                title = stringResource(R.string.settings_deband),
                horizontalPadding = GyroDimens.ContentInset,
            )
            DebandSelectorControl(
                selectedStrength = state.debandStrength,
                onSelectStrength = callbacks.onSetDebandStrength,
                modifier = Modifier.padding(
                    horizontal = GyroDimens.ContentInset,
                    vertical = 6.dp,
                ),
            )
        }
    }
}

@Composable
private fun debandStrengthLabel(strength: DebandStrength): String = when (strength) {
    DebandStrength.OFF -> stringResource(R.string.deband_level_off)
    DebandStrength.LOW -> stringResource(R.string.deband_level_low)
    DebandStrength.MEDIUM -> stringResource(R.string.deband_level_medium)
    DebandStrength.HIGH -> stringResource(R.string.deband_level_high)
}

@Composable
private fun ColorCalibrationCard(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val hasModifications = state.brightness != 0 || state.contrast != 0 || state.saturation != 0
    val summary = if (hasModifications) {
        stringResource(R.string.color_state_tuned)
    } else {
        stringResource(R.string.color_state_standard)
    }

    GyroSettingsGroup {
        GyroExpandableSection(
            title = stringResource(R.string.settings_video_color_calibration),
            icon = GyroIcons.ColorTone,
            summary = summary,
            summaryHighlighted = hasModifications,
            expanded = expanded,
            onToggle = onToggle,
        ) {
            GyroSectionHeader(
                title = "",
                actionLabel = stringResource(R.string.action_reset),
                onActionClick = callbacks.onResetColors,
                actionEnabled = hasModifications,
                horizontalPadding = 16.dp,
                modifier = Modifier.padding(top = 8.dp),
            )

            GyroFineTuneSliderRow(
                label = stringResource(R.string.color_label_brightness),
                valueText = formatSignedInt(state.brightness),
                value = state.brightness.toFloat(),
                valueRange = -100f..100f,
                snapValue = 0f,
                snapThreshold = 2.5f,
                isModified = state.brightness != 0,
                centeredZero = true,
                onValueChange = { callbacks.onSetBrightness(it.roundToInt()) },
            )
            GyroFineTuneSliderRow(
                label = stringResource(R.string.color_label_contrast),
                valueText = formatSignedInt(state.contrast),
                value = state.contrast.toFloat(),
                valueRange = -100f..100f,
                snapValue = 0f,
                snapThreshold = 2.5f,
                isModified = state.contrast != 0,
                centeredZero = true,
                onValueChange = { callbacks.onSetContrast(it.roundToInt()) },
            )
            GyroFineTuneSliderRow(
                label = stringResource(R.string.color_label_saturation),
                valueText = formatSignedInt(state.saturation),
                value = state.saturation.toFloat(),
                valueRange = -100f..100f,
                snapValue = 0f,
                snapThreshold = 2.5f,
                isModified = state.saturation != 0,
                centeredZero = true,
                onValueChange = { callbacks.onSetSaturation(it.roundToInt()) },
            )
        }
    }
}

@Composable
private fun DecoderModeCard(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val summary = hwdecShortLabel(state.hwdecMode)

    GyroSettingsGroup {
        GyroExpandableSection(
            title = stringResource(R.string.settings_default_hwdec),
            icon = GyroIcons.Memory,
            summary = summary,
            summaryHighlighted = state.hwdecMode == HwdecMode.SOFTWARE,
            expanded = expanded,
            onToggle = onToggle,
        ) {
            HwdecSelectorControl(
                selectedMode = state.hwdecMode,
                onSelectMode = callbacks.onSetHwdec,
                modifier = Modifier.padding(
                    horizontal = GyroDimens.ContentInset,
                    vertical = 10.dp,
                ),
            )
        }
    }
}

@Composable
private fun EditionSelectorCard(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        GyroSectionHeader(title = stringResource(R.string.player_editions_title))
        GyroSettingsGroup {
            state.editions.forEachIndexed { index, edition ->
                if (index > 0) GyroGroupDivider()
                GyroRadioRow(
                    title = edition.title,
                    selected = edition.isSelected,
                    onClick = { callbacks.onSelectEdition(edition.id) },
                )
            }
        }
    }
}

@Composable
private fun RenderBackendCard(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val summary = if (state.activeRenderBackend != state.renderBackend) {
        stringResource(
            R.string.settings_engine_render_backend_fallback_fmt,
            state.renderBackend.persistedKey,
            state.activeRenderBackend.persistedKey,
        )
    } else {
        state.renderBackend.persistedKey
    }

    GyroSettingsGroup {
        GyroExpandableSection(
            title = stringResource(R.string.settings_engine_render_backend),
            icon = GyroIcons.AutoAwesome,
            summary = summary,
            summaryHighlighted = state.renderBackend == RenderBackendMode.GPU_NEXT,
            expanded = expanded,
            onToggle = onToggle,
        ) {
            GyroSegmentedControl(
                options = listOf(
                    stringResource(R.string.settings_engine_render_backend_gpu),
                    stringResource(R.string.settings_engine_render_backend_gpu_next),
                ),
                selectedIndex = if (state.renderBackend == RenderBackendMode.GPU_NEXT) 1 else 0,
                onSelect = { idx ->
                    callbacks.onSetRenderBackend(
                        if (idx == 1) RenderBackendMode.GPU_NEXT else RenderBackendMode.GPU
                    )
                },
                modifier = Modifier.padding(
                    start = GyroDimens.ContentInset,
                    end = GyroDimens.ContentInset,
                    top = 10.dp,
                    bottom = 6.dp,
                ),
            )
            Text(
                text = stringResource(
                    if (state.renderBackend == RenderBackendMode.GPU_NEXT) {
                        R.string.settings_engine_render_backend_gpu_next_desc
                    } else {
                        R.string.settings_engine_render_backend_gpu_desc
                    }
                ),
                fontSize = 12.sp,
                color = GyroColors.TextSecondary,
                modifier = Modifier.padding(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = 12.dp,
                ),
            )
        }
    }
}

@Composable
private fun CustomShaderCheckRow(
    file: File,
    orderNumber: Int?,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
) {
    val selected = orderNumber != null
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .background(if (selected) GyroColors.Primary.copy(alpha = 0.08f) else Color.Transparent)
            .clickable(role = Role.Checkbox, onClick = onToggle)
            .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(
                    if (selected) GyroColors.Primary.copy(alpha = 0.24f)
                    else Color.White.copy(alpha = 0.08f)
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (orderNumber != null) {
                Text(
                    text = orderNumber.toString(),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = GyroColors.PrimaryLight,
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = file.nameWithoutExtension,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) GyroColors.PrimaryLight else GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = file.name,
                fontSize = 11.sp,
                color = GyroColors.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(
            onClick = onDelete,
            modifier = Modifier.size(36.dp),
        ) {
            Icon(
                imageVector = GyroIcons.Delete,
                contentDescription = stringResource(R.string.cd_delete_shader),
                tint = GyroColors.TextMuted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

private fun formatSignedInt(value: Int): String = if (value > 0) "+$value" else "$value"
