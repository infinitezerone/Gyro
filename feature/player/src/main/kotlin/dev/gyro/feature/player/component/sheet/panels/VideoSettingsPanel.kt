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
import androidx.compose.runtime.remember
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
import dev.gyro.core.ui.component.settings.DebandSelectorControl
import dev.gyro.core.designsystem.component.settings.GyroActionRow
import dev.gyro.core.designsystem.component.settings.GyroFineTuneSliderRow
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroMpvConfBanner
import dev.gyro.core.designsystem.component.settings.GyroRadioRow
import dev.gyro.core.designsystem.component.control.GyroSegmentedControl
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.settings.GyroSwitchRow
import dev.gyro.core.ui.component.settings.HwdecSelectorControl
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.SettingScope
import dev.gyro.engine.model.ResizeMode
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.PlayerVideoSettingsPanelUiState
import dev.gyro.feature.player.component.sheet.common.SheetScopeBadge
import dev.gyro.feature.player.component.sheet.common.SheetSectionHeader
import dev.gyro.feature.player.component.sheet.common.SheetSectionSpacing
import dev.gyro.feature.player.component.sheet.common.displayLabel
import dev.gyro.feature.player.component.sheet.common.sortEditionsForDisplay
import java.io.File
import kotlin.math.roundToInt

/** Single scope contract shared by video settings sections, badges, and contract tests. */
internal enum class VideoSettingItem(val scope: SettingScope) {
    RESIZE_MODE(SettingScope.SESSION),
    VIDEO_HFLIP(SettingScope.SESSION),
    EDITIONS(SettingScope.FILE),
    HWDEC(SettingScope.SESSION),
    COLOR_CALIBRATION(SettingScope.SESSION),
    GLSL_SHADERS(SettingScope.SESSION),
    DEBAND(SettingScope.GLOBAL),
    DEINTERLACE(SettingScope.GLOBAL),
    AMBIENT_MODE(SettingScope.GLOBAL),
}

@Composable
private fun SettingScope.displayLabel(): String = when (this) {
    SettingScope.FILE -> stringResource(R.string.player_scope_session)
    SettingScope.SESSION -> stringResource(R.string.player_scope_playback_session)
    SettingScope.GLOBAL -> stringResource(R.string.player_scope_global)
}

/** 'Video' subpage: lays out all display settings under section headers (aspect ratio and mirroring, versions, decode mode, color calibration, image enhancement). */
@Composable
internal fun VideoSettingsPanelContent(
    state: PlayerVideoSettingsPanelUiState,
    callbacks: PlayerSheetCallbacks,
) {
    val activeVideoMpvKeys = remember(state.mpvConfOverriddenKeys) {
        state.mpvConfOverriddenKeys
            .map { it.trim().lowercase() }
            .filter { it in MpvConfig.VIDEO_UI_KEYS }
            .sorted()
    }
    val hasColorModifications = state.hasColorModifications

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 6.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(SheetSectionSpacing),
    ) {
        if (activeVideoMpvKeys.isNotEmpty()) {
            GyroMpvConfBanner(
                overriddenKeys = activeVideoMpvKeys,
                subtitle = stringResource(R.string.mpv_config_banner_player_hint),
            )
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            SheetSectionHeader(
                title = stringResource(R.string.aspect_title),
                scopeLabel = VideoSettingItem.RESIZE_MODE.scope.displayLabel(),
            )
            VideoGeometryCard(
                currentMode = state.currentResizeMode,
                onSelectMode = callbacks.onSelectResizeMode,
                videoHFlip = state.videoHFlip,
                onToggleHFlip = callbacks.onToggleVideoHFlip,
            )
        }

        if (state.editions.size > 1) {
            EditionSelectorCard(
                state = state,
                callbacks = callbacks,
            )
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            SheetSectionHeader(
                title = stringResource(R.string.settings_default_hwdec),
                scopeLabel = VideoSettingItem.HWDEC.scope.displayLabel(),
            )
            GyroSettingsGroup {
                HwdecSelectorControl(
                    selectedMode = state.hwdecMode,
                    onSelectMode = callbacks.onSetHwdec,
                    modifier = Modifier.padding(
                        horizontal = GyroDimens.ContentInset,
                        vertical = 12.dp,
                    ),
                )
            }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            SheetSectionHeader(
                title = stringResource(R.string.settings_video_color_calibration),
                scopeLabel = VideoSettingItem.COLOR_CALIBRATION.scope.displayLabel(),
                actionLabel = stringResource(R.string.action_reset),
                onActionClick = callbacks.onResetColors,
                actionEnabled = hasColorModifications,
            )
            VideoColorCard(
                state = state,
                callbacks = callbacks,
            )
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            SheetSectionHeader(title = stringResource(R.string.sheet_section_picture_enhance))
            VideoEnhanceSection(
                state = state,
                callbacks = callbacks,
            )
        }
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
        // 1. Aspect ratio
        GyroSegmentedControl(
            options = options.map { it.displayLabel() },
            selectedIndex = options.indexOf(currentMode).coerceAtLeast(0),
            onSelect = { idx -> onSelectMode(options[idx]) },
            modifier = Modifier.padding(
                horizontal = GyroDimens.ContentInset,
                vertical = 12.dp,
            ),
        )

        GyroGroupDivider()

        // 2. Horizontal mirroring
        GyroSwitchRow(
            title = stringResource(R.string.video_mirror_flip),
            icon = GyroIcons.Flip,
            checked = videoHFlip,
            onCheckedChange = { onToggleHFlip() },
        )
    }
}

