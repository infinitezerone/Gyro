package dev.gyro.core.designsystem.component

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.BuiltInSubtitleStylePresets
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_SEMI
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_SOLID
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_BORDER_SIZE_DEFAULT
import dev.gyro.core.model.SUBTITLE_COLOR_CYAN
import dev.gyro.core.model.SUBTITLE_COLOR_GREEN
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.SUBTITLE_COLOR_YELLOW
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.SubtitleStylePreset
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * 字幕样式表单：自带样式模式 → 样式预设 → 字号/位置 → 文字颜色/描边/背景色，
 * 三组结构固定，组间分隔线由结构生成而非调用方手工摆放。
 * 保存/删除预设与取色对话框内聚于此，播放器抽屉与全局设置共用同一份排布。
 * 适用性（scaleApplies/styleApplies/styleHint）由宿主按「轨类型 × 模式」推导后传入。
 */
@Composable
fun SubtitleStyleForm(
    scaleApplies: Boolean,
    styleApplies: Boolean,
    styleHint: String?,
    overrideMode: SubAssOverrideMode,
    onSetOverrideMode: (SubAssOverrideMode) -> Unit,
    userPresets: List<SubtitleStylePreset>,
    onApplyPreset: (SubtitleStylePreset) -> Unit,
    onSavePreset: (SubtitleStylePreset) -> Unit,
    onDeletePreset: (String) -> Unit,
    scale: Double,
    onSetScale: (Double) -> Unit,
    pos: Long,
    onSetPos: (Long) -> Unit,
    colorHex: String,
    onSetColor: (String) -> Unit,
    borderSize: Double,
    onSetBorderSize: (Double) -> Unit,
    backColorHex: String,
    onSetBackColor: (String) -> Unit,
    modifier: Modifier = Modifier,
    mpvConfOverriddenKeys: Set<String> = emptySet(),
    onSetScaleFinished: ((Double) -> Unit)? = null,
    onSetPosFinished: ((Long) -> Unit)? = null,
    onSetBorderSizeFinished: ((Double) -> Unit)? = null,
) {
    var showSavePresetDialog by rememberSaveable { mutableStateOf(false) }
    var deletingPreset by remember { mutableStateOf<SubtitleStylePreset?>(null) }
    var showTextColorPicker by rememberSaveable { mutableStateOf(false) }
    var showBackColorPicker by rememberSaveable { mutableStateOf(false) }

    Column(modifier = modifier) {
        // 组 1：自带样式模式 + 样式预设
        if (styleHint != null) {
            Text(
                text = styleHint,
                fontSize = 11.5.sp,
                color = GyroColors.TextMuted,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
            )
        }
        GyroSectionHeader(
            title = stringResource(R.string.sub_ass_override_mode_title),
            showMpvConfBadge = "sub-ass-override" in mpvConfOverriddenKeys,
            infoTooltip = stringResource(R.string.tooltip_sub_ass_override),
            horizontalPadding = 16.dp,
        )
        val overrideModes = listOf(
            SubAssOverrideMode.RESPECT,
            SubAssOverrideMode.SCALE_ONLY,
            SubAssOverrideMode.FORCE,
        )
        GyroSegmentedControl(
            options = listOf(
                stringResource(R.string.sub_ass_mode_respect),
                stringResource(R.string.sub_ass_mode_scale),
                stringResource(R.string.sub_ass_mode_force),
            ),
            selectedIndex = overrideModes.indexOf(overrideMode).coerceAtLeast(0),
            onSelect = { idx -> onSetOverrideMode(overrideModes[idx]) },
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
        if (styleApplies) {
            GyroSectionHeader(
                title = stringResource(R.string.sub_style_presets_title),
                horizontalPadding = 16.dp,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                BuiltInSubtitleStylePresets.all.forEach { preset ->
                    val labelRes = when (preset.id) {
                        BuiltInSubtitleStylePresets.ID_CINEMA_YELLOW ->
                            R.string.sub_style_preset_cinema_yellow
                        BuiltInSubtitleStylePresets.ID_HIGH_CONTRAST ->
                            R.string.sub_style_preset_high_contrast
                        else -> R.string.sub_style_preset_standard
                    }
                    GyroChip(
                        label = stringResource(labelRes),
                        selected = preset.matches(
                            scale = scale,
                            positionPercent = pos,
                            colorHex = colorHex,
                            borderSize = borderSize,
                            backColorHex = backColorHex,
                        ),
                        onClick = { onApplyPreset(preset) },
                    )
                }
                userPresets.forEach { preset ->
                    GyroChip(
                        label = preset.name,
                        selected = preset.matches(
                            scale = scale,
                            positionPercent = pos,
                            colorHex = colorHex,
                            borderSize = borderSize,
                            backColorHex = backColorHex,
                        ),
                        onClick = { onApplyPreset(preset) },
                        onLongClick = { deletingPreset = preset },
                    )
                }
                GyroChip(
                    label = stringResource(R.string.sub_style_preset_save),
                    selected = false,
                    onClick = { showSavePresetDialog = true },
                )
            }
            if (userPresets.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.sub_style_preset_manage_hint),
                    fontSize = 11.sp,
                    color = GyroColors.TextMuted,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
                )
            }
        }

        // 组 2：版式（字号 / 位置）
        if (scaleApplies || styleApplies) {
            GyroGroupDivider()
            if (scaleApplies) {
                GyroFineTuneSliderRow(
                    label = stringResource(R.string.sub_scale_section),
                    valueText = "${String.format(Locale.US, "%.2f", scale)}x",
                    value = scale.toFloat(),
                    valueRange = 0.5f..3.0f,
                    step = 0.05f,
                    snapValue = 1.0f,
                    snapThreshold = 0.06f,
                    isModified = abs(scale - 1.0) >= 0.05,
                    showMpvConfBadge = "sub-scale" in mpvConfOverriddenKeys,
                    onValueChange = { raw ->
                        onSetScale((round(raw * 20f) / 20f).toDouble())
                    },
                    onValueChangeFinished = onSetScaleFinished?.let { commit ->
                        { raw -> commit((round(raw * 20f) / 20f).toDouble()) }
                    },
                )
            }
            if (styleApplies) {
                GyroFineTuneSliderRow(
                    label = stringResource(R.string.sub_pos_title),
                    valueText = "$pos%",
                    value = pos.toFloat(),
                    valueRange = 0f..100f,
                    step = 1f,
                    snapValue = 100f,
                    snapThreshold = 2f,
                    isModified = pos != 100L,
                    showMpvConfBadge = "sub-pos" in mpvConfOverriddenKeys,
                    onValueChange = { raw ->
                        onSetPos(raw.roundToInt().toLong().coerceIn(0L, 100L))
                    },
                    onValueChangeFinished = onSetPosFinished?.let { commit ->
                        { raw -> commit(raw.roundToInt().toLong().coerceIn(0L, 100L)) }
                    },
                )
            }
        }

        // 组 3：颜色细节（文字颜色 / 描边 / 背景色）
        if (styleApplies) {
            GyroGroupDivider()
            GyroSectionHeader(
                title = stringResource(R.string.sub_color_title),
                showMpvConfBadge = "sub-color" in mpvConfOverriddenKeys,
                horizontalPadding = 16.dp,
            )
            GyroColorChipRow(
                presets = listOf(
                    SUBTITLE_COLOR_WHITE to stringResource(R.string.sub_color_white),
                    SUBTITLE_COLOR_YELLOW to stringResource(R.string.sub_color_yellow),
                    SUBTITLE_COLOR_CYAN to stringResource(R.string.sub_color_cyan),
                    SUBTITLE_COLOR_GREEN to stringResource(R.string.sub_color_green),
                ),
                currentHex = colorHex,
                customLabel = stringResource(R.string.sub_color_custom),
                onSelect = onSetColor,
                onCustom = { showTextColorPicker = true },
            )
            GyroFineTuneSliderRow(
                label = stringResource(R.string.sub_border_title),
                valueText = String.format(Locale.US, "%.1f", borderSize),
                value = borderSize.toFloat(),
                valueRange = 0f..6f,
                step = 0.1f,
                snapValue = 0f,
                snapThreshold = 0.15f,
                isModified = abs(borderSize - SUBTITLE_BORDER_SIZE_DEFAULT) >= 0.05,
                showMpvConfBadge = "sub-border-size" in mpvConfOverriddenKeys,
                onValueChange = { raw ->
                    onSetBorderSize((round(raw * 10f) / 10f).toDouble())
                },
                onValueChangeFinished = onSetBorderSizeFinished?.let { commit ->
                    { raw -> commit((round(raw * 10f) / 10f).toDouble()) }
                },
            )
            GyroSectionHeader(
                title = stringResource(R.string.sub_back_color_title),
                showMpvConfBadge = "sub-back-color" in mpvConfOverriddenKeys,
                horizontalPadding = 16.dp,
            )
            GyroColorChipRow(
                presets = listOf(
                    SUBTITLE_BACK_COLOR_TRANSPARENT to stringResource(R.string.sub_back_transparent),
                    SUBTITLE_BACK_COLOR_SEMI to stringResource(R.string.sub_back_semi),
                    SUBTITLE_BACK_COLOR_SOLID to stringResource(R.string.sub_back_solid),
                ),
                currentHex = backColorHex,
                customLabel = stringResource(R.string.sub_color_custom),
                onSelect = onSetBackColor,
                onCustom = { showBackColorPicker = true },
            )
        }
    }

    if (showSavePresetDialog) {
        var presetName by remember { mutableStateOf("") }
        GyroAlertDialog(
            onDismissRequest = { showSavePresetDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.sub_style_preset_save_title),
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                )
            },
            text = {
                GyroTextField(
                    value = presetName,
                    onValueChange = { presetName = it },
                    placeholder = stringResource(R.string.sub_style_preset_name_hint),
                    showClearButton = true,
                    autoFocus = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = presetName.isNotBlank(),
                    onClick = {
                        onSavePreset(
                            SubtitleStylePreset(
                                id = UUID.randomUUID().toString(),
                                name = presetName.trim(),
                                scale = scale,
                                positionPercent = pos,
                                colorHex = colorHex,
                                borderSize = borderSize,
                                backColorHex = backColorHex,
                            ),
                        )
                        showSavePresetDialog = false
                    },
                ) {
                    Text(
                        text = stringResource(R.string.action_confirm),
                        color = if (presetName.isNotBlank()) GyroColors.PrimaryLight else GyroColors.TextMuted,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showSavePresetDialog = false }) {
                    Text(
                        text = stringResource(R.string.action_cancel),
                        color = GyroColors.TextSecondary,
                    )
                }
            },
        )
    }

    deletingPreset?.let { target ->
        GyroConfirmDialog(
            title = stringResource(R.string.sub_style_preset_delete_title),
            message = stringResource(R.string.sub_style_preset_delete_desc, target.name),
            confirmText = stringResource(R.string.sub_online_custom_delete),
            onConfirm = {
                onDeletePreset(target.id)
                deletingPreset = null
            },
            onDismiss = { deletingPreset = null },
            isDestructive = true,
        )
    }

    if (showTextColorPicker) {
        GyroColorPickerDialog(
            title = stringResource(R.string.sub_color_title),
            initialColorHex = colorHex,
            onConfirm = { hex ->
                onSetColor(hex)
                showTextColorPicker = false
            },
            onDismiss = { showTextColorPicker = false },
        )
    }

    if (showBackColorPicker) {
        GyroColorPickerDialog(
            title = stringResource(R.string.sub_back_color_title),
            initialColorHex = backColorHex,
            onConfirm = { hex ->
                onSetBackColor(hex)
                showBackColorPicker = false
            },
            onDismiss = { showBackColorPicker = false },
        )
    }
}
