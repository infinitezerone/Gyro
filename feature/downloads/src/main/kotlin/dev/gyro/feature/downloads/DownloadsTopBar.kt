package dev.gyro.feature.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenuItem
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenuViewOption
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenuViewToggleRow
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.chrome.GyroSortFieldOption
import dev.gyro.core.designsystem.component.chrome.GyroSortMenu
import dev.gyro.core.designsystem.component.selection.GyroAnimatedSelectionSearchTopBar
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.DownloadTask

@Composable
internal fun DownloadsTopBar(
    title: String,
    itemCount: Int,
    state: DownloadsUiState,
    isSelectionMode: Boolean,
    isSearching: Boolean,
    selectedTasks: List<DownloadTask>,
    selectedIds: Set<String>,
    visibleTaskIds: List<String>,
    searchQueryState: TextFieldState,
    viewMode: DownloadsViewMode,
    sortField: DownloadsSortField,
    sortAscending: Boolean,
    showMoreMenu: Boolean,
    onBack: () -> Unit,
    onClearSelection: () -> Unit,
    onEnterSelection: () -> Unit,
    onToggleSelectAll: (allVisibleSelected: Boolean) -> Unit,
    onEnterSearch: () -> Unit,
    onExitSearch: () -> Unit,
    onShowMoreMenuChange: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onViewModeChange: (DownloadsViewMode) -> Unit,
    onSelectSortField: (DownloadsSortField) -> Unit,
    onToggleSortDirection: () -> Unit,
) {
    val allVisibleSelected = visibleTaskIds.isNotEmpty() && visibleTaskIds.all { it in selectedIds }

    val viewOptions = listOf(
        GyroFloatingMenuViewOption(
            value = DownloadsViewMode.LIST,
            label = stringResource(R.string.view_mode_list),
            icon = GyroIcons.ViewList,
        ),
        GyroFloatingMenuViewOption(
            value = DownloadsViewMode.GRID,
            label = stringResource(R.string.view_mode_grid),
            icon = GyroIcons.GridView,
        ),
    )
    val sortOptions = listOf(
        GyroSortFieldOption(DownloadsSortField.TIME, stringResource(R.string.downloads_sort_time)),
        GyroSortFieldOption(DownloadsSortField.NAME, stringResource(R.string.sort_field_name)),
        GyroSortFieldOption(DownloadsSortField.SIZE, stringResource(R.string.sort_field_size)),
    )

    GyroAnimatedSelectionSearchTopBar(
        isSelectionMode = isSelectionMode,
        isSearching = isSearching,
        selectedCount = selectedTasks.size,
        allSelected = allVisibleSelected,
        searchQueryState = searchQueryState,
        searchPlaceholder = stringResource(R.string.downloads_search_hint),
        onBack = onBack,
        onClearSelection = onClearSelection,
        onToggleSelectAll = { onToggleSelectAll(allVisibleSelected) },
        onExitSearch = onExitSearch,
        normalTitleContent = {
            Text(
                text = title,
                style = GyroTypography.TopBarTitle,
                color = GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (itemCount > 0) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = itemCount.toString(),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = GyroColors.Primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(GyroColors.Primary.copy(alpha = 0.15f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        },
        normalTrailingContent = { progress, scale, interactive ->
            GyroFloatingTopBarActionButton(
                onClick = { if (interactive) onOpenSettings() },
                icon = GyroIcons.Settings,
                contentDescription = stringResource(R.string.downloads_settings_title),
                tint = GyroColors.TextPrimary.copy(alpha = progress),
                elevationProgress = progress,
                modifier = Modifier.graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
            )
            if (state.tasks.isNotEmpty()) {
                GyroFloatingTopBarActionButton(
                    onClick = { if (interactive) onEnterSearch() },
                    icon = GyroIcons.Search,
                    contentDescription = stringResource(R.string.action_search),
                    tint = GyroColors.TextPrimary.copy(alpha = progress),
                    elevationProgress = progress,
                    modifier = Modifier.graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    },
                )
                Box {
                    GyroFloatingTopBarActionButton(
                        onClick = { if (interactive) onShowMoreMenuChange(true) },
                        icon = GyroIcons.MoreVert,
                        contentDescription = stringResource(R.string.cd_more_options),
                        tint = GyroColors.TextPrimary.copy(alpha = progress),
                        elevationProgress = progress,
                        modifier = Modifier.graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                        },
                    )
                    GyroSortMenu(
                        expanded = showMoreMenu,
                        options = sortOptions,
                        currentField = sortField,
                        isAscending = sortAscending,
                        onSelectField = onSelectSortField,
                        onToggleDirection = onToggleSortDirection,
                        onDismissRequest = { onShowMoreMenuChange(false) },
                        header = {
                            GyroFloatingMenuViewToggleRow(
                                options = viewOptions,
                                selectedValue = viewMode,
                                onSelect = onViewModeChange,
                            )
                            GyroFloatingMenuItem(
                                label = stringResource(R.string.action_select),
                                onClick = onEnterSelection,
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                thickness = 0.5.dp,
                                color = GyroColors.PanelDivider,
                            )
                        },
                    )
                }
            }
        },
    )
}
