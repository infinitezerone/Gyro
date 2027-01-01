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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.settings.GyroActionRow
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroInfoRow
import dev.gyro.core.designsystem.component.settings.GyroSectionHeader
import dev.gyro.core.designsystem.component.control.GyroSegmentedControl
import dev.gyro.core.designsystem.component.overlay.GyroConfirmDialog
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.settings.GyroSwitchRow
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.SnackbarKind
import dev.gyro.core.designsystem.component.platform.setPlainText
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.DiagnosticEnvironment
import dev.gyro.core.model.HwdecMode
import dev.gyro.core.model.RenderBackendMode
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
        onCopyCrashTrace = { crashLog ->
            coroutineScope.launch {
                runCatching {
                    clipboard.setPlainText(crashLog, label = "Gyro Crash Trace")
                }.onSuccess {
                    snackbarHostState.showTransient(
                        resources.getString(R.string.diagnostics_crash_copied_toast),
                        SnackbarKind.CONFIRM,
                    )
                }.onFailure { err ->
                    snackbarHostState.showTransient(
                        resources.getString(R.string.diagnostics_operation_failed_fmt, err.message.orEmpty()),
                        SnackbarKind.ERROR,
                    )
                }
            }
        },
        onCopyFilteredLogs = { filtered ->
            coroutineScope.launch {
                runCatching {
                    clipboard.setPlainText(filtered, label = "Gyro Filtered Logs")
                }.onSuccess {
                    snackbarHostState.showTransient(
                        resources.getString(R.string.diagnostics_filtered_copied_toast),
                        SnackbarKind.CONFIRM,
                    )
                }.onFailure { err ->
                    snackbarHostState.showTransient(
                        resources.getString(R.string.diagnostics_operation_failed_fmt, err.message.orEmpty()),
                        SnackbarKind.ERROR,
                    )
                }
            }
        },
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
                    context.startActivity(
                        Intent.createChooser(
                            sendIntent,
                            resources.getString(R.string.diagnostics_share_file),
                        ),
                    )
                }.onFailure { err ->
                    coroutineScope.launch {
                        snackbarHostState.showTransient(
                            resources.getString(R.string.diagnostics_share_failed_fmt, err.message.orEmpty()),
                            SnackbarKind.ERROR,
                        )
                    }
                }
            }
        },
        onCopyReport = {
            viewModel.prepareCopyReport { text ->
                coroutineScope.launch {
                    runCatching {
                        clipboard.setPlainText(text, label = "Gyro Diagnostic Report")
                    }.onSuccess {
                        snackbarHostState.showTransient(
                            resources.getString(R.string.diagnostics_copied_toast),
                            SnackbarKind.CONFIRM,
                        )
                    }.onFailure { err ->
                        snackbarHostState.showTransient(
                            resources.getString(R.string.diagnostics_operation_failed_fmt, err.message.orEmpty()),
                            SnackbarKind.ERROR,
                        )
                    }
                }
            }
        },
        onSubmitIssue = {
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
        onSubmitFeature = {
            val url = viewModel.buildFeatureRequestUrl()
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
    onCopyCrashTrace: (String) -> Unit,
    onExportFile: () -> Unit,
    onShareFile: () -> Unit,
    onCopyReport: () -> Unit,
    onSubmitIssue: () -> Unit,
    modifier: Modifier = Modifier,
    onSubmitFeature: () -> Unit = {},
    onCopyFilteredLogs: (String) -> Unit = {},
) {
    var showClearConfirm by remember { mutableStateOf(false) }

    if (showClearConfirm) {
        GyroConfirmDialog(
            title = stringResource(R.string.diagnostics_clear_confirm_title),
            message = stringResource(R.string.diagnostics_clear_confirm_msg),
            confirmText = stringResource(R.string.action_delete),
            onConfirm = {
                showClearConfirm = false
                onClearLogs()
            },
            onDismiss = { showClearConfirm = false },
            isDestructive = true,
        )
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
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
        val layoutDirection = LocalLayoutDirection.current
        val isInitialLoading = uiState.isLoading && uiState.report.generatedAtIso.isBlank()

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
        ) {
            if (uiState.report.lastCrashLog.isNotBlank()) {
                item(key = "crash") {
                    PreviousCrashSection(
                        crashLog = uiState.report.lastCrashLog,
                        onCopyCrashTrace = { onCopyCrashTrace(uiState.report.lastCrashLog) },
                        onSubmitIssue = onSubmitIssue,
                    )
                }
            }

            item(key = "actions") {
                ExportAndFeedbackSection(
                    isBusy = uiState.isBusy,
                    isLoading = isInitialLoading,
                    onShareFile = onShareFile,
                    onExportFile = onExportFile,
                    onCopyReport = onCopyReport,
                    onSubmitIssue = onSubmitIssue,
                    onSubmitFeature = onSubmitFeature,
                )
            }

            item(key = "environment") {
                EnvironmentSection(environment = uiState.report.environment)
            }

            item(key = "capture") {
                CaptureOptionsSection(
                    uiState = uiState,
                    onVerboseChanged = onVerboseChanged,
                    onIncludeLogcatChanged = onIncludeLogcatChanged,
                    onClearLogs = { showClearConfirm = true },
                )
            }

            item(key = "preview") {
                LogPreviewSection(
                    uiState = uiState,
                    onFilterSelected = onFilterSelected,
                    onCopyFilteredLogs = { onCopyFilteredLogs(uiState.filteredLogs) },
                )
            }
        }

        if (uiState.isLoading || uiState.isBusy) {
            LinearProgressIndicator(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(
                        start = contentPadding.calculateStartPadding(layoutDirection) + 16.dp,
                        top = (contentPadding.calculateTopPadding() - 4.dp).coerceAtLeast(0.dp),
                        end = contentPadding.calculateEndPadding(layoutDirection) + 16.dp,
                    ),
            )
        }
    }
}

