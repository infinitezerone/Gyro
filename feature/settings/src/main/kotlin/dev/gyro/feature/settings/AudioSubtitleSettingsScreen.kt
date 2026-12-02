package dev.gyro.feature.settings

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroAlertDialog
import dev.gyro.core.designsystem.component.GyroBottomSheet
import dev.gyro.core.designsystem.component.GyroConfirmDialog
import dev.gyro.core.designsystem.component.GyroButton
import dev.gyro.core.designsystem.component.GyroButtonStyle
import dev.gyro.core.designsystem.component.GyroChip
import dev.gyro.core.designsystem.component.GyroColorChipRow
import dev.gyro.core.designsystem.component.GyroColorPickerDialog
import dev.gyro.core.designsystem.component.GyroFineTuneSliderRow
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroNavigationRow
import dev.gyro.core.designsystem.component.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.GyroOptionItem
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.SubtitleStyleForm
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.SubtitlePreviewCard
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.component.GyroTextField
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.BuiltInSubtitleStylePresets
import dev.gyro.core.model.OnlineSubtitleSourceId
import dev.gyro.core.model.SubtitleStylePreset
import java.util.UUID
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_SEMI
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_SOLID
import dev.gyro.core.model.SUBTITLE_BACK_COLOR_TRANSPARENT
import dev.gyro.core.model.SUBTITLE_BORDER_SIZE_DEFAULT
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO
import dev.gyro.core.model.SUBTITLE_COLOR_CYAN
import dev.gyro.core.model.SUBTITLE_COLOR_GREEN
import dev.gyro.core.model.SUBTITLE_COLOR_WHITE
import dev.gyro.core.model.SUBTITLE_COLOR_YELLOW
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.SubtitleFontImportResult
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.UserSettings
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt

internal object LanguagePresets {
    const val AUTO = ""
    const val CHINESE = "zh,chi,zho,chs,cht,cmn"
    const val ENGLISH = "en,eng"
    const val JAPANESE = "ja,jpn"

    val orderedValues = listOf(AUTO, CHINESE, ENGLISH, JAPANESE)
}

private enum class LanguageTarget {
    AUDIO,
    SUBTITLE,
}

@Composable
fun AudioSubtitleSettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onNavigateToOnlineSubtitleSources: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val subtitleFonts by viewModel.subtitleFonts.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    val showImportToast: (SubtitleFontImportResult) -> Unit = { result ->
        val skippedOrFailed = result.skippedCount + result.failedCount
        val message = when {
            result.importedCount > 0 && skippedOrFailed > 0 -> resources.getString(
                R.string.sub_fonts_import_partial_fmt,
                result.importedCount,
                skippedOrFailed,
            )
            result.importedCount > 0 -> resources.getString(
                R.string.sub_fonts_import_success_fmt,
                result.importedCount,
            )
            else -> resources.getString(R.string.sub_fonts_import_none)
        }
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    val fontFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val result = viewModel.importSubtitleFonts(uris)
                showImportToast(result)
            }
        }
    }

    val fontFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            scope.launch {
                val result = viewModel.importSubtitleFontsFromFolder(treeUri)
                showImportToast(result)
            }
        }
    }

    AudioSubtitleSettingsContent(
        settings = settings,
        onBack = onBack,
        onUpdateNightMode = viewModel::setNightMode,
        onUpdateAudioPassthrough = viewModel::setAudioPassthrough,
        onUpdatePreferredAudioLanguages = viewModel::setPreferredAudioLanguages,
        onUpdateSubAutoLoad = viewModel::setSubAutoLoad,
        onUpdatePreferredSubtitleLanguages = viewModel::setPreferredSubtitleLanguages,
        onUpdateSubtitleScale = viewModel::setSubtitleScale,
        onUpdateSubtitlePositionPercent = viewModel::setSubtitlePositionPercent,
        onUpdateSubAssOverride = viewModel::setSubAssOverride,
        onUpdateSubtitleCodepage = viewModel::setSubtitleCodepage,
        onUpdateSubtitleColor = viewModel::setSubtitleColor,
        onUpdateSubtitleBorderSize = viewModel::setSubtitleBorderSize,
        onUpdateSubtitleBackColor = viewModel::setSubtitleBackColor,
        subtitleFonts = subtitleFonts,
        onImportSubtitleFontFiles = { fontFilesLauncher.launch(arrayOf("*/*")) },
        onImportSubtitleFontFolder = { fontFolderLauncher.launch(null) },
        onDeleteSubtitleFont = viewModel::deleteSubtitleFont,
        onClearAllSubtitleFonts = viewModel::clearAllSubtitleFonts,
        onOpenOnlineSubtitleSources = onNavigateToOnlineSubtitleSources,
        onApplyStylePreset = viewModel::applySubtitleStylePreset,
        onSaveStylePreset = viewModel::saveSubtitleStylePreset,
        onDeleteStylePreset = viewModel::deleteSubtitleStylePreset,
        modifier = modifier,
    )
}

