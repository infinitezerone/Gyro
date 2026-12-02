package dev.gyro.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroFloatingMenuViewOption
import dev.gyro.core.designsystem.component.GyroFloatingMenuViewToggleRow
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffoldDefaults
import dev.gyro.core.designsystem.component.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.GyroSortFieldOption
import dev.gyro.core.designsystem.component.GyroSortMenu
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.domain.model.VideoSortField
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.feature.home.component.FolderViewMode

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FolderDetailTopBar(
    isSearching: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    onToggleSearch: (Boolean) -> Unit,
    displayTitle: String,
    totalCount: Int,
    onBack: () -> Unit,
    sortOrder: VideoSortOrder,
    onSetSortOrder: (VideoSortOrder) -> Unit,
    viewMode: FolderViewMode,
    onSelectViewMode: (FolderViewMode) -> Unit,
    modifier: Modifier = Modifier,
    onOpenSearch: () -> Unit = { onToggleSearch(true) },
    elevationProgress: Float = 1f,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
            .height(GyroFloatingPageScaffoldDefaults.TopBarHeight)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        var showMoreMenu by remember { mutableStateOf(false) }
        val viewOptions = listOf(
            GyroFloatingMenuViewOption(
                value = FolderViewMode.GRID,
                label = stringResource(R.string.view_mode_grid),
                icon = GyroIcons.GridView,
            ),
            GyroFloatingMenuViewOption(
                value = FolderViewMode.LIST,
                label = stringResource(R.string.view_mode_list),
                icon = GyroIcons.ViewList,
            ),
        )
        val sortOptions = listOf(
            GyroSortFieldOption(VideoSortField.DATE_MODIFIED, stringResource(R.string.sort_field_modified)),
            GyroSortFieldOption(VideoSortField.NAME, stringResource(R.string.sort_field_name)),
            GyroSortFieldOption(VideoSortField.SIZE, stringResource(R.string.sort_field_size)),
            GyroSortFieldOption(VideoSortField.DURATION, stringResource(R.string.sort_field_duration)),
        )

        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GyroFloatingTopBarActionButton(
                onClick = onBack,
                icon = GyroIcons.Back,
                contentDescription = stringResource(R.string.action_back),
                elevationProgress = elevationProgress,
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = displayTitle,
                    style = GyroTypography.TopBarTitle,
                    color = GyroColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (totalCount > 0) {
                    Text(
                        text = pluralStringResource(R.plurals.home_video_count, totalCount, totalCount),
                        style = GyroTypography.Caption,
                        color = GyroColors.TextSecondary,
                        maxLines = 1,
                    )
                }
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            GyroFloatingTopBarActionButton(
                onClick = onOpenSearch,
                icon = GyroIcons.Search,
                contentDescription = stringResource(R.string.action_search),
                elevationProgress = elevationProgress,
            )
            Box {
                GyroFloatingTopBarActionButton(
                    onClick = { showMoreMenu = true },
                    icon = GyroIcons.MoreVert,
                    contentDescription = stringResource(R.string.cd_more_options),
                    elevationProgress = elevationProgress,
                )
                GyroSortMenu(
                    expanded = showMoreMenu,
                    options = sortOptions,
                    currentField = sortOrder.field,
                    isAscending = sortOrder.isAscending,
                    onSelectField = { field -> onSetSortOrder(field.defaultOrder()) },
                    onToggleDirection = { onSetSortOrder(sortOrder.toggleDirection()) },
                    onDismissRequest = { showMoreMenu = false },
                    header = {
                        GyroFloatingMenuViewToggleRow(
                            options = viewOptions,
                            selectedValue = viewMode,
                            onSelect = { mode ->
                                onSelectViewMode(mode)
                                showMoreMenu = false
                            },
                        )
                    },
                )
            }
        }
    }
}
