package dev.gyro.core.data.repository

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Main-safe implementation of [ScreenshotRepository] persisting screenshots to [MediaStore]
 * (`Pictures/Gyro`) with app-scoped external Pictures directory fallback.
 */
@Singleton
class DefaultScreenshotRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : ScreenshotRepository {

    override suspend fun saveScreenshot(
        bitmap: Bitmap,
        mediaTitle: String,
        positionMs: Long,
    ): Boolean = withContext(ioDispatcher) {
        val nowMs = System.currentTimeMillis()
        val filename = buildFilename(mediaTitle, positionMs, nowMs, extension = "jpg")
        saveEncodedContent(
            filename = filename,
            mimeType = "image/jpeg",
            nowMs = nowMs,
            width = bitmap.width,
            height = bitmap.height,
        ) { os ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 95, os)
        }
    }

    override suspend fun saveScreenshotFile(
        sourceFile: File,
        mediaTitle: String,
        positionMs: Long,
        extension: String,
        mimeType: String,
    ): Boolean = withContext(ioDispatcher) {
        try {
            if (!sourceFile.isFile || sourceFile.length() <= 0L) {
                return@withContext false
            }
            val nowMs = System.currentTimeMillis()
            val filename = buildFilename(mediaTitle, positionMs, nowMs, extension = extension)
            saveEncodedContent(
                filename = filename,
                mimeType = mimeType,
                nowMs = nowMs,
                width = null,
                height = null,
            ) { os ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(os)
                }
                true
            }
        } finally {
            runCatching { sourceFile.delete() }
        }
    }

    private fun saveEncodedContent(
        filename: String,
        mimeType: String,
        nowMs: Long,
        width: Int?,
        height: Int?,
        writeStream: (OutputStream) -> Boolean,
    ): Boolean =
        saveToMediaStore(filename, mimeType, nowMs, width, height, writeStream) ||
            saveToAppStorage(filename, mimeType, writeStream)

    private fun saveToMediaStore(
        filename: String,
        mimeType: String,
        nowMs: Long,
        width: Int?,
        height: Int?,
        writeStream: (OutputStream) -> Boolean,
    ): Boolean = try {
        val nowSec = nowMs / 1000L
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            put(MediaStore.Images.Media.DATE_TAKEN, nowMs)
            put(MediaStore.Images.Media.DATE_ADDED, nowSec)
            put(MediaStore.Images.Media.DATE_MODIFIED, nowSec)
            if (width != null && width > 0) put(MediaStore.Images.Media.WIDTH, width)
            if (height != null && height > 0) put(MediaStore.Images.Media.HEIGHT, height)
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Gyro")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri == null) {
            false
        } else {
            val written = resolver.openOutputStream(uri)?.use { os ->
                writeStream(os)
            } ?: false
            if (!written) {
                resolver.delete(uri, null, null)
                false
            } else {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                true
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        Log.e(TAG, "saveToMediaStore failed", t)
        false
    }

    private fun saveToAppStorage(
        filename: String,
        mimeType: String,
        writeStream: (OutputStream) -> Boolean,
    ): Boolean = try {
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
        if (dir == null) {
            false
        } else {
            val file = File(dir, filename)
            val written = FileOutputStream(file).use { os ->
                writeStream(os)
            }
            if (written) {
                MediaScannerConnection.scanFile(
                    context,
                    arrayOf(file.absolutePath),
                    arrayOf(mimeType),
                    null,
                )
                Log.i(TAG, "saveToAppStorage succeeded: ${file.absolutePath}")
            }
            written
        }
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        Log.e(TAG, "saveToAppStorage failed", t)
        false
    }

    companion object {
        private const val TAG = "DefaultScreenshotRepo"
        private val ILLEGAL_CHAR_REGEX = Regex("""[\\/:*?"<>|\s]""")

        fun buildFilename(
            mediaTitle: String,
            posMs: Long,
            timestampMs: Long,
            extension: String = "jpg",
        ): String {
            val safeTitle = mediaTitle.ifBlank { "Snapshot" }
                .replace(ILLEGAL_CHAR_REGEX, "_")
                .take(30)
            val posStr = formatPosition(posMs)
            return "Gyro_${safeTitle}_${posStr}_${timestampMs}.${extension}"
        }

        fun formatPosition(posMs: Long): String {
            val hours = posMs / 3_600_000L
            val minutes = (posMs % 3_600_000L) / 60_000L
            val seconds = (posMs % 60_000L) / 1_000L
            return if (hours > 0) {
                String.format(Locale.US, "%02dh%02dm%02ds", hours, minutes, seconds)
            } else {
                String.format(Locale.US, "%02dm%02ds", minutes, seconds)
            }
        }
    }
}
