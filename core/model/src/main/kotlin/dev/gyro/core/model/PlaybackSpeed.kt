package dev.gyro.core.model

import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

/**
 * 播放倍速的唯一定义源。
 *
 * 微调面板、播放页抽屉首页、长按加速档位此前各自维护一份列表，改一处漏一处（长按那边
 * 至今没有 4x）。这里统一取值、范围、吸附与展示格式，新增档位只改这个文件。
 */
object PlaybackSpeed {

    /** 倍速下限：低于 0.25 没有实际使用场景。 */
    const val MIN: Float = 0.25f

    /** 倍速上限：再快语音已不可辨，扫片也不需要。 */
    const val MAX: Float = 4.0f

    /** 微调滑杆步进。 */
    const val STEP: Float = 0.05f

    /** 微调面板两行展示的完整档位，顺序即展示顺序。 */
    val rows: List<List<Float>> = listOf(
        listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f),
        listOf(1.75f, 2.0f, 2.5f, 3.0f, 4.0f),
    )

    /** 展平后的全部档位，供遍历与测试使用。 */
    val all: List<Float> = rows.flatten()

    /** 抽屉首页单行平铺的高频档位。 */
    val shortcuts: List<Float> = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

    /** 长按加速档位：只做升速，一直给到 [MAX]（4x 用于扫长视频/网课）。 */
    val longPress: List<Float> = listOf(1.5f, 2.0f, 3.0f, 4.0f)

    /** 把任意倍速吸附到 [STEP] 网格，并夹在 [MIN]..[MAX]。 */
    fun snap(value: Float): Float = (round(value / STEP) * STEP).coerceIn(MIN, MAX)

    /**
     * [candidates] 中与 [value] 最接近的档位。
     *
     * 用于「存储值不在档位列表里」的兜底：UI 不会退化成高亮第一档（那会显示 1.5x
     * 而实际仍按 2.5x 播放），而是显示最接近的真实档位。
     */
    fun nearest(value: Float, candidates: List<Float> = all): Float =
        candidates.minByOrNull { abs(it - value) } ?: value.coerceIn(MIN, MAX)

    /** 1 → "1.0"、1.5 → "1.5"、1.25 → "1.25"，最多两位小数且不留尾零。 */
    fun format(value: Float): String {
        val rounded = round(value * 100f) / 100f
        return when {
            abs(rounded - rounded.toInt()) < 0.01f -> "${rounded.toInt()}.0"
            abs(rounded * 10f - round(rounded * 10f)) < 0.01f ->
                String.format(Locale.US, "%.1f", rounded)
            else -> String.format(Locale.US, "%.2f", rounded)
        }
    }
}
