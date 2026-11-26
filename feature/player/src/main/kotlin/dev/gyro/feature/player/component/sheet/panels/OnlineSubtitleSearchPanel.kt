package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.component.sheet.PlayerSheetUiState

@Composable
internal fun OnlineSubtitleSearchPanelContent(
    state: PlayerSheetUiState,
    callbacks: PlayerSheetCallbacks,
) {
    val onlineState = state.onlineSubtitleState
    val defaultQuery = rememberSaveable(state.mediaInfo?.title) {
        stripVideoExtensionForQuery(state.mediaInfo?.title.orEmpty())
    }
    var queryText by rememberSaveable(onlineState.query) {
        mutableStateOf(onlineState.query.ifBlank { defaultQuery })
    }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(defaultQuery) {
        if (!onlineState.hasSearched && !onlineState.isSearching && defaultQuery.isNotBlank()) {
            callbacks.onSearchOnlineSubtitles(defaultQuery)
        }
    }

    val submitSearch: () -> Unit = {
        keyboard?.hide()
        callbacks.onSearchOnlineSubtitles(queryText)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = queryText,
                onValueChange = { queryText = it },
                singleLine = true,
                placeholder = {
                    Text(
                        text = stringResource(R.string.sub_online_search_hint),
                        color = GyroColors.TextMuted,
                        fontSize = 13.sp,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = GyroIcons.Search,
                        contentDescription = null,
                        tint = GyroColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = GyroColors.Primary,
                    unfocusedBorderColor = GyroColors.PanelDivider,
                    focusedTextColor = GyroColors.TextPrimary,
                    unfocusedTextColor = GyroColors.TextPrimary,
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = submitSearch,
                enabled = !onlineState.isSearching && queryText.isNotBlank(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GyroColors.Primary,
                    contentColor = GyroColors.TextPrimary,
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(
                    text = stringResource(R.string.sub_online_search_action),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        if (onlineState.downloadFailed) {
            StatusBanner(
                text = stringResource(R.string.sub_online_download_failed),
                isError = true,
            )
        } else if (onlineState.loadedId != null && onlineState.downloadingId == null) {
            StatusBanner(
                text = stringResource(R.string.sub_online_loaded),
                isError = false,
            )
        }

        when {
            onlineState.isSearching -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 24.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = GyroColors.PrimaryLight,
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.sub_online_searching),
                        color = GyroColors.TextSecondary,
                        fontSize = 13.sp,
                    )
                }
            }

            onlineState.errorMessage != null -> {
                StatusBanner(
                    text = stringResource(R.string.sub_online_error_fmt, onlineState.errorMessage),
                    isError = true,
                )
            }

            onlineState.hasSearched && onlineState.results.isEmpty() -> {
                Text(
                    text = stringResource(R.string.sub_online_empty),
                    color = GyroColors.TextSecondary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 20.dp),
                )
            }

            onlineState.results.isNotEmpty() -> {
                GyroSettingsGroup {
                    onlineState.results.forEachIndexed { index, item ->
                        if (index > 0) GyroGroupDivider()
                        OnlineSubtitleResultRow(
                            item = item,
                            isDownloading = onlineState.downloadingId == item.id,
                            isLoaded = onlineState.loadedId == item.id,
                            enabled = onlineState.downloadingId == null,
                            onClick = { callbacks.onDownloadOnlineSubtitle(item) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OnlineSubtitleResultRow(
    item: OnlineSubtitleItem,
    isDownloading: Boolean,
    isLoaded: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val sourceLabel = if (item.sourceName == "Thunder") {
        stringResource(R.string.sub_online_source_thunder)
    } else {
        item.sourceName
    }
    val subtitleMeta = buildList {
        add(item.extension.uppercase())
        item.languages.firstOrNull()?.let { add(it) }
        add(sourceLabel)
    }.joinToString(" · ")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                color = GyroColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = if (isDownloading) {
                    stringResource(R.string.sub_online_downloading)
                } else {
                    subtitleMeta
                },
                color = if (isDownloading) GyroColors.PrimaryLight else GyroColors.TextSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        when {
            isDownloading -> CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = GyroColors.PrimaryLight,
            )
            isLoaded -> Icon(
                imageVector = GyroIcons.Check,
                contentDescription = null,
                tint = GyroColors.AccentGreenStrong,
                modifier = Modifier.size(20.dp),
            )
            else -> Icon(
                imageVector = GyroIcons.Globe,
                contentDescription = null,
                tint = GyroColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun StatusBanner(
    text: String,
    isError: Boolean,
) {
    val tint = if (isError) GyroColors.AccentOrange else GyroColors.AccentGreenStrong
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(tint.copy(alpha = 0.14f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = text,
            color = tint,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

private fun stripVideoExtensionForQuery(title: String): String {
    val trimmed = title.trim()
    val dot = trimmed.lastIndexOf('.')
    if (dot <= 0) return trimmed
    val ext = trimmed.substring(dot + 1).lowercase()
    val videoExts = setOf("mkv", "mp4", "avi", "mov", "wmv", "flv", "webm", "ts", "m2ts", "rmvb", "m4v", "3gp")
    return if (ext in videoExts) trimmed.substring(0, dot).trim() else trimmed
}
