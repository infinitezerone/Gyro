package dev.gyro.feature.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroTextField
import dev.gyro.core.designsystem.component.overlay.GyroBottomSheet
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroRadioRow
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup

internal enum class BrowserUserAgentOption {
    DEFAULT,
    DESKTOP_CHROME,
    DESKTOP_SAFARI,
    IPAD,
    CUSTOM,
}

internal fun BrowserUserAgentPreset.toOption(): BrowserUserAgentOption = when (this) {
    BrowserUserAgentPreset.DEFAULT -> BrowserUserAgentOption.DEFAULT
    BrowserUserAgentPreset.DESKTOP_CHROME -> BrowserUserAgentOption.DESKTOP_CHROME
    BrowserUserAgentPreset.DESKTOP_SAFARI -> BrowserUserAgentOption.DESKTOP_SAFARI
    BrowserUserAgentPreset.IPAD -> BrowserUserAgentOption.IPAD
    BrowserUserAgentPreset.CUSTOM -> BrowserUserAgentOption.CUSTOM
}

internal fun BrowserUserAgentOption.toPreset(): BrowserUserAgentPreset = when (this) {
    BrowserUserAgentOption.DEFAULT -> BrowserUserAgentPreset.DEFAULT
    BrowserUserAgentOption.DESKTOP_CHROME -> BrowserUserAgentPreset.DESKTOP_CHROME
    BrowserUserAgentOption.DESKTOP_SAFARI -> BrowserUserAgentPreset.DESKTOP_SAFARI
    BrowserUserAgentOption.IPAD -> BrowserUserAgentPreset.IPAD
    BrowserUserAgentOption.CUSTOM -> BrowserUserAgentPreset.CUSTOM
}

@Composable
internal fun BrowserUserAgentPreset.displayLabelOrNull(): String? = when (this) {
    BrowserUserAgentPreset.DEFAULT -> null
    BrowserUserAgentPreset.DESKTOP_CHROME -> stringResource(R.string.browser_ua_desktop_chrome)
    BrowserUserAgentPreset.DESKTOP_SAFARI -> stringResource(R.string.browser_ua_desktop_safari)
    BrowserUserAgentPreset.IPAD -> stringResource(R.string.browser_ua_ipad)
    BrowserUserAgentPreset.CUSTOM -> stringResource(R.string.browser_ua_custom)
}

@Composable
internal fun BrowserUserAgentSheet(
    selectedOption: BrowserUserAgentOption,
    customUserAgent: String,
    onSelect: (option: BrowserUserAgentOption, customUa: String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GyroBottomSheet(
        title = stringResource(R.string.browser_ua_title),
        onDismissRequest = onDismiss,
        modifier = modifier,
    ) {
        BrowserUserAgentSheetContent(
            selectedOption = selectedOption,
            customUserAgent = customUserAgent,
            onSelect = onSelect,
        )
    }
}

@Composable
internal fun BrowserUserAgentSheetContent(
    selectedOption: BrowserUserAgentOption,
    customUserAgent: String,
    onSelect: (option: BrowserUserAgentOption, customUa: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingOption by remember(selectedOption) { mutableStateOf(selectedOption) }
    val customState = rememberTextFieldState(initialText = customUserAgent)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GyroSettingsGroup {
            val options = listOf(
                BrowserUserAgentOption.DEFAULT to R.string.browser_ua_default,
                BrowserUserAgentOption.DESKTOP_CHROME to R.string.browser_ua_desktop_chrome,
                BrowserUserAgentOption.DESKTOP_SAFARI to R.string.browser_ua_desktop_safari,
                BrowserUserAgentOption.IPAD to R.string.browser_ua_ipad,
                BrowserUserAgentOption.CUSTOM to R.string.browser_ua_custom,
            )
            options.forEachIndexed { index, (option, labelRes) ->
                if (index > 0) {
                    GyroGroupDivider(insetStart = 16.dp)
                }
                GyroRadioRow(
                    title = stringResource(labelRes),
                    selected = pendingOption == option,
                    onClick = {
                        pendingOption = option
                        if (option != BrowserUserAgentOption.CUSTOM) {
                            onSelect(option, "")
                        }
                    },
                )
            }
        }

        if (pendingOption == BrowserUserAgentOption.CUSTOM) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GyroTextField(
                    state = customState,
                    placeholder = stringResource(R.string.browser_ua_custom_hint),
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                    showClearButton = true,
                )
                GyroButton(
                    text = stringResource(R.string.action_save),
                    onClick = {
                        onSelect(BrowserUserAgentOption.CUSTOM, customState.text.toString().trim())
                    },
                    enabled = customState.text.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
