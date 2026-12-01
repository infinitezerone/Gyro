package dev.gyro.engine.session

import dev.gyro.engine.model.PlaybackSnapshot

/**
 * Which decoder the engine should report when a pipeline breaks.
 *
 * `hwdec-current` is only meaningful once a decoder actually ran. When the video output was dropped
 * before any decoder reported, mpv answers `no`/`none` — reporting that as "software decoding" made
 * the recovery policy believe the cheapest decoder was already in use and give up without trying.
 * In that case the requested mode is the configuration that was actually in play.
 */
internal fun PlaybackSnapshot.effectiveDecoderLabel(): String = hwdecCurrent
    .takeIf { label -> label.isNotBlank() && !label.equals("none", true) && !label.equals("no", true) }
    ?: hwdecRequested
