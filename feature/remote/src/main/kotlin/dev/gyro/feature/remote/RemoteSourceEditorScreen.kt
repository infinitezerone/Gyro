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
import dev.gyro.core.designsystem.component.readPlainText
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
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
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.localizedMessage
import dev.gyro.core.designsystem.component.rememberLocalNetworkPermissionRunner
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.RemoteSourceHeaders
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.defaultPort
import kotlinx.coroutines.launch

/**
 * 远程服务器编辑页：
 * - 新建模式首屏同时展示「局域网设备」手动扫描区（空态提示入口，不自动扫描）、剪贴板 URL 智能嗅探与默认展开的手动配置表单；
 * - 卡片内用下拉选择器切换 `SMB` / `WebDAV` / `OpenList`，并展示当前类型说明；编辑模式协议为只读展示，换协议请走「添加服务器」；
 * - 端口外置不再挤开高级选项，高级选项仅收敛共享名/域或自定义请求头等低频参数；
 * - 删除入口统一收敛在顶栏红色图标（带确认弹窗），表单尾部不重复提供。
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

    // 保存成功后的统一收尾：新建且测试已通过时走「保存并浏览」，否则返回上一页。
    // 保存按钮与「地址重复确认」弹窗共用，force = true 表示用户已确认重复仍要保存。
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
            // 仅做剪贴板嗅探；局域网扫描不自动发起，由「扫描局域网」按钮手动触发
            clipboardServerUrl = RemoteSourceEditorViewModel.extractClipboardServerUrl(
                clipboard.readPlainText(),
            )
        }
    }

    val form = state.form

    // 匿名开关关闭后自动聚焦用户名，省一次手动点击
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
    // 连接测试错误文案：状态卡片与「测试未通过仍要保存」确认弹窗共用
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
                                            value = form.host,
                                            onValueChange = viewModel::updateHostOrParseUrl,
                                            label = stringResource(R.string.remote_host_label),
                                            placeholder = stringResource(R.string.remote_host_placeholder),
                                            isError = hostError,
                                            keyboardType = KeyboardType.Uri,
                                            imeAction = ImeAction.Next,
                                            modifier = Modifier.weight(2.25f),
                                            onFocusLost = viewModel::parseHostAddress,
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
                                            errorText = portErrorText,
                                            // 端口框本就窄（主机/端口同行 2.25:1），清空按钮一出现会挤掉三位数字；
                                            // 数字场景退格键足够，把宽度还给内容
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
                                            value = form.basePath,
                                            onValueChange = { value ->
                                                if (form.type == RemoteSourceType.OPENLIST) {
                                                    viewModel.updateOpenListParams { it.copy(basePath = value) }
                                                } else {
                                                    viewModel.updateWebDavParams { it.copy(basePath = value) }
                                                }
                                            },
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
                                            value = form.username,
                                            onValueChange = { value -> viewModel.updateForm { it.copy(username = value) } },
                                            label = stringResource(R.string.remote_username_label),
                                            isError = usernameError,
                                            contentType = ContentType.Username,
                                            focusRequester = usernameFocusRequester,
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
                                        // 穷尽 when：新增协议类型时编译器强制在此补齐高级选项字段，避免静默走错分支
                                        when (form.type) {
                                            RemoteSourceType.SMB -> {
                                                EditorField(
                                                    value = form.share,
                                                    onValueChange = { value ->
                                                        viewModel.updateSmbParams { it.copy(share = value) }
                                                    },
                                                    label = stringResource(R.string.remote_share_label),
                                                    placeholder = stringResource(R.string.remote_share_optional_placeholder),
                                                )
                                                EditorField(
                                                    value = form.domain,
                                                    onValueChange = { value ->
                                                        viewModel.updateSmbParams { it.copy(domain = value) }
                                                    },
                                                    label = stringResource(R.string.remote_domain_label),
                                                    imeAction = ImeAction.Done,
                                                )
                                            }
                                            RemoteSourceType.WEBDAV -> {
                                                GyroTextField(
                                                    value = form.customHeaders,
                                                    onValueChange = { value ->
                                                        viewModel.updateWebDavParams { it.copy(customHeaders = value) }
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
                                        // 保存流程内含自动测试，需要本地网络权限；被拒时仍允许走「仍然保存」确认后保存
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

                    // 删除入口统一收敛在顶栏（红色图标 + 确认弹窗），不在表单尾部重复提供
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

    // 地址与已有服务器重复：确认后仍可保存，取消则回表单调整（换地址或直接使用已有条目）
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

    // 连接测试未通过（或本地网络权限被拒）：默认建议先解决连通性，「仍然保存」留给离线配置场景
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
