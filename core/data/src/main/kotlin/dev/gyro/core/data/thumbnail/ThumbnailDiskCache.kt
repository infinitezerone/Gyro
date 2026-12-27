package dev.gyro.core.data.thumbnail

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import coil3.disk.DiskCache
import coil3.request.Options
import coil3.size.Dimension
import java.io.File
import java.io.FileOutputStream
import okio.Path.Companion.toOkioPath

/**
 * Shared disk-cache helpers for thumbnail fetchers and decoders so cache policy checks, key
 * formatting, and safe read/write handling live in one place.
 */
internal object ThumbnailDiskCache {
    const val DEFAULT_WIDTH = 320
    const val DEFAULT_HEIGHT = 180
    const val FILMSTRIP_DISK_CACHE_DIR_NAME = "filmstrip_disk_cache"
    private const val FILMSTRIP_MAX_DISK_CACHE_BYTES = 32L * 1024L * 1024L
    private const val MIN_DIMENSION_PX = 64
    private const val CACHE_JPEG_QUALITY = 82

    fun buildFilmstripDiskCache(context: Context): DiskCache =
        DiskCache.Builder()
            .directory(context.applicationContext.cacheDir.resolve(FILMSTRIP_DISK_CACHE_DIR_NAME).toOkioPath())
            .maxSizeBytes(FILMSTRIP_MAX_DISK_CACHE_BYTES)
            .build()

    fun resolveTargetSize(
        options: Options,
        defaultWidth: Int = DEFAULT_WIDTH,
        defaultHeight: Int = DEFAULT_HEIGHT,
    ): Pair<Int, Int> {
        val width = ((options.size.width as? Dimension.Pixels)?.px ?: defaultWidth)
            .coerceAtLeast(MIN_DIMENSION_PX)
        val height = ((options.size.height as? Dimension.Pixels)?.px ?: defaultHeight)
            .coerceAtLeast(MIN_DIMENSION_PX)
        return width to height
    }

    fun contentKey(uri: Uri, width: Int, height: Int): String =
        "content_thumb:$uri:${width}x${height}"

    fun localVideoKey(file: File, width: Int, height: Int): String =
        "local_video_thumb:${file.absolutePath}:${file.length()}:${file.lastModified()}:${width}x${height}"

    fun filmstripKey(file: File, timeMs: Long, width: Int, height: Int): String =
        "filmstrip_thumb:${file.absolutePath}:${file.length()}:${file.lastModified()}:$timeMs:${width}x${height}"

    fun read(diskCache: DiskCache?, key: String, options: Options? = null): Bitmap? {
        if (diskCache == null || (options != null && !options.diskCachePolicy.readEnabled)) return null
        return try {
            diskCache.openSnapshot(key)?.use { snapshot ->
                BitmapFactory.decodeFile(snapshot.data.toFile().absolutePath)
            }
        } catch (_: Exception) {
            null
        }
    }

    fun write(diskCache: DiskCache?, key: String, bitmap: Bitmap, options: Options? = null) {
        if (diskCache == null || (options != null && !options.diskCachePolicy.writeEnabled)) return
        val editor = try {
            diskCache.openEditor(key)
        } catch (_: Exception) {
            null
        } ?: return
        try {
            val format = if (bitmap.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
            val quality = if (format == Bitmap.CompressFormat.PNG) 100 else CACHE_JPEG_QUALITY
            FileOutputStream(editor.data.toFile()).use { out ->
                bitmap.compress(format, quality, out)
            }
            editor.commit()
        } catch (_: Exception) {
            runCatching { editor.abort() }
        }
    }
}
