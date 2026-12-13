package dev.gyro.feature.player.component.common

import dev.gyro.core.model.SkipRange
import dev.gyro.core.model.SkipSegmentKind
import dev.gyro.core.model.SkipTimeline

/**
 * 把「用户刚拖动/点选了某个手柄」翻译成一段候选区间，之后再交给
 * `SkipTimeline.clampRangeForBar` 做合法化夹紧。
 *
 * 它回答的是纯交互问题：只动一端时，另一端应该粘在哪里才符合直觉。90 秒的默认跨度
 * 是让滑块一开始就有个可读范围，属于编辑手感而非业务规则，因此不下沉到 `:core:model`。
 *
 * 真正的领域约束——片头/片尾不许重叠、必须留出正片——仍然在 `SkipTimeline` 里。
 */
internal object SkipRangeResolver {

    /** 尚未标定过的片头/片尾先给出一个可读的默认跨度，避免另一端粘死在 0 或片尾。 */
    const val FALLBACK_SPAN_MS: Long = 90_000L

    /**
     * @param handle 本次被拖动的是起点还是终点手柄。
     * @param existing 该区段当前已生效的区间；为 null 表示尚未标定。
     * @return 起止点的候选值（未夹紧），顺序恒为 `start to end`。
     */
    fun resolveCandidateBounds(
        kind: SkipSegmentKind,
        handle: RangeEndpoint,
        targetMs: Long,
        existing: SkipRange?,
        durationMs: Long,
    ): Pair<Long, Long> {
        if (existing != null) {
            return when (handle) {
                RangeEndpoint.START -> {
                    val withinRange = targetMs <= existing.endMs - SkipTimeline.MIN_BAR_RANGE_MS &&
                        existing.endMs - targetMs <= SkipTimeline.MAX_SEGMENT_MS
                    if (withinRange) {
                        targetMs to existing.endMs
                    } else {
                        when (kind) {
                            SkipSegmentKind.OUTRO -> {
                                targetMs to minOf(durationMs, targetMs + SkipTimeline.MAX_SEGMENT_MS)
                            }
                            SkipSegmentKind.INTRO -> {
                                val span = existing.lengthMs.coerceIn(SkipTimeline.MIN_BAR_RANGE_MS, FALLBACK_SPAN_MS)
                                targetMs to minOf(durationMs, targetMs + span)
                            }
                        }
                    }
                }
                RangeEndpoint.END -> {
                    val withinRange = targetMs >= existing.startMs + SkipTimeline.MIN_BAR_RANGE_MS &&
                        targetMs - existing.startMs <= SkipTimeline.MAX_SEGMENT_MS
                    if (withinRange) {
                        existing.startMs to targetMs
                    } else {
                        when (kind) {
                            SkipSegmentKind.INTRO -> {
                                if (targetMs <= SkipTimeline.MAX_SEGMENT_MS) {
                                    0L to targetMs
                                } else {
                                    val span = existing.lengthMs.coerceIn(SkipTimeline.MIN_BAR_RANGE_MS, FALLBACK_SPAN_MS)
                                    maxOf(0L, targetMs - span) to targetMs
                                }
                            }
                            SkipSegmentKind.OUTRO -> {
                                val span = existing.lengthMs.coerceIn(SkipTimeline.MIN_BAR_RANGE_MS, FALLBACK_SPAN_MS)
                                maxOf(0L, targetMs - span) to targetMs
                            }
                        }
                    }
                }
            }
        }
        return when (kind) {
            SkipSegmentKind.INTRO -> when (handle) {
                RangeEndpoint.START -> targetMs to minOf(durationMs, targetMs + FALLBACK_SPAN_MS)
                RangeEndpoint.END -> {
                    if (targetMs <= SkipTimeline.MAX_SEGMENT_MS) {
                        0L to targetMs
                    } else {
                        maxOf(0L, targetMs - FALLBACK_SPAN_MS) to targetMs
                    }
                }
            }

            SkipSegmentKind.OUTRO -> when (handle) {
                RangeEndpoint.START -> {
                    if (durationMs - targetMs <= SkipTimeline.MAX_SEGMENT_MS) {
                        targetMs to durationMs
                    } else {
                        targetMs to minOf(durationMs, targetMs + FALLBACK_SPAN_MS)
                    }
                }
                RangeEndpoint.END -> maxOf(0L, targetMs - FALLBACK_SPAN_MS) to targetMs
            }
        }
    }
}