@Composable
fun AudioSubtitleSettingsContent(
    settings: UserSettings,
    onBack: () -> Unit,
    onUpdateNightMode: (Boolean) -> Unit,
    onUpdateAudioPassthrough: (Boolean) -> Unit,
    onUpdatePreferredAudioLanguages: (String) -> Unit,
    onUpdateSubAutoLoad: (Boolean) -> Unit,
    onUpdatePreferredSubtitleLanguages: (String) -> Unit,
    onUpdateSubtitleScale: (Double) -> Unit,
    onUpdateSubtitlePositionPercent: (Long) -> Unit,
    onUpdateSubAssOverride: (SubAssOverrideMode) -> Unit,
    onUpdateSubtitleCodepage: (String) -> Unit = {},
    onUpdateSubtitleColor: (String) -> Unit = {},
    onUpdateSubtitleBorderSize: (Double) -> Unit = {},
    onUpdateSubtitleBackColor: (String) -> Unit = {},
    subtitleFonts: List<SubtitleFont> = emptyList(),
    onImportSubtitleFontFiles: () -> Unit = {},
    onImportSubtitleFontFolder: () -> Unit = {},
    onDeleteSubtitleFont: (String) -> Unit = {},
    onClearAllSubtitleFonts: () -> Unit = {},
    onOpenOnlineSubtitleSources: () -> Unit = {},
    onApplyStylePreset: (SubtitleStylePreset) -> Unit = {},
    onSaveStylePreset: (SubtitleStylePreset) -> Unit = {},
    onDeleteStylePreset: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var activeLanguageSheet by remember { mutableStateOf<LanguageTarget?>(null) }
    var customDialogTarget by remember { mutableStateOf<LanguageTarget?>(null) }
    var showCodepageSheet by remember { mutableStateOf(false) }
    var showFontsSheet by remember { mutableStateOf(false) }
    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.SettingsFormMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.settings_group_audio_subtitle),
                onBack = onBack,
            )
        },
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 1. 音频偏好
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_audio_prefs))
                    GyroSettingsGroup {
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_preferred_audio_lang),
                            value = languageDisplayLabel(settings.preferredAudioLanguages),
                            valueHighlighted = settings.preferredAudioLanguages.isNotBlank(),
                            icon = GyroIcons.AudioTrack,
                            onClick = { activeLanguageSheet = LanguageTarget.AUDIO },
                        )
                        GyroGroupDivider(insetStart = 46.dp)
                        GyroSwitchRow(
                            title = stringResource(R.string.audio_loudness_leveling),
                            subtitle = stringResource(R.string.audio_loudness_leveling_desc),
                            icon = GyroIcons.GraphicEq,
                            checked = settings.nightMode,
                            onCheckedChange = onUpdateNightMode,
                        )
                        GyroGroupDivider(insetStart = 46.dp)
                        GyroSwitchRow(
                            title = stringResource(R.string.hub_audio_passthrough),
                            subtitle = stringResource(R.string.settings_audio_passthrough_desc),
                            icon = GyroIcons.Headphones,
                            checked = settings.audioPassthrough,
                            onCheckedChange = onUpdateAudioPassthrough,
                        )
                    }
                }
            }

            // 2. 字幕加载与语言
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_subtitle_prefs))
                    GyroSettingsGroup {
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_sub_autoload),
                            subtitle = stringResource(R.string.settings_sub_autoload_desc),
                            icon = GyroIcons.Subtitles,
                            checked = settings.subAutoLoad,
                            onCheckedChange = onUpdateSubAutoLoad,
                        )
                        GyroGroupDivider(insetStart = 46.dp)
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_preferred_sub_lang),
                            value = languageDisplayLabel(settings.preferredSubtitleLanguages),
                            valueHighlighted = settings.preferredSubtitleLanguages.isNotBlank(),
                            icon = GyroIcons.Globe,
                            onClick = { activeLanguageSheet = LanguageTarget.SUBTITLE },
                        )
                        GyroGroupDivider(insetStart = 46.dp)
                        GyroNavigationRow(
                            title = stringResource(R.string.sub_codepage_title),
                            value = subtitleCodepageLabel(settings.subtitleCodepage),
                            valueHighlighted = !settings.subtitleCodepage.equals(
                                SUBTITLE_CODEPAGE_AUTO,
                                ignoreCase = true,
                            ),
                            icon = GyroIcons.SubtitlesOutline,
                            onClick = { showCodepageSheet = true },
                        )
                        GyroGroupDivider(insetStart = 46.dp)
                        GyroNavigationRow(
                            title = stringResource(R.string.sub_fonts_title),
                            subtitle = stringResource(R.string.sub_fonts_desc),
                            value = if (subtitleFonts.isEmpty()) {
                                stringResource(R.string.sub_fonts_empty)
                            } else {
                                stringResource(R.string.sub_fonts_count_fmt, subtitleFonts.size)
                            },
                            valueHighlighted = subtitleFonts.isNotEmpty(),
                            icon = GyroIcons.Folder,
                            onClick = { showFontsSheet = true },
                        )
                        GyroGroupDivider(insetStart = 46.dp)
                        val enabledBuiltInNames = OnlineSubtitleSourceId.entries.mapNotNull { sourceId ->
                            val cfg = settings.onlineSubtitleSources[sourceId.key]
                            if (cfg?.enabled == true && cfg.apiKey.isNotBlank()) sourceId.displayName else null
                        }
                        val enabledCustomNames = settings.customOnlineSubtitleSources
                            .filter { it.enabled && it.name.isNotBlank() && it.searchUrlTemplate.isNotBlank() }
                            .map { it.name }
                        val enabledAllNames = enabledBuiltInNames + enabledCustomNames
                        GyroNavigationRow(
                            title = stringResource(R.string.sub_online_sources_title),
                            subtitle = stringResource(R.string.sub_online_sources_desc),
                            value = if (enabledAllNames.isEmpty()) {
                                stringResource(R.string.sub_online_source_not_configured)
                            } else {
                                enabledAllNames.joinToString(", ")
                            },
                            valueHighlighted = enabledAllNames.isNotEmpty(),
                            icon = GyroIcons.Globe,
                            onClick = onOpenOnlineSubtitleSources,
                        )
                    }
                }
            }

            // 3. 默认字幕样式
            item {
                var previewScale by remember(settings.subtitleScale) { mutableDoubleStateOf(settings.subtitleScale) }
                var previewPos by remember(settings.subtitlePositionPercent) { mutableLongStateOf(settings.subtitlePositionPercent) }
                var previewBorderSize by remember(settings.subtitleBorderSize) { mutableDoubleStateOf(settings.subtitleBorderSize) }

                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_sub_default_style))
                    GyroSettingsGroup {
                        SubtitlePreviewCard(
                            fontScale = previewScale,
                            subPos = previewPos,
                            textColorHex = settings.subtitleColor,
                            borderSize = previewBorderSize,
                            backColorHex = settings.subtitleBackColor,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                        )

                        Text(
                            text = stringResource(R.string.sub_style_scope_hint),
                            fontSize = 11.5.sp,
                            color = GyroColors.TextMuted,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        Spacer(modifier = Modifier.height(6.dp))

                        SubtitleStyleForm(
                            scaleApplies = true,
                            styleApplies = true,
                            styleHint = null,
                            overrideMode = settings.subAssOverrideLevel,
                            onSetOverrideMode = onUpdateSubAssOverride,
                            userPresets = settings.subtitleStylePresets,
                            onApplyPreset = onApplyStylePreset,
                            onSavePreset = onSaveStylePreset,
                            onDeletePreset = onDeleteStylePreset,
                            scale = previewScale,
                            onSetScale = { previewScale = it },
                            onSetScaleFinished = onUpdateSubtitleScale,
                            pos = previewPos,
                            onSetPos = { previewPos = it },
                            onSetPosFinished = onUpdateSubtitlePositionPercent,
                            colorHex = settings.subtitleColor,
                            onSetColor = onUpdateSubtitleColor,
                            borderSize = previewBorderSize,
                            onSetBorderSize = { previewBorderSize = it },
                            onSetBorderSizeFinished = onUpdateSubtitleBorderSize,
                            backColorHex = settings.subtitleBackColor,
                            onSetBackColor = onUpdateSubtitleBackColor,
                        )
                    }
                }
            }
        }
    }

    activeLanguageSheet?.let { target ->
        val currentValue = when (target) {
            LanguageTarget.AUDIO -> settings.preferredAudioLanguages
            LanguageTarget.SUBTITLE -> settings.preferredSubtitleLanguages
        }.trim()
        val sheetTitle = when (target) {
            LanguageTarget.AUDIO -> stringResource(R.string.settings_preferred_audio_lang)
            LanguageTarget.SUBTITLE -> stringResource(R.string.settings_preferred_sub_lang)
        }
        val isCustom = currentValue.isNotBlank() && currentValue !in LanguagePresets.orderedValues

        GyroOptionBottomSheet(
            title = sheetTitle,
            options = listOf(
                GyroOptionItem(
                    title = stringResource(R.string.settings_lang_auto),
                    selected = currentValue.isEmpty(),
                ),
                GyroOptionItem(
                    title = stringResource(R.string.settings_lang_zh),
                    subtitle = LanguagePresets.CHINESE,
                    selected = currentValue == LanguagePresets.CHINESE,
                ),
                GyroOptionItem(
                    title = stringResource(R.string.settings_lang_en),
                    subtitle = LanguagePresets.ENGLISH,
                    selected = currentValue == LanguagePresets.ENGLISH,
                ),
                GyroOptionItem(
                    title = stringResource(R.string.settings_lang_ja),
                    subtitle = LanguagePresets.JAPANESE,
                    selected = currentValue == LanguagePresets.JAPANESE,
                ),
                GyroOptionItem(
                    title = stringResource(R.string.settings_lang_custom),
                    subtitle = if (isCustom) currentValue else stringResource(R.string.settings_lang_custom_hint),
                    selected = isCustom,
                ),
            ),
            onSelect = { idx ->
                activeLanguageSheet = null
                if (idx < LanguagePresets.orderedValues.size) {
                    val chosen = LanguagePresets.orderedValues[idx]
                    when (target) {
                        LanguageTarget.AUDIO -> onUpdatePreferredAudioLanguages(chosen)
                        LanguageTarget.SUBTITLE -> onUpdatePreferredSubtitleLanguages(chosen)
                    }
                } else {
                    customDialogTarget = target
                }
            },
            onDismiss = { activeLanguageSheet = null },
        )
    }

    customDialogTarget?.let { target ->
        val initialText = when (target) {
            LanguageTarget.AUDIO -> settings.preferredAudioLanguages
            LanguageTarget.SUBTITLE -> settings.preferredSubtitleLanguages
        }
        val dialogTitle = when (target) {
            LanguageTarget.AUDIO -> stringResource(R.string.settings_preferred_audio_lang)
            LanguageTarget.SUBTITLE -> stringResource(R.string.settings_preferred_sub_lang)
        }
        var text by remember(target) { mutableStateOf(initialText) }

        GyroAlertDialog(
            onDismissRequest = { customDialogTarget = null },
            title = {
                Text(
                    text = dialogTitle,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.settings_lang_custom_hint),
                        fontSize = 12.sp,
                        color = GyroColors.TextSecondary,
                    )
                    GyroTextField(
                        value = text,
                        onValueChange = { text = it },
                        placeholder = "zh,chi,en,eng",
                        showClearButton = true,
                        autoFocus = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val cleaned = text.split(',')
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .joinToString(",")
                        when (target) {
                            LanguageTarget.AUDIO -> onUpdatePreferredAudioLanguages(cleaned)
                            LanguageTarget.SUBTITLE -> onUpdatePreferredSubtitleLanguages(cleaned)
                        }
                        customDialogTarget = null
                    },
                ) {
                    Text(stringResource(R.string.action_confirm), color = GyroColors.PrimaryLight)
                }
            },
            dismissButton = {
                TextButton(onClick = { customDialogTarget = null }) {
                    Text(stringResource(R.string.action_cancel), color = GyroColors.TextSecondary)
                }
            },
        )
    }

    if (showCodepageSheet) {
        val codepageItems = listOf(
            SUBTITLE_CODEPAGE_AUTO to stringResource(R.string.sub_codepage_auto),
            "utf-8" to stringResource(R.string.sub_codepage_utf8),
            "gb18030" to stringResource(R.string.sub_codepage_gb18030),
            "big5" to stringResource(R.string.sub_codepage_big5),
            "shift-jis" to stringResource(R.string.sub_codepage_shift_jis),
            "euc-kr" to stringResource(R.string.sub_codepage_euc_kr),
        )
        GyroOptionBottomSheet(
            title = stringResource(R.string.sub_codepage_title),
            options = codepageItems.map { (value, label) ->
                GyroOptionItem(
                    title = label,
                    selected = settings.subtitleCodepage.equals(value, ignoreCase = true),
                )
            },
            onSelect = { idx ->
                showCodepageSheet = false
                codepageItems.getOrNull(idx)?.let { (value, _) ->
                    onUpdateSubtitleCodepage(value)
                }
            },
            onDismiss = { showCodepageSheet = false },
        )
    }

    if (showFontsSheet) {
        SubtitleFontsBottomSheet(
            fonts = subtitleFonts,
            onImportFiles = onImportSubtitleFontFiles,
            onImportFolder = onImportSubtitleFontFolder,
            onDeleteFont = onDeleteSubtitleFont,
            onClearAll = onClearAllSubtitleFonts,
            onDismiss = { showFontsSheet = false },
        )
    }

}

