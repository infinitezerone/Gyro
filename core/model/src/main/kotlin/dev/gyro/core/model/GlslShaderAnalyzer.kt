package dev.gyro.core.model

import java.io.File

/**
 * Inspects mpv GLSL user-shader headers (`//!HOOK <STAGE>`) to determine whether a shader
 * requires raw YUV / planar stages unavailable under zero-copy MediaCodec (`HARDWARE_DIRECT`).
 */
object GlslShaderAnalyzer {
    private val HOOK_REGEX = Regex("^\\s*//!HOOK\\s+(.+)$", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))
    private val COPY_BACK_STAGES = setOf("LUMA", "CHROMA", "NATIVE", "ALPHA")

    fun requiresCopyBack(content: String): Boolean {
        return HOOK_REGEX.findAll(content).any { match ->
            match.groupValues[1]
                .split(Regex("\\s+"))
                .any { token -> token.trim().uppercase() in COPY_BACK_STAGES }
        }
    }

    fun requiresCopyBack(file: File): Boolean =
        runCatching {
            if (!file.isFile) return false
            requiresCopyBack(file.readText())
        }.getOrDefault(false)
}
