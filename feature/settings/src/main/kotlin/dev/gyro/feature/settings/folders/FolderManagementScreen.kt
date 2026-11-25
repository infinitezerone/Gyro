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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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

    FolderManagementContent(
        uiState = uiState,
        onBack = onBack,
        onAddFolder = { openFolderLauncher.launch(null) },
        onRevokeFolder = { viewModel.revokeFolder(it.uriString.toUri()) },
        onRefresh = { viewModel.loadFolders() },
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
    modifier: Modifier = Modifier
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
            if (uiState.folders.isNotEmpty()) {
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
            when {
                uiState.isLoading -> {
                    CircularProgressIndicator(
                        modifier = Modifier.align(Alignment.Center),
                        color = GyroColors.Primary
                    )
                }
                uiState.folders.isEmpty() -> {
                    EmptyFoldersView(
                        onAddFolder = onAddFolder,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
                else -> {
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
                        item(key = "folders_scope_hint") {
                            Text(
                                text = stringResource(R.string.folders_scope_hint),
                                style = GyroTypography.Subtitle,
                                color = GyroColors.TextSecondary,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                        }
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
private fun EmptyFoldersView(
    onAddFolder: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = GyroIcons.FolderOff,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = GyroColors.TextMuted
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.folders_empty_title),
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = GyroColors.TextPrimary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(R.string.folders_empty_desc),
            fontSize = 13.sp,
            color = GyroColors.TextSecondary,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(20.dp))
        Button(
            onClick = onAddFolder,
            colors = ButtonDefaults.buttonColors(
                containerColor = GyroColors.Primary
            ),
            shape = RoundedCornerShape(8.dp)
        ) {
            Icon(
                imageVector = GyroIcons.Add,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.action_add_folder),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}
