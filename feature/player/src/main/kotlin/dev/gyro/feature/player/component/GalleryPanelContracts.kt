package dev.gyro.feature.player.component

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import dev.gyro.core.model.SkipRange
import dev.gyro.feature.player.GalleryRangeMode

/**
 * 画廊模式只读区间与标定状态，收拢零散的 A-B 与片头/片尾参数。
 */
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

/**
 * 画廊模式对外派发的操作回调集合，避免多层透传参数膨胀。
 */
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

    val intro = rangeState.skipIntroRange
    val outro = rangeState.skipOutroRange

    val timelineRanges = buildList {
        when (rangeMode) {
            GalleryRangeMode.AB_LOOP -> {
                abLoopRange?.let {
                    add(GalleryTimelineRange(GalleryRangeIds.AB, it.startMs, it.endMs, loopAccent))
                }
            }

            GalleryRangeMode.SKIP_INTRO -> {
                intro?.let {
                    add(GalleryTimelineRange(GalleryRangeIds.INTRO, it.startMs, it.endMs, skipAccent))
                }
                outro?.let {
                    add(
                        GalleryTimelineRange(
                            GalleryRangeIds.OUTRO,
                            it.startMs,
                            it.endMs,
                            skipAccent,
                            highlighted = false,
                        ),
                    )
                }
            }

            GalleryRangeMode.SKIP_OUTRO -> {
                intro?.let {
                    add(
                        GalleryTimelineRange(
                            GalleryRangeIds.INTRO,
                            it.startMs,
                            it.endMs,
                            skipAccent,
                            highlighted = false,
                        ),
                    )
                }
                outro?.let {
                    add(GalleryTimelineRange(GalleryRangeIds.OUTRO, it.startMs, it.endMs, skipAccent))
                }
            }

            null -> {
                abLoopRange?.let {
                    add(
                        GalleryTimelineRange(
                            GalleryRangeIds.AB,
                            it.startMs,
                            it.endMs,
                            loopAccent,
                            highlighted = false,
                        ),
                    )
                }
                intro?.let {
                    add(
                        GalleryTimelineRange(
                            GalleryRangeIds.INTRO,
                            it.startMs,
                            it.endMs,
                            skipAccent,
                            highlighted = false,
                        ),
                    )
                }
                outro?.let {
                    add(
                        GalleryTimelineRange(
                            GalleryRangeIds.OUTRO,
                            it.startMs,
                            it.endMs,
                            skipAccent,
                            highlighted = false,
                        ),
                    )
                }
            }
        }
    }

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
