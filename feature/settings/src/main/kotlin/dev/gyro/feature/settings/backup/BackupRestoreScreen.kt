package dev.gyro.feature.settings.backup

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.settings.GyroActionRow
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.overlay.GyroAlertDialog
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroButtonStyle
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroNavigationRow
import dev.gyro.core.designsystem.component.settings.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.settings.GyroOptionItem
import dev.gyro.core.designsystem.component.settings.GyroSectionHeader
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.settings.GyroSwitchRow
import dev.gyro.core.designsystem.component.control.GyroTextField
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.control.clearFocusOnTap
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.BACKUP_FILE_EXTENSION
import dev.gyro.core.model.BackupWebDavEntry
import java.text.DateFormat
import java.util.Date

@Composable
fun BackupRestoreScreen(
    viewModel: BackupRestoreViewModel,
    onBack: () -> Unit,
    onAddWebDavSource: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        if (uri != null) viewModel.exportToUri(uri)
    }
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.inspectLocalUri(uri)
    }

    LaunchedEffect(viewModel) {
        viewModel.notices.collect { notice ->
            val message = when (notice) {
                is BackupUiNotice.ExportSuccess -> resources.getString(
                    R.string.backup_export_success_fmt,
                    notice.historyCount,
                    notice.remoteSourceCount,
                )
                is BackupUiNotice.WebDavUploadSuccess -> resources.getString(
                    R.string.backup_webdav_upload_success_fmt,
                    notice.fileName,
                )
                is BackupUiNotice.RestoreSuccess -> resources.getString(
                    if (notice.skippedSecrets) {
                        R.string.backup_restore_success_no_secrets
                    } else {
                        R.string.backup_restore_success
                    },
                )
                is BackupUiNotice.OperationFailed -> resources.getString(
                    R.string.backup_operation_failed_fmt,
                    notice.message,
                )
            }
            snackbarHostState.showTransient(message)
        }
    }

    BackupRestoreContent(
        uiState = uiState,
        onBack = onBack,
        onAddWebDavSource = onAddWebDavSource,
        onIncludeFontsChanged = viewModel::setIncludeFonts,
        onExportPassphraseChanged = viewModel::setExportPassphrase,
        onExportFile = { exportLauncher.launch("gyro-backup.$BACKUP_FILE_EXTENSION") },
        onImportFile = { importLauncher.launch(arrayOf("*/*")) },
        onSelectWebDavSource = viewModel::selectWebDavSource,
        onWebDavDirectoryChanged = viewModel::setWebDavDirectory,
        onUploadWebDav = viewModel::uploadToWebDav,
        onRefreshWebDav = viewModel::refreshWebDavBackups,
        onInspectWebDavEntry = viewModel::inspectWebDavBackup,
        onRestorePassphraseChanged = viewModel::setRestorePassphrase,
        onConfirmRestore = viewModel::confirmRestore,
        onDismissRestore = viewModel::dismissRestorePrompt,
        exportPassphraseState = viewModel.exportPassphraseState,
        webDavDirectoryState = viewModel.webDavDirectoryState,
        restorePassphraseState = viewModel.restorePassphraseState,
        modifier = modifier,
    )
}

