package com.example.doan1.sensor

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Trong 6 giây sóng gần nhất có thấy nhịp tim không. Dùng để nhắc "Hãy đeo đồng hồ": cầm đồng hồ trên tay mà chạm phím thì cảm
 * biến vẫn có thể báo có tiếp xúc, và cảm biến off-body của hệ thống có khi vẫn báo đang đeo, nhưng sóng chỉ có nhiễu.
 *
 * Nhịp tim nhô lên khỏi nền VÀ lặp lại gần giống nhau; nhiễu thì không. Chỉ coi là không có nhịp khi cả hai dấu hiệu đều vắng, vì
 * nhắc nhầm người đang đeo khó chịu hơn là không nhắc. Chọn trên 47 bản ghi thật của đồng hồ và DS1 (sạch và ghép nhiễu).
 * Chưa có bản ghi thật nào của lúc không đeo để kiểm tra, chỉ có nhiễu dựng theo phổ nhiễu của đồng hồ.
 */
object HeartbeatPresence {
    const val WINDOW_SAMPLES = 6 * 360

    /** Mức QRS (trung vị đỉnh năng lượng lớn nhất từng 1,5 giây) so với trung vị năng lượng; nhiễu thuần chỉ tới khoảng 4 */
    private const val MIN_PEAK_TO_BACKGROUND = 4.5
    /** Hệ số tương quan giữa mỗi nhịp với nhịp giống nó thứ nhì; nhiễu thuần khoảng 0,4, nhịp tim thật khoảng 0,95 */
    private const val MIN_SIMILARITY = 0.7

    private const val SLOPE_LAG = 4
    private const val ENERGY_WINDOW = 36
    /** Hai đầu đoạn sóng bộ lọc và năng lượng chưa đủ dữ liệu nên bỏ */
    private const val EDGE = 90
    private const val LEVEL_BLOCK = 540
    private const val LEVEL_STEP = 180
    private const val STRONG_ENERGY_RATIO = 0.6
    private const val MIN_PEAK_DISTANCE = 108
    private const val PEAK_SEARCH_RADIUS = 27
    private const val BEAT_HALF_WIDTH = 36
    private const val MIN_BEATS = 3

    /** @param filtered [WINDOW_SAMPLES] mẫu 360 Hz đã qua bộ lọc thời gian thực */
    fun isVisible(filtered: FloatArray): Boolean {
        val clean = SessionWaveformCleaner.clean(filtered)
        val energy = slopeEnergy(clean)
        val level = median((0..energy.size - LEVEL_BLOCK step LEVEL_STEP).map { from ->
            (from until from + LEVEL_BLOCK).maxOf { energy[it] }
        })
        if (level <= 0.0) return false
        return level >= MIN_PEAK_TO_BACKGROUND * median(energy.toList()) ||
            similarity(clean.copyOfRange(EDGE, clean.size - EDGE), energy, level) >= MIN_SIMILARITY
    }

    /** Năng lượng độ dốc trung bình trong 100 ms gần nhất, bỏ [EDGE] mẫu mỗi đầu */
    private fun slopeEnergy(wave: FloatArray): DoubleArray {
        val total = DoubleArray(wave.size + 1)
        for (i in wave.indices) {
            val slope = if (i < SLOPE_LAG) 0.0 else (wave[i] - wave[i - SLOPE_LAG]).toDouble()
            total[i + 1] = total[i] + slope * slope
        }
        return DoubleArray(wave.size - 2 * EDGE) { (total[it + EDGE + 1] - total[it + EDGE + 1 - ENERGY_WINDOW]) / ENERGY_WINDOW }
    }

    /** Các nhịp dò được giống nhau tới đâu; 0 khi chưa đủ [MIN_BEATS] nhịp để so */
    private fun similarity(wave: FloatArray, energy: DoubleArray, level: Double): Double {
        val centers = mutableListOf<Int>()
        for (i in energy.indices.sortedByDescending { energy[it] }) {
            if (energy[i] < STRONG_ENERGY_RATIO * level) break
            if (centers.all { abs(it - i) >= MIN_PEAK_DISTANCE }) centers.add(i)
        }
        val beats = centers.map { center ->
            (max(0, center - PEAK_SEARCH_RADIUS)..min(wave.size - 1, center + PEAK_SEARCH_RADIUS)).maxBy { abs(wave[it]) }
        }.filter { it >= BEAT_HALF_WIDTH && it < wave.size - BEAT_HALF_WIDTH - 1 }.map { shapeAround(wave, it) }
        if (beats.size < MIN_BEATS) return 0.0
        return median(beats.indices.map { i ->
            beats.indices.filter { it != i }.map { j -> beats[i].indices.sumOf { beats[i][it] * beats[j][it] } }.sortedDescending()[1]
        })
    }

    /** Dạng sóng quanh đỉnh, trừ trung bình và chuẩn hóa để tích vô hướng là hệ số tương quan */
    private fun shapeAround(wave: FloatArray, peak: Int): DoubleArray {
        val shape = DoubleArray(2 * BEAT_HALF_WIDTH + 1) { wave[peak - BEAT_HALF_WIDTH + it].toDouble() }
        val mean = shape.average()
        for (i in shape.indices) shape[i] -= mean
        val norm = sqrt(shape.sumOf { it * it })
        if (norm > 0) for (i in shape.indices) shape[i] /= norm
        return shape
    }

    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        return (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2
    }
}

/** Theo dõi từng giây có tiếp xúc để biết người đo có vẻ chưa đeo đồng hồ hay không */
class WearCheck {
    private var contactSeconds = 0
    private var seenSeconds = 0
    /** Cảm biến và bộ đếm giây chạy ở hai luồng khác nhau, cả hai đều có thể dừng phiên */
    @Volatile
    private var missingSeconds = 0

    /** Có tiếp xúc nhưng không thấy nhịp tim đủ lâu. Giữ nguyên khi vừa mất tiếp xúc, để báo đúng lý do dừng phiên. */
    val seemsNotWorn: Boolean get() = missingSeconds >= CONFIRM_SECONDS

    fun contactLost() {
        contactSeconds = 0
        seenSeconds = 0
    }

    /** Gọi mỗi giây khi đang có tiếp xúc */
    fun secondPassed(isHeartbeatMissing: Boolean) {
        contactSeconds++
        when {
            contactSeconds < MIN_CONTACT_SECONDS -> missingSeconds = 0
            // Đã thấy nhịp tim trong lần chạm này thì chắc chắn đang đeo: sóng xấu về sau là do nhiễu
            seenSeconds >= CONFIRM_SECONDS -> missingSeconds = 0
            isHeartbeatMissing -> {
                missingSeconds++
                seenSeconds = 0
            }
            else -> {
                missingSeconds = 0
                seenSeconds++
            }
        }
    }

    private companion object {
        /** Sau khi chạm phải chờ 2 giây cho điện thế lắng rồi có đủ 6 giây sóng mới xét được */
        const val MIN_CONTACT_SECONDS = 8
        /** Phải thấy hoặc không thấy nhịp tim chừng này giây liền mới tin, để một gai nhiễu không làm đổi kết luận */
        const val CONFIRM_SECONDS = 3
    }
}
