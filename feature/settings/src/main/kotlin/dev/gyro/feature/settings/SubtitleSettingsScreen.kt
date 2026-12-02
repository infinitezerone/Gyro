package dev.gyro.feature.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroBottomSheet
import dev.gyro.core.designsystem.component.GyroButton
import dev.gyro.core.designsystem.component.GyroButtonStyle
import dev.gyro.core.designsystem.component.GyroConfirmDialog
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroNavigationRow
import dev.gyro.core.designsystem.component.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.GyroOptionItem
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSnackbarHost
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.SubtitlePreviewCard
import dev.gyro.core.designsystem.component.SubtitleStyleForm
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.OnlineSubtitleSourceId
import dev.gyro.core.model.SUBTITLE_CODEPAGE_AUTO
import dev.gyro.core.model.SubAssOverrideMode
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.SubtitleFontImportResult
import dev.gyro.core.model.SubtitleStylePreset
import dev.gyro.core.model.UserSettings
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
fun SubtitleSettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onNavigateToOnlineSubtitleSources: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val subtitleFonts by viewModel.subtitleFonts.collectAsStateWithLifecycle()
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val showImportNotice: (SubtitleFontImportResult) -> Unit = { result ->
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
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    val fontFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            scope.launch {
                showImportNotice(viewModel.importSubtitleFonts(uris))
            }
        }
    }

    val fontFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            scope.launch {
                showImportNotice(viewModel.importSubtitleFontsFromFolder(treeUri))
            }
        }
    }

    SubtitleSettingsContent(
        settings = settings,
        onBack = onBack,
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
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}

@Composable
fun SubtitleSettingsContent(
    settings: UserSettings,
    onBack: () -> Unit,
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
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    modifier: Modifier = Modifier,
) {
    var showLanguageSheet by remember { mutableStateOf(false) }
    var showCustomDialog by remember { mutableStateOf(false) }
    var showCodepageSheet by remember { mutableStateOf(false) }
    var showFontsSheet by remember { mutableStateOf(false) }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.SettingsFormMaxWidth,
        snackbarHost = { GyroSnackbarHost(snackbarHostState) },
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.settings_subtitle_title),
                onBack = onBack,
            )
        },
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
        ) {
            // 1. 字幕加载、语言与字体
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_group_subtitle_prefs))
                    GyroSettingsGroup {
                        GyroSwitchRow(
                            title = stringResource(R.string.settings_sub_autoload),
                            icon = GyroIcons.Subtitles,
                            checked = settings.subAutoLoad,
                            onCheckedChange = onUpdateSubAutoLoad,
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.settings_preferred_sub_lang),
                            value = languageDisplayLabel(settings.preferredSubtitleLanguages),
                            valueHighlighted = settings.preferredSubtitleLanguages.isNotBlank(),
                            icon = GyroIcons.Globe,
                            onClick = { showLanguageSheet = true },
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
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
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.sub_fonts_title),
                            value = if (subtitleFonts.isEmpty()) {
                                stringResource(R.string.sub_fonts_empty)
                            } else {
                                stringResource(R.string.sub_fonts_count_fmt, subtitleFonts.size)
                            },
                            valueHighlighted = subtitleFonts.isNotEmpty(),
                            icon = GyroIcons.Folder,
                            onClick = { showFontsSheet = true },
                        )
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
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

            // 2. 默认字幕样式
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
                            modifier = Modifier.padding(
                                start = GyroDimens.ContentInset,
                                end = GyroDimens.ContentInset,
                                top = 12.dp,
                                bottom = 4.dp,
                            ),
                        )

                        Text(
                            text = stringResource(R.string.sub_style_scope_hint),
                            style = GyroTypography.Subtitle,
                            color = GyroColors.TextMuted,
                            modifier = Modifier.padding(horizontal = GyroDimens.ContentInset),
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

    if (showLanguageSheet) {
        LanguagePickerBottomSheet(
            title = stringResource(R.string.settings_preferred_sub_lang),
            currentValue = settings.preferredSubtitleLanguages,
            onSelectPreset = onUpdatePreferredSubtitleLanguages,
            onRequestCustom = { showCustomDialog = true },
            onDismiss = { showLanguageSheet = false },
        )
    }

    if (showCustomDialog) {
        CustomLanguageDialog(
            title = stringResource(R.string.settings_preferred_sub_lang),
            initialValue = settings.preferredSubtitleLanguages,
            onConfirm = { cleaned ->
                onUpdatePreferredSubtitleLanguages(cleaned)
                showCustomDialog = false
            },
            onDismiss = { showCustomDialog = false },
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
                        style = GyroTypography.Body,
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
                                        style = GyroTypography.RowTitle,
                                        color = GyroColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = formatFontFileSize(font.sizeBytes),
                                        style = GyroTypography.Subtitle,
                                        color = GyroColors.TextMuted,
                                    )
                                }
                                IconButton(onClick = { onDeleteFont(font.fileName) }) {
                                    Icon(
                                        imageVector = GyroIcons.Delete,
                                        contentDescription = stringResource(R.string.sub_fonts_delete_cd),
                                        tint = GyroColors.TextSecondary,
                                        modifier = Modifier.size(GyroDimens.IconLeading),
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
