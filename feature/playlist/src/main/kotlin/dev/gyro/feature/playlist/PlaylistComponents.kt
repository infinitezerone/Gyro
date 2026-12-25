package dev.gyro.feature.playlist

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroButton
import dev.gyro.core.designsystem.component.GyroFloatingMenuViewOption
import dev.gyro.core.designsystem.component.GyroFloatingMenuViewToggleRow
import dev.gyro.core.designsystem.component.GyroMediaDetailsDialog
import dev.gyro.core.designsystem.component.GyroNameInputDialog
import dev.gyro.core.designsystem.component.GyroSortFieldOption
import dev.gyro.core.designsystem.component.GyroSortMenu
import dev.gyro.core.designsystem.component.GyroSortPill
import dev.gyro.core.designsystem.component.MediaDetailRow
import dev.gyro.core.designsystem.component.MediaDetailSection
import dev.gyro.core.designsystem.component.MediaFolderGridCard
import dev.gyro.core.designsystem.component.MediaItemCard
import dev.gyro.core.designsystem.component.MediaItemGridCard
import dev.gyro.core.designsystem.component.formatMediaDateTime
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.UserSettings
import dev.gyro.core.ui.buildStreamDetailSections
import dev.gyro.core.ui.rememberLocalMediaStreamInfo
import java.io.File
import dev.gyro.core.model.VideoFileTypes
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.ui.FavoriteThumbnailBox
import dev.gyro.core.ui.VideoThumbnail
import dev.gyro.core.ui.favoriteItemSubtitle
import dev.gyro.core.ui.isDirectoryShortcut

enum class PlaylistViewMode {
    LIST,
    GRID;

    fun toSettingsValue(): String = when (this) {
        LIST -> UserSettings.VIEW_MODE_LIST
        GRID -> UserSettings.VIEW_MODE_GRID
    }

    companion object {
        fun fromSettingsValue(raw: String): PlaylistViewMode = when (raw) {
            UserSettings.VIEW_MODE_GRID -> GRID
            else -> LIST
        }
    }
}

@Composable
internal fun FavoriteFolderGridCard(
    node: FavoriteNode,
    childCount: Int,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    selectionMode: Boolean = false,
) {
    Box(modifier = modifier) {
        MediaFolderGridCard(
            name = node.title,
            subtitle = stringResource(R.string.playlist_item_count_fmt, childCount),
            onClick = onClick,
            onLongClick = onLongClick,
        )
        if (selectionMode) {
            SelectionCheckBadge(
                selected = selected,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp),
            )
        }
    }
}

@Composable
internal fun FavoriteItemGridCard(
    node: FavoriteNode,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier,
    accentBadge: String? = null,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val isLocalVideo = node.targetUri.startsWith("content://", ignoreCase = true) ||
        node.targetUri.startsWith("file://", ignoreCase = true)
    MediaItemGridCard(
        title = node.title,
        subtitle = favoriteItemSubtitle(node).takeIf { it.isNotBlank() },
        accentBadge = accentBadge,
        onClick = onClick,
        onLongClick = onLongClick,
        onMoreClick = if (selectionMode) null else onMoreClick,
        modifier = modifier,
    ) {
        if (isLocalVideo) {
            VideoThumbnail(
                uri = remember(node.targetUri) { node.targetUri.toUri() },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            FavoriteThumbnailBox(
                node = node,
                iconSize = 32.dp,
            )
        }
        if (selectionMode) {
            SelectionCheckBadge(
                selected = selected,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp),
            )
        }
    }
}

