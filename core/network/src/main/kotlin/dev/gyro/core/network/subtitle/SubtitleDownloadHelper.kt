package dev.gyro.core.network.subtitle

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

internal object SubtitleDownloadHelper {

    private const val MAX_SUBTITLE_BYTES = 10L * 1024L * 1024L

    private val VIDEO_EXTENSIONS = setOf(
        "mkv", "mp4", "avi", "mov", "wmv", "flv", "webm", "ts", "m2ts", "rmvb", "m4v", "3gp",
    )

    fun stripVideoExtension(title: String): String {
        val trimmed = title.trim()
        val dot = trimmed.lastIndexOf('.')
        if (dot <= 0) return trimmed
        val ext = trimmed.substring(dot + 1).lowercase()
        return if (ext in VIDEO_EXTENSIONS) trimmed.substring(0, dot).trim() else trimmed
    }

    fun downloadUrlToFile(
        httpClient: OkHttpClient,
        rawUrl: String,
        targetFile: File,
    ): Boolean {
        val url = rawUrl.trim().toHttpUrlOrNull() ?: return false
        if (url.scheme != "http" && url.scheme != "https") return false

        val parent = targetFile.parentFile
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            return false
        }

        val tempFile = File(parent ?: targetFile.absoluteFile.parentFile, "${targetFile.name}.part")
        return try {
            val request = Request.Builder().url(url).get().build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    tempFile.delete()
                    return false
                }
                val body = response.body ?: run {
                    tempFile.delete()
                    return false
                }
                if (body.contentLength() > MAX_SUBTITLE_BYTES) {
                    tempFile.delete()
                    return false
                }
                var totalRead = 0L
                body.byteStream().use { input ->
                    tempFile.outputStream().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            totalRead += read
                            if (totalRead > MAX_SUBTITLE_BYTES) {
                                tempFile.delete()
                                return false
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }
            }
            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
            targetFile.exists() && targetFile.length() > 0L
        } catch (_: Throwable) {
            tempFile.delete()
            false
        }
    }
}
