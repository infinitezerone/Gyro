package dev.gyro.core.model

/**
 * A skippable range, semantically the half-open interval `[startMs, endMs)`.
 *
 * Intros do not necessarily start at 0 (cold open, recap before OP), and outros do not necessarily reach the duration (next-episode preview after ED),
 * so config must store two endpoints. The old implementation stored only 'length', which silently turned 'which part to skip' into 'how many seconds to skip'.
 */
data class SkipRange(
    val startMs: Long,
    val endMs: Long,
) {
    /** Only positive ranges with a non-negative start take effect; `endMs <= startMs` counts as unset. */
    val isValid: Boolean
        get() = startMs >= 0L && endMs > startMs

    val lengthMs: Long
        get() = if (isValid) endMs - startMs else 0L

    fun contains(positionMs: Long): Boolean = isValid && positionMs in startMs until endMs

    companion object {
        /** The range when both endpoints are valid, otherwise null -- callers need no extra check. */
        fun of(startMs: Long, endMs: Long): SkipRange? =
            SkipRange(startMs, endMs).takeIf { it.isValid }
    }
}

/** Where the range came from: user calibration or an accepted chapter-title detection result. */
enum class SkipSource { MANUAL, ADOPTED_CHAPTER }

/** One complete calibration record. The two ranges are independent and each may be null. */
data class SkipProfile(
    val scopeKey: String,
    val intro: SkipRange? = null,
    val outro: SkipRange? = null,
    val source: SkipSource = SkipSource.MANUAL,
    val updatedAtEpochMs: Long = 0L,
) {
    val hasAnyRange: Boolean
        get() = intro?.isValid == true || outro?.isValid == true
}

/**
 * Derivation rules for the scope key.
 *
 * Series aggregate by 'parent container': anime almost always gives each season its own folder, while titles mix in fansub tags, resolution and codec,
 * so they are far less stable than the directory. Fall back to the folder name when no parent container is available, and only then treat it as no series scope.
 *
 * The key is only compared for equality and never displayed, so URI percent-encoding is kept -- it is itself a stable, injective identity,
 * and decoding would introduce ambiguity around '+' and multi-byte characters. The only thing to restore is the encoded separator `%2F`,
 * otherwise a whole path counts as one segment and every episode derives a different 'parent directory'.
 */
object SkipScopeKeys {

    private const val SERIES_PREFIX = "series:"
    private const val DOCUMENT_MARKER = "/document/"
    private const val TREE_MARKER = "/tree/"
    private const val ENCODED_SLASH = "%2f"
    private const val FILE_SCHEME = "file://"

        /**
     * MediaStore URIs look like `content://media/external/video/media/123`, whose last segment is a row id, not a file name;
     * deriving the parent path yields the virtual directory shared by all library videos -- return an empty string instead, so the caller falls back to the folder name.
     */
    private const val MEDIA_STORE_PREFIX = "content://media/"

        /**
     * Calibration scope has a single level: **the containing folder**.
     *
     * Users organize files as 'one season per folder' and should not need to understand a more abstract scope; per-episode calibration is rare
     * and would overlap the folder level. Returns null when no usable folder identity exists -- that media takes part in no series calibration
     * and falls back directly to chapter detection and the global default instead of a shared empty key.
     */
    fun series(uriString: String, folderName: String, folderKey: String? = null): String? {
        // Identifiers from the data source are most reliable: MediaStore's RELATIVE_PATH distinguishes same-named subfolders, which uri derivation cannot.
        val explicit = folderKey?.trim().orEmpty()
        if (explicit.isNotEmpty()) return SERIES_PREFIX + explicit

        val parent = parentPath(uriString).trimEnd('/')
        if (parent.isNotBlank()) return SERIES_PREFIX + parent
        val folder = folderName.trim()
        return if (folder.isBlank()) null else SERIES_PREFIX + "folder:" + folder
    }

    /** Best-effort extraction of the parent container from the URI; returns an empty string when unavailable and the caller degrades. */
    internal fun parentPath(uriString: String): String {
        val trimmed = uriString.trim().substringBefore('?')
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith(MEDIA_STORE_PREFIX, ignoreCase = true)) return ""

        val marker = when {
            trimmed.contains(DOCUMENT_MARKER) -> DOCUMENT_MARKER
            trimmed.contains(TREE_MARKER) -> TREE_MARKER
            else -> null
        }
        val raw = if (marker != null) {
            trimmed.substringAfterLast(marker).replace(ENCODED_SLASH, "/", ignoreCase = true)
        } else {
            trimmed.removePrefix(FILE_SCHEME)
        }
        // A trailing slash means it is itself a directory, so the parent container is itself.
        val isFolder = raw.endsWith("/")
        val withoutTrailing = raw.trimEnd('/')
        val parent = if (isFolder) {
            withoutTrailing
        } else {
            withoutTrailing.substringBeforeLast('/', missingDelimiterValue = "")
        }
        return parent.trimEnd('/')
    }
}
