package com.example.doan1.sensor

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Đặt từng nhịp vào bối cảnh cả phiên đo: đến sớm hay không, giống nhịp trội của chính người đo đến đâu.
 * Công thức PHẢI khớp từng bước với ai_pipeline/beat_context_features.py (có test giá trị vàng ở cả hai phía).
 */
object BeatContextFeatures {
    const val NUM_FEATURES = 25
    const val MIN_BEATS = 8

    private const val RR_MIN_SAMPLES = 72
    private const val RR_MAX_SAMPLES = 720
    private const val MIN_VALID_RR = 6
    private const val LOCAL_RR_BEFORE = 5
    private const val LOCAL_RR_AFTER = 4
    private const val NUM_CLASSES = 5
    private const val R_INDEX = EcgSignalProcessor.PRE_R_SAMPLES

    private val P_WAVE = 20 until 72
    private val QRS = 65 until 120
    private val ST_T = 120 until 200

    /** Điện cực đảo chiều (đeo tay phải) khi hơn 60% số nhịp có đỉnh R ở nửa dưới. Không bao giờ quyết theo từng nhịp. */
    fun isSessionInverted(beats: List<FloatArray>): Boolean =
        beats.isNotEmpty() && beats.count { it[R_INDEX] < 0.5f } > 0.60 * beats.size

    /**
     * @param peaks vị trí đỉnh R (mẫu 360 Hz) tăng dần, cùng thứ tự với [beats] và [probabilities]
     * @return một hàng 25 đặc trưng cho mỗi nhịp, hoặc null khi phiên quá ngắn để có nhịp nền mà so sánh
     */
    fun extract(peaks: IntArray, beats: List<FloatArray>, probabilities: List<FloatArray>): Array<FloatArray>? {
        val n = peaks.size
        if (n < MIN_BEATS || beats.size != n || probabilities.size != n) return null

        val rr = DoubleArray(n - 1) { (peaks[it + 1] - peaks[it]).toDouble() }
        val isValid = BooleanArray(n - 1) { rr[it] >= RR_MIN_SAMPLES && rr[it] <= RR_MAX_SAMPLES }
        val validRr = rr.filterIndexed { i, _ -> isValid[i] }.toDoubleArray()
        if (validRr.size < MIN_VALID_RR) return null
        val medianRr = median(validRr)
        val filledRr = DoubleArray(n - 1) { if (isValid[it]) rr[it] else medianRr }
        val irregularity = median(DoubleArray(validRr.size - 1) { abs(validRr[it + 1] - validRr[it]) }) / medianRr

        // Nhịp trội: trung vị từng điểm của nửa số nhịp giống nhau nhất
        val similarity = DoubleArray(n)
        val roughTemplate = medianBeat(beats)
        for (i in 0 until n) similarity[i] = correlation(beats[i], roughTemplate, beats[i].indices)
        val similarityCut = median(similarity)
        val template = medianBeat(beats.filterIndexed { i, _ -> similarity[i] >= similarityCut })

        val widths = DoubleArray(n) { complexWidth(beats[it]) }
        val medianWidth = max(median(widths), 1e-6)
        val medianProbs = DoubleArray(NUM_CLASSES) { c -> median(DoubleArray(n) { probabilities[it][c].toDouble() }) }

        return Array(n) { i ->
            val beat = beats[i]
            val pre = if (i > 0) filledRr[i - 1] else medianRr
            val post = if (i < n - 1) filledRr[i] else medianRr
            val from = max(0, i - LOCAL_RR_BEFORE)
            val until = min(n - 1, i + LOCAL_RR_AFTER)
            val nearby = (from until until).filter { isValid[it] }.map { rr[it] }.toDoubleArray()
            val localRr = if (nearby.isNotEmpty()) median(nearby) else medianRr

            val context = doubleArrayOf(
                pre / medianRr,
                post / medianRr,
                pre / localRr,
                post / localRr,
                post / pre,
                irregularity,
                correlation(beat, template, beat.indices),
                correlation(beat, template, QRS),
                correlation(beat, template, P_WAVE),
                meanAbsDifference(beat, template, QRS, removeMean = false),
                meanAbsDifference(beat, template, P_WAVE, removeMean = true),
                meanAbsDifference(beat, template, ST_T, removeMean = false),
                widths[i],
                widths[i] / medianWidth,
                medianRr / 360.0
            )
            FloatArray(NUM_FEATURES) { f ->
                when {
                    f < context.size -> context[f].coerceIn(-5.0, 5.0).toFloat()
                    f < context.size + NUM_CLASSES -> probabilities[i][f - context.size]
                    else -> {
                        val c = f - context.size - NUM_CLASSES
                        (probabilities[i][c] - medianProbs[c]).toFloat()
                    }
                }
            }
        }
    }

    private fun median(values: DoubleArray): Double {
        val sorted = values.sortedArray()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2.0
    }

    private fun medianBeat(beats: List<FloatArray>): DoubleArray =
        DoubleArray(beats[0].size) { j -> median(DoubleArray(beats.size) { beats[it][j].toDouble() }) }

    private fun mean(values: FloatArray, range: IntRange): Double = range.sumOf { values[it].toDouble() } / range.count()

    private fun mean(values: DoubleArray, range: IntRange): Double = range.sumOf { values[it] } / range.count()

    private fun correlation(beat: FloatArray, template: DoubleArray, range: IntRange): Double {
        val beatMean = mean(beat, range)
        val templateMean = mean(template, range)
        var cross = 0.0
        var beatEnergy = 0.0
        var templateEnergy = 0.0
        for (j in range) {
            val a = beat[j] - beatMean
            val b = template[j] - templateMean
            cross += a * b
            beatEnergy += a * a
            templateEnergy += b * b
        }
        return cross / sqrt(beatEnergy * templateEnergy + 1e-9)
    }

    private fun meanAbsDifference(beat: FloatArray, template: DoubleArray, range: IntRange, removeMean: Boolean): Double {
        val offset = if (removeMean) mean(beat, range) - mean(template, range) else 0.0
        return range.sumOf { abs(beat[it] - template[it] - offset) } / range.count()
    }

    /** Số mẫu lệch khỏi đường nền quá 30% biên độ phức bộ, theo đơn vị 100 ms */
    private fun complexWidth(beat: FloatArray): Double {
        val baseline = median(DoubleArray(beat.size) { beat[it].toDouble() })
        val threshold = 0.3 * (60 until 130).maxOf { abs(beat[it] - baseline) }
        return (50 until 140).count { abs(beat[it] - baseline) > threshold } / 36.0
    }
}
