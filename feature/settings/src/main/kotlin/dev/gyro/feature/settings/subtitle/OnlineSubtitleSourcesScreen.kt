package dev.gyro.feature.settings.subtitle

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.overlay.GyroAlertDialog
import dev.gyro.core.designsystem.component.settings.GyroChip
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.settings.GyroSwitch
import dev.gyro.core.designsystem.component.control.GyroTextField
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.model.CustomOnlineSubtitleSource
import dev.gyro.core.model.OnlineSubtitleSourceConfig
import dev.gyro.core.model.OnlineSubtitleSourceId
import dev.gyro.core.model.UserSettings
import dev.gyro.feature.settings.SettingsViewModel
import java.net.URI
import java.net.URLEncoder
import java.util.UUID

@Composable
fun OnlineSubtitleSourcesScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    OnlineSubtitleSourcesContent(
        settings = settings,
        onBack = onBack,
        onUpdateBuiltInSource = viewModel::setOnlineSubtitleSourceConfig,
        onTestBuiltInSource = viewModel::testOnlineSubtitleSource,
        onUpsertCustomSource = viewModel::upsertCustomOnlineSubtitleSource,
        onRemoveCustomSource = viewModel::removeCustomOnlineSubtitleSource,
        modifier = modifier,
    )
}

