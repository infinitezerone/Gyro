package dev.gyro.feature.player.component.sheet.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.gyro.core.common.subtitle.SubtitleQueryParser
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroButtonStyle
import dev.gyro.core.designsystem.component.settings.GyroChip
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import androidx.compose.foundation.text.input.TextFieldState
import dev.gyro.core.designsystem.component.control.GyroSearchBar
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.OnlineSubtitleItem
import dev.gyro.feature.player.component.sheet.PlayerSheetCallbacks
import dev.gyro.feature.player.PlayerOnlineSubtitlePanelUiState
import java.util.Locale

@Composable
internal fun OnlineSubtitleSearchPanelContent(
    state: PlayerOnlineSubtitlePanelUiState,
    callbacks: PlayerSheetCallbacks,
) {
    val onlineState = state.onlineSubtitleState
    val defaultQuery = rememberSaveable(state.mediaTitle) {
        SubtitleQueryParser.parse(state.mediaTitle).searchQuery
    }
    val queryState = remember {
        TextFieldState(onlineState.query.ifBlank { defaultQuery })
    }
    val queryText = queryState.text.toString()
    var selectedSourceFilter by rememberSaveable(onlineState.query) {
        mutableStateOf<String?>(null)
    }
    var selectedLangFilter by rememberSaveable(onlineState.query) {
        mutableStateOf<String?>(null)
    }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(defaultQuery) {
        if (queryState.text.isEmpty() && defaultQuery.isNotBlank()) {
            queryState.edit { replace(0, length, defaultQuery) }
        }
        if (!onlineState.hasSearched && !onlineState.isSearching && defaultQuery.isNotBlank()) {
            callbacks.onSearchOnlineSubtitles(defaultQuery)
        }
    }

    val submitSearch: () -> Unit = {
        keyboard?.hide()
        selectedSourceFilter = null
        selectedLangFilter = null
        callbacks.onSearchOnlineSubtitles(queryText)
    }

    val displayLocale = remember { Locale.getDefault() }
    val sourceCounts = onlineState.results.groupingBy { it.sourceName }.eachCount()
    val sourceFilteredResults = remember(onlineState.results, selectedSourceFilter) {
        if (selectedSourceFilter == null) {
            onlineState.results
        } else {
            onlineState.results.filter { it.sourceName == selectedSourceFilter }
        }
    }
    val itemLanguages = remember(sourceFilteredResults, displayLocale) {
        sourceFilteredResults.associateWith { item ->
            normalizeSubtitleLanguages(item.languages, displayLocale)
        }
    }
    val orderedLanguages = remember(itemLanguages, displayLocale) {
        val counts = linkedMapOf<String, Int>()
        itemLanguages.values.forEach { langs ->
            langs.forEach { lang ->
                counts[lang] = (counts[lang] ?: 0) + 1
            }
        }
        val preferredSelf = Locale.forLanguageTag(displayLocale.language)
            .getDisplayLanguage(displayLocale)
        counts.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, Int>> {
                    it.key == preferredSelf
                }.thenByDescending { it.value }.thenBy { it.key }
            )
            .map { it.key }
    }
    val effectiveLangFilter = selectedLangFilter?.takeIf { it in orderedLanguages }
    val filteredResults = remember(sourceFilteredResults, itemLanguages, effectiveLangFilter) {
        if (effectiveLangFilter == null) {
            sourceFilteredResults
        } else {
            sourceFilteredResults.filter { item ->
                effectiveLangFilter in (itemLanguages[item].orEmpty())
            }
        }
    }
    val failedSources = onlineState.sourceStatuses.filter { it.errorMessage != null }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 360.dp)
            .verticalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GyroSearchBar(
                state = queryState,
                placeholder = stringResource(R.string.sub_online_search_hint),
                onSubmit = submitSearch,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(GyroColors.PanelCard)
                    .clickable(onClick = callbacks.onOpenOnlineSubtitleSources),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GyroIcons.Settings,
                    contentDescription = stringResource(R.string.sub_online_manage_sources),
                    tint = GyroColors.TextSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        if (sourceCounts.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                GyroChip(
                    label = stringResource(R.string.sub_online_filter_all, onlineState.results.size),
                    selected = selectedSourceFilter == null,
                    onClick = { selectedSourceFilter = null },
                )
                sourceCounts.forEach { (sourceName, count) ->
                    GyroChip(
                        label = stringResource(R.string.sub_online_filter_source_fmt, sourceName, count),
                        selected = selectedSourceFilter == sourceName,
                        onClick = { selectedSourceFilter = sourceName },
                    )
                }
            }
        }

        if (orderedLanguages.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                GyroChip(
                    label = stringResource(R.string.sub_online_lang_all),
                    selected = effectiveLangFilter == null,
                    onClick = { selectedLangFilter = null },
                )
                orderedLanguages.forEach { langLabel ->
                    GyroChip(
                        label = langLabel,
                        selected = effectiveLangFilter == langLabel,
                        onClick = { selectedLangFilter = langLabel },
                    )
                }
            }
        }

        if (onlineState.downloadFailed) {
            val errorText = onlineState.downloadError?.let {
                stringResource(R.string.sub_online_download_failed_reason_fmt, it)
            } ?: stringResource(R.string.sub_online_download_failed)
            StatusBanner(
                text = errorText,
                isError = true,
            )
        } else if (failedSources.isNotEmpty() && onlineState.results.isNotEmpty()) {
            StatusBanner(
                text = stringResource(
                    R.string.sub_online_partial_error_fmt,
                    failedSources.joinToString(", ") { it.sourceName },
                ),
                isError = true,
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

            onlineState.noEnabledSources -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    StatusBanner(
                        text = stringResource(R.string.sub_online_no_sources),
                        isError = false,
                    )
                    GyroButton(
                        text = stringResource(R.string.sub_online_sources_title),
                        onClick = callbacks.onOpenOnlineSubtitleSources,
                        style = GyroButtonStyle.Tonal,
                        modifier = Modifier.align(Alignment.End),
                    )
                }
            }

            onlineState.errorMessage != null -> {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatusBanner(
                        text = stringResource(R.string.sub_online_error_fmt, onlineState.errorMessage),
                        isError = true,
                    )
                    TextButton(
                        onClick = submitSearch,
                        modifier = Modifier
                            .align(Alignment.End)
                            .padding(horizontal = 16.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.sub_online_retry),
                            color = GyroColors.PrimaryLight,
                        )
                    }
                }
            }

            onlineState.hasSearched && filteredResults.isEmpty() -> {
                if (onlineState.usedKeywordSearch) {
                    val titleOnly = remember(onlineState.query) {
                        SubtitleQueryParser.parse(onlineState.query).title.trim()
                    }
                    val canRetryTitleOnly = titleOnly.isNotBlank() &&
                        !titleOnly.equals(onlineState.query.trim(), ignoreCase = true)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.sub_online_empty),
                            color = GyroColors.TextSecondary,
                            fontSize = 13.sp,
                        )
                        if (canRetryTitleOnly) {
                            GyroButton(
                                text = stringResource(R.string.sub_online_retry_title_only_fmt, titleOnly),
                                onClick = {
                                    keyboard?.hide()
                                    selectedSourceFilter = null
                                    selectedLangFilter = null
                                    queryState.edit { replace(0, length, titleOnly) }
                                    callbacks.onSearchOnlineSubtitles(titleOnly)
                                },
                                style = GyroButtonStyle.Tonal,
                                modifier = Modifier.align(Alignment.End),
                            )
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        StatusBanner(
                            text = stringResource(R.string.sub_online_hash_only_empty),
                            isError = false,
                        )
                        GyroButton(
                            text = stringResource(R.string.sub_online_sources_title),
                            onClick = callbacks.onOpenOnlineSubtitleSources,
                            style = GyroButtonStyle.Tonal,
                            modifier = Modifier.align(Alignment.End),
                        )
                    }
                }
            }

            filteredResults.isNotEmpty() -> {
                GyroSettingsGroup {
                    filteredResults.forEachIndexed { index, item ->
                        if (index > 0) GyroGroupDivider()
                        OnlineSubtitleResultRow(
                            item = item,
                            isRecommended = index == 0 && filteredResults.size > 1,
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
    isRecommended: Boolean,
    isDownloading: Boolean,
    isLoaded: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val showFileName = item.fileName.isNotBlank() &&
        normalizeForCompare(item.fileName) != normalizeForCompare(item.title)
    val metaLine = buildList {
        item.languages.firstOrNull()?.let { add(it) }
        add(item.sourceName)
    }.joinToString(" · ")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled || isDownloading) 1f else 0.45f)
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
            if (showFileName) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = item.fileName,
                    color = GyroColors.TextMuted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.height(5.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FormatBadge(ext = item.extension)
                if (item.isHashMatch) {
                    HighlightBadge(text = stringResource(R.string.sub_online_exact_match))
                } else if (isRecommended) {
                    HighlightBadge(text = stringResource(R.string.sub_online_recommended))
                }
                Text(
                    text = if (isDownloading) {
                        stringResource(R.string.sub_online_downloading)
                    } else {
                        metaLine
                    },
                    color = if (isDownloading) GyroColors.PrimaryLight else GyroColors.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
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
                imageVector = GyroIcons.ArrowDownward,
                contentDescription = null,
                tint = GyroColors.TextSecondary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun HighlightBadge(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(GyroColors.AccentGreenStrong.copy(alpha = 0.14f))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    ) {
        Text(
            text = text,
            color = GyroColors.AccentGreenStrong,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private fun normalizeForCompare(text: String): String =
    text.substringBeforeLast('.')
        .lowercase()
        .replace(Regex("""[._\-\s]+"""), "")

@Composable
private fun FormatBadge(ext: String) {
    val label = ext.uppercase().ifBlank { "SUB" }
    val isAss = label == "ASS" || label == "SSA"
    val tint = if (isAss) GyroColors.PrimaryLight else GyroColors.TextSecondary
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(tint.copy(alpha = 0.14f))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    ) {
        Text(
            text = label,
            color = tint,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun StatusBanner(
    text: String,
    isError: Boolean,
) {
    val tint = if (isError) GyroColors.Error else GyroColors.AccentGreenStrong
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

private val IGNORED_LANG_TOKENS = setOf("未知", "unknown", "und", "n/a", "none")
private val ISO_LANG_TAG_REGEX = Regex("^[a-z]{2,3}(-[a-z0-9]{2,4})?$")
private val LANG_SPLIT_REGEX = Regex("[/&、,+;|]+")

internal fun normalizeSubtitleLanguages(
    languages: List<String>,
    displayLocale: Locale = Locale.getDefault(),
): Set<String> {
    val result = linkedSetOf<String>()
    for (rawEntry in languages) {
        val trimmed = rawEntry.trim()
        if (trimmed.isEmpty() || trimmed.lowercase(Locale.ROOT) in IGNORED_LANG_TOKENS) continue

        val lowerFull = trimmed.lowercase(Locale.ROOT)
        if (lowerFull.contains("双语") || lowerFull.contains("中英") ||
            lowerFull.contains("简英") || lowerFull.contains("繁英") ||
            lowerFull.contains("英中") || lowerFull.contains("bilingual")
        ) {
            result += localizedLanguageName("zh", displayLocale)
            result += localizedLanguageName("en", displayLocale)
            continue
        }

        val parts = trimmed.split(LANG_SPLIT_REGEX).map { it.trim() }.filter { it.isNotEmpty() }
        for (part in parts) {
            val lower = part.lowercase(Locale.ROOT)
            if (lower in IGNORED_LANG_TOKENS) continue
            val isoCode = when {
                lower == "zh" || lower == "zho" || lower == "chi" || lower == "chs" || lower == "cht" ||
                    lower.startsWith("zh-") || lower.contains("简") || lower.contains("繁") ||
                    lower.contains("中") -> "zh"
                lower == "en" || lower == "eng" || lower.startsWith("en-") || lower.contains("英") -> "en"
                lower == "ja" || lower == "jp" || lower == "jpn" || lower.startsWith("ja-") ||
                    lower.contains("日") -> "ja"
                lower == "ko" || lower == "kr" || lower == "kor" || lower.startsWith("ko-") ||
                    lower.contains("韩") || lower.contains("韓") -> "ko"
                lower == "fr" || lower == "fre" || lower == "fra" || lower.startsWith("fr-") ||
                    lower.contains("法") -> "fr"
                lower == "de" || lower == "ger" || lower == "deu" || lower.startsWith("de-") ||
                    lower.contains("德") -> "de"
                lower == "es" || lower == "spa" || lower.startsWith("es-") || lower.contains("西") -> "es"
                lower == "ru" || lower == "rus" || lower.startsWith("ru-") || lower.contains("俄") -> "ru"
                lower == "pt" || lower == "por" || lower.startsWith("pt-") || lower.contains("葡") -> "pt"
                lower == "it" || lower == "ita" || lower.startsWith("it-") || lower.contains("意") -> "it"
                ISO_LANG_TAG_REGEX.matches(lower) -> {
                    Locale.forLanguageTag(lower).language.takeIf { it.isNotBlank() && it != "und" }
                }
                else -> null
            }
            if (isoCode != null) {
                result += localizedLanguageName(isoCode, displayLocale)
            } else {
                result += part
            }
        }
    }
    return result
}

private fun localizedLanguageName(isoCode: String, displayLocale: Locale): String {
    val name = Locale.forLanguageTag(isoCode).getDisplayLanguage(displayLocale)
    return name.takeIf { it.isNotBlank() && !it.equals(isoCode, ignoreCase = true) }
        ?: isoCode.uppercase(Locale.ROOT)
}
