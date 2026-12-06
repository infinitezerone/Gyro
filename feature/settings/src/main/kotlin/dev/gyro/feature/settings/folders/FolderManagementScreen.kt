package dev.gyro.feature.settings.folders

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroBottomSheet
import dev.gyro.core.designsystem.component.GyroCard
import dev.gyro.core.designsystem.component.GyroConfirmDialog
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroLoadingState
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.common.permission.MediaPermissionSnapshot
import dev.gyro.core.designsystem.component.rememberMediaPermissionController
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.CustomFolderDetail

private const val COLLAPSED_FOLDER_LIMIT = 4

@Composable
fun FolderManagementScreen(
    viewModel: FolderManagementViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val openFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        uri?.let { viewModel.addFolder(it) }
    }

    val permissionController = rememberMediaPermissionController(
        state = uiState.permissionState,
        onBeginPrompt = viewModel::beginMediaPermissionRequest,
        onResolvePrompt = viewModel::resolveMediaPermissionRequest,
        onReturnedFromSettings = viewModel::onReturnedFromMediaSettings,
    )

    FolderManagementContent(
        uiState = uiState,
        onBack = onBack,
        onAddFolder = { openFolderLauncher.launch(null) },
        onRevokeFolder = { viewModel.revokeFolder(it.uriString.toUri()) },
        onRefresh = { viewModel.refreshMediaLibrary() },
        permissionSnapshot = uiState.permissionState.snapshot,
        isPermissionPermanentlyDenied = uiState.permissionState.isPermanentlyDenied,
        onManageMediaPermission = { permissionController.requestOrManage(openSettingsWhenGranted = true) },
        onUnhideFolder = viewModel::unhideFolder,
        onClearHiddenFolders = viewModel::clearHiddenFolders,
        onToggleFolderHidden = viewModel::setFolderHidden,
        modifier = modifier
    )
}

