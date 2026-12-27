package dev.gyro.core.data.thumbnail

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import coil3.ImageLoader
import coil3.Uri as CoilUri
import coil3.asImage
import coil3.decode.DataSource
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.toAndroidUri
import java.io.File
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okio.FileSystem
import okio.Path.Companion.toOkioPath

internal const val LOCAL_VIDEO_FILE_MIME = "application/x-gyro-local-video"
private const val LOCAL_VIDEO_FRAME_PERCENT = 0.1

/**
 * Fast-path Coil 3 [Fetcher] for local `file://` video URIs.
 *
 * Runs on the fetcher dispatcher solely for cheap file validation and disk-cache lookups. On a
 * cache miss it returns a lazy [SourceFetchResult] so expensive MediaCodec / retriever decoding is
 * scheduled exclusively on [LocalVideoFileDecoder] under the bounded decoder dispatcher.
 */
internal class LocalVideoFileFetcher(
    private val uri: CoilUri,
    private val options: Options,
    private val diskCache: DiskCache?,
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        val path = uri.toAndroidUri().path ?: return null
        val file = File(path)
        if (!file.isFile) return null

        val (width, height) = ThumbnailDiskCache.resolveTargetSize(options)
        val cacheKey = ThumbnailDiskCache.localVideoKey(file, width, height)
        ThumbnailDiskCache.read(diskCache, cacheKey, options)?.let { cached ->
            return ImageFetchResult(
                image = cached.asImage(),
                isSampled = true,
                dataSource = DataSource.DISK,
            )
        }

        // ImageSource does not open the file eagerly; the decoder accesses the underlying Path.
        return SourceFetchResult(
            source = ImageSource(file = file.toOkioPath(), fileSystem = FileSystem.SYSTEM),
            mimeType = LOCAL_VIDEO_FILE_MIME,
            dataSource = DataSource.DISK,
        )
    }

    class Factory : Fetcher.Factory<CoilUri> {
        override fun create(data: CoilUri, options: Options, imageLoader: ImageLoader): Fetcher? {
            if (data.scheme != "file") return null
            return LocalVideoFileFetcher(data, options, imageLoader.diskCache)
        }
    }
}

/**
 * Coil 3 [Decoder] that extracts a representative frame from local video files handed off by
 * [LocalVideoFileFetcher]. Executes strictly on the bounded decoder coroutine context so hardware
 * codec concurrency stays capped and cannot starve fast cache/MediaStore fetches.
 */
internal class LocalVideoFileDecoder(
    private val file: File,
    private val options: Options,
    private val diskCache: DiskCache?,
) : Decoder {

    override suspend fun decode(): DecodeResult? {
        currentCoroutineContext().ensureActive()
        val (width, height) = ThumbnailDiskCache.resolveTargetSize(options)
        val cacheKey = ThumbnailDiskCache.localVideoKey(file, width, height)

        // Re-check disk cache in case another request populated it while queued for decoding.
        ThumbnailDiskCache.read(diskCache, cacheKey, options)?.let { cached ->
            return DecodeResult(image = cached.asImage(), isSampled = true)
        }

        val bitmap = if (isNativeFirstVideoFile(file)) {
            VideoThumbnailLoader.extractNativeFrame(file, width, height)
                ?: extractFrameWithRetriever(file, width, height)
        } else {
            extractFrameWithRetriever(file, width, height)
                ?: VideoThumbnailLoader.extractNativeFrame(file, width, height)
        } ?: return null

        currentCoroutineContext().ensureActive()
        ThumbnailDiskCache.write(diskCache, cacheKey, bitmap, options)
        return DecodeResult(image = bitmap.asImage(), isSampled = true)
    }

    class Factory : Decoder.Factory {
        override fun create(
            result: SourceFetchResult,
            options: Options,
            imageLoader: ImageLoader,
        ): Decoder? {
            if (result.mimeType != LOCAL_VIDEO_FILE_MIME) return null
            return LocalVideoFileDecoder(
                file = result.source.file().toFile(),
                options = options,
                diskCache = imageLoader.diskCache,
            )
        }
    }
}

internal fun isNativeFirstVideoFile(file: File): Boolean =
    when (file.extension.lowercase()) {
        "ts", "m2ts", "mts", "m3u8" -> true
        else -> false
    }

private fun extractFrameWithRetriever(file: File, targetWidth: Int, targetHeight: Int): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(file.absolutePath)
        val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull() ?: 0L
        val timeUs = if (durationMs > 0L) {
            (durationMs * LOCAL_VIDEO_FRAME_PERCENT * 1000.0).toLong()
        } else {
            0L
        }
        retriever.getScaledFrameAtTime(
            timeUs,
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            targetWidth,
            targetHeight,
        ) ?: retriever.getScaledFrameAtTime(
            0L,
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            targetWidth,
            targetHeight,
        )
    } catch (_: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}
