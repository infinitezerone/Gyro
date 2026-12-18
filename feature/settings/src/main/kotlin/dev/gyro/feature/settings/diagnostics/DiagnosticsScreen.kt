package dev.gyro.feature.settings.diagnostics

import android.content.Intent
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import dev.gyro.core.designsystem.component.setPlainText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroActionRow
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroButton
import dev.gyro.core.designsystem.component.GyroButtonStyle
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroNavigationRow
import dev.gyro.core.designsystem.component.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.GyroOptionItem
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSegmentedControl
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.component.GyroTextField
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.SnackbarKind
import dev.gyro.core.designsystem.component.clearFocusOnTap
import dev.gyro.core.designsystem.component.showTransient
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.IssueSourceCategory
import kotlinx.coroutines.launch

@Composable
fun DiagnosticsScreen(
    viewModel: DiagnosticsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = LocalSnackbarHostState.current
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = LocalResources.current

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) viewModel.exportToUri(uri)
    }

    LaunchedEffect(viewModel) {
        viewModel.notices.collect { notice ->
            when (notice) {
                is DiagnosticsNotice.ExportSuccess -> {
                    val sizeLabel = Formatter.formatShortFileSize(context, notice.byteCount)
                    snackbarHostState.showTransient(
                        resources.getString(R.string.diagnostics_export_success_fmt, sizeLabel),
                        SnackbarKind.CONFIRM,
                    )
                }
                DiagnosticsNotice.Cleared -> {
                    snackbarHostState.showTransient(
                        resources.getString(R.string.diagnostics_cleared_toast),
                        SnackbarKind.CONFIRM,
                    )
                }
                is DiagnosticsNotice.OperationFailed -> {
                    snackbarHostState.showTransient(
                        resources.getString(R.string.diagnostics_operation_failed_fmt, notice.message),
                        SnackbarKind.ERROR,
                    )
                }
            }
        }
    }

    DiagnosticsContent(
        uiState = uiState,
        onBack = onBack,
        onRefresh = viewModel::refreshReport,
        onClearLogs = viewModel::clearLogs,
        onVerboseChanged = viewModel::setVerboseLogging,
        onIncludeLogcatChanged = viewModel::setIncludeSystemLogcat,
        onFilterSelected = viewModel::setFilter,
        onExportFile = { exportLauncher.launch("gyro-diagnostics.txt") },
        onShareFile = {
            viewModel.prepareShareFile { file, _ ->
                runCatching {
                    val uri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file,
                    )
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, "Gyro Diagnostic Report")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(sendIntent, resources.getString(R.string.diagnostics_share_file)))
                }.onFailure {
                    coroutineScope.launch {
                        snackbarHostState.showTransient(
                            resources.getString(R.string.diagnostics_no_browser_toast),
                            SnackbarKind.ERROR,
                        )
                    }
                }
            }
        },
        onCopyReport = {
            coroutineScope.launch {
                clipboard.setPlainText(uiState.report.toExportText(), label = "Gyro Diagnostic Report")
                snackbarHostState.showTransient(
                    resources.getString(R.string.diagnostics_copied_toast),
                    SnackbarKind.CONFIRM,
                )
            }
        },
        onIssueTitleChanged = viewModel::updateIssueTitle,
        onIssueSourceSelected = viewModel::updateIssueSource,
        onStepsChanged = viewModel::updateSteps,
        onExpectedChanged = viewModel::updateExpectedVsActual,
        onIncludeLogsInIssueChanged = viewModel::setIncludeLogsInIssue,
        onSubmitIssue = {
            coroutineScope.launch {
                clipboard.setPlainText(uiState.report.toExportText(), label = "Gyro Diagnostic Report")
            }
            val url = viewModel.buildGitHubIssueUrl()
            runCatching {
                val intent = Intent(Intent.ACTION_VIEW, url.toUri()).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }.onFailure {
                coroutineScope.launch {
                    snackbarHostState.showTransient(
                        resources.getString(R.string.diagnostics_no_browser_toast),
                        SnackbarKind.ERROR,
                    )
                }
            }
        },
        modifier = modifier,
    )
}

