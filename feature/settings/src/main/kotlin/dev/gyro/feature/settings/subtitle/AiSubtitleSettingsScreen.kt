package dev.gyro.feature.settings.subtitle

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroActionRow
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroNavigationRow
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSegmentedControl
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.LocalSnackbarHostState
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.OnDeviceAsrModelCatalog
import dev.gyro.core.model.OnDeviceAsrModelId
import dev.gyro.core.model.OnDeviceModelInstallState
import dev.gyro.core.model.OnDeviceTranslationModelCatalog
import dev.gyro.core.model.OnDeviceTranslationModelId
import dev.gyro.feature.settings.SettingsViewModel
import java.net.URI
import kotlinx.coroutines.launch

private enum class ActiveAiSubtitleSheet {
    ASR_MODELS,
    CLOUD_ASR,
    SOURCE_LANG,
    TRANSLATION_MODELS,
    CLOUD_TRANSLATION,
    TARGET_LANG,
}

@Composable
fun AiSubtitleSettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val modelStates by viewModel.aiSubtitleModelStates.collectAsStateWithLifecycle()
    val translationModelStates by viewModel.aiSubtitleTranslationModelStates.collectAsStateWithLifecycle()
    val sileroVadInstalled by viewModel.sileroVadInstalled.collectAsStateWithLifecycle()
    val snackbarHostState = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val savedNotice = stringResource(R.string.ai_subtitle_saved_notice)
    val context = LocalContext.current
    var pendingImportModelId by remember { mutableStateOf<OnDeviceAsrModelId?>(null) }
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val targetId = pendingImportModelId
        pendingImportModelId = null
        if (uri != null && targetId != null) {
            viewModel.importAiSubtitleModelArchive(targetId) {
                context.contentResolver.openInputStream(uri)
            }
        }
    }
    var pendingImportTranslationModelId by remember { mutableStateOf<OnDeviceTranslationModelId?>(null) }
    val translationImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val targetId = pendingImportTranslationModelId
        pendingImportTranslationModelId = null
        if (uri != null && targetId != null) {
            viewModel.importAiSubtitleTranslationModel(targetId) {
                context.contentResolver.openInputStream(uri)
            }
        }
    }

    AiSubtitleSettingsContent(
        persisted = settings.aiSubtitle,
        modelStates = modelStates,
        translationModelStates = translationModelStates,
        sileroVadInstalled = sileroVadInstalled,
        onBack = onBack,
        onSave = { updated, showNotice ->
            viewModel.updateAiSubtitleSettings { updated.sanitized() }
            if (showNotice) {
                scope.launch { snackbarHostState.showSnackbar(savedNotice) }
            }
        },
        onTestConnection = viewModel::testAiSubtitleConnection,
        onDownloadModel = viewModel::downloadAiSubtitleModel,
        onCancelDownload = viewModel::cancelAiSubtitleModelDownload,
        onImportModel = { modelId ->
            pendingImportModelId = modelId
            importLauncher.launch(arrayOf("*/*"))
        },
        onDeleteModel = viewModel::deleteAiSubtitleModel,
        onDownloadTranslationModel = viewModel::downloadAiSubtitleTranslationModel,
        onCancelTranslationDownload = viewModel::cancelAiSubtitleTranslationModelDownload,
        onImportTranslationModel = { modelId ->
            pendingImportTranslationModelId = modelId
            translationImportLauncher.launch(arrayOf("*/*"))
        },
        onDeleteTranslationModel = viewModel::deleteAiSubtitleTranslationModel,
        onDownloadSileroVad = viewModel::downloadSileroVad,
        snackbarHostState = snackbarHostState,
        modifier = modifier,
    )
}

