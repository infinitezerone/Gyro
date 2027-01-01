package dev.gyro.core.aisubtitle

import dev.gyro.core.model.LiveSubtitleCue
import java.io.File

/**
 * Debug-only JSONL cue recorder for evaluating live ASR/translation quality without screenshots.
 * Never enabled in release builds (`evalDir == null`), and kept separate from
 * [SubtitlePipelineMetrics] so runtime telemetry stays strictly text-free.
 */
internal class AiSubtitleEvalRecorder(
    private val evalDir: File?,
) {
    private val lock = Any()

    fun resetSession() {
        val file = evalFile() ?: return
        synchronized(lock) {
            runCatching {
                file.parentFile?.mkdirs()
                if (file.exists()) file.writeText("", Charsets.UTF_8)
            }
        }
    }

    fun recordTranslated(
        cue: LiveSubtitleCue,
        targetLanguage: String,
        backend: String,
        elapsedMs: Long,
    ) {
        val file = evalFile() ?: return
        synchronized(lock) {
            runCatching {
                file.parentFile?.mkdirs()
                if (file.length() >= MAX_FILE_BYTES) return
                val line = buildString {
                    append('{')
                    append("\"start_ms\":").append(cue.startMs).append(',')
                    append("\"end_ms\":").append(cue.endMs).append(',')
                    append("\"elapsed_ms\":").append(elapsedMs.coerceAtLeast(0L)).append(',')
                    append("\"target\":").append(jsonQuote(targetLanguage)).append(',')
                    append("\"backend\":").append(jsonQuote(backend)).append(',')
                    append("\"src\":").append(jsonQuote(cue.originalText)).append(',')
                    append("\"dst\":").append(jsonQuote(cue.translatedText.orEmpty()))
                    append("}\n")
                }
                file.appendText(line, Charsets.UTF_8)
            }
        }
    }

    private fun evalFile(): File? = evalDir?.let { File(it, EVAL_FILE_NAME) }

    private fun jsonQuote(value: String): String = buildString(value.length + 2) {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) {
                    append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }

    private companion object {
        const val EVAL_FILE_NAME = "live_cues.jsonl"
        const val MAX_FILE_BYTES = 2L * 1024L * 1024L
    }
}
