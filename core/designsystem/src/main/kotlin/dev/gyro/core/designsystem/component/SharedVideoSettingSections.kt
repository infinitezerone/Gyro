package dev.gyro.core.designsystem.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.gyro.core.designsystem.R
import dev.gyro.core.model.DebandStrength
import dev.gyro.core.model.HwdecMode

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

/**
 * 全局设置与播放页共用的解码模式分段选择器。
 */
@Composable
fun HwdecSelectorControl(
    selectedMode: HwdecMode,
    onSelectMode: (HwdecMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val labels = listOf(
        stringResource(R.string.settings_hwdec_mediacodec),
        stringResource(R.string.settings_hwdec_copy),
        stringResource(R.string.settings_hwdec_sw),
    )
    val selectedIndex = HwdecOptions.indexOf(selectedMode).coerceAtLeast(0)
    GyroSegmentedControl(
        options = labels,
        selectedIndex = selectedIndex,
        onSelect = { index -> onSelectMode(HwdecOptions[index]) },
        modifier = modifier,
    )
}

/**
 * 全局设置与播放页共用的去色带强度分段选择器。
 */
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
