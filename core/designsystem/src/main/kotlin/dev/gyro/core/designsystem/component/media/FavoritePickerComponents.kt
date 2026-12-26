package dev.gyro.core.designsystem.component.media
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.RemoteError
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroTextField
import dev.gyro.core.designsystem.component.overlay.GyroAlertDialog
import dev.gyro.core.designsystem.component.settings.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.settings.GyroOptionItem

/** 合集目标文件夹的轻量 UI 选项。 */
data class FavoriteFolderOption(
    val id: String,
    val title: String,
)

/** 合集/目录共用的单行文本输入对话框。 */
@Composable
fun GyroNameInputDialog(
    title: String,
    hint: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    initialText: String = "",
    validate: ((String) -> String?)? = null,
) {
    val textState = remember(initialText) { TextFieldState(initialText) }
    val trimmed = textState.text.toString().trim()
    val errorText = if (trimmed.isNotEmpty()) validate?.invoke(trimmed) else null
    val canSubmit = trimmed.isNotEmpty() && errorText == null
    GyroAlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = { Text(title, style = GyroTypography.DialogTitle) },
        text = {
            GyroTextField(
                state = textState,
                placeholder = hint,
                errorText = errorText,
                showClearButton = true,
                autoFocus = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                onKeyboardAction = KeyboardActionHandler {
                    if (canSubmit) onConfirm(trimmed)
                },
            )
        },
        confirmButton = {
            GyroButton(
                text = stringResource(R.string.action_confirm),
                enabled = canSubmit,
                onClick = { if (canSubmit) onConfirm(trimmed) },
                height = 38.dp,
                contentPadding = PaddingValues(horizontal = 16.dp),
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel), color = GyroColors.TextSecondary)
            }
        },
    )
}

/**
 * 统一的「添加到合集」目标选择弹窗（选择已有合集，或「＋ 新建合集」）。
 */
@Composable
fun FavoriteTargetPickerSheet(
    folders: List<FavoriteFolderOption>,
    onPickFolder: (folderId: String) -> Unit,
    onCreateNewFolder: (folderName: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var showNewFolderDialog by remember { mutableStateOf(false) }

    if (showNewFolderDialog) {
        val duplicateError = stringResource(R.string.playlist_duplicate_name_error)
        GyroNameInputDialog(
            title = stringResource(R.string.favorite_new_folder),
            hint = stringResource(R.string.favorite_new_folder_hint),
            validate = { candidate ->
                if (folders.any { it.title.equals(candidate, ignoreCase = true) }) {
                    duplicateError
                } else {
                    null
                }
            },
            onConfirm = { folderName ->
                showNewFolderDialog = false
                onCreateNewFolder(folderName)
            },
            onDismiss = {
                showNewFolderDialog = false
                onDismiss()
            },
        )
    } else {
        GyroOptionBottomSheet(
            title = stringResource(R.string.favorite_pick_target_title),
            options = buildList {
                folders.forEach { folder ->
                    add(GyroOptionItem(title = folder.title))
                }
                add(
                    GyroOptionItem(
                        title = "＋ " + stringResource(R.string.favorite_new_folder),
                        subtitle = if (folders.isEmpty()) stringResource(R.string.favorite_pick_empty_hint) else null,
                    ),
                )
            },
            onSelect = { index ->
                if (index < folders.size) {
                    onPickFolder(folders[index].id)
                } else {
                    showNewFolderDialog = true
                }
            },
            onDismiss = onDismiss,
            dismissOnSelect = false,
        )
    }
}

/** 将结构化 [RemoteError] 映射为面向用户的本地化错误说明。 */
@Composable
fun RemoteError.localizedMessage(): String = when (this) {
    RemoteError.AuthFailed -> stringResource(R.string.remote_error_auth_failed)
    RemoteError.NotFound -> stringResource(R.string.remote_error_not_found)
    RemoteError.Timeout -> stringResource(R.string.remote_error_timeout)
    RemoteError.TlsError -> stringResource(R.string.remote_error_tls)
    RemoteError.NetworkUnreachable -> stringResource(R.string.remote_error_network)
    is RemoteError.InvalidConfig -> detail?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.remote_error_invalid_config)
    is RemoteError.Unknown -> detail?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.remote_error_unknown)
}
