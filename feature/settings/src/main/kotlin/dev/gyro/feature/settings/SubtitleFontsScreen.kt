package dev.gyro.feature.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffoldDefaults
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenu
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenuItem
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBarActionButton
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import dev.gyro.core.designsystem.component.control.GyroSearchBar
import dev.gyro.core.designsystem.component.overlay.GyroConfirmDialog
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.chrome.GyroSortFieldOption
import dev.gyro.core.designsystem.component.chrome.GyroSortMenu
import dev.gyro.core.designsystem.component.chrome.GyroSortPill
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroShapes
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.MAX_SUBTITLE_FONT_IMPORT_FILES
import dev.gyro.core.model.SubtitleFont
import dev.gyro.core.model.SubtitleFontFolderScan
import dev.gyro.core.model.SubtitleFontImportResult
import dev.gyro.core.model.subtitleFontDisplayName
import dev.gyro.core.model.subtitleFontFormat
import java.io.File
import java.util.Locale
import kotlinx.coroutines.launch

private enum class FontSortField {
    NAME,
    SIZE;

    fun defaultAscending(): Boolean = this == NAME
}

private data class SubtitleFontSortOrder(
    val field: FontSortField = FontSortField.NAME,
    val isAscending: Boolean = true,
) {
    fun selectField(newField: FontSortField): SubtitleFontSortOrder =
        if (newField == field) {
            toggleDirection()
        } else {
            SubtitleFontSortOrder(field = newField, isAscending = newField.defaultAscending())
        }

    fun toggleDirection(): SubtitleFontSortOrder = copy(isAscending = !isAscending)

    fun toSettingsValue(): String = "${field.name}_${if (isAscending) "ASC" else "DESC"}"

    companion object {
        fun fromSettingsValue(raw: String): SubtitleFontSortOrder {
            val suffixAsc = raw.endsWith("_ASC")
            val suffixDesc = raw.endsWith("_DESC")
            if (!suffixAsc && !suffixDesc) return SubtitleFontSortOrder()
            val fieldName = if (suffixAsc) raw.removeSuffix("_ASC") else raw.removeSuffix("_DESC")
            val parsedField = FontSortField.entries.firstOrNull { it.name == fieldName }
                ?: return SubtitleFontSortOrder()
            return SubtitleFontSortOrder(field = parsedField, isAscending = suffixAsc)
        }
    }
}

/**
 * Standalone management page for custom subtitle fonts.
 *
 * After raising the folder import font limit to 200, the bottom sheet (280dp, only per-item delete and clear all)
 * could no longer hold this scale: no search, sorting or total size. This elevates management to a full page, and the import entry
 * moves here from the subtitle settings page.
 */
