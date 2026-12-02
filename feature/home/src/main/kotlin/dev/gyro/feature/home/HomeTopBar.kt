package dev.gyro.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroFloatingMenu
import dev.gyro.core.designsystem.component.GyroFloatingMenuItem
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffoldDefaults
import dev.gyro.core.designsystem.component.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.GyroSearchBar
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeTopBar(
    currentTab: HomeTab,
    onOpenHistory: () -> Unit,
    onOpenAllVideos: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenSearch: () -> Unit = onOpenAllVideos,
    onOpenFolderManagement: () -> Unit = {},
    onAddRemoteSource: () -> Unit = {},
    isPartialPermission: Boolean = false,
    onSelectPartialVideos: () -> Unit = {},
    canSearchLocal: Boolean = true,
    canSearchNetwork: Boolean = false,
    isNetworkSearching: Boolean = false,
    networkSearchQuery: String = "",
    onNetworkSearchQueryChange: (String) -> Unit = {},
    onToggleNetworkSearch: (Boolean) -> Unit = {},
    collapseProgress: Float = 1f,
) {
    if (currentTab == HomeTab.NETWORK && isNetworkSearching) {
        Row(
            modifier = modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
                .height(GyroFloatingPageScaffoldDefaults.TopBarHeight)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GyroFloatingTopBarActionButton(
                onClick = { onToggleNetworkSearch(false) },
                icon = GyroIcons.Back,
                contentDescription = stringResource(R.string.cd_close_search),
            )
            GyroSearchBar(
                query = networkSearchQuery,
                onQueryChange = onNetworkSearchQueryChange,
                placeholder = stringResource(R.string.network_search_hint),
                modifier = Modifier.weight(1f),
            )
        }
        return
    }

    val titleAlpha = ((collapseProgress - 0.45f) / 0.55f).coerceIn(0f, 1f)
    val titleSlidePx = with(LocalDensity.current) { 6.dp.toPx() }
    var showOverflowMenu by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
            .height(GyroFloatingPageScaffoldDefaults.TopBarHeight)
            .padding(start = 16.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = when (currentTab) {
                HomeTab.LOCAL -> stringResource(R.string.home_tab_local)
                HomeTab.NETWORK -> stringResource(R.string.home_tab_network)
                HomeTab.PLAYLIST -> stringResource(R.string.home_tab_playlist)
            },
            style = GyroTypography.DisplayTitle,
            color = GyroColors.TextPrimary,
            modifier = Modifier.graphicsLayer {
                alpha = titleAlpha
                translationY = (1f - titleAlpha) * titleSlidePx
            },
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (currentTab == HomeTab.LOCAL && canSearchLocal) {
                GyroFloatingTopBarActionButton(
                    onClick = onOpenSearch,
                    icon = GyroIcons.Search,
                    contentDescription = stringResource(R.string.action_search),
                )
            } else if (currentTab == HomeTab.NETWORK && canSearchNetwork) {
                GyroFloatingTopBarActionButton(
                    onClick = { onToggleNetworkSearch(true) },
                    icon = GyroIcons.Search,
                    contentDescription = stringResource(R.string.action_search),
                )
            }
            Box {
                GyroFloatingTopBarActionButton(
                    onClick = { showOverflowMenu = true },
                    icon = GyroIcons.MoreVert,
                    contentDescription = stringResource(R.string.cd_more_options),
                )
                GyroFloatingMenu(
                    expanded = showOverflowMenu,
                    onDismissRequest = { showOverflowMenu = false },
                ) {
                    GyroFloatingMenuItem(
                        label = stringResource(R.string.home_history_title),
                        onClick = {
                            showOverflowMenu = false
                            onOpenHistory()
                        },
                    )
                    if (currentTab == HomeTab.LOCAL && isPartialPermission) {
                        GyroFloatingMenuItem(
                            label = stringResource(R.string.permission_partial_select_more),
                            onClick = {
                                showOverflowMenu = false
                                onSelectPartialVideos()
                            },
                        )
                    }
                    if (currentTab == HomeTab.LOCAL) {
                        GyroFloatingMenuItem(
                            label = stringResource(R.string.cd_manage_authorized_folders),
                            onClick = {
                                showOverflowMenu = false
                                onOpenFolderManagement()
                            },
                        )
                    }
                    if (currentTab == HomeTab.NETWORK) {
                        GyroFloatingMenuItem(
                            label = stringResource(R.string.remote_add_source),
                            onClick = {
                                showOverflowMenu = false
                                onAddRemoteSource()
                            },
                        )
                    }
                    GyroFloatingMenuItem(
                        label = stringResource(R.string.settings_title),
                        onClick = {
                            showOverflowMenu = false
                            onOpenSettings()
                        },
                    )
                }
            }
        }
    }
}
