package dev.gyro.feature.settings.folders

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAlertDialog
import dev.gyro.core.designsystem.component.GyroCard
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffoldDefaults
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.MediaPermissionSnapshot
import dev.gyro.core.designsystem.component.rememberMediaPermissionController
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.CustomFolderDetail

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
        onStateSynced = { state, prevSnapshot, returnedFromSettings ->
            if (state.snapshot != prevSnapshot || (returnedFromSettings && state.snapshot.granted)) {
                viewModel.refreshMediaLibrary()
            }
        },
        onAfterPermissionPrompt = { state, _ ->
            if (state.snapshot.granted) {
                viewModel.refreshMediaLibrary()
            }
        },
    )

    FolderManagementContent(
        uiState = uiState,
        onBack = onBack,
        onAddFolder = { openFolderLauncher.launch(null) },
        onRevokeFolder = { viewModel.revokeFolder(it.uriString.toUri()) },
        onRefresh = { viewModel.refreshMediaLibrary() },
        permissionSnapshot = permissionController.state.snapshot,
        isPermissionPermanentlyDenied = permissionController.state.isPermanentlyDenied,
        onManageMediaPermission = { permissionController.requestOrManage(openSettingsWhenGranted = true) },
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
) {
    var pendingRevokeFolder by remember { mutableStateOf<CustomFolderDetail?>(null) }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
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
        floatingActionButton = {
            if (!uiState.isLoading) {
                ExtendedFloatingActionButton(
                    onClick = onAddFolder,
                    containerColor = GyroColors.Primary,
                    contentColor = GyroColors.OnPrimary,
                    shape = CircleShape,
                    icon = {
                        Icon(
                            imageVector = GyroIcons.Add,
                            contentDescription = stringResource(R.string.action_add_folder)
                        )
                    },
                    text = {
                        Text(
                            text = stringResource(R.string.action_add_folder),
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                )
            }
        }
    ) {
        val topClearance = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() +
            GyroFloatingPageScaffoldDefaults.ContentTopClearance + 4.dp
        val bottomClearance = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 88.dp

        Box(modifier = Modifier.fillMaxSize()) {
            if (uiState.isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                    color = GyroColors.Primary
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = topClearance,
                        bottom = bottomClearance,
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
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.local_source_saf_section_title),
                                style = GyroTypography.SectionHeader,
                                color = GyroColors.TextSecondary,
                            )
                            Text(
                                text = stringResource(R.string.folders_scope_hint),
                                style = GyroTypography.Caption,
                                color = GyroColors.TextMuted,
                            )
                        }
                    }
                    if (uiState.folders.isEmpty()) {
                        item(key = "saf_empty_card") {
                            EmptySafFoldersCard(onClick = onAddFolder)
                        }
                    } else {
                        items(uiState.folders, key = { it.uriString }) { folder ->
                            FolderItemCard(
                                folder = folder,
                                onRevokeClick = { pendingRevokeFolder = folder }
                            )
                        }
                    }
                }
            }
        }
    }

    pendingRevokeFolder?.let { folder ->
        GyroAlertDialog(
            onDismissRequest = { pendingRevokeFolder = null },
            title = {
                Text(
                    text = stringResource(R.string.folders_revoke_dialog_title),
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.folders_revoke_dialog_desc),
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRevokeFolder(folder)
                        pendingRevokeFolder = null
                    }
                ) {
                    Text(
                        text = stringResource(R.string.folders_action_revoke),
                        color = GyroColors.Error,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRevokeFolder = null }) {
                    Text(
                        text = stringResource(R.string.action_cancel),
                        color = GyroColors.TextSecondary
                    )
                }
            }
        )
    }
}

@Composable
private fun FolderItemCard(
    folder: CustomFolderDetail,
    onRevokeClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    GyroCard(
        modifier = modifier.fillMaxWidth(),
        shape = GyroShapes.Group,
        containerColor = GyroColors.PanelCard,
        contentPadding = PaddingValues(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(GyroColors.Primary.copy(alpha = 0.15f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = GyroIcons.Folder,
                    contentDescription = null,
                    tint = GyroColors.PrimaryLight,
                    modifier = Modifier.size(24.dp)
                )
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = folder.displayName,
                    style = GyroTypography.CardTitle,
                    color = GyroColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(4.dp))
                val videoCountText = pluralStringResource(R.plurals.folders_item_videos, folder.videoCount, folder.videoCount)
                val sizeText = folder.formattedTotalSize
                Text(
                    text = "$videoCountText · $sizeText",
                    style = GyroTypography.Subtitle.copy(fontFeatureSettings = "tnum"),
                    color = GyroColors.TextSecondary
                )
            }

            IconButton(onClick = onRevokeClick) {
                Icon(
                    imageVector = GyroIcons.Delete,
                    contentDescription = stringResource(R.string.folders_action_revoke),
                    tint = GyroColors.Error.copy(alpha = 0.8f)
                )
            }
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
                    text = stringResource(R.string.local_source_saf_empty_desc),
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                )
            }
        }
    }
}
