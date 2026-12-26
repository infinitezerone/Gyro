package dev.gyro.feature.settings.subtitle

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.overlay.GyroBottomSheet
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroButtonStyle
import dev.gyro.core.designsystem.component.settings.GyroChip
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroRadioRow
import dev.gyro.core.designsystem.component.settings.GyroSectionHeader
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.control.GyroTextField
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.core.model.ModelCompatibility
import dev.gyro.core.model.ModelSuitability
import dev.gyro.core.model.OnDeviceAiCapability
import dev.gyro.core.model.OnDeviceAiCapabilityEvaluator
import dev.gyro.core.model.OnDeviceAsrModelCatalog
import dev.gyro.core.model.OnDeviceAsrModelId
import dev.gyro.core.model.OnDeviceAsrModelSpec
import dev.gyro.core.model.OnDeviceModelInstallState
import dev.gyro.core.model.OnDeviceTranslationModelCatalog
import dev.gyro.core.model.OnDeviceTranslationModelId
import dev.gyro.core.model.OnDeviceTranslationModelSpec
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
internal fun AsrModelManagerSheet(
    selectedModelId: OnDeviceAsrModelId,
    modelStates: Map<OnDeviceAsrModelId, OnDeviceModelInstallState>,
    deviceCapability: OnDeviceAiCapability,
    onSelectModel: (OnDeviceAsrModelId) -> Unit,
    onDownloadModel: (OnDeviceAsrModelId) -> Unit,
    onCancelDownload: (OnDeviceAsrModelId) -> Unit,
    onImportModel: (OnDeviceAsrModelId) -> Unit,
    onDeleteModel: (OnDeviceAsrModelId) -> Unit,
    onDismiss: () -> Unit,
) {
    val fastModels = remember { OnDeviceAsrModelCatalog.models.filterNot { it.isAutoregressive } }
    val autoregressiveModels = remember { OnDeviceAsrModelCatalog.models.filter { it.isAutoregressive } }

    GyroBottomSheet(
        title = stringResource(R.string.ai_subtitle_asr_local_model_row),
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (fastModels.isNotEmpty()) {
                AsrModelGroupBlock(
                    header = stringResource(R.string.ai_subtitle_model_group_recommended),
                    specs = fastModels,
                    selectedModelId = selectedModelId,
                    modelStates = modelStates,
                    deviceCapability = deviceCapability,
                    onSelectModel = onSelectModel,
                    onDownloadModel = onDownloadModel,
                    onCancelDownload = onCancelDownload,
                    onImportModel = onImportModel,
                    onDeleteModel = onDeleteModel,
                )
            }
            if (autoregressiveModels.isNotEmpty()) {
                AsrModelGroupBlock(
                    header = stringResource(R.string.ai_subtitle_model_group_heavy),
                    specs = autoregressiveModels,
                    selectedModelId = selectedModelId,
                    modelStates = modelStates,
                    deviceCapability = deviceCapability,
                    onSelectModel = onSelectModel,
                    onDownloadModel = onDownloadModel,
                    onCancelDownload = onCancelDownload,
                    onImportModel = onImportModel,
                    onDeleteModel = onDeleteModel,
                )
            }
        }
    }
}

