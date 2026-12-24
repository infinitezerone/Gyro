package dev.gyro.feature.settings.mpv

import dev.gyro.core.model.MpvConfig

/**
 * UI State for the mpv.conf editor screen.
 */
data class MpvConfigEditorUiState(
    val content: String = "",
    val originalContent: String = "",
    val isModified: Boolean = false,
    /** True until the conf file has been read off the IO dispatcher. */
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val showResetDialog: Boolean = false,
    val showDiscardDialog: Boolean = false,
    val showHelpDialog: Boolean = false,
    val userMessageRes: Int? = null,
    val errorMessage: String? = null
) {
    val lineCount: Int
        get() = if (content.isEmpty()) 0 else content.count { it == '\n' } + 1

    val charCount: Int
        get() = content.length

    val parsedKeys: Set<String>
        get() = MpvConfig.parse(content).keys

    val ignoredProtectedKeys: List<String>
        get() = parsedKeys.filter { it in MpvConfig.PROTECTED_KEYS }.sorted()

    val overridingUiKeys: List<String>
        get() = parsedKeys.filter { it in MpvConfig.UI_OVERRIDABLE_KEYS }.sorted()
}

/**
 * Preset configuration snippets for quick insertion.
 */
data class MpvPresetOption(
    val label: String,
    val snippet: String,
    val description: String
)

val MPV_QUICK_PRESETS = listOf(
    MpvPresetOption("scale=ewa_lanczos", "scale=ewa_lanczos", "High-sharpness upscaling filter"),
    MpvPresetOption("deband=yes", "deband=yes", "Debanding filter"),
    MpvPresetOption("demuxer-cache", "demuxer-max-bytes=150MiB", "150MiB demuxer cache"),
    MpvPresetOption("sub-scale=1.2", "sub-scale=1.2", "Scale subtitles to 120%"),
    MpvPresetOption("blend-subtitles", "blend-subtitles=yes", "Subtitles rendered to video"),
    MpvPresetOption(
        label = "interpolation",
        snippet = "video-sync=display-resample\ninterpolation=yes\ntscale=oversample",
        description = "Smooth temporal interpolation",
    ),
)
