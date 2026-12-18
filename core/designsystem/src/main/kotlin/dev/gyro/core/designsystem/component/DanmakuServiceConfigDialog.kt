package dev.gyro.core.designsystem.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.DanmakuConfig

/**
 * 弹弹play 弹幕服务端点与开放平台凭据配置弹窗（设置页与播中面板共用）。
 */
@Composable
fun DanmakuServiceConfigDialog(
    currentConfig: DanmakuConfig,
    onSave: (DanmakuConfig) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var endpoint by remember(currentConfig) { mutableStateOf(currentConfig.endpoint) }
    var appId by remember(currentConfig) { mutableStateOf(currentConfig.appId) }
    var appSecret by remember(currentConfig) { mutableStateOf(currentConfig.appSecret) }

    GyroAlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = { Text(text = stringResource(R.string.danmaku_service_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = stringResource(R.string.danmaku_service_hint),
                    fontSize = 12.5.sp,
                    color = GyroColors.TextSecondary,
                    lineHeight = 18.sp,
                )
                GyroTextField(
                    value = endpoint,
                    onValueChange = { endpoint = it },
                    label = stringResource(R.string.danmaku_endpoint_label),
                    placeholder = DanmakuConfig.DEFAULT_ENDPOINT,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                GyroTextField(
                    value = appId,
                    onValueChange = { appId = it },
                    label = stringResource(R.string.danmaku_appid_label),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                GyroTextField(
                    value = appSecret,
                    onValueChange = { appSecret = it },
                    label = stringResource(R.string.danmaku_appsecret_label),
                    singleLine = true,
                    isPassword = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = { endpoint = "" }) {
                        Text(text = stringResource(R.string.danmaku_reset_endpoint))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        DanmakuConfig(
                            endpoint = endpoint.trim(),
                            appId = appId.trim(),
                            appSecret = appSecret.trim(),
                        )
                    )
                    onDismiss()
                },
            ) {
                Text(text = stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.action_cancel))
            }
        },
    )
}
