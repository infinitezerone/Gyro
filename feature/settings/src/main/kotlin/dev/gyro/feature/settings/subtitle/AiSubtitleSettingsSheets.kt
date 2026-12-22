package dev.gyro.feature.settings.subtitle

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroBottomSheet
import dev.gyro.core.designsystem.component.GyroChip
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroRadioRow
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroTextField
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.AiSubtitleSettings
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = GyroDimens.ContentInset),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (fastModels.isNotEmpty()) {
                AsrModelGroupBlock(
                    header = stringResource(R.string.ai_subtitle_model_group_ctc_tdt),
                    specs = fastModels,
                    selectedModelId = selectedModelId,
                    modelStates = modelStates,
                    onSelectModel = onSelectModel,
                    onDownloadModel = onDownloadModel,
                    onCancelDownload = onCancelDownload,
                    onImportModel = onImportModel,
                    onDeleteModel = onDeleteModel,
                )
            }
            if (autoregressiveModels.isNotEmpty()) {
                AsrModelGroupBlock(
                    header = stringResource(R.string.ai_subtitle_model_group_autoregressive),
                    specs = autoregressiveModels,
                    selectedModelId = selectedModelId,
                    modelStates = modelStates,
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
                AsrModelSheetRow(
                    spec = spec,
                    state = modelStates[spec.id] ?: OnDeviceModelInstallState.NotInstalled,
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
    isSelected: Boolean,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onImport: () -> Unit,
    onDelete: () -> Unit,
) {
    val isInstalled = state is OnDeviceModelInstallState.Installed
    val rowBg = if (isSelected && isInstalled) {
        GyroColors.Primary.copy(alpha = 0.08f)
    } else {
        Color.Transparent
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .then(if (isInstalled) Modifier.clickable(onClick = onSelect) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = spec.displayName,
                    style = GyroTypography.Body,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) GyroColors.PrimaryLight else GyroColors.TextPrimary,
                )
                Text(
                    text = spec.languagesSummary,
                    style = GyroTypography.Caption,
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

        ModelInstallStateFooter(
            approxSizeMb = spec.approxSizeMb,
            state = state,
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = GyroDimens.ContentInset),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.ai_subtitle_translation_local_note),
                style = GyroTypography.Caption,
                color = GyroColors.TextSecondary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            GyroSettingsGroup {
                OnDeviceTranslationModelCatalog.models.forEachIndexed { index, spec ->
                    if (index > 0) {
                        GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                    }
                    TranslationModelSheetRow(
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
}

@Composable
private fun TranslationModelSheetRow(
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
        ModelInstallStateFooter(
            approxSizeMb = spec.approxSizeMb,
            state = state,
            onDownload = onDownload,
            onCancel = onCancel,
            onImport = onImport,
            onDelete = onDelete,
        )
    }
}

@Composable
private fun ModelInstallStateFooter(
    approxSizeMb: Int,
    state: OnDeviceModelInstallState,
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
                } else {
                    label
                }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CloudAsrConfigSheet(
    current: AiSubtitleSettings,
    onTestConnection: suspend (String, String) -> Result<Int>,
    onSave: (AiSubtitleSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    var baseUrl by remember(current) { mutableStateOf(current.asrBaseUrl) }
    var apiKey by remember(current) { mutableStateOf(current.asrApiKey) }
    var model by remember(current) { mutableStateOf(current.asrModel) }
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
                        baseUrl = AiSubtitleSettings.DEFAULT_OPENAI_BASE_URL
                        model = AiSubtitleSettings.DEFAULT_ASR_MODEL
                        testStatus = null
                    },
                )
                GyroChip(
                    label = "Groq",
                    selected = baseUrl.contains("api.groq.com", ignoreCase = true),
                    onClick = {
                        baseUrl = "https://api.groq.com/openai/v1"
                        model = "whisper-large-v3-turbo"
                        testStatus = null
                    },
                )
                GyroChip(
                    label = "SiliconFlow",
                    selected = baseUrl.contains("siliconflow.cn", ignoreCase = true),
                    onClick = {
                        baseUrl = "https://api.siliconflow.cn/v1"
                        model = "TeleAI/TeleSpeechASR"
                        testStatus = null
                    },
                )
            }

            GyroTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                label = stringResource(R.string.ai_subtitle_base_url_label),
                modifier = Modifier.fillMaxWidth(),
            )
            GyroTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = stringResource(R.string.ai_subtitle_api_key_label),
                modifier = Modifier.fillMaxWidth(),
            )
            GyroTextField(
                value = model,
                onValueChange = { model = it },
                label = stringResource(R.string.ai_subtitle_model_label),
                modifier = Modifier.fillMaxWidth(),
            )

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
                OutlinedButton(
                    onClick = {
                        if (isTesting) return@OutlinedButton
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
                    enabled = !isTesting,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = stringResource(R.string.ai_subtitle_test_connection))
                }

                Button(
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
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = stringResource(R.string.ai_subtitle_save_changes))
                }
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
    var baseUrl by remember(current) { mutableStateOf(current.translationBaseUrl) }
    var apiKey by remember(current) { mutableStateOf(current.translationApiKey) }
    var model by remember(current) { mutableStateOf(current.translationModel) }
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
                        baseUrl = "https://api.deepseek.com/v1"
                        model = "deepseek-chat"
                        testStatus = null
                    },
                )
                GyroChip(
                    label = "OpenAI",
                    selected = baseUrl.contains("api.openai.com", ignoreCase = true),
                    onClick = {
                        baseUrl = AiSubtitleSettings.DEFAULT_OPENAI_BASE_URL
                        model = AiSubtitleSettings.DEFAULT_TRANSLATION_MODEL
                        testStatus = null
                    },
                )
                GyroChip(
                    label = "Groq",
                    selected = baseUrl.contains("api.groq.com", ignoreCase = true),
                    onClick = {
                        baseUrl = "https://api.groq.com/openai/v1"
                        model = "llama-3.3-70b-versatile"
                        testStatus = null
                    },
                )
                GyroChip(
                    label = "SiliconFlow",
                    selected = baseUrl.contains("siliconflow.cn", ignoreCase = true),
                    onClick = {
                        baseUrl = "https://api.siliconflow.cn/v1"
                        model = "Qwen/Qwen2.5-7B-Instruct"
                        testStatus = null
                    },
                )
            }

            Text(
                text = stringResource(R.string.ai_subtitle_translation_override_hint),
                style = GyroTypography.Caption,
                color = GyroColors.TextSecondary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            GyroTextField(
                value = model,
                onValueChange = { model = it },
                label = stringResource(R.string.ai_subtitle_model_label),
                modifier = Modifier.fillMaxWidth(),
            )
            GyroTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                label = stringResource(R.string.ai_subtitle_base_url_label),
                modifier = Modifier.fillMaxWidth(),
            )
            GyroTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = stringResource(R.string.ai_subtitle_api_key_label),
                modifier = Modifier.fillMaxWidth(),
            )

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
                OutlinedButton(
                    onClick = {
                        if (isTesting) return@OutlinedButton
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
                    enabled = !isTesting,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = stringResource(R.string.ai_subtitle_test_connection))
                }

                Button(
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
                    modifier = Modifier.weight(1f),
                ) {
                    Text(text = stringResource(R.string.ai_subtitle_save_changes))
                }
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
) {
    val autoLabel = stringResource(R.string.ai_subtitle_lang_auto)
    val presets = listOfNotNull(
        if (includeAuto) "auto" to autoLabel else null,
        "ja" to stringResource(R.string.ai_subtitle_lang_ja),
        "en" to stringResource(R.string.ai_subtitle_lang_en),
        "zh-CN" to stringResource(R.string.ai_subtitle_lang_zh_cn),
        "zh-TW" to stringResource(R.string.ai_subtitle_lang_zh_tw),
        "ko" to stringResource(R.string.ai_subtitle_lang_ko),
    )
    var customCode by remember(currentCode) { mutableStateOf(currentCode) }

    GyroBottomSheet(
        title = title,
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = GyroDimens.ContentInset),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GyroSettingsGroup {
                presets.forEachIndexed { index, (code, label) ->
                    if (index > 0) GyroGroupDivider()
                    val selected = currentCode.equals(code, ignoreCase = true) ||
                        (code == "auto" && currentCode.isBlank())
                    GyroRadioRow(
                        title = label,
                        subtitle = if (code == "auto") null else code,
                        selected = selected,
                        onClick = {
                            onSelect(code)
                            onDismiss()
                        },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GyroTextField(
                    value = customCode,
                    onValueChange = { customCode = it },
                    label = stringResource(R.string.ai_subtitle_lang_custom_hint),
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = {
                        val normalized = customCode.trim().ifBlank { if (includeAuto) "auto" else "" }
                        onSelect(normalized)
                        onDismiss()
                    },
                ) {
                    Text(text = stringResource(R.string.action_confirm))
                }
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
