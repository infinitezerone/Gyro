package dev.gyro.feature.settings.storage

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroButtonStyle
import dev.gyro.core.designsystem.component.overlay.GyroConfirmDialog
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.settings.GyroGroupDivider
import dev.gyro.core.designsystem.component.settings.GyroSectionHeader
import dev.gyro.core.designsystem.component.settings.GyroSettingsGroup
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.CyberMint
import dev.gyro.core.designsystem.theme.CyberMintDark
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.designsystem.theme.GyroDimens
import dev.gyro.core.designsystem.theme.GyroTypography
import dev.gyro.core.designsystem.theme.SpinGold
import dev.gyro.core.designsystem.theme.SpinGoldDark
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
    onNavigateToDownloads: () -> Unit = {},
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
        onNavigateToDownloads = onNavigateToDownloads,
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
    onNavigateToDownloads: () -> Unit = {},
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
                StorageOverviewCard(
                    report = report,
                    isClearing = isClearing,
                    onRequestClearAllCache = { showClearAllConfirm = true },
                )
            }

            if (cacheBuckets.isNotEmpty()) {
                item {
                    Column {
                        GyroSectionHeader(title = stringResource(R.string.storage_section_temp_cache))
                        GyroSettingsGroup {
                            cacheBuckets.forEachIndexed { index, bucket ->
                                if (index > 0) GyroGroupDivider(insetStart = 38.dp)
                                val meta = bucketUiMeta(bucket.id)
                                StorageBucketCleanupRow(
                                    bucket = bucket,
                                    title = stringResource(meta.titleRes),
                                    subtitle = stringResource(meta.subtitleRes),
                                    dotColor = meta.color(),
                                    actionLabel = stringResource(R.string.storage_action_clear_short),
                                    actionStyle = GyroButtonStyle.Tonal,
                                    actionEnabled = !isClearing && bucket.bytes > 0L,
                                    onActionClick = { pendingBucketConfirm = bucket },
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
                                if (index > 0) GyroGroupDivider(insetStart = 38.dp)
                                val meta = bucketUiMeta(bucket.id)
                                val isManageOnly = bucket.id == StorageBucketId.OFFLINE_DOWNLOADS
                                StorageBucketCleanupRow(
                                    bucket = bucket,
                                    title = stringResource(meta.titleRes),
                                    subtitle = stringResource(meta.subtitleRes),
                                    dotColor = meta.color(),
                                    actionLabel = stringResource(
                                        if (isManageOnly) {
                                            R.string.downloads_manage_action
                                        } else {
                                            R.string.storage_action_clear_short
                                        },
                                    ),
                                    actionStyle = if (isManageOnly) {
                                        GyroButtonStyle.Tonal
                                    } else {
                                        GyroButtonStyle.Destructive
                                    },
                                    actionEnabled = if (isManageOnly) {
                                        !isClearing
                                    } else {
                                        !isClearing && bucket.clearable && bucket.bytes > 0L
                                    },
                                    onActionClick = {
                                        if (isManageOnly) {
                                            onNavigateToDownloads()
                                        } else {
                                            pendingBucketConfirm = bucket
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
            StorageBucketId.LOCAL_DANMAKU -> stringResource(R.string.storage_clear_local_danmaku_dialog_msg, sizeText)
            StorageBucketId.CUSTOM_SHADERS -> stringResource(R.string.storage_clear_custom_shaders_dialog_msg, sizeText)
            StorageBucketId.AI_SUBTITLE_MODELS -> stringResource(R.string.storage_clear_ai_models_dialog_msg, sizeText)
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
private fun StorageOverviewCard(
    report: AppStorageReport?,
    isClearing: Boolean,
    onRequestClearAllCache: () -> Unit,
) {
    val context = LocalContext.current
    val totalManagedBytes = report?.totalManagedBytes ?: 0L
    val totalCacheBytes = report?.totalCacheBytes ?: 0L
    val totalUserDataBytes = report?.totalUserDataBytes ?: 0L

    val totalText = when {
        report == null -> stringResource(R.string.storage_measuring)
        totalManagedBytes > 0L -> Formatter.formatShortFileSize(context, totalManagedBytes)
        else -> stringResource(R.string.storage_empty_value)
    }
    val cacheText = if (totalCacheBytes > 0L) {
        Formatter.formatShortFileSize(context, totalCacheBytes)
    } else {
        stringResource(R.string.storage_empty_value)
    }
    val savedText = if (totalUserDataBytes > 0L) {
        Formatter.formatShortFileSize(context, totalUserDataBytes)
    } else {
        stringResource(R.string.storage_empty_value)
    }

    val nonEmptyBuckets = remember(report) {
        report?.buckets?.filter { it.bytes > 0L }.orEmpty()
    }
    val segmentWeights = remember(nonEmptyBuckets, totalManagedBytes) {
        if (totalManagedBytes <= 0L || nonEmptyBuckets.isEmpty()) {
            emptyList()
        } else {
            val raw = nonEmptyBuckets.map { bucket ->
                (bucket.bytes.toFloat() / totalManagedBytes.toFloat()).coerceAtLeast(0.04f)
            }
            val sum = raw.sum().coerceAtLeast(1f)
            nonEmptyBuckets.mapIndexed { idx, bucket -> bucket.id to (raw[idx] / sum) }
        }
    }

    GyroSettingsGroup {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.storage_total_used_label),
                    style = GyroTypography.Subtitle,
                    color = GyroColors.TextSecondary,
                )
                Text(
                    text = totalText,
                    style = TextStyle(
                        fontSize = 28.sp,
                        lineHeight = 34.sp,
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = GyroColors.TextPrimary,
                )
                Text(
                    text = stringResource(R.string.storage_total_breakdown_fmt, cacheText, savedText),
                    style = GyroTypography.Subtitle.copy(fontFeatureSettings = "tnum"),
                    color = GyroColors.TextSecondary,
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(CircleShape)
                    .background(GyroColors.PanelTrack),
            ) {
                if (segmentWeights.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        segmentWeights.forEach { (id, weight) ->
                            val color = bucketUiMeta(id).color()
                            Box(
                                modifier = Modifier
                                    .weight(weight)
                                    .fillMaxHeight()
                                    .background(color),
                            )
                        }
                    }
                }
            }

            val hasCache = totalCacheBytes > 0L
            GyroButton(
                text = if (hasCache) {
                    stringResource(R.string.storage_action_clear_all_cache_fmt, cacheText)
                } else {
                    stringResource(R.string.settings_clear_cache_empty)
                },
                onClick = onRequestClearAllCache,
                style = if (hasCache) GyroButtonStyle.Primary else GyroButtonStyle.Tonal,
                icon = if (hasCache) GyroIcons.Delete else null,
                enabled = !isClearing && report != null && hasCache,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun StorageBucketCleanupRow(
    bucket: StorageBucketUsage,
    title: String,
    subtitle: String,
    dotColor: Color,
    actionLabel: String,
    actionStyle: GyroButtonStyle,
    actionEnabled: Boolean,
    onActionClick: () -> Unit,
) {
    val context = LocalContext.current
    val sizeText = if (bucket.bytes > 0L) {
        Formatter.formatShortFileSize(context, bucket.bytes)
    } else {
        stringResource(R.string.storage_empty_value)
    }
    val usageText = if (bucket.group == StorageBucketGroup.USER_DATA && bucket.itemCount > 0) {
        stringResource(R.string.storage_count_size_fmt, bucket.itemCount, sizeText)
    } else {
        sizeText
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(if (bucket.bytes > 0L) dotColor else dotColor.copy(alpha = 0.35f)),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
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
                color = GyroColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = usageText,
                style = GyroTypography.RowValue.copy(
                    fontWeight = if (bucket.bytes > 0L) FontWeight.SemiBold else FontWeight.Normal,
                ),
                color = if (bucket.bytes > 0L) GyroColors.PrimaryLight else GyroColors.TextMuted,
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        GyroButton(
            text = actionLabel,
            onClick = onActionClick,
            style = actionStyle,
            enabled = actionEnabled,
            height = 32.dp,
            contentPadding = PaddingValues(horizontal = 14.dp),
        )
    }
}

private data class StorageBucketUiMeta(
    val titleRes: Int,
    val subtitleRes: Int,
    val color: @Composable () -> Color,
)

private fun bucketUiMeta(id: StorageBucketId): StorageBucketUiMeta = when (id) {
    StorageBucketId.THUMBNAIL_CACHE -> StorageBucketUiMeta(
        titleRes = R.string.storage_bucket_thumbnail_title,
        subtitleRes = R.string.storage_bucket_thumbnail_subtitle,
        color = { GyroColors.Primary },
    )
    StorageBucketId.SUBTITLE_CACHE -> StorageBucketUiMeta(
        titleRes = R.string.storage_bucket_subtitle_cache_title,
        subtitleRes = R.string.storage_bucket_subtitle_cache_subtitle,
        color = { if (GyroColors.IsDark) CyberMint else CyberMintDark },
    )
    StorageBucketId.SHADER_CACHE -> StorageBucketUiMeta(
        titleRes = R.string.storage_bucket_shader_cache_title,
        subtitleRes = R.string.storage_bucket_shader_cache_subtitle,
        color = { if (GyroColors.IsDark) SpinGold else SpinGoldDark },
    )
    StorageBucketId.BROWSER_CACHE -> StorageBucketUiMeta(
        titleRes = R.string.storage_bucket_browser_cache_title,
        subtitleRes = R.string.storage_bucket_browser_cache_subtitle,
        color = { Color(0xFF60A5FA) },
    )
    StorageBucketId.OTHER_CACHE -> StorageBucketUiMeta(
        titleRes = R.string.storage_bucket_other_cache_title,
        subtitleRes = R.string.storage_bucket_other_cache_subtitle,
        color = { GyroColors.TextSecondary },
    )
    StorageBucketId.EXTERNAL_SUBTITLES -> StorageBucketUiMeta(
        titleRes = R.string.storage_bucket_external_subs_title,
        subtitleRes = R.string.storage_bucket_external_subs_subtitle,
        color = { Color(0xFF38BDF8) },
    )
    StorageBucketId.LOCAL_DANMAKU -> StorageBucketUiMeta(
        titleRes = R.string.storage_bucket_local_danmaku_title,
        subtitleRes = R.string.storage_bucket_local_danmaku_subtitle,
        color = { Color(0xFF34D399) },
    )
    StorageBucketId.CUSTOM_SHADERS -> StorageBucketUiMeta(
        titleRes = R.string.storage_bucket_custom_shaders_title,
        subtitleRes = R.string.storage_bucket_custom_shaders_subtitle,
        color = { Color(0xFFA78BFA) },
    )
    StorageBucketId.AI_SUBTITLE_MODELS -> StorageBucketUiMeta(
        titleRes = R.string.storage_bucket_ai_models_title,
        subtitleRes = R.string.storage_bucket_ai_models_subtitle,
        color = { Color(0xFFFB923C) },
    )
    StorageBucketId.OFFLINE_DOWNLOADS -> StorageBucketUiMeta(
        titleRes = R.string.storage_bucket_offline_downloads_title,
        subtitleRes = R.string.storage_bucket_offline_downloads_subtitle,
        color = { Color(0xFF2DD4BF) },
    )
}
