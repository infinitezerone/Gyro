package dev.gyro.core.model

/**
 * Runtime rejection reported by libmpv when applying a user-supplied `mpv.conf` option.
 */
data class MpvRejectedOption(
    val key: String,
    val value: String,
    val errorCode: Int,
)

/**
 * Representation of custom mpv configuration and parsed options.
 *
 * @property rawText The raw mpv.conf configuration text.
 * @property options Parsed key-value options extracted from the raw text.
 */
data class MpvConfig(
    val rawText: String = "",
    val options: Map<String, String> = parse(rawText)
) {
    companion object {
        val DEFAULT_TEMPLATE: String = """
            # Gyro Player - mpv.conf
            #
            # Options here override App UI defaults. Leave empty to let UI settings control everything.
            # Example:
            # scale=ewa_lanczos
            # deband=yes
            # demuxer-max-bytes=150MiB
            #
            # Protected engine keys (vo, wid, idle, keep-open, gpu-context, gpu-api, fbo-format,
            # gpu-shader-cache-dir, ao, volume-max, hdr-output, hdr-capable, ytdl, tls-ca-file,
            # hwdec-codecs, hwdec-software-fallback, framedrop) are always ignored here.
        """.trimIndent() + "\n"

        /**
         * Engine lifecycle & safety invariants that user `mpv.conf` entries must never override.
         */
        val PROTECTED_KEYS: Set<String> = setOf(
            "vo",
            "idle",
            "wid",
            "keep-open",
            "gpu-context",
            "gpu-api",
            "fbo-format",
            "gpu-shader-cache-dir",
            "tls-ca-file",
            "ao",
            "volume-max",
            "ytdl",
            "hdr-output",
            "hdr-capable",
            "hwdec-codecs",
            "hwdec-software-fallback",
            "framedrop",
        )

        /** Options exposed under Video & Rendering settings that `mpv.conf` can override. */
        val VIDEO_UI_KEYS: Set<String> = setOf(
            "hwdec",
            "scale",
            "cscale",
            "dscale",
            "correct-downscaling",
            "linear-downscaling",
            "sigmoid-upscaling",
            "tone-mapping",
            "gamut-mapping-mode",
            "inverse-tone-mapping",
            "deband",
            "deband-range",
            "deband-iterations",
            "deband-threshold",
            "deband-grain",
            "deinterlace",
            "interpolation",
            // Color calibration is hot-applied straight to mpv properties instead of MpvOption,
            // but it still belongs to the video panel for override badges and filtering.
            "brightness",
            "contrast",
            "saturation",
        )

        /** Options exposed under Audio settings that `mpv.conf` can override. */
        val AUDIO_UI_KEYS: Set<String> = setOf(
            "alang",
            "af",
            "audio-spdif",
            "audio-normalize-downmix",
            "audio-pitch-correction",
            "audio-buffer",
        )

        /** Options exposed under Subtitle settings that `mpv.conf` can override. */
        val SUBTITLE_UI_KEYS: Set<String> = setOf(
            "sub-auto",
            "slang",
            "sub-codepage",
            "sub-font",
            "sub-fonts-dir",
            "sub-ass-override",
            "sub-scale",
            "sub-pos",
            "secondary-sub-pos",
            "sub-color",
            "sub-border-size",
            "sub-back-color",
            "sub-scale-with-window",
            "sub-use-margins",
            "blend-subtitles",
        )

        /** Union of all options that also have corresponding App UI controls. */
        val UI_OVERRIDABLE_KEYS: Set<String> = VIDEO_UI_KEYS + AUDIO_UI_KEYS + SUBTITLE_UI_KEYS

        /**
         * Diagnostic-rich parse result produced by [parseDetailed].
         *
         * Preserves [options] identical to [parse] while surfacing profile headers whose scoping
         * is flattened and repeated list-operator keys (`-append`, `-add`, `-pre`, `-remove`,
         * `-toggle`) that collapse to their last occurrence in a flat `Map`.
         */
        data class ParseResult(
            val options: Map<String, String>,
            val skippedSections: List<String> = emptyList(),
            val repeatedListKeys: List<String> = emptyList(),
        ) {
            val ignoredProtectedKeys: List<String>
                get() = options.keys.filter { it in PROTECTED_KEYS }.sorted()

            val overridingUiKeys: List<String>
                get() = options.keys.filter { it in UI_OVERRIDABLE_KEYS }.sorted()
        }

        private val LIST_OPERATOR_SUFFIXES = listOf("-append", "-add", "-pre", "-remove", "-toggle")

        /**
         * Parses raw mpv.conf text into a Map of key-value options.
         * Handles comments (#), inline comments, leading dashes (--),
         * quoted strings, and boolean flags without values (e.g. deband -> deband=yes).
         */
        fun parse(text: String): Map<String, String> = parseInternal(text, collectDiagnostics = false).options

        /**
         * Parses raw mpv.conf text in a single pass and returns both [ParseResult.options] and
         * structural diagnostics for editor feedback.
         */
        fun parseDetailed(text: String): ParseResult = parseInternal(text, collectDiagnostics = true)

        private fun parseInternal(text: String, collectDiagnostics: Boolean): ParseResult {
            val map = linkedMapOf<String, String>()
            val skippedSections = if (collectDiagnostics) linkedSetOf<String>() else null
            val repeatedListKeys = if (collectDiagnostics) linkedSetOf<String>() else null
            text.lineSequence().forEach { rawLine ->
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach
                if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                    skippedSections?.add(trimmed)
                    return@forEach
                }
                val cleanLine = normalizeConfigLine(trimmed) ?: return@forEach
                val eqIndex = cleanLine.indexOf('=')
                if (eqIndex > 0) {
                    val key = parseKeyValueLine(cleanLine, eqIndex, map, trackDuplicate = repeatedListKeys != null)
                    if (key != null && repeatedListKeys != null) {
                        repeatedListKeys.add(key)
                    }
                } else {
                    parseFlagLine(cleanLine, map)
                }
            }
            return ParseResult(
                options = map,
                skippedSections = skippedSections?.toList().orEmpty(),
                repeatedListKeys = repeatedListKeys?.toList().orEmpty(),
            )
        }

        private fun normalizeConfigLine(trimmedLine: String): String? {
            val cleanLine = trimmedLine.removePrefix("--").trim()
            if (cleanLine.isEmpty() || cleanLine.startsWith("=") || cleanLine.startsWith("#")) return null
            return cleanLine
        }

        private fun parseKeyValueLine(
            cleanLine: String,
            eqIndex: Int,
            map: MutableMap<String, String>,
            trackDuplicate: Boolean,
        ): String? {
            val key = cleanLine.substring(0, eqIndex).trim().lowercase()
            if (key.isEmpty()) return null
            val afterEq = cleanLine.substring(eqIndex + 1)
            val commentIdx = findInlineCommentIndex(afterEq)
            val trimmedVal = (if (commentIdx >= 0) afterEq.substring(0, commentIdx) else afterEq).trim()
            val existed = trackDuplicate && map.containsKey(key)
            map[key] = stripMatchingQuotes(trimmedVal)
            return if (existed && LIST_OPERATOR_SUFFIXES.any { key.endsWith(it) }) key else null
        }

        private fun stripMatchingQuotes(value: String): String {
            if (value.length < 2) return value
            val quotedDouble = value.startsWith('"') && value.endsWith('"')
            val quotedSingle = value.startsWith('\'') && value.endsWith('\'')
            return if (quotedDouble || quotedSingle) value.substring(1, value.length - 1) else value
        }

        private fun parseFlagLine(cleanLine: String, map: MutableMap<String, String>) {
            val commentIdx = findInlineCommentIndex(cleanLine)
            val rawFlag = (if (commentIdx >= 0) cleanLine.substring(0, commentIdx) else cleanLine).trim()
            if (rawFlag.isEmpty() || rawFlag.contains('=')) return
            val lower = rawFlag.lowercase()
            if (lower.startsWith("no-")) {
                val flagKey = lower.drop(3).trim()
                if (flagKey.isNotEmpty()) map[flagKey] = "no"
            } else {
                map[lower] = "yes"
            }
        }

        private fun findInlineCommentIndex(str: String): Int {
            var inSingleQuote = false
            var inDoubleQuote = false
            for (i in str.indices) {
                val c = str[i]
                if (c == '\'' && !inDoubleQuote) {
                    inSingleQuote = !inSingleQuote
                } else if (c == '"' && !inSingleQuote) {
                    inDoubleQuote = !inDoubleQuote
                } else if (c == '#' && !inSingleQuote && !inDoubleQuote) {
                    if (i > 0 && str[i - 1].isWhitespace()) {
                        return i
                    }
                }
            }
            return -1
        }
    }
}
