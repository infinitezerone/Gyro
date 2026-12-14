package dev.gyro.feature.settings.subtitle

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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
import dev.gyro.core.model.AiSubtitleSettings
import dev.gyro.feature.settings.SettingsViewModel
import kotlinx.coroutines.launch

@Composable
fun AiSubtitleSettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val snackbarHostState = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    val savedNotice = stringResource(R.string.ai_subtitle_saved_notice)

    AiSubtitleSettingsContent(
        persisted = settings.aiSubtitle,
        onBack = onBack,
        onSave = { updated ->
            viewModel.updateAiSubtitleSettings { updated }
            scope.launch { snackbarHostState.showSnackbar(savedNotice) }
        },
        onTestConnection = viewModel::testAiSubtitleConnection,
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

            item {
                TranslationSection(
                    draft = draft,
                    onDraftChange = { draft = it },
                )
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
                        val successFmt = stringResource(R.string.ai_subtitle_test_success_fmt)
                        val failedFmt = stringResource(R.string.ai_subtitle_test_failed_fmt)
                        OutlinedButton(
                            onClick = {
                                if (isTesting) return@OutlinedButton
                                isTesting = true
                                testStatus = testingLabel
                                scope.launch {
                                    val result = onTestConnection(draft.asrBaseUrl, draft.asrApiKey)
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
                    asrModel = "FunAudioLLM/SenseVoiceSmall",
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
                Text(
                    text = stringResource(R.string.ai_subtitle_translation_override_hint),
                    style = GyroTypography.Caption,
                    color = GyroColors.TextSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                GyroTextField(
                    value = draft.targetLanguage,
                    onValueChange = { onDraftChange(draft.copy(targetLanguage = it)) },
                    label = stringResource(R.string.ai_subtitle_target_lang_label),
                    modifier = Modifier.fillMaxWidth(),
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
            }
        }
    }
}
