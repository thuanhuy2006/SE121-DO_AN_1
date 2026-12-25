package com.example.doan1.sensor

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Tìm "nhịp thất" thật ra là gai do ngón tay xê dịch trên phím.
 *
 * Gai loại này cao hơn cả nhịp tim nên bộ dò đếm nó là nhịp, còn bản đồ nhiễu (SignalStability) thì so độ trôi nền với chính gai
 * đó nên thấy sóng vẫn sạch. Không thể loại chỉ vì cao: nhịp thất thật cũng thường cao hơn nhịp thường. Điểm khác là nhịp thất
 * phát ra từ một chỗ trong tim nên lặp lại gần như cùng một hình, còn mỗi gai một hình. Vì vậy chỉ loại nhịp thất vừa không giống
 * nhịp thất nào khác trong phiên, vừa có sóng quanh nó bất thường.
 *
 * Chọn trên DS1 ghép đoạn xê dịch, kiểm định chéo theo bệnh nhân; số liệu ở mục SignalStability trong CLAUDE.md.
 */
object FingerShift {
    private const val CLASS_NORMAL = 0
    private const val CLASS_VENTRICULAR = 2

    /** Hệ số tương quan từ mức này trở lên là cùng một hình */
    private const val SAME_SHAPE = 0.9
    /** Hai nhịp cùng hình thì biên độ cũng không lệch nhau quá 2 lần */
    private const val MAX_HEIGHT_RATIO = 2f
    /** Cao hơn chừng này lần nhịp thường là bất thường */
    private const val TALL_RATIO = 1.9f
    /** Đoạn nghỉ ngay trước hoặc sau nhịp gợn hơn chừng này lần biên độ nhịp thường */
    private const val RESTLESS_RATIO = 0.15f
    /** Đường nền trước và sau nhịp lệch nhau hơn chừng này lần biên độ nhịp thường */
    private const val STEP_RATIO = 0.4f

    private const val SHAPE_HALF_WIDTH = 45
    private const val HEIGHT_HALF_WIDTH = 36
    private const val MIN_BEATS = 5
    private const val MIN_NORMAL_BEATS = 3
    private const val MIN_REST_SAMPLES = 20

    /** Các đoạn sóng quanh đỉnh R, tính bằng mẫu 360 Hz: đoạn nghỉ trước, đoạn nghỉ sau, và hai chỗ so đường nền */
    private val REST_BEFORE = -120 until -60
    private val REST_AFTER = 130 until 190
    private val LEVEL_BEFORE = -72 until -45
    private val LEVEL_AFTER = 180 until 216

    /**
     * @param waveform sóng cả phiên đã làm sạch, 360 Hz
     * @param beats mọi nhịp của phiên kèm nhãn cuối cùng, theo thứ tự thời gian
     * @return vị trí đỉnh của các nhịp thất là gai
     */
    fun find(waveform: FloatArray, beats: List<AnalyzedBeat>): List<Int> {
        val judged = beats.filter {
            it.beat.peakSampleIndex >= SHAPE_HALF_WIDTH && it.beat.peakSampleIndex + SHAPE_HALF_WIDTH < waveform.size
        }
        if (judged.size < MIN_BEATS) return emptyList()

        fun peaksOf(classId: Int) = judged.filter { it.result.isValid && it.result.classId == classId }.map { it.beat.peakSampleIndex }
        val ventricular = peaksOf(CLASS_VENTRICULAR)
        if (ventricular.isEmpty()) return emptyList()
        val ordinary = peaksOf(CLASS_NORMAL).takeIf { it.size >= MIN_NORMAL_BEATS } ?: judged.map { it.beat.peakSampleIndex }
        val ordinaryHeight = median(ordinary.map { height(waveform, it) })
        if (ordinaryHeight <= 0f) return emptyList()

        val heights = ventricular.map { height(waveform, it) }
        val shapes = ventricular.map { shape(waveform, it) }
        return ventricular.filterIndexed { i, peak ->
            val isRepeated = ventricular.indices.any { j ->
                j != i && max(heights[i], heights[j]) < MAX_HEIGHT_RATIO * min(heights[i], heights[j]) &&
                    shapes[i].indices.sumOf { shapes[i][it] * shapes[j][it] } >= SAME_SHAPE
            }
            !isRepeated && (heights[i] > TALL_RATIO * ordinaryHeight || isDisturbedAround(waveform, peak, ordinaryHeight))
        }
    }

    private fun isDisturbedAround(waveform: FloatArray, peak: Int, ordinaryHeight: Float): Boolean {
        val isRestless = listOf(REST_BEFORE, REST_AFTER).any { stretch ->
            val rest = samples(waveform, peak, stretch)
            rest.size >= MIN_REST_SAMPLES && SignalStability.deviationFromLine(rest) > RESTLESS_RATIO * ordinaryHeight
        }
        if (isRestless) return true
        val before = samples(waveform, peak, LEVEL_BEFORE)
        val after = samples(waveform, peak, LEVEL_AFTER)
        val isComplete = before.size == LEVEL_BEFORE.count() && after.size == LEVEL_AFTER.count()
        return isComplete && abs(before.average() - after.average()) > STEP_RATIO * ordinaryHeight
    }

    /** Phần của đoạn [stretch] quanh [peak] nằm trong sóng */
    private fun samples(waveform: FloatArray, peak: Int, stretch: IntRange): DoubleArray {
        val from = max(0, peak + stretch.first)
        val to = min(waveform.size - 1, peak + stretch.last)
        return DoubleArray(max(0, to - from + 1)) { waveform[from + it].toDouble() }
    }

    private fun height(waveform: FloatArray, peak: Int): Float {
        val around = peak - HEIGHT_HALF_WIDTH..peak + HEIGHT_HALF_WIDTH
        return around.maxOf { waveform[it] } - around.minOf { waveform[it] }
    }

    /** Sóng quanh đỉnh đã trừ trung bình và chia độ lớn, nên tích của hai hình chính là hệ số tương quan */
    private fun shape(waveform: FloatArray, peak: Int): DoubleArray {
        val values = DoubleArray(2 * SHAPE_HALF_WIDTH + 1) { waveform[peak - SHAPE_HALF_WIDTH + it].toDouble() }
        val mean = values.average()
        val size = sqrt(values.sumOf { (it - mean) * (it - mean) }).coerceAtLeast(1e-9)
        return DoubleArray(values.size) { (values[it] - mean) / size }
    }

    private fun median(values: List<Float>): Float {
        val sorted = values.sorted()
        return (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2
    }
}