@Composable
fun OnlineSubtitleSourcesContent(
    settings: UserSettings,
    onBack: () -> Unit,
    onUpdateBuiltInSource: (OnlineSubtitleSourceId, OnlineSubtitleSourceConfig) -> Unit,
    onUpsertCustomSource: (CustomOnlineSubtitleSource) -> Unit,
    onRemoveCustomSource: (String) -> Unit,
    modifier: Modifier = Modifier,
    onTestBuiltInSource: suspend (OnlineSubtitleSourceId, String) -> Result<Unit> = { _, _ -> Result.success(Unit) },
) {
    var editingBuiltIn by remember { mutableStateOf<OnlineSubtitleSourceId?>(null) }
    var editingCustom by remember { mutableStateOf<CustomOnlineSubtitleSource?>(null) }
    var creatingCustom by remember { mutableStateOf(false) }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.SettingsFormMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.sub_online_sources_title),
                onBack = onBack,
                actions = {
                    IconButton(onClick = { creatingCustom = true }) {
                        Icon(
                            imageVector = GyroIcons.Add,
                            contentDescription = stringResource(R.string.sub_online_custom_add),
                            tint = GyroColors.TextPrimary,
                        )
                    }
                },
            )
        },
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                GyroSettingsGroup {
                    OnlineSubtitleSourceId.entries.forEachIndexed { index, sourceId ->
                        if (index > 0) GyroGroupDivider(insetStart = 16.dp)
                        val config = settings.onlineSubtitleSources[sourceId.key]
                            ?: OnlineSubtitleSourceConfig()
                        val hasKey = config.apiKey.isNotBlank()
                        val isEnabled = sourceId.isEnabled(settings.onlineSubtitleSources[sourceId.key])
                        val rowSubtitle = when {
                            !sourceId.requiresApiKey -> stringResource(R.string.sub_online_source_thunder_desc)
                            hasKey -> "API Key ••••${config.apiKey.takeLast(4)}"
                            else -> stringResource(R.string.sub_online_source_not_configured)
                        }
                        OnlineSubtitleSourceRow(
                            title = sourceId.displayName,
                            subtitle = rowSubtitle,
                            subtitleHighlighted = sourceId.requiresApiKey && hasKey,
                            editable = sourceId.requiresApiKey,
                            checked = isEnabled,
                            onClick = {
                                if (sourceId.requiresApiKey) {
                                    editingBuiltIn = sourceId
                                } else {
                                    onUpdateBuiltInSource(sourceId, config.copy(enabled = !isEnabled))
                                }
                            },
                            onCheckedChange = { checked ->
                                if (sourceId.requiresApiKey && checked && !hasKey) {
                                    editingBuiltIn = sourceId
                                } else {
                                    onUpdateBuiltInSource(sourceId, config.copy(enabled = checked))
                                }
                            },
                        )
                    }
                    settings.customOnlineSubtitleSources.forEach { custom ->
                        GyroGroupDivider(insetStart = 16.dp)
                        OnlineSubtitleSourceRow(
                            title = custom.name,
                            subtitle = if (custom.apiKey.isNotBlank()) {
                                "${custom.searchUrlTemplate} · Key ••••${custom.apiKey.takeLast(4)}"
                            } else {
                                custom.searchUrlTemplate
                            },
                            subtitleHighlighted = false,
                            checked = custom.enabled,
                            onClick = { editingCustom = custom },
                            onCheckedChange = { checked ->
                                onUpsertCustomSource(custom.copy(enabled = checked))
                            },
                        )
                    }
                }
            }
        }
    }

    editingBuiltIn?.let { sourceId ->
        val current = settings.onlineSubtitleSources[sourceId.key] ?: OnlineSubtitleSourceConfig()
        val keyState = remember(sourceId) { TextFieldState(current.apiKey) }
        val scope = rememberCoroutineScope()
        var isTesting by remember(sourceId) { mutableStateOf(false) }
        var testStatus by remember(sourceId) { mutableStateOf<Result<Unit>?>(null) }
        GyroAlertDialog(
            onDismissRequest = { editingBuiltIn = null },
            title = {
                Text(
                    text = sourceId.displayName,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                )
            },
            text = {
                val portalDomain = when (sourceId) {
                    OnlineSubtitleSourceId.THUNDER -> ""
                    OnlineSubtitleSourceId.OPENSUBTITLES -> "opensubtitles.com"
                    OnlineSubtitleSourceId.ASSRT -> "assrt.net"
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    GyroTextField(
                        state = keyState,
                        placeholder = "API Key / Token",
                        showClearButton = true,
                        autoFocus = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    )
                    Text(
                        text = stringResource(R.string.sub_online_builtin_key_source_fmt, portalDomain),
                        fontSize = 11.5.sp,
                        color = GyroColors.TextMuted,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        val statusText = when {
                            isTesting -> stringResource(R.string.sub_online_testing_connection)
                            testStatus?.isSuccess == true -> stringResource(R.string.sub_online_test_ok)
                            testStatus?.isFailure == true -> stringResource(
                                R.string.sub_online_test_failed_fmt,
                                testStatus?.exceptionOrNull()?.message ?: "Error",
                            )
                            else -> ""
                        }
                        Text(
                            text = statusText,
                            fontSize = 12.sp,
                            color = when {
                                testStatus?.isSuccess == true -> GyroColors.AccentGreenStrong
                                testStatus?.isFailure == true -> GyroColors.Error
                                else -> GyroColors.TextSecondary
                            },
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            enabled = !isTesting && keyState.text.isNotBlank(),
                            onClick = {
                                isTesting = true
                                testStatus = null
                                val trimmed = keyState.text.toString().trim()
                                scope.launch {
                                    testStatus = onTestBuiltInSource(sourceId, trimmed)
                                    isTesting = false
                                }
                            },
                        ) {
                            Text(
                                text = stringResource(R.string.sub_online_test_action),
                                color = GyroColors.PrimaryLight,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = keyState.text.toString().trim()
                        onUpdateBuiltInSource(
                            sourceId,
                            current.copy(
                                enabled = trimmed.isNotBlank(),
                                apiKey = trimmed,
                            ),
                        )
                        editingBuiltIn = null
                    },
                ) {
                    Text(
                        text = stringResource(R.string.action_confirm),
                        color = GyroColors.PrimaryLight,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { editingBuiltIn = null }) {
                    Text(
                        text = stringResource(R.string.action_cancel),
                        color = GyroColors.TextSecondary,
                    )
                }
            },
        )
    }

    if (creatingCustom || editingCustom != null) {
        CustomSubtitleSourceDialog(
            initial = editingCustom,
            onDismiss = {
                creatingCustom = false
                editingCustom = null
            },
            onSave = { saved ->
                onUpsertCustomSource(saved)
                creatingCustom = false
                editingCustom = null
            },
            onDelete = editingCustom?.let { target ->
                {
                    onRemoveCustomSource(target.id)
                    editingCustom = null
                }
            },
        )
    }
}

@Composable
private fun CustomSubtitleSourceDialog(
    initial: CustomOnlineSubtitleSource?,
    onDismiss: () -> Unit,
    onSave: (CustomOnlineSubtitleSource) -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    val nameState = remember(initial?.id) { TextFieldState(initial?.name.orEmpty()) }
    val urlTemplateState = remember(initial?.id) { TextFieldState(initial?.searchUrlTemplate.orEmpty()) }
    val apiKeyState = remember(initial?.id) { TextFieldState(initial?.apiKey.orEmpty()) }
    val trimmedUrl = urlTemplateState.text.toString().trim()
    val hasHttp = trimmedUrl.startsWith("http://") || trimmedUrl.startsWith("https://")
    val hasQueryToken = "{query}" in trimmedUrl
    val canSave = hasHttp && hasQueryToken

    GyroAlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = stringResource(
                    if (initial == null) R.string.sub_online_custom_add else R.string.sub_online_custom_edit,
                ),
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.sub_online_custom_url_label),
                    fontSize = 12.sp,
                    color = GyroColors.TextSecondary,
                )
                GyroTextField(
                    state = urlTemplateState,
                    placeholder = stringResource(R.string.sub_online_custom_url_hint),
                    showClearButton = true,
                    autoFocus = true,
                    errorText = if (hasHttp && !hasQueryToken) {
                        stringResource(R.string.sub_online_custom_url_missing_query)
                    } else {
                        null
                    },
                )
                if (hasHttp && !hasQueryToken) {
                    GyroChip(
                        label = "+ {query}",
                        selected = false,
                        onClick = {
                            val sep = when {
                                trimmedUrl.endsWith("=") || trimmedUrl.endsWith("/") -> ""
                                "?" in trimmedUrl -> "&q="
                                else -> "?q="
                            }
                            urlTemplateState.setTextAndPlaceCursorAtEnd("$trimmedUrl$sep{query}")
                        },
                    )
                }
                if (canSave) {
                    Text(
                        text = stringResource(
                            R.string.sub_online_custom_preview_fmt,
                            buildSearchPreview(trimmedUrl),
                        ),
                        fontSize = 11.sp,
                        color = GyroColors.PrimaryLight,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                var showFormat by remember { mutableStateOf(false) }
                Text(
                    text = stringResource(R.string.sub_online_custom_format_title) +
                        if (showFormat) " ▴" else " ▾",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = GyroColors.TextSecondary,
                    modifier = Modifier.clickable { showFormat = !showFormat },
                )
                if (showFormat) {
                    Text(
                        text = stringResource(R.string.sub_online_custom_format_detail),
                        fontSize = 11.sp,
                        color = GyroColors.TextMuted,
                    )
                }
                Text(
                    text = stringResource(R.string.sub_online_custom_name_label),
                    fontSize = 12.sp,
                    color = GyroColors.TextSecondary,
                )
                GyroTextField(
                    state = nameState,
                    placeholder = stringResource(R.string.sub_online_custom_name_hint),
                    showClearButton = true,
                )
                Text(
                    text = stringResource(R.string.sub_online_custom_key_optional),
                    fontSize = 12.sp,
                    color = GyroColors.TextSecondary,
                )
                GyroTextField(
                    state = apiKeyState,
                    placeholder = "API Key / Token",
                    showClearButton = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                )
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text(
                            text = stringResource(R.string.sub_online_custom_delete),
                            color = GyroColors.AccentOrange,
                        )
                    }
                    Spacer(modifier = Modifier.height(0.dp))
                }
                TextButton(
                    enabled = canSave,
                    onClick = {
                        val resolvedName = nameState.text.toString().trim().ifBlank { deriveSourceNameFromUrl(trimmedUrl) }
                        onSave(
                            CustomOnlineSubtitleSource(
                                id = initial?.id ?: UUID.randomUUID().toString(),
                                name = resolvedName,
                                searchUrlTemplate = trimmedUrl,
                                apiKey = apiKeyState.text.toString().trim(),
                                enabled = initial?.enabled ?: true,
                            ),
                        )
                    },
                ) {
                    Text(
                        text = stringResource(R.string.action_confirm),
                        color = if (canSave) GyroColors.PrimaryLight else GyroColors.TextMuted,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    color = GyroColors.TextSecondary,
                )
            }
        },
    )
}

@Composable
private fun OnlineSubtitleSourceRow(
    title: String,
    subtitle: String,
    subtitleHighlighted: Boolean,
    checked: Boolean,
    onClick: () -> Unit,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    editable: Boolean = true,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = GyroTypography.RowTitle,
                color = GyroColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = GyroTypography.Subtitle,
                color = if (subtitleHighlighted) GyroColors.PrimaryLight else GyroColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (editable) {
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = GyroIcons.ChevronRight,
                contentDescription = null,
                tint = GyroColors.TextMuted,
                modifier = Modifier.size(16.dp),
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        GyroSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}

private fun buildSearchPreview(template: String): String {
    val encoded = URLEncoder.encode("Frieren E05", "UTF-8").replace("+", "%20")
    return template.replace("{query}", encoded)
}

private fun deriveSourceNameFromUrl(url: String): String {
    val host = runCatching { URI(url).host }.getOrNull().orEmpty().removePrefix("www.")
    return host.ifBlank { "Subtitle Source" }
}
