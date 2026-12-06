package dev.gyro.core.model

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
            # Protected engine keys (vo, wid, idle, keep-open, gpu-context, gpu-api, ao, volume-max,
            # hdr-output, hdr-capable, ytdl, tls-ca-file) are always ignored here.
        """.trimIndent()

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
            "deband-radius",
            "deband-iterations",
            "deband-thresholds",
            "deband-grain",
            "deinterlace",
            "interpolation",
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
         * Parses raw mpv.conf text into a Map of key-value options.
         * Handles comments (#), inline comments, leading dashes (--),
         * quoted strings, and boolean flags without values (e.g. deband -> deband=yes).
         */
        fun parse(text: String): Map<String, String> {
            val map = linkedMapOf<String, String>()
            text.lineSequence().forEach { rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) return@forEach
                if (line.startsWith("[") && line.endsWith("]")) return@forEach

                val cleanLine = line.removePrefix("--").trim()
                if (cleanLine.isEmpty() || cleanLine.startsWith("=") || cleanLine.startsWith("#")) return@forEach

                val eqIndex = cleanLine.indexOf('=')
                if (eqIndex > 0) {
                    val key = cleanLine.substring(0, eqIndex).trim().lowercase()
                    val afterEq = cleanLine.substring(eqIndex + 1)

                    val commentIdx = findInlineCommentIndex(afterEq)
                    var rawVal = (if (commentIdx >= 0) afterEq.substring(0, commentIdx) else afterEq).trim()

                    if ((rawVal.startsWith('"') && rawVal.endsWith('"')) ||
                        (rawVal.startsWith('\'') && rawVal.endsWith('\''))
                    ) {
                        if (rawVal.length >= 2) {
                            rawVal = rawVal.substring(1, rawVal.length - 1)
                        }
                    }
                    if (key.isNotEmpty()) {
                        map[key] = rawVal
                    }
                } else if (cleanLine.isNotEmpty()) {
                    var rawFlag = cleanLine
                    val commentIdx = findInlineCommentIndex(rawFlag)
                    if (commentIdx >= 0) {
                        rawFlag = rawFlag.substring(0, commentIdx).trim()
                    }
                    if (rawFlag.isNotEmpty() && !rawFlag.contains('=')) {
                        if (rawFlag.lowercase().startsWith("no-")) {
                            val flagKey = rawFlag.drop(3).trim().lowercase()
                            if (flagKey.isNotEmpty()) {
                                map[flagKey] = "no"
                            }
                        } else {
                            map[rawFlag.lowercase()] = "yes"
                        }
                    }
                }
            }
            return map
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
