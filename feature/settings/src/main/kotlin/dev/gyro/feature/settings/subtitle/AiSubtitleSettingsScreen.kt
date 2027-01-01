package dev.gyro.feature.settings.subtitle

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroButtonStyle
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroNavigationRow
import dev.gyro.core.designsystem.component.settings.GyroSectionHeader
import dev.gyro.core.designsystem.component.control.GyroSegmentedControl
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.settings.GyroSwitchRow
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.component.overlay.GyroBottomSheet
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.OnDeviceAiCapability
import dev.gyro.core.model.OnDeviceAiTier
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
    VAD_MODEL,
}

private data class AiSubtitleReadiness(
    val isReady: Boolean,
    val isUnsupported: Boolean,
    val message: String,
    val fixSheet: ActiveAiSubtitleSheet? = null,
)

private val DefaultPreviewCapability = OnDeviceAiCapability(
    isArm64 = true,
    totalRamMb = 8_192L,
    availableRamMb = 4_096L,
    isLowRamDevice = false,
    availableStorageMb = 20_480L,
    mediaPerformanceClass = 0,
    hasDotProd = true,
    cpuCores = 8,
    tier = OnDeviceAiTier.STANDARD,
)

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
    val deviceCapability by viewModel.onDeviceAiCapability.collectAsStateWithLifecycle()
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
        deviceCapability = deviceCapability,
        onBack = onBack,
        onSave = { updated, showNotice ->
            viewModel.updateAiSubtitleSettings { updated.sanitized() }
            if (showNotice) {
                scope.launch { snackbarHostState.showSnackbar(savedNotice) }
            }
        },
        onTestConnection = viewModel::testAiSubtitleConnection,
        onTestTranslationConnection = viewModel::testAiSubtitleTranslationConnection,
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
    modifier: Modifier = Modifier,
    onTestTranslationConnection: suspend (String, String, String) -> Result<Int> = { baseUrl, apiKey, _ ->
        onTestConnection(baseUrl, apiKey)
    },
    modelStates: Map<OnDeviceAsrModelId, OnDeviceModelInstallState> = emptyMap(),
    translationModelStates: Map<OnDeviceTranslationModelId, OnDeviceModelInstallState> = emptyMap(),
    sileroVadInstalled: Boolean = true,
    deviceCapability: OnDeviceAiCapability = DefaultPreviewCapability,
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
) {
    var activeSheet by remember { mutableStateOf<ActiveAiSubtitleSheet?>(null) }

    val localShort = stringResource(R.string.ai_subtitle_backend_local_short)
    val hybridShort = stringResource(R.string.ai_subtitle_backend_hybrid_short)
    val cloudShort = stringResource(R.string.ai_subtitle_backend_cloud_short)
    val modeOptions = if (persisted.translationEnabled) {
        listOf(localShort, hybridShort, cloudShort)
    } else {
        listOf(localShort, cloudShort)
    }
    val selectedModeIndex = if (persisted.translationEnabled) {
        when {
            persisted.backendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL &&
                persisted.translationBackendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL -> 0
            persisted.backendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL &&
                persisted.translationBackendKind == AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE -> 1
            else -> 2
        }
    } else {
        if (persisted.backendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL) 0 else 1
    }
    val modeDescription = if (persisted.translationEnabled) {
        when (selectedModeIndex) {
            0 -> stringResource(R.string.ai_subtitle_mode_desc_local)
            1 -> stringResource(R.string.ai_subtitle_mode_desc_hybrid)
            else -> stringResource(R.string.ai_subtitle_mode_desc_cloud)
        }
    } else {
        if (selectedModeIndex == 0) {
            stringResource(R.string.ai_subtitle_mode_desc_local_asr_only)
        } else {
            stringResource(R.string.ai_subtitle_mode_desc_cloud_asr_only)
        }
    }

    val selectedAsrSpec = remember(persisted.localModelId) {
        OnDeviceAsrModelCatalog.specFor(persisted.localModelId)
    }
    val selectedAsrInstalled = modelStates[persisted.localModelId] is OnDeviceModelInstallState.Installed
    val translationSpec = remember { OnDeviceTranslationModelCatalog.models.first() }
    val translationInstalled = translationModelStates[translationSpec.id] is OnDeviceModelInstallState.Installed
    val cloudAsrConfigured = persisted.asrApiKey.isNotBlank() && persisted.asrBaseUrl.isNotBlank()
    val cloudTranslationConfigured = persisted.effectiveTranslationApiKey.isNotBlank() &&
        persisted.effectiveTranslationBaseUrl.isNotBlank()

    val readiness = computeReadiness(
        persisted = persisted,
        deviceCapability = deviceCapability,
        sileroVadInstalled = sileroVadInstalled,
        selectedAsrInstalled = selectedAsrInstalled,
        translationInstalled = translationInstalled,
        cloudAsrConfigured = cloudAsrConfigured,
        cloudTranslationConfigured = cloudTranslationConfigured,
    )

    val installedLabel = stringResource(R.string.ai_subtitle_status_installed)
    val notInstalledLabel = stringResource(R.string.ai_subtitle_status_not_installed)
    val notConfiguredLabel = stringResource(R.string.ai_subtitle_status_not_configured)
    val reuseAsrLabel = stringResource(R.string.ai_subtitle_status_reuse_asr)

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
            // 1. Master switch and readiness status card (hides later settings and missing-item hints when off)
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
                    if (persisted.enabled) {
                        GyroGroupDivider(insetStart = GyroDimens.ContentInset)
                        ReadinessStatusBanner(
                            readiness = readiness,
                            onFixClick = { sheet -> activeSheet = sheet },
                        )
                    }
                }
            }

            // 2. Language and display (decide 'what effect' first, then 'which engine runs it')
            item {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        GyroSectionHeader(title = stringResource(R.string.ai_subtitle_language_display_section))
                        GyroSettingsGroup {
                            if (persisted.backendKind == AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE) {
                                GyroNavigationRow(
                                    title = stringResource(R.string.ai_subtitle_source_lang_row),
                                    value = formatLanguageLabel(persisted.sourceLanguage, isSource = true),
                                    onClick = { activeSheet = ActiveAiSubtitleSheet.SOURCE_LANG },
                                )
                                GyroGroupDivider(insetStart = GyroDimens.ContentInset)
                            }
                            GyroNavigationRow(
                                title = stringResource(R.string.ai_subtitle_translate_to_row),
                                value = if (persisted.translationEnabled) {
                                    formatLanguageLabel(persisted.targetLanguage, isSource = false)
                                } else {
                                    stringResource(R.string.ai_subtitle_lang_none)
                                },
                                onClick = { activeSheet = ActiveAiSubtitleSheet.TARGET_LANG },
                            )
                            if (persisted.translationEnabled) {
                                GyroGroupDivider(insetStart = GyroDimens.ContentInset)
                                GyroSwitchRow(
                                    title = stringResource(R.string.ai_subtitle_bilingual_title),
                                    checked = persisted.showBilingual,
                                    onCheckedChange = { show ->
                                        onSave(persisted.copy(showBilingual = show), false)
                                    },
                                )
                            }
                        }
                    }
                }

                // 3. Engine and model (mode of operation and its model/API share one card, linked in place)
                item {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        GyroSectionHeader(title = stringResource(R.string.ai_subtitle_engine_section))
                        GyroSettingsGroup {
                            GyroSegmentedControl(
                                options = modeOptions,
                                selectedIndex = selectedModeIndex,
                                onSelect = { index ->
                                    val (asrKind, transKind) = if (persisted.translationEnabled) {
                                        when (index) {
                                            0 -> AiSubtitleBackendKind.ON_DEVICE_LOCAL to
                                                AiSubtitleBackendKind.ON_DEVICE_LOCAL
                                            1 -> AiSubtitleBackendKind.ON_DEVICE_LOCAL to
                                                AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
                                            else -> AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE to
                                                AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
                                        }
                                    } else {
                                        val kind = if (index == 0) {
                                            AiSubtitleBackendKind.ON_DEVICE_LOCAL
                                        } else {
                                            AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE
                                        }
                                        kind to kind
                                    }
                                    if (asrKind != persisted.backendKind || transKind != persisted.translationBackendKind) {
                                        onSave(
                                            persisted.copy(
                                                backendKind = asrKind,
                                                translationBackendKind = transKind,
                                            ),
                                            false,
                                        )
                                    }
                                },
                                modifier = Modifier.padding(
                                    horizontal = GyroDimens.ContentInset,
                                    vertical = 12.dp,
                                ),
                            )
                            Text(
                                text = modeDescription,
                                style = GyroTypography.Subtitle,
                                color = GyroColors.TextSecondary,
                                modifier = Modifier.padding(
                                    start = GyroDimens.ContentInset,
                                    end = GyroDimens.ContentInset,
                                    bottom = 12.dp,
                                ),
                            )
                            GyroGroupDivider(insetStart = GyroDimens.ContentInset)
                            if (persisted.backendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL) {
                                GyroNavigationRow(
                                    title = stringResource(R.string.ai_subtitle_asr_local_model_row),
                                    value = if (selectedAsrInstalled) {
                                        selectedAsrSpec.displayName.substringBefore(" (")
                                    } else {
                                        notInstalledLabel
                                    },
                                    subtitle = selectedAsrSpec.languagesSummary,
                                    onClick = { activeSheet = ActiveAiSubtitleSheet.ASR_MODELS },
                                )
                            } else {
                                val summary = if (cloudAsrConfigured) {
                                    listOfNotNull(hostOf(persisted.asrBaseUrl), persisted.asrModel.ifBlank { null })
                                        .joinToString(" · ")
                                } else {
                                    notConfiguredLabel
                                }
                                GyroNavigationRow(
                                    title = stringResource(R.string.ai_subtitle_asr_cloud_api_row),
                                    value = summary,
                                    onClick = { activeSheet = ActiveAiSubtitleSheet.CLOUD_ASR },
                                )
                            }

                            if (persisted.translationEnabled) {
                                GyroGroupDivider(insetStart = GyroDimens.ContentInset)
                                if (persisted.translationBackendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL) {
                                    GyroNavigationRow(
                                        title = stringResource(R.string.ai_subtitle_translation_local_model_row),
                                        value = if (translationInstalled) installedLabel else notInstalledLabel,
                                        onClick = { activeSheet = ActiveAiSubtitleSheet.TRANSLATION_MODELS },
                                    )
                                } else {
                                    val hasOverride = persisted.translationBaseUrl.isNotBlank() ||
                                        persisted.translationApiKey.isNotBlank()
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
                                        onClick = { activeSheet = ActiveAiSubtitleSheet.CLOUD_TRANSLATION },
                                    )
                                }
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
            deviceCapability = deviceCapability,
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
            deviceCapability = deviceCapability,
            onDownloadModel = onDownloadTranslationModel,
            onCancelDownload = onCancelTranslationDownload,
            onImportModel = onImportTranslationModel,
            onDeleteModel = onDeleteTranslationModel,
            onDismiss = { activeSheet = null },
        )
        ActiveAiSubtitleSheet.CLOUD_TRANSLATION -> CloudTranslationConfigSheet(
            current = persisted,
            onTestConnection = onTestTranslationConnection,
            onSave = { updated -> onSave(updated, true) },
            onDismiss = { activeSheet = null },
        )
        ActiveAiSubtitleSheet.VAD_MODEL -> SileroVadSheet(
            installed = sileroVadInstalled,
            onDownload = onDownloadSileroVad,
            onDismiss = { activeSheet = null },
        )
        ActiveAiSubtitleSheet.TARGET_LANG -> AiSubtitleLanguageSheet(
            title = stringResource(R.string.ai_subtitle_translate_to_row),
            currentCode = if (persisted.translationEnabled) persisted.targetLanguage else "",
            includeAuto = false,
            includeNone = true,
            onSelect = { code ->
                if (code.isBlank()) {
                    onSave(persisted.copy(translationEnabled = false), false)
                } else {
                    onSave(persisted.copy(translationEnabled = true, targetLanguage = code), false)
                }
            },
            onDismiss = { activeSheet = null },
        )
        null -> Unit
    }
}

