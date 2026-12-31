package dev.gyro.feature.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroEmptyState
import dev.gyro.core.designsystem.component.overlay.GyroBottomSheet
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroNavigationRow
import dev.gyro.core.designsystem.component.settings.GyroRadioRow
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.settings.GyroSwitchRow
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography

@Composable
internal fun BrowserSearchEngine.displayLabel(): String = when (this) {
    BrowserSearchEngine.BING -> stringResource(R.string.browser_search_engine_bing)
    BrowserSearchEngine.GOOGLE -> stringResource(R.string.browser_search_engine_google)
    BrowserSearchEngine.BAIDU -> stringResource(R.string.browser_search_engine_baidu)
    BrowserSearchEngine.DUCKDUCKGO -> stringResource(R.string.browser_search_engine_duckduckgo)
    BrowserSearchEngine.YANDEX -> stringResource(R.string.browser_search_engine_yandex)
}

@Composable
internal fun BrowserSettingsSheet(
    preferences: BrowserPreferencesState,
    currentUserAgentLabel: String?,
    onOpenSearchEngineSheet: () -> Unit,
    onBottomAddressBarChange: (Boolean) -> Unit,
    onImmersiveScrollHideChange: (Boolean) -> Unit,
    onRestoreSessionChange: (Boolean) -> Unit,
    onOpenUserAgentSheet: () -> Unit,
    onDesktopModeByDefaultChange: (Boolean) -> Unit,
    onAdBlockChange: (Boolean) -> Unit,
    onBlockThirdPartyCookiesChange: (Boolean) -> Unit,
    onOpenBlockedHostsSheet: () -> Unit,
    onClearSiteData: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onBlockMixedContentChange: (Boolean) -> Unit = {},
    onAutoDarkeningChange: (Boolean) -> Unit = {},
    onInterceptDirectMediaChange: (Boolean) -> Unit = {},
) {
    GyroBottomSheet(
        title = stringResource(R.string.browser_settings_title),
        onDismissRequest = onDismiss,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsSectionLabel(text = stringResource(R.string.browser_settings_section_general))
            GyroSettingsGroup {
                GyroNavigationRow(
                    title = stringResource(R.string.browser_settings_search_engine),
                    icon = GyroIcons.Search,
                    value = preferences.searchEngine.displayLabel(),
                    onClick = onOpenSearchEngineSheet,
                )
                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                GyroSwitchRow(
                    title = stringResource(R.string.browser_settings_bottom_bar),
                    subtitle = stringResource(R.string.browser_settings_bottom_bar_desc),
                    icon = GyroIcons.ViewList,
                    checked = preferences.bottomAddressBar,
                    onCheckedChange = onBottomAddressBarChange,
                )
                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                GyroSwitchRow(
                    title = stringResource(R.string.browser_settings_immersive),
                    subtitle = stringResource(R.string.browser_settings_immersive_desc),
                    icon = GyroIcons.FullscreenEnter,
                    checked = preferences.immersiveScrollHide,
                    onCheckedChange = onImmersiveScrollHideChange,
                )
                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                GyroSwitchRow(
                    title = stringResource(R.string.browser_settings_restore_session),
                    subtitle = stringResource(R.string.browser_settings_restore_session_desc),
                    icon = GyroIcons.History,
                    checked = preferences.restoreSession,
                    onCheckedChange = onRestoreSessionChange,
                )
            }

            SettingsSectionLabel(text = stringResource(R.string.browser_settings_section_webpage))
            GyroSettingsGroup {
                GyroNavigationRow(
                    title = stringResource(R.string.browser_ua_title),
                    icon = GyroIcons.Globe,
                    value = currentUserAgentLabel,
                    onClick = onOpenUserAgentSheet,
                )
                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                GyroSwitchRow(
                    title = stringResource(R.string.browser_settings_desktop_default),
                    subtitle = stringResource(R.string.browser_settings_desktop_default_desc),
                    icon = GyroIcons.DesktopWindows,
                    checked = preferences.desktopModeByDefault,
                    onCheckedChange = onDesktopModeByDefaultChange,
                )
                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                GyroSwitchRow(
                    title = stringResource(R.string.browser_settings_auto_darkening),
                    subtitle = stringResource(R.string.browser_settings_auto_darkening_desc),
                    icon = GyroIcons.Brightness,
                    checked = preferences.autoDarkening,
                    onCheckedChange = onAutoDarkeningChange,
                )
                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                GyroSwitchRow(
                    title = stringResource(R.string.browser_settings_intercept_direct_media),
                    subtitle = stringResource(R.string.browser_settings_intercept_direct_media_desc),
                    icon = GyroIcons.Radar,
                    checked = preferences.interceptDirectMedia,
                    onCheckedChange = onInterceptDirectMediaChange,
                )
            }

            SettingsSectionLabel(text = stringResource(R.string.browser_settings_section_privacy))
            GyroSettingsGroup {
                GyroSwitchRow(
                    title = stringResource(R.string.browser_settings_adblock),
                    subtitle = stringResource(R.string.browser_settings_adblock_desc),
                    icon = GyroIcons.VisibilityOff,
                    checked = preferences.adBlockEnabled,
                    onCheckedChange = onAdBlockChange,
                )
                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                GyroSwitchRow(
                    title = stringResource(R.string.browser_settings_block_3p_cookies),
                    subtitle = stringResource(R.string.browser_settings_block_3p_cookies_desc),
                    icon = GyroIcons.Lock,
                    checked = preferences.blockThirdPartyCookies,
                    onCheckedChange = onBlockThirdPartyCookiesChange,
                )
                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                GyroSwitchRow(
                    title = stringResource(R.string.browser_settings_block_mixed_content),
                    subtitle = stringResource(R.string.browser_settings_block_mixed_content_desc),
                    icon = GyroIcons.Lock,
                    checked = preferences.blockMixedContent,
                    onCheckedChange = onBlockMixedContentChange,
                )
                GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                if (preferences.snifferBlockedHosts.isNotEmpty()) {
                    GyroNavigationRow(
                        title = stringResource(R.string.browser_settings_blocked_hosts),
                        icon = GyroIcons.VisibilityOff,
                        value = stringResource(
                            R.string.browser_settings_blocked_hosts_count_fmt,
                            preferences.snifferBlockedHosts.size,
                        ),
                        onClick = onOpenBlockedHostsSheet,
                    )
                    GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                }
                GyroNavigationRow(
                    title = stringResource(R.string.browser_clear_site_data),
                    icon = GyroIcons.RestartAlt,
                    showChevron = false,
                    onClick = onClearSiteData,
                )
            }
        }
    }
}

