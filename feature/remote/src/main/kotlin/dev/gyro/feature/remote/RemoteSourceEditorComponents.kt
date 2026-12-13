package dev.gyro.feature.remote

import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroTextField
import dev.gyro.core.designsystem.component.GyroToolbarPillButton
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.DiscoveredSmbHost
import dev.gyro.core.model.RemoteSourceType
import kotlin.math.ceil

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
internal fun ProtocolSegmentedSelector(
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
internal fun ProtocolReadOnlyRow(type: RemoteSourceType) {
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
internal fun ClipboardServerSuggestionCard(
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
internal fun TestStatusCard(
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
internal fun PasswordFieldSection(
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
internal fun EditorField(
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
internal fun DiscoveryDevicesSection(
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