@Composable
internal fun AiSubtitleSettingsContent(
    persisted: AiSubtitleSettings,
    onBack: () -> Unit,
    onSave: (AiSubtitleSettings, Boolean) -> Unit,
    onTestConnection: suspend (String, String) -> Result<Int>,
    modelStates: Map<OnDeviceAsrModelId, OnDeviceModelInstallState> = emptyMap(),
    translationModelStates: Map<OnDeviceTranslationModelId, OnDeviceModelInstallState> = emptyMap(),
    sileroVadInstalled: Boolean = false,
    onDownloadModel: (OnDeviceAsrModelId) -> Unit = {},
    onCancelDownload: (OnDeviceAsrModelId) -> Unit = {},
    onImportModel: (OnDeviceAsrModelId) -> Unit = {},
    onDeleteModel: (OnDeviceAsrModelId) -> Unit = {},
    onDownloadTranslationModel: (OnDeviceTranslationModelId) -> Unit = {},
    onCancelTranslationDownload: (OnDeviceTranslationModelId) -> Unit = {},
    onImportTranslationModel: (OnDeviceTranslationModelId) -> Unit = {},
    onDeleteTranslationModel: (OnDeviceTranslationModelId) -> Unit = {},
    onDownloadSileroVad: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER")
    snackbarHostState: SnackbarHostState = LocalSnackbarHostState.current,
    modifier: Modifier = Modifier,
) {
    var activeSheet by remember { mutableStateOf<ActiveAiSubtitleSheet?>(null) }
    var isDownloadingVad by remember { mutableStateOf(false) }
    LaunchedEffect(sileroVadInstalled) {
        if (sileroVadInstalled) isDownloadingVad = false
    }

    val backendOptions = listOf(
        stringResource(R.string.ai_subtitle_backend_local_short),
        stringResource(R.string.ai_subtitle_backend_cloud_short),
    )

    val selectedAsrSpec = remember(persisted.localModelId) {
        OnDeviceAsrModelCatalog.specFor(persisted.localModelId)
    }
    val selectedAsrInstalled = modelStates[persisted.localModelId] is OnDeviceModelInstallState.Installed
    val installedLabel = stringResource(R.string.ai_subtitle_status_installed)
    val notInstalledLabel = stringResource(R.string.ai_subtitle_status_not_installed)
    val notConfiguredLabel = stringResource(R.string.ai_subtitle_status_not_configured)
    val reuseAsrLabel = stringResource(R.string.ai_subtitle_status_reuse_asr)

    val translationSpec = remember { OnDeviceTranslationModelCatalog.models.first() }
    val translationInstalled = translationModelStates[translationSpec.id] is OnDeviceModelInstallState.Installed

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.SettingsFormMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.ai_subtitle_settings_title),
                onBack = onBack,
            )
        },
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
        ) {
            // 1. 基础开关卡片
            item {
                GyroSettingsGroup {
                    GyroSwitchRow(
                        title = stringResource(R.string.ai_subtitle_toggle_title),
                        subtitle = stringResource(R.string.ai_subtitle_settings_subtitle),
                        icon = GyroIcons.AutoAwesome,
                        checked = persisted.enabled,
                        onCheckedChange = { enabled ->
                            onSave(persisted.copy(enabled = enabled), false)
                        },
                    )
                    GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                    GyroSwitchRow(
                        title = stringResource(R.string.ai_subtitle_bilingual_title),
                        checked = persisted.showBilingual,
                        onCheckedChange = { show ->
                            onSave(persisted.copy(showBilingual = show), false)
                        },
                    )
                }
            }

            // 2. 语音识别 (ASR) 卡片
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    GyroSectionHeader(title = stringResource(R.string.ai_subtitle_asr_section))
                    GyroSettingsGroup {
                        GyroSegmentedControl(
                            options = backendOptions,
                            selectedIndex = if (persisted.backendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL) 0 else 1,
                            onSelect = { index ->
                                val kind = if (index == 0) {
                                    AiSubtitleBackendKind.ON_DEVICE_LOCAL
                                } else {
                                    AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
                                }
                                if (kind != persisted.backendKind) {
                                    onSave(persisted.copy(backendKind = kind), false)
                                }
                            },
                            modifier = Modifier.padding(
                                horizontal = GyroDimens.ContentInset,
                                vertical = 12.dp,
                            ),
                        )
                        GyroGroupDivider(insetStart = GyroDimens.ContentInset)
                        GyroNavigationRow(
                            title = stringResource(R.string.ai_subtitle_source_lang_row),
                            value = formatLanguageLabel(persisted.sourceLanguage, isSource = true),
                            onClick = { activeSheet = ActiveAiSubtitleSheet.SOURCE_LANG },
                        )
                        GyroGroupDivider(insetStart = GyroDimens.ContentInset)
                        if (persisted.backendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL) {
                            GyroNavigationRow(
                                title = stringResource(R.string.ai_subtitle_asr_local_model_row),
                                value = "${selectedAsrSpec.displayName.substringBefore(" (")} · ${
                                    if (selectedAsrInstalled) installedLabel else notInstalledLabel
                                }",
                                valueHighlighted = selectedAsrInstalled,
                                onClick = { activeSheet = ActiveAiSubtitleSheet.ASR_MODELS },
                            )
                        } else {
                            val configured = persisted.asrApiKey.isNotBlank() && persisted.asrBaseUrl.isNotBlank()
                            val summary = if (configured) {
                                listOfNotNull(hostOf(persisted.asrBaseUrl), persisted.asrModel.ifBlank { null })
                                    .joinToString(" · ")
                            } else {
                                notConfiguredLabel
                            }
                            GyroNavigationRow(
                                title = stringResource(R.string.ai_subtitle_asr_cloud_api_row),
                                value = summary,
                                valueHighlighted = configured,
                                onClick = { activeSheet = ActiveAiSubtitleSheet.CLOUD_ASR },
                            )
                        }
                    }
                }
            }

            // 3. 实时翻译卡片
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    GyroSectionHeader(title = stringResource(R.string.ai_subtitle_translation_section))
                    GyroSettingsGroup {
                        GyroSwitchRow(
                            title = stringResource(R.string.ai_subtitle_translation_enable),
                            checked = persisted.translationEnabled,
                            onCheckedChange = { enabled ->
                                onSave(persisted.copy(translationEnabled = enabled), false)
                            },
                        )
                        if (persisted.translationEnabled) {
                            GyroGroupDivider(insetStart = GyroDimens.ContentInset)
                            GyroSegmentedControl(
                                options = backendOptions,
                                selectedIndex = if (persisted.translationBackendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL) 0 else 1,
                                onSelect = { index ->
                                    val kind = if (index == 0) {
                                        AiSubtitleBackendKind.ON_DEVICE_LOCAL
                                    } else {
                                        AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
                                    }
                                    if (kind != persisted.translationBackendKind) {
                                        onSave(persisted.copy(translationBackendKind = kind), false)
                                    }
                                },
                                modifier = Modifier.padding(
                                    horizontal = GyroDimens.ContentInset,
                                    vertical = 12.dp,
                                ),
                            )
                            GyroGroupDivider(insetStart = GyroDimens.ContentInset)
                            GyroNavigationRow(
                                title = stringResource(R.string.ai_subtitle_target_lang_row),
                                value = formatLanguageLabel(persisted.targetLanguage, isSource = false),
                                onClick = { activeSheet = ActiveAiSubtitleSheet.TARGET_LANG },
                            )
                            GyroGroupDivider(insetStart = GyroDimens.ContentInset)
                            if (persisted.translationBackendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL) {
                                GyroNavigationRow(
                                    title = stringResource(R.string.ai_subtitle_translation_local_model_row),
                                    value = if (translationInstalled) installedLabel else notInstalledLabel,
                                    valueHighlighted = translationInstalled,
                                    onClick = { activeSheet = ActiveAiSubtitleSheet.TRANSLATION_MODELS },
                                )
                            } else {
                                val hasOverride = persisted.translationBaseUrl.isNotBlank() || persisted.translationApiKey.isNotBlank()
                                val summary = if (hasOverride) {
                                    listOfNotNull(
                                        hostOf(persisted.effectiveTranslationBaseUrl),
                                        persisted.translationModel.ifBlank { null },
                                    ).joinToString(" · ")
                                } else {
                                    reuseAsrLabel
                                }
                                GyroNavigationRow(
                                    title = stringResource(R.string.ai_subtitle_translation_cloud_api_row),
                                    value = summary,
                                    valueHighlighted = hasOverride,
                                    onClick = { activeSheet = ActiveAiSubtitleSheet.CLOUD_TRANSLATION },
                                )
                            }
                        }
                    }
                }
            }

            // 4. 高级 / 语音检测卡片（沉底）
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    GyroSectionHeader(title = stringResource(R.string.ai_subtitle_advanced_section))
                    GyroSettingsGroup {
                        GyroSwitchRow(
                            title = stringResource(R.string.ai_subtitle_silero_vad_title),
                            subtitle = stringResource(
                                if (sileroVadInstalled) {
                                    R.string.ai_subtitle_silero_vad_installed
                                } else {
                                    R.string.ai_subtitle_silero_vad_missing
                                },
                            ),
                            checked = persisted.useSileroVad,
                            onCheckedChange = { enabled ->
                                onSave(persisted.copy(useSileroVad = enabled), false)
                            },
                        )
                        if (!sileroVadInstalled) {
                            GyroGroupDivider(insetStart = GyroDimens.ContentInset)
                            GyroActionRow(
                                title = stringResource(
                                    if (isDownloadingVad) {
                                        R.string.ai_subtitle_silero_vad_downloading
                                    } else {
                                        R.string.ai_subtitle_silero_vad_download
                                    },
                                ),
                                icon = GyroIcons.ArrowDownward,
                                enabled = !isDownloadingVad,
                                onClick = {
                                    isDownloadingVad = true
                                    onDownloadSileroVad()
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    when (activeSheet) {
        ActiveAiSubtitleSheet.ASR_MODELS -> AsrModelManagerSheet(
            selectedModelId = persisted.localModelId,
            modelStates = modelStates,
            onSelectModel = { modelId -> onSave(persisted.copy(localModelId = modelId), false) },
            onDownloadModel = onDownloadModel,
            onCancelDownload = onCancelDownload,
            onImportModel = onImportModel,
            onDeleteModel = onDeleteModel,
            onDismiss = { activeSheet = null },
        )
        ActiveAiSubtitleSheet.CLOUD_ASR -> CloudAsrConfigSheet(
            current = persisted,
            onTestConnection = onTestConnection,
            onSave = { updated -> onSave(updated, true) },
            onDismiss = { activeSheet = null },
        )
        ActiveAiSubtitleSheet.SOURCE_LANG -> AiSubtitleLanguageSheet(
            title = stringResource(R.string.ai_subtitle_source_lang_row),
            currentCode = persisted.sourceLanguage,
            includeAuto = true,
            onSelect = { code -> onSave(persisted.copy(sourceLanguage = code), false) },
            onDismiss = { activeSheet = null },
        )
        ActiveAiSubtitleSheet.TRANSLATION_MODELS -> TranslationModelManagerSheet(
            modelStates = translationModelStates,
            onDownloadModel = onDownloadTranslationModel,
            onCancelDownload = onCancelTranslationDownload,
            onImportModel = onImportTranslationModel,
            onDeleteModel = onDeleteTranslationModel,
            onDismiss = { activeSheet = null },
        )
        ActiveAiSubtitleSheet.CLOUD_TRANSLATION -> CloudTranslationConfigSheet(
            current = persisted,
            onTestConnection = onTestConnection,
            onSave = { updated -> onSave(updated, true) },
            onDismiss = { activeSheet = null },
        )
        ActiveAiSubtitleSheet.TARGET_LANG -> AiSubtitleLanguageSheet(
            title = stringResource(R.string.ai_subtitle_target_lang_row),
            currentCode = persisted.targetLanguage,
            includeAuto = false,
            onSelect = { code -> onSave(persisted.copy(targetLanguage = code), false) },
            onDismiss = { activeSheet = null },
        )
        null -> Unit
    }
}

@Composable
private fun formatLanguageLabel(code: String, isSource: Boolean): String {
    val trimmed = code.trim()
    return when {
        trimmed.isBlank() || trimmed.equals("auto", ignoreCase = true) -> {
            if (isSource) stringResource(R.string.ai_subtitle_lang_auto) else stringResource(R.string.ai_subtitle_status_not_configured)
        }
        trimmed.equals("ja", ignoreCase = true) -> stringResource(R.string.ai_subtitle_lang_ja)
        trimmed.equals("en", ignoreCase = true) -> stringResource(R.string.ai_subtitle_lang_en)
        trimmed.equals("zh-CN", ignoreCase = true) || trimmed.equals("zh", ignoreCase = true) ->
            stringResource(R.string.ai_subtitle_lang_zh_cn)
        trimmed.equals("zh-TW", ignoreCase = true) -> stringResource(R.string.ai_subtitle_lang_zh_tw)
        trimmed.equals("ko", ignoreCase = true) -> stringResource(R.string.ai_subtitle_lang_ko)
        else -> trimmed
    }
}

private fun hostOf(url: String): String? = runCatching {
    URI(url.trim()).host?.removePrefix("www.")?.takeIf { it.isNotBlank() }
}.getOrNull()