@Composable
internal fun BrowserSearchEngineSheet(
    selectedEngine: BrowserSearchEngine,
    onSelect: (BrowserSearchEngine) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GyroBottomSheet(
        title = stringResource(R.string.browser_settings_search_engine),
        onDismissRequest = onDismiss,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            GyroSettingsGroup {
                BrowserSearchEngine.entries.forEachIndexed { index, engine ->
                    if (index > 0) {
                        GyroGroupDivider(insetStart = 16.dp)
                    }
                    GyroRadioRow(
                        title = engine.displayLabel(),
                        selected = selectedEngine == engine,
                        onClick = { onSelect(engine) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun BrowserBlockedHostsSheet(
    blockedHosts: Set<String>,
    onUnblockHost: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sorted = blockedHosts.sorted()
    GyroBottomSheet(
        title = stringResource(R.string.browser_settings_blocked_hosts),
        onDismissRequest = onDismiss,
        modifier = modifier,
    ) {
        if (sorted.isEmpty()) {
            GyroEmptyState(
                icon = GyroIcons.VisibilityOff,
                title = stringResource(R.string.browser_settings_blocked_hosts_empty),
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    Text(
                        text = stringResource(R.string.action_clear),
                        style = GyroTypography.Caption,
                        color = GyroColors.PrimaryLight,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = onClearAll)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
                GyroSettingsGroup {
                    sorted.forEachIndexed { index, host ->
                        if (index > 0) {
                            GyroGroupDivider(insetStart = 16.dp)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = host,
                                style = GyroTypography.RowTitle,
                                color = GyroColors.TextPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = { onUnblockHost(host) },
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    imageVector = GyroIcons.Close,
                                    contentDescription = stringResource(R.string.action_delete),
                                    tint = GyroColors.TextSecondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionLabel(text: String) {
    Text(
        text = text,
        style = GyroTypography.SectionHeader,
        color = GyroColors.TextSecondary,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
    )
}
