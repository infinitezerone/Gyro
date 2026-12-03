package dev.gyro.core.data.repository

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.M3uPlaylistParser
import dev.gyro.core.network.di.BaseHttpClient
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

@Singleton
class DefaultM3uImportRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    @BaseHttpClient private val httpClient: OkHttpClient,
    @Dispatcher(GyroDispatchers.IO) private val ioDispatcher: CoroutineDispatcher,
) : M3uImportRepository {

    override suspend fun loadFromUri(uri: Uri): M3uDocument = withContext(ioDispatcher) {
        val text = when (uri.scheme) {
            ContentResolver.SCHEME_CONTENT -> {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    readBoundedUtf8(stream)
                } ?: throw IOException("无法打开所选文件")
            }
            ContentResolver.SCHEME_FILE, null -> {
                val path = uri.path ?: throw IOException("无效文件路径")
                File(path).inputStream().use { readBoundedUtf8(it) }
            }
            else -> return@withContext loadFromUrl(uri.toString())
        }
        val rawName = resolveDocumentName(uri)
        val title = rawName?.substringBeforeLast('.')?.trim()?.takeIf { it.isNotEmpty() } ?: "M3U 播单"
        M3uDocument(
            suggestedTitle = title,
            parsed = M3uPlaylistParser.parse(text),
        )
    }

    override suspend fun loadFromUrl(
        url: String,
        headers: Map<String, String>,
    ): M3uDocument = withContext(ioDispatcher) {
        val trimmed = url.trim()
        val request = Request.Builder().url(trimmed).apply {
            headers.forEach { (key, value) -> header(key, value) }
        }.build()
        val text = httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}")
            }
            val body = response.body ?: throw IOException("响应为空")
            readBoundedUtf8(body.byteStream())
        }
        val pathLeaf = trimmed.substringBefore('?').substringBefore('#')
            .substringAfterLast('/')
            .substringBeforeLast('.')
            .trim()
            .takeIf { it.isNotEmpty() }
            ?: "M3U 播单"
        M3uDocument(
            suggestedTitle = pathLeaf,
            parsed = M3uPlaylistParser.parse(text, baseUrl = trimmed),
            sourceUrl = trimmed,
        )
    }

    private fun resolveDocumentName(uri: Uri): String? {
        if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(OpenableColumns.DISPLAY_NAME),
                    null,
                    null,
                    null,
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) return cursor.getString(idx)
                    }
                }
            }
        }
        return uri.lastPathSegment
    }

    private fun readBoundedUtf8(stream: java.io.InputStream): String {
        val buffer = ByteArray(8192)
        val out = java.io.ByteArrayOutputStream()
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read <= 0) break
            total += read
            if (total > MAX_PLAYLIST_BYTES) {
                throw IOException("播放列表文件过大（超过 8 MB）")
            }
            out.write(buffer, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private companion object {
        const val MAX_PLAYLIST_BYTES = 8 * 1024 * 1024
    }
}
