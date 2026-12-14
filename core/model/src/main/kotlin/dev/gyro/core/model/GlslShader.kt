package dev.gyro.core.model

const val CUSTOM_SHADERS_DIR_NAME = "shaders/custom"

/**
 * Metadata for an active custom GLSL post-processing shader in the player pipeline.
 */
data class GlslShaderEntry(
    val path: String,
    val displayName: String,
    val requiresCopyBack: Boolean = false,
)

/**
 * State of active GLSL shaders on Gyro player engine.
 */
data class GlslShaderState(
    val activeShaders: List<GlslShaderEntry> = emptyList(),
) {
    val isActive: Boolean get() = activeShaders.isNotEmpty()
    val requiresCopyBack: Boolean get() = activeShaders.any { it.requiresCopyBack }
    val activePaths: List<String> get() = activeShaders.map { it.path }
    val summaryLabel: String?
        get() = when (activeShaders.size) {
            0 -> null
            1 -> activeShaders.first().displayName
            else -> "${activeShaders.first().displayName} +${activeShaders.size - 1}"
        }
}