@Composable
private fun SubtitleFontsBottomSheet(
    fonts: List<SubtitleFont>,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
    onDeleteFont: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    var showClearConfirm by remember { mutableStateOf(false) }

    GyroBottomSheet(
        title = stringResource(R.string.sub_fonts_title),
        subtitle = stringResource(R.string.sub_fonts_applying_hint),
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (fonts.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = { showClearConfirm = true }) {
                        Text(
                            text = stringResource(R.string.sub_fonts_clear_all),
                            color = GyroColors.PrimaryLight,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GyroButton(
                    text = stringResource(R.string.sub_fonts_import_files),
                    onClick = onImportFiles,
                    style = GyroButtonStyle.Primary,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.weight(1f),
                )
                GyroButton(
                    text = stringResource(R.string.sub_fonts_import_folder),
                    onClick = onImportFolder,
                    style = GyroButtonStyle.Outlined,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.weight(1f),
                )
            }

            if (fonts.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = GyroColors.Surface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.sub_fonts_empty_sheet_hint),
                        fontSize = 13.sp,
                        color = GyroColors.TextSecondary,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = GyroColors.Surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 280.dp),
                ) {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(fonts, key = { it.fileName }) { font ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = font.fileName,
                                        fontSize = 14.sp,
                                        color = GyroColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = formatFontFileSize(font.sizeBytes),
                                        fontSize = 12.sp,
                                        color = GyroColors.TextMuted,
                                    )
                                }
                                IconButton(onClick = { onDeleteFont(font.fileName) }) {
                                    Icon(
                                        imageVector = GyroIcons.Delete,
                                        contentDescription = stringResource(R.string.sub_fonts_delete_cd),
                                        tint = GyroColors.TextSecondary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                            GyroGroupDivider(insetStart = 14.dp)
                        }
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        GyroConfirmDialog(
            title = stringResource(R.string.sub_fonts_clear_confirm_title),
            message = stringResource(R.string.sub_fonts_clear_confirm_desc, fonts.size),
            confirmText = stringResource(R.string.sub_fonts_clear_all),
            onConfirm = {
                showClearConfirm = false
                onClearAll()
            },
            onDismiss = { showClearConfirm = false },
            isDestructive = true,
        )
    }
}