@Composable
internal fun BackupRestoreContent(
    uiState: BackupRestoreUiState,
    onBack: () -> Unit,
    onAddWebDavSource: () -> Unit,
    onIncludeFontsChanged: (Boolean) -> Unit,
    onExportPassphraseChanged: (String) -> Unit,
    onExportFile: () -> Unit,
    onImportFile: () -> Unit,
    onSelectWebDavSource: (String) -> Unit,
    onWebDavDirectoryChanged: (String) -> Unit,
    onUploadWebDav: () -> Unit,
    onRefreshWebDav: () -> Unit,
    onInspectWebDavEntry: (BackupWebDavEntry) -> Unit,
    onRestorePassphraseChanged: (String) -> Unit,
    onConfirmRestore: (skipSecrets: Boolean) -> Unit,
    onDismissRestore: () -> Unit,
    modifier: Modifier = Modifier,
    exportPassphraseState: TextFieldState = remember { TextFieldState(uiState.exportPassphrase) },
    webDavDirectoryState: TextFieldState = remember { TextFieldState(uiState.webDavDirectory) },
    restorePassphraseState: TextFieldState = remember {
        TextFieldState(uiState.pendingRestore?.passphraseInput.orEmpty())
    },
) {
    var showSourcePicker by remember { mutableStateOf(false) }

    GyroFloatingPageScaffold(
        modifier = modifier
            .fillMaxSize()
            .clearFocusOnTap(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.SettingsFormMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.settings_backup_restore),
                onBack = onBack,
            )
        },
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
        ) {
            item { BackupOverviewSection() }

            if (uiState.isBusy) {
                item {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                    )
                }
            }

            item {
                BackupOptionsSection(
                    includeFonts = uiState.includeFonts,
                    exportPassphraseState = exportPassphraseState,
                    onIncludeFontsChanged = onIncludeFontsChanged,
                )
            }

            item {
                LocalBackupSection(
                    isBusy = uiState.isBusy,
                    onExportFile = onExportFile,
                    onImportFile = onImportFile,
                )
            }

            item {
                WebDavBackupSection(
                    uiState = uiState,
                    webDavDirectoryState = webDavDirectoryState,
                    onAddWebDavSource = onAddWebDavSource,
                    onOpenSourcePicker = { showSourcePicker = true },
                    onUploadWebDav = onUploadWebDav,
                    onRefreshWebDav = onRefreshWebDav,
                    onInspectWebDavEntry = onInspectWebDavEntry,
                )
            }
        }
    }

    if (showSourcePicker) {
        GyroOptionBottomSheet(
            title = stringResource(R.string.backup_webdav_server_label),
            options = uiState.webDavSources.map { source ->
                GyroOptionItem(
                    title = source.name,
                    subtitle = "${source.host}:${source.port}",
                    selected = source.id == uiState.selectedWebDavSourceId,
                )
            },
            onSelect = { index ->
                uiState.webDavSources.getOrNull(index)?.let { onSelectWebDavSource(it.id) }
                showSourcePicker = false
            },
            onDismiss = { showSourcePicker = false },
        )
    }

    uiState.pendingRestore?.let { prompt ->
        RestoreConfirmationDialog(
            prompt = prompt,
            passphraseState = restorePassphraseState,
            isBusy = uiState.isBusy,
            onConfirm = { onConfirmRestore(false) },
            onSkipSecrets = { onConfirmRestore(true) },
            onDismiss = onDismissRestore,
        )
    }
}

