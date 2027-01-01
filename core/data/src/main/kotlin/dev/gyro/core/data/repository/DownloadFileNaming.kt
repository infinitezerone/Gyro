package dev.gyro.core.data.repository

import dev.gyro.core.data.download.RangeReaderSnapshot
import dev.gyro.core.model.DownloadSourceKind
import java.io.File

/** Turns the remote file name into one safe local path segment (never a path traversal). */
internal fun safeDownloadFileName(path: String): String {
    val pathOnly = if (path.startsWith("http://", ignoreCase = true) ||
        path.startsWith("https://", ignoreCase = true)
    ) {
        path.substringBefore('#').substringBefore('?')
    } else {
        path
    }
    val raw = pathOnly.substringAfterLast('/').ifBlank { "download" }
    val cleaned = buildString(raw.length) {
        for (ch in raw) {
            append(if (ch.isISOControl() || ch in "\\/:*?\"<>|") '_' else ch)
        }
    }.trim().trimEnd('.').take(180)
    return cleaned.ifBlank { "download" }
}

/**
 * Picks the local file name for a download attempt. Remote sources keep using their path;
 * direct HTTP links use response-header hints (Content-Disposition / Content-Type) before falling
 * back to the URL path, display name, or a generic `video` base, and always keep a video extension
 * when one can be determined.
 */
internal fun resolveLocalFileName(
    sourceType: String,
    path: String,
    displayName: String?,
    snapshot: RangeReaderSnapshot,
): String {
    if (sourceType != DownloadSourceKind.HTTP_URL.name) return safeDownloadFileName(path)
    val extension = normalizeExtension(snapshot.suggestedExtension)
    val headerName = snapshot.suggestedFileName
        ?.takeIf { it.isNotBlank() }
        ?.let { safeDownloadFileName(it) }
    val urlName = urlPathFileName(path)
    val display = displayName?.takeIf { it.isNotBlank() }?.let { safeDownloadFileName(it) }
    val base = headerName ?: urlName ?: display ?: DEFAULT_DIRECT_FILE_NAME
    return ensureVideoExtension(base, extension)
}

private fun urlPathFileName(path: String): String? {
    val clean = path.substringBefore('#').substringBefore('?')
    val name = clean.substringAfterLast('/')
    return name.takeIf { it.isNotBlank() && !it.equals("download", ignoreCase = true) }
}

internal fun ensureVideoExtension(name: String, extension: String?): String {
    if (hasVideoExtension(name)) return name
    val ext = normalizeExtension(extension) ?: return name
    return "$name.$ext"
}

internal fun hasVideoExtension(name: String): Boolean =
    name.substringAfterLast('.', "").lowercase() in KNOWN_VIDEO_EXTENSIONS

/** Rejects query-string fragments and raw URLs that some direct-link entries carry as titles. */
internal fun isMeaningfulDisplayName(name: String?): Boolean {
    val value = name?.trim().orEmpty()
    if (value.isEmpty()) return false
    if (value.startsWith("?")) return false
    if (value.contains("://")) return false
    if (value.length > 160) return false
    if (value.length > 20 && value.contains('&') && value.contains('=')) return false
    return true
}

private fun normalizeExtension(extension: String?): String? =
    extension?.trim()?.trimStart('.')?.lowercase()?.takeIf { ext ->
        ext.isNotEmpty() && ext.length <= 5 && ext.all { it.isLetterOrDigit() }
    }

private val KNOWN_VIDEO_EXTENSIONS = setOf(
    "mp4", "m4v", "mkv", "webm", "avi", "mov", "flv", "ts", "m2ts",
    "3gp", "wmv", "mpg", "mpeg", "ogv", "rmvb", "rm", "vob", "mts", "asf",
)

private const val DEFAULT_DIRECT_FILE_NAME = "video"

/** Sniffs common video container signatures so an extensionless file can still be named. */
internal fun inferVideoExtension(file: File): String? {
    if (!file.isFile) return null
    val header = ByteArray(512)
    val read = runCatching { file.inputStream().use { it.read(header) } }.getOrDefault(-1)
    if (read < 4) return null
    return detectIsoBmffExtension(header, read)
        ?: when {
            header.matchesBytes(0, 0x1A, 0x45, 0xDF, 0xA3) -> "mkv"
            read >= 12 && header.matchesAscii(0, "RIFF") && header.matchesAscii(8, "AVI") -> "avi"
            header.matchesAscii(0, "FLV") -> "flv"
            header[0] == 0x47.toByte() && (read < 189 || header[188] == 0x47.toByte()) -> "ts"
            else -> null
        }
}

private fun detectIsoBmffExtension(header: ByteArray, read: Int): String? {
    if (read < 12 || !header.matchesAscii(4, "ftyp")) return null
    val brand = String(header, 8, (read - 8).coerceAtMost(4), Charsets.ISO_8859_1)
    val is3gp = brand.startsWith("3gp", ignoreCase = true) || brand.startsWith("3g2", ignoreCase = true)
    return if (is3gp) "3gp" else "mp4"
}

private fun ByteArray.matchesAscii(offset: Int, text: String): Boolean {
    if (offset + text.length > size) return false
    return text.indices.all { i -> this[offset + i] == text[i].code.toByte() }
}

private fun ByteArray.matchesBytes(offset: Int, vararg bytes: Int): Boolean {
    if (offset + bytes.size > size) return false
    return bytes.indices.all { i -> this[offset + i] == bytes[i].toByte() }
}
