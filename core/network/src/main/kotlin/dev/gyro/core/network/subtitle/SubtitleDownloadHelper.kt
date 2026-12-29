package dev.gyro.core.network.subtitle

import dev.gyro.core.common.subtitle.SubtitleQueryParser
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

internal object SubtitleDownloadHelper {

    private const val MAX_SUBTITLE_BYTES = 10L * 1024L * 1024L

    private val SUBTITLE_EXTENSIONS = setOf(
        "ass", "ssa", "srt", "vtt", "sub", "smi", "lrc",
    )

    fun stripVideoExtension(title: String): String =
        SubtitleQueryParser.stripVideoExtension(title)

    fun downloadUrlToFile(
        httpClient: OkHttpClient,
        rawUrl: String,
        targetFile: File,
        episodeHint: Int? = null,
    ): Boolean = downloadUrlToFileResult(httpClient, rawUrl, targetFile, episodeHint).isSuccess

    fun downloadUrlToFileResult(
        httpClient: OkHttpClient,
        rawUrl: String,
        targetFile: File,
        episodeHint: Int? = null,
    ): Result<Unit> {
        val url = rawUrl.trim().toHttpUrlOrNull()
            ?: return Result.failure(java.io.IOException("Invalid download URL"))
        if (url.scheme != "http" && url.scheme != "https") {
            return Result.failure(java.io.IOException("Unsupported URL scheme"))
        }
        if (!ensureParentDir(targetFile)) {
            return Result.failure(java.io.IOException("Cannot create cache directory"))
        }

        val tempFile = File(targetFile.parentFile ?: targetFile.absoluteFile.parentFile, "${targetFile.name}.part")
        return try {
            val rawBytes = fetchBoundedBytesResult(httpClient, url).getOrElse { return Result.failure(it) }
            if (isUnsupportedArchive(rawBytes)) {
                return Result.failure(java.io.IOException("Unsupported archive format (.rar/.7z)"))
            }
            val extracted = if (isZipArchive(rawBytes)) {
                extractBestSubtitleFromZip(rawBytes, episodeHint)
                    ?: return Result.failure(java.io.IOException("No subtitle file found in ZIP"))
            } else {
                rawBytes
            }
            val processedBytes = normalizeToUtf8(extracted)
            if (processedBytes.isEmpty()) {
                return Result.failure(java.io.IOException("Subtitle file is empty"))
            }
            writeTempAndPromote(tempFile, targetFile, processedBytes)
            if (targetFile.exists() && targetFile.length() > 0L) {
                Result.success(Unit)
            } else {
                Result.failure(java.io.IOException("Failed to write subtitle file"))
            }
        } catch (t: Throwable) {
            tempFile.delete()
            Result.failure(t)
        }
    }

    private fun ensureParentDir(targetFile: File): Boolean {
        val parent = targetFile.parentFile ?: return true
        return parent.exists() || parent.mkdirs()
    }

    private fun fetchBoundedBytesResult(httpClient: OkHttpClient, url: okhttp3.HttpUrl): Result<ByteArray> {
        val request = Request.Builder().url(url).get().build()
        return httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                return Result.failure(java.io.IOException("HTTP ${response.code}"))
            }
            val body = response.body ?: return Result.failure(java.io.IOException("Empty response body"))
            if (body.contentLength() > MAX_SUBTITLE_BYTES) {
                return Result.failure(java.io.IOException("Subtitle file exceeds 10 MB limit"))
            }

