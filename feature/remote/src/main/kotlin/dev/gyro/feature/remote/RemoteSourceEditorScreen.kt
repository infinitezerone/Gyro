package dev.gyro.feature.remote

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroButton
import dev.gyro.core.designsystem.component.GyroButtonStyle
import dev.gyro.core.designsystem.component.GyroConfirmDialog
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.component.GyroTextField
import dev.gyro.core.designsystem.component.GyroToolbarPillButton
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.hasLocalNetworkPermission
import dev.gyro.core.designsystem.component.localizedMessage
import dev.gyro.core.designsystem.component.rememberLocalNetworkPermissionRunner
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.DiscoveredSmbHost
import dev.gyro.core.model.RemoteSourceHeaders
import dev.gyro.core.model.RemoteSourceType
import kotlinx.coroutines.launch

/**
 * 远程服务器编辑页：
 * - 新建模式首屏同时展示「局域网设备」扫描列表、剪贴板 URL 智能嗅探与默认展开的手动配置表单，无需额外点击展开；
 * - 卡片内集成 `SMB` / `WebDAV` 双段切换器、主机/端口同行排布与可选名称兜底；
 * - 端口外置不再挤开高级选项，高级选项仅收敛共享名/域或自定义请求头等低频参数。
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
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val clipboardManager = LocalClipboardManager.current

    val localNetworkDeniedMsg = stringResource(R.string.remote_local_network_permission_required)
    val withLocalNetworkPermission = rememberLocalNetworkPermissionRunner()
    var showDeleteConfirm by remember { mutableStateOf(false) }

    var clipboardServerUrl by remember(state.isNew) { mutableStateOf<String?>(null) }

    LaunchedEffect(state.isNew) {
        if (state.isNew) {
            clipboardServerUrl = RemoteSourceEditorViewModel.extractClipboardServerUrl(
                clipboardManager.getText()?.text,
            )
            if (hasLocalNetworkPermission(context)) {
                viewModel.discoverSmbHosts()
            }
        }
    }

    val form = state.form

    val hostError = state.hasInputError && form.host.isBlank()
    val usernameError = state.hasInputError && !form.isAnonymous && form.username.isBlank()

    val expectedDefaultPort = when (form.type) {
        RemoteSourceType.SMB -> 445
        RemoteSourceType.WEBDAV -> if (form.useTls) 443 else 80
    }
    val hasAdvancedContent = when (form.type) {
        RemoteSourceType.SMB -> form.share.isNotBlank() || form.domain.isNotBlank()
        RemoteSourceType.WEBDAV -> form.customHeaders.isNotBlank()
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
                // 1. 新建模式下首屏顶部：局域网设备扫描与剪贴板一键填入（不折叠下方表单）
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
                        // 连接参数（卡片内双段式协议切换 + 主机/端口同行 + 可选名称）
                        Column {
                            GyroSectionHeader(title = stringResource(R.string.remote_section_connection))
                            GyroSettingsGroup {
                                ProtocolSegmentedSelector(
                                    selectedType = form.type,
                                    onSelectType = { type ->
                                        focusManager.clearFocus()
                                        viewModel.updateType(type)
                                    },
                                )
                                GyroGroupDivider(insetStart = 16.dp)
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
                                            value = form.host,
                                            onValueChange = viewModel::updateHostOrParseUrl,
                                            label = stringResource(R.string.remote_host_label),
                                            placeholder = stringResource(R.string.remote_host_placeholder),
                                            isError = hostError,
                                            keyboardType = KeyboardType.Uri,
                                            imeAction = ImeAction.Next,
                                            modifier = Modifier.weight(2.25f),
                                        )
                                        EditorField(
                                            value = form.port,
                                            onValueChange = { value ->
                                                viewModel.updateForm { it.copy(port = value.filter(Char::isDigit)) }
                                            },
                                            label = stringResource(R.string.remote_port_label),
                                            placeholder = expectedDefaultPort.toString(),
                                            keyboardType = KeyboardType.Number,
                                            imeAction = ImeAction.Next,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    if (form.type == RemoteSourceType.WEBDAV) {
                                        EditorField(
                                            value = form.basePath,
                                            onValueChange = { value -> viewModel.updateForm { it.copy(basePath = value) } },
                                            label = stringResource(R.string.remote_base_path_label),
                                            placeholder = stringResource(R.string.remote_base_path_placeholder),
                                            imeAction = ImeAction.Next,
                                        )
                                    }
                                    EditorField(
                                        value = form.name,
                                        onValueChange = { value -> viewModel.updateForm { it.copy(name = value) } },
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

                        // 认证与传输安全
                        Column {
                            GyroSectionHeader(title = stringResource(R.string.remote_section_auth))
                            GyroSettingsGroup {
                                GyroSwitchRow(
                                    title = stringResource(R.string.remote_anonymous_label),
                                    checked = form.isAnonymous,
                                    onCheckedChange = { checked ->
                                        focusManager.clearFocus()
                                        viewModel.updateForm { it.copy(isAnonymous = checked) }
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
                                            value = form.username,
                                            onValueChange = { value -> viewModel.updateForm { it.copy(username = value) } },
                                            label = stringResource(R.string.remote_username_label),
                                            isError = usernameError,
                                        )
                                        PasswordFieldSection(
                                            passwordState = form.passwordState,
                                            canRestoreSavedPassword = state.canRestoreSavedPassword,
                                            imeAction = if (advancedExpanded) ImeAction.Next else ImeAction.Done,
                                            onPasswordChange = { value ->
                                                viewModel.updateForm {
                                                    it.copy(passwordState = PasswordInputState.Editing(value))
                                                }
                                            },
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
                                if (form.type == RemoteSourceType.WEBDAV) {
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
                                                viewModel.updateForm { it.copy(allowSelfSignedTls = checked) }
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        // 可折叠高级选项（SMB 共享名与域 / WebDAV 自定义请求头）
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
                                        if (form.type == RemoteSourceType.SMB) {
                                            EditorField(
                                                value = form.share,
                                                onValueChange = { value -> viewModel.updateForm { it.copy(share = value) } },
                                                label = stringResource(R.string.remote_share_label),
                                                placeholder = stringResource(R.string.remote_share_optional_placeholder),
                                            )
                                            EditorField(
                                                value = form.domain,
                                                onValueChange = { value -> viewModel.updateForm { it.copy(domain = value) } },
                                                label = stringResource(R.string.remote_domain_label),
                                                imeAction = ImeAction.Done,
                                            )
                                        } else {
                                            GyroTextField(
                                                value = form.customHeaders,
                                                onValueChange = { value ->
                                                    viewModel.updateForm { it.copy(customHeaders = value) }
                                                },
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
                                    }
                                }
                            }
                        }

                        // 测试反馈与操作栏：与上方卡片同为 16dp 水平边距，左右完全齐平
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TestStatusCard(
                                isTesting = state.isTesting,
                                localizedError = state.testError?.let { error ->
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
                                },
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
                                        scope.launch {
                                            val savedId = viewModel.saveAndGetId()
                                            if (savedId != null) {
                                                if (saveAndBrowse) {
                                                    onSavedAndBrowse.invoke(savedId)
                                                } else {
                                                    onBack()
                                                }
                                            }
                                        }
                                    },
                                    style = GyroButtonStyle.Primary,
                                    enabled = !state.isSaving,
                                    modifier = Modifier.weight(1.25f),
                                )
                            }
                        }

                        if (!state.isNew) {
                            TextButton(
                                onClick = { showDeleteConfirm = true },
                                modifier = Modifier.align(Alignment.CenterHorizontally),
                            ) {
                                Text(
                                    text = stringResource(R.string.remote_delete),
                                    color = GyroColors.Error,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                }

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
}

@Composable
private fun ProtocolSegmentedSelector(
    selectedType: RemoteSourceType,
    onSelectType: (RemoteSourceType) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(GyroColors.SurfaceVariant.copy(alpha = 0.7f))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            RemoteSourceType.entries.forEach { type ->
                val selected = type == selectedType
                val containerColor by animateColorAsState(
                    targetValue = if (selected) GyroColors.Primary else Color.Transparent,
                    animationSpec = tween(durationMillis = 160),
                    label = "ProtocolTabBg",
                )
                val contentColor by animateColorAsState(
                    targetValue = if (selected) GyroColors.OnPrimary else GyroColors.TextSecondary,
                    animationSpec = tween(durationMillis = 160),
                    label = "ProtocolTabFg",
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .background(containerColor)
                        .clickable(role = Role.Tab) { onSelectType(type) }
                        .padding(vertical = 9.dp, horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = if (type == RemoteSourceType.SMB) GyroIcons.FolderOpen else GyroIcons.Globe,
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(
                            if (type == RemoteSourceType.SMB) R.string.remote_type_smb else R.string.remote_type_webdav,
                        ),
                        fontSize = 13.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = contentColor,
                        maxLines = 1,
                    )
                }
            }
        }
        Text(
            text = stringResource(
                if (selectedType == RemoteSourceType.SMB) R.string.remote_type_smb_desc else R.string.remote_type_webdav_desc,
            ),
            fontSize = 12.sp,
            color = GyroColors.TextMuted,
            modifier = Modifier.padding(start = 2.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ClipboardServerSuggestionCard(
    url: String,
    onApply: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(GyroColors.Primary.copy(alpha = 0.12f))
            .border(
                width = 1.dp,
                color = GyroColors.Primary.copy(alpha = 0.25f),
                shape = RoundedCornerShape(14.dp),
            )
            .clickable(onClick = onApply)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = GyroIcons.ContentCopy,
            contentDescription = null,
            tint = GyroColors.Primary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = stringResource(R.string.remote_clipboard_fill_fmt, url),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = GyroColors.Primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = GyroIcons.ChevronRight,
            contentDescription = null,
            tint = GyroColors.Primary,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun TestStatusCard(
    isTesting: Boolean,
    localizedError: String?,
    succeeded: Boolean,
) {
    val bgColor = when {
        isTesting -> GyroColors.SurfaceVariant
        localizedError != null -> GyroColors.Error.copy(alpha = 0.10f)
        succeeded -> GyroColors.Primary.copy(alpha = 0.12f)
        else -> return
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bgColor)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        when {
            isTesting -> {
                CircularProgressIndicator(
                    color = GyroColors.Primary,
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                )
                Text(
                    text = stringResource(R.string.remote_testing),
                    fontSize = 13.sp,
                    color = GyroColors.TextSecondary,
                )
            }
            localizedError != null -> {
                Icon(
                    imageVector = GyroIcons.Error,
                    contentDescription = null,
                    tint = GyroColors.Error,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.remote_error_prefix) + localizedError,
                    fontSize = 13.sp,
                    color = GyroColors.Error,
                )
            }
            succeeded -> {
                Icon(
                    imageVector = GyroIcons.Check,
                    contentDescription = null,
                    tint = GyroColors.Primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.remote_test_success),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = GyroColors.Primary,
                )
            }
        }
    }
}

@Composable
private fun PasswordFieldSection(
    passwordState: PasswordInputState,
    canRestoreSavedPassword: Boolean,
    imeAction: ImeAction,
    onPasswordChange: (String) -> Unit,
    onBeginEditing: () -> Unit,
    onRestoreSaved: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    var shouldFocusOnEdit by remember { mutableStateOf(false) }

    LaunchedEffect(passwordState, shouldFocusOnEdit) {
        if (shouldFocusOnEdit && passwordState is PasswordInputState.Editing) {
            shouldFocusOnEdit = false
            runCatching { focusRequester.requestFocus() }
        }
    }

    when (passwordState) {
        is PasswordInputState.KeepExisting -> {
            val containerColor = if (GyroColors.IsDark) Color(0xFF24242A) else Color(0xFFF8F8FB)
            val borderColor = if (GyroColors.IsDark) {
                Color.White.copy(alpha = 0.14f)
            } else {
                Color.Black.copy(alpha = 0.14f)
            }
            val fieldShape = RoundedCornerShape(14.dp)

            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.remote_password_label),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = GyroColors.TextSecondary,
                    modifier = Modifier.padding(start = 2.dp, bottom = 6.dp),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 46.dp)
                        .clip(fieldShape)
                        .background(containerColor)
                        .border(width = 1.dp, color = borderColor, shape = fieldShape)
                        .clickable {
                            shouldFocusOnEdit = true
                            onBeginEditing()
                        }
                        .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "••••••••",
                        fontSize = 16.sp,
                        letterSpacing = 2.sp,
                        color = GyroColors.TextSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(R.string.remote_password_change),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = GyroColors.Primary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(GyroColors.Primary.copy(alpha = 0.12f))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }
        is PasswordInputState.Editing -> {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 2.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.remote_password_label),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = GyroColors.TextSecondary,
                    )
                    if (canRestoreSavedPassword) {
                        Text(
                            text = stringResource(R.string.remote_password_restore),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = GyroColors.Primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(onClick = onRestoreSaved)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                GyroTextField(
                    value = passwordState.value,
                    onValueChange = onPasswordChange,
                    placeholder = if (canRestoreSavedPassword) {
                        stringResource(R.string.remote_password_empty_hint)
                    } else {
                        null
                    },
                    isPassword = true,
                    focusRequester = focusRequester,
                    keyboardOptions = KeyboardOptions(imeAction = imeAction),
                )
            }
        }
    }
}

@Composable
private fun EditorField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    isPassword: Boolean = false,
    isError: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
) {
    GyroTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        placeholder = placeholder,
        isPassword = isPassword,
        isError = isError,
        showClearButton = !isPassword,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = imeAction,
        ),
        modifier = modifier,
    )
}

@Composable
private fun DiscoveryDevicesSection(
    state: RemoteSourceEditorUiState,
    selectedHost: String,
    selectedPort: Int?,
    selectedType: RemoteSourceType,
    onRescanClick: () -> Unit,
    onSelectHost: (DiscoveredSmbHost) -> Unit,
    onOpenExistingSource: ((String) -> Unit)? = null,
) {
    val hasScannedOnce = state.discoveredSmbHosts.isNotEmpty() || state.smbDiscoveryEmpty

    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 16.dp, top = 2.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = stringResource(R.string.remote_discovered_devices),
                style = GyroTypography.SectionHeader,
                color = GyroColors.TextSecondary,
            )
            GyroToolbarPillButton(
                onClick = onRescanClick,
                icon = GyroIcons.Sync,
                label = stringResource(
                    if (hasScannedOnce && !state.isDiscoveringSmb) {
                        R.string.remote_rescan_lan
                    } else {
                        R.string.remote_scan_smb_hosts
                    },
                ),
                tint = GyroColors.Primary,
                textColor = GyroColors.Primary,
                containerColor = GyroColors.Primary.copy(alpha = 0.12f),
                horizontalPadding = 12.dp,
            )
        }

        val hasBodyContent = state.isDiscoveringSmb ||
            state.smbDiscoveryError != null ||
            state.smbDiscoveryEmpty ||
            state.discoveredSmbHosts.isNotEmpty()
        if (!hasBodyContent) return

        GyroSettingsGroup {
            if (state.isDiscoveringSmb) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        color = GyroColors.Primary,
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = stringResource(R.string.remote_smb_discovering),
                        fontSize = 13.sp,
                        color = GyroColors.TextSecondary,
                    )
                }
                if (state.discoveredSmbHosts.isNotEmpty()) {
                    GyroGroupDivider(insetStart = 16.dp)
                }
            }
            state.smbDiscoveryError?.let { message ->
                Text(
                    text = message,
                    fontSize = 12.5.sp,
                    color = GyroColors.Error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
            if (state.smbDiscoveryEmpty && !state.isDiscoveringSmb && state.discoveredSmbHosts.isEmpty()) {
                Text(
                    text = stringResource(R.string.remote_smb_discovery_empty),
                    fontSize = 12.5.sp,
                    color = GyroColors.TextSecondary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
            state.discoveredSmbHosts.forEachIndexed { index, host ->
                val hostKey = RemoteSourceEditorUiState.hostKey(
                    type = host.type,
                    host = host.host,
                    port = host.port,
                )
                val existingSourceId = state.savedHostIds[hostKey]
                val isAlreadySaved = existingSourceId != null
                val isSelected = !isAlreadySaved &&
                    selectedType == host.type &&
                    selectedHost.trim() == host.host &&
                    (selectedPort == null || selectedPort == host.port)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isAlreadySaved || onOpenExistingSource != null) {
                            if (existingSourceId != null) {
                                onOpenExistingSource?.invoke(existingSourceId)
                            } else {
                                onSelectHost(host)
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(GyroColors.Primary.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (host.type == RemoteSourceType.SMB) GyroIcons.FolderOpen else GyroIcons.Globe,
                            contentDescription = null,
                            tint = GyroColors.PrimaryLight,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = host.name,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = GyroColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${host.host}:${host.port}",
                            fontSize = 12.sp,
                            color = GyroColors.TextSecondary,
                            maxLines = 1,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    val protocolBadge = when (host.type) {
                        RemoteSourceType.SMB -> stringResource(R.string.remote_type_smb)
                        RemoteSourceType.WEBDAV -> if (host.useTls) "HTTPS" else stringResource(R.string.remote_type_webdav)
                    }
                    Text(
                        text = protocolBadge,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = GyroColors.Primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(GyroColors.Primary.copy(alpha = 0.12f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    if (isAlreadySaved) {
                        Text(
                            text = stringResource(R.string.remote_already_added),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = GyroColors.TextMuted,
                        )
                        if (onOpenExistingSource != null) {
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                imageVector = GyroIcons.ChevronRight,
                                contentDescription = null,
                                tint = GyroColors.TextMuted,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    } else {
                        Icon(
                            imageVector = if (isSelected) GyroIcons.Check else GyroIcons.Add,
                            contentDescription = null,
                            tint = GyroColors.Primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                if (index < state.discoveredSmbHosts.lastIndex) {
                    GyroGroupDivider(insetStart = 68.dp)
                }
            }
        }
    }
}
