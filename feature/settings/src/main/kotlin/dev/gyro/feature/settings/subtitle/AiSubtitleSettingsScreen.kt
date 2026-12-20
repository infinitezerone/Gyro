package dev.gyro.feature.settings.subtitle

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroChip
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.component.GyroTextField
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.LocalSnackbarHostState
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.AiSubtitleBackendKind
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.OnDeviceAsrModelCatalog
import dev.gyro.core.model.OnDeviceAsrModelId
import dev.gyro.core.model.OnDeviceAsrModelSpec
import dev.gyro.core.model.OnDeviceModelInstallState
import dev.gyro.core.model.OnDeviceTranslationModelCatalog
import dev.gyro.core.model.OnDeviceTranslationModelId
import dev.gyro.core.model.OnDeviceTranslationModelSpec
import dev.gyro.feature.settings.SettingsViewModel
import java.util.Locale
import kotlinx.coroutines.launch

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
        onSave = { updated ->
            viewModel.updateAiSubtitleSettings { updated }
            scope.launch { snackbarHostState.showSnackbar(savedNotice) }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiSubtitleSettingsContent(
    persisted: AiSubtitleSettings,
    onBack: () -> Unit,
    onSave: (AiSubtitleSettings) -> Unit,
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
    snackbarHostState: SnackbarHostState = LocalSnackbarHostState.current,
    modifier: Modifier = Modifier,
) {
    var draft by remember { mutableStateOf(persisted) }
    LaunchedEffect(persisted) {
        draft = persisted
    }

    val scope = rememberCoroutineScope()
    var isTesting by remember { mutableStateOf(false) }
    var testStatus by remember { mutableStateOf<String?>(null) }
    val testingLabel = stringResource(R.string.ai_subtitle_test_testing)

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
            item {
                GyroSettingsGroup {
                    GyroSwitchRow(
                        title = stringResource(R.string.ai_subtitle_toggle_title),
                        subtitle = stringResource(R.string.ai_subtitle_settings_subtitle),
                        icon = GyroIcons.AutoAwesome,
                        checked = draft.enabled,
                        onCheckedChange = { enabled ->
                            draft = draft.copy(enabled = enabled)
                            onSave(draft)
                        },
                    )
                    GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                    GyroSwitchRow(
                        title = stringResource(R.string.ai_subtitle_bilingual_title),
                        checked = draft.showBilingual,
                        onCheckedChange = { show ->
                            draft = draft.copy(showBilingual = show)
                            onSave(draft)
                        },
                    )
                }
            }

            item {
                BackendSwitcherSection(
                    backendKind = draft.backendKind,
                    onSelect = { kind ->
                        draft = draft.copy(backendKind = kind)
                        testStatus = null
                    },
                )
            }

            item {
                SileroVadSection(
                    useSileroVad = draft.useSileroVad,
                    sileroVadInstalled = sileroVadInstalled,
                    onToggle = { enabled ->
                        draft = draft.copy(useSileroVad = enabled)
                        onSave(draft)
                    },
                    onDownloadSileroVad = onDownloadSileroVad,
                )
            }

            if (draft.backendKind == AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE) {
                item {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        GyroSectionHeader(title = stringResource(R.string.ai_subtitle_presets_section))
                        FlowRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PresetChipsRow(
                                current = draft,
                                onApply = { updated ->
                                    draft = updated
                                    testStatus = null
                                },
                            )
                        }
                    }
                }

                item {
                    AsrSection(
                        draft = draft,
                        onDraftChange = { draft = it },
                    )
                }
            } else {
                item {
                    LocalModelsSection(
                        selectedModelId = draft.localModelId,
                        sourceLanguage = draft.sourceLanguage,
                        modelStates = modelStates,
                        onSelectModel = { modelId ->
                            draft = draft.copy(localModelId = modelId)
                            onSave(draft)
                        },
                        onDownloadModel = onDownloadModel,
                        onCancelDownload = onCancelDownload,
                        onImportModel = onImportModel,
                        onDeleteModel = onDeleteModel,
                        onSourceLanguageChange = { draft = draft.copy(sourceLanguage = it) },
                    )
                }
            }

            item {
                TranslationSection(
                    draft = draft,
                    onDraftChange = { draft = it },
                )
            }

            if (draft.translationEnabled &&
                draft.translationBackendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL
            ) {
                item {
                    TranslationLocalModelsSection(
                        modelStates = translationModelStates,
                        onDownloadModel = onDownloadTranslationModel,
                        onCancelDownload = onCancelTranslationDownload,
                        onImportModel = onImportTranslationModel,
                        onDeleteModel = onDeleteTranslationModel,
                    )
                }
            }

            item {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    testStatus?.let { status ->
                        Text(
                            text = status,
                            style = GyroTypography.Caption,
                            color = GyroColors.TextSecondary,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (draft.backendKind == AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE ||
                            draft.translationEnabled
                        ) {
                            val successFmt = stringResource(R.string.ai_subtitle_test_success_fmt)
                            val failedFmt = stringResource(R.string.ai_subtitle_test_failed_fmt)
                            val testUrl = if (draft.backendKind == AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE) {
                                draft.asrBaseUrl
                            } else {
                                draft.effectiveTranslationBaseUrl
                            }
                            val testKey = if (draft.backendKind == AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE) {
                                draft.asrApiKey
                            } else {
                                draft.effectiveTranslationApiKey
                            }
                            OutlinedButton(
                                onClick = {
                                    if (isTesting) return@OutlinedButton
                                    isTesting = true
                                    testStatus = testingLabel
                                    scope.launch {
                                        val result = onTestConnection(testUrl, testKey)
                                        testStatus = result.fold(
                                            onSuccess = { count -> String.format(successFmt, count) },
                                            onFailure = { err ->
                                                String.format(failedFmt, err.message ?: err::class.simpleName)
                                            },
                                        )
                                        isTesting = false
                                    }
                                },
                                enabled = !isTesting,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(text = stringResource(R.string.ai_subtitle_test_connection))
                            }
                        }

                        Button(
                            onClick = { onSave(draft.sanitized()) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(text = stringResource(R.string.ai_subtitle_save_changes))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PresetChipsRow(
    current: AiSubtitleSettings,
    onApply: (AiSubtitleSettings) -> Unit,
) {
    GyroChip(
        label = "OpenAI",
        selected = current.asrBaseUrl.contains("api.openai.com", ignoreCase = true),
        onClick = {
            onApply(
                current.copy(
                    asrBaseUrl = AiSubtitleSettings.DEFAULT_OPENAI_BASE_URL,
                    asrModel = AiSubtitleSettings.DEFAULT_ASR_MODEL,
                    translationBaseUrl = "",
                    translationModel = AiSubtitleSettings.DEFAULT_TRANSLATION_MODEL,
                ),
            )
        },
    )
    GyroChip(
        label = "Groq",
        selected = current.asrBaseUrl.contains("api.groq.com", ignoreCase = true),
        onClick = {
            onApply(
                current.copy(
                    asrBaseUrl = "https://api.groq.com/openai/v1",
                    asrModel = "whisper-large-v3-turbo",
                    translationBaseUrl = "",
                    translationModel = "llama-3.3-70b-versatile",
                ),
            )
        },
    )
    GyroChip(
        label = "SiliconFlow",
        selected = current.asrBaseUrl.contains("siliconflow.cn", ignoreCase = true),
        onClick = {
            onApply(
                current.copy(
                    asrBaseUrl = "https://api.siliconflow.cn/v1",
                    asrModel = "TeleAI/TeleSpeechASR",
                    translationBaseUrl = "",
                    translationModel = "Qwen/Qwen2.5-7B-Instruct",
                ),
            )
        },
    )
    GyroChip(
        label = "DeepSeek",
        selected = current.translationBaseUrl.contains("deepseek.com", ignoreCase = true),
        onClick = {
            onApply(
                current.copy(
                    translationEnabled = true,
                    translationBaseUrl = "https://api.deepseek.com/v1",
                    translationModel = "deepseek-chat",
                ),
            )
        },
    )
}

@Composable
private fun AsrSection(
    draft: AiSubtitleSettings,
    onDraftChange: (AiSubtitleSettings) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        GyroSectionHeader(title = stringResource(R.string.ai_subtitle_asr_section))
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GyroTextField(
                value = draft.asrBaseUrl,
                onValueChange = { onDraftChange(draft.copy(asrBaseUrl = it)) },
                label = stringResource(R.string.ai_subtitle_base_url_label),
                modifier = Modifier.fillMaxWidth(),
            )
            GyroTextField(
                value = draft.asrApiKey,
                onValueChange = { onDraftChange(draft.copy(asrApiKey = it)) },
                label = stringResource(R.string.ai_subtitle_api_key_label),
                modifier = Modifier.fillMaxWidth(),
            )
            GyroTextField(
                value = draft.asrModel,
                onValueChange = { onDraftChange(draft.copy(asrModel = it)) },
                label = stringResource(R.string.ai_subtitle_model_label),
                modifier = Modifier.fillMaxWidth(),
            )
            GyroTextField(
                value = draft.sourceLanguage,
                onValueChange = { onDraftChange(draft.copy(sourceLanguage = it)) },
                label = stringResource(R.string.ai_subtitle_source_lang_label),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TranslationSection(
    draft: AiSubtitleSettings,
    onDraftChange: (AiSubtitleSettings) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        GyroSectionHeader(title = stringResource(R.string.ai_subtitle_translation_section))
        GyroSettingsGroup {
            GyroSwitchRow(
                title = stringResource(R.string.ai_subtitle_translation_enable),
                checked = draft.translationEnabled,
                onCheckedChange = { onDraftChange(draft.copy(translationEnabled = it)) },
            )
        }
        if (draft.translationEnabled) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GyroChip(
                        label = stringResource(R.string.ai_subtitle_translation_backend_cloud),
                        selected = draft.translationBackendKind ==
                            AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE,
                        onClick = {
                            onDraftChange(
                                draft.copy(
                                    translationBackendKind =
                                        AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE,
                                ),
                            )
                        },
                    )
                    GyroChip(
                        label = stringResource(R.string.ai_subtitle_translation_backend_local),
                        selected = draft.translationBackendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL,
                        onClick = {
                            onDraftChange(
                                draft.copy(translationBackendKind = AiSubtitleBackendKind.ON_DEVICE_LOCAL),
                            )
                        },
                    )
                }
                GyroTextField(
                    value = draft.targetLanguage,
                    onValueChange = { onDraftChange(draft.copy(targetLanguage = it)) },
                    label = stringResource(R.string.ai_subtitle_target_lang_label),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (draft.translationBackendKind == AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE) {
                    Text(
                        text = stringResource(R.string.ai_subtitle_translation_override_hint),
                        style = GyroTypography.Caption,
                        color = GyroColors.TextSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                    GyroTextField(
                        value = draft.translationModel,
                        onValueChange = { onDraftChange(draft.copy(translationModel = it)) },
                        label = stringResource(R.string.ai_subtitle_model_label),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    GyroTextField(
                        value = draft.translationBaseUrl,
                        onValueChange = { onDraftChange(draft.copy(translationBaseUrl = it)) },
                        label = stringResource(R.string.ai_subtitle_base_url_label),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    GyroTextField(
                        value = draft.translationApiKey,
                        onValueChange = { onDraftChange(draft.copy(translationApiKey = it)) },
                        label = stringResource(R.string.ai_subtitle_api_key_label),
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Text(
                        text = stringResource(R.string.ai_subtitle_translation_local_note),
                        style = GyroTypography.Caption,
                        color = GyroColors.TextSecondary,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TranslationLocalModelsSection(
    modelStates: Map<OnDeviceTranslationModelId, OnDeviceModelInstallState>,
    onDownloadModel: (OnDeviceTranslationModelId) -> Unit,
    onCancelDownload: (OnDeviceTranslationModelId) -> Unit,
    onImportModel: (OnDeviceTranslationModelId) -> Unit,
    onDeleteModel: (OnDeviceTranslationModelId) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GyroSectionHeader(title = stringResource(R.string.ai_subtitle_translation_local_models_section))
        GyroSettingsGroup {
            OnDeviceTranslationModelCatalog.models.forEachIndexed { index, spec ->
                if (index > 0) {
                    GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                }
                TranslationModelRow(
                    spec = spec,
                    state = modelStates[spec.id] ?: OnDeviceModelInstallState.NotInstalled,
                    onDownload = { onDownloadModel(spec.id) },
                    onCancel = { onCancelDownload(spec.id) },
                    onImport = { onImportModel(spec.id) },
                    onDelete = { onDeleteModel(spec.id) },
                )
            }
        }
    }
}

@Composable
private fun TranslationModelRow(
    spec: OnDeviceTranslationModelSpec,
    state: OnDeviceModelInstallState,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onImport: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text = spec.displayName, style = GyroTypography.Body)
        Text(
            text = spec.languagesSummary,
            style = GyroTypography.Caption,
            color = GyroColors.TextSecondary,
        )
        when (state) {
            is OnDeviceModelInstallState.NotInstalled -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.ai_subtitle_model_not_installed_fmt, spec.approxSizeMb),
                        style = GyroTypography.Caption,
                        color = GyroColors.TextSecondary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = onImport) {
                            Text(text = stringResource(R.string.ai_subtitle_model_import_local))
                        }
                        OutlinedButton(onClick = onDownload) {
                            Text(text = stringResource(R.string.ai_subtitle_model_download))
                        }
                    }
                }
            }
            is OnDeviceModelInstallState.Downloading -> {
                val pct = (state.progress * 100).toInt().coerceIn(0, 100)
                val speedSuffix = formatSpeed(state.bytesPerSecond)
                val totalLabel = if (state.totalBytes > 0L) formatModelBytes(state.totalBytes) else "…"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${formatModelBytes(state.downloadedBytes)} / $totalLabel ($pct%)$speedSuffix",
                        style = GyroTypography.Caption,
                        color = GyroColors.TextSecondary,
                    )
                    TextButton(onClick = onCancel) {
                        Text(text = stringResource(R.string.ai_subtitle_model_cancel))
                    }
                }
                LinearProgressIndicator(
                    progress = { state.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            is OnDeviceModelInstallState.Extracting -> {
                Text(
                    text = stringResource(R.string.ai_subtitle_model_extracting),
                    style = GyroTypography.Caption,
                    color = GyroColors.TextSecondary,
                )
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            is OnDeviceModelInstallState.Installed -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            R.string.ai_subtitle_model_installed_fmt,
                            formatModelBytes(state.sizeBytes),
                        ),
                        style = GyroTypography.Caption,
                        color = GyroColors.TextSecondary,
                    )
                    TextButton(onClick = onDelete) {
                        Text(text = stringResource(R.string.ai_subtitle_model_delete))
                    }
                }
            }
            is OnDeviceModelInstallState.Failed -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.ai_subtitle_model_failed_fmt, state.reason),
                        style = GyroTypography.Caption,
                        color = GyroColors.TextSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = onImport) {
                            Text(text = stringResource(R.string.ai_subtitle_model_import_local))
                        }
                        OutlinedButton(onClick = onDownload) {
                            Text(text = stringResource(R.string.ai_subtitle_model_download))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BackendSwitcherSection(
    backendKind: AiSubtitleBackendKind,
    onSelect: (AiSubtitleBackendKind) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        GyroSectionHeader(title = stringResource(R.string.ai_subtitle_backend_section))
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GyroChip(
                label = stringResource(R.string.ai_subtitle_backend_cloud),
                selected = backendKind == AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE,
                onClick = { onSelect(AiSubtitleBackendKind.CLOUD_OPENAI_COMPATIBLE) },
            )
            GyroChip(
                label = stringResource(R.string.ai_subtitle_backend_local),
                selected = backendKind == AiSubtitleBackendKind.ON_DEVICE_LOCAL,
                onClick = { onSelect(AiSubtitleBackendKind.ON_DEVICE_LOCAL) },
            )
        }
    }
}

@Composable
private fun SileroVadSection(
    useSileroVad: Boolean,
    sileroVadInstalled: Boolean,
    onToggle: (Boolean) -> Unit,
    onDownloadSileroVad: () -> Unit,
) {
    var isDownloadingVad by remember { mutableStateOf(false) }
    LaunchedEffect(sileroVadInstalled) {
        if (sileroVadInstalled) isDownloadingVad = false
    }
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
            checked = useSileroVad,
            onCheckedChange = onToggle,
        )
        if (!sileroVadInstalled) {
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                OutlinedButton(
                    onClick = {
                        isDownloadingVad = true
                        onDownloadSileroVad()
                    },
                    enabled = !isDownloadingVad,
                ) {
                    Text(
                        text = stringResource(
                            if (isDownloadingVad) {
                                R.string.ai_subtitle_silero_vad_downloading
                            } else {
                                R.string.ai_subtitle_silero_vad_download
                            },
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalModelsSection(
    selectedModelId: OnDeviceAsrModelId,
    sourceLanguage: String,
    modelStates: Map<OnDeviceAsrModelId, OnDeviceModelInstallState>,
    onSelectModel: (OnDeviceAsrModelId) -> Unit,
    onDownloadModel: (OnDeviceAsrModelId) -> Unit,
    onCancelDownload: (OnDeviceAsrModelId) -> Unit,
    onImportModel: (OnDeviceAsrModelId) -> Unit,
    onDeleteModel: (OnDeviceAsrModelId) -> Unit,
    onSourceLanguageChange: (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GyroSectionHeader(title = stringResource(R.string.ai_subtitle_local_models_section))
        GyroSettingsGroup {
            OnDeviceAsrModelCatalog.models.forEachIndexed { index, spec ->
                if (index > 0) {
                    GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                }
                val state = modelStates[spec.id] ?: OnDeviceModelInstallState.NotInstalled
                LocalModelRow(
                    spec = spec,
                    state = state,
                    isSelected = spec.id == selectedModelId,
                    onSelect = { onSelectModel(spec.id) },
                    onDownload = { onDownloadModel(spec.id) },
                    onCancel = { onCancelDownload(spec.id) },
                    onImport = { onImportModel(spec.id) },
                    onDelete = { onDeleteModel(spec.id) },
                )
            }
        }
        GyroTextField(
            value = sourceLanguage,
            onValueChange = onSourceLanguageChange,
            label = stringResource(R.string.ai_subtitle_source_lang_label),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun LocalModelRow(
    spec: OnDeviceAsrModelSpec,
    state: OnDeviceModelInstallState,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onImport: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = spec.displayName, style = GyroTypography.Body)
                Text(
                    text = spec.languagesSummary,
                    style = GyroTypography.Caption,
                    color = GyroColors.TextSecondary,
                )
            }
        }
        when (state) {
            is OnDeviceModelInstallState.NotInstalled -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.ai_subtitle_model_not_installed_fmt, spec.approxSizeMb),
                        style = GyroTypography.Caption,
                        color = GyroColors.TextSecondary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = onImport) {
                            Text(text = stringResource(R.string.ai_subtitle_model_import_local))
                        }
                        OutlinedButton(onClick = onDownload) {
                            Text(text = stringResource(R.string.ai_subtitle_model_download))
                        }
                    }
                }
            }
            is OnDeviceModelInstallState.Downloading -> {
                val pct = (state.progress * 100).toInt().coerceIn(0, 100)
                val speedSuffix = formatSpeed(state.bytesPerSecond)
                val totalLabel = if (state.totalBytes > 0L) formatModelBytes(state.totalBytes) else "…"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${formatModelBytes(state.downloadedBytes)} / $totalLabel ($pct%)$speedSuffix",
                        style = GyroTypography.Caption,
                        color = GyroColors.TextSecondary,
                    )
                    TextButton(onClick = onCancel) {
                        Text(text = stringResource(R.string.ai_subtitle_model_cancel))
                    }
                }
                LinearProgressIndicator(
                    progress = { state.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            is OnDeviceModelInstallState.Extracting -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val label = stringResource(R.string.ai_subtitle_model_extracting)
                    val progressLabel = if (state.totalBytes > 0L) {
                        val percent = (state.readBytes * 100 / state.totalBytes).coerceIn(0L, 100L)
                        "$label ($percent%)"
                    } else label
                    Text(
                        text = progressLabel,
                        style = GyroTypography.Caption,
                        color = GyroColors.TextSecondary,
                    )
                    TextButton(onClick = onCancel) {
                        Text(text = stringResource(R.string.ai_subtitle_model_cancel))
                    }
                }
                if (state.totalBytes > 0L) {
                    LinearProgressIndicator(
                        progress = { (state.readBytes.toFloat() / state.totalBytes).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            is OnDeviceModelInstallState.Installed -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            R.string.ai_subtitle_model_installed_fmt,
                            formatModelBytes(state.sizeBytes),
                        ),
                        style = GyroTypography.Caption,
                        color = GyroColors.TextSecondary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onDelete) {
                            Text(text = stringResource(R.string.ai_subtitle_model_delete))
                        }
                        if (isSelected) {
                            Button(onClick = {}, enabled = false) {
                                Text(text = stringResource(R.string.ai_subtitle_model_in_use))
                            }
                        } else {
                            OutlinedButton(onClick = onSelect) {
                                Text(text = stringResource(R.string.ai_subtitle_model_use))
                            }
                        }
                    }
                }
            }
            is OnDeviceModelInstallState.Failed -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.ai_subtitle_model_failed_fmt, state.reason),
                        style = GyroTypography.Caption,
                        color = GyroColors.TextSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = onImport) {
                            Text(text = stringResource(R.string.ai_subtitle_model_import_local))
                        }
                        OutlinedButton(onClick = onDownload) {
                            Text(text = stringResource(R.string.ai_subtitle_model_download))
                        }
                    }
                }
            }
        }
    }
}

private fun formatSpeed(bytesPerSecond: Long): String {
    if (bytesPerSecond <= 0L) return ""
    return if (bytesPerSecond >= 1024L * 1024L) {
        String.format(Locale.US, " · %.1f MB/s", bytesPerSecond / (1024.0 * 1024.0))
    } else {
        String.format(Locale.US, " · %d KB/s", (bytesPerSecond / 1024L).coerceAtLeast(1L))
    }
}

private fun formatModelBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}