@Composable
private fun BackupOverviewSection() {
    GyroSettingsGroup {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(GyroShapes.Group)
                        .background(GyroColors.Primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = GyroIcons.Cloud,
                        contentDescription = null,
                        tint = GyroColors.PrimaryLight,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.backup_overview_title),
                        style = GyroTypography.RowTitle.copy(fontWeight = FontWeight.SemiBold),
                        color = GyroColors.TextPrimary,
                    )
                    Text(
                        text = stringResource(R.string.backup_overview_summary),
                        style = GyroTypography.Subtitle,
                        color = GyroColors.TextSecondary,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = GyroIcons.Lock,
                    contentDescription = null,
                    tint = GyroColors.TextMuted,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = stringResource(R.string.backup_overview_credentials),
                    style = GyroTypography.Caption,
                    color = GyroColors.TextMuted,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun BackupOptionsSection(
    includeFonts: Boolean,
    exportPassphraseState: TextFieldState,
    onIncludeFontsChanged: (Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        GyroSectionHeader(title = stringResource(R.string.backup_section_options))
        GyroSettingsGroup {
            GyroSwitchRow(
                title = stringResource(R.string.backup_include_fonts_title),
                subtitle = stringResource(R.string.backup_include_fonts_subtitle),
                icon = GyroIcons.Subtitles,
                checked = includeFonts,
                onCheckedChange = onIncludeFontsChanged,
            )
            GyroGroupDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GyroTextField(
                    state = exportPassphraseState,
                    label = stringResource(R.string.backup_passphrase_label),
                    placeholder = stringResource(R.string.backup_passphrase_placeholder),
                    isPassword = true,
                    showClearButton = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(R.string.backup_passphrase_hint),
                    style = GyroTypography.Caption,
                    color = GyroColors.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun LocalBackupSection(
    isBusy: Boolean,
    onExportFile: () -> Unit,
    onImportFile: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        GyroSectionHeader(title = stringResource(R.string.backup_section_local))
        GyroSettingsGroup {
            GyroActionRow(
                title = stringResource(R.string.backup_export_file),
                subtitle = stringResource(R.string.backup_export_file_desc),
                icon = GyroIcons.Save,
                enabled = !isBusy,
                onClick = onExportFile,
            )
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            GyroActionRow(
                title = stringResource(R.string.backup_restore_file),
                subtitle = stringResource(R.string.backup_restore_file_desc),
                icon = GyroIcons.FolderOpen,
                enabled = !isBusy,
                onClick = onImportFile,
            )
        }
    }
}

@Composable
private fun WebDavBackupSection(
    uiState: BackupRestoreUiState,
    webDavDirectoryState: TextFieldState,
    onAddWebDavSource: () -> Unit,
    onOpenSourcePicker: () -> Unit,
    onUploadWebDav: () -> Unit,
    onRefreshWebDav: () -> Unit,
    onInspectWebDavEntry: (BackupWebDavEntry) -> Unit,
) {
    val context = LocalContext.current
    val selectedSource = uiState.webDavSources.firstOrNull { it.id == uiState.selectedWebDavSourceId }

    val canAddAnotherSource = selectedSource != null
    Column(modifier = Modifier.fillMaxWidth()) {
        GyroSectionHeader(
            title = stringResource(R.string.backup_section_webdav),
            actionLabel = if (canAddAnotherSource) {
                stringResource(R.string.backup_webdav_add_short)
            } else {
                null
            },
            onActionClick = if (canAddAnotherSource) onAddWebDavSource else null,
        )
        GyroSettingsGroup {
            if (selectedSource == null) {
                GyroActionRow(
                    title = stringResource(R.string.backup_webdav_add_source),
                    subtitle = stringResource(R.string.backup_webdav_no_source_desc),
                    icon = GyroIcons.CloudOutline,
                    onClick = onAddWebDavSource,
                )
            } else {
                GyroNavigationRow(
                    title = stringResource(R.string.backup_webdav_server_label),
                    value = selectedSource.name,
                    icon = GyroIcons.Cloud,
                    onClick = onOpenSourcePicker,
                )
                GyroGroupDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GyroTextField(
                        state = webDavDirectoryState,
                        label = stringResource(R.string.backup_webdav_dir_label),
                        showClearButton = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = stringResource(R.string.backup_webdav_dir_hint),
                        style = GyroTypography.Caption,
                        color = GyroColors.TextMuted,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        GyroButton(
                            text = stringResource(R.string.backup_webdav_upload),
                            icon = GyroIcons.Cloud,
                            style = GyroButtonStyle.Primary,
                            enabled = !uiState.isBusy,
                            onClick = onUploadWebDav,
                            modifier = Modifier.weight(1f),
                        )
                        GyroButton(
                            text = stringResource(R.string.backup_webdav_refresh),
                            icon = GyroIcons.Refresh,
                            style = GyroButtonStyle.Outlined,
                            enabled = !uiState.isLoadingWebDavList && !uiState.isBusy,
                            onClick = onRefreshWebDav,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (uiState.isLoadingWebDavList) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                if (uiState.webDavBackups.isEmpty() && !uiState.isLoadingWebDavList) {
                    GyroGroupDivider()
                    Text(
                        text = stringResource(R.string.backup_webdav_empty),
                        style = GyroTypography.Subtitle,
                        color = GyroColors.TextSecondary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    )
                } else {
                    uiState.webDavBackups.forEach { entry ->
                        GyroGroupDivider()
                        WebDavBackupEntryRow(
                            entry = entry,
                            sizeText = Formatter.formatShortFileSize(context, entry.sizeBytes),
                            enabled = !uiState.isBusy,
                            onRestoreClick = { onInspectWebDavEntry(entry) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WebDavBackupEntryRow(
    entry: BackupWebDavEntry,
    sizeText: String,
    enabled: Boolean,
    onRestoreClick: () -> Unit,
) {
    val dateLabel = remember(entry.lastModifiedMs) {
        if (entry.lastModifiedMs > 0L) {
            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(Date(entry.lastModifiedMs))
        } else {
            ""
        }
    }
    val subtitle = listOfNotNull(
        sizeText.takeIf { it.isNotBlank() },
        dateLabel.takeIf { it.isNotBlank() },
    ).joinToString(" · ")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = entry.name,
                style = GyroTypography.Body,
                fontWeight = FontWeight.Medium,
                color = GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = GyroTypography.Caption,
                    color = GyroColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        GyroButton(
            text = stringResource(R.string.backup_webdav_restore_action),
            style = GyroButtonStyle.Tonal,
            enabled = enabled,
            height = 36.dp,
            contentPadding = PaddingValues(horizontal = 14.dp),
            onClick = onRestoreClick,
        )
    }
}

@Composable
private fun RestoreConfirmationDialog(
    prompt: PendingRestorePrompt,
    passphraseState: TextFieldState,
    isBusy: Boolean,
    onConfirm: () -> Unit,
    onSkipSecrets: () -> Unit,
    onDismiss: () -> Unit,
) {
    val manifest = prompt.inspection.manifest
    val createdLabel = remember(manifest.createdAtEpochMs) {
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(manifest.createdAtEpochMs))
    }
    val summaryText = stringResource(
        R.string.backup_restore_summary_fmt,
        createdLabel,
        manifest.historyCount,
        manifest.remoteSourceCount,
        manifest.favoriteCount,
        manifest.skipProfileCount,
        manifest.shaderCount,
        manifest.fontCount,
        manifest.externalSubtitleCount,
    )
    val errorText = when (prompt.passphraseError) {
        RestorePassphraseError.REQUIRED -> stringResource(R.string.backup_error_passphrase_required)
        RestorePassphraseError.INCORRECT -> stringResource(R.string.backup_error_passphrase_wrong)
        null -> null
    }

    GyroAlertDialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        title = { Text(text = stringResource(R.string.backup_restore_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(text = summaryText)
                if (prompt.inspection.requiresPassphrase) {
                    GyroTextField(
                        state = passphraseState,
                        label = stringResource(R.string.backup_restore_passphrase_label),
                        isPassword = true,
                        errorText = errorText,
                        enabled = !isBusy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    TextButton(
                        onClick = onSkipSecrets,
                        enabled = !isBusy,
                    ) {
                        Text(
                            text = stringResource(R.string.backup_restore_skip_secrets),
                            color = GyroColors.TextSecondary,
                        )
                    }
                }
            }
        },
        confirmButton = {
            GyroButton(
                text = stringResource(R.string.backup_restore_confirm),
                onClick = onConfirm,
                style = GyroButtonStyle.Primary,
                enabled = !isBusy,
                height = 38.dp,
                contentPadding = PaddingValues(horizontal = 16.dp),
            )
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !isBusy,
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    color = GyroColors.TextSecondary,
                )
            }
        },
    )
}
