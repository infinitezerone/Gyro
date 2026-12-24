package dev.gyro.feature.settings.mpv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import dev.gyro.core.designsystem.component.setPlainText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.gyro.core.model.MpvConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import dev.gyro.core.designsystem.component.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.SnackbarKind
import dev.gyro.core.designsystem.component.showTransient
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroConfirmDialog
import dev.gyro.core.designsystem.component.GyroAlertDialog
import dev.gyro.core.designsystem.component.GyroButton
import dev.gyro.core.designsystem.component.GyroButtonStyle
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.theme.GyroColors
import kotlinx.coroutines.launch
import dev.gyro.core.designsystem.icon.GyroIcons

@Composable
fun MpvConfigEditorScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: MpvConfigEditorViewModel = viewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = LocalSnackbarHostState.current
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    val resources = LocalResources.current

    // Listen to user message events
    LaunchedEffect(uiState.userMessageRes, uiState.errorMessage) {
        uiState.userMessageRes?.let { resId ->
            snackbarHostState.showTransient(resources.getString(resId), SnackbarKind.CONFIRM)
            viewModel.dismissMessage()
        }
        uiState.errorMessage?.let { error ->
            snackbarHostState.showTransient(error, SnackbarKind.ERROR)
            viewModel.dismissMessage()
        }
    }

    // Intercept back gesture if dirty
    BackHandler(enabled = uiState.isModified) {
        viewModel.showDiscardConfirmation(true)
    }

    MpvConfigEditorContent(
        uiState = uiState,
        snackbarHostState = snackbarHostState,
        onBack = {
            if (uiState.isModified) {
                viewModel.showDiscardConfirmation(true)
            } else {
                onBack()
            }
        },
        onContentChange = viewModel::updateContent,
        onSave = viewModel::saveConfig,
        onReset = { viewModel.showResetConfirmation(true) },
        onCopy = {
            coroutineScope.launch {
                clipboard.setPlainText(uiState.content, label = "mpv.conf")
                snackbarHostState.showTransient(
                    resources.getString(R.string.mpv_config_copied_toast),
                    SnackbarKind.CONFIRM,
                )
            }
        },
        onHelp = { viewModel.showHelp(true) },
        onInsertPreset = {},
        onConfirmReset = viewModel::resetToDefault,
        onDismissResetDialog = { viewModel.showResetConfirmation(false) },
        onConfirmDiscard = {
            viewModel.showDiscardConfirmation(false)
            onBack()
        },
        onDismissDiscardDialog = { viewModel.showDiscardConfirmation(false) },
        onDismissHelpDialog = { viewModel.showHelp(false) },
        modifier = modifier
    )
}

