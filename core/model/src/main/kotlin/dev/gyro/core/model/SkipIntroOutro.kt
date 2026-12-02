package dev.gyro.core.model

const val MAX_SKIP_SECONDS = 300

enum class SkipSegmentKind {
    INTRO,
    OUTRO,
}

data class SkipSegment(
    val kind: SkipSegmentKind,
    val startMs: Long,
    val endMs: Long,
)