@Composable
private fun SileroVadSheet(
    installed: Boolean,
    onDownload: () -> Unit,
    onDismiss: () -> Unit,
) {
    GyroBottomSheet(
        title = stringResource(R.string.ai_subtitle_vad_model_row),
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.ai_subtitle_vad_sheet_desc),
                style = GyroTypography.Subtitle,
                color = GyroColors.TextSecondary,
            )
            GyroSettingsGroup {
                GyroNavigationRow(
                    title = stringResource(R.string.ai_subtitle_vad_model_row),
                    value = if (installed) {
                        stringResource(R.string.ai_subtitle_status_installed)
                    } else {
                        stringResource(R.string.ai_subtitle_model_download)
                    },
                    icon = GyroIcons.Download,
                    onClick = {
                        if (!installed) onDownload()
                        onDismiss()
                    },
                )
            }
        }
    }
}

@Composable
private fun ReadinessStatusBanner(
    readiness: AiSubtitleReadiness,
    onFixClick: (ActiveAiSubtitleSheet) -> Unit,
) {
    val statusColor = when {
        readiness.isUnsupported -> GyroColors.Error
        readiness.isReady -> GyroColors.AccentGreenStrong
        else -> GyroColors.AccentOrange
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GyroDimens.ContentInset, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = readiness.message,
            style = GyroTypography.RowTitle,
            color = statusColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        val fixSheet = readiness.fixSheet
        if (!readiness.isReady && fixSheet != null) {
            GyroButton(
                text = stringResource(R.string.ai_subtitle_action_setup_now),
                onClick = { onFixClick(fixSheet) },
                style = GyroButtonStyle.Tonal,
                height = 36.dp,
                contentPadding = PaddingValues(horizontal = 14.dp),
            )
        }
    }
}

