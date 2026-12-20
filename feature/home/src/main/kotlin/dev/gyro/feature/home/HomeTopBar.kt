package dev.gyro.feature.home

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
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
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroFloatingMenu
import dev.gyro.core.designsystem.component.GyroFloatingMenuItem
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffoldDefaults
import dev.gyro.core.designsystem.component.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.navigation.SearchScope

/**
 * 首页顶栏。
 *
 * 放大镜把用户送进统一搜索页，搜索域由当前 Tab 决定（本地 / 网络 / 播单），
 * 顶栏本身不再承载内联搜索态。
 */
@Composable
fun HomeTopBar(
    currentTab: HomeTab,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSearch: (SearchScope) -> Unit,
    modifier: Modifier = Modifier,
    onOpenDownloads: () -> Unit = {},
    onOpenFolderManagement: () -> Unit = {},
    onAddRemoteSource: () -> Unit = {},
    isPartialPermission: Boolean = false,
    onSelectPartialVideos: () -> Unit = {},
    onPickLocalFile: () -> Unit = {},
    collapseProgressProvider: () -> Float = { 1f },
) {
    val titleSlidePx = with(LocalDensity.current) { 8.dp.toPx() }
    var showOverflowMenu by remember { mutableStateOf(false) }
    val searchScope = when (currentTab) {
        HomeTab.LOCAL -> SearchScope.LOCAL
        HomeTab.PLAYLIST -> SearchScope.PLAYLIST
        HomeTab.NETWORK -> null // 远程内容在 RemoteBrowser 的「当前目录」里搜索
    }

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
                val p = collapseProgressProvider().coerceIn(0f, 1f)
                val raw = ((p - 0.62f) / 0.38f).coerceIn(0f, 1f)
                val eased = FastOutSlowInEasing.transform(raw)
                alpha = eased
                translationY = (1f - eased) * titleSlidePx
            },
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // 网络 Tab 不设搜索入口：远程内容的搜索放在 RemoteBrowser 的「当前目录」里。
            if (searchScope != null) {
                GyroFloatingTopBarActionButton(
                    onClick = { onOpenSearch(searchScope) },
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
                    GyroFloatingMenuItem(
                        label = stringResource(R.string.downloads_title),
                        leadingIcon = GyroIcons.ArrowDownward,
                        onClick = {
                            showOverflowMenu = false
                            onOpenDownloads()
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
                            label = stringResource(R.string.action_open_file),
                            onClick = {
                                showOverflowMenu = false
                                onPickLocalFile()
                            },
                        )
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
