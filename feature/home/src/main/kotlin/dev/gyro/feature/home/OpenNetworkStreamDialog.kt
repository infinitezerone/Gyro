package dev.gyro.feature.home

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.SuggestionChipDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.CustomHttpHeaders
import dev.gyro.core.model.PlaybackProgress

private val STREAM_SCHEMES = setOf("http", "https", "rtsp", "rtmp", "mms", "ftp")

fun isValidStreamUrl(url: String): Boolean {
    val trimmed = url.trim()
    val colonIdx = trimmed.indexOf("://")
    if (colonIdx <= 0) return false
    val scheme = trimmed.substring(0, colonIdx).lowercase()
    val rest = trimmed.substring(colonIdx + 3).trim()
    return scheme in STREAM_SCHEMES && rest.isNotEmpty()
}

@Composable
fun OpenNetworkStreamDialog(
    recentStreams: List<PlaybackProgress>,
    onPlayStream: (Uri) -> Unit,
    onDeleteStream: (Uri) -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    onPlayStreamWithHeaders: ((Uri, Map<String, String>) -> Unit)? = null,
    /** 重播列表里的已有流：不重置进度（重置会把历史续播点清零），仅新输入的 URL 走 [onPlayStream]。 */
    onPlayExistingStream: ((Uri) -> Unit)? = null,
    /** 勾选收藏时回调（URI, 标题）；为 null 时隐藏收藏勾选。 */
    onAddFavorite: ((uri: String, title: String) -> Unit)? = null,
) {
    var inputUrl by remember { mutableStateOf("") }
    var headersInput by remember { mutableStateOf("") }
    var headersExpanded by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var headersErrorMessage by remember { mutableStateOf<String?>(null) }
    var favoriteChecked by remember { mutableStateOf(false) }
    val invalidUrlMessage = stringResource(R.string.network_stream_invalid_url)
    val invalidHeadersMessage = stringResource(R.string.network_stream_headers_error)

    val clipboardManager = LocalClipboardManager.current
    var clipboardUrl by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val clip = clipboardManager.getText()?.text?.trim()
        if (!clip.isNullOrBlank() && isValidStreamUrl(clip)) {
            clipboardUrl = clip
        }
    }

    AlertDialog(
        onDismissRequest = onDismissRequest,
        containerColor = GyroColors.SurfaceVariant,
        titleContentColor = GyroColors.TextPrimary,
        textContentColor = GyroColors.TextSecondary,
        shape = RoundedCornerShape(20.dp),
        icon = {
            Icon(
                imageVector = GyroIcons.Link,
                contentDescription = null,
                tint = GyroColors.Primary,
                modifier = Modifier.size(28.dp),
            )
        },
        title = {
            Text(
                text = stringResource(R.string.network_stream_dialog_title),
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (clipboardUrl != null && inputUrl != clipboardUrl) {
                    SuggestionChip(
                        onClick = {
                            inputUrl = clipboardUrl.orEmpty()
                            errorMessage = null
                        },
                        label = {
                            Text(
                                text = "${stringResource(R.string.network_stream_clipboard_detected)}: ${clipboardUrl?.take(28)}...",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontSize = 12.sp,
                            )
                        },
                        icon = {
                            Icon(
                                imageVector = GyroIcons.Link,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = GyroColors.Primary,
                            )
                        },
                        colors = SuggestionChipDefaults.suggestionChipColors(
                            containerColor = GyroColors.PanelCardElevated,
                            labelColor = GyroColors.TextPrimary,
                        ),
                        border = null,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }

                OutlinedTextField(
                    value = inputUrl,
                    onValueChange = {
                        inputUrl = it
                        if (errorMessage != null) errorMessage = null
                    },
                    label = { Text(stringResource(R.string.network_stream_url_label)) },
                    placeholder = {
                        Text(
                            stringResource(R.string.network_stream_hint),
                            fontSize = 12.sp,
                            color = GyroColors.TextSecondary,
                        )
                    },
                    singleLine = true,
                    isError = errorMessage != null,
                    supportingText = errorMessage?.let { msg ->
                        { Text(msg, color = GyroColors.Error) }
                    },
                    trailingIcon = {
                        if (inputUrl.isNotEmpty()) {
                            IconButton(onClick = { inputUrl = "" }) {
                                Icon(
                                    imageVector = GyroIcons.Close,
                                    contentDescription = stringResource(R.string.action_clear),
                                    tint = GyroColors.TextSecondary,
                                )
                            }
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = GyroColors.TextPrimary,
                        unfocusedTextColor = GyroColors.TextPrimary,
                        focusedBorderColor = GyroColors.Primary,
                        unfocusedBorderColor = GyroColors.PanelDivider,
                        focusedLabelColor = GyroColors.Primary,
                        unfocusedLabelColor = GyroColors.TextSecondary,
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                if (onAddFavorite != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = favoriteChecked,
                            onCheckedChange = { favoriteChecked = it },
                            colors = CheckboxDefaults.colors(checkedColor = GyroColors.Primary),
                        )
                        Text(
                            text = stringResource(R.string.action_add_favorite),
                            style = MaterialTheme.typography.bodyMedium,
                            color = GyroColors.TextPrimary,
                            modifier = Modifier.clickable { favoriteChecked = !favoriteChecked },
                        )
                    }
                }

                Spacer(Modifier.height(4.dp))
                Text(
                    text = (if (headersExpanded) "▾ " else "▸ ") +
                        stringResource(R.string.network_stream_headers_toggle),
                    style = MaterialTheme.typography.labelLarge,
                    color = GyroColors.Primary,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { headersExpanded = !headersExpanded }
                        .padding(vertical = 6.dp),
                )
                AnimatedVisibility(visible = headersExpanded) {
                    OutlinedTextField(
                        value = headersInput,
                        onValueChange = {
                            headersInput = it
                            if (headersErrorMessage != null) headersErrorMessage = null
                        },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.network_stream_headers_hint),
                                fontSize = 12.sp,
                                color = GyroColors.TextSecondary,
                            )
                        },
                        minLines = 2,
                        maxLines = 4,
                        isError = headersErrorMessage != null,
                        supportingText = headersErrorMessage?.let { msg ->
                            { Text(msg, color = GyroColors.Error) }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = GyroColors.TextPrimary,
                            unfocusedTextColor = GyroColors.TextPrimary,
                            focusedBorderColor = GyroColors.Primary,
                            unfocusedBorderColor = GyroColors.PanelDivider,
                            focusedLabelColor = GyroColors.Primary,
                            unfocusedLabelColor = GyroColors.TextSecondary,
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                    )
                }

                if (recentStreams.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = stringResource(R.string.network_stream_recent_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = GyroColors.TextSecondary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(recentStreams, key = { it.uriString }) { item ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = GyroColors.PanelCardElevated,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        (onPlayExistingStream ?: onPlayStream)(item.uriString.toUri())
                                        onDismissRequest()
                                    },
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = GyroIcons.Link,
                                        contentDescription = null,
                                        tint = GyroColors.Primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.title.ifBlank { item.uriString },
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = GyroColors.TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (item.title.isNotBlank()) {
                                            Text(
                                                text = item.uriString,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = GyroColors.TextSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { onDeleteStream(item.uriString.toUri()) },
                                        modifier = Modifier.size(28.dp),
                                    ) {
                                        Icon(
                                            imageVector = GyroIcons.Close,
                                            contentDescription = stringResource(R.string.action_clear),
                                            tint = GyroColors.TextSecondary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = inputUrl.trim()
                    if (!isValidStreamUrl(trimmed)) {
                        errorMessage = invalidUrlMessage
                        return@Button
                    }
                    if (CustomHttpHeaders.validate(headersInput) != null) {
                        headersExpanded = true
                        headersErrorMessage = invalidHeadersMessage
                        return@Button
                    }
                    val headers = CustomHttpHeaders.parse(headersInput)
                    val targetUri = trimmed.toUri()
                    if (onPlayStreamWithHeaders != null) {
                        onPlayStreamWithHeaders(targetUri, headers)
                    } else {
                        onPlayStream(targetUri)
                    }
                    if (favoriteChecked) {
                        onAddFavorite?.invoke(trimmed, "")
                    }
                    onDismissRequest()
                },
                enabled = inputUrl.isNotBlank(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GyroColors.Primary,
                    contentColor = Color.White,
                ),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text(stringResource(R.string.action_play))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismissRequest,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = GyroColors.TextSecondary,
                ),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
        modifier = modifier,
    )
}
