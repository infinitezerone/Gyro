package dev.gyro.feature.settings.mpv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroAlertDialog
import dev.gyro.core.designsystem.component.GyroConfirmDialog
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.SnackbarKind
import dev.gyro.core.designsystem.component.setPlainText
import dev.gyro.core.designsystem.component.showTransient
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.MpvConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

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
        textFieldState = viewModel.contentState,
        onBack = {
            if (uiState.isModified) {
                viewModel.showDiscardConfirmation(true)
            } else {
                onBack()
            }
        },
        onContentChange = {},
        onSave = viewModel::saveConfig,
        onReset = { viewModel.showResetConfirmation(true) },
        onCopy = {
            coroutineScope.launch {
                clipboard.setPlainText(viewModel.contentState.text.toString(), label = "mpv.conf")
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
    modifier: Modifier = Modifier,
    textFieldState: TextFieldState? = null,
) {
    val activeTextFieldState = textFieldState ?: rememberTextFieldState(initialText = uiState.content)
    val editorScrollState = rememberScrollState()
    val interactionSource = remember { MutableInteractionSource() }
    val isFocused by interactionSource.collectIsFocusedAsState()
    val focusRequester = remember { FocusRequester() }
    var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    var showPresetDialog by remember { mutableStateOf(false) }
    val textMeasurer = rememberTextMeasurer(cacheSize = 128)

    // Stateless preview/test fallback: production passes viewModel.contentState directly with zero sync.
    if (textFieldState == null) {
        LaunchedEffect(uiState.content) {
            if (activeTextFieldState.text.toString() != uiState.content) {
                activeTextFieldState.setTextAndPlaceCursorAtEnd(uiState.content)
            }
        }
        LaunchedEffect(activeTextFieldState) {
            snapshotFlow { activeTextFieldState.text.toString() }
                .distinctUntilChanged()
                .collect { currentText ->
                    if (currentText != uiState.content) {
                        onContentChange(currentText)
                    }
                }
        }
    }

    val activeContent by remember(activeTextFieldState, textFieldState, uiState.content) {
        derivedStateOf {
            if (textFieldState != null) activeTextFieldState.text.toString() else uiState.content
        }
    }
    val activeLineCount = remember(activeContent) {
        if (activeContent.isEmpty()) 0 else activeContent.count { it == '\n' } + 1
    }
    val activeCharCount = activeContent.length

    // Single-pass parse + line diagnostics: immediate for normal configs, debounced for huge payloads.
    val syncParseResult = remember(activeContent) {
        if (activeContent.length <= MAX_HIGHLIGHT_CHARS) {
            MpvConfig.parseDetailed(activeContent)
        } else {
            null
        }
    }
    val asyncParseResult by produceState<MpvConfig.Companion.ParseResult?>(
        initialValue = null,
        key1 = activeContent,
    ) {
        if (syncParseResult == null) {
            delay(180L)
            value = MpvConfig.parseDetailed(activeContent)
        }
    }
    val parseResult = syncParseResult ?: asyncParseResult ?: MpvConfig.Companion.ParseResult(emptyMap())

    val activeRejectedKeys = remember(uiState.runtimeRejectedOptions, parseResult.options) {
        uiState.runtimeRejectedOptions
            .asSequence()
            .filter { it.key in parseResult.options }
            .map { it.key }
            .toSet()
    }
    val lineDiagnostics = remember(activeContent, activeRejectedKeys) {
        if (activeContent.length <= MAX_HIGHLIGHT_CHARS) {
            analyzeMpvConfigLines(activeContent, rejectedKeys = activeRejectedKeys)
        } else {
            MpvConfigLineDiagnostics()
        }
    }

    val activeLogicalLine by remember(activeTextFieldState) {
        derivedStateOf {
            activeLogicalLineForOffset(activeTextFieldState.text, activeTextFieldState.selection.end)
        }
    }

    val completionCandidates by remember(activeTextFieldState, isFocused) {
        derivedStateOf {
            if (!isFocused) {
                emptyList()
            } else {
                computeMpvCompletions(activeTextFieldState.text, activeTextFieldState.selection.end)
            }
        }
    }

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
    ) { contentPadding ->
        val layoutDirection = LocalLayoutDirection.current
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    start = contentPadding.calculateStartPadding(layoutDirection) + 16.dp,
                    end = contentPadding.calculateEndPadding(layoutDirection) + 16.dp,
                    top = contentPadding.calculateTopPadding(),
                    bottom = contentPadding.calculateBottomPadding() + 8.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Monospace Editor Area with synchronized line numbers, severity dots, and syntax colors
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
                        logicalLineCount = activeLineCount,
                        textMeasurer = textMeasurer,
                        lineNumberColor = GyroColors.TextMuted,
                        dividerColor = GyroColors.SurfaceVariant.copy(alpha = 0.7f),
                        activeLogicalLine = activeLogicalLine,
                        activeLineColor = GyroColors.PrimaryLight,
                        errorColor = GyroColors.Error,
                        warningColor = GyroColors.AccentOrange,
                        lineSeverities = lineDiagnostics.lineSeverities,
                    )
                    BasicTextField(
                        state = activeTextFieldState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .focusRequester(focusRequester)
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
                                if (activeTextFieldState.text.isEmpty()) {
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

            EditorDiagnosticsPanel(
                parseResult = parseResult,
                lineDiagnostics = lineDiagnostics,
                runtimeRejectedOptions = uiState.runtimeRejectedOptions,
                onJumpToLine = { line ->
                    if (!uiState.isLoading) {
                        activeTextFieldState.moveCursorToLine(line)
                        focusRequester.requestFocus()
                    }
                },
                onCommentProtected = {
                    if (!uiState.isLoading) {
                        activeTextFieldState.commentProtectedLines()
                    }
                },
            )

            EditorCompletionStrip(
                candidates = completionCandidates,
                onSelect = { candidate ->
                    if (!uiState.isLoading) {
                        activeTextFieldState.applyCompletion(candidate)
                    }
                },
            )

            EditorAccessoryBar(
                enabled = !uiState.isLoading,
                canUndo = activeTextFieldState.undoState.canUndo,
                canRedo = activeTextFieldState.undoState.canRedo,
                onToggleComment = { activeTextFieldState.toggleCommentAtSelection() },
                onInsertSymbol = { symbol -> activeTextFieldState.insertTextAtCursor(symbol) },
                onOpenPresets = { showPresetDialog = true },
                onUndo = { activeTextFieldState.undoState.undo() },
                onRedo = { activeTextFieldState.undoState.redo() },
            )

            EditorFooterBar(
                lineCount = activeLineCount,
                charCount = activeCharCount,
                isModified = uiState.isModified,
                isSaving = uiState.isSaving,
                onSave = onSave,
            )
        }
    }

    if (showPresetDialog) {
        EditorPresetDialog(
            onSelectSnippet = { snippet ->
                if (!uiState.isLoading) {
                    activeTextFieldState.insertSnippetAtCursor(snippet)
                    onInsertPreset(snippet)
                }
                showPresetDialog = false
            },
            onDismiss = { showPresetDialog = false },
        )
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
