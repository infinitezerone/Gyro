package dev.gyro.feature.player.component

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import dev.gyro.core.model.SkipRange
import dev.gyro.feature.player.GalleryRangeMode

/** Read-only range and calibration state for gallery mode, gathering the scattered A-B and intro/outro parameters. */
@Immutable
data class GalleryRangeState(
    val abLoopASeconds: Double = -1.0,
    val abLoopBSeconds: Double = -1.0,
    val skipIntroRange: SkipRange? = null,
    val skipOutroRange: SkipRange? = null,
    val skipIntroCalibrated: Boolean = false,
    val skipOutroCalibrated: Boolean = false,
    val skipCalibrationAvailable: Boolean = false,
)

/** Action callback set dispatched by gallery mode, avoiding parameter bloat through many layers. */
@Immutable
data class GalleryPanelActions(
    val onPreciseSeek: (targetMs: Long, isScrubbing: Boolean) -> Unit,
    val onDismiss: () -> Unit = {},
    val onSetAbLoopA: (Long) -> Unit = {},
    val onSetAbLoopB: (Long) -> Unit = {},
    val onClearAbLoop: () -> Unit = {},
    val onSaveSkipCalibration: (intro: SkipRange?, outro: SkipRange?) -> Unit = { _, _ -> },
    val onScreenshot: () -> Unit = {},
    val onTogglePlayPause: () -> Unit = {},
    val onPausePlayback: () -> Unit = {},
    val onFrameStep: (Boolean) -> Unit = {},
)

internal object GalleryRangeIds {
    const val AB = "ab"
    const val INTRO = "intro"
    const val OUTRO = "outro"
}

internal data class GalleryTimelineAnnotations(
    val abStartMs: Long?,
    val abEndMs: Long?,
    val timelineRanges: List<GalleryTimelineRange>,
    val timelineMarkers: List<GalleryTimelineMarker>,
)

internal fun resolveGalleryTimelineAnnotations(
    rangeMode: GalleryRangeMode?,
    rangeState: GalleryRangeState,
    loopAccent: Color,
    skipAccent: Color,
): GalleryTimelineAnnotations {
    val abLoopRange = if (rangeState.abLoopASeconds >= 0 && rangeState.abLoopBSeconds >= 0) {
        SkipRange(
            startMs = (rangeState.abLoopASeconds * 1000).toLong(),
            endMs = (rangeState.abLoopBSeconds * 1000).toLong(),
        )
    } else {
        null
    }
    val abStartMs = abLoopRange?.startMs
        ?: (rangeState.abLoopASeconds * 1000).toLong().takeIf { rangeState.abLoopASeconds >= 0 }
    val abEndMs = abLoopRange?.endMs
        ?: (rangeState.abLoopBSeconds * 1000).toLong().takeIf { rangeState.abLoopBSeconds >= 0 }

    val timelineRanges = buildGalleryTimelineRanges(
        rangeMode = rangeMode,
        abLoopRange = abLoopRange,
        intro = rangeState.skipIntroRange,
        outro = rangeState.skipOutroRange,
        loopAccent = loopAccent,
        skipAccent = skipAccent,
    )

    val timelineMarkers = buildList {
        if ((rangeMode == GalleryRangeMode.AB_LOOP || rangeMode == null) && abLoopRange == null) {
            abStartMs?.let { add(GalleryTimelineMarker(it, loopAccent)) }
                ?: abEndMs?.let { add(GalleryTimelineMarker(it, loopAccent)) }
        }
    }

    return GalleryTimelineAnnotations(
        abStartMs = abStartMs,
        abEndMs = abEndMs,
        timelineRanges = timelineRanges,
        timelineMarkers = timelineMarkers,
    )
}

private fun buildGalleryTimelineRanges(
    rangeMode: GalleryRangeMode?,
    abLoopRange: SkipRange?,
    intro: SkipRange?,
    outro: SkipRange?,
    loopAccent: Color,
    skipAccent: Color,
): List<GalleryTimelineRange> = buildList {
    when (rangeMode) {
        GalleryRangeMode.AB_LOOP -> addOptionalRange(GalleryRangeIds.AB, abLoopRange, loopAccent, highlighted = true)
        GalleryRangeMode.SKIP_INTRO -> {
            addOptionalRange(GalleryRangeIds.INTRO, intro, skipAccent, highlighted = true)
            addOptionalRange(GalleryRangeIds.OUTRO, outro, skipAccent, highlighted = false)
        }
        GalleryRangeMode.SKIP_OUTRO -> {
            addOptionalRange(GalleryRangeIds.INTRO, intro, skipAccent, highlighted = false)
            addOptionalRange(GalleryRangeIds.OUTRO, outro, skipAccent, highlighted = true)
        }
        null -> {
            addOptionalRange(GalleryRangeIds.AB, abLoopRange, loopAccent, highlighted = false)
            addOptionalRange(GalleryRangeIds.INTRO, intro, skipAccent, highlighted = false)
            addOptionalRange(GalleryRangeIds.OUTRO, outro, skipAccent, highlighted = false)
        }
    }
}

private fun MutableList<GalleryTimelineRange>.addOptionalRange(
    id: String,
    range: SkipRange?,
    accent: Color,
    highlighted: Boolean,
) {
    range?.let {
        add(GalleryTimelineRange(id, it.startMs, it.endMs, accent, highlighted = highlighted))
    }
}
