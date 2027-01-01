package dev.gyro.core.ui.component.overlay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroButtonStyle
import dev.gyro.core.designsystem.component.control.GyroTextField
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.DanmakuConfig

/** Dandanplay danmaku service endpoint and open-platform credential inline form (shared by the settings page and a player sheet secondary page). */
@Composable
fun DanmakuServiceConfigForm(
    currentConfig: DanmakuConfig,
    onSave: (DanmakuConfig) -> Unit,
    modifier: Modifier = Modifier,
) {
    val endpointState = remember(currentConfig) { TextFieldState(currentConfig.endpoint) }
    val appIdState = remember(currentConfig) { TextFieldState(currentConfig.appId) }
    val appSecretState = remember(currentConfig) { TextFieldState(currentConfig.appSecret) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.danmaku_service_hint),
            fontSize = 12.5.sp,
            color = GyroColors.TextSecondary,
            lineHeight = 18.sp,
        )
        GyroTextField(
            state = endpointState,
            label = stringResource(R.string.danmaku_endpoint_label),
            placeholder = stringResource(R.string.danmaku_endpoint_placeholder),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GyroTextField(
                state = appIdState,
                label = stringResource(R.string.danmaku_appid_label),
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            GyroTextField(
                state = appSecretState,
                label = stringResource(R.string.danmaku_appsecret_label),
                singleLine = true,
                isPassword = true,
                modifier = Modifier.weight(1f),
            )
        }
        GyroButton(
            text = stringResource(R.string.action_save),
            onClick = {
                onSave(
                    DanmakuConfig(
                        endpoint = endpointState.text.toString().trim(),
                        appId = appIdState.text.toString().trim(),
                        appSecret = appSecretState.text.toString().trim(),
                    )
                )
            },
            style = GyroButtonStyle.Primary,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