@Composable
private fun PreviousCrashSection(
    crashLog: String,
    onCopyCrashTrace: () -> Unit,
    onSubmitIssue: () -> Unit,
) {
    val crashShape = RoundedCornerShape(12.dp)
    Column(modifier = Modifier.fillMaxWidth()) {
        GyroSectionHeader(title = stringResource(R.string.diagnostics_section_crash))
        GyroSettingsGroup {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .heightIn(min = 64.dp, max = 180.dp)
                    .clip(crashShape)
                    .background(GyroColors.Error.copy(alpha = 0.08f))
                    .border(1.dp, GyroColors.Error.copy(alpha = 0.35f), crashShape)
                    .padding(12.dp)
                    .verticalScroll(rememberScrollState())
                    .horizontalScroll(rememberScrollState()),
            ) {
                SelectionContainer {
                    Text(
                        text = crashLog,
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            color = GyroColors.TextPrimary,
                        ),
                    )
                }
            }
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            GyroActionRow(
                title = stringResource(R.string.diagnostics_crash_copy),
                icon = GyroIcons.ContentCopy,
                onClick = onCopyCrashTrace,
            )
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            GyroActionRow(
                title = stringResource(R.string.diagnostics_crash_submit),
                icon = GyroIcons.Globe,
                onClick = onSubmitIssue,
            )
        }
    }
}

@Composable
private fun EnvironmentSection(
    environment: DiagnosticEnvironment,
) {
    val unknown = stringResource(R.string.common_unknown)
    val versionSummary = buildString {
        append(environment.appVersionName.ifBlank { unknown })
        if (environment.abi.isNotBlank()) {
            append(" (${environment.abi})")
        }
    }
    val configuredBackend = renderBackendLabel(environment.configuredBackend)
    val activeBackend = renderBackendLabel(environment.activeBackend)
    val backendSummary = if (environment.configuredBackend == environment.activeBackend) {
        configuredBackend
    } else {
        stringResource(
            R.string.diagnostics_env_backend_fallback_fmt,
            configuredBackend,
            activeBackend,
        )
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        GyroSectionHeader(title = stringResource(R.string.diagnostics_section_env))
        GyroSettingsGroup {
            GyroInfoRow(
                title = stringResource(R.string.settings_app_version),
                value = versionSummary,
            )
            GyroGroupDivider()
            GyroInfoRow(
                title = stringResource(R.string.diagnostics_env_device),
                value = environment.deviceAndOsLabel.ifBlank { unknown },
            )
            GyroGroupDivider()
            GyroInfoRow(
                title = stringResource(R.string.settings_engine_core),
                value = environment.mpvVersion.ifBlank { unknown },
            )
            GyroGroupDivider()
            GyroInfoRow(
                title = stringResource(R.string.diagnostics_env_backend),
                value = backendSummary,
            )
            GyroGroupDivider()
            GyroInfoRow(
                title = stringResource(R.string.diagnostics_env_decoder),
                value = hwdecLabel(environment.hwdecMode),
            )
            if (environment.gpuRenderer.isNotBlank()) {
                GyroGroupDivider()
                GyroInfoRow(
                    title = stringResource(R.string.diagnostics_env_gpu),
                    value = environment.gpuRenderer,
                )
            }
            if (environment.availableStorageBytes >= 0L) {
                val context = LocalContext.current
                GyroGroupDivider()
                GyroInfoRow(
                    title = stringResource(R.string.diagnostics_env_storage),
                    value = Formatter.formatShortFileSize(context, environment.availableStorageBytes),
                )
            }
            if (environment.lastMediaSummary.isNotBlank()) {
                GyroGroupDivider()
                GyroInfoRow(
                    title = stringResource(R.string.diagnostics_env_last_media),
                    value = environment.lastMediaSummary,
                )
            }
        }
    }
}