@Composable
private fun AsrModelGroupBlock(
    header: String,
    specs: List<OnDeviceAsrModelSpec>,
    selectedModelId: OnDeviceAsrModelId,
    modelStates: Map<OnDeviceAsrModelId, OnDeviceModelInstallState>,
    deviceCapability: OnDeviceAiCapability,
    onSelectModel: (OnDeviceAsrModelId) -> Unit,
    onDownloadModel: (OnDeviceAsrModelId) -> Unit,
    onCancelDownload: (OnDeviceAsrModelId) -> Unit,
    onImportModel: (OnDeviceAsrModelId) -> Unit,
    onDeleteModel: (OnDeviceAsrModelId) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        GyroSectionHeader(title = header)
        GyroSettingsGroup {
            specs.forEachIndexed { index, spec ->
                if (index > 0) {
                    GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                }
                val compatibility = remember(deviceCapability, spec) {
                    OnDeviceAiCapabilityEvaluator.evaluateAsr(deviceCapability, spec)
                }
                AsrModelSheetRow(
                    spec = spec,
                    state = modelStates[spec.id] ?: OnDeviceModelInstallState.NotInstalled,
                    compatibility = compatibility,
                    isSelected = spec.id == selectedModelId,
                    onSelect = { onSelectModel(spec.id) },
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
private fun AsrModelSheetRow(
    spec: OnDeviceAsrModelSpec,
    state: OnDeviceModelInstallState,
    compatibility: ModelCompatibility,
    isSelected: Boolean,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onImport: () -> Unit,
    onDelete: () -> Unit,
) {
    val isInstalled = state is OnDeviceModelInstallState.Installed

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (isInstalled) Modifier.clickable(onClick = onSelect) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = spec.displayName,
                        style = GyroTypography.RowTitle,
                        color = if (isSelected) GyroColors.PrimaryLight else GyroColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    ModelSuitabilityBadge(suitability = compatibility.suitability)
                }
                Text(
                    text = spec.languagesSummary,
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                )
            }
            if (isSelected && isInstalled) {
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = GyroIcons.Check,
                    contentDescription = null,
                    tint = GyroColors.PrimaryLight,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        if (!isInstalled && compatibility.insufficientStorage) {
            Text(
                text = stringResource(R.string.ai_subtitle_storage_warning_fmt, compatibility.requiredStorageMb),
                style = GyroTypography.Subtitle,
                color = GyroColors.Error,
            )
        }

        ModelInstallStateFooter(
            approxSizeMb = spec.approxSizeMb,
            state = state,
            downloadEnabled = compatibility.suitability != ModelSuitability.UNSUPPORTED &&
                !compatibility.insufficientStorage,
            onDownload = onDownload,
            onCancel = onCancel,
            onImport = onImport,
            onDelete = onDelete,
        )
    }
}

@Composable
internal fun TranslationModelManagerSheet(
    modelStates: Map<OnDeviceTranslationModelId, OnDeviceModelInstallState>,
    deviceCapability: OnDeviceAiCapability,
    onDownloadModel: (OnDeviceTranslationModelId) -> Unit,
    onCancelDownload: (OnDeviceTranslationModelId) -> Unit,
    onImportModel: (OnDeviceTranslationModelId) -> Unit,
    onDeleteModel: (OnDeviceTranslationModelId) -> Unit,
    onDismiss: () -> Unit,
) {
    GyroBottomSheet(
        title = stringResource(R.string.ai_subtitle_translation_local_model_row),
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 480.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.ai_subtitle_translation_local_note),
                style = GyroTypography.Subtitle,
                color = GyroColors.TextSecondary,
                modifier = Modifier.padding(horizontal = GyroDimens.ContentInset + 4.dp),
            )
            GyroSettingsGroup {
                OnDeviceTranslationModelCatalog.models.forEachIndexed { index, spec ->
                    if (index > 0) {
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                    }
                    val compatibility = remember(deviceCapability, spec) {
                        OnDeviceAiCapabilityEvaluator.evaluateTranslation(deviceCapability, spec)
                    }
                    TranslationModelSheetRow(
                        spec = spec,
                        state = modelStates[spec.id] ?: OnDeviceModelInstallState.NotInstalled,
                        compatibility = compatibility,
                        onDownload = { onDownloadModel(spec.id) },
                        onCancel = { onCancelDownload(spec.id) },
                        onImport = { onImportModel(spec.id) },
                        onDelete = { onDeleteModel(spec.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TranslationModelSheetRow(
    spec: OnDeviceTranslationModelSpec,
    state: OnDeviceModelInstallState,
    compatibility: ModelCompatibility,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onImport: () -> Unit,
    onDelete: () -> Unit,
) {
    val isInstalled = state is OnDeviceModelInstallState.Installed
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = spec.displayName,
                style = GyroTypography.RowTitle,
                color = GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            ModelSuitabilityBadge(suitability = compatibility.suitability)
        }
        Text(
            text = spec.languagesSummary,
            style = GyroTypography.Subtitle,
            color = GyroColors.TextSecondary,
        )
        if (!isInstalled && compatibility.insufficientStorage) {
            Text(
                text = stringResource(R.string.ai_subtitle_storage_warning_fmt, compatibility.requiredStorageMb),
                style = GyroTypography.Subtitle,
                color = GyroColors.Error,
            )
        }
        ModelInstallStateFooter(
            approxSizeMb = spec.approxSizeMb,
            state = state,
            downloadEnabled = compatibility.suitability != ModelSuitability.UNSUPPORTED &&
                !compatibility.insufficientStorage,
            onDownload = onDownload,
            onCancel = onCancel,
            onImport = onImport,
            onDelete = onDelete,
        )
    }
}

@Composable
private fun ModelSuitabilityBadge(suitability: ModelSuitability) {
    val (labelRes, tint) = when (suitability) {
        ModelSuitability.RECOMMENDED -> R.string.ai_subtitle_badge_recommended to GyroColors.AccentGreenStrong
        ModelSuitability.COMPATIBLE -> R.string.ai_subtitle_badge_compatible to GyroColors.PrimaryLight
        ModelSuitability.HEAVY -> R.string.ai_subtitle_badge_heavy to GyroColors.AccentOrange
        ModelSuitability.UNSUPPORTED -> R.string.ai_subtitle_badge_unsupported to GyroColors.Error
    }
    Text(
        text = stringResource(labelRes),
        style = GyroTypography.Badge,
        color = tint,
        maxLines = 1,
        modifier = Modifier
            .clip(GyroShapes.Badge)
            .background(tint.copy(alpha = 0.14f))
            .padding(
                horizontal = GyroDimens.BadgePaddingHorizontal,
                vertical = GyroDimens.BadgePaddingVertical,
            ),
    )
}

@Composable
private fun ModelInstallStateFooter(
    approxSizeMb: Int,
    state: OnDeviceModelInstallState,
    downloadEnabled: Boolean = true,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onImport: () -> Unit,
    onDelete: () -> Unit,
) {
    when (state) {
        is OnDeviceModelInstallState.NotInstalled -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.ai_subtitle_model_not_installed_fmt, approxSizeMb),
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                    modifier = Modifier.weight(1f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GyroButton(
                        text = stringResource(R.string.ai_subtitle_model_import_local),
                        onClick = onImport,
                        style = GyroButtonStyle.Outlined,
                        height = 36.dp,
                        contentPadding = PaddingValues(horizontal = 14.dp),
                    )
                    GyroButton(
                        text = stringResource(R.string.ai_subtitle_model_download),
                        onClick = onDownload,
                        style = GyroButtonStyle.Tonal,
                        enabled = downloadEnabled,
                        height = 36.dp,
                        contentPadding = PaddingValues(horizontal = 14.dp),
                    )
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
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                )
                GyroButton(
                    text = stringResource(R.string.ai_subtitle_model_cancel),
                    onClick = onCancel,
                    style = GyroButtonStyle.Outlined,
                    height = 36.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp),
                )
            }
            LinearProgressIndicator(
                progress = { state.progress.coerceIn(0f, 1f) },
                color = GyroColors.Primary,
                trackColor = GyroColors.PanelTrack,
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
                } else {
                    label
                }
                Text(
                    text = progressLabel,
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                )
                GyroButton(
                    text = stringResource(R.string.ai_subtitle_model_cancel),
                    onClick = onCancel,
                    style = GyroButtonStyle.Outlined,
                    height = 36.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp),
                )
            }
            if (state.totalBytes > 0L) {
                LinearProgressIndicator(
                    progress = { (state.readBytes.toFloat() / state.totalBytes).coerceIn(0f, 1f) },
                    color = GyroColors.Primary,
                    trackColor = GyroColors.PanelTrack,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LinearProgressIndicator(
                    color = GyroColors.Primary,
                    trackColor = GyroColors.PanelTrack,
                    modifier = Modifier.fillMaxWidth(),
                )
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
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                )
                GyroButton(
                    text = stringResource(R.string.ai_subtitle_model_delete),
                    onClick = onDelete,
                    style = GyroButtonStyle.Destructive,
                    height = 36.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp),
                )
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
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                    modifier = Modifier.weight(1f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GyroButton(
                        text = stringResource(R.string.ai_subtitle_model_import_local),
                        onClick = onImport,
                        style = GyroButtonStyle.Outlined,
                        height = 36.dp,
                        contentPadding = PaddingValues(horizontal = 14.dp),
                    )
                    GyroButton(
                        text = stringResource(R.string.ai_subtitle_model_download),
                        onClick = onDownload,
                        style = GyroButtonStyle.Tonal,
                        enabled = downloadEnabled,
                        height = 36.dp,
                        contentPadding = PaddingValues(horizontal = 14.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CloudAsrConfigSheet(
    current: AiSubtitleSettings,
    onTestConnection: suspend (String, String) -> Result<Int>,
    onSave: (AiSubtitleSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    val baseUrlState = remember(current) { TextFieldState(current.asrBaseUrl) }
    val apiKeyState = remember(current) { TextFieldState(current.asrApiKey) }
    val modelState = remember(current) { TextFieldState(current.asrModel) }
    val baseUrl = baseUrlState.text.toString()
    val apiKey = apiKeyState.text.toString()
    val model = modelState.text.toString()
    var isTesting by remember { mutableStateOf(false) }
    var testStatus by remember { mutableStateOf<String?>(null) }

    val scope = rememberCoroutineScope()
    val testingLabel = stringResource(R.string.ai_subtitle_test_testing)
    val successFmt = stringResource(R.string.ai_subtitle_test_success_fmt)
    val failedFmt = stringResource(R.string.ai_subtitle_test_failed_fmt)

    GyroBottomSheet(
        title = stringResource(R.string.ai_subtitle_asr_cloud_api_row),
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = GyroDimens.ContentInset),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GyroSectionHeader(title = stringResource(R.string.ai_subtitle_presets_section))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GyroChip(
                    label = "OpenAI",
                    selected = baseUrl.contains("api.openai.com", ignoreCase = true),
                    onClick = {
                        baseUrlState.setTextAndPlaceCursorAtEnd(AiSubtitleSettings.DEFAULT_OPENAI_BASE_URL)
                        modelState.setTextAndPlaceCursorAtEnd(AiSubtitleSettings.DEFAULT_ASR_MODEL)
                        testStatus = null
                    },
                )
                GyroChip(
                    label = "Groq",
                    selected = baseUrl.contains("api.groq.com", ignoreCase = true),
                    onClick = {
                        baseUrlState.setTextAndPlaceCursorAtEnd("https://api.groq.com/openai/v1")
                        modelState.setTextAndPlaceCursorAtEnd("whisper-large-v3-turbo")
                        testStatus = null
                    },
                )
                GyroChip(
                    label = "SiliconFlow",
                    selected = baseUrl.contains("siliconflow.cn", ignoreCase = true),
                    onClick = {
                        baseUrlState.setTextAndPlaceCursorAtEnd("https://api.siliconflow.cn/v1")
                        modelState.setTextAndPlaceCursorAtEnd("TeleAI/TeleSpeechASR")
                        testStatus = null
                    },
                )
            }

            GyroTextField(
                state = baseUrlState,
                label = stringResource(R.string.ai_subtitle_base_url_label),
                modifier = Modifier.fillMaxWidth(),
            )
            GyroTextField(
                state = apiKeyState,
                label = stringResource(R.string.ai_subtitle_api_key_label),
                modifier = Modifier.fillMaxWidth(),
            )
            GyroTextField(
                state = modelState,
                label = stringResource(R.string.ai_subtitle_model_label),
                modifier = Modifier.fillMaxWidth(),
            )

            testStatus?.let { status ->
                Text(
                    text = status,
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GyroButton(
                    text = stringResource(R.string.ai_subtitle_test_connection),
                    onClick = {
                        if (isTesting) return@GyroButton
                        isTesting = true
                        testStatus = testingLabel
                        scope.launch {
                            val result = onTestConnection(baseUrl.trim(), apiKey.trim())
                            testStatus = result.fold(
                                onSuccess = { count -> String.format(successFmt, count) },
                                onFailure = { err ->
                                    String.format(failedFmt, err.message ?: err::class.simpleName)
                                },
                            )
                            isTesting = false
                        }
                    },
                    style = GyroButtonStyle.Outlined,
                    enabled = !isTesting,
                    modifier = Modifier.weight(1f),
                )

                GyroButton(
                    text = stringResource(R.string.ai_subtitle_save_changes),
                    onClick = {
                        onSave(
                            current.copy(
                                asrBaseUrl = baseUrl,
                                asrApiKey = apiKey,
                                asrModel = model,
                            ).sanitized(),
                        )
                        onDismiss()
                    },
                    style = GyroButtonStyle.Primary,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CloudTranslationConfigSheet(
    current: AiSubtitleSettings,
    onTestConnection: suspend (String, String) -> Result<Int>,
    onSave: (AiSubtitleSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    val baseUrlState = remember(current) { TextFieldState(current.translationBaseUrl) }
    val apiKeyState = remember(current) { TextFieldState(current.translationApiKey) }
    val modelState = remember(current) { TextFieldState(current.translationModel) }
    val baseUrl = baseUrlState.text.toString()
    val apiKey = apiKeyState.text.toString()
    val model = modelState.text.toString()
    var isTesting by remember { mutableStateOf(false) }
    var testStatus by remember { mutableStateOf<String?>(null) }

    val scope = rememberCoroutineScope()
    val testingLabel = stringResource(R.string.ai_subtitle_test_testing)
    val successFmt = stringResource(R.string.ai_subtitle_test_success_fmt)
    val failedFmt = stringResource(R.string.ai_subtitle_test_failed_fmt)

    GyroBottomSheet(
        title = stringResource(R.string.ai_subtitle_translation_cloud_api_row),
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = GyroDimens.ContentInset),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GyroSectionHeader(title = stringResource(R.string.ai_subtitle_presets_section))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GyroChip(
                    label = "DeepSeek",
                    selected = baseUrl.contains("deepseek.com", ignoreCase = true),
                    onClick = {
                        baseUrlState.setTextAndPlaceCursorAtEnd("https://api.deepseek.com/v1")
                        modelState.setTextAndPlaceCursorAtEnd("deepseek-chat")
                        testStatus = null
                    },
                )
                GyroChip(
                    label = "OpenAI",
                    selected = baseUrl.contains("api.openai.com", ignoreCase = true),
                    onClick = {
                        baseUrlState.setTextAndPlaceCursorAtEnd(AiSubtitleSettings.DEFAULT_OPENAI_BASE_URL)
                        modelState.setTextAndPlaceCursorAtEnd(AiSubtitleSettings.DEFAULT_TRANSLATION_MODEL)
                        testStatus = null
                    },
                )
                GyroChip(
                    label = "Groq",
                    selected = baseUrl.contains("api.groq.com", ignoreCase = true),
                    onClick = {
                        baseUrlState.setTextAndPlaceCursorAtEnd("https://api.groq.com/openai/v1")
                        modelState.setTextAndPlaceCursorAtEnd("llama-3.3-70b-versatile")
                        testStatus = null
                    },
                )
                GyroChip(
                    label = "SiliconFlow",
                    selected = baseUrl.contains("siliconflow.cn", ignoreCase = true),
                    onClick = {
                        baseUrlState.setTextAndPlaceCursorAtEnd("https://api.siliconflow.cn/v1")
                        modelState.setTextAndPlaceCursorAtEnd("Qwen/Qwen2.5-7B-Instruct")
                        testStatus = null
                    },
                )
            }

            Text(
                text = stringResource(R.string.ai_subtitle_translation_override_hint),
                style = GyroTypography.Subtitle,
                color = GyroColors.TextSecondary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            GyroTextField(
                state = modelState,
                label = stringResource(R.string.ai_subtitle_model_label),
                modifier = Modifier.fillMaxWidth(),
            )
            GyroTextField(
                state = baseUrlState,
                label = stringResource(R.string.ai_subtitle_base_url_label),
                modifier = Modifier.fillMaxWidth(),
            )
            GyroTextField(
                state = apiKeyState,
                label = stringResource(R.string.ai_subtitle_api_key_label),
                modifier = Modifier.fillMaxWidth(),
            )

            testStatus?.let { status ->
                Text(
                    text = status,
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GyroButton(
                    text = stringResource(R.string.ai_subtitle_test_connection),
                    onClick = {
                        if (isTesting) return@GyroButton
                        isTesting = true
                        testStatus = testingLabel
                        val testUrl = baseUrl.trim().ifBlank { current.asrBaseUrl }
                        val testKey = apiKey.trim().ifBlank { current.asrApiKey }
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
                    style = GyroButtonStyle.Outlined,
                    enabled = !isTesting,
                    modifier = Modifier.weight(1f),
                )

                GyroButton(
                    text = stringResource(R.string.ai_subtitle_save_changes),
                    onClick = {
                        onSave(
                            current.copy(
                                translationBaseUrl = baseUrl,
                                translationApiKey = apiKey,
                                translationModel = model,
                            ).sanitized(),
                        )
                        onDismiss()
                    },
                    style = GyroButtonStyle.Primary,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
internal fun AiSubtitleLanguageSheet(
    title: String,
    currentCode: String,
    includeAuto: Boolean,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    includeNone: Boolean = false,
) {
    val autoLabel = stringResource(R.string.ai_subtitle_lang_auto)
    val noneLabel = stringResource(R.string.ai_subtitle_lang_none)
    val noneSubtitle = stringResource(R.string.ai_subtitle_lang_none_subtitle)
    val presets = listOfNotNull(
        if (includeNone) "" to noneLabel else null,
        if (includeAuto) "auto" to autoLabel else null,
        "ja" to stringResource(R.string.ai_subtitle_lang_ja),
        "en" to stringResource(R.string.ai_subtitle_lang_en),
        "zh-CN" to stringResource(R.string.ai_subtitle_lang_zh_cn),
        "zh-TW" to stringResource(R.string.ai_subtitle_lang_zh_tw),
        "ko" to stringResource(R.string.ai_subtitle_lang_ko),
    )
    val customCodeState = remember(currentCode) { TextFieldState(currentCode) }

    GyroBottomSheet(
        title = title,
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GyroSettingsGroup {
                presets.forEachIndexed { index, (code, label) ->
                    if (index > 0) GyroGroupDivider()
                    val selected = when {
                        code.isEmpty() -> currentCode.isBlank()
                        code == "auto" -> currentCode.equals("auto", ignoreCase = true) ||
                            (!includeNone && currentCode.isBlank())
                        else -> currentCode.equals(code, ignoreCase = true)
                    }
                    val subtitle = when {
                        code.isEmpty() -> noneSubtitle
                        code == "auto" -> null
                        else -> code
                    }
                    GyroRadioRow(
                        title = label,
                        subtitle = subtitle,
                        selected = selected,
                        onClick = {
                            onSelect(code)
                            onDismiss()
                        },
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = GyroDimens.ContentInset),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GyroTextField(
                    state = customCodeState,
                    placeholder = stringResource(R.string.ai_subtitle_lang_custom_hint),
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                GyroButton(
                    text = stringResource(R.string.action_confirm),
                    onClick = {
                        val normalized = customCodeState.text.toString().trim().ifBlank { if (includeAuto) "auto" else "" }
                        onSelect(normalized)
                        onDismiss()
                    },
                    style = GyroButtonStyle.Primary,
                    height = 46.dp,
                )
            }
        }
    }
}

internal fun formatSpeed(bytesPerSecond: Long): String {
    if (bytesPerSecond <= 0L) return ""
    return if (bytesPerSecond >= 1024L * 1024L) {
        String.format(Locale.US, " · %.1f MB/s", bytesPerSecond / (1024.0 * 1024.0))
    } else {
        String.format(Locale.US, " · %d KB/s", (bytesPerSecond / 1024L).coerceAtLeast(1L))
    }
}

internal fun formatModelBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return String.format(Locale.US, "%.1f MB", mb)
}
