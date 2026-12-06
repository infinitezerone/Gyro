package dev.gyro.feature.home

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.FavoriteFolderOption
import dev.gyro.core.designsystem.component.FavoriteTargetPickerSheet
import dev.gyro.core.designsystem.component.GyroBottomSheet
import dev.gyro.core.designsystem.component.GyroButton
import dev.gyro.core.designsystem.component.GyroTextField
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.CustomHttpHeaders
import dev.gyro.core.model.PlaybackProgress

private val QUICK_SCHEMES = listOf("https://", "http://", "rtsp://", "rtmp://")
private val QUICK_HEADER_TEMPLATES = listOf("Referer", "User-Agent", "Cookie")

fun isValidStreamUrl(url: String): Boolean = StreamUrlParser.isValidStreamUrl(url)

@Composable
fun OpenNetworkStreamDialog(
    onPlayStream: (Uri) -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    initialUrl: String = "",
    initialHeaders: String = "",
    isResolving: Boolean = false,
    recentStreams: List<PlaybackProgress> = emptyList(),
    favoriteFolders: List<FavoriteFolderOption> = emptyList(),
    onPlayStreamWithHeaders: ((Uri, Map<String, String>) -> Unit)? = null,
    onAddFavorite: ((uri: String, title: String, folderId: String) -> Unit)? = null,
    onAddFavoriteToNewFolder: ((uri: String, title: String, folderName: String) -> Unit)? = null,
    onSubmitNetworkLink: ((
        url: String,
        headers: Map<String, String>,
        favoriteFolderId: String?,
        newFolderName: String?,
        onDone: () -> Unit,
    ) -> Unit)? = null,
) {
    var inputUrl by remember(initialUrl) { mutableStateOf(initialUrl) }
    var headersInput by remember(initialHeaders) { mutableStateOf(initialHeaders) }
    var headersExpanded by remember(initialHeaders) { mutableStateOf(initialHeaders.isNotBlank()) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var headersErrorMessage by remember { mutableStateOf<String?>(null) }
    var favoriteChecked by remember { mutableStateOf(false) }
    var curlHeaderCount by remember { mutableStateOf<Int?>(null) }
    var pendingFavoritePlay by remember { mutableStateOf<Pair<String, Map<String, String>>?>(null) }

    val invalidUrlMessage = stringResource(R.string.network_stream_invalid_url)
    val invalidHeadersMessage = stringResource(R.string.network_stream_headers_error)

    val clipboardManager = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    var clipboardParsed by remember { mutableStateOf<ParsedStreamInput?>(null) }
    var clipboardChecked by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val clip = clipboardManager.getText()?.text
        if (!clip.isNullOrBlank()) {
            clipboardParsed = StreamUrlParser.parseSmartInput(clip)
        }
        clipboardChecked = true
    }

    val liveParsed = remember(inputUrl) { StreamUrlParser.parseSmartInput(inputUrl) }
    val formatBadge = remember(inputUrl) { StreamUrlParser.detectFormatBadge(inputUrl) }
    val parsedHeaderCount = remember(headersInput) { CustomHttpHeaders.parse(headersInput).size }

    fun applyParsedInput(parsed: ParsedStreamInput) {
        inputUrl = parsed.url
        errorMessage = null
        if (parsed.headers.isNotEmpty()) {
            headersInput = StreamUrlParser.formatHeaders(parsed.headers)
            headersExpanded = true
            headersErrorMessage = null
        }
        curlHeaderCount = if (parsed.fromCurl) parsed.headers.size else null
    }

    fun dispatchPlay(
        url: String,
        headers: Map<String, String>,
        favoriteFolderId: String? = null,
        newFolderName: String? = null,
    ) {
        if (onSubmitNetworkLink != null) {
            onSubmitNetworkLink(url, headers, favoriteFolderId, newFolderName, onDismissRequest)
            return
        }
        val title = StreamUrlParser.inferTitleFromUrl(url)
        when {
            !newFolderName.isNullOrBlank() -> onAddFavoriteToNewFolder?.invoke(url, title, newFolderName)
            favoriteFolderId != null -> onAddFavorite?.invoke(url, title, favoriteFolderId)
        }
        val targetUri = url.toUri()
        if (onPlayStreamWithHeaders != null) {
            onPlayStreamWithHeaders(targetUri, headers)
        } else {
            onPlayStream(targetUri)
        }
        onDismissRequest()
    }

    fun playResolved(url: String, headers: Map<String, String>) {
        if (favoriteChecked && (onSubmitNetworkLink != null || onAddFavorite != null)) {
            // 先在当前弹窗流内选好目标合集，再跳转播放器，避免起播后选择器被压在底层。
            pendingFavoritePlay = url to headers
        } else {
            dispatchPlay(url, headers)
        }
    }

    fun submitPlay() {
        if (isResolving) return
        val resolved = StreamUrlParser.parseSmartInput(inputUrl)
        if (resolved == null) {
            errorMessage = invalidUrlMessage
            return
        }
        if (CustomHttpHeaders.validate(headersInput) != null) {
            headersExpanded = true
            headersErrorMessage = invalidHeadersMessage
            return
        }
        val manualHeaders = CustomHttpHeaders.parse(headersInput)
        val mergedHeaders = if (manualHeaders.isNotEmpty()) manualHeaders else resolved.headers
        playResolved(resolved.url, mergedHeaders)
    }

    pendingFavoritePlay?.let { (url, headers) ->
        FavoriteTargetPickerSheet(
            folders = favoriteFolders,
            onPickFolder = { parentId ->
                pendingFavoritePlay = null
                dispatchPlay(url, headers, favoriteFolderId = parentId)
            },
            onCreateNewFolder = { folderName ->
                pendingFavoritePlay = null
                dispatchPlay(url, headers, newFolderName = folderName)
            },
            onDismiss = { pendingFavoritePlay = null },
        )
    }

    GyroBottomSheet(
        title = stringResource(R.string.network_stream_dialog_title),
        onDismissRequest = onDismissRequest,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            val clipSuggestion = clipboardParsed
            val showClipboardCard = clipSuggestion != null && inputUrl.trim() != clipSuggestion.url
            if (showClipboardCard && clipSuggestion != null) {
                ClipboardSuggestionCard(
                    parsed = clipSuggestion,
                    onFill = {
                        focusManager.clearFocus()
                        applyParsedInput(clipSuggestion)
                    },
                    onPlayNow = {
                        focusManager.clearFocus()
                        playResolved(clipSuggestion.url, clipSuggestion.headers)
                    },
                )
                Spacer(Modifier.height(12.dp))
            }

            GyroTextField(
                value = inputUrl,
                onValueChange = { rawValue ->
                    errorMessage = null
                    val smartCurl = StreamUrlParser.parseSmartInput(rawValue)
                    if (smartCurl?.fromCurl == true) {
                        applyParsedInput(smartCurl)
                    } else {
                        curlHeaderCount = null
                        inputUrl = rawValue.replace("\r", "").replace("\n", "")
                    }
                },
                label = stringResource(R.string.network_stream_url_label),
                placeholder = stringResource(R.string.network_stream_hint),
                errorText = errorMessage,
                showClearButton = true,
                autoFocus = clipboardChecked && clipboardParsed == null,
                singleLine = false,
                minLines = 1,
                maxLines = 3,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(onGo = { submitPlay() }),
            )

            Spacer(Modifier.height(8.dp))

            if (inputUrl.isBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!showClipboardCard) {
                        QuickActionPill(
                            label = stringResource(R.string.network_stream_action_paste),
                            icon = GyroIcons.ContentCopy,
                            highlighted = true,
                            onClick = {
                                val clip = clipboardManager.getText()?.text.orEmpty()
                                val parsed = StreamUrlParser.parseSmartInput(clip)
                                if (parsed != null) {
                                    applyParsedInput(parsed)
                                } else if (clip.isNotBlank()) {
                                    inputUrl = clip.trim().replace("\r", "").replace("\n", "")
                                    errorMessage = null
                                }
                            },
                        )
                    }
                    QUICK_SCHEMES.forEach { scheme ->
                        QuickActionPill(
                            label = scheme,
                            onClick = {
                                inputUrl = scheme
                                errorMessage = null
                            },
                        )
                    }
                }
                if (recentStreams.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.network_recent_streams_section),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = GyroColors.TextSecondary,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        recentStreams.take(4).forEach { record ->
                            val rawTitle = StreamUrlParser.cleanStoredStreamTitle(record.title, record.uriString)
                            val pillLabel = if (rawTitle.length > 24) {
                                rawTitle.take(24) + "…"
                            } else {
                                rawTitle
                            }
                            QuickActionPill(
                                label = pillLabel,
                                icon = GyroIcons.Link,
                                onClick = {
                                    inputUrl = record.uriString
                                    headersInput = record.httpHeadersRaw
                                    headersExpanded = record.httpHeadersRaw.isNotBlank()
                                    errorMessage = null
                                },
                            )
                        }
                    }
                }
            } else if (formatBadge != null || curlHeaderCount != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (formatBadge != null) {
                        Text(
                            text = formatBadge.label,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = GyroColors.Primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(GyroColors.Primary.copy(alpha = 0.12f))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                    when {
                        curlHeaderCount != null -> {
                            Text(
                                text = stringResource(
                                    R.string.network_stream_curl_parsed_fmt,
                                    curlHeaderCount ?: 0,
                                ),
                                fontSize = 12.sp,
                                color = GyroColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        liveParsed?.schemeInferred == true -> {
                            Text(
                                text = stringResource(
                                    R.string.network_stream_scheme_inferred_fmt,
                                    liveParsed.url,
                                ),
                                fontSize = 12.sp,
                                color = GyroColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            val headersChevronRotation by animateFloatAsState(
                targetValue = if (headersExpanded) 90f else 0f,
                animationSpec = tween(durationMillis = 180),
                label = "StreamHeadersChevronRotation",
            )
            val headersToggleTitle = buildString {
                append(stringResource(R.string.network_stream_headers_toggle))
                if (parsedHeaderCount > 0) {
                    append(" · ")
                    append(parsedHeaderCount)
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            focusManager.clearFocus()
                            headersExpanded = !headersExpanded
                        }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = GyroIcons.ChevronRight,
                        contentDescription = null,
                        tint = GyroColors.Primary,
                        modifier = Modifier
                            .size(16.dp)
                            .rotate(headersChevronRotation),
                    )
                    Text(
                        text = headersToggleTitle,
                        fontSize = 13.sp,
                        color = GyroColors.Primary,
                        fontWeight = FontWeight.Medium,
                    )
                }
                if (onAddFavorite != null) {
                    QuickActionPill(
                        label = stringResource(R.string.action_add_favorite),
                        icon = GyroIcons.Star,
                        highlighted = favoriteChecked,
                        onClick = { favoriteChecked = !favoriteChecked },
                    )
                }
            }

            AnimatedVisibility(visible = headersExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        QUICK_HEADER_TEMPLATES.forEach { headerKey ->
                            QuickActionPill(
                                label = "+ $headerKey",
                                onClick = {
                                    val prefix = "$headerKey:"
                                    val alreadyExists = headersInput.lineSequence().any {
                                        it.trimStart().startsWith(prefix, ignoreCase = true)
                                    }
                                    if (!alreadyExists) {
                                        headersInput = if (headersInput.isBlank()) {
                                            "$headerKey: "
                                        } else {
                                            headersInput.trimEnd() + "\n$headerKey: "
                                        }
                                        headersErrorMessage = null
                                    }
                                },
                            )
                        }
                    }
                    GyroTextField(
                        value = headersInput,
                        onValueChange = {
                            headersInput = it
                            if (headersErrorMessage != null) headersErrorMessage = null
                        },
                        placeholder = stringResource(R.string.network_stream_headers_hint),
                        singleLine = false,
                        minLines = 2,
                        maxLines = 4,
                        errorText = headersErrorMessage,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            GyroButton(
                text = stringResource(if (isResolving) R.string.remote_loading else R.string.action_play),
                icon = if (isResolving) null else GyroIcons.Play,
                enabled = liveParsed != null && !isResolving,
                onClick = { submitPlay() },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun ClipboardSuggestionCard(
    parsed: ParsedStreamInput,
    onFill: () -> Unit,
    onPlayNow: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = GyroColors.Primary.copy(alpha = 0.08f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = GyroIcons.Link,
                contentDescription = null,
                tint = GyroColors.Primary,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (parsed.fromCurl) {
                        stringResource(R.string.network_stream_clipboard_curl_fmt, parsed.headers.size)
                    } else {
                        stringResource(R.string.network_stream_clipboard_detected)
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = GyroColors.Primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = parsed.url,
                    fontSize = 12.sp,
                    color = GyroColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            QuickActionPill(
                label = stringResource(R.string.network_stream_action_fill),
                onClick = onFill,
            )
            Spacer(Modifier.width(6.dp))
            QuickActionPill(
                label = stringResource(R.string.network_stream_action_paste_play),
                highlighted = true,
                onClick = onPlayNow,
            )
        }
    }
}

@Composable
private fun QuickActionPill(
    label: String,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    highlighted: Boolean = false,
) {
    val bgColor = if (highlighted) {
        GyroColors.Primary.copy(alpha = 0.14f)
    } else {
        GyroColors.SurfaceVariant
    }
    val textColor = if (highlighted) GyroColors.Primary else GyroColors.TextSecondary

    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = textColor,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = textColor,
            maxLines = 1,
        )
    }
}
