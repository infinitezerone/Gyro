package dev.gyro.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.ui.component.overlay.DanmakuServiceConfigForm
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.settings.GyroSwitchRow
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.DanmakuConfig
import dev.gyro.core.model.UserSettings

@Composable
fun DanmakuSettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    DanmakuSettingsContent(
        settings = settings,
        onBack = onBack,
        onUpdateDanmakuEnabled = viewModel::setDanmakuEnabled,
        onUpdateDanmakuConfig = viewModel::setDanmakuConfig,
        modifier = modifier,
    )
}

@Composable
fun DanmakuSettingsContent(
    settings: UserSettings,
    onBack: () -> Unit,
    onUpdateDanmakuEnabled: (Boolean) -> Unit,
    onUpdateDanmakuConfig: (DanmakuConfig) -> Unit,
    modifier: Modifier = Modifier,
) {
    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.SettingsFormMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.hub_group_danmaku),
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
                        title = stringResource(R.string.danmaku_enable),
                        icon = GyroIcons.Danmaku,
                        checked = settings.danmakuEnabled,
                        onCheckedChange = onUpdateDanmakuEnabled,
                    )
                }
            }
            item {
                GyroSettingsGroup {
                    DanmakuServiceConfigForm(
                        currentConfig = settings.danmakuConfig,
                        onSave = onUpdateDanmakuConfig,
                        modifier = Modifier.padding(GyroDimens.ContentInset),
                    )
                }
            }
        }
    }
}