private fun formatFontFileSize(sizeBytes: Long): String {
    val kb = sizeBytes / 1024.0
    return if (kb >= 1024.0) {
        String.format(Locale.US, "%.1f MB", kb / 1024.0)
    } else {
        String.format(Locale.US, "%.0f KB", kb.coerceAtLeast(1.0))
    }
}

@Composable
private fun subtitleCodepageLabel(codepage: String): String = when (codepage.trim().lowercase()) {
    "", SUBTITLE_CODEPAGE_AUTO -> stringResource(R.string.sub_codepage_auto)
    "utf-8", "utf8" -> stringResource(R.string.sub_codepage_utf8)
    "gb18030", "gbk", "gb2312" -> stringResource(R.string.sub_codepage_gb18030)
    "big5" -> stringResource(R.string.sub_codepage_big5)
    "shift-jis", "sjis" -> stringResource(R.string.sub_codepage_shift_jis)
    "euc-kr" -> stringResource(R.string.sub_codepage_euc_kr)
    else -> codepage.trim().uppercase()
}

@Composable
internal fun languageDisplayLabel(code: String): String = when (code.trim()) {
    "" -> stringResource(R.string.settings_lang_auto_short)
    LanguagePresets.CHINESE -> stringResource(R.string.settings_lang_zh)
    LanguagePresets.ENGLISH -> stringResource(R.string.settings_lang_en)
    LanguagePresets.JAPANESE -> stringResource(R.string.settings_lang_ja)
    else -> code.trim()
}