            val bufferOut = ByteArrayOutputStream()
            var totalRead = 0L
            body.byteStream().use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    totalRead += read
                    if (totalRead > MAX_SUBTITLE_BYTES) {
                        return Result.failure(java.io.IOException("Subtitle file exceeds 10 MB limit"))
                    }
                    bufferOut.write(buffer, 0, read)
                }
            }
            Result.success(bufferOut.toByteArray())
        }
    }

    private fun writeTempAndPromote(tempFile: File, targetFile: File, bytes: ByteArray) {
        tempFile.writeBytes(bytes)
        if (targetFile.exists()) targetFile.delete()
        if (!tempFile.renameTo(targetFile)) {
            tempFile.copyTo(targetFile, overwrite = true)
            tempFile.delete()
        }
    }

    internal fun finalizeSubtitleBytes(rawBytes: ByteArray, episodeHint: Int? = null): ByteArray? {
        if (rawBytes.isEmpty()) return null
        if (isUnsupportedArchive(rawBytes)) return null
        val extracted = if (isZipArchive(rawBytes)) {
            extractBestSubtitleFromZip(rawBytes, episodeHint) ?: return null
        } else {
            rawBytes
        }
        return normalizeToUtf8(extracted)
    }

    private fun isUnsupportedArchive(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        // RAR: "Rar!" (0x52 0x61 0x72 0x21)
        if (b0 == 0x52 && b1 == 0x61 && b2 == 0x72 && b3 == 0x21) return true
        // 7z: "7z\xBC\xAF\x27\x1C"
        if (b0 == 0x37 && b1 == 0x7A && b2 == 0xBC && b3 == 0xAF) return true
        return false
    }

    private fun isZipArchive(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        return b0 == 0x50 && b1 == 0x4B && ((b2 == 0x03 && b3 == 0x04) || (b2 == 0x05 && b3 == 0x06))
    }

    private fun extractBestSubtitleFromZip(zipBytes: ByteArray, episodeHint: Int?): ByteArray? {
        val candidates = buildList {
            add(Charsets.UTF_8)
            runCatching { Charset.forName("GB18030") }.getOrNull()?.let { add(it) }
            add(Charsets.ISO_8859_1)
        }
        for (charset in candidates) {
            try {
                return extractBestSubtitleFromZipWithCharset(zipBytes, episodeHint, charset)
            } catch (_: IllegalArgumentException) {
                // Windows / legacy Chinese ZIP entries often omit the UTF-8 flag (CP936/GBK)
                // and cause ZipInputStream(UTF-8) to throw IllegalArgumentException("MALFORMED").
            } catch (_: ZipException) {
                // Newer JDK/Android runtimes wrap charset IllegalArgumentException in ZipException.
            }
        }
        return null
    }

    private fun extractBestSubtitleFromZipWithCharset(
        zipBytes: ByteArray,
        episodeHint: Int?,
        charset: Charset,
    ): ByteArray? {
        var bestScore = Int.MIN_VALUE
        var bestBytes: ByteArray? = null
        var totalExtracted = 0L

        ZipInputStream(ByteArrayInputStream(zipBytes), charset).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val name = entry.name
                val fileName = name.substringAfterLast('/')
                if (entry.isDirectory ||
                    name.startsWith("__MACOSX/") ||
                    fileName.startsWith("._")
                ) {
                    zis.closeEntry()
                    continue
                }

                val ext = fileName.substringAfterLast('.', "").lowercase()
                if (ext !in SUBTITLE_EXTENSIONS) {
                    zis.closeEntry()
                    continue
                }

                val out = ByteArrayOutputStream()
                val buf = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = zis.read(buf)
                    if (read < 0) break
                    totalExtracted += read
                    if (totalExtracted > MAX_SUBTITLE_BYTES) return bestBytes
                    out.write(buf, 0, read)
                }
                zis.closeEntry()

                val entryBytes = out.toByteArray()
                if (entryBytes.isEmpty()) continue

                val score = scoreZipEntry(fileName, ext, episodeHint)
                if (score > bestScore) {
                    bestScore = score
                    bestBytes = entryBytes
                }
            }
        }
        return bestBytes
    }

    private val SIMPLIFIED_TAGS = listOf("chs", ".sc.", "简", "双语")
    private val CHINESE_TAGS = listOf("zh", "chi", "中")
    private val TRADITIONAL_TAGS = listOf("cht", ".tc.", "繁")
    private val ENGLISH_TAGS = listOf("eng", ".en.")

    private fun scoreZipEntry(fileName: String, ext: String, episodeHint: Int?): Int =
        zipEpisodeBonus(fileName, episodeHint) +
            zipLanguageBonus(fileName.lowercase()) +
            zipExtensionBonus(ext)

    private fun zipEpisodeBonus(fileName: String, episodeHint: Int?): Int {
        if (episodeHint == null) return 0
        val ep = SubtitleQueryParser.extractEpisodeNumber(fileName) ?: return 0
        return if (ep == episodeHint) 100 else -50
    }

    private fun zipLanguageBonus(lower: String): Int = when {
        SIMPLIFIED_TAGS.any(lower::contains) -> 30
        CHINESE_TAGS.any(lower::contains) -> 20
        TRADITIONAL_TAGS.any(lower::contains) -> 15
        ENGLISH_TAGS.any(lower::contains) -> 10
        else -> 0
    }

    private fun zipExtensionBonus(ext: String): Int = when (ext) {
        "ass", "ssa" -> 8
        "srt" -> 6
        "vtt" -> 4
        else -> 1
    }

    internal fun normalizeToUtf8(bytes: ByteArray): ByteArray {
        if (bytes.isEmpty()) return bytes

        // UTF-8 BOM
        if (bytes.size >= 3 &&
            (bytes[0].toInt() and 0xFF) == 0xEF &&
            (bytes[1].toInt() and 0xFF) == 0xBB &&
            (bytes[2].toInt() and 0xFF) == 0xBF
        ) {
            return bytes.copyOfRange(3, bytes.size)
        }

        // UTF-16LE / UTF-16BE BOM
        if (bytes.size >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0xFF && b1 == 0xFE) {
                return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE).toByteArray(Charsets.UTF_8)
            }
            if (b0 == 0xFE && b1 == 0xFF) {
                return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE).toByteArray(Charsets.UTF_8)
            }
        }

        // Valid UTF-8 -> keep as-is
        if (isValidCharset(bytes, Charsets.UTF_8)) {
            return bytes
        }

        // Fallback to GB18030 (superset of GBK / GB2312) and convert to UTF-8
        val gb18030 = runCatching { Charset.forName("GB18030") }.getOrNull()
        if (gb18030 != null) {
            val decoded = decodeStrictly(bytes, gb18030)
                ?: gb18030.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE)
                    .decode(ByteBuffer.wrap(bytes))
                    .toString()
            return decoded.toByteArray(Charsets.UTF_8)
        }

        return String(bytes, Charsets.ISO_8859_1).toByteArray(Charsets.UTF_8)
    }

    private fun isValidCharset(bytes: ByteArray, charset: Charset): Boolean =
        decodeStrictly(bytes, charset) != null

    private fun decodeStrictly(bytes: ByteArray, charset: Charset): String? = try {
        charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: CharacterCodingException) {
        null
    }
}
