package dev.gyro.core.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenu
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenuItem
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffoldDefaults
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.selection.GyroTopBarTextPill
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography

/**
 * 首页顶栏。
 *
 * 放大镜把用户送进统一搜索页，搜索域由当前 Tab 决定（本地 / 网络 / 播单），
 * 顶栏本身不再承载内联搜索态。
 */
@Suppress("LongParameterList", "LongMethod")
@Composable
fun HomeTopBar(
    currentTab: HomeTab,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenSearch: () -> Unit = {},
    onOpenBrowser: () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    onOpenFolderManagement: () -> Unit = {},
    onAddRemoteSource: () -> Unit = {},
    isPartialPermission: Boolean = false,
    hasOfflineDownloads: Boolean = false,
    onSelectPartialVideos: () -> Unit = {},
    onPickLocalFile: () -> Unit = {},
    collapseProgressProvider: () -> Float = { 1f },
    isSelectionMode: Boolean = false,
    selectedCount: Int = 0,
    allSelected: Boolean = false,
    onClearSelection: () -> Unit = {},
    onToggleSelectAll: () -> Unit = {},
) {
    val titleSlidePx = with(LocalDensity.current) { 8.dp.toPx() }
    var showOverflowMenu by remember { mutableStateOf(false) }
    val showSearch = currentTab != HomeTab.NETWORK // 远程内容在 RemoteBrowser 的「当前目录」里搜索
    val selectionProgress by animateFloatAsState(
        targetValue = if (isSelectionMode) 1f else 0f,
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "home_topbar_selection_progress",
    )
    val normalProgress = 1f - selectionProgress

    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
            .height(GyroFloatingPageScaffoldDefaults.TopBarHeight)
            .padding(horizontal = 12.dp),
    ) {
        if (normalProgress > 0.01f) {
            Text(
                text = when (currentTab) {
                    HomeTab.LOCAL -> stringResource(R.string.home_tab_local)
                    HomeTab.NETWORK -> stringResource(R.string.home_tab_network)
                    HomeTab.PLAYLIST -> stringResource(R.string.home_tab_playlist)
                },
                style = GyroTypography.DisplayTitle,
                color = GyroColors.TextPrimary,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 4.dp)
                    .graphicsLayer {
                        val p = collapseProgressProvider().coerceIn(0f, 1f)
                        val raw = ((p - 0.62f) / 0.38f).coerceIn(0f, 1f)
                        val eased = FastOutSlowInEasing.transform(raw)
                        alpha = eased * normalProgress
                        translationY = (1f - eased) * titleSlidePx
                    },
            )
        }

        if (selectionProgress > 0.01f) {
            val selectionTitle = if (selectedCount == 0) {
                stringResource(R.string.action_select)
            } else {
                stringResource(R.string.downloads_selected_fmt, selectedCount)
            }
            Text(
                text = selectionTitle,
                style = GyroTypography.TopBarTitle,
                color = GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.Center)
                    .graphicsLayer {
                        val p = collapseProgressProvider().coerceIn(0f, 1f)
                        val raw = ((p - 0.62f) / 0.38f).coerceIn(0f, 1f)
                        val eased = FastOutSlowInEasing.transform(raw)
                        alpha = eased * selectionProgress
                        translationY = (1f - eased) * titleSlidePx
                    },
            )
        }

        if (selectionProgress > 0.01f) {
            val scale = 0.55f + 0.45f * selectionProgress
            GyroTopBarTextPill(
                text = stringResource(R.string.action_cancel),
                onClick = onClearSelection,
                elevationProgress = selectionProgress,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    },
            )
        }

        Box(
            modifier = Modifier.align(Alignment.CenterEnd),
            contentAlignment = Alignment.CenterEnd,
        ) {
            if (normalProgress > 0.01f) {
                val scale = 0.55f + 0.45f * normalProgress
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    // 网络 Tab 无全库搜索，空位放「浏览采集」入口，与本地/播单页保持 2 图标平衡。
                    if (showSearch) {
                        GyroFloatingTopBarActionButton(
                            onClick = { if (!isSelectionMode) onOpenSearch() },
                            icon = GyroIcons.Search,
                            contentDescription = stringResource(R.string.action_search),
                            tint = GyroColors.TextPrimary.copy(alpha = normalProgress),
                            elevationProgress = normalProgress,
                            modifier = Modifier.graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            },
                        )
                    } else {
                        GyroFloatingTopBarActionButton(
                            onClick = { if (!isSelectionMode) onOpenBrowser() },
                            icon = GyroIcons.Globe,
                            contentDescription = stringResource(R.string.browser_title),
                            tint = GyroColors.TextPrimary.copy(alpha = normalProgress),
                            elevationProgress = normalProgress,
                            modifier = Modifier.graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            },
                        )
                    }
                    Box {
                        GyroFloatingTopBarActionButton(
                            onClick = { if (!isSelectionMode) showOverflowMenu = true },
                            icon = GyroIcons.MoreVert,
                            contentDescription = stringResource(R.string.cd_more_options),
                            tint = GyroColors.TextPrimary.copy(alpha = normalProgress),
                            elevationProgress = normalProgress,
                            modifier = Modifier.graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                            },
                        )
                        GyroFloatingMenu(
                            expanded = showOverflowMenu && !isSelectionMode,
                            onDismissRequest = { showOverflowMenu = false },
                        ) {
                            GyroFloatingMenuItem(
                                label = stringResource(R.string.home_history_title),
                                onClick = {
                                    showOverflowMenu = false
                                    onOpenHistory()
                                },
                            )
                            if (currentTab != HomeTab.LOCAL || !hasOfflineDownloads) {
                                GyroFloatingMenuItem(
                                    label = stringResource(R.string.downloads_title),
                                    onClick = {
                                        showOverflowMenu = false
                                        onOpenDownloads()
                                    },
                                )
                            }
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
            if (selectionProgress > 0.01f) {
                val scale = 0.55f + 0.45f * selectionProgress
                GyroTopBarTextPill(
                    text = stringResource(
                        if (allSelected) R.string.downloads_select_none else R.string.downloads_select_all,
                    ),
                    onClick = onToggleSelectAll,
                    accent = true,
                    elevationProgress = selectionProgress,
                    modifier = Modifier.graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    },
                )
            }
        }
    }
}
