package dev.gyro.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAlertDialog
import dev.gyro.core.designsystem.component.GyroButton
import dev.gyro.core.designsystem.component.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.GyroOptionItem
import dev.gyro.core.designsystem.component.GyroTextField
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography

internal object LanguagePresets {
    const val AUTO = ""
    const val CHINESE = "zh,chi,zho,chs,cht,cmn"
    const val ENGLISH = "en,eng"
    const val JAPANESE = "ja,jpn"

    val orderedValues = listOf(AUTO, CHINESE, ENGLISH, JAPANESE)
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
internal fun LanguagePickerBottomSheet(
    title: String,
    currentValue: String,
    onSelectPreset: (String) -> Unit,
    onRequestCustom: () -> Unit,
    onDismiss: () -> Unit,
) {
    val trimmed = currentValue.trim()
    val isCustom = trimmed.isNotBlank() && trimmed !in LanguagePresets.orderedValues

    GyroOptionBottomSheet(
        title = title,
        options = listOf(
            GyroOptionItem(
                title = stringResource(R.string.settings_lang_auto),
                selected = trimmed.isEmpty(),
            ),
            GyroOptionItem(
                title = stringResource(R.string.settings_lang_zh),
                subtitle = LanguagePresets.CHINESE,
                selected = trimmed == LanguagePresets.CHINESE,
            ),
            GyroOptionItem(
                title = stringResource(R.string.settings_lang_en),
                subtitle = LanguagePresets.ENGLISH,
                selected = trimmed == LanguagePresets.ENGLISH,
            ),
            GyroOptionItem(
                title = stringResource(R.string.settings_lang_ja),
                subtitle = LanguagePresets.JAPANESE,
                selected = trimmed == LanguagePresets.JAPANESE,
            ),
            GyroOptionItem(
                title = stringResource(R.string.settings_lang_custom),
                subtitle = if (isCustom) trimmed else stringResource(R.string.settings_lang_custom_hint),
                selected = isCustom,
            ),
        ),
        onSelect = { idx ->
            onDismiss()
            if (idx < LanguagePresets.orderedValues.size) {
                onSelectPreset(LanguagePresets.orderedValues[idx])
            } else {
                onRequestCustom()
            }
        },
        onDismiss = onDismiss,
        dismissOnSelect = false,
    )
}

@Composable
internal fun CustomLanguageDialog(
    title: String,
    initialValue: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember(initialValue) { mutableStateOf(initialValue) }

    GyroAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = title,
                style = GyroTypography.DialogTitle,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.settings_lang_custom_hint),
                    style = GyroTypography.Subtitle,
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
            GyroButton(
                text = stringResource(R.string.action_confirm),
                onClick = {
                    val cleaned = text.split(',')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .joinToString(",")
                    onConfirm(cleaned)
                },
                height = 38.dp,
                contentPadding = PaddingValues(horizontal = 16.dp),
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel), color = GyroColors.TextSecondary)
            }
        },
    )
}
