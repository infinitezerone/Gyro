package dev.gyro.feature.settings.storage

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroActionRow
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroConfirmDialog
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroGroupDivider
import dev.gyro.core.designsystem.component.GyroInfoRow
import dev.gyro.core.designsystem.component.GyroNavigationRow
import dev.gyro.core.designsystem.component.GyroSectionHeader
import dev.gyro.core.designsystem.component.GyroSettingsGroup
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.showTransient
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.model.AppStorageReport
import dev.gyro.core.model.StorageBucketGroup
import dev.gyro.core.model.StorageBucketId
import dev.gyro.core.model.StorageBucketUsage
import kotlinx.coroutines.launch

@Composable
fun StorageManagementScreen(
    viewModel: StorageManagementViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    onNavigateToSubtitleFonts: () -> Unit = {},
) {
    val report by viewModel.report.collectAsStateWithLifecycle()
    val isClearing by viewModel.isClearing.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) {
        viewModel.refresh()
    }

    StorageManagementContent(
        report = report,
        isClearing = isClearing,
        onBack = onBack,
        onClearAllCache = viewModel::clearAllCache,
        onClearBucket = viewModel::clearBucket,
        onNavigateToSubtitleFonts = onNavigateToSubtitleFonts,
        modifier = modifier,
    )
}

