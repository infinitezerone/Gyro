package dev.gyro.feature.settings.mpv

import androidx.annotation.StringRes
import dev.gyro.core.designsystem.R
import dev.gyro.core.model.MpvConfig
import dev.gyro.core.model.MpvRejectedOption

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
    val errorMessage: String? = null,
    val runtimeRejectedOptions: List<MpvRejectedOption> = emptyList(),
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

/**
 * Multi-line scenario templates surfaced in the preset picker dialog.
 */
data class MpvScenarioPreset(
    @StringRes val titleRes: Int,
    @StringRes val descriptionRes: Int,
    val snippet: String,
)

val MPV_SCENARIO_PRESETS = listOf(
    MpvScenarioPreset(
        titleRes = R.string.mpv_config_preset_anime_title,
        descriptionRes = R.string.mpv_config_preset_anime_desc,
        snippet = "scale=ewa_lanczos\ncscale=spline36\ndeband=yes\ndeband-iterations=2\ndeband-threshold=48\ndeband-grain=32",
    ),
    MpvScenarioPreset(
        titleRes = R.string.mpv_config_preset_nas_title,
        descriptionRes = R.string.mpv_config_preset_nas_desc,
        snippet = "demuxer-max-bytes=150MiB\ndemuxer-max-back-bytes=64MiB\ndemuxer-readahead-secs=30\ncache-pause-wait=2",
    ),
    MpvScenarioPreset(
        titleRes = R.string.mpv_config_preset_interp_title,
        descriptionRes = R.string.mpv_config_preset_interp_desc,
        snippet = "video-sync=display-resample\ninterpolation=yes\ntscale=oversample",
    ),
    MpvScenarioPreset(
        titleRes = R.string.mpv_config_preset_sub_title,
        descriptionRes = R.string.mpv_config_preset_sub_desc,
        snippet = "sub-fix-timing=yes\nblend-subtitles=yes",
    ),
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