@Composable
private fun VideoEnhanceSection(
    state: PlayerVideoSettingsPanelUiState,
    callbacks: PlayerSheetCallbacks,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GyroSettingsGroup {
            InlineScopeSubHeader(
                title = stringResource(R.string.sheet_section_shaders),
                scope = VideoSettingItem.GLSL_SHADERS.scope,
            )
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
            InlineScopeSubHeader(
                title = stringResource(R.string.settings_deband),
                scope = VideoSettingItem.DEBAND.scope,
            )
            DebandSelectorControl(
                selectedStrength = state.debandStrength,
                onSelectStrength = callbacks.onSetDebandStrength,
                modifier = Modifier.padding(
                    horizontal = GyroDimens.ContentInset,
                    vertical = 10.dp,
                ),
            )
            GyroGroupDivider()
            GyroSwitchRow(
                title = stringResource(R.string.settings_deinterlace),
                subtitle = "${stringResource(R.string.settings_deinterlace_desc)} · ${VideoSettingItem.DEINTERLACE.scope.displayLabel()}",
                checked = state.deinterlace,
                onCheckedChange = callbacks.onSetDeinterlace,
            )
            GyroGroupDivider()
            GyroSwitchRow(
                title = stringResource(R.string.video_ambient_mode),
                subtitle = "${stringResource(R.string.video_ambient_mode_desc)} · ${VideoSettingItem.AMBIENT_MODE.scope.displayLabel()}",
                icon = GyroIcons.AutoAwesome,
                checked = state.ambientMode,
                onCheckedChange = callbacks.onSetAmbientMode,
            )
        }
    }
}

@Composable
private fun InlineScopeSubHeader(
    title: String,
    scope: SettingScope,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(GyroDimens.InlineGap),
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp),
    ) {
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = GyroColors.TextSecondary,
        )
        SheetScopeBadge(label = scope.displayLabel())
    }
}

@Composable
private fun VideoColorCard(
    state: PlayerVideoSettingsPanelUiState,
    callbacks: PlayerSheetCallbacks,
) {
    GyroSettingsGroup {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 6.dp),
        ) {
            GyroFineTuneSliderRow(
                label = stringResource(R.string.color_label_brightness),
                valueText = formatSignedInt(state.brightness),
                value = state.brightness.toFloat(),
                valueRange = -100f..100f,
                snapValue = state.brightnessBaseline.toFloat(),
                snapThreshold = 2.5f,
                isModified = state.brightness != state.brightnessBaseline,
                centeredZero = true,
                onValueChange = { callbacks.onSetBrightness(it.roundToInt()) },
            )
            GyroFineTuneSliderRow(
                label = stringResource(R.string.color_label_contrast),
                valueText = formatSignedInt(state.contrast),
                value = state.contrast.toFloat(),
                valueRange = -100f..100f,
                snapValue = state.contrastBaseline.toFloat(),
                snapThreshold = 2.5f,
                isModified = state.contrast != state.contrastBaseline,
                centeredZero = true,
                onValueChange = { callbacks.onSetContrast(it.roundToInt()) },
            )
            GyroFineTuneSliderRow(
                label = stringResource(R.string.color_label_saturation),
                valueText = formatSignedInt(state.saturation),
                value = state.saturation.toFloat(),
                valueRange = -100f..100f,
                snapValue = state.saturationBaseline.toFloat(),
                snapThreshold = 2.5f,
                isModified = state.saturation != state.saturationBaseline,
                centeredZero = true,
                onValueChange = { callbacks.onSetSaturation(it.roundToInt()) },
            )
        }
    }
}

@Composable
private fun EditionSelectorCard(
    state: PlayerVideoSettingsPanelUiState,
    callbacks: PlayerSheetCallbacks,
) {
    val displayEditions = remember(state.editions) {
        sortEditionsForDisplay(state.editions)
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        SheetSectionHeader(
            title = stringResource(R.string.player_editions_title),
            scopeLabel = VideoSettingItem.EDITIONS.scope.displayLabel(),
        )
        GyroSettingsGroup {
            displayEditions.forEachIndexed { index, item ->
                if (index > 0) GyroGroupDivider()
                GyroRadioRow(
                    title = item.primaryLabel,
                    subtitle = item.subtitle,
                    selected = item.edition.isSelected,
                    onClick = { callbacks.onSelectEdition(item.edition.id) },
                )
            }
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
                    else GyroColors.PanelTrack,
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
            modifier = Modifier.size(44.dp),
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
