package dev.gyro.feature.remote

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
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
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalFocusManager
import dev.gyro.core.designsystem.component.platform.readPlainText
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroButtonStyle
import dev.gyro.core.designsystem.component.overlay.GyroConfirmDialog
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroSectionHeader
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.settings.GyroSwitchRow
import dev.gyro.core.designsystem.component.control.GyroTextField
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.ui.component.media.localizedMessage
import dev.gyro.core.designsystem.component.platform.rememberLocalNetworkPermissionRunner
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.RemoteSourceHeaders
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.defaultPort
import kotlinx.coroutines.launch

/**
 * Remote server editor page:
 * - New mode's first screen shows the 'LAN devices' manual scan area (empty-state entry, no auto-scan), clipboard URL smart sniffing and an expanded manual form;
 * - The card uses a dropdown to switch `SMB` / `WebDAV` / `OpenList` and shows the current type description; in edit mode the protocol is read-only, use 'Add server' to change it;
 * - Port moved out so it no longer crowds advanced options; advanced options only hold low-frequency parameters such as share/domain or custom request headers;
 * - Delete is unified in a red top-bar icon (with confirmation dialog) and not repeated at the end of the form.
 */
@Composable
fun RemoteSourceEditorScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onSavedAndBrowse: ((String) -> Unit)? = null,
    onDeleted: () -> Unit = onBack,
    onOpenExistingSource: ((String) -> Unit)? = null,
    viewModel: RemoteSourceEditorViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val clipboard = LocalClipboard.current

    val localNetworkDeniedMsg = stringResource(R.string.remote_local_network_permission_required)
    val withLocalNetworkPermission = rememberLocalNetworkPermissionRunner()
    var showDeleteConfirm by remember { mutableStateOf(false) }

    // Unified post-save finish: if new and the test passed, 'Save and browse', otherwise go back.
    // Shared by the save button and the 'duplicate address' confirmation dialog; force = true means the user confirmed to save anyway.
    val saveAndNavigate: (Boolean) -> Unit = { force ->
        scope.launch {
            val savedId = viewModel.saveAndGetId(force = force)
            if (savedId != null) {
                val goBrowse = state.isNew && state.testSucceeded && onSavedAndBrowse != null
                if (goBrowse) {
                    onSavedAndBrowse.invoke(savedId)
                } else {
                    onBack()
                }
            }
        }
    }

    var clipboardServerUrl by remember(state.isNew) { mutableStateOf<String?>(null) }

    LaunchedEffect(state.isNew) {
        if (state.isNew) {
            // Clipboard sniffing only; LAN scanning is not started automatically, triggered manually by the 'Scan LAN' button
            clipboardServerUrl = RemoteSourceEditorViewModel.extractClipboardServerUrl(
                clipboard.readPlainText(),
            )
        }
    }

    val form = state.form

    // Focus the username automatically when anonymous is switched off, saving a manual tap
    val usernameFocusRequester = remember { FocusRequester() }
    var focusUsernameWhenShown by remember { mutableStateOf(false) }
    LaunchedEffect(focusUsernameWhenShown, form.isAnonymous) {
        if (focusUsernameWhenShown && !form.isAnonymous) {
            focusUsernameWhenShown = false
            runCatching { usernameFocusRequester.requestFocus() }
        }
    }

    val hostError = state.hasInputError && form.host.isBlank()
    val usernameError = state.hasInputError && !form.isAnonymous && form.username.isBlank()
    val portErrorText = if (!RemoteSourceForm.isPortValid(form.port)) {
        stringResource(R.string.remote_port_invalid)
    } else {
        null
    }
    // Connection test error copy: shared by the status card and the 'save anyway after failed test' confirmation dialog
    val testErrorText: String? = state.testError?.let { error ->
        when (error) {
            is RemoteTestError.HeaderFormat -> when (error.error) {
                RemoteSourceHeaders.HeaderError.FORMAT ->
                    stringResource(R.string.remote_header_error_format)
                RemoteSourceHeaders.HeaderError.CONTAINS_COMMA ->
                    stringResource(R.string.remote_header_error_comma)
            }
            is RemoteTestError.Remote -> error.error.localizedMessage()
            is RemoteTestError.PermissionDenied -> error.message
        }
    }

    val expectedDefaultPort = when (form.type) {
        RemoteSourceType.SMB -> 445
        RemoteSourceType.WEBDAV -> if (form.useTls) 443 else 80
        RemoteSourceType.OPENLIST -> if (form.useTls) 443 else 5244
    }
    val hasAdvancedContent = when (form.type) {
        RemoteSourceType.SMB -> form.share.isNotBlank() || form.domain.isNotBlank()
        RemoteSourceType.WEBDAV -> form.customHeaders.isNotBlank()
        RemoteSourceType.OPENLIST -> false
    }
    var advancedExpanded by remember(state.isNew) { mutableStateOf(false) }
    LaunchedEffect(hasAdvancedContent) {
        if (hasAdvancedContent) advancedExpanded = true
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.SettingsFormMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = if (state.isNew) {
                    stringResource(R.string.remote_editor_new_title)
                } else {
                    form.name.ifBlank { form.host.ifBlank { stringResource(R.string.remote_sources_title) } }
                },
                onBack = onBack,
                actions = {
                    if (!state.isNew) {
                        GyroFloatingTopBarActionButton(
                            onClick = { showDeleteConfirm = true },
                            icon = GyroIcons.Delete,
                            contentDescription = stringResource(R.string.remote_delete),
                            tint = GyroColors.Error,
                        )
                    }
                },
            )
        },
        content = { contentPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 1. Top of the first screen in new mode: LAN device scan and one-tap clipboard fill (without collapsing the form below)
                if (state.isNew) {
                    DiscoveryDevicesSection(
                        state = state,
                        selectedHost = form.host,
                        selectedPort = form.port.toIntOrNull(),
                        selectedType = form.type,
                        onRescanClick = {
                            focusManager.clearFocus()
                            if (!state.isDiscoveringSmb) {
                                withLocalNetworkPermission(
                                    onGranted = { viewModel.discoverSmbHosts() },
                                    onDenied = { viewModel.onSmbDiscoveryError(localNetworkDeniedMsg) },
                                )
                            }
                        },
                        onSelectHost = { host ->
                            focusManager.clearFocus()
                            viewModel.applyDiscoveredSmbHost(host)
                        },
                        onOpenExistingSource = onOpenExistingSource,
                    )

                    val detectedUrl = clipboardServerUrl
                    if (detectedUrl != null && form.host.isBlank()) {
                        ClipboardServerSuggestionCard(
                            url = detectedUrl,
                            onApply = {
                                focusManager.clearFocus()
                                viewModel.applyServerUrl(detectedUrl)
                            },
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Column {
                            GyroSectionHeader(title = stringResource(R.string.remote_section_connection))
                            GyroSettingsGroup {
                                if (state.isNew) {
                                    ProtocolDropdownSelector(
                                        selectedType = form.type,
                                        onSelectType = { type ->
                                            focusManager.clearFocus()
                                            viewModel.updateType(type)
                                        },
                                    )
                                    GyroGroupDivider(insetStart = 16.dp)
                                } else {
                                    ProtocolReadOnlyRow(type = form.type)
                                    GyroGroupDivider(insetStart = 16.dp)
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    val hostIsLastMainField =
                                        form.type == RemoteSourceType.SMB &&
                                            form.isAnonymous &&
                                            !advancedExpanded
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        EditorField(
                                            state = viewModel.fields.host,
                                            label = stringResource(R.string.remote_host_label),
                                            placeholder = stringResource(R.string.remote_host_placeholder),
                                            isError = hostError,
                                            keyboardType = KeyboardType.Uri,
                                            imeAction = ImeAction.Next,
                                            modifier = Modifier.weight(2.25f),
                                            onFocusLost = viewModel::parseHostAddress,
                                        )
                                        EditorField(
                                            state = viewModel.fields.port,
                                            inputTransformation = InputTransformation {
                                                val digitsOnly = asCharSequence().filter(Char::isDigit).toString()
                                                if (digitsOnly.length != length) {
                                                    replace(0, length, digitsOnly)
                                                }
                                            },
                                            label = stringResource(R.string.remote_port_label),
                                            placeholder = expectedDefaultPort.toString(),
                                            keyboardType = KeyboardType.Number,
                                            imeAction = ImeAction.Next,
                                            errorText = portErrorText,
                                            // The port field is already narrow (host/port share a row 2.25:1); a clear button would squeeze out three digits;
                                            // Backspace is enough for a numeric field, giving the width back to the content
                                            showClearButton = false,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    Text(
                                        text = stringResource(R.string.remote_host_parse_hint),
                                        fontSize = 11.5.sp,
                                        color = GyroColors.TextMuted,
                                        modifier = Modifier.padding(start = 2.dp),
                                    )
                                    if (form.type == RemoteSourceType.WEBDAV || form.type == RemoteSourceType.OPENLIST) {
                                        EditorField(
                                            state = viewModel.fields.basePath,
                                            label = stringResource(R.string.remote_base_path_label),
                                            placeholder = stringResource(
                                                if (form.type == RemoteSourceType.OPENLIST) {
                                                    R.string.remote_base_path_placeholder_openlist
                                                } else {
                                                    R.string.remote_base_path_placeholder_webdav
                                                },
                                            ),
                                            imeAction = ImeAction.Next,
                                        )
                                    }
                                    EditorField(
                                        state = viewModel.fields.name,
                                        label = stringResource(R.string.remote_name_label),
                                        placeholder = stringResource(R.string.remote_name_optional_placeholder),
                                        imeAction = if (hostIsLastMainField) ImeAction.Done else ImeAction.Next,
                                    )
                                    if (hostError) {
                                        Text(
                                            text = stringResource(R.string.remote_input_required),
                                            fontSize = 12.sp,
                                            color = GyroColors.Error,
                                        )
                                    }
                                }
                            }
                        }

                        Column {
                            GyroSectionHeader(title = stringResource(R.string.remote_section_auth))
                            GyroSettingsGroup {
                                GyroSwitchRow(
                                    title = stringResource(R.string.remote_anonymous_label),
                                    checked = form.isAnonymous,
                                    onCheckedChange = { checked ->
                                        focusManager.clearFocus()
                                        viewModel.updateForm { it.copy(isAnonymous = checked) }
                                        if (!checked) focusUsernameWhenShown = true
                                    },
                                )
                                if (!form.isAnonymous) {
                                    GyroGroupDivider()
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 14.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        EditorField(
                                            state = viewModel.fields.username,
                                            label = stringResource(R.string.remote_username_label),
                                            isError = usernameError,
                                            contentType = ContentType.Username,
                                            focusRequester = usernameFocusRequester,
                                        )
                                        PasswordFieldSection(
                                            passwordState = form.passwordState,
                                            passwordTextState = viewModel.fields.password,
                                            canRestoreSavedPassword = state.canRestoreSavedPassword,
                                            imeAction = if (advancedExpanded) ImeAction.Next else ImeAction.Done,
                                            onBeginEditing = viewModel::beginEditingPassword,
                                            onRestoreSaved = {
                                                focusManager.clearFocus()
                                                viewModel.restoreExistingPassword()
                                            },
                                        )
                                        if (usernameError) {
                                            Text(
                                                text = stringResource(R.string.remote_input_required),
                                                fontSize = 12.sp,
                                                color = GyroColors.Error,
                                            )
                                        }
                                    }
                                }
                                if (form.type == RemoteSourceType.WEBDAV || form.type == RemoteSourceType.OPENLIST) {
                                    GyroGroupDivider()
                                    GyroSwitchRow(
                                        title = stringResource(R.string.remote_use_tls_label),
                                        checked = form.useTls,
                                        onCheckedChange = { checked ->
                                            focusManager.clearFocus()
                                            viewModel.updateUseTls(checked)
                                        },
                                    )
                                    if (form.useTls) {
                                        GyroGroupDivider(insetStart = 16.dp)
                                        GyroSwitchRow(
                                            title = stringResource(R.string.remote_allow_self_signed_label),
                                            checked = form.allowSelfSignedTls,
                                            onCheckedChange = { checked ->
                                                if (form.type == RemoteSourceType.OPENLIST) {
                                                    viewModel.updateOpenListParams { it.copy(allowSelfSignedTls = checked) }
                                                } else {
                                                    viewModel.updateWebDavParams { it.copy(allowSelfSignedTls = checked) }
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        Column {
                            val advancedChevronRotation by animateFloatAsState(
                                targetValue = if (advancedExpanded) 90f else 0f,
                                animationSpec = tween(durationMillis = 180),
                                label = "AdvancedChevronRotation",
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .padding(horizontal = 16.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        focusManager.clearFocus()
                                        advancedExpanded = !advancedExpanded
                                    }
                                    .padding(horizontal = 4.dp, vertical = 4.dp),
                            ) {
                                Icon(
                                    imageVector = GyroIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = GyroColors.Primary,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .rotate(advancedChevronRotation),
                                )
                                Text(
                                    text = stringResource(R.string.remote_advanced_options),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = GyroColors.Primary,
                                )
                            }
                            AnimatedVisibility(visible = advancedExpanded) {
                                GyroSettingsGroup(modifier = Modifier.padding(top = 6.dp)) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 14.dp),
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        // Exhaustive when: adding a protocol type forces completing the advanced option fields here instead of silently taking a wrong branch
                                        when (form.type) {
                                            RemoteSourceType.SMB -> {
                                                EditorField(
                                                    state = viewModel.fields.share,
                                                    label = stringResource(R.string.remote_share_label),
                                                    placeholder = stringResource(R.string.remote_share_optional_placeholder),
                                                )
                                                EditorField(
                                                    state = viewModel.fields.domain,
                                                    label = stringResource(R.string.remote_domain_label),
                                                    imeAction = ImeAction.Done,
                                                )
                                            }
                                            RemoteSourceType.WEBDAV -> {
                                                GyroTextField(
                                                    state = viewModel.fields.customHeaders,
                                                    label = stringResource(R.string.remote_custom_headers_label),
                                                    placeholder = stringResource(R.string.remote_headers_placeholder),
                                                    singleLine = false,
                                                    minLines = 2,
                                                    maxLines = 4,
                                                )
                                                Text(
                                                    text = stringResource(R.string.remote_custom_headers_hint),
                                                    fontSize = 11.5.sp,
                                                    color = GyroColors.TextMuted,
                                                    modifier = Modifier.padding(start = 2.dp),
                                                )
                                            }
                                            RemoteSourceType.OPENLIST -> Unit
                                        }
                                    }
                                }
                            }
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TestStatusCard(
                                isTesting = state.isTesting,
                                localizedError = testErrorText,
                                succeeded = state.testSucceeded,
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                GyroButton(
                                    text = stringResource(R.string.remote_test_connection),
                                    onClick = {
                                        focusManager.clearFocus()
                                        withLocalNetworkPermission(
                                            onGranted = { viewModel.testConnection() },
                                            onDenied = { viewModel.onTestError(localNetworkDeniedMsg) },
                                        )
                                    },
                                    style = GyroButtonStyle.Outlined,
                                    enabled = !state.isTesting && !state.isSaving,
                                    modifier = Modifier.weight(1f),
                                )
                                val saveAndBrowse = state.isNew && state.testSucceeded && onSavedAndBrowse != null
                                GyroButton(
                                    text = stringResource(
                                        if (saveAndBrowse) R.string.remote_save_and_browse else R.string.remote_save,
                                    ),
                                    onClick = {
                                        focusManager.clearFocus()
                                        // The save flow includes an automatic test and needs local network permission; if denied, 'Save anyway' confirmation still allows saving
                                        withLocalNetworkPermission(
                                            onGranted = { saveAndNavigate(false) },
                                            onDenied = {
                                                viewModel.onTestError(localNetworkDeniedMsg)
                                                viewModel.markTestFailurePending()
                                            },
                                        )
                                    },
                                    style = GyroButtonStyle.Primary,
                                    enabled = !state.isTesting && !state.isSaving,
                                    modifier = Modifier.weight(1.25f),
                                )
                            }
                        }

                    }

                    // Delete entry is unified in the top bar (red icon + confirmation dialog), not repeated at the end of the form
                    Spacer(Modifier.height(16.dp))
                }
            },
    )

    if (showDeleteConfirm) {
        GyroConfirmDialog(
            title = stringResource(R.string.remote_delete_confirm_title),
            message = stringResource(
                R.string.remote_delete_confirm_message,
                form.name.ifBlank { form.host },
            ),
            confirmText = stringResource(R.string.remote_delete),
            onConfirm = {
                showDeleteConfirm = false
                scope.launch {
                    viewModel.delete()
                    onDeleted()
                }
            },
            onDismiss = { showDeleteConfirm = false },
            isDestructive = true,
        )
    }

    // Address duplicates an existing server: confirm still saves, cancel returns to the form to adjust (change address or use the existing entry)
    if (state.pendingDuplicate) {
        GyroConfirmDialog(
            title = stringResource(R.string.remote_duplicate_title),
            message = stringResource(
                R.string.remote_duplicate_message,
                form.host.trim(),
                form.port.trim().toIntOrNull() ?: form.type.defaultPort,
            ),
            confirmText = stringResource(R.string.remote_save_anyway),
            onConfirm = { saveAndNavigate(true) },
            onDismiss = { viewModel.dismissSaveConfirm() },
        )
    }

    // Connection test failed (or local network permission denied): by default suggest fixing connectivity first; 'Save anyway' stays for offline setup
    if (state.pendingTestFailure) {
        GyroConfirmDialog(
            title = stringResource(R.string.remote_test_fail_save_title),
            message = stringResource(R.string.remote_test_fail_save_message, testErrorText.orEmpty()),
            confirmText = stringResource(R.string.remote_save_anyway),
            onConfirm = { saveAndNavigate(true) },
            onDismiss = { viewModel.dismissSaveConfirm() },
        )
    }
}