@Composable
internal fun DiagnosticsContent(
    uiState: DiagnosticsUiState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onClearLogs: () -> Unit,
    onVerboseChanged: (Boolean) -> Unit,
    onIncludeLogcatChanged: (Boolean) -> Unit,
    onFilterSelected: (DiagnosticLogFilter) -> Unit,
    onExportFile: () -> Unit,
    onShareFile: () -> Unit,
    onCopyReport: () -> Unit,
    onIssueTitleChanged: (String) -> Unit,
    onIssueSourceSelected: (IssueSourceCategory) -> Unit,
    onStepsChanged: (String) -> Unit,
    onExpectedChanged: (String) -> Unit,
    onIncludeLogsInIssueChanged: (Boolean) -> Unit,
    onSubmitIssue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showSourceSheet by remember { mutableStateOf(false) }

    GyroFloatingPageScaffold(
        modifier = modifier
            .fillMaxSize()
            .clearFocusOnTap(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.SettingsFormMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.diagnostics_title),
                onBack = onBack,
                actions = {
                    GyroFloatingTopBarActionButton(
                        icon = GyroIcons.Refresh,
                        contentDescription = stringResource(R.string.diagnostics_refresh),
                        onClick = onRefresh,
                    )
                },
            )
        },
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
        ) {
            if (uiState.isLoading || uiState.isBusy) {
                item {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                    )
                }
            }

            item {
                IssueComposerSection(
                    uiState = uiState,
                    onOpenSourcePicker = { showSourceSheet = true },
                    onIssueTitleChanged = onIssueTitleChanged,
                    onStepsChanged = onStepsChanged,
                    onExpectedChanged = onExpectedChanged,
                    onIncludeLogsInIssueChanged = onIncludeLogsInIssueChanged,
                    onSubmitIssue = onSubmitIssue,
                )
            }

            item {
                ExportAndShareSection(
                    isBusy = uiState.isBusy,
                    onExportFile = onExportFile,
                    onShareFile = onShareFile,
                    onCopyReport = onCopyReport,
                )
            }

            item {
                CaptureOptionsSection(
                    uiState = uiState,
                    onVerboseChanged = onVerboseChanged,
                    onIncludeLogcatChanged = onIncludeLogcatChanged,
                    onClearLogs = onClearLogs,
                )
            }

            item {
                LogPreviewSection(
                    uiState = uiState,
                    onFilterSelected = onFilterSelected,
                )
            }
        }
    }

    if (showSourceSheet) {
        GyroOptionBottomSheet(
            title = stringResource(R.string.diagnostics_issue_source_label),
            options = IssueSourceCategory.entries.map { category ->
                GyroOptionItem(
                    title = issueSourceLabel(category),
                    selected = category == uiState.draft.sourceCategory,
                )
            },
            onSelect = { index ->
                IssueSourceCategory.entries.getOrNull(index)?.let(onIssueSourceSelected)
                showSourceSheet = false
            },
            onDismiss = { showSourceSheet = false },
        )
    }
}

