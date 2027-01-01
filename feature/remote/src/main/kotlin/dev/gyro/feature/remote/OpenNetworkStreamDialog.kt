package dev.gyro.feature.remote

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalFocusManager
import kotlinx.coroutines.launch
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import kotlinx.coroutines.Job
import dev.gyro.core.data.remote.StreamProbeResult
import dev.gyro.core.designsystem.R
import dev.gyro.core.ui.component.media.FavoriteFolderOption
import dev.gyro.core.ui.component.media.FavoriteTargetPickerSheet
import dev.gyro.core.designsystem.component.overlay.GyroBottomSheet
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroTextField
import dev.gyro.core.designsystem.component.control.expressivePress
import dev.gyro.core.designsystem.component.platform.readPlainText
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.CustomHttpHeaders
import dev.gyro.core.model.ParsedStreamInput
import dev.gyro.core.model.StreamUrlKind
import dev.gyro.core.model.StreamUrlParser

fun isValidStreamUrl(url: String): Boolean = StreamUrlParser.isValidStreamUrl(url)

@Composable
fun OpenNetworkStreamDialog(
    onPlayStream: (Uri) -> Unit,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    initialUrl: String = "",
    initialHeaders: String = "",
    isResolving: Boolean = false,
    favoriteFolders: List<FavoriteFolderOption> = emptyList(),
    onPlayStreamWithHeaders: ((Uri, Map<String, String>) -> Unit)? = null,
    onAddFavorite: ((uri: String, title: String, folderId: String) -> Unit)? = null,
    onAddFavoriteToNewFolder: ((uri: String, title: String, folderName: String) -> Unit)? = null,
    onProbeStreamUrl: (suspend (String, Map<String, String>) -> StreamProbeResult)? = null,
    onSubmitNetworkLink: ((
        url: String,
        headers: Map<String, String>,
        favoriteFolderId: String?,
        newFolderName: String?,
        onDone: () -> Unit,
    ) -> Unit)? = null,
) {
    val inputUrlState = remember(initialUrl) { TextFieldState(initialUrl) }
    val headersInputState = remember(initialHeaders) { TextFieldState(initialHeaders) }
    val inputUrl = inputUrlState.text.toString()
    val headersInput = headersInputState.text.toString()
    var headersExpanded by remember(initialHeaders) { mutableStateOf(initialHeaders.isNotBlank()) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var headersErrorMessage by remember { mutableStateOf<String?>(null) }
    var favoriteChecked by remember { mutableStateOf(false) }
    var curlHeaderCount by remember { mutableStateOf<Int?>(null) }
    var pendingFavoritePlay by remember { mutableStateOf<Pair<String, Map<String, String>>?>(null) }
    var isProbing by remember { mutableStateOf(false) }
    var probeJob by remember { mutableStateOf<Job?>(null) }
    var probeWarning by remember { mutableStateOf<Triple<StreamProbeResult, String, Map<String, String>>?>(null) }

    val invalidUrlMessage = stringResource(R.string.network_stream_invalid_url)
    val nonMediaErrorMessage = stringResource(R.string.network_stream_non_media_error)
    val invalidHeadersMessage = stringResource(R.string.network_stream_headers_error)
    val isBusy = isResolving || isProbing

    val clipboard = LocalClipboard.current
    val coroutineScope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    var clipboardParsed by remember { mutableStateOf<ParsedStreamInput?>(null) }

    LaunchedEffect(Unit) {
        val clip = clipboard.readPlainText()
        if (!clip.isNullOrBlank()) {
            clipboardParsed = StreamUrlParser.parseSmartInput(clip)
        }
    }

    val liveParsed = remember(inputUrl) { StreamUrlParser.parseSmartInput(inputUrl) }
    val urlKind = remember(liveParsed?.url) { liveParsed?.url?.let(StreamUrlParser::classifyStreamUrl) }
    val formatBadge = remember(inputUrl) { StreamUrlParser.detectFormatBadge(inputUrl) }
    val parsedHeaderCount = remember(headersInput) { CustomHttpHeaders.parse(headersInput).size }

    fun applyParsedInput(parsed: ParsedStreamInput) {
        inputUrlState.setTextAndPlaceCursorAtEnd(parsed.url)
        errorMessage = null
        if (parsed.headers.isNotEmpty()) {
            headersInputState.setTextAndPlaceCursorAtEnd(StreamUrlParser.formatHeaders(parsed.headers))
            headersExpanded = true
            headersErrorMessage = null
        }
        curlHeaderCount = if (parsed.fromCurl) parsed.headers.size else null
    }

    LaunchedEffect(inputUrlState) {
        snapshotFlow { inputUrlState.text.toString() }.collect { rawValue ->
            errorMessage = null
            probeJob?.cancel()
            probeJob = null
            isProbing = false
            probeWarning = null
            val smartCurl = StreamUrlParser.parseSmartInput(rawValue)
            if (smartCurl?.fromCurl == true) {
                applyParsedInput(smartCurl)
            } else {
                curlHeaderCount = null
                val stripped = rawValue.replace("\r", "").replace("\n", "")
                if (stripped != rawValue) {
                    inputUrlState.setTextAndPlaceCursorAtEnd(stripped)
                }
            }
        }
    }

    LaunchedEffect(headersInputState) {
        snapshotFlow { headersInputState.text.toString() }.collect {
            if (headersErrorMessage != null) headersErrorMessage = null
            if (probeWarning != null) probeWarning = null
        }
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
            // Pick the target collection inside the current dialog flow first, then jump to the player, so the picker is not buried underneath after playback starts.
            pendingFavoritePlay = url to headers
        } else {
            dispatchPlay(url, headers)
        }
    }

    fun submitPlay() {
        if (isBusy) return
        val resolved = StreamUrlParser.parseSmartInput(inputUrl)
        if (resolved == null) {
            errorMessage = invalidUrlMessage
            return
        }
        val kind = StreamUrlParser.classifyStreamUrl(resolved.url)
        if (kind == StreamUrlKind.NON_MEDIA_FILE) {
            errorMessage = nonMediaErrorMessage
            return
        }
        if (CustomHttpHeaders.validate(headersInput) != null) {
            headersExpanded = true
            headersErrorMessage = invalidHeadersMessage
            return
        }
        val manualHeaders = CustomHttpHeaders.parse(headersInput)
        val mergedHeaders = if (manualHeaders.isNotEmpty()) manualHeaders else resolved.headers
        if (onProbeStreamUrl != null && kind == StreamUrlKind.UNKNOWN_HTTP) {
            probeWarning = null
            isProbing = true
            probeJob?.cancel()
            probeJob = coroutineScope.launch {
                try {
                    when (val result = onProbeStreamUrl(resolved.url, mergedHeaders)) {
                        StreamProbeResult.Ok -> playResolved(resolved.url, mergedHeaders)
                        else -> probeWarning = Triple(result, resolved.url, mergedHeaders)
                    }
                } finally {
                    isProbing = false
                    probeJob = null
                }
            }
            return
        }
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
        title = stringResource(R.string.network_stream_sheet_title),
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

            GyroTextField(
                state = inputUrlState,
                placeholder = stringResource(R.string.network_stream_url_placeholder),
                errorText = errorMessage ?: if (urlKind == StreamUrlKind.NON_MEDIA_FILE) nonMediaErrorMessage else null,
                showClearButton = true,
                trailingContent = {
                    IconButton(
                        onClick = {
                            coroutineScope.launch {
                                val clip = clipboard.readPlainText().orEmpty()
                                val parsed = StreamUrlParser.parseSmartInput(clip)
                                if (parsed != null) {
                                    applyParsedInput(parsed)
                                } else if (clip.isNotBlank()) {
                                    inputUrlState.setTextAndPlaceCursorAtEnd(
                                        clip.trim().replace("\r", "").replace("\n", ""),
                                    )
                                    errorMessage = null
                                }
                            }
                        },
                        modifier = Modifier.size(24.dp),
                    ) {
                        Icon(
                            imageVector = GyroIcons.ContentCopy,
                            contentDescription = stringResource(R.string.network_stream_action_paste),
                            tint = if (clipSuggestion != null) GyroColors.Primary else GyroColors.TextSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                },
                autoFocus = true,
                singleLine = false,
                minLines = 1,
                maxLines = 3,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
                onKeyboardAction = KeyboardActionHandler { submitPlay() },
            )

            if (inputUrl.isNotBlank() && (formatBadge != null || curlHeaderCount != null || liveParsed?.schemeInferred == true)) {
                Spacer(Modifier.height(8.dp))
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

            probeWarning?.let { (result, warnedUrl, warnedHeaders) ->
                val warningText = when (result) {
                    is StreamProbeResult.NotMediaHtml -> stringResource(R.string.network_stream_probe_html_warning)
                    is StreamProbeResult.HttpError -> stringResource(
                        R.string.network_stream_probe_http_error_fmt,
                        result.code,
                    )
                    is StreamProbeResult.NetworkError -> stringResource(R.string.network_stream_probe_network_error)
                    StreamProbeResult.Ok -> ""
                }
                if (warningText.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(GyroColors.Error.copy(alpha = 0.10f))
                            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = GyroIcons.Error,
                            contentDescription = null,
                            tint = GyroColors.Error,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = warningText,
                            fontSize = 12.sp,
                            color = GyroColors.Error,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    probeWarning = null
                                    playResolved(warnedUrl, warnedHeaders)
                                }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.network_stream_play_anyway),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = GyroColors.Error,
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
                append(stringResource(R.string.network_stream_headers_label))
                if (parsedHeaderCount > 0) {
                    append(" · ")
                    append(parsedHeaderCount)
                }
            }
            Spacer(Modifier.height(14.dp))
            val headersHighlight = headersExpanded || parsedHeaderCount > 0
            val headersColor = if (headersHighlight) GyroColors.Primary else GyroColors.TextSecondary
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
                    tint = headersColor,
                    modifier = Modifier
                        .size(16.dp)
                        .rotate(headersChevronRotation),
                )
                Text(
                    text = headersToggleTitle,
                    fontSize = 13.sp,
                    color = headersColor,
                    fontWeight = FontWeight.Medium,
                )
            }

            AnimatedVisibility(visible = headersExpanded) {
                Column(modifier = Modifier.padding(top = 6.dp)) {
                    GyroTextField(
                        state = headersInputState,
                        placeholder = stringResource(R.string.network_stream_headers_hint),
                        singleLine = false,
                        minLines = 2,
                        maxLines = 4,
                        errorText = headersErrorMessage,
                    )
                }
            }

            Spacer(Modifier.height(20.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onAddFavorite != null) {
                    val favInteraction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .expressivePress(
                                interactionSource = favInteraction,
                                pressedScale = 0.94f,
                            )
                            .clip(CircleShape)
                            .background(
                                if (favoriteChecked) {
                                    GyroColors.Primary.copy(alpha = 0.14f)
                                } else {
                                    GyroColors.SurfaceVariant
                                },
                            )
                            .clickable(
                                interactionSource = favInteraction,
                                indication = null,
                                role = Role.Button,
                                onClick = { favoriteChecked = !favoriteChecked },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = GyroIcons.Star,
                            contentDescription = stringResource(R.string.action_add_favorite),
                            tint = if (favoriteChecked) GyroColors.Primary else GyroColors.TextSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                GyroButton(
                    text = stringResource(
                        when {
                            isBusy -> R.string.remote_loading
                            favoriteChecked -> R.string.network_stream_play_and_favorite
                            else -> R.string.action_play
                        },
                    ),
                    icon = if (isBusy) null else GyroIcons.Play,
                    enabled = liveParsed != null && urlKind != StreamUrlKind.NON_MEDIA_FILE && !isBusy,
                    onClick = { submitPlay() },
                    height = 48.dp,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
