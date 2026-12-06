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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import dev.gyro.core.designsystem.component.localizedMessage
import dev.gyro.core.designsystem.component.rememberLocalNetworkPermissionRunner
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.DiscoveredSmbHost
import dev.gyro.core.model.RemoteSourceHeaders
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.defaultPort
import kotlinx.coroutines.launch
import kotlin.math.ceil

/**
 * 远程服务器编辑页：
 * - 新建模式首屏同时展示「局域网设备」手动扫描区（空态提示入口，不自动扫描）、剪贴板 URL 智能嗅探与默认展开的手动配置表单；
 * - 卡片内集成 `SMB` / `WebDAV` 双段切换器、主机/端口同行排布与可选名称兜底；编辑模式协议为只读展示，换协议请走「添加服务器」；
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
    val clipboardManager = LocalClipboardManager.current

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
                clipboardManager.getText()?.text,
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
                                    ProtocolSegmentedSelector(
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

/** 各协议展示元数据；新增 RemoteSourceType 枚举值时在此补齐三行即可接入选择器与设备列表（穷尽 when 编译器强制）。 */
private fun RemoteSourceType.labelRes(): Int = when (this) {
    RemoteSourceType.SMB -> R.string.remote_type_smb
    RemoteSourceType.WEBDAV -> R.string.remote_type_webdav
    RemoteSourceType.OPENLIST -> R.string.remote_type_openlist
}

@Composable
private fun RemoteSourceType.icon(): ImageVector = when (this) {
    RemoteSourceType.SMB -> GyroIcons.FolderOpen
    RemoteSourceType.WEBDAV -> GyroIcons.Globe
    RemoteSourceType.OPENLIST -> GyroIcons.CloudOutline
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
        // 统一分段样式：任意协议数量都是等宽分段，超过 3 个时自动均衡换行（不因数量切换风格）
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(GyroColors.SurfaceVariant.copy(alpha = 0.7f))
                .padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            segmentRows(RemoteSourceType.entries, maxPerRow = 3).forEach { rowTypes ->
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    rowTypes.forEach { type ->
                        ProtocolSegmentItem(
                            type = type,
                            selected = type == selectedType,
                            onSelectType = onSelectType,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 将协议列表均衡拆成每行最多 [maxPerRow] 个的分段行（如 5 个 → 3+2），
 * 保证任意数量下都是同一套等宽分段样式，仅按数量换行。
 */
private fun <T> segmentRows(items: List<T>, maxPerRow: Int): List<List<T>> {
    if (items.size <= maxPerRow) return listOf(items)
    val rowCount = ceil(items.size / maxPerRow.toDouble()).toInt()
    val base = items.size / rowCount
    val extra = items.size % rowCount
    val rows = mutableListOf<List<T>>()
    var start = 0
    repeat(rowCount) { row ->
        val count = base + if (row < extra) 1 else 0
        rows += items.subList(start, start + count)
        start += count
    }
    return rows
}

/** 编辑模式下的协议只读展示行：信息保留、不可切换（换协议请通过「添加服务器」新建）。 */
@Composable
private fun ProtocolReadOnlyRow(type: RemoteSourceType) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(GyroColors.Primary.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = type.icon(),
                contentDescription = null,
                tint = GyroColors.PrimaryLight,
                modifier = Modifier.size(22.dp),
            )
        }
        Text(
            text = stringResource(type.labelRes()),
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = GyroColors.TextPrimary,
        )
    }
}

@Composable
private fun ProtocolSegmentItem(
    type: RemoteSourceType,
    selected: Boolean,
    onSelectType: (RemoteSourceType) -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 8.dp,
) {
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
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(containerColor)
            .clickable(role = Role.Tab) { onSelectType(type) }
            .padding(vertical = 9.dp, horizontal = horizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = type.icon(),
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = stringResource(type.labelRes()),
            fontSize = 13.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 局域网设备空态：未扫描时提示入口，扫描无结果时给出排查提示。 */
@Composable
private fun DiscoveryEmptyState(message: String, hint: String?) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = GyroIcons.CloudOutline,
            contentDescription = null,
            tint = GyroColors.TextMuted,
            modifier = Modifier.size(28.dp),
        )
        Text(
            text = message,
            fontSize = 13.sp,
            color = GyroColors.TextSecondary,
            textAlign = TextAlign.Center,
        )
        hint?.let {
            Text(
                text = it,
                fontSize = 11.5.sp,
                color = GyroColors.TextMuted,
                textAlign = TextAlign.Center,
            )
        }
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
                    contentType = ContentType.Password,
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
    errorText: String? = null,
    showClearButton: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    contentType: ContentType? = null,
    focusRequester: FocusRequester? = null,
    onFocusLost: (() -> Unit)? = null,
) {
    GyroTextField(
        value = value,
        onValueChange = onValueChange,
        label = label,
        placeholder = placeholder,
        isPassword = isPassword,
        isError = isError,
        errorText = errorText,
        showClearButton = showClearButton && !isPassword,
        contentType = contentType,
        focusRequester = focusRequester,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = imeAction,
        ),
        onFocusLost = onFocusLost,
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
            if (!state.isDiscoveringSmb && state.smbDiscoveryError == null && state.discoveredSmbHosts.isEmpty()) {
                if (state.smbDiscoveryEmpty) {
                    // 扫描完成但没有发现设备：给出排查提示
                    DiscoveryEmptyState(
                        message = stringResource(R.string.remote_smb_discovery_empty),
                        hint = stringResource(R.string.remote_smb_discovery_empty_hint),
                    )
                } else {
                    // 尚未扫描：提示入口，不自动扫描
                    DiscoveryEmptyState(
                        message = stringResource(R.string.remote_discovery_idle_empty),
                        hint = null,
                    )
                }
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
                            imageVector = host.type.icon(),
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
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    val protocolBadge = when (host.type) {
                        RemoteSourceType.SMB -> stringResource(R.string.remote_type_smb)
                        RemoteSourceType.WEBDAV -> if (host.useTls) "HTTPS" else stringResource(R.string.remote_type_webdav)
                        RemoteSourceType.OPENLIST -> stringResource(R.string.remote_type_openlist)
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