@Composable
fun MpvConfigEditorContent(
    uiState: MpvConfigEditorUiState,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onContentChange: (String) -> Unit,
    onSave: () -> Unit,
    onReset: () -> Unit,
    onCopy: () -> Unit,
    onHelp: () -> Unit,
    onInsertPreset: (String) -> Unit,
    onConfirmReset: () -> Unit,
    onDismissResetDialog: () -> Unit,
    onConfirmDiscard: () -> Unit,
    onDismissDiscardDialog: () -> Unit,
    onDismissHelpDialog: () -> Unit,
    modifier: Modifier = Modifier
) {
    val textFieldState = rememberTextFieldState(initialText = uiState.content)
    var lastSyncedContent by remember { mutableStateOf(uiState.content) }
    val editorScrollState = rememberScrollState()
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    val textMeasurer = rememberTextMeasurer()

    // Sync external content changes (initial IO load, reset, or test updates) without clobbering
    // the user's cursor during local typing echoes.
    LaunchedEffect(uiState.content) {
        if (uiState.content != lastSyncedContent) {
            lastSyncedContent = uiState.content
            if (textFieldState.text.toString() != uiState.content) {
                textFieldState.setTextAndPlaceCursorAtEnd(uiState.content)
            }
        }
    }

    // Push user edits (typing, undo, redo, cursor preset insert) back to the ViewModel.
    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }
            .distinctUntilChanged()
            .collect { currentText ->
                if (currentText != lastSyncedContent) {
                    lastSyncedContent = currentText
                    onContentChange(currentText)
                }
            }
    }

    // Single-pass parse: immediate for normal configs, debounced for huge payloads.
    val syncParseResult = remember(uiState.content) {
        if (uiState.content.length <= MAX_HIGHLIGHT_CHARS) {
            MpvConfig.parseDetailed(uiState.content)
        } else {
            null
        }
    }
    val asyncParseResult by produceState<MpvConfig.Companion.ParseResult?>(
        initialValue = null,
        key1 = uiState.content,
    ) {
        if (syncParseResult == null) {
            delay(180L)
            value = MpvConfig.parseDetailed(uiState.content)
        }
    }
    val parseResult = syncParseResult ?: asyncParseResult ?: MpvConfig.Companion.ParseResult(emptyMap())

    val highlightPalette = MpvHighlightPalette(
        comment = GyroColors.TextMuted,
        section = GyroColors.AccentOrange,
        key = GyroColors.PrimaryLight,
        overridingKey = GyroColors.AccentOrange,
        protectedKey = GyroColors.Error,
        operator = GyroColors.TextMuted,
        quotedValue = GyroColors.TextSecondary,
    )
    val outputTransformation = remember(highlightPalette) {
        MpvConfigOutputTransformation(highlightPalette)
    }

    GyroFloatingPageScaffold(
        modifier = modifier
            .fillMaxSize()
            .imePadding(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.SettingsFormMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.mpv_config_title),
                onBack = onBack,
                titleTrailing = {
                    if (uiState.isModified) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = CircleShape,
                            color = GyroColors.AccentOrange.copy(alpha = 0.2f),
                        ) {
                            Text(
                                text = stringResource(R.string.mpv_config_unsaved),
                                color = GyroColors.AccentOrange,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                },
                actions = {
                    GyroFloatingTopBarActionButton(
                        onClick = onCopy,
                        icon = GyroIcons.ContentCopy,
                        contentDescription = stringResource(R.string.mpv_config_copy),
                    )
                    GyroFloatingTopBarActionButton(
                        onClick = onReset,
                        icon = GyroIcons.RestartAlt,
                        contentDescription = stringResource(R.string.mpv_config_reset_default),
                    )
                    GyroFloatingTopBarActionButton(
                        onClick = onHelp,
                        icon = GyroIcons.Help,
                        contentDescription = stringResource(R.string.mpv_config_help_title),
                    )
                },
            )
        },
        floatingActionButton = {
            GyroButton(
                text = stringResource(R.string.mpv_config_save),
                onClick = onSave,
                style = if (uiState.isModified) GyroButtonStyle.Primary else GyroButtonStyle.Tonal,
                icon = if (uiState.isSaving) null else GyroIcons.Save,
                enabled = !uiState.isSaving,
            )
        }
    ) { contentPadding ->
        val layoutDirection = LocalLayoutDirection.current
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = contentPadding.calculateStartPadding(layoutDirection) + 16.dp,
                    end = contentPadding.calculateEndPadding(layoutDirection) + 16.dp,
                    top = contentPadding.calculateTopPadding(),
                    bottom = contentPadding.calculateBottomPadding() + 60.dp,
                )
        ) {
            // Quick Presets Row (Pure floating style)
            Text(
                text = stringResource(R.string.mpv_config_quick_presets),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = GyroColors.TextSecondary,
                modifier = Modifier.padding(bottom = 6.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MPV_QUICK_PRESETS.forEach { preset ->
                    SuggestionChip(
                        onClick = {
                            if (!uiState.isLoading) {
                                textFieldState.insertSnippetAtCursor(preset.snippet)
                                onInsertPreset(preset.snippet)
                            }
                        },
                        label = {
                            Text(
                                text = preset.label,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                color = GyroColors.PrimaryLight
                            )
                        },
                        icon = {
                            Icon(
                                imageVector = GyroIcons.Add,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = GyroColors.PrimaryLight
                            )
                        },
                        colors = SuggestionChipDefaults.suggestionChipColors(
                            containerColor = GyroColors.SurfaceVariant.copy(alpha = 0.5f)
                        ),
                        border = SuggestionChipDefaults.suggestionChipBorder(
                            enabled = true,
                            borderColor = GyroColors.PrimaryLight.copy(alpha = 0.25f)
                        ),
                        shape = RoundedCornerShape(8.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Monospace Editor Area with synchronized line numbers and OutputTransformation syntax colors
            val borderColor = if (isFocused) {
                GyroColors.Primary.copy(alpha = 0.6f)
            } else {
                GyroColors.SurfaceVariant
            }
            if (uiState.isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = GyroColors.PrimaryLight)
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .border(width = 1.dp, color = borderColor, shape = RoundedCornerShape(12.dp))
                        .onPreviewKeyEvent { keyEvent ->
                            val isSaveShortcut = keyEvent.type == KeyEventType.KeyDown &&
                                (keyEvent.isCtrlPressed || keyEvent.isMetaPressed) &&
                                keyEvent.key == Key.S
                            if (isSaveShortcut && !uiState.isSaving) {
                                onSave()
                                true
                            } else {
                                false
                            }
                        }
                        .padding(vertical = 10.dp),
                ) {
                    EditorLineNumberGutter(
                        textLayoutResult = textLayoutResult,
                        scrollOffsetPx = editorScrollState.value,
                        logicalLineCount = uiState.lineCount,
                        textMeasurer = textMeasurer,
                        lineNumberColor = GyroColors.TextMuted,
                        dividerColor = GyroColors.SurfaceVariant.copy(alpha = 0.7f),
                    )
                    BasicTextField(
                        state = textFieldState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(horizontal = 10.dp),
                        textStyle = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.5.sp,
                            lineHeight = 20.sp,
                            color = GyroColors.TextPrimary,
                        ),
                        lineLimits = TextFieldLineLimits.MultiLine(),
                        outputTransformation = outputTransformation,
                        cursorBrush = SolidColor(GyroColors.PrimaryLight),
                        interactionSource = interactionSource,
                        scrollState = editorScrollState,
                        onTextLayout = { getResult -> textLayoutResult = getResult() },
                        decorator = { innerTextField ->
                            Box(modifier = Modifier.fillMaxSize()) {
                                if (textFieldState.text.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.mpv_config_hint),
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 13.sp,
                                        lineHeight = 20.sp,
                                        color = GyroColors.TextMuted,
                                    )
                                }
                                innerTextField()
                            }
                        },
                    )
                }
            }

            val ignoredProtected = parseResult.ignoredProtectedKeys
            val overridingUi = parseResult.overridingUiKeys
            val skippedSections = parseResult.skippedSections
            val repeatedListKeys = parseResult.repeatedListKeys
            if (
                ignoredProtected.isNotEmpty() ||
                overridingUi.isNotEmpty() ||
                skippedSections.isNotEmpty() ||
                repeatedListKeys.isNotEmpty()
            ) {
                Spacer(modifier = Modifier.height(6.dp))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (ignoredProtected.isNotEmpty()) {
                        Text(
                            text = stringResource(
                                R.string.mpv_config_editor_ignored_fmt,
                                ignoredProtected.joinToString(", "),
                            ),
                            fontSize = 12.sp,
                            color = GyroColors.Error,
                        )
                    }
                    if (skippedSections.isNotEmpty()) {
                        Text(
                            text = stringResource(
                                R.string.mpv_config_editor_sections_fmt,
                                skippedSections.joinToString(", "),
                            ),
                            fontSize = 12.sp,
                            color = GyroColors.AccentOrange,
                        )
                    }
                    if (repeatedListKeys.isNotEmpty()) {
                        Text(
                            text = stringResource(
                                R.string.mpv_config_editor_repeated_list_fmt,
                                repeatedListKeys.joinToString(", "),
                            ),
                            fontSize = 12.sp,
                            color = GyroColors.AccentOrange,
                        )
                    }
                    if (overridingUi.isNotEmpty()) {
                        Text(
                            text = stringResource(
                                R.string.mpv_config_editor_overriding_fmt,
                                overridingUi.joinToString(", "),
                            ),
                            fontSize = 12.sp,
                            color = GyroColors.TextSecondary,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Footer statistics & native TextFieldState Undo/Redo controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(
                        R.string.mpv_config_stats_format,
                        uiState.lineCount,
                        uiState.charCount
                    ),
                    fontSize = 12.sp,
                    color = GyroColors.TextMuted
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = { textFieldState.undoState.undo() },
                        enabled = !uiState.isLoading && textFieldState.undoState.canUndo,
                    ) {
                        Text(
                            text = stringResource(R.string.mpv_config_undo),
                            fontSize = 12.sp,
                        )
                    }
                    TextButton(
                        onClick = { textFieldState.undoState.redo() },
                        enabled = !uiState.isLoading && textFieldState.undoState.canRedo,
                    ) {
                        Text(
                            text = stringResource(R.string.mpv_config_redo),
                            fontSize = 12.sp,
                        )
                    }
                }
            }
        }
    }

    // Reset Confirmation Dialog
    if (uiState.showResetDialog) {
        GyroConfirmDialog(
            title = stringResource(R.string.mpv_config_reset_dialog_title),
            message = stringResource(R.string.mpv_config_reset_dialog_desc),
            confirmText = stringResource(R.string.action_reset),
            onConfirm = onConfirmReset,
            onDismiss = onDismissResetDialog,
            isDestructive = true,
        )
    }

    // Discard Changes Confirmation Dialog
    if (uiState.showDiscardDialog) {
        GyroConfirmDialog(
            title = stringResource(R.string.mpv_config_discard_dialog_title),
            message = stringResource(R.string.mpv_config_discard_dialog_desc),
            confirmText = stringResource(R.string.mpv_config_action_discard),
            onConfirm = onConfirmDiscard,
            onDismiss = onDismissDiscardDialog,
            isDestructive = true,
        )
    }

    // Configuration Help Dialog
    if (uiState.showHelpDialog) {
        GyroAlertDialog(
            onDismissRequest = onDismissHelpDialog,
            title = {
                Text(
                    text = stringResource(R.string.mpv_config_help_title),
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.mpv_config_help_desc),
                        color = GyroColors.TextSecondary,
                        fontSize = 13.5.sp
                    )
                    Text(
                        text = stringResource(R.string.mpv_config_hint),
                        color = GyroColors.PrimaryLight,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .background(
                                color = GyroColors.Background.copy(alpha = 0.5f),
                                shape = RoundedCornerShape(8.dp)
                            )
                            .padding(8.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissHelpDialog) {
                    Text(
                        text = stringResource(R.string.action_confirm),
                        color = GyroColors.PrimaryLight
                    )
                }
            }
        )
    }
}