@Composable
fun FolderManagementContent(
    uiState: FolderManagementUiState,
    onBack: () -> Unit,
    onAddFolder: () -> Unit,
    onRevokeFolder: (CustomFolderDetail) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    permissionSnapshot: MediaPermissionSnapshot = MediaPermissionSnapshot(granted = true, isPartial = false),
    isPermissionPermanentlyDenied: Boolean = false,
    onManageMediaPermission: () -> Unit = {},
    onUnhideFolder: (String) -> Unit = {},
    onClearHiddenFolders: () -> Unit = {},
    onToggleFolderHidden: (String, Boolean) -> Unit = { _, _ -> },
) {
    var pendingRevokeFolder by remember { mutableStateOf<CustomFolderDetail?>(null) }
    var showHidePickerSheet by remember { mutableStateOf(false) }
    var expandAddedFolders by remember { mutableStateOf(false) }
    var expandExcludedFolders by remember { mutableStateOf(false) }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.SettingsFormMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.folders_title),
                onBack = onBack,
                actions = {
                    GyroFloatingTopBarActionButton(
                        onClick = onRefresh,
                        icon = GyroIcons.Refresh,
                        contentDescription = stringResource(R.string.action_refresh),
                    )
                },
            )
        },
    ) { contentPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            if (uiState.isLoading) {
                GyroLoadingState(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(contentPadding),
                )
            } else {
                val layoutDirection = LocalLayoutDirection.current
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = contentPadding.calculateStartPadding(layoutDirection) + 16.dp,
                        end = contentPadding.calculateEndPadding(layoutDirection) + 16.dp,
                        top = contentPadding.calculateTopPadding(),
                        bottom = contentPadding.calculateBottomPadding() + 24.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item(key = "mediastore_section_header") {
                        Text(
                            text = stringResource(R.string.local_source_mediastore_title),
                            style = GyroTypography.SectionHeader,
                            color = GyroColors.TextSecondary,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                    item(key = "mediastore_source_card") {
                        MediaStoreSourceCard(
                            permissionSnapshot = permissionSnapshot,
                            isPermanentlyDenied = isPermissionPermanentlyDenied,
                            onClick = onManageMediaPermission,
                        )
                    }
                    item(key = "saf_section_header") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 4.dp, end = 4.dp, top = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = stringResource(R.string.folders_added_section_title),
                                    style = GyroTypography.SectionHeader,
                                    color = GyroColors.TextSecondary,
                                )
                                if (uiState.isAddingFolder) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 1.8.dp,
                                            color = GyroColors.PrimaryLight,
                                        )
                                        Text(
                                            text = stringResource(R.string.folders_adding_status),
                                            color = GyroColors.TextSecondary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                } else {
                                    TextButton(onClick = onAddFolder) {
                                        Text(
                                            text = stringResource(R.string.folders_action_add),
                                            color = GyroColors.PrimaryLight,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                            Text(
                                text = stringResource(R.string.folders_added_section_hint),
                                style = GyroTypography.Caption,
                                color = GyroColors.TextMuted,
                            )
                        }
                    }
                    if (uiState.folders.isEmpty()) {
                        item(key = "saf_empty_card") {
                            EmptySafFoldersCard(onClick = { if (!uiState.isAddingFolder) onAddFolder() })
                        }
                    } else {
                        item(key = "saf_folders_group") {
                            val visibleFolders = if (
                                expandAddedFolders || uiState.folders.size <= COLLAPSED_FOLDER_LIMIT
                            ) {
                                uiState.folders
                            } else {
                                uiState.folders.take(COLLAPSED_FOLDER_LIMIT)
                            }
                            GyroCard(
                                modifier = Modifier.fillMaxWidth(),
                                shape = GyroShapes.Group,
                                containerColor = GyroColors.PanelCard,
                                contentPadding = PaddingValues(0.dp),
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    visibleFolders.forEachIndexed { index, folder ->
                                        if (index > 0) {
                                            GyroGroupDivider(insetStart = 64.dp, insetEnd = 16.dp)
                                        }
                                        FolderItemRow(
                                            folder = folder,
                                            onRevokeClick = { pendingRevokeFolder = folder },
                                        )
                                    }
                                    if (uiState.folders.size > COLLAPSED_FOLDER_LIMIT) {
                                        GyroGroupDivider(insetStart = 16.dp, insetEnd = 16.dp)
                                        FolderListExpandRow(
                                            expanded = expandAddedFolders,
                                            totalCount = uiState.folders.size,
                                            onToggle = { expandAddedFolders = !expandAddedFolders },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    item(key = "hidden_section_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 4.dp, end = 4.dp, top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.folders_excluded_section_title),
                                style = GyroTypography.SectionHeader,
                                color = GyroColors.TextSecondary,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (uiState.manageableFolders.isNotEmpty()) {
                                    TextButton(onClick = { showHidePickerSheet = true }) {
                                        Text(
                                            text = stringResource(R.string.folders_action_pick_hidden),
                                            color = GyroColors.PrimaryLight,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                                if (uiState.hiddenFolders.isNotEmpty()) {
                                    TextButton(onClick = onClearHiddenFolders) {
                                        Text(
                                            text = stringResource(R.string.folders_action_restore_all),
                                            color = GyroColors.PrimaryLight,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (uiState.hiddenFolders.isEmpty()) {
                        item(key = "hidden_empty_card") {
                            GyroCard(
                                modifier = Modifier.fillMaxWidth(),
                                shape = GyroShapes.Group,
                                containerColor = GyroColors.PanelCard,
                                contentPadding = PaddingValues(16.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.folders_excluded_empty_hint),
                                    style = GyroTypography.Subtitle,
                                    color = GyroColors.TextSecondary,
                                )
                            }
                        }
                    } else {
                        item(key = "excluded_folders_group") {
                            val visibleHidden = if (
                                expandExcludedFolders || uiState.hiddenFolders.size <= COLLAPSED_FOLDER_LIMIT
                            ) {
                                uiState.hiddenFolders
                            } else {
                                uiState.hiddenFolders.take(COLLAPSED_FOLDER_LIMIT)
                            }
                            GyroCard(
                                modifier = Modifier.fillMaxWidth(),
                                shape = GyroShapes.Group,
                                containerColor = GyroColors.PanelCard,
                                contentPadding = PaddingValues(0.dp),
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    visibleHidden.forEachIndexed { index, folder ->
                                        if (index > 0) {
                                            GyroGroupDivider(insetStart = 64.dp, insetEnd = 16.dp)
                                        }
                                        HiddenFolderItemRow(
                                            folderName = folder.label,
                                            onUnhideClick = { onUnhideFolder(folder.folderId) },
                                        )
                                    }
                                    if (uiState.hiddenFolders.size > COLLAPSED_FOLDER_LIMIT) {
                                        GyroGroupDivider(insetStart = 16.dp, insetEnd = 16.dp)
                                        FolderListExpandRow(
                                            expanded = expandExcludedFolders,
                                            totalCount = uiState.hiddenFolders.size,
                                            onToggle = { expandExcludedFolders = !expandExcludedFolders },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    pendingRevokeFolder?.let { folder ->
        GyroConfirmDialog(
            title = stringResource(R.string.folders_revoke_dialog_title),
            message = stringResource(R.string.folders_revoke_dialog_desc),
            confirmText = stringResource(R.string.folders_action_revoke),
            onConfirm = {
                onRevokeFolder(folder)
                pendingRevokeFolder = null
            },
            onDismiss = { pendingRevokeFolder = null },
            isDestructive = true,
        )
    }

    if (showHidePickerSheet) {
        GyroBottomSheet(
            title = stringResource(R.string.folders_pick_hidden_title),
            onDismissRequest = { showHidePickerSheet = false },
        ) {
            if (uiState.manageableFolders.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.folders_pick_hidden_empty),
                        style = GyroTypography.Subtitle,
                        color = GyroColors.TextSecondary,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    items(uiState.manageableFolders, key = { it.folderId }) { entry ->
                        val countText = pluralStringResource(
                            R.plurals.folders_item_videos,
                            entry.videoCount,
                            entry.videoCount,
                        )
                        val subtitle = listOfNotNull(entry.pathHint, countText).joinToString(" · ")
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onToggleFolderHidden(entry.folderId, !entry.isHidden) }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = GyroIcons.FolderOpen,
                                contentDescription = null,
                                tint = if (entry.isHidden) GyroColors.TextMuted else GyroColors.Primary,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = entry.name,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (entry.isHidden) GyroColors.TextSecondary else GyroColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = subtitle,
                                    fontSize = 12.sp,
                                    color = GyroColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Checkbox(
                                checked = entry.isHidden,
                                onCheckedChange = { checked -> onToggleFolderHidden(entry.folderId, checked) },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = GyroColors.Primary,
                                    checkmarkColor = GyroColors.OnPrimary,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderItemRow(
    folder: CustomFolderDetail,
    onRevokeClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(GyroColors.Primary.copy(alpha = 0.15f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = GyroIcons.Folder,
                contentDescription = null,
                tint = GyroColors.PrimaryLight,
                modifier = Modifier.size(20.dp),
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = folder.displayName,
                style = GyroTypography.CardTitle,
                color = GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            val videoCountText = pluralStringResource(R.plurals.folders_item_videos, folder.videoCount, folder.videoCount)
            val sizeText = folder.formattedTotalSize
            Text(
                text = "$videoCountText · $sizeText",
                style = GyroTypography.Subtitle.copy(fontFeatureSettings = "tnum"),
                color = GyroColors.TextSecondary,
            )
        }

        IconButton(onClick = onRevokeClick) {
            Icon(
                imageVector = GyroIcons.Delete,
                contentDescription = stringResource(R.string.folders_action_revoke),
                tint = GyroColors.Error.copy(alpha = 0.8f),
            )
        }
    }
}

@Composable
private fun MediaStoreSourceCard(
    permissionSnapshot: MediaPermissionSnapshot,
    isPermanentlyDenied: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val statusTextRes = when {
        permissionSnapshot.isPartial -> R.string.local_source_status_partial
        permissionSnapshot.granted -> R.string.local_source_status_enabled
        else -> R.string.local_source_status_disabled
    }
    val statusColor = when {
        permissionSnapshot.isPartial -> GyroColors.Secondary
        permissionSnapshot.granted -> GyroColors.AccentGreenStrong
        isPermanentlyDenied -> GyroColors.Error
        else -> GyroColors.TextMuted
    }
    val subtitleRes = when {
        permissionSnapshot.isPartial -> R.string.local_source_mediastore_partial_desc
        permissionSnapshot.granted -> R.string.local_source_mediastore_desc
        isPermanentlyDenied -> R.string.local_source_mediastore_denied_desc
        else -> R.string.local_source_mediastore_disabled_desc
    }

    GyroCard(
        modifier = modifier.fillMaxWidth(),
        onClick = onClick,
        shape = GyroShapes.Group,
        containerColor = GyroColors.PanelCard,
        contentPadding = PaddingValues(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(GyroColors.Primary.copy(alpha = 0.15f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GyroIcons.VideoLibrary,
                    contentDescription = null,
                    tint = GyroColors.PrimaryLight,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.local_source_mediastore_title),
                        style = GyroTypography.CardTitle,
                        color = GyroColors.TextPrimary,
                    )
                    Text(
                        text = stringResource(statusTextRes),
                        style = GyroTypography.Badge,
                        color = statusColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(statusColor.copy(alpha = 0.14f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(subtitleRes),
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = GyroIcons.ChevronRight,
                contentDescription = null,
                tint = GyroColors.TextMuted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun EmptySafFoldersCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GyroCard(
        modifier = modifier.fillMaxWidth(),
        onClick = onClick,
        shape = GyroShapes.Group,
        containerColor = GyroColors.PanelCard,
        contentPadding = PaddingValues(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(GyroColors.SurfaceVariant, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GyroIcons.FolderOff,
                    contentDescription = null,
                    tint = GyroColors.TextMuted,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.local_source_saf_empty_title),
                    style = GyroTypography.CardTitle,
                    color = GyroColors.TextPrimary,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.folders_added_empty_desc),
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun HiddenFolderItemRow(
    folderName: String,
    onUnhideClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(GyroColors.SurfaceVariant, RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = GyroIcons.FolderOff,
                contentDescription = null,
                tint = GyroColors.TextMuted,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = folderName.ifBlank { stringResource(R.string.home_folder_unknown) },
            style = GyroTypography.CardTitle,
            color = GyroColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onUnhideClick) {
            Text(
                text = stringResource(R.string.folders_action_unhide),
                color = GyroColors.PrimaryLight,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun FolderListExpandRow(
    expanded: Boolean,
    totalCount: Int,
    onToggle: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (expanded) {
                stringResource(R.string.folders_list_collapse)
            } else {
                stringResource(R.string.folders_list_expand_fmt, totalCount)
            },
            color = GyroColors.PrimaryLight,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
