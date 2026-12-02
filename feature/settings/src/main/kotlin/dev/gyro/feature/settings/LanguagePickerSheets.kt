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
import dev.gyro.core.designsystem.component.GyroTextField
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography

@Composable
internal fun languageDisplayLabel(code: String): String =
    code.trim().ifEmpty { stringResource(R.string.settings_lang_auto_short) }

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