@Composable
internal fun SelectionCheckBadge(
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(
                if (selected) {
                    GyroColors.Primary
                } else {
                    Color.Black.copy(alpha = 0.45f)
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = GyroIcons.Check,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
internal fun CollectionFloatingEditBar(
    selectedCount: Int,
    canDownload: Boolean,
    onMove: () -> Unit,
    onDownload: (() -> Unit)?,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasSelection = selectedCount > 0
    Surface(
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .widthIn(max = 420.dp)
            .fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = GyroColors.PanelCardElevated,
        border = BorderStroke(0.5.dp, GyroColors.PanelBorder),
        shadowElevation = 8.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EditBarActionButton(
                icon = GyroIcons.FolderOpen,
                label = stringResource(R.string.favorite_move_to),
                enabled = hasSelection,
                onClick = onMove,
                modifier = Modifier.weight(1f),
            )
            if (onDownload != null) {
                EditBarActionButton(
                    icon = GyroIcons.ArrowDownward,
                    label = stringResource(R.string.download_action),
                    enabled = canDownload,
                    onClick = onDownload,
                    modifier = Modifier.weight(1f),
                )
            }
            EditBarActionButton(
                icon = GyroIcons.Edit,
                label = stringResource(R.string.favorite_rename),
                enabled = selectedCount == 1,
                onClick = onRename,
                modifier = Modifier.weight(1f),
            )
            EditBarActionButton(
                icon = GyroIcons.Delete,
                label = stringResource(R.string.favorite_remove),
                enabled = hasSelection,
                isDestructive = true,
                onClick = onDelete,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun EditBarActionButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isDestructive: Boolean = false,
) {
    val contentColor = when {
        isDestructive -> GyroColors.Error
        else -> GyroColors.TextPrimary
    }
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .alpha(if (enabled) 1f else 0.38f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = contentColor,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
        )
    }
}

/** 播单新建/重命名共用的文本输入对话框（委托给 [GyroNameInputDialog]）。 */
@Composable
internal fun NameInputDialog(
    title: String,
    hint: String,
    initialText: String = "",
    validate: ((String) -> String?)? = null,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) = GyroNameInputDialog(
    title = title,
    hint = hint,
    initialText = initialText,
    validate = validate,
    onConfirm = onConfirm,
    onDismiss = onDismiss,
)

enum class PlaylistSortField {
    CREATED_AT,
    NAME,
    ITEM_COUNT;

    fun defaultAscending(): Boolean = this == NAME
}

data class PlaylistSortOrder(
    val field: PlaylistSortField = PlaylistSortField.CREATED_AT,
    val isAscending: Boolean = false,
) {
    fun selectField(newField: PlaylistSortField): PlaylistSortOrder =
        if (newField == field) {
            toggleDirection()
        } else {
            PlaylistSortOrder(field = newField, isAscending = newField.defaultAscending())
        }

    fun toggleDirection(): PlaylistSortOrder = copy(isAscending = !isAscending)

    fun toSettingsValue(): String = "${field.name}_${if (isAscending) "ASC" else "DESC"}"

    companion object {
        fun fromSettingsValue(raw: String): PlaylistSortOrder {
            val suffixAsc = raw.endsWith("_ASC")
            val suffixDesc = raw.endsWith("_DESC")
            if (!suffixAsc && !suffixDesc) return PlaylistSortOrder()
            val fieldName = if (suffixAsc) raw.removeSuffix("_ASC") else raw.removeSuffix("_DESC")
            val parsedField = PlaylistSortField.entries.firstOrNull { it.name == fieldName }
                ?: return PlaylistSortOrder()
            return PlaylistSortOrder(field = parsedField, isAscending = suffixAsc)
        }
    }
}

internal fun sortFavoriteNodes(
    nodes: List<FavoriteNode>,
    childCounts: Map<String, Int>,
    order: PlaylistSortOrder,
): List<FavoriteNode> {
    if (nodes.size <= 1) return nodes
    val valueComparator = when (order.field) {
        PlaylistSortField.NAME -> compareBy<FavoriteNode> { it.title.lowercase() }
        PlaylistSortField.CREATED_AT -> compareBy<FavoriteNode> { it.createdAtEpochMs }
        PlaylistSortField.ITEM_COUNT -> compareBy<FavoriteNode> {
            if (it.isFolder) childCounts[it.id] ?: 0 else 0
        }
    }
    val directedComparator = if (order.isAscending) {
        valueComparator
    } else {
        valueComparator.reversed()
    }
    val combined = compareBy<FavoriteNode> { !it.isFolder }
        .then(directedComparator)
        .thenBy { it.title.lowercase() }
        .thenBy { it.id }
    return nodes.sortedWith(combined)
}

@Composable
internal fun PlaylistSortToolbar(
    itemCount: Int,
    sortOrder: PlaylistSortOrder,
    onSelectSortOrder: (PlaylistSortOrder) -> Unit,
    modifier: Modifier = Modifier,
    viewMode: PlaylistViewMode = PlaylistViewMode.LIST,
    onSelectViewMode: ((PlaylistViewMode) -> Unit)? = null,
    showItemCountOption: Boolean = true,
    horizontalPadding: Dp = 16.dp,
) {
    var showSortMenu by remember { mutableStateOf(false) }
    val viewOptions = listOf(
        GyroFloatingMenuViewOption(
            value = PlaylistViewMode.LIST,
            label = stringResource(R.string.view_mode_list),
            icon = GyroIcons.ViewList,
        ),
        GyroFloatingMenuViewOption(
            value = PlaylistViewMode.GRID,
            label = stringResource(R.string.view_mode_grid),
            icon = GyroIcons.GridView,
        ),
    )
    val resolvedOptions = buildList {
        add(GyroSortFieldOption(PlaylistSortField.CREATED_AT, stringResource(R.string.sort_field_created)))
        add(GyroSortFieldOption(PlaylistSortField.NAME, stringResource(R.string.sort_field_name)))
        if (showItemCountOption) {
            add(GyroSortFieldOption(PlaylistSortField.ITEM_COUNT, stringResource(R.string.sort_field_items_count)))
        }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = stringResource(R.string.playlist_item_count_fmt, itemCount),
            style = MaterialTheme.typography.labelLarge,
            color = GyroColors.TextSecondary,
        )
        Box {
            GyroSortPill(onClick = { showSortMenu = true })
            GyroSortMenu(
                expanded = showSortMenu,
                options = resolvedOptions,
                currentField = sortOrder.field,
                isAscending = sortOrder.isAscending,
                onSelectField = { field -> onSelectSortOrder(sortOrder.selectField(field)) },
                onToggleDirection = { onSelectSortOrder(sortOrder.toggleDirection()) },
                onDismissRequest = { showSortMenu = false },
                header = onSelectViewMode?.let { selectMode ->
                    {
                        GyroFloatingMenuViewToggleRow(
                            options = viewOptions,
                            selectedValue = viewMode,
                            onSelect = { mode ->
                                selectMode(mode)
                                showSortMenu = false
                            },
                        )
                    }
                },
            )
        }
    }
}

@Composable
internal fun FavoriteNodeDetailsDialog(
    node: FavoriteNode,
    childCount: Int,
    onDismiss: () -> Unit,
    offlineLocalPath: String? = null,
) {
    if (node.isFolder) {
        val rows = listOfNotNull(
            MediaDetailRow(stringResource(R.string.video_details_filename), node.title, copyable = true),
            MediaDetailRow(
                stringResource(R.string.media_details_item_count),
                stringResource(R.string.playlist_item_count_fmt, childCount),
            ),
            formatMediaDateTime(node.createdAtEpochMs)?.let {
                MediaDetailRow(stringResource(R.string.media_details_created_time), it)
            },
        )
        GyroMediaDetailsDialog(
            title = stringResource(R.string.media_details_title),
            rows = rows,
            onDismiss = onDismiss,
        )
        return
    }

    val isDirectory = isDirectoryShortcut(node)
    val pathOrLinkRow = when {
        RemoteUri.isRemoteUri(node.targetUri) -> {
            val remotePath = RemoteUri.path(node.targetUri)?.ifBlank { "/" } ?: "/"
            MediaDetailRow(stringResource(R.string.media_details_path), remotePath, copyable = true)
        }
        node.targetUri.startsWith("http://", ignoreCase = true) ||
            node.targetUri.startsWith("https://", ignoreCase = true) ||
            node.targetUri.startsWith("rtsp://", ignoreCase = true) ||
            node.targetUri.startsWith("rtmp://", ignoreCase = true) ||
            node.targetUri.startsWith("rtmps://", ignoreCase = true) ->
            MediaDetailRow(stringResource(R.string.media_details_link), node.targetUri, copyable = true)
        node.targetUri.startsWith("file://", ignoreCase = true) ->
            node.targetUri.toUri().path?.takeIf { it.isNotBlank() }?.let {
                MediaDetailRow(stringResource(R.string.media_details_path), it, copyable = true)
            }
        else -> null
    }
    val effectiveOfflinePath = offlineLocalPath?.takeIf { it.isNotBlank() }
    val rows = listOfNotNull(
        MediaDetailRow(stringResource(R.string.video_details_filename), node.title, copyable = true),
        pathOrLinkRow,
        MediaDetailRow(stringResource(R.string.media_details_source), favoriteItemSubtitle(node)),
        effectiveOfflinePath?.let {
            MediaDetailRow(
                stringResource(R.string.downloads_detail_status),
                stringResource(R.string.downloads_badge_offline),
            )
        },
        formatMediaDateTime(node.createdAtEpochMs)?.let {
            MediaDetailRow(stringResource(R.string.media_details_created_time), it)
        },
    )
    if (isDirectory) {
        GyroMediaDetailsDialog(
            title = stringResource(R.string.media_details_title),
            rows = rows,
            onDismiss = onDismiss,
        )
        return
    }
    val probeUri = remember(node.targetUri, effectiveOfflinePath) {
        when {
            effectiveOfflinePath != null -> Uri.fromFile(File(effectiveOfflinePath)).toString()
            node.targetUri.startsWith("content://", ignoreCase = true) ||
                node.targetUri.startsWith("file://", ignoreCase = true) -> node.targetUri
            else -> null
        }
    }
    val (streamInfo, isProbing) = rememberLocalMediaStreamInfo(probeUri)
    val streamSections = buildStreamDetailSections(streamInfo = streamInfo)
    GyroMediaDetailsDialog(
        title = stringResource(R.string.video_details_title),
        sections = buildList {
            add(MediaDetailSection(stringResource(R.string.media_details_section_file), rows))
            addAll(streamSections)
        },
        isLoadingExtra = isProbing,
        onDismiss = onDismiss,
    )
}