@Composable
fun StorageManagementContent(
    report: AppStorageReport?,
    isClearing: Boolean,
    onBack: () -> Unit,
    onClearAllCache: ((Long) -> Unit) -> Unit,
    onClearBucket: (StorageBucketId, (Long) -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    onNavigateToSubtitleFonts: () -> Unit = {},
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbarHostState = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()

    var showClearAllConfirm by remember { mutableStateOf(false) }
    var pendingBucketConfirm by remember { mutableStateOf<StorageBucketUsage?>(null) }

    val totalCacheBytes = report?.totalCacheBytes ?: 0L
    val cacheBuckets = remember(report) {
        report?.buckets?.filter { it.group == StorageBucketGroup.CACHE }.orEmpty()
    }
    val userDataBuckets = remember(report) {
        report?.buckets?.filter { it.group == StorageBucketGroup.USER_DATA }.orEmpty()
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.SettingsFormMaxWidth,
        topBar = {
            GyroFloatingTopBar(
                title = stringResource(R.string.settings_storage_management),
                onBack = onBack,
            )
        },
    ) { contentPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(GyroDimens.SectionGap),
        ) {
            item {
                val overviewValue = when {
                    report == null -> stringResource(R.string.storage_measuring)
                    totalCacheBytes > 0L -> Formatter.formatShortFileSize(context, totalCacheBytes)
                    else -> stringResource(R.string.storage_empty_value)
                }
                val overviewSubtitle = if (totalCacheBytes > 0L) {
                    stringResource(
                        R.string.storage_overview_subtitle_fmt,
                        Formatter.formatShortFileSize(context, totalCacheBytes),
                    )
                } else {
                    stringResource(R.string.storage_overview_empty_subtitle)
                }
                GyroSettingsGroup {
                    GyroInfoRow(
                        title = stringResource(R.string.storage_overview_title),
                        value = overviewValue,
                        icon = GyroIcons.Memory,
                    )
                    GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                    GyroActionRow(
                        title = stringResource(R.string.storage_action_clear_all_cache),
                        subtitle = overviewSubtitle,
                        icon = GyroIcons.Delete,
                        enabled = !isClearing && report != null,
                        onClick = {
                            if (totalCacheBytes > 0L) {
                                showClearAllConfirm = true
                            } else {
                                scope.launch {
                                    snackbarHostState.showTransient(
                                        resources.getString(R.string.settings_clear_cache_empty),
                                    )
                                }
                            }
                        },
                    )
                }
            }

            if (cacheBuckets.isNotEmpty()) {
                item {
                    Column {
                        GyroSectionHeader(title = stringResource(R.string.storage_section_temp_cache))
                        GyroSettingsGroup {
                            cacheBuckets.forEachIndexed { index, bucket ->
                                if (index > 0) GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                                val meta = bucketUiMeta(bucket.id)
                                val title = stringResource(meta.titleRes)
                                StorageBucketRow(
                                    bucket = bucket,
                                    title = title,
                                    subtitle = stringResource(meta.subtitleRes),
                                    icon = meta.icon(),
                                    showChevron = false,
                                    enabled = !isClearing,
                                    onClick = {
                                        if (bucket.bytes > 0L) {
                                            pendingBucketConfirm = bucket
                                        } else {
                                            scope.launch {
                                                snackbarHostState.showTransient(
                                                    resources.getString(R.string.storage_clear_bucket_empty, title),
                                                )
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }

            if (userDataBuckets.isNotEmpty()) {
                item {
                    Column {
                        GyroSectionHeader(title = stringResource(R.string.storage_section_saved_resources))
                        GyroSettingsGroup {
                            userDataBuckets.forEachIndexed { index, bucket ->
                                if (index > 0) GyroGroupDivider(insetStart = GyroDimens.DividerInset)
                                val meta = bucketUiMeta(bucket.id)
                                val title = stringResource(meta.titleRes)
                                val opensFonts = bucket.id == StorageBucketId.SUBTITLE_FONTS
                                StorageBucketRow(
                                    bucket = bucket,
                                    title = title,
                                    subtitle = stringResource(meta.subtitleRes),
                                    icon = meta.icon(),
                                    showChevron = opensFonts,
                                    enabled = !isClearing,
                                    onClick = {
                                        when {
                                            opensFonts -> onNavigateToSubtitleFonts()
                                            bucket.clearable && bucket.bytes > 0L -> pendingBucketConfirm = bucket
                                            bucket.clearable -> scope.launch {
                                                snackbarHostState.showTransient(
                                                    resources.getString(R.string.storage_clear_bucket_empty, title),
                                                )
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showClearAllConfirm) {
        val cacheFormatted = Formatter.formatShortFileSize(context, totalCacheBytes.coerceAtLeast(0L))
        GyroConfirmDialog(
            title = stringResource(R.string.settings_clear_cache_dialog_title),
            message = stringResource(R.string.settings_clear_cache_dialog_msg, cacheFormatted),
            confirmText = stringResource(R.string.settings_clear_cache_confirm),
            onConfirm = {
                showClearAllConfirm = false
                onClearAllCache { freed ->
                    val freedText = Formatter.formatShortFileSize(context, freed.coerceAtLeast(0L))
                    scope.launch {
                        snackbarHostState.showTransient(
                            resources.getString(R.string.settings_clear_cache_done, freedText),
                        )
                    }
                }
            },
            onDismiss = { showClearAllConfirm = false },
            isDestructive = true,
        )
    }

    pendingBucketConfirm?.let { bucket ->
        val meta = bucketUiMeta(bucket.id)
        val bucketTitle = stringResource(meta.titleRes)
        val sizeText = Formatter.formatShortFileSize(context, bucket.bytes.coerceAtLeast(0L))
        val message = when (bucket.id) {
            StorageBucketId.EXTERNAL_SUBTITLES -> stringResource(R.string.storage_clear_external_subs_dialog_msg, sizeText)
            StorageBucketId.CUSTOM_SHADERS -> stringResource(R.string.storage_clear_custom_shaders_dialog_msg, sizeText)
            else -> stringResource(R.string.storage_clear_cache_bucket_dialog_msg, bucketTitle, sizeText)
        }
        GyroConfirmDialog(
            title = stringResource(R.string.storage_clear_bucket_dialog_title, bucketTitle),
            message = message,
            confirmText = stringResource(R.string.settings_clear_cache_confirm),
            onConfirm = {
                pendingBucketConfirm = null
                onClearBucket(bucket.id) { freed ->
                    val freedText = Formatter.formatShortFileSize(context, freed.coerceAtLeast(0L))
                    scope.launch {
                        snackbarHostState.showTransient(
                            resources.getString(R.string.storage_clear_bucket_done, bucketTitle, freedText),
                        )
                    }
                }
            },
            onDismiss = { pendingBucketConfirm = null },
            isDestructive = true,
        )
    }
}

@Composable
private fun StorageBucketRow(
    bucket: StorageBucketUsage,
    title: String,
    subtitle: String,
    icon: ImageVector,
    showChevron: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val sizeText = if (bucket.bytes > 0L) {
        Formatter.formatShortFileSize(context, bucket.bytes)
    } else {
        stringResource(R.string.storage_empty_value)
    }
    val valueText = if (bucket.group == StorageBucketGroup.USER_DATA && bucket.itemCount > 0) {
        stringResource(R.string.storage_count_size_fmt, bucket.itemCount, sizeText)
    } else {
        sizeText
    }
    GyroNavigationRow(
        title = title,
        subtitle = subtitle,
        icon = icon,
        value = valueText,
        valueHighlighted = bucket.bytes > 0L,
        showChevron = showChevron,
        enabled = enabled,
        onClick = onClick,
    )
}

private data class StorageBucketUiMeta(
    val titleRes: Int,
    val subtitleRes: Int,
    val icon: @Composable () -> ImageVector,
)

private fun bucketUiMeta(id: StorageBucketId): StorageBucketUiMeta = when (id) {
    StorageBucketId.THUMBNAIL_CACHE -> StorageBucketUiMeta(
        titleRes = R.string.storage_bucket_thumbnail_title,
        subtitleRes = R.string.storage_bucket_thumbnail_subtitle,
        icon = { GyroIcons.VideoLibrary },
    )
    StorageBucketId.SUBTITLE_CACHE -> StorageBucketUiMeta(
        titleRes = R.string.storage_bucket_subtitle_cache_title,
        subtitleRes = R.string.storage_bucket_subtitle_cache_subtitle,
        icon = { GyroIcons.CloudOutline },
    )
    StorageBucketId.SHADER_CACHE -> StorageBucketUiMeta(
        titleRes = R.string.storage_bucket_shader_cache_title,
        subtitleRes = R.string.storage_bucket_shader_cache_subtitle,
        icon = { GyroIcons.AutoAwesome },
    )
    StorageBucketId.OTHER_CACHE -> StorageBucketUiMeta(
        titleRes = R.string.storage_bucket_other_cache_title,
        subtitleRes = R.string.storage_bucket_other_cache_subtitle,
        icon = { GyroIcons.Folder },
    )
    StorageBucketId.EXTERNAL_SUBTITLES -> StorageBucketUiMeta(
        titleRes = R.string.storage_bucket_external_subs_title,
        subtitleRes = R.string.storage_bucket_external_subs_subtitle,
        icon = { GyroIcons.Subtitles },
    )
    StorageBucketId.SUBTITLE_FONTS -> StorageBucketUiMeta(
        titleRes = R.string.storage_bucket_subtitle_fonts_title,
        subtitleRes = R.string.storage_bucket_subtitle_fonts_subtitle,
        icon = { GyroIcons.Edit },
    )
    StorageBucketId.CUSTOM_SHADERS -> StorageBucketUiMeta(
        titleRes = R.string.storage_bucket_custom_shaders_title,
        subtitleRes = R.string.storage_bucket_custom_shaders_subtitle,
        icon = { GyroIcons.Tune },
    )
}
