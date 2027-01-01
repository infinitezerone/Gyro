package dev.gyro.core.ui.component.settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.DebandStrength
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.designsystem.component.control.GyroSegmentedControl

private val HwdecOptions = listOf(
    HwdecMode.HARDWARE_DIRECT,
    HwdecMode.HARDWARE_COPY,
    HwdecMode.SOFTWARE,
)

private val DebandOptions = listOf(
    DebandStrength.OFF,
    DebandStrength.LOW,
    DebandStrength.MEDIUM,
    DebandStrength.HIGH,
)

@Composable
fun hwdecShortLabel(mode: HwdecMode): String = when (mode) {
    HwdecMode.HARDWARE_DIRECT -> stringResource(R.string.hwdec_badge_hw)
    HwdecMode.HARDWARE_COPY -> stringResource(R.string.hwdec_badge_hw_plus)
    HwdecMode.SOFTWARE -> stringResource(R.string.hwdec_badge_sw)
}

/** Decoding mode segmented control shared by global settings and the player page (uniformly HW / HW+ / SW), with an optional one-line description of the selected mode. */
@Composable
fun HwdecSelectorControl(
    selectedMode: HwdecMode,
    onSelectMode: (HwdecMode) -> Unit,
    modifier: Modifier = Modifier,
    showDescription: Boolean = true,
) {
    val labels = HwdecOptions.map { hwdecShortLabel(it) }
    val selectedIndex = HwdecOptions.indexOf(selectedMode).coerceAtLeast(0)
    val description = when (selectedMode) {
        HwdecMode.HARDWARE_DIRECT -> stringResource(R.string.settings_hwdec_mediacodec_desc)
        HwdecMode.HARDWARE_COPY -> stringResource(R.string.settings_hwdec_copy_desc)
        HwdecMode.SOFTWARE -> stringResource(R.string.settings_hwdec_sw_desc)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        GyroSegmentedControl(
            options = labels,
            selectedIndex = selectedIndex,
            onSelect = { index -> onSelectMode(HwdecOptions[index]) },
        )
        if (showDescription) {
            Text(
                text = description,
                style = GyroTypography.Subtitle,
                color = GyroColors.TextSecondary,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/** Debanding strength segmented control shared by global settings and the player page. */
@Composable
fun DebandSelectorControl(
    selectedStrength: DebandStrength,
    onSelectStrength: (DebandStrength) -> Unit,
    modifier: Modifier = Modifier,
) {
    val labels = listOf(
        stringResource(R.string.deband_level_off),
        stringResource(R.string.deband_level_low),
        stringResource(R.string.deband_level_medium),
        stringResource(R.string.deband_level_high),
    )
    val selectedIndex = DebandOptions.indexOf(selectedStrength).coerceAtLeast(0)
    GyroSegmentedControl(
        options = labels,
        selectedIndex = selectedIndex,
        onSelect = { index -> onSelectStrength(DebandOptions[index]) },
        modifier = modifier,
    )
}
