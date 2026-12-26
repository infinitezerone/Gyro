package dev.gyro.core.designsystem.component.settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons

/**
 * 全局设置与播放页抽屉共用的「后台播放」开关行，保证两端文案与图标单一来源。
 */
@Composable
fun BackgroundPlaybackSwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    GyroSwitchRow(
        title = stringResource(R.string.settings_bg_audio),
        icon = GyroIcons.Headphones,
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
    )
}

/**
 * 全局设置与播放页抽屉共用的「截图包含字幕」开关行。
 */
@Composable
fun ScreenshotIncludeSubtitlesSwitchRow(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    GyroSwitchRow(
        title = stringResource(R.string.settings_screenshot_include_subtitles),
        icon = GyroIcons.Screenshot,
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
    )
}
