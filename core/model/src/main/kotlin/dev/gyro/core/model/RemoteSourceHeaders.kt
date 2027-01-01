package dev.gyro.core.model

/**
 * Parsing and validation of WebDAV custom request headers. Raw format: one `Name: value` per line.
 *
 * mpv's loadfile option string separates entries with commas (values may be quoted); to avoid relying on quoting behavior,
 * both names and values forbid commas -- validated on save, and entries containing commas are dropped on parse as a fallback.
 */
object RemoteSourceHeaders {

    /** Parses [raw]; malformed lines or lines with commas are dropped. Returns (name, value) pairs. */
    fun parse(raw: String): List<Pair<String, String>> = raw.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { line ->
            val idx = line.indexOf(':')
            if (idx <= 0) return@mapNotNull null
            val name = line.substring(0, idx).trim()
            val value = line.substring(idx + 1).trim()
            if (name.isEmpty() || value.isEmpty() || name.contains(',') || value.contains(',')) {
                null
            } else {
                name to value
            }
        }
        .toList()

    /** Validates [raw]; returns an error category when invalid, or null when valid (including empty input). */
    fun validate(raw: String): HeaderError? {
        val lines = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.isEmpty()) return null
        for (line in lines) {
            val idx = line.indexOf(':')
            if (idx <= 0) return HeaderError.FORMAT
            val name = line.substring(0, idx).trim()
            val value = line.substring(idx + 1).trim()
            if (name.isEmpty() || value.isEmpty()) return HeaderError.FORMAT
            if (name.contains(',') || value.contains(',')) return HeaderError.CONTAINS_COMMA
        }
        return null
    }

    enum class HeaderError { FORMAT, CONTAINS_COMMA }
}
