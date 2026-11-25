package dev.gyro.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroChip
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroNavigationRow
import dev.gyro.core.designsystem.component.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.GyroOptionItem
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.UserSettings
import kotlin.math.abs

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
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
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
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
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
    onUpdateSubAssOverride: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeLanguageSheet by remember { mutableStateOf<LanguageTarget?>(null) }
    var customDialogTarget by remember { mutableStateOf<LanguageTarget?>(null) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = GyroColors.Background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.settings_group_audio_subtitle),
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = GyroColors.TextPrimary,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = GyroIcons.Back,
                            contentDescription = stringResource(R.string.action_back),
                            tint = GyroColors.TextPrimary,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = GyroColors.TopBarBackground,
                ),
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(vertical = 12.dp),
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
                    }
                }
            }

            // 3. 默认字幕样式
            item {
                Column {
                    GyroSectionHeader(title = stringResource(R.string.settings_sub_default_style))
                    GyroSettingsGroup {
                        DefaultSubtitlePreviewCard(
                            fontScale = settings.subtitleScale,
                            subPos = settings.subtitlePositionPercent,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
                        )

                        GyroSectionHeader(
                            title = stringResource(R.string.sub_scale_section),
                            horizontalPadding = 16.dp,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                0.8 to stringResource(R.string.sub_scale_compact),
                                1.0 to stringResource(R.string.sub_scale_standard),
                                1.2 to stringResource(R.string.sub_scale_large),
                                1.5 to stringResource(R.string.sub_scale_xlarge),
                            ).forEach { (scale, label) ->
                                GyroChip(
                                    label = label,
                                    selected = abs(settings.subtitleScale - scale) < 0.05,
                                    onClick = { onUpdateSubtitleScale(scale) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        GyroSectionHeader(
                            title = stringResource(R.string.sub_pos_title),
                            horizontalPadding = 16.dp,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                100L to stringResource(R.string.sub_pos_bottom),
                                95L to stringResource(R.string.sub_pos_raised),
                                90L to stringResource(R.string.sub_pos_middle),
                            ).forEach { (pos, label) ->
                                GyroChip(
                                    label = label,
                                    selected = settings.subtitlePositionPercent == pos,
                                    onClick = { onUpdateSubtitlePositionPercent(pos) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        GyroGroupDivider()
                        GyroSwitchRow(
                            title = stringResource(R.string.sub_ass_override_title),
                            subtitle = stringResource(R.string.sub_ass_override_desc),
                            checked = settings.subAssOverride,
                            onCheckedChange = onUpdateSubAssOverride,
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

        AlertDialog(
            onDismissRequest = { customDialogTarget = null },
            containerColor = GyroColors.SurfaceVariant,
            titleContentColor = GyroColors.TextPrimary,
            textContentColor = GyroColors.TextSecondary,
            shape = RoundedCornerShape(20.dp),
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
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        placeholder = {
                            Text("zh,chi,en,eng", color = GyroColors.TextMuted)
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GyroColors.Primary,
                            unfocusedBorderColor = GyroColors.PanelDivider,
                            focusedTextColor = GyroColors.TextPrimary,
                            unfocusedTextColor = GyroColors.TextPrimary,
                        ),
                        modifier = Modifier.fillMaxWidth(),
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
                    Text(stringResource(R.string.action_confirm), color = GyroColors.Primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { customDialogTarget = null }) {
                    Text(stringResource(R.string.action_cancel), color = GyroColors.TextSecondary)
                }
            },
        )
    }
}

@Composable
internal fun languageDisplayLabel(code: String): String = when (code.trim()) {
    "" -> stringResource(R.string.settings_lang_auto_short)
    LanguagePresets.CHINESE -> stringResource(R.string.settings_lang_zh)
    LanguagePresets.ENGLISH -> stringResource(R.string.settings_lang_en)
    LanguagePresets.JAPANESE -> stringResource(R.string.settings_lang_ja)
    else -> code.trim()
}

@Composable
private fun DefaultSubtitlePreviewCard(
    fontScale: Double,
    subPos: Long,
    modifier: Modifier = Modifier,
) {
    val bottomPaddingDp = ((100L - subPos).coerceIn(0L, 20L) * 2.5f + 8f).dp
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color.Black.copy(alpha = 0.72f),
        modifier = modifier
            .fillMaxWidth()
            .height(92.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(bottom = bottomPaddingDp),
            ) {
                Text(
                    text = stringResource(R.string.sub_preview_sample_cn),
                    color = Color.White,
                    fontSize = (12.5 * fontScale).coerceIn(10.0, 20.0).sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.sub_preview_sample_en),
                    color = Color.White.copy(alpha = 0.8f),
                    fontSize = (9.5 * fontScale).coerceIn(8.0, 16.0).sp,
                )
            }
        }
    }
}
