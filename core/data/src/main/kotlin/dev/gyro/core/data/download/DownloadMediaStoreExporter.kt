package dev.gyro.core.data.download

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import dev.gyro.core.model.VideoFileTypes
import java.io.File
import java.io.IOException

/** Exports a completed single-file offline download into the public `Downloads/Gyro` collection. */
internal fun exportDownloadFileToPublicDownloads(
    context: Context,
    localPath: String,
): String {
    val sourceFile = File(localPath)
    if (!sourceFile.isFile) {
        throw IOException("Local file does not exist")
    }
    if (sourceFile.name.endsWith(".m3u8", ignoreCase = true)) {
        throw IOException("Multi-file HLS downloads cannot be exported as a single file")
    }
    val exportName = sourceFile.name
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, exportName)
        put(MediaStore.Downloads.MIME_TYPE, guessExportVideoMimeType(exportName))
        put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/Gyro")
        put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        ?: throw IOException("Failed to create MediaStore download entry")
    try {
        val out = resolver.openOutputStream(itemUri)
            ?: throw IOException("Failed to open destination stream")
        out.use { output ->
            sourceFile.inputStream().use { input -> input.copyTo(output) }
        }
        val done = ContentValues().apply {
            put(MediaStore.Downloads.IS_PENDING, 0)
        }
        resolver.update(itemUri, done, null, null)
    } catch (t: Throwable) {
        runCatching { resolver.delete(itemUri, null, null) }
        throw t
    }
    return exportName
}

private fun guessExportVideoMimeType(fileName: String): String =
    VideoFileTypes.videoMimeTypeForFileNameOrNull(fileName) ?: "video/*"