@Composable
private fun computeReadiness(
    persisted: AiSubtitleSettings,
    deviceCapability: OnDeviceAiCapability,
    sileroVadInstalled: Boolean,
    selectedAsrInstalled: Boolean,
    translationInstalled: Boolean,
    cloudAsrConfigured: Boolean,
    cloudTranslationConfigured: Boolean,
): AiSubtitleReadiness {
    val usesLocalAsr = persisted.backendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL
    val usesLocalTranslation = persisted.translationEnabled &&
        persisted.translationBackendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL

    if ((usesLocalAsr || usesLocalTranslation) && deviceCapability.tier == OnDeviceAiTier.UNSUPPORTED) {
        return AiSubtitleReadiness(
            isReady = false,
            isUnsupported = true,
            message = stringResource(R.string.ai_subtitle_device_unsupported_local),
            fixSheet = null,
        )
    }
    val missingItems = buildList {
        if (!sileroVadInstalled) {
            add(stringResource(R.string.ai_subtitle_missing_item_vad) to ActiveAiSubtitleSheet.VAD_MODEL)
        }
        if (usesLocalAsr && !selectedAsrInstalled) {
            add(stringResource(R.string.ai_subtitle_missing_item_local_asr) to ActiveAiSubtitleSheet.ASR_MODELS)
        } else if (!usesLocalAsr && !cloudAsrConfigured) {
            add(stringResource(R.string.ai_subtitle_missing_item_cloud_asr) to ActiveAiSubtitleSheet.CLOUD_ASR)
        }
        if (usesLocalTranslation && !translationInstalled) {
            add(
                stringResource(R.string.ai_subtitle_missing_item_local_translation) to
                    ActiveAiSubtitleSheet.TRANSLATION_MODELS,
            )
        } else if (persisted.translationEnabled && !usesLocalTranslation && !cloudTranslationConfigured) {
            add(
                stringResource(R.string.ai_subtitle_missing_item_cloud_translation) to
                    ActiveAiSubtitleSheet.CLOUD_TRANSLATION,
            )
        }
    }
    if (missingItems.isNotEmpty()) {
        return AiSubtitleReadiness(
            isReady = false,
            isUnsupported = false,
            message = stringResource(
                R.string.ai_subtitle_pending_setup_fmt,
                missingItems.joinToString(" · ") { it.first },
            ),
            fixSheet = missingItems.first().second,
        )
    }

    val readyMsg = when {
        usesLocalAsr && (!persisted.translationEnabled || usesLocalTranslation) ->
            stringResource(R.string.ai_subtitle_ready_local)
        !usesLocalAsr && (!persisted.translationEnabled || !usesLocalTranslation) ->
            stringResource(R.string.ai_subtitle_ready_cloud)
        else -> stringResource(R.string.ai_subtitle_ready_mixed)
    }
    return AiSubtitleReadiness(
        isReady = true,
        isUnsupported = false,
        message = readyMsg,
        fixSheet = null,
    )
}

@Composable
private fun formatLanguageLabel(code: String, isSource: Boolean): String {
    val trimmed = code.trim()
    return when {
        trimmed.isBlank() || trimmed.equals("auto", ignoreCase = true) -> {
            if (isSource) {
                stringResource(R.string.ai_subtitle_lang_auto)
            } else {
                stringResource(R.string.ai_subtitle_status_not_configured)
            }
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
