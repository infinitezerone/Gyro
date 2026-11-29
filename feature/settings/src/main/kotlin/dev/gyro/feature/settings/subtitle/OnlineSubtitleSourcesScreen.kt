package dev.gyro.feature.settings.subtitle

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroAlertDialog
import dev.gyro.core.designsystem.component.GyroButton
import dev.gyro.core.designsystem.component.GyroButtonStyle
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroNavigationRow
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroSwitchRow
import dev.gyro.core.designsystem.component.GyroTextField
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.CustomOnlineSubtitleSource
import dev.gyro.core.model.OnlineSubtitleSourceConfig
import dev.gyro.core.model.OnlineSubtitleSourceId
import dev.gyro.core.model.UserSettings
import dev.gyro.feature.settings.SettingsViewModel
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
                Column {
                    GyroSectionHeader(title = stringResource(R.string.sub_online_builtin_sources_section))
                    GyroSettingsGroup {
                        OnlineSubtitleSourceId.entries.forEachIndexed { index, sourceId ->
                            if (index > 0) GyroGroupDivider()
                            val config = settings.onlineSubtitleSources[sourceId.key]
                                ?: OnlineSubtitleSourceConfig()
                            val descRes = when (sourceId) {
                                OnlineSubtitleSourceId.OPENSUBTITLES ->
                                    R.string.sub_online_source_opensubtitles_desc
                                OnlineSubtitleSourceId.ASSRT ->
                                    R.string.sub_online_source_assrt_desc
                            }
                            val hasKey = config.apiKey.isNotBlank()
                            GyroSwitchRow(
                                title = sourceId.displayName,
                                subtitle = stringResource(descRes),
                                checked = config.enabled && hasKey,
                                onCheckedChange = { checked ->
                                    if (checked && !hasKey) {
                                        editingBuiltIn = sourceId
                                    } else {
                                        onUpdateBuiltInSource(sourceId, config.copy(enabled = checked))
                                    }
                                },
                            )
                            GyroGroupDivider(insetStart = 16.dp)
                            GyroNavigationRow(
                                title = stringResource(R.string.sub_online_source_key_label),
                                value = if (hasKey) {
                                    "••••${config.apiKey.takeLast(4)}"
                                } else {
                                    stringResource(R.string.sub_online_source_not_configured)
                                },
                                valueHighlighted = hasKey,
                                onClick = { editingBuiltIn = sourceId },
                            )
                        }
                    }
                }
            }

            item {
                Column {
                    GyroSectionHeader(
                        title = stringResource(R.string.sub_online_custom_sources_section),
                        actionLabel = stringResource(R.string.sub_online_custom_add),
                        onActionClick = { creatingCustom = true },
                    )
                    if (settings.customOnlineSubtitleSources.isEmpty()) {
                        GyroSettingsGroup {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.sub_online_custom_empty),
                                    fontSize = 13.sp,
                                    color = GyroColors.TextSecondary,
                                    lineHeight = 19.sp,
                                )
                                GyroButton(
                                    text = stringResource(R.string.sub_online_custom_add),
                                    onClick = { creatingCustom = true },
                                    style = GyroButtonStyle.Tonal,
                                )
                            }
                        }
                    } else {
                        GyroSettingsGroup {
                            settings.customOnlineSubtitleSources.forEachIndexed { index, custom ->
                                if (index > 0) GyroGroupDivider()
                                GyroSwitchRow(
                                    title = custom.name,
                                    subtitle = custom.searchUrlTemplate,
                                    checked = custom.enabled,
                                    onCheckedChange = { checked ->
                                        onUpsertCustomSource(custom.copy(enabled = checked))
                                    },
                                )
                                GyroGroupDivider(insetStart = 16.dp)
                                GyroNavigationRow(
                                    title = stringResource(R.string.sub_online_custom_edit),
                                    value = if (custom.apiKey.isNotBlank()) "Key ••••${custom.apiKey.takeLast(4)}" else null,
                                    onClick = { editingCustom = custom },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    editingBuiltIn?.let { sourceId ->
        val current = settings.onlineSubtitleSources[sourceId.key] ?: OnlineSubtitleSourceConfig()
        var keyText by remember(sourceId) { mutableStateOf(current.apiKey) }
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
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.sub_online_source_key_hint),
                        fontSize = 12.sp,
                        color = GyroColors.TextSecondary,
                    )
                    GyroTextField(
                        value = keyText,
                        onValueChange = { keyText = it },
                        placeholder = "API Key / Token",
                        showClearButton = true,
                        autoFocus = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val trimmed = keyText.trim()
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
    var name by remember(initial?.id) { mutableStateOf(initial?.name.orEmpty()) }
    var urlTemplate by remember(initial?.id) { mutableStateOf(initial?.searchUrlTemplate.orEmpty()) }
    var apiKey by remember(initial?.id) { mutableStateOf(initial?.apiKey.orEmpty()) }
    val canSave = name.isNotBlank() &&
        (urlTemplate.trim().startsWith("http://") || urlTemplate.trim().startsWith("https://"))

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
                    text = stringResource(R.string.sub_online_custom_name_label),
                    fontSize = 12.sp,
                    color = GyroColors.TextSecondary,
                )
                GyroTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = stringResource(R.string.sub_online_custom_name_hint),
                    showClearButton = true,
                    autoFocus = true,
                )
                Text(
                    text = stringResource(R.string.sub_online_custom_url_label),
                    fontSize = 12.sp,
                    color = GyroColors.TextSecondary,
                )
                GyroTextField(
                    value = urlTemplate,
                    onValueChange = { urlTemplate = it },
                    placeholder = stringResource(R.string.sub_online_custom_url_hint),
                    showClearButton = true,
                )
                Text(
                    text = stringResource(R.string.sub_online_custom_url_helper),
                    fontSize = 11.sp,
                    color = GyroColors.TextMuted,
                )
                Text(
                    text = stringResource(R.string.sub_online_custom_key_optional),
                    fontSize = 12.sp,
                    color = GyroColors.TextSecondary,
                )
                GyroTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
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
                        onSave(
                            CustomOnlineSubtitleSource(
                                id = initial?.id ?: UUID.randomUUID().toString(),
                                name = name.trim(),
                                searchUrlTemplate = urlTemplate.trim(),
                                apiKey = apiKey.trim(),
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
