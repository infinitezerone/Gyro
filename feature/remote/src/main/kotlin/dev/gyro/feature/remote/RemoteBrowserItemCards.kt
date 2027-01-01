package dev.gyro.feature.remote

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.gyro.core.data.thumbnail.ContentThumbnailFetcher
import dev.gyro.core.data.thumbnail.RemoteThumbnailLoader
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.media.MediaFolderGridCard
import dev.gyro.core.designsystem.component.media.MediaItemGridCard
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.SubtitleFileTypes
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.ui.PortraitAwareThumbnailImage
import java.util.Locale

internal enum class RemoteEntryKind {
    DIRECTORY,
    VIDEO,
    SUBTITLE,
    AUDIO,
    OTHER,
}

private val AUDIO_EXTENSIONS = setOf("mp3", "flac", "aac", "wav", "m4a", "ogg", "opus", "alac", "ape")

internal fun RemoteFileEntry.entryKind(): RemoteEntryKind = when {
    isDirectory -> RemoteEntryKind.DIRECTORY
    isPlayableVideo -> RemoteEntryKind.VIDEO
    SubtitleFileTypes.isSubtitleFile(name) -> RemoteEntryKind.SUBTITLE
    name.substringAfterLast('.', "").lowercase(Locale.US) in AUDIO_EXTENSIONS -> RemoteEntryKind.AUDIO
    else -> RemoteEntryKind.OTHER
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RemoteGridCard(
    entry: RemoteFileEntry,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    downloadStatus: DownloadStatus? = null,
    onLongClick: (() -> Unit)? = null,
    onMoreClick: (() -> Unit)? = null,
    imageLoader: ImageLoader? = null,
    iconModifier: Modifier = Modifier,
    thumbnailModifier: Modifier = Modifier,
) {
    val kind = remember(entry.name, entry.isDirectory) { entry.entryKind() }
    if (kind == RemoteEntryKind.DIRECTORY) {
        MediaFolderGridCard(
            name = entry.name,
            onClick = onClick,
            onLongClick = onLongClick,
            iconModifier = iconModifier,
            modifier = modifier,
        )
        return
    }

    val enabled = kind == RemoteEntryKind.VIDEO
    val subtitle = when (kind) {
        RemoteEntryKind.SUBTITLE ->
            "${stringResource(R.string.remote_file_type_subtitle)}  ${formattedSize(entry.sizeBytes)}"
        RemoteEntryKind.AUDIO ->
            "${stringResource(R.string.remote_file_type_audio)}  ${formattedSize(entry.sizeBytes)}"
        else -> formattedSize(entry.sizeBytes)
    }
    val badge = when {
        kind != RemoteEntryKind.VIDEO -> null
        downloadStatus == DownloadStatus.COMPLETED -> stringResource(R.string.downloads_badge_offline)
        downloadStatus == DownloadStatus.QUEUED || downloadStatus == DownloadStatus.DOWNLOADING ->
            stringResource(R.string.downloads_badge_downloading)
        else -> null
    }
    MediaItemGridCard(
        title = entry.displayTitle,
        subtitle = subtitle,
        accentBadge = badge,
        enabled = enabled,
        onClick = onClick,
        onLongClick = onLongClick,
        onMoreClick = onMoreClick,
        thumbnailBackground = when (kind) {
            RemoteEntryKind.VIDEO -> GyroColors.Primary.copy(alpha = 0.11f)
            else -> GyroColors.SurfaceVariant.copy(alpha = 0.52f)
        },
        modifier = modifier,
        thumbnailModifier = thumbnailModifier,
    ) {
        when (kind) {
            RemoteEntryKind.VIDEO -> {
                RemoteVideoThumbnail(
                    thumbnailUrl = entry.thumbnailUrl,
                    imageLoader = imageLoader,
                    circleBackdrop = true,
                    iconSize = 24.dp,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            RemoteEntryKind.SUBTITLE,
            RemoteEntryKind.AUDIO,
            RemoteEntryKind.OTHER,
            RemoteEntryKind.DIRECTORY -> {
                Icon(
                    imageVector = when (kind) {
                        RemoteEntryKind.SUBTITLE -> GyroIcons.Subtitles
                        RemoteEntryKind.AUDIO -> GyroIcons.AudioTrack
                        else -> GyroIcons.Info
                    },
                    contentDescription = null,
                    tint = GyroColors.TextMuted.copy(alpha = 0.72f),
                    modifier = Modifier.size(28.dp),
                )
            }
        }
    }
}

@Composable
internal fun RemoteVideoThumbnail(
    thumbnailUrl: String?,
    modifier: Modifier = Modifier,
    imageLoader: ImageLoader? = null,
    iconSize: Dp = 28.dp,
    circleBackdrop: Boolean = false,
) {
    Box(
        modifier = modifier.background(GyroColors.Primary.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        if (circleBackdrop) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(GyroColors.Primary.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GyroIcons.Play,
                    contentDescription = null,
                    tint = GyroColors.Primary,
                    modifier = Modifier.size(iconSize),
                )
            }
        } else {
            Icon(
                imageVector = GyroIcons.Play,
                contentDescription = null,
                tint = GyroColors.Primary,
                modifier = Modifier.size(iconSize),
            )
        }
        if (!thumbnailUrl.isNullOrBlank()) {
            val context = LocalContext.current
            val request = remember(thumbnailUrl, context) {
                ImageRequest.Builder(context)
                    .data(thumbnailUrl)
                    .size(ContentThumbnailFetcher.DEFAULT_WIDTH, ContentThumbnailFetcher.DEFAULT_HEIGHT)
                    .crossfade(true)
                    .build()
            }
            val painter = if (imageLoader != null) {
                rememberAsyncImagePainter(model = request, imageLoader = imageLoader)
            } else {
                rememberAsyncImagePainter(model = request)
            }
            PortraitAwareThumbnailImage(
                painter = painter,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
internal fun rememberRemoteThumbnailImageLoader(enabled: Boolean): ImageLoader {
    val context = LocalContext.current
    if (!enabled) {
        return remember(context) { RemoteThumbnailLoader.get(context) }
    }
    val loader = remember(context) {
        RemoteThumbnailLoader.createSelfSigned(context)
    }
    DisposableEffect(loader) {
        onDispose { loader.shutdown() }
    }
    return loader
}

internal fun RemoteFileEntry.toMediaItem(sourceId: String, type: RemoteSourceType): VideoMediaItem =
    VideoMediaItem(
        id = RemoteUri.stableItemId(sourceId, path),
        uriString = RemoteUri.build(
            type,
            sourceId,
            path,
        ),
        displayName = displayTitle,
        durationMs = 0,
        sizeBytes = sizeBytes,
        width = 0,
        height = 0,
        dateModified = lastModifiedMs,
        folderName = "",
        thumbnailUrl = thumbnailUrl,
    )

internal fun formattedSize(sizeBytes: Long): String = when {
    sizeBytes >= 1L shl 30 -> "%.1f GB".format(sizeBytes / 1073741824.0)
    sizeBytes >= 1L shl 20 -> "%.1f MB".format(sizeBytes / 1048576.0)
    else -> "%d KB".format(sizeBytes / 1024)
}