@Composable
fun SubtitleFontsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fonts by viewModel.subtitleFonts.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val sortOrder = remember(settings.subtitleFontsSortOrder) {
        SubtitleFontSortOrder.fromSettingsValue(settings.subtitleFontsSortOrder)
    }
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = LocalSnackbarHostState.current

    val showImportNotice: (SubtitleFontImportResult) -> Unit = { result ->
        val skippedOrFailed = result.skippedCount + result.failedCount
        val message = when {
            result.importedCount > 0 && skippedOrFailed > 0 -> resources.getString(
                R.string.sub_fonts_import_partial_fmt,
                result.importedCount,
                skippedOrFailed,
            )
            result.importedCount > 0 -> resources.getString(
                R.string.sub_fonts_import_success_fmt,
                result.importedCount,
            )
            else -> resources.getString(R.string.sub_fonts_import_none)
        }
        scope.launch { snackbarHostState.showTransient(message) }
    }

    val fontFilesLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            scope.launch { showImportNotice(viewModel.importSubtitleFonts(uris)) }
        }
    }

    var pendingFolderImport by remember { mutableStateOf<Pair<Uri, SubtitleFontFolderScan>?>(null) }
    val fontFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri: Uri? ->
        if (treeUri != null) {
            scope.launch {
                val scan = viewModel.scanSubtitleFontFolder(treeUri)
                if (scan.isEmpty) {
                    snackbarHostState.showTransient(
                        resources.getString(R.string.sub_fonts_folder_scan_empty),
                    )
                } else {
                    pendingFolderImport = treeUri to scan
                }
            }
        }
    }

    var searching by remember { mutableStateOf(false) }
    val queryState = rememberTextFieldState()
    val query = queryState.text.toString()
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var importMenuExpanded by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val visibleFonts = remember(fonts, query, sortOrder) {
        val filtered = if (query.isBlank()) {
            fonts
        } else {
            fonts.filter { it.fileName.contains(query.trim(), ignoreCase = true) }
        }
        val comparator = when (sortOrder.field) {
            FontSortField.NAME -> compareBy<SubtitleFont> { it.fileName.lowercase(Locale.ROOT) }
            FontSortField.SIZE -> compareBy { it.sizeBytes }
        }
        if (sortOrder.isAscending) filtered.sortedWith(comparator) else filtered.sortedWith(comparator.reversed())
    }
    val totalBytes = remember(fonts) { fonts.sumOf { it.sizeBytes } }
    val searchFocusRequester = remember { FocusRequester() }
    LaunchedEffect(searching) {
        if (searching) searchFocusRequester.requestFocus()
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.SettingsFormMaxWidth,
        topBar = {
            if (searching) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBarsIgnoringVisibility)
                        .height(GyroFloatingPageScaffoldDefaults.TopBarHeight)
                        .padding(horizontal = GyroDimens.ContentInset),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
                ) {
                    GyroFloatingTopBarActionButton(
                        onClick = {
                            searching = false
                            queryState.clearText()
                        },
                        icon = GyroIcons.Back,
                        contentDescription = stringResource(R.string.cd_close_search),
                    )
                    GyroSearchBar(
                        state = queryState,
                        placeholder = stringResource(R.string.sub_fonts_search_hint),
                        focusRequester = searchFocusRequester,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                GyroFloatingTopBar(
                    title = stringResource(R.string.sub_fonts_title),
                    onBack = onBack,
                    actions = {
                        // Destructive actions go in top-bar icons (like HistoryScreen), not crowded next to the bottom-right FAB.
                        if (fonts.isNotEmpty()) {
                            GyroFloatingTopBarActionButton(
                                onClick = { showClearConfirm = true },
                                icon = GyroIcons.Delete,
                                contentDescription = stringResource(R.string.sub_fonts_clear_all),
                            )
                        }
                        GyroFloatingTopBarActionButton(
                            onClick = { searching = true },
                            icon = GyroIcons.Search,
                            contentDescription = stringResource(R.string.action_search),
                        )
                    },
                )
            }
        },
        floatingActionButton = {
            Box {
                GyroButton(
                    text = stringResource(R.string.sub_fonts_import_action),
                    icon = GyroIcons.Add,
                    onClick = { importMenuExpanded = true },
                )
                GyroFloatingMenu(
                    expanded = importMenuExpanded,
                    onDismissRequest = { importMenuExpanded = false },
                ) {
                    GyroFloatingMenuItem(
                        label = stringResource(R.string.sub_fonts_import_files),
                        leadingIcon = GyroIcons.Add,
                        onClick = {
                            importMenuExpanded = false
                            fontFilesLauncher.launch(arrayOf("*/*"))
                        },
                    )
                    GyroFloatingMenuItem(
                        label = stringResource(R.string.sub_fonts_import_folder),
                        leadingIcon = GyroIcons.FolderOpen,
                        onClick = {
                            importMenuExpanded = false
                            fontFolderLauncher.launch(null)
                        },
                    )
                }
            }
        },
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
        ) {
            item {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
                ) {
                    if (fonts.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = GyroDimens.ContentInset),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.sub_fonts_summary_fmt,
                                    fonts.size,
                                    formatFontFileSize(totalBytes),
                                ),
                                style = GyroTypography.Subtitle,
                                color = GyroColors.TextSecondary,
                                modifier = Modifier.weight(1f),
                            )
                            if (fonts.size > 1) {
                                Box {
                                    GyroSortPill(onClick = { sortMenuExpanded = true })
                                    GyroSortMenu(
                                        expanded = sortMenuExpanded,
                                        options = listOf(
                                            GyroSortFieldOption(
                                                FontSortField.NAME,
                                                stringResource(R.string.sub_fonts_sort_name),
                                            ),
                                            GyroSortFieldOption(
                                                FontSortField.SIZE,
                                                stringResource(R.string.sub_fonts_sort_size),
                                            ),
                                        ),
                                        currentField = sortOrder.field,
                                        isAscending = sortOrder.isAscending,
                                        onSelectField = { field ->
                                            viewModel.setSubtitleFontsSortOrder(
                                                sortOrder.selectField(field).toSettingsValue(),
                                            )
                                        },
                                        onToggleDirection = {
                                            viewModel.setSubtitleFontsSortOrder(
                                                sortOrder.toggleDirection().toSettingsValue(),
                                            )
                                        },
                                        onDismissRequest = { sortMenuExpanded = false },
                                    )
                                }
                            }
                        }
                    }

                }
            }

            item {
                if (visibleFonts.isEmpty()) {
                    Text(
                        text = if (fonts.isEmpty()) {
                            stringResource(R.string.sub_fonts_empty_hint)
                        } else {
                            stringResource(R.string.sub_fonts_search_empty)
                        },
                        style = GyroTypography.Body,
                        color = GyroColors.TextSecondary,
                        modifier = Modifier.padding(horizontal = GyroDimens.ContentInset),
                    )
                } else {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        GyroSettingsGroup {
                            visibleFonts.forEachIndexed { index, font ->
                                // Rows render their own sample in the font: in font management 'what it looks like' matters more than the file name.
                                val previewFamily = remember(font.fileName) {
                                    font.absolutePath?.let { path ->
                                        runCatching { FontFamily(Font(File(path))) }.getOrNull()
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = GyroDimens.RowMinHeight)
                                        .padding(start = GyroDimens.ContentInset),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(GyroDimens.FontPreviewTile)
                                            .clip(GyroShapes.Chip)
                                            .background(GyroColors.SurfaceVariant),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = "Aa",
                                            style = GyroTypography.Badge,
                                            fontFamily = previewFamily,
                                            color = GyroColors.TextPrimary,
                                            maxLines = 1,
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(GyroDimens.IconGap))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = subtitleFontDisplayName(font.fileName),
                                            style = GyroTypography.RowTitle,
                                            color = GyroColors.TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = stringResource(
                                                R.string.sub_fonts_meta_fmt,
                                                subtitleFontFormat(font.fileName),
                                                formatFontFileSize(font.sizeBytes),
                                            ),
                                            style = GyroTypography.Subtitle,
                                            color = GyroColors.TextMuted,
                                        )
                                    }
                                    IconButton(onClick = { viewModel.deleteSubtitleFont(font.fileName) }) {
                                        Icon(
                                            imageVector = GyroIcons.Delete,
                                            contentDescription = stringResource(R.string.sub_fonts_delete_cd),
                                            tint = GyroColors.TextSecondary,
                                            modifier = Modifier.size(GyroDimens.IconLeading),
                                        )
                                    }
                                }
                                if (index != visibleFonts.lastIndex) {
                                    GyroGroupDivider(insetStart = GyroDimens.ContentInset)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    pendingFolderImport?.let { (treeUri, scan) ->
        val message = buildString {
            append(
                resources.getString(
                    R.string.sub_fonts_folder_scan_body_fmt,
                    scan.fontCount,
                    scan.otherCount,
                ),
            )
            if (scan.truncated) {
                append('\n')
                append(
                    resources.getString(
                        R.string.sub_fonts_folder_scan_limited_fmt,
                        MAX_SUBTITLE_FONT_IMPORT_FILES,
                    ),
                )
            }
        }
        GyroConfirmDialog(
            title = resources.getString(R.string.sub_fonts_folder_scan_title),
            message = message,
            confirmText = resources.getString(R.string.action_confirm),
            onConfirm = {
                pendingFolderImport = null
                scope.launch { showImportNotice(viewModel.importSubtitleFontsFromFolder(treeUri)) }
            },
            onDismiss = { pendingFolderImport = null },
        )
    }

    if (showClearConfirm) {
        GyroConfirmDialog(
            title = stringResource(R.string.sub_fonts_clear_confirm_title),
            message = stringResource(R.string.sub_fonts_clear_confirm_desc, fonts.size),
            confirmText = stringResource(R.string.sub_fonts_clear_all),
            onConfirm = {
                showClearConfirm = false
                viewModel.clearAllSubtitleFonts()
            },
            onDismiss = { showClearConfirm = false },
            isDestructive = true,
        )
    }
}

internal fun formatFontFileSize(sizeBytes: Long): String {
    val kb = sizeBytes / 1024.0
    return if (kb >= 1024.0) {
        String.format(Locale.US, "%.1f MB", kb / 1024.0)
    } else {
        String.format(Locale.US, "%.0f KB", kb.coerceAtLeast(1.0))
    }
}
