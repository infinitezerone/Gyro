package dev.gyro.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class MediaDetailRow(
    val label: String,
    val value: String,
    val copyable: Boolean = false,
)

/**
 * 将 Unix 秒或毫秒时间戳格式化为本地 `yyyy-MM-dd HH:mm`；非正数返回 `null`。
 */
fun formatMediaDateTime(timestamp: Long): String? {
    if (timestamp <= 0L) return null
    val millis = if (timestamp < 10_000_000_000L) timestamp * 1000L else timestamp
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
}

/**
 * 统一媒体详情弹窗。
 *
 * 仅对标记了 [MediaDetailRow.copyable] 的行（如文件名与路径）开启长按划选高亮与末尾一键复制按钮，
 * 其余只读元数据保持纯净展示。
 */
@Composable
fun GyroMediaDetailsDialog(
    title: String,
    rows: List<MediaDetailRow>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val copiedMessage = stringResource(R.string.media_details_copied)
    // 复制反馈落在被点的那一行上，1.2s 后自动复原：比 Toast 更能说明"复制了哪一条"。
    var copiedLabel by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(copiedLabel) {
        if (copiedLabel == null) return@LaunchedEffect
        delay(1_200)
        copiedLabel = null
    }

    GyroAlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = {
            Text(
                text = title,
                style = GyroTypography.DialogTitle,
            )
        },
        text = {
            SelectionContainer {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    rows.forEach { row ->
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            DisableSelection {
                                Text(
                                    text = row.label,
                                    fontSize = 11.5.sp,
                                    color = GyroColors.TextSecondary,
                                )
                            }
                            if (row.copyable) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = row.value,
                                        fontSize = 13.5.sp,
                                        color = GyroColors.TextPrimary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    val isCopied = copiedLabel == row.label
                                    IconButton(
                                        onClick = {
                                            focusManager.clearFocus()
                                            coroutineScope.launch {
                                                clipboard.setPlainText(row.value, label = row.label)
                                            }
                                            copiedLabel = row.label
                                        },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(
                                            imageVector = if (isCopied) GyroIcons.Check else GyroIcons.ContentCopy,
                                            contentDescription = if (isCopied) {
                                                copiedMessage
                                            } else {
                                                stringResource(R.string.action_copy)
                                            },
                                            tint = if (isCopied) GyroColors.AccentGreenStrong else GyroColors.TextMuted,
                                            modifier = Modifier.size(15.dp),
                                        )
                                    }
                                }
                            } else {
                                DisableSelection {
                                    Text(
                                        text = row.value,
                                        fontSize = 13.5.sp,
                                        color = GyroColors.TextPrimary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_confirm), color = GyroColors.PrimaryLight)
            }
        },
    )
}
