package dev.gyro.core.designsystem.component.settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons

/** Background playback switch row shared by global settings and the player sheet, keeping copy and icons from a single source. */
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

/** Subtitles-in-screenshot switch row shared by global settings and the player sheet. */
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