@Composable
private fun IssueComposerSection(
    uiState: DiagnosticsUiState,
    onOpenSourcePicker: () -> Unit,
    onIssueTitleChanged: (String) -> Unit,
    onStepsChanged: (String) -> Unit,
    onExpectedChanged: (String) -> Unit,
    onIncludeLogsInIssueChanged: (Boolean) -> Unit,
    onSubmitIssue: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        GyroSectionHeader(title = stringResource(R.string.diagnostics_section_issue))
        GyroSettingsGroup {
            GyroNavigationRow(
                title = stringResource(R.string.diagnostics_issue_source_label),
                value = issueSourceLabel(uiState.draft.sourceCategory),
                icon = GyroIcons.Movie,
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
                    value = uiState.draft.title,
                    onValueChange = onIssueTitleChanged,
                    label = stringResource(R.string.diagnostics_issue_title_label),
                    placeholder = stringResource(R.string.diagnostics_issue_title_placeholder),
                    showClearButton = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                GyroTextField(
                    value = uiState.draft.stepsToReproduce,
                    onValueChange = onStepsChanged,
                    label = stringResource(R.string.diagnostics_issue_steps_label),
                    placeholder = stringResource(R.string.diagnostics_issue_steps_placeholder),
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                GyroTextField(
                    value = uiState.draft.expectedVsActual,
                    onValueChange = onExpectedChanged,
                    label = stringResource(R.string.diagnostics_issue_expected_label),
                    placeholder = stringResource(R.string.diagnostics_issue_expected_placeholder),
                    singleLine = false,
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            GyroGroupDivider()
            GyroSwitchRow(
                title = stringResource(R.string.diagnostics_issue_include_logs),
                icon = GyroIcons.Info,
                checked = uiState.draft.includeLogs,
                onCheckedChange = onIncludeLogsInIssueChanged,
            )
            GyroGroupDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GyroButton(
                    text = stringResource(R.string.diagnostics_submit_issue),
                    icon = GyroIcons.Globe,
                    enabled = !uiState.isLoading,
                    onClick = onSubmitIssue,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(R.string.diagnostics_submit_issue_hint),
                    style = GyroTypography.Caption,
                    color = GyroColors.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun ExportAndShareSection(
    isBusy: Boolean,
    onExportFile: () -> Unit,
    onShareFile: () -> Unit,
    onCopyReport: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        GyroSectionHeader(title = stringResource(R.string.diagnostics_section_export))
        GyroSettingsGroup {
            GyroActionRow(
                title = stringResource(R.string.diagnostics_export_file),
                icon = GyroIcons.Save,
                enabled = !isBusy,
                onClick = onExportFile,
            )
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            GyroActionRow(
                title = stringResource(R.string.diagnostics_share_file),
                icon = GyroIcons.Link,
                enabled = !isBusy,
                onClick = onShareFile,
            )
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            GyroActionRow(
                title = stringResource(R.string.diagnostics_copy_report),
                icon = GyroIcons.ContentCopy,
                enabled = !isBusy,
                onClick = onCopyReport,
            )
            GyroGroupDivider()
            Text(
                text = stringResource(R.string.diagnostics_redact_note),
                style = GyroTypography.Caption,
                color = GyroColors.TextSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun CaptureOptionsSection(
    uiState: DiagnosticsUiState,
    onVerboseChanged: (Boolean) -> Unit,
    onIncludeLogcatChanged: (Boolean) -> Unit,
    onClearLogs: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        GyroSectionHeader(title = stringResource(R.string.diagnostics_section_capture))
        GyroSettingsGroup {
            GyroSwitchRow(
                title = stringResource(R.string.diagnostics_verbose_title),
                subtitle = stringResource(R.string.diagnostics_verbose_subtitle),
                icon = GyroIcons.Tune,
                checked = uiState.verboseLogging,
                onCheckedChange = onVerboseChanged,
            )
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            GyroSwitchRow(
                title = stringResource(R.string.diagnostics_include_logcat_title),
                icon = GyroIcons.Monitoring,
                checked = uiState.includeSystemLogcat,
                onCheckedChange = onIncludeLogcatChanged,
            )
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            GyroActionRow(
                title = stringResource(R.string.diagnostics_clear),
                icon = GyroIcons.Delete,
                onClick = onClearLogs,
            )
        }
    }
}

@Composable
private fun LogPreviewSection(
    uiState: DiagnosticsUiState,
    onFilterSelected: (DiagnosticLogFilter) -> Unit,
) {
    val filters = DiagnosticLogFilter.entries
    val previewShape = RoundedCornerShape(12.dp)
    val lineCount = if (uiState.filteredLogs.isBlank()) {
        0
    } else {
        uiState.filteredLogs.lineSequence().count { it.isNotBlank() }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            GyroSectionHeader(title = stringResource(R.string.diagnostics_section_preview))
            Text(
                text = stringResource(R.string.diagnostics_line_count_fmt, lineCount),
                style = GyroTypography.Caption,
                color = GyroColors.TextSecondary,
                modifier = Modifier.padding(end = 20.dp, top = 6.dp),
            )
        }
        GyroSettingsGroup {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GyroSegmentedControl(
                    options = listOf(
                        stringResource(R.string.diagnostics_filter_all),
                        stringResource(R.string.diagnostics_filter_warn_err),
                        stringResource(R.string.diagnostics_filter_mpv),
                    ),
                    selectedIndex = filters.indexOf(uiState.filter),
                    onSelect = { idx ->
                        filters.getOrNull(idx)?.let(onFilterSelected)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                val previewText = uiState.filteredLogs.ifBlank {
                    stringResource(R.string.diagnostics_empty)
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 300.dp)
                        .clip(previewShape)
                        .background(GyroColors.Background)
                        .border(1.dp, GyroColors.PanelBorder, previewShape)
                        .padding(12.dp)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState()),
                ) {
                    SelectionContainer {
                        Text(
                            text = previewText,
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp,
                                color = if (uiState.filteredLogs.isBlank()) {
                                    GyroColors.TextSecondary
                                } else {
                                    GyroColors.TextPrimary
                                },
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun issueSourceLabel(category: IssueSourceCategory): String = when (category) {
    IssueSourceCategory.LOCAL_FILE -> stringResource(R.string.diagnostics_source_local)
    IssueSourceCategory.SMB -> stringResource(R.string.diagnostics_source_smb)
    IssueSourceCategory.WEBDAV -> stringResource(R.string.diagnostics_source_webdav)
    IssueSourceCategory.OPENLIST -> stringResource(R.string.diagnostics_source_openlist)
    IssueSourceCategory.DIRECT_URL -> stringResource(R.string.diagnostics_source_direct_url)
    IssueSourceCategory.PLAYLIST_M3U -> stringResource(R.string.diagnostics_source_m3u)
    IssueSourceCategory.NOT_PLAYBACK -> stringResource(R.string.diagnostics_source_non_playback)
}
