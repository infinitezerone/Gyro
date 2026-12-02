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
import dev.gyro.core.designsystem.component.GyroChip
import dev.gyro.core.designsystem.component.GyroExpandableSection
import dev.gyro.core.designsystem.component.GyroFineTuneSliderRow
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroRadioRow
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.DebandStrength
import dev.gyro.core.model.HwdecMode
import dev.gyro.engine.model.ResizeMode
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetUiState
import dev.gyro.feature.player.component.sheet.common.SheetActionRow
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

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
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

        DecoderModeCard(
            state = state,
            callbacks = callbacks,
            expanded = hwdecExpanded,
            onToggle = { hwdecExpanded = !hwdecExpanded },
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
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                options.forEach { mode ->
                    GyroChip(
                        label = mode.displayLabel(),
                        selected = currentMode == mode,
                        onClick = { onSelectMode(mode) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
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
                    subtitle = stringResource(R.string.shader_none_desc),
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
            SheetActionRow(
                title = stringResource(R.string.shader_import_glsl),
                icon = GyroIcons.Add,
                onClick = callbacks.onImportCustomShader,
            )
            GyroGroupDivider()
            GyroSectionHeader(
                title = stringResource(R.string.settings_deband),
                horizontalPadding = 16.dp,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(
                    DebandStrength.OFF to stringResource(R.string.deband_level_off),
                    DebandStrength.LOW to stringResource(R.string.deband_level_low),
                    DebandStrength.MEDIUM to stringResource(R.string.deband_level_medium),
                    DebandStrength.HIGH to stringResource(R.string.deband_level_high),
                ).forEach { (strength, label) ->
                    GyroChip(
                        label = label,
                        selected = state.debandStrength == strength,
                        onClick = { callbacks.onSetDebandStrength(strength) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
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
    val hwLabel = when (state.hwdecMode) {
        HwdecMode.HARDWARE_COPY -> stringResource(R.string.hwdec_copy_recommended)
        HwdecMode.HARDWARE_DIRECT -> stringResource(R.string.hwdec_direct)
        HwdecMode.SOFTWARE -> stringResource(R.string.hwdec_sw)
    }
    val summary = hwLabel

    GyroSettingsGroup {
        GyroExpandableSection(
            title = stringResource(R.string.stats_decoder),
            icon = GyroIcons.Memory,
            summary = summary,
            summaryHighlighted = state.hwdecMode == HwdecMode.SOFTWARE,
            expanded = expanded,
            onToggle = onToggle,
        ) {
            GyroRadioRow(
                title = stringResource(R.string.hwdec_copy_recommended),
                subtitle = stringResource(R.string.hwdec_copy_desc),
                selected = state.hwdecMode == HwdecMode.HARDWARE_COPY,
                onClick = { callbacks.onSetHwdec(HwdecMode.HARDWARE_COPY) },
            )
            GyroGroupDivider()
            GyroRadioRow(
                title = stringResource(R.string.hwdec_direct),
                subtitle = stringResource(R.string.hwdec_direct_desc),
                selected = state.hwdecMode == HwdecMode.HARDWARE_DIRECT,
                onClick = { callbacks.onSetHwdec(HwdecMode.HARDWARE_DIRECT) },
            )
            GyroGroupDivider()
            GyroRadioRow(
                title = stringResource(R.string.hwdec_sw),
                subtitle = stringResource(R.string.hwdec_sw_desc),
                selected = state.hwdecMode == HwdecMode.SOFTWARE,
                onClick = { callbacks.onSetHwdec(HwdecMode.SOFTWARE) },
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
