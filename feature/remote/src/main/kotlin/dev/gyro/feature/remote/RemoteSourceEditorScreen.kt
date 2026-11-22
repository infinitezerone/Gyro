package dev.gyro.feature.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroCard
import dev.gyro.core.designsystem.component.GyroChip
import dev.gyro.core.designsystem.component.GyroCircleActionButton
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffoldDefaults
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.rememberLocalNetworkPermissionRunner
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.DiscoveredSmbHost
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.RemoteSourceHeaders
import kotlinx.coroutines.launch

/**
 * 远程来源编辑页：协议切换 + 连接参数表单 + 测试连接 + 保存/删除。
 * 与全 app 同一套外壳（[GyroFloatingPageScaffold]）与设置组件语言（[GyroSettingsGroup] 行组）。
 */
@Composable
fun RemoteSourceEditorScreen(
    sourceId: String?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: RemoteSourceEditorViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    LaunchedEffect(sourceId) { viewModel.load(sourceId) }

    val localNetworkDeniedMsg = stringResource(R.string.remote_local_network_permission_required)
    val withLocalNetworkPermission = rememberLocalNetworkPermissionRunner()
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val form = state.form
    // 逐字段校验：提交过（hasInputError）才标红必填项，输入过程不打扰。
    val nameError = state.hasInputError && form.name.isBlank()
    val hostError = state.hasInputError && form.host.isBlank()
    val usernameError = state.hasInputError && !form.isAnonymous && form.username.isBlank()

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .height(GyroFloatingPageScaffoldDefaults.TopBarHeight)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GyroCircleActionButton(
                    onClick = onBack,
                    icon = GyroIcons.Back,
                    contentDescription = stringResource(R.string.action_back),
                    size = 40.dp,
                    iconSize = 20.dp,
                    containerColor = if (GyroColors.IsDark) GyroColors.SurfaceVariant else Color.White,
                    contentColor = GyroColors.TextPrimary,
                    border = null,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = if (state.isNew) {
                        stringResource(R.string.remote_editor_new_title)
                    } else {
                        form.name.ifBlank { stringResource(R.string.remote_sources_title) }
                    },
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = GyroColors.TextPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        content = {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(
                        top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() +
                            GyroFloatingPageScaffoldDefaults.ContentTopClearance + 4.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // 协议选择与局域网 SMB 主机扫描
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GyroChip(
                            label = stringResource(R.string.remote_type_smb),
                            selected = form.type == RemoteSourceType.SMB,
                            onClick = { viewModel.updateType(RemoteSourceType.SMB) },
                        )
                        GyroChip(
                            label = stringResource(R.string.remote_type_webdav),
                            selected = form.type == RemoteSourceType.WEBDAV,
                            onClick = { viewModel.updateType(RemoteSourceType.WEBDAV) },
                        )
                    }
                    if (form.type == RemoteSourceType.SMB) {
                        Text(
                            text = stringResource(R.string.remote_scan_smb_hosts),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = GyroColors.Primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(GyroColors.Primary.copy(alpha = 0.15f))
                                .clickable(enabled = !state.isDiscoveringSmb) {
                                    withLocalNetworkPermission(
                                        onGranted = { viewModel.discoverSmbHosts() },
                                        onDenied = { viewModel.onSmbDiscoveryError(localNetworkDeniedMsg) },
                                    )
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }

                if (form.type == RemoteSourceType.SMB) {
                    SmbHostDiscoverySection(
                        state = state,
                        onSelectHost = viewModel::applyDiscoveredSmbHost,
                    )
                }

                // 连接参数
                GyroSectionHeader(
                    title = stringResource(R.string.remote_section_connection),
                    horizontalPadding = 4.dp,
                )
                GyroSettingsGroup {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        EditorField(
                            value = form.name,
                            onValueChange = { value -> viewModel.updateForm { it.copy(name = value) } },
                            label = stringResource(R.string.remote_name_label),
                            isError = nameError,
                        )
                        EditorField(
                            value = form.host,
                            onValueChange = { value -> viewModel.updateForm { it.copy(host = value) } },
                            label = stringResource(R.string.remote_host_label),
                            placeholder = stringResource(R.string.remote_host_placeholder),
                            isError = hostError,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            EditorField(
                                value = form.port,
                                onValueChange = { value ->
                                    viewModel.updateForm { it.copy(port = value.filter(Char::isDigit)) }
                                },
                                label = stringResource(R.string.remote_port_label),
                                modifier = Modifier.width(110.dp),
                                keyboardNumber = true,
                            )
                            if (form.type == RemoteSourceType.SMB) {
                                EditorField(
                                    value = form.share,
                                    onValueChange = { value -> viewModel.updateForm { it.copy(share = value) } },
                                    label = stringResource(R.string.remote_share_label),
                                    placeholder = stringResource(R.string.remote_share_optional_placeholder),
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                EditorField(
                                    value = form.basePath,
                                    onValueChange = { value -> viewModel.updateForm { it.copy(basePath = value) } },
                                    label = stringResource(R.string.remote_base_path_label),
                                    placeholder = stringResource(R.string.remote_base_path_placeholder),
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                        // WebDAV 自定义请求头：每行 `Name: value`，浏览与播放请求都会携带。
                        if (form.type == RemoteSourceType.WEBDAV) {
                            OutlinedTextField(
                                value = form.customHeaders,
                                onValueChange = { value ->
                                    viewModel.updateForm { it.copy(customHeaders = value) }
                                },
                                label = { Text(stringResource(R.string.remote_custom_headers_label)) },
                                placeholder = {
                                    Text(stringResource(R.string.remote_headers_placeholder), fontSize = 13.sp)
                                },
                                supportingText = {
                                    Text(
                                        stringResource(R.string.remote_custom_headers_hint),
                                        fontSize = 11.sp,
                                        color = GyroColors.TextMuted,
                                    )
                                },
                                minLines = 2,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = GyroColors.TextPrimary,
                                    unfocusedTextColor = GyroColors.TextPrimary,
                                    focusedBorderColor = GyroColors.Primary,
                                    unfocusedBorderColor = GyroColors.PanelBorder,
                                    focusedLabelColor = GyroColors.Primary,
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (state.hasInputError) {
                            Text(
                                text = stringResource(R.string.remote_input_required),
                                fontSize = 12.sp,
                                color = GyroColors.Error,
                            )
                        }
                    }
                }

                // 认证
                GyroSectionHeader(
                    title = stringResource(R.string.remote_section_auth),
                    horizontalPadding = 4.dp,
                )
                GyroSettingsGroup {
                    GyroSwitchRow(
                        title = stringResource(R.string.remote_anonymous_label),
                        checked = form.isAnonymous,
                        onCheckedChange = { checked ->
                            viewModel.updateForm { it.copy(isAnonymous = checked) }
                        },
                    )
                    if (!form.isAnonymous) {
                        GyroGroupDivider()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            EditorField(
                                value = form.username,
                                onValueChange = { value -> viewModel.updateForm { it.copy(username = value) } },
                                label = stringResource(R.string.remote_username_label),
                                isError = usernameError,
                            )
                            EditorField(
                                value = form.password,
                                onValueChange = { value -> viewModel.updateForm { it.copy(password = value) } },
                                label = stringResource(R.string.remote_password_label),
                                isPassword = true,
                            )
                            if (form.type == RemoteSourceType.SMB) {
                                EditorField(
                                    value = form.domain,
                                    onValueChange = { value -> viewModel.updateForm { it.copy(domain = value) } },
                                    label = stringResource(R.string.remote_domain_label),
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
                                viewModel.updateForm { it.copy(useTls = checked) }
                            },
                        )
                        if (form.useTls) {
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

                TestStatusRow(
                    isTesting = state.isTesting,
                    localizedError = state.testError?.let { message ->
                        when (message) {
                            RemoteSourceHeaders.HeaderError.FORMAT.name ->
                                stringResource(R.string.remote_header_error_format)
                            RemoteSourceHeaders.HeaderError.CONTAINS_COMMA.name ->
                                stringResource(R.string.remote_header_error_comma)
                            else -> message
                        }
                    },
                    succeeded = state.testSucceeded,
                )

                // 操作按钮
                OutlinedButton(
                    onClick = {
                        withLocalNetworkPermission(
                            onGranted = { viewModel.testConnection() },
                            onDenied = { viewModel.onTestError(localNetworkDeniedMsg) },
                        )
                    },
                    enabled = !state.isTesting,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = stringResource(R.string.remote_test_connection), fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = { scope.launch { if (viewModel.save()) onBack() } },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GyroColors.Primary,
                        contentColor = if (GyroColors.IsDark) Color(0xFF1E085A) else Color.White,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(text = stringResource(R.string.remote_save), fontWeight = FontWeight.Bold)
                }
                if (!state.isNew) {
                    OutlinedButton(
                        onClick = { showDeleteConfirm = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = stringResource(R.string.remote_delete),
                            color = GyroColors.Error,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        },
    )

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text(stringResource(R.string.remote_delete_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.remote_delete_confirm_message,
                        form.name.ifBlank { form.host },
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        scope.launch {
                            viewModel.delete()
                            onBack()
                        }
                    }
                ) {
                    Text(stringResource(R.string.remote_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun TestStatusRow(
    isTesting: Boolean,
    localizedError: String?,
    succeeded: Boolean,
) {
    when {
        isTesting -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 4.dp),
            ) {
                CircularProgressIndicator(
                    color = GyroColors.Primary,
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                )
                Text(
                    text = stringResource(R.string.remote_testing),
                    fontSize = 13.sp,
                    color = GyroColors.TextSecondary,
                )
            }
        }
        localizedError != null -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 4.dp),
            ) {
                Icon(
                    imageVector = GyroIcons.Error,
                    contentDescription = null,
                    tint = GyroColors.Error,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.remote_error_prefix) + localizedError,
                    fontSize = 13.sp,
                    color = GyroColors.Error,
                )
            }
        }
        succeeded -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(horizontal = 4.dp),
            ) {
                Icon(
                    imageVector = GyroIcons.Check,
                    contentDescription = null,
                    tint = GyroColors.Primary,
                    modifier = Modifier.size(16.dp),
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
private fun EditorField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    isPassword: Boolean = false,
    isError: Boolean = false,
    keyboardNumber: Boolean = false,
) {
    var passwordVisible by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it, fontSize = 13.sp) } },
        singleLine = true,
        isError = isError,
        visualTransformation = if (isPassword && !passwordVisible) {
            PasswordVisualTransformation()
        } else {
            VisualTransformation.None
        },
        keyboardOptions = KeyboardOptions(
            keyboardType = if (keyboardNumber) KeyboardType.Number else KeyboardType.Text,
        ),
        trailingIcon = if (isPassword) {
            {
                IconButton(onClick = { passwordVisible = !passwordVisible }) {
                    Icon(
                        imageVector = if (passwordVisible) GyroIcons.VisibilityOff else GyroIcons.Visibility,
                        contentDescription = stringResource(
                            if (passwordVisible) R.string.cd_hide_password else R.string.cd_show_password
                        ),
                        tint = GyroColors.TextSecondary,
                    )
                }
            }
        } else {
            null
        },
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = GyroColors.TextPrimary,
            unfocusedTextColor = GyroColors.TextPrimary,
            focusedBorderColor = GyroColors.Primary,
            unfocusedBorderColor = GyroColors.PanelBorder,
            focusedLabelColor = GyroColors.Primary,
            unfocusedLabelColor = GyroColors.TextSecondary,
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun SmbHostDiscoverySection(
    state: RemoteSourceEditorUiState,
    onSelectHost: (DiscoveredSmbHost) -> Unit,
) {
    val hasContent = state.isDiscoveringSmb ||
        state.smbDiscoveryError != null ||
        state.smbDiscoveryEmpty ||
        state.discoveredSmbHosts.isNotEmpty()
    if (!hasContent) return

    GyroCard(contentPadding = PaddingValues(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.isDiscoveringSmb) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(
                        color = GyroColors.Primary,
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = stringResource(R.string.remote_smb_discovering),
                        fontSize = 13.sp,
                        color = GyroColors.TextSecondary,
                    )
                }
            }
            state.smbDiscoveryError?.let { message ->
                Text(
                    text = message,
                    fontSize = 12.sp,
                    color = GyroColors.Error,
                )
            }
            if (state.smbDiscoveryEmpty && !state.isDiscoveringSmb) {
                Text(
                    text = stringResource(R.string.remote_smb_discovery_empty),
                    fontSize = 12.sp,
                    color = GyroColors.TextSecondary,
                )
            }
            state.discoveredSmbHosts.forEach { host ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(GyroColors.Primary.copy(alpha = 0.08f))
                        .clickable { onSelectHost(host) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = host.name,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = GyroColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${host.host}:${host.port}",
                            fontSize = 11.sp,
                            color = GyroColors.TextSecondary,
                            maxLines = 1,
                        )
                    }
                    Icon(
                        imageVector = GyroIcons.Add,
                        contentDescription = null,
                        tint = GyroColors.Primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}