@Composable
private fun ExportAndFeedbackSection(
    isBusy: Boolean,
    isLoading: Boolean,
    onShareFile: () -> Unit,
    onExportFile: () -> Unit,
    onCopyReport: () -> Unit,
    onSubmitIssue: () -> Unit,
    onSubmitFeature: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        GyroSectionHeader(title = stringResource(R.string.diagnostics_section_actions))
        GyroSettingsGroup {
            GyroActionRow(
                title = stringResource(R.string.diagnostics_submit_issue),
                subtitle = stringResource(R.string.diagnostics_submit_issue_subtitle),
                icon = GyroIcons.Globe,
                enabled = !isBusy && !isLoading,
                onClick = onSubmitIssue,
            )
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            GyroActionRow(
                title = stringResource(R.string.diagnostics_submit_feature),
                subtitle = stringResource(R.string.diagnostics_submit_feature_subtitle),
                icon = GyroIcons.Add,
                enabled = !isBusy,
                onClick = onSubmitFeature,
            )
            GyroGroupDivider()
            GyroActionRow(
                title = stringResource(R.string.diagnostics_share_file),
                icon = GyroIcons.Link,
                enabled = !isBusy,
                onClick = onShareFile,
            )
            GyroGroupDivider(insetStart = GyroDimens.DividerInset)
            GyroActionRow(
                title = stringResource(R.string.diagnostics_export_file),
                icon = GyroIcons.Save,
                enabled = !isBusy,
                onClick = onExportFile,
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
    onCopyFilteredLogs: () -> Unit,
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
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GyroSectionHeader(
                title = stringResource(R.string.diagnostics_section_preview),
                modifier = Modifier.weight(1f),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(end = 12.dp),
            ) {
                Text(
                    text = stringResource(R.string.diagnostics_line_count_fmt, lineCount),
                    style = GyroTypography.Caption,
                    color = GyroColors.TextSecondary,
                )
                if (lineCount > 0) {
                    TextButton(onClick = onCopyFilteredLogs) {
                        Icon(
                            imageVector = GyroIcons.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.diagnostics_copy_filtered),
                            style = GyroTypography.Caption,
                        )
                    }
                }
            }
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
                        stringResource(R.string.diagnostics_filter_system),
                    ),
                    selectedIndex = filters.indexOf(uiState.filter),
                    onSelect = { idx ->
                        filters.getOrNull(idx)?.let(onFilterSelected)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                val previewText = uiState.filteredLogs.ifBlank {
                    stringResource(
                        if (uiState.filter == DiagnosticLogFilter.SYSTEM) {
                            R.string.diagnostics_system_empty
                        } else {
                            R.string.diagnostics_empty
                        },
                    )
                }
                SelectionContainer {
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
private fun renderBackendLabel(mode: RenderBackendMode): String = when (mode) {
    RenderBackendMode.GPU -> stringResource(R.string.settings_engine_render_backend_gpu)
    RenderBackendMode.GPU_NEXT -> stringResource(R.string.settings_engine_render_backend_gpu_next)
}

@Composable
private fun hwdecLabel(mode: HwdecMode): String = when (mode) {
    HwdecMode.HARDWARE_DIRECT -> stringResource(R.string.settings_hwdec_mediacodec)
    HwdecMode.HARDWARE_COPY -> stringResource(R.string.settings_hwdec_copy)
    HwdecMode.SOFTWARE -> stringResource(R.string.settings_hwdec_sw)
}
